/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.transients.TransientAutoTuneResult.Block;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.execution.CancellationToken;
import io.github.ppissias.jtransient.fixedcamera.CameraDetector;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraFrame;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import io.github.ppissias.jtransient.fixedcamera.ConditionFlag;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;

import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Fixed-camera Auto-Tune: samples up to three blocks of clean consecutive frames, runs a broad
 * negated-residual null pass with every kind at 6 sigma, chooses per-kind thresholds for the four
 * sensitivity profiles from the null event rates, verifies the chosen thresholds on the null
 * blocks and measures injected sensitivity for meteors, satellite tracks and point flashes: 50
 * random-position objects of each kind and brightness, each in its own time slot at least three
 * frames away from any other injection, matched by line containment and the right event category.
 *
 * <p>The null residuals follow the detector's rolling median: window frames in the same segment
 * and within {@link CameraSettings#rollingWindowSeconds}, evenly thinned to
 * {@link CameraSettings#maxWindowFrames}, shifted to the target sky median, median stacked, then
 * subtracted from the target and negated. Excluded pixels are zeroed and excluded areas are never
 * used as injection sites.</p>
 */
final class FixedCameraAutoTune {
    static final double[] GRID = TransientAutoTuneResult.THRESHOLD_GRID;
    /**
     * Fewest null events at a threshold that can move it up. With the exposure a verified level needs
     * (expected count at least 3) the Poisson rule already needs 7 or more, so this matters only for short
     * runs, where one or two chance events would otherwise count as an excess.
     */
    static final int MIN_EXCESS_EVENTS = 3;
    static final double[] AMPLITUDES = TransientAutoTuneResult.AMPLITUDES;
    /** Level null targets in events per hour, in AutoTuneProfile order. */
    static final double[] LEVEL_TARGETS = {0.25, 1.0, 3.0, 10.0};
    /** A candidate block whose 6 sigma broad null non-point rate exceeds this is not clean. */
    static final double DIRTY_BLOCK_NULL_RATE_PER_HOUR = 40.0;
    private static final double AMP_DEFAULT_NOISE = 2.0;
    /** Keep injection sites clear of the detector's 25 pixel source-extraction border. */
    private static final int INJECT_BORDER = 30;
    /** Injections per kind and brightness for the sensitivity table. */
    static final int INJECTIONS_PER_KIND_LEVEL = 50;
    /** Fixed seed for injection angles, lengths, positions and slot order. */
    private static final long INJECTION_SEED = 0x5EED20261220L;
    /** Random site attempts per time slot before trying another slot. */
    private static final int INJECT_ATTEMPTS = 96;

    private FixedCameraAutoTune() {
    }

    /** One candidate block of clean consecutive frames. */
    private static final class Candidate {
        final int start;
        final int end;
        Candidate(int start, int end) { this.start = start; this.end = end; }
    }

    /** An accepted block with its null pixels and broad-pass events. */
    private static final class AcceptedBlock {
        final Block block;
        final List<short[][]> nullPixels;
        final List<CameraEvent> broadEvents;
        AcceptedBlock(Block block, List<short[][]> nullPixels, List<CameraEvent> broadEvents) {
            this.block = block;
            this.nullPixels = nullPixels;
            this.broadEvents = broadEvents;
        }
    }

    /** Geometry of one injected synthetic object. */
    private static final class Injection {
        final InjectionCase sample;
        final int firstFrame;
        final int secondFrame;
        final double x;
        final double y;
        final double ux;
        final double uy;
        final double length;
        final double secondX;
        final double secondY;
        Injection(InjectionCase sample, int firstFrame, int secondFrame, double x, double y,
                  double ux, double uy, double length, double secondX, double secondY) {
            this.sample = sample;
            this.firstFrame = firstFrame;
            this.secondFrame = secondFrame;
            this.x = x;
            this.y = y;
            this.ux = ux;
            this.uy = uy;
            this.length = length;
            this.secondX = secondX;
            this.secondY = secondY;
        }
    }

    /** One planned synthetic object: kind, brightness and a fixed identity. */
    private static final class InjectionCase {
        final int id;
        final String type;
        final double amplitudeSigma;
        final String amplitudeKey;
        InjectionCase(int id, String type, double amplitudeSigma, String amplitudeKey) {
            this.id = id;
            this.type = type;
            this.amplitudeSigma = amplitudeSigma;
            this.amplitudeKey = amplitudeKey;
        }
    }

    private enum InjectionOutcome { RECOVERED, MERGED_WITH_REAL, WRONG_KIND, MISSED }

    private static final class InjectionResult {
        final InjectionCase sample;
        final InjectionOutcome outcome;
        InjectionResult(InjectionCase sample, InjectionOutcome outcome) {
            this.sample = sample;
            this.outcome = outcome;
        }
    }

    private static final class PassResult {
        final List<InjectionCase> leftover;
        final List<InjectionResult> results;
        PassResult(List<InjectionCase> leftover, List<InjectionResult> results) {
            this.leftover = leftover;
            this.results = results;
        }
    }

    /** One accepted clean block held in memory for the injection passes. */
    private static final class BlockInjector {
        final AcceptedBlock block;
        final TransientInventory inventory;
        final int start;
        final int n;
        final int width;
        final int height;
        final double cadence;
        final double exposure;
        final List<short[][]> original;
        BlockInjector(AcceptedBlock block, TransientInventory inventory) throws IOException {
            this.block = block;
            this.inventory = inventory;
            this.start = block.block.startFrame;
            this.n = block.block.endFrame - block.block.startFrame + 1;
            this.cadence = inventory.medianCadenceSeconds > 0 ? inventory.medianCadenceSeconds : 1.0;
            double exp = 15.0;
            TransientFrameInfo firstInfo = inventory.frames.get(start);
            if (firstInfo.exposureMillis > 0) exp = Math.max(1.0, firstInfo.exposureMillis / 1000.0);
            this.exposure = exp;
            this.original = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                TransientFrameInfo info = inventory.frames.get(start + k);
                original.add(TransientImageReader.readGray(info));
            }
            this.height = original.get(0).length;
            this.width = original.get(0)[0].length;
        }
    }

    /**
     * Runs Auto-Tune on screened frames.
     *
     * @param inventory frame inventory
     * @param screening screening result with masks, segments and conditions
     * @param settings current detection settings
     * @param request request with level and overrides
     * @param progress progress sink or null
     * @return Auto-Tune result
     * @throws IOException when a sampled frame cannot be read
     */
    static TransientAutoTuneResult tune(TransientInventory inventory, CameraScreeningResult screening,
                                        CameraSettings settings, TransientRequest request, TransientProgress progress)
            throws IOException {
        long started = System.currentTimeMillis();
        AutoTuneProfile level = request.autoTuneLevel;
        if (level == null) throw new IllegalArgumentException("Auto-Tune level is required");
        double pointTarget = request.autoTunePointTarget != null ? request.autoTunePointTarget
                : levelTarget(level);
        if (!(pointTarget >= 0) || Double.isInfinite(pointTarget)) {
            throw new IllegalArgumentException("--auto-tune-point-target must be a non-negative number.");
        }
        int total = inventory.frames.size();
        int poorFrames = 0;
        for (TransientFrameInfo f : inventory.frames) {
            if (TransientConditions.isPoor(screening, f.index)) poorFrames++;
        }
        // Build clean runs. Screening flags are local (a recent frame window); also exclude frames
        // whose sky level or star count differs strongly from the night's clean-frame median, which
        // catches sustained twilight or haze after the recent window has adapted.
        int cadenceFrames = blockFrameCount(inventory, settings, total);
        double[] reference = nightReference(screening, inventory);
        List<String> notes = new ArrayList<>();
        int extraExcluded = 0;
        List<int[]> runs = new ArrayList<>();
        int start = -1;
        SegmentModel segment = null;
        for (int i = 0; i < inventory.frames.size(); i++) {
            FrameCondition c = screening.conditionFor(i);
            SegmentModel s = screening.segmentFor(i);
            boolean baseClean = c != null && s != null && !TransientConditions.isPoor(c);
            boolean clean = baseClean && c.skyMedian <= 1.25 * reference[0]
                    && (reference[1] <= 0 || c.starCount >= 0.60 * reference[1]);
            if (baseClean && !clean) extraExcluded++;
            if (clean && start >= 0 && i > start && s == segment) continue;
            if (start >= 0) { runs.add(new int[]{start, i - 1}); start = -1; }
            if (clean) { start = i; segment = s; }
        }
        if (start >= 0) runs.add(new int[]{start, inventory.frames.size() - 1});
        if (extraExcluded > 0) {
            notes.add("Excluded " + extraExcluded + " additional frames from sampling (sky level or star count far from the night median).");
        }
        List<Candidate> pool = candidateBlocks(runs, cadenceFrames);
        List<AcceptedBlock> accepted = new ArrayList<>();
        int rejected = 0;
        int acceptedTarget = Math.min(3, pool.size());
        Set<Integer> used = new HashSet<>();
        double[] quantiles = {1.0 / 6.0, 0.5, 5.0 / 6.0};
        while (accepted.size() < acceptedTarget && !pool.isEmpty()) {
            checkCancelled();
            Candidate chosen = null;
            int bestIndex = -1;
            double targetFrame = quantiles[Math.min(accepted.size(), quantiles.length - 1)] * Math.max(0, total - 1);
            double bestDistance = Double.MAX_VALUE;
            for (int i = 0; i < pool.size(); i++) {
                Candidate c = pool.get(i);
                if (overlaps(c, accepted)) continue;
                double mid = 0.5 * (c.start + c.end);
                double d = Math.abs(mid - targetFrame);
                if (d < bestDistance) { bestDistance = d; bestIndex = i; chosen = c; }
            }
            if (chosen == null) break;
            pool.remove(bestIndex);
            if (used.contains(chosen.start)) continue;
            used.add(chosen.start);
            Block block = makeBlock(inventory, chosen.start, chosen.end);
            List<short[][]> nullPixels = computeNullPixels(inventory, screening, settings, chosen.start, chosen.end);
            CameraSettings broad = settings.copy();
            broad.streaksEnabled = true;
            broad.streakTracksEnabled = true;
            broad.dottedTrailsEnabled = true;
            broad.pointFlashesEnabled = true;
            broad.streakSigma = 6.0;
            broad.streakTrackSigma = 6.0;
            broad.dottedTrailSigma = 6.0;
            broad.pointFlashSigma = 6.0;
            broad.maxEventsPerFrame = Integer.MAX_VALUE;
            List<CameraEvent> broadEvents = detectNull(inventory, screening, broad, chosen.start, nullPixels);
            int nonPoint = 0;
            for (CameraEvent e : broadEvents) if (e.kind != CameraEventKind.POINT_FLASH) nonPoint++;
            double rate = block.hours > 0 ? nonPoint / block.hours : 0.0;
            progress.step(Math.min(acceptedTarget, accepted.size() + rejected + 1), acceptedTarget + 1);
            progress(progress, "Auto-Tune: candidate block " + chosen.start + "-" + chosen.end
                    + " broad null rate " + String.format(Locale.ROOT, "%.1f/h", rate));
            if (rate > DIRTY_BLOCK_NULL_RATE_PER_HOUR) {
                rejected++;
                notes.add("Rejected dirty block frames " + chosen.start + "-" + chosen.end + " (broad null rate "
                        + String.format(Locale.ROOT, "%.1f/h", rate) + ").");
                continue;
            }
            accepted.add(new AcceptedBlock(block, nullPixels, broadEvents));
        }
        if (accepted.size() >= 2) {
            List<Double> rates = new ArrayList<>();
            for (AcceptedBlock b : accepted) {
                int nonPoint = 0;
                for (CameraEvent e : b.broadEvents) if (e.kind != CameraEventKind.POINT_FLASH) nonPoint++;
                rates.add(b.block.hours > 0 ? nonPoint / b.block.hours : 0.0);
            }
            List<Double> sorted = new ArrayList<>(rates);
            Collections.sort(sorted);
            double median = sorted.size() % 2 == 1 ? sorted.get(sorted.size() / 2)
                    : 0.5 * (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2));
            double cut = Math.max(8.0, 2.5 * median);
            for (int i = accepted.size() - 1; i >= 0; i--) {
                if (rates.get(i) > cut) {
                    Block b = accepted.remove(i).block;
                    rejected++;
                    notes.add("Rejected dirty block frames " + b.startFrame + "-" + b.endFrame + " (broad null rate "
                            + String.format(Locale.ROOT, "%.1f/h", rates.get(i)) + " vs cut "
                            + String.format(Locale.ROOT, "%.1f/h", cut) + " from the sampled blocks).");
                }
            }
        }
        if (accepted.isEmpty()) {
            notes.add("No clean sample blocks: Auto-Tune kept the configured thresholds.");
        }

        int sampledFrames = 0;
        double sampledHours = 0.0;
        List<Block> blocks = new ArrayList<>();
        List<CameraEvent> broadAll = new ArrayList<>();
        for (AcceptedBlock b : accepted) {
            blocks.add(b.block);
            sampledFrames += b.block.frameCount;
            sampledHours += b.block.hours;
            for (CameraEvent e : b.broadEvents) {
                if (!TransientConditions.crossesCloudPatch(screening, e)) broadAll.add(e);
            }
        }
        for (CameraEvent e : broadAll) {
            notes.add("Null event: " + e.kind + " frame " + e.firstFrameIndex + " peak "
                    + String.format(Locale.ROOT, "%.1f", e.peakSnr) + " sigma at ("
                    + String.format(Locale.ROOT, "%.0f", e.x) + ", " + String.format(Locale.ROOT, "%.0f", e.y)
                    + ") - " + e.reason);
        }

        // Profiles from the broad null rates.
        Map<String, Map<String, Double>> profileSigmas = new LinkedHashMap<>();
        Map<String, Map<String, Double>> profileNullRates = new LinkedHashMap<>();
        Map<String, Map<String, Double>> profileTargets = new LinkedHashMap<>();
        Map<String, Double> chosen = new LinkedHashMap<>();
        for (AutoTuneProfile profile : AutoTuneProfile.values()) {
            Map<String, Double> sig = new LinkedHashMap<>();
            Map<String, Double> rates = new LinkedHashMap<>();
            Map<String, Double> targets = new LinkedHashMap<>();
            for (String kind : TransientAutoTuneResult.KINDS) {
                double target = kind.equals("POINT_FLASH") && request.autoTunePointTarget != null ? pointTarget
                        : levelTarget(profile);
                targets.put(kind, target);
                if (accepted.isEmpty()) {
                    sig.put(kind, currentSigma(settings, kind));
                    rates.put(kind, 0.0);
                    continue;
                }
                double requiredHours = target > 1e-9 ? 3.0 / target : Double.POSITIVE_INFINITY;
                if (sampledHours + 1e-9 < requiredHours) {
                    double configured = currentSigma(settings, kind);
                    double[] raised = raiseOnEvidence(kind, broadAll, sampledHours, target, configured, profile.name(),
                            notes, "sampled");
                    sig.put(kind, raised != null ? raised[0] : configured);
                    rates.put(kind, raised != null ? raised[1] : 0.0);
                    if (raised == null) {
                        notes.add("Not enough clean data to verify the " + profile.displayName().toLowerCase(Locale.ROOT)
                                + " target for " + kind + " (sampled " + String.format(Locale.ROOT, "%.2f", sampledHours)
                                + " h, need " + String.format(Locale.ROOT, "%.2f", requiredHours)
                                + " h) and no clear excess of null events; kept the configured threshold.");
                    }
                    continue;
                }
                double[] picked = chooseThreshold(kind, broadAll, sampledHours, target, profile.name(), notes, "sampled");
                sig.put(kind, picked[0]);
                rates.put(kind, picked[1]);
            }
            profileSigmas.put(profile.name(), sig);
            profileNullRates.put(profile.name(), rates);
            profileTargets.put(profile.name(), targets);
            if (profile == level) chosen.putAll(sig);
        }
        if (accepted.isEmpty()) {
            // Keep the configured thresholds for every profile as well.
            for (Map<String, Double> m : profileSigmas.values()) m.putAll(chosen);
        }
        for (String kind : TransientAutoTuneResult.KINDS) {
            if (override(request, settings, kind)) {
                chosen.put(kind, currentSigma(settings, kind));
                notes.add("Explicit sigma for " + kind + " overrides Auto-Tune ("
                        + String.format(Locale.ROOT, "%.1f", currentSigma(settings, kind)) + " sigma).");
            }
        }

        // Verification null pass at the effective chosen thresholds, all kinds enabled for measurement.
        CameraSettings verify = settings.copy();
        verify.streaksEnabled = true;
        verify.streakTracksEnabled = true;
        verify.dottedTrailsEnabled = true;
        verify.pointFlashesEnabled = true;
        verify.streakSigma = chosen.get("STREAK");
        verify.streakTrackSigma = chosen.get("STREAK_TRACK");
        verify.dottedTrailSigma = chosen.get("DOTTED_TRAIL");
        verify.pointFlashSigma = chosen.get("POINT_FLASH");
        verify.maxEventsPerFrame = Integer.MAX_VALUE;
        Map<String, Integer> nullCounts = new LinkedHashMap<>();
        Map<String, Double> nullRates = new LinkedHashMap<>();
        for (String kind : TransientAutoTuneResult.KINDS) { nullCounts.put(kind, 0); nullRates.put(kind, 0.0); }
        if (!accepted.isEmpty()) {
            List<CameraEvent> verified = new ArrayList<>();
            for (AcceptedBlock b : accepted) {
                verified.addAll(detectNull(inventory, screening, verify, b.block.startFrame, b.nullPixels));
            }
            for (CameraEvent e : verified) nullCounts.merge(kindName(e.kind), 1, Integer::sum);
            for (String kind : TransientAutoTuneResult.KINDS) {
                nullRates.put(kind, sampledHours > 0 ? nullCounts.get(kind) / sampledHours : 0.0);
            }
        }
        // Release null pixels before the injection pass.
        accepted.replaceAll(b -> new AcceptedBlock(b.block, Collections.emptyList(), b.broadEvents));

        Map<String, Map<String, Integer>> injected = emptyInjectionMap();
        Map<String, Map<String, Integer>> recovered = emptyInjectionMap();
        Map<String, Map<String, Integer>> mergedWithReal = emptyInjectionMap();
        Map<String, Map<String, Integer>> wrongKind = emptyInjectionMap();
        Map<String, Map<String, Integer>> missed = emptyInjectionMap();
        boolean sensitivityMeasured = false;
        if (request.measureSensitivity) {
            if (!accepted.isEmpty()) {
                sensitivityMeasured = measureInjection(inventory, screening, settings, chosen, request, accepted,
                        injected, recovered, mergedWithReal, wrongKind, missed, notes, progress);
            } else {
                notes.add("Sensitivity not measured: no clean sample blocks.");
            }
        } else {
            notes.add("Sensitivity not measured (disabled).");
        }
        Map<String, Double> estimated = profileNullRates.getOrDefault(level.name(), new LinkedHashMap<>());
        progress(progress, "Auto-Tune finished in " + String.format(Locale.ROOT, "%.1f",
                (System.currentTimeMillis() - started) / 1000.0) + " s");
        return new TransientAutoTuneResult(level, pointTarget, total, poorFrames, sampledFrames, sampledHours,
                rejected, blocks, chosen, nullRates, nullCounts, estimated, profileSigmas, profileNullRates,
                profileTargets, injected, recovered, mergedWithReal, wrongKind, missed, sensitivityMeasured, notes);
    }

    private static double levelTarget(AutoTuneProfile profile) {
        return LEVEL_TARGETS[profile.ordinal()];
    }

    private static String kindName(CameraEventKind kind) {
        return kind.name();
    }

    private static double currentSigma(CameraSettings settings, String kind) {
        switch (kind) {
            case "STREAK": return settings.streakSigma;
            case "STREAK_TRACK": return settings.streakTrackSigma;
            case "DOTTED_TRAIL": return settings.dottedTrailSigma;
            default: return settings.pointFlashSigma;
        }
    }

    private static boolean override(TransientRequest request, CameraSettings settings, String kind) {
        switch (kind) {
            case "STREAK": return request.overrideStreakSigma;
            case "STREAK_TRACK": return request.overrideStreakTrackSigma;
            case "DOTTED_TRAIL": return request.overrideDottedTrailSigma;
            default: return request.overridePointFlashSigma;
        }
    }

    /** Frames in one sample block: twice the rolling window less one, 5 to 45, at most the night's frames. */
    static int blockFrameCount(TransientInventory inventory, CameraSettings settings, int total) {
        // Enough consecutive frames for every target in the block to have its full +/- rolling window.
        int needed = 2 * Math.max(1, settings.maxWindowFrames) - 1;
        int block = Math.max(5, Math.min(45, needed));
        if (total > 0 && total < block) block = total;
        return Math.max(1, block);
    }

    /** Returns the median sky and star count of screening-clean frames: {sky, stars}. */
    private static double[] nightReference(CameraScreeningResult screening, TransientInventory inventory) {
        List<Double> skies = new ArrayList<>();
        List<Double> stars = new ArrayList<>();
        for (int i = 0; i < inventory.frames.size(); i++) {
            FrameCondition c = screening.conditionFor(i);
            if (c == null || TransientConditions.isPoor(c)) continue;
            skies.add(c.skyMedian);
            stars.add((double) c.starCount);
        }
        if (skies.isEmpty()) return new double[]{Double.MAX_VALUE, 0.0};
        Collections.sort(skies);
        Collections.sort(stars);
        double sky = skies.size() % 2 == 1 ? skies.get(skies.size() / 2)
                : 0.5 * (skies.get(skies.size() / 2 - 1) + skies.get(skies.size() / 2));
        double star = stars.size() % 2 == 1 ? stars.get(stars.size() / 2)
                : 0.5 * (stars.get(stars.size() / 2 - 1) + stars.get(stars.size() / 2));
        return new double[]{sky, star};
    }

    private static List<Candidate> candidateBlocks(List<int[]> runs, int blockFrames) {
        List<Candidate> candidates = new ArrayList<>();
        for (int[] run : runs) {
            int len = run[1] - run[0] + 1;
            if (len <= blockFrames) {
                if (len >= 2 || len == 1) candidates.add(new Candidate(run[0], run[1]));
            } else {
                int span = len - blockFrames;
                int m = Math.min(12, span + 1);
                Set<Integer> seen = new HashSet<>();
                for (int k = 0; k < m; k++) {
                    int start = run[0] + (int) Math.round(k * span / (double) Math.max(1, m - 1));
                    if (seen.add(start)) candidates.add(new Candidate(start, start + blockFrames - 1));
                }
            }
        }
        candidates.sort((a, b) -> Integer.compare(a.start, b.start));
        return candidates;
    }

    private static boolean overlaps(Candidate c, List<AcceptedBlock> accepted) {
        for (AcceptedBlock b : accepted) {
            if (c.start <= b.block.endFrame && c.end >= b.block.startFrame) return true;
        }
        return false;
    }

    private static Block makeBlock(TransientInventory inventory, int start, int end) {
        int count = end - start + 1;
        long first = inventory.frames.get(start).timestampMillis;
        long last = inventory.frames.get(end).timestampMillis;
        double cadence = inventory.medianCadenceSeconds > 0 ? inventory.medianCadenceSeconds * 1000.0 : 1000.0;
        double span = count == 1 ? Math.max(cadence, inventory.frames.get(start).exposureMillis)
                : (last - first) + cadence;
        return new Block(start, end, count, Math.max(1.0, span) / 3_600_000.0);
    }

    /**
     * Computes negated-residual null pixels for every frame of a consecutive block using the
     * detector's rolling-median window rules.
     */
    private static List<short[][]> computeNullPixels(TransientInventory inventory, CameraScreeningResult screening,
                                                     CameraSettings settings, int start, int end) throws IOException {
        int n = end - start + 1;
        List<short[][]> pixels = new ArrayList<>(n);
        double[] sky = new double[n];
        double[] times = new double[n];
        for (int k = 0; k < n; k++) {
            checkCancelled();
            TransientFrameInfo info = inventory.frames.get(start + k);
            short[][] px = TransientImageReader.readGray(info);
            pixels.add(px);
            FrameCondition c = screening.conditionFor(start + k);
            sky[k] = c != null ? c.skyMedian : medianSky(px);
            times[k] = info.timestampMillis;
        }
        int height = pixels.get(0).length;
        int width = pixels.get(0)[0].length;
        long half = Math.round(settings.rollingWindowSeconds * 1000.0);
        List<short[][]> out = new ArrayList<>(n);
        for (int target = 0; target < n; target++) {
            checkCancelled();
            int globalIndex = start + target;
            SegmentModel segment = screening.segmentFor(globalIndex);
            FrameCondition tc = screening.conditionFor(globalIndex);
            List<Integer> candidates = new ArrayList<>();
            for (int j = 0; j < n; j++) {
                if (j != target && pixels.get(j).length != height) continue;
                if (Math.abs(times[j] - times[target]) > half) continue;
                if (screening.segmentFor(start + j) != segment) continue;
                if (j != target) {
                    FrameCondition c = screening.conditionFor(start + j);
                    if (c != null && (c.has(ConditionFlag.SKY_LEVEL_HIGH)
                            || c.has(ConditionFlag.NOISE_HIGH) || c.has(ConditionFlag.STAR_COUNT_DROP))) continue;
                }
                candidates.add(j);
            }
            if (candidates.isEmpty()) candidates.add(target);
            candidates.sort((a, b) -> Double.compare(times[a], times[b]));
            List<Integer> selected = selectWindow(candidates, target, times, settings.maxWindowFrames);
            int wn = selected.size();
            int targetSky = (int) Math.round(sky[target]);
            int[] offsets = new int[wn];
            for (int i = 0; i < wn; i++) offsets[i] = (int) Math.round(sky[selected.get(i)]) - targetSky;
            short[][] targetPx = pixels.get(target);
            short[][] nullPx = new short[height][width];
            int[] vals = new int[wn];
            for (int y = 0; y < height; y++) {
                if ((y & 31) == 0) checkCancelled();
                short[] row = nullPx[y];
                short[] trow = targetPx[y];
                for (int x = 0; x < width; x++) {
                    for (int i = 0; i < wn; i++) vals[i] = pixels.get(selected.get(i))[y][x] - offsets[i];
                    Arrays.sort(vals, 0, wn);
                    int med = (wn & 1) == 1 ? vals[wn / 2] : (int) Math.round(0.5 * (vals[wn / 2 - 1] + vals[wn / 2]));
                    int res = trow[x] - med;
                    if (segment != null && segment.isExcluded(x, y)) res = 0;
                    row[x] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, -res));
                }
            }
            out.add(nullPx);
        }
        return out;
    }

    private static List<Integer> selectWindow(List<Integer> candidates, int target, double[] times, int max) {
        if (candidates.size() <= max || max < 1) return new ArrayList<>(candidates);
        List<Integer> out = new ArrayList<>();
        int n = candidates.size();
        for (int k = 0; k < max; k++) {
            int idx = (int) Math.round(k * (n - 1) / (double) (max - 1));
            int v = candidates.get(idx);
            if (!out.contains(v)) out.add(v);
        }
        if (!out.contains(target)) {
            int replace = 0;
            double best = Double.MAX_VALUE;
            for (int i = 0; i < out.size(); i++) {
                double d = Math.abs(times[out.get(i)] - times[target]);
                if (d < best) { best = d; replace = i; }
            }
            out.set(replace, target);
            out.sort((a, b) -> Double.compare(times[a], times[b]));
        }
        return out;
    }

    private static double medianSky(short[][] pixels) {
        int[] hist = new int[65536];
        int count = 0;
        for (short[] row : pixels) {
            for (short v : row) { hist[(v & 0xFFFF)]++; count++; }
        }
        int target = count / 2, cum = 0;
        for (int i = 0; i < hist.length; i++) {
            cum += hist[i];
            if (cum >= target) return (short) i;
        }
        return 0.0;
    }

    private static List<CameraEvent> detectNull(TransientInventory inventory, CameraScreeningResult screening,
                                                CameraSettings settings, int start, List<short[][]> nullPixels) {
        CameraScreeningResult nullScreen = new CameraScreeningResult(Collections.emptyList(), screening.segments(), 0);
        CameraDetector detector = new CameraDetector(nullScreen, settings);
        List<CameraEvent> events = new ArrayList<>();
        for (int i = 0; i < nullPixels.size(); i++) {
            checkCancelled();
            TransientFrameInfo info = inventory.frames.get(start + i);
            CameraFrame frame = new CameraFrame(start + i, info.fileName, info.timestampMillis, info.exposureMillis,
                    nullPixels.get(i));
            events.addAll(detector.accept(frame));
        }
        events.addAll(detector.finish());
        return events;
    }

    private static Map<String, Map<String, Integer>> emptyInjectionMap() {
        Map<String, Map<String, Integer>> out = new LinkedHashMap<>();
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            Map<String, Integer> row = new LinkedHashMap<>();
            for (double amp : AMPLITUDES) row.put(amplitudeKey(amp), 0);
            out.put(type, row);
        }
        return out;
    }

    private static String amplitudeKey(double amp) {
        return String.format(Locale.ROOT, "%.0f", amp);
    }

    /**
     * Injects synthetic meteors, two-frame tracks and point flashes into copies of sampled frames in
     * isolated time slots until {@link #INJECTIONS_PER_KIND_LEVEL} objects per kind and brightness
     * are placed, then classifies each by segment containment and event category.
     */
    private static boolean measureInjection(TransientInventory inventory, CameraScreeningResult screening,
                                         CameraSettings settings, Map<String, Double> chosen, TransientRequest request,
                                         List<AcceptedBlock> accepted, Map<String, Map<String, Integer>> injected,
                                         Map<String, Map<String, Integer>> recovered,
                                         Map<String, Map<String, Integer>> mergedWithReal,
                                         Map<String, Map<String, Integer>> wrongKind,
                                         Map<String, Map<String, Integer>> missed, List<String> notes,
                                         TransientProgress progress)
            throws IOException {
        progress.begin(TransientProgress.Stage.SENSITIVITY);
        CameraSettings sens = settings.copy();
        sens.streaksEnabled = true;
        sens.streakTracksEnabled = true;
        sens.dottedTrailsEnabled = true;
        sens.pointFlashesEnabled = true;
        sens.streakSigma = override(request, settings, "STREAK") ? settings.streakSigma : chosen.get("STREAK");
        sens.streakTrackSigma = override(request, settings, "STREAK_TRACK") ? settings.streakTrackSigma
                : chosen.get("STREAK_TRACK");
        sens.dottedTrailSigma = override(request, settings, "DOTTED_TRAIL") ? settings.dottedTrailSigma
                : chosen.get("DOTTED_TRAIL");
        sens.pointFlashSigma = override(request, settings, "POINT_FLASH") ? settings.pointFlashSigma
                : chosen.get("POINT_FLASH");
        sens.maxEventsPerFrame = Integer.MAX_VALUE;
        List<InjectionCase> cases = new ArrayList<>();
        int id = 0;
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            for (double amp : AMPLITUDES) {
                String key = amplitudeKey(amp);
                for (int rep = 0; rep < INJECTIONS_PER_KIND_LEVEL; rep++) {
                    cases.add(new InjectionCase(id++, type, amp, key));
                }
            }
        }
        Collections.shuffle(cases, new Random(INJECTION_SEED));
        if (accepted.isEmpty()) {
            notes.add("No clean sample blocks for the injection sensitivity test.");
            return false;
        }
        List<AcceptedBlock> use = new ArrayList<>(accepted);
        int width = 0, height = 0, frames = 0;
        for (AcceptedBlock ab : accepted) {
            frames += ab.block.frameCount;
            if (width == 0 && !inventory.frames.isEmpty()) {
                TransientFrameInfo info = inventory.frames.get(ab.block.startFrame);
                width = info.width;
                height = info.height;
            }
        }
        long fullEstimate = injectionHeapBytes(frames, width, height);
        Runtime runtime = Runtime.getRuntime();
        long freeHeap = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
        long reserve = Math.max(384L * 1024L * 1024L, (long) (freeHeap * 0.25));
        if (fullEstimate > freeHeap - reserve) {
            // Detection and the null pass leave dead objects behind; collect once before reducing blocks.
            System.gc();
            freeHeap = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
            reserve = Math.max(384L * 1024L * 1024L, (long) (freeHeap * 0.25));
        }
        while (!use.isEmpty() && injectionHeapBytes(frames, width, height) > freeHeap - reserve) {
            AcceptedBlock removed = use.remove(use.size() - 1);
            frames -= removed.block.frameCount;
        }
        if (use.isEmpty()) {
            notes.add(sensitivitySkippedNote(accepted.size(), fullEstimate, freeHeap, reserve));
            return false;
        }
        if (use.size() < accepted.size()) {
            notes.add(sensitivityTrimNote(use.size(), accepted.size(), fullEstimate, freeHeap, reserve));
        }
        List<BlockInjector> injectors = new ArrayList<>();
        for (AcceptedBlock ab : use) injectors.add(new BlockInjector(ab, inventory));
        CancellationToken token = CancellationScope.current();
        RunPreviewSink pictures = RunPreviewScope.currentSink();
        int threads = Math.min(3, injectors.size());
        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "autotune-injection");
            t.setDaemon(true);
            return t;
        });
        List<InjectionCase> pending = cases;
        int pass = 0;
        int totalPlaced = 0;
        try {
            while (!pending.isEmpty()) {
                CancellationScope.check();
                pass++;
                final int passNo = pass;
                List<List<InjectionCase>> assigned = new ArrayList<>();
                for (int b = 0; b < injectors.size(); b++) assigned.add(new ArrayList<>());
                for (int i = 0; i < pending.size(); i++) assigned.get(i % injectors.size()).add(pending.get(i));
                List<Future<PassResult>> futures = new ArrayList<>();
                for (int b = 0; b < injectors.size(); b++) {
                    final BlockInjector bi = injectors.get(b);
                    final List<InjectionCase> part = assigned.get(b);
                    futures.add(pool.submit(() -> runBlockPass(bi, part, passNo, screening, sens, token, pictures)));
                }
                List<InjectionCase> leftover = new ArrayList<>();
                int placedThis = 0;
                for (Future<PassResult> f : futures) {
                    PassResult pr;
                    try {
                        pr = f.get();
                    } catch (ExecutionException ef) {
                        Throwable cause = ef.getCause();
                        if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                        if (cause instanceof Error) throw (Error) cause;
                        throw new IOException("Injection sensitivity measurement failed", cause);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Injection sensitivity measurement interrupted", ie);
                    }
                    leftover.addAll(pr.leftover);
                    placedThis += pr.results.size();
                    for (InjectionResult ir : pr.results) {
                        String type = ir.sample.type, key = ir.sample.amplitudeKey;
                        injected.get(type).merge(key, 1, Integer::sum);
                        if (ir.outcome == InjectionOutcome.RECOVERED) recovered.get(type).merge(key, 1, Integer::sum);
                        else if (ir.outcome == InjectionOutcome.MERGED_WITH_REAL)
                            mergedWithReal.get(type).merge(key, 1, Integer::sum);
                        else if (ir.outcome == InjectionOutcome.WRONG_KIND)
                            wrongKind.get(type).merge(key, 1, Integer::sum);
                        else missed.get(type).merge(key, 1, Integer::sum);
                    }
                }
                pending = leftover;
                pending.sort(Comparator.comparingInt(c -> c.id));
                totalPlaced += placedThis;
                if (placedThis == 0) {
                    notes.add("Injection sensitivity: placed " + totalPlaced + " of " + cases.size()
                            + " synthetic objects; " + pending.size()
                            + " could not be placed in a clear site/time slot.");
                    break;
                }
                progress.step(cases.size() - pending.size(), cases.size());
                progress.accept("Sensitivity pass " + pass + ": "
                        + (cases.size() - pending.size()) + " of " + cases.size() + " injections placed");
            }
        } finally {
            pool.shutdownNow();
        }
        int totalInjected = 0;
        for (Map<String, Integer> row : injected.values()) for (int v : row.values()) totalInjected += v;
        notes.add("Injection sensitivity: " + totalInjected + " synthetic objects placed ("
                + INJECTIONS_PER_KIND_LEVEL + " per kind and brightness); recovery requires the event line to cover "
                + "at least 50 % of the injected segment within 2 px and the right category (single-frame STREAK for "
                + "meteors, multi-frame STREAK_TRACK containing both injected frames for satellites, POINT_FLASH for "
                + "point flashes). Failures: found but merged with a real object " + mergedWithReal
                + "; found as the wrong kind " + wrongKind + "; missed " + missed + ".");
        if (totalInjected < cases.size()) {
            notes.add("Injection placed " + totalInjected + " of " + cases.size()
                    + " synthetic objects (no clear site or too few sampled frames).");
        }
        return true;
    }

    /** Report note when only some clean blocks fit the available heap. */
    static String sensitivityTrimNote(int usedBlocks, int totalBlocks, long fullEstimate, long freeHeap, long reserve) {
        return "Sensitivity measured with " + usedBlocks + " of " + totalBlocks
                + " clean blocks to fit the available heap (all " + totalBlocks + " need about "
                + gb(fullEstimate) + "; " + gb(freeHeap) + " free, " + gb(reserve) + " kept in reserve).";
    }

    /** Report note when not even one clean block fits the available heap. */
    static String sensitivitySkippedNote(int totalBlocks, long fullEstimate, long freeHeap, long reserve) {
        return "Sensitivity not measured: all " + totalBlocks + " clean blocks need about "
                + gb(fullEstimate) + "; " + gb(freeHeap) + " free, " + gb(reserve) + " kept in reserve.";
    }

    /** Estimated live heap for the sensitivity blocks: original frames plus half as many injected copies. */
    static long injectionHeapBytes(int frames, int width, int height) {
        if (frames <= 0 || width <= 0 || height <= 0) return 0L;
        long frameBytes = (long) width * height * 2L;
        return (frames + frames / 2L) * frameBytes;
    }

    private static String gb(long bytes) {
        return String.format(Locale.ROOT, "%.2f GB", bytes / 1e9);
    }

    private static PassResult runBlockPass(BlockInjector bi, List<InjectionCase> cases, int pass,
                                           CameraScreeningResult screening, CameraSettings sens,
                                           CancellationToken token, RunPreviewSink pictures) throws IOException {
        try (CancellationScope scope = CancellationScope.open(token)) {
            int n = bi.n;
            boolean[] used = new boolean[n];
            List<short[][]> copies = new ArrayList<>(Collections.nCopies(n, null));
            List<Injection> placed = new ArrayList<>();
            List<InjectionCase> leftover = new ArrayList<>();
            for (InjectionCase c : cases) {
                CancellationScope.check();
                int occ = c.type.equals("satellite") ? 2 : 1;
                List<Integer> slots = freeStarts(used, n, occ);
                if (slots.isEmpty()) {
                    leftover.add(c);
                    continue;
                }
                Injection placedOne = null;
                for (int f : slots) {
                    long seed = INJECTION_SEED ^ (c.id * 0x9E3779B97F4A7C15L)
                            ^ ((long) pass * 0xBF58476D1CE4E5B9L) ^ ((long) f * 0x94D049BB133111EBL);
                    Injection inj = tryPlaceRandom(c, bi, f, screening, new Random(seed));
                    if (inj != null) {
                        for (int k = f; k < f + occ; k++) used[k] = true;
                        injectPixels(inj, bi, copies, screening);
                        placed.add(inj);
                        placedOne = inj;
                        break;
                    }
                }
                if (placedOne == null) leftover.add(c);
            }
            if (placed.isEmpty()) return new PassResult(leftover, Collections.emptyList());
            CameraDetector detector = new CameraDetector(screening, sens);
            List<CameraEvent> events = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                CancellationScope.check();
                TransientFrameInfo info = bi.inventory.frames.get(bi.start + k);
                short[][] px = copies.get(k) != null ? copies.get(k) : bi.original.get(k);
                events.addAll(detector.accept(new CameraFrame(bi.start + k, info.fileName, info.timestampMillis,
                        info.exposureMillis, px)));
            }
            events.addAll(detector.finish());
            List<InjectionResult> results = new ArrayList<>();
            for (Injection inj : placed) results.add(new InjectionResult(inj.sample, classify(inj, events)));
            if (pictures != null) {
                int shown = Math.floorMod(pass, placed.size());
                Injection inj = placed.get(shown);
                offerInjectionPicture(pictures, inj, results.get(shown).outcome, copies.get(inj.firstFrame - bi.start),
                        pass);
            }
            return new PassResult(leftover, results);
        }
    }

    /**
     * Offers the live view a cut-out of one injected object in its first frame, ringed green when the detector found
     * it as the right kind, amber when found as another kind or merged with a real object, and red when missed.
     */
    private static void offerInjectionPicture(RunPreviewSink pictures, Injection inj, InjectionOutcome outcome,
                                              short[][] frame, int pass) {
        if (frame == null) return;
        boolean point = inj.sample.type.equals("point_flash");
        double x = point ? inj.x : inj.x + inj.ux * inj.length / 2.0;
        double y = point ? inj.y : inj.y + inj.uy * inj.length / 2.0;
        double radius = point ? 10.0 : inj.length / 2.0 + 10.0;
        Color color = switch (outcome) {
            case RECOVERED -> TransientLivePictures.FOUND;
            case MISSED -> TransientLivePictures.MISSED;
            default -> TransientLivePictures.OTHER;
        };
        String kind = switch (inj.sample.type) {
            case "meteor" -> "synthetic meteor";
            case "satellite" -> "synthetic satellite track (first frame)";
            default -> "synthetic point flash";
        };
        String result = switch (outcome) {
            case RECOVERED -> "found";
            case MERGED_WITH_REAL -> "found, merged with a real object";
            case WRONG_KIND -> "found as another kind";
            case MISSED -> "missed";
        };
        TransientLivePictures.offerRing(pictures, frame, x, y, radius, color, "Sensitivity pass " + pass + " · frame "
                + (inj.firstFrame + 1) + " · " + kind + " at " + inj.sample.amplitudeKey + " sigma · " + result);
    }

    private static List<Integer> freeStarts(boolean[] used, int n, int occ) {
        List<Integer> out = new ArrayList<>();
        for (int f = 0; f + occ <= n; f++) {
            boolean ok = true;
            for (int p = f; p < f + occ && ok; p++) {
                for (int q = Math.max(0, p - 2); q <= Math.min(n - 1, p + 2); q++) {
                    if (used[q]) {
                        ok = false;
                        break;
                    }
                }
            }
            if (ok) out.add(f);
        }
        return out;
    }

    private static Injection tryPlaceRandom(InjectionCase c, BlockInjector bi, int framePos,
                                            CameraScreeningResult screening, Random rng) {
        int n = bi.n, w = bi.width, h = bi.height;
        int firstFrame = bi.start + framePos;
        short[][] first = bi.original.get(framePos);
        if (c.type.equals("point_flash")) {
            for (int attempt = 0; attempt < INJECT_ATTEMPTS; attempt++) {
                double cx = INJECT_BORDER + rng.nextDouble() * (w - 2.0 * INJECT_BORDER);
                double cy = INJECT_BORDER + rng.nextDouble() * (h - 2.0 * INJECT_BORDER);
                if (clearPoint(first, cx, cy, screening, firstFrame)) {
                    return new Injection(c, firstFrame, -1, cx, cy, 0.0, 0.0, 0.0, 0.0, 0.0);
                }
            }
            return null;
        }
        if (c.type.equals("satellite") && framePos + 1 >= n) return null;
        double minDim = Math.min(w, h);
        double maxLength = Math.min(70.0, Math.max(24.0, minDim * 0.30));
        double length = maxLength > 24.0 ? 24.0 + rng.nextDouble() * (maxLength - 24.0) : maxLength;
        double separation = 0.0;
        if (c.type.equals("satellite")) {
            separation = length * bi.cadence / bi.exposure;
            if (separation > minDim * 0.45) separation = minDim * 0.45;
        }
        for (int attempt = 0; attempt < INJECT_ATTEMPTS; attempt++) {
            double angle = rng.nextDouble() * Math.PI * 2.0;
            double ux = Math.cos(angle), uy = Math.sin(angle);
            double x0 = INJECT_BORDER + rng.nextDouble() * (w - 2.0 * INJECT_BORDER);
            double y0 = INJECT_BORDER + rng.nextDouble() * (h - 2.0 * INJECT_BORDER);
            double x1 = x0 + ux * length, y1 = y0 + uy * length;
            if (!clearBox(first, x0, y0, x1, y1, screening, firstFrame)) continue;
            if (c.type.equals("meteor")) {
                return new Injection(c, firstFrame, -1, x0, y0, ux, uy, length, 0.0, 0.0);
            }
            double sx = x0 + ux * separation, sy = y0 + uy * separation;
            double ex = sx + ux * length, ey = sy + uy * length;
            short[][] second = bi.original.get(framePos + 1);
            if (!clearBox(second, sx, sy, ex, ey, screening, firstFrame + 1)) continue;
            return new Injection(c, firstFrame, firstFrame + 1, x0, y0, ux, uy, length, sx, sy);
        }
        return null;
    }

    private static void injectPixels(Injection inj, BlockInjector bi, List<short[][]> copies,
                                     CameraScreeningResult screening) {
        int framePos = inj.firstFrame - bi.start;
        ensureCopy(copies, bi.original, framePos);
        double noise = frameNoise(screening, inj.firstFrame);
        double amp = inj.sample.amplitudeSigma * noise;
        if (inj.sample.type.equals("point_flash")) {
            addGaussian(copies.get(framePos), inj.x, inj.y, amp, 1.0);
            return;
        }
        addStreak(copies.get(framePos), inj.x, inj.y, inj.x + inj.ux * inj.length,
                inj.y + inj.uy * inj.length, amp, 1.0);
        if (inj.secondFrame >= 0) {
            int secondPos = inj.secondFrame - bi.start;
            ensureCopy(copies, bi.original, secondPos);
            double noise2 = frameNoise(screening, inj.secondFrame);
            addStreak(copies.get(secondPos), inj.secondX, inj.secondY,
                    inj.secondX + inj.ux * inj.length, inj.secondY + inj.uy * inj.length,
                    inj.sample.amplitudeSigma * noise2, 1.0);
        }
    }

    private static InjectionOutcome classify(Injection inj, List<CameraEvent> events) {
        double ax = inj.x, ay = inj.y;
        double bx = inj.x + inj.ux * inj.length, by = inj.y + inj.uy * inj.length;
        double cx = inj.secondX, cy = inj.secondY;
        double dx = inj.secondX + inj.ux * inj.length, dy = inj.secondY + inj.uy * inj.length;
        boolean anyCovering = false, anyMerged = false, anyRightPure = false;
        for (CameraEvent e : events) {
            boolean frameHit = containsFrame(e, inj.firstFrame)
                    || (inj.secondFrame >= 0 && containsFrame(e, inj.secondFrame));
            if (!frameHit) continue;
            double cov1 = segmentCoverage(e, ax, ay, bx, by);
            double cov2 = inj.secondFrame >= 0 ? segmentCoverage(e, cx, cy, dx, dy) : 0.0;
            boolean covers = inj.sample.type.equals("satellite") ? (cov1 >= 0.5 || cov2 >= 0.5) : cov1 >= 0.5;
            if (!covers) continue;
            anyCovering = true;
            boolean right;
            if (inj.sample.type.equals("meteor")) {
                right = e.kind == CameraEventKind.STREAK && containsFrame(e, inj.firstFrame);
            } else if (inj.sample.type.equals("satellite")) {
                right = e.kind == CameraEventKind.STREAK_TRACK && containsFrame(e, inj.firstFrame)
                        && containsFrame(e, inj.secondFrame) && cov1 >= 0.5 && cov2 >= 0.5;
            } else {
                right = e.kind == CameraEventKind.POINT_FLASH && containsFrame(e, inj.firstFrame);
            }
            boolean merged = mergedWithReal(e, inj);
            if (merged) anyMerged = true;
            if (right && !merged) anyRightPure = true;
        }
        if (anyRightPure) return InjectionOutcome.RECOVERED;
        if (anyMerged) return InjectionOutcome.MERGED_WITH_REAL;
        if (anyCovering) return InjectionOutcome.WRONG_KIND;
        return InjectionOutcome.MISSED;
    }

    private static boolean containsFrame(CameraEvent e, int frame) {
        for (int f : e.frameIndices) if (f == frame) return true;
        return false;
    }

    private static boolean mergedWithReal(CameraEvent e, Injection inj) {
        if (inj.sample.type.equals("satellite")) {
            for (int f : e.frameIndices) {
                if (f != inj.firstFrame && f != inj.secondFrame) return true;
            }
            double sep = Math.hypot(inj.secondX - inj.x, inj.secondY - inj.y);
            double expected = sep + inj.length;
            double tol = Math.max(10.0, 0.25 * expected);
            return e.length > expected + tol;
        }
        for (int f : e.frameIndices) if (f != inj.firstFrame) return true;
        if (inj.sample.type.equals("meteor")) {
            double tol = Math.max(8.0, 0.25 * inj.length);
            return e.length > inj.length + tol;
        }
        return false;
    }

    /** Fraction of the segment within 2 px of the event line segment. */
    private static double segmentCoverage(CameraEvent e, double x0, double y0, double x1, double y1) {
        int samples = 100;
        int covered = 0;
        for (int i = 0; i <= samples; i++) {
            double t = i / (double) samples;
            double px = x0 + (x1 - x0) * t, py = y0 + (y1 - y0) * t;
            if (pointSegmentDistance(px, py, e.x1, e.y1, e.x2, e.y2) <= 2.0) covered++;
        }
        return covered / (samples + 1.0);
    }

    private static double pointSegmentDistance(double px, double py, double x1, double y1,
                                               double x2, double y2) {
        double dx = x2 - x1, dy = y2 - y1;
        double len2 = dx * dx + dy * dy;
        if (len2 <= 1e-12) return Math.hypot(px - x1, py - y1);
        double t = ((px - x1) * dx + (py - y1) * dy) / len2;
        t = Math.max(0.0, Math.min(1.0, t));
        return Math.hypot(px - (x1 + t * dx), py - (y1 + t * dy));
    }

    private static void ensureCopy(List<short[][]> copies, List<short[][]> original, int k) {
        if (copies.get(k) == null) {
            short[][] src = original.get(k);
            short[][] copy = new short[src.length][];
            for (int y = 0; y < src.length; y++) copy[y] = src[y].clone();
            copies.set(k, copy);
        }
    }

    private static double frameNoise(CameraScreeningResult screening, int frameIndex) {
        FrameCondition c = screening.conditionFor(frameIndex);
        if (c != null && c.skyNoise > 0) return c.skyNoise;
        return AMP_DEFAULT_NOISE;
    }

    private static double frameSky(CameraScreeningResult screening, int frameIndex) {
        FrameCondition c = screening.conditionFor(frameIndex);
        return c != null ? c.skyMedian : 0.0;
    }

    private static double frameNoiseValue(CameraScreeningResult screening, int frameIndex) {
        return frameNoise(screening, frameIndex);
    }

    private static boolean clearPoint(short[][] px, double cx, double cy, CameraScreeningResult screening,
                                      int frameIndex) {
        SegmentModel seg = screening.segmentFor(frameIndex);
        if (seg == null || TransientConditions.isPoor(screening, frameIndex)) return false;
        int r = 7;
        int x0 = (int) Math.max(0, Math.floor(cx) - r), x1 = (int) Math.min(px[0].length - 1, Math.ceil(cx) + r);
        int y0 = (int) Math.max(0, Math.floor(cy) - r), y1 = (int) Math.min(px.length - 1, Math.ceil(cy) + r);
        if (x0 <= 25 || y0 <= 25 || x1 >= px[0].length - 26 || y1 >= px.length - 26) return false;
        for (int y = y0; y <= y1; y += 2) {
            for (int x = x0; x <= x1; x += 2) {
                if (seg.isExcluded(x, y)) return false;
            }
        }
        double sky = frameSky(screening, frameIndex), noise = frameNoiseValue(screening, frameIndex);
        double limit = sky + 5.0 * noise;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) if (px[y][x] > limit) return false;
        }
        return true;
    }

    private static int boxPeakPoint(short[][] px, double cx, double cy, CameraScreeningResult screening, int fi) {
        int r = 7;
        int x0 = (int) Math.max(0, Math.floor(cx) - r), x1 = (int) Math.min(px[0].length - 1, Math.ceil(cx) + r);
        int y0 = (int) Math.max(0, Math.floor(cy) - r), y1 = (int) Math.min(px.length - 1, Math.ceil(cy) + r);
        double sky = frameSky(screening, fi); int peak = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) peak = Math.max(peak, (int) Math.round(px[y][x] - sky));
        return peak;
    }

    private static boolean clearBox(short[][] px, double x0, double y0, double x1, double y1,
                                    CameraScreeningResult screening, int frameIndex) {
        SegmentModel seg = screening.segmentFor(frameIndex);
        if (seg == null || TransientConditions.isPoor(screening, frameIndex)) return false;
        double sky = frameSky(screening, frameIndex), noise = frameNoiseValue(screening, frameIndex);
        int height = px.length, width = px[0].length;
        double limit = sky + 5.0 * noise;
        int samples = Math.max(3, (int) Math.ceil(Math.hypot(x1 - x0, y1 - y0) / 8.0));
        for (int s = 0; s <= samples; s++) {
            double t = s / (double) samples;
            double sx = x0 + (x1 - x0) * t, sy = y0 + (y1 - y0) * t;
            int ix = (int) Math.round(sx), iy = (int) Math.round(sy);
            if (ix < 26 || iy < 26 || ix >= width - 26 || iy >= height - 26) return false;
            if (seg.isExcluded(ix, iy)) return false;
            for (int dy = -4; dy <= 4; dy++) {
                int yy = Math.max(0, Math.min(height - 1, iy + dy));
                for (int dx = -4; dx <= 4; dx++) {
                    int xx = Math.max(0, Math.min(width - 1, ix + dx));
                    if (seg.isExcluded(xx, yy)) return false;
                    if (px[yy][xx] > limit) return false;
                }
            }
        }
        return true;
    }

    private static int boxPeak(short[][] px, double x0, double y0, double x1, double y1,
                               CameraScreeningResult screening, int frameIndex) {
        double sky = frameSky(screening, frameIndex);
        int height = px.length, width = px[0].length;
        int samples = Math.max(3, (int) Math.ceil(Math.hypot(x1 - x0, y1 - y0) / 8.0));
        int peak = 0;
        for (int s = 0; s <= samples; s++) {
            double t = s / (double) samples;
            int ix = (int) Math.round(x0 + (x1 - x0) * t), iy = (int) Math.round(y0 + (y1 - y0) * t);
            for (int dy = -4; dy <= 4; dy++) {
                int yy = Math.max(0, Math.min(height - 1, iy + dy));
                for (int dx = -4; dx <= 4; dx++) {
                    int xx = Math.max(0, Math.min(width - 1, ix + dx));
                    peak = Math.max(peak, (int) Math.round(px[yy][xx] - sky));
                }
            }
        }
        return peak;
    }

    private static void addGaussian(short[][] px, double cx, double cy, double amp, double sigma) {
        int r = (int) Math.ceil(4 * sigma) + 2;
        int h = px.length, w = px[0].length;
        int x0 = Math.max(0, (int) Math.floor(cx) - r), x1 = Math.min(w - 1, (int) Math.ceil(cx) + r);
        int y0 = Math.max(0, (int) Math.floor(cy) - r), y1 = Math.min(h - 1, (int) Math.ceil(cy) + r);
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            double dx = x - cx, dy = y - cy;
            double v = amp * Math.exp(-(dx * dx + dy * dy) / (2 * sigma * sigma));
            px[y][x] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, px[y][x] + v));
        }
    }

    private static void addStreak(short[][] px, double x0, double y0, double x1, double y1, double amp, double sig) {
        double len = Math.hypot(x1 - x0, y1 - y0);
        if (!(len > 0)) return;
        double ux = (x1 - x0) / len, uy = (y1 - y0) / len;
        int r = (int) Math.ceil(4 * sig) + 2;
        int h = px.length, w = px[0].length;
        int minX = Math.max(0, (int) Math.floor(Math.min(x0, x1)) - r);
        int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(x0, x1)) + r);
        int minY = Math.max(0, (int) Math.floor(Math.min(y0, y1)) - r);
        int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(y0, y1)) + r);
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            double rx = x - x0, ry = y - y0;
            double t = rx * ux + ry * uy;
            if (t < 0 || t > len) continue;
            double perp = -rx * uy + ry * ux;
            double along = Math.min(1.0, Math.min(t / 2.0, (len - t) / 2.0));
            double v = amp * Math.exp(-perp * perp / (2 * sig * sig)) * along;
            px[y][x] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, px[y][x] + v));
        }
    }

    /** Returns whether an event touches only clean (non-poor) frames. */
    private static boolean eventClean(CameraEvent e, boolean[] clean) {
        for (int f : e.frameIndices) if (f < 0 || f >= clean.length || !clean[f]) return false;
        return true;
    }

    /** Broad-threshold settings used for whole-night Auto-Tune detection. */
    static CameraSettings broadSettings(CameraSettings base) {
        CameraSettings s = base.copy();
        s.streaksEnabled = true;
        s.streakTracksEnabled = true;
        s.dottedTrailsEnabled = true;
        s.pointFlashesEnabled = true;
        s.streakSigma = 6.0;
        s.streakTrackSigma = 6.0;
        s.dottedTrailSigma = 6.0;
        s.pointFlashSigma = 6.0;
        // No per-frame stop here: the requested limit applies to the filtered events (capFrames), so a frame crowded
        // with broad point flashes that the chosen thresholds drop keeps its other events.
        s.maxEventsPerFrame = Integer.MAX_VALUE;
        return s;
    }

    /** Filters broad real events by the effective chosen thresholds, enabled kinds and minimum length. */
    static List<CameraEvent> filterEvents(List<CameraEvent> broad, Map<String, Double> chosen, CameraSettings requested) {
        CameraSettings effective = requested.copy();
        FixedCameraStore.apply(effective, chosen);
        return filterEvents(broad, effective);
    }

    /** Uses the same final selection for a new pass and a saved pass. */
    static List<CameraEvent> filterEvents(List<CameraEvent> broad, CameraSettings effective) {
        List<CameraEvent> out = new ArrayList<>();
        for (CameraEvent e : broad) e.appendSelected(effective, out);
        return out;
    }

    /**
     * Applies the per-frame event limit to the filtered events, as detection without Auto-Tune does: a frame with more
     * than {@code maxPerFrame} of them reports none and is added to {@code capped}. An event counts in every frame it
     * covers; a multi-frame event is kept while it covers a frame under the limit, as detection keeps the rest of a
     * track that crosses a capped frame.
     *
     * @param events filtered events
     * @param maxPerFrame the requested limit per frame
     * @param capped receives the frames over the limit
     * @return the events kept, in their order
     */
    static List<CameraEvent> capFrames(List<CameraEvent> events, int maxPerFrame, Set<Integer> capped) {
        Map<Integer, Integer> perFrame = new HashMap<>();
        for (CameraEvent e : events) for (int frame : e.frameIndices) perFrame.merge(frame, 1, Integer::sum);
        Set<Integer> over = new HashSet<>();
        for (Map.Entry<Integer, Integer> entry : perFrame.entrySet()) {
            if (entry.getValue() > maxPerFrame) over.add(entry.getKey());
        }
        if (over.isEmpty()) return events;
        capped.addAll(over);
        List<CameraEvent> kept = new ArrayList<>();
        for (CameraEvent e : events) {
            for (int frame : e.frameIndices) {
                if (!over.contains(frame)) {
                    kept.add(e);
                    break;
                }
            }
        }
        return kept;
    }

    /**
     * Whole-night Auto-Tune after detection: broad real and null event lists are filtered to clean
     * time for the null rates, thresholds are chosen for every profile that has enough clean
     * exposure (3 / target hours) and only raised on a clear excess for one that has less
     * ({@link #raiseOnEvidence}), and the caller filters the real broad list by the result.
     */
    static TransientAutoTuneResult tuneFromNight(TransientInventory inventory, CameraScreeningResult screening,
                                                 List<CameraEvent> broadReal, List<CameraEvent> broadNull,
                                                 CameraSettings requested, TransientRequest request,
                                                 TransientProgress progress) throws IOException {
        AutoTuneProfile level = request.autoTuneLevel;
        double pointTarget = request.autoTunePointTarget != null ? request.autoTunePointTarget : levelTarget(level);
        int total = inventory.frames.size();
        boolean[] clean = new boolean[total];
        int cleanCount = 0, poorCount = 0;
        for (int i = 0; i < total; i++) {
            boolean poor = TransientConditions.isPoor(screening, i);
            if (poor) poorCount++;
            else { clean[i] = true; cleanCount++; }
        }
        double cadence = inventory.medianCadenceSeconds > 0 ? inventory.medianCadenceSeconds : 1.0;
        double cleanHours = cleanCount * cadence / 3600.0;
        List<String> notes = new ArrayList<>();
        List<CameraEvent> nullClean = new ArrayList<>();
        int inPatches = 0;
        int foreground = 0;
        for (CameraEvent e : broadNull) {
            if (!eventClean(e, clean)) continue;
            if (TransientConditions.crossesCloudPatch(screening, e)) inPatches++;
            else if (TransientConditions.foregroundOnly(e)) foreground++;
            else nullClean.add(e);
        }
        if (foreground > 0) {
            notes.add("Left out " + foreground + " null events along local foreground edges from sky tuning.");
        }
        if (inPatches > 0) {
            notes.add("Left out " + inPatches + " null events on clean frames that cross a cloud patch.");
        }
        Map<SegmentModel, double[][]> maskDists = new LinkedHashMap<>();
        for (CameraEvent e : nullClean) {
            if (e.kind != CameraEventKind.STREAK) continue;
            int mid = e.frameIndices[e.frameIndices.length / 2];
            double frac = maskFractionWithin10(e, screening, maskDists);
            notes.add("Clean null STREAK at 6 sigma: frame " + mid + " peak "
                    + String.format(Locale.ROOT, "%.1f", e.peakSnr) + " sigma at place ("
                    + String.format(Locale.ROOT, "%.0f", e.x) + ", " + String.format(Locale.ROOT, "%.0f", e.y)
                    + "); foreground-mask within 10 px: " + String.format(Locale.ROOT, "%.0f %%", frac * 100.0) + ".");
        }
        Map<String, Map<String, Double>> profileSigmas = new LinkedHashMap<>();
        Map<String, Map<String, Double>> profileNullRates = new LinkedHashMap<>();
        Map<String, Map<String, Double>> profileTargets = new LinkedHashMap<>();
        Map<String, Double> chosen = new LinkedHashMap<>();
        Map<String, Double> estimated = new LinkedHashMap<>();
        for (AutoTuneProfile profile : AutoTuneProfile.values()) {
            Map<String, Double> sig = new LinkedHashMap<>();
            Map<String, Double> rates = new LinkedHashMap<>();
            Map<String, Double> targets = new LinkedHashMap<>();
            for (String kind : TransientAutoTuneResult.KINDS) {
                double target = kind.equals("POINT_FLASH") && request.autoTunePointTarget != null ? pointTarget
                        : levelTarget(profile);
                targets.put(kind, target);
                double requiredHours = target > 1e-9 ? 3.0 / target : Double.POSITIVE_INFINITY;
                if (cleanHours + 1e-9 < requiredHours) {
                    double configured = currentSigma(requested, kind);
                    double[] raised = raiseOnEvidence(kind, nullClean, cleanHours, target, configured, profile.name(),
                            notes, "clean");
                    if (raised != null) {
                        sig.put(kind, raised[0]);
                        rates.put(kind, raised[1]);
                        continue;
                    }
                    sig.put(kind, configured);
                    long at6 = 0;
                    for (CameraEvent e : nullClean) if (kindName(e.kind).equals(kind) && e.peakSnr >= 6.0) at6++;
                    double rate6 = cleanHours > 0 ? at6 / cleanHours : 0.0;
                    long atConfigured = 0;
                    for (CameraEvent e : nullClean) if (kindName(e.kind).equals(kind) && e.peakSnr >= configured) atConfigured++;
                    rates.put(kind, cleanHours > 0 ? atConfigured / cleanHours : 0.0);
                    notes.add("Not enough clean data to verify the " + profile.displayName().toLowerCase(Locale.ROOT)
                            + " target for " + kind + " (clean " + String.format(Locale.ROOT, "%.2f", cleanHours)
                            + " h, need " + String.format(Locale.ROOT, "%.2f", requiredHours)
                            + " h; clean exposure resolves only about " + String.format(Locale.ROOT, "%.2f",
                            cleanHours > 0 ? 3.0 / cleanHours : 0.0)
                            + "/h, rate at 6 sigma " + String.format(Locale.ROOT, "%.2f", rate6)
                            + "/h) and no clear excess of null events; kept the configured threshold "
                            + String.format(Locale.ROOT, "%.1f", configured) + " sigma.");
                    continue;
                }
                double[] picked = chooseThreshold(kind, nullClean, cleanHours, target, profile.name(), notes, "clean");
                sig.put(kind, picked[0]);
                rates.put(kind, picked[1]);
            }
            profileSigmas.put(profile.name(), sig);
            profileNullRates.put(profile.name(), rates);
            profileTargets.put(profile.name(), targets);
            if (profile == level) { chosen.putAll(sig); estimated.putAll(rates); }
        }
        for (String kind : TransientAutoTuneResult.KINDS) {
            if (override(request, requested, kind)) {
                chosen.put(kind, currentSigma(requested, kind));
                notes.add("Explicit sigma for " + kind + " overrides Auto-Tune ("
                        + String.format(Locale.ROOT, "%.1f", currentSigma(requested, kind)) + " sigma).");
            }
        }
        // Detectable area share on clean frames.
        Map<String, Integer> cleanPerSegment = new LinkedHashMap<>();
        double totalPx = 0, freePx = 0;
        for (int i = 0; i < total; i++) {
            if (!clean[i]) continue;
            SegmentModel seg = screening.segmentFor(i);
            if (seg == null) continue;
            String key = seg.firstFrameIndex + "-" + seg.lastFrameIndex;
            cleanPerSegment.merge(key, 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> en : cleanPerSegment.entrySet()) {
            int fi = Integer.parseInt(en.getKey().split("-")[0]);
            SegmentModel seg = screening.segmentFor(fi);
            int w = seg.width, h = seg.height, free = 0;
            for (int y = 25; y < h - 25; y++) for (int x = 25; x < w - 25; x++) {
                if (seg.foregroundMask[y][x] || seg.hotPixelMask[y][x]) continue;
                boolean ex = false;
                for (int[] r : requested.excludedAreas == null ? new int[0][] : requested.excludedAreas) {
                    if (r != null && r.length >= 4 && x >= r[0] && y >= r[1] && x < r[0] + r[2] && y < r[1] + r[3]) { ex = true; break; }
                }
                if (!ex) free++;
            }
            freePx += (double) free * en.getValue();
            totalPx += (double) w * h * en.getValue();
        }
        double detectable = totalPx > 0 ? freePx / totalPx : 0.0;
        notes.add("Clean frames: " + cleanCount + " (" + String.format(Locale.ROOT, "%.2f", cleanHours)
                + " h); detectable area on clean frames (inside 25 px border, outside foreground, hot-pixel and excluded masks): "
                + String.format(Locale.ROOT, "%.1f %%", detectable * 100.0) + " of the frame.");
        // Sample blocks for sensitivity injection only.
        List<int[]> runs = cleanRunsSimple(inventory, screening);
        int blockFrames = blockFrameCount(inventory, requested, total);
        List<Candidate> pool = candidateBlocks(runs, blockFrames);
        List<AcceptedBlock> accepted = new ArrayList<>();
        double[] quantiles = {1.0 / 6.0, 0.5, 5.0 / 6.0};
        while (accepted.size() < 3 && !pool.isEmpty()) {
            Candidate pickC = null; int pickI = -1; double bestD = Double.MAX_VALUE;
            double targetFrame = quantiles[Math.min(accepted.size(), quantiles.length - 1)] * Math.max(0, total - 1);
            for (int i = 0; i < pool.size(); i++) {
                Candidate c = pool.get(i);
                if (overlaps(c, accepted)) continue;
                double d = Math.abs(0.5 * (c.start + c.end) - targetFrame);
                if (d < bestD) { bestD = d; pickI = i; pickC = c; }
            }
            if (pickC == null) break;
            pool.remove(pickI);
            Block b = makeBlock(inventory, pickC.start, pickC.end);
            accepted.add(new AcceptedBlock(b, Collections.emptyList(), Collections.emptyList()));
        }
        // Sample re-run at the chosen thresholds: filtered broad events are not strictly nested in the broad detection.
        if (!accepted.isEmpty()) {
            CameraSettings eff = requested.copy();
            eff.streakSigma = chosen.get("STREAK");
            eff.streakTrackSigma = chosen.get("STREAK_TRACK");
            eff.dottedTrailSigma = chosen.get("DOTTED_TRAIL");
            eff.pointFlashSigma = chosen.get("POINT_FLASH");
            eff.maxEventsPerFrame = Integer.MAX_VALUE;
            int checkFrames = 0;
            for (AcceptedBlock block : accepted) checkFrames += block.block.endFrame - block.block.startFrame + 1;
            int checkedFrames = 0;
            RunPreviewSink pictures = RunPreviewScope.currentSink();
            progress.accept("Auto-Tune: checking " + accepted.size() + " sample block"
                    + (accepted.size() == 1 ? "" : "s") + " at the chosen thresholds");
            for (AcceptedBlock block : accepted) {
                int start = block.block.startFrame, end = block.block.endFrame;
                List<short[][]> realPixels = new ArrayList<>();
                for (int i = start; i <= end; i++) {
                    checkCancelled();
                    realPixels.add(TransientImageReader.readGray(inventory.frames.get(i)));
                }
                CameraDetector det = new CameraDetector(screening, eff);
                List<CameraEvent> actual = new ArrayList<>();
                for (int i = 0; i < realPixels.size(); i++) {
                    TransientFrameInfo info = inventory.frames.get(start + i);
                    actual.addAll(det.accept(new CameraFrame(start + i, info.fileName, info.timestampMillis,
                            info.exposureMillis, realPixels.get(i))));
                    progress.step(++checkedFrames, checkFrames);
                    progress.refresh();
                    TransientLivePictures.offerFrame(pictures, realPixels.get(i), "Auto-Tune check at the chosen"
                            + " thresholds · frame " + (start + i + 1) + " of " + total);
                }
                actual.addAll(det.finish());
                actual = filterEvents(actual, chosen, requested);
                Map<String, Integer> actualCounts = new LinkedHashMap<>();
                for (CameraEvent e : actual) actualCounts.merge(kindName(e.kind), 1, Integer::sum);
                Map<String, Integer> filteredCounts = new LinkedHashMap<>();
                for (CameraEvent e : filterEvents(broadReal, chosen, requested)) {
                    boolean inside = true;
                    for (int f : e.frameIndices) if (f < start || f > end) { inside = false; break; }
                    if (!inside) continue;
                    filteredCounts.merge(kindName(e.kind), 1, Integer::sum);
                }
                notes.add("Sample re-run frames " + start + "-" + end + " at chosen thresholds: real events "
                        + actualCounts + " vs filtered broad " + filteredCounts + ".");
            }
        }
        Map<String, Map<String, Integer>> injected = emptyInjectionMap();
        Map<String, Map<String, Integer>> recovered = emptyInjectionMap();
        Map<String, Map<String, Integer>> mergedWithReal = emptyInjectionMap();
        Map<String, Map<String, Integer>> wrongKind = emptyInjectionMap();
        Map<String, Map<String, Integer>> missed = emptyInjectionMap();
        boolean sensitivityMeasured = false;
        if (request.measureSensitivity) {
            if (!accepted.isEmpty()) {
                sensitivityMeasured = measureInjection(inventory, screening, requested, chosen, request, accepted,
                        injected, recovered, mergedWithReal, wrongKind, missed, notes, progress);
            } else {
                notes.add("Sensitivity not measured: no clean sample blocks.");
            }
        } else {
            notes.add("Sensitivity not measured (disabled).");
        }
        // Measure the same recovery of individual spans as in the final real pass. Null rates
        // are reported for every kind, including those switched off for display.
        List<CameraEvent> selectedNull = filterEvents(nullClean, chosen, broadSettings(requested));
        Map<String, Integer> nullCounts = new LinkedHashMap<>();
        Map<String, Double> nullRates = new LinkedHashMap<>();
        for (String kind : TransientAutoTuneResult.KINDS) {
            int count = 0;
            for (CameraEvent e : selectedNull) if (kindName(e.kind).equals(kind)) count++;
            nullCounts.put(kind, count);
            nullRates.put(kind, cleanHours > 0 ? count / cleanHours : 0.0);
        }
        List<Block> sampleBlocks = new ArrayList<>();
        for (AcceptedBlock b : accepted) sampleBlocks.add(b.block);
        return new TransientAutoTuneResult(level, pointTarget, total, poorCount, cleanCount, cleanHours,
                0, sampleBlocks, chosen, nullRates, nullCounts,
                estimated, profileSigmas, profileNullRates, profileTargets, injected, recovered,
                mergedWithReal, wrongKind, missed, sensitivityMeasured, notes);
    }

    /**
     * Measures injected sensitivity at the configured fixed thresholds with Auto-Tune off. Clean sample
     * blocks are selected the same way as for Auto-Tune, and the injection pass is the same code.
     */
    static TransientAutoTuneResult measureSensitivityFixed(TransientInventory inventory,
                                                           CameraScreeningResult screening,
                                                           CameraSettings requested, TransientRequest request,
                                                           TransientProgress progress) throws IOException {
        int total = inventory.frames.size();
        boolean[] clean = new boolean[total];
        int cleanCount = 0, poorCount = 0;
        for (int i = 0; i < total; i++) {
            boolean poor = TransientConditions.isPoor(screening, i);
            if (poor) poorCount++;
            else { clean[i] = true; cleanCount++; }
        }
        double cadence = inventory.medianCadenceSeconds > 0 ? inventory.medianCadenceSeconds : 1.0;
        double cleanHours = cleanCount * cadence / 3600.0;
        List<String> notes = new ArrayList<>();
        Map<String, Double> chosen = new LinkedHashMap<>();
        for (String kind : TransientAutoTuneResult.KINDS) chosen.put(kind, currentSigma(requested, kind));
        notes.add("Auto-Tune off; sensitivity measured at the configured thresholds ("
                + String.format(Locale.ROOT, "%.1f/%.1f/%.1f/%.1f", chosen.get("STREAK"),
                chosen.get("STREAK_TRACK"), chosen.get("DOTTED_TRAIL"), chosen.get("POINT_FLASH"))
                + " sigma) on " + cleanCount + " clean frames (" + String.format(Locale.ROOT, "%.2f", cleanHours)
                + " h).");
        List<int[]> runs = cleanRunsSimple(inventory, screening);
        int blockFrames = blockFrameCount(inventory, requested, total);
        List<Candidate> pool = candidateBlocks(runs, blockFrames);
        List<AcceptedBlock> accepted = new ArrayList<>();
        double[] quantiles = {1.0 / 6.0, 0.5, 5.0 / 6.0};
        while (accepted.size() < 3 && !pool.isEmpty()) {
            Candidate pickC = null; int pickI = -1; double bestD = Double.MAX_VALUE;
            double targetFrame = quantiles[Math.min(accepted.size(), quantiles.length - 1)] * Math.max(0, total - 1);
            for (int i = 0; i < pool.size(); i++) {
                Candidate c = pool.get(i);
                if (overlaps(c, accepted)) continue;
                double d = Math.abs(0.5 * (c.start + c.end) - targetFrame);
                if (d < bestD) { bestD = d; pickI = i; pickC = c; }
            }
            if (pickC == null) break;
            pool.remove(pickI);
            Block b = makeBlock(inventory, pickC.start, pickC.end);
            accepted.add(new AcceptedBlock(b, Collections.emptyList(), Collections.emptyList()));
        }
        Map<String, Map<String, Integer>> injected = emptyInjectionMap();
        Map<String, Map<String, Integer>> recovered = emptyInjectionMap();
        Map<String, Map<String, Integer>> mergedWithReal = emptyInjectionMap();
        Map<String, Map<String, Integer>> wrongKind = emptyInjectionMap();
        Map<String, Map<String, Integer>> missed = emptyInjectionMap();
        boolean sensitivityMeasured = false;
        if (!accepted.isEmpty()) {
            sensitivityMeasured = measureInjection(inventory, screening, requested, chosen, request, accepted,
                    injected, recovered, mergedWithReal, wrongKind, missed, notes, progress);
        } else {
            notes.add("Sensitivity not measured: no clean sample blocks.");
        }
        List<Block> sampleBlocks = new ArrayList<>();
        for (AcceptedBlock b : accepted) sampleBlocks.add(b.block);
        return new TransientAutoTuneResult(null, 0.0, total, poorCount, cleanCount, cleanHours, 0, sampleBlocks,
                chosen, new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(),
                injected, recovered, mergedWithReal, wrongKind, missed, sensitivityMeasured, notes);
    }

    private static List<int[]> cleanRunsSimple(TransientInventory inventory, CameraScreeningResult screening) {
        List<int[]> runs = new ArrayList<>();
        int start = -1; SegmentModel segment = null;
        for (int i = 0; i < inventory.frames.size(); i++) {
            FrameCondition c = screening.conditionFor(i);
            SegmentModel s = screening.segmentFor(i);
            boolean clean = c != null && s != null && !TransientConditions.isPoor(c);
            if (clean && start >= 0 && i > start && s == segment) continue;
            if (start >= 0) { runs.add(new int[]{start, i - 1}); start = -1; }
            if (clean) { start = i; segment = s; }
        }
        if (start >= 0) runs.add(new int[]{start, inventory.frames.size() - 1});
        return runs;
    }

    /** Poisson upper tail P(N >= k | lambda). */
    private static double poissonTail(int k, double lambda) {
        if (k <= 0) return 1.0;
        if (!(lambda > 0)) return 0.0;
        double term = Math.exp(-lambda), cdf = term;
        for (int i = 1; i < k; i++) { term *= lambda / i; cdf += term; }
        return Math.max(0.0, Math.min(1.0, 1.0 - cdf));
    }

    /**
     * Threshold for a kind when the clean exposure is shorter than a level needs to verify its target
     * (3 / target hours). Such a run cannot show that a threshold meets the target, but it can show that one
     * does not: the same Poisson rule as {@link #chooseThreshold} moves up the grid while the null events are
     * clearly too many (at least {@link #MIN_EXCESS_EVENTS} of them). Returns {@code {sigma, null rate per hour}} when that ends above the configured
     * threshold, with notes saying why, or {@code null} to keep the configured threshold; it never lowers it.
     */
    static double[] raiseOnEvidence(String kind, List<CameraEvent> events, double hours, double target,
                                    double configured, String profile, List<String> notes, String hoursLabel) {
        if (!(hours > 0)) return null;
        List<String> steps = new ArrayList<>();
        double[] picked = chooseThreshold(kind, events, hours, target, profile, steps, hoursLabel);
        if (picked[0] <= configured + 1e-9) return null;
        notes.addAll(steps);
        notes.add("Short clean exposure for the " + profile.toLowerCase(Locale.ROOT) + " target for " + kind
                + " (" + String.format(Locale.ROOT, "%.2f", hours) + " h, need "
                + String.format(Locale.ROOT, "%.2f", 3.0 / target) + " h to verify it), but null events clearly exceed"
                + " the target; raised the threshold from " + String.format(Locale.ROOT, "%.1f", configured) + " to "
                + String.format(Locale.ROOT, "%.1f", picked[0]) + " sigma.");
        return picked;
    }

    /**
     * Picks the threshold by Poisson evidence: at each grid threshold with k null events in T
     * hours, move up only when P(N >= k | target * T) < 0.05 and k is at least {@link #MIN_EXCESS_EVENTS};
     * otherwise keep that threshold.
     */
    private static double[] chooseThreshold(String kind, List<CameraEvent> events, double hours, double target,
                                            String profile, List<String> notes, String hoursLabel) {
        double expected = target * hours;
        StringBuilder moved = new StringBuilder();
        double pick = GRID[GRID.length - 1], pickRate = 0.0;
        for (double threshold : GRID) {
            int count = 0;
            for (CameraEvent e : events) if (kindName(e.kind).equals(kind) && e.peakSnr >= threshold) count++;
            double rate = hours > 0 ? count / hours : 0.0;
            double p = poissonTail(count, expected);
            boolean moveUp = p < 0.05 && count >= MIN_EXCESS_EVENTS;
            if (!moveUp || threshold == GRID[GRID.length - 1]) {
                pick = threshold;
                pickRate = rate;
                notes.add("Threshold " + profile + " " + kind + ": " + hoursLabel + " T="
                        + String.format(Locale.ROOT, "%.2f", hours) + " h, target "
                        + String.format(Locale.ROOT, "%.2f", target) + "/h, expected "
                        + String.format(Locale.ROOT, "%.2f", expected) + "; " + (moved.length() > 0 ? moved + " " : "")
                        + "at " + String.format(Locale.ROOT, "%.0f", threshold) + " sigma k=" + count
                        + ", P(N>=k)=" + String.format(Locale.ROOT, "%.3f", p) + " -> "
                        + (moveUp ? "highest grid kept " : "keep ") + String.format(Locale.ROOT, "%.0f", threshold)
                        + " sigma.");
                break;
            }
            if (moved.length() > 0) moved.append("; ");
            moved.append(String.format(Locale.ROOT, "%.0f sigma k=%d P=%.3f moved up", threshold, count, p));
            pick = threshold;
            pickRate = rate;
        }
        return new double[]{pick, pickRate};
    }

    /** Distance-to-foreground-map in pixels (chamfer); cached per segment. */
    private static double[][] foregroundDistance(SegmentModel seg, Map<SegmentModel, double[][]> cache) {
        double[][] cached = cache.get(seg);
        if (cached != null) return cached;
        int h = seg.height, w = seg.width;
        double[][] d = new double[h][w];
        double inf = 1e12;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) d[y][x] = seg.foregroundMask[y][x] ? 0.0 : inf;
        double diag = Math.sqrt(2.0);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double v = d[y][x];
            if (x > 0) v = Math.min(v, d[y][x - 1] + 1.0);
            if (y > 0) {
                v = Math.min(v, d[y - 1][x] + 1.0);
                if (x > 0) v = Math.min(v, d[y - 1][x - 1] + diag);
                if (x + 1 < w) v = Math.min(v, d[y - 1][x + 1] + diag);
            }
            d[y][x] = v;
        }
        for (int y = h - 1; y >= 0; y--) for (int x = w - 1; x >= 0; x--) {
            double v = d[y][x];
            if (x + 1 < w) v = Math.min(v, d[y][x + 1] + 1.0);
            if (y + 1 < h) {
                v = Math.min(v, d[y + 1][x] + 1.0);
                if (x + 1 < w) v = Math.min(v, d[y + 1][x + 1] + diag);
                if (x > 0) v = Math.min(v, d[y + 1][x - 1] + diag);
            }
            d[y][x] = v;
        }
        cache.put(seg, d);
        return d;
    }

    /** Fraction of an event line sampled at 1 px within 10 px of the foreground mask. */
    private static double maskFractionWithin10(CameraEvent e, CameraScreeningResult screening,
                                               Map<SegmentModel, double[][]> cache) {
        int mid = e.frameIndices[e.frameIndices.length / 2];
        SegmentModel seg = screening.segmentFor(mid);
        if (seg == null) return 0.0;
        double[][] d = foregroundDistance(seg, cache);
        double len = Math.hypot(e.x2 - e.x1, e.y2 - e.y1);
        int n = Math.max(2, (int) Math.ceil(len) + 1);
        int within = 0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1);
            int x = (int) Math.round(e.x1 + (e.x2 - e.x1) * t);
            int y = (int) Math.round(e.y1 + (e.y2 - e.y1) * t);
            if (x < 0 || y < 0 || x >= seg.width || y >= seg.height) continue;
            if (d[y][x] <= 10.0) within++;
        }
        return within / (double) n;
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Fixed-camera Auto-Tune cancelled.");
        }
        CancellationScope.check();
    }

    private static void progress(Consumer<String> progress, String text) {
        if (progress != null) progress.accept(text);
    }
}
