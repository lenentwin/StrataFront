package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.TerrainEngine.SEA_LEVEL;

/** Solves water levels on centerlines and lakes before any terrain columns are cut. */
final class RiverNetwork {
    private static final double MAX_WIDE_GRADE = 0.075;
    private static final double MAX_NARROW_GRADE = 0.30;
    private static final double STATION_LENGTH = 10;

    static List<LakeBasins.Basin> solve(Island island, TerrainSettings settings, RiverReach[] reaches,
                                      int[] downstream, LakeBasins lakeSurvey) {
        double scale = settings.effectiveScale();
        double maximumGrade = settings.option(WorldOption.RIVER_MAX_GRADE);
        double margin = STATION_LENGTH * 1.25 / scale;
        List<Station> stations = new ArrayList<>();
        Course[] courses = new Course[reaches.length];
        for (int i = 0; i < reaches.length; i++) {
            if (reaches[i] != null) {
                courses[i] = survey(reaches[i], island, scale, maximumGrade, settings, stations);
            }
        }
        for (int i = 0; i < courses.length; i++) {
            if (courses[i] == null) continue;
            Course course = courses[i];
            Course next = downstream[i] < 0 ? null : courses[downstream[i]];
            if (next == null) {
                course.last().level = SEA_LEVEL;
            } else {
                connect(course.last(), next.first(), 0, 0);
            }
        }
        joinCrossingCourses(courses, margin);

        List<LakeBasins.Basin> basins = lakeSurvey.survey(island);
        List<LakeBasins.Basin> aligned = new ArrayList<>(basins.size());
        List<Station> lakeHeads = new ArrayList<>(basins.size());
        for (LakeBasins.Basin original : basins) {
            LakeBasins.Basin basin = align(original, island, courses, lakeSurvey, margin);
            if (!LakeBasins.isSeparated(basin, aligned)) basin = original;
            Station lake = new Station(basin.water());
            for (Course course : courses) {
                if (course == null || !near(course, island, basin.shape(), margin)) continue;
                attachLake(course, island, basin, lake, margin);
            }
            stations.add(lake);
            aligned.add(basin);
            lakeHeads.add(lake);
        }

        // Guarantee a medium, natural source lake centered right at every open-air river headwater.
        if (lakeSurvey.enabled()) {
            for (Course course : courses) {
                if (course == null || !course.reach.isHeadwater()) continue;
                double t0 = course.parameter(0);
                double hx = island.originX + course.x[0];
                double hz = island.originZ + course.z[0];
                // Underground mountain-interior cave springs remain underground.
                if (course.reach.tunnel(t0) > 0.25 || course.center[0] - course.first().level > 28) continue;
                // Skip if an existing lake already covers this headwater directly.
                boolean alreadyFed = false;
                for (LakeBasins.Basin existing : aligned) {
                    if (existing.shape().radiusAt(hx, hz) <= 1.05) {
                        alreadyFed = true;
                        break;
                    }
                }
                if (alreadyFed) continue;
                LakeBasins.Basin sourceLake = lakeSurvey.headwaterLake(island, hx, hz,
                    course.reach.directionX(t0), course.reach.directionZ(t0),
                    course.widths[0], course.center[0], course.first().level);
                if (sourceLake == null || !LakeBasins.isSeparated(sourceLake, aligned)) continue;
                Station lake = new Station(sourceLake.water());
                // Lock the lake directly to the headwater station so the river emerges seamlessly at exact water height.
                connect(lake, course.first(), 0, 0);
                course.first().lake = true;
                for (Course other : courses) {
                    if (other == null || !near(other, island, sourceLake.shape(), margin)) continue;
                    attachLake(other, island, sourceLake, lake, margin);
                }
                stations.add(lake);
                aligned.add(sourceLake);
                lakeHeads.add(lake);
            }
        }

        settle(stations);
        // Flat lakes use a full source block. Propagate its exact integer height to
        // both sides of each inlet/outlet before writing the immutable profiles.
        for (Station lake : lakeHeads) {
            lake.level = Math.floor(lake.level + 1e-8);
        }
        settle(stations);

        for (Course course : courses) {
            if (course == null) continue;
            double[] levels = new double[course.stations.length];
            byte[] anchored = new byte[levels.length];
            for (int i = 0; i < levels.length; i++) {
                levels[i] = course.stations[i].level;
                anchored[i] = (byte) (course.stations[i].lake ? 1 : 0);
            }
            course.reach.setSurface(levels, anchored, course.center);
        }
        for (int i = 0; i < aligned.size(); i++) {
            aligned.set(i, aligned.get(i).atWater((int) lakeHeads.get(i).level));
        }
        return aligned;
    }

    private static void joinCrossingCourses(Course[] courses, double margin) {
        List<Course> occupied = new ArrayList<>();
        for (Course course : courses) {
            if (course != null) occupied.add(course);
        }
        occupied.sort(Comparator.comparingDouble(course -> course.reach.minX - course.maximumWidth()));
        for (int i = 0; i < occupied.size(); i++) {
            Course a = occupied.get(i);
            for (int j = i + 1; j < occupied.size(); j++) {
                Course b = occupied.get(j);
                if (b.reach.minX - b.maximumWidth() > a.reach.maxX + a.maximumWidth()) break;
                double span = a.maximumWidth() + b.maximumWidth();
                if (a.reach.maxZ + span < b.reach.minZ || b.reach.maxZ + span < a.reach.minZ) continue;
                linkOverlap(a, b, margin);
                linkOverlap(b, a, margin);
            }
        }
    }

    private static void linkOverlap(Course a, Course b, double margin) {
        double landTolerance = margin * 0.22;
        for (int i = 0; i < a.stations.length; i++) {
            double u = a.parameter(i);
            if (a.reach.tunnel(u) > 0.45) continue;
            double x = a.x[i];
            double z = a.z[i];
            double search = a.widths[i] * Drainage.WIDTH_MARGIN + b.maximumWidth() + margin;
            if (x + search < b.reach.minX || x - search > b.reach.maxX ||
                z + search < b.reach.minZ || z - search > b.reach.maxZ) continue;
            double dx = a.reach.directionX(u);
            double dz = a.reach.directionZ(u);
            double factor = (a.widths[i] * 1.32 + landTolerance) / Math.max(1e-8, Math.hypot(dx, dz));
            int previous = -1;
            for (int across = -4; across <= 4; across++) {
                double mx = x - dz * factor * across / 4;
                double mz = z + dx * factor * across / 4;
                double v = b.reach.project(mx, mz);
                if (!b.reach.coversStation(v, mx, mz) || b.reach.tunnel(v) > 0.45) continue;
                double width = b.reach.width(v) * 1.32 + landTolerance;
                if (b.reach.distanceSquared(mx, mz, v) > width * width) continue;
                int index = b.closest(v);
                if (index == previous) continue;
                // In the shared pool, equalize the axial stations on both sides.
                // The interpolated water level still depends only on the chosen axis.
                connect(a.stations[i], b.stations[index], 0, 0);
                previous = index;
            }
        }
    }

    private static Course survey(RiverReach reach, Island island, double scale, double maximumGrade, TerrainSettings settings, List<Station> all) {
        double chord = Math.hypot(reach.x(1) - reach.x(reach.start()), reach.z(1) - reach.z(reach.start()));
        int count = Math.clamp((int) Math.ceil(chord * scale / STATION_LENGTH), 8, 160);
        Station[] stations = new Station[count + 1];
        double[] x = new double[count + 1];
        double[] z = new double[count + 1];
        double[] widths = new double[count + 1];
        double[] center = new double[count + 1];
        double beforeGrade = 0;
        var falls = settings.waterfallSettings();
        boolean explicitFalls = settings.waterfalls().isPresent();
        double fall = reach.waterfallSite();
        for (int i = 0; i <= count; i++) {
            double t = lerp(reach.start(), 1, (double) i / count);
            x[i] = reach.x(t);
            z[i] = reach.z(t);
            double width = reach.width(t);
            widths[i] = width;
            double wx = island.originX + x[i];
            double wz = island.originZ + z[i];
            double dx = reach.directionX(t);
            double dz = reach.directionZ(t);
            double normal = 1 / Math.max(1e-8, Math.hypot(dx, dz));
            center[i] = island.height(wx, wz);
            double banks = center[i];
            // Cover the full bend + bankGrain outer water extent (up to ~1.29*width) so rivers never overhang slopes.
            for (double across = -1.32; across <= 1.33; across += 0.33) {
                banks = Math.min(banks, island.height(wx - dz * normal * across * width,
                    wz + dx * normal * across * width));
            }
            if (i == 0 && reach.isHeadwater()) {
                // Also constrain headwaters by the 180-degree semicircular rim behind the source point
                // so a perched headwater never forms a hanging curved water wall off a hillside.
                double backX = -dx * normal;
                double backZ = -dz * normal;
                double sideX = -dz * normal;
                double sideZ = dx * normal;
                for (int k = 1; k <= 5; k++) {
                    double ang = k * Math.PI / 6.0;
                    double c = Math.sin(ang);
                    double s = Math.cos(ang);
                    double rx = (backX * c + sideX * s) * width;
                    double rz = (backZ * c + sideZ * s) * width;
                    banks = Math.min(banks, island.height(wx + rx * 0.85, wz + rz * 0.85));
                    banks = Math.min(banks, island.height(wx + rx * 1.30, wz + rz * 1.30));
                }
            }
            // Terrain constrains entire cross-sections during the survey. Every block
            // in that section then reads the same head from the finished centerline.
            double dryHeight = Math.max(0, banks - SEA_LEVEL - 2);
            double cap = SEA_LEVEL + dryHeight * smoother(0, 12, dryHeight);
            stations[i] = new Station(cap);
            all.add(stations[i]);

            double wide = smoother(14, 72, width * scale);
            double grade = Math.min(maximumGrade, lerp(MAX_NARROW_GRADE, MAX_WIDE_GRADE, wide));
            grade *= lerp(0.42, 0.85, smoother(SEA_LEVEL + 16, SEA_LEVEL + 155, cap));
            double underground = Math.max(reach.tunnel(t), smoother(36, 48, center[i] - reach.water(t)));
            grade = lerp(grade, Math.min(grade, 0.045), underground);
            if (i > 0) {
                double distance = Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]) * scale;
                double from = lerp(reach.start(), 1, (double) (i - 1) / count);
                boolean cascade = underground < 0.25 && fall > from && fall <= t
                    && width * scale <= (explicitFalls ? Math.max(24, falls.width()) : 24);
                double drop = distance * Math.min(beforeGrade, grade);
                if (cascade) drop = Math.max(drop, falls.surveyDropLimit(reach.proposedFallDrop(), explicitFalls));
                connect(stations[i - 1], stations[i], 0, drop);
            }
            beforeGrade = grade;
        }
        return new Course(reach, stations, x, z, widths, center,
            Math.max(reach.startWidth, reach.endWidth) * Drainage.WIDTH_MARGIN);
    }

    private static LakeBasins.Basin align(LakeBasins.Basin basin, Island island, Course[] courses,
                                         LakeBasins survey, double margin) {
        double closest = Double.POSITIVE_INFINITY;
        double targetX = 0;
        double targetZ = 0;
        var shape = basin.shape();
        for (Course course : courses) {
            if (course == null || !near(course, island, shape, margin)) continue;
            for (int i = 0; i < course.stations.length; i++) {
                double x = island.originX + course.x[i];
                double z = island.originZ + course.z[i];
                double radius = shape.radiusAt(x, z);
                if (radius <= 0.93) return basin;
                if (radius < closest && Math.abs(course.center[i] - basin.water()) < basin.excavationLimit()) {
                    closest = radius;
                    targetX = x;
                    targetZ = z;
                }
            }
        }
        return closest < 1.26 ? survey.shiftToRiver(island, basin, targetX, targetZ) : basin;
    }

    private static boolean near(Course course, Island island, LakeBasins.Shape shape, double margin) {
        RiverReach reach = course.reach;
        double x = shape.x() - island.originX;
        double z = shape.z() - island.originZ;
        double radius = shape.reach() + Math.max(reach.startWidth, reach.endWidth) + margin;
        return x + radius >= reach.minX && x - radius <= reach.maxX &&
            z + radius >= reach.minZ && z - radius <= reach.maxZ;
    }

    private static void attachLake(Course course, Island island, LakeBasins.Basin basin, Station lake, double margin) {
        LakeBasins.Shape shape = basin.shape();
        double peak = shape.major() * (1.1 + 0.4 * shape.bays());
        for (int i = 0; i < course.stations.length; i++) {
            double x = island.originX + course.x[i];
            double z = island.originZ + course.z[i];
            double reach = peak + course.widths[i] + margin;
            if (Math.abs(x - shape.x()) > reach || Math.abs(z - shape.z()) > reach) continue;
            double t = course.parameter(i);
            if (course.reach.tunnel(t) > 0.45 && course.center[i] - basin.water() > basin.excavationLimit()) continue;
            double dx = course.reach.directionX(t);
            double dz = course.reach.directionZ(t);
            double normal = 1 / Math.max(1e-8, Math.hypot(dx, dz));
            double width = course.widths[i] * 1.07 + margin;
            double centerRadius = shape.radiusAt(x, z);
            double radius = centerRadius;
            for (int side = -2; side <= 2; side++) {
                if (side == 0) continue;
                double offset = side * width * 0.5;
                radius = Math.min(radius, shape.radiusAt(x - dz * normal * offset, z + dx * normal * offset));
            }
            if (radius > 1 + margin / Math.max(9, shape.minor())) continue;
            Station station = course.stations[i];
            // The body covers this section. Its spill elevation replaces the interior
            // terrain cap, while the two exterior courses retain their own grade limits.
            if (centerRadius <= 1 && station.level > SEA_LEVEL) {
                station.level = Math.max(station.level, basin.water());
            }
            station.lake = true;
            connect(station, lake, 0, 0);
        }
    }

    private static void settle(List<Station> stations) {
        PriorityQueue<Head> pending = new PriorityQueue<>(Comparator.comparingDouble(Head::level));
        for (Station station : stations) pending.add(new Head(station, station.level));
        while (!pending.isEmpty()) {
            Head head = pending.remove();
            if (head.level != head.station.level) continue;
            for (Link link : head.station.links) {
                double limit = head.level + link.drop;
                if (limit >= link.to.level) continue;
                link.to.level = limit;
                pending.add(new Head(link.to, limit));
            }
        }
    }

    private static void connect(Station from, Station to, double downstream, double upstream) {
        from.links.add(new Link(to, downstream));
        to.links.add(new Link(from, upstream));
    }

    private static final class Station {
        private final List<Link> links = new ArrayList<>(3);
        private double level;
        private boolean lake;

        private Station(double level) {
            this.level = level;
        }
    }

    private record Link(Station to, double drop) {}

    private record Head(Station station, double level) {}

    private record Course(RiverReach reach, Station[] stations, double[] x, double[] z, double[] widths,
                          double[] center, double maximumWidth) {
        Station first() { return stations[0]; }

        Station last() { return stations[stations.length - 1]; }

        double parameter(int index) {
            return lerp(reach.start(), 1, (double) index / (stations.length - 1));
        }

        int closest(double t) {
            int index = (int) Math.round((t - reach.start()) / (1 - reach.start()) * (stations.length - 1));
            return Math.clamp(index, 0, stations.length - 1);
        }
    }
}
