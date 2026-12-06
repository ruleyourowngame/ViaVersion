/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viaversion.connection;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.ProtocolInfo;
import com.viaversion.viaversion.api.connection.StorableObject;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * The client's real protocol version as forwarded by the proxy in BungeeCord ("legacy") player-info forwarding.
 * <p>
 * When the proxy runs the protocol translation, a backend sees every client speak its own protocol, so its
 * {@code ProtocolInfo#protocolVersion()} is the server's version for everyone. The ArchMC proxy adds the client's
 * real protocol to the forwarded profile properties (property {@value #PROPERTY}), and with
 * {@code arch-forwarded-client-version: trust} the API ({@code ViaAPI#getPlayerProtocolVersion}) reports that
 * version instead, so plugins that ask Via for a player's version (anticheats, version-dependent rendering) keep
 * seeing the real client. The pipeline is not touched: the backend keeps passing packets through untranslated.
 *
 * @param protocolVersion the version the proxy forwarded
 */
public record ForwardedClientVersion(ProtocolVersion protocolVersion) implements StorableObject {

    /**
     * Name of the forwarded profile property holding the client's protocol id.
     */
    public static final String PROPERTY = "arch_client_protocol";

    public enum Mode {
        /**
         * Ignore the forwarded property.
         */
        OFF,
        /**
         * Read it and log when it differs from the version Via detected; the API still reports Via's.
         */
        COMPARE,
        /**
         * The API reports the forwarded version.
         */
        TRUST;

        public static Mode parse(final @Nullable String value) {
            if (value == null) {
                return OFF;
            }
            try {
                return Mode.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (final IllegalArgumentException e) {
                Via.getPlatform().getLogger().warning("Unknown arch-forwarded-client-version '" + value + "', using off");
                return OFF;
            }
        }
    }

    private static volatile BooleanSupplier forwardingEnabled = () -> true;
    private static final AtomicBoolean warnedForwardingOff = new AtomicBoolean();

    /**
     * Platforms tell whether the server takes BungeeCord forwarding, the only case where the address comes from a
     * trusted proxy. Defaults to true.
     *
     * @param check whether forwarding is on, read per handshake
     */
    public static void setForwardingCheck(final BooleanSupplier check) {
        forwardingEnabled = check;
    }

    /**
     * Reads the forwarded version from a handshake address and stores it on the connection. Runs on the
     * connection's event loop for each server-side handshake when the mode is not {@link Mode#OFF}.
     *
     * @param user    the connection
     * @param address the handshake's server address, including the forwarding data
     * @param mode    the configured mode
     */
    public static void onHandshake(final UserConnection user, final String address, final Mode mode) {
        final int forwarded = parse(address);
        if (forwarded <= 0) {
            return;
        }
        if (!forwardingEnabled.getAsBoolean()) {
            // Without proxy forwarding anyone can put the property in the address
            if (warnedForwardingOff.compareAndSet(false, true)) {
                Via.getPlatform().getLogger().warning("arch-forwarded-client-version is on, but this server does not take"
                    + " BungeeCord forwarding; forwarded client versions are ignored");
            }
            return;
        }

        final ProtocolInfo info = user.getProtocolInfo();
        final ProtocolVersion version = ProtocolVersion.getProtocol(forwarded);
        user.put(new ForwardedClientVersion(version));

        if (mode == Mode.COMPARE && version.getVersion() != info.protocolVersion().getVersion()) {
            Via.getPlatform().getLogger().warning("Forwarded client version " + version + " differs from the detected "
                + info.protocolVersion() + " (server " + info.serverProtocolVersion() + ")");
        }
    }

    /**
     * @param address the handshake address
     * @return the forwarded protocol id, or -1 when the address carries none or it is malformed
     */
    public static int parse(final String address) {
        // host \0 ip \0 uuid \0 properties-json
        int start = -1;
        int separators = 0;
        for (int i = 0; i < address.length(); i++) {
            if (address.charAt(i) == '\0' && ++separators == 3) {
                start = i + 1;
                break;
            }
        }
        if (start < 0 || address.indexOf(PROPERTY, start) < 0) {
            return -1;
        }

        try {
            final JsonElement element = JsonParser.parseString(address.substring(start));
            if (!element.isJsonArray()) {
                return -1;
            }

            final JsonArray properties = element.getAsJsonArray();
            for (final JsonElement property : properties) {
                if (property.isJsonObject()) {
                    final JsonObject object = property.getAsJsonObject();
                    final JsonElement name = object.get("name");
                    final JsonElement value = object.get("value");
                    if (name != null && value != null && PROPERTY.equals(name.getAsString())) {
                        return Integer.parseInt(value.getAsString());
                    }
                }
            }
        } catch (final RuntimeException e) {
            Via.getPlatform().getLogger().log(Level.FINE, "Malformed forwarded properties", e);
        }
        return -1;
    }

    /**
     * @param connection the connection, may be null
     * @return the version the API should report for the connection
     */
    public static ProtocolVersion apiVersion(final @Nullable UserConnection connection) {
        if (connection == null) {
            return ProtocolVersion.unknown;
        }

        final ProtocolVersion detected = connection.getProtocolInfo().protocolVersion();
        if (Via.getConfig() instanceof com.viaversion.viaversion.configuration.AbstractViaConfig config
            && config.archForwardedClientVersion() == Mode.TRUST) {
            final ForwardedClientVersion forwarded = connection.get(ForwardedClientVersion.class);
            if (forwarded != null) {
                return forwarded.protocolVersion();
            }
        }
        return detected;
    }
}
