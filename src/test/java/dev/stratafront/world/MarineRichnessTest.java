package dev.stratafront.world;

import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.TerrainNoise;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MarineRichnessTest {
    private static final int SAMPLES = 2_000;
    private static final long SEED = 0x51A7A_F80A_1100L;

    @Test
    void decoratorCapsAndCandidateGatesMatchRichnessTargets() {
        assertEquals(0.90, MarineDecorator.benthicPickLimit(1.0), 1e-9);
        assertEquals(0.75, MarineDecorator.benthicPickLimit(0.0), 1e-9);
        assertEquals(0.96, MarineDecorator.benthicPickLimit(2.0), 1e-9);
        assertTrue(MarineDecorator.benthicPickLimit(1.0) > 0.85, "Benthic gating must no longer choke at coral pick limit");

        for (MarineHabitat.Region r : new MarineHabitat.Region[]{
            MarineHabitat.Region.CORAL_OCEAN,
            MarineHabitat.Region.BARRIER_REEF,
            MarineHabitat.Region.CORAL_ATOLL,
            MarineHabitat.Region.KELP_FOREST,
            MarineHabitat.Region.SEAGRASS_MEADOW
        }) {
            assertEquals(44, MarineDecorator.benthicCap(r, 1.0, 1.0), r + " default vibrant cap");
            assertTrue(MarineDecorator.benthicCap(r, 2.0, 2.0) >= 44 && MarineDecorator.benthicCap(r, 2.0, 2.0) <= 64, r + " max cap");
            assertTrue(MarineDecorator.benthicCap(r, 0.0, 0.0) >= 12 && MarineDecorator.benthicCap(r, 0.0, 0.0) <= 44, r + " zero cap");
        }

        for (MarineHabitat.Region r : new MarineHabitat.Region[]{
            MarineHabitat.Region.ROCKY_OCEAN,
            MarineHabitat.Region.SANDY_SHOALS,
            MarineHabitat.Region.ABYSSAL_OCEAN,
            MarineHabitat.Region.POLAR_OCEAN,
            MarineHabitat.Region.VOLCANIC_OCEAN
        }) {
            assertEquals(28, MarineDecorator.benthicCap(r, 1.0, 1.0), r + " default cap");
            assertTrue(MarineDecorator.benthicCap(r, 2.0, 2.0) >= 28 && MarineDecorator.benthicCap(r, 2.0, 2.0) <= 40, r + " max cap");
            assertTrue(MarineDecorator.benthicCap(r, 0.0, 0.0) >= 12 && MarineDecorator.benthicCap(r, 0.0, 0.0) <= 28, r + " zero cap");
        }

        for (MarineHabitat.Region r : new MarineHabitat.Region[]{
            MarineHabitat.Region.CORAL_OCEAN,
            MarineHabitat.Region.BARRIER_REEF,
            MarineHabitat.Region.CORAL_ATOLL
        }) {
            assertEquals(14, MarineDecorator.coralColonyCap(r), r + " coral colony cap");
            assertEquals(6, MarineDecorator.coralLargeCap(r), r + " coral large cap");
        }
        assertEquals(9, MarineDecorator.coralColonyCap(MarineHabitat.Region.SEAGRASS_MEADOW));
        assertEquals(3, MarineDecorator.coralLargeCap(MarineHabitat.Region.SEAGRASS_MEADOW));

        assertFalse(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.NONE));
        assertFalse(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.BOULDER));
        assertFalse(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.MINERAL));
        assertTrue(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.LOW_GRASS));
        assertTrue(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.ALGAE_TUFT));
        assertTrue(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.ALGAL_FILM));
        assertTrue(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.SHELLS));
        assertTrue(MarineDecorator.isBorderSafeBenthic(MarineBenthic.Form.PEBBLES));
    }

    @Test
    void allTenActiveRegionsProduceValidAndRichPlans() {
        MarineHabitat.Regional[] samples = new MarineHabitat.Regional[]{
            regional(MarineHabitat.Region.CORAL_OCEAN, MarineHabitat.Subzone.GARDEN, MarineHabitat.Zone.CORAL, 10, MarineHabitat.Substrate.CARBONATE, 0.25, 0.03, 0.68),
            regional(MarineHabitat.Region.BARRIER_REEF, MarineHabitat.Subzone.RIM, MarineHabitat.Zone.CORAL, 9, MarineHabitat.Substrate.CARBONATE, 0.30, 0.0, 0.78),
            regional(MarineHabitat.Region.CORAL_ATOLL, MarineHabitat.Subzone.LAGOON, MarineHabitat.Zone.CORAL, 8, MarineHabitat.Substrate.SAND, 0.15, 0.28, 0.42),
            regional(MarineHabitat.Region.KELP_FOREST, MarineHabitat.Subzone.CANOPY, MarineHabitat.Zone.ROCKY_KELP, 18, MarineHabitat.Substrate.ROCK, 0.30, 0.62, 0.0),
            regional(MarineHabitat.Region.SEAGRASS_MEADOW, MarineHabitat.Subzone.MEADOW, MarineHabitat.Zone.SEAGRASS, 8, MarineHabitat.Substrate.SAND, 0.20, 0.56, 0.0),
            regional(MarineHabitat.Region.ROCKY_OCEAN, MarineHabitat.Subzone.BEDROCK, MarineHabitat.Zone.ROCKY_KELP, 26, MarineHabitat.Substrate.ROCK, 0.45, 0.18, 0.0),
            regional(MarineHabitat.Region.SANDY_SHOALS, MarineHabitat.Subzone.RIPPLES, MarineHabitat.Zone.SHALLOWS, 5, MarineHabitat.Substrate.SAND, 0.18, 0.06, 0.0),
            regional(MarineHabitat.Region.ABYSSAL_OCEAN, MarineHabitat.Subzone.OUTCROP, MarineHabitat.Zone.DEEP, 64, MarineHabitat.Substrate.ROCK, 0.35, 0.0, 0.0),
            regional(MarineHabitat.Region.POLAR_OCEAN, MarineHabitat.Subzone.ICE_MARGIN, MarineHabitat.Zone.SHALLOWS, 14, MarineHabitat.Substrate.ROCK, 0.30, 0.05, 0.0),
            regional(MarineHabitat.Region.VOLCANIC_OCEAN, MarineHabitat.Subzone.VENT_FIELD, MarineHabitat.Zone.DEEP, 32, MarineHabitat.Substrate.BASALT, 0.45, 0.0, 0.0)
        };

        assertEquals(10, samples.length);
        for (MarineHabitat.Regional region : samples) {
            Map<MarineBenthic.Form, Integer> counts = sample(region, 1.0, 1.0);
            int placed = nonNone(counts);
            assertTrue(placed >= 150, region.region() + " should produce rich benthic output, got " + placed + " / " + SAMPLES);
            assertEquals(0, nonNone(sample(regional(region.region(), MarineHabitat.Subzone.PASS, region.habitat().zone(),
                region.habitat().depth(), region.substrate(), region.exposure(), region.plantCover(), region.reefCover()), 1.0, 1.0)),
                region.region() + " PASS subzone must preserve water");
        }
        assertEquals(0, nonNone(sample(regional(MarineHabitat.Region.EXCLUDED, MarineHabitat.Subzone.NONE,
            MarineHabitat.Zone.EXCLUDED, 0, MarineHabitat.Substrate.ROCK, 0.0, 0.5, 0.5), 2.0, 2.0)));
    }

    @Test
    void reefsShoalsMeadowsAndKelpHaveRichCharacteristicFloraAndFauna() {
        Map<MarineBenthic.Form, Integer> atollLagoon = sample(
            regional(MarineHabitat.Region.CORAL_ATOLL, MarineHabitat.Subzone.LAGOON, MarineHabitat.Zone.CORAL, 8, MarineHabitat.Substrate.SAND, 0.15, 0.28, 0.42),
            1.0, 1.0
        );
        assertTrue(count(atollLagoon, MarineBenthic.Form.LOW_GRASS, MarineBenthic.Form.TALL_GRASS) >= 220, "Atoll lagoon seagrass pockets");
        assertTrue(count(atollLagoon, MarineBenthic.Form.SHELLS) >= 110, "Atoll lagoon shells/starfish");
        assertTrue(count(atollLagoon, MarineBenthic.Form.CORAL_RUBBLE) >= 50, "Atoll lagoon coral rubble");

        Map<MarineBenthic.Form, Integer> barrierRim = sample(
            regional(MarineHabitat.Region.BARRIER_REEF, MarineHabitat.Subzone.RIM, MarineHabitat.Zone.CORAL, 9, MarineHabitat.Substrate.CARBONATE, 0.30, 0.0, 0.78),
            1.0, 1.0
        );
        assertTrue(count(barrierRim, MarineBenthic.Form.ANEMONE) >= 65, "Barrier reef anemones");
        assertTrue(count(barrierRim, MarineBenthic.Form.SPONGE) >= 55, "Barrier reef decorative sponges");
        assertTrue(count(barrierRim, MarineBenthic.Form.CORAL_RUBBLE) >= 90, "Barrier reef coral rubble");

        Map<MarineBenthic.Form, Integer> kelpCanopy = sample(
            regional(MarineHabitat.Region.KELP_FOREST, MarineHabitat.Subzone.CANOPY, MarineHabitat.Zone.ROCKY_KELP, 18, MarineHabitat.Substrate.ROCK, 0.30, 0.62, 0.0),
            1.0, 1.0
        );
        int kelpCount = count(kelpCanopy, MarineBenthic.Form.KELP_CANOPY, MarineBenthic.Form.KELP_FRINGE);
        assertTrue(kelpCount >= 500 && kelpCount <= 900, "Kelp canopy should be dense yet navigable, got " + kelpCount);
        assertTrue(count(kelpCanopy, MarineBenthic.Form.ALGAE_BRANCH, MarineBenthic.Form.ALGAE_TUFT, MarineBenthic.Form.ALGAL_FILM) >= 120);

        Map<MarineBenthic.Form, Integer> meadow = sample(
            regional(MarineHabitat.Region.SEAGRASS_MEADOW, MarineHabitat.Subzone.MEADOW, MarineHabitat.Zone.SEAGRASS, 8, MarineHabitat.Substrate.SAND, 0.20, 0.56, 0.0),
            1.0, 1.0
        );
        int meadowGrass = count(meadow, MarineBenthic.Form.LOW_GRASS, MarineBenthic.Form.TALL_GRASS);
        assertTrue(meadowGrass >= 650 && meadowGrass <= 1050, "Seagrass meadow should stay rich with clearings, got " + meadowGrass);
        assertTrue(count(meadow, MarineBenthic.Form.SHELLS) >= 75);

        // Verify SANDY_SHOALS no longer chokes when MarineHabitat caps plantCover <= 0.08
        Map<MarineBenthic.Form, Integer> shoals = sample(
            regional(MarineHabitat.Region.SANDY_SHOALS, MarineHabitat.Subzone.RIPPLES, MarineHabitat.Zone.SHALLOWS, 5, MarineHabitat.Substrate.SAND, 0.18, 0.06, 0.0),
            1.0, 1.0
        );
        assertTrue(count(shoals, MarineBenthic.Form.LOW_GRASS, MarineBenthic.Form.TALL_GRASS) >= 210, "Sandy shoals seagrass must lift <=0.08 choke");
        assertTrue(count(shoals, MarineBenthic.Form.SHELLS) >= 140, "Sandy shoals shells/starfish");
        assertTrue(count(shoals, MarineBenthic.Form.PEBBLES) >= 65, "Sandy shoals pebbles");
    }

    @Test
    void volcanicAbyssalAndPolarRegionsStayDistinctAndDepthSafe() {
        Map<MarineBenthic.Form, Integer> volcanic = sample(
            regional(MarineHabitat.Region.VOLCANIC_OCEAN, MarineHabitat.Subzone.VENT_FIELD, MarineHabitat.Zone.DEEP, 32, MarineHabitat.Substrate.BASALT, 0.45, 0.0, 0.0),
            1.0, 1.0
        );
        assertTrue(count(volcanic, MarineBenthic.Form.MINERAL) >= 210, "Volcanic vent field mineral spires");
        assertTrue(count(volcanic, MarineBenthic.Form.BOULDER) >= 70, "Volcanic basalt boulders");
        assertTrue(count(volcanic, MarineBenthic.Form.PEBBLES) >= 110, "Volcanic talus pebbles");
        assertEquals(0, plantCount(volcanic), "Volcanic seafloor must remain free of plants");

        Map<MarineBenthic.Form, Integer> abyssOutcrop = sample(
            regional(MarineHabitat.Region.ABYSSAL_OCEAN, MarineHabitat.Subzone.OUTCROP, MarineHabitat.Zone.DEEP, 64, MarineHabitat.Substrate.ROCK, 0.35, 0.0, 0.0),
            1.0, 1.0
        );
        assertTrue(count(abyssOutcrop, MarineBenthic.Form.MINERAL) >= 70, "Abyssal outcrops mineral nodules");
        assertTrue(count(abyssOutcrop, MarineBenthic.Form.BOULDER) >= 55, "Abyssal outcrop boulders");
        assertTrue(count(abyssOutcrop, MarineBenthic.Form.PEBBLES) >= 85, "Abyssal pebbles");
        assertTrue(count(abyssOutcrop, MarineBenthic.Form.SPONGE) >= 15, "Rare deep sponges near abyssal outcrops");
        assertTrue(count(abyssOutcrop, MarineBenthic.Form.ANEMONE) >= 10, "Rare deep anemones near abyssal outcrops");
        assertEquals(0, plantCount(abyssOutcrop), "Abyssal ocean depth > 42 must never emit plants");

        Map<MarineBenthic.Form, Integer> polarMargin = sample(
            regional(MarineHabitat.Region.POLAR_OCEAN, MarineHabitat.Subzone.ICE_MARGIN, MarineHabitat.Zone.SHALLOWS, 14, MarineHabitat.Substrate.ROCK, 0.30, 0.05, 0.0),
            1.0, 1.0
        );
        assertTrue(count(polarMargin, MarineBenthic.Form.ALGAE_TUFT) >= 95, "Polar ice margin algae tufts");
        assertTrue(count(polarMargin, MarineBenthic.Form.PEBBLES) >= 85, "Polar pebbles");
        assertTrue(count(polarMargin, MarineBenthic.Form.BOULDER) >= 10, "Polar rare boulders");
        assertEquals(0, count(polarMargin, MarineBenthic.Form.KELP_CANOPY, MarineBenthic.Form.KELP_FRINGE, MarineBenthic.Form.TALL_GRASS, MarineBenthic.Form.LOW_GRASS));

        Map<MarineBenthic.Form, Integer> polarDeep = sample(
            regional(MarineHabitat.Region.POLAR_OCEAN, MarineHabitat.Subzone.OUTCROP, MarineHabitat.Zone.DEEP, 44, MarineHabitat.Substrate.ROCK, 0.30, 0.0, 0.0),
            1.0, 1.0
        );
        assertEquals(0, plantCount(polarDeep), "Deep polar ocean must not emit algae tufts");

        Map<MarineBenthic.Form, Integer> deepAtollLagoon = sample(
            regional(MarineHabitat.Region.CORAL_ATOLL, MarineHabitat.Subzone.LAGOON, MarineHabitat.Zone.DEEP, 48, MarineHabitat.Substrate.SAND, 0.25, 0.28, 0.0),
            1.0, 1.0
        );
        assertEquals(0, plantCount(deepAtollLagoon), "CORAL_ATOLL lagoon depth > 42 must not emit plants");

        Map<MarineBenthic.Form, Integer> deepBarrierShoulder = sample(
            regional(MarineHabitat.Region.BARRIER_REEF, MarineHabitat.Subzone.SHOULDER, MarineHabitat.Zone.DEEP, 46, MarineHabitat.Substrate.CARBONATE, 0.25, 0.0, 0.3),
            1.0, 1.0
        );
        assertEquals(0, plantCount(deepBarrierShoulder), "BARRIER_REEF shoulder depth > 42 must not emit plants");
    }

    @Test
    void zeroVegetationAndMaxDensityScaleCleanlyWithoutOverflow() {
        MarineHabitat.Regional shoals = regional(
            MarineHabitat.Region.SANDY_SHOALS, MarineHabitat.Subzone.RIPPLES, MarineHabitat.Zone.SHALLOWS, 5, MarineHabitat.Substrate.SAND, 0.15, 0.06, 0.0
        );
        assertEquals(0, plantCount(sample(shoals, 1.0, 0.0)), "veg=0 must suppress all plants in shoals");

        MarineHabitat.Regional meadow = regional(
            MarineHabitat.Region.SEAGRASS_MEADOW, MarineHabitat.Subzone.MEADOW, MarineHabitat.Zone.SEAGRASS, 8, MarineHabitat.Substrate.SAND, 0.20, 0.70, 0.0
        );
        Map<MarineBenthic.Form, Integer> maxMeadow = sample(meadow, 2.0, 2.0);
        assertTrue(count(maxMeadow, MarineBenthic.Form.SHELLS) >= 80, "veg=2 must not push shells past 1.0");
        assertTrue(count(maxMeadow, MarineBenthic.Form.PEBBLES) >= 50, "veg=2 must not push pebbles past 1.0");
    }

    private static MarineHabitat.Regional regional(
        MarineHabitat.Region region,
        MarineHabitat.Subzone subzone,
        MarineHabitat.Zone zone,
        int depth,
        MarineHabitat.Substrate substrate,
        double exposure,
        double plantCover,
        double reefCover
    ) {
        MarineHabitat.Sample sample = new MarineHabitat.Sample(zone, depth, reefCover, 0.0, reefCover);
        return new MarineHabitat.Regional(region, subzone, sample, substrate, exposure, plantCover, reefCover);
    }

    private static Map<MarineBenthic.Form, Integer> sample(MarineHabitat.Regional region, double coral, double veg) {
        Map<MarineBenthic.Form, Integer> counts = new EnumMap<>(MarineBenthic.Form.class);
        for (int i = 0; i < SAMPLES; i++) {
            long bits = TerrainNoise.hash(SEED, i * 31, i * 17 + 7);
            MarineBenthic.Form form = MarineBenthic.plan(region, bits, coral, veg);
            assertNotNull(form);
            counts.merge(form, 1, Integer::sum);
        }
        return counts;
    }

    private static int nonNone(Map<MarineBenthic.Form, Integer> counts) {
        int total = 0;
        for (Map.Entry<MarineBenthic.Form, Integer> entry : counts.entrySet()) {
            if (entry.getKey() != MarineBenthic.Form.NONE) {
                total += entry.getValue();
            }
        }
        return total;
    }

    private static int plantCount(Map<MarineBenthic.Form, Integer> counts) {
        return count(
            counts,
            MarineBenthic.Form.LOW_GRASS,
            MarineBenthic.Form.TALL_GRASS,
            MarineBenthic.Form.KELP_FRINGE,
            MarineBenthic.Form.KELP_CANOPY,
            MarineBenthic.Form.ALGAE_TUFT,
            MarineBenthic.Form.ALGAE_BRANCH,
            MarineBenthic.Form.ALGAL_FILM
        );
    }

    private static int count(Map<MarineBenthic.Form, Integer> counts, MarineBenthic.Form... forms) {
        int sum = 0;
        for (MarineBenthic.Form form : forms) {
            sum += counts.getOrDefault(form, 0);
        }
        return sum;
    }
}
