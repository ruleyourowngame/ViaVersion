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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.protocol.AbstractSimpleProtocol;
import com.viaversion.viaversion.protocols.v1_12_2to1_13.packet.ClientboundPackets1_13;
import com.viaversion.viaversion.protocols.v1_15_2to1_16.packet.ClientboundPackets1_16;
import com.viaversion.viaversion.rewriter.text.ComponentRewriterBase;
import com.viaversion.viaversion.rewriter.text.JsonNBTComponentRewriter;
import com.viaversion.viaversion.util.ComponentUtil;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shared helpers ViaBackwards and ViaRewind call, gated on the features of the connection whose packet is being
 * transformed.
 */
class EaglerModernHooksTest extends PlatformTestBase {

    private final UUID player = UUID.randomUUID();

    @AfterEach
    void reset() {
        EaglerModern.remove(player);
    }

    private <T> T withPacket(final UserConnection user, final ClientboundPackets1_13 type, final java.util.function.Supplier<T> action) {
        final PacketWrapper previous = EaglerModern.enter(PacketWrapper.create(type, user));
        try {
            return action.get();
        } finally {
            EaglerModern.exit(previous);
        }
    }

    @Test
    void jsonToLegacyWritesHexForCapableClientsOnly() {
        final String json = "{\"text\":\"Lobby\",\"color\":\"#55ffaa\"}";
        EaglerModern.set(player, 1, EaglerModern.LEGACY_HEX);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_12_2, player);
        final UserConnection stock = EaglerModernTest.user(ProtocolVersion.v1_12_2, UUID.randomUUID());

        assertEquals("§x§5§5§f§f§a§aLobby", withPacket(capable, ClientboundPackets1_13.SET_ENTITY_DATA, () -> ComponentUtil.jsonToLegacy(json)));
        assertEquals("§x§5§5§f§f§a§aLobby", withPacket(capable, ClientboundPackets1_13.SET_ENTITY_DATA, () -> ComponentUtil.jsonToLegacy(JsonParser.parseString(json))));
        final String stockLegacy = ComponentUtil.jsonToLegacy(json);
        assertEquals(stockLegacy, withPacket(stock, ClientboundPackets1_13.SET_ENTITY_DATA, () -> ComponentUtil.jsonToLegacy(json)));
        // Team text goes through ViaBackwards' color cleanup, which would mangle §x: the closest legacy color, like
        // stock after ViaBackwards' 1.16 flattening, unless the fork asks
        final String flattened = ComponentUtil.jsonToLegacy("{\"text\":\"Lobby\",\"color\":\"green\"}");
        assertEquals(flattened, withPacket(capable, ClientboundPackets1_13.SET_PLAYER_TEAM, () -> ComponentUtil.jsonToLegacy(json)));
        final UserConnection hexJsonOnly = EaglerModernTest.user(ProtocolVersion.v1_12_2, UUID.randomUUID());
        EaglerModern.set(hexJsonOnly.getProtocolInfo().getUuid(), 1, EaglerModern.HEX_JSON);
        assertEquals(flattened, withPacket(hexJsonOnly, ClientboundPackets1_13.SET_ENTITY_DATA, () -> ComponentUtil.jsonToLegacy(json)));
    }

    @Test
    void oldSerializersFlattenKeptHexColors() {
        final JsonElement json = JsonParser.parseString("{\"text\":\"Lore\",\"color\":\"#ffaa01\"}");
        EaglerModern.set(player, 1, EaglerModern.HEX_JSON);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_12_2, player);
        // ViaBackwards 1.14 -> 1.13.2 reads lore with the 1.12 serializer, which has no hex colors
        assertEquals("§6Lore", withPacket(capable, ClientboundPackets1_13.CONTAINER_SET_CONTENT,
            () -> com.viaversion.viaversion.util.SerializerVersion.V1_12.toComponent(json).asLegacyFormatString()));
    }

    @Test
    void oldSerializerConversionsKeepHexAndShadow() {
        // ViaBackwards 1.12 -> 1.11.1 re-serializes titles with the 1.12 and 1.9 serializers
        final String json = "{\"text\":\"T\",\"color\":\"#123456\",\"shadow_color\":-16777216}";
        EaglerModern.set(player, 1, EaglerModern.HEX_JSON | EaglerModern.SHADOW_COLOR);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_8, player);
        final JsonObject kept = withPacket(capable, ClientboundPackets1_13.SET_TITLES, () -> ComponentUtil.convertJsonOrEmpty(json,
            com.viaversion.viaversion.util.SerializerVersion.V1_12, com.viaversion.viaversion.util.SerializerVersion.V1_9)).getAsJsonObject();
        assertEquals("#123456", kept.get("color").getAsString());
        assertEquals(-16777216, kept.get("shadow_color").getAsInt());

        final JsonObject stock = ComponentUtil.convertJsonOrEmpty(json, com.viaversion.viaversion.util.SerializerVersion.V1_12,
            com.viaversion.viaversion.util.SerializerVersion.V1_9).getAsJsonObject();
        assertNull(stock.get("shadow_color"));
        assertNull(stock.get("color"));
    }

    @Test
    void hoverEventsConvertLikeStock() {
        // ViaBackwards 1.16 -> 1.15.2 converts nodes with hover events from the 1.16 to the 1.15 format
        final String json = "{\"text\":\"item\",\"color\":\"#123456\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"text\":\"tip\",\"color\":\"#abcdef\"}}}";
        EaglerModern.set(player, 1, EaglerModern.HEX_JSON);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_12_2, player);
        final JsonObject kept = withPacket(capable, ClientboundPackets1_13.CHAT, () -> ComponentUtil.convertJson(JsonParser.parseString(json),
            com.viaversion.viaversion.util.SerializerVersion.V1_16, com.viaversion.viaversion.util.SerializerVersion.V1_15)).getAsJsonObject();
        final JsonObject stock = ComponentUtil.convertJson(JsonParser.parseString(json.replace("#123456", "dark_aqua").replace("#abcdef", "aqua")),
            com.viaversion.viaversion.util.SerializerVersion.V1_16, com.viaversion.viaversion.util.SerializerVersion.V1_15).getAsJsonObject();
        assertEquals("#123456", kept.get("color").getAsString());
        assertEquals(stock.getAsJsonObject("hoverEvent").keySet(), kept.getAsJsonObject("hoverEvent").keySet());
        assertTrue(kept.getAsJsonObject("hoverEvent").toString().contains("#abcdef"), kept.toString());
    }

    @Test
    void serverboundTextStaysStock() {
        EaglerModern.set(player, 1, EaglerModern.LEGACY_HEX);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_12_2, player);
        final PacketWrapper previous = EaglerModern.enter(PacketWrapper.create(
            com.viaversion.viaversion.protocols.v1_12_2to1_13.packet.ServerboundPackets1_13.SIGN_UPDATE, capable));
        try {
            assertEquals(0, EaglerModern.currentFeatures());
        } finally {
            EaglerModern.exit(previous);
        }
        assertEquals(EaglerModern.LEGACY_HEX, withPacket(capable, ClientboundPackets1_13.CHAT, EaglerModern::currentFeatures));
    }

    @Test
    void flatteningMatchesViaBackwards() {
        // Values from ViaBackwards' TranslatableRewriter1_16 metric (ties go to the earlier color)
        assertEquals(com.viaversion.viaversion.libs.mcstructs.text.TextFormatting.GREEN, EaglerModernText.closestLegacyColor(0x55ffaa));
        assertEquals(com.viaversion.viaversion.libs.mcstructs.text.TextFormatting.GOLD, EaglerModernText.closestLegacyColor(0xffaa01));
        assertEquals(com.viaversion.viaversion.libs.mcstructs.text.TextFormatting.RED, EaglerModernText.closestLegacyColor(0xff5555));
    }

    @Test
    void tagToJsonKeepsShadowColorForCapableClientsOnly() {
        final Tag tag = EaglerModernTextTest.gradient();
        EaglerModern.set(player, 1, EaglerModern.SHADOW_COLOR);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_8, player);

        final JsonElement kept = withPacket(capable, ClientboundPackets1_13.CHAT, () -> ComponentUtil.tagToJson(tag));
        assertEquals(0x80112233, kept.getAsJsonObject().get("shadow_color").getAsInt());
        assertNull(ComponentUtil.tagToJson(tag).getAsJsonObject().get("shadow_color"));

        final String keptString = withPacket(capable, ClientboundPackets1_13.CHAT, () -> ComponentUtil.tagToJsonString(tag));
        assertEquals(0x80112233, JsonParser.parseString(keptString).getAsJsonObject().get("shadow_color").getAsInt());
    }

    /**
     * ViaBackwards' TranslatableRewriter1_16, reduced to what matters: it lets the base run, then flattens the color
     * of the node it was called with.
     */
    static final class FlatteningRewriter extends JsonNBTComponentRewriter<ClientboundPackets1_16> {
        FlatteningRewriter(final Protocol<ClientboundPackets1_16, ?, ?, ?> protocol) {
            super(protocol, ReadType.JSON);
        }

        @Override
        public void processText(final UserConnection connection, final JsonElement value) {
            super.processText(connection, value);
            if (value instanceof JsonObject object && object.has("color") && object.get("color").getAsString().startsWith("#")) {
                object.addProperty("color", "red");
            }
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void hexSurvivesTheBackwardsFlatteningProtocol() {
        final Protocol protocol = new AbstractSimpleProtocol() {
        };
        ComponentRewriterBase.setHexFlatteningProtocol(protocol);
        final FlatteningRewriter rewriter = new FlatteningRewriter(protocol);

        EaglerModern.set(player, 1, EaglerModern.HEX_JSON);
        final UserConnection capable = EaglerModernTest.user(ProtocolVersion.v1_12_2, player);
        final JsonElement kept = rewriter.processText(capable, "{\"text\":\"a\",\"color\":\"#123456\",\"extra\":[{\"text\":\"b\",\"color\":\"#abcdef\"}]}");
        assertEquals(JsonParser.parseString("{\"text\":\"\",\"extra\":[{\"text\":\"a\",\"extra\":[{\"text\":\"b\",\"color\":\"#abcdef\"}],\"color\":\"#123456\"}]}"), kept);

        final UserConnection stock = EaglerModernTest.user(ProtocolVersion.v1_12_2, UUID.randomUUID());
        final JsonElement flattened = rewriter.processText(stock, "{\"text\":\"a\",\"color\":\"#123456\",\"extra\":[{\"text\":\"b\",\"color\":\"#abcdef\"}]}");
        assertEquals(JsonParser.parseString("{\"text\":\"a\",\"color\":\"red\",\"extra\":[{\"text\":\"b\",\"color\":\"red\"}]}"), flattened);
        ComponentRewriterBase.setHexFlatteningProtocol(null);
    }
}
