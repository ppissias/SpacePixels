package eu.startales.spacepixels.tools.cli;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.util.BuildInfo;
import eu.startales.spacepixels.util.DebugOutput;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The SpacePixels command line for batch searches of many sessions, for people and AI agents. A workspace is a
 * root folder whose subfolders each hold one session of calibrated frames ({@code init} creates it); the commands
 * prepare, solve and detect its sessions with the services the window and the API use. Every command writes one JSON
 * document to standard output and its progress to standard error, asks no questions, and ends with an exit code from
 * {@link CliException}. See CLI.md.
 */
public final class SpacePixelsCli {
    /** Version of the JSON output's layout. */
    static final int SCHEMA_VERSION = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();
    private static final Set<String> FLAGS = Set.of("html", "data-only", "again", "help", "keep-intermediates", "measure-faint-movers", "refresh", "all-pairs", "all-observations", "one-object", "check-schema", "no-magnitudes", "no-video", "no-pdf", "no-find-orb", "no-stack", "no-search", "include", "clear", "whole-ellipse", "link-reports", "all", "stack", "sub-stacks", "save", "screen-only", "keep-raw-cache", "save-converted-frames", "no-sensitivity", "save-candidates", "reuse-auto-tune", "regenerate-report", "text");

    /** Not instantiated. */
    private SpacePixelsCli() { }

    /** Runs one command and exits with its code. */
    public static void main(String[] args) {
        DebugOutput.configureApplicationLogging();
        System.setProperty("java.awt.headless", "true");
        // UTF-8 for both streams: the output carries names and text such as "·" and "°" on every platform.
        System.exit(execute(args, new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true,
                java.nio.charset.StandardCharsets.UTF_8), new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.err),
                true, java.nio.charset.StandardCharsets.UTF_8)));
    }

    /** Runs one command, writing its JSON to {@code out} and progress to {@code log}; returns the exit code. */
    static int execute(String[] args, PrintStream out, PrintStream log) {
        return execute(args, out, log, Workspace::lookUpStation);
    }

    /** As {@link #execute(String[], PrintStream, PrintStream)}, with the observatory-code lookup {@code init} uses. */
    static int execute(String[] args, PrintStream out, PrintStream log, Workspace.StationLookup stationLookup) {
        Arguments a;
        try {
            args = withArgumentFiles(args);
            a = Arguments.parse(args);
        } catch (CliException wrong) {
            // The command, when one was named, for the result: the options are what could not be read.
            String named = java.util.Arrays.stream(args).filter(arg -> !arg.startsWith("--") && !arg.startsWith("@")).findFirst()
                    .map(arg -> arg.toLowerCase(Locale.ROOT)).orElse(null);
            return refused(named, wrong, out, log);
        }
        if (a.command == null || a.command.equals("help") || a.flag("help")) {
            out.println(Help.text(a.command == null || a.command.equals("help") ? (a.positional.isEmpty() ? null : a.positional.get(0)) : a.command));
            return CliException.OK;
        }
        try {
            a.requireKnownOptions();
        } catch (CliException wrong) {
            return refused(a.command, wrong, out, log);
        }
        Map<String, Object> document = start(a.command);
        int code;
        try {
            code = run(a, document, log, stationLookup);
        } catch (CliException failure) {
            document.put("problem", failure.getMessage());
            code = failure.exitCode();
        } catch (Exception failure) {
            document.put("problem", failure.getClass().getSimpleName() + ": " + failure.getMessage());
            code = CliException.INTERNAL;
        }
        document.put("exitCode", code);
        // context --text: the prompt alone, ready to paste; a failure still gives the document with its problem.
        if (a.flag("text") && code == CliException.OK && document.get("prompt") instanceof String prompt) out.print(prompt);
        else out.println(GSON.toJson(document));
        return code;
    }

    /**
     * The arguments with each {@code @file} replaced by the file's lines, one argument per line (UTF-8; blank lines
     * are skipped, nothing else is changed). A note or title with {@code "} cannot pass safely through the Windows
     * launchers, which split or extend the arguments at quotes; from a file it reaches the command whole. A file's
     * lines are not read for further files. {@code @@text} gives the argument {@code @text}.
     */
    static String[] withArgumentFiles(String[] args) throws CliException {
        List<String> expanded = new ArrayList<>();
        for (String arg : args) {
            if (arg.startsWith("@@")) {
                expanded.add(arg.substring(1));
            } else if (arg.startsWith("@") && arg.length() > 1) {
                Path file = Path.of(arg.substring(1));
                List<String> lines;
                try {
                    lines = java.nio.file.Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8);
                } catch (java.io.IOException | RuntimeException unreadable) {
                    throw new CliException(CliException.INVALID_INPUT, "Cannot read the argument file " + file.toAbsolutePath()
                            + " (" + unreadable.getClass().getSimpleName() + (unreadable.getMessage() == null ? "" : ": " + unreadable.getMessage())
                            + "). It must be UTF-8 text with one argument per line.");
                }
                for (int i = 0; i < lines.size(); i++) {
                    String line = i == 0 && lines.get(0).startsWith("\uFEFF") ? lines.get(0).substring(1) : lines.get(i);
                    if (!line.isBlank()) expanded.add(line);
                }
            } else {
                expanded.add(arg);
            }
        }
        return expanded.toArray(String[]::new);
    }

    /** The start of every result: the schema, the command and the build. */
    private static Map<String, Object> start(String command) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("schemaVersion", SCHEMA_VERSION);
        document.put("command", command);
        document.put("version", BuildInfo.version("spacepixels"));
        return document;
    }

    /**
     * The parts of an export named on a command line: the keys (as one object with {@code --one-object}), or each
     * linked object of {@code --object <name,name,...>} with its detections and recovered places, one object each.
     */
    static List<StampSteps.Part> exportParts(Workspace workspace, Arguments a, PrintStream log) throws Exception {
        List<String> names = a.list("object");
        if (names.isEmpty()) {
            return List.of(StampSteps.part(workspace, a.positional, a.flag("all-observations"), a.flag("one-object"), List.of(), List.of(), log));
        }
        if (names.size() > 1 && !a.positional.isEmpty()) {
            throw new CliException(CliException.INVALID_INPUT, "Name keys with one --object only, or several objects without keys.");
        }
        List<StampSteps.Part> parts = new ArrayList<>();
        for (String name : names) {
            var target = LinkedObjects.target(workspace, a.positional, name);
            var objectFile = LinkedObjects.read(workspace, name);
            parts.add(StampSteps.part(workspace, target.keys(), a.flag("all-observations"), true, objectFile.places, objectFile.visits, log));
        }
        return parts;
    }

    /**
     * A command line that could not be read: the result with the problem on {@code out}, as for any other failure, so
     * a script reading the result sees why; the usage on {@code log} for a person.
     */
    private static int refused(String command, CliException wrong, PrintStream out, PrintStream log) {
        log.println(wrong.getMessage());
        log.println(Help.text(command));
        Map<String, Object> document = start(command);
        document.put("problem", wrong.getMessage());
        document.put("exitCode", wrong.exitCode());
        out.println(GSON.toJson(document));
        return wrong.exitCode();
    }

    private static int run(Arguments a, Map<String, Object> document, PrintStream log, Workspace.StationLookup stationLookup) throws Exception {
        if (a.command.equals("init")) {
            if (a.positional.size() != 1) throw new CliException(CliException.INVALID_INPUT, "init needs the workspace's root folder.");
            Integer minimum = a.integer("min-frames", null);
            Workspace workspace = Workspace.create(new File(a.positional.get(0)), a.option("site"), a.option("latitude"),
                    a.option("longitude"), a.option("altitude"), a.option("profile"), minimum, stationLookup);
            return inventory(workspace, document);
        }
        Workspace workspace = isDirectCommand(a) ? null : Workspace.find(new File(a.option("workspace") == null ? "." : a.option("workspace")));
        switch (a.command) {
            case "inventory":
                return inventory(workspace, document);
            case "prepare": {
                String siril = a.option("siril") != null ? a.option("siril") : workspace.config().sirilExecutablePath;
                Path executable = siril == null || siril.isBlank() ? null : Path.of(siril);
                boolean ownAlignment = ownAlignment(a.option("align"), executable);
                var negativeValues = negativeValues(a.option("negative-values"));
                var outliers = outliers(a.option("outliers"));
                boolean keepIntermediates = a.flag("keep-intermediates");
                int minimum = workspace.settings().minimumFrames;
                boolean named = !a.positional.isEmpty();
                return each(workspace, a, document, s -> !named && tooSmall(s, minimum)
                        ? skipped(s, "fewer than " + minimum + " images; name the session to prepare it anyway")
                        : SessionSteps.prepare(s, executable, negativeValues, outliers, keepIntermediates, ownAlignment, log));
            }
            case "solve": {
                List<PlateSolveService.Solver> solvers = solvers(a.option("solver"));
                eu.startales.spacepixels.skycatalog.GaiaRelease gaiaRelease = gaiaRelease(a.option("gaia"));
                var config = workspace.config();
                int minimum = workspace.settings().minimumFrames;
                boolean named = !a.positional.isEmpty();
                return each(workspace, a, document, s -> !named && tooSmall(s, minimum)
                        ? skipped(s, "fewer than " + minimum + " images and not prepared; name the session to solve it anyway")
                        : SessionSteps.solve(s, config, solvers, gaiaRelease, log));
            }
            case "detect": {
                String search = searchMode(a.option("search"));
                AutoTuneProfile tune = autoTune(a.option("auto-tune"));
                boolean again = a.flag("again");
                String profile = a.option("profile");
                String folder = a.option("folder");
                eu.startales.spacepixels.config.DetectionPolicies policies = detectionPolicies(a);
                eu.startales.spacepixels.tools.RunArguments.Report report = reportChoice(a);
                var inputPrep = inputPreparation(a.option("input-preparation"));
                var negativeValues = negativeValues(a.option("negative-values"));
                var outliers = outliers(a.option("outliers"));
                if (folder != null) {
                    if (a.option("workspace") != null || !a.positional.isEmpty()) {
                        throw new CliException(CliException.INVALID_INPUT,
                                "--folder runs on one folder without a workspace: do not combine it with --workspace or session names.");
                    }
                    return SessionSteps.detectFolder(new File(folder), profile, search, tune, report, a::option,
                            inputPrep, negativeValues, outliers, policies, document, log);
                }
                if (a.option("input-preparation") != null || a.option("negative-values") != null || a.option("outliers") != null) {
                    throw new CliException(CliException.INVALID_INPUT,
                            "--input-preparation, --negative-values and --outliers apply only to 'detect --folder <dir>'; "
                                    + "for workspace sessions, pass conversion options to 'prepare'.");
                }
                return each(workspace, a, document, s -> SessionSteps.detect(s, workspace, profile, search, tune, report, a::option,
                        inputPrep, negativeValues, outliers, again, policies, log));
            }
            case "objects": {
                Set<String> ids = Set.copyOf(a.list("ids"));
                boolean measure = a.flag("measure-faint-movers");
                return each(workspace, a, document, s -> ObjectSteps.objects(s, workspace, a.option("report"), measure, ids, log));
            }
            case "identify": {
                String objectName = a.option("object");
                if (objectName != null) {
                    if (!a.positional.isEmpty() || a.option("report") != null) {
                        throw new CliException(CliException.INVALID_INPUT,
                                "identify --object checks a linked object's recovered visits: do not combine it with session names or --report.");
                    }
                    document.put("workspace", workspace.root().getPath());
                    document.put("site", workspace.siteLabel());
                    var result = ObjectSteps.identifyObject(workspace, objectName, a.flag("again"), log);
                    document.putAll(result.document());
                    return result.exitCode();
                }
                boolean named = !a.positional.isEmpty();
                return each(workspace, a, document, s -> !named && s.reports().isEmpty() && a.option("report") == null
                        ? skipped(s, "no detection report")
                        : ObjectSteps.identify(s, workspace, a.option("report"), log));
            }
            case "offsets": {
                boolean subStacks = a.flag("sub-stacks");
                List<eu.startales.spacepixels.mpc.KnownOffsets.Offset> all = new ArrayList<>();
                int code = each(workspace, a, document, s -> OffsetSteps.offsets(s, workspace, a.option("report"), subStacks, all, log));
                document.put("summary", OffsetSteps.summaries(all));
                return code;
            }
            case "itf": {
                document.put("workspace", workspace.root().getPath());
                document.put("site", workspace.siteLabel());
                String objectName = a.option("object");
                if (objectName != null) {
                    if (!a.positional.isEmpty() || a.option("report") != null) {
                        throw new CliException(CliException.INVALID_INPUT,
                                "itf --object checks a linked object's recovered visits: do not combine it with session names or --report.");
                    }
                    document.putAll(ObjectSteps.itfObject(workspace, objectName, ObjectSteps.CACHED_ITF, a.flag("refresh"),
                            a.flag("again"), java.time.Instant.now(), log));
                    return CliException.OK;
                }
                document.putAll(ObjectSteps.itf(workspace, workspace.sessions(a.positional), a.option("report"), a.flag("refresh"), log));
                return CliException.OK;
            }
            case "link": {
                var d = eu.startales.spacepixels.mpc.NightLinker.Gates.defaults();
                var gates = new eu.startales.spacepixels.mpc.NightLinker.Gates(
                        a.number("max-days", d.maxDays()),
                        d.offsetArcmin(), d.offsetArcminPerDay(), d.slowArcsecPerHour(),
                        a.number("max-rms", d.maxRmsArcsec()),
                        d.minimumArcsecPerHour(), d.directionFromArcsecPerHour());
                document.put("workspace", workspace.root().getPath());
                document.putAll(LinkSteps.link(workspace, workspace.sessions(a.positional), gates, a.option("control"), a.flag("all-pairs"), log));
                return CliException.OK;
            }
            case "orbit": {
                List<String> times = a.list("at");
                document.putAll(LinkSteps.orbit(workspace, LinkedObjects.target(workspace, a.positional, a.option("object")), times, log));
                return CliException.OK;
            }
            case "coverage": {
                List<String> names = a.list("sessions");
                document.putAll(LinkSteps.coverage(workspace, LinkedObjects.target(workspace, a.positional, a.option("object")), workspace.sessions(names), log));
                return CliException.OK;
            }
            case "recover": {
                if (a.option("session") == null) throw new CliException(CliException.INVALID_INPUT, "recover needs --session <name>.");
                WorkspaceSession target = workspace.sessions(List.of(a.option("session"))).getFirst();
                Double radius = a.number("radius", null);
                if (radius != null && a.flag("whole-ellipse")) throw new CliException(CliException.INVALID_INPUT, "Give --radius or --whole-ellipse, not both.");
                document.putAll(LinkSteps.recover(workspace, LinkedObjects.target(workspace, a.positional, a.option("object")), target, radius,
                        a.flag("whole-ellipse"), a.flag("save"), log));
                return CliException.OK;
            }
            case "stamps": {
                Set<String> ids = Set.copyOf(a.list("ids"));
                int size = a.integer("size", eu.startales.spacepixels.board.Board.DEFAULT_SIZE);
                if (size < eu.startales.spacepixels.board.Board.MIN_SIZE || size > eu.startales.spacepixels.board.Board.MAX_SIZE) {
                    throw new CliException(CliException.INVALID_INPUT, "--size is " + eu.startales.spacepixels.board.Board.MIN_SIZE
                            + " to " + eu.startales.spacepixels.board.Board.MAX_SIZE + " pixels.");
                }
                return each(workspace, a, document, s -> StampSteps.stamps(s, a.option("report"), ids, size, log));
            }
            case "object": {
                if (a.positional.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "object needs the object's name.");
                File board = a.option("board") == null ? null : BoardSteps.file(workspace, a.option("board"));
                document.putAll(LinkedObjects.object(workspace, a.positional.getFirst(), a.positional.subList(1, a.positional.size()),
                        board, a.option("panel"), a.values("measure"), a.flag("clear"), a.flag("link-reports"), log));
                return CliException.OK;
            }
            case "evidence": {
                if (a.option("out") == null) throw new CliException(CliException.INVALID_INPUT, "evidence needs --out <folder>.");
                if (!a.positional.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "evidence takes linked objects: --object <name,name,...>.");
                int frames = EvidenceSteps.DEFAULT_FRAMES;
                if (a.option("frames") != null) {
                    try {
                        frames = Integer.parseInt(a.option("frames"));
                    } catch (NumberFormatException bad) {
                        throw new CliException(CliException.INVALID_INPUT, "--frames takes a whole number: " + a.option("frames"));
                    }
                }
                var request = new EvidenceSteps.Request(a.list("object"), new File(a.option("out")), a.option("title"),
                        a.option("subtitle"), a.option("by"), a.option("about") == null ? null : new File(a.option("about")),
                        a.option("reproduce") == null ? null : new File(a.option("reproduce")), frames,
                        a.option("ffmpeg") == null ? null : new File(a.option("ffmpeg")),
                        a.option("browser") == null ? null : new File(a.option("browser")),
                        a.option("find-orb") == null ? null : new File(a.option("find-orb")),
                        !a.flag("no-video"), !a.flag("no-pdf"), !a.flag("no-find-orb"),
                        a.flag("check-schema"), a.option("test-mpc"), a.values("offsets"));
                document.putAll(EvidenceSteps.evidence(workspace, request, log));
                return CliException.OK;
            }
            case "export": {
                if (a.option("out") == null) throw new CliException(CliException.INVALID_INPUT, "export needs --out <file.psv>.");
                File out = new File(a.option("out"));
                document.putAll(StampSteps.write(workspace, exportParts(workspace, a, log), out, !a.flag("no-magnitudes"), log));
                String psv = Files.readString(out.toPath(), StandardCharsets.UTF_8);
                if (a.flag("check-schema") || a.option("test-mpc") != null) document.put("schema", StampSteps.checkSchema(psv));
                if (a.option("test-mpc") != null) {
                    @SuppressWarnings("unchecked")
                    var schema = (Map<String, Object>) document.get("schema");
                    if (Boolean.TRUE.equals(schema.get("valid"))) {
                        var test = StampSteps.testWithMpc(psv, a.option("test-mpc"));
                        document.put("mpcTest", test);
                        if (!a.list("object").isEmpty()) {
                            LinkedObjects.recordMpcTest(workspace, a.list("object"), (String) test.get("atUtc"),
                                    (Integer) test.get("status"), (String) test.get("submissionId"));
                        }
                    } else document.put("mpcTest", Map.of("sent", false, "reason", "the file does not pass the ADES schema"));
                }
                return CliException.OK;
            }
            case "exclude": {
                File folder;
                if (a.option("folder") != null) {
                    if (!a.positional.isEmpty()) {
                        throw new CliException(CliException.INVALID_INPUT, "--folder names the frames: do not also name a session.");
                    }
                    folder = new File(a.option("folder"));
                } else if (!a.positional.isEmpty()) {
                    if (a.positional.size() > 1) throw new CliException(CliException.INVALID_INPUT, "exclude works on one session at a time.");
                    WorkspaceSession session = workspace.sessions(a.positional).getFirst();
                    folder = session.prepared();
                    if (folder == null) {
                        throw new CliException(CliException.NEEDS_OPTION, "Session " + session.name() + " is not prepared yet.");
                    }
                    document.put("workspace", workspace.root().getPath());
                    document.put("session", session.name());
                } else {
                    folder = null;
                }
                List<String> frames = a.list("frames");
                File board = a.option("board") == null ? null : new File(a.option("board"));
                if (a.flag("include") && frames.isEmpty() && board == null) {
                    throw new CliException(CliException.INVALID_INPUT, "--include needs --frames or --board.");
                }
                document.putAll(ExcludeSteps.exclude(folder, new ExcludeSteps.Change(frames, board, a.flag("include"), a.flag("clear"))));
                return CliException.OK;
            }
            case "board": {
                if (a.positional.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "board needs the board's name or file.");
                File file = BoardSteps.file(workspace, a.positional.getFirst());
                List<String> keys = a.positional.subList(1, a.positional.size());
                document.put("workspace", workspace.root().getPath());
                if (!keys.isEmpty() || a.option("picture") != null || a.option("object") != null) {
                    String id = a.option("panel");
                    if (id == null || id.isBlank()) throw new CliException(CliException.INVALID_INPUT, "Name the panel with --panel <id>.");
                    if (a.option("picture") != null) {
                        document.putAll(BoardSteps.picture(workspace, file, id, new File(a.option("picture")), a.option("title"), a.option("note")));
                    } else {
                        List<String> names = a.list("sessions");
                        int frames = a.integer("frames", 3);
                        if (frames < 1 || frames > 20) throw new CliException(CliException.INVALID_INPUT, "--frames is 1 to 20.");
                        Integer size = a.integer("size", null);
                        if (size != null && (size < eu.startales.spacepixels.board.Board.MIN_SIZE || size > eu.startales.spacepixels.board.Board.MAX_SIZE)) {
                            throw new CliException(CliException.INVALID_INPUT, "--size is 16 to 512 pixels.");
                        }
                        document.putAll(BoardSteps.follow(workspace, file, id, LinkedObjects.target(workspace, keys, a.option("object")),
                                workspace.sessions(names), frames, size,
                                !a.flag("no-stack"), !a.flag("no-search"), a.option("title"), a.option("note"), log));
                    }
                    return CliException.OK;
                }
                Map<String, Object> read = a.option("remove") != null || a.option("title") != null
                        ? BoardSteps.change(workspace, file, a.option("remove"), a.option("title"))
                        : BoardSteps.read(workspace, file);
                document.putAll(read);
                return ((List<?>) read.get("problems")).isEmpty() ? CliException.OK : CliException.INVALID_INPUT;
            }
            case "quality": {
                String folder = a.option("folder");
                String profile = a.option("profile");
                if (folder != null) {
                    if (a.option("workspace") != null || !a.positional.isEmpty()) {
                        throw new CliException(CliException.INVALID_INPUT,
                                "--folder runs on one folder without a workspace: do not combine it with --workspace or session names.");
                    }
                    return InspectSteps.qualityFolder(new File(folder), profile, document, log);
                }
                return each(workspace, a, document, s -> InspectSteps.quality(s, workspace, profile, log));
            }
            case "tune": {
                String folder = a.option("folder");
                String profile = a.option("profile");
                AutoTuneProfile level = tuneLevel(a.option("level"));
                Integer maxFrames = a.integer("max-frames", null);
                File outFile = a.option("out") == null ? null : new File(a.option("out"));
                if (folder != null) {
                    if (a.option("workspace") != null || !a.positional.isEmpty()) {
                        throw new CliException(CliException.INVALID_INPUT,
                                "--folder runs on one folder without a workspace: do not combine it with --workspace or session names.");
                    }
                    return InspectSteps.tuneFolder(new File(folder), profile, level, maxFrames, outFile, document, log);
                }
                List<WorkspaceSession> target = workspace.sessions(a.positional);
                long active = target.stream().filter(s -> s.duplicateOf() == null || !a.positional.isEmpty()).count();
                if (outFile != null && active > 1) {
                    throw new CliException(CliException.INVALID_INPUT, "--out writes one profile file: name a single session or use --folder.");
                }
                return each(workspace, a, document, s -> InspectSteps.tune(s, workspace, profile, level, maxFrames, outFile, log));
            }
            case "profile": {
                document.putAll(ProfileSteps.profile(a.positional, a.option("file"), a.option("out"), a.flag("all")));
                return CliException.OK;
            }
            case "sky": {
                File folder = resolveSingleTargetFolder(workspace, a, "sky", document);
                double radius = a.number("radius", SkySourceSteps.DEFAULT_SKY_RADIUS_ARCSEC);
                document.putAll(SkySourceSteps.sky(folder, a.option("frame"), a.option("at"), a.option("sky"), radius));
                return CliException.OK;
            }
            case "sources": {
                File folder = resolveSingleTargetFolder(workspace, a, "sources", document);
                Double radius = a.number("radius", null);
                int limit = a.integer("limit", SkySourceSteps.DEFAULT_SOURCES_LIMIT);
                document.putAll(SkySourceSteps.sources(folder, a.option("frame"), a.flag("stack"), a.option("profile"),
                        workspace, a.option("around"), radius, limit, log));
                return CliException.OK;
            }
            case "context": {
                File folder = a.option("folder") == null ? null : new File(a.option("folder"));
                if (folder != null && (a.option("workspace") != null || !a.positional.isEmpty())) {
                    throw new CliException(CliException.INVALID_INPUT,
                            "--folder names the session's frames without a workspace: do not combine it with --workspace or a session name.");
                }
                File report = a.option("report") == null ? null : new File(a.option("report"));
                document.putAll(AgentPrompt.context(workspace, a.positional, folder, report));
                return CliException.OK;
            }
            case "transients": {
                if (a.positional.size() != 1) {
                    throw new CliException(CliException.INVALID_INPUT,
                            "transients needs one folder of fixed-camera frames.");
                }
                File folder = new File(a.positional.get(0));
                File output = a.option("output") == null ? null : new File(a.option("output"));
                File exclude = a.option("exclude") == null ? null : new File(a.option("exclude"));
                Double clockOffset = TransientSteps.clockOffset(a.option("clock-offset"));
                io.github.ppissias.jtransient.fixedcamera.CameraSettings settings =
                        new io.github.ppissias.jtransient.fixedcamera.CameraSettings();
                settings.streaksEnabled = TransientSteps.onOff("--streaks", a.option("streaks"), settings.streaksEnabled);
                settings.streakSigma = TransientSteps.sigma("--streak-sigma", a.option("streak-sigma"), settings.streakSigma);
                settings.streakTracksEnabled = TransientSteps.onOff("--streak-tracks", a.option("streak-tracks"),
                        settings.streakTracksEnabled);
                settings.streakTrackSigma = TransientSteps.sigma("--streak-track-sigma", a.option("streak-track-sigma"),
                        settings.streakTrackSigma);
                settings.dottedTrailsEnabled = TransientSteps.onOff("--dotted-trails", a.option("dotted-trails"),
                        settings.dottedTrailsEnabled);
                settings.dottedTrailSigma = TransientSteps.sigma("--dotted-trail-sigma",
                        a.option("dotted-trail-sigma"), settings.dottedTrailSigma);
                settings.pointFlashesEnabled = TransientSteps.onOff("--point-flashes", a.option("point-flashes"),
                        settings.pointFlashesEnabled);
                settings.pointFlashSigma = TransientSteps.sigma("--point-flash-sigma", a.option("point-flash-sigma"),
                        settings.pointFlashSigma);
                settings.minStreakLengthPx = TransientSteps.minLength("--min-streak-length",
                        a.option("min-streak-length"), settings.minStreakLengthPx);
                settings.dottedTrailMinDots = TransientSteps.wholeNumber("--dotted-trail-min-dots",
                        a.option("dotted-trail-min-dots"), settings.dottedTrailMinDots,
                        TransientRequest.MIN_DOTS_LOWEST, TransientRequest.MIN_DOTS_HIGHEST);
                settings.maxEventsPerFrame = TransientSteps.wholeNumber("--max-events-per-frame",
                        a.option("max-events-per-frame"), settings.maxEventsPerFrame, 1,
                        TransientRequest.MAX_EVENTS_HIGHEST);
                settings.dotChanceTest = TransientSteps.onOff("--dot-chance-test", a.option("dot-chance-test"),
                        settings.dotChanceTest);
                AutoTuneProfile autoTuneLevel = transientsAutoTune(a.option("auto-tune"));
                Double autoTunePointTarget = TransientSteps.nonNegative("--auto-tune-point-target",
                        a.option("auto-tune-point-target"));
                String sirilPath = a.option("siril");
                if (sirilPath == null) {
                    try {
                        sirilPath = eu.startales.spacepixels.config.ApplicationSettings.loadDefault()
                                .getConfig().sirilExecutablePath;
                    } catch (RuntimeException ignored) { sirilPath = null; }
                }
                return TransientSteps.run(folder, output, exclude, a.flag("screen-only"), clockOffset,
                        a.flag("again"), settings, autoTuneLevel, autoTunePointTarget,
                        a.option("streak-sigma") != null, a.option("streak-track-sigma") != null,
                        a.option("dotted-trail-sigma") != null, a.option("point-flash-sigma") != null,
                        sirilPath, a.flag("keep-raw-cache"), !a.flag("no-sensitivity"),
                        a.flag("save-converted-frames"), a.flag("save-candidates"), a.flag("reuse-auto-tune"),
                        a.flag("regenerate-report"), document, log);
            }
            default:
                throw new CliException(CliException.INVALID_INPUT, "Unknown command '" + a.command + "'. 'help' lists the commands.");
        }
    }

    /** Commands that run directly on a folder, board or profile file without requiring a workspace file. */
    private static boolean isDirectCommand(Arguments a) {
        return "profile".equals(a.command) || "transients".equals(a.command)
                || ("context".equals(a.command) && a.option("folder") != null)
                || ("exclude".equals(a.command) && a.positional.isEmpty())
                || (a.option("folder") != null && ("detect".equals(a.command) || "quality".equals(a.command)
                        || "tune".equals(a.command) || "sky".equals(a.command) || "sources".equals(a.command)));
    }

    /** Resolves a single target folder from {@code --folder} or one named workspace session. */
    private static File resolveSingleTargetFolder(Workspace workspace, Arguments a, String command, Map<String, Object> document) {
        String folder = a.option("folder");
        if (folder != null) {
            if (a.option("workspace") != null || !a.positional.isEmpty()) {
                throw new CliException(CliException.INVALID_INPUT,
                        "--folder runs on one folder without a workspace: do not combine it with --workspace or session names.");
            }
            return new File(folder);
        }
        if (a.positional.size() != 1) {
            throw new CliException(CliException.INVALID_INPUT, command + " needs one session name or --folder <dir>.");
        }
        WorkspaceSession session = workspace.sessions(a.positional).getFirst();
        if (session.prepared() == null) {
            throw new CliException(CliException.NEEDS_OPTION, "Session " + session.name() + " is not prepared yet: run 'prepare' first.");
        }
        document.put("workspace", workspace.root().getPath());
        document.put("session", session.name());
        return session.prepared();
    }

    private static AutoTuneProfile tuneLevel(String value) {
        if (value == null) return AutoTuneProfile.MEDIUM;
        try {
            return AutoTuneProfile.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException bad) {
            throw new CliException(CliException.INVALID_INPUT, "--level is low, medium, high or maximum, not " + value + ".");
        }
    }

    private static int inventory(Workspace workspace, Map<String, Object> document) {
        document.put("workspace", workspace.root().getPath());
        document.put("site", workspace.siteLabel());
        document.put("minimumFrames", workspace.settings().minimumFrames);
        List<Map<String, Object>> sessions = new ArrayList<>();
        for (WorkspaceSession session : workspace.sessions()) sessions.add(session.describe(workspace.settings().minimumFrames));
        document.put("sessions", sessions);
        return CliException.OK;
    }

    /** Runs a step for each named session (all when none is named) and sums the exit codes. */
    /** A session that was not prepared and has fewer images than the workspace's minimum: left out unless named. */
    private static boolean tooSmall(WorkspaceSession session, int minimum) {
        return session.prepared() == null && WorkspaceSession.imageFiles(session.source()).length < minimum;
    }

    private static Map<String, Object> skipped(WorkspaceSession session, String reason) {
        return new LinkedHashMap<>(Map.of("name", session.name(), "status", "skipped", "reason", reason));
    }

    private static int each(Workspace workspace, Arguments a, Map<String, Object> document,
                            java.util.function.Function<WorkspaceSession, Map<String, Object>> step) {
        document.put("workspace", workspace.root().getPath());
        document.put("site", workspace.siteLabel());
        List<Map<String, Object>> results = new ArrayList<>();
        int failed = 0, ran = 0, first = CliException.OK;
        List<WorkspaceSession> sessions = workspace.sessions(a.positional);
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null && a.positional.isEmpty()) {
                results.add(new LinkedHashMap<>(Map.of("name", session.name(), "status", "skipped",
                        "reason", "the same exposures as " + session.duplicateOf())));
                continue;
            }
            ran++;
            Map<String, Object> entry = step.apply(session);
            results.add(entry);
            int code = SessionSteps.code(entry);
            if (code != CliException.OK) { failed++; if (first == CliException.OK) first = code; }
        }
        document.put("sessions", results);
        if (failed == 0) return CliException.OK;
        // Partial only when some session succeeded: sessions skipped as duplicates do not count.
        return failed == ran ? first : CliException.PARTIAL;
    }

    /** The solvers of {@code --solver}, in the order to try them (default: the online Astrometry.net service). */
    static List<PlateSolveService.Solver> solvers(String names) {
        if (names == null) return List.of(PlateSolveService.Solver.ASTROMETRY_NET);
        List<PlateSolveService.Solver> solvers = new ArrayList<>();
        for (String name : names.split(",")) {
            PlateSolveService.Solver solver = switch (name.trim().toLowerCase(Locale.ROOT)) {
                case "astrometry-net" -> PlateSolveService.Solver.ASTROMETRY_NET;
                case "local" -> PlateSolveService.Solver.LOCAL_SOLVER;
                case "astap" -> PlateSolveService.Solver.ASTAP;
                default -> throw new CliException(CliException.INVALID_INPUT,
                        "--solver takes astrometry-net, local and astap, comma-separated in the order to try them, not " + name.trim() + ".");
            };
            if (!solvers.contains(solver)) solvers.add(solver);
        }
        return solvers;
    }

    /** The explicit Gaia data release ({@code dr3} or {@code dr4}), or null when not passed. */
    static eu.startales.spacepixels.skycatalog.GaiaRelease gaiaRelease(String value) {
        if (value == null) return null;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "dr3" -> eu.startales.spacepixels.skycatalog.GaiaRelease.DR3;
            case "dr4" -> eu.startales.spacepixels.skycatalog.GaiaRelease.DR4;
            default -> throw new CliException(CliException.INVALID_INPUT,
                    "--gaia is dr3 or dr4, not " + value.trim() + ".");
        };
    }

    /** The explicit faint-mover search mode ({@code off}, {@code point}, {@code trailed}, {@code both}), or null to follow the profile. */
    static String searchMode(String value) {
        if (value == null) return null;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "off", "point", "trailed", "both" -> value.trim().toLowerCase(Locale.ROOT);
            default -> throw new CliException(CliException.INVALID_INPUT, "--search is off, point, trailed or both, not " + value + ".");
        };
    }

    /**
     * The policies {@code detect} runs with: warn about quality and masks, and stop on an Auto-Tune failure
     * (matching the Java API defaults), changed by the policy options.
     */
    private static eu.startales.spacepixels.config.DetectionPolicies detectionPolicies(Arguments a) {
        var policies = eu.startales.spacepixels.config.DetectionPolicies.defaults();
        for (String name : eu.startales.spacepixels.tools.PolicyOptions.NAMES) {
            String value = a.option(name);
            if (value == null) continue;
            try {
                policies = eu.startales.spacepixels.tools.PolicyOptions.apply(policies, name, value);
            } catch (IllegalArgumentException invalid) {
                throw new CliException(CliException.INVALID_INPUT, invalid.getMessage());
            }
        }
        return policies;
    }

    /**
     * The report {@code detect} writes: {@code --report html|data|none}, or {@code --html} / {@code --data-only},
     * else the full HTML report; the per-run options' values are checked here, before any session runs.
     */
    private static eu.startales.spacepixels.tools.RunArguments.Report reportChoice(Arguments a) {
        try {
            if (a.flag("html") && a.flag("data-only")) {
                throw new IllegalArgumentException("--html contradicts --data-only.");
            }
            eu.startales.spacepixels.tools.RunArguments.Report legacy = a.flag("html")
                    ? eu.startales.spacepixels.tools.RunArguments.Report.HTML
                    : a.flag("data-only") ? eu.startales.spacepixels.tools.RunArguments.Report.DATA : null;
            var report = eu.startales.spacepixels.tools.RunArguments.report(a.option("report"), legacy,
                    eu.startales.spacepixels.tools.RunArguments.Report.HTML);
            eu.startales.spacepixels.tools.RunArguments.apply(eu.startales.spacepixels.config.DetectionRunOptions.defaults(), a::option);
            if (a.option("visualization") != null && !new File(a.option("visualization")).isFile()) {
                throw new IllegalArgumentException("--visualization: no file " + a.option("visualization") + ".");
            }
            return report;
        } catch (IllegalArgumentException invalid) {
            throw new CliException(CliException.INVALID_INPUT, invalid.getMessage());
        }
    }

    private static eu.startales.spacepixels.api.InputPreparationMode inputPreparation(String value) {
        try {
            return eu.startales.spacepixels.tools.ConversionArguments.inputPreparation(value);
        } catch (IllegalArgumentException invalid) {
            throw new CliException(CliException.INVALID_INPUT, invalid.getMessage());
        }
    }

    private static eu.startales.spacepixels.api.NegativeValueHandling negativeValues(String value) {
        try {
            return eu.startales.spacepixels.tools.ConversionArguments.negativeValues(value);
        } catch (IllegalArgumentException invalid) {
            throw new CliException(CliException.INVALID_INPUT, invalid.getMessage());
        }
    }

    /**
     * Whether {@code prepare} aligns with SpacePixels instead of Siril: {@code --align spacepixels}; {@code siril}
     * (which needs Siril; {@code siril} is its executable, or null) or no {@code --align} keeps Siril first.
     */
    private static boolean ownAlignment(String value, Path siril) {
        if (value == null) return false;
        switch (value.toLowerCase(Locale.ROOT)) {
            case "spacepixels": return true;
            case "siril":
                if (siril == null) {
                    throw new CliException(CliException.NEEDS_OPTION, "--align siril needs Siril: give --siril <siril-cli> "
                            + "or set it in SpacePixels (Prepare Frames).");
                }
                return false;
            default:
                throw new CliException(CliException.INVALID_INPUT, "--align must be siril or spacepixels, not '" + value + "'.");
        }
    }

    private static eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outliers(String value) {
        try {
            return eu.startales.spacepixels.tools.ConversionArguments.outliers(value);
        } catch (IllegalArgumentException invalid) {
            throw new CliException(CliException.INVALID_INPUT, invalid.getMessage());
        }
    }

    /** Parses the transients --auto-tune option: off (null) or one of the four levels. */
    private static AutoTuneProfile transientsAutoTune(String value) {
        if (value == null || value.trim().equalsIgnoreCase("off")) return null;
        try {
            return AutoTuneProfile.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new CliException(CliException.INVALID_INPUT,
                    "--auto-tune is off, low, medium, high or maximum, not " + value + ".");
        }
    }

    private static AutoTuneProfile autoTune(String value) {
        if (value == null) return AutoTuneProfile.MAXIMUM;
        if (value.equalsIgnoreCase("off")) return null;
        try {
            return AutoTuneProfile.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new CliException(CliException.INVALID_INPUT, "--auto-tune is low, medium, high, maximum or off, not " + value + ".");
        }
    }

    /** A command, its options ({@code --name value} or a flag), all values for repeated options, and its positional arguments. */
    record Arguments(String command, Map<String, String> options, Map<String, List<String>> repeated, List<String> positional) {
        static Arguments parse(String[] args) {
            String command = null;
            Map<String, String> options = new HashMap<>();
            Map<String, List<String>> repeated = new HashMap<>();
            List<String> positional = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (arg.startsWith("--")) {
                    String name = arg.substring(2);
                    String value = null;
                    int eq = name.indexOf('=');
                    if (eq > 0) {
                        value = name.substring(eq + 1);
                        name = name.substring(0, eq);
                        // A switch is on by being there: --clear=false would otherwise clear.
                        if (FLAGS.contains(name)) throw new CliException(CliException.INVALID_INPUT, "--" + name + " is a switch and takes no value.");
                    } else if (!FLAGS.contains(name)) {
                        if (i + 1 >= args.length) throw new CliException(CliException.INVALID_INPUT, "--" + name + " needs a value.");
                        value = args[++i];
                    }
                    String stored = value == null ? "" : value;
                    options.put(name, stored);
                    repeated.computeIfAbsent(name, k -> new ArrayList<>()).add(stored);
                } else if (command == null) {
                    command = arg.toLowerCase(Locale.ROOT);
                } else {
                    positional.add(arg);
                }
            }
            // Trimmed: keys and names are often pasted from earlier output, with stray line ends.
            return new Arguments(command, options, repeated, positional.stream().map(String::strip).filter(p -> !p.isEmpty()).toList());
        }

        /**
         * Refuses an option the command does not have: the options its help lists, and {@code --workspace} and
         * {@code --help}. A mistyped option would otherwise be ignored and the run go on with its default.
         */
        void requireKnownOptions() {
            String help = Help.text(command);
            Set<String> known = new java.util.HashSet<>(Set.of("workspace", "help"));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("--([a-z][a-z0-9-]*)").matcher(help);
            while (m.find()) known.add(m.group(1));
            for (String name : options.keySet()) {
                if (!known.contains(name)) {
                    throw new CliException(CliException.INVALID_INPUT, "Unknown option --" + name + " for '" + command
                            + "'; see 'spacepixels-cli help " + command + "'.");
                }
            }
        }

        String option(String name) { return options.get(name); }

        /** Every value passed for a repeatable option, in order; empty when not given. */
        List<String> values(String name) {
            List<String> list = repeated.get(name);
            return list == null ? List.of() : List.copyOf(list);
        }

        boolean flag(String name) { return options.containsKey(name); }

        /** A comma-separated option's values, stripped, without empty ones or repeats, in order; empty when not given. */
        List<String> list(String name) {
            String value = options.get(name);
            if (value == null) return List.of();
            return java.util.Arrays.stream(value.split(",")).map(String::strip).filter(v -> !v.isEmpty()).distinct().toList();
        }

        /** A number option, or {@code otherwise} when not given; not a number is invalid input. */
        Double number(String name, Double otherwise) {
            String value = options.get(name);
            if (value == null) return otherwise;
            try {
                double parsed = Double.parseDouble(value.strip());
                if (!Double.isFinite(parsed)) throw new NumberFormatException();
                return parsed;
            } catch (NumberFormatException notANumber) {
                throw new CliException(CliException.INVALID_INPUT, "--" + name + " must be a number, not " + value + ".");
            }
        }

        /** A whole-number option, or {@code otherwise} when not given; anything else is invalid input. */
        Integer integer(String name, Integer otherwise) {
            String value = options.get(name);
            if (value == null) return otherwise;
            try {
                return Integer.valueOf(value.strip());
            } catch (NumberFormatException notAWholeNumber) {
                throw new CliException(CliException.INVALID_INPUT, "--" + name + " must be a whole number, not " + value + ".");
            }
        }
    }
}
