/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.api;

import eu.startales.spacepixels.report.ReportExporter;
import eu.startales.spacepixels.report.ReportRequest;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.detection.AutoTuneCandidatePoolBuilder;
import eu.startales.spacepixels.detection.AutoTunerRunner;
import eu.startales.spacepixels.util.DebugOutput;
import eu.startales.spacepixels.detection.DetectionInputPreparation;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FrameCalibrationInspector;
import eu.startales.spacepixels.detection.PipelineExecutionData;
import eu.startales.spacepixels.detection.StandardDetectionPipelineService;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.AutoTunerResult;
import io.github.ppissias.jtransient.engine.ImageFrame;
import io.github.ppissias.jtransient.engine.TransientEngineProgressListener;

import java.io.File;
import java.util.List;
import java.util.Objects;

/**
 * Default implementation of the public SpacePixels pipeline API.
 * <p>
 * This implementation performs optional input preparation, optional Auto-Tune optimization,
 * standard pipeline execution, and optional HTML report export.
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

            SpacePixelsProgressListener progressListener = request.getProgressListener();
            var runOptions = request.getRunOptions();
            // Raw colour exposures are refused before any conversion would treat the mosaic as monochrome.
            var rawColour = eu.startales.spacepixels.fits.BayerMosaic.firstIn(request.getInputDirectory());
            if (rawColour != null) {
                throw new SpacePixelsPipelineException(rawColour.rawColourExplanation() + " Prepare them first, for example"
                        + " with Prepare Observing Session in the SpacePixels window, and run on the prepared folder.");
            }
            DetectionInputPreparation.PreparedDirectory preparedDirectory = DetectionInputPreparation.prepareInputDirectory(
                    request.getInputDirectory(),
                    request.getInputPreparationMode() == InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO,
                    request.getNegativeValueHandling() == NegativeValueHandling.ADD_OFFSET,
                    (percentage, message) -> emitScaledProgress(progressListener, 0, 15, percentage, message),
                    eu.startales.spacepixels.fits.ImageScaling.policy(request.getOutlierHandling()));

            emitProgress(progressListener, 15, "Validating FITS metadata for pipeline execution...");
            FitsFileInformation[] filesInfo;
            try (FitsImportService importer = new FitsImportService(preparedDirectory.getPreparedInputDirectory(), null)) {
                filesInfo = importer.readFiles();
            }
            applyDataQualityMasks(preparedDirectory.getPreparedInputDirectory(), filesInfo);

            FrameCalibrationInspector.InspectionResult inspection = FrameCalibrationInspector.inspect(filesInfo);
            String calibrationWarning = null;
            if (inspection.hasWarning()) {
                calibrationWarning = inspection.summary();
                if (request.isFailIfUncalibratedOrMisaligned()) {
                    throw new SpacePixelsPipelineException("Pipeline rejected dataset: " + calibrationWarning);
                }
                DebugOutput.println("Pipeline dataset warning: " + calibrationWarning);
            }

            AutoTunerResult autoTuneResult = null;
            if (request.isGenerateReport()) {
                String pathWarning = eu.startales.spacepixels.report.ReportPathWarnings.beforeDetection(
                        preparedDirectory.getPreparedInputDirectory(), false);
                if (pathWarning != null) java.util.logging.Logger.getLogger(DefaultSpacePixelsPipelineApi.class.getName())
                        .warning(pathWarning);
            }
            int pipelineStartPercent = 15;
            DetectionConfig pipelineBaseConfig = baseConfig.clone();
            if (request.getAutoTuneProfile() != null) {
                pipelineStartPercent = 35;
                autoTuneResult = runAutoTune(
                        filesInfo,
                        pipelineBaseConfig.clone(),
                        request.getAutoTuneMaxCandidateFrames(),
                        request.getAutoTuneProfile(),
                        (percentage, message) -> emitScaledProgress(progressListener, 15, 35, percentage, message));
                DebugOutput.println(autoTuneResult.telemetryReport);
                pipelineBaseConfig = autoTuneResult.optimizedConfig.clone();
            }

            int pipelineEndPercent = request.isGenerateReport() ? 90 : 100;
            final int finalPipelineStartPercent = pipelineStartPercent;
            final int finalPipelineEndPercent = pipelineEndPercent;
            StandardDetectionPipelineService detection = new StandardDetectionPipelineService();
            // Headless runs have no session: the correction and the catalogue are read from the frames' folder once.
            PipelineExecutionData executionData = detection.runDetectionPipeline(
                    pipelineBaseConfig, filesInfo,
                    (percentage, message) -> emitScaledProgress(progressListener, finalPipelineStartPercent, finalPipelineEndPercent, percentage, message),
                    runOptions, null);

            File reportFile = null;
            File exportDirectory = null;
            if (request.isGenerateReport()) {
                emitProgress(progressListener, 90, request.isReportDataOnly()
                        ? "Writing report data..." : "Exporting tracks and generating HTML report...");
                ReportRequest reportRequest = new ReportRequest(executionData.getPipelineResult(),
                        executionData.getRawFramesForExport(), executionData.getFilesInformation(), null,
                        executionData.getEffectiveConfig(), executionData.getReportContext(), null,
                        (percentage, message) -> emitScaledProgress(progressListener, 90, 100, percentage, message));
                reportFile = request.isReportDataOnly()
                        ? ReportExporter.exportData(reportRequest) : ReportExporter.export(reportRequest);
                if (reportFile == null) {
                    throw new SpacePixelsPipelineException("Pipeline completed without producing an export report.");
                }
                exportDirectory = reportFile.getParentFile();
                emitProgress(progressListener, 100, "Finished!");
            } else {
                emitProgress(progressListener, 100, "Pipeline finished.");
            }

            return new SpacePixelsPipelineResult(
                    request.getInputDirectory(),
                    preparedDirectory.getPreparedInputDirectory(),
                    preparedDirectory.isInputWasPrepared(),
                    executionData.getFilesInformation(),
                    baseConfig,
                    executionData.getEffectiveConfig(),
                    autoTuneResult != null,
                    request.getAutoTuneProfile(),
                    autoTuneResult == null ? null : autoTuneResult.telemetryReport,
                    executionData.getPipelineResult(),
                    exportDirectory,
                    reportFile,
                    calibrationWarning);
        } catch (SpacePixelsPipelineException e) {
            throw e;
        } catch (Exception e) {
            throw new SpacePixelsPipelineException("SpacePixels pipeline execution failed: " + e.getMessage(), e);
        }
    }

    private static AutoTunerResult runAutoTune(FitsFileInformation[] filesInfo,
                                                                   DetectionConfig baseConfig,
                                                                   int autoTuneMaxCandidateFrames,
                                                                   AutoTuneProfile profile,
                                                                   SpacePixelsProgressListener progressListener) throws Exception {
        if (filesInfo == null || filesInfo.length < SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES) {
            throw new SpacePixelsPipelineException("Auto-Tune requires at least " + SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES +
                    " frames, but only " + (filesInfo == null ? 0 : filesInfo.length) + " were available.");
        }

        // The areas the run will leave out: the folder's saved ones, as the detection reads them.
        var excludedAreas = eu.startales.spacepixels.detection.ExcludedAreas.forRun(filesInfo, null);
        AutoTuneCandidatePoolBuilder.CandidatePool candidateFrames = AutoTuneCandidatePoolBuilder.candidatePool(
                filesInfo,
                baseConfig,
                autoTuneMaxCandidateFrames,
                (percentage, message) -> emitProgress(progressListener, percentage, message),
                eu.startales.spacepixels.config.VisualizationSettings.defaults(), excludedAreas);

        emitProgress(progressListener, 50, "Starting mathematical tuning algorithms...");

        TransientEngineProgressListener autoTuneListener = (enginePercent, message) ->
                emitProgress(progressListener,
                        50 + (int) ((enginePercent / 100.0f) * 50),
                        "Tuning: " + message);

        AutoTunerResult result =
                AutoTunerRunner.run(candidateFrames, baseConfig, profile, autoTuneListener,
                        eu.startales.spacepixels.config.VisualizationSettings.defaults(), excludedAreas);

        if (result == null || !result.success || result.optimizedConfig == null) {
            throw new SpacePixelsPipelineException("Auto-Tune did not return an optimized configuration.");
        }

        if (result.optimizedConfig.growSigmaMultiplier > result.optimizedConfig.detectionSigmaMultiplier) {
            result.optimizedConfig.growSigmaMultiplier = result.optimizedConfig.detectionSigmaMultiplier;
        }

        emitProgress(progressListener, 100, "Auto-Tuning complete.");
        return result;
    }

    private static void emitScaledProgress(SpacePixelsProgressListener progressListener,
                                           int startPercent,
                                           int endPercent,
                                           int percentage,
                                           String message) {
        emitProgress(progressListener, scaleProgress(percentage, startPercent, endPercent), message);
    }

    private static int scaleProgress(int percentage, int startPercent, int endPercent) {
        int boundedPercent = Math.max(0, Math.min(100, percentage));
        return startPercent + (int) Math.round((boundedPercent / 100.0d) * (endPercent - startPercent));
    }

    private static void emitProgress(SpacePixelsProgressListener progressListener, int percentage, String message) {
        if (progressListener != null) {
            progressListener.onProgress(Math.max(0, Math.min(100, percentage)), message);
        }
    }

    /**
     * Derives the session's excluded areas from its frames' data-quality masks when there are any (the same step as
     * the window's import), and logs what was excluded. A mask that cannot be read is logged, not a failed run.
     */
    private static void applyDataQualityMasks(java.io.File sessionFolder, FitsFileInformation[] files) {
        var log = java.util.logging.Logger.getLogger(DefaultSpacePixelsPipelineApi.class.getName());
        try {
            var outcome = eu.startales.spacepixels.detection.DataQualityAreas.apply(sessionFolder, files);
            if (outcome != null) log.info(outcome.message());
        } catch (java.io.IOException failure) {
            log.warning("Data-quality masks were not applied: " + failure.getMessage());
        }
    }
}
