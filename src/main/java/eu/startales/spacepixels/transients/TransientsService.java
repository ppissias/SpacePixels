/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.util.RunDirectories;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.execution.CancellationToken;
import io.github.ppissias.jtransient.execution.WorkerPool;
import io.github.ppissias.jtransient.fixedcamera.CameraDetector;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraFrame;
import io.github.ppissias.jtransient.fixedcamera.CameraScreening;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Fixed-camera transient analysis service: scans a folder in time order, runs the streaming
 * screening and detection passes from JTransient one frame at a time, and writes the HTML report,
 * {@code transients.json} and the pictures those reference. The window and the command line call
 * the same service.
 *
 * <p>Frames are read twice in streaming fashion (screening and detection); report pictures read
 * only the event frames and their neighbours afterwards. No full night is held in memory.</p>
 */
public final class TransientsService {
    /** Name of the machine-readable result file in the output folder. */
    public static final String JSON_FILE = "transients.json";
    /** Name of the HTML report in the output folder. */
    public static final String REPORT_FILE = "transient_report.html";

    private TransientsService() {
    }

    /**
     * Runs the analysis for one request, reporting progress text to {@code progress}.
     *
     * @param request run request
     * @param progress progress sink, or null
     * @return run result
     * @throws IOException when a frame or output file cannot be read or written
     * @throws IllegalArgumentException for invalid inputs or excluded areas
     */
    public static TransientRunResult run(TransientRequest request, Consumer<String> progress) throws IOException {
        return run(request, TransientProgress.lines(progress));
    }

    /**
     * Runs the analysis for one request, reporting progress lines with the whole run's percentage. A
     * {@link CancellationScope} open on the calling thread stops the run, including a Siril batch and the worker
     * threads; a {@link RunPreviewScope} open on it receives pictures of the work for a live view. With
     * {@link TransientRequest.Storage#TUNE_ONLY} the run ends once Auto-Tune's results are saved beside the frames: it
     * makes no output folder and the result has no report.
     *
     * @param request run request
     * @param progress progress with percentages, or null
     * @return run result
     * @throws IOException when a frame or output file cannot be read or written
     * @throws IllegalArgumentException for invalid inputs or excluded areas
     */
    public static TransientRunResult run(TransientRequest request, TransientProgress progress) throws IOException {
        if (request == null) throw new IllegalArgumentException("request must not be null");
        if (TransientPreparedFrames.isSavedFramesFolder(request.folder)) {
            throw new IllegalArgumentException(savedFramesFolderMessage(request.folder));
        }
        if (progress == null) progress = TransientProgress.lines(null);
        long tAll = System.currentTimeMillis();
        boolean tuneOnly = request.storage.tuneOnly();
        File outputDir;
        if (tuneOnly) {
            requireCanSave(request.folder);
            outputDir = null;
        } else if (request.outputFolder != null) {
            outputDir = request.outputFolder;
            File existingJson = new File(outputDir, JSON_FILE);
            if (!request.again && existingJson.isFile() && isComplete(existingJson)) {
                return new TransientRunResult(true, request.screenOnly, request.folder, outputDir,
                        new File(outputDir, REPORT_FILE), existingJson, null, null, request.cameraSettings,
                        request.clockOffsetSeconds, List.of(), List.of(), Set.of(), 0, 0,
                        System.currentTimeMillis() - tAll);
            }
            Files.createDirectories(outputDir.toPath());
        } else {
            if (!request.folder.isDirectory()) {
                throw new IllegalArgumentException("Fixed-camera folder not found: " + request.folder);
            }
            outputDir = RunDirectories.create(request.folder.toPath(), "transients_").toFile();
        }
        boolean cleanRawCache = !request.keepRawCache;
        File decodeFolder = null;
        try {
        TransientRawSupport.Decoder rawDecoder = null;
        try {
            rawDecoder = TransientRawSupport.decoder(request.sirilExecutablePath);
        } catch (IOException invalidSiril) {
            throw new IllegalArgumentException("Siril is not usable for camera RAW decoding: " + invalidSiril.getMessage());
        }
        boolean tuning = request.autoTuneLevel != null && !request.storage.reuse();
        var original = tuning ? FixedCameraStore.sources(request.folder) : null;
        TransientPreparedFrames savedFrames = TransientPreparedFrames.find(request.folder);
        TransientInventory inventory = TransientInventory.scan(request.folder, rawDecoder,
                rawDecoder == null ? null : rawLabel(rawDecoder.version), request.excludedFileNames, savedFrames);
        int reused = rawFrameCount(inventory, true);
        int toDecode = rawDecoder == null ? 0 : rawFrameCount(inventory, false);
        inventory = inventory.withRawDecoder(rawDescription(rawDecoder, inventory, savedFrames, reused, toDecode));
        progress(progress, "Found " + inventory.frames.size() + " frames ("
                + String.join(", ", inventory.formats) + ")"
                + (reused == 0 ? "" : "; " + reused + " camera RAW frame" + (reused == 1 ? "" : "s")
                        + " converted in an earlier run, in " + savedFrames.folder().getName())
                + (toDecode == 0 ? "" : "; camera RAW decoded with Siril " + rawDecoder.version));
        // Refuse clearly mixed header sizes before spending time on RAW conversion; the exact
        // decoded-size check runs again below because RAW header sizes can differ slightly.
        requireUniformFrameSize(inventory, true);
        // Frames converted earlier take their exact size now, as decoded frames do, for the exact check below.
        for (TransientFrameInfo frame : inventory.frames) {
            TransientPreparedFrames.Saved saved = TransientRawSupport.needsDecoding(frame) ? null
                    : savedFrames.lookup(frame.file);
            if (saved != null) {
                frame.width = saved.width();
                frame.height = saved.height();
            }
        }
        progress.plan(plan(inventory, request, toDecode));
        if (toDecode > 0) {
            checkCancelled();
            TransientPreparedFrames.Writer saveTo = null;
            if (request.saveConvertedFrames) {
                try {
                    saveTo = TransientPreparedFrames.writer(request.folder);
                } catch (IOException notWritable) {
                    throw new IOException("Cannot save the converted frames in " + request.folder + ": "
                            + notWritable.getMessage(), notWritable);
                }
            }
            // Auto-Tune alone has no report folder: what Siril decodes is kept beside the frames until it ends.
            if (tuneOnly) decodeFolder = RunDirectories.create(request.folder.toPath(), "auto_tune_").toFile();
            Map<Integer, String> failedRaw = new java.util.LinkedHashMap<>();
            TransientRawSupport.convertAll(inventory, tuneOnly ? decodeFolder : outputDir, rawDecoder, saveTo, progress,
                    failedRaw);
            if (!failedRaw.isEmpty()) inventory = inventory.without(failedRaw);
        }
        requireUniformFrameSize(inventory, false);

        CameraSettings settings = request.cameraSettings.copy();
        List<int[]> excludedList = new ArrayList<>();
        if (request.excludeFile != null) {
            if (!request.excludeFile.isFile()) {
                throw new IllegalArgumentException("Excluded areas file not found: " + request.excludeFile);
            }
            TransientExcludedAreas excluded = TransientExcludedAreas.read(request.excludeFile);
            TransientFrameInfo first = inventory.frames.get(0);
            if (excluded.width > 0 && excluded.height > 0
                    && (excluded.width != first.width || excluded.height != first.height)) {
                throw new IllegalArgumentException("Excluded areas are for " + excluded.width + "x" + excluded.height
                        + " frames, not " + first.width + "x" + first.height + ".");
            }
            for (int[] r : excluded.rectangles) excludedList.add(r.clone());
            settings.excludedAreas = excluded.asArray();
        }

        TransientCandidates candidates = null;
        String calibration = null;
        FixedCameraStore.Saved savedTune = null;
        boolean replay = request.storage.regenerate();
        TransientFits.Scale fitsScale = null;
        if (request.storage.reuse()) {
            var saved = FixedCameraStore.require(request, inventory, settings);
            savedTune = saved;
            fitsScale = saved.fitsScale();
            var profile = request.autoTuneLevel;
            var sigmas = profile == null ? saved.result().chosenSigmas : saved.result().profileSigmas.get(profile.name());
            if (!request.overrideStreakSigma) settings.streakSigma = sigmas.get("STREAK");
            if (!request.overrideStreakTrackSigma) settings.streakTrackSigma = sigmas.get("STREAK_TRACK");
            if (!request.overrideDottedTrailSigma) settings.dottedTrailSigma = sigmas.get("DOTTED_TRAIL");
            if (!request.overridePointFlashSigma) settings.pointFlashSigma = sigmas.get("POINT_FLASH");
            var inUse = FixedCameraStore.profileOf(saved.result(), FixedCameraStore.thresholds(settings), profile);
            calibration = (inUse == null ? "Own thresholds" : inUse.displayName() + " thresholds")
                    + " after the Auto-Tune run of " + FixedCameraStore.localTime(saved)
                    + (replay ? "; what it found was used again" : "; the frames were searched again");
            progress(progress, calibration);
            if (replay) {
                if (!canFilterBroad(settings)) throw new IllegalArgumentException(
                        "Saved candidates start at 6 sigma. Run detection again for lower thresholds.");
                candidates = TransientCandidates.read(request.folder, saved.id(), inventory);
            }
        }

        if ("FITS".equals(inventory.frames.get(0).format)) {
            if (fitsScale == null) fitsScale = TransientFits.plan(inventory, progress);
            for (TransientFrameInfo frame : inventory.frames) frame.fitsScale = fitsScale;
        }

        long tScreen = System.currentTimeMillis();
        RunPreviewSink pictures = RunPreviewScope.currentSink();
        CameraScreeningResult screeningResult = replay ? candidates.screening()
                : screen(settings, inventory, progress, pictures);
        long screenMillis = replay ? 0 : System.currentTimeMillis() - tScreen;
        if (!replay) progress(progress, "Screening finished in " + seconds(screenMillis) + " s");

        TransientAutoTuneResult autoTune = null;
        List<TransientConditions.PersistentPlace> falseAlarmPlaces = List.of();
        boolean autoTuneAfterDetection = !request.screenOnly && tuning;
        boolean filterBroad = autoTuneAfterDetection || request.storage.reuse() && canFilterBroad(settings);
        boolean sensitivityAfterDetection = !request.screenOnly && request.measureSensitivity;
        if (request.screenOnly && tuning) {
            checkCancelled();
            progress.begin(TransientProgress.Stage.AUTO_TUNE);
            progress(progress, "Auto-Tune (" + request.autoTuneLevel.displayName() + ")");
            autoTune = FixedCameraAutoTune.tune(inventory, screeningResult, settings, request, progress);
            if (!request.overrideStreakSigma) settings.streakSigma = autoTune.chosenSigmas.get("STREAK");
            if (!request.overrideStreakTrackSigma) settings.streakTrackSigma = autoTune.chosenSigmas.get("STREAK_TRACK");
            if (!request.overrideDottedTrailSigma) settings.dottedTrailSigma = autoTune.chosenSigmas.get("DOTTED_TRAIL");
            if (!request.overridePointFlashSigma) settings.pointFlashSigma = autoTune.chosenSigmas.get("POINT_FLASH");
            progress(progress, "Auto-Tune thresholds: streaks " + fmt(autoTune.chosenSigmas.get("STREAK"))
                    + ", tracks " + fmt(autoTune.chosenSigmas.get("STREAK_TRACK"))
                    + ", dotted trails " + fmt(autoTune.chosenSigmas.get("DOTTED_TRAIL"))
                    + ", point flashes " + fmt(autoTune.chosenSigmas.get("POINT_FLASH")) + " sigma");
        }

        List<CameraEvent> events = new ArrayList<>();
        Set<Integer> capped = new HashSet<>();
        long tDetect = System.currentTimeMillis();
        if (replay) {
            events = candidates.events();
            falseAlarmPlaces = candidates.places();
        } else if (!request.screenOnly) {
            CameraSettings detectSettings = filterBroad ? FixedCameraAutoTune.broadSettings(settings)
                    : settings.copy();
            CameraDetector detector = new CameraDetector(screeningResult, detectSettings);
            CameraDetector nullDetector = new CameraDetector(new CameraScreeningResult(
                    java.util.Collections.emptyList(), screeningResult.segments(), 0), detectSettings);
            List<CameraEvent> nullEvents = new ArrayList<>();
            long[] nullNanos = {0L};
            java.util.concurrent.BlockingQueue<CameraFrame> nullQueue = new java.util.concurrent.ArrayBlockingQueue<>(4);
            CameraFrame poison = new CameraFrame(-1, "poison", -1, -1, new short[][]{{0}});
            java.util.concurrent.atomic.AtomicReference<Throwable> nullError = new java.util.concurrent.atomic.AtomicReference<>();
            CancellationToken cancellation = CancellationScope.current();
            // Both detectors spread each frame's rolling median over these workers.
            int frameWidth = inventory.frames.get(0).width;
            int frameHeight = inventory.frames.get(0).height;
            WorkerPool workers = WorkerPool.forAvailableProcessors();
            Thread nullThread = new Thread(() -> {
                try (CancellationScope scope = CancellationScope.open(cancellation);
                     WorkerPool.Scope rows = workers.open()) {
                    workers.limitWork(frameHeight, frameWidth);
                    while (true) {
                        CameraFrame frame = nullQueue.take();
                        if (frame.frameIndex < 0) break;
                        long nt = System.nanoTime();
                        nullEvents.addAll(nullDetector.accept(frame));
                        nullNanos[0] += System.nanoTime() - nt;
                    }
                    nullEvents.addAll(nullDetector.finish());
                } catch (Throwable failure) {
                    nullError.set(failure);
                }
            }, "transients-null-detector");
            nullThread.setDaemon(true);
            nullThread.start();
            final CameraScreeningResult flaggedScreen = screeningResult;
            detector.setResidualListener((frame, negated) -> {
                // Already poor-condition frames (twilight, screening flags) need no null-rate measurement.
                if (TransientConditions.isPoor(flaggedScreen, frame.frameIndex)) return;
                CameraFrame nf = new CameraFrame(frame.frameIndex, frame.label, frame.timestampMillis,
                        frame.exposureMillis, negated);
                try {
                    while (!nullQueue.offer(nf, 100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        if (nullError.get() instanceof java.util.concurrent.CancellationException cancelled) {
                            throw cancelled;
                        }
                        if (nullError.get() != null) {
                            throw new RuntimeException("Null-condition detector stopped: " + nullError.get().getMessage(),
                                    nullError.get());
                        }
                        if (!nullThread.isAlive()) throw new RuntimeException("Null-condition detector stopped.");
                        checkCancelled();
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new java.util.concurrent.CancellationException("Fixed-camera run cancelled.");
                }
            });
            long lastNotice = 0;
            progress.begin(TransientProgress.Stage.DETECT);
            TransientLivePictures.DetectionView view = new TransientLivePictures.DetectionView(pictures,
                    autoTuneAfterDetection ? "Detection, every kind at 6 sigma for Auto-Tune" : "Detection",
                    autoTuneAfterDetection ? "candidates" : "events", inventory.frames.size());
            boolean detected = false;
            try (WorkerPool.Scope rows = workers.open()) {
                workers.limitWork(frameHeight, frameWidth);
                for (int i = 0; i < inventory.frames.size(); i++) {
                    checkCancelled();
                    TransientFrameInfo info = inventory.frames.get(i);
                    short[][] pixels = TransientImageReader.readGray(info);
                    List<CameraEvent> found = detector.accept(new CameraFrame(info.index, info.fileName,
                            info.timestampMillis, info.exposureMillis, pixels));
                    events.addAll(found);
                    view.accepted(info.index, pixels, found, detector);
                    progress.step(i + 1, inventory.frames.size());
                    lastNotice = notice(progress, "Detection", i + 1, inventory.frames.size(), lastNotice);
                }
                events.addAll(detector.finish());
                nullQueue.put(poison);
                nullThread.join();
                detected = true;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CancellationException("Fixed-camera run cancelled.");
            } finally {
                if (!detected) {
                    // A cancelled or failed pass must not leave the null-condition thread waiting for frames, and
                    // the workers close only after it has let go of them.
                    nullThread.interrupt();
                    awaitEnd(nullThread);
                }
                workers.close();
            }
            if (nullError.get() != null) {
                Throwable t = nullError.get();
                if (t instanceof RuntimeException re) throw re;
                throw new IOException("Null-condition detection failed: " + t.getMessage(), t);
            }
            List<CameraEvent> rawNull = new ArrayList<>(nullEvents);
            int[] places = TransientConditions.nullPlaceCounts(inventory.frames, rawNull);
            falseAlarmPlaces = TransientSuggestedAreas.find(screeningResult, inventory.frames, rawNull);
            screeningResult = TransientConditions.withNullFlags(screeningResult, inventory.frames, rawNull, places);
            capped.addAll(detector.tooManyEventsFrames());
            progress(progress, "Null-condition check took " + seconds(nullNanos[0] / 1_000_000L)
                    + " s (" + rawNull.size() + " null events; places where they come back "
                    + falseAlarmPlaces.size() + ")");
            if (!falseAlarmPlaces.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (TransientConditions.PersistentPlace p : falseAlarmPlaces) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(p.description());
                }
                progress(progress, "Places where null events come back (not applied): " + sb);
            }
            StringBuilder flagRanges = new StringBuilder();
            int rStart = -1, rMax = 0, rMaxFrame = -1, rCount = 0;
            for (int i = 0; i <= inventory.frames.size(); i++) {
                boolean flagged = i < inventory.frames.size() && screeningResult.hasCondition(i,
                        io.github.ppissias.jtransient.fixedcamera.ConditionFlag.NULL_RATE_HIGH);
                if (flagged) {
                    rCount++;
                    if (rStart < 0) { rStart = i; rMax = 0; rMaxFrame = -1; }
                    if (places[i] > rMax) { rMax = places[i]; rMaxFrame = i; }
                } else if (rStart >= 0) {
                    if (flagRanges.length() > 0) flagRanges.append("; ");
                    flagRanges.append(rStart).append("-").append(i - 1).append(" max places ").append(rMax)
                            .append(" at f").append(rMaxFrame);
                    rStart = -1;
                }
            }
            progress(progress, "NULL_RATE_HIGH frames " + rCount + ": " + flagRanges);
            if (autoTuneAfterDetection) {
                checkCancelled();
                progress.begin(TransientProgress.Stage.AUTO_TUNE);
                progress(progress, "Auto-Tune (" + request.autoTuneLevel.displayName() + ") from clean night null events");
                List<CameraEvent> broadReal = events;
                if (request.storage.saveCandidates()) {
                    candidates = new TransientCandidates(screeningResult.conditions(), screeningResult.segments(),
                            broadReal, falseAlarmPlaces);
                }
                autoTune = FixedCameraAutoTune.tuneFromNight(inventory, screeningResult, broadReal, rawNull,
                        settings, request, progress);
                if (!request.overrideStreakSigma) settings.streakSigma = autoTune.chosenSigmas.get("STREAK");
                if (!request.overrideStreakTrackSigma) settings.streakTrackSigma = autoTune.chosenSigmas.get("STREAK_TRACK");
                if (!request.overrideDottedTrailSigma) settings.dottedTrailSigma = autoTune.chosenSigmas.get("DOTTED_TRAIL");
                if (!request.overridePointFlashSigma) settings.pointFlashSigma = autoTune.chosenSigmas.get("POINT_FLASH");
                progress(progress, "Auto-Tune thresholds: streaks " + fmt(autoTune.chosenSigmas.get("STREAK"))
                        + ", tracks " + fmt(autoTune.chosenSigmas.get("STREAK_TRACK"))
                        + ", dotted trails " + fmt(autoTune.chosenSigmas.get("DOTTED_TRAIL"))
                        + ", point flashes " + fmt(autoTune.chosenSigmas.get("POINT_FLASH")) + " sigma");
                if (tuneOnly) {
                    return saveTuning(request, new TransientRunResult(false, false, request.folder, null, null, null,
                            inventory, screeningResult, settings, request.clockOffsetSeconds, excludedList, List.of(),
                            Set.of(), screenMillis, System.currentTimeMillis() - tDetect,
                            System.currentTimeMillis() - tAll, autoTune), original, candidates, progress);
                }
            } else if (sensitivityAfterDetection) {
                checkCancelled();
                progress(progress, "Sensitivity measurement at fixed thresholds (Auto-Tune off)");
                autoTune = FixedCameraAutoTune.measureSensitivityFixed(inventory, screeningResult, settings,
                        request, progress);
            }
        }
        if (!request.screenOnly) {
            if (filterBroad) {
                events = FixedCameraAutoTune.filterEvents(events, settings);
                // The broad pass has no per-frame limit; the requested one applies to what is reported.
                Set<Integer> overLimit = new HashSet<>();
                int filtered = events.size();
                events = new ArrayList<>(FixedCameraAutoTune.capFrames(events, settings.maxEventsPerFrame, overLimit));
                capped.addAll(overLimit);
                if (!overLimit.isEmpty()) {
                    progress(progress, overLimit.size() + " frame" + (overLimit.size() == 1 ? " has" : "s have")
                            + " more than " + settings.maxEventsPerFrame + " events and report none ("
                            + (filtered - events.size()) + " events left out)");
                }
            }
            events.sort(Comparator.comparingInt((CameraEvent e) -> e.firstFrameIndex)
                    .thenComparingInt(e -> e.kind.ordinal())
                    .thenComparingDouble(e -> e.x)
                    .thenComparingDouble(e -> e.y));
        }

        TransientRunResult result = new TransientRunResult(false, request.screenOnly, request.folder, outputDir,
                new File(outputDir, REPORT_FILE), new File(outputDir, JSON_FILE), inventory, screeningResult,
                settings, request.clockOffsetSeconds, excludedList, events, capped, screenMillis,
                System.currentTimeMillis() - tDetect, System.currentTimeMillis() - tAll, autoTune);
        checkCancelled();
        progress.replan(TransientProgress.Stage.REPORT, inventory.frames.size() * TransientProgress.REPORT_COST
                + events.size() * TransientProgress.REPORT_EVENT_COST);
        progress.begin(TransientProgress.Stage.REPORT);
        progress(progress, "Writing the report (" + events.size() + " events)");
        long tWrite = System.currentTimeMillis();
        result.savedCalibration = calibration;
        result.savedAutoTune = savedTune;
        List<TransientEventView> views = TransientEventView.of(result);
        result.suggestedAreas = TransientSuggestedAreas.useful(falseAlarmPlaces, views, TransientHighlights.select(views));
        result.suggestedExclusionsFile = new File(outputDir, TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE);
        TransientReportWriter.write(result, progress);
        if (tuning) {
            checkCancelled();
            try {
                result.storageWarning = FixedCameraStore.save(request, result, original, candidates);
                progress(progress, result.storageWarning != null ? result.storageWarning
                        : "Saved " + FixedCameraStore.FILE_NAME + (candidates == null ? "" : " and the broad candidates"));
            } catch (IOException | RuntimeException failure) {
                result.storageWarning = "Report complete. Could not save Auto-Tune for reuse. " + failure.getMessage();
                progress(progress, result.storageWarning);
            }
        }
        if (!request.keepRawCache) TransientRawSupport.deleteTree(new File(outputDir, "raw_cache").toPath());
        long writeMillis = System.currentTimeMillis() - tWrite;
        long total = System.currentTimeMillis() - tAll;
        progress(progress, "Wrote " + result.reportFile.getName() + " and " + result.jsonFile.getName()
                + " (" + events.size() + " events) in " + seconds(total) + " s");
        long peakHeap = 0;
        for (java.lang.management.MemoryPoolMXBean pool : java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == java.lang.management.MemoryType.HEAP) peakHeap = Math.max(peakHeap, pool.getPeakUsage().getUsed());
        }
        progress(progress, "Peak heap used: " + (peakHeap / (1024L * 1024L)) + " MB");
        TransientRunResult finalResult = new TransientRunResult(false, request.screenOnly, request.folder, outputDir,
                result.reportFile, result.jsonFile, inventory, screeningResult, settings, request.clockOffsetSeconds,
                excludedList, events, capped, screenMillis, result.detectionMillis + writeMillis, total, autoTune);
        finalResult.savedCalibration = calibration;
        finalResult.savedAutoTune = savedTune;
        finalResult.storageWarning = result.storageWarning;
        finalResult.suggestedAreas = result.suggestedAreas;
        finalResult.suggestedExclusionsFile = new File(outputDir, TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE);
        return finalResult;
        } finally {
            if (decodeFolder != null) TransientRawSupport.deleteTree(decodeFolder.toPath());
            if (cleanRawCache && outputDir != null) {
                TransientRawSupport.deleteTree(new File(outputDir, "raw_cache").toPath());
            }
        }
    }

    /** Refuses before the long work when Auto-Tune could not leave its results beside the frames. */
    private static void requireCanSave(File folder) {
        if (!folder.isDirectory()) throw new IllegalArgumentException("Fixed-camera folder not found: " + folder);
        if (!Files.isWritable(folder.toPath())) {
            throw new IllegalArgumentException("Auto-Tune saves its results beside the frames, but this folder cannot"
                    + " be written: " + folder);
        }
    }

    /**
     * Ends a run of Auto-Tune alone: its results and candidates are saved beside the frames, for a later run to write
     * the report from. Unlike after a report, a calibration that cannot be saved is a failure here.
     */
    private static TransientRunResult saveTuning(TransientRequest request, TransientRunResult tuned,
                                                 List<FixedCameraStore.Source> original, TransientCandidates candidates,
                                                 TransientProgress progress) throws IOException {
        checkCancelled();
        try {
            tuned.storageWarning = FixedCameraStore.save(request, tuned, original, candidates);
        } catch (IOException | RuntimeException failure) {
            throw new IOException("Could not save the Auto-Tune results. " + failure.getMessage(), failure);
        }
        progress(progress, tuned.storageWarning != null ? tuned.storageWarning
                : "Saved " + FixedCameraStore.FILE_NAME + " and the broad candidates");
        return tuned;
    }

    /**
     * Reads the completion flag from an existing transients.json file.
     *
     * @param jsonFile JSON file
     * @return true when it parses and is marked complete
     */
    public static boolean isComplete(File jsonFile) {
        try {
            String text = Files.readString(jsonFile.toPath(), StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(text);
            if (!root.isJsonObject()) return false;
            JsonObject obj = root.getAsJsonObject();
            return obj.has("complete") && obj.get("complete").isJsonPrimitive() && obj.get("complete").getAsBoolean();
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /**
     * The expected work of each stage of a run, in detection frames, for the progress bar.
     *
     * @param inventory the run's frames
     * @param request the run's request
     * @param rawToDecode camera RAW frames Siril must decode
     * @return expected work per stage that runs
     */
    static Map<TransientProgress.Stage, Double> plan(TransientInventory inventory, TransientRequest request,
                                                     int rawToDecode) {
        int frames = inventory.frames.size();
        int blockFrames = FixedCameraAutoTune.blockFrameCount(inventory, request.cameraSettings, frames);
        Map<TransientProgress.Stage, Double> plan = new java.util.EnumMap<>(TransientProgress.Stage.class);
        boolean scanFits = !request.storage.reuse() && frames > 0 && "FITS".equals(inventory.frames.get(0).format);
        plan.put(TransientProgress.Stage.DECODE, scanFits ? frames * TransientProgress.SCREEN_COST
                : rawToDecode * TransientProgress.DECODE_COST);
        if (request.storage.regenerate()) {
            plan.put(TransientProgress.Stage.REPORT, frames * TransientProgress.REPORT_COST);
            return plan;
        }
        plan.put(TransientProgress.Stage.SCREEN, frames * TransientProgress.SCREEN_COST);
        if (!request.screenOnly) plan.put(TransientProgress.Stage.DETECT, (double) frames);
        if (request.autoTuneLevel != null && !request.storage.reuse()) {
            // After detection: one re-run of up to three sample blocks. Screen-only: a null pass and a broad pass per
            // candidate block, then a verification pass.
            double blocks = Math.min(frames, 3.0 * blockFrames);
            plan.put(TransientProgress.Stage.AUTO_TUNE, request.screenOnly ? 3.0 * blocks : blocks);
        }
        boolean sensitivity = request.measureSensitivity && (!request.screenOnly || request.autoTuneLevel != null);
        if (sensitivity) plan.put(TransientProgress.Stage.SENSITIVITY, TransientProgress.SENSITIVITY_COST);
        if (!request.storage.tuneOnly()) {
            plan.put(TransientProgress.Stage.REPORT, frames * TransientProgress.REPORT_COST);
        }
        return plan;
    }

    /** Camera RAW frames in the inventory that already have decoded pixels ({@code converted}) or still need them. */
    static int rawFrameCount(TransientInventory inventory, boolean converted) {
        int count = 0;
        for (TransientFrameInfo frame : inventory.frames) {
            if (TransientRawSupport.isRaw(TransientInventory.extension(frame.file))
                    && TransientRawSupport.needsDecoding(frame) != converted) {
                count++;
            }
        }
        return count;
    }

    /**
     * Why a folder of frames saved by an earlier run cannot be the source: the run needs the folder holding the
     * original frames, which also holds this one.
     *
     * @param folder the chosen folder
     * @return the message
     */
    public static String savedFramesFolderMessage(File folder) {
        File parent = folder.getAbsoluteFile().getParentFile();
        return "This folder holds camera RAW frames converted by an earlier fixed-camera run; choose the folder with the"
                + " RAW files" + (parent == null ? "" : ", " + parent) + ".";
    }

    /** The report's name for a Siril version, such as "Siril 1.4.4 camera raw". */
    private static String rawLabel(String sirilVersion) {
        String version = sirilVersion == null ? "" : sirilVersion.replaceFirst("(?i)^siril\\s*", "");
        return "Siril " + (version.isBlank() ? "" : version + " ") + "camera raw";
    }

    /**
     * How the run's camera RAW frames were decoded, for the report: by this run's Siril, by an earlier run's, or
     * both; null without RAW frames.
     */
    private static String rawDescription(TransientRawSupport.Decoder decoder, TransientInventory inventory,
                                         TransientPreparedFrames saved, int reused, int toDecode) {
        if (reused == 0) return toDecode == 0 && decoder == null ? null : inventory.rawDecoder;
        String earlier = null;
        for (TransientFrameInfo frame : inventory.frames) {
            TransientPreparedFrames.Saved savedFrame = TransientRawSupport.needsDecoding(frame) ? null
                    : saved.lookup(frame.file);
            if (savedFrame != null) {
                earlier = rawLabel(savedFrame.decoder());
                break;
            }
        }
        String reusedText = reused + " frame" + (reused == 1 ? "" : "s") + " converted in an earlier run ("
                + saved.folder().getName() + ")";
        if (toDecode == 0) return earlier + ", " + reusedText;
        String now = rawLabel(decoder.version);
        return now + "; " + reusedText + (earlier == null || earlier.equals(now) ? "" : " by " + earlier);
    }

    /** Waits for a thread that was asked to stop, keeping this thread's interrupt status. */
    private static void awaitEnd(Thread thread) {
        boolean interrupted = Thread.interrupted();
        while (thread.isAlive()) {
            try {
                thread.join(1000);
            } catch (InterruptedException again) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    /** Throws when the current thread is interrupted or cancelled through JTransient's scope. */
    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Fixed-camera run cancelled.");
        }
        CancellationScope.check();
    }

    /** Prints a throttled progress line. */
    private static long notice(Consumer<String> progress, String stage, int done, int total, long lastMillis) {
        long now = System.currentTimeMillis();
        if (progress == null) return now;
        if (done == total || now - lastMillis >= 2000L) {
            int percent = total <= 0 ? 100 : (int) Math.round(100.0 * done / total);
            progress.accept(stage + " " + done + "/" + total + " (" + percent + "%)");
            return now;
        }
        return lastMillis;
    }

    /** Formats a threshold with one decimal. */
    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    /** Formats a millisecond duration in seconds. */
    private static String seconds(long millis) {
        return String.format(java.util.Locale.ROOT, "%.1f", millis / 1000.0);
    }

    /** Refuses a folder whose frames differ in size or type, rather than mixing them in one run. */
    private static void requireUniformFrameSize(TransientInventory inventory, boolean ignoreUnknown) {
        Map<String, List<TransientFrameInfo>> grouped = new LinkedHashMap<>();
        for (TransientFrameInfo frame : inventory.frames) {
            if (ignoreUnknown && (frame.width <= 0 || frame.height <= 0)) continue;
            String format = TransientFrameProbe.displayFormat(frame.fileName);
            grouped.computeIfAbsent(frame.width + "x" + frame.height + "|" + format, key -> new ArrayList<>())
                    .add(frame);
        }
        if (grouped.size() <= 1) return;
        List<TransientFrameProbe.FrameSet> sets = new ArrayList<>();
        for (List<TransientFrameInfo> frames : grouped.values()) {
            TransientFrameInfo first = frames.get(0);
            List<String> names = new ArrayList<>();
            for (TransientFrameInfo frame : frames) names.add(frame.fileName);
            sets.add(new TransientFrameProbe.FrameSet(first.width, first.height,
                    TransientFrameProbe.displayFormat(first.fileName), names));
        }
        TransientFrameProbe.sortLargestFirst(sets);
        throw new IllegalArgumentException(TransientFrameProbe.mixedSetsMessage(sets));
    }

    /** Sends a progress line when a sink is given. */
    private static void progress(Consumer<String> progress, String text) {
        if (progress != null) progress.accept(text);
    }

    /** All enabled event kinds must lie within the broad pass for filtering to be complete. */
    public static boolean canFilterBroad(CameraSettings s) {
        return (!s.streaksEnabled || s.streakSigma >= 6) && (!s.streakTracksEnabled || s.streakTrackSigma >= 6)
                && (!s.dottedTrailsEnabled || s.dottedTrailSigma >= 6)
                && (!s.pointFlashesEnabled || s.pointFlashSigma >= 6);
    }

    /** Screens the admitted inputs once. Replaying a saved pass bypasses this stage. */
    private static CameraScreeningResult screen(CameraSettings settings, TransientInventory inventory,
                                                 TransientProgress progress, RunPreviewSink pictures) throws IOException {
        progress.begin(TransientProgress.Stage.SCREEN);
        CameraScreening screening = new CameraScreening(settings);
        long lastNotice = 0;
        for (int i = 0; i < inventory.frames.size(); i++) {
            checkCancelled();
            TransientFrameInfo info = inventory.frames.get(i);
            short[][] pixels = TransientImageReader.readGray(info);
            screening.accept(new CameraFrame(info.index, info.fileName, info.timestampMillis, info.exposureMillis, pixels));
            progress.step(i + 1, inventory.frames.size());
            TransientLivePictures.offerFrame(pictures, pixels, "Screening · frame " + (i + 1) + " of "
                    + inventory.frames.size());
            lastNotice = notice(progress, "Screening", i + 1, inventory.frames.size(), lastNotice);
        }
        return TransientConditions.withNightFlags(screening.finish());
    }
}
