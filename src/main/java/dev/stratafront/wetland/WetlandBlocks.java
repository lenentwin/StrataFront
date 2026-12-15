package dev.stratafront.wetland;

import dev.stratafront.Stratafront;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.WaterlilyBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public final class WetlandBlocks {
    private static final List<Item> ITEMS = new ArrayList<>();
    public static final Block REED = register("reed", ReedBlock::new, ItemKind.REED);
    public static final Block CATTAIL = register("cattail", ReedBlock::new, ItemKind.REED);
    public static final Block PINK_LOTUS = register("pink_lotus", FloatingBlossom::new, ItemKind.FLOATING);
    public static final Block WHITE_LOTUS = register("white_lotus", FloatingBlossom::new, ItemKind.FLOATING);
    public static final Block BLOOMING_LILY_PAD = register("blooming_lily_pad", FloatingBlossom::new, ItemKind.FLOATING);

    private WetlandBlocks() {}

    public static void initialize() {
        ItemGroupEvents.modifyEntriesEvent(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
            ResourceLocation.withDefaultNamespace("natural_blocks"))).register(output -> ITEMS.forEach(output::accept));
    }

    public static boolean suitableSediment(BlockState state) {
        return ReedBlock.suitableSediment(state);
    }

    public static BlockState reedSegment(Block plant, int age, int part) {
        return ReedBlock.segment(plant, age, part);
    }

    public static BlockState reedSegment(Block plant, int age, int part, int count) {
        return ReedBlock.segment(plant, age, part, count);
    }

    public static BlockState reedSegment(Block plant, int age, int part, int count, int style) {
        return ReedBlock.segment(plant, age, part, count, style);
    }

    public static int reedStyle(int x, int z) {
        return ReedBlock.styleFor(x, z);
    }

    private enum ItemKind {
        REED,
        FLOATING
    }

    private static Block register(String id, Function<BlockBehaviour.Properties, Block> factory, ItemKind kind) {
        ResourceLocation name = Stratafront.id(id);
        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, name);
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
            .noCollission().noOcclusion().instabreak().sound(SoundType.GRASS);
        Block block = Registry.register(BuiltInRegistries.BLOCK, blockKey, factory.apply(properties));
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, name);
        Item.Properties itemProperties = new Item.Properties();
        Item item = kind == ItemKind.FLOATING
            ? new PlaceOnWaterBlockItem(block, itemProperties)
            : new ReedBlockItem(block, itemProperties);
        ITEMS.add(Registry.register(BuiltInRegistries.ITEM, itemKey, item));
        return block;
    }

    private static final class ReedBlockItem extends BlockItem {
        ReedBlockItem(Block block, Properties properties) {
            super(block, properties);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            BlockHitResult waterHit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY);
            if (waterHit.getType() == HitResult.Type.BLOCK) {
                BlockPos hitPos = waterHit.getBlockPos();
                FluidState fluid = level.getFluidState(hitPos);
                if (fluid.is(Fluids.WATER) && fluid.isSource()) {
                    BlockHitResult bedHit = new BlockHitResult(waterHit.getLocation(), Direction.UP, hitPos.below(), false);
                    InteractionResult result = super.useOn(new UseOnContext(player, hand, bedHit));
                    if (result.consumesAction()) {
                        return new InteractionResultHolder<>(result, player.getItemInHand(hand));
                    }
                }
            }
            return super.use(level, player, hand);
        }
    }

    private static final class FloatingBlossom extends WaterlilyBlock {
        FloatingBlossom(Properties properties) {
            super(properties);
        }

        @Override
        protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            if (!level.getFluidState(pos.below()).is(Fluids.WATER) || !super.canSurvive(state, level, pos)) return false;
            BlockPos bottom = pos.below();
            for (int i = 0; i < 3; i++) {
                bottom = bottom.below();
                if (!level.getFluidState(bottom).is(Fluids.WATER)) return suitableSediment(level.getBlockState(bottom));
            }
            return false;
        }
    }
}
