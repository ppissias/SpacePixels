package eu.startales.spacepixels.preparation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The per-image registration Siril writes into a sequence file ({@code <name>_.seq}): for each image, the homography
 * that maps its pixels onto the reference image's. Siril counts rows from the top of the image; {@link #toFits}
 * converts a homography to FITS pixel coordinates (0-based, rows from the bottom), checked against the frames' own
 * plate solutions to better than 0.1 px on DECam frames.
 */
public final class SirilRegistration {
    /** Stateless parser. */
    private SirilRegistration() { }

    /**
     * The homographies of a sequence file by 1-based image number (the number in the image's file name), as Siril
     * stores them: row-major 3x3, image pixel to reference pixel, rows counted from the top. Images without
     * registration data are absent. An unreadable or unknown layout gives an empty map.
     */
    public static Map<Integer, double[]> read(Path sequenceFile) throws IOException {
        Map<Integer, double[]> homographies = new HashMap<>();
        if (sequenceFile == null || !Files.isRegularFile(sequenceFile)) return homographies;
        List<String> lines = Files.readAllLines(sequenceFile, StandardCharsets.UTF_8);
        int start = 1;
        for (String line : lines) {
            if (line.startsWith("S ")) {
                // S 'name' start_index nb_images nb_selected fixed_len reference_image version ...
                String[] fields = line.substring(line.lastIndexOf('\'') + 1).trim().split("\\s+");
                try { start = Integer.parseInt(fields[0]); } catch (RuntimeException unknown) { return Map.of(); }
            }
        }
        int image = 0;
        for (String line : lines) {
            if (!line.startsWith("R0 ")) continue;
            int at = line.indexOf(" H ");
            if (at > 0) {
                String[] values = line.substring(at + 3).trim().split("\\s+");
                if (values.length == 9) {
                    double[] h = new double[9];
                    try {
                        for (int i = 0; i < 9; i++) h[i] = Double.parseDouble(values[i]);
                        if (h[8] != 0) homographies.put(start + image, h);
                    } catch (NumberFormatException unknown) {
                        return Map.of();
                    }
                }
            }
            image++;
        }
        return homographies;
    }

    /**
     * A Siril homography in FITS pixel coordinates (0-based, rows from the bottom) of images {@code height} rows
     * high: the same mapping with the row axis turned over on both sides.
     */
    public static double[] toFits(double[] siril, int height) {
        double[] flip = {1, 0, 0, 0, -1, height - 1, 0, 0, 1};
        return multiply(multiply(flip, siril), flip);
    }

    /** Row-major 3x3 product a·b. */
    private static double[] multiply(double[] a, double[] b) {
        double[] c = new double[9];
        for (int r = 0; r < 3; r++) for (int k = 0; k < 3; k++) {
            double sum = 0;
            for (int i = 0; i < 3; i++) sum += a[r * 3 + i] * b[i * 3 + k];
            c[r * 3 + k] = sum;
        }
        return c;
    }
}
