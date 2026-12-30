package dev.stratafront.world;

import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalPiece;

public final class MarineKarst {
    public static final int GRID = 1536;
    public static final int RADIUS = 44;
    private static final long SALT = 1238236236319142495L;
    private static final int[] OFFSETS = new int[]{-28, -14, 0, 14, 28};
    private static final int WIDTH = 89;
    private static final int GROUND = Integer.MIN_VALUE;
    private static final int FOOTPRINT_CACHE_SIZE = 16;
    private static final int FOOTPRINT_CACHE_MASK = FOOTPRINT_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<MarineKarst.Footprint> FOOTPRINT_CACHE = new AtomicReferenceArray<>(FOOTPRINT_CACHE_SIZE);

    private MarineKarst() {
    }

    public static void clearCaches() {
        for (int i = 0; i < FOOTPRINT_CACHE_SIZE; i++) {
            FOOTPRINT_CACHE.set(i, null);
        }
    }

    private static int footprintSlot(MarineKarst.Site s) {
        long h = s.key ^ (s.x * 73856093L) ^ (s.z * 19349663L);
        return (int) (h ^ (h >>> 32)) & FOOTPRINT_CACHE_MASK;
    }

    public static MarineKarst.Site site(TerrainEngine terrain, long seed, int gx, int gz) {
        return site(terrain, seed, gx, gz, 0, 0, -1);
    }

    private static MarineKarst.Site site(TerrainEngine t, long seed, int gx, int gz, int px, int pz, int range) {
        if (!t.settings().oceanReworkEnabled()) {
            return null;
        }

        double relief = t.settings().option(WorldOption.OCEAN_RELIEF);
        double roughness = t.settings().option(WorldOption.SEAFLOOR_ROUGHNESS);
        if (!(relief <= 0.0) && !(roughness <= 0.0)) {
            long key = TerrainNoise.hash(seed ^ 1238236236319142495L, gx, gz);
            if (TerrainNoise.unit(key) > Math.min(0.95, 0.76 * Math.min(relief, 1.25) * Math.sqrt(roughness))) {
                return null;
            }

            long ax = gx * 1536L + 76L + (int)(TerrainNoise.unit(TerrainNoise.mix(key + 11L)) * 1384.0);
            long az = gz * 1536L + 76L + (int)(TerrainNoise.unit(TerrainNoise.mix(key + 13L)) * 1384.0);
            if (range < 0 || Math.abs(ax - px) <= range && Math.abs(az - pz) <= range) {
                if (Math.abs(ax) < 2147483519L && Math.abs(az) < 2147483519L) {
                    int x = (int)ax;
                    int z = (int)az;
                    TerrainEngine.Column center = t.sample(x, z);
                    if (!permitted(center)) {
                        return null;
                    }

                    int y = center.height();

                    for (int i : OFFSETS) {
                        for (int j : OFFSETS) {
                            if (i * i + j * j <= 1296) {
                                TerrainEngine.Column near = t.sample(x + i, z + j);
                                if (!permitted(near) || Math.abs(near.height() - y) > 5) {
                                    return null;
                                }
                            }
                        }
                    }

                    TerrainEngine.GeologicalProvince province = t.geologicalProvinceAt(x, z);
                    double roll = TerrainNoise.unit(TerrainNoise.mix(key + 17L));
                    MarineKarst.Form form = province == TerrainEngine.GeologicalProvince.DOLOMITE_LIMESTONE && roll < 0.72
                        ? MarineKarst.Form.KARST
                        : (
                            roll < 0.23
                                ? MarineKarst.Form.ARCH
                                : (roll < 0.49 ? MarineKarst.Form.GROTTO : (roll < 0.74 ? MarineKarst.Form.TUNNEL : MarineKarst.Form.LABYRINTH))
                        );
                    double theta = (Math.PI * 2) * TerrainNoise.unit(TerrainNoise.mix(key + 19L));
                    return new MarineKarst.Site(
                        form,
                        x,
                        y,
                        z,
                        key,
                        Math.cos(theta),
                        Math.sin(theta),
                        0.89 + 0.23 * TerrainNoise.unit(TerrainNoise.mix(key + 23L)),
                        17 + (int)(6.0 * TerrainNoise.unit(TerrainNoise.mix(key + 29L))),
                        province
                    );
                } else {
                    return null;
                }
            } else {
                return null;
            }
        } else {
            return null;
        }
    }

    private static boolean permitted(TerrainEngine.Column c) {
        return MarineHabitat.openSea(c)
            && MarineHabitat.depth(c) >= 44
            && !c.waterfall()
            && !c.river()
            && !c.lake()
            && !c.underground().present()
            && c.coastalDrop() <= 0.0;
    }

    public static MarineKarst.Span span(MarineKarst.Site s, int x, int z, TerrainEngine.Column c) {
        if (s != null && permitted(c) && Math.abs(c.height() - s.bed) <= 8) {
            long dx = (long)x - s.x;
            long dz = (long)z - s.z;
            if (Math.abs(dx) <= 44L && Math.abs(dz) <= 44L && dx * dx + dz * dz <= 1936L) {
                int slot = footprintSlot(s);
                MarineKarst.Footprint fp = FOOTPRINT_CACHE.get(slot);
                if (fp == null || !s.equals(fp.owner)) {
                    fp = footprint(s);
                    FOOTPRINT_CACHE.set(slot, fp);
                }

                MarineKarst.Span band = fp.stone[(int)((dz + 44L) * 89L + dx + 44L)];
                if (band == null) {
                    return null;
                }

                int low = Math.max(c.height() + 1, band.low);
                int high = Math.min(c.waterLevel() - 13, band.high);
                return high < low ? null : new MarineKarst.Span(low, high);
            } else {
                return null;
            }
        } else {
            return null;
        }
    }

    private static MarineKarst.Footprint footprint(MarineKarst.Site s) {
        int n = 7921;
        MarineKarst.Span[] raw = new MarineKarst.Span[n];
        boolean[] supported = new boolean[n];
        int[] queue = new int[n];
        int head = 0;
        int tail = 0;
        int threshold = s.bed + 9;

        for (int i = 0; i < n; i++) {
            int dx = i % 89 - 44;
            int dz = i / 89 - 44;
            if (dx * dx + dz * dz <= 1936) {
                MarineKarst.Span a = envelope(s, s.x + dx, s.z + dz);
                if (a != null) {
                    raw[i] = a;
                    if (a.low == Integer.MIN_VALUE) {
                        supported[i] = true;
                        if (a.high >= threshold) {
                            queue[tail++] = i;
                        }
                    }
                }
            }
        }

        int[] steps = new int[]{-89, 89, -1, 1};

        while (head < tail) {
            int i = queue[head++];
            MarineKarst.Span a = raw[i];

            for (int step : steps) {
                int j = i + step;
                if (j >= 0 && j < n && !supported[j] && raw[j] != null && Math.abs(i % 89 - j % 89) <= 1) {
                    MarineKarst.Span b = raw[j];
                    if (Math.min(a.high, b.high) >= Math.max(threshold, Math.max(a.low, b.low))) {
                        supported[j] = true;
                        queue[tail++] = j;
                    }
                }
            }
        }

        for (int i = 0; i < n; i++) {
            if (!supported[i]) {
                raw[i] = null;
            }
        }

        return new MarineKarst.Footprint(s, raw);
    }

    private static MarineKarst.Span envelope(MarineKarst.Site s, int x, int z) {
        double dx = (double)x - s.x;
        double dz = (double)z - s.z;
        long k = s.key;
        double u = (dx * s.cosine + dz * s.sine) / s.scale + 1.9 * TerrainNoise.simplex(k + 31L, x, z, 16.0);
        double v = (dz * s.cosine - dx * s.sine) / s.scale + 1.6 * TerrainNoise.simplex(k + 37L, x, z, 18.0);
        double sweep = u - 2.4 * Math.sin(0.22 * v + 0.36);
        double a;
        double b;
        double opening;
        switch (s.form) {
            case ARCH:
                a = u / 24.0;
                b = v / (9.5 + 0.09 * u);
                opening = 0.67 * arch(u - 0.15 * v, 9.7);
                break;
            case GROTTO:
                a = u / 23.0;
                b = v / 21.0;
                double chamber = bowl(u + 1.2, v - 1.5, 12.5, 11.5);
                double mouth = v <= 1.0 ? arch(sweep, 5.2) : 0.0;
                opening = Math.max(0.69 * chamber, 0.54 * mouth);
                break;
            case TUNNEL:
                a = u / 17.0;
                b = v / 26.0;
                opening = (0.46 + 0.08 * Math.cos(v * 0.26)) * arch(sweep, 5.1);
                break;
            case KARST:
                a = u / 24.0;
                b = v / 22.0;
                if (bowl(u - 6.0, v - 2.0, 4.5, 5.2) > 0.0 || bowl(u + 8.0, v + 3.0, 3.1, 4.4) > 0.0) {
                    return null;
                }

                opening = Math.max(0.63 * bowl(u, v, 15.0, 11.0), 0.37 * arch(v - 0.22 * u, 4.2));
                break;
            case LABYRINTH:
                a = u / 29.0;
                b = v / 22.0;
                double link = v - 2.2 * Math.sin(0.23 * u);
                if (sweep > 7.0 && sweep < 12.0 && v < -4.0 || sweep < -6.0 && sweep > -12.0 && v > 4.0) {
                    return null;
                }

                double tracks = Math.max(arch(sweep + 9.0, 3.8), arch(sweep - 9.0, 3.5));
                opening = Math.max(0.66 * tracks, Math.max(0.4 * arch(link + 6.0, 3.4), 0.48 * arch(link - 7.0, 3.6)));
                break;
            default:
                throw new AssertionError(s.form);
        }

        double dist = a * a + b * b;
        if (dist >= 1.0) {
            return null;
        }

        double weathering = 1.7 * TerrainNoise.simplex(k + 41L, x, z, 13.0) + 0.72 * TerrainNoise.simplex(k + 43L, x, z, 5.0);
        int high = s.bed + (int)Math.round(s.rise * Math.pow(1.0 - dist, 0.63) + weathering);
        int low = opening > 0.0 ? s.bed + 1 + (int)Math.round(opening * s.rise) : Integer.MIN_VALUE;
        return high >= s.bed - 7 && (low == Integer.MIN_VALUE || high - low >= 2) ? new MarineKarst.Span(low, high) : null;
    }

    private static double arch(double u, double radius) {
        return Math.sqrt(Math.max(0.0, 1.0 - u * u / (radius * radius)));
    }

    private static double bowl(double u, double v, double a, double b) {
        return Math.sqrt(Math.max(0.0, 1.0 - u * u / (a * a) - v * v / (b * b)));
    }

    private static BlockState stratum(MarineKarst.Site site, int x, int y, int z) {
        double seam = 1.65 * TerrainNoise.simplex(site.key + 53L, x, z, 31.0) + 0.47 * TerrainNoise.simplex(site.key + 59L, x, z, 7.0);
        int band = Math.floorMod(y - site.bed + (int)Math.round(seam) + (int)(site.key & 7L), 11);

        return (switch (site.province) {
            case DOLOMITE_LIMESTONE -> band <= 2 ? Blocks.CALCITE : (band <= 6 ? Blocks.DIORITE : Blocks.STONE);
            case BASALT_SHIELD -> band < 2 ? Blocks.TUFF : (band <= 5 ? Blocks.BASALT : Blocks.SMOOTH_BASALT);
            case RED_OROGEN -> band < 3 ? Blocks.GRANITE : (band < 8 ? Blocks.STONE : Blocks.ANDESITE);
            case SLATE_HIGHLANDS -> band < 2 ? Blocks.DEEPSLATE : (band < 6 ? Blocks.TUFF : Blocks.STONE);
            case ALPINE_GRANITE -> band < 3 ? Blocks.ANDESITE : (band < 7 ? Blocks.GRANITE : Blocks.STONE);
        }).defaultBlockState();
    }

    static MarineKarst.Site nearby(TerrainEngine terrain, long seed, int x, int z) {
        return site(terrain, seed, Math.floorDiv(x, 1536), Math.floorDiv(z, 1536), x, z, 44);
    }

    static BlockState top(MarineKarst.Site site, int x, int y, int z) {
        return stratum(site, x, y, z);
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> boxes) {
        place(null, chunk, null, terrain, seed, boxes);
    }

    public static void place(
        WorldGenLevel level,
        ChunkAccess chunk,
        StructureManager structures,
        TerrainEngine terrain,
        long seed,
        List<BoundingBox> boxes
    ) {
        if (boxes != null && terrain.settings().oceanReworkEnabled()) {
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            MarineKarst.Site s = site(terrain, seed, Math.floorDiv(x0, 1536), Math.floorDiv(z0, 1536), x0 + 8, z0 + 8, 52);
            if (s != null) {
                // Chunk-invariant site protection: if any structure overlaps this site's footprint across any chunk,
                // every chunk intersecting the karst skips overhanging roof spans so pillars and arches never split.
                boolean siteProtected = level != null
                    ? siteOverlapsStructure(level, chunk, terrain, s)
                    : siteOverlapsBoxes(boxes, s);
                MutableBlockPos pos = new MutableBlockPos();

                for (int z = z0; z < z0 + 16; z++) {
                    for (int x = x0; x < x0 + 16; x++) {
                        TerrainEngine.Column c = terrain.sample(x, z);
                        MarineKarst.Span span = span(s, x, z, c);
                        if (span != null && (!siteProtected || span.low <= c.height() + 1) && c.height() > chunk.getMinY() && c.waterLevel() < chunk.getMaxY()) {
                            BlockState floor = chunk.getBlockState(pos.set(x, c.height(), z));
                            if (!floor.hasBlockEntity() && floor.getFluidState().isEmpty() && floor.isCollisionShapeFullBlock(chunk, pos)) {
                                int end = span.high;
                                boolean ok = true;
                                int plantTop = initialPlantTop(chunk, x, c.height() + 1, z, c.waterLevel(), pos);
                                if (plantTop >= c.height()) {
                                    boolean plantHit = plantTop >= span.low;
                                    if (plantHit) {
                                        end = Math.max(end, plantTop);
                                    }

                                    if (end + 1 < c.waterLevel()) {
                                        for (int y = c.height() + 1; y <= end + 1; y++) {
                                            BlockState state = chunk.getBlockState(pos.set(x, y, z));
                                            if (y <= plantTop && state.getFluidState().isSource()) {
                                                if (MarineDecorator.protectedAt(boxes, pos)) {
                                                    ok = false;
                                                    break;
                                                }
                                            } else if (!MarineDecorator.sourceWater(state) || MarineDecorator.protectedAt(boxes, pos)) {
                                                ok = false;
                                                break;
                                            }
                                        }

                                        if (ok) {
                                            if (plantHit) {
                                                for (int y = c.height() + 1; y <= plantTop; y++) {
                                                    if (y < span.low || y > span.high) {
                                                        chunk.setBlockState(pos.set(x, y, z), Blocks.WATER.defaultBlockState());
                                                    }
                                                }
                                            }

                                            for (int y = span.low; y <= span.high; y++) {
                                                chunk.setBlockState(pos.set(x, y, z), stratum(s, x, y, z));
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static int initialPlantTop(ChunkAccess chunk, int x, int y, int z, int water, MutableBlockPos p) {
        BlockState first = chunk.getBlockState(p.set(x, y, z));
        if (first.is(Blocks.SEAGRASS) || first.is(Blocks.KELP)) {
            return y;
        }

        if (first.is(Blocks.TALL_SEAGRASS)) {
            EnumProperty<DoubleBlockHalf> prop = BlockStateProperties.DOUBLE_BLOCK_HALF;
            DoubleBlockHalf lower = DoubleBlockHalf.LOWER;
            BlockState second = chunk.getBlockState(p.set(x, y + 1, z));
            return first.getValue(prop) == lower && second.is(Blocks.TALL_SEAGRASS) && second.getValue(prop) != lower ? y + 1 : Integer.MIN_VALUE;
        }

        if (!first.is(Blocks.KELP_PLANT)) {
            return y - 1;
        }

        for (int i = y + 1; i < water; i++) {
            BlockState state = chunk.getBlockState(p.set(x, i, z));
            if (state.is(Blocks.KELP)) {
                return i;
            }

            if (!state.is(Blocks.KELP_PLANT)) {
                break;
            }
        }

        return Integer.MIN_VALUE;
    }

    private static boolean siteOverlapsBoxes(List<BoundingBox> boxes, MarineKarst.Site s) {
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (boxOverlapsSite(b, s)) {
                return true;
            }
        }
        return false;
    }

    private static boolean boxOverlapsSite(BoundingBox b, MarineKarst.Site s) {
        return b.maxX() >= s.x - 46 && b.minX() <= s.x + 46
            && b.maxZ() >= s.z - 46 && b.minZ() <= s.z + 46
            && b.maxY() >= s.bed - 2 && b.minY() <= s.bed + s.rise + 2;
    }

    private static boolean siteOverlapsStructure(WorldGenLevel level, ChunkAccess localChunk, TerrainEngine terrain, MarineKarst.Site s) {
        // Every chunk with |(x0+8) - s.x| <= 52 is within Chebyshev chunk distance 3 of (s.x >> 4, s.z >> 4),
        // so scanRadius = 5 keeps every queried chunk within 5 + 3 = 8 of WorldGenRegion's STRUCTURE_STARTS window.
        int scanRadius = 5;
        int centerCx = Math.floorDiv(s.x, 16);
        int centerCz = Math.floorDiv(s.z, 16);
        int localCx = localChunk != null ? localChunk.getPos().x() : Integer.MIN_VALUE;
        int localCz = localChunk != null ? localChunk.getPos().z() : Integer.MIN_VALUE;
        for (int dz = -scanRadius; dz <= scanRadius; dz++) {
            int cz = centerCz + dz;
            for (int dx = -scanRadius; dx <= scanRadius; dx++) {
                int cx = centerCx + dx;
                ChunkAccess staged;
                if (localChunk != null && cx == localCx && cz == localCz) {
                    staged = localChunk;
                } else {
                    if (!level.hasChunk(cx, cz)) {
                        continue;
                    }
                    try {
                        staged = level.getChunk(cx, cz, ChunkStatus.STRUCTURE_STARTS, false);
                    } catch (ReportedException | IllegalStateException e) {
                        if (!StrataGenerator.isUnavailableChunkError(e)) {
                            throw e;
                        }
                        continue;
                    }
                }
                if (staged == null) {
                    continue;
                }
                Map<Structure, StructureStart> starts = staged.getAllStarts();
                if (starts.isEmpty()) {
                    continue;
                }
                for (StructureStart start : starts.values()) {
                    if (start == null || !start.isValid()) {
                        continue;
                    }
                    BoundingBox startBox = start.getBoundingBox();
                    if (startBox.maxX() < s.x - 62 || startBox.minX() > s.x + 62
                        || startBox.maxZ() < s.z - 62 || startBox.minZ() > s.z + 62) {
                        continue;
                    }
                    for (StructurePiece piece : start.getPieces()) {
                        BoundingBox b = piece.getBoundingBox();
                        if (piece instanceof RuinedPortalPiece && boxOverlapsSite(StrataGenerator.portalPlantHalo(b), s)) {
                            return true;
                        }
                        int minY = b.minY();
                        int maxY = b.maxY();
                        // Match StrataGenerator's deterministic seafloor expansion for un-snapped Shipwrecks & Ocean Ruins.
                        if (minY >= 85 && maxY <= 115) {
                            TerrainEngine.Column c = terrain.sample((b.minX() + b.maxX()) >> 1, (b.minZ() + b.maxZ()) >> 1);
                            if (c.seaWater() && c.height() < 60) {
                                minY = Math.min(minY, c.height() - 2);
                                maxY = Math.max(maxY, c.height() + 24);
                            }
                        }
                        if (b.maxX() >= s.x - 46 && b.minX() <= s.x + 46
                            && b.maxZ() >= s.z - 46 && b.minZ() <= s.z + 46
                            && maxY >= s.bed - 2 && minY <= s.bed + s.rise + 2) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private record Footprint(MarineKarst.Site owner, MarineKarst.Span[] stone) {
    }

    public enum Form {
        ARCH,
        GROTTO,
        TUNNEL,
        KARST,
        LABYRINTH;
    }

    public record Site(
        MarineKarst.Form form, int x, int bed, int z, long key, double cosine, double sine, double scale, int rise, TerrainEngine.GeologicalProvince province
    ) {
    }

    public record Span(int low, int high) {
    }
}
