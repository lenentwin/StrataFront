package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RockStrata;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Deterministic, chunk-seamless iconic coastal rock formations spawned exclusively offshore
 * beneath dramatic >= 30 block coastal cliff drops (SEA_CLIFFS & WHITE_CLIFFS):
 * 1. Etretat Sea Arch ("Арка Этрета") — massive carved sea arch jutting from the cliff into the surf.
 * 2. Sail Rock ("Скала Парус") — tall, thin blade-like fin rock with a wave-cut opening near its base.
 * 3. Twelve Apostles ("Двенадцать Апостолов") — clustered vertical layered sea stacks with ledges.
 */
public final class CoastalCliffDecorator {
    private static final int SNAP_MAX = 36;
    private static final int OFFSHORE_SHIFT = 13;
    private static final int SAIL_DISTANCE = 18 + OFFSHORE_SHIFT;
    // Include the snap, farthest stack centre (41 seaward, 26 lateral) and its radius.
    private static final int REACH = SNAP_MAX + 64;
    private static final int SEA = TerrainEngine.SEA_LEVEL;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final int CELL_CACHE_SIZE = 2048;
    private static final int CELL_CACHE_MASK = CELL_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<CachedCell> CELL_CACHE = new AtomicReferenceArray<>(CELL_CACHE_SIZE);

    public record Top(int y, BlockState block) {}

    private enum RockPalette { CHALK, SANDSTONE, COASTAL_STONE }

    private record FormationSpec(
        int rx,
        int rz,
        int ax,
        int az,
        double seaX,
        double seaZ,
        double tanX,
        double tanZ,
        int cliffH,
        RockPalette palette,
        int formation,
        double archLength,
        long bits
    ) {}

    private record CachedCell(
        WeakReference<TerrainEngine> terrainRef,
        long seed,
        int grid,
        long spawnBits,
        long heightMulBits,
        int gx,
        int gz,
        boolean horizonFast,
        FormationSpec spec
    ) {}

    private CoastalCliffDecorator() {}

    public static void clearCaches() {
        for (int i = 0; i < CELL_CACHE_SIZE; i++) {
            CELL_CACHE.set(i, null);
        }
    }

    private static FormationSpec resolveFormationCell(
        TerrainEngine terrain, long seed, int gx, int gz, int grid, double spawnChance, double heightMul
    ) {
        long spawnBits = Double.doubleToLongBits(spawnChance);
        long heightMulBits = Double.doubleToLongBits(heightMul);
        boolean horizonFast = TerrainEngine.isHorizonFastMode();
        int slot = ((gx * 73856093) ^ (gz * 19349663) ^ (int) (seed ^ (seed >>> 32)) ^ (horizonFast ? 0x517CC1B7 : 0)) & CELL_CACHE_MASK;
        CachedCell cached = CELL_CACHE.get(slot);
        if (cached != null
            && cached.gx() == gx
            && cached.gz() == gz
            && cached.seed() == seed
            && cached.grid() == grid
            && cached.spawnBits() == spawnBits
            && cached.heightMulBits() == heightMulBits
            && cached.horizonFast() == horizonFast
            && cached.terrainRef().refersTo(terrain)) {
            return cached.spec();
        }
        FormationSpec computed = computeFormationCell(terrain, seed, gx, gz, grid, spawnChance, heightMul);
        CELL_CACHE.set(slot, new CachedCell(
            new WeakReference<>(terrain), seed, grid, spawnBits, heightMulBits, gx, gz, horizonFast, computed
        ));
        return computed;
    }

    private static FormationSpec computeFormationCell(
        TerrainEngine terrain, long seed, int gx, int gz, int grid, double spawnChance, double heightMul
    ) {
        long bits = TerrainNoise.hash(seed ^ 0x3e7a41c9L, gx, gz);
        if (TerrainNoise.unit(bits) > spawnChance) {
            return null;
        }
        int margin = Math.min(12, Math.max(6, grid / 7));
        int rx = gx * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * Math.max(1, grid - margin * 2));
        int rz = gz * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * Math.max(1, grid - margin * 2));

        double drop = terrain.coastalCliffDropAt(rx, rz);
        if (drop < 26.0) {
            return null;
        }

        // Outward sea normal from inland gradient
        double dInX = terrain.inlandAt(rx + 12, rz) - terrain.inlandAt(rx - 12, rz);
        double dInZ = terrain.inlandAt(rx, rz + 12) - terrain.inlandAt(rx, rz - 12);
        double grad = Math.hypot(dInX, dInZ);
        if (grad < 1e-6) {
            return null;
        }
        double seaX = -dInX / grad;
        double seaZ = -dInZ / grad;
        double tanX = -seaZ;
        double tanZ = seaX;

        // Snap to a transition between dry land and the actual sea surface.
        // A riverbed or a low patch of dry sand is not a marine anchor.
        TerrainEngine.Column start = terrain.sample(rx, rz);
        boolean offshore = start.seaWater();
        int dir = offshore ? -1 : 1;
        int ax = rx, az = rz;
        TerrainEngine.Column anchorCol = null;
        for (int s = 1; s <= SNAP_MAX; s++) {
            int px = (int) Math.round(rx + seaX * dir * s);
            int pz = (int) Math.round(rz + seaZ * dir * s);
            TerrainEngine.Column probe = terrain.sample(px, pz);
            if (probe.seaWater() != offshore) {
                ax = px;
                az = pz;
                anchorCol = probe;
                break;
            }
        }
        if (anchorCol == null) {
            return null;
        }
        if (!terrain.sample((int) Math.round(ax + seaX * 8), (int) Math.round(az + seaZ * 8)).seaWater()
            || !terrain.sample((int) Math.round(ax + seaX * 24), (int) Math.round(az + seaZ * 24)).seaWater()) {
            return null;
        }

        TerrainEngine.Column wall = terrain.sample(
            (int) Math.round(ax - seaX * 32), (int) Math.round(az - seaZ * 32));
        if (wall.height() < SEA + 16 || wall.waterLevel() > wall.height()
            || (wall.biome() != BiomeKind.SEA_CLIFFS && wall.biome() != BiomeKind.WHITE_CLIFFS)) {
            return null;
        }

        RockPalette palette = pickPalette(wall);
        int cliffH = (int) Math.clamp(Math.round(drop * (0.90 + 0.30 * TerrainNoise.unit(TerrainNoise.mix(bits + 3))) * heightMul), 26, 88);

        int formation;
        if (palette == RockPalette.CHALK) {
            // White Cliffs heavily favor iconic Etretat sea arches + chalk stacks
            formation = TerrainNoise.unit(TerrainNoise.mix(bits + 4)) < 0.58 ? 0 : 2;
        } else {
            formation = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 4), 3L);
        }

        // Leave the landward footing in place. Only the outer pier moves.
        double archLength = 32.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 10)) * 12.0;
        if (formation == 0 && (Math.abs(anchorCol.height() - SEA) > 8 || !rockFooting(terrain,
                ax + seaX * archLength, az + seaZ * archLength))) {
            formation = 2;
        }
        if (formation == 1 && !rockFooting(terrain, ax + seaX * SAIL_DISTANCE, az + seaZ * SAIL_DISTANCE)) {
            formation = 2;
        }

        return new FormationSpec(rx, rz, ax, az, seaX, seaZ, tanX, tanZ, cliffH, palette, formation, archLength, bits);
    }

    /**
     * Read-only predictor matching {@link #place} for a single column {@code (wx, wz)}.
     * Fast-exits when coastal formations are disabled or in far-horizon LOD mode; uses the cached
     * formation grid without a local coastalDrop gate so offshore Twelve Apostles sea stacks remain visible in LODs.
     */
    public static Top sampleTop(TerrainEngine terrain, long seed, int wx, int wz, TerrainEngine.Column col) {
        if (TerrainEngine.isHorizonFastMode()) {
            return null;
        }
        double freq = Math.clamp(terrain.settings().option(WorldOption.COASTAL_FORMATION_FREQUENCY), 0.0, 3.0);
        if (freq <= 0.001) return null;
        double heightMul = Math.clamp(terrain.settings().option(WorldOption.COASTAL_FORMATION_HEIGHT), 0.35, 3.0);
        int grid = (int) Math.clamp(Math.round(124.0 / Math.sqrt(Math.max(0.25, freq))), 68, 196);
        double spawnChance = Math.min(0.88, 0.58 * Math.sqrt(freq));

        int gx0 = Math.floorDiv(wx - REACH, grid);
        int gx1 = Math.floorDiv(wx + REACH, grid);
        int gz0 = Math.floorDiv(wz - REACH, grid);
        int gz1 = Math.floorDiv(wz + REACH, grid);
        int minY = terrain.bounds().minY() + 2;
        // WorldBounds.maxY() is exclusive (chunk.getMaxY() + 1), so maxY - 5 matches chunk.getMaxY() - 4 in place().
        int maxY = terrain.bounds().maxY() - 5;
        boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();

        int bestY = Integer.MIN_VALUE;
        BlockState bestBlock = null;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x3e7a41c9L, gx, gz);
                if (TerrainNoise.unit(bits) > spawnChance) continue;
                int margin = Math.min(12, Math.max(6, grid / 7));
                int rx = gx * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * Math.max(1, grid - margin * 2));
                int rz = gz * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * Math.max(1, grid - margin * 2));
                if (Math.abs(wx - rx) > REACH || Math.abs(wz - rz) > REACH) continue;

                FormationSpec spec = resolveFormationCell(terrain, seed, gx, gz, grid, spawnChance, heightMul);
                if (spec == null) {
                    continue;
                }

                Top hit = switch (spec.formation()) {
                    case 0 -> sampleEtretatArchTop(terrain, col, wx, wz, spec.ax(), spec.az(), spec.archLength(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.cliffH(), spec.palette(), spec.bits(), minY, maxY, waterWindTraces);
                    case 1 -> sampleSailRockTop(terrain, col, wx, wz, spec.ax(), spec.az(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.cliffH(), spec.palette(), spec.bits(), minY, maxY, waterWindTraces);
                    default -> sampleTwelveApostlesTop(terrain, col, wx, wz, spec.ax(), spec.az(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.cliffH(), spec.palette(), spec.bits(), minY, maxY, waterWindTraces);
                };
                if (hit != null && hit.y() > bestY) {
                    bestY = hit.y();
                    bestBlock = hit.block();
                }
                if (TerrainNoise.unit(TerrainNoise.mix(spec.bits() + 57)) < 0.85) {
                    Top talus = sampleCliffFootTalusTop(terrain, col, wx, wz, spec.ax(), spec.az(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.palette(), spec.bits(), minY, maxY, waterWindTraces);
                    if (talus != null && talus.y() >= bestY) {
                        bestY = talus.y();
                        bestBlock = talus.block();
                    }
                }
            }
        }
        return bestBlock == null ? null : new Top(bestY, bestBlock);
    }

    private static Top sampleEtretatArchTop(TerrainEngine terrain, TerrainEngine.Column col, int wx, int wz,
                                            int ax, int az, double length, double seaX, double seaZ,
                                            double tanX, double tanZ, int height, RockPalette palette, long bits,
                                            int minY, int maxY, boolean waterWindTraces) {
        double halfThick = 5.2 + TerrainNoise.unit(TerrainNoise.mix(bits + 11)) * 2.4;
        double baseY = SEA - 12;
        double topY = Math.min(maxY, SEA + height);
        double archStart = length * 0.22;
        double archEnd = length * 0.78;
        double archMid = (archStart + archEnd) * 0.5;
        double archHalfSpan = (archEnd - archStart) * 0.5;
        double archVaultTop = SEA + height * 0.62;

        double dx = wx - ax;
        double dz = wz - az;
        double along = dx * seaX + dz * seaZ;
        if (along < -6.0 || along > length + 6.0) return null;
        double across = dx * tanX + dz * tanZ;
        if (Math.abs(across) > halfThick + 4.5) return null;

        double normAlong = Math.clamp(along / length, 0.0, 1.0);
        double roofSlope = topY - normAlong * (height * 0.16)
            + TerrainNoise.simplex(bits + 12, wx, wz, 11.0) * 2.4;
        double wallWarp = TerrainNoise.simplex(bits + 13, wx, wz, 9.0) * 1.9;
        double pierBoost = (normAlong < 0.20 || normAlong > 0.80) ? 1.8 : 0.0;
        double localHalfW = halfThick + pierBoost + wallWarp;
        if (along < 0) localHalfW *= Math.max(0.0, 1.0 + along / 6.0);
        if (along > length) localHalfW *= Math.max(0.0, 1.0 - (along - length) / 5.5);
        if (Math.abs(across) > localHalfW + 1.4) return null;

        int yHi = Math.min(maxY, (int) Math.floor(roofSlope));
        int yLo = Math.max(minY, (int) Math.floor(baseY));
        double u = (along - archMid) / archHalfSpan;
        for (int y = yHi; y >= yLo; y--) {
            double yT = (y - SEA) / (double) Math.max(1, height);
            double waveUndercut = Math.abs(y - SEA) < 4 ? -0.9 * (1.0 - Math.abs(y - SEA) / 4.0) : 0.0;
            double strata = Math.sin(y * 0.65 + (bits & 15)) * 0.45;
            double taper = (1.0 - Math.max(0.0, yT) * 0.24) * localHalfW + waveUndercut + strata;
            if (waterWindTraces && y >= SEA + 4 && y <= yHi - 3 && taper > 2.4) {
                double recess = terrain.capLedgeRecessAt(wx, y, wz, col);
                if (recess > 0.0) taper -= Math.min(recess, taper - 2.0);
            }
            if (Math.abs(across) > taper) continue;
            if (along >= 3.5 && Math.abs(u) < 1.0) {
                double holeTop = SEA - 2 + (archVaultTop - (SEA - 2)) * Math.pow(1.0 - u * u, 0.62)
                    + TerrainNoise.simplex(bits + 14, wx + y * 0.2, wz - y * 0.2, 6.5) * 1.2;
                if (y < holeTop) continue;
            }
            boolean cap = (y == yHi && y > SEA + 10);
            return new Top(y, rockAt(terrain, col, palette, wx, y, wz, cap, bits, waterWindTraces));
        }
        return null;
    }

    private static Top sampleSailRockTop(TerrainEngine terrain, TerrainEngine.Column col, int wx, int wz,
                                         int ax, int az, double seaX, double seaZ,
                                         double tanX, double tanZ, int height, RockPalette palette, long bits,
                                         int minY, int maxY, boolean waterWindTraces) {
        double cx = ax + seaX * SAIL_DISTANCE;
        double cz = az + seaZ * SAIL_DISTANCE;
        double halfLen = 10.5 + TerrainNoise.unit(TerrainNoise.mix(bits + 21)) * 4.5;
        double halfThick = 1.9 + TerrainNoise.unit(TerrainNoise.mix(bits + 22)) * 0.9;
        int sailH = (int) Math.clamp(Math.round(height * 0.94), 24, 72);
        double holeCenterAlong = (TerrainNoise.unit(TerrainNoise.mix(bits + 23)) - 0.5) * 4.0;
        double holeCenterY = SEA + 3.5;

        double dx = wx - cx;
        double dz = wz - cz;
        double along = dx * seaX + dz * seaZ;
        double across = dx * tanX + dz * tanZ;
        if (Math.abs(along) > halfLen + 3.0 || Math.abs(across) > halfThick + 3.5) return null;

        double normA = along / halfLen;
        double crestProfile = Math.pow(Math.max(0.0, 1.0 - normA * normA * 0.85), 0.35) * (1.0 - 0.18 * normA);
        int yHi = Math.min(maxY, SEA + (int) Math.floor(sailH * crestProfile
            + TerrainNoise.simplex(bits + 24, wx, wz, 7.0) * 1.6));
        int yLo = Math.max(minY, SEA - 11);
        for (int y = yHi; y >= yLo; y--) {
            double yT = Math.max(0.0, (y - SEA) / (double) Math.max(1, sailH));
            double sway = TerrainNoise.simplex(bits + 25, along * 0.2, y * 0.15, 4.0) * 0.65;
            double baseFlare = y < SEA + 3 ? (SEA + 3 - y) * 0.18 : 0.0;
            double localThick = Math.max(0.95, halfThick * (1.0 - yT * 0.42) + baseFlare + Math.sin(y * 0.85) * 0.25);
            if (waterWindTraces && y >= SEA + 4 && y <= yHi - 3 && localThick > 1.55) {
                double recess = terrain.capLedgeRecessAt(wx, y, wz, col) * 0.65;
                if (recess > 0.0) localThick = Math.max(1.15, localThick - recess);
            }
            if (Math.abs(across - sway) > localThick) continue;
            double hx = (along - holeCenterAlong) / 2.6;
            double hy = (y - holeCenterY) / 3.2;
            if (hx * hx + hy * hy < 1.0) continue;
            boolean cap = (y == yHi && y > SEA + 12 && Math.abs(across) < 0.9);
            return new Top(y, rockAt(terrain, col, palette, wx, y, wz, cap, bits, waterWindTraces));
        }
        return null;
    }

    private static Top sampleTwelveApostlesTop(TerrainEngine terrain, TerrainEngine.Column col, int wx, int wz,
                                               int ax, int az, double seaX, double seaZ,
                                               double tanX, double tanZ, int height, RockPalette palette, long bits,
                                               int minY, int maxY, boolean waterWindTraces) {
        int stackCount = 3 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 30), 3L);
        int bestY = Integer.MIN_VALUE;
        BlockState bestBlock = null;
        for (int s = 0; s < stackCount; s++) {
            long sb = TerrainNoise.mix(bits + 100L + s * 37L);
            double alongSea = OFFSHORE_SHIFT + 8.0 + TerrainNoise.unit(sb) * 20.0;
            double alongCoast = ((s - (stackCount - 1) * 0.5) * 11.5) + (TerrainNoise.unit(TerrainNoise.mix(sb + 1)) - 0.5) * 5.0;
            double sx = ax + seaX * alongSea + tanX * alongCoast;
            double sz = az + seaZ * alongSea + tanZ * alongCoast;
            double rx = 3.2 + TerrainNoise.unit(TerrainNoise.mix(sb + 2)) * 3.6;
            double rz = 2.8 + TerrainNoise.unit(TerrainNoise.mix(sb + 3)) * 3.2;
            int maxR = (int) Math.ceil(Math.max(rx, rz) + 4.0);
            if (waterWindTraces) {
                if (Math.abs(wx - sx) > maxR + 9 || Math.abs(wz - sz) > maxR + 9) continue;
                double adjustedAlong = adjustApostleGap(terrain, ax, az, seaX, seaZ, tanX, tanZ,
                    alongSea, alongCoast, Math.max(rx, rz));
                if (Double.isNaN(adjustedAlong)) continue;
                sx = ax + seaX * adjustedAlong + tanX * alongCoast;
                sz = az + seaZ * adjustedAlong + tanZ * alongCoast;
            }
            if (Math.abs(wx - sx) > maxR || Math.abs(wz - sz) > maxR) continue;
            if (!rockFooting(terrain, sx, sz)) continue;
            double dx = (wx - sx) / rx;
            double dz = (wz - sz) / rz;
            double rough = TerrainNoise.simplex(sb + 5, wx, wz, 6.5) * 0.24;
            double d = Math.hypot(dx, dz) + rough;
            if (d > 1.38) continue;

            int stackH = (int) Math.clamp(Math.round(height * (0.56 + 0.44 * TerrainNoise.unit(TerrainNoise.mix(sb + 4)))), 18, 76);
            double avgR = Math.max(2.8, (rx + rz) * 0.5);
            double flatCrown = d < 0.72 ? 1.0 : Math.max(0.0, 1.0 - (d - 0.72) / 0.55);
            int yHi = Math.min(maxY, SEA + (int) Math.floor(stackH * (0.88 + 0.12 * flatCrown)
                + TerrainNoise.simplex(sb + 6, wx, wz, 5.0) * 1.4));
            int yLo = Math.max(minY, SEA - 12);
            for (int y = yHi; y >= yLo; y--) {
                if (y <= bestY) break;
                double yT = Math.max(0.0, (y - SEA) / (double) Math.max(1, stackH));
                double notch = Math.abs(y - SEA) < 3 ? -0.18 * (1.0 - Math.abs(y - SEA) / 3.0) : 0.0;
                double baseShelf = y < SEA - 2 ? 0.26 * Math.min(1.0, (SEA - 2 - y) / 6.0) : 0.0;
                double strata = Math.sin(y * 0.58 + (sb & 7)) * 0.09;
                double lim = 1.0 - yT * 0.22 + notch + baseShelf + strata;
                if (waterWindTraces && y >= SEA + 4 && y <= yHi - 3) {
                    double recess = terrain.capLedgeRecessAt(wx, y, wz, col);
                    if (recess > 0.0) lim = Math.max(0.48, lim - recess / avgR);
                }
                if (d <= lim) {
                    boolean cap = (y == yHi && y > SEA + 10);
                    bestY = y;
                    bestBlock = rockAt(terrain, col, palette, wx, y, wz, cap, sb, waterWindTraces);
                    break;
                }
            }
        }
        return bestBlock == null ? null : new Top(bestY, bestBlock);
    }

    private static Top sampleCliffFootTalusTop(TerrainEngine terrain, TerrainEngine.Column col, int wx, int wz,
                                               int ax, int az, double seaX, double seaZ,
                                               double tanX, double tanZ, RockPalette palette, long bits,
                                               int minY, int maxY, boolean waterWindTraces) {
        int boulders = 4 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 61), 5L);
        int bestY = Integer.MIN_VALUE;
        BlockState bestBlock = null;
        int colTop = col.height();
        for (int b = 0; b < boulders; b++) {
            long bb = TerrainNoise.mix(bits + 211L + b * 43L);
            double alongSea = -8.0 + TerrainNoise.unit(bb) * 20.0;
            double alongCoast = (TerrainNoise.unit(TerrainNoise.mix(bb + 1)) - 0.5) * 48.0;
            double bx = ax + seaX * alongSea + tanX * alongCoast;
            double bz = az + seaZ * alongSea + tanZ * alongCoast;
            double rx = 2.8 + TerrainNoise.unit(TerrainNoise.mix(bb + 2)) * 5.2;
            double rz = 2.6 + TerrainNoise.unit(TerrainNoise.mix(bb + 3)) * 4.6;
            double ry = 2.2 + TerrainNoise.unit(TerrainNoise.mix(bb + 4)) * 4.0;
            int maxR = (int) Math.ceil(Math.max(rx, rz) + 2.0);
            if (Math.abs(wx - bx) > maxR || Math.abs(wz - bz) > maxR) continue;
            double dx = (wx - bx) / rx;
            double dz = (wz - bz) / rz;
            if (dx * dx + dz * dz > 1.55) continue;
            int groundY = terrain.sample((int) Math.round(bx), (int) Math.round(bz)).height();
            if (groundY < SEA - 6 || groundY > SEA + 18) continue;
            double cy = groundY + ry * 0.35;
            int yLo = Math.max(minY, Math.max(groundY - 4, colTop - 2));
            int yHi = Math.min(maxY, (int) Math.ceil(cy + ry + 1.5));
            double rough = TerrainNoise.simplex(bb + 7, wx, wz, 5.5) * 0.28;
            for (int y = yHi; y >= yLo; y--) {
                if (y <= bestY) break;
                double dy = (y - cy) / ry;
                if (dx * dx + dy * dy + dz * dz <= 1.0 + rough) {
                    BlockState mat = (y >= cy + ry * 0.45 && (TerrainNoise.hash(bb + 9, wx, wz) & 3L) == 0L)
                        ? (palette == RockPalette.SANDSTONE ? Blocks.PACKED_MUD.defaultBlockState()
                            : Blocks.MOSSY_COBBLESTONE.defaultBlockState())
                        : rockAt(terrain, col, palette, wx, y, wz, false, bb, waterWindTraces);
                    bestY = y;
                    bestBlock = mat;
                    break;
                }
            }
        }
        return bestBlock == null ? null : new Top(bestY, bestBlock);
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed, int x0, int z0) {
        double freq = Math.clamp(terrain.settings().option(WorldOption.COASTAL_FORMATION_FREQUENCY), 0.0, 3.0);
        if (freq <= 0.001) return;
        double heightMul = Math.clamp(terrain.settings().option(WorldOption.COASTAL_FORMATION_HEIGHT), 0.35, 3.0);
        int grid = (int) Math.clamp(Math.round(124.0 / Math.sqrt(Math.max(0.25, freq))), 68, 196);
        double spawnChance = Math.min(0.88, 0.58 * Math.sqrt(freq));

        // Test the same deterministic candidates in every intersecting chunk.
        // Sparse drop probes at a chunk's corners can clip the outermost stacks.
        int gx0 = Math.floorDiv(x0 - REACH, grid);
        int gx1 = Math.floorDiv(x0 + 15 + REACH, grid);
        int gz0 = Math.floorDiv(z0 - REACH, grid);
        int gz1 = Math.floorDiv(z0 + 15 + REACH, grid);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 4;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x3e7a41c9L, gx, gz);
                if (TerrainNoise.unit(bits) > spawnChance) continue;
                int margin = Math.min(12, Math.max(6, grid / 7));
                int rx = gx * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * Math.max(1, grid - margin * 2));
                int rz = gz * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * Math.max(1, grid - margin * 2));
                if (rx < x0 - REACH || rx > x0 + 15 + REACH || rz < z0 - REACH || rz > z0 + 15 + REACH) continue;

                FormationSpec spec = resolveFormationCell(terrain, seed, gx, gz, grid, spawnChance, heightMul);
                if (spec == null) {
                    continue;
                }

                boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();
                switch (spec.formation()) {
                    case 0 -> buildEtretatArch(chunk, terrain, columns, spec.ax(), spec.az(), spec.archLength(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.cliffH(), spec.palette(), spec.bits(), x0, z0, minY, maxY, pos, waterWindTraces);
                    case 1 -> buildSailRock(chunk, terrain, columns, spec.ax(), spec.az(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.cliffH(), spec.palette(), spec.bits(), x0, z0, minY, maxY, pos, waterWindTraces);
                    default -> buildTwelveApostles(chunk, terrain, columns, spec.ax(), spec.az(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.cliffH(), spec.palette(), spec.bits(), x0, z0, minY, maxY, pos, waterWindTraces);
                }
                // Localized rockfall boulder & scree collapses resting at the base of the cliff face
                if (TerrainNoise.unit(TerrainNoise.mix(spec.bits() + 57)) < 0.85) {
                    buildCliffFootTalus(chunk, terrain, columns, spec.ax(), spec.az(), spec.seaX(), spec.seaZ(), spec.tanX(), spec.tanZ(), spec.palette(), spec.bits(), x0, z0, minY, maxY, pos, waterWindTraces);
                }
            }
        }
    }

    private static boolean rockFooting(TerrainEngine terrain, double x, double z) {
        TerrainEngine.Column bed = terrain.sample((int) Math.round(x), (int) Math.round(z));
        return bed.seaWater() && bed.height() >= SEA - 11;
    }

    /** Etretat ("Арка Этрета"): dramatic jutting sea arch with high hollow wave-cut vault & mossy cap. */
    private static void buildEtretatArch(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                         int ax, int az, double length, double seaX, double seaZ,
                                         double tanX, double tanZ, int height, RockPalette palette, long bits,
                                         int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos,
                                         boolean waterWindTraces) {
        double halfThick = 5.2 + TerrainNoise.unit(TerrainNoise.mix(bits + 11)) * 2.4;
        double baseY = SEA - 12;
        double topY = Math.min(maxY, SEA + height);
        double archStart = length * 0.22;
        double archEnd = length * 0.78;
        double archMid = (archStart + archEnd) * 0.5;
        double archHalfSpan = (archEnd - archStart) * 0.5;
        double archVaultTop = SEA + height * 0.62;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double dx = wx - ax;
                double dz = wz - az;
                double along = dx * seaX + dz * seaZ; // 0 = cliff side, length = outer sea pier
                if (along < -6.0 || along > length + 6.0) continue;
                double across = dx * tanX + dz * tanZ;
                if (Math.abs(across) > halfThick + 4.5) continue;

                double normAlong = Math.clamp(along / length, 0.0, 1.0);
                double roofSlope = topY - normAlong * (height * 0.16)
                    + TerrainNoise.simplex(bits + 12, wx, wz, 11.0) * 2.4;
                double wallWarp = TerrainNoise.simplex(bits + 13, wx, wz, 9.0) * 1.9;
                // Slightly broader cliff buttress and outer sea pillar (buttress pier)
                double pierBoost = (normAlong < 0.20 || normAlong > 0.80) ? 1.8 : 0.0;
                double localHalfW = halfThick + pierBoost + wallWarp;
                if (along < 0) localHalfW *= Math.max(0.0, 1.0 + along / 6.0);
                if (along > length) localHalfW *= Math.max(0.0, 1.0 - (along - length) / 5.5);
                if (Math.abs(across) > localHalfW + 1.4) continue;

                TerrainEngine.Column col = waterWindTraces ? columns[lz * 16 + lx].terrainColumn() : null;
                int yHi = Math.min(maxY, (int) Math.floor(roofSlope));
                int yLo = Math.max(minY, (int) Math.floor(baseY));
                for (int y = yLo; y <= yHi; y++) {
                    double yT = (y - SEA) / (double) Math.max(1, height);
                    double waveUndercut = Math.abs(y - SEA) < 4 ? -0.9 * (1.0 - Math.abs(y - SEA) / 4.0) : 0.0;
                    double strata = Math.sin(y * 0.65 + (bits & 15)) * 0.45;
                    double taper = (1.0 - Math.max(0.0, yT) * 0.24) * localHalfW + waveUndercut + strata;
                    if (waterWindTraces && y >= SEA + 4 && y <= yHi - 3 && taper > 2.4) {
                        double recess = terrain.capLedgeRecessAt(wx, y, wz, col);
                        if (recess > 0.0) {
                            taper -= Math.min(recess, taper - 2.0);
                        }
                    }
                    if (Math.abs(across) > taper) continue;

                    // Carve the iconic tall parabolic Etretat wave arch through the offshore middle span only
                    double u = (along - archMid) / archHalfSpan;
                    if (along >= 3.5 && Math.abs(u) < 1.0) {
                        double holeTop = SEA - 2 + (archVaultTop - (SEA - 2)) * Math.pow(1.0 - u * u, 0.62)
                            + TerrainNoise.simplex(bits + 14, wx + y * 0.2, wz - y * 0.2, 6.5) * 1.2;
                        if (y < holeTop) {
                            if (y > SEA) chunk.setBlockState(pos.set(wx, y, wz), AIR);
                            continue;
                        }
                    }

                    boolean cap = (y == yHi && y > SEA + 10);
                    chunk.setBlockState(pos.set(wx, y, wz), rockAt(terrain, col, palette, wx, y, wz, cap, bits, waterWindTraces));
                }
            }
        }
    }

    /** Sail Rock ("Скала Парус"): tall, remarkably thin coastal fin standing upright in the surf with a hole near its base. */
    private static void buildSailRock(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                      int ax, int az, double seaX, double seaZ,
                                      double tanX, double tanZ, int height, RockPalette palette, long bits,
                                      int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos,
                                      boolean waterWindTraces) {
        double cx = ax + seaX * SAIL_DISTANCE;
        double cz = az + seaZ * SAIL_DISTANCE;
        double halfLen = 10.5 + TerrainNoise.unit(TerrainNoise.mix(bits + 21)) * 4.5;
        double halfThick = 1.9 + TerrainNoise.unit(TerrainNoise.mix(bits + 22)) * 0.9; // razor-thin sail profile!
        int sailH = (int) Math.clamp(Math.round(height * 0.94), 24, 72);
        double holeCenterAlong = (TerrainNoise.unit(TerrainNoise.mix(bits + 23)) - 0.5) * 4.0;
        double holeCenterY = SEA + 3.5;
        double holeRadX = 2.6;
        double holeRadY = 3.2;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double dx = wx - cx;
                double dz = wz - cz;
                // Orient fin parallel/slightly angled perpendicular to coastline like real Skala Parus
                double along = dx * seaX + dz * seaZ;
                double across = dx * tanX + dz * tanZ;
                if (Math.abs(along) > halfLen + 3.0 || Math.abs(across) > halfThick + 3.5) continue;

                TerrainEngine.Column col = waterWindTraces ? columns[lz * 16 + lx].terrainColumn() : null;
                double normA = along / halfLen;
                // Slightly asymmetric sharp trapezoidal sail crest
                double crestProfile = Math.pow(Math.max(0.0, 1.0 - normA * normA * 0.85), 0.35)
                    * (1.0 - 0.18 * normA);
                int yHi = Math.min(maxY, SEA + (int) Math.floor(sailH * crestProfile
                    + TerrainNoise.simplex(bits + 24, wx, wz, 7.0) * 1.6));
                int yLo = Math.max(minY, SEA - 11);

                for (int y = yLo; y <= yHi; y++) {
                    double yT = Math.max(0.0, (y - SEA) / (double) Math.max(1, sailH));
                    double sway = TerrainNoise.simplex(bits + 25, along * 0.2, y * 0.15, 4.0) * 0.65;
                    double baseFlare = y < SEA + 3 ? (SEA + 3 - y) * 0.18 : 0.0;
                    double localThick = Math.max(0.95, halfThick * (1.0 - yT * 0.42) + baseFlare
                        + Math.sin(y * 0.85) * 0.25);
                    if (waterWindTraces && y >= SEA + 4 && y <= yHi - 3 && localThick > 1.55) {
                        double recess = terrain.capLedgeRecessAt(wx, y, wz, col) * 0.65;
                        if (recess > 0.0) {
                            localThick = Math.max(1.15, localThick - recess);
                        }
                    }
                    if (Math.abs(across - sway) > localThick) continue;

                    // Authentic wave-cut circular window near the lower sail center
                    double hx = (along - holeCenterAlong) / holeRadX;
                    double hy = (y - holeCenterY) / holeRadY;
                    if (hx * hx + hy * hy < 1.0) continue;

                    boolean cap = (y == yHi && y > SEA + 12 && Math.abs(across) < 0.9);
                    chunk.setBlockState(pos.set(wx, y, wz), rockAt(terrain, col, palette, wx, y, wz, cap, bits, waterWindTraces));
                }
            }
        }
    }

    /** Twelve Apostles ("Двенадцать Апостолов"): cluster of 3-5 layered vertical sea stacks standing offshore. */
    private static void buildTwelveApostles(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                            int ax, int az, double seaX, double seaZ,
                                            double tanX, double tanZ, int height, RockPalette palette, long bits,
                                            int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos,
                                            boolean waterWindTraces) {
        int stackCount = 3 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 30), 3L); // 3..5 stacks
        for (int s = 0; s < stackCount; s++) {
            long sb = TerrainNoise.mix(bits + 100L + s * 37L);
            double alongSea = OFFSHORE_SHIFT + 8.0 + TerrainNoise.unit(sb) * 20.0;
            double alongCoast = ((s - (stackCount - 1) * 0.5) * 11.5) + (TerrainNoise.unit(TerrainNoise.mix(sb + 1)) - 0.5) * 5.0;
            double sx = ax + seaX * alongSea + tanX * alongCoast;
            double sz = az + seaZ * alongSea + tanZ * alongCoast;
            double rx = 3.2 + TerrainNoise.unit(TerrainNoise.mix(sb + 2)) * 3.6;
            double rz = 2.8 + TerrainNoise.unit(TerrainNoise.mix(sb + 3)) * 3.2;
            int maxR = (int) Math.ceil(Math.max(rx, rz) + 4.0);
            if (waterWindTraces) {
                if (sx + maxR + 9 < x0 || sx - maxR - 9 > x0 + 15 || sz + maxR + 9 < z0 || sz - maxR - 9 > z0 + 15) {
                    continue;
                }
                double adjustedAlong = adjustApostleGap(terrain, ax, az, seaX, seaZ, tanX, tanZ,
                    alongSea, alongCoast, Math.max(rx, rz));
                if (Double.isNaN(adjustedAlong)) continue;
                sx = ax + seaX * adjustedAlong + tanX * alongCoast;
                sz = az + seaZ * adjustedAlong + tanZ * alongCoast;
            }
            if (sx + maxR < x0 || sx - maxR > x0 + 15 || sz + maxR < z0 || sz - maxR > z0 + 15) continue;

            if (!rockFooting(terrain, sx, sz)) continue;
            int stackH = (int) Math.clamp(Math.round(height * (0.56 + 0.44 * TerrainNoise.unit(TerrainNoise.mix(sb + 4)))), 18, 76);
            int minLx = Math.max(0, (int) Math.floor(sx - maxR) - x0);
            int maxLx = Math.min(15, (int) Math.ceil(sx + maxR) - x0);
            int minLz = Math.max(0, (int) Math.floor(sz - maxR) - z0);
            int maxLz = Math.min(15, (int) Math.ceil(sz + maxR) - z0);
            double avgR = Math.max(2.8, (rx + rz) * 0.5);

            for (int lz = minLz; lz <= maxLz; lz++) {
                int wz = z0 + lz;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int wx = x0 + lx;
                    double dx = (wx - sx) / rx;
                    double dz = (wz - sz) / rz;
                    double rough = TerrainNoise.simplex(sb + 5, wx, wz, 6.5) * 0.24;
                    double d = Math.hypot(dx, dz) + rough;
                    if (d > 1.38) continue;

                    TerrainEngine.Column col = waterWindTraces ? columns[lz * 16 + lx].terrainColumn() : null;
                    double flatCrown = d < 0.72 ? 1.0 : Math.max(0.0, 1.0 - (d - 0.72) / 0.55);
                    int yHi = Math.min(maxY, SEA + (int) Math.floor(stackH * (0.88 + 0.12 * flatCrown)
                        + TerrainNoise.simplex(sb + 6, wx, wz, 5.0) * 1.4));
                    int yLo = Math.max(minY, SEA - 12);

                    for (int y = yLo; y <= yHi; y++) {
                        double yT = Math.max(0.0, (y - SEA) / (double) Math.max(1, stackH));
                        // Wave-cut notch at sea level + stepped horizontal bedding ledges
                        double notch = Math.abs(y - SEA) < 3 ? -0.18 * (1.0 - Math.abs(y - SEA) / 3.0) : 0.0;
                        double baseShelf = y < SEA - 2 ? 0.26 * Math.min(1.0, (SEA - 2 - y) / 6.0) : 0.0;
                        double strata = Math.sin(y * 0.58 + (sb & 7)) * 0.09;
                        double lim = 1.0 - yT * 0.22 + notch + baseShelf + strata;
                        if (waterWindTraces && y >= SEA + 4 && y <= yHi - 3) {
                            double recess = terrain.capLedgeRecessAt(wx, y, wz, col);
                            if (recess > 0.0) {
                                lim = Math.max(0.48, lim - recess / avgR);
                            }
                        }
                        if (d <= lim) {
                            boolean cap = (y == yHi && y > SEA + 10);
                            chunk.setBlockState(pos.set(wx, y, wz), rockAt(terrain, col, palette, wx, y, wz, cap, sb, waterWindTraces));
                        }
                    }
                }
            }
        }
    }

    private static double adjustApostleGap(TerrainEngine terrain, int ax, int az, double seaX, double seaZ,
                                           double tanX, double tanZ, double alongSea, double alongCoast, double stackR) {
        double sx = ax + seaX * alongSea + tanX * alongCoast;
        double sz = az + seaZ * alongSea + tanZ * alongCoast;
        int gap = openSeaGap(terrain, sx, sz, seaX, seaZ, stackR);
        if (gap >= 4 && gap <= 12) {
            return alongSea;
        }
        if (gap < 4) {
            double shift = Math.min(4.0, 5.0 - gap);
            double candidateAlong = alongSea + shift;
            double nx = ax + seaX * candidateAlong + tanX * alongCoast;
            double nz = az + seaZ * candidateAlong + tanZ * alongCoast;
            if (rockFooting(terrain, nx, nz) && openSeaGap(terrain, nx, nz, seaX, seaZ, stackR) >= 4) {
                return candidateAlong;
            }
            return gap >= 2 ? alongSea : Double.NaN;
        }
        double pull = Math.min(8.0, gap - 9.0);
        double candidateAlong = alongSea - pull;
        if (candidateAlong >= stackR + 5.0) {
            double nx = ax + seaX * candidateAlong + tanX * alongCoast;
            double nz = az + seaZ * candidateAlong + tanZ * alongCoast;
            int newGap = openSeaGap(terrain, nx, nz, seaX, seaZ, stackR);
            if (rockFooting(terrain, nx, nz) && newGap >= 4 && newGap <= 12) {
                return candidateAlong;
            }
        }
        return alongSea;
    }

    private static int openSeaGap(TerrainEngine terrain, double sx, double sz, double seaX, double seaZ, double stackR) {
        int clear = 0;
        for (int g = 1; g <= 14; g++) {
            int px = (int) Math.round(sx - seaX * (stackR + g));
            int pz = (int) Math.round(sz - seaZ * (stackR + g));
            if (!terrain.sample(px, pz).seaWater()) break;
            clear = g;
        }
        return clear;
    }

    private static RockPalette pickPalette(TerrainEngine.Column col) {
        if (col.biome() == BiomeKind.WHITE_CLIFFS) return RockPalette.CHALK;
        if (col.biome() == BiomeKind.DESERT || col.biome() == BiomeKind.BADLANDS
            || col.biome() == BiomeKind.BRYCE_HOODOOS || col.biome() == BiomeKind.SAVANNA
            || (col.temperature() > 0.42 && col.humidity() < -0.05)) {
            return RockPalette.SANDSTONE;
        }
        return RockPalette.COASTAL_STONE;
    }

    /** Localized collapsed rockfall boulders & scree talus fans anchored into the foot of coastal cliffs. */
    private static void buildCliffFootTalus(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                            int ax, int az, double seaX, double seaZ, double tanX, double tanZ,
                                            RockPalette palette, long bits, int x0, int z0, int minY, int maxY,
                                            BlockPos.MutableBlockPos pos, boolean waterWindTraces) {
        int boulders = 4 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 61), 5L); // 4..8 tumbled rockfall boulders
        for (int b = 0; b < boulders; b++) {
            long bb = TerrainNoise.mix(bits + 211L + b * 43L);
            double alongSea = -8.0 + TerrainNoise.unit(bb) * 20.0;
            double alongCoast = (TerrainNoise.unit(TerrainNoise.mix(bb + 1)) - 0.5) * 48.0;
            double bx = ax + seaX * alongSea + tanX * alongCoast;
            double bz = az + seaZ * alongSea + tanZ * alongCoast;
            double rx = 2.8 + TerrainNoise.unit(TerrainNoise.mix(bb + 2)) * 5.2;
            double rz = 2.6 + TerrainNoise.unit(TerrainNoise.mix(bb + 3)) * 4.6;
            double ry = 2.2 + TerrainNoise.unit(TerrainNoise.mix(bb + 4)) * 4.0;
            int maxR = (int) Math.ceil(Math.max(rx, rz) + 2.0);
            if (bx + maxR < x0 || bx - maxR > x0 + 15 || bz + maxR < z0 || bz - maxR > z0 + 15) continue;

            int groundY = terrain.sample((int) Math.round(bx), (int) Math.round(bz)).height();
            if (groundY < SEA - 6 || groundY > SEA + 18) continue;
            double cy = groundY + ry * 0.35;

            int minLx = Math.max(0, (int) Math.floor(bx - maxR) - x0);
            int maxLx = Math.min(15, (int) Math.ceil(bx + maxR) - x0);
            int minLz = Math.max(0, (int) Math.floor(bz - maxR) - z0);
            int maxLz = Math.min(15, (int) Math.ceil(bz + maxR) - z0);
            int yLo = Math.max(minY, groundY - 4);
            int yHi = Math.min(maxY, (int) Math.ceil(cy + ry + 1.5));

            for (int lz = minLz; lz <= maxLz; lz++) {
                int wz = z0 + lz;
                double dz = (wz - bz) / rz;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int wx = x0 + lx;
                    double dx = (wx - bx) / rx;
                    if (dx * dx + dz * dz > 1.55) continue;
                    TerrainEngine.Column col = columns[lz * 16 + lx].terrainColumn();
                    int colTop = col.height();
                    double rough = TerrainNoise.simplex(bb + 7, wx, wz, 5.5) * 0.28;
                    for (int y = Math.max(yLo, colTop - 2); y <= yHi; y++) {
                        double dy = (y - cy) / ry;
                        if (dx * dx + dy * dy + dz * dz <= 1.0 + rough) {
                            BlockState mat = (y >= cy + ry * 0.45 && (TerrainNoise.hash(bb + 9, wx, wz) & 3L) == 0L)
                                ? (palette == RockPalette.SANDSTONE ? Blocks.PACKED_MUD.defaultBlockState()
                                    : Blocks.MOSSY_COBBLESTONE.defaultBlockState())
                                : rockAt(terrain, col, palette, wx, y, wz, false, bb, waterWindTraces);
                            chunk.setBlockState(pos.set(wx, y, wz), mat);
                        }
                    }
                }
            }
        }
    }

    private static BlockState rockAt(TerrainEngine terrain, TerrainEngine.Column col, RockPalette palette,
                                     int x, int y, int z, boolean topCap, long seed, boolean waterWindTraces) {
        long h = TerrainNoise.mix(seed ^ x * 0x9e3779b97f4a7c15L ^ y * 0xbf58476d1ce4e5b9L ^ z * 0x94d049bb133111ebL);
        int pick = (int) (h & 7L);
        if (topCap) {
            return switch (palette) {
                case CHALK -> pick < 5 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                case SANDSTONE -> pick < 4 ? Blocks.PACKED_MUD.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
                case COASTAL_STONE -> pick < 4 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState();
            };
        }
        if (waterWindTraces && col != null) {
            RockStrata.Contact contact = terrain.rockContactAt(x, y, z, col);
            if (contact.inLens()) {
                return switch (palette) {
                    case CHALK -> contact.darkAccent()
                        ? (contact.strength() > 0.55 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                        : (contact.strength() > 0.50 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState());
                    case SANDSTONE -> contact.darkAccent()
                        ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
                    case COASTAL_STONE -> contact.darkAccent()
                        ? (contact.strength() > 0.50 ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.TUFF.defaultBlockState())
                        : (contact.strength() > 0.45 ? Blocks.DIORITE.defaultBlockState() : Blocks.STONE.defaultBlockState());
                };
            }
        }
        // Organic 3D weathered coastal rock masses (replaces periodic y % 10 horizontal zebra stripes)
        double mass = TerrainNoise.simplex(seed + 401, x * 0.65 + y * 0.30, z * 0.65 - y * 0.25, 22.0);
        double streak = TerrainNoise.simplex(seed + 407, x, z + y * 0.16, 9.0);
        double waveWet = y <= SEA + 5 ? -0.35 * (1.0 - Math.max(0.0, (y - SEA) / 5.0)) : 0.0;
        double m = mass * 0.65 + streak * 0.35 + waveWet;
        return switch (palette) {
            case CHALK -> m < -0.52 ? Blocks.TUFF.defaultBlockState()
                : (m < -0.15 ? Blocks.DIORITE.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
            case SANDSTONE -> m < -0.42 ? Blocks.TERRACOTTA.defaultBlockState()
                : (m < -0.10 ? Blocks.PACKED_MUD.defaultBlockState()
                    : (m < 0.26 ? Blocks.SMOOTH_SANDSTONE.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState()));
            case COASTAL_STONE -> m < -0.48 ? Blocks.DEEPSLATE.defaultBlockState()
                : (m < -0.14 ? Blocks.TUFF.defaultBlockState()
                    : (m < 0.24 ? Blocks.ANDESITE.defaultBlockState()
                        : (y <= SEA + 3 && pick >= 5 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.STONE.defaultBlockState())));
        };
    }
}
