package eu.startales.spacepixels.report;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.skycatalog.SkyField;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.FaintMoverCandidate;
import io.github.ppissias.jtransient.engine.PipelineResult;
import io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import static org.junit.Assert.*;

/** Exercises experimental report evidence, searched-frame coverage and independent catalogue comparisons. */
public class FaintMoverReportTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    /** Unavailable engine evidence stays unavailable in JSON/CSV/HTML, with fitted points only on searched frames. */
    @Test public void exportsFiniteEvidenceAssetsAndOriginalFrameNumbers() throws Exception {
        var files = files();
        var candidate = candidate(files[0].getObservationTimestamp() + 60_000);
        var telemetry = telemetry();
        telemetry.truncated = true;
        File output = export(files, candidate, telemetry, ReportInclusion.all());
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        String json = Files.readString(output.toPath().resolve("report-data.json"));
        assertFalse(json.contains("NaN"));
        assertFalse(json.contains("Infinity"));
        var data = JsonParser.parseString(json).getAsJsonObject();
        assertEquals("truncated", data.getAsJsonObject("faintMoverSearch").get("status").getAsString());
        assertEquals("[1,3]", data.getAsJsonObject("faintMoverSearch").get("frameNumbers").toString());
        var entry = data.getAsJsonArray("faintMovers").get(0).getAsJsonObject();
        assertEquals("FM1", entry.get("id").getAsString());
        assertFalse(entry.get("firstHalfAvailable").getAsBoolean());
        assertFalse(entry.get("cameraComparisonAvailable").getAsBoolean());
        assertFalse(entry.get("catalogueComparisonAvailable").getAsBoolean());
        assertEquals("unavailable", data.getAsJsonObject("faintMoverSearch").get("catalogueComparisonStatus").getAsString());
        assertEquals(2, entry.getAsJsonArray("fittedPositions").size());
        assertEquals(3, entry.getAsJsonArray("fittedPositions").get(1).getAsJsonObject().get("frameNumber").getAsInt());
        assertTrue(html.contains("id='finding-fm1'"));
        assertTrue(html.contains("Map of All Detections"));
        assertTrue(html.contains("data-category='FM'"));
        assertTrue(html.contains("href='#finding-fm1'"));
        var map = javax.imageio.ImageIO.read(output.toPath().resolve("field/global_track_map.png").toFile());
        boolean coloured = false;
        for (int y = 0; y < map.getHeight(); y++) for (int x = 0; x < map.getWidth(); x++) {
            int rgb = map.getRGB(x, y), red = (rgb >> 16) & 255, green = (rgb >> 8) & 255, blue = rgb & 255;
            if (green > red + 20 && blue > red + 20 && rgb != 0xff50e1d2) coloured = true;
        }
        assertTrue("The standalone map contains the FM reference marker", coloured);
        assertTrue(html.contains("Search truncated at its time limit"));
        assertTrue(html.contains("<dt>Camera-fixed score</dt><dd>N/A</dd>"));
        assertTrue(html.contains("score units"));
        assertTrue(html.contains("unavailable for this field or reference time"));
        assertTrue(html.contains("not individual frame detections"));
        assertTrue(output.toPath().resolve("faint_movers/fm1_stack.png").toFile().isFile());
        assertTrue(output.toPath().resolve("faint_movers/fm1_blink.gif.poster.png").toFile().isFile());
        var csv = Files.readAllLines(output.toPath().resolve("faint_movers/faint_movers.csv"));
        assertEquals(3, csv.size());
        assertTrue(csv.get(1).contains(",,8.0,2.0,,"));
        assertFalse(csv.toString().contains("NaN"));
        assertFalse(csv.toString().contains("Infinity"));
        assertTrue(data.getAsJsonArray("findings").toString().contains("finding-fm1"));
        assertTrue(html.contains("No saved engine review evidence"));
        assertTrue(html.contains("data-fm-stretch"));
        assertTrue(html.contains("Native pixels (1:1)"));
        assertTrue(html.contains("value='1' selected>Fit"));
        assertTrue(html.contains("Motion-centred"));
        assertTrue(output.toPath().resolve("faint_movers/fm1_view.js").toFile().isFile());
    }

    /** A candidate scoring below 10 with no catalogue match carries the weak-signal note in its card and the CSV. */
    @Test public void lowScoreWithoutCatalogueMatchIsMarkedWeakSignal() throws Exception {
        var files = files();
        var tree = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create()
                .toJsonTree(candidate(files[0].getObservationTimestamp() + 60_000)).getAsJsonObject();
        tree.addProperty("score", 9.0);
        File output = export(files, new Gson().fromJson(tree, FaintMoverCandidate.class), telemetry(), ReportInclusion.all());
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        assertTrue(html.contains("Faint mover FM1 · Unverified · " + WeakSignal.LABEL));
        assertTrue(html.contains(WeakSignal.EXPLANATION));
        var csv = Files.readAllLines(output.toPath().resolve("faint_movers/faint_movers.csv"));
        assertTrue(csv.get(1).endsWith(",true"));

        String strong = Files.readString(export(files, candidate(files[0].getObservationTimestamp() + 60_000), telemetry(),
                ReportInclusion.all()).toPath().resolve("detection_report.html"));
        assertFalse(strong.contains(WeakSignal.EXPLANATION));
    }

    /** The note is for low scores without a known-object match; it never depends on anything else. */
    @Test public void weakSignalRule() {
        assertTrue(WeakSignal.applies(8.5, false));
        assertFalse(WeakSignal.applies(8.5, true));
        assertFalse(WeakSignal.applies(10.0, false));
        assertFalse(WeakSignal.applies(null, false));
        assertFalse(WeakSignal.applies(Double.NaN, false));
    }

    /** Native source samples, engine frame identities and missing halves survive the offline review export. */
    @Test public void reviewExportsNativeSamplesAndActualMaskSupportWithoutEmbeddingPixelsInSummaryJson() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var tree = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(c).getAsJsonObject();
        var d = new com.google.gson.JsonObject();
        d.addProperty("x", 49); d.addProperty("y", 49); d.addProperty("width", 3); d.addProperty("height", 3);
        d.addProperty("scoreX", 50); d.addProperty("scoreY", 50);
        var frames = new com.google.gson.JsonArray();
        for (int index : new int[]{0, 2}) {
            var f = new com.google.gson.JsonObject();
            f.addProperty("sequenceIndex", index); f.addProperty("midpointMillis", files[index].getObservationTimestamp() + 60_000);
            f.addProperty("sampleX", 50); f.addProperty("sampleY", 50); f.addProperty("unmasked", index == 2);
            f.addProperty("signal", index == 0 ? -0.5f : 1.25f);
            f.add("residual", new Gson().toJsonTree(new float[]{0, 0, 0, 0, index == 0 ? -0.5f : 1.25f, 0, 0, 0, 0}));
            frames.add(f);
        }
        d.add("frames", frames); d.add("secondHalf", new Gson().toJsonTree(c.cutout)); tree.add("diagnostics", d);
        c = new Gson().fromJson(tree, FaintMoverCandidate.class);
        File output = export(files, c, telemetry(), ReportInclusion.all());
        String summary = Files.readString(output.toPath().resolve("report-data.json"));
        assertFalse(summary.contains("\"residual\""));
        var review = com.google.gson.JsonParser.parseString(summary).getAsJsonObject().getAsJsonArray("faintMovers")
                .get(0).getAsJsonObject().getAsJsonObject("review");
        assertEquals(1, review.get("unmaskedFrames").getAsInt());
        assertFalse(review.has("firstHalfStack"));
        assertTrue(output.toPath().resolve(review.get("secondHalfStack").getAsString()).toFile().isFile());
        String asset = Files.readString(output.toPath().resolve(review.get("data").getAsString()));
        var payload = com.google.gson.JsonParser.parseString(asset.substring(asset.indexOf(',') + 1, asset.length() - 2)).getAsJsonObject();
        assertEquals(3, payload.getAsJsonArray("frames").get(1).getAsJsonObject().get("number").getAsInt());
        var source = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(payload.get("source").getAsString()))
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(768 + (49 * 49) % 100, Short.toUnsignedInt(source.getShort()));
        assertEquals(768 + 50, payload.getAsJsonObject("stats").get("sky").getAsDouble(), 50);
        var residual = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(payload.get("residual").getAsString()))
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(-0.5f, residual.getFloat(4 * 4), 0);
        assertEquals(1.25f, residual.getFloat((9 + 4) * 4), 0);

        // With the application's default, the review shows every frame against one sky, as its blink does.
        evenFrames = true;
        File evened = export(files, c, telemetry(), ReportInclusion.all());
        var evenedReview = com.google.gson.JsonParser.parseString(Files.readString(evened.toPath().resolve("report-data.json")))
                .getAsJsonObject().getAsJsonArray("faintMovers").get(0).getAsJsonObject().getAsJsonObject("review");
        String evenedAsset = Files.readString(evened.toPath().resolve(evenedReview.get("data").getAsString()));
        var evenedPayload = com.google.gson.JsonParser.parseString(
                evenedAsset.substring(evenedAsset.indexOf(',') + 1, evenedAsset.length() - 2)).getAsJsonObject();
        assertEquals(EvenFrames.PEDESTAL, evenedPayload.getAsJsonObject("stats").get("sky").getAsDouble(), 1);
        var samples = review.getAsJsonArray("pathSamples");
        assertFalse(samples.get(0).getAsJsonObject().get("unmasked").getAsBoolean());
        assertEquals(1.25, samples.get(1).getAsJsonObject().get("processedSignal").getAsDouble(), 0);
        var csv = Files.readAllLines(output.toPath().resolve("faint_movers/faint_movers.csv"));
        assertTrue(csv.getFirst().endsWith("scoring_sample_x,scoring_sample_y,centre_unmasked,processed_residual_signal,weak_signal"));
        assertTrue(csv.get(1).endsWith(",50,50,false,-0.5,false"));
        assertTrue(csv.get(2).endsWith(",50,50,true,1.25,false"));
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        assertTrue(html.contains("First half: insufficient unmasked support"));
        assertTrue(html.contains("not a count of individual detections"));
    }

    /** Path-following engine cutouts keep their per-frame origins; source pixels outside the image are fill. */
    @Test public void pathFollowingReviewUsesEachFramesOwnCutout() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var tree = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(c).getAsJsonObject();
        int side = io.github.ppissias.jtransient.core.FaintMoverDiagnostics.FOLLOWING_SIDE;
        var d = new com.google.gson.JsonObject();
        d.addProperty("x", -20); d.addProperty("y", 15); d.addProperty("width", side); d.addProperty("height", side);
        d.addProperty("followsPath", true); d.addProperty("scoreX", 50); d.addProperty("scoreY", 50);
        var frames = new com.google.gson.JsonArray();
        int[][] origins = {{-20, 15}, {10, 15}};
        int[] indices = {0, 2};
        for (int k = 0; k < 2; k++) {
            var f = new com.google.gson.JsonObject();
            f.addProperty("sequenceIndex", indices[k]);
            f.addProperty("midpointMillis", files[indices[k]].getObservationTimestamp() + 60_000);
            f.addProperty("sampleX", origins[k][0] + 35); f.addProperty("sampleY", origins[k][1] + 35);
            f.addProperty("x", origins[k][0]); f.addProperty("y", origins[k][1]);
            f.addProperty("unmasked", true); f.addProperty("signal", 1f);
            f.add("residual", new Gson().toJsonTree(new float[side * side]));
            frames.add(f);
        }
        d.add("frames", frames); tree.add("diagnostics", d);
        c = new Gson().fromJson(tree, FaintMoverCandidate.class);
        File output = export(files, c, telemetry(), ReportInclusion.all());

        var entry = JsonParser.parseString(Files.readString(output.toPath().resolve("report-data.json"))).getAsJsonObject()
                .getAsJsonArray("faintMovers").get(0).getAsJsonObject();
        var review = entry.getAsJsonObject("review");
        double fittedX = entry.getAsJsonArray("fittedPositions").get(1).getAsJsonObject().get("x").getAsDouble();
        assertTrue(review.get("followsPath").getAsBoolean());
        assertEquals(side, review.get("width").getAsInt());
        assertEquals(10, review.getAsJsonArray("frameOrigins").get(1).getAsJsonObject().get("x").getAsInt());
        assertFalse(review.has("unavailableReason"));
        String asset = Files.readString(output.toPath().resolve(review.get("data").getAsString()));
        var payload = JsonParser.parseString(asset.substring(asset.indexOf(',') + 1, asset.length() - 2)).getAsJsonObject();
        assertTrue(payload.get("followsPath").getAsBoolean());
        var second = payload.getAsJsonArray("frames").get(1).getAsJsonObject();
        assertEquals(10, second.get("originX").getAsInt());
        assertEquals(fittedX - 10, second.get("x").getAsDouble(), 1e-6);
        var source = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(payload.get("source").getAsString()))
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(2 * 2 * side * side, source.capacity());
        assertEquals("left of the image is fill", 0, Short.toUnsignedInt(source.getShort(0)));
        assertEquals(768 + (16 * 1) % 100, Short.toUnsignedInt(source.getShort(2 * (side + 21))));
        assertEquals(768 + (10 * 15) % 100, Short.toUnsignedInt(source.getShort(2 * side * side)));
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        assertTrue(html.contains(side + " × " + side + " px around the fitted path in each frame"));
        assertTrue(output.toPath().resolve("faint_movers/fm1_blink.gif").toFile().isFile());
    }

    /** A skip is distinct from a completed empty search, while report omission removes candidates and their assets. */
    @Test public void skipAndReportExclusionHaveNoCandidateAssets() throws Exception {
        var files = files();
        var telemetry = telemetry();
        telemetry.skippedReason = "Need at least 8 kept frames";
        telemetry.searchedFrameIndices = List.of();
        File skipped = export(files, null, telemetry, ReportInclusion.all());
        String html = Files.readString(skipped.toPath().resolve("detection_report.html"));
        assertTrue(html.contains("Search skipped:"));
        assertFalse(html.contains("Search completed"));
        assertFalse(new File(skipped, "faint_movers").exists());
        var excluded = new ReportInclusion(true, true, true, true, true, true, true, false);
        File omitted = export(files, candidate(files[0].getObservationTimestamp()), telemetry(), excluded);
        assertFalse(new File(omitted, "faint_movers").exists());
        assertFalse(Files.readString(omitted.toPath().resolve("detection_report.html")).contains("id='finding-fm1'"));
        assertFalse(Files.readString(omitted.toPath().resolve("detection_report.html")).contains("data-category='FM'"));
        var data = JsonParser.parseString(Files.readString(omitted.toPath().resolve("report-data.json"))).getAsJsonObject();
        assertEquals(0, data.getAsJsonArray("faintMovers").size());
        assertFalse(data.getAsJsonObject("includedGroups").get("faintMovers").getAsBoolean());
    }

    /** RA wrapping and multiple plausible bodies preserve ambiguity; wrong motions and out-of-span data cannot match. */
    @Test public void comparisonsKeepAllCompatiblePredictionsAndRejectWrongMotionOrTime() throws Exception {
        var files = files();
        var wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        assertNotNull(wcs);
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var objects = predictions(c, wcs, files[0]);
        var positions = new ArrayList<FaintMoverPresentation.Position>();
        for (long time : new long[]{objects.startMillis, objects.endMillis}) {
            var p = c.positionAt(time);
            positions.add(new FaintMoverPresentation.Position(positions.size() + 1, time, p[0], p[1], null, null));
        }
        assertEquals(2, FaintMoverPresentation.compare(c, wcs, objects, 2.5, positions,
                Math.hypot(100, 100), objects.startMillis, objects.endMillis).size());
        var sky = FaintMoverPresentation.sky(c, wcs, c.referenceTimeMillis);
        assertEquals(0.4, sky.speedArcsecPerMinute(), 0.00001);
        assertEquals(270, sky.positionAngleDegrees(), 0.01);
        objects.startMillis = c.referenceTimeMillis + 1;
        assertTrue(FaintMoverPresentation.compare(c, wcs, objects, 2.5, positions,
                Math.hypot(100, 100), objects.startMillis, objects.endMillis).isEmpty());
    }

    /** Admission detaches public mutable prediction lists, and rejects a saved prediction for another field. */
    @Test public void admittedPredictionsAreDetachedAndFieldChecked() throws Exception {
        var files = files();
        var wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var objects = predictions(c, wcs, files[0]);
        var snapshot = new SkySnapshot(folder.getRoot(), null, null, objects);
        var context = ReportRunContext.capture(DetectionRunOptions.defaults(), files, snapshot);
        assertNotNull(context.solarSystem());
        objects.bodies.getFirst().name = "changed after admission";
        objects.bodies.clear();
        assertEquals("First comparison", context.solarSystem().bodies.getFirst().name);
        objects.field = null;
        assertNull(ReportRunContext.capture(DetectionRunOptions.defaults(), files, snapshot).solarSystem());
    }

    /** An incomplete provider fetch remains explicit rather than making unmatched paths look like new objects. */
    @Test public void partialCatalogueProvenanceAndAmbiguousNamesSurviveExport() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var objects = predictions(c, WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader()), files[0]);
        objects.source = "Synthetic prediction provider";
        objects.fetchedAtUtc = "2026-10-01T00:00:00Z";
        objects.problems.add("One <request> failed");
        eu.startales.spacepixels.solarsystem.SolarSystemStore.save(folder.getRoot(), objects);
        File output = export(files, c, telemetry(), ReportInclusion.all());
        var data = JsonParser.parseString(Files.readString(output.toPath().resolve("report-data.json"))).getAsJsonObject();
        var search = data.getAsJsonObject("faintMoverSearch");
        assertEquals("partial-fetch", search.get("catalogueComparisonStatus").getAsString());
        assertEquals(objects.source, search.get("catalogueSource").getAsString());
        assertTrue(search.get("minSpeedArcsecPerMinute").getAsDouble() > 0);
        assertEquals(10 * search.get("minSpeedArcsecPerMinute").getAsDouble(), search.get("maxSpeedArcsecPerMinute").getAsDouble(), 1e-10);
        var entry = data.getAsJsonArray("faintMovers").get(0).getAsJsonObject();
        assertTrue(entry.get("catalogueComparisonAvailable").getAsBoolean());
        assertEquals(2, entry.getAsJsonArray("catalogueComparisons").size());
        var match = entry.getAsJsonArray("catalogueComparisons").get(0).getAsJsonObject();
        assertEquals(2, match.get("frames").getAsInt());
        assertEquals(2, match.getAsJsonArray("residuals").size());
        assertTrue(match.get("maximumPixels").getAsDouble() < 0.001);
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        assertTrue(html.contains("Saved prediction fetch was incomplete"));
        assertTrue(html.contains("One &lt;request&gt; failed"));
        assertTrue(html.contains("Possible identifications (ambiguous):"));
        assertTrue(html.contains("Fitted position and motion agree"));
        assertTrue(html.contains("2 fitted frames"));
        assertTrue(html.contains("sstr=First%20comparison"));
        assertTrue(html.contains("sstr=Second%20comparison"));
        assertTrue(html.contains("Faint mover FM1 · Unverified"));
        assertTrue(html.contains("Reference epoch for fitted-path lookup"));
        assertTrue(html.contains("2026-10-01T00:01:00"));
        assertTrue(html.contains("Search SkyBoT (Fitted Reference)"));
        assertTrue(html.contains("Render JPL Results Here"));
        assertTrue(html.contains("Stellarium Web (RA/Dec)"));
        assertTrue(html.contains("faint-mover-jpl-FM1"));
        assertTrue(html.contains("not an individual frame detection"));
        int summaryIdx = html.indexOf("Whole-stack score");
        int reviewIdx = html.indexOf("<div class='fm-review'");
        int scoreDetailsIdx = html.indexOf("Scores, timing and fitted motion");
        int catalogueIdx = html.indexOf("Catalogue position and motion comparisons");
        int lookupIdx = html.indexOf("Reference epoch for fitted-path lookup");
        assertTrue("Review controls and animations should appear directly below the stack score summary",
                summaryIdx > 0 && summaryIdx < reviewIdx && reviewIdx < scoreDetailsIdx
                        && scoreDetailsIdx < catalogueIdx && catalogueIdx < lookupIdx);
    }

    /** In-field rows cover the whole sequence, while a fetched border object stays available only in the saved inventory. */
    @Test public void fieldInventoryOmitsBorderObjectsAndKeepsObjectsEnteringLater() throws Exception {
        var files = files();
        var wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var objects = predictions(c, wcs, files[0]);
        objects.endMillis = files[2].getObservationTimestamp() + files[2].getExposureDurationMillis() / 2;
        for (String name : List.of("Outside border object", "Entering later")) {
            var body = new SolarSystemObjects.Body(); body.name = name;
            for (long time : new long[]{objects.startMillis, objects.endMillis}) {
                double x = name.startsWith("Outside") ? 104 : 110 - 20 * (time - objects.startMillis) / (double) (objects.endMillis - objects.startMillis);
                var sky = wcs.pixelToSky(x, 50);
                var sample = new SolarSystemObjects.Sample(); sample.timeMillis = time;
                sample.ra = sky.getRaDegrees(); sample.dec = sky.getDecDegrees();
                body.samples.add(sample);
            }
            objects.bodies.add(body);
        }
        eu.startales.spacepixels.solarsystem.SolarSystemStore.save(folder.getRoot(), objects);
        File output = export(files, c, telemetry(), ReportInclusion.all());
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        assertFalse(html.contains("Outside border object"));
        assertTrue(html.contains("Entering later"));
        assertTrue(html.contains("Saved inventory entries without an in-field midpoint omitted from this table: 1"));
        assertTrue("the count is the tracks and faint movers", html.contains("Asteroids &amp; comets<span class='nav-count'>1</span>"));
        assertTrue(html.contains("<h3>Tracks and faint movers</h3>") && html.contains("<h3>Predicted objects in the field</h3>"));
        var data = JsonParser.parseString(Files.readString(output.toPath().resolve("report-data.json"))).getAsJsonObject();
        assertEquals(5, data.getAsJsonObject("knownSolarSystem").getAsJsonArray("bodies").size());
        assertTrue(data.toString().contains("Outside border object"));
    }

    /** Creates a tiny solved sequence whose RA crosses zero, without writing input images. */
    private FitsFileInformation[] files() {
        var files = new FitsFileInformation[3];
        for (int i = 0; i < files.length; i++) {
            var header = new HashMap<String, String>();
            header.put("DATE-OBS", "2026-10-01T00:0" + (i * 2) + ":00");
            header.put("EXPTIME", "120");
            header.put("SITELAT", "0"); header.put("SITELONG", "0");
            header.put("CTYPE1", "RA---TAN"); header.put("CTYPE2", "DEC--TAN");
            header.put("CRPIX1", "51"); header.put("CRPIX2", "51");
            header.put("CRVAL1", "0.00001"); header.put("CRVAL2", "0");
            header.put("CD1_1", "-0.000277777777778"); header.put("CD1_2", "0");
            header.put("CD2_1", "0"); header.put("CD2_2", "0.000277777777778");
            files[i] = new FitsFileInformation(new File(folder.getRoot(), "frame" + i + ".fit").toString(),
                    "frame" + i + ".fit", true, 100, 100, header);
        }
        return files;
    }

    /** Models one engine candidate with unavailable first-half and camera evidence, including its score cutout. */
    private static FaintMoverCandidate candidate(long time) {
        var c = new Gson().fromJson("{\"x\":50,\"y\":50,\"vx\":0.4,\"vy\":0,\"referenceTimeMillis\":" + time
                + ",\"score\":12,\"firstHalfScore\":\"NaN\",\"secondHalfScore\":8,\"stationaryScore\":2,"
                + "\"cameraScore\":\"-Infinity\",\"cutout\":" + new Gson().toJson(new float[31][31]) + "}", FaintMoverCandidate.class);
        c.cutout[15][15] = 12;
        return c;
    }

    /** Selects two nonadjacent original indices to catch kept-index renumbering mistakes. */
    private static FaintMoverSearchTelemetry telemetry() {
        var t = new FaintMoverSearchTelemetry();
        t.frames = 2; t.framesOutsideSession = 1; t.searchedFrameIndices = List.of(0, 2);
        t.fwhmPixels = 2.5; t.tiles = 2; t.tilesSearched = 1; t.candidates = 1;
        t.minSpeedPixelsPerMinute = 0.1; t.maxSpeedPixelsPerMinute = 1;
        return t;
    }

    /** Produces a report using only small synthetic arrays and captured metadata. */
    /**
     * Whether the exports even out their frames (on by default in the application); the checks of native samples turn
     * it off.
     */
    private boolean evenFrames = false;

    private File export(FitsFileInformation[] files, FaintMoverCandidate candidate, FaintMoverSearchTelemetry t,
                        ReportInclusion inclusion) throws Exception {
        List<short[][]> frames = new ArrayList<>();
        for (int i = 0; i < files.length; i++) {
            short[][] pixels = new short[100][100];
            for (int y = 0; y < 100; y++) for (int x = 0; x < 100; x++) pixels[y][x] = (short) (-32000 + (x * y) % 100);
            frames.add(pixels);
        }
        var telemetry = new PipelineTelemetry();
        telemetry.totalFramesLoaded = files.length; telemetry.totalFramesKept = files.length;
        // The engine keeps the short-trail search's candidates and telemetry apart from the point-like search's.
        boolean trailed = t != null && t.trailScoring;
        if (trailed) telemetry.trailedFaintMoverSearchTelemetry = t; else telemetry.faintMoverSearchTelemetry = t;
        List<FaintMoverCandidate> candidates = candidate == null ? List.of() : List.of(candidate);
        var result = PipelineResult.builder().tracks(List.of()).telemetry(telemetry).masterStackData(frames.getFirst())
                .maximumStackData(frames.getFirst()).masterStars(List.of()).slowMoverCandidates(List.of())
                .anomalies(List.of()).allTransients(List.of()).unclassifiedTransients(List.of())
                .faintMoverCandidates(trailed ? List.of() : candidates)
                .trailedFaintMoverCandidates(trailed ? candidates : List.of()).build();
        var config = new DetectionConfig();
        config.faintMoverMode = trailed ? DetectionConfig.FAINT_MOVERS_TRAIL : DetectionConfig.FAINT_MOVERS_POINT;
        File output = folder.newFolder();
        ReportExporter.export(new ReportRequest(result, frames, files, output, config,
                ReportRunContext.capture(DetectionRunOptions.defaults().withVisualization(
                        eu.startales.spacepixels.config.VisualizationSettings.defaults().withEvenAnimationFrames(evenFrames)),
                        files), inclusion, null));
        return output;
    }

    /** Endpoint/rate agreement must not hide a discrepant prediction at another searched epoch. */
    @Test public void catalogueMatchChecksEverySearchedFittedEpoch() throws Exception {
        var files = files();
        var wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var objects = predictions(c, wcs, files[0]);
        var positions = new ArrayList<FaintMoverPresentation.Position>();
        long[] times = {objects.startMillis, c.referenceTimeMillis - 30_000, c.referenceTimeMillis, objects.endMillis};
        for (int i = 0; i < times.length; i++) {
            var point = c.positionAt(times[i]);
            positions.add(new FaintMoverPresentation.Position(i + 1, times[i], point[0], point[1], null, null));
        }
        assertEquals(2, FaintMoverPresentation.compare(c, wcs, objects, 2.5, positions,
                Math.hypot(100, 100), times[0], times[times.length - 1]).size());
        var body = objects.bodies.getFirst();
        body.samples.clear();
        for (int i = 0; i < times.length; i++) {
            var point = c.positionAt(times[i]);
            var sky = wcs.pixelToSky(point[0] + (i == 1 ? 10 : 0), point[1]);
            var sample = new SolarSystemObjects.Sample();
            sample.timeMillis = times[i]; sample.ra = sky.getRaDegrees(); sample.dec = sky.getDecDegrees();
            body.samples.add(sample);
        }
        var names = FaintMoverPresentation.compare(c, wcs, objects, 2.5, positions,
                Math.hypot(100, 100), times[0], times[times.length - 1]).stream().map(FaintMoverPresentation.Match::name).toList();
        assertEquals(List.of("Second comparison"), names);
    }

    /** A catalogue covering only the reference epoch cannot claim a checked full fitted path. */
    @Test public void partialPredictionTimesMakeFittedPathComparisonUnavailable() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var objects = predictions(c, WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader()), files[0]);
        objects.endMillis = c.referenceTimeMillis + 60_000;
        eu.startales.spacepixels.solarsystem.SolarSystemStore.save(folder.getRoot(), objects);
        File output = export(files, c, telemetry(), ReportInclusion.all());
        var data = JsonParser.parseString(Files.readString(output.toPath().resolve("report-data.json"))).getAsJsonObject();
        var entry = data.getAsJsonArray("faintMovers").get(0).getAsJsonObject();
        assertFalse(entry.get("catalogueComparisonAvailable").getAsBoolean());
        assertTrue(entry.getAsJsonArray("catalogueComparisons").isEmpty());
    }

    /** Compute provenance, phase timings and limits appear in both HTML and finite-checked JSON. */
    @Test public void computeProvenanceAndPhaseTimingsExportSafelyToHtmlAndJson() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var t = telemetry();
        t.coarsePath = "OpenCL";
        t.coarseDevice = "Test GPU <0>";
        t.coarseDriver = "591.97";
        t.openclVersion = "OpenCL 1.2";
        t.coarseReason = "Verified fast GPU";
        t.gpuSelfTest = "passed";
        t.gpuBenchmarkSpeedup = 18.4;
        t.cpuFallbackTiles = 1;
        t.maxMotionsApplied = 400_000;
        t.timeLimitSecondsApplied = 1800.0;
        t.prepMs = 1200;
        t.coarseMs = 3400;
        t.refineMs = 5600;
        t.exposureMinutes = 1.5;
        t.pointLikeMaxSpeedPixelsPerMinute = 3.3;
        t.trailFwhmAtMaxSpeed = 0.6;
        File output = export(files, c, t, ReportInclusion.all());
        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        String json = Files.readString(output.toPath().resolve("report-data.json"));
        assertFalse(json.contains("NaN"));
        assertFalse(json.contains("Infinity"));
        assertTrue(html.contains("First pass compute"));
        assertTrue(html.contains("Test GPU &lt;0&gt;"));
        assertTrue(html.contains("<dt>First pass</dt><dd>OpenCL (Test GPU &lt;0&gt;, 18.4×, 1 CPU fallback tiles)</dd>"));
        var search = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("faintMoverSearch");
        assertEquals("OpenCL", search.get("coarsePath").getAsString());
        assertEquals("Test GPU <0>", search.get("coarseDevice").getAsString());
        assertEquals("passed", search.get("gpuSelfTest").getAsString());
        assertEquals(18.4, search.get("gpuBenchmarkSpeedup").getAsDouble(), 1e-6);
        assertEquals(1, search.get("cpuFallbackTiles").getAsInt());
        assertEquals(400_000, search.get("maxMotionsApplied").getAsInt());
        assertEquals(3400, search.get("coarseMs").getAsLong());
    }

    /** Faint movers appear immediately after moving-object tracks and before streaks/events and slow movers. */
    @Test public void faintMoversAppearImmediatelyAfterMovingObjectTracks() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        File output = export(files, c, telemetry(), ReportInclusion.all());
        String html = Files.readString(output.toPath().resolve("detection_report.html"));

        int movingIdx = html.indexOf("<section id='moving-objects'>");
        int faintIdx = html.indexOf("<section id='faint-movers'>");
        int streaksIdx = html.indexOf("<section id='streaks-and-events'>");
        int slowIdx = html.indexOf("<section id='slow-movers'>");
        assertTrue(movingIdx > 0 && faintIdx > 0 && streaksIdx > 0 && slowIdx > 0);
        assertTrue("Faint movers must follow moving-object tracks", faintIdx > movingIdx);
        assertTrue("Faint movers must precede streaks & events", faintIdx < streaksIdx);
        assertTrue("Streaks & events must precede slow movers", streaksIdx < slowIdx);

        int navMoving = html.indexOf("href='#moving-objects'");
        int navFaint = html.indexOf("href='#faint-movers'");
        int navStreaks = html.indexOf("href='#streaks-and-events'");
        assertTrue(navMoving > 0 && navFaint > navMoving && navStreaks > navFaint);
    }

    /** Trailed faint movers (FT#) carry explicit trailed markers in JSON, HTML, review JS and identifications. */
    @Test public void trailedFaintMoverExportsDistinctKindBadgeAndTrailVector() throws Exception {
        var files = files();
        var c = candidate(files[0].getObservationTimestamp() + 60_000);
        var tree = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(c).getAsJsonObject();
        tree.addProperty("trailed", true);
        c = new Gson().fromJson(tree, FaintMoverCandidate.class);
        var t = telemetry();
        t.trailScoring = true;
        t.exposureMinutes = 2.0;
        File output = export(files, c, t, ReportInclusion.all());

        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        String json = Files.readString(output.toPath().resolve("report-data.json"));
        assertTrue(html.contains("<h2>Trailed faint mover candidates (experimental)</h2>"));
        assertTrue(html.contains("Trailed faint mover FT1 · Unverified"));
        assertTrue(html.contains("<section id='trailed-faint-movers'>"));
        assertTrue(html.contains("href='trailed_faint_movers/trailed_faint_movers.csv'"));
        assertTrue(html.contains("Short trail ·"));
        assertTrue(html.contains("Trail / mean exposure"));
        assertTrue(html.contains("Whole-session line-filtered shift stack"));

        var data = JsonParser.parseString(json).getAsJsonObject();
        assertFalse("no point-like search in a trail-only run", data.has("faintMovers"));
        var entry = data.getAsJsonArray("trailedFaintMovers").get(0).getAsJsonObject();
        assertEquals("FT1", entry.get("id").getAsString());
        assertTrue(entry.get("trailed").getAsBoolean());
        assertTrue(data.getAsJsonObject("trailedFaintMoverSearch").get("trailScoring").getAsBoolean());
        String viewJs = Files.readString(output.toPath().resolve("trailed_faint_movers/ft1_view.js"));
        var payload = JsonParser.parseString(viewJs.substring(viewJs.indexOf(',') + 1, viewJs.length() - 2)).getAsJsonObject();
        assertTrue(payload.get("trailed").getAsBoolean());
        assertTrue(payload.has("trailDx") && payload.has("trailDy"));
    }

    /** A run with both searches reports FM# and FT# side by side: two sections, two CSVs, both data keys. */
    @Test public void bothSearchesReportPointAndTrailedCandidatesApart() throws Exception {
        var files = files();
        var point = candidate(files[0].getObservationTimestamp() + 60_000);
        var tree = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(point).getAsJsonObject();
        tree.addProperty("trailed", true);
        var trailed = new Gson().fromJson(tree, FaintMoverCandidate.class);
        var trailTelemetry = telemetry();
        trailTelemetry.trailScoring = true;
        trailTelemetry.exposureMinutes = 2.0;

        List<short[][]> frames = new ArrayList<>();
        for (int i = 0; i < files.length; i++) frames.add(new short[100][100]);
        var telemetry = new PipelineTelemetry();
        telemetry.totalFramesLoaded = files.length; telemetry.totalFramesKept = files.length;
        telemetry.faintMoverSearchTelemetry = telemetry();
        telemetry.trailedFaintMoverSearchTelemetry = trailTelemetry;
        var result = PipelineResult.builder().tracks(List.of()).telemetry(telemetry).masterStackData(frames.getFirst())
                .maximumStackData(frames.getFirst()).masterStars(List.of()).slowMoverCandidates(List.of())
                .anomalies(List.of()).allTransients(List.of()).unclassifiedTransients(List.of())
                .faintMoverCandidates(List.of(point)).trailedFaintMoverCandidates(List.of(trailed)).build();
        var config = new DetectionConfig();
        config.faintMoverMode = DetectionConfig.FAINT_MOVERS_BOTH;
        File output = folder.newFolder();
        ReportExporter.export(new ReportRequest(result, frames, files, output, config,
                ReportRunContext.capture(DetectionRunOptions.defaults(), files), ReportInclusion.all(), null));

        String html = Files.readString(output.toPath().resolve("detection_report.html"));
        int faint = html.indexOf("<section id='faint-movers'>"), trail = html.indexOf("<section id='trailed-faint-movers'>");
        assertTrue("point section first, then the trailed one", faint > 0 && trail > faint);
        assertTrue(html.contains("href='#faint-movers'") && html.contains("href='#trailed-faint-movers'"));
        assertTrue(html.contains("Trailed faint mover FT1 · Unverified"));
        assertTrue(new File(output, "faint_movers/faint_movers.csv").isFile());
        assertTrue(new File(output, "trailed_faint_movers/trailed_faint_movers.csv").isFile());

        var data = JsonParser.parseString(Files.readString(output.toPath().resolve("report-data.json"))).getAsJsonObject();
        assertEquals("FM1", data.getAsJsonArray("faintMovers").get(0).getAsJsonObject().get("id").getAsString());
        assertEquals("FT1", data.getAsJsonArray("trailedFaintMovers").get(0).getAsJsonObject().get("id").getAsString());
        assertFalse("written only for the trail search", data.getAsJsonObject("faintMoverSearch").has("trailScoring"));
        assertTrue(data.getAsJsonObject("trailedFaintMoverSearch").get("trailScoring").getAsBoolean());
        assertTrue(data.getAsJsonObject("includedGroups").get("trailedFaintMovers").getAsBoolean());

        // Leaving the trailed group out keeps the point-like one.
        File without = folder.newFolder();
        ReportExporter.export(new ReportRequest(result, frames, files, without, config,
                ReportRunContext.capture(DetectionRunOptions.defaults(), files),
                new ReportInclusion(true, true, true, true, true, true, true, true, false), null));
        var partial = JsonParser.parseString(Files.readString(without.toPath().resolve("report-data.json"))).getAsJsonObject();
        assertEquals(1, partial.getAsJsonArray("faintMovers").size());
        assertEquals(0, partial.getAsJsonArray("trailedFaintMovers").size());
    }

    /**
     * A faint mover that enters the sensor mid-session has its off-sensor frames clipped from {@code fittedPositions}
     * while retaining synchronized residual diagnostics for the on-sensor frames.
     */
    @Test public void clipsOffSensorFittedPositionsWhileKeepingMatchedDiagnostics() throws Exception {
        var files = files();
        // Frame 1 is at t0, frame 2 at t0+60s, frame 3 at t0+120s (all 100x100 px).
        // Put the candidate off-sensor at frame 1 (x = -15) and on-sensor at frame 3 (x = 25).
        long mid1 = files[0].getObservationTimestamp() + Math.max(0, files[0].getExposureDurationMillis()) / 2;
        long mid3 = files[2].getObservationTimestamp() + Math.max(0, files[2].getExposureDurationMillis()) / 2;
        var base = candidate(mid3);
        var tree = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(base).getAsJsonObject();
        tree.addProperty("x", 25.0);
        tree.addProperty("y", 50.0);
        tree.addProperty("referenceTimeMillis", mid3);
        tree.addProperty("vx", 20.0); // 2 minutes earlier at frame 1 -> x = 25 - 40 = -15 (off-sensor)
        tree.addProperty("vy", 0.0);
        var d = new com.google.gson.JsonObject();
        d.addProperty("x", 0); d.addProperty("y", 48); d.addProperty("width", 3); d.addProperty("height", 3);
        d.addProperty("followsPath", false);
        var framesArr = new com.google.gson.JsonArray();
        for (int idx : new int[]{0, 2}) {
            var f = new com.google.gson.JsonObject();
            f.addProperty("sequenceIndex", idx);
            f.addProperty("midpointMillis", idx == 0 ? mid1 : mid3);
            f.addProperty("x", 0); f.addProperty("y", 48);
            f.addProperty("sampleX", idx == 0 ? -15 : 25); f.addProperty("sampleY", 50);
            f.addProperty("unmasked", idx == 2);
            f.addProperty("signal", idx == 2 ? 3.5f : 0f);
            var res = new com.google.gson.JsonArray();
            for (int k = 0; k < 9; k++) res.add(idx == 2 && k == 4 ? 3.5f : 0f);
            f.add("residual", res);
            framesArr.add(f);
        }
        d.add("frames", framesArr);
        tree.add("diagnostics", d);
        var c = new Gson().fromJson(tree, FaintMoverCandidate.class);

        File output = export(files, c, telemetry(), ReportInclusion.all());
        var data = JsonParser.parseString(Files.readString(output.toPath().resolve("report-data.json"))).getAsJsonObject();
        var fm = data.getAsJsonArray("faintMovers").get(0).getAsJsonObject();
        var fitted = fm.getAsJsonArray("fittedPositions");
        assertEquals("off-sensor frame 1 clipped, on-sensor frame 3 retained", 1, fitted.size());
        assertEquals(3, fitted.get(0).getAsJsonObject().get("frameNumber").getAsInt());
        var review = fm.getAsJsonObject("review");
        assertTrue("residual evidence remains available after clipping", !review.has("residualUnavailableReason")
                || review.get("residualUnavailableReason").isJsonNull());
        assertEquals(1, review.get("unmaskedFrames").getAsInt());
    }

    /** Builds ambiguous matching predictions and one deliberately incompatible motion using the same WCS. */
    private static SolarSystemObjects predictions(FaintMoverCandidate c, WcsCoordinateTransformer wcs, FitsFileInformation file) {
        var objects = new SolarSystemObjects();
        objects.field = SkyField.of(wcs, file.getSizeWidth(), file.getSizeHeight());
        objects.startMillis = c.referenceTimeMillis - 60_000; objects.endMillis = c.referenceTimeMillis + 240_000;
        objects.magnitudeLimit = 19;
        for (String name : List.of("First comparison", "Second comparison", "Wrong motion")) {
            var body = new SolarSystemObjects.Body(); body.name = name;
            for (long time : new long[]{objects.startMillis, objects.endMillis}) {
                double[] p = c.positionAt(time);
                if (name.equals("Wrong motion")) p[0] += (time - c.referenceTimeMillis) / 60_000.0;
                var sky = wcs.pixelToSky(p[0], p[1]);
                var sample = new SolarSystemObjects.Sample();
                sample.timeMillis = time; sample.ra = sky.getRaDegrees(); sample.dec = sky.getDecDegrees(); sample.magnitude = 18.5;
                body.samples.add(sample);
            }
            objects.bodies.add(body);
        }
        return objects;
    }
}
