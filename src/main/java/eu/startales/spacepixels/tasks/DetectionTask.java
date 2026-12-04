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

import eu.startales.spacepixels.config.DetectionRunOptions;
import io.github.ppissias.jtransient.config.DetectionConfigRules;
import io.github.ppissias.jtransient.execution.CancellationScope;

import eu.startales.spacepixels.jobs.Job;
import eu.startales.spacepixels.jobs.JobContext;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.detection.DetectionOverlays;
import eu.startales.spacepixels.detection.DetectionSafetyPrompt;
import eu.startales.spacepixels.detection.PreFlightSafetyPrompt;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.detection.DetectionOperation;
import io.github.ppissias.jtransient.config.DetectionConfig;

import java.io.File;
import java.util.Objects;

/**
 * Runs the detection on the whole session and writes the report; the result is the report file. The run's overlays
 * are kept apart from that result ({@link #detectedOverlays()}), so they outlast a declined report and a failed or
 * cancelled export.
 */
public class DetectionTask implements Job<File> {
    private final FitsFileInformation[] files;

    // Hold the configuration
    private final DetectionConfig config;
    private final DetectionRunOptions options;
    private final SkySnapshot sky;
    private final DetectionSafetyPrompt safetyPrompt;
    private final PreFlightSafetyPrompt preFlightPrompt;
    /** Where the run's live-view pictures go; null makes none. */
    private RunPreviewSink previews;
    /** Set on the worker as soon as the detection finishes; null until then. */
    private volatile DetectionOverlays detected;
    private volatile String reportPathWarning;
    private volatile eu.startales.spacepixels.detection.FrameDetectionCheck.Result frameCheck =
            eu.startales.spacepixels.detection.FrameDetectionCheck.Result.none();
    private volatile File frameCheckBoard;

    /** The run's frame check: frames with unusually many single-frame detections; none until the run finished. */
    public eu.startales.spacepixels.detection.FrameDetectionCheck.Result frameCheck() { return frameCheck; }

    /** The board with the flagged frames' evidence beside the report, or null. */
    public File frameCheckBoard() { return frameCheckBoard; }

    /** Returns the worker's completed-output path notice without filesystem access. */
    public String reportPathWarning() { return reportPathWarning; }

    /**
     * Creates a noninteractive job with the default Auto-Tune frame limit that declines report export above 50
     * classified detections.
     */
    public DetectionTask(FitsFileInformation[] files, DetectionConfig config) {
        this(files, config, DetectionRunOptions.defaults(), null, summary -> summary.totalDetections <= 50);
    }

    /**
     * Copies the admitted frame array and settings, keeping shared metadata elements and immutable run options.
     * A null {@code sky} reads the frames' folder once at run start. Missing frames fail during execution.
     */
    public DetectionTask(FitsFileInformation[] files, DetectionConfig config, DetectionRunOptions options,
                         SkySnapshot sky, DetectionSafetyPrompt safetyPrompt) {
        this(files, config, options, sky, safetyPrompt, null);
    }

    /** Captures the quality decision alongside the admitted inputs; the callback runs on the job worker. */
    public DetectionTask(FitsFileInformation[] files, DetectionConfig config, DetectionRunOptions options,
                         SkySnapshot sky, DetectionSafetyPrompt safetyPrompt, PreFlightSafetyPrompt preFlightPrompt) {
        this.files = files == null ? null : files.clone();
        this.config = DetectionConfigRules.snapshot(config,
                DetectionConfigRules.Operation.CONFIGURATION);
        this.options = Objects.requireNonNull(options);
        this.sky = sky;
        this.safetyPrompt = safetyPrompt;
        this.preFlightPrompt = preFlightPrompt;
    }

    /** Sends pictures of the work under way to {@code previews}, for the progress dialog's live view. */
    public DetectionTask showingPreviews(RunPreviewSink previews) {
        this.previews = previews;
        return this;
    }

    @Override
    public JobOutcome<File> run(JobContext context) throws Exception {
        try (CancellationScope cancellation = CancellationScope.open(context::isCancelled);
             RunPreviewScope preview = previews == null ? null : RunPreviewScope.open(previews)) {
            CancellationScope.check();
            return runCancellable(context);
        }
    }

    /**
     * The overlays of this job's detection, once it has finished; null when the job ended before that (cancelled or
     * failed during the detection). The window reads them when the job ends, whatever its outcome.
     */
    public DetectionOverlays detectedOverlays() {
        return detected;
    }

    private JobOutcome<File> runCancellable(JobContext context) throws Exception {
        DetectionOperation.Result result = DetectionOperation.run(
                DetectionOperation.Request.forSession(Objects.requireNonNull(files, "frames"), sky)
                        .config(config)
                        .options(options)
                        .qualityDecider(preFlightPrompt)
                        .reportDecider(safetyPrompt)
                        .export(DetectionOperation.Export.HTML, null)
                        .progress(context::progress)
                        .overlays(overlays -> detected = overlays));
        if (result.frameCheck() != null) frameCheck = result.frameCheck();
        frameCheckBoard = result.frameCheckBoard();
        var quality = result.outcome(DetectionOperation.Stage.QUALITY_WARNING);
        if (quality != null && quality.status() == DetectionOperation.Status.DECLINED) {
            return JobOutcome.declined("Detection cancelled by user: " + quality.message());
        }
        File exportDir = result.reportFile();
        if (exportDir == null) {
            return JobOutcome.declined("Report generation aborted by user due to high track count. Try raising your thresholds.");
        }
        reportPathWarning = eu.startales.spacepixels.report.ReportPathWarnings.afterDetection(exportDir);
        context.progress(100, "Batch detection complete!");
        return JobOutcome.completed(exportDir);
    }
}
