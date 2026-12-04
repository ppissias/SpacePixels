/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.tasks;

import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.AutoTunerResult;
import io.github.ppissias.jtransient.execution.CancellationScope;

import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.jobs.Job;
import eu.startales.spacepixels.jobs.JobContext;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.detection.AutoTuneCandidatePoolBuilder;
import eu.startales.spacepixels.detection.AutoTuneStage;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.FitsFileInformation;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.ImageFrame;
import io.github.ppissias.jtransient.engine.TransientEngineProgressListener;

import java.util.List;
import java.util.logging.Logger;

/**
 * Runs the chosen Auto-Tuner on a pool of the session's frames. The result is the tuner's answer, which says itself
 * whether it found usable settings.
 */
public class AutoTuneTask implements Job<AutoTunerResult> {

    private static final Logger LOGGER = Logger.getLogger(AutoTuneTask.class.getName());

    private final FitsFileInformation[] filesInfo;
    private final DetectionConfig baseConfig;
    private final int autoTuneMaxCandidateFrames;
    private final AutoTuneProfile profile;
    private final List<io.github.ppissias.jtransient.engine.ExcludedArea> excludedAreas;
    private final eu.startales.spacepixels.detection.FrameExclusions excludedFrames;
    private RunPreviewSink previews;
    private VisualizationSettings visualization = VisualizationSettings.defaults();

    public AutoTuneTask(FitsFileInformation[] filesInfo,
                        DetectionConfig baseConfig,
                        int autoTuneMaxCandidateFrames,
                        AutoTuneProfile profile) {
        this(filesInfo, baseConfig, autoTuneMaxCandidateFrames, profile, List.of());
    }

    /** A tune that measures without the session's excluded areas, captured at admission. */
    public AutoTuneTask(FitsFileInformation[] filesInfo, DetectionConfig baseConfig, int autoTuneMaxCandidateFrames,
                        AutoTuneProfile profile, List<io.github.ppissias.jtransient.engine.ExcludedArea> excludedAreas) {
        this(filesInfo, baseConfig, autoTuneMaxCandidateFrames, profile, excludedAreas,
                eu.startales.spacepixels.detection.FrameExclusions.none());
    }

    /** A tune without the session's excluded areas and frames, captured at admission. */
    public AutoTuneTask(FitsFileInformation[] filesInfo, DetectionConfig baseConfig, int autoTuneMaxCandidateFrames,
                        AutoTuneProfile profile, List<io.github.ppissias.jtransient.engine.ExcludedArea> excludedAreas,
                        eu.startales.spacepixels.detection.FrameExclusions excludedFrames) {
        this.filesInfo = filesInfo;
        this.baseConfig = baseConfig;
        this.autoTuneMaxCandidateFrames = autoTuneMaxCandidateFrames;
        this.profile = profile;
        this.excludedAreas = List.copyOf(excludedAreas);
        this.excludedFrames = excludedFrames == null ? eu.startales.spacepixels.detection.FrameExclusions.none() : excludedFrames;
    }

    @Override
    public JobOutcome<AutoTunerResult> run(JobContext context) throws Exception {
        try (CancellationScope cancellation = CancellationScope.open(context::isCancelled);
             RunPreviewScope preview = previews == null ? null : RunPreviewScope.open(previews)) {
            CancellationScope.check();
            return runCancellable(context);
        }
    }

    /** Captures the job's live-view destination and immutable rendering choices before admission. */
    public AutoTuneTask showingPreviews(RunPreviewSink sink, VisualizationSettings settings) {
        previews = sink;
        visualization = settings;
        return this;
    }

    /**
     * The shared Auto-Tune stage ({@link AutoTuneStage}); the window shows the result, including a tuner that found no
     * settings, and decides whether to apply it.
     */
    private JobOutcome<AutoTunerResult> runCancellable(JobContext context) throws Exception {
        if (filesInfo == null || filesInfo.length < SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES) {
            throw new IllegalStateException("Not enough frames to run Auto-Tuning.");
        }
        LOGGER.info("Auto-Tuner evaluating up to " + autoTuneMaxCandidateFrames + " candidate frames from " + filesInfo.length
                + " inputs with profile " + profile + ".");
        AutoTunerResult result = AutoTuneStage.run(filesInfo, baseConfig, autoTuneMaxCandidateFrames, profile, visualization,
                excludedAreas, excludedFrames, context::progress);
        context.progress(100, "Auto-Tuning complete!");
        return JobOutcome.completed(result);
    }
}
