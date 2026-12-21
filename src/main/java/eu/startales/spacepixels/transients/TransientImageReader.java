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
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Iterator;

/**
 * Reads fixed-camera frames through Java's image readers, one frame at a time. Pixels are
 * converted to monochrome signed-short values (0..255 for the eight-bit ImageIO sources of this
 * first version); callers keep at most the rolling window in memory.
 */
final class TransientImageReader {
    static {
        ImageIO.setUseCache(false);
    }

    private TransientImageReader() {
    }

    /**
     * Reads one frame as a colour image.
     *
     * @param file image file
     * @return decoded image
     * @throws IOException when the file cannot be decoded
     */
    static BufferedImage readColor(File file) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            if (in == null) throw new IOException("Cannot open image " + file);
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IOException("No image reader for " + file);
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                BufferedImage image = reader.read(0);
                if (image == null) throw new IOException("Cannot decode image " + file);
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * Reads one frame as a monochrome pixel matrix using the same luma weights as the fixed-camera
     * reference measurements.
     *
     * @param file image file
     * @return gray pixel rows
     * @throws IOException when the file cannot be decoded
     */
    static short[][] readGray(File file) throws IOException {
        if (file.getName().endsWith(TransientRawSupport.FRAME_EXTENSION)) return TransientRawSupport.readFrame(file);
        BufferedImage image = readColor(file);
        int w = image.getWidth(), h = image.getHeight();
        short[][] out = new short[h][w];
        int[] rgb = new int[w];
        for (int y = 0; y < h; y++) {
            image.getRGB(0, y, w, 1, rgb, 0, w);
            short[] row = out[y];
            for (int x = 0; x < w; x++) {
                int v = rgb[x];
                int r = (v >> 16) & 255, g = (v >> 8) & 255, b = v & 255;
                row[x] = (short) ((299 * r + 587 * g + 114 * b + 500) / 1000);
            }
        }
        return out;
    }
}
