package eu.startales.spacepixels.evidence;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Frames made in memory for the evidence tests: a flat sky of 100 with noise of σ 1, a bright star, and a faint source
 * that moves along a straight path, one position per frame.
 */
public final class SyntheticFrames implements MotionStacks.FrameSource {
    /** Frame size, pixels. */
    public static final int SIZE = 400;
    /** The bright star's place and peak. */
    public static final int STAR_X = 230, STAR_Y = 180;
    static final double STAR_PEAK = 200, SOURCE_SIGMA = 1.5;

    private final List<float[][]> frames = new ArrayList<>();
    private final List<MotionStacks.Point> path = new ArrayList<>();

    /** {@code n} frames, the source moving by (dx, dy) pixels a frame from (x0, y0) with peak {@code peak}. */
    public SyntheticFrames(int n, double x0, double y0, double dx, double dy, double peak) {
        Random random = new Random(42);
        for (int k = 0; k < n; k++) {
            float[][] f = new float[SIZE][SIZE];
            double x = x0 + k * dx, y = y0 + k * dy;
            for (int row = 0; row < SIZE; row++) {
                for (int col = 0; col < SIZE; col++) {
                    double v = 100 + random.nextGaussian();
                    v += STAR_PEAK * gauss(col - STAR_X, row - STAR_Y);
                    v += peak * gauss(col - x, row - y);
                    f[row][col] = (float) v;
                }
            }
            frames.add(f);
            path.add(new MotionStacks.Point(x, y, 1_000_000L * k));
        }
    }

    private static double gauss(double dx, double dy) {
        return Math.exp(-(dx * dx + dy * dy) / (2 * SOURCE_SIGMA * SOURCE_SIGMA));
    }

    /** The source's place in each frame. */
    public List<MotionStacks.Point> path() {
        return path;
    }

    @Override
    public List<float[][]> cuts(int frame, List<int[]> centres, int size) {
        float[][] f = frames.get(frame);
        List<float[][]> out = new ArrayList<>();
        int half = size / 2;
        for (int[] c : centres) {
            float[][] tile = new float[size][size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int fx = c[0] - half + x, fy = c[1] - half + y;
                    tile[y][x] = fx < 0 || fy < 0 || fx >= SIZE || fy >= SIZE ? Float.NaN : f[fy][fx];
                }
            }
            MotionStacks.maskEdge(tile, c[0], c[1], SIZE, SIZE);
            out.add(tile);
        }
        return out;
    }
}
