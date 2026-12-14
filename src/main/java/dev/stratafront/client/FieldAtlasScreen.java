package dev.stratafront.client;

import static dev.stratafront.client.FieldAtlas.label;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainEngine;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Read-only, session-bound map. Forecasts and client observations never share a frame. */
public final class FieldAtlasScreen extends Screen {
    private static final Identifier MAP = Stratafront.id("field_atlas");
    private static final int PAPER = 0xfff0ecdd, MUTE = 0xffb7c8bb, SUN = 0xffffce72;
    private static final int INK = 0xff112428, TINT = 0xd8122428, EDGE = 0xff59746a;
    private static final int LEFT = 6, TOP = 28, BOTTOM = 45;

    private final FieldAtlas.Session session;
    private final AtomicLong revision = new AtomicLong();
    private final ForkJoinPool workers = new ForkJoinPool(2);
    private FieldAtlasView.Source source;
    private FieldAtlasView view;
    private TerrainEngine engine;
    private AtlasRaster.Raster raster;
    private CompletableFuture<AtlasRaster.Raster> pending;
    private long scheduled = -1, startAt;
    private boolean closed, failed, dragging;
    private double dragX, dragY;
    private Button biomes, heightLayer, blocks, lineButton, pathButton;
    private Button viaButton, removeViaButton, profileButton;
    private FieldPathSearch path;
    private FieldRouteProfile selectedProfile;
    // The previous chart still owns viewport input until a map frame replaces it.
    private boolean profileInLastFrame;
    private RoutePause routePause;

    record RoutePause(String message, BlockPos origin, int distance) {
        boolean appliesTo(BlockPos position, int renderDistance) {
            return origin.equals(position) && distance == renderDistance;
        }
    }
    private FieldLine.Point lineC;
    private boolean choosingVia;
    private boolean pathMode;
    private boolean drawingLine;
    private FieldLine.Point lineA, lineB;
    private String notice;
    private FieldBlocks snapshot;
    private boolean showingBlocks;
    private int refreshIn;

    FieldAtlasScreen(FieldAtlas.Session session, FieldAtlasView.Source source) {
        super(label("forecast"));
        this.session = session;
        this.source = source;
    }

    @Override
    protected void init() {
        int w = Math.max(1, width - LEFT * 2);
        int h = Math.max(1, height - TOP - BOTTOM);
        var player = session.player();
        view = view == null ? FieldAtlasView.around(player.getBlockX(), player.getBlockZ(), w, h) : view.resize(w, h);
        dragging = false;
        clearLine();

        int right = width - LEFT;
        addButton(right - 18, 18, Component.literal("×"), "close", this::onClose);
        int padding = width < 400 ? 8 : 14;
        int home = right - 22 - font.width(label("center")) - padding;
        addButton(home, right - 22 - home, label("center"), "center_help",
            () -> { clearLine(); change(view.center(player.getBlockX(), player.getBlockZ())); });
        int blockWidth = font.width(label("blocks")) + padding;
        int heightWidth = font.width(label("height")) + padding;
        int biomeWidth = font.width(label("biomes")) + padding;
        blocks = addButton(home - blockWidth - 5, blockWidth, label("blocks"), "blocks_help", this::showBlocks);
        heightLayer = addButton(blocks.getX() - heightWidth - 2, heightWidth, label("height"), "height_help",
            () -> showForecast(AtlasRaster.Layer.HEIGHT));
        biomes = addButton(heightLayer.getX() - biomeWidth - 2, biomeWidth, label("biomes"), "biomes_help",
            () -> showForecast(AtlasRaster.Layer.BIOMES));
        int size = Math.max(font.width(label("line")), font.width(label("reset"))) + padding;
        lineButton = addButton(biomes.getX() - size - 5, size, label("line"), "line_help", this::toggleLine);
        int pathSize = font.width(label("path")) + padding;
        pathButton = addButton(lineButton.getX() - pathSize - 2, pathSize, label("path"), "path_help", this::startPath);
        int viaWidth = Math.max(font.width(label("via_replace")),
            Math.max(font.width(label("via")), font.width(label("via_cancel")))) + padding;
        viaButton = addButton(right - viaWidth, viaWidth, label("via"), "via_help", this::toggleVia);
        removeViaButton = addButton(0, font.width(label("via_remove")) + padding,
            label("via_remove"), "via_remove_help", () -> changeVia(null));
        removeViaButton.setX(viaButton.getX() - removeViaButton.getWidth() - 3);
        for (var button : new Button[]{viaButton, removeViaButton}) {
            button.setY(height - 16);
            button.setHeight(15);
        }
        int profileWidth = Math.max(font.width(label("profile_open")), font.width(label("profile_map"))) + padding;
        profileButton = addRenderableWidget(Button.builder(label("profile_open"), ignored -> toggleProfile())
            .bounds(right - profileWidth, TOP + h + 14, profileWidth, 13)
            .tooltip(Tooltip.create(label("profile_help")))
            .createNarration(defaultMessage -> {
                var message = defaultMessage.get();
                var profile = activeProfile();
                return profile == null ? message : message.append(". ").append(profileNarration(profile));
            }).build());
        updateViaButtons();
        updateProfileButton();
        updateLayers();
        request(0);
    }

    private Button addButton(int x, int w, Component title, String hint, Runnable action) {
        return addRenderableWidget(Button.builder(title, ignored -> action.run())
            .bounds(x, 5, w, 18).tooltip(Tooltip.create(label(hint))).build());
    }

    private void updateLayers() {
        biomes.active = showingBlocks || view.layer() != AtlasRaster.Layer.BIOMES;
        heightLayer.active = showingBlocks || view.layer() != AtlasRaster.Layer.HEIGHT;
        blocks.active = !showingBlocks;
        lineButton.visible = showingBlocks;
        lineButton.active = showingBlocks;
        pathButton.visible = showingBlocks;
        pathButton.active = showingBlocks && !drawingLine;
    }

    private void showBlocks() {
        if (closed || showingBlocks) return;
        showingBlocks = true;
        clearMap();
        // Keep the focus (even if it is far away), but make nearby individual blocks legible.
        view = new FieldAtlasView(view.x(), view.z(), Math.min(view.span(), 160),
            view.width(), view.height(), view.layer());
        updateLayers();
        request(0);
    }

    private void showForecast(AtlasRaster.Layer layer) {
        if (!showingBlocks) {
            change(view.layer(layer));
            return;
        }
        showingBlocks = false;
        clearLine();
        clearMap();
        view = view.layer(layer);
        updateLayers();
        request(0);
    }

    void unloaded(int cx, int cz) {
        if (snapshot == null || !snapshot.near(cx, cz)) return;
        if (currentPath() != null && path.usesChunk(cx, cz)) pauseRoute("path_chunk_unloaded");
        discardMap();
    }

    void loaded(int cx, int cz) {
        // Loading can invalidate the observation, but it is not evidence of an unload.
        if (pathMode && snapshot != null && snapshot.near(cx, cz)) discardMap();
    }

    public void markFieldChange(BlockPos pos, boolean removed) {
        if (path == null) return;
        boolean verifiedRemoval = removed && currentPath() != null;
        if (path.mark(pos.getX(), pos.getY(), pos.getZ(), verifiedRemoval)) pauseRoute("path_support_changed");
    }

    private void pauseRoute(String message) {
        routePause = new RoutePause(message, session.player().blockPosition().immutable(),
            minecraft.options.getEffectiveRenderDistance());
    }

    private boolean hasCurrentRoutePause() {
        return routePause != null && routePause.appliesTo(session.player().blockPosition(),
            minecraft.options.getEffectiveRenderDistance());
    }

    private String pendingPathMessage() {
        return hasCurrentRoutePause() ? routePause.message() : "path_wait";
    }

    private void cancelPath() {
        selectedProfile = null;
        if (path != null) path.cancel();
        path = null;
    }

    private void clearMap() {
        routePause = null;
        discardMap();
    }

    private void discardMap() {
        cancelPath();
        if (raster != null || snapshot != null) minecraft.getTextureManager().release(MAP);
        raster = null;
        snapshot = null;
    }

    private void change(FieldAtlasView next) {
        if (closed || (next.equals(view) && !failed)) return;
        view = next;
        updateLayers();
        request(view.canRecolor(raster) ? 0 : 90_000_000L);
    }

    private void request(long delay) {
        revision.incrementAndGet();
        if (showingBlocks) clearMap();
        startAt = System.nanoTime() + delay;
        failed = false;
    }

    @Override
    public void tick() {
        if (closed) return;
        if (!session.valid(minecraft)) {
            onClose();
            return;
        }
        long current = revision.get();
        if (pending != null && pending.isDone()) {
            try {
                AtlasRaster.Raster next = pending.join();
                if (scheduled == current && next != null && next.view().equals(view.sampleView())) install(next);
            } catch (CompletionException error) {
                if (scheduled == current) failed = true;
            }
            pending = null;
        }
        if (showingBlocks) {
            readBlocks();
            return;
        }
        if (pending != null || scheduled == current || dragging || System.nanoTime() < startAt) return;
        if (engine == null) engine = source.engine();
        scheduled = current;
        TerrainEngine terrain = engine;
        AtomicLong token = revision;
        AtlasRaster.View target = view.sampleView();
        AtlasRaster.Raster reuse = view.canRecolor(raster) ? raster : null;
        // Only immutable forecast inputs and a cancellation token reach the sampler.
        // One outstanding job; the local pool also bounds AtlasRaster's parallel rows.
        pending = CompletableFuture.supplyAsync(() -> {
            if (token.get() != current) return null;
            if (reuse != null) return AtlasRaster.recolor(reuse, terrain, target.layer());
            return AtlasRaster.render(terrain, target, () -> token.get() != current);
        }, workers);
    }

    private void readBlocks() {
        var player = session.player();
        int x = player.getBlockX(), z = player.getBlockZ();
        int distance = minecraft.options.getEffectiveRenderDistance();
        if (path != null && (path.stale(x, player.getBlockY(), z)
                || snapshot == null || !snapshot.current(view, x, z, distance))) cancelPath();
        if (pathMode && lineB != null && path == null) {
            path = new FieldPathSearch(view, lineA, lineB, x, player.getBlockY(), z);
            if (lineC != null) path.via(lineC);
            refreshIn = 0;
        }
        if (routePause != null && !hasCurrentRoutePause()) routePause = null;
        if (path != null) path.poll();
        if (snapshot == null || !snapshot.current(view, x, z, distance) || --refreshIn <= 0) {
            refreshIn = 10;
            var cache = session.level().getChunkSource();
            var next = new FieldBlocks(view, x, z, distance,
                (cx, cz) -> FieldBlockReader.find(cache, cx, cz), pathMode ? null : lineA, pathMode ? null : lineB,
                path == null ? null : probe -> path.refresh(probe, workers));
            if (!next.sameAs(snapshot)) upload(view.sampleView(), next.pixels());
            snapshot = next;
        }
        if (path != null && path.result() != null) routePause = null;
    }

    private void install(AtlasRaster.Raster next) {
        upload(next.view(), next.pixels());
        raster = next;
    }

    private void upload(AtlasRaster.View grid, int[] colors) {
        int w = grid.width(), h = grid.height();
        NativeImage pixels = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) pixels.setPixel(x, y, colors[y * w + x]);
        }
        minecraft.getTextureManager().register(MAP, new DynamicTexture(() -> "StrataFront field atlas", pixels));
    }

    private boolean inside(double x, double y) {
        return x >= LEFT && x < LEFT + view.width() && y >= TOP && y < TOP + view.height();
    }

    private void startPath() {
        if (!showingBlocks || drawingLine) return;
        pathMode = true;
        toggleLine();
    }

    private void toggleLine() {
        if (drawingLine) {
            clearLine();
            return;
        }
        dragging = false;
        drawingLine = true;
        lineButton.setMessage(label("reset"));
        lineButton.setTooltip(Tooltip.create(label(pathMode ? "path_reset" : "reset_help")));
        pathButton.active = false;
    }

    private void clearLine() {
        routePause = null;
        cancelPath();
        pathMode = false;
        drawingLine = false;
        if (pathButton != null) pathButton.active = showingBlocks;
        lineA = null;
        lineB = null;
        lineC = null;
        choosingVia = false;
        updateViaButtons();
        notice = null;
        refreshIn = 0;
        if (lineButton != null) {
            lineButton.setMessage(label("line"));
            lineButton.setTooltip(Tooltip.create(label("line_help")));
        }
    }

    private void updateViaButtons() {
        if (viaButton == null) return;
        viaButton.visible = viaButton.active = pathMode && lineB != null;
        removeViaButton.visible = removeViaButton.active = viaButton.visible && lineC != null;
        viaButton.setMessage(label(choosingVia ? "via_cancel" : lineC == null ? "via" : "via_replace"));
        viaButton.setTooltip(Tooltip.create(label(choosingVia ? "via_cancel_help" : "via_help")));
    }

    private void toggleVia() {
        if (!pathMode || lineB == null) return;
        choosingVia = !choosingVia;
        selectedProfile = null;
        routePause = null;
        notice = null;
        updateViaButtons();
    }

    private void changeVia(FieldLine.Point point) {
        if (!pathMode || lineB == null) return;
        lineC = point;
        routePause = null;
        if (path != null) path.via(point);
        choosingVia = false;
        notice = null;
        refreshIn = 0;
        updateViaButtons();
    }

    private void selectVia(int x, int y) {
        if (!choosingVia) toggleVia();
        var hit = snapshot == null ? null : snapshot.pick(view, x, y);
        if (hit == null || path == null || hit.top() == null) {
            notice = "via_unknown";
            return;
        }
        var point = new FieldLine.Point(hit.x(), hit.z());
        if (point.equals(lineA) || point.equals(lineB)) notice = "via_same";
        else if (!path.contains(point)) notice = "via_outside";
        else changeVia(point);
    }

    private void selectPoint(int x, int y, boolean shift) {
        if (x >= 4 && x < 21 && y >= 4 && y < 21) return; // compass
        if (x < 95 && y >= view.height() - 20) return; // scale
        boolean replacingPath = pathMode && lineB != null;
        if (replacingPath && (choosingVia || shift)) {
            selectVia(x, y);
            return;
        }
        var hit = snapshot == null ? null : snapshot.pick(view, x, y);
        if (hit == null || hit.top() == null) {
            if (!replacingPath) notice = "line_missing";
            return;
        }
        if (replacingPath) {
            routePause = null;
            cancelPath();
            lineA = lineB = lineC = null;
            updateViaButtons();
        }
        var point = new FieldLine.Point(hit.x(), hit.z());
        if (lineA == null || lineB != null) {
            lineA = point;
            lineB = null;
        } else if (lineA.equals(point)) {
            notice = "line_same";
            return;
        } else if (pathMode && (Math.abs(lineA.x() - point.x()) > FieldPath.RANGE
                || Math.abs(lineA.z() - point.z()) > FieldPath.RANGE)) {
            notice = "path_far";
            return;
        } else {
            lineB = point;
            updateViaButtons();
        }
        routePause = null;
        notice = null;
        // Never show a stale verdict for a different pair, even within a single frame.
        refreshIn = 0;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (pathMode && lineB != null && event.key() == InputConstants.KEY_C && event.modifiers() == 0) {
            toggleVia();
            return true;
        }
        if (drawingLine && event.key() == InputConstants.KEY_ESCAPE) {
            if (choosingVia) toggleVia();
            else clearLine();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (profileInLastFrame && inside(e.x(), e.y())) return true;
        if (e.button() != InputConstants.MOUSE_BUTTON_LEFT || !inside(e.x(), e.y()))
            return super.mouseClicked(e, doubleClick);
        if (drawingLine) {
            selectPoint((int) e.x() - LEFT, (int) e.y() - TOP, (e.modifiers() & InputConstants.MOD_SHIFT) != 0);
            return true;
        }
        dragging = true;
        dragX = e.x();
        dragY = e.y();
        return true;
    }

    private void move(double x, double y) {
        change(view.drag(x - dragX, y - dragY));
        dragX = x;
        dragY = y;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (profileInLastFrame) return true;
        if (!dragging || e.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseDragged(e, dx, dy);
        move(e.x(), e.y());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (profileInLastFrame && inside(e.x(), e.y())) return true;
        if (!dragging || e.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseReleased(e);
        move(e.x(), e.y());
        dragging = false;
        startAt = 0;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if ((drawingLine || profileInLastFrame) && inside(x, y)) return true;
        if (dragging || scrollY == 0 || !inside(x, y)) return super.mouseScrolled(x, y, scrollX, scrollY);
        change(view.zoom(x - LEFT, y - TOP, scrollY));
        return true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, INK);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        if (closed || !session.valid(minecraft)) {
            g.fill(0, 0, width, height, INK);
            return;
        }
        int right = LEFT + view.width(), bottom = TOP + view.height();
        g.fill(LEFT - 1, TOP - 1, right + 1, bottom + 1, EDGE);
        g.fill(LEFT, TOP, right, bottom, 0xff253b3a);
        g.enableScissor(LEFT, TOP, right, bottom);
        var player = session.player();
        updateProfileButton();
        var profile = selectedProfile;
        if (profile != null) {
            drawRouteProfile(g, profile, right, bottom);
            dragging = false;
        } else {
            // Keep only the georeferenced overlap during a drag/zoom. Never label an old texel
            // as a new hit, or render an old session, layer or displaced center as current.
            if (showingBlocks) {
                if (snapshot != null) {
                    var grid = view.sampleView();
                    g.blit(RenderPipelines.GUI_TEXTURED, MAP, LEFT, TOP, 0, 0, view.width(), view.height(),
                        grid.width(), grid.height(), grid.width(), grid.height());
                    drawObservedLandmarks(g, snapshot);
                }
            } else if (raster != null && view.layer() == raster.view().layer()) drawForecast(g);
            int x = LEFT + view.mapX(player.getBlockX()), z = TOP + view.mapZ(player.getBlockZ());
            if (inside(x, z)) drawPlayer(g, x, z);
            if (drawingLine && lineA != null) {
                if (pathMode) drawPath(g);
                else drawLine(g);
            }
            drawCompassAndScale(g, bottom);
        }
        g.disableScissor();

        int space = (showingBlocks ? pathButton : biomes).getX() - LEFT - 6;
        Component heading = showingBlocks ? label("top") : title;
        if (font.width(heading) > space) heading = label(showingBlocks ? "observed" : "prediction");
        if (font.width(heading) > space && showingBlocks) heading = label("blocks");
        if (font.width(heading) <= space) text(g, heading, LEFT + 2, 10, space, PAPER);
        if (pathMode) describePath(g, bottom, profile);
        else if (drawingLine) describeLine(g, bottom);
        else if (showingBlocks) describeBlock(g, mx, my, right, bottom);
        else describeForecast(g, mx, my, right, bottom);
        g.fill(LEFT, bottom + 28, right, bottom + 29, EDGE);
        int playerRight = removeViaButton.visible ? removeViaButton.getX() : viaButton.visible ? viaButton.getX() : right;
        text(g, label("player", player.getBlockX(), player.getBlockY(), player.getBlockZ()),
            LEFT + 2, bottom + 33, playerRight - LEFT - 4, SUN);
        super.extractRenderState(g, mx, my, delta);
        profileInLastFrame = profile != null;
    }

    private FieldPath.Result currentPath() {
        if (path == null || snapshot == null) return null;
        var player = session.player();
        if (!snapshot.current(view, player.getBlockX(), player.getBlockZ(),
                minecraft.options.getEffectiveRenderDistance())) return null;
        return path.stale(player.getBlockX(), player.getBlockY(), player.getBlockZ()) ? null : path.result();
    }

    private boolean profileFits() {
        return view != null && FieldRouteProfile.fits(view.width(), view.height());
    }

    private FieldPath.Result profileCandidate() {
        if (closed || !session.valid(minecraft) || !showingBlocks || !pathMode || !drawingLine
                || choosingVia || notice != null || !profileFits()) return null;
        var route = currentPath();
        return route != null && route.status() == FieldPath.Status.FOUND ? route : null;
    }

    private FieldRouteProfile activeProfile() {
        return selectedProfile != null && selectedProfile.current(profileCandidate()) ? selectedProfile : null;
    }

    private void updateProfileButton() {
        var current = profileCandidate();
        if (selectedProfile != null && !selectedProfile.current(current)) selectedProfile = null;
        profileButton.visible = showingBlocks && pathMode && profileFits();
        profileButton.active = profileButton.visible && current != null;
        var title = label(selectedProfile == null ? "profile_open" : "profile_map");
        if (!profileButton.getMessage().equals(title)) profileButton.setMessage(title);
    }

    private void toggleProfile() {
        var current = profileCandidate();
        boolean open = selectedProfile != null && selectedProfile.current(current);
        selectedProfile = current == null || open ? null
            : FieldRouteProfile.capture(current, lineC, path::floor);
        updateProfileButton();
    }

    private Component profileNarration(FieldRouteProfile profile) {
        return profile.hasVia()
            ? label("profile_narration_via", profile.startY(), profile.viaY(), profile.finishY(), profile.minY(), profile.maxY())
            : label("profile_narration", profile.startY(), profile.finishY(), profile.minY(), profile.maxY());
    }

    private void drawRouteProfile(GuiGraphicsExtractor g, FieldRouteProfile profile, int right, int bottom) {
        int textWidth = right - LEFT - 20;
        text(g, label("profile_title"), LEFT + 10, TOP + 10, textWidth, PAPER);
        text(g, label("profile_metrics", Math.round(profile.distance() * 10) / 10.0,
                profile.totalAscent(), profile.totalDescent(), profile.maxGradePercent()),
            LEFT + 10, TOP + 23, textWidth, MUTE);
        int third = textWidth / 3;
        g.text(font, "A  Y " + profile.startY(), LEFT + 10, TOP + 36, PAPER, false);
        if (profile.hasVia())
            g.text(font, "C  Y " + profile.viaY(), LEFT + 10 + third, TOP + 36, PAPER, false);
        g.text(font, "B  Y " + profile.finishY(), LEFT + 10 + 2 * third, TOP + 36, PAPER, false);

        int left = LEFT + 36, edge = right - 16, top = TOP + 52, base = bottom - 27;
        g.fill(left, top, edge + 1, top + 1, EDGE);
        g.fill(left, base, edge + 1, base + 1, EDGE);
        String high = Integer.toString(profile.maxY()), low = Integer.toString(profile.minY());
        g.text(font, high, left - font.width(high) - 5, profile.y(profile.maxY(), top, base) - 4, MUTE, false);
        if (profile.minY() != profile.maxY())
            g.text(font, low, left - font.width(low) - 5, base - 4, MUTE, false);

        // Draw every verified support; even steps sharing one display X retain their extrema.
        var points = profile.samples();
        int x = left, y = profile.y(points.getFirst().y(), top, base);
        for (int i = 1; i < points.size(); i++) {
            var point = points.get(i);
            int nextX = profile.x(point, left, edge), nextY = profile.y(point.y(), top, base);
            g.fill(x, y, nextX + 1, y + 1, PAPER);
            g.fill(nextX, Math.min(y, nextY), nextX + 1, Math.max(y, nextY) + 1, PAPER);
            x = nextX;
            y = nextY;
        }
        routeProfilePin(g, profile, 0, "A", left, edge, top, base, 5);
        routeProfilePin(g, profile, points.size() - 1, "B", left, edge, top, base, 5);
        if (profile.hasVia()) routeProfilePin(g, profile, profile.viaIndex(), "C", left, edge, top, base, 15);
    }

    private void routeProfilePin(GuiGraphicsExtractor g, FieldRouteProfile profile, int i, String title,
                                 int left, int edge, int top, int base, int labelGap) {
        var point = profile.samples().get(i);
        int x = profile.x(point, left, edge), y = profile.y(point.y(), top, base);
        g.fill(x, base + 1, x + 1, base + labelGap - 1, EDGE);
        g.fill(x - 1, y - 1, x + 2, y + 2, SUN);
        g.text(font, title, x - font.width(title) / 2, base + labelGap, PAPER, false);
    }

    private void describePath(GuiGraphicsExtractor g, int bottom, FieldRouteProfile profile) {
        var route = currentPath();
        Component status = notice != null ? label(notice)
            : choosingVia ? label("via_pick")
            : lineA == null ? label("path_start") : lineB == null ? label("line_end", lineA.x(), lineA.z())
            : route == null ? label(pendingPathMessage())
            : switch (route.status()) {
                case TOO_FAR -> label("path_far");
                case NONE -> label("path_none");
                case VIA_BLOCKED -> label("via_blocked");
                case FIRST_GAP -> label("via_first");
                case SECOND_GAP -> label("via_second");
                case LIMITED -> label("path_limit");
                case FOUND -> label(lineC == null ? "path_found" : "via_found",
                    Math.round(route.distance() * 10) / 10.0, route.jumps(), route.descents());
            };
        text(g, status, LEFT + 2, bottom + 5, width - 16, notice != null ? SUN : PAPER);
        boolean jump = route != null && route.status() == FieldPath.Status.FOUND && route.jumps() > 0;
        int hintWidth = profileButton.visible ? profileButton.getX() - LEFT - 6 : width - 16;
        Component hint = profile != null ? label("profile_legend", profile.hasVia() ? "A / C / B" : "A / B")
            : label(choosingVia ? "via_bound" : jump ? "path_jump" : "path_hint");
        text(g, hint, LEFT + 2, bottom + 16, hintWidth, MUTE);
    }

    private void drawPath(GuiGraphicsExtractor g) {
        var route = currentPath();
        if (route != null && route.status() == FieldPath.Status.FOUND && notice == null) {
            var steps = route.steps();
            for (int pass = 0; pass <= 1; pass++) {
                int r = pass == 0 ? 2 : 1;
                for (int i = 1; i < steps.size(); i++) {
                    var p = steps.get(i - 1);
                    var q = steps.get(i);
                    int x0 = LEFT + view.mapX(p.x()), y0 = TOP + view.mapZ(p.z());
                    int dx = LEFT + view.mapX(q.x()) - x0, dy = TOP + view.mapZ(q.z()) - y0;
                    int n = Math.max(1, Math.max(Math.abs(dx), Math.abs(dy)));
                    int color = pass == 0 ? INK : path.floor(q) > path.floor(p) ? SUN : 0xffb3f6ea;
                    for (int j = 0; j <= n; j++) {
                        int x = x0 + (int) Math.round((double) j * dx / n);
                        int y = y0 + (int) Math.round((double) j * dy / n);
                        g.fill(x - r, y - r, x + r + 1, y + r + 1, color);
                    }
                }
            }
        }
        if (lineB != null) pin(g, LEFT + view.mapX(lineB.x()), TOP + view.mapZ(lineB.z()), "B");
        if (lineC != null) pin(g, LEFT + view.mapX(lineC.x()), TOP + view.mapZ(lineC.z()), "C");
        pin(g, LEFT + view.mapX(lineA.x()), TOP + view.mapZ(lineA.z()), "A");
    }

    private FieldLine currentLine() {
        return snapshot != null && lineB != null && refreshIn > 0 ? snapshot.line() : null;
    }

    private Component summary(FieldLine line) {
        if (line.flat()) return label("line_clear");
        var flags = new java.util.ArrayList<String>();
        if (line.unknown()) flags.add(label("line_unsure").getString());
        if (line.water()) flags.add(label("line_water").getString());
        if (line.fluid()) flags.add(label("line_fluid").getString());
        if (line.rise() > 0) flags.add("↑" + line.rise());
        if (line.drop() > 0) flags.add("↓" + line.drop());
        if (line.side() > 0) flags.add("↔" + line.side());
        return Component.literal(String.join(" · ", flags));
    }

    private void describeLine(GuiGraphicsExtractor g, int bottom) {
        var line = currentLine();
        Component status = notice != null ? label(notice)
            : lineA == null ? label("line_start") : lineB == null ? label("line_end", lineA.x(), lineA.z())
            : line == null ? label("line_unsure") : summary(line);
        text(g, status, LEFT + 2, bottom + 5, width - 16, notice != null ? SUN : PAPER);
        Component hint = line == null ? label("line_hint")
            : label("line_result", Math.round(line.length() * 10) / 10.0);
        text(g, hint, LEFT + 2, bottom + 16, width - 16, MUTE);
    }

    private void drawLine(GuiGraphicsExtractor g) {
        int ax = LEFT + view.mapX(lineA.x()), az = TOP + view.mapZ(lineA.z());
        if (lineB != null) {
            int bx = LEFT + view.mapX(lineB.x()), bz = TOP + view.mapZ(lineB.z());
            int n = Math.max(1, Math.max(Math.abs(bx - ax), Math.abs(bz - az)));
            var line = currentLine();
            for (int pass = 0; pass <= 1; pass++) {
                for (int i = 0; i <= n; i++) {
                    double t = (double) i / n;
                    int x = (int) Math.round(ax + t * (bx - ax)), y = (int) Math.round(az + t * (bz - az));
                    var mark = line == null ? FieldLine.Mark.UNKNOWN : line.between((i - .5) / n, (i + .5) / n);
                    if (mark == FieldLine.Mark.UNKNOWN && i % 9 >= 4) continue;
                    if (pass == 0) g.fill(x - 2, y - 2, x + 3, y + 3, INK);
                    else {
                        int color = switch (mark) {
                            case UNKNOWN -> 0xffc7c8c0;
                            case WATER -> 0xff78e1ff;
                            case FLUID, EDGE -> 0xffff745b;
                            case STEP -> SUN;
                            case LEVEL -> PAPER;
                        };
                        g.fill(x - 1, y - 1, x + 2, y + 2, color);
                    }
                }
            }
            pin(g, bx, bz, "B");
        }
        pin(g, ax, az, "A");
    }

    private void pin(GuiGraphicsExtractor g, int x, int y, String name) {
        g.fill(x - 2, y - 2, x + 3, y + 3, INK);
        g.fill(x - 1, y - 1, x + 2, y + 2, SUN);
        int px = Math.clamp(x, LEFT + 6, LEFT + Math.max(6, view.width() - 6));
        boolean below = y < TOP + 16 || (name.equals("B") && y + 16 < TOP + view.height()
            && Math.abs(LEFT + view.mapX(lineA.x()) - x) < 14 && Math.abs(TOP + view.mapZ(lineA.z()) - y) < 14);
        if (name.equals("C") && y + 16 < TOP + view.height()
                && (nearPin(x, y, lineA) || nearPin(x, y, lineB))) below = true;
        int py = below ? y + 10 : y - 10;
        g.fill(px - 6, py - 6, px + 6, py + 6, INK);
        g.text(font, name, px - 3, py - 4, SUN, false);
    }

    private boolean nearPin(int x, int y, FieldLine.Point p) {
        return p != null && Math.abs(LEFT + view.mapX(p.x()) - x) < 14 && Math.abs(TOP + view.mapZ(p.z()) - y) < 14;
    }

    private void describeBlock(GuiGraphicsExtractor g, int mx, int my, int right, int bottom) {
        var hit = snapshot == null ? null : snapshot.pick(view, mx - LEFT, my - TOP);
        var top = hit == null ? null : hit.top();
        String pos = hit == null ? "" : "X " + hit.x() + "   Z " + hit.z();
        int posX = right - font.width(pos) - 2;
        g.text(font, pos, posX, bottom + 5, MUTE, false);
        Component name = top != null ? Component.translatable(top.translation())
            : label(hit != null || snapshot == null || snapshot.empty() ? "unknown" : "inspect");
        text(g, name, LEFT + 2, bottom + 5, posX - LEFT - 8, PAPER);
        Component detail = top == null
            ? (snapshot != null && !snapshot.observedLandmarks().isEmpty()
                ? label("landmarks_observed", snapshot.observedLandmarks().size())
                : label("coverage"))
            : label("top_y", top.y());
        text(g, detail, LEFT + 2, bottom + 16, width - 16, MUTE);
    }

    private void drawObservedLandmarks(GuiGraphicsExtractor g, FieldBlocks blocks) {
        var marks = blocks.observedLandmarks();
        for (int i = 0; i < marks.size(); i++) {
            var mark = marks.get(i);
            int mx = LEFT + view.mapX(mark.x());
            int mz = TOP + view.mapZ(mark.z());
            if (!inside(mx, mz)) continue;
            g.fill(mx - 3, mz - 3, mx + 4, mz + 4, INK);
            g.fill(mx - 2, mz - 2, mx + 3, mz + 3, SUN);
            g.fill(mx, mz, mx + 1, mz + 1, PAPER);
        }
    }

    private void describeForecast(GuiGraphicsExtractor g, int mx, int my, int right, int bottom) {
        var hit = view.pick(raster, mx - LEFT, my - TOP);
        boolean ready = raster != null && view.sampleView().equals(raster.view());
        if (failed || !ready || hit == null) {
            text(g, label(failed ? "error" : !ready ? "drawing" : "hint"),
                LEFT + 2, bottom + 5, width - 16, failed ? 0xffffaf8c : PAPER);
            text(g, label("limits"), LEFT + 2, bottom + 16, width - 16, MUTE);
        } else {
            var c = hit.cell();
            int y = bottom + 5;
            String pos = "X " + hit.blockX() + "   Z " + hit.blockZ();
            int posX = right - font.width(pos) - 2;
            g.text(font, pos, posX, y, MUTE, false);
            text(g, Component.translatable(hit.biome().translationKey()), LEFT + 2, y, posX - LEFT - 8, PAPER);
            Component ground = label("ground", c.height());
            if (c.waterLevel() > c.height()) ground = ground.copy().append("    ").append(label("water", c.waterLevel()));
            text(g, ground, LEFT + 2, y + 11, width - 16, MUTE);
        }
    }

    private void drawForecast(GuiGraphicsExtractor g) {
        var old = raster.view();
        double scale = view.width() / view.span();
        int w = Math.max(1, (int) Math.round(old.span() * scale));
        int h = Math.max(1, (int) Math.round(w * old.height() / (double) old.width()));
        int x = LEFT + view.mapX(old.x()) - w / 2;
        int y = TOP + view.mapZ(old.z()) - h / 2;
        if (view.sampleView().equals(old)) {
            x = LEFT;
            y = TOP;
            w = view.width();
            h = view.height();
        }
        g.blit(RenderPipelines.GUI_TEXTURED, MAP, x, y, 0, 0, w, h, old.width(), old.height(), old.width(), old.height());
    }

    private void drawPlayer(GuiGraphicsExtractor g, int x, int z) {
        for (int dy = -6; dy <= 6; dy++) {
            int r = 6 - Math.abs(dy);
            g.fill(x - r, z + dy, x + r + 1, z + dy + 1, INK);
            if (r > 1) g.fill(x - r + 2, z + dy, x + r - 1, z + dy + 1, SUN);
        }
        g.fill(x - 1, z - 1, x + 2, z + 2, INK);
    }

    private void drawCompassAndScale(GuiGraphicsExtractor g, int bottom) {
        g.fill(LEFT + 4, TOP + 4, LEFT + 21, TOP + 21, TINT);
        g.text(font, "N", LEFT + 10, TOP + 9, PAPER, false);
        int blocks = Integer.highestOneBit(Math.max(1, (int) (view.span() / view.width() * 76)));
        int pixels = Math.max(1, (int) Math.round(blocks * view.width() / view.span()));
        String legend = label("scale", blocks).getString();
        int x = LEFT + 9, y = bottom - 9;
        g.fill(x - 5, y - 10, x + Math.max(pixels, font.width(legend)) + 5, y + 6, TINT);
        g.text(font, legend, x, y - 9, PAPER, false);
        g.fill(x, y + 1, x + pixels, y + 2, PAPER);
        g.fill(x, y - 1, x + 1, y + 2, PAPER);
        g.fill(x + pixels - 1, y - 1, x + pixels, y + 2, PAPER);
    }

    private void text(GuiGraphicsExtractor g, Component text, int x, int y, int w, int color) {
        g.text(font, font.plainSubstrByWidth(text.getString(), Math.max(0, w)), x, y, color, false);
    }

    @Override
    public void removed() {
        closed = true;
        revision.incrementAndGet();
        workers.shutdownNow();
        clearLine();
        clearMap();
        source = null;
        engine = null;
        pending = null;
    }
}
