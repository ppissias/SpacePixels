/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.api;

import eu.startales.spacepixels.detection.DetectionOperation;
import eu.startales.spacepixels.util.DebugOutput;
import io.github.ppissias.jtransient.config.DetectionConfig;

import java.util.Locale;
import java.util.Objects;

/**
 * Default implementation of the public SpacePixels pipeline API: an adapter that maps the request onto the shared
 * detection operation ({@code DetectionOperation}), which the window and the command lines run too. It performs
 * optional input preparation, the data-quality masks, the quality check, optional Auto-Tune, detection and optional
 * report export, with the request's policies where the run can stop or choose.
 *
 * <p>Auto-Tune uses independent per-operation engine options without temporarily changing shared sample settings.
 */
public final class DefaultSpacePixelsPipelineApi implements SpacePixelsPipelineApi {

    /**
     * {@inheritDoc}
     */
    @Override
    public SpacePixelsPipelineResult run(SpacePixelsPipelineRequest request) throws SpacePixelsPipelineException {
        Objects.requireNonNull(request, "request");
        try (var diagnostics = DebugOutput.openEngineDiagnostics()) {
            DetectionConfig baseConfig = request.getDetectionConfig();
            if (baseConfig == null) {
                baseConfig = new DetectionConfig();
            }
            SpacePixelsProgressListener listener = request.getProgressListener();
            DetectionOperation.Result result = DetectionOperation.run(DetectionOperation.Request.forFolder(request.getInputDirectory())
                    .config(baseConfig)
                    .options(request.getRunOptions())
                    .policies(request.getPolicies())
                    .preparation(request.getInputPreparationMode() == InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO,
                            request.getNegativeValueHandling() == NegativeValueHandling.ADD_OFFSET,
                            eu.startales.spacepixels.fits.ImageScaling.policy(request.getOutlierHandling()))
                    .autoTune(request.getAutoTuneProfile(), request.getAutoTuneMaxCandidateFrames())
                    .export(!request.isGenerateReport() ? DetectionOperation.Export.NONE
                            : request.isReportDataOnly() ? DetectionOperation.Export.DATA : DetectionOperation.Export.HTML, null)
                    .logReportPathWarning(true)
                    .progress(listener == null ? null : (percent, message) -> listener.onProgress(percent, message)));
            SpacePixelsPipelineResult done = new SpacePixelsPipelineResult(
                    request.getInputDirectory(),
                    result.preparedDirectory(),
                    result.inputWasPrepared(),
                    result.files(),
                    baseConfig,
                    result.effectiveConfig(),
                    result.autoTune() != null,
                    request.getAutoTuneProfile(),
                    result.autoTune() == null ? null : result.autoTune().telemetryReport,
                    result.pipelineResult(),
                    result.reportFile() == null ? null : result.reportFile().getParentFile(),
                    result.reportFile(),
                    result.calibrationWarning(),
                    result.outcomes().stream().map(DefaultSpacePixelsPipelineApi::outcome).toList());
            var check = result.frameCheck();
            if (check != null) {
                done.frameCheck(check.flagged().stream().map(frame -> new SpacePixelsPipelineResult.FlaggedFrame(
                                frame.number(), frame.fileName(), frame.detections(), frame.events(), frame.lines().size(),
                                frame.skyStructure(), frame.unevenSky())).toList(),
                        check.median(), check.limit(), result.frameCheckBoard());
            }
            return done;
        } catch (SpacePixelsPipelineException e) {
            throw e;
        } catch (DetectionOperation.StoppedException e) {
            throw new SpacePixelsPipelineException(e.getMessage(), e, stageName(e.stage()));
        } catch (Exception e) {
            throw new SpacePixelsPipelineException("SpacePixels pipeline execution failed: " + e.getMessage(), e);
        }
    }

    /** The public form of a stage's outcome: lower-case, hyphenated names. */
    static PipelineStageOutcome outcome(DetectionOperation.Outcome outcome) {
        return new PipelineStageOutcome(stageName(outcome.stage()),
                outcome.status().name().toLowerCase(Locale.ROOT), outcome.message());
    }

    private static String stageName(DetectionOperation.Stage stage) {
        return stage.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
