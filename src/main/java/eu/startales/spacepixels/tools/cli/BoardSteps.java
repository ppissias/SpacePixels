package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.util.SkyMath;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The {@code board} command: writes panels of an agent board ({@link Board}) and reads the board back with the user's
 * marks. A board named without a path is {@code boards/<name>.board.json} in the workspace.
 */
final class BoardSteps {
    /** The most frames a session's stacked cut-out averages (spread over the path). */
    static final int STACK_FRAMES = 40;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** Stateless. */
    private BoardSteps() { }

    /** The board file a name gives: a path when it has a folder or ends in .board.json, else boards/&lt;name&gt;.board.json. */
    static File file(Workspace workspace, String name) {
        if (name.endsWith(Board.SUFFIX) || name.contains("/") || name.contains("\\")) {
            return new File(name.endsWith(Board.SUFFIX) ? name : name + Board.SUFFIX).getAbsoluteFile();
        }
        return new File(new File(workspace.root(), "boards"), name + Board.SUFFIX);
    }

    /** The board, or a new one titled after the file when there is none yet. */
    private static Board open(Workspace workspace, File file) throws IOException {
        if (file.isFile()) {
            try {
                return Board.read(file);
            } catch (IOException bad) {
                throw new CliException(CliException.INVALID_INPUT, file + ": " + bad.getMessage());
            }
        }
        Board board = new Board();
        String name = file.getName();
        board.title = name.substring(0, name.length() - Board.SUFFIX.length());
        if (!file.getAbsoluteFile().toPath().startsWith(workspace.root().getAbsoluteFile().toPath())) {
            board.workspace = workspace.root().getAbsolutePath();
        }
        return board;
    }

    /** Puts a panel in place of the one with its id, else at the end, and writes the board. */
    private static void put(Board board, Board.Panel panel, File file) throws IOException {
        int at = -1;
        for (int i = 0; i < board.panels.size(); i++) if (board.panels.get(i).id.equals(panel.id)) at = i;
        if (at >= 0) board.panels.set(at, panel); else board.panels.add(panel);
        java.nio.file.Files.createDirectories(file.getAbsoluteFile().getParentFile().toPath());
        board.write(file);
    }

    /**
     * Adds (or replaces) a blink panel that follows the named objects along their joint orbit: in every session (all,
     * or those named) where the orbit falls in the frames, {@code frames} cut-outs spread over them, centred on the
     * prediction (64 px, larger for a cut-out whose prediction is uncertain, unless {@code size} is given), and with
     * {@code stack} a cut-out of up to {@value #STACK_FRAMES} frames stacked along the orbit, where a faint mover shows. A
     * real object stays in the middle while the stars move. With {@code recover}, a session where the objects were not
     * detected is searched along the path ({@link LinkSteps#search}) when the prediction is certain to
     * {@value LinkSteps#SEARCHED_UNCERTAINTY_ARCSEC}": where the object is found or possibly found, its cut-outs are
     * centred on the place found and keep the prediction, so the window can show both; where it is not, they are centred
     * on the prediction with its uncertainty ellipse, and say when the searched region is larger than the cut-out. A session where the prediction
     * is too uncertain for its circle to fit in the largest cut-out ({@link LinkSteps#reach}) gets no cut-out: it is only
     * listed. The panel records the joint orbit and what happened in each session, from which the window writes its
     * summary; the first object is the original detection. The note is the agent's own, if any.
     */
    static Map<String, Object> follow(Workspace workspace, File file, String id, LinkSteps.Target target, List<WorkspaceSession> sessions,
                                      int frames, Integer size, boolean stack, boolean recover, String title, String note,
                                      PrintStream log) throws Exception {
        Board board = open(workspace, file);
        List<String> keys = target.keys();
        var joint = LinkSteps.observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        String original = keys.isEmpty() ? null : keys.getFirst().substring(0, keys.getFirst().indexOf('/'));
        record Visit(WorkspaceSession session, TargetedSearch.SessionPath path, LinkSteps.Reach reach, List<String> detections, Instant time) { }
        List<Visit> visits = new ArrayList<>();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            TargetedSearch.SessionPath path = LinkSteps.path(solution, workspace, site, session);
            if (path == null || path.frames().isEmpty()) continue;
            List<String> detections = keys.stream().filter(k -> k.startsWith(session.name() + "/")).toList();
            LinkSteps.Reach reach = LinkSteps.reach(path);
            log.println(id + ": " + session.name() + ", " + path.frames().size() + " frames on the path"
                    + (path.excluded() > 0 ? " (and " + path.excluded() + " excluded)" : "")
                    + (detections.isEmpty() ? String.format(Locale.ROOT, ", prediction %s (±%.0f\")", reach.verdict(), reach.uncertaintyArcsec()) : ""));
            visits.add(new Visit(session, path, reach, detections, path.frames().get(path.frames().size() / 2).time()));
        }
        if (visits.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "The objects' orbit falls in no frame of the sessions.");
        visits.sort(Comparator.comparing(Visit::time));
        int chosenSize = size != null ? size : Board.DEFAULT_SIZE;
        int largest = chosenSize;
        Board.Panel panel = new Board.Panel();
        panel.id = id;
        panel.title = title != null ? title : String.join(" + ", keys.stream().map(BoardSteps::shortKey).toList());
        panel.objects = List.copyOf(keys);
        panel.blink = new Board.Blink();
        panel.blink.size = chosenSize;
        panel.sessions = new ArrayList<>();
        List<Map<String, Object>> searches = new ArrayList<>();
        List<String> shown = new ArrayList<>(), notShown = new ArrayList<>();
        for (Visit v : visits) {
            String name = v.session().name();
            boolean detected = !v.detections().isEmpty();
            Board.SessionResult result = new Board.SessionResult();
            result.session = name;
            result.time = v.time().toString();
            panel.sessions.add(result);
            if (detected) {
                result.result = name.equals(original) ? Board.ORIGINAL : Board.DETECTED;
                result.objects = v.detections();
            } else {
                result.uncertaintyArcsec = WorkspaceSession.round(v.reach().uncertaintyArcsec());
                if (LinkSteps.TOO_UNCERTAIN.equals(v.reach().verdict())) {
                    // Its circle would not fit in any cut-out: a cut-out would show an arbitrary patch of sky.
                    result.result = Board.TOO_UNCERTAIN;
                    notShown.add(name);
                    continue;
                }
            }
            shown.add(name);
            double scale = v.reach().scaleArcsec();
            TargetedSearch.Result found = null;
            String why = null;
            if (!detected) {
                result.result = Board.NOT_SEARCHED;
                if (recover && LinkSteps.LOOKABLE.equals(v.reach().verdict())) {
                    why = "not searched: the prediction is uncertain by more than the "
                            + TargetedSearch.arc(LinkSteps.SEARCHED_UNCERTAINTY_ARCSEC) + " the search covers";
                } else if (recover) {
                    found = LinkSteps.search(workspace, v.session(), v.path(), solution, null, log);
                    if (found.snr() == null) why = found.verdict();
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("session", name);
                    m.put("verdict", found.verdict());
                    if (found.snr() != null) {
                        m.put("snr", WorkspaceSession.round(found.snr()));
                        m.put("controlSnr", found.controlSnr().stream().map(WorkspaceSession::round).toList());
                        m.put("offsetArcsec", WorkspaceSession.round(found.offsetArcsec()));
                        result.snr = WorkspaceSession.round(found.snr());
                        result.offsetArcsec = WorkspaceSession.round(found.offsetArcsec());
                        if (!found.controlSnr().isEmpty()) {
                            result.controlSnr = WorkspaceSession.round(found.controlSnr().stream().mapToDouble(Double::doubleValue).max().orElse(0));
                        }
                        result.result = found.located() ? (LinkSteps.POSSIBLE.equals(found.verdict()) ? Board.POSSIBLE : Board.FOUND) : Board.NOT_FOUND;
                    }
                    searches.add(m);
                }
            }
            boolean located = found != null && found.located();
            List<TargetedSearch.PathFrame> all = v.path().frames();
            int n = all.size(), take = Math.min(frames, n);
            for (int i = 0; i < take; i++) {
                int index = take == 1 ? n / 2 : (int) Math.round(i * (n - 1.0) / (take - 1));
                TargetedSearch.PathFrame f = all.get(index);
                Board.Cutout c = cutout(name, f, keys);
                locate(c, f, scale, detected, found, index, why);
                if (size == null && !detected) {
                    // An uncertain prediction gets a larger cut-out of its own, so the object is in it; a place found
                    // gets one that holds both it and the prediction. The others stay small.
                    double[] at = located ? found.at(index) : null;
                    int needed = located ? 2 * (int) Math.ceil((2 * Math.hypot(at[0] - f.x(), at[1] - f.y()) + 24) / 2)
                            : f.semiMajorArcmin() == null ? 0
                            : 2 * (int) Math.ceil((4 * f.semiMajorArcmin() * 60 / scale + 16) / 2);
                    needed = Math.min(Board.MAX_SIZE, needed);
                    if (needed > chosenSize) { c.size = needed; largest = Math.max(largest, needed); }
                }
                note(c, found, chosenSize);
                panel.blink.cutouts.add(c);
            }
            if (stack && n >= 2) {
                // The frames stacked along the orbit (along the motion followed, where the object was found): a faint
                // mover too faint for one frame shows here.
                int stacked = Math.min(STACK_FRAMES, n);
                Board.Cutout c = cutout(name, all.get(n / 2), keys);
                locate(c, all.get(n / 2), scale, detected, found, n / 2, why);
                c.size = panel.blink.cutouts.getLast().size;
                c.stack = new ArrayList<>();
                for (int i = 0; i < stacked; i++) {
                    int index = stacked == 1 ? n / 2 : (int) Math.round(i * (n - 1.0) / (stacked - 1));
                    var f = all.get(index);
                    double[] at = located ? found.at(index) : new double[]{f.x(), f.y()};
                    c.stack.add(new Board.StackFrame(f.file().getFileName(), WorkspaceSession.round(at[0]), WorkspaceSession.round(at[1])));
                }
                c.label = "Stack of " + stacked + " frames along the orbit · " + c.label;
                note(c, found, chosenSize);
                panel.blink.cutouts.add(c);
            }
        }
        if (panel.blink.cutouts.isEmpty()) {
            throw new CliException(CliException.INVALID_INPUT, "The objects' orbit is too uncertain to point at in every session it falls in.");
        }
        var o = solution.orbit();
        panel.orbit = new Board.Orbit();
        panel.orbit.a = WorkspaceSession.round(o.a());
        panel.orbit.e = WorkspaceSession.round(o.e());
        panel.orbit.i = WorkspaceSession.round(o.i());
        panel.orbit.rmsArcsec = WorkspaceSession.round(o.rmsArcsec());
        panel.orbit.observations = joint.size();
        panel.orbit.places = target.places().size();
        panel.orbit.arcDays = WorkspaceSession.round((joint.getLast().observation().midpointMillis()
                - joint.getFirst().observation().midpointMillis()) / 86_400_000.0);
        panel.note = note;
        put(board, panel, file);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("board", file.getPath());
        out.put("panel", id);
        out.put("sessions", shown);
        if (!notShown.isEmpty()) out.put("tooUncertain", notShown);
        out.put("cutouts", panel.blink.cutouts.size());
        out.put("size", chosenSize);
        out.put("largestSize", largest);
        out.put("searches", searches);
        return out;
    }

    /** A cut-out of one frame on the path, labelled with the session, the time and whether the object was detected there. */
    private static Board.Cutout cutout(String session, TargetedSearch.PathFrame frame, List<String> keys) {
        Board.Cutout c = new Board.Cutout();
        c.session = session;
        c.frame = frame.file().getFileName();
        c.x = WorkspaceSession.round(frame.x());
        c.y = WorkspaceSession.round(frame.y());
        c.time = frame.time().toString();
        String detected = keys.stream().filter(k -> k.startsWith(session + "/")).map(k -> k.substring(k.indexOf('#') + 1))
                .reduce((x, y) -> x + ", " + y).orElse(null);
        String uncertainty = frame.semiMajorArcmin() == null ? "" : String.format(Locale.ROOT, " ±%.1f\"", frame.semiMajorArcmin() * 60);
        c.label = session + " · " + TIME.format(frame.time()) + " UTC · " + (detected != null ? "detected as " + detected : "predicted" + uncertainty);
        return c;
    }

    /**
     * Says where a cut-out's centre comes from: detected, or for a session where the object was not detected the place
     * the path search found (keeping the prediction) or the prediction with its uncertainty ellipse, and why it was not
     * found or searched. The label says the same. {@code index} is the frame's place on the path.
     */
    private static void locate(Board.Cutout c, TargetedSearch.PathFrame frame, double scaleArcsec, boolean detected,
                               TargetedSearch.Result found, int index, String why) {
        if (detected) { c.position = Board.DETECTED; return; }
        Double uncertaintyArcsec = frame.semiMajorArcmin() == null ? null : frame.semiMajorArcmin() * 60;
        if (uncertaintyArcsec != null) c.uncertaintyPixels = WorkspaceSession.round(uncertaintyArcsec / scaleArcsec);
        if (found != null && found.area() != null) {
            c.searched = true;
            // The searched area's shape, in the frame's pixels: its short axis and the direction of its long one.
            var a = found.area();
            if (a.semiMinorArcsec() < a.semiMajorArcsec() && c.uncertaintyPixels != null) {
                c.uncertaintyMinorPixels = WorkspaceSession.round(c.uncertaintyPixels * a.semiMinorArcsec() / a.semiMajorArcsec());
                c.uncertaintyAngleDegrees = WorkspaceSession.round(found.areaAngleDegrees());
            }
        }
        String controls = found == null || found.controlSnr().isEmpty() ? ""
                : String.format(Locale.ROOT, ", controls up to %.1f", found.controlMax());
        if (found != null && found.located()) {
            c.position = LinkSteps.POSSIBLE.equals(found.verdict()) ? Board.POSSIBLE : Board.RECOVERED;
            c.predicted = new Board.Point(c.x, c.y);
            double[] at = found.at(index);
            c.x = WorkspaceSession.round(at[0]);
            c.y = WorkspaceSession.round(at[1]);
            String session = c.label.substring(0, c.label.lastIndexOf(" · "));
            c.label = String.format(Locale.ROOT, "%s · %s %.1f\" from the prediction%s · SNR %.1f%s", session,
                    LinkSteps.POSSIBLE.equals(found.verdict()) ? "possibly found" : "found", found.offsetArcsec(),
                    uncertaintyArcsec == null ? "" : String.format(Locale.ROOT, " (±%.1f\")", uncertaintyArcsec), found.snr(), controls);
            return;
        }
        c.position = Board.PREDICTED;
        if (found != null && found.snr() != null) c.label += String.format(Locale.ROOT, " · not found (SNR %.1f%s)", found.snr(), controls);
        else if (why != null) c.label += " · " + why;
    }

    /** Adds to a searched cut-out's label that the searched region is larger than the cut-out, when it is. */
    private static void note(Board.Cutout c, TargetedSearch.Result found, int chosenSize) {
        if (found == null || found.area() == null || found.located() || c.uncertaintyPixels == null) return;
        int shown = c.size != null ? c.size : chosenSize;
        if (2 * c.uncertaintyPixels > shown) c.label += " · the searched region is larger than the cut-out";
    }

    /** Adds (or replaces) a picture panel showing an image file (PNG or JPEG). */
    static Map<String, Object> picture(Workspace workspace, File file, String id, File picture, String title, String note) throws Exception {
        if (!picture.isFile()) throw new CliException(CliException.INVALID_INPUT, "No picture " + picture + ".");
        if (ImageIO.read(picture) == null) throw new CliException(CliException.INVALID_INPUT, picture + " is not a PNG or JPEG picture.");
        Board board = open(workspace, file);
        Board.Panel panel = new Board.Panel();
        panel.id = id;
        panel.title = title != null ? title : picture.getName();
        panel.note = note;
        var folder = file.getAbsoluteFile().getParentFile().toPath();
        var path = picture.getAbsoluteFile().toPath();
        panel.picture = path.startsWith(folder) ? folder.relativize(path).toString().replace('\\', '/') : path.toString();
        put(board, panel, file);
        return new LinkedHashMap<>(Map.of("board", file.getPath(), "panel", id));
    }

    /** Removes a panel (its mark stays in the review file) or sets the board's title, and writes the board. */
    static Map<String, Object> change(Workspace workspace, File file, String remove, String title) throws Exception {
        Board board = open(workspace, file);
        if (remove != null && !board.panels.removeIf(p -> p.id.equals(remove))) {
            throw new CliException(CliException.INVALID_INPUT, "The board has no panel " + remove + ".");
        }
        if (title != null) board.title = title;
        java.nio.file.Files.createDirectories(file.getAbsoluteFile().getParentFile().toPath());
        board.write(file);
        return read(workspace, file);
    }

    /**
     * The board with the user's marks: every panel with its kind, what cannot be shown (a missing session, frame or
     * picture, a centre outside its frame), and its mark, comment, the places the user gave in its cut-outs and whether
     * the panel changed after it was marked; marks of panels no longer on the board are listed too.
     */
    static Map<String, Object> read(Workspace workspace, File file) throws Exception {
        if (!file.isFile()) throw new CliException(CliException.INVALID_INPUT, "No board " + file + ".");
        Board board = open(workspace, file);
        File reviewFile = Board.reviewFile(file);
        BoardReview review;
        try {
            review = BoardReview.read(reviewFile);
        } catch (IOException bad) {
            throw new CliException(CliException.INVALID_INPUT, reviewFile + ": " + bad.getMessage());
        }
        File base = BoardFrames.base(file, board);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("board", file.getPath());
        out.put("review", reviewFile.getPath());
        out.put("title", board.title);
        List<Map<String, Object>> panels = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        int marked = 0;
        for (Board.Panel p : board.panels) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id);
            m.put("title", p.title);
            m.put("kind", p.blink != null ? "blink" : "picture");
            List<String> own = new ArrayList<>();
            if (p.blink != null) {
                m.put("cutouts", p.blink.cutouts.size());
                for (int k = 0; k < p.blink.cutouts.size(); k++) {
                    Board.Cutout c = p.blink.cutouts.get(k);
                    try {
                        int[] dims = BoardFrames.dimensions(BoardFrames.frame(base, c));
                        if (c.x < 0 || c.y < 0 || c.x >= dims[0] || c.y >= dims[1]) own.add("cut-out " + (k + 1) + ": the centre is outside the frame");
                    } catch (Exception missing) {
                        own.add("cut-out " + (k + 1) + ": " + missing.getMessage());
                    }
                }
            } else {
                File picture = new File(p.picture);
                if (!picture.isAbsolute()) picture = new File(file.getAbsoluteFile().getParentFile(), p.picture);
                if (!picture.isFile()) own.add("no picture " + picture);
            }
            if (!own.isEmpty()) {
                m.put("problems", own);
                for (String s : own) problems.add(p.id + ": " + s);
            }
            BoardReview.Mark mark = review.marks.get(p.id);
            if (mark != null) {
                if (mark.mark != null) marked++;
                m.put("mark", mark.mark);
                m.put("comment", mark.comment);
                m.put("markedAtUtc", mark.markedAtUtc);
                m.put("changedSinceMarked", BoardReview.outOfDate(mark, p));
                if (mark.positions != null) m.put("positions", places(mark.positions));
            }
            panels.add(m);
        }
        out.put("panels", panels);
        out.put("marked", marked);
        out.put("unmarked", board.panels.size() - marked);
        List<Map<String, Object>> orphans = new ArrayList<>();
        for (var e : review.marks.entrySet()) {
            if (board.panel(e.getKey()) != null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getKey());
            m.put("title", e.getValue().panelTitle);
            m.put("mark", e.getValue().mark);
            m.put("comment", e.getValue().comment);
            if (e.getValue().positions != null) m.put("positions", places(e.getValue().positions));
            orphans.add(m);
        }
        out.put("marksOfRemovedPanels", orphans);
        out.put("problems", problems);
        return out;
    }

    /** The places the user gave in cut-outs, as the output lists them. */
    private static List<Map<String, Object>> places(List<BoardReview.Position> positions) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (BoardReview.Position p : positions) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cutout", p.cutout);
            m.put("session", p.session);
            m.put("frame", p.frame);
            if (p.stack) m.put("stack", true);
            m.put("x", p.x);
            m.put("y", p.y);
            m.put("centroid", p.centroid);
            if (p.snr != null) m.put("snr", p.snr);
            out.add(m);
        }
        return out;
    }

    /** A key without its report folder, for titles: session#id. */
    private static String shortKey(String key) {
        int slash = key.indexOf('/'), hash = key.indexOf('#');
        return slash < 0 || hash < slash ? key : key.substring(0, slash) + "#" + key.substring(hash + 1);
    }
}
