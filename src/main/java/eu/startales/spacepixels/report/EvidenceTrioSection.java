/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.report;

import eu.startales.spacepixels.evidence.ArrayFrames;
import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.MotionStacks;
import io.github.ppissias.jtransient.model.DetectedObject;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The evidence picture of a moving object's card ({@link MotionStacks#trio}): the kept frames over its path stacked on
 * the stars, along its motion, and along its motion with the static sky subtracted, side by side, the object between
 * two ticks. A sample of {@value #MAX_FRAMES} frames spread over the path is used, as in an evidence pack.
 */
final class EvidenceTrioSection {
    /** Most frames stacked, spread evenly over the path. */
    static final int MAX_FRAMES = 40;
    /** Fewest frames on a path for the picture. */
    static final int MIN_FRAMES = 3;
    /** Star width when the session's was not measured, pixels. */
    static final double DEFAULT_STAR_WIDTH = 3;

    private EvidenceTrioSection() { }

    /** One place on a path: the frame (0-based index of the report's frames), its position and its mid-exposure time. */
    record PathPoint(int frameIndex, double x, double y, long millis) { }

    /** A frame's mid-exposure time, or its index (as milliseconds) when the frame has no time. */
    static long frameTime(DetectionReportContext c, int index) {
        var file = c.fitsFiles != null && index < c.fitsFiles.length ? c.fitsFiles[index] : null;
        long start = file == null ? 0 : file.getObservationTimestamp();
        return start > 0 ? start + Math.max(0, file.getExposureDurationMillis()) / 2 : index;
    }

    /**
     * A track's path through every kept frame from its first detection to its last: the detections themselves, and
     * between them positions interpolated in time.
     */
    static List<PathPoint> trackPath(DetectionReportContext c, List<DetectedObject> points) {
        return trackPath(points, c.data.rejectedFrames, f -> frameTime(c, f));
    }

    /** {@link #trackPath(DetectionReportContext, List)} with the rejected frames and the frame times given. */
    static List<PathPoint> trackPath(List<DetectedObject> points, java.util.Collection<Integer> rejected,
                                     java.util.function.IntToLongFunction time) {
        Map<Integer, DetectedObject> byFrame = new TreeMap<>();
        for (DetectedObject p : points) byFrame.putIfAbsent(p.sourceFrameIndex, p);
        List<DetectedObject> detections = new ArrayList<>(byFrame.values());
        List<PathPoint> path = new ArrayList<>();
        if (detections.size() < 2) return path;
        int k = 0;
        int first = detections.getFirst().sourceFrameIndex, last = detections.getLast().sourceFrameIndex;
        for (int f = first; f <= last; f++) {
            if (rejected.contains(f)) continue;
            while (k + 1 < detections.size() - 1 && detections.get(k + 1).sourceFrameIndex <= f) k++;
            DetectedObject a = detections.get(k), b = detections.get(k + 1);
            long ta = time.applyAsLong(a.sourceFrameIndex), tb = time.applyAsLong(b.sourceFrameIndex), t = time.applyAsLong(f);
            double u = tb == ta ? 0 : (t - ta) / (double) (tb - ta);
            path.add(new PathPoint(f, a.x + u * (b.x - a.x), a.y + u * (b.y - a.y), t));
        }
        return path;
    }

    /** Up to {@code max} points spread evenly from the first to the last. */
    static List<PathPoint> spread(List<PathPoint> path, int max) {
        if (path.size() <= max) return path;
        List<PathPoint> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(path.get((int) Math.round(i * (path.size() - 1) / (double) (max - 1))));
        return out;
    }

    /** The session's star width in pixels. */
    static double starWidth(DetectionReportContext c) {
        var telemetry = c.pipelineTelemetry;
        double w = telemetry == null || telemetry.starWidth == null ? Double.NaN : telemetry.starWidth.fwhmPixels;
        return Double.isFinite(w) && w > 0 ? w : DEFAULT_STAR_WIDTH;
    }

    /**
     * Writes the picture as {@code link} and its block on the card; nothing when the path has fewer than
     * {@value #MIN_FRAMES} kept frames.
     */
    static void write(PrintWriter out, DetectionReportContext c, String link, List<PathPoint> path) throws IOException {
        List<PathPoint> used = spread(path.stream().filter(p -> !c.data.rejectedFrames.contains(p.frameIndex()))
                .sorted(Comparator.comparingInt(PathPoint::frameIndex)).toList(), MAX_FRAMES);
        if (used.size() < MIN_FRAMES) return;
        List<Integer> indices = used.stream().map(PathPoint::frameIndex).toList();
        List<MotionStacks.Point> points = used.stream().map(p -> new MotionStacks.Point(p.x(), p.y(), p.millis())).toList();
        double width = starWidth(c);
        MotionStacks.Trio trio;
        try {
            trio = MotionStacks.trio(new ArrayFrames(c.rawFrames, indices), points, width);
        } catch (IOException | RuntimeException failure) {
            throw failure;
        } catch (Exception other) {
            throw new IOException(other);
        }
        int total = (int) path.stream().filter(p -> !c.data.rejectedFrames.contains(p.frameIndex())).count();
        String frames = used.size() == total ? total + " frames" : used.size() + " of " + total + " frames";
        var night = new EvidencePictures.Night("", "", frames, null, null, trio, Double.NaN, null, null);
        TrackVisualizationRenderer.saveLosslessPng(EvidencePictures.trio(night, 2, true), c.file(link));
        StringBuilder caption = new StringBuilder("The same ").append(frames)
                .append(" stacked on the stars, along the motion, and along the motion with the static sky (each pixel's median) subtracted");
        if (trio.clean() == null) caption.append("; the third is not shown: ").append(trio.cleanOmitted());
        if (trio.snr() != null) caption.append(String.format(Locale.ROOT, ". Signal-to-noise along the motion: %.1f", trio.snr()));
        caption.append(". Highest and lowest value of each pixel left out.");
        out.println("<div style='margin: 8px 0 16px;'><strong style='color: var(--sp-text);'>Evidence:</strong><br/>"
                + "<a href='" + link + "' target='_blank'><img loading='lazy' decoding='async' src='" + link
                + "' alt='Stacked on the stars, along the motion, and with the stars removed' style='max-width: 100%;'/></a>"
                + "<p class='compact-note'>" + DetectionReportAstrometry.escapeHtml(caption.toString()) + "</p></div>");
    }
}
