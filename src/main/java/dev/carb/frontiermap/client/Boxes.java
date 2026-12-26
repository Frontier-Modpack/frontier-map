package dev.carb.frontiermap.client;

import java.util.Arrays;

/** A reusable list of screen rectangles with an overlap test: what is already drawn on the map this frame. */
final class Boxes {
    private int[] data = new int[256];
    private int count;

    void clear() { count = 0; }

    void add(int x0, int y0, int x1, int y1) {
        if (count + 4 > data.length) data = Arrays.copyOf(data, data.length * 2);
        data[count++] = x0; data[count++] = y0; data[count++] = x1; data[count++] = y1;
    }

    boolean hits(int x0, int y0, int x1, int y1) {
        for (int i = 0; i < count; i += 4)
            if (x0 < data[i + 2] && x1 > data[i] && y0 < data[i + 3] && y1 > data[i + 1]) return true;
        return false;
    }
}
