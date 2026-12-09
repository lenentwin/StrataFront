package dev.stratafront.client;

import dev.stratafront.Stratafront;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Welcome & recommended-companion-mods check shown on first TitleScreen launch.
 * Checks whether Voxy/Distant Horizons, Chunky, C2ME, WarpGen, ScalableLux, and Lithium
 * are installed, displays their official icons with direct Modrinth/download links,
 * and can always be ignored for the current session or permanently dismissed.
 */
public final class StrataWelcomeScreen extends Screen {
    private static final int PAPER = 0xffe6e2d4;
    private static final int MUTE = 0xffb0bcb2;
    private static final int ACCENT = 0xffaecb98;
    private static final int WARN = 0xfff5cb7a;
    private static final int EDGE = 0xff536c68;
    private static final int OK_EDGE = 0xff469e6a;
    private static final int PANEL_BG = 0xe8162326;
    private static final int CARD_BG = 0xd8202f33;
    private static final int CARD_OK_BG = 0xd81b3329;
    private static final int HEADER_BG = 0xe81c2b2f;

    private static final Identifier STRATA_ICON = Stratafront.id("icon.png");

    private record ModSlot(
        String title,
        String descKey,
        String[] modIds,
        Identifier primaryIcon,
        Identifier secondaryIcon,
        String primaryLabel,
        String primaryUrl,
        String secondaryLabel,
        String secondaryUrl
    ) {
        boolean isInstalled() {
            FabricLoader loader = FabricLoader.getInstance();
            for (String id : modIds) {
                if (loader.isModLoaded(id)) return true;
            }
            return false;
        }
    }

    private static final List<ModSlot> SLOTS = List.of(
        new ModSlot(
            "Voxy / Distant Horizons",
            "stratafront_wgo.welcome.mod.lod",
            new String[]{"voxy", "distanthorizons"},
            Stratafront.id("textures/gui/mods/voxy.png"),
            Stratafront.id("textures/gui/mods/distanthorizons.png"),
            "Voxy", "https://modrinth.com/mod/voxy",
            "DH", "https://modrinth.com/mod/distanthorizons"
        ),
        new ModSlot(
            "Chunky",
            "stratafront_wgo.welcome.mod.chunky",
            new String[]{"chunky"},
            Stratafront.id("textures/gui/mods/chunky.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/chunky",
            null, null
        ),
        new ModSlot(
            "C2ME",
            "stratafront_wgo.welcome.mod.c2me",
            new String[]{"c2me"},
            Stratafront.id("textures/gui/mods/c2me.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/c2me-fabric",
            null, null
        ),
        new ModSlot(
            "WarpGen",
            "stratafront_wgo.welcome.mod.warpgen",
            new String[]{"warpgen"},
            Stratafront.id("textures/gui/mods/warpgen.png"),
            null,
            "Download", "https://t.me/tikiphonk",
            null, null
        ),
        new ModSlot(
            "ScalableLux",
            "stratafront_wgo.welcome.mod.scalablelux",
            new String[]{"scalablelux"},
            Stratafront.id("textures/gui/mods/scalablelux.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/scalablelux",
            null, null
        ),
        new ModSlot(
            "Lithium",
            "stratafront_wgo.welcome.mod.lithium",
            new String[]{"lithium"},
            Stratafront.id("textures/gui/mods/lithium.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/lithium",
            null, null
        )
    );

    private static boolean shownThisSession;

    private final Screen parent;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int cardW;
    private int cardH;
    private int gridStartY;

    public StrataWelcomeScreen(Screen parent) {
        super(Component.translatable("stratafront_wgo.welcome.title"));
        this.parent = parent;
    }

    public static boolean shouldShowOnTitleScreen() {
        if (shownThisSession) return false;
        shownThisSession = true;
        return !isPermanentlyDismissed();
    }

    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("stratafront-welcome.json");
    }

    private static boolean isPermanentlyDismissed() {
        Path file = configFile();
        if (!Files.exists(file)) return false;
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            return text.contains("\"dismissed\"") && text.contains("true");
        } catch (IOException ignored) {
            return false;
        }
    }

    private static void savePermanentlyDismissed() {
        Path file = configFile();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "{\n  \"dismissed\": true\n}\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            Stratafront.LOGGER.warn("Could not save stratafront-welcome.json: {}", e.getMessage());
        }
    }

    @Override
    protected void init() {
        panelW = Math.min(width - 20, 520);
        panelH = Math.min(height - 16, 304);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int pad = 12;
        int gapX = 8;
        int gapY = 7;
        cardW = (panelW - pad * 2 - gapX) / 2;
        int headerH = 62;
        int footerH = 38;
        gridStartY = panelY + headerH + 6;
        cardH = Math.max(48, (panelH - headerH - footerH - 12 - gapY * 2) / 3);

        for (int i = 0; i < SLOTS.size(); i++) {
            ModSlot slot = SLOTS.get(i);
            int col = i % 2;
            int row = i / 2;
            int cx = panelX + pad + col * (cardW + gapX);
            int cy = gridStartY + row * (cardH + gapY);

            int btnY = cy + cardH - 22;
            if (slot.secondaryUrl() != null) {
                int bw = 42;
                int bx2 = cx + cardW - bw - 6;
                int bx1 = bx2 - bw - 4;
                addRenderableWidget(Button.builder(Component.literal(slot.primaryLabel()),
                        ConfirmLinkScreen.confirmLink(this, URI.create(slot.primaryUrl())))
                    .bounds(bx1, btnY, bw, 16)
                    .tooltip(Tooltip.create(Component.literal(slot.primaryUrl())))
                    .build());
                addRenderableWidget(Button.builder(Component.literal(slot.secondaryLabel()),
                        ConfirmLinkScreen.confirmLink(this, URI.create(slot.secondaryUrl())))
                    .bounds(bx2, btnY, bw, 16)
                    .tooltip(Tooltip.create(Component.literal(slot.secondaryUrl())))
                    .build());
            } else {
                int bw = 64;
                int bx = cx + cardW - bw - 6;
                addRenderableWidget(Button.builder(Component.literal(slot.primaryLabel()),
                        ConfirmLinkScreen.confirmLink(this, URI.create(slot.primaryUrl())))
                    .bounds(bx, btnY, bw, 16)
                    .tooltip(Tooltip.create(Component.literal(slot.primaryUrl())))
                    .build());
            }
        }

        int btnW = Math.min(188, (panelW - 34) / 2);
        int footerY = panelY + panelH - 28;
        int totalBtnsW = btnW * 2 + 10;
        int leftBtnX = panelX + (panelW - totalBtnsW) / 2;

        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.ignore"),
                btn -> onClose())
            .bounds(leftBtnX, footerY, btnW, 20)
            .build());

        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.dont_show"),
                btn -> {
                    savePermanentlyDismissed();
                    onClose();
                })
            .bounds(leftBtnX + btnW + 10, footerY, btnW, 20)
            .build());
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.gui.setScreen(parent);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractPanorama(graphics, delta);
        extractBlurredBackground(graphics);
        graphics.fill(0, 0, width, height, 0x800e171a);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // Note: Screen.extractRenderStateWithTooltipAndSubtitles already invokes extractBackground() once per frame.

        // Main glass panel & crisp border
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, EDGE);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BG);

        // Header bar
        int headerH = 62;
        graphics.fill(panelX, panelY, panelX + panelW, panelY + headerH, HEADER_BG);
        graphics.fill(panelX, panelY + headerH, panelX + panelW, panelY + headerH + 1, EDGE);

        // StrataFront icon
        int iconX = panelX + 12;
        int iconY = panelY + 13;
        graphics.fill(iconX - 1, iconY - 1, iconX + 37, iconY + 37, EDGE);
        graphics.blit(RenderPipelines.GUI_TEXTURED, STRATA_ICON, iconX, iconY, 0f, 0f, 36, 36, 512, 512, 512, 512);

        // Count installed recommended slots
        int installedCount = 0;
        for (ModSlot slot : SLOTS) {
            if (slot.isInstalled()) installedCount++;
        }

        // Title + live count pill
        int textX = iconX + 46;
        graphics.text(font, getTitle(), textX, panelY + 11, PAPER, false);

        Component counter = Component.translatable(
            installedCount == SLOTS.size()
                ? "stratafront_wgo.welcome.all_installed"
                : "stratafront_wgo.welcome.progress",
            installedCount, SLOTS.size());
        int counterW = font.width(counter) + 10;
        int counterX = panelX + panelW - counterW - 12;
        int counterBg = installedCount == SLOTS.size() ? 0x553fa664 : 0x55d49b38;
        int counterColor = installedCount == SLOTS.size() ? ACCENT : WARN;
        graphics.fill(counterX, panelY + 9, counterX + counterW, panelY + 22, counterBg);
        graphics.text(font, counter, counterX + 5, panelY + 12, counterColor, false);

        // Subtitle (wrapped up to 2 clean lines)
        int maxSubW = panelW - (textX - panelX) - 14;
        var wrapped = font.split(Component.translatable("stratafront_wgo.welcome.subtitle"), maxSubW);
        int subY = panelY + 26;
        for (int i = 0; i < Math.min(2, wrapped.size()); i++) {
            graphics.text(font, wrapped.get(i), textX, subY + i * 11, MUTE, false);
        }

        // 2x3 mod cards with official icons & status badges
        int pad = 12;
        int gapX = 8;
        int gapY = 7;
        for (int i = 0; i < SLOTS.size(); i++) {
            ModSlot slot = SLOTS.get(i);
            boolean installed = slot.isInstalled();
            int col = i % 2;
            int row = i / 2;
            int cx = panelX + pad + col * (cardW + gapX);
            int cy = gridStartY + row * (cardH + gapY);

            graphics.fill(cx - 1, cy - 1, cx + cardW + 1, cy + cardH + 1, installed ? OK_EDGE : EDGE);
            graphics.fill(cx, cy, cx + cardW, cy + cardH, installed ? CARD_OK_BG : CARD_BG);

            // Mod icon(s)
            int ix = cx + 7;
            int iy = cy + (cardH - 28) / 2;
            if (slot.secondaryIcon() != null) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, slot.primaryIcon(), ix, iy - 1, 0f, 0f, 20, 20, 64, 64, 64, 64);
                graphics.blit(RenderPipelines.GUI_TEXTURED, slot.secondaryIcon(), ix + 11, iy + 9, 0f, 0f, 20, 20, 64, 64, 64, 64);
            } else {
                graphics.blit(RenderPipelines.GUI_TEXTURED, slot.primaryIcon(), ix, iy, 0f, 0f, 28, 28, 64, 64, 64, 64);
            }

            int infoX = ix + 36;
            int maxInfoW = cardW - 44;
            graphics.text(font, font.plainSubstrByWidth(slot.title(), maxInfoW), infoX, cy + 7, PAPER, false);

            String desc = Component.translatable(slot.descKey()).getString();
            graphics.text(font, font.plainSubstrByWidth(desc, maxInfoW), infoX, cy + 18, MUTE, false);

            Component statusText = Component.translatable(
                installed ? "stratafront_wgo.welcome.installed" : "stratafront_wgo.welcome.missing");
            graphics.text(font, statusText, infoX, cy + cardH - 18, installed ? ACCENT : WARN, false);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }
}
