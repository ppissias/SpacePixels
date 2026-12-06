package eu.startales.spacepixels.board;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a blink's cut-outs show and what they ask of the user, in words, for the Board window: a status for each
 * cut-out (the original detection, another detection linked to it, a place the path search found, or only the
 * orbit's prediction), the question that goes with it, a short caption for the overview, and the panel's cut-outs
 * grouped by session. Works from the cut-outs' fields; a blink without them (written by hand) gets no status.
 */
public final class BoardText {
    private static final Pattern TIME = Pattern.compile("\\b(\\d{2}:\\d{2}) UTC\\b");

    /** How a status is drawn: like a place measured, like a possible find, or like a prediction. */
    public enum Tone { MEASURED, POSSIBLE, PREDICTION }

    /** What a cut-out shows. */
    public enum Status {
        ORIGINAL("Original detection", Tone.MEASURED),
        ALSO_DETECTED("Also detected", Tone.MEASURED),
        DETECTED("Detected", Tone.MEASURED),
        FOUND("Found by search", Tone.MEASURED),
        POSSIBLE("Possibly found", Tone.POSSIBLE),
        NOT_FOUND("Not found", Tone.PREDICTION),
        NOT_SEARCHED("Prediction only", Tone.PREDICTION),
        PREDICTED("Prediction", Tone.PREDICTION);

        public final String word;
        public final Tone tone;

        Status(String word, Tone tone) {
            this.word = word;
            this.tone = tone;
        }
    }

    /** Consecutive cut-outs of one session: indexes {@code from} (inclusive) to {@code to} (exclusive). */
    public record Group(String session, int from, int to) {
        public int size() { return to - from; }
    }

    private BoardText() { }

    /**
     * A cut-out's status, or null when the blink says nothing about its objects (no position and no objects: a blink
     * written by hand, whose label says what it shows).
     */
    public static Status status(Board.Panel panel, Board.Cutout cutout) {
        boolean objects = panel.objects != null && !panel.objects.isEmpty();
        if (cutout.position == null && !objects) return null;
        String position = cutout.position == null ? Board.DETECTED : cutout.position;
        return switch (position) {
            case Board.RECOVERED -> Status.FOUND;
            case Board.POSSIBLE -> Status.POSSIBLE;
            case Board.PREDICTED -> {
                String label = cutout.label == null ? "" : cutout.label;
                yield label.contains("not found") ? Status.NOT_FOUND : label.contains("not searched") ? Status.NOT_SEARCHED : Status.PREDICTED;
            }
            default -> {
                if (!objects) yield Status.DETECTED;
                if (session(panel.objects.getFirst()).equals(cutout.session)) yield Status.ORIGINAL;
                yield panel.objects.stream().anyMatch(k -> session(k).equals(cutout.session)) ? Status.ALSO_DETECTED : Status.DETECTED;
            }
        };
    }

    /**
     * What the cut-out shows and what to do with it, in a few sentences: the stack (when it is one), then the status's
     * question, naming the detection where there is one.
     */
    public static String explain(Board.Panel panel, Board.Cutout cutout) {
        Status status = status(panel, cutout);
        StringBuilder text = new StringBuilder();
        if (cutout.stack != null && !cutout.stack.isEmpty()) {
            text.append(String.format(Locale.ROOT, "A stack of %d frames along the orbit: an object moving this way adds up at the "
                    + "centre, while the stars become streaks. ", cutout.stack.size()));
        }
        if (status == null) return text.toString().strip();
        String detection = detection(panel, cutout.session);
        text.append(switch (status) {
            case ORIGINAL -> "The original detection" + (detection == null ? "" : ", " + detection) + ", as found in this session. "
                    + "For comparison: the object is at the solid ticks and stays there in every cut-out of this session while the stars move.";
            case ALSO_DETECTED -> "Also detected in this session" + (detection == null ? "" : ", as " + detection)
                    + ", and linked to the original detection: the joint orbit is fitted to both. For comparison: the object is at the solid ticks.";
            case DETECTED -> "Detected in this session: the object is at the solid ticks.";
            case FOUND -> "Not detected in this session, but the search along the orbit found a source near the prediction (dashed ticks). "
                    + "Is it the object, at the solid ticks? If you see the object elsewhere, click on it.";
            case POSSIBLE -> "Not detected in this session; the search along the orbit found a weak source near the prediction "
                    + "(dashed ticks). Do you see the object at the amber ticks? Click on it if you do.";
            case NOT_FOUND -> "Not detected in this session, and the search along the orbit found nothing above the noise. "
                    + "Look near the prediction (dashed ticks; the circle is its uncertainty) and click on the object if you see it.";
            case NOT_SEARCHED -> "Not detected in this session, and the prediction is too uncertain to search: the object may well be "
                    + "outside this cut-out. The dashed ticks mark where the orbit puts it.";
            case PREDICTED -> "Not detected in this session; only the orbit's prediction is shown (dashed ticks; the circle is its "
                    + "uncertainty). Look for the object there and click on it if you see it.";
        });
        return text.toString();
    }

    /** A short caption for the overview: the time from the label ("04:53 UTC"), the stack, or the frame. */
    public static String caption(Board.Cutout cutout) {
        Matcher time = TIME.matcher(cutout.label == null ? "" : cutout.label);
        String when = time.find() ? time.group(1) + " UTC" : null;
        if (cutout.stack != null && !cutout.stack.isEmpty()) return "Stack of " + cutout.stack.size();
        return when != null ? when : "Frame " + cutout.frame;
    }

    /** A group's heading in the overview: the session and, when the cut-outs have one, the status of its first. */
    public static String heading(Board.Panel panel, Group group) {
        Status status = status(panel, panel.blink.cutouts.get(group.from()));
        return status == null ? group.session() : group.session() + " · " + status.word;
    }

    /** The panel's summary for the window, as HTML: the agent's note. */
    public static String summaryHtml(Board.Panel panel) {
        StringBuilder html = new StringBuilder("<html><body>");
        if (panel.note != null && !panel.note.isBlank()) html.append("<p>").append(escape(panel.note).replace("\n", "<br>")).append("</p>");
        return html.append("</body></html>").toString();
    }

    /** Text made safe for HTML. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The blink's cut-outs in runs of the same session, in order. */
    public static List<Group> groups(Board.Blink blink) {
        List<Group> groups = new ArrayList<>();
        int from = 0;
        for (int i = 1; i <= blink.cutouts.size(); i++) {
            if (i == blink.cutouts.size() || !same(blink.cutouts.get(i).session, blink.cutouts.get(from).session)) {
                groups.add(new Group(blink.cutouts.get(from).session, from, i));
                from = i;
            }
        }
        return groups;
    }

    /** The detection of the panel's objects in this session, in words ("track T9", "faint mover FM8"), or null. */
    static String detection(Board.Panel panel, String session) {
        if (panel.objects == null) return null;
        List<String> named = new ArrayList<>();
        for (String key : panel.objects) if (session(key).equals(session)) named.add(name(key));
        return named.isEmpty() ? null : String.join(" and ", named);
    }

    /** An object's id in words: a track, a faint mover, or the id as it is. */
    static String name(String key) {
        String id = key.contains("#") ? key.substring(key.lastIndexOf('#') + 1) : key;
        if (id.matches("FM\\d+")) return "faint mover " + id;
        if (id.matches("T\\d+")) return "track " + id;
        return id;
    }

    /** A key's session: the part before its report folder ({@code session/report#id}). */
    static String session(String key) {
        int slash = key.indexOf('/');
        return slash < 0 ? key : key.substring(0, slash);
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
