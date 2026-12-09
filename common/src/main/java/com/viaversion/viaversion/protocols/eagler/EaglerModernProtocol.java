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

import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.minecraft.Quaternion;
import com.viaversion.viaversion.api.minecraft.Vector3f;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes26_3;
import com.viaversion.viaversion.api.minecraft.entitydata.EntityData;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.ProtocolPipeline;
import com.viaversion.viaversion.api.protocol.packet.Direction;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.packet.provider.PacketTypesProvider;
import com.viaversion.viaversion.api.protocol.packet.provider.SimplePacketTypesProvider;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.version.VersionedTypes;
import com.viaversion.viaversion.exception.CancelException;
import com.viaversion.viaversion.exception.InformativeException;
import com.viaversion.viaversion.protocols.v1_21_7to1_21_9.packet.ServerboundConfigurationPackets1_21_9;
import com.viaversion.viaversion.protocols.v26_2to26_3.Protocol26_2To26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundConfigurationPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPackets26_3;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.List;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

import static com.viaversion.viaversion.util.ProtocolUtil.packetTypeMap;

/**
 * ArchMC: the {@code eagler:modern} extension protocol (zeus {@code docs/modern-backports.md} sections 3 and 4).
 * <p>
 * Appended to the pipeline of a 1.8 or 1.12.2 Eagler client on a 26.3 server whose client declared any of
 * {@link EaglerModern#SCORE_FORMAT}, {@link EaglerModern#DISPLAY_ENTITIES}, {@link EaglerModern#INTERACTION},
 * {@link EaglerModern#GLOW} (1.8) or {@link EaglerModern#BOSS_BAR} (1.8), at the server end: it sees native 26.3
 * packets clientbound before every other protocol, and serverbound after them. It turns text/item/block displays and
 * interaction entities, sidebar number formats, 1.8 boss bars and 1.8 glowing into {@code eagler:modern} plugin
 * messages in the client's own format and cancels (or strips) the originals the client cannot show. A connection
 * without any of these bits never gets this protocol, so its bytes are stock.
 */
public final class EaglerModernProtocol extends AbstractProtocol<ClientboundPacket26_3, ClientboundPacket26_3, ServerboundPacket26_3, ServerboundPacket26_3> {
    /**
     * Bits this protocol acts on (BOSS_BAR only for 1.8 clients; GLOW's 0x06 message only for 1.8, its display glow color for both).
     */
    public static final int HANDLED_FEATURES = EaglerModern.SCORE_FORMAT | EaglerModern.DISPLAY_ENTITIES | EaglerModern.INTERACTION
        | EaglerModern.GLOW | EaglerModern.BOSS_BAR;
    static final int KIND_TEXT = 0;
    static final int KIND_ITEM = 1;
    static final int KIND_BLOCK = 2;
    static final int KIND_INTERACTION = 3;
    private static final int ALL_FEATURES = (EaglerModern.GLOW << 1) - 1;
    private static final int DISPLAY_FIELDS_START = 8;
    private static final int SUBCLASS_FIELDS_START = 23;
    private static final int RELATIVE_X = 1;
    private static final int RELATIVE_Y = 1 << 1;
    private static final int RELATIVE_Z = 1 << 2;
    private static final int RELATIVE_Y_ROT = 1 << 3;
    private static final int RELATIVE_X_ROT = 1 << 4;
    private static volatile @Nullable EaglerModernProtocol instance;
    private volatile int @Nullable [] kindByType;

    private EaglerModernProtocol() {
        super(ClientboundPacket26_3.class, ClientboundPacket26_3.class, ServerboundPacket26_3.class, ServerboundPacket26_3.class);
    }

    public static EaglerModernProtocol instance() {
        EaglerModernProtocol protocol = instance;
        if (protocol == null) {
            synchronized (EaglerModernProtocol.class) {
                protocol = instance;
                if (protocol == null) {
                    protocol = new EaglerModernProtocol();
                    protocol.initialize();
                    instance = protocol;
                }
            }
        }
        return protocol;
    }

    /**
     * @param user          the connection, its client version already set
     * @param serverVersion the version of the server end of its pipeline
     * @return the feature bits this protocol would act on for the connection, 0 if it does not belong in its pipeline
     */
    public static int pipelineFeatures(final UserConnection user, final ProtocolVersion serverVersion) {
        if (serverVersion.getVersion() != ProtocolVersion.v26_3.getVersion() || !EaglerModern.isEaglerVersion(user.getProtocolInfo().protocolVersion())) {
            return 0;
        }
        final boolean legacyClient = user.getProtocolInfo().protocolVersion().getVersion() == ProtocolVersion.v1_8.getVersion();
        final int mask = legacyClient ? HANDLED_FEATURES : HANDLED_FEATURES & ~EaglerModern.BOSS_BAR;
        return EaglerModern.features(user) & mask;
    }

    /**
     * Appends the protocol to the connection's pipeline if its client declared a feature it handles.
     *
     * @param user          the connection
     * @param serverVersion the version of the server end of its pipeline
     * @return true if it was added
     */
    public static boolean attachIfCapable(final UserConnection user, final ProtocolVersion serverVersion) {
        if (pipelineFeatures(user, serverVersion) == 0) {
            return false;
        }
        final ProtocolPipeline pipeline = user.getProtocolInfo().getPipeline();
        if (pipeline.contains(EaglerModernProtocol.class)) {
            return false;
        }
        pipeline.add(instance()); // Last serverbound, first clientbound
        return true;
    }

    @Override
    protected void applySharedRegistrations() {
        // None: this protocol changes nothing but what it registers itself
    }

    @Override
    public void init(final UserConnection connection) {
        final int features = pipelineFeatures(connection, connection.getProtocolInfo().serverProtocolVersion());
        connection.put(new EaglerModernTracker(features,
            connection.getProtocolInfo().protocolVersion().getVersion() == ProtocolVersion.v1_8.getVersion()));
    }

    @Override
    protected void registerPackets() {
        registerClientbound(ClientboundPackets26_3.LOGIN, wrapper -> {
            final EaglerModernTracker tracker = tracker(wrapper.user());
            tracker.clear();
            tracker.setHelloPending(true);
        });
        registerClientbound(ClientboundPackets26_3.RESPAWN, wrapper -> tracker(wrapper.user()).clear());
        registerClientbound(ClientboundPackets26_3.START_CONFIGURATION, wrapper -> {
            final EaglerModernTracker tracker = tracker(wrapper.user());
            final int[] ids = tracker.entityIds();
            tracker.clear();
            if (ids.length != 0) {
                final EaglerModernPayload payload = new EaglerModernPayload();
                writeRemove(payload, ids);
                payload.send(wrapper.user());
            }
        });

        registerClientbound(ClientboundPackets26_3.ADD_ENTITY, this::handleAddEntity);
        registerClientbound(ClientboundPackets26_3.SET_ENTITY_DATA, this::handleEntityData);
        registerClientbound(ClientboundPackets26_3.TELEPORT_ENTITY, this::handleTeleport);
        registerClientbound(ClientboundPackets26_3.ENTITY_POSITION_SYNC, this::handlePositionSync);
        registerClientbound(ClientboundPackets26_3.MOVE_ENTITY_POS, wrapper -> handleRelativeMove(wrapper, true, false));
        registerClientbound(ClientboundPackets26_3.MOVE_ENTITY_POS_ROT, wrapper -> handleRelativeMove(wrapper, true, true));
        registerClientbound(ClientboundPackets26_3.MOVE_ENTITY_ROT, wrapper -> handleRelativeMove(wrapper, false, true));
        registerClientbound(ClientboundPackets26_3.REMOVE_ENTITIES, this::handleRemove);
        registerClientbound(ClientboundPackets26_3.SET_PASSENGERS, this::handlePassengers);
        // Packets about our entities the client could not place anyway
        registerClientbound(ClientboundPackets26_3.SET_ENTITY_MOTION, wrapper -> cancelIfTracked(wrapper, wrapper.passthrough(Types.VAR_INT)));
        registerClientbound(ClientboundPackets26_3.ROTATE_HEAD, wrapper -> cancelIfTracked(wrapper, wrapper.passthrough(Types.VAR_INT)));
        registerClientbound(ClientboundPackets26_3.ENTITY_EVENT, wrapper -> cancelIfTracked(wrapper, wrapper.passthrough(Types.INT)));

        registerClientbound(ClientboundPackets26_3.SET_OBJECTIVE, this::handleObjective);
        registerClientbound(ClientboundPackets26_3.SET_SCORE, this::handleScore);
        registerClientbound(ClientboundPackets26_3.RESET_SCORE, this::handleResetScore);
        registerClientbound(ClientboundPackets26_3.BOSS_EVENT, this::handleBossEvent);
        // Serverbound: interaction clicks arrive as vanilla interact/attack with the interaction's id and pass unchanged
    }

    @Override
    public void transform(final Direction direction, final State state, final PacketWrapper wrapper) throws InformativeException, CancelException {
        if (direction == Direction.CLIENTBOUND && state == State.PLAY && wrapper.getId() != ClientboundPackets26_3.LOGIN.getId()) {
            final EaglerModernTracker tracker = wrapper.user().get(EaglerModernTracker.class);
            if (tracker != null && tracker.helloPending()) {
                // First packet after the login: the client is in the world and its handlers are set up
                tracker.setHelloPending(false);
                final EaglerModernPayload payload = new EaglerModernPayload();
                payload.type(EaglerModernPayload.HELLO).u8(EaglerModern.VERSION).i32(EaglerModern.features(wrapper.user()) & ALL_FEATURES);
                payload.send(wrapper.user());
            }
        }
        super.transform(direction, state, wrapper);
    }

    // Entities

    private void handleAddEntity(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int entityId = wrapper.passthrough(Types.VAR_INT);
        final UUID uuid = wrapper.passthrough(Types.UUID);
        final int kind = kind(tracker, wrapper.passthrough(Types.VAR_INT));
        if (kind < 0) {
            if (tracker.tracks(entityId)) {
                // The id now names an entity the client gets the vanilla way (a spawn replaces whatever had the id):
                // drop ours, or its packets would keep turning into messages for a display the server replaced
                tracker.remove(entityId);
                final EaglerModernPayload payload = new EaglerModernPayload();
                writeRemove(payload, new int[]{entityId});
                payload.send(wrapper.user());
            }
            return;
        }

        final double x = wrapper.passthrough(Types.DOUBLE);
        final double y = wrapper.passthrough(Types.DOUBLE);
        final double z = wrapper.passthrough(Types.DOUBLE);
        wrapper.passthrough(Types.LOW_PRECISION_VECTOR); // Movement
        final float pitch = angle(wrapper.passthrough(Types.BYTE));
        final float yaw = angle(wrapper.passthrough(Types.BYTE));
        if (!tracker.add(entityId, new EaglerModernTracker.Entity(kind, x, y, z, yaw, pitch))) {
            wrapper.cancel(); // Over the client's cap: neither the client nor anything below can show it
            return;
        }
        wrapper.cancel();

        final EaglerModernPayload payload = new EaglerModernPayload();
        payload.type(EaglerModernPayload.SPAWN).varInt(entityId).uuid(uuid).u8(kind).f64(x).f64(y).f64(z).f32(yaw).f32(pitch);
        payload.send(wrapper.user());
    }

    private void handleEntityData(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int entityId = wrapper.passthrough(Types.VAR_INT);
        final EaglerModernTracker.Entity entity = tracker.entity(entityId);
        if (entity == null) {
            if (tracker.legacyClient() && tracker.has(EaglerModern.GLOW)) {
                handleGlow(wrapper, tracker, entityId);
            }
            return;
        }

        final List<EntityData> data = wrapper.read(VersionedTypes.V26_3.entityDataList());
        wrapper.cancel();

        final EaglerModernPayload payload = new EaglerModernPayload();
        if (writeData(payload, wrapper.user(), tracker, entityId, entity.kind, data)) {
            payload.send(wrapper.user());
        } else {
            payload.release();
        }
    }

    private void handleGlow(final PacketWrapper wrapper, final EaglerModernTracker tracker, final int entityId) {
        final List<EntityData> data = wrapper.passthrough(VersionedTypes.V26_3.entityDataList());
        for (final EntityData entry : data) {
            if (entry.id() == 0 && entry.getValue() instanceof Byte flags) {
                final boolean glowing = (flags & 0x40) != 0;
                if (tracker.setGlowing(entityId, glowing)) {
                    final EaglerModernPayload payload = new EaglerModernPayload();
                    payload.type(EaglerModernPayload.GLOW).varInt(entityId).i32(glowing ? -1 : 0);
                    payload.send(wrapper.user());
                }
                return;
            }
        }
    }

    static boolean writeData(final EaglerModernPayload payload, final UserConnection user, final EaglerModernTracker tracker,
                             final int entityId, final int kind, final List<EntityData> data) {
        final int start = payload.writerIndex();
        payload.type(EaglerModernPayload.DATA).varInt(entityId);
        boolean any = false;
        for (final EntityData entry : data) {
            final int index = entry.id();
            final Object value = entry.getValue();
            if (index == 0 && value instanceof Byte flags) {
                payload.u8(15).u8(flags & 0xFF);
                any = true;
                continue;
            }
            if (kind == KIND_INTERACTION) {
                if ((index == 8 || index == 9) && value instanceof Float size) {
                    field(payload, index == 8 ? 40 : 41).f32(size);
                    any = true;
                } else if (index == 10 && value instanceof Boolean response) {
                    field(payload, 42).bool(response);
                    any = true;
                }
                continue;
            }
            if (index >= DISPLAY_FIELDS_START && index < SUBCLASS_FIELDS_START) {
                any |= writeDisplayField(payload, tracker, index - DISPLAY_FIELDS_START, value);
            } else if (index >= SUBCLASS_FIELDS_START) {
                any |= writeSubclassField(payload, user, tracker, kind, index - SUBCLASS_FIELDS_START, value);
            }
        }
        if (!any) {
            payload.truncate(start);
            return false;
        }
        payload.u8(EaglerModernPayload.DATA_END);
        return true;
    }

    private static boolean writeDisplayField(final EaglerModernPayload payload, final EaglerModernTracker tracker, final int field, final Object value) {
        switch (field) {
            case 0, 1, 2 -> {
                if (value instanceof Integer ticks) {
                    field(payload, field).varInt(ticks);
                    return true;
                }
            }
            case 3, 4 -> {
                if (value instanceof Vector3f vector) {
                    field(payload, field).f32(vector.x()).f32(vector.y()).f32(vector.z());
                    return true;
                }
            }
            case 5, 6 -> {
                if (value instanceof Quaternion rotation) {
                    field(payload, field).f32(rotation.x()).f32(rotation.y()).f32(rotation.z()).f32(rotation.w());
                    return true;
                }
            }
            case 7 -> {
                if (value instanceof Byte billboard) {
                    field(payload, field).u8(billboard & 0xFF);
                    return true;
                }
            }
            case 8 -> {
                if (value instanceof Integer brightness) {
                    field(payload, field).i32(brightness);
                    return true;
                }
            }
            case 9, 10, 11, 12, 13 -> {
                if (value instanceof Float number) {
                    field(payload, field).f32(number);
                    return true;
                }
            }
            case 14 -> {
                if (value instanceof Integer glowColor && tracker.has(EaglerModern.GLOW)) {
                    field(payload, field).i32(glowColor);
                    return true;
                }
            }
            default -> {
            }
        }
        return false;
    }

    private static boolean writeSubclassField(final EaglerModernPayload payload, final UserConnection user, final EaglerModernTracker tracker,
                                              final int kind, final int field, final Object value) {
        if (kind == KIND_TEXT) {
            switch (field) {
                case 0 -> {
                    if (value instanceof Tag text) {
                        field(payload, 20).string(EaglerModernClientText.text(text, user));
                        return true;
                    }
                }
                case 1 -> {
                    if (value instanceof Integer lineWidth) {
                        field(payload, 21).varInt(lineWidth);
                        return true;
                    }
                }
                case 2 -> {
                    if (value instanceof Integer background) {
                        field(payload, 22).i32(background);
                        return true;
                    }
                }
                case 3 -> {
                    if (value instanceof Byte opacity) {
                        field(payload, 23).u8(opacity);
                        return true;
                    }
                }
                case 4 -> {
                    if (value instanceof Byte flags) {
                        field(payload, 24).u8(flags & 0xFF);
                        return true;
                    }
                }
                default -> {
                }
            }
        } else if (kind == KIND_ITEM) {
            if (field == 0 && (value == null || value instanceof Item)) {
                final EaglerModernLegacyIds.LegacyItem item = EaglerModernLegacyIds.item(user, (Item) value);
                field(payload, 30).varInt(item.id()).varInt(item.damage()).u8(item.count()).bool(item.glint());
                return true;
            }
            if (field == 1 && value instanceof Byte context) {
                field(payload, 31).u8(context & 0xFF);
                return true;
            }
        } else if (kind == KIND_BLOCK && field == 0 && value instanceof Integer blockState) {
            final int legacy = EaglerModernLegacyIds.blockState(user, blockState);
            field(payload, 32).varInt(legacy >> 4).varInt(legacy & 15);
            return true;
        }
        return false;
    }

    private static EaglerModernPayload field(final EaglerModernPayload payload, final int field) {
        return payload.u8(field);
    }

    private void handleTeleport(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int entityId = wrapper.passthrough(Types.VAR_INT);
        final EaglerModernTracker.Entity entity = tracker.entity(entityId);
        if (entity == null) {
            return;
        }
        wrapper.cancel();

        final double x = wrapper.read(Types.DOUBLE);
        final double y = wrapper.read(Types.DOUBLE);
        final double z = wrapper.read(Types.DOUBLE);
        wrapper.read(Types.DOUBLE); // Delta movement
        wrapper.read(Types.DOUBLE);
        wrapper.read(Types.DOUBLE);
        final float yaw = wrapper.read(Types.FLOAT);
        final float pitch = wrapper.read(Types.FLOAT);
        final int relatives = wrapper.read(Types.INT);
        final boolean onGround = wrapper.read(Types.BOOLEAN);
        entity.x = (relatives & RELATIVE_X) != 0 ? entity.x + x : x;
        entity.y = (relatives & RELATIVE_Y) != 0 ? entity.y + y : y;
        entity.z = (relatives & RELATIVE_Z) != 0 ? entity.z + z : z;
        entity.yaw = (relatives & RELATIVE_Y_ROT) != 0 ? entity.yaw + yaw : yaw;
        entity.pitch = (relatives & RELATIVE_X_ROT) != 0 ? entity.pitch + pitch : pitch;
        sendMove(wrapper.user(), entityId, entity, onGround);
    }

    private void handlePositionSync(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int entityId = wrapper.passthrough(Types.VAR_INT);
        final EaglerModernTracker.Entity entity = tracker.entity(entityId);
        if (entity == null) {
            return;
        }
        wrapper.cancel();

        final int pathType = wrapper.read(Types.VAR_INT);
        if (pathType == 0) { // Linear
            entity.x = wrapper.read(Types.DOUBLE);
            entity.y = wrapper.read(Types.DOUBLE);
            entity.z = wrapper.read(Types.DOUBLE);
        } else { // Steps: the client lerps itself, keep the final position
            final int steps = wrapper.read(Types.VAR_INT);
            for (int i = 0; i < steps; i++) {
                entity.x = wrapper.read(Types.DOUBLE);
                entity.y = wrapper.read(Types.DOUBLE);
                entity.z = wrapper.read(Types.DOUBLE);
                wrapper.read(Types.VAR_INT); // Tick offset
            }
        }
        entity.yaw = wrapper.read(Types.FLOAT);
        entity.pitch = wrapper.read(Types.FLOAT);
        final boolean onGround = wrapper.read(Types.BOOLEAN);
        sendMove(wrapper.user(), entityId, entity, onGround);
    }

    private void handleRelativeMove(final PacketWrapper wrapper, final boolean position, final boolean rotation) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int entityId = wrapper.passthrough(Types.VAR_INT);
        final EaglerModernTracker.Entity entity = tracker.entity(entityId);
        if (entity == null) {
            return;
        }
        wrapper.cancel();

        final boolean onGround;
        if (position) {
            final int properties = wrapper.read(Types.VAR_INT);
            onGround = (properties & 1) != 0;
            final int steps = properties >>> 1;
            long dx = 0;
            long dy = 0;
            long dz = 0;
            if (steps == 0) {
                dx = wrapper.read(Types.SHORT);
                dy = wrapper.read(Types.SHORT);
                dz = wrapper.read(Types.SHORT);
            } else {
                for (int i = 0; i < steps; i++) {
                    wrapper.read(Types.VAR_INT); // Tick delay
                    dx += wrapper.read(Types.SHORT);
                    dy += wrapper.read(Types.SHORT);
                    dz += wrapper.read(Types.SHORT);
                }
            }
            entity.x += dx / 4096D;
            entity.y += dy / 4096D;
            entity.z += dz / 4096D;
            if (rotation) {
                entity.yaw = angle(wrapper.read(Types.BYTE));
                entity.pitch = angle(wrapper.read(Types.BYTE));
            }
        } else {
            onGround = wrapper.read(Types.BOOLEAN);
            entity.yaw = angle(wrapper.read(Types.BYTE));
            entity.pitch = angle(wrapper.read(Types.BYTE));
        }
        sendMove(wrapper.user(), entityId, entity, onGround);
    }

    private static void sendMove(final UserConnection user, final int entityId, final EaglerModernTracker.Entity entity, final boolean onGround) {
        final EaglerModernPayload payload = new EaglerModernPayload();
        payload.type(EaglerModernPayload.MOVE).varInt(entityId).f64(entity.x).f64(entity.y).f64(entity.z).f32(entity.yaw).f32(entity.pitch).u8(onGround ? 1 : 0);
        payload.send(user);
    }

    private void handleRemove(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int[] ids = wrapper.read(Types.VAR_INT_ARRAY_PRIMITIVE);
        final IntList ours = new IntArrayList();
        final IntList vanilla = new IntArrayList(ids.length);
        for (final int id : ids) {
            if (tracker.tracks(id)) {
                ours.add(id);
                tracker.remove(id);
            } else {
                vanilla.add(id);
                tracker.remove(id); // Mounts and glow state
            }
        }
        wrapper.write(Types.VAR_INT_ARRAY_PRIMITIVE, ours.isEmpty() ? ids : vanilla.toIntArray());

        if (!ours.isEmpty()) {
            final EaglerModernPayload payload = new EaglerModernPayload();
            writeRemove(payload, ours.toIntArray());
            payload.send(wrapper.user());
            if (vanilla.isEmpty()) {
                wrapper.cancel();
            }
        }
    }

    private static void writeRemove(final EaglerModernPayload payload, final int[] ids) {
        payload.type(EaglerModernPayload.REMOVE).varInt(ids.length);
        for (final int id : ids) {
            payload.varInt(id);
        }
    }

    private void handlePassengers(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        final int vehicle = wrapper.passthrough(Types.VAR_INT);
        final int[] passengers = wrapper.read(Types.VAR_INT_ARRAY_PRIMITIVE);
        final IntList ours = new IntArrayList();
        final IntList vanilla = new IntArrayList(passengers.length);
        for (final int passenger : passengers) {
            (tracker.tracks(passenger) ? ours : vanilla).add(passenger);
        }
        wrapper.write(Types.VAR_INT_ARRAY_PRIMITIVE, ours.isEmpty() ? passengers : vanilla.toIntArray());

        final int[] previous = tracker.mount(vehicle);
        if (!ours.isEmpty() || previous != null) {
            final int[] mounted = ours.toIntArray();
            tracker.setMount(vehicle, mounted);
            final EaglerModernPayload payload = new EaglerModernPayload();
            payload.type(EaglerModernPayload.MOUNT).varInt(vehicle).varInt(mounted.length);
            for (final int passenger : mounted) {
                payload.varInt(passenger);
            }
            payload.send(wrapper.user());
        }
        if (tracker.tracks(vehicle)) {
            wrapper.cancel(); // The client only knows the vehicle through our messages
        }
    }

    private void cancelIfTracked(final PacketWrapper wrapper, final int entityId) {
        if (tracker(wrapper.user()).tracks(entityId)) {
            wrapper.cancel();
        }
    }

    // Scores

    private void handleObjective(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        if (!tracker.has(EaglerModern.SCORE_FORMAT)) {
            return;
        }
        final String objective = wrapper.passthrough(Types.STRING);
        final byte mode = wrapper.passthrough(Types.BYTE);
        if (mode != 0 && mode != 2) {
            return;
        }
        wrapper.passthrough(Types.TRUSTED_TAG); // Display name
        wrapper.passthrough(Types.VAR_INT); // Render type
        final EaglerModernPayload payload = new EaglerModernPayload();
        payload.type(EaglerModernPayload.OBJECTIVE_FORMAT).string(objective);
        writeNumberFormat(wrapper, payload);
        sendAfter(wrapper, payload);
    }

    private void handleScore(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        if (!tracker.has(EaglerModern.SCORE_FORMAT)) {
            return;
        }
        final String owner = wrapper.passthrough(Types.STRING);
        final String objective = wrapper.passthrough(Types.STRING);
        wrapper.passthrough(Types.VAR_INT); // Score
        final Tag display = wrapper.passthrough(Types.TRUSTED_OPTIONAL_TAG);
        final EaglerModernPayload payload = new EaglerModernPayload();
        payload.type(EaglerModernPayload.SCORE).string(objective).string(owner).bool(display != null);
        if (display != null) {
            payload.string(EaglerModernClientText.text(display, wrapper.user()));
        }
        final int formatFlag = payload.writerIndex();
        payload.bool(true);
        if (!writeNumberFormat(wrapper, payload)) {
            payload.truncate(formatFlag);
            payload.bool(false);
        }
        sendAfter(wrapper, payload);
    }

    /**
     * Reads an optional 26.3 number format (passing it through) and writes the spec's {@code NumberFormat}.
     *
     * @return false if the server sent none (written as default)
     */
    private static boolean writeNumberFormat(final PacketWrapper wrapper, final EaglerModernPayload payload) {
        if (!wrapper.passthrough(Types.BOOLEAN)) {
            payload.u8(0);
            return false;
        }
        final int type = wrapper.passthrough(Types.VAR_INT);
        switch (type) {
            case 0 -> payload.u8(1); // Blank
            case 1 -> payload.u8(2).string(EaglerModernClientText.style(wrapper.passthrough(Types.TRUSTED_TAG), wrapper.user())); // Styled
            case 2 -> payload.u8(3).string(EaglerModernClientText.text(wrapper.passthrough(Types.TRUSTED_TAG), wrapper.user())); // Fixed
            default -> payload.u8(0);
        }
        return true;
    }

    private void handleResetScore(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        if (!tracker.has(EaglerModern.SCORE_FORMAT)) {
            return;
        }
        final String owner = wrapper.passthrough(Types.STRING);
        final String objective = wrapper.passthrough(Types.OPTIONAL_STRING);
        final EaglerModernPayload payload = new EaglerModernPayload();
        payload.type(EaglerModernPayload.SCORE_RESET).string(owner).bool(objective != null);
        if (objective != null) {
            payload.string(objective);
        }
        sendAfter(wrapper, payload);
    }

    /**
     * Sends the vanilla packet on through the rest of the pipeline first, then the payload, so the client already has
     * the objective/score the message refers to.
     */
    private void sendAfter(final PacketWrapper wrapper, final EaglerModernPayload payload) {
        try {
            wrapper.send(EaglerModernProtocol.class);
        } catch (final RuntimeException e) {
            payload.release();
            throw e;
        }
        wrapper.cancel();
        payload.send(wrapper.user());
    }

    // 1.8 boss bars

    private void handleBossEvent(final PacketWrapper wrapper) {
        final EaglerModernTracker tracker = tracker(wrapper.user());
        if (!tracker.legacyClient() || !tracker.has(EaglerModern.BOSS_BAR)) {
            return;
        }
        final UUID uuid = wrapper.read(Types.UUID);
        final int action = wrapper.read(Types.VAR_INT);
        final EaglerModernPayload payload = new EaglerModernPayload();
        payload.type(EaglerModernPayload.BOSS_BAR).uuid(uuid).u8(action);
        switch (action) {
            case 0 -> {
                payload.string(EaglerModernClientText.text(wrapper.read(Types.TRUSTED_TAG), wrapper.user()));
                payload.f32(wrapper.read(Types.FLOAT));
                payload.varInt(wrapper.read(Types.VAR_INT)); // Color
                payload.varInt(wrapper.read(Types.VAR_INT)); // Overlay
                payload.u8(wrapper.read(Types.UNSIGNED_BYTE)); // Flags
            }
            case 1 -> {
            }
            case 2 -> payload.f32(wrapper.read(Types.FLOAT));
            case 3 -> payload.string(EaglerModernClientText.text(wrapper.read(Types.TRUSTED_TAG), wrapper.user()));
            case 4 -> {
                payload.varInt(wrapper.read(Types.VAR_INT));
                payload.varInt(wrapper.read(Types.VAR_INT));
            }
            case 5 -> payload.u8(wrapper.read(Types.UNSIGNED_BYTE));
            default -> {
                payload.release();
                return; // Unknown action: leave the packet to the stock protocols
            }
        }
        wrapper.cancel(); // So ViaRewind never builds its wither
        payload.send(wrapper.user());
    }

    // Helpers

    private int kind(final EaglerModernTracker tracker, final int entityType) {
        int[] kinds = kindByType;
        if (kinds == null) {
            Via.getManager().getProtocolManager().completeMappingDataLoading(Protocol26_2To26_3.class);
            kinds = new int[]{
                EntityTypes26_3.TEXT_DISPLAY.getId(), KIND_TEXT,
                EntityTypes26_3.ITEM_DISPLAY.getId(), KIND_ITEM,
                EntityTypes26_3.BLOCK_DISPLAY.getId(), KIND_BLOCK,
                EntityTypes26_3.INTERACTION.getId(), KIND_INTERACTION
            };
            kindByType = kinds;
        }
        for (int i = 0; i < kinds.length; i += 2) {
            if (kinds[i] == entityType) {
                final int kind = kinds[i + 1];
                final int bit = kind == KIND_INTERACTION ? EaglerModern.INTERACTION : EaglerModern.DISPLAY_ENTITIES;
                return tracker.has(bit) ? kind : -1;
            }
        }
        return -1;
    }

    private static float angle(final byte angle) {
        return angle * 360F / 256F;
    }

    private static EaglerModernTracker tracker(final UserConnection user) {
        return user.get(EaglerModernTracker.class);
    }

    @Override
    protected PacketTypesProvider<ClientboundPacket26_3, ClientboundPacket26_3, ServerboundPacket26_3, ServerboundPacket26_3> createPacketTypesProvider() {
        return new SimplePacketTypesProvider<>(
            packetTypeMap(unmappedClientboundPacketType, ClientboundPackets26_3.class, ClientboundConfigurationPackets26_3.class),
            packetTypeMap(mappedClientboundPacketType, ClientboundPackets26_3.class, ClientboundConfigurationPackets26_3.class),
            packetTypeMap(mappedServerboundPacketType, ServerboundPackets26_3.class, ServerboundConfigurationPackets1_21_9.class),
            packetTypeMap(unmappedServerboundPacketType, ServerboundPackets26_3.class, ServerboundConfigurationPackets1_21_9.class)
        );
    }
}
