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
import net.minecraft.client.input.KeyEvent;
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
    private String renamingPreset;
    private String pendingDeletePreset;
    private boolean libraryReadFailed;
    private boolean backupAvailable;
    private Component presetStatus = Component.empty();
    private int presetPage;
    private String searchQuery = "";
    private int searchPage;
    private int searchPages;
    private boolean focusSearchOnInit;
    private int searchCursor;
    private EditBox searchBox;
    private List<AtlasParameter> searchMatches = List.of();
    private FieldKey lastFocusedField;
    private FieldKey previousFocusedField;
    private FieldKey highlightedField;
    private FieldKey focusFieldOnInit;
    private int biomeRowY = MAP_TOP + 5;
    private int pagerY;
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
    private boolean measureMode;
    private boolean measureHasStart;
    private int measureAx;
    private int measureAy;
    private int measureAz;
    private boolean measureHasEnd;
    private int measureBx;
    private int measureBy;
    private int measureBz;
    private boolean hoverValid;
    private int hoverBlockX;
    private int hoverBlockY;
    private int hoverBlockZ;
    private Component mapToast = Component.empty();
    private long mapToastUntilNanos;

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
        boolean biome = tab == AtlasParameter.Tab.BIOMES;
        boolean searching = !searchQuery.isBlank();
        AtlasParameterSearch.EditorLayout layout = AtlasParameterSearch.computeLayout(width, height, biome, searching);
        panelWidth = layout.panelWidth();
        panelX = layout.panelX();
        mapWidth = layout.mapWidth();
        mapHeight = layout.mapHeight();
        biomeRowY = layout.biomeRowY();
        pagerY = layout.pagerY();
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
        AtlasParameterSearch.LayerBarLayout layerBar = AtlasParameterSearch.computeLayerBar(MARGIN, mapWidth, layers.length);
        if (layerBar.compact()) {
            var slots = layerBar.slots();
            button(slots.get(0).x(), 74, slots.get(0).width(), Component.literal("‹"), () -> cycleLayer(-1))
                .setTooltip(Tooltip.create(label("layer_prev")));
            Component currentTitle = Component.translatable(
                "stratafront_wgo.editor.layer_compact",
                label(layerKey(layer)),
                layer.ordinal() + 1,
                layers.length
            );
            button(slots.get(1).x(), 74, slots.get(1).width(), currentTitle, () -> cycleLayer(1))
                .setTooltip(Tooltip.create(label("legend." + layerKey(layer).substring(6))));
            button(slots.get(2).x(), 74, slots.get(2).width(), Component.literal("›"), () -> cycleLayer(1))
                .setTooltip(Tooltip.create(label("layer_next")));
        } else {
            var slots = layerBar.slots();
            for (int i = 0; i < layers.length; i++) {
                AtlasRaster.Layer option = layers[i];
                var slot = slots.get(i);
                Button b = button(slot.x(), 74, slot.width(), label(layerKey(option)), () -> {
                    selectLayer(option);
                });
                b.active = option != layer;
                b.setTooltip(Tooltip.create(label("legend." + layerKey(option).substring(6))));
            }
        }

        int half = (panelWidth - 4) / 2;
        button(panelX, 74, half, label("presets"), () -> {
            presetChooser = true;
            presetPage = 0;
            renamingPreset = null;
            pendingDeletePreset = null;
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

        int footer = layout.footerY();
        AtlasParameterSearch.MapFooterLayout mapFooter = AtlasParameterSearch.computeMapFooter(MARGIN, mapWidth);
        button(mapFooter.center().x(), footer, mapFooter.center().width(), label("center"), () -> {
            centerX = 0;
            centerZ = 0;
            span = MAP_DEFAULT_SPAN;
            requestMap();
        });
        boolean measuringNow = measureMode || measureHasStart;
        Button measureBtn = button(
            mapFooter.measure().x(),
            footer,
            mapFooter.measure().width(),
            measuringNow ? Component.literal("✓ ").append(label("measure")) : label("measure"),
            this::toggleMeasureMode
        );
        measureBtn.setTooltip(Tooltip.create(label("measure.help")));
        Button copyBtn = button(
            mapFooter.copy().x(),
            footer,
            mapFooter.copy().width(),
            label("copy_coords"),
            this::copyMapCoordinates
        );
        copyBtn.setTooltip(Tooltip.create(label("copy_coords.help")));
        button(mapFooter.cancel().x(), footer, mapFooter.cancel().width(), label("cancel"), this::onClose);
        button(panelX, footer, half, label("reset"), this::reset);
        applyButton = button(panelX + half + 4, footer, panelWidth - half - 4, label("apply"), this::apply);
        applyButton.active = invalid.isEmpty();

        int controlsX = layout.controlsX();
        int controlsWidth = layout.controlsWidth();
        int auxBtnW = 18;
        int searchW = controlsWidth - auxBtnW - 2;
        searchBox = new EditBox(font, controlsX, layout.searchY(), searchW, layout.searchHeight(), label("search_hint"));
        searchBox.setMaxLength(64);
        searchBox.setHint(label("search_hint"));
        searchBox.setValue(searchQuery);
        searchBox.setResponder(value -> {
            if (value.equals(searchQuery)) return;
            searchQuery = value;
            searchPage = 0;
            searchCursor = searchBox.getCursorPosition();
            focusSearchOnInit = true;
            rebuildWidgets();
        });
        addRenderableWidget(searchBox);
        if (searching) {
            Button clear = Button.builder(Component.literal("×"), ignored -> clearSearch())
                .bounds(controlsX + searchW + 2, layout.searchY(), auxBtnW, layout.searchHeight())
                .tooltip(Tooltip.create(label("search_clear")))
                .build();
            addRenderableWidget(clear);
        } else {
            FieldKey returnTarget = resolveReturnTarget();
            Button back = Button.builder(Component.literal("<-"), ignored -> returnToLastField())
                .bounds(controlsX + searchW + 2, layout.searchY(), auxBtnW, layout.searchHeight())
                .build();
            back.active = returnTarget != null;
            if (returnTarget != null) {
                back.setTooltip(Tooltip.create(Component.translatable(
                    "stratafront_wgo.editor.search_return", label(returnTarget.parameter().key()))));
            }
            addRenderableWidget(back);
        }

        int startY = layout.fieldsStartY();
        int row = layout.rowHeight();
        int fit = layout.fit();
        if (searching) {
            searchMatches = AtlasParameterSearch.search(searchQuery);
            settingPages = 0;
            searchPages = Math.max(1, (searchMatches.size() + fit - 1) / fit);
            searchPage = Math.min(searchPage, searchPages - 1);
            for (int i = searchPage * fit; i < Math.min(searchMatches.size(), (searchPage + 1) * fit); i++) {
                AtlasParameter hit = searchMatches.get(i);
                Component tabLabel = label(hit.tab().key());
                String display = font.plainSubstrByWidth(
                    label(hit.key()).getString() + " [" + tabLabel.getString() + "]", controlsWidth - 10);
                Button hitBtn = Button.builder(Component.literal(display), ignored -> jumpToParameter(hit))
                    .bounds(controlsX, startY, controlsWidth, row - 2)
                    .tooltip(Tooltip.create(label(hit.key()).copy().append(Component.literal(" · ")).append(tabLabel)))
                    .build();
                addRenderableWidget(hitBtn);
                startY += row;
            }
            if (searchPages > 1) {
                button(controlsX, pagerY, 24, Component.literal("‹"), () -> pageSearch(-1)).active = searchPage > 0;
                button(controlsX + controlsWidth - 24, pagerY, 24, Component.literal("›"), () -> pageSearch(1))
                    .active = searchPage + 1 < searchPages;
            }
        } else {
            searchMatches = List.of();
            searchPages = 0;
            if (biome) {
                button(controlsX, biomeRowY, 20, Component.literal("‹"), () -> browseBiome(-1)).setTooltip(Tooltip.create(label("previous_biome")));
                button(controlsX + controlsWidth - 20, biomeRowY, 20, Component.literal("›"), () -> browseBiome(1)).setTooltip(Tooltip.create(label("next_biome")));
            }
            var parameters = tab.parameters();
            settingPages = (parameters.size() + fit - 1) / fit;
            settingPage = Math.min(settingPage, settingPages - 1);
            for (int i = settingPage * fit; i < Math.min(parameters.size(), (settingPage + 1) * fit); i++) {
                numericField(parameters.get(i), controlsX, startY, controlsWidth, row);
                startY += row;
            }
            if (settingPages > 1) {
                button(controlsX, pagerY, 24, Component.literal("‹"), () -> pageSettings(-1)).active = settingPage > 0;
                button(controlsX + controlsWidth - 24, pagerY, 24, Component.literal("›"), () -> pageSettings(1))
                    .active = settingPage + 1 < settingPages;
            }
        }
        if (focusSearchOnInit && searchBox != null) {
            focusSearchOnInit = false;
            setFocused(searchBox);
            searchBox.setFocused(true);
            int clamped = Math.clamp(searchCursor, 0, searchQuery.length());
            searchBox.setCursorPosition(clamped);
            searchBox.setHighlightPos(clamped);
        } else {
            focusFieldOnInit = null;
        }
        if (mapWidth != previousWidth || mapHeight != previousHeight || revision == 0) requestMap();
    }

    private void clearSearch() {
        searchQuery = "";
        searchPage = 0;
        focusSearchOnInit = false;
        rebuildWidgets();
    }

    private void pageSearch(int direction) {
        int page = Math.clamp(searchPage + direction, 0, Math.max(0, searchPages - 1));
        if (page == searchPage) return;
        searchPage = page;
        rebuildWidgets();
    }

    private void jumpToParameter(AtlasParameter target) {
        FieldKey nextKey = new FieldKey(target, target.biomeSpecific() ? selected : null);
        if (lastFocusedField != null && !lastFocusedField.equals(nextKey)) {
            previousFocusedField = lastFocusedField;
        }
        lastFocusedField = nextKey;
        highlightedField = nextKey;
        focusFieldOnInit = nextKey;
        searchQuery = "";
        searchPage = 0;
        focusSearchOnInit = false;
        tab = target.tab();
        AtlasParameterSearch.EditorLayout nextLayout = AtlasParameterSearch.computeLayout(
            width, height, tab == AtlasParameter.Tab.BIOMES, false);
        settingPage = AtlasParameterSearch.pageOf(target, nextLayout.fit());
        rebuildWidgets();
    }

    private FieldKey resolveReturnTarget() {
        if (lastFocusedField == null) return null;
        if (!isFieldVisible(lastFocusedField)) return lastFocusedField;
        return previousFocusedField != null && !previousFocusedField.equals(lastFocusedField) ? previousFocusedField : null;
    }

    private boolean isFieldVisible(FieldKey key) {
        if (key.parameter().tab() != tab) return false;
        if (key.biome() != null && key.biome() != selected) return false;
        AtlasParameterSearch.EditorLayout currentLayout = AtlasParameterSearch.computeLayout(
            width, height, tab == AtlasParameter.Tab.BIOMES, false);
        return AtlasParameterSearch.pageOf(key.parameter(), currentLayout.fit()) == settingPage;
    }

    private void returnToLastField() {
        FieldKey target = resolveReturnTarget();
        if (target == null) return;
        if (target.equals(previousFocusedField)) {
            FieldKey old = lastFocusedField;
            lastFocusedField = target;
            previousFocusedField = old;
        }
        if (target.biome() != null) selected = target.biome();
        tab = target.parameter().tab();
        AtlasParameterSearch.EditorLayout nextLayout = AtlasParameterSearch.computeLayout(
            width, height, tab == AtlasParameter.Tab.BIOMES, false);
        settingPage = AtlasParameterSearch.pageOf(target.parameter(), nextLayout.fit());
        highlightedField = target;
        focusFieldOnInit = target;
        rebuildWidgets();
    }

    private void selectTab(AtlasParameter.Tab selectedTab) {
        tab = selectedTab;
        settingPage = 0;
        searchQuery = "";
        searchPage = 0;
        rebuildWidgets();
    }

    private void cycleLayer(int delta) {
        AtlasRaster.Layer[] layers = AtlasRaster.Layer.values();
        selectLayer(layers[Math.floorMod(layer.ordinal() + delta, layers.length)]);
    }

    private void selectLayer(AtlasRaster.Layer next) {
        if (layer == next) return;
        layer = next;
        hoverValid = false;
        WorldBounds bounds = heightTier.toWorldBounds();
        if (rendered != null && previewTerrain != null
            && previewTerrain.settings().equals(settings) && previewTerrain.bounds().equals(bounds)
            && pending == null && revision == scheduledRevision
            && Math.abs(rendered.view().x() - centerX) < 1e-6
            && Math.abs(rendered.view().z() - centerZ) < 1e-6
            && Math.abs(rendered.view().span() - span) < 1e-6) {
            install(AtlasRaster.recolor(rendered, previewTerrain, layer));
        } else {
            requestMap();
        }
        rebuildWidgets();
    }

    private void toggleMeasureMode() {
        if (measureMode || measureHasStart) {
            measureMode = false;
            measureHasStart = false;
            measureHasEnd = false;
        } else {
            measureMode = true;
            if (layer == AtlasRaster.Layer.RELIEF_3D) {
                layer = AtlasRaster.Layer.BIOMES;
                requestMap();
            }
        }
        rebuildWidgets();
    }

    private boolean mapReady() {
        return rendered != null && pending == null && !renderError && revision == scheduledRevision;
    }

    private void copyMapCoordinates() {
        // Never mix a new center with heights from the last raster, including the half-pixel
        // offset of even-sized views. Mouseover is undefined for the projected 3D view.
        if (!mapReady()) return;
        int tx = (int) Math.round(centerX);
        int tz = (int) Math.round(centerZ);
        if (layer != AtlasRaster.Layer.RELIEF_3D && hoverValid) {
            tx = hoverBlockX;
            tz = hoverBlockZ;
        } else if (layer != AtlasRaster.Layer.RELIEF_3D && measureHasStart) {
            tx = measureHasEnd ? measureBx : measureAx;
            tz = measureHasEnd ? measureBz : measureAz;
        }
        int ty = AtlasRaster.teleportY(previewTerrain, tx, tz);
        String cmd = AtlasRaster.formatTeleportCommand(tx, ty, tz);
        minecraft.keyboardHandler.setClipboard(cmd);
        mapToast = Component.translatable("stratafront_wgo.editor.coords_copied", cmd);
        mapToastUntilNanos = System.nanoTime() + 2_500_000_000L;
    }

    private void setMeasurePoint(int bx, int by, int bz) {
        if (!measureHasStart || measureHasEnd) {
            measureHasStart = true;
            measureHasEnd = false;
            measureAx = bx;
            measureAy = by;
            measureAz = bz;
        } else {
            measureHasEnd = true;
            measureBx = bx;
            measureBy = by;
            measureBz = bz;
        }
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
        if (pendingDeletePreset != null) {
            String target = pendingDeletePreset;
            int panelW = Math.min(416, width - 10);
            int textW = Math.max(120, panelW - 48);
            int lineStep = font.lineHeight + 3;
            int lineCount = wrapLines(
                Component.translatable("stratafront_wgo.editor.preset_delete_body", target).getString(), textW).size();
            int contentH = 30 + lineCount * lineStep + 10 + 20 + 14;
            int boxTop = Math.max(32, (height - contentH) / 2);
            int boxBot = Math.min(height - 12, boxTop + contentH);
            int btnW = Math.min(168, (gridWidth - 10) / 2);
            int btnY = Math.max(boxTop + 34, boxBot - 30);
            button(width / 2 - btnW - 5, btnY, btnW, label("cancel"), () -> {
                pendingDeletePreset = null;
                rebuildWidgets();
            });
            button(width / 2 + 5, btnY, btnW, label("preset_delete_confirm"), () -> confirmDeletePreset(target));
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
        boolean renaming = renamingPreset != null;
        int cancelRenameW = renaming ? 22 : 0;
        int actionW = renaming ? Math.min(92, columnWidth - cancelRenameW - 2) : saveWidth;
        EditBox name = new EditBox(font, x0, 57, gridWidth - actionW - cancelRenameW - (renaming ? 10 : 8), 20, label("preset_name"));
        name.setMaxLength(AtlasPresetLibrary.MAX_NAME_LENGTH);
        name.setHint(label("preset_name"));
        name.setValue(presetName);
        addRenderableWidget(name);
        Button primary = button(
            x0 + gridWidth - actionW - (renaming ? cancelRenameW + 2 : 0),
            57,
            actionW,
            label(renaming ? "preset_rename_apply" : "preset_save"),
            renaming ? this::applyRenamePreset : this::savePreset
        );
        primary.active = !libraryReadFailed && (renaming || invalid.isEmpty()) && AtlasPresetLibrary.validName(presetName.strip());
        if (!renaming && !invalid.isEmpty()) primary.setTooltip(Tooltip.create(label("invalid_number")));
        if (renaming) {
            button(x0 + gridWidth - cancelRenameW, 57, cancelRenameW, Component.literal("×"), () -> {
                renamingPreset = null;
                presetName = "";
                rebuildWidgets();
            }).setTooltip(Tooltip.create(label("preset_rename_cancel")));
        }
        name.setResponder(value -> {
            presetName = value;
            presetStatus = Component.empty();
            primary.active = !libraryReadFailed && (renaming || invalid.isEmpty()) && AtlasPresetLibrary.validName(value.strip());
        });

        int shareHalf = (gridWidth - 8) / 2;
        button(x0, 81, shareHalf, label("preset_copy_code"), this::copyShareCode);
        button(x0 + shareHalf + 8, 81, gridWidth - shareHalf - 8, label("preset_paste_code"), this::pasteShareCode);

        if (libraryReadFailed && backupAvailable) {
            button(x0, 107, gridWidth, label("preset_restore_backup"), this::restorePresetBackup);
            return;
        }

        int perPage = customPresetPageSize();
        int lastPage = Math.max(0, (customPresets.size() - 1) / perPage);
        presetPage = Math.min(presetPage, lastPage);
        int renameBtnW = 24;
        int copyBtnW = 20;
        int delBtnW = 20;
        int controlsGap = 2;
        int loadBtnW = Math.max(60, gridWidth - renameBtnW - copyBtnW - delBtnW - controlsGap * 3);
        for (int row = 0; row < perPage && row + presetPage * perPage < customPresets.size(); row++) {
            var preset = customPresets.get(row + presetPage * perPage);
            int ry = 107 + row * 22;
            Component title = Component.literal(font.plainSubstrByWidth(preset.name(), loadBtnW - 12));
            button(x0, ry, loadBtnW, title, () -> loadPreset(preset.preset(), true))
                .setTooltip(Tooltip.create(Component.literal(preset.name())));
            int rx = x0 + loadBtnW + controlsGap;
            button(rx, ry, renameBtnW, Component.literal("Aa"), () -> startRenamePreset(preset.name()))
                .setTooltip(Tooltip.create(label("preset_rename")));
            int cx = rx + renameBtnW + controlsGap;
            button(cx, ry, copyBtnW, Component.literal("+"), () -> duplicatePreset(preset.name()))
                .setTooltip(Tooltip.create(label("preset_duplicate_action")));
            int dx = cx + copyBtnW + controlsGap;
            button(dx, ry, delBtnW, Component.literal("×"), () -> {
                pendingDeletePreset = preset.name();
                renamingPreset = null;
                rebuildWidgets();
            }).setTooltip(Tooltip.create(label("preset_delete")));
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
        renamingPreset = null;
        pendingDeletePreset = null;
        presetStatus = Component.empty();
        if (custom) readPresets();
        rebuildWidgets();
    }

    private int presetPageSize() {
        return Math.max(1, (height - 158) / 22);
    }

    private int customPresetPageSize() {
        return Math.max(1, presetPageSize() - 1);
    }

    private void pagePresets(int direction) {
        presetPage += direction;
        rebuildWidgets();
    }

    private void readPresets() {
        try {
            customPresets = presetLibrary.read();
            libraryReadFailed = false;
        } catch (IOException error) {
            customPresets = List.of();
            libraryReadFailed = true;
            backupAvailable = presetLibrary.canRestoreBackup();
            presetStatus = label("preset_read_error");
            Stratafront.LOGGER.warn("Could not read custom world presets", error);
        }
    }

    private void startRenamePreset(String currentName) {
        renamingPreset = currentName;
        presetName = currentName;
        presetStatus = Component.empty();
        rebuildWidgets();
    }

    private void applyRenamePreset() {
        if (renamingPreset == null || !AtlasPresetLibrary.validName(presetName.strip())) return;
        try {
            var result = presetLibrary.rename(renamingPreset, presetName);
            if (result.isEmpty()) {
                presetStatus = label("preset_duplicate");
                return;
            }
            customPresets = result.get();
            libraryReadFailed = false;
            renamingPreset = null;
            presetName = "";
            presetStatus = label(presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_renamed");
            rebuildWidgets();
        } catch (IOException | IllegalArgumentException error) {
            presetStatus = label("preset_write_error");
            Stratafront.LOGGER.warn("Could not rename custom world preset", error);
        }
    }

    private void duplicatePreset(String sourceName) {
        try {
            customPresets = presetLibrary.duplicate(sourceName);
            libraryReadFailed = false;
            renamingPreset = null;
            presetStatus = label(presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_duplicated");
            rebuildWidgets();
        } catch (IOException error) {
            presetStatus = label("preset_write_error");
            Stratafront.LOGGER.warn("Could not duplicate custom world preset", error);
        }
    }

    private void confirmDeletePreset(String name) {
        pendingDeletePreset = null;
        try {
            customPresets = presetLibrary.delete(name);
            libraryReadFailed = false;
            int lastPage = Math.max(0, (customPresets.size() - 1) / customPresetPageSize());
            presetPage = Math.min(presetPage, lastPage);
            presetStatus = label(presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_deleted");
        } catch (IOException error) {
            presetStatus = label("preset_write_error");
            Stratafront.LOGGER.warn("Could not delete custom world preset", error);
        }
        rebuildWidgets();
    }

    private void restorePresetBackup() {
        try {
            customPresets = presetLibrary.restoreLastValid();
            libraryReadFailed = false;
            presetPage = 0;
            presetStatus = label("preset_restored");
        } catch (IOException error) {
            presetStatus = label("preset_restore_error");
            Stratafront.LOGGER.warn("Could not restore custom world preset backup", error);
        }
        rebuildWidgets();
    }

    private void copyShareCode() {
        try {
            String code = AtlasPresetLibrary.encodeShareCode(settings, heightTier);
            minecraft.keyboardHandler.setClipboard(code);
            presetStatus = label("preset_code_copied");
        } catch (IOException error) {
            presetStatus = label("preset_code_invalid");
        }
    }

    private void pasteShareCode() {
        try {
            String raw = minecraft.keyboardHandler.getClipboard();
            var decoded = AtlasPresetLibrary.decodeShareCode(raw);
            presetStatus = label("preset_code_loaded");
            loadPreset(decoded, false);
        } catch (IOException error) {
            presetStatus = label("preset_code_invalid");
        }
    }

    private void savePreset() {
        if (!invalid.isEmpty() || !AtlasPresetLibrary.validName(presetName.strip())) return;
        try {
            var result = presetLibrary.saveNew(presetName, settings, heightTier);
            if (result.isEmpty()) {
                presetStatus = label("preset_duplicate");
                return;
            }
            customPresets = result.get();
            libraryReadFailed = false;
            presetPage = (customPresets.size() - 1) / customPresetPageSize();
            presetName = "";
            presetStatus = label(presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_saved");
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

    private void loadPreset(AtlasPresetLibrary.Preset preset, boolean closeChooser) {
        settings = preset.settings().withAlgorithmVersion(TerrainSettings.CURRENT_ALGORITHM_VERSION);
        heightTier = preset.resolveHeight(heightTier);
        selectedPreset = detectPreset(settings, heightTier);
        drafts.clear();
        invalid.clear();
        if (closeChooser) presetChooser = false;
        pendingWarningPreset = null;
        requestMap();
        rebuildWidgets();
    }

    private static AtlasPreset detectPreset(TerrainSettings current, AtlasHeightTier tier) {
        for (AtlasPreset preset : AtlasPreset.values()) {
            if (preset.heightTier() == tier && preset.settings().sameParametersAs(current)) {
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
            if (!key.equals(lastFocusedField)) {
                previousFocusedField = lastFocusedField;
                lastFocusedField = key;
            }
            highlightedField = key;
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
        fields.add(new FieldLabel(key, title, x, y + (row - font.lineHeight) / 2, w - inputWidth - 4));
        addRenderableWidget(input);
        if (key.equals(focusFieldOnInit)) {
            setFocused(input);
            input.setFocused(true);
            focusFieldOnInit = null;
        }
    }

    private void requestMap() {
        centerX = AtlasRaster.clampCenter(centerX, span);
        centerZ = AtlasRaster.clampCenter(centerZ, span * mapHeight / Math.max(1, mapWidth));
        hoverValid = false;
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
            if (pendingDeletePreset != null) {
                int textW = Math.max(120, w - 48);
                int lineStep = font.lineHeight + 3;
                List<String> lines = wrapLines(
                    Component.translatable("stratafront_wgo.editor.preset_delete_body", pendingDeletePreset).getString(), textW);
                int contentH = 30 + lines.size() * lineStep + 10 + 20 + 14;
                int boxTop = Math.max(32, (height - contentH) / 2);
                int boxBot = Math.min(height - 12, boxTop + contentH);
                int maxTextY = Math.max(boxTop + 34, boxBot - 36);
                graphics.fill(x + 12, boxTop, x + w - 12, boxBot, 0xff2b1c1c);
                graphics.fill(x + 12, boxTop, x + w - 12, boxTop + 2, 0xffff9696);
                graphics.fill(x + 12, boxBot - 1, x + w - 12, boxBot, 0xff8a4b38);
                Component delTitle = label("preset_delete_title");
                graphics.text(font, delTitle, x + 12, 12, 0xffff9696, false);
                drawClipped(graphics, delTitle, x + 20, boxTop + 11, w - 40, 0xffff9696);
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
                if (customPresets.isEmpty() && !libraryReadFailed) {
                    graphics.text(font, label("preset_empty"), x + 12, 112, MUTE, false);
                }
                int lastCustomPage = Math.max(0, (customPresets.size() - 1) / customPresetPageSize());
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
            int w = Math.min(mapWidth - 34, font.width(status));
            graphics.fill(MARGIN + 5, y - 3, MARGIN + 13 + w, y + 11, 0xd5152326);
            drawClipped(graphics, status, MARGIN + 9, y, w, PAPER);
        } else if (!mapToast.getString().isEmpty() && System.nanoTime() < mapToastUntilNanos) {
            int y = MAP_TOP + 8;
            int tw = Math.min(mapWidth - 36, font.width(mapToast) + 8);
            graphics.fill(MARGIN + 5, y - 3, MARGIN + 5 + tw, y + 11, 0xd5152326);
            drawClipped(graphics, mapToast, MARGIN + 9, y, tw - 8, ACCENT);
        }

        int base = MAP_TOP + mapHeight + 7;
        String legendKey = "legend." + layerKey(layer).substring(6);
        Component legend = label(legendKey);
        drawClipped(graphics, font.width(legend) <= mapWidth ? legend : label(legendKey + ".short"),
            MARGIN, base, mapWidth, MUTE);
        Component detail = label("hint");
        if (measureHasStart && layer != AtlasRaster.Layer.RELIEF_3D && (measureHasEnd || hoverValid)) {
            int x = measureHasEnd ? measureBx : hoverBlockX;
            int z = measureHasEnd ? measureBz : hoverBlockZ;
            int y = measureHasEnd ? measureBy : hoverBlockY;
            double distance = AtlasRaster.horizontalDistance(measureAx, measureAz, x, z);
            detail = formatDistanceComponent(distance, y - measureAy);
            if (font.width(detail) > mapWidth) {
                detail = Component.translatable("stratafront_wgo.editor.measure_short", Math.round(distance), y - measureAy);
            }
        } else if (font.width(detail) > mapWidth) {
            detail = label("hint_short");
        }
        drawClipped(graphics, detail, MARGIN, base + 11, mapWidth, PAPER);
        for (FieldLabel field : fields) {
            boolean highlighted = field.key().equals(highlightedField);
            if (highlighted) {
                graphics.fill(panelX + 2, field.y() - 3, panelX + 4, field.y() + font.lineHeight + 3, ACCENT);
            }
            drawClipped(graphics, field.title(), field.x(), field.y(), field.maxWidth(), highlighted ? ACCENT : PAPER);
        }
        boolean searching = !searchQuery.isBlank();
        if (searching) {
            if (searchMatches.isEmpty()) {
                drawClipped(graphics, label("search_no_results"), panelX + 6, biomeRowY + 4, panelWidth - 12, MUTE);
            } else if (searchPages > 1) {
                String page = (searchPage + 1) + " / " + searchPages;
                graphics.text(font, page, panelX + (panelWidth - font.width(page)) / 2, pagerY + 6, MUTE, false);
            }
        } else {
            if (tab == AtlasParameter.Tab.BIOMES) {
                int nameWidth = panelWidth - 60;
                String text = font.plainSubstrByWidth(biomeName(selected).getString(), nameWidth);
                graphics.text(font, text, panelX + (panelWidth - font.width(text)) / 2, biomeRowY + 6, ACCENT, false);
            }
            if (settingPages > 1) {
                String page = (settingPage + 1) + " / " + settingPages;
                graphics.text(font, page, panelX + (panelWidth - font.width(page)) / 2, pagerY + 6, MUTE, false);
            }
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
                int tw = Math.min(mapWidth - 12, font.width(tag));
                int tx = Math.clamp(pinX + 6, MARGIN + 4, right - tw - 6);
                int ty = Math.clamp(pinY - 10, MAP_TOP + 4, bottom - 14);
                graphics.fill(tx - 2, ty - 1, tx + tw + 2, ty + 10, 0xc8152326);
                drawClipped(graphics, tag, tx, ty, tw, 0xffffd54f);
            }
        }

        boolean hovering = mapReady() && layer != AtlasRaster.Layer.RELIEF_3D
            && insideMap(mouseX, mouseY) && mouseX >= mapX && mouseX < mapX + drawnWidth
            && mouseY >= mapY && mouseY < mapY + drawnHeight;
        int ix = 0;
        int iz = 0;
        int cursorBx = 0;
        int cursorBz = 0;
        TerrainEngine.Column cell = null;
        if (hovering) {
            ix = mapIndex(mouseX - mapX, drawnWidth, view.width());
            iz = mapIndex(mouseY - mapY, drawnHeight, view.height());
            cell = rendered.at(ix, iz);
            cursorBx = view.blockX(ix + 0.5);
            cursorBz = view.blockZ(iz + 0.5);
            hoverValid = true;
            hoverBlockX = cursorBx;
            hoverBlockY = Math.max(cell.height(), cell.waterLevel());
            hoverBlockZ = cursorBz;
        } else {
            hoverValid = false;
        }

        // Draw 2D map distance measurement line & markers
        if (layer != AtlasRaster.Layer.RELIEF_3D && measureHasStart) {
            int ax = mapScreenX(measureAx);
            int ay = mapScreenY(measureAz);
            graphics.enableScissor(MARGIN, MAP_TOP, right, bottom);
            drawMarker(graphics, ax, ay, 0xff76f0e6);
            if (measureHasEnd || hovering) {
                int bx = measureHasEnd ? mapScreenX(measureBx) : mouseX;
                int by = measureHasEnd ? mapScreenY(measureBz) : mouseY;
                drawDashedLine(graphics, ax, ay, bx, by, 0xff76f0e6);
                drawMarker(graphics, bx, by, 0xffffd54f);
            }
            graphics.disableScissor();
        }

        if (!hovering) {
            Component widthLabel = Component.translatable("stratafront_wgo.editor.width", (int) span);
            graphics.fill(MARGIN + 5, bottom - 17, MARGIN + 13 + font.width(widthLabel), bottom - 4, 0xbc152326);
            graphics.text(font, widthLabel, MARGIN + 9, bottom - 14, PAPER, false);
            return;
        }

        Component coordinates = Component.translatable("stratafront_wgo.editor.coordinates",
            cursorBx, cursorBz, cell.height());
        Component primaryTitle = biomeName(cell.biome());
        Component extra = Component.empty();
        int extraColor = 0xff9ad6df;
        if (layer == AtlasRaster.Layer.PROVINCES) {
            TerrainEngine.GeologicalProvince prov = rendered.provinceAt(ix, iz);
            if (prov != null) {
                extra = Component.translatable("stratafront_wgo.editor.province_label",
                    label(AtlasRaster.provinceKey(prov)));
                extraColor = 0xffe8d6a8;
            }
        } else if (layer == AtlasRaster.Layer.SLOPE) {
            extra = Component.translatable("stratafront_wgo.editor.slope_value",
                String.format(Locale.ROOT, "%.2f", cell.slope()),
                AtlasRaster.slopeDegrees(cell.slope()));
            extraColor = 0xfff0c47a;
        } else if (layer == AtlasRaster.Layer.WATER_DEPTH && cell.waterLevel() > cell.height()) {
            extra = Component.translatable("stratafront_wgo.editor.water_depth",
                cell.waterLevel() - cell.height(), cell.waterLevel());
        } else if (cell.waterfall()) {
            extra = Component.translatable("stratafront_wgo.editor.waterfall", cell.waterfallDrop());
        } else if (cell.waterLevel() > cell.height()) {
            extra = Component.translatable("stratafront_wgo.editor.water", cell.waterLevel());
        }

        int lines = 2 + (extra.getString().isEmpty() ? 0 : 1);
        int infoHeight = 4 + lines * 10;
        int y = mouseY > MAP_TOP + mapHeight / 2 ? MAP_TOP + 4 : bottom - 4 - infoHeight;
        int maxTextW = Math.max(font.width(coordinates), font.width(primaryTitle));
        if (!extra.getString().isEmpty()) maxTextW = Math.max(maxTextW, font.width(extra));
        int w = Math.min(mapWidth - (y == MAP_TOP + 4 ? 28 : 10), maxTextW + 8);
        graphics.fill(MARGIN + 5, y, MARGIN + 5 + w, y + infoHeight, 0xdd152326);
        int rowY = y + 3;
        drawClipped(graphics, primaryTitle, MARGIN + 9, rowY, w - 8, ACCENT);
        rowY += 10;
        drawClipped(graphics, coordinates, MARGIN + 9, rowY, w - 8, PAPER);
        if (!extra.getString().isEmpty()) {
            rowY += 10;
            drawClipped(graphics, extra, MARGIN + 9, rowY, w - 8, extraColor);
        }
        graphics.fill(mouseX - 1, mouseY, mouseX + 2, mouseY + 1, 0xccffffff);
        graphics.fill(mouseX, mouseY - 1, mouseX + 1, mouseY + 2, 0xccffffff);
    }

    private int mapScreenX(double worldX) {
        return MARGIN + mapWidth / 2 + (int) Math.round((worldX - centerX) * mapWidth / span);
    }

    private int mapScreenY(double worldZ) {
        return MAP_TOP + mapHeight / 2 + (int) Math.round((worldZ - centerZ) * mapWidth / span);
    }

    private static void drawMarker(GuiGraphicsExtractor graphics, int cx, int cy, int color) {
        graphics.fill(cx - 4, cy - 1, cx + 5, cy + 2, 0xff152326);
        graphics.fill(cx - 1, cy - 4, cx + 2, cy + 5, 0xff152326);
        graphics.fill(cx - 3, cy, cx + 4, cy + 1, color);
        graphics.fill(cx, cy - 3, cx + 1, cy + 4, color);
    }

    private void drawDashedLine(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int color) {
        var ticks = AtlasRaster.visibleTicks(x0, y0, x1, y1, MARGIN, MAP_TOP, mapWidth, mapHeight);
        for (int i = ticks.first(); i <= ticks.last(); i++) {
            double t = (double) i / ticks.count();
            int px = (int) Math.round(x0 + (x1 - x0) * t);
            int py = (int) Math.round(y0 + (y1 - y0) * t);
            graphics.fill(px - 1, py - 1, px + 1, py + 1, (i & 1) == 0 ? color : 0xaa152326);
        }
    }

    private static Component formatDistanceComponent(double blocks, int deltaY) {
        int rounded = (int) Math.round(blocks);
        String dyStr = (deltaY >= 0 ? "+" : "") + deltaY;
        if (rounded >= 1000) {
            return Component.translatable(
                "stratafront_wgo.editor.measure_distance_km",
                rounded,
                String.format(Locale.ROOT, "%.2f", blocks / 1000.0),
                dyStr
            );
        }
        return Component.translatable("stratafront_wgo.editor.measure_distance", rounded, dyStr);
    }

    private void drawClipped(GuiGraphicsExtractor graphics, Component text, int x, int y, int maxWidth, int color) {
        graphics.text(font, font.plainSubstrByWidth(text.getString(), maxWidth), x, y, color, false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!presetChooser && event.button() == InputConstants.MOUSE_BUTTON_RIGHT
            && insideMap(event.x(), event.y()) && layer != AtlasRaster.Layer.RELIEF_3D) {
            if (!mapReady()) return true;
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
                update(settings.withOption(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM, 0)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_X, 0)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_Z, 0));
            } else {
                update(settings.withOption(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM, 1)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_X, bx)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_Z, bz));
            }
            return true;
        }
        if (!presetChooser && event.button() == InputConstants.MOUSE_BUTTON_LEFT
            && insideMap(event.x(), event.y())) {
            if ((event.hasShiftDown() || measureMode) && layer != AtlasRaster.Layer.RELIEF_3D) {
                if (!mapReady()) return true;
                AtlasRaster.View view = rendered.view();
                int ix = mapIndex(event.x() - MARGIN, mapWidth, view.width());
                int iz = mapIndex(event.y() - MAP_TOP, mapHeight, view.height());
                TerrainEngine.Column c = rendered.at(ix, iz);
                setMeasurePoint(view.blockX(ix + 0.5), Math.max(c.height(), c.waterLevel()), view.blockZ(iz + 0.5));
                setFocused(null);
                rebuildWidgets();
                return true;
            }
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
        centerX = centerX - dx * blockPerPixel;
        centerZ = centerZ - dy * blockPerPixel;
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
    public boolean keyPressed(KeyEvent event) {
        if (!presetChooser && searchBox != null && searchBox.isFocused()) {
            if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
                if (!searchMatches.isEmpty()) {
                    jumpToParameter(searchMatches.getFirst());
                    return true;
                }
            }
            if (event.key() == InputConstants.KEY_ESCAPE && !searchQuery.isBlank()) {
                clearSearch();
                return true;
            }
        }
        if (!presetChooser && !(getFocused() instanceof EditBox)) {
            if (event.key() == InputConstants.KEY_C || event.isCopy()) {
                copyMapCoordinates();
                return true;
            }
            if (event.key() == InputConstants.KEY_M) {
                toggleMeasureMode();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (!presetChooser && scrollY != 0 && x >= panelX && y >= MAP_TOP && y < height - 27) {
            if (!searchQuery.isBlank() && searchPages > 1) {
                pageSearch(scrollY > 0 ? -1 : 1);
                return true;
            }
            if (settingPages > 1) {
                pageSettings(scrollY > 0 ? -1 : 1);
                return true;
            }
        }
        if (presetChooser || !insideMap(x, y) || scrollY == 0) return super.mouseScrolled(x, y, scrollX, scrollY);
        double oldSpan = span;
        span = Math.clamp(span * Math.pow(0.73, scrollY), 192, 65536);
        centerX = centerX + ((x - MARGIN) / mapWidth - 0.5) * (oldSpan - span);
        centerZ = centerZ + (y - MAP_TOP - mapHeight * 0.5) / mapWidth * (oldSpan - span);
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
        if (pendingDeletePreset != null) {
            pendingDeletePreset = null;
            rebuildWidgets();
            return;
        }
        if (renamingPreset != null) {
            renamingPreset = null;
            presetName = "";
            rebuildWidgets();
            return;
        }
        if (!presetChooser && (measureMode || measureHasStart)) {
            measureMode = false;
            measureHasStart = false;
            measureHasEnd = false;
            rebuildWidgets();
            return;
        }
        if (!presetChooser && !searchQuery.isBlank()) {
            clearSearch();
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

    private record FieldLabel(FieldKey key, Component title, int x, int y, int maxWidth) {}
}
