/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.config.SpacePixelsVisualizationPreferencesIO;
import eu.startales.spacepixels.config.VisualizationSettings;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * The per-run options both detection command lines take, read the same way (DEVELOPER.md, Entry points to the engine):
 * {@code --report html|data|none}, {@code --gpu auto|gpu|cpu}, {@code --gpu-device <id>},
 * {@code --max-category-items <n>}, {@code --visualization <file>} and the site overrides {@code --site <IAU code>},
 * {@code --latitude <deg>}, {@code --longitude <deg>}, {@code --altitude <m>}. Explicit options take precedence over
 * the profile, the workspace and the saved preferences; valid site metadata in the frames still comes first.
 */
public final class RunArguments {
    /** The value options, without the leading dashes. */
    public static final List<String> NAMES = List.of("report", "gpu", "gpu-device", "max-category-items", "visualization",
            "site", "latitude", "longitude", "altitude");

    /** What a run exports. */
    public enum Report {
        /** The full HTML report. */
        HTML,
        /** {@code report-data.json} and {@code detection_config.json} only. */
        DATA,
        /** No report: a summary only. */
        NONE
    }

    private RunArguments() { }

    /**
     * The report choice: {@code --report}, else the legacy flag's choice ({@code --html}, {@code --data-only}), else
     * the command's default.
     *
     * @throws IllegalArgumentException for an unknown value, or a legacy flag that contradicts {@code --report}
     */
    public static Report report(String value, Report legacy, Report fallback) {
        if (value == null) return legacy != null ? legacy : fallback;
        Report report = switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "html" -> Report.HTML;
            case "data" -> Report.DATA;
            case "none" -> Report.NONE;
            default -> throw new IllegalArgumentException("--report is html, data or none, not " + value + ".");
        };
        if (legacy != null && legacy != report) {
            throw new IllegalArgumentException("--report " + value + " contradicts --" + (legacy == Report.HTML ? "html" : "data-only") + ".");
        }
        return report;
    }

    /** The rendering choices: those of {@code --visualization <file>} over {@code base}, else {@code base}. */
    public static VisualizationSettings visualization(Function<String, String> option, VisualizationSettings base) throws IOException {
        String path = option.apply("visualization");
        if (path == null) return base;
        File file = new File(path);
        if (!file.isFile()) throw new IllegalArgumentException("--visualization: no file " + file + ".");
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return SpacePixelsVisualizationPreferencesIO.load(reader).applyTo(base);
        }
    }

    /**
     * The run options with the explicit GPU, card-limit and site options applied.
     *
     * @throws IllegalArgumentException for an invalid value
     */
    public static DetectionRunOptions apply(DetectionRunOptions options, Function<String, String> option) {
        String gpu = option.apply("gpu");
        if (gpu != null) options = options.withGpuMode(gpuMode(gpu));
        String device = option.apply("gpu-device");
        if (device != null) options = options.withGpuDeviceId(device);
        String items = option.apply("max-category-items");
        if (items != null) options = options.withVisualization(options.visualization().withMaxCategoryItems(maxCategoryItems(items)));
        String site = option.apply("site"), latitude = option.apply("latitude"), longitude = option.apply("longitude"),
                altitude = option.apply("altitude");
        if (site != null || latitude != null || longitude != null || altitude != null) {
            options = options.withSite(site, latitude, longitude, altitude);
        }
        return options;
    }

    /** {@code auto}, {@code gpu} or {@code cpu} as the run options' mode. */
    public static String gpuMode(String value) {
        return switch (value == null ? "" : value.trim().toLowerCase(Locale.ROOT)) {
            case "auto" -> "AUTO";
            case "gpu" -> "GPU";
            case "cpu" -> "CPU";
            default -> throw new IllegalArgumentException("--gpu is auto, gpu or cpu, not " + value + ".");
        };
    }

    /** A non-negative card limit per finding category; 0 is unlimited. */
    public static int maxCategoryItems(String value) {
        try {
            int max = Integer.parseInt(value.trim());
            if (max < 0) throw new IllegalArgumentException("--max-category-items must be 0 or more, not " + value + ".");
            return max;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--max-category-items is a whole number, not " + value + ".");
        }
    }
}
