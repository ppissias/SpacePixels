package eu.startales.spacepixels.config;

import org.junit.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Verifies round-trip persistence for the application-level SpacePixels config.
 */
public class SpacePixelsAppConfigIOTest {

    /** Elevation survives persistence and all admitted-options copies; old callers keep their 0 m fallback. */
    @Test public void altitudeIsSavedAndCapturedIndependently() throws Exception {
        AppConfig config = new AppConfig();
        config.siteAltitude = "1234.5";
        StringWriter writer = new StringWriter();
        SpacePixelsAppConfigIO.write(writer, config.copy());
        assertEquals("1234.5", SpacePixelsAppConfigIO.load(new StringReader(writer.toString())).siteAltitude);
        assertEquals("", SpacePixelsAppConfigIO.load(new StringReader("{}" )).siteAltitude);
        var options = DetectionRunOptions.capture(config, 20);
        config.siteAltitude = "2000";
        assertEquals("1234.5", options.withAutoTuneMaxCandidateFrames(30)
                .withVisualization(VisualizationSettings.defaults()).applicationConfig().siteAltitude);
        assertEquals("", new DetectionRunOptions("", "", "", VisualizationSettings.defaults(), 20).siteAltitude());
    }

    /** Preparation executable selections survive both the queued snapshot copy and JSON persistence. */
    @Test public void preparationPathsRoundTripAndOldFilesKeepThemUnset() throws Exception {
        AppConfig config = new AppConfig();
        config.sirilExecutablePath = "tools/siril-cli";
        StringWriter writer = new StringWriter();
        SpacePixelsAppConfigIO.write(writer, config.copy());
        AppConfig loaded = SpacePixelsAppConfigIO.load(new StringReader(writer.toString()));
        assertEquals(config.sirilExecutablePath, loaded.sirilExecutablePath);
        AppConfig old = SpacePixelsAppConfigIO.load(new StringReader("{}"));
        assertEquals("", old.sirilExecutablePath);
    }

    @Test
    public void writeAndLoadRoundTripPreservesAppConfigValues() throws Exception {
        AppConfig appConfig = new AppConfig();
        appConfig.astapExecutablePath = "C:\\tools\\astap.exe";
        appConfig.observatoryCode = "XYZ";
        appConfig.imageRA = "12:34:56";
        appConfig.imageDEC = "+12:34:56";
        appConfig.siteLat = "37.9838";
        appConfig.siteLong = "23.7275";
        appConfig.pixelSize = "3.76";
        appConfig.focalLength = "800";

        StringWriter writer = new StringWriter();
        SpacePixelsAppConfigIO.write(writer, appConfig);

        AppConfig loadedConfig = SpacePixelsAppConfigIO.load(new StringReader(writer.toString()));

        assertEquals(appConfig.astapExecutablePath, loadedConfig.astapExecutablePath);
        assertEquals(appConfig.observatoryCode, loadedConfig.observatoryCode);
        assertEquals(appConfig.imageRA, loadedConfig.imageRA);
        assertEquals(appConfig.imageDEC, loadedConfig.imageDEC);
        assertEquals(appConfig.siteLat, loadedConfig.siteLat);
        assertEquals(appConfig.siteLong, loadedConfig.siteLong);
        assertEquals(appConfig.pixelSize, loadedConfig.pixelSize);
        assertEquals(appConfig.focalLength, loadedConfig.focalLength);
    }

    @Test
    public void theAstrometryNetAccountRoundTrips() throws Exception {
        AppConfig appConfig = new AppConfig();
        appConfig.astrometryNetUseOwnKey = true;
        appConfig.astrometryNetApiKey = "abcdefghijklmnop";

        StringWriter writer = new StringWriter();
        SpacePixelsAppConfigIO.write(writer, appConfig);
        AppConfig loadedConfig = SpacePixelsAppConfigIO.load(new StringReader(writer.toString()));

        assertTrue(loadedConfig.astrometryNetUseOwnKey);
        assertEquals("abcdefghijklmnop", loadedConfig.astrometryNetApiKey);
    }

    @Test
    public void aCopyKeepsTheAstrometryNetAccount() {
        // ApplicationSettings saves a copy, so a field missing from copy() would be saved as its default.
        AppConfig appConfig = new AppConfig();
        appConfig.astrometryNetUseOwnKey = true;
        appConfig.astrometryNetApiKey = "abcdefghijklmnop";

        AppConfig copy = appConfig.copy();

        assertTrue(copy.astrometryNetUseOwnKey);
        assertEquals("abcdefghijklmnop", copy.astrometryNetApiKey);
    }

    /** The MPC submission details survive the copy that every save writes. */
    @Test
    public void aCopyKeepsTheMpcDetails() {
        AppConfig config = new AppConfig();
        config.mpcSubmitter = "P. Smith"; config.mpcObservers = "A. One, B. Two"; config.mpcMeasurers = "P. Smith";
        config.mpcTelescopeDesign = "Reflector"; config.mpcAperture = "0.35"; config.mpcDetector = "CMOS";
        config.mpcMode = "CMO"; config.mpcComment = "Remote telescope"; config.findOrbExecutable = "C:/FindOrb/fo64.exe";
        AppConfig copy = config.copy();
        assertEquals(List.of("P. Smith", "A. One, B. Two", "P. Smith", "Reflector", "0.35", "CMOS", "CMO", "Remote telescope"),
                List.of(copy.mpcSubmitter, copy.mpcObservers, copy.mpcMeasurers, copy.mpcTelescopeDesign, copy.mpcAperture,
                        copy.mpcDetector, copy.mpcMode, copy.mpcComment));
        assertEquals("C:/FindOrb/fo64.exe", copy.findOrbExecutable);
    }

    @Test
    public void aFileFromBeforeTheAccountSettingSolvesAnonymously() throws Exception {
        AppConfig loadedConfig = SpacePixelsAppConfigIO.load(new StringReader(
                "{\"astapExecutablePath\": \"C:\\\\tools\\\\astap.exe\", \"observatoryCode\": \"\", \"skyCatalogueStarMagnitude\": 15.0}"));

        assertFalse(loadedConfig.astrometryNetUseOwnKey);
        assertEquals("", loadedConfig.astrometryNetApiKey);
        assertEquals("", loadedConfig.astrometryNetApiKeyInUse());
    }

    @Test
    public void theAsteroidDepthDefaultsForOlderFilesAndStaysInRange() throws Exception {
        AppConfig older = SpacePixelsAppConfigIO.load(new StringReader("{\"skyCatalogueStarMagnitude\": 15.0}"));
        assertEquals(AppConfig.DEFAULT_SOLAR_SYSTEM_MAGNITUDE, older.solarSystemMagnitude(), 0);
        AppConfig config = new AppConfig();
        config.solarSystemMagnitude = 30;
        assertEquals(AppConfig.MAX_SOLAR_SYSTEM_MAGNITUDE, config.solarSystemMagnitude(), 0);
        config.solarSystemMagnitude = 2;
        assertEquals(AppConfig.MIN_SOLAR_SYSTEM_MAGNITUDE, config.solarSystemMagnitude(), 0);
        config.solarSystemMagnitude = 17.5;
        assertEquals(17.5, config.copy().solarSystemMagnitude(), 0);
    }

    @Test
    public void onlyAChosenNonBlankKeyIsUsed() {
        AppConfig appConfig = new AppConfig();
        appConfig.astrometryNetApiKey = "abcdefghijklmnop";
        assertEquals("a stored key is kept but not used while Anonymous is chosen", "", appConfig.astrometryNetApiKeyInUse());

        appConfig.astrometryNetUseOwnKey = true;
        assertEquals("abcdefghijklmnop", appConfig.astrometryNetApiKeyInUse());

        appConfig.astrometryNetApiKey = "  abcdefghijklmnop \t";
        assertEquals("abcdefghijklmnop", appConfig.astrometryNetApiKeyInUse());

        appConfig.astrometryNetApiKey = "   ";
        assertEquals("a blank key logs in anonymously", "", appConfig.astrometryNetApiKeyInUse());

        appConfig.astrometryNetApiKey = null;
        assertEquals("", appConfig.astrometryNetApiKeyInUse());
    }

    /** ESA Gaia credentials round-trip through JSON, survive copy(), and require both fields to activate. */
    @Test
    public void esaGaiaCredentialsRoundTripAndCopy() throws Exception {
        AppConfig config = new AppConfig();
        assertFalse(config.hasEsaGaiaCredentials());
        config.esaGaiaUsername = "  gaiauser  ";
        assertFalse("password is also required", config.hasEsaGaiaCredentials());
        config.esaGaiaPassword = "secret";
        assertTrue(config.hasEsaGaiaCredentials());
        assertEquals("gaiauser", config.esaGaiaUsername());
        assertEquals("secret", config.esaGaiaPassword());

        AppConfig copy = config.copy();
        assertEquals("gaiauser", copy.esaGaiaUsername());
        assertEquals("secret", copy.esaGaiaPassword());

        StringWriter writer = new StringWriter();
        SpacePixelsAppConfigIO.write(writer, config);
        AppConfig loaded = SpacePixelsAppConfigIO.load(new StringReader(writer.toString()));
        assertEquals("gaiauser", loaded.esaGaiaUsername());
        assertEquals("secret", loaded.esaGaiaPassword());
        assertTrue(loaded.hasEsaGaiaCredentials());
    }
}
