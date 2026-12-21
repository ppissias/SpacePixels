package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.mpc.MpcObservation;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * The {@code evidence} command's helpers: paragraphs of an --about file, frames spread over a night, and a night's motion.
 */
public class EvidenceStepsTest {
    @Test
    public void aboutFilesSplitIntoParagraphsAtBlankLines() {
        assertEquals(List.of("First line joined.", "Second paragraph."),
                EvidenceSteps.paragraphs("First line\r\njoined.\r\n\r\n  \nSecond paragraph.\n"));
    }

    @Test
    public void framesAreSpreadFromTheFirstToTheLast() {
        List<Integer> frames = java.util.stream.IntStream.range(0, 115).boxed().toList();
        List<Integer> chosen = EvidenceSteps.spread(frames, 40);
        assertEquals(40, chosen.size());
        assertEquals(0, (int) chosen.getFirst());
        assertEquals(114, (int) chosen.getLast());
        assertEquals("a short visit is kept whole", List.of(1, 2, 3), EvidenceSteps.spread(List.of(1, 2, 3), 40));
    }

    @Test
    public void aNightsMotionIsItsRateAndPositionAngle() {
        // 36″ east in one hour at the equator.
        MpcObservation a = new MpcObservation(1, 0, 60_000, 0, 0, 10.0, 0.0, 0.1, 0.1, "Gaia3", "");
        MpcObservation b = new MpcObservation(2, 3_600_000, 60_000, 0, 0, 10.01, 0.0, 0.1, 0.1, "Gaia3", "");
        assertEquals("36.0″/h at 90°", EvidenceSteps.motion(List.of(a, b)));
        assertNull(EvidenceSteps.motion(List.of(a)));
    }

    /**
     * Two single-frame visits on the same observing night (e.g. g and r 89 s apart) pass MPC export together when both
     * are confirmed and known-object checked from the same site, but stay blocked when unchecked, unconfirmed or on
     * separate nights.
     */
    @Test
    public void sameNightSplitFilterVisitsCombineForExportEligibility() {
        var site = new eu.startales.spacepixels.fits.ObservingSite(-30.16966, -70.80653, 2200.0, "W84");
        var pG = place("2022-10-02_g", "2022-10-02T03:08:17.324Z", 5.6, site);
        var pR = place("2022-10-02_r", "2022-10-02T03:09:46.408Z", 10.7, site);
        var vG = visit("2022-10-02_g", true, eu.startales.spacepixels.mpc.TargetedSearch.FOUND);
        var vR = visit("2022-10-02_r", true, eu.startales.spacepixels.mpc.TargetedSearch.FOUND);
        var byKey = java.util.Map.of(vG.key(), vG, vR.key(), vR);
        var bySession = java.util.Map.of(vG.session, vG, vR.session, vR);

        var counts = StampSteps.sameNightClearCounts(List.of(pG, pR), byKey, bySession, site);
        assertEquals(Integer.valueOf(2), counts.get(pG));
        assertEquals(Integer.valueOf(2), counts.get(pR));
        assertNull(vG.exportBlock(1, counts.get(pG)));
        assertNull(vR.exportBlock(1, counts.get(pR)));

        // If one visit is unchecked, neither reaches 2 confirmed checked positions on that night.
        vG.knownObjectsChecked = false;
        var uncheckedCounts = StampSteps.sameNightClearCounts(List.of(pG, pR), byKey, bySession, site);
        assertNull(uncheckedCounts.get(pG));
        assertEquals(Integer.valueOf(1), uncheckedCounts.get(pR));
        org.junit.Assert.assertNotNull(vR.exportBlock(1, uncheckedCounts.get(pR)));
        String unchecked = vG.exportBlock(1, 0);
        org.junit.Assert.assertTrue(unchecked, unchecked.contains("not been checked against the known objects"));

        // Two confirmed 1-frame visits on different nights (> 8 h apart) stay blocked.
        vG.knownObjectsChecked = true;
        var pNextNight = place("2022-10-02_r", "2022-10-03T03:09:46.408Z", 10.7, site);
        var splitNightCounts = StampSteps.sameNightClearCounts(List.of(pG, pNextNight), byKey, bySession, site);
        assertEquals(Integer.valueOf(1), splitNightCounts.get(pG));
        assertEquals(Integer.valueOf(1), splitNightCounts.get(pNextNight));
        org.junit.Assert.assertNotNull(vG.exportBlock(1, splitNightCounts.get(pG)));
    }

    private static LinkedObjects.Place place(String session, String isoTime, double snr,
                                             eu.startales.spacepixels.fits.ObservingSite site) {
        var p = new LinkedObjects.Place();
        p.source = LinkedObjects.CLICKED;
        p.from = "test";
        p.session = session;
        p.frame = "frame_000001.fit";
        p.centroid = true;
        p.snr = snr;
        p.time = isoTime;
        p.exposureMillis = 60_000L;
        p.raDegrees = 349.546;
        p.decDegrees = -3.164;
        p.uncertaintyArcsec = 0.1;
        p.latitudeDegrees = site.latitudeDeg();
        p.longitudeDegrees = site.longitudeDeg();
        p.altitudeMeters = site.altitudeMeters();
        p.astCat = "Gaia3";
        return p;
    }

    private static LinkedObjects.Visit visit(String session, boolean knownChecked, String verdict) {
        var v = new LinkedObjects.Visit();
        v.session = session;
        v.source = LinkedObjects.CLICKED;
        v.from = "test";
        v.verdict = verdict;
        v.clearSubStacks = 1;
        v.knownObjectsChecked = knownChecked;
        return v;
    }
}
