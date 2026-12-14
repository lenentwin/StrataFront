package dev.stratafront.world;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

/** A turf-roof dwelling set into the uphill side of a dry natural ledge. */
final class HillHome {
    private HillHome() {}

    private static boolean ground(BlockState state) {
        return state.getFluidState().isEmpty() && (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)
            || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.PODZOL) || state.is(Blocks.STONE)
            || state.is(Blocks.SMOOTH_BASALT) || state.is(BlockTags.DIRT)
            || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.GRAVEL));
    }

    static boolean clearable(BlockState state) {
        return state.getFluidState().isEmpty() && (state.is(Blocks.SHORT_GRASS)
            || state.is(Blocks.TALL_GRASS) || state.is(Blocks.FERN) || state.is(Blocks.LARGE_FERN)
            || state.is(Blocks.SHORT_DRY_GRASS) || state.is(Blocks.TALL_DRY_GRASS)
            || state.is(Blocks.BUSH) || state.is(Blocks.FIREFLY_BUSH)
            || state.is(Blocks.DEAD_BUSH) || state.is(Blocks.SWEET_BERRY_BUSH)
            || state.is(Blocks.WILDFLOWERS) || state.is(Blocks.PINK_PETALS)
            || state.is(Blocks.LEAF_LITTER) || state.is(Blocks.MOSS_CARPET)
            || state.is(Blocks.BROWN_MUSHROOM) || state.is(Blocks.RED_MUSHROOM)
            || state.is(Blocks.GLOW_LICHEN) || state.is(Blocks.SNOW)
            || state.is(BlockTags.SMALL_FLOWERS)
            || state.is(Blocks.SUNFLOWER) || state.is(Blocks.LILAC)
            || state.is(Blocks.ROSE_BUSH) || state.is(Blocks.PEONY));
    }

    static boolean conflicts(HillSite site, List<BoundingBox> reserved) {
        BoundingBox bounds = site.bounds();
        for (var box : reserved) {
            if (box.intersects(bounds.minX() - 2, bounds.minZ() - 2, bounds.maxX() + 2, bounds.maxZ() + 2)) {
                return true;
            }
        }
        return false;
    }

    static BoundingBox place(WorldGenRegion region, HillSite site, List<BoundingBox> reserved) {
        if (site == null || !region.isInsideBuildHeight(site.y() - 2)
            || !region.isInsideBuildHeight(site.y() + 9)) return null;
        var template = region.getLevel().getStructureTemplateManager()
            .get(Identifier.parse("stratafront_wgo:settlements/hill_home"));
        if (template.isEmpty()) return null;
        var size = template.get().getSize();
        if (size.getX() != 16 || size.getY() != 10 || size.getZ() != 15) return null;
        BlockPos origin = new BlockPos(site.x(), site.y(), site.z());
        Rotation turn = Rotation.values()[site.turn()];
        BlockPos base = origin.offset(new BlockPos(-8, -1, -8).rotate(turn));
        var settings = new StructurePlaceSettings().setRotation(turn).setKnownShape(true);
        var bounds = template.get().getBoundingBox(settings, base);
        for (var box : reserved) {
            if (box.intersects(bounds.minX() - 2, bounds.minZ() - 2, bounds.maxX() + 2, bounds.maxZ() + 2)) return null;
        }
        // Check the whole site before placing anything. No neighbouring chunk writes.
        var plants = new ArrayList<BlockPos>();
        for (int u = -8; u <= 7; u++) for (int v = -8; v <= 6; v++) {
            boolean path = u == -2 || u == -3;
            if (v < -3 && !path) continue;
            if (v > 0 && (u < -6 || u > 5)) continue;
            BlockPos foot = origin.offset(new BlockPos(u, 0, v).rotate(turn));
            if (!region.ensureCanWrite(foot) || !ground(region.getBlockState(foot.below(2)))) return null;
            for (int y = -1; y <= 8; y++) {
                BlockPos pos = foot.above(y);
                BlockState state = region.getBlockState(pos);
                if (state.isAir()) continue;
                if (ground(state)) {
                    if (path && v < 0 && y >= 0) return null;
                    continue;
                }
                if (!clearable(state)) return null;
                if ((v >= 0 && y <= 5) || path) plants.add(pos);
            }
        }
        var random = RandomSource.create(region.getSeed() ^ origin.asLong());
        // Clear highest blocks first with UPDATE_KNOWN_SHAPE so double-tall plants never drop items.
        plants.sort((a, b) -> Integer.compare(b.getY(), a.getY()));
        for (BlockPos pos : plants) {
            region.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        return template.get().placeInWorld(region, base, base, settings, random,
            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE) ? bounds : null;
    }

    // A neighbouring vanilla flower/bush patch can run after the hill home was placed.
    // Clean only low clearable plants from the confirmed house's approach path during FEATURES.
    static void protectClearance(WorldGenRegion region, ChunkPos chunk, HillSite site) {
        int ownerCx = site.chunkX(), ownerCz = site.chunkZ();
        if (Math.abs(ownerCx - chunk.x()) > 1 || Math.abs(ownerCz - chunk.z()) > 1) return;
        var owner = region.getChunk(ownerCx, ownerCz, ChunkStatus.TERRAIN, false);
        if (!(owner instanceof ProtoChunk) || owner instanceof ImposterProtoChunk) return;
        if (!region.getBlockState(site.offset(-2, 0, 0)).is(Blocks.SPRUCE_DOOR)
            || !region.getBlockState(site.offset(-5, 0, 2)).is(Blocks.BARREL)) return;
        for (int u : new int[]{-3, -2}) {
            for (int v = -8; v < 0; v++) {
                for (int y = 2; y >= 0; y--) {
                    BlockPos pos = site.offset(u, y, v);
                    if (!region.ensureCanWrite(pos)) continue;
                    BlockState state = region.getBlockState(pos);
                    if (!state.isAir() && clearable(state)) {
                        region.setBlock(pos, Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    }
                }
            }
        }
    }
}