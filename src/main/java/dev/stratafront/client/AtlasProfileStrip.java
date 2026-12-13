package dev.stratafront.client;

/** Pixel geometry for the existing ruler. No texture, terrain or divider state is retained. */
final class AtlasProfileStrip {
    static final int HEIGHT = 38;
    static final int ROWS = 18;
    private static final int TOP = 26; // Leave the compass, comparison labels and toast alone.
    private static final int GAP = 4;
    final AtlasProfile profile;
    final Trace left;
    final Trace right;

    AtlasProfileStrip(AtlasProfile profile, int mapWidth, int mapHeight) {
        this.profile = profile;
        int width = plotWidth(mapWidth, mapHeight, profile.size());
        left = width == 0 ? null : new Trace(profile, profile.left(), width);
        right = width == 0 || profile.right() == null ? null : new Trace(profile, profile.right(), width);
    }

    /** Zero means text in the legend row, not a squeezed chart over the map. */
    static int plotWidth(int mapWidth, int mapHeight, int samples) {
        if (samples < 2 || mapHeight < 146 || mapWidth < 204) return 0;
        return Math.min(360, mapWidth - 20);
    }

    /** Map-local Y; prefer the bottom but keep the pointer clear and avoid endpoints when possible. */
    static int offset(int mapHeight, int start, int end, int pointer) {
        int bottom = mapHeight - HEIGHT - GAP;
        boolean topClear = !near(start, TOP) && !near(end, TOP);
        boolean avoidBottom = topClear && (near(start, bottom) || near(end, bottom));
        return near(pointer, bottom) || (avoidBottom && !near(pointer, TOP)) ? TOP : bottom;
    }

    private static boolean near(int y, int top) {
        return y >= top - GAP && y < top + HEIGHT + GAP;
    }

    /** The hover card takes the freer end of the remaining band, never a plot or compass row. */
    static int hoverY(int mapHeight, int offset, int pointer, int cardHeight) {
        int first = offset == TOP ? TOP + HEIGHT + GAP : TOP;
        int last = offset == TOP ? mapHeight - GAP : offset - GAP;
        return pointer > (first + last) / 2 ? first : last - cardHeight;
    }

    /** Each column spans the samples it contains. Keep narrow peaks even when zoomed out. */
    static final class Trace {
        final int[] top, bottom;
        final boolean[] water;

        Trace(AtlasProfile profile, AtlasProfile.Curve curve, int width) {
            top = new int[width];
            bottom = new int[width];
            water = new boolean[width];
            int x = 0, y = row(profile, curve.y(0));
            top[0] = bottom[0] = y;
            for (int i = 0; i < profile.size(); i++) {
                int nextX = (int) Math.round((double) i * (width - 1) / (profile.size() - 1));
                int nextY = row(profile, curve.y(i));
                // No interpolated shoreline: only actual water samples mark the strip.
                water[nextX] |= curve.water(i);
                if (nextX == x) {
                    top[x] = Math.min(top[x], nextY);
                    bottom[x] = Math.max(bottom[x], nextY);
                } else {
                    int previous = y;
                    for (int col = x + 1; col <= nextX; col++) {
                        int current = y + (int) Math.round((double) (nextY - y) * (col - x) / (nextX - x));
                        top[col] = Math.min(previous, current);
                        bottom[col] = Math.max(previous, current);
                        previous = current;
                    }
                }
                x = nextX;
                y = nextY;
            }
        }

        private static int row(AtlasProfile profile, int y) {
            double range = (double) profile.maxY() - profile.minY();
            return range == 0 ? ROWS / 2 : (int) Math.round((profile.maxY() - (double) y) * (ROWS - 1) / range);
        }
    }
}
