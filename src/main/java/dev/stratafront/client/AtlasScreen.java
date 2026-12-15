package dev.stratafront.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.stratafront.Stratafront;
import dev.stratafront.client.AtlasParameterSearch.FieldKey;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.world.StrataGenerator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.input.CharacterEvent;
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
    private static final Identifier COMPARE_TEXTURE = Stratafront.id("atlas_compare_map");
    private static final ExecutorService ATLAS_WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Stratafront atlas");
        thread.setDaemon(true);
        return thread;
    });

    // On the client thread only. Reopening Customize after Apply reuses this particular
    // generator. Keep its reversible base out of saved worlds, and never cache by value/seed.
    private static final Map<StrataGenerator, AtlasLivingEffects> APPLIED_EFFECTS = new WeakHashMap<>();

    static void recordAppliedEffects(StrataGenerator generator, AtlasLivingEffects effects) {
        if (generator != null && effects != null) {
            APPLIED_EFFECTS.put(generator, effects);
        }
    }
    private final CreateWorldScreen parent;
    private final StrataGenerator generator;
    private final long seed;
    private TerrainSettings settings;
    private AtlasLivingEffects effects;
    private Checkbox livingCheck;
    private Checkbox waterWindCheck;
    private final AtlasPresetHistory presetHistory = new AtlasPresetHistory();
    private Button historyButton;
    private AtlasHeightTier heightTier;
    private BiomeKind selected = BiomeKind.PLAINS;
    private AtlasRaster.Layer layer = AtlasRaster.Layer.BIOMES;
    private AtlasParameter.Tab tab = AtlasParameter.Tab.CLIMATE;
    private final Map<FieldKey, String> drafts = new HashMap<>();
    private final NavigableSet<FieldKey> invalid = new TreeSet<>(AtlasParameterSearch.FIELD_ORDER);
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
    private Button validationButton;
    private FieldKey lastInvalidTarget;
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
    private CompletableFuture<RenderResult> pending;
    private AtlasRaster.Raster rendered;
    private TerrainEngine previewTerrain;
    private boolean texturePresent;
    private boolean compareMode;
    private boolean compareDiffView = true;
    private double compareSplit = AtlasCompare.DEFAULT_SPLIT;
    private boolean dividerDrag;
    private int compareOptionIndex;
    private AtlasLivingEffects compareSnapshot;
    private List<CompareOption> compareOptions = List.of();
    private List<AtlasCompare.Difference> compareDiffs = List.of();
    private int compareDiffPage;
    private int compareDiffPages;
    private AtlasRaster.Raster compareRendered;
    private TerrainEngine compareTerrain;
    private boolean compareTexturePresent;
    private boolean renderError;
    private boolean measureMode;
    private AtlasCompare.Hit measureStart;
    private AtlasCompare.Hit measureEnd;
    private AtlasProfileOverlay elevation;
    private Button sectionButton;
    private AtlasSectionPanel section;
    private AtlasCompare.Hit hover;
    private boolean hoveringSky;
    private Component mapToast = Component.empty();
    private long mapToastUntilNanos;
    private boolean navigationOpen;
    private boolean suppressNavigationKey;
    private String navigationDraft = "";
    private EditBox navigationInput;
    private Button navigationSubmit;
    private AtlasNavigation.Result navigationResult;
    private AtlasNavigation.Point navigationTarget;

    public AtlasScreen(CreateWorldScreen parent, WorldCreationContext context) {
        super(label("title"));
        this.parent = parent;
        this.generator = (StrataGenerator) context.selectedDimensions().overworld();
        this.settings = generator.settings();
        this.effects = APPLIED_EFFECTS.get(generator);
        if (effects == null) {
            var worldType = parent.getUiState().getWorldType();
            var preset = worldType == null ? null : worldType.preset();
            boolean fresh = preset != null && preset.unwrapKey().filter(Stratafront.PRESET::equals).isPresent()
                && preset.value().overworld().map(LevelStem::generator).orElse(null) == generator;
            effects = AtlasLivingEffects.initial(settings, fresh);
        }
        this.heightTier = context.selectedDimensions().get(LevelStem.OVERWORLD)
            .flatMap(stem -> stem.type().unwrapKey())
            .map(ResourceKey::identifier)
            .filter(id -> Stratafront.id(id.getPath()).equals(id))
            .map(id -> AtlasHeightTier.fromDimensionPath(id.getPath()))
            .orElse(AtlasHeightTier.STANDARD);
        this.selectedPreset = detectPreset(effects.base(), this.heightTier);
        this.seed = context.options().seed();
    }

    @Override
    protected void init() {
        fields.clear();
        sectionButton = null;
        livingCheck = null;
        waterWindCheck = null;
        historyButton = null;
        validationButton = null;
        if (invalid.isEmpty()) lastInvalidTarget = null;
        if (presetChooser) {
            initPresets();
            return;
        }
        int previousWidth = mapWidth;
        int previousHeight = mapHeight;
        boolean diffMode = compareMode && compareDiffView;
        boolean biome = !diffMode && tab == AtlasParameter.Tab.BIOMES;
        boolean searching = !diffMode && !searchQuery.isBlank();
        AtlasParameterSearch.EditorLayout layout = AtlasParameterSearch.computeLayout(
            width, height, biome || diffMode, searching);
        // Use the two gutters on narrow screens. Keep the map and all its hit coordinates fixed.
        int extra = Math.clamp(font.width(label("local_boulders")) + boulderToggleWidth() + 4
            - layout.controlsWidth(), 0, 12);
        panelWidth = layout.panelWidth() + extra;
        panelX = layout.panelX() - extra / 2;
        mapWidth = layout.mapWidth();
        mapHeight = layout.mapHeight();
        biomeRowY = layout.biomeRowY();
        pagerY = layout.pagerY();
        if (section != null) {
            if (previousWidth == mapWidth && previousHeight == mapHeight) {
                var box = AtlasSectionPanel.layout(width, height);
                sectionButton = button(box.backX(), box.y() + 5, box.backWidth(), label("section.back"), this::onClose);
                return;
            }
            // The samples refer to the old pixel grid. Resize returns to the ruler, not a rescaled forecast.
            discardSection();
        }
        if (navigationOpen) {
            initNavigation();
            if (mapWidth != previousWidth || mapHeight != previousHeight) requestMap();
            return;
        }
        var nav = AtlasNavigation.header(width, font.width(getTitle()), font.width(seedLabel()));
        if (measureEnd != null && layer != AtlasRaster.Layer.RELIEF_3D) {
            // Reuse the title slot. Even at 320 x 240 this leaves G and the full seed in place.
            sectionButton = addRenderableWidget(Button.builder(label(compareMode ? "section.open_a" : "section.open"),
                ignored -> openSection()).bounds(MARGIN, 3, font.width(getTitle()), 18)
                .tooltip(Tooltip.create(label("section.help"))).build());
            sectionButton.active = sectionAvailable();
        }
        Component title = label("navigate");
        if (font.width(title) + 8 > nav.width()) title = Component.literal(nav.width() >= 48 ? "X Z [G]" : "G");
        addRenderableWidget(Button.builder(title, ignored -> openNavigation())
            .bounds(nav.x(), 3, nav.width(), 18).tooltip(Tooltip.create(label("navigate.help"))).build());
        if (compareMode) {
            refreshCompareState();
        }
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
        if (compareMode) {
            Component toggleText = compareDiffView
                ? label("compare_edit")
                : Component.translatable("stratafront_wgo.editor.compare_diffs", compareDiffs.size());
            button(panelX, 74, half, toggleText, () -> {
                compareDiffView = !compareDiffView;
                if (compareDiffView) compareDiffPage = 0;
                rebuildWidgets();
            });
        } else {
            var summary = AtlasEditorTools.summarize(settings, heightTier, effects.enabled());
            button(panelX, 74, half, label("presets"), () -> {
                presetChooser = true;
                presetPage = 0;
                renamingPreset = null;
                pendingDeletePreset = null;
                presetStatus = Component.empty();
                if (customPresetTab) readPresets();
                rebuildWidgets();
            }).setTooltip(Tooltip.create(Component.translatable(
                "stratafront_wgo.editor.profile_summary",
                summary.heightBlocks(), summary.minY(), summary.maxY(),
                summary.peakBlocks(), summary.modifiedParameters())));
        }
        button(panelX + half + 4, 74, panelWidth - half - 4,
            Component.translatable("stratafront_wgo.editor.world_height", heightTier.height()), () -> {
            presetHistory.invalidate();
            heightTier = heightTier.next();
            selectedPreset = detectPreset(effects.base(), heightTier);
            requestMap();
            rebuildWidgets();
        }).setTooltip(Tooltip.create(Component.translatable(
            heightTier.tooltipKey(), heightTier.minY(), heightTier.maxY(), heightTier.height())));

        int footer = layout.footerY();
        AtlasParameterSearch.MapFooterLayout mapFooter = AtlasParameterSearch.computeMapFooter(MARGIN, mapWidth);
        button(mapFooter.center().x(), footer, mapFooter.center().width(), label("center"), () -> {
            navigationTarget = null;
            centerX = 0;
            centerZ = 0;
            span = MAP_DEFAULT_SPAN;
            requestMap();
        });
        boolean measuringNow = measureMode || measureStart != null;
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
        Component compareBase = label(mapFooter.compact() ? "compare_short" : "compare");
        Button compareBtn = button(
            mapFooter.compare().x(),
            footer,
            mapFooter.compare().width(),
            compareMode ? Component.literal("✓ ").append(compareBase) : compareBase,
            this::toggleCompareMode
        );
        compareBtn.setTooltip(Tooltip.create(label("compare.help")));
        button(mapFooter.cancel().x(), footer, mapFooter.cancel().width(), label("cancel"), this::onClose);
        button(panelX, footer, half, label("reset"), this::reset)
            .setTooltip(Tooltip.create(Component.translatable("stratafront_wgo.editor.reset_tab.help", label(tab.key()))));
        applyButton = button(panelX + half + 4, footer, panelWidth - half - 4, label("apply"), this::apply);
        int controlsX = layout.controlsX() - extra / 2;
        int controlsWidth = layout.controlsWidth() + extra;
        validationButton = addRenderableWidget(Button.builder(Component.empty(), ignored -> jumpToInvalid())
            .bounds(controlsX, layout.validationY(), controlsWidth, AtlasParameterSearch.VALIDATION_HEIGHT)
            .build());
        refreshValidationGuide();

        int startY = layout.fieldsStartY();
        int row = layout.rowHeight();
        int fit = layout.fit();
        if (diffMode) {
            searchBox = null;
            searchMatches = List.of();
            searchPages = 0;
            settingPages = 0;
            int navW = 18;
            int targetW = Math.max(24, controlsWidth - navW * 2 - 4);
            CompareOption target = activeCompareOption();
            addRenderableWidget(Button.builder(Component.literal("‹"), ignored -> cycleCompareTarget(-1))
                .bounds(controlsX, layout.searchY(), navW, layout.searchHeight())
                .tooltip(Tooltip.create(label("compare_prev")))
                .build());
            String bTitle = font.plainSubstrByWidth("B: " + target.label().getString(), targetW - 8);
            addRenderableWidget(Button.builder(Component.literal(bTitle), ignored -> cycleCompareTarget(1))
                .bounds(controlsX + navW + 2, layout.searchY(), targetW, layout.searchHeight())
                .tooltip(Tooltip.create(Component.translatable(
                    "stratafront_wgo.editor.compare_pinned",
                    Long.toString(seed), heightTier.height(), compareDiffs.size())))
                .build());
            addRenderableWidget(Button.builder(Component.literal("›"), ignored -> cycleCompareTarget(1))
                .bounds(controlsX + navW + 2 + targetW + 2, layout.searchY(), navW, layout.searchHeight())
                .tooltip(Tooltip.create(label("compare_next")))
                .build());

            int actHalf = (controlsWidth - 4) / 2;
            button(controlsX, biomeRowY, actHalf, label("compare_snap"), this::snapshotCurrentToCompare)
                .setTooltip(Tooltip.create(label("compare_snap.help")));
            var adopt = button(controlsX + actHalf + 4, biomeRowY, controlsWidth - actHalf - 4,
                label("compare_adopt"), this::adoptCompareTarget);
            adopt.active = invalid.isEmpty();
            adopt.setTooltip(Tooltip.create(label(adopt.active ? "compare_adopt.help" : "invalid_number")));

            compareDiffPages = Math.max(1, (compareDiffs.size() + fit - 1) / fit);
            compareDiffPage = Math.min(compareDiffPage, compareDiffPages - 1);
            for (int i = compareDiffPage * fit; i < Math.min(compareDiffs.size(), (compareDiffPage + 1) * fit); i++) {
                AtlasCompare.Difference diff = compareDiffs.get(i);
                Component fullLine = formatDifference(diff);
                String clipped = font.plainSubstrByWidth(fullLine.getString(), controlsWidth - 8);
                Button diffBtn = Button.builder(Component.literal(clipped), ignored -> jumpToDifference(diff))
                    .bounds(controlsX, startY, controlsWidth, row - 2)
                    .tooltip(Tooltip.create(fullLine))
                    .build();
                addRenderableWidget(diffBtn);
                startY += row;
            }
            if (compareDiffPages > 1) {
                button(controlsX, pagerY, 24, Component.literal("‹"), () -> pageCompareDiffs(-1)).active = compareDiffPage > 0;
                button(controlsX + controlsWidth - 24, pagerY, 24, Component.literal("›"), () -> pageCompareDiffs(1))
                    .active = compareDiffPage + 1 < compareDiffPages;
            }
            if (mapWidth != previousWidth || mapHeight != previousHeight || revision == 0) requestMap();
            return;
        }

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
                parameterField(parameters.get(i), controlsX, startY, controlsWidth, row);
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

    private Component seedLabel() {
        return Component.translatable("stratafront_wgo.editor.seed", Long.toString(seed));
    }

    private void openNavigation() {
        mapDrag = mapPanning = dividerDrag = false;
        navigationDraft = "";
        navigationOpen = true;
        rebuildWidgets();
    }

    private void initNavigation() {
        var dialog = AtlasNavigation.dialog(width, height);
        navigationInput = new EditBox(font, dialog.left(), dialog.inputY(), dialog.contentWidth(), 19,
            label("navigate_title"));
        // Keep the text limit above the parser limit so an oversized paste cannot become a valid prefix.
        navigationInput.setMaxLength(256);
        navigationInput.setHint(Component.literal("53760 -53760"));
        navigationInput.setValue(navigationDraft);
        addRenderableWidget(navigationInput);
        button(dialog.left(), dialog.buttonsY(), dialog.buttonWidth(), label("cancel"), this::closeNavigation);
        navigationSubmit = button(dialog.left() + dialog.buttonWidth() + 6, dialog.buttonsY(),
            dialog.buttonWidth(), label("navigate_go"), this::submitNavigation);
        navigationInput.setResponder(this::validateNavigation);
        validateNavigation(navigationDraft);
        setFocused(navigationInput);
        navigationInput.setFocused(true);
    }

    private void validateNavigation(String text) {
        navigationDraft = text;
        navigationResult = AtlasNavigation.parse(text, AtlasNavigation.limits(span, mapWidth, mapHeight));
        navigationSubmit.active = navigationResult.valid();
        navigationInput.setTextColor(navigationResult.valid() || text.isBlank() ? PAPER : 0xffffa2a3);
    }

    private void submitNavigation() {
        validateNavigation(navigationInput.getValue());
        if (!navigationResult.valid()) return;
        navigationTarget = navigationResult.point();
        centerX = navigationTarget.x();
        centerZ = navigationTarget.z();
        requestMap();
        closeNavigation();
    }

    private void closeNavigation() {
        navigationOpen = suppressNavigationKey = false;
        navigationDraft = "";
        navigationInput = null;
        navigationSubmit = null;
        navigationResult = null;
        rebuildWidgets();
    }

    private void drawNavigation(GuiGraphicsExtractor graphics) {
        var dialog = AtlasNavigation.dialog(width, height);
        int x = dialog.left(), y = dialog.y(), w = dialog.contentWidth();
        graphics.fill(dialog.x(), y, dialog.x() + dialog.width(), y + dialog.height(), PANEL);
        graphics.fill(dialog.x(), y, dialog.x() + dialog.width(), y + 2, ACCENT);
        drawClipped(graphics, label("navigate_title"), x, y + 11, w, PAPER);
        drawClipped(graphics, label("navigate_note"), x, y + 26, w, MUTE);
        graphics.text(font, "X Z     /     X Y Z     /     /tp @s X Y Z", x, y + 41, ACCENT, false);
        var limits = AtlasNavigation.limits(span, mapWidth, mapHeight);
        Component status;
        int color;
        if (navigationResult.valid()) {
            var target = navigationResult.point();
            status = Component.translatable("stratafront_wgo.editor.navigate_marker", target.x(), target.z());
            color = ACCENT;
        } else {
            status = navigationResult.issue() == AtlasNavigation.Issue.FORMAT
                ? label("navigate_format")
                : Component.translatable("stratafront_wgo.editor.navigate_limit", limits.x(), limits.z());
            color = navigationResult.issue() == AtlasNavigation.Issue.EMPTY ? MUTE : 0xffffa2a3;
        }
        drawClipped(graphics, status, x, y + 81, w, color);
        drawClipped(graphics, label("navigate_preview"), x, y + 97, w, MUTE);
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

    private void refreshValidationGuide() {
        boolean valid = invalid.isEmpty();
        applyButton.active = valid;
        if (valid) lastInvalidTarget = null;
        if (validationButton == null) return;
        validationButton.visible = validationButton.active = !valid;
        if (valid) return;
        FieldKey next = AtlasParameterSearch.nextInvalid(invalid, lastInvalidTarget);
        Component title = label(next.parameter().key());
        if (next.biome() != null) title = title.copy().append(" · ").append(biomeName(next.biome()));
        validationButton.setMessage(Component.translatable("stratafront_wgo.editor.jump_invalid", invalid.size())
            .withStyle(style -> style.withColor(0xffa2a3)));
        validationButton.setTooltip(Tooltip.create(Component.translatable(
            "stratafront_wgo.editor.jump_invalid.help", label(next.parameter().tab().key()), title)));
    }

    private void jumpToInvalid() {
        FieldKey target = AtlasParameterSearch.nextInvalid(invalid, lastInvalidTarget);
        if (target == null) return;
        lastInvalidTarget = target;
        presetChooser = false;
        if (compareMode) compareDiffView = false;
        if (target.biome() != null) selected = target.biome();
        jumpToParameter(target.parameter());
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
        if (compareMode) compareDiffView = false;
        rebuildWidgets();
    }

    private void toggleCompareMode() {
        hover = null;
        hoveringSky = false;
        if (compareMode) {
            compareMode = false;
            dividerDrag = false;
            compareRendered = null;
            if (compareTexturePresent) {
                minecraft.getTextureManager().release(COMPARE_TEXTURE);
                compareTexturePresent = false;
            }
            if (!mapReady()) requestMap();
            else refreshElevation();
            rebuildWidgets();
            return;
        }
        compareMode = true;
        compareDiffView = true;
        compareDiffPage = 0;
        dividerDrag = false;
        loadCompareOptions(true);
        refreshCompareState();
        requestMap();
        rebuildWidgets();
    }

    private void loadCompareOptions(boolean pickInitialDifferent) {
        List<CompareOption> built = new ArrayList<>();
        if (compareSnapshot != null) {
            built.add(new CompareOption(label("compare_snapshot_name"), compareSnapshot));
        }
        for (AtlasPreset preset : AtlasPreset.values()) {
            built.add(new CompareOption(Component.translatable(preset.titleKey()), preset.settings()));
        }
        try {
            for (AtlasPresetLibrary.Entry entry : presetLibrary.read()) {
                built.add(new CompareOption(Component.literal(entry.name()), entry.preset().effects()));
            }
        } catch (IOException ignored) {
            // Keep built-in comparison variants available even if the custom library cannot be read.
        }
        compareOptions = List.copyOf(built);
        if (pickInitialDifferent && !compareOptions.isEmpty()) {
            int picked = 0;
            for (int i = 0; i < compareOptions.size(); i++) {
                if (!compareOptions.get(i).settings().sameParametersAs(settings)) {
                    picked = i;
                    break;
                }
            }
            compareOptionIndex = picked;
        } else if (!compareOptions.isEmpty()) {
            compareOptionIndex = Math.floorMod(compareOptionIndex, compareOptions.size());
        } else {
            compareOptionIndex = 0;
        }
    }

    private CompareOption activeCompareOption() {
        if (compareOptions.isEmpty()) loadCompareOptions(true);
        if (compareOptions.isEmpty()) {
            return new CompareOption(Component.translatable(AtlasPreset.STRATAFRONT.titleKey()), AtlasPreset.STRATAFRONT.settings());
        }
        return compareOptions.get(Math.floorMod(compareOptionIndex, compareOptions.size()));
    }

    private void refreshCompareState() {
        if (compareOptions.isEmpty()) loadCompareOptions(true);
        compareDiffs = AtlasCompare.diff(settings, activeCompareOption().settings());
    }

    private void cycleCompareTarget(int delta) {
        if (compareOptions.isEmpty()) loadCompareOptions(true);
        if (compareOptions.isEmpty()) return;
        compareOptionIndex = Math.floorMod(compareOptionIndex + delta, compareOptions.size());
        compareDiffPage = 0;
        refreshCompareState();
        requestMap();
        rebuildWidgets();
    }

    private void snapshotCurrentToCompare() {
        compareSnapshot = effects;
        loadCompareOptions(false);
        compareOptionIndex = 0;
        compareDiffPage = 0;
        refreshCompareState();
        requestMap();
        rebuildWidgets();
    }

    private void adoptCompareTarget() {
        if (!invalid.isEmpty()) return;
        var target = activeCompareOption().effects();
        presetHistory.invalidate();
        restoreSelection(new AtlasPresetHistory.State(target.withBase(
            target.base().withAlgorithmVersion(TerrainSettings.CURRENT_ALGORITHM_VERSION)), heightTier, Map.of()));
        rebuildWidgets();
    }

    private void pageCompareDiffs(int direction) {
        int page = Math.clamp(compareDiffPage + direction, 0, Math.max(0, compareDiffPages - 1));
        if (page == compareDiffPage) return;
        compareDiffPage = page;
        rebuildWidgets();
    }

    private void jumpToDifference(AtlasCompare.Difference diff) {
        if (diff.biome() != null) selected = diff.biome();
        compareDiffView = false;
        jumpToParameter(diff.parameter());
    }

    private Component formatDifference(AtlasCompare.Difference diff) {
        String name = label(diff.parameter().key()).getString();
        if (diff.biome() != null) {
            name = name + " (" + biomeName(diff.biome()).getString() + ")";
        }
        if (diff.parameter().isToggle() || diff.parameter().woodlandWeight(diff.biome())
                && (diff.leftValue() > 0) != (diff.rightValue() > 0)) {
            return Component.literal(name + ": ").append(onOff(diff.leftValue() > 0))
                .append(" → ").append(onOff(diff.rightValue() > 0));
        }
        return Component.literal(name + ": "
            + AtlasCompare.formatNumber(diff.leftValue()) + " → "
            + AtlasCompare.formatNumber(diff.rightValue()));
    }

    private Component currentVariantLabel() {
        Component title = selectedPreset != null
            ? Component.translatable(selectedPreset.titleKey())
            : label("compare_custom_name");
        return effects.enabled() ? title.copy().append(label("living_badge")) : title;
    }

    private boolean compareReady() {
        return compareMode && mapReady() && compareRendered != null && compareTexturePresent;
    }

    private void cycleLayer(int delta) {
        AtlasRaster.Layer[] layers = AtlasRaster.Layer.values();
        selectLayer(layers[Math.floorMod(layer.ordinal() + delta, layers.length)]);
    }

    private void selectLayer(AtlasRaster.Layer next) {
        if (layer == next) return;
        layer = next;
        hover = null;
        hoveringSky = false;
        WorldBounds bounds = heightTier.toWorldBounds();
        boolean leftFresh = rendered != null && previewTerrain != null
            && previewTerrain.settings().equals(settings) && previewTerrain.bounds().equals(bounds)
            && pending == null && revision == scheduledRevision
            && Math.abs(rendered.view().x() - centerX) < 1e-6
            && Math.abs(rendered.view().z() - centerZ) < 1e-6
            && Math.abs(rendered.view().span() - span) < 1e-6;
        if (compareMode) {
            TerrainSettings rightSettings = activeCompareOption().settings();
            boolean rightFresh = compareRendered != null && compareTerrain != null
                && compareTerrain.settings().equals(rightSettings) && compareTerrain.bounds().equals(bounds);
            if (leftFresh && rightFresh) {
                var recolored = AtlasCompare.recolorPair(
                    new AtlasCompare.Pair(rendered, compareRendered), previewTerrain, compareTerrain, layer);
                install(new RenderResult(recolored.left(), recolored.right(), true));
            } else {
                requestMap();
            }
        } else if (leftFresh) {
            install(new RenderResult(AtlasRaster.recolor(rendered, previewTerrain, layer), null, false));
        } else {
            requestMap();
        }
        rebuildWidgets();
    }

    private void toggleMeasureMode() {
        discardSection();
        if (measureMode || measureStart != null) {
            measureMode = false;
            measureStart = measureEnd = null;
            elevation = null;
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

    private AtlasCompare.Hit pickMap(double mouseX, double mouseY) {
        if (!mapReady() || (compareMode && !compareReady())) return null;
        return AtlasCompare.pick(rendered, compareMode ? compareRendered : null, compareSplit,
            mapWidth, mapHeight, mouseX - MARGIN, mouseY - MAP_TOP);
    }

    private void copyMapCoordinates() {
        if (!mapReady() || hoveringSky) return;
        AtlasCompare.Hit point = hover;
        if (point == null && layer != AtlasRaster.Layer.RELIEF_3D) {
            point = measureEnd != null ? measureEnd : measureStart;
        }
        int tx = point == null ? (int) Math.round(centerX) : point.blockX();
        int tz = point == null ? (int) Math.round(centerZ) : point.blockZ();
        int ty = point == null ? AtlasRaster.teleportY(previewTerrain, tx, tz)
            : point.teleportY(previewTerrain, compareReady() ? compareTerrain : null);
        String cmd = AtlasRaster.formatTeleportCommand(tx, ty, tz);
        minecraft.keyboardHandler.setClipboard(cmd);
        mapToast = Component.translatable("stratafront_wgo.editor.coords_copied", cmd);
        mapToastUntilNanos = System.nanoTime() + 2_500_000_000L;
    }

    private void setMeasurePoint(AtlasCompare.Hit point) {
        if (measureStart == null || measureEnd != null) {
            measureStart = point;
            measureEnd = null;
        } else {
            measureEnd = point;
        }
        refreshElevation();
    }

    /** Only complete 2D rasters are sampled. Hover and divider drag merely draw the cached traces. */
    private void refreshElevation() {
        discardSection();
        var profile = compareMode && compareRendered == null ? null
            : AtlasProfile.sample(rendered, compareMode ? compareRendered : null, measureStart, measureEnd);
        elevation = profile == null ? null : new AtlasProfileOverlay(profile, mapWidth, mapHeight);
    }

    private boolean sectionAvailable() {
        if (presetChooser || navigationOpen || section != null || !invalid.isEmpty()
                || !mapReady() || elevation == null || layer == AtlasRaster.Layer.RELIEF_3D) return false;
        // Two formerly distinct clicks can land in the same cell after zooming out.
        var path = AtlasProfile.path(rendered.view(), measureStart, measureEnd);
        return path != null && path.size() > 1;
    }

    private void openSection() {
        if (!sectionAvailable()) return;
        // Even when a click was on B, use the whole left raster and its own engine. No new terrain or chunks.
        var input = AtlasSection.capture(rendered, measureStart, measureEnd, previewTerrain);
        if (input == null) return;
        mapDrag = mapPanning = dividerDrag = false;
        hover = null;
        section = new AtlasSectionPanel(input, ATLAS_WORKER, compareMode);
        rebuildWidgets();
    }

    private void discardSection() {
        if (section != null) {
            section.close(minecraft.getTextureManager());
            section = null;
        }
    }

    private void pageSettings(int direction) {
        int page = Math.clamp(settingPage + direction, 0, settingPages - 1);
        if (page == settingPage) return;
        settingPage = page;
        rebuildWidgets();
    }

    private void addPresetHeader(int gridWidth) {
        Component undo = label("history.undo");
        Component redo = label("history.redo");
        int historyWidth = Math.max(font.width(undo), font.width(redo)) + 14;
        int right = (width + gridWidth) / 2;
        int available = gridWidth - font.width(label("preset_picker_title")) - historyWidth - 20;
        Component title = label("living_effects");
        if (font.width(title) + Checkbox.getBoxSize(font) + 4 > available) title = label("living_short");
        livingCheck = Checkbox.builder(title, font)
            .pos(0, 7).selected(effects.enabled())
            .tooltip(Tooltip.create(label("living_effects.help")))
            .onValueChange((box, enabled) -> {
                if (enabled != effects.enabled()) {
                    presetHistory.invalidate();
                    replaceState(effects.toggle());
                    refreshHistoryButton();
                }
            }).build();
        livingCheck.setX(right - livingCheck.getWidth());
        addRenderableWidget(livingCheck);
        historyButton = addRenderableWidget(Button.builder(undo, ignored -> reversePreset())
            .bounds(livingCheck.getX() - historyWidth - 8, 6, historyWidth, 17).build());
        refreshHistoryButton();
    }

    private void refreshHistoryButton() {
        var target = presetHistory.target();
        historyButton.setMessage(label(presetHistory.redo() ? "history.redo" : "history.undo"));
        historyButton.active = target != null && invalid.isEmpty();
        Component hint;
        if (!invalid.isEmpty()) {
            hint = label("history.invalid");
        } else if (target == null) {
            hint = label(presetHistory.edited() ? "history.edited" : "history.empty");
        } else {
            var preset = detectPreset(target.effects().base(), target.height());
            Component name = preset == null ? label("preset_custom_active") : Component.translatable(preset.titleKey());
            hint = Component.translatable(presetHistory.redo()
                ? "stratafront_wgo.editor.history.redo_to" : "stratafront_wgo.editor.history.undo_to",
                name, target.height().height(), onOff(target.effects().enabled()));
        }
        historyButton.setTooltip(Tooltip.create(hint));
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
            }).active = invalid.isEmpty();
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
        addPresetHeader(gridWidth);
        int columnWidth = (gridWidth - 8) / 2;
        button(x0, 29, columnWidth, label("preset_builtin"), () -> selectPresetTab(false)).active = customPresetTab;
        button(x0 + columnWidth + 8, 29, columnWidth, label("preset_custom"), () -> selectPresetTab(true)).active = !customPresetTab;
        Component tracesTitle = label("water_wind_traces");
        if (font.width(tracesTitle) + Checkbox.getBoxSize(font) + 8 > gridWidth) tracesTitle = label("water_wind_traces_short");
        waterWindCheck = Checkbox.builder(tracesTitle, font)
            .pos(x0, 53).selected(effects.base().waterWindTracesEnabled())
            .tooltip(Tooltip.create(label("water_wind_traces.help")))
            .onValueChange((box, enabled) -> {
                if (enabled != effects.base().waterWindTracesEnabled()) {
                    presetHistory.invalidate();
                    replaceState(effects.withBase(effects.base().withOption(WorldOption.WATER_WIND_TRACES, enabled ? 1 : 0)));
                    refreshHistoryButton();
                }
            }).build();
        addRenderableWidget(waterWindCheck);
        int footerY = height - 31;
        int sideBtnW = Math.min(86, (gridWidth - 16) / 4);
        int customBtnW = gridWidth - sideBtnW * 2 - 12;
        button(x0, footerY, sideBtnW, label("cancel"), () -> minecraft.gui.setScreen(parent));
        if (invalid.isEmpty()) {
            button(x0 + sideBtnW + 6, footerY, customBtnW, label("open_atlas_custom"), () -> {
                presetChooser = false;
                requestMap();
                rebuildWidgets();
            }).setTooltip(Tooltip.create(label("open_atlas_custom.help")));
        } else {
            validationButton = button(x0 + sideBtnW + 6, footerY, customBtnW, Component.empty(), this::jumpToInvalid);
        }
        applyButton = button(x0 + sideBtnW + 6 + customBtnW + 6, footerY, sideBtnW, label("apply"), this::apply);
        refreshValidationGuide();
        if (!customPresetTab) {
            AtlasPreset[] presets = AtlasPreset.values();
            int reservedBottom = height >= 265 ? 104 : 44;
            int perPage = Math.max(2, (height - 75 - reservedBottom) / 23 * 2);
            if (presets.length > perPage) {
                reservedBottom = height >= 290 ? 128 : 66;
                perPage = Math.max(2, (height - 75 - reservedBottom) / 23 * 2);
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
                Button b = button(x0 + (i % 2) * (columnWidth + 8), 75 + (i / 2) * 23, columnWidth, title, () -> {
                    if (preset.hasHeavyWarning() && selectedPreset != preset) {
                        pendingWarningPreset = preset;
                        rebuildWidgets();
                    } else {
                        selectBuiltinPreset(preset);
                    }
                });
                boolean canReplace = invalid.isEmpty();
                b.active = !isSelected && canReplace;
                b.setTooltip(Tooltip.create(canReplace ? Component.translatable(preset.descriptionKey())
                    : label("invalid_number")));
            }
            presetNavigation(x0, gridWidth, lastPage);
            return;
        }

        int saveWidth = Math.min(115, columnWidth);
        boolean renaming = renamingPreset != null;
        int cancelRenameW = renaming ? 22 : 0;
        int actionW = renaming ? Math.min(92, columnWidth - cancelRenameW - 2) : saveWidth;
        EditBox name = new EditBox(font, x0, 75, gridWidth - actionW - cancelRenameW - (renaming ? 10 : 8), 20, label("preset_name"));
        name.setMaxLength(AtlasPresetLibrary.MAX_NAME_LENGTH);
        name.setHint(label("preset_name"));
        name.setValue(presetName);
        addRenderableWidget(name);
        Button primary = button(
            x0 + gridWidth - actionW - (renaming ? cancelRenameW + 2 : 0),
            75,
            actionW,
            label(renaming ? "preset_rename_apply" : "preset_save"),
            renaming ? this::applyRenamePreset : this::savePreset
        );
        primary.active = !libraryReadFailed && (renaming || invalid.isEmpty()) && AtlasPresetLibrary.validName(presetName.strip());
        if (!renaming && !invalid.isEmpty()) primary.setTooltip(Tooltip.create(label("invalid_number")));
        if (renaming) {
            button(x0 + gridWidth - cancelRenameW, 75, cancelRenameW, Component.literal("×"), () -> {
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
        button(x0, 99, shareHalf, label("preset_copy_code"), this::copyShareCode).active = invalid.isEmpty();
        button(x0 + shareHalf + 8, 99, gridWidth - shareHalf - 8, label("preset_paste_code"), this::pasteShareCode)
            .active = invalid.isEmpty();

        if (libraryReadFailed && backupAvailable) {
            button(x0, 125, gridWidth, label("preset_restore_backup"), this::restorePresetBackup);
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
            int ry = 125 + row * 22;
            Component title = Component.literal(font.plainSubstrByWidth(preset.name(), loadBtnW - 12));
            var load = button(x0, ry, loadBtnW, title, () -> loadPreset(preset.preset(), true));
            load.active = invalid.isEmpty();
            load.setTooltip(Tooltip.create(load.active ? Component.literal(preset.name()) : label("invalid_number")));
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
        int perPage = Math.max(2, (height - 75 - reservedBottom) / 23 * 2);
        if (presets.length > perPage) {
            reservedBottom = height >= 290 ? 128 : 66;
            perPage = Math.max(2, (height - 75 - reservedBottom) / 23 * 2);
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
        return Math.max(1, (height - 176) / 22);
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
            String code = AtlasPresetLibrary.encodeShareCode(effects, heightTier);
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
            var result = presetLibrary.saveNew(presetName, effects, heightTier);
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
        if (!invalid.isEmpty()) return;
        choosePreset(effects.pickBase(preset.settings()), preset.heightTier());
        rebuildWidgets();
    }

    private void loadPreset(AtlasPresetLibrary.Preset preset, boolean fromCatalog) {
        if (!invalid.isEmpty()) return;
        // A catalog pick replaces the base under the current checkbox. A pasted code
        // describes the entire selection; an older code never opts in implicitly.
        var source = fromCatalog ? effects : preset.effects();
        var base = preset.effects().base().withAlgorithmVersion(TerrainSettings.CURRENT_ALGORITHM_VERSION);
        var next = fromCatalog ? source.pickBase(base) : source.withBase(base);
        var height = preset.resolveHeight(heightTier);
        pendingWarningPreset = null;
        if (fromCatalog) {
            presetChooser = false;
            choosePreset(next, height);
        } else {
            presetHistory.invalidate();
            restoreSelection(new AtlasPresetHistory.State(next, height, Map.of()));
        }
        rebuildWidgets();
    }

    private AtlasPresetHistory.State currentSelection() {
        return new AtlasPresetHistory.State(effects, heightTier, drafts);
    }

    private void choosePreset(AtlasLivingEffects next, AtlasHeightTier height) {
        var choice = new AtlasPresetHistory.State(next, height, Map.of());
        if (presetHistory.select(currentSelection(), choice, invalid.isEmpty())) restoreSelection(choice);
    }

    private void reversePreset() {
        var target = presetHistory.reverse(currentSelection(), invalid.isEmpty());
        if (target == null) return;
        restoreSelection(target);
        rebuildWidgets();
    }

    private void restoreSelection(AtlasPresetHistory.State state) {
        heightTier = state.height();
        drafts.clear();
        drafts.putAll(state.drafts());
        // The last raster and ruler belong to the previous terrain. Drop them now;
        // requestMap's revision check also rejects the previous worker's late reply.
        releasePreview();
        replaceState(state.effects());
    }

    static AtlasPreset detectPreset(TerrainSettings current, AtlasHeightTier tier) {
        // This preference follows the draft across base picks, like the Living checkbox.
        TerrainSettings normalized = current.options().containsKey(AtlasParameter.LOCAL_BOULDERS.key())
            ? current.withOption(dev.stratafront.terrain.WorldOption.LOCAL_BOULDERS, 0) : current;
        for (AtlasPreset preset : AtlasPreset.values()) {
            if (preset.heightTier() == tier
                && preset.settings().withOption(dev.stratafront.terrain.WorldOption.LOCAL_BOULDERS, 0).sameParametersAs(normalized)) {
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

    private void update(TerrainSettings updatedBase) {
        if (!effects.base().equals(updatedBase)) {
            presetHistory.invalidate();
            replaceState(effects.withBase(updatedBase));
        }
    }

    private void replaceState(AtlasLivingEffects next) {
        effects = next;
        settings = effects.effective();
        selectedPreset = detectPreset(effects.base(), heightTier);
        if (compareMode) refreshCompareState();
        // A validation jump may return to a previous map instead of opening a new one.
        if (!presetChooser || mapWidth > 0) requestMap();
    }

    private void reset() {
        presetHistory.invalidate();
        TerrainSettings defaults = TerrainSettings.defaults();
        for (AtlasParameter parameter : tab.parameters()) {
            if (parameter.inheritedFromShield(selected) || effects.locks(parameter)) continue;
            FieldKey key = fieldKey(parameter);
            drafts.remove(key);
            invalid.remove(key);
        }
        TerrainSettings updated = AtlasEditorTools.resetTab(effects.base(), defaults, tab, selected, effects);
        var next = effects.withBase(updated);
        if (tab == AtlasParameter.LOCAL_BOULDERS.tab()) next = next.inheritBoulders();
        if (!next.equals(effects)) replaceState(next);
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
            var next = generator.withSettings(settings);
            APPLIED_EFFECTS.put(next, effects);
            return new WorldDimensions(WorldDimensions.withOverworld(dimensions.dimensions(), type, next));
        });
        minecraft.gui.setScreen(parent);
    }

    private Button button(int x, int y, int w, Component title, Runnable action) {
        return addRenderableWidget(Button.builder(title, ignored -> action.run()).bounds(x, y, w, 20).build());
    }

    private FieldKey fieldKey(AtlasParameter parameter) {
        return new FieldKey(parameter, parameter.biomeSpecific() ? selected : null);
    }

    private static Component onOff(boolean enabled) {
        return Component.translatable(enabled ? "options.on" : "options.off");
    }

    private Component boulderLabel() {
        boolean on = AtlasParameter.LOCAL_BOULDERS.read(settings, null) == 1;
        return effects.automaticBoulders()
            ? label(on ? "local_boulders.auto_on" : "local_boulders.auto_off") : onOff(on);
    }

    private void markFieldEdited(FieldKey key) {
        if (!key.equals(lastFocusedField)) {
            previousFocusedField = lastFocusedField;
            lastFocusedField = key;
        }
        highlightedField = key;
    }

    private int boulderToggleWidth() {
        return Math.max(54, 8 + Math.max(font.width(label("local_boulders.auto_on")),
            font.width(label("local_boulders.auto_off"))));
    }

    private void parameterField(AtlasParameter parameter, int x, int y, int w, int row) {
        Component title = label(parameter.key());
        FieldKey key = fieldKey(parameter);
        int minWidth = parameter == AtlasParameter.LOCAL_BOULDERS ? boulderToggleWidth() : 54;
        int inputWidth = Math.clamp(w * 37 / 100, Math.min(minWidth, 95), 95);
        int inputX = x + w - inputWidth;
        AbstractWidget input;
        boolean inherited = parameter.inheritedFromShield(key.biome());
        boolean locked = effects.locks(parameter);
        if (inherited) {
            input = Button.builder(label("woodland_parent"), ignored -> {})
                .bounds(inputX, y, inputWidth, row - 2).build();
            input.active = false;
        } else if (parameter == AtlasParameter.LOCAL_BOULDERS) {
            input = Button.builder(boulderLabel(), toggle -> {
                markFieldEdited(key);
                presetHistory.invalidate();
                replaceState(effects.cycleBoulders());
                toggle.setMessage(boulderLabel());
            }).bounds(inputX, y, inputWidth, row - 2).build();
        } else if (parameter.isToggle()) {
            input = Button.builder(onOff(parameter.read(settings, key.biome()) == 1), toggle -> {
                markFieldEdited(key);
                boolean enabled = parameter.read(settings, key.biome()) == 0;
                update(parameter.write(effects.base(), key.biome(), enabled ? 1 : 0));
                toggle.setMessage(onOff(enabled));
            }).bounds(inputX, y, inputWidth, row - 2).build();
            input.active = !locked;
        } else {
            input = numericField(key, title, inputX, y, inputWidth, row - 2);
        }
        String helpKey = "stratafront_wgo.editor." + parameter.key() + ".help";
        Component help = inherited ? label("woodland_inherited")
            : parameter.woodlandWeight(key.biome()) ? label("woodland_weight") : Component.translatable(helpKey);
        if (locked) help = label("living_locked").copy().append("\n").append(help);
        input.setTooltip(Tooltip.create(help.getString().equals(helpKey) ? title : help));
        fields.add(new FieldLabel(key, title, x, y + (row - font.lineHeight) / 2, w - inputWidth - 4));
        addRenderableWidget(input);
        if (key.equals(focusFieldOnInit)) {
            setFocused(input);
            input.setFocused(true);
            if (input instanceof EditBox box && invalid.contains(key)) {
                box.setCursorPosition(box.getValue().length());
                box.setHighlightPos(0);
            }
            focusFieldOnInit = null;
        }
    }

    private EditBox numericField(FieldKey key, Component title, int x, int y, int w, int h) {
        AtlasParameter parameter = key.parameter();
        EditBox input = new EditBox(font, x, y, w, h, title);
        input.setMaxLength(48);
        double current = parameter.read(settings, selected);
        String number = current == Math.rint(current) && Math.abs(current) < 1.0e12 ?
            Long.toString((long) current) : Double.toString(current);
        input.setValue(drafts.getOrDefault(key, number));
        input.setTextColor(invalid.contains(key) ? 0xffffa2a3 : PAPER);
        input.setResponder(value -> {
            markFieldEdited(key);
            drafts.put(key, value);
            try {
                double numeric = parameter.parseDraft(value);
                presetHistory.checkDraft(key, value);
                invalid.remove(key);
                input.setTextColor(PAPER);
                update(parameter.write(effects.base(), key.biome(), numeric));
            } catch (NumberFormatException ignored) {
                invalid.add(key);
                input.setTextColor(0xffffa2a3);
            }
            refreshValidationGuide();
        });
        return input;
    }

    private void requestMap() {
        if (section != null) {
            discardSection();
            rebuildWidgets();
        }
        elevation = null;
        centerX = AtlasRaster.clampCenter(centerX, span);
        centerZ = AtlasRaster.clampCenter(centerZ, span * mapHeight / Math.max(1, mapWidth));
        hover = null;
        hoveringSky = false;
        revision++;
        renderError = false;
        renderAt = System.nanoTime() + 140_000_000L;
    }

    @Override
    public void tick() {
        if (section != null) {
            section.tick(minecraft.getTextureManager());
            return;
        }
        if (pending != null && pending.isDone()) {
            try {
                RenderResult result = pending.join();
                if (result != null && scheduledRevision == revision) install(result);
            } catch (RuntimeException error) {
                if (scheduledRevision == revision) renderError = true;
                Stratafront.LOGGER.warn("Could not render atlas preview", error);
            }
            pending = null;
        }
        if (sectionButton != null) sectionButton.active = sectionAvailable();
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
        if (compareMode) {
            TerrainSettings rightSettings = activeCompareOption().settings();
            if (compareTerrain == null || !compareTerrain.settings().equals(rightSettings) || !compareTerrain.bounds().equals(bounds)) {
                compareTerrain = new TerrainEngine(seed, rightSettings, bounds);
            }
            TerrainEngine rightTerrain = compareTerrain;
            pending = CompletableFuture.supplyAsync(() -> {
                AtlasCompare.Pair pair = AtlasCompare.renderPair(terrain, rightTerrain, view, () -> revision != requested);
                return pair == null ? null : new RenderResult(pair.left(), pair.right(), true);
            }, ATLAS_WORKER);
        } else {
            pending = CompletableFuture.supplyAsync(() -> {
                AtlasRaster.Raster left = AtlasRaster.render(terrain, view, () -> revision != requested);
                return left == null ? null : new RenderResult(left, null, false);
            }, ATLAS_WORKER);
        }
    }

    private void install(RenderResult result) {
        uploadTexture(MAP_TEXTURE, "Stratafront Atlas", result.left());
        rendered = result.left();
        texturePresent = true;
        if (result.compare() && result.right() != null && compareMode) {
            uploadTexture(COMPARE_TEXTURE, "Stratafront Atlas Compare", result.right());
            compareRendered = result.right();
            compareTexturePresent = true;
        } else if (!compareMode && compareTexturePresent) {
            minecraft.getTextureManager().release(COMPARE_TEXTURE);
            compareTexturePresent = false;
            compareRendered = null;
        }
        refreshElevation();
    }

    private void uploadTexture(Identifier id, String debugName, AtlasRaster.Raster raster) {
        AtlasRaster.View view = raster.view();
        NativeImage pixels = new NativeImage(view.width(), view.height(), false);
        for (int y = 0; y < view.height(); y++) {
            for (int x = 0; x < view.width(); x++) {
                pixels.setPixel(x, y, raster.pixels()[y * view.width() + x]);
            }
        }
        minecraft.getTextureManager().register(id, new DynamicTexture(() -> debugName, pixels));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, BACK);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (section != null) {
            section.draw(graphics, font, AtlasSectionPanel.layout(width, height), mouseX, mouseY);
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            return;
        }
        if (navigationOpen) {
            drawNavigation(graphics);
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            return;
        }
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
                int accent = 0xffffb74d;
                graphics.fill(x + 12, boxTop, x + w - 12, boxBot, 0xff2b1c1c);
                graphics.fill(x + 12, boxTop, x + w - 12, boxTop + 2, accent);
                graphics.fill(x + 12, boxBot - 1, x + w - 12, boxBot, 0xff8a4b38);
                Component warnTitle = label("warning_gigaphilia_title");
                graphics.text(font, warnTitle, x + 12, 12, accent, false);
                drawClipped(graphics, warnTitle, x + 20, boxTop + 11, w - 40, accent);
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
            int titleWidth = historyButton == null ? w - 24 : Math.max(0, historyButton.getX() - x - 20);
            drawClipped(graphics, label(invalid.isEmpty() ? "preset_picker_title" : "history.fix"),
                x + 12, 12, titleWidth, invalid.isEmpty() ? PAPER : 0xffffa2a3);
            if (customPresetTab) {
                if (customPresets.isEmpty() && !libraryReadFailed) {
                    graphics.text(font, label("preset_empty"), x + 12, 130, MUTE, false);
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
        if (sectionButton == null) graphics.text(font, getTitle(), MARGIN, 10, PAPER, false);
        Component seedText = seedLabel();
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
            if (compareMode && compareTexturePresent && compareRendered != null) {
                int splitX = MARGIN + AtlasCompare.splitPixel(mapWidth, compareSplit);
                graphics.enableScissor(MARGIN, MAP_TOP, splitX, MAP_TOP + mapHeight);
                graphics.blit(RenderPipelines.GUI_TEXTURED, MAP_TEXTURE, mapX, mapY, 0, 0, drawnWidth, drawnHeight,
                    view.width(), view.height(), view.width(), view.height());
                graphics.disableScissor();
                AtlasRaster.View rightView = compareRendered.view();
                double rZoom = rightView.span() / span;
                int rDrawnW = Math.max(1, (int) Math.round(mapWidth * rZoom));
                int rDrawnH = Math.max(1, (int) Math.round(mapHeight * rZoom));
                int rMapX = MARGIN + (mapWidth - rDrawnW) / 2 + (int) Math.round((rightView.x() - centerX) * mapWidth / span);
                int rMapY = MAP_TOP + (mapHeight - rDrawnH) / 2 + (int) Math.round((rightView.z() - centerZ) * mapWidth / span);
                graphics.enableScissor(splitX, MAP_TOP, MARGIN + mapWidth, MAP_TOP + mapHeight);
                graphics.blit(RenderPipelines.GUI_TEXTURED, COMPARE_TEXTURE, rMapX, rMapY, 0, 0, rDrawnW, rDrawnH,
                    rightView.width(), rightView.height(), rightView.width(), rightView.height());
                graphics.disableScissor();
                drawCompareDivider(graphics, splitX, mouseX, mouseY);
            } else {
                graphics.enableScissor(MARGIN, MAP_TOP, MARGIN + mapWidth, MAP_TOP + mapHeight);
                graphics.blit(RenderPipelines.GUI_TEXTURED, MAP_TEXTURE, mapX, mapY, 0, 0, drawnWidth, drawnHeight,
                    view.width(), view.height(), view.width(), view.height());
                graphics.disableScissor();
            }
            mapOverlay(graphics, mouseX, mouseY);
        }
        boolean busyOrToast = renderError || pending != null || revision != scheduledRevision
            || (!mapToast.getString().isEmpty() && System.nanoTime() < mapToastUntilNanos);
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
        if (compareMode && mapWidth >= 100) {
            drawCompareBadges(graphics, busyOrToast);
        }

        int base = MAP_TOP + mapHeight + 7;
        String legendKey = "legend." + layerKey(layer).substring(6);
        Component legend = label(legendKey);
        if (compareMode) {
            Component pinned = Component.translatable("stratafront_wgo.editor.compare_pinned",
                Long.toString(seed), heightTier.height(), compareDiffs.size());
            legend = font.width(pinned) <= mapWidth ? pinned : legend;
        }
        if (font.width(legend) > mapWidth) legend = label(legendKey + ".short");
        if (elevation != null && elevation.textOnly()) legend = elevation.summary(font, mapWidth);
        drawClipped(graphics, legend, MARGIN, base, mapWidth, MUTE);
        boolean relief = layer == AtlasRaster.Layer.RELIEF_3D;
        Component detail = label(compareMode ? "compare_hint" : relief ? "hint_3d" : "hint");
        AtlasCompare.Hit endpoint = measureEnd != null ? measureEnd : hover;
        if (measureStart != null && !relief && endpoint != null) {
            double distance = AtlasRaster.horizontalDistance(measureStart.blockX(), measureStart.blockZ(),
                endpoint.blockX(), endpoint.blockZ());
            if (compareMode && elevation != null) {
                detail = elevation.compareDistance(font, mapWidth, distance);
            } else if (elevation == null && endpoint.rightSide() != measureStart.rightSide()) {
                // A missing raster or off-map endpoint is not a reason to compare two different worlds.
                detail = Component.translatable("stratafront_wgo.editor.measure_short", Math.round(distance), "—");
            } else {
                int dy = elevation == null ? endpoint.surfaceY() - measureStart.surfaceY() : elevation.deltaY();
                detail = formatDistanceComponent(distance, dy);
                if (font.width(detail) > mapWidth) {
                    detail = Component.translatable("stratafront_wgo.editor.measure_short", Math.round(distance), dy);
                }
            }
        } else if (font.width(detail) > mapWidth) {
            detail = compareMode
                ? Component.translatable("stratafront_wgo.editor.compare_hint_short", compareDiffs.size())
                : label(relief ? "hint_3d_short" : "hint_short");
        }
        drawClipped(graphics, detail, MARGIN, base + 11, mapWidth, PAPER);
        for (FieldLabel field : fields) {
            boolean highlighted = field.key().equals(highlightedField);
            int color = invalid.contains(field.key()) ? 0xffffa2a3 : highlighted ? ACCENT : PAPER;
            if (highlighted) {
                graphics.fill(panelX + 2, field.y() - 3, panelX + 4, field.y() + font.lineHeight + 3, color);
            }
            drawClipped(graphics, field.title(), field.x(), field.y(), field.maxWidth(), color);
        }
        boolean diffMode = compareMode && compareDiffView;
        boolean searching = !diffMode && !searchQuery.isBlank();
        if (diffMode) {
            if (compareDiffs.isEmpty()) {
                drawClipped(graphics, label("compare_identical"), panelX + 6, biomeRowY + 26, panelWidth - 12, MUTE);
            } else if (compareDiffPages > 1) {
                String page = (compareDiffPage + 1) + " / " + compareDiffPages;
                graphics.text(font, page, panelX + (panelWidth - font.width(page)) / 2, pagerY + 6, MUTE, false);
            }
        } else if (searching) {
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
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void mapOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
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

        if (navigationTarget != null && mapReady()) drawNavigationMarker(graphics);
        hover = pickMap(mouseX, mouseY);
        hoveringSky = hover == null && mapReady() && layer == AtlasRaster.Layer.RELIEF_3D
            && insideMap(mouseX, mouseY);

        // Draw 2D map distance measurement line & markers
        if (layer != AtlasRaster.Layer.RELIEF_3D && measureStart != null) {
            int ax = mapScreenX(measureStart.blockX());
            int ay = mapScreenY(measureStart.blockZ());
            graphics.enableScissor(MARGIN, MAP_TOP, right, bottom);
            drawMarker(graphics, ax, ay, 0xff76f0e6);
            if (measureEnd != null || hover != null) {
                int bx = measureEnd != null ? mapScreenX(measureEnd.blockX()) : mouseX;
                int by = measureEnd != null ? mapScreenY(measureEnd.blockZ()) : mouseY;
                drawDashedLine(graphics, ax, ay, bx, by, 0xff76f0e6);
                drawMarker(graphics, bx, by, 0xffffd54f);
            }
            graphics.disableScissor();
        }

        int profileY = -1;
        if (elevation != null && !elevation.textOnly()) {
            profileY = AtlasProfileStrip.offset(mapHeight, mapScreenY(measureStart.blockZ()) - MAP_TOP,
                mapScreenY(measureEnd.blockZ()) - MAP_TOP, hover == null ? -1 : mouseY - MAP_TOP);
            elevation.draw(graphics, font, MARGIN + 5, MAP_TOP + profileY);
        }
        if (hover == null) {
            Component widthLabel = Component.translatable("stratafront_wgo.editor.width", (int) span);
            int edge = profileY > mapHeight / 2 ? MAP_TOP + profileY : bottom;
            graphics.fill(MARGIN + 5, edge - 17, MARGIN + 13 + font.width(widthLabel), edge - 4, 0xbc152326);
            graphics.text(font, widthLabel, MARGIN + 9, edge - 14, PAPER, false);
            return;
        }

        int ix = hover.ix();
        int iz = hover.iz();
        TerrainEngine.Column cell = hover.cell();
        Component coordinates = Component.translatable("stratafront_wgo.editor.coordinates",
            hover.blockX(), hover.blockZ(), hover.surfaceY());
        Component primaryTitle = biomeName(hover.biome());
        Component extra = Component.empty();
        int extraColor = 0xff9ad6df;
        if (compareReady()) {
            // Same physical X/Z on both sides, even if the two projections overlap differently.
            int leftY = AtlasRaster.surfaceY(rendered.at(ix, iz));
            int rightY = AtlasRaster.surfaceY(compareRendered.at(ix, iz));
            int dy = rightY - leftY;
            String dyStr = (dy >= 0 ? "+" : "") + dy;
            extra = Component.translatable("stratafront_wgo.editor.compare_delta",
                leftY, rightY, dyStr);
            extraColor = 0xffffd54f;
        } else if (layer == AtlasRaster.Layer.PROVINCES) {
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
                cell.waterLevel() - cell.height(), cell.height());
        } else if (cell.waterfall()) {
            extra = Component.translatable("stratafront_wgo.editor.waterfall", cell.waterfallDrop());
        } else if (cell.waterLevel() > cell.height()) {
            extra = Component.translatable("stratafront_wgo.editor.water_depth",
                cell.waterLevel() - cell.height(), cell.height());
        }

        int lines = 2 + (extra.getString().isEmpty() ? 0 : 1);
        int infoHeight = 4 + lines * 10;
        int topSafe = compareMode ? MAP_TOP + 20 : MAP_TOP + 4;
        int y = mouseY > MAP_TOP + mapHeight / 2 ? topSafe : bottom - 4 - infoHeight;
        if (profileY >= 0) y = MAP_TOP + AtlasProfileStrip.hoverY(mapHeight, profileY, mouseY - MAP_TOP, infoHeight);
        int maxTextW = Math.max(font.width(coordinates), font.width(primaryTitle));
        if (!extra.getString().isEmpty()) maxTextW = Math.max(maxTextW, font.width(extra));
        int w = Math.min(mapWidth - (y == topSafe ? 28 : 10), maxTextW + 8);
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

    private void drawNavigationMarker(GuiGraphicsExtractor graphics) {
        var pin = AtlasNavigation.marker(navigationTarget, rendered, compareReady() ? compareRendered : null,
            compareSplit, mapWidth, mapHeight);
        if (pin == null) {
            if (layer == AtlasRaster.Layer.RELIEF_3D && centerX == navigationTarget.x() && centerZ == navigationTarget.z()) {
                drawClipped(graphics, label("navigate_hidden"), MARGIN + 7, MAP_TOP + mapHeight - 29,
                    mapWidth - 14, 0xffffab88);
            }
            return;
        }
        int x = MARGIN + pin.x(), y = MAP_TOP + pin.y();
        int right = MARGIN + mapWidth, bottom = MAP_TOP + mapHeight;
        graphics.enableScissor(MARGIN, MAP_TOP, right, bottom);
        // Hollow coral target, distinct from the golden spawn cross and the ruler endpoints.
        for (int d = -6; d <= 6; d++) {
            int dy = 6 - Math.abs(d);
            graphics.fill(x + d, y - dy - 1, x + d + 1, y - dy + 2, BACK);
            graphics.fill(x + d, y + dy - 1, x + d + 1, y + dy + 2, BACK);
            graphics.fill(x + d, y - dy, x + d + 1, y - dy + 1, 0xffffab88);
            graphics.fill(x + d, y + dy, x + d + 1, y + dy + 1, 0xffffab88);
        }
        if (Math.abs(x - (MARGIN + mapWidth / 2)) <= 8 && Math.abs(y - (MAP_TOP + mapHeight / 2)) <= 8) {
            Component tag = Component.translatable("stratafront_wgo.editor.navigate_marker",
                navigationTarget.x(), navigationTarget.z());
            int w = Math.min(mapWidth - 14, font.width(tag));
            int tx = Math.clamp(x - w / 2, MARGIN + 7, right - w - 7);
            graphics.fill(tx - 3, y + 9, tx + w + 3, y + 21, 0xd6152326);
            drawClipped(graphics, tag, tx, y + 11, w, 0xffffab88);
        }
        graphics.disableScissor();
    }

    private void drawCompareDivider(GuiGraphicsExtractor graphics, int splitX, int mouseX, int mouseY) {
        int bottom = MAP_TOP + mapHeight;
        boolean hovered = dividerDrag || (insideMap(mouseX, mouseY) && Math.abs(mouseX - splitX) <= AtlasCompare.DIVIDER_GRAB_HALF_WIDTH);
        int lineColor = hovered ? 0xffffd54f : PAPER;
        graphics.fill(splitX - 1, MAP_TOP, splitX, bottom, 0xff152326);
        graphics.fill(splitX, MAP_TOP, splitX + 1, bottom, lineColor);
        graphics.fill(splitX + 1, MAP_TOP, splitX + 2, bottom, 0xaa152326);
        int midY = MAP_TOP + mapHeight / 2;
        int hw = 8;
        int hh = 7;
        int lx = Math.max(MARGIN + 1, splitX - hw);
        int rx = Math.min(MARGIN + mapWidth - 1, splitX + hw + 1);
        graphics.fill(lx, midY - hh, rx, midY + hh + 1, 0xe8152326);
        graphics.fill(lx, midY - hh, rx, midY - hh + 1, lineColor);
        graphics.fill(lx, midY + hh, rx, midY + hh + 1, lineColor);
        String arrows = "◀▶";
        graphics.text(font, arrows, splitX - font.width(arrows) / 2, midY - 4, lineColor, false);
    }

    private void drawCompareBadges(GuiGraphicsExtractor graphics, boolean busyOrToast) {
        int right = MARGIN + mapWidth;
        int maxPillW = Math.max(28, (mapWidth - 42) / 2);
        int pillY = MAP_TOP + 5;
        if (!busyOrToast) {
            String leftText = font.plainSubstrByWidth("A: " + currentVariantLabel().getString(), maxPillW - 8);
            int lw = font.width(leftText) + 8;
            graphics.fill(MARGIN + 5, pillY, MARGIN + 5 + lw, pillY + 12, 0xcc152326);
            graphics.text(font, leftText, MARGIN + 9, pillY + 2, ACCENT, false);
        }
        String rightText = font.plainSubstrByWidth("B: " + activeCompareOption().label().getString(), maxPillW - 8);
        int rw = font.width(rightText) + 8;
        int rx = Math.max(MARGIN + 5, right - 24 - rw);
        graphics.fill(rx, pillY, rx + rw, pillY + 12, 0xcc152326);
        graphics.text(font, rightText, rx + 4, pillY + 2, 0xffffd54f, false);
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
        // Both section buttons rebuild the widgets. Do not return keyboard focus to a removed control.
        if (sectionButton != null && sectionButton.isMouseOver(event.x(), event.y())) {
            return sectionButton.mouseClicked(event, doubleClick);
        }
        if (section != null) return true;
        if (navigationOpen) return super.mouseClicked(event, doubleClick);
        // The guide rebuilds the panel and focuses a new EditBox. Do not let the parent then
        // move focus back to the now-removed button under the mouse.
        if (validationButton != null && validationButton.visible && validationButton.isMouseOver(event.x(), event.y())) {
            return validationButton.mouseClicked(event, doubleClick);
        }
        if (!presetChooser && event.button() == InputConstants.MOUSE_BUTTON_RIGHT
            && insideMap(event.x(), event.y()) && layer != AtlasRaster.Layer.RELIEF_3D) {
            AtlasCompare.Hit hit = pickMap(event.x(), event.y());
            if (hit == null) return true;
            int bx = hit.blockX();
            int bz = hit.blockZ();
            boolean alreadyPinned = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM) >= 0.5;
            double prevX = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_X);
            double prevZ = settings.option(dev.stratafront.terrain.WorldOption.SPAWN_Z);
            double clearTol = span * 0.04;
            if (alreadyPinned && Math.hypot(bx - prevX, bz - prevZ) <= clearTol) {
                update(effects.base().withOption(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM, 0)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_X, 0)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_Z, 0));
            } else {
                update(effects.base().withOption(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM, 1)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_X, bx)
                    .withOption(dev.stratafront.terrain.WorldOption.SPAWN_Z, bz));
            }
            return true;
        }
        if (!presetChooser && event.button() == InputConstants.MOUSE_BUTTON_LEFT
            && insideMap(event.x(), event.y())) {
            if (compareMode && AtlasCompare.nearDivider(event.x(), MARGIN, mapWidth, compareSplit)) {
                dividerDrag = true;
                compareSplit = AtlasCompare.splitFromMouse(event.x(), MARGIN, mapWidth);
                setFocused(null);
                return true;
            }
            if ((event.hasShiftDown() || measureMode) && layer != AtlasRaster.Layer.RELIEF_3D) {
                AtlasCompare.Hit hit = pickMap(event.x(), event.y());
                if (hit == null) return true;
                setMeasurePoint(hit);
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
        if (dividerDrag && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            compareSplit = AtlasCompare.splitFromMouse(event.x(), MARGIN, mapWidth);
            return true;
        }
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
        if (dividerDrag && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            compareSplit = AtlasCompare.splitFromMouse(event.x(), MARGIN, mapWidth);
            dividerDrag = false;
            return true;
        }
        if (!mapDrag || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseReleased(event);
        moveMapDrag(event.x(), event.y());
        mapDrag = false;
        AtlasCompare.Hit hit = mapPanning ? null : pickMap(event.x(), event.y());
        if (hit != null) {
            selected = hit.biome();
            selectTab(AtlasParameter.Tab.BIOMES);
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (navigationOpen && suppressNavigationKey) {
            // GLFW can deliver the opening G as text after the EditBox has received focus.
            suppressNavigationKey = false;
            int letter = Character.toLowerCase(event.codepoint());
            if (letter == 'g' || letter == 'п') return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (section != null) return super.keyPressed(event);
        if (navigationOpen) {
            suppressNavigationKey = false;
            if (event.key() == InputConstants.KEY_ESCAPE) {
                closeNavigation();
                return true;
            }
            if (navigationInput.isFocused() &&
                (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
                submitNavigation();
                return true;
            }
            return super.keyPressed(event);
        }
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
            if (event.key() == InputConstants.KEY_R && sectionAvailable()) {
                openSection();
                return true;
            }
            if (event.key() == InputConstants.KEY_G) {
                openNavigation();
                suppressNavigationKey = true;
                return true;
            }
            if (event.key() == InputConstants.KEY_C || event.isCopy()) {
                copyMapCoordinates();
                return true;
            }
            if (event.key() == InputConstants.KEY_M) {
                toggleMeasureMode();
                return true;
            }
            if (event.key() == InputConstants.KEY_V) {
                toggleCompareMode();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (navigationOpen || section != null) return super.mouseScrolled(x, y, scrollX, scrollY);
        if (!presetChooser && scrollY != 0 && x >= panelX && y >= MAP_TOP && y < height - 27) {
            if (compareMode && compareDiffView && compareDiffPages > 1) {
                pageCompareDiffs(scrollY > 0 ? -1 : 1);
                return true;
            }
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

    @Override
    public void onClose() {
        if (section != null) {
            discardSection();
            rebuildWidgets();
            return;
        }
        if (navigationOpen) {
            closeNavigation();
            return;
        }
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
        if (!presetChooser && (measureMode || measureStart != null)) {
            measureMode = false;
            measureStart = measureEnd = null;
            elevation = null;
            rebuildWidgets();
            return;
        }
        if (!presetChooser && compareMode) {
            toggleCompareMode();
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
        releasePreview();
    }

    private void releasePreview() {
        discardSection();
        measureMode = false;
        measureStart = measureEnd = hover = null;
        mapDrag = mapPanning = dividerDrag = false;
        previewTerrain = null;
        compareTerrain = null;
        if (texturePresent) minecraft.getTextureManager().release(MAP_TEXTURE);
        if (compareTexturePresent) minecraft.getTextureManager().release(COMPARE_TEXTURE);
        texturePresent = false;
        compareTexturePresent = false;
        rendered = null;
        compareRendered = null;
        elevation = null;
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

    private record FieldLabel(FieldKey key, Component title, int x, int y, int maxWidth) {}

    private record CompareOption(Component label, AtlasLivingEffects effects, TerrainSettings settings) {
        CompareOption(Component label, AtlasLivingEffects effects) {
            this(effects.enabled() ? label.copy().append(AtlasScreen.label("living_badge")) : label,
                effects, effects.effective());
        }

        CompareOption(Component label, TerrainSettings settings) {
            this(label, new AtlasLivingEffects(settings, false));
        }
    }

    private record RenderResult(AtlasRaster.Raster left, AtlasRaster.Raster right, boolean compare) {}
}
