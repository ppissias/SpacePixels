package eu.startales.spacepixels.board;

import eu.startales.spacepixels.fits.DisplayStretch;
import eu.startales.spacepixels.fits.FitsInput;
import nom.tam.fits.Fits;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * Square cut-outs of frames and their stretch, shared by the board's blinks and the command line's {@code stamps}:
 * each cut-out is shown relative to its own median and σ (from the median absolute deviation), by default from 2σ
 * below to 8σ above the median, with the frame's first row at the bottom, as FITS stores it. Levels relative to each
 * cut-out's sky keep blinks of different frames and nights comparable; the Board window lets the user change the
 * points and add an asinh curve ({@link Stretch}).
 */
public final class Cutouts {
    private Cutouts() { }

    /**
     * A {@code size}×{@code size} cut-out of a frame with pixel ({@code cx}, {@code cy}) at index {@code size/2};
     * outside the frame is NaN. Unsigned 16-bit frames give their unsigned values.
     */
    public static float[][] cut(File frame, int cx, int cy, int size) throws Exception {
        try (Fits fits = new Fits(frame)) {
            return cut(FitsInput.getImageHDU(fits).getKernel(), cx, cy, size);
        }
    }

    /**
     * As {@link #cut(File, int, int, int)}, from a frame's pixels already read (its image kernel: a 2-D array of
     * {@code short}, {@code float}, {@code int}, {@code double} or {@code byte}), so several cut-outs of one frame read
     * it once.
     */
    public static float[][] cut(Object kernel, int cx, int cy, int size) {
        int half = size / 2;
        float[][] out = new float[size][size];
        for (int y = 0; y < size; y++) {
            int fy = cy - half + y;
            for (int x = 0; x < size; x++) out[y][x] = value(kernel, cx - half + x, fy);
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

    /**
     * How a cut-out is drawn: the black and white points in σ below and above its median, and the asinh strength
     * (1 to 100, the viewers' Stretch Strength scale, {@link DisplayStretch#asinhCurve}), or 0 for a straight line.
     * Points relative to each cut-out's own sky keep a blink's cut-outs comparable at any setting.
     */
    public record Stretch(double blackSigma, double whiteSigma, int strength) {
        /** The fixed stretch: 2σ below to 8σ above the median, straight. */
        public static final Stretch FIXED = new Stretch(2, 8, 0);
    }

    /** A cut-out's sky: the median of its pixels inside the frame and their σ (from the median absolute deviation). */
    public record Levels(float median, float sigma) {
        /** The levels of a tile. */
        public static Levels of(float[][] tile) {
            float median = Cutouts.median(tile);
            float[] values = finite(tile);
            for (int i = 0; i < values.length; i++) values[i] = Math.abs(values[i] - median);
            Arrays.sort(values);
            float sigma = values.length == 0 ? 1 : Math.max(1e-3f, 1.4826f * values[values.length / 2]);
            return new Levels(median, sigma);
        }
    }

    /** A grey image of the tile with the fixed stretch, first row at the bottom; outside the frame is black. */
    public static BufferedImage render(float[][] tile) {
        return render(tile, Levels.of(tile), Stretch.FIXED);
    }

    /** A grey image of the tile with its levels and a stretch, first row at the bottom; outside the frame is black. */
    public static BufferedImage render(float[][] tile, Levels levels, Stretch stretch) {
        int size = tile.length;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        draw(image, tile, 0, levels, stretch);
        return image;
    }

    /** Draws a tile at column {@code x0} of {@code image} with the fixed stretch, first row at the bottom. */
    public static void draw(BufferedImage image, float[][] tile, int x0) {
        if (tile == null) return;
        draw(image, tile, x0, Levels.of(tile), Stretch.FIXED);
    }

    private static void draw(BufferedImage image, float[][] tile, int x0, Levels levels, Stretch stretch) {
        float median = levels.median(), sigma = levels.sigma();
        float black = (float) stretch.blackSigma(), range = (float) (stretch.blackSigma() + stretch.whiteSigma());
        int size = tile.length;
        for (int y = 0; y < size; y++) for (int x = 0; x < tile[y].length; x++) {
            float v = tile[y][x];
            int grey;
            if (Float.isNaN(v)) grey = 0;
            else if (stretch.strength() <= 0) grey = (int) Math.max(0, Math.min(255, Math.round((v - median + black * sigma) / (range * sigma) * 255)));
            else {
                double share = Math.max(0, Math.min(1, (v - median + black * sigma) / (double) (range * sigma)));
                grey = (int) Math.round(DisplayStretch.asinhCurve(share, stretch.strength()) * 255);
            }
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
