package dev.stratafront.world;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** One abandoned mill per eligible meadow site. Only runs in the FEATURES write window. */
final class MeadowMill {
    // The highest blade reaches +13. The plan reserves air above its tip.
    static final int TOP = 14;

    private MeadowMill() {}

    // One candidate inside each six-chunk cell, leaving a one-chunk margin on every side.
    record Candidate(int cx, int cz, int turn, int variant) {}

    static Candidate candidate(long seed, int cx, int cz) {
        int i = Math.floorDiv(cx, 6), j = Math.floorDiv(cz, 6);
        Random random = new Random(seed ^ (i * 341873128712L + j * 132897987541L + 7413951));
        return new Candidate(6 * i + 1 + random.nextInt(4), 6 * j + 1 + random.nextInt(4),
            random.nextInt(4), random.nextInt(3));
    }

    static int rotation(long seed, int cx, int cz) {
        Candidate c = candidate(seed, cx, cz);
        return c.cx == cx && c.cz == cz ? c.turn : -1;
    }

    private record Cell(BlockPos offset, BlockState state) {}
    private record Write(BlockPos pos, BlockState state) {}

    enum Design {
        TIMBER(12, 12, -6, new BlockPos(-2, 0, -1), Blocks.BARREL),
        STONE(13, 14, -7, new BlockPos(-7, 7, -3), Blocks.DARK_OAK_LOG);

        final int radius;
        final BlockPos door;
        final BlockPos marker;
        final Block markerBlock;
        final List<Cell> cells;

        Design(int number, int radius, int doorX, BlockPos marker, Block markerBlock) {
            this.radius = radius;
            this.door = new BlockPos(doorX, 0, -1);
            this.marker = marker;
            this.markerBlock = markerBlock;
            this.cells = load(number);
        }

        // Null denotes a required natural soil/support block. The spring goes in last.
        private static List<Cell> load(int number) {
            List<Cell> cells = new ArrayList<>();
            var stream = Objects.requireNonNull(MeadowMill.class.getResourceAsStream("/stratafront_wgo/mill" + number + ".txt"));
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    String[] v = line.split(" ");
                    var offset = new BlockPos(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2]));
                    BlockState state = switch (v[3]) {
                        case "support", "soil" -> null;
                        case "water" -> Blocks.WATER.defaultBlockState();
                        case "air" -> Blocks.AIR.defaultBlockState();
                        default -> BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, v[3], false).blockState();
                    };
                    cells.add(new Cell(offset, state));
                }
            } catch (IOException | CommandSyntaxException ex) {
                throw new IllegalStateException("Invalid meadow mill plan", ex);
            }
            cells.sort(java.util.Comparator.comparingInt(c ->
                c.state != null && c.state.is(Blocks.WATER) ? 100 : c.offset.getY()));
            return List.copyOf(cells);
        }
    }

    record Site(BlockPos origin, Rotation rotation, Design design) {
        BoundingBox bounds() {
            int x = origin.getX(), y = origin.getY(), z = origin.getZ();
            int r = design.radius;
            return new BoundingBox(x - r, y - 2, z - r, x + r, y + TOP, z + r);
        }
    }

    // Every affected chunk reserves the same space before its own trees and clutter.
    // Candidate centres are at least three chunks apart, so at most one can overlap.
    static Site nearby(long seed, ChunkPos chunk, TerrainEngine terrain, List<BoundingBox> boxes, boolean stoneMills) {
        Candidate c = candidate(seed, chunk.x(), chunk.z());
        if (Math.abs(c.cx - chunk.x()) > 1 || Math.abs(c.cz - chunk.z()) > 1) return null;
        if (!SettlementLayouts.passesFrequency(terrain.settings().landmarkFrequency(), seed, c.cx, c.cz, SettlementLayouts.MILL_SALT)) {
            return null;
        }
        int x = c.cx * 16 + 8, z = c.cz * 16 + 8;
        if (terrain.surfaceBiome(x, z) != BiomeKind.MEADOW) return null;
        Design design = stoneMills && c.variant == 0 ? Design.STONE : Design.TIMBER;
        return survey(x, z, c.turn, terrain, boxes, design);
    }

    static Site findAtCell(long seed, int gi, int gj, TerrainEngine terrain, boolean stoneMills) {
        Candidate c = candidate(seed, gi * 6, gj * 6);
        if (!SettlementLayouts.passesFrequency(terrain.settings().landmarkFrequency(), seed, c.cx, c.cz, SettlementLayouts.MILL_SALT)) {
            return null;
        }
        int x = c.cx * 16 + 8, z = c.cz * 16 + 8;
        if (terrain.surfaceBiome(x, z) != BiomeKind.MEADOW) return null;
        Design design = stoneMills && c.variant == 0 ? Design.STONE : Design.TIMBER;
        return survey(x, z, c.turn, terrain, List.of(), design);
    }

    private static Site survey(int x, int z, int turn, TerrainEngine terrain, List<BoundingBox> boxes, Design design) {
        int margin = design.radius + 1;
        for (var box : boxes) if (box.intersects(x - margin, z - margin, x + margin, z + margin)) return null;
        Rotation rotation = Rotation.values()[turn];
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (Cell cell : design.cells) {
            if (cell.offset.getY() != -1) continue;
            var point = cell.offset.rotate(rotation);
            var col = terrain.sample(x + point.getX(), z + point.getZ());
            if (col.waterLevel() > col.height()) return null;
            low = Math.min(low, col.height());
            high = Math.max(high, col.height());
            if (high - low > 1) return null;
        }
        return new Site(new BlockPos(x, high + 1, z), rotation, design);
    }

    static void decorate(WorldGenRegion region, ChunkPos chunk, Site site) {
        BlockPos origin = site.origin();
        Rotation rotation = site.rotation();
        if (!region.isInsideBuildHeight(origin.getY() - 2) || !region.isInsideBuildHeight(origin.getY() + TOP)) return;
        if (chunk.getMinBlockX() + 8 != origin.getX() || chunk.getMinBlockZ() + 8 != origin.getZ()) {
            protectClearance(region, chunk, site);
            return;
        }
        // The entire rotated plan fits inside this 3x3 neighbourhood. Never load a chunk.
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var c = region.getChunk(chunk.x() + dx, chunk.z() + dz, ChunkStatus.TERRAIN, false);
            if (!(c instanceof ProtoChunk) || c instanceof ImposterProtoChunk) return;
        }
        List<BlockPos> grassTops = new ArrayList<>();
        List<Write> writes = new ArrayList<>();
        for (Cell cell : site.design.cells) {
            BlockPos pos = origin.offset(cell.offset.rotate(rotation));
            if (!region.ensureCanWrite(pos)) return;
            BlockState current = region.getBlockState(pos);
            if (current.is(Blocks.TALL_GRASS) && region.getBlockState(pos.above()).is(Blocks.TALL_GRASS)) {
                grassTops.add(pos.above());
            }
            if (cell.offset.getY() < 0) {
                if (!soil(current)) {
                    // A one-block dip can be supported, but never bridge a void or cut into a bank.
                    if (cell.offset.getY() != -1 || !clear(current) || !soil(region.getBlockState(pos.below()))) return;
                    if (cell.state == null) writes.add(new Write(pos, Blocks.GRASS_BLOCK.defaultBlockState()));
                }
                if (cell.offset.getY() == -1) {
                    BlockState above = region.getBlockState(pos.above());
                    if (!clear(above)) return;
                    if (cell.state != null && !above.isAir()) {
                        if (above.is(Blocks.TALL_GRASS) && region.getBlockState(pos.above(2)).is(Blocks.TALL_GRASS)) {
                            grassTops.add(pos.above(2));
                        }
                        writes.add(new Write(pos.above(), Blocks.AIR.defaultBlockState()));
                    }
                }
            } else if (!clear(current)) return;
            if (cell.state != null && !(current.isAir() && cell.state.isAir())) {
                writes.add(new Write(pos, cell.state.rotate(rotation)));
            }
        }
        for (var top : grassTops) region.setBlock(top, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (Write write : writes) {
            region.setBlock(write.pos, write.state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    static void placeForStudio(net.minecraft.server.level.ServerLevel level, BlockPos origin, Design design) {
        for (Cell cell : design.cells) {
            if (cell.state == null) continue;
            BlockPos pos = origin.offset(cell.offset);
            level.setBlock(pos, cell.state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    // A neighbouring vanilla flower patch can run after the mill. Only remove low
    // plants in explicit clearance cells of a confirmed mill during FEATURES.
    private static void protectClearance(WorldGenRegion region, ChunkPos chunk, Site site) {
        BlockPos origin = site.origin();
        Rotation turn = site.rotation();
        if (!region.getBlockState(origin.offset(site.design.marker.rotate(turn))).is(site.design.markerBlock)
            || !region.getBlockState(origin.offset(site.design.door.rotate(turn))).is(Blocks.SPRUCE_DOOR)) return;
        for (Cell cell : site.design.cells) {
            if (cell.state == null || !cell.state.isAir() || cell.offset.getY() != 0) continue;
            BlockPos pos = origin.offset(cell.offset.rotate(turn));
            int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
            if (Math.abs(cx - chunk.x()) > 1 || Math.abs(cz - chunk.z()) > 1) continue;
            var target = region.getChunk(cx, cz, ChunkStatus.TERRAIN, false);
            if (!(target instanceof ProtoChunk) || target instanceof ImposterProtoChunk) continue;
            BlockState plant = region.getBlockState(pos);
            if (plant.isAir() || !clear(plant) || !region.ensureCanWrite(pos)) continue;
            if (plant.is(Blocks.TALL_GRASS) && region.getBlockState(pos.above()).is(Blocks.TALL_GRASS)) {
                region.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            region.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static boolean clear(BlockState state) {
        return state.isAir() || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.WILDFLOWERS) || state.is(Blocks.TALL_GRASS)
            || state.is(BlockTags.SMALL_FLOWERS);
    }

    private static boolean soil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT);
    }
}
