package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.board.Board;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

/**
 * The frame check after detection: a frame with far more single-frame detections than the session's usual is
 * flagged; detections along one straight line (a trail) count once; the board offers Exclude and Keep, names the
 * frames' folder and has a picture per flagged frame.
 */
public class FrameDetectionCheckTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void scatteredDetectionsFlagAFrameButATrailDoesNot() {
        Random random = new Random(3);
        List<FrameDetectionCheck.Frame> frames = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            List<double[]> points = new ArrayList<>();
            int count = i == 7 ? 60 : i % 3;
            for (int k = 0; k < count; k++) points.add(new double[]{random.nextDouble() * 2000, random.nextDouble() * 1500});
            if (i == 12) {
                // A trail broken into 25 pieces, with a pixel of scatter.
                for (int k = 0; k < 25; k++) points.add(new double[]{100 + 60 * k, 200 + 30 * k + random.nextGaussian()});
            }
            frames.add(frame(i, points));
        }
        FrameDetectionCheck.Result result = FrameDetectionCheck.judge(frames);
        assertEquals(1, result.flagged().size());
        assertEquals(7, result.flagged().get(0).index());
        FrameDetectionCheck.Frame trail = result.frames().get(12);
        assertEquals(1, trail.lines().size());
        assertEquals(25, trail.lines().get(0).points());
        assertEquals(trail.detections() - 25 + 1, trail.events());
        // Scattered detections line up only by chance, rarely and a few at a time.
        int events = result.flagged().get(0).events();
        assertTrue("events " + events, events >= 54 && events <= 60);
        assertTrue(result.summary(), result.summary().startsWith("Frame 8 produced " + events));
        assertFalse(FrameDetectionCheck.judge(frames.subList(0, 2)).any());
    }

    @Test public void boardHasExcludeAndKeepAndAPicturePerFlaggedFrame() throws Exception {
        List<FrameDetectionCheck.Frame> frames = new ArrayList<>();
        Random random = new Random(5);
        for (int i = 0; i < 6; i++) {
            List<double[]> points = new ArrayList<>();
            for (int k = 0; k < (i == 4 ? 40 : 1); k++) points.add(new double[]{random.nextDouble() * 200, random.nextDouble() * 100});
            frames.add(frame(i, points));
        }
        FrameDetectionCheck.Result result = FrameDetectionCheck.judge(frames);
        List<short[][]> pixels = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            short[][] image = new short[100][200];
            for (short[] row : image) java.util.Arrays.fill(row, (short) (1000 - 32768 + (i == 4 ? 30 : 0)));
            pixels.add(image);
        }
        File report = folder.newFolder("detections_1");
        File frameFolder = folder.newFolder("frames");
        File boardFile = FrameCheckBoard.write(report, frameFolder, result, pixels, pixels.get(0));
        assertNotNull(boardFile);
        Board board = Board.read(boardFile);
        assertEquals(List.of(Board.EXCLUDE, Board.KEEP), board.marks());
        assertEquals(frameFolder.getAbsoluteFile(), board.frameCheckFolder(boardFile).getAbsoluteFile());
        assertEquals(1, board.panels.size());
        Board.Panel panel = board.panels.get(0);
        assertEquals("f4.fit", panel.frame);
        assertTrue(new File(report, panel.picture).isFile());
        assertTrue(panel.note, panel.note.contains(result.flagged().get(0).events() + " single-frame detections"));
        assertNull("nothing flagged writes no board",
                FrameCheckBoard.write(report, frameFolder, FrameDetectionCheck.judge(frames.subList(0, 4)), pixels, null));
    }

    private static FrameDetectionCheck.Frame frame(int index, List<double[]> points) {
        List<FrameDetectionCheck.Line> lines = FrameDetectionCheck.lines(points);
        int onLines = lines.stream().mapToInt(FrameDetectionCheck.Line::points).sum();
        return new FrameDetectionCheck.Frame(index, "f" + index + ".fit", points.size(), points.size() - onLines + lines.size(),
                points, lines, Double.NaN, false);
    }
}
