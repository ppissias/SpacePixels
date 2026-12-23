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
 * Loads one frame at a time as signed-short monochrome rows. FITS uses the selected sequence scale,
 * RAW uses the decoded mosaic means and ordinary images use 8-bit luma.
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

    /** A saved RAW conversion and an original FITS exposure can both have the same suffix. */
    static short[][] readGray(TransientFrameInfo info) throws IOException {
        if (TransientRawSupport.isRaw(TransientInventory.extension(info.file))) {
            return TransientRawSupport.readFrame(info.pixelFile);
        }
        if ("FITS".equals(info.format)) return TransientFits.read(info.file, info.fitsScale);
        BufferedImage image = readColor(info.file);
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
