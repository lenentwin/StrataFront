package dev.stratafront.world;

import dev.stratafront.world.StructureSitePreflight.Chunk;
import dev.stratafront.world.StructureSitePreflight.Position;
import dev.stratafront.world.StructureSitePreflight.References;
import dev.stratafront.world.StructureSitePreflight.SiteMask;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * Dormant loaded-only observation seam. The caller must already hold trusted approval and
 * birth evidence. There is no production issuer, registration, terrain classification or writer.
 */
final class StructureLoadedCapture {
    static final int MAX_CHUNKS = 16;
    static final int MAX_CELLS = 24_000;

    private StructureLoadedCapture() {}

    enum Failure {
        WRONG_THREAD, UNKNOWN_AUTHORITY, WRONG_SCOPE, EXCESS_OR_INCOMPLETE_MASK,
        INVALID_CANONICAL_MASK, MASK_DIGEST_MISMATCH, UNKNOWN_BIRTH,
        NOT_LOADED, WRONG_RESIDENT, OLD_RESIDENT, NOT_READY_FULL, LOCAL_STRUCTURE,
        UNKNOWN_REFERENCES, PENDING_LOCAL_WORK, UNKNOWN_CELL, EXPIRED_EVIDENCE, READ_FAILED
    }

    enum ResidentStatus { READY_FULL, NOT_READY_FULL, OLD }

    /** blueprintSha is the external artifact identity; influenceSha is the expected transformed v1 mask. */
    record Key(UUID worldBirth, UUID serverSession, String dimension, long registryEpoch,
               String structureId, String engineeringRevision, String blueprintSha, String influenceSha) {
        Key {
            Objects.requireNonNull(worldBirth);
            Objects.requireNonNull(serverSession);
            if (Objects.requireNonNull(dimension).isBlank() || registryEpoch < 0
                || Objects.requireNonNull(structureId).isBlank() || Objects.requireNonNull(engineeringRevision).isBlank()
                || !validSha(blueprintSha) || !validSha(influenceSha)) {
                throw new IllegalArgumentException("Incomplete observation key");
            }
        }

        private static boolean validSha(String sha) {
            return sha != null && sha.matches("[0-9a-f]{64}");
        }
    }

    /** Returned only by a future trusted approval + session authority, not an incoming boolean. */
    record Scope(Key key, Object levelIdentity, Set<Chunk> chunks, SiteMask mask) {
        Scope {
            Objects.requireNonNull(key);
            Objects.requireNonNull(levelIdentity);
            chunks = Set.copyOf(chunks);
            Objects.requireNonNull(mask);
        }
    }

    /** Ephemeral trusted evidence for one exact born instance; never included in the witness. */
    record Birth(Key key, Chunk chunk, Object residentIdentity, long serial) {}

    interface Authority {
        Scope resolve(Key key, Object levelIdentity);
        Birth birth(Scope scope, Chunk chunk);
    }

    interface LoadedSource {
        boolean onServerThread();
        Object levelIdentity();
        String dimension();
        Resident peek(Chunk chunk);
    }

    interface Resident {
        Object identity();
        Chunk position();
        ResidentStatus status();
        References references();
        boolean pendingLocalWork();
        RawCell read(Position position);
    }

    record RawCell(String blockState, String fluidState) {
        RawCell {
            Objects.requireNonNull(blockState);
            Objects.requireNonNull(fluidState);
        }
    }

    record ChunkStamp(Chunk chunk, long birthSerial) {}
    record Observation(Position position, RawCell contents) {}

    /** Sorted value copies only. There is no live LevelChunk, map, authority or load callback. */
    record Witness(Key key, String observedMaskSha256, List<ChunkStamp> chunks, List<Observation> cells) {
        Witness {
            chunks = List.copyOf(chunks);
            cells = List.copyOf(cells);
        }
    }

    record Result(Witness witness, Failure failure, Chunk chunk, Position position) {}

    /** The sole prospective game adapter: one noncreating peek per authorized coordinate. */
    static Result capture(ServerLevel level, Authority authority, Key key) {
        return capture(new LoadedSource() {
            @Override public boolean onServerThread() { return level.getServer().isSameThread(); }
            @Override public Object levelIdentity() { return level; }
            @Override public String dimension() { return level.dimension().identifier().toString(); }
            @Override public Resident peek(Chunk p) {
                var cache = level.getChunkSource();
                // hasChunk is only the current visible holder/ticket-level predicate, not a load.
                // getChunkNow is the only operation fetching the resident object.
                if (!cache.hasChunk(p.x(), p.z())) return null;
                LevelChunk existing = cache.getChunkNow(p.x(), p.z());
                return existing == null ? null : new LoadedLevelChunk(level, existing);
            }
        }, authority, key);
    }

    static Result capture(LoadedSource source, Authority authority, Key key) {
        if (!source.onServerThread()) return stop(Failure.WRONG_THREAD, null, null);
        try {
            Object levelIdentity = source.levelIdentity();
            Scope scope = authority.resolve(key, levelIdentity);
            if (scope == null) return stop(Failure.UNKNOWN_AUTHORITY, null, null);
            if (!key.equals(scope.key()) || levelIdentity != scope.levelIdentity()
                || !key.dimension().equals(source.dimension())) return stop(Failure.WRONG_SCOPE, null, null);
            var observed = scope.mask();
            var cells = observed.influence();
            if (scope.chunks().isEmpty() || scope.chunks().size() > MAX_CHUNKS
                || cells.isEmpty() || cells.size() > MAX_CELLS || observed.writes().size() > MAX_CELLS
                || observed.drySupport().size() > MAX_CELLS || observed.dryClearance().size() > MAX_CELLS) {
                return stop(Failure.EXCESS_OR_INCOMPLETE_MASK, null, null);
            }
            var owners = new TreeSet<Chunk>();
            for (Position p : cells) owners.add(p.chunk());
            if (!owners.equals(scope.chunks())) return stop(Failure.EXCESS_OR_INCOMPLETE_MASK, null, null);

            var digest = StructureSitePreflight.checkMask(observed);
            if (!digest.valid()) {
                Position p = digest.position();
                return stop(Failure.INVALID_CANONICAL_MASK, p == null ? null : p.chunk(), p);
            }
            if (!key.influenceSha().equals(digest.sha256())) {
                return stop(Failure.MASK_DIGEST_MISMATCH, null, null);
            }

            var births = new HashMap<Chunk, Birth>();
            var residents = new HashMap<Chunk, Resident>();
            var stamps = new ArrayList<ChunkStamp>();
            for (Chunk p : owners) {
                Birth birth = authority.birth(scope, p);
                if (!matchesBirth(birth, key, p)) return stop(Failure.UNKNOWN_BIRTH, p, null);
                Resident resident = source.peek(p);
                if (resident == null) return stop(Failure.NOT_LOADED, p, null);
                if (!p.equals(resident.position()) || birth.residentIdentity() != resident.identity()) {
                    return stop(Failure.WRONG_RESIDENT, p, null);
                }
                var status = resident.status();
                if (status == ResidentStatus.OLD) return stop(Failure.OLD_RESIDENT, p, null);
                if (status != ResidentStatus.READY_FULL) return stop(Failure.NOT_READY_FULL, p, null);
                var references = resident.references();
                if (references == References.PRESENT) return stop(Failure.LOCAL_STRUCTURE, p, null);
                if (references != References.CLEAR) return stop(Failure.UNKNOWN_REFERENCES, p, null);
                if (resident.pendingLocalWork()) return stop(Failure.PENDING_LOCAL_WORK, p, null);
                births.put(p, birth);
                residents.put(p, resident);
                stamps.add(new ChunkStamp(p, birth.serial()));
            }

            var observations = new ArrayList<Observation>();
            for (Position p : new TreeSet<>(cells)) {
                RawCell raw = residents.get(p.chunk()).read(p);
                if (raw == null) return stop(Failure.UNKNOWN_CELL, p.chunk(), p);
                observations.add(new Observation(p, raw));
            }

            Scope current = authority.resolve(key, levelIdentity);
            if (!scope.equals(current) || levelIdentity != current.levelIdentity()) {
                return stop(Failure.EXPIRED_EVIDENCE, null, null);
            }
            for (Chunk p : owners) {
                Birth before = births.get(p);
                Birth after = authority.birth(current, p);
                if (!matchesBirth(after, key, p) || before.serial() != after.serial()
                    || before.residentIdentity() != after.residentIdentity()) {
                    return stop(Failure.EXPIRED_EVIDENCE, p, null);
                }
            }
            return new Result(new Witness(key, digest.sha256(), stamps, observations), null, null, null);
        } catch (RuntimeException unavailable) {
            return stop(Failure.READ_FAILED, null, null);
        }
    }

    private static boolean matchesBirth(Birth proof, Key key, Chunk p) {
        return proof != null && key.equals(proof.key()) && p.equals(proof.chunk())
            && proof.residentIdentity() != null && proof.serial() > 0;
    }

    private static Result stop(Failure reason, Chunk chunk, Position position) {
        return new Result(null, reason, chunk, position);
    }

    private record LoadedLevelChunk(ServerLevel level, LevelChunk loaded) implements Resident {
        @Override public Object identity() { return loaded; }
        @Override public Chunk position() { return new Chunk(loaded.getPos().x, loaded.getPos().z); }

        @Override
        public ResidentStatus status() {
            if (loaded.isUpgrading() || loaded.isOldNoiseGeneration() || !loaded.getUpgradeData().isEmpty()) {
                return ResidentStatus.OLD;
            }
            return loaded.getLevel() == level && !loaded.isEmpty() && loaded.isLightCorrect()
                && loaded.getPersistedStatus() == ChunkStatus.FULL
                && loaded.getFullStatus().isOrAfter(FullChunkStatus.FULL)
                ? ResidentStatus.READY_FULL : ResidentStatus.NOT_READY_FULL;
        }

        @Override
        public References references() {
            for (var refs : loaded.getAllReferences().values()) {
                if (refs == null) return References.UNKNOWN;
                if (!refs.isEmpty()) return References.PRESENT;
            }
            for (StructureStart start : loaded.getAllStarts().values()) {
                if (start == StructureStart.INVALID_START) continue;
                if (start == null || !start.isValid()) return References.UNKNOWN;
                return References.PRESENT;
            }
            return References.CLEAR;
        }

        @Override
        public boolean pendingLocalWork() {
            var ticks = loaded.getTicksForSerialization(level.getGameTime());
            if (!ticks.blocks().isEmpty() || !ticks.fluids().isEmpty() || !loaded.getBlockEntitiesPos().isEmpty()) {
                return true;
            }
            for (var entry : loaded.getPostProcessing()) {
                if (entry != null && !entry.isEmpty()) return true;
            }
            return false;
        }

        @Override
        public RawCell read(Position p) {
            if (!position().equals(p.chunk()) || loaded.isOutsideBuildHeight(p.y())) return null;
            var pos = new BlockPos(p.x(), p.y(), p.z());
            var block = loaded.getBlockState(pos);
            var fluid = loaded.getFluidState(pos);
            var blockKey = block.getBlockHolder().unwrapKey();
            var fluidKey = BuiltInRegistries.FLUID.getResourceKey(fluid.getType());
            if (blockKey.isEmpty() || fluidKey.isEmpty()) return null;
            return new RawCell(canonical(blockKey.get().identifier().toString(), block.getValues().entrySet().stream()),
                canonical(fluidKey.get().identifier().toString(), fluid.getValues().entrySet().stream()));
        }
    }

    private static String canonical(String id, Stream<?> properties) {
        var ordered = properties.map(Object::toString).sorted().toList();
        return ordered.isEmpty() ? id : id + "[" + String.join(",", ordered) + "]";
    }
}
