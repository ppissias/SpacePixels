package eu.startales.spacepixels.detection;

import io.github.ppissias.jtransient.core.DataArea;
import nom.tam.fits.Fits;
import nom.tam.fits.FitsFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.awt.Color;
import java.io.File;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The faint-mover speed pictures: stars found, paths laid out, placed clear of stars and drawn. */
public class FaintMoverMotionPicturesTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final Color ORANGE = new Color(255, 160, 40);

    /** A 16-bit frame (stored values shifted by 32768) with sky 1000 ± 10 ADU and stars of 3 px width at the given places. */
    private static short[][] frame(int width, int height, int[][] stars, double peak) {
        Random random = new Random(7);
        short[][] pixels = new short[height][width];
        double sigma = 3 / 2.3548;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double value = 1000 + 10 * random.nextGaussian();
                for (int[] s : stars) {
                    double d2 = (x - s[0]) * (x - s[0]) + (y - s[1]) * (y - s[1]);
                    if (d2 < 100) value += peak * Math.exp(-d2 / (2 * sigma * sigma));
                }
                pixels[y][x] = (short) Math.round(value - 32768);
            }
        }
        return pixels;
    }

    private static int[][] grid(int width, int height, int step) {
        List<int[]> stars = new java.util.ArrayList<>();
        for (int y = step / 2; y < height; y += step) {
            for (int x = step / 2; x < width; x += step) stars.add(new int[]{x, y});
        }
        return stars.toArray(int[][]::new);
    }

    /** Every placed star is found, covers its centre, and the sky between them stays uncovered. */
    @Test
    public void starsAreFoundAndCovered() {
        int[][] stars = grid(400, 300, 50);
        FaintMoverMotionPictures.Sky sky = FaintMoverMotionPictures.of(frame(400, 300, stars, 400));
        assertEquals(stars.length, sky.stars);
        assertEquals(10, sky.noise, 1.5);
        for (int[] s : stars) assertTrue(sky.covered(s[0], s[1]));
        assertFalse(sky.covered(25 + 12, 25 + 12));
        int coveredSky = 0;
        for (int y = 0; y < 300; y++) for (int x = 0; x < 400; x++) if (sky.covered(x, y)) coveredSky++;
        assertTrue("stars cover a small share of the frame: " + coveredSky, coveredSky < 0.1 * 400 * 300);
        assertEquals("the stars in a 100 px square", 4, sky.starsIn(0, 0, 100, 100));
    }

    /** One piece per frame, as long as one exposure's trail and centred on the frame's middle time. */
    @Test
    public void theFirstFramesArePiecesAlongTheMotion() {
        double[] minutes = {0, 2, 4, 6, 8, 10, 12};
        var layout = FaintMoverMotionPictures.frames(List.of(new FaintMoverMotionPictures.Motion(3, ORANGE)), minutes, 1, 3);
        var pieces = layout.paths().get(0).pieces();
        assertEquals(FaintMoverMotionPictures.FRAMES_SHOWN, pieces.size());
        assertEquals(-1.5, pieces.get(0)[0], 1e-9);
        assertEquals(1.5, pieces.get(0)[1], 1e-9);
        assertEquals(22.5, pieces.get(4)[0], 1e-9);
        assertEquals(25.5, pieces.get(4)[1], 1e-9);
        assertEquals(27, layout.length(), 1e-9);
        var noExposure = FaintMoverMotionPictures.frames(List.of(new FaintMoverMotionPictures.Motion(3, ORANGE)), minutes, Double.NaN, 3);
        assertEquals("without exposure times each frame is a point", 0, noExposure.paths().get(0).pieces().get(1)[1]
                - noExposure.paths().get(0).pieces().get(1)[0], 1e-9);
    }

    /** The frame-by-frame and slowest paths find a crop with stars and a corridor clear of them. */
    @Test
    public void aClearPathIsFoundBetweenStars() {
        FaintMoverMotionPictures.Sky sky = FaintMoverMotionPictures.of(frame(400, 300, grid(400, 300, 40), 400));
        var layout = FaintMoverMotionPictures.frames(List.of(new FaintMoverMotionPictures.Motion(1.5, ORANGE),
                new FaintMoverMotionPictures.Motion(4, Color.MAGENTA)), new double[]{0, 2, 4, 6, 8}, 1, 3);
        var picture = FaintMoverMotionPictures.draw(sky, layout, 180, () -> false);
        var placement = picture.placement();
        assertTrue(placement.clear());
        assertTrue("stars to compare with: " + placement.stars(), placement.stars() >= FaintMoverMotionPictures.MIN_STARS);
        assertEquals(180, picture.image().getWidth());
        assertEquals(180.0 / placement.side(), picture.scale(), 1e-9);

        var slow = FaintMoverMotionPictures.slowest(6, Color.CYAN, 3);
        var slowPicture = FaintMoverMotionPictures.draw(sky, slow, 180, () -> false);
        assertTrue(slowPicture.placement().clear());
        assertTrue(slowPicture.placement().stars() >= FaintMoverMotionPictures.MIN_STARS);
        assertTrue("a short path is enlarged, at most " + FaintMoverMotionPictures.MAX_ZOOM + "×",
                slowPicture.scale() > 1 && slowPicture.scale() <= FaintMoverMotionPictures.MAX_ZOOM + 1e-9);
        boolean coloured = false;
        for (int y = 0; y < 180 && !coloured; y++) {
            for (int x = 0; x < 180; x++) {
                int rgb = slowPicture.image().getRGB(x, y);
                if (((rgb >> 16) & 0xff) < 40 && (rgb & 0xff) > 200) {
                    coloured = true;
                    break;
                }
            }
        }
        assertTrue("the path is drawn in its colour", coloured);
    }

    /** In a field with stars everywhere no corridor is clear: the picture says so rather than failing. */
    @Test
    public void aCrowdedFieldGivesThePathCrossingFewestStars() {
        FaintMoverMotionPictures.Sky sky = FaintMoverMotionPictures.of(frame(200, 200, grid(200, 200, 6), 400));
        var layout = FaintMoverMotionPictures.slowest(30, Color.CYAN, 3);
        var picture = FaintMoverMotionPictures.draw(sky, layout, 120, () -> false);
        assertFalse(picture.placement().clear());
    }

    /** The whole-session path may cross stars; longer than the frame's diagonal, it runs off the frame. */
    @Test
    public void theSessionPathMayCrossStarsAndRunOffTheFrame() {
        FaintMoverMotionPictures.Sky sky = FaintMoverMotionPictures.of(frame(400, 300, grid(400, 300, 40), 400));
        var motions = List.of(new FaintMoverMotionPictures.Motion(1, ORANGE));
        var inside = FaintMoverMotionPictures.placeAcross(sky, FaintMoverMotionPictures.session(motions, 200, 3), 180);
        assertFalse(inside.offFrame());
        assertEquals("along the longer side", 0, inside.degrees(), 1e-9);
        assertEquals(200 / 0.75, inside.side(), 1e-9);
        var outside = FaintMoverMotionPictures.placeAcross(sky, FaintMoverMotionPictures.session(motions, 2000, 3), 180);
        assertTrue(outside.offFrame());
        assertEquals("the whole frame", 400, outside.side(), 1e-9);
    }

    /** A frame is read from FITS; registration fill has no data. */
    @Test
    public void aFrameIsReadWithItsFillLeftOut() throws Exception {
        short[][] pixels = frame(120, 80, grid(120, 80, 40), 400);
        for (int y = 0; y < 80; y++) for (int x = 0; x < 10; x++) pixels[y][x] = (short) (DataArea.FILL_THRESHOLD - 1);
        File file = temporary.newFile("frame.fit");
        try (Fits fits = new Fits()) {
            fits.addHDU(FitsFactory.hduFactory(pixels));
            fits.write(file);
        }
        FaintMoverMotionPictures.Sky sky = FaintMoverMotionPictures.read(file);
        assertEquals(120, sky.width());
        assertEquals(80, sky.height());
        assertTrue(Float.isNaN(sky.value(5, 40)));
        assertEquals(pixels[40][60] + 32768, sky.value(60, 40), 0);
        assertTrue("no data counts as covered", sky.covered(5, 40));
    }
}
