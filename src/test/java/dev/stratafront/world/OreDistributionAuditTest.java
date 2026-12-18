package dev.stratafront.world;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.world.StrataOreBlocks.Host;
import dev.stratafront.world.StrataOreBlocks.Ore;
import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class OreDistributionAuditTest {
    private static final long SEED = 42L;
    private static final Map<Block, Ore> BLOCK_TO_ORE = new IdentityHashMap<>();
    private static Set<Block> DEEPSLATE_ORES;
    private static Strategy<BlockState> BLOCK_PALETTE;

    @BeforeAll
    static void bootstrapMinecraftAndStrataOres() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        ensureStrataOreBlocksRegistered();
        BLOCK_PALETTE = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);

        BLOCK_TO_ORE.put(Blocks.COAL_ORE, Ore.COAL);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_COAL_ORE, Ore.COAL);
        BLOCK_TO_ORE.put(Blocks.IRON_ORE, Ore.IRON);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_IRON_ORE, Ore.IRON);
        BLOCK_TO_ORE.put(Blocks.COPPER_ORE, Ore.COPPER);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_COPPER_ORE, Ore.COPPER);
        BLOCK_TO_ORE.put(Blocks.GOLD_ORE, Ore.GOLD);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_GOLD_ORE, Ore.GOLD);
        BLOCK_TO_ORE.put(Blocks.REDSTONE_ORE, Ore.REDSTONE);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_REDSTONE_ORE, Ore.REDSTONE);
        BLOCK_TO_ORE.put(Blocks.LAPIS_ORE, Ore.LAPIS);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_LAPIS_ORE, Ore.LAPIS);
        BLOCK_TO_ORE.put(Blocks.DIAMOND_ORE, Ore.DIAMOND);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_DIAMOND_ORE, Ore.DIAMOND);
        BLOCK_TO_ORE.put(Blocks.EMERALD_ORE, Ore.EMERALD);
        BLOCK_TO_ORE.put(Blocks.DEEPSLATE_EMERALD_ORE, Ore.EMERALD);
        DEEPSLATE_ORES = Set.of(
            Blocks.DEEPSLATE_COAL_ORE,
            Blocks.DEEPSLATE_IRON_ORE,
            Blocks.DEEPSLATE_COPPER_ORE,
            Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.DEEPSLATE_REDSTONE_ORE,
            Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.DEEPSLATE_EMERALD_ORE
        );
        for (Host host : Host.values()) {
            for (Ore ore : Ore.values()) {
                BLOCK_TO_ORE.put(StrataOreBlocks.get(host, ore), ore);
            }
        }
    }

    private static void ensureStrataOreBlocksRegistered() throws Exception {
        if (BuiltInRegistries.BLOCK.containsKey(Stratafront.id("andesite_coal_ore"))) {
            registerMissingBlockStates();
            return;
        }
        Field frozenField = MappedRegistry.class.getDeclaredField("frozen");
        Field intrusiveField = MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
        frozenField.setAccessible(true);
        intrusiveField.setAccessible(true);

        boolean blockFrozen = frozenField.getBoolean(BuiltInRegistries.BLOCK);
        Object blockIntrusive = intrusiveField.get(BuiltInRegistries.BLOCK);
        boolean itemFrozen = frozenField.getBoolean(BuiltInRegistries.ITEM);
        Object itemIntrusive = intrusiveField.get(BuiltInRegistries.ITEM);

        if (blockFrozen) {
            frozenField.setBoolean(BuiltInRegistries.BLOCK, false);
            intrusiveField.set(BuiltInRegistries.BLOCK, new IdentityHashMap<>());
        }
        if (itemFrozen) {
            frozenField.setBoolean(BuiltInRegistries.ITEM, false);
            intrusiveField.set(BuiltInRegistries.ITEM, new IdentityHashMap<>());
        }
        try {
            StrataOreBlocks.allBlocks();
            registerMissingBlockStates();
        } finally {
            frozenField.setBoolean(BuiltInRegistries.BLOCK, blockFrozen);
            intrusiveField.set(BuiltInRegistries.BLOCK, blockIntrusive);
            frozenField.setBoolean(BuiltInRegistries.ITEM, itemFrozen);
            intrusiveField.set(BuiltInRegistries.ITEM, itemIntrusive);
        }
    }

    private static void registerMissingBlockStates() {
        for (Block block : StrataOreBlocks.allBlocks()) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (Block.BLOCK_STATE_REGISTRY.getId(state) == -1) {
                    Block.BLOCK_STATE_REGISTRY.add(state);
                }
            }
        }
    }

    private static TerrainSettings tierSettings(double mountainsMeters, double verticalScale, double highOreMinY) {
        TerrainSettings d = TerrainSettings.defaults();
        return new TerrainSettings(
            d.temperature(),
            d.humidity(),
            d.erosion(),
            d.scale(),
            mountainsMeters / 1500.0,
            d.biomeRules(),
            d.landscape(),
            d.fieldShrubDensity(),
            d.natural(),
            d.options(),
            d.waterfalls(),
            d.caves(),
            d.algorithmVersion()
        )
            .withOption(WorldOption.VERTICAL_SCALE, verticalScale)
            .withOption(WorldOption.HIGH_ORE_MIN_Y, highOreMinY)
            .withOption(WorldOption.HIGH_ORE_CHANCE, 1.0);
    }

    private static int[] findTallPeak(TerrainEngine engine, int minRequiredHeight) {
        int bestX = 0;
        int bestZ = 0;
        int bestH = Integer.MIN_VALUE;
        for (int z = -12000; z <= 12000; z += 320) {
            for (int x = -12000; x <= 12000; x += 320) {
                int h = engine.sample(x, z).height();
                if (h > bestH) {
                    bestH = h;
                    bestX = x;
                    bestZ = z;
                }
            }
        }
        assertTrue(bestH >= minRequiredHeight, "Expected peak >= " + minRequiredHeight + ", got " + bestH);
        return new int[]{bestX, bestZ, bestH};
    }

    private static LevelChunkSection emptySection(BlockState fill) {
        return new LevelChunkSection(new PalettedContainer<>(fill, BLOCK_PALETTE), null);
    }

    @Test
    void highOreAndDeepOreBitMasksAreStrictlyDisjoint() {
        long[] highMasks = {
            ColumnBlocks.HIGH_ORE_GATE_MASK,
            ColumnBlocks.HIGH_ORE_DX_MASK << ColumnBlocks.HIGH_ORE_DX_SHIFT,
            ColumnBlocks.HIGH_ORE_DZ_MASK << ColumnBlocks.HIGH_ORE_DZ_SHIFT,
            ColumnBlocks.HIGH_ORE_DY_MASK << ColumnBlocks.HIGH_ORE_DY_SHIFT,
            ColumnBlocks.HIGH_ORE_ROLL_MASK << ColumnBlocks.HIGH_ORE_ROLL_SHIFT
        };
        for (int i = 0; i < highMasks.length; i++) {
            for (int j = i + 1; j < highMasks.length; j++) {
                assertEquals(0L, highMasks[i] & highMasks[j],
                    "highOre bit masks overlap between field " + i + " and field " + j);
            }
        }

        long[] deepMasks = {
            ColumnBlocks.DEEP_ORE_GATE_MASK,
            ColumnBlocks.DEEP_ORE_DX_MASK << ColumnBlocks.DEEP_ORE_DX_SHIFT,
            ColumnBlocks.DEEP_ORE_DZ_MASK << ColumnBlocks.DEEP_ORE_DZ_SHIFT,
            ColumnBlocks.DEEP_ORE_DY_MASK << ColumnBlocks.DEEP_ORE_DY_SHIFT,
            ColumnBlocks.DEEP_ORE_ROLL_MASK << ColumnBlocks.DEEP_ORE_ROLL_SHIFT
        };
        for (int i = 0; i < deepMasks.length; i++) {
            for (int j = i + 1; j < deepMasks.length; j++) {
                assertEquals(0L, deepMasks[i] & deepMasks[j],
                    "deepOre bit masks overlap between field " + i + " and field " + j);
            }
        }
    }

    @Test
    void tuffForHostHonorsAltitudeWhilePreservingLegacyOverload() {
        BlockState tuff = Blocks.TUFF.defaultBlockState();
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();

        for (Ore ore : Ore.values()) {
            BlockState deepExpected = StrataOreBlocks.forHost(deepslate, ore, -100);
            BlockState stoneExpected = StrataOreBlocks.forHost(stone, ore, 500);

            assertEquals(deepExpected, StrataOreBlocks.forHost(tuff, ore, -100),
                "Sub-zero tuff must use deepslate ore for " + ore);
            assertEquals(stoneExpected, StrataOreBlocks.forHost(tuff, ore, 0),
                "Tuff at Y=0 must use stone-style ore for " + ore);
            assertEquals(stoneExpected, StrataOreBlocks.forHost(tuff, ore, 500),
                "Alpine tuff at Y=500 must use stone-style ore for " + ore);
            assertEquals(deepExpected, StrataOreBlocks.forHost(tuff, ore),
                "Legacy 2-arg forHost must stay compatible for " + ore);
            assertEquals(deepExpected, StrataOreBlocks.forHost(deepslate, ore, 500),
                "Deepslate must remain deepslate ore even above Y=0 for " + ore);
            assertEquals(stoneExpected, StrataOreBlocks.forHost(stone, ore, -100),
                "Stone must remain stone ore even below Y=0 for " + ore);
        }

        assertEquals(Blocks.IRON_ORE.defaultBlockState(),
            StrataOreBlocks.matchHost(tuff, Blocks.IRON_ORE.defaultBlockState(), 600));
        assertEquals(Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(),
            StrataOreBlocks.matchHost(tuff, Blocks.IRON_ORE.defaultBlockState(), -120));
    }

    @Test
    void remapVanillaOresCrossesVerticalSectionBoundariesAndHandlesEmbeddedDeepslateOres() {
        LevelChunkSection lower = emptySection(Blocks.STONE.defaultBlockState());
        LevelChunkSection middle = emptySection(Blocks.STONE.defaultBlockState());
        LevelChunkSection upper = emptySection(Blocks.STONE.defaultBlockState());

        // Host only in lower (y=15) and upper (y=0); middle has NO strata host rock itself.
        lower.setBlockState(3, 15, 4, Blocks.ANDESITE.defaultBlockState(), false);
        upper.setBlockState(7, 0, 8, Blocks.GRANITE.defaultBlockState(), false);
        middle.setBlockState(3, 0, 4, Blocks.IRON_ORE.defaultBlockState(), false);
        middle.setBlockState(7, 15, 8, Blocks.COAL_ORE.defaultBlockState(), false);
        middle.setBlockState(5, 5, 5, Blocks.GOLD_ORE.defaultBlockState(), false); // untouched in stone

        // Deepslate ore embedded inside DIORITE (6 neighbors) vs brushing 1 ANDESITE inside DEEPSLATE.
        LevelChunkSection deep = emptySection(Blocks.DEEPSLATE.defaultBlockState());
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    deep.setBlockState(4 + dx, 4 + dy, 4 + dz, Blocks.DIORITE.defaultBlockState(), false);
                }
            }
        }
        deep.setBlockState(4, 4, 4, Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState(), false);
        deep.setBlockState(12, 8, 12, Blocks.ANDESITE.defaultBlockState(), false);
        deep.setBlockState(11, 8, 12, Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(), false);

        StrataGenerator.remapVanillaOresToStrata(new LevelChunkSection[]{deep, lower, middle, upper});

        assertEquals(StrataOreBlocks.get(Host.ANDESITE, Ore.IRON).defaultBlockState(), middle.getBlockState(3, 0, 4),
            "Ore at y=0 must detect strata host at y=15 of section below");
        assertEquals(StrataOreBlocks.get(Host.GRANITE, Ore.COAL).defaultBlockState(), middle.getBlockState(7, 15, 8),
            "Ore at y=15 must detect strata host at y=0 of section above");
        assertEquals(Blocks.GOLD_ORE.defaultBlockState(), middle.getBlockState(5, 5, 5),
            "Unadjacent stone ore must remain vanilla gold ore");
        assertEquals(StrataOreBlocks.get(Host.DIORITE, Ore.DIAMOND).defaultBlockState(), deep.getBlockState(4, 4, 4),
            "Deepslate ore embedded inside diorite must remap to diorite diamond ore");
        assertEquals(Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(), deep.getBlockState(11, 8, 12),
            "Deepslate ore surrounded by deepslate brushing one andesite must stay deepslate ore");
    }

    @Test
    void standardBoundsKeepDeepOresDisabledAndUniformDeepslateFastPath() {
        TerrainEngine standard = new TerrainEngine(SEED, TerrainSettings.defaults(), new WorldBounds(-64, 1728, TerrainEngine.SEA_LEVEL));
        boolean foundUniform = false;
        for (int z = -256; z <= 256 && !foundUniform; z += 32) {
            for (int x = -256; x <= 256 && !foundUniform; x += 32) {
                ColumnBlocks col = new ColumnBlocks(standard, SEED, x, z, List.of());
                if (col.uniformDeepslate(-48)) {
                    foundUniform = true;
                }
            }
        }
        assertTrue(foundUniform, "Standard world must retain uniformDeepslate fast path above minY + bedrock");

        // On Extended (-256), Abyss (-304), and Olympus (-256), sections intersecting [minY + 8, -65]
        // must never skip ColumnBlocks.at via uniformDeepslate.
        TerrainEngine extended = new TerrainEngine(SEED, tierSettings(1880, 1.15, 240), new WorldBounds(-256, 2032, TerrainEngine.SEA_LEVEL));
        TerrainEngine abyss = new TerrainEngine(SEED, tierSettings(3500, 1.85, 420), new WorldBounds(-304, 3792, TerrainEngine.SEA_LEVEL));
        TerrainEngine olympus = new TerrainEngine(SEED, tierSettings(4800, 2.20, 420), new WorldBounds(-256, 5888, TerrainEngine.SEA_LEVEL));

        for (TerrainEngine engine : List.of(extended, abyss, olympus)) {
            ColumnBlocks deepCol = new ColumnBlocks(engine, SEED, 0, 0, List.of());
            assertFalse(deepCol.uniformDeepslate(-80), "Deep ore band must disable uniformDeepslate at Y=-80..-65");
            assertFalse(deepCol.uniformDeepslate(engine.bounds().minY() + 16),
                "Deep ore band must disable uniformDeepslate near minY + 16");
        }
    }

    @Test
    void columnBlocksOreQueriesAreOrderIndependentAcrossThresholds() {
        TerrainEngine abyss = new TerrainEngine(SEED, tierSettings(3500, 1.85, 420), new WorldBounds(-304, 3792, TerrainEngine.SEA_LEVEL));
        int[] peak = findTallPeak(abyss, 700);
        int px = peak[0];
        int pz = peak[1];
        for (int dx = 0; dx < 8; dx++) {
            for (int dz = 0; dz < 8; dz++) {
                ColumnBlocks up = new ColumnBlocks(abyss, SEED, px + dx, pz + dz, List.of());
                ColumnBlocks down = new ColumnBlocks(abyss, SEED, px + dx, pz + dz, List.of());
                int minY = 380;
                int maxY = Math.min(up.terrainColumn().height(), 520);
                if (maxY <= minY) {
                    continue;
                }
                BlockState[] upStates = new BlockState[maxY - minY + 1];
                for (int y = minY; y <= maxY; y++) {
                    upStates[y - minY] = up.at(y);
                }
                for (int y = maxY; y >= minY; y--) {
                    assertEquals(upStates[y - minY], down.at(y),
                        "ColumnBlocks.at must be order-independent at (" + (px + dx) + "," + y + "," + (pz + dz) + ")");
                }
            }
        }
    }

    @Test
    void extendedAbyssAndOlympusCoverAllEightOresWithoutAbyssGapOrFlooding() {
        record TierCase(String name, WorldBounds bounds, TerrainSettings settings, int deepSampleMin, int highOreMinY) {}
        List<TierCase> tiers = List.of(
            new TierCase("Extended2K", new WorldBounds(-256, 2032, TerrainEngine.SEA_LEVEL), tierSettings(1880, 1.15, 240), -175, 240),
            new TierCase("Abyss4K", new WorldBounds(-304, 3792, TerrainEngine.SEA_LEVEL), tierSettings(3500, 1.85, 420), -223, 420),
            new TierCase("Olympus6K", new WorldBounds(-256, 5888, TerrainEngine.SEA_LEVEL), tierSettings(4800, 2.20, 420), -175, 420)
        );

        for (TierCase tc : tiers) {
            TerrainEngine engine = new TerrainEngine(SEED, tc.settings(), tc.bounds());
            int[] peak = findTallPeak(engine, 700);
            int px = peak[0];
            int pz = peak[1];

            Map<Ore, Long> highCoreCounts = new EnumMap<>(Ore.class);
            Map<Ore, Long> deepCounts = new EnumMap<>(Ore.class);
            long highCoreRock = 0;
            long deepRock = 0;
            long gapRock = 0;
            long gapIron = 0;
            long shallowDiamond = 0;
            long sub480Emerald = 0;
            long alpineTuffDeepslateOres = 0;

            // Sample centroid balance for iron/coal/copper across 8-block cells to catch any RNG bit correlation.
            double sumZIron = 0;
            double sumZCoal = 0;
            double sumZCopper = 0;
            long cntIron = 0;
            long cntCoal = 0;
            long cntCopper = 0;

            // 64x64 patch around the tallest peak gives 64 horizontal 8x8 cells per slice for tight variance.
            for (int dz = -32; dz < 32; dz++) {
                for (int dx = -32; dx < 32; dx++) {
                    int x = px + dx;
                    int z = pz + dz;
                    ColumnBlocks col = new ColumnBlocks(engine, SEED, x, z, List.of());
                    int h = col.terrainColumn().height();

                    // Deep void band [-175..-65] (Extended/Olympus) or [-223..-65] (Abyss).
                    if (dx >= -16 && dx < 16 && dz >= -16 && dz < 16) {
                        for (int y = tc.deepSampleMin(); y <= -65; y++) {
                            BlockState s = col.at(y);
                            if (s.isAir() || s.is(Blocks.BEDROCK) || s.is(Blocks.WATER) || s.is(Blocks.LAVA)) {
                                continue;
                            }
                            deepRock++;
                            Ore ore = BLOCK_TO_ORE.get(s.getBlock());
                            if (ore != null) {
                                deepCounts.merge(ore, 1L, Long::sum);
                            }
                        }
                    }

                    // Abyss / Olympus Y=385..highOreMinY-1 continuity gap check.
                    if (tc.highOreMinY() > 385 && h >= tc.highOreMinY()) {
                        for (int y = 385; y < tc.highOreMinY(); y++) {
                            BlockState s = col.at(y);
                            if (s.isAir() || s.is(Blocks.WATER) || s.is(Blocks.LAVA)) {
                                continue;
                            }
                            gapRock++;
                            if (BLOCK_TO_ORE.get(s.getBlock()) == Ore.IRON) {
                                gapIron++;
                            }
                        }
                    }

                    // Near-surface check below Y=480 (no emerald below 480, no diamond within 48 blocks of surface).
                    int topCheck = Math.min(h - 1, 520);
                    int lowCheck = Math.max(tc.highOreMinY(), topCheck - 56);
                    for (int y = lowCheck; y <= topCheck; y++) {
                        BlockState s = col.at(y);
                        Ore ore = BLOCK_TO_ORE.get(s.getBlock());
                        if (ore == null) {
                            continue;
                        }
                        if (h - y < 48 && ore == Ore.DIAMOND) {
                            shallowDiamond++;
                        }
                        if (y < 480 && ore == Ore.EMERALD) {
                            sub480Emerald++;
                        }
                    }

                    // Deep alpine mountain core band (Y >= 480 and overburden >= 48 blocks).
                    int coreTop = Math.min(h - 48, 1800);
                    if (coreTop >= 480) {
                        for (int y = 480; y <= coreTop; y++) {
                            BlockState host = col.rockAt(y);
                            BlockState s = col.at(y);
                            if (s.isAir() || s.is(Blocks.WATER) || s.is(Blocks.LAVA)) {
                                continue;
                            }
                            highCoreRock++;
                            Ore ore = BLOCK_TO_ORE.get(s.getBlock());
                            if (ore != null) {
                                highCoreCounts.merge(ore, 1L, Long::sum);
                                if (host.is(Blocks.TUFF) && DEEPSLATE_ORES.contains(s.getBlock())) {
                                    alpineTuffDeepslateOres++;
                                }
                                int lz = z & 7;
                                if (ore == Ore.IRON) { sumZIron += lz; cntIron++; }
                                else if (ore == Ore.COAL) { sumZCoal += lz; cntCoal++; }
                                else if (ore == Ore.COPPER) { sumZCopper += lz; cntCopper++; }
                            }
                        }
                    }
                }
            }

            assertTrue(deepRock > 50_000, tc.name() + " deep sample too small: " + deepRock);
            assertTrue(highCoreRock > 200_000, tc.name() + " high-core sample too small: " + highCoreRock);

            // All 6 deep ores present with balanced survival density.
            long deepOres = 0;
            for (Ore ore : new Ore[]{Ore.IRON, Ore.COPPER, Ore.GOLD, Ore.REDSTONE, Ore.LAPIS, Ore.DIAMOND}) {
                long c = deepCounts.getOrDefault(ore, 0L);
                deepOres += c;
                assertTrue(c > 0, tc.name() + " missing deep ore " + ore + " in [" + tc.deepSampleMin() + "..-65]");
            }
            assertTrue((double)deepOres / deepRock < 0.02,
                tc.name() + " deep ore density flooded: " + ((double)deepOres / deepRock));
            assertTrue((double)deepCounts.get(Ore.DIAMOND) / deepRock < 0.0015,
                tc.name() + " deep diamond density flooded: " + ((double)deepCounts.get(Ore.DIAMOND) / deepRock));

            // Continuity gap Y=385..highOreMinY-1 must carry iron seamlessly.
            if (tc.highOreMinY() > 385) {
                assertTrue(gapRock > 10_000, tc.name() + " gap sample too small: " + gapRock);
                assertTrue(gapIron > 0, tc.name() + " has empty iron gap in Y=385.." + (tc.highOreMinY() - 1));
                double gapRate = (double)gapIron / gapRock;
                assertTrue(gapRate > 0.001 && gapRate < 0.02,
                    tc.name() + " Y=385.." + (tc.highOreMinY() - 1) + " iron rate out of range: " + gapRate);
            }

            // All 8 vanilla ore families represented inside tall mountain cores.
            long highOres = 0;
            for (Ore ore : Ore.values()) {
                long c = highCoreCounts.getOrDefault(ore, 0L);
                highOres += c;
                assertTrue(c > 0, tc.name() + " missing high-core ore " + ore + " (counts=" + highCoreCounts + ", rock=" + highCoreRock + ")");
            }
            assertTrue((double)highOres / highCoreRock < 0.025,
                tc.name() + " high-core ore density flooded: " + ((double)highOres / highCoreRock));
            assertTrue((double)highCoreCounts.get(Ore.DIAMOND) / highCoreRock < 0.0005,
                tc.name() + " high-core diamond flooded: " + ((double)highCoreCounts.get(Ore.DIAMOND) / highCoreRock));
            assertTrue((double)highCoreCounts.get(Ore.EMERALD) / highCoreRock < 0.0005,
                tc.name() + " high-core emerald flooded: " + ((double)highCoreCounts.get(Ore.EMERALD) / highCoreRock));

            assertEquals(0L, shallowDiamond, tc.name() + " must not place diamond within 48 blocks of surface");
            assertEquals(0L, sub480Emerald, tc.name() + " must not place emerald below Y=480");
            assertEquals(0L, alpineTuffDeepslateOres, tc.name() + " must not emit deepslate_* ores in alpine tuff >= Y=480");

            // Check no strong z-offset bias between iron, coal, and copper.
            if (cntIron > 100 && cntCoal > 100 && cntCopper > 100) {
                double mIron = sumZIron / cntIron;
                double mCoal = sumZCoal / cntCoal;
                double mCopper = sumZCopper / cntCopper;
                assertTrue(Math.abs(mIron - mCopper) < 0.85 && Math.abs(mIron - mCoal) < 0.85,
                    tc.name() + " unexpected z-offset bias: iron=" + mIron + " coal=" + mCoal + " copper=" + mCopper);
            }
        }
    }
}
