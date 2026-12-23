/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import java.io.File;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * One fixed-camera input frame with its file, format, size, recorded time and exposure.
 */
public final class TransientFrameInfo {
    /** Sequence index in time order, starting at zero. */
    public final int index;
    /** Frame file. */
    public final File file;
    /** File name without directories. */
    public final String fileName;
    /** Upper-case format name from the file extension. */
    public final String format;
    /** Frame width in pixels. */
    public int width;
    /** Frame height in pixels. */
    public int height;
    /** Effective timestamp in milliseconds; recorded wall time as UTC when from EXIF or FITS, else file time. */
    public final long timestampMillis;
    /** True when the timestamp came from camera EXIF or another recorded camera time. */
    public final boolean fromCameraClock;
    /** Human-readable time source. */
    public final String timeSource;
    /** Exposure duration in milliseconds, or -1 when unknown. */
    public final long exposureMillis;
    /** Human-readable exposure source, or null when unknown. */
    public final String exposureSource;
    /** File to decode for analysis pixels: the original image or its half-size RAW mono cache. */
    public File pixelFile;
    /** Shared conversion for original FITS inputs, set before the first analysis pass. */
    TransientFits.Scale fitsScale;

    /**
     * Creates a frame record.
     *
     * @param index sequence index
     * @param file frame file
     * @param format format name
     * @param width width in pixels
     * @param height height in pixels
     * @param timestampMillis effective timestamp in milliseconds
     * @param fromCameraClock true when timestamp came from the camera clock
     * @param timeSource time source text
     * @param exposureMillis exposure in milliseconds or -1
     * @param exposureSource exposure source text or null
     */
    public TransientFrameInfo(int index, File file, String format, int width, int height, long timestampMillis,
                              boolean fromCameraClock, String timeSource, long exposureMillis, String exposureSource) {
        this.index = index;
        this.file = file;
        this.fileName = file.getName();
        this.format = format;
        this.width = width;
        this.height = height;
        this.timestampMillis = timestampMillis;
        this.fromCameraClock = fromCameraClock;
        this.timeSource = timeSource;
        this.exposureMillis = exposureMillis;
        this.exposureSource = exposureSource;
        this.pixelFile = file;
    }

    /**
     * Returns the recorded time as ISO text. With an offset applied, camera-clock times are shown
     * in UTC; otherwise the recorded clock value is shown without a zone.
     *
     * @param clockOffsetSeconds camera clock offset east of UTC in seconds, or null
     * @return formatted time text
     */
    public String timeText(Double clockOffsetSeconds) {
        long ms = timestampMillis;
        if (clockOffsetSeconds != null && fromCameraClock) ms -= Math.round(clockOffsetSeconds * 1000.0);
        LocalDateTime ldt = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneOffset.UTC);
        String base = ldt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        return clockOffsetSeconds != null && fromCameraClock ? base + "Z" : base;
    }
}
