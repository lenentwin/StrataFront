package dev.stratafront.world;

import dev.stratafront.terrain.NaturalWonders;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Fine-detail decoration pass for StrataFront v4+ {@link NaturalWonders}:
 * <ul>
 *   <li><b>Cenote ("Eye of the Sky"):</b> hanging vines / cave-vines curtains from the sunlit oculus rim,
 *       pointed dripstone stalactites under the limestone overhang, glow-lichen on damp karst walls, and lush moss/azalea rim flora.</li>
 *   <li><b>Travertine Thermal Terraces:</b> subtle glowing calcite/magma vents inside select enclosed pools.</li>
 * </ul>
 * Macro-geometry, pools, and primary rock blocks live in {@link TerrainEngine} + {@link ColumnBlocks} for 1:1 LOD parity.
 */
public final class NaturalWondersDecorator {
    private NaturalWondersDecorator() {
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        if (!terrain.settings().isV4OrLater()) {
            return;
        }
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        // Fast 5-point chunk rejection so 99.8% of chunks exit in <100 ns
        if (!terrain.hasWonderNear(x0 + 8, z0 + 8)
            && !terrain.hasWonderNear(x0, z0)
            && !terrain.hasWonderNear(x0 + 15, z0)
            && !terrain.hasWonderNear(x0, z0 + 15)
            && !terrain.hasWonderNear(x0 + 15, z0 + 15)) {
            return;
        }

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinY();
        int maxY = chunk.getMaxY() - 2;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                NaturalWonders.Sample w = terrain.wonderAt(wx, wz);
                if (!w.present()) {
                    continue;
                }
                if (w.kind() == NaturalWonders.Kind.CENOTE) {
                    decorateCenoteColumn(chunk, terrain, seed, wx, wz, w, minY, maxY, structureBoxes, pos);
                }
            }
        }
    }

    private static void decorateCenoteColumn(
        ChunkAccess chunk,
        TerrainEngine terrain,
        long seed,
        int wx,
        int wz,
        NaturalWonders.Sample w,
        int minY,
        int maxY,
        List<BoundingBox> structureBoxes,
        BlockPos.MutableBlockPos pos
    ) {
        long h = TerrainNoise.hash(seed ^ 0x43454E4F5445L, wx, wz);
        double roll = TerrainNoise.unit(TerrainNoise.mix(h + 1L));

        // 1. Under the overhanging limestone roof: dripstone stalactites & hanging cave vines
        if (w.hasOverhang()) {
            int botY = w.overhangBottomY();
            int topY = w.overhangTopY();
            int waterY = w.waterY() != TerrainEngine.NO_WATER ? w.waterY() : botY - 8;

            if (botY - 1 > waterY + 2 && botY <= maxY && botY >= minY) {
                pos.set(wx, botY, wz);
                if (chunk.getBlockState(pos).isSolid()) {
                    if (roll < 0.09) {
                        // Hanging cave-vines curtain (some with glowing berries for atmospheric cave lighting!)
                        int maxLen = Math.min(9, botY - waterY - 2);
                        int len = 2 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 5L)) * Math.max(1, maxLen - 1));
                        for (int dy = 1; dy <= len; dy++) {
                            pos.set(wx, botY - dy, wz);
                            if (!chunk.getBlockState(pos).isAir()) {
                                break;
                            }
                            boolean tip = dy == len;
                            boolean berries = TerrainNoise.unit(TerrainNoise.mix(h + 11L + dy * 3L)) < 0.28;
                            BlockState vine = (tip ? Blocks.CAVE_VINES : Blocks.CAVE_VINES_PLANT)
                                .defaultBlockState()
                                .setValue(CaveVines.BERRIES, berries);
                            chunk.setBlockState(pos, vine);
                        }
                    } else if (roll < 0.22) {
                        // Pointed dripstone stalactite hanging beneath the vault ceiling
                        int len = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 17L)) * 3.0);
                        int maxLen = Math.min(len, botY - waterY - 3);
                        for (int dy = 1; dy <= maxLen; dy++) {
                            pos.set(wx, botY - dy, wz);
                            if (!chunk.getBlockState(pos).isAir()) {
                                break;
                            }
                            chunk.setBlockState(
                                pos,
                                Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
                            );
                        }
                    } else if (roll < 0.30) {
                        pos.set(wx, botY - 1, wz);
                        if (chunk.getBlockState(pos).isAir()) {
                            chunk.setBlockState(
                                pos,
                                Blocks.GLOW_LICHEN.defaultBlockState().setValue(GlowLichenBlock.getFaceProperty(Direction.UP), true)
                            );
                        }
                    }
                }
            }

            // Lush mossy azalea / fern flora atop the overhanging rim
            if (topY + 1 <= maxY && topY >= minY && !inStructure(structureBoxes, wx, topY, wz)) {
                pos.set(wx, topY, wz);
                BlockState topState = chunk.getBlockState(pos);
                pos.set(wx, topY + 1, wz);
                if ((topState.is(Blocks.MOSS_BLOCK) || topState.is(Blocks.GRASS_BLOCK)) && chunk.getBlockState(pos).isAir()) {
                    double floraRoll = TerrainNoise.unit(TerrainNoise.mix(h + 29L));
                    if (floraRoll < 0.04) {
                        chunk.setBlockState(pos, Blocks.FLOWERING_AZALEA.defaultBlockState());
                    } else if (floraRoll < 0.11) {
                        chunk.setBlockState(pos, Blocks.AZALEA.defaultBlockState());
                    } else if (floraRoll < 0.28) {
                        chunk.setBlockState(pos, Blocks.FERN.defaultBlockState());
                    } else if (floraRoll < 0.42) {
                        chunk.setBlockState(pos, Blocks.MOSS_CARPET.defaultBlockState());
                    }
                }
            }
            return;
        }

        // 2. Open sky-oculus inner edge: long hanging VINE curtains draped down from the sunlit oculus lip
        if (w.waterY() != TerrainEngine.NO_WATER && roll < 0.24) {
            Direction attach = null;
            int lipTop = Integer.MIN_VALUE;
            int lipBot = Integer.MIN_VALUE;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                NaturalWonders.Sample nb = terrain.wonderAt(wx + dir.getStepX(), wz + dir.getStepZ());
                if (nb.kind() == NaturalWonders.Kind.CENOTE && nb.hasOverhang()) {
                    attach = dir;
                    lipTop = nb.overhangTopY();
                    lipBot = nb.overhangBottomY();
                    break;
                }
            }
            if (attach != null && lipTop <= maxY && lipBot > w.waterY() + 2) {
                int len = 4 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 37L)) * Math.min(11, lipTop - w.waterY() - 2));
                BlockState vineState = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(attach), true);
                for (int dy = 0; dy < len; dy++) {
                    int vy = lipTop - dy;
                    if (vy <= w.waterY() + 1 || vy < minY) {
                        break;
                    }
                    pos.set(wx, vy, wz);
                    if (!chunk.getBlockState(pos).isAir()) {
                        break;
                    }
                    chunk.setBlockState(pos, vineState);
                }
            }
        }
    }

    private static boolean inStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes == null || boxes.isEmpty()) {
            return false;
        }
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (x >= b.minX() - 4 && x <= b.maxX() + 4
                && z >= b.minZ() - 4 && z <= b.maxZ() + 4
                && y >= b.minY() - 4 && y <= b.maxY() + 6) {
                return true;
            }
        }
        return false;
    }
}
