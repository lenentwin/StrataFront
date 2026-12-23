package dev.stratafront.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class MountainLithologyAndContouringTest {
    private static final long SEED = 42L;

    @BeforeAll
    static void bootMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static TerrainSettings loadOverworldPreset() {
        try (var stream = MountainLithologyAndContouringTest.class.getResourceAsStream(
            "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator").getAsJsonObject("biome_source").getAsJsonObject("settings");
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void v3MountainsExcludeOrangeCalciteDioriteAndShowCoherentContouring() {
        TerrainEngine engine = new TerrainEngine(SEED, loadOverworldPreset());
        Set<Block> forbiddenOnV3Mountains = Set.of(
            Blocks.TERRACOTTA,
            Blocks.RED_SANDSTONE,
            Blocks.PACKED_MUD,
            Blocks.GRANITE,
            Blocks.CALCITE,
            Blocks.DIORITE
        );
        Set<Block> darkContourBlocks = Set.of(Blocks.DEEPSLATE, Blocks.SMOOTH_BASALT, Blocks.TUFF);

        int mountainChecked = 0;
        int forbiddenBedrockHits = 0;
        int forbiddenSurfaceHits = 0;
        int couloirSamples = 0;
        int couloirDark = 0;
        int ridgeSamples = 0;
        int ridgeDark = 0;

        int runChecks = 0;
        int sameBlockNeighbors = 0;

        // Locate a major mountain massif quickly using coarse preview so we test densely inside a real range
        // without thrashing AlpineErosionTiles across unrelated lowland cells.
        int peakX = 0;
        int peakZ = 0;
        int bestH = Integer.MIN_VALUE;
        TerrainEngine.setCoarsePreview(true);
        try {
            for (int z = -4000; z <= 4000; z += 200) {
                for (int x = -4000; x <= 4000; x += 200) {
                    int h = engine.sample(x, z).height();
                    if (h > bestH) {
                        bestH = h;
                        peakX = x;
                        peakZ = z;
                    }
                }
            }
        } finally {
            TerrainEngine.setCoarsePreview(false);
        }

        for (int z = peakZ - 640; z <= peakZ + 640; z += 16) {
            for (int x = peakX - 640; x <= peakX + 640; x += 16) {
                TerrainEngine.Column col = engine.sample(x, z);
                BiomeKind b = col.biome();
                if (col.height() < 145 || col.slope() < 0.35 || col.river() || col.lake()) {
                    continue;
                }
                if (b == BiomeKind.WHITE_CLIFFS
                    || b == BiomeKind.BRYCE_HOODOOS
                    || b == BiomeKind.TSINGY_SPIRES
                    || b == BiomeKind.VOLCANIC_CALDERA
                    || b == BiomeKind.SEA_CLIFFS
                    || b == BiomeKind.BADLANDS
                    || b == BiomeKind.WOODED_BADLANDS) {
                    continue;
                }

                BlockState rock = ColumnBlocks.bedrockMaterial(engine, x, col.height(), z, col);
                BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, SEED, col, x, z).surface();
                mountainChecked++;
                if (forbiddenOnV3Mountains.contains(rock.getBlock())) {
                    forbiddenBedrockHits++;
                }
                if (forbiddenOnV3Mountains.contains(surf.getBlock())) {
                    forbiddenSurfaceHits++;
                }

                double inc = engine.mountainIncisionAt(x, z);
                if (inc > 0.30) {
                    couloirSamples++;
                    if (darkContourBlocks.contains(rock.getBlock())) couloirDark++;
                } else if (inc < 0.05 && col.height() > 210) {
                    ridgeSamples++;
                    if (darkContourBlocks.contains(rock.getBlock())) ridgeDark++;
                }

                // Check local coherence across 3-block horizontal step (non-dalmatian large strata)
                TerrainEngine.Column colN = engine.sample(x + 3, z);
                if (colN.height() >= 145 && colN.slope() >= 0.35 && colN.biome() == b) {
                    BlockState rockN = ColumnBlocks.bedrockMaterial(engine, x + 3, colN.height(), z, colN);
                    runChecks++;
                    if (rockN.getBlock() == rock.getBlock()) {
                        sameBlockNeighbors++;
                    }
                }
            }
        }

        double coherence = runChecks > 0 ? (double) sameBlockNeighbors / runChecks : 0.0;
        double couloirDarkRate = couloirSamples > 0 ? (double) couloirDark / couloirSamples : 0.0;
        double ridgeDarkRate = ridgeSamples > 0 ? (double) ridgeDark / ridgeSamples : 0.0;

        System.out.printf("V3LithologyAudit checked=%d forbiddenBedrock=%d forbiddenSurface=%d coherence3blk=%.1f%% couloirDark=%.1f%%(%d) ridgeDark=%.1f%%(%d)%n",
            mountainChecked, forbiddenBedrockHits, forbiddenSurfaceHits,
            coherence * 100.0, couloirDarkRate * 100.0, couloirSamples, ridgeDarkRate * 100.0, ridgeSamples);

        assertTrue(mountainChecked >= 80, "Expected substantial mountain samples, got " + mountainChecked);
        assertEquals(0, forbiddenBedrockHits, "Found forbidden orange/calcite/diorite bedrock on v3 mountains");
        assertEquals(0, forbiddenSurfaceHits, "Found forbidden orange/calcite/diorite surface on v3 mountains");
        assertTrue(coherence >= 0.72, "Strata must be large and coherent (non-dalmatian), 3-block match=" + coherence);
        if (couloirSamples >= 5 && ridgeSamples >= 10) {
            assertTrue(couloirDarkRate > ridgeDarkRate,
                "3D contouring must shade incised couloirs darker than exposed ridges: couloir="
                    + couloirDarkRate + " ridge=" + ridgeDarkRate);
        }
    }
}
