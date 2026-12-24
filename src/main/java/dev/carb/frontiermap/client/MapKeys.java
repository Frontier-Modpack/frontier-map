package dev.carb.frontiermap.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public final class MapKeys {
    private static final String CATEGORY = "key.categories.frontier_map";

    public static final KeyMapping OPEN = key("open", KeyConflictContext.IN_GAME, GLFW.GLFW_KEY_M);
    public static final KeyMapping TOGGLE_MINIMAP = key("toggle_minimap", KeyConflictContext.IN_GAME, GLFW.GLFW_KEY_PERIOD);
    public static final KeyMapping ADD_WAYPOINT = key("add_waypoint", KeyConflictContext.IN_GAME, GLFW.GLFW_KEY_UNKNOWN);
    public static final KeyMapping TOGGLE_SIGHTS = key("toggle_sights", KeyConflictContext.IN_GAME, GLFW.GLFW_KEY_UNKNOWN);
    public static final KeyMapping TOGGLE_LABELS = key("toggle_labels", KeyConflictContext.GUI, GLFW.GLFW_KEY_L);
    public static final KeyMapping ZOOM_IN = key("zoom_in", KeyConflictContext.UNIVERSAL, GLFW.GLFW_KEY_EQUAL);
    public static final KeyMapping ZOOM_OUT = key("zoom_out", KeyConflictContext.UNIVERSAL, GLFW.GLFW_KEY_MINUS);
    public static final KeyMapping FOLLOW = key("follow", KeyConflictContext.GUI, GLFW.GLFW_KEY_F);
    public static final KeyMapping NORTH = key("north", KeyConflictContext.GUI, GLFW.GLFW_KEY_UP);
    public static final KeyMapping SOUTH = key("south", KeyConflictContext.GUI, GLFW.GLFW_KEY_DOWN);
    public static final KeyMapping WEST = key("west", KeyConflictContext.GUI, GLFW.GLFW_KEY_LEFT);
    public static final KeyMapping EAST = key("east", KeyConflictContext.GUI, GLFW.GLFW_KEY_RIGHT);

    private static final List<KeyMapping> ALL =
            List.of(OPEN, TOGGLE_MINIMAP, ADD_WAYPOINT, TOGGLE_SIGHTS, TOGGLE_LABELS, ZOOM_IN, ZOOM_OUT, FOLLOW, NORTH, SOUTH, WEST, EAST);

    private MapKeys() {}

    private static KeyMapping key(String name, IKeyConflictContext context, int defaultKey) {
        return new KeyMapping("key.frontier_map." + name, context, InputConstants.Type.KEYSYM, defaultKey, CATEGORY);
    }

    public static void register(RegisterKeyMappingsEvent event) {
        ALL.forEach(event::register);
    }
}
