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

import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.packet.ClientboundPacketType;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.ServerboundPacketType;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.CodecException;
import java.util.List;
import java.util.Random;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A transformed packet is written back over its input buffer: the new id, the written fields, then the bytes no
 * handler read. Packets read to the end skip the copy of their (empty) unread tail; their bytes must not change.
 */
class TransformedPacketBufferTest extends PlatformTestBase {

    private static final int FIELDS = 6;
    // Same id (fast paths), shorter and longer id var ints, each with every number of fields read
    private static final int[][] ID_MAPPINGS = {{10, 10}, {20, 21}, {200, 5}, {6, 300}};

    private static final List<IntFunction<ByteBuf>> BUFFERS = List.of(
        Unpooled::buffer,
        Unpooled::directBuffer,
        PooledByteBufAllocator.DEFAULT::buffer,
        PooledByteBufAllocator.DEFAULT::directBuffer
    );

    @Test
    void outputIsIdFieldsThenUnreadBytes() throws Exception {
        final Random random = new Random(0x7A11);
        for (final boolean serverbound : new boolean[]{false, true}) {
            final UserConnectionImpl user = user();
            try {
                for (final int[] mapping : ID_MAPPINGS) {
                    for (int read = 0; read <= FIELDS; read++) {
                        for (final int writeMode : new int[]{0, 1, 2}) {
                            for (final IntFunction<ByteBuf> buffers : BUFFERS) for (final boolean withTail : new boolean[]{false, true}) {
                                final int[] values = new int[FIELDS];
                                for (int i = 0; i < FIELDS; i++) values[i] = random.nextInt();
                                final int trailing = withTail ? 1 + random.nextInt(40) : 0;
                                final byte[] tail = new byte[trailing];
                                random.nextBytes(tail);

                                final ByteBuf body = buffers.apply(16);
                                try {
                                    Types.VAR_INT.writePrimitive(body, mapping[0] + read * 1000 + writeMode * 100);
                                    for (final int value : values) body.writeInt(value);
                                    body.writeBytes(tail);
                                    if (serverbound) user.transformServerbound(body, CodecException::new);
                                    else user.transformClientbound(body, CodecException::new);

                                    // Expected: mapped id, the read fields as the handler wrote them, then the rest as sent
                                    final ByteBuf expected = Unpooled.buffer();
                                    try {
                                        Types.VAR_INT.writePrimitive(expected, mapping[1] + read * 1000 + writeMode * 100);
                                        for (int i = 0; i < read; i++) expected.writeInt(mapped(values[i], writeMode));
                                        if (writeMode == 2) expected.writeInt(0x5EED);
                                        for (int i = read; i < FIELDS; i++) expected.writeInt(values[i]);
                                        expected.writeBytes(tail);
                                        assertEquals(0, body.readerIndex());
                                        assertEquals(Unpooled.wrappedBuffer(bytes(expected)), Unpooled.wrappedBuffer(bytes(body)),
                                            "mapping " + mapping[0] + "->" + mapping[1] + ", read " + read + ", mode " + writeMode + ", tail " + trailing);
                                    } finally {
                                        expected.release();
                                    }
                                } finally {
                                    body.release();
                                }
                            }
                        }
                    }
                }
            } finally {
                user.getChannel().close();
            }
        }
    }

    /** Write mode 0 passes fields through, 1 changes their values, 2 also appends a field after them. */
    private static int mapped(final int value, final int writeMode) {
        return writeMode == 0 ? value : ~value;
    }

    private static byte[] bytes(final ByteBuf buf) {
        final byte[] bytes = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), bytes);
        return bytes;
    }

    private static UserConnectionImpl user() {
        final UserConnectionImpl user = new UserConnectionImpl(new io.netty.channel.embedded.EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter()));
        user.getProtocolInfo().setProtocolVersion(ProtocolVersion.v26_3);
        user.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v26_3);
        user.getProtocolInfo().setClientState(State.PLAY);
        user.getProtocolInfo().setServerState(State.PLAY);
        final FieldsProtocol protocol = new FieldsProtocol();
        protocol.setServerVersion(ProtocolVersion.v26_3);
        protocol.setClientVersion(ProtocolVersion.v26_3);
        protocol.initialize();
        new ProtocolPipelineImpl(user).add(protocol);
        return user;
    }

    static final class FieldsProtocol extends AbstractProtocol<ClientboundPacketType, ClientboundPacketType,
        ServerboundPacketType, ServerboundPacketType> {
        @Override
        protected void applySharedRegistrations() {
        }

        @Override
        protected void registerPackets() {
            for (final int[] mapping : ID_MAPPINGS) {
                for (int read = 0; read <= FIELDS; read++) {
                    for (int writeMode = 0; writeMode < 3; writeMode++) {
                        final int fields = read;
                        final int mode = writeMode;
                        final int offset = read * 1000 + writeMode * 100;
                        registerClientbound(State.PLAY, mapping[0] + offset, mapping[1] + offset, wrapper -> handle(wrapper, fields, mode));
                        registerServerbound(State.PLAY, mapping[0] + offset, mapping[1] + offset, wrapper -> handle(wrapper, fields, mode));
                    }
                }
            }
        }

        private static void handle(final PacketWrapper wrapper, final int fields, final int writeMode) {
            for (int i = 0; i < fields; i++) {
                if (writeMode == 0) {
                    wrapper.passthrough(Types.INT);
                } else {
                    wrapper.write(Types.INT, ~wrapper.read(Types.INT));
                }
            }
            if (writeMode == 2) {
                wrapper.write(Types.INT, 0x5EED);
            }
        }
    }
}
