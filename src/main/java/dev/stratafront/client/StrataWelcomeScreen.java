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
 * Features two tabs:
 * 1. Core Performance & LOD mods (Voxy/Distant Horizons, Chunky, C2ME, WarpGen, ScalableLux, Lithium)
 * 2. Full Immersion mods (Do a Barrel Roll, Dynamic Surroundings/AmbientSounds, Presence Footsteps, Sound Physics Remastered)
 * Plus a persistent incompatibility notice for conflicting Overworld worldgen overhauls.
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

    private enum Tab { PERFORMANCE, IMMERSION }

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

    private static boolean shownThisSession;

    private final Screen parent;
    private Tab activeTab = Tab.PERFORMANCE;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int cardW;
    private int cardH;
    private int gridStartY;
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
        panelW = Math.min(width - 16, 540);
        panelH = Math.min(height - 12, 344);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int pad = 12;
        int gapX = 8;
        int gapY = 6;
        int headerH = 50;
        int tabBarH = 22;
        incompatH = 44;
        int footerH = 30;

        int tabY = panelY + headerH + 4;
        int tabW = (panelW - pad * 2 - gapX) / 2;
        int perfInstalled = countInstalled(PERFORMANCE_SLOTS);
        int immInstalled = countInstalled(IMMERSION_SLOTS);

        Button perfTabBtn = Button.builder(
                Component.translatable("stratafront_wgo.welcome.tab.performance", perfInstalled, PERFORMANCE_SLOTS.size()),
                btn -> {
                    activeTab = Tab.PERFORMANCE;
                    rebuildWidgets();
                })
            .bounds(panelX + pad, tabY, tabW, 18)
            .build();
        perfTabBtn.active = activeTab != Tab.PERFORMANCE;
        addRenderableWidget(perfTabBtn);

        Button immTabBtn = Button.builder(
                Component.translatable("stratafront_wgo.welcome.tab.immersion", immInstalled, IMMERSION_SLOTS.size()),
                btn -> {
                    activeTab = Tab.IMMERSION;
                    rebuildWidgets();
                })
            .bounds(panelX + pad + tabW + gapX, tabY, tabW, 18)
            .build();
        immTabBtn.active = activeTab != Tab.IMMERSION;
        addRenderableWidget(immTabBtn);

        gridStartY = tabY + tabBarH;
        incompatY = panelY + panelH - footerH - incompatH - 5;
        int availGridH = Math.max(96, incompatY - gridStartY - 6);

        List<ModSlot> slots = activeTab == Tab.PERFORMANCE ? PERFORMANCE_SLOTS : IMMERSION_SLOTS;
        int rows = (slots.size() + 1) / 2;
        cardW = (panelW - pad * 2 - gapX) / 2;
        cardH = Math.max(44, Math.min(58, (availGridH - gapY * (rows - 1)) / rows));

        for (int i = 0; i < slots.size(); i++) {
            ModSlot slot = slots.get(i);
            int col = i % 2;
            int row = i / 2;
            int cx = panelX + pad + col * (cardW + gapX);
            int cy = gridStartY + row * (cardH + gapY);

            int btnY = cy + cardH - 20;
            if (slot.secondaryUrl() != null) {
                int bw1 = slot.primaryLabel().length() <= 3 ? 34 : 44;
                int bw2 = slot.secondaryLabel().length() <= 3 ? 34 : 52;
                int bx2 = cx + cardW - bw2 - 5;
                int bx1 = bx2 - bw1 - 3;
                addRenderableWidget(Button.builder(Component.literal(slot.primaryLabel()),
                        ConfirmLinkScreen.confirmLink(this, URI.create(slot.primaryUrl())))
                    .bounds(bx1, btnY, bw1, 15)
                    .tooltip(Tooltip.create(Component.literal(slot.primaryUrl())))
                    .build());
                addRenderableWidget(Button.builder(Component.literal(slot.secondaryLabel()),
                        ConfirmLinkScreen.confirmLink(this, URI.create(slot.secondaryUrl())))
                    .bounds(bx2, btnY, bw2, 15)
                    .tooltip(Tooltip.create(Component.literal(slot.secondaryUrl())))
                    .build());
            } else {
                int bw = 62;
                int bx = cx + cardW - bw - 5;
                addRenderableWidget(Button.builder(Component.literal(slot.primaryLabel()),
                        ConfirmLinkScreen.confirmLink(this, URI.create(slot.primaryUrl())))
                    .bounds(bx, btnY, bw, 15)
                    .tooltip(Tooltip.create(Component.literal(slot.primaryUrl())))
                    .build());
            }
        }

        int btnW = Math.min(194, (panelW - 34) / 2);
        int footerY = panelY + panelH - 25;
        int totalBtnsW = btnW * 2 + 10;
        int leftBtnX = panelX + (panelW - totalBtnsW) / 2;

        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.ignore"),
                btn -> onClose())
            .bounds(leftBtnX, footerY, btnW, 19)
            .build());

        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.dont_show"),
                btn -> {
                    savePermanentlyDismissed();
                    onClose();
                })
            .bounds(leftBtnX + btnW + 10, footerY, btnW, 19)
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
        int headerH = 50;
        graphics.fill(panelX, panelY, panelX + panelW, panelY + headerH, HEADER_BG);
        graphics.fill(panelX, panelY + headerH, panelX + panelW, panelY + headerH + 1, EDGE);

        int iconX = panelX + 12;
        int iconY = panelY + 9;
        graphics.fill(iconX - 1, iconY - 1, iconX + 33, iconY + 33, EDGE);
        graphics.blit(RenderPipelines.GUI_TEXTURED, STRATA_ICON, iconX, iconY, 0f, 0f, 32, 32, 512, 512, 512, 512);

        List<ModSlot> slots = activeTab == Tab.PERFORMANCE ? PERFORMANCE_SLOTS : IMMERSION_SLOTS;
        int installedCount = countInstalled(slots);

        int textX = iconX + 42;
        graphics.text(font, getTitle(), textX, panelY + 8, PAPER, false);

        Component counter = Component.translatable(
            installedCount == slots.size()
                ? "stratafront_wgo.welcome.all_installed"
                : "stratafront_wgo.welcome.progress",
            installedCount, slots.size());
        int counterW = font.width(counter) + 10;
        int counterX = panelX + panelW - counterW - 12;
        int counterBg = installedCount == slots.size() ? 0x553fa664 : 0x55d49b38;
        int counterColor = installedCount == slots.size() ? ACCENT : WARN;
        graphics.fill(counterX, panelY + 6, counterX + counterW, panelY + 18, counterBg);
        graphics.text(font, counter, counterX + 5, panelY + 8, counterColor, false);

        String subKey = activeTab == Tab.PERFORMANCE
            ? "stratafront_wgo.welcome.subtitle"
            : "stratafront_wgo.welcome.subtitle_immersion";
        int maxSubW = panelW - (textX - panelX) - 14;
        var wrappedSub = font.split(Component.translatable(subKey), maxSubW);
        for (int i = 0; i < Math.min(2, wrappedSub.size()); i++) {
            graphics.text(font, wrappedSub.get(i), textX, panelY + 22 + i * 10, MUTE, false);
        }

        // Mod cards grid
        int pad = 12;
        int gapX = 8;
        int gapY = 6;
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
                int ix = cx + 6;
                int iy = cy + (cardH - 26) / 2;
                if (slot.secondaryIcon() != null) {
                    graphics.blit(RenderPipelines.GUI_TEXTURED, slot.primaryIcon(), ix, iy - 1, 0f, 0f, 18, 18, 64, 64, 64, 64);
                    graphics.blit(RenderPipelines.GUI_TEXTURED, slot.secondaryIcon(), ix + 10, iy + 8, 0f, 0f, 18, 18, 64, 64, 64, 64);
                } else {
                    graphics.blit(RenderPipelines.GUI_TEXTURED, slot.primaryIcon(), ix, iy, 0f, 0f, 26, 26, 64, 64, 64, 64);
                }
                infoX = ix + 33;
            } else {
                // Intentionally no icon (e.g. WarpGen does not have an icon yet)
                infoX = cx + 8;
            }

            int maxInfoW = cx + cardW - infoX - 6;
            graphics.text(font, font.plainSubstrByWidth(slot.title(), maxInfoW), infoX, cy + 6, PAPER, false);

            String desc = Component.translatable(slot.descKey()).getString();
            graphics.text(font, font.plainSubstrByWidth(desc, maxInfoW), infoX, cy + 16, MUTE, false);

            Component statusText = Component.translatable(
                installed ? "stratafront_wgo.welcome.installed" : "stratafront_wgo.welcome.missing");
            graphics.text(font, statusText, infoX, cy + cardH - 16, installed ? ACCENT : WARN, false);
        }

        // Persistent Incompatibility Warning Banner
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

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }
}
