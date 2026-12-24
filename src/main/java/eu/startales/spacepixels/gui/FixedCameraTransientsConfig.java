/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.transients.FixedCameraStore;
import eu.startales.spacepixels.transients.TransientExcludedAreas;
import eu.startales.spacepixels.transients.TransientFrameProbe;
import eu.startales.spacepixels.transients.TransientInventory;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientsService;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** State of the fixed-camera dialog, its validation and the TransientRequest it builds. */
final class FixedCameraTransientsConfig {
    private static final Set<String> RAW_EXTENSIONS = Set.of("cr2", "cr3", "nef", "nrw", "arw", "dng", "orf",
            "rw2", "pef", "raf", "srw");
    static final AutoTuneProfile DEFAULT_LEVEL = AutoTuneProfile.MEDIUM;

    /** Folder inspection result produced off the event thread. */
    static final class FolderFacts {
        final List<String> errors = new ArrayList<>();
        boolean sirilConfigured;
        boolean rawFilesPresent;
        int rawFileCount;
        final List<String> rawFileNames = new ArrayList<>();
        /** RAW files converted and saved by an earlier run, still matching; empty when there are none. */
        Set<String> savedRawNames = Set.of();
        /** The newest folder of saved frames, or null. */
        String savedFolderName;
        /** Size of the saved frames; 0 when there are none. */
        int savedWidth;
        int savedHeight;
        int frameWidth;
        int frameHeight;
        /** Frame sets sorted largest first; empty when no header size can be read. */
        List<TransientFrameProbe.FrameSet> frameSets = List.of();
        boolean hasStandardImages;
        /** Error when the folder has no readable standard image frames, shown after a mixed-set refusal. */
        String noReadableError;
        FixedCameraStore.Inspection calibration = new FixedCameraStore.Inspection(null, null, false);
        /** The exclusions file that was checked, or null. */
        File excludeFile;
        String excludeError;
        int excludeWidth;
        int excludeHeight;
    }

    static final class Check {
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        boolean rawFilesPresent;
        boolean rawWillSkip;
        int rawFileCount;
        /** RAW frames of the run converted in an earlier run, which need no decoding. */
        int savedRawCount;
        /** RAW frames of the run that Siril must decode, or that will be skipped without it. */
        int rawToDecode;
        /** The newest folder of saved frames, or null. */
        String savedFolderName;
        /** What happens to the camera RAW files, for the line under the Siril path; null without RAW files. */
        String rawMessage;
        int frameWidth;
        int frameHeight;
        /** All frame sets when the folder mixes sizes or types; empty otherwise. */
        List<TransientFrameProbe.FrameSet> mixedSets = List.of();
        /** The largest set of a mixed folder; null when the folder is not mixed. */
        TransientFrameProbe.FrameSet largestSet;
        /** True when the user chose to use only the largest set of a mixed folder. */
        boolean usingLargestSet;
        /** File names left out when using only the largest set; empty otherwise. */
        Set<String> excludedFileNames = Set.of();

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
    /** True when a mixed folder should run on its largest frame set only. */
    final boolean useLargestSet;
    /** True to save the frames Siril decodes in the source folder for later runs. */
    final boolean saveConvertedFrames;

    FixedCameraTransientsConfig(File sourceFolder, File outputFolder, File excludeFile, String sirilPath,
                                CameraSettings settings, boolean autoTuneEnabled, AutoTuneProfile autoTuneLevel,
                                Double autoTunePointTarget, boolean measureSensitivity) {
        this(sourceFolder, outputFolder, excludeFile, sirilPath, settings, autoTuneEnabled, autoTuneLevel,
                autoTunePointTarget, measureSensitivity, false);
    }

    FixedCameraTransientsConfig(File sourceFolder, File outputFolder, File excludeFile, String sirilPath,
                                CameraSettings settings, boolean autoTuneEnabled, AutoTuneProfile autoTuneLevel,
                                Double autoTunePointTarget, boolean measureSensitivity, boolean useLargestSet) {
        this(sourceFolder, outputFolder, excludeFile, sirilPath, settings, autoTuneEnabled, autoTuneLevel,
                autoTunePointTarget, measureSensitivity, useLargestSet, false);
    }

    FixedCameraTransientsConfig(File sourceFolder, File outputFolder, File excludeFile, String sirilPath,
                                CameraSettings settings, boolean autoTuneEnabled, AutoTuneProfile autoTuneLevel,
                                Double autoTunePointTarget, boolean measureSensitivity, boolean useLargestSet,
                                boolean saveConvertedFrames) {
        this.sourceFolder = sourceFolder;
        this.outputFolder = outputFolder;
        this.excludeFile = excludeFile;
        this.sirilPath = sirilPath == null ? "" : sirilPath.trim();
        this.settings = settings == null ? new CameraSettings() : settings.copy();
        this.autoTuneEnabled = autoTuneEnabled;
        this.autoTuneLevel = autoTuneEnabled ? (autoTuneLevel == null ? DEFAULT_LEVEL : autoTuneLevel) : null;
        this.autoTunePointTarget = autoTunePointTarget;
        this.measureSensitivity = measureSensitivity;
        this.useLargestSet = useLargestSet;
        this.saveConvertedFrames = saveConvertedFrames;
    }

    /** The same choices with another exclusions file, or none for null. */
    FixedCameraTransientsConfig withExcludeFile(File file) {
        return new FixedCameraTransientsConfig(sourceFolder, outputFolder, file, sirilPath, settings, autoTuneEnabled,
                autoTuneLevel, autoTunePointTarget, measureSensitivity, useLargestSet, saveConvertedFrames);
    }

    /**
     * The same choices for Auto-Tune alone. The thresholds in the window belong to detection: Auto-Tune starts from the
     * defaults, so that none of them overrides what it chooses.
     */
    FixedCameraTransientsConfig forAutoTune() {
        CameraSettings start = settings.copy();
        FixedCameraStore.apply(start, FixedCameraStore.thresholds(new CameraSettings()));
        return new FixedCameraTransientsConfig(sourceFolder, null, excludeFile, sirilPath, start, true, autoTuneLevel,
                autoTunePointTarget, measureSensitivity, useLargestSet, saveConvertedFrames);
    }

    /**
     * The same choices for a report with the thresholds in the window, without tuning or the sensitivity measurement.
     *
     * @param saved the Auto-Tune run whose results the report uses, or null for none
     */
    FixedCameraTransientsConfig forDetection(FixedCameraStore.Saved saved) {
        // The point-flash target steers only Auto-Tune, so another one does not make its results unusable here.
        return new FixedCameraTransientsConfig(sourceFolder, outputFolder, excludeFile, sirilPath, settings, false, null,
                saved == null ? autoTunePointTarget : saved.pointTarget(), false, useLargestSet, saveConvertedFrames);
    }

    /**
     * The areas saved with a source folder, which belong to its frames only. Reads that file.
     *
     * @param sourceFolder source frame folder, or null
     * @return the file the drawing window saved there, or null when there is none or it holds no area; a file that
     *         cannot be read is returned too, for the folder check to say so
     */
    static File ownAreas(File sourceFolder) {
        File file = sourceFolder == null ? null : new File(sourceFolder, FixedCameraExclusionsDialog.FILE_NAME);
        if (file == null || !file.isFile()) return null;
        try {
            return TransientExcludedAreas.read(file).rectangles.isEmpty() ? null : file;
        } catch (IOException | RuntimeException unreadable) {
            return file;
        }
    }

    /** Names of files with camera RAW extensions directly in the folder. */
    static List<String> rawFileNames(File folder) {
        List<String> names = new ArrayList<>();
        if (folder == null || !folder.isDirectory()) return names;
        File[] files = folder.listFiles();
        if (files == null) return names;
        for (File f : files) {
            if (!f.isFile()) continue;
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && RAW_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT))) names.add(name);
        }
        return names;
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
            if (dot >= 0 && TransientInventory.isStandardImage(name.substring(dot + 1).toLowerCase(Locale.ROOT))) {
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
        if (TransientFrameProbe.isSavedFramesFolder(sourceFolder)) {
            out.errors.add(TransientsService.savedFramesFolderMessage(sourceFolder));
            return out;
        }
        String siril = sirilPath == null ? "" : sirilPath.trim();
        out.sirilConfigured = !siril.isEmpty();
        out.rawFileNames.addAll(rawFileNames(sourceFolder));
        out.rawFileCount = out.rawFileNames.size();
        out.rawFilesPresent = out.rawFileCount > 0;
        if (out.rawFilesPresent) {
            TransientFrameProbe.SavedFrames saved = TransientFrameProbe.savedFrames(sourceFolder);
            out.savedRawNames = saved.rawNames();
            out.savedFolderName = saved.folderName();
            out.savedWidth = saved.width();
            out.savedHeight = saved.height();
        }
        if (out.sirilConfigured && !new File(siril).isFile()) {
            out.errors.add("The Siril path does not exist: " + siril);
        }
        out.hasStandardImages = hasStandardImages(sourceFolder);
        out.frameSets = TransientFrameProbe.frameSets(sourceFolder);
        int[] probed = TransientFrameProbe.firstFramePixelSize(sourceFolder);
        if (probed != null) {
            out.frameWidth = probed[0];
            out.frameHeight = probed[1];
        }
        try {
            TransientInventory inventory = TransientInventory.scan(sourceFolder);
            if (out.frameWidth <= 0 && !inventory.frames.isEmpty()) {
                out.frameWidth = inventory.frames.get(0).width;
                out.frameHeight = inventory.frames.get(0).height;
            }
        } catch (IOException | IllegalArgumentException failure) {
            if (!out.rawFilesPresent || (!out.sirilConfigured && out.savedRawNames.isEmpty())) {
                out.noReadableError = "The source folder has no readable image frames"
                        + (out.rawFilesPresent ? " and camera RAW files need Siril to be configured." : ".");
            }
        }
        if (out.frameWidth <= 0) {
            // No header has a size: frames converted earlier have theirs on record.
            out.frameWidth = out.savedWidth;
            out.frameHeight = out.savedHeight;
        }
        int[][] rectangles = new int[0][];
        if (excludeFile != null) {
            if (!excludeFile.isFile()) {
                out.excludeError = "Exclusions file not found: " + excludeFile;
            } else {
                try {
                    TransientExcludedAreas areas = TransientExcludedAreas.read(excludeFile);
                    rectangles = areas.asArray();
                    out.excludeWidth = areas.width;
                    out.excludeHeight = areas.height;
                } catch (IOException | IllegalArgumentException bad) {
                    out.excludeError = bad.getMessage() == null ? "Invalid exclusions file." : bad.getMessage();
                }
            }
        }
        out.calibration = FixedCameraStore.inspect(sourceFolder, rectangles);
        return out;
    }

    /** Combines cached folder facts with the fast output-folder check and the largest-set choice. */
    Check check(FolderFacts facts) {
        Check out = new Check();
        if (facts == null) {
            out.errors.add("Choose an existing source folder.");
            return out;
        }
        out.errors.addAll(facts.errors);
        out.mixedSets = facts.frameSets.size() > 1 ? facts.frameSets : List.of();
        TransientFrameProbe.FrameSet largest = out.mixedSets.isEmpty() ? null : out.mixedSets.get(0);
        out.largestSet = largest;
        boolean acceptLargest = largest != null && useLargestSet;
        out.usingLargestSet = acceptLargest;
        int width = facts.frameWidth;
        int height = facts.frameHeight;
        int rawCount = facts.rawFileCount;
        int savedCount = 0;
        for (String rawName : facts.rawFileNames) if (facts.savedRawNames.contains(rawName)) savedCount++;
        boolean hasStandard = facts.hasStandardImages;
        if (acceptLargest) {
            width = largest.width;
            height = largest.height;
            Set<String> excluded = new HashSet<>();
            for (TransientFrameProbe.FrameSet set : out.mixedSets) {
                if (set != largest) excluded.addAll(set.files);
            }
            out.excludedFileNames = Set.copyOf(excluded);
            rawCount = 0;
            savedCount = 0;
            for (String rawName : facts.rawFileNames) {
                if (excluded.contains(rawName)) continue;
                rawCount++;
                if (facts.savedRawNames.contains(rawName)) savedCount++;
            }
            hasStandard = !largest.isRaw();
        } else if (largest != null) {
            out.errors.add(TransientFrameProbe.mixedSetsMessage(out.mixedSets));
        }
        if (facts.noReadableError != null) {
            out.errors.add(facts.noReadableError);
        }
        if (acceptLargest && largest.isRaw() && !facts.sirilConfigured && savedCount < rawCount) {
            out.errors.add("The largest set is camera RAW; set the Siril path to decode it.");
        }
        out.frameWidth = width;
        out.frameHeight = height;
        out.rawFileCount = rawCount;
        out.rawFilesPresent = rawCount > 0;
        out.savedRawCount = savedCount;
        out.rawToDecode = rawCount - savedCount;
        out.savedFolderName = savedCount > 0 ? facts.savedFolderName : null;
        out.rawWillSkip = out.rawToDecode > 0 && !facts.sirilConfigured;
        if (out.rawFilesPresent) {
            out.rawMessage = rawMessage(out, width, height, facts.sirilConfigured, saveConvertedFrames);
            out.warnings.add(out.rawMessage);
        }
        if (acceptLargest) {
            int others = out.excludedFileNames.size();
            out.warnings.add("Using only the largest set (" + largest.describe() + "); " + others
                    + " other frame" + (others == 1 ? "" : "s") + " will be excluded.");
        }
        if (facts.excludeError != null) {
            out.errors.add(facts.excludeError);
        } else if (facts.excludeWidth > 0 && facts.excludeHeight > 0 && width > 0 && height > 0
                && (facts.excludeWidth != width || facts.excludeHeight != height)) {
            if (out.rawFilesPresent && !hasStandard) {
                out.warnings.add("Excluded areas are for " + facts.excludeWidth + "x" + facts.excludeHeight
                        + " frames; RAW header sizes are approximate, so the exact check runs after decoding.");
            } else {
                out.errors.add("Excluded areas are for " + facts.excludeWidth + "x" + facts.excludeHeight
                        + " frames, not " + width + "x" + height + ".");
            }
        }
        if (outputFolder != null && outputFolder.exists() && !outputFolder.isDirectory()) {
            out.errors.add("The output folder is a file: " + outputFolder);
        }
        return out;
    }

    /** What happens to the run's camera RAW files: decoded, taken from an earlier run's saved frames, or skipped. */
    private static String rawMessage(Check check, int width, int height, boolean sirilConfigured, boolean saving) {
        int raw = check.rawFileCount;
        int decode = check.rawToDecode;
        if (check.savedRawCount == 0) {
            if (check.rawWillSkip) {
                return width > 0
                        ? raw + " camera RAW file(s) will be skipped: set the Siril path to decode them."
                        : raw + " camera RAW file(s) found; set the Siril path to decode them.";
            }
            return raw + " camera RAW file(s) will be decoded with Siril" + savingNote(saving, decode, width, height) + ".";
        }
        String earlier = (check.savedRawCount == raw ? "All " + raw : check.savedRawCount + " of " + raw)
                + " camera RAW frames were converted in an earlier run (" + check.savedFolderName + ")";
        if (decode == 0) return earlier + "; none needs decoding.";
        if (!sirilConfigured) {
            return earlier + "; the other " + decode + " will be skipped: set the Siril path to decode them.";
        }
        return earlier + "; Siril will decode the other " + decode + savingNote(saving, decode, width, height) + ".";
    }

    /** The space the saved frames will take, from the half-size frame size: two bytes per pixel. */
    private static String savingNote(boolean saving, int frames, int width, int height) {
        if (!saving) return ", for Auto-Tune and again for the report";
        if (width <= 0 || height <= 0) return " and save them in the source folder";
        long bytes = (long) frames * width * height * 2L;
        return " and save them in the source folder (about " + Math.max(1, Math.round(bytes / (1024.0 * 1024.0)))
                + " MB)";
    }

    /** Synchronous validation, for tests and non-window callers. */
    Check check() {
        return check(probeFolder(sourceFolder, excludeFile, sirilPath));
    }

    /** Builds the service request for the resolved output folder, without excluded files. */
    TransientRequest toRequest(File resolvedOutputFolder) {
        return toRequest(resolvedOutputFolder, Set.of());
    }

    /**
     * Builds the service request for the resolved output folder and file names to leave out.
     *
     * @param resolvedOutputFolder folder created for the run's output
     * @param excludedFileNames file names in the source folder to skip, or null for none
     * @return request
     */
    TransientRequest toRequest(File resolvedOutputFolder, Set<String> excludedFileNames) {
        return toRequest(resolvedOutputFolder, excludedFileNames, TransientRequest.Storage.FRESH, null);
    }

    /** Saved thresholds are already visible in the controls, including edits back to a default value. */
    TransientRequest toRequest(File resolvedOutputFolder, Set<String> excludedFileNames,
                               TransientRequest.Storage storage, AutoTuneProfile savedLevel) {
        CameraSettings d = new CameraSettings();
        boolean overrideStreak = autoTuneEnabled && settings.streakSigma != d.streakSigma;
        boolean overrideTrack = autoTuneEnabled && settings.streakTrackSigma != d.streakTrackSigma;
        boolean overrideDotted = autoTuneEnabled && settings.dottedTrailSigma != d.dottedTrailSigma;
        boolean overridePoint = autoTuneEnabled && settings.pointFlashSigma != d.pointFlashSigma;
        return new TransientRequest(sourceFolder, resolvedOutputFolder, excludeFile, false, null, false, settings,
                storage.reuse() ? savedLevel : autoTuneLevel, autoTunePointTarget,
                storage.reuse() || overrideStreak, storage.reuse() || overrideTrack,
                storage.reuse() || overrideDotted, storage.reuse() || overridePoint,
                sirilPath.isEmpty() ? null : sirilPath, false, measureSensitivity, excludedFileNames,
                saveConvertedFrames).withStorage(storage);
    }
}
