/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.ConditionFlag;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;

import java.util.EnumSet;
import java.util.Set;

/**
 * Poor-condition classification shared by the Auto-Tune sampling and the report. A frame is in poor
 * conditions when screening flagged high sky level, high noise or a star-count drop;
 * {@link ConditionFlag#TOO_MANY_EVENTS} is a detection cap and is tracked separately.
 */
final class TransientConditions {
    static final Set<ConditionFlag> POOR_FLAGS = EnumSet.of(ConditionFlag.SKY_LEVEL_HIGH,
            ConditionFlag.NOISE_HIGH, ConditionFlag.STAR_COUNT_DROP, ConditionFlag.NULL_RATE_HIGH,
            ConditionFlag.SKY_ABOVE_NIGHT, ConditionFlag.STARS_BELOW_NIGHT);
    static final double NIGHT_SKY_FACTOR = 1.25;
    static final double NIGHT_STAR_FACTOR = 0.60;
    static final long NULL_WINDOW_MILLIS = 150_000L;
    static final double PLACE_MARGIN_PX = 10.0;
    static final double PLACE_MIN_OVERLAP = 0.25;
    static final int NULL_WINDOW_EVENTS = 3;

    private TransientConditions() {
    }

    /** Returns whether a frame condition carries any screening poor-condition flag. */
    static boolean isPoor(FrameCondition condition) {
        if (condition == null) return false;
        for (ConditionFlag flag : condition.flags) if (POOR_FLAGS.contains(flag)) return true;
        return false;
    }

    /** Returns whether a frame carries any screening poor-condition flag. */
    static boolean isPoor(CameraScreeningResult screening, int frameIndex) {
        return screening != null && isPoor(screening.conditionFor(frameIndex));
    }

    /** Returns whether an event touches any frame in poor conditions. */
    static boolean isPoorEvent(CameraScreeningResult screening, CameraEvent event) {
        if (screening == null || event == null) return false;
        for (int fi : event.frameIndices) if (isPoor(screening, fi)) return true;
        return false;
    }

    /** Returns the median sky and star count of frames without poor-condition flags: {sky, stars}. */
    static double[] cleanMedians(CameraScreeningResult screening) {
        java.util.List<Double> skies = new java.util.ArrayList<>();
        java.util.List<Double> stars = new java.util.ArrayList<>();
        if (screening != null) {
            for (FrameCondition c : screening.conditions()) {
                if (isPoor(c)) continue;
                skies.add(c.skyMedian);
                stars.add((double) c.starCount);
            }
        }
        if (skies.isEmpty()) return new double[]{Double.MAX_VALUE, 0.0};
        java.util.Collections.sort(skies);
        java.util.Collections.sort(stars);
        double sky = skies.size() % 2 == 1 ? skies.get(skies.size() / 2)
                : 0.5 * (skies.get(skies.size() / 2 - 1) + skies.get(skies.size() / 2));
        double star = stars.size() % 2 == 1 ? stars.get(stars.size() / 2)
                : 0.5 * (stars.get(stars.size() / 2 - 1) + stars.get(stars.size() / 2));
        return new double[]{sky, star};
    }

    /** Returns a copy of the screening result with night-baseline sky/star flags added. */
    static CameraScreeningResult withNightFlags(CameraScreeningResult screening) {
        if (screening == null) return null;
        // Two-pass: first medians from frames without screening flags, then flag far departures.
        double[] ref = cleanMedians(screening);
        java.util.List<FrameCondition> out = new java.util.ArrayList<>();
        for (FrameCondition c : screening.conditions()) {
            EnumSet<ConditionFlag> flags = c.flags.isEmpty() ? EnumSet.noneOf(ConditionFlag.class)
                    : EnumSet.copyOf(c.flags);
            if (c.skyMedian > NIGHT_SKY_FACTOR * ref[0]) flags.add(ConditionFlag.SKY_ABOVE_NIGHT);
            if (ref[1] > 0 && c.starCount < NIGHT_STAR_FACTOR * ref[1]) flags.add(ConditionFlag.STARS_BELOW_NIGHT);
            out.add(new FrameCondition(c.frameIndex, c.timestampMillis, c.skyMedian, c.skyNoise, c.starCount, flags));
        }
        return new CameraScreeningResult(out, screening.segments(), screening.screeningMillis);
    }

    /**
     * Returns a copy of the screening result with NULL_RATE_HIGH flags on frames whose centred five-minute
     * window has at least three active null-event hits.
     */
    static CameraScreeningResult withNullFlags(CameraScreeningResult screening,
                                               java.util.List<TransientFrameInfo> frames,
                                               java.util.List<CameraEvent> nullEvents) {
        if (screening == null || frames == null) return screening;
        int[] places = nullPlaceCounts(frames, nullEvents);
        return withNullFlags(screening, frames, nullEvents, places);
    }

    /** Builds the screening result with NULL_RATE_HIGH from precomputed distinct-place counts per frame. */
    static CameraScreeningResult withNullFlags(CameraScreeningResult screening,
                                               java.util.List<TransientFrameInfo> frames,
                                               java.util.List<CameraEvent> nullEvents, int[] places) {
        if (screening == null || frames == null) return screening;
        int n = frames.size();
        boolean[] flagFrame = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (places[i] < NULL_WINDOW_EVENTS) continue;
            long ti = frames.get(i).timestampMillis;
            for (int j = 0; j < n; j++) {
                if (Math.abs(frames.get(j).timestampMillis - ti) <= NULL_WINDOW_MILLIS) flagFrame[j] = true;
            }
        }
        java.util.List<FrameCondition> out = new java.util.ArrayList<>();
        for (FrameCondition c : screening.conditions()) {
            EnumSet<ConditionFlag> flags = c.flags.isEmpty() ? EnumSet.noneOf(ConditionFlag.class)
                    : EnumSet.copyOf(c.flags);
            if (c.frameIndex >= 0 && c.frameIndex < n && flagFrame[c.frameIndex]) {
                flags.add(ConditionFlag.NULL_RATE_HIGH);
            }
            out.add(new FrameCondition(c.frameIndex, c.timestampMillis, c.skyMedian, c.skyNoise, c.starCount, flags));
        }
        return new CameraScreeningResult(out, screening.segments(), screening.screeningMillis);
    }

    /**
     * Counts distinct places of non-point null events in the centred five-minute window around
     * every frame. Events whose lines lie within 10 px and overlap by at least 25 % along the line
     * are one place (a fixed foreground light change repeats in one place; weather moves).
     */
    static int[] nullPlaceCounts(java.util.List<TransientFrameInfo> frames,
                                 java.util.List<CameraEvent> nullEvents) {
        int n = frames == null ? 0 : frames.size();
        int[] out = new int[n];
        java.util.List<CameraEvent> events = new java.util.ArrayList<>();
        long[] times = new long[n];
        for (int i = 0; i < n; i++) times[i] = frames.get(i).timestampMillis;
        if (nullEvents != null) {
            for (CameraEvent e : nullEvents) {
                if (e.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.POINT_FLASH) continue;
                events.add(e);
            }
        }
        int m = events.size();
        if (m == 0) return out;
        long[] et = new long[m];
        for (int j = 0; j < m; j++) {
            int[] ef = events.get(j).frameIndices;
            int mid = ef.length > 0 ? ef[ef.length / 2] : -1;
            et[j] = mid >= 0 && mid < n ? times[mid] : Long.MIN_VALUE / 2;
        }
        for (int i = 0; i < n; i++) {
            long ti = times[i];
            int[] idx = new int[m];
            int k = 0;
            for (int j = 0; j < m; j++) if (Math.abs(et[j] - ti) <= NULL_WINDOW_MILLIS) idx[k++] = j;
            if (k < NULL_WINDOW_EVENTS) { out[i] = k; continue; }
            int[] parent = new int[k];
            for (int a = 0; a < k; a++) parent[a] = a;
            for (int a = 0; a < k; a++) {
                for (int b = a + 1; b < k; b++) {
                    if (linesNear(events.get(idx[a]), events.get(idx[b]), PLACE_MARGIN_PX, PLACE_MIN_OVERLAP)) {
                        int ra = find(parent, a), rb = find(parent, b);
                        if (ra != rb) parent[ra] = rb;
                    }
                }
            }
            int groups = 0;
            for (int a = 0; a < k; a++) if (find(parent, a) == a) groups++;
            out[i] = Math.min(k, groups);
        }
        return out;
    }

    private static int find(int[] parent, int a) {
        while (parent[a] != a) { parent[a] = parent[parent[a]]; a = parent[a]; }
        return a;
    }

    /** Returns whether two event lines lie within the margin and overlap along the line in either direction. */
    static boolean linesNear(CameraEvent a, CameraEvent b, double margin, double minOverlap) {
        if (a.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.POINT_FLASH
                || b.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.POINT_FLASH) return false;
        return oneWayNear(a, b, margin, minOverlap) || oneWayNear(b, a, margin, minOverlap);
    }

    private static boolean oneWayNear(CameraEvent a, CameraEvent b, double margin, double minOverlap) {
        double dx = b.x2 - b.x1, dy = b.y2 - b.y1, len = Math.hypot(dx, dy);
        if (len < 1e-6) return false;
        double ux = dx / len, uy = dy / len;
        double nx = a.x - b.x1, ny = a.y - b.y1;
        double perp = Math.abs(-nx * uy + ny * ux);
        if (perp > margin) return false;
        double a1 = (a.x1 - b.x1) * ux + (a.y1 - b.y1) * uy;
        double a2 = (a.x2 - b.x1) * ux + (a.y2 - b.y1) * uy;
        double lo = Math.min(a1, a2), hi = Math.max(a1, a2);
        double overlap = Math.max(0, Math.min(hi, len) - Math.max(lo, 0));
        return overlap / Math.max(1.0, hi - lo) >= minOverlap;
    }

}
