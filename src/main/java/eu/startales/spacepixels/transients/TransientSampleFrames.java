/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The frames of a fixed-camera folder as pictures to look at before a run, in the size and time order the run analyses
 * them, for example to draw excluded areas on one. A camera RAW frame comes from an earlier run's saved frames, or is
 * decoded on its own through Siril into a temporary folder, which {@link #close} deletes. The original files are only
 * read. Not for the event thread: opening reads every frame's header, and loading decodes a frame.
 */
public final class TransientSampleFrames implements AutoCloseable {
    private final TransientInventory inventory;
    private final String sirilPath;
    private TransientRawSupport.Decoder decoder;
    private Path decoded;

    private TransientSampleFrames(TransientInventory inventory, String sirilPath) {
        this.inventory = inventory;
        this.sirilPath = sirilPath;
    }

    /**
     * Opens the frames of a folder, or a single image. In a folder that mixes sizes or types these are the frames of
     * its largest set, which are the ones a run can use.
     *
     * @param source the source folder, or one image file
     * @param sirilPath the Siril executable for camera RAW frames, or null or blank without one
     * @return the frames
     * @throws IOException when the folder cannot be read
     * @throws IllegalArgumentException when it holds no frame that can be read
     */
    public static TransientSampleFrames open(File source, String sirilPath) throws IOException {
        boolean one = source.isFile();
        File folder = one ? source.getAbsoluteFile().getParentFile() : source;
        Set<String> leftOut = new HashSet<>();
        if (one) {
            String[] names = folder.list();
            if (names != null) leftOut.addAll(List.of(names));
            leftOut.remove(source.getName());
        } else {
            List<TransientFrameProbe.FrameSet> sets = TransientFrameProbe.frameSets(folder);
            for (int i = 1; i < sets.size(); i++) leftOut.addAll(sets.get(i).files);
        }
        boolean siril = sirilPath != null && !sirilPath.isBlank();
        // Any decoder keeps the RAW frames in the list; Siril itself is looked up when a frame needs it.
        TransientRawSupport.Decoder later = siril ? new TransientRawSupport.Decoder(null, "") : null;
        return new TransientSampleFrames(TransientInventory.scan(folder, later, null, leftOut,
                TransientPreparedFrames.find(folder)), sirilPath);
    }

    /** How many frames there are. */
    public int size() {
        return inventory.frames.size();
    }

    /** A good frame to start with: the middle one, or the nearest that needs no decoding. */
    public int first() {
        int middle = size() / 2;
        for (int away = 0; away < size(); away++) {
            for (int i : new int[]{middle - away, middle + away}) {
                if (i >= 0 && i < size() && !TransientRawSupport.needsDecoding(inventory.frames.get(i))) return i;
            }
        }
        return middle;
    }

    /** The frame's file name. */
    public String fileName(int index) {
        return inventory.frames.get(index).fileName;
    }

    /** The frame's recorded time, to read. */
    public String time(int index) {
        return inventory.frames.get(index).timeText(null).replace('T', ' ');
    }

    /** True when loading the frame decodes a camera RAW file, which takes a few seconds. */
    public synchronized boolean needsDecoding(int index) {
        return TransientRawSupport.needsDecoding(inventory.frames.get(index));
    }

    /**
     * The frame as a run sees it, stretched for display as in the report. One frame is loaded at a time.
     *
     * @param index the frame's number in time order
     * @return the picture, in the size of the analysed frames
     * @throws IOException when it cannot be read or decoded
     */
    public synchronized BufferedImage load(int index) throws IOException {
        TransientFrameInfo frame = inventory.frames.get(index);
        if (TransientRawSupport.needsDecoding(frame)) decode(index);
        short[][] pixels = TransientImageReader.readGray(frame.pixelFile != null ? frame.pixelFile : frame.file);
        double[] levels = TransientImageRenderer.stretchLevels(pixels);
        return TransientImageRenderer.renderGray(pixels, levels[0], levels[1]);
    }

    private void decode(int index) throws IOException {
        if (decoder == null) decoder = TransientRawSupport.decoder(sirilPath);
        if (decoded == null) decoded = Files.createTempDirectory("spacepixels-sample-frame-");
        Map<Integer, String> failed = new HashMap<>();
        TransientRawSupport.convertAll(inventory.only(index), decoded.toFile(), decoder, null, TransientProgress.lines(null), failed);
        if (!failed.isEmpty()) throw new IOException(fileName(index) + ": " + failed.values().iterator().next());
    }

    /** Deletes the frames decoded here, after a frame being loaded is finished. */
    @Override
    public synchronized void close() {
        if (decoded != null) TransientRawSupport.deleteTree(decoded);
        decoded = null;
    }
}
