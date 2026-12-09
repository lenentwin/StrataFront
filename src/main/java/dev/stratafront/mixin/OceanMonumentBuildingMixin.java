package dev.stratafront.mixin;

import java.util.List;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentPieces;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Ensures shifting a MonumentBuilding vertically down toward StrataFront's deep ocean floor
 * also moves all interior rooms, wings, penthouse, and Elder Guardian spawns in lockstep.
 */
@Mixin(OceanMonumentPieces.MonumentBuilding.class)
abstract class OceanMonumentBuildingMixin extends StructurePiece {
    @Shadow @Final
    private List<? extends StructurePiece> childPieces;

    protected OceanMonumentBuildingMixin(StructurePieceType type, int genDepth,
                                         net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        super(type, genDepth, box);
    }

    @Override
    public void move(int dx, int dy, int dz) {
        super.move(dx, dy, dz);
        for (StructurePiece child : this.childPieces) {
            child.move(dx, dy, dz);
        }
    }
}
