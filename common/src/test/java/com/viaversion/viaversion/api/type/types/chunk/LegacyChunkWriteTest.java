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
package com.viaversion.viaversion.api.type.types.chunk;

import com.viaversion.viaversion.api.minecraft.chunks.BaseChunk;
import com.viaversion.viaversion.api.minecraft.chunks.Chunk;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSectionImpl;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSectionLight;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSectionLightImpl;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.NibbleArray;
import com.viaversion.viaversion.api.minecraft.chunks.PaletteType;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.common.PlatformTestBase;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 1.8 chunk writes must produce the bytes the previous implementation produced. {@link Reference} is a verbatim copy
 * of the previous {@code ChunkType1_8.write}/{@code serialize} and {@code BulkChunkType1_8.write}.
 */
class LegacyChunkWriteTest extends PlatformTestBase {

    private static final List<Supplier<ByteBuf>> OUTPUTS = List.of(
        () -> Unpooled.buffer(1),
        () -> Unpooled.buffer(300_000),
        () -> Unpooled.directBuffer(16),
        () -> PooledByteBufAllocator.DEFAULT.buffer(64),
        () -> PooledByteBufAllocator.DEFAULT.directBuffer(64),
        () -> Unpooled.buffer().writeBytes(new byte[]{1, 2, 3, 4, 5}) // Data already ahead of the chunk
    );

    @Test
    void singleChunksMatchReference() {
        final Random random = new Random(0x18C4);
        for (int trial = 0; trial < 400; trial++) {
            final Chunk chunk = randomChunk(random, trial, true);
            final boolean sky = random.nextBoolean();
            final byte[] expected = referenceWrite(out -> Reference.write(out, chunk));
            for (final Supplier<ByteBuf> outputs : OUTPUTS) {
                final ByteBuf output = outputs.get();
                try {
                    final int start = output.writerIndex();
                    new ChunkType1_8(sky).write(output, chunk);
                    assertArrayEquals(expected, bytes(output, start), "trial " + trial);
                } finally {
                    output.release();
                }
            }
            assertArrayEquals(Reference.serialize(chunk), ChunkType1_8.serialize(chunk), "serialize, trial " + trial);
            // Standard sections take the direct path: the precomputed length is the written one
            assertEquals(Reference.serialize(chunk).length, ChunkType1_8.serializedSize(chunk), "size, trial " + trial);
        }
    }

    @Test
    void bulkChunksMatchReference() {
        final Random random = new Random(0xB01C);
        for (int trial = 0; trial < 120; trial++) {
            final Chunk[] chunks = new Chunk[random.nextInt(5)];
            for (int i = 0; i < chunks.length; i++) chunks[i] = randomFullChunk(random);
            final byte[] expected = referenceWrite(out -> Reference.writeBulk(out, chunks));
            for (final Supplier<ByteBuf> outputs : OUTPUTS) {
                final ByteBuf output = outputs.get();
                try {
                    final int start = output.writerIndex();
                    BulkChunkType1_8.TYPE.write(output, chunks);
                    assertArrayEquals(expected, bytes(output, start), "trial " + trial);
                } finally {
                    output.release();
                }
            }
        }
    }

    @Test
    void writtenChunksReadBackUnchanged() {
        final Random random = new Random(0x2EAD);
        for (int trial = 0; trial < 60; trial++) {
            final Chunk chunk = randomFullChunk(random, false);
            final boolean sky = chunk.getSections()[firstSection(chunk)].getLight().hasSkyLight();
            final ByteBuf output = Unpooled.buffer();
            try {
                new ChunkType1_8(sky).write(output, chunk);
                final Chunk read = new ChunkType1_8(sky).read(output);
                assertFalse(output.isReadable());
                assertArrayEquals(Reference.serialize(chunk), Reference.serialize(read));
            } finally {
                output.release();
            }
        }
    }

    @Test
    void lightWritingAnotherLengthThanItsArrayGetsTheWrittenLengthPrefixed() {
        final Random random = new Random(0x0DD);
        for (final int extra : new int[]{-2048, -1, 1, 7, 70_000}) {
            final Chunk chunk = randomFullChunk(random);
            final int section = firstSection(chunk);
            chunk.getSections()[section].setLight(new OddLight(chunk.getSections()[section].getLight(), extra));
            final byte[] expected = referenceWrite(out -> Reference.write(out, chunk));
            for (final Supplier<ByteBuf> outputs : OUTPUTS) {
                final ByteBuf output = outputs.get();
                try {
                    final int start = output.writerIndex();
                    new ChunkType1_8(true).write(output, chunk);
                    assertArrayEquals(expected, bytes(output, start), "extra " + extra);
                } finally {
                    output.release();
                }
            }
            assertArrayEquals(Reference.serialize(chunk), ChunkType1_8.serialize(chunk));
        }
    }

    @Test
    void missingSectionsAndLightStillFailLikeBefore() {
        final Chunk missingSection = randomFullChunk(new Random(5));
        missingSection.getSections()[firstSection(missingSection)] = null;
        final Chunk missingLight = randomFullChunk(new Random(6));
        missingLight.getSections()[firstSection(missingLight)].setLight(ChunkSectionLightImpl.createEmpty());
        for (final Chunk chunk : new Chunk[]{missingSection, missingLight}) {
            final ByteBuf reference = Unpooled.buffer();
            final ByteBuf output = Unpooled.buffer();
            try {
                assertThrows(NullPointerException.class, () -> Reference.write(reference, chunk));
                assertThrows(NullPointerException.class, () -> new ChunkType1_8(true).write(output, chunk));
                assertThrows(NullPointerException.class, () -> ChunkType1_8.serialize(chunk));
            } finally {
                reference.release();
                output.release();
            }
        }
    }

    private static int firstSection(final Chunk chunk) {
        return Integer.numberOfTrailingZeros(chunk.getBitmask());
    }

    private static Chunk randomFullChunk(final Random random) {
        return randomFullChunk(random, true);
    }

    private static Chunk randomFullChunk(final Random random, final boolean mixedSky) {
        Chunk chunk;
        do {
            chunk = randomChunk(random, 3, mixedSky);
        } while (chunk.getBitmask() == 0 || !chunk.isFullChunk() || chunk.getBiomeData() == null || chunk.getBiomeData().length != 256);
        return chunk;
    }

    private static Chunk randomChunk(final Random random, final int trial, final boolean mixedSky) {
        final int bitmask = switch (trial % 6) {
            case 0 -> 0;
            case 1 -> 1 << random.nextInt(16);
            case 2 -> 0xFFFF;
            default -> random.nextInt(0x10000);
        };
        final boolean full = random.nextInt(4) != 0;
        final boolean sky = random.nextBoolean();
        final ChunkSection[] sections = new ChunkSection[16];
        for (int i = 0; i < 16; i++) {
            if ((bitmask & 1 << i) == 0) {
                // Unsent sections must be ignored whatever they hold
                if (random.nextInt(4) == 0) sections[i] = section(random, sky);
                continue;
            }
            // Sky light per section, mixed only in unusual chunks
            sections[i] = section(random, mixedSky && random.nextInt(10) == 0 ? !sky : sky);
        }
        final int[] biomes;
        if (!full || random.nextInt(8) == 0) {
            biomes = random.nextBoolean() ? null : randomBiomes(random, 256);
        } else {
            biomes = randomBiomes(random, random.nextInt(10) == 0 ? random.nextInt(300) : 256);
        }
        return new BaseChunk(random.nextInt(), random.nextInt(), full, false, bitmask, sections, biomes, new ArrayList<>());
    }

    private static int[] randomBiomes(final Random random, final int length) {
        final int[] biomes = new int[length];
        for (int i = 0; i < length; i++) biomes[i] = random.nextInt(); // Truncated to a byte when written
        return biomes;
    }

    private static ChunkSection section(final Random random, final boolean sky) {
        final ChunkSectionImpl section = new ChunkSectionImpl(true);
        final DataPalette palette = section.palette(PaletteType.BLOCKS);
        palette.addId(0);
        final int kind = random.nextInt(3);
        for (int i = 0; i < ChunkSection.SIZE; i++) {
            final int id = switch (kind) {
                case 0 -> 0;
                case 1 -> random.nextInt(8) << 4 | random.nextInt(16);
                default -> random.nextInt(0x10000);
            };
            palette.setIdAt(i, id);
        }
        final byte[] blockLight = new byte[ChunkSectionLight.LIGHT_LENGTH];
        random.nextBytes(blockLight);
        section.getLight().setBlockLight(blockLight);
        if (sky) {
            final byte[] skyLight = new byte[ChunkSectionLight.LIGHT_LENGTH];
            random.nextBytes(skyLight);
            section.getLight().setSkyLight(skyLight);
        }
        return section;
    }

    private interface Writer {
        void write(ByteBuf output);
    }

    private static byte[] referenceWrite(final Writer writer) {
        final ByteBuf output = Unpooled.buffer();
        try {
            writer.write(output);
            return bytes(output, 0);
        } finally {
            output.release();
        }
    }

    private static byte[] bytes(final ByteBuf output, final int start) {
        final byte[] bytes = new byte[output.writerIndex() - start];
        output.getBytes(start, bytes);
        return bytes;
    }

    /** Writes {@code extra} bytes more or fewer block light than its array holds. */
    private static final class OddLight implements ChunkSectionLight {
        private final ChunkSectionLight delegate;
        private final int extra;

        private OddLight(final ChunkSectionLight delegate, final int extra) {
            this.delegate = delegate;
            this.extra = extra;
        }

        @Override
        public void writeBlockLight(final ByteBuf output) {
            final byte[] light = delegate.getBlockLight();
            if (extra < 0) {
                output.writeBytes(light, 0, light.length + extra);
            } else {
                output.writeBytes(light);
                for (int i = 0; i < extra; i++) output.writeByte(i * 31);
            }
        }

        @Override public boolean hasSkyLight() { return delegate.hasSkyLight(); }
        @Override public boolean hasBlockLight() { return delegate.hasBlockLight(); }
        @Override public byte[] getSkyLight() { return delegate.getSkyLight(); }
        @Override public byte[] getBlockLight() { return delegate.getBlockLight(); }
        @Override public void setSkyLight(final byte[] data) { delegate.setSkyLight(data); }
        @Override public void setBlockLight(final byte[] data) { delegate.setBlockLight(data); }
        @Override public NibbleArray getSkyLightNibbleArray() { return delegate.getSkyLightNibbleArray(); }
        @Override public NibbleArray getBlockLightNibbleArray() { return delegate.getBlockLightNibbleArray(); }
        @Override public void readSkyLight(final ByteBuf input) { delegate.readSkyLight(input); }
        @Override public void readBlockLight(final ByteBuf input) { delegate.readBlockLight(input); }
        @Override public void writeSkyLight(final ByteBuf output) { delegate.writeSkyLight(output); }
    }

    /** The previous implementation, copied verbatim. */
    static final class Reference {
        static void write(ByteBuf output, Chunk chunk) {
            output.writeInt(chunk.getX());
            output.writeInt(chunk.getZ());
            output.writeBoolean(chunk.isFullChunk());
            output.writeShort(chunk.getBitmask());
            final byte[] data = serialize(chunk);
            Types.VAR_INT.writePrimitive(output, data.length);
            output.writeBytes(data);
        }

        static byte[] serialize(final Chunk chunk) {
            final ByteBuf output = Unpooled.buffer();

            // Write blocks
            for (int i = 0; i < chunk.getSections().length; i++) {
                if ((chunk.getBitmask() & 1 << i) == 0) continue;
                Types.CHUNK_SECTION1_8.write(output, chunk.getSections()[i]);
            }

            // Write block light
            for (int i = 0; i < chunk.getSections().length; i++) {
                if ((chunk.getBitmask() & 1 << i) == 0) continue;
                chunk.getSections()[i].getLight().writeBlockLight(output);
            }

            // Write sky light
            for (int i = 0; i < chunk.getSections().length; i++) {
                if ((chunk.getBitmask() & 1 << i) == 0) continue;
                if (chunk.getSections()[i].getLight().hasSkyLight())
                    chunk.getSections()[i].getLight().writeSkyLight(output);
            }

            // Write biome data
            if (chunk.isFullChunk() && chunk.getBiomeData() != null) {
                for (int biome : chunk.getBiomeData()) {
                    output.writeByte((byte) biome);
                }
            }
            final byte[] data = new byte[output.readableBytes()];
            output.readBytes(data);
            output.release();

            return data;
        }

        static void writeBulk(ByteBuf output, Chunk[] chunks) {
            boolean skyLight = false;
            loop1:
            for (Chunk chunk : chunks) {
                for (ChunkSection section : chunk.getSections()) {
                    if (section != null && section.getLight().hasSkyLight()) {
                        skyLight = true;
                        break loop1;
                    }
                }
            }
            output.writeBoolean(skyLight);
            Types.VAR_INT.writePrimitive(output, chunks.length);

            // Write metadata
            for (Chunk chunk : chunks) {
                output.writeInt(chunk.getX());
                output.writeInt(chunk.getZ());
                output.writeShort(chunk.getBitmask());
            }
            // Write data
            for (Chunk chunk : chunks) {
                output.writeBytes(serialize(chunk));
            }
        }
    }
}
