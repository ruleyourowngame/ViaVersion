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
package com.viaversion.viaversion.protocols.eagler;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.minecraft.Vector3d;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes26_3;
import com.viaversion.viaversion.api.minecraft.entitydata.EntityData;
import com.viaversion.viaversion.api.minecraft.entitydata.types.EntityDataTypes26_3;
import com.viaversion.viaversion.api.minecraft.item.DataItem;
import com.viaversion.viaversion.api.minecraft.item.HashedItem;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.minecraft.item.StructuredItem;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataContainer;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataKey;
import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.rewriter.ItemRewriter;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.version.VersionedTypes;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import com.viaversion.viaversion.protocols.v26_2to26_3.Protocol26_2To26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPackets26_3;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.CodecException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feeds native 26.3 packets through a client-side (proxy to backend) pipeline of a 1.8 or 1.12.2 user and checks the
 * {@code eagler:modern} plugin messages that reach the platform's decoder, and what is left of the vanilla packets.
 */
class EaglerModernProtocolTest extends PlatformTestBase {
    private static final UUID ENTITY_UUID = new UUID(0x0123456789ABCDEFL, 0xFEDCBA9876543210L);
    private final List<EmbeddedChannel> channels = new ArrayList<>();

    @AfterEach
    void tearDown() {
        EaglerModern.setForcedFeatures(null);
        for (final EmbeddedChannel channel : channels) {
            channel.finish();
            Object leftover;
            while ((leftover = channel.readInbound()) != null) {
                ((ByteBuf) leftover).release();
            }
        }
    }

    @Test
    void displayLifecycleOn18() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_8, EaglerModern.DISPLAY_ENTITIES | EaglerModern.HEX_JSON);
        assertTrue(user.connection.getProtocolInfo().getPipeline().contains(EaglerModernProtocol.class));

        // Spawn: cancelled, SPAWN sent in the 1.8 plugin message format (0x3F)
        user.cancelled(packet(ClientboundPackets26_3.ADD_ENTITY, buf -> {
            Types.VAR_INT.writePrimitive(buf, 100);
            Types.UUID.write(buf, ENTITY_UUID);
            Types.VAR_INT.writePrimitive(buf, EntityTypes26_3.TEXT_DISPLAY.getId());
            buf.writeDouble(1.5).writeDouble(64).writeDouble(-3.25);
            Types.LOW_PRECISION_VECTOR.write(buf, Vector3d.ZERO);
            buf.writeByte(64); // Pitch: 90 degrees
            buf.writeByte(-128); // Yaw: -180 degrees
            buf.writeByte(0); // Head yaw
            Types.VAR_INT.writePrimitive(buf, 0);
        }));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x01);
            Types.VAR_INT.writePrimitive(b, 100);
            Types.UUID.write(b, ENTITY_UUID);
            b.writeByte(0);
            b.writeDouble(1.5).writeDouble(64).writeDouble(-3.25);
            b.writeFloat(-180F).writeFloat(90F);
        }), user.nextPayload(0x3F));

        // Data: text with hex kept for a HEX_JSON client, billboard, flags
        final CompoundTag text = new CompoundTag();
        text.putString("text", "Hi");
        text.putString("color", "#FF8800");
        user.cancelled(entityData(100, List.of(
            new EntityData(0, types().byteType, (byte) 0x20),
            new EntityData(15, types().byteType, (byte) 3),
            new EntityData(23, types().componentType, text),
            new EntityData(27, types().byteType, (byte) 0x01),
            new EntityData(5, types().booleanType, true) // No gravity: not a spec field
        )));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x02);
            Types.VAR_INT.writePrimitive(b, 100);
            b.writeByte(15).writeByte(0x20);
            b.writeByte(7).writeByte(3);
            b.writeByte(20);
            Types.STRING.write(b, clientJson(text, EaglerModern.DISPLAY_ENTITIES | EaglerModern.HEX_JSON, ProtocolVersion.v1_8));
            b.writeByte(24).writeByte(1);
            b.writeByte(0xFF);
        }), user.nextPayload(0x3F));

        // Relative move: absolute MOVE
        user.cancelled(packet(ClientboundPackets26_3.MOVE_ENTITY_POS, buf -> {
            Types.VAR_INT.writePrimitive(buf, 100);
            Types.VAR_INT.writePrimitive(buf, 1); // On ground, no steps
            buf.writeShort(4096).writeShort(-2048).writeShort(0);
        }));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x03);
            Types.VAR_INT.writePrimitive(b, 100);
            b.writeDouble(2.5).writeDouble(63.5).writeDouble(-3.25);
            b.writeFloat(-180F).writeFloat(90F);
            b.writeByte(1);
        }), user.nextPayload(0x3F));

        // Position sync with steps keeps the last position
        user.cancelled(packet(ClientboundPackets26_3.ENTITY_POSITION_SYNC, buf -> {
            Types.VAR_INT.writePrimitive(buf, 100);
            Types.VAR_INT.writePrimitive(buf, 1); // Steps
            Types.VAR_INT.writePrimitive(buf, 2);
            buf.writeDouble(5).writeDouble(6).writeDouble(7);
            Types.VAR_INT.writePrimitive(buf, 1);
            buf.writeDouble(8).writeDouble(9).writeDouble(10);
            Types.VAR_INT.writePrimitive(buf, 2);
            buf.writeFloat(45F).writeFloat(10F);
            buf.writeBoolean(false);
        }));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x03);
            Types.VAR_INT.writePrimitive(b, 100);
            b.writeDouble(8).writeDouble(9).writeDouble(10);
            b.writeFloat(45F).writeFloat(10F);
            b.writeByte(0);
        }), user.nextPayload(0x3F));

        // Remove: REMOVE for ours, the vanilla packet keeps the rest
        final ByteBuf remaining = user.passed(packet(ClientboundPackets26_3.REMOVE_ENTITIES, buf -> Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{7, 100})));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x04);
            Types.VAR_INT.writePrimitive(b, 1);
            Types.VAR_INT.writePrimitive(b, 100);
        }), user.nextPayload(0x3F));
        assertArrayEquals(bytes(packet(ClientboundPackets26_3.REMOVE_ENTITIES, buf -> Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{7}))), bytes(remaining));
        assertTrue(user.received.isEmpty());

        // Packets about an entity we no longer track pass untouched
        final ByteBuf move = packet(ClientboundPackets26_3.MOVE_ENTITY_ROT, buf -> {
            Types.VAR_INT.writePrimitive(buf, 100);
            buf.writeBoolean(true);
            buf.writeByte(1).writeByte(2);
        });
        final byte[] moveBytes = bytes(move);
        assertArrayEquals(moveBytes, bytes(user.passed(move)));
        assertTrue(user.received.isEmpty());
    }

    @Test
    void aVanillaSpawnReusingOurIdTakesItOver() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_8, EaglerModern.DISPLAY_ENTITIES);
        user.cancelled(addEntity(100, EntityTypes26_3.TEXT_DISPLAY.getId()));
        assertEquals(0x01, user.nextPayload(0x3F)[0]);

        // Same id, now a pig: the vanilla spawn passes and our display goes away
        final ByteBuf pig = addEntity(100, EntityTypes26_3.PIG.getId());
        final byte[] pigBytes = bytes(pig);
        assertArrayEquals(pigBytes, bytes(user.passed(pig)));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x04);
            Types.VAR_INT.writePrimitive(b, 1);
            Types.VAR_INT.writePrimitive(b, 100);
        }), user.nextPayload(0x3F));

        // The pig's packets reach the client untouched
        final ByteBuf data = entityData(100, List.of(new EntityData(0, types().byteType, (byte) 0)));
        final byte[] dataBytes = bytes(data);
        assertArrayEquals(dataBytes, bytes(user.passed(data)));
        final ByteBuf move = packet(ClientboundPackets26_3.MOVE_ENTITY_ROT, buf -> {
            Types.VAR_INT.writePrimitive(buf, 100);
            buf.writeBoolean(true);
            buf.writeByte(1).writeByte(2);
        });
        final byte[] moveBytes = bytes(move);
        assertArrayEquals(moveBytes, bytes(user.passed(move)));
        assertTrue(user.received.isEmpty());
    }

    @Test
    void interactionMountAndClickOn112() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_12_2, EaglerModern.INTERACTION);
        user.cancelled(addEntity(101, EntityTypes26_3.INTERACTION.getId()));
        final byte[] spawn = user.nextPayload(0x18); // 1.12.2 plugin message id
        assertEquals(0x01, spawn[0]);
        assertEquals(3, spawn[1 + 1 + 16]); // Kind after the id (1 byte varint) and uuid

        user.cancelled(entityData(101, List.of(
            new EntityData(8, types().floatType, 2F),
            new EntityData(9, types().floatType, 0.5F),
            new EntityData(10, types().booleanType, true)
        )));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x02);
            Types.VAR_INT.writePrimitive(b, 101);
            b.writeByte(40).writeFloat(2F);
            b.writeByte(41).writeFloat(0.5F);
            b.writeByte(42).writeBoolean(true);
            b.writeByte(0xFF);
        }), user.nextPayload(0x18));

        // A text display is not ours on an INTERACTION-only client
        final ByteBuf display = addEntity(102, EntityTypes26_3.TEXT_DISPLAY.getId());
        final byte[] displayBytes = bytes(display);
        assertArrayEquals(displayBytes, bytes(user.passed(display)));
        assertTrue(user.received.isEmpty());

        // Mount: MOUNT for our passenger, the vanilla packet keeps the others
        final ByteBuf passengers = user.passed(packet(ClientboundPackets26_3.SET_PASSENGERS, buf -> {
            Types.VAR_INT.writePrimitive(buf, 7);
            Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{101, 8});
        }));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x05);
            Types.VAR_INT.writePrimitive(b, 7);
            Types.VAR_INT.writePrimitive(b, 1);
            Types.VAR_INT.writePrimitive(b, 101);
        }), user.nextPayload(0x18));
        assertArrayEquals(bytes(packet(ClientboundPackets26_3.SET_PASSENGERS, buf -> {
            Types.VAR_INT.writePrimitive(buf, 7);
            Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{8});
        })), bytes(passengers));

        // Dismount: an empty MOUNT
        user.passed(packet(ClientboundPackets26_3.SET_PASSENGERS, buf -> {
            Types.VAR_INT.writePrimitive(buf, 7);
            Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{8});
        }));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x05);
            Types.VAR_INT.writePrimitive(b, 7);
            Types.VAR_INT.writePrimitive(b, 0);
        }), user.nextPayload(0x18));

        // A click on the interaction (interact at, with hit vector and hand) reaches the server unchanged
        final ByteBuf click = packet(ServerboundPackets26_3.INTERACT.getId(), buf -> {
            Types.VAR_INT.writePrimitive(buf, 101);
            Types.VAR_INT.writePrimitive(buf, 0); // Hand
            Types.LOW_PRECISION_VECTOR.write(buf, new Vector3d(0.25, 0.5, 0));
            buf.writeBoolean(false);
        });
        final byte[] clickBytes = bytes(click);
        user.connection.transformServerbound(click, CodecException::new);
        assertArrayEquals(clickBytes, bytes(click));
        final ByteBuf attack = packet(ServerboundPackets26_3.ATTACK.getId(), buf -> Types.VAR_INT.writePrimitive(buf, 101));
        final byte[] attackBytes = bytes(attack);
        user.connection.transformServerbound(attack, CodecException::new);
        assertArrayEquals(attackBytes, bytes(attack));
    }

    @Test
    void numberFormatsFollowTheirVanillaPacket() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_12_2, EaglerModern.SCORE_FORMAT);

        final CompoundTag style = new CompoundTag();
        style.putString("color", "#FFAA00");
        style.putBoolean("bold", true);
        final ByteBuf objective = packet(ClientboundPackets26_3.SET_OBJECTIVE, buf -> {
            Types.STRING.write(buf, "sidebar");
            buf.writeByte(0);
            Types.TRUSTED_TAG.write(buf, new StringTag("Stats"));
            Types.VAR_INT.writePrimitive(buf, 0);
            buf.writeBoolean(true);
            Types.VAR_INT.writePrimitive(buf, 1); // Styled
            Types.TRUSTED_TAG.write(buf, style);
        });
        final byte[] objectiveBytes = bytes(objective);
        user.cancelled(objective);
        assertArrayEquals(objectiveBytes, user.next(), "the vanilla objective goes first, unchanged");
        assertArrayEquals(payload(b -> {
            b.writeByte(0x10);
            Types.STRING.write(b, "sidebar");
            b.writeByte(2);
            Types.STRING.write(b, "{\"bold\":true,\"color\":\"gold\"}"); // No HEX_JSON: nearest legacy color
        }), user.nextPayload(0x18));

        final ByteBuf score = packet(ClientboundPackets26_3.SET_SCORE, buf -> {
            Types.STRING.write(buf, "Steve");
            Types.STRING.write(buf, "sidebar");
            Types.VAR_INT.writePrimitive(buf, 12);
            Types.TRUSTED_OPTIONAL_TAG.write(buf, new StringTag("Kills"));
            buf.writeBoolean(true);
            Types.VAR_INT.writePrimitive(buf, 2); // Fixed
            Types.TRUSTED_TAG.write(buf, new StringTag("12 kills"));
        });
        final byte[] scoreBytes = bytes(score);
        user.cancelled(score);
        assertArrayEquals(scoreBytes, user.next());
        assertArrayEquals(payload(b -> {
            b.writeByte(0x11);
            Types.STRING.write(b, "sidebar");
            Types.STRING.write(b, "Steve");
            b.writeBoolean(true);
            Types.STRING.write(b, clientJson(new StringTag("Kills"), EaglerModern.SCORE_FORMAT, ProtocolVersion.v1_12_2));
            b.writeBoolean(true);
            b.writeByte(3);
            Types.STRING.write(b, clientJson(new StringTag("12 kills"), EaglerModern.SCORE_FORMAT, ProtocolVersion.v1_12_2));
        }), user.nextPayload(0x18));

        final ByteBuf blankScore = packet(ClientboundPackets26_3.SET_SCORE, buf -> {
            Types.STRING.write(buf, "Alex");
            Types.STRING.write(buf, "sidebar");
            Types.VAR_INT.writePrimitive(buf, 3);
            buf.writeBoolean(false);
            buf.writeBoolean(false);
        });
        user.cancelled(blankScore);
        user.next();
        assertArrayEquals(payload(b -> {
            b.writeByte(0x11);
            Types.STRING.write(b, "sidebar");
            Types.STRING.write(b, "Alex");
            b.writeBoolean(false);
            b.writeBoolean(false);
        }), user.nextPayload(0x18));

        user.cancelled(packet(ClientboundPackets26_3.RESET_SCORE, buf -> {
            Types.STRING.write(buf, "Steve");
            Types.OPTIONAL_STRING.write(buf, "sidebar");
        }));
        user.next();
        assertArrayEquals(payload(b -> {
            b.writeByte(0x12);
            Types.STRING.write(b, "Steve");
            b.writeBoolean(true);
            Types.STRING.write(b, "sidebar");
        }), user.nextPayload(0x18));
    }

    @Test
    void bossBarOn18ReplacesTheVanillaPacket() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_8, EaglerModern.BOSS_BAR);
        user.cancelled(packet(ClientboundPackets26_3.BOSS_EVENT, buf -> {
            Types.UUID.write(buf, ENTITY_UUID);
            Types.VAR_INT.writePrimitive(buf, 0);
            Types.TRUSTED_TAG.write(buf, new StringTag("Boss"));
            buf.writeFloat(0.5F);
            Types.VAR_INT.writePrimitive(buf, 1);
            Types.VAR_INT.writePrimitive(buf, 2);
            buf.writeByte(1);
        }));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x20);
            Types.UUID.write(b, ENTITY_UUID);
            b.writeByte(0);
            Types.STRING.write(b, clientJson(new StringTag("Boss"), EaglerModern.BOSS_BAR, ProtocolVersion.v1_8));
            b.writeFloat(0.5F);
            Types.VAR_INT.writePrimitive(b, 1);
            Types.VAR_INT.writePrimitive(b, 2);
            b.writeByte(1);
        }), user.nextPayload(0x3F));
    }

    @Test
    void glowOn18ForVanillaEntities() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_8, EaglerModern.GLOW);
        final ByteBuf data = entityData(9, List.of(new EntityData(0, types().byteType, (byte) 0x40)));
        final byte[] dataBytes = bytes(data);
        assertArrayEquals(dataBytes, bytes(user.passed(data)));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x06);
            Types.VAR_INT.writePrimitive(b, 9);
            b.writeInt(-1);
        }), user.nextPayload(0x3F));

        user.passed(entityData(9, List.of(new EntityData(0, types().byteType, (byte) 0x40))));
        assertTrue(user.received.isEmpty(), "no message while the state stays the same");
        user.passed(entityData(9, List.of(new EntityData(0, types().byteType, (byte) 0))));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x06);
            Types.VAR_INT.writePrimitive(b, 9);
            b.writeInt(0);
        }), user.nextPayload(0x3F));
    }

    @Test
    void helloFollowsTheLogin() throws Exception {
        final TestUser user = user(ProtocolVersion.v1_8, EaglerModern.DISPLAY_ENTITIES | EaglerModern.HEX_JSON);
        final ByteBuf login = packet(ClientboundPackets26_3.LOGIN, buf -> buf.writeInt(42));
        final byte[] loginBytes = bytes(login);
        assertArrayEquals(loginBytes, bytes(user.passed(login)));
        assertTrue(user.received.isEmpty());
        user.passed(packet(ClientboundPackets26_3.KEEP_ALIVE, buf -> buf.writeLong(1)));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x00);
            b.writeByte(1);
            b.writeInt(EaglerModern.DISPLAY_ENTITIES | EaglerModern.HEX_JSON);
        }), user.nextPayload(0x3F));
        user.passed(packet(ClientboundPackets26_3.KEEP_ALIVE, buf -> buf.writeLong(2)));
        assertTrue(user.received.isEmpty(), "once per login");
    }

    @Test
    void itemsGoThroughTheUsersItemRewritersWithGlint() {
        final TestUser user = user(ProtocolVersion.v1_8, EaglerModern.DISPLAY_ENTITIES, new LegacyItemProtocol());
        final StructuredDataContainer data = new StructuredDataContainer();
        data.setIdLookup(Via.getManager().getProtocolManager().getProtocol(Protocol26_2To26_3.class), true);
        data.set(StructuredDataKey.ENCHANTMENT_GLINT_OVERRIDE, true);
        final EaglerModernPayload payload = new EaglerModernPayload();
        assertTrue(EaglerModernProtocol.writeData(payload, user.connection, user.connection.get(EaglerModernTracker.class), 5,
            EaglerModernProtocol.KIND_ITEM, List.of(new EntityData(23, types().itemType, new StructuredItem(900, 3, data)))));
        assertArrayEquals(payload(b -> {
            b.writeByte(0x02);
            Types.VAR_INT.writePrimitive(b, 5);
            b.writeByte(30);
            Types.VAR_INT.writePrimitive(b, 276); // Diamond sword, from the fake rewriter
            Types.VAR_INT.writePrimitive(b, 7);
            b.writeByte(3);
            b.writeBoolean(true);
            b.writeByte(0xFF);
        }), payload.bytes());
        payload.release();

        // Without a rewriter that reaches legacy ids: barrier; blocks without the flattening protocol: stone
        final TestUser bare = user(ProtocolVersion.v1_8, EaglerModern.DISPLAY_ENTITIES);
        assertEquals(EaglerModernLegacyIds.BARRIER_ITEM, EaglerModernLegacyIds.item(bare.connection, new StructuredItem(900, 1)).id());
        assertEquals(EaglerModernLegacyIds.LegacyItem.EMPTY, EaglerModernLegacyIds.item(bare.connection, StructuredItem.empty()));
        assertEquals(EaglerModernLegacyIds.STONE_BLOCK, EaglerModernLegacyIds.blockState(bare.connection, 1234));
    }

    @Test
    void noBitsMeansNoProtocol() {
        for (final int bits : new int[]{0, EaglerModern.HEX_JSON | EaglerModern.LEGACY_HEX | EaglerModern.SHADOW_COLOR | EaglerModern.LONG_TEAM_TEXT}) {
            final TestUser user = user(ProtocolVersion.v1_8, bits);
            assertFalse(user.connection.getProtocolInfo().getPipeline().contains(EaglerModernProtocol.class));
        }
        // BOSS_BAR is 1.8 only (1.12 keeps its native boss bar); GLOW carries the display glow color on 1.12 too
        assertFalse(user(ProtocolVersion.v1_12_2, EaglerModern.BOSS_BAR).connection.getProtocolInfo().getPipeline().contains(EaglerModernProtocol.class));
        assertTrue(user(ProtocolVersion.v1_12_2, EaglerModern.GLOW).connection.getProtocolInfo().getPipeline().contains(EaglerModernProtocol.class));
        // Only 26.3 servers
        EaglerModern.setForcedFeatures(EaglerModern.DISPLAY_ENTITIES);
        final TestUser older = new TestUser(ProtocolVersion.v1_8, ProtocolVersion.v26_2);
        assertFalse(EaglerModernProtocol.attachIfCapable(older.connection, ProtocolVersion.v26_2));
        // Only 1.8 and 1.12.2 clients
        final TestUser java = new TestUser(ProtocolVersion.v1_12_1, ProtocolVersion.v26_3);
        assertFalse(EaglerModernProtocol.attachIfCapable(java.connection, ProtocolVersion.v26_3));
        // Disabled by config
        EaglerModern.setEnabled(false);
        try {
            final TestUser disabled = new TestUser(ProtocolVersion.v1_8, ProtocolVersion.v26_3);
            assertFalse(EaglerModernProtocol.attachIfCapable(disabled.connection, ProtocolVersion.v26_3));
        } finally {
            EaglerModern.setEnabled(true);
        }
    }

    @Test
    void stockBytesWithoutTheProtocol() throws Exception {
        // Same packets through a pipeline with and without capable bits: without, nothing is emitted and every
        // packet comes out exactly as it went in
        final TestUser stock = user(ProtocolVersion.v1_8, 0);
        final List<ByteBuf> packets = List.of(
            addEntity(100, EntityTypes26_3.TEXT_DISPLAY.getId()),
            entityData(100, List.of(new EntityData(15, types().byteType, (byte) 3))),
            packet(ClientboundPackets26_3.BOSS_EVENT, buf -> {
                Types.UUID.write(buf, ENTITY_UUID);
                Types.VAR_INT.writePrimitive(buf, 1);
            }),
            packet(ClientboundPackets26_3.REMOVE_ENTITIES, buf -> Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{100}))
        );
        for (final ByteBuf packet : packets) {
            final byte[] in = bytes(packet);
            assertArrayEquals(in, bytes(stock.passed(packet)));
        }
        assertTrue(stock.received.isEmpty());
    }

    // Harness

    private static String clientJson(final com.viaversion.nbt.tag.Tag text, final int features, final ProtocolVersion version) {
        return com.viaversion.viaversion.eagler.EaglerModernText.toClientJson(text, features, version).toString();
    }

    private static EntityDataTypes26_3 types() {
        return VersionedTypes.V26_3.entityDataTypes;
    }

    private TestUser user(final ProtocolVersion version, final int bits, final Protocol<?, ?, ?, ?>... clientSide) {
        EaglerModern.setForcedFeatures(bits);
        final TestUser user = new TestUser(version, ProtocolVersion.v26_3);
        final ProtocolPipelineImpl pipeline = (ProtocolPipelineImpl) user.connection.getProtocolInfo().getPipeline();
        for (final Protocol<?, ?, ?, ?> protocol : clientSide) {
            pipeline.add(protocol);
        }
        EaglerModernProtocol.attachIfCapable(user.connection, ProtocolVersion.v26_3);
        return user;
    }

    private final class TestUser {
        final UserConnectionImpl connection;
        final List<ByteBuf> received = new ArrayList<>();

        TestUser(final ProtocolVersion client, final ProtocolVersion server) {
            final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
            channels.add(channel);
            channel.pipeline().addLast(Via.getManager().getInjector().getDecoderName(), new ChannelInboundHandlerAdapter());
            channel.pipeline().addLast("capture", new ChannelInboundHandlerAdapter() {
                @Override
                public void channelRead(final ChannelHandlerContext ctx, final Object msg) {
                    received.add((ByteBuf) msg);
                }
            });
            connection = new UserConnectionImpl(channel, true);
            connection.getProtocolInfo().setProtocolVersion(client);
            connection.getProtocolInfo().setServerProtocolVersion(server);
            connection.getProtocolInfo().setClientState(State.PLAY);
            connection.getProtocolInfo().setServerState(State.PLAY);
            new ProtocolPipelineImpl(connection);
        }

        void cancelled(final ByteBuf packet) {
            try {
                assertThrows(CodecException.class, () -> connection.transformClientbound(packet, CodecException::new));
            } finally {
                packet.release();
            }
        }

        ByteBuf passed(final ByteBuf packet) throws Exception {
            connection.transformClientbound(packet, CodecException::new);
            return packet;
        }

        byte[] next() {
            assertFalse(received.isEmpty(), "expected a packet");
            final ByteBuf packet = received.remove(0);
            try {
                return bytes(packet);
            } finally {
                packet.release();
            }
        }

        byte[] nextPayload(final int pluginMessageId) {
            final ByteBuf packet = Unpooled.wrappedBuffer(next());
            assertEquals(pluginMessageId, Types.VAR_INT.readPrimitive(packet));
            assertEquals(EaglerModern.CHANNEL, Types.STRING.read(packet));
            return bytes(packet);
        }
    }

    private static ByteBuf addEntity(final int id, final int type) {
        return packet(ClientboundPackets26_3.ADD_ENTITY, buf -> {
            Types.VAR_INT.writePrimitive(buf, id);
            Types.UUID.write(buf, ENTITY_UUID);
            Types.VAR_INT.writePrimitive(buf, type);
            buf.writeDouble(0).writeDouble(0).writeDouble(0);
            Types.LOW_PRECISION_VECTOR.write(buf, Vector3d.ZERO);
            buf.writeByte(0).writeByte(0).writeByte(0);
            Types.VAR_INT.writePrimitive(buf, 0);
        });
    }

    private static ByteBuf entityData(final int id, final List<EntityData> data) {
        return packet(ClientboundPackets26_3.SET_ENTITY_DATA, buf -> {
            Types.VAR_INT.writePrimitive(buf, id);
            VersionedTypes.V26_3.entityDataList().write(buf, data);
        });
    }

    private static ByteBuf packet(final ClientboundPackets26_3 type, final Consumer<ByteBuf> body) {
        return packet(type.getId(), body);
    }

    private static ByteBuf packet(final int id, final Consumer<ByteBuf> body) {
        final ByteBuf buf = Unpooled.buffer();
        Types.VAR_INT.writePrimitive(buf, id);
        body.accept(buf);
        return buf;
    }

    private static byte[] payload(final Consumer<ByteBuf> body) {
        final ByteBuf buf = Unpooled.buffer();
        body.accept(buf);
        return bytes(buf);
    }

    private static byte[] bytes(final ByteBuf buf) {
        final byte[] bytes = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), bytes);
        return bytes;
    }

    /**
     * Stands in for the protocols below 26.3 that turn a structured item into a legacy one.
     */
    private static final class LegacyItemProtocol extends AbstractProtocol<com.viaversion.viaversion.api.protocol.packet.ClientboundPacketType, com.viaversion.viaversion.api.protocol.packet.ClientboundPacketType,
        com.viaversion.viaversion.api.protocol.packet.ServerboundPacketType, com.viaversion.viaversion.api.protocol.packet.ServerboundPacketType> {
        private final ItemRewriter<LegacyItemProtocol> rewriter = new ItemRewriter<>() {
            @Override
            public @Nullable Item handleItemToClient(final UserConnection connection, final @Nullable Item item) {
                return item == null ? null : new DataItem(276, (byte) item.amount(), (short) 7, null);
            }

            @Override
            public @Nullable Item handleItemToServer(final UserConnection connection, final @Nullable Item item) {
                return item;
            }

            @Override
            public HashedItem handleHashedItem(final UserConnection connection, final HashedItem item) {
                return item;
            }

            @Override
            public void register() {
            }

            @Override
            public LegacyItemProtocol protocol() {
                return LegacyItemProtocol.this;
            }
        };

        @Override
        public ItemRewriter<LegacyItemProtocol> getItemRewriter() {
            return rewriter;
        }
    }

}
