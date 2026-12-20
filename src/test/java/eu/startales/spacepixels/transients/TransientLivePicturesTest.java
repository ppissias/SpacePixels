/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The live view's fixed-camera pictures: reduced whole frames, ringed cut-outs and their captions. */
public class TransientLivePicturesTest {

    /** A large frame is reduced to the live view's long side; a small one keeps its size. */
    @Test
    public void framesAreReducedToTheLiveViewSize() {
        BufferedImage large = TransientLivePictures.frame(sky(1738, 2604), List.of());
        assertTrue(large.getWidth() <= TransientLivePictures.LONG_SIDE);
        assertEquals(Math.ceil(2604 / 7.0), large.getWidth(), 0.0);
        assertEquals(Math.ceil(1738 / 7.0), large.getHeight(), 0.0);
        BufferedImage small = TransientLivePictures.frame(sky(240, 320), List.of());
        assertEquals(320, small.getWidth());
        assertEquals(240, small.getHeight());
    }

    /** Block means keep the level of a flat frame, including a partial last block. */
    @Test
    public void reductionAveragesBlocks() {
        short[][] pixels = sky(5, 5);
        pixels[4][4] = 1100;
        short[][] reduced = TransientLivePictures.reduce(pixels, 2);
        assertEquals(3, reduced.length);
        assertEquals(3, reduced[0].length);
        assertEquals(100, reduced[0][0]);
        assertEquals(1100, reduced[2][2]);
    }

    /** A ringed cut-out stays inside the frame near an edge and has the cut-out size. */
    @Test
    public void ringedCutOutStaysInsideTheFrame() {
        BufferedImage cut = TransientLivePictures.ringed(sky(1000, 1500), 5, 990, 20, TransientLivePictures.FOUND);
        assertEquals(TransientLivePictures.CROP_WIDTH, cut.getWidth());
        assertEquals(TransientLivePictures.CROP_HEIGHT, cut.getHeight());
        BufferedImage tiny = TransientLivePictures.ringed(sky(100, 150), 75, 50, 20, TransientLivePictures.MISSED);
        assertEquals(150, tiny.getWidth());
        assertEquals(100, tiny.getHeight());
    }

    /** Captions count new events by kind. */
    @Test
    public void captionsCountEventsByKind() {
        CameraEvent streak = CameraEvent.streak(3, 0L, 0, 0, 20, 20, 10, 10, 8.0, 1, "test");
        CameraEvent trail = CameraEvent.dottedTrail(3, 0L, 0, 0, 40, 0, 20, 0, 8.0, 10.0, 4, "test");
        assertEquals(CameraEventKind.DOTTED_TRAIL, trail.kind);
        assertEquals("3 new events (2 streaks, 1 dotted trail)",
                TransientLivePictures.describe(List.of(streak, trail, streak), "events"));
        assertEquals("1 new candidates (1 dotted trail)", TransientLivePictures.describe(List.of(trail), "candidates"));
    }

    private static short[][] sky(int height, int width) {
        short[][] pixels = new short[height][width];
        for (short[] row : pixels) java.util.Arrays.fill(row, (short) 100);
        return pixels;
    }
}
