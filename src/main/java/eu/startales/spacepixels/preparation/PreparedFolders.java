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

    private PreparedFolders() { }

    /** The detection-ready unsigned 16-bit monochrome folder of a session folder, or null before preparation. */
    public static File latest(File source) {
        if (source == null || !source.isDirectory()) return null;
        File[] preparedDirs = source.listFiles(f -> f.isDirectory() && f.getName().startsWith(PREFIX));
        if (preparedDirs != null && preparedDirs.length > 0) {
            Arrays.sort(preparedDirs);
            for (int i = preparedDirs.length - 1; i >= 0; i--) {
                File candidate = preparedDirs[i];
                File manifest = new File(candidate, "preparation.json");
                if (!manifest.isFile() || !"COMPLETED".equals(outcome(manifest))) continue;
                if (hasReadyFrames(candidate)) return candidate;
            }
        }
        if (hasReadyFrames(source)) return source;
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

    /** The aligned frames ({@code frame_*.fit}) directly in a folder, in name order (frame 1 first); empty when none. */
    public static File[] frames(File folder) {
        File[] frames = folder == null ? null : folder.listFiles((dir, name) -> name.startsWith("frame_") && name.endsWith(".fit"));
        if (frames == null) return new File[0];
        Arrays.sort(frames);
        return frames;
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
