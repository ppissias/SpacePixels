/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One event of a run with its number and the pictures the report shows of it, for the page and the JSON. */
final class TransientEventView {
    final int number;
    /** The event's name in the report, for example E12. */
    final String id;
    final CameraEvent event;
    /** The frame it starts in, which gives its time. */
    final int primaryFrame;
    /** Observation selected for the cut-outs and its frame index. */
    final CameraEvent picture;
    final int pictureFrame;
    /** True when the event touches a frame flagged in poor conditions. */
    final boolean poor;
    /** The signs of known kinds of events that this one shows. */
    final List<String> matches;
    /** The cut-out pictures' place in the frame as {x, y, width, height}, or null without pictures. */
    int[] cutout;
    int[] colour;
    String beforeImage;
    String eventImage;
    String afterImage;
    String frameView;
    String frameThumb;

    private TransientEventView(int number, CameraEvent event, boolean poor) {
        this.number = number;
        this.id = "E" + number;
        this.event = event;
        this.primaryFrame = event.firstFrameIndex;
        this.picture = TransientHighlights.picture(event);
        this.pictureFrame = picture == event ? event.frameIndices[(event.frameIndices.length - 1) / 2]
                : picture.firstFrameIndex;
        this.poor = poor;
        this.matches = matchesFor(event, picture);
    }

    /** The events of a run, numbered from E1 in their order. */
    static List<TransientEventView> of(TransientRunResult result) {
        List<TransientEventView> views = new ArrayList<>();
        for (CameraEvent event : result.events) {
            views.add(new TransientEventView(views.size() + 1, event, result.isPoorConditionEvent(event)));
        }
        return views;
    }

    /** Returns the observed piece in a frame, or the overall geometry for events without pieces. */
    CameraEvent inFrame(int index) {
        for (CameraEvent part : event.observations) if (part.firstFrameIndex == index) return part;
        return event;
    }

    /** The event's place in the report page. */
    String anchor() {
        return id.toLowerCase(Locale.ROOT);
    }

    /** The report's name for an event's kind. */
    static String categoryLabel(CameraEvent e) {
        String caution = caution(TransientHighlights.picture(e));
        if (caution != null) return caution;
        return switch (e.kind) {
            case STREAK -> "Single-frame streak (meteor candidate)";
            case STREAK_TRACK -> "Multi-frame track (satellite candidate)";
            case DOTTED_TRAIL -> "Dotted trail (possible aircraft)";
            case POINT_FLASH -> "Point flash";
        };
    }

    /** The short category key used in JSON. */
    static String categoryKey(CameraEvent e) {
        return switch (e.kind) {
            case STREAK -> "single-frame-streak";
            case STREAK_TRACK -> "multi-frame-track";
            case DOTTED_TRAIL -> "aircraft-trail";
            case POINT_FLASH -> "point-flash";
        };
    }

    /** The review evidence can make a shape-based object name misleading. */
    private static String caution(CameraEvent part) {
        if (part.evidence == null || TransientHighlights.clear(part)) return null;
        if (part.evidence.nearForeground()) return "Possible foreground edge";
        if (part.evidence.recurringPeaks() && part.length <= 40) return "Possible recurring stars";
        return null;
    }

    /** Whether the pictures suggest stars or the edge of the foreground instead of an object. */
    boolean doubtful() {
        return caution(picture) != null;
    }

    /** The sign descriptions an event matches. */
    private static List<String> matchesFor(CameraEvent e, CameraEvent picture) {
        String caution = caution(picture);
        if (caution != null) return List.of(caution);
        List<String> out = new ArrayList<>();
        switch (e.kind) {
            case STREAK -> out.add("meteor candidate (single-frame streak)");
            case STREAK_TRACK -> out.add("satellite candidate (multi-frame track)");
            case DOTTED_TRAIL -> out.add(e.frameIndices.length > 1
                    ? "possible aircraft (dotted or beaded trail across consecutive frames)"
                    : "possible aircraft (dotted or beaded trail)");
            case POINT_FLASH -> {
                if (e.reason != null && e.reason.contains("sharper than local star")) {
                    out.add("cosmic ray or hot pixel (sharper than the local star)");
                } else {
                    out.add("point flash (star-shaped light absent from neighbouring frames)");
                }
            }
        }
        return out;
    }

    /** True for an event of this kind outside poor conditions, or, with {@code poor}, touching them. */
    boolean is(CameraEventKind kind, boolean poor) {
        return event.kind == kind && this.poor == poor;
    }
}
