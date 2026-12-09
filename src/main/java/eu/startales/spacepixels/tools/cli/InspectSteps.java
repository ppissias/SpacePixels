package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.detection.AutoTuneStage;
import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.detection.QualityControlService;
import eu.startales.spacepixels.detection.QualityControlSnapshot;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.AutoTunerResult;
import io.github.ppissias.jtransient.engine.CalibratedAutoTuner;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import io.github.ppissias.jtransient.engine.FrameQualityResult;

import java.io.File;
import java.io.PrintStream;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Stage 3 pre-screening commands ({@code quality} and {@code tune}): standalone per-frame quality control
 * ({@link QualityControlService}) and calibrated Auto-Tune ({@link AutoTuneStage}), sharing the exact services used
 * by the desktop window and full detection pipeline.
 */
final class InspectSteps {
    /** Stateless. */
    private InspectSteps() { }

    /**
     * Runs standalone quality control on one folder (without a workspace), populating {@code document} and returning
     * the exit code.
     */
    static int qualityFolder(File folder, String profilePath, Map<String, Object> document, PrintStream log) throws Exception {
        requireDirectory(folder);
        SpacePixelsDetectionProfile profile = loadProfile(profilePath, null);
        document.put("folder", folder.getAbsolutePath());
        Map<String, Object> entry = evaluateQuality(folder, folder.getName(), profile, log);
        entry.remove("name");
        document.putAll(entry);
        return SessionSteps.code(entry);
    }

    /** Runs standalone quality control on one prepared workspace session. */
    static Map<String, Object> quality(WorkspaceSession session, Workspace workspace, String profileOverride, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        File prepared = session.prepared();
        if (prepared == null) {
            return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "Not prepared yet: run 'prepare' first.");
        }
        try {
            SpacePixelsDetectionProfile profile = loadProfile(profileOverride, workspace);
            return evaluateQuality(prepared, session.name(), profile, log);
        } catch (CliException e) {
            throw e;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Quality check failed: " + failure.getMessage());
        }
    }

    private static Map<String, Object> evaluateQuality(File folder, String label, SpacePixelsDetectionProfile profile,
                                                       PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", label);
        try {
            FitsFileInformation[] files = readFiles(folder);
            if (files.length == 0) {
                return SessionSteps.fail(entry, CliException.INVALID_INPUT, "No FITS frames found in " + folder + ".");
            }
            List<ExcludedArea> areas = excludedAreas(folder, files);
            FrameExclusions excludedFrames = FrameExclusions.load(folder);
            log.println(label + ": checking quality of " + files.length + " frames");
            QualityControlSnapshot snapshot = new QualityControlService().evaluate(files, profile.getDetectionConfig(),
                    areas, excludedFrames, (pct, msg) -> { if (pct == 100 || pct % 25 == 0) log.println("  " + msg); });
            FrameQualityResult result = snapshot.result();
            entry.put("status", "checked");
            entry.put("framesTotal", result.frames().size());
            entry.put("keptFrames", result.keptFrames());
            entry.put("rejectedFrames", result.rejectedFrames());
            entry.put("tooFewFrames", result.tooFewFrames());
            entry.put("qualityAreaFraction", finite(result.qualityAreaFraction()));
            entry.put("retainedAreaFraction", finite(result.retainedAreaFraction()));
            entry.put("excludedAreas", areas.size());
            entry.put("thresholds", thresholds(result.thresholds()));
            entry.put("registrationCheck", registrationCheck(result.registrationCheck()));
            List<Map<String, Object>> frameList = new ArrayList<>();
            for (FrameQualityResult.Frame f : result.frames()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("frame", f.sequenceIndex() + 1);
                m.put("file", f.filename());
                m.put("rejected", f.rejected());
                if (f.excluded()) m.put("excluded", true);
                if (f.rejected() && f.reason() != null && !f.reason().isBlank()) m.put("reason", f.reason());
                m.put("backgroundMedian", finite(f.backgroundMedian()));
                m.put("backgroundNoise", finite(f.backgroundNoise()));
                m.put("medianFwhm", finite(f.medianFwhm()));
                m.put("medianElongation", finite(f.medianElongation()));
                m.put("brightStarMedianElongation", finite(f.brightStarMedianElongation()));
                m.put("starCount", f.starCount());
                m.put("fwhmStarCount", f.fwhmStarCount());
                if (Double.isFinite(f.skyStructure())) m.put("skyStructure", finite(f.skyStructure()));
                if (f.unevenSky()) m.put("unevenSky", true);
                if (f.registration() != null) {
                    var r = f.registration();
                    Map<String, Object> reg = new LinkedHashMap<>();
                    reg.put("shiftX", finite(r.shiftX()));
                    reg.put("shiftY", finite(r.shiftY()));
                    reg.put("rotationRadians", finite(r.rotationRadians()));
                    reg.put("edgeFitRmsPixels", finite(r.edgeFitRmsPixels()));
                    reg.put("usable", r.usable());
                    m.put("registration", reg);
                }
                frameList.add(m);
            }
            entry.put("frames", frameList);
            return entry;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Quality check failed: " + failure.getMessage());
        }
    }

    private static Map<String, Object> thresholds(FrameQualityResult.Thresholds t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", t.available());
        m.put("medianStarCount", finite(t.medianStarCount()));
        m.put("minimumStarCount", finite(t.minimumStarCount()));
        m.put("maximumFwhm", finite(t.maximumFwhm()));
        m.put("maximumElongation", finite(t.maximumElongation()));
        m.put("maximumBrightStarElongation", finite(t.maximumBrightStarElongation()));
        m.put("skyStructureLimit", finite(t.skyStructureLimit()));
        return m;
    }

    private static Map<String, Object> registrationCheck(FrameQualityResult.RegistrationCheck rc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", rc.available());
        if (!rc.available()) {
            if (rc.reason() != null) m.put("reason", rc.reason());
            return m;
        }
        m.put("fwhmPixels", finite(rc.fwhmPixels()));
        m.put("framesMeasured", rc.framesMeasured());
        m.put("referenceStars", rc.referenceStars());
        m.put("framesRejected", rc.framesRejected());
        m.put("largestKeptJumpFwhm", finite(rc.largestKeptJumpFwhm()));
        m.put("overallCreepFwhm", finite(rc.overallCreepFwhm()));
        m.put("creepLimitFwhm", finite(rc.creepLimitFwhm()));
        m.put("overallFlagged", rc.overallFlagged());
        m.put("anyFlagged", rc.anyFlagged());
        List<Map<String, Object>> zones = new ArrayList<>();
        for (int row = 0; row < rc.zones(); row++) {
            for (int col = 0; col < rc.zones(); col++) {
                Map<String, Object> z = new LinkedHashMap<>();
                z.put("row", row);
                z.put("column", col);
                z.put("stars", rc.zoneStars().get(row * rc.zones() + col));
                z.put("creepFwhm", finite(rc.zoneCreep(row, col)));
                z.put("flagged", rc.zoneFlagged(row, col));
                zones.add(z);
            }
        }
        m.put("zones", zones);
        return m;
    }

    /**
     * Runs calibrated Auto-Tune on one folder (without a workspace), optionally writing the tuned profile to
     * {@code outFile}, populating {@code document} and returning the exit code.
     */
    static int tuneFolder(File folder, String profilePath, AutoTuneProfile level, Integer maxFrames, File outFile,
                          Map<String, Object> document, PrintStream log) throws Exception {
        requireDirectory(folder);
        SpacePixelsDetectionProfile profile = loadProfile(profilePath, null);
        document.put("folder", folder.getAbsolutePath());
        Map<String, Object> entry = runTune(folder, folder.getName(), profile, level, maxFrames, outFile, log);
        entry.remove("name");
        document.putAll(entry);
        return SessionSteps.code(entry);
    }

    /** Runs calibrated Auto-Tune on one prepared workspace session, optionally writing the tuned profile. */
    static Map<String, Object> tune(WorkspaceSession session, Workspace workspace, String profileOverride,
                                    AutoTuneProfile level, Integer maxFrames, File outFile, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        File prepared = session.prepared();
        if (prepared == null) {
            return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "Not prepared yet: run 'prepare' first.");
        }
        try {
            SpacePixelsDetectionProfile profile = loadProfile(profileOverride, workspace);
            return runTune(prepared, session.name(), profile, level, maxFrames, outFile, log);
        } catch (CliException e) {
            throw e;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Auto-Tune failed: " + failure.getMessage());
        }
    }

    private static Map<String, Object> runTune(File folder, String label, SpacePixelsDetectionProfile profile,
                                               AutoTuneProfile level, Integer maxFramesOverride, File outFile,
                                               PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", label);
        try {
            FitsFileInformation[] files = readFiles(folder);
            if (files.length < SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES) {
                return SessionSteps.fail(entry, CliException.INVALID_INPUT, "Auto-Tune requires at least "
                        + SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES + " frames, but only "
                        + files.length + " were available.");
            }
            int maxFrames = maxFramesOverride != null
                    ? SpacePixelsDetectionProfile.normalizeAutoTuneMaxCandidateFrames(maxFramesOverride)
                    : profile.getAutoTuneMaxCandidateFrames();
            List<ExcludedArea> areas = excludedAreas(folder, files);
            FrameExclusions excludedFrames = FrameExclusions.load(folder);
            log.println(label + ": running Auto-Tune (" + level.name().toLowerCase(Locale.ROOT)
                    + ", up to " + maxFrames + " candidate frames)");
            AutoTunerResult result = AutoTuneStage.run(files, profile.getDetectionConfig(), maxFrames, level,
                    VisualizationSettings.defaults(), areas, excludedFrames,
                    (pct, msg) -> { if (pct == 100 || pct % 25 == 0) log.println("  " + msg); });
            entry.put("level", level.name().toLowerCase(Locale.ROOT));
            if (result == null || !result.success || result.optimizedConfig == null) {
                String why = result != null && result.calibration != null && result.calibration.failureReason != null
                        ? result.calibration.failureReason : "Auto-Tune did not find usable settings.";
                return SessionSteps.fail(entry, CliException.INTERNAL, why);
            }
            entry.put("status", "tuned");
            if (result.summary != null) entry.put("summary", result.summary);
            entry.put("noisePerMpixFrame", finite(result.noisePerMpixFrame));
            if (result.calibration != null) {
                CalibratedAutoTuner.Calibration cal = result.calibration;
                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("poolFrames", cal.poolFrames);
                measured.put("measurementFrames", cal.measurementFrames);
                measured.put("rejectedPoolFrames", cal.rejectedPoolFrames);
                measured.put("crops", cal.crops);
                measured.put("cropSize", cal.cropSize);
                measured.put("measuredMpixFrames", finite(cal.measuredMpixFrames));
                measured.put("fwhmPixels", finite(cal.fwhm));
                measured.put("fwhmStars", cal.fwhmStars);
                measured.put("jitterPixels", finite(cal.jitter));
                measured.put("elapsedSeconds", finite(cal.elapsedSeconds));
                entry.put("measured", measured);

                Map<String, Object> profiles = new LinkedHashMap<>();
                for (AutoTuneProfile p : AutoTuneProfile.values()) {
                    CalibratedAutoTuner.Candidate c = cal.chosen[p.ordinal()];
                    if (c == null) continue;
                    Map<String, Object> pm = new LinkedHashMap<>();
                    pm.put("withinBudget", cal.withinBudget[p.ordinal()]);
                    pm.put("detectionSigmaMultiplier", finite(c.sigma));
                    pm.put("growSigmaMultiplier", finite(c.growSigma));
                    pm.put("minDetectionPixels", c.minPixels);
                    pm.put("masterSigmaMultiplier", finite(c.masterSigma));
                    pm.put("masterGrowSigmaMultiplier", finite(c.masterGrowSigma));
                    pm.put("masterMinDetectionPixels", c.masterMinPixels);
                    pm.put("maxMaskOverlapFraction", finite(c.maskOverlap));
                    pm.put("maxStarJitter", finite(cal.jitter));
                    pm.put("noisePerMpixFrame", finite(c.noisePerMpixFrame));
                    pm.put("leakagePerMpixFrame", finite(c.leakagePerMpixFrame));
                    pm.put("falsePositivesPerMpixFrame", finite(c.falsePositivesPerMpixFrame));
                    pm.put("maskCoverage", finite(c.maskCoverage));
                    pm.put("recoveredFraction", finite(c.recoveredFraction));
                    pm.put("brightRecovery", finite(c.brightRecovery));
                    pm.put("snr50", finite(c.snr50));
                    profiles.put(p.name().toLowerCase(Locale.ROOT), pm);
                }
                entry.put("profiles", profiles);
            }
            entry.put("settings", coreSettings(result.optimizedConfig));
            if (outFile != null) {
                File target = outFile.getAbsoluteFile();
                if (target.getParentFile() != null) java.nio.file.Files.createDirectories(target.getParentFile().toPath());
                SpacePixelsDetectionProfile tuned = new SpacePixelsDetectionProfile(
                        result.optimizedConfig, maxFrames, profile.getVariableStarReportOptions());
                try (StagedFile staged = new StagedFile(target)) {
                    try (Writer writer = staged.newWriter()) {
                        SpacePixelsDetectionProfileIO.write(writer, tuned);
                    }
                    staged.publish();
                }
                entry.put("writtenProfile", target.getPath());
            }
            return entry;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Auto-Tune failed: " + failure.getMessage());
        }
    }

    private static Map<String, Object> coreSettings(DetectionConfig cfg) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("detectionSigmaMultiplier", finite(cfg.detectionSigmaMultiplier));
        s.put("growSigmaMultiplier", finite(cfg.growSigmaMultiplier));
        s.put("minDetectionPixels", cfg.minDetectionPixels);
        s.put("masterSigmaMultiplier", finite(cfg.masterSigmaMultiplier));
        s.put("masterGrowSigmaMultiplier", finite(cfg.masterGrowSigmaMultiplier));
        s.put("masterMinDetectionPixels", cfg.masterMinDetectionPixels);
        s.put("maxMaskOverlapFraction", finite(cfg.maxMaskOverlapFraction));
        s.put("maxStarJitter", finite(cfg.maxStarJitter));
        s.put("starFwhmPixels", finite(cfg.starFwhmPixels));
        return s;
    }

    /** Reads FITS headers in {@code folder}, closing the import service before returning. */
    static FitsFileInformation[] readFiles(File folder) throws Exception {
        try (FitsImportService importer = new FitsImportService(folder, null)) {
            return importer.readFiles();
        }
    }

    /** Loads the session's saved excluded areas matching the frames' dimensions, or empty. */
    static List<ExcludedArea> excludedAreas(File folder, FitsFileInformation[] files) {
        if (files == null || files.length == 0) return List.of();
        int width = files[0].getSizeWidth(), height = files[0].getSizeHeight();
        ExcludedAreas loaded = ExcludedAreas.load(folder);
        return loaded != null && loaded.fits(width, height) ? loaded.areas() : List.of();
    }

    /** Loads an explicit profile file, else the workspace's profile, else the user's saved profile, else defaults. */
    static SpacePixelsDetectionProfile loadProfile(String profilePath, Workspace workspace) throws Exception {
        if (profilePath != null) {
            File file = new File(profilePath);
            if (!file.isFile()) throw new CliException(CliException.INVALID_INPUT, "Detection profile not found: " + file);
            try (var reader = java.nio.file.Files.newBufferedReader(file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                return SpacePixelsDetectionProfileIO.load(reader);
            }
        }
        if (workspace != null) return workspace.profile();
        File saved = new File(System.getProperty("user.home"), SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
        if (!saved.isFile()) {
            return new SpacePixelsDetectionProfile(new DetectionConfig(), SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES);
        }
        try (var reader = java.nio.file.Files.newBufferedReader(saved.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
            return SpacePixelsDetectionProfileIO.load(reader);
        }
    }

    static void requireDirectory(File folder) {
        if (folder == null || !folder.exists() || !folder.isDirectory()) {
            throw new CliException(CliException.INVALID_INPUT, "Not a folder: " + folder);
        }
    }

    /** Rounds finite doubles for JSON; maps NaN/Infinity to null so strict Gson serialization never fails. */
    static Double finite(double value) {
        return Double.isFinite(value) ? WorkspaceSession.round(value) : null;
    }
}
