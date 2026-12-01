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
package com.viaversion.viaversion.common;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import com.viaversion.viaversion.protocols.v1_16_1to1_16_2.packet.ClientboundPackets1_16_2;
import com.viaversion.viaversion.protocols.v1_16_4to1_17.packet.ClientboundPackets1_17;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.CodecException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Packets a protocol sends while a clientbound packet is rewritten leave with that packet's flush. */
class ClientboundTransformFlushTest extends PlatformTestBase {
    private Probe probe;
    private EmbeddedChannel channel;
    private UserConnectionImpl user;

    @BeforeEach
    void setUp() {
        probe = new Probe();
        channel = new EmbeddedChannel(probe);
        channel.pipeline().addLast(Via.getManager().getInjector().getEncoderName(), new ChannelOutboundHandlerAdapter());
        user = new UserConnectionImpl(channel, false);
        user.getProtocolInfo().setProtocolVersion(ProtocolVersion.v1_17);
        user.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v1_16_4);
        user.getProtocolInfo().setClientState(State.PLAY);
        user.getProtocolInfo().setServerState(State.PLAY);
        final ProtocolPipelineImpl pipeline = new ProtocolPipelineImpl(user);
        Via.getManager().getProtocolManager().getProtocolPath(ProtocolVersion.v1_17, ProtocolVersion.v1_16_4).forEach(entry -> pipeline.add(entry.protocol()));
    }

    @AfterEach
    void tearDown() {
        channel.finish();
        Object leftover;
        while ((leftover = channel.readOutbound()) != null) {
            ((ByteBuf) leftover).release();
        }
    }

    @Test
    void pingSentForATransactionWaitsForTheTransactionsFlush() {
        // 1.17 has no transaction packet: Via cancels it and sends a ping in its place
        final ByteBuf transaction = Unpooled.buffer();
        Types.VAR_INT.writePrimitive(transaction, ClientboundPackets1_16_2.CONTAINER_ACK.getId());
        transaction.writeByte(0);
        transaction.writeShort(-7);
        transaction.writeBoolean(false);
        try {
            assertThrows(CodecException.class, () -> user.transformClientbound(transaction, CodecException::new), "the transaction itself is cancelled");
        } finally {
            transaction.release();
        }
        assertEquals(1, probe.writes, "the ping was written");
        assertEquals(0, probe.flushes, "but not flushed on its own");

        channel.flush(); // what the writer of the transaction does next
        assertEquals(1, probe.flushes);
        final ByteBuf ping = (ByteBuf) channel.readOutbound();
        try {
            assertEquals(ClientboundPackets1_17.PING.getId(), Types.VAR_INT.readPrimitive(ping));
            assertEquals((1 << 30) | 0xFFF9, ping.readInt());
        } finally {
            ping.release();
        }
    }

    @Test
    void sendsOutsideATransformStillFlushAtOnce() {
        user.sendRawPacket(Unpooled.buffer().writeByte(1));
        assertEquals(1, probe.writes);
        assertEquals(1, probe.flushes);
        ((ByteBuf) channel.readOutbound()).release();
    }

    @Test
    void sendsAfterAnEarlierTransformStillFlushAtOnce() {
        final ByteBuf transaction = Unpooled.buffer();
        Types.VAR_INT.writePrimitive(transaction, ClientboundPackets1_16_2.CONTAINER_ACK.getId());
        transaction.writeByte(0).writeShort(1).writeBoolean(false);
        try {
            assertThrows(CodecException.class, () -> user.transformClientbound(transaction, CodecException::new));
        } finally {
            transaction.release();
        }
        user.sendRawPacket(Unpooled.buffer().writeByte(1));
        assertEquals(2, probe.writes);
        assertEquals(1, probe.flushes, "the later send flushes, taking the ping with it");
    }

    private static final class Probe extends ChannelOutboundHandlerAdapter {
        int writes, flushes;

        @Override
        public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
            writes++;
            ctx.write(msg, promise);
        }

        @Override
        public void flush(final ChannelHandlerContext ctx) {
            flushes++;
            ctx.flush();
        }
    }
}
