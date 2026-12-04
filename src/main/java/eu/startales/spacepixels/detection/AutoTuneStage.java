/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.FitsFileInformation;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.AutoTunerResult;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import io.github.ppissias.jtransient.engine.TransientEngineProgressListener;

import java.io.IOException;
import java.util.List;

/**
 * The Auto-Tune stage, one implementation for every caller (DEVELOPER.md, Entry points to the engine): the detection
 * operation, the window's standalone **Auto-Tune** and iterative detection. It selects the candidate frames
 * ({@link AutoTuneCandidatePoolBuilder}), runs the calibrated tuner ({@link AutoTunerRunner}) on the run's excluded
 * areas, and keeps the grow threshold at or below the detection threshold. Progress: 0-50 % choosing the frames, 50-100 %
 * tuning. A tuner that ran but found no settings is returned as it is ({@link AutoTunerResult#success} false): the
 * caller decides what that means (the window shows it, a run applies its policy).
 */
public final class AutoTuneStage {
    private AutoTuneStage() { }

    /**
     * Tunes {@code baseConfig} (not changed) on up to {@code maxFrames} candidate frames.
     *
     * @param visualization the rendering choices of a live view, when one is open
     * @throws IOException with fewer frames than Auto-Tune needs
     */
    public static AutoTunerResult run(FitsFileInformation[] files, DetectionConfig baseConfig, int maxFrames,
                                      AutoTuneProfile profile, VisualizationSettings visualization,
                                      List<ExcludedArea> excludedAreas, TransientEngineProgressListener progress) throws Exception {
        return run(files, baseConfig, maxFrames, profile, visualization, excludedAreas, FrameExclusions.none(), progress);
    }

    /** As {@link #run(FitsFileInformation[], DetectionConfig, int, AutoTuneProfile, VisualizationSettings, List,
     * TransientEngineProgressListener)}, never tuning on the frames the user left out. */
    public static AutoTunerResult run(FitsFileInformation[] files, DetectionConfig baseConfig, int maxFrames,
                                      AutoTuneProfile profile, VisualizationSettings visualization,
                                      List<ExcludedArea> excludedAreas, FrameExclusions excludedFrames,
                                      TransientEngineProgressListener progress) throws Exception {
        if (files == null || files.length < SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES) {
            throw new IOException("Auto-Tune requires at least " + SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES
                    + " frames, but only " + (files == null ? 0 : files.length) + " were available.");
        }
        DetectionConfig base = baseConfig.clone();
        AutoTuneCandidatePoolBuilder.CandidatePool pool = AutoTuneCandidatePoolBuilder.candidatePool(files, base, maxFrames,
                (percent, message) -> emit(progress, percent, message), visualization, excludedAreas, excludedFrames);
        try {
            emit(progress, 50, "Starting mathematical tuning algorithms...");
            AutoTunerResult result = AutoTunerRunner.run(pool, base, profile,
                    (percent, message) -> emit(progress, 50 + percent / 2, "Tuning: " + message), visualization, excludedAreas);
            // The grow threshold never above the detection threshold, whatever the tuner chose.
            if (result != null && result.optimizedConfig != null
                    && result.optimizedConfig.growSigmaMultiplier > result.optimizedConfig.detectionSigmaMultiplier) {
                result.optimizedConfig.growSigmaMultiplier = result.optimizedConfig.detectionSigmaMultiplier;
            }
            emit(progress, 100, "Auto-Tuning complete.");
            return result;
        } finally {
            pool.frames().clear();
        }
    }

    private static void emit(TransientEngineProgressListener progress, int percent, String message) {
        if (progress != null) progress.onProgressUpdate(Math.max(0, Math.min(100, percent)), message);
    }
}
