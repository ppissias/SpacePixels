/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.MotionModel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Creates small synthetic fixed-camera JPEG sequences for the transient service and CLI tests:
 * moving stars under a known rotation model, an injected meteor streak, a dotted trail and a
 * point flash, with minimal EXIF capture times and exposures written into each JPEG.
 */
public final class SyntheticFixedCameraFolder {
    /** Width of the synthetic frames. */
    public static final int WIDTH = 320;
    /** Height of the synthetic frames. */
    public static final int HEIGHT = 240;
    /** Time between frame starts in milliseconds. */
    public static final long CADENCE_MILLIS = 40_000L;
    /** Exposure duration written to EXIF in milliseconds. */
    public static final long EXPOSURE_MILLIS = 15_000L;
    /** Frame at which a single-frame meteor streak is injected. */
    public static final int METEOR_FRAME = 7;
    /** Frame at which a dotted trail is injected. */
    public static final int DOTTED_FRAME = 11;
    /** Frame at which a point flash is injected. */
    public static final int POINT_FRAME = 9;
    /** First frame of the optional two-frame satellite streak track. */
    public static final int TRACK_FRAME = 4;
    /** Number of frames in the synthetic sequence. */
    public static final int FRAME_COUNT = 15;
    private static final double SKY = 100.0;
    private static final double NOISE = 2.0;
    private static final MotionModel MODEL = new MotionModel(Math.log(1500.0), WIDTH / 2.0, HEIGHT / 2.0,
            2.60, 0.0, 0, 0, 0, 1.0, "");
    private static final double[][] BASES;
    private static final double[][] AMPS;
    private static final DateTimeFormatter EXIF_DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss");

    /** Positions of the three injected events, filled during generation. */
    public static final class Injected {
        /** Meteor start/end coordinates, or null. */
        public double[] meteor;
        /** Dotted trail start/end coordinates, or null. */
        public double[] dotted;
        /** Point flash coordinates, or null. */
        public double[] point;
        /** Two-frame track start/end coordinates, or null. */
        public double[] track;
    }

    static {
        Random random = new Random(7);
        List<double[]> bases = new ArrayList<>();
        List<double[]> amps = new ArrayList<>();
        int guard = 0;
        while (bases.size() < 14 && guard++ < 10000) {
            double x = 45 + random.nextDouble() * (WIDTH - 90);
            double y = 45 + random.nextDouble() * (HEIGHT - 90);
            boolean ok = true;
            for (int k = 0; k < FRAME_COUNT; k++) {
                double[] p = MODEL.predict(x, y, k * CADENCE_MILLIS / 1000.0);
                if (p[0] < 22 || p[1] < 22 || p[0] > WIDTH - 23 || p[1] > HEIGHT - 23) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                bases.add(new double[]{x, y});
                amps.add(new double[]{70 + random.nextDouble() * 80});
            }
        }
        BASES = bases.toArray(new double[0][]);
        AMPS = amps.toArray(new double[0][]);
    }

    private SyntheticFixedCameraFolder() {
    }

    /** Returns the true star positions in frame k. */
    public static double[][] starsAt(int k) {
        double[][] out = new double[BASES.length][];
        for (int i = 0; i < out.length; i++) {
            out[i] = MODEL.predict(BASES[i][0], BASES[i][1], k * CADENCE_MILLIS / 1000.0);
        }
        return out;
    }

    /**
     * Writes the synthetic sequence of JPEG frames into a folder and returns the injected
     * geometry.
     *
     * @param folder folder to create or fill
     * @param withEvents true to inject the meteor, dotted trail and point flash
     * @return injected event geometry
     * @throws IOException when a frame cannot be written
     */
    public static Injected write(File folder, boolean withEvents) throws IOException {
        return write(folder, withEvents, false);
    }

    /**
     * Writes the synthetic sequence, optionally with the meteor, dotted trail and point flash and
     * with a two-frame satellite streak track in frames {@link #TRACK_FRAME} and
     * {@link #TRACK_FRAME}{@code + 1}.
     *
     * @param folder folder to create or fill
     * @param withEvents true to inject the meteor, dotted trail and point flash
     * @param withTrack true to inject a two-frame streak track
     * @return injected event geometry
     * @throws IOException when a frame cannot be written
     */
    public static Injected write(File folder, boolean withEvents, boolean withTrack) throws IOException {
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create " + folder);
        Injected injected = new Injected();
        List<double[]> taken = new ArrayList<>();
        if (withEvents) {
            injected.meteor = findLine(METEOR_FRAME, 60.0, taken);
            taken.add(injected.meteor);
            injected.dotted = findLine(DOTTED_FRAME, 72.0, taken);
            taken.add(injected.dotted);
            injected.point = findPoint(POINT_FRAME, taken);
        }
        if (withTrack) {
            // Each frame sees a streak of the same length at the object's speed over the 40 s cadence.
            double streakLength = 40.0;
            double separation = streakLength * CADENCE_MILLIS / (double) EXPOSURE_MILLIS;
            injected.track = findLine(TRACK_FRAME, separation + streakLength, taken);
            taken.add(injected.track);
        }
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 22, 0, 0);
        for (int k = 0; k < FRAME_COUNT; k++) {
            double[][] img = new double[HEIGHT][WIDTH];
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) img[y][x] = SKY;
            }
            double[][] stars = starsAt(k);
            for (int i = 0; i < stars.length; i++) addGaussian(img, stars[i][0], stars[i][1], AMPS[i][0], 1.0);
            if (withEvents && k == METEOR_FRAME) {
                addStreak(img, injected.meteor[0], injected.meteor[1], injected.meteor[2], injected.meteor[3], 55.0, 1.0);
            }
            if (withEvents && k == DOTTED_FRAME) {
                for (int i = 0; i < 5; i++) {
                    double t = i / 4.0;
                    addGaussian(img, injected.dotted[0] + (injected.dotted[2] - injected.dotted[0]) * t,
                            injected.dotted[1] + (injected.dotted[3] - injected.dotted[1]) * t, 95.0, 1.0);
                }
            }
            if (withEvents && k == POINT_FRAME) {
                addGaussian(img, injected.point[0], injected.point[1], 75.0, 1.0);
            }
            if (withTrack && (k == TRACK_FRAME || k == TRACK_FRAME + 1)) {
                double dx = injected.track[2] - injected.track[0], dy = injected.track[3] - injected.track[1];
                double total = Math.hypot(dx, dy);
                double ux = dx / total, uy = dy / total;
                double streakLength = 40.0;
                double separation = streakLength * CADENCE_MILLIS / (double) EXPOSURE_MILLIS;
                double startAlong = k == TRACK_FRAME ? 0.0 : separation;
                double sx = injected.track[0] + ux * startAlong, sy = injected.track[1] + uy * startAlong;
                addStreak(img, sx, sy, sx + ux * streakLength, sy + uy * streakLength, 70.0, 1.0);
            }
            Random noise = new Random(500 + k);
            BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) {
                    int v = (int) Math.round(img[y][x] + noise.nextGaussian() * NOISE);
                    v = Math.max(0, Math.min(255, v));
                    int rgb = (v << 16) | (v << 8) | v;
                    image.setRGB(x, y, rgb);
                }
            }
            LocalDateTime time = start.plusSeconds(k * CADENCE_MILLIS / 1000L);
            File frame = new File(folder, String.format("frame_%04d.jpg", k));
            writeJpegWithExif(frame, image, time, 0, 15, 1);
        }
        return injected;
    }

    /** Adds a 2D Gaussian spot. */
    private static void addGaussian(double[][] img, double cx, double cy, double amp, double sigma) {
        int r = (int) Math.ceil(4 * sigma) + 2;
        int x0 = Math.max(0, (int) Math.floor(cx) - r), x1 = Math.min(WIDTH - 1, (int) Math.ceil(cx) + r);
        int y0 = Math.max(0, (int) Math.floor(cy) - r), y1 = Math.min(HEIGHT - 1, (int) Math.ceil(cy) + r);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x - cx, dy = y - cy;
                img[y][x] += amp * Math.exp(-(dx * dx + dy * dy) / (2 * sigma * sigma));
            }
        }
    }

    /** Adds a straight uniform Gaussian-cross-section streak. */
    private static void addStreak(double[][] img, double x0, double y0, double x1, double y1,
                                  double amp, double sigmaW) {
        double length = Math.hypot(x1 - x0, y1 - y0);
        double ux = (x1 - x0) / length, uy = (y1 - y0) / length;
        int r = (int) Math.ceil(4 * sigmaW) + 2;
        int minX = Math.max(0, (int) Math.floor(Math.min(x0, x1)) - r);
        int maxX = Math.min(WIDTH - 1, (int) Math.ceil(Math.max(x0, x1)) + r);
        int minY = Math.max(0, (int) Math.floor(Math.min(y0, y1)) - r);
        int maxY = Math.min(HEIGHT - 1, (int) Math.ceil(Math.max(y0, y1)) + r);
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                double rx = x - x0, ry = y - y0;
                double t = rx * ux + ry * uy;
                double perp = -rx * uy + ry * ux;
                if (t < 0 || t > length) continue;
                double along = Math.min(1.0, Math.min(t / 2.0, (length - t) / 2.0));
                img[y][x] += amp * Math.exp(-perp * perp / (2 * sigmaW * sigmaW)) * along;
            }
        }
    }

    /** Finds a line clear of stars and earlier injections in frame k. */
    private static double[] findLine(int k, double length, List<double[]> taken) {
        for (int y = 32; y <= HEIGHT - 32; y += 6) {
            for (int x = 32; x <= WIDTH - 32; x += 6) {
                for (int a = 0; a < 16; a++) {
                    double ang = a * Math.PI / 16.0;
                    double x1 = x + Math.cos(ang) * length;
                    double y1 = y + Math.sin(ang) * length;
                    if (x1 < 25 || y1 < 25 || x1 > WIDTH - 26 || y1 > HEIGHT - 26) continue;
                    if (clear(k, x, y, x1, y1, 26.0) && clearOfTaken(x, y, x1, y1, taken)) {
                        return new double[]{x, y, x1, y1};
                    }
                }
            }
        }
        throw new IllegalStateException("No free line in synthetic frame " + k);
    }

    /** Finds a point clear of stars and earlier injections in frame k. */
    private static double[] findPoint(int k, List<double[]> taken) {
        for (int y = 32; y <= HEIGHT - 32; y += 6) {
            for (int x = 32; x <= WIDTH - 32; x += 6) {
                if (clear(k, x, y, x, y, 26.0) && clearOfTaken(x, y, x, y, taken)) return new double[]{x, y};
            }
        }
        throw new IllegalStateException("No free point in synthetic frame " + k);
    }

    /** Returns whether a segment is far enough from all stars in frames k-1..k+1. */
    private static boolean clear(int k, double x0, double y0, double x1, double y1, double minDistance) {
        for (double t = 0; t <= 1.0001; t += 0.05) {
            double px = x0 + (x1 - x0) * t, py = y0 + (y1 - y0) * t;
            for (int f = Math.max(0, k - 1); f <= Math.min(FRAME_COUNT - 1, k + 1); f++) {
                for (double[] s : starsAt(f)) {
                    if (Math.hypot(s[0] - px, s[1] - py) < minDistance) return false;
                }
            }
        }
        return true;
    }

    /** Returns whether a segment stays away from earlier injected lines and points. */
    private static boolean clearOfTaken(double x0, double y0, double x1, double y1, List<double[]> taken) {
        for (double[] t : taken) {
            if (t.length == 2) {
                if (pointSegment(t[0], t[1], x0, y0, x1, y1) < 18.0) return false;
            } else {
                if (segmentDistance(x0, y0, x1, y1, t[0], t[1], t[2], t[3]) < 18.0) return false;
            }
        }
        return true;
    }

    /** Distance from a point to a segment. */
    private static double pointSegment(double px, double py, double x0, double y0, double x1, double y1) {
        double dx = x1 - x0, dy = y1 - y0;
        double len2 = dx * dx + dy * dy;
        double t = len2 > 0 ? Math.max(0, Math.min(1, ((px - x0) * dx + (py - y0) * dy) / len2)) : 0;
        return Math.hypot(px - (x0 + dx * t), py - (y0 + dy * t));
    }

    /** Minimum distance between two segments, approximated by sampled endpoints and midpoints. */
    private static double segmentDistance(double ax, double ay, double bx, double by,
                                          double cx, double cy, double dx, double dy) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i <= 20; i++) {
            double t = i / 20.0;
            double px = ax + (bx - ax) * t, py = ay + (by - ay) * t;
            best = Math.min(best, pointSegment(px, py, cx, cy, dx, dy));
        }
        return best;
    }

    /** Writes a JPEG with a minimal EXIF APP1 containing time and exposure tags. */
    static void writeJpegWithExif(File file, BufferedImage image, LocalDateTime time, int subSec,
                                  int exposureNumerator, int exposureDenominator) throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", jpeg);
        byte[] jpg = jpeg.toByteArray();
        byte[] exif = buildExif(time, subSec, exposureNumerator, exposureDenominator);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(jpg, 0, 2); // SOI
            out.write(0xFF);
            out.write(0xE1);
            int len = exif.length + 2;
            out.write((len >> 8) & 0xFF);
            out.write(len & 0xFF);
            out.write(exif);
            out.write(jpg, 2, jpg.length - 2);
        }
    }

    /** Builds APP1 payload Exif\0\0 + TIFF with IFD0 pointing to Exif IFD. */
    private static byte[] buildExif(LocalDateTime time, int subSec, int num, int den) {
        String date = time.format(EXIF_DATE);
        byte[] dateBytes = (date + "\0").getBytes(StandardCharsets.US_ASCII);
        byte[] subBytes = (String.format("%02d", subSec) + "\0").getBytes(StandardCharsets.US_ASCII);
        int ifd0Offset = 8;
        int ifd0Size = 2 + 2 * 12 + 4;
        int exifOffset = ifd0Offset + ifd0Size;
        int exifSize = 2 + 3 * 12 + 4;
        int dataOffset = exifOffset + exifSize;
        int dateOff = dataOffset;
        int subOff = dateOff + dateBytes.length;
        if ((subOff & 1) == 1) subOff++;
        int rationalOff = subOff + subBytes.length;
        if ((rationalOff & 1) == 1) rationalOff++;
        int total = rationalOff + 8;
        byte[] tiff = new byte[total];
        tiff[0] = 'I';
        tiff[1] = 'I';
        put16(tiff, 2, 42);
        put32(tiff, 4, ifd0Offset);
        int p = ifd0Offset;
        put16(tiff, p, 2);
        p += 2;
        p = entry(tiff, p, 0x8769, 4, 1, exifOffset);
        p = entryAscii(tiff, p, 0x0132, dateBytes.length, dateOff);
        put32(tiff, p, 0);
        p = exifOffset;
        put16(tiff, p, 3);
        p += 2;
        p = entryAscii(tiff, p, 0x9003, dateBytes.length, dateOff);
        p = entryAscii(tiff, p, 0x9291, subBytes.length, subOff);
        p = entry(tiff, p, 0x829A, 5, 1, rationalOff);
        put32(tiff, p, 0);
        System.arraycopy(dateBytes, 0, tiff, dateOff, dateBytes.length);
        System.arraycopy(subBytes, 0, tiff, subOff, subBytes.length);
        put32(tiff, rationalOff, num);
        put32(tiff, rationalOff + 4, den);
        byte[] payload = new byte[6 + tiff.length];
        payload[0] = 'E';
        payload[1] = 'x';
        payload[2] = 'i';
        payload[3] = 'f';
        payload[4] = 0;
        payload[5] = 0;
        System.arraycopy(tiff, 0, payload, 6, tiff.length);
        return payload;
    }

    private static int entry(byte[] b, int p, int tag, int type, int count, int value) {
        put16(b, p, tag);
        put16(b, p + 2, type);
        put32(b, p + 4, count);
        put32(b, p + 8, value);
        return p + 12;
    }

    private static int entryAscii(byte[] b, int p, int tag, int count, int offset) {
        put16(b, p, tag);
        put16(b, p + 2, 2);
        put32(b, p + 4, count);
        put32(b, p + 8, offset);
        return p + 12;
    }

    private static void put16(byte[] b, int p, int v) {
        b[p] = (byte) (v & 255);
        b[p + 1] = (byte) ((v >> 8) & 255);
    }

    private static void put32(byte[] b, int p, int v) {
        b[p] = (byte) (v & 255);
        b[p + 1] = (byte) ((v >> 8) & 255);
        b[p + 2] = (byte) ((v >> 16) & 255);
        b[p + 3] = (byte) ((v >> 24) & 255);
    }
}
