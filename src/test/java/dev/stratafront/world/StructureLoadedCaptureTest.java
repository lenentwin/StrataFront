package dev.stratafront.world;

import static dev.stratafront.world.StructureLoadedCapture.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.world.StructureSitePreflight.Chunk;
import dev.stratafront.world.StructureSitePreflight.Position;
import dev.stratafront.world.StructureSitePreflight.References;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StructureLoadedCaptureTest {
    private static final Key KEY = new Key(new UUID(0, 1), new UUID(0, 2), "minecraft:overworld",
        3, "stratafront_wgo:qa_structure", "test-revision", "1".repeat(64), "2".repeat(64));
    private static final Chunk WEST = new Chunk(-1, 0), EAST = new Chunk(0, 0);
    private static final Position LEFT = new Position(-1, 70, 0), RIGHT = new Position(0, 70, 0);
    private static final RawCell AIR = new RawCell("minecraft:air", "minecraft:empty");

    private static final class Existing implements Resident {
        final Chunk chunk;
        final Object id = new Object();
        ResidentStatus status = ResidentStatus.READY_FULL;
        References refs = References.CLEAR;
        RawCell value = AIR;
        boolean pending;
        final List<Position> reads;
        Runnable onRead = () -> {};

        Existing(Chunk c, List<Position> reads) {
            this.chunk = c;
            this.reads = reads;
        }

        @Override public Object identity() { return id; }
        @Override public Chunk position() { return chunk; }
        @Override public ResidentStatus status() { return status; }
        @Override public References references() { return refs; }
        @Override public boolean pendingLocalWork() { return pending; }
        @Override public RawCell read(Position p) {
            reads.add(p);
            onRead.run();
            return value;
        }
    }

    private static final class Fake implements LoadedSource, Authority {
        final Object level = new Object();
        final List<Chunk> peeks = new ArrayList<>();
        final List<Position> reads = new ArrayList<>();
        final Map<Chunk, Existing> loaded = new HashMap<>();
        final Map<Chunk, Birth> proof = new HashMap<>();
        boolean thread = true;
        int resolves;
        Scope allowed = new Scope(KEY, level, Set.of(EAST, WEST), Set.of(RIGHT, LEFT));

        Fake() {
            loaded.put(WEST, new Existing(WEST, reads));
            loaded.put(EAST, new Existing(EAST, reads));
            proof.put(WEST, new Birth(KEY, WEST, loaded.get(WEST).id, 10));
            proof.put(EAST, new Birth(KEY, EAST, loaded.get(EAST).id, 11));
        }

        @Override public boolean onServerThread() { return thread; }
        @Override public Object levelIdentity() { return level; }
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public Resident peek(Chunk p) {
            peeks.add(p);
            return loaded.get(p);
        }
        @Override public Scope resolve(Key key, Object world) {
            resolves++;
            return allowed;
        }
        @Override public Birth birth(Scope scope, Chunk p) { return proof.get(p); }

        Result run() { return capture(this, this, KEY); }
    }

    private static void denied(Result result, Failure reason, Chunk chunk) {
        assertNull(result.witness());
        assertEquals(reason, result.failure());
        assertEquals(chunk, result.chunk());
    }

    @Test
    void wrongThreadAndNoAuthorityDoNotPeek() {
        var f = new Fake();
        f.thread = false;
        denied(f.run(), Failure.WRONG_THREAD, null);
        assertEquals(0, f.resolves);
        assertTrue(f.peeks.isEmpty());
        f.thread = true;
        f.allowed = null;
        denied(f.run(), Failure.UNKNOWN_AUTHORITY, null);
        assertTrue(f.peeks.isEmpty());
    }

    @Test
    void wrongApprovalHashOrLevelIdentityOrRegistryEpochDoNotPeek() {
        var f = new Fake();
        var altered = new Key(KEY.worldBirth(), KEY.serverSession(), KEY.dimension(),
            KEY.registryEpoch(), KEY.structureId(), KEY.engineeringRevision(), "a".repeat(64), KEY.influenceSha());
        f.allowed = new Scope(altered, f.level, Set.of(WEST), Set.of(LEFT));
        denied(f.run(), Failure.WRONG_SCOPE, null);
        altered = new Key(KEY.worldBirth(), KEY.serverSession(), KEY.dimension(),
            KEY.registryEpoch()+1, KEY.structureId(), KEY.engineeringRevision(), KEY.blueprintSha(), KEY.influenceSha());
        f.allowed = new Scope(altered, f.level, Set.of(WEST), Set.of(LEFT));
        denied(f.run(), Failure.WRONG_SCOPE, null);
        f.allowed = new Scope(KEY, new Object(), Set.of(WEST), Set.of(LEFT));
        denied(f.run(), Failure.WRONG_SCOPE, null);
        assertTrue(f.peeks.isEmpty());
    }

    @Test
    void capsAndExactFootprintOwnershipAreCheckedBeforePeeks() {
        var f = new Fake();
        f.allowed = new Scope(KEY, f.level, Set.of(WEST), Set.of(LEFT, RIGHT));
        denied(f.run(), Failure.EXCESS_OR_INCOMPLETE_MASK, null);
        var chunks = new HashSet<Chunk>();
        var points = new HashSet<Position>();
        for (int i = 0; i <= MAX_CHUNKS; i++) {
            chunks.add(new Chunk(i, 0));
            points.add(new Position(i*16, 70, 0));
        }
        f.allowed = new Scope(KEY, f.level, chunks, points);
        denied(f.run(), Failure.EXCESS_OR_INCOMPLETE_MASK, null);

        points.clear();
        for (int i = 0; i <= MAX_CELLS; i++) points.add(new Position(-1, i, 0));
        f.allowed = new Scope(KEY, f.level, Set.of(WEST), points);
        denied(f.run(), Failure.EXCESS_OR_INCOMPLETE_MASK, null);
        assertTrue(f.peeks.isEmpty());
    }

    @Test
    void unknownBirthOrReplacedEntityIsNotInterpretedAsFresh() {
        var f = new Fake();
        f.proof.remove(WEST);
        denied(f.run(), Failure.UNKNOWN_BIRTH, WEST);
        assertTrue(f.peeks.isEmpty());
        f.proof.put(WEST, new Birth(KEY, WEST, f.loaded.get(WEST).id, 10));
        f.loaded.put(WEST, new Existing(WEST, f.reads));
        denied(f.run(), Failure.WRONG_RESIDENT, WEST);
        assertEquals(List.of(WEST), f.peeks);
        assertTrue(f.reads.isEmpty());
    }

    @Test
    void missingPartialOrOldResidentStopsNoFallbackAndNoCellReads() {
        var f = new Fake();
        var w = f.loaded.remove(WEST);
        denied(f.run(), Failure.NOT_LOADED, WEST);
        assertEquals(List.of(WEST), f.peeks);
        f.peeks.clear();
        f.loaded.put(WEST, w);
        w.status = ResidentStatus.NOT_READY_FULL;
        denied(f.run(), Failure.NOT_READY_FULL, WEST);
        assertEquals(List.of(WEST), f.peeks);
        f.peeks.clear();
        w.status = ResidentStatus.OLD;
        denied(f.run(), Failure.OLD_RESIDENT, WEST);
        assertEquals(List.of(WEST), f.peeks);
        assertTrue(f.reads.isEmpty());
    }

    @Test
    void localRefsUnknownRefsAndPendingWorkNeverReadMore() {
        var f = new Fake();
        var west = f.loaded.get(WEST);
        west.refs = References.PRESENT;
        denied(f.run(), Failure.LOCAL_STRUCTURE, WEST);
        assertEquals(List.of(WEST), f.peeks);
        f.peeks.clear();
        west.refs = References.UNKNOWN;
        denied(f.run(), Failure.UNKNOWN_REFERENCES, WEST);
        assertEquals(List.of(WEST), f.peeks);
        f.peeks.clear();
        west.refs = References.CLEAR;
        west.pending = true;
        denied(f.run(), Failure.PENDING_LOCAL_WORK, WEST);
        assertEquals(List.of(WEST), f.peeks);
        assertTrue(f.reads.isEmpty());
    }

    @Test
    void revokedScopeOrChangedBirthDuringCaptureYieldsNoWitness() {
        var f1 = new Fake();
        f1.loaded.get(WEST).onRead = () -> f1.allowed = null;
        denied(f1.run(), Failure.EXPIRED_EVIDENCE, null);
        assertEquals(List.of(WEST, EAST), f1.peeks);
        var f2 = new Fake();
        f2.loaded.get(RIGHT.chunk()).onRead = () ->
            f2.proof.put(EAST, new Birth(KEY, EAST, f2.loaded.get(EAST).id, 12));
        denied(f2.run(), Failure.EXPIRED_EVIDENCE, EAST);
        assertEquals(List.of(WEST, EAST), f2.peeks);
    }

    @Test
    void missingOrFaultedCellDiscardsWholeObservation() {
        var f = new Fake();
        f.loaded.get(EAST).value = null;
        var result = f.run();
        denied(result, Failure.UNKNOWN_CELL, EAST);
        assertEquals(RIGHT, result.position());
        assertEquals(List.of(WEST, EAST), f.peeks);
        f.peeks.clear();
        f.loaded.get(WEST).onRead = () -> { throw new IllegalStateException("no approved read"); };
        denied(f.run(), Failure.READ_FAILED, null);
        assertEquals(List.of(WEST, EAST), f.peeks);
    }

    @Test
    void outputIsOrderedAndDetachedFromInputsAndResidents() {
        var f = new Fake();
        var chunks = new HashSet<>(Set.of(EAST, WEST));
        var cells = new HashSet<>(Set.of(RIGHT, LEFT));
        f.allowed = new Scope(KEY, f.level, chunks, cells);
        chunks.clear();
        cells.clear();
        var result = f.run();
        assertNull(result.failure());
        assertEquals(KEY, result.witness().key());
        assertEquals(List.of(new ChunkStamp(WEST, 10), new ChunkStamp(EAST, 11)), result.witness().chunks());
        assertEquals(List.of(new Observation(LEFT, AIR), new Observation(RIGHT, AIR)), result.witness().cells());
        assertEquals(List.of(WEST, EAST), f.peeks);
        assertEquals(List.of(LEFT, RIGHT), f.reads);
        f.loaded.get(WEST).value = new RawCell("minecraft:stone", "minecraft:empty");
        f.loaded.clear();
        assertEquals(List.of(new Observation(LEFT, AIR), new Observation(RIGHT, AIR)), result.witness().cells());
        assertThrows(UnsupportedOperationException.class, () -> result.witness().chunks().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.witness().cells().clear());
    }
}
