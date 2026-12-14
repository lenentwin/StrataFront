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
        var map = cells(data, 17, 15, 25);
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
    }

    @Test void marketHasHomesWaterAndResidents() throws IOException {
        var data = read("market_green");
        var map = cells(data, 69, 10, 45);
        assertEquals(6, map.values().stream().filter("minecraft:lime_bed"::equals).count());
        assertEquals(5, map.values().stream().filter("minecraft:water"::equals).count());
        assertEquals(30, map.values().stream().filter("minecraft:carrots"::equals).count());
        assertEquals(1, map.values().stream().filter("minecraft:bell"::equals).count());
        var people = data.getListOrEmpty("entities");
        assertEquals(3, people.size());
        for (int i = 0; i < people.size(); i++) {
            var villager = people.getCompoundOrEmpty(i);
            assertEquals("minecraft:villager", villager.getCompoundOrEmpty("nbt").getStringOr("id",""));
            var p = villager.getListOrEmpty("blockPos");
            int x = p.getIntOr(0,-1), y = p.getIntOr(1,-1), z = p.getIntOr(2,-1);
            assertNotNull(map.get(new Pos(x,y-1,z)));
            for (int h = 0; h <= 1; h++) {
                assertEquals("minecraft:air", map.getOrDefault(new Pos(x,y+h,z), "minecraft:air"));
            }
        }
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
            for (int u : new int[]{-8,7}) for (int v : new int[]{-8,6}) {
                int dx = u, dz = v;
                for (int i = 0; i < site.turn(); i++) {
                    int prev = dx;
                    dx = -dz;
                    dz = prev;
                }
                assertEquals(cx, (site.x() + dx) >> 4);
                assertEquals(cz, (site.z() + dz) >> 4);
            }
        }
    }
}
