package dev.stratafront.compat;

import dev.stratafront.Stratafront;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/**
 * Non-intrusive startup diagnostics for proven third-party compatibility conflicts.
 * Never mutates third-party JARs, never disables user mods programmatically, and
 * never logs world seeds or personal filesystem paths.
 */
public final class CompatDiagnostics {
    private static final String MOD_DH = "distanthorizons";
    private static final String MOD_WARPGEN = "warpgen";
    private static final String MOD_VOXY = "voxy";
    private static final String MOD_VOXY_SEEDGEN = "voxyseedgen";
    private static final String MOD_SGVK = "sgvulkanite";

    private CompatDiagnostics() {}

    public static void logStartupDiagnostics() {
        FabricLoader loader = FabricLoader.getInstance();
        Optional<String> dh = modVersion(loader, MOD_DH);
        Optional<String> warpgen = modVersion(loader, MOD_WARPGEN);
        Optional<String> voxy = modVersion(loader, MOD_VOXY);
        Optional<String> voxySeedGen = modVersion(loader, MOD_VOXY_SEEDGEN);
        Optional<String> sgvk = modVersion(loader, MOD_SGVK);

        if (dh.isPresent() && warpgen.isPresent()) {
            Stratafront.LOGGER.warn(
                "[StrataFront Compat] Detected Distant Horizons {} together with WarpGen {}. "
                    + "WarpGen's WorldGenRegionMixin overwrites WorldGenRegion.getChunk/getBlockState/getFluidState "
                    + "and bypasses DH's DhLitWorldGenRegion, causing StaticCache2D.get -> null NPEs during DH "
                    + "FEATURES chunk generation (reproducible even on vanilla worlds without StrataFront). "
                    + "Recommended profile: disable/remove WarpGen when using Distant Horizons FEATURES mode, "
                    + "or use Distant Horizons SURFACE_ONLY mode (powered by StrataFront's surface adapter).",
                dh.get(), warpgen.get()
            );
        }

        if (dh.isPresent()) {
            Stratafront.LOGGER.info(
                "[StrataFront Compat] Distant Horizons {} detected; optional StrataFront surface adapter active "
                    + "for SURFACE_ONLY and SURFACE_THEN_CHUNKS plans (height tiers <= 4096).",
                dh.get()
            );
        }

        if (voxySeedGen.isPresent()) {
            if (voxy.isPresent()) {
                Stratafront.LOGGER.info(
                    "[StrataFront Compat] Voxy {} + Voxy SeedGen {} detected; StrataFront surface bridge ready "
                        + "for StrataGenerator worlds (height bounds [-4096..4095]).",
                    voxy.get(), voxySeedGen.get()
                );
            } else {
                Stratafront.LOGGER.warn(
                    "[StrataFront Compat] Voxy SeedGen {} is loaded without Voxy; distant LOD bridge inactive.",
                    voxySeedGen.get()
                );
            }
        }

        if (sgvk.isPresent()) {
            Stratafront.LOGGER.info(
                "[StrataFront Compat] SeedGen Vulkanite {} detected; StrataFront native TerrainSource bridge ready "
                    + "(exact surface, rock strata, caves, sloped water, 3D trees, grass & regional flora, structures, regional tints).",
                sgvk.get()
            );
        }
    }

    public static boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    private static Optional<String> modVersion(FabricLoader loader, String modId) {
        return loader.getModContainer(modId)
            .map(ModContainer::getMetadata)
            .map(m -> m.getVersion().getFriendlyString());
    }
}
