package eu.startales.spacepixels.evidence;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The evidence stacks on frames with a known moving source: it is a point along the motion and gone on the stars, the
 * static sky removes the star and keeps the source, slow movers and short visits keep their stars, and the steps of
 * an animation follow the source in one fixed window.
 */
public class MotionStacksTest {
    private static final double STAR_WIDTH = 3.5;

    @Test
    public void theSourceIsAPointAlongTheMotionAndGoneOnTheStars() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Trio trio = MotionStacks.trio(frames, frames.path(), STAR_WIDTH);
        int c = MotionStacks.TILE / 2;
        assertEquals(9, trio.frames());
        assertTrue("along the motion: " + trio.motion()[c][c], trio.motion()[c][c] > 12);
        assertTrue("on the stars: " + trio.sky()[c][c], trio.sky()[c][c] < 5);
        assertNull(trio.cleanOmitted());
        assertNotNull(trio.clean());
        assertTrue("stars removed: " + trio.clean()[c][c], trio.clean()[c][c] > 12);
        assertTrue("signal-to-noise: " + trio.snr(), trio.snr() != null && trio.snr() > 10);
    }

    @Test
    public void removingTheStaticSkyLeavesOnlyTheSource() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Trio trio = MotionStacks.trio(frames, frames.path(), STAR_WIDTH);
        int c = MotionStacks.TILE / 2;
        // The middle frame's source is at (190, 149): the star is 40 right of and 31 above the centre on the stars.
        assertTrue("the star on the stars: " + trio.sky()[c + 31][c + 40], trio.sky()[c + 31][c + 40] > 100);
        double largestAway = 0;
        for (int y = 0; y < MotionStacks.TILE; y++) {
            for (int x = 0; x < MotionStacks.TILE; x++) {
                if (Math.hypot(x - c, y - c) > 6 && Float.isFinite(trio.clean()[y][x])) {
                    largestAway = Math.max(largestAway, Math.abs(trio.clean()[y][x]));
                }
            }
        }
        assertTrue("nothing but the source once the stars are removed: " + largestAway, largestAway < 6);
    }

    @Test
    public void slowMoversAndShortVisitsKeepTheirStars() throws Exception {
        SyntheticFrames slow = new SyntheticFrames(9, 150, 145, 1, 0, 20);
        MotionStacks.Trio trio = MotionStacks.trio(slow, slow.path(), STAR_WIDTH);
        assertNull(trio.clean());
        assertTrue(trio.cleanOmitted(), trio.cleanOmitted().contains("star widths"));
        SyntheticFrames shortVisit = new SyntheticFrames(2, 150, 145, 20, 0, 20);
        assertTrue(MotionStacks.trio(shortVisit, shortVisit.path(), STAR_WIDTH).cleanOmitted().contains("fewer than 3"));
    }

    @Test
    public void stacksLeaveOutEachPixelsHighestAndLowestFromFiveFrames() {
        List<float[][]> five = List.of(one(0), one(0), one(0), one(0), one(1000));
        assertEquals(0, MotionStacks.stack(five)[0][0], 1e-6);
        List<float[][]> four = List.of(one(0), one(0), one(0), one(100));
        assertEquals(25, MotionStacks.stack(four)[0][0], 1e-6);
        assertTrue(Float.isNaN(MotionStacks.stack(List.<float[][]>of(one(Float.NaN)))[0][0]));
    }

    private static float[][] one(float v) {
        return new float[][]{{v}};
    }

    @Test
    public void stepsFollowTheSourceInOneWindow() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Steps steps = MotionStacks.steps(frames, frames.path(), STAR_WIDTH);
        assertNull(steps.omitted());
        assertTrue(steps.starsRemoved());
        assertEquals(7, steps.steps().size()); // three frames in each, one frame apart
        double previousX = -1;
        for (MotionStacks.Step s : steps.steps()) {
            assertEquals(3, s.count());
            int x = (int) Math.round(s.x()), y = (int) Math.round(s.y());
            assertTrue("source at its place in step " + s.first() + ": " + s.image()[y][x], s.image()[y][x] > 12);
            assertTrue(s.x() > previousX);
            previousX = s.x();
            assertEquals(steps.window(), s.image().length);
        }
    }

    @Test
    public void stepsOfASlowMoverKeepTheStarsAndSayWhy() throws Exception {
        SyntheticFrames slow = new SyntheticFrames(5, 150, 145, 1, 0, 20);
        MotionStacks.Steps steps = MotionStacks.steps(slow, slow.path(), STAR_WIDTH);
        assertFalse(steps.starsRemoved());
        assertNotNull(steps.omitted());
        assertEquals("five frames are shown one by one", 5, steps.steps().size());
    }

    @Test
    public void aPathTooLongForOneWindowHasNoSteps() throws Exception {
        SyntheticFrames fast = new SyntheticFrames(3, 10, 145, 450, 0, 20);
        MotionStacks.Steps steps = MotionStacks.steps(fast, fast.path(), STAR_WIDTH);
        assertTrue(steps.steps().isEmpty());
        assertTrue(steps.omitted(), steps.omitted().contains("pixels"));
    }

    @Test
    public void edgesAndOutsideTheFrameAreNaN() {
        float[][] tile = new float[11][11];
        MotionStacks.maskEdge(tile, 24, 200, 400, 400); // tile column x is frame column 19 + x
        assertTrue("frame column 19", Float.isNaN(tile[5][0]));
        assertEquals("frame column 20", 0, tile[5][1], 0);
        float[][] corner = new float[11][11];
        MotionStacks.maskEdge(corner, 3, 3, 400, 400);
        assertTrue("outside the frame", Float.isNaN(corner[0][0]));
    }
}
