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

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Unit tests for the null-rate flag and the persistent null-event places suggested as exclusions.
 */
public class TransientConditionsTest {
    private static TransientFrameInfo frame(int index, long timestampMillis) {
        return new TransientFrameInfo(index, new File("frame_" + index + ".jpg"), "JPEG", 100, 80,
                timestampMillis, true, "EXIF DateTimeOriginal", 1000L, "EXIF ExposureTime");
    }

    private static CameraEvent line(int index, long timeMillis, double y) {
        return CameraEvent.streak(index, timeMillis, 20, y, 60, y, 40, y, 10, 1, "");
    }

    /** Streak null events in three places within five minutes flag the window; dotted trails never do. */
    @Test
    public void onlyStreakShapedNullEventsCountTowardsDisturbedSky() {
        List<TransientFrameInfo> frames = new ArrayList<>();
        for (int i = 0; i < 20; i++) frames.add(frame(i, 1_000_000L + i * 10_000L));
        List<CameraEvent> dots = new ArrayList<>();
        for (int k = 0; k < 6; k++) {
            double y = 10 + 12 * k;
            dots.add(CameraEvent.dottedTrail(5 + k, 1_050_000L + k * 10_000L, 20, y, 60, y, 40, y, 9, 10, 4, ""));
        }
        int[] fromDots = TransientConditions.nullPlaceCounts(frames, dots);
        for (int i = 0; i < frames.size(); i++) assertEquals("frame " + i, 0, fromDots[i]);
        List<CameraEvent> streaks = new ArrayList<>(dots);
        streaks.add(line(8, 1_080_000L, 15));
        streaks.add(line(9, 1_090_000L, 35));
        streaks.add(CameraEvent.streakTrack(new int[]{10, 11}, 1_100_000L, 20, 55, 60, 55, 40, 55, 9, ""));
        int[] fromStreaks = TransientConditions.nullPlaceCounts(frames, streaks);
        assertEquals(3, fromStreaks[9]);
    }

    /** Repeated lines in three 5-minute bins over at least 15 minutes are listed with a 20 px margin. */
    @Test
    public void persistentPlaceGetsBoundingBoxWithMargin() {
        List<TransientFrameInfo> frames = new ArrayList<>();
        for (int i = 0; i < 40; i++) frames.add(frame(i, 1_000_000L + i * 30_000L));
        List<CameraEvent> events = new ArrayList<>();
        events.add(line(0, 1_000_000L, 30));
        events.add(line(10, 1_300_000L, 30));
        events.add(line(20, 1_600_000L, 30));
        events.add(line(30, 1_900_000L, 30));
        // A one-off line is not persistent; repeated point flashes are ignored.
        events.add(line(5, 1_150_000L, 60));
        events.add(CameraEvent.pointFlash(7, 1_210_000L, 80, 20, 12, "", true));
        events.add(CameraEvent.pointFlash(17, 1_510_000L, 80, 20, 12, "", true));
        events.add(CameraEvent.pointFlash(27, 1_810_000L, 80, 20, 12, "", true));
        TransientConditions.PersistentPlaces places = TransientConditions.persistentPlaces(frames, events);
        assertEquals(1, places.places.size());
        TransientConditions.PersistentPlace place = places.places.get(0);
        assertEquals(4, place.events);
        assertEquals(15.0, place.spanMinutes, 1e-6);
        assertEquals(4, place.bins);
        assertEquals(0, place.rect[0]);
        assertEquals(10, place.rect[1]);
        assertEquals(80, place.rect[2]);
        assertEquals(40, place.rect[3]);
    }
}
