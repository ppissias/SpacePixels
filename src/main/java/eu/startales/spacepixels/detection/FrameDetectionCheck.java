package eu.startales.spacepixels.detection;

import io.github.ppissias.jtransient.model.AnomalyDetection;
import io.github.ppissias.jtransient.engine.PipelineResult;
import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Track;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * After detection: the kept frames that produced far more single-frame detections (single-frame streaks and
 * anomalies) than the session's other frames. A glow, haze or banding of one frame breaks into many such detections;
 * the user decides on a board whether to exclude the frame and run again. Detections that lie on one straight line,
 * such as the pieces of a satellite or aircraft trail, count as one event, so a trail alone does not flag its frame;
 * detections crowded together line up only by chance and are not merged.
 * Nothing is excluded or changed here.
 *
 * <p>A frame is flagged when its events exceed the largest of {@value #MIN_LIMIT}, {@value #MEDIAN_FACTOR} times the
 * kept frames' median and the median plus {@value #SIGMA_FACTOR} robust standard deviations.</p>
 */
public final class FrameDetectionCheck {
    /** A frame needs more than this many events to be flagged. */
    public static final int MIN_LIMIT = 10;
    public static final double MEDIAN_FACTOR = 5;
    public static final double SIGMA_FACTOR = 10;
    /** Detections within this distance (pixels) of one line are one event when there are at least {@link #MIN_LINE_POINTS}. */
    public static final double LINE_TOLERANCE_PIXELS = 3;
    public static final int MIN_LINE_POINTS = 6;
    /**
     * A line counts only when at least this share of the detections within {@link #WIDE_BAND_FACTOR} times the
     * tolerance lie on it: a trail stands alone, while detections crowded by a glow line up only by chance.
     */
    public static final double MIN_LINE_ISOLATION = 0.7;
    public static final double WIDE_BAND_FACTOR = 10;
    /** Above this many detections a frame's lines are searched on sampled pairs instead of all pairs. */
    private static final int ALL_PAIRS_LIMIT = 150;
    private static final int SAMPLED_PAIRS = 20_000;
    private static final int MAX_LINES = 50;

    private FrameDetectionCheck() {
    }

    /** One straight line of detections, from one end to the other, in frame pixels. */
    public record Line(double x0, double y0, double x1, double y1, int points) { }

    /**
     * One kept frame's single-frame detections.
     *
     * @param index        the frame's sequence index (0 is the first frame; reports number it index + 1)
     * @param fileName     the frame's file name
     * @param detections   its single-frame detections
     * @param events       detections less those merged into lines, plus one per line
     * @param points       the detections' positions {x, y}
     * @param lines        the lines found among them
     * @param skyStructure the frame's uneven-sky measure from quality control, NaN when not measured
     * @param unevenSky    whether quality control flagged the frame's sky as uneven
     */
    public record Frame(int index, String fileName, int detections, int events, List<double[]> points, List<Line> lines,
                        double skyStructure, boolean unevenSky) {
        /** The frame's number as reports give it. */
        public int number() { return index + 1; }
    }

    /**
     * The check of one run.
     *
     * @param frames  every kept frame, in order
     * @param flagged the frames above the limit, most events first
     * @param median  the kept frames' median events
     * @param sigma   their robust standard deviation
     * @param limit   flagged above this; NaN when there were too few kept frames to judge
     */
    public record Result(List<Frame> frames, List<Frame> flagged, double median, double sigma, double limit) {
        /** Whether any frame was flagged. */
        public boolean any() { return !flagged.isEmpty(); }

        /** No check: too few kept frames, or no run. */
        public static Result none() { return new Result(List.of(), List.of(), Double.NaN, Double.NaN, Double.NaN); }

        /** One line for logs and notices, for example "frames 1, 63 and 64 produced 85, 107 and 61 detections (usual 2)". */
        public String summary() {
            if (flagged.isEmpty()) return "No frame produced unusually many single-frame detections.";
            List<Frame> ordered = new ArrayList<>(flagged);
            ordered.sort((a, b) -> Integer.compare(a.index, b.index));
            StringBuilder numbers = new StringBuilder();
            StringBuilder counts = new StringBuilder();
            for (int i = 0; i < ordered.size(); i++) {
                String joint = i == 0 ? "" : i == ordered.size() - 1 ? " and " : ", ";
                numbers.append(joint).append(ordered.get(i).number());
                counts.append(joint).append(ordered.get(i).events());
            }
            return (ordered.size() == 1 ? "Frame " : "Frames ") + numbers + " produced " + counts
                    + " single-frame detections, far more than the session's usual "
                    + String.format(java.util.Locale.US, "%.0f", median) + " per frame.";
        }
    }

    /** Checks a finished run. {@code fileNames} are the run's frames in order. */
    public static Result evaluate(PipelineResult result, String[] fileNames) {
        if (result == null || result.telemetry == null) return Result.none();
        PipelineTelemetry telemetry = result.telemetry;
        Map<Integer, List<double[]>> byFrame = new HashMap<>();
        if (result.tracks != null) for (Track track : result.tracks) {
            if (track == null || track.points == null || track.points.isEmpty()) continue;
            if (track.points.stream().map(point -> point.sourceFrameIndex).distinct().count() != 1) continue;
            double x = 0, y = 0;
            for (DetectedObject point : track.points) { x += point.x; y += point.y; }
            byFrame.computeIfAbsent(track.points.get(0).sourceFrameIndex, k -> new ArrayList<>())
                    .add(new double[]{x / track.points.size(), y / track.points.size()});
        }
        if (result.anomalies != null) for (AnomalyDetection anomaly : result.anomalies) {
            if (anomaly == null || anomaly.object == null) continue;
            byFrame.computeIfAbsent(anomaly.object.sourceFrameIndex, k -> new ArrayList<>())
                    .add(new double[]{anomaly.object.x, anomaly.object.y});
        }
        List<Frame> frames = new ArrayList<>();
        for (PipelineTelemetry.FrameQualityStat stat : telemetry.frameQualityStats) {
            if (stat.rejected) continue;
            List<double[]> points = byFrame.getOrDefault(stat.frameIndex, List.of());
            List<Line> lines = lines(points);
            int onLines = lines.stream().mapToInt(Line::points).sum();
            String name = stat.frameIndex >= 0 && fileNames != null && stat.frameIndex < fileNames.length
                    ? fileNames[stat.frameIndex] : stat.filename;
            frames.add(new Frame(stat.frameIndex, name, points.size(), points.size() - onLines + lines.size(),
                    List.copyOf(points), lines, stat.skyStructure, stat.unevenSky));
        }
        return judge(frames);
    }

    /** Applies the limit to the kept frames' events. */
    static Result judge(List<Frame> frames) {
        if (frames.size() < 3) return new Result(List.copyOf(frames), List.of(), Double.NaN, Double.NaN, Double.NaN);
        double[] events = frames.stream().mapToDouble(Frame::events).toArray();
        double median = median(events);
        double[] deviations = Arrays.stream(events).map(v -> Math.abs(v - median)).toArray();
        double sigma = 1.4826 * median(deviations);
        double limit = Math.max(MIN_LIMIT, Math.max(MEDIAN_FACTOR * median, median + SIGMA_FACTOR * sigma));
        List<Frame> flagged = new ArrayList<>(frames.stream().filter(frame -> frame.events() > limit).toList());
        flagged.sort((a, b) -> Integer.compare(b.events(), a.events()));
        return new Result(List.copyOf(frames), List.copyOf(flagged), median, sigma, limit);
    }

    /**
     * The straight lines of at least {@link #MIN_LINE_POINTS} detections each, found greedily: the line through two
     * detections that most others lie near, its detections removed, and again.
     */
    static List<Line> lines(List<double[]> points) {
        List<double[]> left = new ArrayList<>(points);
        List<Line> lines = new ArrayList<>();
        Random random = new Random(1);
        while (left.size() >= MIN_LINE_POINTS && lines.size() < MAX_LINES) {
            int n = left.size();
            int bestCount = 0;
            boolean[] best = null;
            boolean allPairs = n <= ALL_PAIRS_LIMIT;
            int pairs = allPairs ? n * (n - 1) / 2 : SAMPLED_PAIRS;
            int i = 0, j = 1;
            for (int p = 0; p < pairs; p++) {
                int a, b;
                if (allPairs) {
                    a = i;
                    b = j;
                    if (++j >= n) { i++; j = i + 1; }
                } else {
                    a = random.nextInt(n);
                    b = random.nextInt(n - 1);
                    if (b >= a) b++;
                }
                double[] pa = left.get(a), pb = left.get(b);
                double dx = pb[0] - pa[0], dy = pb[1] - pa[1];
                double length = Math.hypot(dx, dy);
                if (length < LINE_TOLERANCE_PIXELS * 2) continue;
                boolean[] near = new boolean[n];
                int count = 0, wide = 0;
                for (int k = 0; k < n; k++) {
                    double[] q = left.get(k);
                    double distance = Math.abs(dy * (q[0] - pa[0]) - dx * (q[1] - pa[1])) / length;
                    if (distance <= LINE_TOLERANCE_PIXELS) { near[k] = true; count++; }
                    if (distance <= WIDE_BAND_FACTOR * LINE_TOLERANCE_PIXELS) wide++;
                }
                if (count > bestCount && count >= MIN_LINE_ISOLATION * wide) { bestCount = count; best = near; }
            }
            if (bestCount < MIN_LINE_POINTS) break;
            List<double[]> on = new ArrayList<>();
            List<double[]> off = new ArrayList<>();
            for (int k = 0; k < n; k++) (best[k] ? on : off).add(left.get(k));
            lines.add(ends(on));
            left = off;
        }
        return List.copyOf(lines);
    }

    /** The two detections of a line farthest apart. */
    private static Line ends(List<double[]> on) {
        double[] a = on.get(0), b = on.get(0);
        double far = -1;
        for (double[] p : on) for (double[] q : on) {
            double d = Math.hypot(p[0] - q[0], p[1] - q[1]);
            if (d > far) { far = d; a = p; b = q; }
        }
        return new Line(a[0], a[1], b[0], b[1], on.size());
    }

    private static double median(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int n = sorted.length;
        return n == 0 ? Double.NaN : n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
    }
}
