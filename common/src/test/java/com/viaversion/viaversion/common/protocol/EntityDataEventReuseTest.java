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

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.entity.TrackedEntity;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes1_9;
import com.viaversion.viaversion.api.minecraft.entitydata.EntityData;
import com.viaversion.viaversion.api.minecraft.entitydata.types.EntityDataTypes1_9;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.rewriter.entitydata.EntityDataFilter;
import com.viaversion.viaversion.rewriter.entitydata.EntityDataHandler;
import com.viaversion.viaversion.rewriter.entitydata.EntityDataHandlerEvent;
import com.viaversion.viaversion.rewriter.entitydata.EntityDataHandlerEventImpl;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The reused per-thread event must give every callback what a new {@link EntityDataHandlerEventImpl} per entry gave it.
 * {@link Reference} runs the previous dispatch loop, which allocated that event per entry, over the same filters.
 */
class EntityDataEventReuseTest extends PlatformTestBase {

    @Test
    void randomCallbacksSeeAndProduceWhatPerEntryEventsDid() {
        final Random random = new Random(0x5EED_E7E7L);
        for (int trial = 0; trial < 3000; trial++) {
            final long seed = random.nextLong();
            final int entityId = random.nextInt(4);
            final boolean tracked = random.nextBoolean();
            final List<EntityData> input = randomEntries(new Random(seed ^ 0x1234));

            final List<String> newLog = new ArrayList<>();
            final List<String> oldLog = new ArrayList<>();
            final EntityDataDirectFixture current = fixture(new Random(seed), newLog, false);
            final EntityDataDirectFixture reference = fixture(new Random(seed), oldLog, true);
            if (tracked) {
                current.entities.addEntity(entityId, EntityTypes1_9.EntityType.PLAYER);
                reference.entities.addEntity(entityId, EntityTypes1_9.EntityType.PLAYER);
            }

            final List<EntityData> a = copy(input);
            final List<EntityData> b = copy(input);
            current.handleEntityData(entityId, a, null);
            Reference.handle(reference, entityId, b);
            assertEquals(oldLog, newLog, "callback observations, seed " + seed);
            assertEquals(b.toString(), a.toString(), "entity data, seed " + seed);
        }
    }

    @Test
    void nestedDispatchFromACallbackGetsItsOwnEvent() {
        final EntityDataDirectFixture inner = new EntityDataDirectFixture(false);
        final List<EntityDataHandlerEvent> innerEvents = new ArrayList<>();
        inner.filter().handler((event, data) -> {
            innerEvents.add(event);
            event.cancel();
        });

        final EntityDataDirectFixture outer = new EntityDataDirectFixture(false);
        final List<String> outerSeen = new ArrayList<>();
        final EntityDataHandlerEvent[] outerEvent = new EntityDataHandlerEvent[1];
        outer.filter().handler((event, data) -> {
            outerEvent[0] = event;
            event.createExtraData(new EntityData(90 + data.id(), EntityDataTypes1_9.VAR_INT, 0));
            // Like a callback that sends a packet which is itself rewritten on this thread
            final List<EntityData> nested = EntityDataDirectFixture.entries(2);
            inner.handleEntityData(5, nested, null);
            assertTrue(nested.isEmpty());
            outerSeen.add(event.entityId() + ":" + event.data().id() + ":" + event.cancelled() + ":" + event.extraData().size());
        });

        final List<EntityData> entries = EntityDataDirectFixture.entries(2);
        outer.handleEntityData(3, entries, null);
        assertEquals(List.of("3:0:false:1", "3:1:false:1"), outerSeen);
        assertEquals(List.of(0, 1, 90, 91), entries.stream().map(EntityData::id).toList());
        assertEquals(4, innerEvents.size());
        assertNotSame(outerEvent[0], innerEvents.get(0));

        // Both are free again: the next list on this thread gets the thread's event back
        final List<EntityDataHandlerEvent> next = new ArrayList<>();
        final EntityDataDirectFixture later = new EntityDataDirectFixture(false);
        later.filter().handler((event, data) -> next.add(event));
        later.handleEntityData(1, EntityDataDirectFixture.entries(1), null);
        assertSame(outerEvent[0], next.get(0));
    }

    @Test
    void eventIsReleasedWhenAFilterThrowsAnError() {
        final EntityDataDirectFixture rewriter = new EntityDataDirectFixture(false);
        final List<EntityDataHandlerEvent> events = new ArrayList<>();
        rewriter.filter().handler((event, data) -> events.add(event));
        rewriter.registerFilter(new EntityDataFilter(null, false, null, 1, (EntityDataHandler) (event, data) -> {
            throw new AssertionError("not an Exception, so it is not caught per entry");
        }));
        assertThrows(AssertionError.class, () -> rewriter.handleEntityData(1, EntityDataDirectFixture.entries(3), null));
        assertNull(events.get(0).data(), "released");

        final EntityDataDirectFixture later = new EntityDataDirectFixture(false);
        final List<EntityDataHandlerEvent> next = new ArrayList<>();
        later.filter().handler((event, data) -> next.add(event));
        later.handleEntityData(1, EntityDataDirectFixture.entries(1), null);
        assertSame(events.get(0), next.get(0), "the thread's event is not left marked in use");
    }

    @Test
    void releasedEventKeepsNoConnectionOrEntityReachable() {
        final EntityDataDirectFixture rewriter = new EntityDataDirectFixture(false);
        final UserConnection user = (UserConnection) Proxy.newProxyInstance(UserConnection.class.getClassLoader(),
            new Class<?>[]{UserConnection.class}, (proxy, method, args) -> { throw new AssertionError(method); });
        final TrackedEntity tracked = rewriter.entities.addEntity(4, EntityTypes1_9.EntityType.PLAYER);
        final EntityDataHandlerEvent[] saved = new EntityDataHandlerEvent[1];
        rewriter.filter().handler((event, data) -> {
            saved[0] = event;
            assertSame(user, event.user());
            assertSame(tracked, event.trackedEntity());
            assertSame(EntityTypes1_9.EntityType.PLAYER, event.entityType());
            assertEquals(2, event.dataList().size());
            assertSame(data, event.dataAtIndex(data.id()));
        });
        rewriter.handleEntityData(4, EntityDataDirectFixture.entries(2), user);
        assertNull(saved[0].user());
        assertNull(saved[0].trackedEntity());
        assertNull(saved[0].data());
        assertNull(saved[0].extraData());
    }

    @Test
    void threadsDoNotShareEvents() throws Exception {
        final ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final int thread = t;
                futures.add(executor.submit(() -> {
                    final Random random = new Random(thread);
                    for (int trial = 0; trial < 500; trial++) {
                        final long seed = random.nextLong();
                        final List<String> newLog = new ArrayList<>();
                        final List<String> oldLog = new ArrayList<>();
                        final EntityDataDirectFixture current = fixture(new Random(seed), newLog, false);
                        final EntityDataDirectFixture reference = fixture(new Random(seed), oldLog, true);
                        final List<EntityData> input = randomEntries(new Random(seed ^ 0x1234));
                        final List<EntityData> a = copy(input);
                        final List<EntityData> b = copy(input);
                        current.handleEntityData(thread, a, null);
                        Reference.handle(reference, thread, b);
                        assertEquals(oldLog, newLog);
                        assertEquals(b.toString(), a.toString());
                    }
                    return null;
                }));
            }
            for (final Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Random filters: custom callbacks that log what they see, cancel, add extra data, move indexes, look up other
     * entries or throw, mixed with direct handlers that cancel or change values.
     */
    private static EntityDataDirectFixture fixture(final Random random, final List<String> log, final boolean reference) {
        final EntityDataDirectFixture rewriter = new EntityDataDirectFixture(false);
        final int filters = 1 + random.nextInt(6);
        for (int f = 0; f < filters; f++) {
            final int name = f;
            final int index = random.nextInt(3) == 0 ? random.nextInt(6) : -1;
            final int behaviour = random.nextInt(8);
            final int modulus = 2 + random.nextInt(3);
            final EntityDataHandler handler;
            if (random.nextInt(3) == 0) {
                handler = (EntityDataHandler.Direct) (user, type, data) -> {
                    log.add("direct " + name + " " + data);
                    if (behaviour == 0 && data.id() % modulus == 0) return true;
                    if (behaviour == 1) data.setValue(data.<Object>value() instanceof Integer i ? i + 1 : data.getValue());
                    if (behaviour == 2 && data.id() == 3) throw new IllegalStateException("direct failure");
                    return false;
                };
            } else {
                handler = (event, data) -> {
                    log.add("custom " + name + " " + event.entityId() + " " + event.entityType() + " " + event.data()
                        + " same=" + (event.data() == data) + " cancelled=" + event.cancelled()
                        + " extra=" + event.extraData() + " list=" + event.dataList() + " at1=" + event.dataAtIndex(1));
                    switch (behaviour) {
                        case 0 -> {
                            if (data.id() % modulus == 0) event.cancel();
                        }
                        case 1 -> event.createExtraData(new EntityData(40 + data.id(), EntityDataTypes1_9.VAR_INT, name));
                        case 2 -> {
                            event.createExtraData(new EntityData(60 + data.id(), EntityDataTypes1_9.VAR_INT, name));
                            if (data.id() % modulus == 1) event.cancel();
                        }
                        case 3 -> {
                            if (event.index() < 10) event.setIndex(event.index() + 10);
                        }
                        case 4 -> {
                            if (data.id() == 2) throw new IllegalArgumentException("custom failure");
                        }
                        case 5 -> {
                            if (data.id() % modulus == 0) {
                                event.createExtraData(new EntityData(80 + data.id(), EntityDataTypes1_9.VAR_INT, name));
                                throw new IllegalArgumentException("failure after extra data");
                            }
                        }
                        default -> {
                        }
                    }
                };
            }
            rewriter.registerFilter(new EntityDataFilter(null, false, null, index, handler));
        }
        return rewriter;
    }

    private static List<EntityData> randomEntries(final Random random) {
        final List<EntityData> entries = new ArrayList<>();
        final int count = random.nextInt(9);
        for (int i = 0; i < count; i++) {
            entries.add(new EntityData(random.nextInt(6), EntityDataTypes1_9.VAR_INT, random.nextInt(100)));
        }
        return entries;
    }

    private static List<EntityData> copy(final List<EntityData> entries) {
        final List<EntityData> copy = new ArrayList<>();
        for (final EntityData data : entries) copy.add(new EntityData(data.id(), data.dataType(), data.getValue()));
        return copy;
    }

    /** The dispatch loop before the event was reused: one {@link EntityDataHandlerEventImpl} per entry. */
    private static final class Reference {
        static void handle(final EntityDataDirectFixture rewriter, final int entityId, final List<EntityData> dataList) {
            final TrackedEntity entity = rewriter.tracker(null).entity(entityId);
            final var type = entity != null ? entity.entityType() : null;
            int size = dataList.size();
            for (int i = 0; i < size; i++) {
                final EntityData entityData = dataList.get(i);
                EntityDataHandlerEvent event = null;
                for (final EntityDataFilter filter : rewriter.filters()) {
                    if (!filter.isFiltered(type, entityData)) {
                        continue;
                    }
                    final EntityDataHandler handler = filter.handler();
                    final boolean cancelEntry;
                    try {
                        if (handler instanceof EntityDataHandler.Direct direct) {
                            cancelEntry = direct.handleData(null, entity != null ? entity.entityType() : null, entityData);
                        } else {
                            if (event == null) {
                                event = new EntityDataHandlerEventImpl(null, entity, entityId, entityData, dataList);
                            }
                            handler.handle(event, entityData);
                            cancelEntry = false;
                        }
                    } catch (final Exception e) {
                        dataList.remove(i--);
                        size--;
                        break;
                    }

                    if (cancelEntry || event != null && event.cancelled()) {
                        if (event != null) event.cancel();
                        dataList.remove(i--);
                        size--;
                        break;
                    }
                }

                if (event != null && event.hasExtraData()) {
                    dataList.addAll(event.extraData());
                }
            }
            if (entity != null) {
                entity.sentEntityData(true);
            }
        }
    }
}
