package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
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

    static StructureStart select(StructureStart start, Identifier id, long seed, TerrainEngine terrain,
                                 StructureTemplateManager templates) {
        if (id == null || !id.getNamespace().equals("minecraft")) return start;
        boolean village = id.getPath().equals("village_plains");
        if (!village && !id.getPath().equals("pillager_outpost")) return start;
        var chunk = start.getChunkPos();
        if (village && (chunk.x() + chunk.z()) % 3 != 0) return start;
        int x = chunk.getMinBlockX() + 8, z = chunk.getMinBlockZ() + 8;
        if (terrain.surfaceBiome(x, z) != BiomeKind.PLAINS) return start;
        long key = seed + chunk.x() * 341873128712L + chunk.z() * 132897987541L;
        Rotation turn = Rotation.values()[(int) (key >>> 16) & 3];
        String path = "stratafront_wgo:settlements/" + (village ? "market_green" : "plains_watch");
        var template = templates.get(Identifier.parse(path));
        if (template.isEmpty()) return start;
        var size = template.get().getSize();
        if (size.getX() != (village ? 69 : 17) || size.getZ() != (village ? 45 : 25)) return start;
        BlockPos corner = new BlockPos(village ? -29 : -7, 0, village ? -13 : -14).rotate(turn);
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
                if (high - low > (village ? 4 : 2)) return start;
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