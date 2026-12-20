/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Synthetic TIFF/NEF and CR3 metadata tests, plus RAW admission without header dimensions. */
public class TransientRawMetadataTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    private static void u16(byte[] b, int at, boolean little, int v) {
        if (little) {
            b[at] = (byte) v;
            b[at + 1] = (byte) (v >> 8);
        } else {
            b[at] = (byte) (v >> 8);
            b[at + 1] = (byte) v;
        }
    }

    private static void u32(byte[] b, int at, boolean little, long v) {
        if (little) {
            b[at] = (byte) v;
            b[at + 1] = (byte) (v >> 8);
            b[at + 2] = (byte) (v >> 16);
            b[at + 3] = (byte) (v >> 24);
        } else {
            b[at] = (byte) (v >> 24);
            b[at + 1] = (byte) (v >> 16);
            b[at + 2] = (byte) (v >> 8);
            b[at + 3] = (byte) v;
        }
    }

    /** Writes one 12-byte TIFF entry with the value stored in the value field. */
    private static void entry(byte[] b, int at, boolean little, int tag, int type, long count, long value) {
        u16(b, at, little, tag);
        u16(b, at + 2, little, type);
        u32(b, at + 4, little, count);
        u32(b, at + 8, little, value);
    }

    /** Writes one 12-byte TIFF entry whose value bytes are stored inline in file order. */
    private static void entryInline(byte[] b, int at, boolean little, int tag, int type, long count, byte[] inline) {
        u16(b, at, little, tag);
        u16(b, at + 2, little, type);
        u32(b, at + 4, little, count);
        System.arraycopy(inline, 0, b, at + 8, Math.min(4, inline.length));
    }

    private static void writeIfd(byte[] b, int at, boolean little, int[][] entries) {
        u16(b, at, little, entries.length);
        for (int i = 0; i < entries.length; i++) {
            entry(b, at + 2 + 12 * i, little, entries[i][0], entries[i][1], entries[i][2], entries[i][3]);
        }
    }

    /** Minimal little- or big-endian TIFF with an IFD0 preview and a raw SubIFD. */
    private static byte[] nefTiff(boolean little, int rawWidth, int rawHeight, String dateTime,
                                  String original, String subSec, int exposureNum, int exposureDen) {
        byte[] b = new byte[360];
        b[0] = (byte) (little ? 'I' : 'M');
        b[1] = (byte) (little ? 'I' : 'M');
        u16(b, 2, little, 42);
        u32(b, 4, little, 8);
        writeIfd(b, 8, little, new int[][]{
                {0x0100, 4, 1, 160},
                {0x0101, 4, 1, 120},
                {0x0132, 2, 20, 128},
                {0x014A, 4, 2, 148},
                {0x8769, 4, 1, 256}});
        System.arraycopy(ascii(dateTime, 20), 0, b, 128, 20);
        u32(b, 148, little, 160);
        u32(b, 152, little, 208);
        writeIfd(b, 160, little, new int[][]{
                {0x00FE, 4, 1, 1},
                {0x0100, 4, 1, 800},
                {0x0101, 4, 1, 600}});
        writeIfd(b, 208, little, new int[][]{
                {0x00FE, 4, 1, 0},
                {0x0100, 4, 1, rawWidth},
                {0x0101, 4, 1, rawHeight}});
        writeIfd(b, 256, little, new int[][]{
                {0x9003, 2, 20, 320},
                {0x9004, 2, 20, 320},
                {0x829A, 5, 1, 344}});
        byte[] sub = new byte[]{0, 0, 0, 0};
        sub[0] = (byte) subSec.charAt(0);
        sub[1] = (byte) subSec.charAt(1);
        entryInline(b, 256 + 2 + 12, little, 0x9291, 2, 3, sub);
        System.arraycopy(ascii(original, 20), 0, b, 320, 20);
        u32(b, 344, little, exposureNum);
        u32(b, 348, little, exposureDen);
        return b;
    }

    private static byte[] ascii(String text, int length) {
        byte[] b = new byte[length];
        byte[] s = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(s, 0, b, 0, Math.min(s.length, length - 1));
        return b;
    }

    /** Minimal CR3 metadata TIFF; directExif places DateTimeOriginal and ExposureTime in IFD0. */
    private static byte[] cr3Tiff(boolean directExif, String dateTime, String original, String subSec,
                                  int width, int height, int num, int den) {
        byte[] b = new byte[200];
        b[0] = 'I';
        b[1] = 'I';
        u16(b, 2, true, 42);
        u32(b, 4, true, 8);
        if (!directExif) {
            writeIfd(b, 8, true, new int[][]{
                    {0x0100, 4, 1, width},
                    {0x0101, 4, 1, height},
                    {0x0132, 2, 20, 128}});
            System.arraycopy(ascii(dateTime, 20), 0, b, 128, 20);
            return b;
        }
        // CMT2: IFD0 is the EXIF IFD itself.
        long subInline = subSec.charAt(0) | ((long) subSec.charAt(1) << 8);
        writeIfd(b, 8, true, new int[][]{
                {0x0100, 3, 1, width},
                {0x0101, 3, 1, height},
                {0x0132, 2, 20, 128},
                {0x829A, 5, 1, 168},
                {0x9003, 2, 20, 148},
                {0x9291, 2, 3, (int) subInline}});
        System.arraycopy(ascii(dateTime, 20), 0, b, 128, 20);
        System.arraycopy(ascii(original, 20), 0, b, 148, 20);
        u32(b, 168, true, num);
        u32(b, 172, true, den);
        return b;
    }

    private static byte[] box(String type, byte[] payload) {
        byte[] out = new byte[8 + payload.length];
        int len = out.length;
        out[0] = (byte) (len >> 24);
        out[1] = (byte) (len >> 16);
        out[2] = (byte) (len >> 8);
        out[3] = (byte) len;
        System.arraycopy(type.getBytes(StandardCharsets.US_ASCII), 0, out, 4, 4);
        System.arraycopy(payload, 0, out, 8, payload.length);
        return out;
    }

    @Test
    public void nefRawIfdDimensionsAndExifTime() throws Exception {
        File folder = temporary.newFolder("nef_probe");
        File nef = new File(folder, "frame.NEF");
        Files.write(nef.toPath(), nefTiff(true, 6032, 4032, "2012:01:01 00:00:00",
                "2026:01:02 03:04:05", "25", 1, 125));
        ExifReader.Metadata m = ExifReader.readRaw(nef);
        assertEquals(6032, m.width);
        assertEquals(4032, m.height);
        assertEquals("EXIF DateTimeOriginal", m.timeSource);
        assertEquals(Instant.parse("2026-01-02T03:04:05.250Z").toEpochMilli(), (long) m.timestampMillis);
        assertEquals(8L, (long) m.exposureMillis);
        int[] size = TransientFrameProbe.firstFramePixelSize(folder);
        assertNotNull(size);
        assertEquals(3016, size[0]);
        assertEquals(2016, size[1]);
    }

    @Test
    public void bigEndianNefDimensions() throws Exception {
        File folder = temporary.newFolder("nef_be");
        File nef = new File(folder, "frame.NEF");
        Files.write(nef.toPath(), nefTiff(false, 5000, 4000, "2012:01:01 00:00:00",
                "2026:02:03 04:05:06", "50", 1, 50));
        int[] size = TransientFrameProbe.firstFramePixelSize(folder);
        assertNotNull(size);
        assertEquals(2500, size[0]);
        assertEquals(2000, size[1]);
        ExifReader.Metadata m = ExifReader.readRaw(nef);
        assertEquals(20L, (long) m.exposureMillis);
        assertEquals(Instant.parse("2026-02-03T04:05:06.500Z").toEpochMilli(), (long) m.timestampMillis);
    }

    @Test
    public void cr3MergesCmt1AndCmt2TimesAndDimensions() throws Exception {
        File folder = temporary.newFolder("cr3_probe");
        File cr3 = new File(folder, "frame.CR3");
        byte[] cmt1 = cr3Tiff(false, "2020:01:01 00:00:00", null, null, 6960, 4640, 1, 100);
        byte[] cmt2 = cr3Tiff(true, "2020:01:01 00:00:00", "2026:05:06 07:08:09", "75", 6960, 4640, 1, 100);
        ByteArrayOutputStream moov = new ByteArrayOutputStream();
        moov.writeBytes(box("CMT1", cmt1));
        // A decoy string in a box before CMT2 must not be mistaken for the real box.
        moov.writeBytes(box("free", "CMT2\0\0\0\0\0\0\0\0".getBytes(StandardCharsets.US_ASCII)));
        moov.writeBytes(box("CMT2", cmt2));
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(box("ftyp", new byte[8]));
        file.writeBytes(box("moov", moov.toByteArray()));
        Files.write(cr3.toPath(), file.toByteArray());
        ExifReader.Metadata m = ExifReader.readRaw(cr3);
        assertEquals(6960, m.width);
        assertEquals(4640, m.height);
        assertEquals("EXIF DateTimeOriginal", m.timeSource);
        assertEquals(Instant.parse("2026-05-06T07:08:09.750Z").toEpochMilli(), (long) m.timestampMillis);
        assertEquals(10L, (long) m.exposureMillis);
        int[] size = TransientFrameProbe.firstFramePixelSize(folder);
        assertNotNull(size);
        assertEquals(3480, size[0]);
        assertEquals(2320, size[1]);
    }

    @Test
    public void metadataBeyondTheFirstMegabyteFallsBackToFullHeaderWindow() throws Exception {
        File folder = temporary.newFolder("nef_far_subifd");
        File nef = new File(folder, "frame.NEF");
        int subOff = 1_200_000;
        byte[] b = new byte[1_300_000];
        b[0] = 'I';
        b[1] = 'I';
        u16(b, 2, true, 42);
        u32(b, 4, true, 8);
        writeIfd(b, 8, true, new int[][]{
                {0x0100, 4, 1, 160},
                {0x0101, 4, 1, 120},
                {0x0132, 2, 20, 128},
                {0x014A, 4, 1, subOff},
                {0x8769, 4, 1, 160}});
        System.arraycopy(ascii("2026:01:01 00:00:00", 20), 0, b, 128, 20);
        writeIfd(b, 160, true, new int[][]{{0x829A, 5, 1, 200}});
        u32(b, 200, true, 1);
        u32(b, 204, true, 10);
        writeIfd(b, subOff, true, new int[][]{
                {0x00FE, 4, 1, 0},
                {0x0100, 4, 1, 6000},
                {0x0101, 4, 1, 4000}});
        Files.write(nef.toPath(), b);
        ExifReader.Metadata m = ExifReader.readRaw(nef);
        assertEquals(6000, m.width);
        assertEquals(4000, m.height);
        assertEquals(100L, (long) m.exposureMillis);
        assertEquals("EXIF DateTime", m.timeSource);
    }

    @Test
    public void rawWithoutHeaderDimensionsIsAdmitted() throws Exception {
        File folder = temporary.newFolder("raw_no_header");
        Files.write(new File(folder, "frame.CR2").toPath(), new byte[]{1, 2, 3, 4, 5});
        TransientInventory inv = TransientInventory.scan(folder, new TransientRawSupport.Decoder(
                Path.of("siril-cli"), "siril test"), "siril test");
        assertEquals(1, inv.frames.size());
        assertEquals(0, inv.frames.get(0).width);
        assertEquals(0, inv.frames.get(0).height);
        assertTrue(inv.skippedFiles.isEmpty());
    }

    @Test
    public void mixedHeaderSizesAreCounted() throws Exception {
        File folder = temporary.newFolder("mixed_size_raw");
        Files.write(new File(folder, "a.NEF").toPath(), nefTiff(true, 6032, 4032, "2012:01:01 00:00:00",
                "2026:01:01 00:00:00", "00", 1, 1));
        Files.write(new File(folder, "b.NEF").toPath(), nefTiff(true, 5000, 4000, "2012:01:01 00:00:00",
                "2026:01:01 00:00:00", "00", 1, 1));
        Map<String, Integer> sizes = TransientFrameProbe.frameSizeCounts(folder);
        assertEquals(2, sizes.size());
        assertEquals(1, sizes.get("3016x2016").intValue());
        assertEquals(1, sizes.get("2500x2000").intValue());
        assertFalse(sizes.containsKey("0x0"));
    }

    @Test
    public void mixedSetsMessageNamesSmallSetsAndSuggestsLargestSet() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 515; i++) many.add("LIGHT_" + i + ".CR2");
        List<TransientFrameProbe.FrameSet> sets = new ArrayList<>(List.of(
                new TransientFrameProbe.FrameSet(2592, 1728, "CR2", many),
                new TransientFrameProbe.FrameSet(2604, 1738, "TIFF", List.of("Autosave.tif"))));
        TransientFrameProbe.sortLargestFirst(sets);
        String message = TransientFrameProbe.mixedSetsMessage(sets);
        assertTrue(message, message.contains("1 frame 2604x1738 TIFF (Autosave.tif)"));
        assertTrue(message, message.contains("515 frames 2592x1728 CR2"));
        assertTrue(message, message.contains("Use only the largest set (515 frames 2592x1728 CR2), excluding the other 1 frame"));
        assertFalse(message, message.contains("LIGHT_0"));
        assertTrue(message, message.contains("RAW and non-RAW copies of the same shots? Move one set out."));
    }

    @Test
    public void mixedSetsMessageShowsAtMostThreeNamesInSmallSets() {
        List<TransientFrameProbe.FrameSet> sets = new ArrayList<>(List.of(
                new TransientFrameProbe.FrameSet(32, 24, "JPEG",
                        List.of("a.jpg", "b.jpg", "c.jpg", "d.jpg", "e.jpg")),
                new TransientFrameProbe.FrameSet(30, 20, "NEF", List.of("f.NEF"))));
        TransientFrameProbe.sortLargestFirst(sets);
        String message = TransientFrameProbe.mixedSetsMessage(sets);
        assertTrue(message, message.contains("5 frames 32x24 JPEG (a.jpg, b.jpg, c.jpg, ...)"));
        assertTrue(message, message.contains("1 frame 30x20 NEF (f.NEF)"));
        assertTrue(message, message.contains("Use only the largest set (5 frames 32x24 JPEG), excluding the other 1 frame"));
        assertTrue(message, message.contains("RAW and JPEG copies of the same shots? Move one set out."));
    }

    /** Frame sets group by both header size and format, with the largest count first and deterministic ties. */
    @Test
    public void frameSetsGroupBySizeAndTypeLargestFirst() throws Exception {
        File folder = temporary.newFolder("frame_sets");
        Files.write(new File(folder, "a.jpg").toPath(), jpeg(32, 24));
        Files.write(new File(folder, "b.jpg").toPath(), jpeg(32, 24));
        Files.write(new File(folder, "c.png").toPath(), png(32, 24));
        Files.write(new File(folder, "d.NEF").toPath(), nefTiff(true, 64, 48, "2012:01:01 00:00:00",
                "2026:01:01 00:00:00", "00", 1, 1));
        List<TransientFrameProbe.FrameSet> sets = TransientFrameProbe.frameSets(folder);
        assertEquals(3, sets.size());
        assertEquals(2, sets.get(0).size());
        assertEquals("JPEG", sets.get(0).format);
        assertEquals(List.of("a.jpg", "b.jpg"), sets.get(0).files);
        assertEquals("PNG", sets.get(1).format);
        assertEquals("NEF", sets.get(2).format);
        assertEquals(32, sets.get(2).width);
        assertEquals(24, sets.get(2).height);
    }

    private static byte[] jpeg(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(width, height,
                java.awt.image.BufferedImage.TYPE_BYTE_GRAY), "jpg", out);
        return out.toByteArray();
    }

    private static byte[] png(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(width, height,
                java.awt.image.BufferedImage.TYPE_BYTE_GRAY), "png", out);
        return out.toByteArray();
    }
}
