package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import io.github.ppissias.jtransient.core.SubStackAstrometry;
import io.github.ppissias.jtransient.model.DetectedObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies F51 astrometric reduction provenance and MPC ADES DR3-only enforcement: DR4 reductions tag observations
 * with DR4 provenance, remain usable for orbit fitting (writing UNK to Find_Orb), are refused by ADES submission
 * checks until MPC defines a DR4 code, and saved sub-stack provenance survives session release switches.
 */
public class GaiaReleaseMpcTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final double SCALE_ARCSEC = 1.5;
    private static final WcsCoordinateTransformer WCS = WcsCoordinateTransformer.fromHeader(header());
    private static final FitsFileInformation[] FILES = {
            new FitsFileInformation("a.fit", "a.fit", true, 2000, 1600, Map.of("DATE-OBS", "2026-08-24T05:12:22", "EXPTIME", "120")),
            new FitsFileInformation("b.fit", "b.fit", true, 2000, 1600, Map.of("DATE-OBS", "2026-08-24T05:15:00", "EXPTIME", "120"))};
    private static final AdesPsv.Context CONTEXT = new AdesPsv.Context("W84", "P. Smith", List.of("A. Observer"),
            List.of("P. Smith"), "Reflector", 4.0, "CCD", "CCD", "");

    /** DR4 plate corrections reduce positions with GaiaDR4 provenance, block MPC ADES submission, and emit UNK for Find_Orb. */
    @Test
    public void dr4ReductionRecordsProvenanceBlocksMpcAdesAndAllowsOrbitExport() {
        PlateSolutionCorrection dr4 = correction(GaiaRelease.DR4, "2026-12-08T10:00:00Z");
        var res = AstrometricReduction.create(WCS, dr4, FILES);
        assertNotNull(res.reduction());
        assertEquals(GaiaRelease.DR4, res.reduction().release());
        assertFalse(res.reduction().isMpcAdesAccepted());

        var obs = res.reduction().reduce(List.of(detection(0, 1000, 800), detection(1, 1010, 805)));
        assertEquals(2, obs.size());
        assertEquals(AstrometricReduction.GAIA_DR4, obs.get(0).astCat());

        var tracklet = new AdesPsv.Tracklet(null, null, "S082401", obs);
        List<String> problems = AdesPsv.problems(CONTEXT, List.of(tracklet));
        assertFalse("MPC ADES must refuse DR4 observations", problems.isEmpty());
        assertTrue(problems.toString(), problems.stream().anyMatch(p -> p.contains("GaiaDR4") && p.contains("Gaia3")));

        // Find_Orb observation export writes UNK instead of an unaccepted astCat token so orbit fits still run.
        String findOrbText = AdesPsv.writeObservations(CONTEXT, List.of(tracklet));
        assertTrue(findOrbText, findOrbText.contains("|UNK     |"));
        assertFalse(findOrbText, findOrbText.contains("GaiaDR4"));
    }

    /** Saved sub-stack measurements preserve their original DR3 astCat and correction provenance even after reload. */
    @Test
    public void savedSubStacksPreserveReductionCatalogueAndTimestampProvenance() throws Exception {
        File reportDir = folder.newFolder("report");
        PlateSolutionCorrection dr3 = correction(GaiaRelease.DR3, "2026-12-08T09:00:00Z");
        var red = AstrometricReduction.create(WCS, dr3, FILES).reduction();
        assertTrue(red.isMpcAdesAccepted());

        long mid = Instant.parse("2026-08-24T05:13:22Z").toEpochMilli();
        MpcObservation o1 = red.observeStack(0, mid, 120_000, 1000, 800, 3.0, 25.0);
        MpcObservation o2 = red.observeStack(1, mid + 158_000, 120_000, 1010, 805, 3.0, 25.0);
        var s1 = new SubStackAstrometry.Measurement(0, 0, 1, o1.midpointMillis(), o1.exposureMillis(), 1000, 800, 25.0, null);
        var s2 = new SubStackAstrometry.Measurement(1, 1, 1, o2.midpointMillis(), o2.exposureMillis(), 1010, 805, 25.0, null);
        assertTrue(SavedMeasurements.saveSubStacks(reportDir, "FM1", List.of(s1, s2), List.of(o1, o2),
                red.release().code(), red.fittedAtUtc()));

        var loaded = SavedMeasurements.load(reportDir).get("FM1");
        assertNotNull(loaded);
        assertEquals("DR3", loaded.astrometryRelease);
        assertEquals("2026-12-08T09:00:00Z", loaded.plateCorrectionFittedAtUtc);
        var restored = loaded.restoredSubStackObservations();
        assertEquals(2, restored.size());
        assertEquals("Gaia3", restored.get(0).astCat());
        assertEquals(List.of(), AdesPsv.problems(CONTEXT, List.of(new AdesPsv.Tracklet(null, null, "S082401", restored))));
    }

    private static DetectedObject detection(int frame, double x, double y) {
        var point = new DetectedObject(x, y, 1000, 9);
        point.sourceFrameIndex = frame;
        point.fwhm = 3;
        point.integratedSigma = 30;
        return point;
    }

    private static PlateSolutionCorrection correction(GaiaRelease release, String fittedAtUtc) {
        var c = new PlateSolutionCorrection();
        c.solutionKey = WCS.solutionKey();
        c.fittedAtUtc = fittedAtUtc;
        c.width = 2000;
        c.height = 1600;
        c.beforeMedianPx = 0.2;
        c.afterMedianPx = 0.2;
        c.setGaiaRelease(release);
        return c;
    }

    private static Map<String, String> header() {
        Map<String, String> header = new LinkedHashMap<>();
        header.put("CTYPE1", "RA---TAN");
        header.put("CTYPE2", "DEC--TAN");
        header.put("CRPIX1", "1000.5");
        header.put("CRPIX2", "800.5");
        header.put("CRVAL1", "357.2");
        header.put("CRVAL2", "-1.8");
        header.put("CD1_1", Double.toString(-SCALE_ARCSEC / 3600));
        header.put("CD1_2", "0");
        header.put("CD2_1", "0");
        header.put("CD2_2", Double.toString(SCALE_ARCSEC / 3600));
        return header;
    }
}
