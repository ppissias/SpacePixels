package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code exclude} command: the frames of a session that quality control, detection and Auto-Tune leave out, saved
 * as {@value FrameExclusions#FILE_NAME} in the frames' folder, as the window's Use column saves them. The files are
 * not changed, and an excluded frame keeps its number.
 */
final class ExcludeSteps {
    private ExcludeSteps() {
    }

    /** What the command changes: frames named, frames marked on a board, every frame, or nothing (a listing). */
    record Change(List<String> frames, File board, boolean include, boolean clear) {
        boolean any() { return !frames.isEmpty() || board != null || clear; }
    }

    /**
     * Applies the change to the frames of {@code folder} (or, when null, the folder a frame-check board names) and
     * lists the frames excluded afterwards.
     */
    static Map<String, Object> exclude(File folder, Change change) throws Exception {
        Board board = null;
        BoardReview review = null;
        if (change.board() != null) {
            if (!change.board().isFile()) throw new CliException(CliException.INVALID_INPUT, "Board not found: " + change.board());
            board = Board.read(change.board());
            if (board.frameCheck == null) {
                throw new CliException(CliException.INVALID_INPUT, change.board().getName()
                        + " is not a frame-check board: it does not name a session's frames.");
            }
            review = BoardReview.read(Board.reviewFile(change.board()));
            File named = board.frameCheckFolder(change.board());
            if (folder == null) folder = named;
            else if (!sameFolder(folder, named)) {
                throw new CliException(CliException.INVALID_INPUT, "The board is about the frames in " + named
                        + ", not " + folder + ".");
            }
        }
        if (folder == null) {
            throw new CliException(CliException.INVALID_INPUT, "Name the frames: a workspace session, --folder <dir> or --board <file>.");
        }
        if (!folder.isDirectory()) throw new CliException(CliException.INVALID_INPUT, "Not a folder: " + folder);
        List<String> order = frameOrder(folder);
        FrameExclusions before = FrameExclusions.load(folder);
        FrameExclusions after = before;
        if (change.clear()) after = FrameExclusions.none();
        List<String> names = new ArrayList<>();
        for (String frame : change.frames()) names.add(fileName(frame, order, folder));
        List<String> fromBoard = new ArrayList<>();
        if (board != null) {
            for (Board.Panel panel : board.panels) {
                BoardReview.Mark mark = review.marks.get(panel.id);
                if (panel.frame != null && mark != null && Board.EXCLUDE.equals(mark.mark)) fromBoard.add(panel.frame);
            }
            names.addAll(fromBoard);
        }
        if (!names.isEmpty()) after = after.with(names, !change.include());
        if (!after.equals(before)) FrameExclusions.save(folder, after);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("folder", folder.getAbsolutePath());
        out.put("frames", order.size());
        out.put("changed", !after.equals(before));
        if (board != null) out.put("fromBoard", fromBoard);
        List<Map<String, Object>> excluded = new ArrayList<>();
        for (String name : after.names()) {
            Map<String, Object> item = new LinkedHashMap<>();
            int index = order.indexOf(name);
            item.put("frame", index < 0 ? null : index + 1);
            item.put("file", name);
            if (index < 0) item.put("note", "no such frame in the folder");
            excluded.add(item);
        }
        out.put("excluded", excluded);
        return out;
    }

    /** The frames' file names in frame order (as reports number them), or in name order when they cannot be read so. */
    private static List<String> frameOrder(File folder) {
        try {
            List<String> names = new ArrayList<>();
            for (FitsFileInformation file : FitsImportService.readMetadata(folder)) names.add(new File(file.getFilePath()).getName());
            return names;
        } catch (Exception unreadable) {
            File[] files = folder.listFiles(file -> file.isFile() && eu.startales.spacepixels.fits.FitsInput.imageExtension(file.getName()) != null);
            List<String> names = new ArrayList<>();
            if (files != null) for (File file : files) names.add(file.getName());
            names.sort(String::compareTo);
            return names;
        }
    }

    /** A frame given by number (1 is the first) or by file name. */
    private static String fileName(String frame, List<String> order, File folder) {
        String value = frame.strip();
        if (value.matches("\\d+")) {
            int number = Integer.parseInt(value);
            if (number < 1 || number > order.size()) {
                throw new CliException(CliException.INVALID_INPUT, "Frame " + number + " does not exist: " + folder
                        + " has " + order.size() + " frames.");
            }
            return order.get(number - 1);
        }
        if (!order.contains(value)) throw new CliException(CliException.INVALID_INPUT, "No frame named " + value + " in " + folder + ".");
        return value;
    }

    private static boolean sameFolder(File a, File b) {
        try {
            return a.getCanonicalFile().equals(b.getCanonicalFile());
        } catch (IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }
}
