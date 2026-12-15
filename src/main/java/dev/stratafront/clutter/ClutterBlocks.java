package dev.stratafront.clutter;

import dev.stratafront.Stratafront;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers all ambient 3D ground clutter blocks and items (pebbles 1-8, twigs, pinecones, seashells 1-4).
 */
public final class ClutterBlocks {
    private static final List<Item> ITEMS = new ArrayList<>();

    public static final GroundClutterBlock STONE_PEBBLES = register(
        "stone_pebbles", GroundClutterBlock.Pebbles::new, SoundType.STONE, MapColor.STONE);
    public static final GroundClutterBlock RIVER_PEBBLES = register(
        "river_pebbles", GroundClutterBlock.Pebbles::new, SoundType.GRAVEL, MapColor.STONE);
    public static final GroundClutterBlock MOSSY_PEBBLES = register(
        "mossy_pebbles", GroundClutterBlock.Pebbles::new, SoundType.STONE, MapColor.PLANT);
    public static final GroundClutterBlock DEEPSLATE_PEBBLES = register(
        "deepslate_pebbles", GroundClutterBlock.Pebbles::new, SoundType.DEEPSLATE, MapColor.DEEPSLATE);
    public static final GroundClutterBlock SANDSTONE_PEBBLES = register(
        "sandstone_pebbles", GroundClutterBlock.Pebbles::new, SoundType.STONE, MapColor.SAND);

    public static final GroundClutterBlock FALLEN_TWIGS = register(
        "fallen_twigs", GroundClutterBlock.Scatter4::new, SoundType.WOOD, MapColor.WOOD);
    public static final GroundClutterBlock PINECONES = register(
        "pinecones", GroundClutterBlock.Scatter4::new, SoundType.WOOD, MapColor.PODZOL);
    public static final GroundClutterBlock SEASHELLS = register(
        "seashells", GroundClutterBlock.Scatter4::new, SoundType.CALCITE, MapColor.QUARTZ);

    // 0.11.0 3D living-world additions (combo 3D mushroom clusters, starfish, coral rubble, driftwood roots, wild berries)
    public static final GroundClutterBlock RED_MUSHROOM_CLUSTER = register(
        "red_mushroom_cluster", GroundClutterBlock.Scatter4::new, SoundType.FUNGUS, MapColor.COLOR_RED);
    public static final GroundClutterBlock BROWN_MUSHROOM_CLUSTER = register(
        "brown_mushroom_cluster", GroundClutterBlock.Scatter4::new, SoundType.FUNGUS, MapColor.COLOR_BROWN);
    public static final GroundClutterBlock STARFISH = register(
        "starfish", GroundClutterBlock.Scatter4::new, SoundType.CORAL_BLOCK, MapColor.COLOR_ORANGE);
    public static final GroundClutterBlock CORAL_RUBBLE = register(
        "coral_rubble", GroundClutterBlock.Scatter4::new, SoundType.CORAL_BLOCK, MapColor.COLOR_PINK);
    public static final GroundClutterBlock DRIFTWOOD_ROOTS = register(
        "driftwood_roots", GroundClutterBlock.Scatter4::new, SoundType.WOOD, MapColor.SAND);
    public static final GroundClutterBlock WILD_BERRY_CLUMP = register(
        "wild_berry_clump", GroundClutterBlock.Scatter4::new, SoundType.SWEET_BERRY_BUSH, MapColor.PLANT);
    public static final SandDriftBlock SAND_DRIFT = registerSandDrift("sand_drift");

    private ClutterBlocks() {}

    private static SandDriftBlock registerSandDrift(String id) {
        ResourceLocation name = Stratafront.id(id);
        ResourceKey<net.minecraft.world.level.block.Block> blockKey = ResourceKey.create(Registries.BLOCK, name);
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
            .setId(blockKey)
            .mapColor(MapColor.SAND)
            .strength(0.25f)
            .noOcclusion()
            .replaceable()
            .sound(SoundType.SAND);
        SandDriftBlock block = Registry.register(BuiltInRegistries.BLOCK, blockKey, new SandDriftBlock(properties));
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, name);
        Item.Properties itemProperties = new Item.Properties().setId(itemKey).useBlockDescriptionPrefix();
        ITEMS.add(Registry.register(BuiltInRegistries.ITEM, itemKey, new BlockItem(block, itemProperties)));
        return block;
    }

    public static void initialize() {
        ItemGroupEvents.modifyEntriesEvent(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
            ResourceLocation.withDefaultNamespace("natural_blocks"))).register(output -> ITEMS.forEach(output::accept));
    }

    public static List<GroundClutterBlock> allBlocks() {
        return List.of(
            STONE_PEBBLES, RIVER_PEBBLES, MOSSY_PEBBLES, DEEPSLATE_PEBBLES, SANDSTONE_PEBBLES,
            FALLEN_TWIGS, PINECONES, SEASHELLS,
            RED_MUSHROOM_CLUSTER, BROWN_MUSHROOM_CLUSTER, STARFISH, CORAL_RUBBLE, DRIFTWOOD_ROOTS, WILD_BERRY_CLUMP
        );
    }

    private static <T extends GroundClutterBlock> T register(String id,
                                                             Function<BlockBehaviour.Properties, T> factory,
                                                             SoundType sound,
                                                             MapColor color) {
        ResourceLocation name = Stratafront.id(id);
        ResourceKey<net.minecraft.world.level.block.Block> blockKey = ResourceKey.create(Registries.BLOCK, name);
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
            .setId(blockKey)
            .mapColor(color)
            .noCollission()
            .noOcclusion()
            .instabreak()
            .replaceable()
            .sound(sound);
        T block = Registry.register(BuiltInRegistries.BLOCK, blockKey, factory.apply(properties));
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, name);
        Item.Properties itemProperties = new Item.Properties().setId(itemKey).useBlockDescriptionPrefix();
        ITEMS.add(Registry.register(BuiltInRegistries.ITEM, itemKey, new BlockItem(block, itemProperties)));
        return block;
    }
}
