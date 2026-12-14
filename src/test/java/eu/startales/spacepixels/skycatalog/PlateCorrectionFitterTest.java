package eu.startales.spacepixels.skycatalog;

import io.github.ppissias.jtransient.model.DetectedObject;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Synthetic frames: Gaia-like stars, "detected" where a known distortion and a per-frame shift put them, with
 * centroid noise. The fit must find the distortion and bring the stars back within the noise.
 */
public class PlateCorrectionFitterTest {

    private static final int WIDTH = 3000;
    private static final int HEIGHT = 2000;

    @Test
    public void recoversADistortionAndPerFrameShifts() throws IOException {
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(header());
        Random random = new Random(7);
        List<SkyCatalogue.Star> stars = stars(header, random, 2500);
        List<PlateCorrectionFitter.FramePairs> frames = new ArrayList<>();
        double[][] shifts = {{0.3, -0.2}, {-0.4, 0.1}, {0.0, 0.5}, {0.2, 0.2}};
        for (int f = 0; f < shifts.length; f++) {
            List<DetectedObject> detected = detect(header, stars, shifts[f], random);
            PlateCorrectionFitter.FramePairs pairs = PlateCorrectionFitter.FramePairs.match("frame" + f, stars, header,
                    detected, WIDTH, HEIGHT, 0);
            assertTrue("frame " + f + " matched " + pairs.size(), pairs.size() > 1500);
            frames.add(pairs);
        }
        PlateSolutionCorrection correction = PlateCorrectionFitter.fitPairs(frames, header.solutionKey(), WIDTH, HEIGHT, new ArrayList<>());

        // The distortion reaches several pixels in the corners (median over 1 px); the noise is 0.1 px per axis.
        assertTrue("before " + correction.beforeMedianPx, correction.beforeMedianPx > 1.0);
        assertTrue("after " + correction.afterMedianPx, correction.afterMedianPx < 0.2);
        assertEquals(3, correction.global.order);
        assertEquals(4, correction.frames.size());
        assertEquals(4, correction.framesFitted);

        // The corrected solution puts a star of frame 2 where it was detected.
        correction.enabled = true;
        WcsCoordinateTransformer corrected = correction.apply(header, "frame2", WIDTH, HEIGHT);
        SkyCatalogue.Star star = stars.get(100);
        double[] truth = truePosition(header, star, shifts[2]);
        double[] predicted = corrected.skyToPixel(star.ra, star.dec);
        assertEquals(truth[0], predicted[0], 0.1);
        assertEquals(truth[1], predicted[1], 0.1);
        // And the cursor gets the star's sky position back from that pixel.
        WcsCoordinateTransformer.SkyCoordinate sky = corrected.pixelToSky(truth[0], truth[1]);
        assertEquals(star.ra, sky.getRaDegrees(), 0.1 * 1.5 / 3600);
        assertEquals(star.dec, sky.getDecDegrees(), 0.1 * 1.5 / 3600);
    }

    @Test
    public void aSmallLinearErrorNeedsOnlyALinearCorrection() throws IOException {
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(header());
        Random random = new Random(11);
        List<SkyCatalogue.Star> stars = stars(header, random, 1500);
        List<PlateCorrectionFitter.FramePairs> frames = new ArrayList<>();
        for (int f = 0; f < 3; f++) {
            List<DetectedObject> detected = new ArrayList<>();
            for (SkyCatalogue.Star star : stars) {
                double[] p = header.skyToPixel(star.ra, star.dec);
                // 0.1 % scale error and a 2 px shift.
                double x = WIDTH / 2.0 + (p[0] - WIDTH / 2.0) * 1.001 + 2 + random.nextGaussian() * 0.1;
                double y = HEIGHT / 2.0 + (p[1] - HEIGHT / 2.0) * 1.001 - 1 + random.nextGaussian() * 0.1;
                detected.add(new DetectedObject(x, y, Math.pow(10, -0.4 * star.g) * 1e8, 20));
            }
            frames.add(PlateCorrectionFitter.FramePairs.match("f" + f, stars, header, detected, WIDTH, HEIGHT, 0));
        }
        PlateSolutionCorrection correction = PlateCorrectionFitter.fitPairs(frames, header.solutionKey(), WIDTH, HEIGHT, new ArrayList<>());
        assertEquals(1, correction.global.order);
        assertTrue(correction.afterMedianPx < 0.2);
    }

    @Test
    public void aGoodHeaderSolutionGetsNoCorrection() throws IOException {
        // A slight radial distortion (0.15 px at the edges) and 0.07 px of centroid noise: 90 % of the stars are
        // within half a pixel already.
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(header());
        Random random = new Random(3);
        List<SkyCatalogue.Star> stars = stars(header, random, 2000);
        List<PlateCorrectionFitter.FramePairs> frames = new ArrayList<>();
        for (int f = 0; f < 4; f++) {
            frames.add(PlateCorrectionFitter.FramePairs.match("f" + f, stars, header,
                    detectWithRadialDistortion(header, stars, 0.15, 0.07, random), WIDTH, HEIGHT, 0));
        }
        PlateSolutionCorrection correction = PlateCorrectionFitter.fitPairs(frames, header.solutionKey(), WIDTH, HEIGHT, new ArrayList<>());
        assertFalse("no correction offered: " + correction.notes.get(0), correction.isNeeded());
        assertTrue(correction.notes.get(0), correction.notes.get(0).contains("already good"));
        assertTrue("90 %: " + correction.beforeP90Px, correction.beforeP90Px < PlateCorrectionFitter.GOOD_ENOUGH_P90_PX);
    }

    @Test
    public void aHeaderSolutionThatNoCorrectionBeatsGetsNone() throws IOException {
        // No distortion, but 0.3 px of centroid noise: too far for "already good", yet no correction does better.
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(header());
        Random random = new Random(5);
        List<SkyCatalogue.Star> stars = stars(header, random, 2000);
        List<PlateCorrectionFitter.FramePairs> frames = new ArrayList<>();
        for (int f = 0; f < 4; f++) {
            frames.add(PlateCorrectionFitter.FramePairs.match("f" + f, stars, header,
                    detectWithRadialDistortion(header, stars, 0, 0.3, random), WIDTH, HEIGHT, 0));
        }
        PlateSolutionCorrection correction = PlateCorrectionFitter.fitPairs(frames, header.solutionKey(), WIDTH, HEIGHT, new ArrayList<>());
        assertFalse("no correction offered: " + correction.notes.get(0), correction.isNeeded());
        assertTrue(correction.notes.get(0), correction.notes.get(0).contains("already matches"));
        assertEquals(correction.beforeMedianPx, correction.afterMedianPx, 0);
        assertEquals(4, correction.framesFitted);
        // It changes nothing, even when switched on.
        correction.enabled = true;
        assertSame(header, correction.apply(header, "f0", WIDTH, HEIGHT));
    }

    @Test
    public void aSmallRadialDistortionGetsTheThirdOrder() throws IOException {
        // 0.5 px at the left and right edges with 0.25 px of centroid noise per axis: the third order gains less than
        // 0.02 px over the first (a scale change that spoils the centre), but 5 %, so it is the one chosen.
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(header());
        Random random = new Random(9);
        List<SkyCatalogue.Star> stars = stars(header, random, 2000);
        List<PlateCorrectionFitter.FramePairs> frames = new ArrayList<>();
        for (int f = 0; f < 6; f++) {
            frames.add(PlateCorrectionFitter.FramePairs.match("f" + f, stars, header,
                    detectWithRadialDistortion(header, stars, 0.5, 0.25, random), WIDTH, HEIGHT, 0));
        }
        PlateSolutionCorrection correction = PlateCorrectionFitter.fitPairs(frames, header.solutionKey(), WIDTH, HEIGHT, new ArrayList<>());
        assertTrue(correction.notes.get(0), correction.isNeeded());
        assertEquals(3, correction.global.order);
        assertTrue(correction.beforeMedianPx + " -> " + correction.afterMedianPx, correction.afterMedianPx < correction.beforeMedianPx);
    }

    @Test
    public void sparseAlignedSessionDoesNotOverfitCubicIntoEmptyCorner() throws IOException {
        // Reproduces the narrow sparse-field failure mode: 34 distinct stars across 30 aligned frames (1020 pairs),
        // with no stars in the upper-right quadrant (x > 1050, y > 2600), mild linear distortion, and fixed per-star
        // centroid biases that repeat identically on every aligned frame.
        int w = 2046, h = 4094;
        Map<String, String> hdr = new LinkedHashMap<>();
        hdr.put("CTYPE1", "RA---TAN");
        hdr.put("CTYPE2", "DEC--TAN");
        hdr.put("CRPIX1", "1023.5");
        hdr.put("CRPIX2", "2047.5");
        hdr.put("CRVAL1", "356.3");
        hdr.put("CRVAL2", "-1.9");
        hdr.put("CD1_1", "0");
        hdr.put("CD1_2", Double.toString(0.263 / 3600));
        hdr.put("CD2_1", Double.toString(-0.263 / 3600));
        hdr.put("CD2_2", "0");
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(hdr);
        Random random = new Random(42);
        List<SkyCatalogue.Star> stars = new ArrayList<>();
        double[][] fixedBias = new double[34][2];
        while (stars.size() < 34) {
            double x = 40 + random.nextDouble() * (w - 80);
            double y = 40 + random.nextDouble() * (h - 80);
            if (x > 1050 && y > 2600) continue; // leave the upper-right quadrant empty
            boolean close = false;
            for (SkyCatalogue.Star s : stars) {
                double[] p = header.skyToPixel(s.ra, s.dec);
                if (Math.hypot(p[0] - x, p[1] - y) < 25) { close = true; break; }
            }
            if (close) continue;
            WcsCoordinateTransformer.SkyCoordinate sky = header.pixelToSky(x, y);
            SkyCatalogue.Star s = new SkyCatalogue.Star();
            s.ra = sky.getRaDegrees();
            s.dec = sky.getDecDegrees();
            s.g = 15.0 + random.nextDouble() * 3.5;
            fixedBias[stars.size()][0] = random.nextGaussian() * 0.25;
            fixedBias[stars.size()][1] = random.nextGaussian() * 0.25;
            stars.add(s);
        }

        List<PlateCorrectionFitter.FramePairs> frames = new ArrayList<>();
        for (int f = 0; f < 30; f++) {
            List<DetectedObject> detected = new ArrayList<>();
            for (int i = 0; i < stars.size(); i++) {
                SkyCatalogue.Star s = stars.get(i);
                double[] p = header.skyToPixel(s.ra, s.dec);
                double dx = -0.4 + 0.6 * (p[0] - w / 2.0) / (h / 2.0) - 0.3 * (p[1] - h / 2.0) / (h / 2.0);
                double dy = -0.2 - 0.5 * (p[0] - w / 2.0) / (h / 2.0) + 0.4 * (p[1] - h / 2.0) / (h / 2.0);
                detected.add(new DetectedObject(
                        p[0] + dx + fixedBias[i][0] + random.nextGaussian() * 0.04,
                        p[1] + dy + fixedBias[i][1] + random.nextGaussian() * 0.04,
                        Math.pow(10, -0.4 * s.g) * 1e10, 20));
            }
            PlateCorrectionFitter.FramePairs pairs = PlateCorrectionFitter.FramePairs.match("frame_" + f, stars, header,
                    detected, w, h, 0);
            assertTrue("matched enough stars: " + pairs.size(), pairs.size() >= 30);
            frames.add(pairs);
        }

        PlateSolutionCorrection correction = PlateCorrectionFitter.fitPairs(frames, header.solutionKey(), w, h, new ArrayList<>());
        assertTrue(correction.isNeeded());
        assertEquals("star-level CV keeps linear model instead of overfitting cubic", 1, correction.global.order);
        double[] dCorner = correction.global.delta(1600, 3800);
        double trueDx = -0.4 + 0.6 * (1600 - w / 2.0) / (h / 2.0) - 0.3 * (3800 - h / 2.0) / (h / 2.0);
        double trueDy = -0.2 - 0.5 * (1600 - w / 2.0) / (h / 2.0) + 0.4 * (3800 - h / 2.0) / (h / 2.0);
        assertEquals("empty corner dx stays accurate", trueDx, dCorner[0], 0.35);
        assertEquals("empty corner dy stays accurate", trueDy, dCorner[1], 0.35);
    }

    @Test
    public void filterStarDetectionsDropsSaturatedAndExtendedSources() {
        short[][] data = new short[240][240];
        // Background at shifted value 1000, with two saturated flat-top cores at shifted 65535 (Short.MAX_VALUE).
        short bg = io.github.ppissias.jtransient.core.PixelEncoding.fromShiftedPositiveInt(1000);
        for (short[] row : data) java.util.Arrays.fill(row, bg);
        List<DetectedObject> objects = new ArrayList<>();
        // 25 clean unsaturated stars (peak shifted 20,000, FWHM 4.0-5.0 px).
        for (int i = 0; i < 25; i++) {
            int x = 20 + (i % 5) * 40;
            int y = 20 + (i / 5) * 40;
            data[y][x] = io.github.ppissias.jtransient.core.PixelEncoding.fromShiftedPositiveInt(20_000);
            DetectedObject star = new DetectedObject(x, y, 50_000, 20);
            star.fwhm = 4.2 + (i % 4) * 0.2;
            star.peakSigma = 100;
            objects.add(star);
        }
        // 2 saturated stars (clipped flat-top at Short.MAX_VALUE = shifted 65535).
        for (int s = 0; s < 2; s++) {
            int x = 15 + s * 20, y = 225;
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) data[y + dy][x + dx] = Short.MAX_VALUE;
            DetectedObject sat = new DetectedObject(x, y, 500_000, 40);
            sat.fwhm = 5.0;
            sat.peakSigma = 3000;
            objects.add(sat);
        }
        // 3 extended galaxies / blends (unsaturated peak, FWHM 10-20 px > 1.7x median).
        for (int g = 0; g < 3; g++) {
            int x = 100 + g * 30, y = 225;
            data[y][x] = io.github.ppissias.jtransient.core.PixelEncoding.fromShiftedPositiveInt(18_000);
            DetectedObject gal = new DetectedObject(x, y, 80_000, 80);
            gal.fwhm = 10.0 + g * 5.0;
            gal.peakSigma = 80;
            objects.add(gal);
        }

        List<DetectedObject> filtered = PlateCorrectionFitter.filterStarDetections(objects, data);
        assertEquals("only the 25 clean stars remain", 25, filtered.size());
        for (DetectedObject o : filtered) {
            assertTrue("kept star has stellar FWHM: " + o.fwhm, o.fwhm < 6.0);
            assertTrue("kept star is unsaturated: " + o.y, o.y < 220);
        }
    }

    @Test
    public void sparseFieldFetchesDeeperToMagnitude20WhenBelowEnoughStars() throws Exception {
        WcsCoordinateTransformer header = WcsCoordinateTransformer.fromHeader(header());
        List<Double> askedDepths = new ArrayList<>();
        // Mock TAP query: capture the G magnitude limit from the ADQL query and return 40 stars on frame.
        StringBuilder csv = new StringBuilder("RA_ICRS,DE_ICRS,Gmag,BP-RP,pmRA,pmDE\n");
        Random r = new Random(19);
        for (int i = 0; i < 40; i++) {
            var sky = header.pixelToSky(100 + r.nextDouble() * (WIDTH - 200), 100 + r.nextDouble() * (HEIGHT - 200));
            csv.append(String.format(java.util.Locale.US, "%.6f,%.6f,%.2f,0.8,0.0,0.0\n",
                    sky.getRaDegrees(), sky.getDecDegrees(), 16.0 + r.nextDouble() * 3.8));
        }
        SkyCatalogueClient client = new SkyCatalogueClient((service, adql, maxRecords, timeout) -> {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:Gmag|phot_g_mean_mag)\\s*<=\\s*([0-9.]+)").matcher(adql);
            if (m.find()) askedDepths.add(Double.parseDouble(m.group(1)));
            return CsvTable.parse(csv.toString());
        });
        SkyCatalogue cat = new SkyCatalogue();
        cat.field = SkyField.of(header, WIDTH, HEIGHT);
        cat.starMagnitudeLimit = 18.0;
        cat.stars = new ArrayList<>(); // 0 stars < ENOUGH_STARS -> should jump straight past 18.5 to 20.0

        // Call fit() up to frame-reading: pass a single fake FITS file with header and no 16-bit image so we inspect the fetched depth.
        java.io.File tmp = java.io.File.createTempFile("pcf-depth-", ".fit");
        tmp.deleteOnExit();
        try (nom.tam.fits.Fits fits = new nom.tam.fits.Fits()) {
            short[][] img = new short[16][16];
            var hdu = nom.tam.fits.Fits.makeHDU(img);
            for (var e : header().entrySet()) {
                try {
                    hdu.getHeader().addValue(e.getKey(), Double.parseDouble(e.getValue()), "");
                } catch (NumberFormatException str) {
                    hdu.getHeader().addValue(e.getKey(), e.getValue(), "");
                }
            }
            fits.addHDU(hdu);
            fits.write(tmp);
        }
        eu.startales.spacepixels.fits.FitsFileInformation info =
                eu.startales.spacepixels.fits.FitsInput.inspect(new java.io.File[]{tmp}, null, false)[0].information();
        try {
            PlateCorrectionFitter.fit(new eu.startales.spacepixels.fits.FitsFileInformation[]{info}, cat, client, s -> {});
        } catch (IOException ignored) {
            // Expected: tiny 16x16 blank image has no matched stars; we only verify the depth requested.
        }
        assertEquals("sparse G=18 catalogue skips 18.5 and fetches directly to 20.0", List.of(20.0), askedDepths);
    }

    /** Detections displaced by k r^2 outwards (r = 1 at the left and right edges), with centroid noise per axis. */
    private static List<DetectedObject> detectWithRadialDistortion(WcsCoordinateTransformer header,
                                                                                   List<SkyCatalogue.Star> stars, double k,
                                                                                   double noise, Random random) {
        List<DetectedObject> detected = new ArrayList<>();
        for (SkyCatalogue.Star star : stars) {
            double[] p = header.skyToPixel(star.ra, star.dec);
            double u = (p[0] - WIDTH / 2.0) / (WIDTH / 2.0);
            double v = (p[1] - HEIGHT / 2.0) / (WIDTH / 2.0);
            double r2 = u * u + v * v;
            detected.add(new DetectedObject(p[0] + k * u * r2 + random.nextGaussian() * noise,
                    p[1] + k * v * r2 + random.nextGaussian() * noise, Math.pow(10, -0.4 * star.g) * 1e8, 20));
        }
        return detected;
    }

    private static List<SkyCatalogue.Star> stars(WcsCoordinateTransformer header, Random random, int count) {
        List<SkyCatalogue.Star> stars = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            WcsCoordinateTransformer.SkyCoordinate sky = header.pixelToSky(random.nextDouble() * WIDTH, random.nextDouble() * HEIGHT);
            SkyCatalogue.Star star = new SkyCatalogue.Star();
            star.ra = sky.getRaDegrees();
            star.dec = sky.getDecDegrees();
            star.g = 9 + random.nextDouble() * 6;
            stars.add(star);
        }
        return stars;
    }

    /** Where the star really is: the header position, a 3rd-order distortion and the frame's shift. */
    private static double[] truePosition(WcsCoordinateTransformer header, SkyCatalogue.Star star, double[] shift) {
        double[] p = header.skyToPixel(star.ra, star.dec);
        double u = (p[0] - WIDTH / 2.0) / (WIDTH / 2.0);
        double v = (p[1] - HEIGHT / 2.0) / (WIDTH / 2.0);
        double r2 = u * u + v * v;
        return new double[]{p[0] + 3.0 * u * r2 + 0.8 + shift[0], p[1] + 3.0 * v * r2 - 0.5 + shift[1]};
    }

    private static List<DetectedObject> detect(WcsCoordinateTransformer header, List<SkyCatalogue.Star> stars,
                                                                double[] shift, Random random) {
        List<DetectedObject> detected = new ArrayList<>();
        for (SkyCatalogue.Star star : stars) {
            double[] p = truePosition(header, star, shift);
            detected.add(new DetectedObject(p[0] + random.nextGaussian() * 0.1, p[1] + random.nextGaussian() * 0.1,
                    Math.pow(10, -0.4 * star.g) * 1e8, 20));
        }
        return detected;
    }

    private static Map<String, String> header() {
        Map<String, String> header = new LinkedHashMap<>();
        header.put("CTYPE1", "RA---TAN");
        header.put("CTYPE2", "DEC--TAN");
        header.put("CRPIX1", "1500.5");
        header.put("CRPIX2", "1000.5");
        header.put("CRVAL1", "150.0");
        header.put("CRVAL2", "20.0");
        header.put("CD1_1", Double.toString(-1.5 / 3600));
        header.put("CD1_2", "0");
        header.put("CD2_1", "0");
        header.put("CD2_2", Double.toString(1.5 / 3600));
        return header;
    }
}
