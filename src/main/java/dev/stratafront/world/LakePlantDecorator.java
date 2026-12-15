package dev.stratafront.world;

import dev.stratafront.terrain.LakePlants;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.wetland.WetlandBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class LakePlantDecorator {
    private static final double LANDING_HEX_SPACING = 28.0;
    private static final double LANDING_HEX_ROW_HEIGHT = LANDING_HEX_SPACING * (Math.sqrt(3.0) * 0.5);
    private static final double LANDING_JITTER = 3.5;
    private static final double LANDING_MIN_MAJOR = 4.4;
    private static final double LANDING_MAX_MAJOR = 5.7;
    private static final double LANDING_MIN_MINOR = 4.0;
    private static final double LANDING_MAX_MINOR = 5.0;
    private static final double LANDING_MAX_REACH_SQ = (LANDING_MAX_MAJOR + 0.5) * (LANDING_MAX_MAJOR + 0.5);
    private static final double LANDING_CELL_REACH = LANDING_JITTER + LANDING_MAX_MAJOR + 0.5;
    private static final long LANDING_SALT = 0x6B43A9D1E52F7C83L;

    public record LakeArcSurvey(int shallowLakeColumns, int landingGapColumns, int maxContiguousGapRun) {}

    private LakePlantDecorator() {}

    /**
     * Pure calm-lake shore predicate for V06 boat-landing clearance: strictly requires a calm lake
     * ({@code column.lake() && !column.river()}) with gentle shore slope ({@code <= 0.24}) and shallow
     * water depth {@code 1..2}. Never treats biome {@code RIVER} alone as a flowing river or a lake.
     */
    public static boolean isCalmShallowLakeShore(TerrainEngine.Column column) {
        if (!column.lake() || column.river() || column.slope() > 0.24) return false;
        int depth = column.waterLevel() - column.height();
        return depth >= 1 && depth <= 2;
    }

    /**
     * Pure stateless world-space selector for V06 boat-landing open sectors (6–12 blocks wide):
     * uses a rotated hexagonal lattice of non-overlapping organic ovals (diameter 8.0–11.4 blocks,
     * minimum separation >= 6.7 blocks) so every calm shallow lake arc gets coherent open water
     * boat landings while leaving ~89% of the shoreline naturally reed-fringed.
     */
    public static boolean isBoatLandingGap(long seed, int x, int z) {
        long gridSeed = TerrainNoise.mix(seed ^ LANDING_SALT);
        double phi = TerrainNoise.unit(gridSeed) * (Math.PI * 2.0);
        double cosP = Math.cos(phi);
        double sinP = Math.sin(phi);
        double shiftX = TerrainNoise.unit(TerrainNoise.mix(gridSeed + 1L)) * LANDING_HEX_SPACING;
        double shiftZ = TerrainNoise.unit(TerrainNoise.mix(gridSeed + 2L)) * LANDING_HEX_ROW_HEIGHT;

        double rx = x * cosP + z * sinP + shiftX;
        double rz = -x * sinP + z * cosP + shiftZ;
        long q0 = (long) Math.floor(rz / LANDING_HEX_ROW_HEIGHT);

        for (int rowOff = 0; rowOff <= 1; rowOff++) {
            long q = q0 + rowOff;
            double rowZ = q * LANDING_HEX_ROW_HEIGHT;
            if (Math.abs(rz - rowZ) > LANDING_CELL_REACH) continue;

            double xShift = (q & 1L) * (LANDING_HEX_SPACING * 0.5);
            long p0 = (long) Math.floor((rx - xShift) / LANDING_HEX_SPACING);
            for (int colOff = 0; colOff <= 1; colOff++) {
                long p = p0 + colOff;
                double colX = p * LANDING_HEX_SPACING + xShift;
                if (Math.abs(rx - colX) > LANDING_CELL_REACH) continue;

                long cellBits = TerrainNoise.hash(gridSeed ^ 0x3C6EF372FE94F82BL, p, q);
                double jx = (TerrainNoise.unit(TerrainNoise.mix(cellBits + 1L)) * 2.0 - 1.0) * LANDING_JITTER;
                double jz = (TerrainNoise.unit(TerrainNoise.mix(cellBits + 2L)) * 2.0 - 1.0) * LANDING_JITTER;
                double dx = rx - (colX + jx);
                double dz = rz - (rowZ + jz);
                if (dx * dx + dz * dz > LANDING_MAX_REACH_SQ) continue;

                double theta = TerrainNoise.unit(TerrainNoise.mix(cellBits + 3L)) * Math.PI;
                double cosT = Math.cos(theta);
                double sinT = Math.sin(theta);
                double u = dx * cosT + dz * sinT;
                double v = -dx * sinT + dz * cosT;
                double semiMajor = LANDING_MIN_MAJOR
                    + TerrainNoise.unit(TerrainNoise.mix(cellBits + 4L)) * (LANDING_MAX_MAJOR - LANDING_MIN_MAJOR);
                double semiMinor = LANDING_MIN_MINOR
                    + TerrainNoise.unit(TerrainNoise.mix(cellBits + 5L)) * (LANDING_MAX_MINOR - LANDING_MIN_MINOR);
                if ((u * u) / (semiMajor * semiMajor) + (v * v) / (semiMinor * semiMinor) <= 1.0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Pure survey helper summarizing shallow calm-lake arc coverage and boat-landing gap width. */
    public static LakeArcSurvey surveyLakeArc(TerrainEngine terrain, long seed,
                                              int minX, int maxX, int minZ, int maxZ) {
        boolean enabled = terrain.settings().waterWindTracesEnabled();
        int shallow = 0;
        int gaps = 0;
        int maxRun = 0;
        for (int z = minZ; z <= maxZ; z++) {
            int rowRun = 0;
            for (int x = minX; x <= maxX; x++) {
                TerrainEngine.Column col = terrain.sample(x, z);
                if (isCalmShallowLakeShore(col)) {
                    shallow++;
                    if (enabled && isBoatLandingGap(seed, x, z)) {
                        gaps++;
                        rowRun++;
                        if (rowRun > maxRun) maxRun = rowRun;
                    } else {
                        rowRun = 0;
                    }
                } else {
                    rowRun = 0;
                }
            }
        }
        return new LakeArcSurvey(shallow, gaps, maxRun);
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed) {
        var settings = terrain.settings();
        if (settings.landscape().lakePlantDensity() == 0) return;
        boolean waterWindTraces = settings.waterWindTracesEnabled();
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                ColumnBlocks blocks = columns[z * 16 + x];
                TerrainEngine.Column column = blocks.terrainColumn();
                if (!column.lake() && !column.river() && !LakePlants.wetland(column.biome())) continue;
                int depth = column.waterLevel() - column.height();
                if (depth < 1 || depth > 4) continue;
                int bx = x0 + x;
                int bz = z0 + z;
                if (!WetlandBlocks.suitableSediment(chunk.getBlockState(pos.set(bx, column.height(), bz)))) continue;

                var patch = LakePlants.sample(settings, seed, bx, bz, column);
                boolean landingGap = waterWindTraces
                    && isCalmShallowLakeShore(column)
                    && isBoatLandingGap(seed, bx, bz);
                if (!landingGap && patch.rush() && blocks.isFullWaterCap() &&
                    placeRush(chunk, pos, bx, column.waterLevel(), bz, patch.age(), patch.count(),
                        patch.cattail() ? WetlandBlocks.CATTAIL : WetlandBlocks.REED)) continue;

                Block plant = switch (patch.flower()) {
                    case PINK -> WetlandBlocks.PINK_LOTUS;
                    case WHITE -> WetlandBlocks.WHITE_LOTUS;
                    case BLOOM -> WetlandBlocks.BLOOMING_LILY_PAD;
                    case LILY -> Blocks.LILY_PAD;
                    case NONE -> null;
                };
                if (plant != null && (!column.lake() || column.river() || !settings.scenicDetailEnabled()
                        || chunk.getBlockState(pos.set(bx, column.waterLevel(), bz)).is(Blocks.WATER))) {
                    setIf(chunk, pos.set(bx, column.waterLevel() + 1, bz), plant.defaultBlockState(), false);
                }
                if (patch.greens()) {
                    setIf(chunk, pos.set(bx, column.height() + 1, bz), Blocks.SEAGRASS.defaultBlockState(), true);
                }
            }
        }
    }

    private static boolean placeRush(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int y, int z, int age, int count, Block plant) {
        if (chunk.isOutsideBuildHeight(y + age) || !chunk.getBlockState(pos.set(x, y, z)).is(Blocks.WATER)) return false;
        for (int i = 1; i <= age; i++) {
            if (!chunk.getBlockState(pos.set(x, y + i, z)).isAir()) return false;
        }
        int style = WetlandBlocks.reedStyle(x, z);
        for (int i = 0; i <= age; i++) {
            chunk.setBlockState(pos.set(x, y + i, z), WetlandBlocks.reedSegment(plant, age, i, count, style));
        }
        return true;
    }

    private static void setIf(ChunkAccess chunk, BlockPos pos, BlockState plant, boolean underwater) {
        BlockState old = chunk.getBlockState(pos);
        if (underwater ? old.is(Blocks.WATER) : old.isAir()) chunk.setBlockState(pos, plant);
    }
}
