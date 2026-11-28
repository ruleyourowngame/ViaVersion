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
package com.viaversion.viaversion.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.viaversion.nbt.tag.ByteArrayTag;
import com.viaversion.nbt.tag.ByteTag;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.DoubleTag;
import com.viaversion.nbt.tag.FloatTag;
import com.viaversion.nbt.tag.IntArrayTag;
import com.viaversion.nbt.tag.IntTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.LongArrayTag;
import com.viaversion.nbt.tag.LongTag;
import com.viaversion.nbt.tag.MixedListTag;
import com.viaversion.nbt.tag.ShortTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.libs.mcstructs.text.TextComponent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ComponentUtil#tagToJson} and {@link ComponentUtil#tagToJsonString} keep their conversions; the cached
 * results must be exactly what converting each tag again gives.
 */
class TagToJsonCacheTest extends PlatformTestBase {

    @Test
    void cachedConversionsMatchConvertingAgain() {
        final Random random = new Random(0x7A6);
        int failures = 0;
        final java.util.Set<String> distinct = new java.util.HashSet<>();
        for (int trial = 0; trial < 4000; trial++) {
            final Tag tag = randomComponent(random, 0);
            final String expectedJson = String.valueOf(referenceJson(tag));
            final String expectedString = referenceString(tag);
            if (expectedJson.contains("<error>") || expectedString.contains("<error>")) failures++;
            distinct.add(expectedJson);
            // First call converts, the following ones (with an equal tag) are served from the cache
            for (int i = 0; i < 3; i++) {
                final Tag input = i == 2 ? tag.copy() : tag;
                assertEquals(expectedJson, String.valueOf(ComponentUtil.tagToJson(input)), "trial " + trial + ": " + tag);
                assertEquals(expectedString, ComponentUtil.tagToJsonString(input), "trial " + trial + ": " + tag);
            }
        }
        System.out.println("tag conversions: " + failures + " failures, " + distinct.size() + " distinct results");
        assertTrue(failures > 0, "failed conversions are covered");
        assertTrue(distinct.size() > 1000);
    }

    @Test
    void compoundOrderAndTagTypesAreKeptApart() {
        final List<Tag> tags = new ArrayList<>();
        // Same entries in another order: hover event item NBT keeps its order in the JSON
        for (final boolean reversed : new boolean[]{false, true}) {
            final CompoundTag nbt = new CompoundTag();
            final List<String> keys = new ArrayList<>(List.of("a", "b", "c"));
            if (reversed) Collections.reverse(keys);
            for (final String key : keys) nbt.putInt(key, key.charAt(0));
            final CompoundTag item = new CompoundTag();
            item.putString("id", "minecraft:stone");
            item.putInt("count", 1);
            item.put("components", new CompoundTag(Map.of("minecraft:custom_data", nbt)));
            final CompoundTag hover = new CompoundTag();
            hover.putString("action", "show_item");
            hover.put("contents", item);
            final CompoundTag component = new CompoundTag();
            component.putString("text", "item");
            component.put("hoverEvent", hover);
            tags.add(component);
        }
        // Same number in other tag types, and signed zeros
        for (final Tag value : new Tag[]{new ByteTag((byte) 1), new ShortTag((short) 1), new IntTag(1), new LongTag(1),
            new FloatTag(1), new DoubleTag(1), new FloatTag(0f), new FloatTag(-0f), new DoubleTag(0d), new DoubleTag(-0d)}) {
            final CompoundTag component = new CompoundTag();
            component.putString("translate", "x");
            component.put("with", new ListTag<>(List.of(value)));
            component.put("bold", value.copy());
            tags.add(component);
        }
        // Same number in other tag types outside of any list
        for (final Tag value : new Tag[]{new ByteTag((byte) 1), new IntTag(1), new ShortTag((short) 1)}) {
            final CompoundTag component = new CompoundTag();
            component.putString("text", "b");
            component.put("bold", value);
            tags.add(component);
        }
        // The same entries nested at another depth: {a:{b:1},c:2} and {a:{b:1,c:2}}
        for (final boolean nested : new boolean[]{false, true}) {
            final CompoundTag inner = new CompoundTag();
            inner.putInt("b", 1);
            final CompoundTag outer = new CompoundTag();
            outer.put("a", inner);
            (nested ? inner : outer).putInt("c", 2);
            final CompoundTag hover = new CompoundTag();
            hover.putString("action", "show_item");
            final CompoundTag item = new CompoundTag();
            item.putString("id", "minecraft:stone");
            item.put("components", new CompoundTag(Map.of("minecraft:custom_data", outer)));
            hover.put("contents", item);
            final CompoundTag component = new CompoundTag();
            component.putString("text", "n");
            component.put("hoverEvent", hover);
            tags.add(component);
        }
        // An empty list of another element type
        for (final ListTag<?> empty : new ListTag<?>[]{new ListTag<>(StringTag.class), new ListTag<>(CompoundTag.class), new MixedListTag()}) {
            final CompoundTag component = new CompoundTag();
            component.putString("text", "e");
            component.put("extra", empty);
            tags.add(component);
        }
        final List<TagCacheKey> keys = new ArrayList<>();
        for (final Tag tag : tags) keys.add(TagCacheKey.probe(tag).copy());
        for (int i = 0; i < tags.size(); i++) {
            for (int j = 0; j < tags.size(); j++) {
                assertEquals(i == j, keys.get(i).equals(keys.get(j)), tags.get(i) + " vs " + tags.get(j));
            }
            // Warm up every key, then check each still gets its own result
            ComponentUtil.tagToJson(tags.get(i));
        }
        for (final Tag tag : tags) {
            assertEquals(String.valueOf(referenceJson(tag)), String.valueOf(ComponentUtil.tagToJson(tag)), tag.toString());
            assertEquals(referenceString(tag), ComponentUtil.tagToJsonString(tag), tag.toString());
        }
    }

    @Test
    void handsOutIndependentCopies() {
        final CompoundTag tag = new CompoundTag();
        tag.putString("text", "Kills: ");
        tag.putString("color", "gray");
        final JsonElement first = ComponentUtil.tagToJson(tag);
        final String snapshot = first.toString();
        ((JsonObject) first).addProperty("text", "mutated");
        // The caller's tag may change afterwards too
        tag.putString("color", "red");
        final JsonElement second = ComponentUtil.tagToJson(tag);
        assertEquals(String.valueOf(referenceJson(tag)), second.toString());
        tag.putString("color", "gray");
        final JsonElement third = ComponentUtil.tagToJson(tag);
        assertNotSame(first, third);
        assertEquals(snapshot, third.toString());
    }

    @Test
    void unknownTagClassesAndHugeTagsAreConvertedWithoutCaching() {
        final Tag custom = new Tag() {
            @Override public Object getValue() { return "custom"; }
            @Override public String asRawString() { return "custom"; }
            @Override public void write(final java.io.DataOutput out) throws java.io.IOException { out.writeUTF("custom"); }
            @Override public int getTagId() { return StringTag.ID; }
            @Override public Tag copy() { return this; }
        };
        assertNull(TagCacheKey.probe(custom));
        final CompoundTag holder = new CompoundTag();
        holder.putString("text", "a");
        holder.put("extra", new ListTag<>(List.of(custom)));
        assertNull(TagCacheKey.probe(holder));
        assertEquals(String.valueOf(referenceJson(holder)), String.valueOf(ComponentUtil.tagToJson(holder)));

        final StringTag huge = new StringTag("x".repeat(TagCacheKey.MAX_BYTES));
        assertNull(TagCacheKey.probe(huge));
        assertEquals(String.valueOf(referenceJson(huge)), String.valueOf(ComponentUtil.tagToJson(huge)));
        assertEquals(referenceString(huge), ComponentUtil.tagToJsonString(huge));
        // The probe still works after giving up on a tag
        assertNotNull(TagCacheKey.probe(new StringTag("small")));
    }

    @Test
    void threadsAgreeWithTheReference() throws Exception {
        final List<Tag> tags = new ArrayList<>();
        final Random random = new Random(41);
        for (int i = 0; i < 200; i++) tags.add(randomComponent(random, 0));
        final List<String> expected = new ArrayList<>();
        for (final Tag tag : tags) expected.add(referenceJson(tag) + "|" + referenceString(tag));
        final ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final int offset = t * 37;
                futures.add(executor.submit(() -> {
                    for (int round = 0; round < 20; round++) {
                        for (int i = 0; i < tags.size(); i++) {
                            final int index = (i + offset) % tags.size();
                            final Tag tag = tags.get(index).copy();
                            assertEquals(expected.get(index), ComponentUtil.tagToJson(tag) + "|" + ComponentUtil.tagToJsonString(tag));
                        }
                    }
                    return null;
                }));
            }
            for (final Future<?> future : futures) future.get();
        } finally {
            executor.shutdownNow();
        }
    }

    /** The conversion before it was cached, failures included. */
    private static JsonElement referenceJson(final Tag tag) {
        try {
            final TextComponent component = SerializerVersion.V1_20_3.toComponent(tag);
            return component != null ? SerializerVersion.V1_19_4.toJson(component) : null;
        } catch (final Exception e) {
            return ComponentUtil.plainToJson("<error>");
        }
    }

    private static String referenceString(final Tag tag) {
        try {
            final TextComponent component = SerializerVersion.V1_20_5.toComponent(tag);
            return component != null ? SerializerVersion.V1_20_3.toString(component) : null;
        } catch (final Exception e) {
            return ComponentUtil.plainToJson("<error>").toString();
        }
    }

    private static final String[] COLORS = {"red", "gold", "white", "#12ABEF", "dark_gray", "not_a_color"};
    private static final String[] HOVERS = {"show_text", "show_item", "show_entity", "bogus"};

    /** Mostly valid text components, some with odd or invalid fields so failures are covered too. */
    private static Tag randomComponent(final Random random, final int depth) {
        if (depth > 2 || random.nextInt(5) == 0) {
            return new StringTag(text(random));
        }
        final CompoundTag tag = new CompoundTag();
        final Map<String, Tag> entries = new LinkedHashMap<>();
        switch (random.nextInt(4)) {
            case 0 -> entries.put("translate", new StringTag("key." + random.nextInt(5)));
            case 1 -> entries.put("score", score(random));
            case 2 -> entries.put("keybind", new StringTag("key.jump"));
            default -> entries.put("text", new StringTag(text(random)));
        }
        if (random.nextBoolean()) entries.put("color", new StringTag(COLORS[random.nextInt(COLORS.length)]));
        if (random.nextInt(3) == 0) entries.put("bold", random.nextBoolean() ? new ByteTag((byte) random.nextInt(2)) : new IntTag(random.nextInt(3)));
        if (random.nextInt(4) == 0) entries.put("italic", new ByteTag((byte) 0));
        if (random.nextInt(5) == 0) entries.put("insertion", new StringTag(text(random)));
        if (random.nextInt(5) == 0) entries.put("font", new StringTag("minecraft:uniform"));
        if (random.nextInt(4) == 0) {
            final CompoundTag click = new CompoundTag();
            click.putString("action", random.nextBoolean() ? "run_command" : "open_url");
            click.putString("value", random.nextBoolean() ? "/spawn" : "https://example.com");
            entries.put("clickEvent", click);
        }
        if (random.nextInt(4) == 0) entries.put("hoverEvent", hover(random, depth));
        if (random.nextInt(3) == 0) {
            final List<Tag> extra = new ArrayList<>();
            for (int i = 0, n = 1 + random.nextInt(3); i < n; i++) extra.add(randomComponent(random, depth + 1));
            entries.put(random.nextInt(4) == 0 ? "with" : "extra", list(extra));
        }
        if (random.nextInt(10) == 0) entries.put("unknown_field", numberish(random));
        // Shuffle sometimes: the order of a compound's entries is part of its key
        final List<Map.Entry<String, Tag>> list = new ArrayList<>(entries.entrySet());
        if (random.nextInt(4) == 0) Collections.shuffle(list, random);
        for (final Map.Entry<String, Tag> entry : list) tag.put(entry.getKey(), entry.getValue());
        return tag;
    }

    private static Tag list(final List<Tag> tags) {
        for (final Tag tag : tags) {
            if (tag.getClass() != tags.get(0).getClass()) return new MixedListTag(tags);
        }
        return new ListTag<>(tags);
    }

    private static CompoundTag score(final Random random) {
        final CompoundTag score = new CompoundTag();
        score.putString("name", "@p");
        score.putString("objective", "kills" + random.nextInt(3));
        return score;
    }

    private static CompoundTag hover(final Random random, final int depth) {
        final CompoundTag hover = new CompoundTag();
        final String action = HOVERS[random.nextInt(HOVERS.length)];
        hover.putString("action", action);
        switch (action) {
            case "show_item" -> {
                final CompoundTag item = new CompoundTag();
                item.putString("id", "minecraft:diamond_sword");
                item.putInt("count", 1 + random.nextInt(3));
                final CompoundTag data = new CompoundTag();
                data.put("v", numberish(random));
                data.put("arr", random.nextBoolean() ? new IntArrayTag(new int[]{1, 2, random.nextInt()})
                    : random.nextBoolean() ? new LongArrayTag(new long[]{random.nextLong()}) : new ByteArrayTag(new byte[]{1, (byte) random.nextInt()}));
                final CompoundTag components = new CompoundTag();
                components.put("minecraft:custom_data", data);
                item.put("components", components);
                hover.put("contents", item);
            }
            case "show_entity" -> {
                final CompoundTag entity = new CompoundTag();
                entity.putString("type", "minecraft:zombie");
                entity.put("id", new IntArrayTag(new int[]{random.nextInt(), 2, 3, 4}));
                if (random.nextBoolean()) entity.put("name", randomComponent(random, depth + 1));
                hover.put("contents", entity);
            }
            default -> hover.put("contents", randomComponent(random, depth + 1));
        }
        return hover;
    }

    private static Tag numberish(final Random random) {
        return switch (random.nextInt(7)) {
            case 0 -> new ByteTag((byte) random.nextInt());
            case 1 -> new ShortTag((short) random.nextInt());
            case 2 -> new IntTag(random.nextInt());
            case 3 -> new LongTag(random.nextLong());
            case 4 -> new FloatTag(random.nextBoolean() ? -0f : random.nextFloat());
            case 5 -> new DoubleTag(random.nextBoolean() ? Double.NaN : random.nextDouble());
            default -> new StringTag(text(random));
        };
    }

    private static String text(final Random random) {
        final String[] words = {"", "Kills: ", "12", "§cRed", "Ünïcödé ✓", "Steve", "\"quoted\"", "[VIP] "};
        return words[random.nextInt(words.length)];
    }
}
