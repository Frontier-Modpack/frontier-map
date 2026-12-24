package dev.carb.frontiermap.api;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.annotation.Nullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;

public final class CreatureOwners {
    public interface Source {
        boolean candidate(Entity entity);

        @Nullable UUID ownerOf(Entity entity);
    }

    private static final List<Source> SOURCES = new CopyOnWriteArrayList<>();

    private CreatureOwners() {}

    public static void add(Source source) { SOURCES.add(source); }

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
