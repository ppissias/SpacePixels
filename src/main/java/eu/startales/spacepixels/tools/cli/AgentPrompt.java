package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.config.FaintMoversSettings;
import eu.startales.spacepixels.preparation.PreparedFolders;
import eu.startales.spacepixels.util.BuildInfo;
import eu.startales.spacepixels.util.ProjectDocs;
import io.github.ppissias.jtransient.config.DetectionConfig;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The text a user pastes into their own AI agent to discuss a session with it (feature request F61): where the
 * running SpacePixels, its command line and this version's documentation are (by absolute path, including for a
 * development build inside a checkout), the session's folders and latest report with a short summary, and where the
 * documentation says what an agent should know. It points to files instead of copying them, since the agent reads
 * them itself, and sets the agent no rules: the user's own agent settings decide what it may do. The window's
 * <b>Agent</b> menu and the command line's {@code context} both build it here. The site is named by its observatory
 * code only, never by its coordinates. Reads small files and lists folders: call it off the event thread.
 */
public final class AgentPrompt {
    /** The documents the release ships in its {@code docs} folder, with what each is for. */
    static final List<String[]> DOCUMENTS = List.of(
            new String[]{"CLI.md", "the commands. Its section \"For agents\" says which commands only read and which change"
                    + " the session, the workspace or my settings, and how to show me results on a board"},
            new String[]{"MANUAL.md", "the window, the settings and what the results mean"},
            new String[]{"API.md", "the report's data file, report-data.json"},
            new String[]{"ALGORITHM.md", "how JTransient, the detection engine, works, and why it finds what it finds"},
            new String[]{"RELEASE_NOTES.md", "what changed in each version"});
    /** At most this many settings that differ from the defaults are named; the rest are counted. */
    static final int MAX_SETTINGS = 15;
    /** At most this many frame numbers are listed; the rest are counted. */
    static final int MAX_FRAME_NUMBERS = 20;
    /** At most this many sessions of a workspace are listed; the rest are counted. */
    static final int MAX_SESSIONS = 40;
    /** Files saved with a session's frames, and what each holds. */
    private static final List<String[]> SAVED = List.of(
            new String[]{"sky_catalogue.json", "Gaia stars"},
            new String[]{"plate_correction.json", "plate-solution correction"},
            new String[]{"solar_system.json", "known asteroids and comets predicted in the field"},
            new String[]{"excluded_areas.json", "excluded areas"},
            new String[]{"excluded_frames.json", "frames I left out"});

    /** Not instantiated. */
    private AgentPrompt() { }

    /**
     * Where this SpacePixels runs from: the running program (executable, jar or development classes), its command
     * line, its documentation folder and each shipped document's file, plus the Gradle wrapper when a development
     * build has no built launcher yet. Locations are null or empty when not found.
     */
    record Installation(File program, File commandLine, File docs, Map<String, File> documentFiles,
                        File gradleWrapper, boolean development) {
        /** Nothing found around the running program. */
        static final Installation NONE = new Installation(null, null, null, Map.of(), null, false);

        Installation {
            documentFiles = documentFiles == null ? Map.of() : Map.copyOf(documentFiles);
        }

        /** The installation of the running program, found from where its code is. */
        static Installation find() {
            try {
                File location = new File(AgentPrompt.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                        .getAbsoluteFile();
                return at(location);
            } catch (Exception unknown) {
                return NONE;
            }
        }

        /**
         * The installation around a jar, or the development build whose classes are {@code location}: in the Windows
         * installer's folder, the jars are in {@code app}, with {@code docs} beside them and
         * {@code spacepixels-cli.exe} above; in an archive, the jars are in {@code lib}, with {@code docs} and
         * {@code bin/spacepixels-cli} beside it. A build's classes folder inside a SpacePixels checkout resolves to
         * the project folder, the built launcher under {@code build/install/SpacePixels} when present (else the Gradle
         * wrapper), and the project's local documents (JTransient's {@code ALGORITHM.md} from the sibling checkout).
         * Any other classes folder is no installation.
         */
        static Installation at(File location) {
            if (location == null) return NONE;
            File absolute = location.getAbsoluteFile();
            if (absolute.isFile() && absolute.getName().endsWith(".jar")) {
                Installation release = releaseAt(absolute);
                if (release.commandLine() != null || release.docs() != null) return release;
                File project = projectRoot(absolute.getParentFile());
                return project == null ? NONE : developmentAt(project, absolute);
            }
            if (absolute.isDirectory()) {
                File project = projectRoot(absolute);
                return project == null ? NONE : developmentAt(project, absolute);
            }
            return NONE;
        }

        /** An installer or archive installation around {@code jar}. */
        private static Installation releaseAt(File jar) {
            File folder = jar.getParentFile();
            File root = folder == null ? null : folder.getParentFile();
            if (root == null) return NONE;
            boolean installer = folder.getName().equals("app");
            boolean windows = File.separatorChar == '\\';
            File cli = installer ? new File(root, "spacepixels-cli.exe")
                    : new File(new File(root, "bin"), windows ? "spacepixels-cli.bat" : "spacepixels-cli");
            File launcher = installer ? new File(root, windows ? "SpacePixels.exe" : "SpacePixels")
                    : new File(new File(root, "bin"), windows ? "SpacePixels.bat" : "SpacePixels");
            File program = launcher.isFile() ? launcher : jar;
            return installation(program, cli.isFile() ? cli : null, new File(installer ? folder : root, "docs"));
        }

        /** A checkout's development build, whose classes or jar are {@code launchedFrom}. */
        private static Installation developmentAt(File project, File launchedFrom) {
            boolean windows = File.separatorChar == '\\';
            File installedCli = new File(project, "build/install/SpacePixels/bin/"
                    + (windows ? "spacepixels-cli.bat" : "spacepixels-cli"));
            File cli = installedCli.isFile() ? installedCli : null;
            File wrapper = cli == null ? new File(project, windows ? "gradlew.bat" : "gradlew") : null;
            File gradleWrapper = wrapper != null && wrapper.isFile() ? wrapper : null;
            Map<String, File> documents = new LinkedHashMap<>();
            for (String[] document : DOCUMENTS) {
                File file = developmentDocument(project, document[0]);
                if (file != null) documents.put(document[0], file);
            }
            return new Installation(launchedFrom, cli, project, documents, gradleWrapper, true);
        }

        /** A document in the checkout, with JTransient's ALGORITHM.md from the sibling checkout or built docs. */
        private static File developmentDocument(File project, String name) {
            File inProject = new File(project, name);
            if (inProject.isFile()) return inProject;
            if (!name.equals("ALGORITHM.md")) return null;
            File sibling = project.getParentFile() == null ? null
                    : new File(new File(project.getParentFile(), "JTransient"), name);
            if (sibling != null && sibling.isFile()) return sibling;
            File built = new File(project, "build/distribution-docs/ALGORITHM.md");
            return built.isFile() ? built : null;
        }

        /** A release installation with the documents that exist in its docs folder. */
        private static Installation installation(File program, File commandLine, File docs) {
            File docsFolder = docs != null && docs.isDirectory() ? docs : null;
            Map<String, File> documents = new LinkedHashMap<>();
            if (docsFolder != null) {
                for (String[] document : DOCUMENTS) {
                    File file = new File(docsFolder, document[0]);
                    if (file.isFile()) documents.put(document[0], file);
                }
            }
            return new Installation(program, commandLine, docsFolder, documents, null, false);
        }

        /** The enclosing SpacePixels checkout around a build folder, or null when there is none. */
        private static File projectRoot(File start) {
            if (start == null) return null;
            for (File dir = start.getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
                if (new File(dir, "CLI.md").isFile() && new File(dir, "MANUAL.md").isFile()
                        && new File(dir, "API.md").isFile() && new File(dir, "RELEASE_NOTES.md").isFile()) {
                    return dir;
                }
            }
            return null;
        }
    }

    /**
     * The prompt for the session the window has open: its frames' folder (null when no session is open) and the
     * report folder to describe (null, or a folder without report data such as an iterative run's index, for the latest
     * one beside the frames). A workspace above the frames, whose session they are, is named with the session.
     */
    public static String forWindow(File frames, File report) {
        if (frames == null) return text(null, null, null, null, null, Installation.find());
        if (report != null && !new File(report, "report-data.json").isFile()) report = null;
        Workspace workspace = Workspace.near(frames);
        WorkspaceSession session = workspace == null ? null : sessionOf(workspace, frames);
        if (session == null) workspace = null;
        return text(workspace, session, source(frames), frames, report, Installation.find());
    }

    /**
     * The {@code context} command's result: the prompt and what it describes. {@code folder} (from {@code --folder})
     * names a session's frames or the folder holding its {@code prepared_} folder; otherwise the named session of the
     * workspace, or its only one, or the whole workspace when it has several and none is named.
     */
    static Map<String, Object> context(Workspace workspace, List<String> names, File folder, File report) {
        Map<String, Object> d = new LinkedHashMap<>();
        Installation installation = Installation.find();
        if (folder != null) {
            if (!folder.isDirectory()) throw new CliException(CliException.INVALID_INPUT, "No folder " + folder + ".");
            File prepared = PreparedFolders.latest(folder);
            File frames = prepared != null ? prepared : folder;
            Workspace near = Workspace.near(frames);
            WorkspaceSession session = near == null ? null : sessionOf(near, frames);
            if (session == null) near = null;
            describe(d, near, session, frames, report, installation);
            d.put("prompt", text(near, session, source(frames), frames, report, installation));
            return d;
        }
        if (names.size() > 1) throw new CliException(CliException.INVALID_INPUT, "context describes one session: name at most one.");
        List<WorkspaceSession> sessions = workspace.sessions(names).stream()
                .filter(s -> !names.isEmpty() || s.duplicateOf() == null).toList();
        if (sessions.size() == 1) {
            WorkspaceSession session = sessions.getFirst();
            File frames = session.prepared();
            describe(d, workspace, session, frames, report, installation);
            d.put("prompt", text(workspace, session, session.source(), frames, report, installation));
            return d;
        }
        if (report != null) throw new CliException(CliException.INVALID_INPUT, "--report needs the session it belongs to: name it.");
        describe(d, workspace, null, null, null, installation);
        d.put("prompt", workspaceText(workspace, sessions, installation));
        return d;
    }

    /** The result's fields beside the prompt: the workspace, session, frames, report and installation. */
    private static void describe(Map<String, Object> d, Workspace workspace, WorkspaceSession session, File frames,
                                 File report, Installation installation) {
        d.put("workspace", workspace == null ? null : workspace.root().getPath());
        if (workspace != null) d.put("site", workspace.siteLabel());
        d.put("session", session == null ? null : session.name());
        d.put("frames", frames == null ? null : frames.getPath());
        File chosen = frames == null ? null : report(frames, report);
        d.put("report", chosen == null ? null : chosen.getPath());
        d.put("program", installation.program() == null ? null : installation.program().getPath());
        d.put("commandLine", installation.commandLine() == null ? null : installation.commandLine().getPath());
        d.put("docs", installation.docs() == null ? null : installation.docs().getPath());
    }

    /** The session of {@code workspace} whose frames are {@code frames}, or null. */
    private static WorkspaceSession sessionOf(Workspace workspace, File frames) {
        File wanted = frames.getAbsoluteFile();
        for (WorkspaceSession session : workspace.sessions()) {
            File source = session.source().getAbsoluteFile();
            File prepared = session.prepared() == null ? null : session.prepared().getAbsoluteFile();
            if (wanted.equals(prepared) || wanted.equals(source) || source.equals(wanted.getParentFile())) return session;
        }
        return null;
    }

    /** The session's own folder: the folder holding a {@code prepared_} folder, or the frames' folder itself. */
    private static File source(File frames) {
        File parent = frames.getAbsoluteFile().getParentFile();
        return frames.getName().startsWith(PreparedFolders.PREFIX) && parent != null ? parent : frames.getAbsoluteFile();
    }

    /** {@code chosen} when given, else the latest report folder beside the frames, or null. */
    static File report(File frames, File chosen) {
        if (chosen != null) {
            if (!new File(chosen, "report-data.json").isFile()) {
                throw new CliException(CliException.INVALID_INPUT, "No detection report in " + chosen + " (no report-data.json).");
            }
            return chosen;
        }
        List<File> reports = reports(frames);
        return reports.isEmpty() ? null : reports.getLast();
    }

    /** The detection report folders beside the frames, oldest first. */
    private static List<File> reports(File frames) {
        File[] runs = frames == null ? null : frames.listFiles(f -> f.isDirectory() && f.getName().startsWith("detections_")
                && new File(f, "report-data.json").isFile());
        if (runs == null) return List.of();
        java.util.Arrays.sort(runs);
        return List.of(runs);
    }

    /** The prompt for one session, or for none when {@code frames} is null. */
    static String text(Workspace workspace, WorkspaceSession session, File source, File frames, File report, Installation installation) {
        StringBuilder t = new StringBuilder();
        opening(t, installation);
        if (frames == null && session == null) {
            t.append("\nNo session is open in SpacePixels yet.\n");
        } else {
            t.append("\nThe session\n");
            if (frames == null) {
                t.append("- Its frames are not prepared yet: ").append(quoted(session.source()))
                        .append(" holds the calibrated frames, and 'prepare' makes them ready for detection.\n");
            } else {
                t.append("- Frames: ").append(quoted(frames)).append(" (").append(WorkspaceSession.imageFiles(frames).length)
                        .append(" frames)\n");
            }
            if (workspace != null) {
                t.append("- Command-line workspace: ").append(quoted(workspace.root())).append(" (site: ")
                        .append(siteText(workspace)).append("), session \"").append(session.name())
                        .append("\". Workspace commands take --workspace ").append(quoted(workspace.root()))
                        .append(" and the session's name.\n");
            } else {
                t.append("- No command-line workspace yet. Commands that take --folder ").append(quoted(frames))
                        .append(" (detect, quality, tune, sky, sources, exclude, context) work on these frames now. The others need a")
                        .append(" workspace: 'init ").append(quoted(source)).append("' makes one, writing spacepixels_workspace.json there.\n");
            }
            if (frames != null) {
                List<String> saved = new ArrayList<>();
                for (String[] file : SAVED) if (new File(frames, file[0]).isFile()) saved.add(file[0] + " (" + file[1] + ")");
                if (!saved.isEmpty()) t.append("- Saved with the frames: ").append(String.join(", ", saved)).append(".\n");
                reportPart(t, frames, report(frames, report));
            }
        }
        closing(t, workspace != null ? workspace.root() : source);
        return t.toString();
    }

    /** The prompt for a workspace of several sessions, none named: the sessions with their latest reports. */
    static String workspaceText(Workspace workspace, List<WorkspaceSession> sessions, Installation installation) {
        StringBuilder t = new StringBuilder();
        opening(t, installation);
        t.append("\nThe workspace\n");
        t.append("- ").append(quoted(workspace.root())).append(" (site: ").append(siteText(workspace)).append("), ")
                .append(sessions.size()).append(sessions.size() == 1 ? " session" : " sessions")
                .append(". Workspace commands take --workspace ").append(quoted(workspace.root())).append(".\n");
        t.append("- Sessions (name: prepared frames, detection reports):\n");
        int listed = 0;
        for (WorkspaceSession session : sessions) {
            if (listed++ == MAX_SESSIONS) {
                t.append("  - and ").append(sessions.size() - MAX_SESSIONS).append(" more: 'inventory' lists them all\n");
                break;
            }
            File prepared = session.prepared();
            List<File> reports = reports(prepared);
            String where = prepared == null ? "not prepared"
                    : prepared.getAbsoluteFile().equals(session.source().getAbsoluteFile()) ? "frames in the session's folder"
                    : session.source().toPath().relativize(prepared.toPath()).toString().replace('\\', '/');
            t.append("  - ").append(session.name()).append(": ").append(where)
                    .append(prepared == null ? "" : reports.isEmpty() ? ", no report"
                            : ", " + reports.size() + (reports.size() == 1 ? " report" : " reports") + ", latest "
                            + reports.getLast().getName())
                    .append('\n');
        }
        t.append("- One session in detail: 'context <session> --workspace ").append(quoted(workspace.root())).append("'.\n");
        closing(t, workspace.root());
        return t.toString();
    }

    /** What SpacePixels is, where this copy runs from, the command line and the documentation of this version. */
    private static void opening(StringBuilder t, Installation installation) {
        String version = BuildInfo.version("spacepixels");
        t.append("I would like to discuss an astronomy dataset with you. I analysed it with SpacePixels ").append(version)
                .append(", a program that finds moving objects (asteroids and comets) and transients in sequences of")
                .append(" calibrated astronomical frames. You can read the files below and run SpacePixels' command line.")
                .append(" Please read the documentation it points to before you answer.\n");
        t.append("\nSpacePixels\n");
        if (installation.program() != null) {
            if (installation.development()) {
                t.append("- Running SpacePixels: ").append(quoted(installation.program())).append(" (development build");
                if (installation.docs() != null) t.append(" of ").append(quoted(installation.docs()));
                t.append(").\n");
            } else {
                t.append("- Running SpacePixels: ").append(quoted(installation.program())).append(".\n");
            }
        }
        if (installation.commandLine() != null) {
            t.append("- Command line: ").append(quoted(installation.commandLine()));
            if (installation.development()) t.append(" (built launcher of this development checkout)");
            t.append(". Every command prints one JSON document; 'help' lists the commands and 'help <command>' gives one command's options.\n");
        } else if (installation.gradleWrapper() != null) {
            t.append("- Command line (development build): from ")
                    .append(installation.docs() == null ? "the project folder" : quoted(installation.docs()))
                    .append(", run ").append(quoted(installation.gradleWrapper()))
                    .append(" -q spacepixelsCli -PcliArgs=\"<command> <options>\" (for example -PcliArgs=\"help\").")
                    .append(" Every command prints one JSON document; 'help' lists the commands and 'help <command>' gives one command's options.\n");
        } else {
            t.append("- Command line: spacepixels-cli, beside the SpacePixels program (not found beside this build).")
                    .append(" Every command prints one JSON document; 'help' lists the commands.\n");
        }
        if (installation.documentFiles().isEmpty()) {
            t.append("- Documentation of this version, on GitHub:\n");
        } else {
            t.append("- Documentation of this version (Markdown), local files:\n");
        }
        for (String[] document : DOCUMENTS) {
            File local = installation.documentFiles().get(document[0]);
            if (local != null) {
                t.append("  - ").append(document[0]).append(": ").append(quoted(local)).append(" — ").append(document[1]).append('\n');
            } else {
                String link = document[0].equals("ALGORITHM.md") ? ProjectDocs.jTransient(document[0]) : ProjectDocs.spacePixels(document[0]);
                t.append("  - ").append(document[0]).append(": ").append(link).append(" — ").append(document[1]).append('\n');
            }
        }
    }

    /** How results come back, where the agent's own files can go, and the place for the question. */
    private static void closing(StringBuilder t, File folder) {
        t.append("\nWorking together\n");
        t.append("- Answer me here, or ask me through a board when you want my feedback on something you show me.\n");
        if (folder != null) {
            t.append("- Your own files can go in ").append(quoted(new File(folder, "_agent")))
                    .append(": a folder whose name starts with _ is never taken for a session.\n");
        }
        t.append("- Use the boards function for any blink, image or other evidence you want to show me, or for any")
                .append(" feedback you want from me: boards are made for this purpose (CLI.md, \"Agent boards\"). I open")
                .append(" boards in SpacePixels from Agent ▾ → Open board…, and my marks, comments and clicked positions")
                .append(" come back to you with 'board'.\n");
        t.append("\nMy question:\n");
    }

    /** The report's folder and files, the other reports, and a summary of the report. */
    private static void reportPart(StringBuilder t, File frames, File report) {
        if (report == null) {
            t.append("- No detection report yet.\n");
            return;
        }
        List<File> all = reports(frames);
        boolean latest = all.isEmpty() || all.getLast().getName().equals(report.getName());
        t.append(latest ? "- Latest report: " : "- Report: ").append(quoted(report)).append('\n');
        t.append("  - report-data.json: every finding with its id (such as T3 or FM17), category, position and frames\n");
        t.append("  - detection_config.json: the settings of the run\n");
        t.append("  - detection_report.html: the report as I see it\n");
        int earlier = (int) all.stream().filter(r -> r.getName().compareTo(report.getName()) < 0).count();
        int later = (int) all.stream().filter(r -> r.getName().compareTo(report.getName()) > 0).count();
        if (earlier > 0) t.append("- Earlier reports: ").append(earlier).append(", in the detections_* folders beside it.\n");
        if (later > 0) t.append("- Later reports: ").append(later).append(", in the detections_* folders beside it.\n");
        summary(t, report, latest);
    }

    /**
     * A few lines from the report's data and settings: when it was made and by which versions, the frames kept and
     * rejected, the findings per kind, the faint-mover searches, the transparency check and the settings that differ
     * from the defaults.
     */
    private static void summary(StringBuilder t, File report, boolean latest) {
        JsonObject data;
        try {
            data = JsonParser.parseString(Files.readString(new File(report, "report-data.json").toPath(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (Exception unreadable) {
            t.append("\nThe report's data could not be read: ").append(unreadable.getMessage()).append('\n');
            return;
        }
        t.append(latest ? "\nSummary of the latest report" : "\nSummary of this report");
        List<String> made = new ArrayList<>();
        if (data.has("generatedAtUtc")) made.add(data.get("generatedAtUtc").getAsString().replaceFirst("\\.\\d+Z$", "Z"));
        if (data.has("spacePixelsVersion")) made.add("SpacePixels " + data.get("spacePixelsVersion").getAsString());
        if (data.has("jTransientVersion")) made.add("JTransient " + data.get("jTransientVersion").getAsString());
        if (!made.isEmpty()) t.append(" (").append(String.join(", ", made)).append(')');
        t.append('\n');
        List<Integer> rejected = numbers(data, "rejectedFrames"), excluded = numbers(data, "excludedFrames");
        if (data.has("frameCount")) {
            int frames = data.get("frameCount").getAsInt();
            t.append("- Frames: ").append(frames - rejected.size()).append(" of ").append(frames).append(" kept");
            if (!rejected.isEmpty()) t.append("; rejected: ").append(list(rejected));
            if (!excluded.isEmpty()) t.append(" (left out by me: ").append(list(excluded)).append(')');
            t.append('\n');
        }
        Map<String, Object> summary = ReportSummary.of(report);
        if (summary.get("findingsByCategory") instanceof Map<?, ?> kinds && !kinds.isEmpty()) {
            List<String> parts = new ArrayList<>();
            kinds.forEach((kind, count) -> parts.add(count + " " + kind));
            t.append("- Findings: ").append(String.join(", ", parts)).append('\n');
        }
        String searches = searches(data);
        if (!searches.isEmpty()) t.append("- Faint-mover search: ").append(searches).append('\n');
        if (summary.get("transparencyWarning") instanceof String warning) t.append("- Transparency: ").append(warning).append('\n');
        settings(t, new File(report, "detection_config.json"));
        t.append("- Which findings are known asteroids or comets: 'objects' gives each object's status.\n");
    }

    /** The point and trailed faint-mover searches' status and their findings, as the report records them. */
    private static String searches(JsonObject data) {
        List<String> parts = new ArrayList<>();
        for (String[] kind : new String[][]{{"faintMoverSearch", "faintMovers", "point"}, {"trailedFaintMoverSearch", "trailedFaintMovers", "trailed"}}) {
            if (!data.has(kind[0]) || !data.get(kind[0]).isJsonObject()) continue;
            JsonObject search = data.getAsJsonObject(kind[0]);
            String status = search.has("status") ? search.get("status").getAsString() : "unknown";
            int found = data.has(kind[1]) && data.get(kind[1]).isJsonArray() ? data.getAsJsonArray(kind[1]).size() : 0;
            parts.add(kind[2] + " " + status + ", " + found + " found");
        }
        return String.join("; ", parts);
    }

    /** The run's settings that differ from the defaults, from its saved settings as {@code profile get} reads them. */
    private static void settings(StringBuilder t, File config) {
        if (!config.isFile()) return;
        List<String> changed = new ArrayList<>();
        try {
            Object items = ProfileSteps.profile(List.of("get"), config.getPath(), null, false).get("settings");
            if (items instanceof List<?> list) for (Object item : list) {
                if (!(item instanceof Map<?, ?> setting) || !Boolean.TRUE.equals(setting.get("changed"))) continue;
                if (FaintMoversSettings.MODE.id().equals(setting.get("id"))) {
                    // Saved as a number, and -1 by default: "the default for a new profile". Named, against that default.
                    String mode = mode(setting.get("value")), byDefault = mode(new DetectionConfig().effectiveFaintMoverMode());
                    if (!mode.equals(byDefault)) changed.add(setting.get("title") + " " + mode + " (default " + byDefault + ")");
                    continue;
                }
                Object unit = setting.get("unit");
                changed.add(setting.get("title") + " " + value(setting.get("value")) + (unit == null ? "" : " " + unit)
                        + " (default " + value(setting.get("default")) + ")");
            }
        } catch (Exception unreadable) {
            t.append("- Settings: detection_config.json could not be read as a profile (").append(unreadable.getMessage()).append(")\n");
            return;
        }
        if (changed.isEmpty()) {
            t.append("- Settings of the run: all at their defaults.\n");
            return;
        }
        t.append("- Settings of the run that differ from the defaults: ")
                .append(String.join("; ", changed.subList(0, Math.min(MAX_SETTINGS, changed.size()))));
        if (changed.size() > MAX_SETTINGS) {
            t.append("; and ").append(changed.size() - MAX_SETTINGS).append(" more ('profile get --file' on detection_config.json lists them)");
        }
        t.append('\n');
    }

    /** A setting's value as text: numbers to at most three decimals, without trailing zeros. */
    private static String value(Object value) {
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isFinite(d)) {
                return java.math.BigDecimal.valueOf(d).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
            }
        }
        return String.valueOf(value);
    }

    /** A faint-mover search mode by its name in the window (Off, Point, Trailed, Both). */
    private static String mode(Object value) {
        int mode = value instanceof Number number ? number.intValue() : -1;
        return mode >= 0 && mode < FaintMoversSettings.MODE_NAMES.length ? FaintMoversSettings.MODE_NAMES[mode] : String.valueOf(value);
    }

    /** A JSON array of frame numbers, or an empty list. */
    private static List<Integer> numbers(JsonObject data, String key) {
        List<Integer> out = new ArrayList<>();
        if (data.has(key) && data.get(key).isJsonArray()) {
            for (JsonElement element : data.getAsJsonArray(key)) out.add(element.getAsInt());
        }
        return out;
    }

    /** Frame numbers as a list, the first {@link #MAX_FRAME_NUMBERS} and a count of the rest. */
    private static String list(List<Integer> numbers) {
        List<String> shown = numbers.stream().limit(MAX_FRAME_NUMBERS).map(String::valueOf).toList();
        String text = String.join(", ", shown);
        return numbers.size() > MAX_FRAME_NUMBERS ? text + " and " + (numbers.size() - MAX_FRAME_NUMBERS) + " more" : text;
    }

    /** The site as the prompt names it: the observatory code, never the coordinates. */
    private static String siteText(Workspace workspace) {
        String label = workspace.siteLabel();
        return switch (label) {
            case "none" -> "none set";
            case "coordinates set" -> "coordinates without an observatory code";
            default -> "IAU code " + label;
        };
    }

    /** A path in double quotes, as a command line takes it. */
    private static String quoted(File file) {
        return "\"" + file.getAbsolutePath() + "\"";
    }
}
