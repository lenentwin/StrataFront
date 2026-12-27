package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldOption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class MeadowFlowers {
    private static final int CURVATURE_STEP = 6;

    // Lazy holder so pure unit tests calling hollowCue(...) do not initialize Minecraft Blocks.
    private static final class Palette {
        static final BlockState[] MIX = {
            Blocks.DANDELION.defaultBlockState(), Blocks.POPPY.defaultBlockState(), Blocks.OXEYE_DAISY.defaultBlockState(),
            Blocks.CORNFLOWER.defaultBlockState(), Blocks.AZURE_BLUET.defaultBlockState(), Blocks.ALLIUM.defaultBlockState()
        };
    }

    private MeadowFlowers() {}

    /**
     * Chunk-free deterministic meadow flower sampler for LOD/SGVK renderers.
     * Mirrors {@link #place} including V05 hollow meadow drifts.
     */
    public static BlockState sampleColumn(
        TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column column, BlockState ground
    ) {
        double density = terrain.settings().option(WorldOption.MEADOW_FLOWERS);
        if (density == 0.0 || column == null || ground == null || !ground.is(Blocks.GRASS_BLOCK)) {
            return null;
        }
        BiomeKind biome = column.biome();
        if (biome != BiomeKind.PLAINS && biome != BiomeKind.MEADOW && biome != BiomeKind.FLOWER_FOREST
            && biome != BiomeKind.YOSEMITE_VALLEY && biome != BiomeKind.DESERT_OASIS
            && biome != BiomeKind.WHITE_CLIFFS && biome != BiomeKind.ALPINE_VALLEY) {
            return null;
        }
        if (column.height() <= column.waterLevel() || column.slope() > 0.46) {
            return null;
        }
        boolean drifts = terrain.settings().naturalMeadowsEnabled();
        MeadowPatches patches = new MeadowPatches(seed, density, drifts);
        boolean hollowDrifts = drifts && terrain.settings().waterWindTracesEnabled();
        int flower = hollowDrifts
            ? patches.flower(x, z, column.slope(), hollowCue(terrain, x, z, column))
            : patches.flower(x, z, column.slope());
        return flower == MeadowPatches.NONE ? null : Palette.MIX[flower];
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed) {
        place(chunk, terrain, columns, seed, false);
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed, boolean drifts) {
        double density = terrain.settings().option(WorldOption.MEADOW_FLOWERS);
        if (density == 0) return;
        MeadowPatches patches = new MeadowPatches(seed, density, drifts);
        boolean hollowDrifts = drifts && terrain.settings().waterWindTracesEnabled();
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                TerrainEngine.Column column = columns[z * 16 + x].terrainColumn();
                BiomeKind biome = column.biome();
                if (biome != BiomeKind.PLAINS && biome != BiomeKind.MEADOW && biome != BiomeKind.FLOWER_FOREST
                    && biome != BiomeKind.YOSEMITE_VALLEY && biome != BiomeKind.DESERT_OASIS
                    && biome != BiomeKind.WHITE_CLIFFS && biome != BiomeKind.ALPINE_VALLEY) continue;
                if (column.height() <= column.waterLevel() || column.slope() > 0.46) continue;
                int bx = x0 + x;
                int bz = z0 + z;
                int height = column.height();
                int flower = hollowDrifts
                    ? patches.flower(bx, bz, column.slope(), hollowCue(terrain, bx, bz, column))
                    : patches.flower(bx, bz, column.slope());
                if (flower == MeadowPatches.NONE ||
                    !chunk.getBlockState(pos.set(bx, height, bz)).is(Blocks.GRASS_BLOCK)) continue;
                pos.set(bx, height + 1, bz);
                if (chunk.getBlockState(pos).isAir()) {
                    chunk.setBlockState(pos, Palette.MIX[flower]);
                }
            }
        }
    }

    /**
     * Pure world-coordinate cue in {@code [-1, +1]} for V05 hollow meadow drifts:
     * positive along gentle concave drainage swales ({@code slope ~ 0.03..0.34}) with moderate moisture,
     * near zero or slightly restrained on very flat open plains ({@code slope < 0.025}),
     * and negative on convex ridge crests or soggy marsh/shore margins.
     */
    static double hollowCue(TerrainEngine terrain, int x, int z, TerrainEngine.Column column) {
        double slope = column.slope();
        int hEast = terrain.sample(x + CURVATURE_STEP, z).height();
        int hWest = terrain.sample(x - CURVATURE_STEP, z).height();
        int hSouth = terrain.sample(x, z + CURVATURE_STEP).height();
        int hNorth = terrain.sample(x, z - CURVATURE_STEP).height();
        double avg4 = 0.25 * (hEast + hWest + hSouth + hNorth);
        double concavity = Math.tanh((avg4 - column.height()) / 1.8);

        double gentleWindow = smoothstep(0.020, 0.055, slope) * (1.0 - smoothstep(0.30, 0.44, slope));
        double flatRestraint = 1.0 - smoothstep(0.012, 0.032, slope);

        double moistureScale = 0.72 + 0.38 * smoothstep(-0.35, 0.45, column.humidity());
        double downslopeMoisture = Math.max(
            smoothstep(0.05, 0.32, column.riverInfluence()) * (1.0 - smoothstep(0.45, 0.60, column.riverInfluence())),
            smoothstep(0.04, 0.22, column.lakeShoreline()) * (1.0 - smoothstep(0.28, 0.40, column.lakeShoreline()))
        );

        double cue;
        if (concavity >= 0.0) {
            cue = concavity * gentleWindow * moistureScale + 0.24 * downslopeMoisture * gentleWindow;
        } else {
            double crestWindow = 0.35 + 0.65 * gentleWindow;
            cue = concavity * crestWindow + 0.16 * downslopeMoisture * gentleWindow;
        }

        // Keep wide flat open plains calm and open for building.
        cue -= 0.18 * flatRestraint;

        // Soggy shore/marsh bottoms taper flowers back down to darker grass/shrubs.
        double soggy = Math.max(
            smoothstep(0.32, 0.62, column.lakeShoreline()),
            smoothstep(0.50, 0.82, column.riverInfluence())
        );
        if (soggy > 0.0) {
            cue = cue * (1.0 - soggy) - 0.85 * soggy;
        }

        return Math.clamp(cue, -1.0, 1.0);
    }

    private static double smoothstep(double edge0, double edge1, double value) {
        double t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
