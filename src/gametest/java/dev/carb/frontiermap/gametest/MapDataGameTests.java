package dev.carb.frontiermap.gametest;

import dev.carb.frontiermap.FrontierMap;
import dev.carb.frontiermap.api.MapPolyline;
import dev.carb.frontiermap.store.MapFolders;
import dev.carb.frontiermap.store.MapStore;
import dev.carb.frontiermap.terrain.ChunkColumns;
import dev.carb.frontiermap.terrain.ChunkScanner;
import dev.carb.frontiermap.terrain.PaperPalette;
import dev.carb.frontiermap.terrain.TerrainShade;
import dev.carb.frontiermap.tile.MapTile;
import dev.carb.frontiermap.tile.TileCodec;
import dev.carb.frontiermap.tile.TileKey;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The tile file, the shading and the palette, plus one real chunk read by the scanner. */
@GameTestHolder(FrontierMap.MODID)
@PrefixGameTestTemplate(false)
public final class MapDataGameTests {
    private MapDataGameTests() {}

    @GameTest(template = "empty")
    public static void routeSnapshotRejectsInvalidGeometry(GameTestHelper helper) {
        var points = new ArrayList<>(List.of(new MapPolyline.Point(-1, 2), new MapPolyline.Point(3, 4)));
        var path = new MapPolyline(points, 0xFFFFFFFF, 1, null);
        points.clear();
        helper.assertTrue(path.points().size() == 2, "a route owns a stable snapshot of its points");
        for (float width : new float[] {0, -1, Float.NaN, Float.POSITIVE_INFINITY}) {
            boolean rejected = false;
            try { new MapPolyline(path.points(), 0, width, null); }
            catch (IllegalArgumentException expected) { rejected = true; }
            helper.assertTrue(rejected, "invalid route width must be refused: " + width);
        }
        boolean rejected = false;
        try { new MapPolyline(List.of(new MapPolyline.Point(Double.NaN, 0)), 0, 1, null); }
        catch (IllegalArgumentException expected) { rejected = true; }
        helper.assertTrue(rejected, "invalid route coordinates must be refused before rendering");
        helper.succeed();
    }

    /** A building icon shows only while every flag it requires is set; "always" or no requirement always shows. */
    @GameTest(template = "empty")
    public static void buildingIconsFollowWhatStands(GameTestHelper helper) {
        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("frontier", "butcher");
        var shop = dev.carb.frontiermap.building.BuildingLoader.parse(id, com.google.gson.JsonParser.parseString(
                "{\"icon\": \"ham\", \"translate\": \"k\", \"at\": [-34, -5], \"requires\": \"mypack:site/butcher_shop\"}")
                .getAsJsonObject());
        var bank = dev.carb.frontiermap.building.BuildingLoader.parse(id, com.google.gson.JsonParser.parseString(
                "{\"icon\": \"frontier_map:coin\", \"name\": \"Bank\", \"at\": [0, 0], \"requires\": \"always\"}")
                .getAsJsonObject());
        var both = dev.carb.frontiermap.building.BuildingLoader.parse(id, com.google.gson.JsonParser.parseString(
                "{\"icon\": \"house\", \"name\": \"H\", \"at\": [0, 0], \"requires\": [\"a:site/x\", \"a:arrival/y\"]}")
                .getAsJsonObject());
        helper.assertTrue(shop.icon().getPath().equals("textures/gui/building/ham.png"), "the icon is a building texture");
        helper.assertTrue(bank.requires().isEmpty(), "\"always\" is no condition");
        try {
            dev.carb.frontiermap.building.MapBuildings.clearFlags();
            helper.assertTrue(dev.carb.frontiermap.building.MapBuildings.shown(bank), "a standing building always shows");
            helper.assertFalse(dev.carb.frontiermap.building.MapBuildings.shown(shop), "a site not finished has no icon");
            dev.carb.frontiermap.building.MapBuildings.setFlags(List.of("mypack:site/butcher_shop", "a:site/x"));
            helper.assertTrue(dev.carb.frontiermap.building.MapBuildings.shown(shop), "the finished site has its icon");
            helper.assertFalse(dev.carb.frontiermap.building.MapBuildings.shown(both), "every flag must hold");
            dev.carb.frontiermap.building.MapBuildings.setFlags(List.of());
            helper.assertFalse(dev.carb.frontiermap.building.MapBuildings.shown(shop), "a site reset loses its icon");
        } finally {
            dev.carb.frontiermap.building.MapBuildings.clearFlags();
        }
        boolean refused = false;
        try { dev.carb.frontiermap.building.BuildingLoader.parse(id, com.google.gson.JsonParser.parseString(
                "{\"icon\": \"ham\", \"name\": \"X\"}").getAsJsonObject()); }
        catch (IllegalArgumentException expected) { refused = true; }
        helper.assertTrue(refused, "a building without its place is refused");
        helper.succeed();
    }

    private static byte[] chunkOf(int value) {
        byte[] column = new byte[ChunkColumns.COLUMNS];
        Arrays.fill(column, (byte) value);
        return column;
    }

    @GameTest(template = "empty")
    public static void tileSurvivesTheFile(GameTestHelper helper) throws IOException {
        MapTile tile = new MapTile();
        helper.assertTrue(tile.writeChunk(3, 31, chunkOf(MapColor.GRASS.id << 2 | 1)), "a new chunk is a change");
        helper.assertFalse(tile.writeChunk(3, 31, chunkOf(MapColor.GRASS.id << 2 | 1)), "the same chunk is no change");
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        TileCodec.write(tile, file);
        helper.assertTrue(file.size() < 4096, "a mostly blank tile should be tiny, was " + file.size());
        MapTile read = TileCodec.read(new ByteArrayInputStream(file.toByteArray()));
        helper.assertTrue(Arrays.equals(tile.copyPixels(), read.copyPixels()), "pixels differ after reading");
        helper.assertTrue(read.hasSeen(3, 31) && !read.hasSeen(4, 31), "seen chunks differ after reading");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void damagedTileIsRefused(GameTestHelper helper) throws IOException {
        MapTile tile = new MapTile();
        tile.writeChunk(0, 0, chunkOf(9));
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        TileCodec.write(tile, file);
        byte[] damaged = file.toByteArray();
        damaged[damaged.length - 3] ^= 0x55;
        boolean refused = false;
        try {
            TileCodec.read(new ByteArrayInputStream(damaged));
        } catch (IOException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "a damaged tile must not be read");
        boolean cut = false;
        try {
            TileCodec.read(new ByteArrayInputStream(Arrays.copyOf(file.toByteArray(), 40)));
        } catch (IOException expected) {
            cut = true;
        }
        helper.assertTrue(cut, "a cut tile must not be read");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void overviewKeepsThinEdges(GameTestHelper helper) {
        byte[] square = new byte[16];
        square[5] = 42;
        helper.assertTrue(MapTile.commonest(square, 4, 0, 0) == 42, "one explored pixel beats blank paper");
        helper.assertTrue(MapTile.commonest(new byte[16], 4, 0, 0) == 0, "an all-blank square stays blank");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void slopesAndWaterAreShaded(GameTestHelper helper) {
        byte[] colors = new byte[ChunkColumns.COLUMNS];
        Arrays.fill(colors, (byte) MapColor.GRASS.id);
        short[] heights = new short[ChunkColumns.COLUMNS];
        Arrays.fill(heights, 0, 16, (short) 70);
        Arrays.fill(heights, 16, 32, (short) 75);
        Arrays.fill(heights, 32, ChunkColumns.COLUMNS, (short) 60);
        byte[] depths = new byte[ChunkColumns.COLUMNS];
        depths[255] = 1;
        byte[] shaded = TerrainShade.shade(new ChunkColumns(0, 0, colors, heights, depths, null));
        helper.assertTrue((shaded[16] & 3) == 2, "climbing north to south is lit");
        helper.assertTrue((shaded[32] & 3) == 0, "dropping is in shade");
        helper.assertTrue((shaded[255] & 3) == 2, "shallow water is bright");
        helper.assertTrue((shaded[16] & 0xFF) >> 2 == MapColor.GRASS.id, "the colour id is kept");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void paletteKeepsPaperAndInk(GameTestHelper helper) {
        int paper = PaperPalette.abgr((byte) 0);
        helper.assertTrue((paper & 0xFF) == (PaperPalette.PAPER_RGB >> 16 & 0xFF), "packed 0 is the blank sheet");
        for (int packed = 4; packed < 62 * 4; packed++)
            helper.assertTrue(PaperPalette.abgr((byte) packed) >>> 24 == 0xFF, "colour " + packed + " must be opaque");
        helper.assertFalse(PaperPalette.abgr((byte) (MapColor.WATER.id << 2 | 1)) == PaperPalette.abgr((byte) (MapColor.GRASS.id << 2 | 1)),
                "water and grass must differ on paper");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void scannerReadsRealBlocks(GameTestHelper helper) {
        BlockPos stone = helper.absolutePos(new BlockPos(1, 2, 1));
        helper.getLevel().setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(stone.above(), Blocks.GLASS.defaultBlockState());
        LevelChunk chunk = helper.getLevel().getChunkAt(stone);
        ChunkColumns columns = ChunkScanner.scan(helper.getLevel(), chunk, null);
        int i = (stone.getZ() & 15) * 16 + (stone.getX() & 15);
        helper.assertTrue((columns.colorIds()[i] & 0xFF) == MapColor.STONE.id, "glass has no map colour, the stone below shows");
        helper.assertTrue(columns.heights()[i] == stone.getY(), "height is the block that gave the colour");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void storeSavesAndReloads(GameTestHelper helper) throws IOException {
        Path folder = Files.createTempDirectory("frontier_map_test");
        byte[] colors = new byte[ChunkColumns.COLUMNS];
        Arrays.fill(colors, (byte) MapColor.SAND.id);
        MapStore store = new MapStore(folder);
        store.accept(new ChunkColumns(-1, 33, colors, new short[ChunkColumns.COLUMNS], new byte[ChunkColumns.COLUMNS], null));
        store.close();
        Path file = folder.resolve(TileKey.fileName(-1, 1));
        helper.assertTrue(Files.isRegularFile(file), "the tile is saved on close, with negative positions too");
        try (var in = Files.newInputStream(file)) {
            MapTile read = TileCodec.read(in);
            helper.assertTrue((read.pixel(31 * 16, 16) & 0xFF) >> 2 == MapColor.SAND.id, "chunk -1,33 is at the end of its row");
        }
        helper.assertTrue(MapFolders.of(Path.of("g"), "../a b:c", UUID.nameUUIDFromBytes(new byte[1])).startsWith(Path.of("g", "frontier_map")),
                "a world name cannot leave the map folder");
        helper.succeed();
    }

    /** The server's copy of a map: merging takes only the chunks never seen here, the head is read alone, uploads are exact. */
    @GameTest(template = "empty")
    public static void serverCopyMergesAsUnion(GameTestHelper helper) throws IOException {
        byte[] sand = new byte[256], stone = new byte[256];
        Arrays.fill(sand, (byte) (MapColor.SAND.id << 2 | 1));
        Arrays.fill(stone, (byte) (MapColor.STONE.id << 2 | 1));
        MapTile here = new MapTile(), server = new MapTile();
        here.writeChunk(0, 0, sand);
        server.writeChunk(0, 0, stone);
        server.writeChunk(5, 7, stone);
        helper.assertTrue(here.mergeFrom(server), "a chunk only the server has is taken");
        helper.assertTrue((here.pixel(0, 0) & 0xFF) >> 2 == MapColor.SAND.id, "a chunk seen here stays as it is");
        helper.assertTrue(here.hasSeen(5, 7) && (here.pixel(5 * 16 + 3, 7 * 16 + 3) & 0xFF) >> 2 == MapColor.STONE.id,
                "the server's chunk lands in its place");
        helper.assertFalse(here.mergeFrom(server), "merging again changes nothing");
        helper.assertTrue(Arrays.equals(server.readChunk(5, 7), stone), "a chunk reads back as it was written");

        byte[] file = TileCodec.toBytes(here);
        long[] head = TileCodec.readSeen(new ByteArrayInputStream(file));
        helper.assertTrue(Arrays.equals(head, here.seenMask()), "the head of the file gives the chunks seen");

        byte[] packed = TileCodec.deflateBytes(Arrays.copyOf(stone, 512));
        helper.assertTrue(TileCodec.inflateExactly(packed, 512).length == 512, "an upload inflates to its chunks");
        for (int size : new int[] {256, 768}) {
            boolean refused = false;
            try { TileCodec.inflateExactly(packed, size); } catch (IOException expected) { refused = true; }
            helper.assertTrue(refused, "an upload that does not match its chunks is refused: " + size);
        }
        helper.succeed();
    }
}
