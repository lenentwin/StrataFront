package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RegionalFloraRichnessTest {
    private static final long SEED = -7282931717569368816L;
    private static final int ORIGIN_X = 100;
    private static final int ORIGIN_Z = 100;
    private static final int PATCH = 64;
    private static final int TOTAL = PATCH * PATCH;
    private static final TerrainEngine.UndergroundRiver NO_UNDERGROUND =
        new TerrainEngine.UndergroundRiver(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, 0);

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static TerrainEngine.Column column(BiomeKind biome, double temp, double wet, double slope) {
        return new TerrainEngine.Column(
            80, 63, biome, temp, wet, slope,
            0.0, 0.0, 0.0, false,
            0.0, 0.0, 0.0,
            0, 0.0, 0.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            NO_UNDERGROUND, false, 0.0, 0.0
        );
    }

    private static Map<RegionalGroundCover.Cover, Integer> samplePatch(
        TerrainEngine.Column col, RegionalHabitat.Region region, BlockState ground, boolean assertSupported
    ) {
        Map<RegionalGroundCover.Cover, Integer> counts = new EnumMap<>(RegionalGroundCover.Cover.class);
        for (int dz = 0; dz < PATCH; dz++) {
            for (int dx = 0; dx < PATCH; dx++) {
                RegionalGroundCover.Cover cover = RegionalGroundCover.choose(
                    SEED, ORIGIN_X + dx, ORIGIN_Z + dz, col, region, ground
                );
                counts.merge(cover, 1, Integer::sum);
                if (assertSupported && cover != RegionalGroundCover.Cover.KEEP) {
                    assertTrue(
                        RegionalGroundCover.support(cover, ground),
                        () -> "Cover " + cover + " returned for " + region + " must be supported on " + ground
                    );
                }
            }
        }
        return counts;
    }

    private static double coverage(Map<RegionalGroundCover.Cover, Integer> counts) {
        return (TOTAL - counts.getOrDefault(RegionalGroundCover.Cover.KEEP, 0)) / (double) TOTAL;
    }

    private static int count(Map<RegionalGroundCover.Cover, Integer> counts, RegionalGroundCover.Cover cover) {
        return counts.getOrDefault(cover, 0);
    }

    @Test
    void steppeUsesFadedVanillaGrassAndFeatherGrassWithZeroDesertDryGrass() {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        Map<RegionalGroundCover.Cover, Integer> counts = samplePatch(
            column(BiomeKind.PLAINS, 0.05, -0.25, 0.08),
            RegionalHabitat.Region.STEPPE,
            grass,
            true
        );

        assertEquals(0, count(counts, RegionalGroundCover.Cover.DRY), "STEPPE must never place desert SHORT_DRY_GRASS");
        assertEquals(0, count(counts, RegionalGroundCover.Cover.TALL_DRY), "STEPPE must never place desert TALL_DRY_GRASS");
        assertEquals(0, count(counts, RegionalGroundCover.Cover.STONE_LICHEN), "STEPPE grass must never place STONE_LICHEN");

        double totalCoverage = coverage(counts);
        assertTrue(totalCoverage >= 0.45, "STEPPE coverage should be lush (>= 45%), got " + totalCoverage);

        double vanillaGrass = (count(counts, RegionalGroundCover.Cover.SHORT)
            + count(counts, RegionalGroundCover.Cover.TALL)) / (double) TOTAL;
        assertTrue(vanillaGrass >= 0.30, "STEPPE needs substantial vanilla SHORT/TALL grass (>= 30%), got " + vanillaGrass);
        assertTrue(count(counts, RegionalGroundCover.Cover.SHORT) > 0, "STEPPE should place vanilla SHORT_GRASS");
        assertTrue(count(counts, RegionalGroundCover.Cover.TALL) > 0, "STEPPE should place vanilla TALL_GRASS");
        assertTrue(count(counts, RegionalGroundCover.Cover.FEATHER_GRASS) > 0, "STEPPE should place FEATHER_GRASS clusters");
        assertTrue(count(counts, RegionalGroundCover.Cover.WORMWOOD) > 0, "STEPPE should place WORMWOOD accents");
    }

    @Test
    void savannaAndMediterraneanUseVanillaGrassWithZeroDesertDryGrass() {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();

        Map<RegionalGroundCover.Cover, Integer> savanna = samplePatch(
            column(BiomeKind.SAVANNA, 0.45, -0.10, 0.08),
            RegionalHabitat.Region.TALLGRASS_SAVANNA,
            grass,
            true
        );
        assertEquals(0, count(savanna, RegionalGroundCover.Cover.DRY), "TALLGRASS_SAVANNA must not use desert DRY grass");
        assertEquals(0, count(savanna, RegionalGroundCover.Cover.TALL_DRY), "TALLGRASS_SAVANNA must not use desert TALL_DRY grass");
        assertTrue(coverage(savanna) >= 0.55, "TALLGRASS_SAVANNA should be lush (>= 55%), got " + coverage(savanna));
        double savannaGrasses = (count(savanna, RegionalGroundCover.Cover.TALL)
            + count(savanna, RegionalGroundCover.Cover.SHORT)
            + count(savanna, RegionalGroundCover.Cover.FEATHER_GRASS)) / (double) TOTAL;
        assertTrue(savannaGrasses >= 0.48, "TALLGRASS_SAVANNA grass share too low: " + savannaGrasses);

        Map<RegionalGroundCover.Cover, Integer> med = samplePatch(
            column(BiomeKind.SAVANNA, 0.35, 0.0, 0.08),
            RegionalHabitat.Region.MEDITERRANEAN_SCRUBLAND,
            grass,
            true
        );
        assertEquals(0, count(med, RegionalGroundCover.Cover.DRY), "MEDITERRANEAN_SCRUBLAND must not use desert DRY grass");
        assertEquals(0, count(med, RegionalGroundCover.Cover.TALL_DRY), "MEDITERRANEAN_SCRUBLAND must not use desert TALL_DRY grass");
        assertTrue(coverage(med) >= 0.45, "MEDITERRANEAN_SCRUBLAND coverage too low: " + coverage(med));
        assertTrue(count(med, RegionalGroundCover.Cover.SHORT) > 0);
        assertTrue(count(med, RegionalGroundCover.Cover.JUNIPER) > 0);
        assertTrue(count(med, RegionalGroundCover.Cover.WORMWOOD) > 0);
    }

    @Test
    void snowBlockSupportMatchesRegionalPlantsSubstrate() {
        BlockState snow = Blocks.SNOW_BLOCK.defaultBlockState();
        assertTrue(RegionalGroundCover.support(RegionalGroundCover.Cover.ALPINE_TUFT, snow));
        assertTrue(RegionalGroundCover.support(RegionalGroundCover.Cover.TUNDRA_SHRUB, snow));
        assertTrue(RegionalGroundCover.support(RegionalGroundCover.Cover.JUNIPER, snow));

        assertFalse(RegionalGroundCover.support(RegionalGroundCover.Cover.SHORT, snow));
        assertFalse(RegionalGroundCover.support(RegionalGroundCover.Cover.TALL, snow));
        assertFalse(RegionalGroundCover.support(RegionalGroundCover.Cover.FEATHER_GRASS, snow));
        assertFalse(RegionalGroundCover.support(RegionalGroundCover.Cover.STONE_LICHEN, snow));
    }

    @Test
    void stoneLichenIsNeverReturnedOnNonRockGround() {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState calcite = Blocks.CALCITE.defaultBlockState();

        Map<RegionalGroundCover.Cover, Integer> heath = samplePatch(
            column(BiomeKind.MEADOW, 0.05, 0.10, 0.08),
            RegionalHabitat.Region.HEATHLANDS,
            grass,
            true
        );
        assertEquals(0, count(heath, RegionalGroundCover.Cover.STONE_LICHEN), "HEATHLANDS grass must never place STONE_LICHEN");
        assertTrue(coverage(heath) >= 0.48, "HEATHLANDS coverage too low: " + coverage(heath));
        assertTrue(count(heath, RegionalGroundCover.Cover.HEATHER) > 0);

        Map<RegionalGroundCover.Cover, Integer> limestoneGrass = samplePatch(
            column(BiomeKind.PLAINS, 0.10, 0.0, 0.08),
            RegionalHabitat.Region.LIMESTONE_GRASSLANDS,
            grass,
            true
        );
        assertEquals(0, count(limestoneGrass, RegionalGroundCover.Cover.STONE_LICHEN), "LIMESTONE_GRASSLANDS grass must never place STONE_LICHEN");
        assertTrue(coverage(limestoneGrass) >= 0.45, "LIMESTONE_GRASSLANDS earth coverage too low: " + coverage(limestoneGrass));
        assertTrue(count(limestoneGrass, RegionalGroundCover.Cover.CORNFLOWER) > 0);

        Map<RegionalGroundCover.Cover, Integer> limestoneRock = samplePatch(
            column(BiomeKind.PLAINS, 0.10, 0.0, 0.08),
            RegionalHabitat.Region.LIMESTONE_GRASSLANDS,
            calcite,
            true
        );
        assertTrue(count(limestoneRock, RegionalGroundCover.Cover.STONE_LICHEN) > 0, "LIMESTONE_GRASSLANDS calcite should place STONE_LICHEN");

        assertEquals(0, count(samplePatch(column(BiomeKind.SNOWY_PLAINS, -0.5, 0.1, 0.08), RegionalHabitat.Region.TUNDRA, grass, true), RegionalGroundCover.Cover.STONE_LICHEN));
        assertEquals(0, count(samplePatch(column(BiomeKind.SNOWY_PLAINS, -0.7, 0.0, 0.08), RegionalHabitat.Region.FROSTLANDS, grass, true), RegionalGroundCover.Cover.STONE_LICHEN));
        assertEquals(0, count(samplePatch(column(BiomeKind.SNOWY_PLAINS, -0.6, 0.1, 0.08), RegionalHabitat.Region.GLACIAL_VALLEYS, grass, true), RegionalGroundCover.Cover.STONE_LICHEN));
        assertEquals(0, count(samplePatch(column(BiomeKind.DESERT, 0.6, -0.5, 0.08), RegionalHabitat.Region.HAMADA, grass, false), RegionalGroundCover.Cover.STONE_LICHEN));
        assertEquals(0, count(samplePatch(column(BiomeKind.SHIELD, -0.1, 0.2, 0.08), RegionalHabitat.Region.OTHER, grass, true), RegionalGroundCover.Cover.STONE_LICHEN));
    }

    @Test
    void prairieFloodplainForestSteppeAndTundraHitRichDensities() {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState snow = Blocks.SNOW_BLOCK.defaultBlockState();

        Map<RegionalGroundCover.Cover, Integer> prairie = samplePatch(
            column(BiomeKind.PLAINS, 0.10, 0.10, 0.08),
            RegionalHabitat.Region.PRAIRIE,
            grass,
            true
        );
        assertTrue(coverage(prairie) >= 0.60, "PRAIRIE coverage too low: " + coverage(prairie));
        assertTrue(count(prairie, RegionalGroundCover.Cover.CORNFLOWER) > 0);
        assertTrue(count(prairie, RegionalGroundCover.Cover.POPPY) > 0);
        assertTrue(count(prairie, RegionalGroundCover.Cover.ALLIUM) > 0);
        assertTrue(count(prairie, RegionalGroundCover.Cover.DAISY) > 0);
        assertTrue(count(prairie, RegionalGroundCover.Cover.DANDELION) > 0);
        assertEquals(Blocks.CORNFLOWER.defaultBlockState(), RegionalGroundCover.state(RegionalGroundCover.Cover.CORNFLOWER));
        assertEquals(Blocks.POPPY.defaultBlockState(), RegionalGroundCover.state(RegionalGroundCover.Cover.POPPY));

        Map<RegionalGroundCover.Cover, Integer> floodplain = samplePatch(
            column(BiomeKind.PLAINS, 0.10, 0.20, 0.08),
            RegionalHabitat.Region.FLOODPLAIN_MEADOWS,
            grass,
            true
        );
        assertTrue(coverage(floodplain) >= 0.52, "FLOODPLAIN_MEADOWS coverage too low: " + coverage(floodplain));
        assertTrue(count(floodplain, RegionalGroundCover.Cover.SEDGE) > 0);
        assertTrue(count(floodplain, RegionalGroundCover.Cover.CORNFLOWER) > 0);

        Map<RegionalGroundCover.Cover, Integer> forestSteppe = samplePatch(
            column(BiomeKind.FOREST, 0.05, 0.05, 0.08),
            RegionalHabitat.Region.FOREST_STEPPE,
            grass,
            true
        );
        assertTrue(coverage(forestSteppe) >= 0.48, "FOREST_STEPPE coverage too low: " + coverage(forestSteppe));
        assertTrue(count(forestSteppe, RegionalGroundCover.Cover.WOODLAND_SHOOTS) > 0);
        assertTrue(count(forestSteppe, RegionalGroundCover.Cover.FEATHER_GRASS) > 0);
        assertTrue(count(forestSteppe, RegionalGroundCover.Cover.FERN) > 0);

        Map<RegionalGroundCover.Cover, Integer> tundraGrass = samplePatch(
            column(BiomeKind.SNOWY_PLAINS, -0.5, 0.1, 0.08),
            RegionalHabitat.Region.TUNDRA,
            grass,
            true
        );
        assertTrue(coverage(tundraGrass) >= 0.20, "TUNDRA grass coverage too low: " + coverage(tundraGrass));

        Map<RegionalGroundCover.Cover, Integer> tundraSnow = samplePatch(
            column(BiomeKind.SNOWY_PLAINS, -0.5, 0.1, 0.08),
            RegionalHabitat.Region.TUNDRA,
            snow,
            false
        );
        assertEquals(0, count(tundraSnow, RegionalGroundCover.Cover.STONE_LICHEN));
        assertTrue(
            count(tundraSnow, RegionalGroundCover.Cover.TUNDRA_SHRUB)
                + count(tundraSnow, RegionalGroundCover.Cover.ALPINE_TUFT) > 0,
            "TUNDRA on snow block should emit snow-supported shrubs/tufts"
        );
    }
}
