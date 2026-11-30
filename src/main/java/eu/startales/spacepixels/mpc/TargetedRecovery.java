package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import nom.tam.fits.Fits;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Looks for an object along a path predicted from its orbit, in a session where it was not detected (too few frames,
 * too faint for a blind search). Each frame's static sky (the per-pixel median over the frames, which removes the
 * stars) is subtracted, the residual is matched-filtered with a Gaussian of the star width and scaled by its noise,
 * and the frames are combined along the predicted path at every whole-pixel offset within the search radius: the
 * median of the frames' significance times the square root of their number, so one residual in one frame cannot make a
 * detection while a bright object keeps its full signal. The best value is the object's signal-to-noise. Stars (bright
 * in every frame; widened by two star widths), the excluded areas and a {@value #BORDER}-pixel border are masked, since
 * star residuals between frames of different seeing are the strongest false signals. The same search at control places on the same frames shows what noise and star
 * residuals reach. This is a second search beside the engine's faint-mover search for a reason of its own: it follows
 * one known path instead of trying every motion, so it reaches fainter on few frames.
 */
public final class TargetedRecovery {
    /** Pixels from the frame border that are not searched. */
    static final int BORDER = 25;
    /** Stateless. */
    private TargetedRecovery() { }

    /** The predicted pixel position of the object in one frame. */
    public record Prediction(int frameIndex, double x, double y) { }

    /** The search at one place: best offset from the path (pixels), its signal-to-noise, and the frames used. */
    public record Probe(double dx, double dy, double snr, int frames) { }

    /** The search on the predicted path and at the control places. */
    public record Result(Probe path, List<Probe> controls) {
        /** The highest control signal-to-noise, or NaN without controls. */
        public double controlMax() {
            return controls.stream().mapToDouble(Probe::snr).max().orElse(Double.NaN);
        }
    }

    /**
     * Searches the frames along the predictions, and along the same path moved by {@code controlOffsets} (pixels, as
     * {dx, dy} pairs, for the controls). Needs at least three frames: the median sky of fewer would keep the object.
     *
     * @param radius search radius around the predicted path, pixels
     * @param fwhm the stars' width, pixels
     */
    public static Result search(FitsFileInformation[] files, List<Prediction> predictions, double radius, double fwhm,
                                List<double[]> controlOffsets, List<int[]> excluded, BooleanSupplier cancelled) throws IOException {
        if (predictions.size() < 3) throw new IOException("A targeted search needs at least three frames on the path.");
        List<double[]> offsets = new ArrayList<>();
        offsets.add(new double[]{0, 0});
        offsets.addAll(controlOffsets);
        int margin = (int) Math.ceil(radius + 3 * fwhm) + 2;
        // One region per probe, covering the moved path with the search margin.
        int probes = offsets.size();
        int[][] region = new int[probes][];
        for (int p = 0; p < probes; p++) {
            double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (Prediction q : predictions) {
                minX = Math.min(minX, q.x() + offsets.get(p)[0]); maxX = Math.max(maxX, q.x() + offsets.get(p)[0]);
                minY = Math.min(minY, q.y() + offsets.get(p)[1]); maxY = Math.max(maxY, q.y() + offsets.get(p)[1]);
            }
            int x0 = (int) Math.floor(minX) - margin, y0 = (int) Math.floor(minY) - margin;
            region[p] = new int[]{x0, y0, (int) Math.ceil(maxX) + margin - x0 + 1, (int) Math.ceil(maxY) + margin - y0 + 1};
        }
        int n = predictions.size();
        float[][][][] cuts = new float[probes][n][][];
        for (int k = 0; k < n; k++) {
            if (cancelled.getAsBoolean()) return null;
            FitsFileInformation file = files[predictions.get(k).frameIndex()];
            short[][] pixels;
            try (Fits fits = new Fits(new File(file.getFilePath()))) {
                Object kernel = FitsInput.getImageHDU(fits).getKernel();
                if (!(kernel instanceof short[][] s)) throw new IOException(file.getFileName() + " is not a 16-bit monochrome frame");
                pixels = s;
            } catch (IOException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
            }
            for (int p = 0; p < probes; p++) cuts[p][k] = crop(pixels, region[p], excluded);
        }
        double[] kernel = gaussian(fwhm);
        Probe path = null;
        List<Probe> controls = new ArrayList<>();
        for (int p = 0; p < probes; p++) {
            float[][][] z = significance(cuts[p], kernel);
            Probe probe = stack(z, predictions, offsets.get(p), region[p], radius);
            if (p == 0) path = probe; else if (probe != null) controls.add(probe);
        }
        return new Result(path, controls);
    }

    /**
     * The frame's pixels in a region: NaN outside the frame, within {@value #BORDER} px of its border, in its zero
     * registration fill, or in an excluded area ({x, y, width, height}).
     */
    private static float[][] crop(short[][] pixels, int[] r, List<int[]> excluded) {
        float[][] out = new float[r[3]][r[2]];
        int height = pixels.length, width = pixels[0].length;
        for (int y = 0; y < r[3]; y++) for (int x = 0; x < r[2]; x++) {
            int fx = r[0] + x, fy = r[1] + y;
            float v = Float.NaN;
            boolean masked = fx < BORDER || fy < BORDER || fx >= width - BORDER || fy >= height - BORDER;
            for (int[] e : excluded) masked |= fx >= e[0] && fy >= e[1] && fx < e[0] + e[2] && fy < e[1] + e[3];
            if (!masked) {
                int value = pixels[fy][fx] + 32768;
                if (value > 0) v = value;
            }
            out[y][x] = v;
        }
        return out;
    }

    /**
     * Per frame: residual from the median sky, matched-filtered and divided by its noise (a significance map). Each
     * frame's own background level is subtracted first, so frames with a brighter sky (twilight, moonlight) do not
     * leave their level in the others' residuals.
     */
    private static float[][][] significance(float[][][] input, double[] kernel) {
        int n = input.length, h = input[0].length, w = input[0][0].length;
        float[][][] frames = new float[n][h][w];
        for (int k = 0; k < n; k++) {
            List<Float> level = new ArrayList<>();
            for (float[] row : input[k]) for (float v : row) if (!Float.isNaN(v)) level.add(v);
            float background = level.isEmpty() ? 0 : quantile(level, 0.5f);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) frames[k][y][x] = input[k][y][x] - background;
        }
        float[][] median = new float[h][w], minimum = new float[h][w];
        float[] values = new float[n];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int m = 0;
            for (float[][] f : frames) if (!Float.isNaN(f[y][x])) values[m++] = f[y][x];
            if (m == 0) { median[y][x] = Float.NaN; minimum[y][x] = Float.NaN; continue; }
            Arrays.sort(values, 0, m);
            median[y][x] = m % 2 == 1 ? values[m / 2] : (values[m / 2 - 1] + values[m / 2]) / 2;
            minimum[y][x] = values[0];
        }
        // Stars are bright in every frame; an object moving less than two star widths during a short visit is not
        // bright at one pixel in all of them, so the minimum keeps it out of the mask where the median would not.
        boolean[][] stars = stars(minimum, kernel);
        double norm = 0;
        for (double a : kernel) for (double b : kernel) norm += a * a * b * b;
        float[][][] z = new float[n][][];
        for (int k = 0; k < n; k++) {
            float[][] r = new float[h][w];
            List<Float> list = new ArrayList<>();
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                float v = frames[k][y][x] - median[y][x];
                r[y][x] = v;
                if (!Float.isNaN(v)) list.add(v);
            }
            if (list.isEmpty()) { z[k] = r; continue; }
            float centre = quantile(list, 0.5f);
            List<Float> deviations = new ArrayList<>();
            for (float v : list) deviations.add(Math.abs(v - centre));
            float sigma = Math.max(1e-3f, 1.4826f * quantile(deviations, 0.5f));
            float[][] smooth = convolve(r, kernel, centre);
            float scale = (float) (1 / (sigma * Math.sqrt(norm)));
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                smooth[y][x] = stars[y][x] || Float.isNaN(r[y][x]) ? Float.NaN : smooth[y][x] * scale;
            }
            z[k] = smooth;
        }
        return z;
    }

    /**
     * The stars of the static sky: compact sources of the per-pixel minimum over the frames (after a local background
     * about ten star widths across is subtracted, so the diffuse halo of a bright star is not taken for a star) more
     * than 5 noise units above the background, widened by two star widths.
     */
    private static boolean[][] stars(float[][] minimum, double[] kernel) {
        int h = minimum.length, w = minimum[0].length;
        float[][] median = boxSubtracted(minimum, (int) Math.ceil(1.57 * (kernel.length / 2)) * 5);
        List<Float> list = new ArrayList<>();
        for (float[] row : median) for (float v : row) if (!Float.isNaN(v)) list.add(v);
        boolean[][] mask = new boolean[h][w];
        if (list.isEmpty()) return mask;
        float centre = quantile(list, 0.5f);
        List<Float> deviations = new ArrayList<>();
        for (float v : list) deviations.add(Math.abs(v - centre));
        float sigma = Math.max(1e-3f, 1.4826f * quantile(deviations, 0.5f));
        float[][] smooth = convolve(median, kernel, centre);
        double norm = 0;
        for (double a : kernel) for (double b : kernel) norm += a * a * b * b;
        float threshold = (float) (5 * sigma * Math.sqrt(norm));
        int grow = (int) Math.ceil(1.57 * (kernel.length / 2)); // the kernel reaches 3 sigma = 1.27 FWHM: 1.57 of it is 2 FWHM
        boolean[][] core = new boolean[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) core[y][x] = smooth[y][x] > threshold;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (!core[y][x]) continue;
            for (int dy = -grow; dy <= grow; dy++) for (int dx = -grow; dx <= grow; dx++) {
                int yy = y + dy, xx = x + dx;
                if (yy >= 0 && yy < h && xx >= 0 && xx < w) mask[yy][xx] = true;
            }
        }
        return mask;
    }

    /** {@code map} minus its mean over a box of half-width {@code half} (NaN pixels ignored). */
    private static float[][] boxSubtracted(float[][] map, int half) {
        int h = map.length, w = map[0].length;
        double[][] sum = new double[h + 1][w + 1];
        int[][] count = new int[h + 1][w + 1];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean valid = !Float.isNaN(map[y][x]);
            sum[y + 1][x + 1] = sum[y][x + 1] + sum[y + 1][x] - sum[y][x] + (valid ? map[y][x] : 0);
            count[y + 1][x + 1] = count[y][x + 1] + count[y + 1][x] - count[y][x] + (valid ? 1 : 0);
        }
        float[][] out = new float[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int y0 = Math.max(0, y - half), y1 = Math.min(h, y + half + 1), x0 = Math.max(0, x - half), x1 = Math.min(w, x + half + 1);
            int n = count[y1][x1] - count[y0][x1] - count[y1][x0] + count[y0][x0];
            double s = sum[y1][x1] - sum[y0][x1] - sum[y1][x0] + sum[y0][x0];
            out[y][x] = n == 0 || Float.isNaN(map[y][x]) ? Float.NaN : (float) (map[y][x] - s / n);
        }
        return out;
    }

    /** Separable convolution of {@code r - centre}; NaN pixels count as zero. */
    private static float[][] convolve(float[][] r, double[] kernel, float centre) {
        int h = r.length, w = r[0].length, half = kernel.length / 2;
        float[][] rows = new float[h][w], out = new float[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double s = 0;
            for (int i = -half; i <= half; i++) {
                int xx = x + i;
                if (xx < 0 || xx >= w || Float.isNaN(r[y][xx])) continue;
                s += kernel[i + half] * (r[y][xx] - centre);
            }
            rows[y][x] = (float) s;
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double s = 0;
            for (int i = -half; i <= half; i++) {
                int yy = y + i;
                if (yy < 0 || yy >= h) continue;
                s += kernel[i + half] * rows[yy][x];
            }
            out[y][x] = (float) s;
        }
        return out;
    }

    /**
     * The best combined significance (median over the frames times the root of their number) along the path moved by
     * {@code shift}, over offsets within the radius.
     */
    private static Probe stack(float[][][] z, List<Prediction> predictions, double[] shift, int[] region, double radius) {
        int r = (int) Math.ceil(radius);
        Probe best = null;
        for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
            if (dx * dx + dy * dy > radius * radius) continue;
            float[] values = new float[predictions.size()];
            int used = 0;
            for (int k = 0; k < predictions.size(); k++) {
                double x = predictions.get(k).x() + shift[0] + dx - region[0], y = predictions.get(k).y() + shift[1] + dy - region[1];
                float v = sample(z[k], x, y);
                if (!Float.isNaN(v)) values[used++] = v;
            }
            if (used < 3) continue;
            Arrays.sort(values, 0, used);
            double median = used % 2 == 1 ? values[used / 2] : (values[used / 2 - 1] + values[used / 2]) / 2.0;
            double snr = median * Math.sqrt(used);
            if (best == null || snr > best.snr()) best = new Probe(dx, dy, snr, used);
        }
        return best;
    }

    private static float sample(float[][] map, double x, double y) {
        int ix = (int) Math.round(x), iy = (int) Math.round(y);
        if (iy < 0 || iy >= map.length || ix < 0 || ix >= map[0].length) return Float.NaN;
        return map[iy][ix];
    }

    /** A normalised 1-D Gaussian of the given FWHM, three widths wide on each side. */
    private static double[] gaussian(double fwhm) {
        double sigma = Math.max(0.5, fwhm / 2.3548);
        int half = (int) Math.ceil(3 * sigma);
        double[] k = new double[2 * half + 1];
        double sum = 0;
        for (int i = -half; i <= half; i++) { k[i + half] = Math.exp(-0.5 * i * i / (sigma * sigma)); sum += k[i + half]; }
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        return k;
    }

    private static float quantile(List<Float> values, float q) {
        float[] a = new float[values.size()];
        for (int i = 0; i < a.length; i++) a[i] = values.get(i);
        Arrays.sort(a);
        return a[Math.min(a.length - 1, (int) (q * a.length))];
    }
}
