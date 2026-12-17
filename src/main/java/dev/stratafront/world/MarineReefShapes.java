package dev.stratafront.world;

import dev.stratafront.terrain.TerrainNoise;
import java.util.LinkedHashSet;
import java.util.List;

final class MarineReefShapes {
    private MarineReefShapes() {
    }

    static List<MarineReefShapes.Voxel> shape(MarineReefShapes.Shape s, long bits) {
        LinkedHashSet<MarineReefShapes.Voxel> set = new LinkedHashSet<>();
        boolean wide = (bits & 4L) != 0L;
        int h = wide ? 3 : 2;
        long other = TerrainNoise.mix(bits);
        switch (s) {
            case BRANCH:
                spine(set, h);

                for (int i = 0; i < 4; i++) {
                    if (i == 0 || (other >>> i & 1L) != 0L) {
                        int[] d = direction(i);
                        int y = h - (i & 1);
                        p(set, d[0], y, d[1]);
                        p(set, d[0], y + 1, d[1]);
                        if (wide && (i & 1) == 0) {
                            p(set, 2 * d[0], y + 1, 2 * d[1]);
                            p(set, 2 * d[0], y + 2, 2 * d[1]);
                        }
                    }
                }
                break;
            case DOME:
                spine(set, h);

                for (int z = -1; z <= 1; z++) {
                    for (int x = -1; x <= 1; x++) {
                        if (x == 0 || z == 0 || wide) {
                            p(set, x, 1, z);
                        }

                        if (Math.abs(x) + Math.abs(z) <= 1) {
                            p(set, x, 2, z);
                        }
                    }
                }

                if (wide) {
                    for (int i = 0; i < 3; i++) {
                        int[] d = direction(i);
                        p(set, 2 * d[0], 1, 2 * d[1]);
                    }
                }
                break;
            case SHELF:
                spine(set, h);

                for (int z = -1; z <= 1; z++) {
                    for (int x = -2; x <= 2; x++) {
                        if (Math.abs(x) + Math.abs(z) <= 2) {
                            p(set, x, 1, z);
                        }

                        if (Math.abs(x) + Math.abs(z) <= 1 || wide && x == 1 && z == -1) {
                            p(set, x, h, z);
                        }
                    }
                }
                break;
            case MOUND:
                spine(set, 2);

                for (int z = -2; z <= 2; z++) {
                    for (int x = -2; x <= 2; x++) {
                        int distance = Math.abs(x) + Math.abs(z);
                        if (distance <= 2) {
                            p(set, x, 1, z);
                        }

                        if (distance == 1 && (TerrainNoise.mix(bits + 13L * x + 17L * z) & 3L) != 0L) {
                            p(set, x, 2, z);
                        }
                    }
                }

                if (wide) {
                    p(set, 0, 3, 0);
                }
                break;
            case SPIRE:
                spine(set, 2);
                p(set, 1, 1, 0);
                p(set, 1, 2, 0);
                p(set, 1, 3, 0);
                if (wide) {
                    p(set, 1, 4, 0);
                    p(set, 1, 4, 1);
                }
                break;
            case SINGLE:
                spine(set, wide ? 1 : 0);
                if (wide) {
                    p(set, 1, 1, 0);
                }
        }

        return set.stream().map(v -> rotate(v, (int)(bits & 3L))).toList();
    }

    static List<MarineReefShapes.Voxel> gardenShape(MarineReefShapes.Shape type, long bits) {
        LinkedHashSet<MarineReefShapes.Voxel> set = new LinkedHashSet<>(shape(type, bits | 4L));
        if (type == MarineReefShapes.Shape.SINGLE) {
            return List.copyOf(set);
        }

        int angle = (int)(bits & 3L);
        int reverse = (int)(bits >>> 9 & 1L) * 2;

        for (int i = 0; i < 2; i++) {
            int[] d = direction(i * 3 + angle + reverse & 3);
            int y = type == MarineReefShapes.Shape.SPIRE ? 0 : 1;
            p(set, d[0], y, d[1]);
            p(set, 2 * d[0], y, 2 * d[1]);
            p(set, 3 * d[0], y, 3 * d[1]);
            if (type == MarineReefShapes.Shape.BRANCH || type == MarineReefShapes.Shape.SHELF) {
                p(set, 3 * d[0], y + 1, 3 * d[1]);
            }
        }

        return List.copyOf(set);
    }

    private static int[] direction(int i) {
        return switch (i) {
            case 0 -> new int[]{1, 0};
            case 1 -> new int[]{0, 1};
            case 2 -> new int[]{-1, 0};
            default -> new int[]{0, -1};
        };
    }

    private static MarineReefShapes.Voxel rotate(MarineReefShapes.Voxel v, int k) {
        return switch (k) {
            case 1 -> new MarineReefShapes.Voxel(-v.z, v.y, v.x);
            case 2 -> new MarineReefShapes.Voxel(-v.x, v.y, -v.z);
            case 3 -> new MarineReefShapes.Voxel(v.z, v.y, -v.x);
            default -> v;
        };
    }

    private static void spine(LinkedHashSet<MarineReefShapes.Voxel> s, int h) {
        for (int y = 0; y <= h; y++) {
            p(s, 0, y, 0);
        }
    }

    private static void p(LinkedHashSet<MarineReefShapes.Voxel> s, int x, int y, int z) {
        s.add(new MarineReefShapes.Voxel(x, y, z));
    }

    enum Shape {
        BRANCH,
        DOME,
        SHELF,
        MOUND,
        SPIRE,
        SINGLE;
    }

    record Voxel(int x, int y, int z) {
        MarineReefShapes.Voxel plus(int dx, int dy, int dz) {
            return new MarineReefShapes.Voxel(this.x + dx, this.y + dy, this.z + dz);
        }
    }
}
