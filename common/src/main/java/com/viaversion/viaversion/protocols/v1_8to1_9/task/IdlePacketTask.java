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
package com.viaversion.viaversion.protocols.v1_8to1_9.task;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.protocols.v1_8to1_9.provider.MovementTransmitterProvider;
import com.viaversion.viaversion.protocols.v1_8to1_9.storage.MovementTracker;

public final class IdlePacketTask implements Runnable {

    @Override
    public void run() {
        // Once per run rather than per connection: this runs every tick on the main thread, over every connection.
        final MovementTransmitterProvider transmitter = Via.getManager().getProviders().get(MovementTransmitterProvider.class);
        if (transmitter.runIdlePass()) {
            return;
        }

        final long now = System.currentTimeMillis();
        for (final UserConnection connection : Via.getManager().getConnectionManager().getConnections()) {
            if (!connection.isActive()) {
                continue;
            }

            if (usesClientTickEnd(connection)) {
                continue; // Use client_tick_end for 1.21.2+ clients instead
            }

            final MovementTracker tracker = connection.get(MovementTracker.class);
            if (tracker == null) {
                continue;
            }

            if (tracker.getNextIdlePacket() <= now) {
                transmitter.sendPlayer(connection, tracker);
            }
        }
    }

    /**
     * ArchMC: whether {@code connection}'s idle movement comes from its client_tick_end packets (1.21.2+ clients)
     * rather than from the idle packet task. Shared with the owner-loop idle checks on MicroServers, which replace
     * this task's pass, so both skip the same connections.
     */
    public static boolean usesClientTickEnd(final UserConnection connection) {
        return connection.getProtocolInfo().protocolVersion().newerThanOrEqualTo(ProtocolVersion.v1_21_2);
    }
}
