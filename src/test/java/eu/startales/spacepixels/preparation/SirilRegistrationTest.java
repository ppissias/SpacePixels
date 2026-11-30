package eu.startales.spacepixels.preparation;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Siril's per-image registration is read from its sequence file and turned into FITS pixel coordinates. */
public class SirilRegistrationTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** The layout Siril 1.4 writes: image numbers follow the start index; the last nine numbers are the homography. */
    @Test public void readsEachImagesHomographyByImageNumber() throws Exception {
        Path seq = temporary.getRoot().toPath().resolve("lights_.seq");
        Files.writeString(seq, String.join("\n",
                "#Siril sequence file. Contains list of images, selection, registration data and statistics",
                "#S 'sequence_name' start_index nb_images nb_selected fixed_len reference_image version variable_size fz_flag drizzle",
                "S 'lights_' 1 3 3 5 0 6 0 0 0",
                "L 1",
                "I 1 1", "I 2 1", "I 3 0",
                "R0 5.24 5.24 0.83 0 837.1 487 H 1 0 0 0 1 0 0 0 1",
                "R0 5.82 6.68 0.84 0 855.6 451 H 1.00003 3.3e-005 0.041 -4.9e-005 0.999994 26.4511 4.7e-009 -3.2e-009 1",
                "R0 0 0 0 0 0 0 H 0 0 0 0 0 0 0 0 0",
                "M0-0 8376324 8376324 829.191 817 653.066 -999999 -999999 -999999 -999999 -999999 138 56686 65535 14.8"));
        Map<Integer, double[]> h = SirilRegistration.read(seq);
        assertEquals(2, h.size());
        assertArrayEquals(new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, h.get(1), 0);
        assertEquals(26.4511, h.get(2)[5], 1e-9);
        assertTrue("An image without registration has no entry", !h.containsKey(3));
        assertTrue(SirilRegistration.read(temporary.getRoot().toPath().resolve("missing.seq")).isEmpty());
    }

    /**
     * Siril counts rows from the top: a shift of +26 rows there is -26 rows in FITS coordinates, columns unchanged,
     * whatever the image height; the identity stays the identity.
     */
    @Test public void convertsToFitsRowsCountedFromTheBottom() {
        double[] shift = {1, 0, 3.5, 0, 1, 26, 0, 0, 1};
        double[] fits = SirilRegistration.toFits(shift, 4094);
        assertArrayEquals(new double[]{1, 0, 3.5, 0, 1, -26, 0, 0, 1}, fits, 1e-9);
        assertArrayEquals(new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                SirilRegistration.toFits(new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, 100), 1e-12);
    }
}
