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
import io.github.ppissias.jtransient.fixedcamera.CloudPatches;
import io.github.ppissias.jtransient.fixedcamera.ConditionFlag;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;

import java.util.EnumSet;
import java.util.Set;

/**
 * Poor-condition classification shared by the Auto-Tune sampling and the report. A frame is in poor
 * conditions when screening flagged high sky level, high noise or a star-count drop, or the night
 * and null-rate checks flagged it; {@link ConditionFlag#TOO_MANY_EVENTS} is a detection cap and is
 * tracked separately. {@link ConditionFlag#CLOUD_PATCH} leaves the frame clean: only an event whose
 * line crosses one of that frame's cloud tiles is in poor conditions.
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
    /** Steps along an event's line when checking it against cloud tiles (tiles are 1/8 of the width). */
    static final int LINE_SAMPLES = 20;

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

    /** Returns whether an event touches any frame in poor conditions or crosses a cloud patch. */
    static boolean isPoorEvent(CameraScreeningResult screening, CameraEvent event) {
        if (screening == null || event == null) return false;
        for (int fi : event.frameIndices) if (isPoor(screening, fi)) return true;
        return crossesCloudPatch(screening, event);
    }

    /**
     * Returns whether an event's line, from its start to its end, passes through a cloud tile of any
     * of its frames. A linked event is checked only where it was observed in each frame.
     */
    static boolean crossesCloudPatch(CameraScreeningResult screening, CameraEvent event) {
        if (screening == null || event == null) return false;
        if (!event.observations.isEmpty()) {
            for (CameraEvent part : event.observations) if (crossesCloudPatch(screening, part)) return true;
            return false;
        }
        for (int fi : event.frameIndices) {
            FrameCondition c = screening.conditionFor(fi);
            if (c == null || c.cloudTiles == 0L) continue;
            SegmentModel seg = screening.segmentFor(fi);
            if (seg == null) continue;
            for (int k = 0; k <= LINE_SAMPLES; k++) {
                double x = event.x1 + (event.x2 - event.x1) * k / LINE_SAMPLES;
                double y = event.y1 + (event.y2 - event.y1) * k / LINE_SAMPLES;
                if (c.isCloudTile(CloudPatches.tileIndex(x, y, seg.width, seg.height))) return true;
            }
        }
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
            out.add(c.withFlags(flags));
        }
        return new CameraScreeningResult(out, screening.segments(), screening.screeningMillis);
    }

    /**
     * Returns a copy of the screening result with NULL_RATE_HIGH flags on frames whose centred five-minute
     * window has null events in at least three places (see {@link #nullPlaceCounts}).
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
            out.add(c.withFlags(flags));
        }
        return new CameraScreeningResult(out, screening.segments(), screening.screeningMillis);
    }

    /**
     * Counts distinct places of streak and streak-track null events in the centred five-minute window
     * around every frame. Events whose lines lie within 10 px and overlap by at least 25 % along the line
     * are one place (a fixed foreground light change repeats in one place; weather moves). Point flashes
     * and dotted trails do not count: noise specks line up into faint dotted trails by chance at a steady
     * rate on a clear night, most often with sharp stars and JPEG noise, so they say nothing about clouds.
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
                if (countsAsWeather(e)) events.add(e);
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

    /** Local edges should not signal poor weather or increase thresholds over the whole sky. */
    static boolean foregroundOnly(CameraEvent event) {
        if (event.observations.isEmpty()) return event.evidence != null && event.evidence.nearForeground();
        boolean measured = false;
        for (CameraEvent part : event.observations) {
            if (part.evidence == null) continue;
            if (!part.evidence.nearForeground()) return false;
            measured = true;
        }
        return measured;
    }

    /** Only streaks or tracks away from persistent edges can indicate disturbed sky. */
    static boolean countsAsWeather(CameraEvent e) {
        return (e.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.STREAK
                || e.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.STREAK_TRACK)
                && !foregroundOnly(e);
    }

    private static int find(int[] parent, int a) {
        while (parent[a] != a) { parent[a] = parent[parent[a]]; a = parent[a]; }
        return a;
    }

    /** One persistent place where null events repeat during the night. */
    static final class PersistentPlace {
        /** Bounding box including a 20 px margin, clipped to the frame: {x, y, width, height}. */
        final int[] rect;
        /** Average event centre x. */
        final double x;
        /** Average event centre y. */
        final double y;
        /** Number of null events in the place. */
        final int events;
        /** Time span in minutes between first and last event. */
        final double spanMinutes;
        /** Number of separate 5-minute bins occupied. */
        final int bins;
        PersistentPlace(int[] rect, double x, double y, int events, double spanMinutes, int bins) {
            this.rect = rect; this.x = x; this.y = y; this.events = events;
            this.spanMinutes = spanMinutes; this.bins = bins;
        }
        String description() {
            return String.format(java.util.Locale.ROOT,
                    "(%.0f,%.0f) events=%d span=%.1f min bins=%d rect=%d,%d,%d,%d",
                    x, y, events, spanMinutes, bins, rect[0], rect[1], rect[2], rect[3]);
        }
    }

    /** The share of the frame that was searched, from 0 to 1: outside the masks, on average over the night's frames. */
    static double searchedShare(CameraScreeningResult screening) {
        double open = 0, frames = 0;
        for (io.github.ppissias.jtransient.fixedcamera.SegmentModel s : screening.segments()) {
            long masked = 0;
            for (int y = 0; y < s.height; y++) for (int x = 0; x < s.width; x++) if (s.isExcluded(x, y)) masked++;
            int n = s.lastFrameIndex - s.firstFrameIndex + 1;
            open += n * (1.0 - masked / ((double) s.width * s.height));
            frames += n;
        }
        return frames == 0 ? 0 : open / frames;
    }

    /** Persistent places suggested as excluded areas, never applied automatically. */
    static final class PersistentPlaces {
        final java.util.List<PersistentPlace> places;
        PersistentPlaces(java.util.List<PersistentPlace> places) { this.places = places; }
    }

    /**
     * Clusters all non-point null events of the night by place (10 px / 25 % line geometry). A
     * place is persistent when its events occupy at least three separate 5-minute bins and span
     * at least 15 minutes. Used only for suggestions, never to suppress flags.
     */
    static PersistentPlaces persistentPlaces(java.util.List<TransientFrameInfo> frames,
                                             java.util.List<CameraEvent> nullEvents) {
        int n = frames == null ? 0 : frames.size();
        long[] times = new long[n];
        int width = 0, height = 0;
        for (int i = 0; i < n; i++) {
            times[i] = frames.get(i).timestampMillis;
            width = Math.max(width, frames.get(i).width);
            height = Math.max(height, frames.get(i).height);
        }
        java.util.List<CameraEvent> ev = new java.util.ArrayList<>();
        java.util.List<Long> et = new java.util.ArrayList<>();
        if (nullEvents != null) {
            for (CameraEvent e : nullEvents) {
                if (e.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.POINT_FLASH) continue;
                int mid = e.frameIndices.length > 0 ? e.frameIndices[e.frameIndices.length / 2] : -1;
                long t = mid >= 0 && mid < n ? times[mid] : 0;
                ev.add(e); et.add(t);
            }
        }
        int m = ev.size();
        int[] parent = new int[m];
        for (int i = 0; i < m; i++) parent[i] = i;
        for (int i = 0; i < m; i++) for (int j = i + 1; j < m; j++) {
            if (linesNear(ev.get(i), ev.get(j), PLACE_MARGIN_PX, PLACE_MIN_OVERLAP)) {
                int ri = find(parent, i), rj = find(parent, j);
                if (ri != rj) parent[ri] = rj;
            }
        }
        java.util.Map<Integer, java.util.List<Integer>> groups = new java.util.LinkedHashMap<>();
        for (int i = 0; i < m; i++) groups.computeIfAbsent(find(parent, i), k -> new java.util.ArrayList<>()).add(i);
        java.util.List<PersistentPlace> places = new java.util.ArrayList<>();
        for (java.util.List<Integer> members : groups.values()) {
            long minT = Long.MAX_VALUE, maxT = Long.MIN_VALUE;
            java.util.Set<Long> bins = new java.util.HashSet<>();
            double sx = 0, sy = 0;
            double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (int i : members) {
                long t = et.get(i);
                minT = Math.min(minT, t); maxT = Math.max(maxT, t);
                CameraEvent e = ev.get(i);
                sx += e.x; sy += e.y;
                minX = Math.min(minX, Math.min(e.x, Math.min(e.x1, e.x2)));
                maxX = Math.max(maxX, Math.max(e.x, Math.max(e.x1, e.x2)));
                minY = Math.min(minY, Math.min(e.y, Math.min(e.y1, e.y2)));
                maxY = Math.max(maxY, Math.max(e.y, Math.max(e.y1, e.y2)));
            }
            for (int i : members) bins.add(Math.floorDiv(et.get(i) - minT, 300_000L));
            long span = maxT - minT;
            if (bins.size() >= 3 && span >= 900_000L) {
                int x0 = (int) Math.max(0, Math.floor(minX - 20.0));
                int y0 = (int) Math.max(0, Math.floor(minY - 20.0));
                int x1 = (int) Math.min(width, Math.ceil(maxX + 20.0));
                int y1 = (int) Math.min(height, Math.ceil(maxY + 20.0));
                places.add(new PersistentPlace(new int[]{x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0)},
                        sx / members.size(), sy / members.size(), members.size(), span / 60_000.0, bins.size()));
            }
        }
        return new PersistentPlaces(places);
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
