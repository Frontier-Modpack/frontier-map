package dev.carb.frontiermap.store;

import com.mojang.logging.LogUtils;
import dev.carb.frontiermap.terrain.ChunkColumns;
import dev.carb.frontiermap.terrain.TerrainShade;
import dev.carb.frontiermap.tile.MapTile;
import dev.carb.frontiermap.tile.TileCodec;
import dev.carb.frontiermap.tile.TileKey;
import org.slf4j.Logger;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The survey of one player in one world. All tile work happens on one background thread: at most {@link #MAX_TILES} tiles
 * stay in memory (about 4 MB), the others wait on disk; changed tiles are saved every half minute and on leaving.
 */
public final class MapStore implements AutoCloseable {
    public static final int MAX_TILES = 16;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long SAVE_SECONDS = 30;

    /** The tiles surveyed so far, in tile coordinates (inclusive). */
    public record Bounds(int minX, int minZ, int maxX, int maxZ) {
        Bounds with(int x, int z) {
            return new Bounds(Math.min(minX, x), Math.min(minZ, z), Math.max(maxX, x), Math.max(maxZ, z));
        }
    }

    private final Path folder;
    private final ScheduledExecutorService worker;
    private final Queue<TileEvent> events = new ConcurrentLinkedQueue<>();
    private final Map<Long, MapTile> tiles = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, MapTile> eldest) {
            if (size() <= MAX_TILES)
                return false;
            save(eldest.getKey(), eldest.getValue());
            return true;
        }
    };
    private volatile Bounds bounds;
    private volatile boolean listening;

    /** A surveyed chunk waiting to go to the server: position as {@code ChunkPos#toLong} and its 256 colours. */
    public record Upload(long chunk, byte[] pixels) {}

    /** Chunks waiting for the server, at most this many (16 MB); the rest is found again at the next login. */
    public static final int MAX_UPLOADS = 65_536;
    private final Queue<Upload> uploads = new ConcurrentLinkedQueue<>();
    private final AtomicInteger uploadCount = new AtomicInteger();
    /** Map thread only: set once the server keeps a copy of this map. */
    private boolean uploading;

    public MapStore(Path folder) {
        this.folder = folder;
        this.worker = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "Frontier Map");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        worker.execute(this::readBounds);
        worker.scheduleWithFixedDelay(this::saveAll, SAVE_SECONDS, SAVE_SECONDS, TimeUnit.SECONDS);
    }

    public Bounds bounds() {
        return bounds;
    }

    public Queue<TileEvent> events() {
        return events;
    }

    /** While the large map is open, changed chunks are reported to the render thread. */
    public void listen(boolean on) {
        listening = on;
        if (!on)
            events.clear();
    }

    public void accept(ChunkColumns chunk) {
        run(() -> apply(chunk));
    }

    public void request(long key, boolean detail) {
        run(() -> {
            MapTile tile = tile(key, false);
            byte[] pixels = tile == null ? null : detail ? tile.copyPixels() : tile.overview();
            if (listening)
                events.add(new TileEvent.Image(key, detail, pixels));
        });
    }

    private void run(Runnable task) {
        try {
            worker.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    LOGGER.error("Frontier Map: tile work failed", e);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // The player has just left the world.
        }
    }

    private void apply(ChunkColumns chunk) {
        int tileX = chunk.chunkX() >> TileKey.CHUNK_SHIFT;
        int tileZ = chunk.chunkZ() >> TileKey.CHUNK_SHIFT;
        int localX = chunk.chunkX() & MapTile.CHUNKS - 1;
        int localZ = chunk.chunkZ() & MapTile.CHUNKS - 1;
        long key = TileKey.of(tileX, tileZ);
        byte[] shaded = TerrainShade.shade(chunk);
        if (tile(key, true).writeChunk(localX, localZ, shaded)) {
            if (listening) events.add(new TileEvent.Patch(key, localX, localZ, shaded));
            if (uploading) upload(chunk.chunkX(), chunk.chunkZ(), shaded);
        }
        grow(tileX, tileZ);
    }

    private void grow(int tileX, int tileZ) {
        bounds = bounds == null ? new Bounds(tileX, tileZ, tileX, tileZ) : bounds.with(tileX, tileZ);
    }

    private void upload(int chunkX, int chunkZ, byte[] pixels) {
        if (uploadCount.get() >= MAX_UPLOADS) return;
        uploadCount.incrementAndGet();
        uploads.add(new Upload((long) chunkX & 0xFFFFFFFFL | ((long) chunkZ & 0xFFFFFFFFL) << 32, pixels));
    }

    /** The next chunk for the server, or null. Any thread. */
    public Upload pollUpload() {
        Upload next = uploads.poll();
        if (next != null) uploadCount.decrementAndGet();
        return next;
    }

    /**
     * The server sent the index of its copy: from now on every changed chunk goes to it too; the chunks it lacks are queued
     * for upload, and {@code wanted} receives (on the map thread) the tiles where it has chunks this computer lacks.
     */
    public void reconcile(Map<Long, long[]> server, Consumer<List<Long>> wanted) {
        run(() -> {
            uploading = true;
            Map<Long, long[]> local = localMasks();
            for (Map.Entry<Long, long[]> entry : local.entrySet()) {
                long[] theirs = server.get(entry.getKey());
                long[] ours = entry.getValue();
                MapTile tile = null;
                for (int word = 0; word < ours.length; word++) {
                    long extra = ours[word] & ~(theirs == null ? 0 : theirs[word]);
                    while (extra != 0) {
                        if (tile == null && (tile = tile(entry.getKey(), false)) == null) break;
                        int bit = word * Long.SIZE + Long.numberOfTrailingZeros(extra);
                        extra &= extra - 1;
                        int chunkX = TileKey.x(entry.getKey()) * MapTile.CHUNKS + bit % MapTile.CHUNKS;
                        int chunkZ = TileKey.z(entry.getKey()) * MapTile.CHUNKS + bit / MapTile.CHUNKS;
                        upload(chunkX, chunkZ, tile.readChunk(bit % MapTile.CHUNKS, bit / MapTile.CHUNKS));
                    }
                }
            }
            List<Long> want = new ArrayList<>();
            server.forEach((key, theirs) -> {
                long[] ours = local.get(key);
                for (int word = 0; word < theirs.length; word++)
                    if ((theirs[word] & ~(ours == null ? 0 : ours[word])) != 0) {
                        want.add(key);
                        break;
                    }
            });
            wanted.accept(want);
        });
    }

    /** The chunks seen of every tile on disk or in memory; only the heads of the files are read. */
    private Map<Long, long[]> localMasks() {
        Map<Long, long[]> out = new HashMap<>();
        tiles.forEach((key, tile) -> out.put(key, tile.seenMask()));
        if (!Files.isDirectory(folder)) return out;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "t.*.fmt")) {
            for (Path file : files) {
                String[] parts = file.getFileName().toString().split("\\.");
                if (parts.length != 4) continue;
                long key;
                try {
                    key = TileKey.of(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                } catch (NumberFormatException e) {
                    continue;
                }
                if (out.containsKey(key)) continue;
                try (InputStream in = new BufferedInputStream(Files.newInputStream(file), 256)) {
                    out.put(key, TileCodec.readSeen(in));
                } catch (IOException e) {
                    LOGGER.warn("Frontier Map: unreadable tile {}: {}", file.getFileName(), e.getMessage());
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Frontier Map: could not list tiles: {}", e.getMessage());
        }
        return out;
    }

    /** A tile from the server: the chunks this computer has never seen are taken from it, the others stay. */
    public void merge(long key, byte[] data) {
        run(() -> {
            MapTile theirs;
            try (InputStream in = new java.io.ByteArrayInputStream(data)) {
                theirs = TileCodec.read(in);
            } catch (IOException e) {
                LOGGER.warn("Frontier Map: refused a tile from the server: {}", e.getMessage());
                return;
            }
            MapTile tile = tile(key, true);
            if (!tile.mergeFrom(theirs)) return;
            grow(TileKey.x(key), TileKey.z(key));
            if (listening) {
                events.add(new TileEvent.Image(key, true, tile.copyPixels()));
                events.add(new TileEvent.Image(key, false, tile.overview()));
            }
        });
    }

    private MapTile tile(long key, boolean create) {
        MapTile tile = tiles.get(key);
        if (tile != null)
            return tile;
        tile = load(path(key));
        if (tile == null) {
            if (!create)
                return null;
            tile = new MapTile();
        }
        tiles.put(key, tile);
        return tile;
    }

    private MapTile load(Path file) {
        if (!Files.isRegularFile(file))
            return null;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            return TileCodec.read(in);
        } catch (IOException e) {
            LOGGER.warn("Frontier Map: unreadable tile {}, starting it again: {}", file.getFileName(), e.getMessage());
            return null;
        }
    }

    private void saveAll() {
        tiles.forEach(this::save);
    }

    private void save(long key, MapTile tile) {
        if (!tile.dirty())
            return;
        Path file = path(key);
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(folder);
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp))) {
                TileCodec.write(tile, out);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            tile.markSaved();
        } catch (IOException e) {
            LOGGER.error("Frontier Map: could not save tile {}", file.getFileName(), e);
        }
    }

    private void readBounds() {
        if (!Files.isDirectory(folder))
            return;
        Bounds found = null;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "t.*.fmt")) {
            for (Path file : files) {
                String[] parts = file.getFileName().toString().split("\\.");
                if (parts.length != 4)
                    continue;
                int x = Integer.parseInt(parts[1]);
                int z = Integer.parseInt(parts[2]);
                found = found == null ? new Bounds(x, z, x, z) : found.with(x, z);
            }
        } catch (IOException | NumberFormatException e) {
            LOGGER.warn("Frontier Map: could not list tiles: {}", e.getMessage());
        }
        Bounds current = bounds;
        if (found != null)
            bounds = current == null ? found : found.with(current.minX(), current.minZ()).with(current.maxX(), current.maxZ());
    }

    private Path path(long key) {
        return folder.resolve(TileKey.fileName(TileKey.x(key), TileKey.z(key)));
    }

    /** Saves everything and stops the thread; waits a few seconds at most. */
    @Override
    public void close() {
        listening = false;
        worker.execute(this::saveAll);
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS))
                LOGGER.warn("Frontier Map: still saving when leaving the world");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
