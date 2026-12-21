package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.trees.ForestDecorator;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

final class HydrologyV3ArtifactsAndCacheTest {
    private static final long SEED_NW4 = 7005345960790148200L;

    private static TerrainSettings loadOverworldPreset() {
        try (var stream = HydrologyV3ArtifactsAndCacheTest.class.getResourceAsStream(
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
    void v3EliminatesTunnelScarFloatingLakeArchAndEndpointCrater() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);

        // Shot 1: buried tunnel ridge around (38336, 16075) and (38416, 15995) must not carry wet surface influence.
        assertEquals(0.0, engine.sample(38336, 16075).riverInfluence(), 1e-9,
            "Buried river tunnel must not leave riverInfluence on high ridge");
        assertEquals(0.0, engine.sample(38416, 15995).riverInfluence(), 1e-9,
            "Buried river tunnel must not leave riverInfluence on high ridge");

        // Shot 2: dry lake skirt beside (38800, 10292) must not spike +20 blocks into a floating dirt arch.
        for (int x = 38794; x <= 38806; x += 2) {
            TerrainEngine.Column col = engine.sample(x, 10292);
            assertTrue(col.height() <= 73 && col.height() >= 68,
                "Unexpected wall/dip on lake skirt at x=" + x + ": h=" + col.height());
        }

        // Shot 3: hillside at (38748, 10457) above narrow headwater tunnel start must not collapse into a 37-block pit.
        for (int x = 38732; x <= 38764; x += 4) {
            TerrainEngine.Column col = engine.sample(x, 10457);
            assertTrue(col.height() >= 115,
                "Unexpected circular endpoint crater at x=" + x + ": h=" + col.height());
        }

        // Unit check on RiverLakeContact: v3 skips dry-skirt tunnel roof lift while v2 preserves legacy behavior.
        LakeBasins.Sample drySkirt = new LakeBasins.Sample(1.0, 63, 70.8, 0.2, 0.0, true, 0.8);
        Drainage.Channel buriedStream = new Drainage.Channel(0.9, 0.3, 63.0, -1.3, 0, 1.0, 0.0, 21.7, 1.4, 0.0, false, true, 5.6);
        assertEquals(drySkirt.bed(), RiverLakeContact.resolve(drySkirt, buriedStream, 113.5, true, true).bed(), 1e-9);
        assertTrue(RiverLakeContact.resolve(drySkirt, buriedStream, 113.5, true, false).bed() > 85.0);
    }

    @Test
    void v3HeadwaterPondsAreSubstantiallyEnlarged() {
        TerrainSettings v3 = loadOverworldPreset();
        Island island = new Island(SEED_NW4, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, v3);
        List<Double> pondRadii = new ArrayList<>();
        for (LakeBasins.Basin b : drainage.lakes().basins()) {
            if (b.tier() == LakeBasins.Tier.POND) {
                pondRadii.add(Math.sqrt(b.shape().major() * b.shape().minor()) * v3.effectiveScale());
            }
        }
        assertTrue(pondRadii.size() >= 20, "Expected headwater ponds, got " + pondRadii.size());
        Collections.sort(pondRadii);
        double median = pondRadii.get(pondRadii.size() / 2);
        assertTrue(median >= 55.0, "Expected enlarged v3 headwater pond median eqRadius >= 55 blk, got " + median);
    }

    @Test
    void clearAllCachesReleasesTerrainSubCachesAndForestTemplates() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        for (int z = 0; z < 160; z += 16) {
            for (int x = 0; x < 160; x += 16) {
                TerrainEngine.Column col = engine.sample(x, z);
                engine.caves().sample(x, z, col);
                engine.entrances().aroundChunk(x, z);
                engine.microgeomorphology().springsForChunk(x, z);
            }
        }

        TerrainEngine.clearAllCaches();
        ForestDecorator.clearCaches();

        Field cellsF = TerrainEngine.class.getDeclaredField("cells");
        cellsF.setAccessible(true);
        assertTrue(((Map<?, ?>) cellsF.get(engine)).isEmpty());

        Field regionF = TerrainEngine.class.getDeclaredField("regionCache");
        regionF.setAccessible(true);
        var regionArr = (java.util.concurrent.atomic.AtomicLongArray) regionF.get(engine);
        for (int i = 0; i < regionArr.length(); i++) {
            assertEquals(0L, regionArr.get(i));
        }

        Field entF = CaveEntrances.class.getDeclaredField("cache");
        entF.setAccessible(true);
        assertTrue(((Map<?, ?>) entF.get(engine.entrances())).isEmpty());

        Field microF = Microgeomorphology.class.getDeclaredField("springCache");
        microF.setAccessible(true);
        AtomicReferenceArray<?> springs = (AtomicReferenceArray<?>) microF.get(engine.microgeomorphology());
        if (springs != null) {
            for (int i = 0; i < springs.length(); i++) {
                assertEquals(null, springs.get(i));
            }
        }

        Field willowsF = ForestDecorator.class.getDeclaredField("WILLOWS");
        willowsF.setAccessible(true);
        AtomicReferenceArray<?> willows = (AtomicReferenceArray<?>) willowsF.get(null);
        for (int i = 0; i < willows.length(); i++) {
            assertEquals(null, willows.get(i));
        }
    }
}
