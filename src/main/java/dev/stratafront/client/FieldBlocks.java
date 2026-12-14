package dev.stratafront.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * One bounded snapshot of the visible topmost non-air cells, not a history of visits.
 * The short-lived readers may reference chunks; the snapshot never does.
 */
final class FieldBlocks {
    record Top(int y, String translation, int rgb) {}
    record Hit(int x, int z, Top top) {}
    enum LandmarkKind { BELL, CHEST, BED, LANTERN }
    record ObservedLandmark(int x, int y, int z, LandmarkKind kind) {}
    interface Columns {
        Top get(int x, int z);
        default int walkY(int x, int z) { return FieldPath.BLOCKED; }
        default FieldLine.Reading inspect(int x, int z) { return FieldLine.Reading.UNKNOWN; }
    }
    interface Loaded { Columns find(int cx, int cz); }

    private static final Columns ABSENT = (x, z) -> null;
    private static final int LIMIT = 5;
    private final AtlasRaster.View grid;
    private final int cx, cz, radius;
    private final Top[] tops;
    private final boolean empty;
    private final FieldLine line;
    private List<ObservedLandmark> landmarks;

    FieldBlocks(FieldAtlasView view, int playerX, int playerZ, int distance, Loaded cache) {
        this(view, playerX, playerZ, distance, cache, null, null);
    }

    FieldBlocks(FieldAtlasView view, int playerX, int playerZ, int distance, Loaded cache,
                FieldLine.Point a, FieldLine.Point b) {
        this(view, playerX, playerZ, distance, cache, a, b, null);
    }

    FieldBlocks(FieldAtlasView view, int playerX, int playerZ, int distance, Loaded cache,
                FieldLine.Point a, FieldLine.Point b, Consumer<FieldPath.Probe> observe) {
        grid = view.sampleView();
        cx = playerX >> 4;
        cz = playerZ >> 4;
        radius = Math.clamp(distance, 0, LIMIT);
        tops = new Top[grid.width() * grid.height()];
        int side = 2 * radius + 1;
        Columns[] local = new Columns[side * side];
        boolean any = false;
        int previousZ = Integer.MIN_VALUE;
        for (int j = 0; j < grid.height(); j++) {
            int z = grid.blockZ(j + 0.5);
            int dz = (z >> 4) - cz;
            if (Math.abs(dz) > radius) continue;
            int row = j * grid.width();
            if (z == previousZ) {
                System.arraycopy(tops, row - grid.width(), tops, row, grid.width());
                continue;
            }
            previousZ = z;
            int previousX = Integer.MIN_VALUE;
            for (int i = 0; i < grid.width(); i++) {
                int x = grid.blockX(i + 0.5);
                int dx = (x >> 4) - cx;
                if (Math.abs(dx) > radius) continue;
                if (x == previousX) {
                    tops[row + i] = tops[row + i - 1];
                    continue;
                }
                previousX = x;
                // At coarse zoom only sample chunks represented by actual texels.
                int index = (dz + radius) * side + dx + radius;
                if (local[index] == null) {
                    Columns chunk = cache.find(x >> 4, z >> 4);
                    local[index] = chunk == null ? ABSENT : chunk;
                }
                tops[row + i] = local[index].get(x, z);
                any |= tops[row + i] != null;
            }
        }
        empty = !any;
        // Reuse only the chunks already examined by this frame. Never reach out to the cache
        // to complete an unknown side of the line, even at a missing diagonal corner.
        line = FieldLine.inspect(a, b, (x, z) -> column(local, side, x, z).inspect(x, z));
        if (observe != null) observe.accept((x, z) -> column(local, side, x, z).walkY(x, z));
    }

    private Columns column(Columns[] local, int side, int x, int z) {
        int chunkX = x >> 4, chunkZ = z >> 4;
        if (!near(chunkX, chunkZ)) return ABSENT;
        Columns columns = local[(chunkZ - cz + radius) * side + chunkX - cx + radius];
        return columns == null ? ABSENT : columns;
    }

    FieldLine line() { return line; }

    boolean empty() { return empty; }

    /**
     * Detects visible settlement/landmark markers strictly from already-observed {@link #tops} cells in this snapshot.
     * Never triggers chunk loading or external cache lookups (N092).
     */
    List<ObservedLandmark> observedLandmarks() {
        if (landmarks != null) return landmarks;
        if (empty) {
            landmarks = List.of();
            return landmarks;
        }
        var found = new ArrayList<ObservedLandmark>();
        int w = grid.width(), h = grid.height();
        for (int j = 0; j < h; j++) {
            int row = j * w;
            int bz = grid.blockZ(j + 0.5);
            for (int i = 0; i < w; i++) {
                Top top = tops[row + i];
                if (top == null || top.translation() == null) continue;
                LandmarkKind kind = classifyLandmark(top.translation());
                if (kind == null) continue;
                int bx = grid.blockX(i + 0.5);
                boolean merged = false;
                for (int k = 0; k < found.size(); k++) {
                    ObservedLandmark prev = found.get(k);
                    if (Math.abs(prev.x() - bx) <= 12 && Math.abs(prev.z() - bz) <= 12) {
                        if (kind.ordinal() < prev.kind().ordinal()) {
                            found.set(k, new ObservedLandmark(bx, top.y(), bz, kind));
                        }
                        merged = true;
                        break;
                    }
                }
                if (!merged) {
                    found.add(new ObservedLandmark(bx, top.y(), bz, kind));
                }
            }
        }
        landmarks = List.copyOf(found);
        return landmarks;
    }

    private static LandmarkKind classifyLandmark(String translation) {
        if ("block.minecraft.bell".equals(translation)) return LandmarkKind.BELL;
        if ("block.minecraft.chest".equals(translation)) return LandmarkKind.CHEST;
        if (translation.startsWith("block.minecraft.") && translation.endsWith("_bed")) return LandmarkKind.BED;
        if ("block.minecraft.lantern".equals(translation)) return LandmarkKind.LANTERN;
        return null;
    }

    boolean near(int chunkX, int chunkZ) {
        return Math.abs(chunkX - cx) <= radius && Math.abs(chunkZ - cz) <= radius;
    }

    boolean current(FieldAtlasView view, int playerX, int playerZ, int distance) {
        return cx == playerX >> 4 && cz == playerZ >> 4
            && radius == Math.clamp(distance, 0, LIMIT) && grid.equals(view.sampleView());
    }

    boolean sameAs(FieldBlocks old) {
        return old != null && cx == old.cx && cz == old.cz && radius == old.radius
            && grid.equals(old.grid) && Arrays.equals(tops, old.tops);
    }

    Hit pick(FieldAtlasView view, int mouseX, int mouseY) {
        if (mouseX < 0 || mouseY < 0 || mouseX >= view.width() || mouseY >= view.height()
                || !grid.equals(view.sampleView())) return null;
        int i = (int) ((mouseX + 0.5) * grid.width() / view.width());
        int j = (int) ((mouseY + 0.5) * grid.height() / view.height());
        return new Hit(grid.blockX(i + 0.5), grid.blockZ(j + 0.5), tops[j * grid.width() + i]);
    }

    int[] pixels() {
        int[] pixels = new int[tops.length];
        for (int i = 0; i < tops.length; i++) {
            Top top = tops[i];
            if (top == null) {
                pixels[i] = ((i / grid.width() + i % grid.width()) & 7) < 2 ? 0xff344a4e : 0xff203236;
                continue;
            }
            Top north = i < grid.width() ? null : tops[i - grid.width()];
            int shade = north == null ? 90 : Math.clamp(90 + 8 * (top.y() - north.y()), 68, 100);
            int color = top.rgb();
            int r = (color >> 16 & 255) * shade / 100;
            int g = (color >> 8 & 255) * shade / 100;
            int b = (color & 255) * shade / 100;
            pixels[i] = 0xff000000 | r << 16 | g << 8 | b;
        }
        return pixels;
    }
}
