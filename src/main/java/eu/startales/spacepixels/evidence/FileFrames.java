/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.evidence;

import eu.startales.spacepixels.board.Cutouts;
import eu.startales.spacepixels.fits.FitsInput;
import nom.tam.fits.Fits;

import java.io.File;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

/**
 * Frames read from FITS files for {@link MotionStacks}: all cut-outs of one frame come from one reading of it, and
 * nothing is kept between calls.
 */
public final class FileFrames implements MotionStacks.FrameSource {
    private final List<File> files;

    /** The frames of a path, in its order. */
    public FileFrames(List<File> files) {
        this.files = List.copyOf(files);
    }

    @Override
    public List<float[][]> cuts(int frame, List<int[]> centres, int size) throws Exception {
        try (Fits fits = new Fits(files.get(frame))) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            int height = Array.getLength(kernel), width = height == 0 ? 0 : Array.getLength(Array.get(kernel, 0));
            List<float[][]> out = new ArrayList<>();
            for (int[] c : centres) {
                float[][] tile = Cutouts.cut(kernel, c[0], c[1], size);
                MotionStacks.maskEdge(tile, c[0], c[1], width, height);
                out.add(tile);
            }
            return out;
        }
    }
}
