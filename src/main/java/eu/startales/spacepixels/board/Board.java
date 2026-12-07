package eu.startales.spacepixels.board;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * An agent board ({@code <name>.board.json}): what an agent shows the user for review, as a title and a list of
 * panels. Each panel is a picture the agent made, or a blink of cut-outs that SpacePixels cuts from session frames
 * itself. The agent writes the board; the user's marks go to a separate review file ({@link BoardReview}), so neither
 * overwrites the other. The format is documented in CLI.md (Agent boards).
 */
public final class Board {
    /** The board file's name ending. */
    public static final String SUFFIX = ".board.json";
    /** The smallest and largest cut-out, and the default, in pixels. */
    public static final int MIN_SIZE = 16, MAX_SIZE = 512, DEFAULT_SIZE = 64;
    /** The default time each cut-out of a blink is shown, in milliseconds. */
    public static final int DEFAULT_FRAME_MILLIS = 500;

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** The format's version; 1. */
    public int version = 1;
    /** The board's title. */
    public String title;
    /**
     * The folder session names are relative to (absolute, or relative to the board's folder); when absent, the nearest
     * folder above the board holding a workspace file ({@code spacepixels_workspace.json}), else the board's folder.
     */
    public String workspace;
    /** The panels, in the order the user reviews them. */
    public List<Panel> panels = new ArrayList<>();
    /**
     * The marks the user chooses from, at most three, in the order of the keys 1 to 3; absent means
     * {@link BoardReview#MARKS} (real, artefact, unsure). A frame check uses {@code exclude} and {@code keep}.
     */
    public List<String> marks;
    /**
     * Set when the board asks about whole frames of one session, as SpacePixels' frame check does after detection:
     * panels name their {@link Panel#frame}, and the frames marked {@code exclude} can be excluded from the session.
     */
    public FrameCheck frameCheck;

    /** The session a frame-check board is about. */
    public static final class FrameCheck {
        /** The folder of the session's frames (absolute, or relative to the board's folder). */
        public String folder;
        /** The report the check was made on, for reference; may be absent. */
        public String report;
    }

    /** The mark a frame-check board uses for a frame to leave out, and for one to keep. */
    public static final String EXCLUDE = "exclude", KEEP = "keep";

    /** The marks of this board: its own, or {@link BoardReview#MARKS}. */
    public List<String> marks() {
        return marks == null || marks.isEmpty() ? BoardReview.MARKS : marks;
    }

    /** One thing to review: a picture or a blink, with the agent's title and note. */
    public static final class Panel {
        /** Unique within the board; marks refer to it. */
        public String id;
        public String title;
        /** The agent's explanation: what to look at, and why. */
        public String note;
        /** A PNG or JPEG file, absolute or relative to the board's folder. */
        public String picture;
        /** A blink of cut-outs. */
        public Blink blink;
        /** On a frame-check board: the file name of the frame the panel is about. */
        public String frame;
        /**
         * The objects the blink follows, as {@code session/report#id}, so the panel can be made again from them (for
         * example after the orbit gained observations); absent when the agent did not say.
         */
        public List<String> objects;
        /** Optional: the joint orbit the blink follows, as the window summarises it. */
        public Orbit orbit;
        /**
         * Optional: what happened in each session the orbit falls in, in time order, including those given no cut-out
         * because the prediction is too uncertain there; the window's summary and the cut-outs' statuses come from it.
         */
        public List<SessionResult> sessions;
    }

    /** A blink's joint orbit: its elements, its fit and what it is fitted to. */
    public static final class Orbit {
        /** Semi-major axis (AU), eccentricity, inclination (degrees) and the fit's RMS (arcseconds). */
        public Double a, e, i, rmsArcsec;
        /** How many observations it is fitted to, how many of them are measured places, and the days they span. */
        public Integer observations, places;
        public Double arcDays;
    }

    /** What happened in a session: the original detection, another detection, the path search's result, or why there was none. */
    public static final String ORIGINAL = "original", FOUND = "found", NOT_FOUND = "not found", NOT_SEARCHED = "not searched",
            TOO_UNCERTAIN = "too uncertain";
    /** The known values of {@link SessionResult#result}. */
    public static final List<String> RESULTS = List.of(ORIGINAL, Board.DETECTED, FOUND, Board.POSSIBLE, NOT_FOUND, NOT_SEARCHED, TOO_UNCERTAIN);
    /**
     * The largest prediction uncertainty, in pixels, whose circle still fits in the largest cut-out: a session where
     * the prediction is more uncertain gets no cut-out, since it could show any patch of sky.
     */
    public static final double LOOKABLE_UNCERTAINTY_PIXELS = MAX_SIZE / 2.0 - 8;

    /** One session of a blink and what happened there. */
    public static final class SessionResult {
        public String session;
        /** One of {@link #RESULTS}: {@value #ORIGINAL}, {@value #DETECTED} (also detected), {@value #FOUND},
         *  {@value #POSSIBLE}, {@value #NOT_FOUND}, {@value #NOT_SEARCHED} or {@value #TOO_UNCERTAIN}. */
        public String result;
        /** The detections of the blink's objects in this session ({@code session/report#id}). */
        public List<String> objects;
        /** The middle of the frames the orbit falls in (ISO 8601, UTC). */
        public String time;
        /** The path search: the signal-to-noise found, the highest control's, and the offset from the prediction. */
        public Double snr, controlSnr, offsetArcsec;
        /** The prediction's uncertainty (the semi-major axis of its error ellipse), for a session without a detection. */
        public Double uncertaintyArcsec;
    }

    /** Where a cut-out's centre comes from. */
    public static final String DETECTED = "detected", RECOVERED = "recovered", POSSIBLE = "possible", PREDICTED = "predicted";
    /** The known values of {@link Cutout#position}. */
    public static final List<String> POSITIONS = List.of(DETECTED, RECOVERED, POSSIBLE, PREDICTED);

    /** Cut-outs shown one after another. */
    public static final class Blink {
        /** The cut-outs' size in pixels when a cut-out does not give its own ({@value #DEFAULT_SIZE}). */
        public Integer size;
        /** How long each cut-out is shown, in milliseconds ({@value #DEFAULT_FRAME_MILLIS}). */
        public Integer frameMillis;
        public List<Cutout> cutouts = new ArrayList<>();
    }

    /** A square cut from one frame of a session, centred where the object is (or is predicted to be). */
    public static final class Cutout {
        /** A session folder: a name in the workspace, or a path (absolute, or relative to the board's folder). */
        public String session;
        /** The frame: its number (1 is the first {@code frame_*.fit} in name order) or its file name. */
        public String frame;
        /** The centre in the frame's pixels, as reports and the command line give positions. */
        public double x, y;
        /** This cut-out's size in pixels; the blink's when absent. */
        public Integer size;
        /** Shown with the cut-out, for example the night and what is expected there. */
        public String label;
        /**
         * Optional: the cut-out is the mean of these frames of the same session, each cut centred on its own position
         * (for example along an orbit), which shows an object too faint for one frame; {@link #frame}, {@link #x} and
         * {@link #y} then give the reference the centre ticks follow.
         */
        public List<StackFrame> stack;
        /**
         * Where the centre comes from: {@value #DETECTED} (the object was detected in this session, or the orbit fits
         * its detections), {@value #RECOVERED} or {@value #POSSIBLE} (found near the prediction by a path search, or
         * possibly found), or {@value #PREDICTED} (only the orbit's prediction). Absent on older boards, which are drawn
         * as detected.
         */
        public String position;
        /** For a recovered or possible centre: where the orbit predicted the object, in the frame's pixels. */
        public Point predicted;
        /** For a prediction: its uncertainty (the semi-major axis of the error ellipse) in the frame's pixels. */
        public Double uncertaintyPixels;
        /**
         * For a prediction searched over its uncertainty ellipse: the ellipse's semi-minor axis in the frame's pixels, and
         * the direction of its long axis in the frame (degrees from the x axis towards the y axis). Absent for a circle.
         */
        public Double uncertaintyMinorPixels, uncertaintyAngleDegrees;
        /** Whether the targeted search looked for the object in this session (so the cut-out shows, however uncertain). */
        public Boolean searched;
        /** Optional: the frame's middle time (ISO 8601, UTC), for the window's captions. */
        public String time;
    }

    /** A position in a frame's pixels. */
    public static final class Point {
        public double x, y;

        public Point() { }

        public Point(double x, double y) {
            this.x = x;
            this.y = y;
        }
    }

    /** One frame of a stacked cut-out, with the object's position in it. */
    public static final class StackFrame {
        public String frame;
        public double x, y;

        public StackFrame() { }

        public StackFrame(String frame, double x, double y) {
            this.frame = frame;
            this.x = x;
            this.y = y;
        }
    }

    /** Reads a board, checking its structure. */
    public static Board read(File file) throws IOException {
        Board board;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            board = GSON.fromJson(reader, Board.class);
        } catch (JsonParseException bad) {
            throw new IOException("Not a readable board: " + bad.getMessage(), bad);
        }
        if (board == null) throw new IOException("The board file is empty.");
        List<String> problems = board.problems();
        if (!problems.isEmpty()) throw new IOException(String.join(" ", problems));
        return board;
    }

    /** Writes the board, replacing the file only once complete (a window reloading it never sees half a board). */
    public void write(File file) throws IOException {
        try (StagedFile staged = new StagedFile(file)) {
            try (Writer writer = staged.newWriter()) { GSON.toJson(this, writer); }
            staged.publish();
        }
    }

    /** What is wrong with the board's structure; empty when nothing is. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (version != 1) problems.add("Board format version " + version + " is not known (1 is).");
        if (panels == null) { problems.add("The board has no panels list."); return problems; }
        if (marks != null && (marks.size() > 3 || marks.stream().anyMatch(Board::blank)
                || new HashSet<>(marks).size() != marks.size())) {
            problems.add("marks must be one to three different words.");
        }
        if (frameCheck != null && blank(frameCheck.folder)) problems.add("frameCheck needs the session's folder.");
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < panels.size(); i++) {
            Panel p = panels.get(i);
            String name = p == null || blank(p.id) ? "Panel " + (i + 1) : "Panel " + p.id;
            if (p == null) { problems.add(name + " is empty."); continue; }
            if (blank(p.id)) problems.add(name + " has no id.");
            else if (!ids.add(p.id)) problems.add(name + ": the id is used twice.");
            if ((p.picture == null) == (p.blink == null)) problems.add(name + " needs either a picture or a blink.");
            if (p.blink != null) {
                if (p.blink.cutouts == null || p.blink.cutouts.isEmpty()) problems.add(name + ": the blink has no cut-outs.");
                else for (int k = 0; k < p.blink.cutouts.size(); k++) {
                    Cutout c = p.blink.cutouts.get(k);
                    String where = name + ", cut-out " + (k + 1);
                    if (c == null) { problems.add(where + " is empty."); continue; }
                    if (blank(c.session)) problems.add(where + " names no session.");
                    if (blank(c.frame)) problems.add(where + " names no frame.");
                    if (!Double.isFinite(c.x) || !Double.isFinite(c.y)) problems.add(where + ": x and y must be numbers.");
                    if (c.stack != null) for (int j = 0; j < c.stack.size(); j++) {
                        StackFrame f = c.stack.get(j);
                        if (f == null || blank(f.frame) || !Double.isFinite(f.x) || !Double.isFinite(f.y)) {
                            problems.add(where + ", stack frame " + (j + 1) + " needs a frame, x and y.");
                        }
                    }
                    if (c.position != null && !POSITIONS.contains(c.position)) {
                        problems.add(where + ": position must be one of " + String.join(", ", POSITIONS) + ".");
                    }
                    if (c.predicted != null && (!Double.isFinite(c.predicted.x) || !Double.isFinite(c.predicted.y))) {
                        problems.add(where + ": predicted needs x and y.");
                    }
                    if (c.uncertaintyPixels != null && !(c.uncertaintyPixels >= 0)) problems.add(where + ": uncertaintyPixels must be 0 or more.");
                    if (c.uncertaintyMinorPixels != null && !(c.uncertaintyMinorPixels >= 0)) problems.add(where + ": uncertaintyMinorPixels must be 0 or more.");
                    if (c.uncertaintyAngleDegrees != null && !Double.isFinite(c.uncertaintyAngleDegrees)) problems.add(where + ": uncertaintyAngleDegrees must be a number.");
                    int size = size(p.blink, c);
                    if (size < MIN_SIZE || size > MAX_SIZE) problems.add(where + ": the size must be " + MIN_SIZE + " to " + MAX_SIZE + " pixels.");
                }
                if (p.sessions != null) for (int k = 0; k < p.sessions.size(); k++) {
                    SessionResult r = p.sessions.get(k);
                    if (r == null || blank(r.session)) problems.add(name + ", session " + (k + 1) + " names no session.");
                    else if (r.result == null || !RESULTS.contains(r.result)) {
                        problems.add(name + ", session " + r.session + ": result must be one of " + String.join(", ", RESULTS) + ".");
                    }
                }
                if (p.blink.frameMillis != null && (p.blink.frameMillis < 50 || p.blink.frameMillis > 10_000)) {
                    problems.add(name + ": frameMillis must be 50 to 10000.");
                }
            }
        }
        return problems;
    }

    /** The folder of a frame-check board's session, resolved against the board's folder; null for other boards. */
    public File frameCheckFolder(File boardFile) {
        if (frameCheck == null || blank(frameCheck.folder)) return null;
        File folder = new File(frameCheck.folder);
        return folder.isAbsolute() ? folder : new File(boardFile.getAbsoluteFile().getParentFile(), frameCheck.folder);
    }

    /** The panel with this id, or null. */
    public Panel panel(String id) {
        for (Panel p : panels) if (p.id.equals(id)) return p;
        return null;
    }

    /** A cut-out's size: its own, else the blink's, else {@value #DEFAULT_SIZE}. */
    public static int size(Blink blink, Cutout cutout) {
        return cutout.size != null ? cutout.size : blink.size != null ? blink.size : DEFAULT_SIZE;
    }

    /**
     * A fingerprint of a panel's content (CRC-32 of its JSON, in hex). A mark records it, so a panel the agent changed
     * after the user marked it can be shown as changed.
     */
    public static String fingerprint(Panel panel) {
        CRC32 crc = new CRC32();
        crc.update(GSON.toJson(panel).getBytes(StandardCharsets.UTF_8));
        return String.format("%08x", crc.getValue());
    }

    /** The review file beside a board: {@code <name>.review.json}. */
    public static File reviewFile(File boardFile) {
        String name = boardFile.getName();
        String base = name.endsWith(SUFFIX) ? name.substring(0, name.length() - SUFFIX.length())
                : name.endsWith(".json") ? name.substring(0, name.length() - 5) : name;
        return new File(boardFile.getAbsoluteFile().getParentFile(), base + BoardReview.SUFFIX);
    }

    static boolean blank(String s) { return s == null || s.isBlank(); }
}
