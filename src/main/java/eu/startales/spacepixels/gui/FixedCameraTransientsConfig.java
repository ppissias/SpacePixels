/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.transients.TransientExcludedAreas;
import eu.startales.spacepixels.transients.TransientFrameProbe;
import eu.startales.spacepixels.transients.TransientInventory;
import eu.startales.spacepixels.transients.TransientRequest;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** State of the fixed-camera dialog, its validation and the TransientRequest it builds. */
final class FixedCameraTransientsConfig {
    private static final Set<String> RAW_EXTENSIONS = Set.of("cr2", "cr3", "nef", "nrw", "arw", "dng", "orf",
            "rw2", "pef", "raf", "srw");
    private static final Set<String> STANDARD_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "bmp", "gif", "tif", "tiff");
    static final AutoTuneProfile DEFAULT_LEVEL = AutoTuneProfile.MEDIUM;

    /** Folder inspection result produced off the event thread. */
    static final class FolderFacts {
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        boolean rawFilesPresent;
        boolean rawWillSkip;
        int rawFileCount;
        int frameWidth;
        int frameHeight;
    }

    static final class Check {
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        boolean rawFilesPresent;
        boolean rawWillSkip;
        int rawFileCount;
        int frameWidth;
        int frameHeight;

        boolean ok() {
            return errors.isEmpty();
        }
    }

    final File sourceFolder;
    final File outputFolder;
    final File excludeFile;
    final String sirilPath;
    final CameraSettings settings;
    final boolean autoTuneEnabled;
    final AutoTuneProfile autoTuneLevel;
    final Double autoTunePointTarget;
    final boolean measureSensitivity;

    FixedCameraTransientsConfig(File sourceFolder, File outputFolder, File excludeFile, String sirilPath,
                                CameraSettings settings, boolean autoTuneEnabled, AutoTuneProfile autoTuneLevel,
                                Double autoTunePointTarget, boolean measureSensitivity) {
        this.sourceFolder = sourceFolder;
        this.outputFolder = outputFolder;
        this.excludeFile = excludeFile;
        this.sirilPath = sirilPath == null ? "" : sirilPath.trim();
        this.settings = settings == null ? new CameraSettings() : settings.copy();
        this.autoTuneEnabled = autoTuneEnabled;
        this.autoTuneLevel = autoTuneEnabled ? (autoTuneLevel == null ? DEFAULT_LEVEL : autoTuneLevel) : null;
        this.autoTunePointTarget = autoTunePointTarget;
        this.measureSensitivity = measureSensitivity;
    }

    /** Whether the folder holds files with camera RAW extensions. */
    static int rawFileCount(File folder) {
        if (folder == null || !folder.isDirectory()) return 0;
        File[] files = folder.listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && RAW_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT))) count++;
        }
        return count;
    }

    /** Whether the folder also holds non-RAW images whose sizes are exact from the header. */
    static boolean hasStandardImages(File folder) {
        if (folder == null || !folder.isDirectory()) return false;
        File[] files = folder.listFiles();
        if (files == null) return false;
        for (File f : files) {
            if (!f.isFile()) continue;
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && STANDARD_IMAGE_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** Result for a folder probe that failed unexpectedly. */
    static FolderFacts failed(String message) {
        FolderFacts out = new FolderFacts();
        out.errors.add(message);
        return out;
    }

    /**
     * Reads the folder part of the validation: RAW count, header sizes, first-frame size, readable
     * frames and the exclusions file. Runs off the event thread in the window.
     *
     * @param sourceFolder source frame folder, or null
     * @param excludeFile excluded areas file, or null
     * @param sirilPath configured Siril path, or null
     * @return folder facts
     */
    static FolderFacts probeFolder(File sourceFolder, File excludeFile, String sirilPath) {
        FolderFacts out = new FolderFacts();
        if (sourceFolder == null || !sourceFolder.isDirectory()) {
            out.errors.add("Choose an existing source folder.");
            return out;
        }
        String siril = sirilPath == null ? "" : sirilPath.trim();
        out.rawFileCount = rawFileCount(sourceFolder);
        out.rawFilesPresent = out.rawFileCount > 0;
        boolean sirilSet = !siril.isEmpty();
        if (sirilSet && !new File(siril).isFile()) {
            out.errors.add("The Siril path does not exist: " + siril);
        }
        if (out.rawFilesPresent && !sirilSet) out.rawWillSkip = true;
        Map<String, List<String>> groups = TransientFrameProbe.frameSizeFiles(sourceFolder);
        if (groups.size() > 1) {
            out.errors.add(TransientFrameProbe.mixedSizeMessage(groups));
        }
        int[] probed = TransientFrameProbe.firstFramePixelSize(sourceFolder);
        if (probed != null) {
            out.frameWidth = probed[0];
            out.frameHeight = probed[1];
        }
        TransientInventory inventory = null;
        try {
            inventory = TransientInventory.scan(sourceFolder);
            if (out.frameWidth <= 0 && !inventory.frames.isEmpty()) {
                out.frameWidth = inventory.frames.get(0).width;
                out.frameHeight = inventory.frames.get(0).height;
            }
        } catch (IOException | IllegalArgumentException failure) {
            if (!out.rawFilesPresent || !sirilSet) {
                out.errors.add("The source folder has no readable image frames"
                        + (out.rawFilesPresent ? " and camera RAW files need Siril to be configured." : "."));
            }
        }
        if (out.rawFilesPresent) {
            if (!sirilSet) {
                out.warnings.add(out.frameWidth > 0
                        ? out.rawFileCount + " camera RAW file(s) will be skipped: set the Siril path to decode them."
                        : out.rawFileCount + " camera RAW file(s) found; set the Siril path to decode them.");
            } else {
                out.warnings.add(out.rawFileCount + " camera RAW file(s) will be decoded with Siril.");
            }
        }
        if (excludeFile != null) {
            if (!excludeFile.isFile()) {
                out.errors.add("Exclusions file not found: " + excludeFile);
            } else {
                try {
                    TransientExcludedAreas areas = TransientExcludedAreas.read(excludeFile);
                    if (areas.width > 0 && areas.height > 0 && out.frameWidth > 0 && out.frameHeight > 0
                            && (areas.width != out.frameWidth || areas.height != out.frameHeight)) {
                        if (out.rawFilesPresent && !hasStandardImages(sourceFolder)) {
                            out.warnings.add("Excluded areas are for " + areas.width + "x" + areas.height
                                    + " frames; RAW header sizes are approximate, so the exact check runs after decoding.");
                        } else {
                            out.errors.add("Excluded areas are for " + areas.width + "x" + areas.height
                                    + " frames, not " + out.frameWidth + "x" + out.frameHeight + ".");
                        }
                    }
                } catch (IOException | IllegalArgumentException bad) {
                    out.errors.add(bad.getMessage() == null ? "Invalid exclusions file." : bad.getMessage());
                }
            }
        }
        return out;
    }

    /** Combines cached folder facts with the fast output-folder check. */
    Check check(FolderFacts facts) {
        Check out = new Check();
        if (facts == null) {
            out.errors.add("Choose an existing source folder.");
            return out;
        }
        out.errors.addAll(facts.errors);
        out.warnings.addAll(facts.warnings);
        out.rawFilesPresent = facts.rawFilesPresent;
        out.rawWillSkip = facts.rawWillSkip;
        out.rawFileCount = facts.rawFileCount;
        out.frameWidth = facts.frameWidth;
        out.frameHeight = facts.frameHeight;
        if (outputFolder != null && outputFolder.exists() && !outputFolder.isDirectory()) {
            out.errors.add("The output folder is a file: " + outputFolder);
        }
        return out;
    }

    /** Synchronous validation, for tests and non-window callers. */
    Check check() {
        return check(probeFolder(sourceFolder, excludeFile, sirilPath));
    }

    /** Builds the service request for the resolved output folder. */
    TransientRequest toRequest(File resolvedOutputFolder) {
        CameraSettings d = new CameraSettings();
        boolean overrideStreak = autoTuneEnabled && settings.streakSigma != d.streakSigma;
        boolean overrideTrack = autoTuneEnabled && settings.streakTrackSigma != d.streakTrackSigma;
        boolean overrideDotted = autoTuneEnabled && settings.dottedTrailSigma != d.dottedTrailSigma;
        boolean overridePoint = autoTuneEnabled && settings.pointFlashSigma != d.pointFlashSigma;
        return new TransientRequest(sourceFolder, resolvedOutputFolder, excludeFile, false, null, false, settings,
                autoTuneLevel, autoTunePointTarget, overrideStreak, overrideTrack, overrideDotted, overridePoint,
                sirilPath.isEmpty() ? null : sirilPath, false, measureSensitivity);
    }
}
