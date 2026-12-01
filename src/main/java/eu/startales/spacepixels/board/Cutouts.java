package eu.startales.spacepixels.board;

import eu.startales.spacepixels.fits.FitsInput;
import nom.tam.fits.Fits;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * Square cut-outs of frames and their one fixed stretch, shared by the board's blinks and the command line's
 * {@code stamps}: each cut-out is shown from 2σ below to 8σ above its own median (σ from the median absolute
 * deviation), with the frame's first row at the bottom, as FITS stores it. A fixed stretch per cut-out keeps blinks
 * of different frames and nights comparable without settings.
 */
public final class Cutouts {
    private Cutouts() { }

    /**
     * A {@code size}×{@code size} cut-out of a frame with pixel ({@code cx}, {@code cy}) at index {@code size/2};
     * outside the frame is NaN. Unsigned 16-bit frames give their unsigned values.
     */
    public static float[][] cut(File frame, int cx, int cy, int size) throws Exception {
        int half = size / 2;
        float[][] out = new float[size][size];
        for (float[] row : out) Arrays.fill(row, Float.NaN);
        try (Fits fits = new Fits(frame)) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            for (int y = 0; y < size; y++) {
                int fy = cy - half + y;
                for (int x = 0; x < size; x++) {
                    int fx = cx - half + x;
                    out[y][x] = value(kernel, fx, fy);
                }
            }
        }
        return out;
    }

    private static float value(Object kernel, int x, int y) {
        if (y < 0 || x < 0) return Float.NaN;
        if (kernel instanceof short[][] p) return y < p.length && x < p[y].length ? p[y][x] + 32768 : Float.NaN;
        if (kernel instanceof float[][] p) return y < p.length && x < p[y].length ? p[y][x] : Float.NaN;
        if (kernel instanceof int[][] p) return y < p.length && x < p[y].length ? p[y][x] : Float.NaN;
        if (kernel instanceof double[][] p) return y < p.length && x < p[y].length ? (float) p[y][x] : Float.NaN;
        if (kernel instanceof byte[][] p) return y < p.length && x < p[y].length ? p[y][x] & 0xff : Float.NaN;
        return Float.NaN;
    }

    /**
     * The mean of {@code size}×{@code size} cut-outs of several frames, each centred on its own pixel and with its own
     * median subtracted: an object moving along those centres adds up while the stars smear out.
     */
    public static float[][] stack(List<File> frames, List<int[]> centres, int size) throws Exception {
        float[][] sum = new float[size][size];
        int[][] count = new int[size][size];
        for (int k = 0; k < frames.size(); k++) {
            float[][] cut = cut(frames.get(k), centres.get(k)[0], centres.get(k)[1], size);
            float median = median(cut);
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                if (Float.isNaN(cut[y][x])) continue;
                sum[y][x] += cut[y][x] - median;
                count[y][x]++;
            }
        }
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) sum[y][x] = count[y][x] == 0 ? Float.NaN : sum[y][x] / count[y][x];
        return sum;
    }

    /** The median of a tile's values that are inside the frame (0 when none is). */
    public static float median(float[][] tile) {
        float[] values = finite(tile);
        if (values.length == 0) return 0;
        Arrays.sort(values);
        return values[values.length / 2];
    }

    /** A grey image of the tile with the fixed stretch, first row at the bottom; outside the frame is black. */
    public static BufferedImage render(float[][] tile) {
        int size = tile.length;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        draw(image, tile, 0);
        return image;
    }

    /** Draws a tile at column {@code x0} of {@code image} with the fixed stretch, first row at the bottom. */
    public static void draw(BufferedImage image, float[][] tile, int x0) {
        if (tile == null) return;
        float median = median(tile);
        float[] values = finite(tile);
        for (int i = 0; i < values.length; i++) values[i] = Math.abs(values[i] - median);
        Arrays.sort(values);
        float sigma = values.length == 0 ? 1 : Math.max(1e-3f, 1.4826f * values[values.length / 2]);
        int size = tile.length;
        for (int y = 0; y < size; y++) for (int x = 0; x < tile[y].length; x++) {
            float v = tile[y][x];
            int grey = Float.isNaN(v) ? 0 : (int) Math.max(0, Math.min(255, Math.round((v - median + 2 * sigma) / (10 * sigma) * 255)));
            image.getRaster().setSample(x0 + x, size - 1 - y, 0, grey);
        }
    }

    private static float[] finite(float[][] tile) {
        int n = 0;
        for (float[] row : tile) for (float v : row) if (!Float.isNaN(v)) n++;
        float[] out = new float[n];
        int i = 0;
        for (float[] row : tile) for (float v : row) if (!Float.isNaN(v)) out[i++] = v;
        return out;
    }
}
