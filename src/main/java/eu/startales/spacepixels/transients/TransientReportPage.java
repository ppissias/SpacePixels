/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import eu.startales.spacepixels.report.SharedReportPage;
import eu.startales.spacepixels.util.BuildInfo;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CloudPatches;
import io.github.ppissias.jtransient.fixedcamera.ConditionFlag;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.MotionModel;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The pages of a fixed-camera report, laid out as the detection report: what was found first, with a toolbar that
 * stays in view, and the poor-condition events, screening and run details folded below. Every table scrolls in its own
 * box. The pictures carry no marks; the pages draw each event's outline over them while the mouse is on the picture,
 * in the report and in the page that shows a whole frame.
 */
final class TransientReportPage {
    static final String STYLE_FILE = "transient_report.css";
    static final String SCRIPT_FILE = "transient_report.js";
    /** The page that shows a whole frame, with its events outlined while the mouse is on it. */
    static final String FRAME_PAGE = "frame_view.html";
    /** About how wide the cut-outs, the whole frame of an event and the map are shown, in screen pixels. */
    private static final double CUTOUT_SHOWN = 300, FRAME_SHOWN = 420, MAP_SHOWN = 1300;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** Run-wide pictures, as links from the report folder; null when they were not made. */
    record Pictures(String referenceFrame, String eventsMap, String starMotion, String masks) {
    }

    /** An event kind as the report names it, with its section and the style of its outlines. */
    private enum Kind {
        STREAK(CameraEventKind.STREAK, "streaks", "streak", "Single-frame streaks", "meteor candidates"),
        TRACK(CameraEventKind.STREAK_TRACK, "tracks", "track", "Multi-frame tracks", "satellite candidates"),
        TRAIL(CameraEventKind.DOTTED_TRAIL, "trails", "trail", "Dotted trails", "possible aircraft"),
        FLASH(CameraEventKind.POINT_FLASH, "flashes", "flash", "Point flashes", null);

        final CameraEventKind kind;
        final String anchor;
        final String css;
        final String title;
        final String meaning;

        Kind(CameraEventKind kind, String anchor, String css, String title, String meaning) {
            this.kind = kind;
            this.anchor = anchor;
            this.css = css;
            this.title = title;
            this.meaning = meaning;
        }

        String heading() {
            return meaning == null ? title : title + " (" + meaning + ")";
        }

        static Kind of(CameraEventKind kind) {
            for (Kind k : values()) if (k.kind == kind) return k;
            throw new IllegalArgumentException("Unknown event kind " + kind);
        }
    }

    private final TransientRunResult r;
    private final TransientInventory inv;
    private final List<TransientEventView> views;
    private final Map<Integer, String> frameViews;
    private final Pictures pictures;
    private final StringBuilder h = new StringBuilder();
    /** How many events of each kind lie outside, and inside, poor conditions. */
    private final Map<Kind, Integer> counts = new EnumMap<>(Kind.class);
    private final Map<Kind, Integer> poorCounts = new EnumMap<>(Kind.class);
    private final int poorEvents;
    private final List<TransientHighlights.Highlight> highlights;

    private TransientReportPage(TransientRunResult result, List<TransientEventView> views,
                                Map<Integer, String> frameViews, Pictures pictures) {
        this.r = result;
        this.inv = result.inventory;
        this.views = views;
        this.frameViews = frameViews;
        this.pictures = pictures;
        for (Kind kind : Kind.values()) {
            counts.put(kind, 0);
            poorCounts.put(kind, 0);
        }
        int poor = 0;
        for (TransientEventView v : views) {
            (v.poor ? poorCounts : counts).merge(Kind.of(v.event.kind), 1, Integer::sum);
            if (v.poor) poor++;
        }
        poorEvents = poor;
        highlights = TransientHighlights.select(views);
    }

    /**
     * The report page.
     *
     * @param result the run
     * @param views its events with their pictures
     * @param frameViews the full-size pictures by frame number, as links from the report folder
     * @param pictures the run-wide pictures
     * @return the page's HTML
     */
    static String report(TransientRunResult result, List<TransientEventView> views, Map<Integer, String> frameViews,
                         Pictures pictures) {
        return new TransientReportPage(result, views, frameViews, pictures).report();
    }

    private String report() {
        head("Meteor Watch report", null);
        h.append("<h1>Meteor Watch report</h1>\n");
        sessionHeader();
        toolbar();
        highlights();
        overview();
        map();
        for (Kind kind : Kind.values()) {
            if (counts.get(kind) == 0) continue;
            h.append("<section class='panel' id='").append(kind.anchor).append("'><h2>").append(esc(kind.heading()))
                    .append(" (").append(counts.get(kind)).append(")</h2>\n");
            eventCards(views.stream().filter(v -> v.is(kind.kind, false)).toList());
            h.append("</section>\n");
        }
        poorConditionEvents();
        screening();
        suggestedExclusions();
        autoTune();
        runInformation();
        h.append("<p class='nothing-found'>SpacePixels ").append(esc(BuildInfo.version("spacepixels")))
                .append(" · the original frames are only read, never changed</p>\n");
        foot();
        return h.toString();
    }

    // ---- The page around the sections ----

    private void head(String title, String bodyClass) {
        h.append("<!DOCTYPE html>\n<html lang='en'><head><meta charset='utf-8'>")
                .append("<meta name='viewport' content='width=device-width, initial-scale=1'><title>").append(esc(title))
                .append("</title><link rel='stylesheet' href='").append(STYLE_FILE).append("'>")
                .append(SharedReportPage.REMEMBERED_APPEARANCE).append("</head><body")
                .append(bodyClass == null ? "" : " class='" + bodyClass + "'").append(">\n");
    }

    private void foot() {
        h.append("<script src='").append(SCRIPT_FILE).append("'></script>\n</body></html>\n");
    }

    /** The run in one line under the title. */
    private void sessionHeader() {
        h.append("<div class='session-header'>");
        item("Folder", r.folder.getName());
        item("Frames", inv.frames.size() + " " + String.join(", ", inv.formats));
        if (!inv.frames.isEmpty()) {
            TransientFrameInfo first = inv.frames.get(0), last = inv.frames.get(inv.frames.size() - 1);
            item("Session", time(first) + " to " + time(last));
            item("Image", first.width + " × " + first.height + " px");
        }
        item("Cadence", number(inv.medianCadenceSeconds, 1) + " s");
        if (inv.exposedFraction > 0) item("Exposed", number(inv.exposedFraction * 100, 1) + " % of the time");
        if (r.screening != null && !r.screening.segments().isEmpty()) {
            item("Searched", number(TransientConditions.searchedShare(r.screening) * 100, 0) + " % of the frame");
        }
        h.append("</div>\n");
    }

    private void item(String label, String value) {
        h.append("<span class='item'><span class='label'>").append(label).append("</span><b>").append(esc(value))
                .append("</b></span>");
    }

    private void toolbar() {
        h.append("<div class='report-toolbar'><nav class='report-nav'><span class='nav-title'>Jump to</span>");
        if (!views.isEmpty()) nav("highlights", "Highlights", null, false);
        nav("overview", "Overview", null, false);
        if (hasMap()) nav("map", "Map", null, false);
        for (Kind kind : Kind.values()) {
            if (counts.get(kind) > 0) nav(kind.anchor, kind.title, counts.get(kind), false);
        }
        if (poorEvents > 0) nav("poor-conditions", "Poor-condition events", poorEvents, true);
        nav("screening", "Screening", null, true);
        nav("suggested-exclusions", "Suggested exclusions", r.suggestedAreas.size(), true);
        if (tuning() != null) nav("auto-tune", autoTuneTitle(), null, true);
        nav("run", "Run information", null, true);
        h.append("</nav><div class='report-controls'>");
        if (!views.isEmpty()) {
            // The events in the order of the page, so that stepping through them moves down it.
            h.append("<button type='button' class='id-link' id='report-previous'>Previous event</button>")
                    .append("<label>Event <select id='report-finding-select'><option value=''>Choose an event</option>");
            for (boolean poor : new boolean[]{false, true}) {
                for (Kind kind : Kind.values()) {
                    for (TransientEventView v : views) {
                        if (!v.is(kind.kind, poor)) continue;
                        h.append("<option value='").append(v.anchor()).append("'>").append(v.id).append(" · ")
                                .append(esc(kindName(v))).append(poor ? ", poor" : "").append("</option>");
                    }
                }
            }
            h.append("</select></label><button type='button' class='id-link' id='report-next'>Next event</button>");
            outlinesControl();
        }
        h.append("<a href='").append(esc(r.jsonFile.getName())).append("' class='id-link' download>Report data JSON</a>")
                .append(SharedReportPage.APPEARANCE_CONTROLS).append("</div></div>\n");
    }

    private void outlinesControl() {
        h.append("<label class='report-speed-control'>Outlines <select id='report-outlines' title='When the outline around ")
                .append("an event is drawn over its pictures'><option value='hover'>On mouse-over</option>")
                .append("<option value='on'>Always</option></select></label>")
                .append("<label class='report-speed-control'>Detected pixels <select id='report-pixels' ")
                .append("title='Red shows the pixels grouped by the detector in this exposure, before the event threshold is applied'>")
                .append("<option value='hover'>On mouse-over</option><option value='on'>Always</option>")
                .append("<option value='off'>Off</option></select></label>");
    }

    private void nav(String anchor, String label, Integer count, boolean muted) {
        h.append("<a href='#").append(anchor).append("'").append(muted ? " class='nav-muted'" : "").append(">")
                .append(esc(label));
        if (count != null) h.append("<span class='nav-count'>").append(count).append("</span>");
        h.append("</a>");
    }

    // ---- What was found ----

    /** Leads with observed spans, including convincing trails from poor-condition frames. */
    private void highlights() {
        if (r.screening != null && r.screening.segments().stream().anyMatch(s ->
                s.motionModel != null && !s.motionModel.timeCheckMessage.isEmpty())) {
            h.append("<p class='panel motion-warning'>Star motion differs from a fixed camera. Check the capture times. ")
                    .append("Tracking can leave extra stars in the results. <a href='#screening'>See screening</a></p>");
        }
        if (views.isEmpty()) return;
        List<TransientHighlights.Highlight> cards = highlights;
        h.append("<section class='panel' id='highlights'><h2>Night highlights</h2>");
        if (cards.isEmpty()) {
            h.append("<p>No clear trails stood out. <a href='#overview'>Review all detections</a> for faint or broken trails.</p>");
        } else {
            h.append("<p class='section-lede'>Likely crossings, including trails in poor conditions. ")
                    .append("Choose an event number to inspect it. The full list keeps each detection.</p>")
                    .append("<div class='night-gallery'>");
            int shown = 0;
            for (TransientHighlights.Highlight card : cards) {
                if (shown++ == 6) {
                    h.append("</div><details><summary>More highlights (").append(cards.size() - 6)
                            .append(")</summary><div class='night-gallery'>");
                }
                TransientEventView v = card.cover();
                h.append("<article class='night-pick'><h3>").append(esc(card.title())).append("</h3>");
                if (v.eventImage != null) {
                    h.append("<a href='#").append(v.anchor()).append("'><img loading='lazy' src='").append(v.eventImage)
                            .append("' alt='").append(v.id).append(" in frame ").append(v.pictureFrame).append("'></a>");
                }
                h.append("<p>Frame ").append(v.pictureFrame);
                if (card.events().stream().anyMatch(piece -> piece.poor)) h.append(" · poor conditions");
                h.append("</p><p>").append(esc(card.reason())).append("</p><div class='pick-controls'>");
                for (TransientEventView piece : card.events()) {
                    h.append("<a class='id-link' href='#").append(piece.anchor()).append("'>").append(piece.id).append("</a>");
                }
                if (v.eventImage != null && (v.beforeImage != null || v.afterImage != null)) {
                    h.append("<button type='button' class='id-link blink-pick' aria-pressed='false' data-event='")
                            .append(v.anchor()).append("'>Blink</button>");
                }
                h.append("</div></article>");
            }
            h.append("</div>");
            if (cards.size() > 6) h.append("</details>");
        }
        h.append("</section>");
    }

    private void overview() {
        h.append("<section class='panel' id='overview'><h2>Overview</h2>");
        if (r.screenOnly) {
            h.append("<p class='section-lede'>This was a screen-only run; detection was not run.</p>");
        } else {
            h.append("<p class='section-lede'>What this run found. Click a card to jump to its section.</p>");
            List<String> empty = new ArrayList<>();
            for (Kind kind : Kind.values()) {
                int count = counts.get(kind);
                if (count > 0) card(kind.anchor, count, kind.heading());
                else empty.add(kind.title.toLowerCase(Locale.ROOT) + (enabled(kind) ? "" : " (switched off)"));
            }
            if (poorEvents > 0) card("poor-conditions", poorEvents, "Poor-condition events, counted apart");
            if (views.size() == poorEvents) {
                h.append("<p>No transient events were found in the analysed frames").append(poorEvents == 0 ? "."
                        : " outside poor conditions; poor-condition events are listed in their own section below.").append("</p>");
            }
            if (!empty.isEmpty()) {
                h.append("<p class='nothing-found'>Nothing found: ").append(esc(String.join(", ", empty))).append(".</p>");
            }
        }
        h.append("<p class='nothing-found'>").append(esc(poorFramesText())).append(" ")
                .append(r.savedCalibration != null ? esc(r.savedCalibration) + "."
                        : r.autoTune != null && r.autoTune.level != null
                        ? "Auto-Tune " + esc(r.autoTune.level.displayName()) + " was on." : "Auto-Tune was off.")
                .append("</p>");
        if (!views.isEmpty()) eventTable();
        h.append("</section>\n");
    }

    private void card(String anchor, int value, String label) {
        h.append("<a class='metric-link' href='#").append(anchor).append("'><div class='metric-box'><span class='metric-value'>")
                .append(value).append("</span><span class='metric-label'>").append(esc(label)).append("</span></div></a>");
    }

    /** Every event in one table, each linked to its pictures. */
    private void eventTable() {
        h.append("<h3>All events</h3>");
        table("Event", "Kind", "Time", "Frame", "Frames", "x", "y", "Length (px)", "Direction (°)", "Peak (σ)", "Conditions");
        for (TransientEventView v : views) {
            CameraEvent e = v.event;
            cells("<a href='#" + v.anchor() + "'>" + v.id + "</a>", esc(kindName(v)), esc(time(frame(v.primaryFrame))),
                    v.primaryFrame, e.frameIndices.length, number(e.x, 1), number(e.y, 1), number(e.length, 1),
                    number(Math.toDegrees(e.angleRadians), 1), number(e.peakSnr, 1), v.poor ? "poor" : "good");
        }
        endTable();
    }

    private boolean hasMap() {
        return pictures.referenceFrame() != null
                && (!views.isEmpty() || !r.excludedAreas.isEmpty() || !r.suggestedAreas.isEmpty());
    }

    /** The middle frame with the events in layers that can be switched, and the excluded and suggested areas. */
    private void map() {
        if (!hasMap()) return;
        TransientFrameInfo frame = inv.frames.get(inv.frames.size() / 2);
        h.append("<section class='panel' id='map'><h2>Map of all events</h2><p class='section-lede'>Every event on the middle ")
                .append("frame of the night, so the stars around them are those of another time. Click a button to show or hide a ")
                .append("kind, and an outline or label to open its event.</p><div class='session-picture'><div class='sp-buttons'>");
        StringBuilder layers = new StringBuilder();
        for (Kind kind : Kind.values()) {
            eventLayer(layers, kind.title, kind.css, counts.get(kind), true, v -> v.is(kind.kind, false), frame);
        }
        eventLayer(layers, "Poor-condition events", "poor", poorEvents, false, v -> v.poor, frame);
        List<int[]> suggested = new ArrayList<>();
        for (TransientSuggestedAreas.Area area : r.suggestedAreas) suggested.add(area.place().rect);
        areaLayer(layers, "Excluded areas", "excluded", r.excludedAreas, true, frame);
        areaLayer(layers, "Suggested exclusions", "suggested", suggested, false, frame);
        if (pictures.eventsMap() != null) {
            h.append("<a class='sp-full' href='").append(pictures.eventsMap()).append("' target='_blank'>Marked picture (PNG)</a>");
        }
        h.append("</div><div class='sp-frame'><img class='sp-base' src='").append(pictures.referenceFrame()).append("' width='")
                .append(frame.width).append("' height='").append(frame.height).append("' alt='The middle frame of the night'>")
                .append(layers).append("</div></div></section>\n");
    }

    private void eventLayer(StringBuilder layers, String title, String css, int count, boolean on,
                            Predicate<TransientEventView> shown, TransientFrameInfo frame) {
        if (count == 0) return;
        double margin = EventOutline.margin(frame.width, MAP_SHOWN);
        layerButton(title, css, count, on);
        openLayer(layers, css, on, frame);
        for (TransientEventView v : views) {
            if (!shown.test(v)) continue;
            EventOutline outline = EventOutline.of(v.event);
            layers.append("<a href='#").append(v.anchor()).append("'><title>").append(v.id).append(" · ")
                    .append(esc(kindName(v) + " · " + time(frame(v.primaryFrame)))).append("</title>")
                    .append(outline.svg(margin));
            label(layers, outline, margin, 11.0 * frame.width / MAP_SHOWN, v.id);
            layers.append("</a>");
        }
        layers.append("</svg>");
    }

    private void areaLayer(StringBuilder layers, String title, String css, List<int[]> areas, boolean on,
                           TransientFrameInfo frame) {
        if (areas.isEmpty()) return;
        layerButton(title, css, areas.size(), on);
        openLayer(layers, css, on, frame);
        for (int[] a : areas) {
            layers.append("<rect x='").append(a[0]).append("' y='").append(a[1]).append("' width='").append(a[2])
                    .append("' height='").append(a[3]).append("'/>");
        }
        layers.append("</svg>");
    }

    private void layerButton(String title, String css, int count, boolean on) {
        h.append("<button type='button' class='id-link sp-toggle").append(on ? " active" : "").append("' data-layer='").append(css)
                .append("' aria-pressed='").append(on).append("'><span class='swatch ").append(css).append("'></span>")
                .append(esc(title)).append(" ").append(count).append("</button>");
    }

    private static void openLayer(StringBuilder layers, String css, boolean on, TransientFrameInfo frame) {
        layers.append("<svg class='sp-layer outline ").append(css).append("' data-layer='").append(css).append("' viewBox='0 0 ")
                .append(frame.width).append(" ").append(frame.height).append("'").append(on ? "" : " style='display:none'").append(">");
    }

    /** The cards of one kind; those that are probably no object come last, folded away. */
    private void eventCards(List<TransientEventView> shown) {
        List<TransientEventView> doubtful = new ArrayList<>();
        for (TransientEventView v : shown) {
            if (v.doubtful() && highlights.stream().noneMatch(card -> card.events().contains(v))) doubtful.add(v);
            else eventCard(v);
        }
        if (doubtful.isEmpty()) return;
        h.append("<details class='doubtful-events'><summary>Probably stars or foreground (").append(doubtful.size())
                .append(")</summary><p>In these, the same light is also in a neighbouring frame, where the stars have moved to, or the ")
                .append("event lies along the edge of the foreground.</p>");
        for (TransientEventView v : doubtful) eventCard(v);
        h.append("</details>");
    }

    /** An event: what was measured, its cut-outs in three frames, and the whole frame. */
    private void eventCard(TransientEventView v) {
        CameraEvent e = v.event;
        TransientFrameInfo info = frame(v.primaryFrame);
        boolean single = e.frameIndices.length == 1;
        h.append("<article class='detection-card event-card ").append(style(v)).append("' id='").append(v.anchor())
                .append("'><div class='detection-title'>").append(v.id).append(" · ").append(esc(TransientEventView.categoryLabel(e)))
                .append(v.poor ? " · poor conditions" : "").append("</div><dl class='anomaly-summary'>");
        if (info != null) fact("Time", esc(time(info)) + " <small>(" + esc(info.timeSource) + ")</small>");
        fact(single ? "Frame" : "Frames", single ? String.valueOf(v.primaryFrame)
                : e.firstFrameIndex + " to " + e.lastFrameIndex + " (" + e.frameIndices.length + ")");
        fact("Position", "x " + number(e.x, 1) + ", y " + number(e.y, 1) + " px");
        if (e.length > 0) {
            fact("Start to end", String.format(Locale.ROOT, "(%.1f, %.1f) to (%.1f, %.1f) px", e.x1, e.y1, e.x2, e.y2));
            fact("Length", number(e.length, 1) + " px");
            fact("Direction", number(Math.toDegrees(e.angleRadians), 1) + "° from +x");
        }
        fact("Brightness", "peak " + number(e.peakSnr, 1) + " σ; " + e.sourceCount + (e.sourceCount == 1 ? " source" : " sources"));
        if (e.dottedSpacingPx > 0) fact("Dot spacing", number(e.dottedSpacingPx, 1) + " px");
        fact("Colour", v.colour == null ? "not measured" : "<span class='swatch' style='background:rgb(" + v.colour[0] + ","
                + v.colour[1] + "," + v.colour[2] + ")'></span>" + esc(TransientImageRenderer.colourText(v.colour))
                + " at the brightest point");
        if (info != null) fact("Original file", originalLink(info, info.fileName));
        h.append("</dl><p class='anomaly-reason'>").append(esc(sentence(String.join("; ", v.matches))));
        if (e.reason != null && !e.reason.isEmpty()) h.append(" Why: ").append(esc(e.reason)).append(".");
        h.append("</p>");
        String review = TransientHighlights.description(v.picture);
        if (!review.isEmpty()) h.append("<p class='review-note'>").append(esc(review)).append("</p>");
        if (v.eventImage != null) {
            h.append("<div class='event-pictures'>");
            cutout(v, "Frame before", v.pictureFrame - 1, v.beforeImage, false);
            cutout(v, single ? "Event frame" : "Selected frame of the event", v.pictureFrame, v.eventImage, true);
            cutout(v, "Frame after", v.pictureFrame + 1, v.afterImage, false);
            wholeFrame(v, frame(v.pictureFrame));
            h.append("</div>");
        }
        if (!single) eventFrames(v);
        h.append("</article>\n");
    }

    private void fact(String name, String valueHtml) {
        h.append("<div><dt>").append(esc(name)).append("</dt><dd>").append(valueHtml).append("</dd></div>");
    }

    /** One of the three cut-outs; the outline is defined in the event frame's and reused in the others. */
    private void cutout(TransientEventView v, String caption, int frame, String image, boolean event) {
        h.append("<figure class='cutout").append(event ? " event-frame" : "").append("'>");
        if (image == null) {
            h.append("<div class='missing'>No frame</div>");
        } else {
            int[] c = v.cutout;
            h.append("<a class='marked' href='").append(image).append("' target='_blank'><img loading='lazy' src='").append(image)
                    .append("' width='").append(c[2]).append("' height='").append(c[3]).append("' alt='").append(v.id).append(", ")
                    .append(esc(caption.toLowerCase(Locale.ROOT))).append("'><svg class='marks outline ").append(style(v))
                    .append("' viewBox='").append(c[0]).append(" ").append(c[1]).append(" ").append(c[2]).append(" ").append(c[3])
                    .append("' aria-hidden='true'>");
            if (event) {
                h.append("<g id='outline-").append(v.anchor()).append("'>")
                        .append(EventOutline.of(v.picture).svg(EventOutline.margin(c[2], CUTOUT_SHOWN))).append("</g>");
            } else {
                h.append("<use href='#outline-").append(v.anchor()).append("'/>");
            }
            h.append("</svg>");
            if (event) {
                h.append("<svg class='detected-pixels' aria-hidden='true' viewBox='").append(c[0]).append(" ")
                        .append(c[1]).append(" ").append(c[2]).append(" ").append(c[3]).append("'><path d='")
                        .append(pixelPath(v.picture.footprint, frame(frame).width)).append("'/></svg>");
            }
            h.append("</a>");
        }
        h.append("<figcaption>").append(esc(caption)).append(image == null ? "" : " · " + frame).append("</figcaption></figure>");
    }

    /** Draws sorted detector pixels in frame coordinates, merging horizontal runs without joining adjacent rows. */
    static String pixelPath(int[] pixels, int width) {
        if (pixels == null || pixels.length == 0) return "";
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < pixels.length;) {
            int start = pixels[i++], x = start % width, length = 1;
            while (i < pixels.length && x + length < width && pixels[i] == start + length) {
                length++;
                i++;
            }
            path.append('M').append(x).append(' ').append(start / width)
                    .append('h').append(length).append("v1h-").append(length).append('z');
        }
        return path.toString();
    }

    /** The whole frame of an event, with all its events outlined on mouse-over, linked to the page that shows it full size. */
    private void wholeFrame(TransientEventView v, TransientFrameInfo info) {
        if (v.frameView == null || info == null) return;
        double margin = EventOutline.margin(info.width, FRAME_SHOWN), size = 11.0 * info.width / FRAME_SHOWN;
        String page = framePageLink(v.pictureFrame, v);
        h.append("<figure class='whole-frame'><a class='marked' href='").append(page).append("' target='_blank'><img loading='lazy' src='")
                .append(v.frameThumb != null ? v.frameThumb : v.frameView).append("' width='").append(info.width).append("' height='")
                .append(info.height).append("' alt='The whole frame of ").append(v.id).append("'><svg class='marks' viewBox='0 0 ")
                .append(info.width).append(" ").append(info.height).append("' aria-hidden='true'>");
        for (TransientEventView other : views) {
            if (other != v && !inFrame(other, v.pictureFrame)) continue;
            EventOutline outline = EventOutline.of(other.inFrame(v.pictureFrame));
            h.append("<g class='outline ").append(style(other)).append(other == v ? "" : " other").append("'>").append(outline.svg(margin));
            label(h, outline, margin, size, other.id);
            h.append("</g>");
        }
        h.append("</svg></a><figcaption><a href='").append(page).append("' target='_blank'>Open full-size viewable copy</a> · ")
                .append(originalLink(info, "Open original frame")).append("</figcaption></figure>");
    }

    /** The frames of an event seen in several, each with its own full-size page and original file. */
    private void eventFrames(TransientEventView v) {
        table("Frame", "Time", "Full-size copy", "Original file");
        for (int index : v.event.frameIndices) {
            TransientFrameInfo info = frame(index);
            if (info == null) continue;
            cells(index, esc(time(info)), frameViews.containsKey(index)
                            ? "<a href='" + framePageLink(index, v) + "' target='_blank'>Open</a>" : "",
                    originalLink(info, info.fileName));
        }
        endTable();
    }

    private void poorConditionEvents() {
        if (poorEvents == 0) return;
        group("poor-conditions", "Poor-condition events (" + poorEvents + ")", "Events that touch a frame flagged for its sky, noise "
                + "or star count, or cross a cloud patch. They are kept for review and are not in the main counts.");
        table("Kind", "Events");
        for (Kind kind : Kind.values()) cells(esc(kind.heading()), poorCounts.get(kind));
        cells("<b>Total</b>", "<b>" + poorEvents + "</b>");
        endTable();
        for (Kind kind : Kind.values()) {
            if (poorCounts.get(kind) == 0) continue;
            h.append("<h3>").append(esc(kind.heading())).append(" (").append(poorCounts.get(kind)).append(")</h3>");
            eventCards(views.stream().filter(v -> v.is(kind.kind, true)).toList());
        }
        endGroup();
    }

    // ---- The night and the run ----

    /** Screening: flagged frames, star motion and shape, masks and the excluded areas. */
    private void screening() {
        group("screening", "Screening", "Frame conditions, star motion, foreground and hot pixels, and the areas left out.");
        h.append("<h3>Frame conditions</h3><p>").append(esc(poorFramesText())).append("</p>");
        Map<ConditionFlag, Integer> flagCounts = new EnumMap<>(ConditionFlag.class);
        List<FrameCondition> flagged = new ArrayList<>();
        for (FrameCondition c : r.screening.conditions()) {
            List<ConditionFlag> flags = flags(c);
            if (!flags.isEmpty()) flagged.add(c);
            for (ConditionFlag flag : flags) flagCounts.merge(flag, 1, Integer::sum);
        }
        if (flagged.isEmpty()) {
            h.append("<p class='nothing-found'>No frame carried a condition flag.</p>");
        } else {
            table("Condition", "Frames", "Meaning");
            flagCounts.forEach((flag, count) -> cells(esc(flagName(flag)), count, esc(flagMeaning(flag))));
            endTable();
            flaggedFrames(flagged);
        }
        segments();
        if (!r.excludedAreas.isEmpty()) {
            h.append("<h3>Excluded areas</h3><p>Left out of the search; the map and the masks picture show them.</p>");
            table("#", "x", "y", "Width", "Height");
            int number = 1;
            for (int[] a : r.excludedAreas) cells(number++, a[0], a[1], a[2], a[3]);
            endTable();
        }
        if (pictures.starMotion() != null || pictures.masks() != null) {
            h.append("<div class='screening-pictures'>");
            screeningPicture(pictures.starMotion(), "Learned pole and star paths",
                    "The arrows show how the stars move in 5 minutes.");
            screeningPicture(pictures.masks(), "Foreground, hot pixels and excluded areas",
                    "Green tint: foreground or excluded pixels. Red: hot pixels. Amber boxes: excluded areas.");
            h.append("</div>");
        }
        endGroup();
    }

    private void flaggedFrames(List<FrameCondition> flagged) {
        Map<Integer, Integer> eventsByFrame = new LinkedHashMap<>();
        for (TransientEventView v : views) for (int index : v.event.frameIndices) eventsByFrame.merge(index, 1, Integer::sum);
        h.append("<h3>Flagged frames</h3>");
        table("Frame", "Time", "Conditions", "Events", "Sky", "Noise", "Stars", "File");
        for (FrameCondition c : flagged) {
            TransientFrameInfo info = frame(c.frameIndex);
            List<String> names = new ArrayList<>();
            for (ConditionFlag flag : flags(c)) {
                names.add(flag == ConditionFlag.CLOUD_PATCH ? flagName(flag) + " (" + Long.bitCount(c.cloudTiles)
                        + " of " + CloudPatches.TILES + " tiles)" : flagName(flag));
            }
            cells(frameViews.containsKey(c.frameIndex) ? "<a href='" + FRAME_PAGE + "#frame=" + c.frameIndex + "' target='_blank'>"
                            + c.frameIndex + "</a>" : c.frameIndex,
                    esc(time(info)), esc(String.join(", ", names)), eventsByFrame.getOrDefault(c.frameIndex, 0),
                    number(c.skyMedian, 2), number(c.skyNoise, 2), c.starCount, info == null ? "" : esc(info.fileName));
        }
        endTable();
    }

    /** Names the fitted lens. A radial lens with k3 near 1/3 is an ordinary one; towards 0 it is a fisheye. */
    private static String lensName(MotionModel m) {
        if (m.projection != MotionModel.Projection.RADIAL) return "ordinary lens";
        return m.radialK3 > 0.15 ? "ordinary lens with distortion" : "fisheye lens";
    }

    private void segments() {
        h.append("<h3>Star motion and shape</h3>");
        table("Frames", "Count", "Motion model", "Star shape", "Masks");
        for (SegmentModel seg : r.screening.segments()) {
            MotionModel m = seg.motionModel;
            String motion = m == null ? "not fitted" : String.format(Locale.ROOT,
                    "%s, f = %.1f px%s, centre (%.1f, %.1f), pole (%.4f, %.4f) rad, RMS %.3f px (median %.3f), %d matches, rate ratio %.4f%s",
                    lensName(m), m.focalLengthPx(),
                    m.projection == MotionModel.Projection.RADIAL
                            ? String.format(Locale.ROOT, " (k3 %.4f)", m.radialK3) : "",
                    m.centerX, m.centerY, m.poleAlpha, m.poleBeta, m.fitRmsPx, m.fitMedianPx,
                    m.fitMatches, m.measuredRateRatio, m.timeCheckMessage.isEmpty() ? "" : " - " + m.timeCheckMessage);
            int hot = 0, foreground = 0;
            for (boolean[] row : seg.hotPixelMask) for (boolean b : row) if (b) hot++;
            for (boolean[] row : seg.foregroundMask) for (boolean b : row) if (b) foreground++;
            String shape = String.format(Locale.ROOT, "typical FWHM %.2f px, elongation %.2f (%d samples)",
                    seg.starShapeModel.typicalMajorFwhm(seg.width / 2.0, seg.height / 2.0, seg.width, seg.height),
                    seg.starShapeModel.typicalElongation(seg.width / 2.0, seg.height / 2.0, seg.width, seg.height),
                    seg.starShapeModel.totalSamples());
            cells(seg.firstFrameIndex + " to " + seg.lastFrameIndex, seg.lastFrameIndex - seg.firstFrameIndex + 1,
                    "<div class='wrap'>" + esc(motion) + "</div>", esc(shape), String.format(Locale.ROOT,
                            "hot %d px, foreground %.2f %%", hot, foreground * 100.0 / (seg.width * seg.height)));
        }
        endTable();
    }

    private void screeningPicture(String image, String title, String caption) {
        if (image == null) return;
        h.append("<figure><h3>").append(esc(title)).append("</h3><a href='").append(image)
                .append("' target='_blank'><img loading='lazy' src='").append(image).append("' alt='").append(esc(title))
                .append("'></a><figcaption>").append(esc(caption)).append("</figcaption></figure>");
    }

    /** The places where false alarms repeat (never applied automatically). */
    private void suggestedExclusions() {
        group("suggested-exclusions", "Suggested exclusions (" + r.suggestedAreas.size() + ")",
                "Places where false alarms keep coming back. They have not been applied.");
        if (r.suggestedAreas.isEmpty()) {
            h.append("<p>False alarms do not keep coming back at any place of the frame, so there is nothing to leave out.</p>");
        } else {
            h.append("<p>False alarms keep coming back at these places through the night, more often than chance explains. Nothing ")
                    .append("has been left out yet. Review each box first: switch on <b>Suggested exclusions</b> on the map to see where ")
                    .append("it lies. Nothing is searched inside an excluded area, so <b>Clear trails lost</b> lists the highlights of ")
                    .append("this night that a box would have hidden. The boxes are in <code>")
                    .append(TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE).append("</code>; <b>Draw…</b> in the window shows them on a ")
                    .append("frame, where you accept or change them, and <code>--exclude</code> takes the file too.</p>");
            table("#", "x", "y", "Width", "Height", "Findings removed", "Clear trails lost", "False alarms", "Over (min)");
            int number = 1;
            for (TransientSuggestedAreas.Area area : r.suggestedAreas) {
                TransientConditions.PersistentPlace p = area.place();
                cells(number++, p.rect[0], p.rect[1], p.rect[2], p.rect[3], area.findings().size(),
                        area.clearTrails().isEmpty() ? "none" : String.join(", ", area.clearTrails()), p.events,
                        number(p.spanMinutes, 0));
            }
            endTable();
        }
        endGroup();
    }

    /** This run's Auto-Tune, or the earlier one it took its thresholds from; null without either. */
    private TransientAutoTuneResult tuning() {
        return r.autoTune != null ? r.autoTune : r.savedAutoTune != null ? r.savedAutoTune.result() : null;
    }

    private String autoTuneTitle() {
        return tuning().level != null ? "Auto-Tune" : "Sensitivity at fixed thresholds";
    }

    /** The thresholds Auto-Tune chose, their false-alarm rates, and the measured sensitivity. */
    private void autoTune() {
        TransientAutoTuneResult t = tuning();
        if (t == null) return;
        boolean tuned = t.level != null;
        boolean saved = r.autoTune == null;
        group("auto-tune", autoTuneTitle(), tuned ? "The chosen thresholds, their false alarms and what they can find."
                : "What the configured thresholds can find.");
        if (saved) savedThresholds(t);
        h.append("<p>").append(tuned ? esc(t.level.displayName()) + " profile; point-flash null target "
                        + number(t.pointTargetPerHour, 2) + " events/hour. "
                        : "Auto-Tune off; sensitivity is measured at the configured thresholds. ")
                .append("Sampled ").append(t.sampledFrames).append(" clean frames (").append(number(t.sampledHours, 2)).append(" h) in ")
                .append(t.blocks.size()).append(t.blocks.size() == 1 ? " block" : " blocks").append("; poor-condition frames in the night: ")
                .append(t.poorConditionFrames).append(" of ").append(t.totalFrames).append(" (").append(number(t.poorConditionShare * 100, 1))
                .append(" %). Rejected dirty sample blocks: ").append(t.rejectedDirtyBlocks).append(".</p>");
        if (tuned) {
            h.append(saved ? "<h3>The Auto-Tune run's own thresholds and null rates</h3>"
                    : "<h3>Chosen thresholds and verification null rates</h3>");
            table("Kind", "Target (/h)", "Chosen (σ)", "Estimated null (/h)", "Measured null (/h)", "Measured null events");
            for (String kind : TransientAutoTuneResult.KINDS) {
                cells(esc(kindTitle(kind)), number(t.profileTargets.get(t.level.name()).get(kind), 2), number(t.chosenSigmas.get(kind), 1),
                        number(t.estimatedNullRates.get(kind), 2), number(t.measuredNullRates.get(kind), 2), t.measuredNullCounts.get(kind));
            }
            endTable();
            h.append("<h3>Profiles (estimated null rates at chosen thresholds)</h3>");
            List<String> headings = new ArrayList<>(List.of("Level"));
            for (String kind : TransientAutoTuneResult.KINDS) headings.add(kindTitle(kind));
            table(headings.toArray(String[]::new));
            for (String level : t.profileSigmas.keySet()) {
                List<Object> row = new ArrayList<>(List.of(esc(capital(level.toLowerCase(Locale.ROOT)))));
                for (String kind : TransientAutoTuneResult.KINDS) {
                    row.add(String.format(Locale.ROOT, "%.1f σ (%.2f/h)", t.profileSigmas.get(level).get(kind),
                            t.profileNullRates.get(level).get(kind)));
                }
                cells(row.toArray());
            }
            endTable();
        } else {
            h.append("<h3>Configured thresholds</h3>");
            table("Kind", "Chosen (σ)");
            for (String kind : TransientAutoTuneResult.KINDS) cells(esc(kindTitle(kind)), number(t.chosenSigmas.get(kind), 1));
            endTable();
        }
        if (saved && t.sensitivityMeasured && !FixedCameraStore.thresholds(r.settings).equals(t.chosenSigmas)) {
            h.append("<p>The sensitivity below was measured with the Auto-Tune run's own thresholds, not with this"
                    + " report's.</p>");
        }
        if (t.sensitivityMeasured) sensitivity(t);
        else h.append("<p class='nothing-found'>Sensitivity not measured (switched off).</p>");
        if (!t.blocks.isEmpty()) {
            h.append("<h3>Sampled clean blocks</h3>");
            table("Start frame", "End frame", "Frames", "Hours");
            for (TransientAutoTuneResult.Block b : t.blocks) cells(b.startFrame, b.endFrame, b.frameCount, number(b.hours, 3));
            endTable();
        }
        if (!t.notes.isEmpty()) {
            h.append("<ul>");
            for (String note : t.notes) h.append("<li>").append(esc(note)).append("</li>");
            h.append("</ul>");
        }
        endGroup();
    }

    /** This report's thresholds beside the false alarms the earlier Auto-Tune run measured for them. */
    private void savedThresholds(TransientAutoTuneResult t) {
        h.append("<p>").append(esc(r.savedCalibration)).append(". The measurements below are from that run.</p>");
        table("Kind", "This report (σ)", "Null (/h)");
        for (CameraEventKind kind : CameraEventKind.values()) {
            double sigma = FixedCameraStore.thresholds(r.settings).get(kind.name());
            Double rate = t.nullRate(kind.name(), sigma);
            cells(esc(kindTitle(kind.name())), FixedCameraStore.enabled(r.settings, kind) ? number(sigma, 1) : "off",
                    rate == null ? "not measured at this threshold" : number(rate, 2));
        }
        endTable();
    }

    private void sensitivity(TransientAutoTuneResult t) {
        List<String> headings = new ArrayList<>(List.of("Type"));
        for (double amp : TransientAutoTuneResult.AMPLITUDES) headings.add(String.format(Locale.ROOT, "%.0f σ", amp));
        String[] columns = headings.toArray(String[]::new);
        h.append("<h3>Injected sensitivity</h3><p>Recovered / injected, with the fraction and its 90 % binomial interval.</p>");
        table(columns);
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            List<Object> row = new ArrayList<>(List.of(typeName(type)));
            for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                String key = String.format(Locale.ROOT, "%.0f", amp);
                row.add(String.format(Locale.ROOT, "%d / %d<br>%.1f %% (%.1f-%.1f %%)",
                        t.injectionRecovered.get(type).getOrDefault(key, 0), t.injectionInjected.get(type).getOrDefault(key, 0),
                        100.0 * t.injectionRecoveredFraction.get(type).getOrDefault(key, 0.0),
                        100.0 * t.injectionCi90Low.get(type).getOrDefault(key, 0.0),
                        100.0 * t.injectionCi90High.get(type).getOrDefault(key, 1.0)));
            }
            cells(row.toArray());
        }
        endTable();
        h.append("<h3>Injection failures</h3><p>Merged with a real object / found as another kind / missed.</p>");
        table(columns);
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            List<Object> row = new ArrayList<>(List.of(typeName(type)));
            for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                String key = String.format(Locale.ROOT, "%.0f", amp);
                row.add(t.injectionMergedWithReal.get(type).getOrDefault(key, 0) + " / "
                        + t.injectionWrongKind.get(type).getOrDefault(key, 0) + " / "
                        + t.injectionMissed.get(type).getOrDefault(key, 0));
            }
            cells(row.toArray());
        }
        endTable();
        h.append("<h3>Recovery brightness</h3><p>The peak brightness at which half and nine tenths of the injected events are found.</p>");
        table("Type", "50 % (σ)", "90 % (σ)");
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            cells(typeName(type), number(t.recovery50.get(type), 1), number(t.recovery90.get(type), 1));
        }
        endTable();
    }

    private void runInformation() {
        group("run", "Run information", "The frames, their times and the settings of this run.");
        table("Item", "Value");
        row("Folder", r.folder.getAbsolutePath());
        row("Frames", inv.frames.size() + " (" + String.join(", ", inv.formats) + ")" + (inv.skippedFiles.isEmpty() ? ""
                : "; skipped " + inv.skippedFiles.size() + (inv.skippedFiles.size() == 1 ? " other file" : " other files")));
        if (!inv.frames.isEmpty()) {
            TransientFrameInfo first = inv.frames.get(0);
            row("Frame size", first.width + " x " + first.height + " px");
            row("Frame numbers", "0 to " + (inv.frames.size() - 1) + " in time order, as in " + r.jsonFile.getName());
            row("Time span", time(first) + " to " + time(inv.frames.get(inv.frames.size() - 1)) + " ("
                    + number(inv.spanSeconds / 60.0, 1) + " min)");
        }
        List<String> sources = new ArrayList<>();
        inv.timeSourceCounts.forEach((source, count) -> sources.add(source + ": " + count + (count == 1 ? " frame" : " frames")));
        row("Where times came from", String.join("; ", sources));
        if (inv.rawDecoder != null) row("Camera RAW decoder", inv.rawDecoder);
        row("Clock offset", r.clockOffsetSeconds == null ? "none; times are shown as recorded" : String.format(Locale.ROOT,
                "%+.0f s east of UTC (times shown in UTC where from the camera clock)", r.clockOffsetSeconds));
        row("Cadence", String.format(Locale.ROOT, "median %.2f s (min %.2f s, max %.2f s)", inv.medianCadenceSeconds,
                inv.minCadenceSeconds, inv.maxCadenceSeconds));
        row("Exposed fraction", number(inv.exposedFraction * 100.0, 1) + " % of the elapsed span; events between exposures are missed");
        row("Streaks", kindSetting(r.settings.streaksEnabled, r.settings.streakSigma));
        row("Streak tracks", kindSetting(r.settings.streakTracksEnabled, r.settings.streakTrackSigma));
        row("Dotted trails", kindSetting(r.settings.dottedTrailsEnabled, r.settings.dottedTrailSigma));
        row("Point flashes", kindSetting(r.settings.pointFlashesEnabled, r.settings.pointFlashSigma));
        row("Minimum streak length", number(r.settings.minStreakLengthPx, 1) + " px (streaks and streak tracks)");
        row("Dots in a dotted trail", "at least " + r.settings.dottedTrailMinDots);
        row("Chance test for dots", r.settings.dotChanceTest
                ? "on (dotted trails and dots joining a track must be unlikely by chance)" : "off");
        row("Most events in a frame", r.settings.maxEventsPerFrame + " (a frame with more reports none)");
        String tuning = r.autoTune != null && r.autoTune.level != null ? r.autoTune.level.displayName() + "; point target "
                + number(r.autoTune.pointTargetPerHour, 2) + "/h; sampled " + r.autoTune.sampledFrames + " clean frames ("
                + number(r.autoTune.sampledHours, 2) + " h)" : "off";
        row("Auto-Tune", r.savedCalibration == null ? tuning : esc(r.savedCalibration));
        row("Detection sensitivity", tuning() != null && tuning().sensitivityMeasured
                ? "measured on " + tuning().sampledFrames + " clean frames"
                + (r.autoTune == null ? " in the Auto-Tune run" : "") : "Sensitivity not measured (switched off)");
        row("Poor conditions", poorFramesText());
        row("Frames changed", "never; the original files are only read");
        endTable();
        if (!inv.gaps.isEmpty()) {
            h.append("<h3>Gaps above 1.5 times the median cadence</h3>");
            table("After frame", "File", "Gap (s)");
            for (double[] g : inv.gaps) cells((int) g[0], esc(inv.frames.get((int) g[0]).fileName), number(g[1], 1));
            endTable();
        }
        if (inv.skippedFiles.isEmpty()) {
            h.append("<p class='nothing-found'>No files were skipped.</p>");
        } else {
            h.append("<h3>Skipped files</h3>");
            table("File");
            for (String file : inv.skippedFiles) cells(esc(file));
            endTable();
        }
        endGroup();
    }

    // ---- The page of a whole frame ----

    /** An event as the frame page draws it: its outline without the margin, which follows the zoom. */
    private record FrameEvent(String id, String kind, String name, double x, double y, double half, double spread,
                              double degrees, String pixels) {
    }

    /** A frame of the frame page. */
    private record FrameEntry(int frame, String time, String file, String view, String original, int width, int height,
                              List<FrameEvent> events) {
    }

    /**
     * The page that shows a whole frame at any size, with its events outlined while the mouse is on it. Its address
     * names the frame and event, for example {@code frame_view.html#frame=12&event=E5}.
     *
     * @param result the run
     * @param views its events
     * @param frameViews the full-size pictures by frame number, as links from the report folder
     * @return the page's HTML
     */
    static String framePage(TransientRunResult result, List<TransientEventView> views, Map<Integer, String> frameViews) {
        TransientReportPage page = new TransientReportPage(result, views, frameViews, new Pictures(null, null, null, null));
        page.framePage();
        return page.h.toString();
    }

    private void framePage() {
        List<FrameEntry> frames = new ArrayList<>();
        frameViews.forEach((index, view) -> {
            TransientFrameInfo info = frame(index);
            List<FrameEvent> events = new ArrayList<>();
            for (TransientEventView v : views) {
                if (!inFrame(v, index)) continue;
                CameraEvent observation = v.inFrame(index);
                EventOutline o = EventOutline.of(observation);
                events.add(new FrameEvent(v.id, style(v), kindName(v) + (v.poor ? ", poor conditions" : ""), rounded(o.x()),
                        rounded(o.y()), rounded(o.half()), rounded(o.spread()), rounded(o.degrees()),
                        pixelPath(observation.footprint, info.width)));
            }
            frames.add(new FrameEntry(index, time(info), info.fileName, view, hrefFor(r.outputFolder, info.file),
                    info.width, info.height, events));
        });
        head("Meteor Watch frame", "frame-page");
        h.append("<div class='report-toolbar'><div class='report-controls'><a class='id-link' id='frame-back' href='")
                .append(esc(r.reportFile.getName())).append("'>Back to the report</a>")
                .append("<button type='button' class='id-link' id='frame-previous'>Previous frame</button>")
                .append("<label>Frame <select id='frame-select' title='The frames with events'></select></label>")
                .append("<button type='button' class='id-link' id='frame-next'>Next frame</button>")
                .append("<label class='report-speed-control'>Size <select id='frame-zoom' title='Clicking the picture switches ")
                .append("between fit and 100 %'><option value='0'>Fit</option><option value='1'>100 %</option>")
                .append("<option value='2'>200 %</option><option value='4'>400 %</option></select></label>");
        outlinesControl();
        h.append("<a class='id-link' id='frame-picture' target='_blank'>Picture file</a>")
                .append("<a class='id-link' id='frame-original' target='_blank'>Original frame</a>")
                .append(SharedReportPage.APPEARANCE_CONTROLS).append("</div><div class='report-nav' id='frame-events'></div></div>\n")
                .append("<div class='frame-stage' id='frame-stage'><div class='marked' id='frame-holder'><img id='frame-image' alt=''>")
                .append("<svg class='detected-pixels' id='frame-pixels' aria-hidden='true'></svg>")
                .append("<svg class='marks' id='frame-marks' aria-hidden='true'></svg></div></div>\n")
                .append("<noscript><p>This page needs JavaScript. The pictures are in the report's <code>frames</code> folder.</p></noscript>\n")
                .append("<script type='application/json' id='frame-data'>").append(GSON.toJson(frames).replace("</", "<\\/"))
                .append("</script>\n");
        foot();
    }

    private static String framePageLink(int frame, TransientEventView event) {
        return FRAME_PAGE + "#frame=" + frame + "&amp;event=" + event.id;
    }

    // ---- Parts ----

    /** Opens a table in a box of its own that scrolls, with its headings staying in view. */
    private void table(String... headings) {
        h.append("<div class='scroll-box compact-table-box'><table><thead><tr>");
        for (String heading : headings) h.append("<th>").append(esc(heading)).append("</th>");
        h.append("</tr></thead><tbody>");
    }

    /** One row; texts are HTML. */
    private void cells(Object... cells) {
        h.append("<tr>");
        for (Object cell : cells) h.append("<td>").append(cell).append("</td>");
        h.append("</tr>");
    }

    private void row(String name, String value) {
        cells(esc(name), "<div class='wrap'>" + esc(value) + "</div>");
    }

    private void endTable() {
        h.append("</tbody></table></div>");
    }

    /** Opens a folded part of the page; links to anything inside it unfold it. */
    private void group(String anchor, String title, String note) {
        h.append("<details class='report-group' id='").append(anchor).append("'><summary>").append(esc(title))
                .append("<span class='summary-note'>").append(esc(note)).append("</span></summary><div class='panel'>");
    }

    private void endGroup() {
        h.append("</div></details>\n");
    }

    private String originalLink(TransientFrameInfo info, String text) {
        return "<a href='" + esc(hrefFor(r.outputFolder, info.file)) + "' target='_blank'>" + esc(text) + "</a>";
    }

    /** An event's name beside its outline. */
    private static void label(StringBuilder out, EventOutline outline, double margin, double size, String text) {
        double[] at = outline.label(margin);
        out.append(String.format(Locale.ROOT, "<text x='%.1f' y='%.1f' font-size='%.1f'>%s</text>", at[0],
                Math.max(size, at[1]), size, text));
    }

    /** The style of an event's outlines and card. */
    private static String style(TransientEventView v) {
        return v.poor ? "poor" : Kind.of(v.event.kind).css;
    }

    private static String kindName(TransientEventView v) {
        return switch (v.event.kind) {
            case STREAK -> "Single-frame streak";
            case STREAK_TRACK -> "Multi-frame track";
            case DOTTED_TRAIL -> "Dotted trail";
            case POINT_FLASH -> "Point flash";
        };
    }

    /** The report's name for an event kind as Auto-Tune's tables hold it. */
    private static String kindTitle(String kind) {
        return Kind.of(CameraEventKind.valueOf(kind)).title;
    }

    private static String typeName(String injectionType) {
        return esc(capital(injectionType.replace('_', ' ')));
    }

    private boolean enabled(Kind kind) {
        return switch (kind) {
            case STREAK -> r.settings.streaksEnabled;
            case TRACK -> r.settings.streakTracksEnabled;
            case TRAIL -> r.settings.dottedTrailsEnabled;
            case FLASH -> r.settings.pointFlashesEnabled;
        };
    }

    private static String kindSetting(boolean enabled, double sigma) {
        return (enabled ? "on" : "off") + "; threshold " + number(sigma, 1) + " sigma";
    }

    private static boolean inFrame(TransientEventView v, int frame) {
        for (int index : v.event.frameIndices) if (index == frame) return true;
        return false;
    }

    private TransientFrameInfo frame(int index) {
        return index >= 0 && index < inv.frames.size() ? inv.frames.get(index) : null;
    }

    /** A frame's time to read: with a space between date and time, and UTC spelled out. */
    private String time(TransientFrameInfo info) {
        return info == null ? "" : info.timeText(r.clockOffsetSeconds).replace('T', ' ').replaceFirst("Z$", " UTC");
    }

    private String poorFramesText() {
        int poor = TransientReportWriter.countPoorFrames(r);
        int patches = 0;
        for (FrameCondition c : r.screening.conditions()) {
            if (c.has(ConditionFlag.CLOUD_PATCH) && !TransientConditions.isPoor(c)) patches++;
        }
        return String.format(Locale.ROOT, "%d of %d frames (%.1f %%) carry a screening flag for poor conditions.", poor,
                inv.frames.size(), inv.frames.isEmpty() ? 0.0 : 100.0 * poor / inv.frames.size())
                + (patches == 0 ? "" : String.format(Locale.ROOT, " %d other %s a cloud patch over part of the sky; only"
                + " events crossing it count as poor.", patches, patches == 1 ? "frame has" : "frames have"));
    }

    /** A frame's condition flags, with the one for too many events, which the search adds. */
    private List<ConditionFlag> flags(FrameCondition condition) {
        List<ConditionFlag> flags = new ArrayList<>();
        for (ConditionFlag flag : ConditionFlag.values()) {
            if (condition.flags.contains(flag)
                    || flag == ConditionFlag.TOO_MANY_EVENTS && r.cappedFrames.contains(condition.frameIndex)) flags.add(flag);
        }
        return flags;
    }

    private static String flagName(ConditionFlag flag) {
        return switch (flag) {
            case SKY_LEVEL_HIGH -> "Bright sky";
            case NOISE_HIGH -> "High noise";
            case STAR_COUNT_DROP -> "Few stars";
            case TOO_MANY_EVENTS -> "Too many events";
            case NULL_RATE_HIGH -> "Disturbed sky";
            case SKY_ABOVE_NIGHT -> "Brighter than the night";
            case STARS_BELOW_NIGHT -> "Fewer stars than the night";
            case CLOUD_PATCH -> "Cloud patch";
        };
    }

    private static String flagMeaning(ConditionFlag flag) {
        return switch (flag) {
            case SKY_LEVEL_HIGH -> "The sky is brighter than in the frames around it";
            case NOISE_HIGH -> "The noise is higher than in the frames around it";
            case STAR_COUNT_DROP -> "Fewer stars were found than in the frames around it";
            case TOO_MANY_EVENTS -> "More events than the limit for a frame; none of them is reported";
            case NULL_RATE_HIGH -> "Repeated false alarms within five minutes, as under a cloud bank";
            case SKY_ABOVE_NIGHT -> "The sky is brighter than in the clear part of the night, as in twilight or haze";
            case STARS_BELOW_NIGHT -> "Fewer stars than in the clear part of the night, as in twilight or haze";
            case CLOUD_PATCH -> "Part of the sky changed brightness against the rest of the frame, as under a passing"
                    + " cloud; only events crossing that part count as poor conditions, the frame itself stays clean";
        };
    }

    private static String capital(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** A text as a sentence: a capital first and a full stop last. */
    private static String sentence(String text) {
        return text.isEmpty() ? text : capital(text) + (text.endsWith(".") ? "" : ".");
    }

    private static String number(double value, int decimals) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%." + decimals + "f", value) : "–";
    }

    private static double rounded(double value) {
        return Math.round(value * 100) / 100.0;
    }

    /** Escapes text for HTML. */
    static String esc(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** A link to a file, relative to the report folder when possible. */
    private static String hrefFor(File outputDir, File target) {
        try {
            Path base = outputDir.toPath().toAbsolutePath().normalize();
            Path file = target.toPath().toAbsolutePath().normalize();
            String rel = base.relativize(file).toString().replace('\\', '/');
            return new java.net.URI(null, null, rel, null).toASCIIString();
        } catch (RuntimeException | java.net.URISyntaxException failure) {
            return target.toURI().toString();
        }
    }
}
