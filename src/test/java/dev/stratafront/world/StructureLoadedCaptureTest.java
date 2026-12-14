package dev.stratafront.world;

import static dev.stratafront.world.StructureLoadedCapture.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.world.StructureSitePreflight.Chunk;
import dev.stratafront.world.StructureSitePreflight.Position;
import dev.stratafront.world.StructureSitePreflight.References;
import dev.stratafront.world.StructureSitePreflight.SiteMask;
import dev.stratafront.world.StructureSitePreflight.Write;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StructureLoadedCaptureTest {
    private static final Chunk WEST = new Chunk(-1, 0), EAST = new Chunk(0, 0);
    private static final Position LEFT = new Position(-1, 70, 2), RIGHT = new Position(0, 70, 2);
    private static final RawCell AIR = new RawCell("minecraft:air", "minecraft:empty");
    private static final List<Write> WRITES = List.of(new Write(LEFT, "minecraft:stone"),
        new Write(RIGHT, "minecraft:spruce_log[axis=y]"));
    private static final Set<Position> SUPPORT = Set.of(new Position(-1, 69, 2), new Position(0, 69, 2));
    private static final Set<Position> CLEARANCE = Set.of(new Position(-1, 71, 2));
    private static final SiteMask ORIGINAL = mask(influence());
    private static final Key KEY = new Key(new UUID(0, 1), new UUID(0, 2), "minecraft:overworld",
        3, "stratafront_wgo:qa_structure", "test-revision", "1".repeat(64),
        StructureSitePreflight.checkMask(ORIGINAL).sha256());

    private static Set<Position> influence() {
        var cells = new HashSet<Position>();
        for (int x = -2; x <= 1; x++) {
            for (int y = 69; y <= 72; y++) {
                for (int z = 1; z <= 3; z++) cells.add(new Position(x, y, z));
            }
        }
        return cells;
    }

    private static SiteMask mask(Set<Position> influence) {
        return new SiteMask(WRITES, SUPPORT, CLEARANCE, influence);
    }

    private static Set<Chunk> owners(SiteMask mask) {
        var owners = new HashSet<Chunk>();
        for (Position p : mask.influence()) owners.add(p.chunk());
        return owners;
    }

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
        int resolves, birthLookups;
        Scope allowed = new Scope(KEY, level, Set.of(EAST, WEST), ORIGINAL);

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
        @Override public Birth birth(Scope scope, Chunk p) {
            birthLookups++;
            return proof.get(p);
        }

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
        f.allowed = new Scope(altered, f.level, Set.of(WEST), ORIGINAL);
        denied(f.run(), Failure.WRONG_SCOPE, null);
        altered = new Key(KEY.worldBirth(), KEY.serverSession(), KEY.dimension(),
            KEY.registryEpoch()+1, KEY.structureId(), KEY.engineeringRevision(), KEY.blueprintSha(), KEY.influenceSha());
        f.allowed = new Scope(altered, f.level, Set.of(WEST), ORIGINAL);
        denied(f.run(), Failure.WRONG_SCOPE, null);
        f.allowed = new Scope(KEY, new Object(), Set.of(WEST), ORIGINAL);
        denied(f.run(), Failure.WRONG_SCOPE, null);
        assertTrue(f.peeks.isEmpty());
    }

    @Test
    void capsAndExactFootprintOwnershipAreCheckedBeforePeeks() {
        var f = new Fake();
        f.allowed = new Scope(KEY, f.level, Set.of(WEST), ORIGINAL);
        denied(f.run(), Failure.EXCESS_OR_INCOMPLETE_MASK, null);
        var chunks = new HashSet<Chunk>();
        var points = new HashSet<Position>();
        for (int i = 0; i <= MAX_CHUNKS; i++) {
            chunks.add(new Chunk(i, 0));
            points.add(new Position(i*16, 70, 0));
        }
        f.allowed = new Scope(KEY, f.level, chunks, mask(points));
        denied(f.run(), Failure.EXCESS_OR_INCOMPLETE_MASK, null);

        points.clear();
        for (int i = 0; i <= MAX_CELLS; i++) points.add(new Position(-1, i, 0));
        f.allowed = new Scope(KEY, f.level, Set.of(WEST), mask(points));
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
        assertEquals(ORIGINAL.influence().stream().filter(p -> p.chunk().equals(EAST)).sorted().findFirst().orElseThrow(), result.position());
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
        var cells = influence();
        f.allowed = new Scope(KEY, f.level, chunks, mask(cells));
        chunks.clear();
        cells.clear();
        var result = f.run();
        assertNull(result.failure());
        assertEquals(KEY, result.witness().key());
        assertEquals(List.of(new ChunkStamp(WEST, 10), new ChunkStamp(EAST, 11)), result.witness().chunks());
        assertEquals(ORIGINAL.influence().stream().sorted().map(p -> new Observation(p, AIR)).toList(), result.witness().cells());
        assertEquals(List.of(WEST, EAST), f.peeks);
        assertEquals(ORIGINAL.influence().stream().sorted().toList(), f.reads);
        assertEquals(KEY.influenceSha(), result.witness().observedMaskSha256());
        f.loaded.get(WEST).value = new RawCell("minecraft:stone", "minecraft:empty");
        f.loaded.clear();
        assertEquals(ORIGINAL.influence().stream().sorted().map(p -> new Observation(p, AIR)).toList(), result.witness().cells());
        assertThrows(UnsupportedOperationException.class, () -> result.witness().chunks().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.witness().cells().clear());
    }

    @Test
    void sameClaimedHashWithDifferentExactStateRoleCoordinateOrHaloDoesNotReachBirthOrPeek() {
        var extended = influence();
        extended.add(new Position(1, 73, 2));
        var shifted = new Position(0, 71, 2);
        var altered = List.of(
            new SiteMask(List.of(WRITES.get(0), new Write(RIGHT, "minecraft:spruce_log[axis=z]")),
                SUPPORT, CLEARANCE, influence()),
            new SiteMask(WRITES, SUPPORT, Set.of(shifted), influence()),
            new SiteMask(List.of(WRITES.get(0), new Write(shifted, "minecraft:spruce_log[axis=y]")),
                SUPPORT, CLEARANCE, influence()),
            mask(extended)
        );
        for (SiteMask changed : altered) {
            assertTrue(StructureSitePreflight.checkMask(changed).valid());
            var f = new Fake();
            f.allowed = new Scope(KEY, f.level, owners(changed), changed);
            denied(f.run(), Failure.MASK_DIGEST_MISMATCH, null);
            assertEquals(0, f.birthLookups);
            assertTrue(f.peeks.isEmpty());
        }
    }

    @Test
    void malformedDuplicateOrOverflowingCaptureMasksFailBeforeLookup() {
        var overflowHalo = influence();
        overflowHalo.add(new Position(Integer.MAX_VALUE, 1, 2));
        var invalid = List.of(
            new SiteMask(List.of(new Write(LEFT, "minecraft:bad[half=up,half=down]"), WRITES.get(1)),
                SUPPORT, CLEARANCE, influence()),
            new SiteMask(List.of(WRITES.get(0), WRITES.get(1), WRITES.get(0)),
                SUPPORT, CLEARANCE, influence()),
            mask(overflowHalo)
        );
        for (SiteMask changed : invalid) {
            var f = new Fake();
            f.allowed = new Scope(KEY, f.level, owners(changed), changed);
            var result = f.run();
            denied(result, Failure.INVALID_CANONICAL_MASK, result.position().chunk());
            assertEquals(0, f.birthLookups);
            assertTrue(f.peeks.isEmpty());
        }
    }

    @Test
    void sameAuthenticatedMaskCanBeReorderedAtFinalPermissionCheck() {
        var f = new Fake();
        var reversed = new SiteMask(List.of(WRITES.get(1), WRITES.get(0)), SUPPORT, CLEARANCE, influence());
        assertEquals(ORIGINAL, reversed);
        f.loaded.get(WEST).onRead = () -> f.allowed = new Scope(KEY, f.level, owners(reversed), reversed);
        var result = f.run();
        assertNull(result.failure());
        assertEquals(KEY.influenceSha(), result.witness().observedMaskSha256());
        assertEquals(List.of(WEST, EAST), f.peeks);
    }
}
