package dev.stratafront.trees;

import dev.stratafront.Stratafront;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import static dev.stratafront.trees.TreeShapes.Wood.*;

public final class WoodParts {
    private static final List<Item> ITEMS = new ArrayList<>();
    private static final BlockState[][][] PARTS = new BlockState[TreeShapes.Wood.values().length][][];
    private static final BlockState[][] BARK = new BlockState[TreeShapes.Wood.values().length][3];
    private static final Block[] VERTICAL_SLABS = new Block[TreeShapes.Wood.values().length];
    private static final Direction[] CLOCKWISE = { Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST };

    static {
        register(OAK, "oak", Blocks.STRIPPED_OAK_LOG, Blocks.OAK_WOOD, Blocks.OAK_SLAB, Blocks.OAK_STAIRS);
        register(BIRCH, "birch", Blocks.STRIPPED_BIRCH_LOG, Blocks.BIRCH_WOOD, Blocks.BIRCH_SLAB, Blocks.BIRCH_STAIRS);
        register(SPRUCE, "spruce", Blocks.STRIPPED_SPRUCE_LOG, Blocks.SPRUCE_WOOD, Blocks.SPRUCE_SLAB, Blocks.SPRUCE_STAIRS);
        register(JUNGLE, "jungle", Blocks.STRIPPED_JUNGLE_LOG, Blocks.JUNGLE_WOOD, Blocks.JUNGLE_SLAB, Blocks.JUNGLE_STAIRS);
        register(ACACIA, "acacia", Blocks.STRIPPED_ACACIA_LOG, Blocks.ACACIA_WOOD, Blocks.ACACIA_SLAB, Blocks.ACACIA_STAIRS);
        register(DARK_OAK, "dark_oak", Blocks.STRIPPED_DARK_OAK_LOG, Blocks.DARK_OAK_WOOD, Blocks.DARK_OAK_SLAB, Blocks.DARK_OAK_STAIRS);
        register(MANGROVE, "mangrove", Blocks.STRIPPED_MANGROVE_LOG, Blocks.MANGROVE_WOOD, Blocks.MANGROVE_SLAB, Blocks.MANGROVE_STAIRS);
        register(CHERRY, "cherry", Blocks.STRIPPED_CHERRY_LOG, Blocks.CHERRY_WOOD, Blocks.CHERRY_SLAB, Blocks.CHERRY_STAIRS);
        register(PALE_OAK, "pale_oak", Blocks.STRIPPED_PALE_OAK_LOG, Blocks.PALE_OAK_WOOD, Blocks.PALE_OAK_SLAB, Blocks.PALE_OAK_STAIRS);
        register(POPLAR, "poplar", Blocks.STRIPPED_POPLAR_LOG, Blocks.POPLAR_WOOD, Blocks.POPLAR_SLAB, Blocks.POPLAR_STAIRS);
        alias(AZALEA, OAK);
        alias(ALDER, DARK_OAK);
        alias(LARCH, SPRUCE);
    }

    private static void alias(TreeShapes.Wood target, TreeShapes.Wood source) {
        PARTS[target.ordinal()] = PARTS[source.ordinal()];
        BARK[target.ordinal()] = BARK[source.ordinal()];
        VERTICAL_SLABS[target.ordinal()] = VERTICAL_SLABS[source.ordinal()];
        SizedWoodParts.alias(target, source);
    }

    private WoodParts() { }

    public static void initialize() {
        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
            Identifier.withDefaultNamespace("building_blocks"))).register(output -> ITEMS.forEach(output::accept));
        SizedWoodParts.initialize();
    }

    static BlockState state(TreeShapes.Wood wood, int rotation, TreeShapes.Part part) {
        return PARTS[wood.ordinal()][rotation][part.ordinal()];
    }

    static BlockState bark(TreeShapes.Wood wood, Direction.Axis axis) {
        return BARK[wood.ordinal()][axis.ordinal()];
    }

    static BlockState verticalSlab(TreeShapes.Wood wood, Direction wallSide) {
        return VERTICAL_SLABS[wood.ordinal()].defaultBlockState().setValue(VerticalBarkSlab.FACING, wallSide);
    }

    private static void register(TreeShapes.Wood wood, String name, Block log, Block bark, Block vanillaSlab, Block vanillaStairs) {
        BlockState[][] smooth = registerParts("smooth_" + name, log, vanillaSlab, vanillaStairs);
        BlockState[][] covered = registerParts("bark_" + name, bark, vanillaSlab, vanillaStairs);
        ResourceKey<Block> verticalKey = ResourceKey.create(Registries.BLOCK, Stratafront.id("bark_" + name + "_vertical_slab"));
        VERTICAL_SLABS[wood.ordinal()] = register(verticalKey, new VerticalBarkSlab(
            BlockBehaviour.Properties.ofFullCopy(vanillaSlab).setId(verticalKey)));
        PARTS[wood.ordinal()] = covered;
        SizedWoodParts.registerSpecies(wood, name, log, bark, vanillaSlab, vanillaStairs, smooth[0], covered[0]);
        for (Direction.Axis axis : Direction.Axis.values()) {
            BARK[wood.ordinal()][axis.ordinal()] = bark.defaultBlockState().setValue(BlockStateProperties.AXIS, axis);
        }
    }

    private static BlockState[][] registerParts(String name, Block full, Block vanillaSlab, Block vanillaStairs) {
        ResourceKey<Block> slabKey = ResourceKey.create(Registries.BLOCK, Stratafront.id(name + "_slab"));
        ResourceKey<Block> stairsKey = ResourceKey.create(Registries.BLOCK, Stratafront.id(name + "_stairs"));
        Block slab = register(slabKey, new SlabBlock(BlockBehaviour.Properties.ofFullCopy(vanillaSlab).setId(slabKey)));
        Block stairs = register(stairsKey, new StairBlock(full.defaultBlockState(),
            BlockBehaviour.Properties.ofFullCopy(vanillaStairs).setId(stairsKey)));
        TreeShapes.Part[] parts = TreeShapes.Part.values();
        BlockState[][] states = new BlockState[4][parts.length];
        for (int rotation = 0; rotation < states.length; rotation++) {
            for (TreeShapes.Part part : parts) {
                if (part == TreeShapes.Part.FULL) continue;
                BlockState state = part.facing == null
                    ? slab.defaultBlockState().setValue(SlabBlock.TYPE, part.upper ? SlabType.TOP : SlabType.BOTTOM)
                    : stairs.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                        CLOCKWISE[(part.facing.ordinal() + rotation) & 3])
                        .setValue(BlockStateProperties.HALF, part.upper ? Half.TOP : Half.BOTTOM);
                states[rotation][part.ordinal()] = state;
            }
        }
        return states;
    }

    static Block register(ResourceKey<Block> key, Block block, List<Item> items) {
        Registry.register(BuiltInRegistries.BLOCK, key, block);
        try {
            FlammableBlockRegistry.getDefaultInstance().add(block, 5, 20);
        } catch (RuntimeException e) {
            if (e.getMessage() == null || !e.getMessage().contains("Not a hookable fire block")) {
                throw e;
            }
        }
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, key.identifier());
        Item.Properties properties = new Item.Properties().setId(itemKey).useBlockDescriptionPrefix();
        items.add(Registry.register(BuiltInRegistries.ITEM, itemKey, new BlockItem(block, properties)));
        return block;
    }

    private static Block register(ResourceKey<Block> key, Block block) {
        return register(key, block, ITEMS);
    }
}
