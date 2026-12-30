package dev.stratafront.trees;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

final class TreeShapes {
    static final int VARIANTS = 30;
    static final int REACH = 28;

    enum Crown { ROUND, COLUMN, CONIFER, EMERGENT, UMBRELLA, MANGROVE, BLOSSOM }

    enum Wood {
        OAK(Crown.ROUND, 8, 4.1),
        BIRCH(Crown.COLUMN, 11, 3.2),
        SPRUCE(Crown.CONIFER, 15, 3.9),
        JUNGLE(Crown.EMERGENT, 19, 5.3),
        ACACIA(Crown.UMBRELLA, 10, 5.1),
        DARK_OAK(Crown.ROUND, 11, 5.2),
        MANGROVE(Crown.MANGROVE, 10, 4.5),
        CHERRY(Crown.BLOSSOM, 11, 4.7),
        PALE_OAK(Crown.ROUND, 10, 4.3),
        POPLAR(Crown.COLUMN, 13, 3.4),
        AZALEA(Crown.ROUND, 7, 3.9),
        // Append only: the ordinal participates in historical shape seeds.
        ALDER(Crown.ROUND, 11, 3.8),
        LARCH(Crown.CONIFER, 16, 4.5);

        final Crown crown;
        final int height;
        final double radius;

        Wood(Crown crown, int height, double radius) {
            this.crown = crown;
            this.height = height;
            this.radius = radius;
        }
    }

    enum Site {
        TEMPERATE(1.0, 1.0, 1.0),
        OPEN(0.82, 1.06, 1.23),
        ALPINE(0.72, 0.81, 1.27),
        ANCIENT(1.37, 1.14, 0.86),
        TROPICAL(1.12, 1.07, 0.97),
        FLOODPLAIN(0.88, 1.12, 1.25);

        final double height;
        final double radius;
        final double lean;

        Site(double height, double radius, double lean) {
            this.height = height;
            this.radius = radius;
            this.lean = lean;
        }
    }

    enum Size {
        SMALL(0.64, 0.62), MEDIUM_SMALL(0.82, 0.79), MEDIUM(1.0, 1.0),
        MEDIUM_LARGE(1.20, 1.16), LARGE(1.44, 1.32);

        final double height;
        final double spread;

        Size(double height, double spread) {
            this.height = height;
            this.spread = spread;
        }
    }

    enum WillowSize {
        SMALL(7, 3.8, 3), MEDIUM(11, 5.6, 5), LARGE(16, 7.6, 6);

        final int height;
        final double radius;
        final int fringe;

        WillowSize(int height, double radius, int fringe) {
            this.height = height;
            this.radius = radius;
            this.fringe = fringe;
        }
    }

    enum Material { LOG_X, LOG_Y, LOG_Z, ROOT, LEAVES, BARK_X, BARK_Y, BARK_Z }

    enum Girth { W05, W075, W10, W125, W15 }

    enum Facing {
        NORTH(0, -1), EAST(1, 0), SOUTH(0, 1), WEST(-1, 0);

        final int x;
        final int z;

        Facing(int x, int z) {
            this.x = x;
            this.z = z;
        }

        Facing opposite() {
            return HORIZONTAL[(ordinal() + 2) & 3];
        }
    }

    enum Part {
        FULL(false, null), LOWER_SLAB(false, null), UPPER_SLAB(true, null),
        LOWER_NORTH(false, Facing.NORTH), LOWER_EAST(false, Facing.EAST),
        LOWER_SOUTH(false, Facing.SOUTH), LOWER_WEST(false, Facing.WEST),
        UPPER_NORTH(true, Facing.NORTH), UPPER_EAST(true, Facing.EAST),
        UPPER_SOUTH(true, Facing.SOUTH), UPPER_WEST(true, Facing.WEST);

        final boolean upper;
        final Facing facing;

        Part(boolean upper, Facing facing) {
            this.upper = upper;
            this.facing = facing;
        }

        static Part stair(boolean upper, Facing facing) {
            return PARTS[(upper ? UPPER_NORTH : LOWER_NORTH).ordinal() + facing.ordinal()];
        }
    }

    private static final Facing[] HORIZONTAL = Facing.values();
    private static final Part[] PARTS = Part.values();
    private static final Girth[] GIRTHS = Girth.values();

    static final byte ROOT_FLAG = 1 << 6;

    record Voxel(int x, int y, int z, Material material, byte detail, byte girth, byte connections) {
        // A leaf stores its distance; wood stores its local profile in the same slot.
        int distance() {
            return detail;
        }

        Part part() {
            return PARTS[detail];
        }

        Girth girthEnum() {
            return GIRTHS[girth];
        }

        boolean isRoot() {
            return (connections & ROOT_FLAG) != 0;
        }
    }

    private record Point(int x, int y, int z) {
        Point move(int dx, int dy, int dz) {
            return new Point(x + dx, y + dy, z + dz);
        }
    }

    private static final Point[] NEIGHBORS = {
        new Point(-1, 0, 0), new Point(1, 0, 0), new Point(0, -1, 0),
        new Point(0, 1, 0), new Point(0, 0, -1), new Point(0, 0, 1)
    };

    private TreeShapes() { }

    static Voxel[] create(Wood wood, Site site, Size size, int biomeSalt, int variant) {
        return create(wood, site, size, biomeSalt, variant, false);
    }

    static Voxel[] create(Wood wood, Site site, Size size, int biomeSalt, int variant, boolean mega) {
        return create(wood, site, size, biomeSalt, variant, mega, false);
    }

    static boolean supportsSilhouette(Wood wood, Site site, Size size) {
        return site != Site.TROPICAL && site != Site.FLOODPLAIN
            && (wood == Wood.SPRUCE || size.ordinal() >= Size.MEDIUM.ordinal() && (wood == Wood.BIRCH || wood == Wood.OAK));
    }

    static Voxel[] create(Wood wood, Site site, Size size, int biomeSalt, int variant, boolean mega, boolean silhouettes) {
        return create(wood, site, size, biomeSalt, variant, mega, silhouettes, false);
    }

    static Voxel[] create(Wood wood, Site site, Size size, int biomeSalt, int variant, boolean mega, boolean silhouettes, boolean v4Upgrades) {
        return create(wood, site, size, biomeSalt, variant, mega, silhouettes, Jungle.NONE, v4Upgrades);
    }

    private enum Jungle { NONE, GROVE, BAMBOO }

    static Voxel[] rainforest(Size size, int biomeSalt, int variant, boolean bamboo) {
        return rainforest(size, biomeSalt, variant, bamboo, false);
    }

    static Voxel[] rainforest(Size size, int biomeSalt, int variant, boolean bamboo, boolean v4Upgrades) {
        return create(Wood.JUNGLE, Site.TROPICAL, size, biomeSalt, variant, false, false,
            bamboo ? Jungle.BAMBOO : Jungle.GROVE, v4Upgrades);
    }

    private static Voxel[] create(Wood wood, Site site, Size size, int biomeSalt, int variant, boolean mega,
                                  boolean silhouettes, Jungle jungle, boolean v4Upgrades) {
        if (v4Upgrades) {
            return createV4(wood, site, size, biomeSalt, variant, mega, silhouettes, jungle);
        }
        boolean shaped = silhouettes && !mega && supportsSilhouette(wood, site, size);
        boolean birch = shaped && wood == Wood.BIRCH;
        SplittableRandom random = new SplittableRandom(mix(biomeSalt * 0x759B6A113224F923L
            ^ wood.ordinal() * 0xB5297A4DC13FF775L ^ variant * 0x9E3779B97F4A7C15L
            ^ (size.ordinal() - Size.MEDIUM.ordinal()) * 0xAC564B05DBCECE33L));
        int scaffold = variant % 6;
        int canopy = variant / 6;
        int height = Math.max(4, (int) Math.round((wood.height + scaffold % 3 - 1
            + random.nextDouble(-1.0, 1.0)) * site.height * size.height));
        double crownRadius = wood.radius * site.radius * size.spread * (0.85 + canopy * 0.072);
        double heading = random.nextDouble(Math.PI * 2.0);
        double lean = switch (scaffold) {
            case 0 -> 0.45;
            case 1 -> 1.40;
            case 2 -> 2.20;
            case 3 -> 3.15;
            case 4 -> 1.15;
            default -> 2.75;
        };
        lean *= site.lean * (0.6 + size.spread * 0.4);
        if (birch) {
            height += size == Size.MEDIUM ? 3 : size == Size.MEDIUM_LARGE ? 5 : 6;
            lean *= 0.62;
        }
        if (wood == Wood.ACACIA) {
            lean += 1.1;
        }
        boolean woodland = wood == Wood.ALDER || wood == Wood.LARCH;
        if (wood == Wood.ALDER) {
            height = Math.max(6, height);
            lean *= 0.66;
        } else if (wood == Wood.LARCH) {
            // Compress only the tallest stems; leave two blocks for the needle spire.
            height = Math.clamp(height <= 21 ? height : 21 + (height - 20) / 2, 8, 28);
            lean *= 0.34;
        }
        boolean giantSpruce = wood == Wood.SPRUCE && size == Size.LARGE && (site == Site.ANCIENT || mega);
        boolean fat2x2 = !woodland && !giantSpruce && (mega
            || size == Size.LARGE && (wood == Wood.OAK || wood == Wood.DARK_OAK || wood == Wood.PALE_OAK
                || wood == Wood.JUNGLE || wood == Wood.CHERRY || wood == Wood.MANGROVE || wood == Wood.SPRUCE)
            || wood == Wood.JUNGLE && height >= 20);
        if (giantSpruce) {
            height = Math.max(26, (int) Math.round(height * 1.32));
            crownRadius *= 1.28;
        } else if (fat2x2 && size == Size.LARGE) {
            height = (int) Math.round(height * 1.15);
            crownRadius *= 1.15;
        }
        Builder tree = new Builder(random);
        Point[] trunk = new Point[height + 1];
        trunk[0] = new Point(0, 0, 0);
        if (giantSpruce) {
            placeSquare(tree, trunk[0], -1, 1, Girth.W15);
        } else if (fat2x2) {
            Girth base = size == Size.LARGE ? Girth.W15 : Girth.W10;
            placeSquare(tree, trunk[0], 0, 1, base);
        } else {
            tree.putWood(trunk[0], Material.LOG_Y, birch ? birchGirth(size, 0.0) : trunkGirth(wood, size, 0.0, false));
        }
        for (int y = 1; y <= height; y++) {
            double progress = (double) y / height;
            double bend = (giantSpruce ? lean * 0.25 : lean) * progress * progress;
            double sway = (!giantSpruce && (scaffold == 2 || scaffold == 5)) ? Math.sin(progress * Math.PI) * 1.2 : 0;
            // Subtle organic S-curve for ancient/mature trunks (v4+ only to preserve v1..v3 determinism)
            if (v4Upgrades && !giantSpruce && !woodland && size.ordinal() >= Size.MEDIUM_LARGE.ordinal() && site != Site.ALPINE && height >= 10) {
                double sCurve = Math.sin(progress * Math.PI * 2.0) * (birch ? 0.42 : 0.78);
                sway += sCurve;
            }
            if (birch || woodland) sway *= 0.32;
            Point prior = trunk[y - 1];
            Point next = new Point((int) Math.round(Math.cos(heading) * bend + Math.sin(heading) * sway), y,
                (int) Math.round(Math.sin(heading) * bend - Math.cos(heading) * sway));
            trunk[y] = next;
            if (giantSpruce) {
                if (progress < 0.34) {
                    lineSquare(tree, prior, next, -1, 1, Girth.W15);
                } else if (progress < 0.56) {
                    lineCross(tree, prior, next, Girth.W125);
                } else if (progress < 0.78) {
                    lineSquare(tree, prior, next, 0, 1, Girth.W10);
                } else {
                    tree.line(prior, next, progress < 0.90 ? Girth.W075 : Girth.W05);
                }
            } else if (fat2x2 && progress < 0.72) {
                Girth band = size == Size.LARGE
                    ? (progress < 0.32 ? Girth.W15 : progress < 0.56 ? Girth.W125 : Girth.W10)
                    : Girth.W10;
                lineSquare(tree, prior, next, 0, 1, band);
            } else {
                Girth girth = birch ? birchGirth(size, progress) : trunkGirth(wood, size, progress, false);
                tree.line(prior, next, girth);
            }
        }
        tree.trunkLength = tree.wood.size();
        boolean buttressEligible = v4Upgrades && !woodland
            && (wood == Wood.OAK || wood == Wood.DARK_OAK || wood == Wood.SPRUCE || wood == Wood.BIRCH || wood == Wood.PALE_OAK)
            && size.ordinal() >= Size.MEDIUM.ordinal();
        if (wood == Wood.MANGROVE || giantSpruce || fat2x2 || buttressEligible) {
            if (wood != Wood.MANGROVE) tree.rootStart = tree.wood.size();
            double spreadScale = giantSpruce ? 2.0
                : (fat2x2 ? 1.35
                : (wood == Wood.MANGROVE ? 1.0
                : (size == Size.MEDIUM_LARGE ? 0.96 : 0.78)));
            roots(tree, trunk, wood == Wood.MANGROVE, heading, scaffold, spreadScale);
            if (wood != Wood.MANGROVE) tree.rootEnd = tree.wood.size();
        }

        if (jungle != Jungle.NONE) {
            return rainforest(tree, trunk, crownRadius, heading, scaffold, canopy, size, jungle == Jungle.BAMBOO);
        }
        if (woodland) {
            if (wood == Wood.ALDER) alder(tree, trunk, crownRadius, heading, scaffold, size);
            else larch(tree, trunk, crownRadius, heading, scaffold, canopy);
            return tree.finish(true);
        }
        if (shaped) {
            switch (wood) {
                case BIRCH -> silverBirch(tree, trunk, crownRadius, heading, scaffold, canopy);
                case SPRUCE -> whorledSpruce(tree, trunk, crownRadius, heading, scaffold, canopy, giantSpruce,
                    spruceSpire(site, size, biomeSalt, variant, height));
                case OAK -> spreadingOak(tree, trunk, crownRadius, heading, scaffold, canopy, size);
                default -> throw new AssertionError(wood);
            }
            return tree.finish(true);
        }
        switch (wood.crown) {
            case CONIFER -> conifer(tree, trunk, crownRadius, heading, scaffold, canopy, size, giantSpruce);
            case COLUMN -> column(tree, trunk, crownRadius, heading, scaffold, canopy, size);
            default -> broadleaf(tree, wood, trunk, crownRadius, heading, scaffold, canopy, size);
        }
        return tree.finish();
    }

    // =========================================================================
    // V4 Architectural Tree Rework (StrataFront 1.3.0+):
    //   - Crisp, well-spaced primary boughs with intentional Y-forks (no cluttered wood piles)
    //   - Minimum-error 6-connected branch stepping + anatomical parent-child BranchLog sockets
    //   - Zero roots on Birch (and Poplar/Acacia/Alder/Larch/Azalea); minimal tight buttresses only on mature giants
    //   - Tall graceful Birches across all ages & emergent tall Spruces in regular forests
    //   - Preserves rich, airy layered foliage canopies and 100% 6-connected leaf distances (1..7)
    // =========================================================================

    private static Voxel[] createV4(Wood wood, Site site, Size size, int biomeSalt, int variant, boolean mega,
                                    boolean silhouettes, Jungle jungle) {
        SplittableRandom random = new SplittableRandom(mix(biomeSalt * 0x759B6A113224F923L
            ^ wood.ordinal() * 0xB5297A4DC13FF775L ^ variant * 0x9E3779B97F4A7C15L
            ^ (size.ordinal() - Size.MEDIUM.ordinal()) * 0xAC564B05DBCECE33L));
        int scaffold = variant % 6;
        int canopy = variant / 6;
        int height = Math.max(5, (int) Math.round((wood.height + scaffold % 3 - 1
            + random.nextDouble(-0.85, 0.85)) * site.height * size.height));
        double crownRadius = wood.radius * site.radius * size.spread * (0.88 + canopy * 0.065);
        double heading = random.nextDouble(Math.PI * 2.0);
        double lean = switch (scaffold) {
            case 0 -> 0.40;
            case 1 -> 1.15;
            case 2 -> 1.75;
            case 3 -> 2.35;
            case 4 -> 0.95;
            default -> 2.05;
        };
        lean *= site.lean * (0.62 + size.spread * 0.38);

        boolean birch = wood == Wood.BIRCH;
        boolean spruce = wood == Wood.SPRUCE;
        boolean larch = wood == Wood.LARCH;
        boolean poplar = wood == Wood.POPLAR;
        boolean conifer = spruce || larch;
        boolean woodland = wood == Wood.ALDER || larch;

        // Tall, graceful northern birches across all sizes (stately white poles without telegraph-pole extremes)
        if (birch) {
            int bonus = switch (size) {
                case SMALL -> 3;
                case MEDIUM_SMALL -> 4;
                case MEDIUM -> 4;
                case MEDIUM_LARGE -> 5;
                case LARGE -> 5;
            };
            height = Math.clamp((int) Math.round(height * 1.28) + bonus, 11, 31);
            lean *= 0.36;
        } else if (poplar) {
            height = Math.clamp((int) Math.round(height * 1.24) + 2, 11, 29);
            lean *= 0.24;
        } else if (wood == Wood.ACACIA) {
            lean = Math.max(1.8, lean * 1.15 + 0.95);
        } else if (wood == Wood.ALDER) {
            height = Math.max(7, height);
            lean *= 0.52;
        } else if (larch) {
            height = Math.clamp(height <= 22 ? height : 22 + (height - 21) / 2, 10, 29);
            lean *= 0.22;
        } else if (wood == Wood.PALE_OAK) {
            height = Math.clamp((int) Math.round(height * 1.12), 8, 28);
            lean *= 0.65;
        } else if (wood == Wood.DARK_OAK) {
            // Broad, low-boled ancient roofed-forest giant with rich multi-tier vaulted canopy
            height = Math.clamp((int) Math.round(height * 0.90) + (size == Size.LARGE ? 1 : 0), 9, 20);
            crownRadius *= 1.18;
            lean *= 0.18;
        } else if (spruce) {
            // Proud straight conifer shafts — never drunk bottom wiggles
            lean *= 0.20;
        }

        boolean giantSpruce = spruce && size == Size.LARGE && (site == Site.ANCIENT || mega);
        // Emergent tall spruces (~40% of ML/L spruces in normal forests) so taiga skylines have dramatic spires
        boolean emergentSpruce = spruce && !giantSpruce && size.ordinal() >= Size.MEDIUM_LARGE.ordinal()
            && (variant % 5 < 2 || (size == Size.LARGE && variant % 2 == 0));
        if (giantSpruce) {
            height = Math.clamp((int) Math.round(height * 1.28), 28, 41);
            crownRadius *= 1.18;
        } else if (emergentSpruce) {
            double boost = size == Size.LARGE ? 1.40 : 1.34;
            height = Math.clamp((int) Math.round(height * boost), 25, 35);
            crownRadius *= 0.98;
        }

        boolean fat2x2 = !woodland && !birch && !poplar && !giantSpruce && (mega
            || (wood == Wood.DARK_OAK && size.ordinal() >= Size.MEDIUM_LARGE.ordinal())
            || (size == Size.LARGE && (wood == Wood.OAK || wood == Wood.PALE_OAK
                || wood == Wood.JUNGLE || wood == Wood.CHERRY || wood == Wood.MANGROVE || spruce))
            || (wood == Wood.JUNGLE && height >= 20));
        if (fat2x2 && size == Size.LARGE && !emergentSpruce && wood != Wood.DARK_OAK) {
            height = Math.min(36, (int) Math.round(height * 1.12));
            crownRadius *= 1.12;
        }

        boolean darkOak = wood == Wood.DARK_OAK;
        int boleHeight = darkOak
            ? switch (size) {
                case SMALL -> 3;
                case MEDIUM_SMALL -> 3 + (scaffold & 1);
                case MEDIUM -> 4 + (scaffold & 1);
                case MEDIUM_LARGE -> 4 + (scaffold % 2);
                case LARGE -> 5 + (scaffold % 2);
            }
            : height;

        Builder tree = new Builder(random);
        Point[] trunk = new Point[boleHeight + 1];
        trunk[0] = new Point(0, 0, 0);
        if (giantSpruce) {
            placeSquare(tree, trunk[0], -1, 1, Girth.W15);
        } else if (fat2x2) {
            Girth base = (wood == Wood.JUNGLE || darkOak || (site == Site.ANCIENT && size == Size.LARGE))
                ? Girth.W125 : Girth.W10;
            placeSquare(tree, trunk[0], 0, 1, base);
        } else {
            tree.putWood(trunk[0], Material.LOG_Y, birch ? birchGirthV4(size, 0.0) : trunkGirthV4(wood, size, 0.0));
        }

        boolean allowGentleSway = !conifer && !birch && !poplar && !darkOak && wood != Wood.JUNGLE
            && !giantSpruce && size.ordinal() >= Size.MEDIUM.ordinal() && height >= 9;
        for (int y = 1; y <= boleHeight; y++) {
            double progress = (double) y / boleHeight;
            double bend = (giantSpruce || emergentSpruce ? lean * 0.16 : lean) * progress * progress;
            double sway = 0.0;
            if (allowGentleSway) {
                double amp = (scaffold == 2 || scaffold == 5) ? 0.85 : 0.42;
                sway = Math.sin(progress * Math.PI) * amp;
                if (size.ordinal() >= Size.MEDIUM_LARGE.ordinal() && site != Site.ALPINE) {
                    sway += Math.sin(progress * Math.PI * 2.0) * 0.28;
                }
            }
            Point prior = trunk[y - 1];
            Point next = new Point(
                (int) Math.round(Math.cos(heading) * bend + Math.sin(heading) * sway),
                y,
                (int) Math.round(Math.sin(heading) * bend - Math.cos(heading) * sway)
            );
            trunk[y] = next;
            if (giantSpruce) {
                if (progress < 0.22) {
                    lineSquare(tree, prior, next, -1, 1, Girth.W15);
                } else if (progress < 0.40) {
                    lineCross(tree, prior, next, Girth.W125);
                } else if (progress < 0.62) {
                    lineSquare(tree, prior, next, 0, 1, Girth.W10);
                } else {
                    tree.line(prior, next, progress < 0.84 ? Girth.W075 : Girth.W05);
                }
            } else if (fat2x2 && darkOak) {
                // Dark Oak keeps its stout 2x2 column intact all the way to the codominant vault split
                Girth colGirth = y == 1 && size == Size.LARGE ? Girth.W125 : Girth.W10;
                lineSquare(tree, prior, next, 0, 1, colGirth);
            } else if (fat2x2) {
                // Smooth multi-stage taper: 2x2 (2.0b) -> W15 (1.5b) -> W125 (1.25b) -> W10 (1.0b) -> W075
                if (progress < 0.30) {
                    lineSquare(tree, prior, next, 0, 1, Girth.W10);
                } else if (progress < 0.54) {
                    tree.line(prior, next, Girth.W15);
                } else if (progress < 0.76) {
                    tree.line(prior, next, Girth.W125);
                } else if (progress < 0.90) {
                    tree.line(prior, next, Girth.W10);
                } else {
                    tree.line(prior, next, Girth.W075);
                }
            } else {
                Girth girth = birch ? birchGirthV4(size, progress) : trunkGirthV4(wood, size, progress);
                tree.line(prior, next, girth);
            }
        }
        tree.trunkLength = tree.wood.size();

        // Roots in v4: STRICTLY ZERO on Birch (and Poplar/Acacia/Alder/Larch/Azalea) and ZERO on small/medium trees.
        // Only mature giants / fat2x2 / ancient broadleaves carry 2-4 compact, grounded buttress flares.
        if (wood == Wood.MANGROVE) {
            mangroveRootsV4(tree, trunk, heading, scaffold);
        } else if (giantSpruce || fat2x2
            || (size == Size.MEDIUM_LARGE && (wood == Wood.OAK || wood == Wood.PALE_OAK))) {
            tree.rootStart = tree.wood.size();
            int rootCount = giantSpruce ? 4 : (wood == Wood.CHERRY ? 2 : (darkOak && size == Size.LARGE ? 4 : (fat2x2 ? 3 : 2)));
            double rootReach = giantSpruce ? 2.15 : (wood == Wood.CHERRY ? 1.35 : (fat2x2 ? 1.75 : 1.30));
            double offset = giantSpruce ? 0.95 : (fat2x2 ? 0.52 : 0.0);
            compactButtressRootsV4(tree, trunk, heading, scaffold, rootCount, rootReach, offset, giantSpruce || (fat2x2 && wood != Wood.CHERRY));
            tree.rootEnd = tree.wood.size();
        }

        if (jungle != Jungle.NONE || wood == Wood.JUNGLE) {
            rainforestV4(tree, trunk, crownRadius, heading, scaffold, canopy, size, jungle == Jungle.BAMBOO);
            return tree.finish(true);
        }
        if (darkOak) {
            darkOakV4(tree, trunk, height, crownRadius, heading, scaffold, canopy, size, fat2x2);
            return tree.finish(true);
        }
        if (wood == Wood.ALDER) {
            alderV4(tree, trunk, crownRadius, heading, scaffold, size);
            return tree.finish(true);
        }
        if (larch) {
            larchV4(tree, trunk, crownRadius, heading, scaffold, canopy);
            return tree.finish(true);
        }
        if (birch) {
            silverBirchV4(tree, trunk, crownRadius, heading, scaffold, canopy, size);
            return tree.finish(true);
        }
        if (poplar) {
            poplarV4(tree, trunk, crownRadius, heading, scaffold, canopy, size);
            return tree.finish(true);
        }
        if (spruce) {
            int spire = size.ordinal() >= Size.MEDIUM.ordinal() ? 3 : 2;
            whorledSpruceV4(tree, trunk, crownRadius, heading, scaffold, canopy, size, giantSpruce, emergentSpruce, spire);
            return tree.finish(true);
        }
        sculptedBroadleafV4(tree, wood, trunk, crownRadius, heading, scaffold, canopy, size);
        return tree.finish(true);
    }

    private static Girth birchGirthV4(Size size, double progress) {
        if (size == Size.LARGE && progress < 0.16) return Girth.W10;
        if (size.ordinal() >= Size.MEDIUM_LARGE.ordinal() && progress < 0.52) return Girth.W075;
        if (size == Size.MEDIUM && progress < 0.42) return Girth.W075;
        return Girth.W05;
    }

    private static Girth trunkGirthV4(Wood wood, Size size, double progress) {
        if (wood == Wood.DARK_OAK) {
            return switch (size) {
                case SMALL -> progress < 0.55 ? Girth.W10 : Girth.W075;
                case MEDIUM_SMALL -> progress < 0.50 ? Girth.W125 : Girth.W10;
                case MEDIUM -> progress < 0.45 ? Girth.W15 : Girth.W125;
                case MEDIUM_LARGE, LARGE -> Girth.W125;
            };
        }
        boolean slender = wood == Wood.BIRCH || wood == Wood.POPLAR || wood == Wood.ACACIA
            || wood == Wood.AZALEA || wood == Wood.LARCH || wood == Wood.ALDER;
        if (slender) {
            return switch (size) {
                case SMALL -> Girth.W05;
                case MEDIUM_SMALL -> progress < 0.30 ? Girth.W075 : Girth.W05;
                case MEDIUM -> progress < 0.20 ? Girth.W10 : progress < 0.65 ? Girth.W075 : Girth.W05;
                case MEDIUM_LARGE -> progress < 0.18 ? Girth.W10 : progress < 0.62 ? Girth.W075 : Girth.W05;
                case LARGE -> progress < 0.24 ? Girth.W125 : progress < 0.56 ? Girth.W10 : progress < 0.84 ? Girth.W075 : Girth.W05;
            };
        }
        return switch (size) {
            case SMALL -> progress < 0.35 ? Girth.W075 : Girth.W05;
            case MEDIUM_SMALL -> progress < 0.28 ? Girth.W10 : progress < 0.72 ? Girth.W075 : Girth.W05;
            case MEDIUM -> progress < 0.22 ? Girth.W10 : progress < 0.68 ? Girth.W075 : Girth.W05;
            case MEDIUM_LARGE -> progress < 0.24 ? Girth.W125 : progress < 0.60 ? Girth.W10 : progress < 0.85 ? Girth.W075 : Girth.W05;
            case LARGE -> progress < 0.20 ? Girth.W125 : progress < 0.58 ? Girth.W10 : progress < 0.84 ? Girth.W075 : Girth.W05;
        };
    }

    // Compact, grounded buttress flares — 2 to 4 short tapered root toes hugging the trunk base instead of sprawling spider-legs.
    private static void compactButtressRootsV4(Builder tree, Point[] trunk, double heading, int scaffold,
                                               int count, double reach, double trunkOffset, boolean tallCollar) {
        double cx = trunkOffset > 0.3 && trunkOffset < 0.8 ? 0.5 : 0.0;
        double cz = cx;
        for (int i = 0; i < count; i++) {
            double angle = heading + (scaffold * 0.45) + i * (Math.PI * 2.0 / count) + tree.random.nextDouble(-0.28, 0.28);
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double r1 = trunkOffset + 0.95;
            double r2 = trunkOffset + reach * tree.random.nextDouble(0.85, 1.12);
            Point shoulder = new Point((int) Math.round(cx + cos * r1), tallCollar && i % 2 == 0 ? 1 : 0, (int) Math.round(cz + sin * r1));
            Point foot = new Point((int) Math.round(cx + cos * r2), 0, (int) Math.round(cz + sin * r2));
            Point anchor = trunk[Math.min(trunk.length - 1, shoulder.y())];
            tree.line(anchor, shoulder, Girth.W10);
            tree.line(shoulder, foot, Girth.W10);
        }
    }

    private static void mangroveRootsV4(Builder tree, Point[] trunk, double heading, int scaffold) {
        int count = 4;
        for (int i = 0; i < count; i++) {
            double angle = heading + i * (Math.PI * 0.5) + tree.random.nextDouble(-0.24, 0.24);
            Point origin = trunk[Math.min(trunk.length - 1, 3)];
            Point knee = radial(origin, angle, 2.0 + (i % 2) * 0.4, -1);
            Point foot = radial(origin, angle, 3.0 + ((i + scaffold) % 2) * 0.8, -origin.y());
            tree.cleanBranch(origin, knee, Girth.W075, true);
            tree.cleanBranch(knee, foot, Girth.W05, false);
            tree.putWood(foot, Material.ROOT, Girth.W10);
            tree.putWood(foot.move(0, 1, 0), Material.ROOT, Girth.W10);
        }
    }

    // Tall graceful silver birch: long bare white trunk, zero roots, 3-6 crisp ascending boughs with clean forks & lush feathery tufts.
    private static void silverBirchV4(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy, Size size) {
        int h = trunk.length - 1;
        int first = Math.max(5, (int) Math.round(h * (size.ordinal() <= Size.MEDIUM_SMALL.ordinal() ? 0.48 : 0.52)));
        int count = switch (size) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 4;
            case MEDIUM -> 5;
            case MEDIUM_LARGE -> 6;
            case LARGE -> 6;
        };
        double maxReach = Math.clamp(radius * 0.94, 2.5, 4.6);
        for (int i = 0; i < count; i++) {
            double t = count <= 1 ? 0.5 : (double) i / (count - 1);
            int y = Math.clamp(first + (int) Math.round((h - 2 - first) * t), first, h - 1);
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.22, 0.22);
            double envelope = 0.62 + 0.38 * Math.sin(Math.PI * (0.14 + 0.78 * t));
            double reach = Math.max(2.0, maxReach * envelope * tree.random.nextDouble(0.88, 1.08));
            int rise = Math.max(2, (int) Math.round(reach * (0.72 + 0.30 * t)));
            Point origin = trunk[y];
            Point elbow = radial(origin, angle, reach * 0.55, Math.max(1, rise / 2));
            Point tip = radial(origin, angle + (i % 2 == 0 ? 0.14 : -0.14), reach, rise);
            tree.cleanBranch(origin, elbow, Girth.W05, true);
            tree.cleanBranch(elbow, tip, Girth.W05, false);

            // Lush airy feathery birch foliage clusters + delicate hanging whips (full crown without hiding crisp white trunk)
            double pad = 1.65 + 0.14 * size.ordinal();
            tree.tuft(elbow.move(0, 1, 0), pad * 0.95, 1.55, pad * 0.95);
            tree.tuft(tip, pad * 1.15, 1.78, pad * 1.15);
            Point whip = radial(tip, angle, 1.0, 0);
            int drop = 2 + (t < 0.75 && (i + canopy) % 2 == 0 ? 1 : 0);
            for (int k = 0; k <= drop; k++) tree.leaves.add(whip.move(0, -k, 0));

            // One crisp secondary fork on longer lower/middle boughs of mature birches
            if (size.ordinal() >= Size.MEDIUM.ordinal() && reach >= 2.8 && t < 0.78) {
                double sideAngle = angle + (i % 2 == 0 ? 0.66 : -0.66);
                Point forkTip = radial(elbow, sideAngle, reach * 0.48, Math.max(1, rise / 2));
                tree.cleanBranch(elbow, forkTip, Girth.W05, false);
                tree.tuft(forkTip, pad * 1.02, 1.60, pad * 1.02);
                Point sideWhip = radial(forkTip, sideAngle, 1.0, 0);
                for (int k = 0; k <= 2; k++) tree.leaves.add(sideWhip.move(0, -k, 0));
            }
        }
        // Soft inner foliage linking the upper crown cleanly + graceful pointed apical plume
        for (int y = first + 2; y <= h; y += 2) {
            double t = (double) (y - first) / Math.max(1, h - first);
            double r = 1.45 + 0.55 * Math.sin(Math.PI * t);
            tree.tuft(trunk[y], r, 1.45, r);
        }
        Point top = trunk[h];
        tree.tuft(top.move(0, 1, 0), 1.80, 2.25, 1.80);
        for (int k = 1; k <= 3 + (size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? 1 : 0); k++) {
            tree.leaves.add(top.move(0, k, 0));
        }
    }

    // Slender autumn poplar column: clean sharply-ascending candle branches (60-75°) with full glowing flame canopy.
    private static void poplarV4(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy, Size size) {
        int h = trunk.length - 1;
        int first = Math.max(4, (int) Math.round(h * 0.34));
        int count = switch (size) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 4;
            case MEDIUM -> 5;
            case MEDIUM_LARGE -> 6;
            case LARGE -> 6;
        };
        double maxReach = Math.clamp(radius * 0.75, 1.9, 3.5);
        for (int i = 0; i < count; i++) {
            double t = count <= 1 ? 0.5 : (double) i / (count - 1);
            int y = Math.clamp(first + (int) Math.round((h - 3 - first) * t), first, h - 2);
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.20, 0.20);
            double belly = Math.sin(Math.PI * (0.16 + 0.76 * t));
            double reach = Math.max(1.5, maxReach * (0.50 + 0.50 * belly));
            int rise = Math.max(2, (int) Math.round(reach * 1.40));
            Point origin = trunk[y];
            Point tip = radial(origin, angle, reach, Math.min(rise, h - y + 1));
            tree.cleanBranch(origin, tip, Girth.W05, true);
            double lobe = Math.max(1.55, reach * 0.85);
            tree.tuft(radial(origin, angle, reach * 0.5, rise / 2), lobe * 0.96, 1.85, lobe * 0.96);
            tree.tuft(tip, lobe * 1.08, 2.05, lobe * 1.08);
        }
        for (int y = first; y <= h; y += 2) {
            double t = (double) (y - first) / Math.max(1, h - first);
            double r = 1.55 + 0.85 * Math.sin(Math.PI * t);
            tree.tuft(trunk[y], r, 1.75, r);
        }
        tree.tuft(trunk[h].move(0, 1, 0), 1.65, 2.55, 1.65);
        for (int k = 1; k <= 3; k++) tree.leaves.add(trunk[h].move(0, k, 0));
    }

    // Crisp tiered spruce: straight spire shaft, 3-4 clean drooping boughs per whorl (no 9-spoke saucers),
    // lush tapered needle skirts, crisp skylight bands between tiers, and sharp needle pinnacle.
    private static void whorledSpruceV4(Builder tree, Point[] trunk, double radius, double heading,
                                        int scaffold, int canopy, Size size, boolean giant, boolean emergent, int spire) {
        int h = trunk.length - 1;
        int bottom = Math.min(h - 3, Math.max(4, (int) Math.round(h * (giant ? 0.27 : emergent ? 0.28 : 0.26 + 0.02 * (scaffold % 3)))));
        int tier = 0;
        for (int y = bottom; y <= h - 2; tier++) {
            double t = (double) (y - bottom) / Math.max(1, h - bottom);
            double reach = Math.max(1.2, radius * (1.16 - 0.96 * t));
            double phase = heading + tier * 2.39996323 + tree.random.nextDouble(-0.14, 0.14);
            int count = giant && t < 0.35 ? 5 : (reach >= 3.2 ? 4 : 3);
            for (int i = 0; i < count; i++) {
                int stagger = (i + tier) % 2 == 0 ? 0 : (y + 1 <= h - 2 ? 1 : 0);
                Point base = trunk[y + stagger];
                double angle = phase + i * (Math.PI * 2.0 / count) + tree.random.nextDouble(-0.15, 0.15);
                double span = reach * tree.random.nextDouble(0.86, 1.08);
                double slope = 0.20 + 0.14 * (1.0 - t) + tree.random.nextDouble(-0.06, 0.06);
                int droop = Math.clamp((int) Math.round(span * slope), 0, Math.min(3, Math.max(0, base.y() - 3)));
                spruceBoughV4(tree, base, angle, span, droop, giant && t < 0.45 && span > 4.2);
            }
            int step = giant && t < 0.62 ? 5 : (emergent && t < 0.60 ? 4 : (reach > 3.2 ? 4 : 3));
            y += step;
        }
        // Light inner needle wrap around trunk + crisp pinnacle
        for (int y = bottom; y <= h; y++) {
            double t = (double) (y - bottom) / Math.max(1, h - bottom);
            double r = 1.18 + Math.min(0.68, 0.13 * radius) * (1.0 - t);
            if (giant && y < h * 0.72) r += 0.42;
            tree.tuft(trunk[y], r, 1.02, r);
        }
        if (spire > 1) tree.tuft(trunk[h].move(0, 1, 0), 1.12, 1.18, 1.12);
        for (int k = 1; k <= spire; k++) tree.leaves.add(trunk[h].move(0, k, 0));
    }

    private static void spruceBoughV4(Builder tree, Point base, double angle, double span, int droop, boolean thickBase) {
        Point elbow = radial(base, angle, span * 0.56, -droop / 2);
        Point woodTip = radial(base, angle, Math.max(1.0, span - 0.75), -Math.max(0, droop - 1));
        Point leafTip = radial(base, angle, span, -droop);
        tree.cleanBranch(base, elbow, thickBase ? Girth.W075 : Girth.W05, true);
        if (!elbow.equals(woodTip)) {
            tree.cleanBranch(elbow, woodTip, Girth.W05, false);
        }
        // Preserve the lush tapered spruce needle skirt around the clean single bough
        double ux = Math.cos(angle), uz = Math.sin(angle);
        double spread = Math.min(1.42, span * 0.24);
        int dx = leafTip.x() - base.x(), dz = leafTip.z() - base.z();
        for (int z = Math.min(0, dz) - 2; z <= Math.max(0, dz) + 2; z++) {
            for (int x = Math.min(0, dx) - 2; x <= Math.max(0, dx) + 2; x++) {
                double along = x * ux + z * uz;
                if (along < 0.25 || along > span + 0.95) continue;
                double t = along / (span + 0.95);
                double side = Math.abs(x * uz - z * ux);
                double width = 0.64 + spread * 4.0 * t * (1.0 - t);
                if (side > width + tree.random.nextDouble(-0.18, 0.16)) continue;
                double fall = droop * t * t + side * 0.36;
                int drop = Math.min(base.y() - 2, (int) Math.round(fall + tree.random.nextDouble(-0.22, 0.22)));
                Point p = base.move(x, -drop, z);
                tree.leaves.add(p);
                if (side < width * 0.72 || tree.random.nextDouble() < 0.38) tree.leaves.add(p.move(0, drop > 0 ? 1 : -1, 0));
                if (p.y() > 2 && t > 0.52 && tree.random.nextDouble() < 0.16) tree.leaves.add(p.move(0, -1, 0));
            }
        }
        tree.tuft(leafTip, 1.08, 1.36, 1.08);
        tree.leaves.add(woodTip.move(0, droop > 0 ? 1 : -1, 0));
    }

    // Signature V4 Dark Oak ("Ancient Roofed-Forest Giant"):
    // Low, stout trunk (2x2 from MEDIUM_LARGE upward) splaying cleanly at wide angles into 3-4 sculpted arched
    // primary limbs (never a club-like knot, never a tall thin Oak pole!), each Y-forking into a wide low
    // overhanging eave limb + an ascending upper-vault limb that build a lush, heavy, two-tier rounded dome
    // canopy with shadowy overhanging edges.
    private static void darkOakV4(Builder tree, Point[] trunk, int targetHeight, double radius,
                                  double heading, int scaffold, int canopy, Size size, boolean fat2x2) {
        int splitY = trunk.length - 1;
        Point crownBase = trunk[splitY];
        int canopyRise = switch (size) {
            case SMALL -> 5;
            case MEDIUM_SMALL -> 6;
            case MEDIUM -> 7;
            case MEDIUM_LARGE -> 8;
            case LARGE -> 10 + (scaffold % 2);
        };
        int leaders = fat2x2 ? 4 : (size == Size.MEDIUM ? 4 : 3);
        double maxReach = switch (size) {
            case SMALL -> Math.clamp(radius * 0.96, 3.8, 4.8);
            case MEDIUM_SMALL -> Math.clamp(radius * 1.00, 4.6, 5.8);
            case MEDIUM -> Math.clamp(radius * 1.02, 5.5, 6.8);
            case MEDIUM_LARGE -> Math.clamp(radius * 1.02, 6.6, 8.0);
            case LARGE -> Math.clamp(radius * 1.04, 7.6, 8.8);
        };
        double lobe = switch (size) {
            case SMALL -> 2.15;
            case MEDIUM_SMALL -> 2.40;
            case MEDIUM -> 2.70;
            case MEDIUM_LARGE -> 3.05;
            case LARGE -> 3.35;
        };
        double depth = (fat2x2 ? 2.55 : 2.15) + 0.09 * canopy;

        // 2x2 corner offsets & outward quadrant angles so the 4 limbs splay cleanly without clumping
        int[][] corners = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        double[] cornerAngles = {-3.0 * Math.PI / 4.0, -Math.PI / 4.0, Math.PI / 4.0, 3.0 * Math.PI / 4.0};

        // Central upper-dome vault leader: rises 1-2 blocks prouder than outer boughs for an organic billowing dome (never a flat box!)
        Point domeBase = fat2x2 ? crownBase.move((scaffold & 1), 0, ((scaffold >> 1) & 1)) : crownBase;
        Point domeMid = clampHorizontal(radial(domeBase, heading, Math.min(1.5, maxReach * 0.18), Math.max(2, canopyRise / 2)), 4);
        Point domeApex = clampHorizontal(radial(domeMid, heading + Math.PI * 0.72, Math.min(1.9, maxReach * 0.24), Math.max(3, canopyRise + 1 - (domeMid.y() - domeBase.y()))), 5);
        tree.cleanBranch(domeBase, domeMid, fat2x2 ? Girth.W075 : Girth.W05, true);
        tree.cleanBranch(domeMid, domeApex, Girth.W05, false);
        tree.tuft(domeApex.move(0, 1, 0), lobe * 1.44, depth * 1.18, lobe * 1.40);
        tree.tuft(domeMid.move(0, 1, 0), lobe * 1.10, depth * 0.94, lobe * 1.10);

        for (int i = 0; i < leaders; i++) {
            double angle;
            Point origin;
            if (fat2x2) {
                int cx = corners[i][0];
                int cz = corners[i][1];
                origin = crownBase.move(cx, 0, cz);
                angle = cornerAngles[i] + tree.random.nextDouble(-0.22, 0.22);
            } else {
                int dropY = (i == 0 && splitY >= 4 && size.ordinal() >= Size.MEDIUM.ordinal()) ? -1 : 0;
                origin = trunk[splitY + dropY];
                angle = heading + i * (Math.PI * 2.0 / leaders) + tree.random.nextDouble(-0.20, 0.20);
            }

            double asym = 0.90 + 0.16 * Math.cos(angle - heading);
            double reach = Math.min(9.0, maxReach * asym * tree.random.nextDouble(0.92, 1.09));
            int tierOffset = ((i + canopy) % 3) - 1; // -1, 0, +1 organic asymmetry

            // 1. Clean wide-angle primary limb splaying outward from the low trunk (W075 -> crisp, zero blocky club!)
            int elbowRise = Math.max(2, Math.min(4, (int) Math.round(canopyRise * 0.32) + (i % 2)));
            Point elbow = clampHorizontal(radial(origin, angle, reach * 0.48, elbowRise), 6);
            Girth primaryGirth = (size.ordinal() >= Size.MEDIUM.ordinal()) ? Girth.W075 : Girth.W05;
            tree.cleanBranch(origin, elbow, primaryGirth, true);

            // 2. Lower wide-sweeping eave bough (forms the low shadowy overhanging skirt of Dark Forest!)
            int eaveRise = Math.max(1, (int) Math.round(canopyRise * 0.16) + (tierOffset > 0 ? 1 : 0));
            Point eaveTip = clampHorizontal(radial(elbow, angle + ((i % 2 == 0) ? 0.12 : -0.12), reach * 0.56, eaveRise), 9);
            tree.cleanBranch(elbow, eaveTip, Girth.W05, false);

            // Lush lower-tier canopy skirt cushions (wide, heavy, sheltering the ground below)
            tree.tuft(elbow.move(0, 2, 0), lobe * 1.12, depth * 0.94, lobe * 1.08);
            tree.tuft(eaveTip.move(0, 1, 0), lobe * 1.18, depth * 0.88, lobe * 1.16);
            addDarkOakEaveDrapes(tree, eaveTip, angle, Math.max(1.5, lobe * 0.66), size);

            // 3. Sweeping diagonal upper-vault fork (fanned outward, sitting 1-2b below domeApex for a natural rounded dome!)
            if (size.ordinal() >= Size.MEDIUM_SMALL.ordinal()) {
                double upperAngle = angle + ((i % 2 == 0) ? -0.42 : 0.42);
                double upperReach = Math.clamp(reach * 0.48, 2.4, 4.4);
                int upperRise = Math.max(2, (int) Math.round(canopyRise * 0.38) + (tierOffset == 0 ? 1 : 0));
                Point upperTip = clampHorizontal(radial(elbow, upperAngle, upperReach, upperRise), 8);
                tree.cleanBranch(elbow, upperTip, Girth.W05, false);
                tree.tuft(upperTip.move(0, 1, 0), lobe * 1.14, depth * 0.98, lobe * 1.12);
            }

            // 4. On MEDIUM_LARGE/LARGE, one crisp lateral bridging bough closing the roofed canopy between corners
            if (fat2x2) {
                double sideDir = (i % 2 == 0) ? 1.0 : -1.0;
                double sideAngle = angle + sideDir * 0.78;
                Point sideTip = clampHorizontal(radial(elbow, sideAngle, Math.clamp(reach * 0.44, 2.4, 3.8), Math.max(1, eaveRise)), 9);
                if (!sideTip.equals(elbow)) {
                    tree.cleanBranch(elbow, sideTip, Girth.W05, false);
                    tree.tuft(sideTip.move(0, 1, 0), lobe * 1.08, depth * 0.90, lobe * 1.06);
                    addDarkOakEaveDrapes(tree, sideTip, sideAngle, Math.max(1.4, lobe * 0.55), size);
                }
            }
        }
    }

    private static Point clampHorizontal(Point p, int maxAbs) {
        int x = Math.clamp(p.x(), -maxAbs, maxAbs);
        int z = Math.clamp(p.z(), -maxAbs, maxAbs);
        return (x == p.x() && z == p.z()) ? p : new Point(x, p.y(), z);
    }

    // Subtle 1-2 block dark-forest overhanging leaf eaves around the outer rim (never willow curtains, always clear underneath)
    private static void addDarkOakEaveDrapes(Builder tree, Point tip, double angle, double spread, Size size) {
        if (tip.y() < 5) {
            return;
        }
        int drops = size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? 3 : 2;
        for (int k = 0; k < drops; k++) {
            double a = angle + (k - (drops - 1) * 0.5) * 0.72;
            Point edge = radial(tip, a, spread, 0);
            if (Math.abs(edge.x()) > REACH - 1 || Math.abs(edge.z()) > REACH - 1) {
                continue;
            }
            int len = 1 + (edge.y() >= 7 && tree.random.nextDouble() < 0.45 ? 1 : 0);
            for (int dy = 0; dy <= len; dy++) {
                if (edge.y() - dy >= 4) {
                    tree.leaves.add(edge.move(0, -dy, 0));
                }
            }
        }
    }

    // Sculpted architectural broadleaf (Oak, Pale Oak, Cherry, Acacia, Mangrove, Azalea):
    // 3-5 clearly separated primary limbs radiating cleanly from the trunk, each with a sharp Y-fork into open air
    // carrying lush separate leaf pads so the wooden skeleton reads unmistakably from below!
    private static void sculptedBroadleafV4(Builder tree, Wood wood, Point[] trunk, double radius,
                                            double heading, int scaffold, int canopy, Size size) {
        int h = trunk.length - 1;
        if (wood == Wood.ACACIA) {
            acaciaV4(tree, trunk, radius, heading, scaffold, canopy, size);
            return;
        }
        int count = switch (size) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 3;
            case MEDIUM -> 4;
            case MEDIUM_LARGE -> 4;
            case LARGE -> 4 + (scaffold % 2);
        };
        if (wood == Wood.CHERRY && count > 4) count = 4;

        double reachMul = switch (wood) {
            case DARK_OAK -> 1.24;
            case CHERRY -> 1.20;
            case OAK -> 1.20;
            case PALE_OAK -> 0.98;
            case MANGROVE -> 1.06;
            default -> 0.96;
        };
        double startLow = switch (wood) {
            case DARK_OAK -> 0.38;
            case CHERRY -> 0.40;
            case PALE_OAK -> 0.50;
            case OAK -> 0.42;
            default -> 0.46;
        };
        double startHigh = switch (wood) {
            case DARK_OAK -> 0.64;
            case CHERRY -> 0.66;
            case PALE_OAK -> 0.78;
            default -> 0.74;
        };
        double lobe = Math.clamp(radius * (wood == Wood.DARK_OAK ? 0.60 : wood == Wood.CHERRY ? 0.62 : 0.56), 1.95, 3.95);
        double depth = (wood == Wood.CHERRY ? 1.85 : wood == Wood.DARK_OAK ? 2.40 : 2.10)
            + 0.08 * canopy + 0.07 * radius;
        depth *= 0.74 + 0.26 * size.height;

        // Rounded majestic dome crown over the central leader (sits proudly higher than outer limb tips — never a flat V-cup!)
        tree.tuft(trunk[h].move(0, 2, 0), lobe * 1.45, depth + 0.55, lobe * 1.40);
        if (h >= 7) {
            tree.tuft(trunk[Math.max(3, h - 2)].move(0, 1, 0), lobe * 1.15, depth * 0.92, lobe * 1.15);
        }

        Girth primaryGirth = size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? Girth.W075 : Girth.W05;
        Girth secondaryGirth = size == Size.LARGE ? Girth.W075 : Girth.W05;

        // Distribute primary limbs evenly around 2*PI with subtle organic jitter so NO two limbs collide into a knot
        int[] order = new int[count];
        for (int i = 0; i < count; i++) order[i] = i;
        for (int i = count - 1; i > 0; i--) {
            int j = tree.random.nextInt(i + 1);
            int tmp = order[i]; order[i] = order[j]; order[j] = tmp;
        }
        for (int i = 0; i < count; i++) {
            double t = count <= 1 ? 0.5 : (double) i / (count - 1);
            int sector = order[i];
            double angle = heading + sector * (Math.PI * 2.0 / count) + tree.random.nextDouble(-0.20, 0.20);
            double asym = 1.0 + 0.14 * Math.cos(angle - heading);
            double reach = Math.min(11.0, radius * reachMul * (1.14 - 0.24 * t) * asym * tree.random.nextDouble(0.90, 1.08));
            int originY = Math.clamp((int) Math.round(h * (startLow + (startHigh - startLow) * t)), 2, Math.max(2, h - 1));
            Point origin = trunk[originY];

            // Outer limbs stay slightly below apex h so the crown forms a lush natural dome
            int rise = switch (wood) {
                case CHERRY -> Math.max(1, (int) Math.round((h - originY) * 0.52 + (i % 2)));
                case PALE_OAK -> Math.max(2, (int) Math.round((h - originY) * 0.80 + 1));
                default -> Math.max(1, (int) Math.round((h - originY) * 0.62 + (t * 1.2 - 0.5)));
            };

            if (size == Size.SMALL) {
                Point tip = radial(origin, angle, Math.max(1.8, reach * 0.90), rise);
                tree.cleanBranch(origin, tip, Girth.W05, true);
                tree.tuft(tip.move(0, 1, 0), lobe * 1.12, depth, lobe * 1.08);
                continue;
            }

            // Muscular 2-stage primary limb -> clean Y-fork at 58% reach into two diverging slender sub-branches
            Point elbow = radial(origin, angle - 0.10, reach * 0.34, Math.max(1, rise / 3));
            Point fork = radial(origin, angle, reach * 0.58, Math.max(1, (rise * 2) / 3));
            tree.cleanBranch(origin, elbow, primaryGirth, true);
            tree.cleanBranch(elbow, fork, secondaryGirth, false);

            double forkSpread = 0.54 + tree.random.nextDouble(-0.07, 0.10);
            double subReach = Math.max(1.8, reach * 0.43);
            int upLeft = Math.max(1, rise - (fork.y() - origin.y()));
            int upRight = Math.max(0, rise - (fork.y() - origin.y()) - 1);
            Point leftTip = radial(fork, angle - forkSpread, subReach * 1.04, upLeft);
            Point rightTip = radial(fork, angle + forkSpread, subReach * 0.92, upRight);
            tree.cleanBranch(fork, leftTip, Girth.W05, false);
            tree.cleanBranch(fork, rightTip, Girth.W05, false);

            // Lush organic canopy pads perched over the fork & both tips (preserving our beloved rich foliage!)
            tree.tuft(fork.move(0, 1, 0), lobe * 0.96, depth * 0.92, lobe * 0.94);
            tree.tuft(leftTip.move(0, 1, 0), lobe * 1.18, depth * 1.04, lobe * 1.12);
            tree.tuft(rightTip.move(0, 1, 0), lobe * 1.10, depth * 0.98, lobe * 1.14);

            // Pale oak signature hanging wisps at branch ends
            if (wood == Wood.PALE_OAK) {
                for (Point tip : new Point[]{leftTip, rightTip}) {
                    for (int k = 0; k < 2; k++) {
                        Point hang = radial(tip, angle + (k == 0 ? -0.4 : 0.4), 1.4, 0);
                        int drop = 2 + tree.random.nextInt(3);
                        for (int dy = 0; dy <= drop && hang.y() - dy >= 2; dy++) {
                            tree.leaves.add(hang.move(0, -dy, 0));
                        }
                    }
                }
            }
        }
    }

    // Iconic clean savanna acacia: leaning trunk splitting sharply into 2-3 diagonal V-arms holding wide umbrella plates.
    private static void acaciaV4(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy, Size size) {
        int h = trunk.length - 1;
        int arms = size == Size.SMALL ? 2 : (size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? 3 : 2 + (scaffold % 2));
        double capR = Math.clamp(radius * 0.72, 2.5, 4.9);
        tree.tuft(trunk[h].move(0, 1, 0), capR * 1.05, 1.48, capR * 1.02);
        for (int i = 0; i < arms; i++) {
            double t = arms <= 1 ? 0.5 : (double) i / (arms - 1);
            int originY = Math.clamp((int) Math.round(h * (0.52 + 0.24 * t)), 3, Math.max(3, h - 1));
            Point origin = trunk[originY];
            double angle = heading + i * (Math.PI * 2.0 / arms) + tree.random.nextDouble(-0.28, 0.28);
            double reach = Math.min(9.5, radius * (1.12 - 0.16 * t) * tree.random.nextDouble(0.90, 1.12));
            int rise = Math.max(2, (int) Math.round((h - originY) * 0.85 + 2));
            Point elbow = radial(origin, angle, reach * 0.56, Math.max(1, (rise * 2) / 3));
            Point tip = radial(origin, angle, reach, rise);
            tree.cleanBranch(origin, elbow, size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? Girth.W075 : Girth.W05, true);
            tree.cleanBranch(elbow, tip, Girth.W05, false);
            tree.tuft(tip.move(0, 1, 0), capR * 1.16, 1.48, capR * 1.12);
            if (size.ordinal() >= Size.MEDIUM.ordinal() && i < 2) {
                Point forkTip = radial(elbow, angle + (i == 0 ? 0.72 : -0.72), reach * 0.46, Math.max(1, rise / 3 + 1));
                tree.cleanBranch(elbow, forkTip, Girth.W05, false);
                tree.tuft(forkTip.move(0, 1, 0), capR * 0.96, 1.38, capR * 0.94);
            }
        }
    }

    // Crisp V4 rainforest emergent: straight monumental bole, 4-6 well-spaced wide parasol limbs with clean forks & lush tropical tiers.
    private static void rainforestV4(Builder tree, Point[] trunk, double radius, double heading, int scaffold,
                                     int canopy, Size size, boolean bamboo) {
        int h = trunk.length - 1;
        double spread = Math.min(12.5, radius * (bamboo ? 0.96 : 1.08));
        double cap = Math.clamp(spread * 0.78, 2.5, 5.8);
        tree.tuft(trunk[h].move(0, 1, 0), cap, 2.55, cap * 0.96);
        int arms = switch (size) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 4;
            case MEDIUM -> 4 + (scaffold % 2);
            case MEDIUM_LARGE -> 5;
            case LARGE -> 6;
        };
        if (bamboo && arms > 3) arms--;
        for (int i = 0; i < arms; i++) {
            double t = arms <= 1 ? 0.5 : (double) i / (arms - 1);
            int originY = Math.clamp((int) Math.round(h * (0.42 + 0.44 * t)), 4, Math.max(4, h - 1));
            Point origin = trunk[originY];
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.20, 0.20);
            double reach = spread * (0.70 + 0.40 * t) * tree.random.nextDouble(0.92, 1.08);
            int rise = Math.max(1, (int) Math.round(reach * 0.34));
            Point fork = radial(origin, angle, reach * 0.56, Math.max(1, rise / 2));
            Point tip = radial(origin, angle + 0.18, reach, rise);
            Girth baseG = size.ordinal() >= Size.MEDIUM.ordinal() ? Girth.W075 : Girth.W05;
            tree.cleanBranch(origin, fork, baseG, true);
            tree.cleanBranch(fork, tip, Girth.W05, false);
            double pad = Math.clamp(spread * (0.46 + 0.16 * t), 2.15, 4.45);
            double padH = 1.95 + 0.55 * (size.ordinal() / 4.0);
            tree.tuft(fork.move(0, 1, 0), pad * 0.86, padH * 0.90, pad * 0.86);
            tree.tuft(tip.move(0, 1, 0), pad * 1.12, padH * 1.05, pad * 1.08);
            if (size.ordinal() >= Size.MEDIUM.ordinal() && t >= 0.35) {
                Point side = radial(fork, angle - 0.68, reach * 0.48, Math.max(1, rise / 2));
                tree.cleanBranch(fork, side, Girth.W05, false);
                tree.tuft(side.move(0, 1, 0), pad * 1.02, padH * 0.96, pad * 1.04);
            }
        }
    }

    // Crisp V4 Larch: staggered slender drooping-then-upturned boughs every 2 blocks with lush golden needle sprays.
    private static void larchV4(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy) {
        int h = trunk.length - 1;
        int first = Math.max(4, (int) Math.round(h * 0.28));
        int tier = 0;
        for (int y = first; y <= h - 2; y += 2, tier++) {
            double t = (double) (y - first) / Math.max(1, h - 2 - first);
            double span = Math.max(1.5, radius * (1.06 - 0.78 * t) * tree.random.nextDouble(0.88, 1.08));
            int count = (t < 0.55 && span > 3.0) ? 2 : 1;
            double baseAngle = heading + tier * 2.39996323 + tree.random.nextDouble(-0.18, 0.18);
            for (int k = 0; k < count; k++) {
                double angle = baseAngle + k * Math.PI + (k > 0 ? tree.random.nextDouble(-0.35, 0.35) : 0.0);
                double bSpan = k == 0 ? span : span * 0.74;
                Point base = trunk[Math.min(h - 2, y + k)];
                int drop = base.y() >= 5 && bSpan > 2.8 && t < 0.55 ? 1 : 0;
                Point elbow = radial(base, angle, bSpan * 0.60, -drop);
                Point tip = radial(base, angle, bSpan, 1 - drop);
                tree.cleanBranch(base, elbow, bSpan > 4.2 ? Girth.W075 : Girth.W05, true);
                tree.cleanBranch(elbow, tip, Girth.W05, false);
                tree.tuft(radial(base, angle, bSpan * 0.32, 0), 1.48, 1.25, 1.48);
                tree.tuft(elbow, 1.62, 1.32, 1.62);
                tree.tuft(tip, 1.56, 1.45, 1.56);
                tree.leaves.add(tip.move(0, 1, 0));
                if (bSpan > 3.0 && (tier + canopy) % 2 == 0) {
                    tree.leaves.add(elbow.move(0, -1, 0));
                    tree.leaves.add(elbow.move(0, -2, 0));
                }
            }
        }
        for (int y = h - 3; y <= h; y++) tree.tuft(trunk[y], 1.48, 1.25, 1.48);
        tree.leaves.add(trunk[h].move(0, 1, 0));
        tree.leaves.add(trunk[h].move(0, 2, 0));
    }

    // Crisp V4 Alder: clean coppice stool with 1-2 clearly separated ascending side leaders and uncluttered upper forks.
    private static void alderV4(Builder tree, Point[] trunk, double radius, double heading, int scaffold, Size size) {
        int h = trunk.length - 1;
        int stems = size == Size.SMALL || (size != Size.LARGE && scaffold % 3 == 0) ? 1 : 2;
        double lobe = Math.clamp(radius * 0.54, 1.75, 2.85);
        double depth = Math.clamp(h * 0.19, 1.90, 3.10);
        tree.tuft(trunk[h].move(0, 1, 0), lobe, depth, lobe * 1.05);
        for (int i = 0; i < stems; i++) {
            double angle = heading + Math.PI + (stems == 1 ? 0 : (i == 0 ? -1.05 : 1.05))
                + tree.random.nextDouble(-0.22, 0.22);
            double span = Math.max(2.4, radius * tree.random.nextDouble(0.84, 1.06));
            Point origin = trunk[Math.min(h - 2, 1 + i)];
            int rise = Math.max(3, (int) Math.round(h * tree.random.nextDouble(0.76, 0.94)) - origin.y() - i);
            Point knee = radial(origin, angle, span * 0.52, Math.max(1, rise / 3));
            Point fork = radial(origin, angle + 0.12, span * 0.84, (2 * rise) / 3);
            Point tip = radial(origin, angle, span, rise);
            tree.cleanBranch(origin, knee, size.ordinal() >= Size.MEDIUM.ordinal() ? Girth.W075 : Girth.W05, true);
            tree.cleanBranch(knee, fork, Girth.W05, false);
            tree.cleanBranch(fork, tip, Girth.W05, false);
            tree.tuft(tip.move(0, 1, 0), lobe * 1.05, depth, lobe);
            if (size.ordinal() >= Size.MEDIUM.ordinal()) {
                double side = angle + (i == 0 ? -1.08 : 1.08);
                Point fan = radial(fork, side, lobe * 0.95, Math.max(1, rise / 5));
                tree.cleanBranch(fork, fan, Girth.W05, false);
                tree.tuft(fan, lobe * 0.90, depth * 0.84, lobe * 0.92);
            }
        }
        int shoots = 2 + (size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? 1 : 0);
        for (int i = 0; i < shoots; i++) {
            double t = shoots <= 1 ? 0.5 : (double) i / (shoots - 1);
            Point base = trunk[Math.clamp((int) Math.round(h * (0.48 + 0.34 * t)), 2, h - 1)];
            double angle = heading + (i - 0.5) * 1.65 + tree.random.nextDouble(-0.24, 0.24);
            Point end = radial(base, angle, radius * (0.78 - 0.22 * t), 1 + h / 8);
            tree.cleanBranch(base, end, Girth.W05, true);
            tree.tuft(end.move(0, 1, 0), lobe * 0.88, depth * 0.85, lobe * 0.88);
        }
    }

    // Crisp V4 Weeping Willow: 3-5 graceful arching boughs (no 200-block wood broccoli!), minimal grounded bank roots,
    // and full lush 6-9 block weeping foliage curtains draping down over the water.
    private static Voxel[] willowV4(Size age, int biomeSalt, int variant, int sizeUnits) {
        double scale = sizeUnits / 16.0;
        int scaffold = variant % 6;
        int canopy = variant / 6;
        int baseHeight = switch (age) {
            case SMALL -> 7;
            case MEDIUM_SMALL -> 9;
            case MEDIUM -> 12;
            case MEDIUM_LARGE -> 15;
            case LARGE -> 18;
        };
        double baseRadius = switch (age) {
            case SMALL -> 3.6;
            case MEDIUM_SMALL -> 4.7;
            case MEDIUM -> 5.8;
            case MEDIUM_LARGE -> 6.9;
            case LARGE -> 8.0;
        };
        int fringe = switch (age) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 4;
            case MEDIUM -> 5;
            case MEDIUM_LARGE -> 6;
            case LARGE -> 7;
        };
        SplittableRandom random = new SplittableRandom(mix(biomeSalt * 0xD6E8FEB86659FD93L
            ^ (age.ordinal() + 1) * 0xA0761D6478BD642FL ^ variant * 0x632BE59BD9B4E019L));
        Builder tree = new Builder(random);
        int height = Math.max(5, (int) Math.round((baseHeight + (scaffold % 3 - 1) * 0.8) * scale));
        double spread = baseRadius * (0.90 + canopy * 0.06) * scale;
        double heading = random.nextDouble(Math.PI * 2.0);
        double lean = scale * (0.9 + scaffold * 0.30);

        Point[] trunk = new Point[height + 1];
        trunk[0] = new Point(0, 0, 0);
        boolean fatWillow = age == Size.LARGE;
        if (fatWillow) {
            placeSquare(tree, trunk[0], 0, 1, Girth.W125);
        } else {
            tree.putWood(trunk[0], Material.LOG_Y, trunkGirthV4(Wood.OAK, age, 0.0));
        }
        for (int y = 1; y <= height; y++) {
            double progress = y / (double) height;
            trunk[y] = radial(new Point(0, y, 0), heading, lean * progress * progress, 0);
            if (fatWillow && progress < 0.45) {
                Girth band = progress < 0.22 ? Girth.W125 : Girth.W10;
                lineSquare(tree, trunk[y - 1], trunk[y], 0, 1, band);
            } else {
                tree.line(trunk[y - 1], trunk[y], trunkGirthV4(Wood.OAK, age, progress));
            }
        }
        tree.trunkLength = tree.wood.size();

        // Compact bank-anchoring roots only on MEDIUM+ willows (2 on MEDIUM, 3 on ML/LARGE -> 4-9 blocks instead of 26!)
        if (age.ordinal() >= Size.MEDIUM.ordinal()) {
            tree.rootStart = tree.wood.size();
            int rootCount = age == Size.MEDIUM ? 2 : 3;
            double rootReach = fatWillow ? 1.85 : 1.40;
            compactButtressRootsV4(tree, trunk, heading, scaffold, rootCount, rootReach, fatWillow ? 0.55 : 0.0, fatWillow);
            tree.rootEnd = tree.wood.size();
        }

        // Lush central dome crown
        Point crown = trunk[height];
        tree.tuft(crown.move(0, 1, 0), Math.max(2.15, spread * 0.68), 2.4 + scale * 0.72, Math.max(2.15, spread * 0.66));
        if (height >= 6) {
            tree.tuft(trunk[Math.max(3, (int) (height * 0.78))], Math.max(1.75, spread * 0.50), 1.75, Math.max(1.75, spread * 0.50));
        }

        int arms = switch (age) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 4;
            case MEDIUM -> 4;
            case MEDIUM_LARGE -> 5;
            case LARGE -> 5;
        };
        Girth primaryLimb = age.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? Girth.W075 : Girth.W05;
        for (int arm = 0; arm < arms; arm++) {
            double t = arms <= 1 ? 0.5 : (double) arm / (arms - 1);
            double angle = heading + arm * (2.0 * Math.PI / arms) + random.nextDouble(-0.22, 0.22);
            double reach = spread * random.nextDouble(0.86, 1.12);
            int rootY = Math.clamp((int) Math.round(height * (0.48 + 0.28 * t)), 2, Math.max(2, height - 1));
            Point base = trunk[rootY];
            int lift = Math.max(2, (int) Math.round(height * (0.24 + (arm % 2) * 0.05)));
            Point arch = radial(base, angle, reach * 0.58, lift + Math.max(1, height / 9));
            Point tip = radial(base, angle + (arm % 2 == 0 ? 0.12 : -0.10), reach, Math.max(0, lift - 1));
            tree.cleanBranch(base, arch, primaryLimb, true);
            tree.cleanBranch(arch, tip, Girth.W05, false);

            double cushion = Math.max(1.55, spread * (0.36 + canopy * 0.020));
            tree.tuft(arch.move(0, 1, 0), cushion * 1.25, 1.85 + scale * 0.50, cushion * 1.22);
            tree.tuft(tip.move(0, 1, 0), cushion * 1.15, 1.62 + scale * 0.40, cushion * 1.15);

            // One crisp secondary weeping fork on mature willows
            Point[] curtainAnchors;
            if (age.ordinal() >= Size.MEDIUM_LARGE.ordinal()) {
                double sideAngle = angle + (arm % 2 == 0 ? 0.56 : -0.56);
                Point sideTip = radial(arch, sideAngle, reach * 0.46, -1);
                tree.cleanBranch(arch, sideTip, Girth.W05, false);
                tree.tuft(sideTip.move(0, 1, 0), cushion * 1.02, 1.50, cushion * 1.02);
                curtainAnchors = new Point[]{tip, sideTip, radial(tip, angle + Math.PI / 2.0, 1.3, 0), radial(tip, angle - Math.PI / 2.0, 1.3, 0)};
            } else {
                curtainAnchors = new Point[]{tip, radial(tip, angle + Math.PI / 2.0, 1.2, 0), radial(tip, angle - Math.PI / 2.0, 1.2, 0)};
            }

            double facingDot = Math.cos(angle - heading);
            int maxCurtain = (age.ordinal() >= Size.MEDIUM.ordinal() && facingDot > 0.25) ? 9 : 7;
            int bonus = (age.ordinal() >= Size.MEDIUM.ordinal() && facingDot > 0.25) ? 2 : 0;
            for (int c = 0; c < curtainAnchors.length; c++) {
                Point anchor = curtainAnchors[c];
                tree.leaves.add(anchor);
                int length = (int) Math.round(fringe * Math.sqrt(scale)) + (arm + c + canopy) % 3 - 1 + bonus;
                willowCurtain(tree, anchor, angle, Math.max(2, Math.min(maxCurtain, length)), (arm + c) % 2 == 0);
            }
        }
        return tree.finish(true, 12);
    }

    private static void placeSquare(Builder tree, Point origin, int min, int max, Girth girth) {
        for (int dz = min; dz <= max; dz++) {
            for (int dx = min; dx <= max; dx++) {
                tree.putWood(origin.move(dx, 0, dz), Material.LOG_Y, girth);
            }
        }
    }

    private static void lineSquare(Builder tree, Point prior, Point next, int min, int max, Girth girth) {
        for (int dz = min; dz <= max; dz++) {
            for (int dx = min; dx <= max; dx++) {
                tree.line(prior.move(dx, 0, dz), next.move(dx, 0, dz), girth);
            }
        }
    }

    private static void lineCross(Builder tree, Point prior, Point next, Girth girth) {
        tree.line(prior, next, girth);
        tree.line(prior.move(1, 0, 0), next.move(1, 0, 0), girth);
        tree.line(prior.move(-1, 0, 0), next.move(-1, 0, 0), girth);
        tree.line(prior.move(0, 0, 1), next.move(0, 0, 1), girth);
        tree.line(prior.move(0, 0, -1), next.move(0, 0, -1), girth);
    }

    private static Girth trunkGirth(Wood wood, Size size, double progress, boolean inButtress) {
        if (inButtress) return Girth.W10;
        if (wood == Wood.ALDER || wood == Wood.LARCH) {
            if (progress < 0.16 && size == Size.LARGE) return Girth.W125;
            if (progress < 0.38 && size.ordinal() >= Size.MEDIUM.ordinal()) return Girth.W10;
            return progress < 0.70 ? Girth.W075 : Girth.W05;
        }
        boolean slender = wood == Wood.BIRCH || wood == Wood.POPLAR || wood == Wood.ACACIA || wood == Wood.AZALEA;
        if (slender) {
            return switch (size) {
                case SMALL -> Girth.W05;
                case MEDIUM_SMALL -> progress < 0.35 ? Girth.W075 : Girth.W05;
                case MEDIUM -> progress < 0.25 ? Girth.W10 : progress < 0.72 ? Girth.W075 : Girth.W05;
                case MEDIUM_LARGE -> progress < 0.20 ? Girth.W125 : progress < 0.55 ? Girth.W10 : progress < 0.85 ? Girth.W075 : Girth.W05;
                case LARGE -> progress < 0.26 ? Girth.W15 : progress < 0.55 ? Girth.W125 : progress < 0.80 ? Girth.W10 : Girth.W075;
            };
        }
        return switch (size) {
            case SMALL -> progress < 0.42 ? Girth.W075 : Girth.W05;
            case MEDIUM_SMALL -> progress < 0.32 ? Girth.W10 : progress < 0.76 ? Girth.W075 : Girth.W05;
            case MEDIUM -> progress < 0.24 ? Girth.W125 : progress < 0.64 ? Girth.W10 : progress < 0.88 ? Girth.W075 : Girth.W05;
            case MEDIUM_LARGE -> progress < 0.20 ? Girth.W15 : progress < 0.48 ? Girth.W125 : progress < 0.78 ? Girth.W10 : Girth.W075;
            case LARGE -> progress < 0.24 ? Girth.W15 : progress < 0.54 ? Girth.W125 : progress < 0.80 ? Girth.W10 : progress < 0.93 ? Girth.W075 : Girth.W05;
        };
    }

    private static Girth limbGirth(Wood wood, Size size) {
        boolean slender = wood == Wood.BIRCH || wood == Wood.POPLAR || wood == Wood.ACACIA || wood == Wood.AZALEA;
        if (slender) return size == Size.LARGE ? Girth.W075 : Girth.W05;
        if (wood == Wood.JUNGLE && size.ordinal() >= Size.MEDIUM_LARGE.ordinal()) {
            return size == Size.LARGE ? Girth.W125 : Girth.W10;
        }
        if (size == Size.LARGE) return Girth.W125;
        return size == Size.MEDIUM_LARGE ? Girth.W075 : Girth.W05;
    }

    static int willowScale(double size) {
        double dial = Math.log(size) / Math.log(2.0);
        double scale = dial >= 0 ? 1 + 0.72 * dial / (dial + 3.0) : 0.46 + 1.62 / (3.0 - dial);
        return (int) Math.round(scale * 16);
    }

    static int willowReach(int sizeUnits) {
        return (int) Math.ceil(8 + sizeUnits * (14.0 / 16));
    }

    static Voxel[] willow(WillowSize form, int biomeSalt, int variant, int sizeUnits) {
        Size age = switch (form) {
            case SMALL -> Size.SMALL;
            case MEDIUM -> Size.MEDIUM;
            case LARGE -> Size.LARGE;
        };
        return willow(age, biomeSalt, variant, sizeUnits);
    }

    static Voxel[] willow(Size age, int biomeSalt, int variant, int sizeUnits) {
        return willow(age, biomeSalt, variant, sizeUnits, false);
    }

    static Voxel[] willow(Size age, int biomeSalt, int variant, int sizeUnits, boolean v4Upgrades) {
        if (v4Upgrades) {
            return willowV4(age, biomeSalt, variant, sizeUnits);
        }
        double scale = sizeUnits / 16.0;
        int scaffold = variant % 6;
        int canopy = variant / 6;
        int baseHeight = switch (age) {
            case SMALL -> 6;
            case MEDIUM_SMALL -> 9;
            case MEDIUM -> 11;
            case MEDIUM_LARGE -> 14;
            case LARGE -> 17;
        };
        double baseRadius = switch (age) {
            case SMALL -> 3.4;
            case MEDIUM_SMALL -> 4.6;
            case MEDIUM -> 5.6;
            case MEDIUM_LARGE -> 6.7;
            case LARGE -> 7.8;
        };
        int fringe = switch (age) {
            case SMALL -> 2;
            case MEDIUM_SMALL -> 3;
            case MEDIUM -> 5;
            case MEDIUM_LARGE -> 5;
            case LARGE -> 6;
        };
        SplittableRandom random = new SplittableRandom(mix(biomeSalt * 0xD6E8FEB86659FD93L
            ^ (age.ordinal() + 1) * 0xA0761D6478BD642FL ^ variant * 0x632BE59BD9B4E019L));
        Builder tree = new Builder(random);
        int height = Math.max(4, (int) Math.round((baseHeight + (scaffold % 3 - 1) * 0.85) * scale));
        double spread = baseRadius * (0.90 + canopy * 0.065) * scale;
        double heading = random.nextDouble(Math.PI * 2.0);
        double lean = scale * (0.8 + scaffold * 0.34);
        Point[] trunk = new Point[height + 1];
        trunk[0] = new Point(0, 0, 0);
        boolean fatWillow = age == Size.LARGE;
        if (fatWillow) {
            placeSquare(tree, trunk[0], 0, 1, Girth.W15);
        } else {
            tree.putWood(trunk[0], Material.LOG_Y, trunkGirth(Wood.OAK, age, 0.0, false));
        }
        for (int y = 1; y <= height; y++) {
            double progress = y / (double) height;
            trunk[y] = radial(new Point(0, y, 0), heading, lean * progress * progress, 0);
            if (fatWillow && progress < 0.65) {
                Girth band = progress < 0.30 ? Girth.W15 : progress < 0.50 ? Girth.W125 : Girth.W10;
                lineSquare(tree, trunk[y - 1], trunk[y], 0, 1, band);
            } else {
                tree.line(trunk[y - 1], trunk[y], trunkGirth(Wood.OAK, age, progress, false));
            }
        }
        tree.trunkLength = tree.wood.size();
        if (age.ordinal() >= Size.MEDIUM.ordinal()) {
            if (v4Upgrades) tree.rootStart = tree.wood.size();
            roots(tree, trunk, false, heading, scaffold, fatWillow ? 1.35 : 1.0);
            if (v4Upgrades) tree.rootEnd = tree.wood.size();
        }
        Point crown = trunk[height];
        tree.leaves(crown.move(0, 1, 0), Math.max(1.75, spread * 0.68), 1.9 + scale * 0.72,
            Math.max(1.75, spread * 0.65));
        if (height >= 5) {
            tree.leaves(trunk[(int) (height * 0.78)], Math.max(1.5, spread * 0.52), 1.6 + scale * 0.55,
                Math.max(1.5, spread * 0.52));
        }
        int arms = switch (age) {
            case SMALL -> 3;
            case MEDIUM_SMALL -> 4;
            case MEDIUM -> 5 + (scaffold % 2);
            case MEDIUM_LARGE -> 6 + (scaffold % 2);
            case LARGE -> 7 + (scaffold % 2) + (canopy % 2);
        };
        Girth primaryLimb = age == Size.LARGE ? Girth.W10 : age.ordinal() >= Size.MEDIUM.ordinal() ? Girth.W075 : Girth.W05;
        for (int arm = 0; arm < arms; arm++) {
            double angle = heading + arm * (2 * Math.PI / arms) + random.nextDouble(-0.2, 0.2);
            double reach = spread * random.nextDouble(0.83, 1.16);
            int rootY = Math.max(2, (int) Math.round(height * (0.45 + (arm % 4) * 0.085)));
            Point base = trunk[Math.min(height - 1, rootY)];
            int lift = Math.max(1, (int) Math.round(height * (0.24 + (arm % 3) * 0.035)));
            Point shoulder = radial(base, angle - 0.16, reach * 0.36, lift);
            Point arc = radial(base, angle, reach * 0.75, lift + Math.max(1, height / 8));
            Point tip = radial(base, angle + (arm % 2 == 0 ? 0.12 : -0.10), reach, Math.max(0, lift - height / 9));
            tree.line(base, shoulder, primaryLimb);
            tree.line(shoulder, arc, age == Size.LARGE ? Girth.W075 : Girth.W05);
            tree.line(arc, tip, Girth.W05);
            double cushion = Math.max(1.25, spread * (0.30 + canopy * 0.018));
            tree.leaves(shoulder.move(0, 1, 0), cushion * 0.95, 1.4 + scale * 0.45, cushion * 0.95);
            tree.leaves(arc, cushion * 1.18, 1.55 + scale * 0.58, cushion * 1.1);
            tree.leaves(tip.move(0, 1, 0), cushion, 1.36 + scale * 0.35, cushion);
            int strands = age == Size.SMALL ? 1 : age == Size.MEDIUM_SMALL ? 2 : 2 + age.ordinal() / 2;
            for (int strand = 0; strand < strands; strand++) {
                double lateral = (strand - (strands - 1) / 2.0) * (1.0 + scale * 0.43);
                Point end = radial(tip, angle + Math.PI / 2, lateral, (strand + arm) % 2);
                tree.line(tip, end, Girth.W05);
                int length = (int) Math.round(fringe * Math.sqrt(scale)) + (arm + strand + canopy) % 4 - 1;
                if (v4Upgrades) {
                    // Longer weeping curtains (6-9 blocks) on the leaning water-facing side of mature willows (v4+)
                    double facingDot = Math.cos(angle - heading);
                    int maxCurtain = (age.ordinal() >= Size.MEDIUM.ordinal() && facingDot > 0.25) ? 9 : 7;
                    int bonus = (age.ordinal() >= Size.MEDIUM.ordinal() && facingDot > 0.25) ? 2 : 0;
                    willowCurtain(tree, end, angle, Math.max(2, Math.min(maxCurtain, length + bonus)), (arm + strand) % 2 == 0);
                } else {
                    willowCurtain(tree, end, angle, Math.max(2, Math.min(6, length)), (arm + strand) % 2 == 0);
                }
            }
        }
        return tree.finish();
    }

    private static void willowCurtain(Builder tree, Point tip, double angle, int length, boolean outward) {
        int directionX = Math.abs(Math.cos(angle)) > Math.abs(Math.sin(angle)) ? (int) Math.signum(Math.cos(angle)) : 0;
        int directionZ = directionX == 0 ? (int) Math.signum(Math.sin(angle)) : 0;
        Point previous = tip;
        for (int step = 1; step <= length && tip.y() > step; step++) {
            Point down = previous.move(0, -1, 0);
            tree.leaves.add(down);
            if (outward && step == 2) {
                down = down.move(directionX, 0, directionZ);
                tree.leaves.add(down);
            }
            if (step <= 2 && length >= 4) {
                tree.leaves.add(down.move(-directionZ, 0, directionX));
            }
            previous = down;
        }
    }

    private static void roots(Builder tree, Point[] trunk, boolean mangrove, double heading, int scaffold, double spreadScale) {
        int count = 4 + scaffold % 3;
        for (int index = 0; index < count; index++) {
            double angle = heading + index * 2.0 * Math.PI / count;
            Point origin = trunk[Math.min(trunk.length - 1, mangrove ? 3 : spreadScale > 1.5 ? 2 : 1)];
            Point elbow = radial(origin, angle, (mangrove ? 2.4 : 1.3) * spreadScale, -1);
            Point foot = radial(origin, angle, (mangrove ? 3.4 + (index + scaffold) % 3 : 2.7) * spreadScale, -origin.y());
            if (mangrove) {
                tree.line(origin, elbow, Girth.W075);
                tree.line(elbow, foot, Girth.W05);
                tree.putWood(elbow, Material.ROOT, Girth.W10);
                tree.putWood(foot, Material.ROOT, Girth.W10);
                tree.putWood(foot.move(0, 1, 0), Material.ROOT, Girth.W10);
            } else {
                // Use W10 so finish() profiles ground-level roots into bark slabs and stairs.
                tree.line(origin, elbow, Girth.W10);
                tree.line(elbow, foot, Girth.W10);
            }
        }
    }

    // Alder coppices from a single wet-bank stool. Unequal side leaders splay low,
    // straighten above the fork and carry their own oval crowns and smaller fans.
    private static void alder(Builder tree, Point[] trunk, double radius, double heading, int scaffold, Size size) {
        int h = trunk.length - 1;
        int stems = size == Size.SMALL || (size != Size.LARGE && scaffold % 3 == 0) ? 1 : 2;
        double lobe = Math.clamp(radius * 0.53, 1.72, 2.85);
        double depth = Math.clamp(h * 0.19, 1.92, 3.2);
        Point leader = trunk[h].move(0, 1, 0);
        tree.tuft(leader, lobe, depth, lobe * 1.06);
        for (int i = 0; i < stems; i++) {
            double angle = heading + Math.PI + (stems == 1 ? 0 : (i == 0 ? -1.02 : 1.02))
                + tree.random.nextDouble(-0.25, 0.25);
            double span = Math.max(2.2, radius * tree.random.nextDouble(0.82, 1.07));
            Point origin = trunk[1 + i];
            int rise = Math.max(3, (int) Math.round(h * tree.random.nextDouble(0.75, 0.96)) - origin.y() - i);
            Point knee = radial(origin, angle, span * 0.54, Math.max(1, rise / 3));
            Point fork = radial(origin, angle + 0.15, span * 0.86, 2 * rise / 3);
            Point tip = radial(origin, angle, span, rise);
            tree.line(origin, knee, size.ordinal() >= Size.MEDIUM.ordinal() ? Girth.W10 : Girth.W075);
            tree.line(knee, fork, Girth.W075);
            tree.line(fork, tip, Girth.W05);
            tree.tuft(tip.move(0, 1, 0), lobe * 1.04, depth, lobe);
            double side = angle + (i == 0 ? -1.22 : 1.22);
            Point fan = radial(fork, side, lobe, Math.max(1, rise / 5));
            tree.line(fork, fan, Girth.W05);
            tree.tuft(fan, lobe * 0.90, depth * 0.82, lobe * 0.92);
        }
        // Offset the lower and upper shoulders rather than closing every opening.
        int shoots = 3 + size.ordinal();
        for (int i = 0; i < shoots; i++) {
            double t = (double) i / shoots;
            Point base = trunk[(int) (h * (0.36 + 0.52 * t))];
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.35, 0.35);
            Point end = radial(base, angle, radius * (0.86 - 0.37 * t), 1 + h / 9);
            tree.line(base, end, Girth.W05);
            tree.tuft(end.move(0, 1, 0), lobe * 0.84, depth * 0.83, lobe * 0.84);
        }
    }

    // Larch has an exposed leader between sprays. Each bough has a separate
    // insertion height, a sagging elbow and an upturned tuft at the far end.
    private static void larch(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy) {
        int h = trunk.length - 1;
        int first = Math.max(3, (int) (h * (0.28 + 0.027 * (scaffold % 3))));
        int count = h - first - 1;
        for (int i = 0; i < count; i++) {
            double t = (double) i / count;
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.19, 0.19);
            double span = radius * (1.11 - t * 0.83) * tree.random.nextDouble(0.84, 1.10);
            Point base = trunk[first + i];
            int drop = base.y() >= 4 && span > 3.0 && t < 0.57 && (i + scaffold) % 4 != 1 ? 1 : 0;
            Point elbow = radial(base, angle, span * 0.65, -drop);
            Point tip = radial(base, angle + (i % 2 == 0 ? 0.08 : -0.08), span, 1 - drop);
            tree.line(base, elbow, span > 4 ? Girth.W075 : Girth.W05);
            tree.line(elbow, tip, Girth.W05);
            tree.tuft(elbow, 1.43, 1.16, 1.43);
            tree.tuft(tip, 1.39, 1.36, 1.39);
            tree.leaves.add(tip.move(0, 1, 0));
            if (span > 3.4) {
                Point spray = radial(elbow, angle + (i % 2 == 0 ? -1.15 : 1.15), span * 0.36, 0);
                tree.line(elbow, spray, Girth.W05);
                tree.tuft(spray, 1.30, 1.57, 1.30);
                // Interrupted fringing on the older boughs, light enough for sky gaps.
                if (spray.y() >= 4 && (i + canopy) % 2 == 0) {
                    tree.leaves.add(spray.move(0, -1, 0));
                    tree.leaves.add(spray.move(0, -2, 0));
                }
                tree.tuft(radial(base, angle, span * 0.37, 0), 1.32, 1.04, 1.32);
            }
            if ((i + canopy) % 3 != 0) {
                Point spur = radial(base, angle + 3.23, span * 0.55, 0);
                tree.line(base, spur, Girth.W05);
                tree.tuft(spur, 1.29, 1.28, 1.29);
            }
        }
        for (int y = h - 2; y <= h; y++) tree.tuft(trunk[y], 1.35, 1.15, 1.35);
        tree.leaves.add(trunk[h].move(0, 1, 0));
        tree.leaves.add(trunk[h].move(0, 2, 0));
    }

    // Silver birch has a long clean bole. A raised twig forks into hanging sprays at
    // its outside edge; the upper whips become shorter and lighter towards the leader.
    private static Girth birchGirth(Size size, double progress) {
        if (size != Size.MEDIUM && progress < (size == Size.LARGE ? 0.18 : 0.10)) return Girth.W10;
        return progress < (size == Size.LARGE ? 0.54 : 0.42) ? Girth.W075 : Girth.W05;
    }

    private static void silverBirch(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy) {
        int h = trunk.length - 1;
        int first = Math.max(4, (int) Math.round(h * (0.48 + 0.015 * (scaffold % 3))));
        int count = Math.clamp(h - first + canopy / 2, 6, 14);
        for (int i = 0; i < count; i++) {
            double t = (double) i / count;
            int y = first + (int) Math.floor((h - first) * t);
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.26, 0.26);
            double arc = Math.sin(Math.PI * (0.11 + 0.84 * t));
            double reach = Math.min(3.2, radius * (0.34 + 0.23 * arc)) * tree.random.nextDouble(0.82, 1.07);
            Point origin = trunk[y];
            Point tip = radial(origin, angle, reach, i % 3 == 0 ? 2 : 1);
            tree.line(origin, tip, Girth.W05);
            tree.tuft(tip, 1.25, 1.48, 1.25);
            // Stagger the outside leaves, leaving open space between neighbouring sprays.
            Point whip = radial(tip, angle, 1, 0);
            int drop = 1 + (t < 0.7 && (i + scaffold) % 3 != 0 ? 1 : 0);
            for (int k = 0; k <= drop; k++) tree.leaves.add(whip.move(0, -k, 0));
            if (i % 2 == 0) {
                Point side = radial(tip, angle + (i % 4 == 0 ? 1.38 : -1.38), 1.0, 0);
                tree.tuft(side, 1.05, 1.4, 1.05);
            }
        }
        Point tip = trunk[h];
        tree.tuft(tip.move(0, 1, 0), 1.52, 1.95, 1.52);
        for (int k = 1; k <= 3 + (canopy >= 3 ? 1 : 0); k++) tree.leaves.add(tip.move(0, k, 0));
    }

    // The old small-tree tip is stochastic (+1..4) rather than the fixed
    // three-block spire on mature silhouettes. Preserve its exact vertical
    // clearance on a template cache miss. The five-argument path is always OFF.
    private static int spruceSpire(Site site, Size size, int salt, int variant, int stemHeight) {
        if (size.ordinal() >= Size.MEDIUM.ordinal()) return 3;
        int top = stemHeight;
        for (Voxel v : create(Wood.SPRUCE, site, size, salt, variant)) top = Math.max(top, v.y());
        return top - stemHeight;
    }

    // Spiral the whorls up one conical envelope. Older boughs droop farther
    // and carry broader fans; their individual heights interrupt flat hems.
    private static void whorledSpruce(Builder tree, Point[] trunk, double radius, double heading,
                                      int scaffold, int canopy, boolean giant, int spire) {
        int h = trunk.length - 1;
        int bottom = Math.min(h - 2, Math.max(5, (int) Math.round(h * (0.33 + 0.018 * (scaffold % 3)))));
        int tier = 0;
        for (int y = bottom; y <= h - 2; tier++) {
            double t = (double) (y - bottom) / (h - bottom);
            double reach = Math.max(1.0, radius * (1.15 - 1.01 * t));
            double phase = heading + tier * 2.39996323 + tree.random.nextDouble(-0.17, 0.17);
            int count = Math.clamp((int) Math.round(2.8 + 0.67 * reach), 4, 9);
            for (int i = 0; i < count; i++) {
                int stagger = !giant && (i + tier + canopy) % 3 == 0 ? 1 : 0;
                Point base = trunk[y + stagger];
                double angle = phase + i * Math.PI * 2 / count + tree.random.nextDouble(-0.18, 0.18);
                double span = reach * tree.random.nextDouble(0.82, 1.08);
                double slope = 0.23 + 0.14 * (1 - t) + tree.random.nextDouble(-0.15, 0.15);
                int droop = Math.clamp((int) Math.round(span * slope), 0, Math.min(3, base.y() - 3));
                spruceFan(tree, base, angle, span, droop);
            }
            y += giant && t < 0.65 ? 5 : reach > 3.1 ? 4 : 3;
        }
        // A little interior foliage, not a solid cylinder connecting skirt edges.
        for (int y = bottom; y <= h; y++) {
            double t = (double) (y - bottom) / (h - bottom);
            double r = 1.23 + Math.min(0.72, 0.13 * radius) * (1.0 - t);
            if (giant && y < h * 0.78) r += 0.48;
            tree.tuft(trunk[y], r, 1.05, r);
        }
        if (spire > 1) tree.tuft(trunk[h].move(0, 1, 0), 1.13, 1.20, 1.13);
        for (int k = 1; k <= spire; k++) tree.leaves.add(trunk[h].move(0, k, 0));
    }

    // Work in the bough's own forward/lateral frame. Curved fall line and
    // tapered side fringes prevent square discs when viewed from below.
    private static void spruceFan(Builder tree, Point base, double angle, double span, int droop) {
        Point elbow = radial(base, angle, span * 0.55, -droop / 3);
        Point tip = radial(base, angle, span, -droop);
        tree.line(base, elbow, span > 4 ? Girth.W075 : Girth.W05);
        Point twig = radial(base, angle, Math.max(span - 0.90, span * 0.55), -Math.max(0, droop - 1));
        tree.line(elbow, twig, Girth.W05);
        double ux = Math.cos(angle), uz = Math.sin(angle);
        double spread = Math.min(1.20, span * 0.18);
        int dx = tip.x() - base.x(), dz = tip.z() - base.z();
        for (int z = Math.min(0, dz) - 2; z <= Math.max(0, dz) + 2; z++) {
            for (int x = Math.min(0, dx) - 2; x <= Math.max(0, dx) + 2; x++) {
                double along = x * ux + z * uz;
                if (along < 0.25 || along > span + 0.95) continue;
                double t = along / (span + 0.95);
                double side = Math.abs(x * uz - z * ux);
                double width = 0.61 + spread * 4 * t * (1 - t);
                if (side > width + tree.random.nextDouble(-0.20, 0.17)) continue;
                double fall = droop * t * t + side * 0.38;
                int drop = Math.min(base.y() - 2, (int) Math.round(fall + tree.random.nextDouble(-0.25, 0.25)));
                Point p = base.move(x, -drop, z);
                tree.leaves.add(p);
                if (side < width * 0.70 || tree.random.nextDouble() < 0.37) tree.leaves.add(p.move(0, drop > 0 ? 1 : -1, 0));
                if (p.y() > 2 && t > 0.50 && tree.random.nextDouble() < 0.15) tree.leaves.add(p.move(0, -1, 0));
            }
        }
        tree.tuft(tip, 1.06, 1.38, 1.06);
        tree.leaves.add(twig.move(0, droop > 0 ? 1 : -1, 0));
    }

    // Old spreading oaks carry broad, uneven pads at the ends of muscular forks.
    // The dominant limb on one side and the offset forks break radial symmetry.
    private static void spreadingOak(Builder tree, Point[] trunk, double radius, double heading,
                                     int scaffold, int canopy, Size size) {
        int h = trunk.length - 1;
        int count = 5 + size.ordinal() - Size.MEDIUM.ordinal() + scaffold % 2;
        double lobe = Math.clamp(radius * 0.52, 1.90, 3.65);
        double depth = 1.62 + 0.08 * canopy + 0.08 * radius;
        tree.tuft(trunk[h].move(0, 2, 0), lobe * 1.31, depth + 0.32, lobe * 1.22);
        for (int i = 0; i < count; i++) {
            double t = (double) i / (count - 1);
            double angle = heading + i * 2.39996323 + tree.random.nextDouble(-0.24, 0.24);
            double spread = 1.0 + 0.15 * Math.cos(angle - heading);
            double reach = Math.min(12.0, radius * (1.46 - 0.34 * t) * spread * tree.random.nextDouble(0.91, 1.09));
            int start = Math.max(2, (int) (h * (0.36 + 0.31 * t)));
            Point origin = trunk[start];
            // Long outer limbs sit lower than the inner shoulders, preserving an uneven dome.
            int arch = (int) Math.round(2.6 * t - 1.3);
            int rise = Math.max(2, h - start + arch - (i + canopy) % 3);
            int lift = Math.max(1, rise / 3);
            Point knee = radial(origin, angle - 0.18, reach * 0.37, lift);
            Point fork = radial(knee, angle + 0.24, reach * 0.31, rise / 3);
            tree.line(origin, knee, size == Size.LARGE ? Girth.W125 : Girth.W10);
            tree.line(knee, fork, Girth.W075);
            int up = rise - lift - rise / 3;
            Point leader = radial(fork, angle - 0.48, reach * 0.45, up);
            Point side = radial(fork, angle + tree.random.nextDouble(0.57, 0.93), reach * 0.39, Math.max(0, up - 1));
            tree.line(fork, leader, Girth.W075);
            tree.line(fork, side, Girth.W05);
            tree.tuft(fork.move(0, 1, 0), lobe * 0.79, depth * 0.85, lobe * 0.76);
            tree.tuft(leader.move(0, 1, 0), lobe * 1.08, depth, lobe);
            tree.tuft(side.move(0, (i + scaffold) % 3 == 0 ? 0 : 1, 0), lobe, depth * 0.92, lobe * 1.08);
        }
    }

    private static void conifer(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy,
                                Size size, boolean giantSpruce) {
        int height = trunk.length - 1;
        Girth branchWidth = giantSpruce ? Girth.W10 : size == Size.LARGE ? Girth.W075 : Girth.W05;
        if (height <= 8 && size != Size.SMALL) {
            Point low = trunk[Math.min(height, 2 + canopy % 3)];
            Point tip = radial(low, heading + (canopy + 0.4 * scaffold) * 1.047, 1.45 + canopy * 0.35,
                scaffold % 2 - 1);
            tree.line(low, tip, Girth.W05);
            tree.leaves(tip, 1.38, 1.08, 1.42);
        }
        int bottom = Math.max(3, height / (canopy < 2 ? 3 : 2));
        int step = size.ordinal() <= Size.MEDIUM_SMALL.ordinal() ? 3 : canopy % 2 + 2;
        for (int y = bottom; y < height; y += step) {
            double progress = (double) (y - bottom) / (height - bottom);
            double reach = Math.max(1.25, radius * (1.03 - progress * (0.65 + canopy * 0.05)));
            double angle = heading + y * 1.12;
            Point center = trunk[y];
            tree.leaves(center, reach * 0.82, canopy == 1 ? 2.5 : 1.95, reach * 0.84);
            if (y + 1 < height) {
                tree.leaves(trunk[y + 1], reach * 0.62, 1.35, reach * 0.62);
            }
            int branches = switch (size) {
                case SMALL -> progress < 0.5 ? 3 : 2;
                case MEDIUM_SMALL -> 3;
                default -> progress < 0.65 ? (giantSpruce ? 5 : 4 + scaffold % 2) : 3;
            };
            Girth tierGirth = progress < 0.38 ? branchWidth : Girth.W05;
            for (int index = 0; index < branches; index++) {
                Point tip = radial(center, angle + index * Math.PI * 2.0 / branches, reach,
                    scaffold == 4 && progress < 0.42 ? -1 : 0);
                tree.line(center, tip, tierGirth);
                tree.leaves(tip.move(0, 1, 0), 1.65, canopy >= 3 ? 1.54 : 1.14, 1.68);
            }
        }
        tree.leaves(trunk[height].move(0, 1, 0), 1.25, 2.1, 1.25);
    }

    private static void column(Builder tree, Point[] trunk, double radius, double heading, int scaffold, int canopy, Size size) {
        int height = trunk.length - 1;
        int bottom = Math.max(3, (int) (height * (0.44 + canopy * 0.035)));
        int step = size.ordinal() <= Size.MEDIUM_SMALL.ordinal() ? 3 : 2;
        for (int y = bottom; y < height; y += step) {
            double progress = (double) (y - bottom) / (height - bottom);
            double reach = radius * (0.54 + 0.42 * Math.sin(progress * Math.PI));
            double core = Math.max(1.25, reach * 0.68);
            tree.leaves(trunk[y], core, 1.85, core);
            int count = size == Size.SMALL ? 1 + (y % 2) : size == Size.MEDIUM_SMALL ? 2 : 2 + (scaffold + y) % 2;
            for (int index = 0; index < count; index++) {
                double angle = heading + y * (1.01 + canopy * 0.11) + index * Math.PI * 2.0 / count;
                Point tip = radial(trunk[y], angle, reach * (0.65 + canopy * 0.07), 1 + canopy % 2);
                tree.line(trunk[y], tip, Girth.W05);
                double lobe = Math.max(1.18, reach * 0.72);
                tree.leaves(tip, lobe, 1.7 + canopy * 0.17, lobe);
            }
        }
        if (size.ordinal() >= Size.MEDIUM.ordinal() && canopy >= 2 && height >= 2) {
            Point top = trunk[height - 2];
            Point twig = radial(top, heading - canopy * 0.69, 1.7 + scaffold % 3 * 0.36, 3);
            tree.line(top, twig, Girth.W05);
            tree.leaves(twig, 1.25, 1.9, 1.25);
        }
        double tipRadius = Math.max(1.24, radius * 0.68);
        tree.leaves(trunk[height].move(0, 1, 0), tipRadius, 2.4 + canopy * 0.28, tipRadius);
    }

    // New wild tropical crowns are constrained to the exact old XZ projection
    // and highest leaf. Reuse the full bole (including the 2x2 taper) and roots.
    private static Voxel[] rainforest(Builder old, Point[] trunk, double radius, double heading, int scaffold,
                                      int canopy, Size size, boolean bamboo) {
        Builder tree = new Builder(new SplittableRandom(mix(old.leafSalt)));
        tree.wood.putAll(old.wood);
        tree.trunkLength = old.trunkLength;
        tree.rootStart = old.rootStart;
        tree.rootEnd = old.rootEnd;
        broadleaf(old, Wood.JUNGLE, trunk, radius, heading, scaffold, canopy, size);
        long[] mask = new long[2 * REACH + 1];
        int top = 0;
        for (Voxel v : old.finish()) {
            mask[v.z() + REACH] |= 1L << (v.x() + REACH);
            top = Math.max(top, v.y());
        }

        int h = trunk.length - 1;
        double age = size.ordinal() * 0.25;
        double spread = radius * (bamboo ? 0.96 : 1.0);
        // Keep a narrow leader on the young trees. Older ones develop a broad
        // high parasol with asymmetric forks and light between the lower fans.
        double cap = spread * (0.73 - age * 0.10);
        tree.tuft(trunk[h].move(0, 1, 0), cap, Math.max(1.7, top - h - 0.5), cap * 0.98);
        tree.tuft(trunk[h - 2], cap * 0.89, 2.2, cap * 0.83);
        for (int y = h + 1; y <= top; y++) tree.leaves.add(trunk[h].move(0, y - h, 0));

        // Young trees keep a vertical habit. In mature trees the lowest arms
        // start well below the main tier. Leave an open sector among bamboo.
        double angle = heading + tree.random.nextDouble(-0.5, 0.5);
        int lower = 1 + (size.ordinal() + 1) / 2;
        int arms = 4 + size.ordinal() + (scaffold & 1) + (age >= 0.5 ? 1 : 0) - (bamboo ? 1 : 0);
        double skirt = (bamboo ? 0.34 : 0.25) - age * tree.random.nextDouble(0.06, 0.14);
        for (int i = 0; i < arms; i++) {
            double progress = (i + tree.random.nextDouble(0.10, 0.68)) / arms;
            double swing = angle + i * 2.39996323 + tree.random.nextDouble(-0.23, 0.23);
            if (bamboo) swing = angle + 0.83 * Math.IEEEremainder(swing - angle, Math.PI * 2);
            boolean fork = i >= lower && age >= 0.5;
            double reach = spread * (0.72 + 0.41 * progress + 0.12 * age) * tree.random.nextDouble(0.94, 1.08);
            double tier = i < lower ? skirt + 0.24 * progress * arms / lower
                : 0.47 + 0.36 * (progress * arms - lower) / (arms - lower);
            int start = Math.max(4, (int) Math.round(h * tier));
            int end = Math.min(h, start + (int) Math.round(h * tree.random.nextDouble(0.12, 0.22)));
            double turn = tree.random.nextBoolean() ? 1 : -1;
            double width = Math.max(1.78, spread * (0.43 + 0.15 * progress));
            double depth = 1.61 + 0.92 * age + tree.random.nextDouble(-0.18, 0.22);
            Point wrist = limb(tree, mask, trunk[start], swing - turn * 0.23, reach * 0.62,
                end - start - 1, fork ? Girth.W10 : Girth.W075);
            Point tip = limb(tree, mask, wrist, swing + turn * 0.54, reach * 0.53, 1, Girth.W05);
            tree.tuft(tip.move(0, 1, 0), width, depth, width * 0.93);
            tree.tuft(wrist, width * 0.71, depth * 0.84, width * 0.77);
            if (fork) {
                Point outer = limb(tree, mask, wrist, swing - turn * 0.72, reach * 0.61, i % 3, Girth.W05);
                tree.tuft(outer.move(0, 1, 0), width * 0.97, depth, width * 1.07);
            }
            Point low = radial(tip, swing + turn * 1.32, width * 0.84, i % 3 == 1 ? -2 : -1);
            tree.tuft(low, width * 0.67, depth * 0.91, width * 0.69);
        }
        int limit = top;
        tree.leaves.removeIf(p -> p.y() > limit || !inside(mask, p.x(), p.z()));
        return tree.finish(true);
    }

    private static Point limb(Builder tree, long[] mask, Point start, double angle, double reach, int rise, Girth girth) {
        Point tip = start;
        int length = (int) Math.ceil(reach);
        for (int i = 1; i <= length; i++) {
            double t = (double) i / length;
            Point next = radial(start, angle, reach * t, (int) Math.round(rise * t * (1.45 - 0.45 * t)));
            // Builder.line advances Y then X then Z. Each horizontal step is at
            // most one cell; do not jump across a missing corner in the mask.
            if (!inside(mask, next.x(), tip.z()) || !inside(mask, next.x(), next.z())) break;
            tree.line(tip, next, girth);
            tip = next;
        }
        return tip;
    }

    private static boolean inside(long[] mask, int x, int z) {
        return Math.abs(x) <= REACH && Math.abs(z) <= REACH && (mask[z + REACH] & 1L << (x + REACH)) != 0;
    }

    private static void broadleaf(Builder tree, Wood wood, Point[] trunk, double radius,
                                  double heading, int scaffold, int canopy, Size size) {
        Crown crown = wood.crown;
        int height = trunk.length - 1;
        int count = switch (size) {
            case SMALL -> height <= 5 ? 2 : 2 + (scaffold % 2);
            case MEDIUM_SMALL -> 3 + (scaffold % 2);
            case MEDIUM -> 4 + (scaffold % 2);
            case MEDIUM_LARGE -> 5 + (scaffold % 2) + (canopy % 2);
            case LARGE -> 6 + (scaffold % 3) + (canopy % 2);
        };
        double reachMultiplier = switch (crown) {
            case UMBRELLA -> 1.22;
            case EMERGENT, BLOSSOM -> 1.07;
            default -> 0.87;
        };
        double crownThickness = switch (crown) {
            case UMBRELLA -> 1.65;
            case EMERGENT, MANGROVE -> 2.2;
            case BLOSSOM -> 2.45;
            default -> 2.8;
        };
        crownThickness *= 0.6 + 0.4 * size.height;
        Girth primary = limbGirth(wood, size);
        Girth secondary = size == Size.LARGE ? Girth.W075 : Girth.W05;
        Point top = trunk[height];
        tree.leaves(top.move(0, 1, 0), radius * 0.88, crownThickness + canopy * 0.20, radius * 0.84);
        if (height >= 5) {
            Point innerMid = trunk[Math.max(2, (int) (height * 0.78))];
            tree.leaves(innerMid.move(0, 1, 0), radius * 0.72, crownThickness * 0.95, radius * 0.72);
        }
        for (int index = 0; index < count; index++) {
            double ratio = count <= 1 ? 0.5 : (double) index / (count - 1);
            double start = (size == Size.SMALL ? 0.56 : 0.48) + ratio * 0.32 + (canopy == 4 ? 0.08 : 0.0);
            Point origin = trunk[Math.min(height - 1, Math.max(2, (int) (height * start)))];
            double angle = size.ordinal() <= Size.MEDIUM_SMALL.ordinal()
                ? heading + index * (2 * Math.PI / count) + tree.random.nextDouble(-0.22, 0.22)
                : heading + index * 2.39996323 + tree.random.nextDouble(-0.2, 0.2);
            double reach = radius * reachMultiplier * (1.15 - ratio * 0.38) * tree.random.nextDouble(0.85, 1.12);
            int rise = Math.max(1, (int) ((height - origin.y()) * (crown == Crown.UMBRELLA ? 0.77 : 0.56)));
            if (size.ordinal() >= Size.MEDIUM.ordinal() && scaffold == 4 && index < 2) {
                reach *= 1.25;
                rise += 2;
            }
            if (size == Size.SMALL) {
                Point tip = radial(origin, angle, Math.max(1.5, reach * 0.85), Math.max(1, rise));
                tree.line(origin, tip, Girth.W05);
                double lobe = Math.max(1.25, radius * 0.56);
                tree.leaves(tip.move(0, 1, 0), lobe * 1.1, crownThickness, lobe);
                continue;
            }
            boolean heavyFork = (wood == Wood.JUNGLE && size.ordinal() >= Size.MEDIUM_LARGE.ordinal())
                || (size == Size.LARGE && (wood == Wood.OAK || wood == Wood.DARK_OAK || wood == Wood.PALE_OAK
                    || wood == Wood.CHERRY || wood == Wood.MANGROVE));
            if (heavyFork) {
                Point shoulder = radial(origin, angle, reach * 0.34, Math.max(1, rise / 3));
                Point fork = radial(origin, angle, reach * 0.66, Math.max(1, (rise * 2) / 3));
                Girth midGirth = primary == Girth.W125 ? Girth.W10 : Girth.W075;
                Girth subGirth = primary == Girth.W125 ? Girth.W075 : Girth.W05;
                tree.line(origin, shoulder, primary);
                tree.line(shoulder, fork, midGirth);
                double spreadAngle = 0.52 + tree.random.nextDouble(-0.08, 0.10);
                double subReach = Math.max(2.2, reach * 0.48);
                int subRise = Math.max(1, rise / 3 + 1);
                Point leftMid = radial(fork, angle - spreadAngle, subReach * 0.52, subRise / 2);
                Point leftTip = radial(fork, angle - spreadAngle, subReach, subRise);
                Point rightMid = radial(fork, angle + spreadAngle, subReach * 0.52, subRise / 2);
                Point rightTip = radial(fork, angle + spreadAngle, subReach, subRise);
                tree.line(fork, leftMid, subGirth);
                tree.line(leftMid, leftTip, Girth.W05);
                tree.line(fork, rightMid, subGirth);
                tree.line(rightMid, rightTip, Girth.W05);
                double lobe = radius * (0.48 + canopy * 0.042);
                tree.leaves(shoulder.move(0, 1, 0), lobe * 0.85, crownThickness * 0.90, lobe * 0.85);
                tree.leaves(fork.move(0, 1, 0), lobe * 1.05, crownThickness * 0.95, lobe * 1.05);
                tree.leaves(leftTip.move(0, 1, 0), lobe * 1.12, crownThickness, lobe * 1.05);
                tree.leaves(rightTip.move(0, 1, 0), lobe * 1.12, crownThickness, lobe * 1.05);
                continue;
            }
            Point elbow = radial(origin, angle, reach * 0.45, rise / 2);
            Point tip = radial(origin, angle, reach, rise);
            tree.line(origin, elbow, primary);
            tree.line(elbow, tip, secondary);
            double lobe = radius * (0.52 + canopy * 0.045) * (index % 2 == 0 ? 1.05 : 0.92);
            tree.leaves(elbow.move(0, 1, 0), lobe * 0.82, crownThickness * 0.85, lobe * 0.82);
            tree.leaves(tip.move(0, 1, 0), lobe * 1.15, crownThickness, lobe);
            if (size.ordinal() >= Size.MEDIUM_LARGE.ordinal() && (canopy == 2 || canopy == 4)) {
                Point twig = radial(tip, angle + (index % 2 == 0 ? 1.18 : -1.18), 1.8, 1);
                tree.line(tip, twig, Girth.W05);
                tree.leaves(twig, lobe * 0.69, crownThickness * 0.74, lobe * 0.82);
            }
        }
    }

    private static Point radial(Point center, double angle, double distance, int rise) {
        return center.move((int) Math.round(Math.cos(angle) * distance), rise,
            (int) Math.round(Math.sin(angle) * distance));
    }

    static long mix(long value) {
        value = (value ^ value >>> 30) * 0xBF58476D1CE4E5B9L;
        value = (value ^ value >>> 27) * 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    private record WoodCell(Material material, Girth girth) { }

    private static final class Builder {
        final SplittableRandom random;
        final long leafSalt;
        final Map<Point, WoodCell> wood = new LinkedHashMap<>();
        final Map<Point, Integer> explicitSockets = new HashMap<>();
        final Set<Point> leaves = new HashSet<>();
        int trunkLength;
        int rootStart = -1;
        int rootEnd = -1;

        Builder(SplittableRandom random) {
            this.random = random;
            this.leafSalt = random.nextLong();
        }

        void putWood(Point point, Material material, Girth girth) {
            wood.put(point, new WoodCell(material, girth));
        }

        private static int dirBit(int dx, int dy, int dz) {
            if (dy < 0) return 1 << 0; // DOWN
            if (dy > 0) return 1 << 1; // UP
            if (dz < 0) return 1 << 2; // NORTH
            if (dz > 0) return 1 << 3; // SOUTH
            if (dx < 0) return 1 << 4; // WEST
            return 1 << 5;             // EAST
        }

        private void linkSocket(Point a, Point b) {
            int dx = b.x() - a.x();
            int dy = b.y() - a.y();
            int dz = b.z() - a.z();
            explicitSockets.merge(a, dirBit(dx, dy, dz), (old, bit) -> old | bit);
            explicitSockets.merge(b, dirBit(-dx, -dy, -dz), (old, bit) -> old | bit);
        }

        /**
         * Crisp minimum-error 6-connected 3D branch rasterizer: steps strictly ONE axis per voxel,
         * picking the candidate step closest to the true 3D line segment start -> end, and records
         * exact anatomical parent-child sockets so neighboring branches never weld sideways into a clump.
         */
        void cleanBranch(Point start, Point end, Girth girth, boolean fromTrunk) {
            int x = start.x(), y = start.y(), z = start.z();
            int ex = end.x(), ey = end.y(), ez = end.z();
            int totalDx = ex - x, totalDy = ey - y, totalDz = ez - z;
            int totalSteps = Math.abs(totalDx) + Math.abs(totalDy) + Math.abs(totalDz);
            if (totalSteps == 0) return;

            double lenSq = (double) totalDx * totalDx + (double) totalDy * totalDy + (double) totalDz * totalDz;
            Point prev = start;
            for (int step = 0; step < totalSteps; step++) {
                int bestAxis = -1;
                double bestErr = Double.POSITIVE_INFINITY;
                for (int axis = 0; axis < 3; axis++) {
                    int nx = x, ny = y, nz = z;
                    if (axis == 0) {
                        if (x == ex) continue;
                        nx += Integer.compare(ex, x);
                    } else if (axis == 1) {
                        if (y == ey) continue;
                        ny += Integer.compare(ey, y);
                    } else {
                        if (z == ez) continue;
                        nz += Integer.compare(ez, z);
                    }
                    double rx = nx - start.x();
                    double ry = ny - start.y();
                    double rz = nz - start.z();
                    double t = (rx * totalDx + ry * totalDy + rz * totalDz) / lenSq;
                    double px = rx - t * totalDx;
                    double py = ry - t * totalDy;
                    double pz = rz - t * totalDz;
                    double err = px * px + py * py + pz * pz;
                    if (err < bestErr) {
                        bestErr = err;
                        bestAxis = axis;
                    }
                }
                Material mat;
                if (bestAxis == 0) {
                    x += Integer.compare(ex, x);
                    mat = Material.LOG_X;
                } else if (bestAxis == 1) {
                    y += Integer.compare(ey, y);
                    mat = Material.LOG_Y;
                } else {
                    z += Integer.compare(ez, z);
                    mat = Material.LOG_Z;
                }
                Point cur = new Point(x, y, z);
                boolean existed = wood.containsKey(cur);
                if (!existed) {
                    wood.put(cur, new WoodCell(mat, girth));
                }
                // Record exact anatomical socket edges along the branch (including trunk -> first branch voxel)
                linkSocket(prev, cur);
                prev = cur;
            }
        }

        void line(Point start, Point end, Girth girth) {
            int x = start.x();
            int y = start.y();
            int z = start.z();
            int dx = end.x() - x;
            int dy = end.y() - y;
            int dz = end.z() - z;
            int steps = Math.max(1, Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))));
            for (int step = 1; step <= steps; step++) {
                int nextX = start.x() + Math.round((float) dx * step / steps);
                int nextY = start.y() + Math.round((float) dy * step / steps);
                int nextZ = start.z() + Math.round((float) dz * step / steps);
                if (y != nextY) {
                    y = nextY;
                    wood.putIfAbsent(new Point(x, y, z), new WoodCell(Material.LOG_Y, girth));
                }
                if (x != nextX) {
                    x = nextX;
                    wood.putIfAbsent(new Point(x, y, z), new WoodCell(Material.LOG_X, girth));
                }
                if (z != nextZ) {
                    z = nextZ;
                    wood.putIfAbsent(new Point(x, y, z), new WoodCell(Material.LOG_Z, girth));
                }
            }
        }

        void leaves(Point center, double rx, double ry, double rz) {
            int extentX = (int) Math.ceil(rx) + 2;
            int extentY = (int) Math.ceil(ry) + 2;
            int extentZ = (int) Math.ceil(rz) + 2;
            for (int z = -extentZ; z <= extentZ; z++) {
                for (int y = -extentY; y <= extentY; y++) {
                    for (int x = -extentX; x <= extentX; x++) {
                        int wx = center.x() + x;
                        int wy = center.y() + y;
                        int wz = center.z() + z;
                        // Undulate canopy top/bottom so wide crowns never form flat pancake tables.
                        double topWave = smoothNoise3D(leafSalt ^ 0x3C6EF372FE94F82BL, wx * 0.28, 0.5, wz * 0.28);
                        double ny = (y - topWave * 1.15) / ry;
                        double shape = x * x / (rx * rx) + ny * ny + z * z / (rz * rz);
                        if (shape > 1.55) continue;
                        double lump = smoothNoise3D(leafSalt, wx * 0.36, wy * 0.44, wz * 0.36);
                        double fine = hashSigned(leafSalt ^ 0x517CC1B727220A95L, wx, wy, wz);
                        double warped = shape + lump * 0.48 + fine * 0.22;
                        if (warped <= 0.65) {
                            leaves.add(new Point(wx, wy, wz));
                        } else if (warped <= 1.08) {
                            double chance = 0.80 - (warped - 0.65) * 0.85;
                            if (random.nextDouble() < chance) {
                                leaves.add(new Point(wx, wy, wz));
                            }
                        } else if (warped <= 1.32 && lump < -0.10 && random.nextDouble() < 0.35) {
                            leaves.add(new Point(wx, wy, wz));
                        }
                    }
                }
            }
        }

        // Small irregular sprays with a solid core. The usual leaf BFS discards
        // unsupported specks; unlike the legacy lobes no vertical fill joins separate pads.
        void tuft(Point center, double rx, double ry, double rz) {
            int nx = (int) Math.ceil(rx), ny = (int) Math.ceil(ry), nz = (int) Math.ceil(rz);
            for (int z = -nz; z <= nz; z++) {
                for (int y = -ny; y <= ny; y++) {
                    double plane = y * y / (ry * ry) + z * z / (rz * rz);
                    if (plane > 1.24) continue;
                    for (int x = -nx; x <= nx; x++) {
                        double d = plane + x * x / (rx * rx);
                        if (d > 1.24) continue;
                        Point p = center.move(x, y, z);
                        if (d < 0.62 || d <= 0.93 + 0.31 * hashSigned(leafSalt, p.x(), p.y(), p.z())) {
                            leaves.add(p);
                        }
                    }
                }
            }
        }

        private void fillCanopyInterior() {
            if (leaves.isEmpty()) return;
            Map<Long, int[]> spans = new HashMap<>();
            for (Point p : leaves) {
                long col = Integer.toUnsignedLong(p.x()) | ((long) p.z() << 32);
                int[] span = spans.get(col);
                if (span == null) {
                    spans.put(col, new int[] { p.y(), p.y() });
                } else {
                    if (p.y() < span[0]) span[0] = p.y();
                    if (p.y() > span[1]) span[1] = p.y();
                }
            }
            for (Map.Entry<Long, int[]> entry : spans.entrySet()) {
                int[] span = entry.getValue();
                int minY = span[0];
                int maxY = span[1];
                if (maxY - minY < 2 || maxY - minY > 18) continue;
                int x = (int) (long) entry.getKey();
                int z = (int) (entry.getKey() >> 32);
                for (int y = minY + 1; y < maxY; y++) {
                    Point p = new Point(x, y, z);
                    if (!wood.containsKey(p)) {
                        leaves.add(p);
                    }
                }
            }
        }

        private static double smoothNoise3D(long seed, double x, double y, double z) {
            int ix = (int) Math.floor(x);
            int iy = (int) Math.floor(y);
            int iz = (int) Math.floor(z);
            double fx = x - ix;
            double fy = y - iy;
            double fz = z - iz;
            fx = fx * fx * (3 - 2 * fx);
            fy = fy * fy * (3 - 2 * fy);
            fz = fz * fz * (3 - 2 * fz);
            double c000 = hashSigned(seed, ix, iy, iz);
            double c100 = hashSigned(seed, ix + 1, iy, iz);
            double c010 = hashSigned(seed, ix, iy + 1, iz);
            double c110 = hashSigned(seed, ix + 1, iy + 1, iz);
            double c001 = hashSigned(seed, ix, iy, iz + 1);
            double c101 = hashSigned(seed, ix + 1, iy, iz + 1);
            double c011 = hashSigned(seed, ix, iy + 1, iz + 1);
            double c111 = hashSigned(seed, ix + 1, iy + 1, iz + 1);
            double c00 = c000 + (c100 - c000) * fx;
            double c10 = c010 + (c110 - c010) * fx;
            double c01 = c001 + (c101 - c001) * fx;
            double c11 = c011 + (c111 - c011) * fx;
            double c0 = c00 + (c10 - c00) * fy;
            double c1 = c01 + (c11 - c01) * fy;
            return c0 + (c1 - c0) * fz;
        }

        private static double hashSigned(long seed, int x, int y, int z) {
            long bits = mix(seed ^ x * 0x9E3779B97F4A7C15L ^ y * 0xBF58476D1CE4E5B9L ^ z * 0x94D049BB133111EBL);
            return ((bits >>> 11) * 0x1.0p-52) - 1.0;
        }

        private Part profile(Point point) {
            boolean up = wood.containsKey(point.move(0, 1, 0));
            boolean down = wood.containsKey(point.move(0, -1, 0));
            if (up && down) return Part.FULL;

            int sides = 0;
            Facing first = null;
            Facing tallSide = null;
            for (Facing facing : HORIZONTAL) {
                Point side = point.move(facing.x, 0, facing.z);
                if (wood.containsKey(side)) {
                    if (first == null) first = facing;
                    if (tallSide == null && wood.containsKey(side.move(0, 1, 0))) tallSide = facing;
                    sides++;
                }
            }
            if (sides >= 3 || up && sides >= 2) return Part.FULL;
            if (sides > 0 && down) {
                Facing back = tallSide != null ? tallSide : first;
                return (tallSide != null || sides == 1) ? Part.stair(false, back) : Part.LOWER_SLAB;
            }
            if (sides == 1 && up) return Part.stair(true, first);
            return up ? Part.UPPER_SLAB : Part.LOWER_SLAB;
        }

        // Direction ordinals in Minecraft: DOWN=0, UP=1, NORTH=2, SOUTH=3, WEST=4, EAST=5.
        private byte branchConnections(Point point, Material self) {
            int mask = 0;
            if (point.y() == 0 || connects(point.move(0, -1, 0), Material.LOG_Y, self == Material.LOG_Y)) mask |= 1 << 0; // DOWN
            if (connects(point.move(0, 1, 0), Material.LOG_Y, self == Material.LOG_Y)) mask |= 1 << 1;  // UP
            if (connects(point.move(0, 0, -1), Material.LOG_Z, self == Material.LOG_Z)) mask |= 1 << 2; // NORTH
            if (connects(point.move(0, 0, 1), Material.LOG_Z, self == Material.LOG_Z)) mask |= 1 << 3;  // SOUTH
            if (connects(point.move(-1, 0, 0), Material.LOG_X, self == Material.LOG_X)) mask |= 1 << 4; // WEST
            if (connects(point.move(1, 0, 0), Material.LOG_X, self == Material.LOG_X)) mask |= 1 << 5;  // EAST
            return (byte) mask;
        }

        private boolean connects(Point neighbor, Material expectedAxis, boolean axial) {
            WoodCell cell = wood.get(neighbor);
            if (cell == null) return false;
            if (axial) return true;
            if (cell.material() == Material.ROOT) return false;
            if (cell.girth() == Girth.W05 || cell.girth() == Girth.W075) return true;
            return cell.material() == expectedAxis;
        }

        private int trunkConnections(Point point, Material self, Set<Point> trunkPoints) {
            int mask = 0;
            Point d = point.move(0, -1, 0);
            if (point.y() == 0 || (trunkPoints.contains(d) && connects(d, Material.LOG_Y, self == Material.LOG_Y))) mask |= 1 << 0;
            Point u = point.move(0, 1, 0);
            if (trunkPoints.contains(u) && connects(u, Material.LOG_Y, self == Material.LOG_Y)) mask |= 1 << 1;
            Point n = point.move(0, 0, -1);
            if (trunkPoints.contains(n) && connects(n, Material.LOG_Z, self == Material.LOG_Z)) mask |= 1 << 2;
            Point s = point.move(0, 0, 1);
            if (trunkPoints.contains(s) && connects(s, Material.LOG_Z, self == Material.LOG_Z)) mask |= 1 << 3;
            Point w = point.move(-1, 0, 0);
            if (trunkPoints.contains(w) && connects(w, Material.LOG_X, self == Material.LOG_X)) mask |= 1 << 4;
            Point e = point.move(1, 0, 0);
            if (trunkPoints.contains(e) && connects(e, Material.LOG_X, self == Material.LOG_X)) mask |= 1 << 5;
            return mask;
        }

        Voxel[] finish() {
            return finish(false, 12);
        }

        Voxel[] finish(boolean openCrown) {
            return finish(openCrown, openCrown ? 7 : 12);
        }

        Voxel[] finish(boolean openCrown, int maxLeafDistance) {
            if (!openCrown) fillCanopyInterior();
            List<Voxel> result = new ArrayList<>(wood.size() + leaves.size());
            ArrayDeque<Point> frontier = new ArrayDeque<>();
            Map<Point, Integer> distance = new HashMap<>();
            Set<Point> trunkPoints = null;
            if (!explicitSockets.isEmpty() && trunkLength > 0) {
                trunkPoints = new HashSet<>(trunkLength * 2);
                int seen = 0;
                for (Point p : wood.keySet()) {
                    if (seen++ >= trunkLength) break;
                    trunkPoints.add(p);
                }
            }
            for (Map.Entry<Point, WoodCell> block : wood.entrySet()) {
                Point point = block.getKey();
                WoodCell cell = block.getValue();
                boolean trunk = result.size() < trunkLength;
                boolean isRoot = !trunk && rootStart >= 0 && result.size() >= rootStart && result.size() < rootEnd;
                Girth girth = cell.girth();
                Part detail = (trunk || girth != Girth.W10) ? Part.FULL : profile(point);
                Material material = trunk ? cell.material() : switch (cell.material()) {
                    case LOG_X -> Material.BARK_X;
                    case LOG_Y -> Material.BARK_Y;
                    case LOG_Z -> Material.BARK_Z;
                    default -> cell.material();
                };
                byte connections = 0;
                if (girth == Girth.W05 || girth == Girth.W075) {
                    if (trunk) {
                        if (trunkPoints != null) {
                            int mask = trunkConnections(point, cell.material(), trunkPoints)
                                | explicitSockets.getOrDefault(point, 0);
                            connections = (byte) (mask & 63);
                        } else {
                            connections = branchConnections(point, cell.material());
                        }
                    } else {
                        Integer explicit = explicitSockets.get(point);
                        connections = explicit != null
                            ? (byte) (explicit & 63)
                            : branchConnections(point, cell.material());
                    }
                }
                if (isRoot) connections = (byte) (connections | ROOT_FLAG);
                result.add(new Voxel(point.x(), point.y(), point.z(), material,
                    (byte) detail.ordinal(), (byte) girth.ordinal(), connections));
                leaves.remove(point);
                if (cell.material() != Material.ROOT) {
                    frontier.addLast(point);
                    distance.put(point, 0);
                }
            }
            while (!frontier.isEmpty()) {
                Point point = frontier.removeFirst();
                int nextDistance = distance.get(point) + 1;
                for (Point step : NEIGHBORS) {
                    Point next = point.move(step.x(), step.y(), step.z());
                    if (leaves.remove(next)) {
                        result.add(new Voxel(next.x(), next.y(), next.z(), Material.LEAVES,
                            (byte) Math.min(7, nextDistance), (byte) Girth.W10.ordinal(), (byte) 0));
                        if (nextDistance < maxLeafDistance) {
                            distance.put(next, nextDistance);
                            frontier.addLast(next);
                        }
                    }
                }
            }
            return result.toArray(Voxel[]::new);
        }
    }
}
