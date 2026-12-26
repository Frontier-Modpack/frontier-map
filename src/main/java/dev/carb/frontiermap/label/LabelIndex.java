package dev.carb.frontiermap.label;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Labels bucketed by 256-block cells, so a query only meets the labels near it. Built once per resource reload. */
public final class LabelIndex {
    public static final LabelIndex EMPTY = new LabelIndex(List.of());
    private static final int CELL_SHIFT = 8;
    private static int queries;

    private final Long2ObjectOpenHashMap<List<MapLabel>> cells = new Long2ObjectOpenHashMap<>();
    private final Map<ResourceLocation, MapLabel> byId = new HashMap<>();
    private final int size;

    LabelIndex(List<MapLabel> labels) {
        List<MapLabel> sorted = new ArrayList<>(labels);
        sorted.sort(Comparator.comparingInt((MapLabel l) -> l.kind().rank).thenComparing(l -> l.id().toString()));
        for (int i = 0; i < sorted.size(); i++) {
            MapLabel label = sorted.get(i);
            label.setOrder(i);
            byId.put(label.id(), label);
            LabelShape s = label.shape();
            int x0 = Mth.floor(s.minX()) >> CELL_SHIFT, x1 = Mth.floor(s.maxX()) >> CELL_SHIFT;
            int z0 = Mth.floor(s.minZ()) >> CELL_SHIFT, z1 = Mth.floor(s.maxZ()) >> CELL_SHIFT;
            for (int cz = z0; cz <= z1; cz++)
                for (int cx = x0; cx <= x1; cx++)
                    cells.computeIfAbsent(key(cx, cz), k -> new ArrayList<>()).add(label);
        }
        this.size = sorted.size();
    }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL); }

    public boolean isEmpty() { return size == 0; }

    /** The label with this id ({@code <namespace>:<file name>}), or null. Never changed after the build: safe from any thread. */
    public MapLabel byId(ResourceLocation id) { return byId.get(id); }
    public int size() { return size; }

    /** Adds every label whose bounds touch the rectangle, each once. Client thread only. */
    public void collect(double minX, double minZ, double maxX, double maxZ, List<MapLabel> out) {
        int stamp = ++queries;
        int x0 = Mth.floor(minX) >> CELL_SHIFT, x1 = Mth.floor(maxX) >> CELL_SHIFT;
        int z0 = Mth.floor(minZ) >> CELL_SHIFT, z1 = Mth.floor(maxZ) >> CELL_SHIFT;
        for (int cz = z0; cz <= z1; cz++)
            for (int cx = x0; cx <= x1; cx++) {
                List<MapLabel> cell = cells.get(key(cx, cz));
                if (cell == null) continue;
                for (int i = 0; i < cell.size(); i++) {
                    MapLabel label = cell.get(i);
                    if (label.stamp == stamp) continue;
                    label.stamp = stamp;
                    out.add(label);
                }
            }
    }
}
