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
    private static final Pattern UNCERTAINTY = Pattern.compile("predicted ±(\\d+(?:\\.\\d+)?)\"");
    private static final java.time.format.DateTimeFormatter CLOCK = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
            .withZone(java.time.ZoneOffset.UTC);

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
        Board.SessionResult recorded = result(panel, cutout.session);
        if (recorded != null && recorded.result != null) {
            switch (recorded.result) {
                case Board.ORIGINAL: return Status.ORIGINAL;
                case Board.DETECTED: return Status.ALSO_DETECTED;
                case Board.FOUND: return Status.FOUND;
                case Board.POSSIBLE: return Status.POSSIBLE;
                case Board.NOT_FOUND: return Status.NOT_FOUND;
                case Board.NOT_SEARCHED: return Status.NOT_SEARCHED;
                default: break;
            }
        }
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
            case NOT_SEARCHED -> shown(cutout)
                    ? "Not detected in this session and not searched (the prediction is too uncertain for the search). Look inside the "
                    + "dashed circle, the prediction's uncertainty, and click on the object if you see it."
                    : "Not detected in this session, and the prediction is too uncertain to search: the object may well be "
                    + "outside this cut-out. The dashed ticks mark where the orbit puts it.";
            case PREDICTED -> "Not detected in this session; only the orbit's prediction is shown (dashed ticks; the circle is its "
                    + "uncertainty). Look for the object there and click on it if you see it.";
        });
        return text.toString();
    }

    /** A short caption for the overview: the stack, the time ("04:53 UTC", from the cut-out or its label), or the frame. */
    public static String caption(Board.Cutout cutout) {
        String when = null;
        if (cutout.time != null) {
            try {
                when = CLOCK.format(java.time.Instant.parse(cutout.time)) + " UTC";
            } catch (java.time.format.DateTimeParseException unreadable) {
                // the label's, below
            }
        }
        Matcher time = TIME.matcher(cutout.label == null ? "" : cutout.label);
        if (when == null && time.find()) when = time.group(1) + " UTC";
        if (cutout.stack != null && !cutout.stack.isEmpty()) return "Stack of " + cutout.stack.size();
        return when != null ? when : "Frame " + cutout.frame;
    }

    /** A group's heading in the overview: the session and, when the cut-outs have one, the status of its first. */
    public static String heading(Board.Panel panel, Group group) {
        Status status = status(panel, panel.blink.cutouts.get(group.from()));
        return status == null ? group.session() : group.session() + " · " + status.word;
    }

    /**
     * Whether a cut-out is worth showing: not a bare prediction whose uncertainty circle is larger than the largest
     * cut-out (older boards made such cut-outs; they could show any patch of sky), unless the targeted search looked for
     * the object there.
     */
    public static boolean shown(Board.Cutout cutout) {
        if (!Board.PREDICTED.equals(cutout.position) || Boolean.TRUE.equals(cutout.searched)) return true;
        if (cutout.uncertaintyPixels != null && cutout.uncertaintyPixels > Board.LOOKABLE_UNCERTAINTY_PIXELS) return false;
        // Older boards could hold a prediction that was not a number, written as the frame's corner with 0 px of
        // uncertainty; its label still gives the uncertainty in arcseconds. More than a degree fits in no cut-out at
        // any camera's pixel scale.
        Matcher u = UNCERTAINTY.matcher(cutout.label == null ? "" : cutout.label);
        return !(u.find() && Double.parseDouble(u.group(1)) > 3600);
    }

    /** The recorded result of a session, or null. */
    static Board.SessionResult result(Board.Panel panel, String session) {
        if (panel.sessions == null || session == null) return null;
        for (Board.SessionResult r : panel.sessions) if (session.equals(r.session)) return r;
        return null;
    }

    /**
     * The panel's summary for the window, as HTML: for a blink that follows objects, the original detection, the
     * detections linked to it, the joint orbit, one line for each other session with what happened there (from the
     * recorded results, else from the cut-outs), and the question the verdict answers; then the agent's note. Colours
     * for the statuses come from {@code colour} (a CSS colour for each tone).
     */
    public static String summaryHtml(Board.Panel panel, java.util.function.Function<Tone, String> colour) {
        StringBuilder html = new StringBuilder("<html><head><style>p { margin-top: 2px; margin-bottom: 2px; } "
                + "table { margin-top: 2px; }</style></head><body>");
        if (panel.blink != null && panel.objects != null && !panel.objects.isEmpty()) {
            String first = session(panel.objects.getFirst());
            html.append(line("Original detection", first + " · " + detectionsIn(panel, first)));
            List<String> linked = new ArrayList<>();
            for (String key : panel.objects) {
                String s = session(key);
                if (!s.equals(first) && !linked.contains(s)) linked.add(s);
            }
            for (String s : linked) html.append(line("Also detected", s + " · " + detectionsIn(panel, s) + ", linked to the original detection"));
            if (panel.orbit != null) html.append(line("Joint orbit", orbit(panel.orbit)));
            List<String[]> rows = new ArrayList<>();
            if (panel.sessions != null) {
                for (Board.SessionResult r : panel.sessions) {
                    if (Board.ORIGINAL.equals(r.result) || Board.DETECTED.equals(r.result)) continue;
                    rows.add(row(r, colour));
                }
            } else {
                for (Group g : groups(panel.blink)) {
                    Board.Cutout c = panel.blink.cutouts.get(g.from());
                    Status s = status(panel, c);
                    if (s == null || s.tone == Tone.MEASURED && s != Status.FOUND) continue;
                    String detail = c.label == null ? "" : c.label;
                    int cut = detail.indexOf(" UTC · ");
                    detail = cut >= 0 ? detail.substring(cut + 7) : detail;
                    rows.add(new String[]{colour.apply(s.tone), shown(c) ? s.word : "Not shown", g.session(),
                            shown(c) ? detail : "the orbit is too uncertain here to point at the object"});
                }
            }
            if (!rows.isEmpty()) {
                html.append("<p style='margin-top:6px'><b>The other sessions the orbit falls in</b> (searched along the orbit where its prediction is certain enough):</p>");
                html.append("<table cellspacing='0' cellpadding='1'>");
                for (String[] r : rows) {
                    html.append("<tr><td style='color:").append(r[0]).append("' nowrap><b>").append(escape(r[1])).append("</b>&nbsp;&nbsp;</td>")
                            .append("<td nowrap>").append(escape(r[2])).append("&nbsp;&nbsp;</td><td>").append(escape(r[3])).append("</td></tr>");
                }
                html.append("</table>");
            }
            html.append("<p style='margin-top:6px'><i>Your verdict: is this one real object, at the solid ticks wherever it was detected or found? "
                    + "Where you see it away from the ticks, click on it in the cut-out shown alone.</i></p>");
        }
        if (panel.note != null && !panel.note.isBlank()) {
            boolean summarised = panel.blink != null && panel.objects != null && !panel.objects.isEmpty();
            html.append("<p").append(summarised ? " style='margin-top:6px'" : "").append(">")
                    .append(summarised ? "<b>Agent's note:</b> " : "").append(escape(panel.note).replace("\n", "<br>")).append("</p>");
        }
        return html.append("</body></html>").toString();
    }

    /** The summary as {@link #summaryHtml(Board.Panel, java.util.function.Function)} gives it, uncoloured. */
    public static String summaryHtml(Board.Panel panel) {
        return summaryHtml(panel, tone -> "inherit");
    }

    private static String line(String what, String text) {
        return "<p><b>" + escape(what) + ":</b> " + escape(text) + "</p>";
    }

    /** The detections of the panel's objects in a session, in words; or the session's recorded ones. */
    private static String detectionsIn(Board.Panel panel, String session) {
        String named = detection(panel, session);
        return named == null ? "detected" : named;
    }

    /** The joint orbit in words: its elements, what it is fitted to, and its fit. */
    static String orbit(Board.Orbit o) {
        List<String> parts = new ArrayList<>();
        if (o.a != null && o.e != null && o.i != null) parts.add(String.format(Locale.ROOT, "a %.2f AU, e %.2f, i %.1f°", o.a, o.e, o.i));
        if (o.observations != null) {
            String fitted = o.observations + (o.observations == 1 ? " observation" : " observations");
            if (o.places != null && o.places > 0) fitted += " (" + o.places + (o.places == 1 ? " measured place" : " measured places") + ")";
            if (o.arcDays != null) fitted += o.arcDays < 1 ? String.format(Locale.ROOT, " over %.1f hours", o.arcDays * 24)
                    : String.format(Locale.ROOT, " over %.1f days", o.arcDays);
            parts.add("fitted to " + fitted);
        }
        if (o.rmsArcsec != null) parts.add(String.format(Locale.ROOT, "RMS %.2f\"", o.rmsArcsec));
        return String.join(" · ", parts);
    }

    /** One session's line: its status word (coloured), the session, and what happened there. */
    private static String[] row(Board.SessionResult r, java.util.function.Function<Tone, String> colour) {
        String u = r.uncertaintyArcsec == null ? "" : " (±" + angle(r.uncertaintyArcsec) + ")";
        String controls = r.controlSnr == null ? "" : String.format(Locale.ROOT, ", noise peaks up to %.1f", r.controlSnr);
        return switch (r.result == null ? "" : r.result) {
            case Board.FOUND -> new String[]{colour.apply(Tone.MEASURED), "Found by search", r.session,
                    String.format(Locale.ROOT, "%.1f\" from the prediction%s, signal-to-noise %.1f%s: check it is the object",
                            nz(r.offsetArcsec), u, nz(r.snr), controls)};
            case Board.POSSIBLE -> new String[]{colour.apply(Tone.POSSIBLE), "Possibly found", r.session,
                    String.format(Locale.ROOT, "%.1f\" from the prediction%s, signal-to-noise %.1f%s: check whether you see it",
                            nz(r.offsetArcsec), u, nz(r.snr), controls)};
            case Board.NOT_FOUND -> new String[]{colour.apply(Tone.PREDICTION), "Not found", r.session,
                    "nothing above the noise near the prediction" + u + (r.snr == null ? "" : String.format(Locale.ROOT, " (best %.1f%s)", r.snr, controls))};
            case Board.NOT_SEARCHED -> new String[]{colour.apply(Tone.PREDICTION), "Not searched", r.session,
                    "the prediction" + u + " is too uncertain for the search; look inside its circle"};
            case Board.TOO_UNCERTAIN -> new String[]{colour.apply(Tone.PREDICTION), "Not shown", r.session,
                    "the orbit is too uncertain here" + u + " to point at the object"};
            default -> new String[]{colour.apply(Tone.PREDICTION), r.result == null ? "" : r.result, r.session, ""};
        };
    }

    private static double nz(Double value) {
        return value == null ? Double.NaN : value;
    }

    /** An angle in arcseconds, in the unit that reads best: degrees, arcminutes or arcseconds. */
    static String angle(double arcsec) {
        if (arcsec >= 3600) return String.format(Locale.ROOT, "%.0f°", arcsec / 3600);
        if (arcsec >= 60) return String.format(Locale.ROOT, "%.0f′", arcsec / 60);
        return String.format(Locale.ROOT, "%.1f″", arcsec);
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
