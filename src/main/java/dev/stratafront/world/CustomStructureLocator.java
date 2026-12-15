package dev.stratafront.world;

import com.mojang.datafixers.util.Pair;
import dev.stratafront.terrain.TerrainEngine;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import org.jetbrains.annotations.Nullable;

/**
 * Exact deterministic locator backing {@code /locate structure stratafront_wgo:...} and
 * {@code /locate structure #stratafront_wgo:...} (village, village_type, outpost, mill, landmark, all).
 */
final class CustomStructureLocator {
    private static final int MAX_GRID_RING = 260;
    private static final int MAX_SET_RING = 90;

    private CustomStructureLocator() {}

    static @Nullable Pair<BlockPos, Holder<Structure>> findNearest(
        ServerLevel level,
        StrataBiomeSource biomeSource,
        TerrainEngine terrain,
        boolean meadowMills,
        boolean stoneMills,
        boolean settlementLayouts,
        HolderSet<Structure> structureSet,
        BlockPos origin,
        int radiusChunks
    ) {
        if (!level.structureManager().shouldGenerateStructures()) {
            return null;
        }
        Map<String, Holder<Structure>> targets = new HashMap<>();
        for (Holder<Structure> holder : structureSet) {
            var key = holder.unwrapKey();
            if (key.isEmpty()) continue;
            Identifier id = key.get().identifier();
            if ("stratafront_wgo".equals(id.getNamespace())) {
                targets.put(id.getPath(), holder);
            }
        }
        if (targets.isEmpty()) return null;

        long seed = level.getSeed();
        int ox = origin.getX(), oz = origin.getZ();
        Best best = new Best(ox, oz);

        // 1. Standalone grid-based structures
        if (meadowMills && (targets.containsKey("meadow_mill") || (stoneMills && targets.containsKey("stone_mill")))) {
            searchMills(seed, terrain, stoneMills, targets, ox, oz, radiusChunks, best);
        }
        if (settlementLayouts && targets.containsKey("hill_home")) {
            searchHillHome(seed, terrain, targets.get("hill_home"), ox, oz, radiusChunks, best);
        }
        if (settlementLayouts && targets.containsKey("old_ferry")) {
            searchFerry(seed, terrain, targets.get("old_ferry"), ox, oz, radiusChunks, best);
        }
        if (settlementLayouts && targets.containsKey("caravanserai")) {
            searchCaravanserai(seed, terrain, targets.get("caravanserai"), ox, oz, radiusChunks, best);
        }
        if (settlementLayouts && (targets.containsKey("jungle_crowns") || targets.containsKey("jungle_tiers"))) {
            searchJungle(seed, terrain, targets, ox, oz, radiusChunks, best);
        }

        // 2. Vanilla-slot-replaced custom villages & outposts
        boolean wantVillage = targets.containsKey("market_green") || targets.containsKey("terrace_village")
            || targets.containsKey("desert_well") || targets.containsKey("savanna_square")
            || targets.containsKey("taiga_yard") || targets.containsKey("snowy_lane");
        boolean wantOutpost = targets.containsKey("plains_watch") || targets.containsKey("arid_outpost")
            || targets.containsKey("slope_watch");
        if (settlementLayouts && (wantVillage || wantOutpost)) {
            searchReplacedSets(level, biomeSource, terrain, seed, targets, wantVillage, wantOutpost, ox, oz, radiusChunks, best);
        }

        return best.pos == null ? null : Pair.of(best.pos, best.holder);
    }

    private static final class Best {
        final int ox, oz;
        BlockPos pos;
        Holder<Structure> holder;
        double distSq = Double.POSITIVE_INFINITY;

        Best(int ox, int oz) {
            this.ox = ox;
            this.oz = oz;
        }

        void consider(int x, int y, int z, Holder<Structure> h) {
            double dx = x - ox;
            double dz = z - oz;
            double d2 = dx * dx + dz * dz;
            if (d2 < distSq) {
                distSq = d2;
                pos = new BlockPos(x, y, z);
                holder = h;
            }
        }
    }

    private static void searchMills(long seed, TerrainEngine terrain, boolean stoneMills,
                                    Map<String, Holder<Structure>> targets, int ox, int oz, int radiusChunks, Best best) {
        Holder<Structure> timberH = targets.get("meadow_mill");
        Holder<Structure> stoneH = stoneMills ? targets.get("stone_mill") : null;
        int grid = 6;
        int cgx = Math.floorDiv(ox >> 4, grid);
        int cgz = Math.floorDiv(oz >> 4, grid);
        int maxRing = Math.min(MAX_GRID_RING, Math.max(radiusChunks / grid + 4, 220));
        double before = best.distSq;
        for (int ring = 0; ring <= maxRing; ring++) {
            double minPossible = Math.max(0.0, (ring - 1) * grid * 16.0);
            if (minPossible * minPossible >= best.distSq) break;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue;
                    MeadowMill.Site site = MeadowMill.findAtCell(seed, cgx + dx, cgz + dz, terrain, stoneMills);
                    if (site == null) continue;
                    Holder<Structure> h = site.design() == MeadowMill.Design.STONE ? stoneH : timberH;
                    if (h != null) {
                        best.consider(site.origin().getX(), site.origin().getY(), site.origin().getZ(), h);
                    }
                }
            }
            if (best.distSq < before) break;
        }
    }

    private static void searchHillHome(long seed, TerrainEngine terrain, Holder<Structure> holder,
                                       int ox, int oz, int radiusChunks, Best best) {
        int grid = HillSite.GRID;
        int cgx = Math.floorDiv(ox >> 4, grid);
        int cgz = Math.floorDiv(oz >> 4, grid);
        int maxRing = Math.min(MAX_GRID_RING, Math.max(radiusChunks / grid + 4, 220));
        double before = best.distSq;
        for (int ring = 0; ring <= maxRing; ring++) {
            double minPossible = Math.max(0.0, (ring - 1) * grid * 16.0);
            if (minPossible * minPossible >= best.distSq) break;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue;
                    HillSite site = HillSite.findAtCell(seed, cgx + dx, cgz + dz, terrain);
                    if (site != null) best.consider(site.x(), site.y(), site.z(), holder);
                }
            }
            if (best.distSq < before) break;
        }
    }

    private static void searchFerry(long seed, TerrainEngine terrain, Holder<Structure> holder,
                                    int ox, int oz, int radiusChunks, Best best) {
        int grid = LandmarkSite.FERRY_GRID;
        int cgx = Math.floorDiv(ox >> 4, grid);
        int cgz = Math.floorDiv(oz >> 4, grid);
        int maxRing = Math.min(MAX_GRID_RING, Math.max(radiusChunks / grid + 4, 220));
        double before = best.distSq;
        for (int ring = 0; ring <= maxRing; ring++) {
            double minPossible = Math.max(0.0, (ring - 1) * grid * 16.0);
            if (minPossible * minPossible >= best.distSq) break;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue;
                    LandmarkSite site = LandmarkSite.findFerryAtCell(seed, cgx + dx, cgz + dz, terrain);
                    if (site != null) best.consider(site.x(), site.y(), site.z(), holder);
                }
            }
            if (best.distSq < before) break;
        }
    }

    private static void searchCaravanserai(long seed, TerrainEngine terrain, Holder<Structure> holder,
                                           int ox, int oz, int radiusChunks, Best best) {
        int grid = LandmarkSite.CARAVANSERAI_GRID;
        int cgx = Math.floorDiv(ox >> 4, grid);
        int cgz = Math.floorDiv(oz >> 4, grid);
        int maxRing = Math.min(MAX_GRID_RING, Math.max(radiusChunks / grid + 4, 100));
        double before = best.distSq;
        for (int ring = 0; ring <= maxRing; ring++) {
            double minPossible = Math.max(0.0, (ring - 1) * grid * 16.0);
            if (minPossible * minPossible >= best.distSq) break;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue;
                    LandmarkSite site = LandmarkSite.findCaravanseraiAtCell(seed, cgx + dx, cgz + dz, terrain);
                    if (site != null) best.consider(site.x(), site.y(), site.z(), holder);
                }
            }
            if (best.distSq < before) break;
        }
    }

    private static void searchJungle(long seed, TerrainEngine terrain, Map<String, Holder<Structure>> targets,
                                     int ox, int oz, int radiusChunks, Best best) {
        Holder<Structure> crownsH = targets.get("jungle_crowns");
        Holder<Structure> tiersH = targets.get("jungle_tiers");
        int grid = JungleSettlement.GRID;
        int cgx = Math.floorDiv(ox >> 4, grid);
        int cgz = Math.floorDiv(oz >> 4, grid);
        int maxRing = Math.min(MAX_GRID_RING, Math.max(radiusChunks / grid + 4, 120));
        double before = best.distSq;
        for (int ring = 0; ring <= maxRing; ring++) {
            double minPossible = Math.max(0.0, (ring - 1) * grid * 16.0);
            if (minPossible * minPossible >= best.distSq) break;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue;
                    JungleSettlement.Site site = JungleSettlement.findAtCell(seed, cgx + dx, cgz + dz, terrain);
                    if (site == null) continue;
                    Holder<Structure> h = site.kind() == JungleSettlement.Kind.CROWNS ? crownsH : tiersH;
                    if (h != null) best.consider(site.x(), site.y(), site.z(), h);
                }
            }
            if (best.distSq < before) break;
        }
    }

    private static void searchReplacedSets(
        ServerLevel level,
        StrataBiomeSource biomeSource,
        TerrainEngine terrain,
        long seed,
        Map<String, Holder<Structure>> targets,
        boolean wantVillage,
        boolean wantOutpost,
        int ox,
        int oz,
        int radiusChunks,
        Best best
    ) {
        ChunkGeneratorStructureState state = level.getChunkSource().getGeneratorState();
        var structReg = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);

        for (Holder<StructureSet> setHolder : state.possibleStructureSets()) {
            var setKey = setHolder.unwrapKey();
            if (setKey.isEmpty()) continue;
            String setPath = setKey.get().identifier().getPath();
            boolean isVillages = wantVillage && "villages".equals(setPath);
            boolean isOutposts = wantOutpost && "pillager_outposts".equals(setPath);
            if (!isVillages && !isOutposts) continue;

            StructureSet set = setHolder.value();
            if (!(set.placement() instanceof RandomSpreadStructurePlacement spread)) continue;
            int spacing = spread.spacing();
            int crx = Math.floorDiv(ox >> 4, spacing);
            int crz = Math.floorDiv(oz >> 4, spacing);
            int maxRing = Math.min(MAX_SET_RING, Math.max(radiusChunks / spacing + 4, 75));
            List<StructureSet.StructureSelectionEntry> entries = set.structures();

            double before = best.distSq;
            for (int ring = 0; ring <= maxRing; ring++) {
                double minPossible = Math.max(0.0, (ring - 1) * spacing * 16.0);
                if (minPossible * minPossible >= best.distSq) break;
                for (int dx = -ring; dx <= ring; dx++) {
                    for (int dz = -ring; dz <= ring; dz++) {
                        if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue;
                        ChunkPos chunk = spread.getPotentialStructureChunk(seed, (crx + dx) * spacing, (crz + dz) * spacing);
                        if (!spread.isStructureChunk(state, chunk.x(), chunk.z())) continue;
                        int bx = chunk.getMinBlockX() + 8;
                        int bz = chunk.getMinBlockZ() + 8;
                        var col = terrain.sample(bx, bz);
                        if (col.waterLevel() > col.height()) continue;
                        Holder<Biome> biomeHolder = biomeSource.holderOf(terrain.surfaceBiome(bx, bz, col));
                        if (biomeHolder == null) continue;
                        for (StructureSet.StructureSelectionEntry entry : entries) {
                            Structure vanilla = entry.structure().value();
                            if (!vanilla.biomes().contains(biomeHolder)) continue;
                            Identifier vid = structReg.getKey(vanilla);
                            if (vid == null) continue;
                            SettlementLayouts.Predicted pred = SettlementLayouts.predict(vid.getPath(), seed, chunk, terrain);
                            if (pred != null) {
                                Holder<Structure> target = targets.get(pred.name());
                                if (target != null) {
                                    best.consider(bx, pred.y(), bz, target);
                                }
                            }
                            break;
                        }
                    }
                }
                if (best.distSq < before) break;
            }
        }
    }
}
