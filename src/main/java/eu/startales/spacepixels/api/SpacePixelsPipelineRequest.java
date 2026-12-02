/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.api;

import eu.startales.spacepixels.config.DetectionPolicies;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.VariableStarReportOptions;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.config.DetectionConfigRules;

import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import java.io.File;
import java.util.Objects;

/**
 * Immutable request object for running the public SpacePixels detection pipeline API.
 * <p>
 * A request always includes the input directory and may optionally supply a base detection
 * configuration, an Auto-Tune profile, input-preparation behavior, report generation, and a
 * progress listener.
 */
public final class SpacePixelsPipelineRequest {
    private final DetectionRunOptions runOptions;
    private final File inputDirectory;
    private final DetectionConfig detectionConfig;
    private final AutoTuneProfile autoTuneProfile;
    private final int autoTuneMaxCandidateFrames;
    private final InputPreparationMode inputPreparationMode;
    private final NegativeValueHandling negativeValueHandling;
    private final eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outlierHandling;
    private final boolean generateReport;
    private final boolean reportDataOnly;
    private final DetectionPolicies policies;
    private final int maxCategoryItems;
    private final VariableStarReportOptions variableStarReportOptions;
    private final SpacePixelsProgressListener progressListener;

    /** Captures independent engine and application options without consulting runtime preferences. */
    private SpacePixelsPipelineRequest(Builder builder) {
        this.inputDirectory = builder.inputDirectory;
        this.detectionConfig = builder.detectionConfig == null ? null
                : DetectionConfigRules.snapshot(builder.detectionConfig, DetectionConfigRules.Operation.CONFIGURATION);
        this.autoTuneProfile = builder.autoTuneProfile;
        this.autoTuneMaxCandidateFrames = SpacePixelsDetectionProfile.normalizeAutoTuneMaxCandidateFrames(builder.autoTuneMaxCandidateFrames);
        this.inputPreparationMode = builder.inputPreparationMode;
        this.negativeValueHandling = builder.negativeValueHandling;
        this.outlierHandling = builder.outlierHandling;
        this.generateReport = builder.generateReport;
        this.reportDataOnly = builder.reportDataOnly;
        this.policies = builder.policies;
        this.maxCategoryItems = builder.maxCategoryItems;
        this.variableStarReportOptions = builder.variableStarReportOptions;
        this.progressListener = builder.progressListener;
        this.runOptions = builder.runOptions.withAutoTuneMaxCandidateFrames(autoTuneMaxCandidateFrames)
                .withVariableStarReportOptions(variableStarReportOptions)
                .withVisualization(builder.runOptions.visualization()
                        .withVariableStarReportOptions(variableStarReportOptions)
                        .withMaxCategoryItems(maxCategoryItems));
    }

    /**
     * Creates a request builder for the supplied input directory.
     *
     * @param inputDirectory directory containing the source FITS or XISF sequence
     * @return request builder
     */
    public static Builder builder(File inputDirectory) {
        return new Builder(inputDirectory);
    }

    /** Returns immutable site/render/tuning options; built-in defaults never read home preferences or desktop globals. */
    public DetectionRunOptions getRunOptions() {
        return runOptions;
    }

    /**
     * Returns the original input directory supplied by the caller.
     *
     * @return input directory
     */
    public File getInputDirectory() {
        return inputDirectory;
    }

    /**
     * Returns a defensive copy of the base detection configuration, or {@code null} to use the
     * default {@link DetectionConfig}.
     *
     * @return base detection configuration, or {@code null}
     */
    public DetectionConfig getDetectionConfig() {
        return detectionConfig == null ? null : detectionConfig.clone();
    }

    /**
     * Returns the optional Auto-Tune profile to apply before running the pipeline.
     *
     * @return Auto-Tune profile, or {@code null} when Auto-Tune is disabled
     */
    public AutoTuneProfile getAutoTuneProfile() {
        return autoTuneProfile;
    }

    /**
     * Returns the maximum number of candidate frames that Auto-Tune may sample.
     *
     * @return normalized Auto-Tune candidate-frame limit
     */
    public int getAutoTuneMaxCandidateFrames() {
        return autoTuneMaxCandidateFrames;
    }

    /**
     * Returns the requested input-preparation behavior.
     *
     * @return input-preparation mode
     */
    public InputPreparationMode getInputPreparationMode() {
        return inputPreparationMode;
    }

    /**
     * Returns how input preparation stores converted pixel values below zero.
     *
     * @return negative-value handling
     */
    public NegativeValueHandling getNegativeValueHandling() {
        return negativeValueHandling;
    }

    /**
     * Returns the preparation outlier policy. The optional builder input defaults to REQUIRE_DECISION: automatic
     * FITS/XISF preparation fails with ImageScaling.OutlierException as the SpacePixelsPipelineException cause before
     * writing a converted sequence when physical
     * samples exceed normalized [-0.5,1.5]. CLIP_EXTREMES explicitly limits those values; PRESERVE_ALL explicitly
     * accepts the precision reduction of one common full-range transform. Ready mono16 input is not rescaled.
     */
    public eu.startales.spacepixels.fits.ImageScaling.OutlierHandling getOutlierHandling() { return outlierHandling; }

    /**
     * Returns whether the standard HTML report and export assets should be generated.
     *
     * @return {@code true} to export the report, {@code false} to return only in-memory results
     */
    public boolean isGenerateReport() {
        return generateReport;
    }

    /**
     * Returns whether a generated report holds only {@code report-data.json} and {@code detection_config.json}.
     *
     * @return {@code true} for the data files only, {@code false} for the full report
     */
    public boolean isReportDataOnly() {
        return reportDataOnly;
    }

    /** Presentation-only choices for variable-star cards; never applied to the engine. */
    public VariableStarReportOptions getVariableStarReportOptions() { return variableStarReportOptions; }

    /**
     * Returns the maximum number of items per finding category to export in the report, or 0 when unlimited.
     *
     * @return maximum items per category
     */
    public int getMaxCategoryItems() {
        return maxCategoryItems;
    }

    /** Whether detection should fail fast if the sequence appears uncalibrated or misaligned (the quality policy is STOP). */
    public boolean isFailIfUncalibratedOrMisaligned() {
        return policies.onQualityWarning() == DetectionPolicies.OnQualityWarning.STOP;
    }

    /**
     * What the run does at the points where it can stop or choose: a quality warning, a data-quality mask that cannot be
     * read, a failed Auto-Tune. Defaults: warn, warn, stop.
     */
    public DetectionPolicies getPolicies() { return policies; }

    /**
     * Returns the optional progress listener.
     *
     * @return progress listener, or {@code null}
     */
    public SpacePixelsProgressListener getProgressListener() {
        return progressListener;
    }

    /**
     * Builder for {@link SpacePixelsPipelineRequest}.
     */
    public static final class Builder {
        private eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outlierHandling =
                eu.startales.spacepixels.fits.ImageScaling.OutlierHandling.REQUIRE_DECISION;

        /**
         * Optional policy for AUTO_PREPARE_TO_16BIT_MONO. REQUIRE_DECISION (the default) refuses out-of-headroom
         * values with structured diagnostics. CLIP_EXTREMES and PRESERVE_ALL are explicit alternatives; neither
         * opens a GUI or changes source files. The separate negative-value policy still controls ordinary negatives.
         */
        public Builder outlierHandling(eu.startales.spacepixels.fits.ImageScaling.OutlierHandling handling) {
            this.outlierHandling = Objects.requireNonNull(handling, "outlierHandling"); return this;
        }
        private DetectionRunOptions runOptions = DetectionRunOptions.defaults();
        private final File inputDirectory;
        private DetectionConfig detectionConfig;
        private AutoTuneProfile autoTuneProfile;
        private int autoTuneMaxCandidateFrames = SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES;
        private InputPreparationMode inputPreparationMode = InputPreparationMode.FAIL_IF_NOT_READY;
        private NegativeValueHandling negativeValueHandling = NegativeValueHandling.ADD_OFFSET;
        private boolean generateReport = true;
        private boolean reportDataOnly = false;
        private DetectionPolicies policies = DetectionPolicies.defaults();
        private int maxCategoryItems = 0;
        private VariableStarReportOptions variableStarReportOptions = VariableStarReportOptions.DEFAULT;
        private SpacePixelsProgressListener progressListener;

        private Builder(File inputDirectory) {
            this.inputDirectory = Objects.requireNonNull(inputDirectory, "inputDirectory");
        }

        /** Sets explicit application options; later tuning-limit/card setters override their respective values. */
        public Builder runOptions(DetectionRunOptions options) {
            this.runOptions = Objects.requireNonNull(options, "options");
            this.autoTuneMaxCandidateFrames = options.autoTuneMaxCandidateFrames();
            this.maxCategoryItems = options.visualization().getMaxCategoryItems();
            this.variableStarReportOptions = options.visualization().getVariableStarReportOptions();
            return this;
        }

        /**
         * Sets the maximum number of items (detailed cards and visualizations) to export per finding category
         * in the generated report. Values &lt;= 0 mean unlimited.
         *
         * @param max maximum items per category
         * @return this builder
         */
        public Builder maxCategoryItems(int max) {
            this.maxCategoryItems = Math.max(0, max);
            return this;
        }

        /** Sets the card limit and display order, retaining fixed report candidate identities. */
        public Builder variableStarReportOptions(VariableStarReportOptions options) {
            this.variableStarReportOptions = Objects.requireNonNull(options, "options");
            return this;
        }

        /**
         * Sets the base detection configuration.
         *
         * @param detectionConfig configuration to clone and use as the pipeline baseline;
         *                        {@code null} uses a new default {@link DetectionConfig}
         * @return this builder
         */
        public Builder detectionConfig(DetectionConfig detectionConfig) {
            this.detectionConfig = detectionConfig;
            return this;
        }

        /**
         * Enables Auto-Tune with the supplied profile.
         *
         * @param autoTuneProfile Auto-Tune profile, or {@code null} to disable Auto-Tune
         * @return this builder
         */
        public Builder autoTuneProfile(AutoTuneProfile autoTuneProfile) {
            this.autoTuneProfile = autoTuneProfile;
            return this;
        }

        /**
         * Sets the maximum number of frames to consider when building the Auto-Tune candidate pool.
         *
         * @param autoTuneMaxCandidateFrames requested candidate-frame limit
         * @return this builder
         */
        public Builder autoTuneMaxCandidateFrames(int autoTuneMaxCandidateFrames) {
            this.autoTuneMaxCandidateFrames = autoTuneMaxCandidateFrames;
            return this;
        }

        /**
         * Sets whether the API should reject unsupported input formats or normalize them first.
         *
         * @param inputPreparationMode input-preparation mode
         * @return this builder
         */
        public Builder inputPreparationMode(InputPreparationMode inputPreparationMode) {
            this.inputPreparationMode = Objects.requireNonNull(inputPreparationMode, "inputPreparationMode");
            return this;
        }

        /**
         * Sets how {@link InputPreparationMode#AUTO_PREPARE_TO_16BIT_MONO} stores converted pixel values below zero
         * ({@link NegativeValueHandling#ADD_OFFSET} by default).
         *
         * @param negativeValueHandling negative-value handling
         * @return this builder
         */
        public Builder negativeValueHandling(NegativeValueHandling negativeValueHandling) {
            this.negativeValueHandling = Objects.requireNonNull(negativeValueHandling, "negativeValueHandling");
            return this;
        }

        /**
         * Sets whether the standard HTML report should be exported.
         *
         * @param generateReport {@code true} to export the report, {@code false} for raw results only
         * @return this builder
         */
        public Builder generateReport(boolean generateReport) {
            this.generateReport = generateReport;
            return this;
        }

        /**
         * Sets whether a generated report holds only its data files ({@code report-data.json} and
         * {@code detection_config.json}), without the HTML page, pictures, animations, light curves, enhanced stack or
         * CSV files. The data file is the same one the full report writes. Meant for measuring detection changes; has no
         * effect when no report is generated.
         *
         * @param reportDataOnly {@code true} for the data files only
         * @return this builder
         */
        public Builder reportDataOnly(boolean reportDataOnly) {
            this.reportDataOnly = reportDataOnly;
            return this;
        }

        /**
         * Sets whether the pipeline should fail fast if the sequence appears uncalibrated or misaligned.
         *
         * @param fail {@code true} to fail fast with an exception, {@code false} to record a warning
         * @return this builder
         */
        public Builder failIfUncalibratedOrMisaligned(boolean fail) {
            this.policies = policies.withOnQualityWarning(fail ? DetectionPolicies.OnQualityWarning.STOP
                    : DetectionPolicies.OnQualityWarning.WARN);
            return this;
        }

        /**
         * Sets what the run does at the points where it can stop or choose ({@link DetectionPolicies}); replaces the
         * quality policy that {@link #failIfUncalibratedOrMisaligned(boolean)} set.
         *
         * @param policies the policies
         * @return this builder
         */
        public Builder policies(DetectionPolicies policies) {
            this.policies = Objects.requireNonNull(policies, "policies");
            return this;
        }

        /**
         * Sets an optional progress listener.
         *
         * @param progressListener listener that receives coarse pipeline progress updates
         * @return this builder
         */
        public Builder progressListener(SpacePixelsProgressListener progressListener) {
            this.progressListener = progressListener;
            return this;
        }

        /**
         * Builds an immutable pipeline request.
         *
         * @return pipeline request
         */
        public SpacePixelsPipelineRequest build() {
            return new SpacePixelsPipelineRequest(this);
        }
    }
}
