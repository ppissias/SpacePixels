package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.fits.DisplayImageRenderer;
import eu.startales.spacepixels.fits.FitsInput;
import io.github.ppissias.jtransient.core.DataArea;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Pictures of the faint-mover search's speed limits on a real frame of the session: how far the fastest searched
 * motion moves in the first frames and over the whole session, and how far the slowest moves over the session. The
 * frame-by-frame and slowest paths run through empty sky between stars, in a crop with stars to compare them with;
 * the whole-session path may cross stars. The direction is free: an unknown mover's direction is not known.
 */
public final class FaintMoverMotionPictures {
    /** Frames the frame-by-frame picture shows. */
    public static final int FRAMES_SHOWN = 5;
    /** The largest enlargement, in picture pixels per frame pixel. */
    static final double MAX_ZOOM = 8;
    /** The share of the picture's width the path takes. */
    static final double PATH_SHARE = 0.6;
    /** Stars a crop should hold, to compare the motion with. */
    static final int MIN_STARS = 2;
    /** Background cells, in frame pixels. */
    private static final int CELL = 64;
    /** Cells of the star count, in frame pixels. */
    private static final int COUNT_CELL = 8;
    /** Crop centres tried for each crop size, nearest the frame's centre first. */
    private static final int CENTRES_TRIED = 400;
    /** Directions tried at each crop centre, over half a turn (a path centred in the crop covers the same sky reversed). */
    private static final int DIRECTIONS = 12;

    private FaintMoverMotionPictures() { }

    /**
     * A frame with its stars: the pixels a star's light lifts above the sky noise ({@code covered}) and the count of
     * clearly visible stars per {@value #COUNT_CELL}-pixel cell (summed, so any rectangle's count is quick).
     */
    public static final class Sky {
        final int width, height;
        private final Object kernel;
        final double noise;
        final BitSet covered;
        final int countWidth, countHeight;
        final int[] starCounts;
        final int stars;

        private Sky(Object kernel, int width, int height, double noise, BitSet covered, int[] starCounts, int countWidth,
                    int countHeight, int stars) {
            this.kernel = kernel;
            this.width = width;
            this.height = height;
            this.noise = noise;
            this.covered = covered;
            this.starCounts = starCounts;
            this.countWidth = countWidth;
            this.countHeight = countHeight;
            this.stars = stars;
        }

        /** The frame's width in pixels. */
        public int width() {
            return width;
        }

        /** The frame's height in pixels. */
        public int height() {
            return height;
        }

        /** The pixel in ADU, NaN outside the frame and in registration fill. */
        float value(int x, int y) {
            if (x < 0 || y < 0 || x >= width || y >= height) return Float.NaN;
            if (kernel instanceof short[][] p) {
                short v = p[y][x];
                return v <= DataArea.FILL_THRESHOLD ? Float.NaN : v + 32768;
            }
            if (kernel instanceof float[][] p) return p[y][x];
            if (kernel instanceof int[][] p) return p[y][x];
            if (kernel instanceof double[][] p) return (float) p[y][x];
            if (kernel instanceof byte[][] p) return p[y][x] & 0xff;
            return Float.NaN;
        }

        /** Whether a star covers the pixel; outside the frame counts as covered. */
        boolean covered(int x, int y) {
            return x < 0 || y < 0 || x >= width || y >= height || covered.get(y * width + x);
        }

        /** The stars whose peak lies in the rectangle, to within {@value #COUNT_CELL} pixels. */
        int starsIn(double x0, double y0, double x1, double y1) {
            int a = clamp((int) Math.floor(x0 / COUNT_CELL), 0, countWidth), b = clamp((int) Math.floor(y0 / COUNT_CELL), 0, countHeight);
            int c = clamp((int) Math.ceil(x1 / COUNT_CELL), 0, countWidth), d = clamp((int) Math.ceil(y1 / COUNT_CELL), 0, countHeight);
            int w = countWidth + 1;
            return starCounts[d * w + c] - starCounts[b * w + c] - starCounts[d * w + a] + starCounts[b * w + a];
        }
    }

    /** Reads a frame and finds its stars. */
    public static Sky read(File frame) throws IOException {
        try (Fits fits = new Fits(frame)) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            Object kernel = hdu == null ? null : hdu.getKernel();
            if (!(kernel instanceof Object[] rows) || rows.length == 0 || !(rows[0] != null && rows[0].getClass().isArray())) {
                throw new IOException("Not a monochrome image: " + frame.getName());
            }
            return of(kernel);
        } catch (nom.tam.fits.FitsException failure) {
            throw new IOException("Cannot read " + frame.getName() + ": " + failure.getMessage(), failure);
        }
    }

    /**
     * Finds the stars of a frame's pixels: the sky is the median of each {@value #CELL}-pixel cell, the noise the
     * median absolute deviation from it over the frame. A pixel is covered when the mean of its 3×3 neighbourhood lies
     * 4 noises of that mean above the sky, or a neighbour has no data; a star is counted where that mean peaks at 40
     * or more in its 5×5 neighbourhood, clearly visible in a picture. Three rows are held at a time, so a large frame needs no copy.
     */
    static Sky of(Object kernel) {
        int height = ((Object[]) kernel).length;
        int width = java.lang.reflect.Array.getLength(((Object[]) kernel)[0]);
        Sky raw = new Sky(kernel, width, height, 0, new BitSet(), new int[1], 0, 0, 0);
        int cellsX = (width + CELL - 1) / CELL, cellsY = (height + CELL - 1) / CELL;
        float[] background = new float[cellsX * cellsY];
        float[] samples = new float[(CELL / 4) * (CELL / 4)];
        float[] deviations = new float[Math.max(1, cellsX * cellsY * 32)];
        int deviationCount = 0;
        for (int cy = 0; cy < cellsY; cy++) {
            for (int cx = 0; cx < cellsX; cx++) {
                int n = 0;
                for (int y = cy * CELL + 2; y < Math.min(height, (cy + 1) * CELL); y += 4) {
                    for (int x = cx * CELL + 2; x < Math.min(width, (cx + 1) * CELL); x += 4) {
                        float v = raw.value(x, y);
                        if (Float.isFinite(v)) samples[n++] = v;
                    }
                }
                float median = n >= samples.length / 4 ? median(samples, n) : Float.NaN;
                background[cy * cellsX + cx] = median;
                if (Float.isFinite(median)) {
                    for (int i = 0; i < n && deviationCount < deviations.length; i += Math.max(1, n / 32)) {
                        deviations[deviationCount++] = Math.abs(samples[i] - median);
                    }
                }
            }
        }
        double noise = deviationCount == 0 ? 1 : Math.max(1e-6, 1.4826 * median(deviations, deviationCount));
        double meanNoise = noise / 3;
        double coverLevel = 4 * meanNoise, starLevel = 40 * meanNoise;

        BitSet covered = new BitSet(width * height);
        float[][] residual = new float[3][width];
        float[][] smoothed = new float[5][width];
        int countWidth = (width + COUNT_CELL - 1) / COUNT_CELL, countHeight = (height + COUNT_CELL - 1) / COUNT_CELL;
        int[] counts = new int[(countWidth + 1) * (countHeight + 1)];
        int stars = 0;
        for (int y = -1; y < height + 2; y++) {
            // Residual row y + 1, smoothed row y, peaks of row y - 2.
            if (y + 1 < height && y + 1 >= 0) {
                float[] row = residual[Math.floorMod(y + 1, 3)];
                for (int x = 0; x < width; x++) {
                    float v = raw.value(x, y + 1);
                    float sky = background[((y + 1) / CELL) * cellsX + x / CELL];
                    row[x] = v - sky;
                }
            }
            if (y >= 0 && y < height) {
                float[] out = smoothed[Math.floorMod(y, 5)];
                for (int x = 0; x < width; x++) {
                    double sum = 0;
                    boolean missing = false;
                    for (int dy = -1; dy <= 1 && !missing; dy++) {
                        int yy = y + dy;
                        if (yy < 0 || yy >= height) continue;
                        float[] row = residual[Math.floorMod(yy, 3)];
                        for (int dx = -1; dx <= 1; dx++) {
                            int xx = x + dx;
                            if (xx < 0 || xx >= width) continue;
                            if (!Float.isFinite(row[xx])) {
                                missing = true;
                                break;
                            }
                            sum += row[xx];
                        }
                    }
                    float mean = missing ? Float.NaN : (float) (sum / 9);
                    out[x] = mean;
                    if (missing || mean > coverLevel) covered.set(y * width + x);
                }
            }
            int py = y - 2;
            if (py >= 0 && py < height) {
                float[] centre = smoothed[Math.floorMod(py, 5)];
                for (int x = 0; x < width; x++) {
                    float v = centre[x];
                    if (!(v >= starLevel)) continue;
                    boolean peak = true;
                    for (int dy = -2; dy <= 2 && peak; dy++) {
                        int yy = py + dy;
                        if (yy < 0 || yy >= height) continue;
                        float[] row = smoothed[Math.floorMod(yy, 5)];
                        for (int dx = -2; dx <= 2; dx++) {
                            int xx = x + dx;
                            if ((dx != 0 || dy != 0) && xx >= 0 && xx < width
                                    && (row[xx] > v || (row[xx] == v && (dy < 0 || (dy == 0 && dx < 0))))) {
                                peak = false;
                                break;
                            }
                        }
                    }
                    if (peak) {
                        counts[(py / COUNT_CELL + 1) * (countWidth + 1) + x / COUNT_CELL + 1]++;
                        stars++;
                    }
                }
            }
        }
        // Summed counts: entry (c, d) holds the stars in cells left of c and below d.
        int w = countWidth + 1;
        for (int d = 1; d <= countHeight; d++) {
            for (int c = 1; c <= countWidth; c++) {
                counts[d * w + c] += counts[(d - 1) * w + c] + counts[d * w + c - 1] - counts[(d - 1) * w + c - 1];
            }
        }
        return new Sky(kernel, width, height, noise, covered, counts, countWidth, countHeight, stars);
    }

    // ------------------------------------------------------------------------------------------------------------
    // What to draw
    // ------------------------------------------------------------------------------------------------------------

    /**
     * One motion along the path's line: its pieces, from and to in frame pixels along the line (a piece of no length
     * is a dot), in one colour; {@code ends} marks the first start and the last end.
     */
    public record Path(List<double[]> pieces, Color colour, boolean ends) {
        double start() {
            return pieces.stream().mapToDouble(p -> Math.min(p[0], p[1])).min().orElse(0);
        }

        double end() {
            return pieces.stream().mapToDouble(p -> Math.max(p[0], p[1])).max().orElse(0);
        }
    }

    /**
     * A picture's paths, drawn side by side along one line, with the star width they are compared with;
     * {@code mayCrossStars} lets the path run over stars, and {@code starCircle} draws a circle one star width across
     * at the start and the end, instead of end marks.
     */
    public record Layout(List<Path> paths, double starWidthPixels, boolean mayCrossStars, boolean starCircle) {
        double length() {
            double start = paths.stream().mapToDouble(Path::start).min().orElse(0);
            double end = paths.stream().mapToDouble(Path::end).max().orElse(0);
            return end - start;
        }

        double middle() {
            double start = paths.stream().mapToDouble(Path::start).min().orElse(0);
            double end = paths.stream().mapToDouble(Path::end).max().orElse(0);
            return (start + end) / 2;
        }
    }

    /** A motion to draw: its speed in frame pixels per minute and its colour. */
    public record Motion(double pixelsPerMinute, Color colour) { }

    /**
     * The first {@value #FRAMES_SHOWN} frames: one piece per frame, as long as the motion trails in one exposure and
     * centred on the frame's middle time; the gaps are the motion between exposures.
     */
    public static Layout frames(List<Motion> motions, double[] midMinutes, double exposureMinutes, double starWidthPixels) {
        int n = Math.min(FRAMES_SHOWN, midMinutes.length);
        double exposure = Double.isFinite(exposureMinutes) && exposureMinutes > 0 ? exposureMinutes : 0;
        List<Path> paths = new ArrayList<>();
        for (Motion motion : motions) {
            List<double[]> pieces = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                double t = midMinutes[i] - midMinutes[0];
                pieces.add(new double[]{(t - exposure / 2) * motion.pixelsPerMinute(), (t + exposure / 2) * motion.pixelsPerMinute()});
            }
            paths.add(new Path(pieces, motion.colour(), false));
        }
        return new Layout(paths, starWidthPixels, false, false);
    }

    /** The whole session: the motion from the first frame's middle to the last one's, with both ends marked. */
    public static Layout session(List<Motion> motions, double spanMinutes, double starWidthPixels) {
        List<Path> paths = new ArrayList<>();
        for (Motion motion : motions) {
            paths.add(new Path(List.<double[]>of(new double[]{0, spanMinutes * motion.pixelsPerMinute()}), motion.colour(), true));
        }
        return new Layout(paths, starWidthPixels, true, false);
    }

    /**
     * The slowest motion over the session, {@code pixels} long, with a circle one star width across where it starts
     * and where it ends: the object's disc at the first and the last frame.
     */
    public static Layout slowest(double pixels, Color colour, double starWidthPixels) {
        return new Layout(List.of(new Path(List.<double[]>of(new double[]{0, pixels}), colour, true)), starWidthPixels, false, true);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Where to draw it
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Where a picture is cut from the frame: its centre and side in frame pixels, the direction of the path in degrees
     * (counter-clockwise from the frame's x axis), the spacing of side-by-side paths, whether the path keeps clear of
     * the stars, whether it runs off the frame, and the stars in the crop.
     */
    public record Placement(double centreX, double centreY, double side, double degrees, double spacing, boolean clear,
                            boolean offFrame, int stars) { }

    /** A finished picture with where it was cut and its scale, in picture pixels per frame pixel. */
    public record Picture(BufferedImage image, Placement placement, double scale) { }

    /** Places and draws a layout in a square picture of {@code size} pixels. */
    public static Picture draw(Sky sky, Layout layout, int size, BooleanSupplier cancelled) {
        Placement placement = layout.mayCrossStars() ? placeAcross(sky, layout, size) : placeClear(sky, layout, size, cancelled);
        double scale = size / placement.side();
        return new Picture(render(sky, layout, placement, size), placement, scale);
    }

    /** The half width the drawn path takes, in frame pixels, at this scale. */
    private static double pathHalfWidth(Layout layout, double scale) {
        return 0.5 * strokeWidth(layout, scale) / scale;
    }

    /** The spacing of side-by-side paths in frame pixels: 2.5 star widths, and at least 10 picture pixels. */
    private static double spacing(Layout layout, double scale) {
        return Math.max(2.5 * layout.starWidthPixels(), 10 / scale);
    }

    /**
     * A place for a path that must keep clear of the stars: the crop is first sized so the path takes
     * {@value #PATH_SHARE} of it (at most {@value #MAX_ZOOM}× enlarged), and grown when no place holds at least
     * {@value #MIN_STARS} stars and a clear corridor, half a star width wider and longer than the path on each side.
     * Centres nearer the frame's middle are tried first. Without a clear place, the one crossing the fewest covered
     * pixels is used.
     */
    static Placement placeClear(Sky sky, Layout layout, int size, BooleanSupplier cancelled) {
        double length = Math.max(layout.length(), 1);
        int count = layout.paths().size();
        double margin = Math.max(1, 0.5 * layout.starWidthPixels());
        double side = Math.max(length / PATH_SHARE, size / MAX_ZOOM);
        Placement best = null;
        long bestHits = Long.MAX_VALUE;
        for (int attempt = 0; attempt < 6 && side <= Math.min(sky.width, sky.height); attempt++, side *= 1.5) {
            double scale = size / side;
            double spacing = spacing(layout, scale);
            double across = (count - 1) * spacing;
            if (Math.max(length, across) > PATH_SHARE * side * 1.2) continue;
            double halfWidth = across / 2 + pathHalfWidth(layout, scale) + margin;
            double halfLength = length / 2 + margin;
            for (double[] centre : centres(sky, side)) {
                if (cancelled.getAsBoolean()) return best == null ? fallback(sky, side, layout, size) : best;
                int stars = sky.starsIn(centre[0] - side / 2, centre[1] - side / 2, centre[0] + side / 2, centre[1] + side / 2);
                if (stars < MIN_STARS) continue;
                for (int k = 0; k < DIRECTIONS; k++) {
                    double degrees = 180.0 * k / DIRECTIONS;
                    long hits = hits(sky, centre[0], centre[1], degrees, halfLength, halfWidth, bestHits);
                    if (hits == 0) {
                        return new Placement(centre[0], centre[1], side, degrees, spacing, true, false, stars);
                    }
                    if (hits < bestHits) {
                        bestHits = hits;
                        best = new Placement(centre[0], centre[1], side, degrees, spacing, false, false, stars);
                    }
                }
            }
        }
        return best != null ? best : fallback(sky, Math.min(Math.max(length / PATH_SHARE, size / MAX_ZOOM),
                Math.min(sky.width, sky.height)), layout, size);
    }

    private static Placement fallback(Sky sky, double side, Layout layout, int size) {
        return new Placement(sky.width / 2.0, sky.height / 2.0, side, 0, spacing(layout, size / side), false, false,
                sky.starsIn(sky.width / 2.0 - side / 2, sky.height / 2.0 - side / 2, sky.width / 2.0 + side / 2, sky.height / 2.0 + side / 2));
    }

    /**
     * Crop centres a quarter of the crop apart that keep the crop inside the frame, nearest the frame's middle first,
     * at most {@value #CENTRES_TRIED}.
     */
    private static List<double[]> centres(Sky sky, double side) {
        double step = Math.max(4, side / 4);
        List<double[]> centres = new ArrayList<>();
        for (double y = side / 2; y <= sky.height - side / 2; y += step) {
            for (double x = side / 2; x <= sky.width - side / 2; x += step) {
                centres.add(new double[]{x, y});
            }
        }
        double mx = sky.width / 2.0, my = sky.height / 2.0;
        centres.sort(Comparator.comparingDouble(c -> (c[0] - mx) * (c[0] - mx) + (c[1] - my) * (c[1] - my)));
        return centres.size() > CENTRES_TRIED ? centres.subList(0, CENTRES_TRIED) : centres;
    }

    /**
     * The covered pixels in a corridor centred on (cx, cy), along {@code degrees}, stopping once there are more than
     * {@code enough}.
     */
    static long hits(Sky sky, double cx, double cy, double degrees, double halfLength, double halfWidth, long enough) {
        double radians = Math.toRadians(degrees), ux = Math.cos(radians), uy = Math.sin(radians);
        long hits = 0;
        for (double t = -halfLength; t <= halfLength; t += 0.5) {
            for (double s = -halfWidth; s <= halfWidth; s += 0.5) {
                int x = (int) Math.floor(cx + t * ux - s * uy), y = (int) Math.floor(cy + t * uy + s * ux);
                if (sky.covered(x, y) && ++hits >= enough) return hits;
            }
        }
        return hits;
    }

    /**
     * A place for a path that may cross stars: the frame's middle, along its longer side, or its diagonal when the
     * path is longer; a path longer still runs off the frame, and the whole frame is shown.
     */
    static Placement placeAcross(Sky sky, Layout layout, int size) {
        double length = Math.max(layout.length(), 1);
        double longer = Math.max(sky.width, sky.height);
        double degrees = sky.width >= sky.height ? 0 : 90;
        double diagonal = Math.hypot(sky.width, sky.height);
        boolean offFrame = false;
        if (length > 0.95 * longer) {
            degrees = Math.toDegrees(Math.atan2(sky.height, sky.width));
            offFrame = length > 0.95 * diagonal;
        }
        double side = offFrame || length > 0.95 * longer ? longer : Math.min(longer, Math.max(length / 0.75, size / MAX_ZOOM));
        double cx = sky.width / 2.0, cy = sky.height / 2.0;
        return new Placement(cx, cy, side, degrees, spacing(layout, size / side), false, offFrame,
                sky.starsIn(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------------------------------------------------

    /** The width of a drawn path in picture pixels: half a star width, from 2 to 4 pixels. */
    private static float strokeWidth(Layout layout, double scale) {
        return (float) Math.max(2, Math.min(4, 0.5 * layout.starWidthPixels() * scale));
    }

    /**
     * Draws the crop with the automatic asinh stretch (enlarged pixel by pixel, or each picture pixel the mean of the
     * frame pixels it covers), the frame's first row at the bottom as FITS stores it, and the paths on top.
     */
    static BufferedImage render(Sky sky, Layout layout, Placement placement, int size) {
        double scale = size / placement.side();
        double left = placement.centreX() - placement.side() / 2, top = placement.centreY() + placement.side() / 2;
        float[][] crop = new float[size][size];
        for (int j = 0; j < size; j++) {
            double y0 = top - (j + 1) / scale, y1 = top - j / scale;
            for (int i = 0; i < size; i++) {
                double x0 = left + i / scale, x1 = left + (i + 1) / scale;
                if (scale >= 1) {
                    crop[j][i] = sky.value((int) Math.floor((x0 + x1) / 2), (int) Math.floor((y0 + y1) / 2));
                } else {
                    double sum = 0;
                    int n = 0;
                    for (int y = (int) Math.floor(y0); y < (int) Math.ceil(y1); y++) {
                        for (int x = (int) Math.floor(x0); x < (int) Math.ceil(x1); x++) {
                            float v = sky.value(x, y);
                            if (Float.isFinite(v)) {
                                sum += v;
                                n++;
                            }
                        }
                    }
                    crop[j][i] = n == 0 ? Float.NaN : (float) (sum / n);
                }
            }
        }
        BufferedImage gray = DisplayImageRenderer.createAsinhDisplayImage(crop);
        BufferedImage picture = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = picture.createGraphics();
        try {
            g.drawImage(gray, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            drawPaths(g, layout, placement, scale, left, top);
        } finally {
            g.dispose();
        }
        return picture;
    }

    private static void drawPaths(Graphics2D g, Layout layout, Placement placement, double scale, double left, double top) {
        double radians = Math.toRadians(placement.degrees()), ux = Math.cos(radians), uy = Math.sin(radians);
        double middle = layout.middle();
        float stroke = strokeWidth(layout, scale);
        int count = layout.paths().size();
        for (int p = 0; p < count; p++) {
            Path path = layout.paths().get(p);
            double offset = (p - (count - 1) / 2.0) * placement.spacing();
            g.setColor(path.colour());
            g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (double[] piece : path.pieces()) {
                double[] a = point(placement, ux, uy, piece[0] - middle, offset, scale, left, top);
                double[] b = point(placement, ux, uy, piece[1] - middle, offset, scale, left, top);
                if (Math.hypot(b[0] - a[0], b[1] - a[1]) < stroke) {
                    double r = stroke * 0.75;
                    g.fill(new Ellipse2D.Double((a[0] + b[0]) / 2 - r, (a[1] + b[1]) / 2 - r, 2 * r, 2 * r));
                } else {
                    g.draw(new Line2D.Double(a[0], a[1], b[0], b[1]));
                }
            }
            if (path.ends() && !layout.starCircle()) {
                double r = stroke + 1.5;
                for (double along : new double[]{path.start(), path.end()}) {
                    double[] c = point(placement, ux, uy, along - middle, offset, scale, left, top);
                    g.fill(new Ellipse2D.Double(c[0] - r, c[1] - r, 2 * r, 2 * r));
                }
            }
            if (layout.starCircle()) {
                // The object's disc, one star width across, where the session starts and where it ends.
                double r = Math.max(2, layout.starWidthPixels() / 2 * scale);
                g.setStroke(new BasicStroke(1.5f));
                for (double along : new double[]{path.start(), path.end()}) {
                    double[] c = point(placement, ux, uy, along - middle, offset, scale, left, top);
                    g.draw(new Ellipse2D.Double(c[0] - r, c[1] - r, 2 * r, 2 * r));
                }
            }
        }
    }

    /** A point {@code along} the line and {@code offset} beside it, in picture pixels. */
    private static double[] point(Placement placement, double ux, double uy, double along, double offset, double scale,
                                  double left, double top) {
        double x = placement.centreX() + along * ux - offset * uy;
        double y = placement.centreY() + along * uy + offset * ux;
        return new double[]{(x - left) * scale, (top - y) * scale};
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    /** The median of the first {@code count} values, which it reorders. */
    private static float median(float[] values, int count) {
        Arrays.sort(values, 0, count);
        return count % 2 == 1 ? values[count / 2] : 0.5f * (values[count / 2 - 1] + values[count / 2]);
    }
}
