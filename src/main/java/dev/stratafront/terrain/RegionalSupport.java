package dev.stratafront.terrain;

final class RegionalSupport {
    private final int widthRadius;
    private final int areaRadius;

    RegionalSupport(double width, double area) {
        this.widthRadius = (int)Math.round(Math.clamp(width, 0.0, 512.0) * 0.5);
        this.areaRadius = (int)Math.round(Math.sqrt(Math.clamp(area, 0.0, 262144.0) / Math.PI));
    }

    static RegionalSupport optional(TerrainSettings s) {
        if (!s.regionalIdentityEnabled()) {
            return null;
        }

        double w = s.option(WorldOption.MIN_BIOME_WIDTH);
        double a = s.option(WorldOption.MIN_BIOME_AREA);
        return !(w >= 1.0) && !(a >= 1.0) ? null : new RegionalSupport(w, a);
    }

    private static double radiusFactor(BiomeKind kind) {
        return switch (kind) {
            case BIRCH_FOREST, FLOWER_FOREST, CHERRY_GROVE, GROVE -> 0.6;
            case FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, JUNGLE, BAMBOO_JUNGLE, MEADOW, SHIELD -> 0.85;
            case PLAINS, DESERT, SAVANNA, SNOWY_PLAINS, BADLANDS, WOODED_BADLANDS -> 1.0;
            case TSINGY_SPIRES -> 0.74;
            default -> 0.0;
        };
    }

    BiomeKind refine(int x, int z, BiomeKind base, double ecotone, RegionalSupport.Probe probe) {
        if (!(ecotone < 0.37) && base != BiomeKind.TSINGY_SPIRES) {
            double factor = radiusFactor(base);
            if (factor == 0.0) {
                return base;
            }

            int w = (int)Math.round(factor * this.widthRadius);
            int a = (int)Math.round(factor * this.areaRadius);
            if (w >= 1) {
                BiomeKind leader = ring(x, z, w, base, true, probe);
                if (leader != base) {
                    return leader;
                }
            }

            return a >= 1 && a != w ? ring(x, z, a, base, false, probe) : base;
        } else {
            return base;
        }
    }

    private static boolean touchesWithoutCut(int x, int z, BiomeKind base, BiomeKind winner, RegionalSupport.Probe probe) {
        int dx = 0;
        int dz = 0;
        int n = 0;
        int v = 0;

        for (int i = 0; i < 4; i++) {
            int u = i == 0 ? 1 : (i == 2 ? -1 : 0);
            int w = i == 1 ? 1 : (i == 3 ? -1 : 0);
            BiomeKind b = probe.at(x + u, z + w).biome();
            if (b == base) {
                dx += u;
                dz += w;
                n++;
            }

            if (b == winner) {
                v++;
            }
        }

        return v != 0 && n <= 2 ? n <= 1 || v == 2 && dx != 0 && dz != 0 && probe.at(x + dx, z + dz).biome() == base : false;
    }

    private static BiomeKind ring(int x, int z, int r, BiomeKind base, boolean width, RegionalSupport.Probe probe) {
        int d = Math.max(1, (int)Math.round(r * 0.7071067811865476));
        BiomeKind[] votes = new BiomeKind[8];
        int own = 0;

        for (int i = 0; i < 8; i++) {
            int dx = switch (i) {
                case 0 -> r;
                case 1, 7 -> d;
                default -> 0;
                case 3, 5 -> -d;
                case 4 -> -r;
            };

            int dz = switch (i) {
                case 1, 3 -> d;
                case 2 -> r;
                default -> 0;
                case 5, 7 -> -d;
                case 6 -> -r;
            };
            TerrainEngine.Column c = probe.at(x + dx, z + dz);
            if (!c.river() && !c.lake() && c.waterLevel() < c.height() && !(c.riverInfluence() > 0.15) && !(c.lakeInfluence() > 0.1) && c.height() >= 67) {
                votes[i] = c.biome();
                if (votes[i] == base) {
                    if (++own >= (width ? 4 : 3)) {
                        return base;
                    }

                    if (width && i >= 4 && votes[i - 4] == base && own >= 3) {
                        return base;
                    }
                }
            }
        }

        for (int i = 0; i < 4; i++) {
            BiomeKind winner = votes[i];
            if (winner != null && winner != base && winner != BiomeKind.TSINGY_SPIRES && radiusFactor(winner) != 0.0) {
                int agreement = 1;

                for (int j = i + 1; j < votes.length; j++) {
                    if (votes[j] == winner) {
                        agreement++;
                    }
                }

                if (agreement >= 5 && touchesWithoutCut(x, z, base, winner, probe)) {
                    return winner;
                }
            }
        }

        return base;
    }

    interface Probe {
        TerrainEngine.Column at(int var1, int var2);
    }
}
