package dev.stratafront.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

/**
 * A static inspection of the exposed surface on a user-chosen segment, not pathfinding.
 * No jumping, motion, supports hidden below a canopy or passage safety are inferred.
 */
final class FieldLine {
    record Point(int x, int z) {}

    enum Mark { LEVEL, STEP, EDGE, WATER, FLUID, UNKNOWN }

    record Reading(Mark mark, int y) {
        static final Reading UNKNOWN = new Reading(Mark.UNKNOWN, 0);
        static final Reading WATER = new Reading(Mark.WATER, 0);
        static final Reading FLUID = new Reading(Mark.FLUID, 0);
        static Reading floor(int y) { return new Reading(Mark.LEVEL, y); }
    }

    interface Probe { Reading at(int x, int z); }

    private record Contact(double enter, double exit, int along, Reading sample) {}

    // Column half-width plus standing player's half-width, rounded out at touching corners.
    private static final double REACH = 0.5 + 0.300001;
    private static final int LIMIT = 11 * 16;
    private final Mark[] marks;
    private final double length;
    private int rise, drop, side;
    private boolean water, fluid, unknown;

    private FieldLine(double length) {
        this.length = length;
        marks = new Mark[(int) Math.ceil(length * 8)];
        Arrays.fill(marks, Mark.LEVEL);
    }

    double length() { return length; }
    int rise() { return rise; }
    int drop() { return drop; }
    int side() { return side; }
    boolean water() { return water; }
    boolean fluid() { return fluid; }
    boolean unknown() { return unknown; }
    boolean flat() { return !unknown && !fluid && !water && rise == 0 && drop == 0 && side == 0; }

    /** Unknown always wins over a narrower, seemingly clear interval, even at low resolution. */
    Mark between(double from, double to) {
        Mark worst = Mark.LEVEL;
        int end = Math.min(marks.length, (int) Math.ceil(to * marks.length));
        for (int i = Math.max(0, (int) Math.floor(from * marks.length)); i < end; i++)
            if (marks[i].ordinal() > worst.ordinal()) worst = marks[i];
        return worst;
    }

    static FieldLine inspect(Point a, Point b, Probe blocks) {
        if (a == null || b == null || a.equals(b)
                || Math.abs((long) b.x - a.x) >= LIMIT || Math.abs((long) b.z - a.z) >= LIMIT)
            return null;
        int dx = b.x - a.x, dz = b.z - a.z;
        var line = new FieldLine(Math.hypot(dx, dz));
        var cells = new ArrayList<Contact>();
        // Intersect the center ray with every candidate square expanded by the footprint.
        // Unlike a sampled centerline this includes even very short diagonal side contacts.
        for (int iz = Math.min(0, dz); iz <= Math.max(0, dz); iz++) {
            int z = a.z + iz;
            double nearZ = dz == 0 ? 0 : (z - a.z - Math.copySign(REACH, dz)) / dz;
            double farZ = dz == 0 ? 1 : (z - a.z + Math.copySign(REACH, dz)) / dz;
            for (int ix = Math.min(0, dx); ix <= Math.max(0, dx); ix++) {
                int x = a.x + ix;
                double nearX = dx == 0 ? 0 : (x - a.x - Math.copySign(REACH, dx)) / dx;
                double farX = dx == 0 ? 1 : (x - a.x + Math.copySign(REACH, dx)) / dx;
                double enter = Math.max(0, Math.max(nearX, nearZ));
                double exit = Math.min(1, Math.min(farX, farZ));
                if (enter >= exit) continue;
                Reading r = blocks.at(x, z);
                cells.add(new Contact(enter, exit, (x - a.x) * dx + (z - a.z) * dz,
                    r == null ? Reading.UNKNOWN : r));
            }
        }
        cells.sort(Comparator.comparingDouble(Contact::enter));
        var touching = new ArrayList<Contact>(4);
        for (Contact here : cells) {
            Mark mark = here.sample.mark;
            line.water |= mark == Mark.WATER;
            line.fluid |= mark == Mark.FLUID;
            line.unknown |= mark == Mark.UNKNOWN;
            line.paint(here.enter, here.exit, mark);
            touching.removeIf(prev -> prev.exit <= here.enter);
            if (mark != Mark.LEVEL) continue;
            for (Contact prev : touching) {
                int change = here.sample.y - prev.sample.y;
                if (change == 0) continue;
                if (here.along == prev.along) line.side = Math.max(line.side, Math.abs(change));
                else {
                    if (here.along < prev.along) change = -change;
                    line.rise = Math.max(line.rise, change);
                    line.drop = Math.max(line.drop, -change);
                }
                line.paint(here.enter, Math.min(prev.exit, here.exit),
                    Math.abs(change) > 1 ? Mark.EDGE : Mark.STEP);
            }
            touching.add(here);
        }
        return line;
    }

    private void paint(double from, double to, Mark mark) {
        if (mark == Mark.LEVEL) return;
        int end = (int) Math.ceil(to * marks.length);
        for (int i = (int) Math.floor(from * marks.length); i < end; i++)
            if (mark.ordinal() > marks[i].ordinal()) marks[i] = mark;
    }
}
