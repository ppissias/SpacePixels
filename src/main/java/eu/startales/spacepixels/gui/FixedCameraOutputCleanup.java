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
import java.util.List;

/**
 * Guarded cleanup of a cancelled or failed fixed-camera run. A timestamped folder created by this run is
 * removed recursively only when it is the exact recorded path and a direct child of the source or chosen
 * output parent with the run-folder name; otherwise only the files the run writes are removed.
 */
final class FixedCameraOutputCleanup {
    private static final List<String> WRITTEN_FILES = List.of("transient_report.html", "transients.json",
            "transient_report.css", "suggested_excluded_areas.json");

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

    /** Removes only the well-known files the run writes inside an existing output folder. */
    static void removeWrittenFiles(File outputDir) {
        if (outputDir == null) return;
        Path dir = outputDir.toPath().toAbsolutePath().normalize();
        Path cache = dir.resolve("raw_cache");
        if (Files.isDirectory(cache)) deleteTree(cache);
        for (String name : WRITTEN_FILES) {
            try {
                Files.deleteIfExists(dir.resolve(name));
            } catch (IOException ignored) {
                // Best effort cleanup; the run already failed or was cancelled.
            }
        }
    }

    /** Removes the created folder under the guard, else the written files inside the run's output folder. */
    static void cleanup(File source, File chosenOutputParent, File createdDir, File outputDir) {
        if (!removeCreatedFolder(source, chosenOutputParent, createdDir)) {
            removeWrittenFiles(outputDir != null ? outputDir : createdDir);
        }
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
