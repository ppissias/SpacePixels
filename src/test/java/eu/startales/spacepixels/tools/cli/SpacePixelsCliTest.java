package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * The command line's workspace: sessions are found in the root's subfolders, duplicates and output folders are left
 * out, steps skip what they need not do, and every command prints one JSON document with its exit code. Commands
 * that need Siril or online services are checked on real data, not here.
 */
public class SpacePixelsCliTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** The output of one command: its JSON document and exit code. */
    private record Run(int exitCode, JsonObject json, String log) { }

    private Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        int code = SpacePixelsCli.execute(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), unused -> null);
        String text = out.toString(StandardCharsets.UTF_8).trim();
        JsonObject json = text.startsWith("{") ? JsonParser.parseString(text).getAsJsonObject() : null;
        return new Run(code, json, err.toString(StandardCharsets.UTF_8));
    }

    /**
     * A root with a prepared session (frame_*.fit), raw copies of the same exposures (duplicates of the prepared one)
     * and folders that are not sessions.
     */
    private File workspace() throws Exception {
        File root = temporary.newFolder("root");
        Path rootPath = root.toPath();
        SyntheticDatasetFactory.createMono16FitsSequence(rootPath, "prepared", 5);
        for (String raw : new String[]{"raw", "raw_copy"}) {
            Path folder = Files.createDirectories(rootPath.resolve(raw));
            try (var frames = Files.list(rootPath.resolve("prepared"))) {
                for (Path frame : frames.toList()) Files.copy(frame, folder.resolve("img_" + frame.getFileName().toString().substring(6)));
            }
        }
        SyntheticDatasetFactory.createMono16FitsSequence(rootPath.resolve("raw"), "_16bit_converted", 2);
        SyntheticDatasetFactory.createMono16FitsSequence(rootPath, "dq_masks", 1);
        Files.createDirectories(rootPath.resolve("empty"));
        return root;
    }

    /** A session that shares only its first exposure with another is a visit of its own, not a duplicate. */
    @Test public void aSessionWithExposuresOfItsOwnIsNoDuplicate() throws Exception {
        File root = workspace();
        Path other = Files.createDirectories(root.toPath().resolve("other_visit"));
        Path later = SyntheticDatasetFactory.createMono16FitsSequence(temporary.newFolder("later").toPath(), "frames", 8);
        try (var frames = Files.list(root.toPath().resolve("prepared"))) {
            Files.copy(frames.sorted().findFirst().orElseThrow(), other.resolve("a_first.fit"));
        }
        try (var frames = Files.list(later)) {
            Files.copy(frames.sorted().toList().getLast(), other.resolve("b_later.fit"));
        }
        Run init = run("init", root.getPath(), "--site", "W84");
        assertEquals(init.log, 0, init.exitCode);
        Map<String, JsonObject> sessions = new HashMap<>();
        init.json.getAsJsonArray("sessions").forEach(e -> sessions.put(e.getAsJsonObject().get("name").getAsString(), e.getAsJsonObject()));
        assertFalse(sessions.get("other_visit").toString(), sessions.get("other_visit").has("duplicateOf"));
        assertEquals("prepared", sessions.get("raw").get("duplicateOf").getAsString());
    }

    /** A mistyped option is refused, not ignored; the command's own options and --workspace are accepted. */
    @Test public void unknownOptionsAreRefused() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode());
        Run typo = run("detect", "--on-quality-warnng", "stop", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, typo.exitCode());
        assertTrue(typo.log(), typo.log().contains("Unknown option --on-quality-warnng for 'detect'"));
        // The result says why, for a script, as for any other failure.
        assertEquals("detect", typo.json.get("command").getAsString());
        assertTrue(typo.json.get("problem").getAsString().contains("--on-quality-warnng"));
        assertEquals(CliException.INVALID_INPUT, typo.json.get("exitCode").getAsInt());
        Run noValue = run("inventory", "--workspace");
        assertEquals(CliException.INVALID_INPUT, noValue.exitCode());
        assertTrue(noValue.json.get("problem").getAsString().contains("--workspace needs a value"));
        // A switch takes no value: --clear=false must not clear, --help=false must not print help.
        for (String[] args : new String[][]{{"exclude", "s1", "--clear=false", "--workspace", root.getPath()},
                {"inventory", "--help=false", "--workspace", root.getPath()}}) {
            Run switched = run(args);
            assertEquals(CliException.INVALID_INPUT, switched.exitCode());
            assertTrue(switched.json.get("problem").getAsString().contains("is a switch and takes no value"));
        }
        Run other = run("inventory", "--html", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, other.exitCode());
        assertEquals(0, run("inventory", "--workspace", root.getPath()).exitCode());
        Run badValue = run("detect", "--on-mask-error", "ignore", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, badValue.exitCode());
        // Direct-folder conversion options are refused on workspace detect (use 'prepare' for workspace sessions).
        for (String[] args : new String[][]{
                {"detect", "--input-preparation", "convert", "--workspace", root.getPath()},
                {"detect", "--negative-values", "clip", "--workspace", root.getPath()},
                {"detect", "--outliers", "clip", "--workspace", root.getPath()}}) {
            Run wrongScope = run(args);
            assertEquals(CliException.INVALID_INPUT, wrongScope.exitCode());
            assertTrue(wrongScope.json.get("problem").getAsString().contains("--folder"));
        }
    }

    /**
     * Every option a command reads is in its help, so the check that refuses unknown options never refuses a real one.
     * Reads the dispatcher's source: each {@code case "command":} block's {@code a.option("x")} and {@code a.flag("x")}.
     */
    @Test public void everyOptionACommandReadsIsInItsHelp() throws Exception {
        String source = Files.readString(Path.of("src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java"));
        int from = source.indexOf("private static int run(");
        int to = source.indexOf("\n    private static", from + 1);
        String run = source.substring(from, to < 0 ? source.length() : to);
        java.util.regex.Matcher cases = java.util.regex.Pattern.compile("(?:case|equals\\()\\s*\"([a-z]+)\"").matcher(run);
        java.util.List<int[]> starts = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        while (cases.find()) { starts.add(new int[]{cases.start()}); names.add(cases.group(1)); }
        int checked = 0;
        for (int i = 0; i < names.size(); i++) {
            int end = i + 1 < names.size() ? starts.get(i + 1)[0] : run.length();
            String block = run.substring(starts.get(i)[0], end);
            java.util.regex.Matcher reads = java.util.regex.Pattern.compile("a\\.(?:option|flag)\\(\"([a-z-]+)\"\\)").matcher(block);
            String help = Help.text(names.get(i));
            while (reads.find()) {
                String option = reads.group(1);
                if (option.equals("workspace") || option.equals("help")) continue;
                assertTrue(names.get(i) + " reads --" + option + " but its help does not list it", help.contains("--" + option));
                checked++;
            }
        }
        assertTrue("checked " + checked, checked > 20);
    }

    /** init saves the workspace's settings and lists the sessions; the site is shown by its code only. */
    @Test public void initFindsTheSessionsAndMarksDuplicates() throws Exception {
        File root = workspace();
        Run init = run("init", root.getPath(), "--site", "w84", "--latitude", "-30.1", "--longitude", "-70.8",
                "--altitude", "2200", "--min-frames", "4");
        assertEquals(init.log, 0, init.exitCode);
        assertTrue(new File(root, Workspace.FILE_NAME).isFile());
        assertEquals("W84", init.json.get("site").getAsString());
        assertFalse("Coordinates are never output", init.json.toString().contains("-30.1"));
        Map<String, JsonObject> sessions = new HashMap<>();
        init.json.getAsJsonArray("sessions").forEach(e -> sessions.put(e.getAsJsonObject().get("name").getAsString(), e.getAsJsonObject()));
        assertEquals(sessions.keySet().toString(), 3, sessions.size());
        assertEquals("solve", sessions.get("prepared").get("next").getAsString());
        assertEquals(5, sessions.get("prepared").get("frames").getAsInt());
        assertEquals("prepared", sessions.get("raw").get("duplicateOf").getAsString());
        assertEquals("prepared", sessions.get("raw_copy").get("duplicateOf").getAsString());

        Run inventory = run("inventory", "--workspace", root.getPath());
        assertEquals(0, inventory.exitCode);
        assertEquals(3, inventory.json.getAsJsonArray("sessions").size());
    }

    /** Steps skip what is done or not wanted: a prepared session, duplicates, a session below the frame minimum. */
    @Test public void stepsSkipPreparedDuplicateAndSmallSessions() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--min-frames", "6").exitCode);
        Run prepare = run("prepare", "--workspace", root.getPath(), "--siril", "missing-siril");
        assertEquals(prepare.json.toString(), 0, prepare.exitCode);
        String text = prepare.json.toString();
        assertTrue(text, text.contains("already prepared"));
        assertTrue(text, text.contains("the same exposures as prepared"));
        Run detect = run("detect", "prepared", "--workspace", root.getPath());
        assertEquals(0, detect.exitCode);
        JsonObject entry = detect.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        assertEquals("skipped", entry.get("status").getAsString());
        assertTrue(entry.get("reason").getAsString().contains("minimum of 6"));
    }

    /**
     * A step that fails on every session it runs is not partial, though duplicates were skipped; bad numbers, times and
     * sizes are invalid input (2), not internal errors; list options are stripped and their repeats dropped.
     */
    @Test public void failuresAndBadOptionsGiveTheirOwnExitCodes() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode);
        Run objects = run("objects", "--workspace", root.getPath());
        assertNotEquals(objects.json.toString(), CliException.PARTIAL, objects.exitCode);
        assertNotEquals(objects.json.toString(), CliException.OK, objects.exitCode);
        assertEquals(CliException.INVALID_INPUT, run("link", "--max-days", "ten", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("stamps", "--size", "8", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("stamps", "--size", "big", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("orbit", "prepared/detections_1#T1", "--at", "yesterday", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("init", temporary.newFolder("other").getPath(), "--site", "W84", "--min-frames", "x").exitCode);
        var a = SpacePixelsCli.Arguments.parse(new String[]{"objects", "--ids", " FM1, FM2,FM1,, "});
        assertEquals(List.of("FM1", "FM2"), a.list("ids"));
        assertEquals(List.of(), a.list("at"));
    }

    /**
     * prepare aligns with SpacePixels when --align spacepixels asks for it, even with Siril given (here a Siril that
     * does not exist, which would fail); an unknown --align is invalid input.
     */
    @Test public void prepareAlignsWithSpacePixelsWhenAsked() throws Exception {
        File root = temporary.newFolder("align-root");
        Path shifted = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(root.toPath(), "shifted", 6, 4, 0);
        // Named as a camera names them: frame_*.fit frames would count as prepared already.
        try (var frames = Files.list(shifted)) {
            for (Path frame : frames.toList()) Files.move(frame, shifted.resolve("light_" + frame.getFileName().toString().substring(6)));
        }
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("prepare", "--align", "astap", "--workspace", root.getPath()).exitCode);
        Run prepare = run("prepare", "--workspace", root.getPath(), "--siril", "missing-siril", "--align", "spacepixels");
        assertEquals(prepare.json.toString(), 0, prepare.exitCode);
        JsonObject entry = prepare.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        assertEquals(entry.toString(), "prepared", entry.get("status").getAsString());
        String decisions = entry.get("decisions").toString();
        assertTrue(decisions, decisions.contains("Frames Not Aligned: Align with SpacePixels"));
        assertTrue(decisions, decisions.contains("aligned with SpacePixels: 6 of 6 frames"));
    }

    /** The inventory's next step is solve whenever solve would still do something it can tell from the saved products. */
    @Test public void inventorySuggestsSolveAsSolveWouldRun() {
        Map<String, Object> done = new java.util.LinkedHashMap<>(Map.of("plateSolution", true, "skyCatalogue", Map.of("stars", 120.0),
                "plateCorrection", Map.of("enabled", true), "solarSystem", Map.of("source", "JPL SB-Ident", "bodies", 3)));
        assertFalse(WorkspaceSession.solveNeeded(done));
        for (var broken : List.of(Map.entry("skyCatalogue", (Object) Map.of("stars", 0)), Map.entry("skyCatalogue", (Object) Map.of("problem", "unreadable")),
                Map.entry("solarSystem", (Object) Map.of("source", "")), Map.entry("plateSolution", (Object) false))) {
            var products = new java.util.LinkedHashMap<>(done);
            products.put(broken.getKey(), broken.getValue());
            assertTrue(broken.toString(), WorkspaceSession.solveNeeded(products));
        }
        var noCorrection = new java.util.LinkedHashMap<>(done);
        noCorrection.put("plateCorrection", null);
        assertTrue(WorkspaceSession.solveNeeded(noCorrection));
    }

    /**
     * A run counts as done when the session has a v2 report recorded with the same settings, compute, visualization,
     * site and input metadata fingerprint (frames, masks, sidecars, predictions fetched time), a report at least as
     * full, completed faint-mover search(es), and stage outcomes compatible with the current policies.
     */
    @Test public void detectResumesFromUpToDateReports() throws Exception {
        File root = workspace();
        File profile = temporary.newFile("profile.json");
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--profile", profile.getPath()).exitCode);
        Workspace workspace = Workspace.find(root);
        WorkspaceSession session = workspace.sessions(List.of("prepared")).getFirst();
        File prepared = session.prepared();
        long t = System.currentTimeMillis() - 60_000;
        var data = eu.startales.spacepixels.tools.RunArguments.Report.DATA;
        var html = eu.startales.spacepixels.tools.RunArguments.Report.HTML;
        var options = eu.startales.spacepixels.config.DetectionRunOptions.defaults();
        var defaults = eu.startales.spacepixels.config.DetectionPolicies.defaults();
        java.util.function.BiFunction<String, eu.startales.spacepixels.tools.RunArguments.Report, SessionSteps.RunRecord> record =
                (search, kind) -> {
                    var config = new io.github.ppissias.jtransient.config.DetectionConfig();
                    config.faintMoverMode = SessionSteps.faintMoverMode(search);
                    return SessionSteps.RunRecord.of(prepared, search, io.github.ppissias.jtransient.engine.AutoTuneProfile.MAXIMUM, config, options, kind);
                };
        File point = report(prepared, "detections_20261130_100000", "{\"faintMoverSearch\":{\"status\":\"completed\"}}", t);
        record.apply("point", data).write(point);
        File trailed = report(prepared, "detections_20261130_100100", "{\"trailedFaintMoverSearch\":{\"status\":\"completed\"}}", t + 1_000);
        record.apply("trailed", html).write(trailed);
        File both = report(prepared, "detections_20261130_100200",
                "{\"faintMoverSearch\":{\"status\":\"completed\"},\"trailedFaintMoverSearch\":{\"status\":\"completed\"}}", t + 2_000);
        record.apply("both", data).write(both);
        File off = report(prepared, "detections_20261130_100250", "{}", t + 2_500);
        record.apply("off", data).write(off);

        assertEquals(point.getName(), SessionSteps.upToDate(session, record.apply("point", data), defaults));
        assertEquals(trailed.getName(), SessionSteps.upToDate(session, record.apply("trailed", data), defaults));
        assertEquals(both.getName(), SessionSteps.upToDate(session, record.apply("both", data), defaults));
        assertEquals(off.getName(), SessionSteps.upToDate(session, record.apply("off", data), defaults));

        // Clean runs satisfy stricter STOP policies too.
        var allStop = new eu.startales.spacepixels.config.DetectionPolicies(
                eu.startales.spacepixels.config.DetectionPolicies.OnQualityWarning.STOP,
                eu.startales.spacepixels.config.DetectionPolicies.OnMaskError.STOP,
                eu.startales.spacepixels.config.DetectionPolicies.OnAutoTuneError.STOP);
        assertEquals(point.getName(), SessionSteps.upToDate(session, record.apply("point", data), allStop));

        // Warned / fallback runs reuse under lenient policies, but NOT under STOP.
        File warnedQuality = report(prepared, "detections_20261130_100260", "{}", t + 2_600);
        record.apply("off", data).withOutcomes(true, false, false).write(warnedQuality);
        assertEquals(warnedQuality.getName(), SessionSteps.upToDate(session, record.apply("off", data), defaults));
        assertEquals(off.getName(), SessionSteps.upToDate(session, record.apply("off", data),
                defaults.withOnQualityWarning(eu.startales.spacepixels.config.DetectionPolicies.OnQualityWarning.STOP)));

        // Overwrite the clean 'off' report with a mask-warned record -> STOP cannot reuse either report.
        record.apply("off", data).withOutcomes(false, true, false).write(off);
        assertEquals(null, SessionSteps.upToDate(session, record.apply("off", data), allStop));

        // Auto-Tune fallback record reuses under USE_PROFILE, not under STOP.
        record.apply("point", data).withOutcomes(false, false, true).write(point);
        assertEquals(null, SessionSteps.upToDate(session, record.apply("point", data), defaults));
        assertEquals(point.getName(), SessionSteps.upToDate(session, record.apply("point", data),
                defaults.withOnAutoTuneError(eu.startales.spacepixels.config.DetectionPolicies.OnAutoTuneError.USE_PROFILE)));
        // Restore clean point record for remaining checks.
        record.apply("point", data).write(point);

        // A data-only report does not stand for an HTML request; an HTML one stands for both.
        assertEquals(null, SessionSteps.upToDate(session, record.apply("point", html), defaults));
        assertEquals(trailed.getName(), SessionSteps.upToDate(session, record.apply("trailed", html), defaults));

        // Changing visualization/max-category-items, site, or Auto-Tune level invalidates reuse.
        var config = new io.github.ppissias.jtransient.config.DetectionConfig();
        config.faintMoverMode = io.github.ppissias.jtransient.config.DetectionConfig.FAINT_MOVERS_POINT;
        assertEquals(null, SessionSteps.upToDate(session, SessionSteps.RunRecord.of(prepared, "point", null, config, options, data), defaults));
        assertEquals(null, SessionSteps.upToDate(session, SessionSteps.RunRecord.of(prepared, "point",
                io.github.ppissias.jtransient.engine.AutoTuneProfile.MAXIMUM, config,
                options.withVisualization(options.visualization().withMaxCategoryItems(5)), data), defaults));
        assertEquals(null, SessionSteps.upToDate(session, SessionSteps.RunRecord.of(prepared, "point",
                io.github.ppissias.jtransient.engine.AutoTuneProfile.MAXIMUM, config,
                options.withSite("G96", null, null, null), data), defaults));

        // A v1 run.json, a report without a record, or a truncated search in 'both' is never reused.
        File v1Report = report(prepared, "detections_20261130_100280", "{\"faintMoverSearch\":{\"status\":\"completed\"}}", t + 2_800);
        Files.writeString(v1Report.toPath().resolve("run.json"),
                "{\"version\":1,\"search\":\"point\",\"autoTune\":\"maximum\",\"profile\":\"abc\",\"gpuMode\":\"CPU\",\"gpuDevice\":\"\",\"report\":\"data\"}");
        report(prepared, "detections_20261130_100300", "{\"faintMoverSearch\":{\"status\":\"completed\"}}", t + 3_000);
        File truncatedBoth = report(prepared, "detections_20261130_100400",
                "{\"faintMoverSearch\":{\"status\":\"completed\"},\"trailedFaintMoverSearch\":{\"status\":\"truncated\"}}", t + 4_000);
        record.apply("both", data).write(truncatedBoth);
        assertEquals(both.getName(), SessionSteps.upToDate(session, record.apply("both", data), defaults));

        // Adding solar_system.json invalidates earlier reports; re-recording with it reuses even if identify appends bodies with same fetchedAtUtc.
        File predictions = new File(prepared, "solar_system.json");
        Files.writeString(predictions.toPath(), "{\"version\":1,\"field\":{},\"fetchedAtUtc\":\"2026-12-02T10:00:00Z\",\"bodies\":[]}");
        assertEquals(null, SessionSteps.upToDate(session, record.apply("point", data), defaults));
        record.apply("trailed", html).write(trailed);
        assertEquals(trailed.getName(), SessionSteps.upToDate(session, record.apply("trailed", data), defaults));
        Files.writeString(predictions.toPath(), "{\"version\":1,\"field\":{},\"fetchedAtUtc\":\"2026-12-02T10:00:00Z\",\"bodies\":[{\"name\":\"1 Ceres\"}]}");
        predictions.setLastModified(System.currentTimeMillis() + 5_000);
        assertEquals("identify keeping fetchedAtUtc still reuses report",
                trailed.getName(), SessionSteps.upToDate(session, record.apply("trailed", data), defaults));
        Files.writeString(predictions.toPath(), "{\"version\":1,\"field\":{},\"fetchedAtUtc\":\"2026-12-02T12:00:00Z\",\"bodies\":[{\"name\":\"1 Ceres\"}]}");
        assertEquals("re-fetched predictions invalidate report",
                null, SessionSteps.upToDate(session, record.apply("trailed", data), defaults));

        // Adding a mask file to dq_masks (even with an older timestamp) invalidates reuse.
        record.apply("point", data).write(point);
        assertEquals(point.getName(), SessionSteps.upToDate(session, record.apply("point", data), defaults));
        File maskDir = new File(prepared, "dq_masks");
        assertTrue(maskDir.mkdir());
        File maskFile = new File(maskDir, "old_mask.fits");
        Files.writeString(maskFile.toPath(), "mask");
        maskFile.setLastModified(t - 100_000);
        assertEquals(null, SessionSteps.upToDate(session, record.apply("point", data), defaults));

        // Adding any extra image file (even not named frame_*.fit) invalidates reuse too.
        record.apply("point", data).write(point);
        assertEquals(point.getName(), SessionSteps.upToDate(session, record.apply("point", data), defaults));
        Files.copy(session.preparedFrames()[0].toPath(), prepared.toPath().resolve("extra.fit"));
        assertEquals(null, SessionSteps.upToDate(session, record.apply("point", data), defaults));
    }

    /** End-to-end workspace detect: warned quality/mask run reuses under warn, but stops cleanly under stop without --again. */
    @Test public void workspaceDetectReusesOnlyWhenPoliciesAllow() throws Exception {
        Path root = temporary.newFolder("ws_policy_reuse").toPath();
        Path profile = SyntheticDatasetFactory.writeDetectionProfile(root, "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());
        Path spikes = SyntheticDatasetFactory.createUncalibratedMono16FitsSequence(root, "spikes", 5, 50);
        assertEquals(0, run("init", root.toString(), "--site", "W84", "--min-frames", "4", "--profile", profile.toString()).exitCode);

        Run first = run("detect", "spikes", "--workspace", root.toString(), "--auto-tune", "off", "--search", "off", "--report", "data");
        assertEquals(first.log + first.json, 0, first.exitCode);
        assertEquals("detected", first.json.getAsJsonArray("sessions").get(0).getAsJsonObject().get("status").getAsString());

        Run second = run("detect", "spikes", "--workspace", root.toString(), "--auto-tune", "off", "--search", "off", "--report", "data");
        assertEquals(second.log + second.json, 0, second.exitCode);
        assertEquals("already detected", second.json.getAsJsonArray("sessions").get(0).getAsJsonObject().get("status").getAsString());

        Run stricter = run("detect", "spikes", "--workspace", root.toString(), "--auto-tune", "off", "--search", "off",
                "--report", "data", "--on-quality-warning", "stop");
        assertEquals(stricter.log + stricter.json, CliException.INVALID_INPUT, stricter.exitCode);
        JsonObject stoppedEntry = stricter.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        assertEquals("stopped", stoppedEntry.get("status").getAsString());
        assertEquals("quality-warning", stoppedEntry.get("stage").getAsString());

        // Same check for an unplaceable data-quality mask under --on-mask-error warn vs stop.
        Path masked = SyntheticDatasetFactory.createMono16FitsSequence(root, "masked", 5);
        try (var stream = Files.list(masked)) {
            int exp = 4000;
            for (Path frame : stream.filter(Files::isRegularFile).sorted().toList()) {
                Object pixels; nom.tam.fits.Header header;
                try (var fits = new nom.tam.fits.Fits(frame.toFile())) {
                    var img = eu.startales.spacepixels.fits.FitsInput.getImageHDU(fits);
                    pixels = img.getKernel(); header = img.getHeader();
                }
                header.addValue("EXPNUM", exp++, null);
                header.addValue("DETPOS", "S29", null);
                try (var fits = new nom.tam.fits.Fits()) {
                    fits.addHDU(new nom.tam.fits.ImageHDU(header, new nom.tam.fits.ImageData(pixels)));
                    Files.delete(frame); fits.write(frame.toFile());
                }
            }
        }
        Path dq = Files.createDirectories(masked.resolve("dq_masks"));
        try (var fits = new nom.tam.fits.Fits()) {
            var hdu = nom.tam.fits.Fits.makeHDU(new int[16][16]);
            hdu.getHeader().addValue("PRODTYPE", "dqmask", null);
            hdu.getHeader().addValue("INSTRUME", "DECam", null);
            hdu.getHeader().addValue("EXPNUM", 4000, null);
            hdu.getHeader().addValue("DETPOS", "S29", null);
            fits.addHDU(hdu);
            fits.write(dq.resolve("m.fits").toFile());
        }
        Run maskWarn = run("detect", "masked", "--workspace", root.toString(), "--auto-tune", "off", "--search", "off", "--report", "data");
        assertEquals(maskWarn.log + maskWarn.json, 0, maskWarn.exitCode);
        assertEquals("detected", maskWarn.json.getAsJsonArray("sessions").get(0).getAsJsonObject().get("status").getAsString());

        Run maskStop = run("detect", "masked", "--workspace", root.toString(), "--auto-tune", "off", "--search", "off",
                "--report", "data", "--on-mask-error", "stop");
        assertEquals(maskStop.log + maskStop.json, CliException.INVALID_INPUT, maskStop.exitCode);
        JsonObject maskStopped = maskStop.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        assertEquals("stopped", maskStopped.get("status").getAsString());
        assertEquals("masks", maskStopped.get("stage").getAsString());
    }

    /** A single 'both' report supersedes older separate point/trailed reports; stamps and export handle FT# candidates. */
    @Test public void bothReportSupersedesSeparateReportsAndHandlesFtInStampsAndExport() throws Exception {
        File root = temporary.newFolder("ft_root");
        Path sessionDir = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "s1", 6);
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--latitude", "-30.1", "--longitude", "-70.8", "--altitude", "2200").exitCode);
        Workspace workspace = Workspace.find(root);
        WorkspaceSession session = workspace.sessions(List.of("s1")).getFirst();
        File prepared = session.prepared();
        long t = System.currentTimeMillis() - 60_000;
        File oldPoint = report(prepared, "detections_20261130_100000", "{}", t);
        Files.writeString(oldPoint.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":1}");
        File oldTrailed = report(prepared, "detections_20261130_100100", "{}", t + 1_000);
        Files.writeString(oldTrailed.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":2}");
        assertEquals(List.of(oldPoint, oldTrailed), ObjectSteps.reports(session, null));

        // Write a newer 'both' report containing FM1 and FT1 on the real synthetic frames.
        var files = new eu.startales.spacepixels.fits.FitsImportService(prepared, null).readFiles();
        var framesJson = new StringBuilder();
        var ftPos = new StringBuilder();
        var fmPos = new StringBuilder();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) { framesJson.append(','); ftPos.append(','); fmPos.append(','); }
            framesJson.append(String.format(java.util.Locale.US,
                    "{\"fileName\":\"%s\",\"width\":%d,\"height\":%d,\"timestampMillis\":%d,\"exposureMillis\":%d}",
                    files[i].getFileName(), files[i].getSizeWidth(), files[i].getSizeHeight(),
                    files[i].getObservationTimestamp(), files[i].getExposureDurationMillis()));
            fmPos.append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":40.0}", i + 1, 20.0 + 2 * i));
            ftPos.append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":50.0}", i + 1, 25.0 + 4 * i));
        }
        String bothData = "{\"inputFrames\":[" + framesJson + "],\"findings\":[],"
                + "\"faintMovers\":[{\"id\":\"FM1\",\"x\":20,\"y\":40,\"referenceTimeMillis\":" + files[0].getObservationTimestamp()
                + ",\"vxPixelsPerMinute\":0.5,\"vyPixelsPerMinute\":0,\"fittedPositions\":[" + fmPos + "]}],"
                + "\"trailedFaintMovers\":[{\"id\":\"FT1\",\"x\":25,\"y\":50,\"referenceTimeMillis\":" + files[0].getObservationTimestamp()
                + ",\"vxPixelsPerMinute\":1.0,\"vyPixelsPerMinute\":0,\"fittedPositions\":[" + ftPos + "]}],"
                + "\"faintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5},"
                + "\"trailedFaintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5}}";
        File bothReport = report(prepared, "detections_20261130_100200", bothData, t + 2_000);
        Files.writeString(bothReport.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":3}");
        assertEquals(List.of(bothReport), ObjectSteps.reports(session, null));

        // stamps writes a cutout PNG for FT1.
        Run stamps = run("stamps", "s1", "--ids", "FT1", "--size", "32", "--workspace", root.getPath());
        assertEquals(stamps.log + stamps.json, 0, stamps.exitCode);
        var pics = stamps.json.getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("pictures");
        assertEquals(1, pics.size());
        assertEquals("FT1", pics.get(0).getAsJsonObject().get("id").getAsString());
        assertTrue(new File(pics.get(0).getAsJsonObject().get("file").getAsString()).isFile());

        // export reads saved sub-stack observations for FT1 and writes an ADES PSV file.
        var entry = new eu.startales.spacepixels.mpc.SavedMeasurements.Entry();
        entry.id = "FT1";
        entry.subStacks = new java.util.ArrayList<>();
        for (int idx : new int[]{0, 2, 4}) {
            var sub = new eu.startales.spacepixels.mpc.SavedMeasurements.SavedSubStack();
            sub.firstCutout = idx; sub.lastCutout = idx + 1; sub.frames = 2;
            sub.midpointMillis = files[idx].getObservationTimestamp() + 15_000L;
            sub.exposureMillis = 30_000L;
            sub.x = 25 + 4 * idx; sub.y = 50; sub.snr = 12.0;
            var obs = new eu.startales.spacepixels.mpc.SavedMeasurements.SavedObservation();
            obs.frameNumber = idx + 1; obs.midpointMillis = sub.midpointMillis; obs.exposureMillis = 30_000L;
            obs.x = sub.x; obs.y = sub.y; obs.raDegrees = 150.0 + idx * 0.005; obs.decDegrees = 20.0;
            obs.rmsRaArcsec = 0.2; obs.rmsDecArcsec = 0.2; obs.astCat = "Gaia3"; obs.notes = "K";
            sub.observation = obs;
            entry.subStacks.add(sub);
        }
        var fm1 = new eu.startales.spacepixels.mpc.SavedMeasurements.Entry();
        fm1.id = "FM1";
        fm1.subStacks = new java.util.ArrayList<>();
        for (var sub : entry.subStacks) {
            var copy = new eu.startales.spacepixels.mpc.SavedMeasurements.SavedSubStack();
            copy.firstCutout = sub.firstCutout; copy.lastCutout = sub.lastCutout; copy.frames = sub.frames;
            copy.midpointMillis = sub.midpointMillis + 1_000L; copy.exposureMillis = sub.exposureMillis;
            copy.x = sub.x; copy.y = 40; copy.snr = sub.snr;
            var obs = new eu.startales.spacepixels.mpc.SavedMeasurements.SavedObservation();
            obs.frameNumber = sub.observation.frameNumber; obs.midpointMillis = copy.midpointMillis; obs.exposureMillis = 30_000L;
            obs.x = copy.x; obs.y = copy.y; obs.raDegrees = sub.observation.raDegrees; obs.decDegrees = 20.01;
            obs.rmsRaArcsec = 0.2; obs.rmsDecArcsec = 0.2; obs.astCat = "Gaia3"; obs.notes = "K";
            copy.observation = obs;
            fm1.subStacks.add(copy);
        }
        eu.startales.spacepixels.mpc.SavedMeasurements.save(bothReport, Map.of("FT1", entry, "FM1", fm1));
        File psv = new File(temporary.getRoot(), "ft1.psv");
        Run exported = run("export", "s1/" + bothReport.getName() + "#FT1", "--out", psv.getPath(), "--workspace", root.getPath());
        assertEquals(exported.log + exported.json, 0, exported.exitCode);
        assertTrue(psv.isFile());
        String psvText = Files.readString(psv.toPath(), StandardCharsets.UTF_8);
        assertTrue(psvText, psvText.contains("|K"));
        assertTrue(exported.json.toString(), exported.json.toString().contains("FT1"));

        // Two objects, each its own tracklet; named as one object, one tracklet under one ID.
        String ft1 = "s1/" + bothReport.getName() + "#FT1", fm1Key = "s1/" + bothReport.getName() + "#FM1";
        Run apart = run("export", ft1, fm1Key, "--out", psv.getPath(), "--workspace", root.getPath());
        assertEquals(apart.log + apart.json, 0, apart.exitCode);
        assertEquals(2, apart.json.getAsJsonArray("objects").size());
        Run one = run("export", ft1, fm1Key, "--one-object", "--out", psv.getPath(), "--workspace", root.getPath());
        assertEquals(one.log + one.json, 0, one.exitCode);
        var objects = one.json.getAsJsonArray("objects");
        assertEquals(one.json.toString(), 1, objects.size());
        assertEquals(2, objects.get(0).getAsJsonObject().getAsJsonArray("keys").size());
        assertEquals(6, objects.get(0).getAsJsonObject().get("observations").getAsInt());
        assertTrue(one.json.toString(), one.json.getAsJsonArray("notes").toString().contains("one night (2 reports) in one tracklet"));
        var trkSubs = Files.readAllLines(psv.toPath(), StandardCharsets.UTF_8).stream()
                .filter(line -> line.contains("Gaia3")).map(line -> line.split(java.util.regex.Pattern.quote("|"))[2].trim()).distinct().toList();
        assertEquals(psvText, 1, trkSubs.size());
        assertTrue(run("export", ft1, ft1, "--out", psv.getPath(), "--workspace", root.getPath()).exitCode != 0);

        // A sub-stack that is not clear (here a measured signal-to-noise of -1: no detection) never reaches the file,
        // ticked or not, even with --all-observations; it is listed with its reason.
        entry.subStacks.get(1).snr = -1.0;
        eu.startales.spacepixels.mpc.SavedMeasurements.save(bothReport, Map.of("FT1", entry, "FM1", fm1));
        String weakTime = java.time.Instant.ofEpochMilli(entry.subStacks.get(1).observation.midpointMillis).toString();
        for (String[] extra : new String[][]{{}, {"--all-observations"}}) {
            var args = new java.util.ArrayList<>(List.of("export", ft1, "--out", psv.getPath(), "--workspace", root.getPath()));
            args.addAll(List.of(extra));
            Run weak = run(args.toArray(String[]::new));
            assertEquals(weak.log + weak.json, 0, weak.exitCode);
            assertEquals(weak.json.toString(), 2, weak.json.getAsJsonArray("objects").get(0).getAsJsonObject().get("observations").getAsInt());
            var left = weak.json.getAsJsonArray("subStacksLeftOut");
            assertEquals(weak.json.toString(), 1, left.size());
            assertEquals(weakTime, left.get(0).getAsJsonObject().get("time").getAsString());
            assertEquals(-1.0, left.get(0).getAsJsonObject().get("snr").getAsDouble(), 0);
            assertTrue(weak.json.getAsJsonArray("notes").toString(), weak.json.getAsJsonArray("notes").toString().contains("marginal detection"));
            assertEquals(2, Files.readAllLines(psv.toPath(), StandardCharsets.UTF_8).stream().filter(line -> line.contains("Gaia3")).count());
        }
        // With no clear sub-stack left, the object has nothing to report: a problem, not a silent empty tracklet.
        for (var sub : entry.subStacks) sub.snr = 4.1;
        eu.startales.spacepixels.mpc.SavedMeasurements.save(bothReport, Map.of("FT1", entry, "FM1", fm1));
        Run none = run("export", ft1, "--out", psv.getPath(), "--workspace", root.getPath());
        assertTrue(none.log + none.json, none.json.getAsJsonArray("problems").toString().contains("chosen for the file is clear"));
    }

    /**
     * Coverage-based report selection resolves tracks, point faint movers, and trailed faint movers independently:
     * a later 'off' run replaces tracks without hiding faint movers; a later 'point' run replaces tracks + point
     * while keeping trailed from 'both'; a later partial/skipped trail run never shadows an earlier completed one;
     * and --report selects all kinds from the named report.
     */
    @Test public void coverageReportSelectionHandlesOffPartialAndNamedReports() throws Exception {
        File root = temporary.newFolder("coverage_root");
        SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "s1", 6);
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--latitude", "-30.1", "--longitude", "-70.8", "--altitude", "2200").exitCode);
        Workspace workspace = Workspace.find(root);
        WorkspaceSession session = workspace.sessions(List.of("s1")).getFirst();
        File prepared = session.prepared();
        var files = new eu.startales.spacepixels.fits.FitsImportService(prepared, null).readFiles();
        var wcs = eu.startales.spacepixels.fits.WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        var correction = new eu.startales.spacepixels.platesolve.PlateSolutionCorrection();
        correction.solutionKey = wcs.solutionKey();
        correction.width = files[0].getSizeWidth();
        correction.height = files[0].getSizeHeight();
        correction.beforeMedianPx = 0.2;
        eu.startales.spacepixels.platesolve.PlateSolutionCorrection.save(prepared, correction);
        StringBuilder framesJson = new StringBuilder();
        StringBuilder trackPos = new StringBuilder();
        StringBuilder fmPos = new StringBuilder();
        StringBuilder ftPos = new StringBuilder();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) { framesJson.append(','); trackPos.append(','); fmPos.append(','); ftPos.append(','); }
            framesJson.append(String.format(java.util.Locale.US,
                    "{\"fileName\":\"%s\",\"width\":%d,\"height\":%d,\"timestampMillis\":%d,\"exposureMillis\":%d}",
                    files[i].getFileName(), files[i].getSizeWidth(), files[i].getSizeHeight(),
                    files[i].getObservationTimestamp(), files[i].getExposureDurationMillis()));
            trackPos.append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":30.0}", i + 1, 15.0 + 3 * i));
            fmPos.append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":40.0}", i + 1, 20.0 + 2 * i));
            ftPos.append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":50.0}", i + 1, 25.0 + 4 * i));
        }
        long t0 = files[0].getObservationTimestamp();
        String trackJson = "{\"id\":\"T1\",\"category\":\"Moving Object Track\",\"positions\":[" + trackPos + "]}";
        String fmJson = "{\"id\":\"FM1\",\"x\":20,\"y\":40,\"referenceTimeMillis\":" + t0 + ",\"vxPixelsPerMinute\":0.5,\"vyPixelsPerMinute\":0,\"fittedPositions\":[" + fmPos + "]}";
        String ftJson = "{\"id\":\"FT1\",\"x\":25,\"y\":50,\"referenceTimeMillis\":" + t0 + ",\"vxPixelsPerMinute\":1.0,\"vyPixelsPerMinute\":0,\"fittedPositions\":[" + ftPos + "]}";
        long now = System.currentTimeMillis() - 60_000;

        // 1. Only a partial trailed report -> falls back to partial.
        File partialOnly = report(prepared, "detections_20261201_090000",
                "{\"inputFrames\":[" + framesJson + "],\"findings\":[" + trackJson + "],\"trailedFaintMovers\":[" + ftJson + "],"
                        + "\"trailedFaintMoverSearch\":{\"status\":\"truncated\",\"fwhmPixels\":2.5}}", now);
        Files.writeString(partialOnly.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":2}");
        var selPartial = ObjectSteps.select(session, null);
        assertEquals(partialOnly, selPartial.tracks());
        assertEquals(null, selPartial.point());
        assertEquals(partialOnly, selPartial.trailed());

        // 2. Completed 'both' report supersedes partial trail and provides tracks, point, and trailed.
        File both = report(prepared, "detections_20261201_100000",
                "{\"inputFrames\":[" + framesJson + "],\"findings\":[" + trackJson + "],\"faintMovers\":[" + fmJson + "],"
                        + "\"trailedFaintMovers\":[" + ftJson + "],"
                        + "\"faintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5},"
                        + "\"trailedFaintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5}}", now + 1_000);
        Files.writeString(both.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":3}");
        var selBoth = ObjectSteps.select(session, null);
        assertEquals(List.of(both), selBoth.reports());
        assertEquals(both, selBoth.tracks());
        assertEquals(both, selBoth.point());
        assertEquals(both, selBoth.trailed());

        // 3. Later 'off' report updates tracks without hiding point/trailed faint movers from 'both'.
        File off = report(prepared, "detections_20261201_110000",
                "{\"inputFrames\":[" + framesJson + "],\"findings\":[" + trackJson + "]}", now + 2_000);
        Files.writeString(off.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":0}");
        var selAfterOff = ObjectSteps.select(session, null);
        assertEquals(List.of(both, off), selAfterOff.reports());
        assertEquals(off, selAfterOff.tracks());
        assertEquals(both, selAfterOff.point());
        assertEquals(both, selAfterOff.trailed());

        Run objsAfterOff = run("objects", "s1", "--workspace", root.getPath());
        assertEquals(objsAfterOff.log + objsAfterOff.json, 0, objsAfterOff.exitCode);
        var listed = objsAfterOff.json.getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("objects");
        Map<String, String> reportById = new HashMap<>();
        listed.forEach(e -> reportById.put(e.getAsJsonObject().get("id").getAsString(), e.getAsJsonObject().get("report").getAsString()));
        assertEquals(Map.of("T1", off.getName(), "FM1", both.getName(), "FT1", both.getName()), reportById);

        // 4. Later partial/skipped trailed report does NOT shadow earlier completed trailed search in 'both'.
        File laterTruncated = report(prepared, "detections_20261201_120000",
                "{\"inputFrames\":[" + framesJson + "],\"findings\":[" + trackJson + "],\"trailedFaintMovers\":[" + ftJson + "],"
                        + "\"trailedFaintMoverSearch\":{\"status\":\"truncated\",\"fwhmPixels\":2.5}}", now + 3_000);
        Files.writeString(laterTruncated.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":2}");
        var selAfterTrunc = ObjectSteps.select(session, null);
        assertEquals(laterTruncated, selAfterTrunc.tracks());
        assertEquals(both, selAfterTrunc.point());
        assertEquals(both, selAfterTrunc.trailed());

        // 5. Later completed 'point' report updates tracks + point while preserving trailed from 'both'.
        File laterPoint = report(prepared, "detections_20261201_130000",
                "{\"inputFrames\":[" + framesJson + "],\"findings\":[" + trackJson + "],\"faintMovers\":[" + fmJson + "],"
                        + "\"faintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5}}", now + 4_000);
        Files.writeString(laterPoint.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":1}");
        var selAfterPoint = ObjectSteps.select(session, null);
        assertEquals(List.of(both, laterPoint), selAfterPoint.reports());
        assertEquals(laterPoint, selAfterPoint.tracks());
        assertEquals(laterPoint, selAfterPoint.point());
        assertEquals(both, selAfterPoint.trailed());

        // 6. LinkSteps.candidates agrees with ObjectSteps.select (no duplicates, exact owning report per kind).
        var linkCandidates = LinkSteps.candidates(workspace, List.of(session), new ArrayList<>(), new PrintStream(new ByteArrayOutputStream()));
        Map<String, String> linkReportById = new HashMap<>();
        for (var c : linkCandidates) {
            String key = c.key();
            linkReportById.put(key.substring(key.indexOf('#') + 1), key.substring(key.indexOf('/') + 1, key.indexOf('#')));
        }
        assertEquals(Map.of("T1", laterPoint.getName(), "FM1", laterPoint.getName(), "FT1", both.getName()), linkReportById);

        // 7. Explicit --report selects all kinds from the named report only.
        var namedSel = ObjectSteps.select(session, both.getName());
        assertEquals(List.of(both), namedSel.reports());
        assertEquals(both, namedSel.tracks());
        assertEquals(both, namedSel.point());
        assertEquals(both, namedSel.trailed());
        assertTrue(selAfterPoint.notes().isEmpty());

        // 8. After a frame was left out and only the point search ran again, the short-trail search from before is
        // left out with a note: it was detected with that frame.
        File afterExclusion = report(prepared, "detections_20261201_140000",
                "{\"inputFrames\":[" + framesJson + "],\"rejectedFrames\":[2],\"findings\":[" + trackJson + "],\"faintMovers\":[" + fmJson + "],"
                        + "\"faintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5}}", now + 5_000);
        Files.writeString(afterExclusion.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":1}");
        var selAfterExclusion = ObjectSteps.select(session, null);
        assertEquals(List.of(afterExclusion), selAfterExclusion.reports());
        assertEquals(afterExclusion, selAfterExclusion.point());
        assertEquals(null, selAfterExclusion.trailed());
        assertEquals(1, selAfterExclusion.notes().size());
        assertTrue(selAfterExclusion.notes().getFirst(), selAfterExclusion.notes().getFirst().startsWith(both.getName() + ": its short-trail faint movers are left out"));
        Run objsAfterExclusion = run("objects", "s1", "--workspace", root.getPath());
        assertEquals(1, objsAfterExclusion.json.getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("reportNotes").size());

        // 9. A report from before reports recorded their inputs cannot be checked: it is used, with a note.
        File legacy = report(prepared, "detections_20261201_150000",
                "{\"findings\":[" + trackJson + "]}", now + 6_000);
        Files.writeString(legacy.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":0}");
        var selLegacy = ObjectSteps.select(session, null);
        assertEquals(afterExclusion, selLegacy.point());
        assertEquals(both, selLegacy.trailed());
        assertEquals(2, selLegacy.notes().size());
        assertTrue(selLegacy.notes().stream().allMatch(n -> n.contains("cannot be told")));
    }

    /** --search accepts off, point, trailed and both (or null to follow the profile) and refuses anything else. */
    @Test public void searchModesAreValidated() {
        assertEquals(null, SpacePixelsCli.searchMode(null));
        assertEquals("off", SpacePixelsCli.searchMode("OFF"));
        assertEquals("point", SpacePixelsCli.searchMode("point"));
        assertEquals("trailed", SpacePixelsCli.searchMode("trailed"));
        assertEquals("both", SpacePixelsCli.searchMode("both"));
        try {
            SpacePixelsCli.searchMode("trail");
            org.junit.Assert.fail("Unexpected mode accepted");
        } catch (CliException expected) {
            assertEquals(CliException.INVALID_INPUT, expected.exitCode());
        }
    }

    private static File report(File prepared, String name, String reportDataJson, long time) throws Exception {
        File report = new File(prepared, name);
        assertTrue(report.mkdir());
        Files.writeString(report.toPath().resolve("detection_config.json"), "{}");
        File data = new File(report, "report-data.json");
        Files.writeString(data.toPath(), reportDataJson);
        assertTrue(data.setLastModified(time));
        return report;
    }

    /** A session too small to prepare is skipped by solve too, not failed, unless it is named. */
    @Test public void solveSkipsASessionTooSmallToPrepare() throws Exception {
        File root = temporary.newFolder("small_root");
        Path folder = Files.createDirectories(root.toPath().resolve("small"));
        SyntheticDatasetFactory.createMono16FitsSequence(root.toPath(), "frames", 3);
        try (var frames = Files.list(root.toPath().resolve("frames"))) {
            for (Path frame : frames.toList()) Files.move(frame, folder.resolve("img_" + frame.getFileName().toString().substring(6)));
        }
        Files.delete(root.toPath().resolve("frames"));
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--min-frames", "6").exitCode);
        Run solve = run("solve", "--workspace", root.getPath());
        assertEquals(solve.json.toString(), 0, solve.exitCode);
        JsonObject entry = solve.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        assertEquals("skipped", entry.get("status").getAsString());
        Run named = run("solve", "small", "--workspace", root.getPath());
        assertEquals(CliException.NEEDS_OPTION, named.exitCode);
    }

    /** Wrong input and missing setup end with their exit codes and a JSON problem; help needs no workspace. */
    @Test public void errorsHaveTheirExitCodes() throws Exception {
        File root = workspace();
        Run none = run("inventory", "--workspace", temporary.newFolder("nowhere").getPath());
        assertEquals(CliException.NEEDS_OPTION, none.exitCode);
        assertTrue(none.json.get("problem").getAsString().contains("init"));
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("solve", "nosuch", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("solve", "--workspace", root.getPath(), "--solver", "bad").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("solve", "--workspace", root.getPath(), "--solver", "astap,bad").exitCode);
        assertEquals(CliException.INVALID_INPUT, run("frobnicate", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("detect", "--workspace").exitCode);
        Run help = run("help", "detect");
        assertEquals(0, help.exitCode);
        assertTrue(help.json == null);
    }

    /**
     * object keeps a linked object in the workspace's objects folder: detections added once, --clear, a board panel's
     * objects taken in, a possible find left out unless clicked, a click on a detected night left to the detection;
     * --object gives the orbit commands the object's detections and places.
     */
    @Test public void objectFilesKeepDetectionsAndBoardPlaces() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode);
        String a = "n1/detections_1#T9", b = "n2/detections_2#T6";
        Run made = run("object", "A01", a, "--workspace", root.getPath());
        assertEquals(made.json.toString(), 0, made.exitCode);
        assertTrue(new File(root, "objects/A01" + LinkedObjects.SUFFIX).isFile());
        Run again = run("object", "A01", a, b, "--workspace", root.getPath());
        assertEquals(2, again.json.getAsJsonArray("detections").size());
        Run listed = run("object", "A01", "--workspace", root.getPath());
        assertFalse(listed.json.get("changed").getAsBoolean());
        assertEquals(2, listed.json.getAsJsonArray("detections").size());
        assertEquals(CliException.INVALID_INPUT, run("object", "nosuch", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("object", "../up", a, "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("object", "A01", "notakey", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("orbit", "--object", "nosuch", "--workspace", root.getPath()).exitCode);

        // A board panel: a possible find on a third night, and a click on a night with a detection.
        var board = new eu.startales.spacepixels.board.Board();
        board.title = "candidates";
        var panel = new eu.startales.spacepixels.board.Board.Panel();
        panel.id = "A01";
        panel.objects = List.of(a, b, "n3b/detections_3b#T3");
        panel.blink = new eu.startales.spacepixels.board.Board.Blink();
        panel.blink.cutouts = new java.util.ArrayList<>();
        for (String[] c : new String[][]{{"n1", "detected"}, {"n3", "possible"}}) {
            var cutout = new eu.startales.spacepixels.board.Board.Cutout();
            cutout.session = c[0]; cutout.frame = "1"; cutout.x = 10; cutout.y = 10; cutout.position = c[1];
            panel.blink.cutouts.add(cutout);
        }
        board.panels.add(panel);
        File boardFile = new File(root, "boards/candidates" + eu.startales.spacepixels.board.Board.SUFFIX);
        assertTrue(boardFile.getParentFile().mkdirs());
        board.write(boardFile);
        var review = new eu.startales.spacepixels.board.BoardReview();
        var click = new eu.startales.spacepixels.board.BoardReview.Position();
        click.cutout = 1; click.session = "n1"; click.frame = "1"; click.x = 11; click.y = 9;
        review.setPosition(panel, 1, click);
        review.write(eu.startales.spacepixels.board.Board.reviewFile(boardFile));

        Run imported = run("object", "A01", "--clear", "--board", "candidates", "--panel", "A01", "--workspace", root.getPath());
        assertEquals(imported.log + imported.json, 0, imported.exitCode);
        assertEquals(3, imported.json.getAsJsonArray("detections").size());
        assertEquals(0, imported.json.getAsJsonArray("places").size());
        String skipped = imported.json.getAsJsonArray("skipped").toString();
        assertTrue(skipped, skipped.contains("n3: the path search possibly found it"));
        assertTrue(skipped, skipped.contains("Cut-out 1 (n1): the object was detected there"));
        assertEquals(CliException.INVALID_INPUT, run("object", "A01", "--board", "candidates", "--panel", "nosuch", "--workspace", root.getPath()).exitCode);
        // Saving two competing detections from the same report into one object is refused without modifying the object.
        assertEquals(CliException.INVALID_INPUT, run("object", "A01", "n1/detections_1#T3", "--workspace", root.getPath()).exitCode);

        Workspace workspace = Workspace.find(root);
        var target = LinkedObjects.target(workspace, List.of("n4/detections_4#T1"), "A01");
        assertEquals(List.of(a, b, "n3b/detections_3b#T3", "n4/detections_4#T1"), target.keys());
        assertEquals("A01", target.object());
        var place = new LinkedObjects.Place();
        place.source = LinkedObjects.CLICKED; place.session = "n3"; place.frame = "frame_000001.fit";
        place.time = "2022-08-27T09:58:01.865Z"; place.exposureMillis = 60_000; place.raDegrees = 356.5; place.decDegrees = -1.87;
        place.uncertaintyArcsec = 0.07; place.latitudeDegrees = -30.17; place.longitudeDegrees = -70.81; place.altitudeMeters = 2207;
        place.siteSource = eu.startales.spacepixels.fits.ObservingSite.FROM_HEADER;
        var object = LinkedObjects.read(workspace, "A01");
        object.places.add(place);
        LinkedObjects.write(workspace, object);
        var withPlace = LinkedObjects.target(workspace, List.of(), "A01");
        assertEquals(1, withPlace.places().size());
        var observation = withPlace.places().getFirst().observation();
        assertEquals(java.time.Instant.parse(place.time).toEpochMilli(), observation.midpointMillis());
        assertEquals(0.07, observation.rmsRaArcsec(), 1e-12);
        assertEquals(-30.17, withPlace.places().getFirst().site().latitudeDeg(), 1e-12);
    }

    /**
     * board writes panels into the workspace's boards folder and reads them back with the user's marks: a picture
     * panel, a blink of a prepared session's frame, what cannot be shown, and the mark of a removed panel.
     */
    @Test public void boardPanelsAndMarksAreReadBack() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode);
        File png = temporary.newFile("plot.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(20, 10, java.awt.image.BufferedImage.TYPE_BYTE_GRAY), "png", png);
        Run picture = run("board", "review", "--panel", "plot", "--picture", png.getPath(), "--note", "the light curve", "--workspace", root.getPath());
        assertEquals(picture.json.toString(), 0, picture.exitCode);
        File file = new File(root, "boards/review" + eu.startales.spacepixels.board.Board.SUFFIX);
        assertTrue(file.isFile());

        var board = eu.startales.spacepixels.board.Board.read(file);
        assertEquals("review", board.title);
        assertEquals("the light curve", board.panel("plot").note);
        var blink = new eu.startales.spacepixels.board.Board.Panel();
        blink.id = "T9";
        blink.blink = new eu.startales.spacepixels.board.Board.Blink();
        for (String[] place : new String[][]{{"prepared", "1", "10"}, {"prepared", "9", "10"}, {"nosuch", "1", "10"}, {"prepared", "2", "100000"}}) {
            var c = new eu.startales.spacepixels.board.Board.Cutout();
            c.session = place[0];
            c.frame = place[1];
            c.x = Double.parseDouble(place[2]);
            c.y = 10;
            blink.blink.cutouts.add(c);
        }
        board.panels.add(blink);
        board.write(file);
        var review = new eu.startales.spacepixels.board.BoardReview();
        review.set(board.panel("plot"), eu.startales.spacepixels.board.BoardReview.ARTEFACT, "a satellite");
        var place = new eu.startales.spacepixels.board.BoardReview.Position();
        place.session = "prepared";
        place.frame = "1";
        place.x = 11.25;
        place.y = 9.5;
        place.centroid = true;
        place.snr = 7.5;
        review.setPosition(board.panel("T9"), 1, place);
        review.write(eu.startales.spacepixels.board.Board.reviewFile(file));

        Run read = run("board", "review", "--workspace", root.getPath());
        assertEquals(read.json.toString(), CliException.INVALID_INPUT, read.exitCode);
        assertEquals(1, read.json.get("marked").getAsInt());
        JsonObject plot = read.json.getAsJsonArray("panels").get(0).getAsJsonObject();
        assertEquals("artefact", plot.get("mark").getAsString());
        assertEquals("a satellite", plot.get("comment").getAsString());
        assertFalse(plot.get("changedSinceMarked").getAsBoolean());
        JsonObject given = read.json.getAsJsonArray("panels").get(1).getAsJsonObject().getAsJsonArray("positions").get(0).getAsJsonObject();
        assertEquals(1, given.get("cutout").getAsInt());
        assertEquals(11.25, given.get("x").getAsDouble(), 0);
        assertTrue(given.get("centroid").getAsBoolean());
        assertEquals(1, read.json.get("marked").getAsInt());
        String problems = read.json.getAsJsonArray("problems").toString();
        assertEquals(problems, 3, read.json.getAsJsonArray("problems").size());
        assertTrue(problems, problems.contains("T9: cut-out 2: Frame 9 is not among the 5 frames"));
        assertTrue(problems, problems.contains("T9: cut-out 3: No session folder nosuch"));
        assertTrue(problems, problems.contains("T9: cut-out 4: the centre is outside the frame"));

        Run removed = run("board", "review", "--remove", "plot", "--workspace", root.getPath());
        assertEquals(1, removed.json.getAsJsonArray("panels").size());
        assertEquals("artefact", removed.json.getAsJsonArray("marksOfRemovedPanels").get(0).getAsJsonObject().get("mark").getAsString());
        assertEquals(CliException.INVALID_INPUT, run("board", "review", "--panel", "x", "--picture", "missing.png", "--workspace", root.getPath()).exitCode);
        assertEquals(CliException.INVALID_INPUT, run("board", "nosuch", "--workspace", root.getPath()).exitCode);
    }

    /**
     * Arguments read from a file reach the command whole, with quotes and characters the Windows launchers would
     * split or act on; blank lines are skipped, a byte-order mark is dropped, and @@ gives an argument starting with @.
     */
    @Test public void argumentFilesPassTextWhole() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode);
        File png = temporary.newFile("plot.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(20, 10, java.awt.image.BufferedImage.TYPE_BYTE_GRAY), "png", png);
        String note = "RMS 0.048\", a 6.2; 0.168\" & b | c > d ±1° \"";
        File arguments = temporary.newFile("args.txt");
        Files.writeString(arguments.toPath(), "\uFEFFboard\nreview\n\n--panel\nplot\r\n--note\n" + note + "\n--picture\n" + png.getPath() + "\n",
                StandardCharsets.UTF_8);
        Run picture = run("@" + arguments.getPath(), "--title", "@@home", "--workspace", root.getPath());
        assertEquals(picture.json.toString(), 0, picture.exitCode);
        var board = eu.startales.spacepixels.board.Board.read(new File(root, "boards/review" + eu.startales.spacepixels.board.Board.SUFFIX));
        assertEquals(note, board.panel("plot").note);
        assertEquals("@home", board.panel("plot").title);

        Run missing = run("board", "@" + new File(root, "nosuch.txt").getPath());
        assertEquals(CliException.INVALID_INPUT, missing.exitCode);
        assertTrue(missing.json.toString(), missing.json.get("problem").getAsString().startsWith("Cannot read the argument file"));
    }

    /**
     * init works on a single session folder directly; PreparedFolders resolves prepared_<timestamp> (newest completed
     * mono16 wins) and direct mono16 frame_*.fit, while rejecting non-mono16 frame_*.fit so prepare runs first.
     * Publishing and removing working folders is tested in SessionPreparationTest.
     */
    @Test public void initSupportsASingleSessionFolderAndPreparedSubfolderLayout() throws Exception {
        Path single = SyntheticDatasetFactory.createMono16FitsSequence(temporary.newFolder("single_parent").toPath(), "single_night", 5);
        Run init = run("init", single.toString(), "--site", "W84");
        assertEquals(init.log + init.json, 0, init.exitCode);
        assertTrue(new File(single.toFile(), Workspace.FILE_NAME).isFile());
        assertEquals(1, init.json.getAsJsonArray("sessions").size());
        JsonObject session = init.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        assertEquals("single_night", session.get("name").getAsString());
        assertEquals(5, session.get("frames").getAsInt());
        assertEquals("solve", session.get("next").getAsString());
        assertEquals(single.toFile(), eu.startales.spacepixels.board.BoardFrames.framesFolder(single.toFile(), "single_night"));

        // PreparedFolders resolves newest completed prepared_<timestamp> directly inside the session folder.
        File dataset = temporary.newFolder("dataset_prepared");
        SyntheticDatasetFactory.createMono16FitsSequence(dataset.toPath(), "prepared_20261202_100000", 3);
        Files.writeString(dataset.toPath().resolve("prepared_20261202_100000/preparation.json"), "{\"outcome\":\"COMPLETED\"}");
        SyntheticDatasetFactory.createMono16FitsSequence(dataset.toPath(), "prepared_20261202_110000", 3);
        Files.writeString(dataset.toPath().resolve("prepared_20261202_110000/preparation.json"), "{\"outcome\":\"FAILED\"}");
        // An interrupted prepared_<timestamp> without preparation.json is ignored too.
        SyntheticDatasetFactory.createMono16FitsSequence(dataset.toPath(), "prepared_20261202_120000", 1);
        assertEquals(new File(dataset, "prepared_20261202_100000"),
                eu.startales.spacepixels.preparation.PreparedFolders.latest(dataset));

        // Direct non-mono16 frame_*.fit (32-bit float or 16-bit colour) is NOT considered prepared until converted.
        File floatNamedAsFrame = temporary.newFolder("float_named_as_frame");
        Path rawFloat = SyntheticDatasetFactory.createMono32FloatFitsSequence(temporary.newFolder("src_f32").toPath(), "f32", 3);
        int idx = 1;
        try (var stream = Files.list(rawFloat)) {
            for (Path p : stream.filter(Files::isRegularFile).sorted().toList()) {
                Files.copy(p, floatNamedAsFrame.toPath().resolve(String.format("frame_%06d.fit", idx++)));
            }
        }
        assertEquals(null, eu.startales.spacepixels.preparation.PreparedFolders.latest(floatNamedAsFrame));

    }

    /**
     * Direct single-folder detect works without init: defaults to HTML report, Auto-Tune maximum (stop on failure),
     * automatic conversion (float32, 16-bit colour, XISF, compressed .fz -> mono16), honors strict/data-only/none,
     * and automatically picks up saved sky_catalogue.json and solar_system.json sidecars.
     */
    @Test public void detectFolderWorksWithoutInitConvertsAllFormatsAndUsesSavedSidecars() throws Exception {
        Path home = temporary.newFolder("cli_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("direct").toPath();
            Path profile = SyntheticDatasetFactory.writeDetectionProfile(root, "profile.json",
                    SyntheticDatasetFactory.createSyntheticDetectionConfig());

            // 1. Default HTML report on ready mono16 without init (no spacepixels_workspace.json written).
            Path mono = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root, "mono16", 5);
            // Save a sky catalogue and solar-system predictions in the folder to verify they are picked up automatically.
            var files = new eu.startales.spacepixels.fits.FitsImportService(mono.toFile(), null).readFiles();
            var wcs = eu.startales.spacepixels.fits.WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
            var field = eu.startales.spacepixels.skycatalog.SkyField.of(wcs, files[0].getSizeWidth(), files[0].getSizeHeight());
            var cat = new eu.startales.spacepixels.skycatalog.SkyCatalogue();
            cat.field = field;
            cat.starMagnitudeLimit = 18.0;
            cat.fetchedAtUtc = "2026-12-02T00:00:00Z";
            var star = new eu.startales.spacepixels.skycatalog.SkyCatalogue.Star();
            star.sourceId = "123456789012345678"; star.ra = field.centerRa; star.dec = field.centerDec; star.g = 14.0;
            cat.stars = new java.util.ArrayList<>(List.of(star));
            eu.startales.spacepixels.skycatalog.SkyCatalogueStore.save(mono.toFile(), cat);
            var sso = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
            sso.field = field; sso.magnitudeLimit = 24.0; sso.source = "JPL Horizons"; sso.fetchedAtUtc = "2026-12-02T00:00:00Z";
            sso.startMillis = files[0].getObservationTimestamp() - 60_000L;
            sso.endMillis = files[files.length - 1].getObservationTimestamp() + 60_000L;
            var body = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Body();
            body.name = "99999 TestAsteroid";
            var sample = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Sample();
            sample.timeMillis = files[0].getObservationTimestamp(); sample.ra = field.centerRa; sample.dec = field.centerDec;
            body.samples.add(sample);
            sso.bodies = new java.util.ArrayList<>(List.of(body));
            eu.startales.spacepixels.solarsystem.SolarSystemStore.save(mono.toFile(), sso);

            Run htmlRun = run("detect", "--folder", mono.toString(), "--profile", profile.toString(), "--auto-tune", "off");
            assertEquals(htmlRun.log + htmlRun.json, 0, htmlRun.exitCode);
            assertFalse("direct folder detect does not create a workspace file", new File(mono.toFile(), Workspace.FILE_NAME).exists());
            assertFalse(htmlRun.json.get("inputWasPrepared").getAsBoolean());
            assertEquals("point", htmlRun.json.get("search").getAsString());
            File reportFile = new File(htmlRun.json.get("reportFile").getAsString());
            assertTrue(reportFile.isFile());
            assertEquals("detection_report.html", reportFile.getName());
            String reportData = Files.readString(reportFile.toPath().resolveSibling("report-data.json"), StandardCharsets.UTF_8);
            assertTrue("saved solar_system.json picked up automatically", reportData.contains("99999 TestAsteroid"));

            // 2. --data-only writes only report-data.json and detection_config.json; --report none writes no report.
            Run dataRun = run("detect", "--folder", mono.toString(), "--profile", profile.toString(), "--auto-tune", "off", "--data-only");
            assertEquals(dataRun.log + dataRun.json, 0, dataRun.exitCode);
            File dataFile = new File(dataRun.json.get("reportFile").getAsString());
            assertEquals("report-data.json", dataFile.getName());
            assertEquals(java.util.Set.of("report-data.json", "detection_config.json"),
                    java.util.Arrays.stream(dataFile.getParentFile().list()).collect(java.util.stream.Collectors.toSet()));

            Run noneRun = run("detect", "--folder", mono.toString(), "--profile", profile.toString(), "--auto-tune", "off", "--report", "none");
            assertEquals(noneRun.log + noneRun.json, 0, noneRun.exitCode);
            assertTrue(noneRun.json.get("reportFile").isJsonNull());
            assertEquals("skipped", noneRun.json.getAsJsonArray("stages").get(5).getAsJsonObject().get("status").getAsString());

            // 3. Default Auto-Tune is maximum and default on-auto-tune-error is stop: 3 frames fail Auto-Tune by default,
            //    and succeed with --on-auto-tune-error use-profile.
            Path threeFrames = SyntheticDatasetFactory.createMono16FitsSequence(root, "three", 3);
            Run stopTune = run("detect", "--folder", threeFrames.toString(), "--profile", profile.toString(), "--report", "none");
            assertEquals(stopTune.log + stopTune.json, CliException.INTERNAL, stopTune.exitCode);
            assertEquals("failed", stopTune.json.get("status").getAsString());

            Run fallbackTune = run("detect", "--folder", threeFrames.toString(), "--profile", profile.toString(),
                    "--on-auto-tune-error", "use-profile", "--report", "none");
            assertEquals(fallbackTune.log + fallbackTune.json, 0, fallbackTune.exitCode);
            assertTrue(fallbackTune.json.get("autoTune").getAsString().startsWith("failed, ran with the profile as given"));

            // 4. Default conversion handles float32 mono, 16-bit RGB colour, XISF and compressed .fits.fz -> mono16;
            //    --input-preparation strict refuses float32.
            Path float32 = SyntheticDatasetFactory.createMono32FloatFitsSequence(root, "float32", 5);
            Run strictFloat = run("detect", "--folder", float32.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--input-preparation", "strict", "--report", "none");
            assertEquals(CliException.INTERNAL, strictFloat.exitCode);
            assertTrue(strictFloat.json.get("problem").getAsString().contains("Expected uncompressed 16-bit monochrome FITS files."));

            Run convFloat = run("detect", "--folder", float32.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--outliers", "clip", "--report", "data");
            assertEquals(convFloat.log + convFloat.json, 0, convFloat.exitCode);
            assertTrue(convFloat.json.get("inputWasPrepared").getAsBoolean());

            Path color16 = SyntheticDatasetFactory.createColor16FitsSequence(root, "color16", 5);
            Run convColor = run("detect", "--folder", color16.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--report", "data");
            assertEquals(convColor.log + convColor.json, 0, convColor.exitCode);
            assertTrue(convColor.json.get("inputWasPrepared").getAsBoolean());

            Path xisf = SyntheticDatasetFactory.createGrayFloatXisfSequence(root, "xisf", 5);
            Run convXisf = run("detect", "--folder", xisf.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--outliers", "clip", "--report", "data");
            assertEquals(convXisf.log + convXisf.json, 0, convXisf.exitCode);
            assertTrue(convXisf.json.get("inputWasPrepared").getAsBoolean());

            // Compressed 32-bit float .fits.fz -> automatically decompressed and converted to 16-bit mono.
            Path fzDir = Files.createDirectories(root.resolve("compressed_fz"));
            try (var srcFiles = Files.list(float32)) {
                for (Path src : srcFiles.filter(Files::isRegularFile).sorted().toList()) {
                    try (nom.tam.fits.Fits in = new nom.tam.fits.Fits(src.toFile()); nom.tam.fits.Fits out = new nom.tam.fits.Fits()) {
                        var imgHdu = (nom.tam.fits.ImageHDU) in.getHDU(0);
                        var compressed = nom.tam.image.compression.hdu.CompressedImageHDU.fromImageHDU(imgHdu);
                        compressed.setCompressAlgorithm("GZIP_1");
                        compressed.compress();
                        out.addHDU(compressed);
                        out.write(fzDir.resolve(src.getFileName() + ".fz").toFile());
                    }
                }
            }
            Run convFz = run("detect", "--folder", fzDir.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--outliers", "clip", "--report", "data");
            assertEquals(convFz.log + convFz.json, 0, convFz.exitCode);
            assertTrue(convFz.json.get("inputWasPrepared").getAsBoolean());

            // Compressed 16-bit RGB colour .fits.fz -> automatically decompressed and converted to 16-bit mono.
            Path fzColorDir = Files.createDirectories(root.resolve("compressed_color_fz"));
            try (var srcFiles = Files.list(color16)) {
                for (Path src : srcFiles.filter(Files::isRegularFile).sorted().toList()) {
                    try (nom.tam.fits.Fits in = new nom.tam.fits.Fits(src.toFile()); nom.tam.fits.Fits out = new nom.tam.fits.Fits()) {
                        var imgHdu = (nom.tam.fits.ImageHDU) in.getHDU(0);
                        var compressed = nom.tam.image.compression.hdu.CompressedImageHDU.fromImageHDU(imgHdu);
                        compressed.setCompressAlgorithm("GZIP_1");
                        compressed.compress();
                        out.addHDU(compressed);
                        out.write(fzColorDir.resolve(src.getFileName() + ".fz").toFile());
                    }
                }
            }
            Run convColorFz = run("detect", "--folder", fzColorDir.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--report", "data");
            assertEquals(convColorFz.log + convColorFz.json, 0, convColorFz.exitCode);
            assertTrue(convColorFz.json.get("inputWasPrepared").getAsBoolean());

            // 5. Quality warning warns by default and stops with --on-quality-warning stop; invalid options fail with exit code 2.
            Path spikes = SyntheticDatasetFactory.createUncalibratedMono16FitsSequence(root, "spikes", 5, 50);
            Run warnQuality = run("detect", "--folder", spikes.toString(), "--profile", profile.toString(), "--auto-tune", "off", "--report", "none");
            assertEquals(warnQuality.log + warnQuality.json, 0, warnQuality.exitCode);
            assertTrue(warnQuality.json.get("warning").getAsString().contains("hot-pixel density"));

            Run stopQuality = run("detect", "--folder", spikes.toString(), "--profile", profile.toString(),
                    "--auto-tune", "off", "--on-quality-warning", "stop", "--report", "none");
            assertEquals(CliException.INVALID_INPUT, stopQuality.exitCode);
            assertEquals("stopped", stopQuality.json.get("status").getAsString());
            assertEquals("quality-warning", stopQuality.json.get("stage").getAsString());

            assertEquals(CliException.INVALID_INPUT, run("detect", "--folder", mono.toString(), "--gpu", "tpu").exitCode);
            assertEquals(CliException.INVALID_INPUT, run("detect", "--folder", mono.toString(), "--max-category-items", "-1").exitCode);
            assertEquals(CliException.INVALID_INPUT, run("detect", "--folder", mono.toString(), "--report", "html", "--data-only").exitCode);
            assertEquals(CliException.INVALID_INPUT, run("detect", "--folder", mono.toString(), "--workspace", root.toString()).exitCode);
        } finally {
            if (originalHome == null) System.clearProperty("user.home");
            else System.setProperty("user.home", originalHome);
        }
    }

    /** --solver lists the solvers in the order to try them, once each; the default is the online service. */
    @Test public void solversAreTriedInTheGivenOrder() {
        assertEquals(List.of(PlateSolveService.Solver.ASTROMETRY_NET), SpacePixelsCli.solvers(null));
        assertEquals(List.of(PlateSolveService.Solver.ASTAP, PlateSolveService.Solver.LOCAL_SOLVER, PlateSolveService.Solver.ASTROMETRY_NET),
                SpacePixelsCli.solvers("astap, local,ASTROMETRY-NET,astap"));
    }

    /** CLI.md documents every command and every option the help gives. */
    /**
     * exclude: frames named by number or file name, or marked Exclude on a frame-check board, are saved beside the
     * frames, listed, taken back with --include or --clear, and detection lists an excluded frame as rejected with
     * its own reason while the others keep their numbers.
     */
    @Test public void excludeLeavesFramesOutAndDetectionHonoursIt() throws Exception {
        Path home = temporary.newFolder("exclude_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("exclude").toPath();
            Path profile = SyntheticDatasetFactory.writeDetectionProfile(root, "profile.json",
                    SyntheticDatasetFactory.createSyntheticDetectionConfig());
            Path frames = SyntheticDatasetFactory.createMono16FitsSequence(root, "frames", 6);
            String second = new eu.startales.spacepixels.fits.FitsImportService(frames.toFile(), null).readFiles()[1].getFileName();

            Run listed = run("exclude", "--folder", frames.toString());
            assertEquals(listed.log + listed.json, 0, listed.exitCode);
            assertEquals(0, listed.json.getAsJsonArray("excluded").size());
            assertEquals(6, listed.json.get("frames").getAsInt());

            Run excluded = run("exclude", "--folder", frames.toString(), "--frames", "2");
            assertEquals(excluded.log + excluded.json, 0, excluded.exitCode);
            assertTrue(excluded.json.get("changed").getAsBoolean());
            var entry = excluded.json.getAsJsonArray("excluded").get(0).getAsJsonObject();
            assertEquals(2, entry.get("frame").getAsInt());
            assertEquals(second, entry.get("file").getAsString());
            assertTrue(new File(frames.toFile(), eu.startales.spacepixels.detection.FrameExclusions.FILE_NAME).isFile());

            Run detected = run("detect", "--folder", frames.toString(), "--profile", profile.toString(), "--auto-tune", "off",
                    "--data-only");
            assertEquals(detected.log + detected.json, 0, detected.exitCode);
            var data = JsonParser.parseString(Files.readString(Path.of(detected.json.get("reportFile").getAsString()),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue("the excluded frame is listed as rejected under its own number",
                    data.getAsJsonArray("rejectedFrames").asList().stream().anyMatch(n -> n.getAsInt() == 2));

            assertEquals(2, run("exclude", "--folder", frames.toString(), "--frames", "5," + second).json
                    .getAsJsonArray("excluded").size());
            Run included = run("exclude", "--folder", frames.toString(), "--frames", "2", "--include");
            assertEquals(1, included.json.getAsJsonArray("excluded").size());
            assertEquals(5, included.json.getAsJsonArray("excluded").get(0).getAsJsonObject().get("frame").getAsInt());
            Run cleared = run("exclude", "--folder", frames.toString(), "--clear");
            assertEquals(0, cleared.json.getAsJsonArray("excluded").size());
            assertFalse(new File(frames.toFile(), eu.startales.spacepixels.detection.FrameExclusions.FILE_NAME).exists());

            assertEquals(CliException.INVALID_INPUT, run("exclude", "--folder", frames.toString(), "--frames", "7").exitCode);
            assertEquals(CliException.INVALID_INPUT, run("exclude", "--folder", frames.toString(), "--include").exitCode);

            // A frame-check board: only the panels marked Exclude are excluded.
            var board = new eu.startales.spacepixels.board.Board();
            board.title = "check";
            board.marks = List.of("exclude", "keep");
            board.frameCheck = new eu.startales.spacepixels.board.Board.FrameCheck();
            board.frameCheck.folder = frames.toAbsolutePath().toString();
            for (int i = 0; i < 2; i++) {
                var panel = new eu.startales.spacepixels.board.Board.Panel();
                panel.id = "frame-" + (i + 3);
                panel.title = "Frame " + (i + 3);
                panel.picture = "none.png";
                panel.frame = new eu.startales.spacepixels.fits.FitsImportService(frames.toFile(), null).readFiles()[i + 2].getFileName();
                board.panels.add(panel);
            }
            File boardFile = root.resolve("frame-check.board.json").toFile();
            board.write(boardFile);
            var review = new eu.startales.spacepixels.board.BoardReview();
            review.set(board.panels.get(0), "exclude", null, board.marks());
            review.set(board.panels.get(1), "keep", null, board.marks());
            review.write(eu.startales.spacepixels.board.Board.reviewFile(boardFile));
            Run fromBoard = run("exclude", "--board", boardFile.toString());
            assertEquals(fromBoard.log + fromBoard.json, 0, fromBoard.exitCode);
            assertEquals(1, fromBoard.json.getAsJsonArray("excluded").size());
            assertEquals(3, fromBoard.json.getAsJsonArray("excluded").get(0).getAsJsonObject().get("frame").getAsInt());
            // With --frames too: fromBoard lists only the board's frames.
            Run both = run("exclude", "--board", boardFile.toString(), "--frames", "5");
            assertEquals(both.log + both.json, 0, both.exitCode);
            assertEquals(1, both.json.getAsJsonArray("fromBoard").size());
            assertEquals(2, both.json.getAsJsonArray("excluded").size());
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    /**
     * offsets compares a known object's reported positions (here a faint mover's saved sub-stacks) with the session's
     * saved Horizons positions for it: each offset, the object's mean, the session's and the run's summary; an object
     * whose prediction has no orbit is skipped with its reason; nothing is written.
     */
    @Test public void offsetsCompareKnownObjectsWithHorizons() throws Exception {
        File root = temporary.newFolder("offsets_root");
        Path sessionDir = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "s1", 6);
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--latitude", "-30.1", "--longitude", "-70.8", "--altitude", "2200").exitCode);
        File prepared = Workspace.find(root).sessions(List.of("s1")).getFirst().prepared();
        var files = new eu.startales.spacepixels.fits.FitsImportService(prepared, null).readFiles();
        long t0 = files[0].getObservationTimestamp();
        var frames = new StringBuilder();
        var path = new StringBuilder();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) { frames.append(','); path.append(','); }
            frames.append(String.format(java.util.Locale.US,
                    "{\"fileName\":\"%s\",\"width\":%d,\"height\":%d,\"timestampMillis\":%d,\"exposureMillis\":%d}",
                    files[i].getFileName(), files[i].getSizeWidth(), files[i].getSizeHeight(),
                    files[i].getObservationTimestamp(), files[i].getExposureDurationMillis()));
            path.append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":40.0}", i + 1, 20.0 + 2 * i));
        }
        String mover = "\"x\":20,\"y\":40,\"referenceTimeMillis\":" + t0 + ",\"vxPixelsPerMinute\":0.5,\"vyPixelsPerMinute\":0,\"fittedPositions\":[" + path + "]";
        File report = report(prepared, "detections_20261213_100000", "{\"inputFrames\":[" + frames + "],\"findings\":[],"
                + "\"faintMovers\":[{\"id\":\"FM1\"," + mover + "},{\"id\":\"FM2\"," + mover + "}],"
                + "\"faintMoverSearch\":{\"status\":\"completed\",\"fwhmPixels\":2.5}}", System.currentTimeMillis());
        Files.writeString(report.toPath().resolve("detection_config.json"), "{\"faintMoverMode\":1}");
        // Both identified later; FM1 as an asteroid with a Horizons orbit, FM2 as one with only a straight-line motion.
        var later = new java.util.LinkedHashMap<String, eu.startales.spacepixels.mpc.LaterIdentifications.Entry>();
        for (String[] known : new String[][]{{"FM1", "(2023 FY30)"}, {"FM2", "(2014 PR54)"}}) {
            var e = new eu.startales.spacepixels.mpc.LaterIdentifications.Entry();
            e.id = known[0];
            e.status = "known";
            e.names = List.of(known[1]);
            later.put(e.id, e);
        }
        eu.startales.spacepixels.mpc.LaterIdentifications.save(report, later);
        // Saved sub-stacks of FM1 at RA 150° + 0.01°/h, Dec 20°; Horizons puts it 0.3" west and 0.1" north of them.
        var entry = new eu.startales.spacepixels.mpc.SavedMeasurements.Entry();
        entry.id = "FM1";
        entry.subStacks = new ArrayList<>();
        double cos = Math.cos(Math.toRadians(20));
        for (int idx : new int[]{0, 2, 4}) {
            var sub = new eu.startales.spacepixels.mpc.SavedMeasurements.SavedSubStack();
            sub.firstCutout = idx; sub.lastCutout = idx + 1; sub.frames = 2;
            sub.midpointMillis = files[idx].getObservationTimestamp() + 15_000L;
            sub.exposureMillis = 30_000L; sub.x = 20 + 2 * idx; sub.y = 40; sub.snr = 12.0;
            var obs = new eu.startales.spacepixels.mpc.SavedMeasurements.SavedObservation();
            obs.frameNumber = idx + 1; obs.midpointMillis = sub.midpointMillis; obs.exposureMillis = 30_000L;
            obs.x = sub.x; obs.y = sub.y;
            obs.raDegrees = 150 + 0.01 * (sub.midpointMillis - t0) / 3_600_000.0; obs.decDegrees = 20;
            obs.rmsRaArcsec = 0.2; obs.rmsDecArcsec = 0.2; obs.astCat = "Gaia3"; obs.notes = "K";
            sub.observation = obs;
            entry.subStacks.add(sub);
        }
        eu.startales.spacepixels.mpc.SavedMeasurements.save(report, Map.of("FM1", entry));
        var predictions = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
        predictions.field = new eu.startales.spacepixels.skycatalog.SkyField();
        predictions.observer = "IAU code W84";
        predictions.source = "JPL Horizons API 1.2";
        for (String[] known : new String[][]{{"(2023 FY30)", "JPL#12"}, {"(2014 PR54)", null}}) {
            var body = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Body();
            body.name = known[0];
            body.orbitSolution = known[1];
            for (int h = -1; h <= 2; h++) {
                var sample = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Sample();
                sample.timeMillis = t0 + h * 3_600_000L;
                sample.ra = 150 + 0.01 * h - 0.3 / 3600 / cos;
                sample.dec = 20 + 0.1 / 3600;
                sample.raSigmaArcsec = 0.05;
                sample.decSigmaArcsec = 0.05;
                body.samples.add(sample);
            }
            predictions.bodies.add(body);
        }
        eu.startales.spacepixels.solarsystem.SolarSystemStore.save(prepared, predictions);
        long modified = new File(report, eu.startales.spacepixels.mpc.SavedMeasurements.FILE_NAME).lastModified();

        Run offsets = run("offsets", "--workspace", root.getPath());
        assertEquals(offsets.log + offsets.json, 0, offsets.exitCode);
        var session = offsets.json.getAsJsonArray("sessions").get(0).getAsJsonObject();
        var objects = session.getAsJsonArray("objects");
        assertEquals(session.toString(), 1, objects.size());
        var fm1 = objects.get(0).getAsJsonObject();
        assertEquals("(2023 FY30)", fm1.get("name").getAsString());
        assertEquals(3, fm1.getAsJsonArray("offsets").size());
        assertEquals("sub-stack", fm1.getAsJsonArray("offsets").get(0).getAsJsonObject().get("measured").getAsString());
        assertEquals(0.3, fm1.get("meanRaArcsec").getAsDouble(), 1e-3);
        assertEquals(-0.1, fm1.get("meanDecArcsec").getAsDouble(), 1e-3);
        assertTrue(session.getAsJsonArray("skipped").toString(), session.getAsJsonArray("skipped").toString().contains("no Horizons orbit"));
        var summary = offsets.json.getAsJsonObject("summary").getAsJsonObject("subStacks");
        assertEquals(3, summary.get("positions").getAsInt());
        assertEquals(0.3, summary.get("rmsRaArcsec").getAsDouble(), 1e-3);
        assertEquals(0, summary.getAsJsonArray("outliers").size());
        assertFalse(offsets.json.getAsJsonObject("summary").has("singleFrames"));
        assertEquals(modified, new File(report, eu.startales.spacepixels.mpc.SavedMeasurements.FILE_NAME).lastModified());
    }

    /**
     * The magnitudes of the positions going into a file are measured together with all the reportable positions of
     * their night, so leaving one out does not change the others; a position without its night's list stands alone.
     */
    @Test public void magnitudesAreMeasuredWithTheWholeNight() {
        var a = new eu.startales.spacepixels.mpc.MpcObservation(1, 3_000, 60_000, 1, 1, 1, 1, 0.1, 0.1, "Gaia3", "");
        var b = new eu.startales.spacepixels.mpc.MpcObservation(2, 1_000, 60_000, 1, 1, 1, 1, 0.1, 0.1, "Gaia3", "");
        var c = new eu.startales.spacepixels.mpc.MpcObservation(3, 2_000, 60_000, 1, 1, 1, 1, 0.1, 0.1, "Gaia3", "");
        var alone = new eu.startales.spacepixels.mpc.MpcObservation(4, 500, 60_000, 1, 1, 1, 1, 0.1, 0.1, "Gaia3", "");
        var night = List.of(a, b, c);
        Map<eu.startales.spacepixels.mpc.MpcObservation, List<eu.startales.spacepixels.mpc.MpcObservation>> with =
                Map.of(a, night, b, night, c, night);
        assertEquals(List.of(b, c, a), eu.startales.spacepixels.mpc.ExportMagnitudes.measuredTogether(List.of(a, b), with));
        assertEquals(List.of(b, c, a), eu.startales.spacepixels.mpc.ExportMagnitudes.measuredTogether(List.of(a), with));
        assertEquals(List.of(alone), eu.startales.spacepixels.mpc.ExportMagnitudes.measuredTogether(List.of(alone), with));
    }

    @Test public void everyCommandAndOptionIsDocumented() throws Exception {
        String manual = Files.readString(Path.of("CLI.md"), StandardCharsets.UTF_8);
        for (String command : new String[]{"init", "inventory", "prepare", "solve", "detect", "objects", "identify", "offsets", "itf", "link", "object", "orbit", "coverage", "recover", "stamps", "export", "board", "exclude", "quality", "tune", "profile", "sky", "sources", "transients", "evidence", "context"}) {
            assertTrue("CLI.md has no section for " + command, manual.contains("### `" + command + "`"));
            var options = java.util.regex.Pattern.compile("--[a-z-]+").matcher(Help.text(command));
            while (options.find()) assertTrue(command + " option " + options.group() + " is not in CLI.md", manual.contains(options.group()));
        }
    }

    /** The For agents section says what every command changes, so an agent's settings can tell reading from writing. */
    @Test public void forAgentsSaysWhatEveryCommandChanges() throws Exception {
        String manual = Files.readString(Path.of("CLI.md"), StandardCharsets.UTF_8);
        int from = manual.indexOf("\n## For agents");
        assertTrue("CLI.md has no For agents section", from >= 0);
        String section = manual.substring(from, manual.indexOf("\n## ", from + 1));
        String help = Files.readString(Path.of("src/main/java/eu/startales/spacepixels/tools/cli/Help.java"), StandardCharsets.UTF_8);
        var commands = java.util.regex.Pattern.compile("case \"([a-z]+)\": return").matcher(help);
        int checked = 0;
        while (commands.find()) {
            String command = commands.group(1);
            if (command.equals("help")) continue;
            assertTrue("For agents does not say what " + command + " changes",
                    java.util.regex.Pattern.compile("(?m)^\\|[^\\n]*`" + command + "`[^\\n]*\\|").matcher(section).find());
            checked++;
        }
        assertTrue("checked " + checked, checked > 25);
    }

    /**
     * context describes the workspace's only session as JSON, and --text prints the prompt alone; it writes nothing.
     * With several sessions and none named it lists them, and --report then needs the session.
     */
    @Test public void contextDescribesASessionOrTheWorkspace() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--latitude", "-30.1693", "--longitude", "-70.8063").exitCode());
        File workspaceFile = new File(root, Workspace.FILE_NAME);
        String before = Files.readString(workspaceFile.toPath());
        Run one = run("context", "--workspace", root.getPath());
        assertEquals(one.log, 0, one.exitCode);
        assertEquals("prepared", one.json.get("session").getAsString());
        assertEquals("W84", one.json.get("site").getAsString());
        assertTrue(one.json.get("prompt").getAsString().contains("session \"prepared\""));
        assertFalse(one.json.toString(), one.json.toString().contains("30.1693"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code = SpacePixelsCli.execute(new String[]{"context", "prepared", "--text", "--workspace", root.getPath()},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8), unused -> null);
        assertEquals(0, code);
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text, text.startsWith("I would like to discuss an astronomy dataset with you."));
        assertTrue(text, text.endsWith("My question:\n"));

        Path other = Files.createDirectories(root.toPath().resolve("other_visit"));
        Path later = SyntheticDatasetFactory.createMono16FitsSequence(temporary.newFolder("later").toPath(), "frames", 8);
        try (var frames = Files.list(root.toPath().resolve("prepared"))) {
            Files.copy(frames.sorted().findFirst().orElseThrow(), other.resolve("a_first.fit"));
        }
        try (var frames = Files.list(later)) {
            Files.copy(frames.sorted().toList().getLast(), other.resolve("b_later.fit"));
        }
        Run all = run("context", "--workspace", root.getPath());
        assertEquals(all.log, 0, all.exitCode);
        assertTrue(all.json.get("session").isJsonNull());
        String listing = all.json.get("prompt").getAsString();
        assertTrue(listing, listing.contains("  - prepared: frames in the session's folder, no report"));
        assertTrue(listing, listing.contains("  - other_visit: not prepared"));
        assertFalse(listing, listing.contains("  - raw:"));
        Run noSession = run("context", "--report", root.getPath(), "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, noSession.exitCode());
        Run two = run("context", "prepared", "other_visit", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, two.exitCode());
        assertEquals(before, Files.readString(workspaceFile.toPath()));
    }

    /** context --folder needs no workspace and cannot be combined with one; a failure prints JSON even with --text. */
    @Test public void contextOnAFolderNeedsNoWorkspace() throws Exception {
        File frames = SyntheticDatasetFactory.createMono16FitsSequence(temporary.newFolder("alone").toPath(), "frames", 4).toFile();
        Run run = run("context", "--folder", frames.getPath());
        assertEquals(run.log, 0, run.exitCode);
        assertTrue(run.json.get("workspace").isJsonNull());
        assertEquals(frames.getPath(), run.json.get("frames").getAsString());
        assertTrue(run.json.get("prompt").getAsString().contains("No command-line workspace yet."));
        assertEquals(CliException.INVALID_INPUT, run("context", "--folder", frames.getPath(), "--workspace", frames.getPath()).exitCode());
        Run missing = run("context", "--folder", new File(frames, "nothing").getPath(), "--text");
        assertEquals(CliException.INVALID_INPUT, missing.exitCode());
        assertTrue(missing.json.get("problem").getAsString().contains("No folder"));
    }
}
