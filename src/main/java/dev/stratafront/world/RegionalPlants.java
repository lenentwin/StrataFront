package dev.stratafront.world;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainSettings;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Locale;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTabOutput;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents.ModifyOutput;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.StateDefinition.Builder;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class RegionalPlants {
    private static final EnumMap<RegionalPlants.Kind, Block> BLOCKS = new EnumMap<>(RegionalPlants.Kind.class);
    private static final EnumMap<RegionalPlants.Kind, Item> ITEMS = new EnumMap<>(RegionalPlants.Kind.class);

    private RegionalPlants() {
    }

    public static void initialize() {
        for (RegionalPlants.Kind kind : RegionalPlants.Kind.values()) {
            Identifier id = Stratafront.id(kind.path());
            ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id);
            Properties props = Properties.of()
                .setId(key)
                .mapColor(MapColor.PLANT)
                .replaceable()
                .noCollision()
                .noOcclusion()
                .instabreak()
                .pushReaction(PushReaction.POPPED)
                .sound(kind.marine ? SoundType.WET_GRASS : SoundType.GRASS);
            Block plant = kind.marine ? new RegionalPlants.Aquatic(props, kind) : new RegionalPlants.Rooted(props, kind);
            BLOCKS.put(kind, (Block)Registry.register(BuiltInRegistries.BLOCK, key, plant));
            ResourceKey<Item> item = ResourceKey.create(Registries.ITEM, id);
            net.minecraft.world.item.Item.Properties itemProps = new net.minecraft.world.item.Item.Properties().setId(item).useBlockDescriptionPrefix();
            ITEMS.put(kind, (Item)Registry.register(BuiltInRegistries.ITEM, item, new BlockItem(plant, itemProps)));
        }

        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("natural_blocks")))
            .register(output -> ITEMS.values().forEach(output::accept));
    }

    public static BlockState state(RegionalPlants.Kind kind) {
        Block block = BLOCKS.get(kind);
        if (block == null) {
            throw new IllegalStateException("Plant requested before registration: " + kind.path());
        } else {
            return block.defaultBlockState();
        }
    }

    public static boolean isRegionalTerrestrial(BlockState state) {
        return state != null && state.getBlock() instanceof RegionalPlants.Rooted r && !r.kind.marine;
    }

    public static boolean substrate(RegionalPlants.Kind kind, BlockState s) {
        if (kind.marine) {
            return !s.isAir() && s.getFluidState().isEmpty() && !s.is(Blocks.MAGMA_BLOCK) && !s.is(Blocks.ICE) && !s.is(Blocks.FROSTED_ICE);
        }

        boolean soil = s.is(Blocks.GRASS_BLOCK)
            || s.is(Blocks.DIRT)
            || s.is(Blocks.COARSE_DIRT)
            || s.is(Blocks.PODZOL)
            || s.is(Blocks.ROOTED_DIRT)
            || s.is(Blocks.MOSS_BLOCK)
            || s.is(Blocks.PALE_MOSS_BLOCK);
        if (!soil) {
            try {
                soil = s.is(BlockTags.DIRT);
            } catch (IllegalStateException ignored) {
                // Headless / pre-tag-binding SGVK or JUnit context
            }
        }

        return switch (kind) {
            case THORN_SCRUB -> soil
                || rock(s)
                || s.is(Blocks.SAND)
                || s.is(Blocks.RED_SAND)
                || s.is(Blocks.SANDSTONE)
                || s.is(Blocks.RED_SANDSTONE)
                || s.is(Blocks.TERRACOTTA);
            case FEATHER_GRASS -> soil || s.is(Blocks.SAND) || s.is(Blocks.RED_SAND);
            case WORMWOOD -> soil || rock(s) || s.is(Blocks.SAND) || s.is(Blocks.RED_SAND) || StrataSpecialBlocks.isSaltCrust(s);
            default -> soil;
            case SEDGE -> soil || s.is(Blocks.CLAY) || s.is(Blocks.PACKED_MUD) || s.is(Blocks.SAND) || s.is(Blocks.GRAVEL);
            case JUNIPER, TUNDRA_SHRUB, ALPINE_TUFT -> soil || rock(s) || s.is(Blocks.SNOW_BLOCK);
            case STONE_LICHEN -> rock(s);
        };
    }

    static boolean rock(BlockState s) {
        return s.is(Blocks.GRAVEL)
            || s.is(Blocks.STONE)
            || s.is(Blocks.ANDESITE)
            || s.is(Blocks.DIORITE)
            || s.is(Blocks.GRANITE)
            || s.is(Blocks.CALCITE)
            || s.is(Blocks.TUFF)
            || s.is(Blocks.BASALT)
            || s.is(Blocks.SMOOTH_BASALT)
            || s.is(Blocks.COBBLESTONE)
            || s.is(Blocks.MOSSY_COBBLESTONE)
            || s.is(Blocks.DEEPSLATE);
    }

    public static void validateNewChunk(ServerLevel level, LevelChunk chunk) {
        if (level.getChunkSource().getGenerator() instanceof StrataGenerator generator) {
            TerrainSettings cfg = generator.settings();
            boolean land = cfg.regionalIdentityEnabled() || cfg.riverReworkEnabled();
            boolean marine = cfg.oceanReworkEnabled();
            if (land || marine) {
                LevelChunkSection[] sections = chunk.getSections();
                int ox = chunk.getPos().getMinBlockX();
                int oz = chunk.getPos().getMinBlockZ();
                Predicate<BlockState> sectionFilter = (land && marine)
                    ? RegionalPlants::checkable
                    : (marine ? RegionalPlants::isMarineCheckable : RegionalPlants::isLandCheckable);
                MutableBlockPos pos = null;

                for (int i = 0; i < sections.length; i++) {
                    LevelChunkSection section = sections[i];
                    if (section != null && !section.hasOnlyAir() && section.maybeHas(sectionFilter)) {
                        int oy = chunk.getMinY() + i * 16;
                        if (pos == null) {
                            pos = new MutableBlockPos();
                        }

                        for (int y = 0; y < 16; y++) {
                            int wy = oy + y;
                            for (int z = 0; z < 16; z++) {
                                int wz = oz + z;
                                for (int x = 0; x < 16; x++) {
                                    BlockState state = section.getBlockState(x, y, z);
                                    if (sectionFilter.test(state)) {
                                        int wx = ox + x;
                                        if (state.getBlock() instanceof RegionalPlants.Rooted plant) {
                                            if ((plant.kind.marine ? !marine : !land)
                                                || plant.supported(state, chunk, pos.set(wx, wy - 1, wz))) {
                                                continue;
                                            }
                                        } else if (state.is(Blocks.SEAGRASS)) {
                                            if (!marine) {
                                                continue;
                                            }
                                            pos.set(wx, wy - 1, wz);
                                            if (seagrassSupported(state, chunk.getBlockState(pos), chunk, pos)) {
                                                continue;
                                            }
                                        } else {
                                            boolean tallSeagrass = state.is(Blocks.TALL_SEAGRASS);
                                            if (tallSeagrass ? !marine : !land) {
                                                continue;
                                            }

                                            boolean lower = state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER;
                                            BlockState mate = chunk.getBlockState(pos.set(wx, lower ? wy + 1 : wy - 1, wz));
                                            if (paired(state, mate)) {
                                                pos.set(wx, lower ? wy - 1 : wy - 2, wz);
                                                BlockState baseGround = chunk.getBlockState(pos);
                                                boolean supported = tallSeagrass
                                                    ? seagrassSupported(state, baseGround, chunk, pos)
                                                    : (baseGround.is(BlockTags.DIRT) || baseGround.is(Blocks.GRASS_BLOCK) || baseGround.is(Blocks.MOSS_BLOCK) || baseGround.is(Blocks.PALE_MOSS_BLOCK));
                                                if (supported) {
                                                    continue;
                                                }
                                            }
                                        }

                                        chunk.setBlockState(pos.set(wx, wy, wz), state.getFluidState().createLegacyBlock(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean seagrassSupported(BlockState state, BlockState baseGround, LevelChunk chunk, BlockPos basePos) {
        return state.getFluidState().is(Fluids.WATER)
            && !baseGround.isAir()
            && baseGround.getFluidState().isEmpty()
            && !baseGround.is(Blocks.MAGMA_BLOCK)
            && !baseGround.is(Blocks.BUBBLE_COLUMN)
            && !baseGround.is(BlockTags.CANNOT_SUPPORT_SEAGRASS)
            && baseGround.isFaceSturdy(chunk, basePos, Direction.UP);
    }

    private static boolean isMarineCheckable(BlockState state) {
        return (state.getBlock() instanceof RegionalPlants.Rooted r && r.kind.marine)
            || state.is(Blocks.SEAGRASS)
            || state.is(Blocks.TALL_SEAGRASS);
    }

    private static boolean isLandCheckable(BlockState state) {
        return (state.getBlock() instanceof RegionalPlants.Rooted r && !r.kind.marine)
            || state.is(Blocks.TALL_GRASS)
            || state.is(Blocks.LARGE_FERN);
    }

    private static boolean checkable(BlockState state) {
        return state.getBlock() instanceof RegionalPlants.Rooted
            || state.is(Blocks.TALL_GRASS)
            || state.is(Blocks.LARGE_FERN)
            || state.is(Blocks.SEAGRASS)
            || state.is(Blocks.TALL_SEAGRASS);
    }

    static boolean paired(BlockState plant, BlockState mate) {
        return plant.is(mate.getBlock()) && plant.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) != mate.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF);
    }

    private static final class Aquatic extends RegionalPlants.Rooted implements SimpleWaterloggedBlock {
        Aquatic(Properties properties, RegionalPlants.Kind kind) {
            super(properties, kind);
            this.registerDefaultState((BlockState)this.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
        }

        protected void createBlockStateDefinition(Builder<Block, BlockState> builder) {
            builder.add(new Property[]{BlockStateProperties.WATERLOGGED});
        }

        public ItemStack pickupBlock(LivingEntity who, LevelAccessor level, BlockPos pos, BlockState state) {
            return state.getValue(BlockStateProperties.WATERLOGGED)
                    && level.getBlockState(pos) == state
                    && level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
                ? new ItemStack(Items.WATER_BUCKET)
                : ItemStack.EMPTY;
        }

        protected FluidState getFluidState(BlockState state) {
            return state.getValue(BlockStateProperties.WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
        }
    }

    public enum Kind {
        FEATHER_GRASS(15),
        THORN_SCRUB(12),
        HEATHER(10),
        SEDGE(13),
        WORMWOOD(10),
        JUNIPER(13),
        TUNDRA_SHRUB(8),
        ALPINE_TUFT(6),
        STONE_LICHEN(1),
        WOODLAND_SHOOTS(10),
        SEAWEED_TUFT(8, true),
        BRANCHED_SEAWEED(13, true),
        DECORATIVE_SPONGE(7, true),
        DECORATIVE_ANEMONE(7, true),
        ALGAL_FILM(1, true);

        public final boolean marine;
        public final int height;
        private final String path;

        Kind(int height) {
            this(height, false);
        }

        Kind(int height, boolean marine) {
            this.marine = marine;
            this.height = height;
            this.path = this.name().toLowerCase(Locale.ROOT);
        }

        public String path() {
            return this.path;
        }
    }

    private static class Rooted extends Block {
        final RegionalPlants.Kind kind;
        private final VoxelShape outline;

        Rooted(Properties properties, RegionalPlants.Kind kind) {
            super(properties);
            this.kind = kind;
            double margin = kind.height == 1 ? 1.0 : 2.0;
            this.outline = Block.box(margin, 0.0, margin, 16.0 - margin, kind.height, 16.0 - margin);
        }

        public BlockState getStateForPlacement(BlockPlaceContext context) {
            FluidState fluid = context.getLevel().getFluidState(context.getClickedPos());
            return (this.kind.marine ? fluid.is(Fluids.WATER) && fluid.isSource() : fluid.isEmpty()) ? this.defaultBlockState() : null;
        }

        protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            return this.supported(state, level, pos.below());
        }

        boolean supported(BlockState state, BlockGetter level, BlockPos below) {
            BlockState ground = level.getBlockState(below);
            return (!this.kind.marine || (Boolean)state.getValue(BlockStateProperties.WATERLOGGED))
                && RegionalPlants.substrate(this.kind, ground)
                && ground.isFaceSturdy(level, below, Direction.UP, SupportType.CENTER);
        }

        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
            return this.outline;
        }

        protected BlockState updateShape(
            BlockState state,
            LevelReader level,
            ScheduledTickAccess ticks,
            BlockPos pos,
            Direction dir,
            BlockPos neighbor,
            BlockState neighborState,
            RandomSource random
        ) {
            boolean wet = this.kind.marine && (Boolean)state.getValue(BlockStateProperties.WATERLOGGED);
            if (wet) {
                ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
            }

            return (dir == Direction.DOWN || this.kind.marine && !wet) && !this.canSurvive(state, level, pos)
                ? (wet ? Blocks.WATER : Blocks.AIR).defaultBlockState()
                : super.updateShape(state, level, ticks, pos, dir, neighbor, neighborState, random);
        }
    }
}
