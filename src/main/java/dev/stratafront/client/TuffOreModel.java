package dev.stratafront.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadTransform;
import net.fabricmc.fabric.api.client.rendering.v1.SpriteSourceRegistry;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Only rebase the six ordinary cube faces while compiling a section from its immutable copy. */
final class TuffOreModel implements BlockStateModel {
    private static final Direction[] SIDES = Direction.values();
    private final BlockStateModel original;
    private final TextureAtlasSprite from;
    private final TextureAtlasSprite to;
    private final QuadTransform rebase = this::rebase;

    private TuffOreModel(BlockStateModel original, TextureAtlasSprite from, TextureAtlasSprite to) {
        this.original = original;
        this.from = from;
        this.to = to;
    }

    static void register() {
        SpriteSourceRegistry.register(TuffOreSprites.TYPE, TuffOreSprites.CODEC);
        PreparableModelLoadingPlugin.<Map<Identifier, Identifier>>register(
                (state, executor) -> CompletableFuture.supplyAsync(
                        () -> TuffOreSprites.candidates(state.resourceManager()), executor),
                (skins, context) -> context.modifyBlockModelAfterBake().register((model, bake) -> {
                    if (model == null || model.getClass() != SingleVariant.class) return model;
                    Identifier block = BuiltInRegistries.BLOCK.getKey(bake.state().getBlock());
                    Identifier skin = skins.get(block);
                    if (skin == null) return model;
                    var base = model.particleMaterial();
                    if (base.forceTranslucent() || !ordinaryCube(model, block, base.sprite())) return model;
                    var material = bake.baker().materials().get(new Material(skin), skin::toString);
                    if (material == null || !supported(material.sprite(), skin)) return model;
                    return new TuffOreModel(model, base.sprite(), material.sprite());
                }));
    }

    private static boolean supported(TextureAtlasSprite sprite, Identifier id) {
        return sprite != null && id.equals(sprite.contents().name()) && !sprite.contents().isAnimated()
                && sprite.contents().width() == 16 && sprite.contents().height() == 16
                && sprite.getU1() > sprite.getU0() && sprite.getV1() > sprite.getV0();
    }

    private static boolean ordinaryCube(BlockStateModel model, Identifier block, TextureAtlasSprite sprite) {
        if (!supported(sprite, Identifier.withDefaultNamespace("block/" + block.getPath()))) return false;
        var parts = new ArrayList<BlockStateModelPart>(1);
        model.collectParts(RandomSource.create(0L), parts);
        if (parts.size() != 1 || !parts.getFirst().getQuads(null).isEmpty()) return false;
        for (Direction side : SIDES) {
            var quads = parts.getFirst().getQuads(side);
            if (quads.size() != 1) return false;
            var face = quads.getFirst();
            if (face.direction() != side || face.materialInfo().sprite() != sprite
                    || face.materialInfo().isTinted()) return false;
            int vertices = 0;
            for (int i = 0; i < 4; i++) {
                var p = face.position(i);
                if (!unit(p.x()) || !unit(p.y()) || !unit(p.z())) return false;
                int x = (int) p.x(), y = (int) p.y(), z = (int) p.z();
                if (side.getAxis().choose(x, y, z) != (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0))
                    return false;
                vertices |= 1 << (x + 2 * y + 4 * z);
            }
            if (Integer.bitCount(vertices) != 4) return false;
        }
        return true;
    }

    private static boolean unit(float v) { return v == 0 || v == 1; }

    @Override public void collectParts(RandomSource random, List<BlockStateModelPart> parts) {
        original.collectParts(random, parts);
    }
    @Override public Material.Baked particleMaterial() { return original.particleMaterial(); }
    @Override public int materialFlags() { return original.materialFlags(); }

    // No geometry cache key: the result depends on neighbors, not merely the state.
    @Override public void emitQuads(QuadEmitter emitter, BlockAndTintGetter view, BlockPos pos, BlockState state,
                                    RandomSource random, Predicate<Direction> cull) {
        if (view == null || pos == null || state == null || view.getClass() != RenderSectionRegion.class || !inTuff(view, pos, state)) {
            original.emitQuads(emitter, view, pos, state, random, cull);
            return;
        }
        emitter.pushTransform(rebase);
        try {
            original.emitQuads(emitter, view, pos, state, random, cull);
        } finally {
            emitter.popTransform();
        }
    }

    private static boolean inTuff(BlockAndTintGetter view, BlockPos pos, BlockState state) {
        var cursor = new BlockPos.MutableBlockPos();
        return TuffOreStyle.applies(pos.getX(), pos.getY(), pos.getZ(), side -> {
            BlockState b = view.getBlockState(cursor.setWithOffset(pos, SIDES[side]));
            if (b == null) return TuffOreStyle.Neighbor.OTHER;
            if (b.is(Blocks.TUFF)) return TuffOreStyle.Neighbor.TUFF;
            if (b.isAir()) return TuffOreStyle.Neighbor.AIR;
            return b.is(state.getBlock()) ? TuffOreStyle.Neighbor.SAME_BLOCK : TuffOreStyle.Neighbor.OTHER;
        });
    }

    private boolean rebase(MutableQuadView quad) {
        // Preserve the original atlas-space UV inset, winding, lighting, tint and culling.
        for (int i = 0; i < 4; i++) {
            float u = (quad.u(i) - from.getU0()) / (from.getU1() - from.getU0());
            float v = (quad.v(i) - from.getV0()) / (from.getV1() - from.getV0());
            quad.uv(i, to.getU(u), to.getV(v));
        }
        return true;
    }
}
