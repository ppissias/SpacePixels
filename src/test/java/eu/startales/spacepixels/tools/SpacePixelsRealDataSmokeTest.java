package eu.startales.spacepixels.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.InputPreparationMode;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.transients.FixedCameraStore;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientRunResult;
import eu.startales.spacepixels.transients.TransientsService;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import io.github.ppissias.jtransient.photometry.PhotometricReadiness;
import io.github.ppissias.jtransient.photometry.VariabilityTier;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import nom.tam.fits.ImageHDU;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/**
 * Release smoke for Tier 1 of the local reference inventory, on scratch copies.
 * Outcomes use the distributed detection profile. Photometry is enabled for the globular cluster and the cropped
 * variable-star check. Meteor Watch runs on a cloudy night from a camera that stood still, against labels made by eye.
 * The two golden references are outside this task. The sessions are loaded by their folder names in the inventory.
 */
public class SpacePixelsRealDataSmokeTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** The short asteroid sequence exercises tracking and complete report export. */
    @Test public void asteroidTrackingAndReport() throws Exception {
        var result = checkDataset("Apophis", 15, 15, false, false);
        assertMovingTarget(result, 14, 619.71, 400.35, 604.34, 368.48);
    }

    /** The compact spacecraft sequence keeps two streak tracks on the default profile. */
    @Test public void spacecraftStreakAndReport() throws Exception {
        var result = checkDataset("Integral-spacecraft-challenge", 35, 35, false, false);
        assertEquals("Spacecraft streak tracks", 2L,
                result.getPipelineResult().tracks.stream().filter(track -> track.isStreakTrack).count());
        assertEquals("Spacecraft anomalies", 0, result.getPipelineResult().anomalies.size());
    }

    /**
     * The six-frame session warns about uncalibrated hot pixels and, on the default profile,
     * keeps one anomaly and no track. The auto-tuned baseline is a separate, heavier result.
     */
    @Test public void hotPixelSessionAndReport() throws Exception {
        var result = checkDataset("iTelescope-slow-mover-hot-pixels", 6, 6, false, false);
        assertTrue("Hot-pixel session tracks", result.getPipelineResult().tracks.isEmpty());
        assertEquals("Hot-pixel session anomalies", 1, result.getPipelineResult().anomalies.size());
    }

    /** The small Filter3 session is the empty-result control. */
    @Test public void galaxyEmptyResultAndReport() throws Exception {
        var result = checkDataset("m31-b-reg", 38, 34, false, true);
        assertTrue("Galaxy session tracks", result.getPipelineResult().tracks.isEmpty());
        assertTrue("Galaxy session anomalies", result.getPipelineResult().anomalies.isEmpty());
    }

    /** The crowded stellar field exercises photometry readiness, measurements and CSV exports. */
    @Test public void globularClusterPhotometryAndReport() throws Exception {
        var result = checkDataset("m5-reg", 36, 35, true, false);
        var variables = result.getPipelineResult().variableStarAnalysis;
        assertEquals(PhotometricReadiness.Verdict.LIMITED, variables.readiness.verdict);
        assertEquals("Measured stars in the reference field", 422, variables.stars.size());
        assertEquals("Scored candidates in the reference run", 0, variables.candidates.size());
    }

    /**
     * A 1600x1600 crop of a galaxy-field session around a known VSX variable, V3 (full-frame X=2789.5, Y=3941.9)
     * verifies real variable-star detection, comparison neighbourhood crops, and photometry exports quickly.
     */
    @Test public void croppedVariableStarAndReport() throws Exception {
        Path source = dataset("M81-kumar-L-dataset-registered");
        var images = FitsInput.list(source.toFile());
        assertEquals("Source frame count", 41, images.length);
        int cropX = 2000;
        int cropY = 2550;
        int cropSize = 1600;
        double expectedX = 2789.5 - cropX;
        double expectedY = 3941.9 - cropY;

        Path croppedDir = temporary.newFolder("variable-crop").toPath();
        for (var image : images) {
            cropFits16Bit(image.toPath(), croppedDir.resolve(image.getName()), cropX, cropY, cropSize, cropSize);
        }
        Path home = temporary.newFolder("home-variable-crop").toPath();
        String previousHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            SpacePixelsDetectionProfile profile;
            try (var reader = Files.newBufferedReader(Path.of("src/dist/config/default_detection_profile.json"))) {
                profile = SpacePixelsDetectionProfileIO.load(reader);
            }
            var config = profile.getDetectionConfig();
            config.enableVariableStarDetection = true;
            config.enableFaintMoverSearch = false;
            // This test checks that V3 is found, not the readiness limit: the crop's stars that are bright enough for
            // the linearity check span 1.9 mag of linear response (median over the frames), just under the default
            // 2.0. With the depth rule of quality control a 39th frame is kept, its median stack puts the two
            // brightest stars, saturated in most frames, above the saturation limit, and their light no longer
            // stretches the range as it did.
            config.linearityMinRangeMag = 1.8;
            SpacePixelsPipelineResult result = new DefaultSpacePixelsPipelineApi().run(
                    SpacePixelsPipelineRequest.builder(croppedDir.toFile()).detectionConfig(config)
                            .inputPreparationMode(InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO)
                            .generateReport(true).build());
            var pipeline = result.getPipelineResult();
            assertFalse("The crop stopped after quality control", pipeline.tooFewFrames);
            var variables = pipeline.variableStarAnalysis;
            assertNotEquals(PhotometricReadiness.Verdict.NOT_READY, variables.readiness.verdict);
            System.out.printf(Locale.ROOT, "Real-data smoke variable-star crop: kept=%d, photometry=%s, stars=%d, candidates=%d%n",
                    pipeline.telemetry.totalFramesKept, variables.readiness.verdict,
                    variables.stars.size(), variables.candidates.size());
            assertTrue("Known variable V3 must be detected as HIGH_CONFIDENCE near (" + expectedX + ", " + expectedY + ")",
                    variables.candidates.stream().anyMatch(c ->
                            c.tier == VariabilityTier.HIGH_CONFIDENCE
                                    && Math.hypot(c.x - expectedX, c.y - expectedY) <= 3.0));
            verifyReport(result, images.length, true, false);
            Path varDir = result.getExportDirectory().toPath().resolve("variable_stars");
            assertTrue("Candidate map SVG", Files.size(varDir.resolve("photometry_candidate_map.svg")) > 0);
            assertTrue("Comparison neighbourhood crop SVG", Files.size(varDir.resolve("photometry_v1_comparison.svg")) > 0);
        } finally {
            if (previousHome == null) System.clearProperty("user.home");
            else System.setProperty("user.home", previousHome);
        }
    }

    /**
     * Meteor Watch on a cloudy night: Auto-Tune, then Detect from what it found, as the window's two buttons run them.
     * Every meteor, satellite and plane labelled by eye must be in the main list, with few other findings beside them,
     * and the satellites seen in five or more pictures must be joined into tracks, not left as separate streaks.
     */
    @Test public void meteorWatchAutoTuneThenDetect() throws Exception {
        Path source = dataset("Perseids-2017-fixed-camera-JPEG-clouds");
        Path copy = temporary.newFolder("meteor-watch").toPath();
        try (var paths = Files.list(source.resolve("frames"))) {
            for (Path image : paths.filter(path -> path.toString().toLowerCase(Locale.ROOT).endsWith(".jpg")).toList()) {
                Files.copy(image, copy.resolve(image.getFileName()), StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
        var before = stamps(copy);
        assertEquals("Meteor Watch source frame count", 141, before.size());

        var settings = new CameraSettings();
        settings.dotChanceTest = true;
        var tuned = TransientsService.run(meteorWatch(copy, null, settings, AutoTuneProfile.MEDIUM, false)
                .withStorage(TransientRequest.Storage.TUNE_ONLY), (java.util.function.Consumer<String>) null);
        assertNull("Auto-Tune alone writes no report", tuned.outputFolder);
        var inspection = FixedCameraStore.inspect(copy.toFile(), settings.excludedAreas);
        assertNull("Saved Auto-Tune run", inspection.problem());
        assertTrue("What Auto-Tune found is kept for Detect", inspection.hasCandidates());

        var saved = inspection.saved();
        FixedCameraStore.apply(settings, saved.result().chosenSigmas);
        Path output = temporary.getRoot().toPath().resolve("meteor-watch-report");
        var result = TransientsService.run(meteorWatch(copy, output, settings, AutoTuneProfile.MEDIUM, true)
                .withStorage(new TransientRequest.Storage(false, true, true, saved.id())),
                (java.util.function.Consumer<String>) null);

        List<CameraEvent> others = new ArrayList<>(result.mainEvents());
        JsonObject labels = JsonParser.parseString(Files.readString(source.resolve("expected.json"))).getAsJsonObject();
        for (var element : labels.getAsJsonArray("objects")) {
            JsonObject label = element.getAsJsonObject();
            List<CameraEvent> found = result.mainEvents().stream().filter(event -> isLabelled(result, event, label)).toList();
            assertFalse("Labelled " + label.get("type").getAsString() + " " + label.get("id").getAsString()
                    + " is missing from the main list", found.isEmpty());
            if (label.getAsJsonArray("files").size() >= 5) {
                assertTrue("Labelled " + label.get("id").getAsString() + " is not joined into a track over several pictures",
                        found.stream().anyMatch(event -> event.kind == CameraEventKind.STREAK_TRACK && event.frameIndices.length >= 3));
            }
            others.removeAll(found);
        }
        System.out.printf(Locale.ROOT, "Real-data smoke Meteor Watch: main=%d, poor conditions=%d, not labelled in the main list=%d, thresholds=%s%n",
                result.mainEvents().size(), result.poorConditionEvents().size(), others.size(), saved.result().chosenSigmas);
        assertTrue("Findings in the main list that match no label: " + others.size(), others.size() <= 10);
        verifyMeteorWatchReport(result);
        var after = stamps(copy);
        assertEquals("The source pictures stay as they were", before, after);
    }

    /** The window's request: no sensitivity measurement, and for Detect the thresholds that Auto-Tune chose. */
    private static TransientRequest meteorWatch(Path frames, Path output, CameraSettings settings, AutoTuneProfile level,
                                                boolean ownThresholds) {
        return new TransientRequest(frames.toFile(), output == null ? null : output.toFile(), null, false, null, false,
                settings, level, null, ownThresholds, ownThresholds, ownThresholds, ownThresholds, null, false, false,
                null, false);
    }

    /** Names, sizes and times of the pictures in a folder. */
    private static TreeMap<String, String> stamps(Path folder) throws Exception {
        var stamps = new TreeMap<String, String>();
        try (var paths = Files.list(folder)) {
            for (Path image : paths.filter(path -> path.toString().toLowerCase(Locale.ROOT).endsWith(".jpg")).toList()) {
                stamps.put(image.getFileName().toString(), Files.size(image) + " " + Files.getLastModifiedTime(image));
            }
        }
        return stamps;
    }

    /** An event is a labelled object when it shares a picture with it and lies along the labelled line, within 30 px. */
    private static boolean isLabelled(TransientRunResult result, CameraEvent event, JsonObject label) {
        var files = label.getAsJsonArray("files").asList().stream().map(file -> file.getAsString()).toList();
        boolean shared = false;
        for (int frame : event.frameIndices) shared |= files.contains(result.inventory.frames.get(frame).fileName);
        if (!shared) return false;
        JsonArray start = label.getAsJsonArray("start"), end = label.getAsJsonArray("end");
        double startX = start.get(0).getAsDouble(), startY = start.get(1).getAsDouble();
        double dx = end.get(0).getAsDouble() - startX, dy = end.get(1).getAsDouble() - startY, length = Math.hypot(dx, dy);
        double from = Double.POSITIVE_INFINITY, to = Double.NEGATIVE_INFINITY;
        for (double[] point : new double[][]{{event.x1, event.y1}, {event.x2, event.y2}}) {
            double px = point[0] - startX, py = point[1] - startY;
            if (Math.abs(px * dy - py * dx) / length > 30.0) return false;
            double along = (px * dx + py * dy) / length;
            from = Math.min(from, along);
            to = Math.max(to, along);
        }
        return to >= -30.0 && from <= length + 30.0;
    }

    /** The report is complete, counts what the run found, and every file it links to exists and is readable. */
    private static void verifyMeteorWatchReport(TransientRunResult result) throws Exception {
        assertTrue("Complete Meteor Watch run", TransientsService.isComplete(result.jsonFile));
        JsonObject data = JsonParser.parseString(Files.readString(result.jsonFile.toPath())).getAsJsonObject();
        assertEquals(result.mainEvents().size(), data.getAsJsonObject("counts").get("total").getAsInt());
        assertEquals(result.poorConditionEvents().size(),
                data.getAsJsonObject("poorConditions").getAsJsonObject("counts").get("total").getAsInt());
        assertFalse("Night highlights", data.getAsJsonArray("highlights").isEmpty());
        String html = Files.readString(result.reportFile.toPath());
        assertTrue(html.contains("Meteor Watch report"));
        Path folder = result.outputFolder.toPath();
        int pictures = 0;
        var link = Pattern.compile("(?:href|src)=['\"]([^'\"#]+)").matcher(html);
        while (link.find()) {
            Path target = folder.resolve(link.group(1)).normalize();
            assertTrue("Missing report file " + link.group(1), Files.isRegularFile(target));
            if (link.group().startsWith("src") && link.group(1).matches(".*\\.(png|jpg)")) {
                assertNotNull("Unreadable report picture " + link.group(1), ImageIO.read(target.toFile()));
                pictures++;
            }
        }
        assertTrue("Report pictures", pictures > 0);
    }

    /** Crops a 16-bit mono FITS frame while keeping timing and scaling keywords intact. */
    private static void cropFits16Bit(Path source, Path target, int x0, int y0, int width, int height) throws Exception {
        short[][] cropped = new short[height][width];
        Header srcHeader;
        try (Fits in = new Fits(source.toFile())) {
            ImageHDU hdu = (ImageHDU) in.getHDU(0);
            srcHeader = hdu.getHeader();
            short[][] raw = (short[][]) hdu.getKernel();
            for (int y = 0; y < height; y++) {
                System.arraycopy(raw[y0 + y], x0, cropped[y], 0, width);
            }
        }
        try (Fits out = new Fits()) {
            var hdu = Fits.makeHDU(cropped);
            Header header = hdu.getHeader();
            for (String key : List.of("BZERO", "BSCALE", "EXPTIME", "EXPOSURE")) {
                if (srcHeader.containsKey(key)) header.addValue(key, srcHeader.getDoubleValue(key), null);
            }
            for (String key : List.of("DATE-OBS", "OBJECT")) {
                String value = srcHeader.getStringValue(key);
                if (value != null && !value.isBlank()) header.addValue(key, value, null);
            }
            out.addHDU(hdu);
            out.write(target.toFile());
        }
    }

    /** Copies only source images, isolates settings, and runs preparation, detection and reporting synchronously. */
    private SpacePixelsPipelineResult checkDataset(String name, int expectedFrames, int expectedKept,
                                                   boolean photometry, boolean allowEmptyFindings) throws Exception {
        Path source = dataset(name);
        Path copy = temporary.newFolder("input").toPath();
        var images = FitsInput.list(source.toFile());
        assertEquals(name + " source frame count", expectedFrames, images.length);
        for (var image : images) {
            Files.copy(image.toPath(), copy.resolve(image.getName()));
        }
        Path home = temporary.newFolder("home").toPath();
        String previousHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            SpacePixelsDetectionProfile profile;
            try (var reader = Files.newBufferedReader(Path.of("src/dist/config/default_detection_profile.json"))) {
                profile = SpacePixelsDetectionProfileIO.load(reader);
            }
            var config = profile.getDetectionConfig();
            config.enableVariableStarDetection = photometry;
            SpacePixelsPipelineResult result = new DefaultSpacePixelsPipelineApi().run(
                    SpacePixelsPipelineRequest.builder(copy.toFile()).detectionConfig(config)
                            .inputPreparationMode(InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO)
                            .generateReport(true).build());
            assertEquals(name + " source frame count", expectedFrames, result.getFilesInformation().length);
            var pipeline = result.getPipelineResult();
            assertFalse(name + " stopped after quality control", pipeline.tooFewFrames);
            assertEquals(name + " retained frames", expectedKept, pipeline.telemetry.totalFramesKept);
            System.out.printf(Locale.ROOT, "Real-data smoke %s: kept=%d, tracks=%d, anomalies=%d, photometry=%s, stars=%d, candidates=%d%n",
                    name, pipeline.telemetry.totalFramesKept, pipeline.tracks.size(), pipeline.anomalies.size(),
                    pipeline.variableStarAnalysis.readiness.verdict, pipeline.variableStarAnalysis.stars.size(),
                    pipeline.variableStarAnalysis.candidates.size());
            verifyReport(result, expectedFrames, photometry, allowEmptyFindings);
            return result;
        } finally {
            if (previousHome == null) System.clearProperty("user.home");
            else System.setProperty("user.home", previousHome);
        }
    }

    /** Checks the reference target's track endpoints in source pixels, allowing two pixels of centroid variation. */
    private static void assertMovingTarget(SpacePixelsPipelineResult result, int points,
                                          double firstX, double firstY, double lastX, double lastY) throws Exception {
        assertTrue("Reference moving target track is missing", result.getPipelineResult().tracks.stream().anyMatch(track -> {
            if (track.isStreakTrack || track.points.size() != points) return false;
            var first = track.points.getFirst();
            var last = track.points.getLast();
            return Math.hypot(first.x - firstX, first.y - firstY) <= 2.0
                    && Math.hypot(last.x - lastX, last.y - lastY) <= 2.0;
        }));
        var data = JsonParser.parseString(Files.readString(result.getExportDirectory().toPath()
                .resolve("report-data.json"))).getAsJsonObject();
        assertTrue("Reference target is missing from the report", data.getAsJsonArray("findings").asList().stream()
                .map(element -> element.getAsJsonObject()).anyMatch(finding ->
                        "Moving target".equals(finding.get("category").getAsString())
                                && finding.getAsJsonArray("frames").size() == points
                                && Math.hypot(finding.get("x").getAsDouble() - firstX,
                                        finding.get("y").getAsDouble() - firstY) <= 2.0));
    }

    /** Missing optional datasets are visible skips; present but invalid inputs fail the check. */
    private static Path dataset(String name) {
        String root = System.getProperty("spacepixels.testdata.root");
        if (root == null || root.isBlank()) {
            System.out.println("Real-data smoke SKIPPED " + name + ": realDataRoot is not configured.");
            Assume.assumeTrue("realDataRoot is not configured", false);
        }
        Path directory = Path.of(root).resolve(name);
        if (Files.notExists(directory)) {
            System.out.println("Real-data smoke SKIPPED " + name + ": dataset is not installed.");
            Assume.assumeTrue(name + " is not installed", false);
        }
        assertTrue(name + " must be a dataset directory", Files.isDirectory(directory));
        return directory;
    }

    /** Validates structured output and readable rendered assets, plus photometry exports when enabled. */
    private static void verifyReport(SpacePixelsPipelineResult result, int expectedFrames,
                                     boolean photometry, boolean allowEmptyFindings) throws Exception {
        assertTrue("HTML report", result.getReportFile().isFile());
        assertTrue(Files.readString(result.getReportFile().toPath()).contains("<html"));
        Path output = result.getExportDirectory().toPath();
        JsonObject data = JsonParser.parseString(Files.readString(output.resolve("report-data.json"))).getAsJsonObject();
        assertEquals(1, data.get("schemaVersion").getAsInt());
        assertEquals(expectedFrames, data.get("frameCount").getAsInt());
        assertEquals(expectedFrames - result.getPipelineResult().telemetry.totalFramesKept,
                data.getAsJsonArray("rejectedFrames").size());
        if (allowEmptyFindings) {
            assertTrue("Empty-result control still reports findings", data.getAsJsonArray("findings").isEmpty());
        } else {
            assertFalse("Report findings", data.getAsJsonArray("findings").isEmpty());
        }
        assertTrue(Files.size(output.resolve("detection_config.json")) > 0);
        List<Path> images;
        try (var paths = Files.walk(output)) {
            images = paths.filter(path -> path.toString().endsWith(".png") || path.toString().endsWith(".gif")).toList();
        }
        assertFalse("Report image assets", images.isEmpty());
        for (Path image : images) assertNotNull("Unreadable report image " + image.getFileName(), ImageIO.read(image.toFile()));
        if (photometry) {
            for (String csv : List.of("photometry_stars.csv", "photometry_lightcurves.csv", "photometry_frames.csv")) {
                assertTrue(csv, Files.size(output.resolve("variable_stars").resolve(csv)) > 0);
            }
            var analysis = result.getPipelineResult().variableStarAnalysis;
            assertEquals("All measured stars exported", analysis.stars.size() + 1,
                    Files.readAllLines(output.resolve("variable_stars/photometry_stars.csv")).size());
            assertEquals("Per-frame photometry exported", analysis.frames.size() + 1,
                    Files.readAllLines(output.resolve("variable_stars/photometry_frames.csv")).size());
        }
    }
}
