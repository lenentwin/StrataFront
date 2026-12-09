package dev.stratafront.world;

import dev.stratafront.terrain.BoatHydrology;
import dev.stratafront.terrain.BoatHydrology.ColumnWater;
import dev.stratafront.terrain.BoatHydrology.WaterEnvelope;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SlopedRiverBoatPhysicsTest {
    private static final double BOAT_WIDTH = 1.375;
    private static final double BOAT_HEIGHT = 0.5625;

    /**
     * Simulates StrataFront's exact 8-level sloped river surface along +X:
     * continuous hydraulic head H(x) = baseY + slope * x, quantized into Minecraft water levels 0..7
     * (amount 8..1, surface = floor(H) + amount / 9.0) exactly as in ColumnBlocks.slopedRiverCap().
     */
    private static double slopedRiverColumnSurface(double x, double baseY, double slope) {
        double head = baseY + slope * x;
        int blockY = (int) Math.floor(head + 1.0e-8);
        double frac = Math.clamp(head - blockY, 0.0, 0.999999);
        int step = Math.clamp((int) Math.floor((1.0 - frac) * 8.0), 0, 7);
        int amount = 8 - step;
        return BoatHydrology.exactSurfaceY(blockY, amount);
    }

    private static WaterEnvelope sampleSlopedRiver(double boatX, double boatY, double baseY, double slope,
                                                   boolean customWater, boolean wasInWater) {
        double minX = boatX - BOAT_WIDTH * 0.5;
        double maxX = boatX + BOAT_WIDTH * 0.5;
        int x0 = (int) Math.floor(minX);
        int x1 = (int) Math.floor(maxX - 1.0e-7);
        List<ColumnWater> cols = new ArrayList<>();
        for (int bx = x0; bx <= x1; bx++) {
            double ox = Math.min(maxX, bx + 1.0) - Math.max(minX, bx);
            double surf = slopedRiverColumnSurface(bx + 0.5, baseY, slope);
            cols.add(new ColumnWater(ox * BOAT_WIDTH, surf, customWater, false, false));
        }
        return BoatHydrology.aggregate(cols, boatY, boatY + BOAT_HEIGHT, wasInWater);
    }

    @Test
    void boatMaintainsExactBuoyancyAcrossAllEightWaterLevelsIncludingStatic() {
        for (int amount = 1; amount <= 8; amount++) {
            double expectedSurface = BoatHydrology.exactSurfaceY(64, amount);
            assertEquals(64.0 + amount / 9.0, expectedSurface, 1.0e-9);

            double eqY = BoatHydrology.equilibriumY(expectedSurface, BOAT_HEIGHT);
            WaterEnvelope env = BoatHydrology.aggregate(
                List.of(new ColumnWater(BOAT_WIDTH * BOAT_WIDTH, expectedSurface, true, false, false)),
                eqY, eqY + BOAT_HEIGHT, true);

            assertTrue(BoatHydrology.shouldFloatOnCustomRiver(env),
                "Boat must stay buoyant on custom water level amount=" + amount);
            assertEquals(expectedSurface, env.effectiveSurfaceY(), 1.0e-9);
            assertEquals(0.0,
                BoatHydrology.computeVerticalVelocity(eqY, BOAT_HEIGHT, env.effectiveSurfaceY(), 0.0),
                1.0e-9, "Resting boat at equilibrium must have zero vertical jitter for amount=" + amount);
        }
    }

    @Test
    void boatSmoothlyClimbsAndDescendsSlopedRiverAcrossIntegerYAndChunkBoundaries() {
        double slope = 0.085; // ~1 block climb every 12 blocks (steep navigable river)
        double baseY = 63.05;
        double speed = 0.30; // realistic rowing speed (blocks/tick)

        // 1. Uphill climb from x = 4 to x = 44 (crosses Y = 63->64->65->66 AND chunk borders x = 16 and x = 32)
        double boatX = 4.0;
        double startSurf = slopedRiverColumnSurface(boatX, baseY, slope);
        double boatY = BoatHydrology.equilibriumY(startSurf, BOAT_HEIGHT);
        double vy = 0.0;
        double prevY = boatY;

        for (int tick = 0; tick < 130; tick++) {
            boatX += speed;
            WaterEnvelope env = sampleSlopedRiver(boatX, boatY, baseY, slope, true, true);
            assertTrue(BoatHydrology.shouldFloatOnCustomRiver(env),
                "Boat must never sink or lose buoyancy climbing at tick=" + tick + " x=" + boatX);
            assertFalse(env.deeplySubmerged(), "Boat must not submerge while climbing at x=" + boatX);
            vy = BoatHydrology.computeVerticalVelocity(boatY, BOAT_HEIGHT, env.effectiveSurfaceY(), vy);
            boatY += vy;

            double eqY = BoatHydrology.equilibriumY(env.effectiveSurfaceY(), BOAT_HEIGHT);
            assertTrue(Math.abs(boatY - eqY) < 0.25,
                "Boat should track uphill waterline closely (lag=" + Math.abs(boatY - eqY) + " at x=" + boatX + ")");
            assertTrue(Math.abs(boatY - prevY) < 0.16,
                "Boat must not jerk vertically on uphill step (dy=" + (boatY - prevY) + ")");
            prevY = boatY;
        }
        assertTrue(boatY > BoatHydrology.equilibriumY(66.0, BOAT_HEIGHT),
            "Boat should have climbed smoothly above Y=66, ended at " + boatY);

        // 2. Downhill descent from x = 44 back to x = 4 (crossing chunk borders x = 32 and x = 16)
        for (int tick = 0; tick < 130; tick++) {
            boatX -= speed;
            WaterEnvelope env = sampleSlopedRiver(boatX, boatY, baseY, slope, true, true);
            assertTrue(BoatHydrology.shouldFloatOnCustomRiver(env),
                "Boat must stay smoothly attached descending at tick=" + tick + " x=" + boatX);
            vy = BoatHydrology.computeVerticalVelocity(boatY, BOAT_HEIGHT, env.effectiveSurfaceY(), vy);
            boatY += vy;

            double eqY = BoatHydrology.equilibriumY(env.effectiveSurfaceY(), BOAT_HEIGHT);
            assertTrue(Math.abs(boatY - eqY) < 0.25,
                "Boat should track downhill waterline closely (lag=" + Math.abs(boatY - eqY) + " at x=" + boatX + ")");
            assertTrue(Math.abs(boatY - prevY) < 0.16,
                "Boat must not bounce/snap vertically descending (dy=" + (boatY - prevY) + ")");
            prevY = boatY;
        }
        assertTrue(boatY < BoatHydrology.equilibriumY(64.0, BOAT_HEIGHT),
            "Boat should have descended smoothly back near Y=63, ended at " + boatY);
    }

    @Test
    void chunkBoundaryCrossingIsMathematicallyInvariant() {
        double slope = 0.08;
        // Place the exact same quantized water profile at interior x = 8.35 and chunk border x = 16.35
        double surfA = slopedRiverColumnSurface(8.35, 63.0, slope);
        double yA = BoatHydrology.equilibriumY(surfA, BOAT_HEIGHT);
        WaterEnvelope interior = sampleSlopedRiver(8.35, yA, 63.0, slope, true, true);

        double baseShifted = 63.0 - slope * 8.0; // identical column heights shifted +8 blocks across x = 16 chunk border
        WaterEnvelope chunkEdge = sampleSlopedRiver(16.35, yA, baseShifted, slope, true, true);

        assertTrue(BoatHydrology.shouldFloatOnCustomRiver(interior));
        assertTrue(BoatHydrology.shouldFloatOnCustomRiver(chunkEdge));
        assertEquals(interior.effectiveSurfaceY(), chunkEdge.effectiveSurfaceY(), 1.0e-12,
            "Chunk boundary x=16 must produce bit-identical effective water surface");
        assertEquals(
            BoatHydrology.computeVerticalVelocity(yA, BOAT_HEIGHT, interior.effectiveSurfaceY(), 0.02),
            BoatHydrology.computeVerticalVelocity(yA, BOAT_HEIGHT, chunkEdge.effectiveSurfaceY(), 0.02),
            1.0e-12, "Chunk boundary x=16 must produce identical vertical buoyancy velocity");
    }

    @Test
    void vanillaToCustomWaterTransitionIsContinuousAndPureVanillaStaysVanilla() {
        double oceanSurf = BoatHydrology.exactSurfaceY(63, 8);
        double eqY = BoatHydrology.equilibriumY(oceanSurf, BOAT_HEIGHT);
        WaterEnvelope pureVanilla = BoatHydrology.aggregate(
            List.of(new ColumnWater(BOAT_WIDTH * BOAT_WIDTH, oceanSurf, false, false, false)),
            eqY, eqY + BOAT_HEIGHT, true);
        assertFalse(BoatHydrology.shouldFloatOnCustomRiver(pureVanilla),
            "Pure vanilla lakes/oceans must retain 100% vanilla boat physics");

        double riverMouthSurf = BoatHydrology.exactSurfaceY(64, 1);
        double prevEff = oceanSurf;
        for (int i = 1; i <= 10; i++) {
            double fracCustom = i / 10.0;
            double totalArea = BOAT_WIDTH * BOAT_WIDTH;
            WaterEnvelope seam = BoatHydrology.aggregate(
                List.of(
                    new ColumnWater(totalArea * (1.0 - fracCustom), oceanSurf, false, false, false),
                    new ColumnWater(totalArea * fracCustom, riverMouthSurf, true, false, false)
                ),
                eqY, eqY + BOAT_HEIGHT, true);
            assertTrue(BoatHydrology.shouldFloatOnCustomRiver(seam),
                "Seam between vanilla ocean and custom river must smoothly activate adaptation");
            assertTrue(seam.effectiveSurfaceY() >= prevEff - 1.0e-9,
                "Effective surface must transition monotonically across vanilla->custom seam");
            assertTrue(seam.effectiveSurfaceY() <= riverMouthSurf + 1.0e-9);
            prevEff = seam.effectiveSurfaceY();
        }
    }

    @Test
    void waterfallsAndDeepSubmersionFallBackToVanillaBehavior() {
        double topSurf = BoatHydrology.exactSurfaceY(65, 8);
        double dropSurf = BoatHydrology.exactSurfaceY(64, 2);
        double boatY = BoatHydrology.equilibriumY(topSurf, BOAT_HEIGHT);

        WaterEnvelope falling = BoatHydrology.aggregate(
            List.of(new ColumnWater(BOAT_WIDTH * BOAT_WIDTH, topSurf, false, true, false)),
            boatY, boatY + BOAT_HEIGHT, true);
        assertTrue(falling.hasWaterfallDrop());
        assertFalse(BoatHydrology.shouldFloatOnCustomRiver(falling));

        WaterEnvelope ledge = BoatHydrology.aggregate(
            List.of(
                new ColumnWater(0.9, topSurf, true, false, false),
                new ColumnWater(0.9, dropSurf, true, false, false)
            ),
            boatY, boatY + BOAT_HEIGHT, true);
        assertTrue(ledge.hasWaterfallDrop(), "Sharp >0.65-block drop must be treated as waterfall lip");
        assertFalse(BoatHydrology.shouldFloatOnCustomRiver(ledge));

        WaterEnvelope submerged = BoatHydrology.aggregate(
            List.of(new ColumnWater(BOAT_WIDTH * BOAT_WIDTH, 70.889, true, false, true)),
            65.0, 65.0 + BOAT_HEIGHT, true);
        assertTrue(submerged.deeplySubmerged());
        assertFalse(BoatHydrology.shouldFloatOnCustomRiver(submerged));
    }
}
