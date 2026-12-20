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
     * Describes groups of different frame sizes for a refusal message. Small groups (up to five
     * files) name up to three files; a RAW/non-RAW split adds a one-line hint.
     *
     * @param groups map "widthxheight" to file names
     * @return message ending in a period
     */
    public static String mixedSizeMessage(Map<String, List<String>> groups) {
        StringBuilder list = new StringBuilder();
        boolean anyAllRaw = false, anyAllNonRaw = false, anyAllJpeg = false;
        for (Map.Entry<String, List<String>> entry : groups.entrySet()) {
            List<String> names = entry.getValue();
            int count = names.size();
            if (list.length() > 0) list.append(", ");
            list.append(count).append(" frame").append(count == 1 ? "" : "s").append(" ").append(entry.getKey());
            if (count <= 5) {
                list.append(" (");
                int shown = Math.min(3, count);
                for (int i = 0; i < shown; i++) {
                    if (i > 0) list.append(", ");
                    list.append(names.get(i));
                }
                if (count > shown) list.append(", ...");
                list.append(")");
            }
            boolean allRaw = !names.isEmpty(), allNonRaw = !names.isEmpty(), allJpeg = !names.isEmpty();
            for (String name : names) {
                String ext = extension(name);
                boolean raw = TransientRawSupport.isRaw(ext);
                allRaw &= raw;
                allNonRaw &= !raw;
                allJpeg &= ext.equals("jpg") || ext.equals("jpeg");
            }
            anyAllRaw |= allRaw;
            anyAllNonRaw |= allNonRaw;
            anyAllJpeg |= allNonRaw && allJpeg;
        }
        String message = "Mixed frame sizes in folder: " + list + ". Use frames of one size per run.";
        if (anyAllRaw && anyAllNonRaw) {
            message += anyAllJpeg ? " RAW and JPEG copies of the same shots? Move one set out."
                    : " RAW and non-RAW copies of the same shots? Move one set out.";
        }
        return message;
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
