package dev.stratafront.world;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static dev.stratafront.world.StructureSitePreflight.*;

/**
 * Detached assessment of a mill with an existing irrigation pocket. A compatible
 * observation is not placement authority. No chunk access, mutations or tickets.
 */
final class MillSiteSurvey {
    private MillSiteSurvey() {}

    enum Material { AIR, NATURAL_GROUND, NATURAL_SOIL, STILL_SOURCE, OTHER_WATER, BLOCKED, UNKNOWN }
    enum Status { COMPATIBLE, REJECT, UNKNOWN }
    enum Reason { NONE, MASK_CHANGED, INCOMPLETE, WRONG_BIOME, UNSTABLE_WATER, EXTRA_WATER,
        MISSING_SOURCE, BAD_SUPPORT, BAD_SOIL, OBSTRUCTION, LOW_LIGHT, SHADE, PROTECTED }

    record Evidence(Material material, int rawLight, Boolean skyVisible, boolean protectedCell) {}
    record Result(Status status, Reason reason, Position position) {}
    record Site(SiteMask mask, Position source, Set<Position> soil, Set<Position> crops,
                Set<Position> hydration, Map<Position, String> targets, String digest) {
        Site {
            crops = Set.copyOf(crops);
            soil = Set.copyOf(soil);
            hydration = Set.copyOf(hydration);
            targets = Map.copyOf(targets);
        }
    }

    /** All positions must already be in the same coordinate system. */
    static Site prepare(SiteMask geometry, Position source, Set<Position> soil) {
        var targets = new TreeMap<Position, String>();
        var crops = new TreeSet<Position>();
        var hydration = new TreeSet<Position>();
        var influence = new HashSet<>(geometry.influence());
        var supports = new HashSet<>(geometry.drySupport());
        var clearance = new HashSet<>(geometry.dryClearance());
        if (!supports.containsAll(soil)) throw new IllegalArgumentException("Unbound planting soil");
        for (var write : geometry.writes()) {
            var p = write.position();
            if (targets.put(p, write.canonicalState()) != null) throw new IllegalArgumentException("Duplicate cell");
            influence.add(p);
            influence.addAll(p.faces());
            if (p.y() < source.y()) throw new IllegalArgumentException("Below foundation");
            if (p.y() == source.y()) supports.add(offset(p, 0, -1, 0));
            String state = write.canonicalState();
            if (state.startsWith("minecraft:wheat[")) crops.add(p);
            if (!state.equals("minecraft:farmland[moisture=7]")) continue;
            if (p.y() != source.y() || Math.abs((long) p.x() - source.x()) > 4
                || Math.abs((long) p.z() - source.z()) > 4) throw new IllegalArgumentException("Dry farmland");
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++)
                for (int dy = 0; dy <= 1; dy++) hydration.add(offset(p, dx, dy, dz));
        }
        if (crops.isEmpty() || !hydration.contains(source)) throw new IllegalArgumentException("Missing field");
        for (var crop : crops) {
            if (!"minecraft:farmland[moisture=7]".equals(targets.get(offset(crop, 0, -1, 0))))
                throw new IllegalArgumentException("Orphan wheat");
            clearance.add(offset(crop, 0, 1, 0));
        }
        if (supports.contains(source) || clearance.contains(source) || targets.containsKey(source))
            throw new IllegalArgumentException("Source is read-only");
        for (int i = 0; i < 5; i++) {
            var p = offset(source, i == 1 ? 1 : i == 2 ? -1 : 0, 0, i == 3 ? 1 : i == 4 ? -1 : 0);
            if (i != 0) supports.add(p);
            supports.add(offset(p, 0, -1, 0));
            clearance.add(offset(p, 0, 1, 0));
        }
        influence.addAll(hydration);
        influence.addAll(supports);
        influence.addAll(clearance);
        var mask = new SiteMask(geometry.writes(), supports, clearance, influence);
        var digest = checkMask(mask);
        if (!digest.valid() || influence.size() > StructureLoadedCapture.MAX_CELLS
            || influence.stream().map(Position::chunk).distinct().count() > StructureLoadedCapture.MAX_CHUNKS)
            throw new IllegalArgumentException("Invalid or oversized mask: " + digest.reason());
        return new Site(mask, source, soil, crops, hydration, targets, digest.sha256());
    }

    /** Extra facts have to describe the exact state observed in the same capture. */
    record CellFacts(StructureLoadedCapture.RawCell observed, Evidence evidence) {}

    static Result assessCaptured(Site site, StructureLoadedCapture.Key expected,
                                 StructureLoadedCapture.Witness witness, Map<Position, CellFacts> facts,
                                 Boolean naturalMeadow, Boolean stableSource) {
        if (witness == null || !witness.key().equals(expected)
            || !site.digest.equals(expected.influenceSha())
            || !site.digest.equals(witness.observedMaskSha256()))
            return unknown(Reason.MASK_CHANGED, null);

        var owners = new HashSet<Chunk>();
        for (var p : site.mask.influence()) owners.add(p.chunk());
        for (var stamp : witness.chunks()) {
            if (stamp.birthSerial() <= 0 || !owners.remove(stamp.chunk()))
                return unknown(Reason.INCOMPLETE, null);
        }
        if (!owners.isEmpty() || facts.size() != site.mask.influence().size()
            || witness.cells().size() != facts.size()) return unknown(Reason.INCOMPLETE, null);
        var verified = new TreeMap<Position, Evidence>();
        for (var observation : witness.cells()) {
            Position p = observation.position();
            if (p == null || !site.mask.influence().contains(p)) return unknown(Reason.MASK_CHANGED, p);
            var fact = facts.get(p);
            if (fact == null || fact.evidence == null || observation.contents() == null
                || !observation.contents().equals(fact.observed) || verified.put(p, fact.evidence) != null)
                return unknown(Reason.INCOMPLETE, p);
        }
        return assess(site, site.digest, verified, naturalMeadow, stableSource);
    }

    static Result assess(Site site, String observedDigest, Map<Position, Evidence> cells,
                         Boolean naturalMeadow, Boolean stableSource) {
        if (!site.digest.equals(observedDigest)) return unknown(Reason.MASK_CHANGED, null);
        if (Boolean.FALSE.equals(naturalMeadow)) return reject(Reason.WRONG_BIOME, null);
        if (Boolean.FALSE.equals(stableSource)) return reject(Reason.UNSTABLE_WATER, site.source);
        Position missing = null;
        for (var p : new TreeSet<>(site.mask.influence())) {
            var e = cells.get(p);
            if (e != null && e.protectedCell) return reject(Reason.PROTECTED, p);
            if (e == null || e.material == null || e.material == Material.UNKNOWN) {
                if (missing == null) missing = p;
                continue;
            }
            if (site.source.equals(p)) {
                if (e.material != Material.STILL_SOURCE) return reject(Reason.MISSING_SOURCE, p);
                continue;
            }
            if (e.material == Material.STILL_SOURCE || e.material == Material.OTHER_WATER)
                return reject(Reason.EXTRA_WATER, p);
            if (site.soil.contains(p) && e.material != Material.NATURAL_SOIL) return reject(Reason.BAD_SOIL, p);
            boolean ground = site.mask.drySupport().contains(p)
                || site.targets.containsKey(p) && p.y() == site.source.y();
            if (ground && e.material != Material.NATURAL_GROUND && e.material != Material.NATURAL_SOIL)
                return reject(Reason.BAD_SUPPORT, p);
            if (!ground && (site.targets.containsKey(p) || site.mask.dryClearance().contains(p))
                && e.material != Material.AIR) return reject(Reason.OBSTRUCTION, p);
            if (site.crops.contains(p)) {
                if (e.rawLight < 0 || e.rawLight > 15 || e.skyVisible == null) {
                    if (missing == null) missing = p;
                } else if (e.rawLight < 8) return reject(Reason.LOW_LIGHT, p);
                else if (!e.skyVisible) return reject(Reason.SHADE, p);
            }
        }
        if (missing != null || naturalMeadow == null || stableSource == null) return unknown(Reason.INCOMPLETE, missing);
        return new Result(Status.COMPATIBLE, Reason.NONE, null);
    }

    static Position offset(Position p, int dx, int dy, int dz) {
        return new Position(Math.addExact(p.x(), dx), Math.addExact(p.y(), dy), Math.addExact(p.z(), dz));
    }

    private static Result reject(Reason reason, Position p) { return new Result(Status.REJECT, reason, p); }
    private static Result unknown(Reason reason, Position p) { return new Result(Status.UNKNOWN, reason, p); }
}
