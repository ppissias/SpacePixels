package eu.startales.spacepixels.preparation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Finding a session's detection-ready frames on disk: the session folder itself when it already holds aligned frames
 * ({@code frame_*.fit}, as SpacePixels writes them), an {@code aligned} subfolder holding them, or its latest
 * completed Siril preparation ({@code spacepixels_prepared_<time>/aligned}, either directly inside the session or
 * inside a format-conversion subfolder such as {@code _16bit_converted}, {@code _fits_converted},
 * {@code _decompressed} or {@code _spacepixels_prepared_mono16_*}). The command line's workspace and the agent board
 * both find frames this way.
 */
public final class PreparedFolders {
    private PreparedFolders() { }

    /** The detection-ready folder of a session folder, or null before preparation. */
    public static File latest(File source) {
        if (source == null || !source.isDirectory()) return null;
        if (frames(source).length > 0) return source;
        File directAligned = new File(source, "aligned");
        if (directAligned.isDirectory() && frames(directAligned).length > 0) return directAligned;
        File bestRun = null;
        File bestAligned = null;
        java.util.List<File> parents = new java.util.ArrayList<>();
        parents.add(source);
        File[] children = source.listFiles(f -> f.isDirectory() && f.getName().startsWith("_"));
        if (children != null) {
            Arrays.sort(children);
            parents.addAll(Arrays.asList(children));
        }
        for (File parent : parents) {
            File[] runs = parent.listFiles(f -> f.isDirectory() && f.getName().startsWith("spacepixels_prepared_"));
            if (runs == null) continue;
            Arrays.sort(runs);
            for (int i = runs.length - 1; i >= 0; i--) {
                File aligned = new File(runs[i], "aligned");
                if (aligned.isDirectory() && "COMPLETED".equals(outcome(new File(runs[i], "preparation.json")))) {
                    if (bestRun == null || runs[i].getName().compareTo(bestRun.getName()) > 0) {
                        bestRun = runs[i];
                        bestAligned = aligned;
                    }
                    break;
                }
            }
        }
        return bestAligned;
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
