package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.wetland.WetlandBlocks;
import net.minecraft.core.BlockPos;

import static dev.stratafront.terrain.WorldOption.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

final class LakePlantDecorator {
    private LakePlantDecorator() {}

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed) {
        double density = terrain.settings().landscape().lakePlantDensity();
        if (density == 0) return;
        var settings = terrain.settings();
        var ecology = settings.natural();
        double cattailShare = Math.clamp(settings.option(CATTAIL_SHARE) * 0.5, 0, 1);
        double lotusShare = Math.clamp(settings.option(LOTUS_SHARE) * 0.71, 0, 1);
        double greens = settings.option(SUBMERGED_GREENS);
        int maxHeight = (int) Math.clamp(settings.option(REED_HEIGHT), 0, 3);
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                TerrainEngine.Column column = columns[z * 16 + x].terrainColumn();
                boolean isLake = column.lake();
                boolean isRiver = column.river();
                boolean isWetland = column.biome() == BiomeKind.SWAMP
                    || column.biome() == BiomeKind.MANGROVE_SWAMP
                    || column.biome() == BiomeKind.DESERT_OASIS;
                if (!isLake && !isRiver && !isWetland) continue;

                int depth = column.waterLevel() - column.height();
                if (depth < 1 || depth > 4) continue;
                int bx = x0 + x;
                int bz = z0 + z;
                BlockState ground = chunk.getBlockState(pos.set(bx, column.height(), bz));
                if (!WetlandBlocks.suitableSediment(ground)) continue;

                long bits = hash(seed, bx, bz);
                double roll = unit(bits);
                double temp = column.temperature();
                double wetness = Math.clamp((column.humidity() + 0.78) * 0.66, 0.08, 1.0);
                double bedPatch = patch(seed + 83, bx, bz, 6);
                double macroPatch = patch(seed + 419, bx, bz, 18);
                double colony = isLake ? Math.max(column.lakeFlora(), macroPatch * 0.65)
                    : (isWetland ? Math.max(0.55, macroPatch) : macroPatch);

                // Clumpy reed & cattail colonies in 1-block-deep sheltered water (lakes, river edges, swamps)
                if (maxHeight > 0 && depth == 1 && temp > -0.68 && ecology.reedDensity() > 0
                    && columns[z * 16 + x].isFullWaterCap()) {
                    double thicketMask = bedPatch * 0.65 + macroPatch * 0.35;
                    double threshold = isWetland ? 0.34 : (isLake ? 0.38 : 0.48);
                    if (colony > 0.08 && thicketMask > threshold) {
                        double clumpStrength = Math.clamp((thicketMask - threshold) / (1.0 - threshold), 0.0, 1.0);
                        double baseProb = (0.32 + 0.64 * clumpStrength) * Math.min(1.0, 0.45 + colony * 0.85) * Math.max(0.45, wetness);
                        if (roll < coverage(baseProb * 1.45, density, ecology.reedDensity())) {
                            double speciesPatch = patch(seed + 911, bx, bz, 9);
                            boolean cattail = temp > -0.28 && wetness > 0.28
                                && (speciesPatch * 0.65 + unit(mix(bits + 859)) * 0.35) < cattailShare + 0.12;
                            // Core of colony grows taller and denser (count 2..4); fringes taper smoothly (count 1..2)
                            int count = 1 + (int) Math.floor(clumpStrength * 2.6 + unit(mix(bits + 313)) * 1.35);
                            count = Math.clamp(count, 1, 4);
                            int ageCap = maxHeight - 1;
                            int age = ageCap <= 0 ? 0 : Math.clamp(
                                (int) Math.floor(clumpStrength * (ageCap + 0.7) + unit(mix(bits + 521)) * 0.9),
                                0, ageCap);
                            if (placeRush(chunk, pos, bx, column.waterLevel(), bz, age, count,
                                cattail ? WetlandBlocks.CATTAIL : WetlandBlocks.REED)) continue;
                        }
                    }
                }

                if (!isLake && !isWetland) continue;

                if (depth <= 3 && colony > 0.12 && temp > -0.40 && wetness >= 0.30 &&
                    unit(mix(bits)) < coverage(0.19 * colony * wetness, density, ecology.lotusDensity())) {
                    double bloom = unit(mix(bits + 973));
                    BlockState plant;
                    if (temp > 0.02 && wetness > 0.37 && bloom < lotusShare) {
                        plant = (temp + wetness + bloom > 1.04 ? WetlandBlocks.PINK_LOTUS :
                            WetlandBlocks.WHITE_LOTUS).defaultBlockState();
                    } else if (bloom < 0.75) {
                        plant = WetlandBlocks.BLOOMING_LILY_PAD.defaultBlockState();
                    } else {
                        plant = Blocks.LILY_PAD.defaultBlockState();
                    }
                    setIf(chunk, pos.set(bx, column.waterLevel() + 1, bz), plant, false);
                }
                if (temp > -0.55 && bedPatch > 0.44 &&
                    roll < coverage(0.077 * bedPatch * wetness / Math.sqrt(depth), density, ecology.littoralDensity() * greens)) {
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

    private static double coverage(double probability, double density, double groupDensity) {
        return groupDensity <= 0 ? 0 : -Math.expm1(-probability * density * groupDensity);
    }

    private static double patch(long seed, int x, int z, int scale) {
        int u = Math.floorDiv(x, scale);
        int v = Math.floorDiv(z, scale);
        double sx = smooth((x - u * scale) / (double) scale);
        double sz = smooth((z - v * scale) / (double) scale);
        double a = unit(hash(seed, u, v));
        double b = unit(hash(seed, u + 1, v));
        double c = unit(hash(seed, u, v + 1));
        double d = unit(hash(seed, u + 1, v + 1));
        return (a + (b - a) * sx) * (1 - sz) + (c + (d - c) * sx) * sz;
    }

    private static double smooth(double value) {
        return value * value * (3 - 2 * value);
    }

    private static long hash(long seed, int x, int z) {
        return mix(seed ^ x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L);
    }

    private static long mix(long bits) {
        bits = (bits ^ (bits >>> 30)) * 0xbf58476d1ce4e5b9L;
        bits = (bits ^ (bits >>> 27)) * 0x94d049bb133111ebL;
        return bits ^ (bits >>> 31);
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }
}
