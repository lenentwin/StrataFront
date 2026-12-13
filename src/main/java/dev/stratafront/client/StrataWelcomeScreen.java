package dev.stratafront.client;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.stratafront.Stratafront;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A local compatibility notice, never a catalogue of companion mods. */
public final class StrataWelcomeScreen extends Screen {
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

    private static boolean checkedThisSession;
    private final Screen parent;
    private final Component detected;
    private final Component advice = Component.translatable("stratafront_wgo.welcome.advice");
    private int left;
    private int top;
    private int panelWidth;
    private int buttonY;

    private StrataWelcomeScreen(Screen parent, List<String> mods) {
        super(Component.translatable("stratafront_wgo.welcome.title"));
        this.parent = parent;
        this.detected = Component.translatable("stratafront_wgo.welcome.incompat.detected", String.join(", ", mods));
    }

    /** Called on the client thread; a plain StrataFront installation opens the title directly. */
    public static StrataWelcomeScreen noticeFor(Screen parent) {
        if (checkedThisSession) return null;
        checkedThisSession = true;
        FabricLoader loader = FabricLoader.getInstance();
        List<String> found = new ArrayList<>();
        for (String[] mod : OVERWORLD_MODS) {
            if (loader.isModLoaded(mod[0]) && !found.contains(mod[1])) found.add(mod[1]);
        }
        if (found.isEmpty() || permanentlyDismissed()) return null;
        return new StrataWelcomeScreen(parent, found);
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
        panelWidth = Math.min(424, width - 16);
        int textWidth = panelWidth - 24;
        int lines = font.split(detected, textWidth).size() + font.split(advice, textWidth).size();
        int panelHeight = Math.min(height - 12, 72 + 11 * lines);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        buttonY = top + panelHeight - 30;
        int buttonWidth = (textWidth - 8) / 2;
        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.ignore"), b -> onClose())
            .bounds(left + 12, buttonY, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("stratafront_wgo.welcome.dont_show"), b -> dismiss())
            .bounds(left + panelWidth - 12 - buttonWidth, buttonY, buttonWidth, 20).build());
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
        graphics.fill(left, top, left + panelWidth, buttonY + 30, 0xf2162326);
        graphics.fill(left, top, left + panelWidth, top + 2, 0xfff5cb7a);
        graphics.text(font, getTitle(), left + 12, top + 11, 0xfff5cb7a, false);
        int y = top + 29;
        for (var line : font.split(detected, panelWidth - 24)) {
            if (y + 10 > buttonY) break;
            graphics.text(font, line, left + 12, y, 0xffe6e2d4, false);
            y += 11;
        }
        y += 5;
        for (var line : font.split(advice, panelWidth - 24)) {
            if (y + 10 > buttonY) break;
            graphics.text(font, line, left + 12, y, 0xffb0bcb2, false);
            y += 11;
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }
}
