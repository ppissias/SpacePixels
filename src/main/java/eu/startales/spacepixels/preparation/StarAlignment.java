package eu.startales.spacepixels.preparation;

import com.google.gson.GsonBuilder;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.ImageScaling;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.core.StarRegistration;
import io.github.ppissias.jtransient.execution.CancellationScope;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import nom.tam.fits.HeaderCard;
import nom.tam.util.Cursor;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * SpacePixels' own alignment of monochrome frames, for when Siril is not available: every frame is registered by its
 * stars on the reference ({@link AlignmentCheck#reference}: the frame quality control keeps with the most stars in the
 * middle third) and resampled onto it bilinearly ({@link StarRegistration}), as SpacePixels' Siril recipe does
 * ({@code -interp=linear}, the reference frame's framing). The resampled frames are written as Siril writes its
 * registered frames (32-bit floating point, 0 to 1) and published by {@link PreparedSequenceWriter}, so the final
 * frames are scaled and labelled exactly as after Siril.
 *
 * <p>The run folder has the layout of a Siril run ({@code spacepixels_prepared_<timestamp>} with {@code aligned/},
 * {@code preparation.json} and {@code preparation.log}), with each frame's registration recorded as
 * {@code sourceToAligned} for the data-quality masks. A frame whose match is not unambiguous ({@link #accepted}) is left
 * out and named, as Siril leaves out frames it cannot register.</p>
 */
public final class StarAlignment {
    /** Most residual of an accepted match, in pixels: a little above the 0.3 px of well-sampled amateur frames. */
    static final double MAX_RMS_PX = 0.5;
    /** Least share of the stars (of the frame with fewer) an accepted match must hold. */
    static final double MIN_SHARE = 0.25;
    /** An accepted match holds this many stars, or a quarter of the stars on sparse fields, at least {@link #MIN_MATCHES}. */
    static final int MATCHES_FOR_ANY_FIELD = 100;
    static final int MIN_MATCHES = 8;
    private static final Set<String> STRUCTURAL = Set.of("SIMPLE", "BITPIX", "NAXIS", "NAXIS1", "NAXIS2", "NAXIS3",
            "EXTEND", "BZERO", "BSCALE", "XTENSION", "PCOUNT", "GCOUNT", "END");

    private StarAlignment() { }

    /**
     * What alignment did: the run folder, the folder of the aligned frames, how many there are, and the source frames
     * left out with the reason for each.
     */
    public record Result(Path run, Path aligned, int frames, Map<String, String> excluded) { }

    /** Whether a match is unambiguous enough to align a frame with: enough stars agree, with a small residual. */
    static boolean accepted(StarRegistration.Result match, int frameStars, int referenceStars) {
        int fewer = Math.min(frameStars, referenceStars);
        int needed = Math.max(MIN_MATCHES, Math.min(MATCHES_FOR_ANY_FIELD, (int) Math.ceil(MIN_SHARE * fewer)));
        return match.accepted(needed, MIN_SHARE, MAX_RMS_PX);
    }

    /**
     * Aligns {@code files} (detection-ready monochrome frames) into a new run folder inside {@code outputParent}.
     * {@code decision} answers the writer's question about extreme values. Fails, removing the run folder, when fewer
     * than three frames can be aligned.
     */
    public static Result align(FitsFileInformation[] files, Path outputParent, ImageScaling.Decision decision,
                               BooleanSupplier cancelled, IntConsumer progress) throws Exception {
        BooleanSupplier stop = cancelled != null ? cancelled : () -> false;
        Path run = eu.startales.spacepixels.util.RunDirectories.create(outputParent, SessionPreparation.SIRIL_RUN_PREFIX);
        StringBuilder log = new StringBuilder("SpacePixels star alignment, " + Instant.now() + "\n");
        try {
            int n = files.length;
            AlignmentCheck.Measured measured = AlignmentCheck.findStars(files, percent -> report(progress, percent * 30 / 100));
            StarRegistration.Stars[] stars = measured.stars();
            int reference = measured.reference();
            if (reference < 0) throw new IOException("No frame has enough stars to align the others on.");
            log.append(String.format(Locale.ROOT, "Reference: %s (%d stars%s)%n", files[reference].getFileName(),
                    measured.starCounts()[reference], measured.rejected()[reference] ? "; quality control rejects every frame with enough stars" : ""));
            int width = files[0].getSizeWidth(), height = files[0].getSizeHeight();
            List<Integer> kept = new ArrayList<>();
            List<double[]> maps = new ArrayList<>();
            Map<String, String> excluded = new LinkedHashMap<>();
            for (int i = 0; i < n; i++) {
                check(cancelled);
                double[] map;
                if (i == reference) {
                    map = new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
                    log.append(String.format(Locale.ROOT, "%s: reference%n", files[i].getFileName()));
                } else {
                    StarRegistration.Result match = StarRegistration.register(stars[reference], stars[i]);
                    if (!accepted(match, stars[i].size(), stars[reference].size())) {
                        String reason = String.format(Locale.ROOT, "%d stars, %d matched (%.0f %%), residual %.2f px: not an unambiguous match",
                                stars[i].size(), match.matches(), 100 * match.matchedShare(), match.rmsPx());
                        excluded.put(files[i].getFileName(), reason);
                        log.append(files[i].getFileName()).append(": left out, ").append(reason).append('\n');
                        continue;
                    }
                    map = match.map();
                    double[] centre = match.apply((width - 1) / 2.0, (height - 1) / 2.0);
                    log.append(String.format(Locale.ROOT, "%s: %d of %d stars matched, residual %.3f px, shift at the centre "
                                    + "(%.2f, %.2f) px, rotation %.4f deg%n", files[i].getFileName(), match.matches(), stars[i].size(),
                            match.rmsPx(), centre[0] - (width - 1) / 2.0, centre[1] - (height - 1) / 2.0, match.rotationDegrees()));
                }
                kept.add(i);
                maps.add(map);
            }
            if (kept.size() < 3) {
                throw new IOException("Alignment kept " + kept.size() + " of " + n + " frames; at least three are needed. "
                        + "See " + run.resolve("preparation.log") + ".");
            }
            Path registered = Files.createDirectory(run.resolve("registered"));
            List<PreparedSequenceWriter.Frame> frames = new ArrayList<>();
            for (int k = 0; k < kept.size(); k++) {
                check(cancelled);
                FitsFileInformation file = files[kept.get(k)];
                Path output = registered.resolve(String.format(Locale.ROOT, "r_%05d.fit", k + 1));
                writeResampled(file, maps.get(k), width, height, output);
                Path source = Path.of(file.getFilePath());
                frames.add(new PreparedSequenceWriter.Frame(source, source, output));
                report(progress, 30 + (k + 1) * 40 / kept.size());
            }
            PreparedSequenceWriter.Result written = PreparedSequenceWriter.write(frames, run.resolve("aligned"), stop,
                    percent -> report(progress, 70 + percent * 30 / 100), decision);
            List<Map<String, Object>> entries = new ArrayList<>();
            for (int k = 0; k < kept.size(); k++) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("source", files[kept.get(k)].getFilePath());
                entry.put("output", "aligned\\" + written.files().get(k).getFileName());
                entry.put("sourceToAligned", maps.get(k));
                entries.add(entry);
            }
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("version", 1);
            manifest.put("outcome", "COMPLETED");
            manifest.put("engine", "SPACEPIXELS");
            manifest.put("registration", "stars (JTransient StarRegistration), homography; bilinear resampling onto the reference's framing");
            manifest.put("reference", files[reference].getFileName());
            manifest.put("inputFrameCount", n);
            manifest.put("registeredFrameCount", kept.size());
            manifest.put("excludedSources", excluded);
            manifest.put("intensityMultiplier", written.multiplier());
            manifest.put("addedOffsetBeforeMultiplier", written.addedOffset());
            manifest.put("frames", entries);
            String json = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(manifest);
            StagedFile.write(run.resolve(PreparedFolders.MANIFEST).toFile(), path -> Files.writeString(path, json, StandardCharsets.UTF_8));
            log.append(String.format(Locale.ROOT, "Aligned %d of %d frames.%n", kept.size(), n));
            Files.writeString(run.resolve("preparation.log"), log.toString(), StandardCharsets.UTF_8);
            eu.startales.spacepixels.detection.OutputFolders.deleteUnfinished(registered.toFile());
            return new Result(run, run.resolve("aligned"), kept.size(), excluded);
        } catch (Exception | Error failure) {
            try {
                Files.writeString(run.resolve("preparation.log"), log + "Failed: " + failure.getMessage() + "\n", StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // The failure itself is what the caller reports.
            }
            eu.startales.spacepixels.detection.OutputFolders.deleteUnfinished(run.toFile());
            throw failure;
        }
    }

    /**
     * Resamples {@code file} onto the reference's pixels: each reference pixel takes the bilinear value of the frame at
     * the point the inverse of {@code map} gives; outside the frame it is 0 (registration fill). Values are written as
     * 32-bit floating point divided by 65535, as Siril writes its registered frames.
     */
    static void writeResampled(FitsFileInformation file, double[] map, int width, int height, Path output) throws Exception {
        Header source;
        short[][] pixels;
        try (Fits fits = new Fits(new File(file.getFilePath()))) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            if (hdu == null || !(hdu.getKernel() instanceof short[][] kernel)) throw new IOException("Not a 16-bit monochrome frame: " + file.getFileName());
            source = hdu.getHeader();
            pixels = kernel;
        }
        float[][] resampled = resample(pixels, invert(map), width, height);
        BasicHDU<?> hdu = Fits.makeHDU(resampled);
        Header header = hdu.getHeader();
        Cursor<String, HeaderCard> cards = source.iterator();
        while (cards.hasNext()) {
            HeaderCard card = cards.next();
            String key = card.getKey();
            if (key == null || key.isBlank() || "HISTORY".equals(key) || "COMMENT".equals(key)) {
                header.addLine(card.copy());
            } else if (!STRUCTURAL.contains(key) && !header.containsKey(key)) {
                header.addLine(card.copy());
            }
        }
        try (Fits fits = new Fits()) {
            fits.addHDU(hdu);
            StagedFile.write(output.toFile(), staged -> fits.write(staged.toFile()));
        }
    }

    /** Bilinear resampling through {@code inverse} (reference pixel to frame pixel), as values from 0 to 1. */
    static float[][] resample(short[][] pixels, double[] inverse, int width, int height) {
        int sourceHeight = pixels.length, sourceWidth = pixels[0].length;
        float[][] out = new float[height][width];
        for (int y = 0; y < height; y++) {
            if ((y & 63) == 0) CancellationScope.check();
            float[] row = out[y];
            for (int x = 0; x < width; x++) {
                double z = inverse[6] * x + inverse[7] * y + inverse[8];
                double fx = (inverse[0] * x + inverse[1] * y + inverse[2]) / z;
                double fy = (inverse[3] * x + inverse[4] * y + inverse[5]) / z;
                if (fx < 0 || fy < 0 || fx > sourceWidth - 1 || fy > sourceHeight - 1) continue;
                int x0 = Math.min((int) fx, sourceWidth - 2), y0 = Math.min((int) fy, sourceHeight - 2);
                double ax = fx - x0, ay = fy - y0;
                double v00 = (pixels[y0][x0] + 32768), v01 = (pixels[y0][x0 + 1] + 32768);
                double v10 = (pixels[y0 + 1][x0] + 32768), v11 = (pixels[y0 + 1][x0 + 1] + 32768);
                double value = (v00 * (1 - ax) + v01 * ax) * (1 - ay) + (v10 * (1 - ax) + v11 * ax) * ay;
                row[x] = (float) (value / 65535.0);
            }
        }
        return out;
    }

    /** The inverse of a 3 x 3 homography, normalised so its last element is 1. */
    static double[] invert(double[] m) {
        double a = m[0], b = m[1], c = m[2], d = m[3], e = m[4], f = m[5], g = m[6], h = m[7], i = m[8];
        double ca = e * i - f * h, cb = -(d * i - f * g), cc = d * h - e * g;
        double det = a * ca + b * cb + c * cc;
        double[] r = {ca / det, -(b * i - c * h) / det, (b * f - c * e) / det,
                cb / det, (a * i - c * g) / det, -(a * f - c * d) / det,
                cc / det, -(a * h - b * g) / det, (a * e - b * d) / det};
        double scale = r[8];
        for (int k = 0; k < 9; k++) r[k] /= scale;
        return r;
    }

    private static void check(BooleanSupplier cancelled) {
        CancellationScope.check();
        if (cancelled != null && cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Alignment cancelled.");
    }

    private static void report(IntConsumer progress, int percent) {
        if (progress != null) progress.accept(Math.max(0, Math.min(100, percent)));
    }
}
