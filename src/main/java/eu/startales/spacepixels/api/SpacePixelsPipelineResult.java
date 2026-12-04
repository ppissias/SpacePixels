/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.api;

import eu.startales.spacepixels.fits.FitsFileInformation;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.PipelineResult;

import java.io.File;

/**
 * Result returned by the public SpacePixels pipeline API.
 * <p>
 * This object exposes the original and prepared input locations, the configuration actually used,
 * optional Auto-Tune telemetry, the raw JTransient {@link PipelineResult}, and optional report
 * export paths.
 */
public final class SpacePixelsPipelineResult {
    private final File originalInputDirectory;
    private final File preparedInputDirectory;
    private final boolean inputWasPrepared;
    private final FitsFileInformation[] filesInformation;
    private final DetectionConfig baseConfig;
    private final DetectionConfig effectiveConfig;
    private final boolean autoTuneApplied;
    private final AutoTuneProfile autoTuneProfileUsed;
    private final String autoTuneTelemetryReport;
    private final PipelineResult pipelineResult;
    private final File exportDirectory;
    private final File reportFile;
    private final String calibrationWarning;
    private final java.util.List<PipelineStageOutcome> stageOutcomes;
    private java.util.List<FlaggedFrame> flaggedFrames = java.util.List.of();
    private double usualFrameDetections = Double.NaN;
    private double frameDetectionLimit = Double.NaN;
    private File frameCheckBoard;

    /**
     * A kept frame that produced far more single-frame detections than the session's usual, such as a frame with a
     * glow or haze of its own; the user decides whether to exclude it and run again.
     *
     * @param number       the frame's number as reports give it (1 is the first)
     * @param fileName     its file name
     * @param detections   its single-frame detections
     * @param events       the same, with detections along one straight line (a trail) counted once
     * @param trails       the straight lines among them
     * @param skyStructure quality control's uneven-sky measure, in noise units; NaN when not measured
     * @param unevenSky    whether quality control flagged its sky as uneven
     */
    public record FlaggedFrame(int number, String fileName, int detections, int events, int trails,
                               double skyStructure, boolean unevenSky) { }

    /** Sets the frame check's result; called once by the pipeline before the result is returned. */
    void frameCheck(java.util.List<FlaggedFrame> flagged, double usual, double limit, File board) {
        flaggedFrames = java.util.List.copyOf(flagged);
        usualFrameDetections = usual;
        frameDetectionLimit = limit;
        frameCheckBoard = board;
    }

    /** The frames with unusually many single-frame detections, most first; empty when none. */
    public java.util.List<FlaggedFrame> getFlaggedFrames() {
        return flaggedFrames;
    }

    /** The kept frames' median single-frame detections (trails counted once); NaN with too few frames. */
    public double getUsualFrameDetections() {
        return usualFrameDetections;
    }

    /** A frame is flagged above this many; NaN with too few frames. */
    public double getFrameDetectionLimit() {
        return frameDetectionLimit;
    }

    /** The board with the flagged frames' evidence ({@code frame-check.board.json} in the report folder), or null. */
    public File getFrameCheckBoard() {
        return frameCheckBoard;
    }

    /** Captures a result with independent metadata/configuration containers and optional sampled quality evidence. */
    public SpacePixelsPipelineResult(File originalInputDirectory,
                                     File preparedInputDirectory,
                                     boolean inputWasPrepared,
                                     FitsFileInformation[] filesInformation,
                                     DetectionConfig baseConfig,
                                     DetectionConfig effectiveConfig,
                                     boolean autoTuneApplied,
                                     AutoTuneProfile autoTuneProfileUsed,
                                     String autoTuneTelemetryReport,
                                     PipelineResult pipelineResult,
                                     File exportDirectory,
                                     File reportFile) {
        this(originalInputDirectory, preparedInputDirectory, inputWasPrepared, filesInformation,
                baseConfig, effectiveConfig, autoTuneApplied, autoTuneProfileUsed, autoTuneTelemetryReport,
                pipelineResult, exportDirectory, reportFile, null);
    }

    /** Captures a result with independent metadata/configuration containers and optional sampled quality evidence. */
    public SpacePixelsPipelineResult(File originalInputDirectory,
                                     File preparedInputDirectory,
                                     boolean inputWasPrepared,
                                     FitsFileInformation[] filesInformation,
                                     DetectionConfig baseConfig,
                                     DetectionConfig effectiveConfig,
                                     boolean autoTuneApplied,
                                     AutoTuneProfile autoTuneProfileUsed,
                                     String autoTuneTelemetryReport,
                                     PipelineResult pipelineResult,
                                     File exportDirectory,
                                     File reportFile,
                                     String calibrationWarning) {
        this.originalInputDirectory = originalInputDirectory;
        this.preparedInputDirectory = preparedInputDirectory;
        this.inputWasPrepared = inputWasPrepared;
        this.filesInformation = filesInformation == null ? new FitsFileInformation[0] : filesInformation.clone();
        this.baseConfig = baseConfig == null ? null : baseConfig.clone();
        this.effectiveConfig = effectiveConfig == null ? null : effectiveConfig.clone();
        this.autoTuneApplied = autoTuneApplied;
        this.autoTuneProfileUsed = autoTuneProfileUsed;
        this.autoTuneTelemetryReport = autoTuneTelemetryReport;
        this.pipelineResult = pipelineResult;
        this.exportDirectory = exportDirectory;
        this.reportFile = reportFile;
        this.calibrationWarning = calibrationWarning;
        this.stageOutcomes = java.util.List.of();
    }

    /** As the other constructor, with each stage's outcome. */
    public SpacePixelsPipelineResult(File originalInputDirectory, File preparedInputDirectory, boolean inputWasPrepared,
                                     FitsFileInformation[] filesInformation, DetectionConfig baseConfig,
                                     DetectionConfig effectiveConfig, boolean autoTuneApplied,
                                     AutoTuneProfile autoTuneProfileUsed, String autoTuneTelemetryReport,
                                     PipelineResult pipelineResult, File exportDirectory, File reportFile,
                                     String calibrationWarning, java.util.List<PipelineStageOutcome> stageOutcomes) {
        this.originalInputDirectory = originalInputDirectory;
        this.preparedInputDirectory = preparedInputDirectory;
        this.inputWasPrepared = inputWasPrepared;
        this.filesInformation = filesInformation == null ? new FitsFileInformation[0] : filesInformation.clone();
        this.baseConfig = baseConfig == null ? null : baseConfig.clone();
        this.effectiveConfig = effectiveConfig == null ? null : effectiveConfig.clone();
        this.autoTuneApplied = autoTuneApplied;
        this.autoTuneProfileUsed = autoTuneProfileUsed;
        this.autoTuneTelemetryReport = autoTuneTelemetryReport;
        this.pipelineResult = pipelineResult;
        this.exportDirectory = exportDirectory;
        this.reportFile = reportFile;
        this.calibrationWarning = calibrationWarning;
        this.stageOutcomes = stageOutcomes == null ? java.util.List.of() : java.util.List.copyOf(stageOutcomes);
    }

    /**
     * Returns what each stage of the run did, in order: preparation, masks, quality warning, Auto-Tune, detection and
     * report. An Auto-Tune that failed under the {@code USE_PROFILE} policy is a {@code fallback} with its reason.
     *
     * @return the stages' outcomes; empty for a result built without them
     */
    public java.util.List<PipelineStageOutcome> getStageOutcomes() {
        return stageOutcomes;
    }

    /** The outcome of one stage ({@link PipelineStageOutcome#stage()}), or null. */
    public PipelineStageOutcome getStageOutcome(String stage) {
        return stageOutcomes.stream().filter(o -> o.stage().equals(stage)).findFirst().orElse(null);
    }

    /**
     * Returns the input directory originally supplied to the request.
     *
     * @return original input directory
     */
    public File getOriginalInputDirectory() {
        return originalInputDirectory;
    }

    /**
     * Returns the directory actually processed by the pipeline.
     *
     * @return prepared input directory, which may be the same as the original directory
     */
    public File getPreparedInputDirectory() {
        return preparedInputDirectory;
    }

    /**
     * Returns whether the API created a prepared working directory before running the pipeline.
     *
     * @return {@code true} when input preparation created a new detection-ready directory
     */
    public boolean isInputWasPrepared() {
        return inputWasPrepared;
    }

    /**
     * Returns validated FITS metadata for the processed sequence.
     *
     * @return defensive copy of the processed FITS metadata array
     */
    public FitsFileInformation[] getFilesInformation() {
        return filesInformation.clone();
    }

    /**
     * Returns the base detection configuration before Auto-Tune adjusted it.
     *
     * @return defensive copy of the base configuration, or {@code null}
     */
    public DetectionConfig getBaseConfig() {
        return baseConfig == null ? null : baseConfig.clone();
    }

    /**
     * Returns the effective detection configuration used to run the pipeline.
     *
     * @return defensive copy of the effective configuration, or {@code null}
     */
    public DetectionConfig getEffectiveConfig() {
        return effectiveConfig == null ? null : effectiveConfig.clone();
    }

    /**
     * Returns whether Auto-Tune was applied before pipeline execution.
     *
     * @return {@code true} when Auto-Tune optimized the effective configuration
     */
    public boolean isAutoTuneApplied() {
        return autoTuneApplied;
    }

    /**
     * Returns the Auto-Tune profile used for this run.
     *
     * @return Auto-Tune profile, or {@code null} when Auto-Tune was disabled
     */
    public AutoTuneProfile getAutoTuneProfileUsed() {
        return autoTuneProfileUsed;
    }

    /**
     * Returns the textual Auto-Tune telemetry report, when available.
     *
     * @return Auto-Tune telemetry report, or {@code null}
     */
    public String getAutoTuneTelemetryReport() {
        return autoTuneTelemetryReport;
    }

    /**
     * Returns the raw JTransient pipeline result for downstream inspection or integration.
     *
     * @return raw pipeline result
     */
    public PipelineResult getPipelineResult() {
        return pipelineResult;
    }

    /**
     * Returns the export directory created for report output.
     *
     * <p>When report generation is enabled, this directory is the generated
     * {@code detections_<timestamp>} folder under the directory that was actually processed.
     *
     * @return export directory, or {@code null} when report generation was disabled
     */
    public File getExportDirectory() {
        return exportDirectory;
    }

    /** Sampled calibration/alignment warning recorded under the default warning-only API policy, or null. */
    public String getCalibrationWarning() {
        return calibrationWarning;
    }

    /** Whether the input samples produced a calibration or alignment warning. */
    public boolean hasCalibrationWarning() {
        return calibrationWarning != null;
    }

    /**
     * Returns the generated HTML report, or {@code report-data.json} for a data-only report, or null when reporting was
     * disabled.
     */
    public File getReportFile() {
        return reportFile;
    }
}
