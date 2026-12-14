package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Random;

/** A single 16 by 15 house inside its owner chunk, with the path facing downhill. */
record HillSite(int x, int y, int z, int turn) {
    static final int GRID = 6;

    static HillSite find(long seed, int cx, int cz, TerrainEngine terrain) {
        Random random = new Random(seed + Math.floorDiv(cx, GRID) * 341873128712L
            + Math.floorDiv(cz, GRID) * 132897987541L + 1643089);
        if (Math.floorMod(cx, GRID) != 1 + random.nextInt(GRID - 2)
            || Math.floorMod(cz, GRID) != 1 + random.nextInt(GRID - 2)) return null;
        int x = cx * 16 + 8, z = cz * 16 + 8;
        BiomeKind biome = terrain.surfaceBiome(x, z);
        if (biome != BiomeKind.PLAINS && biome != BiomeKind.MEADOW && biome != BiomeKind.FOREST
            && biome != BiomeKind.BIRCH_FOREST && biome != BiomeKind.FLOWER_FOREST) return null;
        for (int turn = 0; turn < 4; turn++) {
            HillSite site = new HillSite(x - (turn == 1 || turn == 2 ? 1 : 0), 0,
                z - (turn >= 2 ? 1 : 0), turn);
            int front = site.height(terrain, -2, -6);
            int back = site.height(terrain, 0, 6);
            if (front <= TerrainEngine.SEA_LEVEL || back - front < 3 || back - front > 7) continue;
            int grade = front;
            for (int i = -8; i < 0; i++) {
                grade = Math.max(grade, site.height(terrain, -2, i));
                grade = Math.max(grade, site.height(terrain, -3, i));
            }
            if (grade - front > 1 || back - grade < 3) continue;
            if (site.fits(terrain, grade)) return new HillSite(site.x, grade + 1, site.z, turn);
        }
        return null;
    }

    private boolean fits(TerrainEngine terrain, int grade) {
        for (int v = -8; v <= 6; v++) {
            for (int u = -8; u <= 7; u++) {
                boolean path = u == -3 || u == -2;
                if (v < -3 && !path) continue;
                if (v > 0 && (u < -6 || u > 5)) continue;
                int h = height(terrain, u, v);
                if (h < 0 || h < grade - 1 || h > grade + 7) return false;
                if (v < 0 && path && h > grade) return false;
                if (v <= 0 && h > grade + 2) return false;
            }
        }
        return true;
    }

    private int height(TerrainEngine terrain, int u, int v) {
        int dx = switch (turn) { case 0 -> u; case 1 -> -v; case 2 -> -u; default -> v; };
        int dz = switch (turn) { case 0 -> v; case 1 -> u; case 2 -> -v; default -> -u; };
        var col = terrain.sample(x + dx, z + dz);
        return col.waterLevel() > col.height() ? -1 : col.height();
    }
}