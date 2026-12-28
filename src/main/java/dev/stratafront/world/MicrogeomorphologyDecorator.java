package dev.stratafront.world;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.clutter.GroundClutterBlock;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.Microgeomorphology;
import dev.stratafront.terrain.Microgeomorphology.DryStreamSite;
import dev.stratafront.terrain.Microgeomorphology.GullySite;
import dev.stratafront.terrain.Microgeomorphology.SpringSite;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.wetland.WetlandBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluids;

import static dev.stratafront.terrain.Microgeomorphology.*;

/**
 * Two-stage chunk integration for {@link Microgeomorphology}:
 * <ol>
 *   <li>{@link #applyTerrain}: runs during {@code ChunkStatus.NOISE} (before {@link StructureTerrainIntegration}
 *       and heightmap priming) to sculpt spring basins/rills/ponds, dry stream beds/puddles, and
 *       branching erosion gullies seamlessly within chunk bounds while respecting structures and caves.</li>
 *   <li>{@link #decorateSurface}: runs during {@code ChunkStatus.FEATURES} to place biome-matched shore
 *       vegetation, reeds, lily pads, spaced mossy boulders, and 3D pebbles on the final settled surface.</li>
 * </ol>
 */
public final class MicrogeomorphologyDecorator {
    /** V09 arid dry-wash surface accent: one-sided pale bank rim and expanding mouth alluvial fan. */
    public enum WashAccent { NONE, PALE_RIM, ALLUVIAL_FAN }

    private static final int STRUCTURE_MARGIN = 8;
    private static final int[][] DIR4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int WASH_CACHE_SIZE = 64;
    private static final int WASH_CACHE_MASK = WASH_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<WashGeometry> WASH_GEOM_CACHE =
        new AtomicReferenceArray<>(WASH_CACHE_SIZE);

    /** Lazy block-state holder so pure terrain helpers run without initializing Minecraft Blocks. */
    private static final class Palette {
        static final BlockState AIR = Blocks.AIR.defaultBlockState();
        static final BlockState STATIC_WATER = CaveLiquids.water();
        static final BlockState SLOPED_RILL_WATER = Fluids.WATER.getFlowing(7, false)
            .createLegacyBlock()
            .setValue(CaveLiquids.STATIC, true);

        static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
        static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
        static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
        static final BlockState ROOTED_DIRT = Blocks.ROOTED_DIRT.defaultBlockState();
        static final BlockState MUD = Blocks.MUD.defaultBlockState();
        static final BlockState PACKED_MUD = Blocks.PACKED_MUD.defaultBlockState();
        static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
        static final BlockState MOSS = Blocks.MOSS_BLOCK.defaultBlockState();
        static final BlockState MOSS_CARPET = Blocks.MOSS_CARPET.defaultBlockState();
        static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
        static final BlockState SAND = Blocks.SAND.defaultBlockState();
        static final BlockState RED_SAND = Blocks.RED_SAND.defaultBlockState();
        static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
        static final BlockState SMOOTH_SANDSTONE = Blocks.SMOOTH_SANDSTONE.defaultBlockState();
        static final BlockState RED_SANDSTONE = Blocks.RED_SANDSTONE.defaultBlockState();
        static final BlockState TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState();
        static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
        static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        static final BlockState MOSSY_COBBLE_SLAB = Blocks.MOSSY_COBBLESTONE_SLAB.defaultBlockState()
            .setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
        static final BlockState DIORITE = Blocks.DIORITE.defaultBlockState();
        static final BlockState GRANITE = Blocks.GRANITE.defaultBlockState();
        static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
    }

    private record WashGeometry(
        int cellX, int cellZ, long salt, int minX, int minZ, int width, int height,
        boolean valid,
        double meanX, double meanZ, double axisX, double axisZ,
        double sMin, double sMax, double span,
        double mouthX, double mouthZ, double mouthDirX, double mouthDirZ,
        double sideSign
    ) {
        static final WashGeometry EMPTY = new WashGeometry(
            0, 0, 0L, 0, 0, 0, 0, false,
            0, 0, 1, 0, 0, 0, 1,
            0, 0, 1, 0, 1
        );

        boolean matches(DryStreamSite site) {
            return cellX == site.cellX() && cellZ == site.cellZ() && salt == site.salt()
                && minX == site.minX() && minZ == site.minZ()
                && width == site.width() && height == site.height();
        }
    }

    private MicrogeomorphologyDecorator() {}

    /**
     * Pure deterministic V09 arid dry-wash accent helper using only the already-computed
     * {@link DryStreamSite} grid (zero new hydrology searches and zero Minecraft bootstrap).
     *
     * <p>On arid dry streams ({@link DryStreamSite#arid()}):
     * <ul>
     *   <li>Returns {@link WashAccent#ALLUVIAL_FAN} in discontinuous gravel/cobble pockets inside an
     *       expanding 3..8 block wide fan at the downstream exit mouth of the wash, breaking up the
     *       pale bank rim as the channel opens out.</li>
     *   <li>Returns {@link WashAccent#PALE_RIM} in a 1..3 block wide contrast rim strictly along
     *       one deterministic bank side (selected by {@link DryStreamSite#salt()}) on
     *       {@code DRY_BANK} / outer {@code DRY_BED_EDGE} cells.</li>
     * </ul>
     */
    public static WashAccent sampleWashAccent(DryStreamSite site, int wx, int wz, double redSediments) {
        if (site == null || !site.arid() || !site.contains(wx, wz)) {
            return WashAccent.NONE;
        }
        byte kind = site.kindAt(wx, wz);
        if (kind == DRY_PUDDLE_WATER || kind == DRY_PUDDLE_RIM) {
            return WashAccent.NONE;
        }

        WashGeometry geom = washGeometryFor(site);
        if (!geom.valid()) {
            return WashAccent.NONE;
        }

        // 1. Expanding alluvial gravel/cobble fan at the downstream exit mouth (width 3..8 blocks).
        double relX = wx - geom.mouthX();
        double relZ = wz - geom.mouthZ();
        double alongMouth = relX * geom.mouthDirX() + relZ * geom.mouthDirZ();
        double acrossMouth = relX * (-geom.mouthDirZ()) + relZ * geom.mouthDirX();
        if (alongMouth >= -5.5 && alongMouth <= 6.5) {
            double f = Math.clamp((alongMouth + 5.5) / 12.0, 0.0, 1.0);
            double fanHalfW = 1.5 + 2.5 * f; // 3.0..8.0 blocks total width across the expanding fan
            double edgeWobble = 0.55 * TerrainNoise.simplex(site.salt() + 941L, wx, wz, 6.5);
            if (Math.abs(acrossMouth) <= fanHalfW + edgeWobble
                && (kind != DRY_NONE || alongMouth >= -0.5)) {
                double fanPatch = TerrainNoise.simplex(site.salt() + 947L, wx, wz, 5.5)
                    + 0.28 * TerrainNoise.simplex(site.salt() + 953L, wx, wz, 2.8);
                double edgeNorm = Math.abs(acrossMouth) / Math.max(1.0, fanHalfW);
                double env = (1.0 - smoothRange(0.75, 1.05, f))
                    * (1.0 - smoothRange(0.68, 1.08, edgeNorm));
                double drive = fanPatch + 0.30 * env + 0.04 * Math.clamp(redSediments, 0.0, 1.0);
                if (drive > -0.04) {
                    return WashAccent.ALLUVIAL_FAN;
                }
                // Break the pale rim into discontinuous gaps at the mouth apron.
                if (alongMouth >= -2.5) {
                    return WashAccent.NONE;
                }
            }
        }

        // 2. One-sided pale bank rim (1..3 blocks wide) along DRY_BANK and outer DRY_BED_EDGE.
        if (kind != DRY_BANK && kind != DRY_BED_EDGE) {
            return WashAccent.NONE;
        }
        double s = (wx - geom.meanX()) * geom.axisX() + (wz - geom.meanZ()) * geom.axisZ();
        double u = Math.clamp((s - geom.sMin()) / geom.span(), 0.0, 1.0);
        if (u < 0.04 || alongMouth >= -2.5) {
            return WashAccent.NONE;
        }

        // Compute local channel center and local flow tangent in a [-5..5] window around (wx, wz).
        double cSumRx = 0.0, cSumRz = 0.0;
        int cCount = 0;
        double bSumRx = 0.0, bSumRz = 0.0;
        double bSumRx2 = 0.0, bSumRxRz = 0.0, bSumRz2 = 0.0;
        int bCount = 0;

        int lx0 = Math.max(0, wx - 5 - site.minX());
        int lx1 = Math.min(site.width() - 1, wx + 5 - site.minX());
        int lz0 = Math.max(0, wz - 5 - site.minZ());
        int lz1 = Math.min(site.height() - 1, wz + 5 - site.minZ());
        byte[] kinds = site.kind();
        int sw = site.width();
        int sMinX = site.minX();
        int sMinZ = site.minZ();

        for (int lz = lz0; lz <= lz1; lz++) {
            int row = lz * sw;
            int rz = (sMinZ + lz) - wz;
            for (int lx = lx0; lx <= lx1; lx++) {
                byte nk = kinds[row + lx];
                if (!isDryBedKind(nk)) continue;
                int rx = (sMinX + lx) - wx;
                if (rx * rx + rz * rz > 25) continue;
                bSumRx += rx;
                bSumRz += rz;
                bSumRx2 += rx * rx;
                bSumRxRz += rx * rz;
                bSumRz2 += rz * rz;
                bCount++;
                if (nk == DRY_BED_CENTER) {
                    cSumRx += rx;
                    cSumRz += rz;
                    cCount++;
                }
            }
        }
        if (bCount == 0) {
            return WashAccent.NONE;
        }

        double meanRx = cCount > 0 ? cSumRx / cCount : bSumRx / bCount;
        double meanRz = cCount > 0 ? cSumRz / cCount : bSumRz / bCount;

        double tanX = geom.axisX();
        double tanZ = geom.axisZ();
        if (bCount >= 4) {
            double bmRx = bSumRx / bCount;
            double bmRz = bSumRz / bCount;
            double cxx = bSumRx2 / bCount - bmRx * bmRx;
            double cxz = bSumRxRz / bCount - bmRx * bmRz;
            double czz = bSumRz2 / bCount - bmRz * bmRz;
            double diff = cxx - czz;
            if (Math.hypot(diff, 2.0 * cxz) > 0.35) {
                double lAng = 0.5 * Math.atan2(2.0 * cxz, diff);
                double lxDir = Math.cos(lAng);
                double lzDir = Math.sin(lAng);
                if (lxDir * geom.axisX() + lzDir * geom.axisZ() < 0.0) {
                    lxDir = -lxDir;
                    lzDir = -lzDir;
                }
                tanX = lxDir;
                tanZ = lzDir;
            }
        }

        // Right-bank outward normal; (-meanRx, -meanRz) points from local channel center to (wx, wz).
        double perpX = -tanZ;
        double perpZ = tanX;
        double signedSide = (-meanRx) * perpX + (-meanRz) * perpZ;
        double chosenDist = signedSide * geom.sideSign();
        if (chosenDist <= 0.40 || chosenDist > 3.60) {
            return WashAccent.NONE;
        }

        double rimNoise = TerrainNoise.simplex(site.salt() + 919L, wx, wz, 13.0)
            + 0.25 * TerrainNoise.simplex(site.salt() + 929L, wx, wz, 5.0);
        if (kind == DRY_BANK) {
            return rimNoise > -0.48 ? WashAccent.PALE_RIM : WashAccent.NONE;
        }
        // DRY_BED_EDGE: hug only the outer chosen-side edge without encroaching into the bed floor.
        return (chosenDist >= 1.15 && rimNoise > -0.25) ? WashAccent.PALE_RIM : WashAccent.NONE;
    }

    private static WashGeometry washGeometryFor(DryStreamSite site) {
        int slot = ((site.cellX() * 73856093) ^ (site.cellZ() * 19349663)) & WASH_CACHE_MASK;
        WashGeometry cached = WASH_GEOM_CACHE.get(slot);
        if (cached != null && cached.matches(site)) {
            return cached;
        }
        WashGeometry built = computeWashGeometry(site);
        WASH_GEOM_CACHE.set(slot, built);
        return built;
    }

    private static WashGeometry computeWashGeometry(DryStreamSite site) {
        int w = site.width();
        int h = site.height();
        int minX = site.minX();
        int minZ = site.minZ();
        byte[] kinds = site.kind();
        short[] surfY = site.surfaceY();

        double sumX = 0.0, sumZ = 0.0, sumY = 0.0;
        int count = 0;
        for (int lz = 0; lz < h; lz++) {
            int row = lz * w;
            int wz = minZ + lz;
            for (int lx = 0; lx < w; lx++) {
                if (!isDryBedKind(kinds[row + lx])) continue;
                short sy = surfY[row + lx];
                if (sy == NO_VALUE) continue;
                sumX += minX + lx;
                sumZ += wz;
                sumY += sy;
                count++;
            }
        }
        if (count < 4) return WashGeometry.EMPTY;
        double meanX = sumX / count;
        double meanZ = sumZ / count;
        double meanY = sumY / count;

        double sxx = 0.0, sxz = 0.0, szz = 0.0;
        for (int lz = 0; lz < h; lz++) {
            int row = lz * w;
            double dz = (minZ + lz) - meanZ;
            for (int lx = 0; lx < w; lx++) {
                if (!isDryBedKind(kinds[row + lx]) || surfY[row + lx] == NO_VALUE) continue;
                double dx = (minX + lx) - meanX;
                sxx += dx * dx;
                sxz += dx * dz;
                szz += dz * dz;
            }
        }
        double angle = 0.5 * Math.atan2(2.0 * sxz, sxx - szz);
        double axisX = Math.cos(angle);
        double axisZ = Math.sin(angle);

        // Orient principal flow axis strictly downhill (decreasing surfaceY along +axis).
        double elevCov = 0.0;
        for (int lz = 0; lz < h; lz++) {
            int row = lz * w;
            double dz = (minZ + lz) - meanZ;
            for (int lx = 0; lx < w; lx++) {
                if (!isDryBedKind(kinds[row + lx])) continue;
                short sy = surfY[row + lx];
                if (sy == NO_VALUE) continue;
                double dx = (minX + lx) - meanX;
                elevCov += (dx * axisX + dz * axisZ) * (sy - meanY);
            }
        }
        if (elevCov > 0.0 || (elevCov == 0.0 && (site.salt() & 4L) != 0L)) {
            axisX = -axisX;
            axisZ = -axisZ;
        }

        double sMin = Double.POSITIVE_INFINITY;
        double sMax = Double.NEGATIVE_INFINITY;
        for (int lz = 0; lz < h; lz++) {
            int row = lz * w;
            double dz = (minZ + lz) - meanZ;
            for (int lx = 0; lx < w; lx++) {
                if (!isDryBedKind(kinds[row + lx]) || surfY[row + lx] == NO_VALUE) continue;
                double dx = (minX + lx) - meanX;
                double s = dx * axisX + dz * axisZ;
                if (s < sMin) sMin = s;
                if (s > sMax) sMax = s;
            }
        }
        double span = Math.max(4.0, sMax - sMin);

        double mouthCut = sMax - Math.max(3.5, span * 0.14);
        double neckLo = sMax - Math.max(12.0, span * 0.34);
        double neckHi = sMax - Math.max(4.5, span * 0.16);
        double mSumX = 0.0, mSumZ = 0.0;
        int mCount = 0;
        double nSumX = 0.0, nSumZ = 0.0;
        int nCount = 0;
        for (int lz = 0; lz < h; lz++) {
            int row = lz * w;
            int wz = minZ + lz;
            double dz = wz - meanZ;
            for (int lx = 0; lx < w; lx++) {
                if (!isDryBedKind(kinds[row + lx]) || surfY[row + lx] == NO_VALUE) continue;
                int wx = minX + lx;
                double dx = wx - meanX;
                double s = dx * axisX + dz * axisZ;
                if (s >= mouthCut) {
                    mSumX += wx;
                    mSumZ += wz;
                    mCount++;
                }
                if (s >= neckLo && s <= neckHi) {
                    nSumX += wx;
                    nSumZ += wz;
                    nCount++;
                }
            }
        }
        double mouthX = mCount > 0 ? mSumX / mCount : meanX + axisX * sMax;
        double mouthZ = mCount > 0 ? mSumZ / mCount : meanZ + axisZ * sMax;
        double mouthDirX = axisX;
        double mouthDirZ = axisZ;
        if (nCount > 0) {
            double mdx = mouthX - (nSumX / nCount);
            double mdz = mouthZ - (nSumZ / nCount);
            double mlen = Math.hypot(mdx, mdz);
            if (mlen > 2.0) {
                mouthDirX = mdx / mlen;
                mouthDirZ = mdz / mlen;
            }
        }
        double sideSign = (site.salt() & 1L) == 0L ? 1.0 : -1.0;
        return new WashGeometry(
            site.cellX(), site.cellZ(), site.salt(), minX, minZ, w, h,
            true, meanX, meanZ, axisX, axisZ, sMin, sMax, span,
            mouthX, mouthZ, mouthDirX, mouthDirZ, sideSign
        );
    }

    private static boolean isDryBedKind(byte kind) {
        return kind == DRY_BED_CENTER || kind == DRY_BED_EDGE
            || kind == DRY_PUDDLE_WATER || kind == DRY_PUDDLE_RIM;
    }

    private static double smoothRange(double min, double max, double value) {
        double t = Math.clamp((value - min) / (max - min), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    // =========================================================================
    // STAGE 1: NOISE / TERRAIN CARVING & SEALED WATER BASINS
    // =========================================================================

    public static void applyTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                    StructureManager structures, long seed, int x0, int z0) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (!micro.enabled()) return;

        List<SpringSite> springs = micro.springsForChunk(x0, z0);
        List<DryStreamSite> dryStreams = micro.dryStreamsForChunk(x0, z0);
        List<GullySite> gullies = micro.gulliesForChunk(x0, z0);
        if (springs.isEmpty() && dryStreams.isEmpty() && gullies.isEmpty()) return;

        List<BoundingBox> structureBoxes = collectNoiseStructureBoxes(chunk, structures);
        boolean[] springMask = springs.isEmpty() ? null : new boolean[256];
        boolean[] dryMask = dryStreams.isEmpty() ? null : new boolean[256];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinY() + 4;
        int maxY = chunk.getMaxY() - 4;

        // Priority 1: Natural Springs (watertight head basin + outflow rill + terminal pond + banks)
        for (int i = 0; i < springs.size(); i++) {
            applySpringTerrain(chunk, terrain, columns, springs.get(i), structureBoxes, springMask, seed, x0, z0, minY, maxY, pos);
        }

        // Priority 2: Dry Streams & Ephemeral Washes (yields to spring water/banks)
        for (int i = 0; i < dryStreams.size(); i++) {
            applyDryStreamTerrain(chunk, terrain, columns, dryStreams.get(i), structureBoxes, springMask, dryMask, seed, x0, z0, minY, maxY, pos);
        }

        // Priority 3: Erosion Gullies (yields to springs and dry streams)
        for (int i = 0; i < gullies.size(); i++) {
            applyGullyTerrain(chunk, terrain, columns, gullies.get(i), structureBoxes, springMask, dryMask, seed, x0, z0, minY, maxY, pos);
        }
    }

    private static void applySpringTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                           SpringSite site, List<BoundingBox> structureBoxes, boolean[] springMask,
                                           long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            int lz = wz - z0;
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == SPRING_NONE) continue;
                int lx = wx - x0;
                int colIdx = lz * 16 + lx;
                boolean isWater = kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER;
                if (nearStructure(structureBoxes, wx, wz, isWater ? STRUCTURE_MARGIN + 2 : STRUCTURE_MARGIN)) continue;

                ColumnBlocks col = columns[colIdx];
                TerrainEngine.Column tc = col.terrainColumn();
                int natH = tc.height();
                if (natH <= minY + 2 || natH >= maxY - 2) continue;
                // Respect pre-existing rivers/lakes/oceans, mountain waterfalls, Natural Wonders & Yellowstone geothermal features
                if (tc.waterLevel() > natH || isWonderOrYellowstone(terrain, wx, wz)) continue;

                springMask[colIdx] = true;
                long h = TerrainNoise.hash(site.salt() ^ 0x19a4cL, wx, wz);
                double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 701L, wx, wz, 5.5);

                if (kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER) {
                    int wy = site.waterYAt(wx, wz);
                    int bedY = site.surfaceYAt(wx, wz);
                    if (wy == NO_VALUE || bedY == NO_VALUE || bedY <= minY + 1 || wy >= maxY) continue;

                    // Guarantee solid waterproof foundation under the water bed
                    int foundationFrom = Math.max(minY, bedY - 2);
                    for (int y = foundationFrom; y < bedY; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, col.rockAt(y), 0);
                        }
                    }

                    // Natural geology-matched bed sediment
                    BlockState bedBlock = springBedBlock(terrain, tc, col, wx, bedY, wz, kind, wy - bedY, patch, h);
                    chunk.setBlockState(pos.set(wx, bedY, wz), bedBlock, 0);

                    // Fill water column (gentle sloped surface block where rill steps down by 1 block)
                    boolean stepDown = kind == SPRING_RILL_WATER && hasLowerSiteWaterNeighbor(site, wx, wz, wy);
                    for (int y = bedY + 1; y <= wy; y++) {
                        BlockState waterState = (y == wy && stepDown) ? Palette.SLOPED_RILL_WATER : Palette.STATIC_WATER;
                        chunk.setBlockState(pos.set(wx, y, wz), waterState, 0);
                    }

                    // Clear air cleanly above the water surface
                    int clearTop = Math.min(maxY, Math.max(col.top() + 1, wy + 4));
                    for (int y = wy + 1; y <= clearTop; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (!cur.isAir()) {
                            chunk.setBlockState(pos, Palette.AIR, 0);
                        }
                    }
                } else if (kind == SPRING_ROCKY_NICHE) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                    BlockState top = patch > 0.56 ? Palette.MOSSY_COBBLE
                        : (patch > 0.30 ? col.rockAt(targetY) : ((h & 1L) == 0L ? Palette.MOSS : Palette.ANDESITE));
                    chunk.setBlockState(pos.set(wx, targetY, wz), top, 0);
                } else if (kind == SPRING_WET_BANK) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                    BlockState bankTop = springBankBlock(tc, patch, h);
                    chunk.setBlockState(pos.set(wx, targetY, wz), bankTop, 0);
                    if (targetY > natH) {
                        // Demote old buried grass below newly raised bank edge
                        if (natH >= minY && chunk.getBlockState(pos.set(wx, natH, wz)).is(Blocks.GRASS_BLOCK)) {
                            chunk.setBlockState(pos, Palette.DIRT, 0);
                        }
                    }
                } else if (kind == SPRING_MOIST_MARGIN) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    if (targetY > natH) {
                        ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                        chunk.setBlockState(pos.set(wx, targetY, wz), patch > 0.62 ? Palette.MOSS : Palette.GRASS, 0);
                    } else if (patch > 0.68 && isReplaceableSoil(chunk.getBlockState(pos.set(wx, natH, wz)))) {
                        chunk.setBlockState(pos, (h & 3L) == 0L ? Palette.ROOTED_DIRT : Palette.MOSS, 0);
                    }
                }
            }
        }
    }

    private static boolean isWonderOrYellowstone(TerrainEngine terrain, int wx, int wz) {
        return terrain.settings().isV4OrLater()
            && (terrain.wonderAt(wx, wz).present() || terrain.yellowstoneAt(wx, wz).present());
    }

    private static boolean hasLowerSiteWaterNeighbor(SpringSite site, int wx, int wz, int wy) {
        for (int[] d : DIR4) {
            short nw = site.waterYAt(wx + d[0], wz + d[1]);
            if (nw != NO_VALUE && nw < wy) return true;
        }
        return false;
    }

    private static void ensureSealedBank(ChunkAccess chunk, ColumnBlocks col, int wx, int wz,
                                         int natH, int targetY, int minY, BlockPos.MutableBlockPos pos) {
        int fillFrom = Math.max(minY, Math.min(natH - 2, targetY - 3));
        for (int y = fillFrom; y < targetY; y++) {
            BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
            if (cur.isAir() || !cur.getFluidState().isEmpty() || y > natH) {
                chunk.setBlockState(pos, targetY - y <= 2 ? Palette.DIRT : col.rockAt(y), 0);
            }
        }
    }

    private static BlockState springBedBlock(TerrainEngine terrain, TerrainEngine.Column tc, ColumnBlocks col,
                                             int wx, int bedY, int wz, byte kind, int depth, double patch, long h) {
        if (kind == SPRING_HEAD_WATER) {
            if (patch > 0.62) return Palette.MOSSY_COBBLE;
            if (patch > 0.34) return Palette.GRAVEL;
            return (h & 1L) == 0L ? col.rockAt(bedY) : Palette.SAND;
        }
        if (kind == SPRING_POND_WATER) {
            if (depth == 1 && patch > 0.58) return Palette.MUD;
            if (patch > 0.44) return Palette.CLAY;
            return (h & 3L) == 0L ? Palette.SAND : Palette.GRAVEL;
        }
        // Outflow rill bed: gravel, sand, and occasional mossy cobble/local stone
        if (patch > 0.68) return Palette.MOSSY_COBBLE;
        if (patch > 0.30) return Palette.GRAVEL;
        return (h & 3L) == 0L ? col.rockAt(bedY) : Palette.SAND;
    }

    private static BlockState springBankBlock(TerrainEngine.Column tc, double patch, long h) {
        if (tc.temperature() < -0.35) {
            if (patch > 0.66) return Palette.MOSS;
            if (patch > 0.38) return Palette.ROOTED_DIRT;
            return (h & 3L) == 0L ? Palette.MOSSY_COBBLE : Palette.GRASS;
        }
        if (patch > 0.72) return Palette.MUD;
        if (patch > 0.46) return Palette.MOSS;
        if (patch > 0.26) return Palette.ROOTED_DIRT;
        return (h & 7L) == 0L ? Palette.MOSSY_COBBLE : Palette.GRASS;
    }

    private static void applyDryStreamTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                              DryStreamSite site, List<BoundingBox> structureBoxes,
                                              boolean[] springMask, boolean[] dryMask,
                                              long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());
        boolean aridWashTraces = terrain.settings().waterWindTracesEnabled() && site.arid();

        for (int wz = startZ; wz <= endZ; wz++) {
            int lz = wz - z0;
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                int lx = wx - x0;
                int colIdx = lz * 16 + lx;
                if (kind == DRY_NONE) {
                    if (!aridWashTraces) continue;
                    if (springMask != null && springMask[colIdx]) continue;
                    if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;
                    ColumnBlocks col = columns[colIdx];
                    TerrainEngine.Column tc = col.terrainColumn();
                    int natH = tc.height();
                    if (natH <= minY + 4 || natH >= maxY - 2 || tc.waterLevel() > natH
                        || tc.river() || tc.lake() || tc.slope() > 0.26 || isWonderOrYellowstone(terrain, wx, wz)) continue;
                    if (sampleWashAccent(site, wx, wz, tc.redSediments()) != WashAccent.ALLUVIAL_FAN) continue;
                    BlockState curTop = chunk.getBlockState(pos.set(wx, natH, wz));
                    if (curTop.isAir() || !curTop.getFluidState().isEmpty() || !isAridWashReplaceable(curTop)) continue;
                    long h = TerrainNoise.hash(site.salt() ^ 0x5d17eL, wx, wz);
                    double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 733L, wx, wz, 6.5);
                    ensureSolidAridFoundation(chunk, tc, wx, natH - 1, wz, minY, pos);
                    chunk.setBlockState(pos.set(wx, natH, wz), washAlluvialFanBlock(tc, patch, h), 0);
                    dryMask[colIdx] = true;
                    continue;
                }
                if (springMask != null && springMask[colIdx]) continue;
                boolean isPuddle = kind == DRY_PUDDLE_WATER;
                if (nearStructure(structureBoxes, wx, wz, isPuddle ? STRUCTURE_MARGIN + 2 : STRUCTURE_MARGIN)) continue;

                ColumnBlocks col = columns[colIdx];
                TerrainEngine.Column tc = col.terrainColumn();
                int natH = tc.height();
                if (natH <= minY + 4 || natH >= maxY - 2 || tc.waterLevel() > natH || isWonderOrYellowstone(terrain, wx, wz)) continue;

                dryMask[colIdx] = true;
                long h = TerrainNoise.hash(site.salt() ^ 0x5d17eL, wx, wz);
                double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 733L, wx, wz, 6.5);

                if (kind == DRY_PUDDLE_WATER) {
                    int wy = site.puddleWaterAt(wx, wz);
                    int bedY = site.surfaceYAt(wx, wz);
                    if (wy == NO_VALUE || bedY == NO_VALUE || bedY <= minY + 1 || wy >= maxY) continue;
                    // Waterproof base under puddle
                    for (int y = Math.max(minY, bedY - 2); y < bedY; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, col.rockAt(y), 0);
                        }
                    }
                    BlockState puddleBed = patch > 0.52 ? Palette.MUD : (patch > 0.25 ? Palette.CLAY : Palette.GRAVEL);
                    chunk.setBlockState(pos.set(wx, bedY, wz), puddleBed, 0);
                    chunk.setBlockState(pos.set(wx, wy, wz), Palette.STATIC_WATER, 0);
                    int clearTop = Math.min(maxY, Math.max(natH, wy) + 1);
                    for (int y = wy + 1; y <= clearTop; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (!cur.isAir()) chunk.setBlockState(pos, Palette.AIR, 0);
                    }
                } else if (kind == DRY_PUDDLE_RIM) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    if (targetY < natH) {
                        for (int y = targetY + 1; y <= natH; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR, 0);
                        }
                    } else if (targetY > natH) {
                        ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                    }
                    chunk.setBlockState(pos.set(wx, targetY, wz), patch > 0.45 ? Palette.MUD : Palette.PACKED_MUD, 0);
                } else if (kind == DRY_BED_CENTER || kind == DRY_BED_EDGE) {
                    int cut = site.cutAt(wx, wz);
                    int newY = Math.max(minY + 2, natH - cut);
                    for (int y = newY + 1; y <= natH; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, Palette.AIR, 0);
                        }
                    }
                    WashAccent accent = aridWashTraces ? sampleWashAccent(site, wx, wz, tc.redSediments()) : WashAccent.NONE;
                    BlockState bedMat;
                    if (accent == WashAccent.ALLUVIAL_FAN) {
                        bedMat = washAlluvialFanBlock(tc, patch, h);
                    } else if (accent == WashAccent.PALE_RIM && kind == DRY_BED_EDGE) {
                        bedMat = washPaleRimBlock(tc, patch, h);
                    } else {
                        bedMat = dryStreamBedBlock(terrain, tc, col, wx, newY, wz, site.arid(), kind == DRY_BED_CENTER, patch, h);
                    }
                    chunk.setBlockState(pos.set(wx, newY, wz), bedMat, 0);
                    if (aridWashTraces && (accent == WashAccent.ALLUVIAL_FAN
                        || bedMat.is(Blocks.GRAVEL) || bedMat.is(Blocks.SAND) || bedMat.is(Blocks.RED_SAND))) {
                        ensureSolidAridFoundation(chunk, tc, wx, newY - 1, wz, minY, pos);
                    } else if (newY - 1 >= minY) {
                        BlockState belowCur = chunk.getBlockState(pos.set(wx, newY - 1, wz));
                        if (!belowCur.isAir() && belowCur.getFluidState().isEmpty()) {
                            BlockState under = bedMat.is(Blocks.SAND) ? Palette.SANDSTONE
                                : (bedMat.is(Blocks.RED_SAND) ? Palette.RED_SANDSTONE : col.subsoilBlock());
                            if (belowCur.is(Blocks.GRASS_BLOCK) || belowCur.is(Blocks.DIRT)) {
                                chunk.setBlockState(pos, under, 0);
                            }
                        }
                    }
                } else if (kind == DRY_BANK) {
                    if (aridWashTraces) {
                        WashAccent accent = sampleWashAccent(site, wx, wz, tc.redSediments());
                        if (accent != WashAccent.NONE) {
                            BlockState curTop = chunk.getBlockState(pos.set(wx, natH, wz));
                            if (isAridWashReplaceable(curTop)) {
                                if (accent == WashAccent.ALLUVIAL_FAN) {
                                    ensureSolidAridFoundation(chunk, tc, wx, natH - 1, wz, minY, pos);
                                    chunk.setBlockState(pos.set(wx, natH, wz), washAlluvialFanBlock(tc, patch, h), 0);
                                } else {
                                    chunk.setBlockState(pos.set(wx, natH, wz), washPaleRimBlock(tc, patch, h), 0);
                                }
                            }
                            continue;
                        }
                    }
                    if (patch > 0.62 && isReplaceableSoil(chunk.getBlockState(pos.set(wx, natH, wz)))) {
                        BlockState bankMat = site.arid()
                            ? (tc.redSediments() > 0.5 ? Palette.PACKED_MUD : ((h & 1L) == 0L ? Palette.COARSE_DIRT : Palette.SAND))
                            : ((h & 3L) == 0L ? Palette.GRAVEL : Palette.COARSE_DIRT);
                        chunk.setBlockState(pos, bankMat, 0);
                    }
                }
            }
        }
    }

    private static BlockState washPaleRimBlock(TerrainEngine.Column tc, double patch, long h) {
        boolean red = tc.redSediments() > 0.5 || tc.biome() == BiomeKind.BRYCE_HOODOOS
            || tc.biome() == BiomeKind.BADLANDS || tc.biome() == BiomeKind.WOODED_BADLANDS;
        if (red) {
            if (patch > 0.42) return Palette.SMOOTH_SANDSTONE;
            return (h & 2L) == 0L ? Palette.SANDSTONE : Palette.TERRACOTTA;
        }
        return patch > 0.36 ? Palette.SMOOTH_SANDSTONE : Palette.SANDSTONE;
    }

    private static BlockState washAlluvialFanBlock(TerrainEngine.Column tc, double patch, long h) {
        if (patch > 0.54) return Palette.GRAVEL;
        if (patch > 0.28) return (h & 1L) == 0L ? Palette.COBBLESTONE : Palette.GRAVEL;
        return (h & 2L) == 0L ? Palette.COARSE_DIRT : Palette.COBBLESTONE;
    }

    private static void ensureSolidAridFoundation(ChunkAccess chunk, TerrainEngine.Column tc,
                                                  int wx, int belowY, int wz, int minY,
                                                  BlockPos.MutableBlockPos pos) {
        if (belowY < minY) return;
        BlockState below = chunk.getBlockState(pos.set(wx, belowY, wz));
        if (below.isAir() || !below.getFluidState().isEmpty()
            || below.is(Blocks.SAND) || below.is(Blocks.RED_SAND) || below.is(Blocks.GRAVEL)
            || below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.DIRT)) {
            BlockState seal = (tc.redSediments() > 0.5
                || tc.biome() == BiomeKind.BRYCE_HOODOOS
                || tc.biome() == BiomeKind.BADLANDS
                || tc.biome() == BiomeKind.WOODED_BADLANDS)
                ? Palette.RED_SANDSTONE : Palette.SANDSTONE;
            chunk.setBlockState(pos, seal, 0);
        }
    }

    private static BlockState dryStreamBedBlock(TerrainEngine terrain, TerrainEngine.Column tc, ColumnBlocks col,
                                                int wx, int y, int wz, boolean arid, boolean center, double patch, long h) {
        BiomeKind b = tc.biome();
        if (b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.BRYCE_HOODOOS) {
            if (center && patch > 0.62) return Palette.PACKED_MUD;
            if (patch > 0.36) return Palette.RED_SAND;
            return (h & 3L) == 0L ? Palette.TERRACOTTA : Palette.GRAVEL;
        }
        if (b == BiomeKind.DESERT) {
            if (center && patch > 0.66) return Palette.PACKED_MUD;
            if (patch > 0.38) return Palette.SAND;
            return (h & 2L) == 0L ? Palette.GRAVEL : Palette.SANDSTONE;
        }
        if (b == BiomeKind.SAVANNA || arid) {
            if (center && patch > 0.60) return Palette.GRAVEL;
            if (patch > 0.36) return Palette.PACKED_MUD;
            return (h & 1L) == 0L ? Palette.COARSE_DIRT : Palette.SAND;
        }
        // Temperate dry stream bed matching regional geological province
        TerrainEngine.GeologicalProvince prov = terrain.geologicalProvinceAt(wx, wz);
        if (center) {
            if (patch > 0.52) return Palette.GRAVEL;
            if (patch > 0.26) {
                return switch (prov) {
                    case BASALT_SHIELD, SLATE_HIGHLANDS -> (h & 1L) == 0L ? Palette.TUFF : Palette.ANDESITE;
                    case DOLOMITE_LIMESTONE -> (h & 1L) == 0L ? Palette.DIORITE : Palette.COBBLESTONE;
                    case RED_OROGEN -> (h & 1L) == 0L ? Palette.GRANITE : Palette.PACKED_MUD;
                    case ALPINE_GRANITE -> (h & 1L) == 0L ? Palette.COBBLESTONE : Palette.ANDESITE;
                };
            }
            return (h & 1L) == 0L ? Palette.SAND : Palette.COARSE_DIRT;
        }
        // Edge of dry stream bed
        if (patch > 0.58) return Palette.GRAVEL;
        if (patch > 0.28) return Palette.COARSE_DIRT;
        return (h & 3L) == 0L ? col.rockAt(y) : Palette.ROOTED_DIRT;
    }

    private static void applyGullyTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                          GullySite site, List<BoundingBox> structureBoxes,
                                          boolean[] springMask, boolean[] dryMask,
                                          long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            int lz = wz - z0;
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == GULLY_NONE) continue;
                int lx = wx - x0;
                int colIdx = lz * 16 + lx;
                if (springMask != null && springMask[colIdx]) continue;
                if (dryMask != null && dryMask[colIdx]) continue;
                if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;

                ColumnBlocks col = columns[colIdx];
                TerrainEngine.Column tc = col.terrainColumn();
                int natH = tc.height();
                if (natH <= minY + 4 || natH >= maxY - 2 || tc.waterLevel() > natH || isWonderOrYellowstone(terrain, wx, wz)) continue;

                long h = TerrainNoise.hash(site.salt() ^ 0x3f2a9L, wx, wz);
                double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 761L, wx, wz, 5.0);

                if (kind == GULLY_RIM) {
                    if (patch > 0.64 && isReplaceableSoil(chunk.getBlockState(pos.set(wx, natH, wz)))) {
                        chunk.setBlockState(pos, (h & 1L) == 0L ? Palette.COARSE_DIRT : Palette.ROOTED_DIRT, 0);
                    }
                    continue;
                }

                int cut = site.cutAt(wx, wz);
                if (cut <= 0) continue;
                int newY = Math.max(minY + 2, natH - cut);
                for (int y = newY + 1; y <= natH; y++) {
                    BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                    if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                        chunk.setBlockState(pos, Palette.AIR, 0);
                    }
                }

                BlockState exposed = gullySurfaceBlock(tc, col, newY, cut, kind == GULLY_CORE, patch, h);
                chunk.setBlockState(pos.set(wx, newY, wz), exposed, 0);
            }
        }
    }

    private static BlockState gullySurfaceBlock(TerrainEngine.Column tc, ColumnBlocks col, int y,
                                                int cut, boolean core, double patch, long h) {
        BiomeKind b = tc.biome();
        if (b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS) {
            if (cut >= 2 || (core && patch > 0.45)) return (h & 1L) == 0L ? Palette.TERRACOTTA : Palette.PACKED_MUD;
            return patch > 0.5 ? Palette.RED_SAND : Palette.COARSE_DIRT;
        }
        if (b == BiomeKind.SAVANNA) {
            if (cut >= 2 && patch > 0.42) return col.rockAt(y);
            return patch > 0.55 ? Palette.GRAVEL : (patch > 0.25 ? Palette.COARSE_DIRT : Palette.PACKED_MUD);
        }
        // Natural soil -> gravel -> local bedrock exposure as runoff cuts deeper
        if (cut >= 2 && (patch > 0.42 || tc.weatheredSlope() > 0.26)) {
            return patch > 0.68 ? col.rockAt(y) : ((h & 2L) == 0L ? Palette.GRAVEL : Palette.COBBLESTONE);
        }
        if (core && patch > 0.55) return Palette.GRAVEL;
        return (h & 1L) == 0L ? Palette.COARSE_DIRT : Palette.ROOTED_DIRT;
    }

    // =========================================================================
    // STAGE 2: FEATURES / SURFACE FLORA, MOSSY BOULDERS & PEBBLES
    // =========================================================================

    public static void decorateSurface(ChunkAccess chunk, TerrainEngine terrain, long seed,
                                       List<BoundingBox> structureBoxes) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (!micro.enabled()) return;

        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        List<SpringSite> springs = micro.springsForChunk(x0, z0);
        List<DryStreamSite> dryStreams = micro.dryStreamsForChunk(x0, z0);
        List<GullySite> gullies = micro.gulliesForChunk(x0, z0);
        if (springs.isEmpty() && dryStreams.isEmpty() && gullies.isEmpty()) return;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinY() + 3;
        int maxY = chunk.getMaxY() - 4;

        for (int i = 0; i < springs.size(); i++) {
            decorateSpringSurface(chunk, terrain, springs.get(i), structureBoxes, seed, x0, z0, minY, maxY, pos);
        }
        for (int i = 0; i < dryStreams.size(); i++) {
            decorateDryStreamSurface(chunk, terrain, dryStreams.get(i), structureBoxes, seed, x0, z0, minY, maxY, pos);
        }
        for (int i = 0; i < gullies.size(); i++) {
            decorateGullySurface(chunk, terrain, gullies.get(i), structureBoxes, seed, x0, z0, minY, maxY, pos);
        }
    }

    private static void decorateSpringSurface(ChunkAccess chunk, TerrainEngine terrain, SpringSite site,
                                              List<BoundingBox> structureBoxes, long seed, int x0, int z0,
                                              int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == SPRING_NONE) continue;
                boolean isWater = kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER;
                if (nearStructure(structureBoxes, wx, wz, isWater ? STRUCTURE_MARGIN + 2 : STRUCTURE_MARGIN)) continue;
                if (isWonderOrYellowstone(terrain, wx, wz)) continue;

                byte acc = site.accentAt(wx, wz);
                long h = TerrainNoise.hash(site.salt() ^ 0x82b1dL, wx, wz);
                TerrainEngine.Column col = terrain.sample(wx, wz);

                if (kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER) {
                    int wy = site.waterYAt(wx, wz);
                    int bedY = site.surfaceYAt(wx, wz);
                    if (wy == NO_VALUE || bedY == NO_VALUE || wy >= maxY - 3) continue;
                    BlockState waterAtTop = chunk.getBlockState(pos.set(wx, wy, wz));
                    if (!waterAtTop.is(Blocks.WATER)) continue;

                    if (acc == ACCENT_RIVER_PEBBLES_WET && wy - bedY == 1) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 1)) * 3.5);
                        chunk.setBlockState(pos.set(wx, wy, wz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, true), 0);
                    } else if (acc == ACCENT_REED && wy - bedY == 1 && waterAtTop == Palette.STATIC_WATER) {
                        int age = 1 + (int) ((h >>> 4) & 1L); // 2 or 3 blocks tall
                        if (canPlaceAirColumn(chunk, wx, wy + 1, wz, age, pos)) {
                            Block plant = (h & 3L) == 0L ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                            int style = WetlandBlocks.reedStyle(wx, wz);
                            int count = 1 + (int) ((h >>> 8) & 1L);
                            for (int dy = 0; dy <= age; dy++) {
                                chunk.setBlockState(pos.set(wx, wy + dy, wz),
                                    WetlandBlocks.reedSegment(plant, age, dy, count, style), 0);
                            }
                        }
                    } else if (acc == ACCENT_LILY_PAD && waterAtTop == Palette.STATIC_WATER) {
                        if (chunk.getBlockState(pos.set(wx, wy + 1, wz)).isAir()) {
                            BlockState lily = (h & 3L) == 0L
                                ? WetlandBlocks.BLOOMING_LILY_PAD.defaultBlockState()
                                : Blocks.LILY_PAD.defaultBlockState();
                            chunk.setBlockState(pos, lily, 0);
                        }
                    }
                    continue;
                }

                // Dry shore / rocky niche / moist margin
                int expectedY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : col.height();
                int groundY = findSolidSurfaceNear(chunk, wx, expectedY, wz, minY, maxY, pos);
                if (groundY < minY || groundY >= maxY - 2) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, groundY, wz));
                BlockState above = chunk.getBlockState(pos.set(wx, groundY + 1, wz));
                if (!above.isAir() && !isSoftPlant(above)) continue;

                // Spaced mossy boulders & mossy pebbles (deliberately sparse per user's instruction)
                if (acc == ACCENT_MOSSY_BOULDER_SMALL || acc == ACCENT_MOSSY_BOULDER_TALL) {
                    if (site.hasWillow() && Math.abs(wx - site.willowX()) <= 2 && Math.abs(wz - site.willowZ()) <= 2) {
                        continue;
                    }
                    BlockState boulderMat = (h & 3L) == 0L ? Palette.ANDESITE : Palette.MOSSY_COBBLE;
                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), boulderMat, 0);
                    if (acc == ACCENT_MOSSY_BOULDER_TALL && groundY + 2 < maxY
                        && chunk.getBlockState(pos.set(wx, groundY + 2, wz)).isAir()) {
                        chunk.setBlockState(pos, (h & 1L) == 0L ? Palette.MOSSY_COBBLE_SLAB : Palette.MOSS_CARPET, 0);
                    } else if ((h & 1L) == 0L && groundY + 2 < maxY
                        && chunk.getBlockState(pos.set(wx, groundY + 2, wz)).isAir()) {
                        chunk.setBlockState(pos, Palette.MOSS_CARPET, 0);
                    }
                    continue;
                }
                if (acc == ACCENT_MOSSY_PEBBLES) {
                    if (above.isAir() || isSoftPlant(above)) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 7)) * 3.5);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, false), 0);
                    }
                    continue;
                }

                // Biome-matched moist bank flora (clean & light, never overgrown clutter)
                if (!above.isAir()) continue;
                if (!isSoilForFlora(ground)) continue;
                double roll = TerrainNoise.unit(TerrainNoise.mix(h + 19));
                double vegRate = kind == SPRING_WET_BANK ? 0.28 : 0.16;
                if (roll >= vegRate) continue;

                BlockState flora = pickSpringFlora(col, ground, h);
                if (flora != null) {
                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), flora, 0);
                }
            }
        }
    }

    private static BlockState pickSpringFlora(TerrainEngine.Column col, BlockState ground, long h) {
        double r = TerrainNoise.unit(TerrainNoise.mix(h + 41));
        BiomeKind b = col.biome();
        if (b == BiomeKind.TAIGA || b == BiomeKind.OLD_GROWTH_PINE_TAIGA || b == BiomeKind.GROVE
            || b == BiomeKind.SHIELD || b == BiomeKind.LARCH_WOODLAND) {
            if (r < 0.45) return Blocks.FERN.defaultBlockState();
            if (r < 0.68) return Palette.MOSS_CARPET;
            if (r < 0.78 && ground.is(Blocks.GRASS_BLOCK)) return Blocks.SWEET_BERRY_BUSH.defaultBlockState();
            return Blocks.SHORT_GRASS.defaultBlockState();
        }
        if (b == BiomeKind.DARK_FOREST || b == BiomeKind.ALDER_CARR || b == BiomeKind.SWAMP) {
            if (r < 0.42) return Blocks.FERN.defaultBlockState();
            if (r < 0.65) return Palette.MOSS_CARPET;
            if (r < 0.74) return Blocks.BROWN_MUSHROOM.defaultBlockState();
            if (r < 0.84 && col.temperature() > 0.0) return Blocks.FIREFLY_BUSH.defaultBlockState();
            return Blocks.SHORT_GRASS.defaultBlockState();
        }
        if (b == BiomeKind.JUNGLE || b == BiomeKind.BAMBOO_JUNGLE) {
            if (r < 0.55) return Blocks.FERN.defaultBlockState();
            if (r < 0.80) return Palette.MOSS_CARPET;
            return Blocks.SHORT_GRASS.defaultBlockState();
        }
        // Temperate forest, meadow, plains, cherry grove, yosemite
        if (r < 0.36) return Blocks.FERN.defaultBlockState();
        if (r < 0.56) return Blocks.SHORT_GRASS.defaultBlockState();
        if (r < 0.74) return Palette.MOSS_CARPET;
        if (r < 0.86 && ground.is(Blocks.GRASS_BLOCK)) {
            return (h & 1L) == 0L ? Blocks.LILY_OF_THE_VALLEY.defaultBlockState() : Blocks.BLUE_ORCHID.defaultBlockState();
        }
        if (r < 0.92 && col.temperature() > 0.05) return Blocks.FIREFLY_BUSH.defaultBlockState();
        return Blocks.SHORT_GRASS.defaultBlockState();
    }

    private static void decorateDryStreamSurface(ChunkAccess chunk, TerrainEngine terrain, DryStreamSite site,
                                                 List<BoundingBox> structureBoxes, long seed, int x0, int z0,
                                                 int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == DRY_NONE || kind == DRY_PUDDLE_WATER) continue;
                if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;
                if (isWonderOrYellowstone(terrain, wx, wz)) continue;

                TerrainEngine.Column col = terrain.sample(wx, wz);
                int expectedY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : col.height();
                int groundY = findSolidSurfaceNear(chunk, wx, expectedY, wz, minY, maxY, pos);
                if (groundY < minY || groundY >= maxY - 2) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, groundY, wz));
                BlockState above = chunk.getBlockState(pos.set(wx, groundY + 1, wz));
                if (!above.isAir()) continue;

                long h = TerrainNoise.hash(site.salt() ^ 0x93f2aL, wx, wz);
                double roll = TerrainNoise.unit(h);
                double clump = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 811L, wx, wz, 7.5);

                if (kind == DRY_BED_CENTER || kind == DRY_BED_EDGE) {
                    // Sparse geology-matched stream stones & flood-washed twigs on dry bed
                    if (clump > 0.45 && roll < 0.095) {
                        GroundClutterBlock pebble = dryPebbleFor(terrain, col, wx, wz, site.arid());
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 5)) * 4.5);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), pebble.withCount(cnt, false), 0);
                    } else if (kind == DRY_BED_EDGE && clump > 0.60 && roll >= 0.095 && roll < 0.145) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 9)) * 2.5);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false), 0);
                    }
                } else if (kind == DRY_PUDDLE_RIM) {
                    if (roll < 0.34 && (ground.is(Blocks.MUD) || ground.is(Blocks.PACKED_MUD) || isSoilForFlora(ground))) {
                        boolean useDesertDry = isTrueDesertOrAridRegion(terrain, seed, wx, wz, col, site.arid());
                        BlockState flora = useDesertDry
                            ? (roll < 0.18 ? Blocks.SHORT_DRY_GRASS.defaultBlockState() : Blocks.DEAD_BUSH.defaultBlockState())
                            : (roll < 0.22 ? Blocks.SHORT_GRASS.defaultBlockState() : Blocks.FERN.defaultBlockState());
                        if (canHostPlant(ground, flora)) {
                            chunk.setBlockState(pos.set(wx, groundY + 1, wz), flora, 0);
                        }
                    }
                } else if (kind == DRY_BANK) {
                    // Uneven, clumped bankside vegetation along the dry wash
                    if (clump < 0.52) continue;
                    if (roll < 0.22) {
                        boolean useDesertDry = isTrueDesertOrAridRegion(terrain, seed, wx, wz, col, site.arid());
                        boolean regionalNonDesert = terrain.settings().regionalIdentityEnabled() && !useDesertDry;
                        BlockState flora = pickDryBankFlora(col, ground, useDesertDry, regionalNonDesert, h);
                        if (flora != null && canHostPlant(ground, flora)) {
                            if (flora.is(Blocks.TALL_GRASS)) {
                                if (canHostTallGrass(ground) && groundY + 2 < maxY
                                    && chunk.getBlockState(pos.set(wx, groundY + 2, wz)).isAir()) {
                                    chunk.setBlockState(
                                        pos.set(wx, groundY + 1, wz),
                                        flora.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER),
                                        0
                                    );
                                    chunk.setBlockState(
                                        pos.set(wx, groundY + 2, wz),
                                        flora.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
                                        0
                                    );
                                } else {
                                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), Blocks.SHORT_GRASS.defaultBlockState(), 0);
                                }
                            } else {
                                chunk.setBlockState(pos.set(wx, groundY + 1, wz), flora, 0);
                            }
                        }
                    } else if (roll < 0.265) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 15)) * 2.4);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false), 0);
                    }
                }
            }
        }
    }

    private static BlockState pickDryBankFlora(
        TerrainEngine.Column col, BlockState ground, boolean useDesertDry, boolean regionalNonDesert, long h
    ) {
        double r = TerrainNoise.unit(TerrainNoise.mix(h + 23));
        if (useDesertDry) {
            if (r < 0.52) return Blocks.SHORT_DRY_GRASS.defaultBlockState();
            if (r < 0.78) return Blocks.TALL_DRY_GRASS.defaultBlockState();
            return Blocks.DEAD_BUSH.defaultBlockState();
        }
        if (regionalNonDesert) {
            if (r < 0.48) return Blocks.SHORT_GRASS.defaultBlockState();
            if (r < 0.76) return Blocks.TALL_GRASS.defaultBlockState();
            if (r < 0.90) return Blocks.FERN.defaultBlockState();
            return Blocks.BUSH.defaultBlockState();
        }
        if (r < 0.42) return Blocks.SHORT_DRY_GRASS.defaultBlockState();
        if (r < 0.74) return Blocks.SHORT_GRASS.defaultBlockState();
        if (r < 0.90) return Blocks.FERN.defaultBlockState();
        return Blocks.BUSH.defaultBlockState();
    }

    private static void decorateGullySurface(ChunkAccess chunk, TerrainEngine terrain, GullySite site,
                                             List<BoundingBox> structureBoxes, long seed, int x0, int z0,
                                             int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == GULLY_NONE) continue;
                if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;
                if (isWonderOrYellowstone(terrain, wx, wz)) continue;

                TerrainEngine.Column col = terrain.sample(wx, wz);
                int expectedY = col.height() - site.cutAt(wx, wz);
                int groundY = findSolidSurfaceNear(chunk, wx, expectedY, wz, minY, maxY, pos);
                if (groundY < minY || groundY >= maxY - 2) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, groundY, wz));
                BlockState above = chunk.getBlockState(pos.set(wx, groundY + 1, wz));
                if (!above.isAir()) continue;

                long h = TerrainNoise.hash(site.salt() ^ 0x41c7bL, wx, wz);
                double roll = TerrainNoise.unit(h);
                if (kind == GULLY_CORE || kind == GULLY_BANK) {
                    if (roll < 0.085) {
                        boolean arid = col.biome() == BiomeKind.BADLANDS || col.biome() == BiomeKind.WOODED_BADLANDS
                            || col.biome() == BiomeKind.SAVANNA;
                        GroundClutterBlock pebble = dryPebbleFor(terrain, col, wx, wz, arid);
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 11)) * 3.8);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), pebble.withCount(cnt, false), 0);
                    }
                } else if (kind == GULLY_RIM && roll < 0.09 && isSoilForFlora(ground)) {
                    boolean desertRim = isTrueDesertOrAridRegion(
                        terrain, seed, wx, wz, col,
                        col.biome() == BiomeKind.DESERT || col.biome() == BiomeKind.BADLANDS
                            || col.biome() == BiomeKind.WOODED_BADLANDS || col.biome() == BiomeKind.BRYCE_HOODOOS
                            || col.biome() == BiomeKind.SAVANNA
                    );
                    BlockState rimFlora = (h & 1L) == 0L
                        ? (desertRim ? Blocks.SHORT_DRY_GRASS : Blocks.SHORT_GRASS).defaultBlockState()
                        : ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) ((h >>> 4) & 1L), false);
                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), rimFlora, 0);
                }
            }
        }
    }

    // =========================================================================
    // SHARED HELPERS
    // =========================================================================

    private static GroundClutterBlock dryPebbleFor(TerrainEngine terrain, TerrainEngine.Column col,
                                                   int wx, int wz, boolean arid) {
        if (arid || col.biome() == BiomeKind.DESERT || col.biome() == BiomeKind.BADLANDS
            || col.biome() == BiomeKind.WOODED_BADLANDS || col.biome() == BiomeKind.BRYCE_HOODOOS) {
            return ClutterBlocks.SANDSTONE_PEBBLES;
        }
        TerrainEngine.GeologicalProvince prov = terrain.geologicalProvinceAt(wx, wz);
        if (prov == TerrainEngine.GeologicalProvince.BASALT_SHIELD
            || prov == TerrainEngine.GeologicalProvince.SLATE_HIGHLANDS) {
            return ClutterBlocks.DEEPSLATE_PEBBLES;
        }
        return col.humidity() > 0.15 ? ClutterBlocks.RIVER_PEBBLES : ClutterBlocks.STONE_PEBBLES;
    }

    private static int findSolidSurfaceNear(ChunkAccess chunk, int wx, int expectedY, int wz,
                                            int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int lo = Math.max(minY, expectedY - 2);
        int hi = Math.min(maxY, expectedY + 2);
        for (int y = hi; y >= lo; y--) {
            BlockState s = chunk.getBlockState(pos.set(wx, y, wz));
            if (s.isAir() || !s.getFluidState().isEmpty() || isSoftPlant(s)) continue;
            if (s.isCollisionShapeFullBlock(chunk, pos)) return y;
        }
        return minY - 1;
    }

    private static boolean canPlaceAirColumn(ChunkAccess chunk, int wx, int startY, int wz, int count,
                                             BlockPos.MutableBlockPos pos) {
        for (int i = 0; i < count; i++) {
            if (!chunk.getBlockState(pos.set(wx, startY + i, wz)).isAir()) return false;
        }
        return true;
    }

    private static boolean isReplaceableSoil(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.PODZOL)
            || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.SAND)
            || s.is(Blocks.RED_SAND);
    }

    private static boolean isAridWashReplaceable(BlockState s) {
        return isReplaceableSoil(s)
            || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE) || s.is(Blocks.SMOOTH_SANDSTONE)
            || s.is(Blocks.TERRACOTTA) || s.is(Blocks.PACKED_MUD)
            || s.is(Blocks.DYED_TERRACOTTA.red()) || s.is(Blocks.DYED_TERRACOTTA.orange())
            || s.is(Blocks.DYED_TERRACOTTA.yellow()) || s.is(Blocks.DYED_TERRACOTTA.white());
    }

    private static boolean isSoilForFlora(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.MOSS_BLOCK)
            || s.is(Blocks.PODZOL) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT)
            || s.is(Blocks.MUD);
    }

    private static boolean canHostPlant(BlockState ground, BlockState flora) {
        if (flora.is(Blocks.DEAD_BUSH) || flora.is(Blocks.SHORT_DRY_GRASS) || flora.is(Blocks.TALL_DRY_GRASS)) {
            return isSoilForFlora(ground) || ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND)
                || ground.is(Blocks.TERRACOTTA) || ground.is(Blocks.PACKED_MUD);
        }
        return isSoilForFlora(ground);
    }

    private static boolean canHostTallGrass(BlockState ground) {
        return ground.is(BlockTags.DIRT) || ground.is(Blocks.GRASS_BLOCK)
            || ground.is(Blocks.MOSS_BLOCK) || ground.is(Blocks.PALE_MOSS_BLOCK);
    }

    private static boolean isTrueDesertOrAridRegion(TerrainEngine terrain, long seed, int wx, int wz,
                                                    TerrainEngine.Column col, boolean siteArid) {
        BiomeKind b = col.biome();
        if (b == BiomeKind.DESERT || b == BiomeKind.BADLANDS
            || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.BRYCE_HOODOOS) {
            return true;
        }
        if (b == BiomeKind.STEPPE || b == BiomeKind.MEDITERRANEAN_SCRUBLAND
            || b == BiomeKind.TALLGRASS_SAVANNA || b == BiomeKind.PRAIRIE) {
            return false;
        }
        if (terrain.settings().regionalIdentityEnabled()) {
            RegionalHabitat.Region r = RegionalHabitat.classify(terrain, seed, wx, wz, col);
            if (r == RegionalHabitat.Region.THORNLANDS
                || r == RegionalHabitat.Region.HAMADA
                || r == RegionalHabitat.Region.SAND_SEA) {
                return true;
            }
            if (r == RegionalHabitat.Region.STEPPE
                || r == RegionalHabitat.Region.MEDITERRANEAN_SCRUBLAND
                || r == RegionalHabitat.Region.TALLGRASS_SAVANNA
                || r == RegionalHabitat.Region.PRAIRIE
                || r == RegionalHabitat.Region.FOREST_STEPPE
                || r == RegionalHabitat.Region.FLOODPLAIN_MEADOWS
                || r == RegionalHabitat.Region.HEATHLANDS
                || r == RegionalHabitat.Region.LIMESTONE_GRASSLANDS) {
                return false;
            }
        }
        return siteArid;
    }

    private static boolean isSoftPlant(BlockState s) {
        return s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN)
            || s.is(Blocks.SHORT_DRY_GRASS) || s.is(Blocks.TALL_DRY_GRASS)
            || s.is(Blocks.DEAD_BUSH) || s.is(Blocks.SNOW) || s.is(Blocks.MOSS_CARPET)
            || s.getBlock() instanceof GroundClutterBlock;
    }

    private static List<BoundingBox> collectNoiseStructureBoxes(ChunkAccess chunk, StructureManager structures) {
        if (structures == null) return List.of();
        ChunkPos pos = chunk.getPos();
        List<StructureStart> starts = StrataGenerator.safeStartsForStructure(
            null, chunk, structures, pos.x(), pos.z(), s -> s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES);
        if (starts.isEmpty()) return List.of();
        Set<StructureStart> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<BoundingBox> boxes = List.of();
        for (int i = 0; i < starts.size(); i++) {
            StructureStart start = starts.get(i);
            if (!start.isValid() || !seen.add(start)) continue;
            for (StructurePiece piece : start.getPieces()) {
                if (boxes.isEmpty()) boxes = new ArrayList<>(8);
                boxes.add(piece.getBoundingBox());
            }
        }
        return boxes;
    }

    private static boolean nearStructure(List<BoundingBox> boxes, int wx, int wz, int margin) {
        if (boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (wx >= b.minX() - margin && wx <= b.maxX() + margin
                && wz >= b.minZ() - margin && wz <= b.maxZ() + margin) {
                return true;
            }
        }
        return false;
    }
}
