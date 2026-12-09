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
package com.viaversion.viaversion.eagler;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.NumberTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.libs.mcstructs.text.Style;
import com.viaversion.viaversion.libs.mcstructs.text.TextComponent;
import com.viaversion.viaversion.libs.mcstructs.text.TextFormatting;
import com.viaversion.viaversion.libs.mcstructs.text.components.TranslationComponent;
import com.viaversion.viaversion.libs.mcstructs.text.events.hover.impl.TextHoverEvent;
import com.viaversion.viaversion.util.SerializerVersion;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * ArchMC: text for Eaglercraft 1.8/1.12.2 clients that declared {@link EaglerModern} features (zeus
 * {@code docs/modern-backports.md} section 2).
 * <ul>
 *     <li>client JSON keeps {@code "color":"#RRGGBB"} for {@link EaglerModern#HEX_JSON} and {@code "shadow_color"}
 *     (int ARGB) for {@link EaglerModern#SHADOW_COLOR}; everything else is what the stock serializer writes</li>
 *     <li>legacy strings carry {@code §x§R§R§G§G§B§B} for hex colors and {@code §y§A§A§R§R§G§G§B§B} for shadow
 *     colors ({@link EaglerModern#LEGACY_HEX})</li>
 * </ul>
 */
public final class EaglerModernText {

    /**
     * Holds a hex color while ViaBackwards' 1.16 -> 1.15.2 rewriter would flatten it; never reaches a client.
     */
    public static final String HIDDEN_HEX_KEY = "viaversion:eagler_hex";
    public static final String SHADOW_COLOR_KEY = "shadow_color";
    /**
     * Team prefix/suffix, objective display names and sidebar entries for {@link EaglerModern#LONG_TEAM_TEXT} clients.
     */
    public static final int LONG_TEXT_LIMIT = 256;

    private static final char SECTION = '§';
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private EaglerModernText() {
    }

    // -----------------------------------------------------------------------
    // Server components -> client JSON

    /**
     * @param serverText    a 26.x text component tag
     * @param features      the client's {@link EaglerModern} features
     * @param clientVersion 1.8 or 1.12.2
     * @return the component as the client's JSON, keeping hex and shadow colors the client declared
     */
    public static @Nullable JsonElement toClientJson(final @Nullable Tag serverText, final int features, final ProtocolVersion clientVersion) {
        if (serverText == null) {
            return null;
        }
        return toClientJson(SerializerVersion.V1_21_6.toComponent(serverText), features, clientVersion);
    }

    /**
     * @param component     a text component
     * @param features      the client's {@link EaglerModern} features
     * @param clientVersion 1.8 or 1.12.2
     * @return the component as the client's JSON, keeping hex and shadow colors the client declared
     */
    public static @Nullable JsonElement toClientJson(final @Nullable TextComponent component, final int features, final ProtocolVersion clientVersion) {
        if (component == null) {
            return null;
        }
        final TextComponent downgraded = component.copy();
        downgrade(downgraded);
        final SerializerVersion serializer = clientVersion.olderThan(ProtocolVersion.v1_9) ? SerializerVersion.V1_8 : SerializerVersion.V1_12;
        final JsonElement json = serializer.toJson(downgraded);
        restoreStyle(component, json, features);
        return json;
    }

    /**
     * A style-only JSON object ({@code {"color":"#ffaa00","bold":true}}) for number formats.
     */
    public static JsonObject styleToClientJson(final Style style, final int features, final ProtocolVersion clientVersion) {
        final TextComponent component = TextComponent.of("");
        component.setStyle(style.copy());
        final JsonElement json = toClientJson(component, features, clientVersion);
        final JsonObject object = json instanceof JsonObject o ? o : new JsonObject();
        object.remove("text");
        return object;
    }

    /**
     * Flattens hex colors to the closest legacy color and drops shadow colors, like the stock downgrade, so the old
     * serializers can write the component.
     */
    private static void downgrade(final TextComponent component) {
        final Style style = component.getStyle();
        final TextFormatting color = style.getColor();
        if (color != null && color.isRGBColor()) {
            style.setFormatting(closestLegacyColor(color.getRgbValue()));
        }
        style.setShadowColor(null);
        if (style.getHoverEvent() instanceof TextHoverEvent hover && hover.getText() != null) {
            // Copies share the hover event: downgrade a copy of it
            final TextComponent hoverText = hover.getText().copy();
            downgrade(hoverText);
            style.setHoverEvent(new TextHoverEvent(hoverText));
        }
        for (final TextComponent sibling : component.getSiblings()) {
            downgrade(sibling);
        }
        if (component instanceof TranslationComponent translation) {
            for (final Object arg : translation.getArgs()) {
                if (arg instanceof TextComponent argComponent) {
                    downgrade(argComponent);
                }
            }
        }
    }

    /**
     * Walks the component and the JSON written from its downgraded copy side by side, putting back hex and shadow
     * colors the client declared.
     */
    private static void restoreStyle(final TextComponent component, final @Nullable JsonElement json, final int features) {
        if (!(json instanceof JsonObject object)) {
            return;
        }
        final Style style = component.getStyle();
        final TextFormatting color = style.getColor();
        if ((features & EaglerModern.HEX_JSON) != 0 && color != null && color.isRGBColor()) {
            object.addProperty("color", hexColor(color.getRgbValue()));
        }
        final Integer shadow = style.getShadowColor();
        if ((features & EaglerModern.SHADOW_COLOR) != 0 && shadow != null) {
            object.addProperty(SHADOW_COLOR_KEY, shadow);
        }

        final JsonElement hoverElement = object.has("hoverEvent") ? object.get("hoverEvent") : object.get("hover_event");
        if (style.getHoverEvent() instanceof TextHoverEvent hover && hover.getText() != null && hoverElement instanceof JsonObject hoverJson) {
            JsonElement hoverText = hoverJson.get("value");
            if (hoverText == null) {
                hoverText = hoverJson.get("contents");
            }
            if (hoverText == null) {
                hoverText = hoverJson.get("text");
            }
            restoreStyle(hover.getText(), hoverText, features);
        }

        final List<TextComponent> siblings = component.getSiblings();
        if (!siblings.isEmpty() && object.get("extra") instanceof JsonArray extra) {
            final int offset = extra.size() - siblings.size(); // The serializer may put the root's own text first
            for (int i = 0; i < siblings.size() && i + offset < extra.size(); i++) {
                if (i + offset >= 0) {
                    restoreStyle(siblings.get(i), extra.get(i + offset), features);
                }
            }
        }
        if (component instanceof TranslationComponent translation && object.get("with") instanceof JsonArray with) {
            final Object[] args = translation.getArgs();
            for (int i = 0; i < args.length && i < with.size(); i++) {
                if (args[i] instanceof TextComponent arg) {
                    restoreStyle(arg, with.get(i), features);
                }
            }
        }
    }

    private static final TextFormatting[] LEGACY_COLORS = {
        TextFormatting.BLACK, TextFormatting.DARK_BLUE, TextFormatting.DARK_GREEN, TextFormatting.DARK_AQUA,
        TextFormatting.DARK_RED, TextFormatting.DARK_PURPLE, TextFormatting.GOLD, TextFormatting.GRAY,
        TextFormatting.DARK_GRAY, TextFormatting.BLUE, TextFormatting.GREEN, TextFormatting.AQUA,
        TextFormatting.RED, TextFormatting.LIGHT_PURPLE, TextFormatting.YELLOW, TextFormatting.WHITE
    };

    /**
     * The closest of the 16 legacy colors, with the same metric and tie order as ViaBackwards' 1.16 -> 1.15.2
     * rewriter, so flattened text matches the stock chain.
     */
    public static TextFormatting closestLegacyColor(final int rgb) {
        final int r = (rgb >> 16) & 0xFF;
        final int g = (rgb >> 8) & 0xFF;
        final int b = rgb & 0xFF;
        TextFormatting closest = null;
        int smallestDiff = 0;
        for (final TextFormatting color : LEGACY_COLORS) {
            final int value = color.getRgbValue();
            if (value == rgb) {
                return color;
            }
            final int cr = (value >> 16) & 0xFF;
            final int cg = (value >> 8) & 0xFF;
            final int cb = value & 0xFF;
            final int rAverage = (cr + r) / 2;
            final int rDiff = cr - r;
            final int gDiff = cg - g;
            final int bDiff = cb - b;
            final int diff = ((2 + (rAverage >> 8)) * rDiff * rDiff)
                + (4 * gDiff * gDiff)
                + ((2 + ((255 - rAverage) >> 8)) * bDiff * bDiff);
            if (closest == null || diff < smallestDiff) {
                closest = color;
                smallestDiff = diff;
            }
        }
        return closest;
    }

    public static String hexColor(final int rgb) {
        final StringBuilder builder = new StringBuilder(7).append('#');
        for (int shift = 20; shift >= 0; shift -= 4) {
            builder.append(HEX[(rgb >> shift) & 0xF]);
        }
        return builder.toString();
    }

    // -----------------------------------------------------------------------
    // Shadow colors in the 1.20.3 tag -> JSON conversion

    /**
     * Copies {@code shadow_color} from a component tag to the JSON converted from it (the 1.20.3 -> 1.20.2 step
     * drops it), walking both side by side.
     *
     * @return the json
     */
    public static @Nullable JsonElement copyShadowColors(final @Nullable Tag tag, final @Nullable JsonElement json) {
        if (tag instanceof CompoundTag compound && json instanceof JsonObject object) {
            final int shadow = shadowColor(compound.get(SHADOW_COLOR_KEY));
            if (shadow != 0 || compound.contains(SHADOW_COLOR_KEY)) {
                object.addProperty(SHADOW_COLOR_KEY, shadow);
            }
            copyShadowColors(compound.get("extra"), object.get("extra"));
            copyShadowColors(compound.get("with"), object.get("with"));
        } else if (tag instanceof ListTag<?> list && json instanceof JsonArray array) {
            final int offset = array.size() - list.size();
            for (int i = 0; i < list.size(); i++) {
                if (i + offset >= 0 && i + offset < array.size()) {
                    copyShadowColors(unwrap(list.get(i)), array.get(i + offset));
                }
            }
        }
        return json;
    }

    private static Tag unwrap(final Tag tag) {
        // Mixed 1.20.3 lists wrap entries in a compound with an empty key
        if (tag instanceof CompoundTag compound && compound.size() == 1 && compound.get("") != null) {
            return compound.get("");
        }
        return tag;
    }

    /**
     * @return true if the tag holds a shadow color anywhere
     */
    public static boolean hasShadowColor(final @Nullable Tag tag) {
        if (tag instanceof CompoundTag compound) {
            if (compound.contains(SHADOW_COLOR_KEY)) {
                return true;
            }
            for (final Map.Entry<String, Tag> entry : compound.entrySet()) {
                if (hasShadowColor(entry.getValue())) {
                    return true;
                }
            }
        } else if (tag instanceof ListTag<?> list) {
            for (final Tag entry : list) {
                if (hasShadowColor(entry)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Reads a shadow color the way 26.x does: an int ARGB, or a list of 4 floats {@code [r, g, b, a]}.
     */
    static int shadowColor(final @Nullable Tag tag) {
        if (tag instanceof NumberTag number) {
            return number.asInt();
        }
        if (tag instanceof ListTag<?> list && list.size() == 4) {
            int argb = 0;
            final int[] shifts = {16, 8, 0, 24};
            for (int i = 0; i < 4; i++) {
                if (!(list.get(i) instanceof NumberTag channel)) {
                    return 0;
                }
                argb |= (Math.round(Math.max(0, Math.min(1, channel.asFloat())) * 255) & 0xFF) << shifts[i];
            }
            return argb;
        }
        return 0;
    }

    // -----------------------------------------------------------------------
    // Hex colors through ViaBackwards' 1.16 -> 1.15.2 color flattening

    /**
     * Moves a hex color into {@link #HIDDEN_HEX_KEY}, where the 1.16 -> 1.15.2 rewriter does not look.
     *
     * @return true if a color was hidden
     */
    public static boolean hideHex(final JsonElement element) {
        if (!(element instanceof JsonObject object) || !(object.get("color") instanceof JsonPrimitive color)) {
            return false;
        }
        final String value = color.getAsString();
        if (value.isEmpty() || value.charAt(0) != '#') {
            return false;
        }
        object.remove("color");
        object.add(HIDDEN_HEX_KEY, color);
        return true;
    }

    /**
     * Puts a color hidden by {@link #hideHex(JsonElement)} back.
     */
    public static void restoreHex(final JsonElement element) {
        if (element instanceof JsonObject object) {
            final JsonElement hidden = object.remove(HIDDEN_HEX_KEY);
            if (hidden != null) {
                object.add("color", hidden);
            }
        }
    }

    /**
     * Makes a root component with a hex color a colorless parent of itself, so the color sits on a child, which
     * {@link #hideHex(JsonElement)}/{@link #restoreHex(JsonElement)} protect around the rewriter.
     *
     * @return true if the root was wrapped
     */
    public static boolean wrapHexRoot(final JsonObject root) {
        if (!(root.get("color") instanceof JsonPrimitive color) || color.getAsString().isEmpty() || color.getAsString().charAt(0) != '#') {
            return false;
        }
        final JsonObject inner = new JsonObject();
        for (final Map.Entry<String, JsonElement> entry : root.entrySet()) {
            inner.add(entry.getKey(), entry.getValue());
        }
        for (final String key : List.copyOf(root.keySet())) {
            root.remove(key);
        }
        root.addProperty("text", "");
        final JsonArray extra = new JsonArray(1);
        extra.add(inner);
        root.add("extra", extra);
        return true;
    }

    // -----------------------------------------------------------------------
    // Legacy strings

    /**
     * @param json        JSON text (any version from 1.8 to 1.20.2, plus {@code shadow_color})
     * @param shadowCodes whether to write {@code §y} shadow colors
     * @return the legacy string with {@code §x} hex colors
     */
    public static String jsonToLegacy(final JsonElement json, final boolean shadowCodes) {
        final TextComponent component = jsonToComponent(json);
        return component != null ? toLegacy(component, shadowCodes) : "";
    }

    /**
     * Reads pre-1.20.3 JSON text that may hold hex colors and {@code shadow_color}.
     */
    public static @Nullable TextComponent jsonToComponent(final JsonElement json) {
        TextComponent component;
        try {
            component = SerializerVersion.V1_16.toComponent(json);
        } catch (final RuntimeException e) {
            component = SerializerVersion.V1_12.toComponent(json);
        }
        if (component != null) {
            copyShadowColors(json, component);
        }
        return component;
    }

    /**
     * Reads JSON text that may hold hex colors with the closest legacy colors in their place, for the pre-1.16
     * serializers ViaBackwards uses after its 1.16 -> 1.15.2 step.
     *
     * @return the component, or null if the JSON holds no hex color (read it as usual)
     */
    public static @Nullable TextComponent flattenedComponent(final JsonElement json) {
        if (!hasHexColor(json)) {
            return null;
        }
        final TextComponent component;
        try {
            component = SerializerVersion.V1_16.toComponent(json);
        } catch (final RuntimeException e) {
            return null;
        }
        if (component != null) {
            downgrade(component);
        }
        return component;
    }

    /**
     * Converts JSON text between serializer versions like {@code ComponentUtil#convertJson}, but keeps hex colors
     * (for {@link EaglerModern#HEX_JSON}/{@link EaglerModern#LEGACY_HEX}) and {@code shadow_color} (for
     * {@link EaglerModern#SHADOW_COLOR}/{@link EaglerModern#LEGACY_HEX}), which the older serializers drop.
     *
     * @return the converted JSON, or null if there is nothing to keep (convert as usual)
     */
    public static @Nullable JsonElement convertKeepingColors(final @Nullable JsonElement json, final SerializerVersion to, final int features) {
        return convertKeepingColors(json, to, features, null);
    }

    /**
     * @param prepare applied to the copy that is serialized, like the stock conversion does (hover events)
     */
    public static @Nullable JsonElement convertKeepingColors(final @Nullable JsonElement json, final SerializerVersion to, final int features,
                                                             final java.util.function.@Nullable Consumer<TextComponent> prepare) {
        if (json == null || (features & (EaglerModern.HEX_JSON | EaglerModern.LEGACY_HEX | EaglerModern.SHADOW_COLOR)) == 0
            || !hasHexColor(json) && !hasShadowColor(json)) {
            return null;
        }
        final TextComponent component;
        try {
            component = jsonToComponent(json);
        } catch (final RuntimeException e) {
            return null;
        }
        if (component == null) {
            return null;
        }
        final TextComponent downgraded = component.copy();
        downgrade(downgraded);
        if (prepare != null) {
            prepare.accept(downgraded);
        }
        final JsonElement converted = to.toJson(downgraded);
        int keep = 0;
        if ((features & (EaglerModern.HEX_JSON | EaglerModern.LEGACY_HEX)) != 0) {
            keep |= EaglerModern.HEX_JSON;
        }
        if ((features & (EaglerModern.SHADOW_COLOR | EaglerModern.LEGACY_HEX)) != 0) {
            keep |= EaglerModern.SHADOW_COLOR;
        }
        restoreStyle(component, converted, keep);
        return converted;
    }

    /**
     * @return true if the JSON text holds a {@code shadow_color} anywhere
     */
    public static boolean hasShadowColor(final @Nullable JsonElement json) {
        if (json instanceof JsonObject object) {
            if (object.has(SHADOW_COLOR_KEY)) {
                return true;
            }
            for (final Map.Entry<String, JsonElement> entry : object.entrySet()) {
                if ((entry.getValue().isJsonObject() || entry.getValue().isJsonArray()) && hasShadowColor(entry.getValue())) {
                    return true;
                }
            }
        } else if (json instanceof JsonArray array) {
            for (final JsonElement element : array) {
                if (hasShadowColor(element)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return true if the JSON text holds a {@code #RRGGBB} color anywhere
     */
    public static boolean hasHexColor(final @Nullable JsonElement json) {
        if (json instanceof JsonObject object) {
            if (object.get("color") instanceof JsonPrimitive color && color.isString()) {
                final String value = color.getAsString();
                if (!value.isEmpty() && value.charAt(0) == '#') {
                    return true;
                }
            }
            for (final Map.Entry<String, JsonElement> entry : object.entrySet()) {
                if ((entry.getValue().isJsonObject() || entry.getValue().isJsonArray()) && hasHexColor(entry.getValue())) {
                    return true;
                }
            }
        } else if (json instanceof JsonArray array) {
            for (final JsonElement element : array) {
                if (hasHexColor(element)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The stock legacy conversion of JSON text that may still hold hex colors: they become the closest legacy color,
     * as ViaBackwards' 1.16 -> 1.15.2 rewriter would have made them.
     */
    public static String jsonToStockLegacy(final JsonElement json) {
        TextComponent component;
        try {
            component = SerializerVersion.V1_16.toComponent(json);
        } catch (final RuntimeException e) {
            component = SerializerVersion.V1_12.toComponent(json);
        }
        if (component == null) {
            return "";
        }
        downgrade(component);
        return component.asLegacyFormatString();
    }

    private static void copyShadowColors(final JsonElement json, final TextComponent component) {
        if (json instanceof JsonArray array) {
            // An array is its first element with the rest as siblings
            if (!array.isEmpty()) {
                copyShadowColors(array.get(0), component);
                final List<TextComponent> siblings = component.getSiblings();
                final int offset = siblings.size() - (array.size() - 1);
                for (int i = 1; i < array.size(); i++) {
                    final int index = offset + i - 1;
                    if (index >= 0 && index < siblings.size()) {
                        copyShadowColors(array.get(i), siblings.get(index));
                    }
                }
            }
            return;
        }
        if (!(json instanceof JsonObject object)) {
            return;
        }
        if (object.get(SHADOW_COLOR_KEY) instanceof JsonPrimitive shadow && shadow.isNumber()) {
            component.getStyle().setShadowColor(shadow.getAsInt());
        } else if (object.get(SHADOW_COLOR_KEY) instanceof JsonArray floats && floats.size() == 4) {
            int argb = 0;
            final int[] shifts = {16, 8, 0, 24};
            for (int i = 0; i < 4; i++) {
                argb |= (Math.round(Math.max(0, Math.min(1, floats.get(i).getAsFloat())) * 255) & 0xFF) << shifts[i];
            }
            component.getStyle().setShadowColor(argb);
        }
        if (object.get("extra") instanceof JsonArray extra) {
            final List<TextComponent> siblings = component.getSiblings();
            final int offset = siblings.size() - extra.size();
            for (int i = 0; i < extra.size(); i++) {
                if (offset + i >= 0 && offset + i < siblings.size()) {
                    copyShadowColors(extra.get(i), siblings.get(offset + i));
                }
            }
        }
        if (component instanceof TranslationComponent translation && object.get("with") instanceof JsonArray with) {
            final Object[] args = translation.getArgs();
            for (int i = 0; i < args.length && i < with.size(); i++) {
                if (args[i] instanceof TextComponent arg) {
                    copyShadowColors(with.get(i), arg);
                }
            }
        }
    }

    /**
     * @param component   a text component
     * @param shadowCodes whether to write {@code §y} shadow colors
     * @return the legacy string: like the stock conversion, but hex colors become {@code §x§R§R§G§G§B§B} and shadow
     * colors {@code §y§A§A§R§R§G§G§B§B}
     */
    public static String toLegacy(final TextComponent component, final boolean shadowCodes) {
        final LegacyWriter writer = new LegacyWriter(shadowCodes);
        writer.write(component, new Style());
        return writer.builder.toString();
    }

    /**
     * Cuts a legacy string to {@code limit} characters without leaving a broken formatting code at the end (a lone
     * {@code §}, or a {@code §x}/{@code §y} sequence missing digits).
     */
    public static String cutLegacy(final String legacy, final int limit) {
        if (legacy.length() <= limit) {
            return legacy;
        }
        String cut = legacy.substring(0, limit);
        // Find the last sequence start and drop it if incomplete
        for (int i = Math.max(0, cut.length() - 18); i < cut.length() - 1; i++) {
            if (cut.charAt(i) == SECTION && (cut.charAt(i + 1) == 'x' || cut.charAt(i + 1) == 'y')) {
                final int needed = 2 + (cut.charAt(i + 1) == 'x' ? 12 : 16);
                if (cut.length() - i < needed) {
                    cut = cut.substring(0, i);
                    break;
                }
            }
        }
        if (!cut.isEmpty() && cut.charAt(cut.length() - 1) == SECTION) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut;
    }

    /**
     * @param tag a 26.x text component tag
     */
    public static String tagToLegacy(final @Nullable Tag tag, final boolean shadowCodes) {
        if (tag == null) {
            return "";
        }
        return toLegacy(SerializerVersion.V1_21_6.toComponent(tag), shadowCodes);
    }

    private static final class LegacyWriter {
        private final StringBuilder builder = new StringBuilder();
        private final boolean shadowCodes;
        private @Nullable String lastCodes;
        private boolean lastShadow;

        private LegacyWriter(final boolean shadowCodes) {
            this.shadowCodes = shadowCodes;
        }

        private void write(final TextComponent component, final Style parent) {
            final Style style = merge(parent, component.getStyle());
            if (component instanceof TranslationComponent translation) {
                final TextComponent resolved = translation.resolveIntoComponents();
                resolved.getStyle().setParent(null);
                writeChildren(resolved, style);
            } else {
                append(style, component.asSingleString());
            }
            for (final TextComponent sibling : component.getSiblings()) {
                write(sibling, style);
            }
        }

        private void writeChildren(final TextComponent resolved, final Style style) {
            final Style merged = merge(style, resolved.getStyle());
            append(merged, resolved.asSingleString());
            for (final TextComponent sibling : resolved.getSiblings()) {
                write(sibling, merged);
            }
        }

        private void append(final Style style, final String text) {
            if (text.isEmpty()) {
                return;
            }
            final String codes = codes(style);
            if (!codes.equals(lastCodes)) {
                final boolean dropShadow = lastShadow && (!shadowCodes || style.getShadowColor() == null);
                if (lastCodes != null && !lastCodes.isEmpty() && (codes.isEmpty() || style.getColor() == null || dropShadow)) {
                    builder.append(SECTION).append('r');
                }
                builder.append(codes);
                lastCodes = codes;
                lastShadow = shadowCodes && style.getShadowColor() != null;
            }
            builder.append(text);
        }

        private String codes(final Style style) {
            final StringBuilder codes = new StringBuilder();
            final TextFormatting color = style.getColor();
            if (color != null) {
                if (color.isRGBColor()) {
                    codes.append(SECTION).append('x');
                    appendHexPairs(codes, color.getRgbValue(), 6);
                } else {
                    codes.append(SECTION).append(color.getCode());
                }
            }
            final Integer shadow = style.getShadowColor();
            if (shadowCodes && shadow != null) {
                codes.append(SECTION).append('y');
                appendHexPairs(codes, shadow, 8);
            }
            if (Boolean.TRUE.equals(style.getObfuscated())) {
                codes.append(SECTION).append('k');
            }
            if (Boolean.TRUE.equals(style.getBold())) {
                codes.append(SECTION).append('l');
            }
            if (Boolean.TRUE.equals(style.getStrikethrough())) {
                codes.append(SECTION).append('m');
            }
            if (Boolean.TRUE.equals(style.getUnderlined())) {
                codes.append(SECTION).append('n');
            }
            if (Boolean.TRUE.equals(style.getItalic())) {
                codes.append(SECTION).append('o');
            }
            return codes.toString();
        }

        private static void appendHexPairs(final StringBuilder builder, final int value, final int digits) {
            for (int shift = (digits - 1) * 4; shift >= 0; shift -= 4) {
                builder.append(SECTION).append(HEX[(value >> shift) & 0xF]);
            }
        }

        private static Style merge(final Style parent, final Style child) {
            final Style merged = new Style();
            final TextFormatting color = child.getColor() != null ? child.getColor() : parent.getColor();
            if (color != null) {
                merged.setFormatting(color);
            }
            merged.setShadowColor(child.getShadowColor() != null ? child.getShadowColor() : parent.getShadowColor());
            merged.setBold(child.getBold() != null ? child.getBold() : parent.getBold());
            merged.setItalic(child.getItalic() != null ? child.getItalic() : parent.getItalic());
            merged.setUnderlined(child.getUnderlined() != null ? child.getUnderlined() : parent.getUnderlined());
            merged.setStrikethrough(child.getStrikethrough() != null ? child.getStrikethrough() : parent.getStrikethrough());
            merged.setObfuscated(child.getObfuscated() != null ? child.getObfuscated() : parent.getObfuscated());
            return merged;
        }
    }
}
