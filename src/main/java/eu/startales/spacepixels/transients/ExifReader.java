/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Reads the capture time and exposure duration from a JPEG file's EXIF APP1 segment using Java
 * only. The reader stops at the start of image data, so it does not decode the frame.
 */
final class ExifReader {
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss");
    private static final int TAG_DATETIME = 0x0132;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_DATETIME_ORIGINAL = 0x9003;
    private static final int TAG_DATETIME_DIGITIZED = 0x9004;
    private static final int TAG_SUBSEC_ORIGINAL = 0x9291;
    private static final int TAG_EXPOSURE_TIME = 0x829A;

    /** EXIF values read from one JPEG file; fields are null when absent. */
    static final class Metadata {
        /** Capture timestamp in milliseconds, with the recorded wall time encoded as UTC. */
        Long timestampMillis;
        /** Exposure duration in milliseconds, or null. */
        Long exposureMillis;
        /** Human-readable source of the timestamp, or null. */
        String timeSource;
        /** Human-readable source of the exposure, or null. */
        String exposureSource;
        /** Image width from EXIF PixelXDimension when present, else 0. */
        int width;
        /** Image height from EXIF PixelYDimension when present, else 0. */
        int height;
    }

    private ExifReader() {
    }

    /**
     * Reads EXIF time and exposure from a JPEG file. A file that is not JPEG or has no readable
     * EXIF returns metadata with null fields.
     *
     * @param file JPEG file
     * @return metadata, never null
     */
    static Metadata read(File file) {
        Metadata out = new Metadata();
        try (InputStream raw = new BufferedInputStream(new FileInputStream(file))) {
            int b0 = raw.read();
            int b1 = raw.read();
            if (b0 != 0xFF || b1 != 0xD8) return out;
            while (true) {
                int markerPrefix = raw.read();
                if (markerPrefix == -1) break;
                if (markerPrefix != 0xFF) continue;
                int marker = raw.read();
                while (marker == 0xFF) marker = raw.read();
                if (marker == -1) break;
                if (marker == 0xD9 || marker == 0xDA) break;
                if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) continue;
                int lenHi = raw.read(), lenLo = raw.read();
                if (lenHi < 0 || lenLo < 0) break;
                int length = (lenHi << 8) | lenLo;
                if (length < 2) break;
                int payload = length - 2;
                if (marker == 0xE1 && payload >= 6) {
                    byte[] data = raw.readNBytes(payload);
                    if (data.length == payload && data[0] == 'E' && data[1] == 'x' && data[2] == 'i'
                            && data[3] == 'f' && data[4] == 0 && data[5] == 0) {
                        parseTiff(data, 6, out);
                        if (out.timestampMillis != null || out.exposureMillis != null) return out;
                    }
                } else {
                    long skipped = raw.skip(payload);
                    if (skipped != payload) break;
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Unreadable EXIF falls back to file metadata; detection does not depend on it.
        }
        return out;
    }

    /** Reads EXIF time, exposure and dimensions from a camera RAW file without decoding pixels. */
    static Metadata readRaw(File file) {
        Metadata out = new Metadata();
        try (InputStream raw = new BufferedInputStream(new FileInputStream(file))) {
            long length = Math.max(0, file.length());
            byte[] data = raw.readNBytes((int) Math.min(length, 8L * 1024 * 1024));
            if (data.length >= 8 && ((data[0] == 'I' && data[1] == 'I') || (data[0] == 'M' && data[1] == 'M'))) {
                parseTiff(data, 0, out);
                return out;
            }
            for (String box : new String[]{"CMT1", "CMT2"}) {
                for (int i = 4; i + 4 <= data.length - 8; i++) {
                    if (data[i] != box.charAt(0) || data[i + 1] != box.charAt(1)
                            || data[i + 2] != box.charAt(2) || data[i + 3] != box.charAt(3)) continue;
                    int size = ((data[i - 4] & 0xFF) << 24) | ((data[i - 3] & 0xFF) << 16)
                            | ((data[i - 2] & 0xFF) << 8) | (data[i - 1] & 0xFF);
                    if (size < 16 || i + 4 + (size - 8) > data.length) continue;
                    parseTiff(data, i + 4, out);
                    if (out.timestampMillis != null || out.exposureMillis != null || out.width > 0) return out;
                }
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return out;
    }

    /** Parses a TIFF structure starting at offset inside the APP1 payload. */
    private static void parseTiff(byte[] data, int tiffStart, Metadata out) {
        if (tiffStart + 8 > data.length) return;
        boolean little;
        if (data[tiffStart] == 'I' && data[tiffStart + 1] == 'I') little = true;
        else if (data[tiffStart] == 'M' && data[tiffStart + 1] == 'M') little = false;
        else return;
        int magic = readU16(data, tiffStart + 2, little);
        if (magic != 42 && magic != 0x4F52 && magic != 0x5352) return;
        long ifd0 = readU32(data, tiffStart + 4, little);
        if (ifd0 < 8 || tiffStart + ifd0 + 2 > data.length) return;
        int base = tiffStart;
        int count = readU16(data, base + (int) ifd0, little);
        long exifOffset = -1;
        String dateTime = null;
        int pos = base + (int) ifd0 + 2;
        for (int i = 0; i < count && pos + 12 <= data.length; i++, pos += 12) {
            int tag = readU16(data, pos, little);
            int type = readU16(data, pos + 2, little);
            long n = readU32(data, pos + 4, little);
            if (tag == TAG_EXIF_IFD && type == 4 && n >= 1) {
                exifOffset = readU32(data, pos + 8, little);
            } else if (tag == TAG_DATETIME && type == 2) {
                dateTime = readAscii(data, base, pos, n, little);
            }
        }
        String original = null, digitized = null, subSec = null;
        Long exposureMs = null;
        if (exifOffset > 0 && base + exifOffset + 2 <= data.length) {
            int ecount = readU16(data, base + (int) exifOffset, little);
            int epos = base + (int) exifOffset + 2;
            for (int i = 0; i < ecount && epos + 12 <= data.length; i++, epos += 12) {
                int tag = readU16(data, epos, little);
                int type = readU16(data, epos + 2, little);
                long n = readU32(data, epos + 4, little);
                if (tag == TAG_DATETIME_ORIGINAL && type == 2) {
                    original = readAscii(data, base, epos, n, little);
                } else if (tag == TAG_DATETIME_DIGITIZED && type == 2) {
                    digitized = readAscii(data, base, epos, n, little);
                } else if (tag == TAG_SUBSEC_ORIGINAL && type == 2) {
                    subSec = readAscii(data, base, epos, n, little);
                } else if ((tag == 0xA002 || tag == 0xA003) && (type == 4 || type == 3) && n >= 1) {
                    int v = type == 4 ? (int) readU32(data, epos + 8, little) : readU16(data, epos + 8, little);
                    if (tag == 0xA002) out.width = v; else out.height = v;
                } else if (tag == TAG_EXPOSURE_TIME && type == 5 && n >= 1) {
                    long offset = readU32(data, epos + 8, little);
                    long at = base + offset;
                    if (at + 8 <= data.length) {
                        long num = readU32(data, (int) at, little);
                        long den = readU32(data, (int) at + 4, little);
                        if (den > 0 && num > 0) {
                            double seconds = (double) num / (double) den;
                            exposureMs = Math.max(1L, Math.round(seconds * 1000.0));
                        }
                    }
                }
            }
        }
        String chosen = original != null ? original : digitized != null ? digitized : dateTime;
        if (chosen != null) {
            LocalDateTime dt = parseDate(chosen);
            if (dt != null) {
                long ms = dt.toInstant(ZoneOffset.UTC).toEpochMilli();
                if (subSec != null && !subSec.isBlank()) {
                    try {
                        ms += Math.round(Double.parseDouble("0." + subSec.trim()) * 1000.0);
                    } catch (NumberFormatException ignored) {
                        // Keep whole-second precision.
                    }
                }
                out.timestampMillis = ms;
                out.timeSource = original != null ? "EXIF DateTimeOriginal"
                        : digitized != null ? "EXIF DateTimeDigitized" : "EXIF DateTime";
            }
        }
        if (exposureMs != null) {
            out.exposureMillis = exposureMs;
            out.exposureSource = "EXIF ExposureTime";
        }
    }

    /** Reads an ASCII tag value, trimming trailing NUL and spaces. */
    private static String readAscii(byte[] data, int base, int entryPos, long count, boolean little) {
        if (count <= 0 || count > 256) return null;
        int start;
        byte[] bytes;
        if (count <= 4) {
            start = entryPos + 8;
            bytes = new byte[(int) count];
            System.arraycopy(data, start, bytes, 0, bytes.length);
        } else {
            long offset = readU32(data, entryPos + 8, little);
            long at = base + offset;
            if (at < 0 || at + count > data.length) return null;
            bytes = new byte[(int) count];
            System.arraycopy(data, (int) at, bytes, 0, bytes.length);
        }
        int end = bytes.length;
        while (end > 0 && (bytes[end - 1] == 0 || bytes[end - 1] == ' ')) end--;
        return new String(bytes, 0, end, StandardCharsets.US_ASCII);
    }

    /** Parses the EXIF date format, returning null when invalid. */
    private static LocalDateTime parseDate(String value) {
        try {
            return LocalDateTime.parse(value.trim(), DATE_FORMAT);
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    /** Reads an unsigned 16-bit value in the TIFF byte order. */
    private static int readU16(byte[] data, int pos, boolean little) {
        if (pos < 0 || pos + 2 > data.length) return 0;
        int a = data[pos] & 0xFF, b = data[pos + 1] & 0xFF;
        return little ? a | (b << 8) : (a << 8) | b;
    }

    /** Reads an unsigned 32-bit value in the TIFF byte order. */
    private static long readU32(byte[] data, int pos, boolean little) {
        if (pos < 0 || pos + 4 > data.length) return 0;
        long a = data[pos] & 0xFFL, b = data[pos + 1] & 0xFFL, c = data[pos + 2] & 0xFFL, d = data[pos + 3] & 0xFFL;
        return little ? a | (b << 8) | (c << 16) | (d << 24) : (a << 24) | (b << 16) | (c << 8) | d;
    }
}
