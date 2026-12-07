package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.engine.PipelineResult;
import eu.startales.spacepixels.config.VisualizationSettings;
import io.github.ppissias.jtransient.model.AnomalyDetection;
import io.github.ppissias.jtransient.model.AnomalyType;
import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Pixel;
import io.github.ppissias.jtransient.model.Track;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.Assert.*;
import eu.startales.spacepixels.report.lookup.AstrometryIdentificationHtmlBuilder;
import eu.startales.spacepixels.report.lookup.SatCheckerQueryTargetFactory;

public class AnomalySectionWriterTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final long START = Instant.parse("2026-10-01T00:00:00Z").toEpochMilli();

    @Test public void satelliteQueryCoversTheWholeExposureIncludingFractionalSecondsAndFitsFallback() throws Exception {
        var context = context(5, 2, AnomalyType.PEAK_SIGMA, files -> {
            var h = new HashMap<>(files[2].getFitsHeader());
            h.put("EXPTIME", "120.25");
            files[2] = files[2].withFitsHeader(h);
        });
        var point = context.anomalies.get(0).object;
        point.timestamp = -1;
        point.exposureDuration = -1;
        var target = SatCheckerQueryTargetFactory.buildAnomalySatCheckerQueryTarget(context.astrometryContext, point);
        assertNotNull(target);
        assertEquals(START + 240_000, target.startTimestampMillis);
        assertEquals(START + 360_250, target.endTimestampMillis);
        assertEquals(121, target.durationSeconds);
        String html = render(context);
        String url = lookupUrl(html);
        assertTrue(url, url.contains("duration=121&"));
        double midpointJd = Double.parseDouble(url.split("mid_obs_time_jd=")[1].split("&")[0]);
        double actualMidpoint = (midpointJd - 2440587.5) * 86400000.0;
        double padding = target.durationSeconds * 1000 / 2.0;
        assertTrue(actualMidpoint - padding <= target.startTimestampMillis);
        assertTrue(actualMidpoint + padding >= target.endTimestampMillis);
        assertTrue(html.contains("00:06:00.250 UTC"));
        assertTrue(html.contains("anomaly_1_satchecker_results.json"));
    }

    @Test public void interactiveSkyViewerLinksIncludeStellariumWebAndLocal() throws Exception {
        var context = context(3, 1, AnomalyType.PEAK_SIGMA);
        String html = render(context);
        assertTrue(html.contains("Interactive sky viewers:"));
        assertTrue(html.contains("Stellarium Web (Alt/Az)"));
        assertTrue(html.contains("Stellarium Web (RA/Dec)"));
        assertTrue(html.contains("Stellarium Local"));
        assertTrue(html.contains("Stellarium Local Wide"));
        assertTrue(html.contains("Reference epoch for anomaly lookup"));
        assertTrue(html.contains("class='id-link stellarium-local-link'"));
        int skyViewers = html.indexOf("Interactive sky viewers:");
        int details = html.indexOf("<details class='foldable-streak-details anomaly-details'>");
        assertTrue(skyViewers > html.indexOf("Check satellites"));
        assertTrue(details > skyViewers);
    }

    @Test public void missingSatelliteMetadataExplainsWhatIsNeededWithoutInventingATimeWindow() throws Exception {
        var context = context(1, 0, AnomalyType.PEAK_SIGMA);
        var point = context.anomalies.get(0).object;
        var noWcs = new DetectionReportAstrometry.Context(context.fitsFiles, null, null, null, null, START);
        String html = AstrometryIdentificationHtmlBuilder.buildAnomalySatCheckerHtml(noWcs, point, "slot", "result.json");
        assertTrue(html.contains("plate-solve"));
        var noSite = new DetectionReportAstrometry.Context(context.fitsFiles,
                WcsSolutionResolver.resolveUncorrected(null, context.fitsFiles), null, null, null, START);
        html = AstrometryIdentificationHtmlBuilder.buildAnomalySatCheckerHtml(noSite, point, "slot", "result.json");
        assertTrue(html.contains("observing location"));
        context = context(1, 0, AnomalyType.PEAK_SIGMA, files -> {
            var h = new HashMap<>(files[0].getFitsHeader());
            h.remove("EXPTIME");
            files[0] = files[0].withFitsHeader(h);
        });
        point = context.anomalies.get(0).object;
        point.exposureDuration = -1;
        assertNull(SatCheckerQueryTargetFactory.buildAnomalySatCheckerQueryTarget(context.astrometryContext, point));
        html = render(context);
        assertTrue(html.contains("exposure length and sky position are required"));
        assertFalse(html.contains("data-provider='satchecker'"));
        assertTrue(html.contains("<dt>Exposure end</dt><dd>Unknown</dd>"));
        context = context(1, 0, AnomalyType.PEAK_SIGMA, files -> {
            var h = new HashMap<>(files[0].getFitsHeader());
            h.put("EXPTIME", "60");
            h.remove("DATE-OBS");
            files[0] = files[0].withFitsHeader(h);
        });
        point = context.anomalies.get(0).object;
        point.timestamp = -1;
        assertNull(SatCheckerQueryTargetFactory.buildAnomalySatCheckerQueryTarget(context.astrometryContext, point));
        assertTrue(render(context).contains("<dt>Exposure start</dt><dd>Unknown</dd>"));
    }

    @Test public void comparisonSkipsRejectedFramesAndUsesOneStretchWithoutChangingMeasurements() throws Exception {
        var telemetry = new PipelineTelemetry();
        for (int index : List.of(1, 3)) {
            var stat = new PipelineTelemetry.FrameQualityStat(); stat.frameIndex = index; stat.rejected = true;
            telemetry.frameQualityStats.add(stat);
        }
        var context = context(5, 2, AnomalyType.INTEGRATED_SIGMA, List.of(), 0, 3, telemetry);
        String measurements = new Gson().toJson(context.anomalies);
        var point = context.anomalies.get(0).object;
        var bounds = new TrackCropGeometry.CropBounds(point, context.settings.getTrackCropPadding(), context.frameDimensions());
        for (short[][] frame : context.rawFrames) frame[bounds.startY + 10][bounds.startX + 10] = (short) (1500 - 32768);
        String pixels = new Gson().toJson(context.rawFrames);
        String html = render(context);
        assertTrue(html.contains("Before, frame 1"));
        assertTrue(html.contains("After, frame 5"));
        assertFalse(html.contains("Before, frame 2"));
        assertFalse(html.contains("After, frame 4"));
        int commonColor = -1;
        for (String name : List.of("before", "detection", "after")) {
            var image = ImageIO.read(new File(context.exportDir, "anomalies/anomaly_1_" + name + ".png"));
            // The frames' skies differ by 500 ADU; evened out, each frame's sky looks the same.
            int color = image.getRGB((image.getWidth() - bounds.trackBoxWidth) / 2 + 20, 48 + 20);
            if (commonColor == -1) commonColor = color;
            else assertEquals("Each frame's own sky must look the same in the comparison", commonColor, color);
        }
        assertTrue(html.contains("Strong combined signal across the detected pixels"));
        int details = html.indexOf("<details class='foldable-streak-details anomaly-details'>");
        assertTrue(details > html.indexOf("Check satellites"));
        assertTrue(html.indexOf("Integrated sigma:") > details);
        assertTrue(html.indexOf("anomaly_1_shape.png") > details);
        assertFalse(html.contains("Optical Flashes"));
        assertEquals(measurements, new Gson().toJson(context.anomalies));
        assertEquals(pixels, new Gson().toJson(context.rawFrames));
        assertEquals(List.of(1, 3), context.data.rejectedFrames.stream().sorted().toList());
        try (var input = ImageIO.createImageInputStream(new File(context.exportDir, "anomalies/anomaly_1_context.gif"))) {
            var reader = ImageIO.getImageReadersByFormatName("gif").next();
            try { reader.setInput(input); assertEquals(3, reader.getNumImages(true)); }
            finally { reader.dispose(); }
        }
        assertTrue(new File(context.exportDir, "anomalies/anomaly_1_context.gif.poster.png").isFile());
    }

    @Test public void sequenceEdgesAndSingleFrameReportsLabelMissingNeighbours() throws Exception {
        for (int index : List.of(0, 2)) {
            String html = render(context(3, index, AnomalyType.PEAK_SIGMA));
            assertTrue(html.contains(index == 0 ? "No kept frame before" : "No kept frame after"));
            assertTrue(html.contains("Strong peak signal"));
        }
        String html = render(context(1, 0, null));
        assertTrue(html.contains("No kept frame before"));
        assertTrue(html.contains("No kept frame after"));
        assertTrue(html.contains("Retained by the single-frame detection checks"));
        assertTrue(html.contains("id='finding-a1'"));
    }

    @Test public void eventWhereATrackPredictsItsObjectIsMarkedAndLinkedToThatTrack() throws Exception {
        String html = render(context(5, 2, AnomalyType.PEAK_SIGMA, List.of(0, 1, 3, 4), 0, 3));
        assertTrue(html.contains("<a class='track-link-badge' href='#finding-t1'>Likely part of T1</a>"));
        assertTrue(html.contains("High probability: part of moving-object track <a href='#finding-t1'>T1</a>."));
        assertTrue(html.contains("T1 has no detection in frame 3. This event lies 0.0 px"));
        // The frame just after the track still qualifies; the prediction extends its last step.
        assertTrue(render(context(5, 4, AnomalyType.PEAK_SIGMA, List.of(0, 1, 2, 3), 0, 3)).contains("Likely part of T1"));
    }

    @Test public void eventIsNotMarkedWhenTheTrackHasThatFrameOrThePositionOrShapeDiffers() throws Exception {
        assertFalse(render(context(5, 2, AnomalyType.PEAK_SIGMA, List.of(0, 1, 2, 3, 4), 0, 3)).contains("track-link"));
        assertFalse(render(context(5, 2, AnomalyType.PEAK_SIGMA, List.of(0, 1, 3, 4), 4, 3)).contains("track-link"));
        assertFalse(render(context(5, 2, AnomalyType.PEAK_SIGMA, List.of(0, 1, 3, 4), 0, 7)).contains("track-link"));
        assertFalse(render(context(7, 6, AnomalyType.PEAK_SIGMA, List.of(0, 1, 2, 3), 0, 3)).contains("track-link"));
    }

    /** The mosaic holds the first anomalies in order; tiles link only to drawn cards, and every anomaly stays in the data. */
    @Test public void mosaicShowsTheFirstAnomaliesAndCardsFollowTheChosenCount() throws Exception {
        var context = manyAnomalies(12, ReportInclusion.all().withAnomalyCards(5));
        String html = render(context);
        File mosaic = new File(context.exportDir, ReportFiles.link(FindingCategory.ANOMALY, AnomalySectionWriter.MOSAIC_FILE));
        var picture = ImageIO.read(mosaic);
        assertEquals(8 * 130, picture.getWidth());
        assertEquals(2 * 130, picture.getHeight());
        assertEquals(5, html.split("class='detection-card anomaly-card'", -1).length - 1);
        assertTrue(html.contains("Cards are drawn for the first 5 of 12 single-frame anomalies"));
        String links = html.substring(html.indexOf("anomaly-mosaic-links"), html.indexOf("</div></div>", html.indexOf("anomaly-mosaic-links")));
        assertEquals(5, links.split("<a href='#", -1).length - 1);
        assertEquals(7, links.split("(no card drawn)", -1).length - 1);
        assertTrue(links.indexOf("title='A1, frame 1'") < links.indexOf("title='A2, frame 2'"));
        assertEquals(12, context.data.findings.stream().filter(f -> f.id().startsWith("A")).count());

        var none = manyAnomalies(3, ReportInclusion.all().withAnomalyCards(0));
        String noCards = render(none);
        assertFalse(noCards.contains("class='detection-card anomaly-card'"));
        assertTrue(noCards.contains("class='anomaly-mosaic'"));
        assertFalse(noCards.contains("<a href='#"));

        assertFalse(render(manyAnomalies(8, ReportInclusion.all())).contains("class='anomaly-mosaic'"));
    }

    /** {@code count} anomalies on a 3-frame session, strongest first, each in frame {@code index % 3}. */
    private DetectionReportContext manyAnomalies(int count, ReportInclusion inclusion) throws Exception {
        int frameCount = 3;
        FitsFileInformation[] files = new FitsFileInformation[frameCount];
        List<short[][]> frames = new ArrayList<>();
        for (int i = 0; i < frameCount; i++) {
            var h = new HashMap<String, String>();
            h.put("DATE-OBS", Instant.ofEpochMilli(START + i * 120_000L).toString()); h.put("EXPTIME", "120");
            files[i] = new FitsFileInformation(new File(temporary.getRoot(), "frame" + i + ".fit").toString(), "frame" + i + ".fit", true, 300, 200, h);
            short[][] pixels = new short[200][300];
            for (short[] row : pixels) Arrays.fill(row, (short) (1000 - 32768));
            frames.add(pixels);
        }
        List<AnomalyDetection> anomalies = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            var point = new DetectedObject(20 + 20 * (i % 13), 30 + 50 * (i / 13), 5000, 9);
            point.sourceFrameIndex = i % frameCount; point.sourceFilename = files[i % frameCount].getFileName();
            point.pixelArea = 9; point.peakSigma = 20; point.integratedSigma = 100 - i; point.majorExtent = 4; point.fwhm = 3;
            point.rawPixels = List.of(new Pixel((int) point.x, (int) point.y, 5000));
            frames.get(i % frameCount)[(int) point.y][(int) point.x] = (short) (9000 - 32768);
            anomalies.add(new AnomalyDetection(point, AnomalyType.PEAK_SIGMA));
        }
        return ReportContextFixtures.createWithOptions(eu.startales.spacepixels.config.DetectionRunOptions.defaults(), temporary.newFolder(),
                frames, files, new DetectionConfig(),
                PipelineResult.builder().masterStackData(frames.get(0)).masterVetoMask(new boolean[200][300]).anomalies(anomalies).build(),
                inclusion);
    }

    private String lookupUrl(String html) {
        var matcher = Pattern.compile("data-target='([^']+)'").matcher(html);
        assertTrue(matcher.find());
        return new String(Base64.getUrlDecoder().decode(matcher.group(1)), StandardCharsets.UTF_8);
    }

    private String render(DetectionReportContext context) throws Exception {
        StringWriter text = new StringWriter();
        AnomalySectionWriter.writeSection(new PrintWriter(text), context);
        return text.toString();
    }

    private DetectionReportContext context(int count, int event, AnomalyType type) throws Exception {
        return context(count, event, type, List.of(), 0, 3);
    }

    /**
     * A moving-object track crossing the event position at one pixel per frame in the given frames,
     * offset from the event by {@code offset} pixels, with detections of the given FWHM (the event's is 3).
     */
    private DetectionReportContext context(int count, int event, AnomalyType type,
                                           List<Integer> trackFrames, double offset, double trackFwhm) throws Exception {
        return context(count, event, type, trackFrames, offset, trackFwhm, null);
    }

    /** Captures metadata edits before creating the run context, as real report callers do. */
    private DetectionReportContext context(int count, int event, AnomalyType type,
            java.util.function.Consumer<FitsFileInformation[]> metadata) throws Exception {
        return context(count, event, type, List.of(), 0, 3, null, metadata);
    }

    /** Builds a report fixture with quality telemetry and ordinary metadata. */
    private DetectionReportContext context(int count, int event, AnomalyType type,
                                           List<Integer> trackFrames, double offset, double trackFwhm, PipelineTelemetry telemetry) throws Exception {
        return context(count, event, type, trackFrames, offset, trackFwhm, telemetry, files -> {});
    }

    /** Captures metadata and observer options before building the complete production report model. */
    private DetectionReportContext context(int count, int event, AnomalyType type,
                                           List<Integer> trackFrames, double offset, double trackFwhm, PipelineTelemetry telemetry, java.util.function.Consumer<FitsFileInformation[]> metadata) throws Exception {
        FitsFileInformation[] files = new FitsFileInformation[count];
        List<short[][]> frames = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            var h = new HashMap<String, String>();
            h.put("DATE-OBS", Instant.ofEpochMilli(START + i * 120_000L).toString()); h.put("EXPTIME", "120");
            h.put("CTYPE1", "RA---TAN"); h.put("CTYPE2", "DEC--TAN");
            h.put("CRPIX1", "80.5"); h.put("CRPIX2", "60.5"); h.put("CRVAL1", "150"); h.put("CRVAL2", "20");
            h.put("CD1_1", "-0.0004166667"); h.put("CD1_2", "0"); h.put("CD2_1", "0"); h.put("CD2_2", "0.0004166667");
            files[i] = new FitsFileInformation(new File(temporary.getRoot(), "frame" + i + ".fit").toString(), "frame" + i + ".fit", true, 160, 120, h);
            short[][] pixels = new short[120][160];
            for (short[] row : pixels) Arrays.fill(row, (short) (1000 + 500 * i - 32768));
            frames.add(pixels);
        }
        metadata.accept(files);
        frames.get(event)[60][80] = (short) (12000 - 32768);
        var point = new DetectedObject(80, 60, 10000, 9);
        point.sourceFrameIndex = event; point.sourceFilename = files[event].getFileName();
        point.timestamp = files[event].getObservationTimestamp(); point.exposureDuration = 120_000;
        point.pixelArea = 9; point.peakSigma = 25; point.integratedSigma = 40; point.elongation = 1.2; point.fwhm = 3;
        point.rawPixels = List.of(new Pixel(80, 60, 12000));
        JsonObject json = new JsonObject(); json.add("object", new Gson().toJsonTree(point));
        if (type != null) json.addProperty("type", type.name());
        var anomaly = new Gson().fromJson(json, AnomalyDetection.class);
        List<Track> tracks = new ArrayList<>();
        if (!trackFrames.isEmpty()) {
            var track = new Track();
            for (int frame : trackFrames) {
                var p = new DetectedObject(80 + (frame - event), 60 + offset, 10000, 9);
                p.sourceFrameIndex = frame; p.timestamp = files[frame].getObservationTimestamp(); p.exposureDuration = 120_000;
                p.pixelArea = 9; p.fwhm = trackFwhm;
                track.points.add(p);
            }
            tracks.add(track);
        }
        var options = new eu.startales.spacepixels.config.DetectionRunOptions("", "0", "0",
                VisualizationSettings.defaults().withAutoStretchBlackSigma(3).withAutoStretchWhiteSigma(10).withTrackCropPadding(90)
                .withTrackObjectCentricCropSize(100).withTargetCircleRadius(12).withTargetCircleStrokeWidth(1), 50);
        return ReportContextFixtures.createWithOptions(options,
                temporary.newFolder(),
                frames,
                files,
                new DetectionConfig(),
                PipelineResult.builder().telemetry(telemetry).masterStackData(frames.get(0)).masterVetoMask(new boolean[120][160]).anomalies(List.of(anomaly)).tracks(tracks).build());
    }
}
