package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import io.github.ppissias.jtransient.core.PixelEncoding;
import io.github.ppissias.jtransient.photometry.MovingObjectPhotometry;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Gaia G magnitudes of MPC observations: frames, calibration with a colour term, stacks and outliers. */
public class GaiaMagnitudesTest {
    private static final int FRAMES = 10;
    private static final long START = Instant.parse("2024-11-01T00:00:00Z").toEpochMilli();
    private static final long STEP = 120_000, EXPOSURE = 60_000;
    /** The colour term put into the synthetic catalogue: G = instrumental + ZP + C (BP−RP − solar). */
    private static final double C = 0.1;
    /** Peak of the moving object; at the Sun's colour its G is 15 − 2.5 log10(peak / 1000). */
    private static final double OBJECT_PEAK = 1500;

    /** Single frames and a stack of three get the object's G, and the colour term is found. */
    @Test
    public void measuresSingleFramesAndStacksAgainstTheGaiaStars() throws Exception {
        WcsCoordinateTransformer wcs = LightCurveTest.wcs();
        List<double[]> stars = stars();
        short[][][] frames = new short[FRAMES][][];
        for (int k = 0; k < FRAMES; k++) frames[k] = frame(stars, objectAt(k), k + 1);
        var session = new GaiaMagnitudes.Session(files(), wcs, catalogue(wcs, stars), SkyCatalogue.GAIA_EPOCH_MILLIS,
                index -> frames[index], 3.0);
        List<MpcObservation> observations = new ArrayList<>();
        for (int k : new int[]{0, 5, 9}) observations.add(single(k));
        // A stack of frames 2 to 4 (zero-based 1 to 3): their mean midpoint and total exposure, noted K.
        double[] middle = objectAt(2);
        observations.add(new MpcObservation(3, midpoint(2), 3 * EXPOSURE, middle[0], middle[1], 0, 0, 0.1, 0.1, "Gaia3", "K"));
        var result = GaiaMagnitudes.measure(session, observations, null, () -> false);
        double expected = 15 - 2.5 * Math.log10(OBJECT_PEAK / 1000);
        assertEquals(result.notes().toString(), 4, result.magnitudes().size());
        for (var magnitude : result.magnitudes().values()) {
            assertEquals(expected, magnitude.mag(), 0.03);
            assertTrue("the uncertainty has its floor", magnitude.rms() >= GaiaMagnitudes.SYSTEMATIC_MAG);
        }
        assertEquals("the stack used its three frames", 3, result.magnitudes().get(observations.get(3)).frames());
        assertEquals(C, result.colourTerm(), 0.03);
        assertEquals(stars.size(), result.comparisonStars());
    }

    /** Without enough usable Gaia stars there are no magnitudes, and the result says why. */
    @Test
    public void tooFewStarsGiveNoMagnitudes() throws Exception {
        WcsCoordinateTransformer wcs = LightCurveTest.wcs();
        List<double[]> stars = stars().subList(0, 3);
        short[][][] frames = new short[FRAMES][][];
        for (int k = 0; k < FRAMES; k++) frames[k] = frame(stars, objectAt(k), k + 1);
        var session = new GaiaMagnitudes.Session(files(), wcs, catalogue(wcs, stars), SkyCatalogue.GAIA_EPOCH_MILLIS,
                index -> frames[index], 3.0);
        var result = GaiaMagnitudes.measure(session, List.of(single(0), single(9)), null, () -> false);
        assertTrue(result.magnitudes().isEmpty());
        assertTrue(result.notes().toString(), result.notes().getFirst().contains("usable Gaia comparison stars"));
    }

    /** A stack's frames are the run as long as its exposure around its midpoint; a single frame needs its own time. */
    @Test
    public void findsTheFramesOfAnObservation() {
        long[] midpoints = new long[FRAMES], exposures = new long[FRAMES];
        for (int k = 0; k < FRAMES; k++) { midpoints[k] = midpoint(k); exposures[k] = EXPOSURE; }
        assertArrayEquals(new int[]{4}, GaiaMagnitudes.framesOf(single(4), midpoints, exposures));
        var late = new MpcObservation(5, midpoint(4) + 30_000, EXPOSURE, 0, 0, 0, 0, 0.1, 0.1, "Gaia3", "");
        assertNull("a single frame 30 s off its time is not that frame", GaiaMagnitudes.framesOf(late, midpoints, exposures));
        var stack = new MpcObservation(7, (midpoint(5) + midpoint(6) + midpoint(7) + midpoint(8)) / 4, 4 * EXPOSURE, 0, 0, 0, 0,
                0.1, 0.1, "Gaia3", "K");
        assertArrayEquals(new int[]{5, 6, 7, 8}, GaiaMagnitudes.framesOf(stack, midpoints, exposures));
    }

    /** A cosmic ray on one frame of a stack is left out, and the stack keeps the others' magnitude. */
    @Test
    public void leavesAnOutlyingFrameOutOfAStack() {
        Map<Integer, MovingObjectPhotometry.Measurement> object = new HashMap<>();
        Map<Integer, Double> zp = new HashMap<>(), zpError = new HashMap<>();
        double[] fluxes = {10, 11, 9, 10.5, 180, 9.5};
        for (int k = 0; k < fluxes.length; k++) {
            object.put(k, new MovingObjectPhotometry.Measurement(fluxes[k], 1.0, 0, 4.5, 0, 0.5));
            zp.put(k, 25.0);
            zpError.put(k, 0.01);
        }
        var magnitude = GaiaMagnitudes.magnitude(new int[]{0, 1, 2, 3, 4, 5}, object, new GaiaMagnitudes.Calibration(zp, zpError, 0), 20);
        assertEquals(5, magnitude.frames());
        assertEquals(25 - 2.5 * Math.log10(10), magnitude.mag(), 0.02);
    }

    /** Comparison stars {x, y, peak, BP−RP} on a grid clear of the object's path along y = 200. */
    private static List<double[]> stars() {
        List<double[]> stars = new ArrayList<>();
        double[] rows = {60, 120, 290, 350};
        double[] peaks = {600, 1500, 4000, 9000, 15000};
        int n = 0;
        for (double y : rows) {
            for (int i = 0; i < 5; i++) {
                stars.add(new double[]{50 + 75 * i, y, peaks[(i + n) % peaks.length], 0.3 + 0.12 * ((i * 3 + n) % 12)});
            }
            n++;
        }
        return stars;
    }

    /** The object's position on frame {@code k} (zero-based): 3 pixels per minute along x. */
    private static double[] objectAt(int k) {
        double minutes = (midpoint(k) - midpoint(0)) / 60000.0;
        return new double[]{150 + 3 * minutes, 200};
    }

    private static long midpoint(int k) {
        return START + k * STEP + EXPOSURE / 2;
    }

    private static MpcObservation single(int k) {
        double[] p = objectAt(k);
        return new MpcObservation(k + 1, midpoint(k), EXPOSURE, p[0], p[1], 0, 0, 0.1, 0.1, "Gaia3", "");
    }

    private static FitsFileInformation[] files() {
        FitsFileInformation[] files = new FitsFileInformation[FRAMES];
        for (int k = 0; k < FRAMES; k++) {
            String time = Instant.ofEpochMilli(START + k * STEP).toString().replace("Z", "");
            files[k] = new FitsFileInformation("f" + k + ".fit", "f" + k + ".fit", true, 400, 400,
                    Map.of("DATE-OBS", time, "EXPTIME", Long.toString(EXPOSURE / 1000)));
        }
        return files;
    }

    /** A frame of sky 1000 and noise 10 with the stars and the object, Gaussian with FWHM 3. */
    private static short[][] frame(List<double[]> stars, double[] object, long seed) {
        Random random = new Random(seed);
        double sigma = 3 / 2.3548;
        short[][] pixels = new short[400][400];
        for (int j = 0; j < 400; j++) for (int i = 0; i < 400; i++) {
            double value = 1000 + 10 * random.nextGaussian();
            for (double[] s : stars) value += gaussian(i - s[0], j - s[1], s[2], sigma);
            value += gaussian(i - object[0], j - object[1], OBJECT_PEAK, sigma);
            pixels[j][i] = PixelEncoding.fromShiftedPositiveInt((int) Math.round(Math.min(50_000, value)));
        }
        return pixels;
    }

    private static double gaussian(double dx, double dy, double peak, double sigma) {
        double r2 = dx * dx + dy * dy;
        return r2 < 150 ? peak * Math.exp(-r2 / (2 * sigma * sigma)) : 0;
    }

    /** Catalogue stars at the stars' positions, their G following their peak and the colour term. */
    private static List<SkyCatalogue.Star> catalogue(WcsCoordinateTransformer wcs, List<double[]> stars) {
        var list = new ArrayList<SkyCatalogue.Star>();
        int id = 1;
        for (double[] p : stars) {
            var star = new SkyCatalogue.Star();
            var sky = wcs.pixelToSky(p[0], p[1]);
            star.sourceId = Integer.toString(id++);
            star.ra = sky.getRaDegrees();
            star.dec = sky.getDecDegrees();
            star.bpRp = p[3];
            star.g = 15 - 2.5 * Math.log10(p[2] / 1000) + C * (p[3] - GaiaMagnitudes.SOLAR_BP_RP);
            list.add(star);
        }
        return list;
    }
}
