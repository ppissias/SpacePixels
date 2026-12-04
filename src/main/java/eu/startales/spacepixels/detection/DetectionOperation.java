/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.config.DetectionPolicies;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.fits.BayerMosaic;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FrameCalibrationInspector;
import eu.startales.spacepixels.fits.ImageScaling;
import eu.startales.spacepixels.report.ReportExporter;
import eu.startales.spacepixels.report.ReportInclusion;
import eu.startales.spacepixels.report.ReportPathWarnings;
import eu.startales.spacepixels.report.ReportRequest;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.util.Cancellation;
import eu.startales.spacepixels.util.DebugOutput;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.AutoTunerResult;
import io.github.ppissias.jtransient.engine.PipelineResult;
import io.github.ppissias.jtransient.engine.TransientEngineProgressListener;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * The detection operation: the one implementation of a detection run that the window, the Java API and the command
 * lines call (DEVELOPER.md, Entry points to the engine). It runs the stages in order, applies the request's policies or
 * deciders where a run can stop or choose, and records each stage's outcome:
 * <ol>
 *   <li>{@link Stage#PREPARATION}: for a folder, refuse raw colour frames, convert the folder when asked and read the
 *   frames' metadata; for the window's session, its frames as admitted;</li>
 *   <li>{@link Stage#MASKS}: for a folder, derive excluded areas from the frames' data-quality masks
 *   ({@link DataQualityAreas}); the window's session did this at import;</li>
 *   <li>{@link Stage#QUALITY_WARNING}: the sampled calibration and alignment check, decided by the decider or
 *   {@link DetectionPolicies#onQualityWarning()};</li>
 *   <li>{@link Stage#AUTO_TUNE}: when a profile is given, the calibrated Auto-Tune, its failure decided by
 *   {@link DetectionPolicies#onAutoTuneError()};</li>
 *   <li>{@link Stage#DETECTION}: {@link StandardDetectionPipelineService#runDetectionPipeline};</li>
 *   <li>{@link Stage#REPORT}: the report decision (a decider may decline the report or leave groups out) and the
 *   export, full or data-only, or none.</li>
 * </ol>
 * A policy that stops the run throws {@link StoppedException}; a decider that declines ends the run with
 * {@link Result#declined()}. Failures of other stages are thrown as they are, cancellation included.
 */
public final class DetectionOperation {
    private static final Logger LOG = Logger.getLogger(DetectionOperation.class.getName());

    private DetectionOperation() { }

    /** The stages, in order. */
    public enum Stage { PREPARATION, MASKS, QUALITY_WARNING, AUTO_TUNE, DETECTION, REPORT }

    /** What a stage did. A stage that failed and stopped the run is not recorded: the run throws. */
    public enum Status {
        /** The stage ran. */
        COMPLETED,
        /** The stage did not apply (no masks, Auto-Tune off, no report asked for, the window's session). */
        SKIPPED,
        /** The stage found a problem and the run went on (a quality warning, an unreadable mask). */
        WARNED,
        /** The stage failed and the run went on without it (Auto-Tune with {@code USE_PROFILE}). */
        FALLBACK,
        /** A decider declined: the run ended here (quality) or wrote no report (report). */
        DECLINED
    }

    /** One stage's outcome, with a reason or summary for anything but a plain completion. */
    public record Outcome(Stage stage, Status status, String message) { }

    /** What the run exports. */
    public enum Export {
        /** The full report. */
        HTML,
        /** {@code report-data.json} and {@code detection_config.json} only. */
        DATA,
        /** No report: the results stay in memory. */
        NONE
    }

    /** A policy stopped the run at {@link #stage()}. */
    public static final class StoppedException extends IOException {
        private final Stage stage;

        StoppedException(Stage stage, String message, Throwable cause) {
            super(message, cause);
            this.stage = stage;
        }

        /** The stage whose policy stopped the run. */
        public Stage stage() {
            return stage;
        }
    }

    /** What to run; build with {@link #forFolder} or {@link #forSession}. */
    public static final class Request {
        private final File folder;
        private final FitsFileInformation[] files;
        private SkySnapshot sky;
        private DetectionConfig config = new DetectionConfig();
        private DetectionRunOptions options = DetectionRunOptions.defaults();
        private DetectionPolicies policies = DetectionPolicies.defaults();
        private boolean autoPrepare;
        private boolean keepNegativeValues = true;
        private ImageScaling.Decision scalingDecision;
        private PreFlightSafetyPrompt qualityDecider;
        private AutoTuneProfile autoTune;
        private int autoTuneFrames;
        private DetectionSafetyPrompt reportDecider;
        private Export export = Export.HTML;
        private File outputDirectory;
        private TransientEngineProgressListener progress;
        private Consumer<DetectionOverlays> overlays;
        private boolean logReportPathWarning;

        private Request(File folder, FitsFileInformation[] files) {
            this.folder = folder;
            this.files = files;
        }

        /** A folder of frames, read (and converted when asked) by the run. */
        public static Request forFolder(File folder) {
            return new Request(Objects.requireNonNull(folder, "folder"), null);
        }

        /**
         * The window's session: its admitted frames and its correction and catalogue ({@code sky}; null reads them
         * from the frames' folder).
         */
        public static Request forSession(FitsFileInformation[] files, SkySnapshot sky) {
            Request request = new Request(null, Objects.requireNonNull(files, "files").clone());
            request.sky = sky;
            return request;
        }

        public Request config(DetectionConfig config) { this.config = Objects.requireNonNull(config, "config"); return this; }
        public Request options(DetectionRunOptions options) { this.options = Objects.requireNonNull(options, "options"); return this; }
        public Request policies(DetectionPolicies policies) { this.policies = Objects.requireNonNull(policies, "policies"); return this; }

        /** For a folder: convert it to mono16 when needed, with these choices for negative values and outliers. */
        public Request preparation(boolean autoPrepare, boolean keepNegativeValues, ImageScaling.Decision scalingDecision) {
            this.autoPrepare = autoPrepare;
            this.keepNegativeValues = keepNegativeValues;
            this.scalingDecision = scalingDecision;
            return this;
        }

        /** Asked instead of the quality policy; false declines the run. Called on the run's thread. */
        public Request qualityDecider(PreFlightSafetyPrompt decider) { this.qualityDecider = decider; return this; }

        /** Runs Auto-Tune with this profile (null: off) on up to {@code frames} candidate frames. */
        public Request autoTune(AutoTuneProfile profile, int frames) { this.autoTune = profile; this.autoTuneFrames = frames; return this; }

        /** Asked before the report is written; false declines it, otherwise its counts may leave groups out. */
        public Request reportDecider(DetectionSafetyPrompt decider) { this.reportDecider = decider; return this; }

        /** What to export, and where (null: a new folder beside the frames). */
        public Request export(Export export, File outputDirectory) {
            this.export = Objects.requireNonNull(export, "export");
            this.outputDirectory = outputDirectory;
            return this;
        }

        public Request progress(TransientEngineProgressListener progress) { this.progress = progress; return this; }

        /** Receives the run's overlays as soon as the detection finishes, before the report decision. */
        public Request overlays(Consumer<DetectionOverlays> overlays) { this.overlays = overlays; return this; }

        /** Logs a warning before detection when the report folder's path may be a problem (headless callers). */
        public Request logReportPathWarning(boolean log) { this.logReportPathWarning = log; return this; }
    }

    /**
     * A finished or declined run.
     *
     * @param inputDirectory    the folder given, or the session frames' folder
     * @param preparedDirectory the folder detected on (the converted copy when the input was prepared)
     * @param inputWasPrepared  whether a converted copy was made
     * @param files             the frames detected on
     * @param baseConfig        the settings as given
     * @param effectiveConfig   the settings the engine ran with, null when the run ended before detection
     * @param autoTune          Auto-Tune's result, null when it did not run or fell back
     * @param pipelineResult    the engine's result, null when the run ended before detection
     * @param summary           the counts the report decision saw, null before detection
     * @param reportFile        the report (or report data) file, null when declined or not asked for
     * @param calibrationWarning the sampled calibration or alignment warning, null without one
     * @param outcomes          each stage's outcome, in order
     * @param declined          whether a decider declined the run or its report
     */
    public record Result(File inputDirectory, File preparedDirectory, boolean inputWasPrepared, FitsFileInformation[] files,
                         DetectionConfig baseConfig, DetectionConfig effectiveConfig, AutoTunerResult autoTune,
                         PipelineResult pipelineResult, DetectionSummary summary, File reportFile, String calibrationWarning,
                         List<Outcome> outcomes, boolean declined, FrameDetectionCheck.Result frameCheck,
                         File frameCheckBoard) {
        /** The outcome of a stage, or null when the run ended before it. */
        public Outcome outcome(Stage stage) {
            return outcomes.stream().filter(o -> o.stage() == stage).findFirst().orElse(null);
        }
    }

    /** Runs the request's stages in order. */
    public static Result run(Request request) throws Exception {
        Objects.requireNonNull(request, "request");
        List<Outcome> outcomes = new ArrayList<>();
        DetectionConfig baseConfig = request.config.clone();
        boolean folderInput = request.folder != null;
        boolean tuning = request.autoTune != null;
        boolean exporting = request.export != Export.NONE;
        TransientEngineProgressListener progress = request.progress;
        // Shares of the bar: preparation 0-15 for a folder; Auto-Tune the next 20; detection up to 90, or 100 without
        // a report; the report the rest.
        int detectStart = (folderInput ? 15 : 0) + (tuning ? 20 : 0);
        int detectEnd = exporting ? 90 : 100;

        // Preparation and masks
        File inputDirectory;
        File prepared;
        boolean wasPrepared = false;
        FitsFileInformation[] files;
        if (folderInput) {
            Folder folder = prepareFolder(request.folder, request.autoPrepare, request.keepNegativeValues,
                    request.scalingDecision, request.policies.onMaskError(), progress == null ? null
                            : (percent, message) -> emit(progress, scale(percent, 0, 15), message));
            inputDirectory = request.folder;
            prepared = folder.prepared();
            wasPrepared = folder.wasPrepared();
            files = folder.files();
            outcomes.addAll(folder.outcomes());
        } else {
            files = request.files;
            prepared = files.length == 0 ? null : new File(files[0].getFilePath()).getParentFile();
            inputDirectory = prepared;
            outcomes.add(new Outcome(Stage.PREPARATION, Status.SKIPPED, "the session's frames"));
            outcomes.add(new Outcome(Stage.MASKS, Status.SKIPPED, "applied when the session was imported"));
        }

        // Quality warning
        Outcome quality = checkQuality(files, request.qualityDecider, request.policies.onQualityWarning());
        outcomes.add(quality);
        String calibrationWarning = quality.status() == Status.COMPLETED ? null : quality.message();
        if (quality.status() == Status.DECLINED) {
            return new Result(inputDirectory, prepared, wasPrepared, files, baseConfig, null, null, null, null,
                    null, calibrationWarning, List.copyOf(outcomes), true, FrameDetectionCheck.Result.none(), null);
        }

        if (folderInput && exporting && request.logReportPathWarning) {
            String pathWarning = ReportPathWarnings.beforeDetection(prepared, false);
            if (pathWarning != null) LOG.warning(pathWarning);
        }

        // Auto-Tune
        DetectionConfig config = baseConfig.clone();
        AutoTunerResult tuned = null;
        if (tuning) {
            int tuneStart = folderInput ? 15 : 0;
            try {
                tuned = tune(files, config.clone(), request.autoTuneFrames, request.autoTune, request.options, request.sky,
                        (percent, message) -> emit(progress, scale(percent, tuneStart, tuneStart + 20), message));
                DebugOutput.println(tuned.telemetryReport);
                config = tuned.optimizedConfig.clone();
                outcomes.add(new Outcome(Stage.AUTO_TUNE, Status.COMPLETED, null));
            } catch (Exception failure) {
                if (Cancellation.isCancellation(failure)
                        || request.policies.onAutoTuneError() != DetectionPolicies.OnAutoTuneError.USE_PROFILE) {
                    throw failure;
                }
                String reason = failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName();
                LOG.warning("Auto-Tune failed (" + reason + "); detecting with the settings as given");
                outcomes.add(new Outcome(Stage.AUTO_TUNE, Status.FALLBACK, reason));
            }
        } else {
            outcomes.add(new Outcome(Stage.AUTO_TUNE, Status.SKIPPED, "off"));
        }

        // Detection
        PipelineExecutionData execution = new StandardDetectionPipelineService().runDetectionPipeline(config, files,
                progress == null ? null : (percent, message) -> emit(progress, scale(percent, detectStart, detectEnd), message),
                request.options, request.sky);
        outcomes.add(new Outcome(Stage.DETECTION, Status.COMPLETED, null));
        if (request.overlays != null) request.overlays.accept(DetectionOverlays.of(execution));
        DetectionSummary summary = DetectionPipelineSupport.summarizeDetections(execution.getPipelineResult());
        FrameDetectionCheck.Result frameCheck = FrameDetectionCheck.evaluate(execution.getPipelineResult(),
                java.util.Arrays.stream(execution.getFilesInformation())
                        .map(file -> new File(file.getFilePath()).getName()).toArray(String[]::new));
        if (frameCheck.any()) LOG.fine(frameCheck.summary());

        // Report
        File reportFile = null;
        boolean declined = false;
        if (!exporting) {
            outcomes.add(new Outcome(Stage.REPORT, Status.SKIPPED, "no report asked for"));
            emit(progress, 100, "Pipeline finished.");
        } else {
            ReportInclusion inclusion = null;
            if (request.reportDecider != null) {
                if (!request.reportDecider.shouldProceed(summary)) {
                    DebugOutput.println("Report generation aborted by UI callback. Detection count: " + summary.totalDetections);
                    outcomes.add(new Outcome(Stage.REPORT, Status.DECLINED, summary.totalDetections + " detections"));
                    declined = true;
                } else {
                    inclusion = summary.reportInclusion();
                }
            }
            if (!declined) {
                reportFile = export(request, execution, inclusion, progress);
                outcomes.add(new Outcome(Stage.REPORT, Status.COMPLETED, null));
            }
        }
        File frameCheckBoard = null;
        if (frameCheck.any() && reportFile != null) {
            File reportFolder = reportFile.isDirectory() ? reportFile : reportFile.getAbsoluteFile().getParentFile();
            try {
                frameCheckBoard = FrameCheckBoard.write(reportFolder, prepared, frameCheck,
                        execution.getRawFramesForExport(), execution.getPipelineResult().masterStackData);
            } catch (IOException failure) {
                LOG.warning("The frame-check board could not be written: " + failure.getMessage());
            }
        }
        return new Result(inputDirectory, prepared, wasPrepared, execution.getFilesInformation(), baseConfig,
                execution.getEffectiveConfig(), tuned, execution.getPipelineResult(), summary, reportFile,
                calibrationWarning, List.copyOf(outcomes), declined, frameCheck, frameCheckBoard);
    }

    /**
     * A folder's frames, as the preparation and mask stages left them.
     *
     * @param prepared    the folder detected on (the converted copy when the input was prepared)
     * @param wasPrepared whether a converted copy was made
     * @param created     the folder this preparation created (to remove if the run is cancelled), or null
     * @param files       its frames' metadata
     * @param outcomes    the preparation and mask stages' outcomes
     */
    public record Folder(File prepared, boolean wasPrepared, File created, FitsFileInformation[] files, List<Outcome> outcomes) { }

    /**
     * The preparation and mask stages for a folder, shared with iterative detection: refuses raw colour frames,
     * converts the folder to mono16 when asked, reads the frames' metadata, and derives the excluded areas from the
     * frames' data-quality masks under the mask policy. Progress 0-100.
     */
    public static Folder prepareFolder(File folder, boolean autoPrepare, boolean keepNegativeValues,
                                       ImageScaling.Decision scalingDecision, DetectionPolicies.OnMaskError maskPolicy,
                                       TransientEngineProgressListener progress) throws Exception {
        BayerMosaic rawColour = BayerMosaic.firstIn(folder);
        if (rawColour != null) {
            throw new IOException(rawColour.rawColourExplanation() + " Prepare them first, for example with Prepare"
                    + " Observing Session in the SpacePixels window, and run on the prepared folder.");
        }
        DetectionInputPreparation.PreparedDirectory preparation = DetectionInputPreparation.prepareInputDirectory(
                folder, autoPrepare, keepNegativeValues,
                progress == null ? null : (percent, message) -> emit(progress, percent * 9 / 10, message), scalingDecision);
        File prepared = preparation.getPreparedInputDirectory();
        boolean wasPrepared = preparation.isInputWasPrepared();
        emit(progress, 95, "Validating FITS metadata for pipeline execution...");
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(prepared, null)) {
            files = importer.readFiles();
        }
        List<Outcome> outcomes = new ArrayList<>();
        outcomes.add(new Outcome(Stage.PREPARATION, Status.COMPLETED,
                wasPrepared ? "converted to 16-bit monochrome in " + prepared.getName() : null));
        outcomes.add(masks(prepared, files, maskPolicy));
        emit(progress, 100, "Frames ready.");
        return new Folder(prepared, wasPrepared, preparation.getCreatedDirectory(), files, List.copyOf(outcomes));
    }

    /**
     * The sampled calibration and alignment check, shared with iterative detection: {@code decider} (asked instead of
     * the policy, when given) may decline the run; otherwise {@code policy} warns or stops.
     *
     * @return the stage's outcome: completed, warned or declined, with the warning as its message
     */
    public static Outcome checkQuality(FitsFileInformation[] files, PreFlightSafetyPrompt decider,
                                       DetectionPolicies.OnQualityWarning policy) throws Exception {
        FrameCalibrationInspector.InspectionResult inspection = files.length == 0 ? null : FrameCalibrationInspector.inspect(files);
        if (inspection == null || !inspection.hasWarning()) return new Outcome(Stage.QUALITY_WARNING, Status.COMPLETED, null);
        String warning = inspection.summary();
        if (decider != null) {
            if (!decider.shouldProceed(inspection)) return new Outcome(Stage.QUALITY_WARNING, Status.DECLINED, warning);
        } else if (policy == DetectionPolicies.OnQualityWarning.STOP) {
            throw new StoppedException(Stage.QUALITY_WARNING, "Pipeline rejected dataset: " + warning, null);
        }
        DebugOutput.println("Pipeline dataset warning: " + warning);
        return new Outcome(Stage.QUALITY_WARNING, Status.WARNED, warning);
    }

    /** Derives the folder's excluded areas from its data-quality masks, under the mask policy. */
    private static Outcome masks(File folder, FitsFileInformation[] files, DetectionPolicies.OnMaskError policy) throws IOException {
        return masks(() -> DataQualityAreas.apply(folder, files), policy);
    }

    /** The mask step's derivation: {@link DataQualityAreas#apply}, or null when there is nothing to do. */
    interface MaskDerivation {
        DataQualityAreas.Outcome derive() throws IOException;
    }

    /** The mask stage's outcome for a derivation, under the mask policy. */
    static Outcome masks(MaskDerivation derivation, DetectionPolicies.OnMaskError policy) throws IOException {
        DataQualityAreas.Outcome outcome;
        try {
            outcome = derivation.derive();
        } catch (IOException failure) {
            String reason = "Data-quality masks were not applied: " + failure.getMessage();
            if (policy == DetectionPolicies.OnMaskError.STOP) throw new StoppedException(Stage.MASKS, reason, failure);
            LOG.warning(reason);
            return new Outcome(Stage.MASKS, Status.WARNED, reason);
        }
        if (outcome == null) return new Outcome(Stage.MASKS, Status.SKIPPED, "no data-quality masks");
        if (outcome.areas() == null) {
            String reason = outcome.message() != null ? outcome.message()
                    : "Data-quality masks were found but could not be applied.";
            if (policy == DetectionPolicies.OnMaskError.STOP) throw new StoppedException(Stage.MASKS, reason, null);
            LOG.warning(reason);
            return new Outcome(Stage.MASKS, Status.WARNED, reason);
        }
        LOG.info(outcome.message());
        return new Outcome(Stage.MASKS, Status.COMPLETED, outcome.message());
    }

    /** The shared Auto-Tune stage on the run's frames and excluded areas; a tuner without settings fails the stage. */
    private static AutoTunerResult tune(FitsFileInformation[] files, DetectionConfig baseConfig, int maxFrames,
                                        AutoTuneProfile profile, DetectionRunOptions options, SkySnapshot sky,
                                        TransientEngineProgressListener progress) throws Exception {
        AutoTunerResult result = AutoTuneStage.run(files, baseConfig, maxFrames, profile, options.visualization(),
                ExcludedAreas.forRun(files, sky), FrameExclusions.ofRun(files, sky), progress);
        if (result == null || !result.success || result.optimizedConfig == null) {
            throw new IOException("Auto-Tune did not return an optimized configuration.");
        }
        return result;
    }

    /** Writes the report or its data, with the report's share of the bar. */
    private static File export(Request request, PipelineExecutionData execution, ReportInclusion inclusion,
                               TransientEngineProgressListener progress) throws IOException {
        DebugOutput.println("\n--- PHASE 5: Exporting Visualizations ---");
        boolean data = request.export == Export.DATA;
        emit(progress, 90, data ? "Writing report data..." : "Exporting tracks and generating HTML report...");
        File reportFile;
        try {
            ReportRequest report = new ReportRequest(execution.getPipelineResult(), execution.getRawFramesForExport(),
                    execution.getFilesInformation(), request.outputDirectory, execution.getEffectiveConfig(),
                    execution.getReportContext(), inclusion,
                    progress == null ? null : (percent, message) -> emit(progress, scale(percent, 90, 100), message));
            reportFile = data ? ReportExporter.exportData(report) : ReportExporter.export(report);
        } catch (IOException | RuntimeException failure) {
            if (Cancellation.isCancellation(failure)) throw failure;
            throw new IOException("The detection finished, but the report could not be written: "
                    + (failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName()), failure);
        }
        if (reportFile == null) {
            throw new IOException("The detection finished, but there were no frames to write a report for.");
        }
        emit(progress, 100, "Finished!");
        return reportFile;
    }

    private static int scale(int percent, int start, int end) {
        int bounded = Math.max(0, Math.min(100, percent));
        return start + (int) Math.round(bounded / 100.0 * (end - start));
    }

    private static void emit(TransientEngineProgressListener progress, int percent, String message) {
        if (progress != null) progress.onProgressUpdate(Math.max(0, Math.min(100, percent)), message);
    }
}
