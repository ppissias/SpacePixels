package eu.startales.spacepixels.mpc;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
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
