/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.util.Set;

/**
 * Inputs of one fixed-camera transient analysis run. Geometry, foreground, star shape, motion and
 * detection settings come from the captured camera settings snapshot.
 */
public final class TransientRequest {
    /** Fewest dots the window and command line let a dotted trail need: two spacings to compare. */
    public static final int MIN_DOTS_LOWEST = 3;
    /** Most dots the window and command line let a dotted trail need. */
    public static final int MIN_DOTS_HIGHEST = 100;
    /** Highest per-frame event limit the window and command line accept. */
    public static final int MAX_EVENTS_HIGHEST = 100_000;

    /** Folder holding the fixed-camera frames. */
    public final File folder;
    /** Output folder, or null to create a new {@code transients_<timestamp>} folder inside the input folder. */
    public final File outputFolder;
    /** Excluded areas JSON file, or null. */
    public final File excludeFile;
    /** True to stop after screening and write only the screening report and JSON. */
    public final boolean screenOnly;
    /** Camera clock offset east of UTC in seconds, or null to keep recorded times as they are. */
    public final Double clockOffsetSeconds;
    /** True to run again even when the output folder already has a complete {@code transients.json}. */
    public final boolean again;
    /** Camera screening and detection settings snapshot. */
    public final CameraSettings cameraSettings;
    /** Auto-Tune sensitivity level, or null when Auto-Tune is off. */
    public final AutoTuneProfile autoTuneLevel;
    /** Point-flash null target in events per hour, or null to use the level target. */
    public final Double autoTunePointTarget;
    /** True when the caller set the streak threshold explicitly (it overrides Auto-Tune). */
    public final boolean overrideStreakSigma;
    /** True when the caller set the streak-track threshold explicitly. */
    public final boolean overrideStreakTrackSigma;
    /** True when the caller set the dotted-trail threshold explicitly. */
    public final boolean overrideDottedTrailSigma;
    /** True when the caller set the point-flash threshold explicitly. */
    public final boolean overridePointFlashSigma;
    /** Siril CLI executable for camera RAW files, or null/blank when RAW decoding is not configured. */
    public final String sirilExecutablePath;
    /** True to keep the half-size RAW mono cache after the report is written. */
    public final boolean keepRawCache;
    /** True to measure injected detection sensitivity; false when skipped. */
    public final boolean measureSensitivity;
    /** File names in {@link #folder} to leave out of the run, for example the smaller frame sets; empty for all files. */
    public final Set<String> excludedFileNames;
    /**
     * True to save the camera RAW frames Siril decodes in a {@code prepared_<date>_<time>} folder inside
     * {@link #folder}, so later runs on the folder need not decode them again. Frames saved earlier are used
     * whether or not this is set.
     */
    public final boolean saveConvertedFrames;

    /**
     * Creates a request with default fixed-camera settings.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, new CameraSettings());
    }

    /**
     * Creates a request with captured camera settings.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                null, null, false, false, false, false, null, false);
    }

    /**
     * Creates a request with Auto-Tune options and explicit threshold overrides.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     * @param autoTuneLevel Auto-Tune level, or null off
     * @param autoTunePointTarget point-flash null target in events per hour, or null for level target
     * @param overrideStreakSigma true when the streak sigma option was given explicitly
     * @param overrideStreakTrackSigma true when the streak-track sigma option was given explicitly
     * @param overrideDottedTrailSigma true when the dotted-trail sigma option was given explicitly
     * @param overridePointFlashSigma true when the point-flash sigma option was given explicitly
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, null, false);
    }

    /**
     * Creates a request with Auto-Tune options, explicit threshold overrides and an optional Siril path.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     * @param autoTuneLevel Auto-Tune level, or null off
     * @param autoTunePointTarget point-flash null target or null
     * @param overrideStreakSigma true when streak sigma was given explicitly
     * @param overrideStreakTrackSigma true when streak-track sigma was given explicitly
     * @param overrideDottedTrailSigma true when dotted-trail sigma was given explicitly
     * @param overridePointFlashSigma true when point-flash sigma was given explicitly
     * @param sirilExecutablePath Siril CLI path for camera RAW decoding, or null
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                            String sirilExecutablePath) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, sirilExecutablePath, false);
    }

    /**
     * Creates a request with Auto-Tune, overrides, a Siril path and the RAW cache option.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     * @param autoTuneLevel Auto-Tune level, or null off
     * @param autoTunePointTarget point-flash null target or null
     * @param overrideStreakSigma true when streak sigma was given explicitly
     * @param overrideStreakTrackSigma true when streak-track sigma was given explicitly
     * @param overrideDottedTrailSigma true when dotted-trail sigma was given explicitly
     * @param overridePointFlashSigma true when point-flash sigma was given explicitly
     * @param sirilExecutablePath Siril CLI path for camera RAW decoding, or null
     * @param keepRawCache true to keep the RAW mono cache after the report
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                            String sirilExecutablePath, boolean keepRawCache) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, sirilExecutablePath, keepRawCache,
                autoTuneLevel != null);
    }

    /**
     * Creates a request with every fixed-camera option, including whether injected sensitivity is measured.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     * @param autoTuneLevel Auto-Tune level, or null off
     * @param autoTunePointTarget point-flash null target or null
     * @param overrideStreakSigma true when streak sigma was given explicitly
     * @param overrideStreakTrackSigma true when streak-track sigma was given explicitly
     * @param overrideDottedTrailSigma true when dotted-trail sigma was given explicitly
     * @param overridePointFlashSigma true when point-flash sigma was given explicitly
     * @param sirilExecutablePath Siril CLI path for camera RAW decoding, or null
     * @param keepRawCache true to keep the RAW mono cache after the report
     * @param measureSensitivity true to measure injected detection sensitivity
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                            String sirilExecutablePath, boolean keepRawCache, boolean measureSensitivity) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, sirilExecutablePath, keepRawCache,
                measureSensitivity, null);
    }

    /**
     * Creates a request with every fixed-camera option and file names to leave out of the run.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     * @param autoTuneLevel Auto-Tune level, or null off
     * @param autoTunePointTarget point-flash null target or null
     * @param overrideStreakSigma true when streak sigma was given explicitly
     * @param overrideStreakTrackSigma true when streak-track sigma was given explicitly
     * @param overrideDottedTrailSigma true when dotted-trail sigma was given explicitly
     * @param overridePointFlashSigma true when point-flash sigma was given explicitly
     * @param sirilExecutablePath Siril CLI path for camera RAW decoding, or null
     * @param keepRawCache true to keep the RAW mono cache after the report
     * @param measureSensitivity true to measure injected detection sensitivity
     * @param excludedFileNames file names in the folder to skip, or null for none
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                            String sirilExecutablePath, boolean keepRawCache, boolean measureSensitivity,
                            Set<String> excludedFileNames) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, sirilExecutablePath, keepRawCache,
                measureSensitivity, excludedFileNames, false);
    }

    /**
     * Creates a request with every fixed-camera option, file names to leave out of the run, and whether to save the
     * frames Siril decodes for later runs.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     * @param autoTuneLevel Auto-Tune level, or null off
     * @param autoTunePointTarget point-flash null target or null
     * @param overrideStreakSigma true when streak sigma was given explicitly
     * @param overrideStreakTrackSigma true when streak-track sigma was given explicitly
     * @param overrideDottedTrailSigma true when dotted-trail sigma was given explicitly
     * @param overridePointFlashSigma true when point-flash sigma was given explicitly
     * @param sirilExecutablePath Siril CLI path for camera RAW decoding, or null
     * @param keepRawCache true to keep the RAW mono cache after the report
     * @param measureSensitivity true to measure injected detection sensitivity
     * @param excludedFileNames file names in the folder to skip, or null for none
     * @param saveConvertedFrames true to save decoded RAW frames in the source folder for later runs
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                            String sirilExecutablePath, boolean keepRawCache, boolean measureSensitivity,
                            Set<String> excludedFileNames, boolean saveConvertedFrames) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, cameraSettings,
                autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, sirilExecutablePath, keepRawCache,
                measureSensitivity, excludedFileNames, saveConvertedFrames, Storage.FRESH);
    }

    /** Storage and reuse choices captured with the input snapshot. */
    public record Storage(boolean saveCandidates, boolean reuse, boolean regenerate, String expectedRunId,
                          boolean tuneOnly) {
        /** Run normally and save just the calibration if Auto-Tune runs. */
        public static final Storage FRESH = new Storage(false, false, false, null);
        /** Stop after Auto-Tune: its results and candidates are saved beside the frames and no report is written. */
        public static final Storage TUNE_ONLY = new Storage(true, false, false, null, true);

        /** A report replay uses saved thresholds and never replaces the calibration. */
        public Storage {
            if (regenerate) reuse = true;
            if (reuse && saveCandidates) throw new IllegalArgumentException("Choose saving or reusing candidates.");
            if (tuneOnly && !saveCandidates) throw new IllegalArgumentException("Auto-Tune alone saves its candidates.");
        }

        /** A run that writes a report. */
        public Storage(boolean saveCandidates, boolean reuse, boolean regenerate, String expectedRunId) {
            this(saveCandidates, reuse, regenerate, expectedRunId, false);
        }
    }

    /** Optional calibration and candidate reuse for this run. */
    public final Storage storage;

    /** Returns a copy with the requested storage policy, suppressing fresh injections on reuse. */
    public TransientRequest withStorage(Storage options) {
        if (options.saveCandidates() && (autoTuneLevel == null || screenOnly)) {
            throw new IllegalArgumentException("Saving candidates requires a full Auto-Tune run.");
        }
        if (options.reuse() && screenOnly) throw new IllegalArgumentException("Reuse requires a full report.");
        return new TransientRequest(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again,
                cameraSettings, autoTuneLevel, autoTunePointTarget, overrideStreakSigma, overrideStreakTrackSigma,
                overrideDottedTrailSigma, overridePointFlashSigma, sirilExecutablePath, keepRawCache,
                measureSensitivity && !options.reuse(), excludedFileNames, saveConvertedFrames, options);
    }

    /** Captures all work and storage options. */
    private TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings,
                            AutoTuneProfile autoTuneLevel, Double autoTunePointTarget,
                            boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                            boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                            String sirilExecutablePath, boolean keepRawCache, boolean measureSensitivity,
                            Set<String> excludedFileNames, boolean saveConvertedFrames, Storage storage) {
        this.storage = storage;
        this.folder = folder;
        this.outputFolder = outputFolder;
        this.excludeFile = excludeFile;
        this.screenOnly = screenOnly;
        this.clockOffsetSeconds = clockOffsetSeconds;
        this.again = again;
        this.cameraSettings = cameraSettings == null ? new CameraSettings() : cameraSettings.copy();
        this.autoTuneLevel = autoTuneLevel;
        this.autoTunePointTarget = autoTunePointTarget;
        this.overrideStreakSigma = overrideStreakSigma;
        this.overrideStreakTrackSigma = overrideStreakTrackSigma;
        this.overrideDottedTrailSigma = overrideDottedTrailSigma;
        this.overridePointFlashSigma = overridePointFlashSigma;
        this.sirilExecutablePath = sirilExecutablePath;
        this.keepRawCache = keepRawCache;
        this.measureSensitivity = measureSensitivity;
        this.excludedFileNames = excludedFileNames == null ? Set.of() : Set.copyOf(excludedFileNames);
        this.saveConvertedFrames = saveConvertedFrames;
    }
}
