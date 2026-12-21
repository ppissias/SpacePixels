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
import eu.startales.spacepixels.util.BuildInfo;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Writes the fixed-camera transient report: {@code transient_report.html}, {@code transients.json},
 * the stylesheet and the display, cut-out, overlay and map pictures the report references. All
 * generated files replace earlier ones only when complete.
 */
final class TransientReportWriter {
    static final String SUGGESTED_EXCLUSIONS_FILE = "suggested_excluded_areas.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    /** Per-event derived information used by both the HTML and JSON output. */
    private static final class EventView {
        int number;
        String id;
        CameraEvent event;
        int primaryFrame;
        final List<String> matches = new ArrayList<>();
        int[] colour;
        String beforeImage;
        String eventImage;
        String afterImage;
        String frameView;
        String frameThumb;
        boolean poor;
    }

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
        writeCss(new File(outDir, "transient_report.css"));
        if (result.inventory == null || result.screening == null) return;
        List<EventView> views = buildViews(result);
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
            for (EventView v : views) {
                v.frameView = frameViews.get(v.primaryFrame);
                v.frameThumb = frameThumbs.get(v.primaryFrame);
            }
        }
        String starMotionImage = null;
        String masksImage = null;
        String mapImage = null;
        if (!result.inventory.frames.isEmpty()) {
            int refIndex = result.inventory.frames.size() / 2;
            TransientFrameInfo refInfo = result.inventory.frames.get(refIndex);
            try {
                short[][] refGray = TransientImageReader.readGray(refInfo.pixelFile != null ? refInfo.pixelFile : refInfo.file);
                double[] levels = TransientImageRenderer.stretchLevels(refGray);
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
                    List<CameraEvent> allEvents = new ArrayList<>();
                    List<String> labels = new ArrayList<>();
                    List<Boolean> poor = new ArrayList<>();
                    for (EventView v : views) {
                        allEvents.add(v.event);
                        labels.add(v.poor ? v.id + " poor" : v.id);
                        poor.add(v.poor);
                    }
                    BufferedImage map = TransientImageRenderer.renderWithEvents(refGray, levels[0], levels[1],
                            allEvents, labels, true, poor);
                    map = TransientImageRenderer.scaleToWidth(map, 1400);
                    TransientImageRenderer.writePng(new File(outDir, "events_map.png").toPath(), map);
                    mapImage = "events_map.png";
                }
            } catch (IOException failure) {
                if (progress != null) progress.accept("Reference frame picture skipped: " + failure.getMessage());
            }
        }
        writeSuggestedExclusions(result);
        String json = buildJson(result, views, frameViews, frameThumbs, starMotionImage, masksImage, mapImage);
        try (StagedFile staged = new StagedFile(result.jsonFile)) {
            staged.writeString(json);
            staged.publish();
        }
        String html = buildHtml(result, views, frameViews, starMotionImage, masksImage, mapImage);
        try (StagedFile staged = new StagedFile(result.reportFile)) {
            staged.writeString(html);
            staged.publish();
        }
    }

    /** Builds the unique event list with ids and match descriptions. */
    private static List<EventView> buildViews(TransientRunResult result) {
        List<EventView> views = new ArrayList<>();
        int n = 1;
        for (CameraEvent e : result.events) {
            EventView v = new EventView();
            v.number = n;
            v.id = String.format(Locale.ROOT, "E%d", n);
            v.event = e;
            v.poor = result.isPoorConditionEvent(e);
            v.primaryFrame = e.firstFrameIndex;
            v.matches.addAll(matchesFor(e));
            views.add(v);
            n++;
        }
        return views;
    }

    /** Returns the report category label of an event. */
    private static String categoryLabel(CameraEvent e) {
        switch (e.kind) {
            case STREAK: return "Single-frame streak (meteor candidate)";
            case STREAK_TRACK: return "Multi-frame track (satellite candidate)";
            case DOTTED_TRAIL: return "Aircraft trail";
            case POINT_FLASH: return "Point flash";
            default: return e.kind.name();
        }
    }

    /** Returns the short category key used in JSON. */
    private static String categoryKey(CameraEvent e) {
        switch (e.kind) {
            case STREAK: return "single-frame-streak";
            case STREAK_TRACK: return "multi-frame-track";
            case DOTTED_TRAIL: return "aircraft-trail";
            case POINT_FLASH: return "point-flash";
            default: return e.kind.name().toLowerCase(Locale.ROOT);
        }
    }

    /** Returns the sign descriptions an event matches. */
    private static List<String> matchesFor(CameraEvent e) {
        List<String> out = new ArrayList<>();
        switch (e.kind) {
            case STREAK -> out.add("meteor candidate (single-frame streak)");
            case STREAK_TRACK -> out.add("satellite candidate (multi-frame track)");
            case DOTTED_TRAIL -> out.add(e.frameIndices.length > 1
                    ? "aircraft trail (dotted or beaded trail across consecutive frames)"
                    : "aircraft trail (dotted or beaded trail)");
            case POINT_FLASH -> {
                if (e.reason != null && e.reason.contains("sharper than local star")) {
                    out.add("cosmic ray or hot pixel (sharper than the local star)");
                } else {
                    out.add("point flash (star-shaped light absent from neighbouring frames)");
                }
            }
        }
        if (e.reason != null && e.reason.contains("longer than")) out.add("meteor-like long streak");
        return out;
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
    private static void writeEventPictures(TransientRunResult result, List<EventView> views,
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
        for (EventView v : views) {
            CancellationScope.check();
            progress.step(done++, 2 * views.size());
            progress.refresh();
            CameraEvent e = v.event;
            int pf = v.primaryFrame;
            if (pf < 0 || pf >= infos.size()) continue;
            TransientFrameInfo info = infos.get(pf);
            short[][] target = gray(grayCache, infos, pf);
            double[] levels = TransientImageRenderer.stretchLevels(target);
            int[] rect = TransientImageRenderer.cutoutRect(e, info.width, info.height);
            String base = String.format(Locale.ROOT, "e%04d", v.number);
            v.eventImage = "events/" + base + "_event.png";
            BufferedImage eventCrop = TransientImageRenderer.renderCrop(target, rect, levels[0], levels[1], e, v.id);
            TransientImageRenderer.writePng(new File(eventsDir, base + "_event.png").toPath(), eventCrop);
            TransientLivePictures.offerImage(pictures, eventCrop, "Writing the report · " + v.id + " of "
                    + views.size() + " · frame " + (pf + 1) + " · " + categoryLabel(e));
            if (pf > 0) {
                short[][] before = gray(grayCache, infos, pf - 1);
                v.beforeImage = "events/" + base + "_before.png";
                TransientImageRenderer.writePng(new File(eventsDir, base + "_before.png").toPath(),
                        TransientImageRenderer.renderCrop(before, rect, levels[0], levels[1], e, null));
            }
            if (pf + 1 < infos.size()) {
                short[][] after = gray(grayCache, infos, pf + 1);
                v.afterImage = "events/" + base + "_after.png";
                TransientImageRenderer.writePng(new File(eventsDir, base + "_after.png").toPath(),
                        TransientImageRenderer.renderCrop(after, rect, levels[0], levels[1], e, null));
            }
            try {
                BufferedImage color = colorCache.get(pf);
                if (color == null) {
                    color = TransientImageReader.readColor(info.file);
                    colorCache.put(pf, color);
                }
                v.colour = color.getWidth() == info.width && color.getHeight() == info.height
                        ? TransientImageRenderer.colourAt(color, e.x, e.y) : null;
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
            g = TransientImageReader.readGray(infos.get(index).pixelFile != null ? infos.get(index).pixelFile : infos.get(index).file);
            cache.put(index, g);
        }
        return g;
    }

    /** Renders full-size and thumbnail views for every frame with an active event: the second half of the progress. */
    private static void writeFrameViews(TransientRunResult result, List<EventView> views, File framesDir,
                                        Map<Integer, String> frameViews, Map<Integer, String> frameThumbs,
                                        TransientProgress progress)
            throws IOException {
        List<TransientFrameInfo> infos = result.inventory.frames;
        Map<Integer, List<CameraEvent>> byFrame = new LinkedHashMap<>();
        Map<Integer, List<String>> labelsByFrame = new LinkedHashMap<>();
        Map<Integer, List<Boolean>> poorByFrame = new LinkedHashMap<>();
        for (EventView v : views) {
            for (int fi : v.event.frameIndices) {
                byFrame.computeIfAbsent(fi, k -> new ArrayList<>()).add(v.event);
                labelsByFrame.computeIfAbsent(fi, k -> new ArrayList<>()).add(v.poor ? v.id + " poor" : v.id);
                poorByFrame.computeIfAbsent(fi, k -> new ArrayList<>()).add(v.poor);
            }
        }
        List<Integer> frames = new ArrayList<>(byFrame.keySet());
        Collections.sort(frames);
        int done = 0;
        for (int fi : frames) {
            CancellationScope.check();
            progress.step(frames.size() + done++, 2 * frames.size());
            progress.refresh();
            if (fi < 0 || fi >= infos.size()) continue;
            TransientFrameInfo info = infos.get(fi);
            short[][] gray = TransientImageReader.readGray(info.pixelFile != null ? info.pixelFile : info.file);
            double[] levels = TransientImageRenderer.stretchLevels(gray);
            BufferedImage full = TransientImageRenderer.renderWithEvents(gray, levels[0], levels[1],
                    byFrame.get(fi), labelsByFrame.get(fi), true, poorByFrame.get(fi));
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

    /** Writes suggested excluded areas (persistent null-event places plus 20 px margin); never applied. */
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
        for (TransientConditions.PersistentPlace p : r.suggestedPlaces) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("x", p.rect[0]); m.put("y", p.rect[1]); m.put("width", p.rect[2]); m.put("height", p.rect[3]);
            m.put("nullEvents", p.events);
            m.put("spanMinutes", round(p.spanMinutes));
            m.put("windows", p.bins);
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
    private static String buildJson(TransientRunResult r, List<EventView> views, Map<Integer, String> frameViews,
                                    Map<Integer, String> frameThumbs, String starMotionImage, String masksImage,
                                    String mapImage) {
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
        if (r.autoTune != null) root.put("autoTune", autoTuneJson(r.autoTune));
        root.put("suggestedExcludedAreas", r.suggestedExclusionsFile == null ? null : r.suggestedExclusionsFile.getName());
        List<Map<String, Object>> persistent = new ArrayList<>();
        for (TransientConditions.PersistentPlace p : r.suggestedPlaces) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("x", round(p.x)); pm.put("y", round(p.y));
            pm.put("nullEvents", p.events); pm.put("spanMinutes", round(p.spanMinutes)); pm.put("windows", p.bins);
            pm.put("rectangle", List.of(p.rect[0], p.rect[1], p.rect[2], p.rect[3]));
            persistent.add(pm);
        }
        root.put("persistentPlaces", persistent);
        Map<String, Object> images = new LinkedHashMap<>();
        images.put("starMotion", starMotionImage);
        images.put("masks", masksImage);
        images.put("eventsMap", mapImage);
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
                EventView v = findView(views, e);
                if (v != null) evs.add(eventJson(v, r, frameViews));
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
            Set<ConditionFlag> flags = new java.util.HashSet<>(c.flags);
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
                flagged.add(fm);
            }
        }
        out.put("conditionCounts", flagCounts);
        out.put("flaggedFrames", flagged);
        out.put("cappedFrames", new ArrayList<>(r.cappedFrames));
        return out;
    }

    /** Builds one event JSON object. */
    private static Map<String, Object> eventJson(EventView v, TransientRunResult r, Map<Integer, String> frameViews) {
        CameraEvent e = v.event;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id);
        m.put("kind", e.kind.name());
        m.put("category", categoryKey(e));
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
        images.put("frameView", frameViews.get(v.primaryFrame));
        images.put("frameThumbnail", v.frameThumb);
        m.put("images", images);
        return m;
    }

    /** Finds the view for an event instance. */
    private static EventView findView(List<EventView> views, CameraEvent e) {
        for (EventView v : views) if (v.event == e) return v;
        return null;
    }

    /** Appends one count table row. */
    private static void countRow(StringBuilder h, String group, String kind, int count) {
        h.append("<tr><td>").append(esc(group)).append("</td><td>").append(kind).append("</td><td>")
                .append(count).append("</td></tr>");
    }

    /** Formats one detection kind's switch and threshold for the general information table. */
    private static String kindSetting(boolean enabled, double sigma) {
        return String.format(Locale.ROOT, "%s; threshold %.1f sigma", enabled ? "on" : "off", sigma);
    }

    /** Counts frames carrying a screening poor-condition flag. */
    private static int countPoorFrames(TransientRunResult r) {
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

    /** Appends the suggested-exclusions section (never applied automatically). */
    private static void appendSuggestedExclusionsHtml(StringBuilder h, TransientRunResult r) {
        h.append("<section class='panel'><h2>Suggested exclusions</h2>");
        if (r.suggestedPlaces.isEmpty()) {
            h.append("<p class='note'>No place produced null events repeatedly through the night.</p></section>\n");
            return;
        }
        h.append("<p class='note'>False alarms repeat at these places. The boxes are suggestions only and have not been applied; ")
                .append("do not apply them blindly. Review each one first, because a persistent cloud bank or other real sky change ")
                .append("can also repeat in one place, and excluding it would hide its cloud flag (for example, the whole-night ")
                .append("cloud check can be lost if its worst frames sit inside a box). ")
                .append("The same rectangles are in <code>").append(SUGGESTED_EXCLUSIONS_FILE).append("</code> for <code>--exclude</code>.</p>")
                .append("<table><tr><th>#</th><th>x</th><th>y</th><th>width</th><th>height</th><th>Null events</th><th>Span (min)</th><th>5-min windows</th></tr>");
        int i = 1;
        for (TransientConditions.PersistentPlace p : r.suggestedPlaces) {
            h.append("<tr><td>").append(i++).append("</td><td>").append(p.rect[0]).append("</td><td>").append(p.rect[1])
                    .append("</td><td>").append(p.rect[2]).append("</td><td>").append(p.rect[3]).append("</td><td>")
                    .append(p.events).append("</td><td>").append(String.format(Locale.ROOT, "%.1f", p.spanMinutes))
                    .append("</td><td>").append(p.bins).append("</td></tr>");
        }
        h.append("</table></section>\n");
    }

    /** Appends the Auto-Tune / sensitivity section to the HTML report. */
    private static void appendAutoTuneHtml(StringBuilder h, TransientRunResult r) {
        TransientAutoTuneResult t = r.autoTune;
        if (t == null) return;
        boolean tuned = t.level != null;
        h.append("<section class='panel'><h2>").append(tuned ? "Auto-Tune" : "Sensitivity at fixed thresholds")
                .append("</h2><p>");
        if (tuned) {
            h.append(esc(t.level.displayName())).append(" profile; point-flash null target ")
                    .append(String.format(Locale.ROOT, "%.2f", t.pointTargetPerHour))
                    .append(" events/hour. ");
        } else {
            h.append("Auto-Tune off; sensitivity is measured at the configured thresholds. ");
        }
        h.append("Sampled ").append(t.sampledFrames).append(" clean frames (")
                .append(String.format(Locale.ROOT, "%.2f h", t.sampledHours)).append(") in ")
                .append(t.blocks.size()).append(" block(s); poor-condition frames in the night: ")
                .append(t.poorConditionFrames).append(" of ").append(t.totalFrames).append(" (")
                .append(String.format(Locale.ROOT, "%.1f %%", t.poorConditionShare * 100.0))
                .append("). Rejected dirty sample blocks: ").append(t.rejectedDirtyBlocks).append(".</p>");
        if (tuned) {
            h.append("<h3>Chosen thresholds and verification null rates</h3>")
                    .append("<table><tr><th>Kind</th><th>Target (/h)</th><th>Chosen (sigma)</th><th>Estimated null (/h)</th><th>Measured null (/h)</th><th>Measured null events</th></tr>");
            for (String kind : TransientAutoTuneResult.KINDS) {
                h.append("<tr><td>").append(kind).append("</td><td>")
                        .append(String.format(Locale.ROOT, "%.2f", t.profileTargets.get(t.level.name()).get(kind)))
                        .append("</td><td>").append(String.format(Locale.ROOT, "%.1f", t.chosenSigmas.get(kind)))
                        .append("</td><td>").append(String.format(Locale.ROOT, "%.2f", t.estimatedNullRates.get(kind)))
                        .append("</td><td>").append(String.format(Locale.ROOT, "%.2f", t.measuredNullRates.get(kind)))
                        .append("</td><td>").append(t.measuredNullCounts.get(kind)).append("</td></tr>");
            }
            h.append("</table>");
            h.append("<h3>Profiles (estimated null rates at chosen thresholds)</h3><table><tr><th>Level</th>");
            for (String kind : TransientAutoTuneResult.KINDS) h.append("<th>").append(kind).append("</th>");
            h.append("</tr>");
            for (String level : t.profileSigmas.keySet()) {
                h.append("<tr><td>").append(level).append("</td>");
                for (String kind : TransientAutoTuneResult.KINDS) {
                    h.append("<td>").append(String.format(Locale.ROOT, "%.1f sigma (%.2f/h)",
                            t.profileSigmas.get(level).get(kind), t.profileNullRates.get(level).get(kind)))
                            .append("</td>");
                }
                h.append("</tr>");
            }
            h.append("</table>");
        } else {
            h.append("<h3>Configured thresholds</h3><table><tr><th>Kind</th><th>Chosen (sigma)</th></tr>");
            for (String kind : TransientAutoTuneResult.KINDS) {
                h.append("<tr><td>").append(kind).append("</td><td>")
                        .append(String.format(Locale.ROOT, "%.1f", t.chosenSigmas.get(kind)))
                        .append("</td></tr>");
            }
            h.append("</table>");
        }
        if (!t.sensitivityMeasured) {
            h.append("<p class='note'>Sensitivity not measured (switched off).</p>");
        } else {
            h.append("<h3>Injected sensitivity (recovered / injected; fraction and 90 % binomial interval)</h3><table><tr><th>Type</th>");
            for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                h.append("<th>").append(String.format(Locale.ROOT, "%.0f sigma", amp)).append("</th>");
            }
            h.append("</tr>");
            for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
                h.append("<tr><td>").append(type).append("</td>");
                for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                    String key = String.format(Locale.ROOT, "%.0f", amp);
                    int inj = t.injectionInjected.get(type).getOrDefault(key, 0);
                    int rec = t.injectionRecovered.get(type).getOrDefault(key, 0);
                    double frac = t.injectionRecoveredFraction.get(type).getOrDefault(key, 0.0);
                    double lo = t.injectionCi90Low.get(type).getOrDefault(key, 0.0);
                    double hi = t.injectionCi90High.get(type).getOrDefault(key, 1.0);
                    h.append("<td>").append(rec).append(" / ").append(inj).append("<br>")
                            .append(String.format(Locale.ROOT, "%.1f %% (%.1f-%.1f %%)",
                                    frac * 100.0, lo * 100.0, hi * 100.0)).append("</td>");
                }
                h.append("</tr>");
            }
            h.append("</table>");
            h.append("<h3>Injection failures (merged with a real object / wrong kind / missed)</h3><table><tr><th>Type</th>");
            for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                h.append("<th>").append(String.format(Locale.ROOT, "%.0f sigma", amp)).append("</th>");
            }
            h.append("</tr>");
            for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
                h.append("<tr><td>").append(type).append("</td>");
                for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                    String key = String.format(Locale.ROOT, "%.0f", amp);
                    h.append("<td>").append(t.injectionMergedWithReal.get(type).getOrDefault(key, 0)).append(" / ")
                            .append(t.injectionWrongKind.get(type).getOrDefault(key, 0)).append(" / ")
                            .append(t.injectionMissed.get(type).getOrDefault(key, 0)).append("</td>");
                }
                h.append("</tr>");
            }
            h.append("</table>");
            h.append("<p class='note'>Recovery brightness (50% / 90%): ");
            for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
                h.append(esc(type)).append(" ").append(String.format(Locale.ROOT, "%.1f / %.1f sigma; ",
                        t.recovery50.get(type), t.recovery90.get(type)));
            }
            h.append("</p>");
        }
        if (!t.blocks.isEmpty()) {
            h.append("<h3>Sampled clean blocks</h3><table><tr><th>Start frame</th><th>End frame</th><th>Frames</th><th>Hours</th></tr>");
            for (TransientAutoTuneResult.Block b : t.blocks) {
                h.append("<tr><td>").append(b.startFrame).append("</td><td>").append(b.endFrame)
                        .append("</td><td>").append(b.frameCount).append("</td><td>")
                        .append(String.format(Locale.ROOT, "%.3f", b.hours)).append("</td></tr>");
            }
            h.append("</table>");
        }
        if (!t.notes.isEmpty()) {
            h.append("<ul>");
            for (String note : t.notes) h.append("<li>").append(esc(note)).append("</li>");
            h.append("</ul>");
        }
        h.append("</section>\n");
    }

    /** Builds the HTML report. */
    private static String buildHtml(TransientRunResult r, List<EventView> views, Map<Integer, String> frameViews,
                                    String starMotionImage, String masksImage, String mapImage) {
        StringBuilder h = new StringBuilder();
        h.append("<!doctype html>\n<html lang='en'><head><meta charset='utf-8'>")
                .append("<meta name='viewport' content='width=device-width,initial-scale=1'>")
                .append("<title>Fixed-camera transients</title>")
                .append("<link rel='stylesheet' href='transient_report.css'></head><body>\n");
        h.append("<h1>Fixed-camera transients</h1>\n");
        TransientInventory inv = r.inventory;
        List<EventView> mainViews = new ArrayList<>();
        List<EventView> poorViews = new ArrayList<>();
        Map<Integer, Integer> poorEventsByFrame = new LinkedHashMap<>();
        for (EventView v : views) {
            if (v.poor) {
                poorViews.add(v);
                for (int fi : v.event.frameIndices) {
                    if (r.isPoorConditionFrame(fi)) poorEventsByFrame.merge(fi, 1, Integer::sum);
                }
            } else {
                mainViews.add(v);
            }
        }
        h.append("<div class='metrics'>");
        metric(h, String.valueOf(inv.frames.size()), "Frames");
        metric(h, String.format(Locale.ROOT, "%.1f min", inv.spanSeconds / 60.0), "Time span");
        metric(h, String.format(Locale.ROOT, "%.2f s", inv.medianCadenceSeconds), "Median cadence");
        metric(h, String.valueOf(mainViews.size()), "Events");
        if (!poorViews.isEmpty()) metric(h, String.valueOf(poorViews.size()), "Poor-condition events");
        metric(h, String.format(Locale.ROOT, "%.1f %%", inv.exposedFraction * 100.0), "Exposed");
        h.append("</div>\n");

        h.append("<section class='panel'><h2>General information</h2><table>");
        row(h, "Folder", esc(r.folder.getAbsolutePath()));
        row(h, "Frames", inv.frames.size() + " (" + String.join(", ", inv.formats) + ")"
                + (inv.skippedFiles.isEmpty() ? "" : "; skipped " + inv.skippedFiles.size() + " other file"
                + (inv.skippedFiles.size() == 1 ? "" : "s")));
        if (!inv.frames.isEmpty()) {
            TransientFrameInfo f0 = inv.frames.get(0);
            row(h, "Frame size", f0.width + " x " + f0.height + " px");
            row(h, "Time span", esc(f0.timeText(r.clockOffsetSeconds)) + " to "
                    + esc(inv.frames.get(inv.frames.size() - 1).timeText(r.clockOffsetSeconds))
                    + String.format(Locale.ROOT, " (%.1f min)", inv.spanSeconds / 60.0));
        }
        row(h, "Where times came from", esc(inv.timeSourceCounts.toString()));
        if (inv.rawDecoder != null) row(h, "Camera RAW decoder", esc(inv.rawDecoder));
        if (r.clockOffsetSeconds != null) {
            row(h, "Clock offset", String.format(Locale.ROOT,
                    "%+.0f s east of UTC (times shown in UTC where from the camera clock)", r.clockOffsetSeconds));
        } else {
            row(h, "Clock offset", "none; times are shown as recorded");
        }
        row(h, "Cadence", String.format(Locale.ROOT, "median %.2f s (min %.2f s, max %.2f s)",
                inv.medianCadenceSeconds, inv.minCadenceSeconds, inv.maxCadenceSeconds));
        row(h, "Exposed fraction", String.format(Locale.ROOT,
                "%.1f %% of the elapsed span; events between exposures are missed", inv.exposedFraction * 100.0));
        row(h, "Streaks", kindSetting(r.settings.streaksEnabled, r.settings.streakSigma));
        row(h, "Streak tracks", kindSetting(r.settings.streakTracksEnabled, r.settings.streakTrackSigma));
        row(h, "Dotted trails", kindSetting(r.settings.dottedTrailsEnabled, r.settings.dottedTrailSigma));
        row(h, "Point flashes", kindSetting(r.settings.pointFlashesEnabled, r.settings.pointFlashSigma));
        row(h, "Minimum streak length", String.format(Locale.ROOT, "%.1f px (streaks and streak tracks)",
                r.settings.minStreakLengthPx));
        row(h, "Dots in a dotted trail", "at least " + r.settings.dottedTrailMinDots);
        row(h, "Chance test for dots", r.settings.dotChanceTest
                ? "on (dotted trails and dots joining a track must be unlikely by chance)" : "off");
        row(h, "Most events in a frame", r.settings.maxEventsPerFrame + " (a frame with more reports none)");
        if (r.autoTune != null && r.autoTune.level != null) {
            row(h, "Auto-Tune", r.autoTune.level.displayName() + "; point target "
                    + String.format(Locale.ROOT, "%.2f/h", r.autoTune.pointTargetPerHour) + "; sampled "
                    + r.autoTune.sampledFrames + " clean frames ("
                    + String.format(Locale.ROOT, "%.2f h", r.autoTune.sampledHours) + ")");
        } else {
            row(h, "Auto-Tune", "off");
        }
        row(h, "Detection sensitivity", r.autoTune != null && r.autoTune.sensitivityMeasured
                ? "measured on " + r.autoTune.sampledFrames + " clean frames"
                : "Sensitivity not measured (switched off)");
        row(h, "Poor conditions", String.format(Locale.ROOT, "%d of %d frames (%.1f %%) carry a screening flag",
                countPoorFrames(r), inv.frames.size(), inv.frames.isEmpty() ? 0.0
                        : 100.0 * countPoorFrames(r) / inv.frames.size()));
        row(h, "Frames changed", "never; the original files are only read");
        h.append("</table>");
        if (!inv.gaps.isEmpty()) {
            h.append("<h3>Gaps above 1.5 times the median cadence</h3><table><tr><th>After frame</th><th>File</th><th>Gap (s)</th></tr>");
            for (double[] g : inv.gaps) {
                int after = (int) g[0];
                h.append("<tr><td>").append(after + 1).append("</td><td>")
                        .append(esc(inv.frames.get(after).fileName)).append("</td><td>")
                        .append(String.format(Locale.ROOT, "%.1f", g[1])).append("</td></tr>");
            }
            h.append("</table>");
        }
        if (inv.skippedFiles.isEmpty()) {
            h.append("<p class='note'>No files were skipped.</p>");
        } else {
            h.append("<p class='note'>Skipped files: ").append(esc(String.join(", ", inv.skippedFiles))).append("</p>");
        }
        h.append("</section>\n");

        h.append("<section class='panel'><h2>Screening: segments, conditions, motion and masks</h2>");
        h.append("<table><tr><th>Segment</th><th>Frames</th><th>Motion model</th><th>Star shape</th><th>Masks</th></tr>");
        for (SegmentModel seg : r.screening.segments()) {
            MotionModel m = seg.motionModel;
            String motion = m == null ? "not fitted" : String.format(Locale.ROOT,
                    "f = %.1f px, centre (%.1f, %.1f), pole (%.4f, %.4f) rad, RMS %.3f px (median %.3f), %d matches, rate ratio %.4f%s",
                    m.focalLengthPx(), m.centerX, m.centerY, m.poleAlpha, m.poleBeta, m.fitRmsPx, m.fitMedianPx,
                    m.fitMatches, m.measuredRateRatio, m.timeCheckMessage.isEmpty() ? "" : " - " + m.timeCheckMessage);
            int hot = 0, fg = 0;
            for (boolean[] row : seg.hotPixelMask) for (boolean b : row) if (b) hot++;
            for (boolean[] row : seg.foregroundMask) for (boolean b : row) if (b) fg++;
            String shape = String.format(Locale.ROOT, "typical FWHM %.2f px, elongation %.2f (%d samples)",
                    seg.starShapeModel.typicalMajorFwhm(seg.width / 2.0, seg.height / 2.0, seg.width, seg.height),
                    seg.starShapeModel.typicalElongation(seg.width / 2.0, seg.height / 2.0, seg.width, seg.height),
                    seg.starShapeModel.totalSamples());
            String masks = String.format(Locale.ROOT, "hot %d px, foreground %.2f %%", hot,
                    fg * 100.0 / (seg.width * seg.height));
            h.append("<tr><td>").append(seg.firstFrameIndex).append(" - ").append(seg.lastFrameIndex)
                    .append("</td><td>").append(seg.lastFrameIndex - seg.firstFrameIndex + 1)
                    .append("</td><td>").append(esc(motion)).append("</td><td>").append(esc(shape))
                    .append("</td><td>").append(esc(masks)).append("</td></tr>");
        }
        h.append("</table>");
        Map<String, Integer> flagCounts = new LinkedHashMap<>();
        for (ConditionFlag flag : ConditionFlag.values()) flagCounts.put(flag.name(), 0);
        for (int fi : r.cappedFrames) flagCounts.merge(ConditionFlag.TOO_MANY_EVENTS.name(), 1, Integer::sum);
        List<FrameCondition> flagged = new ArrayList<>();
        for (FrameCondition c : r.screening.conditions()) {
            if (!c.flags.isEmpty() || r.cappedFrames.contains(c.frameIndex)) {
                flagged.add(c);
                for (ConditionFlag f : c.flags) flagCounts.merge(f.name(), 1, Integer::sum);
            }
        }
        h.append("<h3>Conditions timeline</h3><p>").append(esc(flagCounts.toString())).append("</p>");
        if (flagged.isEmpty()) {
            h.append("<p class='note'>No frame carried a condition flag.</p>");
        } else {
            h.append("<table><tr><th>Frame</th><th>File</th><th>Time</th><th>Flags</th><th>Poor-condition events</th><th>Sky</th><th>Noise</th><th>Stars</th></tr>");
            for (FrameCondition c : flagged) {
                List<String> flags = new ArrayList<>();
                for (ConditionFlag f : c.flags) flags.add(f.name());
                if (r.cappedFrames.contains(c.frameIndex)) flags.add(ConditionFlag.TOO_MANY_EVENTS.name());
                TransientFrameInfo info = c.frameIndex >= 0 && c.frameIndex < inv.frames.size()
                        ? inv.frames.get(c.frameIndex) : null;
                h.append("<tr><td>").append(c.frameIndex).append("</td><td>")
                        .append(info == null ? "" : esc(info.fileName)).append("</td><td>")
                        .append(info == null ? "" : esc(info.timeText(r.clockOffsetSeconds))).append("</td><td>")
                        .append(esc(String.join(", ", flags))).append("</td><td>")
                        .append(poorEventsByFrame.getOrDefault(c.frameIndex, 0)).append("</td><td>")
                        .append(String.format(Locale.ROOT, "%.2f", c.skyMedian)).append("</td><td>")
                        .append(String.format(Locale.ROOT, "%.2f", c.skyNoise)).append("</td><td>")
                        .append(c.starCount).append("</td></tr>");
            }
            h.append("</table>");
        }
        if (!r.excludedAreas.isEmpty()) {
            h.append("<h3>Excluded areas</h3><table><tr><th>#</th><th>x</th><th>y</th><th>width</th><th>height</th></tr>");
            for (int i = 0; i < r.excludedAreas.size(); i++) {
                int[] rect = r.excludedAreas.get(i);
                h.append("<tr><td>").append(i + 1).append("</td><td>").append(rect[0]).append("</td><td>")
                        .append(rect[1]).append("</td><td>").append(rect[2]).append("</td><td>")
                        .append(rect[3]).append("</td></tr>");
            }
            h.append("</table>");
        }
        if (starMotionImage != null) {
            h.append("<h3>Learned pole and star paths</h3><p class='note'>Arrows show the fitted star motion over 5 minutes from a grid of points on the middle frame.</p>")
                    .append("<a href='").append(starMotionImage).append("' target='_blank'><img class='wide' src='")
                    .append(starMotionImage).append("' alt='Star motion paths on a reference frame'></a>");
        }
        if (masksImage != null) {
            h.append("<h3>Foreground, hot pixels and excluded areas</h3><p class='note'>Green tint: foreground or user-excluded pixels; red marks: hot pixels; amber boxes: excluded rectangles.</p>")
                    .append("<a href='").append(masksImage).append("' target='_blank'><img class='wide' src='")
                    .append(masksImage).append("' alt='Foreground and hot-pixel masks'></a>");
        }
        h.append("<h3>Event counts</h3><table><tr><th>Group</th><th>Kind</th><th>Count</th></tr>");
        countRow(h, "Single-frame streaks (meteor candidates)", CameraEventKind.STREAK.name(),
                r.singleFrameStreakCount());
        countRow(h, "Multi-frame tracks (satellites)", CameraEventKind.STREAK_TRACK.name(), r.multiFrameTrackCount());
        int dotted = r.singleFrameDottedTrailCount() + r.multiFrameDottedTrailCount();
        countRow(h, "Aircraft trails (single-frame " + r.singleFrameDottedTrailCount() + ", multi-frame "
                + r.multiFrameDottedTrailCount() + ")", CameraEventKind.DOTTED_TRAIL.name(), dotted);
        countRow(h, "Point flashes", CameraEventKind.POINT_FLASH.name(), r.countsByKind().get(CameraEventKind.POINT_FLASH));
        h.append("<tr><td><b>Total</b></td><td></td><td><b>").append(mainViews.size()).append("</b></td></tr>");
        h.append("</table>");
        if (!poorViews.isEmpty()) {
            h.append("<p class='note'>Poor-condition events are counted separately below and are not included in these main counts. In the event map and frame views they are drawn in amber dashes and labelled poor.</p>");
        }
        h.append("</section>\n");

        long poorFramesCount = countPoorFrames(r);
        h.append("<section class='panel'><h2>Poor conditions</h2><p>")
                .append(poorFramesCount).append(" of ").append(inv.frames.size())
                .append(" frames (").append(String.format(Locale.ROOT, "%.1f %%",
                        inv.frames.isEmpty() ? 0.0 : 100.0 * poorFramesCount / inv.frames.size()))
                .append(") carry a screening condition flag (high sky level, high noise or star-count drop). ")
                .append("Events touching those frames are kept and listed here with their own counts.</p>");
        Map<String, Integer> poorCounts = r.poorConditionCountsSummary();
        h.append("<table><tr><th>Group</th><th>Kind</th><th>Count</th></tr>");
        countRow(h, "Single-frame streaks (meteor candidates)", CameraEventKind.STREAK.name(),
                poorCounts.get(CameraEventKind.STREAK.name()));
        countRow(h, "Multi-frame tracks (satellites)", CameraEventKind.STREAK_TRACK.name(),
                poorCounts.get(CameraEventKind.STREAK_TRACK.name()));
        countRow(h, "Aircraft trails", CameraEventKind.DOTTED_TRAIL.name(),
                poorCounts.get(CameraEventKind.DOTTED_TRAIL.name()));
        countRow(h, "Point flashes", CameraEventKind.POINT_FLASH.name(),
                poorCounts.get(CameraEventKind.POINT_FLASH.name()));
        h.append("<tr><td><b>Total</b></td><td></td><td><b>").append(poorViews.size()).append("</b></td></tr>");
        h.append("</table>");
        if (poorViews.isEmpty()) {
            h.append("<p class='note'>No event touches a flagged frame.</p>");
        } else {
            List<Integer> poorFrameList = new ArrayList<>(poorEventsByFrame.keySet());
            Collections.sort(poorFrameList);
            h.append("<p class='note'>Flagged frames with events: ").append(esc(poorFrameList.toString()))
                    .append("</p>");
        }
        h.append("</section>\n");
        appendSuggestedExclusionsHtml(h, r);
        appendAutoTuneHtml(h, r);

        if (r.screenOnly) {
            h.append("<section class='panel'><h2>Detections</h2><p>This was a screen-only run; detection was not run.</p></section>\n");
        } else if (mainViews.isEmpty()) {
            h.append("<section class='panel'><h2>Detections</h2><p>No transient events were found in the analysed frames")
                    .append(poorViews.isEmpty() ? "." : " outside poor conditions; poor-condition events are listed in their own section below.")
                    .append("</p></section>\n");
        } else {
            h.append("<section class='panel'><h2>Detections</h2><p>")
                    .append(mainViews.size()).append(" events: ").append(r.singleFrameStreakCount())
                    .append(" single-frame streak(s) (meteor candidates), ").append(r.multiFrameTrackCount())
                    .append(" multi-frame track(s) (satellites), ")
                    .append(r.singleFrameDottedTrailCount() + r.multiFrameDottedTrailCount())
                    .append(" aircraft trail(s) and ")
                    .append(r.countsByKind().get(CameraEventKind.POINT_FLASH)).append(" point flash(es). ")
                    .append("Each event lists the signs it matches, the measurements and where it lies in the frame.</p>");
            if (mapImage != null) {
                h.append("<h3>Map of all events</h3><p class='note'>All events drawn on the middle frame for orientation; positions are in each event's own frame coordinates.")
                        .append(poorViews.isEmpty() ? "" : " Amber dashed outlines and 'poor' labels mark poor-condition events.")
                        .append("</p>")
                        .append("<a href='").append(mapImage).append("' target='_blank'><img class='wide' src='")
                        .append(mapImage).append("' alt='Map of all events'></a>");
            }
            h.append("</section>\n");
            CameraEventKind[] order = {CameraEventKind.STREAK, CameraEventKind.STREAK_TRACK,
                    CameraEventKind.DOTTED_TRAIL, CameraEventKind.POINT_FLASH};
            for (CameraEventKind kind : order) {
                List<EventView> group = new ArrayList<>();
                for (EventView v : mainViews) if (v.event.kind == kind) group.add(v);
                if (group.isEmpty()) continue;
                String heading = kind == CameraEventKind.STREAK ? "Single-frame streaks (meteor candidates)"
                        : kind == CameraEventKind.STREAK_TRACK ? "Multi-frame tracks (satellites)"
                        : kind == CameraEventKind.DOTTED_TRAIL ? "Aircraft trails" : "Point flashes";
                h.append("<section class='panel'><h2>").append(heading).append(" (").append(group.size())
                        .append(")</h2></section>\n");
                for (EventView v : group) h.append(renderEventCard(v, r, inv));
            }
        }
        if (!poorViews.isEmpty()) {
            h.append("<section class='panel'><h2>Poor-condition events (").append(poorViews.size())
                    .append(")</h2><p class='note'>These events touch a frame flagged in poor conditions. They are kept for review but excluded from the main counts.</p></section>\n");
            CameraEventKind[] order = {CameraEventKind.STREAK, CameraEventKind.STREAK_TRACK,
                    CameraEventKind.DOTTED_TRAIL, CameraEventKind.POINT_FLASH};
            for (CameraEventKind kind : order) {
                List<EventView> group = new ArrayList<>();
                for (EventView v : poorViews) if (v.event.kind == kind) group.add(v);
                if (group.isEmpty()) continue;
                String heading = kind == CameraEventKind.STREAK ? "Poor conditions: single-frame streaks (meteor candidates)"
                        : kind == CameraEventKind.STREAK_TRACK ? "Poor conditions: multi-frame tracks (satellites)"
                        : kind == CameraEventKind.DOTTED_TRAIL ? "Poor conditions: aircraft trails"
                        : "Poor conditions: point flashes";
                h.append("<section class='panel'><h2>").append(heading).append(" (").append(group.size())
                        .append(")</h2></section>\n");
                for (EventView v : group) h.append(renderEventCard(v, r, inv));
            }
        }
        h.append("</body></html>\n");
        return h.toString();
    }

    /** Renders one event card. */
    private static String renderEventCard(EventView v, TransientRunResult r, TransientInventory inv) {
        CameraEvent e = v.event;
        StringBuilder h = new StringBuilder();
        h.append("<article class='event-card' id='").append(v.id.toLowerCase(Locale.ROOT)).append("'>");
        h.append("<h3>").append(v.id).append(" &middot; ").append(e.kind.name()).append(" &middot; ")
                .append(esc(categoryLabel(e))).append("</h3>");
        h.append("<div class='cutouts'>");
        cutout(h, "Frame before", v.beforeImage);
        cutout(h, "Event frame", v.eventImage);
        cutout(h, "Frame after", v.afterImage);
        h.append("</div>");
        h.append("<div class='event-body'>");
        h.append("<table class='facts'>");
        row(h, "Matches", esc(String.join("; ", v.matches)));
        row(h, "Why", esc(e.reason == null || e.reason.isEmpty() ? "-" : e.reason));
        List<String> frameTexts = new ArrayList<>();
        for (int fi : e.frameIndices) {
            if (fi >= 0 && fi < inv.frames.size()) {
                TransientFrameInfo info = inv.frames.get(fi);
                frameTexts.add("#" + fi + " " + info.fileName + " (" + info.timeText(r.clockOffsetSeconds) + ")");
            }
        }
        row(h, "Frame(s)", esc(String.join(", ", frameTexts)));
        if (v.primaryFrame >= 0 && v.primaryFrame < inv.frames.size()) {
            TransientFrameInfo info = inv.frames.get(v.primaryFrame);
            row(h, "Time and source", esc(info.timeText(r.clockOffsetSeconds) + " - " + info.timeSource));
            row(h, "Original file", "<a href='" + esc(hrefFor(r.outputFolder, info.file)) + "' target='_blank'>"
                    + esc(info.fileName) + "</a>");
        }
        row(h, "Position", String.format(Locale.ROOT, "x %.1f, y %.1f px", e.x, e.y));
        row(h, "Start to end", String.format(Locale.ROOT, "(%.1f, %.1f) to (%.1f, %.1f) px", e.x1, e.y1, e.x2, e.y2));
        row(h, "Length", String.format(Locale.ROOT, "%.1f px", e.length));
        row(h, "Direction", String.format(Locale.ROOT, "%.1f deg from +x", Math.toDegrees(e.angleRadians)));
        row(h, "Brightness", String.format(Locale.ROOT, "peak %.1f sigma; %d source(s)", e.peakSnr, e.sourceCount));
        if (e.dottedSpacingPx > 0) {
            row(h, "Dot spacing", String.format(Locale.ROOT, "%.1f px", e.dottedSpacingPx));
        }
        row(h, "Colour", esc(TransientImageRenderer.colourText(v.colour) + " at the brightest point"));
        h.append("</table>");
        if (v.frameView != null) {
            h.append("<div class='whole-frame'><div class='note'>Whole frame with the event marked</div>")
                    .append("<a href='").append(v.frameView).append("' target='_blank'><img src='")
                    .append(v.frameThumb != null ? v.frameThumb : v.frameView)
                    .append("' alt='Whole frame with event marked'></a>")
                    .append("<div class='links'><a href='").append(v.frameView)
                    .append("' target='_blank'>Open full-size viewable copy</a>");
            if (v.primaryFrame >= 0 && v.primaryFrame < inv.frames.size()) {
                h.append(" &middot; <a href='")
                        .append(esc(hrefFor(r.outputFolder, inv.frames.get(v.primaryFrame).file)))
                        .append("' target='_blank'>Open original frame</a>");
            }
            h.append("</div></div>");
        }
        h.append("</div></article>\n");
        return h.toString();
    }

    /** Appends one cutout figure. */
    private static void cutout(StringBuilder h, String caption, String image) {
        h.append("<figure>");
        if (image != null) {
            h.append("<a href='").append(image).append("' target='_blank'><img src='").append(image)
                    .append("' alt='").append(esc(caption)).append("'></a>");
        } else {
            h.append("<div class='missing'>No frame</div>");
        }
        h.append("<figcaption>").append(esc(caption)).append("</figcaption></figure>");
    }

    /** Appends one table row. */
    private static void row(StringBuilder h, String name, String valueHtml) {
        h.append("<tr><th>").append(esc(name)).append("</th><td>").append(valueHtml).append("</td></tr>");
    }

    /** Appends one metric box. */
    private static void metric(StringBuilder h, String value, String label) {
        h.append("<div class='metric'><div class='metric-value'>").append(esc(value))
                .append("</div><div class='metric-label'>").append(esc(label)).append("</div></div>");
    }

    /** Escapes text for HTML. */
    static String esc(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** Returns a link to a file relative to the report folder when possible. */
    private static String hrefFor(File outputDir, File target) {
        try {
            Path base = outputDir.toPath().toAbsolutePath().normalize();
            Path file = target.toPath().toAbsolutePath().normalize();
            String rel = base.relativize(file).toString().replace('\\', '/');
            return new java.net.URI(null, null, rel, null).toASCIIString();
        } catch (RuntimeException | java.net.URISyntaxException failure) {
            return target.toURI().toString();
        }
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

    /** Writes the report stylesheet from the shared theme and the transient page rules. */
    private static void writeCss(File target) throws IOException {
        String css = resource("/eu/startales/spacepixels/report/report-theme.css") + TRANSIENT_CSS;
        try (StagedFile staged = new StagedFile(target)) {
            staged.writeString(css);
            staged.publish();
        }
    }

    /** Reads a bundled resource as UTF-8 text. */
    private static String resource(String name) throws IOException {
        try (InputStream in = TransientReportWriter.class.getResourceAsStream(name)) {
            if (in == null) return "";
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final String TRANSIENT_CSS = """

            body { font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif; background-color: var(--sp-page); color: var(--sp-text); margin: 0; padding: 24px; line-height: 1.45; }
            h1 { color: var(--sp-text-strong); border-bottom: 2px solid var(--sp-accent); padding-bottom: 10px; margin-top: 0; }
            h2 { color: var(--sp-accent); margin-top: 0; }
            h3 { color: var(--sp-text-strong); margin: 18px 0 8px; }
            .panel { background-color: var(--sp-panel); padding: 22px; margin-bottom: 24px; border-radius: 8px; box-shadow: 0 4px 8px var(--sp-shadow); }
            .metrics { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 22px; }
            .metric { background: var(--sp-panel); border-left: 4px solid var(--sp-accent); border-radius: 6px; padding: 10px 16px; min-width: 110px; }
            .metric-value { color: var(--sp-text-strong); font-weight: bold; font-size: 1.25rem; }
            .metric-label { color: var(--sp-text-muted); font-size: 0.72rem; text-transform: uppercase; letter-spacing: 0.8px; }
            table { border-collapse: collapse; width: 100%; margin: 10px 0 14px; font-size: 0.88rem; background: var(--sp-inset); border-radius: 5px; overflow: hidden; }
            th, td { padding: 8px 11px; text-align: left; vertical-align: top; border-bottom: 1px solid var(--sp-border-subtle); }
            th { background: var(--sp-sunken); color: var(--sp-accent); white-space: nowrap; }
            .facts th { width: 180px; }
            a { color: var(--sp-link); }
            img { border: 1px solid var(--sp-border-strong); border-radius: 4px; background: #000; max-width: 100%; }
            img.wide { display: block; width: 100%; height: auto; margin: 8px 0 16px; }
            .note { color: var(--sp-text-muted); font-size: 0.8rem; }
            .event-card { background: var(--sp-panel); border-left: 5px solid var(--sp-accent); border-radius: 8px; padding: 18px; margin-bottom: 22px; box-shadow: 0 3px 7px var(--sp-shadow); }
            .event-card h3 { margin-top: 0; color: var(--sp-text-strong); }
            .cutouts { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 12px; }
            .cutouts figure { margin: 0; }
            .cutouts img { width: 220px; max-width: 30vw; height: auto; }
            .cutouts figcaption { color: var(--sp-text-soft); font-size: 0.78rem; text-align: center; margin-top: 4px; }
            .missing { width: 220px; max-width: 30vw; height: 150px; display: flex; align-items: center; justify-content: center; border: 1px dashed var(--sp-border-strong); border-radius: 4px; color: var(--sp-text-muted); font-size: 0.8rem; }
            .event-body { margin-top: 8px; }
            .whole-frame { margin-top: 12px; }
            .whole-frame img { width: 520px; max-width: 100%; height: auto; display: block; margin: 6px 0; }
            .links { margin-top: 6px; font-size: 0.88rem; }
            """;
}
