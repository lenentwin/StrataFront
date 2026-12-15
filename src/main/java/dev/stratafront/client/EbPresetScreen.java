package dev.stratafront.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.stratafront.Stratafront;
import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.core.EbProfile.HydrologyMode;
import dev.stratafront.eb.core.EbProfile.ProjectionMode;
import dev.stratafront.eb.science.EbClimate;
import dev.stratafront.eb.science.EbGeology;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbOceanography;
import dev.stratafront.eb.science.EbTectonics;
import dev.stratafront.world.eb.EbChunkGenerator;
import dev.stratafront.world.eb.EbCodecSettings;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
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

/**
 * Dedicated client configuration & approximate coarse physical-field preview screen for the
 * standalone scientific world preset {@code stratafront_wgo:experimental_beta} (EB-S1).
 *
 * <p>Per Architecture §4.2, preview rasters are explicitly labeled as approximate coarse probes
 * and never mutate or substitute for the exact worldgen physical DAG.</p>
 */
public final class EbPresetScreen extends Screen {
    private static final int BACK = 0xff152326;
    private static final int PANEL = 0xff222f32;
    private static final int EDGE = 0xff536c68;
    private static final int PAPER = 0xffe6e2d4;
    private static final int MUTE = 0xffb0bcb2;
    private static final int ACCENT = 0xffaecb98;

    private static final Identifier PREVIEW_TEXTURE = Stratafront.id("eb_s1_preview_map");
    private static final ExecutorService PREVIEW_WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "StrataFront EB-S1 preview");
        t.setDaemon(true);
        return t;
    });

    private enum PreviewLayer {
        RELIEF,
        LITHOLOGY,
        TEMPERATURE,
        PRECIPITATION
    }

    private final CreateWorldScreen parent;
    private final EbChunkGenerator generator;
    private final long seed;

    private EbCodecSettings settings;
    private AtlasHeightTier heightTier;
    private PreviewLayer layer = PreviewLayer.RELIEF;
    private double spanBlocks = 65_536.0; // 1048 km macro overview (16 m/block)

    private int mapX, mapY, mapW, mapH;
    private long revision = 0L;
    private long scheduledRevision = -1L;
    private CompletableFuture<int[]> pending;
    private int texW = 0, texH = 0;
    private boolean textureRegistered = false;

    public EbPresetScreen(CreateWorldScreen parent, WorldCreationContext context) {
        super(Component.translatable("stratafront_wgo.eb.screen_title"));
        this.parent = parent;
        this.generator = (EbChunkGenerator) context.selectedDimensions().overworld();
        this.settings = generator.settings();
        this.seed = context.options().seed();
        this.heightTier = context.selectedDimensions().get(LevelStem.OVERWORLD)
            .flatMap(stem -> stem.type().unwrapKey())
            .map(ResourceKey::identifier)
            .filter(id -> Stratafront.id(id.getPath()).equals(id))
            .map(id -> AtlasHeightTier.fromDimensionPath(id.getPath()))
            .orElse(AtlasHeightTier.STANDARD);
    }

    @Override
    protected void init() {
        int pad = 12;
        int rightPanelW = Math.min(230, Math.max(185, width / 3));
        mapX = pad;
        mapY = 34;
        mapW = Math.max(100, width - rightPanelW - pad * 3);
        mapH = Math.max(80, height - mapY - 38);

        int px = mapX + mapW + pad;
        int btnY = 38;
        int btnStep = 24;

        // 1. Preview layer button
        addButton(px, btnY, rightPanelW,
            Component.translatable("stratafront_wgo.eb.layer_btn", layerTitle(layer)),
            () -> {
                PreviewLayer[] all = PreviewLayer.values();
                layer = all[(layer.ordinal() + 1) % all.length];
                requestPreview();
                rebuildWidgets();
            },
            Component.translatable("stratafront_wgo.eb.layer_help"));
        btnY += btnStep;

        // 2. Zoom button
        int kmWidth = (int) Math.round((spanBlocks * 16.0) / 1000.0);
        addButton(px, btnY, rightPanelW,
            Component.translatable("stratafront_wgo.eb.zoom_btn", kmWidth),
            () -> {
                spanBlocks = spanBlocks >= 120_000.0 ? 32_768.0 : (spanBlocks * 2.0);
                requestPreview();
                rebuildWidgets();
            },
            Component.translatable("stratafront_wgo.eb.zoom_help"));
        btnY += btnStep + 6;

        // 3. Projection mode (CARTOGRAPHIC_B0 vs STRICT_B0)
        boolean strict = settings.projectionMode() == ProjectionMode.STRICT_B0;
        addButton(px, btnY, rightPanelW,
            Component.translatable("stratafront_wgo.eb.projection_btn",
                Component.translatable(strict ? "stratafront_wgo.eb.proj_strict" : "stratafront_wgo.eb.proj_carto")),
            () -> {
                settings = settings.withProjectionMode(strict ? ProjectionMode.CARTOGRAPHIC_B0 : ProjectionMode.STRICT_B0);
                rebuildWidgets();
            },
            Component.translatable("stratafront_wgo.eb.projection_help"));
        btnY += btnStep;

        // 4. Hydrology mode (locked to B0 in EB-S1.0 live infinite-world budget per ARCHITECTURE.md §3.3)
        Button hydroBtn = Button.builder(
            Component.translatable("stratafront_wgo.eb.hydrology_btn", "B0 (EB-S1)"),
            ignored -> {}
        ).bounds(px, btnY, rightPanelW, 20).build();
        hydroBtn.active = false;
        hydroBtn.setTooltip(Tooltip.create(Component.translatable("stratafront_wgo.eb.hydrology_help")));
        addRenderableWidget(hydroBtn);
        btnY += btnStep;

        // 5. Tectonic residual ablation toggle
        boolean resOn = settings.tectonicResidual();
        addButton(px, btnY, rightPanelW,
            Component.translatable("stratafront_wgo.eb.residual_btn",
                Component.translatable(resOn ? "options.on" : "options.off")),
            () -> {
                settings = settings.withTectonicResidual(!resOn);
                requestPreview();
                rebuildWidgets();
            },
            Component.translatable("stratafront_wgo.eb.residual_help"));
        btnY += btnStep;

        // 6. Dimension Y height tier
        addButton(px, btnY, rightPanelW,
            Component.translatable("stratafront_wgo.editor.world_height",
                heightTier.minY() + ".." + heightTier.maxY()),
            () -> {
                heightTier = heightTier.next();
                rebuildWidgets();
            },
            Component.translatable(heightTier.tooltipKey()));

        // Footer Apply & Cancel
        int halfW = (rightPanelW - 6) / 2;
        int footY = height - 28;
        addButton(px, footY, halfW, Component.translatable("stratafront_wgo.editor.apply"), this::applyAndClose, null);
        addButton(px + halfW + 6, footY, rightPanelW - halfW - 6,
            Component.translatable("stratafront_wgo.editor.cancel"), this::onClose, null);

        requestPreview();
    }

    private void addButton(int x, int y, int w, Component label, Runnable action, Component tooltip) {
        Button b = Button.builder(label, ignored -> action.run()).bounds(x, y, w, 20).build();
        if (tooltip != null) {
            b.setTooltip(Tooltip.create(tooltip));
        }
        addRenderableWidget(b);
    }

    private void requestPreview() {
        revision++;
        pending = null;
    }

    @Override
    public void tick() {
        if (pending != null && pending.isDone()) {
            try {
                int[] pixels = pending.join();
                if (pixels != null && scheduledRevision == revision) {
                    uploadPixels(pixels, texW, texH);
                }
            } catch (RuntimeException ex) {
                Stratafront.LOGGER.warn("EB-S1 coarse preview render failed", ex);
            }
            pending = null;
        }
        if (pending == null && scheduledRevision != revision && mapW > 8 && mapH > 8) {
            scheduledRevision = revision;
            long reqRev = revision;
            int rw = Math.max(48, Math.min(180, mapW / 2));
            int rh = Math.max(36, Math.min(140, mapH / 2));
            texW = rw;
            texH = rh;
            EbProfile prof = settings.toProfile();
            PreviewLayer activeLayer = layer;
            double activeSpan = spanBlocks;
            pending = CompletableFuture.supplyAsync(
                () -> renderCoarsePreview(seed, prof, activeLayer, activeSpan, rw, rh, reqRev),
                PREVIEW_WORKER
            );
        }
    }

    private int[] renderCoarsePreview(
            long worldSeed, EbProfile prof, PreviewLayer mode, double spanBlk, int rw, int rh, long reqRev
    ) {
        EbTectonics tec = new EbTectonics();
        int[] out = new int[rw * rh];
        double aspect = (double) rh / rw;
        double spanZ = spanBlk * aspect;

        // If viewing climate, solve one coarse climate window covering the viewport
        EbClimate.CoarseClimateWindow climWin = null;
        if (mode == PreviewLayer.TEMPERATURE || mode == PreviewLayer.PRECIPITATION) {
            long minBx = (long) StrictMath.floor(-0.5 * spanBlk) - 1024L;
            long maxBx = (long) StrictMath.ceil(0.5 * spanBlk) + 1024L;
            long minBz = (long) StrictMath.floor(-0.5 * spanZ) - 1024L;
            long maxBz = (long) StrictMath.ceil(0.5 * spanZ) + 1024L;
            long minCx = Math.floorDiv(minBx, EbCoords.COARSE_BLOCKS) - 1L;
            long maxCx = Math.floorDiv(maxBx, EbCoords.COARSE_BLOCKS) + 2L;
            long minCz = Math.floorDiv(minBz, EbCoords.COARSE_BLOCKS) - 1L;
            long maxCz = Math.floorDiv(maxBz, EbCoords.COARSE_BLOCKS) + 2L;
            int cNx = (int) (maxCx - minCx + 1L);
            int cNz = (int) (maxCz - minCz + 1L);
            if (cNx <= 32 && cNz <= 32) {
                climWin = EbClimate.solveCoarseWindow(worldSeed, prof, tec, minCx, minCz, cNx, cNz);
            }
        }

        // First compute H0 grid + bounded BFS sea mask at preview resolution
        double[] h0Grid = new double[rw * rh];
        EbTectonics.PriorSample[] priors = new EbTectonics.PriorSample[rw * rh];
        for (int py = 0; py < rh; py++) {
            if (revision != reqRev) return null;
            double fz = ((py + 0.5) / rh - 0.5) * spanZ;
            long bz = (long) StrictMath.floor(fz);
            for (int px = 0; px < rw; px++) {
                double fx = ((px + 0.5) / rw - 0.5) * spanBlk;
                long bx = (long) StrictMath.floor(fx);
                EbTectonics.MeterPoint pt = EbTectonics.MeterPoint.fromBlockCenter(bx, bz);
                EbTectonics.PriorSample pr = tec.prior(worldSeed, prof, pt);
                int idx = py * rw + px;
                priors[idx] = pr;
                h0Grid[idx] = pr.h0();
            }
        }

        for (int py = 0; py < rh; py++) {
            if (revision != reqRev) return null;
            double fz = ((py + 0.5) / rh - 0.5) * spanZ;
            long bz = (long) StrictMath.floor(fz);
            long hx = 0L;
            long hz = EbCoords.blockToHydro(bz);
            for (int px = 0; px < rw; px++) {
                double fx = ((px + 0.5) / rw - 0.5) * spanBlk;
                long bx = (long) StrictMath.floor(fx);
                hx = EbCoords.blockToHydro(bx);
                int idx = py * rw + px;
                EbTectonics.PriorSample pr = priors[idx];
                double h0 = pr.h0();

                int argb = switch (mode) {
                    case RELIEF -> colorRelief(h0);
                    case LITHOLOGY -> {
                        if (h0 < -64.0) {
                            yield 0xff1e3d58;
                        }
                        EbTectonics.MeterPoint pt = EbTectonics.MeterPoint.fromBlockCenter(bx, bz);
                        var col = EbGeology.buildColumn(worldSeed, prof, pt, pr);
                        yield colorBedrock(col.rockBelow(col.initialZr()));
                    }
                    case TEMPERATURE -> {
                        if (climWin == null) yield colorRelief(h0);
                        boolean sea = h0 <= -64.0;
                        if (sea) yield 0xff224968;
                        var fc = climWin.downscaleToFine(worldSeed, prof, hx, hz, h0, false);
                        double meanT = 0.0;
                        for (int m = 0; m < 12; m++) meanT += fc.t2mC()[m] * EbCoords.MONTH_DAYS[m];
                        yield colorTemperature(meanT / 365.0);
                    }
                    case PRECIPITATION -> {
                        if (climWin == null) yield colorRelief(h0);
                        boolean sea = h0 <= -64.0;
                        if (sea) yield 0xff1d3a52;
                        var fc = climWin.downscaleToFine(worldSeed, prof, hx, hz, h0, false);
                        double pSum = 0.0;
                        for (int m = 0; m < 12; m++) pSum += fc.precipMm()[m];
                        yield colorPrecipitation(pSum);
                    }
                };
                out[idx] = argb;
            }
        }
        return out;
    }

    private static int colorRelief(double hMeters) {
        if (hMeters < -3500.0) return 0xff112840;
        if (hMeters < -1500.0) return 0xff1d466b;
        if (hMeters < -200.0) return 0xff2d6690;
        if (hMeters < 0.0) return 0xff4c8cb5;
        if (hMeters < 150.0) return 0xff6f9e5b;
        if (hMeters < 500.0) return 0xff93b065;
        if (hMeters < 1200.0) return 0xffb8a46e;
        if (hMeters < 2400.0) return 0xff9a8268;
        return 0xffe4e9ec;
    }

    private static int colorBedrock(BedrockType type) {
        return switch (type) {
            case FELSIC -> 0xffd99b84;      // Granite pink
            case MAFIC -> 0xff525866;       // Basalt/Andesite dark slate
            case SANDSTONE -> 0xffe0c67b;   // Warm sandstone ochre
            case SHALE -> 0xff7e8674;       // Olive-gray shale/tuff
            case LIMESTONE -> 0xffcfdce0;   // Pale calcite/limestone
            case METAMORPHIC -> 0xff7c668c; // Metamorphic violet-gray
        };
    }

    private static int colorTemperature(double tMeanC) {
        if (tMeanC < -10.0) return 0xffb8e3ff;
        if (tMeanC < 0.0) return 0xff6bb4e8;
        if (tMeanC < 10.0) return 0xff7ec479;
        if (tMeanC < 20.0) return 0xffe3c45f;
        return 0xffd96548;
    }

    private static int colorPrecipitation(double pAnnualMm) {
        if (pAnnualMm < 250.0) return 0xffd9b477;
        if (pAnnualMm < 600.0) return 0xffa8c26e;
        if (pAnnualMm < 1200.0) return 0xff54a36c;
        if (pAnnualMm < 2000.0) return 0xff2d7d8a;
        return 0xff27508c;
    }

    private void uploadPixels(int[] pixels, int w, int h) {
        NativeImage img = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setPixel(x, y, pixels[y * w + x]);
            }
        }
        minecraft.getTextureManager().register(PREVIEW_TEXTURE, new DynamicTexture(() -> "EB-S1 Coarse Preview", img));
        textureRegistered = true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, BACK);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.text(font, title, 12, 12, PAPER, false);

        // Map frame
        graphics.fill(mapX - 1, mapY - 1, mapX + mapW + 1, mapY + mapH + 1, EDGE);
        graphics.fill(mapX, mapY, mapX + mapW, mapY + mapH, PANEL);

        if (textureRegistered && texW > 0 && texH > 0) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, PREVIEW_TEXTURE, mapX, mapY, 0, 0, mapW, mapH, texW, texH, texW, texH);
        }

        // Mandatory Architecture §4.2 approximate-preview disclosure badge
        Component approxBadge = Component.translatable("stratafront_wgo.eb.preview_badge");
        int bw = Math.min(mapW - 10, font.width(approxBadge) + 8);
        graphics.fill(mapX + 4, mapY + 4, mapX + 4 + bw, mapY + 17, 0xd8152326);
        graphics.text(font, font.plainSubstrByWidth(approxBadge.getString(), bw - 6), mapX + 7, mapY + 7, ACCENT, false);

        // Canonical EBS1 SHA-256 rulesDigest footer
        String digest = settings.toProfile().rulesDigestHex();
        String footer = String.format(Locale.ROOT, "EBS1 · %s · Seed %d · SHA-256 %s…",
            EbProfile.MODEL_REVISION, seed, digest.substring(0, 16));
        graphics.text(font, font.plainSubstrByWidth(footer, mapW), mapX, mapY + mapH + 8, MUTE, false);
        Component scaleNote = Component.translatable("stratafront_wgo.eb.scale_note");
        graphics.text(font, font.plainSubstrByWidth(scaleNote.getString(), mapW), mapX, mapY + mapH + 20, MUTE, false);

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private Component layerTitle(PreviewLayer l) {
        return Component.translatable("stratafront_wgo.eb.layer." + l.name().toLowerCase(Locale.ROOT));
    }

    private void applyAndClose() {
        parent.getUiState().updateDimensions((registries, dimensions) -> {
            LevelStem previous = dimensions.get(LevelStem.OVERWORLD).orElseThrow();
            ResourceKey<DimensionType> dimKey = ResourceKey.create(Registries.DIMENSION_TYPE,
                Stratafront.id(heightTier.dimensionPath()));
            Holder<DimensionType> type = registries.lookup(Registries.DIMENSION_TYPE)
                .flatMap(lookup -> lookup.get(dimKey))
                .map(holder -> (Holder<DimensionType>) holder)
                .orElse(previous.type());
            EbChunkGenerator updated = generator.withSettings(settings);
            return new WorldDimensions(WorldDimensions.withOverworld(dimensions.dimensions(), type, updated));
        });
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        revision++;
        if (textureRegistered) {
            minecraft.getTextureManager().release(PREVIEW_TEXTURE);
            textureRegistered = false;
        }
    }
}
