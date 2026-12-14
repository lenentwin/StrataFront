package dev.stratafront.client;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;

/** North is -Z. A viewport stores only the geometry of the forecast, never a world handle. */
record FieldAtlasView(double x, double z, double span, int width, int height, AtlasRaster.Layer layer) {
    static final int MAX_SIDE = 283;
    private static final double DEFAULT_SPAN = 1024;
    private static final double MIN_SPAN = 128;
    private static final double MAX_SPAN = 8192;

    /** Private to one local session. Don't let a record's generated toString leak its arguments. */
    record Source(long seed, TerrainSettings settings, WorldBounds bounds) {
        TerrainEngine engine() { return new TerrainEngine(seed, settings, bounds); }

        @Override public String toString() { return "FieldAtlasSource[local]"; }
    }

    FieldAtlasView {
        if (width <= 0 || height <= 0 || !Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(span))
            throw new IllegalArgumentException("Invalid field map window");
        if (layer != AtlasRaster.Layer.BIOMES && layer != AtlasRaster.Layer.HEIGHT)
            throw new IllegalArgumentException("Not a field map layer");
        span = Math.clamp(span, MIN_SPAN, MAX_SPAN);
        x = AtlasRaster.clampCenter(x, span);
        z = AtlasRaster.clampCenter(z, span * height / width);
    }

    static FieldAtlasView around(int x, int z, int width, int height) {
        return new FieldAtlasView(x, z, DEFAULT_SPAN, width, height, AtlasRaster.Layer.BIOMES);
    }

    FieldAtlasView center(int blockX, int blockZ) {
        return new FieldAtlasView(blockX, blockZ, span, width, height, layer);
    }

    FieldAtlasView resize(int w, int h) {
        return new FieldAtlasView(x, z, span, w, h, layer);
    }

    FieldAtlasView layer(AtlasRaster.Layer choice) {
        return new FieldAtlasView(x, z, span, width, height, choice);
    }

    FieldAtlasView drag(double dx, double dy) {
        return new FieldAtlasView(x - dx * span / width, z - dy * span / width, span, width, height, layer);
    }

    FieldAtlasView zoom(double mx, double my, double scroll) {
        double next = Math.clamp(span * Math.pow(2, -Math.clamp(scroll, -8, 8) * 0.5), MIN_SPAN, MAX_SPAN);
        double change = (span - next) / width;
        return new FieldAtlasView(x + (mx - width * 0.5) * change, z + (my - height * 0.5) * change,
            next, width, height, layer);
    }

    int mapX(double blockX) { return (int) Math.floor(width * 0.5 + (blockX - x) * width / span); }
    int mapZ(double blockZ) { return (int) Math.floor(height * 0.5 + (blockZ - z) * width / span); }

    AtlasRaster.View sampleView() {
        // Odd dimensions put the center player's exact block in one texel at every zoom.
        double scale = Math.min(1.0, (double) MAX_SIDE / Math.max(width, height));
        int w = Math.max(1, (int) Math.round(width * scale)) | 1;
        int h = Math.max(1, (int) Math.round(height * scale)) | 1;
        return new AtlasRaster.View(x, z, span, w, h, layer);
    }

    boolean canRecolor(AtlasRaster.Raster result) {
        if (result == null) return false;
        AtlasRaster.View v = result.view();
        return layer(v.layer()).sampleView().equals(v);
    }

    AtlasCompare.Hit pick(AtlasRaster.Raster raster, double mx, double my) {
        return raster != null && sampleView().equals(raster.view())
            ? AtlasCompare.pick(raster, null, 0, width, height, mx, my) : null;
    }
}
