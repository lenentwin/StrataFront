package dev.stratafront.trees;

import dev.stratafront.world.StrataGenerator;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecorator;

public final class GrownTrees {
    private static final int PLACEMENT_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Map<TreeGrower, TreeShapes.Wood> WOODS = Map.ofEntries(
        Map.entry(TreeGrower.OAK, TreeShapes.Wood.OAK), Map.entry(TreeGrower.BIRCH, TreeShapes.Wood.BIRCH),
        Map.entry(TreeGrower.SPRUCE, TreeShapes.Wood.SPRUCE), Map.entry(TreeGrower.JUNGLE, TreeShapes.Wood.JUNGLE),
        Map.entry(TreeGrower.ACACIA, TreeShapes.Wood.ACACIA), Map.entry(TreeGrower.DARK_OAK, TreeShapes.Wood.DARK_OAK),
        Map.entry(TreeGrower.MANGROVE, TreeShapes.Wood.MANGROVE), Map.entry(TreeGrower.CHERRY, TreeShapes.Wood.CHERRY),
        Map.entry(TreeGrower.PALE_OAK, TreeShapes.Wood.PALE_OAK), Map.entry(TreeGrower.POPLAR, TreeShapes.Wood.POPLAR),
        Map.entry(TreeGrower.AZALEA, TreeShapes.Wood.AZALEA));

    private record Placement(BlockPos position, BlockState before, BlockState after, TreeShapes.Material material) { }

    private GrownTrees() { }

    public static Boolean place(TreeGrower grower, boolean mega, Feature vanillaFeature, ServerLevel level,
                                ChunkGenerator generator, RandomSource random, BlockPos origin) {
        TreeShapes.Wood wood = WOODS.get(grower);
        if (wood == null || !(generator instanceof StrataGenerator strata)) {
            return null;
        }
        boolean v4 = strata.settings().isV4OrLater();
        String biome = level.getBiome(origin).unwrapKey().map(key -> key.identifier().getPath()).orElse("forest");
        TreeShapes.Site site = ForestDecorator.site(biome);
        int variant = random.nextInt(TreeShapes.VARIANTS);
        int rotation = random.nextInt(4);
        int foliage = foliage(wood, vanillaFeature, level, origin, random);
        long floweringSeed = wood == TreeShapes.Wood.AZALEA ? random.nextLong() : 0;
        TreeShapes.Size[] sizes = TreeShapes.Size.values();
        int preferred = mega ? sizes.length - 1 : Math.min(sizes.length - 1, (random.nextInt(5) + random.nextInt(5) + 1) / 2);
        for (int size = preferred; size >= 0; size--) {
            boolean sil = v4 && !mega && TreeShapes.supportsSilhouette(wood, site, sizes[size]);
            var shape = TreeShapes.create(wood, site, sizes[size], biome.hashCode(), variant, mega, sil, v4);
            List<Placement> placed = prepare(level, origin, wood, shape, rotation, foliage, floweringSeed, mega);
            if (placed == null) {
                continue;
            }
            if (!apply(level, placed)) {
                return false;
            }
            if (wood == TreeShapes.Wood.AZALEA) {
                BlockPos below = origin.below();
                BlockState soil = level.getBlockState(below);
                if (soil.is(BlockTags.DIRT) || soil.is(Blocks.MOSS_BLOCK) || soil.is(Blocks.CLAY)) {
                    level.setBlock(below, Blocks.ROOTED_DIRT.defaultBlockState(), PLACEMENT_FLAGS);
                }
            }
            if (vanillaFeature instanceof TreeFeature tree) {
                decorate(level, origin, tree.decorators(), random, placed);
            }
            return true;
        }
        return false;
    }

    /**
     * Replaces vanilla worldgen/structure TreeFeature placements (such as village oak/spruce/pine/acacia trees
     * and abandoned camp trees) inside StrataFront worlds with custom procedural StrataFront trees.
     * Returns null when the wood species is unrecognized so non-vanilla/modded trees fall through untouched.
     */
    public static Boolean placeWorldGen(TreeFeature feature, WorldGenLevel level, ChunkGenerator generator,
                                        RandomSource random, BlockPos origin) {
        if (!(generator instanceof StrataGenerator strata)) return null;
        boolean v4 = strata.settings().isV4OrLater();
        if (level.isOutsideBuildHeight(origin.getY()) || !level.ensureCanWrite(origin)) return false;

        BlockState below = level.getBlockState(origin.below());
        if (!below.is(BlockTags.DIRT) && !below.is(Blocks.FARMLAND) && !below.is(Blocks.MOSS_BLOCK) && !below.is(Blocks.MUD)) {
            return false;
        }

        BlockState trunkState = feature.trunkProvider().value().getState(level, random, origin);
        BlockState foliageState = feature.foliageProvider().value().getState(level, random, origin);
        TreeShapes.Wood wood = detectWood(trunkState, foliageState);
        if (wood == null) return null;

        String biome = level.getBiome(origin).unwrapKey().map(key -> key.identifier().getPath()).orElse("plains");
        TreeShapes.Site site = ForestDecorator.site(biome);
        int variant = random.nextInt(TreeShapes.VARIANTS);
        int rotation = random.nextInt(4);
        int foliage = foliage(wood, feature, level, origin, random);
        long floweringSeed = wood == TreeShapes.Wood.AZALEA ? random.nextLong() : 0L;

        // Compact-to-medium sizes look natural in villages & camps without clipping nearby roofs.
        TreeShapes.Size[] candidates = random.nextInt(3) == 0
            ? new TreeShapes.Size[]{ TreeShapes.Size.MEDIUM_SMALL, TreeShapes.Size.SMALL }
            : new TreeShapes.Size[]{ TreeShapes.Size.SMALL, TreeShapes.Size.MEDIUM_SMALL };

        for (TreeShapes.Size size : candidates) {
            TreeShapes.Voxel[] shape = TreeShapes.create(wood, site, size, biome.hashCode(), variant, false, false, v4);
            List<Placement> placed = prepareWorldGen(level, origin, wood, shape, rotation, foliage, floweringSeed);
            if (placed == null || placed.isEmpty()) continue;

            for (Placement block : placed) {
                if (block.before() != block.after()) {
                    level.setBlock(block.position(), block.after(), PLACEMENT_FLAGS);
                }
            }
            if (wood == TreeShapes.Wood.AZALEA && level.ensureCanWrite(origin.below())) {
                BlockState soil = level.getBlockState(origin.below());
                if (soil.is(BlockTags.DIRT) || soil.is(Blocks.MOSS_BLOCK) || soil.is(Blocks.CLAY)) {
                    level.setBlock(origin.below(), Blocks.ROOTED_DIRT.defaultBlockState(), PLACEMENT_FLAGS);
                }
            }
            decorateWorldGen(level, feature.decorators(), random, placed);
            return true;
        }
        return false;
    }

    private static TreeShapes.Wood detectWood(BlockState trunk, BlockState foliage) {
        if (foliage.is(Blocks.AZALEA_LEAVES) || foliage.is(Blocks.FLOWERING_AZALEA_LEAVES)) return TreeShapes.Wood.AZALEA;
        if (foliage.is(Blocks.ORANGE_POPLAR_LEAVES) || foliage.is(Blocks.RED_POPLAR_LEAVES)
            || foliage.is(Blocks.YELLOW_POPLAR_LEAVES) || trunk.is(Blocks.POPLAR_LOG)) return TreeShapes.Wood.POPLAR;
        if (trunk.is(Blocks.OAK_LOG) || foliage.is(Blocks.OAK_LEAVES)) return TreeShapes.Wood.OAK;
        if (trunk.is(Blocks.BIRCH_LOG) || foliage.is(Blocks.BIRCH_LEAVES)) return TreeShapes.Wood.BIRCH;
        if (trunk.is(Blocks.SPRUCE_LOG) || foliage.is(Blocks.SPRUCE_LEAVES)) return TreeShapes.Wood.SPRUCE;
        if (trunk.is(Blocks.ACACIA_LOG) || foliage.is(Blocks.ACACIA_LEAVES)) return TreeShapes.Wood.ACACIA;
        if (trunk.is(Blocks.DARK_OAK_LOG) || foliage.is(Blocks.DARK_OAK_LEAVES)) return TreeShapes.Wood.DARK_OAK;
        if (trunk.is(Blocks.JUNGLE_LOG) || foliage.is(Blocks.JUNGLE_LEAVES)) return TreeShapes.Wood.JUNGLE;
        if (trunk.is(Blocks.CHERRY_LOG) || foliage.is(Blocks.CHERRY_LEAVES)) return TreeShapes.Wood.CHERRY;
        if (trunk.is(Blocks.MANGROVE_LOG) || foliage.is(Blocks.MANGROVE_LEAVES)) return TreeShapes.Wood.MANGROVE;
        if (trunk.is(Blocks.PALE_OAK_LOG) || foliage.is(Blocks.PALE_OAK_LEAVES)) return TreeShapes.Wood.PALE_OAK;
        return null;
    }

    private static List<Placement> prepareWorldGen(WorldGenLevel level, BlockPos origin, TreeShapes.Wood wood,
                                                   TreeShapes.Voxel[] shape, int rotation, int foliage,
                                                   long floweringSeed) {
        List<Placement> placed = new ArrayList<>(shape.length);
        int tallRootMask = 0;
        for (TreeShapes.Voxel voxel : shape) {
            int x = ForestDecorator.rotateX(voxel.x(), voxel.z(), rotation);
            int z = ForestDecorator.rotateZ(voxel.x(), voxel.z(), rotation);
            BlockPos pos = origin.offset(x, voxel.y(), z);
            if (voxel.isRoot() && wood != TreeShapes.Wood.MANGROVE) {
                tallRootMask = addGroundedRootPlacement(level, origin, wood, rotation, foliage, voxel, pos, placed, tallRootMask);
                continue;
            }
            if (level.isOutsideBuildHeight(pos.getY()) || !level.ensureCanWrite(pos)) {
                if (voxel.material() == TreeShapes.Material.LEAVES) continue;
                return null;
            }
            BlockState before = level.getBlockState(pos);
            boolean aquatic = wood == TreeShapes.Wood.MANGROVE && voxel.material() != TreeShapes.Material.LEAVES
                && before.is(Blocks.WATER);
            boolean free = aquatic || (before.getFluidState().isEmpty()
                && (TreeFeature.validTreePos(level, pos) || ForestDecorator.isReplaceableSurface(before)));
            if (!free) {
                // Allow canopy leaves to gently trim around village house roofs while keeping trunks collision-free.
                if (voxel.material() == TreeShapes.Material.LEAVES) continue;
                return null;
            }
            int leafColor = foliage;
            if (wood == TreeShapes.Wood.AZALEA && voxel.material() == TreeShapes.Material.LEAVES) {
                long bits = TreeShapes.mix(floweringSeed ^ x * 0x4F9939F508L ^ z * 0x1EF1565BD5L ^ voxel.y() * 0xB5297A4DL);
                leafColor = (bits & 7) < 3 ? 1 : 0;
            }
            BlockState after = ForestDecorator.state(wood, rotation, leafColor, voxel, before);
            placed.add(new Placement(pos, before, after, voxel.material()));
        }
        return placed;
    }

    private static void decorateWorldGen(WorldGenLevel level, List<TreeDecorator> decorators, RandomSource random,
                                         List<Placement> placed) {
        if (decorators.isEmpty()) return;
        Set<BlockPos> logs = new LinkedHashSet<>();
        Set<BlockPos> leaves = new LinkedHashSet<>();
        Set<BlockPos> roots = new LinkedHashSet<>();
        for (Placement block : placed) {
            switch (block.material()) {
                case LEAVES -> leaves.add(block.position());
                case ROOT -> roots.add(block.position());
                default -> logs.add(block.position());
            }
        }
        TreeDecorator.Context context = new TreeDecorator.Context(level, (position, state) -> {
            if (!level.isOutsideBuildHeight(position.getY()) && level.ensureCanWrite(position)) {
                BlockState existing = level.getBlockState(position);
                boolean ground = state.is(Blocks.PODZOL) && existing.is(BlockTags.DIRT);
                if (existing.isAir() || ground) {
                    level.setBlock(position, state, PLACEMENT_FLAGS);
                }
            }
        }, random, logs, leaves, roots);
        for (TreeDecorator decorator : decorators) {
            decorator.place(context);
        }
    }

    private static List<Placement> prepare(ServerLevel level, BlockPos origin, TreeShapes.Wood wood,
                                            TreeShapes.Voxel[] shape, int rotation, int foliage,
                                            long floweringSeed, boolean mega) {
        List<Placement> placed = new ArrayList<>(shape.length);
        // Rotation of a mega tree pivots within its original 2x2 sapling footprint.
        int shiftX = mega && (rotation == 1 || rotation == 2) ? 1 : 0;
        int shiftZ = mega && rotation >= 2 ? 1 : 0;
        BlockPos rootOrigin = (shiftX != 0 || shiftZ != 0) ? origin.offset(shiftX, 0, shiftZ) : origin;
        int tallRootMask = 0;
        for (TreeShapes.Voxel voxel : shape) {
            int x = shiftX + ForestDecorator.rotateX(voxel.x(), voxel.z(), rotation);
            int z = shiftZ + ForestDecorator.rotateZ(voxel.x(), voxel.z(), rotation);
            BlockPos pos = origin.offset(x, voxel.y(), z);
            if (voxel.isRoot() && wood != TreeShapes.Wood.MANGROVE) {
                tallRootMask = addGroundedRootPlacement(level, rootOrigin, wood, rotation, foliage, voxel, pos, placed, tallRootMask);
                continue;
            }
            if (level.isOutsideBuildHeight(pos.getY()) || !level.isLoaded(pos)) {
                return null;
            }
            BlockState before = level.getBlockState(pos);
            boolean aquatic = wood == TreeShapes.Wood.MANGROVE && voxel.material() != TreeShapes.Material.LEAVES
                && before.is(Blocks.WATER);
            if (!aquatic && (!before.getFluidState().isEmpty()
                || (!TreeFeature.validTreePos(level, pos) && !ForestDecorator.isReplaceableSurface(before)))) {
                return null;
            }
            int leafColor = foliage;
            if (wood == TreeShapes.Wood.AZALEA && voxel.material() == TreeShapes.Material.LEAVES) {
                long bits = TreeShapes.mix(floweringSeed ^ x * 0x4F9939F508L ^ z * 0x1EF1565BD5L ^ voxel.y() * 0xB5297A4DL);
                leafColor = (bits & 7) < 3 ? 1 : 0;
            }
            BlockState after = ForestDecorator.state(wood, rotation, leafColor, voxel, before);
            placed.add(new Placement(pos, before, after, voxel.material()));
        }
        return placed;
    }

    private static boolean canAccess(WorldGenLevel level, BlockPos pos) {
        return level instanceof ServerLevel serverLevel ? serverLevel.isLoaded(pos) : level.ensureCanWrite(pos);
    }

    private static int addGroundedRootPlacement(WorldGenLevel level, BlockPos origin, TreeShapes.Wood wood,
                                                int rotation, int foliage, TreeShapes.Voxel voxel,
                                                BlockPos origPos, List<Placement> placed, int tallRootMask) {
        int gx = origPos.getX();
        int gz = origPos.getZ();
        int origY = origPos.getY();
        int trunkY = origin.getY();
        int groundY = Integer.MIN_VALUE;
        for (int dy = 2; dy >= -5; dy--) {
            int probeY = trunkY + dy;
            if (level.isOutsideBuildHeight(probeY)) continue;
            BlockPos probe = new BlockPos(gx, probeY, gz);
            if (!canAccess(level, probe)) continue;
            BlockState s = level.getBlockState(probe);
            if (!s.isAir() && s.getFluidState().isEmpty() && !s.is(BlockTags.LEAVES) && !s.canBeReplaced()) {
                groundY = probeY;
                break;
            }
        }
        if (groundY == Integer.MIN_VALUE) return tallRootMask;
        int groundTop = groundY + 1;
        int terrainDrop = trunkY - groundTop;

        if (voxel.y() > 0) {
            if (origY < groundTop || terrainDrop > 2 || level.isOutsideBuildHeight(origY) || !canAccess(level, origPos)) {
                return tallRootMask;
            }
            BlockState before = level.getBlockState(origPos);
            if (!before.getFluidState().isEmpty()
                || (!TreeFeature.validTreePos(level, origPos) && !ForestDecorator.isReplaceableSurface(before))) {
                return tallRootMask;
            }
            placed.add(new Placement(origPos, before, ForestDecorator.state(wood, rotation, foliage, voxel, before), voxel.material()));
            if (voxel.y() == 1 && Math.abs(voxel.x()) <= 2 && Math.abs(voxel.z()) <= 2) {
                tallRootMask |= 1 << ((voxel.x() + 2) + (voxel.z() + 2) * 5);
            }
            return tallRootMask;
        }

        if (terrainDrop == -1
            && Math.abs(voxel.x()) <= 2 && Math.abs(voxel.z()) <= 2
            && (tallRootMask & (1 << ((voxel.x() + 2) + (voxel.z() + 2) * 5))) != 0) {
            return tallRootMask;
        }

        BlockPos footPos = new BlockPos(gx, groundTop, gz);
        if (level.isOutsideBuildHeight(groundTop) || !canAccess(level, footPos)) return tallRootMask;
        BlockState before = level.getBlockState(footPos);
        if (!before.getFluidState().isEmpty()
            || (!TreeFeature.validTreePos(level, footPos) && !ForestDecorator.isReplaceableSurface(before))) {
            return tallRootMask;
        }
        if (terrainDrop == 0) {
            placed.add(new Placement(footPos, before, ForestDecorator.state(wood, rotation, foliage, voxel, before), voxel.material()));
            return tallRootMask;
        }
        int dx = origin.getX() - gx;
        int dz = origin.getZ() - gz;
        net.minecraft.core.Direction toward = Math.abs(dx) >= Math.abs(dz)
            ? (dx >= 0 ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.WEST)
            : (dz >= 0 ? net.minecraft.core.Direction.SOUTH : net.minecraft.core.Direction.NORTH);
        TreeShapes.Facing facing = switch (toward) {
            case EAST -> TreeShapes.Facing.EAST;
            case SOUTH -> TreeShapes.Facing.SOUTH;
            case WEST -> TreeShapes.Facing.WEST;
            default -> TreeShapes.Facing.NORTH;
        };
        int radial = Math.max(Math.abs(dx), Math.abs(dz));
        if (terrainDrop > 0) {
            int bridgeMax = Math.min(trunkY, groundTop + 5);
            for (int py = groundTop + 1; py <= bridgeMax; py++) {
                if (level.isOutsideBuildHeight(py)) continue;
                BlockPos bridgePos = new BlockPos(gx, py, gz);
                if (!canAccess(level, bridgePos)) continue;
                BlockState bPrev = level.getBlockState(bridgePos);
                if (!bPrev.getFluidState().isEmpty()
                    || (!TreeFeature.validTreePos(level, bridgePos) && !ForestDecorator.isReplaceableSurface(bPrev))) {
                    continue;
                }
                BlockState cling = radial <= 1 && py <= trunkY
                    ? WoodParts.bark(wood, net.minecraft.core.Direction.Axis.Y)
                    : WoodParts.verticalSlab(wood, toward);
                placed.add(new Placement(bridgePos, bPrev, cling, voxel.material()));
            }
            BlockState footState = WoodParts.state(wood, 0, TreeShapes.Part.stair(false, facing));
            placed.add(new Placement(footPos, before, footState, voxel.material()));
        } else if (-terrainDrop <= 2) {
            BlockState footState = radial <= 1
                ? WoodParts.state(wood, 0, TreeShapes.Part.stair(false, facing))
                : WoodParts.state(wood, 0, TreeShapes.Part.LOWER_SLAB);
            placed.add(new Placement(footPos, before, footState, voxel.material()));
        }
        return tallRootMask;
    }

    private static boolean apply(ServerLevel level, List<Placement> placed) {
        for (int i = 0; i < placed.size(); i++) {
            Placement block = placed.get(i);
            if (block.before() != block.after() && !level.setBlock(block.position(), block.after(), PLACEMENT_FLAGS)) {
                for (int cursor = i - 1; cursor >= 0; cursor--) {
                    Placement changed = placed.get(cursor);
                    level.setBlock(changed.position(), changed.before(), PLACEMENT_FLAGS);
                }
                return false;
            }
        }
        return true;
    }

    private static int foliage(TreeShapes.Wood wood, Feature feature, WorldGenLevel level, BlockPos origin,
                               RandomSource random) {
        if (wood != TreeShapes.Wood.POPLAR) return 0;
        if (feature instanceof TreeFeature tree) {
            BlockState leaves = tree.foliageProvider().value().getState(level, random, origin);
            if (leaves.is(Blocks.RED_POPLAR_LEAVES)) return 1;
            if (leaves.is(Blocks.YELLOW_POPLAR_LEAVES)) return 2;
            if (leaves.is(Blocks.ORANGE_POPLAR_LEAVES)) return 0;
        }
        return random.nextInt(3);
    }

    private static void decorate(ServerLevel level, BlockPos origin, List<TreeDecorator> decorators, RandomSource random,
                                 List<Placement> placed) {
        if (decorators.isEmpty()) return;
        int margin = TreeShapes.REACH + 8;
        int maxX = Math.floorDiv(origin.getX() + margin, 16);
        int maxZ = Math.floorDiv(origin.getZ() + margin, 16);
        for (int z = Math.floorDiv(origin.getZ() - margin, 16); z <= maxZ; z++) {
            for (int x = Math.floorDiv(origin.getX() - margin, 16); x <= maxX; x++) {
                if (!level.hasChunk(x, z)) return;
            }
        }

        Set<BlockPos> logs = new LinkedHashSet<>();
        Set<BlockPos> leaves = new LinkedHashSet<>();
        Set<BlockPos> roots = new LinkedHashSet<>();
        for (Placement block : placed) {
            switch (block.material()) {
                case LEAVES -> leaves.add(block.position());
                case ROOT -> roots.add(block.position());
                default -> logs.add(block.position());
            }
        }
        TreeDecorator.Context context = new TreeDecorator.Context(level, (position, state) -> {
            if (!level.isOutsideBuildHeight(position.getY()) && level.isLoaded(position)) {
                BlockState existing = level.getBlockState(position);
                boolean ground = state.is(Blocks.PODZOL) && existing.is(BlockTags.DIRT);
                if (existing.isAir() || ground) {
                    level.setBlock(position, state, PLACEMENT_FLAGS);
                }
            }
        }, random, logs, leaves, roots);
        for (TreeDecorator decorator : decorators) {
            decorator.place(context);
        }
    }
}
