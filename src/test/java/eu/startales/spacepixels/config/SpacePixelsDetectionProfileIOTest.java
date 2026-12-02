package eu.startales.spacepixels.config;

import com.google.gson.Gson;
import io.github.ppissias.jtransient.config.DetectionConfig;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Verifies that SpacePixels detection-profile persistence keeps the extra auto-tune candidate-pool
 * setting and legacy field-name migration compatible with older profile JSON.
 */
public class SpacePixelsDetectionProfileIOTest {

    @Test public void presentationOptionsDefaultAndRoundTripWithoutChangingDetectionFields() throws Exception {
        var old = SpacePixelsDetectionProfileIO.load(new StringReader("{\"detectionSigmaMultiplier\":6.5}"));
        assertEquals(VariableStarReportOptions.DEFAULT, old.getVariableStarReportOptions());
        for (var order : VariableStarReportOptions.SortOrder.values()) {
            var options = new VariableStarReportOptions(60, order);
            StringWriter out = new StringWriter();
            SpacePixelsDetectionProfileIO.write(out, new SpacePixelsDetectionProfile(old.getDetectionConfig(), 30, options));
            var loaded = SpacePixelsDetectionProfileIO.load(new StringReader(out.toString()));
            assertEquals(options, loaded.getVariableStarReportOptions());
            assertEquals(6.5, loaded.getDetectionConfig().detectionSigmaMultiplier, 0);
            assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(out.toString())));
        }
        for (String invalid : new String[]{"{\"variableStarMaxCandidateCards\":0}", "{\"variableStarMaxCandidateCards\":1001}",
                "{\"variableStarMaxCandidateCards\":60.5}", "{\"variableStarSortOrder\":\"UNKNOWN\"}"}) {
            try { SpacePixelsDetectionProfileIO.load(new StringReader(invalid)); org.junit.Assert.fail("Invalid presentation accepted"); }
            catch (java.io.IOException expected) { }
        }
    }

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /** A profile saved before the faint-streak search gets it on; a saved choice to switch it off survives. */
    @Test
    public void faintStreakSearchDefaultsOnForOldProfilesAndKeepsAnExplicitChoice() throws Exception {
        SpacePixelsDetectionProfile old = SpacePixelsDetectionProfileIO.load(new StringReader("{\"detectionSigmaMultiplier\":6.5}"));
        assertTrue(old.getDetectionConfig().enableFaintStreakSearch);

        DetectionConfig config = new DetectionConfig();
        config.enableFaintStreakSearch = false;
        StringWriter writer = new StringWriter();
        SpacePixelsDetectionProfileIO.write(writer, new SpacePixelsDetectionProfile(config, 30));
        assertTrue(writer.toString().contains("\"enableFaintStreakSearch\": false"));
        assertFalse(SpacePixelsDetectionProfileIO.load(new StringReader(writer.toString())).getDetectionConfig().enableFaintStreakSearch);
    }

    /** The shipped default profile switches the faint-streak search on explicitly. */
    @Test
    public void defaultProfileSwitchesTheFaintStreakSearchOn() throws Exception {
        String json = Files.readString(new File("src/dist/config/default_detection_profile.json").toPath(), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"enableFaintStreakSearch\": true"));
        assertTrue(SpacePixelsDetectionProfileIO.load(new StringReader(json)).getDetectionConfig().enableFaintStreakSearch);
    }

    /**
     * The shipped profile is the defaults written out: every engine field at its {@code new DetectionConfig()} value and
     * the application fields at theirs, so the app, the engine and the command-line example start from the same settings.
     */
    @Test
    public void shippedProfileIsExactlyTheDefaults() throws Exception {
        String json = Files.readString(new File("src/dist/config/default_detection_profile.json").toPath(), StandardCharsets.UTF_8);
        com.google.gson.JsonObject keys = new Gson().fromJson(json, com.google.gson.JsonObject.class);
        SpacePixelsDetectionProfile shipped = SpacePixelsDetectionProfileIO.load(new StringReader(json));
        DetectionConfig defaults = new DetectionConfig();
        for (java.lang.reflect.Field field : DetectionConfig.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertTrue("missing from the shipped profile: " + field.getName(), keys.has(field.getName()));
            Object expected = field.getName().equals("faintMoverMode") ? defaults.effectiveFaintMoverMode() : field.get(defaults);
            assertEquals("differs from the engine default: " + field.getName(), expected, field.get(shipped.getDetectionConfig()));
        }
        assertEquals(SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES, shipped.getAutoTuneMaxCandidateFrames());
        assertEquals(VariableStarReportOptions.DEFAULT, shipped.getVariableStarReportOptions());
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(json)));
    }

    /** Older profiles map their enable/trail switches into faintMoverMode on load and migration; invalid modes are refused. */
    @Test
    public void faintMoverModeMigratesFromLegacySwitchesAndValidates() throws Exception {
        var off = SpacePixelsDetectionProfileIO.load(new StringReader("{\"enableFaintMoverSearch\":false,\"enableTrailedFaintMoverSearch\":true}"));
        assertEquals(DetectionConfig.FAINT_MOVERS_OFF, off.getDetectionConfig().faintMoverMode);

        var point = SpacePixelsDetectionProfileIO.load(new StringReader("{\"enableFaintMoverSearch\":true,\"enableTrailedFaintMoverSearch\":false}"));
        assertEquals(DetectionConfig.FAINT_MOVERS_POINT, point.getDetectionConfig().faintMoverMode);

        var trailed = SpacePixelsDetectionProfileIO.load(new StringReader("{\"enableFaintMoverSearch\":true,\"enableTrailedFaintMoverSearch\":true}"));
        assertEquals(DetectionConfig.FAINT_MOVERS_TRAIL, trailed.getDetectionConfig().faintMoverMode);

        var both = SpacePixelsDetectionProfileIO.load(new StringReader("{\"faintMoverMode\":3,\"enableFaintMoverSearch\":false}"));
        assertEquals(DetectionConfig.FAINT_MOVERS_BOTH, both.getDetectionConfig().faintMoverMode);

        // A profile saved with the sentinel -1 still requests migration and writes the explicit mode.
        StringWriter sentinelOut = new StringWriter();
        SpacePixelsDetectionProfileIO.write(sentinelOut, new SpacePixelsDetectionProfile(new DetectionConfig(), 30));
        assertTrue(sentinelOut.toString().contains("\"faintMoverMode\": 1"));
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(sentinelOut.toString())));
        String withSentinel = sentinelOut.toString().replace("\"faintMoverMode\": 1", "\"faintMoverMode\": -1");
        assertTrue(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(withSentinel)));

        File profileFile = temporaryFolder.newFile("legacy_trailed.json");
        String legacyTrailed = "{\"enableFaintMoverSearch\":true,\"enableTrailedFaintMoverSearch\":true}";
        Files.writeString(profileFile.toPath(), legacyTrailed, StandardCharsets.UTF_8);
        assertTrue(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(legacyTrailed)));
        SpacePixelsDetectionProfile migratedProfile = SpacePixelsDetectionProfileIO.load(new StringReader(legacyTrailed));
        SpacePixelsDetectionProfileIO.migrate(profileFile, profileFile, migratedProfile);
        String migratedJson = Files.readString(profileFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(migratedJson.contains("\"faintMoverMode\": 2"));
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(migratedJson)));

        for (String invalid : new String[]{"{\"faintMoverMode\":4}", "{\"faintMoverMode\":-2}",
                "{\"faintMoverMode\":\"point\"}", "{\"faintMoverMode\":1.5}"}) {
            try { SpacePixelsDetectionProfileIO.load(new StringReader(invalid)); org.junit.Assert.fail("Invalid mode accepted: " + invalid); }
            catch (java.io.IOException expected) { }
        }
    }

    /**
     * The automatic faint-mover fastest motion and the star width are engine settings: a profile without them, as
     * earlier versions saved, loads with the automatic speed on and the width measured; the automatic speed keeps the key
     * it had as a SpacePixels setting, round-trips, and refuses a value that is not a boolean.
     */
    @Test
    public void faintMoverAutoMaxSpeedDefaultsRoundTripsAndValidates() throws Exception {
        var old = SpacePixelsDetectionProfileIO.load(new StringReader("{\"detectionSigmaMultiplier\":6.5}"));
        assertTrue(old.getDetectionConfig().faintMoverAutoMaxSpeed);
        assertEquals(0.0, old.getDetectionConfig().starFwhmPixels, 0.0);
        var earlier = SpacePixelsDetectionProfileIO.load(new StringReader("{\"faintMoverAutoMaxSpeed\":false}"));
        assertFalse(earlier.getDetectionConfig().faintMoverAutoMaxSpeed);

        DetectionConfig config = old.getDetectionConfig().clone();
        config.faintMoverAutoMaxSpeed = false;
        config.starFwhmPixels = 2.87;
        StringWriter out = new StringWriter();
        SpacePixelsDetectionProfileIO.write(out, new SpacePixelsDetectionProfile(config, 30, VariableStarReportOptions.DEFAULT));
        assertTrue(out.toString().contains("\"faintMoverAutoMaxSpeed\": false"));
        assertEquals(1, out.toString().split("\"faintMoverAutoMaxSpeed\"", -1).length - 1);
        var loaded = SpacePixelsDetectionProfileIO.load(new StringReader(out.toString()));
        assertFalse(loaded.getDetectionConfig().faintMoverAutoMaxSpeed);
        assertEquals(2.87, loaded.getDetectionConfig().starFwhmPixels, 0.0);
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(out.toString())));

        try {
            SpacePixelsDetectionProfileIO.load(new StringReader("{\"faintMoverAutoMaxSpeed\":\"yes\"}"));
            org.junit.Assert.fail("Invalid boolean accepted");
        } catch (java.io.IOException expected) { }
    }

    @Test
    public void writeAndLoadRoundTripPreservesAutoTuneMaxCandidateFrames() throws Exception {
        DetectionConfig config = new DetectionConfig();
        config.detectionSigmaMultiplier = 6.5d;
        config.qualityGrowSigmaMultiplier = 2.7d;
        config.qualityMaxElongationForFwhm = 1.9d;

        SpacePixelsDetectionProfile detectionProfile = new SpacePixelsDetectionProfile(config, 37);
        StringWriter writer = new StringWriter();
        SpacePixelsDetectionProfileIO.write(writer, detectionProfile);

        String json = writer.toString();
        SpacePixelsDetectionProfile loadedProfile = SpacePixelsDetectionProfileIO.load(new StringReader(json));

        assertTrue(json.contains("\"autoTuneMaxCandidateFrames\": 37"));
        assertEquals(37, loadedProfile.getAutoTuneMaxCandidateFrames());
        assertEquals(6.5d, loadedProfile.getDetectionConfig().detectionSigmaMultiplier, 0.0d);
        assertEquals(2.7d, loadedProfile.getDetectionConfig().qualityGrowSigmaMultiplier, 0.0d);
        assertEquals(1.9d, loadedProfile.getDetectionConfig().qualityMaxElongationForFwhm, 0.0d);
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(json)));
    }

    @Test
    public void loadDefaultsMissingFieldAndClampsInvalidValues() throws Exception {
        String legacyJson = new Gson().toJson(new DetectionConfig());
        SpacePixelsDetectionProfile legacyProfile = SpacePixelsDetectionProfileIO.load(new StringReader(legacyJson));
        assertEquals(SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES, legacyProfile.getAutoTuneMaxCandidateFrames());

        String invalidJson = "{\"detectionSigmaMultiplier\":5.0,\"autoTuneMaxCandidateFrames\":3}";
        SpacePixelsDetectionProfile invalidProfile = SpacePixelsDetectionProfileIO.load(new StringReader(invalidJson));
        assertEquals(SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES, invalidProfile.getAutoTuneMaxCandidateFrames());
    }

    @Test
    public void normalizeAutoTuneMaxCandidateFramesAllowsFourFrameRuns() {
        assertEquals(4, SpacePixelsDetectionProfile.normalizeAutoTuneMaxCandidateFrames(4));
        assertEquals(4, SpacePixelsDetectionProfile.normalizeAutoTuneMaxCandidateFrames(3));
    }

    @Test
    public void loadMigratesLegacyQualityFields() throws Exception {
        String legacyJson = "{\"growSigmaMultiplier\":2.4,\"maxElongationForFwhm\":1.8}";

        SpacePixelsDetectionProfile loadedProfile = SpacePixelsDetectionProfileIO.load(new StringReader(legacyJson));

        assertEquals(2.4d, loadedProfile.getDetectionConfig().qualityGrowSigmaMultiplier, 0.0d);
        assertEquals(1.8d, loadedProfile.getDetectionConfig().qualityMaxElongationForFwhm, 0.0d);
    }

    @Test
    public void currentQualityValueWinsWhenLegacyAliasIsAlsoPresent() throws Exception {
        String json = "{\"qualityMaxElongationForFwhm\":2.1,\"maxElongationForFwhm\":1.8}";

        DetectionConfig loaded = SpacePixelsDetectionProfileIO.load(new StringReader(json)).getDetectionConfig();

        assertEquals(2.1d, loaded.qualityMaxElongationForFwhm, 0.0d);
    }

    @Test
    public void migratingOldProfileKeepsKnownValuesAndBacksUpOriginal() throws Exception {
        String oldJson = "{\"detectionSigmaMultiplier\":6.5,\"slowMoverStackMiddleFraction\":0.6}";
        File profileFile = temporaryFolder.newFile(SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
        Files.writeString(profileFile.toPath(), oldJson, StandardCharsets.UTF_8);

        assertTrue(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(oldJson)));
        SpacePixelsDetectionProfile profile = SpacePixelsDetectionProfileIO.load(new StringReader(oldJson));
        File backup = SpacePixelsDetectionProfileIO.migrate(profileFile, profileFile, profile);

        assertEquals(oldJson, Files.readString(backup.toPath(), StandardCharsets.UTF_8));
        String migratedJson = Files.readString(profileFile.toPath(), StandardCharsets.UTF_8);
        assertFalse(migratedJson.contains("slowMoverStackMiddleFraction"));
        assertTrue(migratedJson.contains("\"slowMoverMinAxisRatio\""));
        assertEquals(6.5d, SpacePixelsDetectionProfileIO.load(new StringReader(migratedJson)).getDetectionConfig().detectionSigmaMultiplier, 0.0d);
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(migratedJson)));
    }

    @Test
    public void migratingLegacyFilenameLeavesOriginalAndCreatesCurrentProfile() throws Exception {
        String oldJson = "{\"detectionSigmaMultiplier\":6.5}";
        File legacyFile = temporaryFolder.newFile(SpacePixelsDetectionProfileIO.LEGACY_FILENAME);
        File currentFile = new File(temporaryFolder.getRoot(), SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
        Files.writeString(legacyFile.toPath(), oldJson, StandardCharsets.UTF_8);

        SpacePixelsDetectionProfile profile = SpacePixelsDetectionProfileIO.load(new StringReader(oldJson));
        File backup = SpacePixelsDetectionProfileIO.migrate(legacyFile, currentFile, profile);

        assertEquals(legacyFile, backup);
        assertEquals(oldJson, Files.readString(legacyFile.toPath(), StandardCharsets.UTF_8));
        assertFalse(SpacePixelsDetectionProfileIO.needsMigration(new StringReader(Files.readString(currentFile.toPath(), StandardCharsets.UTF_8))));
    }

    @Test
    public void legacySlowMoverProfileUsesNewDefaultsAndRoundTripsThem() throws Exception {
        String legacyJson = "{\"slowMoverStackMiddleFraction\":0.6,\"slowMoverBaselineMadMultiplier\":5.0,"
                + "\"enableSlowMoverResidualFootprintFiltering\":false,\"slowMoverResidualFootprintMinFluxFraction\":0.2}";
        DetectionConfig defaults = new DetectionConfig();
        DetectionConfig loaded = SpacePixelsDetectionProfileIO.load(new StringReader(legacyJson)).getDetectionConfig();

        assertEquals(defaults.slowMoverMinAxisRatio, loaded.slowMoverMinAxisRatio, 0.0d);
        assertEquals(defaults.slowMoverMaxAxisRatio, loaded.slowMoverMaxAxisRatio, 0.0d);
        assertEquals(defaults.slowMoverMinFillFactor, loaded.slowMoverMinFillFactor, 0.0d);
        assertEquals(defaults.slowMoverMinFrameSupport, loaded.slowMoverMinFrameSupport, 0.0d);
        assertEquals(defaults.slowMoverMaxStationaryLikelihood, loaded.slowMoverMaxStationaryLikelihood, 0.0d);

        StringWriter writer = new StringWriter();
        SpacePixelsDetectionProfileIO.write(writer, loaded, 20);
        DetectionConfig roundTripped = SpacePixelsDetectionProfileIO.load(new StringReader(writer.toString())).getDetectionConfig();
        assertEquals(defaults.slowMoverMinAxisRatio, roundTripped.slowMoverMinAxisRatio, 0.0d);
        assertEquals(defaults.slowMoverMaxAxisRatio, roundTripped.slowMoverMaxAxisRatio, 0.0d);
        assertEquals(defaults.slowMoverMinFillFactor, roundTripped.slowMoverMinFillFactor, 0.0d);
        assertEquals(defaults.slowMoverMinFrameSupport, roundTripped.slowMoverMinFrameSupport, 0.0d);
        assertEquals(defaults.slowMoverMaxStationaryLikelihood, roundTripped.slowMoverMaxStationaryLikelihood, 0.0d);
    }

    @Test
    public void slowMoverFrameEvidenceThresholdsRoundTrip() throws Exception {
        DetectionConfig config = new DetectionConfig();
        config.slowMoverMinFrameSupport = 23.5d;
        config.slowMoverMaxStationaryLikelihood = 68.0d;

        StringWriter writer = new StringWriter();
        SpacePixelsDetectionProfileIO.write(writer, config, 20);
        DetectionConfig loaded = SpacePixelsDetectionProfileIO.load(new StringReader(writer.toString())).getDetectionConfig();

        assertEquals(23.5d, loaded.slowMoverMinFrameSupport, 0.0d);
        assertEquals(68.0d, loaded.slowMoverMaxStationaryLikelihood, 0.0d);
    }
}
