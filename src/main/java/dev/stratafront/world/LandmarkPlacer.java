package dev.stratafront.world;

import dev.stratafront.clutter.SandDriftBlock;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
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

/** Places deterministic standalone 0.17.0 landmarks (Old Ferry & Caravanserai) without neighbour chunk loads. */
final class LandmarkPlacer {
    private LandmarkPlacer() {}

    static boolean conflicts(LandmarkSite site, List<BoundingBox> reserved) {
        BoundingBox bounds = site.bounds();
        for (var box : reserved) {
            if (box.intersects(bounds.minX() - 2, bounds.minZ() - 2, bounds.maxX() + 2, bounds.maxZ() + 2)) {
                return true;
            }
        }
        return false;
    }

    static boolean clearable(BlockState state) {
        return HillHome.clearable(state) || state.getBlock() instanceof SandDriftBlock
            || state.is(Blocks.CACTUS) || state.is(Blocks.SUGAR_CANE);
    }

    static BoundingBox place(WorldGenRegion region, ChunkPos chunk, LandmarkSite site, List<BoundingBox> reserved) {
        if (site == null || conflicts(site, reserved)) return null;
        if (!region.isInsideBuildHeight(site.y() - 5) || !region.isInsideBuildHeight(site.y() + site.kind().sy + 2)) {
            return null;
        }
        // Only place in the 3x3 neighbourhood when every neighbour chunk is already generated to TERRAIN.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var c = region.getChunk(chunk.x() + dx, chunk.z() + dz, ChunkStatus.TERRAIN, false);
                if (!(c instanceof ProtoChunk) || c instanceof ImposterProtoChunk) return null;
            }
        }
        var template = region.getLevel().getStructureTemplateManager()
            .get(Identifier.parse(site.kind().templateId));
        if (template.isEmpty()) return null;
        var size = template.get().getSize();
        if (size.getX() != site.kind().sx || size.getY() != site.kind().sy || size.getZ() != site.kind().sz) {
            return null;
        }
        Rotation turn = Rotation.values()[site.turn() & 3];
        BlockPos origin = new BlockPos(site.x(), site.y(), site.z());
        BlockPos base = origin.offset(new BlockPos(site.kind().minU, -1, site.kind().minV).rotate(turn));
        var settings = new StructurePlaceSettings().setRotation(turn).setKnownShape(true);
        var bounds = template.get().getBoundingBox(settings, base);
        for (var box : reserved) {
            if (box.intersects(bounds.minX() - 2, bounds.minZ() - 2, bounds.maxX() + 2, bounds.maxZ() + 2)) {
                return null;
            }
        }
        // Verify full write permission and collect clearable clutter before writing a single block.
        var plants = new ArrayList<BlockPos>();
        for (int u = site.kind().minU; u <= site.kind().maxU; u++) {
            for (int v = site.kind().minV; v <= site.kind().maxV; v++) {
                BlockPos foot = site.offset(u, 0, v);
                if (Math.abs((foot.getX() >> 4) - chunk.x()) > 1 || Math.abs((foot.getZ() >> 4) - chunk.z()) > 1) {
                    return null;
                }
                if (!region.ensureCanWrite(foot)) return null;
                for (int y = -3; y < site.kind().sy; y++) {
                    BlockPos pos = foot.above(y);
                    BlockState state = region.getBlockState(pos);
                    if (state.isAir()) continue;
                    if (y >= 0 && !state.getFluidState().isEmpty()) return null;
                    if (clearable(state)) plants.add(pos);
                }
            }
        }
        plants.sort((a, b) -> Integer.compare(b.getY(), a.getY()));
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (BlockPos pos : plants) {
            region.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
        }
        // Ground a solid foundation skirt under any 1..3 block natural slope dip beneath Y=-1.
        BlockState foundation = site.kind() == LandmarkSite.Kind.OLD_FERRY
            ? Blocks.COBBLESTONE.defaultBlockState()
            : Blocks.SMOOTH_SANDSTONE.defaultBlockState();
        for (int u = site.kind().minU; u <= site.kind().maxU; u++) {
            for (int v = site.kind().minV; v <= site.kind().maxV; v++) {
                for (int dy = 2; dy <= 5; dy++) {
                    BlockPos below = site.offset(u, -dy, v);
                    if (!region.ensureCanWrite(below)) break;
                    BlockState st = region.getBlockState(below);
                    if (!st.isAir() && !clearable(st) && st.getFluidState().isEmpty()) break;
                    region.setBlock(below, foundation, flags);
                }
            }
        }
        var random = RandomSource.create(region.getSeed() ^ origin.asLong());
        return template.get().placeInWorld(region, base, base, settings, random, flags) ? bounds : null;
    }

    static void protectClearance(WorldGenRegion region, ChunkPos chunk, LandmarkSite site) {
        if (Math.abs(site.ownerCx() - chunk.x()) > 1 || Math.abs(site.ownerCz() - chunk.z()) > 1) return;
        var owner = region.getChunk(site.ownerCx(), site.ownerCz(), ChunkStatus.TERRAIN, false);
        if (!(owner instanceof ProtoChunk) || owner instanceof ImposterProtoChunk) return;
        BlockPos marker = site.kind() == LandmarkSite.Kind.OLD_FERRY
            ? site.offset(3, 0, 5)
            : site.offset(6, 0, -3);
        if (Math.abs((marker.getX() >> 4) - chunk.x()) > 1 || Math.abs((marker.getZ() >> 4) - chunk.z()) > 1) return;
        if (!region.getBlockState(marker).is(Blocks.BARREL)) return;
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int u = site.kind().minU; u <= site.kind().maxU; u++) {
            for (int v = site.kind().minV; v <= site.kind().maxV; v++) {
                BlockPos basePos = site.offset(u, 0, v);
                int pcx = basePos.getX() >> 4, pcz = basePos.getZ() >> 4;
                if (Math.abs(pcx - chunk.x()) > 1 || Math.abs(pcz - chunk.z()) > 1) continue;
                var target = region.getChunk(pcx, pcz, ChunkStatus.TERRAIN, false);
                if (!(target instanceof ProtoChunk) || target instanceof ImposterProtoChunk) continue;
                for (int y = 2; y >= -3; y--) {
                    BlockPos pos = basePos.above(y);
                    if (!region.ensureCanWrite(pos)) continue;
                    BlockState state = region.getBlockState(pos);
                    if (!state.isAir() && clearable(state)) {
                        region.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
                    }
                }
            }
        }
    }
}
