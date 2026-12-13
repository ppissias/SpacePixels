/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * An object's colours from its magnitudes in two filters, and the check that its r − i is an asteroid's. A colour pairs
 * each magnitude in the bluer filter with the nearest in the redder one taken at most {@link #PAIR_MILLIS} apart (an
 * asteroid's rotation is slower), and averages the differences with weights from the magnitudes' uncertainties. The
 * export uses the check to leave out the magnitudes of an object whose colour no asteroid has; the evidence pack shows
 * the colours. Stateless.
 */
public final class MagnitudeColours {
    /** Magnitudes in two filters at most this far apart in time are paired. */
    public static final long PAIR_MILLIS = 20 * 60_000L;
    /** The range of r − i of asteroids, from the bluest (C-type) to the reddest (S-type), in magnitudes. */
    public static final double ASTEROID_R_MINUS_I_MIN = 0.10, ASTEROID_R_MINUS_I_MAX = 0.25;
    /** An r − i further than this many of its uncertainties outside the asteroid range fails the check. */
    public static final double REJECT_SIGMAS = 3;

    /** Filters from blue to red, to order a colour; others after these, alphabetically. */
    private static final List<String> FILTER_ORDER = List.of("u", "g", "VR", "r", "i", "z", "Y");

    private MagnitudeColours() { }

    /** One magnitude: its time (UTC milliseconds), the filter it was measured through, and its value and uncertainty. */
    public record Measured(long timeMillis, String filter, double mag, double error) { }

    /**
     * A colour: the filters (bluer first, as {@code r − i}), the weighted mean difference with its uncertainty, and the
     * number of pairs.
     */
    public record Colour(String first, String second, double value, double error, int pairs) {
        /** As text, for example {@code r − i = +0.18 ± 0.10 (3 pairs)}. */
        public String text() {
            return String.format(Locale.ROOT, "%s − %s = %+.2f ± %.2f (%d pair%s)", first, second, value, error, pairs, pairs == 1 ? "" : "s");
        }

        /**
         * Why no asteroid has this colour: an r − i more than {@link #REJECT_SIGMAS} uncertainties outside the asteroid
         * range. Null when it may be an asteroid's, and for other colours, whose range is not checked.
         */
        public String notAnAsteroids() {
            if (!"r".equals(first) || !"i".equals(second)) return null;
            double beyond = value > ASTEROID_R_MINUS_I_MAX ? value - ASTEROID_R_MINUS_I_MAX
                    : value < ASTEROID_R_MINUS_I_MIN ? ASTEROID_R_MINUS_I_MIN - value : 0;
            if (!(beyond > REJECT_SIGMAS * error)) return null;
            return String.format(Locale.ROOT, "%s is %.1f of its uncertainties outside the colours of asteroids (r − i %+.2f to %+.2f)",
                    text(), beyond / error, ASTEROID_R_MINUS_I_MIN, ASTEROID_R_MINUS_I_MAX);
        }
    }

    /** The colours of one object's magnitudes, for each two filters with pairs; unknown filters and non-finite values are left out. */
    public static List<Colour> of(List<Measured> magnitudes) {
        Map<String, List<Measured>> byFilter = new TreeMap<>((a, b) -> {
            int ia = FILTER_ORDER.indexOf(a), ib = FILTER_ORDER.indexOf(b);
            if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
            if (ia >= 0 || ib >= 0) return ia >= 0 ? -1 : 1;
            return a.compareTo(b);
        });
        for (Measured m : magnitudes) {
            if (Double.isFinite(m.mag()) && Double.isFinite(m.error()) && m.error() > 0 && m.filter() != null && !m.filter().isBlank()) {
                byFilter.computeIfAbsent(m.filter(), k -> new ArrayList<>()).add(m);
            }
        }
        List<String> filters = new ArrayList<>(byFilter.keySet());
        List<Colour> colours = new ArrayList<>();
        for (int a = 0; a < filters.size(); a++) {
            for (int b = a + 1; b < filters.size(); b++) {
                double sum = 0, weights = 0;
                int pairs = 0;
                for (Measured blue : byFilter.get(filters.get(a))) {
                    Measured red = null;
                    for (Measured m : byFilter.get(filters.get(b))) {
                        long gap = Math.abs(m.timeMillis() - blue.timeMillis());
                        if (gap <= PAIR_MILLIS && (red == null || gap < Math.abs(red.timeMillis() - blue.timeMillis()))) red = m;
                    }
                    if (red == null) continue;
                    double error = Math.hypot(blue.error(), red.error());
                    double w = 1 / (error * error);
                    sum += w * (blue.mag() - red.mag());
                    weights += w;
                    pairs++;
                }
                if (pairs > 0) colours.add(new Colour(filters.get(a), filters.get(b), sum / weights, 1 / Math.sqrt(weights), pairs));
            }
        }
        return colours;
    }
}
