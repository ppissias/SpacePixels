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
import java.util.ArrayList;
import java.util.List;

/**
 * Reads capture time, exposure and dimensions from EXIF/TIFF structures with Java only, without
 * decoding pixels: JPEG APP1, TIFF-based camera RAW (including raw IFD dimensions) and Canon CR3
 * CMT1/CMT2 boxes.
 */
final class ExifReader {
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss");
    private static final int TAG_DATETIME = 0x0132;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_DATETIME_ORIGINAL = 0x9003;
    private static final int TAG_DATETIME_DIGITIZED = 0x9004;
    private static final int TAG_SUBSEC_ORIGINAL = 0x9291;
    private static final int TAG_EXPOSURE_TIME = 0x829A;

    /** EXIF values read from one file; fields are null when absent. */
    static final class Metadata {
        /** Capture timestamp in milliseconds, with the recorded wall time encoded as UTC. */
        Long timestampMillis;
        /** Exposure duration in milliseconds, or null. */
        Long exposureMillis;
        /** Human-readable source of the timestamp, or null. */
        String timeSource;
        /** Human-readable source of the exposure, or null. */
        String exposureSource;
        /** Full image width (EXIF, raw IFD or IFD0); 0 when absent. */
        int width;
        /** Full image height (EXIF, raw IFD or IFD0); 0 when absent. */
        int height;
        /** True when an IFD, SubIFD or CR3 box lies beyond the header window that was read. */
        boolean needsMoreData;
    }

    /** Values parsed from one TIFF/EXIF IFD chain before merging. */
    private static final class Parsed {
        String original, digitized, subSec, dateTime;
        Long exposureMillis;
        int exifWidth, exifHeight, ifdWidth, ifdHeight, rawWidth, rawHeight;
    }

    private ExifReader() {
    }

    /** Reads EXIF time and exposure from a JPEG file. A file without readable EXIF returns null fields. */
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
                        parseTiff(data, 6, out, false);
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

    /** Reads EXIF time, exposure and full-size dimensions from a camera RAW file without decoding pixels. */
    static Metadata readRaw(File file) {
        Metadata out = new Metadata();
        try (InputStream raw = new BufferedInputStream(new FileInputStream(file))) {
            long length = Math.max(0, file.length());
            int max = (int) Math.min(length, 8L * 1024 * 1024);
            int prefix = Math.min(max, 1024 * 1024);
            byte[] data = raw.readNBytes(prefix);
            parseRawInto(data, out);
            if ((out.width <= 0 || out.timestampMillis == null || out.exposureMillis == null
                    || out.needsMoreData) && prefix < max) {
                // Metadata beyond the usual first megabyte: retry with the full header window.
                byte[] rest = raw.readNBytes(max - prefix);
                byte[] all = new byte[prefix + rest.length];
                System.arraycopy(data, 0, all, 0, prefix);
                System.arraycopy(rest, 0, all, prefix, rest.length);
                Metadata full = new Metadata();
                parseRawInto(all, full);
                return full;
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return out;
    }

    /** Parses a RAW header window: TIFF-based files directly, CR3 from its CMT boxes. */
    private static void parseRawInto(byte[] data, Metadata out) {
        if (data.length >= 8 && ((data[0] == 'I' && data[1] == 'I') || (data[0] == 'M' && data[1] == 'M'))) {
            parseTiff(data, 0, out, false);
            return;
        }
        // CR3: CMT1 is the IFD0 metadata; CMT2's IFD0 is the EXIF IFD itself. Parse both and merge;
        // CMT2 carries DateTimeOriginal/SubSecTimeOriginal/ExposureTime and allows the other tags directly.
        int cmt1 = findCmtBox(data, "CMT1", 4);
        if (cmt1 >= 0) parseTiff(data, cmt1, out, false); else out.needsMoreData = true;
        int cmt2 = findCmtBox(data, "CMT2", 4);
        if (cmt2 >= 0) parseTiff(data, cmt2, out, true); else out.needsMoreData = true;
    }

    /** Returns the TIFF start just after the first valid CMT1/CMT2 box whose payload is a TIFF header, or -1. */
    private static int findCmtBox(byte[] data, String type, int from) {
        byte b0 = (byte) type.charAt(0), b1 = (byte) type.charAt(1), b2 = (byte) type.charAt(2), b3 = (byte) type.charAt(3);
        for (int i = Math.max(4, from); i + 12 <= data.length; i++) {
            if (data[i] != b0 || data[i + 1] != b1 || data[i + 2] != b2 || data[i + 3] != b3) continue;
            int size = ((data[i - 4] & 0xFF) << 24) | ((data[i - 3] & 0xFF) << 16)
                    | ((data[i - 2] & 0xFF) << 8) | (data[i - 1] & 0xFF);
            if (size < 16 || i - 4 + size > data.length) continue;
            int at = i + 4;
            boolean tiff = (data[at] == 'I' && data[at + 1] == 'I') || (data[at] == 'M' && data[at + 1] == 'M');
            if (tiff) return at;
        }
        return -1;
    }

    /**
     * Parses a TIFF structure starting at offset and merges it into a metadata record. CMT2 passes
     * directExif because its IFD0 is itself the EXIF IFD.
     */
    private static void parseTiff(byte[] data, int tiffStart, Metadata out, boolean directExif) {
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
        Parsed parsed = new Parsed();
        long exifOffset = -1;
        List<Long> subIfds = new ArrayList<>();
        int pos = base + (int) ifd0 + 2;
        for (int i = 0; i < count && pos + 12 <= data.length; i++, pos += 12) {
            int tag = readU16(data, pos, little);
            int type = readU16(data, pos + 2, little);
            long n = readU32(data, pos + 4, little);
            if (tag == TAG_EXIF_IFD && type == 4 && n >= 1) {
                exifOffset = readU32(data, pos + 8, little);
            } else if (tag == TAG_DATETIME && type == 2) {
                parsed.dateTime = readAscii(data, base, pos, n, little);
            } else if (tag == 0x0100 && (type == 3 || type == 4) && n >= 1) {
                parsed.ifdWidth = intValue(data, base, pos, type, n, little);
            } else if (tag == 0x0101 && (type == 3 || type == 4) && n >= 1) {
                parsed.ifdHeight = intValue(data, base, pos, type, n, little);
            } else if (tag == 0x014A && (type == 3 || type == 4 || type == 13) && n >= 1) {
                if (n == 1) {
                    subIfds.add(type == 3 ? (long) readU16(data, pos + 8, little) : readU32(data, pos + 8, little));
                } else if (type == 4 || type == 13) {
                    long off = readU32(data, pos + 8, little);
                    if (off > 0 && base + off + 4 * n <= data.length) {
                        for (int k = 0; k < n; k++) subIfds.add(readU32(data, base + (int) off + 4 * k, little));
                    } else {
                        out.needsMoreData = true;
                    }
                }
            }
            if (directExif) parseExifTag(data, base, pos, tag, type, n, little, parsed);
        }
        if (exifOffset > 0 && base + exifOffset + 2 <= data.length) {
            int ecount = readU16(data, base + (int) exifOffset, little);
            int epos = base + (int) exifOffset + 2;
            for (int i = 0; i < ecount && epos + 12 <= data.length; i++, epos += 12) {
                int tag = readU16(data, epos, little);
                int type = readU16(data, epos + 2, little);
                long n = readU32(data, epos + 4, little);
                parseExifTag(data, base, epos, tag, type, n, little, parsed);
            }
        } else if (exifOffset > 0) {
            out.needsMoreData = true;
        }
        parseRawSubIfds(data, base, little, subIfds, parsed, out);

        // Merge time: DateTimeOriginal (with subseconds) wins over Digitized and plain DateTime.
        if (parsed.original != null) {
            applyTime(out, parsed.original, parsed.subSec, "EXIF DateTimeOriginal");
        } else if (parsed.digitized != null && out.timestampMillis == null) {
            applyTime(out, parsed.digitized, parsed.subSec, "EXIF DateTimeDigitized");
        } else if (parsed.dateTime != null && out.timestampMillis == null) {
            applyTime(out, parsed.dateTime, null, "EXIF DateTime");
        }
        if (parsed.exposureMillis != null) {
            out.exposureMillis = parsed.exposureMillis;
            out.exposureSource = "EXIF ExposureTime";
        }
        // Full-size raw IFD (NewSubfileType bit 0 clear) wins; else EXIF PixelX/Y; else IFD0.
        int w = 0, h = 0;
        if (parsed.rawWidth > 0 && parsed.rawHeight > 0) {
            w = parsed.rawWidth;
            h = parsed.rawHeight;
        } else if (parsed.exifWidth > 0 && parsed.exifHeight > 0) {
            w = parsed.exifWidth;
            h = parsed.exifHeight;
        } else if (parsed.ifdWidth > 0 && parsed.ifdHeight > 0) {
            w = parsed.ifdWidth;
            h = parsed.ifdHeight;
        }
        if (w > 0 && h > 0 && (out.width == 0 || (long) w * h >= (long) out.width * out.height)) {
            out.width = w;
            out.height = h;
        }
    }

    private static void applyTime(Metadata out, String value, String subSec, String source) {
        LocalDateTime dt = parseDate(value);
        if (dt == null) return;
        long ms = dt.toInstant(ZoneOffset.UTC).toEpochMilli();
        if (subSec != null && !subSec.isBlank()) {
            try {
                ms += Math.round(Double.parseDouble("0." + subSec.trim()) * 1000.0);
            } catch (NumberFormatException ignored) {
                // Keep whole-second precision.
            }
        }
        out.timestampMillis = ms;
        out.timeSource = source;
    }

    private static void parseRawSubIfds(byte[] data, int base, boolean little, List<Long> subIfds, Parsed parsed,
                                        Metadata out) {
        for (long sub : subIfds) {
            int at = base + (int) sub;
            if (at < 0 || at + 2 > data.length) {
                out.needsMoreData = true;
                continue;
            }
            int sc = readU16(data, at, little);
            long subfileType = 0L; // TIFF default: full-resolution image
            int sw = 0, sh = 0;
            int sp = at + 2;
            for (int i = 0; i < sc; i++, sp += 12) {
                if (sp + 12 > data.length) {
                    out.needsMoreData = true;
                    break;
                }
                int tag = readU16(data, sp, little);
                int type = readU16(data, sp + 2, little);
                long n = readU32(data, sp + 4, little);
                if (tag == 0x00FE && (type == 3 || type == 4) && n >= 1) {
                    subfileType = intValue(data, base, sp, type, n, little);
                } else if (tag == 0x0100 && (type == 3 || type == 4) && n >= 1) {
                    sw = intValue(data, base, sp, type, n, little);
                } else if (tag == 0x0101 && (type == 3 || type == 4) && n >= 1) {
                    sh = intValue(data, base, sp, type, n, little);
                }
            }
            if ((subfileType & 1L) == 0L && sw > 0 && sh > 0
                    && (long) sw * sh > (long) parsed.rawWidth * parsed.rawHeight) {
                parsed.rawWidth = sw;
                parsed.rawHeight = sh;
            }
        }
    }

    /** Parses one EXIF IFD entry, shared by the 0x8769 IFD and CMT2's direct IFD0. */
    private static void parseExifTag(byte[] data, int base, int pos, int tag, int type, long n, boolean little,
                                     Parsed parsed) {
        if (tag == TAG_DATETIME_ORIGINAL && type == 2) {
            parsed.original = readAscii(data, base, pos, n, little);
        } else if (tag == TAG_DATETIME_DIGITIZED && type == 2) {
            parsed.digitized = readAscii(data, base, pos, n, little);
        } else if (tag == TAG_SUBSEC_ORIGINAL && type == 2) {
            parsed.subSec = readAscii(data, base, pos, n, little);
        } else if ((tag == 0xA002 || tag == 0xA003) && (type == 4 || type == 3) && n >= 1) {
            int v = intValue(data, base, pos, type, n, little);
            if (tag == 0xA002) parsed.exifWidth = v; else parsed.exifHeight = v;
        } else if (tag == TAG_EXPOSURE_TIME && (type == 5 || type == 10) && n >= 1) {
            long offset = readU32(data, pos + 8, little);
            long at = base + offset;
            if (at + 8 <= data.length) {
                long num = readU32(data, (int) at, little);
                long den = readU32(data, (int) at + 4, little);
                if (den > 0 && num > 0) {
                    double seconds = (double) num / (double) den;
                    parsed.exposureMillis = Math.max(1L, Math.round(seconds * 1000.0));
                }
            }
        }
    }

    private static int intValue(byte[] data, int base, int pos, int type, long n, boolean little) {
        if (type == 3) {
            if (n == 1) return readU16(data, pos + 8, little);
            long off = readU32(data, pos + 8, little);
            return readU16(data, base + (int) off, little);
        }
        if (n == 1) return (int) readU32(data, pos + 8, little);
        long off = readU32(data, pos + 8, little);
        return (int) readU32(data, base + (int) off, little);
    }

    /** Reads an ASCII tag value, trimming trailing NUL and spaces. */
    private static String readAscii(byte[] data, int base, int entryPos, long count, boolean little) {
        if (count <= 0 || count > 256) return null;
        byte[] bytes;
        if (count <= 4) {
            bytes = new byte[(int) count];
            System.arraycopy(data, entryPos + 8, bytes, 0, bytes.length);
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
