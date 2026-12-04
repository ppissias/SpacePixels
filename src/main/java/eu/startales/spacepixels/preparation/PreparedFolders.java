package eu.startales.spacepixels.preparation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsInput;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Finding a session's detection-ready unsigned 16-bit monochrome frames on disk: the newest completed
 * {@code prepared_<timestamp>} folder directly inside the session folder, or the session folder itself when it
 * already directly holds aligned unsigned 16-bit monochrome frames ({@code frame_*.fit}). The command line's
 * workspace and the agent board both find frames this way.
 */
public final class PreparedFolders {
    /** Prefix of prepared session folders written directly inside a session folder. */
    public static final String PREFIX = "prepared_";
    /** The manifest of a prepared folder: what made it, and whether it completed. */
    public static final String MANIFEST = "preparation.json";

    private PreparedFolders() { }

    /** The detection-ready unsigned 16-bit monochrome folder of a session folder, or null before preparation. */
    public static File latest(File source) {
        File prepared = latestCompleted(source);
        if (prepared != null) return prepared;
        if (source != null && source.isDirectory() && hasReadyFrames(source)) return source;
        return null;
    }

    /** The newest completed {@code prepared_<timestamp>} folder directly inside {@code source} with ready frames, or null. */
    public static File latestCompleted(File source) {
        if (source == null || !source.isDirectory()) return null;
        File[] preparedDirs = source.listFiles(f -> f.isDirectory() && f.getName().startsWith(PREFIX));
        if (preparedDirs == null) return null;
        Arrays.sort(preparedDirs);
        for (int i = preparedDirs.length - 1; i >= 0; i--) {
            File candidate = preparedDirs[i];
            File manifest = new File(candidate, MANIFEST);
            if (!manifest.isFile() || !"COMPLETED".equals(outcome(manifest))) continue;
            if (hasReadyFrames(candidate)) return candidate;
        }
        return null;
    }

    /** True when {@code folder} holds at least one {@code frame_*.fit} and all of them are unsigned 16-bit monochrome FITS. */
    private static boolean hasReadyFrames(File folder) {
        File[] list = frames(folder);
        if (list.length == 0) return false;
        for (File file : list) {
            if (!FitsInput.isDetectionReady(file)) return false;
        }
        return true;
    }

    /**
     * The prepared frames directly in a folder, in name order (frame 1 first); empty when none: the {@code frame_*.fit}
     * files, or, in a folder whose frames were checked and used in place (a completed {@link #MANIFEST} in it and no
     * {@code frame_*.fit}), all its FITS images.
     */
    public static File[] frames(File folder) {
        File[] frames = folder == null ? null : folder.listFiles((dir, name) -> name.startsWith("frame_") && name.endsWith(".fit"));
        if (frames == null) return new File[0];
        if (frames.length == 0 && usedInPlace(folder)) {
            try {
                frames = FitsInput.list(folder);
            } catch (java.io.IOException unreadable) {
                return new File[0];
            }
        }
        Arrays.sort(frames);
        return frames;
    }

    /** Whether the folder's own frames were prepared in place: a completed manifest beside them. */
    private static boolean usedInPlace(File folder) {
        File manifest = new File(folder, MANIFEST);
        return manifest.isFile() && "COMPLETED".equals(outcome(manifest));
    }

    private static String outcome(File manifest) {
        try {
            JsonObject root = JsonParser.parseString(Files.readString(manifest.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
            return root.has("outcome") ? root.get("outcome").getAsString() : null;
        } catch (Exception unreadable) {
            return null;
        }
    }
}
