package dev.stratafront.world;

import dev.stratafront.Stratafront;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

public final class StrataSpecialBlocks {
    public static volatile Block LAYERED_TRAVERTINE;
    public static volatile Item LAYERED_TRAVERTINE_ITEM;
    public static volatile Block SALT_BLOCK;
    public static volatile Item SALT_BLOCK_ITEM;
    public static volatile Block SALT_CRUST;
    public static volatile Item SALT_CRUST_ITEM;
    public static volatile Block PINK_SALT_BLOCK;
    public static volatile Item PINK_SALT_BLOCK_ITEM;
    private static volatile boolean initialized;

    private static Block registerBlock(String id, MapColor color, float destroyTime, float explosionResistance, SoundType sound) {
        Identifier name = Stratafront.id(id);
        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, name);
        BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
            .setId(blockKey)
            .mapColor(color)
            .requiresCorrectToolForDrops()
            .strength(destroyTime, explosionResistance)
            .sound(sound);
        return Registry.register(BuiltInRegistries.BLOCK, blockKey, new Block(props));
    }

    private static Item registerItem(String id, Block block) {
        Identifier name = Stratafront.id(id);
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, name);
        return Registry.register(
            BuiltInRegistries.ITEM,
            itemKey,
            new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix())
        );
    }

    private StrataSpecialBlocks() {
    }

    public static synchronized void initialize() {
        if (!initialized) {
            LAYERED_TRAVERTINE = registerBlock("layered_travertine", MapColor.SAND, 1.35F, 5.5F, SoundType.CALCITE);
            LAYERED_TRAVERTINE_ITEM = registerItem("layered_travertine", LAYERED_TRAVERTINE);

            SALT_BLOCK = registerBlock("salt_block", MapColor.QUARTZ, 1.15F, 4.5F, SoundType.CALCITE);
            SALT_BLOCK_ITEM = registerItem("salt_block", SALT_BLOCK);

            SALT_CRUST = registerBlock("salt_crust", MapColor.TERRACOTTA_WHITE, 0.95F, 3.8F, SoundType.CALCITE);
            SALT_CRUST_ITEM = registerItem("salt_crust", SALT_CRUST);

            PINK_SALT_BLOCK = registerBlock("pink_salt_block", MapColor.TERRACOTTA_PINK, 1.2F, 4.8F, SoundType.CALCITE);
            PINK_SALT_BLOCK_ITEM = registerItem("pink_salt_block", PINK_SALT_BLOCK);

            initialized = true;
            CreativeModeTabEvents.modifyOutputEvent(
                ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("natural_blocks"))
            ).register(output -> {
                output.accept(LAYERED_TRAVERTINE_ITEM);
                output.accept(SALT_BLOCK_ITEM);
                output.accept(SALT_CRUST_ITEM);
                output.accept(PINK_SALT_BLOCK_ITEM);
            });
        }
    }

    public static BlockState travertine() {
        Block b = LAYERED_TRAVERTINE;
        return b != null ? b.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
    }

    public static boolean isTravertine(BlockState state) {
        Block b = LAYERED_TRAVERTINE;
        return state != null && b != null && state.is(b);
    }

    public static BlockState saltBlock() {
        Block b = SALT_BLOCK;
        return b != null ? b.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
    }

    public static boolean isSaltBlock(BlockState state) {
        Block b = SALT_BLOCK;
        return state != null && b != null && state.is(b);
    }

    public static BlockState saltCrust() {
        Block b = SALT_CRUST;
        return b != null ? b.defaultBlockState() : Blocks.SMOOTH_SANDSTONE.defaultBlockState();
    }

    public static boolean isSaltCrust(BlockState state) {
        Block b = SALT_CRUST;
        return state != null && b != null && state.is(b);
    }

    public static BlockState pinkSaltBlock() {
        Block b = PINK_SALT_BLOCK;
        return b != null ? b.defaultBlockState() : ((Block) Blocks.DYED_TERRACOTTA.pink()).defaultBlockState();
    }

    public static boolean isPinkSaltBlock(BlockState state) {
        Block b = PINK_SALT_BLOCK;
        return state != null && b != null && state.is(b);
    }

    public static boolean isSalt(BlockState state) {
        if (state == null) {
            return false;
        }
        return (SALT_BLOCK != null && state.is(SALT_BLOCK))
            || (SALT_CRUST != null && state.is(SALT_CRUST))
            || (PINK_SALT_BLOCK != null && state.is(PINK_SALT_BLOCK));
    }
}
