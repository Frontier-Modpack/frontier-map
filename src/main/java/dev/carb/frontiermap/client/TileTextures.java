package dev.carb.frontiermap.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.carb.frontiermap.FrontierMap;
import dev.carb.frontiermap.store.MapStore;
import dev.carb.frontiermap.store.TileEvent;
import dev.carb.frontiermap.terrain.PaperPalette;
import dev.carb.frontiermap.tile.MapTile;
import dev.carb.frontiermap.tile.TileKey;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.Set;

/**
 * The textures of the open map, on the render thread only. Each tile has a full texture when close and a quarter-size one
 * when far. They are created when first seen and all freed when the map closes, so a closed map holds no video memory.
 */
final class TileTextures implements AutoCloseable {
    /** Full textures alive at once (1 MB each); further out the map uses overviews. */
    static final int MAX_DETAIL = 40;
    private static final int EVENTS_PER_FRAME = 64;

    private static final class Slot {
        DynamicTexture texture;
        ResourceLocation id;
        boolean requested;
        boolean dirty;
        long lastFrame;
    }

    private final MapStore store;
    private final Long2ObjectMap<Slot> detail = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<Slot> overview = new Long2ObjectOpenHashMap<>();
    private final Set<Slot> changed = new HashSet<>();
    private int nextId;
    private long frame;

    TileTextures(MapStore store) {
        this.store = store;
    }

    /** Applies what the map's thread has finished, within a fixed amount of work per frame. */
    void update() {
        frame++;
        evict(detail, MAX_DETAIL);
        evict(overview, 512);
        for (int i = 0; i < EVENTS_PER_FRAME; i++) {
            TileEvent event = store.events().poll();
            if (event == null)
                break;
            switch (event) {
                case TileEvent.Image image -> install(image);
                case TileEvent.Patch patch -> patch(patch);
            }
        }
        for (Slot slot : changed) {
            if (slot.texture != null)
                slot.texture.upload();
            slot.dirty = false;
        }
        changed.clear();
    }

    /** The texture for a tile, or null while it is not ready (asking the map's thread for it once). */
    ResourceLocation get(long key, boolean wantDetail) {
        Slot slot = (wantDetail ? detail : overview).computeIfAbsent(key, k -> new Slot());
        slot.lastFrame = frame;
        if (slot.texture == null && !slot.requested) {
            slot.requested = true;
            store.request(key, wantDetail);
        }
        return slot.id;
    }

    private void evict(Long2ObjectMap<Slot> slots, int maximum) {
        var entries = slots.long2ObjectEntrySet().iterator();
        while (entries.hasNext()) {
            Slot slot = entries.next().getValue();
            if (frame - slot.lastFrame > 120 || (slots.size() > maximum && slot.lastFrame < frame - 1)) {
                changed.remove(slot);
                if (slot.id != null) Minecraft.getInstance().getTextureManager().release(slot.id);
                entries.remove();
            }
        }
    }

    private void install(TileEvent.Image image) {
        Slot slot = (image.detail() ? detail : overview).get(image.key());
        if (slot == null || image.pixels() == null)
            return;
        int size = image.detail() ? MapTile.SIZE : MapTile.OVERVIEW_SIZE;
        if (slot.texture == null) {
            slot.texture = new DynamicTexture(size, size, false);
            slot.id = ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "map_tile/" + nextId++);
            Minecraft.getInstance().getTextureManager().register(slot.id, slot.texture);
        }
        NativeImage target = slot.texture.getPixels();
        for (int z = 0; z < size; z++)
            for (int x = 0; x < size; x++)
                target.setPixelRGBA(x, z, colour(image.pixels()[z * size + x]));
        markChanged(slot);
    }

    private void patch(TileEvent.Patch patch) {
        Slot full = detail.get(patch.key());
        if (full != null) {
            if (full.texture == null)
                full.requested = false;
            else {
                NativeImage target = full.texture.getPixels();
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++)
                        target.setPixelRGBA(patch.chunkX() * 16 + x, patch.chunkZ() * 16 + z,
                                colour(patch.pixels()[z * 16 + x]));
                markChanged(full);
            }
        }
        Slot far = overview.get(patch.key());
        if (far != null) {
            if (far.texture == null)
                far.requested = false;
            else {
                NativeImage target = far.texture.getPixels();
                for (int z = 0; z < 4; z++)
                    for (int x = 0; x < 4; x++)
                        target.setPixelRGBA(patch.chunkX() * 4 + x, patch.chunkZ() * 4 + z,
                                colour(MapTile.commonest(patch.pixels(), 16, x * 4, z * 4)));
                markChanged(far);
            }
        }
    }

    private static int colour(byte packed) { return (packed & 0xFF) >> 2 == 0 ? 0 : PaperPalette.abgr(packed); }

    private void markChanged(Slot slot) {
        if (!slot.dirty) {
            slot.dirty = true;
            changed.add(slot);
        }
    }

    static int tileOf(double block) {
        return (int) Math.floor(block) >> TileKey.BLOCK_SHIFT;
    }

    @Override
    public void close() {
        release(detail);
        release(overview);
        changed.clear();
    }

    private static void release(Long2ObjectMap<Slot> slots) {
        for (Slot slot : slots.values())
            if (slot.id != null)
                Minecraft.getInstance().getTextureManager().release(slot.id);
        slots.clear();
    }
}
