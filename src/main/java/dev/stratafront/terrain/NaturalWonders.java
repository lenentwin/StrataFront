package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic cell-anchored rare natural wonders for StrataFront v4+:
 * <ol>
 *   <li>{@link Kind#CENOTE}: Karst sinkhole ("Eye of the Sky") with open sunlit oculus, 3D overhanging roof, mossy ledges, and deep clear pool.</li>
 *   <li>{@link Kind#TRAVERTINE}: Monumental cascading watertight travertine thermal terraces (Pamukkale style, ~7x scale)
 *       bound to Salt Desert / volcanic geothermal flanks with wide seamless terrain blending.</li>
 *   <li>{@link Kind#SALT_FLAT}: Vast organic Salar de Uyuni mirror basin (~3x scale) bound strictly to {@link BiomeKind#SALT_DESERT}
 *       with broken natural evaporite crust ridges (no mathematical honeycomb) and thin reflective water film.</li>
 *   <li>{@link Kind#BASALT_COLUMNS}: Organic Giant's Causeway stepped basalt organ-pipes bound strictly to volcanic/basalt coastlines
 *       with domain-warped irregular headlands and a wide volcanic scree/tuff coastal transition.</li>
 * </ol>
 * All macro geometry and materials are pure {@code (x, z)} functions evaluated in {@link TerrainEngine} + {@code ColumnBlocks},
 * guaranteeing zero chunk-border seams, full cave/tree suppression, and 1:1 visibility in SGVK / Voxy / DH LODs with zero cold {@link Drainage} calls.
 */
public final class NaturalWonders {
    public static final int NO_OVERHANG = Integer.MIN_VALUE;

    public static final int MAT_NONE = 0;
    public static final int MAT_CENOTE_RIM = 1;
    public static final int MAT_CENOTE_WALL = 2;
    public static final int MAT_CENOTE_BED = 3;
    public static final int MAT_TRAVERTINE_RIM = 4;
    public static final int MAT_TRAVERTINE_POOL = 5;
    public static final int MAT_TRAVERTINE_VENT = 6;
    public static final int MAT_SALT_RIDGE = 7;
    public static final int MAT_SALT_FLOOR = 8;
    public static final int MAT_BASALT_COL = 9;
    public static final int MAT_BASALT_WET = 10;
    public static final int MAT_TRAVERTINE_EDGE = 11;
    public static final int MAT_SALT_EDGE = 12;
    public static final int MAT_SALT_PINK = 13;
    public static final int MAT_BASALT_EDGE = 14;

    private static final double SQRT3 = Math.sqrt(3.0);

    public enum Kind {
        CENOTE("cenote"),
        TRAVERTINE("travertine"),
        SALT_FLAT("salt_flat"),
        BASALT_COLUMNS("basalt_columns");

        private final String key;

        Kind(String key) {
            this.key = key;
        }

        public String key() {
            return this.key;
        }
    }

    /**
     * Lightweight, Drainage-free world context provided by {@link TerrainEngine} during wonder placement
     * so wonders bind strictly to true biomes and volcanic geology without duplicating climate math.
     */
    interface SurveyContext {
        boolean isSaltDesert(int blockX, int blockZ, double rawHeight, double slope);

        boolean isNearSaltDesert(int blockX, int blockZ, double rawHeight, double slope);

        boolean isVolcanicCoast(int blockX, int blockZ);

        double temperatureAt(int blockX, int blockZ, double rawHeight);
    }

    public record Spec(
        Kind kind,
        double sampleX,
        double sampleZ,
        double radiusBlocks,
        double auxRadiusBlocks,
        int baseY,
        int waterY,
        double dirX,
        double dirZ,
        long salt
    ) {
        double maxBlocks() {
            double maxR = Math.max(this.radiusBlocks, this.auxRadiusBlocks);
            return switch (this.kind) {
                case CENOTE -> maxR * 1.24 + 8.0;
                case TRAVERTINE -> maxR * 1.38 + 36.0;
                case SALT_FLAT -> maxR * 1.38 + 86.0;
                case BASALT_COLUMNS -> maxR * 1.44 + 34.0;
            };
        }

        double maxExtentSample(double scale) {
            return this.maxBlocks() / Math.max(1.0E-4, scale);
        }
    }

    public record Sample(
        Kind kind,
        double influence,
        double surfaceY,
        int waterY,
        boolean lake,
        int overhangBottomY,
        int overhangTopY,
        int materialCode,
        boolean suppressCaves,
        boolean suppressTrees,
        boolean steamVent,
        long hexSalt
    ) {
        public static final Sample NONE = new Sample(
            null, 0.0, Double.NaN, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG, MAT_NONE, false, false, false, 0L
        );

        public boolean present() {
            return this.kind != null && this.influence > 0.0;
        }

        public boolean hasOverhang() {
            return this.overhangBottomY != NO_OVERHANG && this.overhangTopY >= this.overhangBottomY;
        }
    }

    private NaturalWonders() {
    }

    static List<Spec> survey(Island island, TerrainSettings settings, SurveyContext ctx) {
        if (!settings.isV4OrLater()) {
            return List.of();
        }
        double scale = Math.max(1.0E-4, settings.effectiveScale());
        List<Spec> found = new ArrayList<>(10);

        // 1. Volcano-flank Monumental Travertine Thermal Terraces (~7x scale)
        Island.VolcanoSpec volcano = island.volcano();
        if (volcano != null) {
            Spec volcanoTravertine = placeVolcanoTravertine(island, volcano, scale);
            if (volcanoTravertine != null) {
                found.add(volcanoTravertine);
            }
        }

        // 2. Volcanic-Coast Basalt Columns (Giant's Causeway) — strictly volcanic/basalt coastlines
        Spec basalt = placeBasaltColumns(island, scale, found, ctx);
        if (basalt != null) {
            found.add(basalt);
        }

        // 3. Sub-cell survey inside the 15360-unit cell:
        //    - Cenote: warm/temperate karst uplands
        //    - Salt Flat (~3x scale): STRICTLY inside SALT_DESERT biome
        //    - Salt-Desert / Saline-Slope Travertine (~7x scale): STRICTLY inside/bordering SALT_DESERT
        final int grid = 8;
        final double step = Island.SIZE / (double) grid;
        int cenoteCount = 0;
        int saltFlatCount = 0;
        int travertineCount = found.stream().anyMatch(s -> s.kind() == Kind.TRAVERTINE) ? 1 : 0;

        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                long cellSalt = TerrainNoise.hash(island.seed ^ 0x574F4E444552L, gx, gz);
                double sx = island.originX + (gx + 0.22 + 0.56 * TerrainNoise.unit(TerrainNoise.mix(cellSalt + 3L))) * step;
                double sz = island.originZ + (gz + 0.22 + 0.56 * TerrainNoise.unit(TerrainNoise.mix(cellSalt + 5L))) * step;
                if (!withinCellMargin(island, sx, sz, 480.0 / scale)) {
                    continue;
                }

                double inland = island.inlandAt(sx, sz);
                if (inland < 0.11) {
                    continue;
                }
                if (volcano != null && island.sampleVolcano(sx, sz).influence() > 0.12) {
                    continue;
                }
                if (island.glacialValley() != null && Math.hypot(sx - island.glacialValley().mouthX(), sz - island.glacialValley().mouthZ()) < 1100.0) {
                    continue;
                }

                double raw = island.height(sx, sz);
                if (raw < 68.0 || raw > 195.0) {
                    continue;
                }
                double probe = 24.0 / scale;
                double hE = island.height(sx + probe, sz);
                double hW = island.height(sx - probe, sz);
                double hS = island.height(sx, sz + probe);
                double hN = island.height(sx, sz - probe);
                double gradX = (hE - hW) / (2.0 * probe * scale);
                double gradZ = (hS - hN) / (2.0 * probe * scale);
                double slope = Math.hypot(gradX, gradZ);

                if (tooClose(found, sx, sz, 40.0, scale)) {
                    continue;
                }

                int wx = (int) Math.round((sx - TerrainEngine.ORIGIN_X) * scale);
                int wz = (int) Math.round((sz - TerrainEngine.ORIGIN_Z) * scale);
                boolean inSaltDesert = ctx != null && ctx.isSaltDesert(wx, wz, raw, slope);
                boolean nearSaltDesert = inSaltDesert || (ctx != null && ctx.isNearSaltDesert(wx, wz, raw, slope));
                double temp = ctx != null
                    ? ctx.temperatureAt(wx, wz, raw)
                    : TerrainNoise.noise(island.worldSeed + 500L, sx, sz, 7800.0);

                double roll = TerrainNoise.unit(TerrainNoise.mix(cellSalt + 1L));
                Spec candidate = null;

                // Priority A: Vast 3x Salar de Uyuni Mirror Salt Flat — STRICTLY inside SALT_DESERT biome
                if (inSaltDesert && saltFlatCount < 2 && raw >= 67.0 && raw <= 146.0 && slope < 0.14 && roll < 0.85) {
                    double rad = TerrainNoise.lerp(245.0, 345.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 29L)));
                    double aux = rad * TerrainNoise.lerp(0.68, 0.94, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 33L)));
                    double saltMaxBlocks = Math.max(rad, aux) * 1.38 + 86.0;
                    if (withinCellMargin(island, sx, sz, saltMaxBlocks / scale)
                        && !tooClose(found, sx, sz, saltMaxBlocks, scale)) {
                        double ang = TerrainNoise.unit(TerrainNoise.mix(cellSalt + 35L)) * Math.PI * 2.0;
                        // Verify surrounding perimeter stays dry land & reasonably level so mirror basin integrates smoothly
                        double perim = (rad * 0.85) / scale;
                        double pE = island.height(sx + perim, sz);
                        double pW = island.height(sx - perim, sz);
                        double pS = island.height(sx, sz + perim);
                        double pN = island.height(sx, sz - perim);
                        double minP = Math.min(raw, Math.min(Math.min(pE, pW), Math.min(pS, pN)));
                        double maxP = Math.max(raw, Math.max(Math.max(pE, pW), Math.max(pS, pN)));
                        if (island.inlandAt(sx + perim, sz) > 0.05
                            && island.inlandAt(sx - perim, sz) > 0.05
                            && island.inlandAt(sx, sz + perim) > 0.05
                            && island.inlandAt(sx, sz - perim) > 0.05
                            && minP >= 66.0
                            && maxP - minP <= 26.0) {
                            int flatY = Math.clamp((int) Math.floor(Math.min(raw, minP + 2.5)) - 1, 65, 144);
                            candidate = new Spec(
                                Kind.SALT_FLAT, sx, sz, rad, aux, flatY, flatY, Math.cos(ang), Math.sin(ang), cellSalt
                            );
                            saltFlatCount++;
                        }
                    }
                }

                // Priority B: Monumental 7x Travertine Cascades — STRICTLY bound to Salt Desert / saline basin slopes
                if (candidate == null && nearSaltDesert && travertineCount < 2
                    && raw >= 76.0 && raw <= 188.0 && slope >= 0.055 && slope <= 0.24) {
                    double invLen = 1.0 / Math.max(1.0E-6, slope);
                    double downX = -gradX * invLen;
                    double downZ = -gradZ * invLen;
                    double rad = TerrainNoise.lerp(115.0, 162.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 31L)));
                    double aux = rad * TerrainNoise.lerp(0.72, 0.90, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 37L)));
                    double travMaxBlocks = Math.max(rad, aux) * 1.38 + 36.0;
                    if (withinCellMargin(island, sx, sz, travMaxBlocks / scale)
                        && !tooClose(found, sx, sz, travMaxBlocks, scale)) {
                        candidate = tryBuildTravertine(island, sx, sz, raw, downX, downZ, rad, aux, scale, cellSalt);
                        if (candidate != null) {
                            travertineCount++;
                        }
                    }
                }

                // Priority C: Karst Cenote "Eye of the Sky" (warm/temperate karst uplands, outside Salt Desert)
                if (candidate == null && !inSaltDesert && cenoteCount < 3 && roll < 0.28
                    && raw >= 78.0 && raw <= 156.0 && slope < 0.24 && temp > -0.35) {
                    double minRim = Math.min(Math.min(hE, hW), Math.min(hS, hN));
                    if (minRim >= 76.0) {
                        double rad = TerrainNoise.lerp(28.0, 38.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 17L)));
                        double oculus = rad * TerrainNoise.lerp(0.55, 0.64, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 19L)));
                        double cenoteMaxBlocks = rad * 1.24 + 8.0;
                        int rimY = (int) Math.floor(Math.min(raw, minRim));
                        int drop = 15 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(cellSalt + 23L)) * 6.0);
                        int waterY = Math.max(64, rimY - drop);
                        if (rimY - waterY >= 12
                            && withinCellMargin(island, sx, sz, cenoteMaxBlocks / scale)
                            && !tooClose(found, sx, sz, cenoteMaxBlocks, scale)) {
                            candidate = new Spec(Kind.CENOTE, sx, sz, rad, oculus, rimY, waterY, 1.0, 0.0, cellSalt);
                            cenoteCount++;
                        }
                    }
                }

                if (candidate != null) {
                    found.add(candidate);
                }
            }
        }

        // 4. Targeted fine evaporite-basin pass (16x16) ONLY when the coarse 8x8 grid missed compact SALT_DESERT basins.
        //    Runs at most once per 15360-unit cell (cached on Island), ensuring SALT_FLAT stays reliably discoverable
        //    via `/strata locate wonder salt_flat` even after tightening SALT_DESERT to natural rare basins (~1% of land).
        if (saltFlatCount == 0 && ctx != null) {
            final int fineGrid = 16;
            final double fineStep = Island.SIZE / (double) fineGrid;
            outerSalt:
            for (int gz = 0; gz < fineGrid; gz++) {
                for (int gx = 0; gx < fineGrid; gx++) {
                    long cellSalt = TerrainNoise.hash(island.seed ^ 0x53414C54464C4154L, gx, gz);
                    double sx = island.originX + (gx + 0.25 + 0.50 * TerrainNoise.unit(TerrainNoise.mix(cellSalt + 3L))) * fineStep;
                    double sz = island.originZ + (gz + 0.25 + 0.50 * TerrainNoise.unit(TerrainNoise.mix(cellSalt + 5L))) * fineStep;
                    if (!withinCellMargin(island, sx, sz, 480.0 / scale)) {
                        continue;
                    }
                    if (island.inlandAt(sx, sz) < 0.10) {
                        continue;
                    }
                    if (volcano != null && island.sampleVolcano(sx, sz).influence() > 0.12) {
                        continue;
                    }
                    if (island.glacialValley() != null && Math.hypot(sx - island.glacialValley().mouthX(), sz - island.glacialValley().mouthZ()) < 1100.0) {
                        continue;
                    }
                    double raw = island.height(sx, sz);
                    if (raw < 67.0 || raw > 158.0) {
                        continue;
                    }
                    if (tooClose(found, sx, sz, 245.0 * 1.38 + 86.0, scale)) {
                        continue;
                    }
                    double probe = 24.0 / scale;
                    double hE = island.height(sx + probe, sz);
                    double hW = island.height(sx - probe, sz);
                    double hS = island.height(sx, sz + probe);
                    double hN = island.height(sx, sz - probe);
                    double slope = Math.hypot((hE - hW) / (2.0 * probe * scale), (hS - hN) / (2.0 * probe * scale));
                    if (slope >= 0.16) {
                        continue;
                    }
                    int wx = (int) Math.round((sx - TerrainEngine.ORIGIN_X) * scale);
                    int wz = (int) Math.round((sz - TerrainEngine.ORIGIN_Z) * scale);
                    if (!ctx.isSaltDesert(wx, wz, raw, slope)) {
                        continue;
                    }
                    double rad = TerrainNoise.lerp(245.0, 345.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 29L)));
                    double aux = rad * TerrainNoise.lerp(0.68, 0.94, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 33L)));
                    double saltMaxBlocks = Math.max(rad, aux) * 1.38 + 86.0;
                    if (!withinCellMargin(island, sx, sz, saltMaxBlocks / scale)
                        || tooClose(found, sx, sz, saltMaxBlocks, scale)) {
                        continue;
                    }
                    double perim = (rad * 0.85) / scale;
                    if (island.inlandAt(sx + perim, sz) <= 0.05
                        || island.inlandAt(sx - perim, sz) <= 0.05
                        || island.inlandAt(sx, sz + perim) <= 0.05
                        || island.inlandAt(sx, sz - perim) <= 0.05) {
                        continue;
                    }
                    double pE = island.height(sx + perim, sz);
                    double pW = island.height(sx - perim, sz);
                    double pS = island.height(sx, sz + perim);
                    double pN = island.height(sx, sz - perim);
                    double minP = Math.min(raw, Math.min(Math.min(pE, pW), Math.min(pS, pN)));
                    double maxP = Math.max(raw, Math.max(Math.max(pE, pW), Math.max(pS, pN)));
                    if (minP < 66.0 || maxP - minP > 28.0) {
                        continue;
                    }
                    double ang = TerrainNoise.unit(TerrainNoise.mix(cellSalt + 35L)) * Math.PI * 2.0;
                    int flatY = Math.clamp((int) Math.floor(Math.min(raw, minP + 2.5)) - 1, 65, 152);
                    found.add(new Spec(
                        Kind.SALT_FLAT, sx, sz, rad, aux, flatY, flatY, Math.cos(ang), Math.sin(ang), cellSalt
                    ));
                    saltFlatCount++;
                    break outerSalt;
                }
            }
        }

        return found.isEmpty() ? List.of() : List.copyOf(found);
    }

    private static Spec tryBuildTravertine(
        Island island,
        double sx,
        double sz,
        double centerRaw,
        double downX,
        double downZ,
        double rad,
        double aux,
        double scale,
        long salt
    ) {
        double probeSpan = (rad * 0.80) / scale;
        double topX = sx - downX * probeSpan;
        double topZ = sz - downZ * probeSpan;
        double botX = sx + downX * probeSpan;
        double botZ = sz + downZ * probeSpan;
        if (island.inlandAt(topX, topZ) < 0.06 || island.inlandAt(botX, botZ) < 0.06) {
            return null;
        }
        double topRaw = island.height(topX, topZ);
        double botRaw = island.height(botX, botZ);
        if (botRaw < 67.0 || topRaw > 250.0) {
            return null;
        }
        double spanDrop = topRaw - botRaw;
        double stepLen = 13.0;
        double spanTiers = (1.60 * rad) / stepLen;
        int stepDrop = Math.clamp((int) Math.round(spanDrop / spanTiers), 1, 2);
        double expectedDrop = spanTiers * stepDrop;
        if (spanDrop < 9.0 || spanDrop > spanTiers * 2.4 + 8.0 || Math.abs(spanDrop - expectedDrop) > 13.0) {
            return null;
        }
        double midExpected = 0.5 * (topRaw + botRaw);
        if (Math.abs(centerRaw - midExpected) > 13.0) {
            return null;
        }
        double latSpan = (aux * 0.68) / scale;
        double hL = island.height(sx - downZ * latSpan, sz + downX * latSpan);
        double hR = island.height(sx + downZ * latSpan, sz - downX * latSpan);
        if (Math.abs(hL - centerRaw) > 16.0 || Math.abs(hR - centerRaw) > 16.0) {
            return null;
        }
        // Anchor tier 0 smoothly at along = -rad so upper cascade merges cleanly with upslope hillside
        int baseY = Math.max(68, (int) Math.round(topRaw + (0.20 * rad / stepLen) * stepDrop));
        return new Spec(Kind.TRAVERTINE, sx, sz, rad, aux, baseY, baseY - stepDrop, downX, downZ, salt);
    }

    private static Spec placeVolcanoTravertine(Island island, Island.VolcanoSpec v, double scale) {
        long salt = TerrainNoise.mix(v.salt() ^ 0x747261766572L);
        double bestScore = Double.NEGATIVE_INFINITY;
        Spec best = null;
        for (int k = 0; k < 16; k++) {
            double ang = v.notchAngle() + Math.PI * 0.5 + k * (Math.PI / 8.0);
            double dist = v.radius() * (0.48 + 0.18 * TerrainNoise.unit(TerrainNoise.mix(salt + k * 7L)));
            double sx = v.worldX() + Math.cos(ang) * dist;
            double sz = v.worldZ() + Math.sin(ang) * dist;
            Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
            if (vs.influence() < 0.18 || vs.influence() > 0.52 || vs.inCaldera() || vs.lavaChannel() > 0.04) {
                continue;
            }
            if (island.inlandAt(sx, sz) < 0.08) {
                continue;
            }
            double raw = island.height(sx, sz);
            if (raw < 80.0 || raw > 240.0) {
                continue;
            }
            double rad = TerrainNoise.lerp(118.0, 165.0, TerrainNoise.unit(TerrainNoise.mix(salt + 41L)));
            if (!withinCellMargin(island, sx, sz, (rad * 1.38 + 36.0) / scale)) {
                continue;
            }
            // Verify entire terrace perimeter stays clear of active lava channels and caldera rim
            boolean lavaConflict = false;
            double perimR = (rad * 1.15) / scale;
            for (int p = 0; p < 8; p++) {
                double pa = p * (Math.PI * 0.25);
                Island.VolcanoSample pvs = island.sampleVolcano(sx + Math.cos(pa) * perimR, sz + Math.sin(pa) * perimR);
                if (pvs.inCaldera() || pvs.lavaChannel() > 0.02) {
                    lavaConflict = true;
                    break;
                }
            }
            if (lavaConflict) {
                continue;
            }
            double downX = Math.cos(ang);
            double downZ = Math.sin(ang);
            double aux = rad * TerrainNoise.lerp(0.72, 0.88, TerrainNoise.unit(TerrainNoise.mix(salt + 43L)));
            Spec candidate = tryBuildTravertine(island, sx, sz, raw, downX, downZ, rad, aux, scale, salt);
            if (candidate == null) {
                continue;
            }
            double probeSpan = (rad * 0.80) / scale;
            double spanDrop = island.height(sx - downX * probeSpan, sz - downZ * probeSpan)
                - island.height(sx + downX * probeSpan, sz + downZ * probeSpan);
            double score = 30.0 - Math.abs(spanDrop - 28.0) * 0.35 - Math.abs(vs.influence() - 0.34) * 25.0;
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * Places Giant's Causeway basalt columns STRICTLY on genuine volcanic/basalt coastlines
     * (BASALT_SHIELD geology or coastal volcanic edifice — never on ordinary green meadow beaches).
     */
    private static Spec placeBasaltColumns(Island island, double scale, List<Spec> existing, SurveyContext ctx) {
        long salt = TerrainNoise.mix(island.seed ^ 0x626173616C74L);
        double bestScore = Double.NEGATIVE_INFINITY;
        Spec best = null;

        // Scan 1: Coarse grid coast-crossing search (works for BOTH classic islands AND profiled continents/Pangaea)
        int grid = 14;
        double step = Island.SIZE / (double) grid;
        double probe = 48.0 / scale;
        for (int gz = 1; gz < grid; gz++) {
            for (int gx = 1; gx < grid; gx++) {
                double sx0 = island.originX + (gx + 0.5) * step;
                double sz0 = island.originZ + (gz + 0.5) * step;
                double in0 = island.inlandAt(sx0, sz0);
                // Look for cells close to the waterline where land transitions to open sea
                if (Math.abs(in0) > 0.14) {
                    continue;
                }
                // Find shoreline gradient (pointing inland) via finite differences
                double inE = island.inlandAt(sx0 + probe, sz0);
                double inW = island.inlandAt(sx0 - probe, sz0);
                double inS = island.inlandAt(sx0, sz0 + probe);
                double inN = island.inlandAt(sx0, sz0 - probe);
                double gxIn = inE - inW;
                double gzIn = inS - inN;
                double gLen = Math.hypot(gxIn, gzIn);
                if (gLen < 1.0E-5) {
                    continue;
                }
                double dirInX = gxIn / gLen;
                double dirInZ = gzIn / gLen;

                // Bracket inlandAt == 0 along the local shoreline normal
                double lo = -step * 0.55;
                double hi = step * 0.55;
                double vLo = island.inlandAt(sx0 + dirInX * lo, sz0 + dirInZ * lo);
                double vHi = island.inlandAt(sx0 + dirInX * hi, sz0 + dirInZ * hi);
                if (!(vLo < 0.0 && vHi > 0.0)) {
                    continue;
                }
                for (int iter = 0; iter < 10; iter++) {
                    double mid = 0.5 * (lo + hi);
                    if (island.inlandAt(sx0 + dirInX * mid, sz0 + dirInZ * mid) > 0.0) {
                        hi = mid;
                    } else {
                        lo = mid;
                    }
                }
                double sx = sx0 + dirInX * hi;
                double sz = sz0 + dirInZ * hi;
                double maxBasaltBlocks = 94.0 * 1.08 * 1.44 + 34.0;
                if (!withinCellMargin(island, sx, sz, maxBasaltBlocks / scale)) {
                    continue;
                }
                if (tooClose(existing, sx, sz, maxBasaltBlocks, scale)) {
                    continue;
                }

                int wx = (int) Math.round((sx - TerrainEngine.ORIGIN_X) * scale);
                int wz = (int) Math.round((sz - TerrainEngine.ORIGIN_Z) * scale);
                boolean nearVolcano = island.volcano() != null
                    && Math.hypot(sx - island.volcano().worldX(), sz - island.volcano().worldZ()) < 2600.0;
                boolean volcanicCoast = nearVolcano || (ctx != null && ctx.isVolcanicCoast(wx, wz));
                if (!volcanicCoast) {
                    continue;
                }

                double shoreH = island.height(sx, sz);
                double inlandH = island.height(sx + dirInX * (58.0 / scale), sz + dirInZ * (58.0 / scale));
                double seaH = island.height(sx - dirInX * (44.0 / scale), sz - dirInZ * (44.0 / scale));
                if (seaH >= 61.5 || inlandH < 69.0 || inlandH > 152.0) {
                    continue;
                }

                double volcanoBonus = nearVolcano
                    ? 24.0 * TerrainNoise.smoother(2600.0, 450.0, Math.hypot(sx - island.volcano().worldX(), sz - island.volcano().worldZ()))
                    : 0.0;
                double score = volcanoBonus + Math.min(24.0, inlandH - 63.0) - Math.abs(shoreH - 65.0) * 1.4;
                if (score > bestScore) {
                    bestScore = score;
                    long siteSalt = TerrainNoise.hash(salt, gx, gz);
                    double rad = TerrainNoise.lerp(66.0, 94.0, TerrainNoise.unit(TerrainNoise.mix(siteSalt + 59L)));
                    double aux = rad * TerrainNoise.lerp(0.76, 1.08, TerrainNoise.unit(TerrainNoise.mix(siteSalt + 61L)));
                    int cliffTop = Math.clamp((int) Math.floor(inlandH), 74, 98);
                    best = new Spec(Kind.BASALT_COLUMNS, sx, sz, rad, aux, cliffTop, 63, dirInX, dirInZ, siteSalt);
                }
            }
        }
        return best;
    }

    private static boolean withinCellMargin(Island island, double sx, double sz, double marginSample) {
        if (marginSample >= Island.SIZE * 0.45) {
            return false;
        }
        return sx >= island.originX + marginSample
            && sx <= island.originX + Island.SIZE - marginSample
            && sz >= island.originZ + marginSample
            && sz <= island.originZ + Island.SIZE - marginSample;
    }

    private static boolean tooClose(List<Spec> existing, double sx, double sz, double candidateMaxBlocks, double scale) {
        double safeScale = Math.max(1.0E-4, scale);
        for (int i = 0; i < existing.size(); i++) {
            Spec s = existing.get(i);
            double minDistSample = (s.maxBlocks() + candidateMaxBlocks + 32.0) / safeScale;
            double dx = sx - s.sampleX();
            double dz = sz - s.sampleZ();
            if (dx * dx + dz * dz < minDistSample * minDistSample) {
                return true;
            }
        }
        return false;
    }

    /**
     * O(1) per-column wonder evaluation (fast AABB early-exit when outside every wonder on this island).
     */
    static Sample sample(List<Spec> specs, double sampleX, double sampleZ, double scale, double raw) {
        if (specs == null || specs.isEmpty()) {
            return Sample.NONE;
        }
        for (int i = 0; i < specs.size(); i++) {
            Spec spec = specs.get(i);
            double maxSample = spec.maxExtentSample(scale);
            double dSampleX = sampleX - spec.sampleX();
            if (Math.abs(dSampleX) > maxSample) {
                continue;
            }
            double dSampleZ = sampleZ - spec.sampleZ();
            if (Math.abs(dSampleZ) > maxSample) {
                continue;
            }
            double dx = dSampleX * scale;
            double dz = dSampleZ * scale;
            double maxBlocks = spec.maxBlocks();
            if (dx * dx + dz * dz > maxBlocks * maxBlocks) {
                continue;
            }
            Sample hit = switch (spec.kind()) {
                case CENOTE -> sampleCenote(spec, dx, dz, raw);
                case TRAVERTINE -> sampleTravertine(spec, dx, dz, raw);
                case SALT_FLAT -> sampleSaltFlat(spec, dx, dz, raw);
                case BASALT_COLUMNS -> sampleBasaltColumns(spec, dx, dz, raw);
            };
            if (hit.present()) {
                return hit;
            }
        }
        return Sample.NONE;
    }

    private static Sample sampleCenote(Spec spec, double dx, double dz, double raw) {
        double R = spec.radiusBlocks();
        double warpX = dx + 3.4 * TerrainNoise.simplex(spec.salt() + 101L, dx, dz, 26.0);
        double warpZ = dz + 3.4 * TerrainNoise.simplex(spec.salt() + 103L, dx, dz, 26.0);
        double dist = Math.hypot(warpX, warpZ);
        double r = dist / R;
        if (r >= 1.24) {
            return Sample.NONE;
        }

        double oculusRatio = spec.auxRadiusBlocks() / R;
        int waterY = spec.waterY();
        int rimY = Math.max(spec.baseY(), waterY + 12);
        double bedCenter = waterY - (12.0 + 4.0 * TerrainNoise.unit(TerrainNoise.mix(spec.salt() + 107L)));
        double bedRipple = 1.6 * TerrainNoise.simplex(spec.salt() + 109L, dx, dz, 14.0);

        if (r <= 1.04) {
            double wallRise = TerrainNoise.smoother(0.64, 0.96, r);
            double poolBed = TerrainNoise.lerp(bedCenter + bedRipple, waterY + 1.5, wallRise * wallRise);
            boolean wet = r < 0.98 && poolBed < waterY;
            if (!wet) {
                poolBed = Math.max(poolBed, waterY + 1.0);
            }
            int outWater = wet ? waterY : TerrainEngine.NO_WATER;

            int ohBottom = NO_OVERHANG;
            int ohTop = NO_OVERHANG;
            if (r >= oculusRatio) {
                double roofFrac = TerrainNoise.smoother(oculusRatio, 1.02, r);
                int topY = Math.max(rimY, (int) Math.floor(raw));
                int thickness = (int) Math.round(TerrainNoise.lerp(2.2, 8.5, roofFrac));
                int botY = Math.max(waterY + 7, topY - thickness);
                if (topY >= botY + 1) {
                    ohBottom = botY;
                    ohTop = topY;
                }
            }

            int mat = wet ? MAT_CENOTE_BED : (r < 1.01 ? MAT_CENOTE_WALL : MAT_CENOTE_RIM);
            return new Sample(
                Kind.CENOTE, 1.0, poolBed, outWater, wet, ohBottom, ohTop, mat, true, r < 1.08, false, spec.salt()
            );
        }

        double skirt = 1.0 - TerrainNoise.smoother(1.04, 1.24, r);
        double safeRim = Math.max(raw, rimY);
        double outY = TerrainNoise.lerp(raw, safeRim, skirt);
        return new Sample(
            Kind.CENOTE, skirt, outY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            r < 1.12 ? MAT_CENOTE_RIM : MAT_NONE, true, r < 1.08, false, spec.salt()
        );
    }

    /**
     * Monumental (~7x area) Pamukkale cascading travertine amphitheater with wide organic scalloped pools,
     * narrow natural calcified rims, 100% watertight basins, and a broad stair-free seamless skirt into the slope.
     */
    private static Sample sampleTravertine(Spec spec, double dx, double dz, double raw) {
        double dirX = spec.dirX();
        double dirZ = spec.dirZ();
        double along = dx * dirX + dz * dirZ;
        double across = -dx * dirZ + dz * dirX;

        double lenR = spec.radiusBlocks();
        double latR = spec.auxRadiusBlocks();
        // Multi-scale organic domain warp for natural fan-shaped mineral apron (zero geometric oval)
        double warpAlong = along + 16.0 * TerrainNoise.simplex(spec.salt() + 201L, along, across, 74.0)
            + 5.5 * TerrainNoise.simplex(spec.salt() + 203L, along, across, 26.0);
        double warpAcross = across + 16.0 * TerrainNoise.simplex(spec.salt() + 205L, along + 41.0, across - 29.0, 74.0)
            + 5.5 * TerrainNoise.simplex(spec.salt() + 207L, along - 19.0, across + 37.0, 26.0);
        double nx = warpAlong / lenR;
        double nz = warpAcross / latR;
        double ellR = Math.hypot(nx, nz);
        if (ellR >= 1.38) {
            return Sample.NONE;
        }

        // Broad scalloped Pamukkale terraces descending along +along with natural multi-scale lobe waves
        double stepLen = 13.0;
        double lobeWarp = 6.2 * TerrainNoise.simplex(spec.salt() + 209L, along * 0.45, across, 34.0)
            + 2.6 * TerrainNoise.simplex(spec.salt() + 213L, along * 0.75, across, 14.0);
        // Gentle lateral bowl arch (scales cleanly with latR so wide flanks never dive by 20 blocks!)
        double acrossNorm = across / Math.max(24.0, latR);
        double curvedAlong = along + lenR + acrossNorm * acrossNorm * 14.0 + lobeWarp;
        double exactTier = Math.max(0.0, curvedAlong / stepLen);
        int tier = (int) Math.floor(exactTier);
        double frac = exactTier - tier;

        int stepDrop = Math.clamp(spec.baseY() - spec.waterY(), 1, 2);
        int tierWaterY = Math.max(65, spec.baseY() - tier * stepDrop);
        // Smooth unquantized elevation curve used for outer skirt blending -> ZERO staircase teeth on the skirt!
        double smoothTierY = Math.max(65.0, spec.baseY() - exactTier * stepDrop);

        double edgeFeather = TerrainNoise.simplex(spec.salt() + 223L, dx, dz, 14.0) * 0.65
            + TerrainNoise.simplex(spec.salt() + 227L, dx, dz, 5.5) * 0.35;

        if (ellR <= 0.88) {
            // Watertight scalloped pools: ~68% water per tier, crisp 2-3b calcified rim lip + back step + flank wall
            boolean isRim = frac >= 0.78 || frac < 0.10 || ellR >= 0.76;
            if (isRim) {
                double lipBump = (frac >= 0.78 && frac < 0.90 && ellR < 0.80) ? 0.25 : 0.0;
                double lipH = tierWaterY + 1.0 + lipBump;
                if (frac < 0.10 && tier > 0) {
                    lipH = Math.max(lipH, Math.max(65, spec.baseY() - (tier - 1) * stepDrop) + 1.0);
                }
                if (ellR > 0.80) {
                    double flankT = TerrainNoise.smoother(0.80, 0.88, ellR);
                    // At ellR = 0.88 seamlessly meet smoothSkirtStart (>= tierWaterY + 1 at pool rim, smooth outside)
                    double smoothTarget = Math.max(tierWaterY + 1.0, TerrainNoise.lerp(smoothTierY + 1.0, raw, 0.38));
                    lipH = TerrainNoise.lerp(lipH, smoothTarget, flankT);
                }
                return new Sample(
                    Kind.TRAVERTINE, 1.0, lipH, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
                    MAT_TRAVERTINE_RIM, true, true, false, spec.salt() ^ tier
                );
            } else {
                // Wide 1-block-deep luminous mineral terrace pool
                double poolBed = tierWaterY - 1.0;
                double ventNoise = TerrainNoise.simplex(spec.salt() + 211L, along, across, 16.0);
                boolean isVent = frac > 0.26 && frac < 0.64 && ellR < 0.62 && ventNoise > 0.60;
                return new Sample(
                    Kind.TRAVERTINE, 1.0, poolBed, tierWaterY, true, NO_OVERHANG, NO_OVERHANG,
                    isVent ? MAT_TRAVERTINE_VENT : MAT_TRAVERTINE_POOL, true, true, true, spec.salt() ^ tier
                );
            }
        }

        // Broad, gentle travertine-to-desert/slope apron (ellR in [0.88..1.38]) with zero staircase artifacts
        double skirt = 1.0 - TerrainNoise.smoother(0.88, 1.38, ellR);
        double smoothEdgeH = TerrainNoise.lerp(smoothTierY + 1.0, raw, 0.38);
        // Protect right next to ellR = 0.88 against dipping below adjacent tierWaterY + 1
        double rimGuard = 1.0 - TerrainNoise.smoother(0.88, 0.94, ellR);
        double safeEdgeH = TerrainNoise.lerp(smoothEdgeH, Math.max(tierWaterY + 1.0, smoothEdgeH), rimGuard);
        double outY = TerrainNoise.lerp(raw, safeEdgeH, skirt);

        int mat;
        if (ellR < 0.98 + 0.06 * edgeFeather) {
            mat = MAT_TRAVERTINE_RIM;
        } else if (ellR < 1.20 + 0.14 * edgeFeather) {
            mat = MAT_TRAVERTINE_EDGE;
        } else {
            mat = MAT_NONE;
        }
        return new Sample(
            Kind.TRAVERTINE, skirt, outY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            mat, true, ellR < 1.16, false, spec.salt()
        );
    }

    /**
     * Vast (~3x radius) organic Salar de Uyuni mirror basin inside {@link BiomeKind#SALT_DESERT}.
     * Replaces the old mathematical honeycomb grid with an expansive unbroken mirror water sheet punctuated by
     * irregular domain-warped Voronoi evaporite ridges, broken salt spits, pink-salt shallows, and a wide alkali shore.
     */
    private static Sample sampleSaltFlat(Spec spec, double dx, double dz, double raw) {
        double rx = spec.radiusBlocks();
        double rz = spec.auxRadiusBlocks();
        double dirX = spec.dirX();
        double dirZ = spec.dirZ();
        double u = dx * dirX + dz * dirZ;
        double v = -dx * dirZ + dz * dirX;

        // Large-scale natural playa bays & peninsulas
        double warpU = u + 44.0 * TerrainNoise.simplex(spec.salt() + 301L, u, v, 210.0)
            + 14.0 * TerrainNoise.simplex(spec.salt() + 305L, u, v, 64.0);
        double warpV = v + 44.0 * TerrainNoise.simplex(spec.salt() + 303L, u + 83.0, v - 59.0, 210.0)
            + 14.0 * TerrainNoise.simplex(spec.salt() + 307L, u - 47.0, v + 71.0, 64.0);
        double r = Math.hypot(warpU / rx, warpV / rz);
        if (r >= 1.38) {
            return Sample.NONE;
        }

        int flatY = spec.waterY();
        double shoreNoise = TerrainNoise.simplex(spec.salt() + 311L, dx, dz, 26.0) * 0.65
            + TerrainNoise.simplex(spec.salt() + 313L, dx, dz, 9.0) * 0.35;

        if (r < 0.80) {
            // Expansive unbroken mirror sheet with scattered organic salt spits & irregular broken desiccation ridges
            // (NO uniform honeycomb grid!)
            double crustZone = TerrainNoise.simplex(spec.salt() + 317L, dx, dz, 96.0)
                + 0.35 * TerrainNoise.simplex(spec.salt() + 319L, dx, dz, 34.0);
            double edgeDist = warpedVoronoiEdge(spec.salt() + 323L, dx, dz, 52.0, 12.0);
            boolean dryShoreShelf = r > 0.72 + 0.05 * shoreNoise;
            boolean saltBar = crustZone > 0.66 && r > 0.24;
            boolean brokenRidge = crustZone > 0.14 && edgeDist < 0.048 && shoreNoise > -0.18;

            if (dryShoreShelf || saltBar || brokenRidge) {
                return new Sample(
                    Kind.SALT_FLAT, 1.0, flatY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
                    MAT_SALT_RIDGE, true, true, false, spec.salt()
                );
            }
            // Thin 1-block reflective mirror water over luminous white/pink evaporite salt floor
            boolean pinkShoal = crustZone < -0.34 && shoreNoise > 0.12;
            return new Sample(
                Kind.SALT_FLAT, 1.0, flatY - 1.0, flatY, true, NO_OVERHANG, NO_OVERHANG,
                pinkShoal ? MAT_SALT_PINK : MAT_SALT_FLOOR, true, true, false, spec.salt()
            );
        }

        // Wide, gentle watertight alkali rim smoothly fading into the surrounding Salt Desert (r in [0.80..1.38])
        double riseT = TerrainNoise.smoother(0.80, 1.38, r);
        double fallT = 1.0 - TerrainNoise.smoother(0.90, 1.38, r);
        double lipY = flatY + 1.0 + 1.2 * TerrainNoise.smoother(0.80, 0.90, r);
        double outY = raw >= lipY
            ? TerrainNoise.lerp(lipY, raw, riseT)
            : TerrainNoise.lerp(raw, lipY, fallT);
        double inf = r < 0.90 ? 1.0 : fallT;
        int mat;
        if (r < 0.90 + 0.05 * shoreNoise) {
            mat = MAT_SALT_RIDGE;
        } else if (r < 1.18 + 0.14 * shoreNoise) {
            mat = MAT_SALT_EDGE;
        } else {
            mat = MAT_NONE;
        }
        return new Sample(
            Kind.SALT_FLAT, inf, outY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            mat, true, r < 1.12, false, spec.salt()
        );
    }

    /**
     * Organic Giant's Causeway basalt columns on volcanic coastlines:
     * rotated &amp; subtly domain-warped hex prisms, natural cliff-following terraced benches &amp; sea stacks,
     * and a broad volcanic scree/tuff/blackstone coastal transition (zero abrupt oval stamp on grass).
     */
    private static Sample sampleBasaltColumns(Spec spec, double dx, double dz, double raw) {
        double R = spec.radiusBlocks();
        double latR = spec.auxRadiusBlocks();
        double dirX = spec.dirX(); // points inland
        double dirZ = spec.dirZ();
        double along = dx * dirX + dz * dirZ;
        double across = -dx * dirZ + dz * dirX;

        // Irregular headland silhouette (breaks any artificial ellipse)
        double warpAlong = along + 16.0 * TerrainNoise.simplex(spec.salt() + 401L, along, across, 54.0)
            + 5.5 * TerrainNoise.simplex(spec.salt() + 403L, along, across, 19.0);
        double warpAcross = across + 16.0 * TerrainNoise.simplex(spec.salt() + 405L, along + 37.0, across - 23.0, 54.0)
            + 5.5 * TerrainNoise.simplex(spec.salt() + 407L, along - 21.0, across + 31.0, 19.0);
        double ellR = Math.hypot(warpAlong / R, warpAcross / latR);
        if (ellR >= 1.44) {
            return Sample.NONE;
        }

        double edgeNoise = TerrainNoise.simplex(spec.salt() + 419L, dx, dz, 11.0) * 0.65
            + TerrainNoise.simplex(spec.salt() + 421L, dx, dz, 4.5) * 0.35;

        // Wide volcanic scree/basalt-gravel transition ring outside the prism headland (zero hex bumps under grass!)
        if (ellR >= 1.06) {
            double apron = 1.0 - TerrainNoise.smoother(1.06, 1.44, ellR);
            int mat = ellR < 1.24 + 0.15 * edgeNoise ? MAT_BASALT_EDGE : MAT_NONE;
            if (mat == MAT_NONE) {
                return Sample.NONE;
            }
            return new Sample(
                Kind.BASALT_COLUMNS, apron * 0.25, raw, raw < 63.0 ? 63 : TerrainEngine.NO_WATER, false,
                NO_OVERHANG, NO_OVERHANG, mat, true, ellR < 1.18, false, spec.salt()
            );
        }

        // Rotate + subtly domain-warp the hex lattice so prisms look like fractured volcanic cooling joints, not a CAD grid
        double rot = TerrainNoise.unit(TerrainNoise.mix(spec.salt() + 409L)) * (Math.PI / 3.0);
        double cosR = Math.cos(rot);
        double sinR = Math.sin(rot);
        double rxLocal = dx * cosR - dz * sinR + 0.85 * TerrainNoise.simplex(spec.salt() + 411L, dx, dz, 28.0);
        double rzLocal = dx * sinR + dz * cosR + 0.85 * TerrainNoise.simplex(spec.salt() + 413L, dx + 29.0, dz - 17.0, 28.0);

        double hexSize = 2.95;
        double qf = (SQRT3 / 3.0 * rxLocal - (1.0 / 3.0) * rzLocal) / hexSize;
        double rf = ((2.0 / 3.0) * rzLocal) / hexSize;
        double sf = -qf - rf;
        long rq = Math.round(qf);
        long rr = Math.round(rf);
        long rs = Math.round(sf);
        double dq = Math.abs(rq - qf);
        double dr = Math.abs(rr - rf);
        double ds = Math.abs(rs - sf);
        if (dq > dr && dq > ds) {
            rq = -rr - rs;
        } else if (dr > ds) {
            rr = -rq - rs;
        }

        // Unrotate hex center back to local world offsets for coherent per-column terrace height
        double hrx = hexSize * (SQRT3 * rq + (SQRT3 * 0.5) * rr);
        double hrz = hexSize * (1.5 * rr);
        double hx = hrx * cosR + hrz * sinR;
        double hz = -hrx * sinR + hrz * cosR;
        double hAlong = hx * dirX + hz * dirZ;
        double hAcross = -hx * dirZ + hz * dirX;
        double hWarpAlong = hAlong + 16.0 * TerrainNoise.simplex(spec.salt() + 401L, hAlong, hAcross, 54.0)
            + 5.5 * TerrainNoise.simplex(spec.salt() + 403L, hAlong, hAcross, 19.0);
        double hWarpAcross = hAcross + 16.0 * TerrainNoise.simplex(spec.salt() + 405L, hAlong + 37.0, hAcross - 23.0, 54.0)
            + 5.5 * TerrainNoise.simplex(spec.salt() + 407L, hAlong - 21.0, hAcross + 31.0, 19.0);
        double hEll = Math.hypot(hWarpAlong / R, hWarpAcross / latR);

        long hSalt = TerrainNoise.hash(spec.salt() ^ 0x484558L, (int) rq, (int) rr);

        // Coherent geological basalt benches (3-4 tiered terraces + offshore sea-stack clusters, not uniform white noise!)
        double benchNoise = TerrainNoise.simplex(spec.salt() + 427L, hx, hz, 26.0);
        double clusterNoise = TerrainNoise.simplex(spec.salt() + 431L, hx, hz, 12.0);
        double inlandProg = TerrainNoise.clamp((hAlong / R + 0.82) / 1.64, 0.0, 1.0);

        // Follow coastal relief smoothly per hex center while sculpting stepped organ-pipe terraces
        // (never depend on per-block 'raw' inside colH so every individual hex prism keeps a crisp flat top!)
        double cliffAnchor = TerrainNoise.lerp(59.0, spec.baseY() + 2.0, Math.pow(inlandProg, 1.22));
        double terraceStep = Math.floor((benchNoise * 0.5 + 0.5) * 3.6) * 2.5 - 3.5;
        double localStep = (TerrainNoise.unit(TerrainNoise.mix(hSalt + 3L)) - 0.5) * (2.0 + 3.2 * inlandProg);
        // Occasional dramatic offshore sea-stack basalt clusters jutting out of surf
        double seaStack = (inlandProg < 0.38 && clusterNoise > 0.44) ? (clusterNoise - 0.44) * 14.0 : 0.0;
        // Narrow natural fractures between column groups
        double fracture = Math.abs(TerrainNoise.simplex(spec.salt() + 433L, hx, hz, 19.0)) < 0.065 ? -3.0 : 0.0;

        double colH = Math.floor((cliffAnchor + terraceStep + localStep + seaStack + fracture) * 0.5) * 2.0
            + (TerrainNoise.unit(TerrainNoise.mix(hSalt + 7L)) < 0.45 ? 0.0 : 1.0);

        // Smooth transition from crisp hex columns (effEll < 0.76) -> volcanic scree/tuff slope (0.76..1.06)
        // Taking max(hEll, ellR) guarantees colStrength reaches 0.0 continuously right at ellR == 1.06 (zero step jump!)
        double effEll = Math.max(hEll, ellR);
        double colStrength = 1.0 - TerrainNoise.smoother(0.76, 1.06, effEll);
        double outY = colStrength >= 0.98 ? colH : TerrainNoise.lerp(raw, colH, colStrength);
        boolean wet = outY < 63.0;
        int mat;
        if (colStrength > 0.34 + 0.14 * edgeNoise) {
            mat = outY <= 65.5 ? MAT_BASALT_WET : MAT_BASALT_COL;
        } else {
            mat = MAT_BASALT_EDGE;
        }

        return new Sample(
            Kind.BASALT_COLUMNS, Math.max(colStrength, 0.25), outY, wet ? 63 : TerrainEngine.NO_WATER, false,
            NO_OVERHANG, NO_OVERHANG, mat, true, colStrength > 0.15, false, hSalt
        );
    }

    /**
     * Domain-warped Voronoi edge distance ({@code (F2 - F1) * 0.5}) for natural irregular salt desiccation polygons
     * instead of artificial regular honeycombs.
     */
    private static double warpedVoronoiEdge(long seed, double x, double z, double cellSize, double warpAmp) {
        double wx = x + warpAmp * TerrainNoise.simplex(seed + 11L, x, z, cellSize * 1.4)
            + (warpAmp * 0.35) * TerrainNoise.simplex(seed + 13L, x, z, cellSize * 0.45);
        double wz = z + warpAmp * TerrainNoise.simplex(seed + 17L, x + 53.0, z - 37.0, cellSize * 1.4)
            + (warpAmp * 0.35) * TerrainNoise.simplex(seed + 19L, x - 29.0, z + 41.0, cellSize * 0.45);
        double px = wx / cellSize;
        double pz = wz / cellSize;
        int gx = (int) Math.floor(px);
        int gz = (int) Math.floor(pz);
        double d1 = Double.POSITIVE_INFINITY;
        double d2 = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = gx + dx;
                int cz = gz + dz;
                long h = TerrainNoise.hash(seed, cx, cz);
                double fx = cx + 0.15 + 0.70 * ((h & 255L) / 255.0);
                double fz = cz + 0.15 + 0.70 * (((h >>> 8) & 255L) / 255.0);
                double d = Math.hypot(px - fx, pz - fz);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                } else if (d < d2) {
                    d2 = d;
                }
            }
        }
        return (d2 - d1) * 0.5;
    }
}
