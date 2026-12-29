package dev.stratafront.world;

import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.CaveEntrances.Passage;
import dev.stratafront.terrain.TectonicCaveGenerator.Interval;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class RegionalGlacialMelt {
    private static final long SALT = -43996525412279415L;
    private static final int[][] DIR = new int[][]{{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    private static final ThreadLocal<RegionalGlacialMelt.Cached> RECENT = new ThreadLocal<>();

    private RegionalGlacialMelt() {
    }

    public static boolean hasCandidate(TerrainEngine terrain, long seed, int chunkX0, int chunkZ0) {
        if (terrain.settings().isV4OrLater() && hasWorldBraidedOutwash(terrain, chunkX0, chunkZ0)) {
            return true;
        }
        return plan(terrain, seed, chunkX0, chunkZ0) != null;
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> protectedStructures) {
        if (terrain.settings().regionalIdentityEnabled()) {
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            if (terrain.settings().isV4OrLater() && hasWorldBraidedOutwash(terrain, x0, z0)) {
                placeWorldBraidedOutwash(chunk, terrain, seed, x0, z0, protectedStructures);
            }
            RegionalGlacialMelt.Plan p = plan(terrain, seed, x0, z0);
            if (p != null && canPlace(chunk, p, protectedStructures)) {
                if (Blocks.WATER.defaultBlockState().hasProperty(CaveLiquids.STATIC)) {
                    fill(chunk, p, CaveLiquids.water());
                }
            }
        }
    }

    private static boolean hasWorldBraidedOutwash(TerrainEngine terrain, int x0, int z0) {
        // Generous 5-point chunk pre-filter (center + 4 corners) so braided streams never clip at chunk borders
        return isBraidedChunkProbe(terrain, x0 + 8, z0 + 8)
            || isBraidedChunkProbe(terrain, x0, z0)
            || isBraidedChunkProbe(terrain, x0 + 15, z0)
            || isBraidedChunkProbe(terrain, x0, z0 + 15)
            || isBraidedChunkProbe(terrain, x0 + 15, z0 + 15);
    }

    private static boolean isBraidedChunkProbe(TerrainEngine terrain, int x, int z) {
        TerrainEngine.Column c = terrain.sample(x, z);
        if (c.temperature() > -0.05 || c.slope() > 0.45 || c.height() < 67 || c.height() > 285) {
            return false;
        }
        return terrain.mountainIncisionAt(x, z) > 0.16
            || terrain.glacialMoraineAt(x, z) > 0.02
            || terrain.glacialTongueAt(x, z) > 0.02;
    }

    private static double braidedField(long seed, int x, int z) {
        double wx = x + 14.0 * TerrainNoise.simplex(seed ^ 0x42524149L, x, z, 52.0);
        double wz = z + 14.0 * TerrainNoise.simplex(seed ^ 0x4252414AL, x, z, 52.0);
        double strandA = Math.abs(TerrainNoise.simplex(seed ^ 0x4252414BL, wx, wz, 28.0));
        double strandB = Math.abs(TerrainNoise.simplex(seed ^ 0x4252414CL, wx * 0.85 + 17.0, wz * 1.15 - 11.0, 21.0));
        return Math.min(strandA, strandB);
    }

    private static boolean isBraidedOutwashEligible(TerrainEngine terrain, int x, int z, TerrainEngine.Column col, int minY, int maxY) {
        int y = col.height();
        if (y < 69 || y > 268 || y < minY || y > maxY) {
            return false;
        }
        if (col.waterLevel() > y || col.river() || col.lake() || col.waterfall() || col.underground().present()
            || col.riverInfluence() > 0.12 || col.lakeInfluence() > 0.12) {
            return false;
        }
        if (col.temperature() > -0.15 || col.slope() > 0.22 || terrain.volcanoInfluenceAt(x, z) > 0.08
            || terrain.wonderAt(x, z).present()) {
            return false;
        }
        return terrain.mountainIncisionAt(x, z) >= 0.24 || terrain.glacialMoraineAt(x, z) >= 0.05;
    }

    private static boolean braidedNeighborSealsWater(
        TerrainEngine terrain, long seed, int nx, int nz, int waterY, int minY, int maxY
    ) {
        TerrainEngine.Column nb = terrain.sample(nx, nz);
        int nh = nb.height();
        if (nh < waterY) {
            return false;
        }
        if (nh >= waterY + 1) {
            // Higher or equal neighbor: solid rock (if nh > waterY+1 or dry) or same-level recessed water (if nh == waterY+1)
            return nb.waterLevel() <= nh;
        }
        // nh == waterY: watertight ONLY if this neighbor stays dry solid ground (never carves its own waterY into AIR!)
        if (nb.waterLevel() > nh) {
            return false;
        }
        if (isBraidedOutwashEligible(terrain, nx, nz, nb, minY, maxY) && braidedField(seed, nx, nz) < 0.068) {
            return false;
        }
        return true;
    }

    private static boolean inChunkSealsWater(ChunkAccess chunk, int x0, int z0, int nx, int waterY, int nz, MutableBlockPos pos) {
        if (nx < x0 || nx >= x0 + 16 || nz < z0 || nz >= z0 + 16) {
            return true;
        }
        BlockState st = chunk.getBlockState(pos.set(nx, waterY, nz));
        return st.isSolid() || st.is(Blocks.WATER);
    }

    /**
     * World-space deterministic braided glacial outwash network (v4+):
     * multi-strand anastomosing shallow meltwater channels crossing chunk boundaries cleanly,
     * floored with pale glacial rock-flour silt (calcite / clay / andesite) and non-falling gravel banks.
     */
    private static void placeWorldBraidedOutwash(
        ChunkAccess chunk, TerrainEngine terrain, long seed, int x0, int z0, List<BoundingBox> protectedStructures
    ) {
        if (!Blocks.WATER.defaultBlockState().hasProperty(CaveLiquids.STATIC)) {
            return;
        }
        BlockState water = CaveLiquids.water();
        MutableBlockPos pos = new MutableBlockPos();
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 3;

        for (int dz = 0; dz < 16; dz++) {
            int z = z0 + dz;
            for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx;
                TerrainEngine.Column col = terrain.sample(x, z);
                if (!isBraidedOutwashEligible(terrain, x, z, col, minY, maxY)) {
                    continue;
                }
                int y = col.height();
                if (RegionalGroundCover.protectedBy(protectedStructures, x, y, z)) {
                    continue;
                }

                // World-space domain-warped anastomosing twin braid channels (continuous across chunks!)
                double braid = braidedField(seed, x, z);
                if (braid > 0.145) {
                    continue;
                }

                long h = TerrainNoise.hash(seed ^ 0x4753494CL, x, z);
                int waterY = y - 1;
                boolean canCutWater = braid < 0.068
                    && y - 2 >= chunk.getMinY()
                    && braidedNeighborSealsWater(terrain, seed, x + 1, z, waterY, minY, maxY)
                    && braidedNeighborSealsWater(terrain, seed, x - 1, z, waterY, minY, maxY)
                    && braidedNeighborSealsWater(terrain, seed, x, z + 1, waterY, minY, maxY)
                    && braidedNeighborSealsWater(terrain, seed, x, z - 1, waterY, minY, maxY)
                    && inChunkSealsWater(chunk, x0, z0, x + 1, waterY, z, pos)
                    && inChunkSealsWater(chunk, x0, z0, x - 1, waterY, z, pos)
                    && inChunkSealsWater(chunk, x0, z0, x, waterY, z + 1, pos)
                    && inChunkSealsWater(chunk, x0, z0, x, waterY, z - 1, pos)
                    && chunk.getBlockState(pos.set(x, y, z)).isSolid()
                    && chunk.getBlockState(pos.set(x, y - 1, z)).isSolid()
                    && chunk.getBlockState(pos.set(x, y - 2, z)).isSolid()
                    && !chunk.getBlockState(pos.set(x, y + 1, z)).isSolid();
                if (canCutWater) {
                    // Shallow recessed turquoise braided meltwater channel over pale GLACIAL_SILT bed
                    BlockState siltBed = (h & 3L) == 0L
                        ? Blocks.CALCITE.defaultBlockState()
                        : ((h & 3L) == 1L ? Blocks.CLAY.defaultBlockState() : Blocks.ANDESITE.defaultBlockState());
                    pos.set(x, y - 2, z);
                    chunk.setBlockState(pos, siltBed);
                    pos.set(x, y - 1, z);
                    chunk.setBlockState(pos, water);
                    pos.set(x, y, z);
                    chunk.setBlockState(pos, Blocks.AIR.defaultBlockState());
                    pos.set(x, y + 1, z);
                    if (!chunk.getBlockState(pos).isAir() && !chunk.getBlockState(pos).isSolid()) {
                        chunk.setBlockState(pos, Blocks.AIR.defaultBlockState());
                    }
                } else {
                    // Pale glacial silt & cobble braided outwash bar / riffle weir flanking the channels
                    BlockState bar = (h & 3L) == 0L
                        ? Blocks.CLAY.defaultBlockState()
                        : ((h & 3L) == 1L
                            ? Blocks.CALCITE.defaultBlockState()
                            : ((h & 3L) == 2L ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState()));
                    pos.set(x, y, z);
                    if (chunk.getBlockState(pos).isSolid()) {
                        chunk.setBlockState(pos, bar);
                    }
                }
            }
        }
    }

    static RegionalGlacialMelt.Plan plan(TerrainEngine terrain, long seed, int x0, int z0) {
        if (!terrain.settings().regionalIdentityEnabled()) {
            return null;
        }

        RegionalGlacialMelt.Cached prev = RECENT.get();
        if (prev != null && prev.seed == seed && prev.x == x0 && prev.z == z0 && prev.terrain.get() == terrain) {
            return prev.plan;
        }

        RegionalGlacialMelt.Plan p = find(terrain, seed, x0, z0);
        RECENT.set(new RegionalGlacialMelt.Cached(new WeakReference<>(terrain), seed, x0, z0, p));
        return p;
    }

    private static RegionalGlacialMelt.Plan find(TerrainEngine terrain, long seed, int x0, int z0) {
        long h = TerrainNoise.hash(seed ^ -43996525412279415L, x0, z0);
        if ((h & 15L) > 5L) {
            return null;
        }

        int sea = terrain.bounds().seaLevel();
        TerrainEngine.Column center = terrain.sample(x0 + 8, z0 + 8);
        if (center.height() >= sea + 142 && !(center.temperature() > -0.37) && dry(center)) {
            TerrainEngine.Column[] cols = new TerrainEngine.Column[256];
            cols[136] = center;
            BlockState[] materials = new BlockState[256];
            int offset = (int)(h >>> 22) & 0xFF;

            for (int j = 0; j < 256; j++) {
                int idx = offset + j * 153 & 0xFF;
                int x = idx & 15;
                int z = idx >>> 4;
                if (x >= 2 && x <= 13 && z >= 2 && z <= 13) {
                    TerrainEngine.Column col = col(terrain, x0, z0, cols, idx);
                    int y = col.height();
                    if (!(col.temperature() > -0.39)
                        && y >= sea + 158
                        && dry(col)
                        && !(col.slope() > 0.54)
                        && RegionalHabitat.classify(terrain, seed, x0 + x, z0 + z, col) == RegionalHabitat.Region.GLACIAL_VALLEYS
                        && surface(terrain, seed, x0, z0, cols, materials, idx).is(Blocks.PACKED_ICE)) {
                        for (int k = 0; k < 4; k++) {
                            int[] d = DIR[k + (int)(h >>> 13) & 3];

                            for (int v = 0; v < 4; v++) {
                                int bend = (v + (int)(h >>> 17) & 1) == 0 ? 1 : -1;
                                int length = 3 + (v >>> 1);
                                boolean broaden = (h >>> 31 & 3L) != 0L;
                                RegionalGlacialMelt.Plan p = broaden
                                    ? proposal(terrain, seed, x0, z0, cols, materials, x, z, y, d[0], d[1], bend, length, true)
                                    : null;
                                if (p != null && isolated(terrain, seed, p)) {
                                    return p;
                                }

                                p = proposal(terrain, seed, x0, z0, cols, materials, x, z, y, d[0], d[1], bend, length, false);
                                if (p != null && isolated(terrain, seed, p)) {
                                    return p;
                                }
                            }
                        }
                    }
                }
            }

            return null;
        } else {
            return null;
        }
    }

    private static RegionalGlacialMelt.Plan proposal(
        TerrainEngine terrain,
        long seed,
        int x0,
        int z0,
        TerrainEngine.Column[] cols,
        BlockState[] materials,
        int ax,
        int az,
        int y,
        int dx,
        int dz,
        int bend,
        int length,
        boolean broaden
    ) {
        int lx = -dz * bend;
        int lz = dx * bend;
        BitSet water = new BitSet(256);

        for (int r = 1; r <= length; r++) {
            int advance = r >= 3 ? 1 : 0;
            if (!stamp(water, ax + r * dx + advance * lx, az + r * dz + advance * lz)) {
                return null;
            }

            if (r == 2 && !stamp(water, ax + r * dx + lx, az + r * dz + lz)) {
                return null;
            }
        }

        int px = ax + (length + 1) * dx + lx;
        int pz = az + (length + 1) * dz + lz;
        if (stamp(water, px, pz) && stamp(water, px + lx, pz + lz) && stamp(water, px - lx, pz - lz) && stamp(water, px + dx, pz + dz)) {
            if (broaden && !stamp(water, px + dx + lx, pz + dz + lz)) {
                return null;
            }

            int terminal = inside(px, pz);
            TerrainEngine.Column terminalCol = col(terrain, x0, z0, cols, terminal);
            TerrainEngine.Column sourceCol = col(terrain, x0, z0, cols, inside(ax + dx, az + dz));
            if (terminalCol.height() <= sourceCol.height() && sourceCol.height() - terminalCol.height() <= 1) {
                BitSet banks = new BitSet(256);
                ArrayList<RegionalGlacialMelt.Cell> wetList = new ArrayList<>(water.cardinality());
                int cuts = 0;

                for (int i = water.nextSetBit(0); i >= 0; i = water.nextSetBit(i + 1)) {
                    int bx = i & 15;
                    int bz = i >>> 4;
                    TerrainEngine.Column c = col(terrain, x0, z0, cols, i);
                    if (!dry(c) || c.slope() > 0.5 || c.height() < y - 1 || c.height() > y) {
                        return null;
                    }

                    if (c.height() == y) {
                        if (!loose(surface(terrain, seed, x0, z0, cols, materials, i))) {
                            return null;
                        }

                        cuts++;
                    }

                    wetList.add(new RegionalGlacialMelt.Cell(x0 + bx, z0 + bz, false));

                    for (int[] d : DIR) {
                        int j = inside(bx + d[0], bz + d[1]);
                        if (j < 0) {
                            return null;
                        }

                        if (!water.get(j)) {
                            banks.set(j);
                        }
                    }
                }

                if (cuts < 1) {
                    return null;
                }

                ArrayList<RegionalGlacialMelt.Cell> bankList = new ArrayList<>(banks.cardinality());
                int caps = 0;
                int snow = -1;

                for (int i = banks.nextSetBit(0); i >= 0; i = banks.nextSetBit(i + 1)) {
                    TerrainEngine.Column c = col(terrain, x0, z0, cols, i);
                    if (!dry(c) || c.height() < y - 1 || c.height() > y + 2) {
                        return null;
                    }

                    boolean cap = c.height() == y - 1;
                    if (cap) {
                        caps++;
                    }

                    if (!cap && c.height() == y && snow < 0 && surface(terrain, seed, x0, z0, cols, materials, i).is(Blocks.SNOW_BLOCK)) {
                        snow = i;
                    }

                    bankList.add(new RegionalGlacialMelt.Cell(x0 + (i & 15), z0 + (i >>> 4), cap));
                }

                return caps <= 4 && snow >= 0
                    ? new RegionalGlacialMelt.Plan(
                        x0, z0, y, x0 + ax, z0 + az, x0 + (snow & 15), z0 + (snow >>> 4), x0 + px, z0 + pz, List.copyOf(wetList), List.copyOf(bankList)
                    )
                    : null;
            } else {
                return null;
            }
        } else {
            return null;
        }
    }

    private static boolean isolated(TerrainEngine terrain, long seed, RegionalGlacialMelt.Plan p) {
        int tx = p.terminalX;
        int tz = p.terminalZ;

        for (int dz = -6; dz <= 6; dz += 3) {
            for (int dx = -6; dx <= 6; dx += 3) {
                TerrainEngine.Column c = terrain.sample(tx + dx, tz + dz);
                if (!dry(c)) {
                    return false;
                }
            }
        }

        if (terrain.volcanoInfluenceAt(tx, tz) > 0.075) {
            return false;
        }

        List<Passage> passages = terrain.entrances().aroundChunk(p.chunkX, p.chunkZ);

        for (RegionalGlacialMelt.Cell cell : p.water) {
            if (MountainWaterfalls.carvesColumn(terrain, seed, cell.x, cell.z) || terrain.microgeomorphology().blocksTreeAt(cell.x, cell.z)) {
                return false;
            }

            TerrainEngine.Column c = terrain.sample(cell.x, cell.z);

            for (Passage pass : passages) {
                Interval iv = pass.sample(cell.x, cell.z, c, terrain.bounds());
                if (iv != null && iv.bottom() <= p.y + 1 && iv.top() >= p.y - 3) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean dry(TerrainEngine.Column c) {
        return c.height() > c.waterLevel()
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && !c.seaWater()
            && !c.underground().present()
            && c.coastalDrop() <= 0.0
            && c.riverInfluence() < 0.075
            && c.lakeInfluence() < 0.095
            && c.lakeShoreline() < 0.12;
    }

    private static int inside(int x, int z) {
        return x >= 1 && x <= 14 && z >= 1 && z <= 14 ? x + 16 * z : -1;
    }

    private static boolean stamp(BitSet shape, int x, int z) {
        int i = inside(x, z);
        if (i < 0) {
            return false;
        }

        shape.set(i);
        return true;
    }

    private static TerrainEngine.Column col(TerrainEngine t, int x0, int z0, TerrainEngine.Column[] cache, int i) {
        TerrainEngine.Column c = cache[i];
        if (c == null) {
            cache[i] = c = t.sample(x0 + (i & 15), z0 + (i >>> 4));
        }

        return c;
    }

    private static BlockState surface(TerrainEngine t, long seed, int x0, int z0, TerrainEngine.Column[] cols, BlockState[] states, int i) {
        BlockState b = states[i];
        if (b == null) {
            states[i] = b = ColumnBlocks.computeSurfaceLayer(t, seed, col(t, x0, z0, cols, i), x0 + (i & 15), z0 + (i >>> 4)).surface();
        }

        return b;
    }

    private static boolean loose(BlockState s) {
        return s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.GRAVEL) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.DIRT) || s.is(Blocks.ROOTED_DIRT);
    }

    private static boolean covered(BlockState b) {
        return b.isAir() || b.is(Blocks.SNOW);
    }

    private static boolean stable(BlockState b) {
        return b.isSolidRender() && b.getFluidState().isEmpty() && !(b.getBlock() instanceof FallingBlock);
    }

    static boolean canPlace(ChunkAccess chunk, RegionalGlacialMelt.Plan p, List<BoundingBox> boxes) {
        if (chunk.getPos().getMinBlockX() == p.chunkX && chunk.getPos().getMinBlockZ() == p.chunkZ && p.y - 2 >= chunk.getMinY() && p.y + 2 < chunk.getMaxY()) {
            MutableBlockPos pos = new MutableBlockPos();
            if (chunk.getBlockState(pos.set(p.iceX, p.y, p.iceZ)).is(Blocks.PACKED_ICE)
                && chunk.getBlockState(pos.set(p.snowX, p.y, p.snowZ)).is(Blocks.SNOW_BLOCK)) {
                for (RegionalGlacialMelt.Cell c : p.banks) {
                    if (RegionalGroundCover.protectedBy(boxes, c.x, p.y, c.z)) {
                        return false;
                    }

                    BlockState b = chunk.getBlockState(pos.set(c.x, p.y, c.z));
                    if (c.bankNeedsCap) {
                        if (!covered(b)
                            || !covered(chunk.getBlockState(pos.set(c.x, p.y + 1, c.z)))
                            || !stable(chunk.getBlockState(pos.set(c.x, p.y - 1, c.z)))
                            || !stable(chunk.getBlockState(pos.set(c.x, p.y - 2, c.z)))) {
                            return false;
                        }
                    } else if (!stable(b) || !stable(chunk.getBlockState(pos.set(c.x, p.y - 1, c.z)))) {
                        return false;
                    }
                }

                for (RegionalGlacialMelt.Cell c : p.water) {
                    if (RegionalGroundCover.protectedBy(boxes, c.x, p.y, c.z)) {
                        return false;
                    }

                    BlockState b = chunk.getBlockState(pos.set(c.x, p.y, c.z));
                    if (!covered(b) && !loose(b)
                        || !covered(chunk.getBlockState(pos.set(c.x, p.y + 1, c.z)))
                        || !chunk.getBlockState(pos.set(c.x, p.y + 2, c.z)).isAir()
                        || !stable(chunk.getBlockState(pos.set(c.x, p.y - 1, c.z)))
                        || !stable(chunk.getBlockState(pos.set(c.x, p.y - 2, c.z)))) {
                        return false;
                    }
                }

                return true;
            } else {
                return false;
            }
        } else {
            return false;
        }
    }

    static void fill(ChunkAccess chunk, RegionalGlacialMelt.Plan p, BlockState water) {
        MutableBlockPos pos = new MutableBlockPos();

        for (RegionalGlacialMelt.Cell c : p.banks) {
            if (c.bankNeedsCap) {
                chunk.setBlockState(pos.set(c.x, p.y, c.z), Blocks.ANDESITE.defaultBlockState(), 0);
            }
        }

        for (RegionalGlacialMelt.Cell c : p.water) {
            if (chunk.getBlockState(pos.set(c.x, p.y + 1, c.z)).is(Blocks.SNOW)) {
                chunk.setBlockState(pos, Blocks.AIR.defaultBlockState(), 0);
            }

            chunk.setBlockState(pos.set(c.x, p.y, c.z), water, 0);
        }
    }

    private record Cached(WeakReference<TerrainEngine> terrain, long seed, int x, int z, RegionalGlacialMelt.Plan plan) {
    }

    record Cell(int x, int z, boolean bankNeedsCap) {
    }

    record Plan(
        int chunkX,
        int chunkZ,
        int y,
        int iceX,
        int iceZ,
        int snowX,
        int snowZ,
        int terminalX,
        int terminalZ,
        List<RegionalGlacialMelt.Cell> water,
        List<RegionalGlacialMelt.Cell> banks
    ) {
    }
}
