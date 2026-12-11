package eu.startales.spacepixels.evidence;

import org.junit.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The evidence pictures: two ticks that leave the object clear, the three stacks side by side, the panel and strip of
 * several nights, and captioned animation steps with the mark at the object.
 */
public class EvidencePicturesTest {
    private static EvidencePictures.Night night(boolean slow) throws Exception {
        SyntheticFrames frames = slow ? new SyntheticFrames(9, 150, 145, 1, 0, 20) : new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Trio trio = MotionStacks.trio(frames, frames.path(), 3.5);
        return new EvidencePictures.Night("2024-10-31/11-01", "23:10–04:55 UTC", "9 frames", "r", "N4", trio, 0.263,
                new double[]{0, 1}, new double[]{-1, 0});
    }

    @Test
    public void ticksComeFromTheLeftAndAboveAndLeaveTheObjectClear() {
        BufferedImage image = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        TickMarks.draw(g, 50, 50, 1);
        g.dispose();
        int white = Color.WHITE.getRGB();
        assertEquals("left tick", white, image.getRGB(38, 50));
        assertEquals("upper tick", white, image.getRGB(50, 38));
        assertTrue("object clear", image.getRGB(50, 50) != white && image.getRGB(46, 50) != white);
        assertTrue("nothing to the right or below", image.getRGB(62, 50) != white && image.getRGB(50, 62) != white);
    }

    @Test
    public void theThreeStacksSitSideBySideWithTheMarkAtTheObject() throws Exception {
        BufferedImage trio = EvidencePictures.trio(night(false), 2);
        int side = MotionStacks.TILE * 2;
        assertTrue(trio.getWidth() >= 3 * side && trio.getWidth() < 3 * side + 40);
        assertTrue(count(trio, EvidencePictures.MARK) > 0);
        BufferedImage tile = EvidencePictures.tile(night(false).trio().motion(), 3, true, night(false));
        assertEquals(MotionStacks.TILE * 3, tile.getWidth());
        assertTrue(count(tile, EvidencePictures.MARK) > 20);
    }

    @Test
    public void panelAndStripHaveARowOrColumnPerNight() throws Exception {
        List<EvidencePictures.Night> nights = List.of(night(false), night(true));
        BufferedImage panel = EvidencePictures.panel(nights);
        BufferedImage strip = EvidencePictures.strip(nights);
        BufferedImage one = EvidencePictures.panel(List.of(night(false)));
        assertTrue(panel.getHeight() > one.getHeight() + MotionStacks.TILE * 3);
        assertTrue(strip.getWidth() > 2 * MotionStacks.TILE * 3);
    }

    @Test
    public void animationStepsAreCaptionedAndMarked() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Steps steps = MotionStacks.steps(frames, frames.path(), 3.5);
        BufferedImage first = EvidencePictures.step(steps, 0, List.of("A01", "step 1", "9 frames"), night(false));
        BufferedImage last = EvidencePictures.step(steps, steps.steps().size() - 1, List.of("A01", "step 7", "9 frames"), night(false));
        assertEquals(first.getWidth(), last.getWidth());
        assertEquals(first.getHeight(), last.getHeight());
        assertTrue(first.getHeight() > first.getWidth());
        assertTrue(count(first, EvidencePictures.MARK) > 20);
    }

    private static int count(BufferedImage image, Color colour) {
        int n = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) if ((image.getRGB(x, y) & 0xFFFFFF) == (colour.getRGB() & 0xFFFFFF)) n++;
        }
        return n;
    }
}
