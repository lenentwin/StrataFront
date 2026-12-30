package dev.stratafront.terrain;

/**
 * Deterministic multi-scale ecotone scattering for biome and surface transitions.
 *
 * <p>Minecraft stores biome IDs in 4x4x4 quart cells, while surface blocks and ground cover
 * are placed per 1x1 block. Both {@link #resolveSurfaceBiome} (4x4 biome IDs) and
 * {@link #resolveSurfaceRegion} (1x1 blocks/flora) share the same macro/mid domain warp so
 * biome tinting, surface blocks, and vegetation interpenetrate along organic peninsulas and
 * scattered pockets instead of cutting along a single threshold curve.</p>
 */
public final class BiomeTransitions {
    private static final long SEED_MACRO_X = 0x51A7E29B4C6D1F03L;
    private static final long SEED_MACRO_Z = 0x7E4B91C23F8A6D15L;
    private static final long SEED_MID_X = 0x2F9C63E481B5A709L;
    private static final long SEED_MID_Z = 0x6C14D8F29A3E5B71L;
    private static final long SEED_FINE_X = 0x19B7E42C6D8035AFL;
    private static final long SEED_FINE_Z = 0x4A2F861D9E5C73B1L;
    private static final long SEED_HASH_X = 0x3D61A8C5F2E4907BL;
    private static final long SEED_HASH_Z = 0x8F23C7A14B6E951DL;

    private static final double MACRO_SCALE = 128.0;
    private static final double MACRO_AMP = 22.0;
    private static final double MID_SCALE = 38.0;
    private static final double MID_AMP = 15.0;
    private static final double QUART_FINE_SCALE = 12.0;
    private static final double QUART_FINE_AMP = 10.0;
    private static final double QUART_JITTER_AMP = 6.0;
    private static final double BLOCK_FINE_SCALE = 7.0;
    private static final double BLOCK_FINE_AMP = 6.0;
    private static final double BLOCK_JITTER_AMP = 4.0;

    private static final int MAX_LAND_HEIGHT_DIFF = 28;
    private static final int MAX_SURFACE_HEIGHT_DIFF = 24;
    private static final double MAX_OCEAN_TEMP_DIFF = 0.45;
    private static final ThreadLocal<Boolean> SURFACE_BLEND_SUPPRESSED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private BiomeTransitions() {
    }

    public static void setSurfaceBlendSuppressed(boolean suppressed) {
        SURFACE_BLEND_SUPPRESSED.set(suppressed ? Boolean.TRUE : Boolean.FALSE);
    }

    public static boolean isSurfaceBlendSuppressed() {
        return SURFACE_BLEND_SUPPRESSED.get();
    }

    /**
     * Resolves a surface biome ID with organic multi-scale ecotone scattering around biome borders.
     * Rivers, lakes, waterfalls, coasts, underground columns, and signature geo-biomes stay pinned.
     */
    public static BiomeKind resolveSurfaceBiome(TerrainEngine engine, long seed, int x, int z, TerrainEngine.Column exact) {
        BiomeKind exactBiome = engine.surfaceBiome(x, z, exact);
        if (TerrainEngine.isHorizonFastMode()) {
            return exactBiome;
        }
        TerrainSettings settings = engine.settings();
        if (settings.isLegacyAlgorithmVersion()
            || (!settings.regionalBiomesEnabled() && !settings.regionalIdentityEnabled() && !settings.oceanReworkEnabled())) {
            return exactBiome;
        }
        if (exact.river() || exact.lake() || exact.waterfall() || exact.coastalDrop() > 0.0 || exact.underground().present()) {
            return exactBiome;
        }
        if (settings.isV4OrLater()) {
            // Keep active wonders, geothermal springs/geysers, and pink brine lagoon rims pinned, while allowing
            // the surrounding Yellowstone plateau & Salt Desert borders to blend organically like all other biomes!
            if (engine.wonderAt(x, z).influence() >= 0.45) {
                return exactBiome;
            }
            if (exactBiome == BiomeKind.YELLOWSTONE_BASIN && engine.yellowstoneAt(x, z, exact).present()) {
                return exactBiome;
            }
            if (TerrainEngine.canHostSaltLagoonRim(exact) && engine.saltDesertLakeAt(x, z, exact).present()) {
                return exactBiome;
            }
        }

        boolean exactSea = MarineHabitat.openSea(exact);
        if (!exactSea && (exact.height() <= exact.waterLevel() || isProtectedLandBiome(exactBiome))) {
            return exactBiome;
        }
        if (exactSea && !isMarineBiome(exactBiome)) {
            return exactBiome;
        }

        int sx = x + quartOffsetX(seed, x, z);
        int sz = z + quartOffsetZ(seed, x, z);
        if (sx == x && sz == z) {
            return exactBiome;
        }

        TerrainEngine.Column candidate = engine.sample(sx, sz);
        BiomeKind candidateBiome = engine.surfaceBiome(sx, sz, candidate);
        if (candidateBiome == exactBiome) {
            return exactBiome;
        }

        return canBlend(engine, sx, sz, exact, exactBiome, exactSea, candidate, candidateBiome) ? candidateBiome : exactBiome;
    }

    /**
     * Resolves a 1x1-block {@link RegionalHabitat.Region} sharing the macro/mid warp of
     * {@link #resolveSurfaceBiome} plus fine single-block dithering so surface blocks and flora
     * fade organically across regional boundaries.
     */
    public static RegionalHabitat.Region resolveSurfaceRegion(
        TerrainEngine engine, long seed, int x, int z, TerrainEngine.Column exact
    ) {
        TerrainSettings settings = engine.settings();
        if (TerrainEngine.isHorizonFastMode()
            || SURFACE_BLEND_SUPPRESSED.get()
            || settings.isLegacyAlgorithmVersion()
            || !settings.regionalIdentityEnabled()) {
            return RegionalHabitat.classify(engine, seed, x, z, exact);
        }
        if (isSurfaceRegionPinned(engine, settings, x, z, exact)) {
            return RegionalHabitat.classify(engine, seed, x, z, exact);
        }

        int sx = x + blockOffsetX(seed, x, z);
        int sz = z + blockOffsetZ(seed, x, z);
        if (sx == x && sz == z) {
            return RegionalHabitat.classify(engine, seed, x, z, exact);
        }

        TerrainEngine.Column candidate = engine.sample(sx, sz);
        if (!canBlendSurface(engine, settings, sx, sz, exact, candidate)) {
            return RegionalHabitat.classify(engine, seed, x, z, exact);
        }

        RegionalHabitat.Region candidateRegion = RegionalHabitat.classify(engine, seed, sx, sz, candidate);
        return candidateRegion;
    }

    /**
     * Universal 1x1 surface-column blending for ALL non-water, non-cliff, non-wonder land biomes (v4+).
     * Shares the exact macro/mid domain warp of {@link #resolveSurfaceBiome} and {@link #resolveSurfaceRegion}
     * so biome tints, surface blocks (salt, sand, terracotta, podzol, grass, mud, snow, ash), and regional
     * ground cover interpenetrate seamlessly along organic peninsulas instead of cutting on a 1-block contour.
     *
     * <p>Returns {@code exact} unchanged (zero allocations) for legacy/v1-v3, horizon-fast LODs, water/rivers/lakes,
     * active geothermal springs/salt lagoons/natural wonders, and uniform biome interiors.</p>
     */
    public static TerrainEngine.Column resolveSurfaceColumn(
        TerrainEngine engine, long seed, int x, int z, TerrainEngine.Column exact
    ) {
        TerrainSettings settings = engine.settings();
        if (!settings.isV4OrLater() || TerrainEngine.isHorizonFastMode() || SURFACE_BLEND_SUPPRESSED.get()) {
            return exact;
        }
        if (exact.river()
            || exact.lake()
            || exact.waterfall()
            || exact.height() <= exact.waterLevel()
            || exact.coastalDrop() > 0.0
            || exact.underground().present()) {
            return exact;
        }
        BiomeKind exactBiome = exact.biome();
        if (isMarineBiome(exactBiome) || isHardSurfacePinnedBiome(engine, x, z, exactBiome)) {
            return exact;
        }
        // Keep active wonders, geothermal pools/geysers, and pink salt lagoons physically anchored
        if (engine.wonderAt(x, z).influence() >= 0.45) {
            return exact;
        }
        if (exactBiome == BiomeKind.YELLOWSTONE_BASIN && engine.yellowstoneAt(x, z, exact).present()) {
            return exact;
        }
        if (TerrainEngine.canHostSaltLagoonRim(exact) && engine.saltDesertLakeAt(x, z, exact).present()) {
            return exact;
        }

        int sx = x + blockOffsetX(seed, x, z);
        int sz = z + blockOffsetZ(seed, x, z);
        if (sx == x && sz == z) {
            return exact;
        }

        TerrainEngine.Column candidate = engine.sample(sx, sz);
        BiomeKind candidateBiome = candidate.biome();
        if (candidateBiome == exactBiome) {
            return exact;
        }
        if (!canBlendSurfaceColumn(engine, sx, sz, exact, exactBiome, candidate, candidateBiome)) {
            return exact;
        }
        return exact.withSurfaceDonor(candidate);
    }

    private static boolean canBlendSurfaceColumn(
        TerrainEngine engine,
        int candidateX,
        int candidateZ,
        TerrainEngine.Column exact,
        BiomeKind exactBiome,
        TerrainEngine.Column candidate,
        BiomeKind candidateBiome
    ) {
        if (candidate.river()
            || candidate.lake()
            || candidate.waterfall()
            || candidate.height() <= candidate.waterLevel()
            || candidate.coastalDrop() > 0.0
            || candidate.underground().present()
            || MarineHabitat.openSea(candidate)
            || isMarineBiome(candidateBiome)
            || isHardSurfacePinnedBiome(engine, candidateX, candidateZ, candidateBiome)) {
            return false;
        }
        if (engine.wonderAt(candidateX, candidateZ).influence() >= 0.45) {
            return false;
        }
        if (candidateBiome == BiomeKind.YELLOWSTONE_BASIN && engine.yellowstoneAt(candidateX, candidateZ, candidate).present()) {
            return false;
        }
        if (TerrainEngine.canHostSaltLagoonRim(candidate) && engine.saltDesertLakeAt(candidateX, candidateZ, candidate).present()) {
            return false;
        }
        if (Math.abs(exact.height() - candidate.height()) > MAX_SURFACE_HEIGHT_DIFF) {
            return false;
        }
        if ((exact.slope() > 0.65 && candidate.slope() < 0.28) || (candidate.slope() > 0.65 && exact.slope() < 0.28)) {
            return false;
        }
        return !isUnphysicalHotColdPair(exactBiome, candidateBiome);
    }

    private static boolean isHardSurfacePinnedBiome(TerrainEngine engine, int x, int z, BiomeKind b) {
        return switch (b) {
            case BEACH, STONY_SHORE, RIVER, FROZEN_RIVER,
                 TSINGY_SPIRES, WHITE_CLIFFS, SEA_CLIFFS, BRYCE_HOODOOS -> true;
            // Allow the outer volcanic ash fringe (influence 0.30..0.48) to dissolve naturally into neighboring biomes
            case VOLCANIC_CALDERA -> engine.volcanoInfluenceAt(x, z) > 0.48;
            default -> false;
        };
    }

    static boolean canBlend(
        TerrainEngine engine,
        int candidateX,
        int candidateZ,
        TerrainEngine.Column exact,
        BiomeKind exactBiome,
        boolean exactSea,
        TerrainEngine.Column candidate,
        BiomeKind candidateBiome
    ) {
        if (candidate.river() || candidate.lake() || candidate.waterfall() || candidate.underground().present()) {
            return false;
        }
        if (engine != null && engine.settings().isV4OrLater()) {
            if (engine.wonderAt(candidateX, candidateZ).influence() >= 0.45) {
                return false;
            }
            if (candidateBiome == BiomeKind.YELLOWSTONE_BASIN && engine.yellowstoneAt(candidateX, candidateZ, candidate).present()) {
                return false;
            }
            if (TerrainEngine.canHostSaltLagoonRim(candidate) && engine.saltDesertLakeAt(candidateX, candidateZ, candidate).present()) {
                return false;
            }
        }

        if (exactSea) {
            return MarineHabitat.openSea(candidate)
                && isMarineBiome(candidateBiome)
                && Math.abs(exact.temperature() - candidate.temperature()) <= MAX_OCEAN_TEMP_DIFF;
        }

        if (candidate.height() <= candidate.waterLevel()
            || candidate.coastalDrop() > 0.0
            || MarineHabitat.openSea(candidate)
            || isMarineBiome(candidateBiome)
            || isProtectedLandBiome(candidateBiome)) {
            return false;
        }

        if (Math.abs(exact.height() - candidate.height()) > MAX_LAND_HEIGHT_DIFF) {
            return false;
        }
        if ((exact.slope() > 0.65 && candidate.slope() < 0.28) || (candidate.slope() > 0.65 && exact.slope() < 0.28)) {
            return false;
        }
        return !isUnphysicalHotColdPair(exactBiome, candidateBiome);
    }

    private static boolean canBlendSurface(
        TerrainEngine engine,
        TerrainSettings settings,
        int candidateX,
        int candidateZ,
        TerrainEngine.Column exact,
        TerrainEngine.Column candidate
    ) {
        if (isSurfaceRegionPinned(engine, settings, candidateX, candidateZ, candidate)) {
            return false;
        }
        if (Math.abs(exact.height() - candidate.height()) > MAX_SURFACE_HEIGHT_DIFF) {
            return false;
        }
        if ((exact.slope() > 0.65 && candidate.slope() < 0.28) || (candidate.slope() > 0.65 && exact.slope() < 0.28)) {
            return false;
        }
        return !isUnphysicalHotColdPair(exact.biome(), candidate.biome());
    }

    private static boolean isSurfaceRegionPinned(
        TerrainEngine engine, TerrainSettings settings, int x, int z, TerrainEngine.Column col
    ) {
        if (col.river()
            || col.lake()
            || col.waterfall()
            || col.height() <= col.waterLevel()
            || col.height() <= 68
            || col.riverInfluence() > 0.19
            || col.lakeInfluence() > 0.21
            || col.lakeShoreline() > 0.24
            || col.coastalDrop() > 0.0
            || col.underground().present()
            || MarineHabitat.openSea(col)) {
            return true;
        }
        BiomeKind biome = col.biome();
        if (isProtectedLandBiome(biome) || isMarineBiome(biome) || isRegionallyPinnedBiome(biome, col)) {
            return true;
        }
        if (settings.isV4OrLater()) {
            if (engine.wonderAt(x, z).influence() >= 0.45) {
                return true;
            }
            if (biome == BiomeKind.YELLOWSTONE_BASIN && engine.yellowstoneAt(x, z, col).present()) {
                return true;
            }
            if (TerrainEngine.canHostSaltLagoonRim(col) && engine.saltDesertLakeAt(x, z, col).present()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRegionallyPinnedBiome(BiomeKind b, TerrainEngine.Column col) {
        return switch (b) {
            case SHIELD, ALPINE_VALLEY, ALPINE_CRAGS, SWAMP, MANGROVE_SWAMP,
                 DESERT_OASIS, SALT_DESERT -> true;
            case YELLOWSTONE_BASIN -> col.ecotone() <= 0.45;
            default -> false;
        };
    }

    private static int quartOffsetX(long seed, int x, int z) {
        double macro = TerrainNoise.simplex(seed ^ SEED_MACRO_X, x, z, MACRO_SCALE) * MACRO_AMP;
        double mid = TerrainNoise.simplex(seed ^ SEED_MID_X, x, z, MID_SCALE) * MID_AMP;
        double fine = TerrainNoise.simplex(seed ^ SEED_FINE_X, x, z, QUART_FINE_SCALE) * QUART_FINE_AMP;
        double jitter = (TerrainNoise.unit(TerrainNoise.hash(seed ^ SEED_HASH_X, x >> 2, z >> 2)) - 0.5) * 2.0 * QUART_JITTER_AMP;
        return (int)Math.round(macro + mid + fine + jitter);
    }

    private static int quartOffsetZ(long seed, int x, int z) {
        double macro = TerrainNoise.simplex(seed ^ SEED_MACRO_Z, x, z, MACRO_SCALE) * MACRO_AMP;
        double mid = TerrainNoise.simplex(seed ^ SEED_MID_Z, x, z, MID_SCALE) * MID_AMP;
        double fine = TerrainNoise.simplex(seed ^ SEED_FINE_Z, x, z, QUART_FINE_SCALE) * QUART_FINE_AMP;
        double jitter = (TerrainNoise.unit(TerrainNoise.hash(seed ^ SEED_HASH_Z, x >> 2, z >> 2)) - 0.5) * 2.0 * QUART_JITTER_AMP;
        return (int)Math.round(macro + mid + fine + jitter);
    }

    private static int blockOffsetX(long seed, int x, int z) {
        double macro = TerrainNoise.simplex(seed ^ SEED_MACRO_X, x, z, MACRO_SCALE) * MACRO_AMP;
        double mid = TerrainNoise.simplex(seed ^ SEED_MID_X, x, z, MID_SCALE) * MID_AMP;
        double fine = TerrainNoise.simplex(seed ^ SEED_FINE_X, x, z, BLOCK_FINE_SCALE) * BLOCK_FINE_AMP;
        double jitter = (TerrainNoise.unit(TerrainNoise.hash(seed ^ SEED_HASH_X, x, z)) - 0.5) * 2.0 * BLOCK_JITTER_AMP;
        return (int)Math.round(macro + mid + fine + jitter);
    }

    private static int blockOffsetZ(long seed, int x, int z) {
        double macro = TerrainNoise.simplex(seed ^ SEED_MACRO_Z, x, z, MACRO_SCALE) * MACRO_AMP;
        double mid = TerrainNoise.simplex(seed ^ SEED_MID_Z, x, z, MID_SCALE) * MID_AMP;
        double fine = TerrainNoise.simplex(seed ^ SEED_FINE_Z, x, z, BLOCK_FINE_SCALE) * BLOCK_FINE_AMP;
        double jitter = (TerrainNoise.unit(TerrainNoise.hash(seed ^ SEED_HASH_Z, x, z)) - 0.5) * 2.0 * BLOCK_JITTER_AMP;
        return (int)Math.round(macro + mid + fine + jitter);
    }

    private static boolean isProtectedLandBiome(BiomeKind b) {
        return switch (b) {
            case BEACH, STONY_SHORE, RIVER, FROZEN_RIVER,
                 VOLCANIC_CALDERA, TSINGY_SPIRES,
                 WHITE_CLIFFS, SEA_CLIFFS, BRYCE_HOODOOS -> true;
            default -> false;
        };
    }

    private static boolean isMarineBiome(BiomeKind b) {
        return switch (b) {
            case OCEAN, DEEP_OCEAN, FROZEN_OCEAN, COLD_OCEAN, DEEP_COLD_OCEAN,
                 CORAL_ATOLL, BARRIER_REEF, ABYSSAL_OCEAN, VOLCANIC_OCEAN -> true;
            default -> false;
        };
    }

    private static boolean isUnphysicalHotColdPair(BiomeKind a, BiomeKind b) {
        boolean aHot = a == BiomeKind.DESERT || a == BiomeKind.SALT_DESERT || a == BiomeKind.BADLANDS || a == BiomeKind.WOODED_BADLANDS;
        boolean bHot = b == BiomeKind.DESERT || b == BiomeKind.SALT_DESERT || b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS;
        boolean aSnow = a == BiomeKind.SNOWY_PLAINS || a == BiomeKind.SNOWY_TAIGA || a == BiomeKind.FROZEN_PEAKS || a == BiomeKind.TUNDRA || a == BiomeKind.ALPINE_CRAGS;
        boolean bSnow = b == BiomeKind.SNOWY_PLAINS || b == BiomeKind.SNOWY_TAIGA || b == BiomeKind.FROZEN_PEAKS || b == BiomeKind.TUNDRA || b == BiomeKind.ALPINE_CRAGS;
        return (aHot && bSnow) || (bHot && aSnow);
    }
}
