package dev.stratafront;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.world.DrySurfaceSurvey;
import dev.stratafront.world.StrataBiomeSource;
import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.StrataLocateCommand;
import dev.stratafront.world.StrataOreBlocks;
import dev.stratafront.world.StructureStudioGenerator;
import dev.stratafront.world.TreeStudioGenerator;
import dev.stratafront.wetland.WetlandBlocks;
import dev.stratafront.trees.WoodParts;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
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
    public static final Logger LOGGER = LoggerFactory.getLogger(ID);
    public static final ResourceKey<WorldPreset> PRESET =
        ResourceKey.create(Registries.WORLD_PRESET, id("overworld"));
    public static final ResourceKey<WorldPreset> TREE_STUDIO =
        ResourceKey.create(Registries.WORLD_PRESET, id("tree_studio"));
    public static final ResourceKey<WorldPreset> STRUCTURE_STUDIO =
        ResourceKey.create(Registries.WORLD_PRESET, id("structure_studio"));

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }

    @Override
    public void onInitialize() {
        WetlandBlocks.initialize();
        ClutterBlocks.initialize();
        StrataOreBlocks.initialize();
        WoodParts.initialize();
        Registry.register(BuiltInRegistries.BIOME_SOURCE, id("climate"), StrataBiomeSource.CODEC);
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("terrain"), StrataGenerator.CODEC);
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("tree_studio"), TreeStudioGenerator.CODEC);
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("structure_studio"), StructureStudioGenerator.CODEC);
        TreeStudioGenerator.registerCommands();
        StructureStudioGenerator.registerCommands();
        StrataLocateCommand.register();
        ServerChunkEvents.CHUNK_GENERATE.register(DrySurfaceSurvey::place);
        LOGGER.info("Registered StrataFront: WorldGen Overhaul generator");
    }
}
