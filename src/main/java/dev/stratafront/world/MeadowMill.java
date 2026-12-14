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
    static int rotation(long seed, int cx, int cz) {
        int i = Math.floorDiv(cx, 6), j = Math.floorDiv(cz, 6);
        Random random = new Random(seed ^ (i * 341873128712L + j * 132897987541L + 7413951));
        if (cx != 6 * i + 1 + random.nextInt(4) || cz != 6 * j + 1 + random.nextInt(4)) return -1;
        return random.nextInt(4);
    }

    private record Cell(BlockPos offset, BlockState state) {}
    private record Write(BlockPos pos, BlockState state) {}

    private static class Plan {
        static final List<Cell> CELLS = load();

        // Null denotes a required natural soil/support block. The spring goes in last.
        private static List<Cell> load() {
            List<Cell> cells = new ArrayList<>();
            var stream = Objects.requireNonNull(MeadowMill.class.getResourceAsStream("/stratafront_wgo/mill12.txt"));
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

    record Site(BlockPos origin, Rotation rotation) {
        BoundingBox bounds() {
            int x = origin.getX(), y = origin.getY(), z = origin.getZ();
            return new BoundingBox(x - 12, y - 2, z - 12, x + 12, y + TOP, z + 12);
        }
    }

    // Every affected chunk reserves the same space before its own trees and clutter.
    // Candidate centres are at least three chunks apart, so at most one can overlap.
    static Site nearby(long seed, ChunkPos chunk, TerrainEngine terrain, List<BoundingBox> boxes) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int cx = chunk.x() + dx, cz = chunk.z() + dz;
            int turn = rotation(seed, cx, cz);
            if (turn >= 0) return survey(cx * 16 + 8, cz * 16 + 8, turn, terrain, boxes);
        }
        return null;
    }

    private static Site survey(int x, int z, int turn, TerrainEngine terrain, List<BoundingBox> boxes) {
        if (terrain.surfaceBiome(x, z) != BiomeKind.MEADOW) return null;
        for (var box : boxes) if (box.intersects(x - 13, z - 13, x + 13, z + 13)) return null;
        Rotation rotation = Rotation.values()[turn];
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (Cell cell : Plan.CELLS) {
            if (cell.offset.getY() != -1) continue;
            var point = cell.offset.rotate(rotation);
            var col = terrain.sample(x + point.getX(), z + point.getZ());
            if (col.waterLevel() > col.height()) return null;
            low = Math.min(low, col.height());
            high = Math.max(high, col.height());
            if (high - low > 1) return null;
        }
        return new Site(new BlockPos(x, high + 1, z), rotation);
    }

    static void decorate(WorldGenRegion region, ChunkPos chunk, Site site) {
        BlockPos origin = site.origin();
        Rotation rotation = site.rotation();
        if (!region.isInsideBuildHeight(origin.getY() - 2) || !region.isInsideBuildHeight(origin.getY() + TOP)) return;
        // The entire rotated plan fits inside this 3x3 neighbourhood. Never load a chunk.
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var c = region.getChunk(chunk.x() + dx, chunk.z() + dz, ChunkStatus.TERRAIN, false);
            if (!(c instanceof ProtoChunk) || c instanceof ImposterProtoChunk) return;
        }
        List<BlockPos> grassTops = new ArrayList<>();
        List<Write> writes = new ArrayList<>();
        for (Cell cell : Plan.CELLS) {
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

    private static boolean clear(BlockState state) {
        return state.isAir() || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.WILDFLOWERS) || state.is(Blocks.TALL_GRASS)
            || state.is(BlockTags.SMALL_FLOWERS);
    }

    private static boolean soil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT);
    }
}
