package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.board.Board;
import io.github.ppissias.jtransient.core.PixelEncoding;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Writes the board of a run's frame check ({@link FrameDetectionCheck}) beside its report: one panel per flagged
 * frame, with a picture of the frame less the session's median stack, smoothed so that sky the frame has and the
 * others lack stands out, and its single-frame detections marked. The user marks each panel Exclude or Keep in the
 * Board window; frames marked Exclude can then be excluded from the session and the run repeated. The frames are only
 * read.
 */
public final class FrameCheckBoard {
    /** The board's file name in the report folder. */
    public static final String FILE_NAME = "frame-check" + Board.SUFFIX;
    /** The folder of its pictures, inside the report folder. */
    static final String PICTURES = "frame-check";
    private static final int MAX_PICTURE_WIDTH = 1000;
    private static final Color DETECTION = new Color(255, 70, 70);
    private static final Color TRAIL = new Color(255, 210, 60);

    private FrameCheckBoard() {
    }

    /**
     * Writes the board for the flagged frames, or nothing when none was flagged.
     *
     * @param reportFolder the run's report folder
     * @param framesFolder the folder of the session's frames, which the board's exclusions go to
     * @param check        the run's frame check
     * @param frames       the run's frames as detection read them, in order
     * @param median       the session's median stack, or null
     * @return the board file, or null when nothing was flagged
     */
    public static File write(File reportFolder, File framesFolder, FrameDetectionCheck.Result check,
                             List<short[][]> frames, short[][] median) throws IOException {
        if (check == null || !check.any() || reportFolder == null) return null;
        File pictures = new File(reportFolder, PICTURES);
        if (!pictures.isDirectory() && !pictures.mkdirs()) throw new IOException("Cannot create " + pictures);
        Board board = new Board();
        board.title = "Frames with unusually many detections · " + framesFolder.getName();
        board.marks = List.of(Board.EXCLUDE, Board.KEEP);
        board.frameCheck = new Board.FrameCheck();
        board.frameCheck.folder = framesFolder.getAbsolutePath();
        board.frameCheck.report = reportFolder.getAbsolutePath();
        for (FrameDetectionCheck.Frame frame : check.flagged()) {
            String picture = PICTURES + "/frame_" + frame.number() + ".png";
            short[][] pixels = frame.index() >= 0 && frame.index() < frames.size() ? frames.get(frame.index()) : null;
            if (pixels != null) ImageIO.write(picture(pixels, median, frame), "png", new File(reportFolder, picture));
            Board.Panel panel = new Board.Panel();
            panel.id = "frame-" + frame.number();
            panel.title = "Frame " + frame.number() + " · " + frame.events() + " detections";
            panel.note = note(frame, check);
            panel.picture = picture;
            panel.frame = frame.fileName();
            board.panels.add(panel);
        }
        File file = new File(reportFolder, FILE_NAME);
        board.write(file);
        return file;
    }

    /** What the panel says: the counts, the uneven-sky measure, what the picture shows and what to decide. */
    static String note(FrameDetectionCheck.Frame frame, FrameDetectionCheck.Result check) {
        StringBuilder text = new StringBuilder();
        text.append(frame.fileName()).append(": ").append(frame.events()).append(" single-frame detections");
        int merged = frame.lines().stream().mapToInt(FrameDetectionCheck.Line::points).sum();
        if (!frame.lines().isEmpty()) {
            text.append(" (").append(merged).append(" detections on ").append(frame.lines().size())
                    .append(frame.lines().size() == 1 ? " straight line count as one, a trail" : " straight lines count as one each, trails")
                    .append(")");
        }
        text.append(String.format(Locale.US, "; the session's usual is %.0f per frame, and more than %.0f is unusual.",
                check.median(), check.limit()));
        if (Double.isFinite(frame.skyStructure())) {
            text.append(String.format(Locale.US, " Quality control measured its sky structure at %.1f noise%s.",
                    frame.skyStructure(), frame.unevenSky() ? ", above the limit: an uneven sky" : ", within the limit"));
        }
        text.append(" The picture is the frame less the session's median stack, smoothed: grey is the session's usual sky,"
                + " light patches are sky only this frame has. Red circles are its detections, yellow lines detections"
                + " counted as one trail. Mark Exclude to leave the frame out and run again, or Keep.");
        return text.toString();
    }

    /**
     * The frame less the median stack, in blocks of {@code bin} pixels, grey at zero and white or black at four
     * robust deviations of the blocks; the frame's first row at the bottom, as viewers show it.
     */
    static BufferedImage picture(short[][] frame, short[][] median, FrameDetectionCheck.Frame check) {
        int height = frame.length, width = frame[0].length;
        int bin = Math.max(4, (int) Math.ceil(width / (double) MAX_PICTURE_WIDTH));
        int columns = width / bin, rows = height / bin;
        float[] blocks = new float[columns * rows];
        Arrays.fill(blocks, Float.NaN);
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                double sum = 0;
                int count = 0;
                for (int y = row * bin; y < (row + 1) * bin; y++) {
                    for (int x = column * bin; x < (column + 1) * bin; x++) {
                        int value = PixelEncoding.toShiftedPositiveInt(frame[y][x]);
                        int reference = median == null ? 0 : PixelEncoding.toShiftedPositiveInt(median[y][x]);
                        if (value == 0 || (median != null && reference == 0)) continue;
                        sum += value - reference;
                        count++;
                    }
                }
                if (count * 2 >= bin * bin) blocks[row * columns + column] = (float) (sum / count);
            }
        }
        float[] finite = new float[blocks.length];
        int n = 0;
        for (float v : blocks) if (!Float.isNaN(v)) finite[n++] = v;
        float[] sorted = Arrays.copyOf(finite, n);
        Arrays.sort(sorted);
        double centre = n == 0 ? 0 : sorted[n / 2];
        float[] deviations = new float[n];
        for (int i = 0; i < n; i++) deviations[i] = (float) Math.abs(sorted[i] - centre);
        Arrays.sort(deviations);
        double spread = n == 0 ? 1 : Math.max(1e-6, 1.4826 * deviations[n / 2]);
        BufferedImage image = new BufferedImage(columns, rows, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                float v = blocks[row * columns + column];
                int rgb;
                if (Float.isNaN(v)) {
                    rgb = 0x203040;
                } else {
                    double scaled = Math.max(-1, Math.min(1, (v - centre) / (4 * spread)));
                    int grey = (int) Math.round(128 + 127 * scaled);
                    rgb = (grey << 16) | (grey << 8) | grey;
                }
                image.setRGB(column, rows - 1 - row, rgb);
            }
        }
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(TRAIL);
        for (FrameDetectionCheck.Line line : check.lines()) {
            g.draw(new Line2D.Double(line.x0() / bin, rows - line.y0() / bin, line.x1() / bin, rows - line.y1() / bin));
        }
        g.setColor(DETECTION);
        double radius = 5;
        for (double[] point : check.points()) {
            g.draw(new Ellipse2D.Double(point[0] / bin - radius, rows - point[1] / bin - radius, 2 * radius, 2 * radius));
        }
        g.dispose();
        return image;
    }
}
