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

import com.viaversion.viaversion.api.connection.StorableObject;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

/**
 * ArchMC: per-connection state of {@link EaglerModernProtocol}: the display and interaction entities the client knows
 * only through {@code eagler:modern} messages (with their last absolute position, since 26.3 moves them relatively),
 * which vehicles carry them, and which entities glow (1.8).
 */
final class EaglerModernTracker implements StorableObject {
    static final int MAX_ENTITIES = 4096;

    private final int features;
    private final boolean legacyClient;
    private final Int2ObjectMap<Entity> entities = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<int[]> mounts = new Int2ObjectOpenHashMap<>();
    private final IntSet glowing = new IntOpenHashSet();
    private boolean helloPending;

    EaglerModernTracker(final int features, final boolean legacyClient) {
        this.features = features;
        this.legacyClient = legacyClient;
    }

    /**
     * @return the bits this connection handles, see {@link EaglerModernProtocol#pipelineFeatures}
     */
    int features() {
        return features;
    }

    boolean has(final int bit) {
        return (features & bit) != 0;
    }

    /**
     * @return true for 1.8 clients
     */
    boolean legacyClient() {
        return legacyClient;
    }

    Entity entity(final int id) {
        return entities.get(id);
    }

    boolean tracks(final int id) {
        return entities.containsKey(id);
    }

    boolean add(final int id, final Entity entity) {
        if (entities.size() >= MAX_ENTITIES && !entities.containsKey(id)) {
            return false;
        }
        entities.put(id, entity);
        return true;
    }

    void remove(final int id) {
        entities.remove(id);
        mounts.remove(id);
        glowing.remove(id);
    }

    int[] mount(final int vehicle) {
        return mounts.get(vehicle);
    }

    void setMount(final int vehicle, final int[] passengers) {
        if (passengers.length == 0) {
            mounts.remove(vehicle);
        } else {
            mounts.put(vehicle, passengers);
        }
    }

    /**
     * @return true if the glowing state changed
     */
    boolean setGlowing(final int id, final boolean glowing) {
        return glowing ? this.glowing.add(id) : this.glowing.remove(id);
    }

    int[] entityIds() {
        return entities.keySet().toIntArray();
    }

    void clear() {
        entities.clear();
        mounts.clear();
        glowing.clear();
    }

    boolean helloPending() {
        return helloPending;
    }

    void setHelloPending(final boolean helloPending) {
        this.helloPending = helloPending;
    }

    static final class Entity {
        final int kind;
        double x;
        double y;
        double z;
        float yaw;
        float pitch;

        Entity(final int kind, final double x, final double y, final double z, final float yaw, final float pitch) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }
}
