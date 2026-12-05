package eu.startales.spacepixels.board;

import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.preparation.PreparedFolders;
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
     * and the prediction's uncertainty in pixels (NaN when not given).
     */
    public record Shown(float[][] tile, Cutouts.Levels levels, File frame, double centreX, double centreY,
                        String position, double predictedX, double predictedY, double uncertaintyPixels) {
        /** The cut-out drawn with a stretch. */
        public BufferedImage image(Cutouts.Stretch stretch) {
            return Cutouts.render(tile, levels, stretch);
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
        // A frame position in image pixels: the cut puts pixel (cx, cy) at index half, and the first row at the bottom.
        java.util.function.DoubleUnaryOperator imageX = x -> half + (x - cx) + 0.5;
        java.util.function.DoubleUnaryOperator imageY = y -> size - 1 - (half + (y - cy)) + 0.5;
        return new Shown(tile, Cutouts.Levels.of(tile), frame, imageX.applyAsDouble(cutout.x), imageY.applyAsDouble(cutout.y),
                cutout.position,
                cutout.predicted == null ? Double.NaN : imageX.applyAsDouble(cutout.predicted.x),
                cutout.predicted == null ? Double.NaN : imageY.applyAsDouble(cutout.predicted.y),
                cutout.uncertaintyPixels == null ? Double.NaN : cutout.uncertaintyPixels);
    }
}
