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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
                new PrintStream(err, true, StandardCharsets.UTF_8));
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

    /** A mistyped option is refused, not ignored; the command's own options and --workspace are accepted. */
    @Test public void unknownOptionsAreRefused() throws Exception {
        File root = workspace();
        assertEquals(0, run("init", root.getPath(), "--site", "W84").exitCode());
        Run typo = run("detect", "--on-quality-warnng", "stop", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, typo.exitCode());
        assertTrue(typo.log(), typo.log().contains("Unknown option --on-quality-warnng for 'detect'"));
        Run other = run("inventory", "--html", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, other.exitCode());
        assertEquals(0, run("inventory", "--workspace", root.getPath()).exitCode());
        Run badValue = run("detect", "--on-mask-error", "ignore", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, badValue.exitCode());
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
     * A search counts as done when the session has a report of it newer than the profile and the session's products,
     * recorded by a run that asked for the same (search, Auto-Tune, settings, compute, a report at least as full), with
     * a completed faint-mover search; newer predictions make it out of date again.
     */
    @Test public void detectResumesFromUpToDateReports() throws Exception {
        File root = workspace();
        File profile = temporary.newFile("profile.json");
        assertEquals(0, run("init", root.getPath(), "--site", "W84", "--profile", profile.getPath()).exitCode);
        Workspace workspace = Workspace.find(root);
        WorkspaceSession session = workspace.sessions(List.of("prepared")).getFirst();
        File prepared = session.prepared();
        long t = System.currentTimeMillis() - 60_000;
        profile.setLastModified(t - 30_000);
        var data = eu.startales.spacepixels.tools.RunArguments.Report.DATA;
        var options = eu.startales.spacepixels.config.DetectionRunOptions.defaults();
        java.util.function.BiFunction<String, eu.startales.spacepixels.tools.RunArguments.Report, SessionSteps.RunRecord> record =
                (search, kind) -> {
                    var config = new io.github.ppissias.jtransient.config.DetectionConfig();
                    config.enableTrailedFaintMoverSearch = search.equals("trailed");
                    return SessionSteps.RunRecord.of(search, io.github.ppissias.jtransient.engine.AutoTuneProfile.MAXIMUM, config, options, kind);
                };
        Map<String, SessionSteps.RunRecord> request = Map.of("point", record.apply("point", data), "trailed", record.apply("trailed", data));
        File point = report(prepared, "detections_20261130_100000", "completed", t);
        record.apply("point", data).write(point);
        File trailed = report(prepared, "detections_20261130_100100", "completed", t + 1_000);
        record.apply("trailed", eu.startales.spacepixels.tools.RunArguments.Report.HTML).write(trailed);
        assertEquals(Map.of("point", point.getName(), "trailed", trailed.getName()), SessionSteps.upToDate(session, workspace, request));

        // A data-only report does not stand for an HTML request; an HTML one does.
        var html = eu.startales.spacepixels.tools.RunArguments.Report.HTML;
        assertEquals(Map.of("trailed", trailed.getName()), SessionSteps.upToDate(session, workspace,
                Map.of("point", record.apply("point", html), "trailed", record.apply("trailed", html))));
        // Another Auto-Tune level is another run.
        var config = new io.github.ppissias.jtransient.config.DetectionConfig();
        assertEquals(Map.of("trailed", trailed.getName()), SessionSteps.upToDate(session, workspace, Map.of("point",
                SessionSteps.RunRecord.of("point", null, config, options, data), "trailed", record.apply("trailed", data))));
        // A report without a record, or whose faint-mover search did not complete, is done again.
        File old = report(prepared, "detections_20261130_100200", "completed", t + 2_000);
        File truncated = report(prepared, "detections_20261130_100300", "truncated", t + 3_000);
        record.apply("point", data).write(truncated);
        assertEquals(Map.of("point", point.getName(), "trailed", trailed.getName()), SessionSteps.upToDate(session, workspace, request));

        File predictions = new File(prepared, "solar_system.json");
        Files.writeString(predictions.toPath(), "{}");
        predictions.setLastModified(t + 500);
        assertEquals(Map.of("trailed", trailed.getName()), SessionSteps.upToDate(session, workspace, request));
    }

    private static File report(File prepared, String name, String faintMoverStatus, long time) throws Exception {
        File report = new File(prepared, name);
        assertTrue(report.mkdir());
        Files.writeString(report.toPath().resolve("detection_config.json"), "{}");
        File data = new File(report, "report-data.json");
        Files.writeString(data.toPath(), "{\"faintMoverSearch\": {\"status\": \"" + faintMoverStatus + "\"}}");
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
        review.write(eu.startales.spacepixels.board.Board.reviewFile(file));

        Run read = run("board", "review", "--workspace", root.getPath());
        assertEquals(read.json.toString(), CliException.INVALID_INPUT, read.exitCode);
        assertEquals(1, read.json.get("marked").getAsInt());
        JsonObject plot = read.json.getAsJsonArray("panels").get(0).getAsJsonObject();
        assertEquals("artefact", plot.get("mark").getAsString());
        assertEquals("a satellite", plot.get("comment").getAsString());
        assertFalse(plot.get("changedSinceMarked").getAsBoolean());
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

    /** --solver lists the solvers in the order to try them, once each; the default is the online service. */
    @Test public void solversAreTriedInTheGivenOrder() {
        assertEquals(List.of(PlateSolveService.Solver.ASTROMETRY_NET), SpacePixelsCli.solvers(null));
        assertEquals(List.of(PlateSolveService.Solver.ASTAP, PlateSolveService.Solver.LOCAL_SOLVER, PlateSolveService.Solver.ASTROMETRY_NET),
                SpacePixelsCli.solvers("astap, local,ASTROMETRY-NET,astap"));
    }

    /** CLI.md documents every command and every option the help gives. */
    @Test public void everyCommandAndOptionIsDocumented() throws Exception {
        String manual = Files.readString(Path.of("CLI.md"), StandardCharsets.UTF_8);
        for (String command : new String[]{"init", "inventory", "prepare", "solve", "detect", "objects", "identify", "itf", "link", "orbit", "coverage", "recover", "stamps", "export", "board"}) {
            assertTrue("CLI.md has no section for " + command, manual.contains("### `" + command + "`"));
            var options = java.util.regex.Pattern.compile("--[a-z-]+").matcher(Help.text(command));
            while (options.find()) assertTrue(command + " option " + options.group() + " is not in CLI.md", manual.contains(options.group()));
        }
    }
}
