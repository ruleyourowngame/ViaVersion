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
package com.viaversion.viaversion.eagler;

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.eagler.EaglerModernStorage;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EaglerModernTest extends PlatformTestBase {

    private final UUID player = UUID.randomUUID();

    @AfterEach
    void reset() {
        EaglerModern.remove(player);
        EaglerModern.setEnabled(true);
        EaglerModern.setForcedFeatures(null);
        EaglerModern.setUuidResolver(null);
    }

    static UserConnection user(final ProtocolVersion clientVersion, final UUID uuid) {
        final UserConnectionImpl user = new UserConnectionImpl(new EmbeddedChannel(new ChannelInboundHandlerAdapter()), true);
        user.getProtocolInfo().setProtocolVersion(clientVersion);
        user.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v26_3);
        user.getProtocolInfo().setUuid(uuid);
        return user;
    }

    @Test
    void parsesProfileData() {
        assertEquals(0x1FF, EaglerModern.parseProfileData(new byte[]{1, 0, 0, 1, (byte) 0xFF}));
        assertEquals(0x80000001, EaglerModern.parseProfileData(new byte[]{1, (byte) 0x80, 0, 0, 1, 99}));
        assertEquals(-1, EaglerModern.parseProfileData(new byte[]{2, 0, 0, 0, 1}));
        assertEquals(-1, EaglerModern.parseProfileData(new byte[]{1, 0, 0}));
        assertEquals(-1, EaglerModern.parseProfileData(null));
    }

    @Test
    void declaredFeaturesReachEaglerVersionsOnly() {
        EaglerModern.set(player, 1, EaglerModern.HEX_JSON | EaglerModern.BOSS_BAR);

        final UserConnection legacy = user(ProtocolVersion.v1_8, player);
        assertTrue(EaglerModern.has(legacy, EaglerModern.HEX_JSON));
        assertTrue(EaglerModern.has(legacy, EaglerModern.BOSS_BAR));
        assertFalse(EaglerModern.has(legacy, EaglerModern.SHADOW_COLOR));
        assertFalse(EaglerModern.has(legacy, EaglerModern.HEX_JSON | EaglerModern.SHADOW_COLOR));
        assertEquals(EaglerModern.HEX_JSON | EaglerModern.BOSS_BAR, legacy.get(EaglerModernStorage.class).features());

        assertTrue(EaglerModern.has(user(ProtocolVersion.v1_12_2, player), EaglerModern.HEX_JSON));
        assertEquals(0, EaglerModern.features(user(ProtocolVersion.v1_21_11, player)));
        assertEquals(0, EaglerModern.features(user(ProtocolVersion.v1_12_1, player)));
    }

    @Test
    void unknownPlayersAreNotCached() {
        final UserConnection user = user(ProtocolVersion.v1_8, player);
        assertEquals(0, EaglerModern.features(user));
        assertNull(user.get(EaglerModernStorage.class));

        // EaglerXServer fires its event asynchronously: a later declaration still applies
        EaglerModern.set(player, 1, EaglerModern.LEGACY_HEX);
        assertEquals(EaglerModern.LEGACY_HEX, EaglerModern.features(user));
    }

    @Test
    void unknownVersionsAndRemovalGiveStockBehavior() {
        EaglerModern.set(player, 2, EaglerModern.HEX_JSON);
        assertEquals(0, EaglerModern.features(user(ProtocolVersion.v1_8, player)));

        EaglerModern.set(player, 1, EaglerModern.HEX_JSON);
        EaglerModern.remove(player);
        assertEquals(0, EaglerModern.features(user(ProtocolVersion.v1_8, player)));
    }

    @Test
    void disabledGivesStockBehavior() {
        EaglerModern.set(player, 1, EaglerModern.HEX_JSON);
        final UserConnection user = user(ProtocolVersion.v1_8, player);
        EaglerModern.setEnabled(false);
        assertEquals(0, EaglerModern.features(user));
        EaglerModern.setEnabled(true);
        assertEquals(EaglerModern.HEX_JSON, EaglerModern.features(user));
    }

    @Test
    void forcedFeaturesApplyToEveryEaglerVersion() {
        EaglerModern.setForcedFeatures(0x1FF);
        assertEquals(0x1FF, EaglerModern.features(user(ProtocolVersion.v1_8, UUID.randomUUID())));
        assertEquals(0x1FF, EaglerModern.features(user(ProtocolVersion.v1_12_2, UUID.randomUUID())));
        assertEquals(0, EaglerModern.features(user(ProtocolVersion.v26_3, UUID.randomUUID())));
    }

    @Test
    void resolverFindsThePlayerBeforeLogin() {
        EaglerModern.set(player, 1, EaglerModern.GLOW);
        final UserConnection user = user(ProtocolVersion.v1_8, null);
        assertEquals(0, EaglerModern.features(user));
        EaglerModern.setUuidResolver(connection -> player);
        assertEquals(EaglerModern.GLOW, EaglerModern.features(user));
    }
}
