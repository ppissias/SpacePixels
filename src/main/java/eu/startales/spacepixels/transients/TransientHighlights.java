/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.TrailEvidence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/** Chooses representative pictures and groups probable fragments for display only. */
final class TransientHighlights {
    /** One gallery card, with links to the unchanged chronological detections. */
    record Highlight(String title, String reason, List<TransientEventView> events) {
        /** The strongest visible piece in this group. */
        TransientEventView cover() {
            return events.getFirst();
        }
    }

    /** Static report decisions only. */
    private TransientHighlights() { }

    /** Prefers a visible span to a point or the empty midpoint of a path. */
    static CameraEvent picture(CameraEvent event) {
        return event.observations.stream().max(Comparator.comparingDouble(TransientHighlights::strength))
                .orElse(event);
    }

    /** A local comparison for ordering pictures, without assuming independent pixel noise. */
    private static double strength(CameraEvent part) {
        if (part.kind == CameraEventKind.POINT_FLASH) return 0;
        double contrast = part.evidence == null || part.evidence.contrast() == null ? 0 : part.evidence.contrast();
        return (clear(part) ? 100 : flashes(part) ? 50 : 0) + Math.min(6, Math.max(0, contrast))
                + 2 * Math.log1p(part.length) + Math.log1p(part.peakSnr);
    }

    /** Requires a clear narrow line that fades in the available adjacent exposures. */
    private static boolean supported(CameraEvent part) {
        TrailEvidence e = part.evidence;
        if (e == null || !clearOfForeground(part.length, e)) return false;
        // A long continuous line may cross stars, even when the extractor split it into dots.
        if (e.recurringPeaks() && part.length <= 40) return false;
        if (e.previous() == null && e.next() == null) return false;
        return e.contrast() != null && e.contrast() > 2
                && (e.previous() == null || e.previous() < 1) && (e.next() == null || e.next() < 1);
    }

    /**
     * Beside the foreground only a strong line counts that is gone in both adjacent exposures without a trace. A leaf
     * that moved leaves its place darker than the sky around it.
     */
    static boolean clearOfForeground(double length, TrailEvidence e) {
        if (!e.nearForeground()) return true;
        return length >= 25 && e.contrast() != null && e.contrast() > 3 && blank(e.previous()) && blank(e.next());
    }

    /** Neither the line nor a dark trace of it was measured. */
    private static boolean blank(Double contrast) {
        return contrast != null && contrast > -2 && contrast < 1;
    }

    /** A short blend can join a pass but needs evidence beyond its core to stand on its own. */
    static boolean clear(CameraEvent part) {
        if (!supported(part)) return false;
        return clearSpan(part.length, part.evidence);
    }

    /** Short cores require continuation and a quiet background. A dark edge can turn bright in wind. */
    static boolean clearSpan(double length, TrailEvidence e) {
        return length >= 25 || (e.extensionContrast() != null && e.extensionContrast() > 2
                && (e.previous() == null || e.previous() > -2) && (e.next() == null || e.next() > -2));
    }

    /** Intermittent lights can leave very little signal between successive flashes. */
    private static boolean flashes(CameraEvent part) {
        return part.evidence != null && !part.evidence.recurringPeaks() && !part.evidence.nearForeground()
                && part.dottedSpacingPx > 0 && part.sourceCount >= 4
                && part.length >= 30 && part.peakSnr >= 10;
    }

    /** Describes the evidence for a span without identifying the object. */
    static String description(CameraEvent part) {
        TrailEvidence e = part.evidence;
        if (e == null) return "";
        if (clear(part)) return "A narrow bright line fades in adjacent frames.";
        if (e.recurringPeaks()) return "Several bright peaks recur in a neighbouring frame. Possible stars.";
        if (e.nearForeground()) return "Close to a foreground mask or a persistent edge.";
        if (supported(part)) return "Short bright feature. Check for stars or moving foreground.";
        if (flashes(part)) return "Spaced lights along a path. Possible blinking aircraft.";
        return "Weak or uncertain contrast along the path. Check for clouds, gaps or stars.";
    }

    /** Groups spans in common exposures. The original measurements remain separate. */
    static List<Highlight> select(List<TransientEventView> views) {
        LinkedHashSet<TransientEventView> candidates = new LinkedHashSet<>();
        for (TransientEventView v : views) {
            if (supported(v.picture) || flashes(v.picture)) candidates.add(v);
        }
        List<Highlight> cards = new ArrayList<>();
        // Start from linked paths. Only same-frame extensions can join a path, never a chain across nights.
        List<TransientEventView> seeds = new ArrayList<>(candidates);
        seeds.sort(Comparator.comparingInt((TransientEventView v) -> v.event.frameIndices.length).reversed());
        for (TransientEventView seed : seeds) {
            if (!clear(seed.picture) && !flashes(seed.picture)) continue;
            if (!candidates.remove(seed)) continue;
            List<TransientEventView> group = new ArrayList<>();
            group.add(seed);
            if (!seed.event.observations.isEmpty()) {
                for (var it = candidates.iterator(); it.hasNext();) {
                    TransientEventView v = it.next();
                    if (!aligned(seed, v.event)) continue;
                    group.add(v);
                    it.remove();
                }
            }
            group.sort(Comparator.comparingDouble((TransientEventView v) -> strength(v.picture)).reversed());
            boolean beads = group.stream().anyMatch(v -> flashes(v.picture));
            boolean multiple = group.size() > 1;
            String title = beads || multiple ? "Possible aircraft" : seed.event.frameIndices.length > 1
                    ? "Moving trail" : "Single-frame trail";
            String reason = multiple ? "Separate pieces line up with a moving trail in the same exposures."
                    : beads ? "Repeated lights along the trail." : description(seed.picture);
            cards.add(new Highlight(title, reason, List.copyOf(group)));
        }
        cards.sort(Comparator.comparingDouble((Highlight h) -> strength(h.cover().picture)).reversed());
        return cards;
    }

    /** For two linked paths require independent evidence of alignment in every shared exposure. */
    private static boolean aligned(TransientEventView seed, CameraEvent other) {
        if (other.frameIndices.length == 1) {
            CameraEvent anchor = seed.inFrame(other.firstFrameIndex);
            return anchor != seed.event && extension(anchor, other);
        }
        if (other.observations.isEmpty() || !java.util.Arrays.equals(seed.event.frameIndices, other.frameIndices)) {
            return false;
        }
        for (CameraEvent part : other.observations) {
            CameraEvent anchor = seed.inFrame(part.firstFrameIndex);
            if (anchor == seed.event || !(extension(anchor, part) || extension(part, anchor))) return false;
        }
        return true;
    }

    /** Only nearby, non-overlapping ends aligned along the same narrow corridor can be pieces of one pass. */
    static boolean extension(CameraEvent anchor, CameraEvent piece) {
        if (anchor.firstFrameIndex != piece.firstFrameIndex || anchor.length < 30 || piece.length < 1) return false;
        if (Math.abs(CameraEvent.normalizeAngle(anchor.angleRadians - piece.angleRadians)) > Math.toRadians(5)) return false;
        double dx = (anchor.x2 - anchor.x1) / anchor.length, dy = (anchor.y2 - anchor.y1) / anchor.length;
        double x1 = piece.x1 - anchor.x1, y1 = piece.y1 - anchor.y1;
        double x2 = piece.x2 - anchor.x1, y2 = piece.y2 - anchor.y1;
        double a = x1 * dx + y1 * dy, b = x2 * dx + y2 * dy;
        double gap = Math.max(-Math.max(a, b), Math.min(a, b) - anchor.length);
        if (gap < -3 || gap > 240) return false;
        // A small angular uncertainty grows with the extrapolation. Keep the tolerance tight
        // close to the observed section and cap it even at the far end of a long piece.
        return inCorridor(a, x1 * dy - y1 * dx, anchor.length)
                && inCorridor(b, x2 * dy - y2 * dx, anchor.length);
    }

    /** Allows six pixels at an observed end and about one degree beyond it, up to 12 pixels. */
    private static boolean inCorridor(double along, double across, double length) {
        double distance = Math.max(0, Math.max(-along, along - length));
        return Math.abs(across) <= Math.min(12, 6 + 0.02 * distance);
    }
}
