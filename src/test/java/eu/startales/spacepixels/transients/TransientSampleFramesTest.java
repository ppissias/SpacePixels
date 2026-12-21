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

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The sample frames to draw excluded areas on, and the file the areas are written to. */
public class TransientSampleFramesTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    private static File image(File folder, String name, int width, int height, long modified) throws Exception {
        BufferedImage picture = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = picture.createGraphics();
        g.setColor(new Color(40, 40, 40));
        g.fillRect(0, 0, width, height);
        g.setColor(Color.WHITE);
        g.fillRect(10, 5, 4, 4);
        g.dispose();
        File file = new File(folder, name);
        assertTrue(ImageIO.write(picture, "png", file));
        assertTrue(file.setLastModified(modified));
        return file;
    }

    @Test
    public void startsWithTheMiddleFrameOfTheLargestSetInTimeOrder() throws Exception {
        File folder = temporary.newFolder("night");
        for (int i = 0; i < 5; i++) image(folder, "f" + i + ".png", 64, 48, 1_700_000_000_000L + i * 10_000L);
        image(folder, "other.png", 30, 20, 1_700_000_005_000L);
        try (TransientSampleFrames frames = TransientSampleFrames.open(folder, "")) {
            assertEquals(5, frames.size());
            assertEquals(2, frames.first());
            assertEquals("f2.png", frames.fileName(2));
            assertFalse(frames.needsDecoding(2));
            BufferedImage picture = frames.load(2);
            assertEquals(64, picture.getWidth());
            assertEquals(48, picture.getHeight());
        }
    }

    @Test
    public void opensOneImageWithoutTheOthersOfItsFolder() throws Exception {
        File folder = temporary.newFolder("pictures");
        File chosen = image(folder, "chosen.png", 40, 30, 1_700_000_000_000L);
        image(folder, "other.png", 40, 30, 1_700_000_010_000L);
        try (TransientSampleFrames frames = TransientSampleFrames.open(chosen, null)) {
            assertEquals(1, frames.size());
            assertEquals("chosen.png", frames.fileName(frames.first()));
            assertEquals(40, frames.load(0).getWidth());
        }
    }

    @Test
    public void startsWithARawFrameConvertedEarlierAndRefusesOthersWithoutSiril() throws Exception {
        File folder = temporary.newFolder("raw");
        File converted = SavedFramesFixture.writeRaw(folder, "IMG_0001.CR2", 1_700_000_000_000L);
        SavedFramesFixture.save(folder, new File[]{converted}, new short[][][]{new short[20][32]});
        try (TransientSampleFrames frames = TransientSampleFrames.open(folder, "")) {
            assertFalse("the saved frame needs no Siril", frames.needsDecoding(frames.first()));
            assertEquals(32, frames.load(frames.first()).getWidth());
        }
        File without = temporary.newFolder("raw-only");
        SavedFramesFixture.writeRaw(without, "IMG_0002.CR2", 1_700_000_000_000L);
        assertThrows(IllegalArgumentException.class, () -> TransientSampleFrames.open(without, ""));
    }

    @Test
    public void writesOverlappingAreasThatReadBackTheSame() throws Exception {
        File file = new File(temporary.getRoot(), "areas.json");
        TransientExcludedAreas.write(file, 1920, 1280, List.of(new int[]{0, 900, 500, 380}, new int[]{300, 800, 400, 480}));
        TransientExcludedAreas read = TransientExcludedAreas.read(file);
        assertEquals(1920, read.width);
        assertEquals(1280, read.height);
        assertArrayEquals(new int[][]{{0, 900, 500, 380}, {300, 800, 400, 480}}, read.asArray());
        TransientExcludedAreas.write(file, 1920, 1280, List.of());
        assertEquals(0, TransientExcludedAreas.read(file).rectangles.size());
        assertEquals("no staging file is left", 1, Files.list(temporary.getRoot().toPath()).count());
    }
}
