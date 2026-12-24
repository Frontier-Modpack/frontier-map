package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.label.MapLabel;
import dev.carb.frontiermap.label.MapLabels;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class LabelCues {
    private static final long INK_MILLIS = 1100;
    private static final long NAME_MILLIS = 6000, FADE_MILLIS = 700;
    private static final float INK_SOFT = 3f;
    private static final float PEN_VOLUME = 0.35f;

    private static final Map<ResourceLocation, Long> INK_STARTS = new HashMap<>();
    private static Component announced;
    private static long announcedAt;

    private LabelCues() {}

    public static void learned(List<MapLabel> labels) {
        if (labels.isEmpty() || !FrontierMapApi.enabled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, PEN_VOLUME));
        for (MapLabel label : labels)
            if (label.dimension().equals(mc.level.dimension().location()) && label.shape().reaches(mc.player.getX(), mc.player.getZ())) {
                announced = label.text();
                announcedAt = Util.getMillis();
                return;
            }
    }

    public static Component announcement() {
        if (announced == null) return null;
        if (Util.getMillis() - announcedAt > NAME_MILLIS) announced = null;
        return announced;
    }

    public static float announcementAlpha() {
        long t = Util.getMillis() - announcedAt;
        if (t < FADE_MILLIS) return Math.max(0f, t / (float) FADE_MILLIS);
        if (t > NAME_MILLIS - FADE_MILLIS) return Math.max(0f, (NAME_MILLIS - t) / (float) FADE_MILLIS);
        return 1f;
    }

    static float inkProgress(MapLabel label) {
        ResourceLocation id = label.id();
        if (!MapLabels.fresh(id)) return 1f;
        long now = Util.getMillis();
        long start = INK_STARTS.computeIfAbsent(id, k -> now);
        float p = (now - start) / (float) INK_MILLIS;
        if (p < 1f) return Math.max(0f, p);
        INK_STARTS.remove(id);
        MapLabels.settle(id);
        return 1f;
    }

    static float letterAlpha(float progress, int i, int count) {
        float front = progress * (count + INK_SOFT);
        return Math.max(0f, Math.min(1f, (front - i) / INK_SOFT));
    }

    public static void clear() {
        INK_STARTS.clear();
        announced = null;
    }
}
