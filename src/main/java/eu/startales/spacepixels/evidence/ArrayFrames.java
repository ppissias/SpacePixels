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

import java.util.ArrayList;
import java.util.List;

/**
 * Frames already in memory for {@link MotionStacks}, as the detection report holds them: 16-bit pixels stored as
 * signed shorts (the value less 32768), rows first. A path's frames are chosen by index.
 */
public final class ArrayFrames implements MotionStacks.FrameSource {
    private final List<short[][]> frames;
    private final List<Integer> chosen;

    /** The frames of {@code frames} at {@code indices} (0-based), in the path's order. */
    public ArrayFrames(List<short[][]> frames, List<Integer> indices) {
        this.frames = frames;
        this.chosen = List.copyOf(indices);
    }

    @Override
    public List<float[][]> cuts(int frame, List<int[]> centres, int size) {
        short[][] pixels = frames.get(chosen.get(frame));
        int height = pixels.length, width = height == 0 ? 0 : pixels[0].length, half = size / 2;
        List<float[][]> out = new ArrayList<>();
        for (int[] c : centres) {
            float[][] tile = new float[size][size];
            for (int y = 0; y < size; y++) {
                int fy = c[1] - half + y;
                for (int x = 0; x < size; x++) {
                    int fx = c[0] - half + x;
                    tile[y][x] = fx < 0 || fy < 0 || fx >= width || fy >= height ? Float.NaN : pixels[fy][fx] + 32768;
                }
            }
            MotionStacks.maskEdge(tile, c[0], c[1], width, height);
            out.add(tile);
        }
        return out;
    }
}
