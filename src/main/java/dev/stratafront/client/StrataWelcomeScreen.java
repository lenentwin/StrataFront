package dev.stratafront.client;

import dev.stratafront.Stratafront;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * Welcome & companion-mod screen shown on first TitleScreen launch.
 * Responsive across both large fullscreen viewports and small 854x480 windows:
 * - Large viewports (height >= 330): 2 tabs (Performance / Immersion) + always-visible incompatibility banner.
 * - Compact viewports (height < 330): 3 tabs (Performance / Immersion / Incompatible) so cards never overlap.
 */
public final class StrataWelcomeScreen extends Screen {
    private static final int PAPER = 0xffe6e2d4;
    private static final int MUTE = 0xffb0bcb2;
    private static final int ACCENT = 0xffaecb98;
    private static final int WARN = 0xfff5cb7a;
    private static final int DANGER = 0xffff9696;
    private static final int EDGE = 0xff536c68;
    private static final int OK_EDGE = 0xff469e6a;
    private static final int DANGER_EDGE = 0xff9c4848;
    private static final int PANEL_BG = 0xe8162326;
    private static final int CARD_BG = 0xd8202f33;
    private static final int CARD_OK_BG = 0xd81b3329;
    private static final int HEADER_BG = 0xe81c2b2f;
    private static final int DANGER_BG = 0xd82e1a1c;

    private static final Identifier STRATA_ICON = Stratafront.id("icon.png");

    private enum Tab { PERFORMANCE, IMMERSION, INCOMPATIBLE }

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

    private static final List<ModSlot> PERFORMANCE_SLOTS = List.of(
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
            null, // WarpGen has no icon yet — keep iconless until it ships one
            null,
            "Modrinth", "https://modrinth.com/project/larpgen",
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

    private static final List<ModSlot> IMMERSION_SLOTS = List.of(
        new ModSlot(
            "Do a Barrel Roll",
            "stratafront_wgo.welcome.mod.barrel_roll",
            new String[]{"do_a_barrel_roll"},
            Stratafront.id("textures/gui/mods/do_a_barrel_roll.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/do-a-barrel-roll",
            null, null
        ),
        new ModSlot(
            "Dyn. Surroundings / AmbientSounds",
            "stratafront_wgo.welcome.mod.ambient",
            new String[]{"dsurround", "dynamicsurroundings", "ambientsounds"},
            Stratafront.id("textures/gui/mods/dynamicsurroundings.png"),
            Stratafront.id("textures/gui/mods/ambientsounds.png"),
            "DS", "https://modrinth.com/mod/dynamicsurroundingsfabric",
            "Ambient", "https://modrinth.com/mod/ambientsounds"
        ),
        new ModSlot(
            "Presence Footsteps",
            "stratafront_wgo.welcome.mod.footsteps",
            new String[]{"presencefootsteps"},
            Stratafront.id("textures/gui/mods/presencefootsteps.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/presence-footsteps",
            null, null
        ),
        new ModSlot(
            "Sound Physics Remastered",
            "stratafront_wgo.welcome.mod.sound_physics",
            new String[]{"sound_physics_remastered"},
            Stratafront.id("textures/gui/mods/sound_physics_remastered.png"),
            null,
            "Modrinth", "https://modrinth.com/mod/sound-physics-remastered",
            null, null
        )
    );

    private static final String[][] INCOMPATIBLE_IDS = {
        {"tectonic", "Tectonic"},
        {"terralith", "Terralith"},
        {"jjthunder", "JJThunder To The Max"},
        {"jjthunder_to_the_max", "JJThunder To The Max"},
        {"biomesoplenty", "Biomes O' Plenty"},
        {"terrablender", "TerraBlender"},
        {"terraforged", "TerraForged"},
        {"reterraforged", "ReTerraForged"},
        {"wwoo", "William Wythers' Overhauled Overworld"},
        {"wythers", "William Wythers' Overhauled Overworld"}
    };

    private static final String[] INCOMPATIBLE_BULLETS = {
        "• Tectonic",
        "• Terralith",
        "• JJThunder To The Max",
        "• Biomes O' Plenty",
        "• TerraBlender",
        "• TerraForged (and forks / ReTerraForged)",
        "• William Wythers' Overhauled Overworld (WWOO)",
        "• Other global Overworld terrain generators"
    };

    private static boolean shownThisSession;

    private final Screen parent;
    private Tab activeTab = Tab.PERFORMANCE;
    private boolean compact;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int headerH;
    private int pad;
    private int gapX;
    private int gapY;
    private int cardW;
    private int cardH;
    private int gridStartY;
    private int gridBottomY;
    private int incompatY;
    private int incompatH;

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

    private static int countInstalled(List<ModSlot> slots) {
        int c = 0;
        for (ModSlot s : slots) {
            if (s.isInstalled()) c++;
        }
        return c;
    }

    private static List<String> detectIncompatibleMods() {
        FabricLoader loader = FabricLoader.getInstance();
        List<String> found = new ArrayList<>();
        for (String[] entry : INCOMPATIBLE_IDS) {
            if (loader.isModLoaded(entry[0]) && !found.contains(entry[1])) {
                found.add(entry[1]);
            }
        }
        return found;
    }

    @Override
    protected void init() {
        compact = height < 330;
        if (!compact && activeTab == Tab.INCOMPATIBLE) {
            activeTab = Tab.PERFORMANCE;
        }

        pad = compact ? 8 : 12;
        gapX = compact ? 6 : 8;
        gapY = compact ? 4 : 6;

        panelW = Math.min(width - 12, 540);
        panelH = Math.min(height - 8, compact ? 310 : 352);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        headerH = compact ? 36 : 50;
        int tabH = compact ? 17 : 18;
        int footerH = compact ? 24 : 29;
        incompatH = compact ? 0 : 44;

        int tabY = panelY + headerH + 4;
        int perfInstalled = countInstalled(PERFORMANCE_SLOTS);
        int immInstalled = countInstalled(IMMERSION_SLOTS);

        if (compact) {
            // 3 compact tabs so small 854x480 windows have plenty of breathing room and zero overlaps
            int innerW = panelW - pad * 2;
            int tabW = (innerW - gapX * 2) / 3;
            int rem = innerW - tabW * 3 - gapX * 2;

            Button perfBtn = Button.builder(
                    Component.translatable("stratafront_wgo.welcome.tab.performance_short", perfInstalled, PERFORMANCE_SLOTS.size()),
                    btn -> { activeTab = Tab.PERFORMANCE; rebuildWidgets(); })
                .bounds(panelX + pad, tabY, tabW, tabH).build();
            perfBtn.active = activeTab != Tab.PERFORMANCE;
            addRenderableWidget(perfBtn);

            Button immBtn = Button.builder(
                    Component.translatable("stratafront_wgo.welcome.tab.immersion_short", immInstalled, IMMERSION_SLOTS.size()),
                    btn -> { activeTab = Tab.IMMERSION; rebuildWidgets(); })
                .bounds(panelX + pad + tabW + gapX, tabY, tabW, tabH).build();
            immBtn.active = activeTab != Tab.IMMERSION;
            addRenderableWidget(immBtn);

            Button incBtn = Button.builder(
                    Component.translatable("stratafront_wgo.welcome.tab.incompat"),
                    btn -> { activeTab = Tab.INCOMPATIBLE; rebuildWidgets(); })
                .bounds(panelX + pad + (tabW + gapX) * 2, tabY, tabW + rem, tabH).build();
            incBtn.active = activeTab != Tab.INCOMPATIBLE;
            addRenderableWidget(incBtn);
        } else {
            int tabW = (panelW - pad * 2 - gapX) / 2;
            Button perfBtn = Button.builder(
                    Component.translatable("stratafront_wgo.welcome.tab.performance", perfInstalled, PERFORMANCE_SLOTS.size()),
                    btn -> { activeTab = Tab.PERFORMANCE; rebuildWidgets(); })
                .bounds(panelX + pad, tabY, tabW, tabH).build();
            perfBtn.active = activeTab != Tab.PERFORMANCE;
            addRenderableWidget(perfBtn);

            Button immBtn = Button.builder(
                    Component.translatable("stratafront_wgo.welcome.tab.immersion", immInstalled, IMMERSION_SLOTS.size()),
                    btn -> { activeTab = Tab.IMMERSION; rebuildWidgets(); })
                .bounds(panelX + pad + tabW + gapX, tabY, tabW, tabH).build();
            immBtn.active = activeTab != Tab.IMMERSION;
            addRenderableWidget(immBtn);
        }

        gridStartY = tabY + tabH + 4;
        int footerY = panelY + panelH - footerH + 2;
        if (compact) {
            incompatY = footerY - 4;
            gridBottomY = footerY - 5;
        } else {
            incompatY = footerY - incompatH - 6;
            gridBottomY = incompatY - 6;
        }

        if (activeTab != Tab.INCOMPATIBLE) {
            List<ModSlot> slots = activeTab == Tab.PERFORMANCE ? PERFORMANCE_SLOTS : IMMERSION_SLOTS;
            int rows = (slots.size() + 1) / 2;
            int availGridH = Math.max(60, gridBottomY - gridStartY);
            cardW = (panelW - pad * 2 - gapX) / 2;
            // Strictly fit all rows inside availGridH — NEVER overflow!
            cardH = Math.min(58, (availGridH - gapY * (rows - 1)) / rows);
            int btnH = cardH < 40 ? 13 : 15;

            for (int i = 0; i < slots.size(); i++) {
                ModSlot slot = slots.get(i);
                int col = i % 2;
                int row = i / 2;
                int cx = panelX + pad + col * (cardW + gapX);
                int cy = gridStartY + row * (cardH + gapY);

                int btnY = cy + cardH - btnH - 3;
                if (slot.secondaryUrl() != null) {
                    int bw1 = slot.primaryLabel().length() <= 3 ? 30 : 38;
                    int bw2 = slot.secondaryLabel().length() <= 3 ? 30 : 48;
                    int bx2 = cx + cardW - bw2 - 4;
                    int bx1 = bx2 - bw1 - 3;
                    addRenderableWidget(Button.builder(Component.literal(slot.primaryLabel()),
                            ConfirmLinkScreen.confirmLink(this, URI.create(slot.primaryUrl())))
                        .bounds(bx1, btnY, bw1, btnH)
                        .tooltip(Tooltip.create(Component.literal(slot.primaryUrl())))
                        .build());
                    addRenderableWidget(Button.builder(Component.literal(slot.secondaryLabel()),
                            ConfirmLinkScreen.confirmLink(this, URI.create(slot.secondaryUrl())))
                        .bounds(bx2, btnY, bw2, btnH)
                        .tooltip(Tooltip.create(Component.literal(slot.secondaryUrl())))
                        .build());
                } else {
                    int bw = compact ? 54 : 62;
                    int bx = cx + cardW - bw - 4;
                    addRenderableWidget(Button.builder(Component.literal(slot.primaryLabel()),
                            ConfirmLinkScreen.confirmLink(this, URI.create(slot.primaryUrl())))
                        .bounds(bx, btnY, bw, btnH)
                        .tooltip(Tooltip.create(Component.literal(slot.primaryUrl())))
                        .build());
                }
            }
        }

        int btnW = Math.min(194, (panelW - pad * 2 - 8) / 2);
        int footerBtnH = compact ? 18 : 19;
        int totalBtnsW = btnW * 2 + 8;
        int leftBtnX = panelX + (panelW - totalBtnsW) / 2;

        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.ignore"),
                btn -> onClose())
            .bounds(leftBtnX, footerY, btnW, footerBtnH)
            .build());

        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.dont_show"),
                btn -> {
                    savePermanentlyDismissed();
                    onClose();
                })
            .bounds(leftBtnX + btnW + 8, footerY, btnW, footerBtnH)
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
        // Screen.extractRenderStateWithTooltipAndSubtitles already calls extractBackground() once per frame.

        // Main glass panel & border
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, EDGE);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BG);

        // Header bar
        graphics.fill(panelX, panelY, panelX + panelW, panelY + headerH, HEADER_BG);
        graphics.fill(panelX, panelY + headerH, panelX + panelW, panelY + headerH + 1, EDGE);

        int iconSize = compact ? 24 : 32;
        int iconX = panelX + pad;
        int iconY = panelY + (headerH - iconSize) / 2;
        graphics.fill(iconX - 1, iconY - 1, iconX + iconSize + 1, iconY + iconSize + 1, EDGE);
        graphics.blit(RenderPipelines.GUI_TEXTURED, STRATA_ICON, iconX, iconY, 0f, 0f, iconSize, iconSize, 512, 512, 512, 512);

        int textX = iconX + iconSize + 8;
        graphics.text(font, getTitle(), textX, panelY + (compact ? 6 : 8), PAPER, false);

        if (activeTab != Tab.INCOMPATIBLE) {
            List<ModSlot> slots = activeTab == Tab.PERFORMANCE ? PERFORMANCE_SLOTS : IMMERSION_SLOTS;
            int installedCount = countInstalled(slots);
            Component counter = Component.translatable(
                installedCount == slots.size()
                    ? "stratafront_wgo.welcome.all_installed"
                    : "stratafront_wgo.welcome.progress",
                installedCount, slots.size());
            int counterW = font.width(counter) + 10;
            int counterX = panelX + panelW - counterW - pad;
            int counterBg = installedCount == slots.size() ? 0x553fa664 : 0x55d49b38;
            int counterColor = installedCount == slots.size() ? ACCENT : WARN;
            graphics.fill(counterX, panelY + (compact ? 4 : 6), counterX + counterW, panelY + (compact ? 16 : 18), counterBg);
            graphics.text(font, counter, counterX + 5, panelY + (compact ? 6 : 8), counterColor, false);
        }

        String subKey = switch (activeTab) {
            case PERFORMANCE -> "stratafront_wgo.welcome.subtitle";
            case IMMERSION -> "stratafront_wgo.welcome.subtitle_immersion";
            case INCOMPATIBLE -> "stratafront_wgo.welcome.incompat.title";
        };
        int maxSubW = panelW - (textX - panelX) - pad;
        if (compact) {
            String subLine = Component.translatable(subKey).getString();
            graphics.text(font, font.plainSubstrByWidth(subLine, maxSubW), textX, panelY + 20,
                activeTab == Tab.INCOMPATIBLE ? DANGER : MUTE, false);
        } else {
            var wrappedSub = font.split(Component.translatable(subKey), maxSubW);
            for (int i = 0; i < Math.min(2, wrappedSub.size()); i++) {
                graphics.text(font, wrappedSub.get(i), textX, panelY + 22 + i * 10, MUTE, false);
            }
        }

        if (activeTab == Tab.INCOMPATIBLE) {
            // Dedicated full incompatibility panel inside compact viewports
            int bx0 = panelX + pad;
            int bx1 = panelX + panelW - pad;
            int by0 = gridStartY;
            int by1 = gridBottomY;
            List<String> detected = detectIncompatibleMods();
            graphics.fill(bx0 - 1, by0 - 1, bx1 + 1, by1 + 1, DANGER_EDGE);
            graphics.fill(bx0, by0, bx1, by1, DANGER_BG);

            Component warnHeader = detected.isEmpty()
                ? Component.translatable("stratafront_wgo.welcome.incompat.title")
                : Component.translatable("stratafront_wgo.welcome.incompat.detected", String.join(", ", detected));
            graphics.text(font, font.plainSubstrByWidth(warnHeader.getString(), bx1 - bx0 - 12), bx0 + 8, by0 + 7, DANGER, false);

            int colW = (bx1 - bx0 - 20) / 2;
            int listY = by0 + 22;
            int lineH = Math.max(11, (by1 - listY - 6) / 4);
            for (int i = 0; i < INCOMPATIBLE_BULLETS.length; i++) {
                int col = i / 4;
                int row = i % 4;
                int lx = bx0 + 8 + col * (colW + 8);
                int ly = listY + row * lineH;
                if (ly + 9 <= by1 - 2) {
                    graphics.text(font, font.plainSubstrByWidth(INCOMPATIBLE_BULLETS[i], colW), lx, ly, PAPER, false);
                }
            }
        } else {
            // Mod cards grid (strictly bounded inside [gridStartY .. gridBottomY])
            List<ModSlot> slots = activeTab == Tab.PERFORMANCE ? PERFORMANCE_SLOTS : IMMERSION_SLOTS;
            boolean showDesc = cardH >= 41;
            int modIconSize = cardH < 42 ? 20 : 26;

            for (int i = 0; i < slots.size(); i++) {
                ModSlot slot = slots.get(i);
                boolean installed = slot.isInstalled();
                int col = i % 2;
                int row = i / 2;
                int cx = panelX + pad + col * (cardW + gapX);
                int cy = gridStartY + row * (cardH + gapY);

                graphics.fill(cx - 1, cy - 1, cx + cardW + 1, cy + cardH + 1, installed ? OK_EDGE : EDGE);
                graphics.fill(cx, cy, cx + cardW, cy + cardH, installed ? CARD_OK_BG : CARD_BG);

                int infoX;
                if (slot.primaryIcon() != null) {
                    int ix = cx + 5;
                    int iy = cy + (cardH - modIconSize) / 2;
                    if (slot.secondaryIcon() != null) {
                        int sub = modIconSize - 7;
                        graphics.blit(RenderPipelines.GUI_TEXTURED, slot.primaryIcon(), ix, iy - 1, 0f, 0f, sub, sub, 64, 64, 64, 64);
                        graphics.blit(RenderPipelines.GUI_TEXTURED, slot.secondaryIcon(), ix + 8, iy + 7, 0f, 0f, sub, sub, 64, 64, 64, 64);
                    } else {
                        graphics.blit(RenderPipelines.GUI_TEXTURED, slot.primaryIcon(), ix, iy, 0f, 0f, modIconSize, modIconSize, 64, 64, 64, 64);
                    }
                    infoX = ix + modIconSize + 6;
                } else {
                    // Intentionally iconless (WarpGen has no icon yet)
                    infoX = cx + 7;
                }

                int maxInfoW = cx + cardW - infoX - 5;
                graphics.text(font, font.plainSubstrByWidth(slot.title(), maxInfoW), infoX, cy + (showDesc ? 4 : 6), PAPER, false);

                if (showDesc) {
                    String desc = Component.translatable(slot.descKey()).getString();
                    graphics.text(font, font.plainSubstrByWidth(desc, maxInfoW), infoX, cy + 14, MUTE, false);
                }

                Component statusText = Component.translatable(
                    installed ? "stratafront_wgo.welcome.installed" : "stratafront_wgo.welcome.missing");
                int statusY = cy + cardH - (cardH < 40 ? 12 : 14);
                graphics.text(font, statusText, infoX, statusY, installed ? ACCENT : WARN, false);
            }

            // Always-visible Incompatibility Banner on roomy viewports (height >= 330)
            if (!compact) {
                int bx0 = panelX + pad;
                int bx1 = panelX + panelW - pad;
                List<String> detected = detectIncompatibleMods();
                graphics.fill(bx0 - 1, incompatY - 1, bx1 + 1, incompatY + incompatH + 1, DANGER_EDGE);
                graphics.fill(bx0, incompatY, bx1, incompatY + incompatH, DANGER_BG);

                Component warnHeader = detected.isEmpty()
                    ? Component.translatable("stratafront_wgo.welcome.incompat.title")
                    : Component.translatable("stratafront_wgo.welcome.incompat.detected", String.join(", ", detected));
                graphics.text(font, font.plainSubstrByWidth(warnHeader.getString(), bx1 - bx0 - 12), bx0 + 6, incompatY + 5, DANGER, false);

                var wrappedIncompat = font.split(Component.translatable("stratafront_wgo.welcome.incompat.list"), bx1 - bx0 - 12);
                for (int i = 0; i < Math.min(2, wrappedIncompat.size()); i++) {
                    graphics.text(font, wrappedIncompat.get(i), bx0 + 6, incompatY + 17 + i * 10, PAPER, false);
                }
            }
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }
}
