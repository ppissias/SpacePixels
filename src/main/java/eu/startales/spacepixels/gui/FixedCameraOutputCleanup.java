/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * Guarded cleanup of a cancelled or failed fixed-camera run. Only a timestamped folder created by this
 * run is removed, and only when it is the exact recorded path and a direct child of the source or chosen
 * output folder with the run-folder name. The service itself deletes raw_cache in a finally block.
 */
final class FixedCameraOutputCleanup {
    private FixedCameraOutputCleanup() {
    }

    /** True when the name is a timestamped transients run folder (with an optional collision suffix). */
    static boolean isTimestampFolderName(String name) {
        return name != null && name.matches("transients_\\d{8}_\\d{6}(_\\d+)?");
    }

    /** Removes a run-created timestamped folder only when the exact path and parent rules allow it. */
    static boolean removeCreatedFolder(File source, File chosenOutputParent, File createdDir) {
        if (createdDir == null) return false;
        Path path = createdDir.toPath().toAbsolutePath().normalize();
        Path parent = path.getParent();
        if (parent == null || !Files.isDirectory(path) || !isTimestampFolderName(path.getFileName().toString())) {
            return false;
        }
        Path sourcePath = source == null ? null : source.toPath().toAbsolutePath().normalize();
        Path chosenPath = chosenOutputParent == null ? null : chosenOutputParent.toPath().toAbsolutePath().normalize();
        if (!parent.equals(sourcePath) && !parent.equals(chosenPath)) return false;
        deleteTree(path);
        return true;
    }

    private static void deleteTree(Path root) {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best effort cleanup.
                }
            });
        } catch (IOException ignored) {
            // Best effort cleanup.
        }
    }
}
