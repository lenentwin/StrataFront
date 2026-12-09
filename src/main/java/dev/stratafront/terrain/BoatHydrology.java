package dev.stratafront.terrain;

/**
 * Pure-Java buoyancy and vertical tracking model for boats navigating StrataFront's 8-level custom sloped rivers
 * (including {@code STATIC} flowing levels 1..7) without touching global fluid physics.
 *
 * <p>Separated from Minecraft world classes so every buoyancy, slope ascent/descent, chunk-boundary,
 * vanilla-transition, and waterfall-fallback invariant runs directly in headless JUnit tests.
 */
public final class BoatHydrology {
    public static final double VANILLA_EQUILIBRIUM_FACTOR = 0.65;
    public static final double WATERFALL_STEP_THRESHOLD = 0.65;
    public static final double DESCENT_SKIM_TOLERANCE = 0.20;
    public static final double MAX_CLIMB_HEADROOM = 0.48;
    public static final double BOW_LEAD_WEIGHT = 0.28;
    public static final double VERTICAL_DAMPING = 0.56;
    public static final double VERTICAL_SPRING = 0.30;
    public static final double MAX_ASCENT_SPEED = 0.16;
    public static final double MAX_DESCENT_SPEED = 0.15;

    private BoatHydrology() {}

    public record ColumnWater(double overlapArea, double surfaceY, boolean customWater, boolean falling, boolean deeplySubmerged) {}

    public record WaterEnvelope(
        boolean hasCustomWater,
        boolean hasWaterfallDrop,
        boolean deeplySubmerged,
        boolean touchingSurface,
        double effectiveSurfaceY,
        double minSurfaceY,
        double maxSurfaceY,
        double totalWaterArea
    ) {
        public static final WaterEnvelope EMPTY = new WaterEnvelope(false, false, false, false, Double.NEGATIVE_INFINITY,
            Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0);
    }

    /**
     * Exact surface height for any of the 8 Minecraft water levels (amount 8 = source / level 0; amount 1..7 = level 7..1).
     */
    public static double exactSurfaceY(int blockY, int fluidAmount) {
        int clamped = Math.clamp(fluidAmount, 1, 8);
        return blockY + clamped / 9.0;
    }

    public static WaterEnvelope aggregate(Iterable<ColumnWater> columns, double bbMinY, double bbMaxY, boolean wasInWater) {
        boolean hasCustom = false;
        boolean hasFalling = false;
        boolean deeplySubmerged = false;
        double weightedSum = 0.0;
        double totalArea = 0.0;
        double minSurf = Double.POSITIVE_INFINITY;
        double maxSurf = Double.NEGATIVE_INFINITY;

        for (ColumnWater c : columns) {
            if (c.overlapArea() <= 1.0e-6) continue;
            weightedSum += c.surfaceY() * c.overlapArea();
            totalArea += c.overlapArea();
            if (c.surfaceY() < minSurf) minSurf = c.surfaceY();
            if (c.surfaceY() > maxSurf) maxSurf = c.surfaceY();
            if (c.customWater()) hasCustom = true;
            if (c.falling()) hasFalling = true;
            if (c.deeplySubmerged()) deeplySubmerged = true;
        }
        return summarize(hasCustom, hasFalling, deeplySubmerged, weightedSum, totalArea, minSurf, maxSurf,
            bbMinY, bbMaxY, wasInWater);
    }

    public static WaterEnvelope summarize(boolean hasCustom, boolean hasFalling, boolean deeplySubmerged,
                                          double weightedSum, double totalArea, double minSurf, double maxSurf,
                                          double bbMinY, double bbMaxY, boolean wasInWater) {
        if (totalArea <= 1.0e-6) return WaterEnvelope.EMPTY;

        double avgSurf = weightedSum / totalArea;
        double span = maxSurf - minSurf;
        boolean hasWaterfallDrop = hasFalling || span > WATERFALL_STEP_THRESHOLD;

        // Smooth area-weighted surface with gentle bow-lead blend on sloped ramps so the hull climbs ahead of steps.
        double effectiveSurfaceY = span > 0.02
            ? avgSurf * (1.0 - BOW_LEAD_WEIGHT) + maxSurf * BOW_LEAD_WEIGHT
            : avgSurf;

        boolean submergedBySurface = deeplySubmerged || effectiveSurfaceY > bbMaxY + MAX_CLIMB_HEADROOM;
        double lowerReach = wasInWater ? DESCENT_SKIM_TOLERANCE : 0.02;
        boolean touching = !submergedBySurface && (maxSurf > bbMinY || effectiveSurfaceY >= bbMinY - lowerReach);

        return new WaterEnvelope(hasCustom, hasWaterfallDrop, submergedBySurface, touching,
            effectiveSurfaceY, minSurf, maxSurf, totalArea);
    }

    /**
     * Returns true strictly when the boat is riding StrataFront's custom river/static water (or a seam with vanilla
     * water) and is neither plunging over a waterfall nor deeply submerged.
     */
    public static boolean shouldFloatOnCustomRiver(WaterEnvelope env) {
        return env != null
            && env.hasCustomWater()
            && !env.hasWaterfallDrop()
            && !env.deeplySubmerged()
            && env.touchingSurface();
    }

    /**
     * Critically-damped vertical tracking matching vanilla's resting waterline
     * ({@code effectiveSurfaceY - 0.65 * bbHeight}) while climbing and descending sloped rivers smoothly.
     */
    public static double computeVerticalVelocity(double boatY, double bbHeight, double effectiveSurfaceY, double currentVy) {
        double targetY = effectiveSurfaceY - VANILLA_EQUILIBRIUM_FACTOR * bbHeight;
        double error = targetY - boatY;
        double nextVy = currentVy * VERTICAL_DAMPING + error * VERTICAL_SPRING;
        return Math.clamp(nextVy, -MAX_DESCENT_SPEED, MAX_ASCENT_SPEED);
    }

    public static double equilibriumY(double effectiveSurfaceY, double bbHeight) {
        return effectiveSurfaceY - VANILLA_EQUILIBRIUM_FACTOR * bbHeight;
    }
}
