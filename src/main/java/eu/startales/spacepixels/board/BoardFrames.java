package eu.startales.spacepixels.board;

import eu.startales.spacepixels.detection.DataQualityAreas;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.preparation.PreparedFolders;
import io.github.ppissias.jtransient.core.SubStackAstrometry;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Finding a board's frames and cutting its blinks: a cut-out's session is a folder name in the board's workspace or a
 * path, its frames are the session's detection-ready frames ({@link PreparedFolders}), and its frame a number or a
 * file name. No session needs to be open in the window.
 */
public final class BoardFrames {
    /** The command line's workspace file, which marks the folder session names are relative to. */
    static final String WORKSPACE_FILE = "spacepixels_workspace.json";

    private BoardFrames() { }

    /**
     * The folder session names are relative to: the board's {@code workspace} (relative to the board's folder unless
     * absolute), else the nearest folder above the board holding a workspace file, else the board's folder.
     */
    public static File base(File boardFile, Board board) {
        File folder = boardFile.getAbsoluteFile().getParentFile();
        if (board.workspace != null && !board.workspace.isBlank()) {
            File given = new File(board.workspace);
            return given.isAbsolute() ? given : new File(folder, board.workspace);
        }
        for (File f = folder; f != null; f = f.getParentFile()) if (new File(f, WORKSPACE_FILE).isFile()) return f;
        return folder;
    }

    /** The folder of a cut-out's frames. */
    public static File framesFolder(File base, String session) throws IOException {
        File given = new File(session);
        File folder = given.isAbsolute() ? given : new File(base, session);
        if (!folder.isDirectory() && !given.isAbsolute() && base != null && base.getName().equals(session)) {
            folder = base;
        }
        if (!folder.isDirectory()) throw new IOException("No session folder " + session + " in " + base + ".");
        File frames = PreparedFolders.latest(folder);
        if (frames == null) throw new IOException("Session " + session + " has no prepared frames (frame_*.fit): run prepare first.");
        return frames;
    }

    /** A frame of a folder: by number (1 is the first {@code frame_*.fit} in name order) or by file name. */
    public static File frame(File folder, String frame) throws IOException {
        String f = frame.strip();
        if (f.chars().allMatch(Character::isDigit) && !f.isEmpty()) {
            File[] frames = PreparedFolders.frames(folder);
            int n = Integer.parseInt(f);
            if (n < 1 || n > frames.length) throw new IOException("Frame " + n + " is not among the " + frames.length + " frames of " + folder + ".");
            return frames[n - 1];
        }
        File file = new File(folder, f);
        if (!file.isFile()) throw new IOException("No frame " + f + " in " + folder + ".");
        return file;
    }

    /** The frame file of a cut-out. */
    public static File frame(File base, Board.Cutout cutout) throws IOException {
        return frame(framesFolder(base, cutout.session), cutout.frame);
    }

    /** A frame's width and height from its header, without reading its pixels. */
    public static int[] dimensions(File frame) throws Exception {
        try (Fits fits = new Fits(frame)) {
            Header header = FitsInput.getImageHDU(fits).getHeader();
            return new int[]{header.getIntValue("ZNAXIS1", header.getIntValue("NAXIS1")), header.getIntValue("ZNAXIS2", header.getIntValue("NAXIS2"))};
        }
    }

    /**
     * A cut-out as shown: its pixels (first row at the bottom of the image), their sky levels, its frame, and where the
     * given centre falls in the image (x from the left, y from the top, in image pixels; the cut is on whole pixels,
     * so it can be up to half a pixel from the middle). Also where the centre comes from ({@link Board.Cutout#position},
     * null for an older board), where the orbit predicted the object when the centre is a place found (NaN otherwise),
     * and the prediction's uncertainty in pixels (NaN when not given; with its semi-minor axis and the frame direction
     * of its long axis when it is an ellipse, else NaN and 0). The tile's first pixel is frame pixel
     * ({@code originX}, {@code originY}); {@code starWidth} is the frame's FWHM in pixels (its header's, else 4).
     */
    public record Shown(float[][] tile, Cutouts.Levels levels, File frame, double centreX, double centreY,
                        String position, double predictedX, double predictedY, double uncertaintyPixels,
                        int originX, int originY, double starWidth, double alignX, double alignY,
                        double uncertaintyMinorPixels, double uncertaintyAngleDegrees) {
        /** The cut-out drawn with a stretch. */
        public BufferedImage image(Cutouts.Stretch stretch) {
            return Cutouts.render(tile, levels, stretch);
        }

        /** A place in the image (x from the left, y from the top, image pixels) in the frame's pixels. */
        public double[] toFrame(double imageX, double imageY) {
            return new double[]{originX + imageX - 0.5, originY + tile.length - 0.5 - imageY};
        }

        /** A place in the frame's pixels in the image (x from the left, y from the top, image pixels). */
        public double[] toImage(double frameX, double frameY) {
            return new double[]{frameX - originX + 0.5, originY + tile.length - 0.5 - frameY};
        }

        /**
         * Measures the source the user clicked on, at a place in the image: JTransient's windowed centroid
         * ({@link SubStackAstrometry#centroid}) started at the click, with the frame's star width and the local sky in
         * a ring out to {@value #MEASURE_RADIUS_FWHM} FWHM (at least 10 px). The centroid is kept when its
         * signal-to-noise is at least {@value #MEASURE_SNR} and it stays within {@value #MEASURE_REACH_FWHM} FWHM of
         * the click; otherwise the click itself is the place, with what the centroid found.
         */
        public Measured measure(double imageX, double imageY) {
            int size = tile.length;
            double[][] pixels = new double[size][];
            for (int y = 0; y < size; y++) {
                pixels[y] = new double[tile[y].length];
                for (int x = 0; x < tile[y].length; x++) pixels[y][x] = tile[y][x];
            }
            double[] click = toFrame(imageX, imageY);
            double tx = click[0] - originX, ty = click[1] - originY;
            var c = SubStackAstrometry.centroid(pixels, tx, ty, starWidth, Math.max(10, MEASURE_RADIUS_FWHM * starWidth));
            boolean found = c != null && c.snr() >= MEASURE_SNR && Math.hypot(c.x() - tx, c.y() - ty) <= MEASURE_REACH_FWHM * starWidth;
            double snr = c == null ? Double.NaN : c.snr();
            return found ? new Measured(originX + c.x() - alignX, originY + c.y() - alignY, true, snr)
                    : new Measured(click[0], click[1], false, snr);
        }
    }

    /**
     * How far a stack shows its object from the reference frame's place, in pixels: each frame is cut at its own place
     * rounded to a whole pixel, so the stacked object sits at the mean of the frames' roundings rather than at the
     * reference's. Zero for one frame.
     */
    static double[] alignment(List<Board.StackFrame> stack, double referenceX, double referenceY) {
        if (stack == null || stack.isEmpty()) return new double[]{0, 0};
        double fx = 0, fy = 0;
        for (Board.StackFrame f : stack) {
            fx += f.x - Math.round(f.x);
            fy += f.y - Math.round(f.y);
        }
        return new double[]{fx / stack.size() - (referenceX - Math.round(referenceX)), fy / stack.size() - (referenceY - Math.round(referenceY))};
    }

    /**
     * How far, in pixels, an object can lie from a path search's whole-pixel place: half a pixel on each axis. A
     * centroid measured there is kept within this plus three of its own errors; further, it has slid onto a
     * neighbouring source.
     */
    public static final double SEARCH_ROUNDING_PIXELS = Math.sqrt(0.5);

    /**
     * One sub-stack measured along a path: its reference frame (nearest the middle), number of constituent frames, the
     * object's measured pixel place (anchored to the sub-stack's mean position when {@code centroid} is true), whether
     * a clear centroid was found, the centroid's signal-to-noise (NaN when unmeasurable), the star width, and the
     * ordered filenames of the constituent frames.
     */
    public record Along(String frame, int frames, double x, double y, boolean centroid, double snr, double starWidth,
                        List<String> stackFrames) {
        public Along {
            stackFrames = stackFrames == null || stackFrames.isEmpty() ? List.of(frame) : List.copyOf(stackFrames);
        }

        /** Convenience constructor for callers that supply only the reference frame. */
        public Along(String frame, int frames, double x, double y, boolean centroid, double snr, double starWidth) {
            this(frame, frames, x, y, centroid, snr, starWidth, List.of(frame));
        }
    }

    /**
     * Measures an object along its path in up to {@code groups} sub-stacks of consecutive frames, each the mean of
     * its frames cut at their places on the path (as a stacked cut-out is): JTransient's windowed centroid started
     * where the path puts the object, with the reference frame's star width. The centroid is kept when its
     * signal-to-noise is at least {@value #MEASURE_SNR} and it lies within {@link #SEARCH_ROUNDING_PIXELS} plus three
     * of its own errors of the path, which is where a search found it; the stack's whole-pixel alignment is undone.
     */
    public static List<Along> measureAlong(File folder, List<Board.StackFrame> path, int groups) throws Exception {
        List<Along> out = new ArrayList<>();
        int n = path.size(), k = Math.min(groups, n);
        for (int g = 0; g < k; g++) {
            List<Board.StackFrame> sub = path.subList(g * n / k, (g + 1) * n / k);
            Board.StackFrame reference = sub.get(sub.size() / 2);
            File referenceFile = frame(folder, reference.frame);
            double width = starWidth(referenceFile);
            double radius = Math.max(10, MEASURE_RADIUS_FWHM * width);
            int size = 2 * (int) Math.ceil(radius) + 16, half = size / 2;
            List<File> files = new ArrayList<>();
            List<String> names = new ArrayList<>(sub.size());
            List<int[]> centres = new ArrayList<>();
            double fracX = 0, fracY = 0, sumX = 0, sumY = 0;
            for (Board.StackFrame f : sub) {
                files.add(frame(folder, f.frame));
                names.add(f.frame);
                centres.add(new int[]{(int) Math.round(f.x), (int) Math.round(f.y)});
                fracX += f.x - Math.round(f.x);
                fracY += f.y - Math.round(f.y);
                sumX += f.x;
                sumY += f.y;
            }
            float[][] tile = Cutouts.stack(files, centres, size);
            double[][] pixels = new double[size][];
            for (int y = 0; y < size; y++) {
                pixels[y] = new double[size];
                for (int x = 0; x < size; x++) pixels[y][x] = tile[y][x];
            }
            // Where the path puts the object in the stack: the mean of the frames' roundings from the middle.
            // Anchoring the measured offset to the sub-stack's mean path position matches the unweighted mean exposure
            // midpoint so any residual velocity mismatch cancels to first order.
            double meanX = sumX / sub.size(), meanY = sumY / sub.size();
            double tx = half + fracX / sub.size(), ty = half + fracY / sub.size();
            var c = SubStackAstrometry.centroid(pixels, tx, ty, width, radius);
            boolean kept = c != null && c.snr() >= MEASURE_SNR
                    && Math.hypot(c.x() - tx, c.y() - ty) <= SEARCH_ROUNDING_PIXELS + 3 * width / (2.3548 * c.snr());
            out.add(new Along(reference.frame, sub.size(), kept ? meanX + c.x() - tx : meanX,
                    kept ? meanY + c.y() - ty : meanY, kept, c == null ? Double.NaN : c.snr(), width, names));
        }
        return out;
    }

    /**
     * Measures the source at a place in a prepared frame: JTransient's windowed centroid
     * ({@link SubStackAstrometry#centroid}) started at the frame pixel ({@code x}, {@code y}), with the frame's star
     * width and the local sky in a ring out to {@value #MEASURE_RADIUS_FWHM} FWHM (at least 10 px). The centroid is
     * kept when its signal-to-noise is at least {@code minimumSnr} and it settles within {@value #MEASURE_REACH_FWHM}
     * FWHM of the given place; otherwise the given place itself is returned with {@code centroid} false and what the
     * centroid found.
     */
    public static Measured measureAt(File folder, String frame, double x, double y, double minimumSnr) throws Exception {
        File reference = frame(folder, frame);
        double width = starWidth(reference);
        double radius = Math.max(10, MEASURE_RADIUS_FWHM * width);
        int size = 2 * (int) Math.ceil(radius) + 16, half = size / 2;
        int cx = (int) Math.round(x), cy = (int) Math.round(y);
        float[][] tile = Cutouts.cut(reference, cx, cy, size);
        double[][] pixels = new double[size][];
        for (int row = 0; row < size; row++) {
            pixels[row] = new double[size];
            for (int col = 0; col < size; col++) pixels[row][col] = tile[row][col];
        }
        int originX = cx - half, originY = cy - half;
        double tx = x - originX, ty = y - originY;
        var c = SubStackAstrometry.centroid(pixels, tx, ty, width, radius);
        boolean found = c != null && c.snr() >= minimumSnr && Math.hypot(c.x() - tx, c.y() - ty) <= MEASURE_REACH_FWHM * width;
        double snr = c == null ? Double.NaN : c.snr();
        return found ? new Measured(originX + c.x(), originY + c.y(), true, snr)
                : new Measured(x, y, false, snr);
    }

    /** The centroid's sky ring reaches this many FWHM from the click. */
    static final double MEASURE_RADIUS_FWHM = 5;
    /** The signal-to-noise a clicked source needs for its centroid to be kept. */
    static final double MEASURE_SNR = 3;
    /** How far from the click, in FWHM, the centroid may settle. */
    static final double MEASURE_REACH_FWHM = 2;

    /**
     * A place the user clicked, in the frame's pixels: the centroid of the source there ({@code centroid}) or the
     * click itself, and the centroid's signal-to-noise (NaN when it could not be measured).
     */
    public record Measured(double x, double y, boolean centroid, double snr) { }

    /** A frame's star width from its FWHM header card, or 4 pixels without a plausible one. */
    public static double starWidth(File frame) {
        try (Fits fits = new Fits(frame)) {
            var card = FitsInput.getImageHDU(fits).getHeader().findCard("FWHM");
            double fwhm = card == null ? Double.NaN : DataQualityAreas.fwhmCard(card.getValue());
            return Double.isNaN(fwhm) ? 4 : fwhm;
        } catch (Exception unreadable) {
            return 4;
        }
    }

    /** Cuts one cut-out of a blink (the mean along its stack frames when it has them) and measures its sky. */
    public static Shown show(File base, Board.Blink blink, Board.Cutout cutout) throws Exception {
        File frame = frame(base, cutout);
        int size = Board.size(blink, cutout);
        int cx = (int) Math.round(cutout.x), cy = (int) Math.round(cutout.y);
        float[][] tile;
        if (cutout.stack != null && !cutout.stack.isEmpty()) {
            File folder = framesFolder(base, cutout.session);
            List<File> frames = new ArrayList<>();
            List<int[]> centres = new ArrayList<>();
            for (Board.StackFrame f : cutout.stack) {
                frames.add(frame(folder, f.frame));
                centres.add(new int[]{(int) Math.round(f.x), (int) Math.round(f.y)});
            }
            tile = Cutouts.stack(frames, centres, size);
        } else {
            tile = Cutouts.cut(frame, cx, cy, size);
        }
        int half = size / 2;
        double[] align = alignment(cutout.stack, cutout.x, cutout.y);
        // A frame position in image pixels: the cut puts pixel (cx, cy) at index half, and the first row at the bottom.
        java.util.function.DoubleUnaryOperator imageX = x -> half + (x - cx) + 0.5;
        java.util.function.DoubleUnaryOperator imageY = y -> size - 1 - (half + (y - cy)) + 0.5;
        return new Shown(tile, Cutouts.Levels.of(tile), frame, imageX.applyAsDouble(cutout.x), imageY.applyAsDouble(cutout.y),
                cutout.position,
                cutout.predicted == null ? Double.NaN : imageX.applyAsDouble(cutout.predicted.x),
                cutout.predicted == null ? Double.NaN : imageY.applyAsDouble(cutout.predicted.y),
                cutout.uncertaintyPixels == null ? Double.NaN : cutout.uncertaintyPixels,
                cx - half, cy - half, starWidth(frame), align[0], align[1],
                cutout.uncertaintyMinorPixels == null ? Double.NaN : cutout.uncertaintyMinorPixels,
                cutout.uncertaintyAngleDegrees == null ? 0 : cutout.uncertaintyAngleDegrees);
    }
}
