/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.transients.TransientConditions.PersistentPlace;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Tests which places of the frame are suggested as areas to leave out. */
public class TransientSuggestedAreasTest {
    private static final int WIDTH = 2400, HEIGHT = 1600, FRAMES = 110;
    private static final long STEP_MILLIS = 30_000L;

    /** Fifty-five minutes of frames, one every 30 seconds. */
    private static List<TransientFrameInfo> frames() {
        List<TransientFrameInfo> out = new ArrayList<>();
        for (int i = 0; i < FRAMES; i++) {
            out.add(new TransientFrameInfo(i, new File("frame_" + i + ".jpg"), "JPEG", WIDTH, HEIGHT, time(i), true,
                    "EXIF DateTimeOriginal", 1000L, "EXIF ExposureTime"));
        }
        return out;
    }

    private static long time(int frame) {
        return 1_000_000L + frame * STEP_MILLIS;
    }

    private static CameraEvent line(int frame, double x, double y, double length) {
        return CameraEvent.streak(frame, time(frame), x, y, x + length, y, x + length / 2, y, 10, 1, "");
    }

    /** False alarms that happen once each, anywhere in the frame. */
    private static List<CameraEvent> scattered(int count) {
        Random random = new Random(5);
        List<CameraEvent> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(line(random.nextInt(FRAMES), 50 + random.nextInt(WIDTH - 150), 50 + random.nextInt(HEIGHT - 100), 40));
        }
        return out;
    }

    /** A branch that gives false alarms all night gets a box of its own size; the scattered ones around it do not. */
    @Test
    public void placeThatKeepsComingBackGetsATightBox() {
        List<CameraEvent> events = scattered(60);
        for (int frame = 2; frame < FRAMES; frame += 6) events.add(line(frame, 1000 + frame % 5, 700 + frame % 7, 60));
        List<PersistentPlace> places = TransientSuggestedAreas.find(null, frames(), events);
        assertEquals(1, places.size());
        PersistentPlace place = places.get(0);
        assertTrue("events " + place.events, place.events >= 10);
        assertTrue("x " + place.rect[0], place.rect[0] >= 900 && place.rect[0] <= 1000);
        assertTrue("y " + place.rect[1], place.rect[1] >= 600 && place.rect[1] <= 700);
        assertTrue("right", place.rect[0] + place.rect[2] >= 1060 && place.rect[0] + place.rect[2] <= 1160);
        assertTrue("bottom", place.rect[1] + place.rect[3] >= 706 && place.rect[1] + place.rect[3] <= 800);
    }

    /** A cloud passing for ten minutes, or false alarms scattered over the whole night, suggest nothing. */
    @Test
    public void passingCloudAndScatteredAlarmsSuggestNothing() {
        List<CameraEvent> events = scattered(300);
        for (int frame = 20; frame < 40; frame++) events.add(line(frame, 1500, 300, 60));
        assertEquals(List.of(), TransientSuggestedAreas.find(null, frames(), events));
        assertEquals(List.of(), TransientSuggestedAreas.find(null, frames(), scattered(1000)));
        assertEquals(List.of(), TransientSuggestedAreas.find(null, frames(), List.of()));
    }

    /** Alarms along the left and the lower edge of a tree line touch, but the quiet sky between them stays searched. */
    @Test
    public void cornerIsCoveredWithoutTheQuietSkyInside() {
        List<CameraEvent> events = scattered(60);
        for (int frame = 0; frame < FRAMES; frame += 5) {
            for (int k = 0; k < 10; k++) {
                events.add(line(frame, 220, 500 + 100 * k, 40));
                events.add(line(frame, 220 + 100 * k, 1400, 40));
            }
        }
        List<PersistentPlace> places = TransientSuggestedAreas.find(null, frames(), events);
        assertTrue("areas " + places.size(), places.size() >= 2);
        assertFalse(places.stream().anyMatch(p -> covers(p.rect, 700, 900)));
        assertTrue(places.stream().anyMatch(p -> covers(p.rect, 240, 700)));
        assertTrue(places.stream().anyMatch(p -> covers(p.rect, 1000, 1400)));
    }

    /** An area says which findings it takes out, and keeps the clear trails it would lose apart. */
    @Test
    public void areaSeparatesFindingsFromClearTrails() {
        PersistentPlace place = new PersistentPlace(new int[]{100, 100, 200, 100}, 200, 150, 9, 30, 6);
        Map<String, CameraEvent> events = new LinkedHashMap<>();
        events.put("E1", line(3, 150, 150, 40));
        events.put("E2", line(9, 120, 120, 60));
        events.put("E3", line(12, 180, 180, 30));
        events.put("E4", line(12, 800, 150, 40));
        TransientSuggestedAreas.Area area = TransientSuggestedAreas.effect(place, events, Set.of("E2", "E4"));
        assertEquals(List.of("E1", "E3"), area.findings());
        assertEquals(List.of("E2"), area.clearTrails());
    }

    /** The chance of hits in several windows is that of independent tries. */
    @Test
    public void chanceFollowsIndependentTries() {
        assertEquals(1, TransientSuggestedAreas.chance(0, 4, 0.5), 1e-12);
        assertEquals(15 / 16.0, TransientSuggestedAreas.chance(1, 4, 0.5), 1e-12);
        assertEquals(5 / 16.0, TransientSuggestedAreas.chance(3, 4, 0.5), 1e-12);
        assertEquals(0, TransientSuggestedAreas.chance(5, 4, 0.5), 1e-12);
    }

    private static boolean covers(int[] rect, int x, int y) {
        return x >= rect[0] && y >= rect[1] && x < rect[0] + rect[2] && y < rect[1] + rect[3];
    }
}
