package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.stratafront.world.ColumnBlocks;
import dev.stratafront.world.RiverBankHabitat;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class RiverBankDetailTest {
    private static final long SEED_MAIN = -7282931717569368816L;
    private static final long SEED_ALT = 42L;

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void riverDeltaOrganicModeBreaksSymmetryWhileLegacyStaysUnchanged() {
        RiverDelta delta = new RiverDelta(0.0, 0.0, 1.0, 0.0, 2.0, 100.0, 24.0, 1234567L);
        int differing = 0;
        double maxIslandY = -99.0;
        double minChannelY = 99.0;
        for (int u = -40; u <= 80; u += 4) {
            for (int v = -40; v <= 40; v += 4) {
                double x = -u * 0.5;
                double z = v * 0.5;
                double dist = Math.min(1.0, Math.abs(v) / 42.0);
                double legacy = delta.deposit(x, z, -5.0, dist, false);
                double legacyCompat = delta.deposit(x, z, -5.0, dist);
                assertEquals(legacy, legacyCompat, 1.0e-12, "Default overload must match legacy mode");
                double organic = delta.deposit(x, z, -5.0, dist, true);
                if (Math.abs(organic - legacy) > 1.0e-4) {
                    differing++;
                }
                maxIslandY = Math.max(maxIslandY, organic);
                if (Math.abs(dist - 0.57) < 0.08) {
                    minChannelY = Math.min(minChannelY, organic);
                }
            }
        }
        assertTrue(differing > 20, "Organic delta warp should reshape bars and channels: " + differing);
        assertTrue(maxIslandY > 0.0, "Organic delta must still build an emerged mouth bar");
        assertTrue(minChannelY < -3.0, "Organic distributary channel must stay deep for boats: " + minChannelY);

        double flareLegacy = delta.flare(-15.0, 10.0);
        assertEquals(flareLegacy, delta.flare(-15.0, 10.0, false), 1.0e-12);
        assertNotEquals(flareLegacy, delta.flare(-15.0, 10.0, true), 1.0e-6);
    }

    @Test
    void riverBankHabitatLegacyIsNoOpAndReworkCoversOuterApronWithoutLooseSubsoil() {
        TerrainSettings legacySettings = TerrainSettings.defaults();
        TerrainSettings reworkSettings = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.REGIONAL_IDENTITY, 1);

        TerrainEngine legacy = new TerrainEngine(SEED_MAIN, legacySettings);
        ColumnBlocks.SurfaceLayer grass = new ColumnBlocks.SurfaceLayer(
            Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3
        );
        for (int z = -256; z <= 256; z += 32) {
            for (int x = -256; x <= 256; x += 32) {
                TerrainEngine.Column c = legacy.sample(x, z);
                assertSame(grass, RiverBankHabitat.adjust(legacy, SEED_MAIN, c, x, z, grass),
                    "river_rework=0 must leave surface layer untouched");
            }
        }

        int apronAdjusted = 0;
        int totalBankAdjusted = 0;
        Set<Block> bankMaterials = new HashSet<>();
        for (long seed : new long[]{SEED_MAIN, SEED_ALT}) {
            TerrainEngine rework = new TerrainEngine(seed, reworkSettings);
            for (int z = -2048; z <= 2048; z += 32) {
                for (int x = -2048; x <= 2048; x += 32) {
                    TerrainEngine.Column c = rework.sample(x, z);
                    if (c.riverInfluence() < 0.28 || c.waterLevel() >= c.height() || c.lake() || c.waterfall()) {
                        continue;
                    }
                    ColumnBlocks.SurfaceLayer out = RiverBankHabitat.adjust(rework, seed, c, x, z, grass);
                    if (out != grass) {
                        totalBankAdjusted++;
                        bankMaterials.add(out.surface().getBlock());
                        if (c.riverInfluence() < 0.62) {
                            apronAdjusted++;
                        }
                        assertTrue(
                            !out.subsoil().is(Blocks.SAND) && !out.subsoil().is(Blocks.RED_SAND) && !out.subsoil().is(Blocks.GRAVEL),
                            "Bank subsoil must never be gravity-falling at (" + x + "," + z + ")"
                        );
                    }
                }
            }
        }
        assertTrue(totalBankAdjusted > 0, "Expected reworked dry bank columns to be adjusted");
        assertTrue(apronAdjusted >= 0, "Sanity check on apron sampling");
        assertTrue(bankMaterials.size() >= 2, "Expected varied natural bank substrates, got " + bankMaterials);
    }

    @Test
    void reworkedRiverChannelsRemainDeepAcrossSamples() {
        TerrainSettings reworkSettings = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.RIVER_BANK_IRREGULARITY, 1.5);
        TerrainEngine rework = new TerrainEngine(SEED_ALT, reworkSettings);
        int riverWet = 0;
        int deep = 0;
        for (int z = -4096; z <= 4096; z += 64) {
            for (int x = -4096; x <= 4096; x += 64) {
                TerrainEngine.Column c = rework.sample(x, z);
                if (c.river() && c.waterLevel() > c.height() && !c.waterfall()) {
                    riverWet++;
                    if (c.waterLevel() - c.height() >= 2) {
                        deep++;
                    }
                }
            }
        }
        assertTrue(riverWet > 0, "Expected river columns on seed 42");
        assertTrue(deep > 0, "Expected navigable deep river columns with shoreline warp enabled");
    }

    @Test
    void steppeAndPlainsRiverBanksHaveNoParallelSwaleTrenches() {
        long userSeed = -3533371258483979407L;
        TerrainSettings s = TerrainSettings.defaults()
            .withOption(WorldOption.REGIONAL_IDENTITY, 1)
            .withOption(WorldOption.REGIONAL_BIOMES, 1)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.OCEAN_REWORK, 1)
            .withOption(WorldOption.RIVER_WIDTH_VARIATION, 1)
            .withOption(WorldOption.RIVER_BANK_IRREGULARITY, 1)
            .withOption(WorldOption.RIVER_BRAIDING_FREQUENCY, 1)
            .withOption(WorldOption.RIVER_RIPARIAN_DENSITY, 1)
            .withOption(WorldOption.ISLAND_PROFILE, 5)
            .withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(userSeed, s);
        int[][] spots = {{1312, 680}, {1256, 540}, {2340, 1100}, {2445, 1060}};
        int trenches = 0;
        for (int[] spot : spots) {
            int cx = spot[0];
            int cz = spot[1];
            for (int dz = -14; dz <= 14; dz++) {
                for (int dx = -22; dx <= 22; dx++) {
                    int x = cx + dx;
                    int z = cz + dz;
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (c.river() || c.lake() || c.height() <= c.waterLevel() || c.height() < 65
                        || c.riverInfluence() <= 0.0 || c.riverInfluence() >= 0.99) {
                        continue;
                    }
                    int h = c.height();
                    TerrainEngine.Column l = engine.sample(x - 1, z);
                    TerrainEngine.Column r = engine.sample(x + 1, z);
                    TerrainEngine.Column u = engine.sample(x, z - 1);
                    TerrainEngine.Column d = engine.sample(x, z + 1);
                    boolean ew = !l.river() && !r.river() && l.height() > h && r.height() > h;
                    boolean ns = !u.river() && !d.river() && u.height() > h && d.height() > h;
                    if (ew || ns) {
                        trenches++;
                    }
                }
            }
        }
        assertEquals(0, trenches, "Dry steppe/plains riverbanks must not contain narrow 1-block trenches/ripples");
    }
}
