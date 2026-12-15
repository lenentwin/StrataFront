package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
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

/**
 * Deterministic rainforest settlements strictly inside {@link BiomeKind#JUNGLE} (never {@link BiomeKind#BAMBOO_JUNGLE}):
 * №07 Jungle Crowns (canopy ring around a rooted 3x3 living jungle tree) and №08 Jungle Tiers (two-tier village with well).
 */
final class JungleSettlement {
    static final int GRID = 14;

    private JungleSettlement() {}

    enum Kind {
        CROWNS("stratafront_wgo:settlements/jungle_crowns", 13, 21, 31, -6, -15, 6, 15, 0, 8, 5),
        TIERS("stratafront_wgo:settlements/jungle_tiers", 16, 17, 30, -8, -15, 7, 14, 0, 0, -4);

        final String templateId;
        final int sx, sy, sz;
        final int minU, minV, maxU, maxV;
        final int bellU, bellY, bellV;

        Kind(String templateId, int sx, int sy, int sz, int minU, int minV, int maxU, int maxV,
             int bellU, int bellY, int bellV) {
            this.templateId = templateId;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.minU = minU;
            this.minV = minV;
            this.maxU = maxU;
            this.maxV = maxV;
            this.bellU = bellU;
            this.bellY = bellY;
            this.bellV = bellV;
        }
    }

    record Site(Kind kind, int ownerCx, int ownerCz, int x, int y, int z, int turn) {
        BlockPos offset(int u, int dy, int v) {
            return new BlockPos(x + LandmarkSite.rotX(u, v, turn), y + dy, z + LandmarkSite.rotZ(u, v, turn));
        }

        BoundingBox bounds() {
            return BoundingBox.fromCorners(
                offset(kind.minU, -1, kind.minV),
                offset(kind.maxU, kind.sy - 2, kind.maxV));
        }
    }

    static Site nearby(long seed, ChunkPos chunk, TerrainEngine terrain) {
        int gi = Math.floorDiv(chunk.x(), GRID);
        int gj = Math.floorDiv(chunk.z(), GRID);
        Random random = new Random(seed + gi * 341873128712L + gj * 132897987541L + 9472613L);
        int cx = gi * GRID + 1 + random.nextInt(GRID - 2);
        int cz = gj * GRID + 1 + random.nextInt(GRID - 2);
        int turn = random.nextInt(4);
        if (Math.abs(cx - chunk.x()) > 1 || Math.abs(cz - chunk.z()) > 1) return null;
        if (!SettlementLayouts.passesFrequency(terrain.settings().villageFrequency(), seed, cx, cz,
                SettlementLayouts.JUNGLE_SALT)) {
            return null;
        }
        Kind kind = ((gi + gj) & 1) == 0 ? Kind.CROWNS : Kind.TIERS;
        return findAt(kind, cx, cz, turn, terrain);
    }

    static Site findAtCell(long seed, int gi, int gj, TerrainEngine terrain) {
        Random random = new Random(seed + gi * 341873128712L + gj * 132897987541L + 9472613L);
        int cx = gi * GRID + 1 + random.nextInt(GRID - 2);
        int cz = gj * GRID + 1 + random.nextInt(GRID - 2);
        int turn = random.nextInt(4);
        if (!SettlementLayouts.passesFrequency(terrain.settings().villageFrequency(), seed, cx, cz,
                SettlementLayouts.JUNGLE_SALT)) {
            return null;
        }
        Kind kind = ((gi + gj) & 1) == 0 ? Kind.CROWNS : Kind.TIERS;
        return findAt(kind, cx, cz, turn, terrain);
    }

    static Site findAt(Kind kind, int cx, int cz, int turn, TerrainEngine terrain) {
        int x = cx * 16 + 8;
        int z = cz * 16 + 8;
        // Strict JUNGLE-only contract: never generate inside BAMBOO_JUNGLE or SPARSE_JUNGLE.
        if (terrain.surfaceBiome(x, z) != BiomeKind.JUNGLE) return null;
        for (int u : new int[]{kind.minU, 0, kind.maxU}) {
            for (int v : new int[]{kind.minV, 0, kind.maxV}) {
                int px = x + LandmarkSite.rotX(u, v, turn);
                int pz = z + LandmarkSite.rotZ(u, v, turn);
                if (terrain.surfaceBiome(px, pz) != BiomeKind.JUNGLE) return null;
            }
        }
        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        for (int u = kind.minU; u <= kind.maxU; u++) {
            for (int v = kind.minV; v <= kind.maxV; v++) {
                var col = terrain.sample(x + LandmarkSite.rotX(u, v, turn), z + LandmarkSite.rotZ(u, v, turn));
                if (col.waterLevel() > col.height() || col.height() <= TerrainEngine.SEA_LEVEL) return null;
                minH = Math.min(minH, col.height());
                maxH = Math.max(maxH, col.height());
                if (maxH - minH > 4) return null;
            }
        }
        return new Site(kind, cx, cz, x, maxH + 1, z, turn);
    }

    static boolean conflicts(Site site, List<BoundingBox> reserved) {
        BoundingBox bounds = site.bounds();
        for (var box : reserved) {
            if (box.intersects(bounds.minX() - 2, bounds.minZ() - 2, bounds.maxX() + 2, bounds.maxZ() + 2)) {
                return true;
            }
        }
        return false;
    }

    static boolean groundClearable(BlockState state) {
        return HillHome.clearable(state) || state.is(Blocks.VINE) || state.is(Blocks.BAMBOO)
            || state.is(Blocks.BAMBOO_SAPLING) || state.is(Blocks.MELON) || state.is(Blocks.COCOA);
    }

    static boolean clearable(BlockState state) {
        return groundClearable(state) || state.is(BlockTags.LEAVES);
    }

    static BoundingBox place(WorldGenRegion region, ChunkPos chunk, Site site, List<BoundingBox> reserved) {
        if (site == null || conflicts(site, reserved)) return null;
        if (!region.isInsideBuildHeight(site.y() - 6) || !region.isInsideBuildHeight(site.y() + site.kind().sy + 2)) {
            return null;
        }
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
        var plants = new ArrayList<BlockPos>();
        for (int u = site.kind().minU; u <= site.kind().maxU; u++) {
            for (int v = site.kind().minV; v <= site.kind().maxV; v++) {
                BlockPos foot = site.offset(u, 0, v);
                if (Math.abs((foot.getX() >> 4) - chunk.x()) > 1 || Math.abs((foot.getZ() >> 4) - chunk.z()) > 1) {
                    return null;
                }
                if (!region.ensureCanWrite(foot)) return null;
                for (int y = -4; y < site.kind().sy; y++) {
                    BlockPos pos = foot.above(y);
                    BlockState st = region.getBlockState(pos);
                    if (st.isAir()) continue;
                    if (y >= 0 ? clearable(st) : groundClearable(st)) plants.add(pos);
                }
            }
        }
        plants.sort((a, b) -> Integer.compare(b.getY(), a.getY()));
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (BlockPos pos : plants) {
            region.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
        }
        var random = RandomSource.create(region.getSeed() ^ origin.asLong());
        if (!template.get().placeInWorld(region, base, base, settings, random, flags)) {
            return null;
        }
        // Extend mossy footing columns straight down from every placed Y=-1 footing block to natural soil.
        BlockState footing = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        for (int u = site.kind().minU; u <= site.kind().maxU; u++) {
            for (int v = site.kind().minV; v <= site.kind().maxV; v++) {
                BlockPos baseBlock = site.offset(u, -1, v);
                if (!region.ensureCanWrite(baseBlock)) continue;
                BlockState atBase = region.getBlockState(baseBlock);
                if (atBase.isAir() || clearable(atBase) || !atBase.getFluidState().isEmpty()) continue;
                for (int dy = 2; dy <= 6; dy++) {
                    BlockPos below = site.offset(u, -dy, v);
                    if (!region.ensureCanWrite(below)) break;
                    BlockState st = region.getBlockState(below);
                    if (!st.isAir() && !clearable(st) && st.getFluidState().isEmpty()) break;
                    region.setBlock(below, footing, flags);
                }
            }
        }
        return bounds;
    }

    static void protectClearance(WorldGenRegion region, ChunkPos chunk, Site site) {
        if (Math.abs(site.ownerCx() - chunk.x()) > 1 || Math.abs(site.ownerCz() - chunk.z()) > 1) return;
        var owner = region.getChunk(site.ownerCx(), site.ownerCz(), ChunkStatus.TERRAIN, false);
        if (!(owner instanceof ProtoChunk) || owner instanceof ImposterProtoChunk) return;
        BlockPos bell = site.offset(site.kind().bellU, site.kind().bellY, site.kind().bellV);
        if (Math.abs((bell.getX() >> 4) - chunk.x()) > 1 || Math.abs((bell.getZ() >> 4) - chunk.z()) > 1) return;
        if (!region.getBlockState(bell).is(Blocks.BELL)) return;
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int u = site.kind().minU; u <= site.kind().maxU; u++) {
            for (int v = site.kind().minV; v <= site.kind().maxV; v++) {
                BlockPos basePos = site.offset(u, 0, v);
                int pcx = basePos.getX() >> 4, pcz = basePos.getZ() >> 4;
                if (Math.abs(pcx - chunk.x()) > 1 || Math.abs(pcz - chunk.z()) > 1) continue;
                var target = region.getChunk(pcx, pcz, ChunkStatus.TERRAIN, false);
                if (!(target instanceof ProtoChunk) || target instanceof ImposterProtoChunk) continue;
                for (int y = 4; y >= -4; y--) {
                    BlockPos pos = basePos.above(y);
                    if (!region.ensureCanWrite(pos)) continue;
                    BlockState st = region.getBlockState(pos);
                    if (!st.isAir() && groundClearable(st)) {
                        region.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
                    }
                }
            }
        }
    }
}
