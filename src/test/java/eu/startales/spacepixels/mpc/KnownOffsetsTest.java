package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Checks the known-asteroid offsets: matching the prediction, the offset on the sky, the statistics and the outliers. */
public class KnownOffsetsTest {
    private static final long T0 = 1_730_000_000_000L;
    private static final double DEC = 60;

    /** The body is found by JPL's exact name, else by a shared designation; an object with no single name has none. */
    @Test
    public void findsThePredictedBodyByNameOrDesignation() {
        var predictions = new SolarSystemObjects();
        var numbered = body("636966 (2015 BX26)", null);
        var other = body("(2023 FY30)", null);
        predictions.bodies.addAll(List.of(other, numbered));
        assertSame(numbered, KnownOffsets.body(predictions, List.of("636966 (2015 BX26)")));
        assertSame(other, KnownOffsets.body(predictions, List.of("2023 FY30")));
        assertNull(KnownOffsets.body(predictions, List.of("(2014 PR54)")));
        assertNull(KnownOffsets.body(predictions, List.of("636966 (2015 BX26)", "(2023 FY30)")));
    }

    /**
     * The offset is observed minus predicted at the observation's time, RA scaled by cos(Dec), across RA 0°; an
     * observation outside the predicted span is left out.
     */
    @Test
    public void measuresTheOffsetOnTheSkyAtTheObservationsTime() {
        var body = body("(2023 FY30)", null);
        // The prediction moves 0.01° in RA per hour from RA 359.99°: an hour later it is at 0°.
        for (int h = -1; h <= 3; h++) body.samples.add(sample(T0 + h * 3_600_000L, 359.99 + 0.01 * h, DEC, null));
        double cos = Math.cos(Math.toRadians(DEC));
        var observations = List.of(
                observation(T0 + 1_800_000L, 359.995 + 0.3 / 3600 / cos, DEC - 0.1 / 3600),
                observation(T0 + 3_600_000L, 0.3 / 3600 / cos, DEC - 0.1 / 3600),
                observation(T0 + 30 * 3_600_000L, 1, DEC));
        var offsets = KnownOffsets.offsets("T1", body, observations, false);
        assertEquals(2, offsets.size());
        for (var o : offsets) {
            assertEquals(0.3, o.raArcsec(), 1e-6);
            assertEquals(-0.1, o.decArcsec(), 1e-6);
            assertEquals(0.2, o.sigmaArcsec(), 1e-12);
            assertTrue(o.predictionGood());
        }
        assertEquals(Math.hypot(0.3, 0.1), offsets.getFirst().total(), 1e-6);
    }

    /**
     * The statistics: mean and RMS on each axis over the offsets with a good prediction; a position far from the
     * others is an outlier and is left out of the clean statistics; an uncertain prediction counts in none of them.
     */
    @Test
    public void summarizesTheOffsetsAndFindsTheOutliers() {
        var offsets = new ArrayList<KnownOffsets.Offset>();
        double[] ra = {0.10, 0.12, 0.08, 0.11, 0.09, 0.10, 2.5};
        double[] dec = {-0.05, -0.04, -0.06, -0.05, -0.03, -0.07, -0.05};
        for (int i = 0; i < ra.length; i++) offsets.add(offset(ra[i], dec[i], 0.2));
        offsets.add(offset(5, 5, 3.0));
        var s = KnownOffsets.summarize(offsets);
        assertEquals(7, s.count());
        assertEquals(1, s.outliers().size());
        assertEquals(2.5, s.outliers().getFirst().raArcsec(), 0);
        assertEquals((0.10 + 0.12 + 0.08 + 0.11 + 0.09 + 0.10 + 2.5) / 7, s.meanRaArcsec(), 1e-12);
        assertEquals(0.10, s.cleanMeanRaArcsec(), 1e-12);
        assertEquals(-0.05, s.cleanMeanDecArcsec(), 1e-12);
        double rms = Math.sqrt((0.01 + 0.0144 + 0.0064 + 0.0121 + 0.0081 + 0.01) / 6);
        assertEquals(rms, s.cleanRmsRaArcsec(), 1e-12);
        assertFalse(offsets.getLast().predictionGood());

        var tight = KnownOffsets.summarize(List.of(offset(0.1, 0, 0.2), offset(0.1, 0, 0.2), offset(0.3, 0, 0.2)));
        assertTrue("within the seeing floor, not an outlier", tight.outliers().isEmpty());
        assertEquals(0, KnownOffsets.summarize(List.of(offset(1, 1, 2.0))).count());
        assertTrue(Double.isNaN(KnownOffsets.summarize(List.of()).meanRaArcsec()));
    }

    /** A track's straight-line motion is fitted to its positions against the frames' mid-exposure times. */
    @Test
    public void fitsATracksMotionForSubStacks() {
        var frames = new ArrayList<ReportedObjects.Frame>();
        var positions = new ArrayList<ReportedObjects.Position>();
        for (int i = 0; i < 5; i++) {
            frames.add(new ReportedObjects.Frame("f" + i, 100, 100, T0 + i * 120_000L, 60_000L));
            positions.add(new ReportedObjects.Position(i + 1, 10 + 1.5 * 2 * i, 20 - 0.5 * 2 * i, 3.0, 20.0));
        }
        var track = new ReportedObjects.ReportedObject("T1", "track", ReportedObjects.KNOWN, List.of("(2023 FY30)"), null,
                positions, 10.0, 90.0, null);
        var report = new ReportedObjects.Report(new File("r"), frames, List.of(track), 3.0);
        var moving = KnownOffsets.withFittedMotion(report, track);
        assertNotNull(moving.motion());
        assertEquals(1.5, moving.motion().vxPerMinute(), 1e-9);
        assertEquals(-0.5, moving.motion().vyPerMinute(), 1e-9);
        assertEquals(T0 + 30_000L, moving.motion().referenceMillis());
        assertEquals(10, moving.motion().x(), 1e-9);
        assertEquals(20, moving.motion().y(), 1e-9);
        assertEquals(track.positions(), moving.positions());
        var single = new ReportedObjects.ReportedObject("T2", "track", ReportedObjects.KNOWN, List.of(), null,
                List.of(positions.getFirst()), null, null, null);
        assertNull(KnownOffsets.withFittedMotion(report, single));
    }

    private static KnownOffsets.Offset offset(double ra, double dec, double sigma3) {
        return new KnownOffsets.Offset("T1", "(2023 FY30)", false, T0, ra, dec, 0.1, sigma3);
    }

    private static MpcObservation observation(long time, double ra, double dec) {
        return new MpcObservation(1, time, 60_000L, 10, 10, ra, dec, 0.2, 0.2, "Gaia3", "");
    }

    private static SolarSystemObjects.Body body(String name, String orbit) {
        var body = new SolarSystemObjects.Body();
        body.name = name;
        body.orbitSolution = orbit;
        return body;
    }

    private static SolarSystemObjects.Sample sample(long time, double ra, double dec, Double sigma3) {
        var sample = new SolarSystemObjects.Sample();
        sample.timeMillis = time;
        sample.ra = ra;
        sample.dec = dec;
        sample.raSigmaArcsec = sigma3;
        sample.decSigmaArcsec = sigma3;
        return sample;
    }
}
