package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.net.MapPresence;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The other players and their animals on both maps. With the mod on the server they come from {@link MapPresence},
 * at any distance; players the client has loaded are drawn where they really are. Without it, only what the client
 * already has close by: the players, and the tamed animals whose owner the client can read (a horse's owner is never
 * sent to clients, so no horses). Animals the server has out of its loaded land come {@code stale}: drawn in grey and
 * a little faded where they were last seen, under the live ones. Client thread only.
 */
public final class MapPeople {
    private static final int LOCAL_SCAN = 20;
    private static final float STALE_ALPHA = 0.8f;

    /** From the server, in arrival order. */
    private static final Map<UUID, MapPresence.Spot> players = new LinkedHashMap<>();
    private static final Map<UUID, MapPresence.Spot> creatures = new LinkedHashMap<>();
    private static boolean showPlayers = true, showCreatures = true;
    /** Without the mod on the server: what the client has loaded, refreshed once a second while a map is drawn. */
    private static List<Player> nearPlayers = List.of();
    private static List<Entity> nearCreatures = List.of();
    private static int ticks;

    /**
     * Where each sign is drawn now: it glides toward the last known place instead of jumping at every update. A far jump snaps.
     */
    private static final Map<UUID, double[]> shown = new java.util.HashMap<>();
    private static long lastFrame;
    private static double ease;
    private static final double EASE_PER_SECOND = 4, SNAP_SQ = 96 * 96;

    private MapPeople() {}

    public static void receive(MapPresence.Update update) {
        if (update.reset()) { players.clear(); creatures.clear(); }
        showPlayers = update.players();
        showCreatures = update.creatures();
        for (UUID id : update.gone()) { players.remove(id); creatures.remove(id); }
        for (MapPresence.Spot spot : update.put())
            (spot.player() ? players : creatures).put(spot.id(), spot);
        if (!showPlayers) players.clear();
        if (!showCreatures) creatures.clear();
    }

    /** Logout, respawn and change of dimension: the server sends a fresh list after each of them. */
    public static void clear() {
        players.clear();
        creatures.clear();
        showPlayers = true;
        showCreatures = true;
        forgetNear();
    }

    private static void forgetNear() {
        if (!nearPlayers.isEmpty()) nearPlayers = List.of();
        if (!nearCreatures.isEmpty()) nearCreatures = List.of();
        ticks = 0;
    }

    private static boolean served(Minecraft mc) {
        ClientPacketListener connection = mc.getConnection();
        return connection != null && connection.hasChannel(MapPresence.Update.TYPE);
    }

    /** Every client tick in the Overworld. The local lists are kept only while a map is drawn and the server is silent. */
    static void tick(Minecraft mc, boolean drawing) {
        if (!drawing || served(mc) || mc.level == null || mc.player == null) {
            forgetNear();
            return;
        }
        if (ticks++ % LOCAL_SCAN != 0) return;    // the first tick a map shows, then once a second
        UUID me = mc.player.getUUID();
        List<Player> people = new ArrayList<>();
        for (Player player : mc.level.players())
            if (player != mc.player && shown(player)) people.add(player);
        List<Entity> animals = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering())
            if (entity instanceof OwnableEntity ownable && entity.isAlive()) {
                UUID owner = ownable.getOwnerUUID();
                if (owner != null) animals.add(entity);
            }
        nearPlayers = people;
        nearCreatures = animals;
    }

    private static boolean shown(Player player) { return !player.isSpectator() && !player.isInvisible() && player.isAlive(); }

    /** Animals first, then faces; the caller draws the own face above. Returns the tooltip under the pointer. */
    static Component draw(GuiGraphics g, MapCanvas canvas, double mouseX, double mouseY) {
        Minecraft mc = Minecraft.getInstance();
        if (!FrontierMapApi.hudVisible() || mc.level == null || mc.player == null
                || mc.level.dimension() != Level.OVERWORLD) return null;
        Component tip = null;
        List<Sign> signs = new ArrayList<>();
        long now = net.minecraft.Util.getMillis();
        double dt = lastFrame == 0 ? 1 : Math.min(1, (now - lastFrame) / 1000.0);
        if (dt > 0.5) shown.clear();             // map closed for a while: start from the true places
        lastFrame = now;
        ease = 1 - Math.exp(-EASE_PER_SECOND * dt);
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        tip = drawAll(g, canvas, mc, signs, mouseX, mouseY, seen);
        shown.keySet().retainAll(seen);
        return tip;
    }

    /** The place to draw a sign at this frame, eased from where it was drawn the frame before. */
    private static double[] glide(UUID id, double x, double z, java.util.Set<UUID> seen) {
        seen.add(id);
        double[] at = shown.get(id);
        if (at == null || (at[0] - x) * (at[0] - x) + (at[1] - z) * (at[1] - z) > SNAP_SQ) {
            at = new double[] {x, z};
            shown.put(id, at);
            return at;
        }
        at[0] += (x - at[0]) * ease;
        at[1] += (z - at[1]) * ease;
        return at;
    }

    private static Component drawAll(GuiGraphics g, MapCanvas canvas, Minecraft mc, List<Sign> signs,
                                     double mouseX, double mouseY, java.util.Set<UUID> seen) {
        Component tip = null;
        if (served(mc)) {
            // Grey first, so the live ones lie on top and win the pointer.
            for (boolean stale : new boolean[] {true, false})
                for (MapPresence.Spot spot : creatures.values()) {
                    if (spot.stale() != stale) continue;
                    EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(spot.type()).orElse(null);
                    double[] at = glide(spot.id(), spot.x() + 0.5, spot.z() + 0.5, seen);
                    signs.add(new Sign(icon(type, mine(spot), stale), spot.owner(), at[0], at[1],
                            stale ? STALE_ALPHA : 1, spot.name(), type, spot.ownerName(), stale));
                }
            tip = drawSigns(g, canvas, signs, mouseX, mouseY);
            for (MapPresence.Spot spot : players.values()) {
                Player live = mc.level.getPlayerByUUID(spot.id());
                double x = live != null ? live.getX() : spot.x() + 0.5, z = live != null ? live.getZ() : spot.z() + 0.5;
                double[] at = live != null ? new double[] {x, z} : glide(spot.id(), x, z, seen);
                if (canvas.face(g, skin(mc, spot.id()), at[0], at[1], mouseX, mouseY)) tip = Component.literal(spot.name());
            }
            return tip;
        }
        UUID me = mc.player.getUUID();
        for (Entity entity : nearCreatures) {
            if (entity.isRemoved()) continue;
            UUID owner = ((OwnableEntity) entity).getOwnerUUID();
            if (owner == null) continue;
            PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(owner) : null;
            signs.add(new Sign(icon(entity.getType(), me.equals(owner), false), owner, entity.getX(), entity.getZ(), 1,
                    entity.hasCustomName() ? entity.getCustomName().getString() : "", entity.getType(),
                    info != null ? info.getProfile().getName() : "", false));
        }
        tip = drawSigns(g, canvas, signs, mouseX, mouseY);
        for (Player player : nearPlayers) {
            if (player.isRemoved()) continue;
            if (canvas.face(g, skin(mc, player.getUUID()), player.getX(), player.getZ(), mouseX, mouseY))
                tip = Component.literal(player.getGameProfile().getName());
        }
        return tip;
    }

    /** One animal to draw: its sign, whose it is, where, and what its tooltip says. */
    private record Sign(ResourceLocation icon, UUID owner, double x, double z, float alpha,
                        String name, EntityType<?> type, String ownerName, boolean stale) {}

    /** Animals of one kind and one owner whose signs would overlap on screen: drawn once, with their number. */
    private static final class Herd {
        final Sign first;
        double sx, sy, x, z;
        int count = 1;
        Herd(Sign sign, double sx, double sy) { first = sign; this.sx = sx; this.sy = sy; x = sign.x(); z = sign.z(); }
    }

    /**
     * Herds instead of a heap of signs: signs of the same picture and owner closer on screen than
     * {@link #HERD_GAP} of a sign are drawn as one, at their middle, with how many they are. Done on screen distance,
     * so zooming in splits a herd into its animals again; nothing is hidden and the server sends each animal as before.
     * Greedy, one pass, a few dozen herds at most: cheap enough for every frame.
     */
    private static Component drawSigns(GuiGraphics g, MapCanvas canvas, List<Sign> signs, double mouseX, double mouseY) {
        if (signs.isEmpty()) return null;
        double gap = HERD_GAP * MapCanvas.CREATURE * canvas.peopleScale;
        List<Herd> herds = new ArrayList<>();
        for (Sign sign : signs) {
            double sx = canvas.screenX(sign.x()), sy = canvas.screenY(sign.z());
            Herd joined = null;
            for (Herd herd : herds)
                if (herd.first.icon().equals(sign.icon()) && herd.first.owner().equals(sign.owner())
                        && Math.abs(herd.sx - sx) < gap && Math.abs(herd.sy - sy) < gap) { joined = herd; break; }
            if (joined == null) { herds.add(new Herd(sign, sx, sy)); continue; }
            joined.count++;     // running middle, on screen and in the world
            joined.sx += (sx - joined.sx) / joined.count;
            joined.sy += (sy - joined.sy) / joined.count;
            joined.x += (sign.x() - joined.x) / joined.count;
            joined.z += (sign.z() - joined.z) / joined.count;
        }
        Component tip = null;
        for (Herd herd : herds) {
            Sign s = herd.first;
            if (canvas.creature(g, s.icon(), herd.x, herd.z, s.alpha(), herd.count, mouseX, mouseY))
                tip = herd.count > 1 ? herdTip(s.type(), herd.count, s.ownerName(), s.stale())
                        : creatureTip(s.name(), s.type(), s.ownerName(), s.stale());
        }
        return tip;
    }

    /** Signs closer than this share of a sign's size join one herd. */
    private static final double HERD_GAP = 0.8;

    private static Component herdTip(EntityType<?> type, int count, String owner, boolean stale) {
        String kind = type != null ? type.getDescription().getString() : "";
        return creatureTip(count + " \u00d7 " + kind, null, owner, stale);
    }

    /** The signs are pictures with their outline already in them (tools/gen_map_creature_icons.py): brass, silver or grey. */
    private static final Map<String, ResourceLocation> ICONS = new java.util.HashMap<>();

    private static ResourceLocation icon(EntityType<?> type, boolean mine, boolean stale) {
        String name = kind(type) + (stale ? "_stale" : mine ? "_mine" : "_other");
        return ICONS.computeIfAbsent(name, n -> MapCanvas.art("icon/" + n + "_o"));
    }

    /** The picture for a kind of animal, by its id's path so a mod's dog is a dog; anything else gets a paw. */
    static String kind(EntityType<?> type) {
        if (type == null) return "animal";
        return switch (BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath()) {
            case "horse", "skeleton_horse", "zombie_horse" -> "horse";
            case "donkey" -> "donkey";
            case "mule" -> "mule";
            case "cow", "mooshroom" -> "cow";
            case "sheep" -> "sheep";
            case "pig" -> "pig";
            case "goat" -> "goat";
            case "chicken" -> "chicken";
            case "rabbit" -> "rabbit";
            case "wolf", "herding_dog" -> "dog";
            case "cat", "ocelot" -> "cat";
            default -> "animal";
        };
    }

    /** True when the server's list already holds this animal, so other layers need not draw it again. */
    public static boolean hasCreature(UUID id) { return creatures.containsKey(id); }

    private static boolean mine(MapPresence.Spot spot) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && spot.owner().equals(mc.player.getUUID());
    }

    /**
     * Its name, or the kind of animal in Minecraft's language, then the owner, then for a grey one that it was last
     * seen here. Never where it is, nor when.
     */
    private static Component creatureTip(String name, EntityType<?> type, String owner, boolean stale) {
        List<String> lines = new ArrayList<>(3);
        String title = !name.isEmpty() ? name : type != null ? type.getDescription().getString() : "";
        if (!title.isEmpty()) lines.add(title);
        if (!owner.isEmpty())
            lines.add(FrontierMapApi.text("screen.frontier_map.owned_by").getString().replace("%s", owner));
        if (stale) lines.add(FrontierMapApi.text("screen.frontier_map.last_seen").getString());
        return lines.isEmpty() ? null : Component.literal(String.join("\n", lines));
    }

    /** The skin from the player list, which knows players far away too; the default face until it has loaded. */
    private static PlayerSkin skin(Minecraft mc, UUID id) {
        ClientPacketListener connection = mc.getConnection();
        PlayerInfo info = connection != null ? connection.getPlayerInfo(id) : null;
        return info != null ? info.getSkin() : DefaultPlayerSkin.get(id);
    }
}
