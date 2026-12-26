package dev.carb.frontiermap.api;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.annotation.Nullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;

/**
 * Optional server-side hook: animals that have an owner without being vanilla {@link OwnableEntity}s (a mod's herd
 * animals). Kept apart from {@link FrontierMapApi} so a dedicated server never loads client classes through it.
 */
public final class CreatureOwners {
    /** {@code candidate} runs once when an entity joins the Overworld; {@code ownerOf} once a second, only on candidates. */
    public interface Source {
        boolean candidate(Entity entity);

        @Nullable UUID ownerOf(Entity entity);
    }

    private static final List<Source> SOURCES = new CopyOnWriteArrayList<>();

    private CreatureOwners() {}

    public static void add(Source source) { SOURCES.add(source); }

    /** True for a vanilla ownable entity or one a source claims; the owner may still be null (not tamed yet). */
    public static boolean candidate(Entity entity) {
        if (entity instanceof OwnableEntity) return true;
        for (Source source : SOURCES) if (source.candidate(entity)) return true;
        return false;
    }

    public static @Nullable UUID ownerOf(Entity entity) {
        if (entity instanceof OwnableEntity ownable) return ownable.getOwnerUUID();
        for (Source source : SOURCES) {
            UUID owner = source.candidate(entity) ? source.ownerOf(entity) : null;
            if (owner != null) return owner;
        }
        return null;
    }
}
