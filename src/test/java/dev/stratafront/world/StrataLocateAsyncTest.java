package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CliffSearch;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P0.3 async locate invariants: perimeter-stride order equivalence,
 * cooperative cancellation, guaranteed early rejections, horizontal boundary clamping,
 * and operator-permission gating on {@code /strata locate}.
 */
class StrataLocateAsyncTest {

    @Test
    void perimeterStrideVisitsExactSamePointsInExactSameOrderAsBruteForce() {
        List<Long> brute = new ArrayList<>();
        List<Long> strided = new ArrayList<>();
        int maxR = 24;
        for (int r = 0; r <= maxR; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    brute.add((((long) dx) << 32) | (dz & 0xFFFFFFFFL));
                }
            }
        }
        for (int r = 0; r <= maxR; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    strided.add((((long) dx) << 32) | (dz & 0xFFFFFFFFL));
                }
            }
        }
        assertEquals(brute, strided, "Perimeter stride must match brute-force (r, dz, dx) visit sequence");
        // Verify full biome search ring 0..140 produces exactly (2*140 + 1)^2 = 78,961 points
        int fullCount = 0;
        for (int r = 0; r <= StrataLocateCommand.BIOME_MAX_RING; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    fullCount++;
                }
            }
        }
        assertEquals(78_961, fullCount);
    }

    @Test
    void cooperativeCancellationStopsAllLocateSearchesImmediately() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults());
        AtomicInteger checks = new AtomicInteger();

        assertNull(StrataLocateCommand.findBiome(engine, 0, 0, BiomeKind.TSINGY_SPIRES, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "findBiome must stop on first cancellation check");

        checks.set(0);
        assertNull(StrataLocateCommand.findTrench(engine, 0, 0, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "findTrench must stop on first cancellation check");

        checks.set(0);
        assertNull(StrataLocateCommand.findProvince(engine, 0, 0, TerrainEngine.GeologicalProvince.ALPINE_GRANITE, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "findProvince must stop on first cancellation check");

        checks.set(0);
        assertNull(engine.nearestVolcano(0, 0, 3, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "nearestVolcano must stop on first cancellation check");

        checks.set(0);
        assertNull(engine.nearestRift(0, 0, 2, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "nearestRift must stop on first cancellation check");

        checks.set(0);
        assertTrue(engine.nearestAtoll(0, 0, 15_360, () -> {
            checks.incrementAndGet();
            return true;
        }).isEmpty());
        assertEquals(1, checks.get(), "nearestAtoll must stop on first cancellation check");

        TerrainEngine regEngine = new TerrainEngine(42L, TerrainSettings.defaults()
            .withOption(WorldOption.REGIONAL_IDENTITY, 1)
            .withOption(WorldOption.OCEAN_REWORK, 1));
        checks.set(0);
        assertNull(StrataLocateCommand.findLandRegion(regEngine, 42L, 0, 0, RegionalHabitat.Region.HAMADA, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "findLandRegion must stop on first cancellation check");

        checks.set(0);
        assertNull(StrataLocateCommand.findMarineRegion(regEngine, 42L, 0, 0, MarineHabitat.Region.CORAL_OCEAN, () -> {
            checks.incrementAndGet();
            return true;
        }));
        assertEquals(1, checks.get(), "findMarineRegion must stop on first cancellation check");
    }

    @Test
    void earlyRejectionBlocksImpossibleTargetsWithoutEngine() {
        TerrainSettings base = TerrainSettings.defaults();

        // Volcano disabled via frequency 0
        TerrainSettings noVolcano = base.withOption(WorldOption.VOLCANO_FREQUENCY, 0.0);
        assertNotNull(StrataLocateCommand.earlyRejection(noVolcano, StrataLocateCommand.SearchTarget.VOLCANO));

        // Mountains disabled -> no volcano, no rift, no mountain province
        TerrainSettings flat = new TerrainSettings(
            base.temperature(), base.humidity(), base.erosion(), base.scale(), 0.0,
            base.biomeRules(), base.landscape(), base.fieldShrubDensity(), base.natural(),
            base.options(), base.waterfalls(), base.caves(), base.algorithmVersion());
        assertNotNull(StrataLocateCommand.earlyRejection(flat, StrataLocateCommand.SearchTarget.VOLCANO));
        assertNotNull(StrataLocateCommand.earlyRejection(flat, StrataLocateCommand.SearchTarget.RIFT));
        assertNotNull(StrataLocateCommand.earlyRejection(flat, StrataLocateCommand.SearchTarget.PROVINCE_GRANITE));

        // Biome weight 0 -> rejected before engine creation
        TerrainSettings noTsingy = base.withRule(BiomeKind.TSINGY_SPIRES,
            new TerrainSettings.BiomeRule(0.0, 1.0, 1.0, 0.0, 0.0));
        assertNotNull(StrataLocateCommand.earlyRejection(noTsingy, StrataLocateCommand.SearchTarget.TSINGY));
        assertNull(StrataLocateCommand.earlyRejection(noTsingy, StrataLocateCommand.SearchTarget.CHERRY_VALLEY));

        // Cliffs disabled -> rejected
        TerrainSettings noCliffs = base.withOption(WorldOption.COASTAL_PLATEAU_MAX, 0.0);
        assertNotNull(StrataLocateCommand.earlyRejection(noCliffs, StrataLocateCommand.SearchTarget.CLIFF));

        // Atolls disabled via ocean relief 0 or full land fill
        TerrainSettings noAtollRelief = base.withOption(WorldOption.OCEAN_RELIEF, 0.0);
        assertNotNull(StrataLocateCommand.earlyRejection(noAtollRelief, StrataLocateCommand.SearchTarget.ATOLL));
        var l = base.landscape();
        TerrainSettings fullLand = base.withLandscape(new TerrainSettings.Landscape(
            l.relief(), l.ridgeLength(), l.peakSharpness(), l.riverWidth(), l.riverDepth(), l.riverDensity(),
            l.duneHeight(), l.lakeDensity(), l.lakeRadius(), l.lakeDepth(), l.forestDensity(), l.willowDensity(),
            l.willowSize(), 1.0, l.lakePlantDensity(), l.forestMaturityDistance()));
        assertNotNull(StrataLocateCommand.earlyRejection(fullLand, StrataLocateCommand.SearchTarget.ATOLL));

        // Waterfall and trench are never prematurely rejected
        assertNull(StrataLocateCommand.earlyRejection(base, StrataLocateCommand.SearchTarget.WATERFALL));
        assertNull(StrataLocateCommand.earlyRejection(base, StrataLocateCommand.SearchTarget.TRENCH));
    }

    @Test
    void searchesNeverReturnOrProbeOutsideSafeHorizontalLimit() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults());
        // Near-boundary search may legitimately reach back into the valid world, but must NEVER return out-of-bounds coords.
        int nearBoundary = StrataHeightBypass.SAFE_HORIZONTAL_LIMIT + 50_000;
        int[] nearVolcano = engine.nearestVolcano(nearBoundary, nearBoundary, 3, () -> false);
        if (nearVolcano != null) {
            assertTrue(StrataLocateCommand.withinHorizontalLimit(nearVolcano[0], nearVolcano[2]),
                "nearestVolcano hit must stay within safe horizontal limit");
        }
        int[] nearRift = engine.nearestRift(nearBoundary, nearBoundary, 2, () -> false);
        if (nearRift != null) {
            assertTrue(StrataLocateCommand.withinHorizontalLimit(nearRift[0], nearRift[2]),
                "nearestRift hit must stay within safe horizontal limit");
        }

        // Far outside even a 3-cell (~92 km) radius: every locator must return null / empty cleanly.
        int farOutside = StrataHeightBypass.SAFE_HORIZONTAL_LIMIT + 250_000;
        assertNull(StrataLocateCommand.findBiome(engine, farOutside, 0, BiomeKind.PLAINS, () -> false));
        assertNull(StrataLocateCommand.findTrench(engine, farOutside, 0, () -> false));
        assertNull(StrataLocateCommand.findProvince(engine, farOutside, 0, TerrainEngine.GeologicalProvince.ALPINE_GRANITE, () -> false));
        assertNull(engine.nearestVolcano(farOutside, farOutside, 3, () -> false));
        assertNull(engine.nearestRift(farOutside, farOutside, 2, () -> false));
        assertTrue(engine.nearestAtoll(farOutside, farOutside, 15_360, () -> false).isEmpty());
        assertTrue(CliffSearch.find(engine, farOutside, farOutside, 13_440, () -> false).isEmpty());
        TerrainEngine regEngine = new TerrainEngine(42L, TerrainSettings.defaults()
            .withOption(WorldOption.REGIONAL_IDENTITY, 1)
            .withOption(WorldOption.OCEAN_REWORK, 1));
        assertNull(StrataLocateCommand.findLandRegion(regEngine, 42L, farOutside, 0, RegionalHabitat.Region.STEPPE, () -> false));
        assertNull(StrataLocateCommand.findMarineRegion(regEngine, 42L, farOutside, 0, MarineHabitat.Region.KELP_FOREST, () -> false));
    }

    @Test
    void tsingySearchFindsKnownCandidateOnControlSeed() {
        TerrainEngine engine = new TerrainEngine(-7282931717569368816L, TerrainSettings.defaults());
        // Control seed known Tsingy region around (9984, -6336)
        int[] hit = StrataLocateCommand.findBiome(engine, 9984, -6336, BiomeKind.TSINGY_SPIRES, () -> false);
        assertNotNull(hit, "Tsingy search must locate the control-seed karst massif");
        assertTrue(StrataLocateCommand.withinHorizontalLimit(hit[0], hit[2]));
        assertEquals(BiomeKind.TSINGY_SPIRES, engine.sample(hit[0], hit[2]).biome());
    }

    @Test
    void locateCommandTreeHasAllNineSubcommandsAndNonDefaultRequirement() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        StrataLocateCommand.registerCommands(dispatcher);

        var strataNode = dispatcher.getRoot().getChild("strata");
        assertNotNull(strataNode);
        var locateNode = strataNode.getChild("locate");
        assertNotNull(locateNode);

        // Requirement predicate on /strata locate must NOT be the open default (t -> true)
        assertNotNull(locateNode.getRequirement());
        assertNotSame(strataNode.getRequirement(), locateNode.getRequirement(),
            "/strata locate must enforce an operator permission predicate");

        for (String sub : List.of("volcano", "waterfall", "rift", "cherry_valley", "tsingy",
                "cancel", "cliff", "trench", "atoll", "province")) {
            assertNotNull(locateNode.getChild(sub), "Missing /strata locate " + sub);
        }
        var provinceNode = locateNode.getChild("province");
        for (String p : List.of("granite", "dolomite", "red", "basalt", "slate")) {
            assertNotNull(provinceNode.getChild(p), "Missing /strata locate province " + p);
        }
    }
}
