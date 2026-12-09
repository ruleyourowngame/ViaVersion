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
package com.viaversion.viaversion.velocity.listeners;

import com.velocitypowered.api.event.EventManager;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.eagler.EaglerModern;
import io.netty.channel.ChannelHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * ArchMC: reads the {@code eagler_modern} handshake profile data EaglerXServer hands to plugins and records it in
 * {@link EaglerModern}. Registered reflectively, so ViaVersion has no compile dependency on EaglerXServer and runs
 * unchanged without it.
 */
public final class EaglerModernListener {
    static final String EVENT_CLASS = "net.lax1dude.eaglercraft.backend.server.api.velocity.event.EaglercraftInitializePlayerEvent";
    static final String LOGIN_CONNECTION_CLASS = "net.lax1dude.eaglercraft.backend.server.api.IBaseLoginConnection";
    static final String EAGLER_PLUGIN_ID = "eaglerxserver";

    private final Logger logger;
    private final Method getPlayer;
    private final Method getExtraProfileData;
    private final Method getUniqueId;

    EaglerModernListener(final Class<?> eventClass, final Class<?> loginConnectionClass, final Logger logger) throws NoSuchMethodException {
        this.logger = logger;
        this.getPlayer = eventClass.getMethod("getPlayer");
        this.getExtraProfileData = eventClass.getMethod("getExtraProfileData");
        this.getUniqueId = loginConnectionClass.getMethod("getUniqueId");
    }

    /**
     * Registers the listener if EaglerXServer is installed.
     *
     * @return true if registered
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean register(final Object plugin, final ProxyServer proxy, final Logger logger) {
        EaglerModern.setUuidResolver(EaglerModernListener::backendPlayer);

        final ClassLoader loader = proxy.getPluginManager().getPlugin(EAGLER_PLUGIN_ID)
            .flatMap(PluginContainer::getInstance)
            .map(instance -> instance.getClass().getClassLoader())
            .orElse(EaglerModernListener.class.getClassLoader());
        final Class<?> eventClass;
        final Class<?> loginConnectionClass;
        try {
            eventClass = Class.forName(EVENT_CLASS, false, loader);
            loginConnectionClass = Class.forName(LOGIN_CONNECTION_CLASS, false, loader);
        } catch (final ClassNotFoundException | LinkageError e) {
            return false;
        }

        final EaglerModernListener listener;
        try {
            listener = new EaglerModernListener(eventClass, loginConnectionClass, logger);
        } catch (final NoSuchMethodException e) {
            logger.log(Level.WARNING, "EaglerXServer is installed but its player init event is not the expected one, eagler-modern is off", e);
            return false;
        }

        final EventManager events = proxy.getEventManager();
        events.register(plugin, (Class) eventClass, event -> listener.onInitializePlayer(event));
        events.register(plugin, DisconnectEvent.class, event -> onDisconnect(event.getPlayer(), proxy.getPlayer(event.getPlayer().getUniqueId()).orElse(null)));
        logger.info("Reading eagler_modern client features from EaglerXServer");
        return true;
    }

    void onInitializePlayer(final Object event) {
        try {
            final Object player = getPlayer.invoke(event);
            if (player == null) {
                return;
            }
            final UUID uuid = (UUID) getUniqueId.invoke(player);
            final Map<?, ?> extra = (Map<?, ?>) getExtraProfileData.invoke(event);
            accept(uuid, extra);
        } catch (final IllegalAccessException | InvocationTargetException | ClassCastException e) {
            logger.log(Level.WARNING, "Failed to read eagler_modern profile data", e);
        }
    }

    /**
     * Forgets a leaving player's features, unless another connection with the same uuid is the one online: a rejoin
     * kicks the old connection after the new one declared its features, and a rejected duplicate login leaves the
     * online player's in place.
     *
     * @param leaving the disconnecting player
     * @param online  the player the proxy has online with that uuid, if any
     */
    static void onDisconnect(final Player leaving, final @Nullable Player online) {
        if (online == null || online == leaving) {
            EaglerModern.remove(leaving.getUniqueId());
        }
    }

    /**
     * Records a player's declared features from its extra profile data (EaglerXServer passes null when there is none).
     */
    static void accept(final @Nullable UUID uuid, final @Nullable Map<?, ?> extraProfileData) {
        if (uuid == null) {
            return;
        }
        final Object value = extraProfileData != null ? extraProfileData.get(EaglerModern.PROFILE_KEY) : null;
        final int features = value instanceof byte[] data ? EaglerModern.parseProfileData(data) : -1;
        if (features == -1) {
            EaglerModern.remove(uuid);
        } else {
            EaglerModern.set(uuid, EaglerModern.VERSION, features);
        }
    }

    private static @Nullable Method getAssociation;

    /**
     * The player of a proxy to backend connection, before the backend's login success told Via the uuid.
     */
    static @Nullable UUID backendPlayer(final UserConnection user) {
        if (!user.isClientSide() || user.getChannel() == null) {
            return null;
        }
        final ChannelHandler handler = user.getChannel().pipeline().get("handler");
        if (handler == null) {
            return null;
        }
        try {
            Method method = getAssociation;
            if (method == null) {
                method = getAssociation = Class.forName("com.velocitypowered.proxy.connection.MinecraftConnection").getMethod("getAssociation");
            }
            return method.invoke(handler) instanceof ServerConnection connection ? connection.getPlayer().getUniqueId() : null;
        } catch (final ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }
}
