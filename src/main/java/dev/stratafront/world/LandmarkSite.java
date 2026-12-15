package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Deterministic site selection for standalone 0.17.0 landmarks that fit inside a 3x3 chunk write window:
 * Old Ferry (№14, dry riverbank landing facing open river water) and Caravanserai (№15, arid terrace).
 */
record LandmarkSite(Kind kind, int ownerCx, int ownerCz, int x, int y, int z, int turn) {
    static final int FERRY_GRID = 10;
    static final int CARAVANSERAI_GRID = 20;

    private static final int[] FERRY_OFFSETS = { 0, -4, 4, -6, 6 };

    enum Kind {
        OLD_FERRY("stratafront_wgo:settlements/old_ferry", 8, 7, 8, -3, 2, 4, 9),
        CARAVANSERAI("stratafront_wgo:settlements/caravanserai", 17, 8, 23, -8, -11, 8, 11);

        final String templateId;
        final int sx, sy, sz;
        final int minU, minV, maxU, maxV;

        Kind(String templateId, int sx, int sy, int sz, int minU, int minV, int maxU, int maxV) {
            this.templateId = templateId;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.minU = minU;
            this.minV = minV;
            this.maxU = maxU;
            this.maxV = maxV;
        }
    }

    static LandmarkSite nearbyFerry(long seed, ChunkPos chunk, TerrainEngine terrain) {
        int gi = Math.floorDiv(chunk.x(), FERRY_GRID);
        int gj = Math.floorDiv(chunk.z(), FERRY_GRID);
        Random random = new Random(seed + gi * 341873128712L + gj * 132897987541L + 3184921L);
        int cx = gi * FERRY_GRID + 1 + random.nextInt(FERRY_GRID - 2);
        int cz = gj * FERRY_GRID + 1 + random.nextInt(FERRY_GRID - 2);
        if (Math.abs(cx - chunk.x()) > 1 || Math.abs(cz - chunk.z()) > 1) return null;
        if (!SettlementLayouts.passesFrequency(terrain.settings().landmarkFrequency(), seed, cx, cz,
                SettlementLayouts.FERRY_SALT)) {
            return null;
        }
        return findFerryAt(cx, cz, terrain);
    }

    static LandmarkSite findFerryAtCell(long seed, int gi, int gj, TerrainEngine terrain) {
        Random random = new Random(seed + gi * 341873128712L + gj * 132897987541L + 3184921L);
        int cx = gi * FERRY_GRID + 1 + random.nextInt(FERRY_GRID - 2);
        int cz = gj * FERRY_GRID + 1 + random.nextInt(FERRY_GRID - 2);
        if (!SettlementLayouts.passesFrequency(terrain.settings().landmarkFrequency(), seed, cx, cz,
                SettlementLayouts.FERRY_SALT)) {
            return null;
        }
        return findFerryAt(cx, cz, terrain);
    }

    static LandmarkSite findFerryAt(int cx, int cz, TerrainEngine terrain) {
        int midX = cx * 16 + 8;
        int midZ = cz * 16 + 8;
        if (!nearRiver(terrain, midX, midZ)) return null;
        for (int oz : FERRY_OFFSETS) {
            for (int ox : FERRY_OFFSETS) {
                int px = midX + ox;
                int pz = midZ + oz;
                BiomeKind biome = terrain.surfaceBiome(px, pz);
                if (!isFerryBiome(biome)) continue;
                for (int turn = 0; turn < 4; turn++) {
                    LandmarkSite candidate = surveyFerry(cx, cz, px, pz, turn, terrain);
                    if (candidate != null) return candidate;
                }
            }
        }
        return null;
    }

    private static boolean nearRiver(TerrainEngine terrain, int x, int z) {
        for (int[] d : new int[][]{{0, 0}, {10, 0}, {-10, 0}, {0, 10}, {0, -10}}) {
            var col = terrain.sample(x + d[0], z + d[1]);
            if (col.river() || col.riverInfluence() > 0.05 || col.biome() == BiomeKind.RIVER) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFerryBiome(BiomeKind biome) {
        return biome == BiomeKind.PLAINS
            || biome == BiomeKind.MEADOW || biome == BiomeKind.FOREST
            || biome == BiomeKind.BIRCH_FOREST || biome == BiomeKind.DARK_FOREST
            || biome == BiomeKind.FLOWER_FOREST || biome == BiomeKind.DAPPLED_FOREST
            || biome == BiomeKind.TAIGA || biome == BiomeKind.OLD_GROWTH_PINE_TAIGA
            || biome == BiomeKind.SAVANNA || biome == BiomeKind.RIVER || biome == BiomeKind.SWAMP;
    }

    private static LandmarkSite surveyFerry(int cx, int cz, int px, int pz, int turn, TerrainEngine terrain) {
        int waterY = Integer.MIN_VALUE;
        boolean hasRiverWater = false;
        for (int u : new int[]{-1, 0, 2}) {
            for (int v : new int[]{-4, -3, -2}) {
                var col = terrain.sample(px + rotX(u, v, turn), pz + rotZ(u, v, turn));
                if (col.waterLevel() <= col.height()) return null;
                if (waterY == Integer.MIN_VALUE) waterY = col.waterLevel();
                else if (col.waterLevel() != waterY) return null;
                if (col.river() || col.biome() == BiomeKind.RIVER) hasRiverWater = true;
            }
        }
        if (!hasRiverWater || waterY < TerrainEngine.SEA_LEVEL - 8) return null;
        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        for (int u = -3; u <= 4; u++) {
            for (int v = 2; v <= 9; v++) {
                var col = terrain.sample(px + rotX(u, v, turn), pz + rotZ(u, v, turn));
                if (col.waterLevel() > col.height()) return null;
                int h = col.height();
                if (h < waterY || h > waterY + 2) return null;
                minH = Math.min(minH, h);
                maxH = Math.max(maxH, h);
                if (maxH - minH > 2) return null;
            }
        }
        // Shore apron (v=0..1) must stay clear and below wall height.
        for (int u : new int[]{0, 1}) {
            var shore = terrain.sample(px + rotX(u, 1, turn), pz + rotZ(u, 1, turn));
            if (shore.height() > maxH + 1) return null;
        }
        return new LandmarkSite(Kind.OLD_FERRY, cx, cz, px, maxH + 1, pz, turn);
    }

    static LandmarkSite nearbyCaravanserai(long seed, ChunkPos chunk, TerrainEngine terrain) {
        int gi = Math.floorDiv(chunk.x(), CARAVANSERAI_GRID);
        int gj = Math.floorDiv(chunk.z(), CARAVANSERAI_GRID);
        Random random = new Random(seed + gi * 341873128712L + gj * 132897987541L + 6291463L);
        int cx = gi * CARAVANSERAI_GRID + 1 + random.nextInt(CARAVANSERAI_GRID - 2);
        int cz = gj * CARAVANSERAI_GRID + 1 + random.nextInt(CARAVANSERAI_GRID - 2);
        int turn = random.nextInt(4);
        if (Math.abs(cx - chunk.x()) > 1 || Math.abs(cz - chunk.z()) > 1) return null;
        if (!SettlementLayouts.passesFrequency(terrain.settings().landmarkFrequency(), seed, cx, cz,
                SettlementLayouts.CARAVANSERAI_SALT)) {
            return null;
        }
        return findCaravanseraiAt(cx, cz, turn, terrain);
    }

    static LandmarkSite findCaravanseraiAtCell(long seed, int gi, int gj, TerrainEngine terrain) {
        Random random = new Random(seed + gi * 341873128712L + gj * 132897987541L + 6291463L);
        int cx = gi * CARAVANSERAI_GRID + 1 + random.nextInt(CARAVANSERAI_GRID - 2);
        int cz = gj * CARAVANSERAI_GRID + 1 + random.nextInt(CARAVANSERAI_GRID - 2);
        int turn = random.nextInt(4);
        if (!SettlementLayouts.passesFrequency(terrain.settings().landmarkFrequency(), seed, cx, cz,
                SettlementLayouts.CARAVANSERAI_SALT)) {
            return null;
        }
        return findCaravanseraiAt(cx, cz, turn, terrain);
    }

    static LandmarkSite findCaravanseraiAt(int cx, int cz, int turn, TerrainEngine terrain) {
        int x = cx * 16 + 8;
        int z = cz * 16 + 8;
        BiomeKind biome = terrain.surfaceBiome(x, z);
        if (biome != BiomeKind.DESERT && biome != BiomeKind.SAVANNA
            && biome != BiomeKind.BADLANDS && biome != BiomeKind.WOODED_BADLANDS) {
            return null;
        }
        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        // Fast coarse corner check first
        for (int u : new int[]{-8, 0, 8}) {
            for (int v : new int[]{-11, 0, 11}) {
                var col = terrain.sample(x + rotX(u, v, turn), z + rotZ(u, v, turn));
                if (col.waterLevel() > col.height() || col.height() <= TerrainEngine.SEA_LEVEL) return null;
                minH = Math.min(minH, col.height());
                maxH = Math.max(maxH, col.height());
                if (maxH - minH > 3) return null;
            }
        }
        for (int u = -8; u <= 8; u++) {
            for (int v = -11; v <= 11; v++) {
                var col = terrain.sample(x + rotX(u, v, turn), z + rotZ(u, v, turn));
                if (col.waterLevel() > col.height() || col.height() <= TerrainEngine.SEA_LEVEL) return null;
                minH = Math.min(minH, col.height());
                maxH = Math.max(maxH, col.height());
                if (maxH - minH > 3) return null;
            }
        }
        for (int v : new int[]{-13, 13}) {
            for (int u = -1; u <= 1; u++) {
                var col = terrain.sample(x + rotX(u, v, turn), z + rotZ(u, v, turn));
                if (col.waterLevel() > col.height() || Math.abs(col.height() - maxH) > 3) return null;
            }
        }
        return new LandmarkSite(Kind.CARAVANSERAI, cx, cz, x, maxH + 1, z, turn);
    }

    static int rotX(int u, int v, int turn) {
        return switch (turn & 3) { case 1 -> -v; case 2 -> -u; case 3 -> v; default -> u; };
    }

    static int rotZ(int u, int v, int turn) {
        return switch (turn & 3) { case 1 -> u; case 2 -> -v; case 3 -> -u; default -> v; };
    }

    BlockPos offset(int u, int dy, int v) {
        return new BlockPos(x + rotX(u, v, turn), y + dy, z + rotZ(u, v, turn));
    }

    BoundingBox bounds() {
        return BoundingBox.fromCorners(
            offset(kind.minU, -1, kind.minV),
            offset(kind.maxU, kind.sy - 2, kind.maxV));
    }
}
