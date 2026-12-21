/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.transients.SavedFramesFixture;
import eu.startales.spacepixels.transients.SyntheticFixedCameraFolder;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Command-line tests for the direct fixed-camera {@code transients} command and its clock-offset
 * option parsing.
 */
public class TransientsCliTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** The output of one command. */
    private record Run(int exitCode, JsonObject json, String log) { }

    /** Runs the CLI and parses its JSON document. */
    private Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        int code = SpacePixelsCli.execute(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), unused -> null);
        String text = out.toString(StandardCharsets.UTF_8).trim();
        JsonObject json = text.startsWith("{") ? JsonParser.parseString(text).getAsJsonObject() : null;
        return new Run(code, json, err.toString(StandardCharsets.UTF_8));
    }

    /** The command runs directly on a folder, writes the report and JSON, and skips a completed output. */
    @Test public void transientsCommandWritesReportAndJson() throws Exception {
        File folder = temporary.newFolder("camera_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("transients_out");
        Run full = run("transients", folder.getPath(), "--output", out.getPath(), "--no-sensitivity");
        assertEquals(full.log + full.json, 0, full.exitCode);
        assertEquals("complete", full.json.get("status").getAsString());
        assertEquals(command("transients"), full.json.get("command").getAsString());
        File report = new File(full.json.get("reportFile").getAsString());
        File json = new File(full.json.get("jsonFile").getAsString());
        assertTrue(report.isFile());
        assertTrue(json.isFile());
        assertTrue(full.json.has("events"));
        assertTrue(full.json.getAsJsonObject("counts").has("STREAK"));
        Run skipped = run("transients", folder.getPath(), "--output", out.getPath(), "--no-sensitivity");
        assertEquals(skipped.log + skipped.json, 0, skipped.exitCode);
        assertEquals("skipped", skipped.json.get("status").getAsString());
        Run again = run("transients", folder.getPath(), "--output", out.getPath(), "--again", "--clock-offset", "+02:00", "--no-sensitivity");
        assertEquals(again.log + again.json, 0, again.exitCode);
        assertEquals("complete", again.json.get("status").getAsString());
        File reportFile = new File(again.json.get("reportFile").getAsString());
        String html = java.nio.file.Files.readString(reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("2026-01-01 20:00:00 UTC"));
        assertTrue(html.contains("+7200 s east of UTC"));
    }

    /** Detection kind options change the output and their defaults are recorded. */
    /** RAW frames converted in an earlier run are used without Siril; their folder is refused as the source. */
    @Test public void transientsUsesSavedConvertedFrames() throws Exception {
        File images = temporary.newFolder("saved_images");
        SyntheticFixedCameraFolder.write(images, true);
        File source = temporary.newFolder("saved_raw");
        File saved = SavedFramesFixture.saveFromImages(images, source);
        Run run = run("transients", source.getPath(), "--output", temporary.newFolder("saved_out").getPath(),
                "--no-sensitivity", "--save-converted-frames");
        assertEquals(run.log + run.json, 0, run.exitCode);
        assertEquals("complete", run.json.get("status").getAsString());
        assertTrue(run.log, run.log.contains("converted in an earlier run, in " + saved.getName()));

        Run refused = run("transients", saved.getPath(), "--no-sensitivity");
        assertEquals(refused.log + refused.json, CliException.INVALID_INPUT, refused.exitCode);
        assertTrue(refused.log + refused.json, (refused.log + refused.json).contains("converted by an earlier"));
    }

    @Test public void transientsKindAndThresholdOptions() throws Exception {
        File folder = temporary.newFolder("option_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("option_out");
        Run defaults = run("transients", folder.getPath(), "--output", out.getPath(), "--no-sensitivity");
        assertEquals(defaults.log + defaults.json, 0, defaults.exitCode);
        JsonObject saved = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(defaults.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject settings = saved.getAsJsonObject("settings");
        assertFalse(settings.get("pointFlashesEnabled").getAsBoolean());
        assertEquals(15.0, settings.get("pointFlashSigma").getAsDouble(), 0.0);
        assertEquals(6.0, settings.get("streakSigma").getAsDouble(), 0.0);
        assertEquals(15.0, settings.get("minStreakLengthPx").getAsDouble(), 0.0);
        assertEquals(0, saved.getAsJsonObject("counts").get("POINT_FLASH").getAsInt());
        assertTrue(saved.getAsJsonObject("counts").get("STREAK").getAsInt() >= 1);

        Run points = run("transients", folder.getPath(), "--output", out.getPath(), "--again",
                "--point-flashes", "on", "--point-flash-sigma", "15", "--no-sensitivity");
        assertEquals(points.log + points.json, 0, points.exitCode);
        assertTrue("point flashes option should add point events",
                points.json.getAsJsonObject("counts").get("POINT_FLASH").getAsInt() >= 1);
        JsonObject pointSaved = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(points.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue(pointSaved.getAsJsonObject("settings").get("pointFlashesEnabled").getAsBoolean());

        Run noStreaks = run("transients", folder.getPath(), "--output", out.getPath(), "--again",
                "--streaks", "off", "--streak-tracks", "off", "--dotted-trails", "off", "--no-sensitivity");
        assertEquals(noStreaks.log + noStreaks.json, 0, noStreaks.exitCode);
        assertEquals(0, noStreaks.json.getAsJsonObject("counts").get("STREAK").getAsInt());
        assertEquals(0, noStreaks.json.getAsJsonObject("counts").get("DOTTED_TRAIL").getAsInt());

        Run tooShort = run("transients", folder.getPath(), "--output", out.getPath(), "--again",
                "--min-streak-length", "500", "--no-sensitivity");
        assertEquals(tooShort.log + tooShort.json, 0, tooShort.exitCode);
        assertEquals(0, tooShort.json.getAsJsonObject("counts").get("STREAK").getAsInt());

        Run limits = run("transients", folder.getPath(), "--output", out.getPath(), "--again",
                "--dotted-trail-min-dots", "7", "--max-events-per-frame", "20", "--dot-chance-test", "on",
                "--no-sensitivity");
        assertEquals(limits.log + limits.json, 0, limits.exitCode);
        JsonObject limitsSaved = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(limits.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("settings");
        assertEquals(7, limitsSaved.get("dottedTrailMinDots").getAsInt());
        assertEquals(20, limitsSaved.get("maxEventsPerFrame").getAsInt());
        assertTrue(limitsSaved.get("dotChanceTest").getAsBoolean());
    }

    /** Auto-Tune options choose thresholds, report profiles and accept explicit threshold overrides. */
    @Test public void transientsAutoTuneOptions() throws Exception {
        File folder = temporary.newFolder("tune_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("tune_out");
        Run tuned = run("transients", folder.getPath(), "--output", out.getPath(), "--auto-tune", "medium",
                "--auto-tune-point-target", "4.5", "--no-sensitivity");
        assertEquals(tuned.log + tuned.json, 0, tuned.exitCode);
        assertTrue(tuned.json.has("autoTune"));
        JsonObject tune = tuned.json.getAsJsonObject("autoTune");
        assertEquals("MEDIUM", tune.get("level").getAsString());
        assertEquals(4.5, tune.get("pointTargetPerHour").getAsDouble(), 1e-9);
        assertTrue(tune.getAsJsonObject("chosenThresholds").has("STREAK"));
        assertTrue(tune.getAsJsonObject("measuredNullRates").has("POINT_FLASH"));
        JsonObject saved = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(tuned.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue(saved.has("autoTune"));
        assertTrue(saved.has("poorConditions"));

        Run override = run("transients", folder.getPath(), "--output", out.getPath(), "--again",
                "--auto-tune", "maximum", "--streak-sigma", "7.25", "--no-sensitivity");
        assertEquals(override.log + override.json, 0, override.exitCode);
        JsonObject savedOverride = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(override.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals(7.25, savedOverride.getAsJsonObject("settings").get("streakSigma").getAsDouble(), 1e-9);

        Run off = run("transients", folder.getPath(), "--output", out.getPath(), "--again", "--auto-tune", "off", "--no-sensitivity");
        assertEquals(off.log + off.json, 0, off.exitCode);
        assertFalse(off.json.has("autoTune"));
    }

    /** Sensitivity is on by default with or without Auto-Tune; --no-sensitivity skips it and says so. */
    @Test public void transientsSensitivityDefaultAndNoSensitivity() throws Exception {
        File folder = temporary.newFolder("sensitivity_frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("sensitivity_out");
        Run off = run("transients", folder.getPath(), "--output", out.getPath(), "--auto-tune", "medium",
                "--no-sensitivity");
        assertEquals(off.log + off.json, 0, off.exitCode);
        JsonObject offTune = off.json.getAsJsonObject("autoTune");
        assertEquals("MEDIUM", offTune.get("level").getAsString());
        assertFalse(offTune.get("sensitivityMeasured").getAsBoolean());
        JsonObject offSaved = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(off.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertFalse(offSaved.getAsJsonObject("autoTune").get("sensitivityMeasured").getAsBoolean());
        assertTrue(offSaved.getAsJsonObject("autoTune").get("sensitivity").isJsonNull());
        String offHtml = java.nio.file.Files.readString(java.nio.file.Path.of(off.json.get("reportFile").getAsString()),
                StandardCharsets.UTF_8);
        assertTrue(offHtml.contains("Sensitivity not measured"));

        Run fixed = run("transients", folder.getPath(), "--output", out.getPath(), "--again");
        assertEquals(fixed.log + fixed.json, 0, fixed.exitCode);
        JsonObject fixedTune = fixed.json.getAsJsonObject("autoTune");
        assertTrue(fixedTune.get("level").isJsonNull());
        assertTrue(fixedTune.get("sensitivityMeasured").getAsBoolean());
        JsonObject fixedSaved = JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of(fixed.json.get("jsonFile").getAsString()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject sensitivity = fixedSaved.getAsJsonObject("autoTune").getAsJsonObject("sensitivity");
        assertEquals(50, sensitivity.getAsJsonObject("meteor").getAsJsonObject("injected").get("12").getAsInt());
        String fixedHtml = java.nio.file.Files.readString(java.nio.file.Path.of(fixed.json.get("reportFile").getAsString()),
                StandardCharsets.UTF_8);
        assertTrue(fixedHtml.contains("Sensitivity at fixed thresholds"));
    }

    /** Screen-only and invalid input are reported with the CLI conventions. */
    @Test public void transientsScreenOnlyAndInvalidInput() throws Exception {
        File folder = temporary.newFolder("screen_only");
        SyntheticFixedCameraFolder.write(folder, true);
        Run screen = run("transients", folder.getPath(), "--screen-only");
        assertEquals(screen.log + screen.json, 0, screen.exitCode);
        assertEquals("screen-only", screen.json.get("status").getAsString());
        File out = new File(screen.json.get("outputFolder").getAsString());
        assertTrue(out.getName().startsWith("transients_"));
        assertTrue(new File(out, "transient_report.html").isFile());
        assertTrue(new File(out, "transients.json").isFile());
        Run missing = run("transients", new File(temporary.getRoot(), "missing").getPath(), "--output",
                new File(temporary.getRoot(), "x").getPath());
        assertEquals(CliException.INVALID_INPUT, missing.exitCode);
        assertTrue(missing.json.get("problem").getAsString().contains("not found"));
        Run noFolder = run("transients");
        assertEquals(CliException.INVALID_INPUT, noFolder.exitCode);
        Run badOffset = run("transients", folder.getPath(), "--clock-offset", "tomorrow");
        assertEquals(CliException.INVALID_INPUT, badOffset.exitCode);
        Run badExclude = run("transients", folder.getPath(), "--exclude", new File(temporary.getRoot(), "none.json").getPath());
        assertEquals(CliException.INVALID_INPUT, badExclude.exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--streaks", "maybe").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--streak-sigma", "0").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--min-streak-length", "-1").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--dotted-trail-min-dots", "2").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--dotted-trail-min-dots", "5.5").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--max-events-per-frame", "0").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--dot-chance-test", "yes").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--auto-tune", "max").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("transients", folder.getPath(), "--auto-tune-point-target", "-1").exitCode);
    }

    /** Clock offsets parse as east-of-UTC seconds. */
    @Test public void clockOffsetParsing() {
        assertEquals(null, TransientSteps.clockOffset(null));
        assertEquals(0.0, TransientSteps.clockOffset("Z"), 0.0);
        assertEquals(7200.0, TransientSteps.clockOffset("+02:00"), 0.0);
        assertEquals(-19800.0, TransientSteps.clockOffset("-05:30"), 0.0);
        assertEquals(3600.0, TransientSteps.clockOffset("+01"), 0.0);
        try {
            TransientSteps.clockOffset("+25:00");
            throw new AssertionError("expected rejection");
        } catch (CliException expected) {
            assertEquals(CliException.INVALID_INPUT, expected.exitCode());
        }
    }

    /** Returns the command field expected in the JSON document. */
    private static String command(String name) {
        return name;
    }
}
