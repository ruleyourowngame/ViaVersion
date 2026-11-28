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
package com.viaversion.viaversion.common.protocol;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.packet.PacketType;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.packet.mapping.PacketMapping;
import com.viaversion.viaversion.api.protocol.packet.mapping.PacketMappings;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.protocol.packet.PacketWrapperImpl;
import com.viaversion.viaversion.protocols.v1_21_11to26_1.packet.ClientboundPackets26_1;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Packet type mappings hand the wrapper the mapped type's id they computed once; the result must be what
 * {@link PacketWrapper#setPacketType(PacketType)} gives, which asks the type for its id on every packet.
 */
class PacketTypeIdTest extends PlatformTestBase {

    @Test
    void everyRegisteredMappingSetsTheSameTypeAndIdAsBefore() throws Exception {
        final Field clientbound = AbstractProtocol.class.getDeclaredField("clientboundMappings");
        final Field serverbound = AbstractProtocol.class.getDeclaredField("serverboundMappings");
        clientbound.setAccessible(true);
        serverbound.setAccessible(true);
        int typed = 0;
        for (final Protocol<?, ?, ?, ?> protocol : Via.getManager().getProtocolManager().getProtocols()) {
            if (!(protocol instanceof AbstractProtocol<?, ?, ?, ?> abstractProtocol)) continue;
            for (final Field field : new Field[]{clientbound, serverbound}) {
                final PacketMappings mappings = (PacketMappings) field.get(abstractProtocol);
                for (final State state : State.values()) {
                    for (int id = 0; id < 256; id++) {
                        final PacketMapping mapping = mappings.mappedPacket(state, id);
                        if (mapping == null) continue;
                        final PacketType mappedType = mappedType(mapping);
                        final PacketWrapperImpl actual = new PacketWrapperImpl(id, null, null);
                        final PacketWrapperImpl expected = new PacketWrapperImpl(id, null, null);
                        mapping.applyType(actual);
                        if (mappedType != null) {
                            expected.setPacketType(mappedType);
                            typed++;
                        } else if (!isTypeMapping(mapping)) {
                            mapping.applyType(expected); // Id mappings are unchanged
                        }
                        final String where = protocol.getClass().getSimpleName() + " " + field.getName() + " " + state + " " + id;
                        assertSame(expected.getPacketType(), actual.getPacketType(), where);
                        assertEquals(expected.getId(), actual.getId(), where);
                    }
                }
            }
        }
        assertTrue(typed > 1000, "expected the loaded protocols' type mappings, got " + typed);
    }

    @Test
    void subclassOverridesOfSetPacketTypeStillRun() {
        final List<PacketType> seen = new ArrayList<>();
        final PacketWrapperImpl wrapper = new PacketWrapperImpl(0, null, null) {
            @Override
            public void setPacketType(final PacketType packetType) {
                seen.add(packetType);
                super.setPacketType(packetType);
            }
        };
        PacketMapping.of(ClientboundPackets26_1.SET_ENTITY_DATA, null).applyType(wrapper);
        assertEquals(List.of(ClientboundPackets26_1.SET_ENTITY_DATA), seen);
        assertEquals(ClientboundPackets26_1.SET_ENTITY_DATA.getId(), wrapper.getId());
    }

    @Test
    void otherWrappersGetTheSingleArgumentCall() {
        final List<Object> calls = new ArrayList<>();
        final InvocationHandler handler = (proxy, method, args) -> {
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
            calls.add(method.getName() + " " + List.of(args));
            return null;
        };
        final PacketWrapper wrapper = (PacketWrapper) Proxy.newProxyInstance(PacketWrapper.class.getClassLoader(),
            new Class<?>[]{PacketWrapper.class}, handler);
        PacketMapping.of(ClientboundPackets26_1.LEVEL_CHUNK_WITH_LIGHT, null).applyType(wrapper);
        assertEquals(List.of("setPacketType [" + ClientboundPackets26_1.LEVEL_CHUNK_WITH_LIGHT + "]"), calls);
    }

    private static boolean isTypeMapping(final PacketMapping mapping) {
        return mapping.getClass().getSimpleName().equals("PacketTypeMapping");
    }

    private static PacketType mappedType(final PacketMapping mapping) throws ReflectiveOperationException {
        if (!isTypeMapping(mapping)) return null;
        final Field field = mapping.getClass().getDeclaredField("mappedPacketType");
        field.setAccessible(true);
        return (PacketType) field.get(mapping);
    }
}
