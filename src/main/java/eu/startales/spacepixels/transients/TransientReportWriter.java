/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.report.SharedReportPage;
import eu.startales.spacepixels.util.BuildInfo;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.CloudPatches;
import io.github.ppissias.jtransient.fixedcamera.ConditionFlag;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.MotionModel;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;
import io.github.ppissias.jtransient.fixedcamera.StarShapeModel;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Writes the fixed-camera transient report: {@code transient_report.html} and its frame page
 * ({@link TransientReportPage}), {@code transients.json}, the style and script files, and the pictures. The event
 * cut-outs and full-size frames are saved without marks, so that nothing hides an event; the pages draw the outlines
 * over them. All generated files replace earlier ones only when complete.
 */
final class TransientReportWriter {
    static final String SUGGESTED_EXCLUSIONS_FILE = "suggested_excluded_areas.json";
    /** The middle frame without marks, the background of the report's map. */
    private static final String REFERENCE_FRAME = "reference_frame.jpg";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    private TransientReportWriter() {
    }

    /**
     * Writes all output files into the result's output folder.
     *
     * @param result run result
     * @param progress progress sink or null
     * @throws IOException when a file cannot be read or written
     */
    static void write(TransientRunResult result, TransientProgress progress) throws IOException {
        File outDir = result.outputFolder;
        Files.createDirectories(outDir.toPath());
        if (result.inventory == null || result.screening == null) return;
        List<TransientEventView> views = TransientEventView.of(result);
        Map<Integer, String> frameViews = new LinkedHashMap<>();
        Map<Integer, String> frameThumbs = new LinkedHashMap<>();
        File framesDir = new File(outDir, "frames");
        File eventsDir = new File(outDir, "events");
        deleteGeneratedDirs(framesDir, eventsDir);
        if (!result.screenOnly && !views.isEmpty()) {
            Files.createDirectories(framesDir.toPath());
            Files.createDirectories(eventsDir.toPath());
            writeEventPictures(result, views, eventsDir, progress);
            writeFrameViews(result, views, framesDir, frameViews, frameThumbs, progress);
            for (TransientEventView v : views) {
                v.frameView = frameViews.get(v.pictureFrame);
                v.frameThumb = frameThumbs.get(v.pictureFrame);
            }
        }
        String starMotionImage = null;
        String masksImage = null;
        String mapImage = null;
        String referenceImage = null;
        if (!result.inventory.frames.isEmpty()) {
            int refIndex = result.inventory.frames.size() / 2;
            TransientFrameInfo refInfo = result.inventory.frames.get(refIndex);
            try {
                short[][] refGray = TransientImageReader.readGray(refInfo);
                double[] levels = TransientImageRenderer.stretchLevels(refGray);
                TransientImageRenderer.writeJpeg(new File(outDir, REFERENCE_FRAME).toPath(),
                        TransientImageRenderer.renderGray(refGray, levels[0], levels[1]), 0.9f);
                referenceImage = REFERENCE_FRAME;
                SegmentModel refSeg = result.screening.segmentFor(refIndex);
                if (refSeg != null) {
                    BufferedImage motion = TransientImageRenderer.renderStarPaths(refGray, levels[0], levels[1],
                            refSeg, 300.0);
                    TransientImageRenderer.writePng(new File(outDir, "star_motion.png").toPath(), motion);
                    starMotionImage = "star_motion.png";
                    BufferedImage masks = TransientImageRenderer.renderMasks(refGray, levels[0], levels[1],
                            refSeg.foregroundMask, refSeg.hotPixelMask, excludedArray(result), refSeg.width,
                            refSeg.height);
                    TransientImageRenderer.writePng(new File(outDir, "masks.png").toPath(), masks);
                    masksImage = "masks.png";
                }
                if (!result.screenOnly && !views.isEmpty()) {
                    BufferedImage map = TransientImageRenderer.renderWithEvents(refGray, levels[0], levels[1], views,
                            EventOutline.margin(refInfo.width, 1400));
                    map = TransientImageRenderer.scaleToWidth(map, 1400);
                    TransientImageRenderer.writePng(new File(outDir, "events_map.png").toPath(), map);
                    mapImage = "events_map.png";
                }
            } catch (IOException failure) {
                if (progress != null) progress.accept("Reference frame picture skipped: " + failure.getMessage());
            }
        }
        writeSuggestedExclusions(result);
        String json = buildJson(result, views, frameViews, frameThumbs, starMotionImage, masksImage, mapImage,
                referenceImage);
        publish(result.jsonFile, json);
        publish(new File(outDir, TransientReportPage.STYLE_FILE),
                SharedReportPage.style(resource("transient-report.css")));
        publish(new File(outDir, TransientReportPage.SCRIPT_FILE),
                SharedReportPage.script("transient-report.js", resource("transient-report.js")));
        File framePage = new File(outDir, TransientReportPage.FRAME_PAGE);
        if (frameViews.isEmpty()) Files.deleteIfExists(framePage.toPath());
        else publish(framePage, TransientReportPage.framePage(result, views, frameViews));
        publish(result.reportFile, TransientReportPage.report(result, views, frameViews,
                new TransientReportPage.Pictures(referenceImage, mapImage, starMotionImage, masksImage)));
    }

    /** Writes a text file, replacing an earlier one only when complete. */
    private static void publish(File file, String text) throws IOException {
        try (StagedFile staged = new StagedFile(file)) {
            staged.writeString(text);
            staged.publish();
        }
    }

    /** Deletes only the generated picture folders so a rerun does not leave stale files. */
    private static void deleteGeneratedDirs(File... dirs) throws IOException {
        for (File dir : dirs) {
            if (dir == null || !dir.isDirectory()) continue;
            try (var walk = Files.walk(dir.toPath())) {
                List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
                for (Path p : paths) Files.deleteIfExists(p);
            }
        }
    }

    /** Renders the before, event and after cut-outs of every event: the first half of the report's progress. */
    private static void writeEventPictures(TransientRunResult result, List<TransientEventView> views,
                                           File eventsDir, TransientProgress progress) throws IOException {
        List<TransientFrameInfo> infos = result.inventory.frames;
        Map<Integer, short[][]> grayCache = new LinkedHashMap<>(8, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, short[][]> eldest) {
                return size() > 4;
            }
        };
        Map<Integer, BufferedImage> colorCache = new LinkedHashMap<>(4, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, BufferedImage> eldest) {
                return size() > 3;
            }
        };
        RunPreviewSink pictures = RunPreviewScope.currentSink();
        int done = 0;
        for (TransientEventView v : views) {
            CancellationScope.check();
            progress.step(done++, 2 * views.size());
            progress.refresh();
            CameraEvent e = v.event;
            int pf = v.pictureFrame;
            if (pf < 0 || pf >= infos.size()) continue;
            TransientFrameInfo info = infos.get(pf);
            short[][] target = gray(grayCache, infos, pf);
            double[] levels = TransientImageRenderer.stretchLevels(target);
            int[] rect = TransientImageRenderer.cutoutRect(v.picture, info.width, info.height);
            String base = String.format(Locale.ROOT, "e%04d", v.number);
            v.eventImage = "events/" + base + "_event.png";
            v.cutout = rect;
            BufferedImage eventCrop = TransientImageRenderer.renderCrop(target, rect, levels[0], levels[1]);
            TransientImageRenderer.writePng(new File(eventsDir, base + "_event.png").toPath(), eventCrop);
            TransientLivePictures.offerImage(pictures, TransientImageRenderer.withOutline(eventCrop, rect, v), "Writing the report · " + v.id + " of "
                    + views.size() + " · frame " + (pf + 1) + " · " + TransientEventView.categoryLabel(e));
            if (pf > 0) {
                short[][] before = gray(grayCache, infos, pf - 1);
                v.beforeImage = "events/" + base + "_before.png";
                TransientImageRenderer.writePng(new File(eventsDir, base + "_before.png").toPath(),
                        TransientImageRenderer.renderCrop(before, rect, levels[0], levels[1]));
            }
            if (pf + 1 < infos.size()) {
                short[][] after = gray(grayCache, infos, pf + 1);
                v.afterImage = "events/" + base + "_after.png";
                TransientImageRenderer.writePng(new File(eventsDir, base + "_after.png").toPath(),
                        TransientImageRenderer.renderCrop(after, rect, levels[0], levels[1]));
            }
            if ("FITS".equals(info.format)) continue;
            try {
                BufferedImage color = colorCache.get(pf);
                if (color == null) {
                    color = TransientImageReader.readColor(info.file);
                    colorCache.put(pf, color);
                }
                v.colour = color.getWidth() == info.width && color.getHeight() == info.height
                        ? TransientImageRenderer.colourAt(color, v.picture.x, v.picture.y) : null;
            } catch (IOException ignored) {
                v.colour = null;
            }
        }
    }

    /** Loads a gray frame through a small LRU cache. */
    private static short[][] gray(Map<Integer, short[][]> cache, List<TransientFrameInfo> infos, int index)
            throws IOException {
        short[][] g = cache.get(index);
        if (g == null) {
            g = TransientImageReader.readGray(infos.get(index));
            cache.put(index, g);
        }
        return g;
    }

    /** Renders full-size and thumbnail views for every frame with an active event: the second half of the progress. */
    private static void writeFrameViews(TransientRunResult result, List<TransientEventView> views, File framesDir,
                                        Map<Integer, String> frameViews, Map<Integer, String> frameThumbs,
                                        TransientProgress progress)
            throws IOException {
        List<TransientFrameInfo> infos = result.inventory.frames;
        java.util.TreeSet<Integer> frames = new java.util.TreeSet<>();
        for (TransientEventView v : views) for (int fi : v.event.frameIndices) frames.add(fi);
        int done = 0;
        for (int fi : frames) {
            CancellationScope.check();
            progress.step(frames.size() + done++, 2 * frames.size());
            progress.refresh();
            if (fi < 0 || fi >= infos.size()) continue;
            TransientFrameInfo info = infos.get(fi);
            short[][] gray = TransientImageReader.readGray(info);
            double[] levels = TransientImageRenderer.stretchLevels(gray);
            BufferedImage full = TransientImageRenderer.renderGray(gray, levels[0], levels[1]);
            String viewName = String.format(Locale.ROOT, "frames/view_%05d.jpg", fi);
            TransientImageRenderer.writeJpeg(new File(result.outputFolder, viewName).toPath(), full, 0.9f);
            frameViews.put(fi, viewName);
            BufferedImage thumb = TransientImageRenderer.scaleToWidth(full, 520);
            String thumbName = String.format(Locale.ROOT, "frames/thumb_%05d.jpg", fi);
            TransientImageRenderer.writeJpeg(new File(result.outputFolder, thumbName).toPath(), thumb, 0.85f);
            frameThumbs.put(fi, thumbName);
        }
    }

    /** Returns excluded rectangles as int[][]. */
    private static int[][] excludedArray(TransientRunResult result) {
        int[][] out = new int[result.excludedAreas.size()][];
        for (int i = 0; i < out.length; i++) out[i] = result.excludedAreas.get(i);
        return out;
    }

    /** Writes the suggested excluded areas, with what each would take out of this report; never applied. */
    private static void writeSuggestedExclusions(TransientRunResult r) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        int width = 0, height = 0;
        if (r.inventory != null && !r.inventory.frames.isEmpty()) {
            width = r.inventory.frames.get(0).width;
            height = r.inventory.frames.get(0).height;
        }
        root.put("width", width);
        root.put("height", height);
        List<Map<String, Object>> areas = new ArrayList<>();
        for (TransientSuggestedAreas.Area area : r.suggestedAreas) {
            TransientConditions.PersistentPlace p = area.place();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("x", p.rect[0]); m.put("y", p.rect[1]); m.put("width", p.rect[2]); m.put("height", p.rect[3]);
            m.put("nullEvents", p.events);
            m.put("spanMinutes", round(p.spanMinutes));
            m.put("windows", p.bins);
            m.put("findings", area.findings());
            m.put("clearTrails", area.clearTrails());
            areas.add(m);
        }
        root.put("areas", areas);
        File file = r.suggestedExclusionsFile != null ? r.suggestedExclusionsFile
                : new File(r.outputFolder, SUGGESTED_EXCLUSIONS_FILE);
        try (StagedFile staged = new StagedFile(file)) {
            staged.writeString(GSON.toJson(root));
            staged.publish();
        }
        r.suggestedExclusionsFile = file;
    }

    /** Builds the JSON document. */
    private static String buildJson(TransientRunResult r, List<TransientEventView> views, Map<Integer, String> frameViews,
                                    Map<Integer, String> frameThumbs, String starMotionImage, String masksImage,
                                    String mapImage, String referenceImage) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", 1);
        root.put("command", "transients");
        root.put("version", BuildInfo.version("spacepixels"));
        root.put("complete", true);
        root.put("screenOnly", r.screenOnly);
        root.put("generatedAt", java.time.Instant.now().toString());
        root.put("folder", r.folder.getAbsolutePath());
        root.put("outputFolder", r.outputFolder.getAbsolutePath());
        root.put("reportFile", r.reportFile.getName());
        root.put("jsonFile", r.jsonFile.getName());
        root.put("clockOffsetSeconds", r.clockOffsetSeconds);
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("rollingWindowSeconds", r.settings.rollingWindowSeconds);
        settings.put("maxWindowFrames", r.settings.maxWindowFrames);
        settings.put("screeningReservoirFrames", r.settings.screeningReservoirFrames);
        settings.put("starDetectionSigma", r.settings.starDetectionSigma);
        settings.put("streaksEnabled", r.settings.streaksEnabled);
        settings.put("streakSigma", r.settings.streakSigma);
        settings.put("streakTracksEnabled", r.settings.streakTracksEnabled);
        settings.put("streakTrackSigma", r.settings.streakTrackSigma);
        settings.put("dottedTrailsEnabled", r.settings.dottedTrailsEnabled);
        settings.put("dottedTrailSigma", r.settings.dottedTrailSigma);
        settings.put("pointFlashesEnabled", r.settings.pointFlashesEnabled);
        settings.put("pointFlashSigma", r.settings.pointFlashSigma);
        settings.put("minStreakLengthPx", r.settings.minStreakLengthPx);
        settings.put("sourceMinPixels", r.settings.sourceMinPixels);
        settings.put("presenceFraction", r.settings.presenceFraction);
        settings.put("presenceFloorSigma", r.settings.presenceFloorSigma);
        settings.put("presenceMinMissingNeighbours", r.settings.presenceMinMissingNeighbours);
        settings.put("presenceNeighbourDistance", r.settings.presenceNeighbourDistance);
        settings.put("streakElongation", r.settings.streakElongation);
        settings.put("dottedTrailMinDots", r.settings.dottedTrailMinDots);
        settings.put("dottedSpacingTolerance", r.settings.dottedSpacingTolerance);
        settings.put("dotChanceTest", r.settings.dotChanceTest);
        settings.put("foregroundDilationPx", r.settings.foregroundDilationPx);
        settings.put("maxEventsPerFrame", r.settings.maxEventsPerFrame);
        root.put("settings", settings);

        Map<String, Object> frames = new LinkedHashMap<>();
        TransientInventory inv = r.inventory;
        frames.put("count", inv.frames.size());
        if (!inv.frames.isEmpty()) {
            frames.put("width", inv.frames.get(0).width);
            frames.put("height", inv.frames.get(0).height);
        }
        frames.put("formats", inv.formats);
        if (inv.rawDecoder != null) frames.put("rawDecoder", inv.rawDecoder);
        frames.put("skippedFiles", inv.skippedFiles);
        Map<String, Object> span = new LinkedHashMap<>();
        if (!inv.frames.isEmpty()) {
            span.put("start", inv.frames.get(0).timeText(r.clockOffsetSeconds));
            span.put("end", inv.frames.get(inv.frames.size() - 1).timeText(r.clockOffsetSeconds));
        }
        span.put("seconds", inv.spanSeconds);
        frames.put("timeSpan", span);
        frames.put("timeSources", inv.timeSourceCounts);
        Map<String, Object> cadence = new LinkedHashMap<>();
        cadence.put("medianSeconds", inv.medianCadenceSeconds);
        cadence.put("minSeconds", inv.minCadenceSeconds);
        cadence.put("maxSeconds", inv.maxCadenceSeconds);
        frames.put("cadence", cadence);
        List<Map<String, Object>> gaps = new ArrayList<>();
        for (double[] gap : inv.gaps) {
            int after = (int) gap[0];
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("afterFrame", after);
            if (after >= 0 && after < inv.frames.size()) g.put("afterFile", inv.frames.get(after).fileName);
            g.put("gapSeconds", gap[1]);
            gaps.add(g);
        }
        frames.put("gaps", gaps);
        frames.put("exposedFraction", inv.exposedFraction);
        frames.put("exposedPercent", round(inv.exposedFraction * 100.0));
        root.put("frames", frames);
        if (!inv.frames.isEmpty() && inv.frames.get(0).fitsScale != null) {
            root.put("fitsScale", inv.frames.get(0).fitsScale);
        }
        root.put("screening", screeningJson(r));
        List<Map<String, Object>> excluded = new ArrayList<>();
        for (int[] rect : r.excludedAreas) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("x", rect[0]);
            m.put("y", rect[1]);
            m.put("width", rect[2]);
            m.put("height", rect[3]);
            excluded.add(m);
        }
        root.put("excludedAreas", excluded);
        root.put("counts", new LinkedHashMap<>(r.countsSummary()));
        Map<String, Object> poor = new LinkedHashMap<>();
        poor.put("frames", countPoorFrames(r));
        poor.put("sharePercent", round(r.screening == null || r.inventory == null || r.inventory.frames.isEmpty()
                ? 0.0 : 100.0 * countPoorFrames(r) / r.inventory.frames.size()));
        poor.put("counts", new LinkedHashMap<>(r.poorConditionCountsSummary()));
        root.put("poorConditions", poor);
        root.put("highlights", TransientHighlights.select(views).stream().map(card -> Map.of(
                "title", card.title(), "reason", card.reason(), "cover", card.cover().id,
                "events", card.events().stream().map(v -> v.id).toList())).toList());
        if (r.savedCalibration != null) root.put("savedCalibration", r.savedCalibration);
        if (r.autoTune != null) root.put("autoTune", autoTuneJson(r.autoTune));
        if (r.savedAutoTune != null) {
            Map<String, Object> earlier = autoTuneJson(r.savedAutoTune.result());
            earlier.put("ranAt", r.savedAutoTune.ranAt());
            root.put("savedAutoTune", earlier);
        }
        root.put("suggestedExcludedAreas", r.suggestedExclusionsFile == null ? null : r.suggestedExclusionsFile.getName());
        List<Map<String, Object>> persistent = new ArrayList<>();
        for (TransientSuggestedAreas.Area area : r.suggestedAreas) {
            TransientConditions.PersistentPlace p = area.place();
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("x", round(p.x)); pm.put("y", round(p.y));
            pm.put("nullEvents", p.events); pm.put("spanMinutes", round(p.spanMinutes)); pm.put("windows", p.bins);
            pm.put("rectangle", List.of(p.rect[0], p.rect[1], p.rect[2], p.rect[3]));
            pm.put("findings", area.findings());
            pm.put("clearTrails", area.clearTrails());
            persistent.add(pm);
        }
        root.put("persistentPlaces", persistent);
        Map<String, Object> images = new LinkedHashMap<>();
        images.put("starMotion", starMotionImage);
        images.put("masks", masksImage);
        images.put("eventsMap", mapImage);
        images.put("referenceFrame", referenceImage);
        root.put("screeningImages", images);
        List<Map<String, Object>> eventFrames = new ArrayList<>();
        for (Map.Entry<Integer, List<CameraEvent>> entry : r.eventsByFrame().entrySet()) {
            int fi = entry.getKey();
            TransientFrameInfo info = inv.frames.get(fi);
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("frame", fi);
            fm.put("file", info.fileName);
            fm.put("time", info.timeText(r.clockOffsetSeconds));
            fm.put("timeSource", info.timeSource);
            fm.put("width", info.width);
            fm.put("height", info.height);
            List<Map<String, Object>> evs = new ArrayList<>();
            for (CameraEvent e : entry.getValue()) {
                TransientEventView v = findView(views, e);
                if (v != null) evs.add(eventJson(v, r));
            }
            fm.put("events", evs);
            eventFrames.add(fm);
        }
        root.put("eventFrames", eventFrames);
        return GSON.toJson(root);
    }

    /** Builds the screening section of JSON. */
    private static Map<String, Object> screeningJson(TransientRunResult r) {
        CameraScreeningResult sr = r.screening;
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> segments = new ArrayList<>();
        for (SegmentModel seg : sr.segments()) {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("firstFrame", seg.firstFrameIndex);
            sm.put("lastFrame", seg.lastFrameIndex);
            sm.put("width", seg.width);
            sm.put("height", seg.height);
            MotionModel m = seg.motionModel;
            if (m == null) {
                sm.put("motion", null);
            } else {
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("projection", m.projection.name().toLowerCase(Locale.ROOT));
                if (m.projection == MotionModel.Projection.RADIAL) mm.put("radialK3", round6(m.radialK3));
                mm.put("focalLengthPx", round4(m.focalLengthPx()));
                mm.put("centerX", round4(m.centerX));
                mm.put("centerY", round4(m.centerY));
                mm.put("poleAlphaRad", round6(m.poleAlpha));
                mm.put("poleBetaRad", round6(m.poleBeta));
                mm.put("fitRmsPx", round4(m.fitRmsPx));
                mm.put("fitMedianPx", round4(m.fitMedianPx));
                mm.put("fitMatches", m.fitMatches);
                mm.put("measuredRateRatio", round5(m.measuredRateRatio));
                mm.put("timeCheckMessage", m.timeCheckMessage);
                sm.put("motion", mm);
            }
            StarShapeModel shape = seg.starShapeModel;
            Map<String, Object> shapeMap = new LinkedHashMap<>();
            shapeMap.put("samples", shape.totalSamples());
            List<List<Double>> major = new ArrayList<>(), minor = new ArrayList<>(), elong = new ArrayList<>();
            for (int gy = 0; gy < StarShapeModel.GRID; gy++) {
                List<Double> mrow = new ArrayList<>(), nrow = new ArrayList<>(), erow = new ArrayList<>();
                for (int gx = 0; gx < StarShapeModel.GRID; gx++) {
                    double px = seg.width * (gx + 0.5) / StarShapeModel.GRID;
                    double py = seg.height * (gy + 0.5) / StarShapeModel.GRID;
                    mrow.add(round4(shape.typicalMajorFwhm(px, py, seg.width, seg.height)));
                    nrow.add(round4(shape.typicalMinorFwhm(px, py, seg.width, seg.height)));
                    erow.add(round4(shape.typicalElongation(px, py, seg.width, seg.height)));
                }
                major.add(mrow);
                minor.add(nrow);
                elong.add(erow);
            }
            shapeMap.put("majorFwhmGrid", major);
            shapeMap.put("minorFwhmGrid", minor);
            shapeMap.put("elongationGrid", elong);
            sm.put("starShape", shapeMap);
            List<List<Integer>> hotList = new ArrayList<>();
            int fgCount = 0;
            for (int y = 0; y < seg.height; y++) {
                for (int x = 0; x < seg.width; x++) {
                    if (seg.hotPixelMask[y][x]) hotList.add(List.of(x, y));
                    if (seg.foregroundMask[y][x]) fgCount++;
                }
            }
            sm.put("hotPixelCount", hotList.size());
            sm.put("hotPixels", hotList);
            sm.put("foregroundFraction", round4(fgCount / (double) (seg.width * seg.height)));
            sm.put("foregroundPercent", round(fgCount * 100.0 / (seg.width * seg.height)));
            segments.add(sm);
        }
        out.put("segments", segments);
        Map<String, Integer> flagCounts = new LinkedHashMap<>();
        for (ConditionFlag flag : ConditionFlag.values()) flagCounts.put(flag.name(), 0);
        for (int fi : r.cappedFrames) flagCounts.merge(ConditionFlag.TOO_MANY_EVENTS.name(), 1, Integer::sum);
        List<Map<String, Object>> flagged = new ArrayList<>();
        for (FrameCondition c : sr.conditions()) {
            Set<ConditionFlag> flags = java.util.EnumSet.noneOf(ConditionFlag.class);
            flags.addAll(c.flags);
            if (r.cappedFrames.contains(c.frameIndex)) flags.add(ConditionFlag.TOO_MANY_EVENTS);
            for (ConditionFlag f : flags) flagCounts.merge(f.name(), 1, Integer::sum);
            if (!flags.isEmpty()) {
                Map<String, Object> fm = new LinkedHashMap<>();
                fm.put("frame", c.frameIndex);
                if (c.frameIndex >= 0 && c.frameIndex < r.inventory.frames.size()) {
                    fm.put("file", r.inventory.frames.get(c.frameIndex).fileName);
                    fm.put("time", r.inventory.frames.get(c.frameIndex).timeText(r.clockOffsetSeconds));
                }
                List<String> names = new ArrayList<>();
                for (ConditionFlag f : flags) names.add(f.name());
                fm.put("flags", names);
                fm.put("skyMedian", round4(c.skyMedian));
                fm.put("skyNoise", round4(c.skyNoise));
                fm.put("starCount", c.starCount);
                if (c.cloudTiles != 0L) {
                    SegmentModel seg = sr.segmentFor(c.frameIndex);
                    List<int[]> tiles = new ArrayList<>();
                    for (int t = 0; t < CloudPatches.TILES; t++) {
                        if (c.isCloudTile(t) && seg != null) tiles.add(CloudPatches.tileRect(t, seg.width, seg.height));
                    }
                    fm.put("cloudTiles", tiles);
                }
                flagged.add(fm);
            }
        }
        out.put("conditionCounts", flagCounts);
        out.put("flaggedFrames", flagged);
        out.put("cappedFrames", new ArrayList<>(r.cappedFrames));
        return out;
    }

    /** Builds one event JSON object. */
    private static Map<String, Object> eventJson(TransientEventView v, TransientRunResult r) {
        CameraEvent e = v.event;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id);
        m.put("kind", e.kind.name());
        m.put("category", TransientEventView.categoryKey(e));
        m.put("poorConditions", v.poor);
        m.put("frameCount", e.frameIndices.length);
        m.put("matches", v.matches);
        List<Integer> frameIndices = new ArrayList<>();
        for (int fi : e.frameIndices) frameIndices.add(fi);
        m.put("frames", frameIndices);
        m.put("primaryFrame", v.primaryFrame);
        TransientFrameInfo info = v.primaryFrame >= 0 && v.primaryFrame < r.inventory.frames.size()
                ? r.inventory.frames.get(v.primaryFrame) : null;
        if (info != null) {
            m.put("file", info.fileName);
            m.put("time", info.timeText(r.clockOffsetSeconds));
            m.put("timeSource", info.timeSource);
        }
        m.put("x", round(e.x));
        m.put("y", round(e.y));
        m.put("start", point(e.x1, e.y1));
        m.put("end", point(e.x2, e.y2));
        m.put("lengthPx", round(e.length));
        m.put("angleRadians", round5(e.angleRadians));
        m.put("angleDegrees", round(Math.toDegrees(e.angleRadians)));
        m.put("peakSnr", round(e.peakSnr));
        m.put("dottedSpacingPx", round(e.dottedSpacingPx));
        m.put("sourceCount", e.sourceCount);
        m.put("starShaped", e.starShaped);
        m.put("reason", e.reason);
        m.put("review", TransientHighlights.description(v.picture));
        List<CameraEvent> spans = e.observations.isEmpty() ? List.of(e) : e.observations;
        m.put("observations", spans.stream().map(part -> {
            Map<String, Object> observation = new LinkedHashMap<>();
            observation.put("frame", part.firstFrameIndex);
            observation.put("kind", part.kind.name());
            observation.put("start", point(part.x1, part.y1));
            observation.put("end", point(part.x2, part.y2));
            observation.put("peakSnr", round(part.peakSnr));
            observation.put("evidence", part.evidence);
            return observation;
        }).toList());
        if (v.colour != null) {
            Map<String, Object> colour = new LinkedHashMap<>();
            colour.put("red", v.colour[0]);
            colour.put("green", v.colour[1]);
            colour.put("blue", v.colour[2]);
            m.put("colour", colour);
        } else {
            m.put("colour", null);
        }
        Map<String, Object> images = new LinkedHashMap<>();
        images.put("before", v.beforeImage);
        images.put("event", v.eventImage);
        images.put("after", v.afterImage);
        if (v.cutout != null) {
            Map<String, Object> cutout = new LinkedHashMap<>();
            cutout.put("x", v.cutout[0]);
            cutout.put("y", v.cutout[1]);
            cutout.put("width", v.cutout[2]);
            cutout.put("height", v.cutout[3]);
            images.put("cutout", cutout);
        } else {
            images.put("cutout", null);
        }
        images.put("frame", v.pictureFrame);
        images.put("frameView", v.frameView);
        images.put("frameThumbnail", v.frameThumb);
        m.put("images", images);
        return m;
    }

    /** Finds the view for an event instance. */
    private static TransientEventView findView(List<TransientEventView> views, CameraEvent e) {
        for (TransientEventView v : views) if (v.event == e) return v;
        return null;
    }

    /** Counts frames carrying a screening poor-condition flag. */
    static int countPoorFrames(TransientRunResult r) {
        if (r.inventory == null || r.screening == null) return 0;
        int n = 0;
        for (TransientFrameInfo f : r.inventory.frames) if (r.isPoorConditionFrame(f.index)) n++;
        return n;
    }

    /** Builds the JSON object for an Auto-Tune / sensitivity result. */
    private static Map<String, Object> autoTuneJson(TransientAutoTuneResult t) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("level", t.level == null ? null : t.level.name());
        out.put("sensitivityMeasured", t.sensitivityMeasured);
        out.put("pointTargetPerHour", t.level == null ? null : round4(t.pointTargetPerHour));
        out.put("totalFrames", t.totalFrames);
        out.put("poorConditionFrames", t.poorConditionFrames);
        out.put("poorConditionSharePercent", round(t.poorConditionShare * 100.0));
        out.put("sampledFrames", t.sampledFrames);
        out.put("sampledHours", round4(t.sampledHours));
        out.put("rejectedDirtyBlocks", t.rejectedDirtyBlocks);
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (TransientAutoTuneResult.Block b : t.blocks) {
            Map<String, Object> bm = new LinkedHashMap<>();
            bm.put("startFrame", b.startFrame);
            bm.put("endFrame", b.endFrame);
            bm.put("frameCount", b.frameCount);
            bm.put("hours", round4(b.hours));
            blocks.add(bm);
        }
        out.put("blocks", blocks);
        out.put("chosenThresholds", new LinkedHashMap<>(t.chosenSigmas));
        out.put("estimatedNullRatesPerHour", new LinkedHashMap<>(t.estimatedNullRates));
        out.put("measuredNullRatesPerHour", new LinkedHashMap<>(t.measuredNullRates));
        out.put("measuredNullCounts", new LinkedHashMap<>(t.measuredNullCounts));
        Map<String, Object> profiles = new LinkedHashMap<>();
        for (String level : t.profileSigmas.keySet()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("thresholds", new LinkedHashMap<>(t.profileSigmas.get(level)));
            pm.put("estimatedNullRatesPerHour", new LinkedHashMap<>(t.profileNullRates.get(level)));
            pm.put("targetsPerHour", new LinkedHashMap<>(t.profileTargets.get(level)));
            profiles.put(level, pm);
        }
        out.put("profiles", profiles);
        if (t.sensitivityMeasured) {
            Map<String, Object> sensitivity = new LinkedHashMap<>();
            for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("injected", new LinkedHashMap<>(t.injectionInjected.get(type)));
                sm.put("recovered", new LinkedHashMap<>(t.injectionRecovered.get(type)));
                Map<String, Double> fractions = new LinkedHashMap<>();
                for (Map.Entry<String, Double> e : t.injectionRecoveredFraction.get(type).entrySet()) {
                    fractions.put(e.getKey(), round4(e.getValue()));
                }
                sm.put("recoveredFraction", fractions);
                Map<String, Object> ci = new LinkedHashMap<>();
                for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                    String key = String.format(Locale.ROOT, "%.0f", amp);
                    ci.put(key, List.of(round4(t.injectionCi90Low.get(type).get(key)),
                            round4(t.injectionCi90High.get(type).get(key))));
                }
                sm.put("confidenceInterval90", ci);
                sm.put("mergedWithReal", new LinkedHashMap<>(t.injectionMergedWithReal.get(type)));
                sm.put("wrongKind", new LinkedHashMap<>(t.injectionWrongKind.get(type)));
                sm.put("missed", new LinkedHashMap<>(t.injectionMissed.get(type)));
                sensitivity.put(type, sm);
            }
            out.put("sensitivity", sensitivity);
            out.put("recovery50Sigma", new LinkedHashMap<>(t.recovery50));
            out.put("recovery90Sigma", new LinkedHashMap<>(t.recovery90));
        } else {
            out.put("sensitivity", null);
            out.put("recovery50Sigma", null);
            out.put("recovery90Sigma", null);
        }
        out.put("notes", new ArrayList<>(t.notes));
        return out;
    }

    /** Rounds a value for JSON. */
    private static Double round(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return Math.round(value * 100.0) / 100.0;
    }

    /** Rounds to four decimals. */
    private static Double round4(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return Math.round(value * 10000.0) / 10000.0;
    }

    /** Rounds to five decimals. */
    private static Double round5(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return Math.round(value * 100000.0) / 100000.0;
    }

    /** Rounds to six decimals. */
    private static Double round6(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return Math.round(value * 1000000.0) / 1000000.0;
    }

    /** Builds a point map. */
    private static Map<String, Object> point(double x, double y) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", round(x));
        m.put("y", round(y));
        return m;
    }

    /** Reads a bundled resource as UTF-8 text. */
    private static String resource(String name) throws IOException {
        try (InputStream in = TransientReportWriter.class.getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("Missing report resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
