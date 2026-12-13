package eu.startales.spacepixels.preparation;

import io.github.ppissias.jtransient.core.StarRegistration;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The reference frame: among the middle third of the session, the frame quality control keeps with the most stars,
 * nearest the middle on a tie; and the verdict when a frame cannot be matched.
 */
public class AlignmentCheckTest {
    private static final String SMEARED = "Bright-star eccentricity spiked (Tracking error/Wind)";

    /**
     * A frame whose stars cannot be matched makes the alignment unchecked, unless quality control rejects it: then the
     * frames are aligned and the frame is named with quality control's reason.
     */
    @Test public void anUnmatchedFrameQualityControlRejectsIsNamedNotAsked() {
        StarRegistration.Stars field = randomStars(1), other = randomStars(2);
        StarRegistration.Stars[] stars = {field, field, other, field, field};
        int[] counts = {200, 200, 200, 210, 200};
        String[] reasons = {"OK", "OK", SMEARED, "OK", "OK"};

        AlignmentCheck.Result kept = check(stars, counts, new boolean[5], reasons);
        assertEquals(AlignmentCheck.Verdict.UNCHECKED, kept.verdict());
        assertEquals(1, kept.unmatchedFrames());

        boolean[] rejected = new boolean[5];
        rejected[2] = true;
        AlignmentCheck.Result leftOut = check(stars, counts, rejected, reasons);
        assertEquals(AlignmentCheck.Verdict.ALIGNED, leftOut.verdict());
        assertEquals(0, leftOut.unmatchedFrames());
        assertEquals(java.util.List.of(3), leftOut.leftOutFrames());
        assertTrue(leftOut.summary(), leftOut.summary().startsWith("Frames aligned: every frame within 1.0 px of frame 4"));
        assertTrue(leftOut.summary(), leftOut.summary().endsWith("; frame 3 could not be matched; quality control leaves it out: " + SMEARED));
    }

    /** The check of five frames of 2000 x 2000 pixels with these stars and quality control's verdicts. */
    private static AlignmentCheck.Result check(StarRegistration.Stars[] stars, int[] counts, boolean[] rejected, String[] reasons) {
        eu.startales.spacepixels.fits.FitsFileInformation[] files = new eu.startales.spacepixels.fits.FitsFileInformation[stars.length];
        for (int i = 0; i < files.length; i++) {
            files[i] = new eu.startales.spacepixels.fits.FitsFileInformation("frame_" + i + ".fit", "frame_" + i + ".fit", true, 2000, 2000);
        }
        return AlignmentCheck.check(files, new AlignmentCheck.Measured(stars, counts, rejected, reasons), null);
    }

    /** 200 stars scattered over 2000 x 2000 pixels, the same for the same seed. */
    private static StarRegistration.Stars randomStars(long seed) {
        java.util.Random random = new java.util.Random(seed);
        double[] x = new double[200], y = new double[200];
        for (int s = 0; s < x.length; s++) {
            x[s] = 20 + 1960 * random.nextDouble();
            y[s] = 20 + 1960 * random.nextDouble();
        }
        return StarRegistration.Stars.of(x, y);
    }

    @Test public void takesTheFrameWithTheMostStarsInTheMiddleThird() {
        // 9 frames: the middle third is frames 3 to 5; frame 8 has more stars but lies at the end.
        assertEquals(3, reference(new int[]{50, 50, 50, 60, 40, 55, 50, 50, 90}, none(9)));
    }

    @Test public void countsStarsBeyondTheRegistrationLimit() {
        // Crowded fields: every frame has more stars than registration keeps; quality control's count decides.
        assertEquals(5, reference(new int[]{3000, 3000, 3000, 2600, 2900, 3800, 3000, 3000, 3000}, none(9)));
    }

    @Test public void neverAFrameQualityControlRejects() {
        boolean[] rejected = none(9);
        rejected[5] = true;
        assertEquals(3, reference(new int[]{50, 50, 50, 60, 40, 90, 50, 50, 50}, rejected));
    }

    @Test public void nearestTheMiddleOnATie() {
        assertEquals(4, reference(new int[]{50, 50, 50, 60, 60, 60, 50, 50, 50}, none(9)));
    }

    @Test public void fallsBackToTheKeptFrameNearestTheMiddle() {
        boolean[] rejected = none(9);
        rejected[3] = rejected[4] = rejected[5] = rejected[2] = true;
        assertEquals(6, reference(new int[]{50, 50, 50, 60, 60, 60, 20, 50, 50}, rejected));
        // Quality control keeps none: the frame nearest the middle.
        boolean[] all = new boolean[9];
        java.util.Arrays.fill(all, true);
        assertEquals(4, reference(new int[]{50, 50, 50, 60, 60, 60, 20, 50, 50}, all));
    }

    @Test public void needsEnoughStarsToRegister() {
        assertEquals(6, reference(new int[]{50, 50, 4, 3, 0, 5, 20, 50, 50}, none(9)));
        assertEquals(-1, reference(new int[]{3, 0, 5}, none(3)));
    }

    @Test public void fewFrames() {
        assertEquals(0, reference(new int[]{30}, none(1)));
        assertEquals(1, reference(new int[]{20, 30}, none(2)));
        assertEquals(1, reference(new int[]{90, 30, 90}, none(3)));
    }

    private static boolean[] none(int n) {
        return new boolean[n];
    }

    /** Frames with these star counts (registration keeps at most its limit) and quality control's verdicts. */
    private static int reference(int[] counts, boolean[] rejected) {
        StarRegistration.Stars[] stars = new StarRegistration.Stars[counts.length];
        for (int i = 0; i < counts.length; i++) {
            int kept = Math.min(counts[i], 2000);
            double[] x = new double[kept], y = new double[kept];
            for (int s = 0; s < kept; s++) {
                x[s] = 10 + 7 * s;
                y[s] = 10 + 3 * s;
            }
            stars[i] = StarRegistration.Stars.of(x, y);
        }
        return AlignmentCheck.reference(stars, counts, rejected);
    }
}
