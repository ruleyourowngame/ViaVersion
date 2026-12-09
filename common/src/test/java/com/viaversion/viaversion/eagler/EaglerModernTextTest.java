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
import com.google.gson.JsonParser;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.libs.mcstructs.text.Style;
import com.viaversion.viaversion.libs.mcstructs.text.TextComponent;
import com.viaversion.viaversion.libs.mcstructs.text.TextFormatting;
import com.viaversion.viaversion.util.SerializerVersion;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EaglerModernTextTest extends PlatformTestBase {

    static final int ALL = 0x1FF;

    /**
     * What a 26.3 server sends for a three-letter gradient ("ArchMC" style): one child per character.
     */
    static Tag gradient() {
        final CompoundTag root = new CompoundTag();
        root.putString("text", "");
        final ListTag<CompoundTag> extra = new ListTag<>(CompoundTag.class);
        final String[] colors = {"#ff5555", "#ff8844", "#ffbb33"};
        final String text = "Arc";
        for (int i = 0; i < 3; i++) {
            final CompoundTag letter = new CompoundTag();
            letter.putString("text", String.valueOf(text.charAt(i)));
            letter.putString("color", colors[i]);
            letter.putBoolean("bold", true);
            extra.add(letter);
        }
        root.put("extra", extra);
        root.putInt("shadow_color", 0x80112233);
        return root;
    }

    @Test
    void clientJsonKeepsHexAndShadowOnlyWhenDeclared() {
        final JsonObject json = EaglerModernText.toClientJson(gradient(), ALL, ProtocolVersion.v1_12_2).getAsJsonObject();
        assertEquals(0x80112233, json.get("shadow_color").getAsInt());
        final JsonArray extra = json.getAsJsonArray("extra");
        assertEquals("#ff5555", extra.get(0).getAsJsonObject().get("color").getAsString());
        assertEquals("#ff8844", extra.get(1).getAsJsonObject().get("color").getAsString());
        assertEquals("#ffbb33", extra.get(2).getAsJsonObject().get("color").getAsString());
        assertTrue(extra.get(2).getAsJsonObject().get("bold").getAsBoolean());

        // Stock: closest legacy colors, no shadow
        final JsonObject stock = EaglerModernText.toClientJson(gradient(), 0, ProtocolVersion.v1_8).getAsJsonObject();
        assertNull(stock.get("shadow_color"));
        final String firstColor = stock.getAsJsonArray("extra").get(0).getAsJsonObject().get("color").getAsString();
        assertFalse(firstColor.startsWith("#"));

        // Hex without shadow
        final JsonObject hexOnly = EaglerModernText.toClientJson(gradient(), EaglerModern.HEX_JSON, ProtocolVersion.v1_8).getAsJsonObject();
        assertNull(hexOnly.get("shadow_color"));
        assertEquals("#ff5555", hexOnly.getAsJsonArray("extra").get(0).getAsJsonObject().get("color").getAsString());
    }

    @Test
    void legacyUsesSectionXAndY() {
        final TextComponent component = SerializerVersion.V1_21_6.toComponent(gradient());
        assertEquals("§x§f§f§5§5§5§5§y§8§0§1§1§2§2§3§3§lA"
                + "§x§f§f§8§8§4§4§y§8§0§1§1§2§2§3§3§lr"
                + "§x§f§f§b§b§3§3§y§8§0§1§1§2§2§3§3§lc",
            EaglerModernText.toLegacy(component, true));
        assertEquals("§x§f§f§5§5§5§5§lA§x§f§f§8§8§4§4§lr§x§f§f§b§b§3§3§lc", EaglerModernText.toLegacy(component, false));
    }

    @Test
    void legacyKeepsNamedColorsAndResets() {
        final TextComponent component = TextComponent.of("a");
        component.getStyle().setFormatting(TextFormatting.RED);
        final TextComponent plain = TextComponent.of("b");
        plain.setStyle(new Style().setColor(0x123456));
        final TextComponent root = TextComponent.of("");
        root.append(component).append(plain).append(TextComponent.of("c"));
        assertEquals("§ca§x§1§2§3§4§5§6b§rc", EaglerModernText.toLegacy(root, false));
    }

    @Test
    void jsonToLegacyReadsHexAndShadowColor() {
        final JsonElement json = JsonParser.parseString("{\"text\":\"\",\"extra\":[{\"text\":\"Hi\",\"color\":\"#00aaff\",\"shadow_color\":-16777216},{\"text\":\"!\",\"color\":\"gold\"}]}");
        assertEquals("§x§0§0§a§a§f§f§y§f§f§0§0§0§0§0§0Hi§r§6!", EaglerModernText.jsonToLegacy(json, true));
        assertEquals("§x§0§0§a§a§f§f§y§f§f§0§0§0§0§0§0Hi§6!".replace("§y§f§f§0§0§0§0§0§0", ""), EaglerModernText.jsonToLegacy(json, false));
    }

    @Test
    void tagToJsonCopiesShadowColors() {
        final Tag tag = gradient();
        ((CompoundTag) ((ListTag<?>) ((CompoundTag) tag).get("extra")).get(1)).putInt("shadow_color", 0xFF000000);
        final JsonElement stock = SerializerVersion.V1_19_4.toJson(SerializerVersion.V1_20_3.toComponent(tag));
        assertNull(stock.getAsJsonObject().get("shadow_color"));
        final JsonObject json = EaglerModernText.copyShadowColors(tag, stock).getAsJsonObject();
        assertEquals(0x80112233, json.get("shadow_color").getAsInt());
        assertEquals(0xFF000000, json.getAsJsonArray("extra").get(1).getAsJsonObject().get("shadow_color").getAsInt());
        assertNull(json.getAsJsonArray("extra").get(0).getAsJsonObject().get("shadow_color"));
        assertTrue(EaglerModernText.hasShadowColor(tag));
    }

    @Test
    void floatListShadowColors() {
        final ListTag<com.viaversion.nbt.tag.FloatTag> floats = new ListTag<>(com.viaversion.nbt.tag.FloatTag.class);
        floats.add(new com.viaversion.nbt.tag.FloatTag(1F));
        floats.add(new com.viaversion.nbt.tag.FloatTag(0F));
        floats.add(new com.viaversion.nbt.tag.FloatTag(0F));
        floats.add(new com.viaversion.nbt.tag.FloatTag(0.5F));
        assertEquals(0x80FF0000, EaglerModernText.shadowColor(floats));
    }

    @Test
    void hexSurvivesAFlatteningRewriter() {
        // Mimics ViaBackwards' TranslatableRewriter1_16: the base (ViaVersion) runs first, then the subclass
        // flattens the color of the node it was called with
        final JsonObject root = JsonParser.parseString("{\"text\":\"a\",\"color\":\"#123456\",\"extra\":[{\"text\":\"b\",\"color\":\"#abcdef\"},\"c\"]}").getAsJsonObject();
        EaglerModernText.wrapHexRoot(root);
        flatten(root);
        assertEquals(JsonParser.parseString("{\"text\":\"\",\"extra\":[{\"text\":\"a\",\"color\":\"#123456\",\"extra\":[{\"text\":\"b\",\"color\":\"#abcdef\"},\"c\"]}]}"), root);
    }

    private static void flatten(final JsonElement element) {
        if (element instanceof JsonObject object) {
            if (object.get("extra") instanceof JsonArray extra) {
                for (final JsonElement child : extra) {
                    final boolean hidden = EaglerModernText.hideHex(child);
                    flatten(child);
                    if (hidden) {
                        EaglerModernText.restoreHex(child);
                    }
                }
            }
            if (object.has("color") && object.get("color").getAsString().startsWith("#")) {
                object.addProperty("color", "red");
            }
        }
    }

    @Test
    void styleOnlyJsonForNumberFormats() {
        final JsonObject style = EaglerModernText.styleToClientJson(new Style().setColor(0xffaa01).setBold(true), EaglerModern.HEX_JSON, ProtocolVersion.v1_8);
        assertEquals("#ffaa01", style.get("color").getAsString());
        assertTrue(style.get("bold").getAsBoolean());
        assertNull(style.get("text"));
    }

    @Test
    void cutLegacyDropsBrokenSequences() {
        final String hex = "§x§1§2§3§4§5§6";
        assertEquals("ab", EaglerModernText.cutLegacy("ab" + hex + "cd", 10));
        assertEquals("ab" + hex + "c", EaglerModernText.cutLegacy("ab" + hex + "cd", 17));
        assertEquals("ab", EaglerModernText.cutLegacy("ab§cd", 3));
        assertEquals("short", EaglerModernText.cutLegacy("short", 16));
    }
}
