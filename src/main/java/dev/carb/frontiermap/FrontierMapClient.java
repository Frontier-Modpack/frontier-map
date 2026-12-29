package dev.carb.frontiermap;

import dev.carb.frontiermap.client.MapClient;
import dev.carb.frontiermap.client.MapKeys;
import dev.carb.frontiermap.client.MapPeople;
import dev.carb.frontiermap.client.MapPins;
import dev.carb.frontiermap.client.MapSettings;
import dev.carb.frontiermap.client.MapWaypoints;
import dev.carb.frontiermap.client.Minimap;
import dev.carb.frontiermap.client.PingRings;
import dev.carb.frontiermap.label.LabelLoader;
import dev.carb.frontiermap.net.MapPings;
import dev.carb.frontiermap.net.MapPresence;
import dev.carb.frontiermap.net.PlacePins;
import dev.carb.frontiermap.net.WaypointRules;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.common.NeoForge;

/** The map, its keys and its survey. Never loaded on a dedicated server. */
@Mod(value = FrontierMap.MODID, dist = Dist.CLIENT)
public final class FrontierMapClient {
    public FrontierMapClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, MapSettings.SPEC);
        WaypointRules.onClient(MapWaypoints::setAllowed);
        MapPings.onClient(PingRings::receive);
        PlacePins.onClient(MapPins::pinned, MapPins::unpinned);
        MapPresence.onClient(MapPeople::receive);
        dev.carb.frontiermap.client.MapSyncClient.install();
        modBus.addListener(MapKeys::register);
        modBus.addListener((RegisterClientReloadListenersEvent event) -> {
            event.registerReloadListener(new LabelLoader());
            event.registerReloadListener(new dev.carb.frontiermap.zone.ZoneLoader());
            event.registerReloadListener(new dev.carb.frontiermap.building.BuildingLoader());
            event.registerReloadListener(new dev.carb.frontiermap.client.WaypointIcons());
        });
        NeoForge.EVENT_BUS.addListener(MapClient::onLogin);
        NeoForge.EVENT_BUS.addListener(MapClient::onLogout);
        NeoForge.EVENT_BUS.addListener(MapClient::onClone);
        NeoForge.EVENT_BUS.addListener(MapClient::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(MapClient::onTick);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.WaypointIcons::onFrame);
        NeoForge.EVENT_BUS.addListener(Minimap::render);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, true,
                net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Pre.class, Minimap::shiftEffectsDown);
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Post.class, Minimap::restoreEffects);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.WorldSights::onRenderStage);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.WorldSights::onTick);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.WorldSights::render);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.WaypointShare::onChat);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.WaypointShare::registerCommand);
        NeoForge.EVENT_BUS.addListener(dev.carb.frontiermap.client.ZoneHint::registerCommand);
    }
}
