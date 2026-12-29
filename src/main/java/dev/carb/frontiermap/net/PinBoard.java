package dev.carb.frontiermap.net;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The places pinned now, one per player, each until its own moment. Plain memory with no clock of its own: the server keeps
 * one for everybody and each client keeps a copy, both on their own time ({@link PlacePins}).
 */
public final class PinBoard {
    /** Blocks from the place, on the flat, at which the player who pinned it has arrived. */
    public static final double ARRIVED = 24;

    /** {@code place} is the id the map gives it, {@code name} the player's; {@code until} is on the clock of whoever keeps the board. */
    public record Pin(UUID from, String name, String place, int x, int z, long until) {}

    private final Map<UUID, Pin> pins = new LinkedHashMap<>();
    /** Who has been away from the place since pinning it: a place pinned while standing there is not reached at once. */
    private final Set<UUID> away = new HashSet<>();

    /** Puts up a pin in place of the player's last one. */
    public void put(Pin pin) {
        pins.put(pin.from(), pin);
        away.remove(pin.from());
    }

    public boolean remove(UUID from) {
        away.remove(from);
        return pins.remove(from) != null;
    }

    public Pin of(UUID from) { return pins.get(from); }

    public Collection<Pin> all() { return Collections.unmodifiableCollection(pins.values()); }

    public boolean isEmpty() { return pins.isEmpty(); }

    public void clear() {
        pins.clear();
        away.clear();
    }

    /** Takes down the pins whose time is over, and says whose they were. */
    public List<UUID> expire(long now) {
        List<UUID> over = new ArrayList<>();
        for (Pin pin : pins.values())
            if (now >= pin.until()) over.add(pin.from());
        over.forEach(this::remove);
        return over;
    }

    /** Told where a player is: takes their pin down, and says so, once they have come to its place from elsewhere. */
    public boolean arrive(UUID from, double x, double z) {
        Pin pin = pins.get(from);
        if (pin == null) return false;
        if (Math.hypot(pin.x() + 0.5 - x, pin.z() + 0.5 - z) > ARRIVED) {
            away.add(from);
            return false;
        }
        return away.contains(from) && remove(from);
    }
}
