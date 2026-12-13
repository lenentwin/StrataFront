package dev.stratafront.client;

import java.util.regex.Pattern;

/** Pure Atlas navigation: input is text, never a game command or a spawn setting. */
final class AtlasNavigation {
    private static final Pattern INTEGER = Pattern.compile("[+-]?[0-9]+");
    private static final int MAX_TEXT = 96;

    record Point(int x, int z) {}
    record Limits(int x, int z) {}
    record Pixel(int x, int y) {}
    enum Issue { EMPTY, FORMAT, LIMIT }
    record Result(Point point, Issue issue) {
        boolean valid() { return point != null; }
    }

    private AtlasNavigation() {}

    static Limits limits(double span, int width, int height) {
        return new Limits(AtlasRaster.centerLimit(span),
            AtlasRaster.centerLimit(span * height / Math.max(1, width)));
    }

    /** Accept signed integer X Z, X Y Z, locator labels and Atlas's own /tp @s X Y Z. */
    static Result parse(String text, Limits limits) {
        if (text == null || text.isBlank()) return new Result(null, Issue.EMPTY);
        if (text.length() > MAX_TEXT || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return new Result(null, Issue.FORMAT);
        }
        String s = text.replace('\u2212', '-').replace('\u00a0', ' ').strip();
        String[] parts;
        int first = 0;
        if (s.startsWith("/")) {
            parts = s.split("[ \t]+");
            if (parts.length != 5 || !parts[0].equals("/tp") || !parts[1].equals("@s")) {
                return new Result(null, Issue.FORMAT);
            }
            first = 2;
        } else {
            if ((s.startsWith("[") && s.endsWith("]")) || (s.startsWith("(") && s.endsWith(")"))) {
                s = s.substring(1, s.length() - 1).strip();
            }
            parts = s.contains(",") ? s.split("[ \t]*,[ \t]*", -1) : s.split("[ \t]+");
            if (parts.length != 2 && parts.length != 3) return new Result(null, Issue.FORMAT);
        }
        for (int i = first; i < parts.length; i++) {
            if (!INTEGER.matcher(parts[i]).matches()) return new Result(null, Issue.FORMAT);
        }
        try {
            int x = Integer.parseInt(parts[first]);
            int z = Integer.parseInt(parts[parts.length - 1]);
            if (x < -limits.x() || x > limits.x() || z < -limits.z() || z > limits.z()) {
                return new Result(null, Issue.LIMIT);
            }
            if (parts.length - first == 3) Integer.parseInt(parts[first + 1]); // Validate Y, then discard it.
            return new Result(new Point(x, z), null);
        } catch (NumberFormatException overflow) {
            return new Result(null, Issue.LIMIT);
        }
    }

    /** Header button fits between the measured title and the seed at any supported GUI scale. */
    static AtlasParameterSearch.ButtonSlot header(int width, int titleWidth, int seedWidth) {
        int start = AtlasParameterSearch.MARGIN + titleWidth + 6;
        int end = width - AtlasParameterSearch.MARGIN - seedWidth - 6;
        int w = Math.clamp(end - start, 18, 116);
        return new AtlasParameterSearch.ButtonSlot((start + end - w) / 2, w);
    }

    record Dialog(int x, int y, int width, int height) {
        int left() { return x + 12; }
        int contentWidth() { return width - 24; }
        int inputY() { return y + 55; }
        int buttonsY() { return y + height - 31; }
        int buttonWidth() { return (contentWidth() - 6) / 2; }
    }

    static Dialog dialog(int width, int height) {
        int w = Math.min(406, width - 20);
        int h = 146;
        return new Dialog((width - w) / 2, (height - h) / 2, w, h);
    }

    /** In 3D only mark an actual visible sample of this X/Z, never the sky or an occluding ridge. */
    static Pixel marker(Point target, AtlasRaster.Raster left, AtlasRaster.Raster right, double split,
                        int width, int height) {
        AtlasRaster.View view = left.view();
        if (right != null && !view.equals(right.view())) return null;
        double fx = (target.x() - view.x()) / view.step() + view.width() * 0.5;
        double fz = (target.z() - view.z()) / view.step() + view.height() * 0.5;
        if (fx < 0 || fz < 0 || fx >= view.width() || fz >= view.height()) return null;
        int px = (int) (fx * width / view.width());
        if (view.layer() != AtlasRaster.Layer.RELIEF_3D) {
            return new Pixel(px, (int) (fz * height / view.height()));
        }
        int ix = (int) fx;
        int iz = (int) fz;
        px = (int) ((ix + 0.5) * width / view.width());
        AtlasRaster.Raster visible = right != null && px >= AtlasCompare.splitPixel(width, split) ? right : left;
        for (int row = 0; row < view.height(); row++) {
            if (visible.sourceRow(ix, row) == iz) {
                return new Pixel(px, (int) ((row + 0.5) * height / view.height()));
            }
        }
        return null;
    }
}
