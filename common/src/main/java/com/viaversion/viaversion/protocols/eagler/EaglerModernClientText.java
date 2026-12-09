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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.viaversion.nbt.tag.ByteTag;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.IntArrayTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.NumberTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.eagler.EaglerModernText;
import com.viaversion.viaversion.libs.mcstructs.text.Style;
import com.viaversion.viaversion.util.SerializerVersion;
import com.viaversion.viaversion.util.ComponentUtil;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * ArchMC: turns 26.3 text (NBT) into the JSON the Eagler 1.8/1.12.2 clients parse, for the {@code Text} fields of
 * {@code eagler:modern} messages. Keeps {@code #RRGGBB} only for {@link EaglerModern#HEX_JSON} clients (others get the
 * nearest legacy color) and {@code shadow_color} only for {@link EaglerModern#SHADOW_COLOR} clients.
 * <p>
 * These messages never pass through the protocols that normally downgrade text, so they get their own pass: the shared
 * {@link EaglerModernText} converter, with a small local fallback for text it cannot read.
 */
final class EaglerModernClientText {
    private static final String[] NAMES = {
        "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
        "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"
    };
    private static final int[] RGB = {
        0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
        0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF
    };

    private EaglerModernClientText() {
    }

    /**
     * @param tag      26.3 text component
     * @param features the client's feature bits
     * @return client JSON text
     */
    static String text(final @Nullable Tag tag, final UserConnection user) {
        final int features = EaglerModern.features(user);
        if (tag != null) {
            try {
                final JsonElement json = EaglerModernText.toClientJson(tag, features, user.getProtocolInfo().protocolVersion());
                if (json != null) {
                    return json.toString();
                }
            } catch (final RuntimeException ignored) {
                // Fall back to the local conversion below
            }
        }
        final JsonElement json = tag == null ? null : ComponentUtil.tagToJson(tag);
        if (json == null) {
            return "{\"text\":\"\"}";
        }
        return component(json, features).toString();
    }

    /**
     * @param tag      26.3 style compound (number format {@code styled})
     * @param features the client's feature bits
     * @return a style-only JSON object
     */
    static String style(final @Nullable Tag tag, final UserConnection user) {
        final int features = EaglerModern.features(user);
        if (tag instanceof CompoundTag compound) {
            try {
                // A style-only compound is no text component: give it empty text to read its style
                final CompoundTag withText = compound.copy();
                withText.putString("text", "");
                final Style style = SerializerVersion.V1_21_6.toComponent(withText).getStyle();
                return EaglerModernText.styleToClientJson(style, features, user.getProtocolInfo().protocolVersion()).toString();
            } catch (final RuntimeException ignored) {
                // Fall back to the field by field conversion below
            }
        }
        final JsonObject in = new JsonObject();
        if (tag instanceof CompoundTag compound) {
            for (final Map.Entry<String, Tag> entry : compound.entrySet()) {
                final Tag value = entry.getValue();
                if (value instanceof StringTag string) {
                    in.addProperty(entry.getKey(), string.getValue());
                } else if (value instanceof ByteTag flag && !"shadow_color".equals(entry.getKey())) {
                    in.addProperty(entry.getKey(), flag.asByte() != 0);
                } else if (value instanceof NumberTag number) {
                    in.addProperty(entry.getKey(), number.asInt());
                } else if (value instanceof ListTag<?> || value instanceof IntArrayTag) {
                    final JsonElement json = ComponentUtil.tagToJson(value);
                    if (json != null) {
                        in.add(entry.getKey(), json);
                    }
                }
            }
        }
        final JsonObject out = new JsonObject();
        copyStyle(in, out, features);
        return out.toString();
    }

    private static JsonElement component(final JsonElement element, final int features) {
        if (element instanceof JsonPrimitive primitive) {
            return primitive.isString() ? primitive : new JsonPrimitive(primitive.getAsString());
        }
        if (element instanceof JsonArray array) {
            if (array.isEmpty()) {
                return new JsonPrimitive("");
            }
            final JsonObject root = component(array.get(0), features) instanceof JsonObject object ? object : wrap(array.get(0));
            final JsonArray extra = root.has("extra") ? root.getAsJsonArray("extra") : new JsonArray();
            for (int i = 1; i < array.size(); i++) {
                extra.add(component(array.get(i), features));
            }
            root.add("extra", extra);
            return root;
        }
        if (!(element instanceof JsonObject object)) {
            return new JsonPrimitive("");
        }

        final JsonObject out = new JsonObject();
        if (object.has("text")) {
            out.add("text", new JsonPrimitive(object.get("text").getAsString()));
        } else if (object.has("translate")) {
            out.add("translate", object.get("translate"));
            if (object.get("with") instanceof JsonArray with) {
                final JsonArray args = new JsonArray();
                for (final JsonElement arg : with) {
                    args.add(component(arg, features));
                }
                out.add("with", args);
            }
        } else if (object.has("keybind")) {
            out.add("text", new JsonPrimitive(object.get("keybind").getAsString()));
        } else if (object.has("score") || object.has("selector")) {
            // Resolved by the server for every real use; never resolvable on the client
            out.add("text", new JsonPrimitive(""));
        } else {
            out.add("text", new JsonPrimitive(""));
        }
        copyStyle(object, out, features);
        if (object.get("extra") instanceof JsonArray extra && !extra.isEmpty()) {
            final JsonArray outExtra = new JsonArray();
            for (final JsonElement child : extra) {
                outExtra.add(component(child, features));
            }
            out.add("extra", outExtra);
        }
        return out;
    }

    private static JsonObject wrap(final JsonElement element) {
        final JsonObject object = new JsonObject();
        object.add("text", new JsonPrimitive(element.isJsonPrimitive() ? element.getAsString() : ""));
        return object;
    }

    private static void copyStyle(final JsonObject from, final JsonObject to, final int features) {
        for (final Map.Entry<String, JsonElement> entry : from.entrySet()) {
            final String key = entry.getKey();
            final JsonElement value = entry.getValue();
            switch (key) {
                case "color" -> {
                    final String color = value.getAsString();
                    if (color.startsWith("#")) {
                        to.addProperty("color", (features & EaglerModern.HEX_JSON) != 0 ? color.toLowerCase(java.util.Locale.ROOT) : nearest(color));
                    } else {
                        to.addProperty("color", color);
                    }
                }
                case "shadow_color" -> {
                    if ((features & EaglerModern.SHADOW_COLOR) != 0) {
                        to.add("shadow_color", value);
                    }
                }
                case "bold", "italic", "underlined", "strikethrough", "obfuscated" -> to.add(key, value);
                default -> {
                    // Events, fonts and insertions mean nothing on a display or a sidebar line
                }
            }
        }
    }

    static String nearest(final String hex) {
        final int rgb;
        try {
            rgb = Integer.parseInt(hex.substring(1), 16);
        } catch (final NumberFormatException e) {
            return "white";
        }
        int best = 15;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 0; i < RGB.length; i++) {
            final int dr = ((rgb >> 16) & 0xFF) - ((RGB[i] >> 16) & 0xFF);
            final int dg = ((rgb >> 8) & 0xFF) - ((RGB[i] >> 8) & 0xFF);
            final int db = (rgb & 0xFF) - (RGB[i] & 0xFF);
            final long distance = (long) dr * dr + (long) dg * dg + (long) db * db;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return NAMES[best];
    }
}
