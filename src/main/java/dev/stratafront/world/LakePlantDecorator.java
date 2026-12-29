package dev.stratafront.world;

import dev.stratafront.terrain.LakePlants;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.wetland.WetlandBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class LakePlantDecorator {
    private static final double LANDING_HEX_SPACING = 28.0;
    private static final double LANDING_HEX_ROW_HEIGHT = 28.0 * (Math.sqrt(3.0) * 0.5);
    private static final double LANDING_JITTER = 3.5;
    private static final double LANDING_MIN_MAJOR = 4.4;
    private static final double LANDING_MAX_MAJOR = 5.7;
    private static final double LANDING_MIN_MINOR = 4.0;
    private static final double LANDING_MAX_MINOR = 5.0;
    private static final double LANDING_MAX_REACH_SQ = 38.440000000000005;
    private static final double LANDING_CELL_REACH = 9.7;
    private static final long LANDING_SALT = 7729208104456256643L;

    private LakePlantDecorator() {
    }

    public static boolean isCalmShallowLakeShore(TerrainEngine.Column column) {
        if (column.lake() && !column.river() && !(column.slope() > 0.24)) {
            int depth = column.waterLevel() - column.height();
            return depth >= 1 && depth <= 2;
        } else {
            return false;
        }
    }

    public static boolean isBoatLandingGap(long seed, int x, int z) {
        long gridSeed = TerrainNoise.mix(seed ^ 7729208104456256643L);
        double phi = TerrainNoise.unit(gridSeed) * (Math.PI * 2);
        double cosP = Math.cos(phi);
        double sinP = Math.sin(phi);
        double shiftX = TerrainNoise.unit(TerrainNoise.mix(gridSeed + 1L)) * 28.0;
        double shiftZ = TerrainNoise.unit(TerrainNoise.mix(gridSeed + 2L)) * LANDING_HEX_ROW_HEIGHT;
        double rx = x * cosP + z * sinP + shiftX;
        double rz = -x * sinP + z * cosP + shiftZ;
        long q0 = (long)Math.floor(rz / LANDING_HEX_ROW_HEIGHT);

        for (int rowOff = 0; rowOff <= 1; rowOff++) {
            long q = q0 + rowOff;
            double rowZ = q * LANDING_HEX_ROW_HEIGHT;
            if (!(Math.abs(rz - rowZ) > 9.7)) {
                double xShift = (q & 1L) * 14.0;
                long p0 = (long)Math.floor((rx - xShift) / 28.0);

                for (int colOff = 0; colOff <= 1; colOff++) {
                    long p = p0 + colOff;
                    double colX = p * 28.0 + xShift;
                    if (!(Math.abs(rx - colX) > 9.7)) {
                        long cellBits = TerrainNoise.hash(gridSeed ^ 4354685564936845355L, p, q);
                        double jx = (TerrainNoise.unit(TerrainNoise.mix(cellBits + 1L)) * 2.0 - 1.0) * 3.5;
                        double jz = (TerrainNoise.unit(TerrainNoise.mix(cellBits + 2L)) * 2.0 - 1.0) * 3.5;
                        double dx = rx - (colX + jx);
                        double dz = rz - (rowZ + jz);
                        if (!(dx * dx + dz * dz > 38.440000000000005)) {
                            double theta = TerrainNoise.unit(TerrainNoise.mix(cellBits + 3L)) * Math.PI;
                            double cosT = Math.cos(theta);
                            double sinT = Math.sin(theta);
                            double u = dx * cosT + dz * sinT;
                            double v = -dx * sinT + dz * cosT;
                            double semiMajor = 4.4 + TerrainNoise.unit(TerrainNoise.mix(cellBits + 4L)) * 1.2999999999999998;
                            double semiMinor = 4.0 + TerrainNoise.unit(TerrainNoise.mix(cellBits + 5L)) * 1.0;
                            if (u * u / (semiMajor * semiMajor) + v * v / (semiMinor * semiMinor) <= 1.0) {
                                return true;
                            }
                        }
                    }
                }
            }
        }

        return false;
    }

    public static LakePlantDecorator.LakeArcSurvey surveyLakeArc(TerrainEngine terrain, long seed, int minX, int maxX, int minZ, int maxZ) {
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
                        if (++rowRun > maxRun) {
                            maxRun = rowRun;
                        }
                    } else {
                        rowRun = 0;
                    }
                } else {
                    rowRun = 0;
                }
            }
        }

        return new LakePlantDecorator.LakeArcSurvey(shallow, gaps, maxRun);
    }

    @FunctionalInterface
    public interface LakePlantSink {
        void accept(int y, BlockState state);
    }

    /**
     * Chunk-free deterministic lake/wetland plant sampler for LOD/SGVK renderers.
     * Mirrors {@link #place} including reeds, cattails, lotuses, lily pads, seagrass, and V06 landing gaps.
     */
    public static void sampleColumn(
        TerrainEngine terrain,
        long seed,
        int x,
        int z,
        TerrainEngine.Column column,
        BlockState bedBlock,
        boolean fullWaterCap,
        LakePlantSink sink
    ) {
        TerrainSettings settings = terrain.settings();
        if (settings.landscape().lakePlantDensity() == 0.0 || column == null || bedBlock == null || sink == null) {
            return;
        }
        if (!column.lake() && !column.river() && !LakePlants.wetland(column.biome())) {
            return;
        }
        if (settings.isV4OrLater()
            && (terrain.wonderAt(x, z).present()
                || column.biome() == dev.stratafront.terrain.BiomeKind.SALT_DESERT
                || (column.biome() == dev.stratafront.terrain.BiomeKind.YELLOWSTONE_BASIN && terrain.yellowstoneAt(x, z).present()))) {
            return;
        }
        int depth = column.waterLevel() - column.height();
        if (depth < 1 || depth > 4 || !WetlandBlocks.suitableSediment(bedBlock)) {
            return;
        }
        int maxY = terrain.bounds().maxY();
        boolean waterWindTraces = settings.waterWindTracesEnabled();
        LakePlants.Patch patch = settings.riverReworkEnabled() && depth == 1 && column.river()
            ? LakePlants.sample(
                settings,
                seed,
                x,
                z,
                column,
                () -> fullWaterCap && (
                    LakePlants.riverFringe(column.waterLevel(), off -> terrain.sample(x + off, z))
                        || LakePlants.riverFringe(column.waterLevel(), off -> terrain.sample(x, z + off))
                )
            )
            : LakePlants.sample(settings, seed, x, z, column);
        boolean landingGap = waterWindTraces && isCalmShallowLakeShore(column) && isBoatLandingGap(seed, x, z);
        if (!landingGap && patch.rush() && fullWaterCap && column.waterLevel() + patch.age() <= maxY) {
            Block plant = patch.cattail() ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
            int style = WetlandBlocks.reedStyle(x, z);
            for (int i = 0; i <= patch.age(); i++) {
                sink.accept(column.waterLevel() + i, WetlandBlocks.reedSegment(plant, patch.age(), i, patch.count(), style));
            }
            return;
        }
        Block flower = switch (patch.flower()) {
            case PINK -> WetlandBlocks.PINK_LOTUS;
            case WHITE -> WetlandBlocks.WHITE_LOTUS;
            case BLOOM -> WetlandBlocks.BLOOMING_LILY_PAD;
            case LILY -> Blocks.LILY_PAD;
            case NONE -> null;
        };
        boolean slopedRiverCap = settings.isV3OrLater() && column.river() && !column.lake() && !fullWaterCap;
        if (flower != null && !slopedRiverCap && column.waterLevel() + 1 <= maxY) {
            sink.accept(column.waterLevel() + 1, flower.defaultBlockState());
        }
        if (patch.greens() && (!slopedRiverCap || depth > 1) && column.height() + 1 <= maxY) {
            sink.accept(column.height() + 1, Blocks.SEAGRASS.defaultBlockState());
        }
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed) {
        TerrainSettings settings = terrain.settings();
        if (settings.landscape().lakePlantDensity() != 0.0) {
            boolean waterWindTraces = settings.waterWindTracesEnabled();
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            MutableBlockPos pos = new MutableBlockPos();

            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    ColumnBlocks blocks = columns[z * 16 + x];
                    TerrainEngine.Column column = blocks.terrainColumn();
                    if (column.lake() || column.river() || LakePlants.wetland(column.biome())) {
                        int depth = column.waterLevel() - column.height();
                        if (depth >= 1 && depth <= 4) {
                            int bx = x0 + x;
                            int bz = z0 + z;
                            if (settings.isV4OrLater()
                                && (terrain.wonderAt(bx, bz).present()
                                    || column.biome() == dev.stratafront.terrain.BiomeKind.SALT_DESERT
                                    || (column.biome() == dev.stratafront.terrain.BiomeKind.YELLOWSTONE_BASIN && terrain.yellowstoneAt(bx, bz).present()))) {
                                continue;
                            }
                            if (WetlandBlocks.suitableSediment(chunk.getBlockState(pos.set(bx, column.height(), bz)))) {
                                LakePlants.Patch patch = settings.riverReworkEnabled() && depth == 1 && column.river()
                                    ? LakePlants.sample(
                                        settings,
                                        seed,
                                        bx,
                                        bz,
                                        column,
                                        () -> blocks.isFullWaterCap() && riverFringe(terrain, columns, x0, z0, bx - x0, bz - z0, column.waterLevel())
                                    )
                                    : LakePlants.sample(settings, seed, bx, bz, column);
                                boolean landingGap = waterWindTraces && isCalmShallowLakeShore(column) && isBoatLandingGap(seed, bx, bz);
                                if (landingGap
                                    || !patch.rush()
                                    || !blocks.isFullWaterCap()
                                    || !placeRush(
                                        chunk,
                                        pos,
                                        bx,
                                        column.waterLevel(),
                                        bz,
                                        patch.age(),
                                        patch.count(),
                                        patch.cattail() ? WetlandBlocks.CATTAIL : WetlandBlocks.REED
                                    )) {
                                    Block plant = switch (patch.flower()) {
                                        case PINK -> WetlandBlocks.PINK_LOTUS;
                                        case WHITE -> WetlandBlocks.WHITE_LOTUS;
                                        case BLOOM -> WetlandBlocks.BLOOMING_LILY_PAD;
                                        case LILY -> Blocks.LILY_PAD;
                                        case NONE -> null;
                                    };
                                    boolean slopedRiverCap = settings.isV3OrLater()
                                        && column.river()
                                        && !column.lake()
                                        && !blocks.isFullWaterCap();
                                    if (plant != null
                                        && !slopedRiverCap
                                        && (
                                            !column.lake()
                                                || column.river()
                                                || !settings.scenicDetailEnabled()
                                                || chunk.getBlockState(pos.set(bx, column.waterLevel(), bz)).is(Blocks.WATER)
                                        )) {
                                        setIf(chunk, pos.set(bx, column.waterLevel() + 1, bz), plant.defaultBlockState(), false);
                                    }

                                    if (patch.greens() && (!slopedRiverCap || depth > 1)) {
                                        setIf(chunk, pos.set(bx, column.height() + 1, bz), Blocks.SEAGRASS.defaultBlockState(), true);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean riverFringe(TerrainEngine terrain, ColumnBlocks[] columns, int x0, int z0, int x, int z, int head) {
        return LakePlants.riverFringe(head, offset -> columnAt(terrain, columns, x0, z0, x + offset, z))
            || LakePlants.riverFringe(head, offset -> columnAt(terrain, columns, x0, z0, x, z + offset));
    }

    private static TerrainEngine.Column columnAt(TerrainEngine terrain, ColumnBlocks[] columns, int x0, int z0, int x, int z) {
        return x >= 0 && x < 16 && z >= 0 && z < 16 ? columns[z * 16 + x].terrainColumn() : terrain.sample(x0 + x, z0 + z);
    }

    private static boolean placeRush(ChunkAccess chunk, MutableBlockPos pos, int x, int y, int z, int age, int count, Block plant) {
        if (!chunk.isOutsideBuildHeight(y + age) && chunk.getBlockState(pos.set(x, y, z)).is(Blocks.WATER)) {
            for (int i = 1; i <= age; i++) {
                if (!chunk.getBlockState(pos.set(x, y + i, z)).isAir()) {
                    return false;
                }
            }

            int style = WetlandBlocks.reedStyle(x, z);

            for (int i = 0; i <= age; i++) {
                chunk.setBlockState(pos.set(x, y + i, z), WetlandBlocks.reedSegment(plant, age, i, count, style));
            }

            return true;
        } else {
            return false;
        }
    }

    private static void setIf(ChunkAccess chunk, BlockPos pos, BlockState plant, boolean underwater) {
        BlockState old = chunk.getBlockState(pos);
        if (underwater ? old.is(Blocks.WATER) : old.isAir()) {
            chunk.setBlockState(pos, plant);
        }
    }

    public record LakeArcSurvey(int shallowLakeColumns, int landingGapColumns, int maxContiguousGapRun) {
    }
}
