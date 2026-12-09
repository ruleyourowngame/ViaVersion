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
package com.viaversion.viaversion.velocity.platform;

import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.configuration.AbstractViaConfig;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

public class VelocityViaConfig extends AbstractViaConfig {
    private int velocityPingInterval;
    private boolean velocityPingSave;
    private Map<String, Integer> velocityServerProtocols;
    private boolean archProxyTranslation;
    private List<Map.Entry<Pattern, ProtocolVersion>> archTranslatedServers = List.of();
    private boolean eaglerModern;

    public VelocityViaConfig(File folder, Logger logger) {
        super(new File(folder, "config.yml"), logger);
    }

    @Override
    protected void loadFields() {
        super.loadFields();
        velocityPingInterval = getInt("velocity-ping-interval", 60);
        velocityPingSave = getBoolean("velocity-ping-save", true);
        velocityServerProtocols = get("velocity-servers", new HashMap<>());
        archProxyTranslation = getBoolean("arch-proxy-translation", false);
        archTranslatedServers = parseTranslatedServers(get("arch-proxy-translation-servers", new LinkedHashMap<>()));
        eaglerModern = getBoolean("eagler-modern", true);
        EaglerModern.setEnabled(eaglerModern);
    }

    @Override
    protected void handleConfig(Map<String, Object> config) {
        // Parse servers
        Map<String, Object> servers;
        if (config.get("velocity-servers") instanceof Map velocityServers) {
            servers = velocityServers;
        } else {
            servers = new HashMap<>();
        }
        // Convert any bad Protocol Ids
        for (Map.Entry<String, Object> entry : new HashSet<>(servers.entrySet())) {
            if (!(entry.getValue() instanceof Integer)) {
                if (entry.getValue() instanceof String protocol) {
                    ProtocolVersion found = ProtocolVersion.getClosest(protocol);
                    if (found != null) {
                        servers.put(entry.getKey(), found.getVersion());
                    } else {
                        servers.remove(entry.getKey()); // Remove!
                    }
                } else {
                    servers.remove(entry.getKey()); // Remove!
                }
            }
        }
        // Ensure default exists
        if (!servers.containsKey("default")) {
            // Side note: This doesn't use ProtocolRegistry as it doesn't know the protocol version at boot.
            try {
                servers.put("default", VelocityViaInjector.getLowestSupportedProtocolVersion());
            } catch (Exception e) {
                // Something went very wrong
                e.printStackTrace();
            }
        }
        // Put back
        config.put("velocity-servers", servers);
    }

    private List<Map.Entry<Pattern, ProtocolVersion>> parseTranslatedServers(final Map<?, ?> servers) {
        final List<Map.Entry<Pattern, ProtocolVersion>> result = new ArrayList<>(servers.size());
        for (final Map.Entry<?, ?> entry : servers.entrySet()) {
            final ProtocolVersion version = parseTranslatedVersion(entry.getValue());
            if (version == null || !version.isKnown()) {
                logger.warning("Ignoring arch-proxy-translation-servers entry " + entry.getKey() + ": unknown version " + entry.getValue());
                continue;
            }
            result.add(Map.entry(glob(String.valueOf(entry.getKey())), version));
        }
        return List.copyOf(result);
    }

    /**
     * A whole number is a protocol id; anything else is a version name. YAML reads an unquoted {@code 1.8} or
     * {@code 26.3} as a double, which goes by its name too (quote names like "1.20" whose trailing zero matters).
     */
    static @Nullable ProtocolVersion parseTranslatedVersion(final Object value) {
        if (value instanceof Integer || value instanceof Long) {
            return ProtocolVersion.getProtocol(((Number) value).intValue());
        }
        return ProtocolVersion.getClosest(String.valueOf(value));
    }

    static Pattern glob(final String glob) {
        final StringBuilder regex = new StringBuilder();
        for (final String part : glob.split("\\*", -1)) {
            if (!regex.isEmpty()) {
                regex.append(".*");
            }
            regex.append(Pattern.quote(part));
        }
        return Pattern.compile(regex.toString());
    }

    /**
     * Whether this proxy translates for the servers in {@code arch-proxy-translation-servers}. Off, every backend
     * connection speaks the client's own protocol and the backend translates (the pre-proxy-translation setup).
     *
     * @return true if proxy translation is enabled
     */
    public boolean isArchProxyTranslation() {
        return archProxyTranslation;
    }

    /**
     * @param serverName a registered server's name
     * @return the protocol the first matching {@code arch-proxy-translation-servers} pattern pins the server to,
     * or null if no pattern matches (the client's own protocol is forwarded)
     */
    public @Nullable ProtocolVersion archTranslatedServerProtocol(final String serverName) {
        for (final Map.Entry<Pattern, ProtocolVersion> entry : archTranslatedServers) {
            if (entry.getKey().matcher(serverName).matches()) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * Whether Eaglercraft 1.8/1.12.2 clients that declare {@code eagler_modern} features get them. Off, everyone gets
     * stock behavior.
     *
     * @return true if enabled
     */
    public boolean isEaglerModern() {
        return eaglerModern;
    }

    @Override
    public List<String> getUnsupportedOptions() {
        return BUKKIT_ONLY_OPTIONS;
    }

    @Override
    public Set<String> getSectionsWithModifiableKeys() {
        return Set.of("velocity-servers", "arch-proxy-translation-servers");
    }

    /**
     * What is the interval for checking servers via ping
     * -1 for disabled
     *
     * @return Ping interval in seconds
     */
    public int getVelocityPingInterval() {
        return velocityPingInterval;
    }

    /**
     * Should the velocity ping be saved to the config on change.
     *
     * @return True if it should save
     */
    public boolean isVelocityPingSave() {
        return velocityPingSave;
    }

    /**
     * Get the listed server protocols in the config.
     * default will be listed as default.
     *
     * @return Map of String, Integer
     */
    public Map<String, Integer> getVelocityServerProtocols() {
        return velocityServerProtocols;
    }
}
