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
package com.viaversion.viaversion.rewriter;

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.entity.TrackedEntity;
import com.viaversion.viaversion.api.minecraft.entitydata.EntityData;
import com.viaversion.viaversion.rewriter.entitydata.EntityDataHandlerEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * The event {@link EntityRewriter#handleEntityData(int, List, UserConnection)} hands to ordinary callbacks.
 * <p>
 * Arch: one instance per thread is pointed at each entry in turn instead of allocating an event per entry and
 * protocol step. It is only valid during the callback; once the entry is done it describes the next entry, and
 * once the list is done it holds no references. A nested {@code handleEntityData} on the same thread, from a
 * callback that sends a packet, gets a fresh instance.
 */
final class ReusableEntityDataHandlerEvent implements EntityDataHandlerEvent {
    private static final ThreadLocal<ReusableEntityDataHandlerEvent> THREAD_EVENT = ThreadLocal.withInitial(ReusableEntityDataHandlerEvent::new);

    private UserConnection connection;
    private TrackedEntity trackedEntity;
    private int entityId;
    private List<EntityData> dataList;
    private EntityData data;
    private List<EntityData> extraData;
    private boolean cancel;
    private boolean inUse;

    /**
     * Returns this thread's event pointed at the given entity data list, or a fresh one if it is already in use.
     * Every acquired event must be {@link #release() released}.
     */
    static ReusableEntityDataHandlerEvent acquire(final UserConnection connection, @Nullable final TrackedEntity trackedEntity,
                                                  final int entityId, final List<EntityData> dataList) {
        ReusableEntityDataHandlerEvent event = THREAD_EVENT.get();
        if (event.inUse) {
            event = new ReusableEntityDataHandlerEvent();
        }
        event.inUse = true;
        event.connection = connection;
        event.trackedEntity = trackedEntity;
        event.entityId = entityId;
        event.dataList = dataList;
        return event;
    }

    /**
     * Points the event at the next entry, as if it were a new event for it.
     */
    ReusableEntityDataHandlerEvent entry(final EntityData data) {
        this.data = data;
        this.extraData = null;
        this.cancel = false;
        return this;
    }

    void release() {
        connection = null;
        trackedEntity = null;
        dataList = null;
        data = null;
        extraData = null;
        cancel = false;
        inUse = false;
    }

    @Override
    public UserConnection user() {
        return connection;
    }

    @Override
    public int entityId() {
        return entityId;
    }

    @Override
    public @Nullable TrackedEntity trackedEntity() {
        return trackedEntity;
    }

    @Override
    public EntityData data() {
        return data;
    }

    @Override
    public void cancel() {
        this.cancel = true;
    }

    @Override
    public boolean cancelled() {
        return cancel;
    }

    @Override
    public @Nullable EntityData dataAtIndex(final int index) {
        for (final EntityData data : dataList) {
            if (index == data.id()) {
                return data;
            }
        }
        return null;
    }

    @Override
    public List<EntityData> dataList() {
        return Collections.unmodifiableList(dataList);
    }

    @Override
    public @Nullable List<EntityData> extraData() {
        return extraData;
    }

    @Override
    public void createExtraData(final EntityData entityData) {
        if (extraData == null) {
            extraData = new ArrayList<>();
        }

        extraData.add(entityData);
    }
}
