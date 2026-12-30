package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

final class RiverNetwork {
    private static final double MAX_WIDE_GRADE = 0.075;
    private static final double MAX_NARROW_GRADE = 0.3;
    private static final double STATION_LENGTH = 10.0;

    static List<LakeBasins.Basin> solve(Island island, TerrainSettings settings, RiverReach[] reaches, int[] downstream, LakeBasins lakeSurvey) {
        return solve(island, settings, reaches, downstream, lakeSurvey, null);
    }

    static List<LakeBasins.Basin> solve(
        Island island, TerrainSettings settings, RiverReach[] reaches, int[] downstream, LakeBasins lakeSurvey, Drainage drainage
    ) {
        double scale = settings.effectiveScale();
        double maximumGrade = settings.option(WorldOption.RIVER_MAX_GRADE);
        double margin = 12.5 / scale;
        List<RiverNetwork.Station> stations = new ArrayList<>();
        RiverNetwork.Course[] courses = new RiverNetwork.Course[reaches.length];

        for (int i = 0; i < reaches.length; i++) {
            if (reaches[i] != null) {
                courses[i] = survey(reaches[i], island, scale, maximumGrade, settings, stations);
            }
        }

        for (int i = 0; i < courses.length; i++) {
            if (courses[i] != null) {
                RiverNetwork.Course course = courses[i];
                RiverNetwork.Course next = downstream[i] < 0 ? null : courses[downstream[i]];
                if (next == null) {
                    course.last().level = 63.0;
                } else {
                    connect(course.last(), next.first(), 0.0, 0.0);
                }
            }
        }

        joinCrossingCourses(courses, margin);
        List<LakeBasins.Basin> basins = lakeSurvey.survey(island);
        List<LakeBasins.Basin> aligned = new ArrayList<>(basins.size());
        List<RiverNetwork.Station> lakeHeads = new ArrayList<>(basins.size());
        List<java.util.Set<RiverReach>> lakeAttached = new ArrayList<>(basins.size());

        for (LakeBasins.Basin original : basins) {
            LakeBasins.Basin basin = align(original, island, courses, lakeSurvey, margin);
            if (!LakeBasins.isSeparated(basin, aligned)) {
                basin = original;
            }

            RiverNetwork.Station lake = new RiverNetwork.Station(basin.water());
            java.util.Set<RiverReach> attached = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

            for (int ci = 0; ci < courses.length; ci++) {
                RiverNetwork.Course course = courses[ci];
                if (course != null && near(course, island, basin.shape(), margin)) {
                    attachLake(course, island, basin, lake, margin);
                    attached.add(course.reach);
                    int nextIdx = downstream[ci];
                    if (nextIdx >= 0 && courses[nextIdx] != null) {
                        attached.add(courses[nextIdx].reach);
                    }
                }
            }

            stations.add(lake);
            aligned.add(basin);
            lakeHeads.add(lake);
            lakeAttached.add(attached);
        }

        if (lakeSurvey.enabled()) {
            boolean v3 = settings.isV3OrLater();
            double tunnelLimit = v3 ? 0.65 : 0.25;
            for (RiverNetwork.Course course : courses) {
                if (course != null && course.reach.isHeadwater()) {
                    double t0 = course.parameter(0);
                    double hx = island.originX + course.x[0];
                    double hz = island.originZ + course.z[0];
                    if (!(course.reach.tunnel(t0) > tunnelLimit) && !(course.center[0] - course.first().level > 28.0)) {
                        boolean alreadyFed = false;

                        for (LakeBasins.Basin existing : aligned) {
                            boolean covers = v3
                                ? (existing.shape().radiusAt(hx, hz) <= 0.96 && existing.water() > 63)
                                : (existing.shape().radiusAt(hx, hz) <= 1.05);
                            if (covers) {
                                alreadyFed = true;
                                break;
                            }
                        }

                        if (!alreadyFed) {
                            LakeBasins.Basin sourceLake = lakeSurvey.headwaterLake(
                                island,
                                hx,
                                hz,
                                course.reach.directionX(t0),
                                course.reach.directionZ(t0),
                                course.widths[0],
                                course.center[0],
                                course.first().level,
                                v3 ? aligned : null
                            );
                            if (sourceLake != null && (v3 || LakeBasins.isSeparated(sourceLake, aligned))) {
                                RiverNetwork.Station lake = new RiverNetwork.Station(sourceLake.water());
                                java.util.Set<RiverReach> attached = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                                connect(lake, course.first(), 0.0, 0.0);
                                course.first().lake = true;
                                attached.add(course.reach);

                                for (int oi = 0; oi < courses.length; oi++) {
                                    RiverNetwork.Course other = courses[oi];
                                    if (other != null && near(other, island, sourceLake.shape(), margin)) {
                                        attachLake(other, island, sourceLake, lake, margin);
                                        attached.add(other.reach);
                                        int nextIdx = downstream[oi];
                                        if (nextIdx >= 0 && courses[nextIdx] != null) {
                                            attached.add(courses[nextIdx].reach);
                                        }
                                    }
                                }

                                stations.add(lake);
                                aligned.add(sourceLake);
                                lakeHeads.add(lake);
                                lakeAttached.add(attached);
                            }
                        }
                    }
                }
            }
        }

        settle(stations);

        for (RiverNetwork.Station lake : lakeHeads) {
            lake.level = Math.floor(lake.level + 1.0E-8);
        }

        settle(stations);

        applySurfaces(courses, island, null, null);

        boolean v3 = settings.isV3OrLater();
        Drainage.ValleyCarverGrid carvers = v3 && drainage != null ? drainage.buildWideValleyCarverGrid() : null;
        if (carvers != null) {
            // Pass 2A: Cap open tributary stations that cross a lower/wider river's carved dry valley slope
            // so tributaries descend naturally down the excavated hillside instead of hanging as aqueducts.
            for (int pass = 0; pass < 2; pass++) {
                boolean lowered = false;
                for (RiverNetwork.Course course : courses) {
                    if (course == null) {
                        continue;
                    }
                    for (int i = 0; i < course.stations.length; i++) {
                        double t = course.parameter(i);
                        if (course.reach.tunnel(t) > 0.45) {
                            continue;
                        }
                        RiverNetwork.Station st = course.stations[i];
                        if (st.level <= 64.5) {
                            continue;
                        }
                        double wx = island.originX + course.x[i];
                        double wz = island.originZ + course.z[i];
                        double width = course.widths[i];
                        double waterCeiling = st.level - 1.0;
                        if (!drainage.hasLowerCarverNear(carvers, course.reach, wx, wz, width * 1.55, waterCeiling)) {
                            continue;
                        }
                        double dx = course.reach.directionX(t);
                        double dz = course.reach.directionZ(t);
                        double normal = 1.0 / Math.max(1.0E-8, Math.hypot(dx, dz));

                        double minCarved = Double.POSITIVE_INFINITY;
                        if (drainage.hasLowerCarverNear(carvers, course.reach, wx, wz, 0.0, waterCeiling)) {
                            double cCenter = drainage.lowerValleySurface(carvers, course.reach, wx, wz, course.center[i], waterCeiling);
                            if (!Double.isNaN(cCenter)) {
                                minCarved = cCenter;
                            }
                        }
                        for (int side = -1; side <= 1; side += 2) {
                            for (double mult : new double[]{1.22, 1.52}) {
                                double bx = wx - dz * normal * side * mult * width;
                                double bz = wz + dx * normal * side * mult * width;
                                if (!drainage.hasLowerCarverNear(carvers, course.reach, bx, bz, 0.0, waterCeiling)) {
                                    continue;
                                }
                                double bRaw = island.height(bx, bz);
                                double bCarved = drainage.lowerValleySurface(carvers, course.reach, bx, bz, bRaw, waterCeiling);
                                if (!Double.isNaN(bCarved) && bCarved < minCarved) {
                                    minCarved = bCarved;
                                }
                            }
                        }
                        if (Double.isFinite(minCarved)) {
                            double cap = Math.max(63.0, minCarved - 1.5);
                            if (cap < st.level - 0.25) {
                                st.level = cap;
                                lowered = true;
                            }
                        }
                    }
                }
                if (!lowered) {
                    break;
                }
                settle(stations);
                for (RiverNetwork.Station lake : lakeHeads) {
                    lake.level = Math.floor(lake.level + 1.0E-8);
                }
                settle(stations);
                applySurfaces(courses, island, drainage, carvers);
            }
        }

        List<LakeBasins.Basin> result = new ArrayList<>(aligned.size());
        for (int i = 0; i < aligned.size(); i++) {
            LakeBasins.Basin original = aligned.get(i);
            int lakeWater = (int)lakeHeads.get(i).level;
            LakeBasins.Basin settled = original.atWater(lakeWater);
            if (carvers != null && lakeWater > 63
                && isLakeRimBreachedByLowerValley(island, drainage, carvers, lakeAttached.get(i), settled, lakeWater)) {
                continue;
            }
            result.add(settled);
        }

        return result;
    }

    private static void applySurfaces(RiverNetwork.Course[] courses, Island island, Drainage drainage, Drainage.ValleyCarverGrid carvers) {
        for (RiverNetwork.Course course : courses) {
            if (course != null) {
                double[] levels = new double[course.stations.length];
                byte[] anchored = new byte[levels.length];
                double[] cover = course.center;
                if (drainage != null && carvers != null) {
                    cover = new double[course.stations.length];
                    for (int i = 0; i < levels.length; i++) {
                        double c = course.center[i];
                        double lv = course.stations[i].level;
                        if (c - lv > 4.0) {
                            double wx = island.originX + course.x[i];
                            double wz = island.originZ + course.z[i];
                            double carved = drainage.lowerValleySurface(carvers, course.reach, wx, wz, c, lv - 1.0);
                            cover[i] = Double.isNaN(carved) ? c : Math.min(c, carved);
                        } else {
                            cover[i] = c;
                        }
                    }
                }

                for (int i = 0; i < levels.length; i++) {
                    levels[i] = course.stations[i].level;
                    anchored[i] = (byte)(course.stations[i].lake ? 1 : 0);
                }

                course.reach.setSurface(levels, anchored, cover, island);
            }
        }
    }

    private static boolean isLakeRimBreachedByLowerValley(
        Island island,
        Drainage drainage,
        Drainage.ValleyCarverGrid carvers,
        java.util.Set<RiverReach> attachedReaches,
        LakeBasins.Basin basin,
        int lakeWater
    ) {
        LakeBasins.Shape shape = basin.shape();
        double waterCeiling = lakeWater - 1.0;
        if (!drainage.hasLowerCarverNear(carvers, attachedReaches, shape.x(), shape.z(), shape.reach(), waterCeiling)) {
            return false;
        }
        double[] rings = {0.90, 1.08, 1.24};
        boolean isLarge = basin.tier() == LakeBasins.Tier.MAJOR || basin.tier() == LakeBasins.Tier.REGIONAL;
        int breached = 0;
        double maxDrop = 0.0;
        for (int a = 0; a < 20; a++) {
            double ang = a * (Math.PI * 2.0 / 20.0);
            double ca = Math.cos(ang);
            double sa = Math.sin(ang);
            for (double rf : rings) {
                double u = ca * rf * shape.major();
                double v = sa * rf * shape.minor();
                double px = shape.x() + (u * shape.cos() - v * shape.sin());
                double pz = shape.z() + (u * shape.sin() + v * shape.cos());
                if (shape.radiusAt(px, pz) > 1.24 || !drainage.hasLowerCarverNear(carvers, attachedReaches, px, pz, 0.0, waterCeiling)) {
                    continue;
                }
                double raw = island.height(px, pz);
                double carved = drainage.lowerValleySurface(carvers, attachedReaches, px, pz, raw, waterCeiling);
                if (!Double.isNaN(carved) && carved < lakeWater - 1.5) {
                    breached++;
                    double drop = lakeWater - carved;
                    if (drop > maxDrop) {
                        maxDrop = drop;
                    }
                    if (!isLarge || (breached >= 2 && maxDrop >= 3.0)) {
                        return true;
                    }
                }
            }
        }
        return isLarge ? (breached >= 2 && maxDrop >= 3.0) : (breached >= 1 && maxDrop >= 1.5);
    }

    private static void joinCrossingCourses(RiverNetwork.Course[] courses, double margin) {
        List<RiverNetwork.Course> occupied = new ArrayList<>();

        for (RiverNetwork.Course course : courses) {
            if (course != null) {
                occupied.add(course);
            }
        }

        occupied.sort(Comparator.comparingDouble(course -> course.reach.minX - course.maximumWidth()));

        for (int i = 0; i < occupied.size(); i++) {
            RiverNetwork.Course a = occupied.get(i);

            for (int j = i + 1; j < occupied.size(); j++) {
                RiverNetwork.Course b = occupied.get(j);
                if (b.reach.minX - b.maximumWidth() > a.reach.maxX + a.maximumWidth()) {
                    break;
                }

                double span = a.maximumWidth() + b.maximumWidth();
                if (!(a.reach.maxZ + span < b.reach.minZ) && !(b.reach.maxZ + span < a.reach.minZ)) {
                    linkOverlap(a, b, margin);
                    linkOverlap(b, a, margin);
                }
            }
        }
    }

    private static void linkOverlap(RiverNetwork.Course a, RiverNetwork.Course b, double margin) {
        double landTolerance = margin * 0.22;
        double shell = b.reach.overlapRadius(landTolerance);

        for (int i = 0; i < a.stations.length; i++) {
            double u = a.parameter(i);
            if (!(a.reach.tunnel(u) > 0.45)) {
                double x = a.x[i];
                double z = a.z[i];
                double search = a.widths[i] * 1.32 + b.maximumWidth() + margin;
                if (!(x + search < b.reach.minX) && !(x - search > b.reach.maxX) && !(z + search < b.reach.minZ) && !(z - search > b.reach.maxZ)) {
                    double dx = a.reach.directionX(u);
                    double dz = a.reach.directionZ(u);
                    double factor = (a.widths[i] * 1.32 + landTolerance) / Math.max(1.0E-8, Math.hypot(dx, dz));
                    int previous = -1;

                    for (int across = -4; across <= 4; across++) {
                        double mx = x - dz * factor * across / 4.0;
                        double mz = z + dx * factor * across / 4.0;
                        if (!(mx + shell < b.reach.minX) && !(mx - shell > b.reach.maxX) && !(mz + shell < b.reach.minZ) && !(mz - shell > b.reach.maxZ)) {
                            double v = b.reach.project(mx, mz);
                            if (b.reach.coversStation(v, mx, mz) && !(b.reach.tunnel(v) > 0.45)) {
                                double width = b.reach.width(v) * 1.32 + landTolerance;
                                if (!(b.reach.distanceSquared(mx, mz, v) > width * width)) {
                                    int index = b.closest(v);
                                    if (index != previous) {
                                        connect(a.stations[i], b.stations[index], 0.0, 0.0);
                                        previous = index;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static RiverNetwork.Course survey(
        RiverReach reach, Island island, double scale, double maximumGrade, TerrainSettings settings, List<RiverNetwork.Station> all
    ) {
        double chord = Math.hypot(reach.x(1.0) - reach.x(reach.start()), reach.z(1.0) - reach.z(reach.start()));
        boolean narrowV4 = settings.isV4OrLater() && reach.width(0.5) * scale < 16.0;
        int count = narrowV4
            ? Math.clamp((int)Math.ceil(chord * scale / 6.0), 10, 240)
            : Math.clamp((int)Math.ceil(chord * scale / 10.0), 8, 160);
        RiverNetwork.Station[] stations = new RiverNetwork.Station[count + 1];
        double[] x = new double[count + 1];
        double[] z = new double[count + 1];
        double[] widths = new double[count + 1];
        double[] center = new double[count + 1];
        double beforeGrade = 0.0;
        WaterfallSettings falls = settings.waterfallSettings();
        boolean explicitFalls = settings.waterfalls().isPresent();
        double fall = reach.waterfallSite();

        for (int i = 0; i <= count; i++) {
            double t = TerrainNoise.lerp(reach.start(), 1.0, (double)i / count);
            x[i] = reach.x(t);
            z[i] = reach.z(t);
            double width = reach.width(t);
            widths[i] = width;
            double wx = island.originX + x[i];
            double wz = island.originZ + z[i];
            double dx = reach.directionX(t);
            double dz = reach.directionZ(t);
            double normal = 1.0 / Math.max(1.0E-8, Math.hypot(dx, dz));
            center[i] = island.height(wx, wz);
            double banks = center[i];

            double acrossStart = narrowV4 ? -1.56 : -1.32;
            double acrossEnd = narrowV4 ? 1.57 : 1.33;
            double acrossStep = narrowV4 ? 0.31 : 0.33;
            for (double across = acrossStart; across <= acrossEnd; across += acrossStep) {
                double bx = wx - dz * normal * across * width;
                double bz = wz + dx * normal * across * width;
                if (Double.doubleToRawLongBits(bx) != Double.doubleToRawLongBits(wx) || Double.doubleToRawLongBits(bz) != Double.doubleToRawLongBits(wz)) {
                    banks = Math.min(banks, island.height(bx, bz));
                }
            }

            if (i == 0 && reach.isHeadwater()) {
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
                    banks = Math.min(banks, island.height(wx + rx * 1.3, wz + rz * 1.3));
                }
            }

            double dryHeight = Math.max(0.0, banks - 63.0 - 2.0);
            double cap = 63.0 + dryHeight * TerrainNoise.smoother(0.0, 12.0, dryHeight);
            stations[i] = new RiverNetwork.Station(cap);
            all.add(stations[i]);
            double wide = TerrainNoise.smoother(14.0, 72.0, width * scale);
            double grade = Math.min(maximumGrade, TerrainNoise.lerp(0.3, 0.075, wide));
            grade *= TerrainNoise.lerp(0.42, 0.85, TerrainNoise.smoother(79.0, 218.0, cap));
            double underground = Math.max(reach.tunnel(t), TerrainNoise.smoother(36.0, 48.0, center[i] - reach.water(t)));
            grade = TerrainNoise.lerp(grade, Math.min(grade, 0.045), underground);
            if (i > 0) {
                double distance = Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]) * scale;
                double from = TerrainNoise.lerp(reach.start(), 1.0, (double)(i - 1) / count);
                boolean v2Falls = settings.isV2OrLater();
                double maxHalfWidth = v2Falls ? falls.maxAllowedHalfWidthBlocks(explicitFalls) : (explicitFalls ? Math.max(24.0, falls.width()) : 24.0);
                boolean cascade = underground < 0.25 && fall > from && fall <= t && width * scale <= maxHalfWidth;
                double drop = distance * Math.min(beforeGrade, grade);
                if (cascade) {
                    drop = Math.max(drop, falls.surveyDropLimit(reach.proposedFallDrop(), explicitFalls, v2Falls));
                }

                connect(stations[i - 1], stations[i], 0.0, drop);
            }

            beforeGrade = grade;
        }

        return new RiverNetwork.Course(reach, stations, x, z, widths, center, Math.max(reach.startWidth, reach.endWidth) * 1.32);
    }

    private static LakeBasins.Basin align(LakeBasins.Basin basin, Island island, RiverNetwork.Course[] courses, LakeBasins survey, double margin) {
        double closest = Double.POSITIVE_INFINITY;
        double targetX = 0.0;
        double targetZ = 0.0;
        LakeBasins.Shape shape = basin.shape();

        for (RiverNetwork.Course course : courses) {
            if (course != null && near(course, island, shape, margin)) {
                for (int i = 0; i < course.stations.length; i++) {
                    double x = island.originX + course.x[i];
                    double z = island.originZ + course.z[i];
                    double radius = shape.radiusAt(x, z);
                    if (radius <= 0.93) {
                        return basin;
                    }

                    if (radius < closest && Math.abs(course.center[i] - basin.water()) < basin.excavationLimit()) {
                        closest = radius;
                        targetX = x;
                        targetZ = z;
                    }
                }
            }
        }

        return closest < 1.26 ? survey.shiftToRiver(island, basin, targetX, targetZ) : basin;
    }

    private static boolean near(RiverNetwork.Course course, Island island, LakeBasins.Shape shape, double margin) {
        RiverReach reach = course.reach;
        double x = shape.x() - island.originX;
        double z = shape.z() - island.originZ;
        double radius = shape.reach() + Math.max(reach.startWidth, reach.endWidth) + margin;
        return x + radius >= reach.minX && x - radius <= reach.maxX && z + radius >= reach.minZ && z - radius <= reach.maxZ;
    }

    private static void attachLake(RiverNetwork.Course course, Island island, LakeBasins.Basin basin, RiverNetwork.Station lake, double margin) {
        LakeBasins.Shape shape = basin.shape();
        double peak = shape.major() * (1.1 + 0.4 * shape.bays());

        for (int i = 0; i < course.stations.length; i++) {
            double x = island.originX + course.x[i];
            double z = island.originZ + course.z[i];
            double reach = peak + course.widths[i] + margin;
            if (!(Math.abs(x - shape.x()) > reach) && !(Math.abs(z - shape.z()) > reach)) {
                double t = course.parameter(i);
                if (!(course.reach.tunnel(t) > 0.45) || !(course.center[i] - basin.water() > basin.excavationLimit())) {
                    double dx = course.reach.directionX(t);
                    double dz = course.reach.directionZ(t);
                    double normal = 1.0 / Math.max(1.0E-8, Math.hypot(dx, dz));
                    double width = course.widths[i] * 1.07 + margin;
                    double centerRadius = shape.radiusAt(x, z);
                    double radius = centerRadius;
                    // Sample densely enough across ultra-wide rivers (up to 500 blocks) so smaller lakes
                    // cannot fall between lateral rays and end up suspended above a wide river channel.
                    int lateralSteps = Math.clamp((int)Math.ceil(width / Math.max(10.0, shape.minor() * 0.45)), 2, 16);
                    for (int side = -lateralSteps; side <= lateralSteps; side++) {
                        if (side != 0) {
                            double offset = side * (width / lateralSteps);
                            radius = Math.min(radius, shape.radiusAt(x - dz * normal * offset, z + dx * normal * offset));
                        }
                    }

                    if (!(radius > 1.0 + margin / Math.max(9.0, shape.minor()))) {
                        RiverNetwork.Station station = course.stations[i];
                        if (centerRadius <= 1.0 && station.level > 63.0) {
                            station.level = Math.max(station.level, basin.water());
                        }

                        station.lake = true;
                        connect(station, lake, 0.0, 0.0);
                    }
                }
            }
        }
    }

    private static void settle(List<RiverNetwork.Station> stations) {
        PriorityQueue<RiverNetwork.Head> pending = new PriorityQueue<>(Comparator.comparingDouble(RiverNetwork.Head::level));

        for (RiverNetwork.Station station : stations) {
            pending.add(new RiverNetwork.Head(station, station.level));
        }

        while (!pending.isEmpty()) {
            RiverNetwork.Head head = pending.remove();
            if (head.level == head.station.level) {
                for (RiverNetwork.Link link : head.station.links) {
                    double limit = head.level + link.drop;
                    if (!(limit >= link.to.level)) {
                        link.to.level = limit;
                        pending.add(new RiverNetwork.Head(link.to, limit));
                    }
                }
            }
        }
    }

    private static void connect(RiverNetwork.Station from, RiverNetwork.Station to, double downstream, double upstream) {
        from.links.add(new RiverNetwork.Link(to, downstream));
        to.links.add(new RiverNetwork.Link(from, upstream));
    }

    private record Course(RiverReach reach, RiverNetwork.Station[] stations, double[] x, double[] z, double[] widths, double[] center, double maximumWidth) {
        RiverNetwork.Station first() {
            return this.stations[0];
        }

        RiverNetwork.Station last() {
            return this.stations[this.stations.length - 1];
        }

        double parameter(int index) {
            return TerrainNoise.lerp(this.reach.start(), 1.0, (double)index / (this.stations.length - 1));
        }

        int closest(double t) {
            int index = (int)Math.round((t - this.reach.start()) / (1.0 - this.reach.start()) * (this.stations.length - 1));
            return Math.clamp(index, 0, this.stations.length - 1);
        }
    }

    private record Head(RiverNetwork.Station station, double level) {
    }

    private record Link(RiverNetwork.Station to, double drop) {
    }

    private static final class Station {
        private final List<RiverNetwork.Link> links = new ArrayList<>(3);
        private double level;
        private boolean lake;

        private Station(double level) {
            this.level = level;
        }
    }
}
