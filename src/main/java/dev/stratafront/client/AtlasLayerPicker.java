package dev.stratafront.client;

import java.util.List;

final class AtlasLayerPicker {
    private static final int COLUMNS = 3;
    private static final int GAP = 4;
    private static final int INSET = 10;
    private static final int BUTTON_STEP = 22;
    private static final int SWATCH_STEP = 10;
    static final List<AtlasRaster.Layer> MAP_LAYERS = List.of(
        AtlasRaster.Layer.BIOMES,
        AtlasRaster.Layer.REGIONS,
        AtlasRaster.Layer.HEIGHT,
        AtlasRaster.Layer.RIVERS,
        AtlasRaster.Layer.RIVER_STYLES,
        AtlasRaster.Layer.VEGETATION,
        AtlasRaster.Layer.WATER_DEPTH,
        AtlasRaster.Layer.SLOPE,
        AtlasRaster.Layer.RELIEF_3D,
        AtlasRaster.Layer.PROVINCES,
        AtlasRaster.Layer.TEMPERATURE,
        AtlasRaster.Layer.HUMIDITY,
        AtlasRaster.Layer.MARINE_REGIONS,
        AtlasRaster.Layer.SEAFLOOR,
        AtlasRaster.Layer.OCEAN_DEPTH
    );

    static AtlasLayerPicker.Layout layout(int width, int height, int layers) {
        int w = Math.min(484, width - 16);
        int h = Math.min(236, height - 4);
        return new AtlasLayerPicker.Layout((width - w) / 2, (height - h) / 2, w, h, (layers + 3 - 1) / 3);
    }

    static AtlasRaster.Layer adjacentLayer(AtlasRaster.Layer active, int delta) {
        return MAP_LAYERS.get(Math.floorMod(MAP_LAYERS.indexOf(active) + delta, MAP_LAYERS.size()));
    }

    private AtlasLayerPicker() {
    }

    record Cell(int x, int y, int width, int height) {
        boolean contains(int px, int py) {
            return px >= this.x && px < this.x + this.width && py >= this.y && py < this.y + this.height;
        }
    }

    record Layout(int x, int y, int width, int height, int rows) {
        int legendY() {
            return this.y + 24 + this.rows * 22 + 3;
        }

        AtlasLayerPicker.Cell button(int i) {
            return this.grid(i, this.y + 22, 22, 20);
        }

        AtlasLayerPicker.Cell swatch(int i) {
            return this.grid(i, this.legendY() + 12, 10, 9);
        }

        AtlasLayerPicker.Cell closeButton() {
            return new AtlasLayerPicker.Cell(this.x + this.width / 2 - 42, this.y + this.height - 23, 84, 20);
        }

        private AtlasLayerPicker.Cell grid(int i, int top, int step, int h) {
            int col = i % 3;
            int available = this.width - 20 - 8;
            int start = col * available / 3;
            return new AtlasLayerPicker.Cell(this.x + 10 + start + col * 4, top + i / 3 * step, (col + 1) * available / 3 - start, h);
        }
    }
}
