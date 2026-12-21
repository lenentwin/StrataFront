package dev.stratafront.terrain;

import java.util.Arrays;

final class TsingySupport {
    private static final BiomeKind SPIRE = BiomeKind.TSINGY_SPIRES;
    private static final BiomeKind[] KINDS = BiomeKind.values();
    private static final int CAP = 384;
    private static final int[] DX = new int[]{1, 0, -1, 0};
    private static final int[] DZ = new int[]{0, 1, 0, -1};
    private final int limit;
    private final long seed;
    private final java.util.concurrent.atomic.AtomicLong trimEpoch = new java.util.concurrent.atomic.AtomicLong();
    private final ThreadLocal<TsingySupport.Walk> local = ThreadLocal.withInitial(() -> new TsingySupport.Walk(this.trimEpoch.get()));

    TsingySupport(long seed, TerrainSettings s) {
        this.seed = seed;
        double w = s.option(WorldOption.MIN_BIOME_WIDTH) * 0.74;
        double area = Math.max(s.option(WorldOption.MIN_BIOME_AREA) * 0.55, w * w);
        this.limit = (int)Math.clamp(Math.ceil(area), 32.0, 384.0);
    }

    void clearCaches() {
        this.trimEpoch.incrementAndGet();
        this.local.remove();
    }

    private static long key(int x, int z) {
        return (long)x << 32 ^ z & 4294967295L;
    }

    private boolean preserve(int x, int z, TerrainEngine.Column c) {
        return c.waterLevel() != Integer.MIN_VALUE
            || c.lake()
            || c.river()
            || c.waterfall()
            || c.underground().present()
            || TerrainEngine.tsingySpireLift(this.seed, x, z, c.slope(), c.ecotone(), c.riverInfluence(), c.lakeInfluence()) > 0.001;
    }

    BiomeKind resolve(int x, int z, RegionalSupport.Probe source) {
        TsingySupport.Walk w = this.local.get();
        long currentEpoch = this.trimEpoch.get();
        if (w.epoch != currentEpoch) {
            this.local.remove();
            w = this.local.get();
        }
        long start = key(x, z);
        BiomeKind known = w.known(start);
        if (known != null) {
            return known;
        }

        w.begin(start);

        for (int i = 0; i < w.size; i++) {
            int xx = (int)(w.queue[i] >> 32);
            int zz = (int)w.queue[i];

            for (int dir = 0; dir < 4; dir++) {
                int a = xx + DX[dir];
                int b = zz + DZ[dir];
                long k = key(a, b);
                if (!w.contains(k)) {
                    BiomeKind verdict = w.known(k);
                    if (verdict != null) {
                        return w.finish(verdict);
                    }

                    TerrainEngine.Column c = source.at(a, b);
                    if (c.biome() == SPIRE) {
                        if (this.preserve(a, b, c)) {
                            return w.finish(SPIRE);
                        }

                        w.visit(k);
                        if (w.size >= this.limit) {
                            return w.finish(SPIRE);
                        }
                    } else if (c.waterLevel() == Integer.MIN_VALUE && !c.underground().present()) {
                        switch (c.biome()) {
                            case PLAINS:
                            case FOREST:
                            case BIRCH_FOREST:
                            case FLOWER_FOREST:
                            case JUNGLE:
                            case BAMBOO_JUNGLE:
                            case MEADOW:
                            case DARK_FOREST:
                            case SAVANNA:
                            case BEACH:
                            case STONY_SHORE:
                            case TAIGA:
                            case OLD_GROWTH_PINE_TAIGA:
                            case SNOWY_TAIGA:
                            case SHIELD:
                            case GROVE:
                            case CHERRY_GROVE:
                            case WOODED_BADLANDS:
                                w.votes[c.biome().ordinal()]++;
                        }
                    }
                }
            }
        }

        int best = 0;
        BiomeKind winner = SPIRE;

        for (int i = 0; i < KINDS.length; i++) {
            if (w.votes[i] > best) {
                best = w.votes[i];
                winner = KINDS[i];
            }
        }

        return w.finish(winner);
    }

    private static final class Walk {
        private static final int MASK = 4095;
        private final long[] keys = new long[4096];
        private final BiomeKind[] done = new BiomeKind[4096];
        private final int[] votes = new int[TsingySupport.KINDS.length];
        private final long[] queue = new long[384];
        private final int[] linked = new int[384];
        private final int[] heads = new int[512];
        private int size;
        private long epoch;

        Walk(long epoch) {
            this.epoch = epoch;
        }

        BiomeKind known(long key) {
            int i = (int)TerrainNoise.mix(key) & 4095;
            return this.keys[i] == key ? this.done[i] : null;
        }

        void begin(long key) {
            this.size = 0;
            Arrays.fill(this.heads, -1);
            Arrays.fill(this.votes, 0);
            this.visit(key);
        }

        boolean contains(long key) {
            for (int i = this.heads[(int)TerrainNoise.mix(key) & 511]; i >= 0; i = this.linked[i]) {
                if (key == this.queue[i]) {
                    return true;
                }
            }

            return false;
        }

        void visit(long key) {
            int slot = (int)TerrainNoise.mix(key) & 511;
            this.linked[this.size] = this.heads[slot];
            this.heads[slot] = this.size;
            this.queue[this.size++] = key;
        }

        BiomeKind finish(BiomeKind answer) {
            for (int j = 0; j < this.size; j++) {
                long key = this.queue[j];
                int i = (int)TerrainNoise.mix(key) & 4095;
                this.keys[i] = key;
                this.done[i] = answer;
            }

            return answer;
        }
    }
}
