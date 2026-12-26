package dev.carb.frontiermap.net;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Where the other players' animals were last seen, kept in the Overworld's data ({@code frontier_map_last_seen}) so
 * they stay on the map in grey while the server has them unloaded, also after a restart. Written only by
 * {@link MapPresence}, on the server thread; marked dirty only when a place, a name or an owner changes.
 *
 * <p>A memory never expires by itself. Past {@link #LIMIT} the one seen longest ago is dropped.
 */
final class LastSeen extends SavedData {
    static final String NAME = "frontier_map_last_seen";
    static final int LIMIT = 2048;
    private static final SavedData.Factory<LastSeen> FACTORY = new SavedData.Factory<>(LastSeen::new, LastSeen::load);

    /** One animal as it was last seen. {@code seen} is the Overworld's game time. */
    record Memory(int x, int z, ResourceLocation type, String name, UUID owner, String ownerName, long seen) {
        boolean sameAs(MapPresence.Spot spot, int move) {
            int dx = spot.x() - x, dz = spot.z() - z;
            return dx * dx + dz * dz < move * move && type.equals(spot.type()) && name.equals(spot.name())
                    && owner.equals(spot.owner()) && ownerName.equals(spot.ownerName());
        }

        MapPresence.Spot spot(UUID id) {
            return new MapPresence.Spot(id, false, x, z, type, name, owner, ownerName, true);
        }
    }

    private final Map<UUID, Memory> memories = new HashMap<>();

    static LastSeen of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    Collection<Map.Entry<UUID, Memory>> all() { return memories.entrySet(); }

    /**
     * The animal is in sight as {@code spot} at {@code time}. The time is kept every check without marking the data
     * dirty: it only orders the memories for the limit and is saved with the next real change.
     */
    void see(MapPresence.Spot spot, long time, int move) {
        Memory old = memories.get(spot.id());
        if (old != null && old.sameAs(spot, move)) {
            memories.put(spot.id(), new Memory(old.x(), old.z(), old.type(), old.name(), old.owner(), old.ownerName(), time));
            return;
        }
        if (old == null && memories.size() >= LIMIT) dropOldest();
        memories.put(spot.id(), new Memory(spot.x(), spot.z(), spot.type(), spot.name(), spot.owner(), spot.ownerName(), time));
        setDirty();
    }

    /** The animal goes out of the loaded land: its exact last place, saved with its time. */
    void left(MapPresence.Spot spot, long time) {
        see(spot, time, 1);
        setDirty();
    }

    void forget(UUID id) {
        if (memories.remove(id) != null) setDirty();
    }

    private void dropOldest() {
        UUID oldest = null;
        long time = Long.MAX_VALUE;
        for (Map.Entry<UUID, Memory> entry : memories.entrySet())
            if (entry.getValue().seen() < time) { time = entry.getValue().seen(); oldest = entry.getKey(); }
        if (oldest != null) memories.remove(oldest);
    }

    // ---- saving ----------------------------------------------------------------------------------------------

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Memory> entry : memories.entrySet()) {
            Memory m = entry.getValue();
            CompoundTag one = new CompoundTag();
            one.putUUID("Id", entry.getKey());
            one.putInt("X", m.x());
            one.putInt("Z", m.z());
            one.putString("Type", m.type().toString());
            one.putString("Name", m.name());
            one.putUUID("Owner", m.owner());
            one.putString("OwnerName", m.ownerName());
            one.putLong("Seen", m.seen());
            list.add(one);
        }
        tag.put("Creatures", list);
        return tag;
    }

    private static LastSeen load(CompoundTag tag, HolderLookup.Provider registries) {
        LastSeen data = new LastSeen();
        ListTag list = tag.getList("Creatures", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag one = list.getCompound(i);
            ResourceLocation type = ResourceLocation.tryParse(one.getString("Type"));
            if (type == null || !one.hasUUID("Id") || !one.hasUUID("Owner")) continue;
            data.memories.put(one.getUUID("Id"), new Memory(one.getInt("X"), one.getInt("Z"), type,
                    MapPresence.trim(one.getString("Name")), one.getUUID("Owner"),
                    MapPresence.trim(one.getString("OwnerName")), one.getLong("Seen")));
        }
        while (data.memories.size() > LIMIT) data.dropOldest();
        return data;
    }
}
