package dev.stratafront.compat.dh;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.world.StrataLodSurfaceDecorator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Thin Distant Horizons facade delegating proxy tree and surface structure overlay generation to
 * the engine-agnostic {@link StrataLodSurfaceDecorator}.
 */
final class StrataDhSurfaceDecorator {
    private static final ThreadLocal<TileOverlay> FACADE_POOL = ThreadLocal.withInitial(TileOverlay::new);

    private final StrataLodSurfaceDecorator delegate;

    StrataDhSurfaceDecorator(
        ServerLevel serverLevel,
        TerrainEngine terrain,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome
    ) {
        this.delegate = new StrataLodSurfaceDecorator(serverLevel, terrain, biomeHolders, fallbackBiome);
    }

    /**
     * Populates a pooled {@link TileOverlay} for a DH tile of size {@code width x width} columns,
     * covering world coordinates {@code [originX .. originX + width * step - 1]}.
     * Caller owns the returned pooled instance only until the next call on the same thread.
     */
    TileOverlay decorateTile(
        int originX,
        int originZ,
        int width,
        int stepBlocks,
        byte detailLevel,
        StrataSurfaceProvider.SurfaceSample[] samples
    ) {
        StrataLodSurfaceDecorator.TileOverlay src = this.delegate.decorateTile(
            originX, originZ, width, stepBlocks, detailLevel, samples
        );
        TileOverlay out = FACADE_POOL.get();
        out.wrap(src);
        return out;
    }

    static final class TileOverlay {
        private StrataLodSurfaceDecorator.TileOverlay backing;
        int[] lowerBot;
        int[] lowerTop;
        BlockState[] lowerBlock;
        int[] upperBot;
        int[] upperTop;
        BlockState[] upperBlock;
        boolean[] structMask;
        int treesPlaced;
        int structuresPlaced;

        void wrap(StrataLodSurfaceDecorator.TileOverlay src) {
            this.backing = src;
            this.lowerBot = src.lowerBot;
            this.lowerTop = src.lowerTop;
            this.lowerBlock = src.lowerBlock;
            this.upperBot = src.upperBot;
            this.upperTop = src.upperTop;
            this.upperBlock = src.upperBlock;
            this.structMask = src.structMask;
            this.treesPlaced = src.treesPlaced;
            this.structuresPlaced = src.structuresPlaced;
        }

        boolean hasLower(int idx) {
            return this.backing.hasLower(idx);
        }

        boolean hasUpper(int idx) {
            return this.backing.hasUpper(idx);
        }

        void clearRefs(int size) {
            if (this.backing != null) {
                this.backing.clearRefs(size);
            }
            this.backing = null;
            this.lowerBot = null;
            this.lowerTop = null;
            this.lowerBlock = null;
            this.upperBot = null;
            this.upperTop = null;
            this.upperBlock = null;
            this.structMask = null;
            if (size > 8192) {
                FACADE_POOL.remove();
            }
        }
    }
}
