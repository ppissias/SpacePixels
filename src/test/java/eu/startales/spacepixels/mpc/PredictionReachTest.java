package eu.startales.spacepixels.mpc;

import org.junit.Test;

import static eu.startales.spacepixels.mpc.PredictionReach.Level.*;
import static org.junit.Assert.assertEquals;

/** The shared levels of a prediction's usefulness. */
public class PredictionReachTest {
    @Test public void levels() {
        assertEquals("the targeted search covers 3′", SEARCHABLE, PredictionReach.level(3.0, 60));
        assertEquals(ONE_FIELD, PredictionReach.level(3.01, 60));
        assertEquals("one field: the ellipse's length within 85 % of the narrower side", ONE_FIELD, PredictionReach.level(25.5, 60));
        assertEquals(MOSAIC, PredictionReach.level(25.6, 60));
        assertEquals("without a camera there is no one-field level", MOSAIC, PredictionReach.level(4.0, Double.NaN));
        assertEquals(MOSAIC, PredictionReach.level(120, 60));
        assertEquals(TOO_UNCERTAIN, PredictionReach.level(120.1, 60));
        assertEquals(TOO_UNCERTAIN, PredictionReach.level(Double.NaN, 60));
    }
}
