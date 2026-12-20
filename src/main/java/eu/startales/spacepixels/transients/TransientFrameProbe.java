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
import java.util.Iterator;
import java.util.Locale;

/** Reads the first frame's pixel size from image headers without decoding pixels. */
public final class TransientFrameProbe {
    private TransientFrameProbe() {
    }

    /**
     * Returns {width, height} of the first readable frame in the folder, using the image header for
     * standard images and half-size EXIF dimensions for camera RAW files; null when none can be read.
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
            if (!file.isFile()) continue;
            String ext = extension(file.getName());
            if (TransientRawSupport.isRaw(ext)) {
                ExifReader.Metadata exif = ExifReader.readRaw(file);
                if (exif.width > 0 && exif.height > 0) return new int[]{exif.width / 2, exif.height / 2};
            } else if (TransientInventory.IMAGE_EXTENSIONS.contains(ext)) {
                try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
                    if (in == null) continue;
                    Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
                    if (!readers.hasNext()) continue;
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
            }
        }
        return null;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
