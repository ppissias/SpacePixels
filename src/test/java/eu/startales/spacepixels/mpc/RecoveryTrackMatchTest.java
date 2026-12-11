package eu.startales.spacepixels.mpc;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Distances in standard deviations of the 3σ ellipse, and the order in which candidate tracks are offered. */
public class RecoveryTrackMatchTest {
    private static final RecoveryEphemeris.Direction CENTRE = new RecoveryEphemeris.Direction(180.0, 0.0);

    /** The ellipse's edge is 3σ along either axis; its centre is 0σ; inside is below 3σ. */
    @Test public void sigmaIsThreeOnTheEllipse() {
        var ellipse = new RecoveryEphemeris.UncertaintyEllipse(6, 2, 90, 20);   // long axis east-west, in arcminutes
        assertEquals(0, ellipse.sigma(CENTRE, CENTRE), 1e-9);
        assertEquals(3, ellipse.sigma(CENTRE, new RecoveryEphemeris.Direction(180.1, 0.0)), 1e-6);   // 6′ east
        assertEquals(3, ellipse.sigma(CENTRE, new RecoveryEphemeris.Direction(180.0, 2.0 / 60)), 1e-6);  // 2′ north
        assertEquals(1.5, ellipse.sigma(CENTRE, new RecoveryEphemeris.Direction(180.05, 0.0)), 1e-6);
        assertNull(ellipse.sigma(CENTRE, null));
    }

    /** Agreeing tracks come first, closest in σ first; a closer track that disagrees comes after them. */
    @Test public void rankingPrefersAgreementThenSigma() {
        var far = new RecoveryTrackMatch(400, true, 3, 3, 0.05, 5.0, true, 2.5);
        var near = new RecoveryTrackMatch(500, true, 3, 3, 0.05, 5.0, true, 0.8);
        var wrongMotion = new RecoveryTrackMatch(10, true, 3, 3, 1.0, 80.0, false, 0.1);
        var noEllipse = new RecoveryTrackMatch(2, false, 0, 0, 0.05, 5.0, true, null);
        List<RecoveryTrackMatch> list = new ArrayList<>(List.of(wrongMotion, far, noEllipse, near));
        list.sort(RecoveryTrackMatch.RANKING);
        assertEquals(List.of(near, far, noEllipse, wrongMotion), list);
        assertEquals("0.8σ", near.sigmaText());
        assertEquals("", noEllipse.sigmaText());
    }
}
