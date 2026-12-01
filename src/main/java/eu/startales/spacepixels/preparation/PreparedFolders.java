package eu.startales.spacepixels.preparation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Finding a session's detection-ready frames on disk: the session folder itself when it already holds aligned frames
 * ({@code frame_*.fit}, as SpacePixels writes them), otherwise its latest completed preparation
 * ({@code _16bit_converted/spacepixels_prepared_<time>/aligned}). The command line's workspace and the agent board
 * both find frames this way.
 */
public final class PreparedFolders {
    private PreparedFolders() { }

    /** The detection-ready folder of a session folder, or null before preparation. */
    public static File latest(File source) {
        if (frames(source).length > 0) return source;
        File converted = new File(source, "_16bit_converted");
        File[] runs = converted.listFiles(f -> f.isDirectory() && f.getName().startsWith("spacepixels_prepared_"));
        if (runs == null) return null;
        Arrays.sort(runs);
        for (int i = runs.length - 1; i >= 0; i--) {
            File aligned = new File(runs[i], "aligned");
            if (aligned.isDirectory() && "COMPLETED".equals(outcome(new File(runs[i], "preparation.json")))) return aligned;
        }
        return null;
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
