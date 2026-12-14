package dev.stratafront.client;

import java.util.Arrays;
import java.util.function.Consumer;

/**
 * One bounded snapshot of the visible topmost non-air cells, not a history of visits.
 * The short-lived readers may reference chunks; the snapshot never does.
 */
final class FieldBlocks {
    record Top(int y, String translation, int rgb) {}
    record Hit(int x, int z, Top top) {}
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
