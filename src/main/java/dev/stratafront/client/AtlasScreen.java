package dev.stratafront.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.StrataGenerator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;

public final class AtlasScreen extends Screen {
    private static final int PAPER = 0xffe6e2d4;
    private static final int MUTE = 0xffb0bcb2;
    private static final int ACCENT = 0xffaecb98;
    private static final int EDGE = 0xff536c68;
    private static final int PANEL = 0xff222f32;
    private static final int BACK = 0xff152326;
    private static final int MARGIN = 12;
    private static final int MAP_TOP = 103;
    private static final int MAP_DEFAULT_SPAN = 24576;
    private static final int MAX_CENTER = 29_950_000;
    private static final Identifier MAP_TEXTURE = Stratafront.id("atlas_map");
    private static final ExecutorService ATLAS_WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Stratafront atlas");
        thread.setDaemon(true);
        return thread;
    });

    private final CreateWorldScreen parent;
    private final StrataGenerator generator;
    private final long seed;
    private TerrainSettings settings;
    private AtlasHeightTier heightTier;
    private BiomeKind selected = BiomeKind.PLAINS;
    private AtlasRaster.Layer layer = AtlasRaster.Layer.BIOMES;
    private AtlasParameter.Tab tab = AtlasParameter.Tab.CLIMATE;
    private final Map<FieldKey, String> drafts = new HashMap<>();
    private final Set<FieldKey> invalid = new HashSet<>();
    private final List<FieldLabel> fields = new ArrayList<>();
    private boolean presetChooser = true;
    private boolean customPresetTab;
    private AtlasPreset selectedPreset;
    private AtlasPreset pendingWarningPreset;
    private final AtlasPresetLibrary presetLibrary = AtlasPresetLibrary.inProfile();
    private List<AtlasPresetLibrary.Entry> customPresets = List.of();
    private String presetName = "";
    private Component presetStatus = Component.empty();
    private int presetPage;
    private Button applyButton;
    private double centerX;
    private double centerZ;
    private double span = MAP_DEFAULT_SPAN;
    private int mapWidth;
    private int mapHeight;
    private int panelX;
    private int panelWidth;
    private int settingPage;
    private int settingPages;
    private boolean mapDrag;
    private boolean mapPanning;
    private double dragX;
    private double dragY;
    private volatile long revision;
    private long scheduledRevision = -1;
    private long renderAt;
    private CompletableFuture<AtlasRaster.Raster> pending;
    private AtlasRaster.Raster rendered;
    private TerrainEngine previewTerrain;
    private boolean texturePresent;
    private boolean renderError;

    public AtlasScreen(CreateWorldScreen parent, WorldCreationContext context) {
        super(label("title"));
        this.parent = parent;
        this.generator = (StrataGenerator) context.selectedDimensions().overworld();
        this.settings = generator.settings();
        this.heightTier = context.selectedDimensions().get(LevelStem.OVERWORLD)
            .flatMap(stem -> stem.type().unwrapKey())
            .map(ResourceKey::identifier)
            .filter(id -> Stratafront.id(id.getPath()).equals(id))
            .map(id -> AtlasHeightTier.fromDimensionPath(id.getPath()))
            .orElse(AtlasHeightTier.STANDARD);
        this.selectedPreset = detectPreset(this.settings, this.heightTier);
        this.seed = context.options().seed();
    }

    @Override
    protected void init() {
        fields.clear();
        if (presetChooser) {
            initPresets();
            return;
        }
        int previousWidth = mapWidth;
        int previousHeight = mapHeight;
        panelWidth = Math.clamp(width / 3 + 22, 152, 238);
        panelX = width - MARGIN - panelWidth;
        mapWidth = Math.max(70, panelX - MARGIN - 10);
        mapHeight = Math.max(55, height - MAP_TOP - 57);
        AtlasParameter.Tab[] tabs = AtlasParameter.Tab.values();
        int tabSpacing = 3;
        int perRow = (tabs.length + 1) / 2;
        int tabArea = width - MARGIN * 2 - (perRow - 1) * tabSpacing;
        for (int i = 0; i < tabs.length; i++) {
            AtlasParameter.Tab item = tabs[i];
            int col = i % perRow;
            int x = MARGIN + col * tabSpacing + col * tabArea / perRow;
            int w = (col + 1) * tabArea / perRow - col * tabArea / perRow;
            button(x, 29 + i / perRow * 22, w, label(item.key()), () -> selectTab(item)).active = item != tab;
        }
        AtlasRaster.Layer[] layers = AtlasRaster.Layer.values();
        int layerGap = 3;
        int layerArea = mapWidth - (layers.length - 1) * layerGap;
        for (int i = 0; i < layers.length; i++) {
            AtlasRaster.Layer option = layers[i];
            int lx = MARGIN + i * layerGap + i * layerArea / layers.length;
            int lw = (i + 1) * layerArea / layers.length - i * layerArea / layers.length;
            button(lx, 74, lw, label(layerKey(option)), () -> {
                layer = option;
                requestMap();
                rebuildWidgets();
            }).active = option != layer;
        }

        int half = (panelWidth - 4) / 2;
        button(panelX, 74, half, label("presets"), () -> {
            presetChooser = true;
            presetPage = 0;
            presetStatus = Component.empty();
            if (customPresetTab) readPresets();
            rebuildWidgets();
        });
        button(panelX + half + 4, 74, panelWidth - half - 4,
            Component.translatable("stratafront_wgo.editor.world_height", heightTier.height()), () -> {
            heightTier = heightTier.next();
            selectedPreset = detectPreset(settings, heightTier);
            requestMap();
            rebuildWidgets();
        }).setTooltip(Tooltip.create(Component.translatable(
            heightTier.tooltipKey(), heightTier.minY(), heightTier.maxY(), heightTier.height())));

        int footer = height - 27;
        button(MARGIN, footer, Math.min(88, mapWidth / 2 - 2), label("center"), () -> {
            centerX = 0;
            centerZ = 0;
            span = MAP_DEFAULT_SPAN;
            requestMap();
        });
        int cancelWidth = Math.min(88, mapWidth / 2 - 2);
        button(MARGIN + mapWidth - cancelWidth, footer, cancelWidth, label("cancel"), this::onClose);
        button(panelX, footer, half, label("reset"), this::reset);
        applyButton = button(panelX + half + 4, footer, panelWidth - half - 4, label("apply"), this::apply);
        applyButton.active = invalid.isEmpty();

        int controlsX = panelX + 6;
        int controlsWidth = panelWidth - 12;
        boolean biome = tab == AtlasParameter.Tab.BIOMES;
        int startY = MAP_TOP + 5;
        int row = 19;
        if (biome) {
            button(controlsX, startY, 20, Component.literal("‹"), () -> browseBiome(-1)).setTooltip(Tooltip.create(label("previous_biome")));
            button(controlsX + controlsWidth - 20, startY, 20, Component.literal("›"), () -> browseBiome(1)).setTooltip(Tooltip.create(label("next_biome")));
            startY += 24;
        }
        var parameters = tab.parameters();
        int fit = Math.max(1, (footer - startY - 43) / row);
        settingPages = (parameters.size() + fit - 1) / fit;
        settingPage = Math.min(settingPage, settingPages - 1);
        for (int i = settingPage * fit; i < Math.min(parameters.size(), (settingPage + 1) * fit); i++) {
            numericField(parameters.get(i), controlsX, startY, controlsWidth, row);
            startY += row;
        }
        if (settingPages > 1) {
            button(controlsX, footer - 40, 24, Component.literal("‹"), () -> pageSettings(-1)).active = settingPage > 0;
            button(controlsX + controlsWidth - 24, footer - 40, 24, Component.literal("›"), () -> pageSettings(1))
                .active = settingPage + 1 < settingPages;
        }
        if (mapWidth != previousWidth || mapHeight != previousHeight || revision == 0) requestMap();
    }

    private void selectTab(AtlasParameter.Tab selectedTab) {
        tab = selectedTab;
        settingPage = 0;
        rebuildWidgets();
    }

    private void pageSettings(int direction) {
        int page = Math.clamp(settingPage + direction, 0, settingPages - 1);
        if (page == settingPage) return;
        settingPage = page;
        rebuildWidgets();
    }

    private void initPresets() {
        int gridWidth = Math.min(392, width - MARGIN * 2);
        int x0 = (width - gridWidth) / 2;
        if (pendingWarningPreset != null) {
            AtlasPreset warned = pendingWarningPreset;
            int panelW = Math.min(416, width - 10);
            int textW = Math.max(120, panelW - 48);
            int lineStep = font.lineHeight + 3;
            int lineCount = wrapLines(label("warning_gigaphilia_body").getString(), textW).size();
            int contentH = 30 + lineCount * lineStep + 10 + 20 + 14;
            int boxTop = Math.max(32, (height - contentH) / 2);
            int boxBot = Math.min(height - 12, boxTop + contentH);
            int btnW = Math.min(168, (gridWidth - 10) / 2);
            int btnY = Math.max(boxTop + 34, boxBot - 30);
            button(width / 2 - btnW - 5, btnY, btnW, label("warning_cancel"), () -> {
                pendingWarningPreset = null;
                rebuildWidgets();
            });
            button(width / 2 + 5, btnY, btnW, label("warning_confirm"), () -> {
                pendingWarningPreset = null;
                selectBuiltinPreset(warned);
            });
            return;
        }
        int columnWidth = (gridWidth - 8) / 2;
        button(x0, 29, columnWidth, label("preset_builtin"), () -> selectPresetTab(false)).active = customPresetTab;
        button(x0 + columnWidth + 8, 29, columnWidth, label("preset_custom"), () -> selectPresetTab(true)).active = !customPresetTab;
        int footerY = height - 31;
        int sideBtnW = Math.min(86, (gridWidth - 16) / 4);
        int customBtnW = gridWidth - sideBtnW * 2 - 12;
        button(x0, footerY, sideBtnW, label("cancel"), () -> minecraft.gui.setScreen(parent));
        button(x0 + sideBtnW + 6, footerY, customBtnW, label("open_atlas_custom"), () -> {
            presetChooser = false;
            requestMap();
            rebuildWidgets();
        }).setTooltip(Tooltip.create(label("open_atlas_custom.help")));
        applyButton = button(x0 + sideBtnW + 6 + customBtnW + 6, footerY, sideBtnW, label("apply"), this::apply);
        applyButton.active = invalid.isEmpty();
        if (!customPresetTab) {
            AtlasPreset[] presets = AtlasPreset.values();
            int reservedBottom = height >= 265 ? 104 : 44;
            int perPage = Math.max(2, (height - 57 - reservedBottom) / 23 * 2);
            if (presets.length > perPage) {
                reservedBottom = height >= 290 ? 128 : 66;
                perPage = Math.max(2, (height - 57 - reservedBottom) / 23 * 2);
            }
            int lastPage = (presets.length - 1) / perPage;
            presetPage = Math.min(presetPage, lastPage);
            for (int i = 0; i < perPage && i + presetPage * perPage < presets.length; i++) {
                AtlasPreset preset = presets[i + presetPage * perPage];
                boolean isSelected = preset == selectedPreset;
                Component presetTitle = Component.translatable(preset.titleKey());
                Component title = isSelected
                    ? Component.literal("✓ ").append(presetTitle)
                    : preset.hasHeavyWarning()
                        ? Component.literal("⚠ ").append(presetTitle)
                        : presetTitle;
                Button b = button(x0 + (i % 2) * (columnWidth + 8), 57 + (i / 2) * 23, columnWidth, title, () -> {
                    if (preset.hasHeavyWarning() && selectedPreset != preset) {
                        pendingWarningPreset = preset;
                        rebuildWidgets();
                    } else {
                        selectBuiltinPreset(preset);
                    }
                });
                b.active = !isSelected;
                b.setTooltip(Tooltip.create(Component.translatable(preset.descriptionKey())));
            }
            presetNavigation(x0, gridWidth, lastPage);
            return;
        }

        int saveWidth = Math.min(115, columnWidth);
        EditBox name = new EditBox(font, x0, 57, gridWidth - saveWidth - 8, 20, label("preset_name"));
        name.setMaxLength(AtlasPresetLibrary.MAX_NAME_LENGTH);
        name.setHint(label("preset_name"));
        name.setValue(presetName);
        addRenderableWidget(name);
        Button save = button(x0 + gridWidth - saveWidth, 57, saveWidth, label("preset_save"), this::savePreset);
        save.active = invalid.isEmpty() && AtlasPresetLibrary.validName(presetName.strip());
        if (!invalid.isEmpty()) save.setTooltip(Tooltip.create(label("invalid_number")));
        name.setResponder(value -> {
            presetName = value;
            presetStatus = Component.empty();
            save.active = invalid.isEmpty() && AtlasPresetLibrary.validName(value.strip());
        });

        int shareHalf = (gridWidth - 8) / 2;
        button(x0, 81, shareHalf, label("preset_copy_code"), this::copyShareCode);
        button(x0 + shareHalf + 8, 81, gridWidth - shareHalf - 8, label("preset_paste_code"), this::pasteShareCode);

        int perPage = Math.max(1, presetPageSize() - 1);
        int lastPage = Math.max(0, (customPresets.size() - 1) / perPage);
        presetPage = Math.min(presetPage, lastPage);
        for (int row = 0; row < perPage && row + presetPage * perPage < customPresets.size(); row++) {
            var preset = customPresets.get(row + presetPage * perPage);
            Component title = Component.literal(font.plainSubstrByWidth(preset.name(), gridWidth - 14));
            button(x0, 107 + row * 22, gridWidth, title, () -> loadPreset(preset.settings()))
                .setTooltip(Tooltip.create(Component.literal(preset.name())));
        }
        presetNavigation(x0, gridWidth, lastPage);
    }

    private void presetNavigation(int x0, int gridWidth, int lastPage) {
        if (lastPage > 0) {
            int navY = height - 55;
            button(x0, navY, 24, Component.literal("‹"), () -> pagePresets(-1)).active = presetPage > 0;
            button(x0 + gridWidth - 24, navY, 24, Component.literal("›"), () -> pagePresets(1)).active = presetPage < lastPage;
        }
    }

    private int builtinPresetLastPage() {
        AtlasPreset[] presets = AtlasPreset.values();
        int reservedBottom = height >= 265 ? 104 : 44;
        int perPage = Math.max(2, (height - 57 - reservedBottom) / 23 * 2);
        if (presets.length > perPage) {
            reservedBottom = height >= 290 ? 128 : 66;
            perPage = Math.max(2, (height - 57 - reservedBottom) / 23 * 2);
        }
        return (presets.length - 1) / perPage;
    }

    private void selectPresetTab(boolean custom) {
        customPresetTab = custom;
        presetPage = 0;
        presetStatus = Component.empty();
        if (custom) readPresets();
        rebuildWidgets();
    }

    private int presetPageSize() {
        return Math.max(1, (height - 158) / 22);
    }

    private void pagePresets(int direction) {
        presetPage += direction;
        rebuildWidgets();
    }

    private void readPresets() {
        try {
            customPresets = presetLibrary.read();
        } catch (IOException error) {
            customPresets = List.of();
            presetStatus = label("preset_read_error");
            Stratafront.LOGGER.warn("Could not read custom world presets", error);
        }
    }

    private void copyShareCode() {
        try {
            String code = AtlasPresetLibrary.encodeShareCode(settings);
            minecraft.keyboardHandler.setClipboard(code);
            presetStatus = label("preset_code_copied");
        } catch (IOException error) {
            presetStatus = label("preset_code_invalid");
        }
    }

    private void pasteShareCode() {
        try {
            String raw = minecraft.keyboardHandler.getClipboard();
            TerrainSettings decoded = AtlasPresetLibrary.decodeShareCode(raw);
            settings = decoded;
            drafts.clear();
            invalid.clear();
            selectedPreset = detectPreset(settings, heightTier);
            presetStatus = label("preset_code_loaded");
            requestMap();
            rebuildWidgets();
        } catch (IOException error) {
            presetStatus = label("preset_code_invalid");
        }
    }

    private void savePreset() {
        if (!invalid.isEmpty() || !AtlasPresetLibrary.validName(presetName.strip())) return;
        try {
            var result = presetLibrary.saveNew(presetName, settings);
            if (result.isEmpty()) {
                presetStatus = label("preset_duplicate");
                return;
            }
            customPresets = result.get();
            presetPage = (customPresets.size() - 1) / presetPageSize();
            presetName = "";
            presetStatus = label("preset_saved");
            rebuildWidgets();
        } catch (IOException | IllegalArgumentException error) {
            presetStatus = label("preset_write_error");
            Stratafront.LOGGER.warn("Could not save custom world preset", error);
        }
    }

    private void selectBuiltinPreset(AtlasPreset preset) {
        settings = preset.settings();
        heightTier = preset.heightTier();
        selectedPreset = preset;
        drafts.clear();
        invalid.clear();
        if (!presetChooser) requestMap();
        rebuildWidgets();
    }

    private void loadPreset(TerrainSettings updated) {
        settings = updated;
        selectedPreset = detectPreset(updated, heightTier);
        drafts.clear();
        invalid.clear();
        presetChooser = false;
        pendingWarningPreset = null;
        requestMap();
        rebuildWidgets();
    }

    private static AtlasPreset detectPreset(TerrainSettings current, AtlasHeightTier tier) {
        for (AtlasPreset preset : AtlasPreset.values()) {
            if (preset.heightTier() == tier && preset.settings().equals(current)) {
                return preset;
            }
        }
        return null;
    }

    private void browseBiome(int direction) {
        BiomeKind[] biomes = BiomeKind.values();
        int idx = selected.ordinal();
        for (int step = 0; step < biomes.length; step++) {
            idx = Math.floorMod(idx + direction, biomes.length);
            if (biomes[idx] != BiomeKind.DAPPLED_FOREST) {
                selected = biomes[idx];
                break;
            }
        }
        rebuildWidgets();
    }

    private void update(TerrainSettings updated) {
        if (settings.equals(updated)) return;
        settings = updated;
        selectedPreset = detectPreset(settings, heightTier);
        requestMap();
    }

    private void reset() {
        TerrainSettings defaults = TerrainSettings.defaults();
        TerrainSettings updated = settings;
        for (AtlasParameter parameter : tab.parameters()) {
            FieldKey key = fieldKey(parameter);
            drafts.remove(key);
            invalid.remove(key);
            updated = parameter.write(updated, selected, parameter.read(defaults, selected));
        }
        update(updated);
        rebuildWidgets();
    }

    private void apply() {
        if (!invalid.isEmpty()) return;
        parent.getUiState().updateDimensions((registries, dimensions) -> {
            LevelStem previous = dimensions.get(LevelStem.OVERWORLD).orElseThrow();
            ResourceKey<DimensionType> dimKey = ResourceKey.create(Registries.DIMENSION_TYPE,
                Stratafront.id(heightTier.dimensionPath()));
            Holder<DimensionType> type = registries.lookup(Registries.DIMENSION_TYPE)
                .flatMap(lookup -> lookup.get(dimKey))
                .map(holder -> (Holder<DimensionType>) holder)
                .orElse(previous.type());
            return new WorldDimensions(WorldDimensions.withOverworld(dimensions.dimensions(), type,
                generator.withSettings(settings)));
        });
        minecraft.gui.setScreen(parent);
    }

    private Button button(int x, int y, int w, Component title, Runnable action) {
        return addRenderableWidget(Button.builder(title, ignored -> action.run()).bounds(x, y, w, 20).build());
    }

    private FieldKey fieldKey(AtlasParameter parameter) {
        return new FieldKey(parameter, parameter.biomeSpecific() ? selected : null);
    }

    private void numericField(AtlasParameter parameter, int x, int y, int w, int row) {
        Component title = label(parameter.key());
        FieldKey key = fieldKey(parameter);
        int inputWidth = Math.clamp(w * 37 / 100, 54, 95);
        EditBox input = new EditBox(font, x + w - inputWidth, y, inputWidth, row - 2, title);
        input.setMaxLength(48);
        double current = parameter.read(settings, selected);
        String number = current == Math.rint(current) && Math.abs(current) < 1.0e12 ?
            Long.toString((long) current) : Double.toString(current);
        input.setValue(drafts.getOrDefault(key, number));
        String helpKey = "stratafront_wgo.editor." + parameter.key() + ".help";
        Component help = Component.translatable(helpKey);
        input.setTooltip(Tooltip.create(help.getString().equals(helpKey) ? title : help));
        input.setTextColor(invalid.contains(key) ? 0xffffa2a3 : PAPER);
        input.setResponder(value -> {
            drafts.put(key, value);
            try {
                double numeric = Double.parseDouble(value.strip().replace(',', '.'));
                if (!parameter.accepts(numeric)) throw new NumberFormatException();
                invalid.remove(key);
                input.setTextColor(PAPER);
                update(parameter.write(settings, key.biome(), numeric));
            } catch (NumberFormatException ignored) {
                invalid.add(key);
                input.setTextColor(0xffffa2a3);
            }
            applyButton.active = invalid.isEmpty();
        });
        fields.add(new FieldLabel(title, x, y + (row - font.lineHeight) / 2, w - inputWidth - 4));
        addRenderableWidget(input);
    }

    private void requestMap() {
        revision++;
        renderError = false;
        renderAt = System.nanoTime() + 140_000_000L;
    }

    @Override
    public void tick() {
        if (pending != null && pending.isDone()) {
            try {
                AtlasRaster.Raster result = pending.join();
                if (result != null && scheduledRevision == revision) install(result);
            } catch (RuntimeException error) {
                if (scheduledRevision == revision) renderError = true;
                Stratafront.LOGGER.warn("Could not render atlas preview", error);
            }
            pending = null;
        }
        if (presetChooser || mapWidth <= 0 || mapHeight <= 0) return;
        if (pending != null || scheduledRevision == revision || System.nanoTime() < renderAt) return;
        scheduledRevision = revision;
        long requested = revision;
        double pixelScale = Math.min(1.0, 360.0 / Math.max(mapWidth, mapHeight));
        AtlasRaster.View view = new AtlasRaster.View(centerX, centerZ, span,
            Math.max(1, (int) (mapWidth * pixelScale)), Math.max(1, (int) (mapHeight * pixelScale)), layer);
        WorldBounds bounds = heightTier.toWorldBounds();
        if (previewTerrain == null || !previewTerrain.settings().equals(settings) || !previewTerrain.bounds().equals(bounds)) {
            previewTerrain = new TerrainEngine(seed, settings, bounds);
        }
        TerrainEngine terrain = previewTerrain;
        pending = CompletableFuture.supplyAsync(() -> AtlasRaster.render(terrain, view, () -> revision != requested), ATLAS_WORKER);
    }

    private void install(AtlasRaster.Raster result) {
        AtlasRaster.View view = result.view();
        NativeImage pixels = new NativeImage(view.width(), view.height(), false);
        for (int y = 0; y < view.height(); y++) {
            for (int x = 0; x < view.width(); x++) {
                pixels.setPixel(x, y, result.pixels()[y * view.width() + x]);
            }
        }
        minecraft.getTextureManager().register(MAP_TEXTURE, new DynamicTexture(() -> "Stratafront Atlas", pixels));
        rendered = result;
        texturePresent = true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, BACK);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (presetChooser) {
            int w = Math.min(416, width - 10);
            int x = (width - w) / 2;
            graphics.fill(x, 6, x + w, height - 6, PANEL);
            graphics.fill(x + 12, 24, x + w - 12, 25, EDGE);
            if (pendingWarningPreset != null) {
                int textW = Math.max(120, w - 48);
                int lineStep = font.lineHeight + 3;
                List<String> lines = wrapLines(label("warning_gigaphilia_body").getString(), textW);
                int contentH = 30 + lines.size() * lineStep + 10 + 20 + 14;
                int boxTop = Math.max(32, (height - contentH) / 2);
                int boxBot = Math.min(height - 12, boxTop + contentH);
                int maxTextY = Math.max(boxTop + 34, boxBot - 36);
                graphics.fill(x + 12, boxTop, x + w - 12, boxBot, 0xff2b1c1c);
                graphics.fill(x + 12, boxTop, x + w - 12, boxTop + 2, 0xffffb74d);
                graphics.fill(x + 12, boxBot - 1, x + w - 12, boxBot, 0xff8a4b38);
                Component warnTitle = label("warning_gigaphilia_title");
                graphics.text(font, warnTitle, x + 12, 12, 0xffffb74d, false);
                drawClipped(graphics, warnTitle, x + 20, boxTop + 11, w - 40, 0xffffb74d);
                int ly = boxTop + 28;
                for (String line : lines) {
                    if (ly + font.lineHeight > maxTextY) break;
                    graphics.text(font, line, x + 24, ly, PAPER, false);
                    ly += lineStep;
                }
                super.extractRenderState(graphics, mouseX, mouseY, delta);
                return;
            }
            graphics.text(font, label("preset_picker_title"), x + 12, 12, PAPER, false);
            if (customPresetTab) {
                if (customPresets.isEmpty()) graphics.text(font, label("preset_empty"), x + 12, 92, MUTE, false);
                int lastCustomPage = Math.max(0, (customPresets.size() - 1) / presetPageSize());
                if (lastCustomPage > 0) {
                    String page = (presetPage + 1) + " / " + (lastCustomPage + 1);
                    graphics.text(font, page, width / 2 - font.width(page) / 2, height - 49, MUTE, false);
                }
                drawClipped(graphics, presetStatus, x + 12, lastCustomPage > 0 ? height - 69 : height - 47, w - 24, ACCENT);
            } else {
                int lastBuiltinPage = builtinPresetLastPage();
                if (lastBuiltinPage > 0) {
                    String page = (presetPage + 1) + " / " + (lastBuiltinPage + 1);
                    graphics.text(font, page, width / 2 - font.width(page) / 2, height - 49, MUTE, false);
                }
                boolean showCard = lastBuiltinPage > 0 ? height >= 290 : height >= 265;
                if (showCard) {
                    int cardBot = lastBuiltinPage > 0 ? height - 62 : height - 39;
                    int cardTop = cardBot - 57;
                    boolean heavy = selectedPreset != null && selectedPreset.hasHeavyWarning();
                    graphics.fill(x + 12, cardTop, x + w - 12, cardBot, heavy ? 0xff2b1c1c : 0xff182427);
                    graphics.fill(x + 12, cardTop, x + w - 12, cardTop + 1, heavy ? 0xffffb74d : EDGE);
                    Component header = selectedPreset != null
                        ? Component.translatable(selectedPreset.titleKey())
                            .append(Component.literal("  ·  " + heightTier.minY() + ".." + heightTier.maxY() + " (" + heightTier.height() + ")"))
                        : label("preset_custom_active")
                            .copy().append(Component.literal("  ·  " + heightTier.minY() + ".." + heightTier.maxY() + " (" + heightTier.height() + ")"));
                    drawClipped(graphics, header, x + 20, cardTop + 7, w - 40, heavy ? 0xffffb74d : ACCENT);
                    String desc = selectedPreset != null
                        ? Component.translatable(selectedPreset.descriptionKey()).getString()
                        : label("preset_custom_active.desc").getString();
                    int ly = cardTop + 21;
                    for (String line : wrapLines(desc, w - 40)) {
                        if (ly + font.lineHeight > cardBot - 4) break;
                        graphics.text(font, line, x + 20, ly, MUTE, false);
                        ly += font.lineHeight + 2;
                    }
                }
            }
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            return;
        }
        graphics.fill(MARGIN, 24, width - MARGIN, 25, EDGE);
        graphics.text(font, getTitle(), MARGIN, 10, PAPER, false);
        Component seedText = Component.translatable("stratafront_wgo.editor.seed", Long.toString(seed));
        graphics.text(font, seedText, width - MARGIN - font.width(seedText), 10, MUTE, false);

        graphics.fill(MARGIN - 1, MAP_TOP - 1, MARGIN + mapWidth + 1, MAP_TOP + mapHeight + 1, EDGE);
        graphics.fill(MARGIN, MAP_TOP, MARGIN + mapWidth, MAP_TOP + mapHeight, PANEL);
        graphics.fill(panelX, MAP_TOP, panelX + panelWidth, height - 34, PANEL);
        if (texturePresent) {
            AtlasRaster.View view = rendered.view();
            double zoom = view.span() / span;
            int drawnWidth = Math.max(1, (int) Math.round(mapWidth * zoom));
            int drawnHeight = Math.max(1, (int) Math.round(mapHeight * zoom));
            int mapX = MARGIN + (mapWidth - drawnWidth) / 2 + (int) Math.round((view.x() - centerX) * mapWidth / span);
            int mapY = MAP_TOP + (mapHeight - drawnHeight) / 2 + (int) Math.round((view.z() - centerZ) * mapWidth / span);
            graphics.enableScissor(MARGIN, MAP_TOP, MARGIN + mapWidth, MAP_TOP + mapHeight);
            graphics.blit(RenderPipelines.GUI_TEXTURED, MAP_TEXTURE, mapX, mapY, 0, 0, drawnWidth, drawnHeight,
                view.width(), view.height(), view.width(), view.height());
            graphics.disableScissor();
            mapOverlay(graphics, mouseX, mouseY, mapX, mapY, drawnWidth, drawnHeight);
        }
        if (renderError || pending != null || revision != scheduledRevision) {
            Component status = label(renderError ? "error" : "loading");
            int y = MAP_TOP + 8;
            graphics.fill(MARGIN + 5, y - 3, MARGIN + 13 + font.width(status), y + 11, 0xd5152326);
            graphics.text(font, status, MARGIN + 9, y, PAPER, false);
        }

        int base = MAP_TOP + mapHeight + 7;
        drawClipped(graphics, label("legend." + layerKey(layer).substring(6)), MARGIN, base, mapWidth, MUTE);
        drawClipped(graphics, label("hint"), MARGIN, base + 11, mapWidth, PAPER);
        for (FieldLabel field : fields) drawClipped(graphics, field.title(), field.x(), field.y(), field.maxWidth(), PAPER);
        if (tab == AtlasParameter.Tab.BIOMES) {
            int nameWidth = panelWidth - 60;
            String text = font.plainSubstrByWidth(biomeName(selected).getString(), nameWidth);
            graphics.text(font, text, panelX + (panelWidth - font.width(text)) / 2, MAP_TOP + 11, ACCENT, false);
        }
        if (settingPages > 1) {
            String page = (settingPage + 1) + " / " + settingPages;
            graphics.text(font, page, panelX + (panelWidth - font.width(page)) / 2, height - 61, MUTE, false);
        }
        if (!invalid.isEmpty()) drawClipped(graphics, label("invalid_number"), panelX + 6, height - 38, panelWidth - 12, 0xffffa2a3);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void mapOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int mapX, int mapY, int drawnWidth, int drawnHeight) {
        AtlasRaster.View view = rendered.view();
        int right = MARGIN + mapWidth;
        int bottom = MAP_TOP + mapHeight;
        graphics.fill(right - 19, MAP_TOP + 5, right - 4, MAP_TOP + 23, 0xbc152326);
        graphics.text(font, "N", right - 14, MAP_TOP + 7, PAPER, false);
        graphics.fill(right - 12, MAP_TOP + 15, right - 11, MAP_TOP + 20, PAPER);

        // Draw pinned custom spawn marker on 2D map layers
        if (layer != AtlasRaster.Layer.RELIEF_3D
            && settings.option(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM) >= 0.5) {
            double sx = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_X);
            double sz = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_Z);
            int pinX = MARGIN + mapWidth / 2 + (int) Math.round((sx - centerX) * mapWidth / span);
            int pinY = MAP_TOP + mapHeight / 2 + (int) Math.round((sz - centerZ) * mapWidth / span);
            if (pinX >= MARGIN + 2 && pinX < right - 2 && pinY >= MAP_TOP + 2 && pinY < bottom - 2) {
                graphics.fill(pinX - 5, pinY - 1, pinX + 6, pinY + 2, 0xff152326);
                graphics.fill(pinX - 1, pinY - 5, pinX + 2, pinY + 6, 0xff152326);
                graphics.fill(pinX - 4, pinY, pinX + 5, pinY + 1, 0xffffd54f);
                graphics.fill(pinX, pinY - 4, pinX + 1, pinY + 5, 0xffffd54f);
                Component tag = Component.translatable("stratafront_wgo.editor.spawn_pinned", (int) sx, (int) sz);
                int tw = font.width(tag);
                int tx = Math.clamp(pinX + 6, MARGIN + 4, right - tw - 6);
                int ty = Math.clamp(pinY - 10, MAP_TOP + 4, bottom - 14);
                graphics.fill(tx - 2, ty - 1, tx + tw + 2, ty + 10, 0xc8152326);
                graphics.text(font, tag, tx, ty, 0xffffd54f, false);
            }
        }

        if (!insideMap(mouseX, mouseY) || mouseX < mapX || mouseX >= mapX + drawnWidth ||
            mouseY < mapY || mouseY >= mapY + drawnHeight) {
            Component widthLabel = Component.translatable("stratafront_wgo.editor.width", (int) span);
            graphics.fill(MARGIN + 5, bottom - 17, MARGIN + 13 + font.width(widthLabel), bottom - 4, 0xbc152326);
            graphics.text(font, widthLabel, MARGIN + 9, bottom - 14, PAPER, false);
            return;
        }
        int ix = mapIndex(mouseX - mapX, drawnWidth, view.width());
        int iz = mapIndex(mouseY - mapY, drawnHeight, view.height());
        TerrainEngine.Column cell = rendered.at(ix, iz);
        Component coordinates = Component.translatable("stratafront_wgo.editor.coordinates",
            view.blockX(ix + 0.5), view.blockZ(iz + 0.5), cell.height());
        Component biome = biomeName(cell.biome());
        Component water = cell.waterfall() ?
            Component.translatable("stratafront_wgo.editor.waterfall", cell.waterfallDrop()) :
            cell.waterLevel() > cell.height() ? Component.translatable("stratafront_wgo.editor.water", cell.waterLevel()) : Component.empty();
        int infoHeight = water.getString().isEmpty() ? 24 : 34;
        int y = mouseY > bottom - 46 ? MAP_TOP + 28 : bottom - 5 - infoHeight;
        int w = Math.min(mapWidth - 10, Math.max(Math.max(font.width(coordinates), font.width(biome)), font.width(water)) + 8);
        graphics.fill(MARGIN + 5, y, MARGIN + 5 + w, y + infoHeight, 0xdd152326);
        drawClipped(graphics, biome, MARGIN + 9, y + 3, w - 8, ACCENT);
        drawClipped(graphics, coordinates, MARGIN + 9, y + 13, w - 8, PAPER);
        if (infoHeight > 24) drawClipped(graphics, water, MARGIN + 9, y + 23, w - 8, 0xff9ad6df);
        graphics.fill(mouseX - 1, mouseY, mouseX + 2, mouseY + 1, 0xccffffff);
        graphics.fill(mouseX, mouseY - 1, mouseX + 1, mouseY + 2, 0xccffffff);
    }

    private void drawClipped(GuiGraphicsExtractor graphics, Component text, int x, int y, int maxWidth, int color) {
        graphics.text(font, font.plainSubstrByWidth(text.getString(), maxWidth), x, y, color, false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!presetChooser && event.button() == InputConstants.MOUSE_BUTTON_RIGHT
            && insideMap(event.x(), event.y()) && rendered != null && layer != AtlasRaster.Layer.RELIEF_3D) {
            AtlasRaster.View view = rendered.view();
            int ix = mapIndex(event.x() - MARGIN, mapWidth, view.width());
            int iz = mapIndex(event.y() - MAP_TOP, mapHeight, view.height());
            int bx = view.blockX(ix + 0.5);
            int bz = view.blockZ(iz + 0.5);
            boolean alreadyPinned = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM) >= 0.5;
            double prevX = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_X);
            double prevZ = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_Z);
            double clearTol = span * 0.04;
            if (alreadyPinned && Math.hypot(bx - prevX, bz - prevZ) <= clearTol) {
                settings = settings.withOption(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM, 0);
            } else {
                settings = settings
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM, 1)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_X, bx)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_Z, bz);
            }
            return true;
        }
        if (!presetChooser && event.button() == InputConstants.MOUSE_BUTTON_LEFT && insideMap(event.x(), event.y())) {
            mapDrag = true;
            mapPanning = false;
            dragX = event.x();
            dragY = event.y();
            setFocused(null);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!mapDrag || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseDragged(event, dx, dy);
        moveMapDrag(event.x(), event.y());
        return true;
    }

    private void moveMapDrag(double x, double y) {
        double dx = x - dragX;
        double dy = y - dragY;
        if (dx == 0 && dy == 0 || !mapPanning && Math.hypot(dx, dy) < 3) return;
        mapPanning = true;
        dragX = x;
        dragY = y;
        double blockPerPixel = span / mapWidth;
        centerX = Math.clamp(centerX - dx * blockPerPixel, -MAX_CENTER, MAX_CENTER);
        centerZ = Math.clamp(centerZ - dy * blockPerPixel, -MAX_CENTER, MAX_CENTER);
        requestMap();
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!mapDrag || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseReleased(event);
        moveMapDrag(event.x(), event.y());
        mapDrag = false;
        if (!mapPanning && rendered != null && revision == scheduledRevision && pending == null &&
            !renderError && insideMap(event.x(), event.y())) {
            AtlasRaster.View view = rendered.view();
            selected = rendered.at(mapIndex(event.x() - MARGIN, mapWidth, view.width()),
                mapIndex(event.y() - MAP_TOP, mapHeight, view.height())).biome();
            selectTab(AtlasParameter.Tab.BIOMES);
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (!presetChooser && scrollY != 0 && x >= panelX && y >= MAP_TOP && y < height - 27 && settingPages > 1) {
            pageSettings(scrollY > 0 ? -1 : 1);
            return true;
        }
        if (presetChooser || !insideMap(x, y) || scrollY == 0) return super.mouseScrolled(x, y, scrollX, scrollY);
        double oldSpan = span;
        span = Math.clamp(span * Math.pow(0.73, scrollY), 192, 65536);
        centerX = Math.clamp(centerX + ((x - MARGIN) / mapWidth - 0.5) * (oldSpan - span), -MAX_CENTER, MAX_CENTER);
        centerZ = Math.clamp(centerZ + (y - MAP_TOP - mapHeight * 0.5) / mapWidth * (oldSpan - span), -MAX_CENTER, MAX_CENTER);
        requestMap();
        return true;
    }

    private boolean insideMap(double x, double y) {
        return x >= MARGIN && x < MARGIN + mapWidth && y >= MAP_TOP && y < MAP_TOP + mapHeight;
    }

    private static int mapIndex(double point, int screenSize, int pixelSize) {
        return Math.clamp((int) (point * pixelSize / screenSize), 0, pixelSize - 1);
    }

    @Override
    public void onClose() {
        if (pendingWarningPreset != null) {
            pendingWarningPreset = null;
            rebuildWidgets();
            return;
        }
        if (!presetChooser) {
            presetChooser = true;
            rebuildWidgets();
            return;
        }
        minecraft.gui.setScreen(parent);
    }

    private List<String> wrapLines(String text, int maxWidth) {
        List<String> result = new ArrayList<>();
        for (String paragraph : text.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                result.add("");
                continue;
            }
            StringBuilder current = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                String candidate = current.isEmpty() ? word : current + " " + word;
                if (font.width(candidate) <= maxWidth) {
                    current.setLength(0);
                    current.append(candidate);
                } else {
                    if (!current.isEmpty()) result.add(current.toString());
                    current.setLength(0);
                    current.append(word);
                }
            }
            if (!current.isEmpty()) result.add(current.toString());
        }
        return result;
    }

    @Override
    public void removed() {
        revision++;
        mapDrag = false;
        previewTerrain = null;
        if (texturePresent) minecraft.getTextureManager().release(MAP_TEXTURE);
        texturePresent = false;
        rendered = null;
    }

    private static String layerKey(AtlasRaster.Layer layer) {
        return "layer." + layer.name().toLowerCase(Locale.ROOT);
    }

    private static Component biomeName(BiomeKind biome) {
        return Component.translatable(biome.translationKey());
    }

    private static Component label(String key) {
        return Component.translatable("stratafront_wgo.editor." + key);
    }

    private record FieldKey(AtlasParameter parameter, BiomeKind biome) {}

    private record FieldLabel(Component title, int x, int y, int maxWidth) {}
}
