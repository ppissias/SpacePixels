/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.config.DetectionPolicies;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.InputPreparationMode;
import eu.startales.spacepixels.api.SpacePixelsPipelineApi;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import eu.startales.spacepixels.api.SpacePixelsProgressListener;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.config.SpacePixelsVisualizationPreferencesIO;
import io.github.ppissias.jtransient.config.DetectionConfig;
import eu.startales.spacepixels.util.DebugOutput;

import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Command-line entrypoint for headless batch transient detection on monochrome 16-bit FITS sequences.
 */
public class BatchDetectionCli {

    static class CliArguments {
        private final File inputDir;
        private final File configFile;
        private final AutoTuneProfile autoTuneProfile;
        /** The explicit value options ({@link RunArguments#NAMES} and the conversion options), by name. */
        final java.util.Map<String, String> options;
        /** The GPU mode given ({@code AUTO}, {@code GPU}, {@code CPU}), or null for the saved preference. */
        final String gpuMode;
        final RunArguments.Report report;
        final boolean dataOnly;
        final boolean json;
        final DetectionPolicies policies;
        private final boolean showHelp;

        private CliArguments(File inputDir, File configFile, AutoTuneProfile autoTuneProfile,
                             java.util.Map<String, String> options, RunArguments.Report report, boolean json,
                             DetectionPolicies policies, boolean showHelp) {
            this.inputDir = inputDir;
            this.configFile = configFile;
            this.autoTuneProfile = autoTuneProfile;
            this.options = options;
            this.gpuMode = options.get("gpu") == null ? null : RunArguments.gpuMode(options.get("gpu"));
            this.report = report;
            this.dataOnly = report == RunArguments.Report.DATA;
            this.json = json;
            this.policies = policies;
            this.showHelp = showHelp;
        }

        static CliArguments help() {
            return new CliArguments(null, null, null, java.util.Map.of(), RunArguments.Report.HTML, false,
                    DetectionPolicies.defaults(), true);
        }
    }

    public static void main(String[] args) {
        DebugOutput.configureApplicationLogging();
        int exitCode = execute(args, System.out, System.err);
        System.exit(exitCode);
    }

    static int execute(String[] args, PrintStream out, PrintStream err) {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");

        System.setProperty("java.awt.headless", "true");

        int exitCode = 0;
        try {
            CliArguments cliArguments = parseArguments(args);
            if (cliArguments.showHelp) {
                printUsage(out);
                return 0;
            }

            run(cliArguments, out, err);
        } catch (IllegalArgumentException e) {
            err.println("Argument error: " + e.getMessage());
            printUsage(out);
            exitCode = 2;
        } catch (Exception e) {
            err.println("Batch detection failed: " + e.getMessage());
            if (DebugOutput.isEnabled()) {
                e.printStackTrace(err);
            } else {
                err.println("(Run with -D" + DebugOutput.PROPERTY + "=true for the details.)");
            }
            exitCode = 1;
        }
        return exitCode;
    }

    private static void run(CliArguments cliArguments, PrintStream out, PrintStream err) throws Exception {
        if (!cliArguments.inputDir.exists() || !cliArguments.inputDir.isDirectory()) {
            throw new IOException("Input path is not a directory: " + cliArguments.inputDir.getAbsolutePath());
        }
        if (!cliArguments.configFile.exists() || !cliArguments.configFile.isFile()) {
            throw new IOException("Configuration JSON file not found: " + cliArguments.configFile.getAbsolutePath());
        }

        SpacePixelsDetectionProfile detectionProfile = loadDetectionConfig(cliArguments.configFile);
        DetectionConfig baseConfig = detectionProfile.getDetectionConfig();
        var appConfig = ApplicationSettings.loadDefault().getConfig().copy();
        java.util.function.Function<String, String> option = cliArguments.options::get;
        // Saved visualization preferences, or the --visualization file over the built-in settings.
        VisualizationSettings visualization = cliArguments.options.containsKey("visualization")
                ? RunArguments.visualization(option, VisualizationSettings.defaults())
                : loadVisualizationPreferences(err);
        var options = RunArguments.apply(DetectionRunOptions.capture(appConfig, detectionProfile.getAutoTuneMaxCandidateFrames())
                .withVisualization(visualization.withVariableStarReportOptions(detectionProfile.getVariableStarReportOptions())), option);
        SpacePixelsPipelineApi pipelineApi = new DefaultSpacePixelsPipelineApi();
        SpacePixelsPipelineRequest request = SpacePixelsPipelineRequest.builder(cliArguments.inputDir)
                .detectionConfig(baseConfig)
                .runOptions(options)
                .autoTuneProfile(cliArguments.autoTuneProfile)
                .autoTuneMaxCandidateFrames(detectionProfile.getAutoTuneMaxCandidateFrames())
                .variableStarReportOptions(detectionProfile.getVariableStarReportOptions())
                .inputPreparationMode(ConversionArguments.inputPreparation(cliArguments.options.get("input-preparation")))
                .negativeValueHandling(ConversionArguments.negativeValues(cliArguments.options.get("negative-values")))
                .outlierHandling(ConversionArguments.outliers(cliArguments.options.get("outliers")))
                .generateReport(cliArguments.report != RunArguments.Report.NONE)
                .reportDataOnly(cliArguments.report == RunArguments.Report.DATA)
                .policies(cliArguments.policies)
                .progressListener(DebugOutput.isEnabled() ? createConsoleProgressListener("Pipeline", out) : null)
                .build();

        SpacePixelsPipelineResult pipelineResult = pipelineApi.run(request);
        File reportFile = pipelineResult.getReportFile();
        if (cliArguments.report != RunArguments.Report.NONE && reportFile == null) {
            throw new IOException("Pipeline completed without producing an export report.");
        }
        if (cliArguments.json) {
            out.println(summary(pipelineResult, cliArguments.report));
            return;
        }
        if (pipelineResult.hasCalibrationWarning()) {
            out.println("Warning: " + pipelineResult.getCalibrationWarning());
        }
        for (var stage : pipelineResult.getStageOutcomes()) {
            if (stage.stage().equals("masks") && stage.status().equals("warned")) out.println("Warning: " + stage.message());
            if (stage.status().equals("fallback")) {
                out.println("Warning: " + stage.stage() + " failed (" + stage.message() + "); detected with the profile as given.");
            }
        }
        if (reportFile != null) {
            out.println((cliArguments.report == RunArguments.Report.DATA ? "Report data: " : "Report file: ") + reportFile.getAbsolutePath());
        } else {
            out.println("Detection finished; no report was asked for (--report none).");
        }
    }

    /**
     * The run as JSON, for scripts: the folders, the report (null without one), the warning, and each stage's outcome.
     */
    static String summary(SpacePixelsPipelineResult result, RunArguments.Report report) {
        java.util.Map<String, Object> s = new java.util.LinkedHashMap<>();
        s.put("inputDirectory", String.valueOf(result.getOriginalInputDirectory()));
        s.put("preparedDirectory", String.valueOf(result.getPreparedInputDirectory()));
        s.put("inputWasPrepared", result.isInputWasPrepared());
        s.put("report", report.name().toLowerCase(Locale.ROOT));
        s.put("reportFile", result.getReportFile() == null ? null : result.getReportFile().getAbsolutePath());
        s.put("autoTuneApplied", result.isAutoTuneApplied());
        s.put("warning", result.getCalibrationWarning());
        java.util.List<java.util.Map<String, Object>> stages = new java.util.ArrayList<>();
        for (var stage : result.getStageOutcomes()) {
            java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("stage", stage.stage());
            item.put("status", stage.status());
            if (stage.message() != null) item.put("message", stage.message());
            stages.add(item);
        }
        s.put("stages", stages);
        return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create().toJson(s);
    }

    private static SpacePixelsDetectionProfile loadDetectionConfig(File configFile) throws IOException {
        try (FileReader reader = new FileReader(configFile)) {
            return SpacePixelsDetectionProfileIO.load(reader);
        }
    }

    /** Reads the saved visualization preferences once, over the built-in visualization settings. */
    private static VisualizationSettings loadVisualizationPreferences(PrintStream err) {
        File visualizationPreferencesFile = new File(System.getProperty("user.home"), SpacePixelsVisualizationPreferencesIO.DEFAULT_FILENAME);
        if (!visualizationPreferencesFile.exists()) {
            return VisualizationSettings.defaults();
        }

        try (FileReader reader = new FileReader(visualizationPreferencesFile)) {
            return SpacePixelsVisualizationPreferencesIO.load(reader).applyTo(VisualizationSettings.defaults());
        } catch (IOException e) {
            err.println("Failed to load visualization preferences: " + e.getMessage());
            return VisualizationSettings.defaults();
        }
    }

    /** The value options besides the policies: {@link RunArguments#NAMES} and the conversion options. */
    private static final java.util.Set<String> VALUE_OPTIONS = java.util.stream.Stream.concat(RunArguments.NAMES.stream(),
            ConversionArguments.NAMES.stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());

    static CliArguments parseArguments(String[] args) {
        if (args.length == 0) {
            return CliArguments.help();
        }

        List<String> positionalArgs = new ArrayList<>();
        AutoTuneProfile autoTuneProfile = null;
        java.util.Map<String, String> options = new java.util.HashMap<>();
        RunArguments.Report legacyReport = null;
        boolean json = false;
        DetectionPolicies policies = DetectionPolicies.defaults();

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--help".equalsIgnoreCase(arg) || "-h".equalsIgnoreCase(arg)) {
                return CliArguments.help();
            }
            if ("--data-only".equalsIgnoreCase(arg)) {
                legacyReport = RunArguments.Report.DATA;
                continue;
            }
            if ("--json".equalsIgnoreCase(arg)) {
                json = true;
                continue;
            }
            if ("-a".equals(arg)) arg = "--auto-tune";
            if (arg.startsWith("--")) {
                String name = arg.substring(2);
                String value = null;
                int eq = name.indexOf('=');
                if (eq > 0) {
                    value = name.substring(eq + 1);
                    name = name.substring(0, eq);
                }
                name = name.toLowerCase(Locale.ROOT);
                boolean known = name.equals("auto-tune") || PolicyOptions.NAMES.contains(name) || VALUE_OPTIONS.contains(name);
                if (!known) throw new IllegalArgumentException("Unknown option --" + name + ".");
                if (value == null) {
                    if (i + 1 >= args.length) throw new IllegalArgumentException("Missing value after --" + name + ".");
                    value = args[++i];
                }
                if (name.equals("auto-tune")) autoTuneProfile = parseAutoTuneProfile(value);
                else if (PolicyOptions.NAMES.contains(name)) policies = PolicyOptions.apply(policies, name, value);
                else options.put(name, value);
                continue;
            }
            positionalArgs.add(arg);
        }

        if (positionalArgs.size() != 2) {
            throw new IllegalArgumentException("Expected exactly 2 positional arguments: <fits_directory> <detection_config.json>.");
        }
        // Checked now, so a wrong value fails before any work.
        if (options.get("gpu") != null) RunArguments.gpuMode(options.get("gpu"));
        if (options.get("max-category-items") != null) RunArguments.maxCategoryItems(options.get("max-category-items"));
        ConversionArguments.inputPreparation(options.get("input-preparation"));
        ConversionArguments.negativeValues(options.get("negative-values"));
        ConversionArguments.outliers(options.get("outliers"));
        RunArguments.Report report = RunArguments.report(options.get("report"), legacyReport, RunArguments.Report.HTML);

        return new CliArguments(new File(positionalArgs.get(0)), new File(positionalArgs.get(1)), autoTuneProfile,
                java.util.Map.copyOf(options), report, json, policies, false);
    }

    private static AutoTuneProfile parseAutoTuneProfile(String value) {
        try {
            // Also accepts the names of earlier versions (conservative, balanced, aggressive).
            return AutoTuneProfile.parse(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Unknown auto-tune profile '" + value + "'. Expected low, medium, high or maximum.");
        }
    }

    private static SpacePixelsProgressListener createConsoleProgressListener(String prefix, PrintStream out) {
        return new SpacePixelsProgressListener() {
            private int lastPercent = -1;
            private String lastMessage = "";

            @Override
            public synchronized void onProgress(int percentage, String message) {
                if (percentage != lastPercent || !Objects.equals(message, lastMessage)) {
                    out.printf(Locale.US, "[%s %3d%%] %s%n", prefix, percentage, message);
                    lastPercent = percentage;
                    lastMessage = message;
                }
            }
        };
    }

    private static void printUsage(PrintStream out) {
        out.println("==================================================================");
        out.println("  SpacePixels - Batch Detection CLI");
        out.println("==================================================================");
        out.println("Usage:");
        out.println("  java eu.startales.spacepixels.tools.BatchDetectionCli <fits_directory> <detection_config.json> [options]");
        out.println();
        out.println("Options:");
        out.println("  --auto-tune <low|medium|high|maximum>   Tune the profile on the frames first (default: off).");
        out.println("  --report <html|data|none>               What to write (default: html). --data-only is --report data.");
        out.println("  --json                                  Print a JSON summary (folders, report, warning, each stage's outcome).");
        out.println("  --on-quality-warning <warn|stop>        A sampled calibration or alignment warning (default: warn).");
        out.println("  --on-mask-error <warn|stop>             A data-quality mask that cannot be read (default: warn).");
        out.println("  --on-auto-tune-error <stop|use-profile> A failed Auto-Tune (default: stop).");
        out.println("  --input-preparation <strict|convert>    Convert an aligned folder to 16-bit mono first (default: strict).");
        out.println("  --negative-values <offset|clip>         Converted values below zero (default: offset).");
        out.println("  --outliers <stop|clip|preserve>         Converted values outside the headroom (default: stop).");
        out.println("  --gpu <auto|gpu|cpu>, --gpu-device <id> Compute for this run (default: your settings).");
        out.println("  --max-category-items <number>           Most cards per finding category in the report (0: all).");
        out.println("  --visualization <file>                  Rendering choices from this file instead of your saved ones.");
        out.println("  --site <IAU code>, --latitude <deg>, --longitude <deg>, --altitude <m>");
        out.println("                                          The observing site when the frames do not say (default: your settings).");
        out.println();
        out.println("Notes:");
        out.println("  - The input directory must contain only uncompressed unsigned 16-bit (BZERO 32768) monochrome FITS files with identical dimensions.");
        out.println("  - The configuration JSON should be a SpacePixels detection profile (flat DetectionConfig fields, autoTuneMaxCandidateFrames and variable-star report presentation).");
        out.println("  - Packaged distributions include config/default_detection_profile.json as a starting point.");
        out.println("  - When Auto-Tune is enabled, the tuned configuration is used for the pipeline run and exported with the report.");
        out.println("  - --report data writes only report-data.json and detection_config.json (no HTML page, pictures, animations or CSV files), for measuring detection changes quickly.");
        out.println("  - The same options in spacepixels-cli detect behave the same; nothing asks during the run.");
        out.println("  - Only the report path and problems are printed; add -D" + DebugOutput.PROPERTY + "=true to the JVM options for progress and diagnostics.");
        out.println();
        out.println("Packaged launcher example:");
        out.println("  batchDetect.bat \"C:\\astro\\sequence\" \"config\\default_detection_profile.json\" --auto-tune high");
        out.println();
        out.println("Gradle example:");
        out.println("  gradlew.bat batchDetect -PbatchArgs=\"\\\"C:\\\\astro\\\\sequence\\\" \\\"src\\\\dist\\\\config\\\\default_detection_profile.json\\\" --auto-tune high\"");
    }
}
