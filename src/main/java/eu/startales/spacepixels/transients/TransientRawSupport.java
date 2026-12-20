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
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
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
 * detection passes.
 */
final class TransientRawSupport {
    static final Set<String> RAW_EXTENSIONS = Set.of("cr2", "cr3", "nef", "nrw", "arw", "dng", "orf", "rw2",
            "pef", "raf", "srw");
    static final int BATCH_SIZE = 25;

    private TransientRawSupport() {
    }

    static boolean isRaw(String extension) {
        return RAW_EXTENSIONS.contains(extension == null ? "" : extension.toLowerCase(Locale.ROOT));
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
     * Converts all RAW frames of the inventory into half-size mono caches under the output folder. The run's
     * cancellation stops the Siril batch under way; the bar moves with each frame Siril saves, and the live view is
     * offered the decoded frames.
     */
    static void convertAll(TransientInventory inventory, File outputDir, Decoder decoder, TransientProgress progress,
                           Map<Integer, String> failed) throws IOException {
        List<TransientFrameInfo> raws = new ArrayList<>();
        for (TransientFrameInfo f : inventory.frames) {
            if (isRaw(TransientInventory.extension(f.file))) raws.add(f);
        }
        if (raws.isEmpty()) return;
        if (decoder == null) throw new IOException("RAW decoding needs a configured Siril installation.");
        File cacheDir = new File(outputDir, "raw_cache");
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
        long estimate = cacheEstimate + batchFitsEstimate;
        long usable = outputDir.getUsableSpace();
        if (sizesKnown && usable > 0 && usable < estimate) {
            throw new IOException("Not enough free space in the output drive for RAW decoding: need about "
                    + (estimate / (1024L * 1024L)) + " MB (cache " + (cacheEstimate / (1024L * 1024L))
                    + " MB plus one batch of FITS " + (batchFitsEstimate / (1024L * 1024L)) + " MB), "
                    + "available " + (usable / (1024L * 1024L)) + " MB.");
        }
        long t0 = System.currentTimeMillis();
        long cacheBytes = 0;
        CancellationToken cancellation = CancellationScope.current();
        RunPreviewSink pictures = RunPreviewScope.currentSink();
        progress.begin(TransientProgress.Stage.DECODE);
        progress.accept("Decoding " + raws.size() + " camera RAW frames with Siril " + decoder.version);
        try {
        for (int base = 0; base < raws.size(); base += BATCH_SIZE) {
            CancellationScope.check();
            int end = Math.min(raws.size(), base + BATCH_SIZE);
            int batchStart = base;
            int[] saved = {0};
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
                                    saved[0]++;
                                    from += 11;
                                }
                                progress.step(batchStart + saved[0], raws.size());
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
                        File cache = new File(cacheDir, String.format(Locale.ROOT, "frame_%05d.mono16", info.index));
                        writeMonoCache(cache, mono);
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
                        long allCache = (long) raws.size() * w * h * 2L;
                        long fitsBatch = (long) Math.min(BATCH_SIZE, raws.size()) * (w * 2L) * (h * 2L) * 2L;
                        long need = allCache + fitsBatch;
                        long free = outputDir.getUsableSpace();
                        if (free > 0 && free < need) {
                            throw new IOException("Not enough free space in the output drive for RAW decoding: need about "
                                    + (need / (1024L * 1024L)) + " MB (cache " + (allCache / (1024L * 1024L))
                                    + " MB plus one batch of FITS " + (fitsBatch / (1024L * 1024L)) + " MB), "
                                    + "available " + (free / (1024L * 1024L)) + " MB.");
                        }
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

    private static void writeMonoCache(File file, short[][] mono) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            out.writeBytes("SPMONO16");
            out.writeInt(mono[0].length);
            out.writeInt(mono.length);
            for (short[] row : mono) for (short v : row) out.writeShort(v);
        }
    }

    /** Reads a cached half-size mono frame. */
    static short[][] readMonoCache(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            byte[] magic = in.readNBytes(8);
            if (magic.length != 8 || !"SPMONO16".equals(new String(magic, StandardCharsets.US_ASCII))) {
                throw new IOException("Not a SpacePixels mono cache: " + file.getName());
            }
            int w = in.readInt(), h = in.readInt();
            short[][] out = new short[h][w];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) out[y][x] = in.readShort();
            return out;
        }
    }

    static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) { } });
        } catch (IOException ignored) { }
    }
}
