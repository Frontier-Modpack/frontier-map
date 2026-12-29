package dev.carb.frontiermap;

import dev.carb.frontiermap.net.MapPings;
import dev.carb.frontiermap.net.MapPresence;
import dev.carb.frontiermap.net.PlacePins;
import dev.carb.frontiermap.net.ServerMapSync;
import dev.carb.frontiermap.net.WaypointRules;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/**
 * Frontier Map: a survey map on paper. The map itself is client side ({@link FrontierMapClient}); on a server the mod
 * is optional and adds the option that turns player waypoints off, passes map pings and pinned places between players and tells
 * everyone where the other players and their animals are, and keeps each player's map ({@link ServerMapSync}).
 */
@Mod(FrontierMap.MODID)
public final class FrontierMap {
    public static final String MODID = "frontier_map";

    public FrontierMap(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, WaypointRules.SPEC);
        modBus.addListener(WaypointRules::registerPayloads);
        modBus.addListener(WaypointRules::onConfigReload);
        NeoForge.EVENT_BUS.addListener(WaypointRules::onServerStarted);
        NeoForge.EVENT_BUS.addListener(WaypointRules::onLogin);
        modBus.addListener(MapPings::registerPayloads);
        NeoForge.EVENT_BUS.addListener(MapPings::onLogout);
        NeoForge.EVENT_BUS.addListener(MapPings::onServerStopped);
        modBus.addListener(PlacePins::registerPayloads);
        NeoForge.EVENT_BUS.addListener(PlacePins::onTick);
        NeoForge.EVENT_BUS.addListener(PlacePins::onLogin);
        NeoForge.EVENT_BUS.addListener(PlacePins::onServerStopped);
        modBus.addListener(MapPresence::registerPayloads);
        modBus.addListener(MapPresence::onConfigReload);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, EntityJoinLevelEvent.class, MapPresence::onJoin);
        NeoForge.EVENT_BUS.addListener(MapPresence::onLeave);
        NeoForge.EVENT_BUS.addListener(MapPresence::onTick);
        NeoForge.EVENT_BUS.addListener(MapPresence::onLogin);
        NeoForge.EVENT_BUS.addListener(MapPresence::onRespawn);
        NeoForge.EVENT_BUS.addListener(MapPresence::onChangedDimension);
        NeoForge.EVENT_BUS.addListener(MapPresence::onLogout);
        NeoForge.EVENT_BUS.addListener(MapPresence::onServerStopped);
        modBus.addListener(ServerMapSync::registerPayloads);
        NeoForge.EVENT_BUS.addListener(ServerMapSync::onLogin);
        NeoForge.EVENT_BUS.addListener(ServerMapSync::onLogout);
        NeoForge.EVENT_BUS.addListener(ServerMapSync::onTick);
        NeoForge.EVENT_BUS.addListener(ServerMapSync::onServerStopping);
    }
}
