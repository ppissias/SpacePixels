package eu.startales.spacepixels.preparation;

import io.github.ppissias.jtransient.core.StarRegistration;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The reference frame: among the middle third of the session, the frame quality control keeps with the most stars,
 * nearest the middle on a tie.
 */
public class AlignmentCheckTest {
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
