package eu.startales.spacepixels.evidence;

import org.junit.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Frames held as the report holds them: values offset by 32768, frames chosen by index, edges hidden; and their row order on screen. */
public class ArrayFramesTest {
    @Test
    public void cutsReadTheChosenFramesValuesAndHideTheEdges() {
        short[][] zero = new short[100][100], other = new short[100][100];
        for (short[] row : other) java.util.Arrays.fill(row, (short) (1000 - 32768));
        ArrayFrames frames = new ArrayFrames(List.of(zero, other), List.of(1, 0));
        float[][] tile = frames.cuts(0, List.of(new int[]{50, 50}), 5).getFirst();
        assertEquals(1000, tile[2][2], 0);
        assertEquals(32768, frames.cuts(1, List.of(new int[]{50, 50}), 5).getFirst()[2][2], 0);
        float[][] edge = frames.cuts(0, List.of(new int[]{21, 50}), 5).getFirst();
        assertTrue("frame column 19", Float.isNaN(edge[2][0]));
        assertEquals("frame column 20", 1000, edge[2][1], 0);
    }

    @Test
    public void theReportsRowOrderPutsTheFirstRowAtTheTop() {
        float[][] stack = new float[MotionStacks.TILE][MotionStacks.TILE];
        for (int x = 0; x < MotionStacks.TILE; x++) {
            stack[0][x] = 1000; // a bright first row
            for (int y = 1; y < MotionStacks.TILE; y++) stack[y][x] = (y * 7 + x * 3) % 11;
        }
        BufferedImage fitsOrder = EvidencePictures.tile(stack, 1, false, null, false);
        BufferedImage reportOrder = EvidencePictures.tile(stack, 1, false, null, true);
        int last = MotionStacks.TILE - 1;
        assertEquals("FITS order: first row at the bottom", 255, fitsOrder.getRGB(5, last) & 0xFF);
        assertEquals("report order: first row at the top", 255, reportOrder.getRGB(5, 0) & 0xFF);
    }
}
