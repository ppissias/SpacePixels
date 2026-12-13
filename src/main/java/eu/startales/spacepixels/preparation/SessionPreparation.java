package eu.startales.spacepixels.preparation;

import com.google.gson.GsonBuilder;
import eu.startales.spacepixels.detection.DetectionInputPreparation;
import eu.startales.spacepixels.detection.OutputFolders;
import eu.startales.spacepixels.fits.BayerMosaic;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportInteraction;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.ImageScaling;
import eu.startales.spacepixels.fits.MixedExposureException;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Prepares a session's frames for detection: the one implementation behind the window's import and the command line's
 * {@code prepare} (DEVELOPER.md principle 5). Conversion to unsigned 16-bit monochrome, the choice of one exposure
 * time and Siril alignment write their working folders directly inside the session's source folder. The frames
 * detection reads end up either in the source folder itself, when nothing needed changing, or in a new
 * {@code prepared_<timestamp>} folder there with {@code preparation.json} ({@link PreparedFolders}).
 *
 * <p>Questions go to the {@link FitsImportInteraction}: the window asks the observer, the command line answers from its
 * options. What is left of the working folders is listed in the result; the caller removes it at once (the command
 * line) or after asking (the window), always through {@link #removeIntermediates}.
 */
public final class SessionPreparation {
    private static final Logger LOGGER = Logger.getLogger(SessionPreparation.class.getName());
    /** The working folder of a conversion to 16-bit monochrome, made by {@link DetectionInputPreparation}. */
    static final String CONVERSION_PREFIX = "_spacepixels_prepared_mono16_";
    /** The working folder of an XISF conversion. */
    static final String XISF_PREFIX = "_spacepixels_xisf_mono16";
    /** A Siril run folder ({@link FramePreparationService}). */
    static final String SIRIL_RUN_PREFIX = "spacepixels_prepared_";
    /** The staging folder of a prepared folder that is not complete yet. */
    static final String STAGING_PREFIX = "_preparing_";
    private static final int MAX_STEPS = 8;
    /** The alignment choices. */
    static final String ALIGN_WITH_SIRIL = "Align with Siril";
    static final String ALIGN_WITH_SPACEPIXELS = "Align with SpacePixels";
    /** Fewest frames whose alignment is checked; fewer cannot make a detection anyway. */
    static final int MIN_FRAMES_TO_CHECK = 3;

    private SessionPreparation() { }

    /**
     * How to prepare. {@code refuseUnaligned} fails when the frames need aligning and no alignment is available,
     * instead of asking whether to import them as they are (the command line). {@code keepIntermediates} copies the
     * final frames into the prepared folder instead of moving them, so the working folders stay complete.
     * {@code removeOnFailure} removes this run's working folders when it fails or a question is declined.
     */
    public record Options(boolean refuseUnaligned, boolean keepIntermediates, boolean removeOnFailure) {
        /**
         * The window's import: ask what to do with frames that are not aligned, move the final frames, and leave the
         * files of a failed or cancelled import as they are (the observer is asked about the working folders only
         * after a completed import).
         */
        public static Options window() { return new Options(false, false, false); }

        /**
         * The command line's {@code prepare}: align frames that need it (failing without Siril), and remove the working
         * folders unless they are kept.
         */
        public static Options commandLine(boolean keepIntermediates) { return new Options(true, keepIntermediates, !keepIntermediates); }
    }

    /**
     * What preparation did. {@code folder} holds the session's frames ({@code files}, in frame order), or is null when
     * a question was declined ({@code declined} says which). {@code intermediates} are the working folders this
     * preparation created that are still there: never the source folder, a folder that existed before, or the final
     * folder. {@code published} is true when the frames were published into a new prepared folder. {@code alignment}
     * says what the check of every frame's alignment found (null when it did not run).
     */
    public record Result(File source, File folder, FitsFileInformation[] files, List<File> intermediates,
                         Set<Path> existingFolders, boolean published, String declined, String alignment) {
        /** Whether the session's frames are ready. */
        public boolean prepared() { return folder != null; }
    }

    /**
     * Prepares the frames of {@code folder}. Its source folder is {@code folder} itself, or its parent when it is a
     * prepared folder. Failures and cancellations remove the working folders this run created (unless the options keep
     * the working folders complete) and any unfinished prepared folder, then throw.
     */
    public static Result prepare(File folder, FitsImportInteraction interaction, Options options,
                                 DetectionInputPreparation.ProgressListener progress) throws Exception {
        File source = sourceOf(folder);
        Set<Path> existing = directSubfolders(source);
        List<File> created = new ArrayList<>();
        try {
            return run(folder, source, existing, created, interaction, options, progress);
        } catch (ImageScaling.DecisionCancelledException declined) {
            if (options.removeOnFailure()) removeIntermediates(source, created, existing, null);
            return new Result(source, null, new FitsFileInformation[0], remaining(created), existing, false, declined.getMessage(), null);
        } catch (Exception | Error failure) {
            if (options.removeOnFailure()) removeIntermediates(source, created, existing, null);
            throw failure;
        }
    }

    private static Result run(File folder, File source, Set<Path> existing, List<File> created,
                              FitsImportInteraction interaction, Options options,
                              DetectionInputPreparation.ProgressListener progress) throws Exception {
        File current = folder.getAbsoluteFile();
        File earlier = folder.getAbsoluteFile().equals(source) ? PreparedFolders.latestCompleted(source) : null;
        if (earlier != null) {
            String[] choices = {"Open " + earlier.getName(), "Prepare Again", "Cancel"};
            int choice = interaction.choose("This folder was prepared before: " + earlier.getName() + " holds its 16-bit "
                    + "monochrome frames, with any plate solution, excluded areas and reports made from them.\n\n"
                    + "Open them, or prepare the original images again into a new folder?", "Already Prepared", choices);
            if (choice == 0) current = earlier;
            else if (choice != 1) return declined(source, created, existing, options, "The import was cancelled.");
        }
        BayerMosaic mosaic = BayerMosaic.firstIn(current);
        if (mosaic != null && interaction.rawColour(mosaic, current) != FitsImportInteraction.RawColourChoice.IMPORT_AS_MONOCHROME) {
            return declined(source, created, existing, options, "Raw colour frames were not imported.");
        }
        boolean converted = false;
        File sirilRun = null;
        String alignment = null;
        for (int step = 0; step < MAX_STEPS; step++) {
            try {
                if (!converted) {
                    DetectionInputPreparation.PreparedDirectory conversion = DetectionInputPreparation.prepareInputDirectory(
                            current, source, questions(interaction, options), progress, interaction.scalingDecision());
                    converted = true;
                    addCreated(created, existing, conversion.getIntermediateDirectory());
                    addCreated(created, existing, conversion.getCreatedDirectory());
                    current = conversion.getPreparedInputDirectory();
                }
                FitsFileInformation[] files;
                try (FitsImportService importer = new FitsImportService(current, interaction)) {
                    files = importer.readFiles();
                }
                if (files.length == 0) return declined(source, created, existing, options, "The import was cancelled.");
                if (sirilRun == null && files.length >= MIN_FRAMES_TO_CHECK) {
                    AlignmentCheck.Result check = AlignmentCheck.check(files, progress == null ? null
                            : percent -> progress.onProgress(percent, "Checking the alignment of every frame..."));
                    LOGGER.info(check.summary());
                    alignment = check.summary();
                    if (check.verdict() != AlignmentCheck.Verdict.ALIGNED) {
                        List<String> aligners = aligners(interaction, files);
                        if (aligners.isEmpty() && options.refuseUnaligned()) {
                            throw new IOException(check.summary() + ". Aligning these raw colour frames needs Siril: set it "
                                    + "in SpacePixels (Prepare Frames) or give --siril <siril-cli>.");
                        }
                        List<String> offered = new ArrayList<>(aligners);
                        offered.add("Import As Is");
                        offered.add("Cancel");
                        String[] choices = offered.toArray(String[]::new);
                        int choice = interaction.choose(check.dialogText(aligners), check.title(), choices);
                        String chosen = choice >= 0 && choice < choices.length ? choices[choice] : "Cancel";
                        if (chosen.equals(ALIGN_WITH_SPACEPIXELS)) {
                            StarAlignment.Result own = StarAlignment.align(files, source.toPath(), interaction.scalingDecision(),
                                    null, progress == null ? null : percent -> progress.onProgress(percent, "Aligning the frames on their stars..."));
                            sirilRun = own.run().toFile();
                            addCreated(created, existing, sirilRun);
                            current = own.aligned().toFile();
                            alignment = check.summary() + "; aligned with SpacePixels: " + own.frames() + " of " + files.length
                                    + " frames" + (own.excluded().isEmpty() ? "" : ", left out " + own.excluded().keySet());
                            continue;
                        }
                        if (chosen.equals(ALIGN_WITH_SIRIL)) {
                            File aligned = interaction.alignFrames(files, source.toPath());
                            if (aligned == null) return declined(source, created, existing, options, "The alignment was cancelled.");
                            sirilRun = sirilRunOf(aligned);
                            addCreated(created, existing, sirilRun);
                            current = aligned;
                            alignment = check.summary() + "; aligned with Siril";
                            continue;
                        }
                        if (!chosen.equals("Import As Is")) return declined(source, created, existing, options, "The import was cancelled.");
                        LOGGER.warning("Imported as is: " + check.summary());
                        alignment = check.summary() + "; imported as is";
                    }
                }
                return finish(source, current, files, sirilRun, created, existing, options, alignment);
            } catch (MixedExposureException mixed) {
                if (!mixed.canImportLargestGroup()) throw mixed;
                File largest = FitsImportService.offerToImportLargestExposureGroup(mixed, interaction);
                if (largest == null) return declined(source, created, existing, options, "Mixed exposure times: " + mixed.getMessage());
                addCreated(created, existing, largest);
                current = largest;
                converted = false;
            }
        }
        throw new IOException("The preparation kept changing folders; stopped after " + MAX_STEPS + " steps.");
    }

    /**
     * The alignments offered for {@code files}, the default first: Siril's when the interaction can run it, and
     * SpacePixels' own for monochrome frames, also beside Siril. Raw colour frames are aligned only by Siril, which
     * debayers them.
     */
    static List<String> aligners(FitsImportInteraction interaction, FitsFileInformation[] files) {
        List<String> aligners = new ArrayList<>();
        if (interaction.canAlignFrames(files)) aligners.add(ALIGN_WITH_SIRIL);
        if (BayerMosaic.firstOf(files) == null) aligners.add(ALIGN_WITH_SPACEPIXELS);
        return aligners;
    }

    /** Publishes frames that are in a working folder of this run; frames anywhere else are used where they are. */
    private static Result finish(File source, File current, FitsFileInformation[] files, File sirilRun, List<File> created,
                                 Set<Path> existing, Options options, String alignment) throws Exception {
        Path frames = current.toPath().toAbsolutePath().normalize();
        boolean inWorkingFolder = created.stream().anyMatch(dir -> frames.startsWith(dir.toPath().toAbsolutePath().normalize()));
        if (!inWorkingFolder) {
            if (alignment != null && current.getAbsoluteFile().equals(source)) recordInPlace(source, files, alignment);
            return new Result(source, current, files, remaining(created), existing, false, null, alignment);
        }
        File prepared = publish(source, current, files, sirilRun, options.keepIntermediates());
        removeEmpty(created);
        return new Result(source, prepared, FitsImportService.readMetadata(prepared), remaining(created), existing, true, null, alignment);
    }

    /**
     * Records in the source folder that its own frames are the session's, with what the alignment check found, so the
     * command line finds them as prepared ({@link PreparedFolders#frames}) as the window does.
     */
    private static void recordInPlace(File source, FitsFileInformation[] files, String alignment) throws IOException {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("version", 1);
        manifest.put("outcome", "COMPLETED");
        manifest.put("engine", "NONE");
        manifest.put("inPlace", true);
        manifest.put("alignment", alignment);
        manifest.put("frameCount", files.length);
        String json = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(manifest);
        StagedFile.write(new File(source, PreparedFolders.MANIFEST), path -> Files.writeString(path, json, StandardCharsets.UTF_8));
    }

    private static Result declined(File source, List<File> created, Set<Path> existing, Options options, String reason) {
        if (options.removeOnFailure()) removeIntermediates(source, created, existing, null);
        return new Result(source, null, new FitsFileInformation[0], remaining(created), existing, false, reason, null);
    }

    /** The session's source folder for frames in {@code folder}: its parent for a prepared folder, else the folder. */
    public static File sourceOf(File folder) {
        File absolute = folder.getAbsoluteFile();
        File parent = absolute.getParentFile();
        if (parent != null && absolute.getName().startsWith(PreparedFolders.PREFIX)
                && new File(absolute, PreparedFolders.MANIFEST).isFile()) {
            return parent;
        }
        return absolute;
    }

    /** The conversion questions, put to the interaction. */
    private static DetectionInputPreparation.Questions questions(FitsImportInteraction interaction, Options options) {
        return new DetectionInputPreparation.Questions() {
            @Override public boolean convert(FitsInput.Input reference) {
                return interaction.confirm(conversionQuestion(reference), "Format Conversion Required") == FitsImportInteraction.YES;
            }

            @Override public Boolean keepNegativeValues(ImageScaling.Summary scan) {
                int choice = interaction.choose("This sequence contains values below zero. Add a common offset to preserve "
                                + "the background and its noise.\nSetting negative values to zero discards the low side of that "
                                + "noise; registration margins remain zero in either case.",
                        "Pixel Values Below Zero", new String[]{"Add an Offset (Recommended)", "Set to 0", "Cancel"});
                return choice == 0 ? Boolean.TRUE : choice == 1 ? Boolean.FALSE : null;
            }

            @Override public boolean keepNegativeValuesInXisf() {
                return true;
            }
        };
    }

    /** Says what the images are and what conversion writes. */
    static String conversionQuestion(FitsInput.Input reference) {
        String what = switch (reference.format()) {
            case MONO_16BIT -> reference.unsigned16Bit() ? "16-bit monochrome"
                    : "16-bit images that store their pixels with BZERO " + number(reference.bzero()) + " and BSCALE "
                      + number(reference.bscale()) + " (SpacePixels reads 16-bit images as unsigned: BZERO 32768, BSCALE 1)";
            case MONO_32BIT_INT, MONO_32BIT_FLOAT -> "32-bit monochrome";
            case COLOR_16BIT -> "16-bit colour";
            case COLOR_32BIT_INT, COLOR_32BIT_FLOAT -> "32-bit colour";
            case UNSUPPORTED -> "in a format SpacePixels cannot read";
        };
        return "These images are " + (reference.compressed() ? "compressed (.fz), " : "") + what + ".\n"
                + "SpacePixels detects on unsigned 16-bit monochrome FITS files.\n\n"
                + "Convert them into a new folder inside this one? The original files are kept.";
    }

    private static String number(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15 ? Long.toString((long) value) : Double.toString(value);
    }

    /** The Siril run folder holding an {@code aligned} folder, or null. */
    private static File sirilRunOf(File aligned) {
        File parent = aligned == null ? null : aligned.getAbsoluteFile().getParentFile();
        return parent != null && parent.getName().startsWith(SIRIL_RUN_PREFIX) ? parent : null;
    }

    private static void addCreated(List<File> created, Set<Path> existing, File folder) {
        if (folder == null) return;
        Path path = folder.toPath().toAbsolutePath().normalize();
        if (existing.contains(path)) return;
        for (File known : created) if (known.toPath().toAbsolutePath().normalize().equals(path)) return;
        created.add(folder.getAbsoluteFile());
    }

    /**
     * Publishes the frames of {@code frames} and their {@code preparation.json} into a fresh {@code prepared_<timestamp>}
     * folder directly inside {@code source}. Siril-aligned frames keep their names and bring the run's manifest and log;
     * other frames are renamed {@code frame_NNNNNN.fit} in frame order, with a manifest naming their originals. The
     * folder is staged as {@code _preparing_<timestamp>} and renamed once complete, so an interrupted run never looks
     * like a completed prepared folder.
     */
    static File publish(File source, File frames, FitsFileInformation[] files, File sirilRun, boolean copy) throws IOException {
        File staging = eu.startales.spacepixels.util.RunDirectories.create(source.toPath(), STAGING_PREFIX).toFile();
        try {
            if (sirilRun != null) {
                File[] aligned = PreparedFolders.frames(frames);
                if (aligned.length == 0) throw new IOException("Alignment produced no frame_*.fit files in " + frames);
                for (File frame : aligned) transfer(frame.toPath(), staging.toPath().resolve(frame.getName()), copy);
                for (String name : List.of(PreparedFolders.MANIFEST, "preparation.log")) {
                    File file = new File(sirilRun, name);
                    if (file.isFile()) transfer(file.toPath(), staging.toPath().resolve(name), copy);
                }
            } else {
                List<Map<String, Object>> entries = new ArrayList<>();
                for (int i = 0; i < files.length; i++) {
                    String output = String.format(Locale.ROOT, "frame_%06d.fit", i + 1);
                    transfer(Path.of(files[i].getFilePath()), staging.toPath().resolve(output), copy);
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("source", files[i].getFileName());
                    entry.put("output", output);
                    entries.add(entry);
                }
                Map<String, Object> manifest = new LinkedHashMap<>();
                manifest.put("version", 1);
                manifest.put("outcome", "COMPLETED");
                manifest.put("engine", "NONE");
                manifest.put("aligned", false);
                manifest.put("note", "Converted to unsigned 16-bit monochrome; not aligned.");
                manifest.put("frames", entries);
                String json = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(manifest);
                StagedFile.write(new File(staging, PreparedFolders.MANIFEST),
                        path -> Files.writeString(path, json, StandardCharsets.UTF_8));
            }
            String name = PreparedFolders.PREFIX + staging.getName().substring(STAGING_PREFIX.length());
            Path target = source.toPath().resolve(name);
            for (int n = 2; Files.exists(target); n++) target = source.toPath().resolve(name + "_" + n);
            Files.move(staging.toPath(), target);
            return target.toFile();
        } catch (IOException | RuntimeException failure) {
            OutputFolders.deleteUnfinished(staging);
            throw failure;
        }
    }

    private static void transfer(Path from, Path to, boolean copy) throws IOException {
        if (copy) Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
        else Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Removes working folders left empty (their frames moved into the prepared folder). */
    private static void removeEmpty(List<File> created) {
        for (int i = created.size() - 1; i >= 0; i--) {
            File folder = created.get(i);
            if (folder.isDirectory() && countFiles(folder) == 0) OutputFolders.deleteUnfinished(folder);
        }
    }

    private static List<File> remaining(List<File> created) {
        return created.stream().filter(File::isDirectory).toList();
    }

    /**
     * Deletes the working folders {@code intermediates} of a preparation of {@code source}, newest first. Never the
     * source folder, anything outside it, a folder among {@code existing} (the source's subfolders before the run), the
     * {@code keep} folder or a folder holding it, and never through a link. Returns how many were removed.
     */
    public static int removeIntermediates(File source, List<File> intermediates, Set<Path> existing, File keep) {
        if (intermediates == null || intermediates.isEmpty()) return 0;
        Path root = source.toPath().toAbsolutePath().normalize();
        Path kept = keep == null ? null : keep.toPath().toAbsolutePath().normalize();
        int removed = 0;
        for (int i = intermediates.size() - 1; i >= 0; i--) {
            File folder = intermediates.get(i);
            if (folder == null || !Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            Path path = folder.toPath().toAbsolutePath().normalize();
            if (!path.startsWith(root) || path.equals(root)) continue;
            if (kept != null && kept.startsWith(path)) continue;
            if (existing != null && existing.contains(path)) continue;
            OutputFolders.deleteUnfinished(folder);
            if (!folder.exists()) removed++;
            else LOGGER.warning("Could not remove the working folder " + folder);
        }
        return removed;
    }

    /** The source folder's direct subfolders, before a preparation creates its own. */
    public static Set<Path> directSubfolders(File folder) {
        Set<Path> folders = new HashSet<>();
        File[] children = folder == null ? null : folder.listFiles(File::isDirectory);
        if (children != null) for (File child : children) folders.add(child.toPath().toAbsolutePath().normalize());
        return folders;
    }

    /** What a working folder holds, for the question whether to remove it. */
    public static String describe(File folder) {
        String name = folder.getName();
        if (name.startsWith(CONVERSION_PREFIX)) return "16-bit monochrome copies made before alignment";
        if (name.startsWith(XISF_PREFIX)) return "FITS copies of the XISF images";
        if (name.startsWith("_exposure_") || name.equals("_no_exposure_time")) return "copies of the images with one exposure time";
        if (name.startsWith(SIRIL_RUN_PREFIX)) return "the alignment's working files";
        return "working files";
    }

    /** The bytes of the files in a folder and its subfolders, without following links. */
    public static long size(File folder) {
        try (Stream<Path> walk = Files.walk(folder.toPath())) {
            return walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).mapToLong(p -> p.toFile().length()).sum();
        } catch (IOException | java.io.UncheckedIOException unreadable) {
            return 0L;
        }
    }

    private static long countFiles(File folder) {
        try (Stream<Path> walk = Files.walk(folder.toPath())) {
            return walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).count();
        } catch (IOException | java.io.UncheckedIOException unreadable) {
            return 1L;
        }
    }
}
