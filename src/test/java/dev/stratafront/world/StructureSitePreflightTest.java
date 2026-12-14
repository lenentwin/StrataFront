package dev.stratafront.world;

import static dev.stratafront.world.StructureSitePreflight.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class StructureSitePreflightTest {
    private static final Position LEFT = new Position(-1, 70, -4);
    private static final Position RIGHT = new Position(0, 70, -4);
    private static final Position SUPPORT = new Position(-1, 69, -4);
    private static final Position OTHER_SUPPORT = new Position(0, 69, -4);
    private static final Position CLEARANCE = new Position(-1, 71, -4);
    private static final Position OUTER = new Position(1, 74, -5);
    private static final Chunk WEST = new Chunk(-1, -1);
    private static final Chunk EAST = new Chunk(0, -1);
    private static final String STONE = "minecraft:stone";
    private static final String WOOD = "minecraft:spruce_log[axis=y]";
    private static final List<Write> WRITES = List.of(new Write(LEFT, STONE), new Write(RIGHT, WOOD));
    private static final ChunkEvidence FULL = new ChunkEvidence(Freshness.PROVEN_FRESH, Coverage.FULL, References.CLEAR);

    private static Set<Position> influence() {
        Set<Position> out = new HashSet<>();
        for (int x = -2; x <= 1; x++) {
            for (int y = 69; y <= 74; y++) {
                for (int z = -5; z <= -3; z++) out.add(new Position(x, y, z));
            }
        }
        return out;
    }

    private static Map<Position, CellState> cells() {
        var out = new HashMap<Position, CellState>();
        influence().forEach(p -> out.put(p, CellState.DRY_AIR));
        out.put(SUPPORT, CellState.DRY_BEARING);
        out.put(OTHER_SUPPORT, CellState.DRY_BEARING);
        out.put(new Position(-2, 74, -3), CellState.DRY_OCCUPIED); // Existing terrain in a read-only halo.
        return out;
    }

    private static Entitlement entitlement(boolean approved, Set<Position> influence) {
        return new Entitlement(approved, Map.of(LEFT, STONE, RIGHT, WOOD),
            Set.of(SUPPORT, OTHER_SUPPORT), Set.of(CLEARANCE), influence);
    }

    private static Snapshot snapshot() {
        return new Snapshot(Freshness.PROVEN_FRESH, Map.of(WEST, FULL, EAST, FULL), cells());
    }

    private static void denied(Decision d, Status status, Reason reason, Position p, Chunk c) {
        assertEquals(status, d.status());
        assertEquals(reason, d.reason());
        assertEquals(p, d.position());
        assertEquals(c, d.chunk());
        assertNull(d.plan(), "Do not surface a partial plan");
    }

    @Test
    void sortedWholePlanOnlyAcrossNegativeChunkBoundary() {
        var rules = entitlement(true, influence());
        var input = snapshot();
        var d = evaluate(input, rules, List.of(WRITES.get(1), WRITES.get(0)));
        assertEquals(Status.PLAN_ONLY, d.status());
        assertEquals(Reason.NONE, d.reason());
        assertEquals(WRITES, d.plan().writes());
        assertEquals(influence().stream().sorted().toList(), d.plan().influence());
        assertEquals(d, evaluate(input, rules, WRITES));
        assertEquals(WEST, LEFT.chunk());
        assertEquals(EAST, RIGHT.chunk());
        assertThrows(UnsupportedOperationException.class, () -> d.plan().writes().clear());
        assertThrows(UnsupportedOperationException.class, () -> d.plan().influence().clear());
    }

    @Test
    void refusesWithoutApprovalOrProvenFreshWorld() {
        denied(evaluate(snapshot(), entitlement(false, influence()), WRITES),
            Status.REJECT, Reason.NOT_APPROVED, null, null);
        for (var world : List.of(Freshness.OLD, Freshness.UNKNOWN)) {
            var snap = new Snapshot(world, snapshot().chunks(), cells());
            denied(evaluate(snap, entitlement(true, influence()), WRITES),
                world == Freshness.OLD ? Status.REJECT : Status.UNKNOWN,
                world == Freshness.OLD ? Reason.OLD_WORLD : Reason.WORLD_FRESHNESS_UNKNOWN, null, null);
        }
    }

    @Test
    void demandsVisibleFreshFullChunksAndRealStructureEvidence() {
        var rules = entitlement(true, influence());
        var missing = new Snapshot(Freshness.PROVEN_FRESH, Map.of(WEST, FULL), cells());
        denied(evaluate(missing, rules, WRITES), Status.UNKNOWN, Reason.MISSING_CHUNK, null, EAST);
        chunkMismatch(new ChunkEvidence(Freshness.OLD, Coverage.FULL, References.CLEAR),
            Status.REJECT, Reason.OLD_CHUNK);
        chunkMismatch(new ChunkEvidence(Freshness.PROVEN_FRESH, Coverage.PARTIAL, References.CLEAR),
            Status.UNKNOWN, Reason.PARTIAL_CHUNK);
        chunkMismatch(new ChunkEvidence(Freshness.UNKNOWN, Coverage.FULL, References.CLEAR),
            Status.UNKNOWN, Reason.CHUNK_FRESHNESS_UNKNOWN);
        chunkMismatch(new ChunkEvidence(Freshness.PROVEN_FRESH, Coverage.FULL, References.PRESENT),
            Status.REJECT, Reason.ACTUAL_STRUCTURE_REFERENCE);
        chunkMismatch(new ChunkEvidence(Freshness.PROVEN_FRESH, Coverage.FULL, References.UNKNOWN),
            Status.UNKNOWN, Reason.REFERENCES_UNKNOWN);
    }

    private static void chunkMismatch(ChunkEvidence other, Status status, Reason reason) {
        var snap = new Snapshot(Freshness.PROVEN_FRESH, Map.of(WEST, FULL, EAST, other), cells());
        denied(evaluate(snap, entitlement(true, influence()), WRITES), status, reason, null, EAST);
    }

    @Test
    void rejectsVoidAtSupportAndObstaclesAtClearanceOrWrite() {
        cellMismatch(SUPPORT, CellState.DRY_AIR, Status.REJECT, Reason.NOT_DRY_BEARING);
        cellMismatch(CLEARANCE, CellState.DRY_OCCUPIED, Status.REJECT, Reason.CLEARANCE_OBSTRUCTED);
        cellMismatch(RIGHT, CellState.DRY_BEARING, Status.REJECT, Reason.WRITE_OCCUPIED);
    }

    @Test
    void requiresEvidenceAcrossAllDeclared3dCellsNotJustWrites() {
        cellMismatch(OUTER, null, Status.UNKNOWN, Reason.MISSING_CELL);
        cellMismatch(OUTER, CellState.UNKNOWN, Status.UNKNOWN, Reason.CELL_UNKNOWN);
        cellMismatch(OUTER, CellState.PENDING_UPDATE, Status.UNKNOWN, Reason.PENDING_UPDATE_IN_INFLUENCE);
        cellMismatch(OUTER, CellState.FLUID, Status.REJECT, Reason.FLUID_IN_INFLUENCE);
        cellMismatch(OUTER, CellState.PROTECTED, Status.REJECT, Reason.PROTECTED_CELL_IN_INFLUENCE);
        var truncated = influence();
        var missingFace = new Position(1, 70, -4);
        assertTrue(truncated.remove(missingFace));
        denied(evaluate(snapshot(), entitlement(true, truncated), WRITES),
            Status.REJECT, Reason.INCOMPLETE_INFLUENCE_MASK, missingFace, EAST);
    }

    private static void cellMismatch(Position p, CellState cell, Status status, Reason reason) {
        var copy = cells();
        if (cell == null) copy.remove(p); else copy.put(p, cell);
        var snap = new Snapshot(Freshness.PROVEN_FRESH, snapshot().chunks(), copy);
        denied(evaluate(snap, entitlement(true, influence()), WRITES), status, reason, p, p.chunk());
    }

    @Test
    void rejectsDuplicateOrTrimmedOrChangedWholeProposal() {
        var rules = entitlement(true, influence());
        var duplicate = List.of(WRITES.get(1), new Write(LEFT, WOOD), WRITES.get(0));
        denied(evaluate(snapshot(), rules, duplicate), Status.REJECT, Reason.DUPLICATE_WRITE, LEFT, WEST);
        denied(evaluate(snapshot(), rules, List.of(WRITES.get(0))),
            Status.REJECT, Reason.DIFFERENT_APPROVED_WRITES, RIGHT, EAST);
        denied(evaluate(snapshot(), rules, List.of(new Write(LEFT, WOOD), WRITES.get(1))),
            Status.REJECT, Reason.DIFFERENT_APPROVED_WRITES, LEFT, WEST);
        var impossible = new Entitlement(true, rules.writes(), Set.of(CLEARANCE), rules.dryClearance(), rules.influence());
        denied(evaluate(snapshot(), impossible, WRITES), Status.REJECT, Reason.CONFLICTING_CELL_ROLE, CLEARANCE, WEST);
    }

    @Test
    void positionOverflowFailsClosedNotWrappedToAnotherChunk() {
        var p = new Position(Integer.MAX_VALUE, 1, 2);
        var rules = new Entitlement(true, Map.of(p, STONE), Set.of(SUPPORT), Set.of(), Set.of(p, SUPPORT));
        denied(evaluate(snapshot(), rules, List.of(new Write(p, STONE))),
            Status.REJECT, Reason.POSITION_OVERFLOW, p, p.chunk());
    }

    @Test
    void onlyReadsOwnedSnapshotAndNeverMutatesInputs() {
        var cellInput = cells();
        var chunkInput = new HashMap<>(snapshot().chunks());
        var writeInput = new HashMap<Position, String>(Map.of(LEFT, STONE, RIGHT, WOOD));
        var influenceInput = influence();
        var input = new Snapshot(Freshness.PROVEN_FRESH, chunkInput, cellInput);
        var rules = new Entitlement(true, writeInput, Set.of(SUPPORT, OTHER_SUPPORT),
            Set.of(CLEARANCE), influenceInput);
        var mutableProposal = new ArrayList<>(List.of(WRITES.get(1), WRITES.get(0)));
        var submitted = List.copyOf(mutableProposal);

        // Callers may reuse their capture buffers; this snapshot has no loading or lookup callback.
        cellInput.clear();
        chunkInput.clear();
        writeInput.clear();
        influenceInput.clear();

        assertEquals(Status.PLAN_ONLY, evaluate(input, rules, mutableProposal).status());
        assertEquals(submitted, mutableProposal);
        assertEquals(cells(), input.cells());
        assertEquals(Map.of(WEST, FULL, EAST, FULL), input.chunks());
        assertEquals(influence(), rules.influence());
        assertThrows(UnsupportedOperationException.class, () -> input.cells().clear());
        assertThrows(UnsupportedOperationException.class, () -> input.chunks().clear());
        assertThrows(UnsupportedOperationException.class, () -> rules.writes().clear());
    }

    @Test
    void v1MaskHashMatchesIndependentGoldenBytesAndIgnoresInputOrder() {
        List<Write> submitted = new ArrayList<>(List.of(WRITES.get(1), WRITES.get(0)));
        var rules = entitlement(true, influence());
        var shuffled = new SiteMask(submitted, rules.drySupport(), rules.dryClearance(), new HashSet<>(rules.influence()));
        String pinned = "f1ce4dd8dcade7dd4be416061123e4abf0497c11aaa5cd5bb59ee936a7b90ae5";
        assertEquals(pinned, checkMask(shuffled).sha256());
        assertEquals(pinned, checkMask(rules.siteMask()).sha256());
        assertEquals(pinned, evaluate(snapshot(), rules, submitted).plan().maskSha256());
        assertEquals(List.of(WRITES.get(1), WRITES.get(0)), submitted);
        assertThrows(UnsupportedOperationException.class, () -> shuffled.writes().clear());
        assertThrows(UnsupportedOperationException.class, () -> shuffled.influence().clear());
    }

    @Test
    void aBitOfRoleGeometryExactStateOrHaloCannotKeepTheHash() {
        var rules = entitlement(true, influence());
        String trusted = checkMask(rules.siteMask()).sha256();
        var moved = new Position(0, 72, -4);
        var anotherRole = new Position(0, 71, -4);
        var extended = influence();
        extended.add(new Position(1, 75, -5));
        var mutations = List.of(
            new SiteMask(List.of(WRITES.get(0), new Write(moved, WOOD)),
                rules.drySupport(), rules.dryClearance(), rules.influence()),
            new SiteMask(List.of(WRITES.get(0), new Write(RIGHT, "minecraft:spruce_log[axis=z]")),
                rules.drySupport(), rules.dryClearance(), rules.influence()),
            new SiteMask(WRITES, rules.drySupport(), Set.of(anotherRole), rules.influence()),
            new SiteMask(WRITES, rules.drySupport(), rules.dryClearance(), extended)
        );
        for (SiteMask changed : mutations) {
            MaskCheck result = checkMask(changed);
            assertTrue(result.valid(), () -> result.toString());
            assertNotEquals(trusted, result.sha256());
        }
    }

    @Test
    void invalidCoordinatesDuplicateWritesAndNoncanonicalStateKeysNeverProduceHash() {
        var rules = entitlement(true, influence());
        for (String bad : List.of("air", "minecraft:stone[]", "minecraft:oak_log[axis=y,axis=x]",
                "minecraft:oak_log[waterlogged=false,axis=x]", "minecraft:stone[axis=y]junk")) {
            var mask = new SiteMask(List.of(new Write(LEFT, bad), WRITES.get(1)),
                rules.drySupport(), rules.dryClearance(), rules.influence());
            var r = checkMask(mask);
            assertEquals(Reason.MALFORMED_STATE_KEY, r.reason());
            assertNull(r.sha256());
        }
        var dup = new SiteMask(List.of(WRITES.get(0), WRITES.get(0), WRITES.get(1)),
            rules.drySupport(), rules.dryClearance(), rules.influence());
        assertEquals(Reason.DUPLICATE_WRITE, checkMask(dup).reason());
        assertNull(checkMask(dup).sha256());
        var edge = new Position(Integer.MAX_VALUE, 2, 0);
        var overflow = new SiteMask(List.of(new Write(edge, STONE)), Set.of(SUPPORT), Set.of(), Set.of(edge, SUPPORT));
        assertEquals(Reason.POSITION_OVERFLOW, checkMask(overflow).reason());
        assertNull(checkMask(overflow).sha256());
    }
}
