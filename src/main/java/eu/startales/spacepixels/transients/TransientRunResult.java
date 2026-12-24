/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Result of one fixed-camera transient analysis run: the inventory, screening result, events in
 * chronological order and the written report and JSON files.
 */
public final class TransientRunResult {
    /** True when an existing complete output folder was reused without reading frames. */
    public final boolean reused;
    /** True when the run stopped after screening. */
    public final boolean screenOnly;
    /** Input folder. */
    public final File folder;
    /** Output folder holding the report, JSON and pictures. */
    public final File outputFolder;
    /** Main HTML report file. */
    public final File reportFile;
    /** Machine-readable JSON file. */
    public final File jsonFile;
    /** Inventory of input frames, or null when an existing run was reused. */
    public final TransientInventory inventory;
    /** Screening result, or null when reused. */
    public final CameraScreeningResult screening;
    /** Settings snapshot used by the run. */
    public final CameraSettings settings;
    /** Camera clock offset east of UTC in seconds, or null. */
    public final Double clockOffsetSeconds;
    /** Excluded rectangles used, or empty. */
    public final List<int[]> excludedAreas;
    /** All events in chronological order, including poor-condition events; empty when screening only or reused. */
    public final List<CameraEvent> events;
    /** This run's own Auto-Tune result, or null when Auto-Tune was off, saved earlier or an existing run was reused. */
    public final TransientAutoTuneResult autoTune;
    /** Saved thresholds or candidate source, separate from fresh calibration measurements. */
    public String savedCalibration;
    /** The earlier Auto-Tune run whose thresholds or candidates this run used, or null. */
    public FixedCameraStore.Saved savedAutoTune;
    /** A non-fatal failure to persist the calibration after a successful report. */
    public String storageWarning;
    /** Places where false alarms come back, suggested as excluded areas (never applied automatically). */
    public java.util.List<TransientSuggestedAreas.Area> suggestedAreas = java.util.List.of();
    /** Suggested exclusions JSON file, or null before writing. */
    public File suggestedExclusionsFile;
    /** Frames capped because too many events were grouped. */
    public final Set<Integer> cappedFrames;
    /** Screening wall time in milliseconds. */
    public final long screeningMillis;
    /** Detection wall time in milliseconds, including picture and report writing. */
    public final long detectionMillis;
    /** Total wall time in milliseconds. */
    public final long totalMillis;

    /**
     * Creates a run result.
     *
     * @param reused true when an existing complete run was reused
     * @param screenOnly true when screening only was requested
     * @param folder input folder
     * @param outputFolder output folder
     * @param reportFile report file
     * @param jsonFile JSON file
     * @param inventory frame inventory or null
     * @param screening screening result or null
     * @param settings settings used
     * @param clockOffsetSeconds clock offset in seconds or null
     * @param excludedAreas excluded rectangles
     * @param events events in chronological order
     * @param cappedFrames frames capped by the event cap
     * @param screeningMillis screening time
     * @param detectionMillis detection and output time
     * @param totalMillis total time
     */
    public TransientRunResult(boolean reused, boolean screenOnly, File folder, File outputFolder,
                              File reportFile, File jsonFile, TransientInventory inventory,
                              CameraScreeningResult screening, CameraSettings settings, Double clockOffsetSeconds,
                              List<int[]> excludedAreas, List<CameraEvent> events, Set<Integer> cappedFrames,
                              long screeningMillis, long detectionMillis, long totalMillis) {
        this(reused, screenOnly, folder, outputFolder, reportFile, jsonFile, inventory, screening, settings,
                clockOffsetSeconds, excludedAreas, events, cappedFrames, screeningMillis, detectionMillis,
                totalMillis, null);
    }

    /**
     * Creates a run result with an Auto-Tune result.
     *
     * @param reused true when an existing complete run was reused
     * @param screenOnly true when screening only was requested
     * @param folder input folder
     * @param outputFolder output folder, or null when Auto-Tune ran alone
     * @param reportFile report file or null
     * @param jsonFile JSON file or null
     * @param inventory frame inventory or null
     * @param screening screening result or null
     * @param settings settings used
     * @param clockOffsetSeconds clock offset in seconds or null
     * @param excludedAreas excluded rectangles
     * @param events events in chronological order
     * @param cappedFrames frames capped by the event cap
     * @param screeningMillis screening time
     * @param detectionMillis detection and output time
     * @param totalMillis total time
     * @param autoTune Auto-Tune result or null
     */
    public TransientRunResult(boolean reused, boolean screenOnly, File folder, File outputFolder,
                              File reportFile, File jsonFile, TransientInventory inventory,
                              CameraScreeningResult screening, CameraSettings settings, Double clockOffsetSeconds,
                              List<int[]> excludedAreas, List<CameraEvent> events, Set<Integer> cappedFrames,
                              long screeningMillis, long detectionMillis, long totalMillis,
                              TransientAutoTuneResult autoTune) {
        this.reused = reused;
        this.screenOnly = screenOnly;
        this.folder = folder;
        this.outputFolder = outputFolder;
        this.reportFile = reportFile;
        this.jsonFile = jsonFile;
        this.inventory = inventory;
        this.screening = screening;
        this.settings = settings;
        this.clockOffsetSeconds = clockOffsetSeconds;
        this.excludedAreas = Collections.unmodifiableList(excludedAreas == null ? new ArrayList<>() : excludedAreas);
        this.events = Collections.unmodifiableList(events == null ? new ArrayList<>() : events);
        this.cappedFrames = Collections.unmodifiableSet(cappedFrames == null ? new java.util.HashSet<>() : cappedFrames);
        this.screeningMillis = screeningMillis;
        this.detectionMillis = detectionMillis;
        this.totalMillis = totalMillis;
        this.autoTune = autoTune;
    }

    /** Returns events not in poor conditions (the main counts). */
    public List<CameraEvent> mainEvents() {
        List<CameraEvent> out = new ArrayList<>();
        for (CameraEvent e : events) if (!isPoorConditionEvent(e)) out.add(e);
        return out;
    }

    /** Returns events touching a frame in poor conditions. */
    public List<CameraEvent> poorConditionEvents() {
        List<CameraEvent> out = new ArrayList<>();
        for (CameraEvent e : events) if (isPoorConditionEvent(e)) out.add(e);
        return out;
    }

    /** Returns whether an event touches a frame flagged in poor conditions by screening. */
    public boolean isPoorConditionEvent(CameraEvent event) {
        return TransientConditions.isPoorEvent(screening, event);
    }

    /** Returns whether a frame carries a screening poor-condition flag. */
    public boolean isPoorConditionFrame(int frameIndex) {
        return TransientConditions.isPoor(screening, frameIndex);
    }

    /**
     * Returns the number of events of each kind, including zero counts for absent kinds.
     *
     * @return counts by kind in enum order
     */
    public Map<CameraEventKind, Integer> countsByKind() {
        Map<CameraEventKind, Integer> counts = new EnumMap<>(CameraEventKind.class);
        for (CameraEventKind kind : CameraEventKind.values()) counts.put(kind, 0);
        for (CameraEvent event : mainEvents()) counts.merge(event.kind, 1, Integer::sum);
        return counts;
    }

    /** Returns the number of single-frame streak events (meteor candidates). */
    public int singleFrameStreakCount() {
        return countKind(CameraEventKind.STREAK);
    }

    /** Returns the number of multi-frame streak-track events (satellite candidates). */
    public int multiFrameTrackCount() {
        return countKind(CameraEventKind.STREAK_TRACK);
    }

    /** Returns the number of single-frame dotted-trail events. */
    public int singleFrameDottedTrailCount() {
        int n = 0;
        for (CameraEvent e : mainEvents()) {
            if (e.kind == CameraEventKind.DOTTED_TRAIL && e.frameIndices.length <= 1) n++;
        }
        return n;
    }

    /** Returns the number of multi-frame dotted-trail events. */
    public int multiFrameDottedTrailCount() {
        int n = 0;
        for (CameraEvent e : mainEvents()) {
            if (e.kind == CameraEventKind.DOTTED_TRAIL && e.frameIndices.length > 1) n++;
        }
        return n;
    }

    /** Counts events of one kind. */
    private int countKind(CameraEventKind kind) {
        int n = 0;
        for (CameraEvent e : mainEvents()) if (e.kind == kind) n++;
        return n;
    }

    /**
     * Returns the count summary used in the command output and JSON: every kind (including zero
     * counts), the separated single-frame streak and multi-frame track counts, dotted-trail splits
     * and the total.
     *
     * @return ordered count map
     */
    public Map<String, Integer> countsSummary() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<CameraEventKind, Integer> e : countsByKind().entrySet()) {
            out.put(e.getKey().name(), e.getValue());
        }
        out.put("singleFrameStreaks", singleFrameStreakCount());
        out.put("multiFrameTracks", multiFrameTrackCount());
        out.put("singleFrameDottedTrails", singleFrameDottedTrailCount());
        out.put("multiFrameDottedTrails", multiFrameDottedTrailCount());
        out.put("total", mainEvents().size());
        return out;
    }

    /**
     * Returns the count summary for poor-condition events, with the same keys as
     * {@link #countsSummary()}.
     *
     * @return ordered count map for events touching poor-condition frames
     */
    public Map<String, Integer> poorConditionCountsSummary() {
        List<CameraEvent> poor = poorConditionEvents();
        Map<String, Integer> out = new LinkedHashMap<>();
        for (CameraEventKind kind : CameraEventKind.values()) out.put(kind.name(), 0);
        int sf = 0, mt = 0, sfd = 0, mfd = 0;
        for (CameraEvent e : poor) {
            out.merge(e.kind.name(), 1, Integer::sum);
            if (e.kind == CameraEventKind.STREAK) sf++;
            if (e.kind == CameraEventKind.STREAK_TRACK) mt++;
            if (e.kind == CameraEventKind.DOTTED_TRAIL) { if (e.frameIndices.length > 1) mfd++; else sfd++; }
        }
        out.put("singleFrameStreaks", sf);
        out.put("multiFrameTracks", mt);
        out.put("singleFrameDottedTrails", sfd);
        out.put("multiFrameDottedTrails", mfd);
        out.put("total", poor.size());
        return out;
    }

    /**
     * Returns events active on each frame, in frame order. A multi-frame streak track appears on
     * each of its frames.
     *
     * @return map from frame sequence index to events touching that frame
     */
    public Map<Integer, List<CameraEvent>> eventsByFrame() {
        Map<Integer, List<CameraEvent>> out = new LinkedHashMap<>();
        if (inventory == null) return out;
        for (int i = 0; i < inventory.frames.size(); i++) {
            List<CameraEvent> frameEvents = new ArrayList<>();
            for (CameraEvent event : events) {
                for (int fi : event.frameIndices) {
                    if (fi == i) {
                        frameEvents.add(event);
                        break;
                    }
                }
            }
            if (!frameEvents.isEmpty()) out.put(i, frameEvents);
        }
        return out;
    }
}
