/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.fits.BayerMosaic;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.FitsPixelConverter;
import eu.startales.spacepixels.preparation.PreparationProcess;
import eu.startales.spacepixels.preparation.SirilInstallation;
import eu.startales.spacepixels.preparation.SirilPreparationRecipe;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.execution.CancellationToken;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import eu.startales.spacepixels.util.StagedFile;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.FitsException;
import nom.tam.fits.Header;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Optional camera RAW decoding through an external Siril CLI installation. SpacePixels keeps
 * only Java code; Siril receives private copies in batches of about 25 under the output folder,
 * writes 16-bit raw colour mosaic FITS, and Java reduces each mosaic to a half-size monochrome
 * frame by the exact 2x2 super-pixel mean ({@link #superPixelMean}) for the screening and
 * detection passes. The frames are kept as 16-bit FITS files ({@link #writeFrame}) that other
 * programs open.
 */
final class TransientRawSupport {
    static final Set<String> RAW_EXTENSIONS = Set.of("cr2", "cr3", "nef", "nrw", "arw", "dng", "orf", "rw2",
            "pef", "raf", "srw");
    static final int BATCH_SIZE = 25;
    /** The extension of a converted frame, in the run's cache and in saved frames. */
    static final String FRAME_EXTENSION = ".fits";
    private static final int FITS_BLOCK = 2880;
    private static final String BOTTOM_UP = "BOTTOM-UP";

    private TransientRawSupport() {
    }

    static boolean isRaw(String extension) {
        return RAW_EXTENSIONS.contains(extension == null ? "" : extension.toLowerCase(Locale.ROOT));
    }

    /**
     * True for a camera RAW frame whose pixels are not decoded yet: its pixel file is still the RAW file itself,
     * not a decoded frame from this run's cache or an earlier run's saved frames.
     */
    static boolean needsDecoding(TransientFrameInfo frame) {
        return isRaw(TransientInventory.extension(frame.file))
                && (frame.pixelFile == null || frame.pixelFile.equals(frame.file));
    }

    /** Resolved Siril executable and version; null when no RAW decoding is configured. */
    static final class Decoder {
        final Path executable;
        final String version;
        Decoder(Path executable, String version) { this.executable = executable; this.version = version; }
    }

    /** Resolves and probes the configured Siril executable. Returns null when the path is blank. */
    static Decoder decoder(String configuredPath) throws IOException {
        if (configuredPath == null || configuredPath.isBlank()) return null;
        Path exe = SirilInstallation.resolve(Path.of(configuredPath.trim()));
        Path temp = Files.createTempDirectory("spacepixels-raw-probe-");
        try {
            List<String> cmd = SirilInstallation.probe(exe, temp);
            PreparationProcess.Result result = PreparationProcess.run(cmd, temp, Map.of(),
                    temp.resolve("probe.log"), Duration.ofSeconds(60), () -> false);
            if (result.exitCode() != 0) throw new IOException("Siril probe failed: " + result.output().trim());
            String version = SirilInstallation.describeProbe(result.output());
            return new Decoder(exe, version);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Siril probe interrupted.", interrupted);
        } finally {
            deleteTree(temp);
        }
    }

    /** Exact 2x2 super-pixel mean after row order is normalised to top-down; Bayer pattern must be ordinary. */
    static short[][] superPixelMean(double[][] mosaic, BayerMosaic bayer, int width, int height) throws IOException {
        if (bayer == null || !bayer.ordinary()) {
            throw new IOException("Camera RAW mosaic is not an ordinary 2x2 Bayer pattern"
                    + (bayer == null ? "" : " (" + bayer.pattern() + ")") + "; X-Trans and other layouts are not supported.");
        }
        if (width % 2 != 0 || height % 2 != 0) throw new IOException("RAW mosaic dimensions are not even.");
        boolean flip = "BOTTOM-UP".equals(bayer.rowOrder());
        int h2 = height / 2, w2 = width / 2;
        short[][] out = new short[h2][w2];
        for (int y2 = 0; y2 < h2; y2++) {
            int yTop = 2 * y2;
            int y0 = flip ? height - 1 - yTop : yTop;
            int y1 = flip ? height - 2 - yTop : yTop + 1;
            for (int x2 = 0; x2 < w2; x2++) {
                int x0 = 2 * x2, x1 = x0 + 1;
                double a = mosaic[y0][x0], b = mosaic[y0][x1], c = mosaic[y1][x0], d = mosaic[y1][x1];
                if (a > 32767 || b > 32767 || c > 32767 || d > 32767 || a < -32768 || b < -32768
                        || c < -32768 || d < -32768) {
                    throw new IOException("RAW pixel values exceed the signed 16-bit range (16-bit-scaled DNG is not supported).");
                }
                double mean = 0.25 * (a + b + c + d);
                long v = Math.round(mean);
                out[y2][x2] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
            }
        }
        return out;
    }

    /**
     * Converts the RAW frames of the inventory that have no decoded frame yet into half-size mono frames: into a
     * cache under the output folder, or with {@code saved} into the source folder's saved frames, whose manifest is
     * rewritten after each Siril batch. The run's cancellation stops the Siril batch under way; the bar moves with
     * each frame Siril saves, and the live view is offered the decoded frames.
     *
     * @param inventory the run's frames; each decoded frame gets its pixel file and exact size
     * @param outputDir the run's output folder, for the cache and Siril's work folder
     * @param decoder Siril
     * @param saved where to save the frames for later runs, or null to cache them for this run only
     * @param progress the run's progress
     * @param failed receives the index and reason of each frame that could not be decoded
     * @throws IOException when Siril cannot run or decodes nothing in a batch, or the drive is too full
     */
    static void convertAll(TransientInventory inventory, File outputDir, Decoder decoder,
                           TransientPreparedFrames.Writer saved, TransientProgress progress,
                           Map<Integer, String> failed) throws IOException {
        List<TransientFrameInfo> raws = new ArrayList<>();
        for (TransientFrameInfo f : inventory.frames) {
            if (needsDecoding(f)) raws.add(f);
        }
        if (raws.isEmpty()) return;
        if (decoder == null) throw new IOException("RAW decoding needs a configured Siril installation.");
        File cacheDir = saved != null ? saved.folder() : new File(outputDir, "raw_cache");
        Files.createDirectories(cacheDir.toPath());
        File workRoot = new File(outputDir, "raw_work");
        Files.createDirectories(workRoot.toPath());
        boolean sizesKnown = true;
        long cacheEstimate = 0;
        for (TransientFrameInfo rawFrame : raws) {
            if (rawFrame.width <= 0 || rawFrame.height <= 0) sizesKnown = false;
            cacheEstimate += (long) Math.max(0, rawFrame.width) * Math.max(0, rawFrame.height) * 2L;
        }
        TransientFrameInfo firstRaw = raws.get(0);
        long batchFitsEstimate = (long) Math.min(BATCH_SIZE, raws.size())
                * Math.max(0, firstRaw.width) * 2L * Math.max(0, firstRaw.height) * 2L * 2L;
        if (sizesKnown) requireSpace(cacheDir, outputDir, cacheEstimate, batchFitsEstimate, saved != null);
        long t0 = System.currentTimeMillis();
        long cacheBytes = 0;
        CancellationToken cancellation = CancellationScope.current();
        RunPreviewSink pictures = RunPreviewScope.currentSink();
        progress.begin(TransientProgress.Stage.DECODE);
        progress.accept("Decoding " + raws.size() + " camera RAW frames with Siril " + decoder.version
                + (saved == null ? "" : "; saving them in " + saved.folder().getName() + " for later runs"));
        try {
        for (int base = 0; base < raws.size(); base += BATCH_SIZE) {
            CancellationScope.check();
            int end = Math.min(raws.size(), base + BATCH_SIZE);
            int batchStart = base;
            int[] sirilSaved = {0};
            Path work = workRoot.toPath().resolve(String.format(Locale.ROOT, "batch_%04d", base));
            deleteTree(work);
            Files.createDirectories(work);
            try {
                StringBuilder script = new StringBuilder("requires " + SirilInstallation.MINIMUM_VERSION
                        + "\nsetcpu " + Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())) + "\n");
                List<String> names = new ArrayList<>();
                for (int i = base; i < end; i++) {
                    TransientFrameInfo info = raws.get(i);
                    String ext = TransientInventory.extension(info.file);
                    String name = String.format(Locale.ROOT, "in_%04d.%s", i - base, ext);
                    Files.copy(info.file.toPath(), work.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                    names.add(name);
                    script.append("load \"").append(name).append("\"\n")
                            .append("save \"out_").append(String.format(Locale.ROOT, "%04d", i - base)).append("\"\n");
                }
                Files.writeString(work.resolve("siril.cfg"), SirilPreparationRecipe.configuration(), StandardCharsets.UTF_8);
                Files.writeString(work.resolve("convert.ssf"), script.toString(), StandardCharsets.UTF_8);
                PreparationProcess.Result result;
                try {
                    result = PreparationProcess.run(List.of(decoder.executable.toString(), "-i",
                                    work.resolve("siril.cfg").toString(), "-d", work.toString(), "-s",
                                    work.resolve("convert.ssf").toString()),
                            work, Map.of(), work.resolve("convert.log").toFile().toPath(), Duration.ofHours(4),
                            () -> Thread.currentThread().isInterrupted() || cancellation.isCancellationRequested(),
                            text -> {
                                // Siril logs "Saving FITS: file out_0003.fit, ..." once per decoded frame.
                                int from = 0;
                                while ((from = text.indexOf("Saving FITS", from)) >= 0) {
                                    sirilSaved[0]++;
                                    from += 11;
                                }
                                progress.step(batchStart + sirilSaved[0], raws.size());
                                progress.refresh();
                            });
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("RAW conversion interrupted.", interrupted);
                }
                int batchOk = 0;
                boolean scriptFailed = result.exitCode() != 0 || !result.output().contains("Script execution finished successfully");
                for (int i = base; i < end; i++) {
                    CancellationScope.check();
                    TransientFrameInfo info = raws.get(i);
                    if (scriptFailed) { failed.put(info.index, "Siril RAW conversion failed"); continue; }
                    try {
                        Path fit = work.resolve(String.format(Locale.ROOT, "out_%04d.fit", i - base));
                        if (!Files.isRegularFile(fit)) {
                            fit = work.resolve(String.format(Locale.ROOT, "out_%04d.fits", i - base));
                        }
                        if (!Files.isRegularFile(fit)) throw new IOException("Siril produced no output");
                        short[][] mono = readMonoFits(fit.toFile());
                        File cache = saved != null ? saved.frameFile(info.file)
                                : new File(cacheDir, String.format(Locale.ROOT, "frame_%05d", info.index)
                                + FRAME_EXTENSION);
                        writeFrame(cache, mono, info, decoder.version);
                        if (saved != null) saved.add(info.file, mono[0].length, mono.length, decoder.version);
                        cacheBytes += (long) mono.length * mono[0].length * 2L;
                        info.pixelFile = cache;
                        info.width = mono[0].length;
                        info.height = mono.length;
                        batchOk++;
                        TransientLivePictures.offerFrame(pictures, mono, "Decoding camera RAW with Siril · frame "
                                + (i + 1) + " of " + raws.size());
                    } catch (IOException | RuntimeException failure) {
                        failed.put(info.index, "camera raw: " + failure.getMessage());
                    }
                }
                // Record the batch at once, so that a later cancel keeps it for the next run.
                if (saved != null) saved.publish();
                if (batchOk == 0) {
                    throw new IOException("Siril RAW conversion produced no readable frame in batch " + base + ": "
                            + result.output());
                }
                if (!sizesKnown && base == 0) {
                    // First decoded frame supplies the size for the free-space estimate.
                    int w = 0, h = 0;
                    for (int i = base; i < end; i++) {
                        if (raws.get(i).width > 0 && raws.get(i).height > 0) {
                            w = raws.get(i).width;
                            h = raws.get(i).height;
                            break;
                        }
                    }
                    if (w > 0 && h > 0) {
                        long allCache = (long) (raws.size() - end) * w * h * 2L;
                        long fitsBatch = (long) Math.min(BATCH_SIZE, raws.size()) * (w * 2L) * (h * 2L) * 2L;
                        requireSpace(cacheDir, outputDir, allCache, fitsBatch, saved != null);
                        sizesKnown = true;
                    }
                }
                progress.step(end, raws.size());
                progress.accept(String.format(Locale.ROOT, "RAW decoded %d/%d with Siril %s (%.1f s; cache %.0f MB)",
                        end, raws.size(), decoder.version, (System.currentTimeMillis() - t0) / 1000.0,
                        cacheBytes / (1024.0 * 1024.0)));
            } finally {
                deleteWorkFolder(work);
            }
        }
        } finally {
            deleteWorkFolder(workRoot.toPath());
            if (saved != null) saved.discardIfEmpty();
        }
    }

    /**
     * Refuses to decode when a drive lacks the space for the decoded frames still to come and one batch of Siril's
     * FITS output; the two may lie on different drives when the frames are saved in the source folder.
     */
    private static void requireSpace(File frameDir, File workDir, long frameBytes, long batchBytes, boolean saving)
            throws IOException {
        long mb = 1024L * 1024L;
        long workFree = workDir.getUsableSpace();
        String frames = saving ? "saved frames " : "cache ";
        if (sameDrive(frameDir, workDir)) {
            long need = frameBytes + batchBytes;
            if (workFree > 0 && workFree < need) {
                throw new IOException("Not enough free space in the " + (saving ? "source folder's drive" : "output drive")
                        + " for RAW decoding: need about " + (need / mb) + " MB (" + frames + (frameBytes / mb)
                        + " MB plus one batch of FITS " + (batchBytes / mb) + " MB), available " + (workFree / mb)
                        + " MB.");
            }
            return;
        }
        long frameFree = frameDir.getUsableSpace();
        if (frameFree > 0 && frameFree < frameBytes) {
            throw new IOException("Not enough free space in the source folder's drive to save the converted frames: "
                    + "need about " + (frameBytes / mb) + " MB, available " + (frameFree / mb) + " MB.");
        }
        if (workFree > 0 && workFree < batchBytes) {
            throw new IOException("Not enough free space in the output drive for one batch of Siril FITS: need about "
                    + (batchBytes / mb) + " MB, available " + (workFree / mb) + " MB.");
        }
    }

    /** True when two folders lie on the same drive, or when that cannot be told. */
    private static boolean sameDrive(File a, File b) {
        try {
            return Files.getFileStore(a.toPath()).equals(Files.getFileStore(b.toPath()));
        } catch (IOException | RuntimeException unknown) {
            return true;
        }
    }

    /** Deletes a Siril work folder; a file that a stopped Siril process still held is retried for up to a second. */
    private static void deleteWorkFolder(Path folder) {
        for (int attempt = 0; attempt < 10 && Files.exists(folder); attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            deleteTree(folder);
        }
    }

    /** Reads a Siril raw colour mosaic FITS and returns its half-size mono super-pixel mean. */
    static short[][] readMonoFits(File file) throws IOException {
        try (Fits fits = new Fits(file)) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            if (hdu == null) throw new IOException("Missing FITS image in " + file.getName());
            BayerMosaic bayer = BayerMosaic.of(hdu.getHeader(), null);
            FitsPixelConverter.Pixels pixels = FitsPixelConverter.pixels(hdu.getKernel(), hdu.getHeader());
            if (pixels.channels() != 1) throw new IOException("Siril output is not a single-plane colour mosaic.");
            int w = pixels.width(), h = pixels.height();
            double[][] mosaic = new double[h][w];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) mosaic[y][x] = pixels.physicalValue(0, y, x);
            return superPixelMean(mosaic, bayer, w, h);
        } catch (RuntimeException failure) {
            throw new IOException("Cannot read Siril FITS output: " + failure.getMessage(), failure);
        }
    }

    /**
     * Writes a converted frame as a 16-bit FITS file that other programs open: the values as they are (no
     * {@code BZERO}), the bottom row stored first with {@code ROWORDER = 'BOTTOM-UP'} so that viewers show the
     * picture the right way up, the frame's time ({@code DATE-OBS}), exposure ({@code EXPTIME}) and RAW file name
     * ({@code SPORIGIN}, with {@code _} for letters FITS headers cannot hold), and {@code HISTORY} cards that say how
     * it was made. The file is replaced in one step.
     *
     * @param file the file to write
     * @param mono the frame, top row first
     * @param info the frame it was decoded for, or null to leave out its time, exposure and file name
     * @param decoder the decoder, such as "siril 1.4.4", or null
     * @throws IOException when it cannot be written
     */
    static void writeFrame(File file, short[][] mono, TransientFrameInfo info, String decoder) throws IOException {
        int h = mono.length;
        short[][] bottomUp = new short[h][];
        for (int y = 0; y < h; y++) bottomUp[y] = mono[h - 1 - y];
        try (Fits fits = new Fits()) {
            BasicHDU<?> hdu = Fits.makeHDU(bottomUp);
            Header header = hdu.getHeader();
            header.addValue("ROWORDER", BOTTOM_UP, "first stored row is the bottom of the picture");
            if (info != null) {
                header.addValue("DATE-OBS", info.timeText(null), info.fromCameraClock
                        ? "camera clock, zone not recorded" : "file modification time");
                if (info.exposureMillis > 0) {
                    header.addValue("EXPTIME", info.exposureMillis / 1000.0, "exposure in seconds");
                }
                header.addValue("SPORIGIN", headerText(info.file.getName()), "Original exposure filename");
            }
            header.insertHistory("SpacePixels fixed-camera frame: half size, monochrome,");
            header.insertHistory("the mean of each 2x2 block of the camera's raw colour mosaic.");
            if (decoder != null && !decoder.isEmpty()) header.insertHistory("Camera RAW decoded with " + decoder + ".");
            fits.addHDU(hdu);
            StagedFile.write(file, staged -> fits.write(staged.toFile()));
        } catch (FitsException failure) {
            throw new IOException("Cannot write " + file.getName() + ": " + failure.getMessage(), failure);
        }
    }

    /** A file name as a FITS header value, which holds printable ASCII only: any other character becomes {@code _}. */
    private static String headerText(String name) {
        return name.replaceAll("[^\\x20-\\x7E]", "_");
    }

    /**
     * Reads a converted frame that {@link #writeFrame} wrote.
     *
     * @param file the frame file
     * @return the frame, top row first
     * @throws IOException when it cannot be read or is not such a frame
     */
    static short[][] readFrame(File file) throws IOException {
        try (Fits fits = new Fits(file)) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            Header header = hdu == null ? null : hdu.getHeader();
            if (header == null || !(hdu.getKernel() instanceof short[][] rows) || rows.length == 0
                    || header.getDoubleValue("BZERO", 0.0) != 0.0 || header.getDoubleValue("BSCALE", 1.0) != 1.0
                    || !BOTTOM_UP.equals(header.getStringValue("ROWORDER"))) {
                throw new IOException("Not a SpacePixels converted frame: " + file.getName());
            }
            int h = rows.length;
            short[][] out = new short[h][];
            for (int y = 0; y < h; y++) out[y] = rows[h - 1 - y];
            return out;
        } catch (RuntimeException failure) {
            throw new IOException("Cannot read " + file.getName() + ": " + failure.getMessage(), failure);
        }
    }

    /** True when a frame file is a whole FITS file for a frame of this size: header and padded data blocks. */
    static boolean isWholeFrame(File file, int width, int height) {
        if (width <= 0 || height <= 0 || !file.isFile()) return false;
        long data = 2L * width * height;
        long padded = (data + FITS_BLOCK - 1) / FITS_BLOCK * FITS_BLOCK;
        long length = file.length();
        return length % FITS_BLOCK == 0 && length >= FITS_BLOCK + padded;
    }

    static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) { } });
        } catch (IOException ignored) { }
    }
}
