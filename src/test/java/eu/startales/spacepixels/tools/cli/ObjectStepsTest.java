package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.mpc.ReportedObjects;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The artefact flags the {@code objects} command gives: satellite-trail lines, stationary faint movers, the frame edge. */
public class ObjectStepsTest {
    private static ReportedObjects.ReportedObject trailed(String id, double x, double y, double vx, double vy) {
        return new ReportedObjects.ReportedObject(id, ReportedObjects.TRAILED_FAINT_MOVER, "check", List.of(), null,
                List.of(new ReportedObjects.Position(1, x, y, null, null)), 100.0, 45.0,
                new ReportedObjects.Motion(x, y, 0, vx, vy));
    }

    /** Four pieces of one trail (same direction, on one line) are flagged; a parallel one far away and a crossing one are not. */
    @Test public void piecesOfOneTrailAreFlagged() {
        List<ReportedObjects.ReportedObject> objects = new ArrayList<>();
        for (int i = 0; i < 4; i++) objects.add(trailed("FM" + i, 100 + 200 * i, 100 + 200 * i, 1, 1.01));
        objects.add(trailed("FM10", 900, 100, 1, 1));   // parallel, 566 px across the line
        objects.add(trailed("FM11", 500, 500, 1, -1));  // on the line, crossing it
        var report = new ReportedObjects.Report(new File("."), List.of(), objects, 4.0);
        assertEquals(Set.of("FM0", "FM1", "FM2", "FM3"), ObjectSteps.trailLines(report));
    }

    /** A faint mover that stacks better without motion is stationary; one near the border is at the edge. */
    @Test public void stationaryAndEdgeFlags() {
        var inside = trailed("FM1", 500, 500, 1, 0);
        var edge = trailed("FM2", 10, 500, 1, 0);
        assertEquals(List.of("stationary"), ObjectSteps.flags(inside, new double[]{12, 13}, Set.of(), 2046, 4094));
        assertTrue(ObjectSteps.flags(inside, new double[]{13, 12}, Set.of(), 2046, 4094).isEmpty());
        assertEquals(List.of("satellite-trail line", "edge"), ObjectSteps.flags(edge, null, Set.of("FM2"), 2046, 4094));
    }

    /** A faint mover scoring below 10 gets the weak-signal note unless it matches a known object. */
    @Test public void weakSignalNoteOnlyWithoutKnownMatch() {
        var unknown = trailed("FM1", 500, 500, 1, 0);
        assertEquals(List.of("weak signal"), ObjectSteps.flags(unknown, new double[]{9.9, 2}, Set.of(), 2046, 4094));
        assertTrue(ObjectSteps.flags(unknown, new double[]{10, 2}, Set.of(), 2046, 4094).isEmpty());
        var known = new ReportedObjects.ReportedObject("FM2", ReportedObjects.FAINT_MOVER, ReportedObjects.KNOWN,
                List.of("11579 Tsujitsuka"), null, List.of(new ReportedObjects.Position(1, 500, 500, null, null)), 100.0, 45.0,
                new ReportedObjects.Motion(500, 500, 0, 1, 0));
        assertTrue(ObjectSteps.flags(known, new double[]{8.5, 2}, Set.of(), 2046, 4094).isEmpty());
    }
}
