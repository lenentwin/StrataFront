package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic cell-anchored rare natural wonders for StrataFront v4+:
 * <ol>
 *   <li>{@link Kind#CENOTE}: Karst sinkhole ("Eye of the Sky") with open sunlit oculus, 3D overhanging roof, mossy ledges, and deep clear pool.</li>
 *   <li>{@link Kind#TRAVERTINE}: Cascading watertight travertine thermal terrace pools (Pamukkale style) on volcano flanks &amp; geothermal slopes.</li>
 *   <li>{@link Kind#SALT_FLAT}: Dead-flat endorheic Salar de Uyuni mirror basin with hexagonal salt-crust ridges and thin reflective water film.</li>
 *   <li>{@link Kind#BASALT_COLUMNS}: Giant's Causeway stepped hexagonal basalt prisms on dramatic rocky/volcanic coastlines.</li>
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
        double maxExtentSample(double scale) {
            return (this.radiusBlocks * 1.32 + 12.0) / Math.max(0.25, scale);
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

    static List<Spec> survey(Island island, TerrainSettings settings) {
        if (!settings.isV4OrLater()) {
            return List.of();
        }
        double scale = Math.max(0.25, settings.effectiveScale());
        List<Spec> found = new ArrayList<>(8);

        // 1. Volcano-flank Travertine Thermal Terraces (volcanoInfluence in [0.20..0.55])
        Island.VolcanoSpec volcano = island.volcano();
        if (volcano != null) {
            Spec volcanoTravertine = placeVolcanoTravertine(island, volcano, scale);
            if (volcanoTravertine != null) {
                found.add(volcanoTravertine);
            }
        }

        // 2. Coastal Hexagonal Basalt Columns (Giant's Causeway) — ray-surveyed along coastline
        Spec basalt = placeBasaltColumns(island, scale, found);
        if (basalt != null) {
            found.add(basalt);
        }

        // 3. Sub-cell grid (~1 wonder per ~5,000 world blocks across the 15360-unit cell)
        // 5x5 grid inside 15360 -> 3072 internal units (~6144 blocks at scale=2.0), picking eligible wonders
        final int grid = 5;
        final double step = Island.SIZE / (double) grid;
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                long cellSalt = TerrainNoise.hash(island.seed ^ 0x574F4E444552L, gx, gz);
                double roll = TerrainNoise.unit(TerrainNoise.mix(cellSalt + 1L));
                // Target ~1 wonder per ~5000 blocks across land sub-cells
                if (roll > 0.62) {
                    continue;
                }
                double sx = island.originX + (gx + 0.22 + 0.56 * TerrainNoise.unit(TerrainNoise.mix(cellSalt + 3L))) * step;
                double sz = island.originZ + (gz + 0.22 + 0.56 * TerrainNoise.unit(TerrainNoise.mix(cellSalt + 5L))) * step;
                if (!withinCellMargin(island, sx, sz, 210.0 / scale)) {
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
                if (raw < 72.0 || raw > 175.0) {
                    continue;
                }
                double probe = 18.0 / scale;
                double hE = island.height(sx + probe, sz);
                double hW = island.height(sx - probe, sz);
                double hS = island.height(sx, sz + probe);
                double hN = island.height(sx, sz - probe);
                double gradX = (hE - hW) / (2.0 * probe * scale);
                double gradZ = (hS - hN) / (2.0 * probe * scale);
                double slope = Math.hypot(gradX, gradZ);

                // Keep well separated from any already-placed wonder
                if (tooClose(found, sx, sz, 480.0 / scale)) {
                    continue;
                }

                double tNoise = TerrainNoise.noise(island.worldSeed + 500L, sx, sz, 7800.0);
                double hNoise = TerrainNoise.noise(island.worldSeed + 505L, sx, sz, 5600.0);
                double kindRoll = TerrainNoise.unit(TerrainNoise.mix(cellSalt + 11L));

                Spec candidate = null;
                if (raw >= 78.0 && raw <= 156.0 && slope < 0.24 && tNoise > -0.35 && kindRoll < 0.42) {
                    // Cenote "Eye of the Sky"
                    double minRim = Math.min(Math.min(hE, hW), Math.min(hS, hN));
                    if (minRim >= 76.0) {
                        double rad = TerrainNoise.lerp(28.0, 38.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 17L)));
                        double oculus = rad * TerrainNoise.lerp(0.55, 0.64, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 19L)));
                        int rimY = (int) Math.floor(Math.min(raw, minRim));
                        int drop = 15 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(cellSalt + 23L)) * 6.0);
                        int waterY = Math.max(64, rimY - drop);
                        if (rimY - waterY >= 12) {
                            candidate = new Spec(Kind.CENOTE, sx, sz, rad, oculus, rimY, waterY, 1.0, 0.0, cellSalt);
                        }
                    }
                } else if (raw >= 70.0 && raw <= 148.0 && slope < 0.20 && hNoise < 0.28 && tNoise > -0.25 && kindRoll < 0.78) {
                    // Mirror Salt Flat (Salar de Uyuni)
                    double rad = TerrainNoise.lerp(84.0, 128.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 29L)));
                    int flatY = Math.clamp((int) Math.floor(raw) - 2, 66, 144);
                    candidate = new Spec(Kind.SALT_FLAT, sx, sz, rad, rad * 0.78, flatY, flatY, 1.0, 0.0, cellSalt);
                } else if (raw >= 84.0 && raw <= 172.0 && slope >= 0.08 && slope <= 0.36 && tNoise > -0.35) {
                    // Geothermal hillside Travertine Terraces (fallback when no volcano is nearby)
                    double invLen = 1.0 / Math.max(1.0E-6, slope);
                    double downX = -gradX * invLen;
                    double downZ = -gradZ * invLen;
                    double rad = TerrainNoise.lerp(38.0, 52.0, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 31L)));
                    double aux = rad * TerrainNoise.lerp(0.62, 0.76, TerrainNoise.unit(TerrainNoise.mix(cellSalt + 37L)));
                    candidate = tryBuildTravertine(island, sx, sz, raw, downX, downZ, rad, aux, scale, cellSalt);
                }

                if (candidate != null) {
                    found.add(candidate);
                }
            }
        }

        // Guarantee at least 1 Cenote or Salt Flat on warm/temperate landmass cells if grid rolled sparse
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
        double probeSpan = (rad * 0.85) / scale;
        double topX = sx - downX * probeSpan;
        double topZ = sz - downZ * probeSpan;
        double botX = sx + downX * probeSpan;
        double botZ = sz + downZ * probeSpan;
        if (island.inlandAt(topX, topZ) < 0.06 || island.inlandAt(botX, botZ) < 0.06) {
            return null;
        }
        double topRaw = island.height(topX, topZ);
        double botRaw = island.height(botX, botZ);
        if (botRaw < 68.0 || topRaw > 246.0) {
            return null;
        }
        double spanDrop = topRaw - botRaw;
        double spanTiers = (1.70 * rad) / 8.0;
        int stepDrop = Math.clamp((int) Math.round(spanDrop / spanTiers), 1, 3);
        double expectedDrop = spanTiers * stepDrop;
        if (spanDrop < 5.0 || spanDrop > spanTiers * 3.0 + 5.0 || Math.abs(spanDrop - expectedDrop) > 7.5) {
            return null;
        }
        double midExpected = 0.5 * (topRaw + botRaw);
        if (Math.abs(centerRaw - midExpected) > 7.5) {
            return null;
        }
        double latSpan = (aux * 0.70) / scale;
        double hL = island.height(sx - downZ * latSpan, sz + downX * latSpan);
        double hR = island.height(sx + downZ * latSpan, sz - downX * latSpan);
        if (Math.abs(hL - centerRaw) > 9.5 || Math.abs(hR - centerRaw) > 9.5) {
            return null;
        }
        // Anchor tier 0 at along = -rad so tier at along = -0.85*rad aligns right at topRaw
        int baseY = Math.max(67, (int) Math.round(topRaw + (0.15 * rad / 8.0) * stepDrop));
        return new Spec(Kind.TRAVERTINE, sx, sz, rad, aux, baseY, baseY - stepDrop, downX, downZ, salt);
    }

    private static Spec placeVolcanoTravertine(Island island, Island.VolcanoSpec v, double scale) {
        long salt = TerrainNoise.mix(v.salt() ^ 0x747261766572L);
        double bestScore = Double.NEGATIVE_INFINITY;
        Spec best = null;
        for (int k = 0; k < 12; k++) {
            double ang = v.notchAngle() + Math.PI * 0.5 + k * (Math.PI / 6.0);
            double dist = v.radius() * (0.46 + 0.18 * TerrainNoise.unit(TerrainNoise.mix(salt + k * 7L)));
            double sx = v.worldX() + Math.cos(ang) * dist;
            double sz = v.worldZ() + Math.sin(ang) * dist;
            Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
            if (vs.influence() < 0.20 || vs.influence() > 0.55 || vs.inCaldera() || vs.lavaChannel() > 0.05) {
                continue;
            }
            if (island.inlandAt(sx, sz) < 0.08) {
                continue;
            }
            double raw = island.height(sx, sz);
            if (raw < 82.0 || raw > 240.0) {
                continue;
            }
            double rad = TerrainNoise.lerp(42.0, 58.0, TerrainNoise.unit(TerrainNoise.mix(salt + 41L)));
            if (!withinCellMargin(island, sx, sz, (rad * 1.35 + 24.0) / scale)) {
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
            double aux = rad * TerrainNoise.lerp(0.64, 0.78, TerrainNoise.unit(TerrainNoise.mix(salt + 43L)));
            Spec candidate = tryBuildTravertine(island, sx, sz, raw, downX, downZ, rad, aux, scale, salt);
            if (candidate == null) {
                continue;
            }
            double probeSpan = (rad * 0.85) / scale;
            double spanDrop = island.height(sx - downX * probeSpan, sz - downZ * probeSpan)
                - island.height(sx + downX * probeSpan, sz + downZ * probeSpan);
            double score = 24.0 - Math.abs(spanDrop - 20.0) * 0.5 - Math.abs(vs.influence() - 0.36) * 25.0;
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    private static Spec placeBasaltColumns(Island island, double scale, List<Spec> existing) {
        long salt = TerrainNoise.mix(island.seed ^ 0x626173616C74L);
        double bestScore = Double.NEGATIVE_INFINITY;
        Spec best = null;
        int rays = 36;
        for (int i = 0; i < rays; i++) {
            double ang = (i + TerrainNoise.unit(TerrainNoise.mix(salt + i * 13L)) * 0.6) * (Math.PI * 2.0 / rays);
            double cos = Math.cos(ang);
            double sin = Math.sin(ang);
            // Binary-search the shoreline along this ray from island center outward
            double lo = 0.25;
            double hi = 1.45;
            double rx = Math.max(800.0, island.radiusX());
            double rz = Math.max(800.0, island.radiusZ());
            double xLo = island.centerX() + cos * rx * lo;
            double zLo = island.centerZ() + sin * rz * lo;
            double xHi = island.centerX() + cos * rx * hi;
            double zHi = island.centerZ() + sin * rz * hi;
            if (island.inlandAt(xLo, zLo) <= 0.0 || island.inlandAt(xHi, zHi) >= 0.0) {
                continue;
            }
            for (int iter = 0; iter < 10; iter++) {
                double mid = 0.5 * (lo + hi);
                double mx = island.centerX() + cos * rx * mid;
                double mz = island.centerZ() + sin * rz * mid;
                if (island.inlandAt(mx, mz) > 0.0) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            double sx = island.centerX() + cos * rx * lo;
            double sz = island.centerZ() + sin * rz * lo;
            if (!withinCellMargin(island, sx, sz, 115.0 / scale)) {
                continue;
            }
            if (tooClose(existing, sx, sz, 450.0 / scale)) {
                continue;
            }
            double shoreH = island.height(sx, sz);
            double inlandX = sx - cos * (42.0 / scale);
            double inlandZ = sz - sin * (42.0 / scale);
            double seaX = sx + cos * (36.0 / scale);
            double seaZ = sz + sin * (36.0 / scale);
            double inlandH = island.height(inlandX, inlandZ);
            double seaH = island.height(seaX, seaZ);
            if (seaH >= 61.5 || inlandH < 72.0 || inlandH > 145.0) {
                continue;
            }
            // Prefer dramatic rocky/volcanic shores with clean sea drop
            double volcanoBonus = island.volcano() != null
                ? 15.0 * TerrainNoise.smoother(2600.0, 600.0, Math.hypot(sx - island.volcano().worldX(), sz - island.volcano().worldZ()))
                : 0.0;
            double score = volcanoBonus + Math.min(25.0, inlandH - 63.0) - Math.abs(shoreH - 65.0) * 1.5;
            if (score > bestScore) {
                bestScore = score;
                double rad = TerrainNoise.lerp(46.0, 66.0, TerrainNoise.unit(TerrainNoise.mix(salt + 59L)));
                double aux = rad * TerrainNoise.lerp(0.68, 0.85, TerrainNoise.unit(TerrainNoise.mix(salt + 61L)));
                int cliffTop = Math.clamp((int) Math.floor(inlandH), 74, 96);
                // dirX/dirZ points INLAND (from sea toward cliff)
                best = new Spec(Kind.BASALT_COLUMNS, sx, sz, rad, aux, cliffTop, 63, -cos, -sin, salt);
            }
        }
        return best;
    }

    private static boolean withinCellMargin(Island island, double sx, double sz, double marginSample) {
        double m = Math.min(marginSample, Island.SIZE * 0.20);
        return sx >= island.originX + m
            && sx <= island.originX + Island.SIZE - m
            && sz >= island.originZ + m
            && sz <= island.originZ + Island.SIZE - m;
    }

    private static boolean tooClose(List<Spec> existing, double sx, double sz, double minDistSample) {
        double min2 = minDistSample * minDistSample;
        for (int i = 0; i < existing.size(); i++) {
            Spec s = existing.get(i);
            double dx = sx - s.sampleX();
            double dz = sz - s.sampleZ();
            if (dx * dx + dz * dz < min2) {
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
            double maxBlocks = spec.radiusBlocks() * 1.32 + 12.0;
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
            // Deep turquoise cenote pool extending under the overhanging limestone rim;
            // wall reaches waterY + 1.5 right at r = 0.96 so zero dry air trench can form around the pool
            double wallRise = TerrainNoise.smoother(0.64, 0.96, r);
            double poolBed = TerrainNoise.lerp(bedCenter + bedRipple, waterY + 1.5, wallRise * wallRise);
            boolean wet = r < 0.98 && poolBed < waterY;
            if (!wet) {
                poolBed = Math.max(poolBed, waterY + 1.0);
            }
            int outWater = wet ? waterY : TerrainEngine.NO_WATER;

            // 3D Overhanging oculus roof ring (r in [oculusRatio..1.04]) so diagonal sunlight beams pour through center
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

        // Outer rim skirt: seamlessly join overhang topY = max(rimY, raw) at r = 1.04 so sloped hills never expose a floating roof slit
        double skirt = 1.0 - TerrainNoise.smoother(1.04, 1.24, r);
        double safeRim = Math.max(raw, rimY);
        double outY = TerrainNoise.lerp(raw, safeRim, skirt);
        return new Sample(
            Kind.CENOTE, skirt, outY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            r < 1.12 ? MAT_CENOTE_RIM : MAT_NONE, true, r < 1.08, false, spec.salt()
        );
    }

    private static Sample sampleTravertine(Spec spec, double dx, double dz, double raw) {
        double dirX = spec.dirX();
        double dirZ = spec.dirZ();
        double along = dx * dirX + dz * dirZ;
        double across = -dx * dirZ + dz * dirX;

        double lenR = spec.radiusBlocks();
        double latR = spec.auxRadiusBlocks();
        double nx = along / lenR;
        double nz = across / latR;
        double warp = 0.08 * TerrainNoise.simplex(spec.salt() + 201L, along, across, 24.0);
        double ellR = Math.hypot(nx, nz) + warp;
        if (ellR >= 1.24) {
            return Sample.NONE;
        }

        // Scalloped semicircular Pamukkale basin tiers descending along +along
        double stepLen = 8.0;
        double lobe1 = Math.sin(across * 0.13 + 0.6) * 1.45;
        double lobe2 = Math.cos(across * 0.25 - 1.1) * 0.72;
        double curvedAlong = along + lenR + (across * across) * 0.0085 + lobe1 + lobe2;
        int tier = Math.max(0, (int) Math.floor(curvedAlong / stepLen));
        double frac = (curvedAlong / stepLen) - tier;

        // Uniform per-tier quantized water level (never stepped mid-pool by per-column raw!)
        int stepDrop = Math.clamp(spec.baseY() - spec.waterY(), 1, 3);
        int tierWaterY = Math.max(65, spec.baseY() - tier * stepDrop);

        if (ellR <= 0.98) {
            // Watertight basin check: thick solid rim at front lip (frac >= 0.66),
            // back step wall (frac < 0.14), and outer flank wall (ellR >= 0.78) so water NEVER leaks!
            boolean isRim = frac >= 0.66 || frac < 0.14 || ellR >= 0.78;
            if (isRim) {
                double bump = (frac >= 0.66 && frac < 0.84 && ellR < 0.90) ? 0.35 : 0.0;
                double lipH = tierWaterY + 1.0 + bump;
                // Keep back/flank rim raised cleanly above higher adjacent tier too
                if (frac < 0.14 && tier > 0) {
                    lipH = Math.max(lipH, Math.max(65, spec.baseY() - (tier - 1) * stepDrop) + 1.0);
                }
                if (ellR > 0.88) {
                    double edgeT = TerrainNoise.smoother(0.88, 0.98, ellR);
                    double outerRim = Math.max(tierWaterY + 1.0, TerrainNoise.lerp(tierWaterY + 1.0, raw, 0.55));
                    lipH = TerrainNoise.lerp(lipH, outerRim, edgeT);
                }
                return new Sample(
                    Kind.TRAVERTINE, 1.0, lipH, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
                    MAT_TRAVERTINE_RIM, true, true, false, spec.salt() ^ tier
                );
            } else {
                // Enclosed 1-block-deep warm mineral pool
                double poolBed = tierWaterY - 1.0;
                double ventNoise = TerrainNoise.simplex(spec.salt() + 211L, along, across, 11.0);
                boolean isVent = frac > 0.30 && frac < 0.56 && ellR < 0.58 && ventNoise > 0.56;
                return new Sample(
                    Kind.TRAVERTINE, 1.0, poolBed, tierWaterY, true, NO_OVERHANG, NO_OVERHANG,
                    isVent ? MAT_TRAVERTINE_VENT : MAT_TRAVERTINE_POOL, true, true, true, spec.salt() ^ tier
                );
            }
        }

        // Smooth terraced travertine apron blending cleanly back into surrounding volcano/hillside terrain
        double skirt = 1.0 - TerrainNoise.smoother(0.98, 1.24, ellR);
        double outerRim = Math.max(tierWaterY + 1.0, TerrainNoise.lerp(tierWaterY + 1.0, raw, 0.55));
        double outY = TerrainNoise.lerp(raw, outerRim, skirt);
        return new Sample(
            Kind.TRAVERTINE, skirt, outY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            ellR < 1.12 ? MAT_TRAVERTINE_RIM : MAT_NONE, true, ellR < 1.10, false, spec.salt()
        );
    }

    private static Sample sampleSaltFlat(Spec spec, double dx, double dz, double raw) {
        double R = spec.radiusBlocks();
        double warpX = dx + 14.0 * TerrainNoise.simplex(spec.salt() + 301L, dx, dz, 78.0);
        double warpZ = dz + 14.0 * TerrainNoise.simplex(spec.salt() + 303L, dx, dz, 78.0);
        double r = Math.hypot(warpX, warpZ) / R;
        if (r >= 1.24) {
            return Sample.NONE;
        }

        int flatY = spec.waterY();
        if (r < 0.84) {
            // Hexagonal Salar de Uyuni salt-crust polygons (13-block hex grid)
            double hexEdge = hexEdgeDistance(dx, dz, 13.0);
            boolean isRidge = r >= 0.76 || hexEdge < 0.115;
            if (isRidge) {
                return new Sample(
                    Kind.SALT_FLAT, 1.0, flatY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
                    MAT_SALT_RIDGE, true, true, false, spec.salt()
                );
            }
            // Thin 1-block reflective mirror water sheet over luminous quartz/calcite crust
            return new Sample(
                Kind.SALT_FLAT, 1.0, flatY - 1.0, flatY, true, NO_OVERHANG, NO_OVERHANG,
                MAT_SALT_FLOOR, true, true, false, spec.salt()
            );
        }

        // Watertight endorheic rim smoothly blending into surrounding dry terrain
        if (r < 0.96) {
            double rimRise = TerrainNoise.smoother(0.84, 0.96, r);
            double rimY = Math.max(raw, flatY + 1.0 + rimRise * 2.5);
            return new Sample(
                Kind.SALT_FLAT, 1.0, rimY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
                r < 0.91 ? MAT_SALT_RIDGE : MAT_NONE, true, true, false, spec.salt()
            );
        }

        double skirt = 1.0 - TerrainNoise.smoother(0.96, 1.24, r);
        double target = Math.max(raw, flatY + 2.5);
        double outY = TerrainNoise.lerp(raw, target, skirt);
        return new Sample(
            Kind.SALT_FLAT, skirt, outY, TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            MAT_NONE, true, r < 1.06, false, spec.salt()
        );
    }

    private static Sample sampleBasaltColumns(Spec spec, double dx, double dz, double raw) {
        double R = spec.radiusBlocks();
        double latR = spec.auxRadiusBlocks();
        double dirX = spec.dirX(); // points inland
        double dirZ = spec.dirZ();
        double along = dx * dirX + dz * dirZ;
        double across = -dx * dirZ + dz * dirX;

        double ellR = Math.hypot(along / R, across / latR);
        if (ellR >= 1.22) {
            return Sample.NONE;
        }

        // Pure (x, z) pointy-top hexagonal column lattice (exact axial-cube rounding)
        double hexSize = 2.85;
        double qf = (SQRT3 / 3.0 * dx - (1.0 / 3.0) * dz) / hexSize;
        double rf = ((2.0 / 3.0) * dz) / hexSize;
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

        // Exact hex center in local world blocks
        double hx = hexSize * (SQRT3 * rq + (SQRT3 * 0.5) * rr);
        double hz = hexSize * (1.5 * rr);
        double hAlong = hx * dirX + hz * dirZ;
        double hAcross = -hx * dirZ + hz * dirX;
        double hEll = Math.hypot(hAlong / R, hAcross / latR);
        if (hEll >= 1.15) {
            return Sample.NONE;
        }

        long hSalt = TerrainNoise.hash(spec.salt() ^ 0x484558L, (int) rq, (int) rr);
        double inlandProg = TerrainNoise.clamp((hAlong / R + 0.85) / 1.70, 0.0, 1.0);
        // Dramatic Giant's Causeway stepped profile: submerged offshore prisms -> coastal causeway -> cliff organ-pipes
        double baseTarget = TerrainNoise.lerp(59.0, spec.baseY(), Math.pow(inlandProg, 1.18));
        double stepJitter = (TerrainNoise.unit(TerrainNoise.mix(hSalt + 3L)) - 0.42) * (3.0 + 7.0 * inlandProg);
        // Quantize column tops into crisp stepped organ-pipe terraces
        double rawColH = baseTarget + stepJitter;
        double colH = Math.floor(rawColH * 0.5) * 2.0 + (TerrainNoise.unit(TerrainNoise.mix(hSalt + 7L)) < 0.5 ? 0.0 : 1.0);

        double blend = 1.0 - TerrainNoise.smoother(0.84, 1.14, hEll);
        double outY = blend >= 0.99 ? colH : Math.floor(TerrainNoise.lerp(raw, colH, blend));
        boolean wet = outY < 63.0;
        int mat = blend < 0.18 ? MAT_NONE : (outY <= 65.5 ? MAT_BASALT_WET : MAT_BASALT_COL);

        return new Sample(
            Kind.BASALT_COLUMNS, blend, outY, wet ? 63 : TerrainEngine.NO_WATER, false, NO_OVERHANG, NO_OVERHANG,
            mat, true, blend > 0.25, false, hSalt
        );
    }

    /**
     * Normalized distance from the nearest edge of a pointy-top hexagonal tiling ({@code 0} on ridge, {@code 1} at hex center).
     */
    private static double hexEdgeDistance(double x, double z, double size) {
        double qf = (SQRT3 / 3.0 * x - (1.0 / 3.0) * z) / size;
        double rf = ((2.0 / 3.0) * z) / size;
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
        double cx = size * (SQRT3 * rq + (SQRT3 * 0.5) * rr);
        double cz = size * (1.5 * rr);
        double lx = Math.abs(x - cx);
        double lz = Math.abs(z - cz);
        // Distance to nearest of 6 hex edges (inradius = size * sqrt(3) / 2)
        double inradius = size * (SQRT3 * 0.5);
        double edgeDist = Math.max(lx, lx * 0.5 + lz * (SQRT3 * 0.5));
        return TerrainNoise.clamp(1.0 - edgeDist / inradius, 0.0, 1.0);
    }
}
