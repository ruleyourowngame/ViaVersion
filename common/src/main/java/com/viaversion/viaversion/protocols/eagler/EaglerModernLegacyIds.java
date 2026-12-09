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

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.MappingData;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataContainer;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataKey;
import com.viaversion.viaversion.api.minecraft.item.DataItem;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.minecraft.item.StructuredItem;
import com.viaversion.viaversion.api.minecraft.item.data.Enchantments;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.packet.Direction;
import com.viaversion.viaversion.api.rewriter.ItemRewriter;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * ArchMC: resolves 26.3 items and block states to the legacy numeric ids the Eagler 1.8/1.12.2 clients use, with the
 * same chain the user's pipeline uses for vanilla packets: every protocol after {@link EaglerModernProtocol} (towards
 * the client) gets its turn, through its item rewriter for items, and its block state mappings plus, below the 1.13
 * flattening, the legacy block replacements ({@code handleBlockId(int)} of stock ViaBackwards/ViaRewind's
 * {@code LegacyBlockItemRewriter}, looked up reflectively so this needs no change there).
 * Anything that cannot be mapped becomes barrier (item) or stone (block), logged once.
 */
final class EaglerModernLegacyIds {
    static final int BARRIER_ITEM = 166;
    static final int STONE_BLOCK = 1 << 4;
    private static final String FLATTENING_PROTOCOL = "Protocol1_13To1_12_2";
    private static final Map<Class<?>, Optional<Method>> HANDLE_BLOCK_ID = new ConcurrentHashMap<>();
    private static final AtomicBoolean LOGGED_ITEM = new AtomicBoolean();
    private static final AtomicBoolean LOGGED_BLOCK = new AtomicBoolean();

    private EaglerModernLegacyIds() {
    }

    /**
     * A legacy item stack.
     *
     * @param id     legacy item id, -1 for empty
     * @param damage damage/meta
     * @param count  stack size
     * @param glint  whether the item renders with the enchantment glint
     */
    record LegacyItem(int id, int damage, int count, boolean glint) {
        static final LegacyItem EMPTY = new LegacyItem(-1, 0, 0, false);
    }

    static LegacyItem item(final UserConnection user, final @Nullable Item item) {
        if (item == null || item.isEmpty()) {
            return LegacyItem.EMPTY;
        }
        final boolean glint = glint(item);
        final int count = Math.max(1, Math.min(127, item.amount()));
        try {
            Item mapped = item.copy();
            for (final Protocol<?, ?, ?, ?> protocol : downstream(user)) {
                final ItemRewriter<?> rewriter = protocol.getItemRewriter();
                if (rewriter == null) {
                    continue;
                }
                mapped = rewriter.handleItemToClient(user, mapped);
                if (mapped == null) {
                    break;
                }
            }
            if (!(mapped instanceof DataItem) || mapped.identifier() <= 0) {
                logOnce(LOGGED_ITEM, "item " + item.identifier());
                return new LegacyItem(BARRIER_ITEM, 0, count, glint);
            }
            return new LegacyItem(mapped.identifier(), mapped.data(), count, glint || legacyGlint(mapped));
        } catch (final RuntimeException e) {
            logOnce(LOGGED_ITEM, "item " + item.identifier() + " (" + e + ")");
            return new LegacyItem(BARRIER_ITEM, 0, count, glint);
        }
    }

    /**
     * @return legacy {@code id << 4 | meta}
     */
    static int blockState(final UserConnection user, final int blockState) {
        int id = blockState;
        boolean flattened = false;
        try {
            for (final Protocol<?, ?, ?, ?> protocol : downstream(user)) {
                final MappingData mappingData = protocol.getMappingData();
                if (!flattened) {
                    if (mappingData != null && mappingData.getBlockStateMappings() != null) {
                        id = mappingData.getNewBlockStateId(id);
                        if (id < 0) {
                            break;
                        }
                    }
                    // ViaBackwards' 1.13 -> 1.12.2 maps flattened states to legacy id << 4 | meta
                    flattened = FLATTENING_PROTOCOL.equals(protocol.getClass().getSimpleName());
                    continue;
                }
                final ItemRewriter<?> rewriter = protocol.getItemRewriter();
                final Method handleBlockId = rewriter == null ? null : handleBlockId(rewriter.getClass());
                if (handleBlockId != null) {
                    // Below the flattening: legacy replacements on id << 4 | meta
                    id = (int) handleBlockId.invoke(rewriter, id);
                }
            }
        } catch (final ReflectiveOperationException | RuntimeException e) {
            logOnce(LOGGED_BLOCK, "block state " + blockState + " (" + e + ")");
            return STONE_BLOCK;
        }
        if (id <= 0) {
            if (id < 0) {
                logOnce(LOGGED_BLOCK, "block state " + blockState);
                return STONE_BLOCK;
            }
            return 0; // air
        }
        if (!flattened) {
            // No flattening protocol in the pipeline: the id is not a legacy one
            logOnce(LOGGED_BLOCK, "block state " + blockState + " (no 1.13 -> 1.12.2 protocol)");
            return STONE_BLOCK;
        }
        return id;
    }

    private static List<Protocol> downstream(final UserConnection user) {
        return user.getProtocolInfo().getPipeline().pipes(EaglerModernProtocol.class, true, Direction.CLIENTBOUND);
    }

    private static @Nullable Method handleBlockId(final Class<?> rewriterClass) {
        return HANDLE_BLOCK_ID.computeIfAbsent(rewriterClass, type -> {
            try {
                final Method method = type.getMethod("handleBlockId", int.class);
                return method.getReturnType() == int.class ? Optional.of(method) : Optional.empty();
            } catch (final NoSuchMethodException e) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    static boolean glint(final Item item) {
        final StructuredDataContainer data = item instanceof StructuredItem ? item.dataContainer() : null;
        if (data == null) {
            return false;
        }
        final Boolean override = data.get(StructuredDataKey.ENCHANTMENT_GLINT_OVERRIDE);
        if (override != null) {
            return override;
        }
        final Enchantments enchantments = data.get(StructuredDataKey.ENCHANTMENTS1_21_5);
        if (enchantments != null && !enchantments.enchantments().isEmpty()) {
            return true;
        }
        final Enchantments stored = data.get(StructuredDataKey.STORED_ENCHANTMENTS1_21_5);
        return stored != null && !stored.enchantments().isEmpty();
    }

    private static boolean legacyGlint(final Item item) {
        final CompoundTag tag = item instanceof DataItem ? item.tag() : null;
        if (tag == null) {
            return false;
        }
        return tag.get("ench") instanceof ListTag<?> ench && !ench.isEmpty()
            || tag.get("StoredEnchantments") instanceof ListTag<?> stored && !stored.isEmpty();
    }

    private static void logOnce(final AtomicBoolean logged, final String what) {
        if (logged.compareAndSet(false, true)) {
            Via.getPlatform().getLogger().log(Level.WARNING, "eagler:modern could not map " + what + " to a legacy id, sending a placeholder (logged once)");
        }
    }
}
