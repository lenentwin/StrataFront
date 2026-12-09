package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Deterministic, chunk-seamless iconic coastal rock formations spawned exclusively offshore
 * beneath dramatic >= 30 block coastal cliff drops (SEA_CLIFFS & WHITE_CLIFFS):
 * 1. Etretat Sea Arch ("Арка Этрета") — massive carved sea arch jutting from the cliff into the surf.
 * 2. Sail Rock ("Скала Парус") — tall, thin blade-like fin rock with a wave-cut opening near its base.
 * 3. Twelve Apostles ("Двенадцать Апостолов") — clustered vertical layered sea stacks with ledges.
 */
final class CoastalCliffDecorator {
    private static final int GRID = 96;
    private static final int REACH = 74;
    private static final int SNAP_MAX = 36;
    private static final int SEA = TerrainEngine.SEA_LEVEL;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private enum RockPalette { CHALK, SANDSTONE, COASTAL_STONE }

    private CoastalCliffDecorator() {}

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed, int x0, int z0) {
        double freq = Math.clamp(terrain.settings().option(WorldOption.COASTAL_FORMATION_FREQUENCY), 0.0, 3.0);
        if (freq <= 0.001) return;
        double heightMul = Math.clamp(terrain.settings().option(WorldOption.COASTAL_FORMATION_HEIGHT), 0.35, 3.0);
        int grid = (int) Math.clamp(Math.round(84.0 / Math.sqrt(Math.max(0.25, freq))), 48, 144);
        double spawnChance = Math.min(0.95, 0.78 * Math.sqrt(freq));

        // Ultra-fast skip: >95% of chunks have zero coastal cliff drop within full REACH + margin
        boolean nearCliff = false;
        for (int i = 0; i < 256; i += 4) {
            if (columns[i].terrainColumn().coastalDrop() >= 26.0) {
                nearCliff = true;
                break;
            }
        }
        if (!nearCliff) {
            int probe = REACH + 8;
            if (terrain.coastalCliffDropAt(x0 - probe, z0) < 26.0
                && terrain.coastalCliffDropAt(x0 + 15 + probe, z0) < 26.0
                && terrain.coastalCliffDropAt(x0, z0 - probe) < 26.0
                && terrain.coastalCliffDropAt(x0, z0 + 15 + probe) < 26.0
                && terrain.coastalCliffDropAt(x0 - probe, z0 - probe) < 26.0
                && terrain.coastalCliffDropAt(x0 + 15 + probe, z0 - probe) < 26.0
                && terrain.coastalCliffDropAt(x0 - probe, z0 + 15 + probe) < 26.0
                && terrain.coastalCliffDropAt(x0 + 15 + probe, z0 + 15 + probe) < 26.0) {
                return;
            }
        }

        int gx0 = Math.floorDiv(x0 - REACH, grid);
        int gx1 = Math.floorDiv(x0 + 15 + REACH, grid);
        int gz0 = Math.floorDiv(z0 - REACH, grid);
        int gz1 = Math.floorDiv(z0 + 15 + REACH, grid);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 4;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x3e7a41c9L, gx, gz);
                if (TerrainNoise.unit(bits) > spawnChance) continue;

                int margin = Math.min(12, Math.max(6, grid / 7));
                int rx = gx * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * Math.max(1, grid - margin * 2));
                int rz = gz * grid + margin + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * Math.max(1, grid - margin * 2));

                double drop = terrain.coastalCliffDropAt(rx, rz);
                if (drop < 26.0) continue;

                // Outward sea normal from inland gradient
                double dInX = terrain.inlandAt(rx + 12, rz) - terrain.inlandAt(rx - 12, rz);
                double dInZ = terrain.inlandAt(rx, rz + 12) - terrain.inlandAt(rx, rz - 12);
                double grad = Math.hypot(dInX, dInZ);
                if (grad < 1e-6) continue;
                double seaX = -dInX / grad;
                double seaZ = -dInZ / grad;
                double tanX = -seaZ;
                double tanZ = seaX;

                // Walk directly along the sea normal (up to +-SNAP_MAX) to snap onto the EXACT height == SEA waterline.
                int h0 = terrain.sample(rx, rz).height();
                int dir = h0 >= SEA ? 1 : -1;
                int ax = rx;
                int az = rz;
                boolean snapped = false;
                for (int s = 0; s <= SNAP_MAX; s += 4) {
                    int px = (int) Math.round(rx + seaX * dir * s);
                    int pz = (int) Math.round(rz + seaZ * dir * s);
                    int h = terrain.sample(px, pz).height();
                    if ((dir > 0 && h < SEA) || (dir < 0 && h >= SEA)) {
                        ax = px;
                        az = pz;
                        snapped = true;
                        break;
                    }
                }
                if (!snapped) continue;

                // Confirm open water seaward (height < SEA, including gentle shallow shelves at height == 62)
                TerrainEngine.Column midSeaCol = terrain.sample(
                    (int) Math.round(ax + seaX * 20), (int) Math.round(az + seaZ * 20));
                if (midSeaCol.height() >= SEA) continue;
                TerrainEngine.Column anchorCol = terrain.sample(ax, az);

                // Confirm towering cliff wall inland (sampled at 32 & 64 blocks behind waterline) and pick matching rock palette
                TerrainEngine.Column landNear = terrain.sample(
                    (int) Math.round(ax - seaX * 32), (int) Math.round(az - seaZ * 32));
                TerrainEngine.Column landFar = terrain.sample(
                    (int) Math.round(ax - seaX * 64), (int) Math.round(az - seaZ * 64));
                TerrainEngine.Column landCol = landFar.height() > landNear.height() ? landFar : landNear;
                if (landCol.height() < SEA + 16) continue;

                RockPalette palette = pickPalette(landCol);
                int cliffH = (int) Math.clamp(Math.round(drop * (0.90 + 0.30 * TerrainNoise.unit(TerrainNoise.mix(bits + 3))) * heightMul), 26, 88);

                int formation;
                if (palette == RockPalette.CHALK) {
                    // White Cliffs heavily favor iconic Etretat sea arches + chalk stacks
                    formation = TerrainNoise.unit(TerrainNoise.mix(bits + 4)) < 0.58 ? 0 : 2;
                } else {
                    formation = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 4), 3L);
                }

                // Etretat Arch must anchor right near the shoreline
                if (formation == 0 && (anchorCol.height() > SEA + 8 || anchorCol.height() < SEA - 8)) {
                    formation = 2;
                }
                // Sail Rock must sit cleanly offshore in open surf (never embedded inside the cliff)
                if (formation == 1) {
                    TerrainEngine.Column sailCol = terrain.sample(
                        (int) Math.round(ax + seaX * 18), (int) Math.round(az + seaZ * 18));
                    TerrainEngine.Column sailBack = terrain.sample(
                        (int) Math.round(ax + seaX * 8), (int) Math.round(az + seaZ * 8));
                    if (sailCol.height() >= SEA || sailBack.height() > SEA + 2) {
                        formation = 2;
                    }
                }

                switch (formation) {
                    case 0 -> buildEtretatArch(chunk, ax, az, seaX, seaZ, tanX, tanZ, cliffH, palette, bits, x0, z0, minY, maxY, pos);
                    case 1 -> buildSailRock(chunk, ax, az, seaX, seaZ, tanX, tanZ, cliffH, palette, bits, x0, z0, minY, maxY, pos);
                    default -> buildTwelveApostles(chunk, ax, az, seaX, seaZ, tanX, tanZ, cliffH, palette, bits, x0, z0, minY, maxY, pos);
                }
            }
        }
    }

    /** Etretat ("Арка Этрета"): dramatic jutting sea arch with high hollow wave-cut vault & mossy cap. */
    private static void buildEtretatArch(ChunkAccess chunk, int ax, int az, double seaX, double seaZ,
                                         double tanX, double tanZ, int height, RockPalette palette, long bits,
                                         int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        double length = 24.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 10)) * 12.0;
        double halfThick = 5.2 + TerrainNoise.unit(TerrainNoise.mix(bits + 11)) * 2.4;
        double baseY = SEA - 12;
        double topY = Math.min(maxY, SEA + height);
        double archStart = length * 0.22;
        double archEnd = length * 0.78;
        double archMid = (archStart + archEnd) * 0.5;
        double archHalfSpan = (archEnd - archStart) * 0.5;
        double archVaultTop = SEA + height * 0.62;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double dx = wx - ax;
                double dz = wz - az;
                double along = dx * seaX + dz * seaZ; // 0 = cliff side, length = outer sea pier
                if (along < -6.0 || along > length + 6.0) continue;
                double across = dx * tanX + dz * tanZ;
                if (Math.abs(across) > halfThick + 4.5) continue;

                double normAlong = Math.clamp(along / length, 0.0, 1.0);
                double roofSlope = topY - normAlong * (height * 0.16)
                    + TerrainNoise.simplex(bits + 12, wx, wz, 11.0) * 2.4;
                double wallWarp = TerrainNoise.simplex(bits + 13, wx, wz, 9.0) * 1.9;
                // Slightly broader cliff buttress and outer sea pillar (buttress pier)
                double pierBoost = (normAlong < 0.20 || normAlong > 0.80) ? 1.8 : 0.0;
                double localHalfW = halfThick + pierBoost + wallWarp;
                if (along < 0) localHalfW *= Math.max(0.0, 1.0 + along / 6.0);
                if (along > length) localHalfW *= Math.max(0.0, 1.0 - (along - length) / 5.5);
                if (Math.abs(across) > localHalfW + 1.4) continue;

                int yHi = Math.min(maxY, (int) Math.floor(roofSlope));
                int yLo = Math.max(minY, (int) Math.floor(baseY));
                for (int y = yLo; y <= yHi; y++) {
                    double yT = (y - SEA) / (double) Math.max(1, height);
                    double waveUndercut = Math.abs(y - SEA) < 4 ? -0.9 * (1.0 - Math.abs(y - SEA) / 4.0) : 0.0;
                    double strata = Math.sin(y * 0.65 + (bits & 15)) * 0.45;
                    double taper = (1.0 - Math.max(0.0, yT) * 0.24) * localHalfW + waveUndercut + strata;
                    if (Math.abs(across) > taper) continue;

                    // Carve the iconic tall parabolic Etretat wave arch through the offshore middle span only
                    double u = (along - archMid) / archHalfSpan;
                    if (along >= 3.5 && Math.abs(u) < 1.0) {
                        double holeTop = SEA - 2 + (archVaultTop - (SEA - 2)) * Math.pow(1.0 - u * u, 0.62)
                            + TerrainNoise.simplex(bits + 14, wx + y * 0.2, wz - y * 0.2, 6.5) * 1.2;
                        if (y < holeTop) {
                            if (y > SEA) chunk.setBlockState(pos.set(wx, y, wz), AIR);
                            continue;
                        }
                    }

                    boolean cap = (y == yHi && y > SEA + 10);
                    chunk.setBlockState(pos.set(wx, y, wz), rockAt(palette, wx, y, wz, cap, bits));
                }
            }
        }
    }

    /** Sail Rock ("Скала Парус"): tall, remarkably thin coastal fin standing upright in the surf with a hole near its base. */
    private static void buildSailRock(ChunkAccess chunk, int ax, int az, double seaX, double seaZ,
                                      double tanX, double tanZ, int height, RockPalette palette, long bits,
                                      int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        double cx = ax + seaX * 18.0;
        double cz = az + seaZ * 18.0;
        double halfLen = 10.5 + TerrainNoise.unit(TerrainNoise.mix(bits + 21)) * 4.5;
        double halfThick = 1.9 + TerrainNoise.unit(TerrainNoise.mix(bits + 22)) * 0.9; // razor-thin sail profile!
        int sailH = (int) Math.clamp(Math.round(height * 0.94), 24, 72);
        double holeCenterAlong = (TerrainNoise.unit(TerrainNoise.mix(bits + 23)) - 0.5) * 4.0;
        double holeCenterY = SEA + 3.5;
        double holeRadX = 2.6;
        double holeRadY = 3.2;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                double dx = wx - cx;
                double dz = wz - cz;
                // Orient fin parallel/slightly angled perpendicular to coastline like real Skala Parus
                double along = dx * seaX + dz * seaZ;
                double across = dx * tanX + dz * tanZ;
                if (Math.abs(along) > halfLen + 3.0 || Math.abs(across) > halfThick + 3.5) continue;

                double normA = along / halfLen;
                // Slightly asymmetric sharp trapezoidal sail crest
                double crestProfile = Math.pow(Math.max(0.0, 1.0 - normA * normA * 0.85), 0.35)
                    * (1.0 - 0.18 * normA);
                int yHi = Math.min(maxY, SEA + (int) Math.floor(sailH * crestProfile
                    + TerrainNoise.simplex(bits + 24, wx, wz, 7.0) * 1.6));
                int yLo = Math.max(minY, SEA - 11);

                for (int y = yLo; y <= yHi; y++) {
                    double yT = Math.max(0.0, (y - SEA) / (double) Math.max(1, sailH));
                    double sway = TerrainNoise.simplex(bits + 25, along * 0.2, y * 0.15, 4.0) * 0.65;
                    double baseFlare = y < SEA + 3 ? (SEA + 3 - y) * 0.18 : 0.0;
                    double localThick = Math.max(0.95, halfThick * (1.0 - yT * 0.42) + baseFlare
                        + Math.sin(y * 0.85) * 0.25);
                    if (Math.abs(across - sway) > localThick) continue;

                    // Authentic wave-cut circular window near the lower sail center
                    double hx = (along - holeCenterAlong) / holeRadX;
                    double hy = (y - holeCenterY) / holeRadY;
                    if (hx * hx + hy * hy < 1.0) continue;

                    boolean cap = (y == yHi && y > SEA + 12 && Math.abs(across) < 0.9);
                    chunk.setBlockState(pos.set(wx, y, wz), rockAt(palette, wx, y, wz, cap, bits));
                }
            }
        }
    }

    /** Twelve Apostles ("Двенадцать Апостолов"): cluster of 3-5 layered vertical sea stacks standing offshore. */
    private static void buildTwelveApostles(ChunkAccess chunk, int ax, int az, double seaX, double seaZ,
                                            double tanX, double tanZ, int height, RockPalette palette, long bits,
                                            int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int stackCount = 3 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 30), 3L); // 3..5 stacks
        for (int s = 0; s < stackCount; s++) {
            long sb = TerrainNoise.mix(bits + 100L + s * 37L);
            double alongSea = 8.0 + TerrainNoise.unit(sb) * 20.0;
            double alongCoast = ((s - (stackCount - 1) * 0.5) * 11.5) + (TerrainNoise.unit(TerrainNoise.mix(sb + 1)) - 0.5) * 5.0;
            double sx = ax + seaX * alongSea + tanX * alongCoast;
            double sz = az + seaZ * alongSea + tanZ * alongCoast;
            double rx = 3.2 + TerrainNoise.unit(TerrainNoise.mix(sb + 2)) * 3.6;
            double rz = 2.8 + TerrainNoise.unit(TerrainNoise.mix(sb + 3)) * 3.2;
            int maxR = (int) Math.ceil(Math.max(rx, rz) + 4.0);
            if (sx + maxR < x0 || sx - maxR > x0 + 15 || sz + maxR < z0 || sz - maxR > z0 + 15) continue;

            int stackH = (int) Math.clamp(Math.round(height * (0.56 + 0.44 * TerrainNoise.unit(TerrainNoise.mix(sb + 4)))), 18, 76);
            int minLx = Math.max(0, (int) Math.floor(sx - maxR) - x0);
            int maxLx = Math.min(15, (int) Math.ceil(sx + maxR) - x0);
            int minLz = Math.max(0, (int) Math.floor(sz - maxR) - z0);
            int maxLz = Math.min(15, (int) Math.ceil(sz + maxR) - z0);

            for (int lz = minLz; lz <= maxLz; lz++) {
                int wz = z0 + lz;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int wx = x0 + lx;
                    double dx = (wx - sx) / rx;
                    double dz = (wz - sz) / rz;
                    double rough = TerrainNoise.simplex(sb + 5, wx, wz, 6.5) * 0.24;
                    double d = Math.hypot(dx, dz) + rough;
                    if (d > 1.38) continue;

                    double flatCrown = d < 0.72 ? 1.0 : Math.max(0.0, 1.0 - (d - 0.72) / 0.55);
                    int yHi = Math.min(maxY, SEA + (int) Math.floor(stackH * (0.88 + 0.12 * flatCrown)
                        + TerrainNoise.simplex(sb + 6, wx, wz, 5.0) * 1.4));
                    int yLo = Math.max(minY, SEA - 12);

                    for (int y = yLo; y <= yHi; y++) {
                        double yT = Math.max(0.0, (y - SEA) / (double) Math.max(1, stackH));
                        // Wave-cut notch at sea level + stepped horizontal bedding ledges
                        double notch = Math.abs(y - SEA) < 3 ? -0.18 * (1.0 - Math.abs(y - SEA) / 3.0) : 0.0;
                        double baseShelf = y < SEA - 2 ? 0.26 * Math.min(1.0, (SEA - 2 - y) / 6.0) : 0.0;
                        double strata = Math.sin(y * 0.58 + (sb & 7)) * 0.09;
                        double lim = 1.0 - yT * 0.22 + notch + baseShelf + strata;
                        if (d <= lim) {
                            boolean cap = (y == yHi && y > SEA + 10);
                            chunk.setBlockState(pos.set(wx, y, wz), rockAt(palette, wx, y, wz, cap, sb));
                        }
                    }
                }
            }
        }
    }

    private static RockPalette pickPalette(TerrainEngine.Column col) {
        if (col.biome() == BiomeKind.WHITE_CLIFFS) return RockPalette.CHALK;
        if (col.biome() == BiomeKind.DESERT || col.biome() == BiomeKind.BADLANDS
            || col.biome() == BiomeKind.BRYCE_HOODOOS || col.biome() == BiomeKind.SAVANNA
            || (col.temperature() > 0.42 && col.humidity() < -0.05)) {
            return RockPalette.SANDSTONE;
        }
        return RockPalette.COASTAL_STONE;
    }

    private static BlockState rockAt(RockPalette palette, int x, int y, int z, boolean topCap, long seed) {
        long h = TerrainNoise.mix(seed ^ x * 0x9e3779b97f4a7c15L ^ y * 0xbf58476d1ce4e5b9L ^ z * 0x94d049bb133111ebL);
        int pick = (int) (h & 7L);
        if (topCap) {
            return switch (palette) {
                case CHALK -> pick < 5 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                case SANDSTONE -> pick < 4 ? Blocks.PACKED_MUD.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
                case COASTAL_STONE -> pick < 4 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState();
            };
        }
        int band = Math.floorMod(y, 10);
        return switch (palette) {
            case CHALK -> band == 0 ? Blocks.TUFF.defaultBlockState()
                : (band % 3 == 0 || pick == 0 ? Blocks.DIORITE.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
            case SANDSTONE -> band <= 1 ? Blocks.PACKED_MUD.defaultBlockState()
                : (band == 2 ? Blocks.TERRACOTTA.defaultBlockState()
                    : (band == 5 ? Blocks.SMOOTH_SANDSTONE.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState()));
            case COASTAL_STONE -> band <= 1 ? Blocks.TUFF.defaultBlockState()
                : (band <= 4 || pick < 2 ? Blocks.ANDESITE.defaultBlockState()
                    : (y <= SEA + 2 && pick >= 5 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.STONE.defaultBlockState()));
        };
    }
}
