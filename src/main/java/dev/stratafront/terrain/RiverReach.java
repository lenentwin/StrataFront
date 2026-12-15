package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** A cubic centerline and a monotone downhill water profile between two drainage nodes. */
final class RiverReach {
    private static final int CURVE_SAMPLES = 6;
    private static final double SAMPLE_STEP = 1.0 / CURVE_SAMPLES;

    final double x;
    final double z;
    final double minX;
    final double maxX;
    final double minZ;
    final double maxZ;
    final double startWidth;
    final double endWidth;
    final double inverseWidthSquared;
    private final double ax;
    private final double bx;
    private final double cx;
    private final double az;
    private final double bz;
    private final double cz;
    private final double[] polylineX = new double[CURVE_SAMPLES + 1];
    private final double[] polylineZ = new double[CURVE_SAMPLES + 1];
    private final double oneBlock;
    private final double slotWidth;
    private final double poolDepth;
    private final double poolRadius;
    private final double minimumFall;
    private final double caveWidth;
    private final double coverRequired;
    private final double vaultHeight;
    private final double scale;
    private final double normalX, normalZ, waveAmplitude, phase, beat, overtone;
    private final boolean source;
    private final RiverProfile profile;
    private boolean waterfall;
    private double start;
    private double[] surface;
    private double[] bore;
    private boolean springPool;
    private int fallStation = -1;
    final double flow;
    // Assigned once after the network solves the downstream water levels.
    RiverDelta delta;

    RiverReach(double x, double z, double endX, double endZ, double startX, double startZ, double endTangentX,
               double endTangentZ, double startWidth, double endWidth,
               boolean source, Island island, TerrainSettings settings, double scale, double flow, long reachSeed,
               double outlet, double outletBed, double depth, double sinuosity, double headCeiling) {
        this.x = x;
        this.z = z;
        double dx = endX - x;
        double dz = endZ - z;
        double length = Math.hypot(dx, dz);
        normalX = -dz / Math.max(1e-8, length);
        normalZ = dx / Math.max(1e-8, length);
        double drop = Math.max(0, island.height(island.originX + x, island.originZ + z) - outlet);
        double grade = drop / Math.max(9, length * scale);
        double meander = lerp(0.30, 1, 1 - smoother(0.032, 0.27, grade));
        double resistance = island.resistance(island.originX + (x + endX) * 0.5, (int) outlet,
            island.originZ + (z + endZ) * 0.5, scale);
        double grain = noise(island.seed + 621, x, z, 510);
        waveAmplitude = Math.min(length * 0.42, sinuosity * length * (0.13 + 0.08 * grain)
            * meander * lerp(1, 0.68, resistance));
        phase = 2 * Math.PI * unit(mix(reachSeed + 631)) + 1.45 * grain;
        beat = 2 * Math.PI * lerp(0.43, 0.89, unit(mix(reachSeed + 633)));
        overtone = signed(mix(reachSeed + 637)) * 0.31;
        cx = startX;
        cz = startZ;
        bx = 3 * dx - 2 * startX - endTangentX;
        bz = 3 * dz - 2 * startZ - endTangentZ;
        ax = startX + endTangentX - 2 * dx;
        az = startZ + endTangentZ - 2 * dz;
        // A cubic lies inside the hull of its four Bézier control points.
        minX = Math.min(Math.min(x, endX), Math.min(x + cx / 3, endX - endTangentX / 3)) - Math.abs(waveAmplitude * normalX);
        maxX = Math.max(Math.max(x, endX), Math.max(x + cx / 3, endX - endTangentX / 3)) + Math.abs(waveAmplitude * normalX);
        minZ = Math.min(Math.min(z, endZ), Math.min(z + cz / 3, endZ - endTangentZ / 3)) - Math.abs(waveAmplitude * normalZ);
        maxZ = Math.max(Math.max(z, endZ), Math.max(z + cz / 3, endZ - endTangentZ / 3)) + Math.abs(waveAmplitude * normalZ);
        for (int i = 0; i <= CURVE_SAMPLES; i++) {
            double param = i * SAMPLE_STEP;
            polylineX[i] = x(param);
            polylineZ[i] = z(param);
        }

        this.startWidth = startWidth;
        this.endWidth = endWidth;
        this.source = source;
        this.flow = flow;
        oneBlock = 1 / Math.max(12, length * scale);
        this.scale = scale;
        var falls = settings.waterfallSettings();
        slotWidth = falls.width() * 0.5 / scale;
        poolDepth = settings.waterfalls().isPresent() ? falls.poolDepth() / 5.2 : falls.poolDepth();
        minimumFall = settings.waterfalls().isPresent() ? falls.minimumDrop() : 2;
        poolRadius = falls.poolRadius();
        caveWidth = clamp(settings.option(CAVE_RIVER_WIDTH), 0, 260);
        coverRequired = clamp(settings.option(CAVE_RIVER_ROOF), 3, 140);
        vaultHeight = clamp(settings.option(CAVE_RIVER_AIR), 3, 72);
        double gradeShape = signed(mix(reachSeed + 47)) * clamp(settings.natural().riverGradeVariation(), 0, 3) * 0.17;
        profile = RiverProfile.survey(this, island, settings, reachSeed, scale, outlet, outletBed, depth, source, gradeShape, headCeiling);
        waterfall = profile != null && profile.lip() >= 0;
        double bound = Math.max(Math.max(startWidth, endWidth) * Drainage.WIDTH_MARGIN, Drainage.MIN_WATER_BLEND / scale);
        inverseWidthSquared = 1 / (bound * bound);
    }

    double start() {
        return start;
    }

    boolean isHeadwater() {
        return source || start > 0;
    }

    boolean coversStation(double t, double x, double z) {
        if (t > start + 1e-7 && t < 1 - 1e-7) return true;
        if (t <= start + 1e-7 && (source || start > 0)) return true;
        double along = (x - x(t)) * directionX(t) + (z - z(t)) * directionZ(t);
        return t < 0.5 ? along >= 0 : along <= 0;
    }

    double limitLength(double available, double scale) {
        final int samples = 24;
        double distance = 0;
        double previousX = x(1);
        double previousZ = z(1);
        for (int i = samples - 1; i >= 0; i--) {
            double t = (double) i / samples;
            double px = x(t);
            double pz = z(t);
            double piece = Math.hypot(previousX - px, previousZ - pz) * scale;
            if (distance + piece > available) {
                start = Math.min(Math.nextDown(1.0), t + (1 - (available - distance) / piece) / samples);
                if (waterfall && profile.lip() <= start + 3 * oneBlock) waterfall = false;
                return available;
            }
            previousX = px;
            previousZ = pz;
            distance += piece;
        }
        return distance;
    }

    double approxLengthBlocks() {
        return arcLengthBlocks(start, 1.0);
    }

    double arcLengthBlocks(double fromT, double toT) {
        double a = clamp(fromT, start, 1.0);
        double b = clamp(toT, start, 1.0);
        if (b <= a) return 0.0;
        final int samples = 16;
        double distance = 0.0;
        double prevX = x(a);
        double prevZ = z(a);
        for (int i = 1; i <= samples; i++) {
            double t = lerp(a, b, (double) i / samples);
            double px = x(t);
            double pz = z(t);
            distance += Math.hypot(px - prevX, pz - prevZ) * scale;
            prevX = px;
            prevZ = pz;
        }
        return distance;
    }

    boolean routed() {
        return profile != null;
    }

    void setSurface(double[] levels, byte[] anchored, double[] cover) {
        surface = levels;
        if (waterfall) {
            double lip = profile.lip();
            double at = surfaceIndex(lip);
            int i = Math.max(0, Math.min(levels.length - 2, (int) Math.ceil(at) - 1));
            if (anchored[i] != 0 || anchored[i + 1] != 0 || levels[i] - levels[i + 1] < minimumFall
                || cover[i] - levels[i] > 32 || cover[i + 1] - levels[i + 1] > 32) {
                waterfall = false;
            } else {
                fallStation = i;
            }
        }
        if (!profile.caves) {
            boolean anyMountain = false;
            for (int i = 0; i < levels.length; i++) {
                if (cover[i] - levels[i] > 36) {
                    anyMountain = true;
                    break;
                }
            }
            if (!anyMountain) return;
        }
        bore = new double[levels.length];
        // Re-evaluate the roof with the finished axial head across ALL stations (including endpoints)
        // so consecutive underground reaches stay continuous and >50-block mountains are never sliced.
        double corridor = Math.max(18, caveWidth * 0.95);
        for (int i = 0; i < bore.length; i++) {
            double overburden = cover[i] - levels[i];
            if (anchored[i] != 0 && overburden <= 48) continue;
            double t = lerp(start, 1, (double) i / (bore.length - 1));
            double forced = smoother(36, 48, overburden);
            double clearance = overburden - vaultHeight;
            double resurveyed = (1 - smooth(corridor, corridor + 24, width(t) * scale))
                * smoother(coverRequired, coverRequired + 10, clearance)
                * smoother(TerrainEngine.SEA_LEVEL, TerrainEngine.SEA_LEVEL + 2, levels[i]);
            bore[i] = Math.max(forced, Math.max(resurveyed, profile.tunnel(t)));
            if (source && start == 0 && i < bore.length * 0.38 && bore[i] > 0.25) springPool = true;
        }
        for (int i = 1; i < bore.length - 1; i++) {
            if (cover[i] - levels[i] > coverRequired + vaultHeight * 0.6) {
                bore[i] = Math.max(bore[i], Math.min(bore[i - 1], bore[i + 1]) * 0.92);
            }
        }
    }

    private double surfaceIndex(double t) {
        return clamp((t - start) / (1 - start), 0, 1) * (surface.length - 1);
    }

    double water(double t) {
        if (surface == null) return profile.water(t, waterfall);
        double station = surfaceIndex(t);
        int i = Math.min(surface.length - 2, (int) station);
        double u = station - i;
        if (waterfall && i == fallStation) {
            double lip = surfaceIndex(profile.lip()) - i;
            double run = Math.min(0.28, 0.85 * oneBlock * surface.length);
            u = smooth(Math.max(0, lip - run), Math.min(1, lip + run), u);
        }
        return lerp(surface[i], surface[i + 1], u);
    }

    double bed(double t) {
        if (surface == null) return profile.bed(t, waterfall);
        double depth = profile.water(t, waterfall) - profile.bed(t, waterfall);
        return water(t) - Math.max(1.35, depth) - 2 * springPool(t);
    }

    double tunnel(double t) {
        if (bore == null) return surface == null ? profile.tunnel(t) : 0;
        double at = surfaceIndex(t);
        int i = Math.min(bore.length - 2, (int) at);
        return lerp(bore[i], bore[i + 1], at - i);
    }

    double proposedFallDrop() {
        return profile.drop();
    }

    double waterfallSite() {
        return waterfall ? profile.lip() : -1;
    }

    void convertToRapids() {
        waterfall = false;
    }

    double width(double t) {
        double width = lerp(startWidth, endWidth, t);
        if (waterfall) {
            double constriction = 1 - smooth(2 * oneBlock, Math.min(0.17, 15 * oneBlock), Math.abs(t - profile.lip()));
            width = lerp(width, Math.min(slotWidth, width * 0.84), constriction);
            width *= 1 + 0.13 * plunge(t);
        }
        if (start > 0) return width * lerp(0.10, 1, smooth(start, start + Math.min(0.23, (1 - start) * 0.82), t));
        return source ? width * Math.min(1, lerp(0.54, 1, smooth(0, 0.23, t)) + 0.30 * springPool(t)) : width;
    }

    private double springPool(double t) {
        return springPool ? 1 - smoother(0.05, 0.18, t) : 0;
    }

    double bankBend(double t, double width, double directionX, double directionZ) {
        double speed = Math.max(1.0e-6, Math.hypot(directionX, directionZ));
        double acceleration = waveAcceleration(t);
        double curvature = (directionX * (6 * az * t + 2 * bz + normalZ * acceleration)
            - directionZ * (6 * ax * t + 2 * bx + normalX * acceleration))
            / (speed * speed * speed);
        double junction = smooth(0, 0.15, t) * (1 - smooth(0.86, 1, t));
        return clamp(curvature * width, -0.75, 0.75) * junction;
    }

    double plunge(double t) {
        if (!waterfall) return 0;
        double pool = profile.lip() + Math.min(0.12, poolRadius * 0.62 * oneBlock);
        return (1 - smooth(2 * oneBlock, Math.min(0.35, poolRadius * oneBlock), Math.abs(t - pool))) * poolDepth;
    }

    double curtainDrop(double t, double distance) {
        if (!waterfall || distance > 0.74) return 0;
        double lip = profile.lip();
        double edge = smooth(lip - 2.8 * oneBlock, lip - 1.3 * oneBlock, t)
            * (1 - smooth(lip - 0.30 * oneBlock, lip + 0.55 * oneBlock, t));
        double drop = fallStation < 0 ? profile.drop() : surface[fallStation] - surface[fallStation + 1];
        return Math.max(0, Math.min(water(t) - bed(t) - 0.9, drop * edge
            * (1 - smooth(0.39, 0.74, distance))));
    }

    double lowerBound(double px, double pz) {
        double dx = Math.max(0, Math.max(minX - px, px - maxX));
        double dz = Math.max(0, Math.max(minZ - pz, pz - maxZ));
        return (dx * dx + dz * dz) * inverseWidthSquared;
    }

    double project(double px, double pz) {
        double closest = Double.POSITIVE_INFINITY;
        double t = 0;
        for (int i = 0; i < CURVE_SAMPLES; i++) {
            double offsetX = px - polylineX[i];
            double offsetZ = pz - polylineZ[i];
            double dx = polylineX[i + 1] - polylineX[i];
            double dz = polylineZ[i + 1] - polylineZ[i];
            double projection = clamp((offsetX * dx + offsetZ * dz) / Math.max(1e-12, dx * dx + dz * dz), 0, 1);
            double u = offsetX - projection * dx;
            double v = offsetZ - projection * dz;
            double error = u * u + v * v;
            if (error < closest) {
                closest = error;
                t = (i + projection) * SAMPLE_STEP;
            }
        }
        t = Math.max(start, t);

        for (int iteration = 0; iteration < 4; iteration++) {
            double offsetX = x(t) - px;
            double offsetZ = z(t) - pz;
            double directionX = directionX(t);
            double directionZ = directionZ(t);
            double gradient = offsetX * directionX + offsetZ * directionZ;
            double acceleration = waveAcceleration(t);
            double curvature = directionX * directionX + directionZ * directionZ
                + offsetX * (6 * ax * t + 2 * bx + normalX * acceleration)
                + offsetZ * (6 * az * t + 2 * bz + normalZ * acceleration);
            if (curvature <= 0) {
                break;
            }
            double candidate = clamp(t - gradient / curvature, start, 1);
            if (Math.abs(candidate - t) < 1e-10) break;
            if (distanceSquared(px, pz, candidate) > offsetX * offsetX + offsetZ * offsetZ) {
                break;
            }
            t = candidate;
        }
        return t;
    }

    double x(double t) {
        return ((ax * t + bx) * t + cx) * t + x + normalX * wave(t);
    }

    double z(double t) {
        return ((az * t + bz) * t + cz) * t + z + normalZ * wave(t);
    }

    double directionX(double t) {
        return (3 * ax * t + 2 * bx) * t + cx + normalX * waveVelocity(t);
    }

    double directionZ(double t) {
        return (3 * az * t + 2 * bz) * t + cz + normalZ * waveVelocity(t);
    }

    // The bell envelope has zero value and zero tangent at a confluence.
    // Basin noise chooses wavelength and displacement; each reach adds a seeded second harmonic.
    private double wave(double t) {
        if (waveAmplitude == 0) return 0;
        double u = t * (1 - t);
        return 16 * waveAmplitude * u * u * oscillation(t);
    }

    private double waveVelocity(double t) {
        if (waveAmplitude == 0) return 0;
        double u = t * (1 - t);
        return 16 * waveAmplitude * (2 * u * (1 - 2 * t) * oscillation(t) + u * u * oscillationVelocity(t));
    }

    private double waveAcceleration(double t) {
        if (waveAmplitude == 0) return 0;
        double u = t * (1 - t);
        double du = 1 - 2 * t;
        double angle = phase + beat * t;
        double secondAngle = phase * 0.67 + beat * t * 1.83;
        double acceleration = -beat * beat * (0.69 * Math.sin(angle) + overtone * 1.83 * 1.83 * Math.sin(secondAngle));
        return 16 * waveAmplitude * ((2 * du * du - 4 * u) * oscillation(t)
            + 4 * u * du * oscillationVelocity(t) + u * u * acceleration);
    }

    private double oscillation(double t) {
        return 0.69 * Math.sin(phase + beat * t) + overtone * Math.sin(phase * 0.67 + beat * t * 1.83);
    }

    private double oscillationVelocity(double t) {
        return beat * (0.69 * Math.cos(phase + beat * t) + 1.83 * overtone * Math.cos(phase * 0.67 + beat * t * 1.83));
    }

    double distanceSquared(double px, double pz, double t) {
        double dx = px - x(t);
        double dz = pz - z(t);
        return dx * dx + dz * dz;
    }
}
