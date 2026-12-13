package dev.stratafront.terrain;

import dev.stratafront.terrain.MountainWaterfalls.Site;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/** Lower shore suggestions. The plan supplies X/Z only; a Y requires actual loaded blocks. */
public final class MountainFallView {
    public enum Cell { FLOOR, AIR, BLOCKED, UNKNOWN }
    public enum Status { READY, UNLOADED, OBSTRUCTED }
    public record Point(int x, int z) {}
    public record Result(int x, int z, Status status, OptionalInt feetY) {}
    @FunctionalInterface
    public interface Probe {
        Cell at(int x, int y, int z);
    }

    private static final int[] ANGLES = {0, 25, -25, 50, -50, 72, -72};
    private MountainFallView() {}

    /** Sample the arc across from the waterfall, correcting the radius for the warped shoreline. */
    public static List<Point> candidates(Site site) {
        var points = new ArrayList<Point>(ANGLES.length * 2);
        for (int angle : ANGLES) {
            double sin = Math.sin(Math.toRadians(angle)), cos = Math.cos(Math.toRadians(angle));
            double dx = site.dirX() * cos - site.dirZ() * sin;
            double dz = site.dirZ() * cos + site.dirX() * sin;
            for (int offset = 2; offset <= 4; offset += 2) {
                double target = site.lowerRadius() + offset;
                double radius = target;
                for (int attempt = 0; attempt < 3; attempt++) {
                    int x = site.lowerX() + (int) Math.round(dx * radius);
                    int z = site.lowerZ() + (int) Math.round(dz * radius);
                    double distance = AlpineShallows.distance(site, false, x, z);
                    if (Math.abs(distance - target) < 1 || attempt == 2) {
                        double pastShore = distance - site.lowerRadius();
                        Point point = new Point(x, z);
                        if (pastShore > 0.75 && pastShore < 7.5 && !points.contains(point)) points.add(point);
                        break;
                    }
                    radius = Math.clamp(radius + target - distance, site.lowerRadius() - 4, site.lowerRadius() + 7);
                }
            }
        }
        return List.copyOf(points);
    }

    /** At most 14 columns × 14 cells. No search in unloaded chunks and no inferred standing height. */
    public static Result lower(Site site, Probe blocks) {
        boolean incomplete = false;
        for (Point point : candidates(site)) {
            int airAbove = 0;
            for (int y = site.lowerWaterY() + 14; y > site.lowerWaterY(); y--) {
                Cell cell = blocks.at(point.x(), y, point.z());
                if (cell == Cell.UNKNOWN) {
                    incomplete = true;
                    break;
                }
                if (cell == Cell.FLOOR && airAbove >= 2) {
                    return new Result(point.x(), point.z(), Status.READY, OptionalInt.of(y + 1));
                }
                // Only the first exposed surface in the scan may qualify. Never descend into
                // a two-block pocket beneath an overhang, even when its floor looks solid.
                if (cell != Cell.AIR) break;
                airAbove++;
            }
        }
        return new Result(site.lowerX(), site.lowerZ(), incomplete ? Status.UNLOADED : Status.OBSTRUCTED,
            OptionalInt.empty());
    }
}
