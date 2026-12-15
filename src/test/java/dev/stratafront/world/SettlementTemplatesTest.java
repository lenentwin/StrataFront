package dev.stratafront.world;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SettlementTemplatesTest {
    private record Pos(int x, int y, int z) {}

    private static CompoundTag read(String name) throws IOException {
        try (var in = SettlementTemplatesTest.class.getResourceAsStream(
                "/data/stratafront_wgo/structure/settlements/" + name + ".nbt")) {
            assertNotNull(in);
            return NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
        }
    }

    private static Map<Pos, String> cells(CompoundTag data, int sx, int sy, int sz) {
        var size = data.getListOrEmpty("size");
        assertEquals(sx, size.getIntOr(0, -1));
        assertEquals(sy, size.getIntOr(1, -1));
        assertEquals(sz, size.getIntOr(2, -1));
        var entries = data.getListOrEmpty("blocks");
        var palette = data.getListOrEmpty("palette");
        var result = new HashMap<Pos, String>();
        for (int i = 0; i < entries.size(); i++) {
            var cell = entries.getCompoundOrEmpty(i);
            var p = cell.getListOrEmpty("pos");
            var point = new Pos(p.getIntOr(0,-1), p.getIntOr(1,-1), p.getIntOr(2,-1));
            assertTrue(point.x >= 0 && point.x < sx && point.y >= 0 && point.y < sy && point.z >= 0 && point.z < sz);
            int index = cell.getIntOr("state", -1);
            assertTrue(index >= 0 && index < palette.size());
            var id = palette.getCompoundOrEmpty(index).getStringOr("id", "");
            assertTrue(id.startsWith("minecraft:"));
            assertNull(result.put(point, id));
        }
        return result;
    }

    @Test void outpostHasClearGateAndLootOnUpperLanding() throws IOException {
        var data = read("plains_watch");
        var map = cells(data, 17, 24, 25);
        assertEquals("minecraft:chest", map.get(new Pos(2,10,16)));
        var blocks = data.getListOrEmpty("blocks");
        int loot = 0;
        for (int i = 0; i < blocks.size(); i++) {
            var tag = blocks.getCompoundOrEmpty(i).getCompoundOrEmpty("nbt");
            if ("minecraft:chests/pillager_outpost".equals(tag.getStringOr("LootTable", ""))) loot++;
        }
        assertEquals(1, loot);
        for (int z = 0; z < 15; z++) for (int y = 1; y <= 2; y++) {
            assertEquals("minecraft:air", map.get(new Pos(7,y,z)));
        }
        assertEquals(4, map.values().stream().filter("minecraft:dark_oak_door"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 10);
        assertTrue(map.values().stream().filter(id -> id.endsWith("_banner")).count() >= 4);
    }

    @Test void marketHasHomesWaterAndResidents() throws IOException {
        var data = read("market_green");
        var map = cells(data, 69, 16, 45);
        assertEquals(12, map.values().stream().filter("minecraft:lime_bed"::equals).count());
        assertEquals(5, map.values().stream().filter("minecraft:water"::equals).count());
        assertEquals(30, map.values().stream().filter("minecraft:carrots"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 10);
        assertTrue(map.values().stream().filter("minecraft:campfire"::equals).count() >= 4, "Houses must include smoking chimneys");
        assertEquals(1, map.values().stream().filter("minecraft:composter"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:stonecutter"::equals).count());
        assertEquals(2, map.values().stream().filter("minecraft:barrel"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:loom"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:fletching_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:cartography_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:smithing_table"::equals).count());
        var people = data.getListOrEmpty("entities");
        assertEquals(9, people.size());
        int villagers = 0, golems = 0, cats = 0;
        for (int i = 0; i < people.size(); i++) {
            var entity = people.getCompoundOrEmpty(i);
            String id = entity.getCompoundOrEmpty("nbt").getStringOr("id", "");
            switch (id) {
                case "minecraft:villager" -> villagers++;
                case "minecraft:iron_golem" -> golems++;
                case "minecraft:cat" -> cats++;
                default -> fail("Unexpected entity id: " + id);
            }
            var p = entity.getListOrEmpty("blockPos");
            int x = p.getIntOr(0, -1), y = p.getIntOr(1, -1), z = p.getIntOr(2, -1);
            assertNotNull(map.get(new Pos(x, y - 1, z)));
            int headroom = "minecraft:iron_golem".equals(id) ? 2 : 1;
            for (int h = 0; h <= headroom; h++) {
                assertEquals("minecraft:air", map.getOrDefault(new Pos(x, y + h, z), "minecraft:air"));
            }
        }
        assertEquals(6, villagers);
        assertEquals(1, golems);
        assertEquals(2, cats);
    }

    @Test void homeHasRecessedDoorBedAndSmoker() throws IOException {
        var map = cells(read("hill_home"), 16, 10, 15);
        assertEquals("minecraft:spruce_door", map.get(new Pos(6,1,8)));
        assertEquals("minecraft:white_bed", map.get(new Pos(4,1,13)));
        assertEquals("minecraft:smoker", map.get(new Pos(11,1,12)));
        for (int z = 9; z <= 11; z++) for (int y = 1; y <= 2; y++) {
            assertEquals("minecraft:air", map.get(new Pos(6,y,z)));
        }
    }

    @Test void hillsideSiteIsRepeatableAndContained() {
        var settings = TerrainSettings.defaults().withAlgorithmVersion(1);
        for (WorldOption option : new WorldOption[]{WorldOption.SCENIC_DETAIL, WorldOption.ALPINE_SHALLOWS,
                WorldOption.EDGE_CROWNS, WorldOption.WATERFALL_STRATA, WorldOption.TREE_SILHOUETTES,
                WorldOption.WOODLAND_MIX, WorldOption.WOODLAND_BIOMES, WorldOption.LOCAL_BOULDERS}) {
            settings = settings.withOption(option, 1);
        }
        var terrain = new TerrainEngine(42, settings);
        for (var site : new HillSite[]{new HillSite(5800,75,-8857,3), new HillSite(-18793,83,15816,1)}) {
            int cx = site.x() >> 4, cz = site.z() >> 4;
            assertEquals(site, HillSite.find(42, cx, cz, terrain));
            assertEquals(cx, site.chunkX());
            assertEquals(cz, site.chunkZ());
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    assertEquals(site, HillSite.nearby(42, new net.minecraft.world.level.ChunkPos(cx + dx, cz + dz), terrain),
                        "Every 3x3 neighbour chunk must resolve the same HillSite");
                }
            }
            var bounds = site.bounds();
            assertEquals(10, bounds.getYSpan());
            assertTrue((bounds.getXSpan() == 16 && bounds.getZSpan() == 15)
                || (bounds.getXSpan() == 15 && bounds.getZSpan() == 16));
            for (int u : new int[]{-8,7}) for (int v : new int[]{-8,6}) {
                int dx = u, dz = v;
                for (int i = 0; i < site.turn(); i++) {
                    int prev = dx;
                    dx = -dz;
                    dz = prev;
                }
                assertEquals(cx, (site.x() + dx) >> 4);
                assertEquals(cz, (site.z() + dz) >> 4);
                assertTrue(bounds.isInside(site.x() + dx, site.y(), site.z() + dz));
            }
        }
    }

    private static void assertVillageEntities(CompoundTag data, Map<Pos, String> map,
                                              String villagerType, int expectedVillagers) {
        var entities = data.getListOrEmpty("entities");
        assertEquals(expectedVillagers + 3, entities.size());
        int villagers = 0, golems = 0, cats = 0;
        for (int i = 0; i < entities.size(); i++) {
            var entity = entities.getCompoundOrEmpty(i);
            var nbt = entity.getCompoundOrEmpty("nbt");
            String id = nbt.getStringOr("id", "");
            switch (id) {
                case "minecraft:villager" -> {
                    villagers++;
                    assertEquals(villagerType, nbt.getCompoundOrEmpty("VillagerData").getStringOr("type", ""));
                }
                case "minecraft:iron_golem" -> golems++;
                case "minecraft:cat" -> cats++;
                default -> fail("Unexpected entity id: " + id);
            }
            var p = entity.getListOrEmpty("blockPos");
            int x = p.getIntOr(0, -1), y = p.getIntOr(1, -1), z = p.getIntOr(2, -1);
            String floor = map.get(new Pos(x, y - 1, z));
            assertNotNull(floor, "Missing floor under " + id + " at " + x + "," + y + "," + z);
            assertNotEquals("minecraft:air", floor);
            assertNotEquals("minecraft:water", floor);
            int headroom = "minecraft:iron_golem".equals(id) ? 2 : 1;
            for (int h = 0; h <= headroom; h++) {
                assertEquals("minecraft:air", map.getOrDefault(new Pos(x, y + h, z), "minecraft:air"),
                    "Blocked headroom for " + id + " at " + x + "," + (y + h) + "," + z);
            }
        }
        assertEquals(expectedVillagers, villagers);
        assertEquals(1, golems);
        assertEquals(2, cats);
    }

    @Test void desertWellHasWaterBellBedsLanternsAndResidents() throws IOException {
        var data = read("desert_well");
        var map = cells(data, 30, 14, 43);
        assertEquals(12, map.values().stream().filter("minecraft:lime_bed"::equals).count());
        assertEquals(2, map.values().stream().filter("minecraft:water"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 7);
        assertEquals(1, map.values().stream().filter("minecraft:composter"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:loom"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:fletching_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:cartography_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:stonecutter"::equals).count());
        assertVillageEntities(data, map, "minecraft:desert", 6);
    }

    @Test void savannaSquareHasBellBedsLanternsAndResidents() throws IOException {
        var data = read("savanna_square");
        var map = cells(data, 50, 15, 29);
        assertEquals(8, map.values().stream().filter("minecraft:orange_bed"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 8);
        assertEquals(1, map.values().stream().filter("minecraft:loom"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:fletching_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:cartography_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:smithing_table"::equals).count());
        assertVillageEntities(data, map, "minecraft:savanna", 4);
    }

    @Test void taigaYardHasBellBedsLanternsAndResidents() throws IOException {
        var data = read("taiga_yard");
        var map = cells(data, 36, 16, 32);
        assertEquals(8, map.values().stream().filter("minecraft:red_bed"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 3);
        assertEquals(1, map.values().stream().filter("minecraft:stonecutter"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:smithing_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:barrel"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:fletching_table"::equals).count());
        assertVillageEntities(data, map, "minecraft:taiga", 4);
    }

    @Test void snowyLaneHasBellBedsLanternsAndResidents() throws IOException {
        var data = read("snowy_lane");
        var map = cells(data, 31, 16, 32);
        assertEquals(8, map.values().stream().filter("minecraft:light_blue_bed"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 4);
        assertEquals(1, map.values().stream().filter("minecraft:loom"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:barrel"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:cartography_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:fletching_table"::equals).count());
        assertVillageEntities(data, map, "minecraft:snow", 4);
    }

    @Test void aridOutpostHasLootChestAndCages() throws IOException {
        var data = read("arid_outpost");
        var map = cells(data, 23, 19, 20);
        assertEquals("minecraft:chest", map.get(new Pos(10, 1, 18)));
        var blocks = data.getListOrEmpty("blocks");
        int loot = 0;
        for (int i = 0; i < blocks.size(); i++) {
            var tag = blocks.getCompoundOrEmpty(i).getCompoundOrEmpty("nbt");
            if ("minecraft:chests/pillager_outpost".equals(tag.getStringOr("LootTable", ""))) loot++;
        }
        assertEquals(1, loot);
        assertTrue(map.values().stream().filter("minecraft:iron_bars"::equals).count() >= 30);
        assertTrue(map.values().stream().filter(id -> id.endsWith("_banner")).count() >= 4);
    }

    @Test void hillHomeClearableAllowsSurfaceBushesNotTrees() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.BUSH.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.FIREFLY_BUSH.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.LEAF_LITTER.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.PINK_PETALS.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.BROWN_MUSHROOM.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.RED_MUSHROOM.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.MOSS_CARPET.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.SHORT_GRASS.defaultBlockState()));
        assertTrue(HillHome.clearable(net.minecraft.world.level.block.Blocks.ROSE_BUSH.defaultBlockState()));
        assertFalse(HillHome.clearable(net.minecraft.world.level.block.Blocks.OAK_LEAVES.defaultBlockState()));
        assertFalse(HillHome.clearable(net.minecraft.world.level.block.Blocks.CHERRY_LEAVES.defaultBlockState()));
        assertFalse(HillHome.clearable(net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState()));
        assertFalse(HillHome.clearable(net.minecraft.world.level.block.Blocks.WATER.defaultBlockState()));
    }

    @Test void hillHomeConflictRespectsTwoBlockMargin() {
        var site = new HillSite(5800, 75, -8857, 3);
        var b = site.bounds();
        assertFalse(HillHome.conflicts(site, java.util.List.of()));
        assertTrue(HillHome.conflicts(site, java.util.List.of(
            new net.minecraft.world.level.levelgen.structure.BoundingBox(
                b.maxX() + 2, b.minY(), b.minZ(), b.maxX() + 4, b.maxY(), b.maxZ()))));
        assertFalse(HillHome.conflicts(site, java.util.List.of(
            new net.minecraft.world.level.levelgen.structure.BoundingBox(
                b.maxX() + 3, b.minY(), b.minZ(), b.maxX() + 5, b.maxY(), b.maxZ()))));
    }

    @Test void terraceVillageHasTwoLevelsRetainingMasonryBedsBellAndResidents() throws IOException {
        var data = read("terrace_village");
        var map = cells(data, 27, 17, 25);
        assertEquals(8, map.values().stream().filter("minecraft:white_bed"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 10);
        assertEquals(1, map.values().stream().filter("minecraft:stonecutter"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:loom"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:cartography_table"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:barrel"::equals).count() >= 1);
        assertTrue(map.values().stream().filter("minecraft:cobblestone"::equals).count() >= 400,
            "Terrace village must include solid retaining foundation masonry");
        assertTrue(map.values().stream().filter("minecraft:campfire"::equals).count() >= 2,
            "Terrace village houses must include smoking chimneys");
        assertVillageEntities(data, map, "minecraft:plains", 4);
    }

    @Test void slopeWatchHasLootChestLanternsAndRetainingBase() throws IOException {
        var data = read("slope_watch");
        var map = cells(data, 19, 20, 24);
        assertEquals(1, map.values().stream().filter("minecraft:chest"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:lantern"::equals).count() >= 6);
        assertTrue(map.values().stream().filter("minecraft:cobblestone"::equals).count() >= 300);
        assertTrue(map.values().stream().filter(id -> id.endsWith("_banner")).count() >= 4);
        var blocks = data.getListOrEmpty("blocks");
        int loot = 0;
        for (int i = 0; i < blocks.size(); i++) {
            var tag = blocks.getCompoundOrEmpty(i).getCompoundOrEmpty("nbt");
            if ("minecraft:chests/pillager_outpost".equals(tag.getStringOr("LootTable", ""))) loot++;
        }
        assertEquals(1, loot);
    }

    @Test void oldFerryHasLandingBarrelsAndHangingLanterns() throws IOException {
        var data = read("old_ferry");
        var map = cells(data, 8, 7, 8);
        assertEquals(2, map.values().stream().filter("minecraft:barrel"::equals).count());
        assertEquals(2, map.values().stream().filter("minecraft:lantern"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:oak_planks"::equals).count() >= 20);
        assertEquals("minecraft:barrel", map.get(new Pos(6, 1, 3)));
    }

    @Test void caravanseraiHasArchesBedsBarrelsLanternsAndDesertLoot() throws IOException {
        var data = read("caravanserai");
        var map = cells(data, 17, 8, 23);
        assertEquals(4, map.values().stream().filter("minecraft:brown_bed"::equals).count());
        assertEquals(2, map.values().stream().filter("minecraft:barrel"::equals).count());
        assertEquals(2, map.values().stream().filter("minecraft:lantern"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:chest"::equals).count());
        var blocks = data.getListOrEmpty("blocks");
        int loot = 0;
        for (int i = 0; i < blocks.size(); i++) {
            var tag = blocks.getCompoundOrEmpty(i).getCompoundOrEmpty("nbt");
            if ("minecraft:chests/village/village_desert_house".equals(tag.getStringOr("LootTable", ""))) loot++;
        }
        assertEquals(1, loot);
    }

    @Test void jungleCrownsHasLivingTreeDeckBedsBellAndJungleResidents() throws IOException {
        var data = read("jungle_crowns");
        var map = cells(data, 13, 21, 31);
        assertEquals(4, map.values().stream().filter("minecraft:green_bed"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertEquals(4, map.values().stream().filter("minecraft:lantern"::equals).count());
        assertTrue(map.values().stream().filter("minecraft:jungle_log"::equals).count() >= 140,
            "Jungle crowns must embed a rooted 3x3 living jungle trunk");
        assertTrue(map.values().stream().filter("minecraft:jungle_leaves"::equals).count() >= 250,
            "Jungle crowns must embed a persistent rainforest canopy");
        var entities = data.getListOrEmpty("entities");
        assertEquals(4, entities.size()); // 2 jungle villagers + 1 golem + 1 cat
        int villagers = 0, golems = 0, cats = 0;
        for (int i = 0; i < entities.size(); i++) {
            var entity = entities.getCompoundOrEmpty(i);
            var nbt = entity.getCompoundOrEmpty("nbt");
            String id = nbt.getStringOr("id", "");
            switch (id) {
                case "minecraft:villager" -> {
                    villagers++;
                    assertEquals("minecraft:jungle", nbt.getCompoundOrEmpty("VillagerData").getStringOr("type", ""));
                }
                case "minecraft:iron_golem" -> golems++;
                case "minecraft:cat" -> cats++;
                default -> fail("Unexpected entity id: " + id);
            }
            var p = entity.getListOrEmpty("blockPos");
            int x = p.getIntOr(0, -1), y = p.getIntOr(1, -1), z = p.getIntOr(2, -1);
            String floor = map.get(new Pos(x, y - 1, z));
            assertNotNull(floor);
            assertNotEquals("minecraft:air", floor);
            int headroom = "minecraft:iron_golem".equals(id) ? 2 : 1;
            for (int h = 0; h <= headroom; h++) {
                assertEquals("minecraft:air", map.getOrDefault(new Pos(x, y + h, z), "minecraft:air"));
            }
        }
        assertEquals(2, villagers);
        assertEquals(1, golems);
        assertEquals(1, cats);
    }

    @Test void jungleTiersHasWaterWellTwinStairsBedsBellAndJungleResidents() throws IOException {
        var data = read("jungle_tiers");
        var map = cells(data, 16, 17, 30);
        assertEquals(1, map.values().stream().filter("minecraft:water"::equals).count());
        assertEquals(8, map.values().stream().filter("minecraft:green_bed"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        assertEquals(4, map.values().stream().filter("minecraft:lantern"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:composter"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:barrel"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:cartography_table"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:stonecutter"::equals).count());
        assertVillageEntities(data, map, "minecraft:jungle", 4);
    }

    @Test void frequencyGateIsDeterministicMonotonicAndRespectsZeroAndOne() {
        int passHalf = 0;
        for (int cx = -25; cx < 25; cx++) {
            for (int cz = -25; cz < 25; cz++) {
                assertFalse(SettlementLayouts.passesFrequency(0.0, 42L, cx, cz, SettlementLayouts.VILLAGE_SALT));
                assertTrue(SettlementLayouts.passesFrequency(1.0, 42L, cx, cz, SettlementLayouts.VILLAGE_SALT));
                boolean p25 = SettlementLayouts.passesFrequency(0.25, 42L, cx, cz, SettlementLayouts.VILLAGE_SALT);
                boolean p50 = SettlementLayouts.passesFrequency(0.50, 42L, cx, cz, SettlementLayouts.VILLAGE_SALT);
                boolean p75 = SettlementLayouts.passesFrequency(0.75, 42L, cx, cz, SettlementLayouts.VILLAGE_SALT);
                if (p25) assertTrue(p50);
                if (p50) {
                    assertTrue(p75);
                    passHalf++;
                }
            }
        }
        assertTrue(passHalf > 1050 && passHalf < 1450, "Expected ~50% pass rate, got " + passHalf + "/2500");
    }

    @Test void jungleSettlementExcludesBambooJungleAndRespectsFrequencyZero() {
        var base = TerrainSettings.defaults().withAlgorithmVersion(1);
        var terrain = new TerrainEngine(42L, base);
        var zeroVillages = new TerrainEngine(42L, base.withOption(WorldOption.VILLAGE_FREQUENCY, 0.0));
        int tested = 0;
        for (int gi = -20; gi <= 20; gi++) {
            for (int gj = -20; gj <= 20; gj++) {
                var site = JungleSettlement.findAtCell(42L, gi, gj, terrain);
                if (site == null) continue;
                tested++;
                assertEquals(dev.stratafront.terrain.BiomeKind.JUNGLE, terrain.surfaceBiome(site.x(), site.z()));
                assertNull(JungleSettlement.nearby(42L, new net.minecraft.world.level.ChunkPos(site.ownerCx(), site.ownerCz()), zeroVillages),
                    "VILLAGE_FREQUENCY=0 must disable jungle settlements");
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        assertEquals(site, JungleSettlement.nearby(42L,
                            new net.minecraft.world.level.ChunkPos(site.ownerCx() + dx, site.ownerCz() + dz), terrain),
                            "All 3x3 neighbours must agree on the exact same JungleSettlement.Site");
                    }
                }
                if (tested >= 4) return;
            }
        }
    }

    @Test void allSixteenLocateStructuresAndTagsExistInResources() {
        String[] structures = {
            "market_green", "terrace_village", "desert_well", "savanna_square",
            "taiga_yard", "snowy_lane", "jungle_crowns", "jungle_tiers",
            "plains_watch", "slope_watch", "arid_outpost",
            "meadow_mill", "stone_mill", "old_ferry", "caravanserai", "hill_home"
        };
        for (String s : structures) {
            assertNotNull(SettlementTemplatesTest.class.getResourceAsStream(
                "/data/stratafront_wgo/worldgen/structure/" + s + ".json"), "Missing structure JSON: " + s);
        }
        for (String tag : new String[]{"village", "village_type", "outpost", "mill", "landmark", "all"}) {
            assertNotNull(SettlementTemplatesTest.class.getResourceAsStream(
                "/data/stratafront_wgo/tags/worldgen/structure/" + tag + ".json"), "Missing structure tag JSON: " + tag);
        }
        assertNotNull(SettlementTemplatesTest.class.getResourceAsStream(
            "/data/stratafront_wgo/worldgen/template_pool/empty.json"));
        assertNotNull(SettlementTemplatesTest.class.getResourceAsStream(
            "/data/stratafront_wgo/worldgen/world_preset/structure_studio.json"));
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        assertEquals(16, StructureStudioGenerator.CATALOG.size());
    }

    @Test void customVillagesReplaceAllVillageBiomesIncludingYosemite() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults().withAlgorithmVersion(1));
        int replaced = 0;
        for (int cx = -60; cx <= 60; cx += 4) {
            for (int cz = -60; cz <= 60; cz += 4) {
                var pred = SettlementLayouts.predict("village_plains", 42L,
                    new net.minecraft.world.level.ChunkPos(cx, cz), terrain);
                if (pred != null) {
                    assertTrue(pred.name().equals("market_green") || pred.name().equals("terrace_village"));
                    replaced++;
                }
            }
        }
        assertTrue(replaced > 20, "Expected broad custom village replacement across all eligible dry biomes, got " + replaced);
    }
}
