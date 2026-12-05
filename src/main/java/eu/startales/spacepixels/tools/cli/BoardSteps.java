package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.util.SkyMath;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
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

    /** The widest prediction uncertainty a session is searched for the object: the path search reaches 60" (3" margin). */
    static final double SEARCHED_UNCERTAINTY_ARCSEC = 57;

    /**
     * Adds (or replaces) a blink panel that follows the named objects along their joint orbit: in every session (all,
     * or those named) where the orbit falls in the frames, {@code frames} cut-outs spread over them, centred on the
     * prediction (64 px, larger for a cut-out whose prediction is uncertain, unless {@code size} is given), and with
     * {@code stack} a cut-out of up to {@value #STACK_FRAMES} frames stacked along the orbit, where a faint mover shows. A
     * real object stays in the middle while the stars move. With {@code recover}, a session where the objects were not
     * detected is searched along the path ({@link LinkSteps#search}) when the prediction is certain to
     * {@value #SEARCHED_UNCERTAINTY_ARCSEC}": where the object is found or possibly found, its cut-outs are centred on
     * the place found and keep the prediction, so the window can show both.
     */
    static Map<String, Object> follow(Workspace workspace, File file, String id, LinkSteps.Target target, List<WorkspaceSession> sessions,
                                      int frames, Integer size, boolean stack, boolean recover, String title, String note,
                                      PrintStream log) throws Exception {
        Board board = open(workspace, file);
        List<String> keys = target.keys();
        var joint = LinkSteps.observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        List<String> members = keys.stream().map(k -> k.substring(0, k.indexOf('/'))).distinct().toList();
        record Pick(String session, LinkSteps.PathFrame frame, double scaleArcsec) { }
        List<List<Pick>> bySession = new ArrayList<>();
        Map<String, LinkSteps.SessionPath> onPath = new LinkedHashMap<>();
        Map<String, WorkspaceSession> named = new LinkedHashMap<>();
        double largestUncertaintyPx = 0;
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            LinkSteps.SessionPath path = LinkSteps.path(solution, workspace, site, session);
            if (path == null || path.frames().isEmpty()) continue;
            log.println(id + ": " + session.name() + ", " + path.frames().size() + " frames on the path"
                    + (path.excluded() > 0 ? " (and " + path.excluded() + " excluded)" : ""));
            var middle = path.frames().get(path.frames().size() / 2);
            var a = path.wcs().pixelToSky(middle.x(), middle.y());
            var b = path.wcs().pixelToSky(middle.x() + 1, middle.y());
            double scale = SkyMath.separationArcsec(a.getRaDegrees(), a.getDecDegrees(), b.getRaDegrees(), b.getDecDegrees());
            List<Pick> picks = new ArrayList<>();
            int n = path.frames().size();
            int take = Math.min(frames, n);
            for (int i = 0; i < take; i++) {
                var f = path.frames().get(take == 1 ? n / 2 : (int) Math.round(i * (n - 1.0) / (take - 1)));
                picks.add(new Pick(session.name(), f, scale));
                if (f.semiMajorArcmin() != null) largestUncertaintyPx = Math.max(largestUncertaintyPx, f.semiMajorArcmin() * 60 / scale);
            }
            bySession.add(picks);
            onPath.put(session.name(), path);
            named.put(session.name(), session);
        }
        if (bySession.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "The objects' orbit falls in no frame of the sessions.");
        bySession.sort(Comparator.comparing(p -> p.getFirst().frame().time()));
        int chosenSize = size != null ? size : Board.DEFAULT_SIZE;
        int largest = chosenSize;
        Board.Panel panel = new Board.Panel();
        panel.id = id;
        panel.title = title != null ? title : String.join(" + ", keys.stream().map(BoardSteps::shortKey).toList());
        panel.objects = List.copyOf(keys);
        panel.blink = new Board.Blink();
        panel.blink.size = chosenSize;
        List<Map<String, Object>> searches = new ArrayList<>();
        List<String> foundIn = new ArrayList<>(), notFoundIn = new ArrayList<>();
        for (List<Pick> picks : bySession) {
            String name = picks.getFirst().session();
            boolean detected = keys.stream().anyMatch(k -> k.startsWith(name + "/"));
            LinkSteps.SessionPath path = onPath.get(name);
            double scale = picks.getFirst().scaleArcsec();
            LinkSteps.Recovery found = null;
            String why = null;
            if (!detected && recover) {
                double uncertainty = path.frames().stream().map(LinkSteps.PathFrame::semiMajorArcmin)
                        .filter(java.util.Objects::nonNull).mapToDouble(u -> u * 60).max().orElse(0);
                if (uncertainty > SEARCHED_UNCERTAINTY_ARCSEC) {
                    why = String.format(Locale.ROOT, "not searched: the prediction is uncertain by more than the %.0f\" the search covers", SEARCHED_UNCERTAINTY_ARCSEC);
                } else {
                    found = LinkSteps.search(workspace, named.get(name), path, null, log);
                    if (found.snr() == null) why = found.verdict();
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("session", name);
                    m.put("verdict", found.verdict());
                    if (found.snr() != null) {
                        m.put("snr", WorkspaceSession.round(found.snr()));
                        m.put("controlSnr", found.controlSnr().stream().map(WorkspaceSession::round).toList());
                        m.put("offsetArcsec", WorkspaceSession.round(found.offsetArcsec()));
                    }
                    searches.add(m);
                    String day = name.length() >= 10 ? name.substring(0, 10) : name;
                    if (found.located()) foundIn.add(String.format(Locale.ROOT, "%s%s (SNR %.1f, %.1f\" from the prediction)",
                            LinkSteps.POSSIBLE.equals(found.verdict()) ? "possibly " : "", day, found.snr(), found.offsetArcsec()));
                    else if (found.snr() != null) notFoundIn.add(day);
                }
            }
            boolean located = found != null && found.located();
            double dx = located ? found.dx() : 0, dy = located ? found.dy() : 0;
            for (Pick p : picks) {
                Board.Cutout c = cutout(name, p.frame(), keys);
                locate(c, p.frame(), scale, detected, found, why);
                if (size == null && !detected) {
                    // An uncertain prediction gets a larger cut-out of its own, so the object is in it; a place found
                    // gets one that holds both it and the prediction. The others stay small.
                    int needed = located ? 2 * (int) Math.ceil((2 * Math.hypot(dx, dy) + 24) / 2)
                            : p.frame().semiMajorArcmin() == null ? 0
                            : 2 * (int) Math.ceil((4 * p.frame().semiMajorArcmin() * 60 / scale + 16) / 2);
                    needed = Math.min(Board.MAX_SIZE, needed);
                    if (needed > chosenSize) { c.size = needed; largest = Math.max(largest, needed); }
                }
                panel.blink.cutouts.add(c);
            }
            List<LinkSteps.PathFrame> all = path.frames();
            if (stack && all.size() >= 2) {
                // The frames stacked along the orbit: a faint mover too faint for one frame shows here.
                int n = all.size(), take = Math.min(STACK_FRAMES, n);
                Board.Cutout c = cutout(name, all.get(n / 2), keys);
                locate(c, all.get(n / 2), scale, detected, found, why);
                c.size = panel.blink.cutouts.getLast().size;
                c.stack = new ArrayList<>();
                for (int i = 0; i < take; i++) {
                    var f = all.get(take == 1 ? n / 2 : (int) Math.round(i * (n - 1.0) / (take - 1)));
                    c.stack.add(new Board.StackFrame(f.file().getFileName(), WorkspaceSession.round(f.x() + dx), WorkspaceSession.round(f.y() + dy)));
                }
                c.label = "Stack of " + take + " frames along the orbit · " + c.label;
                panel.blink.cutouts.add(c);
            }
        }
        var o = solution.orbit();
        String searched = foundIn.isEmpty() && notFoundIn.isEmpty() ? ""
                : " A search along the path" + (foundIn.isEmpty() ? "" : " found it on " + String.join(", ", foundIn))
                + (foundIn.isEmpty() || notFoundIn.isEmpty() ? "" : "; it") + (notFoundIn.isEmpty() ? "" : " did not find it on " + String.join(", ", notFoundIn)) + ".";
        panel.note = note != null ? note : String.format(Locale.ROOT,
                "Follows %s along their joint orbit (a %.3f AU, e %.3f, i %.2f°, RMS %.2f\") through %d session%s, %d nights with the "
                        + "object detected (%s). The cut-outs are centred on the orbit: a real object stays in the middle while the "
                        + "stars move.%s%s", String.join(", ", keys) + (target.places().isEmpty() ? ""
                                : " with the " + target.places().size() + (target.places().size() == 1 ? " place" : " places")
                                + " of object " + target.object()), o.a(), o.e(), o.i(), o.rmsArcsec(),
                bySession.size(), bySession.size() == 1 ? "" : "s", members.size(), String.join(", ", members),
                largestUncertaintyPx > 2 ? String.format(Locale.ROOT, " Where it was not detected the prediction is uncertain by up to %.0f px.", largestUncertaintyPx) : "",
                searched);
        put(board, panel, file);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("board", file.getPath());
        out.put("panel", id);
        out.put("sessions", bySession.stream().map(p -> p.getFirst().session()).toList());
        out.put("cutouts", panel.blink.cutouts.size());
        out.put("size", chosenSize);
        out.put("largestSize", largest);
        out.put("searches", searches);
        return out;
    }

    /** A cut-out of one frame on the path, labelled with the session, the time and whether the object was detected there. */
    private static Board.Cutout cutout(String session, LinkSteps.PathFrame frame, List<String> keys) {
        Board.Cutout c = new Board.Cutout();
        c.session = session;
        c.frame = frame.file().getFileName();
        c.x = WorkspaceSession.round(frame.x());
        c.y = WorkspaceSession.round(frame.y());
        String detected = keys.stream().filter(k -> k.startsWith(session + "/")).map(k -> k.substring(k.indexOf('#') + 1))
                .reduce((x, y) -> x + ", " + y).orElse(null);
        String uncertainty = frame.semiMajorArcmin() == null ? "" : String.format(Locale.ROOT, " ±%.1f\"", frame.semiMajorArcmin() * 60);
        c.label = session + " · " + TIME.format(frame.time()) + " UTC · " + (detected != null ? "detected as " + detected : "predicted" + uncertainty);
        return c;
    }

    /**
     * Says where a cut-out's centre comes from: detected, or for a session where the object was not detected the place
     * the path search found (keeping the prediction) or the prediction with its uncertainty, and why it was not found
     * or searched. The label says the same.
     */
    private static void locate(Board.Cutout c, LinkSteps.PathFrame frame, double scaleArcsec, boolean detected,
                               LinkSteps.Recovery found, String why) {
        if (detected) { c.position = Board.DETECTED; return; }
        Double uncertaintyArcsec = frame.semiMajorArcmin() == null ? null : frame.semiMajorArcmin() * 60;
        if (uncertaintyArcsec != null) c.uncertaintyPixels = WorkspaceSession.round(uncertaintyArcsec / scaleArcsec);
        String controls = found == null || found.controlSnr().isEmpty() ? ""
                : String.format(Locale.ROOT, ", controls up to %.1f", found.controlSnr().stream().mapToDouble(Double::doubleValue).max().orElse(0));
        if (found != null && found.located()) {
            c.position = LinkSteps.POSSIBLE.equals(found.verdict()) ? Board.POSSIBLE : Board.RECOVERED;
            c.predicted = new Board.Point(c.x, c.y);
            c.x = WorkspaceSession.round(frame.x() + found.dx());
            c.y = WorkspaceSession.round(frame.y() + found.dy());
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
