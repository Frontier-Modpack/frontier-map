package dev.carb.frontiermap.net;

import dev.carb.frontiermap.FrontierMap;
import dev.carb.frontiermap.store.Waypoint;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * The packets that keep a player's map on the server. Every limit on what a client sends is checked
 * while decoding, so a packet over a limit never reaches a handler: the connection drops it as malformed.
 */
public final class MapSyncPayloads {
    /** Ids in one label packet, and of each list in the hello. */
    public static final int MAX_LABELS = 4096;
    public static final int MAX_ID = 256;
    public static final int MAX_WAYPOINT_ID = 64;
    /** Tombstones of removed waypoints kept by the server. */
    public static final int MAX_REMOVED = 1024;
    /** Tiles in one index packet or one request. */
    public static final int MAX_TILES_PER_PACKET = 256;
    /** Chunks in one upload, and the deflated size of their pixels (worst case a little over 64 x 256). */
    public static final int MAX_CHUNKS_PER_PACKET = 64;
    public static final int MAX_CHUNK_BYTES = 20_000;
    /** A tile file (TileCodec): its pixels deflated, never more than twice the raw size by its own check. */
    public static final int MAX_TILE_BYTES = 600_000;
    public static final int MASK_WORDS = 16;

    private MapSyncPayloads() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> typeOf(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, path));
    }

    /** One tile's surveyed chunks, a bit each (the layout of {@code MapTile}). */
    public record TileMask(long key, long[] bits) {
        public TileMask {
            if (bits.length != MASK_WORDS) throw new IllegalArgumentException("a tile mask has 16 words");
        }
    }

    // ---- server to client ----

    /**
     * The player's map as the server keeps it. {@code firstSync} when the server has never had this player's map: the
     * client then also merges its own ink marks. {@code tiles} is how many tiles the index packets that follow will list.
     */
    public record Hello(boolean firstSync, List<String> seen, List<String> known, List<String> fresh,
                        List<Waypoint> waypoints, List<String> removed, int tiles) implements CustomPacketPayload {
        public static final Type<Hello> TYPE = typeOf("map_hello");
        static final StreamCodec<FriendlyByteBuf, Hello> CODEC = StreamCodec.of((buf, h) -> {
            buf.writeBoolean(h.firstSync);
            writeStrings(buf, h.seen);
            writeStrings(buf, h.known);
            writeStrings(buf, h.fresh);
            writeList(buf, h.waypoints, MapSyncPayloads::writeWaypoint);
            writeStrings(buf, h.removed);
            buf.writeVarInt(h.tiles);
        }, buf -> new Hello(buf.readBoolean(), readStrings(buf, MAX_LABELS, MAX_ID), readStrings(buf, MAX_LABELS, MAX_ID),
                readStrings(buf, MAX_LABELS, MAX_ID), readList(buf, 256, MapSyncPayloads::readWaypoint),
                readStrings(buf, MAX_REMOVED, MAX_WAYPOINT_ID), buf.readVarInt()));

        @Override
        public Type<Hello> type() { return TYPE; }
    }

    /** Part of the survey index; {@code last} on the final part (also when there are no tiles at all). */
    public record Index(List<TileMask> tiles, boolean last) implements CustomPacketPayload {
        public static final Type<Index> TYPE = typeOf("map_index");
        static final StreamCodec<FriendlyByteBuf, Index> CODEC = StreamCodec.of((buf, i) -> {
            writeList(buf, i.tiles, MapSyncPayloads::writeMask);
            buf.writeBoolean(i.last);
        }, buf -> new Index(readList(buf, MAX_TILES_PER_PACKET, MapSyncPayloads::readMask), buf.readBoolean()));

        @Override
        public Type<Index> type() { return TYPE; }
    }

    /** One whole tile as the server keeps it, in the tile file format. */
    public record Tile(long key, byte[] data) implements CustomPacketPayload {
        public static final Type<Tile> TYPE = typeOf("map_tile");
        static final StreamCodec<FriendlyByteBuf, Tile> CODEC = StreamCodec.of((buf, t) -> {
            buf.writeLong(t.key);
            buf.writeByteArray(t.data);
        }, buf -> new Tile(buf.readLong(), buf.readByteArray(MAX_TILE_BYTES)));

        @Override
        public Type<Tile> type() { return TYPE; }
    }

    // ---- client to server ----

    /** The tiles the client lacks chunks of. */
    public record Want(List<Long> keys) implements CustomPacketPayload {
        public static final Type<Want> TYPE = typeOf("map_want");
        static final StreamCodec<FriendlyByteBuf, Want> CODEC = StreamCodec.of(
                (buf, w) -> writeList(buf, w.keys, FriendlyByteBuf::writeLong),
                buf -> new Want(readList(buf, MAX_TILES_PER_PACKET, FriendlyByteBuf::readLong)));

        @Override
        public Type<Want> type() { return TYPE; }
    }

    /** Surveyed chunks: positions (packed like {@code ChunkPos#toLong}) and their 256 colours each, deflated together. */
    public record Chunks(List<Long> chunks, byte[] pixels) implements CustomPacketPayload {
        public static final Type<Chunks> TYPE = typeOf("map_chunks");
        static final StreamCodec<FriendlyByteBuf, Chunks> CODEC = StreamCodec.of((buf, c) -> {
            writeList(buf, c.chunks, FriendlyByteBuf::writeLong);
            buf.writeByteArray(c.pixels);
        }, buf -> new Chunks(readList(buf, MAX_CHUNKS_PER_PACKET, FriendlyByteBuf::readLong), buf.readByteArray(MAX_CHUNK_BYTES)));

        @Override
        public Type<Chunks> type() { return TYPE; }
    }

    /** What happened to some place names: {@link MapSyncPayloads#SEEN} and the other kinds. */
    public record Labels(int kind, List<String> ids) implements CustomPacketPayload {
        public static final Type<Labels> TYPE = typeOf("map_labels");
        static final StreamCodec<FriendlyByteBuf, Labels> CODEC = StreamCodec.of((buf, l) -> {
            buf.writeVarInt(l.kind);
            writeStrings(buf, l.ids);
        }, buf -> new Labels(buf.readVarInt(), readStrings(buf, MAX_LABELS, MAX_ID)));

        @Override
        public Type<Labels> type() { return TYPE; }
    }

    public static final int SEEN = 0, KNOWN = 1, FRESH = 2, SETTLED = 3;

    /** Waypoints added or changed (one at a time in play, many at the first merge), and ids removed. */
    public record Waypoints(List<Waypoint> put, List<String> removed) implements CustomPacketPayload {
        public static final Type<Waypoints> TYPE = typeOf("map_waypoints");
        static final StreamCodec<FriendlyByteBuf, Waypoints> CODEC = StreamCodec.of((buf, w) -> {
            writeList(buf, w.put, MapSyncPayloads::writeWaypoint);
            writeStrings(buf, w.removed);
        }, buf -> new Waypoints(readList(buf, 256, MapSyncPayloads::readWaypoint), readStrings(buf, 256, MAX_WAYPOINT_ID)));

        @Override
        public Type<Waypoints> type() { return TYPE; }
    }

    // ---- codecs ----

    private interface Writer<T> { void write(FriendlyByteBuf buf, T value); }

    private static <T> void writeList(FriendlyByteBuf buf, List<T> list, Writer<T> writer) {
        buf.writeVarInt(list.size());
        for (T value : list) writer.write(buf, value);
    }

    private static <T> List<T> readList(FriendlyByteBuf buf, int max, Function<FriendlyByteBuf, T> reader) {
        int size = buf.readVarInt();
        if (size < 0 || size > max) throw new DecoderException("Frontier Map: list of " + size + " over " + max);
        List<T> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) out.add(reader.apply(buf));
        return out;
    }

    private static void writeStrings(FriendlyByteBuf buf, List<String> list) {
        writeList(buf, list, (b, s) -> b.writeUtf(s, MAX_ID));
    }

    private static List<String> readStrings(FriendlyByteBuf buf, int max, int maxLength) {
        return readList(buf, max, b -> b.readUtf(maxLength));
    }

    private static void writeWaypoint(FriendlyByteBuf buf, Waypoint w) {
        buf.writeUtf(w.id(), MAX_WAYPOINT_ID);
        buf.writeUtf(w.name(), Waypoint.MAX_NAME);
        buf.writeVarInt(w.x());
        buf.writeVarInt(w.z());
        buf.writeInt(w.colour());
        buf.writeUtf(w.icon() == null ? "" : w.icon(), MAX_ID);
        buf.writeBoolean(w.off());
    }

    private static Waypoint readWaypoint(FriendlyByteBuf buf) {
        return new Waypoint(buf.readUtf(MAX_WAYPOINT_ID), buf.readUtf(Waypoint.MAX_NAME), buf.readVarInt(),
                buf.readVarInt(), buf.readInt(), buf.readUtf(MAX_ID), buf.readBoolean());
    }

    private static void writeMask(FriendlyByteBuf buf, TileMask mask) {
        buf.writeLong(mask.key);
        for (long word : mask.bits) buf.writeLong(word);
    }

    private static TileMask readMask(FriendlyByteBuf buf) {
        long key = buf.readLong();
        long[] bits = new long[MASK_WORDS];
        for (int i = 0; i < MASK_WORDS; i++) bits[i] = buf.readLong();
        return new TileMask(key, bits);
    }
}
