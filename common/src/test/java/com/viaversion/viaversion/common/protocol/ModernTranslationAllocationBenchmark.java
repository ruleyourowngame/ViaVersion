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

import com.google.gson.JsonElement;
import com.sun.management.ThreadMXBean;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.minecraft.chunks.BaseChunk;
import com.viaversion.viaversion.api.minecraft.chunks.Chunk;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSectionImpl;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSectionLight;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.PaletteType;
import com.viaversion.viaversion.api.minecraft.entitydata.EntityData;
import com.viaversion.viaversion.api.minecraft.entitydata.types.EntityDataTypes1_9;
import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.packet.ClientboundPacketType;
import com.viaversion.viaversion.api.protocol.packet.PacketType;
import com.viaversion.viaversion.api.protocol.packet.ServerboundPacketType;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.packet.mapping.PacketMapping;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.chunk.ChunkType1_8;
import com.viaversion.viaversion.common.PlatformTestLoader;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import com.viaversion.viaversion.protocol.packet.PacketWrapperImpl;
import com.viaversion.viaversion.util.ComponentUtil;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.handler.codec.CodecException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Allocation (and illustrative CPU) of the clientbound translation paths that showed up on a 26.3 server translating
 * to older clients. Run it against the candidate and, with {@code -PmodernBaselineClasses}, against a baseline's
 * production classes. No test asserts on these numbers.
 */
public final class ModernTranslationAllocationBenchmark {
    private static final ThreadMXBean BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static volatile Object sink;
    private static int checksum;

    public static void main(final String[] args) throws Exception {
        PlatformTestLoader.ensureLoaded();
        BEAN.setThreadAllocatedMemoryEnabled(true);
        final int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        final ByteBufAllocator allocator = allocator();
        System.out.println("allocator " + allocator.getClass().getSimpleName() + ", java " + System.getProperty("java.version"));
        for (int round = 0; round < rounds; round++) {
            entityData();
            chunk(allocator);
            fullyReadPacket(allocator);
            packetTypeSteps();
            textComponents();
            System.out.println();
        }
        System.out.println("checksum " + checksum + " " + (sink != null));
        System.exit(0); // Via's scheduler threads would keep the JVM alive
    }

    /** Three protocol steps, each with a callback for every entry (like ViaBackwards' 1.20.3 and 1.13 rewriters) and a direct type mapping. */
    private static void entityData() {
        final List<EntityDataDirectFixture> steps = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final EntityDataDirectFixture rewriter = new EntityDataDirectFixture(false);
            rewriter.filter().mapDataType(id -> EntityDataTypes1_9.VAR_INT);
            rewriter.filter().handler((event, data) -> checksum += data.id() + event.entityId());
            steps.add(rewriter);
        }
        final List<EntityData> entries = EntityDataDirectFixture.entries(6);
        measure("entity data, 6 entries x 3 steps", "list", 200_000, () -> {
            for (final EntityDataDirectFixture step : steps) step.handleEntityData(1, entries, null);
        });
    }

    /** A full 1.8 chunk with eight sections and sky light, written into a reused pooled packet buffer. */
    private static void chunk(final ByteBufAllocator allocator) {
        final Random random = new Random(8);
        final ChunkSection[] sections = new ChunkSection[16];
        for (int s = 0; s < 8; s++) {
            final ChunkSectionImpl section = new ChunkSectionImpl(true);
            final DataPalette palette = section.palette(PaletteType.BLOCKS);
            palette.addId(0);
            for (int i = 0; i < ChunkSection.SIZE; i++) palette.setIdAt(i, random.nextInt(64) << 4);
            final byte[] light = new byte[ChunkSectionLight.LIGHT_LENGTH];
            random.nextBytes(light);
            section.getLight().setBlockLight(light);
            section.getLight().setSkyLight(light.clone());
            sections[s] = section;
        }
        final Chunk chunk = new BaseChunk(3, -4, true, false, 0xFF, sections, new int[256], new ArrayList<>());
        final ChunkType1_8 type = new ChunkType1_8(true);
        final ByteBuf output = allocator.directBuffer(256 * 1024);
        try {
            measure("1.8 chunk write, 8 sections", "chunk", 4_000, () -> {
                output.clear();
                type.write(output, chunk);
                checksum += output.writerIndex();
            });
        } finally {
            output.release();
        }
    }

    /** A packet whose handler reads all three fields and writes them back changed, so nothing is left unread. */
    private static void fullyReadPacket(final ByteBufAllocator allocator) {
        final UserConnectionImpl user = new UserConnectionImpl(new io.netty.channel.embedded.EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter()));
        user.getProtocolInfo().setProtocolVersion(ProtocolVersion.v26_3);
        user.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v26_3);
        user.getProtocolInfo().setClientState(State.PLAY);
        user.getProtocolInfo().setServerState(State.PLAY);
        final ReadAllProtocol protocol = new ReadAllProtocol();
        protocol.setServerVersion(ProtocolVersion.v26_3);
        protocol.setClientVersion(ProtocolVersion.v26_3);
        protocol.initialize();
        new ProtocolPipelineImpl(user).add(protocol);
        try {
            // A fresh pooled buffer per packet, like the encoder's
            measure("transform, packet read to the end", "packet", 500_000, () -> {
                final ByteBuf body = allocator.directBuffer(64);
                try {
                    Types.VAR_INT.writePrimitive(body, 7);
                    body.writeLong(1).writeLong(2).writeLong(3);
                    user.transformClientbound(body, CodecException::new);
                    checksum += body.writerIndex();
                } finally {
                    body.release();
                }
            });
        } finally {
            user.getChannel().close();
        }
    }

    /** Packet type mappings of 29 enum classes applied in turn, as a 29-step pipeline does. */
    private static void packetTypeSteps() throws ClassNotFoundException {
        final List<PacketMapping> mappings = new ArrayList<>();
        for (final String name : PACKET_ENUMS) {
            final Object[] constants = Class.forName("com.viaversion.viaversion.protocols." + name).getEnumConstants();
            mappings.add(PacketMapping.of((PacketType) constants[mappings.size() % constants.length], null));
        }
        final PacketWrapperImpl wrapper = new PacketWrapperImpl(0, null, null);
        measure("packet type, 29 mapping steps", "packet", 1_000_000, () -> {
            for (final PacketMapping mapping : mappings) {
                mapping.applyType(wrapper);
                checksum += wrapper.getId();
            }
        });
    }

    /** Entity names, team prefixes and titles as 1.20.3+ tags, turned back into JSON for older clients. */
    private static void textComponents() {
        final Tag[] tags = new Tag[8];
        for (int i = 0; i < tags.length; i++) {
            final CompoundTag name = new CompoundTag();
            name.putString("text", "");
            final CompoundTag rank = new CompoundTag();
            rank.putString("text", "[VIP] ");
            rank.putString("color", "green");
            rank.putBoolean("bold", true);
            final CompoundTag player = new CompoundTag();
            player.putString("text", "Player" + i);
            player.putString("color", "white");
            name.put("extra", new ListTag<>(List.of(rank, player)));
            tags[i] = name;
        }
        final int[] next = new int[1];
        measure("tag to JSON, 8 recurring names", "name", 200_000, () -> {
            final JsonElement json = ComponentUtil.tagToJson(tags[next[0]++ & 7]);
            checksum += json.isJsonObject() ? 1 : 0;
        });
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void measure(final String name, final String unit, final int count, final Body body) {
        try {
            for (int i = 0; i < count; i++) body.run(); // Warm up
            final long thread = Thread.currentThread().getId();
            final long allocatedBefore = BEAN.getThreadAllocatedBytes(thread);
            final long start = System.nanoTime();
            for (int i = 0; i < count; i++) body.run();
            final long elapsed = System.nanoTime() - start;
            final long allocated = BEAN.getThreadAllocatedBytes(thread) - allocatedBefore;
            System.out.printf("%-36s %10.1f B/%s %10.1f ns/%s%n", name, (double) allocated / count, unit, (double) elapsed / count, unit);
        } catch (final Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static ByteBufAllocator allocator() {
        try {
            // Netty 4.2's default; the compile-time Netty 4.0 does not have it
            return (ByteBufAllocator) Class.forName("io.netty.buffer.AdaptiveByteBufAllocator").getConstructor().newInstance();
        } catch (final ReflectiveOperationException e) {
            return PooledByteBufAllocator.DEFAULT;
        }
    }

    static final class ReadAllProtocol extends AbstractProtocol<ClientboundPacketType, ClientboundPacketType,
        ServerboundPacketType, ServerboundPacketType> {
        @Override
        protected void applySharedRegistrations() {
        }

        @Override
        protected void registerPackets() {
            registerClientbound(State.PLAY, 7, 8, wrapper -> {
                for (int i = 0; i < 3; i++) wrapper.write(Types.LONG, wrapper.read(Types.LONG) + 1);
            });
        }
    }

    private static final String[] PACKET_ENUMS = {
        "v1_8to1_9.packet.ClientboundPackets1_8", "v1_8to1_9.packet.ClientboundPackets1_9",
        "v1_9_1to1_9_3.packet.ClientboundPackets1_9_3", "v1_11_1to1_12.packet.ClientboundPackets1_12",
        "v1_12to1_12_1.packet.ClientboundPackets1_12_1", "v1_12_2to1_13.packet.ClientboundPackets1_13",
        "v1_13_2to1_14.packet.ClientboundPackets1_14", "v1_14_3to1_14_4.packet.ClientboundPackets1_14_4",
        "v1_14_4to1_15.packet.ClientboundPackets1_15", "v1_15_2to1_16.packet.ClientboundPackets1_16",
        "v1_16_1to1_16_2.packet.ClientboundPackets1_16_2", "v1_16_4to1_17.packet.ClientboundPackets1_17",
        "v1_17to1_17_1.packet.ClientboundPackets1_17_1", "v1_17_1to1_18.packet.ClientboundPackets1_18",
        "v1_18_2to1_19.packet.ClientboundPackets1_19", "v1_19to1_19_1.packet.ClientboundPackets1_19_1",
        "v1_19_1to1_19_3.packet.ClientboundPackets1_19_3", "v1_19_3to1_19_4.packet.ClientboundPackets1_19_4",
        "v1_20to1_20_2.packet.ClientboundPackets1_20_2", "v1_20_2to1_20_3.packet.ClientboundPackets1_20_3",
        "v1_20_3to1_20_5.packet.ClientboundPackets1_20_5", "v1_20_5to1_21.packet.ClientboundPackets1_21",
        "v1_21to1_21_2.packet.ClientboundPackets1_21_2", "v1_21_4to1_21_5.packet.ClientboundPackets1_21_5",
        "v1_21_5to1_21_6.packet.ClientboundPackets1_21_6", "v1_21_7to1_21_9.packet.ClientboundPackets1_21_9",
        "v1_21_9to1_21_11.packet.ClientboundPackets1_21_11", "v1_21_11to26_1.packet.ClientboundPackets26_1",
        "v26_2to26_3.packet.ClientboundPackets26_3"
    };
}
