/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.fits.BayerMosaic;
import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/** Unit tests for the Java 2x2 RAW super-pixel reduction and row-order handling. */
public class TransientRawSupportTest {
    private static double[][] ramp() {
        double[][] m = new double[4][4];
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) m[y][x] = y * 10 + x;
        return m;
    }

    @Test public void superPixelMeanTopDownAndBottomUp() throws Exception {
        BayerMosaic top = new BayerMosaic("RGGB", "TOP-DOWN", 0, 0, null, null);
        short[][] a = TransientRawSupport.superPixelMean(ramp(), top, 4, 4);
        assertEquals(2, a.length);
        assertEquals(2, a[0].length);
        assertEquals(Math.round((0 + 1 + 10 + 11) / 4.0), a[0][0]);
        assertEquals(Math.round((2 + 3 + 12 + 13) / 4.0), a[0][1]);
        BayerMosaic bottom = new BayerMosaic("RGGB", "BOTTOM-UP", 0, 0, null, null);
        short[][] b = TransientRawSupport.superPixelMean(ramp(), bottom, 4, 4);
        assertEquals("bottom-up flips rows", Math.round((30 + 31 + 20 + 21) / 4.0), b[0][0]);
        try {
            TransientRawSupport.superPixelMean(ramp(), new BayerMosaic("XTRANS", "TOP-DOWN", 0, 0, null, null), 4, 4);
            fail("X-Trans must be refused");
        } catch (IOException expected) {
            // clear refusal expected
        }
    }
}
