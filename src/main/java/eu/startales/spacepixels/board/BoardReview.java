package eu.startales.spacepixels.board;

import com.google.gson.JsonParseException;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The user's marks on a board's panels ({@code <name>.review.json} beside the board): real, artefact or unsure, a
 * comment, and where the user found the object in cut-outs. Only SpacePixels' Board window writes it; the agent reads it. A mark keeps the panel's title and
 * fingerprint from when it was made, so a mark on a panel the agent changed or removed since stays readable and can
 * be shown as out of date.
 */
public final class BoardReview {
    /** The review file's name ending. */
    public static final String SUFFIX = ".review.json";
    public static final String REAL = "real", ARTEFACT = "artefact", UNSURE = "unsure";
    /** The marks a panel can have. */
    public static final List<String> MARKS = List.of(REAL, ARTEFACT, UNSURE);

    /** The format's version; 1. */
    public int version = 1;
    /** The board file's name. */
    public String board;
    /** The marks by panel id, in the order they were first made. */
    public Map<String, Mark> marks = new LinkedHashMap<>();

    /** The user's verdict on one panel. */
    public static final class Mark {
        /** One of the board's marks ({@value #REAL}, {@value #ARTEFACT}, {@value #UNSURE} unless it names its own), or null with only a comment. */
        public String mark;
        public String comment;
        /** When the mark or comment last changed (UTC, ISO 8601). */
        public String markedAtUtc;
        /** The panel's title and {@link Board#fingerprint} when it was marked. */
        public String panelTitle;
        public String panelFingerprint;
        /** Where the user found the object, one place per cut-out, in cut-out order; absent when none. */
        public List<Position> positions;
    }

    /**
     * A place the user clicked on in a cut-out, in the frame's pixels. {@code cutout} counts the panel's cut-outs from
     * 1; {@code session} and {@code frame} are the cut-out's, and for a stacked cut-out ({@code stack}) the frame is
     * its reference, whose path position the stack is centred on. {@code centroid} is true when the place is the
     * measured centroid of the source clicked, with its signal-to-noise {@code snr}; false when it is the click itself
     * (no clear source there; {@code snr} is then what the centroid found, or absent).
     */
    public static final class Position {
        public int cutout;
        public String session;
        public String frame;
        public boolean stack;
        public double x, y;
        public boolean centroid;
        public Double snr;
        public String measuredAtUtc;
    }

    /** Reads a review file; an empty review when there is none yet. */
    public static BoardReview read(File file) throws IOException {
        if (!file.isFile()) return new BoardReview();
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            BoardReview review = Board.GSON.fromJson(reader, BoardReview.class);
            if (review == null) return new BoardReview();
            if (review.marks == null) review.marks = new LinkedHashMap<>();
            return review;
        } catch (JsonParseException bad) {
            throw new IOException("Not a readable review file: " + bad.getMessage(), bad);
        }
    }

    /** Writes the review, replacing the file only once complete. */
    public void write(File file) throws IOException {
        try (StagedFile staged = new StagedFile(file)) {
            try (Writer writer = staged.newWriter()) { Board.GSON.toJson(this, writer); }
            staged.publish();
        }
    }

    /**
     * Sets a panel's mark and comment (a null mark and blank comment remove the entry), recording the panel's title
     * and fingerprint and the time.
     */
    public void set(Board.Panel panel, String mark, String comment) {
        set(panel, mark, comment, MARKS);
    }

    /** As {@link #set(Board.Panel, String, String)}, with the board's own marks ({@link Board#marks()}). */
    public void set(Board.Panel panel, String mark, String comment, List<String> allowed) {
        if (mark != null && !allowed.contains(mark)) throw new IllegalArgumentException("Unknown mark " + mark);
        String text = comment == null || comment.isBlank() ? null : comment.strip();
        Mark existing = marks.get(panel.id);
        if (mark == null && text == null && (existing == null || existing.positions == null)) { marks.remove(panel.id); return; }
        Mark m = marks.computeIfAbsent(panel.id, id -> new Mark());
        m.mark = mark;
        m.comment = text;
        m.markedAtUtc = Instant.now().toString();
        m.panelTitle = panel.title;
        m.panelFingerprint = Board.fingerprint(panel);
    }

    /** The place the user gave for a panel's cut-out (counted from 1), or null. */
    public Position position(Board.Panel panel, int cutout) {
        Mark m = marks.get(panel.id);
        if (m == null || m.positions == null) return null;
        for (Position p : m.positions) if (p.cutout == cutout) return p;
        return null;
    }

    /**
     * Sets the place of a panel's cut-out (replacing one given before), or with null removes it; the mark and comment
     * stay. A panel left with no mark, comment or place loses its entry.
     */
    public void setPosition(Board.Panel panel, int cutout, Position position) {
        Mark m = marks.get(panel.id);
        if (m == null && position == null) return;
        if (m == null) {
            m = new Mark();
            m.panelTitle = panel.title;
            m.panelFingerprint = Board.fingerprint(panel);
            marks.put(panel.id, m);
        }
        List<Position> kept = new ArrayList<>();
        if (m.positions != null) for (Position p : m.positions) if (p.cutout != cutout) kept.add(p);
        if (position != null) {
            position.cutout = cutout;
            position.measuredAtUtc = Instant.now().toString();
            kept.add(position);
            kept.sort(Comparator.comparingInt(p -> p.cutout));
        }
        m.positions = kept.isEmpty() ? null : kept;
        if (m.mark == null && m.comment == null && m.positions == null) marks.remove(panel.id);
    }

    /** Whether a mark was made on a different version of the panel than {@code panel}. */
    public static boolean outOfDate(Mark mark, Board.Panel panel) {
        return mark != null && mark.panelFingerprint != null && !mark.panelFingerprint.equals(Board.fingerprint(panel));
    }
}
