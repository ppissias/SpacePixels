/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientRunResult;
import eu.startales.spacepixels.transients.TransientsService;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The {@code transients} command: runs the fixed-camera analysis on one folder and fills the JSON
 * document printed to standard output.
 */
final class TransientSteps {
    private TransientSteps() {
    }

    /**
     * Runs the command.
     *
     * @param folder folder of fixed-camera frames
     * @param output output folder or null for a new timestamped folder in {@code folder}
     * @param exclude excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds camera clock offset east of UTC in seconds, or null
     * @param again true to rerun even when the output folder is already complete
     * @param settings camera and detection settings from the options
     * @param autoTuneLevel Auto-Tune level or null off
     * @param autoTunePointTarget point-flash target or null
     * @param overrideStreakSigma true when the streak sigma option was given
     * @param overrideStreakTrackSigma true when the streak-track sigma option was given
     * @param overrideDottedTrailSigma true when the dotted-trail sigma option was given
     * @param overridePointFlashSigma true when the point-flash sigma option was given
     * @param sirilExecutablePath Siril CLI for camera RAW files or null
     * @param keepRawCache true to keep the RAW mono cache
     * @param measureSensitivity true to measure injected sensitivity
     * @param saveConvertedFrames true to save decoded RAW frames in the folder for later runs
     * @param saveCandidates keep the broad measurements after a full calibration
     * @param reuse use the saved thresholds without tuning
     * @param regenerate reapply selection to the saved measurements without detection
     * @param document command result document to fill
     * @param log progress stream
     * @return exit code
     * @throws Exception on unreadable frames or output failures
     */
    static int run(File folder, File output, File exclude, boolean screenOnly, Double clockOffsetSeconds,
                   boolean again, CameraSettings settings, AutoTuneProfile autoTuneLevel,
                   Double autoTunePointTarget, boolean overrideStreakSigma, boolean overrideStreakTrackSigma,
                   boolean overrideDottedTrailSigma, boolean overridePointFlashSigma,
                   String sirilExecutablePath, boolean keepRawCache, boolean measureSensitivity,
                   boolean saveConvertedFrames, boolean saveCandidates, boolean reuse, boolean regenerate,
                   Map<String, Object> document, PrintStream log) throws Exception {
        TransientRunResult result;
        try {
            TransientRequest request = new TransientRequest(folder, output, exclude, screenOnly, clockOffsetSeconds,
                    again, settings, autoTuneLevel, autoTunePointTarget, overrideStreakSigma,
                    overrideStreakTrackSigma, overrideDottedTrailSigma, overridePointFlashSigma,
                    sirilExecutablePath, keepRawCache, measureSensitivity, null, saveConvertedFrames)
                    .withStorage(new TransientRequest.Storage(saveCandidates, reuse, regenerate, null));
            result = TransientsService.run(request, log::println);
        } catch (IllegalArgumentException invalid) {
            throw new CliException(CliException.INVALID_INPUT, invalid.getMessage());
        }
        document.put("status", result.reused ? "skipped" : result.screenOnly ? "screen-only" : "complete");
        document.put("folder", folder.getPath());
        document.put("outputFolder", result.outputFolder.getAbsolutePath());
        document.put("reportFile", result.reportFile.getAbsolutePath());
        document.put("jsonFile", result.jsonFile.getAbsolutePath());
        document.put("screenOnly", result.screenOnly);
        if (result.reused) {
            try {
                JsonObject existing = JsonParser.parseString(Files.readString(result.jsonFile.toPath(),
                        StandardCharsets.UTF_8)).getAsJsonObject();
                if (existing.has("frames") && existing.get("frames").isJsonObject()
                        && existing.getAsJsonObject("frames").has("count")) {
                    if (result.savedCalibration != null) document.put("savedCalibration", result.savedCalibration);
            if (result.storageWarning != null) document.put("storageWarning", result.storageWarning);
            document.put("frames", existing.getAsJsonObject("frames").get("count").getAsInt());
                }
                if (existing.has("counts") && existing.get("counts").isJsonObject()) {
                    document.put("counts", toMap(existing.getAsJsonObject("counts")));
                }
                if (existing.has("counts") && existing.getAsJsonObject("counts").has("total")) {
                    document.put("events", existing.getAsJsonObject("counts").get("total").getAsInt());
                }
            } catch (RuntimeException ignored) {
                // The completion flag was already checked; a damaged summary still returns the file paths.
            }
            log.println("Already complete: " + result.jsonFile.getAbsolutePath() + " (use --again to run again)");
        } else {
            document.put("frames", result.inventory.frames.size());
            document.put("counts", new LinkedHashMap<>(result.countsSummary()));
            document.put("events", result.mainEvents().size());
            Map<String, Object> poor = new LinkedHashMap<>();
            poor.put("frames", result.screening == null ? 0 : countPoorFrames(result));
            poor.put("counts", new LinkedHashMap<>(result.poorConditionCountsSummary()));
            poor.put("events", result.poorConditionEvents().size());
            document.put("poorConditions", poor);
            if (result.suggestedExclusionsFile != null) {
                document.put("suggestedExcludedAreas", result.suggestedExclusionsFile.getAbsolutePath());
                document.put("suggestedExclusionCount", result.suggestedPlaces.size());
            }
            if (result.autoTune != null) {
                Map<String, Object> tune = new LinkedHashMap<>();
                tune.put("level", result.autoTune.level == null ? null : result.autoTune.level.name());
                tune.put("sensitivityMeasured", result.autoTune.sensitivityMeasured);
                tune.put("pointTargetPerHour", result.autoTune.level == null ? null : result.autoTune.pointTargetPerHour);
                tune.put("chosenThresholds", new LinkedHashMap<>(result.autoTune.chosenSigmas));
                tune.put("measuredNullRates", new LinkedHashMap<>(result.autoTune.measuredNullRates));
                tune.put("sampledHours", result.autoTune.sampledHours);
                tune.put("sampledFrames", result.autoTune.sampledFrames);
                tune.put("poorConditionSharePercent", Math.round(result.autoTune.poorConditionShare * 10000.0) / 100.0);
                document.put("autoTune", tune);
            }
            document.put("durationMillis", result.totalMillis);
        }
        return CliException.OK;
    }

    /**
     * Parses an on/off option.
     *
     * @param option option name including dashes
     * @param value option text, or null
     * @param otherwise value when not given
     * @return parsed switch
     * @throws CliException when the text is neither on nor off
     */
    static boolean onOff(String option, String value, boolean otherwise) {
        if (value == null) return otherwise;
        String text = value.trim();
        if (text.equalsIgnoreCase("on")) return true;
        if (text.equalsIgnoreCase("off")) return false;
        throw new CliException(CliException.INVALID_INPUT, option + " must be on or off, not '" + value + "'.");
    }

    /**
     * Parses a positive source threshold in noise sigmas.
     *
     * @param option option name including dashes
     * @param value option text, or null
     * @param otherwise value when not given
     * @return parsed threshold
     * @throws CliException when the text is not a positive finite number
     */
    static double sigma(String option, String value, double otherwise) {
        double parsed = number(option, value, otherwise);
        if (parsed <= 0.0) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be greater than 0, not '" + value + "'.");
        }
        return parsed;
    }

    /** Counts frames touching screening poor-condition flags. */
    private static int countPoorFrames(TransientRunResult result) {
        int n = 0;
        for (int i = 0; i < result.inventory.frames.size(); i++) if (result.isPoorConditionFrame(i)) n++;
        return n;
    }

    /**
     * Parses a non-negative finite number option (for example an Auto-Tune point target).
     *
     * @param option option name including dashes
     * @param value option text, or null
     * @return parsed value, or null when not given
     * @throws CliException when the text is not a non-negative finite number
     */
    static Double nonNegative(String option, String value) {
        if (value == null) return null;
        double parsed;
        try {
            parsed = Double.parseDouble(value.trim());
            if (!Double.isFinite(parsed)) throw new NumberFormatException();
        } catch (NumberFormatException notANumber) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be a number, not '" + value + "'.");
        }
        if (parsed < 0.0) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be 0 or more, not '" + value + "'.");
        }
        return parsed;
    }

    /**
     * Parses a non-negative minimum streak length in pixels.
     *
     * @param option option name including dashes
     * @param value option text, or null
     * @param otherwise value when not given
     * @return parsed length
     * @throws CliException when the text is negative or not a number
     */
    static double minLength(String option, String value, double otherwise) {
        double parsed = number(option, value, otherwise);
        if (parsed < 0.0) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be 0 or more, not '" + value + "'.");
        }
        return parsed;
    }

    /**
     * Parses a whole number in a range, such as the dots a dotted trail needs.
     *
     * @param option option name including dashes
     * @param value option text, or null
     * @param otherwise value when not given
     * @param lowest smallest allowed value
     * @param highest largest allowed value
     * @return parsed value
     * @throws CliException when the text is not a whole number in the range
     */
    static int wholeNumber(String option, String value, int otherwise, int lowest, int highest) {
        if (value == null) return otherwise;
        int parsed;
        try {
            parsed = Integer.parseInt(value.trim());
        } catch (NumberFormatException notANumber) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be a whole number, not '" + value + "'.");
        }
        if (parsed < lowest || parsed > highest) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be from " + lowest + " to " + highest
                    + ", not '" + value + "'.");
        }
        return parsed;
    }

    /** Parses a finite number option. */
    private static double number(String option, String value, double otherwise) {
        if (value == null) return otherwise;
        try {
            double parsed = Double.parseDouble(value.trim());
            if (!Double.isFinite(parsed)) throw new NumberFormatException();
            return parsed;
        } catch (NumberFormatException notANumber) {
            throw new CliException(CliException.INVALID_INPUT, option + " must be a number, not '" + value + "'.");
        }
    }

    /**
     * Parses a camera clock offset east of UTC: {@code +HH:MM}, {@code -HHMM},
     * {@code +HH} or {@code Z}/{@code UTC} for zero.
     *
     * @param value option text, or null
     * @return offset in seconds, or null when not given
     * @throws CliException when the text is not a valid offset
     */
    static Double clockOffset(String value) {
        if (value == null) return null;
        String text = value.trim();
        if (text.equalsIgnoreCase("Z") || text.equalsIgnoreCase("UTC") || text.equals("+00:00")
                || text.equals("-00:00") || text.equals("0")) {
            return 0.0;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([+-])(\\d{1,2})(?::?(\\d{2}))?$").matcher(text);
        if (!m.matches()) {
            throw new CliException(CliException.INVALID_INPUT,
                    "--clock-offset must be +HH:MM or -HH:MM (camera clock east of UTC), not '" + value + "'.");
        }
        int sign = m.group(1).equals("-") ? -1 : 1;
        int hours = Integer.parseInt(m.group(2));
        int minutes = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        if (hours > 14 || minutes > 59) {
            throw new CliException(CliException.INVALID_INPUT,
                    "--clock-offset has an out-of-range hour or minute: '" + value + "'.");
        }
        return sign * (hours * 3600.0 + minutes * 60.0);
    }

    /** Converts a JSON object's primitive values to a plain map. */
    private static Map<String, Object> toMap(JsonObject obj) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            JsonElement v = e.getValue();
            if (v.isJsonPrimitive()) out.put(e.getKey(), v.getAsInt());
        }
        return out;
    }
}
