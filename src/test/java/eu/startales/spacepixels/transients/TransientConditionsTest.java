/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.CloudPatches;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;
import io.github.ppissias.jtransient.fixedcamera.TrailEvidence;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    /** Short cores require continuation outside the measured ends, away from moving edges. */
    @Test
    public void galleryChecksShortSpans() {
        assertTrue(TransientHighlights.clearSpan(18, new TrailEvidence(5., 0., 0., false, 3., false, null)));
        assertFalse(TransientHighlights.clearSpan(18, new TrailEvidence(5., 0., 0., false, 0., false, null)));
        assertFalse(TransientHighlights.clearSpan(18, new TrailEvidence(5., -4., 0., false, 3., false, null)));
    }

    /** Group only collinear, separate extensions from the same exposure, keeping parallel passes separate. */
    @Test
    public void galleryExtensionsRespectTimeDirectionAndDistance() {
        CameraEvent base = line(7, 0, 40);
        CameraEvent next = CameraEvent.streak(7, 0, 140, 42, 75, 40, 100, 41, 12, 3, "");
        assertTrue(TransientHighlights.extension(base, next));
        assertTrue(TransientHighlights.extension(base,
                CameraEvent.streak(7, 0, 270, 48, 390, 50, 330, 49, 12, 3, "")));
        assertFalse(TransientHighlights.extension(line(6, 0, 40), next));
        assertFalse(TransientHighlights.extension(line(7, 0, 50), next));
        assertFalse(TransientHighlights.extension(base, line(7, 0, 40)));
        assertFalse(TransientHighlights.extension(base,
                CameraEvent.streak(7, 0, 70, 40, 75, 140, 72, 90, 12, 3, "")));
        assertFalse(TransientHighlights.extension(base,
                CameraEvent.streak(7, 0, 500, 40, 600, 40, 550, 40, 12, 3, "")));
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

    /** Only an event whose line crosses a cloud tile of one of its frames is in poor conditions. */
    @Test
    public void eventsCrossingCloudTilesArePoor() {
        List<FrameCondition> conditions = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            FrameCondition c = new FrameCondition(i, 1_000_000L + i * 30_000L, 100, 5, 500, null,
                    new float[CloudPatches.TILES], new int[CloudPatches.TILES]);
            // Frame 1 has a cloud over the tile that holds (150, 50) in an 800 x 600 frame.
            conditions.add(i == 1 ? c.withCloudTiles(1L << CloudPatches.tileIndex(150, 50, 800, 600)) : c);
        }
        CameraScreeningResult screening = new CameraScreeningResult(conditions, List.of(new SegmentModel(0, 2, 800,
                600, null, null, new boolean[600][800], new boolean[600][800])), 0);
        CameraEvent crossing = CameraEvent.streak(1, 1_030_000L, 20, 50, 180, 50, 100, 50, 10, 1, "");
        CameraEvent elsewhere = CameraEvent.streak(1, 1_030_000L, 500, 400, 560, 400, 530, 400, 10, 1, "");
        CameraEvent otherFrame = CameraEvent.streak(0, 1_000_000L, 20, 50, 180, 50, 100, 50, 10, 1, "");
        CameraEvent track = CameraEvent.streakTrack(new int[]{0, 1}, 1_000_000L, 20, 50, 180, 50, 100, 50, 10, "");
        assertTrue(TransientConditions.isPoorEvent(screening, crossing));
        assertFalse(TransientConditions.isPoorEvent(screening, elsewhere));
        assertFalse(TransientConditions.isPoorEvent(screening, otherFrame));
        assertTrue(TransientConditions.isPoorEvent(screening, track));
        assertFalse("the frame itself stays clean", TransientConditions.isPoor(screening, 1));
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

    /** Beside the foreground a strong line counts, unless a neighbour shows it too or a dark trace of a moved leaf. */
    @Test
    public void galleryKeepsClearTrailsBesideTheForeground() {
        assertTrue(TransientHighlights.clearOfForeground(60, new TrailEvidence(9., -0.5, 0.2, false, null, true, null)));
        assertTrue(TransientHighlights.clearOfForeground(12, new TrailEvidence(5., 0., 0., false, null, false, null)));
        assertFalse(TransientHighlights.clearOfForeground(60, new TrailEvidence(9., -4., 0.2, false, null, true, null)));
        assertFalse(TransientHighlights.clearOfForeground(60, new TrailEvidence(9., -0.5, 1.5, false, null, true, null)));
        assertFalse(TransientHighlights.clearOfForeground(60, new TrailEvidence(9., -0.5, null, false, null, true, null)));
        assertFalse(TransientHighlights.clearOfForeground(18, new TrailEvidence(9., -0.5, 0.2, false, null, true, null)));
        assertFalse(TransientHighlights.clearOfForeground(60, new TrailEvidence(2.5, -0.5, 0.2, false, null, true, null)));
    }
}
