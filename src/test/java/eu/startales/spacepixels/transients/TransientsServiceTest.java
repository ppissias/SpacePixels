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
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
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
        File suggested = new File(out, "suggested_excluded_areas.json");
        assertTrue(suggested.isFile());
        assertEquals(suggested.getAbsolutePath(), result.suggestedExclusionsFile.getAbsolutePath());
        JsonObject suggestionRoot = json(suggested);
        assertEquals(SyntheticFixedCameraFolder.WIDTH, suggestionRoot.get("width").getAsInt());
        assertEquals(SyntheticFixedCameraFolder.HEIGHT, suggestionRoot.get("height").getAsInt());
        assertTrue(suggestionRoot.getAsJsonArray("areas").isJsonArray());
        assertEquals(suggested.getName(), root.get("suggestedExcludedAreas").getAsString());
        assertTrue(root.getAsJsonArray("persistentPlaces").isJsonArray());
        String html = Files.readString(result.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Meteor Watch"));
        assertTrue(html.contains("Suggested exclusions"));
        assertTrue(html.contains("Open full-size viewable copy"));
        assertTrue(html.contains("Original file"));
        assertTrue(html.contains("E1"));
        assertTrue(html.contains("transient_report.css"));
        assertPicturesAreFree(out, root);
        assertReportLayout(out, html, root);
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

    /** Nothing is drawn on the cut-outs and full frames: they are grey, while every outline has a colour. */
    private static void assertPicturesAreFree(File out, JsonObject root) throws Exception {
        int checked = 0;
        for (var frame : root.getAsJsonArray("eventFrames")) {
            for (var event : frame.getAsJsonObject().getAsJsonArray("events")) {
                JsonObject images = event.getAsJsonObject().getAsJsonObject("images");
                for (String name : List.of("before", "event", "after", "frameView", "frameThumbnail")) {
                    if (images.get(name).isJsonNull()) continue;
                    java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new File(out, images.get(name).getAsString()));
                    for (int y = 0; y < image.getHeight(); y++) {
                        for (int x = 0; x < image.getWidth(); x++) {
                            int rgb = image.getRGB(x, y), r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                            if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 6) {
                                throw new AssertionError(images.get(name) + " has a mark at " + x + ", " + y);
                            }
                        }
                    }
                    checked++;
                }
                JsonObject cutout = images.getAsJsonObject("cutout");
                java.awt.image.BufferedImage picture = javax.imageio.ImageIO.read(new File(out, images.get("event").getAsString()));
                assertEquals(cutout.get("width").getAsInt(), picture.getWidth());
                assertEquals(cutout.get("height").getAsInt(), picture.getHeight());
            }
        }
        assertTrue("pictures checked: " + checked, checked >= 12);
    }

    /** Results come before the folded details, every table scrolls, and every event has its outlines and frame page. */
    private static void assertReportLayout(File out, String html, JsonObject root) throws Exception {
        assertEquals("every table is in a box that scrolls", html.split("<table", -1).length,
                html.split("<div class='scroll-box compact-table-box'><table><thead>", -1).length);
        int previous = -1;
        for (String section : List.of("class='report-toolbar'", "id='overview'", "id='map'", "id='streaks'", "id='flashes'",
                "<details class='report-group' id='screening'", "<details class='report-group' id='suggested-exclusions'",
                "<details class='report-group' id='run'")) {
            int at = html.indexOf(section);
            assertTrue(section + " at " + at, at > previous);
            previous = at;
        }
        for (String control : List.of("report-previous", "report-finding-select", "report-next", "report-outlines", "report-pixels",
                "report-theme", "report-text-size")) {
            assertEquals(control, 2, html.split("id='" + control + "'", -1).length);
        }
        String framePage = Files.readString(new File(out, "frame_view.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(framePage.contains("id='frame-pixels'"));
        assertTrue(framePage.contains("id='report-pixels'"));
        assertEquals(html.split("class='cutout event-frame'", -1).length,
                html.split("class='detected-pixels'", -1).length);
        String data = framePage.substring(framePage.indexOf('[', framePage.indexOf("id='frame-data'")));
        var frames = com.google.gson.JsonParser.parseString(data.substring(0, data.indexOf("</script>"))).getAsJsonArray();
        for (var frame : root.getAsJsonArray("eventFrames")) {
            JsonObject shown = null;
            for (var f : frames) if (f.getAsJsonObject().get("frame").equals(frame.getAsJsonObject().get("frame"))) shown = f.getAsJsonObject();
            assertNotNull(shown);
            for (var part : shown.getAsJsonArray("events")) {
                assertTrue(part.getAsJsonObject().get("pixels").getAsString().startsWith("M"));
            }
            assertTrue(new File(out, shown.get("view").getAsString()).isFile());
            for (var event : frame.getAsJsonObject().getAsJsonArray("events")) {
                String id = event.getAsJsonObject().get("id").getAsString();
                assertTrue(id, shown.getAsJsonArray("events").toString().contains("\"id\":\"" + id + "\""));
                assertTrue(id, html.contains("id='outline-" + id.toLowerCase(java.util.Locale.ROOT) + "'"));
                assertTrue(id, html.contains("href='frame_view.html#frame=" + event.getAsJsonObject().getAsJsonObject("images").get("frame").getAsInt()
                        + "&amp;event=" + id + "'"));
            }
        }
        String style = Files.readString(new File(out, "transient_report.css").toPath(), StandardCharsets.UTF_8);
        assertTrue("the detection report's styles come first", style.indexOf("--sp-page:") < style.indexOf(".scroll-box.compact-table-box")
                && style.indexOf(".scroll-box.compact-table-box") < style.indexOf(".marked:hover .marks"));
        String script = Files.readString(new File(out, "transient_report.js").toPath(), StandardCharsets.UTF_8);
        assertTrue(script.contains("report-toolbar.js") && script.contains("spacepixels.transients.outlines"));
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
        assertTrue(html.contains("Dots in a dotted trail") && html.contains("at least 3"));
        assertTrue(html.contains("Chance test for dots"));
        assertTrue(html.contains("Most events in a frame") && html.contains("50 (a frame with more reports none)"));
        assertFalse("the chance test is off by default", settings.get("dotChanceTest").getAsBoolean());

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
        assertTrue(html.contains("Night highlights"));
        assertTrue(html.contains("blink-pick"));
        assertTrue(root.getAsJsonArray("highlights").size() > 0);
        assertEquals(2, trackEvent.getAsJsonArray("observations").size());
        assertTrue(streakEvent.getAsJsonArray("observations").get(0).getAsJsonObject()
                .getAsJsonObject("evidence").get("contrast").getAsDouble() > 2);
        var selected = FixedCameraAutoTune.filterEvents(result.events,
                java.util.Map.of("STREAK", 6.0, "STREAK_TRACK", 10000.0, "DOTTED_TRAIL", 6.0, "POINT_FLASH", 15.0),
                result.settings);
        assertTrue(selected.stream().noneMatch(e -> e.kind.name().equals("STREAK_TRACK")));
        assertTrue(result.events.stream().flatMap(e -> e.observations.stream())
                .anyMatch(part -> part.kind.name().equals("STREAK") && selected.contains(part)));
        assertTrue(html.contains("Single-frame streaks (meteor candidates)"));
        assertTrue(html.contains("Multi-frame tracks (satellite candidates)"));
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

    /** Auto-Tune reports profiles, chosen thresholds, measured null rates and sensitivity in JSON and HTML. */
    @Test
    public void autoTuneReportsProfilesNullRatesAndSensitivity() throws Exception {
        File folder = temporary.newFolder("autotune_frames");
        SyntheticFixedCameraFolder.write(folder, false, false);
        File out = temporary.newFolder("autotune_output");
        CameraSettings settings = new CameraSettings();
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, false, null, true,
                settings, AutoTuneProfile.LOW, null, false, false, false, false), null);
        JsonObject root = json(result.jsonFile);
        assertTrue("autoTune object should be present", root.has("autoTune"));
        JsonObject tune = root.getAsJsonObject("autoTune");
        assertEquals("LOW", tune.get("level").getAsString());
        assertEquals(0.25, tune.get("pointTargetPerHour").getAsDouble(), 1e-9);
        assertTrue("should sample clean frames", tune.get("sampledFrames").getAsInt() > 0);
        JsonObject chosen = tune.getAsJsonObject("chosenThresholds");
        for (String kind : List.of("STREAK", "STREAK_TRACK", "DOTTED_TRAIL", "POINT_FLASH")) {
            assertTrue("chosen thresholds should contain " + kind, chosen.has(kind));
            assertTrue(tune.getAsJsonObject("measuredNullRatesPerHour").has(kind));
            assertTrue(tune.getAsJsonObject("measuredNullCounts").has(kind));
            assertTrue("measured rates should be maps", tune.has("profiles"));
        }
        JsonObject profiles = tune.getAsJsonObject("profiles");
        assertEquals(4, profiles.keySet().size());
        for (String level : List.of("LOW", "MEDIUM", "HIGH", "MAXIMUM")) {
            assertTrue(profiles.has(level));
            assertTrue(profiles.getAsJsonObject(level).getAsJsonObject("thresholds").has("STREAK"));
        }
        JsonObject sensitivity = tune.getAsJsonObject("sensitivity");
        for (String type : List.of("meteor", "satellite", "point_flash")) {
            assertTrue(sensitivity.has(type));
            JsonObject st = sensitivity.getAsJsonObject(type);
            assertEquals(50, st.getAsJsonObject("injected").get("12").getAsInt());
            assertTrue(st.getAsJsonObject("recovered").has("12"));
            assertTrue(st.getAsJsonObject("recoveredFraction").has("12"));
            assertEquals(2, st.getAsJsonObject("confidenceInterval90").getAsJsonArray("12").size());
            assertTrue(st.getAsJsonObject("mergedWithReal").has("12"));
            assertTrue(st.getAsJsonObject("wrongKind").has("12"));
            assertTrue(st.getAsJsonObject("missed").has("12"));
        }
        JsonObject settingsJson = root.getAsJsonObject("settings");
        assertEquals("applied streak threshold should match Auto-Tune", chosen.get("STREAK").getAsDouble(),
                settingsJson.get("streakSigma").getAsDouble(), 1e-9);
        assertEquals("applied point threshold should match Auto-Tune", chosen.get("POINT_FLASH").getAsDouble(),
                settingsJson.get("pointFlashSigma").getAsDouble(), 1e-9);
        assertNotNull(result.autoTune);
        var saved = FixedCameraStore.inspect(folder, new int[0][]);
        assertEquals(null, saved.problem());
        assertFalse(saved.hasCandidates());
        assertEquals(result.autoTune.injectionRecovered, saved.saved().result().injectionRecovered);
        assertEquals(result.autoTune.profileSigmas, saved.saved().result().profileSigmas);
        String html = Files.readString(result.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Auto-Tune"));
        assertTrue(html.contains("Injected sensitivity"));
        assertTrue(html.contains("Profiles (estimated null rates at chosen thresholds)"));
        JsonObject autoFromCli = tune;
        assertTrue(autoFromCli.has("poorConditionSharePercent"));
    }

    /** An explicit sigma option overrides Auto-Tune for that kind while the others are tuned. */
    @Test
    public void explicitSigmaOverridesAutoTuneForThatKind() throws Exception {
        File folder = temporary.newFolder("autotune_override_frames");
        SyntheticFixedCameraFolder.write(folder, false, false);
        File out = temporary.newFolder("autotune_override_output");
        CameraSettings settings = new CameraSettings();
        settings.streakSigma = 9.5;
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, false, null, true,
                settings, AutoTuneProfile.MAXIMUM, 2.5, true, false, false, false), null);
        JsonObject root = json(result.jsonFile);
        JsonObject tune = root.getAsJsonObject("autoTune");
        assertEquals(2.5, tune.get("pointTargetPerHour").getAsDouble(), 1e-9);
        assertEquals(9.5, root.getAsJsonObject("settings").get("streakSigma").getAsDouble(), 1e-9);
        assertTrue(tune.get("notes").toString().contains("Explicit sigma for STREAK overrides Auto-Tune"));
    }

    /** Events on screening-flagged poor-condition frames go to their own counts and section, not the main counts. */
    @Test
    public void poorConditionEventsAreSeparatedFromMainCounts() throws Exception {
        File folder = temporary.newFolder("poor_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File frame = new File(folder, String.format("frame_%04d.jpg", SyntheticFixedCameraFolder.METEOR_FRAME));
        BufferedImage image = ImageIO.read(frame);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                int r = Math.min(255, ((rgb >> 16) & 255) + 30);
                int g = Math.min(255, ((rgb >> 8) & 255) + 30);
                int b = Math.min(255, (rgb & 255) + 30);
                image.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        SyntheticFixedCameraFolder.writeJpegWithExif(frame, image,
                java.time.LocalDateTime.of(2026, 1, 1, 22, 0, 0)
                        .plusSeconds(SyntheticFixedCameraFolder.METEOR_FRAME * SyntheticFixedCameraFolder.CADENCE_MILLIS / 1000L),
                0, 15, 1);
        File out = temporary.newFolder("poor_output");
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, false, null, true),
                null);
        JsonObject root = json(result.jsonFile);
        JsonObject poor = root.getAsJsonObject("poorConditions");
        assertTrue("poor-condition frames should be recorded", poor.get("frames").getAsInt() >= 1);
        assertTrue("poor-condition events should exist", poor.getAsJsonObject("counts").get("total").getAsInt() >= 1);
        assertTrue("poor-condition streaks should exist", poor.getAsJsonObject("counts").get("STREAK").getAsInt() >= 1);
        JsonObject poorEvent = null;
        for (var fe : root.getAsJsonArray("eventFrames")) {
            if (fe.getAsJsonObject().get("frame").getAsInt() != SyntheticFixedCameraFolder.METEOR_FRAME) continue;
            for (var ev : fe.getAsJsonObject().getAsJsonArray("events")) {
                if (ev.getAsJsonObject().get("kind").getAsString().equals("STREAK")) poorEvent = ev.getAsJsonObject();
            }
        }
        assertNotNull("meteor on the bright frame should still be kept", poorEvent);
        assertTrue("event JSON should flag poor conditions", poorEvent.get("poorConditions").getAsBoolean());
        assertTrue("main STREAK count should exclude the poor-condition meteor",
                count(root, "STREAK") < poor.getAsJsonObject("counts").get("STREAK").getAsInt() + 1);
        String html = Files.readString(result.reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue("poor-condition events are folded in their own group",
                html.contains("<details class='report-group' id='poor-conditions'><summary>Poor-condition events ("));
        assertTrue(html.contains("are not in the main counts"));
        assertTrue(html.contains(" · poor conditions</div>"));
    }

    /** A folder mixing frame sizes is refused after decoding, before screening or detection. */
    @Test
    public void mixedFrameSizesAreRefused() throws Exception {
        File folder = temporary.newFolder("mixed_sizes");
        ImageIO.write(new BufferedImage(32, 24, BufferedImage.TYPE_BYTE_GRAY), "jpg", new File(folder, "a.jpg"));
        ImageIO.write(new BufferedImage(16, 12, BufferedImage.TYPE_BYTE_GRAY), "jpg", new File(folder, "b.jpg"));
        File out = temporary.newFolder("mixed_sizes_out");
        try {
            TransientsService.run(new TransientRequest(folder, out, null, false, null, true), null);
            throw new AssertionError("mixed frame sizes should be refused");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("Mixed frame sizes"));
            assertTrue(expected.getMessage(), expected.getMessage().contains("32x24 JPEG (a.jpg)"));
            assertTrue(expected.getMessage(), expected.getMessage().contains("16x12 JPEG (b.jpg)"));
            assertTrue(expected.getMessage(), expected.getMessage()
                    .contains("Use only the largest set (1 frame 32x24 JPEG), excluding the other 1 frame"));
        }
    }

    /** A folder mixing file types of one size is also refused. */
    @Test
    public void mixedFrameTypesAreRefused() throws Exception {
        File folder = temporary.newFolder("mixed_types");
        ImageIO.write(new BufferedImage(32, 24, BufferedImage.TYPE_BYTE_GRAY), "jpg", new File(folder, "a.jpg"));
        ImageIO.write(new BufferedImage(32, 24, BufferedImage.TYPE_BYTE_GRAY), "png", new File(folder, "b.png"));
        File out = temporary.newFolder("mixed_types_out");
        try {
            TransientsService.run(new TransientRequest(folder, out, null, false, null, true), null);
            throw new AssertionError("mixed frame types should be refused");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("Mixed frame sizes or types"));
            assertTrue(expected.getMessage(), expected.getMessage().contains("32x24 JPEG (a.jpg)"));
            assertTrue(expected.getMessage(), expected.getMessage().contains("32x24 PNG (b.png)"));
        }
    }

    /** Excluded file names leave the smaller sets out, so the largest set runs and lists them as skipped. */
    @Test
    public void excludedFileNamesRunOnlyTheLargestSet() throws Exception {
        File folder = temporary.newFolder("mixed_excluded");
        SyntheticFixedCameraFolder.write(folder, false);
        File extra = new File(folder, "small_extra.jpg");
        ImageIO.write(new BufferedImage(160, 120, BufferedImage.TYPE_BYTE_GRAY), "jpg", extra);
        File out = temporary.newFolder("mixed_excluded_out");
        TransientRunResult result = TransientsService.run(new TransientRequest(folder, out, null, true, null, true,
                new CameraSettings(), null, null, false, false, false, false, null, false, false,
                java.util.Set.of("small_extra.jpg")), null);
        assertEquals(SyntheticFixedCameraFolder.FRAME_COUNT, result.inventory.frames.size());
        assertTrue(result.inventory.skippedFiles.toString(),
                result.inventory.skippedFiles.contains("small_extra.jpg (excluded: other frame size or type)"));
        JsonObject root = json(result.jsonFile);
        assertEquals(SyntheticFixedCameraFolder.FRAME_COUNT,
                root.getAsJsonObject("frames").get("count").getAsInt());
        assertTrue(root.getAsJsonObject("frames").get("skippedFiles").toString()
                .contains("small_extra.jpg (excluded: other frame size or type)"));
    }

    /** Runs stop at the right edge, even if the next pixel has the next linear index. */
    @Test
    public void pixelRows() {
        assertEquals("M8 0h2v1h-2zM0 1h1v1h-1zM4 1h1v1h-1z",
                TransientReportPage.pixelPath(new int[]{8, 9, 10, 14}, 10));
        assertEquals("", TransientReportPage.pixelPath(new int[0], 10));
    }

    /** Regeneration applies the original broad-pass filter, with no second detection or tuning. */
    @Test
    public void savedCandidatesReproduceTheReportAndRejectChangedInputs() throws Exception {
        File folder = temporary.newFolder("reuse");
        SyntheticFixedCameraFolder.write(folder, true);
        CameraSettings settings = new CameraSettings();
        settings.streakSigma = 7.5;
        var request = new TransientRequest(folder, null, null, false, null, false, settings,
                AutoTuneProfile.MEDIUM, null, true, false, false, false, null, false, false);
        var original = TransientsService.run(request.withStorage(
                new TransientRequest.Storage(true, false, false, null)), null);
        var inspection = FixedCameraStore.inspect(folder, new int[0][]);
        assertTrue(inspection.problem(), inspection.hasCandidates());
        var saved = inspection.saved();
        var options = new TransientRequest.Storage(false, true, true, saved.id());
        List<String> log = new ArrayList<>();
        var copy = TransientsService.run(request.withStorage(options), log::add);
        assertEquals(0, copy.screeningMillis);
        assertEquals(null, copy.autoTune);
        assertFalse(original.outputFolder.equals(copy.outputFolder));
        assertTrue(log.stream().noneMatch(line -> line.startsWith("Detection") || line.startsWith("Screening")));
        for (String key : List.of("eventFrames", "counts", "screening", "highlights", "poorConditions", "settings")) {
            assertEquals(key, json(original.jsonFile).get(key), json(copy.jsonFile).get(key));
        }
        assertEquals(7.5, copy.settings.streakSigma, 0);
        assertTrue(Files.readString(copy.reportFile.toPath()).contains("<path d='M"));
        var summary = new File(folder, FixedCameraStore.FILE_NAME).toPath();
        String current = Files.readString(summary);
        var legacy = json(summary.toFile());
        legacy.addProperty("version", 1);
        Files.writeString(summary, legacy.toString());
        var old = FixedCameraStore.inspect(folder, new int[0][]);
        assertEquals(saved.result().profileSigmas, old.saved().result().profileSigmas);
        assertFalse(old.hasCandidates());
        org.junit.Assert.assertThrows(IllegalArgumentException.class,
                () -> TransientsService.run(request.withStorage(options), null));
        Files.writeString(summary, current);
        var manual = settings.copy();
        manual.streakSigma = 6;
        manual.streakTracksEnabled = false;
        manual.maxEventsPerFrame = 2;
        var high = new TransientRequest(folder, null, null, false, null, false, manual,
                AutoTuneProfile.HIGH, null, true, false, false, false, null, false, true);
        var edited = TransientsService.run(high.withStorage(options), null);
        assertEquals(6, edited.settings.streakSigma, 0);
        assertEquals(saved.result().profileSigmas.get("HIGH").get("STREAK_TRACK"), edited.settings.streakTrackSigma, 0);
        assertTrue(edited.events.stream().noneMatch(e -> e.kind.name().equals("STREAK_TRACK")));
        assertEquals(saved.id(), FixedCameraStore.inspect(folder, new int[0][]).saved().id());
        assertNotNull(FixedCameraStore.inspect(folder, new int[][]{{0, 0, 8, 8}}).problem());
        assertNotNull(saved.mismatch(settings, java.util.Set.of("changed.jpg"), null));
        assertNotNull(saved.mismatch(settings, java.util.Set.of(), 3.0));
        manual.dotChanceTest = !manual.dotChanceTest;
        assertNotNull(saved.mismatch(manual, java.util.Set.of(), null));
        high.cameraSettings.streakSigma = 5;
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> TransientsService.run(high.withStorage(options), null));
        Files.writeString(TransientCandidates.file(folder).toPath(), "truncated");
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> TransientsService.run(request.withStorage(options), null));
        var rerun = TransientsService.run(request.withStorage(
                new TransientRequest.Storage(false, true, false, saved.id())), null);
        assertEquals(json(original.jsonFile).get("eventFrames"), json(rerun.jsonFile).get("eventFrames"));
        Files.writeString(new File(folder, "new.jpg").toPath(), "changed");
        assertNotNull(FixedCameraStore.inspect(folder, new int[0][]).problem());
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> TransientsService.run(request.withStorage(options), null));
    }

    /**
     * Auto-Tune on its own leaves only its results beside the frames, and the report written from them is the one a
     * single run gives. The counts shown for each profile are those of its report.
     */
    @Test
    public void autoTuneAloneThenTheReportEqualsOneRun() throws Exception {
        File folder = temporary.newFolder("two_steps"), together = temporary.newFolder("one_run");
        SyntheticFixedCameraFolder.write(folder, true);
        for (File frame : folder.listFiles()) {
            File copy = new File(together, frame.getName());
            Files.copy(frame.toPath(), copy.toPath());
            assertTrue(copy.setLastModified(frame.lastModified()));
        }
        java.util.Set<String> before = java.util.Set.of(folder.list());
        var request = new TransientRequest(folder, null, null, false, null, false, new CameraSettings(),
                AutoTuneProfile.MEDIUM, null, false, false, false, false, null, false, false);
        List<String> log = new ArrayList<>();
        var tuned = TransientsService.run(request.withStorage(TransientRequest.Storage.TUNE_ONLY), log::add);
        assertEquals(null, tuned.outputFolder);
        assertEquals(null, tuned.reportFile);
        assertNotNull(tuned.autoTune);
        assertTrue(log.toString(), log.stream().noneMatch(line -> line.startsWith("Writing the report")));
        var added = new java.util.TreeSet<>(List.of(folder.list()));
        added.removeAll(before);
        assertEquals(new java.util.TreeSet<>(List.of(FixedCameraStore.FILE_NAME, TransientCandidates.file(folder).getName())), added);

        var saved = FixedCameraStore.inspect(folder, new int[0][]).saved();
        var single = TransientsService.run(new TransientRequest(together, null, null, false, null, false,
                new CameraSettings(), AutoTuneProfile.MEDIUM, null, false, false, false, false, null, false, false), null);
        for (AutoTuneProfile profile : AutoTuneProfile.values()) {
            CameraSettings settings = new CameraSettings();
            settings.pointFlashesEnabled = profile == AutoTuneProfile.HIGH;
            FixedCameraStore.apply(settings, saved.result().profileSigmas.get(profile.name()));
            var report = TransientsService.run(new TransientRequest(folder, null, null, false, null, false, settings,
                    profile, null, true, true, true, true, null, false, false).withStorage(
                    new TransientRequest.Storage(false, true, true, saved.id())), null);
            var counts = report.countsByKind();
            for (var kind : counts.keySet()) {
                if (!FixedCameraStore.enabled(settings, kind)) continue;
                assertEquals(profile + " " + kind, counts.get(kind), saved.profileEvents().get(profile.name()).get(kind.name()));
            }
            assertEquals(saved.id(), report.savedAutoTune.id());
            assertTrue(report.savedCalibration, report.savedCalibration.startsWith(profile.displayName() + " thresholds after"));
            var written = json(report.jsonFile);
            assertFalse("not tuned by this run", written.has("autoTune"));
            assertEquals(saved.ranAt(), written.getAsJsonObject("savedAutoTune").get("ranAt").getAsString());
            String html = Files.readString(report.reportFile.toPath());
            assertTrue(html.contains("The measurements below are from that run."));
            if (profile != AutoTuneProfile.MEDIUM) continue;
            for (String key : List.of("eventFrames", "counts", "screening", "highlights", "poorConditions", "settings")) {
                assertEquals(key, json(single.jsonFile).get(key), written.get(key));
            }
        }
    }

    /** The point-flash target follows each profile unless one was given for all of them. */
    @Test
    public void everyProfileHasItsOwnPointFlashTarget() throws Exception {
        File folder = temporary.newFolder("targets");
        SyntheticFixedCameraFolder.write(folder, false, false);
        for (Double given : new Double[]{null, 2.0}) {
            var tuned = TransientsService.run(new TransientRequest(folder, null, null, false, null, false,
                    new CameraSettings(), AutoTuneProfile.LOW, given, false, false, false, false, null, false, false)
                    .withStorage(TransientRequest.Storage.TUNE_ONLY), null).autoTune;
            assertEquals(given == null ? 0.25 : 2, tuned.profileTargets.get("LOW").get("POINT_FLASH"), 0);
            assertEquals(given == null ? 10 : 2, tuned.profileTargets.get("MAXIMUM").get("POINT_FLASH"), 0);
        }
    }

    /** A storage failure leaves the report intact, and a missing candidate archive still allows calibration reuse. */
    @Test
    public void candidateWriteFailureKeepsTheCalibrationAndReport() throws Exception {
        File folder = temporary.newFolder("partial_save");
        SyntheticFixedCameraFolder.write(folder, false, false);
        File obstacle = TransientCandidates.file(folder);
        assertTrue(obstacle.mkdir());
        Files.writeString(new File(obstacle, "keep").toPath(), "occupied");
        var request = new TransientRequest(folder, null, null, false, null, false, new CameraSettings(),
                AutoTuneProfile.MEDIUM, null, false, false, false, false, null, false, false);
        var run = TransientsService.run(request.withStorage(
                new TransientRequest.Storage(true, false, false, null)), null);
        assertTrue(run.reportFile.isFile());
        assertNotNull(run.storageWarning);
        var check = FixedCameraStore.inspect(folder, new int[0][]);
        assertEquals(null, check.problem());
        assertFalse(check.hasCandidates());
        assertEquals(run.autoTune.profileSigmas, check.saved().result().profileSigmas);
        Files.writeString(new File(folder, FixedCameraStore.FILE_NAME).toPath(), "{");
        assertNotNull(FixedCameraStore.inspect(folder, new int[0][]).problem());
    }
}
