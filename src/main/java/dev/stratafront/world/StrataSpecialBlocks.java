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
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

public final class StrataSpecialBlocks {
    public static final Block LAYERED_TRAVERTINE;
    public static final Item LAYERED_TRAVERTINE_ITEM;
    private static boolean initialized;

    static {
        Identifier name = Stratafront.id("layered_travertine");
        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, name);
        BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
            .setId(blockKey)
            .mapColor(MapColor.SAND)
            .requiresCorrectToolForDrops()
            .strength(1.35F, 5.5F)
            .sound(SoundType.CALCITE);
        LAYERED_TRAVERTINE = Registry.register(BuiltInRegistries.BLOCK, blockKey, new Block(props));

        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, name);
        LAYERED_TRAVERTINE_ITEM = Registry.register(
            BuiltInRegistries.ITEM,
            itemKey,
            new BlockItem(LAYERED_TRAVERTINE, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix())
        );
    }

    private StrataSpecialBlocks() {
    }

    public static void initialize() {
        if (!initialized) {
            initialized = true;
            CreativeModeTabEvents.modifyOutputEvent(
                ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("natural_blocks"))
            ).register(output -> output.accept(LAYERED_TRAVERTINE_ITEM));
        }
    }

    public static BlockState travertine() {
        return LAYERED_TRAVERTINE.defaultBlockState();
    }

    public static boolean isTravertine(BlockState state) {
        return state != null && state.is(LAYERED_TRAVERTINE);
    }
}
