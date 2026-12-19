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
        Run full = run("transients", folder.getPath(), "--output", out.getPath());
        assertEquals(full.log + full.json, 0, full.exitCode);
        assertEquals("complete", full.json.get("status").getAsString());
        assertEquals(command("transients"), full.json.get("command").getAsString());
        File report = new File(full.json.get("reportFile").getAsString());
        File json = new File(full.json.get("jsonFile").getAsString());
        assertTrue(report.isFile());
        assertTrue(json.isFile());
        assertTrue(full.json.has("events"));
        assertTrue(full.json.getAsJsonObject("counts").has("STREAK"));
        Run skipped = run("transients", folder.getPath(), "--output", out.getPath());
        assertEquals(skipped.log + skipped.json, 0, skipped.exitCode);
        assertEquals("skipped", skipped.json.get("status").getAsString());
        Run again = run("transients", folder.getPath(), "--output", out.getPath(), "--again", "--clock-offset", "+02:00");
        assertEquals(again.log + again.json, 0, again.exitCode);
        assertEquals("complete", again.json.get("status").getAsString());
        File reportFile = new File(again.json.get("reportFile").getAsString());
        String html = java.nio.file.Files.readString(reportFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("2026-01-01T20:00:00"));
        assertTrue(html.contains("+7200 s east of UTC"));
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
