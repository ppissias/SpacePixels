/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * Unit tests for Auto-Tune's helpers: the recovery confidence interval, the sensitivity heap notes and the per-frame
 * event limit.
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

    /** Heap admission notes show the full need, free heap and reserve so a trim or skip is explainable. */
    @Test
    public void sensitivityHeapNotesExplainTheReserve() {
        assertEquals("Sensitivity measured with 2 of 3 clean blocks to fit the available heap "
                        + "(all 3 need about 0.90 GB; 1.25 GB free, 0.40 GB kept in reserve).",
                FixedCameraAutoTune.sensitivityTrimNote(2, 3, 904_396_800L, 1_250_000_000L, 402_653_184L));
        assertEquals("Sensitivity not measured: all 3 clean blocks need about 0.90 GB; "
                        + "0.50 GB free, 0.40 GB kept in reserve.",
                FixedCameraAutoTune.sensitivitySkippedNote(3, 904_396_800L, 500_000_000L, 402_653_184L));
    }

    /** The broad pass stops no frame: the requested limit applies only after filtering. */
    @Test
    public void broadPassHasNoFrameLimit() {
        CameraSettings requested = new CameraSettings();
        requested.maxEventsPerFrame = 20;
        assertEquals(Integer.MAX_VALUE, FixedCameraAutoTune.broadSettings(requested).maxEventsPerFrame);
        assertEquals("the requested settings are left alone", 20, requested.maxEventsPerFrame);
    }

    /**
     * A frame with more filtered events than the limit reports none, as in detection without Auto-Tune; a track is
     * kept while it reaches a frame under the limit.
     */
    @Test
    public void perFrameLimitDropsTheFramesOverIt() {
        CameraEvent a5 = streak(5, 10), b5 = streak(5, 20);
        CameraEvent t56 = track(new int[]{5, 6}, 30), s6 = streak(6, 40), t57 = track(new int[]{5, 7}, 50);
        CameraEvent a7 = streak(7, 60), b7 = streak(7, 70), c7 = streak(7, 80);
        List<CameraEvent> events = List.of(a5, b5, t56, s6, t57, a7, b7, c7);
        Set<Integer> capped = new HashSet<>();
        assertEquals(List.of(t56, s6), FixedCameraAutoTune.capFrames(events, 2, capped));
        assertEquals(Set.of(5, 7), capped);

        Set<Integer> none = new HashSet<>();
        assertSame(events, FixedCameraAutoTune.capFrames(events, 4, none));
        assertEquals(Set.of(), none);
    }

    private static CameraEvent streak(int frame, double y) {
        return CameraEvent.streak(frame, frame * 30_000L, 20, y, 60, y, 40, y, 10, 1, "");
    }

    private static CameraEvent track(int[] frames, double y) {
        return CameraEvent.streakTrack(frames, frames[0] * 30_000L, 20, y, 60, y, 40, y, 10, "");
    }
}
