package dev.stratafront.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.MapCodec;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/** Reload-local block atlas sprites only. No external files or copied vanilla images in the jar. */
final class TuffOreSprites implements SpriteSource {
    static final Identifier TYPE = Identifier.fromNamespaceAndPath("stratafront_wgo", "tuff_ore_faces");
    static final MapCodec<TuffOreSprites> CODEC = MapCodec.unit(new TuffOreSprites());
    private static final int SIZE = 16;

    @Override public MapCodec<TuffOreSprites> codec() { return CODEC; }

    private static Resource vanilla(ResourceManager manager, String path) {
        return manager.getResource(Identifier.withDefaultNamespace(path))
                .filter(r -> "vanilla".equals(r.sourcePackId())).orElse(null);
    }

    private static boolean standard(ResourceManager manager, String block) {
        return vanilla(manager, "blockstates/" + block + ".json") != null
                && vanilla(manager, "models/block/" + block + ".json") != null
                && vanilla(manager, "textures/block/" + block + ".png") != null;
    }

    private static Identifier sprite(String ore) {
        return Identifier.fromNamespaceAndPath("stratafront_wgo", "block/tuff_face/" + ore);
    }

    static Map<Identifier, Identifier> candidates(ResourceManager manager) {
        if (!standard(manager, "tuff") || vanilla(manager, "models/block/cube_all.json") == null
                || vanilla(manager, "models/block/cube.json") == null
                || vanilla(manager, "models/block/block.json") == null) return Map.of();
        Map<Identifier, Identifier> result = new HashMap<>();
        for (String ore : TuffOreStyle.ORES) {
            String name = ore + "_ore";
            if (!standard(manager, name)) continue;
            result.put(Identifier.withDefaultNamespace(name), sprite(ore));
            if (standard(manager, "deepslate_" + name))
                result.put(Identifier.withDefaultNamespace("deepslate_" + name), sprite(ore));
        }
        return Map.copyOf(result);
    }

    @Override public void run(ResourceManager resources, Output output) {
        Resource tuff = vanilla(resources, "textures/block/tuff.png");
        if (tuff == null) return;
        for (String ore : TuffOreStyle.ORES) {
            Resource stoneOre = vanilla(resources, "textures/block/" + ore + "_ore.png");
            if (stoneOre == null) continue;
            Identifier target = sprite(ore);
            output.add(target, loader -> compose(target, stoneOre, tuff, ore.equals("coal")));
        }
    }

    private static int[] read(Resource resource) throws IOException {
        try (var stream = resource.open(); var image = NativeImage.read(stream)) {
            return image.getWidth() == SIZE && image.getHeight() == SIZE ? image.getPixels() : null;
        }
    }

    private static SpriteContents compose(Identifier id, Resource ore, Resource tuff, boolean coal) {
        NativeImage result = null;
        try {
            int[] rock = read(tuff), inclusions = read(ore);
            if (rock == null || inclusions == null) return null;
            int[] pixels = TuffOreStyle.composite(inclusions, rock, SIZE, coal);
            if (pixels == null) return null;
            result = new NativeImage(SIZE, SIZE, false);
            for (int i = 0; i < pixels.length; i++) result.setPixel(i % SIZE, i / SIZE, pixels[i]);
            return new SpriteContents(id, new FrameSize(SIZE, SIZE), result);
        } catch (IOException | RuntimeException unsupported) {
            if (result != null) result.close();
            // The atlas omits null loaders. The model check also rejects the missing sprite.
            return null;
        }
    }
}
