/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.skycatalog.SkyCatalogue;

import java.util.List;
import java.util.Locale;

/**
 * Estimates how much a fetched VSX variable star could vary in magnitude during a session's observing span,
 * combining its catalogued amplitude and published period. Does not predict eclipse timing.
 */
final class VariableSessionVariation {

    private static final double MILLIS_PER_DAY = 86_400_000.0;
    /** Preset minimum-change steps in magnitudes, ascending. */
    static final double[] CHANGE_STEPS = {
            0.02, 0.05, 0.10, 0.15, 0.20, 0.25, 0.30, 0.40, 0.50, 0.60,
            0.75, 1.00, 1.25, 1.50, 2.00, 2.50, 3.00, 4.00, 5.00
    };

    private VariableSessionVariation() {
    }

    /**
     * Catalogued peak-to-peak amplitude in magnitudes, or {@code NaN} when endpoints are missing,
     * mismatched in passband, non-positive, or bounded in a way that could shrink the range.
     */
    static double amplitude(SkyCatalogue.VariableStar star) {
        if (star == null) {
            return Double.NaN;
        }
        if (star.minIsAmplitude) {
            if (star.min == null || !Double.isFinite(star.min) || star.min <= 0 || isUpperLimit(star.minLimit)) {
                return Double.NaN;
            }
            return star.min;
        }
        if (star.max == null || star.min == null || !Double.isFinite(star.max) || !Double.isFinite(star.min)
                || star.min <= star.max) {
            return Double.NaN;
        }
        if (hasDifferentBands(star.maxBand, star.minBand)) {
            return Double.NaN;
        }
        if (PeriodWithinSession.isLowerLimit(star.maxLimit) || isUpperLimit(star.minLimit)) {
            return Double.NaN;
        }
        return star.min - star.max;
    }

    /**
     * Maximum reachable magnitude change during an observing span of {@code spanMillis}
     * (first exposure start to last exposure end), using {@code A * sin(pi * min(T / P, 0.5))}.
     * Returns {@code NaN} when amplitude, period or span is unknown, non-positive, or the period is a lower limit.
     */
    static double sessionChange(SkyCatalogue.VariableStar star, long spanMillis) {
        if (star == null || spanMillis <= 0) {
            return Double.NaN;
        }
        double amp = amplitude(star);
        if (!Double.isFinite(amp) || amp <= 0) {
            return Double.NaN;
        }
        if (star.periodDays == null || !Double.isFinite(star.periodDays) || star.periodDays <= 0
                || PeriodWithinSession.isLowerLimit(star.periodLimit)) {
            return Double.NaN;
        }
        double cycles = (spanMillis / MILLIS_PER_DAY) / star.periodDays;
        return cycles >= 0.5 ? amp : amp * Math.sin(Math.PI * cycles);
    }

    /**
     * Short hover note describing the estimated magnitude change over {@code spanMillis}
     * (for example {@code "up to ~0.64 mag in 3.0 h"} or {@code "<0.01 mag in 3.0 h"}), or null when unknown.
     */
    static String hoverNote(SkyCatalogue.VariableStar star, long spanMillis) {
        double change = sessionChange(star, spanMillis);
        if (!Double.isFinite(change) || change <= 0) {
            return null;
        }
        String span = PeriodWithinSession.formatDuration(spanMillis);
        if (change < 0.01) {
            return "<0.01 mag in " + span;
        }
        return String.format(Locale.US, "up to ~%.2f mag in %s", change, span);
    }

    /**
     * Descending magnitude-change thresholds from {@link #CHANGE_STEPS} up to the largest estimated change in
     * {@code variables} for {@code spanMillis}, so index 0 is the strictest filter on the left of the slider.
     * Returns null when there are no variables, no positive span, or no variable reaches the smallest step.
     */
    static double[] sliderThresholds(List<SkyCatalogue.VariableStar> variables, long spanMillis) {
        if (variables == null || variables.isEmpty() || spanMillis <= 0) {
            return null;
        }
        double maxChange = Double.NEGATIVE_INFINITY;
        for (SkyCatalogue.VariableStar variable : variables) {
            double change = sessionChange(variable, spanMillis);
            if (Double.isFinite(change) && change > maxChange) {
                maxChange = change;
            }
        }
        if (!(maxChange >= CHANGE_STEPS[0])) {
            return null;
        }
        int count = 0;
        for (double step : CHANGE_STEPS) {
            if (step <= maxChange + 1e-9) {
                count++;
            }
        }
        double[] descending = new double[count];
        for (int i = 0; i < count; i++) {
            descending[i] = CHANGE_STEPS[count - 1 - i];
        }
        return descending;
    }

    /** A VSX limit of {@code <} (or {@code <=}): the true value may be smaller/brighter than the published number. */
    private static boolean isUpperLimit(String limit) {
        return limit != null && limit.trim().startsWith("<");
    }

    private static boolean hasDifferentBands(String maxBand, String minBand) {
        if (maxBand == null || minBand == null) {
            return false;
        }
        String first = maxBand.trim();
        String second = minBand.trim();
        return !first.isEmpty() && !second.isEmpty() && !first.equals(second);
    }
}
