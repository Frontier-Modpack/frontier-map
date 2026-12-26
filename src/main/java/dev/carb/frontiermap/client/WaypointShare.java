package dev.carb.frontiermap.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.store.Waypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringUtil;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import org.apache.commons.lang3.StringUtils;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Waypoints passed around as an ordinary chat line, so the server needs nothing. The line reads
 * {@code [Waypoint: name fm1:data]}: the name stays legible for players without the mod, and the data (position, colour
 * index, optional item id) is Base64 so no coordinates show. Clients with the mod swap it for a clickable name at display
 * time only: the signed message is untouched. Everything read from a line is another player's text and is checked here.
 */
public final class WaypointShare {
    private static final String COMMAND = "frontier_map_waypoint";
    private static final String MARK = " fm1:";
    private static final int FIXED_BYTES = 9, MAX_ICON_BYTES = 128, MAX_DEPTH = 16, WORLD_LIMIT = 30_000_000;
    /** At most 232 characters with the longest name and icon, under the chat's 256. */
    private static final Pattern TOKEN = Pattern.compile(
            "\\[Waypoint: ([^\\[\\]]{1," + Waypoint.MAX_NAME + "}) fm1:([A-Za-z0-9_-]{12,183})]");

    public record Shared(String name, int x, int z, int colour, String icon) {}

    private WaypointShare() {}

    static boolean canSend(Minecraft mc) {
        return mc.player != null && MapWaypoints.allowed() && mc.getChatStatus().isChatAllowed(mc.isLocalServer());
    }

    static void send(Minecraft mc, String name, int x, int z, int colour, String icon) {
        if (canSend(mc)) mc.player.connection.sendChat(token(name, x, z, colour, icon));
    }

    /** Chat rules applied first: a character the server refuses would cost the player the connection. */
    static String token(String name, int x, int z, int colour, String icon) {
        String clean = StringUtils.normalizeSpace(StringUtil.filterText(name)).replace('[', '(').replace(']', ')');
        if (clean.length() > Waypoint.MAX_NAME) clean = clean.substring(0, Waypoint.MAX_NAME).strip();
        if (clean.isEmpty()) clean = "?";
        byte[] item = icon == null ? new byte[0] : icon.getBytes(StandardCharsets.UTF_8);
        if (item.length > MAX_ICON_BYTES) item = new byte[0];
        ByteBuffer data = ByteBuffer.allocate(FIXED_BYTES + item.length);
        data.putInt(x).putInt(z).put((byte) paletteIndex(colour)).put(item);
        return "[Waypoint: " + clean + MARK + Base64.getUrlEncoder().withoutPadding().encodeToString(data.array()) + "]";
    }

    private static int paletteIndex(int colour) {
        int best = 0, bestDistance = Integer.MAX_VALUE;       // a colour outside the palette goes as the nearest one
        for (int i = 0; i < MapWaypoints.PALETTE.length; i++) {
            int c = MapWaypoints.PALETTE[i];
            int dr = (c >> 16 & 255) - (colour >> 16 & 255), dg = (c >> 8 & 255) - (colour >> 8 & 255), db = (c & 255) - (colour & 255);
            int distance = dr * dr + dg * dg + db * db;
            if (distance < bestDistance) { bestDistance = distance; best = i; }
        }
        return best;
    }

    /** Null unless every field is valid. A wrong or unknown icon only loses the icon. */
    static Shared parse(String name, String encoded) {
        String clean = name.strip();
        if (clean.isEmpty() || clean.length() > Waypoint.MAX_NAME) return null;
        for (int i = 0; i < clean.length(); i++)
            if (!StringUtil.isAllowedChatCharacter(clean.charAt(i))) return null;
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (bytes.length < FIXED_BYTES || bytes.length > FIXED_BYTES + MAX_ICON_BYTES) return null;
        ByteBuffer data = ByteBuffer.wrap(bytes);
        int x = data.getInt(), z = data.getInt(), index = data.get();
        if (Math.abs((long) x) > WORLD_LIMIT || Math.abs((long) z) > WORLD_LIMIT) return null;
        if (index < 0 || index >= MapWaypoints.PALETTE.length) return null;
        String icon = knownItem(new String(bytes, FIXED_BYTES, bytes.length - FIXED_BYTES, StandardCharsets.UTF_8));
        return new Shared(clean, x, z, MapWaypoints.PALETTE[index], icon);
    }

    private static String knownItem(String id) {
        ResourceLocation key = id.isEmpty() ? null : ResourceLocation.tryParse(id);
        if (key == null || !BuiltInRegistries.ITEM.containsKey(key)) return null;
        return BuiltInRegistries.ITEM.get(key) == Items.AIR ? null : key.toString();
    }

    public static void onChat(ClientChatReceivedEvent event) {
        if (event instanceof ClientChatReceivedEvent.System system && system.isOverlay()) return;
        Component message = event.getMessage();
        if (!message.getString().contains(MARK)) return;
        Component shown = rewrite(message, 0);
        if (shown != message) event.setMessage(shown);
    }

    /** The same component when it holds no valid token, so ordinary lines are never rebuilt. */
    private static Component rewrite(Component node, int depth) {
        if (depth > MAX_DEPTH) return node;
        ComponentContents contents = node.getContents();
        ComponentContents nextContents = contents;
        MutableComponent replaced = null;
        if (contents instanceof PlainTextContents plain) replaced = replaceTokens(plain.text());
        else if (contents instanceof TranslatableContents translated) nextContents = rewriteArgs(translated, depth);

        boolean changed = replaced != null || nextContents != contents;
        List<Component> siblings = new ArrayList<>(node.getSiblings().size());
        for (Component sibling : node.getSiblings()) {
            Component next = rewrite(sibling, depth + 1);
            changed |= next != sibling;
            siblings.add(next);
        }
        if (!changed) return node;
        MutableComponent out = replaced != null ? replaced : MutableComponent.create(nextContents);
        out.setStyle(node.getStyle());
        siblings.forEach(out::append);
        return out;
    }

    private static ComponentContents rewriteArgs(TranslatableContents translated, int depth) {
        Object[] args = translated.getArgs().clone();
        boolean changed = false;
        for (int i = 0; i < args.length; i++) {
            Object next = args[i];
            if (next instanceof Component component) next = rewrite(component, depth + 1);
            else if (next instanceof String text) {
                MutableComponent replaced = replaceTokens(text);
                if (replaced != null) next = replaced;
            }
            changed |= next != args[i];
            args[i] = next;
        }
        return changed ? new TranslatableContents(translated.getKey(), translated.getFallback(), args) : translated;
    }

    /** Null when the text has no valid token; a malformed one stays as plain text. */
    private static MutableComponent replaceTokens(String text) {
        Matcher matcher = TOKEN.matcher(text);
        MutableComponent out = null;
        int from = 0;
        while (matcher.find()) {
            Shared place = parse(matcher.group(1), matcher.group(2));
            if (place == null) continue;
            if (out == null) out = Component.empty();
            if (matcher.start() > from) out.append(Component.literal(text.substring(from, matcher.start())));
            out.append(chip(place, matcher.group()));
            from = matcher.end();
        }
        if (out != null && from < text.length()) out.append(Component.literal(text.substring(from)));
        return out;
    }

    /** With waypoints forbidden the name still reads clean, but does nothing. */
    private static Component chip(Shared place, String token) {
        boolean live = MapWaypoints.allowed();
        return Component.literal("[" + place.name() + "]").withStyle(style -> {
            style = style.withColor(TextColor.fromRgb(place.colour()));
            if (!live) return style;
            return style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/" + COMMAND + " " + token))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            FrontierMapApi.text("screen.frontier_map.waypoint.share_hint")));
        });
    }

    /** Client-side only: NeoForge runs it from the chat click and nothing reaches the server. */
    public static void registerCommand(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(COMMAND)
                .then(Commands.argument("token", StringArgumentType.greedyString()).executes(context -> {
                    open(StringArgumentType.getString(context, "token"));
                    return 1;
                })));
    }

    /** The command can be typed by hand, so the token is checked again. */
    private static void open(String token) {
        Matcher matcher = TOKEN.matcher(token);
        if (!matcher.matches() || !MapWaypoints.allowed()) return;
        Shared place = parse(matcher.group(1), matcher.group(2));
        if (place == null) return;
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> {             // after the chat screen has finished handling the click
            if (!MapWaypoints.allowed()) return;
            Waypoint existing = MapWaypoints.at(place.x(), place.z());
            if (existing != null) mc.setScreen(WaypointScreen.edit(null, existing));
            else if (MapWaypoints.canAdd()) mc.setScreen(WaypointScreen.shared(place));
            else mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.8f));
        });
    }
}
