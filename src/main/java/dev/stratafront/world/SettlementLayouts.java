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
    static final long VILLAGE_SALT = 0x51A7A01L;
    static final long OUTPOST_SALT = 0x51A7A02L;
    static final long MILL_SALT = 0x51A7A03L;
    static final long HILL_SALT = 0x51A7A04L;
    static final long FERRY_SALT = 0x51A7A05L;
    static final long CARAVANSERAI_SALT = 0x51A7A06L;
    static final long JUNGLE_SALT = 0x51A7A07L;

    private SettlementLayouts() {}

    /**
     * Deterministic frequency gate in [0, 1]: 0 disables completely, 1 preserves 100% of candidate sites.
     * Always pass the structure's owner chunk coordinates so all 3x3 neighbours agree.
     */
    static boolean passesFrequency(double frequency, long seed, int ownerCx, int ownerCz, long salt) {
        if (frequency <= 0.0) return false;
        if (frequency >= 1.0) return true;
        long h = seed ^ (ownerCx * 0x9E3779B97F4A7C15L) ^ (ownerCz * 0xBF58476D1CE4E5B9L) ^ salt;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        double roll = (h >>> 11) * 0x1.0p-53;
        return roll < frequency;
    }

    private record Layout(String name, int sx, int sz, int ox, int oz, int minRelief, int maxRelief,
                          boolean uphill, int probeLowZ, int probeHighZ) {
        Layout(String name, int sx, int sz, int ox, int oz, int maxRelief) {
            this(name, sx, sz, ox, oz, 0, maxRelief, false, 0, 0);
        }
    }

    private static final Layout MARKET_GREEN = new Layout("market_green", 69, 45, -29, -13, 6);
    private static final Layout TERRACE_VILLAGE = new Layout("terrace_village", 27, 25, -21, 2, 0, 12, true, 3, 21);
    private static final Layout DESERT_WELL = new Layout("desert_well", 30, 43, -15, -15, 10);
    private static final Layout SAVANNA_SQUARE = new Layout("savanna_square", 50, 29, -25, -14, 8);
    private static final Layout TAIGA_YARD = new Layout("taiga_yard", 36, 32, -12, -17, 8);
    private static final Layout SNOWY_LANE = new Layout("snowy_lane", 31, 32, -15, -15, 8);
    private static final Layout PLAINS_WATCH = new Layout("plains_watch", 17, 25, -7, -14, 4);
    private static final Layout ARID_OUTPOST = new Layout("arid_outpost", 23, 20, -10, -12, 5);
    private static final Layout SLOPE_WATCH = new Layout("slope_watch", 19, 24, -11, -12, 0, 12, true, -10, 9);

    private static List<Layout> candidates(String path, BiomeKind biome, ChunkPos chunk) {
        return switch (path) {
            case "village_plains" -> {
                if (biome == BiomeKind.PLAINS) {
                    yield ((chunk.x() + chunk.z()) & 1) == 0
                        ? List.of(MARKET_GREEN, TERRACE_VILLAGE)
                        : List.of(TERRACE_VILLAGE, MARKET_GREEN);
                }
                yield List.of(TERRACE_VILLAGE, MARKET_GREEN);
            }
            case "village_desert" -> List.of(DESERT_WELL);
            case "village_savanna" -> List.of(SAVANNA_SQUARE, TERRACE_VILLAGE);
            case "village_taiga" -> List.of(TAIGA_YARD, TERRACE_VILLAGE);
            case "village_snowy" -> List.of(SNOWY_LANE, TERRACE_VILLAGE);
            case "pillager_outpost" -> {
                if (biome == BiomeKind.PLAINS) {
                    yield List.of(PLAINS_WATCH, SLOPE_WATCH);
                }
                if (biome == BiomeKind.DESERT || biome == BiomeKind.SAVANNA
                    || biome == BiomeKind.BADLANDS || biome == BiomeKind.WOODED_BADLANDS
                    || biome == BiomeKind.DESERT_OASIS) {
                    yield List.of(ARID_OUTPOST, SLOPE_WATCH);
                }
                yield List.of(SLOPE_WATCH);
            }
            default -> List.of();
        };
    }

    private static Rotation chooseTurn(Layout spec, long seed, ChunkPos chunk, int x, int z, TerrainEngine terrain) {
        long key = seed + chunk.x() * 341873128712L + chunk.z() * 132897987541L;
        Rotation fallback = Rotation.values()[(int) (key >>> 16) & 3];
        if (!spec.uphill()) return fallback;
        Rotation best = fallback;
        int bestRise = Integer.MIN_VALUE;
        for (int i = 0; i < 4; i++) {
            Rotation turn = Rotation.values()[(fallback.ordinal() + i) & 3];
            BlockPos loP = new BlockPos(0, 0, spec.probeLowZ()).rotate(turn);
            BlockPos hiP = new BlockPos(0, 0, spec.probeHighZ()).rotate(turn);
            int rise = terrain.sample(x + hiP.getX(), z + hiP.getZ()).height()
                - terrain.sample(x + loP.getX(), z + loP.getZ()).height();
            if (rise > bestRise) {
                bestRise = rise;
                best = turn;
            }
        }
        return best;
    }

    /**
     * Pure-terrain prediction matching {@link #select}: returns the custom layout name (e.g. {@code "terrace_village"})
     * and anchor Y if {@code structurePath} at {@code chunk} will be replaced by a custom layout, or {@code null}.
     */
    record Predicted(String name, int y) {}

    static Predicted predict(String structurePath, long seed, ChunkPos chunk, TerrainEngine terrain) {
        if (structurePath.startsWith("village_")) {
            if (!passesFrequency(terrain.settings().villageFrequency(), seed, chunk.x(), chunk.z(), VILLAGE_SALT)) {
                return null;
            }
        } else if (structurePath.equals("pillager_outpost")) {
            if (!passesFrequency(terrain.settings().outpostFrequency(), seed, chunk.x(), chunk.z(), OUTPOST_SALT)) {
                return null;
            }
        } else {
            return null;
        }
        int x = chunk.getMinBlockX() + 8, z = chunk.getMinBlockZ() + 8;
        List<Layout> specs = candidates(structurePath, terrain.surfaceBiome(x, z), chunk);
        for (Layout spec : specs) {
            int anchorY = evalAnchorY(spec, seed, chunk, x, z, terrain);
            if (anchorY != Integer.MIN_VALUE) {
                return new Predicted(spec.name(), anchorY);
            }
        }
        return null;
    }

    private static int evalAnchorY(Layout spec, long seed, ChunkPos chunk, int x, int z, TerrainEngine terrain) {
        Rotation turn = chooseTurn(spec, seed, chunk, x, z, terrain);
        BlockPos corner = new BlockPos(spec.ox(), 0, spec.oz()).rotate(turn);
        int bx = x + corner.getX();
        int bz = z + corner.getZ();
        BlockPos far = new BlockPos(spec.sx() - 1, 0, spec.sz() - 1).rotate(turn);
        int minX = Math.min(bx, bx + far.getX());
        int maxX = Math.max(bx, bx + far.getX());
        int minZ = Math.min(bz, bz + far.getZ());
        int maxZ = Math.max(bz, bz + far.getZ());
        int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        for (int u = minX; u <= maxX; u++) {
            for (int v = minZ; v <= maxZ; v++) {
                var column = terrain.sample(u, v);
                if (column.waterLevel() > column.height()) return Integer.MIN_VALUE;
                high = Math.max(high, column.height());
                low = Math.min(low, column.height());
                if (high - low > spec.maxRelief()) return Integer.MIN_VALUE;
            }
        }
        if (high - low < spec.minRelief()) return Integer.MIN_VALUE;
        return spec.uphill() ? low + Math.floorDiv(high - low, 3) : Math.floorDiv(low + high, 2);
    }

    static StructureStart select(StructureStart start, Identifier id, long seed, TerrainEngine terrain,
                                 StructureTemplateManager templates) {
        if (id == null || !id.getNamespace().equals("minecraft")) return start;
        String structurePath = id.getPath();
        var chunk = start.getChunkPos();
        if (structurePath.startsWith("village_")) {
            if (!passesFrequency(terrain.settings().villageFrequency(), seed, chunk.x(), chunk.z(), VILLAGE_SALT)) {
                return start;
            }
        } else if (structurePath.equals("pillager_outpost")) {
            if (!passesFrequency(terrain.settings().outpostFrequency(), seed, chunk.x(), chunk.z(), OUTPOST_SALT)) {
                return start;
            }
        } else {
            return start;
        }
        int x = chunk.getMinBlockX() + 8, z = chunk.getMinBlockZ() + 8;
        List<Layout> specs = candidates(structurePath, terrain.surfaceBiome(x, z), chunk);
        if (specs.isEmpty()) return start;
        for (Layout spec : specs) {
            StructureStart placed = tryLayout(start, spec, seed, chunk, x, z, terrain, templates);
            if (placed != null) return placed;
        }
        return start;
    }

    private static StructureStart tryLayout(StructureStart start, Layout spec, long seed, ChunkPos chunk,
                                            int x, int z, TerrainEngine terrain, StructureTemplateManager templates) {
        Rotation turn = chooseTurn(spec, seed, chunk, x, z, terrain);
        String path = "stratafront_wgo:settlements/" + spec.name();
        var template = templates.get(Identifier.parse(path));
        if (template.isEmpty()) return null;
        var size = template.get().getSize();
        if (size.getX() != spec.sx() || size.getZ() != spec.sz()) return null;
        BlockPos corner = new BlockPos(spec.ox(), 0, spec.oz()).rotate(turn);
        var element = StructurePoolElement.single(path).apply(StructureTemplatePool.Projection.RIGID);
        BlockPos base = new BlockPos(x, 0, z).offset(corner);
        var footprint = element.getBoundingBox(templates, base, turn);
        int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        for (int u = footprint.minX(); u <= footprint.maxX(); u++) {
            for (int v = footprint.minZ(); v <= footprint.maxZ(); v++) {
                var column = terrain.sample(u, v);
                if (column.waterLevel() > column.height()) return null;
                high = Math.max(high, column.height());
                low = Math.min(low, column.height());
                if (high - low > spec.maxRelief()) return null;
            }
        }
        if (high - low < spec.minRelief()) return null;
        // Strata's terrain integration levels the dry footprint to groundY - 1.
        // Terraced layouts sit slightly lower (low + (high-low)/3) so upper terraces meet the slope naturally.
        int anchorY = spec.uphill() ? low + Math.floorDiv(high - low, 3) : Math.floorDiv(low + high, 2);
        BlockPos anchor = base.above(anchorY);
        var box = element.getBoundingBox(templates, anchor, turn);
        var piece = new PoolElementStructurePiece(templates, element, anchor, 1, turn, box,
            LiquidSettings.IGNORE_WATERLOGGING);
        return new StructureStart(start.getStructure(), chunk, start.getReferences(),
            new PiecesContainer(List.of(piece)));
    }
}
