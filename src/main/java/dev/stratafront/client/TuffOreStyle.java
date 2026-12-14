package dev.stratafront.client;

import java.util.List;
import java.util.function.IntFunction;

/** The visual skin has no block identity. Missing or mixed context always keeps the original. */
final class TuffOreStyle {
    static final List<String> ORES = List.of("coal", "iron", "copper", "gold", "redstone", "lapis", "diamond", "emerald");
    enum Neighbor { TUFF, AIR, SAME_BLOCK, OTHER }

    private TuffOreStyle() {}

    static boolean applies(int x, int y, int z, IntFunction<Neighbor> side) {
        if (edge(x) || edge(y) || edge(z)) return false;
        int tuff = 0;
        for (int i = 0; i < 6; i++) {
            Neighbor n = side.apply(i);
            if (n == Neighbor.TUFF) tuff++;
            else if (n != Neighbor.AIR && n != Neighbor.SAME_BLOCK) return false;
        }
        return tuff >= 4;
    }

    private static boolean edge(int v) {
        return (v & 15) == 0 || (v & 15) == 15;
    }

    // Match the existing strata ore generator's nugget mask and narrow bevel. Both base
    // variants use the common stone ore artwork; the actual mining properties never change.
    static int[] composite(int[] ore, int[] rock, int width, boolean coal) {
        if (ore.length != width * width || rock.length != ore.length || width <= 0) return null;
        int[] light = new int[ore.length];
        boolean[] mineral = new boolean[ore.length];
        int count = 0;
        for (int i = 0; i < ore.length; i++) {
            if ((ore[i] >>> 24) != 255 || (rock[i] >>> 24) != 255) return null;
            int r = ore[i] >> 16 & 255, g = ore[i] >> 8 & 255, b = ore[i] & 255;
            int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
            light[i] = (r + g + b) / 3;
            mineral[i] = coal ? light[i] <= 90 : chroma >= 14;
            if (mineral[i]) count++;
        }
        if (count == 0 || count == ore.length) return null;
        int[] out = rock.clone();
        for (int i = 0; i < out.length; i++) {
            if (mineral[i]) {
                out[i] = ore[i];
                continue;
            }
            boolean rim = i % width > 0 && mineral[i - 1] || i % width < width - 1 && mineral[i + 1]
                    || i >= width && mineral[i - width] || i + width < out.length && mineral[i + width];
            if (!rim) continue;
            int l = light[i];
            if (l > 112 && l < 142) continue;
            double f = l <= 112 ? Math.max(.74, .86 - (112 - l) * .004) : Math.min(1.16, 1.06 + (l - 142) * .004);
            int color = rock[i];
            out[i] = 0xff000000 | shade(color >> 16, f) << 16 | shade(color >> 8, f) << 8 | shade(color, f);
        }
        return out;
    }

    private static int shade(int channel, double factor) {
        return Math.min(255, (int) Math.round((channel & 255) * factor));
    }
}
