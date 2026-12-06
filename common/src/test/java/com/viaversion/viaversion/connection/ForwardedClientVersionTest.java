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

import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.common.PlatformTestBase;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ForwardedClientVersionTest extends PlatformTestBase {

    private static final String PREFIX = "legacy-fluid\0" + "10.0.0.1\0" + "0123456789abcdef0123456789abcdef\0";

    @Test
    void readsTheForwardedProperty() {
        String props = "[{\"name\":\"textures\",\"value\":\"abc\",\"signature\":\"def\"},{\"name\":\"arch_client_protocol\",\"value\":\"47\"}]";
        assertEquals(47, ForwardedClientVersion.parse(PREFIX + props));
    }

    @Test
    void ignoresAddressesWithoutIt() {
        assertEquals(-1, ForwardedClientVersion.parse("play.arch.mc"));
        assertEquals(-1, ForwardedClientVersion.parse(PREFIX + "[{\"name\":\"textures\",\"value\":\"abc\"}]"));
        assertEquals(-1, ForwardedClientVersion.parse("host\0ip\0uuid"));
    }

    @Test
    void ignoresMalformedProperties() {
        assertEquals(-1, ForwardedClientVersion.parse(PREFIX + "[{\"name\":\"arch_client_protocol\",\"value\":\"x\"}]"));
        assertEquals(-1, ForwardedClientVersion.parse(PREFIX + "{arch_client_protocol"));
        assertEquals(-1, ForwardedClientVersion.parse(PREFIX + "{\"arch_client_protocol\":47}"));
    }

    @Test
    void storesTheVersionOnTheConnection() {
        UserConnectionImpl user = new UserConnectionImpl(new EmbeddedChannel(new ChannelInboundHandlerAdapter()), false);
        user.getProtocolInfo().setProtocolVersion(ProtocolVersion.v1_21_11);
        user.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v1_21_11);
        ForwardedClientVersion.onHandshake(user, PREFIX + "[{\"name\":\"arch_client_protocol\",\"value\":\"47\"}]",
            ForwardedClientVersion.Mode.COMPARE);
        assertEquals(ProtocolVersion.v1_8, user.get(ForwardedClientVersion.class).protocolVersion());

        UserConnectionImpl plain = new UserConnectionImpl(new EmbeddedChannel(new ChannelInboundHandlerAdapter()), false);
        ForwardedClientVersion.onHandshake(plain, "play.arch.mc", ForwardedClientVersion.Mode.TRUST);
        assertNull(plain.get(ForwardedClientVersion.class));
    }

    @Test
    void ignoresThePropertyWithoutProxyForwarding() {
        try {
            ForwardedClientVersion.setForwardingCheck(() -> false);
            UserConnectionImpl user = new UserConnectionImpl(new EmbeddedChannel(new ChannelInboundHandlerAdapter()), false);
            ForwardedClientVersion.onHandshake(user, PREFIX + "[{\"name\":\"arch_client_protocol\",\"value\":\"47\"}]",
                ForwardedClientVersion.Mode.TRUST);
            assertNull(user.get(ForwardedClientVersion.class));
        } finally {
            ForwardedClientVersion.setForwardingCheck(() -> true);
        }
    }

    @Test
    void parsesModes() {
        assertEquals(ForwardedClientVersion.Mode.TRUST, ForwardedClientVersion.Mode.parse(" Trust "));
        assertEquals(ForwardedClientVersion.Mode.OFF, ForwardedClientVersion.Mode.parse(null));
        assertEquals(ForwardedClientVersion.Mode.OFF, ForwardedClientVersion.Mode.parse("bogus"));
    }
}
