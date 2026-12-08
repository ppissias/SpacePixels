/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.report.ReportRunContext;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.ImageFrame;
import io.github.ppissias.jtransient.engine.JTransientEngine;
import io.github.ppissias.jtransient.engine.PipelineResult;
import io.github.ppissias.jtransient.engine.TransientEngineProgressListener;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.util.DebugOutput;

/**
 * Runs the standard JTransient detection path and exports the resulting report artifacts.
 *
 * <p>The service keeps no state: each run receives its frames, settings, application options
 * ({@link eu.startales.spacepixels.config.DetectionRunOptions}) and sky data explicitly, and hands its results to the
 * caller. Detect Moving Targets, Detect Iteratively and the API create one where they run it.</p>
 */
public final class StandardDetectionPipelineService {

    /**
     * The report file (null when the report was declined), the counts the report decision saw, and the frame check
     * with its board (null when no frame was flagged or there was no report).
     */
    public record RunResult(File report, DetectionSummary summary, FrameDetectionCheck.Result frameCheck, File frameCheckBoard) {
        /** A result without a frame check. */
        public RunResult(File report, DetectionSummary summary) {
            this(report, summary, FrameDetectionCheck.Result.none(), null);
        }
    }

    /**
     * Detects on the session's frames and writes the full report: {@link DetectionOperation} with the window's report
     * decision ({@code safetyPrompt}, null writes everything). As soon as the detection finishes, before the report
     * decision and export, the run's overlays go to {@code detected} (null: nobody wants them), on the calling thread;
     * they survive a declined report and a failed or cancelled export.
     */
    public RunResult run(DetectionConfig config, FitsFileInformation[] cachedFileInfo,
                         DetectionSafetyPrompt safetyPrompt, TransientEngineProgressListener progressListener,
                         File outputDirectory, DetectionRunOptions options, SkySnapshot sky,
                         Consumer<DetectionOverlays> detected) throws Exception {
        DetectionOperation.Result result = DetectionOperation.run(DetectionOperation.Request.forSession(cachedFileInfo, sky)
                .config(config == null ? new DetectionConfig() : config)
                .options(options)
                .reportDecider(safetyPrompt)
                .export(DetectionOperation.Export.HTML, outputDirectory)
                .progress(progressListener)
                .overlays(detected));
        return new RunResult(result.reportFile(), result.summary(), result.frameCheck(), result.frameCheckBoard());
    }

    /**
     * Freezes configuration, metadata, WCS and catalogue before the first progress callback or FITS read. {@code sky}
     * is the session's correction and catalogue; null reads them from the frames' folder.
     */
    public PipelineExecutionData runDetectionPipeline(DetectionConfig config,
            FitsFileInformation[] cachedFileInfo, TransientEngineProgressListener progressListener,
            DetectionRunOptions options, SkySnapshot sky) throws Exception {
        ReportRunContext reportContext = ReportRunContext.capture(options, cachedFileInfo, sky);
        cachedFileInfo = reportContext.filesInformation();
        DetectionConfig capturedConfig = config == null ? null : config.clone();
        long startTime = System.currentTimeMillis();
        int numFrames = cachedFileInfo.length;

        DebugOutput.println("\n--- Preparing " + numFrames + " FITS files for JTransient Engine ---");
        DetectionConfig effectiveConfig = DetectionPipelineSupport.createEffectiveDetectionConfig(capturedConfig, numFrames);

        SessionFrameStore frameStore = new SessionFrameStore(
                cachedFileInfo,
                reportContext.excludedFrames(),
                effectiveConfig.runsTrailedFaintMoverSearch(),
                null);
        List<short[][]> rawFramesForExport = frameStore.asFrameList();

        int engineProgressBase;
        if (frameStore.isResidentMode()) {
            DebugOutput.println("\n--- Loading " + numFrames + " FITS files into resident frame store ---");
            for (int i = 0; i < numFrames; i++) {
                if (progressListener != null) {
                    int percent = (int) (((float) i / numFrames) * 20);
                    progressListener.onProgressUpdate(percent, "Loading frame " + (i + 1) + " of " + numFrames + "...");
                }
                ImageFrame loaded = frameStore.load(i);
                short[][] imageData = loaded.pixelData;
                long timestamp = cachedFileInfo[i].getObservationTimestamp();
                int frameNumber = i + 1;
                RunPreviewScope.offer(frameNumber == 1, () -> RunPreview.of(
                        PreviewThumbnails.frame(imageData, options.visualization().getAutoStretchBlackSigma(),
                                options.visualization().getAutoStretchWhiteSigma()),
                        PreviewThumbnails.frameCaption(frameNumber, numFrames, timestamp)));
            }
            engineProgressBase = 20;
        } else {
            if (progressListener != null) {
                progressListener.onProgressUpdate(0, "Loading " + numFrames + " frames on demand...");
            }
            if (numFrames > 0) {
                short[][] firstPixels = frameStore.load(0).pixelData;
                long firstTimestamp = cachedFileInfo[0].getObservationTimestamp();
                RunPreviewScope.offer(true, () -> RunPreview.of(
                        PreviewThumbnails.frame(firstPixels, options.visualization().getAutoStretchBlackSigma(),
                                options.visualization().getAutoStretchWhiteSigma()),
                        PreviewThumbnails.frameCaption(1, numFrames, firstTimestamp)));
            }
            engineProgressBase = 5;
        }

        if (DebugOutput.isEnabled()) {
            List<ImageFrame> metadataOnly = new ArrayList<>(numFrames);
            for (int i = 0; i < numFrames; i++) {
                File currentFile = new File(cachedFileInfo[i].getFilePath());
                metadataOnly.add(new ImageFrame(i, currentFile.getName(), null,
                        cachedFileInfo[i].getObservationTimestamp(), cachedFileInfo[i].getExposureDurationMillis(),
                        reportContext.excludedFrames().isExcluded(currentFile.getName())));
            }
            DetectionPipelineSupport.logPipelineFrameTimingPayload("Standard pipeline", metadataOnly, cachedFileInfo);
        }

        DebugOutput.println("\n--- Passing frame store to JTransient Engine ---");
        if (progressListener != null) {
            progressListener.onProgressUpdate(engineProgressBase, "Initializing JTransient Engine...");
        }

        JTransientEngine engine = new JTransientEngine(ComputeOptionsMapper.from(options.applicationConfig()));
        // The picture from loading stays, marked as such, until the engine's first stage finishes.
        RunPreviewScope.offer(true, () -> RunPreview.captionOnly("Picture from loading · the detection is running"));
        LiveFindings liveFindings = LiveFindings.forCurrentRun(rawFramesForExport, options.visualization());

        PipelineResult result;
        int engineProgressSpan = 100 - engineProgressBase;
        try (var diagnostics = DebugOutput.openEngineDiagnostics()) {
            result = engine.runPipeline(numFrames, frameStore, effectiveConfig, progressListener == null ? null
                    : (percent, message) -> progressListener.onProgressUpdate(
                            engineProgressBase + (int) (percent * (engineProgressSpan / 100.0)), message),
                    null, liveFindings, reportContext.excludedAreas());
        } finally {
            engine.shutdown();
            if (liveFindings != null) {
                liveFindings.close();
            }
        }

        if (DebugOutput.isEnabled()) {
            DebugOutput.println("Frame store I/O -> fullReads=" + frameStore.fullReadCount()
                    + ", rowReads=" + frameStore.rowReadCount()
                    + ", cacheHits=" + frameStore.cacheHitCount()
                    + ", resident=" + (frameStore.residentFrameBytes() >> 20) + " MiB");
        }

        // The point-like search, then the short-trail search; a run in "both" mode has both.
        var searches = result.telemetry == null ? new io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry[0]
                : new io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry[]{
                        result.telemetry.faintMoverSearchTelemetry, result.telemetry.trailedFaintMoverSearchTelemetry};
        for (var fm : searches) {
            if (fm == null) continue;
            var logger = java.util.logging.Logger.getLogger(StandardDetectionPipelineService.class.getName());
            String name = fm.trailScoring ? "Trailed faint-mover" : "Faint-mover";
            String deviceLabel = fm.coarseDevice != null && !fm.coarseDevice.isEmpty() ? fm.coarseDevice : "CPU";
            logger.info(name + " coarse search: path=" + fm.coarsePath + ", device=" + deviceLabel
                    + ", reason=" + fm.coarseReason);
            if (fm.cpuFallbackTiles > 0) {
                logger.warning(name + " search fell back to CPU on " + fm.cpuFallbackTiles
                        + " tile(s): " + fm.coarseReason);
            }
        }

        long pipelineDuration = System.currentTimeMillis() - startTime;
        DebugOutput.println("Total Pipeline Time: " + pipelineDuration + "ms");

        return new PipelineExecutionData(result, effectiveConfig, cachedFileInfo, rawFramesForExport, reportContext);
    }

}
