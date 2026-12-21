/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.preparation.PreparedFolders;
import eu.startales.spacepixels.util.RunDirectories;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Camera RAW frames that Siril decoded in an earlier fixed-camera run, saved for later runs on the same folder.
 *
 * <p>They live in a {@code prepared_<date>_<time>} folder directly inside the source folder: one half-size
 * monochrome frame per RAW file ({@code <RAW file name>.fits}, a 16-bit FITS file that other programs open, as in
 * the run's own RAW cache; see {@link TransientRawSupport#writeFrame}) and a manifest, {@value #MANIFEST}, that
 * records the RAW file each frame came from with its size and modification time.
 * A later run uses a saved frame only while its RAW file still has that size and time, so an edited or replaced file
 * is decoded again. The manifest is rewritten after each Siril batch, so a cancelled run keeps the frames it
 * finished and the next run decodes only the rest.</p>
 *
 * <p>Session preparation also writes {@code prepared_} folders, with {@link PreparedFolders#MANIFEST} and
 * {@code frame_*.fit} frames. This class reads only folders with its own manifest, and its folders hold neither of
 * those, so neither kind is taken for the other.</p>
 */
final class TransientPreparedFrames {
    /** The manifest of a folder of saved fixed-camera frames. */
    static final String MANIFEST = "fixed_camera_frames.json";
    /** What the manifest describes, so another JSON file of the same name is not taken for one. */
    static final String KIND = "SpacePixels fixed-camera frames";
    /**
     * The manifest and frame format; a later change of either starts a new folder instead of mixing. Format 1 held
     * {@code .mono16} frames, which are no longer read: their RAW files are decoded again.
     */
    static final int FORMAT = 2;
    /** How the frames were made from the RAW mosaic. */
    static final String REDUCTION = "2x2 super-pixel mean of the raw colour mosaic: half size, monochrome";
    /** The extension of a saved frame. */
    static final String FRAME_EXTENSION = TransientRawSupport.FRAME_EXTENSION;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /**
     * One saved frame and the RAW file it was made from.
     *
     * @param frame the saved frame file
     * @param sourceName the RAW file's name in the source folder
     * @param sourceBytes the RAW file's size when it was decoded
     * @param sourceModified the RAW file's modification time when it was decoded, in milliseconds
     * @param width frame width in pixels
     * @param height frame height in pixels
     * @param decoder the decoder that made it, such as "siril 1.4.4"
     */
    record Saved(File frame, String sourceName, long sourceBytes, long sourceModified, int width, int height,
                 String decoder) {
    }

    private final File folder;
    private final Map<String, Saved> frames;

    private TransientPreparedFrames(File folder, Map<String, Saved> frames) {
        this.folder = folder;
        this.frames = frames;
    }

    /** No saved frames. */
    static TransientPreparedFrames none() {
        return new TransientPreparedFrames(null, Map.of());
    }

    /**
     * Finds the saved frames for the RAW files of a source folder: for each RAW file, the saved frame in the newest
     * folder whose recorded size and time still match the file and whose frame file is complete.
     *
     * @param source the source folder, or null
     * @return the saved frames; empty when there are none
     */
    static TransientPreparedFrames find(File source) {
        Map<String, Saved> found = new LinkedHashMap<>();
        File newest = null;
        for (File dir : folders(source)) {
            Map<String, Saved> saved = read(dir);
            if (saved == null) continue;
            for (Saved frame : saved.values()) {
                if (found.containsKey(frame.sourceName()) || !matches(source, frame)) continue;
                found.put(frame.sourceName(), frame);
                if (newest == null) newest = dir;
            }
        }
        return new TransientPreparedFrames(newest, found);
    }

    /** True when a saved frame's RAW file is unchanged and its frame file is whole. */
    private static boolean matches(File source, Saved frame) {
        File raw = new File(source, frame.sourceName());
        if (!raw.isFile() || raw.length() != frame.sourceBytes() || raw.lastModified() != frame.sourceModified()) {
            return false;
        }
        return TransientRawSupport.isWholeFrame(frame.frame(), frame.width(), frame.height());
    }

    /** The newest folder that supplied a saved frame, or null when none matched. */
    File folder() {
        return folder;
    }

    /** The saved frame for a RAW file, or null when it has none that still matches. */
    Saved lookup(File raw) {
        return raw == null ? null : frames.get(raw.getName());
    }

    /** How many saved frames matched. */
    int size() {
        return frames.size();
    }

    /** {width, height} of the first saved frame that matched, or null when none did. */
    int[] frameSize() {
        for (Saved frame : frames.values()) return new int[]{frame.width(), frame.height()};
        return null;
    }

    /** The names of the RAW files that have a matching saved frame. */
    Set<String> rawNames() {
        return Set.copyOf(frames.keySet());
    }


    /** True when {@code folder} is a folder of saved fixed-camera frames rather than a source folder. */
    static boolean isSavedFramesFolder(File folder) {
        return folder != null && folder.getName().startsWith(PreparedFolders.PREFIX)
                && new File(folder, MANIFEST).isFile();
    }

    /**
     * Opens the folder to save newly decoded frames in: the newest folder of saved frames, so that a cancelled
     * conversion is completed in place, or else a new {@code prepared_<date>_<time>} folder inside the source folder.
     *
     * @param source the source folder
     * @return the writer
     * @throws IOException when the source folder cannot hold a new folder or manifest
     */
    static Writer writer(File source) throws IOException {
        for (File dir : folders(source)) {
            Map<String, Saved> saved = read(dir);
            if (saved != null) return new Writer(dir, new LinkedHashMap<>(saved), false);
        }
        File created = RunDirectories.create(source.toPath(), PreparedFolders.PREFIX).toFile();
        Writer writer = new Writer(created, new LinkedHashMap<>(), true);
        try {
            writer.publish();
        } catch (IOException failure) {
            TransientRawSupport.deleteTree(created.toPath());
            throw failure;
        }
        return writer;
    }

    /** Records frames as they are saved and rewrites the manifest after each batch. Used by one run at a time. */
    static final class Writer {
        private final File folder;
        private final Map<String, Saved> frames;
        private final boolean created;
        private int added;

        private Writer(File folder, Map<String, Saved> frames, boolean created) {
            this.folder = folder;
            this.frames = frames;
            this.created = created;
        }

        /** The folder the frames are saved in. */
        File folder() {
            return folder;
        }

        /** Where the frame for a RAW file is saved. */
        File frameFile(File raw) {
            return new File(folder, raw.getName() + FRAME_EXTENSION);
        }

        /**
         * Records a frame saved in {@link #frameFile(File)}; {@link #publish()} writes it into the manifest.
         *
         * @param raw the RAW file it was decoded from
         * @param width frame width in pixels
         * @param height frame height in pixels
         * @param decoder the decoder, such as "siril 1.4.4"
         */
        void add(File raw, int width, int height, String decoder) {
            frames.put(raw.getName(), new Saved(frameFile(raw), raw.getName(), raw.length(), raw.lastModified(),
                    width, height, decoder == null ? "" : decoder));
            added++;
        }

        /** Rewrites the manifest with every frame recorded so far, replacing the old one in one step. */
        void publish() throws IOException {
            JsonObject root = new JsonObject();
            root.addProperty("kind", KIND);
            root.addProperty("format", FORMAT);
            root.addProperty("reduction", REDUCTION);
            JsonObject list = new JsonObject();
            for (Saved frame : frames.values()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("file", frame.frame().getName());
                entry.addProperty("sourceBytes", frame.sourceBytes());
                entry.addProperty("sourceModified", frame.sourceModified());
                entry.addProperty("width", frame.width());
                entry.addProperty("height", frame.height());
                entry.addProperty("decoder", frame.decoder());
                list.add(frame.sourceName(), entry);
            }
            root.add("frames", list);
            String json = GSON.toJson(root);
            StagedFile.write(new File(folder, MANIFEST), path -> Files.writeString(path, json, StandardCharsets.UTF_8));
        }

        /** Removes the folder when this run created it and saved nothing in it, as after an early cancel. */
        void discardIfEmpty() {
            if (created && added == 0) TransientRawSupport.deleteTree(folder.toPath());
        }
    }

    /** The {@code prepared_} folders directly inside {@code source}, newest name first. */
    private static List<File> folders(File source) {
        File[] dirs = source == null ? null
                : source.listFiles(f -> f.isDirectory() && f.getName().startsWith(PreparedFolders.PREFIX));
        if (dirs == null) return List.of();
        Arrays.sort(dirs);
        List<File> newestFirst = new ArrayList<>(Arrays.asList(dirs));
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    /** A folder's saved frames by RAW file name, or null when it holds no readable manifest of this kind and format. */
    private static Map<String, Saved> read(File dir) {
        File manifest = new File(dir, MANIFEST);
        if (!manifest.isFile()) return null;
        try {
            JsonElement parsed = JsonParser.parseString(Files.readString(manifest.toPath(), StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) return null;
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("kind") || !KIND.equals(root.get("kind").getAsString())) return null;
            if (!root.has("format") || root.get("format").getAsInt() != FORMAT) return null;
            if (!root.has("reduction") || !REDUCTION.equals(root.get("reduction").getAsString())) return null;
            Map<String, Saved> frames = new LinkedHashMap<>();
            JsonObject list = root.has("frames") && root.get("frames").isJsonObject()
                    ? root.getAsJsonObject("frames") : new JsonObject();
            for (Map.Entry<String, JsonElement> item : list.entrySet()) {
                JsonObject entry = item.getValue().getAsJsonObject();
                String fileName = entry.get("file").getAsString();
                if (!plainName(fileName) || !plainName(item.getKey())) continue;
                frames.put(item.getKey(), new Saved(new File(dir, fileName), item.getKey(),
                        entry.get("sourceBytes").getAsLong(), entry.get("sourceModified").getAsLong(),
                        entry.get("width").getAsInt(), entry.get("height").getAsInt(),
                        entry.has("decoder") ? entry.get("decoder").getAsString() : ""));
            }
            return frames;
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** True for a bare file name: no folder part, so a manifest cannot point outside its folders. */
    private static boolean plainName(String name) {
        return name != null && !name.isEmpty() && !name.contains("/") && !name.contains("\\")
                && !name.equals(".") && !name.equals("..");
    }
}
