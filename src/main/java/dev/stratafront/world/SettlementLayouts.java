package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/** Replace only an eligible vanilla start. Keep its registry identity and references. */
final class SettlementLayouts {
    private SettlementLayouts() {}

    private record Layout(String name, int sx, int sz, int ox, int oz, int maxRelief) {}

    private static Layout match(String path, BiomeKind biome, ChunkPos chunk) {
        return switch (path) {
            case "village_plains" -> biome == BiomeKind.PLAINS && (chunk.x() + chunk.z()) % 3 == 0
                ? new Layout("market_green", 69, 45, -29, -13, 4) : null;
            case "village_desert" -> biome == BiomeKind.DESERT && ((chunk.x() + chunk.z()) & 1) == 0
                ? new Layout("desert_well", 30, 43, -15, -15, 8) : null;
            case "village_savanna" -> biome == BiomeKind.SAVANNA && ((chunk.x() + chunk.z()) & 1) == 0
                ? new Layout("savanna_square", 50, 29, -25, -14, 4) : null;
            case "village_taiga" -> (biome == BiomeKind.TAIGA || biome == BiomeKind.OLD_GROWTH_PINE_TAIGA)
                && ((chunk.x() + chunk.z()) & 1) == 0
                ? new Layout("taiga_yard", 36, 32, -12, -17, 4) : null;
            case "village_snowy" -> (biome == BiomeKind.SNOWY_PLAINS || biome == BiomeKind.SNOWY_TAIGA)
                && ((chunk.x() + chunk.z()) & 1) == 0
                ? new Layout("snowy_lane", 31, 32, -15, -15, 4) : null;
            case "pillager_outpost" -> {
                if (biome == BiomeKind.PLAINS) {
                    yield new Layout("plains_watch", 17, 25, -7, -14, 2);
                }
                if (biome == BiomeKind.DESERT || biome == BiomeKind.SAVANNA
                    || biome == BiomeKind.BADLANDS || biome == BiomeKind.WOODED_BADLANDS) {
                    yield new Layout("arid_outpost", 23, 20, -10, -12, 3);
                }
                yield null;
            }
            default -> null;
        };
    }

    static StructureStart select(StructureStart start, Identifier id, long seed, TerrainEngine terrain,
                                 StructureTemplateManager templates) {
        if (id == null || !id.getNamespace().equals("minecraft")) return start;
        var chunk = start.getChunkPos();
        int x = chunk.getMinBlockX() + 8, z = chunk.getMinBlockZ() + 8;
        Layout spec = match(id.getPath(), terrain.surfaceBiome(x, z), chunk);
        if (spec == null) return start;
        long key = seed + chunk.x() * 341873128712L + chunk.z() * 132897987541L;
        Rotation turn = Rotation.values()[(int) (key >>> 16) & 3];
        String path = "stratafront_wgo:settlements/" + spec.name();
        var template = templates.get(Identifier.parse(path));
        if (template.isEmpty()) return start;
        var size = template.get().getSize();
        if (size.getX() != spec.sx() || size.getZ() != spec.sz()) return start;
        BlockPos corner = new BlockPos(spec.ox(), 0, spec.oz()).rotate(turn);
        var element = StructurePoolElement.single(path).apply(StructureTemplatePool.Projection.RIGID);
        BlockPos base = new BlockPos(x, 0, z).offset(corner);
        var footprint = element.getBoundingBox(templates, base, turn);
        int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        for (int u = footprint.minX(); u <= footprint.maxX(); u++) {
            for (int v = footprint.minZ(); v <= footprint.maxZ(); v++) {
                var column = terrain.sample(u, v);
                if (column.waterLevel() > column.height()) return start;
                high = Math.max(high, column.height());
                low = Math.min(low, column.height());
                if (high - low > spec.maxRelief()) return start;
            }
        }
        // Strata's terrain integration levels the dry footprint to groundY - 1.
        BlockPos anchor = base.above(Math.floorDiv(low + high, 2));
        var box = element.getBoundingBox(templates, anchor, turn);
        var piece = new PoolElementStructurePiece(templates, element, anchor, 1, turn, box,
            LiquidSettings.IGNORE_WATERLOGGING);
        return new StructureStart(start.getStructure(), chunk, start.getReferences(),
            new PiecesContainer(List.of(piece)));
    }
}