package eu.startales.spacepixels.detection;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The frames of a session that the user left out, by file name. An excluded frame stays in the session and keeps its
 * number; quality control, detection and Auto-Tune pass it to the engine marked as excluded, so it is listed as
 * rejected ("Excluded by the user") and does not count towards the session's quality limits or the area every frame
 * covers. The files are never changed. Immutable; saved in the session's folder as {@value #FILE_NAME}, so opening
 * the same frames again, in the window or from the command line, keeps the exclusions.
 */
public final class FrameExclusions {
    /** The file in a session's folder. */
    public static final String FILE_NAME = "excluded_frames.json";
    static final int CURRENT_VERSION = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final FrameExclusions NONE = new FrameExclusions(Set.of());

    private final Set<String> names;

    private FrameExclusions(Collection<String> names) {
        TreeSet<String> sorted = new TreeSet<>();
        for (String name : names) if (name != null && !name.isBlank()) sorted.add(name);
        this.names = Collections.unmodifiableSet(sorted);
    }

    /** No excluded frames. */
    public static FrameExclusions none() {
        return NONE;
    }

    /** These file names excluded. */
    public static FrameExclusions of(Collection<String> fileNames) {
        return fileNames == null || fileNames.isEmpty() ? NONE : new FrameExclusions(fileNames);
    }

    /** The excluded file names, sorted. */
    public Set<String> names() {
        return names;
    }

    public boolean isEmpty() {
        return names.isEmpty();
    }

    /** Whether the frame with this file name is excluded. */
    public boolean isExcluded(String fileName) {
        return fileName != null && names.contains(fileName);
    }

    /** Whether this frame is excluded. */
    public boolean isExcluded(FitsFileInformation file) {
        return file != null && file.getFilePath() != null && isExcluded(new File(file.getFilePath()).getName());
    }

    /** Which of these frames are excluded, by position. */
    public boolean[] flags(FitsFileInformation[] files) {
        boolean[] flags = new boolean[files == null ? 0 : files.length];
        for (int i = 0; i < flags.length; i++) flags[i] = isExcluded(files[i]);
        return flags;
    }

    /** How many of these frames are excluded. */
    public int count(FitsFileInformation[] files) {
        int count = 0;
        for (boolean flag : flags(files)) if (flag) count++;
        return count;
    }

    /** These exclusions with the frames named changed: excluded when {@code excluded}, else included again. */
    public FrameExclusions with(Collection<String> fileNames, boolean excluded) {
        TreeSet<String> changed = new TreeSet<>(names);
        if (excluded) changed.addAll(fileNames);
        else changed.removeAll(fileNames);
        return changed.isEmpty() ? NONE : new FrameExclusions(changed);
    }

    /** A short stable text naming the excluded frames, for settings keys that must change with the exclusions. */
    public String key() {
        return names.isEmpty() ? "" : "excludedFrames=" + String.join("|", names);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof FrameExclusions that && names.equals(that.names);
    }

    @Override
    public int hashCode() {
        return names.hashCode();
    }

    @Override
    public String toString() {
        return names.toString();
    }

    /** The file of a session's folder. */
    public static File fileIn(File folder) {
        return new File(folder, FILE_NAME);
    }

    /** Writes the exclusions, replacing the previous ones only once the new file is complete; none removes the file. */
    public static void save(File folder, FrameExclusions exclusions) throws IOException {
        File file = fileIn(folder);
        if (exclusions == null || exclusions.isEmpty()) {
            Files.deleteIfExists(file.toPath());
            return;
        }
        Document document = new Document();
        document.version = CURRENT_VERSION;
        document.frames = new ArrayList<>(exclusions.names);
        try (StagedFile staged = new StagedFile(file)) {
            try (Writer writer = staged.newWriter()) {
                GSON.toJson(document, writer);
            }
            staged.publish();
        }
    }

    /** The saved exclusions of a session's folder; none when there is no file or it cannot be read. */
    public static FrameExclusions load(File folder) {
        File file = folder == null ? null : fileIn(folder);
        if (file == null || !file.isFile()) return NONE;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            Document document = GSON.fromJson(reader, Document.class);
            if (document == null || document.version > CURRENT_VERSION || document.frames == null) return NONE;
            return of(document.frames);
        } catch (IOException | JsonParseException failure) {
            return NONE;
        }
    }

    /**
     * The exclusions a run on {@code files} uses: the session's captured ones when {@code sky} belongs to the frames'
     * folder, else those saved in that folder.
     */
    public static FrameExclusions ofRun(FitsFileInformation[] files, eu.startales.spacepixels.skycatalog.SkySnapshot sky) {
        File directory = folderOf(files);
        if (directory == null) return NONE;
        if (sky != null && sky.belongsTo(directory) && sky.excludedFrames() != null) return sky.excludedFrames();
        return load(directory);
    }

    /** The folder of the first frame, or null. */
    static File folderOf(FitsFileInformation[] files) {
        if (files == null) return null;
        for (FitsFileInformation file : files) {
            if (file != null && file.getFilePath() != null) return new File(file.getFilePath()).getAbsoluteFile().getParentFile();
        }
        return null;
    }

    /** The saved form. */
    private static final class Document {
        int version;
        List<String> frames;
    }
}
