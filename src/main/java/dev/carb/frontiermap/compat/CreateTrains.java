package dev.carb.frontiermap.compat;

import com.simibubi.create.CreateClient;
import com.simibubi.create.compat.trainmap.TrainMapManager;
import com.simibubi.create.compat.trainmap.TrainMapSyncClient;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

import java.util.List;

public final class CreateTrains {
    private CreateTrains() {}

    public static void tick() {
        TrainMapManager.tick();
        TrainMapSyncClient.requestData();
    }

    public static void stop() {
        TrainMapSyncClient.stopRequesting();
    }

    public static List<FormattedText> draw(GuiGraphics graphics, int mouseBlockX, int mouseBlockZ, Rect2i visibleBlocks) {
        return TrainMapManager.renderAndPick(graphics, mouseBlockX, mouseBlockZ, false, visibleBlocks);
    }

    private static final long TRACK_REFRESH_MS = 1000;
    private static final int CURVE_PIECES = 4;
    private static double[] tracks = new double[0];
    private static ResourceKey<Level> tracksOf;
    private static long tracksAt;

    public static double[] tracks(ResourceKey<Level> dimension) {
        long now = System.currentTimeMillis();
        if (dimension.equals(tracksOf) && now - tracksAt < TRACK_REFRESH_MS) return tracks;
        tracksOf = dimension;
        tracksAt = now;
        double[] out = new double[256];
        int n = 0;
        for (TrackGraph graph : CreateClient.RAILWAYS.trackNetworks.values()) {
            for (TrackNodeLocation location : graph.getNodes()) {
                if (!location.getDimension().equals(dimension)) continue;
                TrackNode node = graph.locateNode(location);
                if (node == null) continue;
                for (var connection : graph.getConnectionsFrom(node).entrySet()) {
                    if (connection.getKey().getNetId() < node.getNetId()) continue;
                    TrackEdge edge = connection.getValue();
                    int pieces = edge.isTurn() ? CURVE_PIECES : 1;
                    Vec3 a = edge.getPosition(graph, 0);
                    for (int k = 1; k <= pieces; k++) {
                        Vec3 b = edge.getPosition(graph, k / (double) pieces);
                        if (n + 4 > out.length) out = Arrays.copyOf(out, out.length * 2);
                        out[n++] = a.x; out[n++] = a.z; out[n++] = b.x; out[n++] = b.z;
                        a = b;
                    }
                }
            }
        }
        tracks = Arrays.copyOf(out, n);
        return tracks;
    }
}
