package dev.stratafront.trees;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.world.StructurePlacementRules;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class FieldShrubs {
    private static final int GRID = 8;
    private static final int REACH = 3;
    private static final long SALT = 0xEF4F07D233E79C89L;

    public enum Palette {
        MEADOW_OAK(Blocks.OAK_LEAVES, Blocks.AZALEA_LEAVES, TreeShapes.Wood.OAK, Blocks.BUSH, false),
        BLOSSOM_AZALEA(Blocks.AZALEA_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES, TreeShapes.Wood.OAK, Blocks.FLOWERING_AZALEA, false),
        CHERRY_BRAMBLE(Blocks.CHERRY_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES, TreeShapes.Wood.CHERRY, Blocks.FLOWERING_AZALEA, false),
        BIRCH_HAZEL(Blocks.BIRCH_LEAVES, Blocks.OAK_LEAVES, TreeShapes.Wood.BIRCH, Blocks.BUSH, false),
        AUTUMN_POPLAR(Blocks.ORANGE_POPLAR_LEAVES, Blocks.YELLOW_POPLAR_LEAVES, TreeShapes.Wood.POPLAR, Blocks.RED_SHRUB, false),
        AUTUMN_CRIMSON(Blocks.RED_POPLAR_LEAVES, Blocks.ORANGE_POPLAR_LEAVES, TreeShapes.Wood.POPLAR, Blocks.RED_SHRUB, false),
        DARK_BRAMBLE(Blocks.DARK_OAK_LEAVES, Blocks.AZALEA_LEAVES, TreeShapes.Wood.DARK_OAK, Blocks.AZALEA, false),
        PALE_THICKET(Blocks.PALE_OAK_LEAVES, Blocks.PALE_OAK_LEAVES, TreeShapes.Wood.PALE_OAK, Blocks.BUSH, false),
        TAIGA_JUNIPER(Blocks.SPRUCE_LEAVES, Blocks.AZALEA_LEAVES, TreeShapes.Wood.SPRUCE, Blocks.FERN, false),
        SNOWY_DWARF_PINE(Blocks.SPRUCE_LEAVES, Blocks.SPRUCE_LEAVES, TreeShapes.Wood.SPRUCE, Blocks.FERN, false),
        SAVANNA_SCRUB(Blocks.ACACIA_LEAVES, Blocks.OAK_LEAVES, TreeShapes.Wood.ACACIA, Blocks.DEAD_BUSH, true),
        DESERT_SAGE(Blocks.ACACIA_LEAVES, Blocks.ACACIA_LEAVES, TreeShapes.Wood.ACACIA, Blocks.DEAD_BUSH, true),
        BADLANDS_CREOSOTE(Blocks.ACACIA_LEAVES, Blocks.DARK_OAK_LEAVES, TreeShapes.Wood.ACACIA, Blocks.DEAD_BUSH, true),
        JUNGLE_UNDERGROWTH(Blocks.JUNGLE_LEAVES, Blocks.AZALEA_LEAVES, TreeShapes.Wood.JUNGLE, Blocks.FERN, false),
        SWAMP_WILLOW_BUSH(Blocks.MANGROVE_LEAVES, Blocks.OAK_LEAVES, TreeShapes.Wood.MANGROVE, Blocks.FERN, false);

        final BlockState leaf;
        final BlockState tip;
        final TreeShapes.Wood wood;
        final BlockState sprig;
        final boolean arid;

        Palette(Block leaf, Block tip, TreeShapes.Wood wood, Block sprig, boolean arid) {
            this.leaf = leaf.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
            this.tip = tip.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
            this.wood = wood;
            this.sprig = sprig.defaultBlockState();
            this.arid = arid;
        }

        BlockState thinStem() {
            return SizedWoodParts.barkLog(wood, SizedWoodParts.Width.THIN, Direction.Axis.Y);
        }
    }

    private record Column(int x, int z, char form) {
        int height() {
            return switch (form) {
                case 't', '3' -> 3;
                case 's', '2' -> 2;
                default -> 1;
            };
        }
    }

    private record Shape(Column[] columns, boolean tall, boolean sparse) { }

    private record BiomeSpec(double density, boolean allowSparse, boolean allowTall, Palette... palettes) {
        Palette pick(long bits) {
            return palettes[(int) Long.remainderUnsigned(bits, palettes.length)];
        }
    }

    // Numerals 1..3 = leaf column heights, s = 2-block thin 0.5x stem + leaf cap,
    // t = 3-block thin 0.5x stem + leaf cap, p = ground sprig / fern / dead bush.
    private static final Shape[] SHAPES = {
        // Compact cushions & low mounds
        shape(false, false, ".1.", "121", ".1."),
        shape(false, false, ".11.", "1221", ".1p."),
        shape(false, false, "p1.", "1s1", ".1p"),
        shape(false, false, "..1..", ".121.", "12s21", "..1..", "..p.."),
        shape(false, false, ".1p1.", "12s21", ".111."),
        // Spreading asymmetrical thickets
        shape(false, false, ".11..", "1s211", "..1p."),
        shape(false, false, "p11..", "12s1p", "..11.", "..p.."),
        shape(false, false, "11.p.", "1s.12", ".1111", "..p.p"),
        shape(false, false, ".11.", "12.1", "1s21", ".1p."),
        shape(false, false, "p..1..p", ".11s11.", "..121..", "..p.p.."),
        // Tall multi-stem bushes & junipers
        shape(true, false, "p1p", "2t2", ".1."),
        shape(true, false, "..1..", ".1s..", "11t21", "p..1."),
        shape(true, false, ".12.", "1t11", ".11.", "p..p"),
        shape(true, false, "..1..", "..1..", ".2t2.", "p111p", "..1.."),
        shape(true, false, ".1p..", ".1t1.", "1s2s1", "..1..", "..p.."),
        shape(true, false, "1...1", "12t21", ".131.", "..p.."),
        // Sparse arid / wind-swept / alpine scrub
        shape(false, true, "p.1", ".s.", "1.p"),
        shape(false, true, ".p..", "p1s.", "..1p"),
        shape(false, true, "p.p", ".1.", "p1p"),
        shape(false, true, "..p..", "p1.1p", "..s..", ".p.p.")
    };

    private static final Shape[] WINDSWEPT_SHAPES = filterShapes(true, false, true);
    private static final Shape[] COMPACT_SHAPES = filterShapes(false, false, false);
    private static final Shape[] TALL_SHAPES = filterShapes(false, true, false);
    private static final Shape[] SPARSE_LOW_SHAPES = filterShapes(true, false, false);
    private static final Shape[] ALL_SHAPES = filterShapes(true, true, false);

    private static Shape[] filterShapes(boolean allowSparse, boolean allowTall, boolean requireSparse) {
        List<Shape> filtered = new ArrayList<>(SHAPES.length);
        for (Shape candidate : SHAPES) {
            if (requireSparse && !candidate.sparse()) continue;
            if (candidate.sparse() && !allowSparse) continue;
            if (candidate.tall() && !allowTall) continue;
            filtered.add(candidate);
        }
        return filtered.isEmpty() ? new Shape[]{ SHAPES[0] } : filtered.toArray(Shape[]::new);
    }

    private static final BiomeSpec PLAINS_SPEC = new BiomeSpec(0.24, false, true, Palette.MEADOW_OAK, Palette.MEADOW_OAK, Palette.BLOSSOM_AZALEA);
    private static final BiomeSpec MEADOW_SPEC = new BiomeSpec(0.26, false, true, Palette.BLOSSOM_AZALEA, Palette.MEADOW_OAK, Palette.CHERRY_BRAMBLE);
    private static final BiomeSpec FLOWER_SPEC = new BiomeSpec(0.28, false, true, Palette.BLOSSOM_AZALEA, Palette.CHERRY_BRAMBLE, Palette.MEADOW_OAK);
    private static final BiomeSpec FOREST_SPEC = new BiomeSpec(0.16, false, true, Palette.MEADOW_OAK, Palette.DARK_BRAMBLE, Palette.BLOSSOM_AZALEA);
    private static final BiomeSpec BIRCH_SPEC = new BiomeSpec(0.18, false, true, Palette.BIRCH_HAZEL, Palette.BLOSSOM_AZALEA, Palette.MEADOW_OAK);
    private static final BiomeSpec DAPPLED_SPEC = new BiomeSpec(0.20, false, true, Palette.AUTUMN_POPLAR, Palette.AUTUMN_CRIMSON, Palette.BIRCH_HAZEL);
    private static final BiomeSpec DARK_SPEC = new BiomeSpec(0.18, false, true, Palette.DARK_BRAMBLE, Palette.DARK_BRAMBLE, Palette.MEADOW_OAK);
    private static final BiomeSpec PALE_SPEC = new BiomeSpec(0.16, true, true, Palette.PALE_THICKET);
    private static final BiomeSpec TAIGA_SPEC = new BiomeSpec(0.17, false, true, Palette.TAIGA_JUNIPER, Palette.TAIGA_JUNIPER, Palette.MEADOW_OAK);
    private static final BiomeSpec SNOWY_SPEC = new BiomeSpec(0.10, true, false, Palette.SNOWY_DWARF_PINE, Palette.TAIGA_JUNIPER);
    private static final BiomeSpec SAVANNA_SPEC = new BiomeSpec(0.16, true, false, Palette.SAVANNA_SCRUB, Palette.BADLANDS_CREOSOTE);
    private static final BiomeSpec DESERT_SPEC = new BiomeSpec(0.06, true, false, Palette.DESERT_SAGE);
    private static final BiomeSpec BADLANDS_SPEC = new BiomeSpec(0.10, true, false, Palette.BADLANDS_CREOSOTE, Palette.SAVANNA_SCRUB);
    private static final BiomeSpec WOODED_BADLANDS_SPEC = new BiomeSpec(0.24, true, true,
        Palette.BADLANDS_CREOSOTE, Palette.SAVANNA_SCRUB, Palette.MEADOW_OAK);
    private static final BiomeSpec JUNGLE_SPEC = new BiomeSpec(0.26, false, true, Palette.JUNGLE_UNDERGROWTH, Palette.JUNGLE_UNDERGROWTH, Palette.BLOSSOM_AZALEA);
    private static final BiomeSpec TSINGY_SPEC = new BiomeSpec(0.09, true, false, Palette.JUNGLE_UNDERGROWTH, Palette.BLOSSOM_AZALEA);
    private static final BiomeSpec SWAMP_SPEC = new BiomeSpec(0.18, false, true, Palette.SWAMP_WILLOW_BUSH, Palette.MEADOW_OAK);
    private static final BiomeSpec CHERRY_SPEC = new BiomeSpec(0.13, true, false, Palette.CHERRY_BRAMBLE, Palette.BLOSSOM_AZALEA);

    private FieldShrubs() { }

    @FunctionalInterface
    public interface ShrubVoxelSink {
        void accept(int x, int y, int z, BlockState state, boolean thinStem);
    }

    /**
     * Chunk-free deterministic field shrub sampler for LOD/SGVK renderers.
     * Mirrors {@link #place} on the exact same {@code GRID = 8} grid without requiring a {@link ChunkAccess}.
     */
    public static void sampleExactTileShrubs(
        TerrainEngine terrain, long seed, int minX, int minZ, int maxX, int maxZ, ShrubVoxelSink sink
    ) {
        double density = terrain.settings().fieldShrubDensity();
        if (density <= 0.0 || sink == null) {
            return;
        }
        int endX = Math.floorDiv(maxX + REACH, GRID);
        int endZ = Math.floorDiv(maxZ + REACH, GRID);
        int patchScale = NaturalTransitions.forestPatchScale(terrain);
        double gaps = NaturalTransitions.forestGaps(terrain);
        double edgeThreshold = NaturalTransitions.forestEdgeThreshold(terrain);
        double gapsOption = terrain.settings().option(WorldOption.FOREST_GAPS);
        int minY = terrain.bounds().minY();
        int maxY = terrain.bounds().maxY();

        for (int gz = Math.floorDiv(minZ - REACH, GRID); gz <= endZ; gz++) {
            for (int gx = Math.floorDiv(minX - REACH, GRID); gx <= endX; gx++) {
                long bits = hash(seed, gx, gz);
                int x = gx * GRID + 1 + (int) Long.remainderUnsigned(bits, GRID - 2);
                int z = gz * GRID + 1 + (int) Long.remainderUnsigned(bits >>> 10, GRID - 2);
                if (x + REACH < minX || x - REACH > maxX || z + REACH < minZ || z - REACH > maxZ) {
                    continue;
                }

                TerrainEngine.Column anchor = terrain.sample(x, z);
                BiomeSpec spec = biomeSpec(anchor.biome().key());
                if (spec == null || anchor.waterLevel() > anchor.height() || anchor.slope() > 0.50) {
                    continue;
                }
                if (terrain.wonderSuppressesTrees(x, z, anchor)
                    || terrain.microgeomorphology().blocksTreeAt(x, z)
                    || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, seed, x, z)
                    || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, anchor, seed, x, z)
                    || WindBrokenTreeDecorator.blocksTreeAt(terrain, seed, x, z)) {
                    continue;
                }
                if (anchor.biome() == dev.stratafront.terrain.BiomeKind.TSINGY_SPIRES
                    && terrain.tsingyLiftAt(x, z, anchor) >= 1.1) {
                    continue;
                }
                if (terrain.settings().regionalIdentityEnabled()
                    && RegionalTrees.policy(terrain, seed, x, z, anchor) == RegionalTrees.Policy.OPEN) {
                    continue;
                }
                boolean woodland = ForestDecorator.isWoodlandBiome(anchor.biome().key());
                boolean openPlains = NaturalTransitions.isOpenPlains(anchor.biome());
                double cover = NaturalTransitions.vegetationCover(seed, x, z, patchScale, gaps);
                double glade = NaturalTransitions.meadowGlade(seed, x, z, anchor, gapsOption);
                double edge = NaturalTransitions.edgeBelt(cover, edgeThreshold, anchor.ecotone(), glade, woodland, openPlains);
                double headland = NaturalTransitions.headlandExposure(terrain, x, z, anchor);
                double ecoMult = NaturalTransitions.shrubDensityMultiplier(anchor, glade, edge, headland, woodland, openPlains);
                if (ecoMult <= 0.001) {
                    continue;
                }
                double patch = patch(seed, x, z);
                double chance = -Math.expm1(-spec.density() * ecoMult * (0.16 + patch * patch * 2.35) * density);
                if (unit(TreeShapes.mix(bits)) >= chance) {
                    continue;
                }

                Palette palette = spec.pick(bits >>> 22);
                Shape shape = pickShape(spec, NaturalTransitions.preferWindSweptShrub(headland), bits >>> 31);
                int directionX = (bits & (1L << 59)) == 0 ? 1 : -1;
                int directionZ = (bits & (1L << 60)) == 0 ? 1 : -1;
                boolean swapAxes = (bits & (1L << 61)) == 0;
                BlockState stem = palette.thinStem();
                for (Column sprig : shape.columns()) {
                    int bx = x + directionX * (swapAxes ? sprig.z() : sprig.x());
                    int bz = z + directionZ * (swapAxes ? sprig.x() : sprig.z());
                    if (bx < minX || bx > maxX || bz < minZ || bz > maxZ) {
                        continue;
                    }
                    TerrainEngine.Column ground = bx == x && bz == z ? anchor : terrain.sample(bx, bz);
                    if (ground.waterLevel() > ground.height() || Math.abs(ground.height() - anchor.height()) > 1) {
                        continue;
                    }
                    int y = ground.height() + 1;
                    if (y < minY || y + sprig.height() - 1 > maxY) {
                        continue;
                    }
                    BlockState below = dev.stratafront.world.ColumnBlocks.computeSurfaceLayer(terrain, seed, ground, bx, bz).surface();
                    // Strictly tag-free check (safe on SGVK/DH/Voxy worker threads before/during tag rebinding)
                    boolean soil = below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.DIRT) || below.is(Blocks.COARSE_DIRT)
                        || below.is(Blocks.PODZOL) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.MOSS_BLOCK)
                        || below.is(Blocks.PALE_MOSS_BLOCK) || below.is(Blocks.MYCELIUM)
                        || below.is(Blocks.MUD) || below.is(Blocks.MUDDY_MANGROVE_ROOTS);
                    boolean aridGround = below.is(Blocks.SAND) || below.is(Blocks.RED_SAND) || below.is(Blocks.TERRACOTTA);
                    if (!soil && !(palette.arid && aridGround)) {
                        continue;
                    }
                    for (int level = 0; level < sprig.height(); level++) {
                        boolean isStem = (sprig.form() == 's' || sprig.form() == 't') && level + 1 < sprig.height();
                        BlockState part = switch (sprig.form()) {
                            case 'p' -> (soil || (palette.arid && aridGround && palette.sprig.is(Blocks.DEAD_BUSH)))
                                ? palette.sprig : palette.leaf;
                            case 's', 't' -> level + 1 == sprig.height() ? palette.tip : stem;
                            default -> level > 0 && level + 1 == sprig.height() ? palette.tip : palette.leaf;
                        };
                        sink.accept(bx, y + level, bz, part, isStem);
                    }
                }
            }
        }
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, long seed) {
        place(chunk, terrain, seed, List.of());
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        double density = terrain.settings().fieldShrubDensity();
        if (density <= 0) return;

        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int maxX = minX + 15;
        int maxZ = minZ + 15;
        int endX = Math.floorDiv(maxX + REACH, GRID);
        int endZ = Math.floorDiv(maxZ + REACH, GRID);
        int patchScale = NaturalTransitions.forestPatchScale(terrain);
        double gaps = NaturalTransitions.forestGaps(terrain);
        double edgeThreshold = NaturalTransitions.forestEdgeThreshold(terrain);
        double gapsOption = terrain.settings().option(WorldOption.FOREST_GAPS);
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int gz = Math.floorDiv(minZ - REACH, GRID); gz <= endZ; gz++) {
            for (int gx = Math.floorDiv(minX - REACH, GRID); gx <= endX; gx++) {
                long bits = hash(seed, gx, gz);
                int x = gx * GRID + 1 + (int) Long.remainderUnsigned(bits, GRID - 2);
                int z = gz * GRID + 1 + (int) Long.remainderUnsigned(bits >>> 10, GRID - 2);
                if (x + REACH < minX || x - REACH > maxX || z + REACH < minZ || z - REACH > maxZ) continue;

                TerrainEngine.Column anchor = terrain.sample(x, z);
                BiomeSpec spec = biomeSpec(anchor.biome().key());
                if (spec == null || anchor.waterLevel() > anchor.height() || anchor.slope() > 0.50) continue;
                if (terrain.wonderSuppressesTrees(x, z, anchor)
                    || terrain.microgeomorphology().blocksTreeAt(x, z)
                    || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, seed, x, z)
                    || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, anchor, seed, x, z)
                    || WindBrokenTreeDecorator.blocksTreeAt(terrain, seed, x, z)) continue;
                if (blockedByStructure(structureBoxes, x, anchor.height() + 1, z, 2)) continue;
                if (anchor.biome() == dev.stratafront.terrain.BiomeKind.TSINGY_SPIRES
                    && terrain.tsingyLiftAt(x, z, anchor) >= 1.1) {
                    continue;
                }
                if (terrain.settings().regionalIdentityEnabled()
                    && RegionalTrees.policy(terrain, seed, x, z, anchor) == RegionalTrees.Policy.OPEN) {
                    continue;
                }
                boolean woodland = ForestDecorator.isWoodlandBiome(anchor.biome().key());
                boolean openPlains = NaturalTransitions.isOpenPlains(anchor.biome());
                double cover = NaturalTransitions.vegetationCover(seed, x, z, patchScale, gaps);
                double glade = NaturalTransitions.meadowGlade(seed, x, z, anchor, gapsOption);
                double edge = NaturalTransitions.edgeBelt(cover, edgeThreshold, anchor.ecotone(), glade, woodland, openPlains);
                double headland = NaturalTransitions.headlandExposure(terrain, x, z, anchor);
                double ecoMult = NaturalTransitions.shrubDensityMultiplier(anchor, glade, edge, headland, woodland, openPlains);
                if (ecoMult <= 0.001) continue;
                double patch = patch(seed, x, z);
                double chance = -Math.expm1(-spec.density() * ecoMult * (0.16 + patch * patch * 2.35) * density);
                if (unit(TreeShapes.mix(bits)) >= chance) continue;

                Palette palette = spec.pick(bits >>> 22);
                Shape shape = pickShape(spec, NaturalTransitions.preferWindSweptShrub(headland), bits >>> 31);
                int directionX = (bits & (1L << 59)) == 0 ? 1 : -1;
                int directionZ = (bits & (1L << 60)) == 0 ? 1 : -1;
                boolean swapAxes = (bits & (1L << 61)) == 0;
                BlockState stem = palette.thinStem();
                for (Column sprig : shape.columns()) {
                    int bx = x + directionX * (swapAxes ? sprig.z() : sprig.x());
                    int bz = z + directionZ * (swapAxes ? sprig.x() : sprig.z());
                    if (bx < minX || bx > maxX || bz < minZ || bz > maxZ) continue;
                    TerrainEngine.Column ground = bx == x && bz == z ? anchor : terrain.sample(bx, bz);
                    if (ground.waterLevel() > ground.height() || Math.abs(ground.height() - anchor.height()) > 1) continue;
                    int y = ground.height() + 1;
                    if (blockedByStructure(structureBoxes, bx, y, bz, 1)) continue;
                    BlockState below = chunk.getBlockState(position.set(bx, y - 1, bz));
                    boolean soil = below.is(BlockTags.DIRT) || below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.PODZOL)
                        || below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.DIRT) || below.is(Blocks.MUD);
                    boolean aridGround = below.is(Blocks.SAND) || below.is(Blocks.RED_SAND) || below.is(Blocks.TERRACOTTA);
                    if (!soil && !(palette.arid && aridGround)) continue;
                    if (!clear(chunk, position, bx, y, bz, sprig.height())) continue;
                    for (int level = 0; level < sprig.height(); level++) {
                        BlockState part = switch (sprig.form()) {
                            case 'p' -> (soil || (palette.arid && aridGround && palette.sprig.is(Blocks.DEAD_BUSH)))
                                ? palette.sprig : palette.leaf;
                            case 's', 't' -> level + 1 == sprig.height() ? palette.tip : stem;
                            default -> level > 0 && level + 1 == sprig.height() ? palette.tip : palette.leaf;
                        };
                        chunk.setBlockState(position.set(bx, y + level, bz), part);
                    }
                }
            }
        }
    }

    private static boolean blockedByStructure(List<BoundingBox> boxes, int x, int y, int z, int padXZ) {
        if (boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (StructurePlacementRules.withinBox(
                b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(),
                x, y, z, padXZ, 2, 4)) {
                return true;
            }
        }
        return false;
    }

    public static void placeShowcase(WorldGenLevel level, BlockPos origin, Palette palette, int variant) {
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        Shape shape = SHAPES[Math.floorMod(variant, SHAPES.length)];
        BlockState stem = palette.thinStem();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Column sprig : shape.columns()) {
            int bx = origin.getX() + sprig.x();
            int bz = origin.getZ() + sprig.z();
            int y = origin.getY();
            for (int lv = 0; lv < sprig.height(); lv++) {
                BlockState part = switch (sprig.form()) {
                    case 'p' -> palette.sprig;
                    case 's', 't' -> lv + 1 == sprig.height() ? palette.tip : stem;
                    default -> lv > 0 && lv + 1 == sprig.height() ? palette.tip : palette.leaf;
                };
                level.setBlock(pos.set(bx, y + lv, bz), part, flags);
            }
        }
    }

    private static Shape pickShape(BiomeSpec spec, boolean windSwept, long bits) {
        Shape[] pool;
        if (windSwept) {
            pool = WINDSWEPT_SHAPES;
        } else if (spec.allowSparse()) {
            pool = spec.allowTall() ? ALL_SHAPES : SPARSE_LOW_SHAPES;
        } else {
            pool = spec.allowTall() ? TALL_SHAPES : COMPACT_SHAPES;
        }
        return pool[(int) Long.remainderUnsigned(bits, pool.length)];
    }

    private static boolean clear(ChunkAccess chunk, BlockPos.MutableBlockPos position, int x, int y, int z, int height) {
        if (chunk.isOutsideBuildHeight(y + height - 1)) return false;
        for (int offset = 0; offset <= height; offset++) {
            BlockState block = chunk.getBlockState(position.set(x, y + offset, z));
            if (offset < height && !block.isAir() || block.is(BlockTags.LEAVES) || block.is(BlockTags.LOGS)
                || SizedWoodParts.isSizedLog(block)) return false;
        }
        return true;
    }

    static BiomeSpec biomeSpec(String biome) {
        return switch (biome) {
            case "plains", "sunflower_plains" -> PLAINS_SPEC;
            case "meadow", "alpine_valley" -> MEADOW_SPEC;
            case "flower_forest" -> FLOWER_SPEC;
            case "cherry_grove" -> CHERRY_SPEC;
            case "forest", "river" -> FOREST_SPEC;
            case "birch_forest", "old_growth_birch_forest", "white_cliffs" -> BIRCH_SPEC;
            case "dappled_forest" -> DAPPLED_SPEC;
            case "dark_forest" -> DARK_SPEC;
            case "pale_garden" -> PALE_SPEC;
            case "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga", "grove", "windswept_forest", "shield", "yosemite_valley" -> TAIGA_SPEC;
            case "sea_cliffs" -> PLAINS_SPEC;
            case "snowy_taiga", "snowy_plains", "frozen_river" -> SNOWY_SPEC;
            case "savanna", "savanna_plateau", "windswept_savanna" -> SAVANNA_SPEC;
            case "desert" -> DESERT_SPEC;
            case "badlands", "bryce_hoodoos" -> BADLANDS_SPEC;
            case "wooded_badlands" -> WOODED_BADLANDS_SPEC;
            case "jungle", "bamboo_jungle", "sparse_jungle", "desert_oasis" -> JUNGLE_SPEC;
            case "tsingy_spires" -> TSINGY_SPEC;
            case "swamp", "mangrove_swamp" -> SWAMP_SPEC;
            default -> null;
        };
    }

    private static Shape shape(boolean tall, boolean sparse, String... rows) {
        List<Column> columns = new ArrayList<>();
        for (int z = 0; z < rows.length; z++) {
            for (int x = 0; x < rows[z].length(); x++) {
                char form = rows[z].charAt(x);
                if (form != '.') columns.add(new Column(x - rows[z].length() / 2, z - rows.length / 2, form));
            }
        }
        return new Shape(columns.toArray(Column[]::new), tall, sparse);
    }

    private static double patch(long seed, int x, int z) {
        int scale = 91;
        int gx = Math.floorDiv(x, scale);
        int gz = Math.floorDiv(z, scale);
        double u = fade(Math.floorMod(x, scale) / (double) scale);
        double v = fade(Math.floorMod(z, scale) / (double) scale);
        double a = blend(unit(hash(seed, gx, gz)), unit(hash(seed, gx + 1, gz)), u);
        double b = blend(unit(hash(seed, gx, gz + 1)), unit(hash(seed, gx + 1, gz + 1)), u);
        return blend(a, b, v);
    }

    private static double fade(double value) {
        return value * value * (3 - 2 * value);
    }

    private static double blend(double a, double b, double amount) {
        return a + (b - a) * amount;
    }

    private static long hash(long seed, int x, int z) {
        return TreeShapes.mix(seed ^ SALT ^ x * 0x51D94B714C7E421BL ^ z * 0x4FF5BFBEF57E036DL);
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }
}
