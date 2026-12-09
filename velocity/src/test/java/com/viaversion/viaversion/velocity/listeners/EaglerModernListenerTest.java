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
package com.viaversion.viaversion.velocity.listeners;

import com.velocitypowered.api.proxy.Player;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class EaglerModernListenerTest {

    private final UUID player = UUID.randomUUID();

    @AfterEach
    void reset() {
        EaglerModern.remove(player);
    }

    @Test
    void readsTheProfileDataFromTheEvent() throws Exception {
        final EaglerModernListener listener = new EaglerModernListener(FakeEvent.class, FakePlayer.class, Logger.getAnonymousLogger());
        listener.onInitializePlayer(new FakeEvent(new FakePlayer(player), Map.of("eagler_modern", new byte[]{1, 0, 0, 0, 0x21})));
        Assertions.assertTrue(stored(player, EaglerModern.HEX_JSON | EaglerModern.BOSS_BAR));

        // A later join without the entry (or a null map, as EaglerXServer passes when there is no extra data) clears it
        listener.onInitializePlayer(new FakeEvent(new FakePlayer(player), null));
        Assertions.assertFalse(stored(player, EaglerModern.HEX_JSON));
    }

    @Test
    void ignoresMalformedEntries() {
        EaglerModernListener.accept(player, Map.of("eagler_modern", new byte[]{9, 0, 0, 0, 1}));
        Assertions.assertFalse(stored(player, EaglerModern.HEX_JSON));
        EaglerModernListener.accept(player, Map.of("eagler_modern", "nope"));
        Assertions.assertFalse(stored(player, EaglerModern.HEX_JSON));
    }

    @Test
    void aKickedOldConnectionKeepsTheRejoinsFeatures() {
        final Player ghost = player(player);
        final Player rejoin = player(player);
        // The rejoin declares its features, then registering it kicks the ghost, whose disconnect fires afterwards
        EaglerModernListener.accept(player, Map.of("eagler_modern", new byte[]{1, 0, 0, 0, 0x01}));
        EaglerModernListener.onDisconnect(ghost, rejoin);
        Assertions.assertTrue(stored(player, EaglerModern.HEX_JSON));

        // A rejected duplicate login leaves the online player's features too
        EaglerModernListener.onDisconnect(player(player), rejoin);
        Assertions.assertTrue(stored(player, EaglerModern.HEX_JSON));

        // The player itself leaving forgets them
        EaglerModernListener.onDisconnect(rejoin, rejoin);
        Assertions.assertFalse(stored(player, EaglerModern.HEX_JSON));
        EaglerModernListener.accept(player, Map.of("eagler_modern", new byte[]{1, 0, 0, 0, 0x01}));
        EaglerModernListener.onDisconnect(rejoin, null);
        Assertions.assertFalse(stored(player, EaglerModern.HEX_JSON));
    }

    private static Player player(final UUID uuid) {
        return (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> uuid;
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> null;
        });
    }

    @Test
    void doesNotRegisterWithoutEaglerXServer() throws Exception {
        Assertions.assertThrows(ClassNotFoundException.class, () -> Class.forName(EaglerModernListener.EVENT_CLASS));
    }

    private static boolean stored(final UUID uuid, final int bits) {
        final int features = EaglerModern.declared(uuid);
        return features != -1 && (features & bits) == bits;
    }

    public record FakePlayer(UUID uuid) {
        public UUID getUniqueId() {
            return uuid;
        }
    }

    public record FakeEvent(FakePlayer player, Map<String, byte[]> extra) {
        public FakePlayer getPlayer() {
            return player;
        }

        public Map<String, byte[]> getExtraProfileData() {
            return extra;
        }
    }
}
