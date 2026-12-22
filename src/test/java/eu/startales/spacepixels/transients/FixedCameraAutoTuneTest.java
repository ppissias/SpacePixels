/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for Auto-Tune on runs shorter than a level needs to verify its target: thresholds move up
 * only on a clear excess of null events and never below the configured threshold.
 */
public class FixedCameraAutoTuneTest {
    private static List<CameraEvent> streaks(int count, double peakSnr) {
        List<CameraEvent> events = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            events.add(CameraEvent.streak(i, 1_000_000L + i * 6_000L, 20, 10 + i, 60, 10 + i, 40, 10 + i,
                    peakSnr, 1, ""));
        }
        return events;
    }

    /** Half an hour with nine null streaks at 6-8 sigma and none at 10 sigma raises Medium to 10 sigma. */
    @Test
    public void clearExcessInShortRunRaisesThreshold() {
        List<CameraEvent> events = streaks(5, 7.0);
        events.addAll(streaks(4, 9.0));
        List<String> notes = new ArrayList<>();
        double[] raised = FixedCameraAutoTune.raiseOnEvidence("STREAK", events, 0.5, 1.0, 6.0, "MEDIUM", notes,
                "clean");
        assertNotNull(raised);
        assertEquals(10.0, raised[0], 1e-9);
        assertEquals(0.0, raised[1], 1e-9);
        assertTrue(notes.toString(), notes.get(notes.size() - 1).contains("raised the threshold from 6.0 to 10.0"));
    }

    /** Two null events can be significant in six minutes, but they are too few to raise a threshold. */
    @Test
    public void oneOrTwoEventsDoNotRaiseThreshold() {
        List<String> notes = new ArrayList<>();
        assertNull(FixedCameraAutoTune.raiseOnEvidence("STREAK", streaks(2, 7.0), 0.1, 1.0, 6.0, "MEDIUM", notes,
                "clean"));
        assertTrue(notes.isEmpty());
    }

    /** A configured threshold above the one the evidence asks for is kept; a short run never lowers it. */
    @Test
    public void shortRunNeverLowersConfiguredThreshold() {
        List<CameraEvent> events = streaks(5, 7.0);
        events.addAll(streaks(4, 9.0));
        assertNull(FixedCameraAutoTune.raiseOnEvidence("STREAK", events, 0.5, 1.0, 12.0, "MEDIUM",
                new ArrayList<>(), "clean"));
        assertNull(FixedCameraAutoTune.raiseOnEvidence("STREAK", events, 0.0, 1.0, 6.0, "MEDIUM",
                new ArrayList<>(), "clean"));
    }
}
