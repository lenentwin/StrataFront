package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.VerticalBiomes;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.levelgen.GenerationStep;

/**
 * An immutable view of the two biome tags for this registry lifetime. Tags are
 * resolved on first use (not while the biome source codec is being decoded).
 * No tag member or holder is shared across worlds, registries or data packs.
 */
final class CaveBiomePalette {
    private static final String NS = "stratafront_wgo";
    private final List<Holder<Biome>> wet;
    private final List<Holder<Biome>> dry;

    CaveBiomePalette(HolderGetter<Biome> registry, Map<BiomeKind, Holder<Biome>> surface) {
        wet = candidates(registry, surface, "wet", "dry");
        dry = candidates(registry, surface, "dry", "wet");
    }

    Stream<Holder<Biome>> available() {
        return Stream.concat(wet.stream(), dry.stream());
    }

    Holder<Biome> choose(VerticalBiomes.Kind kind, long seed, int x, int z) {
        boolean isWet = kind == VerticalBiomes.Kind.WET;
        var options = isWet ? wet : dry;
        if (options.size() == 1) return options.getFirst();
        long salt = isWet ? 0x43f1129bce3ad3e7L : 0x2cab05f06c11ed95L;
        long hash = TerrainNoise.hash(seed ^ salt, Math.floorDiv(x, 256), Math.floorDiv(z, 256));
        return options.get(Math.floorMod(hash, options.size()));
    }

    private static List<Holder<Biome>> candidates(HolderGetter<Biome> registry,
            Map<BiomeKind, Holder<Biome>> surface, String zone, String opposite) {
        var fallback = registry.getOrThrow(key(zone));
        var tag = TagKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(NS, "vertical/" + zone));
        var members = registry.get(tag);
        if (members.isEmpty()) return List.of(fallback);
        // Keep this deterministic across pack order, common tags and duplicate entries.
        var sorted = new TreeMap<String, Holder<Biome>>();
        var other = key(opposite);
        for (var holder : members.get()) {
            if (!holder.isBound() || holder.unwrapKey().isEmpty() || holder.is(other)) continue;
            var id = holder.unwrapKey().orElseThrow().location();
            if (id.getNamespace().equals("minecraft") || surface.containsValue(holder)) continue;
            // Disabled woodland holders are deliberately absent from the source palette.
            if (id.toString().equals(BiomeKind.ALDER_CARR.id()) || id.toString().equals(BiomeKind.LARCH_WOODLAND.id())) continue;
            if (holder != fallback && !compatible(holder.value().getGenerationSettings(),
                    fallback.value().getGenerationSettings())) continue;
            sorted.put(id.toString(), holder);
        }
        return sorted.isEmpty() ? List.of(fallback) : List.copyOf(sorted.values());
    }

    private static ResourceKey<Biome> key(String zone) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(NS, zone + "_caves"));
    }

    /**
     * Do not import arbitrary surface features, carvers, or conflicting feature
     * orders. A metadata-only biome opts out of ores; to keep ores, a pack can
     * copy the bundled placement steps exactly (trailing empty steps ignored).
     */
    private static boolean compatible(BiomeGenerationSettings candidate, BiomeGenerationSettings source) {
        if (candidate.getCarvers(GenerationStep.Carving.AIR).iterator().hasNext()
            || candidate.getCarvers(GenerationStep.Carving.LIQUID).iterator().hasNext()) return false;
        var actual = candidate.features();
        var expected = source.features();
        if (actual.stream().allMatch(step -> step.size() == 0)) return true;
        for (int step = 0; step < Math.max(actual.size(), expected.size()); step++) {
            var a = step < actual.size() ? actual.get(step) : null;
            var b = step < expected.size() ? expected.get(step) : null;
            int size = a == null ? 0 : a.size();
            if (size != (b == null ? 0 : b.size())) return false;
            for (int i = 0; i < size; i++) {
                if (!a.get(i).is(b.get(i))) return false;
            }
        }
        return true;
    }
}
