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
package com.viaversion.viaversion.velocity.providers;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.StorableObject;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v1_18_2to1_19.Protocol1_18_2To1_19;
import com.viaversion.viaversion.protocols.v1_18_2to1_19.packet.ClientboundPackets1_19;
import com.viaversion.viaversion.protocols.v1_18_2to1_19.provider.AckSequenceProvider;
import io.netty.channel.Channel;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Block-change acks for 1.19+ clients on pre-1.19 backends, sent from the proxy.
 * <p>
 * The stock provider acks a sequence the moment the client's packet passes through Via, which on a proxy is before
 * the backend has even received it, so the ack always beats the block update it acknowledges and the client reverts
 * its predicted block until the update lands (placed blocks flicker out, players fall through bridges they just
 * placed). Our fork fixed the same race on Blueprint by acking two game ticks after the placement was handled; the
 * proxy cannot see the backend's ticks, so it acks after a fixed delay (default 100 ms, two 20 TPS ticks, property
 * {@code viaversion.velocity.blockAckDelayMs}) on the connection's event loop, one ack per sequence and only in
 * increasing order.
 */
public final class VelocityAckSequenceProvider extends AckSequenceProvider {

    private static final long DELAY_MS = Long.getLong("viaversion.velocity.blockAckDelayMs", 100L);

    @Override
    public void handleSequence(final UserConnection connection, final int sequence) {
        final Channel channel = connection.getChannel();
        if (channel == null || DELAY_MS <= 0) {
            super.handleSequence(connection, sequence);
            return;
        }

        AckedSequence acked = connection.get(AckedSequence.class);
        if (acked == null) {
            acked = new AckedSequence();
            connection.put(acked);
        }
        final AckedSequence ackedSequence = acked;
        channel.eventLoop().schedule(() -> sendAck(connection, ackedSequence, sequence), DELAY_MS, TimeUnit.MILLISECONDS);
    }

    private static void sendAck(final UserConnection connection, final AckedSequence acked, final int sequence) {
        final Channel channel = connection.getChannel();
        if (channel == null || !channel.isActive() || sequence <= acked.highest) {
            return; // closed, or a later sequence was already acked, which covers this one
        }
        acked.highest = sequence;
        try {
            final PacketWrapper ackPacket = PacketWrapper.create(ClientboundPackets1_19.BLOCK_CHANGED_ACK, connection);
            ackPacket.write(Types.VAR_INT, sequence);
            ackPacket.send(Protocol1_18_2To1_19.class);
        } catch (final Exception e) {
            Via.getPlatform().getLogger().log(Level.WARNING, "Failed to send block changed ack packet", e);
        }
    }

    /**
     * The highest sequence acked on this connection; only touched on the connection's event loop.
     */
    private static final class AckedSequence implements StorableObject {
        private int highest = -1;
    }
}
