/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Runs on camera RAW files whose frames an earlier run saved: they need no Siril, and they give the same events as
 * the same pixels read from ordinary images.
 */
public class TransientSavedFramesRunTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    /**
     * Stand-in RAW files with saved frames, run without Siril, give the events of the images their pixels came
     * from; a RAW file without a saved frame is skipped for want of Siril.
     */
    @Test
    public void savedFramesNeedNoSirilAndGiveTheSameEvents() throws Exception {
        File images = temporary.newFolder("images");
        SyntheticFixedCameraFolder.write(images, true);
        TransientInventory original = TransientInventory.scan(images);
        File source = temporary.newFolder("raw");
        int count = original.frames.size();
        File[] raws = new File[count];
        short[][][] pixels = new short[count][][];
        for (int i = 0; i < count; i++) {
            TransientFrameInfo frame = original.frames.get(i);
            raws[i] = SavedFramesFixture.writeRaw(source, String.format(Locale.ROOT, "IMG_%04d.CR2", i),
                    frame.timestampMillis);
            pixels[i] = TransientImageReader.readGray(frame.file);
        }
        File saved = SavedFramesFixture.save(source, raws, pixels);
        SavedFramesFixture.writeRaw(source, "IMG_9999.CR2",
                original.frames.get(count - 1).timestampMillis + 60_000);

        TransientRunResult reference = TransientsService.run(new TransientRequest(images,
                temporary.newFolder("reference"), null, false, null, true, new CameraSettings()),
                (java.util.function.Consumer<String>) null);
        List<String> lines = new ArrayList<>();
        TransientRunResult run = TransientsService.run(new TransientRequest(source, temporary.newFolder("out"), null,
                false, null, true, new CameraSettings(), null, null, false, false, false, false, null, false, false,
                Set.of(), true), lines::add);

        assertEquals(count, run.inventory.frames.size());
        for (TransientFrameInfo frame : run.inventory.frames) {
            assertEquals(saved, frame.pixelFile.getParentFile());
        }
        assertTrue(run.inventory.skippedFiles.toString(),
                run.inventory.skippedFiles.toString().contains("IMG_9999.CR2 (camera raw: configure Siril"));
        assertTrue(run.inventory.rawDecoder, run.inventory.rawDecoder.startsWith("Siril 1.4.4 camera raw, "
                + count + " frames converted in an earlier run (" + saved.getName() + ")"));
        assertTrue(lines.toString(), lines.get(0).contains(count + " camera RAW frames converted in an earlier run, in "
                + saved.getName()));
        assertFalse("nothing was decoded, so saving opened no new folder", lines.toString().contains("Decoding"));
        assertEquals(describe(reference.events), describe(run.events));
        assertFalse(reference.events.isEmpty());
    }

    /** The folder of saved frames is refused as the source, with the folder to choose instead. */
    @Test
    public void theSavedFramesFolderIsNotASource() throws Exception {
        File source = temporary.newFolder("raw");
        File raw = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", 1_767_304_800_000L);
        File saved = SavedFramesFixture.save(source, new File[]{raw},
                new short[][][]{SavedFramesFixture.flat(8, 6, 100)});
        try {
            TransientsService.run(new TransientRequest(saved, null, null, false, null, true), (java.util.function.Consumer<String>) null);
            fail("a saved-frames folder was accepted as the source");
        } catch (IllegalArgumentException refused) {
            assertTrue(refused.getMessage(), refused.getMessage().contains("converted by an earlier fixed-camera run"));
            assertTrue(refused.getMessage(), refused.getMessage().contains(source.getAbsolutePath()));
        }
        File[] created = saved.listFiles((dir, name) -> name.startsWith("transients_"));
        assertEquals(0, created == null ? 0 : created.length);
        assertNull(TransientPreparedFrames.find(saved).folder());
    }

    /** Events by kind, frames and position, rounded to a hundredth of a pixel. */
    private static List<String> describe(List<CameraEvent> events) {
        List<String> out = new ArrayList<>();
        for (CameraEvent e : events) {
            out.add(String.format(Locale.ROOT, "%s %s %.2f %.2f %.2f %.2f %.2f %.2f %s", e.kind,
                    java.util.Arrays.toString(e.frameIndices), e.x, e.y, e.x1, e.y1, e.x2, e.y2, e.peakSnr)
                    + " " + e.reason);
        }
        return out;
    }
}
