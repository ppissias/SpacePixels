/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.report.GifSequenceWriter;
import eu.startales.spacepixels.util.BuildInfo;

import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes an evidence pack: what someone else needs to check a set of moving objects found in their data, or to
 * report them. Into one folder it writes a summary (a self-contained HTML page and, when Edge or Chrome is installed,
 * the same as a PDF), the observations as an ADES file and as a table with each position's offset from the orbit, the
 * pictures of {@link EvidencePictures} for each object (its evidence panel, its nights strip, and an animated GIF per
 * night), a video per object when ffmpeg is available, a README, and two zip files: everything, and the summary with
 * the astrometry alone (small enough for an e-mail).
 */
public final class EvidencePack {
    /** GIF and video: seconds each step is shown. */
    static final double STEP_SECONDS = 0.4;
    /** Video frame size. */
    static final int VIDEO_WIDTH = 1920, VIDEO_HEIGHT = 1080;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter SUBSTACK_LABEL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter SUBSTACK_FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).withZone(java.time.ZoneId.systemDefault());

    private EvidencePack() { }

    /**
     * One mode's (single frames or sub-stacks) known-asteroid O − C statistics against JPL Horizons: position count,
     * distinct known objects, mean and RMS in RA·cos(Dec) and Dec (arcseconds), median total offset, and outlier count.
     */
    public record OffsetStats(int positions, int objects, double meanRaArcsec, double meanDecArcsec,
                              double rmsRaArcsec, double rmsDecArcsec, double medianTotalArcsec, int outliers) { }

    /**
     * One dataset's known-asteroid O − C summary against JPL Horizons (from {@code offsets}): its dataset label,
     * single-frame statistics, sub-stack statistics (either may be null when none were measured), and the session
     * names that contributed to it (empty when unknown).
     */
    public record DatasetOffsets(String dataset, OffsetStats singleFrames, OffsetStats subStacks, List<String> sessions) {
        public DatasetOffsets {
            sessions = sessions == null ? List.of() : List.copyOf(sessions);
        }

        /** Convenience constructor without recorded session names. */
        public DatasetOffsets(String dataset, OffsetStats singleFrames, OffsetStats subStacks) {
            this(dataset, singleFrames, subStacks, List.of());
        }
    }

    /**
     * One session's saved detection settings ({@code detection_config.json}) included for reproducibility: the session
     * name, file name inside {@code settings/}, raw JSON contents, and a concise human-readable summary of key settings.
     */
    public record DetectionSettings(String session, String fileName, String json, String summary) { }

    /**
     * One session's preparation, 16-bit conversion, astrometry, data-quality mask and source-manifest provenance for
     * {@code REPRODUCE.txt}: session name, frame count, data-quality mask count in {@code dq_masks/}, preparation/alignment
     * summary, 16-bit scaling summary, plate-correction summary, data-quality mask summary, role in this pack
     * ({@code "detected"} or {@code "found along the orbit"}), saved detection config file under {@code settings/}
     * (null when none), alignment engine ({@code "SIRIL"}, {@code "SPACEPIXELS"}, {@code "NONE"}, or null), alignment
     * tool version (e.g. {@code "siril 1.4.4"}, null when none), CLI options matching the recorded conversion/astrometry
     * ({@code negativeValuesOption}, {@code outliersOption}, {@code gaiaReleaseOption}; null when default/unknown),
     * and an optional source-frame archive manifest copied under {@code manifests/} (filename and CSV contents, both
     * null when absent or when the file contains local filesystem paths).
     */
    public record SessionProvenance(String session, int frameCount, int dqMaskCount, String preparation, String conversion,
                                    String astrometry, String masks, String role, String configFile,
                                    String alignmentEngine, String alignmentTool, String negativeValuesOption,
                                    String outliersOption, String gaiaReleaseOption,
                                    String manifestFileName, String manifestCsv) {
        /** Convenience constructor without explicit data-quality mask file count. */
        public SessionProvenance(String session, int frameCount, String preparation, String conversion,
                                 String astrometry, String masks, String role, String configFile,
                                 String alignmentEngine, String alignmentTool, String negativeValuesOption,
                                 String outliersOption, String gaiaReleaseOption,
                                 String manifestFileName, String manifestCsv) {
            this(session, frameCount, 0, preparation, conversion, astrometry, masks, role, configFile,
                    alignmentEngine, alignmentTool, negativeValuesOption, outliersOption, gaiaReleaseOption,
                    manifestFileName, manifestCsv);
        }
    }

    /**
     * Structured reproducibility context written to {@code REPRODUCE.txt}: optional MPC observatory code (null when
     * unknown), optional dataset-specific download/acquisition notes (from {@code --reproduce}, null when none; also
     * bundled as {@code settings/reproduce_notes.txt}), per-session provenance across all sessions contributing to the
     * pack, and an optional filtered workspace {@code mpc_context.json} bundled as {@code settings/mpc_context.json}.
     */
    public record Reproduction(String observatoryCode, String dataSourceNotes, List<SessionProvenance> sessions,
                               String mpcContextJson) {
        public static final Reproduction EMPTY = new Reproduction(null, null, List.of(), null);

        public Reproduction {
            sessions = sessions == null ? List.of() : List.copyOf(sessions);
        }

        /** Convenience constructor without bundled {@code mpc_context.json}. */
        public Reproduction(String observatoryCode, String dataSourceNotes, List<SessionProvenance> sessions) {
            this(observatoryCode, dataSourceNotes, sessions, null);
        }
    }

    /**
     * A pack: its {@code key} (the start of every file's name), title and subtitle, who prepared it ({@code preparedBy},
     * e.g. a name and an e-mail address) with which software, paragraphs about the data, its objects, the ADES file's
     * text, the checks made, general notes (each an HTML-free sentence or paragraph), optional known-asteroid O − C
     * astrometric checks per dataset, per-session detection settings, and structured reproducibility context for
     * {@code REPRODUCE.txt}.
     */
    public record Pack(String key, String title, String subtitle, String preparedBy, String software, List<String> about,
                       List<ObjectEvidence> objects, String ades, List<String> checks, List<String> notes,
                       List<DatasetOffsets> offsets, List<DetectionSettings> detectionSettings,
                       Reproduction reproduction) {
        public Pack {
            offsets = offsets == null ? List.of() : List.copyOf(offsets);
            detectionSettings = detectionSettings == null ? List.of() : List.copyOf(detectionSettings);
            reproduction = reproduction == null ? Reproduction.EMPTY : reproduction;
        }

        /** Convenience constructor without structured reproduction provenance. */
        public Pack(String key, String title, String subtitle, String preparedBy, String software, List<String> about,
                    List<ObjectEvidence> objects, String ades, List<String> checks, List<String> notes,
                    List<DatasetOffsets> offsets, List<DetectionSettings> detectionSettings) {
            this(key, title, subtitle, preparedBy, software, about, objects, ades, checks, notes, offsets,
                    detectionSettings, Reproduction.EMPTY);
        }

        /** Convenience constructor without detection settings or structured reproduction provenance. */
        public Pack(String key, String title, String subtitle, String preparedBy, String software, List<String> about,
                    List<ObjectEvidence> objects, String ades, List<String> checks, List<String> notes,
                    List<DatasetOffsets> offsets) {
            this(key, title, subtitle, preparedBy, software, about, objects, ades, checks, notes, offsets, List.of(),
                    Reproduction.EMPTY);
        }

        /** Convenience constructor without a known-asteroid O − C table, detection settings or reproduction provenance. */
        public Pack(String key, String title, String subtitle, String preparedBy, String software, List<String> about,
                    List<ObjectEvidence> objects, String ades, List<String> checks, List<String> notes) {
            this(key, title, subtitle, preparedBy, software, about, objects, ades, checks, notes, List.of(), List.of(),
                    Reproduction.EMPTY);
        }
    }

    /** A preliminary orbit: semi-major axis, eccentricity, inclination, epoch (ISO date) and the fit's RMS in arcseconds. */
    public record Orbit(double aAu, double e, double iDegrees, String epoch, double rmsArcsec) { }

    /**
     * Full orbital solutions for 3D visualisation and optional solver cross-check: SpacePixels' built-in fit
     * ({@code internal}), its sampled uncertainty orbits ({@code samples}, for the 3D uncertainty cloud), and an
     * optional Find_Orb cross-check fit ({@code findOrb}, null when Find_Orb is not installed or could not fit).
     */
    public record OrbitSolutions(FindOrb.Orbit internal, List<FindOrb.Orbit> samples, FindOrb.Orbit findOrb) {
        public OrbitSolutions {
            samples = samples == null ? List.of() : List.copyOf(samples);
        }

        /** Whether at least one full orbital solution is available for 3D rendering. */
        public boolean available() { return internal != null || findOrb != null; }

        /** Primary orbit for 3D framing: SpacePixels' built-in fit, falling back to Find_Orb. */
        public FindOrb.Orbit primary() { return internal != null ? internal : findOrb; }

        /** Secondary comparison overlay when both solvers produced an orbit, else null. */
        public FindOrb.Orbit comparison() { return internal != null && findOrb != null ? findOrb : null; }
    }

    /**
     * One reported sub-stack's picture: its mid-exposure time, filter (null when unknown), centroid signal-to-noise
     * (null when unknown), number of frames stacked, whether the static sky was subtracted, the stack along the motion
     * (clean when subtracted, else motion), and the night's scale/orientation ({@link EvidencePictures.Night}, may be null).
     */
    public record SubStackPicture(Instant time, String filter, Double snr, int frames, boolean starsRemoved,
                                  float[][] stack, EvidencePictures.Night night) { }

    /**
     * One object: its name, its tracklet ID, its orbit, its nights, its reported positions, notes about it, how each
     * night it was not detected on was found along the orbit, one picture per reported sub-stack, and optional full
     * orbital solutions for 3D orbit views and solver comparison.
     */
    public record ObjectEvidence(String name, String trkSub, Orbit orbit, List<NightEvidence> nights, List<Position> positions,
                                 List<String> notes, List<FoundNight> found, List<SubStackPicture> subStacks,
                                 OrbitSolutions orbitSolutions) {
        public ObjectEvidence {
            subStacks = subStacks == null ? List.of() : List.copyOf(subStacks);
        }

        /** An object without full 3D orbit solutions. */
        public ObjectEvidence(String name, String trkSub, Orbit orbit, List<NightEvidence> nights, List<Position> positions,
                              List<String> notes, List<FoundNight> found, List<SubStackPicture> subStacks) {
            this(name, trkSub, orbit, nights, positions, notes, found, subStacks, null);
        }

        /** An object without per-sub-stack pictures or 3D orbit solutions. */
        public ObjectEvidence(String name, String trkSub, Orbit orbit, List<NightEvidence> nights, List<Position> positions,
                              List<String> notes, List<FoundNight> found) {
            this(name, trkSub, orbit, nights, positions, notes, found, List.of(), null);
        }

        /** An object without nights found along the orbit, per-sub-stack pictures or 3D orbit solutions. */
        public ObjectEvidence(String name, String trkSub, Orbit orbit, List<NightEvidence> nights, List<Position> positions,
                              List<String> notes) {
            this(name, trkSub, orbit, nights, positions, notes, List.of(), List.of(), null);
        }
    }

    /**
     * How a night without a detection was found: the session and its date, the nights whose orbit was searched along
     * (the detected ones only, so the night does not predict itself), and that search ({@link TargetedSearch}): its
     * verdict, the frames on the path, the places tried, the motions followed, the prediction's 3σ uncertainty, the
     * signal-to-noise of the best place and its offset from the prediction, the control places' signal-to-noise and
     * where they were ({@link TargetedSearch#CONTROLS_BESIDE} or another), and the stacks along the motion at the place
     * found and at each control place beside the region (empty when there are none). Then the orbit fitted without this
     * night ({@code without}, null when it could not be fitted) and the night's reported positions against it.
     * {@code problem} says why the search or the fit could not be made (null when both were).
     */
    public record FoundNight(String session, String date, String predictedFrom, String verdict, int frames, long placesTried,
                             int motions, double uncertaintyArcsec, Double snr, double offsetArcsec, List<Double> controlSnr,
                             String controls, List<float[][]> stacks, Orbit without, List<LeftOut> positions, String problem) { }

    /**
     * A reported position of a night found along the orbit, against the orbit fitted without that night: its time, its
     * offset in RA (times cos Dec) and Dec in arcseconds, and the prediction's 3σ uncertainty there (semi-major axis).
     */
    public record LeftOut(Instant time, double offsetRaArcsec, double offsetDecArcsec, double uncertaintyArcsec) {
        /** The offset, arcseconds. */
        public double offsetArcsec() {
            return Math.hypot(offsetRaArcsec, offsetDecArcsec);
        }
    }

    /**
     * One night of an object: the session, its pictures' description ({@link EvidencePictures.Night}), the steps of
     * its animation (null when not made), the program and the observers (null when unknown), how the object was found
     * that night, the number of its reported positions, and its motion (text).
     */
    public record NightEvidence(String session, EvidencePictures.Night night, MotionStacks.Steps steps, String program,
                                String observers, String how, int positions, String motion) { }

    /**
     * One FITS exposure that went into a reported position: its original file name (without any local directory path,
     * from {@code SPORIGIN} when present, else the frame's file name) and its FITS {@code DATE-OBS} (exposure start,
     * UTC; null when unknown).
     */
    public record SourceFrame(String fileName, String dateObs) { }

    /**
     * One reported position: time, RA and Dec in degrees, uncertainty in arcseconds (as reported, {@link AdesPsv#reported}), exposure in seconds, whether it
     * was measured on a stack, its offset from the orbit in RA (times cos Dec) and Dec in arcseconds (NaN when not
     * known), the program and observers of its night, its Gaia G magnitude with its uncertainty as in the ADES file
     * (NaN without one), the filter its frames were taken through (null when they do not say), that position's own
     * centroid signal-to-noise (null when unknown), and the FITS exposures that went into it (empty when unknown).
     */
    public record Position(Instant time, double raDegrees, double decDegrees, double sigmaArcsec, double exposureSeconds,
                           boolean stack, double offsetRaArcsec, double offsetDecArcsec, String program, String observers,
                           double magnitude, double magnitudeError, String filter, Double snr, List<SourceFrame> frames) {
        public Position {
            frames = frames == null ? List.of() : List.copyOf(frames);
        }

        /** Convenience constructor without position signal-to-noise or source-frame provenance. */
        public Position(Instant time, double raDegrees, double decDegrees, double sigmaArcsec, double exposureSeconds,
                        boolean stack, double offsetRaArcsec, double offsetDecArcsec, String program, String observers,
                        double magnitude, double magnitudeError, String filter) {
            this(time, raDegrees, decDegrees, sigmaArcsec, exposureSeconds, stack, offsetRaArcsec, offsetDecArcsec,
                    program, observers, magnitude, magnitudeError, filter, null, List.of());
        }

        /** The offset from the orbit, arcseconds. */
        public double offsetArcsec() {
            return Math.hypot(offsetRaArcsec, offsetDecArcsec);
        }
    }

    /**
     * What to write besides the files every pack has: a video per object with the ffmpeg program ({@code ffmpeg} null:
     * none), and the summary as a PDF with the browser ({@code browser} null: HTML only).
     */
    public record Tools(File ffmpeg, File browser) { }

    /** What was written: the folder, the two zips, the parts left out with reasons, and SHA-256 checksums of the exported files. */
    public record Written(File folder, File full, File small, List<String> leftOut, Map<String, String> checksums) {
        public Written {
            checksums = checksums == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(checksums));
        }

        /** Convenience constructor without checksums. */
        public Written(File folder, File full, File small, List<String> leftOut) {
            this(folder, full, small, leftOut, Map.of());
        }
    }

    /** The rate and position angle between a night's first and last positions, as text; null with fewer than two. */
    public static String motion(List<MpcObservation> night) {
        if (night.size() < 2) return null;
        MpcObservation a = night.getFirst(), b = night.getLast();
        double hours = (b.midpointMillis() - a.midpointMillis()) / 3.6e6;
        if (!(hours > 0)) return null;
        double dx = wrap(b.raDegrees() - a.raDegrees()) * Math.cos(Math.toRadians((a.decDegrees() + b.decDegrees()) / 2)) * 3600;
        double dy = (b.decDegrees() - a.decDegrees()) * 3600;
        double pa = (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360;
        return String.format(java.util.Locale.ROOT, "%.1f″/h at %.0f°", Math.hypot(dx, dy) / hours, pa);
    }

    /**
     * A reported position with its offset from the orbit seen from the site (NaN offsets without an orbit or a site),
     * and the program and observers of its night (null when unknown).
     */
    public static Position position(MpcObservation o, FindOrb.Orbit orbit, ObservingSite site, String program, String observers) {
        return position(o, orbit, site, program, observers, null, null);
    }

    /**
     * As {@link #position(MpcObservation, FindOrb.Orbit, ObservingSite, String, String)}, with its magnitude (null: none)
     * and the filter of its frames (null: unknown).
     */
    public static Position position(MpcObservation o, FindOrb.Orbit orbit, ObservingSite site, String program, String observers,
                                    AdesPsv.Photometry magnitude, String filter) {
        return position(o, orbit, site, program, observers, magnitude, filter, null, List.of());
    }

    /**
     * As {@link #position(MpcObservation, FindOrb.Orbit, ObservingSite, String, String, AdesPsv.Photometry, String)},
     * with that position's own signal-to-noise (null: unknown) and the FITS frames that went into it.
     */
    public static Position position(MpcObservation o, FindOrb.Orbit orbit, ObservingSite site, String program, String observers,
                                    AdesPsv.Photometry magnitude, String filter, Double snr, List<SourceFrame> frames) {
        double dRa = Double.NaN, dDec = Double.NaN;
        var predicted = orbit == null || site == null ? null
                : RecoveryEphemeris.direction(orbit, Instant.ofEpochMilli(o.midpointMillis()), site);
        if (predicted != null) {
            dRa = wrap(o.raDegrees() - predicted.ra()) * Math.cos(Math.toRadians(o.decDegrees())) * 3600;
            dDec = (o.decDegrees() - predicted.dec()) * 3600;
        }
        return new Position(Instant.ofEpochMilli(o.midpointMillis()), o.raDegrees(), o.decDegrees(),
                AdesPsv.reported(o.rmsRaArcsec()), o.exposureMillis() / 1000.0, o.notes() != null && o.notes().contains("K"),
                dRa, dDec, program, observers, magnitude == null ? Double.NaN : Math.round(magnitude.mag() * 100) / 100.0,
                magnitude == null ? Double.NaN : Math.max(0.01, Math.round(magnitude.rmsMag() * 100) / 100.0), filter, snr, frames);
    }

    private static double wrap(double degrees) {
        return degrees > 180 ? degrees - 360 : degrees < -180 ? degrees + 360 : degrees;
    }

    /** The ffmpeg program: {@code given} when it is a file, else the first {@code ffmpeg} on the PATH, else null. */
    public static File findFfmpeg(File given) {
        if (given != null) return given.isFile() ? given : null;
        return onPath(List.of("ffmpeg.exe", "ffmpeg"));
    }

    /**
     * The Find_Orb command-line executable: {@code given} when it is a file, else {@code configured} (from application
     * settings) when non-blank and a file, else the first {@code fo64.exe}, {@code fo.exe} or {@code fo} on the PATH,
     * else null.
     */
    public static File findFindOrb(File given, String configured) {
        if (given != null) return given.isFile() ? given : null;
        if (configured != null && !configured.isBlank()) {
            File f = new File(configured.strip());
            if (f.isFile()) return f;
        }
        return onPath(List.of("fo64.exe", "fo.exe", "fo"));
    }

    /**
     * A browser that prints pages to PDF without a window (Edge or Chrome, or Chromium): {@code given} when it is a
     * file, else one installed in the usual places or on the PATH, else null.
     */
    public static File findBrowser(File given) {
        if (given != null) return given.isFile() ? given : null;
        List<String> places = new ArrayList<>();
        for (String root : new String[]{System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA")}) {
            if (root == null) continue;
            places.add(root + "\\Microsoft\\Edge\\Application\\msedge.exe");
            places.add(root + "\\Google\\Chrome\\Application\\chrome.exe");
        }
        places.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
        places.add("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
        places.add("/Applications/Chromium.app/Contents/MacOS/Chromium");
        for (String place : places) {
            File f = new File(place);
            if (f.isFile()) return f;
        }
        return onPath(List.of("msedge.exe", "chrome.exe", "microsoft-edge", "google-chrome", "google-chrome-stable", "chromium",
                "chromium-browser"));
    }

    private static File onPath(List<String> names) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            for (String name : names) {
                File f = new File(dir.strip(), name);
                if (f.isFile() && f.canExecute()) return f;
            }
        }
        return null;
    }

    /** Writes the pack into {@code folder} (created; files of a previous pack with the same names are replaced). */
    public static Written write(Pack pack, File folder, Tools tools) throws Exception {
        Files.createDirectories(folder.toPath());
        List<String> leftOut = new ArrayList<>();
        List<File> files = new ArrayList<>();
        String key = pack.key();
        File ades = new File(folder, key + "_astrometry_ADES.psv");
        Files.writeString(ades.toPath(), pack.ades(), StandardCharsets.UTF_8);
        File csv = new File(folder, key + "_positions.csv");
        Files.writeString(csv.toPath(), csv(pack), StandardCharsets.UTF_8);
        List<File> settingsFiles = new ArrayList<>();
        List<File> manifestFiles = new ArrayList<>();
        Map<String, String> dataChecksums = new LinkedHashMap<>();
        dataChecksums.put(ades.getName(), sha256(ades));
        dataChecksums.put(csv.getName(), sha256(csv));
        File settingsDir = new File(folder, "settings");
        Set<String> writtenNames = new LinkedHashSet<>();
        for (DetectionSettings ds : pack.detectionSettings()) {
            if (ds == null || ds.fileName() == null || ds.fileName().isBlank() || ds.json() == null || ds.json().isBlank()) continue;
            if (!writtenNames.add(ds.fileName())) continue;
            Files.createDirectories(settingsDir.toPath());
            File cfg = new File(settingsDir, ds.fileName());
            Files.writeString(cfg.toPath(), ds.json(), StandardCharsets.UTF_8);
            settingsFiles.add(cfg);
            dataChecksums.put("settings/" + ds.fileName(), sha256(cfg));
        }
        String mpcContextJson = pack.reproduction().mpcContextJson();
        if (mpcContextJson != null && !mpcContextJson.isBlank()) {
            Files.createDirectories(settingsDir.toPath());
            File ctxFile = new File(settingsDir, MpcContextFile.NAME);
            Files.writeString(ctxFile.toPath(), mpcContextJson, StandardCharsets.UTF_8);
            settingsFiles.add(ctxFile);
            dataChecksums.put("settings/" + MpcContextFile.NAME, sha256(ctxFile));
        }
        if (pack.about() != null && !pack.about().isEmpty()) {
            Files.createDirectories(settingsDir.toPath());
            File aboutFile = new File(settingsDir, "about.txt");
            Files.writeString(aboutFile.toPath(), (String.join("\n\n", pack.about()) + "\n").replace("\n", "\r\n"), StandardCharsets.UTF_8);
            settingsFiles.add(aboutFile);
            dataChecksums.put("settings/about.txt", sha256(aboutFile));
        }
        String notesText = pack.reproduction().dataSourceNotes();
        if (notesText != null && !notesText.isBlank()) {
            Files.createDirectories(settingsDir.toPath());
            File repNotesFile = new File(settingsDir, "reproduce_notes.txt");
            String norm = notesText.replace("\r\n", "\n").replace("\r", "\n").strip() + "\n";
            Files.writeString(repNotesFile.toPath(), norm.replace("\n", "\r\n"), StandardCharsets.UTF_8);
            settingsFiles.add(repNotesFile);
            dataChecksums.put("settings/reproduce_notes.txt", sha256(repNotesFile));
        }
        Set<String> writtenManifests = new LinkedHashSet<>();
        for (SessionProvenance sp : pack.reproduction().sessions()) {
            if (sp == null || sp.manifestFileName() == null || sp.manifestFileName().isBlank()
                    || sp.manifestCsv() == null || sp.manifestCsv().isBlank()) continue;
            if (!writtenManifests.add(sp.manifestFileName())) continue;
            File manifestsDir = new File(folder, "manifests");
            Files.createDirectories(manifestsDir.toPath());
            File mf = new File(manifestsDir, sp.manifestFileName());
            Files.writeString(mf.toPath(), sp.manifestCsv(), StandardCharsets.UTF_8);
            manifestFiles.add(mf);
            dataChecksums.put("manifests/" + sp.manifestFileName(), sha256(mf));
        }
        File reproduceFile = new File(folder, "REPRODUCE.txt");
        Files.writeString(reproduceFile.toPath(), reproduce(pack, !manifestFiles.isEmpty()).replace("\n", "\r\n"), StandardCharsets.UTF_8);
        dataChecksums.put(reproduceFile.getName(), sha256(reproduceFile));
        List<File> pictures = new ArrayList<>();
        for (ObjectEvidence o : pack.objects()) {
            File images = new File(new File(folder, "images"), o.name());
            Files.createDirectories(images.toPath());
            List<EvidencePictures.Night> nights = o.nights().stream().map(NightEvidence::night).toList();
            File evidence = new File(images, o.name() + "_evidence.png");
            ImageIO.write(EvidencePictures.panel(nights), "png", evidence);
            File strip = new File(images, o.name() + "_nights.png");
            ImageIO.write(EvidencePictures.strip(nights), "png", strip);
            pictures.add(evidence);
            pictures.add(strip);
            for (FoundNight f : o.found()) {
                if (f.stacks().isEmpty()) continue;
                File search = searchPicture(folder, o, f);
                ImageIO.write(EvidencePictures.searchStrip(f.stacks(), searchTitles(f), 2), "png", search);
                pictures.add(search);
            }
            for (int i = 0; i < o.subStacks().size(); i++) {
                SubStackPicture s = o.subStacks().get(i);
                if (s == null || s.stack() == null) continue;
                File png = subStackPicture(folder, o, i, s);
                ImageIO.write(renderSubStack(s), "png", png);
                pictures.add(png);
            }
            if (o.orbitSolutions() != null && o.orbitSolutions().available()) {
                int nightCount = Math.max(1, observingNights(o).size());
                var sol = o.orbitSolutions();
                for (OrbitScene3D.ViewPreset preset : OrbitScene3D.ViewPreset.values()) {
                    int lw = preset == OrbitScene3D.ViewPreset.PERSPECTIVE_3D ? 760 : 540;
                    int lh = preset == OrbitScene3D.ViewPreset.PERSPECTIVE_3D ? 440 : 420;
                    File orbitPng = orbitPicture(folder, o, preset);
                    ImageIO.write(OrbitScene3D.renderEvidenceView(o.name(), sol.primary(), sol.comparison(),
                            sol.samples(), nightCount, preset, lw, lh, 1.5), "png", orbitPng);
                    pictures.add(orbitPng);
                }
            }
            List<List<BufferedImage>> animations = new ArrayList<>();
            Set<String> usedGifNames = new LinkedHashSet<>();
            for (NightEvidence n : o.nights()) {
                if (n.steps() != null && !n.steps().steps().isEmpty() && !n.steps().starsRemoved()) {
                    leftOut.add(o.name() + ", " + n.night().date() + ": the animation keeps the stars, " + n.steps().omitted());
                }
                if (n.steps() == null || n.steps().steps().isEmpty()) {
                    leftOut.add(o.name() + ", " + n.night().date() + ": no animation, " + (n.steps() == null ? "not made" : n.steps().omitted()));
                    continue;
                }
                List<BufferedImage> frames = steps(o.name(), n);
                animations.add(frames);
                String baseName = o.name() + "_" + fileDate(n.night().date());
                String gifName = baseName + ".gif";
                if (!usedGifNames.add(gifName)) {
                    String band = n.night().band() == null ? "" : n.night().band().replaceAll("[^A-Za-z0-9._-]+", "");
                    int suffix = 2;
                    gifName = !band.isEmpty() && usedGifNames.add(baseName + "_" + band + ".gif")
                            ? baseName + "_" + band + ".gif"
                            : baseName + "_" + suffix + ".gif";
                    while (!usedGifNames.contains(gifName)) {
                        gifName = baseName + "_" + (++suffix) + ".gif";
                        if (usedGifNames.add(gifName)) break;
                    }
                }
                File gif = new File(images, gifName);
                gif(frames, gif);
                pictures.add(gif);
            }
            if (animations.isEmpty()) continue;
            if (tools.ffmpeg() == null) continue;
            File video = new File(new File(folder, "video"), o.name() + ".mp4");
            Files.createDirectories(video.getParentFile().toPath());
            String problem = video(animations, video, tools.ffmpeg());
            if (problem != null) leftOut.add(o.name() + ": no video, " + problem);
            else pictures.add(video);
        }
        if (tools.ffmpeg() == null) leftOut.add("Videos: ffmpeg was not found (put it on the PATH or name it with --ffmpeg).");
        File html = new File(folder, key + "_summary.html");
        Files.writeString(html.toPath(), html(pack, folder, dataChecksums), StandardCharsets.UTF_8);
        File pdf = new File(folder, key + "_summary.pdf");
        Files.deleteIfExists(pdf.toPath());
        if (tools.browser() == null) {
            leftOut.add("PDF: no Edge or Chrome was found to print the summary; open the HTML summary and print it.");
        } else {
            String problem = pdf(html, pdf, tools.browser());
            if (problem != null) leftOut.add("PDF: " + problem);
        }
        Map<String, String> allChecksums = new LinkedHashMap<>();
        allChecksums.put(ades.getName(), dataChecksums.get(ades.getName()));
        allChecksums.put(csv.getName(), dataChecksums.get(csv.getName()));
        allChecksums.put(reproduceFile.getName(), dataChecksums.get(reproduceFile.getName()));
        allChecksums.put(html.getName(), sha256(html));
        if (pdf.isFile()) allChecksums.put(pdf.getName(), sha256(pdf));
        for (File cfg : settingsFiles) allChecksums.put("settings/" + cfg.getName(), dataChecksums.get("settings/" + cfg.getName()));
        for (File mf : manifestFiles) allChecksums.put("manifests/" + mf.getName(), dataChecksums.get("manifests/" + mf.getName()));
        File checksumsFile = new File(folder, key + "_checksums.sha256");
        StringBuilder sums = new StringBuilder();
        allChecksums.forEach((rel, hex) -> sums.append(hex).append("  ").append(rel).append("\n"));
        Files.writeString(checksumsFile.toPath(), sums.toString(), StandardCharsets.UTF_8);
        File readme = new File(folder, "README.txt");
        Files.writeString(readme.toPath(), readme(pack, pdf.isFile(), !settingsFiles.isEmpty(), !manifestFiles.isEmpty()).replace("\n", "\r\n"), StandardCharsets.UTF_8);
        File summary = pdf.isFile() ? pdf : html;
        files.add(summary);
        if (pdf.isFile()) files.add(html);
        files.add(ades);
        files.add(csv);
        files.add(reproduceFile);
        files.add(checksumsFile);
        files.add(readme);
        File full = new File(folder, key + "_datapack.zip");
        List<File> all = new ArrayList<>(files);
        all.addAll(settingsFiles);
        all.addAll(manifestFiles);
        all.addAll(pictures);
        zip(full, folder, all, key);
        File small = new File(folder, key + "_summary_and_astrometry.zip");
        zip(small, folder, List.of(summary, ades, csv, reproduceFile, checksumsFile, readme), key);
        return new Written(folder, full, small, leftOut, allChecksums);
    }

    /** Computes the lowercase hex SHA-256 checksum of a file. */
    static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] bytes = Files.readAllBytes(file.toPath());
        byte[] digest = md.digest(bytes);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return hex.toString();
    }

    /** The positions as a table: one row per position, with the program, observers, offset from the orbit, magnitude and provenance. */
    static String csv(Pack pack) {
        StringBuilder out = new StringBuilder("object,trkSub,obsTime_utc,ra_deg,dec_deg,sigma_arcsec,exposure_s,stack,"
                + "program,observers,minus_orbit_ra_arcsec,minus_orbit_dec_arcsec,filter,mag_G,rms_mag,snr,frame_count,fits_files\r\n");
        for (ObjectEvidence o : pack.objects()) {
            for (Position p : o.positions()) {
                out.append(String.join(",", cell(o.name()), cell(o.trkSub()), p.time().toString(),
                        String.format(Locale.ROOT, "%.7f", p.raDegrees()), String.format(Locale.ROOT, "%.7f", p.decDegrees()),
                        String.format(Locale.ROOT, "%.3f", p.sigmaArcsec()), String.format(Locale.ROOT, "%.0f", p.exposureSeconds()),
                        p.stack() ? "yes" : "no", cell(p.program()), cell(p.observers()), number(p.offsetRaArcsec()),
                        number(p.offsetDecArcsec()), cell(p.filter()), magnitude(p.magnitude()), magnitude(p.magnitudeError()),
                        snrText(p.snr()), p.frames().isEmpty() ? "" : String.valueOf(p.frames().size()),
                        cell(formatSourceFrames(p.frames())))).append("\r\n");
            }
        }
        return out.toString();
    }

    private static String snrText(Double v) {
        return v != null && Double.isFinite(v) ? String.format(Locale.ROOT, "%.1f", v) : "";
    }

    /** Formats source FITS frames as {@code fileName (DATE-OBS)}, separated by semicolons. */
    static String formatSourceFrames(List<SourceFrame> frames) {
        if (frames == null || frames.isEmpty()) return "";
        List<String> parts = new ArrayList<>(frames.size());
        for (SourceFrame f : frames) {
            if (f == null || f.fileName() == null || f.fileName().isBlank()) continue;
            parts.add(f.dateObs() != null && !f.dateObs().isBlank() ? f.fileName() + " (" + f.dateObs() + ")" : f.fileName());
        }
        return String.join("; ", parts);
    }

    private static String magnitude(double v) {
        return Double.isFinite(v) ? String.format(Locale.ROOT, "%.2f", v) : "";
    }

    /** Reported positions more than this far apart in time belong to different nights. */
    public static final long NIGHT_GAP_MILLIS = 8 * 3_600_000L;

    /**
     * The nights of an object's reported positions, as UTC dates: positions more than eight hours apart start a new
     * night, so two visits of one night (in two filters, say) count once, and a night across midnight UTC is written
     * with both dates (2024-10-31/11-01).
     */
    public static List<String> observingNights(ObjectEvidence o) {
        List<Instant> times = o.positions().stream().map(Position::time).sorted().toList();
        List<String> nights = new ArrayList<>();
        Instant first = null, last = null;
        for (Instant t : times) {
            if (first != null && t.toEpochMilli() - last.toEpochMilli() > NIGHT_GAP_MILLIS) {
                nights.add(nightLabel(first, last));
                first = null;
            }
            if (first == null) first = t;
            last = t;
        }
        if (first != null) nights.add(nightLabel(first, last));
        return nights;
    }

    private static String nightLabel(Instant first, Instant last) {
        String a = first.toString().substring(0, 10), b = last.toString().substring(0, 10);
        if (a.equals(b)) return a;
        return a + "/" + (a.substring(0, 5).equals(b.substring(0, 5)) ? b.substring(5) : b);
    }

    /** Whether any position of the pack has a magnitude. */
    static boolean hasMagnitudes(Pack pack) {
        return pack.objects().stream().flatMap(o -> o.positions().stream()).anyMatch(p -> Double.isFinite(p.magnitude()));
    }

    /**
     * The median of an object's magnitudes in each filter, in the order the filters first appear ("?" for an unknown
     * filter); empty without any. Magnitudes measured through different filters are not mixed: a G referenced through
     * r and one through i differ by the object's colour.
     */
    static Map<String, Double> medianMagnitudes(ObjectEvidence o) {
        Map<String, List<Double>> byFilter = new LinkedHashMap<>();
        for (Position p : o.positions()) {
            if (Double.isFinite(p.magnitude())) byFilter.computeIfAbsent(filterName(p), k -> new ArrayList<>()).add(p.magnitude());
        }
        Map<String, Double> medians = new LinkedHashMap<>();
        byFilter.forEach((filter, values) -> {
            double[] g = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
            medians.put(filter, g.length % 2 == 1 ? g[g.length / 2] : (g[g.length / 2 - 1] + g[g.length / 2]) / 2);
        });
        return medians;
    }

    private static String filterName(Position p) {
        return p.filter() == null || p.filter().isBlank() ? "?" : p.filter();
    }

    /** The object's colours from its positions' magnitudes and filters ({@link MagnitudeColours}). */
    public static List<MagnitudeColours.Colour> colours(ObjectEvidence o) {
        return MagnitudeColours.of(o.positions().stream()
                .map(p -> new MagnitudeColours.Measured(p.time().toEpochMilli(), p.filter(), p.magnitude(), p.magnitudeError())).toList());
    }

    private static String number(double v) {
        return Double.isFinite(v) ? String.format(Locale.ROOT, "%.3f", v) : "";
    }

    private static String cell(String text) {
        if (text == null) return "";
        return text.contains(",") || text.contains("\"") ? "\"" + text.replace("\"", "\"\"") + "\"" : text;
    }

    /** A night's date as a file name part: {@code 2024-10-31/11-01} becomes {@code 2024-10-31_11-01}. */
    static String fileDate(String date) {
        return date.replace('/', '_');
    }

    /** The captioned steps of a night's animation, all the same size. */
    public static List<BufferedImage> steps(String object, NightEvidence n) {
        MotionStacks.Steps s = n.steps();
        List<BufferedImage> frames = new ArrayList<>();
        int total = s.steps().size();
        for (int i = 0; i < total; i++) {
            MotionStacks.Step step = s.steps().get(i);
            Instant from = Instant.ofEpochMilli(step.millis());
            List<String> caption = List.of(
                    object + "   " + n.night().date() + "   " + TIME.format(from) + " UTC",
                    "Step " + (i + 1) + " of " + total + ": " + (step.count() == 1 ? "one frame" : step.count()
                            + " frames stacked along the motion") + (s.starsRemoved() ? ", stars removed" : ", stars not removed"),
                    n.night().frames() + (n.night().band() == null ? "" : ", " + n.night().band())
                            + (n.night().detector() == null ? "" : ", " + n.night().detector()));
            frames.add(EvidencePictures.step(s, i, caption, n.night()));
        }
        return frames;
    }

    /**
     * The palette of the GIFs: 250 greys and the colours of the marks and captions, so the stretch keeps its levels and
     * the marks keep their colour (a palette made from the picture can lose a mark of a few pixels).
     */
    static IndexColorModel palette() {
        Color[] extra = {EvidencePictures.MARK, new Color(18, 18, 22), new Color(235, 235, 235), new Color(190, 190, 190),
                Color.WHITE, Color.BLACK};
        int n = 250 + extra.length;
        byte[] r = new byte[n], g = new byte[n], b = new byte[n];
        for (int i = 0; i < 250; i++) {
            int v = Math.round(i * 255f / 249);
            r[i] = g[i] = b[i] = (byte) v;
        }
        for (int i = 0; i < extra.length; i++) {
            r[250 + i] = (byte) extra[i].getRed();
            g[250 + i] = (byte) extra[i].getGreen();
            b[250 + i] = (byte) extra[i].getBlue();
        }
        return new IndexColorModel(8, n, r, g, b);
    }

    /** A picture in {@link #palette()}: each pixel the nearest grey, or an extra colour when it is nearer. */
    static BufferedImage indexed(BufferedImage rgb, IndexColorModel palette) {
        BufferedImage out = new BufferedImage(rgb.getWidth(), rgb.getHeight(), BufferedImage.TYPE_BYTE_INDEXED, palette);
        int size = palette.getMapSize();
        var raster = out.getRaster();
        for (int y = 0; y < rgb.getHeight(); y++) {
            for (int x = 0; x < rgb.getWidth(); x++) {
                int c = rgb.getRGB(x, y), cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
                int grey = Math.round((cr + cg + cb) / 3f * 249 / 255);
                int best = grey, bestDistance = distance(palette, grey, cr, cg, cb);
                for (int i = 250; i < size; i++) {
                    int d = distance(palette, i, cr, cg, cb);
                    if (d < bestDistance) { best = i; bestDistance = d; }
                }
                raster.setSample(x, y, 0, best);
            }
        }
        return out;
    }

    private static int distance(IndexColorModel p, int i, int r, int g, int b) {
        int dr = p.getRed(i) - r, dg = p.getGreen(i) - g, db = p.getBlue(i) - b;
        return dr * dr + dg * dg + db * db;
    }

    /** Writes the frames as a looping GIF. */
    static void gif(List<BufferedImage> frames, File file) throws IOException {
        IndexColorModel palette = palette();
        Files.deleteIfExists(file.toPath());
        try (FileImageOutputStream stream = new FileImageOutputStream(file);
             GifSequenceWriter writer = new GifSequenceWriter(stream,
                     new javax.imageio.ImageTypeSpecifier(indexed(frames.getFirst(), palette)),
                     (int) Math.round(STEP_SECONDS * 1000), true)) {
            for (BufferedImage frame : frames) writer.writeToSequence(indexed(frame, palette));
        }
    }

    /**
     * Writes an object's video with ffmpeg: every night's animation in turn, each shown twice, at full height in
     * {@value #VIDEO_WIDTH}×{@value #VIDEO_HEIGHT}; returns why it failed, or null.
     */
    static String video(List<List<BufferedImage>> animations, File video, File ffmpeg) throws Exception {
        Path work = Files.createTempDirectory("spacepixels-video");
        try {
            int index = 0;
            for (List<BufferedImage> frames : animations) {
                for (int loop = 0; loop < 2; loop++) {
                    for (BufferedImage frame : frames) {
                        ImageIO.write(fitted(frame), "png", work.resolve(String.format(Locale.ROOT, "f%05d.png", index++)).toFile());
                    }
                }
            }
            String encoder = encoder(ffmpeg);
            List<String> command = List.of(ffmpeg.getPath(), "-y", "-loglevel", "error", "-framerate",
                    String.format(Locale.ROOT, "%.3f", 1 / STEP_SECONDS), "-i", work.resolve("f%05d.png").toString(),
                    "-c:v", encoder, "-b:v", "2M", "-r", "25", "-pix_fmt", "yuv420p", video.getPath());
            return run(command, Duration.ofMinutes(10));
        } finally {
            try (var paths = Files.walk(work)) {
                for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    /** A step frame scaled to the video's height, centred on a dark ground. */
    private static BufferedImage fitted(BufferedImage frame) {
        BufferedImage out = new BufferedImage(VIDEO_WIDTH, VIDEO_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(new Color(18, 18, 22));
            g.fillRect(0, 0, VIDEO_WIDTH, VIDEO_HEIGHT);
            double scale = Math.min((VIDEO_HEIGHT - 40.0) / frame.getHeight(), (VIDEO_WIDTH - 40.0) / frame.getWidth());
            int w = (int) Math.round(frame.getWidth() * scale), h = (int) Math.round(frame.getHeight() * scale);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale >= 1.5
                    ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(frame, (VIDEO_WIDTH - w) / 2, (VIDEO_HEIGHT - h) / 2, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** The H.264 encoder this ffmpeg has (libx264, else OpenH264), else MPEG-4 part 2. */
    static String encoder(File ffmpeg) {
        try {
            Process p = new ProcessBuilder(ffmpeg.getPath(), "-hide_banner", "-encoders").redirectErrorStream(true).start();
            String text = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(30, TimeUnit.SECONDS);
            if (text.contains(" libx264 ")) return "libx264";
            if (text.contains(" libopenh264 ")) return "libopenh264";
        } catch (IOException | InterruptedException unreadable) {
            if (unreadable instanceof InterruptedException) Thread.currentThread().interrupt();
        }
        return "mpeg4";
    }

    /** Prints the HTML summary to a PDF with a headless Edge or Chrome, in a profile of its own; returns why it failed, or null. */
    static String pdf(File html, File pdf, File browser) throws Exception {
        Path profile = Files.createTempDirectory("spacepixels-print");
        try {
            String problem = run(List.of(browser.getPath(), "--headless", "--disable-gpu", "--no-first-run",
                    "--user-data-dir=" + profile, "--no-pdf-header-footer", "--print-to-pdf=" + pdf.getAbsolutePath(),
                    html.getAbsoluteFile().toURI().toString()), Duration.ofMinutes(3));
            if (problem != null) return problem;
            return pdf.isFile() && pdf.length() > 0 ? null : "the browser wrote no PDF";
        } finally {
            try (var paths = Files.walk(profile)) {
                for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    try { Files.deleteIfExists(p); } catch (IOException busy) { /* the browser may still hold a file */ }
                }
            }
        }
    }

    /** Runs a program to its end; returns why it failed (its last output), or null. */
    private static String run(List<String> command, Duration limit) throws Exception {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (var in = p.getInputStream()) { in.transferTo(output); } catch (IOException ignored) { }
        });
        reader.start();
        if (!p.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
            p.destroyForcibly();
            return new File(command.getFirst()).getName() + " did not finish in " + limit.toMinutes() + " minutes";
        }
        reader.join(5000);
        if (p.exitValue() == 0) return null;
        String text = output.toString(StandardCharsets.UTF_8).strip();
        if (text.length() > 300) text = "…" + text.substring(text.length() - 300);
        return new File(command.getFirst()).getName() + " failed (exit " + p.exitValue() + ")" + (text.isEmpty() ? "" : ": " + text);
    }

    /** Zips files of the folder under a top folder named {@code key}. */
    private static void zip(File zip, File folder, List<File> files, String key) throws IOException {
        Path base = folder.toPath().toAbsolutePath();
        Set<Path> seen = new LinkedHashSet<>();
        try (OutputStream out = Files.newOutputStream(zip.toPath()); ZipOutputStream z = new ZipOutputStream(out)) {
            for (File f : files) {
                Path p = f.toPath().toAbsolutePath();
                if (!seen.add(p) || !Files.isRegularFile(p)) continue;
                z.putNextEntry(new ZipEntry(key + "/" + base.relativize(p).toString().replace('\\', '/')));
                Files.copy(p, z);
                z.closeEntry();
            }
        }
    }

    private static String esc(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String dataUri(File png) throws IOException {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(png.toPath()));
    }

    static final String CSS = """
            @page { size: A4; margin: 16mm 15mm 16mm 15mm; }
            body { font-family: "Segoe UI", Arial, sans-serif; font-size: 9.6pt; color: #1b1b1f; line-height: 1.42; max-width: 190mm; margin: auto; }
            h1 { font-size: 19pt; margin: 0 0 2mm; line-height: 1.2; }
            h2 { font-size: 13pt; margin: 6mm 0 2mm; border-bottom: 1px solid #ccd; padding-bottom: 1mm; }
            h3 { font-size: 10.5pt; margin: 4mm 0 1.5mm; }
            .sub { color: #555; font-size: 10.5pt; margin-bottom: 1mm; }
            .by { color: #555; margin-bottom: 5mm; }
            table { border-collapse: collapse; width: 100%; margin: 1.5mm 0 3mm; font-size: 8.6pt; }
            th, td { border-bottom: 1px solid #dde; padding: 1.1mm 1.6mm; text-align: left; vertical-align: top; }
            th { background: #f1f2f6; font-weight: 600; }
            td.n, th.n { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
            .page { break-before: page; }
            img { max-width: 100%; display: block; margin: 2mm 0; }
            .cap { color: #555; font-size: 8.4pt; margin: -1mm 0 3mm; }
            .note { background: #f6f7fa; border-left: 3px solid #9aa3c0; padding: 2mm 3mm; margin: 2mm 0 3mm; }
            .files { font-family: Consolas, "Cascadia Mono", monospace; font-size: 7.2pt; line-height: 1.3; overflow-wrap: anywhere; }
            .substacks { display: flex; flex-wrap: wrap; gap: 3mm; margin: 2mm 0 3mm; }
            .substacks img { width: 31%; min-width: 48mm; margin: 0; break-inside: avoid; }
            .orbit-section { break-inside: avoid; margin-top: 3mm; }
            .orbit-table { font-size: 7.4pt; }
            .orbit-table th, .orbit-table td { padding: 0.9mm 1.0mm; }
            .orbit-hero { width: 100%; border-radius: 3px; margin: 2mm 0 2.5mm; }
            .orbit-pair { display: flex; gap: 2.5mm; margin: 0 0 2.5mm; break-inside: avoid; }
            .orbit-pair img { width: calc(50% - 1.25mm); border-radius: 3px; margin: 0; }
            .evidence-page { break-before: page; break-inside: avoid; }
            .evidence-img { width: auto; max-width: 100%; max-height: 235mm; }
            ul { margin: 1mm 0 2mm 5mm; padding-left: 4mm; } li { margin: 0.6mm 0; }
            """;

    /** The summary page: overview, data, method, checks, notes, reproducibility, files, then a section per object. */
    static String html(Pack pack, File folder, Map<String, String> checksums) throws IOException {
        StringBuilder h = new StringBuilder("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>")
                .append(esc(pack.title())).append("</title><style>").append(CSS).append("</style></head><body>\n");
        h.append("<h1>").append(esc(pack.title())).append("</h1>");
        if (pack.subtitle() != null) h.append("<div class=\"sub\">").append(esc(pack.subtitle())).append("</div>");
        h.append("<div class=\"by\">Prepared ").append(DATE.format(Instant.now()));
        if (pack.preparedBy() != null && !pack.preparedBy().isBlank()) h.append(" by ").append(esc(pack.preparedBy()));
        h.append(" with ").append(esc(pack.software())).append(".</div>\n");
        h.append("<h2>Summary</h2><table><tr><th>Object</th><th>Nights (UTC)</th><th class=\"n\">Positions</th>"
                + "<th class=\"n\">Arc (d)</th><th class=\"n\">a (AU)</th><th class=\"n\">e</th><th class=\"n\">i (°)</th>"
                + "<th class=\"n\">Fit RMS</th><th class=\"n\">Largest offset</th>"
                + (hasMagnitudes(pack) ? "<th class=\"n\">G (median, by filter)</th>" : "") + "<th>trkSub</th></tr>\n");
        for (ObjectEvidence o : pack.objects()) {
            h.append("<tr><td><b>").append(esc(o.name())).append("</b></td><td>")
                    .append(esc(String.join(", ", observingNights(o)))).append("</td>")
                    .append(num(o.positions().size())).append(num(String.format(Locale.ROOT, "%.1f", arcDays(o))));
            appendOrbit(h, o.orbit());
            double largest = o.positions().stream().mapToDouble(Position::offsetArcsec).filter(Double::isFinite).max().orElse(Double.NaN);
            h.append(num(Double.isFinite(largest) ? String.format(Locale.ROOT, "%.2f″", largest) : "–"));
            if (hasMagnitudes(pack)) {
                var medians = medianMagnitudes(o);
                List<String> parts = new ArrayList<>();
                medians.forEach((filter, g) -> parts.add(String.format(Locale.ROOT, "%.1f (%s)", g, filter)));
                h.append(num(parts.isEmpty() ? "–" : String.join(", ", parts)));
            }
            h.append("<td>").append(esc(o.trkSub())).append("</td></tr>\n");
        }
        h.append("</table><div class=\"cap\">Orbits are preliminary fits with SpacePixels' own solver to every reported "
                + "position; \"largest offset\" is the largest distance of a reported position from that orbit. The trkSub "
                + "is the object's temporary designation in the ADES file.</div>\n");
        if (pack.about() != null && !pack.about().isEmpty()) {
            h.append("<h2>Data</h2>");
            for (String p : pack.about()) h.append("<p>").append(esc(p)).append("</p>");
        }
        h.append("""
                <h2>How they were found and measured</h2><ul>
                <li><b>Detection, one night at a time.</b> SpacePixels looks for objects that move in straight lines across a
                night's frames, by linking sources visible in single frames and by a shift-and-stack search for fainter
                objects.</li>
                <li><b>Astrometry.</b> Every frame is plate-solved, and positions are reduced against Gaia at mid-exposure.
                Faint objects are measured on stacks of consecutive frames along their motion (ADES note K). The
                uncertainties come from the star width and the signal-to-noise ratio.</li>
                <li><b>Linking nights.</b> An orbit fitted to some nights is predicted to the others. On a night without a
                detection, the predicted path is searched directly in the frames; a place found there is compared with
                control places beside it.</li></ul>
                """);
        if (!pack.checks().isEmpty() || !pack.offsets().isEmpty()) {
            h.append("<h2>Checks</h2>");
            if (!pack.checks().isEmpty()) {
                h.append("<ul>");
                for (String c : pack.checks()) h.append("<li>").append(esc(c)).append("</li>");
                h.append("</ul>\n");
            }
            if (!pack.offsets().isEmpty()) {
                appendOffsets(h, pack.offsets());
            }
        }
        if (!pack.notes().isEmpty()) {
            h.append("<h2>Notes</h2><ul>");
            for (String c : pack.notes()) h.append("<li>").append(esc(c)).append("</li>");
            h.append("</ul>\n");
        }
        appendReproducibility(h, pack, checksums);
        boolean hasManifests = pack.reproduction().sessions().stream()
                .anyMatch(s -> s != null && s.manifestFileName() != null && !s.manifestFileName().isBlank()
                        && s.manifestCsv() != null && !s.manifestCsv().isBlank());
        h.append("<h2>Files</h2><ul><li><b>").append(esc(pack.key())).append("_astrometry_ADES.psv</b>: the observations as "
                + "they would go to the MPC (ADES, PSV).</li><li><b>").append(esc(pack.key())).append("_positions.csv</b>: the "
                + "same positions, with the program, observers, offset from the orbit"
                + (hasMagnitudes(pack) ? ", magnitude" : "") + ", per-position S/N and source FITS files.</li>"
                + "<li><b>REPRODUCE.txt</b>: step-by-step instructions to reproduce this pack from the original frames "
                + "(source data, 16-bit preparation and <code>spacepixels-cli</code> commands).</li>"
                + "<li><b>").append(esc(pack.key())).append("_checksums.sha256</b>: SHA-256 checksums of the exported files.</li>"
                + (hasSettingsFiles(pack)
                        ? "<li><b>settings/</b>: saved session <code>detection_config.json</code> files"
                                + (hasMpcContext(pack) ? ", workspace <code>mpc_context.json</code>" : "")
                                + (!pack.about().isEmpty() || (pack.reproduction().dataSourceNotes() != null && !pack.reproduction().dataSourceNotes().isBlank())
                                        ? " and pack text notes" : "") + ".</li>" : "")
                + (hasManifests
                        ? "<li><b>manifests/</b>: per-session archive frame manifests (original file names and retrieve URLs).</li>" : "")
                + "<li><b>images/&lt;object&gt;/</b>: the evidence, nights, 3D orbit views and per-sub-stack pictures shown here, and an animated GIF per "
                + "night.</li><li><b>video/</b>: where made, an MP4 per object with every night's animation in turn.</li></ul>\n");
        h.append("""
                <h3>How to read the pictures</h3><p>Each <b>evidence</b> picture shows the same frames three ways, centred
                on the object. <i>Stacked on the stars</i>: an ordinary stack, where a moving object smears out or
                disappears. <i>Stacked along the motion</i>: each frame is shifted to follow the object, so the object
                becomes a point and the stars become trails. <i>Stars removed</i>: the same, after subtracting the night's
                static sky (each pixel's median over the frames); it is left out when the object moves too little for that
                median to leave it alone. Long visits use a sample of their frames, spread evenly over the night. In the
                <b>animations</b>, each step stacks about a third of the night's frames along the motion with the static sky
                subtracted, in one fixed window of sky: the object moves between the orange marks while the field stays
                still. A visit of six frames or fewer is shown frame by frame, and where the static sky cannot be
                subtracted, the frames are shown as they are. Every stack leaves out each pixel's highest and lowest value, so cosmic-ray hits do not show, and
                cores of bright stars, which do not subtract cleanly, are shown as background. All pictures use a linear
                stretch; north and east are marked where the plate solution gives them.</p>
                """);
        for (ObjectEvidence o : pack.objects()) appendObject(h, o, folder, hasMagnitudes(pack));
        h.append("</body></html>\n");
        return h.toString();
    }

    private static void appendOrbit(StringBuilder h, Orbit orbit) {
        if (orbit == null) {
            h.append(num("–")).append(num("–")).append(num("–")).append(num("–"));
            return;
        }
        h.append(num(String.format(Locale.ROOT, "%.2f", orbit.aAu()))).append(num(String.format(Locale.ROOT, "%.3f", orbit.e())))
                .append(num(String.format(Locale.ROOT, "%.2f", orbit.iDegrees())))
                .append(num(String.format(Locale.ROOT, "%.2f″", orbit.rmsArcsec())));
    }

    private static String num(Object text) {
        return "<td class=\"n\">" + esc(String.valueOf(text)) + "</td>";
    }

    /** Known-asteroid O − C table (observed minus JPL Horizons) per dataset, under Checks. */
    private static void appendOffsets(StringBuilder h, List<DatasetOffsets> offsets) {
        h.append("<h3>Absolute astrometry: known asteroids vs JPL Horizons (O − C)</h3>"
                + "<table><tr><th>Dataset</th><th class=\"n\">Single frames</th><th class=\"n\">Mean (RA, Dec)</th>"
                + "<th class=\"n\">RMS (RA, Dec)</th><th class=\"n\">Sub-stacks</th><th class=\"n\">Mean (RA, Dec)</th>"
                + "<th class=\"n\">RMS (RA, Dec)</th></tr>\n");
        for (DatasetOffsets d : offsets) {
            h.append("<tr><td>").append(esc(d.dataset())).append("</td>");
            appendOffsetCells(h, d.singleFrames());
            appendOffsetCells(h, d.subStacks());
            h.append("</tr>\n");
        }
        h.append("</table><div class=\"cap\">Observed minus computed (O − C) offsets of known asteroids with JPL Horizons "
                + "orbits (prediction 3σ ≤ 1.0″), measured with the same reduction as the reported objects. Offsets are in "
                + "RA·cos(Dec) and Dec; RMS is about zero (includes the mean).</div>\n");
    }

    private static void appendOffsetCells(StringBuilder h, OffsetStats s) {
        if (s == null || s.positions() <= 0) {
            h.append(num("–")).append(num("–")).append(num("–"));
            return;
        }
        String count = s.positions() + " (" + s.objects() + (s.objects() == 1 ? " object)" : " objects)");
        double meanRa = Math.abs(s.meanRaArcsec()) < 0.005 ? 0.0 : s.meanRaArcsec();
        double meanDec = Math.abs(s.meanDecArcsec()) < 0.005 ? 0.0 : s.meanDecArcsec();
        String mean = Double.isFinite(meanRa) && Double.isFinite(meanDec)
                ? String.format(Locale.ROOT, "%+.2f″, %+.2f″", meanRa, meanDec) : "–";
        String rms = Double.isFinite(s.rmsRaArcsec()) && Double.isFinite(s.rmsDecArcsec())
                ? String.format(Locale.ROOT, "%.2f″, %.2f″", s.rmsRaArcsec(), s.rmsDecArcsec()) : "–";
        h.append(num(count)).append(num(mean)).append(num(rms));
    }

    /** Reproducibility section: software version/commit, pointer to REPRODUCE.txt, per-session settings, and SHA-256 checksums. */
    private static void appendReproducibility(StringBuilder h, Pack pack, Map<String, String> checksums) {
        boolean hasManifests = pack.reproduction().sessions().stream()
                .anyMatch(s -> s != null && s.manifestFileName() != null && !s.manifestFileName().isBlank()
                        && s.manifestCsv() != null && !s.manifestCsv().isBlank());
        h.append("<h2>Reproducibility</h2><ul><li><b>Software:</b> ").append(esc(pack.software()))
                .append("; JTransient ").append(esc(BuildInfo.version("jtransient"))).append(".</li>"
                + "<li><b>How to reproduce:</b> see <code>REPRODUCE.txt</code> for the original archive frames"
                + (hasManifests ? " (with per-session manifests in <code>manifests/</code>)" : "")
                + ", 16-bit FITS preparation details, and the <code>spacepixels-cli</code> commands.</li></ul>\n");
        if (!pack.detectionSettings().isEmpty()) {
            h.append("<h3>Detection settings</h3><table><tr><th>Session</th><th>Key parameters</th><th>Config file</th></tr>\n");
            for (DetectionSettings ds : pack.detectionSettings()) {
                h.append("<tr><td style=\"white-space:nowrap\">").append(esc(ds.session())).append("</td><td>")
                        .append(esc(ds.summary())).append("</td><td class=\"files\">settings/")
                        .append(esc(ds.fileName())).append("</td></tr>\n");
            }
            h.append("</table>\n");
        }
        if (checksums != null && !checksums.isEmpty()) {
            h.append("<h3>Exported file checksums (SHA-256)</h3><table><tr><th>File</th><th>SHA-256</th></tr>\n");
            checksums.forEach((rel, hex) -> h.append("<tr><td class=\"files\">").append(esc(rel))
                    .append("</td><td class=\"files\">").append(esc(hex)).append("</td></tr>\n"));
            h.append("</table><div class=\"cap\">Full file checksums (including the HTML and PDF summaries) are also written to ")
                    .append(esc(pack.key())).append("_checksums.sha256.</div>\n");
        }
    }

    private static double arcDays(ObjectEvidence o) {
        if (o.positions().size() < 2) return 0;
        Instant first = o.positions().stream().map(Position::time).min(Instant::compareTo).orElseThrow();
        Instant last = o.positions().stream().map(Position::time).max(Instant::compareTo).orElseThrow();
        return Duration.between(first, last).toSeconds() / 86400.0;
    }

    /** The picture of a found night's search: the place found beside the control places. */
    static File searchPicture(File folder, ObjectEvidence o, FoundNight f) {
        long sameDate = o.found().stream().filter(x -> f.date().equals(x.date())).count();
        String suffix = sameDate > 1 && f.session() != null && !f.session().isBlank()
                ? "_" + f.session().replaceAll("[^A-Za-z0-9._-]+", "_")
                : "";
        return new File(folder, "images/" + o.name() + "/" + o.name() + "_" + fileDate(f.date()) + suffix + "_search.png");
    }

    /** The static 3D orbit view PNG for an object and view preset ({@code 3d}, {@code top} or {@code edge}). */
    public static File orbitPicture(File folder, ObjectEvidence o, OrbitScene3D.ViewPreset preset) {
        return new File(folder, "images/" + o.name() + "/" + o.name() + "_orbit_" + preset.fileTag() + ".png");
    }

    /** The standalone PNG file of one reported sub-stack (1-based index + UTC time for uniqueness across filters). */
    static File subStackPicture(File folder, ObjectEvidence o, int index, SubStackPicture s) {
        return new File(folder, "images/" + o.name() + "/" + o.name()
                + String.format(Locale.ROOT, "_substack_%02d_%s.png", index + 1, SUBSTACK_FILE_TIME.format(s.time())));
    }

    /** Renders a reported sub-stack with its UTC time, centroid S/N, frame count and filter. */
    static BufferedImage renderSubStack(SubStackPicture s) {
        String timeLabel = SUBSTACK_LABEL_TIME.format(s.time()) + " UTC";
        String snr = s.snr() != null && Double.isFinite(s.snr()) ? String.format(Locale.ROOT, "S/N %.1f", s.snr()) : "S/N –";
        String frames = s.frames() > 0 ? s.frames() + (s.frames() == 1 ? " frame" : " frames") : "";
        String filter = s.filter() != null && !s.filter().isBlank() ? s.filter() : "";
        List<String> parts = new ArrayList<>();
        parts.add(snr);
        if (!frames.isEmpty()) parts.add(frames);
        if (!filter.isEmpty()) parts.add(filter);
        String detail = String.join(" · ", parts);
        String note = s.starsRemoved() ? null : "stars not removed";
        return EvidencePictures.subStack(s.stack(), timeLabel, detail, note, s.night(), 3);
    }

    /** The titles over a found night's stacks: the place found, then each control place, with their signal-to-noise. */
    static List<String> searchTitles(FoundNight f) {
        List<String> titles = new ArrayList<>();
        titles.add(f.snr() == null ? "Found" : String.format(Locale.ROOT, "Found: S/N %.1f", f.snr()));
        for (int i = 1; i < f.stacks().size(); i++) {
            titles.add(i - 1 < f.controlSnr().size() ? String.format(Locale.ROOT, "Control %d: S/N %.1f", i, f.controlSnr().get(i - 1))
                    : "Control " + i);
        }
        return titles;
    }

    /** A found night's search and its fit without the night, for the object's section. */
    private static void appendFound(StringBuilder h, ObjectEvidence o, FoundNight f, File folder) throws IOException {
        long sameDate = o.found().stream().filter(x -> f.date().equals(x.date())).count();
        String title = sameDate > 1 && f.session() != null && !f.session().isBlank()
                ? f.date() + " (" + f.session() + ")" : f.date();
        h.append("<h3>").append(esc(title)).append(": found along the orbit</h3><p>");
        if (f.snr() == null) {
            h.append("The path predicted from ").append(esc(f.predictedFrom())).append(" could not be searched again: ")
                    .append(esc(f.problem() != null ? f.problem() : f.verdict())).append(".</p>\n");
        } else {
            h.append(String.format(Locale.ROOT, "The path predicted from %s alone was searched in %d frames over the "
                            + "prediction's 3σ uncertainty (±%s): %,d places%s. The best place has a signal-to-noise ratio of "
                            + "%.1f, %.2f″ from the prediction. ", esc(f.predictedFrom()), f.frames(),
                    esc(TargetedSearch.arc(f.uncertaintyArcsec()).replace("\"", "″")), f.placesTried(),
                    f.motions() > 1 ? ", following " + f.motions() + " motions" : "", f.snr(), f.offsetArcsec()));
            if (f.controlSnr().isEmpty()) {
                h.append("No control place could be searched.");
            } else {
                String values = String.join(", ", f.controlSnr().stream().map(v -> String.format(Locale.ROOT, "%.1f", v)).toList());
                h.append(TargetedSearch.CONTROLS_BESIDE.equals(f.controls())
                        ? "The same search at " + f.controlSnr().size() + " control places beside the searched region, with as "
                        + "many places tried, reaches " + values + "."
                        : "The best other peak of the same search reaches " + values + ".");
            }
            h.append(" Verdict: ").append(esc(f.verdict())).append(".</p>\n");
            if (!f.stacks().isEmpty()) {
                h.append("<img src=\"").append(dataUri(searchPicture(folder, o, f))).append("\" style=\"width:")
                        .append(Math.min(100, 24 * f.stacks().size())).append("%\" alt=\"").append(esc(o.name()))
                        .append(" found place and control places\">");
                h.append("<div class=\"cap\">The frames stacked along the motion at the place found and at each control "
                        + "place, the control at the motion and offset where its search peaked. Each is drawn from its own sky "
                        + "level with the noise of the first, so a control shows what noise alone looks like.</div>\n");
            }
        }
        if (f.without() == null) {
            if (f.snr() != null && f.problem() != null) h.append("<p>").append(esc(f.problem())).append(".</p>\n");
            return;
        }
        h.append(String.format(Locale.ROOT, "<p>Fitted without this night: a = %.2f AU, e = %.3f, i = %.2f°, fit RMS %.2f″. "
                        + "Its reported positions against that orbit:</p>", f.without().aAu(), f.without().e(),
                f.without().iDegrees(), f.without().rmsArcsec()));
        h.append("<table><tr><th>Time (UTC, mid-exposure)</th><th class=\"n\">Offset (RA, Dec)</th><th class=\"n\">Offset</th>"
                + "<th class=\"n\">3σ uncertainty there</th></tr>\n");
        for (LeftOut p : f.positions()) {
            h.append("<tr><td>").append(p.time().toString().replace("T", " ").replace("Z", "")).append("</td>")
                    .append(num(String.format(Locale.ROOT, "%+.2f″, %+.2f″", p.offsetRaArcsec(), p.offsetDecArcsec())))
                    .append(num(String.format(Locale.ROOT, "%.2f″", p.offsetArcsec())))
                    .append(num(Double.isFinite(p.uncertaintyArcsec()) ? String.format(Locale.ROOT, "%.2f″", p.uncertaintyArcsec()) : "–"))
                    .append("</tr>\n");
        }
        h.append("</table>\n");
    }

    /** "2 nights" or, when a night had several visits, "2 nights (3 visits)". */
    static String nightsAndVisits(ObjectEvidence o) {
        int nights = observingNights(o).size(), visits = o.nights().size();
        String text = nights + (nights == 1 ? " night" : " nights");
        return visits > nights ? text + " (" + visits + " visits)" : text;
    }

    private static void appendObject(StringBuilder h, ObjectEvidence o, File folder, boolean magnitudes) throws IOException {
        h.append("<div class=\"page\"></div><h1>").append(esc(o.name())).append("</h1><div class=\"sub\">")
                .append(nightsAndVisits(o)).append(", ").append(o.positions().size())
                .append(" positions over ").append(String.format(Locale.ROOT, "%.1f", arcDays(o))).append(" days");
        if (o.orbit() != null) {
            h.append(String.format(Locale.ROOT, " · a = %.2f AU, e = %.3f, i = %.2f° (epoch %s) · fit RMS %.2f″", o.orbit().aAu(),
                    o.orbit().e(), o.orbit().iDegrees(), esc(o.orbit().epoch()), o.orbit().rmsArcsec()));
        }
        if (o.trkSub() != null) h.append(" · trkSub ").append(esc(o.trkSub()));
        h.append("</div>\n<table><tr><th>Night (UTC)</th><th>Program</th><th>Observers</th><th>Detector, filter</th>"
                + "<th class=\"n\">Frames</th><th>How</th><th class=\"n\">S/N</th><th class=\"n\">Positions</th>"
                + "<th class=\"n\">Motion</th></tr>\n");
        for (NightEvidence n : o.nights()) {
            var night = n.night();
            String detector = String.join(", ", java.util.stream.Stream.of(night.detector(), night.band()).filter(s -> s != null && !s.isBlank()).toList());
            Double snr = night.trio().snr();
            h.append("<tr><td>").append(esc(night.date())).append("<br><span class=\"cap\">").append(esc(night.times())).append("</span></td><td>")
                    .append("<span style=\"white-space:nowrap\">").append(esc(n.program() == null ? "–" : n.program())).append("</span></td><td>").append(esc(n.observers() == null ? "–" : n.observers()))
                    .append("</td><td>").append(esc(detector.isEmpty() ? "–" : detector)).append("</td>").append(num(night.frames()))
                    .append("<td>").append(esc(n.how())).append("</td>").append(num(snr == null ? "–" : String.format(Locale.ROOT, "%.1f", snr)))
                    .append(num(n.positions())).append(num(n.motion() == null ? "–" : n.motion())).append("</tr>\n");
        }
        h.append("</table><div class=\"cap\">Frames: those used for the pictures, of the night's frames on the object's path. "
                + "S/N: the object's signal-to-noise ratio in the stack along the motion. Motion: rate and position angle (east "
                + "of north) between the night's first and last reported positions.</div>\n");
        File strip = new File(folder, "images/" + o.name() + "/" + o.name() + "_nights.png");
        h.append("<img src=\"").append(dataUri(strip)).append("\" style=\"width:").append(Math.min(100, 22 * o.nights().size()))
                .append("%\" alt=\"").append(esc(o.name())).append(" on each night\">");
        h.append("<div class=\"cap\">").append(esc(o.name())).append(" on each night: stacked along its motion, with the static sky subtracted where it could be.</div>\n");
        h.append("<h3>Reported positions</h3><table><tr><th>Time (UTC, mid-exposure)</th><th class=\"n\">RA (°)</th>"
                + "<th class=\"n\">Dec (°)</th><th class=\"n\">σ</th><th class=\"n\">Exposure</th><th>Notes</th>"
                + "<th class=\"n\">Offset from orbit (RA, Dec)</th>" + (magnitudes ? "<th class=\"n\">G</th>" : "") + "</tr>\n");
        for (Position p : o.positions()) {
            h.append("<tr><td>").append(p.time().toString().replace("T", " ").replace("Z", "")).append("</td>")
                    .append(num(String.format(Locale.ROOT, "%.6f", p.raDegrees()))).append(num(String.format(Locale.ROOT, "%+.6f", p.decDegrees())))
                    .append(num(String.format(Locale.ROOT, "%.2f″", p.sigmaArcsec()))).append(num(String.format(Locale.ROOT, "%.0f s", p.exposureSeconds())))
                    .append("<td>").append(p.stack() ? "stack" : "").append("</td>")
                    .append(num(Double.isFinite(p.offsetRaArcsec()) ? String.format(Locale.ROOT, "%+.2f″, %+.2f″", p.offsetRaArcsec(), p.offsetDecArcsec()) : "–"));
            if (magnitudes) {
                h.append(num(Double.isFinite(p.magnitude())
                        ? String.format(Locale.ROOT, "%.2f ± %.2f (%s)", p.magnitude(), p.magnitudeError(), filterName(p)) : "–"));
            }
            h.append("</tr>\n");
        }
        h.append("</table>\n");
        if (magnitudes) {
            h.append("<div class=\"cap\">G: approximate Gaia G-referenced magnitude, measured through the filter in brackets.");
            for (MagnitudeColours.Colour c : colours(o)) {
                h.append(" ").append(esc(c.text())).append(", from magnitudes in the two filters at most ")
                        .append(MagnitudeColours.PAIR_MILLIS / 60_000).append(" minutes apart");
                if (c.first().equals("r") && c.second().equals("i")) {
                    h.append(String.format(Locale.ROOT, " (asteroids: %+.2f to %+.2f)", MagnitudeColours.ASTEROID_R_MINUS_I_MIN,
                            MagnitudeColours.ASTEROID_R_MINUS_I_MAX));
                }
                h.append(".");
            }
            h.append("</div>\n");
        }
        appendProvenance(h, o);
        appendSubStacks(h, o, folder);
        for (String note : o.notes()) h.append("<div class=\"note\">").append(esc(note)).append("</div>\n");
        for (FoundNight f : o.found()) appendFound(h, o, f, folder);
        appendOrbitViews(h, o, folder);
        File evidence = new File(folder, "images/" + o.name() + "/" + o.name() + "_evidence.png");
        h.append("<div class=\"evidence-page\"><h3>").append(esc(o.name())).append(": the evidence on each night</h3>");
        if (o.nights().size() <= 3) {
            h.append("<img src=\"").append(dataUri(evidence)).append("\" style=\"width:100%\" alt=\"")
                    .append(esc(o.name())).append(" evidence\">");
        } else {
            h.append("<img class=\"evidence-img\" src=\"").append(dataUri(evidence)).append("\" alt=\"")
                    .append(esc(o.name())).append(" evidence\">");
        }
        h.append("<div class=\"cap\">The same frames stacked on the stars, along the motion, and along the motion with the "
                + "static sky subtracted.</div></div>\n");
    }

    /** Orbital elements comparison (SpacePixels built-in and optional Find_Orb) plus 3D perspective, top-down and edge-on orbit views. */
    private static void appendOrbitViews(StringBuilder h, ObjectEvidence o, File folder) throws IOException {
        OrbitSolutions sol = o.orbitSolutions();
        if (sol == null || !sol.available()) return;
        File hero = orbitPicture(folder, o, OrbitScene3D.ViewPreset.PERSPECTIVE_3D);
        File top = orbitPicture(folder, o, OrbitScene3D.ViewPreset.TOP_DOWN);
        File edge = orbitPicture(folder, o, OrbitScene3D.ViewPreset.EDGE_ON);
        if (!hero.isFile()) return;
        boolean hasFindOrb = sol.findOrb() != null;
        boolean showExtra = (sol.internal() != null && (sol.internal().absoluteMagnitude() != null || sol.internal().uncertainty() != null || sol.internal().earthMoid() != null))
                || (hasFindOrb && (sol.findOrb().absoluteMagnitude() != null || sol.findOrb().uncertainty() != null || sol.findOrb().earthMoid() != null));
        h.append("<div class=\"orbit-section\"><h3>3D orbit");
        if (hasFindOrb) h.append(" (SpacePixels &amp; Find_Orb)");
        h.append("</h3>\n");
        h.append("<table class=\"orbit-table\"><tr><th>Solver</th><th class=\"n\">a (AU)</th><th class=\"n\">e</th><th class=\"n\">i (°)</th>"
                + "<th class=\"n\">q (AU)</th><th class=\"n\">Ω (°)</th><th class=\"n\">ω (°)</th><th class=\"n\">M (°)</th>");
        if (showExtra) h.append("<th class=\"n\">H</th><th class=\"n\">U</th><th class=\"n\">MOID (AU)</th>");
        h.append("<th class=\"n\">RMS</th></tr>\n");
        if (sol.internal() != null) appendOrbitRow(h, "SpacePixels", sol.internal(), showExtra);
        if (hasFindOrb) appendOrbitRow(h, "Find_Orb", sol.findOrb(), showExtra);
        h.append("</table>\n");
        h.append("<img class=\"orbit-hero\" src=\"").append(dataUri(hero)).append("\" alt=\"")
                .append(esc(o.name())).append(" 3D perspective orbit\">\n");
        if (top.isFile() && edge.isFile()) {
            h.append("<div class=\"orbit-pair\"><img src=\"").append(dataUri(top)).append("\" alt=\"")
                    .append(esc(o.name())).append(" top-down ecliptic orbit\"><img src=\"").append(dataUri(edge))
                    .append("\" alt=\"").append(esc(o.name())).append(" edge-on inclination orbit\"></div>\n");
        }
        h.append("<div class=\"cap\">Three views of the fitted J2000 ecliptic orbit at epoch ")
                .append(esc(sol.primary().epochIso() == null ? "" : sol.primary().epochIso().substring(0, Math.min(10, sol.primary().epochIso().length()))))
                .append(": 3D perspective (top), north ecliptic pole top-down (bottom left), and edge-on along the line of nodes (bottom right). ")
                .append(sol.internal() != null ? "Cyan: SpacePixels built-in fit" : "Cyan: Find_Orb fit");
        if (!sol.samples().isEmpty()) h.append(" with ").append(sol.samples().size()).append("-orbit uncertainty cloud");
        if (sol.comparison() != null) h.append("; dashed violet: Find_Orb cross-check");
        h.append(". Solid segments lie north of the ecliptic, dashed south; yellow crosses mark observed nights and the dashed blue line shows the Earth–object sightline.</div></div>\n");
    }

    private static void appendOrbitRow(StringBuilder h, String label, FindOrb.Orbit orb, boolean showExtra) {
        h.append("<tr><td>").append(esc(label)).append("</td>")
                .append(num(fmtValSig(orb.a(), orb.aSigma(), 4)))
                .append(num(fmtValSig(orb.e(), orb.eSigma(), 4)))
                .append(num(fmtValSig(orb.i(), orb.iSigma(), 2)))
                .append(num(fmtValSig(orb.q(), orb.qSigma(), 4)))
                .append(num(Double.isFinite(orb.ascendingNode()) ? String.format(Locale.ROOT, "%.2f", orb.ascendingNode()) : "–"))
                .append(num(Double.isFinite(orb.argumentOfPerihelion()) ? String.format(Locale.ROOT, "%.2f", orb.argumentOfPerihelion()) : "–"))
                .append(num(Double.isFinite(orb.meanAnomaly()) ? String.format(Locale.ROOT, "%.2f", orb.meanAnomaly()) : "–"));
        if (showExtra) {
            h.append(num(orb.absoluteMagnitude() != null && Double.isFinite(orb.absoluteMagnitude())
                    ? String.format(Locale.ROOT, "%.2f", orb.absoluteMagnitude()) : "–"));
            h.append(num(orb.uncertainty() != null && Double.isFinite(orb.uncertainty())
                    ? String.format(Locale.ROOT, "%.1f", orb.uncertainty()) : "–"));
            h.append(num(orb.earthMoid() != null && Double.isFinite(orb.earthMoid())
                    ? String.format(Locale.ROOT, "%.3f", orb.earthMoid()) : "–"));
        }
        h.append(num(orb.rmsArcsec() != null && Double.isFinite(orb.rmsArcsec())
                ? String.format(Locale.ROOT, "%.2f″", orb.rmsArcsec()) : "–")).append("</tr>\n");
    }

    private static String fmtValSig(double val, Double sig, int decimals) {
        if (!Double.isFinite(val)) return "–";
        String fmt = "%." + decimals + "f";
        String base = String.format(Locale.ROOT, fmt, val);
        if (sig != null && Double.isFinite(sig) && sig > 0) {
            return base + "\u2009±\u2009" + String.format(Locale.ROOT, fmt, sig);
        }
        return base;
    }

    /** Per-position provenance table: filter, that position's own S/N, single frame or sub-stack, and source FITS files with DATE-OBS. */
    private static void appendProvenance(StringBuilder h, ObjectEvidence o) {
        if (o.positions().isEmpty()) return;
        h.append("<h3>Position provenance</h3><table><tr><th>Time (UTC)</th><th>Filter</th><th class=\"n\">S/N</th>"
                + "<th>Measured on</th><th>FITS files (DATE-OBS)</th></tr>\n");
        for (Position p : o.positions()) {
            String filter = p.filter() == null || p.filter().isBlank() ? "–" : p.filter();
            String snr = p.snr() != null && Double.isFinite(p.snr()) ? String.format(Locale.ROOT, "%.1f", p.snr()) : "–";
            String how = p.stack()
                    ? (p.frames().isEmpty() ? "sub-stack" : "sub-stack (" + p.frames().size() + " frames)")
                    : "single frame";
            String files = formatSourceFrames(p.frames());
            h.append("<tr><td style=\"white-space:nowrap\">").append(p.time().toString().replace("T", " ").replace("Z", "")).append("</td>")
                    .append("<td>").append(esc(filter)).append("</td>")
                    .append(num(snr))
                    .append("<td style=\"white-space:nowrap\">").append(esc(how)).append("</td>")
                    .append(files.isEmpty() ? "<td>–</td>" : "<td class=\"files\">" + esc(files) + "</td>")
                    .append("</tr>\n");
        }
        h.append("</table><div class=\"cap\">Each row matches one reported position: its filter, that position's own "
                + "centroid S/N (not the whole night's stack), whether it was measured on a single frame or a sub-stack, "
                + "and the original FITS file name(s) with header DATE-OBS (exposure start, UTC).</div>\n");
    }

    /** One picture per reported sub-stack, labelled with its UTC time, centroid S/N, frame count and filter. */
    private static void appendSubStacks(StringBuilder h, ObjectEvidence o, File folder) throws IOException {
        List<Integer> drawn = new ArrayList<>();
        for (int i = 0; i < o.subStacks().size(); i++) {
            SubStackPicture s = o.subStacks().get(i);
            if (s != null && s.stack() != null) drawn.add(i);
        }
        if (drawn.isEmpty()) return;
        h.append("<h3>Reported sub-stacks</h3><div class=\"substacks\">\n");
        for (int i : drawn) {
            SubStackPicture s = o.subStacks().get(i);
            File png = subStackPicture(folder, o, i, s);
            h.append("<img src=\"").append(dataUri(png)).append("\" alt=\"").append(esc(o.name())).append(" sub-stack ")
                    .append(SUBSTACK_LABEL_TIME.format(s.time())).append(" UTC\">\n");
        }
        h.append("</div><div class=\"cap\">One picture per reported sub-stack, stacked along the motion from that "
                + "sub-stack's own frames (stars removed where the object moved far enough), labelled with its "
                + "mid-exposure UTC time, centroid S/N, frame count and filter.</div>\n");
    }

    /** The README: what each file is. */
    static String readme(Pack pack, boolean pdf, boolean hasSettings, boolean hasManifests) {
        String k = pack.key();
        StringBuilder r = new StringBuilder(pack.title()).append('\n');
        if (pack.subtitle() != null) r.append(pack.subtitle()).append('\n');
        r.append("Prepared ").append(DATE.format(Instant.now()));
        if (pack.preparedBy() != null && !pack.preparedBy().isBlank()) r.append(" by ").append(pack.preparedBy());
        r.append(" with ").append(pack.software()).append("\n\n");
        r.append(pdf ? k + "_summary.pdf" : k + "_summary.html").append("    Start here: the objects, how they were found, the checks, pictures and positions.\n");
        if (pdf) r.append(k).append("_summary.html    The same summary as a web page.\n");
        r.append(k).append("_astrometry_ADES.psv    The observations as they would go to the MPC (ADES, PSV).\n");
        r.append(k).append("_positions.csv    The same positions, with program, observers, offset from the orbit")
                .append(hasMagnitudes(pack) ? ", magnitude" : "").append(", S/N and source FITS files.\n");
        r.append("REPRODUCE.txt    Step-by-step instructions to reproduce this pack from the original frames.\n");
        r.append(k).append("_checksums.sha256    SHA-256 checksums of the exported files.\n");
        if (hasSettings) {
            r.append("settings/    Saved session detection_config.json files")
                    .append(hasMpcContext(pack) ? ", workspace mpc_context.json" : "")
                    .append(!pack.about().isEmpty() || (pack.reproduction().dataSourceNotes() != null && !pack.reproduction().dataSourceNotes().isBlank())
                            ? " and pack text notes" : "")
                    .append(".\n");
        }
        if (hasManifests) r.append("manifests/    Per-session archive frame manifests (original file names and retrieve URLs).\n");
        r.append("images/<object>/    Evidence, nights, 3D orbit views and per-sub-stack pictures (PNG), and an animated GIF per night.\n");
        r.append("video/    Where made: an MP4 per object (").append(VIDEO_WIDTH).append('x').append(VIDEO_HEIGHT)
                .append("), every night's animation in turn.\n");
        return r.toString();
    }

    /**
     * Step-by-step plain-text reproduction guide ({@code REPRODUCE.txt}): original archive frames, 16-bit FITS
     * conversion and preparation per session, copy-pasteable {@code spacepixels-cli} commands with generic paths,
     * external tools and checksum verification.
     */
    static String reproduce(Pack pack, boolean hasManifests) {
        Reproduction rep = pack.reproduction();
        String k = pack.key();
        StringBuilder out = new StringBuilder();
        out.append("HOW TO REPRODUCE: ").append(pack.title()).append('\n');
        if (pack.subtitle() != null && !pack.subtitle().isBlank()) out.append(pack.subtitle()).append('\n');
        out.append("Prepared ").append(DATE.format(Instant.now()));
        if (pack.preparedBy() != null && !pack.preparedBy().isBlank()) out.append(" by ").append(pack.preparedBy());
        out.append(" with ").append(pack.software()).append("; JTransient ").append(BuildInfo.version("jtransient")).append(".\n\n");

        // 1. Workspace directory structure and original data
        out.append("1. WORKSPACE DIRECTORY STRUCTURE AND ORIGINAL DATA\n");
        out.append("--------------------------------------------------\n");
        boolean hasMpcCtx = hasMpcContext(pack);
        List<SessionProvenance> sessions = rep.sessions();
        if (!sessions.isEmpty() || hasMpcCtx) {
            out.append("Arrange the downloaded original frames and data-quality masks in the workspace layout below\n");
            out.append("(each session holds its original FITS/.fits.fz exposures and optional dq_masks/ subfolder):\n\n");
            out.append("  <workspace>/\n");
            if (hasMpcCtx) {
                out.append("    mpc_context.json                       # copy from settings/mpc_context.json (telescope, observers, programs)\n");
            }
            for (SessionProvenance s : sessions) {
                if (s == null || s.session() == null || s.session().isBlank()) continue;
                boolean hasMf = s.manifestFileName() != null && !s.manifestFileName().isBlank()
                        && s.manifestCsv() != null && !s.manifestCsv().isBlank();
                boolean hasMaskUrls = hasMf && manifestHasDqMaskUrls(s.manifestCsv());
                out.append("    ").append(s.session()).append("/\n");
                String frameWord = s.frameCount() > 0
                        ? s.frameCount() + (s.frameCount() == 1 ? " original frame" : " original frames")
                        : "original frames";
                out.append("      <").append(frameWord).append(">");
                if (hasMf) out.append("   # download via manifests/").append(s.manifestFileName());
                out.append('\n');
                if (s.dqMaskCount() > 0) {
                    String maskWord = s.dqMaskCount() + (s.dqMaskCount() == 1 ? " data-quality mask" : " data-quality masks");
                    out.append("      dq_masks/\n");
                    out.append("        <").append(maskWord).append(">");
                    if (hasMaskUrls) out.append("   # download via dq_mask_url in manifests/").append(s.manifestFileName());
                    out.append('\n');
                }
            }
            out.append('\n');
        }
        if (rep.dataSourceNotes() != null && !rep.dataSourceNotes().isBlank()) {
            out.append(rep.dataSourceNotes().replace("\r\n", "\n").replace("\r", "\n").strip()).append("\n\n");
        }
        out.append("Every reported position's original exposure filename(s) and header DATE-OBS (UTC exposure start)\n");
        out.append("are listed in ").append(k).append("_positions.csv (fits_files column) and in the summary's Position\n");
        out.append("provenance tables.\n");
        if (hasManifests) {
            out.append("\nPer-session archive manifests (exact filenames and retrieve URLs) are bundled in manifests/:\n");
            for (SessionProvenance s : sessions) {
                if (s != null && s.manifestFileName() != null && !s.manifestFileName().isBlank()
                        && s.manifestCsv() != null && !s.manifestCsv().isBlank()) {
                    out.append("  - manifests/").append(s.manifestFileName());
                    List<String> counts = new ArrayList<>();
                    if (s.frameCount() > 0) counts.add(s.frameCount() + (s.frameCount() == 1 ? " frame" : " frames"));
                    if (s.dqMaskCount() > 0 && manifestHasDqMaskUrls(s.manifestCsv())) {
                        counts.add(s.dqMaskCount() + (s.dqMaskCount() == 1 ? " DQ mask" : " DQ masks"));
                    }
                    if (!counts.isEmpty()) out.append(" (").append(String.join(" + ", counts)).append(')');
                    out.append('\n');
                }
            }
        }
        out.append('\n');

        // 2. 16-bit conversion, alignment and session preparation
        out.append("2. 16-BIT CONVERSION, ALIGNMENT AND SESSION PREPARATION\n");
        out.append("-------------------------------------------------------\n");
        out.append("SpacePixels detection operates on unsigned 16-bit monochrome FITS sequences (BITPIX=16,\n");
        out.append("BZERO=32768). During 'prepare', floating-point, compressed (.fits.fz) or multi-channel FITS\n");
        out.append("inputs are converted to 16-bit unsigned monochrome using a single sequence-wide linear\n");
        out.append("transform (no non-linear stretch; exact linear scale recorded in FITS headers SPPSCALE and\n");
        out.append("SPPOFF; zero registration fill preserved; DATE-OBS, EXPTIME, FILTER, DETPOS and observing-site\n");
        out.append("cards preserved). Unaligned sessions are star-registered (Siril or SpacePixels' own aligner)\n");
        out.append("into prepared_<timestamp>/, and any data-quality masks placed in <session>/dq_masks/ are\n");
        out.append("converted into derived excluded areas (excluded_areas.json).\n");
        if (!rep.sessions().isEmpty()) {
            out.append("\nRecorded per-session preparation in this pack:\n");
            for (SessionProvenance s : rep.sessions()) {
                if (s == null) continue;
                out.append("\n  ").append(s.session());
                List<String> tags = new ArrayList<>();
                if (s.role() != null && !s.role().isBlank()) tags.add(s.role());
                if (s.frameCount() > 0) tags.add(s.frameCount() + (s.frameCount() == 1 ? " frame" : " frames"));
                if (!tags.isEmpty()) out.append(" (").append(String.join(", ", tags)).append(')');
                out.append('\n');
                if (s.preparation() != null && !s.preparation().isBlank()) {
                    out.append("    Alignment / prep: ").append(s.preparation()).append('\n');
                }
                if (s.conversion() != null && !s.conversion().isBlank()) {
                    out.append("    16-bit scaling:   ").append(s.conversion()).append('\n');
                }
                if (s.astrometry() != null && !s.astrometry().isBlank()) {
                    out.append("    Astrometry:       ").append(s.astrometry()).append('\n');
                }
                if (s.masks() != null && !s.masks().isBlank()) {
                    out.append("    Masks / regions:  ").append(s.masks()).append('\n');
                }
                if (s.configFile() != null && !s.configFile().isBlank()) {
                    out.append("    Detection config: settings/").append(s.configFile()).append('\n');
                }
                if (s.manifestFileName() != null && !s.manifestFileName().isBlank()
                        && s.manifestCsv() != null && !s.manifestCsv().isBlank()) {
                    out.append("    Frame manifest:   manifests/").append(s.manifestFileName()).append('\n');
                }
            }
        }
        out.append('\n');

        // 3. Reproducing with spacepixels-cli
        out.append("3. REPRODUCING WITH spacepixels-cli\n");
        out.append("-----------------------------------\n");
        out.append("Build or install ").append(pack.software()).append(", place each session's original frames\n");
        out.append("in <workspace>/<session>/ (with any data-quality masks in <workspace>/<session>/dq_masks/\n");
        out.append("and optional observer/program metadata in <workspace>/mpc_context.json), then run:\n\n");

        // 3a. init
        out.append("  # 3.1 Initialise the workspace");
        if (hasMpcCtx) out.append(" and copy the attached telescope/observer metadata");
        out.append('\n');
        out.append("  spacepixels-cli init <workspace>");
        if (rep.observatoryCode() != null && !rep.observatoryCode().isBlank()) {
            out.append(" --site ").append(rep.observatoryCode());
        } else {
            out.append(" --site <IAU_CODE>");
        }
        out.append('\n');
        if (hasMpcCtx) {
            out.append("  cp settings/mpc_context.json <workspace>/mpc_context.json\n");
        }
        out.append('\n');

        // 3b. prepare
        out.append("  # 3.2 Convert to 16-bit unsigned monochrome FITS and align where needed\n");
        if (sessions.isEmpty()) {
            out.append("  spacepixels-cli prepare --workspace <workspace>\n");
        } else {
            Map<String, List<String>> prepareGroups = new LinkedHashMap<>();
            for (SessionProvenance s : sessions) {
                if (s == null) continue;
                StringBuilder opts = new StringBuilder();
                if ("SIRIL".equalsIgnoreCase(s.alignmentEngine())) opts.append(" --siril <siril-cli>");
                else if ("SPACEPIXELS".equalsIgnoreCase(s.alignmentEngine())) opts.append(" --align spacepixels");
                if (s.negativeValuesOption() != null && !s.negativeValuesOption().isBlank()
                        && !"offset".equalsIgnoreCase(s.negativeValuesOption())) {
                    opts.append(" --negative-values ").append(s.negativeValuesOption());
                }
                if (s.outliersOption() != null && !s.outliersOption().isBlank()
                        && !"stop".equalsIgnoreCase(s.outliersOption())) {
                    opts.append(" --outliers ").append(s.outliersOption());
                }
                prepareGroups.computeIfAbsent(opts.toString(), unused -> new ArrayList<>()).add(s.session());
            }
            prepareGroups.forEach((opts, names) -> out.append("  spacepixels-cli prepare ")
                    .append(String.join(" ", names)).append(opts).append(" --workspace <workspace>\n"));
        }
        out.append('\n');

        // 3c. solve
        out.append("  # 3.3 Plate-solve, fetch Gaia catalogue, fit plate correction and known-object predictions\n");
        if (sessions.isEmpty()) {
            out.append("  spacepixels-cli solve --gaia dr3 --workspace <workspace>\n");
        } else {
            Map<String, List<String>> solveGroups = new LinkedHashMap<>();
            for (SessionProvenance s : sessions) {
                if (s == null) continue;
                String gaia = s.gaiaReleaseOption() == null || s.gaiaReleaseOption().isBlank()
                        ? "dr3" : s.gaiaReleaseOption().toLowerCase(Locale.ROOT);
                solveGroups.computeIfAbsent(gaia, unused -> new ArrayList<>()).add(s.session());
            }
            solveGroups.forEach((gaia, names) -> out.append("  spacepixels-cli solve ")
                    .append(String.join(" ", names)).append(" --gaia ").append(gaia).append(" --workspace <workspace>\n"));
        }
        out.append('\n');

        // 3d. detect
        List<String> detectedSessions = new ArrayList<>();
        out.append("  # 3.4 Run detection with each session's saved configuration (--auto-tune off reproduces exact parameters)\n");
        if (!pack.detectionSettings().isEmpty()) {
            for (DetectionSettings ds : pack.detectionSettings()) {
                if (ds == null || ds.session() == null || ds.fileName() == null) continue;
                detectedSessions.add(ds.session());
                out.append("  spacepixels-cli detect ").append(ds.session())
                        .append(" --profile settings/").append(ds.fileName())
                        .append(" --auto-tune off --workspace <workspace>\n");
            }
        } else {
            for (SessionProvenance s : sessions) {
                if (s != null && "detected".equalsIgnoreCase(s.role())) detectedSessions.add(s.session());
            }
            if (detectedSessions.isEmpty()) {
                out.append("  spacepixels-cli detect --workspace <workspace>\n");
            } else {
                out.append("  spacepixels-cli detect ").append(String.join(" ", detectedSessions))
                        .append(" --workspace <workspace>\n");
            }
        }
        out.append('\n');

        // 3e. identify and itf
        String detArg = detectedSessions.isEmpty() ? "" : " " + String.join(" ", detectedSessions);
        out.append("  # 3.5 Run deep known-object (JPL + SkyBoT, no magnitude limit) and MPC ITF checks\n");
        out.append("  spacepixels-cli identify").append(detArg).append(" --workspace <workspace>\n");
        out.append("  spacepixels-cli itf").append(detArg).append(" --workspace <workspace>\n\n");

        // 3f. link, object, recover
        out.append("  # 3.6 Link detections across nights, save linked object files and recover non-detected nights\n");
        if (detectedSessions.size() != 1) {
            out.append("  spacepixels-cli link").append(detArg).append(" --workspace <workspace>\n");
        }
        Map<String, Integer> sessionFrameCounts = new LinkedHashMap<>();
        for (SessionProvenance s : sessions) {
            if (s != null && s.session() != null && s.frameCount() > 0) {
                sessionFrameCounts.put(s.session(), s.frameCount());
            }
        }
        out.append("  # For each multi-night object, save its linked detection keys (from 'link' output):\n");
        for (ObjectEvidence o : pack.objects()) {
            out.append("  spacepixels-cli object ").append(o.name())
                    .append(" <session/detections_...#id ...> --workspace <workspace>\n");
            if (!o.found().isEmpty()) {
                List<FoundNight> searchable = new ArrayList<>();
                List<FoundNight> fewFrame = new ArrayList<>();
                for (FoundNight f : o.found()) {
                    int fc = f.frames() > 0 ? f.frames() : sessionFrameCounts.getOrDefault(f.session(), 0);
                    if (fc > 0 && fc < 3) fewFrame.add(f);
                    else searchable.add(f);
                }
                if (!searchable.isEmpty()) {
                    out.append("  # Search and record recovered nights (>= 3 frames along the predicted path):\n");
                    for (FoundNight f : searchable) {
                        out.append("  spacepixels-cli recover --object ").append(o.name())
                                .append(" --session ").append(f.session())
                                .append(" --save --workspace <workspace>\n");
                    }
                }
                if (!fewFrame.isEmpty()) {
                    out.append("  # Single-/two-frame archival recovery (")
                            .append(String.join(", ", fewFrame.stream().map(FoundNight::session).toList()))
                            .append("): the automated path search requires >= 3 frames.\n");
                    out.append("  # Measure the recorded position directly (clear centroid, S/N >= 5; no path search or board):\n");
                    for (FoundNight f : fewFrame) {
                        List<String> measures = measureSpecs(o, f);
                        if (measures.isEmpty()) {
                            out.append("  #   no recorded position for ").append(f.session())
                                    .append(" in this pack; add --measure <session>@<ra>,<dec> if the object is known there\n");
                        } else {
                            out.append("  spacepixels-cli object ").append(o.name());
                            for (String measure : measures) out.append(" --measure ").append(measure);
                            out.append(" --workspace <workspace>\n");
                        }
                    }
                }
                out.append("  spacepixels-cli identify --object ").append(o.name()).append(" --workspace <workspace>\n");
            }
        }
        out.append('\n');

        // 3g. offsets (when present)
        if (!pack.offsets().isEmpty()) {
            out.append("  # 3.7 Measure known-asteroid O - C against JPL Horizons (single frames and sub-stacks)\n");
            for (DatasetOffsets d : pack.offsets()) {
                String slug = d.dataset().replaceAll("[^A-Za-z0-9._-]+", "_").toLowerCase(Locale.ROOT);
                String targetSessions = !d.sessions().isEmpty()
                        ? String.join(" ", d.sessions())
                        : (pack.offsets().size() == 1 && !detectedSessions.isEmpty()
                                ? String.join(" ", detectedSessions)
                                : "<sessions for " + d.dataset() + ">");
                out.append("  spacepixels-cli offsets ").append(targetSessions)
                        .append(" --sub-stacks --workspace <workspace> > offsets_").append(slug).append(".json\n");
            }
            out.append('\n');
        }

        // 3h. evidence
        out.append("  # 3.8 Build this evidence pack (add --test-mpc <your-email> to also check with the MPC test service)\n");
        List<String> objNames = pack.objects().stream().map(ObjectEvidence::name).toList();
        out.append("  spacepixels-cli evidence --workspace <workspace> --object ")
                .append(String.join(",", objNames)).append(" --out <pack_out>");
        if (pack.title() != null && !pack.title().isBlank()) out.append(" --title ").append(cliQuote(pack.title()));
        if (pack.subtitle() != null && !pack.subtitle().isBlank()) out.append(" --subtitle ").append(cliQuote(pack.subtitle()));
        if (pack.about() != null && !pack.about().isEmpty()) out.append(" --about settings/about.txt");
        if (rep.dataSourceNotes() != null && !rep.dataSourceNotes().isBlank()) out.append(" --reproduce settings/reproduce_notes.txt");
        for (DatasetOffsets d : pack.offsets()) {
            String slug = d.dataset().replaceAll("[^A-Za-z0-9._-]+", "_").toLowerCase(Locale.ROOT);
            out.append(" --offsets ").append(cliQuote(d.dataset() + "=offsets_" + slug + ".json"));
        }
        out.append(" --check-schema\n\n");

        // 4. External tools, live services and checksum verification
        out.append("4. EXTERNAL TOOLS, LIVE SERVICES AND VERIFICATION\n");
        out.append("-------------------------------------------------\n");
        Set<String> toolsUsed = new LinkedHashSet<>();
        for (SessionProvenance s : sessions) {
            if (s != null && s.alignmentTool() != null && !s.alignmentTool().isBlank()) toolsUsed.add(s.alignmentTool());
        }
        if (!toolsUsed.isEmpty()) {
            out.append("- Alignment tool recorded in preparation.json: ").append(String.join(", ", toolsUsed)).append(".\n");
        }
        out.append("- Optional tools for 'evidence': ffmpeg (for video/<object>.mp4), Edge or Chrome\n");
        out.append("  (for ").append(k).append("_summary.pdf), and Find_Orb (for cross-check orbital elements and 3D orbit overlay);\n");
        out.append("  omit with --no-video / --no-pdf / --no-find-orb.\n");
        out.append("- Live external services queried during solve/identify/itf/offsets: Gaia archive, JPL SB-Ident,\n");
        out.append("  JPL Horizons, IMCCE SkyBoT, MPC Isolated Tracklet File (itf.txt.gz) and IAU ADES schema.\n");
        out.append("  Re-running at a later date reflects updated orbits, newly designated objects and catalogue\n");
        out.append("  snapshots available at that time.\n");
        out.append("- Verify the integrity of this pack's exported files with:\n");
        out.append("    sha256sum -c ").append(k).append("_checksums.sha256\n");
        return out.toString();
    }

    /**
     * The {@code <session>@<ra>,<dec>} positions reported for a night found along the orbit, for
     * {@code spacepixels-cli object <name> --measure ...}: the object's reported positions at the times recorded
     * against that night (see {@link FoundNight#positions()}).
     */
    private static List<String> measureSpecs(ObjectEvidence o, FoundNight f) {
        Set<Instant> times = new LinkedHashSet<>();
        if (f.positions() != null) for (LeftOut p : f.positions()) if (p != null && p.time() != null) times.add(p.time());
        Set<String> specs = new LinkedHashSet<>();
        for (Position p : o.positions()) {
            if (p == null || p.time() == null || !times.contains(p.time())) continue;
            specs.add(String.format(Locale.ROOT, "%s@%.6f,%.6f", f.session(), p.raDegrees(), p.decDegrees()));
        }
        return new ArrayList<>(specs);
    }

    private static boolean hasMpcContext(Pack pack) {
        return pack.reproduction().mpcContextJson() != null && !pack.reproduction().mpcContextJson().isBlank();
    }

    private static boolean hasSettingsFiles(Pack pack) {
        return !pack.detectionSettings().isEmpty() || hasMpcContext(pack)
                || (pack.about() != null && !pack.about().isEmpty())
                || (pack.reproduction().dataSourceNotes() != null && !pack.reproduction().dataSourceNotes().isBlank());
    }

    private static boolean manifestHasDqMaskUrls(String csv) {
        if (csv == null || csv.isBlank()) return false;
        int nl = csv.indexOf('\n');
        String header = (nl >= 0 ? csv.substring(0, nl) : csv).toLowerCase(Locale.ROOT);
        return header.contains("dq_mask_url");
    }

    private static String cliQuote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
