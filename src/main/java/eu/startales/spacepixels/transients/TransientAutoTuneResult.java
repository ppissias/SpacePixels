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

    /**
     * The false alarms per hour measured or estimated for a kind at a threshold this run tried.
     *
     * @param kind event kind name
     * @param sigma threshold
     * @return the rate at the thresholds chosen for the run, else at a profile's, or null for another threshold
     */
    public Double nullRate(String kind, double sigma) {
        if (chosenSigmas.get(kind) == sigma) return measuredNullRates.get(kind);
        for (Map.Entry<String, Map<String, Double>> profile : profileSigmas.entrySet()) {
            if (profile.getValue().get(kind) == sigma) return profileNullRates.get(profile.getKey()).get(kind);
        }
        return null;
    }

    private static String amplitudeKey(double amp) {
        return String.format(java.util.Locale.ROOT, "%.0f", amp);
    }

    private static Map<String, Map<String, Double>> copyNestedDouble(Map<String, Map<String, Double>> source) {
        return copyNested(source);
    }

    /**
     * Exact Clopper-Pearson two-sided 90 % binomial interval {low, high} for k of n. The low bound
     * is the success probability at which k or more successes have a 5 % chance; the high bound is
     * the one at which k or fewer have a 5 % chance.
     */
    static double[] binomial90(int k, int n) {
        if (n <= 0) return new double[]{0.0, 1.0};
        double low = k <= 0 ? 0.0 : probabilityWhereCdfIs(k - 1, n, 0.95);
        double high = k >= n ? 1.0 : probabilityWhereCdfIs(k, n, 0.05);
        return new double[]{low, high};
    }

    /** The success probability p at which P(X <= j) = target, X ~ Binomial(n, p); P falls as p rises. */
    private static double probabilityWhereCdfIs(int j, int n, double target) {
        double lo = 0.0, hi = 1.0;
        for (int it = 0; it < 60; it++) {
            double mid = 0.5 * (lo + hi);
            if (binomialCdf(j, n, mid) > target) lo = mid; else hi = mid;
        }
        return 0.5 * (lo + hi);
    }

    /** P(X <= j) for X ~ Binomial(n, p): the probabilities of 0..j successes, each from the last in logs. */
    private static double binomialCdf(int j, int n, double p) {
        if (j >= n || p <= 0.0) return 1.0;
        if (p >= 1.0) return 0.0;
        double logOdds = Math.log(p) - Math.log1p(-p);
        double logTerm = n * Math.log1p(-p);
        double sum = Math.exp(logTerm);
        for (int i = 1; i <= j; i++) {
            logTerm += Math.log((n - i + 1) / (double) i) + logOdds;
            sum += Math.exp(logTerm);
        }
        return sum;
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
