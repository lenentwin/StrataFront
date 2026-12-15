package dev.stratafront.client;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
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
import net.minecraft.network.chat.Component;

/**
 * Icon-free welcome & companion-mod screen with Modrinth / CurseForge links and
 * incompatible Overworld generator warnings. Responsive from 854x480 up to 4K.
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
    private static final int PANEL_BG = 0xee162326;
    private static final int ROW_BG = 0xd8202f33;
    private static final int ROW_OK_BG = 0xd81b3329;
    private static final int HEADER_BG = 0xee1c2b2f;
    private static final int DANGER_BG = 0xd82e1a1c;

    private enum Tab { PERFORMANCE, IMMERSION, INCOMPATIBLE }

    private record ModEntry(
        String name,
        String descKey,
        String[] modIds,
        String modrinthUrl,
        String curseForgeUrl
    ) {
        boolean isInstalled() {
            FabricLoader loader = FabricLoader.getInstance();
            for (String id : modIds) {
                if (loader.isModLoaded(id)) return true;
            }
            return false;
        }
    }

    private static final List<ModEntry> PERFORMANCE_MODS = List.of(
        new ModEntry("Voxy", "stratafront_wgo.welcome.mod.voxy",
            new String[]{"voxy"},
            "https://modrinth.com/mod/voxy", null),
        new ModEntry("Distant Horizons", "stratafront_wgo.welcome.mod.dh",
            new String[]{"distanthorizons"},
            "https://modrinth.com/mod/distanthorizons",
            "https://www.curseforge.com/minecraft/mc-mods/distant-horizons"),
        new ModEntry("Chunky", "stratafront_wgo.welcome.mod.chunky",
            new String[]{"chunky"},
            "https://modrinth.com/mod/chunky",
            "https://www.curseforge.com/minecraft/mc-mods/chunky-pregenerator-forge"),
        new ModEntry("C2ME", "stratafront_wgo.welcome.mod.c2me",
            new String[]{"c2me"},
            "https://modrinth.com/mod/c2me-fabric",
            "https://www.curseforge.com/minecraft/mc-mods/c2me-fabric"),
        new ModEntry("WarpGen", "stratafront_wgo.welcome.mod.warpgen",
            new String[]{"warpgen"},
            "https://modrinth.com/project/larpgen", null),
        new ModEntry("ScalableLux", "stratafront_wgo.welcome.mod.scalablelux",
            new String[]{"scalablelux"},
            "https://modrinth.com/mod/scalablelux",
            "https://www.curseforge.com/minecraft/mc-mods/scalablelux"),
        new ModEntry("Lithium", "stratafront_wgo.welcome.mod.lithium",
            new String[]{"lithium"},
            "https://modrinth.com/mod/lithium",
            "https://www.curseforge.com/minecraft/mc-mods/lithium")
    );

    private static final List<ModEntry> IMMERSION_MODS = List.of(
        new ModEntry("Do a Barrel Roll", "stratafront_wgo.welcome.mod.barrel_roll",
            new String[]{"do_a_barrel_roll"},
            "https://modrinth.com/mod/do-a-barrel-roll",
            "https://www.curseforge.com/minecraft/mc-mods/do-a-barrel-roll"),
        new ModEntry("Dynamic Surroundings", "stratafront_wgo.welcome.mod.dsurround",
            new String[]{"dsurround", "dynamicsurroundings"},
            "https://modrinth.com/mod/dynamicsurroundingsfabric",
            "https://www.curseforge.com/minecraft/mc-mods/dynamic-surroundings-fabric-edition"),
        new ModEntry("AmbientSounds", "stratafront_wgo.welcome.mod.ambient",
            new String[]{"ambientsounds"},
            "https://modrinth.com/mod/ambientsounds",
            "https://www.curseforge.com/minecraft/mc-mods/ambientsounds"),
        new ModEntry("Presence Footsteps", "stratafront_wgo.welcome.mod.footsteps",
            new String[]{"presencefootsteps"},
            "https://modrinth.com/mod/presence-footsteps",
            "https://www.curseforge.com/minecraft/mc-mods/presence-footsteps"),
        new ModEntry("Sound Physics Remastered", "stratafront_wgo.welcome.mod.sound_physics",
            new String[]{"sound_physics_remastered"},
            "https://modrinth.com/mod/sound-physics-remastered",
            "https://www.curseforge.com/minecraft/mc-mods/sound-physics-remastered")
    );

    private static final String[][] OVERWORLD_MODS = {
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

    private static final String[] INCOMPATIBLE_LIST = {
        "• Tectonic",
        "• Terralith",
        "• JJThunder To The Max",
        "• Biomes O' Plenty",
        "• TerraBlender",
        "• TerraForged / ReTerraForged",
        "• William Wythers' Overhauled Overworld (WWOO)",
        "• Any other global Overworld terrain overhaul"
    };

    private static boolean checkedThisSession;

    private final Screen parent;
    private final List<String> detectedIncompatible;
    private Tab activeTab;
    private boolean compact;
    private int panelX, panelY, panelW, panelH, headerH, pad, listTop, listBottom, rowH, rowGap;

    public StrataWelcomeScreen(Screen parent) {
        this(parent, detectIncompatible());
    }

    private StrataWelcomeScreen(Screen parent, List<String> detected) {
        super(Component.translatable("stratafront_wgo.welcome.title"));
        this.parent = parent;
        this.detectedIncompatible = detected;
        this.activeTab = detected.isEmpty() ? Tab.PERFORMANCE : Tab.INCOMPATIBLE;
    }

    /** Opens on first TitleScreen launch unless dismissed; always alerts when an incompatible mod is loaded. */
    public static StrataWelcomeScreen onTitleScreen(Screen parent) {
        if (checkedThisSession) return null;
        checkedThisSession = true;
        List<String> incompat = detectIncompatible();
        if (incompat.isEmpty() && permanentlyDismissed()) return null;
        return new StrataWelcomeScreen(parent, incompat);
    }

    /** Alias retained for callers checking compatibility notices. */
    public static StrataWelcomeScreen noticeFor(Screen parent) {
        return onTitleScreen(parent);
    }

    private static List<String> detectIncompatible() {
        FabricLoader loader = FabricLoader.getInstance();
        List<String> found = new ArrayList<>();
        for (String[] mod : OVERWORLD_MODS) {
            if (loader.isModLoaded(mod[0]) && !found.contains(mod[1])) found.add(mod[1]);
        }
        return found;
    }

    private static int countInstalled(List<ModEntry> entries) {
        int c = 0;
        for (ModEntry e : entries) if (e.isInstalled()) c++;
        return c;
    }

    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("stratafront-welcome.json");
    }

    private static boolean permanentlyDismissed() {
        Path file = configFile();
        if (!Files.isRegularFile(file)) return false;
        try {
            var json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            var flag = json.isJsonObject() ? json.getAsJsonObject().get("dismissed") : null;
            return flag != null && flag.isJsonPrimitive() && flag.getAsJsonPrimitive().isBoolean() && flag.getAsBoolean();
        } catch (IOException | JsonParseException e) {
            Stratafront.LOGGER.warn("Could not read stratafront-welcome.json: {}", e.getMessage());
            return false;
        }
    }

    private void dismiss() {
        Path file = configFile();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "{\n  \"dismissed\": true\n}\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            Stratafront.LOGGER.warn("Could not save stratafront-welcome.json: {}", e.getMessage());
        }
        onClose();
    }

    @Override
    protected void init() {
        compact = height < 310 || width < 480;
        pad = compact ? 8 : 12;
        int gapX = compact ? 4 : 6;
        rowGap = compact ? 3 : 4;

        panelW = Math.min(width - 14, 520);
        panelH = Math.min(height - 10, compact ? 290 : 344);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        headerH = compact ? 30 : 40;

        int tabY = panelY + headerH + 5;
        int tabH = compact ? 17 : 19;
        int innerW = panelW - pad * 2;
        int tabW = (innerW - gapX * 2) / 3;
        int rem = innerW - tabW * 3 - gapX * 2;

        int perfCount = countInstalled(PERFORMANCE_MODS);
        int immCount = countInstalled(IMMERSION_MODS);

        Button perfBtn = Button.builder(
                Component.translatable(compact ? "stratafront_wgo.welcome.tab.performance_short" : "stratafront_wgo.welcome.tab.performance",
                    perfCount, PERFORMANCE_MODS.size()),
                b -> { activeTab = Tab.PERFORMANCE; rebuildWidgets(); })
            .bounds(panelX + pad, tabY, tabW, tabH).build();
        perfBtn.active = activeTab != Tab.PERFORMANCE;
        addRenderableWidget(perfBtn);

        Button immBtn = Button.builder(
                Component.translatable(compact ? "stratafront_wgo.welcome.tab.immersion_short" : "stratafront_wgo.welcome.tab.immersion",
                    immCount, IMMERSION_MODS.size()),
                b -> { activeTab = Tab.IMMERSION; rebuildWidgets(); })
            .bounds(panelX + pad + tabW + gapX, tabY, tabW, tabH).build();
        immBtn.active = activeTab != Tab.IMMERSION;
        addRenderableWidget(immBtn);

        Component incLabel = detectedIncompatible.isEmpty()
            ? Component.translatable("stratafront_wgo.welcome.tab.incompat")
            : Component.translatable("stratafront_wgo.welcome.tab.incompat_count", detectedIncompatible.size());
        Button incBtn = Button.builder(incLabel, b -> { activeTab = Tab.INCOMPATIBLE; rebuildWidgets(); })
            .bounds(panelX + pad + (tabW + gapX) * 2, tabY, tabW + rem, tabH).build();
        incBtn.active = activeTab != Tab.INCOMPATIBLE;
        addRenderableWidget(incBtn);

        int footerH = compact ? 24 : 28;
        int footerY = panelY + panelH - footerH + 2;
        listTop = tabY + tabH + 6;
        listBottom = footerY - 6;

        if (activeTab != Tab.INCOMPATIBLE) {
            List<ModEntry> entries = activeTab == Tab.PERFORMANCE ? PERFORMANCE_MODS : IMMERSION_MODS;
            int availH = Math.max(80, listBottom - listTop);
            rowH = Math.min(compact ? 25 : 30, Math.max(18, (availH - rowGap * (entries.size() - 1)) / entries.size()));
            int btnH = Math.min(rowH - 4, 16);
            int cfW = compact ? 58 : 66;
            int mrW = compact ? 52 : 58;

            for (int i = 0; i < entries.size(); i++) {
                ModEntry mod = entries.get(i);
                int ry = listTop + i * (rowH + rowGap);
                int by = ry + (rowH - btnH) / 2;
                int rightEdge = panelX + panelW - pad - 4;

                if (mod.curseForgeUrl() != null) {
                    int cfX = rightEdge - cfW;
                    addRenderableWidget(Button.builder(Component.literal("CurseForge"),
                            ConfirmLinkScreen.confirmLink(this, URI.create(mod.curseForgeUrl())))
                        .bounds(cfX, by, cfW, btnH)
                        .tooltip(Tooltip.create(Component.literal(mod.curseForgeUrl())))
                        .build());
                    rightEdge = cfX - 4;
                }
                if (mod.modrinthUrl() != null) {
                    int mrX = rightEdge - mrW;
                    addRenderableWidget(Button.builder(Component.literal("Modrinth"),
                            ConfirmLinkScreen.confirmLink(this, URI.create(mod.modrinthUrl())))
                        .bounds(mrX, by, mrW, btnH)
                        .tooltip(Tooltip.create(Component.literal(mod.modrinthUrl())))
                        .build());
                }
            }
        }

        int btnW = Math.min(196, (innerW - 8) / 2);
        int footerBtnH = compact ? 18 : 20;
        int leftX = panelX + (panelW - (btnW * 2 + 8)) / 2;
        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.ignore"), b -> onClose())
            .bounds(leftX, footerY, btnW, footerBtnH).build());
        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.dont_show"), b -> dismiss())
            .bounds(leftX + btnW + 8, footerY, btnW, footerBtnH).build());
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.gui.setScreen(parent);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractPanorama(graphics, delta);
        extractBlurredBackground(graphics);
        graphics.fill(0, 0, width, height, 0x800e171a);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // Panel frame
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, EDGE);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BG);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + headerH, HEADER_BG);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + 2, detectedIncompatible.isEmpty() ? ACCENT : WARN);

        // Header title & subtitle
        graphics.text(font, getTitle(), panelX + pad, panelY + (compact ? 7 : 9), PAPER, false);
        if (!compact) {
            Component sub = switch (activeTab) {
                case PERFORMANCE -> Component.translatable("stratafront_wgo.welcome.subtitle");
                case IMMERSION -> Component.translatable("stratafront_wgo.welcome.subtitle_immersion");
                case INCOMPATIBLE -> Component.translatable("stratafront_wgo.welcome.incompat.title");
            };
            graphics.text(font, font.plainSubstrByWidth(sub.getString(), panelW - pad * 2),
                panelX + pad, panelY + 23, activeTab == Tab.INCOMPATIBLE ? WARN : MUTE, false);
        }

        if (activeTab == Tab.INCOMPATIBLE) {
            renderIncompatibleTab(graphics);
        } else {
            renderModList(graphics, activeTab == Tab.PERFORMANCE ? PERFORMANCE_MODS : IMMERSION_MODS);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void renderModList(GuiGraphicsExtractor graphics, List<ModEntry> entries) {
        int rowX = panelX + pad;
        int rowW = panelW - pad * 2;
        int buttonsReserve = compact ? 124 : 138;
        int maxTextW = Math.max(80, rowW - buttonsReserve - 10);

        for (int i = 0; i < entries.size(); i++) {
            ModEntry mod = entries.get(i);
            boolean installed = mod.isInstalled();
            int ry = listTop + i * (rowH + rowGap);

            graphics.fill(rowX, ry, rowX + rowW, ry + rowH, installed ? ROW_OK_BG : ROW_BG);
            graphics.fill(rowX, ry, rowX + 2, ry + rowH, installed ? OK_EDGE : EDGE);

            String status = Component.translatable(installed
                ? "stratafront_wgo.welcome.installed" : "stratafront_wgo.welcome.missing").getString();
            String header = mod.name() + "  ·  " + status;
            if (rowH >= 26) {
                graphics.text(font, font.plainSubstrByWidth(header, maxTextW),
                    rowX + 8, ry + 4, installed ? ACCENT : PAPER, false);
                String desc = Component.translatable(mod.descKey()).getString();
                graphics.text(font, font.plainSubstrByWidth(desc, maxTextW),
                    rowX + 8, ry + 15, MUTE, false);
            } else {
                String desc = Component.translatable(mod.descKey()).getString();
                String combined = mod.name() + " — " + desc;
                graphics.text(font, font.plainSubstrByWidth(combined, maxTextW),
                    rowX + 8, ry + (rowH - 8) / 2, installed ? ACCENT : PAPER, false);
            }
        }
    }

    private void renderIncompatibleTab(GuiGraphicsExtractor graphics) {
        int bx = panelX + pad;
        int bw = panelW - pad * 2;
        int bh = Math.max(60, listBottom - listTop);
        graphics.fill(bx, listTop, bx + bw, listTop + bh, DANGER_BG);
        graphics.fill(bx, listTop, bx + 2, listTop + bh, DANGER_EDGE);

        int y = listTop + 8;
        if (!detectedIncompatible.isEmpty()) {
            Component alert = Component.translatable("stratafront_wgo.welcome.incompat.detected",
                String.join(", ", detectedIncompatible));
            for (var line : font.split(alert, bw - 16)) {
                if (y + 10 > listBottom - 4) break;
                graphics.text(font, line, bx + 8, y, DANGER, false);
                y += 11;
            }
            y += 4;
        }
        for (var line : font.split(Component.translatable("stratafront_wgo.welcome.advice"), bw - 16)) {
            if (y + 10 > listBottom - 4) break;
            graphics.text(font, line, bx + 8, y, WARN, false);
            y += 11;
        }
        y += 6;
        for (String bullet : INCOMPATIBLE_LIST) {
            if (y + 10 > listBottom - 4) break;
            graphics.text(font, font.plainSubstrByWidth(bullet, bw - 16), bx + 10, y, PAPER, false);
            y += 11;
        }
    }
}
