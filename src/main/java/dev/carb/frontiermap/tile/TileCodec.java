package dev.carb.frontiermap.tile;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The tile file: magic "FMAP", format version, the chunks seen (one bit each), then the pixels deflated, with their CRC32.
 * A file that fails any check is rejected as a whole, so a half-written tile can never draw garbage on the map.
 */
public final class TileCodec {
    static final int MAGIC = 0x464D4150;
    static final byte VERSION = 1;
    private static final int PIXELS = MapTile.SIZE * MapTile.SIZE;
    private static final int SEEN_WORDS = MapTile.CHUNKS * MapTile.CHUNKS / Long.SIZE;

    private TileCodec() {}

    public static void write(MapTile tile, OutputStream target) throws IOException {
        byte[] compressed = deflate(tile.pixels());
        DataOutputStream out = new DataOutputStream(target);
        out.writeInt(MAGIC);
        out.writeByte(VERSION);
        for (long word : tile.seenChunks())
            out.writeLong(word);
        out.writeInt((int) crc(tile.pixels()));
        out.writeInt(compressed.length);
        out.write(compressed);
        out.flush();
    }

    public static MapTile read(InputStream source) throws IOException {
        DataInputStream in = new DataInputStream(source);
        if (in.readInt() != MAGIC)
            throw new IOException("Not a map tile");
        byte version = in.readByte();
        if (version != VERSION)
            throw new IOException("Unknown tile version " + version);
        long[] seen = new long[SEEN_WORDS];
        for (int i = 0; i < seen.length; i++)
            seen[i] = in.readLong();
        int expectedCrc = in.readInt();
        int length = in.readInt();
        if (length <= 0 || length > PIXELS * 2)
            throw new IOException("Bad tile length " + length);
        byte[] compressed = new byte[length];
        in.readFully(compressed);
        byte[] pixels = inflate(compressed);
        if ((int) crc(pixels) != expectedCrc)
            throw new IOException("Tile checksum mismatch");
        return new MapTile(pixels, seen);
    }

    /** Only the chunks seen, from the head of a tile file, without reading the pixels. */
    public static long[] readSeen(InputStream source) throws IOException {
        DataInputStream in = new DataInputStream(source);
        if (in.readInt() != MAGIC || in.readByte() != VERSION)
            throw new IOException("Not a map tile");
        long[] seen = new long[SEEN_WORDS];
        for (int i = 0; i < seen.length; i++)
            seen[i] = in.readLong();
        return seen;
    }

    /** The tile in its file format, for a packet. */
    public static byte[] toBytes(MapTile tile) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        try {
            write(tile, out);
        } catch (IOException e) {
            throw new IllegalStateException(e);      // a byte array never fails
        }
        return out.toByteArray();
    }

    /** Deflates any bytes (the pixels of chunk uploads). */
    public static byte[] deflateBytes(byte[] data) {
        return deflate(data);
    }

    /** Inflates exactly {@code size} bytes, or fails: a packet that inflates to more or less is refused. */
    public static byte[] inflateExactly(byte[] compressed, int size) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            byte[] out = new byte[size];
            int filled = 0;
            while (filled < size && !inflater.finished()) {
                int read = inflater.inflate(out, filled, size - filled);
                if (read == 0 && (inflater.needsInput() || inflater.needsDictionary()))
                    break;
                filled += read;
            }
            if (filled != size || !inflater.finished() && inflater.inflate(new byte[1]) > 0)
                throw new IOException("Wrong inflated size");
            return out;
        } catch (DataFormatException e) {
            throw new IOException("Corrupt data", e);
        } finally {
            inflater.end();
        }
    }

    private static long crc(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
            byte[] buffer = new byte[16 * 1024];
            while (!deflater.finished())
                out.write(buffer, 0, deflater.deflate(buffer));
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static byte[] inflate(byte[] compressed) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            byte[] pixels = new byte[PIXELS];
            int filled = 0;
            while (filled < PIXELS && !inflater.finished()) {
                int read = inflater.inflate(pixels, filled, PIXELS - filled);
                if (read == 0 && (inflater.needsInput() || inflater.needsDictionary()))
                    break;
                filled += read;
            }
            if (filled != PIXELS)
                throw new IOException("Tile too short");
            return pixels;
        } catch (DataFormatException e) {
            throw new IOException("Corrupt tile", e);
        } finally {
            inflater.end();
        }
    }
}
