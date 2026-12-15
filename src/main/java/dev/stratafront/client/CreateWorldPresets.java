package dev.stratafront.client;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.world.StrataGenerator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.WorldLoader;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;

/**
 * Default StrataFront world selection and direct 6-preset quick chooser on CreateWorldScreen
 * (without entering the Customize / Atlas screen).
 */
public final class CreateWorldPresets {
    /** The 6 ready-made presets shown directly alongside the default StrataFront base preset. */
    public static final List<AtlasPreset> QUICK_PRESETS = List.of(
        AtlasPreset.CHILL,
        AtlasPreset.SMALL_WORLD,
        AtlasPreset.EXTENDED,
        AtlasPreset.GIGAPHILIA,
        AtlasPreset.EXTREME_HILLS,
        AtlasPreset.INFINITE_PLAINS
    );

    public static final int GAME_TAB_BUTTON_WIDTH = 210;
    public static final int GAME_TAB_BUTTON_HEIGHT = 20;
    public static final int WORLD_TAB_WIDTH = 310;
    public static final int GRID_COLUMNS = 3;
    public static final int GRID_ROWS = 2;
    public static final int GRID_COL_SPACING = 5;
    public static final int GRID_ROW_SPACING = 4;
    public static final int GRID_BUTTON_WIDTH = 100;
    public static final int GRID_BUTTON_HEIGHT = 20;

    private CreateWorldPresets() {}

    /**
     * Creates initial WorldGenSettings using StrataFront ({@code stratafront_wgo:overworld})
     * when present in active datapack registries, falling back safely to vanilla otherwise.
     */
    public static WorldGenSettings defaultWorldGenSettings(
        WorldLoader.DataLoadContext dataLoadContext,
        Function<WorldLoader.DataLoadContext, WorldGenSettings> fallback
    ) {
        Optional<Holder.Reference<WorldPreset>> strataPreset = dataLoadContext.datapackWorldRegistries()
            .lookup(Registries.WORLD_PRESET)
            .flatMap(lookup -> lookup.get(Stratafront.PRESET));
        if (strataPreset.isPresent()) {
            return new WorldGenSettings(
                WorldOptions.defaultWithRandomSeed(),
                strataPreset.get().value().createWorldDimensions()
            );
        }
        return fallback.apply(dataLoadContext);
    }

    public static boolean isStrataWorld(WorldCreationUiState uiState) {
        return uiState != null
            && uiState.getSettings() != null
            && uiState.getSettings().selectedDimensions().overworld() instanceof StrataGenerator;
    }

    public static AtlasPreset detectCurrentPreset(WorldCreationUiState uiState) {
        if (!isStrataWorld(uiState)) return null;
        WorldDimensions dimensions = uiState.getSettings().selectedDimensions();
        StrataGenerator generator = (StrataGenerator) dimensions.overworld();
        Optional<AtlasHeightTier> tier = dimensions.get(LevelStem.OVERWORLD)
            .flatMap(stem -> stem.type().unwrapKey())
            .flatMap(key -> AtlasHeightTier.fromDimensionId(key.identifier()));
        if (tier.isEmpty()) return null;
        return detectPreset(generator.settings(), tier.get());
    }

    static AtlasPreset detectPreset(TerrainSettings settings, AtlasHeightTier tier) {
        return AtlasScreen.detectPreset(settings, tier);
    }

    /** Clicking an already-selected quick preset returns cleanly to the default StrataFront base preset. */
    static AtlasPreset toggleQuickPreset(AtlasPreset current, AtlasPreset clicked) {
        return current == clicked ? AtlasPreset.STRATAFRONT : clicked;
    }

    /** Cycles through StrataFront (base) and all 6 ready-made presets; Shift+click reverses direction. */
    static AtlasPreset cyclePreset(AtlasPreset current, boolean reverse) {
        AtlasPreset[] all = AtlasPreset.values();
        if (current == null) {
            return reverse ? all[all.length - 1] : AtlasPreset.STRATAFRONT;
        }
        return all[Math.floorMod(current.ordinal() + (reverse ? -1 : 1), all.length)];
    }

    /** Exact outer pixel width of the 3x2 WorldTab quick-preset grid (matches 310px WorldTab width). */
    static int gridWidth() {
        return GRID_COLUMNS * GRID_BUTTON_WIDTH + (GRID_COLUMNS - 1) * GRID_COL_SPACING;
    }

    /** Exact outer pixel height of the 3x2 WorldTab quick-preset grid. */
    static int gridHeight() {
        return GRID_ROWS * GRID_BUTTON_HEIGHT + (GRID_ROWS - 1) * GRID_ROW_SPACING;
    }

    public static void applyPreset(WorldCreationUiState uiState, AtlasPreset preset) {
        if (uiState == null || preset == null || !isStrataWorld(uiState)) return;
        uiState.updateDimensions((registries, dimensions) -> {
            LevelStem previous = dimensions.get(LevelStem.OVERWORLD).orElse(null);
            if (previous == null || !(previous.generator() instanceof StrataGenerator generator)) {
                return dimensions;
            }
            ResourceKey<DimensionType> dimKey = ResourceKey.create(
                Registries.DIMENSION_TYPE, Stratafront.id(preset.heightTier().dimensionPath()));
            Holder<DimensionType> type = registries.lookup(Registries.DIMENSION_TYPE)
                .flatMap(lookup -> lookup.get(dimKey))
                .map(holder -> (Holder<DimensionType>) holder)
                .orElse(previous.type());
            TerrainSettings settings = preset.settings();
            StrataGenerator next = generator.withSettings(settings);
            AtlasScreen.recordAppliedEffects(next, new AtlasLivingEffects(settings, true));
            return new WorldDimensions(WorldDimensions.withOverworld(dimensions.dimensions(), type, next));
        });
    }

    /**
     * Compact 210x20 preset cycler placed on CreateWorldScreen's first (Game) tab so players can
     * switch between base StrataFront and all 6 ready-made presets without leaving the tab.
     */
    public static Button createGameTabPresetButton(WorldCreationUiState uiState) {
        Button button = Button.builder(Component.empty(), ignored -> {
            boolean reverse = Minecraft.getInstance().hasShiftDown();
            AtlasPreset next = cyclePreset(detectCurrentPreset(uiState), reverse);
            applyPreset(uiState, next);
        }).bounds(0, 0, GAME_TAB_BUTTON_WIDTH, GAME_TAB_BUTTON_HEIGHT).build();

        Runnable refresh = () -> {
            boolean strata = isStrataWorld(uiState);
            AtlasPreset current = strata ? detectCurrentPreset(uiState) : null;
            button.active = strata;
            button.setMessage(gameTabLabel(strata, current));
            button.setTooltip(Tooltip.create(gameTabTooltip(strata, current)));
        };
        refresh.run();
        uiState.addListener(ignored -> refresh.run());
        return button;
    }

    /**
     * Pixel-aligned 3x2 grid (310x44) of the 6 ready-made presets placed directly beneath
     * World Type / Customize on CreateWorldScreen's World tab.
     */
    public static GridLayout createWorldTabPresetGrid(WorldCreationUiState uiState) {
        GridLayout grid = new GridLayout();
        grid.columnSpacing(GRID_COL_SPACING).rowSpacing(GRID_ROW_SPACING);
        GridLayout.RowHelper row = grid.createRowHelper(GRID_COLUMNS);

        record Slot(AtlasPreset preset, Button button) {}
        List<Slot> slots = new ArrayList<>(QUICK_PRESETS.size());

        for (AtlasPreset preset : QUICK_PRESETS) {
            Button btn = Button.builder(Component.empty(), ignored -> {
                AtlasPreset current = detectCurrentPreset(uiState);
                applyPreset(uiState, toggleQuickPreset(current, preset));
            }).bounds(0, 0, GRID_BUTTON_WIDTH, GRID_BUTTON_HEIGHT).build();
            row.addChild(btn);
            slots.add(new Slot(preset, btn));
        }

        Runnable refresh = () -> {
            boolean strata = isStrataWorld(uiState);
            AtlasPreset current = strata ? detectCurrentPreset(uiState) : null;
            for (Slot slot : slots) {
                boolean selected = strata && current == slot.preset();
                slot.button().active = strata;
                slot.button().setMessage(quickButtonLabel(slot.preset(), strata, selected));
                slot.button().setTooltip(Tooltip.create(quickButtonTooltip(slot.preset(), strata, selected)));
            }
        };
        refresh.run();
        uiState.addListener(ignored -> refresh.run());
        return grid;
    }

    static Component gameTabLabel(boolean strata, AtlasPreset current) {
        if (!strata) {
            return Component.translatable("stratafront_wgo.create_world.preset_button",
                Component.translatable("stratafront_wgo.create_world.preset_off"));
        }
        Component value;
        if (current == null) {
            value = Component.translatable("stratafront_wgo.create_world.preset_custom");
        } else if (current == AtlasPreset.STRATAFRONT) {
            value = Component.translatable("stratafront_wgo.create_world.preset_default");
        } else if (current.hasHeavyWarning()) {
            value = Component.literal("⚠ ").append(Component.translatable(current.titleKey()))
                .withStyle(ChatFormatting.GOLD);
        } else {
            value = Component.translatable(current.titleKey());
        }
        return Component.translatable("stratafront_wgo.create_world.preset_button", value);
    }

    static Component gameTabTooltip(boolean strata, AtlasPreset current) {
        if (!strata) {
            return Component.translatable("stratafront_wgo.create_world.preset_only_stratafront");
        }
        MutableComponent tip = current != null
            ? Component.translatable(current.descriptionKey()).copy()
            : Component.translatable("stratafront_wgo.create_world.preset_custom.desc").copy();
        return tip.append(Component.literal("\n\n"))
            .append(Component.translatable("stratafront_wgo.create_world.preset_cycle_hint")
                .withStyle(ChatFormatting.GRAY));
    }

    static Component quickButtonLabel(AtlasPreset preset, boolean strata, boolean selected) {
        Component title = Component.translatable(preset.titleKey());
        if (!strata) {
            return preset.hasHeavyWarning() ? Component.literal("⚠ ").append(title) : title;
        }
        if (selected) {
            return Component.literal("✓ ").append(title).withStyle(ChatFormatting.GREEN);
        }
        if (preset.hasHeavyWarning()) {
            return Component.literal("⚠ ").append(title).withStyle(ChatFormatting.GOLD);
        }
        return title;
    }

    static Component quickButtonTooltip(AtlasPreset preset, boolean strata, boolean selected) {
        if (!strata) {
            return Component.translatable("stratafront_wgo.create_world.preset_only_stratafront");
        }
        MutableComponent tip = Component.translatable(preset.descriptionKey()).copy();
        if (selected) {
            tip.append(Component.literal("\n\n"))
                .append(Component.translatable("stratafront_wgo.create_world.preset_click_reset")
                    .withStyle(ChatFormatting.GREEN));
        }
        return tip;
    }
}
