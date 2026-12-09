package dev.stratafront.terrain;

/** Max Y is exclusive, matching the dimension JSON's min_y plus height. */
public record WorldBounds(int minY, int maxY, int seaLevel) {
    public WorldBounds {
        if ((minY & 15) != 0 || (maxY & 15) != 0 || minY > seaLevel - 16 || maxY < seaLevel + 48) {
            throw new IllegalArgumentException("Invalid Stratafront dimension bounds: " + minY + ".." + maxY);
        }
    }

    public int height() {
        return maxY - minY;
    }
}
