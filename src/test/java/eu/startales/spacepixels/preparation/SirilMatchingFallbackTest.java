package eu.startales.spacepixels.preparation;

import nom.tam.fits.Fits;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * F44: only frames Siril's log skipped for star matching are registered by SpacePixels, onto Siril's reference, into
 * Siril's own registered file, with the homography added to Siril's in Siril's row order.
 */
public class SirilMatchingFallbackTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private static final int W = 600, H = 500;

    @Test public void readsTheFramesSkippedForStarMatching() {
        String log = "log: Trial #1: After sequence analysis, we are choosing image 2 as new reference for registration\n"
                + "log: Cannot perform star matching: try #3. Image 3 skipped\n"
                + "log: Not enough star pairs (2): Image 5 skipped\n"
                + "log: Image 7 skipped: too few stars\n";
        assertEquals(Set.of(3, 5), SirilMatchingFallback.skipped(log));
    }

    @Test public void registersASkippedFrameOntoSirilsReference() throws Exception {
        Path folder = temporary.newFolder("lights").toPath();
        double[][] stars = stars(400, new Random(1));
        double dx = 6.4, dy = -3.2;
        write(folder.resolve("lights_00001.fit"), render(stars, 0, 0, new Random(2)));
        write(folder.resolve("lights_00002.fit"), render(stars, -dx, -dy, new Random(3)));
        write(folder.resolve("lights_00003.fit"), render(stars, 1, 1, new Random(4)));
        Map<Integer, double[]> registration = new HashMap<>();
        registration.put(1, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1});
        // Image 4 was skipped in Siril's first trial of a reference and registered in its second.
        write(folder.resolve("lights_00004.fit"), render(stars, 2, 2, new Random(5)));
        write(folder.resolve("r_lights_00004.fit"), render(stars, 0, 0, new Random(6)));
        String log = "log: Cannot perform star matching: try #3. Image 2 skipped\nlog: Image 3 skipped: too few stars\n"
                + "log: Cannot perform star matching: try #3. Image 4 skipped\n";
        StringBuilder details = new StringBuilder();

        List<SirilMatchingFallback.Recovered> recovered = SirilMatchingFallback.recover(folder, "lights", log, registration, details::append);

        assertEquals(details.toString(), 1, recovered.size());
        assertTrue(details.toString(), details.toString().startsWith("Siril skipped 1 frames"));
        assertEquals(2, recovered.get(0).image());
        assertTrue(Files.isRegularFile(folder.resolve("r_lights_00002.fit")));
        assertFalse("skipped for another reason: not tried", Files.exists(folder.resolve("r_lights_00003.fit")));
        // Siril's rows are counted from the top: the shift's row component turns over.
        double[] siril = registration.get(2);
        assertEquals(dx, siril[2], 0.05);
        assertEquals(-dy, siril[5], 0.05);
        try (Fits fits = new Fits(folder.resolve("r_lights_00002.fit").toFile())) {
            float[][] pixels = (float[][]) fits.readHDU().getKernel();
            assertEquals(H, pixels.length);
            assertTrue(fits.getHDU(0).getHeader().containsKey("DATE-OBS"));
        }
    }

    private static double[][] stars(int n, Random random) {
        double[][] stars = new double[n][3];
        for (double[] star : stars) {
            star[0] = 15 + random.nextDouble() * (W - 30);
            star[1] = 15 + random.nextDouble() * (H - 30);
            star[2] = 0.005 + 0.12 * Math.pow(random.nextDouble(), 3);
        }
        return stars;
    }

    /** Gaussian stars (FWHM 3 px) on a sky of 0.015 with noise, as Siril's 0-to-1 floats, moved by (ox, oy). */
    private static float[][] render(double[][] stars, double ox, double oy, Random random) {
        double sigma = 3 / 2.3548;
        float[][] image = new float[H][W];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) image[y][x] = (float) (0.015 + random.nextGaussian() * 0.00015);
        for (double[] star : stars) {
            double sx = star[0] + ox, sy = star[1] + oy;
            for (int y = (int) sy - 8; y <= (int) sy + 8; y++) {
                for (int x = (int) sx - 8; x <= (int) sx + 8; x++) {
                    if (x < 0 || y < 0 || x >= W || y >= H) continue;
                    double r2 = (x - sx) * (x - sx) + (y - sy) * (y - sy);
                    image[y][x] += (float) (star[2] * Math.exp(-r2 / (2 * sigma * sigma)));
                }
            }
        }
        return image;
    }

    private static void write(Path path, float[][] pixels) throws Exception {
        try (Fits fits = new Fits()) {
            var hdu = Fits.makeHDU(pixels);
            hdu.getHeader().addValue("DATE-OBS", "2021-05-07T03:48:40", null);
            fits.addHDU(hdu);
            fits.write(path.toFile());
        }
    }
}
