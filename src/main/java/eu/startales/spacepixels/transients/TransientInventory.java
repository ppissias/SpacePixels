/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Inventory of a fixed-camera folder: the readable image frames in time order, their formats and
 * time summary, and the files that were skipped as unsupported or unreadable.
 */
public final class TransientInventory {
    static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "bmp", "gif", "tif", "tiff");

    /** Direct image formats, shared by inventory, size probes and dialog validation. */
    public static boolean isStandardImage(String extension) {
        return IMAGE_EXTENSIONS.contains(extension) || TransientFits.supports(extension);
    }

    /** Folder that was inventoried. */
    public final File folder;
    /** Frames in chronological order. */
    public final List<TransientFrameInfo> frames;
    /** Files skipped because the format is unsupported or unreadable. */
    public final List<String> skippedFiles;
    /** Distinct upper-case formats of readable frames. */
    public final List<String> formats;
    /** Median interval between consecutive frames in seconds, or 0 for fewer than two frames. */
    public final double medianCadenceSeconds;
    /** Minimum interval between consecutive frames in seconds. */
    public final double minCadenceSeconds;
    /** Maximum interval between consecutive frames in seconds. */
    public final double maxCadenceSeconds;
    /** Gaps above 1.5 times the median cadence, each {afterFrameIndex, gapSeconds}. */
    public final List<double[]> gaps;
    /** Total time span between first and last frame in seconds. */
    public final double spanSeconds;
    /** Total exposure time divided by the elapsed span plus the last exposure, 0..1 (0 when exposure unknown). */
    public final double exposedFraction;
    /** Count of frames per time source. */
    public final Map<String, Integer> timeSourceCounts;
    /** Camera RAW decoder description, or null when no RAW decoder was used. */
    public final String rawDecoder;

    private TransientInventory(File folder, List<TransientFrameInfo> frames, List<String> skipped,
                               List<String> formats, String rawDecoder) {
        this.folder = folder;
        this.frames = Collections.unmodifiableList(frames);
        this.skippedFiles = Collections.unmodifiableList(skipped);
        this.formats = Collections.unmodifiableList(formats);
        this.rawDecoder = rawDecoder;
        List<Double> intervals = new ArrayList<>();
        for (int i = 1; i < frames.size(); i++) {
            intervals.add((frames.get(i).timestampMillis - frames.get(i - 1).timestampMillis) / 1000.0);
        }
        if (intervals.isEmpty()) {
            medianCadenceSeconds = 0;
            minCadenceSeconds = 0;
            maxCadenceSeconds = 0;
        } else {
            List<Double> sorted = new ArrayList<>(intervals);
            Collections.sort(sorted);
            int n = sorted.size();
            medianCadenceSeconds = (n & 1) == 1 ? sorted.get(n / 2) : 0.5 * (sorted.get(n / 2 - 1) + sorted.get(n / 2));
            minCadenceSeconds = sorted.get(0);
            maxCadenceSeconds = sorted.get(n - 1);
        }
        List<double[]> foundGaps = new ArrayList<>();
        double threshold = 1.5 * medianCadenceSeconds;
        for (int i = 1; i < frames.size(); i++) {
            double dt = (frames.get(i).timestampMillis - frames.get(i - 1).timestampMillis) / 1000.0;
            if (medianCadenceSeconds > 0 && dt > threshold) foundGaps.add(new double[]{i - 1, dt});
        }
        this.gaps = Collections.unmodifiableList(foundGaps);
        this.spanSeconds = frames.size() < 2 ? 0.0
                : (frames.get(frames.size() - 1).timestampMillis - frames.get(0).timestampMillis) / 1000.0;
        long totalExposure = 0;
        boolean allExposure = !frames.isEmpty();
        for (TransientFrameInfo f : frames) {
            if (f.exposureMillis > 0) totalExposure += f.exposureMillis;
            else allExposure = false;
        }
        long lastExposure = frames.isEmpty() ? 0 : Math.max(0, frames.get(frames.size() - 1).exposureMillis);
        long elapsed = spanSeconds > 0 ? Math.round(spanSeconds * 1000.0) + lastExposure : 0;
        this.exposedFraction = allExposure && elapsed > 0 ? Math.min(1.0, totalExposure / (double) elapsed) : 0.0;
        Map<String, Integer> sources = new LinkedHashMap<>();
        for (TransientFrameInfo f : frames) sources.merge(f.timeSource, 1, Integer::sum);
        this.timeSourceCounts = Collections.unmodifiableMap(sources);
    }

    /**
     * Scans a folder for readable image frames, reading headers and JPEG EXIF only. Files in
     * subfolders are ignored; files with other extensions are listed as skipped when no image
     * reader handles them.
     *
     * @param folder folder to scan
     * @return inventory
     * @throws IOException when the folder cannot be listed
     * @throws IllegalArgumentException when the folder is missing, not a directory or has no readable frames
     */
    public static TransientInventory scan(File folder) throws IOException {
        return scan(folder, null, null);
    }

    /** Scans a folder, optionally decoding camera RAW through Siril; RAW is skipped when no decoder is given. */
    static TransientInventory scan(File folder, TransientRawSupport.Decoder rawDecoder, String rawDecoderText)
            throws IOException {
        return scan(folder, rawDecoder, rawDecoderText, Set.of());
    }

    /**
     * Scans a folder, optionally decoding camera RAW through Siril and leaving out named files.
     * Excluded files are listed in {@link #skippedFiles} with the reason.
     *
     * @param folder folder to scan
     * @param rawDecoder RAW decoder, or null when RAW files are skipped
     * @param rawDecoderText decoder description, or null
     * @param excludedFileNames file names in the folder to leave out, or null for none
     * @return inventory
     * @throws IOException when the folder cannot be listed
     * @throws IllegalArgumentException when the folder is missing, not a directory or has no readable frames
     */
    static TransientInventory scan(File folder, TransientRawSupport.Decoder rawDecoder, String rawDecoderText,
                                   Set<String> excludedFileNames) throws IOException {
        return scan(folder, rawDecoder, rawDecoderText, excludedFileNames, TransientPreparedFrames.none());
    }

    /**
     * Scans a folder like {@link #scan(File, TransientRawSupport.Decoder, String, Set)}, taking camera RAW frames
     * converted in an earlier run from {@code saved}: such a frame is kept even without a decoder and reads its
     * pixels from the saved frame. Like a RAW frame still to decode, it has its approximate header size.
     *
     * @param folder folder to scan
     * @param rawDecoder RAW decoder, or null when RAW files without a saved frame are skipped
     * @param rawDecoderText decoder description, or null
     * @param excludedFileNames file names in the folder to leave out, or null for none
     * @param saved frames converted in earlier runs, or null for none
     * @return inventory
     * @throws IOException when the folder cannot be listed
     * @throws IllegalArgumentException when the folder is missing, not a directory or has no readable frames
     */
    static TransientInventory scan(File folder, TransientRawSupport.Decoder rawDecoder, String rawDecoderText,
                                   Set<String> excludedFileNames, TransientPreparedFrames saved) throws IOException {
        TransientPreparedFrames converted = saved == null ? TransientPreparedFrames.none() : saved;
        if (folder == null || !folder.isDirectory()) {
            throw new IllegalArgumentException("Fixed-camera folder not found: " + folder);
        }
        List<File> candidates = candidateFiles(folder);
        Set<String> excluded = excludedFileNames == null ? Set.of() : excludedFileNames;
        List<TransientFrameInfo> raw = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Set<String> formats = new TreeSet<>();
        for (File file : candidates) {
            if (excluded.contains(file.getName())) {
                skipped.add(file.getName() + " (excluded: other frame size or type)");
                continue;
            }
            String ext = extension(file);
            if (TransientFits.supports(ext)) {
                try {
                    raw.add(TransientFits.probe(file));
                    formats.add("FITS");
                } catch (IOException failure) {
                    skipped.add(file.getName() + " (" + failure.getMessage() + ")");
                }
                continue;
            }
            boolean isRaw = TransientRawSupport.isRaw(ext);
            TransientPreparedFrames.Saved savedFrame = isRaw ? converted.lookup(file) : null;
            if (isRaw && rawDecoder == null && savedFrame == null) {
                skipped.add(file.getName() + " (camera raw: configure Siril to decode RAW files)");
                continue;
            }
            int width, height;
            long timestamp;
            boolean fromCamera = false;
            String timeSource;
            long exposure = -1;
            String exposureSource = null;
            if (isRaw) {
                ExifReader.Metadata exif = ExifReader.readRaw(file);
                // Header dimensions are optional: Siril's decoded FITS supplies the exact size later. A frame
                // converted in an earlier run also keeps its header size here, so that the early check compares it
                // with the frames still to decode; the run takes its exact size after that check.
                width = exif.width > 0 ? exif.width / 2 : 0;
                height = exif.height > 0 ? exif.height / 2 : 0;
                if (exif.timestampMillis != null) {
                    timestamp = exif.timestampMillis;
                    fromCamera = true;
                    timeSource = exif.timeSource != null ? exif.timeSource + " (RAW)" : "EXIF (RAW)";
                } else {
                    timestamp = file.lastModified();
                    timeSource = "file modification time";
                }
                if (exif.exposureMillis != null) {
                    exposure = exif.exposureMillis;
                    exposureSource = exif.exposureSource;
                }
            } else {
                int[] size = imageSize(file);
                if (size == null) {
                    skipped.add(file.getName() + " (unreadable image)");
                    continue;
                }
                width = size[0];
                height = size[1];
                if (ext.equals("jpg") || ext.equals("jpeg")) {
                    ExifReader.Metadata exif = ExifReader.read(file);
                    if (exif.timestampMillis != null) {
                        timestamp = exif.timestampMillis;
                        fromCamera = true;
                        timeSource = exif.timeSource;
                    } else {
                        timestamp = file.lastModified();
                        timeSource = "file modification time";
                    }
                    if (exif.exposureMillis != null) {
                        exposure = exif.exposureMillis;
                        exposureSource = exif.exposureSource;
                    }
                } else {
                    timestamp = file.lastModified();
                    timeSource = "file modification time";
                }
            }
            formats.add(ext.toUpperCase(Locale.ROOT));
            raw.add(new TransientFrameInfo(0, file, ext.toUpperCase(Locale.ROOT), width, height, timestamp,
                    fromCamera, timeSource, exposure, exposureSource));
        }
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("No readable fixed-camera image frames in " + folder
                    + (skipped.isEmpty() ? "" : " (" + skipped.size() + " unsupported or unreadable files)"));
        }
        raw.sort((a, b) -> {
            int byTime = Long.compare(a.timestampMillis, b.timestampMillis);
            return byTime != 0 ? byTime : a.fileName.compareToIgnoreCase(b.fileName);
        });
        List<TransientFrameInfo> frames = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            TransientFrameInfo f = raw.get(i);
            TransientFrameInfo frame = new TransientFrameInfo(i, f.file, f.format, f.width, f.height,
                    f.timestampMillis, f.fromCameraClock, f.timeSource, f.exposureMillis, f.exposureSource);
            TransientPreparedFrames.Saved savedFrame = TransientRawSupport.isRaw(extension(f.file))
                    ? converted.lookup(f.file) : null;
            if (savedFrame != null) frame.pixelFile = savedFrame.frame();
            frames.add(frame);
        }
        List<String> formatList = new ArrayList<>(formats);
        return new TransientInventory(folder, frames, skipped, formatList, rawDecoderText);
    }

    /** One of the frames on its own, for example to decode it alone; the frame record is shared, not copied. */
    TransientInventory only(int index) {
        return new TransientInventory(folder, List.of(frames.get(index)), List.of(), formats, rawDecoder);
    }

    /** The same frames with another camera RAW decoder description. */
    TransientInventory withRawDecoder(String description) {
        return new TransientInventory(folder, new ArrayList<>(frames), new ArrayList<>(skippedFiles), formats,
                description);
    }

    TransientInventory without(java.util.Map<Integer, String> failed) {
        if (failed == null || failed.isEmpty()) return this;
        List<TransientFrameInfo> kept = new ArrayList<>();
        for (TransientFrameInfo f : frames) {
            if (failed.containsKey(f.index)) continue;
            TransientFrameInfo nf = new TransientFrameInfo(kept.size(), f.file, f.format, f.width, f.height,
                    f.timestampMillis, f.fromCameraClock, f.timeSource, f.exposureMillis, f.exposureSource);
            nf.pixelFile = f.pixelFile;
            nf.fitsScale = f.fitsScale;
            kept.add(nf);
        }
        List<String> newSkipped = new ArrayList<>(skippedFiles);
        for (Map.Entry<Integer, String> e : failed.entrySet()) {
            int idx = e.getKey();
            String name = idx >= 0 && idx < frames.size() ? frames.get(idx).fileName : ("frame " + idx);
            newSkipped.add(name + " (" + e.getValue() + ")");
        }
        return new TransientInventory(folder, kept, newSkipped, formats, rawDecoder);
    }

    /** Returns the lower-case extension of a file, or an empty string. */
    static String extension(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Reads an image's width and height from its header without decoding pixels.
     *
     * @param file image file
     * @return {width, height}, or null when no reader recognizes the file
     */
    static int[] imageSize(File file) {
        if (TransientFits.supports(extension(file))) {
            try {
                var info = TransientFits.probe(file);
                return new int[]{info.width, info.height};
            } catch (IOException failure) {
                return null;
            }
        }
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            if (in == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                return w > 0 && h > 0 ? new int[]{w, h} : null;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    /** All supported files in stable name order, also used to check a saved calibration. */
    static List<File> candidateFiles(File folder) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) throw new IOException("Cannot list " + folder);
        List<File> candidates = new ArrayList<>();
        for (File f : files) {
            if (!f.isFile()) continue;
            String ext = extension(f);
            if (isStandardImage(ext) || TransientRawSupport.isRaw(ext)) candidates.add(f);
        }
        candidates.sort(Comparator.comparing(File::getName));
        return candidates;
    }
}
