package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import static dev.stratafront.terrain.MountainWaterfalls.CELL;

/** Finds the closest planned upper lake, not an already generated or player-modified block. */
public final class MountainFallSearch {
    public static final int RADIUS = 18 * CELL;

    private MountainFallSearch() {}

    public static Optional<MountainWaterfalls.Site> find(TerrainEngine terrain, long seed, int x, int z,
                                                        int radius, BooleanSupplier cancelled) {
        return find(x, z, radius, cancelled, (gx, gz) -> MountainWaterfalls.siteAtCell(terrain, seed, gx, gz));
    }

    @FunctionalInterface
    interface SiteLookup {
        MountainWaterfalls.Site at(int gx, int gz);
    }

    private record Cell(int gx, int gz, long minDistance2) {}

    static Optional<MountainWaterfalls.Site> find(int x, int z, int radius, BooleanSupplier cancelled,
                                                  SiteLookup sites) {
        if (radius < 0 || radius > RADIUS) throw new IllegalArgumentException("Invalid waterfall search radius");
        long limit = (long) radius * radius;
        int minX = Math.toIntExact(Math.floorDiv((long) x - radius, CELL));
        int maxX = Math.toIntExact(Math.floorDiv((long) x + radius, CELL));
        int minZ = Math.toIntExact(Math.floorDiv((long) z - radius, CELL));
        int maxZ = Math.toIntExact(Math.floorDiv((long) z + radius, CELL));
        var cells = new ArrayList<Cell>();
        for (int gz = minZ; gz <= maxZ; gz++) {
            if (cancelled.getAsBoolean()) return Optional.empty();
            long dz = gap(z, gz);
            for (int gx = minX; gx <= maxX; gx++) {
                long dx = gap(x, gx);
                long lowerBound = dx * dx + dz * dz;
                if (lowerBound <= limit) cells.add(new Cell(gx, gz, lowerBound));
            }
        }

        // Every upper lake is anchored inside its own cell. A whole cell can be skipped only
        // when even its closest block loses; equal-distance candidates still need the X/Z tie break.
        cells.sort(Comparator.comparingLong(Cell::minDistance2).thenComparingInt(Cell::gx).thenComparingInt(Cell::gz));
        MountainWaterfalls.Site best = null;
        for (Cell cell : cells) {
            if (cell.minDistance2 > limit) break;
            if (cancelled.getAsBoolean()) return Optional.empty();
            var site = sites.at(cell.gx, cell.gz);
            if (site == null) continue;
            long dx = (long) site.upperX() - x;
            long dz = (long) site.upperZ() - z;
            long distance2 = dx * dx + dz * dz;
            if (distance2 > limit) continue;
            if (distance2 == limit && best != null && (site.upperX() > best.upperX()
                || (site.upperX() == best.upperX() && site.upperZ() >= best.upperZ()))) continue;
            best = site;
            limit = distance2;
        }
        return cancelled.getAsBoolean() ? Optional.empty() : Optional.ofNullable(best);
    }

    /** Distance to the closed integer interval [cell * CELL, (cell + 1) * CELL - 1]. */
    private static long gap(int origin, int cell) {
        long offset = (long) origin - (long) cell * CELL;
        return Math.max(0L, Math.max(-offset, offset - (CELL - 1)));
    }
}
