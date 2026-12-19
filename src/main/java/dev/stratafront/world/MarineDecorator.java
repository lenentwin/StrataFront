package dev.stratafront.world;

import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Plane;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

public final class MarineDecorator {
    private MarineDecorator() {
    }

    static boolean hasHabitat(ChunkAccess chunk, TerrainEngine terrain) {
        int x = chunk.getPos().getMinBlockX();
        int z = chunk.getPos().getMinBlockZ();
        return MarineHabitat.openSea(terrain.sample(x + 8, z + 8))
            || MarineHabitat.openSea(terrain.sample(x, z))
            || MarineHabitat.openSea(terrain.sample(x + 15, z))
            || MarineHabitat.openSea(terrain.sample(x, z + 15))
            || MarineHabitat.openSea(terrain.sample(x + 15, z + 15));
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> protectedBoxes) {
        place(chunk, terrain, seed, protectedBoxes, null);
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> protectedBoxes, MarineDecorator.Witness witness) {
        if (protectedBoxes != null) {
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            double veg = terrain.settings().option(WorldOption.MARINE_VEGETATION_DENSITY);
            double coral = terrain.settings().option(WorldOption.CORAL_REEF_DENSITY);
            List<MarineDecorator.Site> reef = new ArrayList<>();
            List<MarineDecorator.Site> benthicCandidates = new ArrayList<>();
            MutableBlockPos scratch = new MutableBlockPos();

            boolean vanillaPlants = hasVanillaPlants(chunk);
            double coralPickLimit = coral > 0.0 ? Math.min(0.85, 0.34 * coral) : 0.0;
            double benthicPickLimit = benthicPickLimit(veg);
            double candidateLimit = Math.max(coralPickLimit, benthicPickLimit);
            int maxBenthicCap = 0;
            // Single 16x16 pass trims conflicting vanilla vegetation and collects candidates without calling MarineHabitat.regional() twice.
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int x = x0 + dx;
                    int z = z0 + dz;
                    long bits = TerrainNoise.hash(seed ^ 9021017491733801241L, x, z);
                    double pick = TerrainNoise.unit(bits);
                    boolean consider = pick <= candidateLimit;
                    if (!vanillaPlants && !consider) {
                        continue;
                    }
                    TerrainEngine.Column column = terrain.sample(x, z);
                    if (!MarineHabitat.openSea(column)) {
                        continue;
                    }
                    int depth = MarineHabitat.depth(column);
                    if (vanillaPlants && depth > MarineHabitat.PLANT_DEPTH_LIMIT) {
                        trimDeepPlants(chunk, column, x, z, protectedBoxes, scratch);
                        if (!consider) {
                            continue;
                        }
                    }
                    MarineHabitat.Regional h = MarineHabitat.regional(terrain, seed, x, z, column);
                    if (vanillaPlants && depth <= MarineHabitat.PLANT_DEPTH_LIMIT) {
                        MarineHabitat.Region mreg = h.region();
                        if (mreg == MarineHabitat.Region.BARRIER_REEF
                            || mreg == MarineHabitat.Region.CORAL_OCEAN
                            || mreg == MarineHabitat.Region.CORAL_ATOLL) {
                            trimReefKelp(chunk, column, x, z, protectedBoxes, scratch);
                        } else if (mreg == MarineHabitat.Region.VOLCANIC_OCEAN) {
                            trimDeepPlants(chunk, column, x, z, protectedBoxes, scratch);
                        }
                    }
                    if (!consider) {
                        continue;
                    }
                    boolean interior = dx >= 1 && dx < 15 && dz >= 1 && dz < 15;
                    MarineDecorator.Site site = new MarineDecorator.Site(x, z, column, h, bits, interior);
                    if (interior && coral > 0.0 && h.reefCover() > 0.0 && !h.preserveWater() && pick < h.reefCover() * 0.34 * coral) {
                        reef.add(site);
                    }
                    if (pick <= benthicPickLimit && !h.preserveWater() && h.region() != MarineHabitat.Region.EXCLUDED) {
                        benthicCandidates.add(site);
                        int cap = benthicCap(h.region(), coral, veg);
                        if (cap > maxBenthicCap) {
                            maxBenthicCap = cap;
                        }
                    }
                }
            }

            reef.sort((a, b) -> Long.compareUnsigned(a.bits, b.bits));
            int planted = 0;
            int large = 0;

            for (MarineDecorator.Site site : reef) {
                if (planted >= coralColonyCap(site.habitat.region())) {
                    break;
                }

                boolean garden = site.habitat.subzone() == MarineHabitat.Subzone.GARDEN
                    || site.habitat.subzone() == MarineHabitat.Subzone.RIM && site.habitat.reefCover() > 0.5;
                MarineReefShapes.Shape kind = placeColony(
                    chunk, terrain, seed, site, protectedBoxes, scratch, garden && large < coralLargeCap(site.habitat.region())
                );
                if (kind != null) {
                    planted++;
                    if (garden) {
                        large++;
                    }

                    if (witness != null) {
                        witness.colony(site.x, site.column.height() + 1, site.z, site.habitat.region(), kind, garden);
                    }
                }
            }

            // Hash-ordered benthic pass after coral placement avoids N->S striping and never self-blocks corals.
            benthicCandidates.sort((a, b) -> Long.compareUnsigned(TerrainNoise.mix(a.bits ^ 2847863547500617135L),
                TerrainNoise.mix(b.bits ^ 2847863547500617135L)));
            int benthic = 0;
            for (MarineDecorator.Site site : benthicCandidates) {
                if (benthic >= maxBenthicCap) {
                    break;
                }
                if (benthic >= benthicCap(site.habitat.region(), coral, veg)) {
                    continue;
                }
                long independent = TerrainNoise.mix(site.bits ^ 2847863547500617135L);
                MarineBenthic.Form form = MarineBenthic.plan(site.habitat, independent, coral, veg);
                if (!site.interior && !isBorderSafeBenthic(form)) {
                    continue;
                }
                if (MarineBenthic.place(form, chunk, terrain, seed, site.column, site.habitat, site.x, site.z, independent, protectedBoxes, scratch)) {
                    benthic++;
                    if (witness != null) {
                        witness.benthic(site.x, site.column.height() + 1, site.z, site.habitat.region(), form);
                    }
                }
            }
        }
    }

    static double benthicPickLimit(double veg) {
        double v = veg > 0.0 ? veg : 0.0;
        return Math.clamp(0.75 + 0.15 * v, 0.65, 0.96);
    }

    static boolean isVibrantRegion(MarineHabitat.Region region) {
        return region == MarineHabitat.Region.CORAL_OCEAN
            || region == MarineHabitat.Region.BARRIER_REEF
            || region == MarineHabitat.Region.CORAL_ATOLL
            || region == MarineHabitat.Region.KELP_FOREST
            || region == MarineHabitat.Region.SEAGRASS_MEADOW;
    }

    static int benthicCap(MarineHabitat.Region region, double coral, double veg) {
        boolean vibrant = isVibrantRegion(region);
        int base = vibrant ? 44 : 28;
        double c = coral > 0.0 ? coral : 0.0;
        double v = veg > 0.0 ? veg : 0.0;
        double scale;
        if (region == MarineHabitat.Region.CORAL_OCEAN
            || region == MarineHabitat.Region.BARRIER_REEF
            || region == MarineHabitat.Region.CORAL_ATOLL) {
            scale = 0.55 + 0.45 * Math.max(c, v);
        } else if (region == MarineHabitat.Region.ABYSSAL_OCEAN || region == MarineHabitat.Region.VOLCANIC_OCEAN) {
            scale = 0.85 + 0.15 * v;
        } else {
            scale = 0.55 + 0.45 * v;
        }
        return Math.max(12, Math.min(vibrant ? 64 : 40, (int)Math.round(base * scale)));
    }

    static int coralColonyCap(MarineHabitat.Region region) {
        return region == MarineHabitat.Region.BARRIER_REEF
            || region == MarineHabitat.Region.CORAL_OCEAN
            || region == MarineHabitat.Region.CORAL_ATOLL
            ? 14
            : 9;
    }

    static int coralLargeCap(MarineHabitat.Region region) {
        return region == MarineHabitat.Region.BARRIER_REEF
            || region == MarineHabitat.Region.CORAL_OCEAN
            || region == MarineHabitat.Region.CORAL_ATOLL
            ? 6
            : 3;
    }

    static boolean isBorderSafeBenthic(MarineBenthic.Form form) {
        return form != MarineBenthic.Form.NONE
            && form != MarineBenthic.Form.BOULDER
            && form != MarineBenthic.Form.MINERAL;
    }

    private static MarineReefShapes.Shape placeColony(
        ChunkAccess chunk, TerrainEngine terrain, long seed, MarineDecorator.Site site, List<BoundingBox> pb, MutableBlockPos p, boolean large
    ) {
        int x = site.x;
        int z = site.z;
        int bed = site.column.height();
        int water = site.column.waterLevel();
        BlockState below = chunk.getBlockState(p.set(x, bed, z));
        boolean solid = foundation(below);
        boolean rubble = below.is(Blocks.GRAVEL) && foundation(chunk.getBlockState(p.set(x, bed - 1, z)));
        if ((solid || rubble) && !protectedAt(pb, p.set(x, bed, z))) {
            long key = TerrainNoise.mix(site.bits);
            int form = (int)(key >>> 23 & 15L);
            MarineReefShapes.Shape var10000;
            if (solid && !(site.habitat.reefCover() < 0.23) && form < 12) {
                switch (form % 5) {
                    case 0:
                        var10000 = MarineReefShapes.Shape.BRANCH;
                        break;
                    case 1:
                        var10000 = MarineReefShapes.Shape.DOME;
                        break;
                    case 2:
                        var10000 = MarineReefShapes.Shape.SHELF;
                        break;
                    case 3:
                        var10000 = MarineReefShapes.Shape.MOUND;
                        break;
                    default:
                        var10000 = MarineReefShapes.Shape.SPIRE;
                }
            } else {
                var10000 = MarineReefShapes.Shape.SINGLE;
            }

            MarineReefShapes.Shape type = var10000;
            List<MarineReefShapes.Voxel> shape = large ? MarineReefShapes.gardenShape(type, key) : MarineReefShapes.shape(type, key);
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            HashSet<BlockPos> body = new HashSet<>(shape.size() * 2);
            HashSet<Long> columns = new HashSet<>();

            for (MarineReefShapes.Voxel v : shape) {
                int xx = x + v.x();
                int yy = bed + 1 + v.y();
                int zz = z + v.z();
                if (xx <= x0
                    || xx >= x0 + 15
                    || zz <= z0
                    || zz >= z0 + 15
                    || yy > water - 2
                    || yy >= chunk.getMaxY() - 1
                    || yy <= chunk.getMinY()
                    || protectedAt(pb, p.set(xx, yy, zz))
                    || !sourceWater(chunk.getBlockState(p))) {
                    return null;
                }

                if (columns.add((long)xx << 32 ^ zz & 4294967295L)) {
                    TerrainEngine.Column c = terrain.sample(xx, zz);
                    if (!MarineHabitat.reefEligible(c)
                        || MarineHabitat.regional(terrain, seed, xx, zz, c).preserveWater()
                        || !waterColumn(chunk, xx, zz, c.height() + 1, water, p)) {
                        return null;
                    }
                }

                body.add(new BlockPos(xx, yy, zz));
            }

            MarineDecorator.Theme theme = theme(seed, x, z, key);
            ArrayList<MarineDecorator.Edit> edits = new ArrayList<>(body.size());

            for (BlockPos q : body.stream().sorted(Vec3i::compareTo).toList()) {
                boolean wet = false;

                for (Direction side : Direction.values()) {
                    BlockPos neighbor = q.relative(side);
                    if (!body.contains(neighbor)) {
                        BlockState neighborState = chunk.getBlockState(neighbor);
                        if (liveCoral(neighborState)) {
                            return null;
                        }

                        if (sourceWater(neighborState) && !protectedAt(pb, neighbor)) {
                            wet = true;
                        }
                    }
                }

                edits.add(
                    new MarineDecorator.Edit(
                        q, wet ? theme.body.defaultBlockState() : (below.is(Blocks.BASALT) ? Blocks.BASALT : Blocks.STONE).defaultBlockState()
                    )
                );
            }

            for (MarineDecorator.Edit edit : edits) {
                chunk.setBlockState(edit.pos, edit.state);
            }

            for (MarineDecorator.Edit edit : edits) {
                BlockPos q = edit.pos.above();
                if (edit.state.is(theme.body)
                    && !body.contains(q)
                    && sourceWater(chunk.getBlockState(q))
                    && q.getY() <= water - 2
                    && !protectedAt(pb, q)
                    && !(TerrainNoise.unit(TerrainNoise.hash(key, q.getX(), q.getZ())) > 0.16)) {
                    boolean anotherWetFace = false;

                    for (Direction side : Direction.values()) {
                        if (side != Direction.UP && sourceWater(chunk.getBlockState(edit.pos.relative(side)))) {
                            anotherWetFace = true;
                            break;
                        }
                    }

                    if (anotherWetFace) {
                        chunk.setBlockState(
                            q,
                            (BlockState)(TerrainNoise.unit(TerrainNoise.mix(key)) > 0.64 ? theme.plant : theme.fan)
                                .defaultBlockState()
                                .setValue(BlockStateProperties.WATERLOGGED, true)
                        );
                        break;
                    }
                }
            }

            if (TerrainNoise.unit(TerrainNoise.mix(key + 2L)) < 0.32) {
                for (MarineDecorator.Edit edit : edits) {
                    if (edit.state.is(theme.body)) {
                        for (Direction side : Plane.HORIZONTAL) {
                            BlockPos q = edit.pos.relative(side);
                            if (q.getX() > x0
                                && q.getX() < x0 + 15
                                && q.getZ() > z0
                                && q.getZ() < z0 + 15
                                && !protectedAt(pb, q)
                                && sourceWater(chunk.getBlockState(q))) {
                                TerrainEngine.Column col = terrain.sample(q.getX(), q.getZ());
                                if (MarineHabitat.reefEligible(col) && !MarineHabitat.regional(terrain, seed, q.getX(), q.getZ(), col).preserveWater()) {
                                    int wetFaces = 0;

                                    for (Direction face : Direction.values()) {
                                        if (sourceWater(chunk.getBlockState(edit.pos.relative(face)))) {
                                            wetFaces++;
                                        }
                                    }

                                    if (wetFaces >= 2) {
                                        chunk.setBlockState(
                                            q,
                                            (BlockState)((BlockState)theme.wall.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, side))
                                                .setValue(BlockStateProperties.WATERLOGGED, true)
                                        );
                                        return type;
                                    }
                                }
                            }
                        }
                    }
                }
            }

            return type;
        } else {
            return null;
        }
    }

    private static MarineDecorator.Theme theme(long seed, int x, int z, long bits) {
        long regional = TerrainNoise.hash(seed ^ -838768341828227763L, Math.floorDiv(x, 96), Math.floorDiv(z, 96));
        int pick = Math.floorMod(regional + (TerrainNoise.unit(TerrainNoise.mix(bits)) < 0.17 ? 1 : 0), 5);

        return switch (pick) {
            case 0 -> new MarineDecorator.Theme(Blocks.TUBE_CORAL_BLOCK, Blocks.TUBE_CORAL_FAN, Blocks.TUBE_CORAL_WALL_FAN, Blocks.TUBE_CORAL);
            case 1 -> new MarineDecorator.Theme(Blocks.BRAIN_CORAL_BLOCK, Blocks.BRAIN_CORAL_FAN, Blocks.BRAIN_CORAL_WALL_FAN, Blocks.BRAIN_CORAL);
            case 2 -> new MarineDecorator.Theme(Blocks.BUBBLE_CORAL_BLOCK, Blocks.BUBBLE_CORAL_FAN, Blocks.BUBBLE_CORAL_WALL_FAN, Blocks.BUBBLE_CORAL);
            case 3 -> new MarineDecorator.Theme(Blocks.FIRE_CORAL_BLOCK, Blocks.FIRE_CORAL_FAN, Blocks.FIRE_CORAL_WALL_FAN, Blocks.FIRE_CORAL);
            default -> new MarineDecorator.Theme(Blocks.HORN_CORAL_BLOCK, Blocks.HORN_CORAL_FAN, Blocks.HORN_CORAL_WALL_FAN, Blocks.HORN_CORAL);
        };
    }

    private static void trimReefKelp(ChunkAccess chunk, TerrainEngine.Column c, int x, int z, List<BoundingBox> pb, MutableBlockPos p) {
        int y = c.height() + 1;
        if (y <= chunk.getMinY() || y >= chunk.getMaxY() - 2 || protectedAt(pb, p.set(x, y - 1, z))) {
            return;
        }
        BlockState first = chunk.getBlockState(p.set(x, y, z));
        if (!first.is(Blocks.KELP) && !first.is(Blocks.KELP_PLANT)) {
            return;
        }
        int end = y + 1;
        if (first.is(Blocks.KELP_PLANT)) {
            while (end < c.waterLevel() && end < chunk.getMaxY() - 1 && chunk.getBlockState(p.set(x, end, z)).is(Blocks.KELP_PLANT)) {
                end++;
            }
            if (!chunk.getBlockState(p.set(x, end, z)).is(Blocks.KELP)) {
                return;
            }
            end++;
        }
        if (end <= c.waterLevel() && end < chunk.getMaxY() && sourceWater(chunk.getBlockState(p.set(x, end, z)))) {
            for (int i = y; i < end; i++) {
                if (protectedAt(pb, p.set(x, i, z))) return;
            }
            for (int i = y; i < end; i++) {
                chunk.setBlockState(p.set(x, i, z), Blocks.WATER.defaultBlockState());
            }
        }
    }

    private static void trimDeepPlants(ChunkAccess chunk, TerrainEngine.Column c, int x, int z, List<BoundingBox> pb, MutableBlockPos p) {
        int y = c.height() + 1;
        if (y > chunk.getMinY() && y < chunk.getMaxY() - 2 && !protectedAt(pb, p.set(x, y - 1, z)) && plant(chunk.getBlockState(p.set(x, y, z)))) {
            BlockState first = chunk.getBlockState(p);
            int end;
            if (first.is(Blocks.TALL_SEAGRASS)) {
                if (first.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) != DoubleBlockHalf.LOWER) {
                    return;
                }

                BlockState top = chunk.getBlockState(p.set(x, y + 1, z));
                if (!top.is(Blocks.TALL_SEAGRASS) || top.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) != DoubleBlockHalf.UPPER) {
                    return;
                }

                end = y + 2;
            } else if (!first.is(Blocks.SEAGRASS) && !first.is(Blocks.KELP)) {
                if (!first.is(Blocks.KELP_PLANT)) {
                    return;
                }

                end = y + 1;

                while (end < c.waterLevel() && end < chunk.getMaxY() - 1 && chunk.getBlockState(p.set(x, end, z)).is(Blocks.KELP_PLANT)) {
                    end++;
                }

                if (!chunk.getBlockState(p.set(x, end, z)).is(Blocks.KELP)) {
                    return;
                }

                end++;
            } else {
                end = y + 1;
            }

            if (end <= c.waterLevel() && end < chunk.getMaxY() && sourceWater(chunk.getBlockState(p.set(x, end, z)))) {
                for (int i = y; i < end; i++) {
                    if (protectedAt(pb, p.set(x, i, z))) {
                        return;
                    }

                    FluidState f = chunk.getBlockState(p).getFluidState();
                    if (!f.is(Fluids.WATER) || !f.isSource()) {
                        return;
                    }
                }

                for (int i = y; i < end; i++) {
                    chunk.setBlockState(p.set(x, i, z), Blocks.WATER.defaultBlockState());
                }
            }
        }
    }

    private static boolean hasVanillaPlants(ChunkAccess c) {
        for (LevelChunkSection section : c.getSections()) {
            if (section != null && section.maybeHas(MarineDecorator::plant)) {
                return true;
            }
        }

        return false;
    }

    private static boolean plant(BlockState s) {
        return s.is(Blocks.KELP) || s.is(Blocks.KELP_PLANT) || s.is(Blocks.SEAGRASS) || s.is(Blocks.TALL_SEAGRASS);
    }

    static boolean foundation(BlockState s) {
        return s.is(Blocks.STONE)
            || s.is(Blocks.ANDESITE)
            || s.is(Blocks.DIORITE)
            || s.is(Blocks.GRANITE)
            || s.is(Blocks.BASALT)
            || s.is(Blocks.SMOOTH_BASALT)
            || s.is(Blocks.CALCITE)
            || s.is(Blocks.TUFF)
            || s.is(Blocks.SANDSTONE)
            || s.is(Blocks.DEEPSLATE)
            || s.is(Blocks.COBBLED_DEEPSLATE)
            || s.is(Blocks.COBBLESTONE);
    }

    private static boolean liveCoral(BlockState s) {
        return s.is(Blocks.TUBE_CORAL_BLOCK)
            || s.is(Blocks.BRAIN_CORAL_BLOCK)
            || s.is(Blocks.BUBBLE_CORAL_BLOCK)
            || s.is(Blocks.FIRE_CORAL_BLOCK)
            || s.is(Blocks.HORN_CORAL_BLOCK);
    }

    static boolean sourceWater(BlockState s) {
        return s.is(Blocks.WATER) && s.getFluidState().is(Fluids.WATER) && s.getFluidState().isSource();
    }

    static boolean waterColumn(ChunkAccess chunk, int x, int z, int lo, int hi, MutableBlockPos p) {
        if (lo < hi && lo >= chunk.getMinY() && hi < chunk.getMaxY()) {
            for (int y = lo; y <= hi; y++) {
                FluidState f = chunk.getBlockState(p.set(x, y, z)).getFluidState();
                if (!f.is(Fluids.WATER) || !f.isSource()) {
                    return false;
                }
            }

            return true;
        } else {
            return false;
        }
    }

    static boolean protectedAt(List<BoundingBox> boxes, BlockPos p) {
        for (BoundingBox b : boxes) {
            if (p.getX() >= b.minX() - 2L
                && p.getX() <= b.maxX() + 2L
                && p.getY() >= b.minY() - 1L
                && p.getY() <= b.maxY() + 1L
                && p.getZ() >= b.minZ() - 2L
                && p.getZ() <= b.maxZ() + 2L) {
                return true;
            }
        }

        return false;
    }

    private record Edit(BlockPos pos, BlockState state) {
    }

    private record Site(int x, int z, TerrainEngine.Column column, MarineHabitat.Regional habitat, long bits, boolean interior) {
    }

    private record Theme(Block body, Block fan, Block wall, Block plant) {
    }

    interface Witness {
        void benthic(int var1, int var2, int var3, MarineHabitat.Region var4, MarineBenthic.Form var5);

        void colony(int var1, int var2, int var3, MarineHabitat.Region var4, MarineReefShapes.Shape var5, boolean var6);
    }
}
