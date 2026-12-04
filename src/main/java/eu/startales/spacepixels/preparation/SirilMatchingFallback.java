package eu.startales.spacepixels.preparation;

import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.StarRegistration;
import io.github.ppissias.jtransient.execution.CancellationScope;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import nom.tam.fits.HeaderCard;
import nom.tam.util.Cursor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Frames Siril could not register because its star matching failed are registered by SpacePixels onto Siril's
 * reference (F44). In crowded fields Siril keeps the 2000 brightest stars of each frame, and the order of the very
 * brightest changes with the seeing, so its triangle matching fails on frames that are perfectly good; SpacePixels'
 * matching ({@link StarRegistration}) does not depend on that order.
 *
 * <p>The rule decided for it: only frames Siril's log says it skipped for star matching ("Cannot perform star matching"
 * or "Not enough star pairs") are tried, so frames Siril left out for other reasons stay out. A frame is taken only on
 * an unambiguous match: at least {@link #MIN_MATCHES} stars and {@link #MIN_SHARE} of them, a residual of at most
 * {@link #MAX_RMS_PX}, and the scale of the same camera. It is then resampled bilinearly onto the reference, as Siril's
 * {@code seqapplyreg -interp=linear} does, into Siril's own registered file, and its registration is added to Siril's.
 * Every frame taken this way is named. Whether a frame is good enough to detect on stays with quality control.</p>
 */
final class SirilMatchingFallback {
    /** The log lines of frames skipped because star matching failed, with the frame's number. */
    static final Pattern SKIPPED = Pattern.compile("(?:Cannot perform star matching|Not enough star pairs)[^\\n]*?Image (\\d+) skipped");
    static final int MIN_MATCHES = 100;
    static final double MIN_SHARE = 0.25;
    static final double MAX_RMS_PX = 0.3;
    /** Largest difference of the scale from 1: the frames come from one camera. */
    static final double MAX_SCALE_CHANGE = 0.005;
    private static final Set<String> STRUCTURAL = Set.of("SIMPLE", "BITPIX", "NAXIS", "NAXIS1", "NAXIS2", "NAXIS3",
            "EXTEND", "BZERO", "BSCALE", "XTENSION", "PCOUNT", "GCOUNT", "END");

    private SirilMatchingFallback() { }

    /** A frame registered by SpacePixels: Siril's image number, the stars that agreed and the residual. */
    record Recovered(int image, String source, int matches, int stars, double rmsPx) { }

    /** The numbers of the images Siril's {@code log} says it skipped because star matching failed. */
    static Set<Integer> skipped(String log) {
        Set<Integer> images = new TreeSet<>();
        Matcher matcher = SKIPPED.matcher(log);
        while (matcher.find()) images.add(Integer.parseInt(matcher.group(1)));
        return images;
    }

    /**
     * Registers the images of {@code sequence} (in {@code folder}, Siril's {@code <sequence>_NNNNN.fit} files) that
     * {@code log} says were skipped for star matching, and that Siril did not register in another trial of a reference,
     * onto the reference (the image whose registration in
     * {@code registration}, Siril's homographies by image number, is the identity). Each accepted one is written as
     * Siril's {@code r_<sequence>_NNNNN.fit} and its homography added to {@code registration}. {@code details} hears
     * every frame tried.
     */
    static List<Recovered> recover(Path folder, String sequence, String log, Map<Integer, double[]> registration,
                                   Consumer<String> details) throws Exception {
        // Siril logs the frames it skips in each of its trials of a reference: only those it did not register in the end.
        Set<Integer> skipped = new TreeSet<>();
        for (int image : skipped(log)) {
            Path source = file(folder, sequence, image);
            if (Files.isRegularFile(source) && !Files.exists(folder.resolve("r_" + source.getFileName()))) skipped.add(image);
        }
        List<Recovered> recovered = new ArrayList<>();
        if (skipped.isEmpty()) return recovered;
        Integer reference = null;
        for (Map.Entry<Integer, double[]> entry : registration.entrySet()) {
            if (identity(entry.getValue())) {
                reference = entry.getKey();
                break;
            }
        }
        if (reference == null) {
            details.accept("Siril skipped " + skipped.size() + " frames for star matching; its reference could not be found, so "
                    + "SpacePixels did not register them.\n");
            return recovered;
        }
        DetectionConfig config = new DetectionConfig();
        Image referenceImage = read(file(folder, sequence, reference));
        StarRegistration.Stars referenceStars = StarRegistration.find(referenceImage.shorts(), config);
        int height = referenceImage.pixels().length;
        details.accept(String.format(Locale.ROOT, "Siril skipped %d frames because its star matching failed; SpacePixels "
                + "registers them on Siril's reference (image %d, %d stars).%n", skipped.size(), reference, referenceStars.size()));
        for (int image : skipped) {
            CancellationScope.check();
            Path source = file(folder, sequence, image);
            Path output = folder.resolve("r_" + source.getFileName());
            Image frame = read(source);
            if (frame.pixels().length != height || frame.pixels()[0].length != referenceImage.pixels()[0].length) {
                details.accept("Image " + image + ": a different size than the reference; left out.\n");
                continue;
            }
            StarRegistration.Stars stars = StarRegistration.find(frame.shorts(), config);
            StarRegistration.Result match = StarRegistration.register(referenceStars, stars);
            boolean accepted = match.accepted(MIN_MATCHES, MIN_SHARE, MAX_RMS_PX) && Math.abs(match.scale() - 1) <= MAX_SCALE_CHANGE;
            details.accept(String.format(Locale.ROOT, "Image %d: %d of %d stars matched (%.0f %%), residual %.3f px, scale %.5f: %s%n",
                    image, match.matches(), stars.size(), 100 * match.matchedShare(), match.rmsPx(), match.scale(),
                    accepted ? "registered by SpacePixels" : "left out (not an unambiguous match)"));
            if (!accepted) continue;
            float[][] resampled = resample(frame.pixels(), StarAlignment.invert(match.map()), referenceImage.pixels()[0].length, height);
            write(resampled, frame.header(), output);
            // Siril's registration counts rows from the top; turning the row axis over is its own inverse.
            registration.put(image, SirilRegistration.toFits(match.map(), height));
            recovered.add(new Recovered(image, source.getFileName().toString(), match.matches(), stars.size(), match.rmsPx()));
        }
        return recovered;
    }

    private static boolean identity(double[] h) {
        double[] one = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        for (int i = 0; i < 9; i++) if (Math.abs(h[i] / h[8] - one[i]) > 1e-9) return false;
        return true;
    }

    private static Path file(Path folder, String sequence, int image) {
        return folder.resolve(String.format(Locale.ROOT, "%s_%05d.fit", sequence, image));
    }

    /** A Siril frame (16-bit or 32-bit): its header, its pixels (0 to 1) and the same as 16-bit values for the star finder. */
    private record Image(Header header, float[][] pixels) {
        short[][] shorts() {
            short[][] out = new short[pixels.length][pixels[0].length];
            for (int y = 0; y < pixels.length; y++) {
                for (int x = 0; x < pixels[y].length; x++) {
                    double value = Math.max(0, Math.min(65535, Math.round(pixels[y][x] * 65535.0)));
                    out[y][x] = (short) (value - 32768);
                }
            }
            return out;
        }
    }

    private static Image read(Path path) throws IOException {
        try (Fits fits = new Fits(path.toFile())) {
            BasicHDU<?> hdu = eu.startales.spacepixels.fits.FitsInput.getImageHDU(fits);
            Object kernel = hdu == null ? null : hdu.getKernel();
            if (kernel instanceof float[][] pixels) return new Image(hdu.getHeader(), pixels);
            if (kernel instanceof short[][] stored) {
                // Siril converts 16-bit input as it is (registration then writes 32-bit): its 0-to-1 scale is value / 65535.
                double zero = hdu.getHeader().getDoubleValue("BZERO", 0), scale = hdu.getHeader().getDoubleValue("BSCALE", 1);
                float[][] pixels = new float[stored.length][stored[0].length];
                for (int y = 0; y < stored.length; y++) {
                    for (int x = 0; x < stored[y].length; x++) pixels[y][x] = (float) ((stored[y][x] * scale + zero) / 65535.0);
                }
                return new Image(hdu.getHeader(), pixels);
            }
            throw new IOException("Not a monochrome Siril frame: " + path.getFileName());
        } catch (nom.tam.fits.FitsException failure) {
            throw new IOException("Cannot read " + path.getFileName() + ": " + failure.getMessage(), failure);
        }
    }

    /** Bilinear resampling through {@code inverse} (reference pixel to frame pixel); 0 outside the frame. */
    static float[][] resample(float[][] pixels, double[] inverse, int width, int height) {
        int sourceHeight = pixels.length, sourceWidth = pixels[0].length;
        float[][] out = new float[height][width];
        for (int y = 0; y < height; y++) {
            if ((y & 63) == 0) CancellationScope.check();
            for (int x = 0; x < width; x++) {
                double z = inverse[6] * x + inverse[7] * y + inverse[8];
                double fx = (inverse[0] * x + inverse[1] * y + inverse[2]) / z;
                double fy = (inverse[3] * x + inverse[4] * y + inverse[5]) / z;
                if (fx < 0 || fy < 0 || fx > sourceWidth - 1 || fy > sourceHeight - 1) continue;
                int x0 = Math.min((int) fx, sourceWidth - 2), y0 = Math.min((int) fy, sourceHeight - 2);
                double ax = fx - x0, ay = fy - y0;
                double value = (pixels[y0][x0] * (1 - ax) + pixels[y0][x0 + 1] * ax) * (1 - ay)
                        + (pixels[y0 + 1][x0] * (1 - ax) + pixels[y0 + 1][x0 + 1] * ax) * ay;
                out[y][x] = (float) value;
            }
        }
        return out;
    }

    private static void write(float[][] pixels, Header source, Path output) throws Exception {
        BasicHDU<?> hdu = Fits.makeHDU(pixels);
        Header header = hdu.getHeader();
        Cursor<String, HeaderCard> cards = source.iterator();
        while (cards.hasNext()) {
            HeaderCard card = cards.next();
            String key = card.getKey();
            if (key == null || key.isBlank() || "HISTORY".equals(key) || "COMMENT".equals(key)) header.addLine(card.copy());
            else if (!STRUCTURAL.contains(key) && !header.containsKey(key)) header.addLine(card.copy());
        }
        header.insertHistory("Registered by SpacePixels (stars) after Siril's star matching failed.");
        try (Fits fits = new Fits()) {
            fits.addHDU(hdu);
            eu.startales.spacepixels.util.StagedFile.write(output.toFile(), staged -> fits.write(staged.toFile()));
        }
    }
}
