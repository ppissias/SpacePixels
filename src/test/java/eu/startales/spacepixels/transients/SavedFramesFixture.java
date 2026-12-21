/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Test helper that stands in for camera RAW files and the frames an earlier run converted from them, so tests can
 * exercise saved frames without Siril: the "RAW" files hold arbitrary bytes, and their saved frames are written as a
 * real run writes them.
 */
public final class SavedFramesFixture {
    private SavedFramesFixture() {
    }

    /**
     * Writes a stand-in RAW file: bytes that no RAW reader understands, so its time comes from the file.
     *
     * @param folder the source folder
     * @param name the file name, such as "IMG_0001.CR2"
     * @param modifiedMillis the file's modification time, which the run takes as its time
     * @return the file
     * @throws IOException when it cannot be written
     */
    public static File writeRaw(File folder, String name, long modifiedMillis) throws IOException {
        File raw = new File(folder, name);
        Files.write(raw.toPath(), ("not a real camera RAW file: " + name).getBytes());
        if (!raw.setLastModified(modifiedMillis)) throw new IOException("Cannot set the time of " + raw);
        return raw;
    }

    /**
     * Saves converted frames for RAW files in the source folder, as a run with saving on does.
     *
     * @param source the source folder
     * @param raws the RAW files, in the source folder
     * @param pixels their frames, in the same order
     * @return the folder the frames were saved in
     * @throws IOException when they cannot be written
     */
    public static File save(File source, File[] raws, short[][][] pixels) throws IOException {
        TransientPreparedFrames.Writer writer = TransientPreparedFrames.writer(source);
        for (int i = 0; i < raws.length; i++) {
            TransientRawSupport.writeFrame(writer.frameFile(raws[i]), pixels[i], null, "siril 1.4.4");
            writer.add(raws[i], pixels[i][0].length, pixels[i].length, "siril 1.4.4");
        }
        writer.publish();
        return writer.folder();
    }

    /**
     * Makes a folder of stand-in RAW files, one per image of another folder at the image's time, whose saved frames
     * hold the images' pixels: a run on it without Siril sees the same frames as a run on the images.
     *
     * @param images a folder of ordinary images
     * @param source the folder for the stand-in RAW files
     * @return the folder the frames were saved in
     * @throws IOException when a file cannot be read or written
     */
    public static File saveFromImages(File images, File source) throws IOException {
        TransientInventory inventory = TransientInventory.scan(images);
        int count = inventory.frames.size();
        File[] raws = new File[count];
        short[][][] pixels = new short[count][][];
        for (int i = 0; i < count; i++) {
            TransientFrameInfo frame = inventory.frames.get(i);
            raws[i] = writeRaw(source, String.format(java.util.Locale.ROOT, "IMG_%04d.CR2", i), frame.timestampMillis);
            pixels[i] = TransientImageReader.readGray(frame.file);
        }
        return save(source, raws, pixels);
    }

    /**
     * A flat test frame.
     *
     * @param width width in pixels
     * @param height height in pixels
     * @param value every pixel's value
     * @return the frame
     */
    public static short[][] flat(int width, int height, int value) {
        short[][] frame = new short[height][width];
        for (short[] row : frame) java.util.Arrays.fill(row, (short) value);
        return frame;
    }
}
