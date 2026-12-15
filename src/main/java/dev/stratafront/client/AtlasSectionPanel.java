package dev.stratafront.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.stratafront.Stratafront;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** A single-use, modal forecast. Only the main thread touches widgets, textures and the displayed result. */
final class AtlasSectionPanel {
    private static final int PAPER = 0xffe6e2d4, MUTE = 0xffb0bcb2, ACCENT = 0xffaecb98;
    private static final int MIXED = 64;
    private static final int[] KEYS = {
        AtlasSection.SKY, AtlasSection.ROCK, AtlasSection.CAVITY, AtlasSection.WATER,
        AtlasSection.LAVA, AtlasSection.ICE, MIXED
    };
    private static final String[] NAMES = {"sky", "rock", "cavity", "water", "lava", "ice", "mixed"};
    private final ResourceLocation texture = Stratafront.id("atlas_section");
    private final Job job;
    private final boolean compare;
    private AtlasSection data;
    private boolean failed;

    AtlasSectionPanel(AtlasSection.Request input, Executor worker, boolean compare) {
        this.compare = compare;
        job = new Job(input, worker);
    }

    /** No continuations: even a job that finishes just before closing cannot publish into a later panel. */
    static final class Job {
        private final CompletableFuture<AtlasSection> result;
        private volatile boolean closed;

        Job(AtlasSection.Request input, Executor worker) {
            result = CompletableFuture.supplyAsync(() -> AtlasSection.compute(input, () -> closed), worker);
        }

        boolean ready() { return !closed && result.isDone(); }
        AtlasSection poll() { return closed ? null : result.getNow(null); }

        void close() {
            closed = true;
            result.cancel(false);
        }
    }

    void tick(TextureManager textures) {
        if (failed || data != null || !job.ready()) return;
        try {
            var next = job.poll();
            if (next == null) {
                failed = true;
                return;
            }
            // One small texture (<= 160 x 128) rather than thousands of GUI quads per frame.
            var pixels = new NativeImage(next.width(), next.rows(), false);
            try {
                for (int row = 0; row < next.rows(); row++) {
                    for (int i = 0; i < next.width(); i++) {
                        int c = color(next.mask(i, row));
                        pixels.setPixelRGBA(i, row, (c & 0xFF00FF00) | ((c & 0xFF) << 16) | ((c >> 16) & 0xFF));
                    }
                }
                textures.register(texture, new DynamicTexture(pixels));
            } catch (RuntimeException error) {
                pixels.close();
                throw error;
            }
            data = next;
        } catch (RuntimeException error) {
            failed = true;
            Stratafront.LOGGER.warn("Could not display the atlas section", error);
        }
    }

    void close(TextureManager textures) {
        job.close();
        if (data != null) {
            textures.release(texture);
            data = null;
        }
    }

    static int color(int bits) {
        return switch (bits) {
            case AtlasSection.SKY -> 0xffbed7cd;
            case AtlasSection.ROCK -> 0xff907966;
            case AtlasSection.CAVITY -> 0xff131723;
            case AtlasSection.WATER -> 0xff2199ef;
            case AtlasSection.LAVA -> 0xffff713c;
            case AtlasSection.ICE -> 0xff8afff6;
            // Do not turn a single icy boundary or thin water film into a full-height fluid bin.
            default -> 0xffd294d1;
        };
    }

    record Layout(int x, int y, int width, int height) {
        int left() { return x + 8; }
        int right() { return x + width - 8; }
        int backWidth() { return 104; }
        int backX() { return right() - backWidth(); }
        int plotX() { return x + 48; }
        int plotY() { return y + 40; }
        int plotWidth() { return right() - plotX(); }
        int plotHeight() { return height - 104; }
        int bottom() { return plotY() + plotHeight(); }

        // Match nearest-neighbour texture sampling at the centre of each destination pixel.
        int column(int mouseX, int count) { return sample(mouseX - plotX(), plotWidth(), count); }
        int row(int mouseY, int count) { return sample(mouseY - plotY(), plotHeight(), count); }
        private static int sample(int pixel, int span, int count) {
            return pixel < 0 || pixel >= span ? -1 : (2 * pixel + 1) * count / (2 * span);
        }
    }

    static Layout layout(int width, int height) {
        int w = Math.min(832, width - 8), h = Math.min(520, height - 8);
        return new Layout((width - w) / 2, (height - h) / 2, w, h);
    }

    void draw(GuiGraphics g, Font font, Layout b, int mouseX, int mouseY) {
        g.fill(b.x(), b.y(), b.x() + b.width(), b.y() + b.height(), 0xff222f32);
        g.fill(b.x(), b.y(), b.x() + b.width(), b.y() + 2, ACCENT);
        g.drawString(font, label(compare ? "title_a" : "title"), b.left(), b.y() + 10, PAPER, false);
        g.drawString(font, label("limits"), b.left(), b.y() + 26, MUTE, false);
        int x = b.plotX(), y = b.plotY(), bottom = b.bottom();
        g.fill(x - 1, y - 1, b.right() + 1, bottom + 1, 0xff536c68);
        if (data == null) {
            g.fill(x, y, b.right(), bottom, 0xff152326);
            g.drawString(font, label(failed ? "error" : "loading"), x + 8, y + 8, PAPER, false);
            return;
        }
        g.blit(texture, x, y, b.plotWidth(), b.plotHeight(), 0f, 0f,
            data.width(), data.rows(), data.width(), data.rows());
        g.drawString(font, "Y", b.left(), y, ACCENT, false);
        axis(g, font, b, y, y, data.maxY());
        if (data.minY() < 0 && data.maxY() > 0) {
            int zeroY = y + data.maxY() * b.plotHeight() / (data.maxY() - data.minY() + 1);
            if (zeroY >= y + 18 && zeroY < bottom - 18) axis(g, font, b, zeroY, zeroY - 4, 0);
        }
        axis(g, font, b, bottom - 1, bottom - 8, data.minY());
        int col = b.column(mouseX, data.width()), row = b.row(mouseY, data.rows());
        if (col >= 0 && row >= 0) {
            // Mark both axes without painting over the inspected cell.
            g.fill(mouseX, y - 3, mouseX + 1, y, PAPER);
            g.fill(mouseX, bottom, mouseX + 1, bottom + 3, PAPER);
            g.fill(x - 4, mouseY, x, mouseY + 1, PAPER);
            g.fill(b.right(), mouseY, b.right() + 4, mouseY + 1, PAPER);
            int hi = data.topY(row), lo = data.bottomY(row);
            String at = "X " + data.blockX(col) + "   Z " + data.blockZ(col) + "   Y " + lo + (hi == lo ? "" : "…" + hi);
            var contents = new StringJoiner(" · ");
            int bits = data.mask(col, row);
            for (int i = 0; i < KEYS.length - 1; i++) {
                if ((bits & KEYS[i]) != 0) contents.add(label(NAMES[i]).getString());
            }
            g.drawString(font, at, b.left(), bottom + 6, PAPER, false);
            g.drawString(font, contents.toString(), b.left(), bottom + 18, ACCENT, false);
        } else {
            int last = data.width() - 1;
            String ends = "X Z    " + data.blockX(0) + ", " + data.blockZ(0)
                + "    →    " + data.blockX(last) + ", " + data.blockZ(last);
            g.drawString(font, ends, b.left(), bottom + 6, PAPER, false);
            g.drawString(font, label("samples", data.width()), b.left(), bottom + 18, ACCENT, false);
        }
        for (int i = 0; i < KEYS.length; i++) {
            int left = b.left() + i % 4 * (b.right() - b.left()) / 4;
            int top = bottom + 34 + i / 4 * 13;
            g.fill(left, top, left + 9, top + 8, color(KEYS[i]));
            g.drawString(font, label(NAMES[i]), left + 12, top, PAPER, false);
        }
    }

    private static void axis(GuiGraphics g, Font f, Layout b, int y, int labelY, int value) {
        String s = Integer.toString(value);
        g.fill(b.plotX() - 4, y, b.plotX(), y + 1, MUTE);
        g.drawString(f, s, b.plotX() - 6 - f.width(s), labelY, PAPER, false);
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("stratafront_wgo.editor.section." + key, args);
    }
}
