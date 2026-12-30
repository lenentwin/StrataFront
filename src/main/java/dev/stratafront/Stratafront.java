package dev.stratafront;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.compat.CompatDiagnostics;
import dev.stratafront.net.RegionalAtmospherePayloads;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.trees.WoodParts;
import dev.stratafront.wetland.WetlandBlocks;
import dev.stratafront.world.DrySurfaceSurvey;
import dev.stratafront.world.RegionalPlants;
import dev.stratafront.world.StrataBiomeSource;
import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.StrataLocateCommand;
import dev.stratafront.world.StrataOreBlocks;
import dev.stratafront.world.StrataSpecialBlocks;
import dev.stratafront.world.TreeStudioGenerator;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Stratafront implements ModInitializer {
    public static final String ID = "stratafront_wgo";
    public static final Logger LOGGER = LoggerFactory.getLogger("stratafront_wgo");
    public static final ResourceKey<WorldPreset> PRESET = ResourceKey.create(Registries.WORLD_PRESET, id("overworld"));
    public static final ResourceKey<WorldPreset> TREE_STUDIO = ResourceKey.create(Registries.WORLD_PRESET, id("tree_studio"));

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("stratafront_wgo", path);
    }

    public void onInitialize() {
        WetlandBlocks.initialize();
        ClutterBlocks.initialize();
        StrataOreBlocks.initialize();
        StrataSpecialBlocks.initialize();
        WoodParts.initialize();
        RegionalPlants.initialize();
        Registry.register(BuiltInRegistries.BIOME_SOURCE, id("climate"), StrataBiomeSource.CODEC);
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("terrain"), StrataGenerator.CODEC);
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("tree_studio"), TreeStudioGenerator.CODEC);
        TreeStudioGenerator.registerCommands();
        StrataLocateCommand.register();
        RegionalAtmospherePayloads.register();
        ServerChunkEvents.CHUNK_GENERATE.register(DrySurfaceSurvey::place);
        ServerChunkEvents.CHUNK_GENERATE.register(RegionalPlants::validateNewChunk);
        TerrainEngine.setPressureCleanupHook(hard -> {
            dev.stratafront.trees.ForestDecorator.clearCaches();
            dev.stratafront.trees.RegionalTrees.clearCaches();
            dev.stratafront.trees.WindBrokenTreeDecorator.clearCaches();
            if (hard) {
                dev.stratafront.world.HighlandTerraceDecorator.clearCaches();
                dev.stratafront.world.RiverBridgeDecorator.clearCaches();
                dev.stratafront.world.CoastalCliffDecorator.clearCaches();
                dev.stratafront.world.MarineKarst.clearCaches();
                dev.stratafront.world.MicrogeomorphologyDecorator.clearCaches();
            }
        });
        int[] tickCounter = new int[1];
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (++tickCounter[0] >= 200) {
                tickCounter[0] = 0;
                TerrainEngine.maintainAllCaches();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            tickCounter[0] = 0;
            TerrainEngine.clearAllCaches();
            dev.stratafront.trees.ForestDecorator.clearCaches();
            dev.stratafront.trees.RegionalTrees.clearCaches();
            dev.stratafront.trees.WindBrokenTreeDecorator.clearCaches();
            dev.stratafront.world.HighlandTerraceDecorator.clearCaches();
            dev.stratafront.world.RiverBridgeDecorator.clearCaches();
            dev.stratafront.world.CoastalCliffDecorator.clearCaches();
            dev.stratafront.world.MarineKarst.clearCaches();
            dev.stratafront.world.MicrogeomorphologyDecorator.clearCaches();
        });
        CompatDiagnostics.logStartupDiagnostics();
        if (CompatDiagnostics.isModLoaded("distanthorizons")) {
            initOptionalCompat("dev.stratafront.compat.dh.StrataDhCompat");
        }

        if (CompatDiagnostics.isModLoaded("voxyseedgen") && CompatDiagnostics.isModLoaded("voxy")) {
            initOptionalCompat("dev.stratafront.compat.voxy.StrataVoxyBridge");
        }

        if (CompatDiagnostics.isModLoaded("sgvulkanite")) {
            initOptionalCompat("dev.stratafront.compat.sgvk.StrataSgvkCompat");
        }

        LOGGER.info("Registered StrataFront: WorldGen Overhaul generator");
    }

    private static void initOptionalCompat(String className) {
        try {
            Class.forName(className).getMethod("initialize").invoke(null);
        } catch (Throwable t) {
            LOGGER.error("[StrataFront Compat] Failed to initialize optional bridge {}", className, t);
        }
    }
}
