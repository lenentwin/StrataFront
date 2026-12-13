package dev.stratafront.client;

import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Display-only ruler insert. All profile sampling and layout happen on a new map or new endpoints. */
final class AtlasProfileOverlay {
    private static final int PAPER = 0xffe6e2d4, MUTE = 0xffb0bcb2;
    private static final int A = 0xffaecb98, B = 0xffffd54f, WATER = 0xff6fcfff;
    private final AtlasProfileStrip strip;
    private final Component peak;
    private final Component step;
    private final Component ascent;
    private final Component secondary;
    private final Component compact;
    private final Component narrow;

    AtlasProfileOverlay(AtlasProfile p, int width, int height) {
        strip = new AtlasProfileStrip(p, width, height);
        peak = p.right() == null ? label("profile_peak", p.maxY()) : Component.literal("A  Ymax " + p.left().maxY());
        secondary = p.right() == null ? null : Component.literal("B  Ymax " + p.right().maxY());
        ascent = label("profile_ascent", p.left().ascent());
        String interval = p.step() < 10 && p.step() != Math.rint(p.step())
            ? String.format(Locale.ROOT, "%.1f", p.step()) : Long.toString(Math.round(p.step()));
        step = label("profile_step", interval);
        String values = p.right() == null ? Integer.toString(p.maxY()) : p.left().maxY() + "/" + p.right().maxY();
        String peaks = p.right() == null ? values : "A/B " + values;
        compact = p.size() < 2 ? Component.literal("Y " + peaks) : label("profile_compact", peaks, interval);
        narrow = p.size() < 2 ? compact : Component.literal("Ymax " + values + "  ≈" + interval);
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("stratafront_wgo.editor." + key, args);
    }

    boolean textOnly() { return strip.left == null; }
    Component summary(Font font, int width) { return font.width(compact) <= width ? compact : narrow; }
    int deltaY() { return strip.profile.left().deltaY(); }

    Component compareDistance(Font font, int width, double blocks) {
        String a = signed(deltaY()), b = signed(strip.profile.right().deltaY());
        Component full = label("profile_distance", Math.round(blocks), a, b);
        return font.width(full) <= width ? full : label("profile_distance_short", Math.round(blocks), a, b);
    }

    private static String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }

    void draw(GuiGraphicsExtractor graphics, Font font, int x, int y) {
        int start = x + 5, end = start + strip.left.top.length;
        graphics.fill(x, y, end + 5, y + AtlasProfileStrip.HEIGHT, 0xee152326);
        graphics.fill(start, y + 23, end, y + 24, 0xff344747);
        int right = end - font.width(step);
        int next = start + 13 + font.width(peak) + 10;
        int need = secondary == null ? next : next + 13 + font.width(secondary) + 8;
        if (need > right) {
            Component title = summary(font, end - start);
            graphics.text(font, font.plainSubstrByWidth(title.getString(), end - start), start, y + 3, PAPER, false);
        } else {
            key(graphics, font, start, y + 3, false, peak);
            if (secondary != null) key(graphics, font, next, y + 3, true, secondary);
            else if (next + font.width(ascent) + 8 <= right) graphics.text(font, ascent, next, y + 3, MUTE, false);
            graphics.text(font, step, right, y + 3, PAPER, false);
        }
        drawTrace(graphics, start, y, strip.left, false);
        if (strip.right != null) drawTrace(graphics, start, y, strip.right, true);
    }

    private static void key(GuiGraphicsExtractor g, Font font, int x, int y, boolean dashed, Component text) {
        int color = dashed ? B : A;
        g.fill(x, y + 4, x + (dashed ? 4 : 10), y + 5, color);
        if (dashed) g.fill(x + 6, y + 4, x + 10, y + 5, color);
        g.text(font, text, x + 13, y, color, false);
    }

    private static void drawTrace(GuiGraphicsExtractor g, int x, int y, AtlasProfileStrip.Trace trace, boolean dashed) {
        int width = trace.top.length;
        for (int i = 0; i < width;) {
            if (dashed && i % 6 >= 4 && i != width - 1) { i++; continue; }
            int end = i + 1;
            while (end < width && (!dashed || end % 6 < 4)
                && trace.top[end] == trace.top[i] && trace.bottom[end] == trace.bottom[i]) end++;
            g.fill(x + i, y + 14 + trace.top[i], x + end, y + 15 + trace.bottom[i], dashed ? B : A);
            i = end;
        }
        int lane = y + (dashed ? 35 : 33);
        for (int i = 0; i < width;) {
            if (!trace.water[i]) { i++; continue; }
            int end = i + 1;
            while (end < width && trace.water[end]) end++;
            g.fill(x + i, lane, x + end, lane + 1, WATER);
            i = end;
        }
    }
}
