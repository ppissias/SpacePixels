/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads frame pixel sizes from headers without decoding pixels. */
public final class TransientFrameProbe {
    private static final Map<String, CachedSizes> SIZE_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, CachedSizes>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedSizes> eldest) {
                    return size() > 4;
                }
            });

    private static final class CachedSizes {
        final long signature;
        final Map<String, List<String>> files;

        CachedSizes(long signature, Map<String, List<String>> files) {
            this.signature = signature;
            this.files = files;
        }
    }

    private TransientFrameProbe() {
    }

    /**
     * Camera RAW frames of a folder that an earlier run converted and saved, and that still match their RAW files.
     *
     * @param rawNames the names of the RAW files with a saved frame
     * @param folderName the newest folder they come from, or null when there are none
     * @param width width in pixels of the first saved frame, or 0 when there are none
     * @param height height in pixels of the first saved frame, or 0 when there are none
     */
    public record SavedFrames(Set<String> rawNames, String folderName, int width, int height) {
    }

    /**
     * Finds the camera RAW frames of a source folder that an earlier run converted and saved.
     *
     * @param folder source folder
     * @return the saved frames that still match their RAW files
     */
    public static SavedFrames savedFrames(File folder) {
        TransientPreparedFrames saved = TransientPreparedFrames.find(folder);
        int[] size = saved.frameSize();
        return new SavedFrames(saved.rawNames(), saved.folder() == null ? null : saved.folder().getName(),
                size == null ? 0 : size[0], size == null ? 0 : size[1]);
    }

    /**
     * Whether a folder holds frames saved by an earlier fixed-camera run, rather than original frames.
     *
     * @param folder chosen folder
     * @return true for a folder of saved frames
     */
    public static boolean isSavedFramesFolder(File folder) {
        return TransientPreparedFrames.isSavedFramesFolder(folder);
    }

    /**
     * Returns {width, height} of the first readable frame in the folder, using the image header for
     * standard images and half-size EXIF/raw-IFD dimensions for camera RAW files; null when none can
     * be read. RAW header sizes are approximate for estimates only (the decoded size can differ by
     * border pixels).
     *
     * @param folder frame folder
     * @return {width, height} or null
     */
    public static int[] firstFramePixelSize(File folder) {
        if (folder == null || !folder.isDirectory()) return null;
        File[] files = folder.listFiles();
        if (files == null) return null;
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        for (File file : files) {
            int[] size = probe(file);
            if (size != null) return size;
        }
        return null;
    }

    /**
     * Groups frame files by header size (for RAW, half the EXIF/raw-IFD size) to detect mixed-size
     * folders. Files whose header has no size are omitted.
     *
     * @param folder frame folder
     * @return map "widthxheight" to file names in file-name order
     */
    public static Map<String, List<String>> frameSizeFiles(File folder) {
        Map<String, List<String>> empty = new LinkedHashMap<>();
        if (folder == null || !folder.isDirectory()) return empty;
        File[] files = folder.listFiles();
        if (files == null) return empty;
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        // Cache by folder and a cheap name/length/modification signature; the dialog runs this
        // off the event thread and reuses the result while settings change.
        long signature = 1125899906842597L;
        for (File f : files) {
            for (int i = 0; i < f.getName().length(); i++) signature = 31 * signature + f.getName().charAt(i);
            signature = 31 * signature + f.length();
            signature = 31 * signature + f.lastModified();
        }
        String key = folder.getAbsolutePath();
        CachedSizes cached = SIZE_CACHE.get(key);
        if (cached != null && cached.signature == signature) return copyGroups(cached.files);
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (File file : files) {
            if (!file.isFile()) continue;
            int[] size = probe(file);
            if (size == null) continue;
            out.computeIfAbsent(size[0] + "x" + size[1], k -> new ArrayList<>()).add(file.getName());
        }
        SIZE_CACHE.put(key, new CachedSizes(signature, copyGroups(out)));
        return copyGroups(out);
    }

    /**
     * Counts frames by header size (for RAW, half the EXIF/raw-IFD size); files whose header has no
     * size are omitted.
     *
     * @param folder frame folder
     * @return map "widthxheight" to frame count in file-name order
     */
    public static Map<String, Integer> frameSizeCounts(File folder) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : frameSizeFiles(folder).entrySet()) {
            out.put(entry.getKey(), entry.getValue().size());
        }
        return out;
    }

    /**
     * A group of frame files that share one header pixel size and one file format. RAW sizes are
     * half the header size, like the decoded cache. Sets from {@link #frameSets(File)} come largest
     * first.
     */
    public static final class FrameSet {
        /** Frame width in pixels. */
        public final int width;
        /** Frame height in pixels. */
        public final int height;
        /** Upper-case display format, for example "JPEG", "TIFF" or "CR2". */
        public final String format;
        /** File names in file-name order. */
        public final List<String> files;

        /**
         * Creates a frame set.
         *
         * @param width frame width in pixels
         * @param height frame height in pixels
         * @param format display format, as in {@link #describe()}
         * @param files file names in the set
         */
        public FrameSet(int width, int height, String format, List<String> files) {
            this.width = width;
            this.height = height;
            this.format = format;
            this.files = List.copyOf(files);
        }

        /** Number of frames in the set. */
        public int size() {
            return files.size();
        }

        /** Whether the set holds camera RAW files. */
        public boolean isRaw() {
            return !files.isEmpty() && TransientRawSupport.isRaw(extension(files.get(0)));
        }

        /** For example "515 frames 2592x1728 CR2" or "1 frame 32x24 JPEG". */
        public String describe() {
            return size() + (size() == 1 ? " frame " : " frames ") + width + "x" + height + " " + format;
        }

        /** As {@link #describe()}, with up to three file names for sets of five frames or fewer. */
        public String describeWithNames() {
            if (size() > 5) return describe();
            StringBuilder text = new StringBuilder(describe()).append(" (");
            int shown = Math.min(3, size());
            for (int i = 0; i < shown; i++) {
                if (i > 0) text.append(", ");
                text.append(files.get(i));
            }
            if (size() > shown) text.append(", ...");
            return text.append(")").toString();
        }
    }

    /**
     * Groups frame files by header size and file format (for RAW, half the header size), largest
     * sets first. A set is larger when it holds more frames; ties prefer the larger frame area,
     * then a standard image format over RAW, then format name and file name. Files without a
     * readable header size are omitted.
     *
     * @param folder frame folder
     * @return frame sets, largest first; empty when no header size can be read
     */
    public static List<FrameSet> frameSets(File folder) {
        List<FrameSet> sets = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : frameSizeFiles(folder).entrySet()) {
            int x = entry.getKey().indexOf('x');
            int width = Integer.parseInt(entry.getKey().substring(0, x));
            int height = Integer.parseInt(entry.getKey().substring(x + 1));
            Map<String, List<String>> byFormat = new LinkedHashMap<>();
            for (String name : entry.getValue()) {
                byFormat.computeIfAbsent(displayFormat(name), key -> new ArrayList<>()).add(name);
            }
            for (Map.Entry<String, List<String>> group : byFormat.entrySet()) {
                sets.add(new FrameSet(width, height, group.getKey(), group.getValue()));
            }
        }
        sortLargestFirst(sets);
        return sets;
    }

    /** Sorts frame sets largest first with the tie-break of {@link #frameSets(File)}. */
    static void sortLargestFirst(List<FrameSet> sets) {
        sets.sort((a, b) -> {
            int byCount = Integer.compare(b.size(), a.size());
            if (byCount != 0) return byCount;
            int byArea = Long.compare((long) b.width * b.height, (long) a.width * a.height);
            if (byArea != 0) return byArea;
            int byRaw = Boolean.compare(a.isRaw(), b.isRaw());
            if (byRaw != 0) return byRaw;
            int byFormat = a.format.compareTo(b.format);
            if (byFormat != 0) return byFormat;
            String firstA = a.files.isEmpty() ? "" : a.files.get(0);
            String firstB = b.files.isEmpty() ? "" : b.files.get(0);
            return firstA.compareToIgnoreCase(firstB);
        });
    }

    /**
     * Describes mixed frame sets for a refusal or suggestion: the sets, the largest set to use,
     * and how many frames it leaves out. Small sets (up to five files) name up to three files; a
     * RAW/non-RAW split adds a one-line hint.
     *
     * @param sets frame sets, largest first, at least two
     * @return message ending in a period
     */
    public static String mixedSetsMessage(List<FrameSet> sets) {
        StringBuilder list = new StringBuilder();
        boolean anyRaw = false, anyStandard = false, anyJpeg = false;
        int total = 0;
        for (FrameSet set : sets) {
            if (list.length() > 0) list.append(", ");
            list.append(set.describeWithNames());
            total += set.size();
            anyRaw |= set.isRaw();
            anyStandard |= !set.isRaw();
            anyJpeg |= set.format.equals("JPEG");
        }
        FrameSet largest = sets.get(0);
        int others = total - largest.size();
        String message = "Mixed frame sizes or types in folder: " + list + ". Use only the largest set ("
                + largest.describe() + "), excluding the other " + others + " frame" + (others == 1 ? "" : "s")
                + ", or move the other frames to another folder.";
        if (anyRaw && anyStandard) {
            message += anyJpeg ? " RAW and JPEG copies of the same shots? Move one set out."
                    : " RAW and non-RAW copies of the same shots? Move one set out.";
        }
        return message;
    }

    /** Display format of a frame file: "JPEG" for .jpg/.jpeg, "TIFF" for .tif/.tiff, else the upper-case extension. */
    static String displayFormat(String fileName) {
        String ext = extension(fileName);
        if (ext.equals("jpg") || ext.equals("jpeg")) return "JPEG";
        if (ext.equals("tif") || ext.equals("tiff")) return "TIFF";
        return ext.toUpperCase(Locale.ROOT);
    }

    private static Map<String, List<String>> copyGroups(Map<String, List<String>> groups) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : groups.entrySet()) {
            copy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return copy;
    }

    private static int[] probe(File file) {
        if (!file.isFile()) return null;
        String ext = extension(file.getName());
        if (TransientRawSupport.isRaw(ext)) {
            ExifReader.Metadata exif = ExifReader.readRaw(file);
            if (exif.width > 0 && exif.height > 0) return new int[]{exif.width / 2, exif.height / 2};
            return null;
        }
        if (!TransientInventory.IMAGE_EXTENSIONS.contains(ext)) return null;
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            if (in == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width > 0 && height > 0) return new int[]{width, height};
            } finally {
                reader.dispose();
            }
        } catch (Exception ignored) {
            // Try the next readable frame.
        }
        return null;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
