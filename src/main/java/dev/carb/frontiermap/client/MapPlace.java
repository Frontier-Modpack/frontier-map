package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.MapIcon;
import dev.carb.frontiermap.api.MapMark;
import dev.carb.frontiermap.label.LabelShape;
import dev.carb.frontiermap.label.MapLabel;
import dev.carb.frontiermap.label.MapLabels;
import dev.carb.frontiermap.net.PinBoard;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.Map;

/**
 * A place of the large map that can be pinned: a mark that is a place ({@link MapMark#asPlace}) or a place name. The id
 * says which of the two it is, and is all the other players get of it besides the spot.
 */
record MapPlace(String id, int x, int z) {
    private static final String MARK = "mark:", LABEL = "label:";
    /** Blocks between a mark and a name, or two clicks, that are the same place. */
    private static final double SAME = 8;

    static MapPlace of(String markId, MapMark mark) { return new MapPlace(MARK + markId, mark.x(), mark.z()); }

    /** A place name clicked at this block: the mark it belongs to if there is one, or its spot; along a river or a street, the block itself. */
    static MapPlace of(MapLabel label, int clickX, int clickZ) {
        LabelShape shape = label.shape();
        if (shape instanceof LabelShape.Trail) return new MapPlace(LABEL + label.id(), clickX, clickZ);
        int x = Mth.floor(shape.anchorX()), z = Mth.floor(shape.anchorZ());
        for (Map.Entry<String, MapMark> mark : MapCanvas.places().entrySet())
            if (near(mark.getValue().x(), mark.getValue().z(), x, z)) return of(mark.getKey(), mark.getValue());
        return new MapPlace(LABEL + label.id(), x, z);
    }

    boolean isAt(PinBoard.Pin pin) { return pin.place().equals(id) || near(pin.x(), pin.z(), x, z); }

    private static boolean near(int ax, int az, int bx, int bz) { return Math.hypot(ax - bx, az - bz) <= SAME; }

    /** The icon this player's own map has for the place, or null. */
    static MapIcon iconOf(String id) {
        MapMark mark = markOf(id);
        return mark == null ? null : mark.icon();
    }

    /** The name, only if this player's own map says it; null otherwise. */
    static Component nameOf(String id) {
        MapMark mark = markOf(id);
        if (mark != null) return mark.title();
        if (!id.startsWith(LABEL)) return null;
        ResourceLocation key = ResourceLocation.tryParse(id.substring(LABEL.length()));
        MapLabel label = key == null ? null : MapLabels.index().byId(key);
        return label != null && MapLabels.standing(label) && MapLabels.named(label) ? label.text() : null;
    }

    private static MapMark markOf(String id) {
        return id.startsWith(MARK) ? MapCanvas.places().get(id.substring(MARK.length())) : null;
    }
}
