/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Unit tests for the Auto-Tune recovery confidence interval.
 */
public class TransientAutoTuneResultTest {
    /** Exact Clopper-Pearson 90 % interval matches reference values. */
    @Test
    public void binomial90MatchesClopperPearson() {
        double[][] cases = {{25, 50, 0.376246, 0.623754}, {0, 50, 0.0, 0.058155},
                {50, 50, 0.941845, 1.0}, {2, 50, 0.007154, 0.120614}, {45, 50, 0.801167, 0.959763}};
        for (double[] c : cases) {
            double[] ci = TransientAutoTuneResult.binomial90((int) c[0], (int) c[1]);
            assertEquals("low for " + c[0] + "/" + c[1], c[2], ci[0], 2e-4);
            assertEquals("high for " + c[0] + "/" + c[1], c[3], ci[1], 2e-4);
        }
    }

    /** Sensitivity heap estimate counts block frames plus half as many injected copies. */
    @Test
    public void injectionHeapEstimateCountsCopies() {
        assertEquals((123L + 61L) * 1920L * 1280L * 2L,
                FixedCameraAutoTune.injectionHeapBytes(123, 1920, 1280));
        assertEquals(0L, FixedCameraAutoTune.injectionHeapBytes(0, 1920, 1280));
    }
}
