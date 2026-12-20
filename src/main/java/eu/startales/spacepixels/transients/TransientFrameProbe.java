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
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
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
        final Map<String, Integer> sizes;

        CachedSizes(long signature, Map<String, Integer> sizes) {
            this.signature = signature;
            this.sizes = sizes;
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
     * Counts frames by header size (for RAW, half the EXIF/raw-IFD size) to detect mixed-size folders.
     * Files whose header has no size are omitted.
     *
     * @param folder frame folder
     * @return map "widthxheight" to frame count in file-name order
     */
    public static Map<String, Integer> frameSizeCounts(File folder) {
        Map<String, Integer> empty = new LinkedHashMap<>();
        if (folder == null || !folder.isDirectory()) return empty;
        File[] files = folder.listFiles();
        if (files == null) return empty;
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        // Cache by folder and a cheap name/length/modification signature: the dialog validates
        // repeatedly while settings change, and RAW headers would otherwise be re-read each time.
        long signature = 1125899906842597L;
        for (File f : files) {
            for (int i = 0; i < f.getName().length(); i++) signature = 31 * signature + f.getName().charAt(i);
            signature = 31 * signature + f.length();
            signature = 31 * signature + f.lastModified();
        }
        String key = folder.getAbsolutePath();
        CachedSizes cached = SIZE_CACHE.get(key);
        if (cached != null && cached.signature == signature) return new LinkedHashMap<>(cached.sizes);
        Map<String, Integer> out = new LinkedHashMap<>();
        for (File file : files) {
            if (!file.isFile()) continue;
            int[] size = probe(file);
            if (size == null) continue;
            out.merge(size[0] + "x" + size[1], 1, Integer::sum);
        }
        SIZE_CACHE.put(key, new CachedSizes(signature, new LinkedHashMap<>(out)));
        return out;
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
