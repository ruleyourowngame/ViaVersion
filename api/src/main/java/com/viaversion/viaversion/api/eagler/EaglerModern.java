/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.viaversion.viaversion.api.eagler;

import com.viaversion.viaversion.api.connection.ProtocolInfo;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.packet.Direction;
import com.viaversion.viaversion.api.protocol.packet.PacketType;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * ArchMC: modern features declared by Eaglercraft 1.8 and 1.12.2 clients ({@code eagler_modern} handshake profile
 * data, see the zeus {@code docs/modern-backports.md}). Via only keeps hex colors, shadow colors and long team text,
 * and only sends {@code eagler:modern} extension messages, to a connection whose client declared the matching bit.
 * Everyone else gets stock behavior.
 */
public final class EaglerModern {

    /**
     * JSON text may carry {@code "color":"#RRGGBB"}.
     */
    public static final int HEX_JSON = 1 << 0;
    /**
     * Legacy strings may carry {@code §x§R§R§G§G§B§B} and {@code §y§A§A§R§R§G§G§B§B}.
     */
    public static final int LEGACY_HEX = 1 << 1;
    /**
     * JSON text may carry {@code "shadow_color":<int ARGB>}.
     */
    public static final int SHADOW_COLOR = 1 << 2;
    /**
     * Team prefix/suffix, objective display names and sidebar entries up to 256 characters.
     */
    public static final int LONG_TEAM_TEXT = 1 << 3;
    /**
     * Extension messages {@code 0x10..0x12} (sidebar number formats).
     */
    public static final int SCORE_FORMAT = 1 << 4;
    /**
     * Extension message {@code 0x20} (1.8 boss bars).
     */
    public static final int BOSS_BAR = 1 << 5;
    /**
     * Extension messages {@code 0x01..0x05} for text, item and block displays.
     */
    public static final int DISPLAY_ENTITIES = 1 << 6;
    /**
     * Extension messages {@code 0x01..0x05} for interaction entities.
     */
    public static final int INTERACTION = 1 << 7;
    /**
     * Display glow color override, and on 1.8 the glowing outline (message {@code 0x06}).
     */
    public static final int GLOW = 1 << 8;

    /**
     * The clientbound plugin message channel of the extension messages.
     */
    public static final String CHANNEL = "eagler:modern";
    /**
     * The handshake profile data key the client declares its features with.
     */
    public static final String PROFILE_KEY = "eagler_modern";
    /**
     * The wire version this proxy understands.
     */
    public static final int VERSION = 1;
    /**
     * Debug override: {@code -Dviaversion.eaglerModern.forceFeatures=<int>} gives every 1.8/1.12.2 connection these
     * feature bits, whether or not the client declared any. Off by default.
     */
    public static final String FORCE_FEATURES_PROPERTY = "viaversion.eaglerModern.forceFeatures";

    private static final Map<UUID, Integer> PLAYERS = new ConcurrentHashMap<>();
    private static final ThreadLocal<@Nullable PacketWrapper> CURRENT = new ThreadLocal<>();
    private static volatile boolean enabled = true;
    private static volatile @Nullable Integer forcedFeatures = parseForced(System.getProperty(FORCE_FEATURES_PROPERTY));
    private static volatile @Nullable Function<UserConnection, @Nullable UUID> uuidResolver;

    private EaglerModern() {
    }

    /**
     * Records the features a player declared. An unknown version is ignored, so the player keeps stock behavior.
     *
     * @param player   the player's uuid
     * @param version  the wire version the client declared
     * @param features the declared feature bits
     */
    public static void set(final UUID player, final int version, final int features) {
        if (version != VERSION) {
            PLAYERS.remove(player);
            return;
        }
        PLAYERS.put(player, features);
    }

    public static void remove(final UUID player) {
        PLAYERS.remove(player);
    }

    /**
     * @param player the player's uuid
     * @return the feature bits the player declared, or -1 if none were recorded
     */
    public static int declared(final UUID player) {
        final Integer features = PLAYERS.get(player);
        return features != null ? features : -1;
    }

    /**
     * Parses the {@code eagler_modern} profile data ({@code u8 version}, {@code u32 featureBits} big endian).
     *
     * @param data the profile data value
     * @return the feature bits, or -1 if the value is malformed or of an unknown version
     */
    public static int parseProfileData(final byte @Nullable [] data) {
        if (data == null || data.length < 5 || (data[0] & 0xFF) != VERSION) {
            return -1;
        }
        return ((data[1] & 0xFF) << 24) | ((data[2] & 0xFF) << 16) | ((data[3] & 0xFF) << 8) | (data[4] & 0xFF);
    }

    /**
     * @param enabled false restores stock behavior for everyone (config {@code eagler-modern})
     */
    public static void setEnabled(final boolean enabled) {
        EaglerModern.enabled = enabled;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * @param features the bits every 1.8/1.12.2 connection gets, or null to use what clients declare
     */
    public static void setForcedFeatures(final @Nullable Integer features) {
        forcedFeatures = features;
    }

    /**
     * Sets how a platform finds the player of a connection whose {@link ProtocolInfo#getUuid()} is not known yet.
     *
     * @param resolver the resolver, or null
     */
    public static void setUuidResolver(final @Nullable Function<UserConnection, @Nullable UUID> resolver) {
        uuidResolver = resolver;
    }

    /**
     * @param user the connection
     * @return the feature bits the connection's client declared, 0 when unknown, disabled or not a 1.8/1.12.2 client
     */
    public static int features(final @Nullable UserConnection user) {
        if (!enabled || user == null) {
            return 0;
        }
        final EaglerModernStorage storage = user.get(EaglerModernStorage.class);
        if (storage != null) {
            return storage.features();
        }

        final ProtocolInfo info = user.getProtocolInfo();
        if (!isEaglerVersion(info.protocolVersion())) {
            return 0;
        }

        final Integer forced = forcedFeatures;
        if (forced != null) {
            user.put(new EaglerModernStorage(forced));
            return forced;
        }

        UUID uuid = info.getUuid();
        if (uuid == null) {
            final Function<UserConnection, UUID> resolver = uuidResolver;
            if (resolver != null) {
                try {
                    uuid = resolver.apply(user);
                } catch (final RuntimeException ignored) {
                    uuid = null;
                }
            }
            if (uuid == null) {
                return 0;
            }
        }

        final Integer features = PLAYERS.get(uuid);
        if (features == null) {
            // Not cached: the declaration may still be on its way (EaglerXServer fires its event asynchronously)
            return 0;
        }
        user.put(new EaglerModernStorage(features));
        return features;
    }

    /**
     * @param user the connection
     * @param bit  one or more feature bits
     * @return true if the connection's client declared all the given bits
     */
    public static boolean has(final @Nullable UserConnection user, final int bit) {
        return (features(user) & bit) == bit;
    }

    /**
     * @param version a client protocol version
     * @return true for the versions Eagler clients speak (1.8, 1.12.2)
     */
    public static boolean isEaglerVersion(final @Nullable ProtocolVersion version) {
        return version != null && (version.getVersion() == ProtocolVersion.v1_8.getVersion()
            || version.getVersion() == ProtocolVersion.v1_12_2.getVersion());
    }

    /**
     * Marks the packet this thread is transforming, so shared text helpers without a connection parameter (called
     * by ViaBackwards and ViaRewind) can check the connection's features.
     *
     * @return the previously marked packet, to pass to {@link #exit(PacketWrapper)}
     */
    public static @Nullable PacketWrapper enter(final PacketWrapper wrapper) {
        final PacketWrapper previous = CURRENT.get();
        CURRENT.set(wrapper);
        return previous;
    }

    public static void exit(final @Nullable PacketWrapper previous) {
        CURRENT.set(previous);
    }

    /**
     * @return the packet this thread is transforming, or null
     */
    public static @Nullable PacketWrapper current() {
        return CURRENT.get();
    }

    /**
     * @return the features of the connection whose packet this thread is transforming, 0 if none
     */
    public static int currentFeatures() {
        if (!enabled) {
            return 0;
        }
        final PacketWrapper wrapper = CURRENT.get();
        if (wrapper == null) {
            return 0;
        }
        // Text going to the server stays stock
        final PacketType type = wrapper.getPacketType();
        if (type != null && type.direction() == Direction.SERVERBOUND) {
            return 0;
        }
        return features(wrapper.user());
    }

    static @Nullable Integer parseForced(final @Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.decode(value.trim());
        } catch (final NumberFormatException e) {
            return null;
        }
    }
}
