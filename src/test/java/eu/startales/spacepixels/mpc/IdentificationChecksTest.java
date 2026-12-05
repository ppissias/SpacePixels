package eu.startales.spacepixels.mpc;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The record of Identify all and the MPC ITF check beside a report, and what an export says from it. */
public class IdentificationChecksTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** Before any check both are missing; each run adds the objects it covered; the last Identify all's problems are told. */
    @Test
    public void exportProblemsFollowTheChecksThatRan() throws Exception {
        File report = folder.newFolder("detections_1");
        assertEquals(2, IdentificationChecks.problems(report, "s/r#FM1", "FM1").size());

        IdentificationChecks.record(report, IdentificationChecks.Kind.IDENTIFY, "identify", List.of("FM1", "T2"), List.of("Horizons did not answer for 2 objects."));
        var problems = IdentificationChecks.problems(report, "s/r#FM1", "FM1");
        assertEquals(2, problems.size());
        assertTrue(problems.getFirst(), problems.getFirst().contains("was incomplete: Horizons did not answer"));
        assertTrue(problems.getLast(), problems.getLast().contains("itf has not been run"));

        IdentificationChecks.record(report, IdentificationChecks.Kind.IDENTIFY, "Identify all", List.of("FM3"), List.of());
        IdentificationChecks.record(report, IdentificationChecks.Kind.ITF, "itf", List.of("FM1"), List.of());
        assertEquals(List.of(), IdentificationChecks.problems(report, "s/r#FM1", "FM1"));
        var checks = IdentificationChecks.load(report);
        assertEquals(List.of("FM1", "FM3", "T2"), checks.identify.objects);
        assertEquals("Identify all", checks.identify.by);
        assertNull(checks.identify.problems);
        assertEquals(1, IdentificationChecks.problems(report, "s/r#FM3", "FM3").size());
    }
}
