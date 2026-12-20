/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.engine.AutoTuneProfile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Result of fixed-camera Auto-Tune: sampled null blocks, chosen thresholds for every profile level,
 * measured null rates at the chosen thresholds, injected sensitivity and the poor-condition share
 * of the night.
 */
public final class TransientAutoTuneResult {
    /** Event kinds used in threshold and rate maps, in report order. */
    public static final List<String> KINDS = List.of("STREAK", "STREAK_TRACK", "DOTTED_TRAIL", "POINT_FLASH");
    /** Threshold grid in noise sigmas. */
    public static final double[] THRESHOLD_GRID = {6.0, 8.0, 10.0, 12.0, 15.0, 18.0, 22.0, 30.0};
    /** Injected amplitudes in sky-noise sigmas. */
    public static final double[] AMPLITUDES = {4.0, 6.0, 8.0, 12.0, 16.0, 24.0};
    /** Injected object types. */
    public static final List<String> INJECTION_TYPES = List.of("meteor", "satellite", "point_flash");

    /** One sampled block of consecutive clean frames. */
    public static final class Block {
        /** First frame sequence index. */
        public final int startFrame;
        /** Last frame sequence index. */
        public final int endFrame;
        /** Number of frames in the block. */
        public final int frameCount;
        /** Sampled hours represented by the block. */
        public final double hours;

        /**
         * Creates a sampled block record.
         *
         * @param startFrame first frame index
         * @param endFrame last frame index
         * @param frameCount frame count
         * @param hours sampled hours
         */
        public Block(int startFrame, int endFrame, int frameCount, double hours) {
            this.startFrame = startFrame;
            this.endFrame = endFrame;
            this.frameCount = frameCount;
            this.hours = hours;
        }
    }

    /** Requested profile level, or null when sensitivity is measured at fixed thresholds with Auto-Tune off. */
    public final AutoTuneProfile level;
    /** True when injected sensitivity was measured; false when it was switched off. */
    public final boolean sensitivityMeasured;
    /** Effective null target for point flashes in events per hour. */
    public final double pointTargetPerHour;
    /** Total frames in the night. */
    public final int totalFrames;
    /** Frames carrying a screening poor-condition flag. */
    public final int poorConditionFrames;
    /** Share of night frames with a screening poor-condition flag, 0..1. */
    public final double poorConditionShare;
    /** Frames in accepted clean sample blocks. */
    public final int sampledFrames;
    /** Total sampled clean hours. */
    public final double sampledHours;
    /** Number of candidate blocks rejected because their broad null event rate was too high. */
    public final int rejectedDirtyBlocks;
    /** Accepted blocks in chronological order. */
    public final List<Block> blocks;
    /** Chosen thresholds for the requested level by kind name. */
    public final Map<String, Double> chosenSigmas;
    /** Measured verification null rates at chosen thresholds, events per hour, by kind name. */
    public final Map<String, Double> measuredNullRates;
    /** Measured verification null event counts at chosen thresholds by kind name. */
    public final Map<String, Integer> measuredNullCounts;
    /** Estimated null rates at the profile-chosen threshold for the requested level by kind. */
    public final Map<String, Double> estimatedNullRates;
    /** Chosen thresholds for all four profile levels: level -> kind -> sigma. */
    public final Map<String, Map<String, Double>> profileSigmas;
    /** Estimated null rates at each profile level's chosen thresholds: level -> kind -> events/hour. */
    public final Map<String, Map<String, Double>> profileNullRates;
    /** Null targets by profile level and kind: level -> kind -> events/hour. */
    public final Map<String, Map<String, Double>> profileTargets;
    /** Injected counts by type and amplitude sigma: type -> amplitude text -> count. */
    public final Map<String, Map<String, Integer>> injectionInjected;
    /** Recovered counts by type and amplitude sigma: type -> amplitude text -> count. */
    public final Map<String, Map<String, Integer>> injectionRecovered;
    /** Injections found but merged with a real object, by type and amplitude sigma. */
    public final Map<String, Map<String, Integer>> injectionMergedWithReal;
    /** Injections found as the wrong event kind, by type and amplitude sigma. */
    public final Map<String, Map<String, Integer>> injectionWrongKind;
    /** Injections with no covering event, by type and amplitude sigma. */
    public final Map<String, Map<String, Integer>> injectionMissed;
    /** Recovered fraction by type and amplitude sigma. */
    public final Map<String, Map<String, Double>> injectionRecoveredFraction;
    /** Lower bound of the binomial 90% confidence interval of the recovered fraction. */
    public final Map<String, Map<String, Double>> injectionCi90Low;
    /** Upper bound of the binomial 90% confidence interval of the recovered fraction. */
    public final Map<String, Map<String, Double>> injectionCi90High;
    /** Amplitude in sky-noise sigma where recovery first reaches 50%, by type; -1 when not reached. */
    public final Map<String, Double> recovery50;
    /** Amplitude in sky-noise sigma where recovery first reaches 90%, by type; -1 when not reached. */
    public final Map<String, Double> recovery90;
    /** Informational notes (for example rejected blocks or fallback). */
    public final List<String> notes;

    /**
     * Creates an Auto-Tune result.
     *
     * @param level requested level
     * @param pointTargetPerHour point-flash target
     * @param totalFrames total night frames
     * @param poorConditionFrames frames with screening poor-condition flags
     * @param sampledFrames frames in accepted sample blocks
     * @param sampledHours accepted sample hours
     * @param rejectedDirtyBlocks candidate blocks rejected for high null rate
     * @param blocks accepted blocks
     * @param chosenSigmas chosen thresholds for the requested level
     * @param measuredNullRates measured verification null rates
     * @param measuredNullCounts measured verification null counts
     * @param estimatedNullRates estimated rates at the requested level's chosen thresholds
     * @param profileSigmas thresholds for every level
     * @param profileNullRates estimated rates for every level
     * @param profileTargets targets for every level
     * @param injectionInjected injected counts
     * @param injectionRecovered recovered counts
     * @param injectionMergedWithReal found but merged with a real object counts
     * @param injectionWrongKind found as the wrong event kind counts
     * @param injectionMissed missed counts
     * @param sensitivityMeasured true when injected sensitivity was measured
     * @param notes notes
     */
    public TransientAutoTuneResult(AutoTuneProfile level, double pointTargetPerHour, int totalFrames,
                                   int poorConditionFrames, int sampledFrames, double sampledHours,
                                   int rejectedDirtyBlocks, List<Block> blocks, Map<String, Double> chosenSigmas,
                                   Map<String, Double> measuredNullRates, Map<String, Integer> measuredNullCounts,
                                   Map<String, Double> estimatedNullRates,
                                   Map<String, Map<String, Double>> profileSigmas,
                                   Map<String, Map<String, Double>> profileNullRates,
                                   Map<String, Map<String, Double>> profileTargets,
                                   Map<String, Map<String, Integer>> injectionInjected,
                                   Map<String, Map<String, Integer>> injectionRecovered,
                                   Map<String, Map<String, Integer>> injectionMergedWithReal,
                                   Map<String, Map<String, Integer>> injectionWrongKind,
                                   Map<String, Map<String, Integer>> injectionMissed,
                                   boolean sensitivityMeasured, List<String> notes) {
        this.level = level;
        this.sensitivityMeasured = sensitivityMeasured;
        this.pointTargetPerHour = pointTargetPerHour;
        this.totalFrames = totalFrames;
        this.poorConditionFrames = poorConditionFrames;
        this.poorConditionShare = totalFrames > 0 ? poorConditionFrames / (double) totalFrames : 0.0;
        this.sampledFrames = sampledFrames;
        this.sampledHours = sampledHours;
        this.rejectedDirtyBlocks = rejectedDirtyBlocks;
        this.blocks = Collections.unmodifiableList(new ArrayList<>(blocks));
        this.chosenSigmas = Collections.unmodifiableMap(new LinkedHashMap<>(chosenSigmas));
        this.measuredNullRates = Collections.unmodifiableMap(new LinkedHashMap<>(measuredNullRates));
        this.measuredNullCounts = Collections.unmodifiableMap(new LinkedHashMap<>(measuredNullCounts));
        this.estimatedNullRates = Collections.unmodifiableMap(new LinkedHashMap<>(estimatedNullRates));
        this.profileSigmas = copyNested(profileSigmas);
        this.profileNullRates = copyNested(profileNullRates);
        this.profileTargets = copyNested(profileTargets);
        this.injectionInjected = copyNestedInt(injectionInjected);
        this.injectionRecovered = copyNestedInt(injectionRecovered);
        this.injectionMergedWithReal = copyNestedInt(injectionMergedWithReal);
        this.injectionWrongKind = copyNestedInt(injectionWrongKind);
        this.injectionMissed = copyNestedInt(injectionMissed);
        Map<String, Map<String, Double>> fractions = new LinkedHashMap<>();
        Map<String, Map<String, Double>> lows = new LinkedHashMap<>();
        Map<String, Map<String, Double>> highs = new LinkedHashMap<>();
        for (String type : INJECTION_TYPES) {
            Map<String, Double> f = new LinkedHashMap<>(), lo = new LinkedHashMap<>(), hi = new LinkedHashMap<>();
            for (double amp : AMPLITUDES) {
                String key = amplitudeKey(amp);
                int inj = this.injectionInjected.getOrDefault(type, Collections.emptyMap()).getOrDefault(key, 0);
                int rec = this.injectionRecovered.getOrDefault(type, Collections.emptyMap()).getOrDefault(key, 0);
                double[] ci = binomial90(rec, inj);
                f.put(key, inj > 0 ? rec / (double) inj : 0.0);
                lo.put(key, ci[0]);
                hi.put(key, ci[1]);
            }
            fractions.put(type, f); lows.put(type, lo); highs.put(type, hi);
        }
        this.injectionRecoveredFraction = copyNestedDouble(fractions);
        this.injectionCi90Low = copyNestedDouble(lows);
        this.injectionCi90High = copyNestedDouble(highs);
        this.recovery50 = recoveryLevel(this.injectionRecovered, this.injectionInjected, 0.5);
        this.recovery90 = recoveryLevel(this.injectionRecovered, this.injectionInjected, 0.9);
        this.notes = Collections.unmodifiableList(new ArrayList<>(notes));
    }

    private static String amplitudeKey(double amp) {
        return String.format(java.util.Locale.ROOT, "%.0f", amp);
    }

    private static Map<String, Map<String, Double>> copyNestedDouble(Map<String, Map<String, Double>> source) {
        return copyNested(source);
    }

    /** Exact Clopper-Pearson two-sided 90 % binomial interval {low, high} for k of n. */
    static double[] binomial90(int k, int n) {
        if (n <= 0) return new double[]{0.0, 1.0};
        double alpha = 0.10;
        double low = k <= 0 ? 0.0 : betaInverse(alpha / 2.0, k, n - k + 1);
        double high = k >= n ? 1.0 : betaInverse(1.0 - alpha / 2.0, k + 1, n - k);
        return new double[]{Math.max(0.0, low), Math.min(1.0, high)};
    }

    private static double betaInverse(double p, double a, double b) {
        double lo = 0.0, hi = 1.0;
        for (int it = 0; it < 80; it++) {
            double mid = 0.5 * (lo + hi);
            if (betai(a, b, mid) < p) lo = mid; else hi = mid;
        }
        return 0.5 * (lo + hi);
    }

    /** Regularized incomplete beta function I_x(a,b). */
    private static double betai(double a, double b, double x) {
        if (x <= 0.0) return 0.0;
        if (x >= 1.0) return 1.0;
        double bt = Math.exp(logGamma(a + b) - logGamma(a) - logGamma(b)
                + a * Math.log(x) + b * Math.log(1.0 - x));
        if (x < (a + 1.0) / (a + b + 2.0)) return bt * betacf(a, b, x) / a;
        return 1.0 - bt * betacf(b, a, 1.0 - x) / b;
    }

    private static double betacf(double a, double b, double x) {
        double qab = a + b, qap = a + 1.0, qam = a - 1.0;
        double c = 1.0, d = 1.0 - qab * x / qap;
        if (Math.abs(d) < 1e-30) d = 1e-30;
        d = 1.0 / d;
        double h = d;
        for (int m = 1; m <= 300; m++) {
            int m2 = 2 * m;
            double aa = m * (b - m) * x / ((qam + m2) * (a + m2));
            d = 1.0 + aa * d; if (Math.abs(d) < 1e-30) d = 1e-30;
            c = 1.0 + aa / c; if (Math.abs(c) < 1e-30) c = 1e-30;
            d = 1.0 / d; h *= d * c;
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2));
            d = 1.0 + aa * d; if (Math.abs(d) < 1e-30) d = 1e-30;
            c = 1.0 + aa / c; if (Math.abs(c) < 1e-30) c = 1e-30;
            d = 1.0 / d;
            double del = d * c;
            h *= del;
            if (Math.abs(del - 1.0) < 3e-14) break;
        }
        return h;
    }

    /** Lanczos approximation of ln Gamma(z). */
    private static double logGamma(double z) {
        double[] c = {76.18009172947146, -86.50532032941677, 24.01409824083091,
                -1.231739572450155, 0.1208650973866179e-2, -0.5395239384953e-5};
        double y = z, tmp = z + 5.5;
        tmp -= (z + 0.5) * Math.log(tmp);
        double ser = 1.000000000190015;
        for (double v : c) ser += v / ++y;
        return -tmp + Math.log(2.5066282746310005 * ser / z);
    }

    private static Map<String, Map<String, Double>> copyNested(Map<String, Map<String, Double>> source) {
        Map<String, Map<String, Double>> out = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Double>> e : source.entrySet()) {
            out.put(e.getKey(), Collections.unmodifiableMap(new LinkedHashMap<>(e.getValue())));
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Map<String, Integer>> copyNestedInt(Map<String, Map<String, Integer>> source) {
        Map<String, Map<String, Integer>> out = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Integer>> e : source.entrySet()) {
            out.put(e.getKey(), Collections.unmodifiableMap(new LinkedHashMap<>(e.getValue())));
        }
        return Collections.unmodifiableMap(out);
    }

    /** First amplitude where recovered/injected reaches the fraction; linear interpolation, -1 if never. */
    private static Map<String, Double> recoveryLevel(Map<String, Map<String, Integer>> recovered,
                                                      Map<String, Map<String, Integer>> injected, double fraction) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (String type : INJECTION_TYPES) {
            double answer = -1.0;
            double prevAmp = -1, prevFrac = 0;
            for (double amp : AMPLITUDES) {
                String key = String.format(java.util.Locale.ROOT, "%.0f", amp);
                int inj = injected.get(type).getOrDefault(key, 0);
                int rec = recovered.get(type).getOrDefault(key, 0);
                double f = inj > 0 ? rec / (double) inj : 0.0;
                if (f >= fraction) {
                    if (prevAmp < 0 || f <= prevFrac) answer = amp;
                    else answer = prevAmp + (amp - prevAmp) * (fraction - prevFrac) / (f - prevFrac);
                    break;
                }
                prevAmp = amp; prevFrac = f;
            }
            out.put(type, answer);
        }
        return Collections.unmodifiableMap(out);
    }
}
