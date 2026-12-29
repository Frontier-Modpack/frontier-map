package dev.carb.frontiermap.gametest;

import dev.carb.frontiermap.FrontierMap;
import dev.carb.frontiermap.net.MapPings;
import dev.carb.frontiermap.net.PinBoard;
import dev.carb.frontiermap.net.PlacePins;
import net.minecraft.Util;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Pinned places, on the server's side. Every test has its own player and moves its own clock. */
@GameTestHolder(FrontierMap.MODID)
@PrefixGameTestTemplate(false)
public final class PlacePinsGameTests {
    private static final int MINUTES = 10;
    private static final long MINUTE = 60_000, NEXT = MapPings.COOLDOWN_MS;

    private PlacePinsGameTests() {}

    @SuppressWarnings("removal")
    private static void withPlayer(GameTestHelper helper, Consumer<ServerPlayer> test) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        try {
            test.accept(player);
        } finally {
            PlacePins.unpin(player.server, player.getUUID());
            player.server.getPlayerList().remove(player);
        }
        helper.succeed();
    }

    private static void pin(ServerPlayer player, String place, int x, int z, long now) {
        PlacePins.pin(player, new PlacePins.PinPlace(place, x, z), now, MINUTES);
    }

    private static List<PlacePins.Pinned> pinsOf(ServerPlayer player, long now) {
        return PlacePins.standing(now).stream().filter(pin -> pin.from().equals(player.getUUID())).toList();
    }

    @GameTest(template = "empty")
    public static void aNewPinTakesThePlaceOfTheLast(GameTestHelper helper) {
        withPlayer(helper, player -> {
            long now = Util.getMillis();
            pin(player, "mark:a", 5000, 5000, now);
            pin(player, "mark:b", 6000, 6000, now + NEXT);
            var pins = pinsOf(player, now + NEXT);
            helper.assertTrue(pins.size() == 1, "one pin per player, found " + pins.size());
            helper.assertTrue(pins.get(0).place().equals("mark:b") && pins.get(0).x() == 6000, "the last one stays");
            helper.assertTrue(pins.get(0).name().equals(player.getGameProfile().getName()), "the server gives the player's name");
        });
    }

    @GameTest(template = "empty")
    public static void aPinIsTakenDownByItsPlayer(GameTestHelper helper) {
        withPlayer(helper, player -> {
            long now = Util.getMillis();
            pin(player, "mark:a", 5000, 5000, now);
            PlacePins.unpin(player.server, UUID.randomUUID());
            helper.assertTrue(pinsOf(player, now).size() == 1, "another player's request leaves it");
            PlacePins.unpin(player.server, player.getUUID());
            helper.assertTrue(pinsOf(player, now).isEmpty(), "the second double click takes it down, whatever the pace");
        });
    }

    @GameTest(template = "empty")
    public static void newcomersGetTheTimeLeft(GameTestHelper helper) {
        withPlayer(helper, player -> {
            long now = Util.getMillis();
            pin(player, "mark:a", 5000, 5000, now);
            var pins = pinsOf(player, now + 4 * MINUTE);
            helper.assertTrue(pins.size() == 1 && pins.get(0).leftMs() == 6 * MINUTE, "six minutes of ten are left");
            helper.assertTrue(pinsOf(player, now + MINUTES * MINUTE).isEmpty(), "nothing is told of a pin whose time is over");
        });
    }

    @GameTest(template = "empty")
    public static void spotsOffTheWorldAndHurriedPinsAreRefused(GameTestHelper helper) {
        withPlayer(helper, player -> {
            long now = Util.getMillis();
            pin(player, "mark:far", 40_000_000, 0, now);
            helper.assertTrue(pinsOf(player, now).isEmpty(), "a spot past the border is refused");
            pin(player, "mark:a", 5000, 5000, now);
            pin(player, "mark:b", 6000, 6000, now + NEXT - 1);
            helper.assertTrue(pinsOf(player, now).get(0).place().equals("mark:a"), "too soon after the last one");
        });
    }

    @GameTest(template = "empty")
    public static void noMinutesMeansNoPins(GameTestHelper helper) {
        withPlayer(helper, player -> {
            long now = Util.getMillis();
            PlacePins.pin(player, new PlacePins.PinPlace("mark:a", 5000, 5000), now, 0);
            helper.assertTrue(pinsOf(player, now).isEmpty(), "with a duration of 0 nothing is pinned");
        });
    }

    @GameTest(template = "empty")
    public static void aPinGoesWhenItsPlayerArrives(GameTestHelper helper) {
        withPlayer(helper, player -> {
            long now = Util.getMillis();
            pin(player, "mark:a", player.getBlockX() + 500, player.getBlockZ(), now);
            PlacePins.check(player.server, now);
            helper.assertTrue(pinsOf(player, now).size() == 1, "far from the place it stays");
            player.setPos(player.getX() + 495, player.getY(), player.getZ());
            PlacePins.check(player.server, now);
            helper.assertTrue(pinsOf(player, now).isEmpty(), "it goes on arrival");
        });
    }

    /** The board on its own: its time, and a place pinned by who is already there. */
    @GameTest(template = "empty")
    public static void theBoardForgetsInTime(GameTestHelper helper) {
        PinBoard board = new PinBoard();
        UUID here = UUID.randomUUID(), far = UUID.randomUUID();
        board.put(new PinBoard.Pin(here, "A", "mark:a", 0, 0, 1000));
        board.put(new PinBoard.Pin(far, "B", "mark:b", 0, 0, 2000));
        helper.assertFalse(board.arrive(here, 3, 3), "pinned while standing there: it stays for the others");
        helper.assertFalse(board.arrive(here, 100, 0), "leaving does not take it down");
        helper.assertTrue(board.arrive(here, 3, 3), "coming back does");
        helper.assertTrue(board.expire(1999).isEmpty() && board.of(far) != null, "still in time");
        helper.assertTrue(board.expire(2000).equals(List.of(far)) && board.isEmpty(), "over, and whose it was");
        helper.succeed();
    }
}
