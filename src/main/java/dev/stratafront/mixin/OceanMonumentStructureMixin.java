package dev.stratafront.mixin;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Preserves StrataFront's ocean-floor vertical grounding of Ocean Monuments when chunks reload from disk.
 */
@Mixin(OceanMonumentStructure.class)
abstract class OceanMonumentStructureMixin {
    @Inject(method = "regeneratePiecesAfterLoad", at = @At("RETURN"))
    private static void stratafront$preserveMonumentFloorY(ChunkPos pos, long seed, PiecesContainer oldPieces,
                                                           CallbackInfoReturnable<PiecesContainer> cir) {
        PiecesContainer rebuilt = cir.getReturnValue();
        if (oldPieces == null || oldPieces.isEmpty() || rebuilt == null || rebuilt.isEmpty()) return;
        int savedMinY = oldPieces.pieces().get(0).getBoundingBox().minY();
        StructurePiece top = rebuilt.pieces().get(0);
        int dy = savedMinY - top.getBoundingBox().minY();
        if (dy != 0) {
            for (StructurePiece piece : rebuilt.pieces()) {
                piece.move(0, dy, 0);
            }
        }
    }
}
