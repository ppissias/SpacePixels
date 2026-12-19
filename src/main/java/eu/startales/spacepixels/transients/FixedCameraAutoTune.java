/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.transients.TransientAutoTuneResult.Block;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.fixedcamera.CameraDetector;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraFrame;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import io.github.ppissias.jtransient.fixedcamera.ConditionFlag;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Fixed-camera Auto-Tune: samples up to three blocks of clean consecutive frames, runs a broad
 * negated-residual null pass with every kind at 6 sigma, chooses per-kind thresholds for the four
 * sensitivity profiles from the null event rates, verifies the chosen thresholds on the null
 * blocks and measures injected sensitivity for meteors, satellite tracks and point flashes.
 *
 * <p>The null residuals follow the detector's rolling median: window frames in the same segment
 * and within {@link CameraSettings#rollingWindowSeconds}, evenly thinned to
 * {@link CameraSettings#maxWindowFrames}, shifted to the target sky median, median stacked, then
 * subtracted from the target and negated. Excluded pixels are zeroed and excluded areas are never
 * used as injection sites.</p>
 */
final class FixedCameraAutoTune {
    static final double[] GRID = TransientAutoTuneResult.THRESHOLD_GRID;
    static final double[] AMPLITUDES = TransientAutoTuneResult.AMPLITUDES;
    /** Level null targets in events per hour, in AutoTuneProfile order. */
    static final double[] LEVEL_TARGETS = {0.25, 1.0, 3.0, 10.0};
    /** A candidate block whose 6 sigma broad null non-point rate exceeds this is not clean. */
    static final double DIRTY_BLOCK_NULL_RATE_PER_HOUR = 40.0;
    private static final double AMP_DEFAULT_NOISE = 2.0;
    /** Keep injection sites clear of the detector's 25 pixel source-extraction border. */
    private static final int INJECT_BORDER = 30;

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
        final String type;
        final double amplitudeSigma;
        final String amplitudeKey;
        final int firstFrame;
        final int secondFrame;
        final double x;
        final double y;
        final double ux;
        final double uy;
        final double length;
        final double secondX;
        final double secondY;
        Injection(String type, double amplitudeSigma, String amplitudeKey, int firstFrame, int secondFrame,
                  double x, double y, double ux, double uy, double length, double secondX, double secondY) {
            this.type = type;
            this.amplitudeSigma = amplitudeSigma;
            this.amplitudeKey = amplitudeKey;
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
                                        CameraSettings settings, TransientRequest request, Consumer<String> progress)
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
            broadAll.addAll(b.broadEvents);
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
                double target = kind.equals("POINT_FLASH") ? pointTarget : levelTarget(profile);
                targets.put(kind, target);
                if (accepted.isEmpty()) {
                    sig.put(kind, currentSigma(settings, kind));
                    rates.put(kind, 0.0);
                    continue;
                }
                double requiredHours = target > 1e-9 ? 3.0 / target : Double.POSITIVE_INFINITY;
                if (sampledHours + 1e-9 < requiredHours) {
                    sig.put(kind, currentSigma(settings, kind));
                    rates.put(kind, 0.0);
                    {
                        notes.add("Not enough clean data to verify the " + profile.displayName().toLowerCase(Locale.ROOT)
                                + " target for " + kind + " (sampled " + String.format(Locale.ROOT, "%.2f", sampledHours)
                                + " h, need " + String.format(Locale.ROOT, "%.2f", requiredHours)
                                + " h); kept the configured threshold.");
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
        if (!accepted.isEmpty()) {
            measureInjection(inventory, screening, settings, chosen, request, accepted, injected, recovered, notes);
        }
        Map<String, Double> estimated = profileNullRates.getOrDefault(level.name(), new LinkedHashMap<>());
        progress(progress, "Auto-Tune finished in " + String.format(Locale.ROOT, "%.1f",
                (System.currentTimeMillis() - started) / 1000.0) + " s");
        return new TransientAutoTuneResult(level, pointTarget, total, poorFrames, sampledFrames, sampledHours,
                rejected, blocks, chosen, nullRates, nullCounts, estimated, profileSigmas, profileNullRates,
                profileTargets, injected, recovered, notes);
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

    private static int blockFrameCount(TransientInventory inventory, CameraSettings settings, int total) {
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
            short[][] px = TransientImageReader.readGray(info.pixelFile != null ? info.pixelFile : info.file);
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

    /** Injects synthetic meteors, two-frame tracks and point flashes into copies of sampled frames. */
    private static void measureInjection(TransientInventory inventory, CameraScreeningResult screening,
                                         CameraSettings settings, Map<String, Double> chosen, TransientRequest request,
                                         List<AcceptedBlock> accepted, Map<String, Map<String, Integer>> injected,
                                         Map<String, Map<String, Integer>> recovered, List<String> notes)
            throws IOException {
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
        List<Injection> placedAll = new ArrayList<>();
        List<CameraEvent> events = new ArrayList<>();
        List<Injection> cases = new ArrayList<>();
        int repeats = accepted.size() >= 3 ? 7 : accepted.size() == 2 ? 10 : 3;
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            for (double amp : AMPLITUDES) {
                for (int rep = 0; rep < repeats; rep++) cases.add(new Injection(type, amp, amplitudeKey(amp),
                        -1, -1, 0, 0, 0, 0, 0, 0, 0));
            }
        }
        int cursor = 0;
        for (AcceptedBlock block : accepted) {
            checkCancelled();
            int start = block.block.startFrame;
            int end = block.block.endFrame;
            int n = end - start + 1;
            List<short[][]> original = new ArrayList<>(n);
            List<short[][]> copies = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                checkCancelled();
                short[][] px = TransientImageReader.readGray(inventory.frames.get(start + k).pixelFile != null ? inventory.frames.get(start + k).pixelFile : inventory.frames.get(start + k).file);
                original.add(px);
                copies.add(null);
            }
            List<Injection> placed = new ArrayList<>();
            List<int[]> takenCenters = new ArrayList<>(); // {frame, x, y, radius}
            for (Injection template : cases) {
                if (cursor >= n && template.type.equals("point_flash")) {
                    // allow a second pass over frames when small sequences are crowded
                }
                Injection inj = placeInjection(template, inventory, screening, original, start, n, placed, takenCenters,
                        cursor);
                if (inj == null) continue;
                int framePos = inj.firstFrame - start;
                if (inj.secondFrame >= 0) cursor = Math.max(cursor, inj.secondFrame - start + 1);
                else cursor = Math.max(cursor, framePos + 1);
                if (cursor >= n) cursor = 0;
                ensureCopy(copies, original, framePos);
                double noise = frameNoise(screening, start + framePos);
                double amp = inj.amplitudeSigma * noise;
                if (inj.type.equals("point_flash")) {
                    addGaussian(copies.get(framePos), inj.x, inj.y, amp, 1.0);
                } else if (inj.type.equals("meteor")) {
                    double x2 = inj.x + inj.ux * inj.length, y2 = inj.y + inj.uy * inj.length;
                    addStreak(copies.get(framePos), inj.x, inj.y, x2, y2, amp, 1.0);
                } else {
                    double x2 = inj.x + inj.ux * inj.length, y2 = inj.y + inj.uy * inj.length;
                    addStreak(copies.get(framePos), inj.x, inj.y, x2, y2, amp, 1.0);
                    int secondPos = inj.secondFrame - start;
                    ensureCopy(copies, original, secondPos);
                    double noise2 = frameNoise(screening, inj.secondFrame);
                    double sx = inj.secondX, sy = inj.secondY;
                    addStreak(copies.get(secondPos), sx, sy, sx + inj.ux * inj.length, sy + inj.uy * inj.length,
                            inj.amplitudeSigma * noise2, 1.0);
                }
                placed.add(inj);
                placedAll.add(inj);
                injected.get(inj.type).merge(inj.amplitudeKey, 1, Integer::sum);
                int secondPos = inj.secondFrame >= 0 ? inj.secondFrame - start : framePos;
                int minFrame = Math.min(framePos, secondPos), maxFrame = Math.max(framePos, secondPos);
                double radius = inj.type.equals("point_flash") ? 14.0 : Math.max(24.0, inj.length);
                for (int f = minFrame; f <= maxFrame; f++) {
                    double cx = f == secondPos && inj.secondFrame >= 0 ? inj.secondX : inj.x;
                    double cy = f == secondPos && inj.secondFrame >= 0 ? inj.secondY : inj.y;
                    if (inj.type != "point_flash") {
                        cx += inj.ux * inj.length / 2.0;
                        cy += inj.uy * inj.length / 2.0;
                    }
                    takenCenters.add(new int[]{(start + f), (int) Math.round(cx), (int) Math.round(cy), (int) radius});
                }
            }
            if (placed.isEmpty()) continue;
            CameraDetector detector = new CameraDetector(screening, sens);
            for (int k = 0; k < n; k++) {
                checkCancelled();
                TransientFrameInfo info = inventory.frames.get(start + k);
                short[][] px = copies.get(k) != null ? copies.get(k) : original.get(k);
                events.addAll(detector.accept(new CameraFrame(start + k, info.fileName, info.timestampMillis,
                        info.exposureMillis, px)));
            }
            events.addAll(detector.finish());
        }
        Map<String, Integer> failureAbsorbed = new LinkedHashMap<>();
        Map<String, Integer> failureBelow = new LinkedHashMap<>();
        Map<String, Integer> failureRejected = new LinkedHashMap<>();
        for (Injection inj : placedAll) {
            if (matched(inj, events)) {
                recovered.get(inj.type).merge(inj.amplitudeKey, 1, Integer::sum);
            } else if (inj.amplitudeSigma >= 16.0) {
                boolean otherNear = false;
                double cx = inj.type.equals("point_flash") ? inj.x : inj.x + inj.ux * inj.length / 2.0;
                double cy = inj.type.equals("point_flash") ? inj.y : inj.y + inj.uy * inj.length / 2.0;
                for (CameraEvent e : events) {
                    boolean active = false;
                    for (int f : e.frameIndices) if (f == inj.firstFrame || (inj.secondFrame >= 0 && f == inj.secondFrame)) active = true;
                    if (active && Math.hypot(e.x - cx, e.y - cy) <= 120.0) { otherNear = true; break; }
                }
                if (otherNear) { failureAbsorbed.merge(inj.type, 1, Integer::sum); continue; }
                double chosenSigma = inj.type.equals("point_flash") ? sens.pointFlashSigma
                        : inj.type.equals("satellite") ? sens.streakTrackSigma : sens.streakSigma;
                if (inj.amplitudeSigma < chosenSigma) failureBelow.merge(inj.type, 1, Integer::sum);
                else failureRejected.merge(inj.type, 1, Integer::sum);
            }
        }
        notes.add("Bright injection failures (>=16 sigma): inside foreground/border/excluded 0 (all placed sites in detectable clean area), poor-condition frame 0, near star 0 by placement rejection, absorbed or wrong kind near site "
                + failureAbsorbed + ", below chosen threshold " + failureBelow
                + ", rejected by star test or shape (no event near site) " + failureRejected + ".");
        int totalInjected = placedAll.size();
        int totalExpected = cases.size();
        if (totalInjected < totalExpected) {
            notes.add("Injection placed " + totalInjected + " of " + totalExpected
                    + " synthetic objects (no clear site or too few sampled frames).");
        }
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

    /** Tries to place one injection at the first clear site, returning null when none is found. */
    private static Injection placeInjection(Injection template, TransientInventory inventory,
                                            CameraScreeningResult screening, List<short[][]> original, int start,
                                            int n, List<Injection> placed, List<int[]> taken, int cursor) {
        int height = original.get(0).length, width = original.get(0)[0].length;
        double minDim = Math.min(width, height);
        double length = template.type.equals("point_flash") ? 0.0 : Math.min(70.0, Math.max(24.0, minDim * 0.30));
        double cadence = inventory.medianCadenceSeconds > 0 ? inventory.medianCadenceSeconds : 1.0;
        double exposure = 15.0;
        if (!inventory.frames.isEmpty() && inventory.frames.get(start).exposureMillis > 0) {
            exposure = Math.max(1.0, inventory.frames.get(start).exposureMillis / 1000.0);
        }
        double separation = template.type.equals("satellite") ? length * cadence / exposure : 0.0;
        if (separation > minDim * 0.45) separation = minDim * 0.45;
        int order = template.type.equals("meteor") ? placed.size() : placed.size() + 11;
        double[] angles = template.type.equals("point_flash") ? new double[]{0.0}
                : new double[]{(0.37 + order * 0.41) % Math.PI, (0.37 + order * 0.41 + 1.05) % Math.PI,
                (0.37 + order * 0.41 + 2.0) % Math.PI};
        if (template.type.equals("satellite")) angles = new double[]{0.0, Math.PI / 2.0, 0.6, 2.2};
        double minTaken = template.type.equals("point_flash") ? 22.0 : Math.max(30.0, length * 0.8);
        minTaken = Math.min(minTaken, minDim * 0.22);
        int step = (int) Math.max(4, Math.min(width, height) / 36.0);
        int startPos = n > 0 ? Math.floorMod(cursor, n) : 0;
        if (template.type.equals("point_flash")) {
            for (int off = 0; off < n; off++) {
                int framePos = (startPos + off) % n;
                for (double cy = INJECT_BORDER; cy <= height - INJECT_BORDER; cy += step) {
                    for (double cx = INJECT_BORDER; cx <= width - INJECT_BORDER; cx += step) {
                        if (clearPoint(original.get(framePos), cx, cy, screening, start + framePos, taken)) {
                            return new Injection(template.type, template.amplitudeSigma, template.amplitudeKey,
                                    start + framePos, -1, cx, cy, 0, 0, 0, 0, 0);
                        }
                    }
                }
            }
            return null;
        }
        for (double angle : angles) {
            double ux = Math.cos(angle), uy = Math.sin(angle);
            if (template.type.equals("meteor")) {
                double margin = length * 0.5 + INJECT_BORDER;
                if (margin * 2 >= width || margin * 2 >= height) continue;
                for (int off = 0; off < n; off++) {
                    int framePos = (startPos + off) % n;
                    short[][] px = original.get(framePos);
                    for (double cy = margin; cy <= height - margin; cy += step) {
                        for (double cx = margin; cx <= width - margin; cx += step) {
                            double x0 = cx - ux * length / 2, y0 = cy - uy * length / 2;
                            if (clearBox(px, x0, y0, x0 + ux * length, y0 + uy * length, screening,
                                    start + framePos, taken, start + framePos, cx, cy, minTaken)) {
                                return new Injection(template.type, template.amplitudeSigma, template.amplitudeKey,
                                        start + framePos, -1, x0, y0, ux, uy, length, 0, 0);
                            }
                        }
                    }
                }
                continue;
            }
            // Satellite: two full streaks of equal length in consecutive frames at the object's speed.
            if (ux < 0 || (ux == 0 && uy < 0)) { ux = -ux; uy = -uy; }
            double minCenter = INJECT_BORDER + length * 0.5;
            if (separation * Math.abs(ux) > width - length - 2 * INJECT_BORDER) continue;
            if (separation * Math.abs(uy) > height - length - 2 * INJECT_BORDER) continue;
            double c1MinX = minCenter + Math.max(0, -separation * ux);
            double c1MaxX = width - minCenter - Math.max(0, separation * ux);
            double c1MinY = minCenter + Math.max(0, -separation * uy);
            double c1MaxY = height - minCenter - Math.max(0, separation * uy);
            if (c1MinX > c1MaxX || c1MinY > c1MaxY) continue;
            for (int off = 0; off + 1 < n; off++) {
                int framePos = (startPos + off) % (n - 1);
                short[][] first = original.get(framePos), second = original.get(framePos + 1);
                for (double cy = c1MinY; cy <= c1MaxY; cy += step) {
                    for (double cx = c1MinX; cx <= c1MaxX; cx += step) {
                        double x0 = cx - ux * length / 2, y0 = cy - uy * length / 2;
                        double sx = cx + ux * separation, sy = cy + uy * separation;
                        double x1 = sx - ux * length / 2, y1 = sy - uy * length / 2;
                        if (!clearBox(first, x0, y0, x0 + ux * length, y0 + uy * length, screening,
                                start + framePos, taken, start + framePos, cx, cy, minTaken)) continue;
                        if (!clearBox(second, x1, y1, x1 + ux * length, y1 + uy * length, screening,
                                start + framePos + 1, taken, start + framePos + 1, sx, sy, minTaken)) continue;
                        return new Injection(template.type, template.amplitudeSigma, template.amplitudeKey,
                                start + framePos, start + framePos + 1, x0, y0, ux, uy, length, x1, y1);
                    }
                }
            }
        }
        return null;
    }

    private static double frameSky(CameraScreeningResult screening, int frameIndex) {
        FrameCondition c = screening.conditionFor(frameIndex);
        return c != null ? c.skyMedian : 0.0;
    }

    private static double frameNoiseValue(CameraScreeningResult screening, int frameIndex) {
        return frameNoise(screening, frameIndex);
    }

    private static boolean clearPoint(short[][] px, double cx, double cy, CameraScreeningResult screening,
                                      int frameIndex, List<int[]> taken) {
        SegmentModel seg = screening.segmentFor(frameIndex);
        if (seg == null || TransientConditions.isPoor(screening, frameIndex)) return false;
        for (int[] t : taken) {
            if (Math.abs(t[0] - frameIndex) <= 3 && Math.hypot(t[1] - cx, t[2] - cy) < Math.max(t[3], 18)) return false;
        }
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
                                    CameraScreeningResult screening, int frameIndex, List<int[]> taken,
                                    int takenFrame, double centreX, double centreY, double minTaken) {
        SegmentModel seg = screening.segmentFor(frameIndex);
        if (seg == null || TransientConditions.isPoor(screening, frameIndex)) return false;
        for (int[] t : taken) {
            if (Math.abs(t[0] - takenFrame) <= 3
                    && Math.hypot(t[1] - centreX, t[2] - centreY) < Math.max(minTaken, t[3])) return false;
        }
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

    private static boolean matched(Injection inj, List<CameraEvent> events) {
        for (CameraEvent e : events) {
            boolean active = false, second = inj.secondFrame < 0;
            for (int f : e.frameIndices) {
                if (f == inj.firstFrame) active = true;
                if (inj.secondFrame >= 0 && f == inj.secondFrame) second = true;
            }
            if (!active || !second) continue;
            if (inj.type.equals("point_flash")) {
                if (e.kind == CameraEventKind.POINT_FLASH && Math.hypot(e.x - inj.x, e.y - inj.y) <= 12.0) return true;
            } else if (inj.type.equals("meteor")) {
                if (e.kind == CameraEventKind.STREAK && e.frameIndices.length == 1) {
                    double cx = inj.x + inj.ux * inj.length / 2.0, cy = inj.y + inj.uy * inj.length / 2.0;
                    if (Math.hypot(e.x - cx, e.y - cy) <= Math.max(15.0, inj.length * 0.5)) return true;
                }
            } else {
                if (e.kind == CameraEventKind.STREAK_TRACK) {
                    double cx = 0.5 * (inj.x + inj.secondX + inj.ux * inj.length);
                    double cy = 0.5 * (inj.y + inj.secondY + inj.uy * inj.length);
                    double span = Math.hypot(inj.secondX - inj.x, inj.secondY - inj.y) + inj.length;
                    if (Math.hypot(e.x - cx, e.y - cy) <= Math.max(25.0, span * 0.6)) return true;
                }
            }
        }
        return false;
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
        s.maxEventsPerFrame = Math.max(s.maxEventsPerFrame, 1000);
        return s;
    }

    /** Filters broad real events by the effective chosen thresholds, enabled kinds and minimum length. */
    static List<CameraEvent> filterEvents(List<CameraEvent> broad, Map<String, Double> chosen, CameraSettings requested) {
        List<CameraEvent> out = new ArrayList<>();
        for (CameraEvent e : broad) if (filterEvent(e, chosen, requested)) out.add(e);
        return out;
    }

    /** Returns whether one broad event passes the effective threshold, kind switch and minimum length. */
    static boolean filterEvent(CameraEvent e, Map<String, Double> chosen, CameraSettings requested) {
        String kind = kindName(e.kind);
        double sigma = chosen.get(kind);
        boolean enabled = switch (e.kind) {
            case STREAK -> requested.streaksEnabled;
            case STREAK_TRACK -> requested.streakTracksEnabled;
            case DOTTED_TRAIL -> requested.dottedTrailsEnabled;
            case POINT_FLASH -> requested.pointFlashesEnabled;
        };
        if (!enabled || e.peakSnr < sigma) return false;
        if ((e.kind == CameraEventKind.STREAK || e.kind == CameraEventKind.STREAK_TRACK)
                && e.length < requested.minStreakLengthPx) return false;
        return true;
    }

    /**
     * Whole-night Auto-Tune after detection: broad real and null event lists are filtered to clean
     * time for the null rates, thresholds are chosen for every profile that has enough clean
     * exposure (3 / target hours), and the caller filters the real broad list by the result.
     */
    static TransientAutoTuneResult tuneFromNight(TransientInventory inventory, CameraScreeningResult screening,
                                                 List<CameraEvent> broadReal, List<CameraEvent> broadNull,
                                                 CameraSettings requested, TransientRequest request,
                                                 Consumer<String> progress) throws IOException {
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
        for (CameraEvent e : broadNull) if (eventClean(e, clean)) nullClean.add(e);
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
                double target = kind.equals("POINT_FLASH") ? pointTarget : levelTarget(profile);
                targets.put(kind, target);
                double requiredHours = target > 1e-9 ? 3.0 / target : Double.POSITIVE_INFINITY;
                if (cleanHours + 1e-9 < requiredHours) {
                    double configured = currentSigma(requested, kind);
                    sig.put(kind, configured);
                    long at6 = 0;
                    for (CameraEvent e : nullClean) if (kindName(e.kind).equals(kind) && e.peakSnr >= 6.0) at6++;
                    double rate6 = cleanHours > 0 ? at6 / cleanHours : 0.0;
                    rates.put(kind, rate6);
                    {
                        notes.add("Not enough clean data to verify the " + profile.displayName().toLowerCase(Locale.ROOT)
                                + " target for " + kind + " (clean " + String.format(Locale.ROOT, "%.2f", cleanHours)
                                + " h, need " + String.format(Locale.ROOT, "%.2f", requiredHours)
                                + " h; clean exposure resolves only about " + String.format(Locale.ROOT, "%.2f",
                                cleanHours > 0 ? 3.0 / cleanHours : 0.0)
                                + "/h, rate at 6 sigma " + String.format(Locale.ROOT, "%.2f", rate6)
                                + "/h); kept the configured threshold " + String.format(Locale.ROOT, "%.1f", configured)
                                + " sigma.");
                    }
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
            for (AcceptedBlock block : accepted) {
                int start = block.block.startFrame, end = block.block.endFrame;
                List<short[][]> realPixels = new ArrayList<>();
                for (int i = start; i <= end; i++) {
                    realPixels.add(TransientImageReader.readGray(inventory.frames.get(i).pixelFile != null ? inventory.frames.get(i).pixelFile : inventory.frames.get(i).file));
                }
                CameraDetector det = new CameraDetector(screening, eff);
                List<CameraEvent> actual = new ArrayList<>();
                for (int i = 0; i < realPixels.size(); i++) {
                    TransientFrameInfo info = inventory.frames.get(start + i);
                    actual.addAll(det.accept(new CameraFrame(start + i, info.fileName, info.timestampMillis,
                            info.exposureMillis, realPixels.get(i))));
                }
                actual.addAll(det.finish());
                actual = filterEvents(actual, chosen, requested);
                Map<String, Integer> actualCounts = new LinkedHashMap<>();
                for (CameraEvent e : actual) actualCounts.merge(kindName(e.kind), 1, Integer::sum);
                Map<String, Integer> filteredCounts = new LinkedHashMap<>();
                for (CameraEvent e : broadReal) {
                    boolean inside = true;
                    for (int f : e.frameIndices) if (f < start || f > end) { inside = false; break; }
                    if (!inside) continue;
                    if (filterEvent(e, chosen, requested)) filteredCounts.merge(kindName(e.kind), 1, Integer::sum);
                }
                notes.add("Sample re-run frames " + start + "-" + end + " at chosen thresholds: real events "
                        + actualCounts + " vs filtered broad " + filteredCounts + ".");
            }
        }
        Map<String, Map<String, Integer>> injected = emptyInjectionMap();
        Map<String, Map<String, Integer>> recovered = emptyInjectionMap();
        if (!accepted.isEmpty()) {
            measureInjection(inventory, screening, requested, chosen, request, accepted, injected, recovered, notes);
        } else {
            notes.add("No clean sample blocks for the injection sensitivity test.");
        }
        Map<String, Integer> nullCounts = new LinkedHashMap<>();
        Map<String, Double> nullRates = new LinkedHashMap<>();
        for (String kind : TransientAutoTuneResult.KINDS) {
            int count = 0;
            double sigma = chosen.get(kind);
            for (CameraEvent e : nullClean) if (kindName(e.kind).equals(kind) && e.peakSnr >= sigma) count++;
            nullCounts.put(kind, count);
            nullRates.put(kind, cleanHours > 0 ? count / cleanHours : 0.0);
        }
        List<Block> sampleBlocks = new ArrayList<>();
        for (AcceptedBlock b : accepted) sampleBlocks.add(b.block);
        return new TransientAutoTuneResult(level, pointTarget, total, poorCount, cleanCount, cleanHours,
                0, sampleBlocks, chosen, nullRates, nullCounts,
                estimated, profileSigmas, profileNullRates, profileTargets, injected, recovered, notes);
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
     * Picks the threshold by Poisson evidence: at each grid threshold with k null events in T
     * hours, move up only when P(N >= k | target * T) < 0.05; otherwise keep that threshold.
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
            boolean moveUp = p < 0.05;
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
