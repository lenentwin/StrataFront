package dev.stratafront.world;

import dev.stratafront.Stratafront;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.RedStoneOreBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers 32 geological strata ore variants (all 8 Overworld ores x Andesite, Diorite, Granite, Cobblestone)
 * so mountain and cave ore veins blend organically into folded geological rock layers alongside vanilla Stone/Deepslate ores.
 */
public final class StrataOreBlocks {
    public enum Host {
        ANDESITE(MapColor.STONE, 3.0f, 3.0f),
        DIORITE(MapColor.QUARTZ, 3.0f, 3.0f),
        GRANITE(MapColor.DIRT, 3.0f, 3.0f),
        COBBLESTONE(MapColor.STONE, 3.2f, 6.0f);

        private final String key = name().toLowerCase(Locale.ROOT);
        final MapColor color;
        final float destroyTime;
        final float explosionResistance;

        Host(MapColor color, float destroyTime, float explosionResistance) {
            this.color = color;
            this.destroyTime = destroyTime;
            this.explosionResistance = explosionResistance;
        }

        public String key() {
            return key;
        }
    }

    public enum Ore {
        COAL(UniformInt.of(0, 2)),
        IRON(ConstantInt.of(0)),
        COPPER(ConstantInt.of(0)),
        GOLD(ConstantInt.of(0)),
        REDSTONE(UniformInt.of(1, 5)),
        LAPIS(UniformInt.of(2, 5)),
        DIAMOND(UniformInt.of(3, 7)),
        EMERALD(UniformInt.of(3, 7));

        private final String key = name().toLowerCase(Locale.ROOT);
        final IntProvider xp;

        Ore(IntProvider xp) {
            this.xp = xp;
        }

        public String key() {
            return key;
        }
    }

    private static final List<Item> ITEMS = new ArrayList<>(32);
    private static final List<Block> ALL_BLOCKS = new ArrayList<>(32);
    private static final Map<Host, Map<Ore, Block>> TABLE = new EnumMap<>(Host.class);

    static {
        for (Host host : Host.values()) {
            Map<Ore, Block> byOre = new EnumMap<>(Ore.class);
            for (Ore ore : Ore.values()) {
                String id = host.key + "_" + ore.key + "_ore";
                Identifier name = Stratafront.id(id);
                ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, name);
                BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
                    .setId(blockKey)
                    .mapColor(host.color)
                    .requiresCorrectToolForDrops()
                    .strength(host.destroyTime, host.explosionResistance)
                    .sound(SoundType.STONE);
                Block block;
                if (ore == Ore.REDSTONE) {
                    props.randomTicks().lightLevel(state -> state.getValue(RedStoneOreBlock.LIT) ? 9 : 0);
                    block = new RedStoneOreBlock(props);
                } else {
                    block = new DropExperienceBlock(ore.xp, props);
                }
                Block registered = Registry.register(BuiltInRegistries.BLOCK, blockKey, block);
                byOre.put(ore, registered);
                ALL_BLOCKS.add(registered);

                ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, name);
                Item item = new BlockItem(registered, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix());
                ITEMS.add(Registry.register(BuiltInRegistries.ITEM, itemKey, item));
            }
            TABLE.put(host, byOre);
        }
    }

    private StrataOreBlocks() {}

    public static void initialize() {
        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
            Identifier.withDefaultNamespace("natural_blocks"))).register(output -> ITEMS.forEach(output::accept));
    }

    public static Block get(Host host, Ore ore) {
        return TABLE.get(host).get(ore);
    }

    public static List<Block> allBlocks() {
        return List.copyOf(ALL_BLOCKS);
    }

    /**
     * Legacy 2-arg overload assuming deep ({@code y = -1}); kept for test/API compatibility.
     * Production callers with altitude should use {@link #forHost(BlockState, Ore, int)}.
     */
    public static BlockState forHost(BlockState hostState, Ore ore) {
        return forHost(hostState, ore, -1);
    }

    /** Matches an ore type to its surrounding host rock, honoring altitude so alpine {@link Blocks#TUFF} at {@code y >= 0} uses stone-style ores. */
    public static BlockState forHost(BlockState hostState, Ore ore, int y) {
        if (hostState.is(Blocks.ANDESITE)) return get(Host.ANDESITE, ore).defaultBlockState();
        if (hostState.is(Blocks.DIORITE)) return get(Host.DIORITE, ore).defaultBlockState();
        if (hostState.is(Blocks.GRANITE)) return get(Host.GRANITE, ore).defaultBlockState();
        if (hostState.is(Blocks.COBBLESTONE) || hostState.is(Blocks.MOSSY_COBBLESTONE)) {
            return get(Host.COBBLESTONE, ore).defaultBlockState();
        }
        boolean deep = hostState.is(Blocks.DEEPSLATE) || hostState.is(Blocks.COBBLED_DEEPSLATE) || (hostState.is(Blocks.TUFF) && y < 0);
        return switch (ore) {
            case COAL -> (deep ? Blocks.DEEPSLATE_COAL_ORE : Blocks.COAL_ORE).defaultBlockState();
            case IRON -> (deep ? Blocks.DEEPSLATE_IRON_ORE : Blocks.IRON_ORE).defaultBlockState();
            case COPPER -> (deep ? Blocks.DEEPSLATE_COPPER_ORE : Blocks.COPPER_ORE).defaultBlockState();
            case GOLD -> (deep ? Blocks.DEEPSLATE_GOLD_ORE : Blocks.GOLD_ORE).defaultBlockState();
            case REDSTONE -> (deep ? Blocks.DEEPSLATE_REDSTONE_ORE : Blocks.REDSTONE_ORE).defaultBlockState();
            case LAPIS -> (deep ? Blocks.DEEPSLATE_LAPIS_ORE : Blocks.LAPIS_ORE).defaultBlockState();
            case DIAMOND -> (deep ? Blocks.DEEPSLATE_DIAMOND_ORE : Blocks.DIAMOND_ORE).defaultBlockState();
            case EMERALD -> (deep ? Blocks.DEEPSLATE_EMERALD_ORE : Blocks.EMERALD_ORE).defaultBlockState();
        };
    }

    /** Converts a vanilla stone/deepslate ore state to the corresponding {@link Ore}, or {@code null} if not an ore. */
    public static Ore classifyVanillaOre(BlockState state) {
        Block b = state.getBlock();
        if (b == Blocks.COAL_ORE || b == Blocks.DEEPSLATE_COAL_ORE) return Ore.COAL;
        if (b == Blocks.IRON_ORE || b == Blocks.DEEPSLATE_IRON_ORE) return Ore.IRON;
        if (b == Blocks.COPPER_ORE || b == Blocks.DEEPSLATE_COPPER_ORE) return Ore.COPPER;
        if (b == Blocks.GOLD_ORE || b == Blocks.DEEPSLATE_GOLD_ORE) return Ore.GOLD;
        if (b == Blocks.REDSTONE_ORE || b == Blocks.DEEPSLATE_REDSTONE_ORE) return Ore.REDSTONE;
        if (b == Blocks.LAPIS_ORE || b == Blocks.DEEPSLATE_LAPIS_ORE) return Ore.LAPIS;
        if (b == Blocks.DIAMOND_ORE || b == Blocks.DEEPSLATE_DIAMOND_ORE) return Ore.DIAMOND;
        if (b == Blocks.EMERALD_ORE || b == Blocks.DEEPSLATE_EMERALD_ORE) return Ore.EMERALD;
        return null;
    }

    public static BlockState matchHost(BlockState hostState, BlockState vanillaOreState) {
        return matchHost(hostState, vanillaOreState, -1);
    }

    public static BlockState matchHost(BlockState hostState, BlockState vanillaOreState, int y) {
        Ore ore = classifyVanillaOre(vanillaOreState);
        return ore == null ? vanillaOreState : forHost(hostState, ore, y);
    }

    public static Host hostOf(BlockState state) {
        if (state.is(Blocks.ANDESITE)) return Host.ANDESITE;
        if (state.is(Blocks.DIORITE)) return Host.DIORITE;
        if (state.is(Blocks.GRANITE)) return Host.GRANITE;
        if (state.is(Blocks.COBBLESTONE) || state.is(Blocks.MOSSY_COBBLESTONE)) return Host.COBBLESTONE;
        return null;
    }
}
