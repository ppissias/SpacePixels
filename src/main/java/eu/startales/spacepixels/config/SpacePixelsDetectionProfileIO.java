/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.config.DetectionConfigRules;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Reads and writes SpacePixels detection-profile JSON while keeping compatibility with JTransient's
 * flat {@link DetectionConfig} payload and older SpacePixels profile files.
 */
public final class SpacePixelsDetectionProfileIO {

    public static final String DEFAULT_FILENAME = "spacepixels_detection_profile.json";
    public static final String LEGACY_FILENAME = "spacepixels_jtransient.json";

    private static final String AUTO_TUNE_MAX_CANDIDATE_FRAMES_FIELD = "autoTuneMaxCandidateFrames";
    private static final String VARIABLE_CARD_LIMIT_FIELD = "variableStarMaxCandidateCards";
    private static final String VARIABLE_SORT_ORDER_FIELD = "variableStarSortOrder";
    private static final String FAINT_MOVER_AUTO_MAX_SPEED_FIELD = "faintMoverAutoMaxSpeed";
    private static final String FAINT_MOVER_MODE_FIELD = "faintMoverMode";
    private static final String QUALITY_GROW_SIGMA_MULTIPLIER_FIELD = "qualityGrowSigmaMultiplier";
    private static final String QUALITY_MAX_ELONGATION_FOR_FWHM_FIELD = "qualityMaxElongationForFwhm";
    private static final String LEGACY_GROW_SIGMA_MULTIPLIER_FIELD = "growSigmaMultiplier";
    private static final String LEGACY_MAX_ELONGATION_FOR_FWHM_FIELD = "maxElongationForFwhm";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private SpacePixelsDetectionProfileIO() {
    }

    public static SpacePixelsDetectionProfile load(Reader reader) throws IOException {
        JsonObject root = readRoot(reader);
        migrateLegacyQualityFields(root);
        // The automatic fastest motion was a SpacePixels key under the same name before it became the engine's
        // DetectionConfig.faintMoverAutoMaxSpeed, so earlier profiles load it as they are. Gson would read any string as
        // false; a value that is not a JSON boolean is refused.
        JsonElement autoMaxElement = root.get(FAINT_MOVER_AUTO_MAX_SPEED_FIELD);
        if (autoMaxElement != null && !autoMaxElement.isJsonNull()
                && (!autoMaxElement.isJsonPrimitive() || !autoMaxElement.getAsJsonPrimitive().isBoolean())) {
            throw new IOException("Invalid value for " + FAINT_MOVER_AUTO_MAX_SPEED_FIELD + ".");
        }
        JsonElement modeElement = root.get(FAINT_MOVER_MODE_FIELD);
        if (modeElement != null && !modeElement.isJsonNull()) {
            try {
                if (!modeElement.isJsonPrimitive() || !modeElement.getAsJsonPrimitive().isNumber()) {
                    throw new IOException("Invalid value for " + FAINT_MOVER_MODE_FIELD + ".");
                }
                int mode = modeElement.getAsBigDecimal().intValueExact();
                if (mode < -1 || mode > DetectionConfig.FAINT_MOVERS_BOTH) {
                    throw new IOException("Invalid value for " + FAINT_MOVER_MODE_FIELD + ".");
                }
            } catch (RuntimeException ex) {
                throw new IOException("Invalid value for " + FAINT_MOVER_MODE_FIELD + ".", ex);
            }
        }
        DetectionConfig detectionConfig = GSON.fromJson(root, DetectionConfig.class);
        if (detectionConfig == null) {
            throw new IOException("Configuration file did not contain a DetectionConfig object.");
        }
        try {
            detectionConfig = DetectionConfigRules.snapshot(detectionConfig, DetectionConfigRules.Operation.CONFIGURATION);
        } catch (DetectionConfigRules.InvalidConfigurationException failure) {
            throw new IOException("Invalid detection profile: " + failure.getMessage(), failure);
        }
        // Profiles resolve the legacy enable/trail switch pair into an explicit mode (defaulting to Point for new profiles).
        detectionConfig.faintMoverMode = detectionConfig.effectiveFaintMoverMode();

        int autoTuneMaxCandidateFrames = SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES;
        JsonElement autoTuneElement = root.get(AUTO_TUNE_MAX_CANDIDATE_FRAMES_FIELD);
        if (autoTuneElement != null && !autoTuneElement.isJsonNull()) {
            try {
                autoTuneMaxCandidateFrames = SpacePixelsDetectionProfile.normalizeAutoTuneMaxCandidateFrames(autoTuneElement.getAsInt());
            } catch (Exception ex) {
                throw new IOException("Invalid value for " + AUTO_TUNE_MAX_CANDIDATE_FRAMES_FIELD + ".", ex);
            }
        }

        VariableStarReportOptions options;
        try {
            int limit = root.has(VARIABLE_CARD_LIMIT_FIELD) ? root.get(VARIABLE_CARD_LIMIT_FIELD).getAsBigDecimal().intValueExact()
                    : VariableStarReportOptions.DEFAULT_MAX_CANDIDATE_CARDS;
            var order = root.has(VARIABLE_SORT_ORDER_FIELD)
                    ? VariableStarReportOptions.SortOrder.valueOf(root.get(VARIABLE_SORT_ORDER_FIELD).getAsString())
                    : VariableStarReportOptions.DEFAULT.sortOrder();
            options = new VariableStarReportOptions(limit, order);
        } catch (RuntimeException e) {
            throw new IOException("Invalid variable-star report presentation settings.", e);
        }
        return new SpacePixelsDetectionProfile(detectionConfig, autoTuneMaxCandidateFrames, options);
    }

    public static boolean needsMigration(Reader reader) throws IOException {
        JsonObject saved = readRoot(reader);
        JsonObject current = GSON.toJsonTree(new DetectionConfig()).getAsJsonObject();
        current.addProperty(AUTO_TUNE_MAX_CANDIDATE_FRAMES_FIELD, SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES);
        current.addProperty(VARIABLE_CARD_LIMIT_FIELD, VariableStarReportOptions.DEFAULT_MAX_CANDIDATE_CARDS);
        current.addProperty(VARIABLE_SORT_ORDER_FIELD, VariableStarReportOptions.DEFAULT.sortOrder().name());
        if (!saved.keySet().equals(current.keySet())) {
            return true;
        }
        JsonElement modeElement = saved.get(FAINT_MOVER_MODE_FIELD);
        if (modeElement == null || !modeElement.isJsonPrimitive() || !modeElement.getAsJsonPrimitive().isNumber()) {
            return true;
        }
        try {
            int mode = modeElement.getAsBigDecimal().intValueExact();
            return mode < DetectionConfig.FAINT_MOVERS_OFF || mode > DetectionConfig.FAINT_MOVERS_BOTH;
        } catch (RuntimeException ex) {
            return true;
        }
    }

    public static File migrate(File sourceFile, File targetFile, SpacePixelsDetectionProfile detectionProfile) throws IOException {
        Path source = sourceFile.toPath().toAbsolutePath().normalize();
        Path target = targetFile.toPath().toAbsolutePath().normalize();
        try (StagedFile staged = new StagedFile(target.toFile())) {
            try (Writer writer = staged.newWriter()) {
                write(writer, detectionProfile);
            }

            if (!source.equals(target)) {
                // A profile under the legacy name moves to the current name, which must not exist yet.
                if (Files.exists(target)) {
                    throw new FileAlreadyExistsException(target.toString());
                }
                staged.publish();
                return sourceFile;
            }

            Path backup = Files.createTempFile(source.getParent(), source.getFileName().toString() + ".backup-", ".json");
            try {
                Files.copy(source, backup, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                Files.deleteIfExists(backup);
                throw ex;
            }
            staged.publish();
            return backup.toFile();
        }
    }

    public static void write(Writer writer, SpacePixelsDetectionProfile detectionProfile) {
        write(writer, detectionProfile.getDetectionConfig(), detectionProfile.getAutoTuneMaxCandidateFrames(),
                detectionProfile.getVariableStarReportOptions());
    }

    public static void write(Writer writer, DetectionConfig detectionConfig, int autoTuneMaxCandidateFrames) {
        write(writer, detectionConfig, autoTuneMaxCandidateFrames, VariableStarReportOptions.DEFAULT);
    }

    public static void write(Writer writer, DetectionConfig detectionConfig, int autoTuneMaxCandidateFrames,
                             VariableStarReportOptions options) {
        JsonObject root = GSON.toJsonTree(detectionConfig).getAsJsonObject();
        root.addProperty(FAINT_MOVER_MODE_FIELD, detectionConfig.effectiveFaintMoverMode());
        root.addProperty(
                AUTO_TUNE_MAX_CANDIDATE_FRAMES_FIELD,
                SpacePixelsDetectionProfile.normalizeAutoTuneMaxCandidateFrames(autoTuneMaxCandidateFrames));
        root.addProperty(VARIABLE_CARD_LIMIT_FIELD, options.maxCandidateCards());
        root.addProperty(VARIABLE_SORT_ORDER_FIELD, options.sortOrder().name());
        GSON.toJson(root, writer);
    }

    private static JsonObject readRoot(Reader reader) throws IOException {
        JsonElement rootElement = JsonParser.parseReader(reader);
        if (rootElement == null || rootElement.isJsonNull() || !rootElement.isJsonObject()) {
            throw new IOException("Configuration file did not contain a JSON object.");
        }
        return rootElement.getAsJsonObject();
    }

    private static void migrateLegacyQualityFields(JsonObject root) {
        if (!root.has(QUALITY_GROW_SIGMA_MULTIPLIER_FIELD)) {
            JsonElement growSigma = root.get(LEGACY_GROW_SIGMA_MULTIPLIER_FIELD);
            if (growSigma != null && !growSigma.isJsonNull()) {
                root.add(QUALITY_GROW_SIGMA_MULTIPLIER_FIELD, growSigma.deepCopy());
            }
        }

        if (!root.has(QUALITY_MAX_ELONGATION_FOR_FWHM_FIELD)) {
            JsonElement legacyMaxElongation = root.get(LEGACY_MAX_ELONGATION_FOR_FWHM_FIELD);
            if (legacyMaxElongation != null && !legacyMaxElongation.isJsonNull()) {
                root.add(QUALITY_MAX_ELONGATION_FOR_FWHM_FIELD, legacyMaxElongation.deepCopy());
            }
        }
        root.remove(LEGACY_MAX_ELONGATION_FOR_FWHM_FIELD);
    }
}
