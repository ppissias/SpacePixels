package eu.startales.spacepixels.mpc;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** An object's colours from magnitudes in two filters, and the check that an r − i is an asteroid's. */
public class MagnitudeColoursTest {
    private static final long T0 = 1_730_419_200_000L;

    /**
     * Each magnitude in the bluer filter is paired with the nearest in the redder one within 20 minutes; others, unknown
     * filters and magnitudes without an uncertainty are left out; the filters are ordered blue to red.
     */
    @Test
    public void pairsMagnitudesInTwoFilters() {
        var colours = MagnitudeColours.of(List.of(
                m(0, "i", 23.6, 0.2), m(6, "r", 24.2, 0.2), m(80, "r", 24.4, 0.2), m(100, "i", 24.0, 0.1),
                m(120, null, 25.0, 0.2), m(121, "r", 24.0, Double.NaN)));
        assertEquals(1, colours.size());
        var ri = colours.getFirst();
        assertEquals("r", ri.first());
        assertEquals("i", ri.second());
        assertEquals(2, ri.pairs());
        double w1 = 1 / 0.08, w2 = 1 / 0.05;
        assertEquals((w1 * 0.6 + w2 * 0.4) / (w1 + w2), ri.value(), 1e-9);
        assertEquals(1 / Math.sqrt(w1 + w2), ri.error(), 1e-9);
        assertTrue(MagnitudeColours.of(List.of(m(0, "r", 24, 0.2), m(25, "i", 24, 0.2))).isEmpty());
    }

    /**
     * An r − i more than three of its uncertainties outside the asteroid range fails, on either side; within that, or
     * any other colour, does not.
     */
    @Test
    public void anRMinusIOutsideTheAsteroidsFails() {
        assertNull("1.9 sigma above", colour("r", "i", 0.61, 0.19).notAnAsteroids());
        assertNull("inside the range", colour("r", "i", 0.18, 0.01).notAnAsteroids());
        String red = colour("r", "i", 0.90, 0.10).notAnAsteroids();
        assertTrue(red, red.startsWith("r − i = +0.90 ± 0.10 (2 pairs) is 6.5 of its uncertainties outside"));
        assertTrue(colour("r", "i", -0.30, 0.10).notAnAsteroids() != null);
        assertNull("only r − i is checked", colour("g", "r", 2.0, 0.05).notAnAsteroids());
    }

    private static MagnitudeColours.Measured m(int minutes, String filter, double mag, double error) {
        return new MagnitudeColours.Measured(T0 + minutes * 60_000L, filter, mag, error);
    }

    private static MagnitudeColours.Colour colour(String first, String second, double value, double error) {
        return new MagnitudeColours.Colour(first, second, value, error, 2);
    }
}
