package dev.stratafront.world;

import java.util.*;
import org.junit.jupiter.api.Test;
import static dev.stratafront.world.StructureSitePreflight.Position;
import static dev.stratafront.world.StructureSitePreflight.SiteMask;
import static dev.stratafront.world.StructureSitePreflight.Write;
import static dev.stratafront.world.MillSiteSurvey.*;
import static dev.stratafront.world.MillSiteSurvey.Material.*;
import static org.junit.jupiter.api.Assertions.*;

final class MillSiteSurveyTest {
    private final Position source = new Position(-16, 63, 16);
    private final Position plot = offset(source, 4, 0, -4);
    private final Position crop = offset(plot, 0, 1, 0);

    private Site site() {
        return prepare(new SiteMask(List.of(new Write(plot, "minecraft:farmland[moisture=7]"),
            new Write(crop, "minecraft:wheat[age=6]")), Set.of(), Set.of(), Set.of()), source, Set.of());
    }

    private Map<Position, Evidence> fixture(Site site) {
        var cells = new HashMap<Position, Evidence>();
        for (var p : site.mask().influence()) {
            var material = p.equals(source) ? STILL_SOURCE : p.y() <= source.y() ? NATURAL_SOIL : AIR;
            cells.put(p, new Evidence(material, 8, true, false));
        }
        return cells;
    }

    @Test void sealedSourceIsReadOnlyAndNeverAuthorizesPlacement() {
        var site = site();
        assertEquals(162, site.hydration().size());
        assertFalse(site.targets().containsKey(source));
        assertEquals(Status.COMPATIBLE, assess(site, site.digest(), fixture(site), true, true).status());
        assertEquals(Status.UNKNOWN, assess(site, "wrong", fixture(site), true, true).status());
        assertEquals(Status.UNKNOWN, assess(site, site.digest(), fixture(site), true, null).status());
        assertEquals(Status.REJECT, assess(site, site.digest(), fixture(site), false, true).status());
    }

    @Test void everyObservationRequiredAndNoOtherFluidsAllowed() {
        var s = site();
        var cells = fixture(s);
        for (var p : s.mask().influence()) {
            var old = cells.remove(p);
            assertEquals(Status.UNKNOWN, assess(s, s.digest(), cells, true, true).status());
            cells.put(p, new Evidence(OTHER_WATER, 15, true, false));
            assertEquals(Status.REJECT, assess(s, s.digest(), cells, true, true).status());
            cells.put(p, old);
        }
    }

    @Test void missingSupportLightOrClearanceBlocksTheWholeField() {
        var s = site();
        for (var p : s.mask().drySupport()) {
            var cells = fixture(s);
            cells.put(p, new Evidence(AIR, 15, true, false));
            assertEquals(Reason.BAD_SUPPORT, assess(s, s.digest(), cells, true, true).reason());
        }
        var cells = fixture(s);
        cells.put(crop, new Evidence(AIR, 7, true, false));
        assertEquals(Reason.LOW_LIGHT, assess(s, s.digest(), cells, true, true).reason());
        cells.put(crop, new Evidence(AIR, 15, false, false));
        assertEquals(Reason.SHADE, assess(s, s.digest(), cells, true, true).reason());
        cells.put(crop, new Evidence(AIR, -1, null, false));
        assertEquals(Status.UNKNOWN, assess(s, s.digest(), cells, true, true).status());
        cells.put(crop, new Evidence(BLOCKED, 15, true, false));
        assertEquals(Reason.OBSTRUCTION, assess(s, s.digest(), cells, true, true).reason());
        cells.put(crop, new Evidence(AIR, 15, true, true));
        assertEquals(Reason.PROTECTED, assess(s, s.digest(), cells, true, true).reason());
    }

    @Test void cannotMixWitnessesOrUseStaleCellFacts() {
        var site = site();
        var key = new StructureLoadedCapture.Key(new UUID(1,2), new UUID(3,4), "minecraft:overworld",
            1, "mill", "test", "a".repeat(64), site.digest());
        var values = fixture(site);
        var facts = new HashMap<Position, CellFacts>();
        var observations = new ArrayList<StructureLoadedCapture.Observation>();
        values.forEach((p,e) -> {
            var raw = new StructureLoadedCapture.RawCell(p.equals(source) ? "minecraft:water[level=0]"
                : e.material() == AIR ? "minecraft:air" : "minecraft:dirt",
                p.equals(source) ? "minecraft:water" : "minecraft:empty");
            observations.add(new StructureLoadedCapture.Observation(p,raw));
            facts.put(p,new CellFacts(raw,e));
        });
        var stamps = values.keySet().stream().map(Position::chunk).distinct()
            .map(c -> new StructureLoadedCapture.ChunkStamp(c,1)).toList();
        var witness = new StructureLoadedCapture.Witness(key,site.digest(),stamps,observations);
        assertEquals(Status.COMPATIBLE,assessCaptured(site,key,witness,facts,true,true).status());
        var other = new StructureLoadedCapture.Key(key.worldBirth(),new UUID(9,9),key.dimension(),
            1,"mill","test",key.blueprintSha(),site.digest());
        assertEquals(Status.UNKNOWN,assessCaptured(site,other,witness,facts,true,true).status());
        var missing = new StructureLoadedCapture.Witness(key,site.digest(),List.of(),observations);
        assertEquals(Status.UNKNOWN,assessCaptured(site,key,missing,facts,true,true).status());
        observations.set(0, observations.getLast());
        var dup = new StructureLoadedCapture.Witness(key,site.digest(),stamps,observations);
        assertEquals(Status.UNKNOWN,assessCaptured(site,key,dup,facts,true,true).status());
        facts.put(source,new CellFacts(facts.get(crop).observed(),values.get(source)));
        assertEquals(Status.UNKNOWN,assessCaptured(site,key,witness,facts,true,true).status());
    }

    @Test void invalidGeometryCannotBeSurveyed() {
        var s = site();
        assertThrows(IllegalArgumentException.class, () -> prepare(s.mask(),offset(source,-1,0,0),Set.of()));
        var writes = new ArrayList<>(s.mask().writes());
        writes.add(new Write(source,"minecraft:dirt"));
        assertThrows(IllegalArgumentException.class, () -> prepare(new SiteMask(writes,Set.of(),Set.of(),Set.of()),source,Set.of()));
        assertThrows(ArithmeticException.class, () -> offset(new Position(Integer.MAX_VALUE,0,0),1,0,0));
    }
}
