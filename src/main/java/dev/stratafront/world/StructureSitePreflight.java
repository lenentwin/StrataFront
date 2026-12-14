package dev.stratafront.world;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Pure admission check for an already captured, fresh structure site. This has no world adapter,
 * loading tickets, staging hook or placement authority. PLAN_ONLY does not establish snapshot
 * provenance, bound engine update cascades, or guarantee the site is still unchanged.
 */
final class StructureSitePreflight {
    private StructureSitePreflight() {}

    enum Freshness { PROVEN_FRESH, OLD, UNKNOWN }
    enum Coverage { FULL, PARTIAL }
    enum References { CLEAR, PRESENT, UNKNOWN }

    /** Evidence classified by a future reader; dry bearing means proven stable natural support. */
    enum CellState {
        DRY_AIR, DRY_BEARING, DRY_OCCUPIED, FLUID, PROTECTED, PENDING_UPDATE, UNKNOWN
    }

    enum Status { PLAN_ONLY, REJECT, UNKNOWN }

    enum Reason {
        NONE, NOT_APPROVED, NO_WRITES, DUPLICATE_WRITE, DIFFERENT_APPROVED_WRITES,
        NO_SUPPORT_REQUIREMENT, MALFORMED_STATE_KEY, CONFLICTING_CELL_ROLE, INCOMPLETE_INFLUENCE_MASK, POSITION_OVERFLOW,
        OLD_WORLD, WORLD_FRESHNESS_UNKNOWN, MISSING_CHUNK, OLD_CHUNK, CHUNK_FRESHNESS_UNKNOWN,
        PARTIAL_CHUNK, ACTUAL_STRUCTURE_REFERENCE, REFERENCES_UNKNOWN,
        MISSING_CELL, CELL_UNKNOWN, FLUID_IN_INFLUENCE, PROTECTED_CELL_IN_INFLUENCE,
        PENDING_UPDATE_IN_INFLUENCE, NOT_DRY_BEARING, CLEARANCE_OBSTRUCTED, WRITE_OCCUPIED
    }

    record Position(int x, int y, int z) implements Comparable<Position> {
        @Override
        public int compareTo(Position other) {
            int comparison = Integer.compare(x, other.x);
            if (comparison == 0) comparison = Integer.compare(y, other.y);
            if (comparison == 0) comparison = Integer.compare(z, other.z);
            return comparison;
        }

        Chunk chunk() {
            return new Chunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16));
        }

        List<Position> faces() {
            return List.of(
                new Position(Math.addExact(x, 1), y, z), new Position(Math.subtractExact(x, 1), y, z),
                new Position(x, Math.addExact(y, 1), z), new Position(x, Math.subtractExact(y, 1), z),
                new Position(x, y, Math.addExact(z, 1)), new Position(x, y, Math.subtractExact(z, 1))
            );
        }
    }

    record Chunk(int x, int z) implements Comparable<Chunk> {
        @Override
        public int compareTo(Chunk other) {
            int comparison = Integer.compare(x, other.x);
            return comparison != 0 ? comparison : Integer.compare(z, other.z);
        }
    }

    /** References includes real starts and refs, not a seed prediction or absent metadata. */
    record ChunkEvidence(Freshness freshness, Coverage coverage, References references) {
        ChunkEvidence {
            Objects.requireNonNull(freshness);
            Objects.requireNonNull(coverage);
            Objects.requireNonNull(references);
        }
    }

    record Snapshot(Freshness world, Map<Chunk, ChunkEvidence> chunks, Map<Position, CellState> cells) {
        Snapshot {
            Objects.requireNonNull(world);
            chunks = Map.copyOf(chunks);
            cells = Map.copyOf(cells);
        }
    }

    /**
     * The exact approved whole plan, already transformed into world coordinates. Writes contain
     * canonical destination state IDs; validation of those IDs is outside this utility. Influence
     * is a predeclared 3D envelope, not an automatic prediction of block updates.
     */
    record Entitlement(boolean approved, Map<Position, String> writes, Set<Position> drySupport,
                       Set<Position> dryClearance, Set<Position> influence) {
        Entitlement {
            writes = Map.copyOf(writes);
            drySupport = Set.copyOf(drySupport);
            dryClearance = Set.copyOf(dryClearance);
            influence = Set.copyOf(influence);
        }

        SiteMask siteMask() {
            return new SiteMask(writes.entrySet().stream().map(e -> new Write(e.getKey(), e.getValue())).toList(),
                drySupport, dryClearance, influence);
        }
    }

    record Write(Position position, String canonicalState) {
        Write {
            Objects.requireNonNull(position);
            if (Objects.requireNonNull(canonicalState).isBlank()) {
                throw new IllegalArgumentException("Expected a canonical destination state");
            }
        }
    }

    /** Lexicographic X/Y/Z order; exact whole mask, never a partial success. */
    record Plan(List<Write> writes, List<Position> influence, String maskSha256) {
        Plan {
            writes = List.copyOf(writes);
            influence = List.copyOf(influence);
        }
    }

    record Decision(Status status, Reason reason, Position position, Chunk chunk, Plan plan) {}

    /** One exact transformed mask; lists preserve repeated writes long enough to reject them. */
    record SiteMask(List<Write> writes, Set<Position> drySupport, Set<Position> dryClearance,
                    Set<Position> influence) {
        SiteMask {
            writes = List.copyOf(writes).stream()
                .sorted(Comparator.comparing(Write::position).thenComparing(Write::canonicalState)).toList();
            drySupport = Set.copyOf(drySupport);
            dryClearance = Set.copyOf(dryClearance);
            influence = Set.copyOf(influence);
        }
    }

    record MaskCheck(String sha256, Reason reason, Position position) {
        boolean valid() { return sha256 != null; }
    }

    /**
     * Exact world-space mask, sorted X/Y/Z. Length-framed ASCII domain and state keys,
     * signed big-endian integers, one role bitfield per influence cell. The input names
     * are syntax-checked only; an authority must still authenticate the approved mask.
     */
    static MaskCheck checkMask(SiteMask mask) {
        if (mask.writes().isEmpty()) return invalidMask(Reason.NO_WRITES, null);
        if (mask.drySupport().isEmpty()) return invalidMask(Reason.NO_SUPPORT_REQUIREMENT, null);
        var writes = new TreeMap<Position, String>();
        for (Write write : mask.writes()) {
            Position p = write.position();
            if (writes.putIfAbsent(p, write.canonicalState()) != null) {
                return invalidMask(Reason.DUPLICATE_WRITE, p);
            }
            if (!canonicalStateKey(write.canonicalState())) {
                return invalidMask(Reason.MALFORMED_STATE_KEY, p);
            }
        }
        var mandatory = new TreeSet<>(writes.keySet());
        for (Position p : new TreeSet<>(mask.drySupport())) {
            if (writes.containsKey(p) || mask.dryClearance().contains(p)) {
                return invalidMask(Reason.CONFLICTING_CELL_ROLE, p);
            }
            mandatory.add(p);
        }
        for (Position p : new TreeSet<>(mask.dryClearance())) {
            if (writes.containsKey(p)) return invalidMask(Reason.CONFLICTING_CELL_ROLE, p);
            mandatory.add(p);
        }
        for (Position p : writes.keySet()) {
            try {
                mandatory.addAll(p.faces());
            } catch (ArithmeticException overflow) {
                return invalidMask(Reason.POSITION_OVERFLOW, p);
            }
        }
        for (Position p : mandatory) {
            if (!mask.influence().contains(p)) return invalidMask(Reason.INCOMPLETE_INFLUENCE_MASK, p);
        }
        var covered = new TreeSet<>(mask.influence());
        for (Position p : covered) {
            if (atIntegerEdge(p.x()) || atIntegerEdge(p.y()) || atIntegerEdge(p.z())) {
                return invalidMask(Reason.POSITION_OVERFLOW, p);
            }
        }

        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                frame(out, "stratafront:structure-site-mask/v1");
                out.writeInt(covered.size());
                for (Position p : covered) {
                    String write = writes.get(p);
                    int roles = 1 | (write == null ? 0 : 2)
                        | (mask.drySupport().contains(p) ? 4 : 0)
                        | (mask.dryClearance().contains(p) ? 8 : 0);
                    out.writeInt(p.x());
                    out.writeInt(p.y());
                    out.writeInt(p.z());
                    out.writeByte(roles);
                    if (write != null) frame(out, write);
                }
            }
            return new MaskCheck(HexFormat.of().formatHex(digest.digest()), Reason.NONE, null);
        } catch (NoSuchAlgorithmException | IOException unavailable) {
            throw new IllegalStateException("Required site-mask digest unavailable", unavailable);
        }
    }

    private static final Pattern STATE_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern PROPERTY = Pattern.compile("[a-z0-9_]+=[a-z0-9_.-]+");

    private static boolean canonicalStateKey(String state) {
        if (state.length() > 1024) return false;
        int bracket = state.indexOf('[');
        if (bracket < 0) return STATE_ID.matcher(state).matches();
        if (!state.endsWith("]") || !STATE_ID.matcher(state.substring(0, bracket)).matches()) return false;
        String previous = "";
        for (String field : state.substring(bracket + 1, state.length() - 1).split(",", -1)) {
            if (!PROPERTY.matcher(field).matches()) return false;
            String name = field.substring(0, field.indexOf('='));
            if (previous.compareTo(name) >= 0) return false;
            previous = name;
        }
        return true;
    }

    private static void frame(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static boolean atIntegerEdge(int value) {
        return value == Integer.MIN_VALUE || value == Integer.MAX_VALUE;
    }

    private static MaskCheck invalidMask(Reason reason, Position position) {
        return new MaskCheck(null, reason, position);
    }

    static Decision evaluate(Snapshot snapshot, Entitlement entitled, List<Write> proposal) {
        if (!entitled.approved()) return stop(Status.REJECT, Reason.NOT_APPROVED, null, null);
        if (snapshot.world() == Freshness.OLD) return stop(Status.REJECT, Reason.OLD_WORLD, null, null);
        if (snapshot.world() != Freshness.PROVEN_FRESH) {
            return stop(Status.UNKNOWN, Reason.WORLD_FRESHNESS_UNKNOWN, null, null);
        }
        MaskCheck mask = checkMask(entitled.siteMask());
        if (!mask.valid()) {
            return mask.position() == null ? stop(Status.REJECT, mask.reason(), null, null)
                : at(Status.REJECT, mask.reason(), mask.position());
        }

        var writes = new ArrayList<>(List.copyOf(proposal));
        writes.sort(Comparator.comparing(Write::position));
        Position previous = null;
        var proposed = new TreeSet<Position>();
        for (Write write : writes) {
            Position p = write.position();
            if (p.equals(previous)) return at(Status.REJECT, Reason.DUPLICATE_WRITE, p);
            previous = p;
            proposed.add(p);
        }
        for (Write write : writes) {
            Position p = write.position();
            if (!write.canonicalState().equals(entitled.writes().get(p))) {
                return at(Status.REJECT, Reason.DIFFERENT_APPROVED_WRITES, p);
            }
        }
        for (Position p : new TreeSet<>(entitled.writes().keySet())) {
            if (!proposed.contains(p)) return at(Status.REJECT, Reason.DIFFERENT_APPROVED_WRITES, p);
        }

        var immutableMask = new TreeSet<>(entitled.influence());
        var neededChunks = new TreeSet<Chunk>();
        for (Position p : immutableMask) neededChunks.add(p.chunk());
        for (Chunk chunk : neededChunks) {
            ChunkEvidence facts = snapshot.chunks().get(chunk);
            if (facts == null) return stop(Status.UNKNOWN, Reason.MISSING_CHUNK, null, chunk);
            if (facts.freshness() == Freshness.OLD) return stop(Status.REJECT, Reason.OLD_CHUNK, null, chunk);
            if (facts.references() == References.PRESENT) {
                return stop(Status.REJECT, Reason.ACTUAL_STRUCTURE_REFERENCE, null, chunk);
            }
            if (facts.coverage() != Coverage.FULL) return stop(Status.UNKNOWN, Reason.PARTIAL_CHUNK, null, chunk);
            if (facts.freshness() != Freshness.PROVEN_FRESH) {
                return stop(Status.UNKNOWN, Reason.CHUNK_FRESHNESS_UNKNOWN, null, chunk);
            }
            if (facts.references() != References.CLEAR) {
                return stop(Status.UNKNOWN, Reason.REFERENCES_UNKNOWN, null, chunk);
            }
        }

        for (Position p : immutableMask) {
            CellState cell = snapshot.cells().get(p);
            if (cell == null) return at(Status.UNKNOWN, Reason.MISSING_CELL, p);
            switch (cell) {
                case UNKNOWN -> { return at(Status.UNKNOWN, Reason.CELL_UNKNOWN, p); }
                case FLUID -> { return at(Status.REJECT, Reason.FLUID_IN_INFLUENCE, p); }
                case PROTECTED -> { return at(Status.REJECT, Reason.PROTECTED_CELL_IN_INFLUENCE, p); }
                case PENDING_UPDATE -> { return at(Status.UNKNOWN, Reason.PENDING_UPDATE_IN_INFLUENCE, p); }
                default -> { }
            }
            if (entitled.drySupport().contains(p) && cell != CellState.DRY_BEARING) {
                return at(Status.REJECT, Reason.NOT_DRY_BEARING, p);
            }
            if (entitled.dryClearance().contains(p) && cell != CellState.DRY_AIR) {
                return at(Status.REJECT, Reason.CLEARANCE_OBSTRUCTED, p);
            }
            // Air-only admission. No generic allowance for grass, soil or an existing structure.
            if (proposed.contains(p) && cell != CellState.DRY_AIR) {
                return at(Status.REJECT, Reason.WRITE_OCCUPIED, p);
            }
        }
        return new Decision(Status.PLAN_ONLY, Reason.NONE, null, null, new Plan(writes, List.copyOf(immutableMask), mask.sha256()));
    }

    private static Decision at(Status status, Reason reason, Position position) {
        return stop(status, reason, position, position.chunk());
    }

    private static Decision stop(Status status, Reason reason, Position position, Chunk chunk) {
        return new Decision(status, reason, position, chunk, null);
    }
}
