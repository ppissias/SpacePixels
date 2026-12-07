package eu.startales.spacepixels.gui;

import org.junit.Test;

import static org.junit.Assert.*;

/** The bundled HYG stars: all read, brightest first, with names, and searchable by direction and magnitude. */
public class BrightStarsTest {
    @Test public void theBundledStars() {
        BrightStars stars = BrightStars.get();
        assertEquals(119_625, stars.size());
        var sirius = stars.brighterThan(-1).get(0);
        assertEquals("Sirius", sirius.name());
        assertEquals(101.287, sirius.ra(), 0.01);
        assertEquals(-16.716, sirius.dec(), 0.01);
        assertEquals(-1.44, sirius.magnitude(), 0.01);
        assertEquals(8_920, stars.brighterThan(6.5).size());
        var nearVega = stars.near(279.23, 38.78, 1, 1);
        assertEquals(1, nearVega.size());
        assertEquals("Vega", nearVega.get(0).name());
        var previous = Double.NEGATIVE_INFINITY;
        for (var star : stars.brighterThan(3)) {
            assertTrue(star.magnitude() >= previous);
            previous = star.magnitude();
        }
    }
}
