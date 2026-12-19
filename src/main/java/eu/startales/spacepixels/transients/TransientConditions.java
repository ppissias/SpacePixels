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
    static final long NULL_WINDOW_MILLIS = 300_000L;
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
        int n = frames.size();
        int[] hits = new int[n];
        for (CameraEvent e : nullEvents == null ? java.util.List.<CameraEvent>of() : nullEvents) {
            if (e.kind == io.github.ppissias.jtransient.fixedcamera.CameraEventKind.POINT_FLASH) continue;
            int[] eventFrames = e.frameIndices;
            if (eventFrames == null || eventFrames.length == 0) continue;
            // One hit per null event, at its middle frame, so a long track cannot flag its whole span alone.
            int fi = eventFrames[eventFrames.length / 2];
            if (fi >= 0 && fi < n) hits[fi]++;
        }
        boolean[] flagged = new boolean[n];
        for (int i = 0; i < n; i++) {
            long ti = frames.get(i).timestampMillis;
            int sum = 0;
            for (int j = 0; j < n; j++) {
                if (Math.abs(frames.get(j).timestampMillis - ti) <= NULL_WINDOW_MILLIS) sum += hits[j];
            }
            if (sum >= NULL_WINDOW_EVENTS) flagged[i] = true;
        }
        java.util.List<FrameCondition> out = new java.util.ArrayList<>();
        for (FrameCondition c : screening.conditions()) {
            EnumSet<ConditionFlag> flags = c.flags.isEmpty() ? EnumSet.noneOf(ConditionFlag.class)
                    : EnumSet.copyOf(c.flags);
            if (c.frameIndex >= 0 && c.frameIndex < n && flagged[c.frameIndex]) flags.add(ConditionFlag.NULL_RATE_HIGH);
            out.add(new FrameCondition(c.frameIndex, c.timestampMillis, c.skyMedian, c.skyNoise, c.starCount, flags));
        }
        return new CameraScreeningResult(out, screening.segments(), screening.screeningMillis);
    }
}
