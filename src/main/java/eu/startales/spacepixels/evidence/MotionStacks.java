/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.evidence;

import eu.startales.spacepixels.board.Cutouts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The evidence that a moving object is real, built from one night's frames and the object's path through them (its
 * position in each frame), in the frames' own pixel values, without filtering:
 * <ul>
 * <li>{@link #trio}: the frames stacked on the stars (an ordinary stack, where a mover smears out or disappears), along
 * the motion (each frame shifted to follow the object, which becomes a point while the stars trail), and along the
 * motion with the night's static sky subtracted (only the object is left);</li>
 * <li>{@link #steps}: overlapping sub-stacks along the motion, stars subtracted where the static sky can be, in one
 * fixed window of sky, so an object too faint for single frames is seen to move.</li>
 * </ul>
 * Each frame is shifted by whole pixels. Each stack leaves out every pixel's highest and lowest value (from five frames
 * on), so cosmic-ray hits do not show. The static sky is each pixel's median over the frames; it removes the object too
 * when the object moves less than {@value #CLEAN_MIN_PATH_FWHM} star widths over the frames, and is then not used. In
 * the subtracted views, the cores of bright stars (where they do not subtract cleanly as the seeing changes) are shown
 * as background. Tiles are indexed [row][column] with row 0 the frame's first row (the bottom, as FITS stores it), like
 * {@link Cutouts}.
 */
public final class MotionStacks {
    /** Side of the stacks of {@link #trio}, in pixels: 27″ at DECam's 0.263″. */
    public static final int TILE = 101;
    /** Pixels at each frame edge treated as outside the frame: edge rows and columns are often bad. */
    public static final int EDGE = 20;
    /** Fewest star widths the object must move over the frames for the static sky (their median) to leave it alone. */
    public static final double CLEAN_MIN_PATH_FWHM = 4;
    /** Largest path, in pixels, that {@link #steps} shows in one window. */
    public static final int MAX_STEP_SPAN = 800;
    /** Most steps of {@link #steps}. */
    public static final int MAX_STEPS = 10;
    static final int MIN_WINDOW = 161, WINDOW_MARGIN = 120;
    /** A static-sky pixel this many σ above its median is a bright star's core. */
    static final double BRIGHT_SIGMA = 25;
    /** Pixels a bright core is grown by. */
    static final int BRIGHT_GROW = 3;

    private MotionStacks() { }

    /** The frames of one night, read for stacking. */
    public interface FrameSource {
        /**
         * Square cut-outs of {@code size} pixels of frame {@code frame} (0-based, in path order), one centred on each of
         * {@code centres} ({x, y} frame pixels, at index {@code size/2}); outside the frame and within {@value #EDGE}
         * pixels of its edge is NaN ({@link #maskEdge}).
         */
        List<float[][]> cuts(int frame, List<int[]> centres, int size) throws Exception;
    }

    /** The object's position in one frame, in the frame's pixels, and the frame's mid-exposure time. */
    public record Point(double x, double y, long millis) { }

    /**
     * The three stacks of one night, each {@value #TILE} pixels square and centred on the object's position in the
     * middle frame ({@code clean} null when not made, {@code cleanOmitted} saying why), and the signal-to-noise ratio of
     * the object in the stack along the motion (null when it could not be measured).
     */
    public record Trio(int frames, float[][] sky, float[][] motion, float[][] clean, String cleanOmitted, Double snr) { }

    /**
     * One step of {@link #steps}: the stack of {@code count} frames from {@code first} (0-based), and the object's mean
     * position in the window's pixels and the frames' mean time.
     */
    public record Step(float[][] image, double x, double y, int first, int count, long millis) { }

    /**
     * The steps of a night, in a window of {@code window} pixels centred on frame pixel ({@code centreX},
     * {@code centreY}), with display levels shared by all steps, and whether the static sky was subtracted
     * ({@code starsRemoved}; when not, {@code omitted} says why); {@code steps} empty and {@code omitted} saying why
     * when they cannot be made.
     */
    public record Steps(int window, int centreX, int centreY, List<Step> steps, Cutouts.Levels levels, boolean starsRemoved,
                        String omitted) {
        static Steps none(String why) { return new Steps(0, 0, 0, List.of(), null, false, why); }
    }

    /**
     * The stacks on the stars, along the motion and with the static sky subtracted, of the frames of {@code path} (one
     * point per frame of {@code source}, in the same order); {@code starWidth} is the frames' FWHM in pixels.
     */
    public static Trio trio(FrameSource source, List<Point> path, double starWidth) throws Exception {
        int n = path.size();
        if (n == 0) throw new IllegalArgumentException("No frames on the path.");
        int mid = n / 2;
        List<int[]> centres = new ArrayList<>();
        for (Point p : path) centres.add(new int[]{(int) Math.round(p.x()), (int) Math.round(p.y())});
        // cuts[j][k]: frame j around the object's place in frame k, less frame j's sky level there.
        float[][][][] cuts = new float[n][][][];
        for (int j = 0; j < n; j++) {
            List<float[][]> c = source.cuts(j, centres, TILE);
            float sky = Cutouts.median(c.get(j));
            cuts[j] = new float[n][][];
            for (int k = 0; k < n; k++) cuts[j][k] = subtract(c.get(k), sky);
        }
        List<float[][]> along = new ArrayList<>(), still = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            along.add(cuts[k][k]);
            still.add(cuts[k][mid]);
        }
        float[][] motion = stack(along);
        float[][] sky = stack(still);
        String omitted = cleanOmitted(path, starWidth);
        float[][] clean = null;
        if (omitted == null) {
            List<float[][]> subtracted = new ArrayList<>();
            float[][][] column = new float[n][][];
            for (int k = 0; k < n; k++) {
                for (int j = 0; j < n; j++) column[j] = cuts[j][k];
                float[][] template = median(column);
                subtracted.add(subtractStatic(cuts[k][k], template, brightCores(template)));
            }
            clean = stack(subtracted);
        }
        return new Trio(n, sky, motion, clean, omitted, snr(motion, starWidth));
    }

    /**
     * Why the static sky cannot be subtracted for this path (null when it can): too few frames, or too little motion
     * for the median of the frames to leave the object out.
     */
    static String cleanOmitted(List<Point> path, double starWidth) {
        if (path.size() < 3) return "fewer than 3 frames: their median would keep the object";
        double length = Math.hypot(path.getLast().x() - path.getFirst().x(), path.getLast().y() - path.getFirst().y());
        if (length < CLEAN_MIN_PATH_FWHM * starWidth) {
            return String.format(java.util.Locale.ROOT, "it moves %.1f star widths over these frames, less than %.0f: "
                    + "their median would remove it", length / starWidth, CLEAN_MIN_PATH_FWHM);
        }
        return null;
    }

    /**
     * Overlapping stacks along the motion of the frames with the static sky subtracted, shown in one fixed window around
     * the path: about a third of the frames in each, up to {@value #MAX_STEPS} steps; single frames when there are six
     * or fewer. When the static sky cannot be subtracted ({@link #cleanOmitted}), the frames are stacked as they are.
     */
    public static Steps steps(FrameSource source, List<Point> path, double starWidth) throws Exception {
        int n = path.size();
        if (n == 0) return Steps.none("no frames on the path");
        if (n == 1) return Steps.none("only one frame");
        String omitted = cleanOmitted(path, starWidth);
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Point p : path) {
            minX = Math.min(minX, p.x()); maxX = Math.max(maxX, p.x());
            minY = Math.min(minY, p.y()); maxY = Math.max(maxY, p.y());
        }
        int span = (int) Math.ceil(Math.max(maxX - minX, maxY - minY));
        if (span > MAX_STEP_SPAN) {
            return Steps.none("it moves " + span + " pixels over these frames, more than one window of " + MAX_STEP_SPAN + " shows");
        }
        int cx = (int) Math.round((minX + maxX) / 2), cy = (int) Math.round((minY + maxY) / 2);
        int window = Math.max(MIN_WINDOW, span + WINDOW_MARGIN) | 1;
        int per = n > 6 ? Math.round(n / 3f) : 1;
        int step = n > 6 ? Math.max(1, (n - per) / (MAX_STEPS - 1)) : 1;
        int count = Math.min(MAX_STEPS, (n - per) / step + 1);
        double[][] means = new double[count][3];
        int shift = 0;
        for (int g = 0; g < count; g++) {
            for (int k = g * step; k < g * step + per; k++) {
                means[g][0] += path.get(k).x() / per;
                means[g][1] += path.get(k).y() / per;
                means[g][2] += path.get(k).millis() / (double) per;
            }
            for (int k = g * step; k < g * step + per; k++) {
                shift = Math.max(shift, (int) Math.ceil(Math.max(Math.abs(path.get(k).x() - means[g][0]), Math.abs(path.get(k).y() - means[g][1]))) + 1);
            }
        }
        // Each frame is cut once, large enough for every shift a step gives it.
        int size = (window + 2 * shift) | 1;
        float[][][] tiles = new float[n][][];
        for (int k = 0; k < n; k++) {
            float[][] t = source.cuts(k, List.of(new int[]{cx, cy}), size).getFirst();
            tiles[k] = subtract(t, Cutouts.median(t));
        }
        if (omitted == null) {
            float[][] template = median(tiles);
            boolean[][] bright = brightCores(template);
            for (int k = 0; k < n; k++) tiles[k] = subtractStatic(tiles[k], template, bright);
        }
        int half = size / 2, origin = window / 2;
        List<Step> steps = new ArrayList<>();
        for (int g = 0; g < count; g++) {
            int first = g * step;
            double gx = means[g][0], gy = means[g][1], gt = means[g][2];
            List<float[][]> members = new ArrayList<>();
            for (int k = first; k < first + per; k++) {
                // Frame k shifted so the object lands where it is, on average, in this step.
                int dx = (int) Math.round(path.get(k).x() - gx), dy = (int) Math.round(path.get(k).y() - gy);
                float[][] shifted = new float[window][window];
                for (int y = 0; y < window; y++) {
                    int ty = cy - origin + y + dy - (cy - half);
                    for (int x = 0; x < window; x++) {
                        int tx = cx - origin + x + dx - (cx - half);
                        shifted[y][x] = ty < 0 || ty >= size || tx < 0 || tx >= size ? Float.NaN : tiles[k][ty][tx];
                    }
                }
                members.add(shifted);
            }
            steps.add(new Step(stack(members), gx - cx + origin, gy - cy + origin, first, per, Math.round(gt)));
        }
        return new Steps(window, cx, cy, steps, Cutouts.Levels.of(steps.getFirst().image()), omitted == null, omitted);
    }

    /**
     * The mean of tiles of one size, leaving out each pixel's highest and lowest value when five or more frames cover
     * it; NaN where no frame does.
     */
    static float[][] stack(List<float[][]> tiles) {
        int h = tiles.getFirst().length, w = tiles.getFirst()[0].length;
        float[][] out = new float[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double sum = 0;
                float hi = -Float.MAX_VALUE, lo = Float.MAX_VALUE;
                int count = 0;
                for (float[][] t : tiles) {
                    float v = t[y][x];
                    if (Float.isNaN(v)) continue;
                    sum += v;
                    hi = Math.max(hi, v);
                    lo = Math.min(lo, v);
                    count++;
                }
                out[y][x] = count == 0 ? Float.NaN : count >= 5 ? (float) ((sum - hi - lo) / (count - 2)) : (float) (sum / count);
            }
        }
        return out;
    }

    /** Each pixel's median over the tiles (NaN where none covers it). */
    static float[][] median(float[][][] tiles) {
        int h = tiles[0].length, w = tiles[0][0].length;
        float[][] out = new float[h][w];
        float[] column = new float[tiles.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int m = 0;
                for (float[][] t : tiles) {
                    float v = t[y][x];
                    if (!Float.isNaN(v)) column[m++] = v;
                }
                if (m == 0) { out[y][x] = Float.NaN; continue; }
                Arrays.sort(column, 0, m);
                out[y][x] = m % 2 == 1 ? column[m / 2] : (column[m / 2 - 1] + column[m / 2]) / 2;
            }
        }
        return out;
    }

    /** The cores of bright stars in a static sky, grown by {@value #BRIGHT_GROW} pixels. */
    static boolean[][] brightCores(float[][] template) {
        Cutouts.Levels levels = Cutouts.Levels.of(template);
        double limit = levels.median() + BRIGHT_SIGMA * levels.sigma();
        int h = template.length, w = template[0].length;
        boolean[][] bright = new boolean[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!(template[y][x] > limit)) continue;
                for (int yy = Math.max(0, y - BRIGHT_GROW); yy <= Math.min(h - 1, y + BRIGHT_GROW); yy++) {
                    for (int xx = Math.max(0, x - BRIGHT_GROW); xx <= Math.min(w - 1, x + BRIGHT_GROW); xx++) bright[yy][xx] = true;
                }
            }
        }
        return bright;
    }

    /** A tile less the static sky, with bright cores shown as background (0). */
    static float[][] subtractStatic(float[][] tile, float[][] template, boolean[][] bright) {
        int h = tile.length, w = tile[0].length;
        float[][] out = new float[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float v = tile[y][x];
                out[y][x] = Float.isNaN(v) ? Float.NaN : bright[y][x] ? 0 : v - template[y][x];
            }
        }
        return out;
    }

    private static float[][] subtract(float[][] tile, float level) {
        float[][] out = new float[tile.length][];
        for (int y = 0; y < tile.length; y++) {
            out[y] = new float[tile[y].length];
            for (int x = 0; x < tile[y].length; x++) out[y][x] = tile[y][x] - level;
        }
        return out;
    }

    /**
     * The signal-to-noise ratio of the source at the centre of a stack: the sum within one star width of the centre,
     * above the median of the ring from two to three star widths, over the ring's σ (from the median absolute deviation)
     * times the square root of the summed pixels. Null when the ring has no spread.
     */
    static Double snr(float[][] stack, double starWidth) {
        double r = Math.max(1.5, starWidth);
        int c = stack.length / 2;
        List<Float> ring = new ArrayList<>();
        double sum = 0;
        int pixels = 0;
        for (int y = 0; y < stack.length; y++) {
            for (int x = 0; x < stack[y].length; x++) {
                float v = stack[y][x];
                if (Float.isNaN(v)) continue;
                double d = Math.hypot(x - c, y - c);
                if (d <= r) { sum += v; pixels++; }
                else if (d >= 2 * r && d <= 3 * r) ring.add(v);
            }
        }
        if (pixels == 0 || ring.size() < 8) return null;
        float[] values = new float[ring.size()];
        for (int i = 0; i < values.length; i++) values[i] = ring.get(i);
        Arrays.sort(values);
        float median = values[values.length / 2];
        for (int i = 0; i < values.length; i++) values[i] = Math.abs(values[i] - median);
        Arrays.sort(values);
        double sigma = 1.4826 * values[values.length / 2];
        if (!(sigma > 0)) return null;
        return (sum - pixels * median) / (sigma * Math.sqrt(pixels));
    }

    /** Sets a cut-out's pixels outside the frame, or within {@value #EDGE} pixels of its edge, to NaN. */
    public static void maskEdge(float[][] tile, int cx, int cy, int frameWidth, int frameHeight) {
        int half = tile.length / 2;
        for (int y = 0; y < tile.length; y++) {
            int fy = cy - half + y;
            for (int x = 0; x < tile[y].length; x++) {
                int fx = cx - half + x;
                if (fx < EDGE || fy < EDGE || fx >= frameWidth - EDGE || fy >= frameHeight - EDGE) tile[y][x] = Float.NaN;
            }
        }
    }
}
