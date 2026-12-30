package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalClimate;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.trees.TreeShapes.Site;
import dev.stratafront.trees.TreeShapes.Size;
import dev.stratafront.trees.TreeShapes.Voxel;
import dev.stratafront.trees.TreeShapes.WillowSize;
import dev.stratafront.trees.TreeShapes.Wood;
import java.util.BitSet;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class RegionalTrees {
    private static final long TREE_SALT = -6707669150015165865L;
    private static final int REACH = 28;
    private static final int SIDE = 57;
    private static final int[] CARDINAL = new int[]{-1, 0, 1};
    private static final int[] WILLOW_PROBE_REACH = new int[]{5, 7, 10, 14, 19, 23};

    private RegionalTrees() {
    }

    /** Releases cached willow voxel templates so strong references do not linger during pressure trims or world exit. */
    public static void clearCaches() {
        for (int i = 0; i < RegionalTrees.Willows.SHAPES.length(); i++) {
            RegionalTrees.Willows.SHAPES.set(i, null);
        }
        for (int i = 0; i < RegionalTrees.Willows.V4_SHAPES.length(); i++) {
            RegionalTrees.Willows.V4_SHAPES.set(i, null);
        }
    }

    static RegionalTrees.Policy policy(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        return !terrain.settings().regionalIdentityEnabled() ? RegionalTrees.Policy.VANILLA : policy(RegionalHabitat.classify(terrain, seed, x, z, c));
    }

    static RegionalTrees.Policy policy(RegionalHabitat.Region region) {
        return switch (region) {
            case TUNDRA, FROSTLANDS, GLACIAL_VALLEYS, HAMADA, SAND_SEA, STEPPE, PRAIRIE, LIMESTONE_GRASSLANDS -> RegionalTrees.Policy.OPEN;
            case SUBARCTIC_WOODLAND -> RegionalTrees.Policy.DWARF_SPRUCE;
            case THORNLANDS -> RegionalTrees.Policy.RARE_ACACIA;
            case MEDITERRANEAN_SCRUBLAND -> RegionalTrees.Policy.CANOPY_OAK;
            case TALLGRASS_SAVANNA -> RegionalTrees.Policy.GROUP_ACACIA;
            case FOREST_STEPPE -> RegionalTrees.Policy.COPSE;
            case FLOODPLAIN_MEADOWS -> RegionalTrees.Policy.BANK_WILLOW;
            default -> RegionalTrees.Policy.VANILLA;
        };
    }

    record LodPick(Wood wood, Site site, Size size, boolean willow) {
    }

    static LodPick chooseLod(
        RegionalTrees.Policy p, TerrainEngine terrain, TerrainEngine.Column c, double density, long seed, int x, int z, long random
    ) {
        if (p == RegionalTrees.Policy.OPEN
            || p == RegionalTrees.Policy.VANILLA
            || c.slope() > 0.39
            || c.waterLevel() >= c.height()
            || c.river()
            || c.lake()
            || c.waterfall()
            || c.coastalDrop() > 0.0
            || c.underground().present()) {
            return null;
        }
        double mosaic = 0.75 * TerrainNoise.simplex(seed ^ -6707669150015165865L, x, z, 88.0)
            + 0.25 * TerrainNoise.simplex(seed ^ 4968863348948245L, x, z, 31.0);
        double grove = TerrainNoise.simplex(seed ^ 766864479620499898L, x, z, 177.0);
        double concave = 1.0 - Math.clamp(c.weatheredSlope(), 0.0, 1.0);

        double chance = switch (p) {
            case DWARF_SPRUCE -> mosaic > -0.02 ? (0.025 + 0.17 * mosaic) * concave : 0.0;
            case RARE_ACACIA -> mosaic > 0.09 ? 0.01 + 0.08 * mosaic : 0.0;
            case CANOPY_OAK -> mosaic > 0.12 ? 0.015 + 0.12 * mosaic : 0.0;
            case GROUP_ACACIA -> mosaic > 0.04 ? 0.026 + 0.28 * mosaic : 0.0;
            case COPSE -> grove > -0.08 && mosaic > -0.02 ? (0.03 + 0.43 * Math.min(mosaic, 0.61) + 0.095 * grove) * concave : 0.0;
            case BANK_WILLOW -> mosaic > -0.07 && terrain.settings().landscape().willowDensity() > 0.0
                ? (0.036 + 0.16 * Math.max(0.0, mosaic)) * Math.min(1.0, terrain.settings().landscape().willowDensity())
                : 0.0;
            default -> 0.0;
        };
        boolean v4 = terrain.settings().isV4OrLater();
        if (chance <= 0.0 || unit(TreeShapes.mix(random ^ -6707669150015165865L), v4) >= -Math.expm1(-chance * density * (1.0 - c.slope()))) {
            return null;
        }
        if (p != RegionalTrees.Policy.BANK_WILLOW && NaturalTransitions.meadowGlade(terrain, seed, x, z, c) > 0.57) {
            return null;
        }
        if (p == RegionalTrees.Policy.BANK_WILLOW && c.riverInfluence() < 0.25 && c.lakeInfluence() < 0.25) {
            return null;
        }
        double sizeRoll = unit(TreeShapes.mix(random + 491L), v4);
        Wood wood = switch (p) {
            case DWARF_SPRUCE -> Wood.SPRUCE;
            case RARE_ACACIA, GROUP_ACACIA -> Wood.ACACIA;
            case COPSE -> sizeRoll < 0.33 ? Wood.BIRCH : Wood.OAK;
            default -> Wood.OAK;
        };
        Site site = switch (p) {
            case DWARF_SPRUCE -> Site.ALPINE;
            case RARE_ACACIA, CANOPY_OAK, GROUP_ACACIA -> Site.OPEN;
            default -> Site.TEMPERATE;
        };
        Size size = switch (p) {
            case DWARF_SPRUCE, RARE_ACACIA -> Size.SMALL;
            case CANOPY_OAK -> sizeRoll > 0.44 ? Size.MEDIUM : Size.MEDIUM_SMALL;
            case GROUP_ACACIA -> sizeRoll > 0.71 ? Size.MEDIUM_SMALL : Size.SMALL;
            case COPSE -> sizeRoll > 0.57 ? Size.MEDIUM : Size.MEDIUM_SMALL;
            default -> Size.SMALL;
        };
        return new LodPick(wood, site, size, p == RegionalTrees.Policy.BANK_WILLOW);
    }

    static double lodCoarseDensity(RegionalTrees.Policy p, TerrainEngine terrain, long seed, int x, int z) {
        return switch (p) {
            case DWARF_SPRUCE -> 0.14;
            case RARE_ACACIA -> 0.06;
            case CANOPY_OAK -> 0.12;
            case GROUP_ACACIA -> 0.20;
            case COPSE -> TerrainNoise.simplex(seed ^ 766864479620499898L, x, z, 177.0) > -0.05 ? 0.34 : 0.04;
            case BANK_WILLOW -> terrain.settings().landscape().willowDensity() > 0.0 ? 0.08 : 0.0;
            default -> 0.0;
        };
    }

    static ForestDecorator.Plant choose(
        RegionalTrees.Policy p, TerrainEngine terrain, TerrainEngine.Column c, double density, long seed, int x, int z, long random
    ) {
        if (p != RegionalTrees.Policy.OPEN
            && p != RegionalTrees.Policy.VANILLA
            && !(c.slope() > 0.39)
            && c.waterLevel() < c.height()
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && !(c.coastalDrop() > 0.0)
            && !c.underground().present()) {
            double mosaic = 0.75 * TerrainNoise.simplex(seed ^ -6707669150015165865L, x, z, 88.0)
                + 0.25 * TerrainNoise.simplex(seed ^ 4968863348948245L, x, z, 31.0);
            double grove = TerrainNoise.simplex(seed ^ 766864479620499898L, x, z, 177.0);
            double concave = 1.0 - Math.clamp(c.weatheredSlope(), 0.0, 1.0);

            double chance = switch (p) {
                case DWARF_SPRUCE -> mosaic > -0.02 ? (0.025 + 0.17 * mosaic) * concave : 0.0;
                case RARE_ACACIA -> mosaic > 0.09 ? 0.01 + 0.08 * mosaic : 0.0;
                case CANOPY_OAK -> mosaic > 0.12 ? 0.015 + 0.12 * mosaic : 0.0;
                case GROUP_ACACIA -> mosaic > 0.04 ? 0.026 + 0.28 * mosaic : 0.0;
                case COPSE -> grove > -0.08 && mosaic > -0.02 ? (0.03 + 0.43 * Math.min(mosaic, 0.61) + 0.095 * grove) * concave : 0.0;
                case BANK_WILLOW -> mosaic > -0.07 && terrain.settings().landscape().willowDensity() > 0.0
                    ? (0.036 + 0.16 * Math.max(0.0, mosaic)) * Math.min(1.0, terrain.settings().landscape().willowDensity())
                    : 0.0;
                default -> 0.0;
            };
            boolean v4 = terrain.settings().isV4OrLater();
            if (unit(TreeShapes.mix(random ^ -6707669150015165865L), v4) >= -Math.expm1(-chance * density * (1.0 - c.slope()))) {
                return null;
            }

            if (p != RegionalTrees.Policy.BANK_WILLOW && NaturalTransitions.meadowGlade(terrain, seed, x, z, c) > 0.57) {
                return null;
            }

            if (p == RegionalTrees.Policy.BANK_WILLOW && !nearQuietWater(terrain, c, x, z)) {
                return null;
            }

            int variant = (int)Long.remainderUnsigned(random >>> 28, 30L);
            int y = c.height() + 1;
            double sizeRoll = unit(TreeShapes.mix(random + 491L), v4);

            Wood wood = switch (p) {
                case DWARF_SPRUCE -> Wood.SPRUCE;
                case RARE_ACACIA, GROUP_ACACIA -> Wood.ACACIA;
                default -> Wood.OAK;
                case COPSE -> sizeRoll < 0.33 ? Wood.BIRCH : Wood.OAK;
            };

            Site site = switch (p) {
                case DWARF_SPRUCE -> Site.ALPINE;
                case RARE_ACACIA, CANOPY_OAK, GROUP_ACACIA -> Site.OPEN;
                default -> Site.TEMPERATE;
            };

            Size size = switch (p) {
                case DWARF_SPRUCE, RARE_ACACIA -> Size.SMALL;
                case CANOPY_OAK -> sizeRoll > 0.44 ? Size.MEDIUM : Size.MEDIUM_SMALL;
                case GROUP_ACACIA -> sizeRoll > 0.71 ? Size.MEDIUM_SMALL : Size.SMALL;
                case COPSE -> sizeRoll > 0.57 ? Size.MEDIUM : Size.MEDIUM_SMALL;
                default -> Size.SMALL;
            };
            Voxel[] shape;
            if (p == RegionalTrees.Policy.BANK_WILLOW) {
                AtomicReferenceArray<Voxel[]> cache = v4 ? RegionalTrees.Willows.V4_SHAPES : RegionalTrees.Willows.SHAPES;
                shape = cache.get(variant);
                if (shape == null) {
                    shape = TreeShapes.willow(Size.SMALL, 1683450898, variant, 16, v4);
                    cache.compareAndSet(variant, null, shape);
                }
            } else {
                ForestDecorator.Template template = new ForestDecorator.Template(wood, site, size, c.biome().key().hashCode(), variant, v4);
                shape = template.wild(c.biome(), terrain.settings().treeSilhouettesEnabled(), y, terrain.bounds().maxY());
                if (shape == null) {
                    return null;
                }
            }

            return p == RegionalTrees.Policy.DWARF_SPRUCE
                ? new ForestDecorator.Plant(wood, 0, shape, 0.0, 0.0, 0.0, 0.65, RegionalClimate.windDirX(seed, x, z), RegionalClimate.windDirZ(seed, x, z))
                : new ForestDecorator.Plant(wood, 0, shape);
        } else {
            return null;
        }
    }

    static boolean fits(RegionalTrees.Policy p, TerrainEngine terrain, long seed, int x, int y, int z, int rotation, ForestDecorator.Plant plant) {
        BitSet seenGround = new BitSet(SIDE * SIDE);
        BitSet seenCanopy = p == RegionalTrees.Policy.BANK_WILLOW ? new BitSet(SIDE * SIDE) : null;
        BiomeKind origin = terrain.sample(x, z).biome();

        for (Voxel v : plant.shape()) {
            int dx = ForestDecorator.rotateX(v.x(), v.z(), rotation);
            int dz = ForestDecorator.rotateZ(v.x(), v.z(), rotation);
            if (Math.abs(dx) > REACH || Math.abs(dz) > REACH || y + v.y() < terrain.bounds().minY() || y + v.y() >= terrain.bounds().maxY()) {
                return false;
            }

            int k = (dz + REACH) * SIDE + dx + REACH;
            int px = x + dx;
            int pz = z + dz;
            if (origin == BiomeKind.TSINGY_SPIRES && !v.isRoot() && v.y() < 7) {
                TerrainEngine.Column lower = terrain.sample(px, pz);
                if (y + v.y() <= lower.height()
                    || lower.biome() == BiomeKind.TSINGY_SPIRES && y + v.y() - lower.height() < 2 && terrain.tsingyLiftAt(px, pz, lower) > 1.15) {
                    return false;
                }
            }

            boolean overhangingWillow = p == RegionalTrees.Policy.BANK_WILLOW
                && (v.material() == TreeShapes.Material.LEAVES || (!v.isRoot() && v.y() >= 2))
                && (Math.abs(dx) > 1 || Math.abs(dz) > 1);
            if (overhangingWillow) {
                if (seenGround.get(k) || seenCanopy.get(k)) {
                    continue;
                }
                seenCanopy.set(k);
                TerrainEngine.Column col = terrain.sample(px, pz);
                if (col.height() > y + 3
                    || col.waterfall()
                    || col.coastalDrop() > 0.0
                    || col.underground().present()) {
                    return false;
                }
            } else {
                if (seenGround.get(k)) {
                    continue;
                }
                seenGround.set(k);
                TerrainEngine.Column col = terrain.sample(px, pz);
                if (col.height() > y + 3
                    || col.height() < y - 10
                    || col.waterLevel() >= col.height()
                    || col.river()
                    || col.lake()
                    || col.waterfall()
                    || col.coastalDrop() > 0.0
                    || col.underground().present()
                    || !compatible(p, col)
                    || p != RegionalTrees.Policy.VANILLA && policy(RegionalHabitat.classify(terrain, seed, px, pz, col)) == RegionalTrees.Policy.OPEN) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean compatible(RegionalTrees.Policy p, TerrainEngine.Column c) {
        return switch (p) {
            case DWARF_SPRUCE -> (c.biome() == BiomeKind.SNOWY_TAIGA || c.biome() == BiomeKind.GROVE || c.biome() == BiomeKind.TAIGA) && c.temperature() < -0.3;
            case RARE_ACACIA, GROUP_ACACIA -> c.temperature() > 0.24 && c.humidity() < 0.4;
            case CANOPY_OAK -> c.temperature() > 0.22 && c.humidity() > -0.4 && c.humidity() < 0.55;
            case COPSE -> c.temperature() > -0.34 && c.humidity() > -0.28;
            case BANK_WILLOW -> c.temperature() > -0.49 && c.humidity() > -0.15;
            default -> true;
        };
    }

    private static boolean nearQuietWater(TerrainEngine terrain, TerrainEngine.Column c, int x, int z) {
        for (int d : WILLOW_PROBE_REACH) {
            for (int dz : CARDINAL) {
                for (int dx : CARDINAL) {
                    if (dx != 0 || dz != 0) {
                        TerrainEngine.Column near = terrain.sample(x + dx * d, z + dz * d);
                        if ((near.river() || near.lake())
                            && !near.waterfall()
                            && near.waterLevel() > near.height()
                            && c.height() - near.waterLevel() <= 8
                            && c.height() - near.waterLevel() >= 1) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    static double riparianBoost(long seed, int x, int z, TerrainEngine.Column bank, double density) {
        if (!(density <= 0.0)
            && !bank.waterfall()
            && !(bank.slope() >= 0.3)
            && !(bank.coastalDrop() > 0.0)
            && !(bank.temperature() < -0.44)
            && !(bank.humidity() < -0.07)
            && bank.height() > 65
            && bank.biome() != BiomeKind.BEACH
            && bank.biome() != BiomeKind.STONY_SHORE) {
            double patch = TerrainNoise.simplex(seed ^ 8290124978647L, x, z, 93.0);
            if (patch <= -0.04) {
                return 1.0;
            }

            double moisture = Math.clamp((bank.humidity() + 0.07) / 0.45, 0.0, 1.0);
            double gentle = Math.clamp((0.31 - bank.slope()) / 0.23, 0.0, 1.0);
            return 1.0 + 0.31 * Math.sqrt(Math.min(2.0, density)) * moisture * gentle * Math.min(1.0, (patch + 0.04) * 2.4);
        } else {
            return 1.0;
        }
    }

    private static double unit(long h, boolean v4) {
        return v4 ? TerrainNoise.unit(h) : (h >>> 11) * 1.110223E-16F;
    }

    enum Policy {
        VANILLA,
        OPEN,
        DWARF_SPRUCE,
        RARE_ACACIA,
        CANOPY_OAK,
        GROUP_ACACIA,
        COPSE,
        BANK_WILLOW;
    }

    private static final class Willows {
        static final AtomicReferenceArray<Voxel[]> SHAPES = new AtomicReferenceArray<>(30);
        static final AtomicReferenceArray<Voxel[]> V4_SHAPES = new AtomicReferenceArray<>(30);
    }
}
