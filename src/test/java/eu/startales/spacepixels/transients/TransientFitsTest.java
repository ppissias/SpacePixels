/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Original FITS frames must have consistent intensities, timing and geometry on every camera pass. */
public class TransientFitsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private static File write(File folder, String name, Object data, Object... cards) throws Exception {
        File file = new File(folder, name);
        try (Fits fits = new Fits()) {
            var hdu = Fits.makeHDU(data);
            Header h = hdu.getHeader();
            for (int i = 0; i < cards.length; i += 2) {
                String key = (String) cards[i];
                if (cards[i + 1] instanceof Number number) h.addValue(key, number.doubleValue(), null);
                else h.addValue(key, (String) cards[i + 1], null);
            }
            fits.addHDU(hdu);
            fits.write(file);
        }
        return file;
    }

    @Test
    public void rgbMeanPrecedesRoundingAndHeadersControlExposureOrderAndPreview() throws Exception {
        File folder = temporary.newFolder();
        short[][][] data = {{{1, 2, 3}, {4, 5, 6}}, {{2, 2, 3}, {4, 5, 6}}, {{2, 2, 3}, {7, 5, 6}}};
        write(folder, "a.fit", data, "DATE-OBS", "2026-08-13T00:00:20.125456", "EXPTIME", 1.25,
                "EXPOSURE", 10, "ROWORDER", "TOP-DOWN");
        write(folder, "z.FITS", data, "DATE-OBS", "2026-08-12", "TIME-OBS", "23:59:55.125",
                "EXPOSURE", 20, "BSCALE", 2, "BZERO", 10);
        assertEquals(1, TransientFrameProbe.frameSets(folder).size());
        var inv = TransientInventory.scan(folder);
        assertEquals(List.of("FITS"), inv.formats);
        assertEquals(25, inv.medianCadenceSeconds, 0);
        var first = inv.frames.get(0);
        assertEquals("z.FITS", first.fileName);
        assertEquals(20_000, first.exposureMillis);
        assertEquals("2026-08-13T06:59:55.125Z", first.timeText(-25200.0));
        assertEquals(1250, inv.frames.get(1).exposureMillis);
        var scale = TransientFits.plan(inv, TransientProgress.lines(null));
        assertEquals(1.0, scale.multiplier(), 0);
        short[][] mono = TransientFits.read(first.file, scale);
        assertArrayEquals(new short[]{20, 20, 22}, mono[0]);
        assertArrayEquals(new short[]{13, 14, 16}, mono[1]);
        assertArrayEquals(new short[]{2, 2, 3}, TransientFits.read(inv.frames.get(1).file, scale)[0]);
        try (var preview = TransientSampleFrames.open(folder, null)) {
            assertEquals(3, preview.load(0).getWidth());
            assertEquals(2, preview.load(0).getHeight());
        }
    }

    @Test
    public void sharedScalePreservesRelativeBrightnessAcrossNormalizedAndUnsignedInputs() throws Exception {
        File folder = temporary.newFolder();
        File dark = write(folder, "a.fts", new float[][]{{0.25f, 0.5f}});
        File light = write(folder, "b.FIT", new float[][][]{{{0.5f, 1}}, {{0.5f, 1}}, {{0.5f, 1}}});
        File unsigned = write(folder, "c.fits", new short[][]{{Short.MIN_VALUE, Short.MAX_VALUE}}, "BZERO", 32768);
        var inv = TransientInventory.scan(folder);
        assertEquals(3, inv.frames.size());
        assertFalse(inv.frames.get(0).fromCameraClock);
        var scale = TransientFits.plan(inv, TransientProgress.lines(null));
        assertArrayEquals(new short[]{8192, 16384}, TransientFits.read(dark, scale)[0]);
        assertArrayEquals(new short[]{16384, 32767}, TransientFits.read(light, scale)[0]);
        assertArrayEquals(new short[]{0, 32767}, TransientFits.read(unsigned, scale)[0]);
    }

    @Test
    public void negativeAndWideIntegerSamplesDoNotWrapOrClip() throws Exception {
        File folder = temporary.newFolder();
        File f = write(folder, "a.fits", new int[][]{{-1000, 49000, 99000}});
        var inv = TransientInventory.scan(folder);
        var scale = TransientFits.plan(inv, TransientProgress.lines(null));
        short[] row = TransientFits.read(f, scale)[0];
        assertEquals(0, row[0]);
        assertEquals(16384, row[1], 1);
        assertEquals(32767, row[2]);
    }

    @Test
    public void rejectsCubesAndNonfiniteSamples() throws Exception {
        File folder = temporary.newFolder();
        write(folder, "cube.fits", new short[4][3][2]);
        write(folder, "bad.fits", new float[][]{{Float.NaN, 1}});
        var inv = TransientInventory.scan(folder);
        assertEquals(1, inv.skippedFiles.size());
        assertEquals(1, inv.frames.size());
        assertThrows(IOException.class, () -> TransientFits.plan(inv, TransientProgress.lines(null)));
    }

    @Test
    public void savedCandidatesKeepTheFitsScaleWithoutScanningAgain() throws Exception {
        File images = temporary.newFolder(), folder = temporary.newFolder();
        SyntheticFixedCameraFolder.write(images, true);
        for (var frame : TransientInventory.scan(images).frames) {
            short[][] pixels = TransientImageReader.readGray(frame);
            write(folder, frame.fileName + ".fits", pixels, "DATE-OBS", frame.timeText(null),
                    "EXPTIME", 15, "BSCALE", 256, "ROWORDER", "TOP-DOWN");
        }
        var request = new TransientRequest(folder, null, null, false, null, false, new CameraSettings(),
                AutoTuneProfile.MEDIUM, null, false, false, false, false, null, false, false);
        var first = TransientsService.run(request.withStorage(new TransientRequest.Storage(true, false, false, null)), null);
        assertFalse(first.events.isEmpty());
        List<String> log = new ArrayList<>();
        var copy = TransientsService.run(request.withStorage(new TransientRequest.Storage(false, true, true, null)), log::add);
        assertFalse(log.stream().anyMatch(line -> line.contains("Measuring FITS")));
        assertEquals(first.inventory.frames.get(0).fitsScale, copy.inventory.frames.get(0).fitsScale);
        assertEquals(first.events.size(), copy.events.size());
        assertEquals(-1L, Files.mismatch(first.outputFolder.toPath().resolve("reference_frame.jpg"),
                copy.outputFolder.toPath().resolve("reference_frame.jpg")));
    }
}
