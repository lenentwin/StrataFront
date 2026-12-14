package dev.stratafront.world;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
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
                if (!state.getFluidState().isEmpty() || !(state.is(Blocks.SHORT_GRASS)
                    || state.is(Blocks.TALL_GRASS) || state.is(Blocks.FERN)
                    || state.is(BlockTags.SMALL_FLOWERS) || state.is(Blocks.WILDFLOWERS))) return null;
                if ((v >= 0 && y <= 4) || path) plants.add(pos);
            }
        }
        var random = RandomSource.create(region.getSeed() ^ origin.asLong());
        for (BlockPos pos : plants) region.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        return template.get().placeInWorld(region, base, base, settings, random,
            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE) ? bounds : null;
    }
}