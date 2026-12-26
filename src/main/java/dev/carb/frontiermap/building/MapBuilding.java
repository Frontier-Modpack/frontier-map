package dev.carb.frontiermap.building;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * A building's icon on both maps: a small picture on its centre, a name for the tooltip of the large map, and the
 * conditions that say it stands. No coordinate is ever shown.
 *
 * @param icon      the texture, {@code <namespace>:textures/gui/building/<name>.png}, {@link #ICON_SIZE} square
 * @param name      the name as shown (a proper name from a file, or a player's home made by the caller), or null when
 *                  {@link #translate} is used
 * @param translate a language key for the name, resolved at hover time through the narrative text of the API
 * @param requires  flags that must all be set ({@code FrontierMapApi#setBuiltFlags}); empty: always standing
 * @param foundWith a place name that must be found first (null: none)
 * @param order     higher wins where two icons would touch
 */
public record MapBuilding(ResourceLocation id, ResourceLocation icon, Component name, String translate, int x, int z,
                          ResourceLocation dimension, List<String> requires, ResourceLocation foundWith, int order) {
    /** Pixels of every building icon texture (the drawing, a dark outline and a pale halo). */
    public static final int ICON_SIZE = 14;

    public MapBuilding {
        requires = List.copyOf(requires);
    }

    /** The tooltip: the name as given, or the key in the narrative language. */
    public Component title() {
        return name != null ? name : dev.carb.frontiermap.api.FrontierMapApi.text(translate);
    }
}
