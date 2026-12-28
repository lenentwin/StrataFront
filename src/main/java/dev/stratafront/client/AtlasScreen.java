package dev.stratafront.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.stratafront.Stratafront;
import dev.stratafront.client.AtlasEditorTools.ProfileSummary;
import dev.stratafront.client.AtlasHistory.Kind;
import dev.stratafront.client.AtlasHistory.Snapshot;
import dev.stratafront.client.AtlasNavigation.Dialog;
import dev.stratafront.client.AtlasNavigation.Issue;
import dev.stratafront.client.AtlasNavigation.Limits;
import dev.stratafront.client.AtlasNavigation.Pixel;
import dev.stratafront.client.AtlasNavigation.Point;
import dev.stratafront.client.AtlasNavigation.Result;
import dev.stratafront.client.AtlasPresetLibrary.Entry;
import dev.stratafront.client.AtlasPresetLibrary.Preset;
import dev.stratafront.client.AtlasProfile.Path;
import dev.stratafront.client.AtlasSection.Request;
import dev.stratafront.client.AtlasSectionPanel.Layout;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.world.StrataGenerator;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.WorldTypeEntry;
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
import net.minecraft.world.level.levelgen.presets.WorldPreset;

public final class AtlasScreen extends Screen {
    private static final int PAPER = -1645868;
    private static final int MUTE = -5194574;
    private static final int ACCENT = -5321832;
    private static final int EDGE = -11309976;
    private static final int PANEL = -14536910;
    private static final int BACK = -15391962;
    private static final int MODIFIED = -18611;
    private static final Pattern STANDALONE_Y = Pattern.compile("(?<![A-Za-zА-Яа-яЁё])Y(?![A-Za-zА-Яа-яЁё])");
    private static final int MARGIN = 12;
    private static final int MAP_TOP = 103;
    private static final int MAP_DEFAULT_SPAN = 24576;
    private static final Identifier MAP_TEXTURE = Stratafront.id("atlas_map");
    private static final Identifier COMPARE_TEXTURE = Stratafront.id("atlas_compare_map");
    private static final double OVERVIEW_TRACE_SKIP_STEP = 4.0;
    private static final ExecutorService ATLAS_WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Stratafront atlas");
        thread.setDaemon(true);
        return thread;
    });
    private static final ExecutorService ATLAS_COMPARE_WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Stratafront atlas compare");
        thread.setDaemon(true);
        return thread;
    });
    private static final Map<StrataGenerator, AtlasLivingEffects> APPLIED_EFFECTS = new WeakHashMap<>();
    private final CreateWorldScreen parent;
    private final StrataGenerator generator;
    private final long seed;
    private TerrainSettings settings;
    private AtlasLivingEffects effects;
    private Checkbox livingCheck;
    private Checkbox waterWindCheck;
    private final AtlasHistory history = new AtlasHistory();
    private Button undoButton;
    private Button redoButton;
    private AtlasHeightTier heightTier;
    private BiomeKind selected = BiomeKind.PLAINS;
    private AtlasRaster.Layer layer = AtlasRaster.Layer.BIOMES;
    private AtlasParameter.Tab tab = AtlasParameter.Tab.CLIMATE;
    private final Map<AtlasParameterSearch.FieldKey, String> drafts = new HashMap<>();
    private final NavigableSet<AtlasParameterSearch.FieldKey> invalid = new TreeSet<>(AtlasParameterSearch.FIELD_ORDER);
    private final List<AtlasScreen.FieldLabel> fields = new ArrayList<>();
    private boolean presetChooser = true;
    private boolean layerPicker;
    private Button layerPickerOpener;
    private AtlasRaster.Layer legendLayer;
    private boolean customPresetTab;
    private AtlasPreset selectedPreset;
    private AtlasPreset pendingWarningPreset;
    private final AtlasPresetLibrary presetLibrary = AtlasPresetLibrary.inProfile();
    private List<Entry> customPresets = List.of();
    private String presetName = "";
    private String renamingPreset;
    private String pendingDeletePreset;
    private AtlasScreen.PendingImport pendingImportPreset;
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
    private AtlasParameterSearch.FieldKey lastFocusedField;
    private AtlasParameterSearch.FieldKey previousFocusedField;
    private AtlasParameterSearch.FieldKey highlightedField;
    private AtlasParameterSearch.FieldKey focusFieldOnInit;
    private int biomeRowY = 108;
    private int pagerY;
    private Button applyButton;
    private Button validationButton;
    private AtlasParameterSearch.FieldKey lastInvalidTarget;
    private double centerX;
    private double centerZ;
    private double span = 24576.0;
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
    private long scheduledRevision = -1L;
    private long renderAt;
    private CompletableFuture<AtlasScreen.RenderResult> pending;
    private AtlasRaster.Raster rendered;
    private TerrainEngine previewTerrain;
    private TerrainEngine previewMapTerrain;
    private AtlasScreen.SampleContext renderedContext;
    private boolean texturePresent;
    private boolean compareMode;
    private boolean compareDiffView = true;
    private double compareSplit = 0.5;
    private boolean dividerDrag;
    private int compareOptionIndex;
    private AtlasLivingEffects compareSnapshot;
    private List<AtlasScreen.CompareOption> compareOptions = List.of();
    private List<AtlasCompare.Difference> compareDiffs = List.of();
    private int compareDiffPage;
    private int compareDiffPages;
    private AtlasRaster.Raster compareRendered;
    private TerrainEngine compareTerrain;
    private TerrainEngine compareMapTerrain;
    private AtlasScreen.SampleContext compareRenderedContext;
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
    private Result navigationResult;
    private Point navigationTarget;

    static void recordAppliedEffects(StrataGenerator generator, AtlasLivingEffects effects) {
        if (generator != null && effects != null) {
            APPLIED_EFFECTS.put(generator, effects);
        }
    }

    public AtlasScreen(CreateWorldScreen parent, WorldCreationContext context) {
        super(label("title"));
        this.parent = parent;
        this.generator = (StrataGenerator)context.selectedDimensions().overworld();
        this.settings = this.generator.settings();
        this.effects = APPLIED_EFFECTS.get(this.generator);
        if (this.effects == null) {
            WorldTypeEntry worldType = parent.getUiState().getWorldType();
            Holder<WorldPreset> preset = worldType == null ? null : worldType.preset();
            boolean fresh = preset != null
                && preset.unwrapKey().filter(Stratafront.PRESET::equals).isPresent()
                && ((WorldPreset)preset.value()).overworld().map(LevelStem::generator).orElse(null) == this.generator;
            this.effects = AtlasLivingEffects.initial(this.settings, fresh);
        }

        this.heightTier = context.selectedDimensions()
            .get(LevelStem.OVERWORLD)
            .flatMap(stem -> stem.type().unwrapKey())
            .<Identifier>map(ResourceKey::identifier)
            .filter(id -> Stratafront.id(id.getPath()).equals(id))
            .map(id -> AtlasHeightTier.fromDimensionPath(id.getPath()))
            .orElse(AtlasHeightTier.STANDARD);
        this.selectedPreset = detectPreset(this.effects.base(), this.heightTier);
        this.seed = context.options().seed();
    }

    protected void init() {
        this.fields.clear();
        this.sectionButton = null;
        this.layerPickerOpener = null;
        this.livingCheck = null;
        this.waterWindCheck = null;
        this.undoButton = null;
        this.redoButton = null;
        this.validationButton = null;
        if (this.invalid.isEmpty()) {
            this.lastInvalidTarget = null;
        }

        if (this.presetChooser) {
            this.initPresets();
        } else {
            int previousWidth = this.mapWidth;
            int previousHeight = this.mapHeight;
            boolean diffMode = this.compareMode && this.compareDiffView;
            boolean biome = !diffMode && this.tab == AtlasParameter.Tab.BIOMES;
            boolean searching = !diffMode && !this.searchQuery.isBlank();
            AtlasParameterSearch.EditorLayout layout = AtlasParameterSearch.computeLayout(this.width, this.height, biome || diffMode, searching);
            int extra = Math.clamp(this.font.width(label("local_boulders")) + this.boulderToggleWidth() + 4 - layout.controlsWidth(), 0, 12);
            this.panelWidth = layout.panelWidth() + extra;
            this.panelX = layout.panelX() - extra / 2;
            this.mapWidth = layout.mapWidth();
            this.mapHeight = layout.mapHeight();
            this.biomeRowY = layout.biomeRowY();
            this.pagerY = layout.pagerY();
            if (this.section != null) {
                if (previousWidth == this.mapWidth && previousHeight == this.mapHeight) {
                    Layout box = AtlasSectionPanel.layout(this.width, this.height);
                    this.sectionButton = this.button(box.backX(), box.y() + 5, box.backWidth(), label("section.back"), this::onClose);
                    return;
                }

                this.discardSection();
            }

            if (this.navigationOpen) {
                this.initNavigation();
                if (this.mapWidth != previousWidth || this.mapHeight != previousHeight) {
                    this.requestMap();
                }
            } else if (this.layerPicker) {
                this.initLayerPicker();
                if (this.mapWidth != previousWidth || this.mapHeight != previousHeight) {
                    this.requestMap();
                }
            } else {
                AtlasParameterSearch.ButtonSlot nav = AtlasNavigation.header(this.width, this.font.width(this.getTitle()), this.font.width(this.seedLabel()));
                if (this.measureEnd != null && this.layer != AtlasRaster.Layer.RELIEF_3D) {
                    this.sectionButton = (Button)this.addRenderableWidget(
                        Button.builder(label(this.compareMode ? "section.open_a" : "section.open"), ignored -> this.openSection())
                            .bounds(12, 3, this.font.width(this.getTitle()), 18)
                            .tooltip(Tooltip.create(label("section.help")))
                            .build()
                    );
                    this.sectionButton.active = this.sectionAvailable();
                }

                Component title = label("navigate");
                if (this.font.width(title) + 8 > nav.width()) {
                    title = Component.literal(nav.width() >= 48 ? "X Z [G]" : "G");
                }

                this.addRenderableWidget(
                    Button.builder(title, ignored -> this.openNavigation())
                        .bounds(nav.x(), 3, nav.width(), 18)
                        .tooltip(Tooltip.create(label("navigate.help")))
                        .build()
                );
                if (this.compareMode) {
                    this.refreshCompareState();
                }

                AtlasParameter.Tab[] tabs = AtlasParameter.Tab.values();
                int tabSpacing = 3;
                int perRow = (tabs.length + 1) / 2;
                int tabArea = this.width - 24 - (perRow - 1) * tabSpacing;

                for (int i = 0; i < tabs.length; i++) {
                    AtlasParameter.Tab item = tabs[i];
                    int col = i % perRow;
                    int x = 12 + col * tabSpacing + col * tabArea / perRow;
                    int w = (col + 1) * tabArea / perRow - col * tabArea / perRow;
                    Component tabTitle = label(item.key());
                    boolean narrow = this.font.width(tabTitle) > w - 7;
                    Button tabButton = this.button(x, 29 + i / perRow * 22, w, narrow ? label(item.key() + ".short") : tabTitle, () -> this.selectTab(item));
                    if (narrow) {
                        tabButton.setTooltip(Tooltip.create(tabTitle));
                    }

                    tabButton.active = item != this.tab;
                }

                AtlasParameterSearch.LayerBarLayout layerBar = AtlasParameterSearch.compactLayerBar(12, this.mapWidth);
                List<AtlasParameterSearch.ButtonSlot> slots = layerBar.slots();
                this.button(slots.get(0).x(), 74, slots.get(0).width(), Component.literal("‹"), () -> this.cycleLayer(-1))
                    .setTooltip(Tooltip.create(label("layer_prev")));
                Component name = label(layerKey(this.layer));
                int nameWidth = slots.get(1).width();
                String full = name.getString() + " ▾";
                String layerCaption = this.font.width(full) <= nameWidth - 8 ? full : this.font.plainSubstrByWidth(name.getString(), nameWidth - 20) + " ▾";
                this.layerPickerOpener = this.button(slots.get(1).x(), 74, nameWidth, Component.literal(layerCaption), this::openLayerPicker);
                this.layerPickerOpener.setTooltip(Tooltip.create(label("layer_picker.open")));
                this.button(slots.get(2).x(), 74, slots.get(2).width(), Component.literal("›"), () -> this.cycleLayer(1))
                    .setTooltip(Tooltip.create(label("layer_next")));
                int half = (this.panelWidth - 4) / 2;
                if (this.compareMode) {
                    Component toggleText = (Component)(this.compareDiffView
                        ? label("compare_edit")
                        : Component.translatable("stratafront_wgo.editor.compare_diffs", new Object[]{this.compareDiffs.size()}));
                    this.button(this.panelX, 74, half, toggleText, () -> {
                        this.compareDiffView = !this.compareDiffView;
                        if (this.compareDiffView) {
                            this.compareDiffPage = 0;
                        }

                        this.rebuildWidgets();
                    });
                } else {
                    ProfileSummary summary = AtlasEditorTools.summarize(this.settings, this.heightTier, this.effects.enabled());
                    this.button(this.panelX, 74, half, label("presets"), () -> {
                            this.presetChooser = true;
                            this.presetPage = 0;
                            this.renamingPreset = null;
                            this.pendingDeletePreset = null;
                            this.presetStatus = Component.empty();
                            if (this.customPresetTab) {
                                this.readPresets();
                            }

                            this.rebuildWidgets();
                        })
                        .setTooltip(
                            Tooltip.create(
                                Component.translatable(
                                    "stratafront_wgo.editor.profile_summary",
                                    new Object[]{summary.heightBlocks(), summary.minY(), summary.maxY(), summary.peakBlocks(), summary.modifiedParameters()}
                                )
                            )
                        );
                }

                this.button(
                        this.panelX + half + 4,
                        74,
                        this.panelWidth - half - 4,
                        Component.translatable("stratafront_wgo.editor.world_height", new Object[]{this.heightTier.height()}),
                        () -> {
                            Snapshot before = this.currentSnapshot();
                            this.heightTier = this.heightTier.next();
                            this.history.record(Kind.HEIGHT, before, this.currentSnapshot());
                            this.selectedPreset = detectPreset(this.effects.base(), this.heightTier);
                            this.requestMap();
                            this.rebuildWidgets();
                        }
                    )
                    .setTooltip(
                        Tooltip.create(
                            Component.translatable(
                                this.heightTier.tooltipKey(), new Object[]{this.heightTier.minY(), this.heightTier.maxY(), this.heightTier.height()}
                            )
                        )
                    );
                int footer = layout.footerY();
                AtlasParameterSearch.MapFooterLayout mapFooter = AtlasParameterSearch.computeMapFooter(12, this.mapWidth);
                Button centerBtn = this.button(
                    mapFooter.center().x(), footer, mapFooter.center().width(), this.fitFooter(label("center"), "0,0", mapFooter.center().width()), () -> {
                        this.navigationTarget = null;
                        this.centerX = 0.0;
                        this.centerZ = 0.0;
                        this.span = 24576.0;
                        this.requestMap();
                    }
                );
                centerBtn.setTooltip(Tooltip.create(label("center")));
                boolean measuringNow = this.measureMode || this.measureStart != null;
                Button measureBtn = this.button(
                    mapFooter.measure().x(),
                    footer,
                    mapFooter.measure().width(),
                    this.fitFooter(
                        (Component)(measuringNow ? Component.literal("✓ ").append(label("measure")) : label("measure")),
                        measuringNow ? "✓" : "↔",
                        mapFooter.measure().width()
                    ),
                    this::toggleMeasureMode
                );
                measureBtn.setTooltip(Tooltip.create(label("measure.help")));
                Button copyBtn = this.button(
                    mapFooter.copy().x(),
                    footer,
                    mapFooter.copy().width(),
                    this.fitFooter(label("copy_coords"), "XYZ", mapFooter.copy().width()),
                    this::copyMapCoordinates
                );
                copyBtn.setTooltip(Tooltip.create(label("copy_coords.help")));
                Component compareBase = label(mapFooter.compact() ? "compare_short" : "compare");
                Button compareBtn = this.button(
                    mapFooter.compare().x(),
                    footer,
                    mapFooter.compare().width(),
                    this.fitFooter(
                        (Component)(this.compareMode ? Component.literal("✓ ").append(compareBase) : compareBase),
                        this.compareMode ? "✓" : "A/B",
                        mapFooter.compare().width()
                    ),
                    this::toggleCompareMode
                );
                compareBtn.setTooltip(Tooltip.create(label("compare.help")));
                this.button(
                        mapFooter.cancel().x(),
                        footer,
                        mapFooter.cancel().width(),
                        this.fitFooter(label("cancel"), "×", mapFooter.cancel().width()),
                        this::onClose
                    )
                    .setTooltip(Tooltip.create(label("cancel")));
                this.button(this.panelX, footer, half, label("reset"), this::reset)
                    .setTooltip(Tooltip.create(Component.translatable("stratafront_wgo.editor.reset_tab.help", new Object[]{label(this.tab.key())})));
                this.applyButton = this.button(this.panelX + half + 4, footer, this.panelWidth - half - 4, label("apply"), this::apply);
                int controlsX = layout.controlsX() - extra / 2;
                int controlsWidth = layout.controlsWidth() + extra;
                this.validationButton = (Button)this.addRenderableWidget(
                    Button.builder(Component.empty(), ignored -> this.jumpToInvalid()).bounds(controlsX, layout.validationY(), controlsWidth, 16).build()
                );
                this.refreshValidationGuide();
                int startY = layout.fieldsStartY();
                int row = layout.rowHeight();
                int fit = layout.fit();
                if (diffMode) {
                    this.searchBox = null;
                    this.searchMatches = List.of();
                    this.searchPages = 0;
                    this.settingPages = 0;
                    int navW = 18;
                    int targetW = Math.max(24, controlsWidth - navW * 2 - 4);
                    AtlasScreen.CompareOption target = this.activeCompareOption();
                    this.addRenderableWidget(
                        Button.builder(Component.literal("‹"), ignored -> this.cycleCompareTarget(-1))
                            .bounds(controlsX, layout.searchY(), navW, layout.searchHeight())
                            .tooltip(Tooltip.create(label("compare_prev")))
                            .build()
                    );
                    String bTitle = this.font.plainSubstrByWidth("B: " + target.label().getString(), targetW - 8);
                    this.addRenderableWidget(
                        Button.builder(Component.literal(bTitle), ignored -> this.cycleCompareTarget(1))
                            .bounds(controlsX + navW + 2, layout.searchY(), targetW, layout.searchHeight())
                            .tooltip(
                                Tooltip.create(
                                    Component.translatable(
                                        "stratafront_wgo.editor.compare_pinned",
                                        new Object[]{Long.toString(this.seed), this.heightTier.height(), this.compareDiffs.size()}
                                    )
                                )
                            )
                            .build()
                    );
                    this.addRenderableWidget(
                        Button.builder(Component.literal("›"), ignored -> this.cycleCompareTarget(1))
                            .bounds(controlsX + navW + 2 + targetW + 2, layout.searchY(), navW, layout.searchHeight())
                            .tooltip(Tooltip.create(label("compare_next")))
                            .build()
                    );
                    int actHalf = (controlsWidth - 4) / 2;
                    this.button(controlsX, this.biomeRowY, actHalf, label("compare_snap"), this::snapshotCurrentToCompare)
                        .setTooltip(Tooltip.create(label("compare_snap.help")));
                    Button adopt = this.button(
                        controlsX + actHalf + 4, this.biomeRowY, controlsWidth - actHalf - 4, label("compare_adopt"), this::adoptCompareTarget
                    );
                    adopt.active = this.invalid.isEmpty();
                    adopt.setTooltip(Tooltip.create(label(adopt.active ? "compare_adopt.help" : "invalid_number")));
                    this.compareDiffPages = Math.max(1, (this.compareDiffs.size() + fit - 1) / fit);
                    this.compareDiffPage = Math.min(this.compareDiffPage, this.compareDiffPages - 1);

                    for (int i = this.compareDiffPage * fit; i < Math.min(this.compareDiffs.size(), (this.compareDiffPage + 1) * fit); i++) {
                        AtlasCompare.Difference diff = this.compareDiffs.get(i);
                        Component fullLine = this.formatDifference(diff);
                        String clipped = this.font.plainSubstrByWidth(fullLine.getString(), controlsWidth - 8);
                        Button diffBtn = Button.builder(Component.literal(clipped), ignored -> this.jumpToDifference(diff))
                            .bounds(controlsX, startY, controlsWidth, row - 2)
                            .tooltip(Tooltip.create(fullLine))
                            .build();
                        this.addRenderableWidget(diffBtn);
                        startY += row;
                    }

                    if (this.compareDiffPages > 1) {
                        this.button(controlsX, this.pagerY, 24, Component.literal("‹"), () -> this.pageCompareDiffs(-1)).active = this.compareDiffPage > 0;
                        this.button(controlsX + controlsWidth - 24, this.pagerY, 24, Component.literal("›"), () -> this.pageCompareDiffs(1)).active = this.compareDiffPage
                                + 1
                            < this.compareDiffPages;
                    }

                    if (this.mapWidth != previousWidth || this.mapHeight != previousHeight || this.revision == 0L) {
                        this.requestMap();
                    }
                } else {
                    int auxBtnW = 18;
                    int histBtnW = 18;
                    int searchW = controlsWidth - auxBtnW - histBtnW * 2 - 6;
                    this.searchBox = new EditBox(this.font, controlsX, layout.searchY(), searchW, layout.searchHeight(), label("search_hint"));
                    this.searchBox.setMaxLength(64);
                    this.searchBox.setHint(label("search_hint"));
                    this.searchBox.setValue(this.searchQuery);
                    this.searchBox.setResponder(value -> {
                        if (!value.equals(this.searchQuery)) {
                            this.searchQuery = value;
                            this.searchPage = 0;
                            this.searchCursor = this.searchBox.getCursorPosition();
                            this.focusSearchOnInit = true;
                            this.rebuildWidgets();
                        }
                    });
                    this.addRenderableWidget(this.searchBox);
                    int auxX = controlsX + searchW + 2;
                    if (searching) {
                        Button clear = Button.builder(Component.literal("×"), ignored -> this.clearSearch())
                            .bounds(auxX, layout.searchY(), auxBtnW, layout.searchHeight())
                            .tooltip(Tooltip.create(label("search_clear")))
                            .build();
                        this.addRenderableWidget(clear);
                    } else {
                        AtlasParameterSearch.FieldKey returnTarget = this.resolveReturnTarget();
                        Button back = Button.builder(Component.literal("<-"), ignored -> this.returnToLastField())
                            .bounds(auxX, layout.searchY(), auxBtnW, layout.searchHeight())
                            .build();
                        back.active = returnTarget != null;
                        if (returnTarget != null) {
                            back.setTooltip(
                                Tooltip.create(
                                    Component.translatable("stratafront_wgo.editor.search_return", new Object[]{label(returnTarget.parameter().key())})
                                )
                            );
                        }

                        this.addRenderableWidget(back);
                    }

                    int undoX = auxX + auxBtnW + 2;
                    this.undoButton = (Button)this.addRenderableWidget(
                        Button.builder(Component.literal("↩"), ignored -> this.undo())
                            .bounds(undoX, layout.searchY(), histBtnW, layout.searchHeight())
                            .build()
                    );
                    this.redoButton = (Button)this.addRenderableWidget(
                        Button.builder(Component.literal("↪"), ignored -> this.redo())
                            .bounds(undoX + histBtnW + 2, layout.searchY(), histBtnW, layout.searchHeight())
                            .build()
                    );
                    this.refreshHistoryButtons();

                    if (searching) {
                        this.searchMatches = AtlasParameterSearch.search(this.searchQuery);
                        this.settingPages = 0;
                        this.searchPages = Math.max(1, (this.searchMatches.size() + fit - 1) / fit);
                        this.searchPage = Math.min(this.searchPage, this.searchPages - 1);

                        for (int i = this.searchPage * fit; i < Math.min(this.searchMatches.size(), (this.searchPage + 1) * fit); i++) {
                            AtlasParameter hit = this.searchMatches.get(i);
                            Component tabLabel = label(hit.tab().key());
                            String display = this.font.plainSubstrByWidth(label(hit.key()).getString() + " [" + tabLabel.getString() + "]", controlsWidth - 10);
                            Button hitBtn = Button.builder(Component.literal(display), ignored -> this.jumpToParameter(hit))
                                .bounds(controlsX, startY, controlsWidth, row - 2)
                                .tooltip(Tooltip.create(label(hit.key()).copy().append(Component.literal(" · ")).append(tabLabel)))
                                .build();
                            this.addRenderableWidget(hitBtn);
                            startY += row;
                        }

                        if (this.searchPages > 1) {
                            this.button(controlsX, this.pagerY, 24, Component.literal("‹"), () -> this.pageSearch(-1)).active = this.searchPage > 0;
                            this.button(controlsX + controlsWidth - 24, this.pagerY, 24, Component.literal("›"), () -> this.pageSearch(1)).active = this.searchPage
                                    + 1
                                < this.searchPages;
                        }
                    } else {
                        this.searchMatches = List.of();
                        this.searchPages = 0;
                        if (biome) {
                            this.button(controlsX, this.biomeRowY, 20, Component.literal("‹"), () -> this.browseBiome(-1))
                                .setTooltip(Tooltip.create(label("previous_biome")));
                            this.button(controlsX + controlsWidth - 20, this.biomeRowY, 20, Component.literal("›"), () -> this.browseBiome(1))
                                .setTooltip(Tooltip.create(label("next_biome")));
                        }

                        List<AtlasParameter> parameters = this.tab.parameters();
                        this.settingPages = (parameters.size() + fit - 1) / fit;
                        this.settingPage = Math.min(this.settingPage, this.settingPages - 1);

                        for (int i = this.settingPage * fit; i < Math.min(parameters.size(), (this.settingPage + 1) * fit); i++) {
                            this.parameterField(parameters.get(i), controlsX, startY, controlsWidth, row);
                            startY += row;
                        }

                        if (this.settingPages > 1) {
                            this.button(controlsX, this.pagerY, 24, Component.literal("‹"), () -> this.pageSettings(-1)).active = this.settingPage > 0;
                            this.button(controlsX + controlsWidth - 24, this.pagerY, 24, Component.literal("›"), () -> this.pageSettings(1)).active = this.settingPage
                                    + 1
                                < this.settingPages;
                        }
                    }

                    if (this.focusSearchOnInit && this.searchBox != null) {
                        this.focusSearchOnInit = false;
                        this.setFocused(this.searchBox);
                        this.searchBox.setFocused(true);
                        int clamped = Math.clamp(this.searchCursor, 0, this.searchQuery.length());
                        this.searchBox.setCursorPosition(clamped);
                        this.searchBox.setHighlightPos(clamped);
                    } else {
                        this.focusFieldOnInit = null;
                    }

                    if (this.mapWidth != previousWidth || this.mapHeight != previousHeight || this.revision == 0L) {
                        this.requestMap();
                    }
                }
            }
        }
    }

    private Component seedLabel() {
        return Component.translatable("stratafront_wgo.editor.seed", new Object[]{Long.toString(this.seed)});
    }

    private void openNavigation() {
        this.mapDrag = this.mapPanning = this.dividerDrag = false;
        this.navigationDraft = "";
        this.navigationOpen = true;
        this.rebuildWidgets();
    }

    private void initNavigation() {
        Dialog dialog = AtlasNavigation.dialog(this.width, this.height);
        this.navigationInput = new EditBox(this.font, dialog.left(), dialog.inputY(), dialog.contentWidth(), 19, label("navigate_title"));
        this.navigationInput.setMaxLength(256);
        this.navigationInput.setHint(Component.literal("53760 -53760"));
        this.navigationInput.setValue(this.navigationDraft);
        this.addRenderableWidget(this.navigationInput);
        this.button(dialog.left(), dialog.buttonsY(), dialog.buttonWidth(), label("cancel"), this::closeNavigation);
        this.navigationSubmit = this.button(
            dialog.left() + dialog.buttonWidth() + 6, dialog.buttonsY(), dialog.buttonWidth(), label("navigate_go"), this::submitNavigation
        );
        this.navigationInput.setResponder(this::validateNavigation);
        this.validateNavigation(this.navigationDraft);
        this.setFocused(this.navigationInput);
        this.navigationInput.setFocused(true);
    }

    private void validateNavigation(String text) {
        this.navigationDraft = text;
        this.navigationResult = AtlasNavigation.parse(text, AtlasNavigation.limits(this.span, this.mapWidth, this.mapHeight));
        this.navigationSubmit.active = this.navigationResult.valid();
        this.navigationInput.setTextColor(!this.navigationResult.valid() && !text.isBlank() ? -23901 : -1645868);
    }

    private void submitNavigation() {
        this.validateNavigation(this.navigationInput.getValue());
        if (this.navigationResult.valid()) {
            this.navigationTarget = this.navigationResult.point();
            this.centerX = this.navigationTarget.x();
            this.centerZ = this.navigationTarget.z();
            this.requestMap();
            this.closeNavigation();
        }
    }

    private void closeNavigation() {
        this.navigationOpen = this.suppressNavigationKey = false;
        this.navigationDraft = "";
        this.navigationInput = null;
        this.navigationSubmit = null;
        this.navigationResult = null;
        this.rebuildWidgets();
    }

    private void drawNavigation(GuiGraphicsExtractor graphics) {
        Dialog dialog = AtlasNavigation.dialog(this.width, this.height);
        int x = dialog.left();
        int y = dialog.y();
        int w = dialog.contentWidth();
        graphics.fill(dialog.x(), y, dialog.x() + dialog.width(), y + dialog.height(), -14536910);
        graphics.fill(dialog.x(), y, dialog.x() + dialog.width(), y + 2, -5321832);
        this.drawClipped(graphics, label("navigate_title"), x, y + 11, w, -1645868);
        this.drawClipped(graphics, label("navigate_note"), x, y + 26, w, -5194574);
        graphics.text(this.font, "X Z     /     X Y Z     /     /tp @s X Y Z", x, y + 41, -5321832, false);
        Limits limits = AtlasNavigation.limits(this.span, this.mapWidth, this.mapHeight);
        Component status;
        int color;
        if (this.navigationResult.valid()) {
            Point target = this.navigationResult.point();
            status = Component.translatable("stratafront_wgo.editor.navigate_marker", new Object[]{target.x(), target.z()});
            color = -5321832;
        } else {
            status = (Component)(this.navigationResult.issue() == Issue.FORMAT
                ? label("navigate_format")
                : Component.translatable("stratafront_wgo.editor.navigate_limit", new Object[]{limits.x(), limits.z()}));
            color = this.navigationResult.issue() == Issue.EMPTY ? -5194574 : -23901;
        }

        this.drawClipped(graphics, status, x, y + 81, w, color);
        this.drawClipped(graphics, label("navigate_preview"), x, y + 97, w, -5194574);
    }

    private void clearSearch() {
        this.searchQuery = "";
        this.searchPage = 0;
        this.focusSearchOnInit = false;
        this.rebuildWidgets();
    }

    private void pageSearch(int direction) {
        int page = Math.clamp(this.searchPage + direction, 0, Math.max(0, this.searchPages - 1));
        if (page != this.searchPage) {
            this.searchPage = page;
            this.rebuildWidgets();
        }
    }

    private void refreshValidationGuide() {
        boolean valid = this.invalid.isEmpty();
        if (this.applyButton != null) {
            this.applyButton.active = valid;
        }
        if (valid) {
            this.lastInvalidTarget = null;
        }

        if (this.validationButton != null) {
            this.validationButton.visible = this.validationButton.active = !valid;
            if (!valid) {
                AtlasParameterSearch.FieldKey next = AtlasParameterSearch.nextInvalid(this.invalid, this.lastInvalidTarget);
                Component title = label(next.parameter().key());
                if (next.biome() != null) {
                    title = title.copy().append(" · ").append(biomeName(next.biome()));
                }

                this.validationButton
                    .setMessage(
                        Component.translatable("stratafront_wgo.editor.jump_invalid", new Object[]{this.invalid.size()})
                            .withStyle(style -> style.withColor(16753315))
                    );
                this.validationButton
                    .setTooltip(
                        Tooltip.create(
                            Component.translatable("stratafront_wgo.editor.jump_invalid.help", new Object[]{label(next.parameter().tab().key()), title})
                        )
                    );
            }
        }
    }

    private void jumpToInvalid() {
        AtlasParameterSearch.FieldKey target = AtlasParameterSearch.nextInvalid(this.invalid, this.lastInvalidTarget);
        if (target != null) {
            this.lastInvalidTarget = target;
            this.presetChooser = false;
            if (this.compareMode) {
                this.compareDiffView = false;
            }

            if (target.biome() != null) {
                this.selected = target.biome();
            }

            this.jumpToParameter(target.parameter());
        }
    }

    private void jumpToParameter(AtlasParameter target) {
        AtlasParameterSearch.FieldKey nextKey = new AtlasParameterSearch.FieldKey(target, target.biomeSpecific() ? this.selected : null);
        if (this.lastFocusedField != null && !this.lastFocusedField.equals(nextKey)) {
            this.previousFocusedField = this.lastFocusedField;
        }

        this.lastFocusedField = nextKey;
        this.highlightedField = nextKey;
        this.focusFieldOnInit = nextKey;
        this.searchQuery = "";
        this.searchPage = 0;
        this.focusSearchOnInit = false;
        this.tab = target.tab();
        AtlasParameterSearch.EditorLayout nextLayout = AtlasParameterSearch.computeLayout(this.width, this.height, this.tab == AtlasParameter.Tab.BIOMES, false);
        this.settingPage = AtlasParameterSearch.pageOf(target, nextLayout.fit());
        this.rebuildWidgets();
    }

    private AtlasParameterSearch.FieldKey resolveReturnTarget() {
        if (this.lastFocusedField == null) {
            return null;
        } else if (!this.isFieldVisible(this.lastFocusedField)) {
            return this.lastFocusedField;
        } else {
            return this.previousFocusedField != null && !this.previousFocusedField.equals(this.lastFocusedField) ? this.previousFocusedField : null;
        }
    }

    private boolean isFieldVisible(AtlasParameterSearch.FieldKey key) {
        if (key.parameter().tab() != this.tab) {
            return false;
        }

        if (key.biome() != null && key.biome() != this.selected) {
            return false;
        }

        AtlasParameterSearch.EditorLayout currentLayout = AtlasParameterSearch.computeLayout(
            this.width, this.height, this.tab == AtlasParameter.Tab.BIOMES, false
        );
        return AtlasParameterSearch.pageOf(key.parameter(), currentLayout.fit()) == this.settingPage;
    }

    private void returnToLastField() {
        AtlasParameterSearch.FieldKey target = this.resolveReturnTarget();
        if (target != null) {
            if (target.equals(this.previousFocusedField)) {
                AtlasParameterSearch.FieldKey old = this.lastFocusedField;
                this.lastFocusedField = target;
                this.previousFocusedField = old;
            }

            if (target.biome() != null) {
                this.selected = target.biome();
            }

            this.tab = target.parameter().tab();
            AtlasParameterSearch.EditorLayout nextLayout = AtlasParameterSearch.computeLayout(
                this.width, this.height, this.tab == AtlasParameter.Tab.BIOMES, false
            );
            this.settingPage = AtlasParameterSearch.pageOf(target.parameter(), nextLayout.fit());
            this.highlightedField = target;
            this.focusFieldOnInit = target;
            this.rebuildWidgets();
        }
    }

    private void selectTab(AtlasParameter.Tab selectedTab) {
        this.tab = selectedTab;
        this.settingPage = 0;
        this.searchQuery = "";
        this.searchPage = 0;
        if (this.compareMode) {
            this.compareDiffView = false;
        }

        this.rebuildWidgets();
    }

    private void toggleCompareMode() {
        this.hover = null;
        this.hoveringSky = false;
        if (this.compareMode) {
            this.compareMode = false;
            this.dividerDrag = false;
            this.compareRendered = null;
            this.compareRenderedContext = null;
            this.compareMapTerrain = null;
            if (this.compareTexturePresent) {
                this.minecraft.getTextureManager().release(COMPARE_TEXTURE);
                this.compareTexturePresent = false;
            }

            if (!this.mapReady()) {
                this.requestMap();
            } else {
                this.refreshElevation();
            }

            this.rebuildWidgets();
        } else {
            this.compareMode = true;
            this.compareDiffView = true;
            this.compareDiffPage = 0;
            this.dividerDrag = false;
            this.loadCompareOptions(true);
            this.refreshCompareState();
            this.requestMap();
            this.rebuildWidgets();
        }
    }

    private void loadCompareOptions(boolean pickInitialDifferent) {
        List<AtlasScreen.CompareOption> built = new ArrayList<>();
        if (this.compareSnapshot != null) {
            built.add(new AtlasScreen.CompareOption(label("compare_snapshot_name"), this.compareSnapshot));
        }

        for (AtlasPreset preset : AtlasPreset.values()) {
            built.add(new AtlasScreen.CompareOption(Component.translatable(preset.titleKey()), preset.settings()));
        }

        try {
            for (Entry entry : this.presetLibrary.read()) {
                built.add(new AtlasScreen.CompareOption(Component.literal(entry.name()), entry.preset().effects()));
            }
        } catch (IOException var7) {
        }

        this.compareOptions = List.copyOf(built);
        if (pickInitialDifferent && !this.compareOptions.isEmpty()) {
            int picked = 0;

            for (int i = 0; i < this.compareOptions.size(); i++) {
                if (!this.compareOptions.get(i).settings().sameParametersAs(this.settings)) {
                    picked = i;
                    break;
                }
            }

            this.compareOptionIndex = picked;
        } else if (!this.compareOptions.isEmpty()) {
            this.compareOptionIndex = Math.floorMod(this.compareOptionIndex, this.compareOptions.size());
        } else {
            this.compareOptionIndex = 0;
        }
    }

    private AtlasScreen.CompareOption activeCompareOption() {
        if (this.compareOptions.isEmpty()) {
            this.loadCompareOptions(true);
        }

        return this.compareOptions.isEmpty()
            ? new AtlasScreen.CompareOption(Component.translatable(AtlasPreset.STRATAFRONT.titleKey()), AtlasPreset.STRATAFRONT.settings())
            : this.compareOptions.get(Math.floorMod(this.compareOptionIndex, this.compareOptions.size()));
    }

    private void refreshCompareState() {
        if (this.compareOptions.isEmpty()) {
            this.loadCompareOptions(true);
        }

        this.compareDiffs = AtlasCompare.diff(this.settings, this.activeCompareOption().settings());
    }

    private void cycleCompareTarget(int delta) {
        if (this.compareOptions.isEmpty()) {
            this.loadCompareOptions(true);
        }

        if (!this.compareOptions.isEmpty()) {
            this.compareOptionIndex = Math.floorMod(this.compareOptionIndex + delta, this.compareOptions.size());
            this.compareDiffPage = 0;
            this.refreshCompareState();
            this.requestMap();
            this.rebuildWidgets();
        }
    }

    private void snapshotCurrentToCompare() {
        this.compareSnapshot = this.effects;
        this.loadCompareOptions(false);
        this.compareOptionIndex = 0;
        this.compareDiffPage = 0;
        this.refreshCompareState();
        this.requestMap();
        this.rebuildWidgets();
    }

    private void adoptCompareTarget() {
        if (this.invalid.isEmpty()) {
            AtlasLivingEffects target = this.activeCompareOption().effects();
            Snapshot before = this.currentSnapshot();
            Snapshot after = new Snapshot(target.withBase(target.base().withAlgorithmVersion(TerrainSettings.CURRENT_ALGORITHM_VERSION)), this.heightTier, Map.of());
            if (this.history.record(Kind.COMPARE_ADOPT, before, after)) {
                this.restoreSelection(after);
            }
            this.rebuildWidgets();
        }
    }

    private void pageCompareDiffs(int direction) {
        int page = Math.clamp(this.compareDiffPage + direction, 0, Math.max(0, this.compareDiffPages - 1));
        if (page != this.compareDiffPage) {
            this.compareDiffPage = page;
            this.rebuildWidgets();
        }
    }

    private void jumpToDifference(AtlasCompare.Difference diff) {
        if (diff.biome() != null) {
            this.selected = diff.biome();
        }

        this.compareDiffView = false;
        this.jumpToParameter(diff.parameter());
    }

    private Component formatDifference(AtlasCompare.Difference diff) {
        String name = label(diff.parameter().key()).getString();
        if (diff.biome() != null) {
            name = name + " (" + biomeName(diff.biome()).getString() + ")";
        }

        return diff.parameter().isToggle() || diff.parameter().woodlandWeight(diff.biome()) && diff.leftValue() > 0.0 != diff.rightValue() > 0.0
            ? Component.literal(name + ": ").append(onOff(diff.leftValue() > 0.0)).append(" → ").append(onOff(diff.rightValue() > 0.0))
            : Component.literal(name + ": " + AtlasCompare.formatNumber(diff.leftValue()) + " → " + AtlasCompare.formatNumber(diff.rightValue()));
    }

    private Component currentVariantLabel() {
        Component title = (Component)(this.selectedPreset != null ? Component.translatable(this.selectedPreset.titleKey()) : label("compare_custom_name"));
        return (Component)(this.effects.enabled() ? title.copy().append(label("living_badge")) : title);
    }

    private boolean compareReady() {
        return this.compareMode && this.mapReady() && this.compareRendered != null && this.compareTexturePresent;
    }

    private void cycleLayer(int delta) {
        this.selectLayer(AtlasLayerPicker.adjacentLayer(this.layer, delta));
    }

    private void openLayerPicker() {
        this.layerPicker = true;
        this.legendLayer = this.layer;
        this.rebuildWidgets();
    }

    private void closeLayerPicker() {
        this.layerPicker = false;
        this.legendLayer = null;
        this.rebuildWidgets();
    }

    private AtlasLayerPicker.Layout layerPickerLayout() {
        return AtlasLayerPicker.layout(this.width, this.height, AtlasLayerPicker.MAP_LAYERS.size());
    }

    private void initLayerPicker() {
        AtlasLayerPicker.Layout box = this.layerPickerLayout();

        for (int i = 0; i < AtlasLayerPicker.MAP_LAYERS.size(); i++) {
            AtlasRaster.Layer option = AtlasLayerPicker.MAP_LAYERS.get(i);
            AtlasLayerPicker.Cell position = box.button(i);
            Component title = label(layerKey(option));
            String buttonText = (option == this.layer ? "• " : "") + title.getString();
            String clipped = this.font.plainSubstrByWidth(buttonText, position.width() - 8);
            Button b = this.button(position.x(), position.y(), position.width(), Component.literal(clipped), () -> {
                if (this.layer == option) {
                    this.closeLayerPicker();
                } else {
                    this.layerPicker = false;
                    this.legendLayer = null;
                    this.selectLayer(option);
                }
            });
            b.setTooltip(Tooltip.create(title.copy().append("\n").append(label("legend." + layerKey(option).substring(6)))));
            b.setTooltipDelay(Duration.ofMillis(900L));
        }

        AtlasLayerPicker.Cell close = box.closeButton();
        this.button(close.x(), close.y(), close.width(), label("layer_picker.close"), this::closeLayerPicker);
    }

    private void drawLayerPicker(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        AtlasLayerPicker.Layout box = this.layerPickerLayout();
        graphics.fill(box.x(), box.y(), box.x() + box.width(), box.y() + box.height(), -14536910);
        graphics.fill(box.x(), box.y(), box.x() + box.width(), box.y() + 1, -11309976);
        this.drawClipped(graphics, label("layer_picker.title"), box.x() + 10, box.y() + 8, box.width() - 20, -1645868);
        int i = -1;

        for (int j = 0; j < AtlasLayerPicker.MAP_LAYERS.size(); j++) {
            if (box.button(j).contains(mouseX, mouseY)) {
                i = j;
                break;
            }
        }

        if (i < 0 && this.getFocused() instanceof Button b) {
            for (int j = 0; j < AtlasLayerPicker.MAP_LAYERS.size(); j++) {
                AtlasLayerPicker.Cell cell = box.button(j);
                if (b.getX() == cell.x() && b.getY() == cell.y()) {
                    i = j;
                    break;
                }
            }
        }

        if (i >= 0) {
            this.legendLayer = AtlasLayerPicker.MAP_LAYERS.get(i);
        }

        AtlasRaster.Layer legend = this.legendLayer == null ? this.layer : this.legendLayer;
        List<AtlasThematic.Entry> entries = AtlasThematic.legend(legend);
        int y = box.legendY();
        graphics.fill(box.x() + 9, y - 4, box.x() + box.width() - 9, y - 3, -11309976);
        this.drawClipped(graphics, label(layerKey(legend)), box.x() + 10, y, box.width() - 20, -5321832);
        if (entries.isEmpty()) {
            int lineY = y + 13;

            for (String line : this.wrapLines(label("legend." + layerKey(legend).substring(6)).getString(), box.width() - 20)) {
                if (lineY + 9 > box.closeButton().y() - 2) {
                    break;
                }

                graphics.text(this.font, line, box.x() + 10, lineY, -5194574, false);
                lineY += 11;
            }
        } else {
            for (int j = 0; j < entries.size(); j++) {
                AtlasLayerPicker.Cell swatch = box.swatch(j);
                if (swatch.y() + swatch.height() > box.closeButton().y() - 2) {
                    break;
                }
                AtlasThematic.Entry entry = entries.get(j);
                graphics.fill(swatch.x(), swatch.y() + 1, swatch.x() + 7, swatch.y() + 8, entry.opaque());
                Component entryLabel = label(entry.key());
                this.drawClipped(graphics, entryLabel, swatch.x() + 10, swatch.y(), swatch.width() - 10, -1645868);
                if (swatch.contains(mouseX, mouseY) && this.font.width(entryLabel) > swatch.width() - 10) {
                    graphics.setTooltipForNextFrame(entryLabel, mouseX, mouseY);
                }
            }
        }
    }

    private void selectLayer(AtlasRaster.Layer next) {
        if (this.layer != next) {
            this.layer = next;
            this.hover = null;
            this.hoveringSky = false;
            if (this.layer.workerRecolor()) {
                this.requestMap(false);
                this.rebuildWidgets();
            } else {
                WorldBounds bounds = this.heightTier.toWorldBounds();
                boolean leftFresh = this.rendered != null
                    && this.previewTerrain != null
                    && this.previewTerrain.settings().equals(this.settings)
                    && this.previewTerrain.bounds().equals(bounds)
                    && this.pending == null
                    && this.revision == this.scheduledRevision
                    && Math.abs(this.rendered.view().x() - this.centerX) < 1.0E-6
                    && Math.abs(this.rendered.view().z() - this.centerZ) < 1.0E-6
                    && Math.abs(this.rendered.view().span() - this.span) < 1.0E-6;
                if (this.compareMode) {
                    TerrainSettings rightSettings = this.activeCompareOption().settings();
                    boolean rightFresh = this.compareRendered != null
                        && this.compareTerrain != null
                        && this.compareTerrain.settings().equals(rightSettings)
                        && this.compareTerrain.bounds().equals(bounds);
                    if (leftFresh && rightFresh) {
                        AtlasCompare.Pair recolored = AtlasCompare.recolorPair(
                            new AtlasCompare.Pair(this.rendered, this.compareRendered), this.previewTerrain, this.compareTerrain, this.layer
                        );
                        this.install(new AtlasScreen.RenderResult(recolored.left(), recolored.right(), true));
                    } else {
                        this.requestMap();
                    }
                } else if (leftFresh) {
                    this.install(new AtlasScreen.RenderResult(AtlasRaster.recolor(this.rendered, this.previewTerrain, this.layer), null, false));
                } else {
                    this.requestMap();
                }

                this.rebuildWidgets();
            }
        }
    }

    private void toggleMeasureMode() {
        this.discardSection();
        if (!this.measureMode && this.measureStart == null) {
            this.measureMode = true;
            if (this.layer == AtlasRaster.Layer.RELIEF_3D) {
                this.layer = AtlasRaster.Layer.BIOMES;
                this.requestMap();
            }
        } else {
            this.measureMode = false;
            this.measureStart = this.measureEnd = null;
            this.elevation = null;
        }

        this.rebuildWidgets();
    }

    private boolean mapReady() {
        return this.rendered != null && this.pending == null && !this.renderError && this.revision == this.scheduledRevision;
    }

    private AtlasCompare.Hit pickMap(double mouseX, double mouseY) {
        return this.mapReady() && (!this.compareMode || this.compareReady())
            ? AtlasCompare.pick(
                this.rendered, this.compareMode ? this.compareRendered : null, this.compareSplit, this.mapWidth, this.mapHeight, mouseX - 12.0, mouseY - 103.0
            )
            : null;
    }

    private void copyMapCoordinates() {
        if (this.mapReady() && !this.hoveringSky) {
            AtlasCompare.Hit point = this.hover;
            if (point == null && this.layer != AtlasRaster.Layer.RELIEF_3D) {
                point = this.measureEnd != null ? this.measureEnd : this.measureStart;
            }

            int tx = point == null ? (int)Math.round(this.centerX) : point.blockX();
            int tz = point == null ? (int)Math.round(this.centerZ) : point.blockZ();
            int ty = point == null
                ? AtlasRaster.teleportY(this.previewTerrain, tx, tz)
                : point.teleportY(this.previewTerrain, this.compareReady() ? this.compareTerrain : null);
            String cmd = AtlasRaster.formatTeleportCommand(tx, ty, tz);
            this.minecraft.keyboardHandler.setClipboard(cmd);
            this.mapToast = Component.translatable("stratafront_wgo.editor.coords_copied", new Object[]{cmd});
            this.mapToastUntilNanos = System.nanoTime() + 2500000000L;
        }
    }

    private void setMeasurePoint(AtlasCompare.Hit point) {
        if (this.measureStart != null && this.measureEnd == null) {
            this.measureEnd = point;
        } else {
            this.measureStart = point;
            this.measureEnd = null;
        }

        this.refreshElevation();
    }

    private void refreshElevation() {
        this.discardSection();
        AtlasProfile profile = this.compareMode && this.compareRendered == null
            ? null
            : AtlasProfile.sample(this.rendered, this.compareMode ? this.compareRendered : null, this.measureStart, this.measureEnd);
        this.elevation = profile == null ? null : new AtlasProfileOverlay(profile, this.mapWidth, this.mapHeight);
    }

    private boolean sectionAvailable() {
        if (!this.presetChooser
            && !this.navigationOpen
            && this.section == null
            && this.invalid.isEmpty()
            && this.mapReady()
            && this.elevation != null
            && this.layer != AtlasRaster.Layer.RELIEF_3D) {
            Path path = AtlasProfile.path(this.rendered.view(), this.measureStart, this.measureEnd);
            return path != null && path.size() > 1;
        } else {
            return false;
        }
    }

    private void openSection() {
        if (this.sectionAvailable()) {
            Request input = AtlasSection.capture(this.rendered, this.measureStart, this.measureEnd, this.previewTerrain);
            if (input != null) {
                this.mapDrag = this.mapPanning = this.dividerDrag = false;
                this.hover = null;
                this.section = new AtlasSectionPanel(input, ATLAS_WORKER, this.compareMode);
                this.rebuildWidgets();
            }
        }
    }

    private void discardSection() {
        if (this.section != null) {
            this.section.close(this.minecraft.getTextureManager());
            this.section = null;
        }
    }

    private void pageSettings(int direction) {
        int page = Math.clamp(this.settingPage + direction, 0, this.settingPages - 1);
        if (page != this.settingPage) {
            this.settingPage = page;
            this.rebuildWidgets();
        }
    }

    private void addPresetHeader(int gridWidth) {
        int histBtnW = 18;
        int historyWidth = histBtnW * 2 + 2;
        int right = (this.width + gridWidth) / 2;
        int available = gridWidth - this.font.width(label("preset_picker_title")) - historyWidth - 20;
        Component title = label("living_effects");
        if (this.font.width(title) + Checkbox.getBoxSize(this.font) + 4 > available) {
            title = label("living_short");
        }

        this.livingCheck = Checkbox.builder(title, this.font)
            .pos(0, 7)
            .selected(this.effects.enabled())
            .tooltip(Tooltip.create(label("living_effects.help")))
            .onValueChange((box, enabled) -> {
                if (enabled != this.effects.enabled()) {
                    Snapshot before = this.currentSnapshot();
                    this.replaceState(this.effects.toggle());
                    this.history.record(Kind.LIVING, before, this.currentSnapshot());
                    this.refreshHistoryButtons();
                }
            })
            .build();
        this.livingCheck.setX(right - this.livingCheck.getWidth());
        this.addRenderableWidget(this.livingCheck);
        int redoX = this.livingCheck.getX() - histBtnW - 6;
        int undoX = redoX - histBtnW - 2;
        this.undoButton = (Button)this.addRenderableWidget(
            Button.builder(Component.literal("↩"), ignored -> this.undo()).bounds(undoX, 6, histBtnW, 17).build()
        );
        this.redoButton = (Button)this.addRenderableWidget(
            Button.builder(Component.literal("↪"), ignored -> this.redo()).bounds(redoX, 6, histBtnW, 17).build()
        );
        this.refreshHistoryButtons();
    }

    private void refreshHistoryButtons() {
        if (this.undoButton != null) {
            AtlasHistory.Entry undoEntry = this.history.peekUndo();
            this.undoButton.active = undoEntry != null;
            Component undoHint = undoEntry == null
                ? label("history.no_undo")
                : Component.translatable(
                    "stratafront_wgo.editor.history.undo_step",
                    new Object[]{Component.translatable(undoEntry.kind().langKey()), this.history.undoSize()}
                );
            this.undoButton.setTooltip(Tooltip.create(undoHint));
        }

        if (this.redoButton != null) {
            AtlasHistory.Entry redoEntry = this.history.peekRedo();
            this.redoButton.active = redoEntry != null;
            Component redoHint = redoEntry == null
                ? label("history.no_redo")
                : Component.translatable(
                    "stratafront_wgo.editor.history.redo_step",
                    new Object[]{Component.translatable(redoEntry.kind().langKey()), this.history.redoSize()}
                );
            this.redoButton.setTooltip(Tooltip.create(redoHint));
        }
    }

    private void initPresets() {
        int gridWidth = Math.min(392, this.width - 24);
        int x0 = (this.width - gridWidth) / 2;
        if (this.pendingWarningPreset != null) {
            AtlasPreset warned = this.pendingWarningPreset;
            int panelW = Math.min(416, this.width - 10);
            int textW = Math.max(120, panelW - 48);
            int lineStep = 9 + 3;
            int lineCount = this.wrapLines(label("warning_gigaphilia_body").getString(), textW).size();
            int contentH = 30 + lineCount * lineStep + 10 + 20 + 14;
            int boxTop = Math.max(32, (this.height - contentH) / 2);
            int boxBot = Math.min(this.height - 12, boxTop + contentH);
            int btnW = Math.min(168, (gridWidth - 10) / 2);
            int btnY = Math.max(boxTop + 34, boxBot - 30);
            this.button(this.width / 2 - btnW - 5, btnY, btnW, label("warning_cancel"), () -> {
                this.pendingWarningPreset = null;
                this.rebuildWidgets();
            });
            this.button(this.width / 2 + 5, btnY, btnW, label("warning_confirm"), () -> {
                this.pendingWarningPreset = null;
                this.selectBuiltinPreset(warned);
            }).active = this.invalid.isEmpty();
        } else if (this.pendingDeletePreset != null) {
            String target = this.pendingDeletePreset;
            int panelW = Math.min(416, this.width - 10);
            int textW = Math.max(120, panelW - 48);
            int lineStep = 9 + 3;
            int lineCount = this.wrapLines(Component.translatable("stratafront_wgo.editor.preset_delete_body", new Object[]{target}).getString(), textW).size();
            int contentH = 30 + lineCount * lineStep + 10 + 20 + 14;
            int boxTop = Math.max(32, (this.height - contentH) / 2);
            int boxBot = Math.min(this.height - 12, boxTop + contentH);
            int btnW = Math.min(168, (gridWidth - 10) / 2);
            int btnY = Math.max(boxTop + 34, boxBot - 30);
            this.button(this.width / 2 - btnW - 5, btnY, btnW, label("cancel"), () -> {
                this.pendingDeletePreset = null;
                this.rebuildWidgets();
            });
            this.button(this.width / 2 + 5, btnY, btnW, label("preset_delete_confirm"), () -> this.confirmDeletePreset(target));
        } else if (this.pendingImportPreset != null) {
            AtlasScreen.PendingImport pending = this.pendingImportPreset;
            AtlasScreen.ImportModalLayout m = this.importModalLayout(pending);
            int page = Math.min(pending.page(), m.totalPages() - 1);
            this.button(m.textX(), m.btnY(), m.btnW(), label("cancel"), () -> {
                this.pendingImportPreset = null;
                this.rebuildWidgets();
            });
            this.button(m.textX() + m.textW() - m.btnW(), m.btnY(), m.btnW(), label("import_apply"), () -> {
                AtlasScreen.PendingImport confirmed = this.pendingImportPreset;
                this.pendingImportPreset = null;
                if (confirmed != null) {
                    this.presetStatus = label("preset_code_loaded");
                    this.loadPreset(confirmed.preset(), false);
                }
            }).active = this.invalid.isEmpty();
            if (m.totalPages() > 1) {
                int center = m.textX() + m.textW() / 2;
                int navBtnW = 20;
                int navLeft = Math.max(m.textX() + m.btnW() + 4, center - 54);
                int navRight = Math.min(m.textX() + m.textW() - m.btnW() - navBtnW - 4, center + 34);
                this.button(navLeft, m.btnY(), navBtnW, Component.literal("‹"), () -> this.pageImportDiffs(-1)).active = page > 0;
                this.button(navRight, m.btnY(), navBtnW, Component.literal("›"), () -> this.pageImportDiffs(1)).active = page + 1 < m.totalPages();
            }
        } else {
            this.addPresetHeader(gridWidth);
            int columnWidth = (gridWidth - 8) / 2;
            this.button(x0, 29, columnWidth, label("preset_builtin"), () -> this.selectPresetTab(false)).active = this.customPresetTab;
            this.button(x0 + columnWidth + 8, 29, columnWidth, label("preset_custom"), () -> this.selectPresetTab(true)).active = !this.customPresetTab;
            Component tracesTitle = label("water_wind_traces");
            if (this.font.width(tracesTitle) + Checkbox.getBoxSize(this.font) + 8 > gridWidth) {
                tracesTitle = label("water_wind_traces_short");
            }

            this.waterWindCheck = Checkbox.builder(tracesTitle, this.font)
                .pos(x0, 53)
                .selected(this.effects.base().waterWindTracesEnabled())
                .tooltip(Tooltip.create(label("water_wind_traces.help")))
                .onValueChange((box, enabled) -> {
                    if (enabled != this.effects.base().waterWindTracesEnabled()) {
                        Snapshot before = this.currentSnapshot();
                        this.replaceState(this.effects.withBase(this.effects.base().withOption(WorldOption.WATER_WIND_TRACES, enabled ? 1.0 : 0.0)));
                        this.history.record(Kind.WATER_WIND, before, this.currentSnapshot());
                        this.refreshHistoryButtons();
                    }
                })
                .build();
            this.addRenderableWidget(this.waterWindCheck);
            int footerY = this.height - 31;
            int sideBtnW = Math.min(86, (gridWidth - 16) / 4);
            int customBtnW = gridWidth - sideBtnW * 2 - 12;
            this.button(x0, footerY, sideBtnW, label("cancel"), () -> this.minecraft.gui.setScreen(this.parent));
            if (this.invalid.isEmpty()) {
                this.button(x0 + sideBtnW + 6, footerY, customBtnW, label("open_atlas_custom"), () -> {
                    this.presetChooser = false;
                    this.requestMap();
                    this.rebuildWidgets();
                }).setTooltip(Tooltip.create(label("open_atlas_custom.help")));
            } else {
                this.validationButton = this.button(x0 + sideBtnW + 6, footerY, customBtnW, Component.empty(), this::jumpToInvalid);
            }

            this.applyButton = this.button(x0 + sideBtnW + 6 + customBtnW + 6, footerY, sideBtnW, label("apply"), this::apply);
            this.refreshValidationGuide();
            if (!this.customPresetTab) {
                AtlasPreset[] presets = AtlasPreset.values();
                int reservedBottom = this.height >= 265 ? 104 : 44;
                int perPage = Math.max(2, (this.height - 75 - reservedBottom) / 23 * 2);
                if (presets.length > perPage) {
                    reservedBottom = this.height >= 290 ? 128 : 66;
                    perPage = Math.max(2, (this.height - 75 - reservedBottom) / 23 * 2);
                }

                int lastPage = (presets.length - 1) / perPage;
                this.presetPage = Math.min(this.presetPage, lastPage);

                for (int i = 0; i < perPage && i + this.presetPage * perPage < presets.length; i++) {
                    AtlasPreset preset = presets[i + this.presetPage * perPage];
                    boolean isSelected = preset == this.selectedPreset;
                    Component presetTitle = Component.translatable(preset.titleKey());
                    Component title = (Component)(isSelected
                        ? Component.literal("✓ ").append(presetTitle)
                        : (preset.hasHeavyWarning() ? Component.literal("⚠ ").append(presetTitle) : presetTitle));
                    Button b = this.button(x0 + i % 2 * (columnWidth + 8), 75 + i / 2 * 23, columnWidth, title, () -> {
                        if (preset.hasHeavyWarning() && this.selectedPreset != preset) {
                            this.pendingWarningPreset = preset;
                            this.rebuildWidgets();
                        } else {
                            this.selectBuiltinPreset(preset);
                        }
                    });
                    boolean canReplace = this.invalid.isEmpty();
                    b.active = !isSelected && canReplace;
                    b.setTooltip(Tooltip.create((Component)(canReplace ? Component.translatable(preset.descriptionKey()) : label("invalid_number"))));
                }

                this.presetNavigation(x0, gridWidth, lastPage);
                // Dedicated Share/Paste SF13 short-code row (never colliding with page arrows or description card)
                int shareY = lastPage > 0 ? this.height - 78 : this.height - 54;
                if (gridWidth >= 120) {
                    int half = (gridWidth - 6) / 2;
                    this.button(x0, shareY, half, label("preset_copy_code"), this::copyShareCode).active = this.invalid.isEmpty();
                    this.button(x0 + half + 6, shareY, gridWidth - half - 6, label("preset_paste_code"), this::pasteShareCode).active = this.invalid.isEmpty();
                }
            } else {
                int saveWidth = Math.min(115, columnWidth);
                boolean renaming = this.renamingPreset != null;
                int cancelRenameW = renaming ? 22 : 0;
                int actionW = renaming ? Math.min(92, columnWidth - cancelRenameW - 2) : saveWidth;
                EditBox name = new EditBox(this.font, x0, 75, gridWidth - actionW - cancelRenameW - (renaming ? 10 : 8), 20, label("preset_name"));
                name.setMaxLength(48);
                name.setHint(label("preset_name"));
                name.setValue(this.presetName);
                this.addRenderableWidget(name);
                Button primary = this.button(
                    x0 + gridWidth - actionW - (renaming ? cancelRenameW + 2 : 0),
                    75,
                    actionW,
                    label(renaming ? "preset_rename_apply" : "preset_save"),
                    renaming ? this::applyRenamePreset : this::savePreset
                );
                primary.active = !this.libraryReadFailed && (renaming || this.invalid.isEmpty()) && AtlasPresetLibrary.validName(this.presetName.strip());
                if (!renaming && !this.invalid.isEmpty()) {
                    primary.setTooltip(Tooltip.create(label("invalid_number")));
                }

                if (renaming) {
                    this.button(x0 + gridWidth - cancelRenameW, 75, cancelRenameW, Component.literal("×"), () -> {
                        this.renamingPreset = null;
                        this.presetName = "";
                        this.rebuildWidgets();
                    }).setTooltip(Tooltip.create(label("preset_rename_cancel")));
                }

                name.setResponder(value -> {
                    this.presetName = value;
                    this.presetStatus = Component.empty();
                    primary.active = !this.libraryReadFailed && (renaming || this.invalid.isEmpty()) && AtlasPresetLibrary.validName(value.strip());
                });
                int shareHalf = (gridWidth - 8) / 2;
                this.button(x0, 99, shareHalf, label("preset_copy_code"), this::copyShareCode).active = this.invalid.isEmpty();
                this.button(x0 + shareHalf + 8, 99, gridWidth - shareHalf - 8, label("preset_paste_code"), this::pasteShareCode).active = this.invalid
                    .isEmpty();
                if (this.libraryReadFailed && this.backupAvailable) {
                    this.button(x0, 125, gridWidth, label("preset_restore_backup"), this::restorePresetBackup);
                } else {
                    int perPage = this.customPresetPageSize();
                    int lastPage = Math.max(0, (this.customPresets.size() - 1) / perPage);
                    this.presetPage = Math.min(this.presetPage, lastPage);
                    int renameBtnW = 24;
                    int copyBtnW = 20;
                    int delBtnW = 20;
                    int controlsGap = 2;
                    int loadBtnW = Math.max(60, gridWidth - renameBtnW - copyBtnW - delBtnW - controlsGap * 3);

                    for (int row = 0; row < perPage && row + this.presetPage * perPage < this.customPresets.size(); row++) {
                        Entry preset = this.customPresets.get(row + this.presetPage * perPage);
                        int ry = 125 + row * 22;
                        Component title = Component.literal(this.font.plainSubstrByWidth(preset.name(), loadBtnW - 12));
                        Button load = this.button(x0, ry, loadBtnW, title, () -> this.loadPreset(preset.preset(), true));
                        load.active = this.invalid.isEmpty();
                        load.setTooltip(Tooltip.create((Component)(load.active ? Component.literal(preset.name()) : label("invalid_number"))));
                        int rx = x0 + loadBtnW + controlsGap;
                        this.button(rx, ry, renameBtnW, Component.literal("Aa"), () -> this.startRenamePreset(preset.name()))
                            .setTooltip(Tooltip.create(label("preset_rename")));
                        int cx = rx + renameBtnW + controlsGap;
                        this.button(cx, ry, copyBtnW, Component.literal("+"), () -> this.duplicatePreset(preset.name()))
                            .setTooltip(Tooltip.create(label("preset_duplicate_action")));
                        int dx = cx + copyBtnW + controlsGap;
                        this.button(dx, ry, delBtnW, Component.literal("×"), () -> {
                            this.pendingDeletePreset = preset.name();
                            this.renamingPreset = null;
                            this.rebuildWidgets();
                        }).setTooltip(Tooltip.create(label("preset_delete")));
                    }

                    this.presetNavigation(x0, gridWidth, lastPage);
                }
            }
        }
    }

    private void presetNavigation(int x0, int gridWidth, int lastPage) {
        if (lastPage > 0) {
            int navY = this.height - 55;
            this.button(x0, navY, 24, Component.literal("‹"), () -> this.pagePresets(-1)).active = this.presetPage > 0;
            this.button(x0 + gridWidth - 24, navY, 24, Component.literal("›"), () -> this.pagePresets(1)).active = this.presetPage < lastPage;
        }
    }

    private int builtinPresetLastPage() {
        AtlasPreset[] presets = AtlasPreset.values();
        int reservedBottom = this.height >= 288 ? 128 : 68;
        int perPage = Math.max(2, (this.height - 75 - reservedBottom) / 23 * 2);
        if (presets.length > perPage) {
            reservedBottom = this.height >= 312 ? 152 : 92;
            perPage = Math.max(2, (this.height - 75 - reservedBottom) / 23 * 2);
        }

        return (presets.length - 1) / perPage;
    }

    private void selectPresetTab(boolean custom) {
        this.customPresetTab = custom;
        this.presetPage = 0;
        this.renamingPreset = null;
        this.pendingDeletePreset = null;
        this.presetStatus = Component.empty();
        if (custom) {
            this.readPresets();
        }

        this.rebuildWidgets();
    }

    private int presetPageSize() {
        return Math.max(1, (this.height - 176) / 22);
    }

    private int customPresetPageSize() {
        return Math.max(1, this.presetPageSize() - 1);
    }

    private void pagePresets(int direction) {
        this.presetPage += direction;
        this.rebuildWidgets();
    }

    private void readPresets() {
        try {
            this.customPresets = this.presetLibrary.read();
            this.libraryReadFailed = false;
        } catch (IOException error) {
            this.customPresets = List.of();
            this.libraryReadFailed = true;
            this.backupAvailable = this.presetLibrary.canRestoreBackup();
            this.presetStatus = label("preset_read_error");
            Stratafront.LOGGER.warn("Could not read custom world presets", error);
        }
    }

    private void startRenamePreset(String currentName) {
        this.renamingPreset = currentName;
        this.presetName = currentName;
        this.presetStatus = Component.empty();
        this.rebuildWidgets();
    }

    private void applyRenamePreset() {
        if (this.renamingPreset != null && AtlasPresetLibrary.validName(this.presetName.strip())) {
            try {
                Optional<List<Entry>> result = this.presetLibrary.rename(this.renamingPreset, this.presetName);
                if (result.isEmpty()) {
                    this.presetStatus = label("preset_duplicate");
                    return;
                }

                this.customPresets = result.get();
                this.libraryReadFailed = false;
                this.renamingPreset = null;
                this.presetName = "";
                this.presetStatus = label(this.presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_renamed");
                this.rebuildWidgets();
            } catch (IOException | IllegalArgumentException error) {
                this.presetStatus = label("preset_write_error");
                Stratafront.LOGGER.warn("Could not rename custom world preset", error);
            }
        }
    }

    private void duplicatePreset(String sourceName) {
        try {
            this.customPresets = this.presetLibrary.duplicate(sourceName);
            this.libraryReadFailed = false;
            this.renamingPreset = null;
            this.presetStatus = label(this.presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_duplicated");
            this.rebuildWidgets();
        } catch (IOException error) {
            this.presetStatus = label("preset_write_error");
            Stratafront.LOGGER.warn("Could not duplicate custom world preset", error);
        }
    }

    private void confirmDeletePreset(String name) {
        this.pendingDeletePreset = null;

        try {
            this.customPresets = this.presetLibrary.delete(name);
            this.libraryReadFailed = false;
            int lastPage = Math.max(0, (this.customPresets.size() - 1) / this.customPresetPageSize());
            this.presetPage = Math.min(this.presetPage, lastPage);
            this.presetStatus = label(this.presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_deleted");
        } catch (IOException error) {
            this.presetStatus = label("preset_write_error");
            Stratafront.LOGGER.warn("Could not delete custom world preset", error);
        }

        this.rebuildWidgets();
    }

    private void restorePresetBackup() {
        try {
            this.customPresets = this.presetLibrary.restoreLastValid();
            this.libraryReadFailed = false;
            this.presetPage = 0;
            this.presetStatus = label("preset_restored");
        } catch (IOException error) {
            this.presetStatus = label("preset_restore_error");
            Stratafront.LOGGER.warn("Could not restore custom world preset backup", error);
        }

        this.rebuildWidgets();
    }

    private void copyShareCode() {
        try {
            String code = AtlasPresetLibrary.encodeShortShareCode(this.effects, this.heightTier);
            this.minecraft.keyboardHandler.setClipboard(code);
            this.presetStatus = label("preset_code_copied");
        } catch (IOException error) {
            this.presetStatus = label("preset_code_invalid");
        }
    }

    private void pasteShareCode() {
        try {
            String raw = this.minecraft.keyboardHandler.getClipboard();
            Preset decoded = AtlasPresetLibrary.decodeShareCode(raw);
            String stripped = raw != null ? raw.strip() : "";
            String format = stripped.startsWith("SF13-") ? "SF13" : (stripped.startsWith("SF1:") ? "SF1" : "SF2");
            List<AtlasCompare.Difference> diffs = AtlasCompare.diff(this.settings, decoded.settings());
            this.pendingImportPreset = new AtlasScreen.PendingImport(decoded, format, diffs, 0);
            this.renamingPreset = null;
            this.rebuildWidgets();
        } catch (IOException error) {
            this.presetStatus = label("preset_code_invalid");
        }
    }

    private void pageImportDiffs(int direction) {
        if (this.pendingImportPreset != null) {
            AtlasScreen.ImportModalLayout m = this.importModalLayout(this.pendingImportPreset);
            int next = Math.clamp(this.pendingImportPreset.page() + direction, 0, Math.max(0, m.totalPages() - 1));
            if (next != this.pendingImportPreset.page()) {
                this.pendingImportPreset = this.pendingImportPreset.withPage(next);
                this.rebuildWidgets();
            }
        }
    }

    private AtlasScreen.ImportModalLayout importModalLayout(AtlasScreen.PendingImport pending) {
        int panelW = Math.min(416, this.width - 10);
        int panelX = (this.width - panelW) / 2;
        int boxLeft = panelX + 12;
        int boxRight = panelX + panelW - 12;
        int textX = boxLeft + 8;
        int textW = boxRight - boxLeft - 16;
        int boxH = Math.min(248, this.height - 44);
        int boxTop = Math.max(32, (this.height - boxH) / 2);
        int boxBot = Math.min(this.height - 12, boxTop + boxH);
        int btnY = boxBot - 26;
        int btnW = Math.min(112, (textW - 56) / 2);
        boolean hasDraft = !this.drafts.isEmpty();
        AtlasHeightTier targetHeight = pending.preset().resolveHeight(this.heightTier);
        boolean hasHeavy = targetHeight.height() >= 4096
            || targetHeight.maxY() > 2032
            || detectPreset(pending.preset().effects().base(), targetHeight) == AtlasPreset.GIGAPHILIA;
        int cursorY = boxTop + 31;
        int draftY = hasDraft ? cursorY : -1;
        if (hasDraft) {
            cursorY += 11;
        }

        int heavyY = hasHeavy ? cursorY : -1;
        if (hasHeavy) {
            cursorY += 11;
        }

        int headerY = cursorY + 2;
        int diffsTop = headerY + 12;
        int diffsBot = btnY - 6;
        int rowH = 11;
        int perPage = Math.max(1, (diffsBot - diffsTop) / rowH);
        int totalPages = Math.max(1, (pending.diffs().size() + perPage - 1) / perPage);
        return new AtlasScreen.ImportModalLayout(
            panelW, panelX, boxLeft, boxRight, textX, textW, boxTop, boxBot, btnY, btnW, draftY, heavyY, headerY, diffsTop, rowH, perPage, totalPages
        );
    }

    private void savePreset() {
        if (this.invalid.isEmpty() && AtlasPresetLibrary.validName(this.presetName.strip())) {
            try {
                Optional<List<Entry>> result = this.presetLibrary.saveNew(this.presetName, this.effects, this.heightTier);
                if (result.isEmpty()) {
                    this.presetStatus = label("preset_duplicate");
                    return;
                }

                this.customPresets = result.get();
                this.libraryReadFailed = false;
                this.presetPage = (this.customPresets.size() - 1) / this.customPresetPageSize();
                this.presetName = "";
                this.presetStatus = label(this.presetLibrary.backupWriteFailed() ? "preset_backup_warning" : "preset_saved");
                this.rebuildWidgets();
            } catch (IOException | IllegalArgumentException error) {
                this.presetStatus = label("preset_write_error");
                Stratafront.LOGGER.warn("Could not save custom world preset", error);
            }
        }
    }

    private void selectBuiltinPreset(AtlasPreset preset) {
        if (this.invalid.isEmpty()) {
            this.choosePreset(this.effects.pickBase(preset.settings()), preset.heightTier());
            this.rebuildWidgets();
        }
    }

    private void loadPreset(Preset preset, boolean fromCatalog) {
        if (this.invalid.isEmpty()) {
            AtlasLivingEffects source = fromCatalog ? this.effects : preset.effects();
            TerrainSettings base = preset.effects().base().withAlgorithmVersion(TerrainSettings.CURRENT_ALGORITHM_VERSION);
            AtlasLivingEffects next = fromCatalog ? source.pickBase(base) : source.withBase(base);
            AtlasHeightTier height = preset.resolveHeight(this.heightTier);
            this.pendingWarningPreset = null;
            if (fromCatalog) {
                this.presetChooser = false;
                this.choosePreset(next, height);
            } else {
                Snapshot before = this.currentSnapshot();
                Snapshot after = new Snapshot(next, height, Map.of());
                this.history.record(Kind.IMPORT, before, after);
                this.restoreSelection(after);
            }

            this.rebuildWidgets();
        }
    }

    private Snapshot currentSnapshot() {
        return new Snapshot(this.effects, this.heightTier, this.drafts);
    }

    private void choosePreset(AtlasLivingEffects next, AtlasHeightTier height) {
        Snapshot choice = new Snapshot(next, height, Map.of());
        if (this.history.record(Kind.PRESET, this.currentSnapshot(), choice)) {
            this.restoreSelection(choice);
        }
    }

    private void undo() {
        Snapshot target = this.history.undo();
        if (target != null) {
            this.restoreSelection(target);
            this.rebuildWidgets();
        }
    }

    private void redo() {
        Snapshot target = this.history.redo();
        if (target != null) {
            this.restoreSelection(target);
            this.rebuildWidgets();
        }
    }

    private void restoreSelection(Snapshot state) {
        this.heightTier = state.height();
        this.drafts.clear();
        this.drafts.putAll(state.drafts());
        AtlasHistory.recomputeInvalid(this.drafts, this.invalid);
        this.releasePreview();
        this.replaceState(state.effects());
        this.refreshValidationGuide();
    }

    static AtlasPreset detectPreset(TerrainSettings current, AtlasHeightTier tier) {
        TerrainSettings normalized = current.options().containsKey(AtlasParameter.LOCAL_BOULDERS.key())
            ? current.withOption(WorldOption.LOCAL_BOULDERS, 0.0)
            : current;

        for (AtlasPreset preset : AtlasPreset.values()) {
            if (preset.heightTier() == tier && preset.settings().withOption(WorldOption.LOCAL_BOULDERS, 0.0).sameParametersAs(normalized)) {
                return preset;
            }
        }

        return null;
    }

    private void browseBiome(int direction) {
        BiomeKind[] biomes = BiomeKind.values();
        int idx = this.selected.ordinal();

        for (int step = 0; step < biomes.length; step++) {
            idx = Math.floorMod(idx + direction, biomes.length);
            if (biomes[idx] != BiomeKind.DAPPLED_FOREST && !dev.stratafront.terrain.RegionalBiomes.isRegionalBiome(biomes[idx])) {
                this.selected = biomes[idx];
                break;
            }
        }

        this.rebuildWidgets();
    }

    private void update(TerrainSettings updatedBase) {
        this.update(updatedBase, null, this.currentSnapshot());
    }

    private void update(TerrainSettings updatedBase, AtlasParameterSearch.FieldKey coalesceKey, Snapshot before) {
        if (!this.effects.base().equals(updatedBase)) {
            this.replaceState(this.effects.withBase(updatedBase));
            this.history.record(Kind.EDIT, before, this.currentSnapshot(), coalesceKey, System.nanoTime());
            this.refreshHistoryButtons();
        }
    }

    private void replaceState(AtlasLivingEffects next) {
        this.effects = next;
        this.settings = this.effects.effective();
        this.selectedPreset = detectPreset(this.effects.base(), this.heightTier);
        if (this.compareMode) {
            this.refreshCompareState();
        }

        if (!this.presetChooser || this.mapWidth > 0) {
            this.requestMap();
        }
    }

    private void reset() {
        Snapshot before = this.currentSnapshot();
        TerrainSettings defaults = TerrainSettings.defaults();

        for (AtlasParameter parameter : this.tab.parameters()) {
            if (!parameter.inheritedFromShield(this.selected) && !this.effects.locks(parameter)) {
                AtlasParameterSearch.FieldKey key = this.fieldKey(parameter);
                this.drafts.remove(key);
                this.invalid.remove(key);
            }
        }

        TerrainSettings updated = AtlasEditorTools.resetTab(this.effects.base(), defaults, this.tab, this.selected, this.effects);
        AtlasLivingEffects next = this.effects.withBase(updated);
        if (this.tab == AtlasParameter.LOCAL_BOULDERS.tab()) {
            next = next.inheritBoulders();
        }

        if (!next.equals(this.effects)) {
            this.replaceState(next);
        }

        this.history.record(Kind.RESET_TAB, before, this.currentSnapshot());
        this.rebuildWidgets();
    }

    private void apply() {
        if (this.invalid.isEmpty()) {
            this.parent
                .getUiState()
                .updateDimensions(
                    (registries, dimensions) -> {
                        LevelStem previous = (LevelStem)dimensions.get(LevelStem.OVERWORLD).orElseThrow();
                        ResourceKey<DimensionType> dimKey = ResourceKey.create(Registries.DIMENSION_TYPE, Stratafront.id(this.heightTier.dimensionPath()));
                        Holder<DimensionType> type = registries.lookup(Registries.DIMENSION_TYPE)
                            .flatMap(lookup -> lookup.get(dimKey))
                            .map(holder -> (Holder<DimensionType>)holder)
                            .orElse(previous.type());
                        StrataGenerator next = this.generator.withSettings(this.settings);
                        APPLIED_EFFECTS.put(next, this.effects);
                        return new WorldDimensions(WorldDimensions.withOverworld(dimensions.dimensions(), type, next));
                    }
                );
            this.minecraft.gui.setScreen(this.parent);
        }
    }

    private Component fitFooter(Component full, String compact, int width) {
        return (Component)(this.font.width(full) <= width - 7 ? full : Component.literal(compact));
    }

    private Button button(int x, int y, int w, Component title, Runnable action) {
        return (Button)this.addRenderableWidget(Button.builder(title, ignored -> action.run()).bounds(x, y, w, 20).build());
    }

    private AtlasParameterSearch.FieldKey fieldKey(AtlasParameter parameter) {
        return new AtlasParameterSearch.FieldKey(parameter, parameter.biomeSpecific() ? this.selected : null);
    }

    private static Component onOff(boolean enabled) {
        return Component.translatable(enabled ? "options.on" : "options.off");
    }

    private Component boulderLabel() {
        boolean on = AtlasParameter.LOCAL_BOULDERS.read(this.settings, null) == 1.0;
        return this.effects.automaticBoulders() ? label(on ? "local_boulders.auto_on" : "local_boulders.auto_off") : onOff(on);
    }

    private void markFieldEdited(AtlasParameterSearch.FieldKey key) {
        if (!key.equals(this.lastFocusedField)) {
            this.previousFocusedField = this.lastFocusedField;
            this.lastFocusedField = key;
        }

        this.highlightedField = key;
    }

    private int boulderToggleWidth() {
        return Math.max(54, 8 + Math.max(this.font.width(label("local_boulders.auto_on")), this.font.width(label("local_boulders.auto_off"))));
    }

    private void parameterField(AtlasParameter parameter, int x, int y, int w, int row) {
        Component title = label(parameter.key());
        AtlasParameterSearch.FieldKey key = this.fieldKey(parameter);
        int minWidth = parameter == AtlasParameter.LOCAL_BOULDERS ? this.boulderToggleWidth() : 54;
        int inputWidth = Math.clamp(w * 37 / 100, Math.min(minWidth, 95), 95);
        int inputX = x + w - inputWidth;
        boolean inherited = parameter.inheritedFromShield(key.biome());
        boolean locked = this.effects.locks(parameter);
        AbstractWidget input;
        if (inherited) {
            input = Button.builder(label("woodland_parent"), ignored -> {}).bounds(inputX, y, inputWidth, row - 2).build();
            input.active = false;
        } else if (parameter == AtlasParameter.LOCAL_BOULDERS) {
            input = Button.builder(this.boulderLabel(), toggle -> {
                this.markFieldEdited(key);
                Snapshot before = this.currentSnapshot();
                this.replaceState(this.effects.cycleBoulders());
                this.history.record(Kind.BOULDERS, before, this.currentSnapshot());
                toggle.setMessage(this.boulderLabel());
                this.refreshFieldTooltip(key);
                this.refreshHistoryButtons();
            }).bounds(inputX, y, inputWidth, row - 2).build();
        } else if (parameter == AtlasParameter.ISLAND_PROFILE) {
            input = CycleButton.builder(id -> {
                    Component full = islandProfileName(id);
                    return this.font.width(full) <= inputWidth - 8 ? full : label("island_profile." + id + ".short");
                }, this.settings.islandProfile())
                .withValues(IntStream.rangeClosed(0, 14).boxed().toList())
                .withTooltip(id -> Tooltip.create(this.buildIslandProfileTooltip(id)))
                .displayOnlyValue()
                .create(inputX, y, inputWidth, row - 2, title, (button, profile) -> {
                    this.markFieldEdited(key);
                    this.update(parameter.write(this.effects.base(), key.biome(), profile.intValue()));
                });
            input.active = !locked;
        } else if (parameter == AtlasParameter.TEMPERATURE_MODE) {
            input = CycleButton.builder(id -> {
                    Component full = temperatureModeName(id);
                    return this.font.width(full) <= inputWidth - 8 ? full : label("temperature_mode." + id + ".short");
                }, this.settings.temperatureMode())
                .withValues(IntStream.rangeClosed(0, WorldOption.MAX_TEMPERATURE_MODE).boxed().toList())
                .withTooltip(id -> Tooltip.create(this.buildTemperatureModeTooltip(id)))
                .displayOnlyValue()
                .create(inputX, y, inputWidth, row - 2, title, (button, mode) -> {
                    this.markFieldEdited(key);
                    this.update(parameter.write(this.effects.base(), key.biome(), mode.intValue()));
                });
            input.active = !locked;
        } else if (parameter.isToggle()) {
            input = Button.builder(onOff(parameter.read(this.settings, key.biome()) == 1.0), toggle -> {
                this.markFieldEdited(key);
                boolean enabled = parameter.read(this.settings, key.biome()) == 0.0;
                this.update(parameter.write(this.effects.base(), key.biome(), enabled ? 1.0 : 0.0));
                toggle.setMessage(onOff(enabled));
                this.refreshFieldTooltip(key);
            }).bounds(inputX, y, inputWidth, row - 2).build();
            input.active = !locked;
        } else {
            input = this.numericField(key, title, inputX, y, inputWidth, row - 2);
        }

        if (parameter == AtlasParameter.LAND_FILL && this.settings.islandProfile() > 0) {
            input.active = false;
        }

        if (parameter != AtlasParameter.ISLAND_PROFILE && parameter != AtlasParameter.TEMPERATURE_MODE) {
            input.setTooltip(Tooltip.create(this.buildFieldTooltip(key, title, inherited, locked)));
        }

        int labelWidth = w - inputWidth - 4;
        WorldOption bounded = parameter.boundedOption();
        Component fieldTitle = (parameter.tab() == AtlasParameter.Tab.UPDATES || bounded != null) && this.font.width(title) > labelWidth
            ? label(parameter.key() + ".short")
            : title;
        this.fields.add(new AtlasScreen.FieldLabel(key, fieldTitle, x, y + (row - 9) / 2, labelWidth, input, inherited, locked));
        this.addRenderableWidget(input);
        if (key.equals(this.focusFieldOnInit)) {
            this.setFocused(input);
            input.setFocused(true);
            if (input instanceof EditBox box && this.invalid.contains(key)) {
                box.setCursorPosition(box.getValue().length());
                box.setHighlightPos(0);
            }

            this.focusFieldOnInit = null;
        }
    }

    private Component buildIslandProfileTooltip(int id) {
        Component text = islandProfileName(id)
            .copy()
            .append("\n")
            .append(label("island_profile." + id + ".help"))
            .append("\n")
            .append(label("island_profile.help"));
        Component unitHelp = unitTooltip(AtlasParameter.ISLAND_PROFILE.unit());
        if (unitHelp != null) {
            text = text.copy().append("\n").append(unitHelp);
        }

        int baseId = TerrainSettings.defaults().islandProfile();
        Component baseName = islandProfileName(baseId);
        return text.copy()
            .append("\n")
            .append(
                Component.translatable(
                    id != baseId ? "stratafront_wgo.editor.baseline_modified" : "stratafront_wgo.editor.baseline_default",
                    new Object[]{baseName}
                )
            );
    }

    private Component buildTemperatureModeTooltip(int id) {
        Component text = temperatureModeName(id)
            .copy()
            .append("\n")
            .append(label("temperature_mode." + id + ".help"))
            .append("\n")
            .append(label("temperature_mode.help"));
        int baseId = TerrainSettings.defaults().temperatureMode();
        Component baseName = temperatureModeName(baseId);
        return text.copy()
            .append("\n")
            .append(
                Component.translatable(
                    id != baseId ? "stratafront_wgo.editor.baseline_modified" : "stratafront_wgo.editor.baseline_default",
                    new Object[]{baseName}
                )
            );
    }

    private Component buildFieldTooltip(AtlasParameterSearch.FieldKey key, Component title, boolean inherited, boolean locked) {
        AtlasParameter parameter = key.parameter();
        String helpKey = "stratafront_wgo.editor." + parameter.key() + ".help";
        Component help = (Component)(inherited
            ? label("woodland_inherited")
            : (parameter.woodlandWeight(key.biome()) ? label("woodland_weight") : Component.translatable(helpKey)));
        if (help.getString().equals(helpKey)) {
            help = title;
        }

        if (locked) {
            help = label("living_locked").copy().append("\n").append(help);
        }

        WorldOption bounded = parameter.boundedOption();
        if (bounded != null) {
            Component required = (Component)(parameter.requires() == WorldOption.ISLAND_PROFILE
                ? label("profile_tuning.requires")
                : Component.translatable("stratafront_wgo.editor.tuning.requires", new Object[]{label(parameter.requires().key())}));
            help = help.copy()
                .append("\n")
                .append(
                    Component.translatable(
                        "stratafront_wgo.editor.tuning.range",
                        new Object[]{
                            AtlasCompare.formatNumber(bounded.minimum()),
                            AtlasCompare.formatNumber(bounded.maximum()),
                            AtlasCompare.formatNumber(bounded.defaultValue())
                        }
                    )
                )
                .append("\n")
                .append(required);
        }

        if (parameter == AtlasParameter.LAND_FILL && this.settings.islandProfile() > 0) {
            help = label("land_fill.profile_override");
        }

        if (parameter == AtlasParameter.ISLAND_PROFILE) {
            return this.buildIslandProfileTooltip(this.settings.islandProfile());
        }

        if (parameter == AtlasParameter.TEMPERATURE_MODE) {
            return this.buildTemperatureModeTooltip(this.settings.temperatureMode());
        }

        Component unitHelp = unitTooltip(parameter.unit());
        if (unitHelp != null) {
            help = help.copy().append("\n").append(unitHelp);
        }

        if (!inherited) {
            TerrainSettings baseline = TerrainSettings.defaults();
            Component baselineText = formatFieldValue(parameter, key.biome(), baseline);
            boolean modified = AtlasCompare.differsFromBaseline(parameter, key.biome(), this.settings, baseline);
            help = help.copy()
                .append("\n")
                .append(
                    Component.translatable(
                        modified ? "stratafront_wgo.editor.baseline_modified" : "stratafront_wgo.editor.baseline_default",
                        new Object[]{baselineText}
                    )
                );
        }

        return help;
    }

    private void refreshFieldTooltip(AtlasParameterSearch.FieldKey key) {
        for (AtlasScreen.FieldLabel field : this.fields) {
            if (field.key().equals(key)
                && field.key().parameter() != AtlasParameter.ISLAND_PROFILE
                && field.key().parameter() != AtlasParameter.TEMPERATURE_MODE
                && field.widget() != null) {
                field.widget()
                    .setTooltip(Tooltip.create(this.buildFieldTooltip(field.key(), label(field.key().parameter().key()), field.inherited(), field.locked())));
                break;
            }
        }
    }

    private static Component formatFieldValue(AtlasParameter parameter, BiomeKind biome, TerrainSettings source) {
        BiomeKind resolved = parameter.biomeSpecific() ? biome : BiomeKind.PLAINS;
        double value = parameter.read(source, resolved);
        if (parameter == AtlasParameter.ISLAND_PROFILE) {
            return islandProfileName((int)Math.round(value));
        } else if (parameter == AtlasParameter.TEMPERATURE_MODE) {
            return temperatureModeName((int)Math.round(value));
        } else if (parameter.isToggle()) {
            return onOff(value > 0.0);
        } else if (parameter.woodlandWeight(resolved)) {
            return Component.literal(AtlasCompare.formatNumber(value) + " (")
                .append(label(value > 0.0 ? "woodland_active" : "woodland_off"))
                .append(")");
        } else {
            return Component.literal(AtlasCompare.formatNumber(value));
        }
    }

    private static Component unitTooltip(AtlasParameter.Unit unit) {
        return switch (unit) {
            case BLOCKS -> label("unit.blocks.help");
            case BLOCKS_SQ -> label("unit.blocks_sq.help");
            case Y_LEVEL -> label("unit.y_level.help");
            case MULTIPLIER -> label("unit.multiplier.help");
            case FRACTION_01 -> label("unit.fraction_01.help");
            case COUNT -> label("unit.count.help");
            case INDEX -> label("unit.index.help");
            case NONE -> null;
        };
    }

    private static String unitBadge(AtlasParameter.Unit unit) {
        return switch (unit) {
            case BLOCKS -> label("unit.blocks.badge").getString();
            case BLOCKS_SQ -> label("unit.blocks_sq.badge").getString();
            case Y_LEVEL -> label("unit.y_level.badge").getString();
            case MULTIPLIER -> label("unit.multiplier.badge").getString();
            case FRACTION_01 -> label("unit.fraction_01.badge").getString();
            default -> "";
        };
    }

    private static boolean labelAlreadyShowsUnit(Component title, AtlasParameter.Unit unit) {
        String text = title.getString();
        String lower = text.toLowerCase(Locale.ROOT);
        return switch (unit) {
            case BLOCKS_SQ -> lower.contains("blk²") || lower.contains("blocks²") || lower.contains("бл.²") || lower.contains("блок²");
            case BLOCKS -> lower.contains("blk") || lower.contains("blocks") || lower.contains("бл.") || lower.contains("блок");
            case Y_LEVEL -> STANDALONE_Y.matcher(text).find();
            case MULTIPLIER -> text.contains("×") || lower.contains("(x)");
            case FRACTION_01 -> text.contains("0..1") || text.contains("0–1");
            default -> true;
        };
    }

    private static Component islandProfileName(int profile) {
        return label("island_profile." + profile);
    }

    private static Component temperatureModeName(int mode) {
        return label("temperature_mode." + mode);
    }

    private EditBox numericField(AtlasParameterSearch.FieldKey key, Component title, int x, int y, int w, int h) {
        AtlasParameter parameter = key.parameter();
        EditBox input = new EditBox(this.font, x, y, w, h, title);
        input.setMaxLength(48);
        double current = parameter.read(this.settings, this.selected);
        String number = current == Math.rint(current) && Math.abs(current) < 1.0E12 ? Long.toString((long)current) : Double.toString(current);
        input.setValue(this.drafts.getOrDefault(key, number));
        input.setTextColor(this.invalid.contains(key) ? -23901 : -1645868);
        input.setResponder(value -> {
            this.markFieldEdited(key);
            Snapshot before = this.currentSnapshot();
            if (this.invalid.contains(key)) {
                Map<AtlasParameterSearch.FieldKey, String> clean = new HashMap<>(before.drafts());
                clean.remove(key);
                before = new Snapshot(before.effects(), before.height(), clean);
            }

            this.drafts.put(key, value);

            try {
                double numeric = parameter.parseDraft(value);
                this.invalid.remove(key);
                input.setTextColor(-1645868);
                this.update(parameter.write(this.effects.base(), key.biome(), numeric), key, before);
            } catch (NumberFormatException ignored) {
                this.invalid.add(key);
                input.setTextColor(-23901);
            }

            this.refreshFieldTooltip(key);
            this.refreshValidationGuide();
        });
        return input;
    }

    private void requestMap() {
        this.requestMap(true);
    }

    private void requestMap(boolean debounce) {
        if (this.section != null) {
            this.discardSection();
            this.rebuildWidgets();
        }

        this.elevation = null;
        this.centerX = AtlasRaster.clampCenter(this.centerX, this.span);
        this.centerZ = AtlasRaster.clampCenter(this.centerZ, this.span * this.mapHeight / Math.max(1, this.mapWidth));
        this.hover = null;
        this.hoveringSky = false;
        this.revision++;
        this.renderError = false;
        this.renderAt = System.nanoTime() + (debounce ? 140000000L : 0L);
    }

    public void tick() {
        if (this.section != null) {
            this.section.tick(this.minecraft.getTextureManager());
        } else {
            if (this.pending != null && this.pending.isDone()) {
                try {
                    AtlasScreen.RenderResult result = this.pending.join();
                    if (result != null && this.scheduledRevision == this.revision) {
                        this.install(result);
                    }
                } catch (RuntimeException error) {
                    if (this.scheduledRevision == this.revision) {
                        this.renderError = true;
                    }

                    Stratafront.LOGGER.warn("Could not render atlas preview", error);
                }

                this.pending = null;
            }

            if (this.sectionButton != null) {
                this.sectionButton.active = this.sectionAvailable();
            }

            if (!this.presetChooser && this.mapWidth > 0 && this.mapHeight > 0) {
                if (this.pending == null && this.scheduledRevision != this.revision && System.nanoTime() >= this.renderAt) {
                    this.scheduledRevision = this.revision;
                    long requested = this.revision;
                    double pixelScale = Math.min(1.0, 360.0 / Math.max(this.mapWidth, this.mapHeight));
                    AtlasRaster.View view = new AtlasRaster.View(
                        this.centerX,
                        this.centerZ,
                        this.span,
                        Math.max(1, (int)(this.mapWidth * pixelScale)),
                        Math.max(1, (int)(this.mapHeight * pixelScale)),
                        this.layer
                    );
                    WorldBounds bounds = this.heightTier.toWorldBounds();
                    AtlasRaster.Raster oldLeft = reusableRaster(this.rendered, this.renderedContext, this.settings, bounds, view);
                    if (this.previewTerrain == null || !this.previewTerrain.settings().equals(this.settings) || !this.previewTerrain.bounds().equals(bounds)) {
                        this.previewTerrain = new TerrainEngine(this.seed, this.settings, bounds);
                    }

                    TerrainEngine terrain = this.previewTerrain;
                    if (this.compareMode) {
                        TerrainSettings rightSettings = this.activeCompareOption().settings();
                        if (this.compareTerrain == null
                            || !this.compareTerrain.settings().equals(rightSettings)
                            || !this.compareTerrain.bounds().equals(bounds)) {
                            this.compareTerrain = new TerrainEngine(this.seed, rightSettings, bounds);
                        }

                        boolean preserveWaterWind = Math.abs(
                            this.settings.option(WorldOption.WATER_WIND_TRACES) - rightSettings.option(WorldOption.WATER_WIND_TRACES)
                        ) > 1.0E-6;
                        TerrainEngine leftMapTerrain = this.mapPreviewTerrain(terrain, this.settings, bounds, view, preserveWaterWind, false);
                        TerrainEngine rightMapTerrain = this.mapPreviewTerrain(this.compareTerrain, rightSettings, bounds, view, preserveWaterWind, true);
                        AtlasRaster.Raster oldRight = reusableRaster(this.compareRendered, this.compareRenderedContext, rightSettings, bounds, view);
                        CompletableFuture<AtlasRaster.Raster> leftFuture = CompletableFuture.supplyAsync(
                            () -> this.renderMap(leftMapTerrain, view, oldLeft, requested), ATLAS_WORKER
                        );
                        CompletableFuture<AtlasRaster.Raster> rightFuture = CompletableFuture.supplyAsync(
                            () -> this.renderMap(rightMapTerrain, view, oldRight, requested), ATLAS_COMPARE_WORKER
                        );
                        this.pending = leftFuture.thenCombine(
                            rightFuture, (left, right) -> left != null && right != null ? new AtlasScreen.RenderResult(left, right, true) : null
                        );
                    } else {
                        TerrainEngine leftMapTerrain = this.mapPreviewTerrain(terrain, this.settings, bounds, view, false, false);
                        this.pending = CompletableFuture.supplyAsync(() -> {
                            AtlasRaster.Raster left = this.renderMap(leftMapTerrain, view, oldLeft, requested);
                            return left == null ? null : new AtlasScreen.RenderResult(left, null, false);
                        }, ATLAS_WORKER);
                    }
                }
            }
        }
    }

    private TerrainEngine mapPreviewTerrain(
        TerrainEngine exact, TerrainSettings exactSettings, WorldBounds bounds, AtlasRaster.View view, boolean preserveWaterWind, boolean compareSide
    ) {
        TerrainSettings previewSettings = previewSettingsForView(exactSettings, view, preserveWaterWind);
        if (previewSettings.equals(exactSettings)) {
            return exact;
        }

        TerrainEngine cached = compareSide ? this.compareMapTerrain : this.previewMapTerrain;
        if (cached == null || !cached.settings().equals(previewSettings) || !cached.bounds().equals(bounds)) {
            cached = new TerrainEngine(this.seed, previewSettings, bounds);
            if (compareSide) {
                this.compareMapTerrain = cached;
            } else {
                this.previewMapTerrain = cached;
            }
        }

        return cached;
    }

    private static TerrainSettings previewSettingsForView(TerrainSettings settings, AtlasRaster.View view, boolean preserveWaterWind) {
        if (preserveWaterWind || view.step() < OVERVIEW_TRACE_SKIP_STEP || settings.option(WorldOption.WATER_WIND_TRACES) <= 0.0) {
            return settings;
        }

        return settings.withOption(WorldOption.WATER_WIND_TRACES, 0.0);
    }

    private AtlasRaster.Raster renderMap(TerrainEngine terrain, AtlasRaster.View view, AtlasRaster.Raster old, long requested) {
        return old == null
            ? AtlasRaster.render(terrain, view, () -> this.revision != requested)
            : AtlasRaster.recolor(old, terrain, view.layer(), () -> this.revision != requested);
    }

    private static AtlasRaster.Raster reusableRaster(
        AtlasRaster.Raster old, AtlasScreen.SampleContext sampled, TerrainSettings desired, WorldBounds bounds, AtlasRaster.View view
    ) {
        if (old != null && sampled != null && sampled.settings().equals(desired) && sampled.bounds().equals(bounds)) {
            AtlasRaster.View oldView = old.view();
            return oldView.x() == view.x()
                    && oldView.z() == view.z()
                    && oldView.span() == view.span()
                    && oldView.width() == view.width()
                    && oldView.height() == view.height()
                ? old
                : null;
        } else {
            return null;
        }
    }

    private void install(AtlasScreen.RenderResult result) {
        this.uploadTexture(MAP_TEXTURE, "Stratafront Atlas", result.left());
        this.rendered = result.left();
        this.renderedContext = new AtlasScreen.SampleContext(this.previewTerrain.settings(), this.previewTerrain.bounds());
        this.texturePresent = true;
        if (result.compare() && result.right() != null && this.compareMode) {
            this.uploadTexture(COMPARE_TEXTURE, "Stratafront Atlas Compare", result.right());
            this.compareRendered = result.right();
            this.compareRenderedContext = new AtlasScreen.SampleContext(this.compareTerrain.settings(), this.compareTerrain.bounds());
            this.compareTexturePresent = true;
        } else if (!this.compareMode && this.compareTexturePresent) {
            this.minecraft.getTextureManager().release(COMPARE_TEXTURE);
            this.compareTexturePresent = false;
            this.compareRendered = null;
            this.compareRenderedContext = null;
            this.compareMapTerrain = null;
        }

        this.refreshElevation();
    }

    private void uploadTexture(Identifier id, String debugName, AtlasRaster.Raster raster) {
        AtlasRaster.View view = raster.view();
        NativeImage pixels = new NativeImage(view.width(), view.height(), false);

        for (int y = 0; y < view.height(); y++) {
            for (int x = 0; x < view.width(); x++) {
                pixels.setPixel(x, y, raster.pixels()[y * view.width() + x]);
            }
        }

        this.minecraft.getTextureManager().register(id, new DynamicTexture(() -> debugName, pixels));
    }

    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, -15391962);
    }

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (this.layerPicker) {
            this.drawLayerPicker(graphics, mouseX, mouseY);
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } else if (this.section != null) {
            this.section.draw(graphics, this.font, AtlasSectionPanel.layout(this.width, this.height), mouseX, mouseY);
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } else if (this.navigationOpen) {
            this.drawNavigation(graphics);
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } else if (this.presetChooser) {
            int w = Math.min(416, this.width - 10);
            int x = (this.width - w) / 2;
            graphics.fill(x, 6, x + w, this.height - 6, -14536910);
            graphics.fill(x + 12, 24, x + w - 12, 25, -11309976);
            if (this.pendingWarningPreset != null) {
                int textW = Math.max(120, w - 48);
                int lineStep = 9 + 3;
                List<String> lines = this.wrapLines(label("warning_gigaphilia_body").getString(), textW);
                int contentH = 30 + lines.size() * lineStep + 10 + 20 + 14;
                int boxTop = Math.max(32, (this.height - contentH) / 2);
                int boxBot = Math.min(this.height - 12, boxTop + contentH);
                int maxTextY = Math.max(boxTop + 34, boxBot - 36);
                int accent = -18611;
                graphics.fill(x + 12, boxTop, x + w - 12, boxBot, -13951972);
                graphics.fill(x + 12, boxTop, x + w - 12, boxTop + 2, accent);
                graphics.fill(x + 12, boxBot - 1, x + w - 12, boxBot, -7713992);
                Component warnTitle = label("warning_gigaphilia_title");
                graphics.text(this.font, warnTitle, x + 12, 12, accent, false);
                this.drawClipped(graphics, warnTitle, x + 20, boxTop + 11, w - 40, accent);
                int ly = boxTop + 28;

                for (String line : lines) {
                    if (ly + 9 > maxTextY) {
                        break;
                    }

                    graphics.text(this.font, line, x + 24, ly, -1645868, false);
                    ly += lineStep;
                }

                super.extractRenderState(graphics, mouseX, mouseY, delta);
            } else if (this.pendingDeletePreset != null) {
                int textW = Math.max(120, w - 48);
                int lineStep = 9 + 3;
                List<String> lines = this.wrapLines(
                    Component.translatable("stratafront_wgo.editor.preset_delete_body", new Object[]{this.pendingDeletePreset}).getString(), textW
                );
                int contentH = 30 + lines.size() * lineStep + 10 + 20 + 14;
                int boxTop = Math.max(32, (this.height - contentH) / 2);
                int boxBot = Math.min(this.height - 12, boxTop + contentH);
                int maxTextY = Math.max(boxTop + 34, boxBot - 36);
                graphics.fill(x + 12, boxTop, x + w - 12, boxBot, -13951972);
                graphics.fill(x + 12, boxTop, x + w - 12, boxTop + 2, -26986);
                graphics.fill(x + 12, boxBot - 1, x + w - 12, boxBot, -7713992);
                Component delTitle = label("preset_delete_title");
                graphics.text(this.font, delTitle, x + 12, 12, -26986, false);
                this.drawClipped(graphics, delTitle, x + 20, boxTop + 11, w - 40, -26986);
                int ly = boxTop + 28;

                for (String line : lines) {
                    if (ly + 9 > maxTextY) {
                        break;
                    }

                    graphics.text(this.font, line, x + 24, ly, -1645868, false);
                    ly += lineStep;
                }

                super.extractRenderState(graphics, mouseX, mouseY, delta);
            } else if (this.pendingImportPreset != null) {
                AtlasScreen.PendingImport pending = this.pendingImportPreset;
                AtlasScreen.ImportModalLayout m = this.importModalLayout(pending);
                int page = Math.min(pending.page(), m.totalPages() - 1);
                boolean hasWarning = m.draftY() >= 0 || m.heavyY() >= 0;
                int accent = hasWarning ? MODIFIED : ACCENT;
                graphics.fill(m.boxLeft(), m.boxTop(), m.boxRight(), m.boxBot(), -13951972);
                graphics.fill(m.boxLeft(), m.boxTop(), m.boxRight(), m.boxTop() + 2, accent);
                graphics.fill(m.boxLeft(), m.boxBot() - 1, m.boxRight(), m.boxBot(), -7713992);
                Component importTitle = Component.translatable("stratafront_wgo.editor.import_title", new Object[]{pending.format()});
                this.drawClipped(graphics, importTitle, m.boxLeft(), 12, m.boxRight() - m.boxLeft(), accent);
                this.drawClipped(graphics, importTitle, m.textX(), m.boxTop() + 8, m.textW(), accent);
                AtlasHeightTier targetHeight = pending.preset().resolveHeight(this.heightTier);
                Component heightText;
                if (pending.preset().heightTier().isEmpty()) {
                    heightText = Component.translatable("stratafront_wgo.editor.import_height_kept", new Object[]{this.heightTier.height()});
                } else if (targetHeight != this.heightTier) {
                    heightText = Component.translatable(
                        "stratafront_wgo.editor.import_height_change", new Object[]{this.heightTier.height(), targetHeight.height()}
                    );
                } else {
                    heightText = Component.translatable("stratafront_wgo.editor.import_height_same", new Object[]{this.heightTier.height()});
                }

                boolean livingNow = this.effects.enabled();
                boolean livingNext = pending.preset().effects().enabled();
                String livingText = livingNow == livingNext
                    ? onOff(livingNext).getString()
                    : onOff(livingNow).getString() + " → " + onOff(livingNext).getString();
                boolean bouldersNow = this.effects.automaticBoulders();
                boolean bouldersNext = pending.preset().effects().automaticBoulders();
                String bouldersText = bouldersNow == bouldersNext
                    ? onOff(bouldersNext).getString()
                    : onOff(bouldersNow).getString() + " → " + onOff(bouldersNext).getString();
                Component summaryLine = Component.translatable(
                    "stratafront_wgo.editor.import_summary", new Object[]{heightText, livingText, bouldersText}
                );
                this.drawClipped(graphics, summaryLine, m.textX(), m.boxTop() + 20, m.textW(), PAPER);
                if (m.draftY() >= 0) {
                    this.drawClipped(
                        graphics,
                        Component.translatable("stratafront_wgo.editor.import_draft_warning", new Object[]{this.drafts.size()}),
                        m.textX(),
                        m.draftY(),
                        m.textW(),
                        MODIFIED
                    );
                }

                if (m.heavyY() >= 0) {
                    this.drawClipped(graphics, label("import_heavy_warning"), m.textX(), m.heavyY(), m.textW(), MODIFIED);
                }

                if (pending.diffs().isEmpty()) {
                    boolean metaChanged = targetHeight != this.heightTier || livingNow != livingNext || bouldersNow != bouldersNext;
                    this.drawClipped(
                        graphics, label(metaChanged ? "import_meta_only" : "import_no_changes"), m.textX(), m.headerY(), m.textW(), MUTE
                    );
                } else {
                    this.drawClipped(
                        graphics,
                        Component.translatable("stratafront_wgo.editor.import_diffs_header", new Object[]{pending.diffs().size()}),
                        m.textX(),
                        m.headerY(),
                        m.textW(),
                        ACCENT
                    );
                    int start = page * m.perPage();
                    int end = Math.min(pending.diffs().size(), start + m.perPage());
                    int ry = m.diffsTop();

                    for (int i = start; i < end; i++) {
                        this.drawClipped(graphics, this.formatDifference(pending.diffs().get(i)), m.textX(), ry, m.textW(), PAPER);
                        ry += m.rowH();
                    }
                }

                if (m.totalPages() > 1) {
                    String pageText = page + 1 + " / " + m.totalPages();
                    int center = m.textX() + m.textW() / 2;
                    graphics.text(this.font, pageText, center - this.font.width(pageText) / 2, m.btnY() + 6, MUTE, false);
                }

                super.extractRenderState(graphics, mouseX, mouseY, delta);
            } else {
                int titleWidth = this.undoButton == null ? w - 24 : Math.max(0, this.undoButton.getX() - x - 16);
                this.drawClipped(
                    graphics,
                    label(this.invalid.isEmpty() ? "preset_picker_title" : "history.fix"),
                    x + 12,
                    12,
                    titleWidth,
                    this.invalid.isEmpty() ? -1645868 : -23901
                );
                if (this.customPresetTab) {
                    if (this.customPresets.isEmpty() && !this.libraryReadFailed) {
                        graphics.text(this.font, label("preset_empty"), x + 12, 130, -5194574, false);
                    }

                    int lastCustomPage = Math.max(0, (this.customPresets.size() - 1) / this.customPresetPageSize());
                    if (lastCustomPage > 0) {
                        String page = this.presetPage + 1 + " / " + (lastCustomPage + 1);
                        graphics.text(this.font, page, this.width / 2 - this.font.width(page) / 2, this.height - 49, -5194574, false);
                    }

                    this.drawClipped(graphics, this.presetStatus, x + 12, lastCustomPage > 0 ? this.height - 69 : this.height - 47, w - 24, -5321832);
                } else {
                    int lastBuiltinPage = this.builtinPresetLastPage();
                    if (lastBuiltinPage > 0) {
                        String page = this.presetPage + 1 + " / " + (lastBuiltinPage + 1);
                        graphics.text(this.font, page, this.width / 2 - this.font.width(page) / 2, this.height - 48, -5194574, false);
                    }

                    this.drawClipped(graphics, this.presetStatus, x + 12, lastBuiltinPage > 0 ? this.height - 90 : this.height - 66, w - 24, -5321832);

                    boolean showCard = lastBuiltinPage > 0 ? this.height >= 312 : this.height >= 288;
                    if (showCard) {
                        int cardBot = lastBuiltinPage > 0 ? this.height - 92 : this.height - 68;
                        int cardTop = cardBot - 54;
                        boolean heavy = this.selectedPreset != null && this.selectedPreset.hasHeavyWarning();
                        graphics.fill(x + 12, cardTop, x + w - 12, cardBot, heavy ? -13951972 : -15195097);
                        graphics.fill(x + 12, cardTop, x + w - 12, cardTop + 1, heavy ? -18611 : -11309976);
                        Component header = this.selectedPreset != null
                            ? Component.translatable(this.selectedPreset.titleKey())
                                .append(
                                    Component.literal("  ·  " + this.heightTier.minY() + ".." + this.heightTier.maxY() + " (" + this.heightTier.height() + ")")
                                )
                            : label("preset_custom_active")
                                .copy()
                                .append(
                                    Component.literal("  ·  " + this.heightTier.minY() + ".." + this.heightTier.maxY() + " (" + this.heightTier.height() + ")")
                                );
                        this.drawClipped(graphics, header, x + 20, cardTop + 7, w - 40, heavy ? -18611 : -5321832);
                        String desc = this.selectedPreset != null
                            ? Component.translatable(this.selectedPreset.descriptionKey()).getString()
                            : label("preset_custom_active.desc").getString();
                        int ly = cardTop + 21;

                        for (String line : this.wrapLines(desc, w - 40)) {
                            if (ly + 9 > cardBot - 4) {
                                break;
                            }

                            graphics.text(this.font, line, x + 20, ly, -5194574, false);
                            ly += 9 + 2;
                        }
                    }
                }

                super.extractRenderState(graphics, mouseX, mouseY, delta);
            }
        } else {
            graphics.fill(12, 24, this.width - 12, 25, -11309976);
            if (this.sectionButton == null) {
                graphics.text(this.font, this.getTitle(), 12, 10, -1645868, false);
            }

            Component seedText = this.seedLabel();
            graphics.text(this.font, seedText, this.width - 12 - this.font.width(seedText), 10, -5194574, false);
            graphics.fill(11, 102, 12 + this.mapWidth + 1, 103 + this.mapHeight + 1, -11309976);
            graphics.fill(12, 103, 12 + this.mapWidth, 103 + this.mapHeight, -14536910);
            graphics.fill(this.panelX, 103, this.panelX + this.panelWidth, this.height - 34, -14536910);
            if (this.texturePresent) {
                AtlasRaster.View view = this.rendered.view();
                double zoom = view.span() / this.span;
                int drawnWidth = Math.max(1, (int)Math.round(this.mapWidth * zoom));
                int drawnHeight = Math.max(1, (int)Math.round(this.mapHeight * zoom));
                int mapX = 12 + (this.mapWidth - drawnWidth) / 2 + (int)Math.round((view.x() - this.centerX) * this.mapWidth / this.span);
                int mapY = 103 + (this.mapHeight - drawnHeight) / 2 + (int)Math.round((view.z() - this.centerZ) * this.mapWidth / this.span);
                if (this.compareMode && this.compareTexturePresent && this.compareRendered != null) {
                    int splitX = 12 + AtlasCompare.splitPixel(this.mapWidth, this.compareSplit);
                    graphics.enableScissor(12, 103, splitX, 103 + this.mapHeight);
                    graphics.blit(
                        RenderPipelines.GUI_TEXTURED,
                        MAP_TEXTURE,
                        mapX,
                        mapY,
                        0.0F,
                        0.0F,
                        drawnWidth,
                        drawnHeight,
                        view.width(),
                        view.height(),
                        view.width(),
                        view.height()
                    );
                    graphics.disableScissor();
                    AtlasRaster.View rightView = this.compareRendered.view();
                    double rZoom = rightView.span() / this.span;
                    int rDrawnW = Math.max(1, (int)Math.round(this.mapWidth * rZoom));
                    int rDrawnH = Math.max(1, (int)Math.round(this.mapHeight * rZoom));
                    int rMapX = 12 + (this.mapWidth - rDrawnW) / 2 + (int)Math.round((rightView.x() - this.centerX) * this.mapWidth / this.span);
                    int rMapY = 103 + (this.mapHeight - rDrawnH) / 2 + (int)Math.round((rightView.z() - this.centerZ) * this.mapWidth / this.span);
                    graphics.enableScissor(splitX, 103, 12 + this.mapWidth, 103 + this.mapHeight);
                    graphics.blit(
                        RenderPipelines.GUI_TEXTURED,
                        COMPARE_TEXTURE,
                        rMapX,
                        rMapY,
                        0.0F,
                        0.0F,
                        rDrawnW,
                        rDrawnH,
                        rightView.width(),
                        rightView.height(),
                        rightView.width(),
                        rightView.height()
                    );
                    graphics.disableScissor();
                    this.drawCompareDivider(graphics, splitX, mouseX, mouseY);
                } else {
                    graphics.enableScissor(12, 103, 12 + this.mapWidth, 103 + this.mapHeight);
                    graphics.blit(
                        RenderPipelines.GUI_TEXTURED,
                        MAP_TEXTURE,
                        mapX,
                        mapY,
                        0.0F,
                        0.0F,
                        drawnWidth,
                        drawnHeight,
                        view.width(),
                        view.height(),
                        view.width(),
                        view.height()
                    );
                    graphics.disableScissor();
                }

                this.mapOverlay(graphics, mouseX, mouseY);
            }

            boolean busyOrToast = this.renderError
                || this.pending != null
                || this.revision != this.scheduledRevision
                || !this.mapToast.getString().isEmpty() && System.nanoTime() < this.mapToastUntilNanos;
            if (this.renderError || this.pending != null || this.revision != this.scheduledRevision) {
                Component status = label(this.renderError ? "error" : "loading");
                int y = 111;
                int w = Math.min(this.mapWidth - 34, this.font.width(status));
                graphics.fill(17, y - 3, 25 + w, y + 11, -720035034);
                this.drawClipped(graphics, status, 21, y, w, -1645868);
            } else if (!this.mapToast.getString().isEmpty() && System.nanoTime() < this.mapToastUntilNanos) {
                int y = 111;
                int tw = Math.min(this.mapWidth - 36, this.font.width(this.mapToast) + 8);
                graphics.fill(17, y - 3, 17 + tw, y + 11, -720035034);
                this.drawClipped(graphics, this.mapToast, 21, y, tw - 8, -5321832);
            }

            if (this.compareMode && this.mapWidth >= 100) {
                this.drawCompareBadges(graphics, busyOrToast);
            }

            int base = 103 + this.mapHeight + 7;
            String legendKey = "legend." + layerKey(this.layer).substring(6);
            if (this.layer == AtlasRaster.Layer.OCEAN_DEPTH && !this.compareMode && !this.settings.oceanReworkEnabled()) {
                legendKey = legendKey + ".off";
            }

            Component legend = label(legendKey);
            String inactive = !this.compareMode && this.mapReady() && this.previewTerrain != null
                ? AtlasThematic.inactiveFlag(this.layer, this.previewTerrain)
                : null;
            if (inactive != null) {
                legendKey = "legend." + layerKey(this.layer).substring(6) + ".off";
                legend = label(legendKey);
            }

            if (this.compareMode) {
                Component pinned = Component.translatable(
                    "stratafront_wgo.editor.compare_pinned", new Object[]{Long.toString(this.seed), this.heightTier.height(), this.compareDiffs.size()}
                );
                legend = this.font.width(pinned) <= this.mapWidth ? pinned : legend;
            }

            if (this.font.width(legend) > this.mapWidth) {
                legend = label(legendKey + ".short");
            }

            if (this.elevation != null && this.elevation.textOnly()) {
                legend = this.elevation.summary(this.font, this.mapWidth);
            }

            this.drawClipped(graphics, legend, 12, base, this.mapWidth, -5194574);
            boolean relief = this.layer == AtlasRaster.Layer.RELIEF_3D;
            Component detail = label(this.compareMode ? "compare_hint" : (relief ? "hint_3d" : "hint"));
            AtlasCompare.Hit endpoint = this.measureEnd != null ? this.measureEnd : this.hover;
            if (this.measureStart != null && !relief && endpoint != null) {
                double distance = AtlasRaster.horizontalDistance(this.measureStart.blockX(), this.measureStart.blockZ(), endpoint.blockX(), endpoint.blockZ());
                if (this.compareMode && this.elevation != null) {
                    detail = this.elevation.compareDistance(this.font, this.mapWidth, distance);
                } else if (this.elevation == null && endpoint.rightSide() != this.measureStart.rightSide()) {
                    detail = Component.translatable("stratafront_wgo.editor.measure_short", new Object[]{Math.round(distance), "—"});
                } else {
                    int dy = this.elevation == null ? endpoint.surfaceY() - this.measureStart.surfaceY() : this.elevation.deltaY();
                    detail = formatDistanceComponent(distance, dy);
                    if (this.font.width(detail) > this.mapWidth) {
                        detail = Component.translatable("stratafront_wgo.editor.measure_short", new Object[]{Math.round(distance), dy});
                    }
                }
            } else if (this.font.width(detail) > this.mapWidth) {
                detail = (Component)(this.compareMode
                    ? Component.translatable("stratafront_wgo.editor.compare_hint_short", new Object[]{this.compareDiffs.size()})
                    : label(relief ? "hint_3d_short" : "hint_short"));
            }

            this.drawClipped(graphics, detail, 12, base + 11, this.mapWidth, -1645868);

            TerrainSettings baseline = TerrainSettings.defaults();
            AtlasScreen.FieldLabel hoveredField = null;

            for (AtlasScreen.FieldLabel field : this.fields) {
                boolean highlighted = field.key().equals(this.highlightedField);
                boolean isInvalid = this.invalid.contains(field.key());
                boolean isModified = !field.inherited()
                    && AtlasCompare.differsFromBaseline(field.key().parameter(), field.key().biome(), this.settings, baseline);
                int color = isInvalid ? -23901 : (highlighted ? -5321832 : -1645868);
                if (isModified && !isInvalid) {
                    graphics.fill(this.panelX + 1, field.y() - 3, this.panelX + 2, field.y() + 9 + 3, MODIFIED);
                }

                if (highlighted) {
                    graphics.fill(this.panelX + 2, field.y() - 3, this.panelX + 4, field.y() + 9 + 3, color);
                }

                this.drawClipped(graphics, field.title(), field.x(), field.y(), field.maxWidth(), color);
                AtlasParameter.Unit unit = field.key().parameter().unit();
                if (!labelAlreadyShowsUnit(field.title(), unit)) {
                    String badge = unitBadge(unit);
                    if (!badge.isEmpty()) {
                        int textW = this.font.width(field.title());
                        int badgeW = this.font.width(badge);
                        if (textW + 4 + badgeW <= field.maxWidth()) {
                            graphics.text(this.font, badge, field.x() + textW + 4, field.y(), MUTE, false);
                        }
                    }
                }

                if (mouseX >= field.x() - 4
                    && mouseX < field.x() + field.maxWidth()
                    && mouseY >= field.y() - 3
                    && mouseY <= field.y() + 12) {
                    hoveredField = field;
                }
            }

            if (hoveredField != null) {
                Component tip = this.buildFieldTooltip(
                    hoveredField.key(), label(hoveredField.key().parameter().key()), hoveredField.inherited(), hoveredField.locked()
                );
                graphics.setTooltipForNextFrame(Tooltip.splitTooltip(this.minecraft, tip), mouseX, mouseY);
            }

            boolean diffMode = this.compareMode && this.compareDiffView;
            boolean searching = !diffMode && !this.searchQuery.isBlank();
            if (diffMode) {
                if (this.compareDiffs.isEmpty()) {
                    this.drawClipped(graphics, label("compare_identical"), this.panelX + 6, this.biomeRowY + 26, this.panelWidth - 12, -5194574);
                } else if (this.compareDiffPages > 1) {
                    String page = this.compareDiffPage + 1 + " / " + this.compareDiffPages;
                    graphics.text(this.font, page, this.panelX + (this.panelWidth - this.font.width(page)) / 2, this.pagerY + 6, -5194574, false);
                }
            } else if (searching) {
                if (this.searchMatches.isEmpty()) {
                    this.drawClipped(graphics, label("search_no_results"), this.panelX + 6, this.biomeRowY + 4, this.panelWidth - 12, -5194574);
                } else if (this.searchPages > 1) {
                    String page = this.searchPage + 1 + " / " + this.searchPages;
                    graphics.text(this.font, page, this.panelX + (this.panelWidth - this.font.width(page)) / 2, this.pagerY + 6, -5194574, false);
                }
            } else {
                if (this.tab == AtlasParameter.Tab.BIOMES) {
                    int nameWidth = this.panelWidth - 60;
                    String text = this.font.plainSubstrByWidth(biomeName(this.selected).getString(), nameWidth);
                    graphics.text(this.font, text, this.panelX + (this.panelWidth - this.font.width(text)) / 2, this.biomeRowY + 6, -5321832, false);
                }

                if (this.settingPages > 1) {
                    String page = this.settingPage + 1 + " / " + this.settingPages;
                    graphics.text(this.font, page, this.panelX + (this.panelWidth - this.font.width(page)) / 2, this.pagerY + 6, -5194574, false);
                }
            }

            super.extractRenderState(graphics, mouseX, mouseY, delta);
        }
    }

    private void mapOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int right = 12 + this.mapWidth;
        int bottom = 103 + this.mapHeight;
        graphics.fill(right - 19, 108, right - 4, 126, -1139465434);
        graphics.text(this.font, "N", right - 14, 110, -1645868, false);
        graphics.fill(right - 12, 118, right - 11, 123, -1645868);
        if (this.layer != AtlasRaster.Layer.RELIEF_3D && this.settings.option(WorldOption.SPAWN_CUSTOM) >= 0.5) {
            double sx = this.settings.option(WorldOption.SPAWN_X);
            double sz = this.settings.option(WorldOption.SPAWN_Z);
            int pinX = 12 + this.mapWidth / 2 + (int)Math.round((sx - this.centerX) * this.mapWidth / this.span);
            int pinY = 103 + this.mapHeight / 2 + (int)Math.round((sz - this.centerZ) * this.mapWidth / this.span);
            if (pinX >= 14 && pinX < right - 2 && pinY >= 105 && pinY < bottom - 2) {
                graphics.fill(pinX - 5, pinY - 1, pinX + 6, pinY + 2, -15391962);
                graphics.fill(pinX - 1, pinY - 5, pinX + 2, pinY + 6, -15391962);
                graphics.fill(pinX - 4, pinY, pinX + 5, pinY + 1, -10929);
                graphics.fill(pinX, pinY - 4, pinX + 1, pinY + 5, -10929);
                Component tag = Component.translatable("stratafront_wgo.editor.spawn_pinned", new Object[]{(int)sx, (int)sz});
                int tw = Math.min(this.mapWidth - 12, this.font.width(tag));
                int tx = Math.clamp(pinX + 6, 16, right - tw - 6);
                int ty = Math.clamp(pinY - 10, 107, bottom - 14);
                graphics.fill(tx - 2, ty - 1, tx + tw + 2, ty + 10, -938138842);
                this.drawClipped(graphics, tag, tx, ty, tw, -10929);
            }
        }

        if (this.navigationTarget != null && this.mapReady()) {
            this.drawNavigationMarker(graphics);
        }

        this.hover = this.pickMap(mouseX, mouseY);
        this.hoveringSky = this.hover == null && this.mapReady() && this.layer == AtlasRaster.Layer.RELIEF_3D && this.insideMap(mouseX, mouseY);
        if (this.layer != AtlasRaster.Layer.RELIEF_3D && this.measureStart != null) {
            int ax = this.mapScreenX(this.measureStart.blockX());
            int ay = this.mapScreenY(this.measureStart.blockZ());
            graphics.enableScissor(12, 103, right, bottom);
            drawMarker(graphics, ax, ay, -8982298);
            if (this.measureEnd != null || this.hover != null) {
                int bx = this.measureEnd != null ? this.mapScreenX(this.measureEnd.blockX()) : mouseX;
                int by = this.measureEnd != null ? this.mapScreenY(this.measureEnd.blockZ()) : mouseY;
                this.drawDashedLine(graphics, ax, ay, bx, by, -8982298);
                drawMarker(graphics, bx, by, -10929);
            }

            graphics.disableScissor();
        }

        int profileY = -1;
        if (this.elevation != null && !this.elevation.textOnly()) {
            profileY = AtlasProfileStrip.offset(
                this.mapHeight,
                this.mapScreenY(this.measureStart.blockZ()) - 103,
                this.mapScreenY(this.measureEnd.blockZ()) - 103,
                this.hover == null ? -1 : mouseY - 103
            );
            this.elevation.draw(graphics, this.font, 17, 103 + profileY);
        }

        if (this.hover == null) {
            Component widthLabel = Component.translatable("stratafront_wgo.editor.width", new Object[]{(int)this.span});
            int edge = profileY > this.mapHeight / 2 ? 103 + profileY : bottom;
            graphics.fill(17, edge - 17, 25 + this.font.width(widthLabel), edge - 4, -1139465434);
            graphics.text(this.font, widthLabel, 21, edge - 14, -1645868, false);
        } else {
            int ix = this.hover.ix();
            int iz = this.hover.iz();
            TerrainEngine.Column cell = this.hover.cell();
            Component coordinates = Component.translatable(
                "stratafront_wgo.editor.coordinates", new Object[]{this.hover.blockX(), this.hover.blockZ(), this.hover.surfaceY()}
            );
            Component primaryTitle = biomeName(this.hover.biome());
            if (this.layer == AtlasRaster.Layer.BIOMES && cell.height() >= cell.waterLevel()) {
                AtlasRaster.Raster active = this.hover.rightSide() ? this.compareRendered : this.rendered;
                AtlasThematic.Entry regEntry = active == null ? null : active.thematicAt(ix, iz);
                if (regEntry != null) {
                    primaryTitle = primaryTitle.copy().append(Component.literal(" · ")).append(label(regEntry.key()));
                }
            }
            Component extra = Component.empty();
            int extraColor = -6629665;
            if (this.compareReady()) {
                int leftY = AtlasRaster.surfaceY(this.rendered.at(ix, iz));
                int rightY = AtlasRaster.surfaceY(this.compareRendered.at(ix, iz));
                int dy = rightY - leftY;
                String dyStr = (dy >= 0 ? "+" : "") + dy;
                extra = Component.translatable("stratafront_wgo.editor.compare_delta", new Object[]{leftY, rightY, dyStr});
                extraColor = -10929;
            } else if (this.layer == AtlasRaster.Layer.PROVINCES) {
                TerrainEngine.GeologicalProvince prov = this.rendered.provinceAt(ix, iz);
                if (prov != null) {
                    extra = Component.translatable("stratafront_wgo.editor.province_label", new Object[]{label(AtlasRaster.provinceKey(prov))});
                    extraColor = -1517912;
                }
            } else if (this.layer == AtlasRaster.Layer.SLOPE) {
                extra = Component.translatable(
                    "stratafront_wgo.editor.slope_value",
                    new Object[]{String.format(Locale.ROOT, "%.2f", cell.slope()), AtlasRaster.slopeDegrees(cell.slope())}
                );
                extraColor = -998278;
            } else if (this.layer == AtlasRaster.Layer.OCEAN_DEPTH && cell.waterLevel() > cell.height()) {
                AtlasThematic.Entry entry = this.rendered.thematicAt(ix, iz);
                extra = entry == null
                    ? label("ocean_depth_sample").copy().append(" ").append(Component.literal(Integer.toString(cell.waterLevel() - cell.height())))
                    : Component.translatable("stratafront_wgo.editor.ocean_depth_habitat", new Object[]{cell.waterLevel() - cell.height(), label(entry.key())});
            } else if (this.layer == AtlasRaster.Layer.WATER_DEPTH && cell.waterLevel() > cell.height()) {
                String kind = cell.seaWater()
                    ? "water_depth_ocean"
                    : (cell.river() ? "water_depth_river" : (cell.lake() ? "water_depth_lake" : "water_depth_other"));
                extra = Component.translatable(
                    "stratafront_wgo.editor." + kind, new Object[]{cell.waterLevel() - cell.height(), cell.height(), cell.waterLevel()}
                );
            } else if (cell.waterfall()) {
                extra = Component.translatable("stratafront_wgo.editor.waterfall", new Object[]{cell.waterfallDrop()});
            } else if (cell.waterLevel() > cell.height()) {
                extra = Component.translatable("stratafront_wgo.editor.water_depth", new Object[]{cell.waterLevel() - cell.height(), cell.height()});
            }

            if (AtlasThematic.thematic(this.layer)) {
                AtlasRaster.Raster active = this.hover.rightSide() ? this.compareRendered : this.rendered;
                AtlasThematic.Entry entry = active.thematicAt(ix, iz);
                if (entry != null) {
                    primaryTitle = label(entry.key());
                }

                if (!this.compareReady()) {
                    if (this.layer != AtlasRaster.Layer.TEMPERATURE && this.layer != AtlasRaster.Layer.HUMIDITY) {
                        if ((this.layer == AtlasRaster.Layer.SEAFLOOR || this.layer == AtlasRaster.Layer.MARINE_REGIONS) && cell.seaWater()) {
                            extra = label("ocean_depth_sample").copy().append(" " + (cell.waterLevel() - cell.height()));
                        } else if (entry != null && cell.height() >= cell.waterLevel()) {
                            extra = biomeName(this.hover.biome());
                        }
                    } else {
                        double v = this.layer == AtlasRaster.Layer.TEMPERATURE ? cell.temperature() : cell.humidity();
                        extra = Component.translatable("stratafront_wgo.editor.climate.index", new Object[]{String.format(Locale.ROOT, "%+.2f", v)});
                    }
                }
            }

            int lines = 2 + (extra.getString().isEmpty() ? 0 : 1);
            int infoHeight = 4 + lines * 10;
            int topSafe = this.compareMode ? 123 : 107;
            int y = mouseY > 103 + this.mapHeight / 2 ? topSafe : bottom - 4 - infoHeight;
            if (profileY >= 0) {
                y = 103 + AtlasProfileStrip.hoverY(this.mapHeight, profileY, mouseY - 103, infoHeight);
            }

            int maxTextW = Math.max(this.font.width(coordinates), this.font.width(primaryTitle));
            if (!extra.getString().isEmpty()) {
                maxTextW = Math.max(maxTextW, this.font.width(extra));
            }

            int w = Math.min(this.mapWidth - (y == topSafe ? 28 : 10), maxTextW + 8);
            graphics.fill(17, y, 17 + w, y + infoHeight, -585817306);
            int rowY = y + 3;
            this.drawClipped(graphics, primaryTitle, 21, rowY, w - 8, -5321832);
            rowY += 10;
            this.drawClipped(graphics, coordinates, 21, rowY, w - 8, -1645868);
            if (!extra.getString().isEmpty()) {
                rowY += 10;
                this.drawClipped(graphics, extra, 21, rowY, w - 8, extraColor);
            }

            graphics.fill(mouseX - 1, mouseY, mouseX + 2, mouseY + 1, -855638017);
            graphics.fill(mouseX, mouseY - 1, mouseX + 1, mouseY + 2, -855638017);
        }
    }

    private void drawNavigationMarker(GuiGraphicsExtractor graphics) {
        Pixel pin = AtlasNavigation.marker(
            this.navigationTarget, this.rendered, this.compareReady() ? this.compareRendered : null, this.compareSplit, this.mapWidth, this.mapHeight
        );
        if (pin == null) {
            if (this.layer == AtlasRaster.Layer.RELIEF_3D && this.centerX == this.navigationTarget.x() && this.centerZ == this.navigationTarget.z()) {
                this.drawClipped(graphics, label("navigate_hidden"), 19, 103 + this.mapHeight - 29, this.mapWidth - 14, -21624);
            }
        } else {
            int x = 12 + pin.x();
            int y = 103 + pin.y();
            int right = 12 + this.mapWidth;
            int bottom = 103 + this.mapHeight;
            graphics.enableScissor(12, 103, right, bottom);

            for (int d = -6; d <= 6; d++) {
                int dy = 6 - Math.abs(d);
                graphics.fill(x + d, y - dy - 1, x + d + 1, y - dy + 2, -15391962);
                graphics.fill(x + d, y + dy - 1, x + d + 1, y + dy + 2, -15391962);
                graphics.fill(x + d, y - dy, x + d + 1, y - dy + 1, -21624);
                graphics.fill(x + d, y + dy, x + d + 1, y + dy + 1, -21624);
            }

            if (Math.abs(x - (12 + this.mapWidth / 2)) <= 8 && Math.abs(y - (103 + this.mapHeight / 2)) <= 8) {
                Component tag = Component.translatable(
                    "stratafront_wgo.editor.navigate_marker", new Object[]{this.navigationTarget.x(), this.navigationTarget.z()}
                );
                int w = Math.min(this.mapWidth - 14, this.font.width(tag));
                int tx = Math.clamp(x - w / 2, 19, right - w - 7);
                graphics.fill(tx - 3, y + 9, tx + w + 3, y + 21, -703257818);
                this.drawClipped(graphics, tag, tx, y + 11, w, -21624);
            }

            graphics.disableScissor();
        }
    }

    private void drawCompareDivider(GuiGraphicsExtractor graphics, int splitX, int mouseX, int mouseY) {
        int bottom = 103 + this.mapHeight;
        boolean hovered = this.dividerDrag || this.insideMap(mouseX, mouseY) && Math.abs(mouseX - splitX) <= 6;
        int lineColor = hovered ? -10929 : -1645868;
        graphics.fill(splitX - 1, 103, splitX, bottom, -15391962);
        graphics.fill(splitX, 103, splitX + 1, bottom, lineColor);
        graphics.fill(splitX + 1, 103, splitX + 2, bottom, -1441455322);
        int midY = 103 + this.mapHeight / 2;
        int hw = 8;
        int hh = 7;
        int lx = Math.max(13, splitX - hw);
        int rx = Math.min(12 + this.mapWidth - 1, splitX + hw + 1);
        graphics.fill(lx, midY - hh, rx, midY + hh + 1, -401267930);
        graphics.fill(lx, midY - hh, rx, midY - hh + 1, lineColor);
        graphics.fill(lx, midY + hh, rx, midY + hh + 1, lineColor);
        String arrows = "◀▶";
        graphics.text(this.font, arrows, splitX - this.font.width(arrows) / 2, midY - 4, lineColor, false);
    }

    private void drawCompareBadges(GuiGraphicsExtractor graphics, boolean busyOrToast) {
        int right = 12 + this.mapWidth;
        int maxPillW = Math.max(28, (this.mapWidth - 42) / 2);
        int pillY = 108;
        if (!busyOrToast) {
            String leftText = this.font.plainSubstrByWidth("A: " + this.currentVariantLabel().getString(), maxPillW - 8);
            int lw = this.font.width(leftText) + 8;
            graphics.fill(17, pillY, 17 + lw, pillY + 12, -871029978);
            graphics.text(this.font, leftText, 21, pillY + 2, -5321832, false);
        }

        String rightText = this.font.plainSubstrByWidth("B: " + this.activeCompareOption().label().getString(), maxPillW - 8);
        int rw = this.font.width(rightText) + 8;
        int rx = Math.max(17, right - 24 - rw);
        graphics.fill(rx, pillY, rx + rw, pillY + 12, -871029978);
        graphics.text(this.font, rightText, rx + 4, pillY + 2, -10929, false);
    }

    private int mapScreenX(double worldX) {
        return 12 + this.mapWidth / 2 + (int)Math.round((worldX - this.centerX) * this.mapWidth / this.span);
    }

    private int mapScreenY(double worldZ) {
        return 103 + this.mapHeight / 2 + (int)Math.round((worldZ - this.centerZ) * this.mapWidth / this.span);
    }

    private static void drawMarker(GuiGraphicsExtractor graphics, int cx, int cy, int color) {
        graphics.fill(cx - 4, cy - 1, cx + 5, cy + 2, -15391962);
        graphics.fill(cx - 1, cy - 4, cx + 2, cy + 5, -15391962);
        graphics.fill(cx - 3, cy, cx + 4, cy + 1, color);
        graphics.fill(cx, cy - 3, cx + 1, cy + 4, color);
    }

    private void drawDashedLine(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int color) {
        AtlasRaster.Ticks ticks = AtlasRaster.visibleTicks(x0, y0, x1, y1, 12, 103, this.mapWidth, this.mapHeight);

        for (int i = ticks.first(); i <= ticks.last(); i++) {
            double t = (double)i / ticks.count();
            int px = (int)Math.round(x0 + (x1 - x0) * t);
            int py = (int)Math.round(y0 + (y1 - y0) * t);
            graphics.fill(px - 1, py - 1, px + 1, py + 1, (i & 1) == 0 ? color : -1441455322);
        }
    }

    private static Component formatDistanceComponent(double blocks, int deltaY) {
        int rounded = (int)Math.round(blocks);
        String dyStr = (deltaY >= 0 ? "+" : "") + deltaY;
        return rounded >= 1000
            ? Component.translatable(
                "stratafront_wgo.editor.measure_distance_km", new Object[]{rounded, String.format(Locale.ROOT, "%.2f", blocks / 1000.0), dyStr}
            )
            : Component.translatable("stratafront_wgo.editor.measure_distance", new Object[]{rounded, dyStr});
    }

    private void drawClipped(GuiGraphicsExtractor graphics, Component text, int x, int y, int maxWidth, int color) {
        graphics.text(this.font, this.font.plainSubstrByWidth(text.getString(), maxWidth), x, y, color, false);
    }

    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (this.layerPicker) {
            for (GuiEventListener child : List.copyOf(this.children())) {
                if (child instanceof Button b && b.isMouseOver(event.x(), event.y())) {
                    return b.mouseClicked(event, doubleClick);
                }
            }

            return true;
        } else {
            if (this.layerPickerOpener != null && this.layerPickerOpener.isMouseOver(event.x(), event.y())) {
                return this.layerPickerOpener.mouseClicked(event, doubleClick);
            }

            if (this.sectionButton != null && this.sectionButton.isMouseOver(event.x(), event.y())) {
                return this.sectionButton.mouseClicked(event, doubleClick);
            }

            if (this.section != null) {
                return true;
            }

            if (this.navigationOpen) {
                return super.mouseClicked(event, doubleClick);
            }

            if (this.validationButton != null && this.validationButton.visible && this.validationButton.isMouseOver(event.x(), event.y())) {
                return this.validationButton.mouseClicked(event, doubleClick);
            }

            if (!this.presetChooser && event.button() == 3 && this.insideMap(event.x(), event.y()) && this.layer != AtlasRaster.Layer.RELIEF_3D) {
                AtlasCompare.Hit hit = this.pickMap(event.x(), event.y());
                if (hit == null) {
                    return true;
                }

                int bx = hit.blockX();
                int bz = hit.blockZ();
                boolean alreadyPinned = this.settings.option(WorldOption.SPAWN_CUSTOM) >= 0.5;
                double prevX = this.settings.option(WorldOption.SPAWN_X);
                double prevZ = this.settings.option(WorldOption.SPAWN_Z);
                double clearTol = this.span * 0.04;
                if (alreadyPinned && Math.hypot(bx - prevX, bz - prevZ) <= clearTol) {
                    this.update(
                        this.effects.base().withOption(WorldOption.SPAWN_CUSTOM, 0.0).withOption(WorldOption.SPAWN_X, 0.0).withOption(WorldOption.SPAWN_Z, 0.0)
                    );
                } else {
                    this.update(
                        this.effects.base().withOption(WorldOption.SPAWN_CUSTOM, 1.0).withOption(WorldOption.SPAWN_X, bx).withOption(WorldOption.SPAWN_Z, bz)
                    );
                }

                return true;
            } else {
                if (this.presetChooser || event.button() != 1 || !this.insideMap(event.x(), event.y())) {
                    return super.mouseClicked(event, doubleClick);
                }

                if (this.compareMode && AtlasCompare.nearDivider(event.x(), 12, this.mapWidth, this.compareSplit)) {
                    this.dividerDrag = true;
                    this.compareSplit = AtlasCompare.splitFromMouse(event.x(), 12, this.mapWidth);
                    this.setFocused(null);
                    return true;
                }

                if ((event.hasShiftDown() || this.measureMode) && this.layer != AtlasRaster.Layer.RELIEF_3D) {
                    AtlasCompare.Hit hit = this.pickMap(event.x(), event.y());
                    if (hit == null) {
                        return true;
                    }

                    this.setMeasurePoint(hit);
                    this.setFocused(null);
                    this.rebuildWidgets();
                    return true;
                } else {
                    this.mapDrag = true;
                    this.mapPanning = false;
                    this.dragX = event.x();
                    this.dragY = event.y();
                    this.setFocused(null);
                    return true;
                }
            }
        }
    }

    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (this.dividerDrag && event.button() == 1) {
            this.compareSplit = AtlasCompare.splitFromMouse(event.x(), 12, this.mapWidth);
            return true;
        } else if (this.mapDrag && event.button() == 1) {
            this.moveMapDrag(event.x(), event.y());
            return true;
        } else {
            return super.mouseDragged(event, dx, dy);
        }
    }

    private void moveMapDrag(double x, double y) {
        double dx = x - this.dragX;
        double dy = y - this.dragY;
        if ((dx != 0.0 || dy != 0.0) && (this.mapPanning || !(Math.hypot(dx, dy) < 3.0))) {
            this.mapPanning = true;
            this.dragX = x;
            this.dragY = y;
            double blockPerPixel = this.span / this.mapWidth;
            this.centerX -= dx * blockPerPixel;
            this.centerZ -= dy * blockPerPixel;
            this.requestMap();
        }
    }

    public boolean mouseReleased(MouseButtonEvent event) {
        if (this.dividerDrag && event.button() == 1) {
            this.compareSplit = AtlasCompare.splitFromMouse(event.x(), 12, this.mapWidth);
            this.dividerDrag = false;
            return true;
        }

        if (this.mapDrag && event.button() == 1) {
            this.moveMapDrag(event.x(), event.y());
            this.mapDrag = false;
            AtlasCompare.Hit hit = this.mapPanning ? null : this.pickMap(event.x(), event.y());
            if (hit != null) {
                this.selected = hit.biome();
                this.selectTab(AtlasParameter.Tab.BIOMES);
            }

            return true;
        } else {
            return super.mouseReleased(event);
        }
    }

    public boolean charTyped(CharacterEvent event) {
        if (this.navigationOpen && this.suppressNavigationKey) {
            this.suppressNavigationKey = false;
            int letter = Character.toLowerCase(event.codepoint());
            if (letter == 103 || letter == 1087) {
                return true;
            }
        }

        return super.charTyped(event);
    }

    public boolean keyPressed(KeyEvent event) {
        if (this.layerPicker || this.section != null) {
            return super.keyPressed(event);
        }

        if (this.navigationOpen) {
            this.suppressNavigationKey = false;
            if (event.key() == 41) {
                this.closeNavigation();
                return true;
            }

            if (!this.navigationInput.isFocused() || event.key() != 40 && event.key() != 88) {
                return super.keyPressed(event);
            }

            this.submitNavigation();
            return true;
        } else {
            if (!this.presetChooser && this.searchBox != null && this.searchBox.isFocused()) {
                if ((event.key() == 40 || event.key() == 88) && !this.searchMatches.isEmpty()) {
                    this.jumpToParameter(this.searchMatches.getFirst());
                    return true;
                }

                if (event.key() == 41 && !this.searchQuery.isBlank()) {
                    this.clearSearch();
                    return true;
                }
            }

            boolean modalOpen = this.pendingWarningPreset != null || this.pendingDeletePreset != null || this.pendingImportPreset != null;
            if (!modalOpen && !(this.getFocused() instanceof EditBox) && event.hasControlDown()) {
                if (event.key() == InputConstants.KEY_Z) {
                    if (event.hasShiftDown()) {
                        this.redo();
                    } else {
                        this.undo();
                    }

                    return true;
                }

                if (event.key() == InputConstants.KEY_Y) {
                    this.redo();
                    return true;
                }
            }

            if (!this.presetChooser && !(this.getFocused() instanceof EditBox)) {
                if (event.key() == 21 && this.sectionAvailable()) {
                    this.openSection();
                    return true;
                }

                if (event.key() == 10) {
                    this.openNavigation();
                    this.suppressNavigationKey = true;
                    return true;
                }

                if (event.key() == 6 || event.isCopy()) {
                    this.copyMapCoordinates();
                    return true;
                }

                if (event.key() == 16) {
                    this.toggleMeasureMode();
                    return true;
                }

                if (event.key() == 25) {
                    this.toggleCompareMode();
                    return true;
                }
            }

            return super.keyPressed(event);
        }
    }

    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (this.presetChooser && this.pendingImportPreset != null && scrollY != 0.0) {
            this.pageImportDiffs(scrollY > 0.0 ? -1 : 1);
            return true;
        }

        if (!this.layerPicker && !this.navigationOpen && this.section == null) {
            if (!this.presetChooser && scrollY != 0.0 && x >= this.panelX && y >= 103.0 && y < this.height - 27) {
                if (this.compareMode && this.compareDiffView && this.compareDiffPages > 1) {
                    this.pageCompareDiffs(scrollY > 0.0 ? -1 : 1);
                    return true;
                }

                if (!this.searchQuery.isBlank() && this.searchPages > 1) {
                    this.pageSearch(scrollY > 0.0 ? -1 : 1);
                    return true;
                }

                if (this.settingPages > 1) {
                    this.pageSettings(scrollY > 0.0 ? -1 : 1);
                    return true;
                }
            }

            if (!this.presetChooser && this.insideMap(x, y) && scrollY != 0.0) {
                double oldSpan = this.span;
                this.span = Math.clamp(this.span * Math.pow(0.73, scrollY), 192.0, 65536.0);
                this.centerX = this.centerX + ((x - 12.0) / this.mapWidth - 0.5) * (oldSpan - this.span);
                this.centerZ = this.centerZ + (y - 103.0 - this.mapHeight * 0.5) / this.mapWidth * (oldSpan - this.span);
                this.requestMap();
                return true;
            } else {
                return super.mouseScrolled(x, y, scrollX, scrollY);
            }
        } else {
            return super.mouseScrolled(x, y, scrollX, scrollY);
        }
    }

    private boolean insideMap(double x, double y) {
        return x >= 12.0 && x < 12 + this.mapWidth && y >= 103.0 && y < 103 + this.mapHeight;
    }

    public void onClose() {
        if (this.layerPicker) {
            this.closeLayerPicker();
        } else if (this.section != null) {
            this.discardSection();
            this.rebuildWidgets();
        } else if (this.navigationOpen) {
            this.closeNavigation();
        } else if (this.pendingWarningPreset != null) {
            this.pendingWarningPreset = null;
            this.rebuildWidgets();
        } else if (this.pendingDeletePreset != null) {
            this.pendingDeletePreset = null;
            this.rebuildWidgets();
        } else if (this.pendingImportPreset != null) {
            this.pendingImportPreset = null;
            this.rebuildWidgets();
        } else if (this.renamingPreset != null) {
            this.renamingPreset = null;
            this.presetName = "";
            this.rebuildWidgets();
        } else if (this.presetChooser || !this.measureMode && this.measureStart == null) {
            if (!this.presetChooser && this.compareMode) {
                this.toggleCompareMode();
            } else if (!this.presetChooser && !this.searchQuery.isBlank()) {
                this.clearSearch();
            } else if (!this.presetChooser) {
                this.presetChooser = true;
                this.rebuildWidgets();
            } else {
                this.minecraft.gui.setScreen(this.parent);
            }
        } else {
            this.measureMode = false;
            this.measureStart = this.measureEnd = null;
            this.elevation = null;
            this.rebuildWidgets();
        }
    }

    private List<String> wrapLines(String text, int maxWidth) {
        List<String> result = new ArrayList<>();

        for (String paragraph : text.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                result.add("");
            } else {
                StringBuilder current = new StringBuilder();

                for (String word : paragraph.split(" ")) {
                    String candidate = current.isEmpty() ? word : current + " " + word;
                    if (this.font.width(candidate) <= maxWidth) {
                        current.setLength(0);
                        current.append(candidate);
                    } else {
                        if (!current.isEmpty()) {
                            result.add(current.toString());
                        }

                        current.setLength(0);
                        current.append(word);
                    }
                }

                if (!current.isEmpty()) {
                    result.add(current.toString());
                }
            }
        }

        return result;
    }

    public void removed() {
        this.revision++;
        this.releasePreview();
    }

    private void releasePreview() {
        this.discardSection();
        this.measureMode = false;
        this.measureStart = this.measureEnd = this.hover = null;
        this.mapDrag = this.mapPanning = this.dividerDrag = false;
        this.previewTerrain = null;
        this.previewMapTerrain = null;
        this.compareTerrain = null;
        this.compareMapTerrain = null;
        if (this.texturePresent) {
            this.minecraft.getTextureManager().release(MAP_TEXTURE);
        }

        if (this.compareTexturePresent) {
            this.minecraft.getTextureManager().release(COMPARE_TEXTURE);
        }

        this.texturePresent = false;
        this.compareTexturePresent = false;
        this.rendered = null;
        this.renderedContext = null;
        this.compareRendered = null;
        this.compareRenderedContext = null;
        this.elevation = null;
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

    private record CompareOption(Component label, AtlasLivingEffects effects, TerrainSettings settings) {
        CompareOption(Component label, AtlasLivingEffects effects) {
            this((Component)(effects.enabled() ? label.copy().append(AtlasScreen.label("living_badge")) : label), effects, effects.effective());
        }

        CompareOption(Component label, TerrainSettings settings) {
            this(label, new AtlasLivingEffects(settings, false));
        }
    }

    private record FieldLabel(
        AtlasParameterSearch.FieldKey key,
        Component title,
        int x,
        int y,
        int maxWidth,
        AbstractWidget widget,
        boolean inherited,
        boolean locked
    ) {
    }

    private record PendingImport(Preset preset, String format, List<AtlasCompare.Difference> diffs, int page) {
        AtlasScreen.PendingImport withPage(int nextPage) {
            return new AtlasScreen.PendingImport(this.preset, this.format, this.diffs, nextPage);
        }
    }

    private record ImportModalLayout(
        int panelW,
        int panelX,
        int boxLeft,
        int boxRight,
        int textX,
        int textW,
        int boxTop,
        int boxBot,
        int btnY,
        int btnW,
        int draftY,
        int heavyY,
        int headerY,
        int diffsTop,
        int rowH,
        int perPage,
        int totalPages
    ) {
    }

    private record RenderResult(AtlasRaster.Raster left, AtlasRaster.Raster right, boolean compare) {
    }

    private record SampleContext(TerrainSettings settings, WorldBounds bounds) {
    }
}
