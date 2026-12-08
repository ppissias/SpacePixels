/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.LazyFrameList;
import eu.startales.spacepixels.util.DebugOutput;
import io.github.ppissias.jtransient.engine.ImageFrame;
import io.github.ppissias.jtransient.engine.JTransientEngine;
import io.github.ppissias.jtransient.execution.CancellationScope;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.ImageHDU;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.AbstractList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Adaptive, bounded-memory FITS frame store implementing both {@link JTransientEngine.FrameLoader} and a reloadable
 * read-only {@link LazyFrameList} for live views, reports and frame-check boards.
 *
 * <p>When the session's frames fit comfortably inside the configured cache budget, loaded frames stay resident in
 * memory with zero extra disk I/O while rejected frames are evicted immediately upon
 * {@link #onFramesSelected(int[])}. When the session exceeds that budget, residency switches to a small bounded LRU
 * cache and {@link #loadRows(int, int, int)} reads only the requested row bands via {@link ImageHDU#getTiler()},
 * verifying file stamps on every reload so pixels stay bit-identical throughout the run.</p>
 */
public final class SessionFrameStore implements JTransientEngine.FrameLoader {

    /** Minimum working cache size in bounded streaming mode so hot report/live-view reads avoid thrashing. */
    private static final long MIN_BOUNDED_CACHE_BYTES = 64L << 20;
    /** Maximum working cache size in bounded streaming mode. */
    private static final long MAX_BOUNDED_CACHE_BYTES = 256L << 20;
    /** Target frames to retain in bounded streaming mode when frame size is modest. */
    private static final int BOUNDED_CACHE_FRAMES = 4;

    /** Read-only file identity checked on reloads so modified inputs fail rather than mix versions. */
    private record Stamp(long bytes, FileTime modified, Object fileKey) {
        /** Reads file attributes from disk. */
        static Stamp read(Path path) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            return new Stamp(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
        }
    }

    private final FitsFileInformation[] files;
    private final Path[] paths;
    private final Stamp[] stamps;
    private final FrameExclusions excluded;
    private final long fullCacheThresholdBytes;
    private final long boundedCacheLimitBytes;
    private final Consumer<short[][]> firstFramePreview;
    private final AtomicBoolean firstFramePreviewed = new AtomicBoolean();

    private final Object cacheLock = new Object();
    /** Access-ordered LRU cache of raw (unpainted) FITS pixel arrays keyed by input index. */
    private final LinkedHashMap<Integer, short[][]> cache = new LinkedHashMap<>(16, 0.75f, true);
    private long cachedBytes;
    private long activeCacheLimitBytes;
    private BitSet keptIndices;

    private final AtomicLong fullReads = new AtomicLong();
    private final AtomicLong rowReads = new AtomicLong();
    private final AtomicLong cacheHits = new AtomicLong();

    /**
     * Captures frame paths and file stamps before the run begins.
     *
     * @param files session frames in sequence order
     * @param excluded user-excluded frames
     * @param trailSearchEnabled whether trailed faint-mover search is enabled (reserves extra room for the cube)
     * @param firstFramePreview optional callback invoked once with frame 0's pixels on first load, or null
     */
    public SessionFrameStore(FitsFileInformation[] files, FrameExclusions excluded, boolean trailSearchEnabled,
                             Consumer<short[][]> firstFramePreview) throws IOException {
        this(files, excluded, defaultFullCacheThreshold(Runtime.getRuntime().maxMemory(), trailSearchEnabled),
                firstFramePreview);
    }

    /** Constructor with explicit full-cache threshold in bytes, for deterministic unit testing. */
    SessionFrameStore(FitsFileInformation[] files, FrameExclusions excluded, long fullCacheThresholdBytes,
                      Consumer<short[][]> firstFramePreview) throws IOException {
        this.files = Objects.requireNonNull(files, "files").clone();
        this.excluded = excluded == null ? FrameExclusions.none() : excluded;
        this.fullCacheThresholdBytes = Math.max(0L, fullCacheThresholdBytes);
        this.firstFramePreview = firstFramePreview;
        this.paths = new Path[this.files.length];
        this.stamps = new Stamp[this.files.length];
        long estimatedTotalBytes = 0L;
        long maxFrameBytes = 0L;
        for (int i = 0; i < this.files.length; i++) {
            CancellationScope.check();
            Path path = Path.of(this.files[i].getFilePath());
            this.paths[i] = path;
            this.stamps[i] = Stamp.read(path);
            long frameBytes = Math.max(0L, (long) this.files[i].getSizeWidth() * this.files[i].getSizeHeight() * Short.BYTES);
            estimatedTotalBytes += frameBytes;
            if (frameBytes > maxFrameBytes) {
                maxFrameBytes = frameBytes;
            }
        }
        long bounded = Math.min(MAX_BOUNDED_CACHE_BYTES,
                Math.max(MIN_BOUNDED_CACHE_BYTES, maxFrameBytes * BOUNDED_CACHE_FRAMES));
        this.boundedCacheLimitBytes = Math.min(bounded, Math.max(maxFrameBytes, fullCacheThresholdBytes));
        this.activeCacheLimitBytes = estimatedTotalBytes <= this.fullCacheThresholdBytes
                ? this.fullCacheThresholdBytes
                : this.boundedCacheLimitBytes;
        if (DebugOutput.isEnabled()) {
            DebugOutput.println("SessionFrameStore -> " + this.files.length + " frames (~"
                    + (estimatedTotalBytes >> 20) + " MiB), mode="
                    + (estimatedTotalBytes <= this.fullCacheThresholdBytes ? "resident" : "bounded")
                    + ", cacheLimit=" + (this.activeCacheLimitBytes >> 20) + " MiB");
        }
    }

    /** Returns whether the session currently fits within the full-RAM resident cache budget. */
    public boolean isResidentMode() {
        synchronized (cacheLock) {
            return activeCacheLimitBytes >= fullCacheThresholdBytes && fullCacheThresholdBytes > 0L;
        }
    }

    /** Chooses the session size below which all kept frames remain cached in RAM without extra disk I/O. */
    static long defaultFullCacheThreshold(long maxHeap, boolean trailSearchEnabled) {
        if (maxHeap <= 0L) return 0L;
        double share = trailSearchEnabled ? 0.35 : 0.45;
        return (long) (maxHeap * share);
    }

    /** Loads one frame for JTransient, serving from cache when resident or reading from FITS on demand. */
    @Override
    public ImageFrame load(int inputPosition) throws Exception {
        short[][] pixels = getPixels(inputPosition);
        FitsFileInformation info = files[inputPosition];
        String name = paths[inputPosition].getFileName().toString();
        return new ImageFrame(inputPosition, name, pixels, info.getObservationTimestamp(),
                info.getExposureDurationMillis(), excluded.isExcluded(name));
    }

    /**
     * Reads {@code rowCount} consecutive rows starting at {@code startRow} of {@code inputPosition}. Uses the cached
     * full matrix when resident; otherwise reads only the requested rows via {@link ImageHDU#getTiler()}.
     */
    @Override
    public short[][] loadRows(int inputPosition, int startRow, int rowCount) throws Exception {
        CancellationScope.check();
        short[][] resident = getCached(inputPosition);
        if (resident != null) {
            cacheHits.incrementAndGet();
            short[][] slice = new short[rowCount][];
            System.arraycopy(resident, startRow, slice, 0, rowCount);
            return slice;
        }
        if (shouldCache(inputPosition)) {
            short[][] loaded = getPixels(inputPosition);
            short[][] slice = new short[rowCount][];
            System.arraycopy(loaded, startRow, slice, 0, rowCount);
            return slice;
        }
        Path path = paths[inputPosition];
        Stamp stamp = stamps[inputPosition];
        checkUnchanged(path, stamp);
        rowReads.incrementAndGet();
        try (Fits fits = new Fits(path.toFile())) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            if (hdu instanceof ImageHDU imageHdu && hdu.getBitPix() == 16) {
                int[] axes = imageHdu.getAxes();
                if (axes != null && axes.length == 2 && startRow >= 0 && startRow + rowCount <= axes[0]) {
                    int width = axes[1];
                    short[] flat = new short[rowCount * width];
                    imageHdu.getTiler().getTile(flat, new int[]{startRow, 0}, new int[]{rowCount, width});
                    checkUnchanged(path, stamp);
                    short[][] rows = new short[rowCount][width];
                    for (int r = 0; r < rowCount; r++) {
                        System.arraycopy(flat, r * width, rows[r], 0, width);
                    }
                    return rows;
                }
            }
            Object kernel = hdu.getKernel();
            if (!(kernel instanceof short[][] full)) {
                throw new IOException("Cannot process: Expected short[][] but found "
                        + (kernel == null ? "null" : kernel.getClass()));
            }
            checkUnchanged(path, stamp);
            short[][] slice = new short[rowCount][];
            System.arraycopy(full, startRow, slice, 0, rowCount);
            return slice;
        }
    }

    /**
     * Immediately evicts rejected frames once quality control chooses the kept set, and re-evaluates whether the
     * remaining kept frames fit within the full-resident threshold.
     */
    @Override
    public void onFramesSelected(int[] keptInputPositions) {
        BitSet kept = new BitSet(files.length);
        long keptBytes = 0L;
        if (keptInputPositions != null) {
            for (int pos : keptInputPositions) {
                if (pos >= 0 && pos < files.length) {
                    kept.set(pos);
                    keptBytes += Math.max(0L, (long) files[pos].getSizeWidth() * files[pos].getSizeHeight() * Short.BYTES);
                }
            }
        }
        long evictedBytes = 0L;
        int evictedCount = 0;
        synchronized (cacheLock) {
            this.keptIndices = kept;
            this.activeCacheLimitBytes = keptBytes <= fullCacheThresholdBytes
                    ? fullCacheThresholdBytes
                    : boundedCacheLimitBytes;
            Iterator<Map.Entry<Integer, short[][]>> it = cache.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, short[][]> entry = it.next();
                if (!kept.get(entry.getKey())) {
                    long bytes = matrixBytes(entry.getValue());
                    cachedBytes -= bytes;
                    evictedBytes += bytes;
                    evictedCount++;
                    it.remove();
                }
            }
            evictToLimitLocked();
        }
        if (DebugOutput.isEnabled()) {
            DebugOutput.println("SessionFrameStore after QC -> kept=" + kept.cardinality() + "/" + files.length
                    + ", evictedRejected=" + evictedCount + " (" + (evictedBytes >> 20) + " MiB)"
                    + ", resident=" + (residentFrameBytes() >> 20) + " MiB, cacheLimit="
                    + (activeCacheLimitBytes >> 20) + " MiB");
        }
    }

    /** Returns the exact pixel bytes currently held in this store's cache. */
    @Override
    public long residentFrameBytes() {
        synchronized (cacheLock) {
            return cachedBytes;
        }
    }

    /** Returns an immutable, reloadable {@link LazyFrameList} view over all session frames in sequence order. */
    public LazyFrameList asFrameList() {
        return new StoreFrameList();
    }

    /** Number of full-frame FITS reads performed by this store. */
    public long fullReadCount() {
        return fullReads.get();
    }

    /** Number of partial row-band FITS reads performed by this store. */
    public long rowReadCount() {
        return rowReads.get();
    }

    /** Number of frame or row requests satisfied from the in-memory cache. */
    public long cacheHitCount() {
        return cacheHits.get();
    }

    /** Returns the full raw pixel matrix for {@code index}, reading from FITS on cache miss. */
    public short[][] getPixels(int index) throws IOException {
        CancellationScope.check();
        short[][] resident = getCached(index);
        if (resident != null) {
            cacheHits.incrementAndGet();
            return resident;
        }
        short[][] loaded = readFullFrame(index);
        if (index == 0 && firstFramePreview != null && firstFramePreviewed.compareAndSet(false, true)) {
            firstFramePreview.accept(loaded);
        }
        putIfAdmitted(index, loaded);
        return loaded;
    }

    /** Reads one full 16-bit monochrome FITS frame from disk, verifying its file stamp before and after reading. */
    private short[][] readFullFrame(int index) throws IOException {
        Path path = paths[index];
        Stamp stamp = stamps[index];
        checkUnchanged(path, stamp);
        fullReads.incrementAndGet();
        try (Fits fits = new Fits(path.toFile())) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            Object kernel = hdu.getKernel();
            if (!(kernel instanceof short[][] pixels)) {
                throw new IOException("Cannot process: Expected short[][] but found "
                        + (kernel == null ? "null" : kernel.getClass()));
            }
            checkUnchanged(path, stamp);
            return pixels;
        } catch (IOException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("Failed to read FITS frame " + path.getFileName() + ": " + failure.getMessage(), failure);
        }
    }

    /** Looks up a cached frame under lock, refreshing LRU order. */
    private short[][] getCached(int index) {
        synchronized (cacheLock) {
            return cache.get(index);
        }
    }

    /** Whether a full-frame load of {@code index} would be retained in the cache (full-resident mode for kept frames). */
    private boolean shouldCache(int index) {
        synchronized (cacheLock) {
            if (keptIndices != null && !keptIndices.get(index)) {
                return false;
            }
            return activeCacheLimitBytes >= fullCacheThresholdBytes && fullCacheThresholdBytes > 0L;
        }
    }

    /** Stores {@code pixels} in the bounded LRU cache if its frame is eligible and fits the active limit. */
    private void putIfAdmitted(int index, short[][] pixels) {
        long bytes = matrixBytes(pixels);
        synchronized (cacheLock) {
            if (keptIndices != null && !keptIndices.get(index)) {
                return;
            }
            if (bytes <= 0L || bytes > activeCacheLimitBytes) {
                return;
            }
            short[][] previous = cache.put(index, pixels);
            if (previous != null) {
                cachedBytes -= matrixBytes(previous);
            }
            cachedBytes += bytes;
            evictToLimitLocked();
        }
    }

    /** Evicts least-recently-used entries until {@link #cachedBytes} fits within {@link #activeCacheLimitBytes}. */
    private void evictToLimitLocked() {
        Iterator<Map.Entry<Integer, short[][]>> it = cache.entrySet().iterator();
        while (cachedBytes > activeCacheLimitBytes && it.hasNext()) {
            Map.Entry<Integer, short[][]> eldest = it.next();
            cachedBytes -= matrixBytes(eldest.getValue());
            it.remove();
        }
    }

    /** Ensures the backing file has not been modified since the run started. */
    private static void checkUnchanged(Path path, Stamp expected) throws IOException {
        Stamp actual = Stamp.read(path);
        if (!actual.equals(expected)) {
            throw new IOException("Frame file changed during detection: " + path.getFileName());
        }
    }

    /** Exact pixel payload bytes of one 16-bit image matrix. */
    private static long matrixBytes(short[][] pixels) {
        return pixels == null || pixels.length == 0 || pixels[0] == null ? 0L
                : (long) pixels.length * pixels[0].length * Short.BYTES;
    }

    /** Immutable random-access list view backed by the enclosing {@link SessionFrameStore}. */
    private final class StoreFrameList extends AbstractList<short[][]> implements LazyFrameList {
        @Override
        public int size() {
            return files.length;
        }

        @Override
        public short[][] get(int index) {
            if (index < 0 || index >= files.length) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + files.length);
            }
            try {
                return getPixels(index);
            } catch (IOException failure) {
                throw new UncheckedIOException("Failed to reload frame " + new File(files[index].getFilePath()).getName(), failure);
            }
        }
    }
}
