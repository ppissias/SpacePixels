package eu.startales.spacepixels.mpc;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The linker's choices after the gates: only mutually best links within the RMS gate are kept, they join into groups
 * across nights, and the control moves one session's objects to the opposite side of its field.
 */
public class NightLinkerTest {
    private static NightLinker.Candidate candidate(String session, String id, double ra, double dec, long millis) {
        List<MpcObservation> obs = List.of(
                new MpcObservation(1, millis, 120_000, 0, 0, ra, dec, 0.05, 0.05, "Gaia3", null),
                new MpcObservation(2, millis + 3_600_000, 120_000, 0, 0, ra - 0.005, dec, 0.05, 0.05, "Gaia3", null));
        return new NightLinker.Candidate(session, "r", id, "track", "no-known-match", List.of(), null, obs, false, null, null);
    }

    private static NightLinker.Link link(NightLinker.Candidate a, NightLinker.Candidate b, double offset, Double rms) {
        return new NightLinker.Link(a, b, 1, offset, 20, 20, 0, rms, null);
    }

    /** Each side keeps its smallest-offset partner; a link over the RMS gate or not best for both sides is dropped. */
    @Test public void keepsMutuallyBestLinksWithinTheRmsGate() {
        var a = candidate("night1", "T1", 10, 0, 0);
        var b = candidate("night2", "T1", 9.5, 0, 86_400_000);
        var c = candidate("night2", "T2", 9.5, 0.01, 86_400_000);
        var d = candidate("night1", "T2", 10, 0.2, 0);
        var gates = NightLinker.Gates.defaults();
        List<NightLinker.Link> links = List.of(link(a, b, 0.1, 0.1), link(a, c, 0.3, 0.1), link(d, c, 0.2, 0.5));
        List<NightLinker.Link> kept = NightLinker.mutuallyBest(links, gates);
        assertEquals(1, kept.size());
        assertEquals("night2/r#T1", kept.getFirst().b().key());
    }

    /**
     * A faint mover's saved sub-stacks stand for it only when all three are clear and on its fitted path: one with a
     * signal-to-noise below 5, one more than 1 FWHM off the path (here 4 px for a FWHM of 3), or fewer than three,
     * and the linker uses the fitted path instead.
     */
    @Test public void subStacksStandForAFaintMoverOnlyWhenAllAreClear() {
        var motion = new ReportedObjects.Motion(100, 200, 0L, 0.5, -0.25);
        var mover = new ReportedObjects.ReportedObject("FM1", ReportedObjects.FAINT_MOVER, ReportedObjects.NO_KNOWN_MATCH, List.of(), null,
                List.of(), null, null, motion);
        assertTrue(NightLinker.clearSubStacks(night(mover, stacks(motion, 0, 8)), mover));
        assertTrue(NightLinker.clearSubStacks(night(mover, stacks(motion, 2.5, 8)), mover));
        assertFalse(NightLinker.clearSubStacks(night(mover, stacks(motion, 4, 8)), mover));
        assertFalse(NightLinker.clearSubStacks(night(mover, stacks(motion, 0, 4.5)), mover));
        var two = stacks(motion, 0, 8);
        two.subStacks = two.subStacks.subList(0, 2);
        assertFalse(NightLinker.clearSubStacks(night(mover, two), mover));
        assertFalse(NightLinker.clearSubStacks(night(mover, null), mover));
    }

    /** Three sub-stacks along the motion, 30 minutes apart, the last moved {@code offset} px across it, with the given signal-to-noise. */
    private static SavedMeasurements.Entry stacks(ReportedObjects.Motion motion, double offset, double snr) {
        var entry = new SavedMeasurements.Entry();
        entry.id = "FM1";
        entry.subStacks = new java.util.ArrayList<>();
        for (int k = 0; k < 3; k++) {
            long t = k * 1_800_000L;
            double x = motion.x() + motion.vxPerMinute() * t / 60000.0, y = motion.y() + motion.vyPerMinute() * t / 60000.0 + (k == 2 ? offset : 0);
            var m = new io.github.ppissias.jtransient.core.SubStackAstrometry.Measurement(k * 10, k * 10 + 9, 10, t, 600_000, x, y, snr, null);
            var o = new MpcObservation(k * 10 + 5, t, 600_000, x, y, 10, 0, 0.1, 0.1, "Gaia3", "K");
            entry.subStacks.add(SavedMeasurements.SavedSubStack.from(m, o));
        }
        return entry;
    }

    private static NightLinks.Night night(ReportedObjects.ReportedObject mover, SavedMeasurements.Entry entry) {
        var report = new ReportedObjects.Report(new java.io.File("r"), List.of(), List.of(mover), 3.0);
        return new NightLinks.Night(report, new AstrometricReduction.Result(null, "none"), null,
                entry == null ? java.util.Map.of() : java.util.Map.of("FM1", entry));
    }

    /** Links that share an object join into one group spanning their nights, in time order. */
    @Test public void linksSharingAnObjectFormOneGroup() {
        var a = candidate("night1", "T1", 10, 0, 0);
        var b = candidate("night2", "T5", 9.5, 0, 86_400_000);
        var c = candidate("night3", "FM2", 9.0, 0, 2 * 86_400_000L);
        var x = candidate("night1", "T9", 20, 0, 0);
        var y = candidate("night2", "T8", 19.5, 0, 86_400_000);
        var groups = NightLinker.groups(List.of(link(b, c, 0.1, 0.1), link(a, b, 0.1, 0.1), link(x, y, 0.1, 0.1)));
        assertEquals(2, groups.size());
        assertEquals(List.of("night1/r#T1", "night2/r#T5", "night3/r#FM2"), groups.getFirst().stream().map(NightLinker.Candidate::key).toList());
    }

    /**
     * Three mutually-best links A/T1–B/T1, B/T1–C/T1 and A/T2–C/T1 form a conflicting component containing two
     * competing detections from report A/r: they are never merged into one consistent group and are surfaced as an
     * explicit conflict with their pairwise evidence.
     */
    @Test public void conflictingSameReportLinksAreNotMergedIntoOneGroup() {
        var a1 = candidate("nightA", "T1", 10.0, 0.0, 0L);
        var a2 = candidate("nightA", "T2", 10.01, 0.0, 0L);
        var b1 = candidate("nightB", "T1", 9.5, 0.0, 86_400_000L);
        var c1 = candidate("nightC", "T1", 9.0, 0.0, 2 * 86_400_000L);
        var l1 = link(a1, b1, 0.10, 0.10);
        var l2 = link(b1, c1, 0.12, 0.12);
        var l3 = link(a2, c1, 0.15, 0.14);
        var gates = NightLinker.Gates.defaults();
        List<NightLinker.Link> accepted = NightLinker.mutuallyBest(List.of(l1, l2, l3), gates);
        assertEquals("all three pairwise links are mutually best per report pair", 3, accepted.size());

        assertTrue("groups() must not merge competing candidates from nightA/r", NightLinker.groups(accepted).isEmpty());
        NightLinker.Grouping grouping = NightLinker.group(accepted, gates);
        assertTrue(grouping.groups().isEmpty());
        assertEquals(1, grouping.conflicts().size());
        NightLinker.Conflict conflict = grouping.conflicts().getFirst();
        assertEquals(List.of("nightA/r"), conflict.conflictingReports());
        assertEquals(4, conflict.members().size());
        assertEquals(3, conflict.links().size());
        assertTrue(conflict.reason(), conflict.reason().contains("nightA/r"));
    }

    /** The control mirrors only the chosen session's objects about their mean position, keeping each object's motion. */
    @Test public void controlMirrorsOneSessionAboutItsMeanPosition() {
        var a = candidate("night1", "T1", 10, 1, 0);
        var b = candidate("night2", "T1", 9.6, 1.1, 86_400_000);
        var c = candidate("night2", "T2", 9.4, 0.9, 86_400_000);
        var moved = NightLinker.mirrored(List.of(a, b, c), "night2");
        assertEquals(a, moved.get(0));
        MpcObservation mb = moved.get(1).observations().get(1), mc = moved.get(2).observations().get(1);
        assertEquals(9.4 - 0.005, mb.raDegrees(), 1e-9);   // mirrored about the mean RA 9.5 (of the middle observations)
        assertEquals(0.9, mb.decDegrees(), 1e-9);
        assertEquals(9.6 - 0.005, mc.raDegrees(), 1e-9);
        assertTrue(moved.get(1).observations().get(0).raDegrees() - mb.raDegrees() > 0.004);  // motion kept
    }

    /** A session across RA 0°/360° is mirrored about its own mean, not about the opposite side of the sky. */
    @Test public void controlMirrorsAFieldAcrossRaZero() {
        var b = candidate("night2", "T1", 359.9, 1, 86_400_000);
        var c = candidate("night2", "T2", 0.3, 1, 86_400_000);
        var moved = NightLinker.mirrored(List.of(b, c), "night2");
        double rb = moved.get(0).observations().get(1).raDegrees(), rc = moved.get(1).observations().get(1).raDegrees();
        assertEquals(0.3 - 0.005, rb, 1e-9);                       // mirrored about RA 0.1
        assertEquals(359.9 - 0.005, rc, 1e-9);
        assertTrue(moved.get(0).observations().get(0).raDegrees() >= 0 && moved.get(0).observations().get(0).raDegrees() < 360);
    }

    /** Three observations over two hours of an object moving west at {@code rate} arcsec/h (east when {@code reverse}). */
    private static NightLinker.Candidate mover(String session, String id, double rate, boolean reverse, long start, double ra0) {
        List<MpcObservation> obs = new java.util.ArrayList<>();
        for (int k = 0; k < 3; k++) {
            long t = start + k * 3_600_000L;
            double hours = (t - 0) / 3.6e6;
            double ra = ra0 + (reverse ? 1 : -1) * rate * hours / 3600;
            obs.add(new MpcObservation(k + 1, t, 120_000, 0, 0, ra, 0, 0.05, 0.05, "Gaia3", null));
        }
        return new NightLinker.Candidate(session, "r", id, "faint mover", "check", List.of(), 10.0, obs, true, null, null);
    }

    /**
     * Slow movers are gated on their straight-line motion: one at 3"/h continuing its motion links two nights later,
     * one at 0.5"/h never links (it cannot be told from a fixed residual), and one at 3"/h coming back does not.
     */
    @Test public void slowMoversNeedMotionAndDirection() {
        var gates = NightLinker.Gates.defaults();
        long day2 = 2 * 86_400_000L;
        var first = mover("night1", "FM1", 3, false, 0, 10);
        var later = mover("night2", "FM2", 3, false, day2, 10);
        assertEquals(1, NightLinker.link(List.of(first, later), gates).size());
        var slow = mover("night1", "FM3", 0.5, false, 0, 10);
        var slowLater = mover("night2", "FM4", 0.5, false, day2, 10);
        assertTrue(NightLinker.link(List.of(slow, slowLater), gates).isEmpty());
        var back = mover("night2", "FM5", 3, true, day2, 10 - 2 * 3 * 48 / 3600.0);
        assertTrue(NightLinker.link(List.of(first, back), gates).isEmpty());
    }
}
