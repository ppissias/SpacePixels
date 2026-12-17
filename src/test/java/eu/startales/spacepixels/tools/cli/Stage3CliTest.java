package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.skycatalog.SkyField;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for Stage 3 CLI commands ({@code profile}, {@code quality}, {@code tune}, {@code sky}, {@code sources})
 * and CLI-to-GUI multi-night report linking ({@code object --link-reports}). Every test isolates {@code user.home}.
 */
public class Stage3CliTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private record Run(int exitCode, JsonObject json, String log) { }

    private Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        int code = SpacePixelsCli.execute(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), unused -> null);
        String text = out.toString(StandardCharsets.UTF_8).trim();
        JsonObject json = text.startsWith("{") ? JsonParser.parseString(text).getAsJsonObject() : null;
        return new Run(code, json, err.toString(StandardCharsets.UTF_8));
    }

    /** {@code profile} reads defaults, looks up by field ID or GUI title, validates updates and reports advisories. */
    @Test public void profileInspectsValidatesAndUpdatesSettings() throws Exception {
        Path home = temporary.newFolder("prof_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            File file = temporary.newFile("custom_profile.json");
            assertTrue(file.delete());

            Run defaults = run("profile", "defaults", "--out", file.getPath());
            assertEquals(defaults.log + defaults.json, 0, defaults.exitCode);
            assertTrue(file.isFile());
            int visibleCount = defaults.json.getAsJsonArray("settings").size();
            assertTrue(visibleCount > 10);

            Run all = run("profile", "get", "--file", file.getPath(), "--all");
            assertEquals(0, all.exitCode);
            assertTrue("hidden fields included with --all", all.json.getAsJsonArray("settings").size() > visibleCount);

            Run byTitle = run("profile", "get", "Detection Sigma", "--file", file.getPath());
            assertEquals(0, byTitle.exitCode);
            assertEquals(1, byTitle.json.getAsJsonArray("settings").size());
            assertEquals("detectionSigmaMultiplier", byTitle.json.getAsJsonArray("settings").get(0).getAsJsonObject().get("id").getAsString());

            // Set multiple settings (including an advisory violation: growSigmaMultiplier > detectionSigmaMultiplier)
            File out = new File(temporary.getRoot(), "updated_profile.json");
            Run set = run("profile", "set", "detectionSigmaMultiplier=3.0", "growSigmaMultiplier=4.5",
                    "autoTuneMaxCandidateFrames=12", "--file", file.getPath(), "--out", out.getPath());
            assertEquals(set.log + set.json, 0, set.exitCode);
            assertTrue(out.isFile());
            assertEquals(3, set.json.getAsJsonArray("changed").size());
            assertTrue("advisory reported when grow > detection", set.json.getAsJsonArray("issues").size() >= 1);

            try (var reader = Files.newBufferedReader(out.toPath(), StandardCharsets.UTF_8)) {
                var loaded = SpacePixelsDetectionProfileIO.load(reader);
                assertEquals(3.0, loaded.getDetectionConfig().detectionSigmaMultiplier, 1e-9);
                assertEquals(4.5, loaded.getDetectionConfig().growSigmaMultiplier, 1e-9);
                assertEquals(12, loaded.getAutoTuneMaxCandidateFrames());
            }

            // Space-separated single assignment works and rejects unknown/invalid values.
            Run spaceSet = run("profile", "set", "minDetectionPixels", "6", "--file", out.getPath());
            assertEquals(0, spaceSet.exitCode);
            assertEquals(CliException.INVALID_INPUT, run("profile", "set", "noSuchSetting", "1", "--file", out.getPath()).exitCode);
            assertEquals(CliException.INVALID_INPUT, run("profile", "set", "detectionSigmaMultiplier", "NaN", "--file", out.getPath()).exitCode);
            assertEquals(CliException.INVALID_INPUT, run("profile", "set", "faintMoverMode", "9", "--file", out.getPath()).exitCode);
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    /** {@code quality} checks a direct folder and a workspace session, honouring excluded frames and excluded areas. */
    @Test public void qualityEvaluatesFolderAndWorkspaceWithExclusions() throws Exception {
        Path home = temporary.newFolder("qc_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("qc_root").toPath();
            Path seq = SyntheticDatasetFactory.createMono16FitsSequence(root, "session1", 6);
            FitsFileInformation[] files;
            try (FitsImportService imp = new FitsImportService(seq.toFile(), null)) { files = imp.readFiles(); }
            ExcludedAreas.save(seq.toFile(), new ExcludedAreas(files[0].getSizeWidth(), files[0].getSizeHeight(),
                    List.of(new ExcludedArea(0, 0, 10, 10))));
            FrameExclusions.save(seq.toFile(), FrameExclusions.none().with(List.of(files[1].getFileName()), true));

            Run direct = run("quality", "--folder", seq.toString());
            assertEquals(direct.log + direct.json, 0, direct.exitCode);
            assertEquals("checked", direct.json.get("status").getAsString());
            assertEquals(6, direct.json.get("framesTotal").getAsInt());
            assertEquals(1, direct.json.get("excludedAreas").getAsInt());
            JsonArray frames = direct.json.getAsJsonArray("frames");
            assertEquals(6, frames.size());
            assertTrue("excluded frame is marked excluded and rejected",
                    frames.get(1).getAsJsonObject().get("excluded").getAsBoolean()
                            && frames.get(1).getAsJsonObject().get("rejected").getAsBoolean());
            assertTrue(direct.json.has("thresholds"));
            assertTrue(direct.json.has("registrationCheck"));

            // Workspace mode
            Path profile = SyntheticDatasetFactory.writeDetectionProfile(root, "profile.json",
                    SyntheticDatasetFactory.createSyntheticDetectionConfig());
            assertEquals(0, run("init", root.toString(), "--site", "W84", "--profile", profile.toString()).exitCode);
            Run ws = run("quality", "session1", "--workspace", root.toString());
            assertEquals(ws.log + ws.json, 0, ws.exitCode);
            assertEquals(1, ws.json.getAsJsonArray("sessions").size());
            assertEquals("checked", ws.json.getAsJsonArray("sessions").get(0).getAsJsonObject().get("status").getAsString());

            // Mixing --folder with --workspace is refused
            assertEquals(CliException.INVALID_INPUT, run("quality", "--folder", seq.toString(), "--workspace", root.toString()).exitCode);
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    /** {@code tune} validates inputs and writes a readable profile JSON when calibration succeeds. */
    @Test public void tuneValidatesAndRunsOnFolder() throws Exception {
        Path home = temporary.newFolder("tune_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("tune_root").toPath();
            Path small = SyntheticDatasetFactory.createMono16FitsSequence(root, "three", 3);
            Run tooFew = run("tune", "--folder", small.toString());
            assertEquals(CliException.INVALID_INPUT, tooFew.exitCode);

            assertEquals(CliException.INVALID_INPUT, run("tune", "--folder", small.toString(), "--level", "ultra").exitCode);

            Path seq = SyntheticDatasetFactory.createMono16FitsSequence(root, "six", 6);
            File outProfile = root.resolve("tuned.json").toFile();
            Run tuned = run("tune", "--folder", seq.toString(), "--level", "high", "--out", outProfile.getPath());
            // Synthetic 96x96 frames may succeed or return a clean calibration failure if too small for crops; either way JSON is structured.
            assertNotNull(tuned.json);
            assertEquals("high", tuned.json.get("level").getAsString());
            if (tuned.exitCode == 0) {
                assertEquals("tuned", tuned.json.get("status").getAsString());
                assertTrue(outProfile.isFile());
                assertTrue(tuned.json.has("settings"));
                assertTrue(tuned.json.has("profiles"));
            } else {
                assertTrue(tuned.json.has("problem"));
            }
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    /** {@code sky} converts pixel/sky coordinates and queries saved Gaia, VSX, SIMBAD, solar-system and mask sidecars. */
    @Test public void skyConvertsCoordinatesAndQueriesSidecars() throws Exception {
        Path home = temporary.newFolder("sky_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("sky_root").toPath();
            Path seq = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root, "solved", 5, 180.0, 10.0);
            FitsFileInformation[] files;
            try (FitsImportService imp = new FitsImportService(seq.toFile(), null)) { files = imp.readFiles(); }
            FitsFileInformation mid = files[files.length / 2];
            var wcs = WcsSolutionResolver.resolveUncorrected(mid, files).getTransformer();
            var centerSky = wcs.pixelToSky(48.0, 48.0);
            long midMillis = mid.getObservationTimestamp() + Math.max(0L, mid.getExposureDurationMillis()) / 2L;

            // Populate saved sky_catalogue.json with a Gaia star, a VSX variable and an extended DSO at centre.
            SkyCatalogue cat = new SkyCatalogue();
            cat.setGaiaRelease(GaiaRelease.DR3, 2016.0);
            cat.field = SkyField.of(wcs, mid.getSizeWidth(), mid.getSizeHeight());
            SkyCatalogue.Star star = new SkyCatalogue.Star();
            star.sourceId = "123456789012345";
            star.ra = centerSky.getRaDegrees();
            star.dec = centerSky.getDecDegrees();
            star.g = 14.2;
            star.bpRp = 0.85;
            cat.stars.add(star);
            SkyCatalogue.VariableStar var = new SkyCatalogue.VariableStar();
            var.name = "V0123 Vir";
            var.type = "EA";
            var.ra = centerSky.getRaDegrees();
            var.dec = centerSky.getDecDegrees();
            var.max = 14.0;
            var.min = 14.8;
            var.band = "V";
            cat.variables.add(var);
            SkyCatalogue.DeepSkyObject dso = new SkyCatalogue.DeepSkyObject();
            dso.name = "NGC 9999";
            dso.type = "G";
            dso.ra = centerSky.getRaDegrees() + 0.005;
            dso.dec = centerSky.getDecDegrees();
            dso.majorArcmin = 2.0; // radius 60" covers query point ~18" away
            cat.deepSky.add(dso);
            SkyCatalogueStore.save(seq.toFile(), cat);

            // Populate solar_system.json with a body right at the centre around mid-exposure.
            SolarSystemObjects sso = new SolarSystemObjects();
            sso.source = "test";
            sso.field = cat.field;
            sso.magnitudeLimit = 20.0;
            sso.startMillis = midMillis - 60_000L;
            sso.endMillis = midMillis + 60_000L;
            SolarSystemObjects.Body body = new SolarSystemObjects.Body();
            body.name = "99999 TestBody";
            SolarSystemObjects.Sample s1 = new SolarSystemObjects.Sample();
            s1.timeMillis = midMillis - 60_000L; s1.ra = centerSky.getRaDegrees(); s1.dec = centerSky.getDecDegrees(); s1.magnitude = 17.5;
            SolarSystemObjects.Sample s2 = new SolarSystemObjects.Sample();
            s2.timeMillis = midMillis + 60_000L; s2.ra = centerSky.getRaDegrees(); s2.dec = centerSky.getDecDegrees(); s2.magnitude = 17.5;
            body.samples.add(s1);
            body.samples.add(s2);
            sso.bodies.add(body);
            SolarSystemStore.save(seq.toFile(), sso);

            // Excluded area covering (48, 48).
            ExcludedAreas.save(seq.toFile(), new ExcludedAreas(mid.getSizeWidth(), mid.getSizeHeight(),
                    List.of(new ExcludedArea(40, 40, 20, 20))));

            String skyArg = centerSky.getRaDegrees() + "," + centerSky.getDecDegrees();
            Run res = run("sky", "--folder", seq.toString(), "--at", "48,48", "--sky", skyArg, "--radius", "10");
            assertEquals(res.log + res.json, 0, res.exitCode);
            assertTrue(res.json.getAsJsonObject("wcs").get("available").getAsBoolean());
            JsonArray queries = res.json.getAsJsonArray("queries");
            assertEquals(2, queries.size());

            JsonObject qPixel = queries.get(0).getAsJsonObject();
            assertEquals("pixel", qPixel.get("input").getAsString());
            assertTrue(qPixel.get("insideFrame").getAsBoolean());
            assertTrue(qPixel.getAsJsonObject("excludedArea").get("inside").getAsBoolean());
            assertEquals(1, qPixel.getAsJsonArray("stars").size());
            assertEquals("Gaia DR3 123456789012345", qPixel.getAsJsonArray("stars").get(0).getAsJsonObject().get("designation").getAsString());
            assertEquals(1, qPixel.getAsJsonArray("variables").size());
            assertEquals(1, qPixel.getAsJsonArray("deepSky").size());
            assertTrue(qPixel.getAsJsonArray("deepSky").get(0).getAsJsonObject().get("insideExtent").getAsBoolean());
            assertEquals(1, qPixel.getAsJsonArray("solarSystem").size());
            assertEquals("99999 TestBody", qPixel.getAsJsonArray("solarSystem").get(0).getAsJsonObject().get("name").getAsString());

            JsonObject qSky = queries.get(1).getAsJsonObject();
            assertEquals("sky", qSky.get("input").getAsString());
            assertEquals(48.0, qSky.get("x").getAsDouble(), 0.05);
            assertEquals(48.0, qSky.get("y").getAsDouble(), 0.05);

            // Unsolved sequence: --at still checks excluded areas/edge, while --sky fails with NEEDS_OPTION.
            Path unsolved = SyntheticDatasetFactory.createMono16FitsSequence(root, "unsolved", 4);
            Run atUnsolved = run("sky", "--folder", unsolved.toString(), "--at", "10,10");
            assertEquals(0, atUnsolved.exitCode);
            assertFalse(atUnsolved.json.getAsJsonObject("wcs").get("available").getAsBoolean());
            assertEquals(CliException.NEEDS_OPTION, run("sky", "--folder", unsolved.toString(), "--sky", "180,10").exitCode);
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    /** {@code sources} extracts frame and median-stack sources with region filtering, limit and Gaia matching. */
    @Test public void sourcesExtractsFrameAndStackWithRegionAndGaiaMatch() throws Exception {
        Path home = temporary.newFolder("src_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("src_root").toPath();
            Path seq = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root, "solved", 5, 56.0, 24.0);
            Path profile = SyntheticDatasetFactory.writeDetectionProfile(root, "profile.json",
                    SyntheticDatasetFactory.createSyntheticDetectionConfig());

            Run frameRun = run("sources", "--folder", seq.toString(), "--frame", "1", "--profile", profile.toString());
            assertEquals(frameRun.log + frameRun.json, 0, frameRun.exitCode);
            assertEquals("frame", frameRun.json.get("mode").getAsString());
            int total = frameRun.json.get("totalExtracted").getAsInt();
            assertTrue("expected synthetic stars to be extracted", total >= 3);
            JsonObject first = frameRun.json.getAsJsonArray("sources").get(0).getAsJsonObject();
            double sx = first.get("x").getAsDouble(), sy = first.get("y").getAsDouble();
            double sra = first.get("raDegrees").getAsDouble(), sdec = first.get("decDegrees").getAsDouble();

            // Save a Gaia catalogue star right on the brightest extracted source and verify gaiaMatch + --around filtering.
            FitsFileInformation[] files;
            try (FitsImportService imp = new FitsImportService(seq.toFile(), null)) { files = imp.readFiles(); }
            var wcs = WcsSolutionResolver.resolveUncorrected(files[0], files).getTransformer();
            SkyCatalogue cat = new SkyCatalogue();
            cat.setGaiaRelease(GaiaRelease.DR3, 2016.0);
            cat.field = SkyField.of(wcs, files[0].getSizeWidth(), files[0].getSizeHeight());
            SkyCatalogue.Star star = new SkyCatalogue.Star();
            star.sourceId = "7777777";
            star.ra = sra;
            star.dec = sdec;
            star.g = 12.5;
            cat.stars.add(star);
            SkyCatalogueStore.save(seq.toFile(), cat);

            Run around = run("sources", "--folder", seq.toString(), "--frame", "1", "--profile", profile.toString(),
                    "--around", sx + "," + sy, "--radius", "6", "--limit", "5");
            assertEquals(around.log + around.json, 0, around.exitCode);
            assertTrue(around.json.get("returned").getAsInt() >= 1);
            JsonObject hit = around.json.getAsJsonArray("sources").get(0).getAsJsonObject();
            assertTrue(hit.get("distancePixels").getAsDouble() < 1.0);
            assertEquals("Gaia DR3 7777777", hit.getAsJsonObject("gaiaMatch").get("designation").getAsString());

            // --limit caps results
            Run limited = run("sources", "--folder", seq.toString(), "--frame", "1", "--profile", profile.toString(), "--limit", "1");
            assertEquals(0, limited.exitCode);
            assertEquals(1, limited.json.get("returned").getAsInt());

            // --stack extracts master stars
            Run stackRun = run("sources", "--folder", seq.toString(), "--stack", "--profile", profile.toString());
            assertEquals(stackRun.log + stackRun.json, 0, stackRun.exitCode);
            assertEquals("stack", stackRun.json.get("mode").getAsString());
            assertTrue(stackRun.json.get("keptFrames").getAsInt() >= 3);
            assertTrue(stackRun.json.get("totalExtracted").getAsInt() >= 1);

            // Invalid combinations rejected
            assertEquals(CliException.INVALID_INPUT, run("sources", "--folder", seq.toString(), "--frame", "1", "--stack").exitCode);
            assertEquals(CliException.INVALID_INPUT, run("sources", "--folder", seq.toString(), "--radius", "20").exitCode);
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    /** {@code object --link-reports} writes symmetric {@code linked_nights.json} entries across detection reports. */
    @Test public void objectLinkReportsWritesSymmetricNightLinks() throws Exception {
        Path home = temporary.newFolder("link_home").toPath();
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            Path root = temporary.newFolder("link_ws").toPath();
            Path night1 = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root, "night1", 4, 180.0, 10.0);
            Path night2 = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root, "night2", 4, 180.1, 10.0);
            File report1 = writeMinimalReport(night1.toFile(), "detections_20261201_010000", "T1", 1_700_000_000_000L);
            File report2 = writeMinimalReport(night2.toFile(), "detections_20261202_010000", "T3", 1_700_086_400_000L);

            assertEquals(0, run("init", root.toString(), "--site", "W84").exitCode);

            String key1 = "night1/" + report1.getName() + "#T1";
            String key2 = "night2/" + report2.getName() + "#T3";
            Run linked = run("object", "Cand1", key1, key2, "--link-reports", "--workspace", root.toString());
            assertEquals(linked.log + linked.json, 0, linked.exitCode);
            assertEquals(1, linked.json.getAsJsonArray("linkedReports").size());

            assertTrue(new File(report1, NightLinks.FILE_NAME).isFile());
            assertTrue(new File(report2, NightLinks.FILE_NAME).isFile());

            NightLinks.Linked from1 = NightLinks.linked(report1, "T1");
            assertEquals(1, from1.nights().size());
            assertEquals("T3", from1.nights().getFirst().objectId());
            assertEquals(report2.toPath().normalize(), from1.nights().getFirst().folder().toPath().normalize());

            NightLinks.Linked from2 = NightLinks.linked(report2, "T3");
            assertEquals(1, from2.nights().size());
            assertEquals("T1", from2.nights().getFirst().objectId());

            // Idempotent re-run does not duplicate entries in linked_nights.json
            Run again = run("object", "Cand1", "--link-reports", "--workspace", root.toString());
            assertEquals(0, again.exitCode);
            assertEquals(1, NightLinks.load(report1).size());
            assertEquals(1, NightLinks.load(report2).size());

            // Single-detection object records a helpful note instead of failing
            Run single = run("object", "Solo", key1, "--link-reports", "--workspace", root.toString());
            assertEquals(0, single.exitCode);
            assertEquals(0, single.json.getAsJsonArray("linkedReports").size());
            assertTrue(single.json.getAsJsonArray("linkNotes").size() >= 1);
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    private static File writeMinimalReport(File sessionDir, String reportName, String objectId, long startMillis) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService imp = new FitsImportService(sessionDir, null)) { files = imp.readFiles(); }
        File reportDir = new File(sessionDir, reportName);
        assertTrue(reportDir.mkdirs());
        StringBuilder framesJson = new StringBuilder();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) framesJson.append(',');
            framesJson.append("{\"fileName\":\"").append(files[i].getFileName())
                    .append("\",\"width\":").append(files[i].getSizeWidth())
                    .append(",\"height\":").append(files[i].getSizeHeight())
                    .append(",\"startUtcMillis\":").append(startMillis + i * 60_000L)
                    .append(",\"exposureMillis\":30000}");
        }
        String json = "{"
                + "\"schemaVersion\":1,"
                + "\"inputFrames\":[" + framesJson + "],"
                + "\"findings\":[{"
                + "  \"id\":\"" + objectId + "\","
                + "  \"category\":\"Moving target track\","
                + "  \"positions\":["
                + "    {\"frame\":1,\"x\":20.0,\"y\":20.0,\"fwhm\":3.0,\"snr\":12.0},"
                + "    {\"frame\":2,\"x\":25.0,\"y\":22.0,\"fwhm\":3.0,\"snr\":12.0},"
                + "    {\"frame\":3,\"x\":30.0,\"y\":24.0,\"fwhm\":3.0,\"snr\":12.0}"
                + "  ]"
                + "}]"
                + "}";
        Files.writeString(new File(reportDir, "report-data.json").toPath(), json, StandardCharsets.UTF_8);
        return reportDir;
    }
}
