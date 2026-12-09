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

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.protocol.packet.PacketType;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v1_12to1_12_1.packet.ClientboundPackets1_12_1;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ClientboundPackets1_8;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * ArchMC: one {@code eagler:modern} plugin message payload (zeus {@code docs/modern-backports.md} section 3). Several
 * messages from one server packet are packed into one payload, which goes out in the client's own format
 * (1.8 or 1.12.2 plugin message) so no protocol after {@link EaglerModernProtocol} rewrites it.
 */
final class EaglerModernPayload {
    static final int HELLO = 0x00;
    static final int SPAWN = 0x01;
    static final int DATA = 0x02;
    static final int MOVE = 0x03;
    static final int REMOVE = 0x04;
    static final int MOUNT = 0x05;
    static final int GLOW = 0x06;
    static final int OBJECTIVE_FORMAT = 0x10;
    static final int SCORE = 0x11;
    static final int SCORE_RESET = 0x12;
    static final int BOSS_BAR = 0x20;
    static final int DATA_END = 0xFF;

    private final ByteBuf buf = Unpooled.buffer(64);

    EaglerModernPayload type(final int type) {
        buf.writeByte(type);
        return this;
    }

    EaglerModernPayload u8(final int value) {
        buf.writeByte(value);
        return this;
    }

    EaglerModernPayload bool(final boolean value) {
        buf.writeBoolean(value);
        return this;
    }

    EaglerModernPayload i32(final int value) {
        buf.writeInt(value);
        return this;
    }

    EaglerModernPayload f32(final float value) {
        buf.writeFloat(value);
        return this;
    }

    EaglerModernPayload f64(final double value) {
        buf.writeDouble(value);
        return this;
    }

    EaglerModernPayload varInt(final int value) {
        Types.VAR_INT.writePrimitive(buf, value);
        return this;
    }

    EaglerModernPayload string(final String value) {
        final byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        Types.VAR_INT.writePrimitive(buf, bytes.length);
        buf.writeBytes(bytes);
        return this;
    }

    EaglerModernPayload uuid(final UUID value) {
        buf.writeLong(value.getMostSignificantBits());
        buf.writeLong(value.getLeastSignificantBits());
        return this;
    }

    boolean isEmpty() {
        return !buf.isReadable();
    }

    int writerIndex() {
        return buf.writerIndex();
    }

    void truncate(final int writerIndex) {
        buf.writerIndex(writerIndex);
    }

    byte[] bytes() {
        final byte[] bytes = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), bytes);
        return bytes;
    }

    /**
     * Sends the payload to the client ahead of the packet being transformed, then releases it.
     *
     * @param user the connection
     */
    void send(final UserConnection user) {
        try {
            if (isEmpty()) {
                return;
            }
            final PacketWrapper packet = PacketWrapper.create(pluginMessageType(user.getProtocolInfo().protocolVersion()), user);
            packet.write(Types.STRING, EaglerModern.CHANNEL);
            packet.write(Types.REMAINING_BYTES, bytes());
            // Raw: already in the client's format. On a client-side (proxy to backend) connection this hands the packet to
            // the platform's decoder before the packet being transformed, so it keeps its place in the stream.
            packet.sendRaw();
        } finally {
            buf.release();
        }
    }

    void release() {
        if (buf.refCnt() > 0) {
            buf.release();
        }
    }

    static PacketType pluginMessageType(final ProtocolVersion clientVersion) {
        return clientVersion.getVersion() == ProtocolVersion.v1_8.getVersion()
            ? ClientboundPackets1_8.CUSTOM_PAYLOAD
            : ClientboundPackets1_12_1.CUSTOM_PAYLOAD;
    }
}
