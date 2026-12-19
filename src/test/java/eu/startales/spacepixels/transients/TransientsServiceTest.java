/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for the fixed-camera transient service: streaming screening and detection, report
 * and JSON writing, excluded areas, screen-only mode and reuse of a completed output folder.
 */
public class TransientsServiceTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** Reads a JSON file. */
    private static JsonObject json(File file) throws Exception {
        return JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** Counts events of a kind in a JSON counts object. */
    private static int count(JsonObject root, String kind) {
        return root.getAsJsonObject("counts").get(kind).getAsInt();
    }

    /** Finds an event of a kind on a frame in eventFrames. */
    private static JsonObject findEvent(JsonObject root, String kind, int frame) {
        for (var fe : root.getAsJsonArray("eventFrames")) {
            if (fe.getAsJsonObject().get("frame").getAsInt() != frame) continue;
            for (var ev : fe.getAsJsonObject().getAsJsonArray("events")) {
                if (ev.getAsJsonObject().get("kind").getAsString().equals(kind)) return ev.getAsJsonObject();
            }
        }
        return null;
    }

    /** A full run finds the injected streak, dotted trail and point flash and writes report pictures. */
    @Test
    public void fullRunFindsInjectedEventsAndWritesReport() throws Exception {
        File folder = temporary.newFolder("frames");
        SyntheticFixedCameraFolder.Injected injected = SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("output");
        List<String> log = new ArrayList<>();
        CameraSettings settings = new CameraSettings();
        settings.pointFlashesEnabled = true;
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, false, null, true,
                settings), log::add);
        assertFalse(result.reused);
        assertTrue(result.reportFile.isFile());
        assertTrue(result.jsonFile.isFile());
        assertTrue(new File(out, "transient_report.css").isFile());
        JsonObject root = json(result.jsonFile);
        assertTrue(root.get("complete").getAsBoolean());
        assertFalse(root.get("screenOnly").getAsBoolean());
        assertTrue("expected at least the three injected events: " + root.get("counts"),
                root.getAsJsonObject("counts").get("total").getAsInt() >= 3);
        assertTrue("meteor streak should be found", count(root, "STREAK") >= 1);
        assertTrue("dotted trail should be found", count(root, "DOTTED_TRAIL") >= 1);
        assertTrue("point flash should be found", count(root, "POINT_FLASH") >= 1);
        JsonObject streak = findEvent(root, "STREAK", SyntheticFixedCameraFolder.METEOR_FRAME);
        assertNotNull(streak);
        assertTrue("streak length " + streak.get("lengthPx"), streak.get("lengthPx").getAsDouble() > 35.0);
        JsonObject dotted = findEvent(root, "DOTTED_TRAIL", SyntheticFixedCameraFolder.DOTTED_FRAME);
        assertNotNull(dotted);
        assertTrue("dotted spacing " + dotted.get("dottedSpacingPx"),
                Math.abs(dotted.get("dottedSpacingPx").getAsDouble() - 18.0) < 2.5);
        JsonObject point = findEvent(root, "POINT_FLASH", SyntheticFixedCameraFolder.POINT_FRAME);
        assertNotNull(point);
        double px = point.get("x").getAsDouble(), py = point.get("y").getAsDouble();
        assertTrue("point near injection " + injected.point[0] + "," + injected.point[1] + " got " + px + "," + py,
                Math.hypot(px - injected.point[0], py - injected.point[1]) < 3.0);
        JsonObject images = point.getAsJsonObject("images");
        assertTrue(new File(out, images.get("event").getAsString()).isFile());
        assertTrue(new File(out, images.get("frameView").getAsString()).isFile());
        assertTrue(new File(out, images.get("frameThumbnail").getAsString()).isFile());
        if (!images.get("before").isJsonNull()) assertTrue(new File(out, images.get("before").getAsString()).isFile());
        if (!images.get("after").isJsonNull()) assertTrue(new File(out, images.get("after").getAsString()).isFile());
        assertTrue(new File(out, "star_motion.png").isFile());
        assertTrue(new File(out, "masks.png").isFile());
        assertTrue(new File(out, "events_map.png").isFile());
        String html = Files.readString(result.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Fixed-camera transients"));
        assertTrue(html.contains("Open full-size viewable copy"));
        assertTrue(html.contains("Original file"));
        assertTrue(html.contains("E1"));
        assertTrue(html.contains("transient_report.css"));
        JsonObject frames = root.getAsJsonObject("frames");
        assertEquals(SyntheticFixedCameraFolder.FRAME_COUNT, frames.get("count").getAsInt());
        assertEquals(SyntheticFixedCameraFolder.WIDTH, frames.get("width").getAsInt());
        assertEquals(SyntheticFixedCameraFolder.HEIGHT, frames.get("height").getAsInt());
        assertEquals("EXIF DateTimeOriginal", frames.getAsJsonObject("timeSources").keySet().iterator().next());
        assertEquals(40.0, frames.getAsJsonObject("cadence").get("medianSeconds").getAsDouble(), 0.01);
        assertEquals(15.0 * 15.0 / (560.0 + 15.0) * 100.0, frames.get("exposedPercent").getAsDouble(), 0.2);
        JsonObject screening = root.getAsJsonObject("screening");
        assertEquals(1, screening.getAsJsonArray("segments").size());
        JsonObject seg = screening.getAsJsonArray("segments").get(0).getAsJsonObject();
        assertFalse(seg.get("motion").isJsonNull());
        assertTrue(seg.get("hotPixels").isJsonArray());
        assertTrue(seg.getAsJsonObject("starShape").get("samples").getAsInt() > 0);
    }

    /** Default detection kinds and thresholds apply, appear in the report and JSON, and options change events. */
    @Test
    public void defaultKindsAppearInReportAndOptionsChangeEvents() throws Exception {
        File folder = temporary.newFolder("kind_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("kind_default");
        TransientRunResult defaults = TransientsService.run(new TransientRequest(folder, out, null, false, null, true),
                null);
        JsonObject root = json(defaults.jsonFile);
        JsonObject settings = root.getAsJsonObject("settings");
        assertTrue(settings.get("streaksEnabled").getAsBoolean());
        assertEquals(6.0, settings.get("streakSigma").getAsDouble(), 0.0);
        assertTrue(settings.get("streakTracksEnabled").getAsBoolean());
        assertEquals(6.0, settings.get("streakTrackSigma").getAsDouble(), 0.0);
        assertTrue(settings.get("dottedTrailsEnabled").getAsBoolean());
        assertEquals(6.0, settings.get("dottedTrailSigma").getAsDouble(), 0.0);
        assertFalse(settings.get("pointFlashesEnabled").getAsBoolean());
        assertEquals(15.0, settings.get("pointFlashSigma").getAsDouble(), 0.0);
        assertEquals(15.0, settings.get("minStreakLengthPx").getAsDouble(), 0.0);
        assertTrue("defaults should find injected streaks", count(root, "STREAK") >= 1);
        assertTrue("defaults should find injected dotted trails", count(root, "DOTTED_TRAIL") >= 1);
        assertEquals("point flashes are off by default", 0, count(root, "POINT_FLASH"));
        String html = Files.readString(defaults.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue("report general information should list kind settings",
                html.contains("Point flashes") && html.contains("off; threshold 15.0 sigma"));
        assertTrue(html.contains("Minimum streak length") && html.contains("15.0 px (streaks and streak tracks)"));

        CameraSettings changed = new CameraSettings();
        changed.pointFlashesEnabled = true;
        File out2 = temporary.newFolder("kind_changed");
        TransientRunResult withPoints = TransientsService.run(new TransientRequest(folder, out2, null, false, null,
                true, changed), null);
        JsonObject root2 = json(withPoints.jsonFile);
        assertTrue("enabling point flashes should report the injected flash", count(root2, "POINT_FLASH") >= 1);
        assertTrue(root2.getAsJsonObject("settings").get("pointFlashesEnabled").getAsBoolean());

        CameraSettings streaksOff = new CameraSettings();
        streaksOff.streaksEnabled = false;
        streaksOff.streakTracksEnabled = false;
        File out3 = temporary.newFolder("kind_no_streaks");
        TransientRunResult noStreaks = TransientsService.run(new TransientRequest(folder, out3, null, false, null,
                true, streaksOff), null);
        JsonObject root3 = json(noStreaks.jsonFile);
        assertEquals("streaks off should remove streak events", 0, count(root3, "STREAK"));
        assertEquals("streak tracks off should remove track events", 0, count(root3, "STREAK_TRACK"));
        assertTrue("dotted trails stay on", count(root3, "DOTTED_TRAIL") >= 1);

        CameraSettings longMinimum = new CameraSettings();
        longMinimum.minStreakLengthPx = 500.0;
        File out4 = temporary.newFolder("kind_long_minimum");
        TransientRunResult noShort = TransientsService.run(new TransientRequest(folder, out4, null, false, null, true,
                longMinimum), null);
        JsonObject root4 = json(noShort.jsonFile);
        assertEquals("minimum length above the injected streak should remove it", 0, count(root4, "STREAK"));
    }

    /** Single-frame streaks and multi-frame tracks have separate counts, categories and report sections. */
    @Test
    public void singleFrameStreaksAndMultiFrameTracksAreSeparated() throws Exception {
        File folder = temporary.newFolder("separation_frames");
        SyntheticFixedCameraFolder.write(folder, true, true);
        File out = temporary.newFolder("separation_output");
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, false, null, true),
                null);
        JsonObject root = json(result.jsonFile);
        JsonObject counts = root.getAsJsonObject("counts");
        int streaks = count(root, "STREAK");
        int tracks = count(root, "STREAK_TRACK");
        assertTrue("injected single-frame meteor should be a STREAK, got " + counts, streaks >= 1);
        assertTrue("injected two-frame track should be a STREAK_TRACK, got " + counts, tracks >= 1);
        assertEquals("singleFrameStreaks should equal STREAK count", streaks, counts.get("singleFrameStreaks").getAsInt());
        assertEquals("multiFrameTracks should equal STREAK_TRACK count", tracks, counts.get("multiFrameTracks").getAsInt());
        assertTrue(counts.has("singleFrameDottedTrails") && counts.has("multiFrameDottedTrails"));
        JsonObject streakEvent = null, trackEvent = null;
        for (var fe : root.getAsJsonArray("eventFrames")) {
            for (var ev : fe.getAsJsonObject().getAsJsonArray("events")) {
                JsonObject e = ev.getAsJsonObject();
                if (e.get("kind").getAsString().equals("STREAK") && streakEvent == null) streakEvent = e;
                if (e.get("kind").getAsString().equals("STREAK_TRACK") && trackEvent == null) trackEvent = e;
            }
        }
        assertNotNull(streakEvent);
        assertEquals("single-frame-streak", streakEvent.get("category").getAsString());
        assertEquals(1, streakEvent.get("frameCount").getAsInt());
        assertTrue(streakEvent.getAsJsonArray("matches").toString().contains("meteor candidate"));
        assertNotNull(trackEvent);
        assertEquals("multi-frame-track", trackEvent.get("category").getAsString());
        assertEquals(2, trackEvent.get("frameCount").getAsInt());
        assertTrue(trackEvent.getAsJsonArray("matches").toString().contains("satellite candidate"));
        String html = Files.readString(result.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Single-frame streaks (meteor candidates)"));
        assertTrue(html.contains("Multi-frame tracks (satellites)"));
        assertTrue(html.contains("Multi-frame track (satellite candidate)"));
    }

    /** Screen-only writes the screening report and JSON and records no events. */
    @Test
    public void screenOnlySkipsDetection() throws Exception {
        File folder = temporary.newFolder("screen_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("screen_output");
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, true, null, true),
                null);
        assertTrue(result.screenOnly);
        JsonObject root = json(result.jsonFile);
        assertTrue(root.get("screenOnly").getAsBoolean());
        assertEquals(0, root.getAsJsonObject("counts").get("total").getAsInt());
        assertEquals(0, root.getAsJsonArray("eventFrames").size());
        String html = Files.readString(result.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("screen-only"));
        assertTrue(new File(out, "masks.png").isFile());
    }

    /** Excluded areas are read from the existing JSON format, listed and applied to detection. */
    @Test
    public void excludedAreasAreAppliedAndListed() throws Exception {
        File folder = temporary.newFolder("exclude_frames");
        SyntheticFixedCameraFolder.Injected injected = SyntheticFixedCameraFolder.write(folder, true);
        double minX = Math.min(injected.meteor[0], injected.meteor[2]);
        double maxX = Math.max(injected.meteor[0], injected.meteor[2]);
        double minY = Math.min(injected.meteor[1], injected.meteor[3]);
        double maxY = Math.max(injected.meteor[1], injected.meteor[3]);
        int x = (int) Math.floor(minX) - 4, y = (int) Math.floor(minY) - 4;
        int w = (int) Math.ceil(maxX - minX) + 8, h = (int) Math.ceil(maxY - minY) + 8;
        File exclude = new File(temporary.getRoot(), "excluded_areas.json");
        Files.writeString(exclude.toPath(), String.format(Locale.ROOT,
                "{\"version\":1,\"width\":%d,\"height\":%d,\"areas\":[{\"x\":%d,\"y\":%d,\"width\":%d,\"height\":%d}]}",
                SyntheticFixedCameraFolder.WIDTH, SyntheticFixedCameraFolder.HEIGHT, x, y, w, h), StandardCharsets.UTF_8);
        File out = temporary.newFolder("exclude_output");
        CameraSettings settings = new CameraSettings();
        settings.pointFlashesEnabled = true;
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, exclude, false, null, true,
                settings), null);
        JsonObject root = json(result.jsonFile);
        JsonArray areas = root.getAsJsonArray("excludedAreas");
        assertEquals(1, areas.size());
        assertEquals(x, areas.get(0).getAsJsonObject().get("x").getAsInt());
        assertEquals("the meteor inside the excluded rectangle should not be reported", 0, count(root, "STREAK"));
        assertTrue(count(root, "POINT_FLASH") >= 1);
    }

    /** A second run into a completed output folder is skipped unless --again is given. */
    @Test
    public void completedOutputIsReusedUnlessAgain() throws Exception {
        File folder = temporary.newFolder("reuse_frames");
        SyntheticFixedCameraFolder.write(folder, false);
        File out = temporary.newFolder("reuse_output");
        TransientRunResult first = TransientsService.run(new TransientRequest(folder, out, null, true, null, false), null);
        assertFalse(first.reused);
        TransientRunResult second = TransientsService.run(new TransientRequest(folder, out, null, true, null, false), null);
        assertTrue("a completed output folder should be reused", second.reused);
        TransientRunResult again = TransientsService.run(new TransientRequest(folder, out, null, true, null, true), null);
        assertFalse("--again should rerun", again.reused);
    }

    /** EXIF times, subseconds and exposures are read and the clock offset yields UTC time text. */
    @Test
    public void inventoryReadsExifAndAppliesClockOffset() throws Exception {
        File folder = temporary.newFolder("exif_frames");
        SyntheticFixedCameraFolder.write(folder, false);
        TransientInventory inventory = TransientInventory.scan(folder);
        assertEquals(SyntheticFixedCameraFolder.FRAME_COUNT, inventory.frames.size());
        TransientFrameInfo first = inventory.frames.get(0);
        assertEquals("EXIF DateTimeOriginal", first.timeSource);
        assertEquals(15000L, first.exposureMillis);
        assertEquals("EXIF ExposureTime", first.exposureSource);
        assertTrue(first.timeText(null).startsWith("2026-01-01T22:00:00"));
        assertTrue(first.timeText(7200.0).startsWith("2026-01-01T20:00:00"));
        assertTrue(first.timeText(7200.0).endsWith("Z"));
        assertEquals(1, inventory.formats.size());
        assertEquals("JPG", inventory.formats.get(0));
        File png = new File(folder, "extra.png");
        BufferedImage img = new BufferedImage(8, 6, BufferedImage.TYPE_BYTE_GRAY);
        ImageIO.write(img, "png", png);
        png.setLastModified(1_700_000_000_000L);
        TransientInventory inventory2 = TransientInventory.scan(folder);
        assertTrue(inventory2.frames.stream().anyMatch(f -> f.fileName.equals("extra.png")
                && f.timeSource.equals("file modification time")));
    }
}
