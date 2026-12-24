/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** The latest calibration of a camera folder. Only the worker reads files. The window compares snapshots. */
public final class FixedCameraStore {
    public static final String FILE_NAME = "fixed_camera_auto_tune.json";
    /** Raised when the detector's candidates change, so an archive is replayed only by the detector that made it. */
    private static final int VERSION = 3;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    /** Static storage operations only. */
    private FixedCameraStore() { }

    /** Source identity without absolute paths, including frames skipped during the previous scan. */
    record Source(String name, long size, long modified) { }

    /** Exact order and decoded geometry required for assigning candidates to the same exposures. */
    record Frame(String name, long time, long exposure, int width, int height) { }

    /**
     * A versioned calibration with all profile measurements and an optional matching candidate archive. A file of an
     * earlier version has no {@code elapsedSeconds} (0) and no {@code profileEvents} (null).
     *
     * @param elapsedSeconds how long the run took, with its report when it wrote one
     * @param profileEvents the events outside poor conditions that a report with each profile's thresholds lists:
     *                      profile, kind, count; null without candidates
     */
    public record Saved(int version, String id, String ranAt, boolean screenOnly, boolean candidates,
                        List<Source> sources, List<Frame> frames, Set<String> omitted, int[][] exclusions,
                        JsonElement detector, Double pointTarget, TransientAutoTuneResult result,
                        TransientFits.Scale fitsScale, long elapsedSeconds,
                        Map<String, Map<String, Integer>> profileEvents) {

        /** Checks the controls that affect calibration. Pure reporting controls may change. */
        public String mismatch(CameraSettings settings, Set<String> excludedFiles, Double target) {
            if (!omitted.equals(excludedFiles)) return "The selected frame set changed.";
            if (!Objects.equals(pointTarget, target)) return "The point-flash target changed.";
            if (!detector.equals(signature(settings))) return "The streak length or the settings for dots changed.";
            return null;
        }
    }

    /** Worker result. Stale calibrations can be inspected but cannot be applied. */
    public record Inspection(Saved saved, String problem, boolean hasCandidates) { }

    /** Everything that affects the broad pass except exclusions, compared separately for a clearer message. */
    private static JsonElement signature(CameraSettings settings) {
        CameraSettings broad = FixedCameraAutoTune.broadSettings(settings);
        broad.excludedAreas = new int[0][];
        return JSON.toJsonTree(broad);
    }

    /** Captures the input list before running the detector. */
    static List<Source> sources(File folder) throws IOException {
        return TransientInventory.candidateFiles(folder).stream()
                .map(f -> new Source(f.getName(), f.length(), f.lastModified())).toList();
    }

    /** The inventory is already ordered by time. */
    private static List<Frame> frames(TransientInventory inventory) {
        return inventory.frames.stream().map(f -> new Frame(f.fileName, f.timestampMillis,
                f.exposureMillis, f.width, f.height)).toList();
    }

    /** Older thresholds can still be applied to a fresh pass, but the old candidates lack the new filtering. */
    public static boolean earlierDetector(Saved saved) {
        return saved.version != VERSION;
    }

    /** When the run ended, in local time. */
    public static String localTime(Saved saved) {
        return DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault())
                .format(Instant.parse(saved.ranAt));
    }

    /** Reads only the summary and the input directory, never the large archive, on the folder worker. */
    public static Inspection inspect(File folder, int[][] exclusions) {
        File file = new File(folder, FILE_NAME);
        if (!file.isFile()) return new Inspection(null, null, false);
        try (var reader = Files.newBufferedReader(file.toPath())) {
            Saved saved = JSON.fromJson(reader, Saved.class);
            if (saved == null || saved.version < 1 || saved.version > VERSION) {
                return new Inspection(null, "Incompatible saved Auto-Tune format.", false);
            }
            validate(saved);
            String issue = !saved.sources.equals(sources(folder)) ? "The source files changed."
                    : !Arrays.deepEquals(saved.exclusions, exclusions) ? "The excluded areas changed." : null;
            return new Inspection(saved, issue, saved.version == VERSION && saved.candidates
                    && TransientCandidates.file(folder).isFile());
        } catch (IOException | RuntimeException bad) {
            return new Inspection(null, "Cannot read the saved Auto-Tune results.", false);
        }
    }

    /** Rejects incomplete, non-finite or otherwise unusable settings before offering the saved run. */
    private static void validate(Saved s) {
        Instant.parse(s.ranAt);
        UUID.fromString(s.id);
        TransientAutoTuneResult r = s.result;
        if (s.detector == null || s.omitted == null || s.sources == null || s.exclusions == null
                || r.level == null || r.notes == null || s.frames.size() != r.totalFrames || r.totalFrames < 1) {
            throw new IllegalArgumentException("Incomplete calibration");
        }
        if ("FITS".equals(TransientFrameProbe.displayFormat(s.frames.get(0).name)) && s.fitsScale == null) {
            throw new IllegalArgumentException("Missing FITS scale");
        }
        if (r.sensitivityMeasured) {
            for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
                Objects.requireNonNull(r.injectionInjected.get(type));
                Objects.requireNonNull(r.injectionRecovered.get(type));
            }
        }
        for (var level : AutoTuneProfile.values()) {
            for (String kind : TransientAutoTuneResult.KINDS) {
                double sigma = r.profileSigmas.get(level.name()).get(kind);
                double rate = r.profileNullRates.get(level.name()).get(kind);
                double chosen = r.chosenSigmas.get(kind);
                if (!(sigma > 0) || !Double.isFinite(sigma) || !Double.isFinite(rate) || rate < 0
                        || !(chosen > 0) || !Double.isFinite(chosen) || !Double.isFinite(r.measuredNullRates.get(kind))) {
                    throw new IllegalArgumentException("Bad profile");
                }
            }
        }
    }

    /** Rechecks the admitted files, selected profile and GUI run identity on the service worker. */
    static Saved require(TransientRequest request, TransientInventory inventory, CameraSettings settings) {
        Inspection inspection = inspect(request.folder, settings.excludedAreas);
        Saved s = inspection.saved;
        String reason = inspection.problem;
        if (reason == null && s == null) reason = "No saved Auto-Tune results.";
        if (reason == null && request.storage.expectedRunId() != null
                && !request.storage.expectedRunId().equals(s.id)) reason = "A newer run replaced the saved results.";
        if (reason == null && !s.frames.equals(frames(inventory))) reason = "The usable frames or their times changed.";
        if (reason == null) reason = s.mismatch(settings, request.excludedFileNames, request.autoTunePointTarget);
        if (reason == null && request.storage.regenerate() && !inspection.hasCandidates) {
            reason = s.version != VERSION ? "Saved candidates come from an earlier detector."
                    : "There are no saved candidates; a full Auto-Tune run keeps them (--save-candidates).";
        }
        if (reason != null) throw new IllegalArgumentException(reason + " Run Auto-Tune again.");
        return s;
    }

    /** Publishes only a completed calibration. A missing archive never prevents using the thresholds. */
    static String save(TransientRequest request, TransientRunResult run, List<Source> original,
                       TransientCandidates candidates) throws IOException {
        if (!original.equals(sources(request.folder))) throw new IOException("Source files changed during the run.");
        String id = UUID.randomUUID().toString();
        String warning = null;
        if (candidates != null) {
            try {
                candidates.write(request.folder, id);
            } catch (IOException | RuntimeException failure) {
                warning = "Saved Auto-Tune settings only. Could not save candidates. " + failure.getMessage();
            }
        }
        Saved saved = new Saved(VERSION, id, Instant.now().toString(), run.screenOnly, candidates != null && warning == null,
                original, frames(run.inventory), request.excludedFileNames, run.settings.excludedAreas,
                signature(run.settings), request.autoTunePointTarget, run.autoTune, run.inventory.frames.get(0).fitsScale,
                run.totalMillis / 1000, candidates == null ? null : profileEvents(run, candidates.events()));
        validate(saved);
        StagedFile.write(new File(request.folder, FILE_NAME), path -> {
            try (var writer = Files.newBufferedWriter(path)) { JSON.toJson(saved, writer); }
        });
        return warning;
    }

    /**
     * What a report with each profile's thresholds would list outside poor conditions, by kind. A kind that is
     * switched off is counted as if it were on, since it can be switched on without tuning again.
     */
    private static Map<String, Map<String, Integer>> profileEvents(TransientRunResult run, List<CameraEvent> broad) {
        Map<String, Map<String, Integer>> profiles = new LinkedHashMap<>();
        for (var profile : run.autoTune.profileSigmas.entrySet()) {
            CameraSettings settings = run.settings.copy();
            apply(settings, profile.getValue());
            Map<String, Integer> counts = countReported(run, broad, settings);
            for (CameraEventKind kind : CameraEventKind.values()) {
                if (enabled(settings, kind)) continue;
                CameraSettings with = settings.copy();
                switch (kind) {
                    case STREAK -> with.streaksEnabled = true;
                    case STREAK_TRACK -> with.streakTracksEnabled = true;
                    case DOTTED_TRAIL -> with.dottedTrailsEnabled = true;
                    case POINT_FLASH -> with.pointFlashesEnabled = true;
                }
                counts.put(kind.name(), countReported(run, broad, with).get(kind.name()));
            }
            profiles.put(profile.getKey(), counts);
        }
        return profiles;
    }

    /** Counts the events of each kind that pass these settings, the limit of events in a frame included. */
    private static Map<String, Integer> countReported(TransientRunResult run, List<CameraEvent> broad, CameraSettings settings) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (CameraEventKind kind : CameraEventKind.values()) counts.put(kind.name(), 0);
        List<CameraEvent> passed = FixedCameraAutoTune.filterEvents(broad, settings);
        for (CameraEvent event : FixedCameraAutoTune.capFrames(passed, settings.maxEventsPerFrame, new HashSet<>())) {
            if (!run.isPoorConditionEvent(event)) counts.merge(event.kind.name(), 1, Integer::sum);
        }
        return counts;
    }

    /** Whether the settings report this kind of event. */
    public static boolean enabled(CameraSettings settings, CameraEventKind kind) {
        return switch (kind) {
            case STREAK -> settings.streaksEnabled;
            case STREAK_TRACK -> settings.streakTracksEnabled;
            case DOTTED_TRAIL -> settings.dottedTrailsEnabled;
            case POINT_FLASH -> settings.pointFlashesEnabled;
        };
    }

    /** The four thresholds of these settings by kind name. */
    public static Map<String, Double> thresholds(CameraSettings settings) {
        return Map.of("STREAK", settings.streakSigma, "STREAK_TRACK", settings.streakTrackSigma,
                "DOTTED_TRAIL", settings.dottedTrailSigma, "POINT_FLASH", settings.pointFlashSigma);
    }

    /**
     * The profile of a saved run whose four thresholds these are; null for other thresholds.
     *
     * @param chosen the profile that was chosen, which counts when several have the same thresholds, or null
     */
    static AutoTuneProfile profileOf(TransientAutoTuneResult result, Map<String, Double> thresholds, AutoTuneProfile chosen) {
        if (chosen != null && thresholds.equals(result.profileSigmas.get(chosen.name()))) return chosen;
        for (AutoTuneProfile profile : AutoTuneProfile.values()) {
            if (thresholds.equals(result.profileSigmas.get(profile.name()))) return profile;
        }
        return null;
    }

    /** Sets every threshold, including values equal to the program defaults. */
    public static void apply(CameraSettings settings, Map<String, Double> values) {
        settings.streakSigma = values.get("STREAK");
        settings.streakTrackSigma = values.get("STREAK_TRACK");
        settings.dottedTrailSigma = values.get("DOTTED_TRAIL");
        settings.pointFlashSigma = values.get("POINT_FLASH");
    }
}
