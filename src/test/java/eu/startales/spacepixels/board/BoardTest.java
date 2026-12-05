package eu.startales.spacepixels.board;

import nom.tam.fits.Fits;
import eu.startales.spacepixels.fits.DisplayStretch;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Agent boards: the board file's structure and its checks, the user's marks kept beside it, frames found by session
 * and frame without opening anything, and cut-outs placed so the given centre is where the window marks it.
 */
public class BoardTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static Board.Panel blink(String id, String session, String frame, double x, double y) {
        Board.Panel p = new Board.Panel();
        p.id = id;
        p.title = "Panel " + id;
        p.blink = new Board.Blink();
        Board.Cutout c = new Board.Cutout();
        c.session = session;
        c.frame = frame;
        c.x = x;
        c.y = y;
        p.blink.cutouts.add(c);
        return p;
    }

    /** A board written and read back is the same; each structural mistake is named. */
    @Test public void aBoardRoundTripsAndItsProblemsAreNamed() throws Exception {
        Board board = new Board();
        board.title = "Candidates";
        board.panels.add(blink("T9", "night1", "3", 10.5, 20.25));
        File file = new File(temporary.getRoot(), "c" + Board.SUFFIX);
        board.write(file);
        Board read = Board.read(file);
        assertEquals("Candidates", read.title);
        assertEquals(10.5, read.panel("T9").blink.cutouts.getFirst().x, 0);
        assertEquals("3", read.panel("T9").blink.cutouts.getFirst().frame);
        assertEquals(Board.fingerprint(board.panels.getFirst()), Board.fingerprint(read.panels.getFirst()));

        // A frame given as a number in hand-written JSON is read as its text.
        Files.writeString(file.toPath(), "{\"panels\":[{\"id\":\"a\",\"blink\":{\"cutouts\":[{\"session\":\"s\",\"frame\":7,\"x\":1,\"y\":2}]}}]}");
        assertEquals("7", Board.read(file).panels.getFirst().blink.cutouts.getFirst().frame);

        Board bad = new Board();
        bad.panels.add(blink("a", "s", "1", 1, 1));
        bad.panels.add(blink("a", "s", "1", 1, 1));
        Board.Panel both = blink("b", "s", "1", 1, 1);
        both.picture = "x.png";
        bad.panels.add(both);
        Board.Panel small = blink("c", "s", "", 1, 1);
        small.blink.size = 8;
        bad.panels.add(small);
        Board.Panel unknown = blink("d", "s", "1", 1, 1);
        Board.Cutout d = unknown.blink.cutouts.getFirst();
        d.position = "guessed";
        d.predicted = new Board.Point(Double.NaN, 2);
        d.uncertaintyPixels = -1.0;
        bad.panels.add(unknown);
        String problems = String.join(" | ", bad.problems());
        assertTrue(problems, problems.contains("Panel a: the id is used twice."));
        assertTrue(problems, problems.contains("Panel b needs either a picture or a blink."));
        assertTrue(problems, problems.contains("Panel c, cut-out 1 names no frame."));
        assertTrue(problems, problems.contains("Panel c, cut-out 1: the size must be 16 to 512 pixels."));
        assertTrue(problems, problems.contains("Panel d, cut-out 1: position must be one of detected, recovered, possible, predicted."));
        assertTrue(problems, problems.contains("Panel d, cut-out 1: predicted needs x and y."));
        assertTrue(problems, problems.contains("Panel d, cut-out 1: uncertaintyPixels must be 0 or more."));
        bad.panels.remove(unknown); // JSON cannot hold its NaN
        bad.write(file);
        try {
            Board.read(file);
            fail("a board with problems is not read");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("used twice"));
        }
    }

    /** Marks are kept beside the board with the panel they were made on; a changed panel shows its mark as out of date. */
    @Test public void marksKeepThePanelTheyWereMadeOn() throws Exception {
        File boardFile = new File(temporary.getRoot(), "night" + Board.SUFFIX);
        File reviewFile = Board.reviewFile(boardFile);
        assertEquals("night.review.json", reviewFile.getName());
        assertTrue(BoardReview.read(reviewFile).marks.isEmpty());

        Board.Panel panel = blink("FM1", "s", "1", 5, 5);
        BoardReview review = new BoardReview();
        review.set(panel, BoardReview.REAL, "  moves with the stars fixed  ");
        review.write(reviewFile);
        BoardReview read = BoardReview.read(reviewFile);
        BoardReview.Mark mark = read.marks.get("FM1");
        assertEquals(BoardReview.REAL, mark.mark);
        assertEquals("moves with the stars fixed", mark.comment);
        assertEquals("Panel FM1", mark.panelTitle);
        assertFalse(BoardReview.outOfDate(mark, panel));
        panel.blink.cutouts.getFirst().x = 6;
        assertTrue("the agent moved the cut-out after the mark", BoardReview.outOfDate(mark, panel));

        read.set(panel, null, "only a comment");
        assertNull(read.marks.get("FM1").mark);
        read.set(panel, null, " ");
        assertFalse("no mark and no comment removes the entry", read.marks.containsKey("FM1"));
        try {
            read.set(panel, "maybe", null);
            fail("only real, artefact and unsure are marks");
        } catch (IllegalArgumentException expected) {
            // expected
        }

        // Places are kept per cut-out, replaced by a new one, and outlive a cleared mark.
        BoardReview.Position first = new BoardReview.Position();
        first.frame = "frame_000002.fit";
        first.x = 12.5;
        first.y = 7.25;
        first.centroid = true;
        first.snr = 9.1;
        read.setPosition(panel, 3, first);
        BoardReview.Position other = new BoardReview.Position();
        other.x = 1;
        read.setPosition(panel, 1, other);
        BoardReview.Position again = new BoardReview.Position();
        again.x = 13;
        read.setPosition(panel, 3, again);
        assertEquals(List.of(1, 3), read.marks.get("FM1").positions.stream().map(q -> q.cutout).toList());
        assertEquals(13, read.position(panel, 3).x, 0);
        read.set(panel, BoardReview.REAL, null);
        read.set(panel, null, null);
        assertTrue("a cleared mark keeps the places", read.marks.containsKey("FM1"));
        read.write(reviewFile);
        assertEquals(13, BoardReview.read(reviewFile).position(panel, 3).x, 0);
        read.setPosition(panel, 1, null);
        read.setPosition(panel, 3, null);
        assertFalse("nothing left removes the entry", read.marks.containsKey("FM1"));
    }

    /**
     * Session names are relative to the workspace above the board; a frame is found by number or name in the
     * session's prepared frames, and a missing session or frame is named.
     */
    @Test public void framesAreFoundBySessionAndFrame() throws Exception {
        File root = temporary.newFolder("survey");
        Files.writeString(new File(root, BoardFrames.WORKSPACE_FILE).toPath(), "{}");
        File night = new File(root, "night1");
        frame(night, "frame_000001.fit", 40, 30);
        frame(night, "frame_000002.fit", 41, 30);
        File boards = new File(root, "boards");
        assertTrue(boards.mkdir());
        File boardFile = new File(boards, "b" + Board.SUFFIX);
        Board board = new Board();
        assertEquals(root.getAbsoluteFile(), BoardFrames.base(boardFile, board));
        board.workspace = "..";
        assertEquals(new File(boards, "..").getAbsoluteFile(), BoardFrames.base(boardFile, board).getAbsoluteFile());

        File folder = BoardFrames.framesFolder(root, "night1");
        assertEquals("frame_000002.fit", BoardFrames.frame(folder, "2").getName());
        assertEquals("frame_000001.fit", BoardFrames.frame(folder, "frame_000001.fit").getName());
        assertEquals(List.of(100, 80), List.of(BoardFrames.dimensions(BoardFrames.frame(folder, "1"))[0], BoardFrames.dimensions(BoardFrames.frame(folder, "1"))[1]));
        expectProblem(() -> BoardFrames.frame(folder, "3"), "not among the 2 frames");
        expectProblem(() -> BoardFrames.framesFolder(root, "night2"), "No session folder night2");
        assertTrue(new File(root, "raw").mkdir());
        Files.writeString(new File(root, "raw/img.fits").toPath(), "");
        expectProblem(() -> BoardFrames.framesFolder(root, "raw"), "no prepared frames");
    }

    /**
     * A cut-out puts the given pixel at its middle with the first row at the bottom, and gives the centre in image
     * coordinates to the half pixel; the bright pixel is the brightest of the image.
     */
    @Test public void aCutOutIsCentredWhereTheObjectIs() throws Exception {
        File root = temporary.newFolder("ws");
        File night = new File(root, "night1");
        frame(night, "frame_000001.fit", 40, 30);
        Board.Blink blink = new Board.Blink();
        blink.size = 16;
        Board.Cutout c = blink("x", "night1", "1", 40.3, 30).blink.cutouts.getFirst();
        BoardFrames.Shown shown = BoardFrames.show(root, blink, c);
        BufferedImage image = shown.image(Cutouts.Stretch.FIXED);
        assertEquals(16, image.getWidth());
        int[] brightest = brightest(image);
        assertEquals(8, brightest[0]);
        assertEquals(16 - 1 - 8, brightest[1]);
        assertEquals(8 + 0.3 + 0.5, shown.centreX(), 1e-9);
        assertEquals(7 + 0.5, shown.centreY(), 1e-9);
        assertNull(shown.position());
        assertTrue(Double.isNaN(shown.predictedX()) && Double.isNaN(shown.uncertaintyPixels()));

        // A place found keeps the prediction, in the same image coordinates: 3 px right of and 2 px above the centre.
        c.position = Board.RECOVERED;
        c.predicted = new Board.Point(43.3, 32);
        c.uncertaintyPixels = 12.5;
        BoardFrames.Shown found = BoardFrames.show(root, blink, c);
        assertEquals(Board.RECOVERED, found.position());
        assertEquals(found.centreX() + 3, found.predictedX(), 1e-9);
        assertEquals(found.centreY() - 2, found.predictedY(), 1e-9);
        assertEquals(12.5, found.uncertaintyPixels(), 0);
        c.position = null;
        c.predicted = null;
        c.uncertaintyPixels = null;

        // A click a pixel and a half off the bright pixel measures it; frame and image places convert both ways.
        assertEquals(4, shown.starWidth(), 0);
        double[] bright = shown.toImage(40, 30);
        assertArrayEquals(new double[]{40, 30}, shown.toFrame(bright[0], bright[1]), 1e-9);
        BoardFrames.Measured m = shown.measure(bright[0] + 1.5, bright[1] - 1);
        assertTrue(m.centroid());
        assertEquals(40, m.x(), 0.05);
        assertEquals(30, m.y(), 0.05);
        assertTrue(m.snr() > 10);
        // A click on empty sky keeps the click.
        BoardFrames.Measured empty = shown.measure(2.5, 2.5);
        assertFalse(empty.centroid());
        assertArrayEquals(shown.toFrame(2.5, 2.5), new double[]{empty.x(), empty.y()}, 1e-9);

        // A stack along a path that moves one pixel a frame adds the object up at the middle.
        frame(night, "frame_000002.fit", 41, 31);
        frame(night, "frame_000003.fit", 42, 32);
        Board.Cutout stacked = blink("s", "night1", "2", 41, 31).blink.cutouts.getFirst();
        stacked.stack = List.of(new Board.StackFrame("1", 40, 30), new Board.StackFrame("frame_000002.fit", 41, 31), new Board.StackFrame("3", 42, 32));
        int[] centre = brightest(BoardFrames.show(root, blink, stacked).image(Cutouts.Stretch.FIXED));
        assertEquals(List.of(8, 7), List.of(centre[0], centre[1]));
        Board.Panel bad = blink("t", "night1", "1", 1, 1);
        bad.blink.cutouts.getFirst().stack = List.of(new Board.StackFrame("", 1, 1));
        Board withBad = new Board();
        withBad.panels.add(bad);
        assertTrue(withBad.problems().toString(), withBad.problems().contains("Panel t, cut-out 1, stack frame 1 needs a frame, x and y."));

        // Near the edge, what lies outside the frame is black.
        c.x = 2;
        c.y = 2;
        BufferedImage edge = BoardFrames.show(root, blink, c).image(Cutouts.Stretch.FIXED);
        assertEquals(0, edge.getRaster().getSample(0, 15, 0));
    }

    /**
     * The fixed stretch runs from 2σ below to 8σ above the cut-out's sky in a straight line; other points move with
     * the sky's σ, and an asinh strength draws faint light near the sky brighter while keeping black and white.
     */
    @Test public void aCutOutIsStretchedFromItsOwnSky() {
        float[][] tile = new float[8][8];
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) tile[y][x] = 100 + ((x + y) % 2 == 0 ? -10 : 10);
        Cutouts.Levels levels = Cutouts.Levels.of(tile);
        assertEquals(110, levels.median(), 0);
        assertEquals(1.4826f * 20, levels.sigma(), 1e-3);
        float sigma = levels.sigma();
        tile[1][1] = 110 + sigma;
        tile[2][2] = 110 + 7 * sigma;
        tile[3][3] = 110 + 50 * sigma;
        tile[4][4] = Float.NaN;
        BufferedImage fixed = Cutouts.render(tile, levels, Cutouts.Stretch.FIXED);
        assertEquals(3 / 10.0 * 255, grey(fixed, 1, 1), 1);
        assertEquals(9 / 10.0 * 255, grey(fixed, 2, 2), 1);
        assertEquals(255, grey(fixed, 3, 3));
        assertEquals(0, grey(fixed, 4, 4));

        BufferedImage wide = Cutouts.render(tile, levels, new Cutouts.Stretch(0, 100, 0));
        assertEquals(255 / 100.0, grey(wide, 1, 1), 1);
        assertEquals(50 * 255 / 100.0, grey(wide, 3, 3), 1);
        BufferedImage asinh = Cutouts.render(tile, levels, new Cutouts.Stretch(0, 100, 50));
        assertTrue(grey(asinh, 1, 1) > 5 * grey(wide, 1, 1));
        assertEquals(DisplayStretch.asinhCurve(0.5, 50) * 255, grey(asinh, 3, 3), 1);
        assertEquals(0, grey(asinh, 4, 4));
    }

    /** The grey level of a tile pixel, whose first row is drawn at the bottom. */
    private static int grey(BufferedImage image, int x, int tileY) {
        return image.getRaster().getSample(x, image.getHeight() - 1 - tileY, 0);
    }

    private static int[] brightest(BufferedImage image) {
        int best = -1, bx = -1, by = -1;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int v = image.getRaster().getSample(x, y, 0);
            if (v > best) { best = v; bx = x; by = y; }
        }
        return new int[]{bx, by};
    }

    /** A 100×80 unsigned 16-bit frame with noise around 1000 and one bright pixel. */
    private static void frame(File folder, String name, int x, int y) throws Exception {
        assertTrue(folder.isDirectory() || folder.mkdirs());
        short[][] pixels = new short[80][100];
        java.util.Random random = new java.util.Random(name.hashCode());
        for (short[] row : pixels) for (int i = 0; i < row.length; i++) row[i] = (short) (1000 + random.nextInt(20) - 32768);
        pixels[y][x] = (short) (30000 - 32768);
        try (Fits fits = new Fits()) {
            var hdu = Fits.makeHDU(pixels);
            hdu.getHeader().addValue("BZERO", 32768, null);
            fits.addHDU(hdu);
            fits.write(new File(folder, name));
        }
    }

    private interface Step { void run() throws Exception; }

    private static void expectProblem(Step step, String text) throws Exception {
        try {
            step.run();
            fail("expected a problem with " + text);
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(text));
        }
    }
}
