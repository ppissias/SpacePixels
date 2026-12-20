/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.preparation.PreparedFolders;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Saving converted camera RAW frames in the source folder and finding them again in a later run. */
public class TransientPreparedFramesTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    private static final long TIME = 1_767_304_800_000L;

    /** Saved frames are found again while their RAW files are unchanged, and read back exactly. */
    @Test
    public void savedFramesAreFoundForUnchangedRawFiles() throws Exception {
        File source = temporary.newFolder("night");
        File a = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", TIME);
        File b = SavedFramesFixture.writeRaw(source, "IMG_0002.CR2", TIME + 30_000);
        short[][] frameA = SavedFramesFixture.flat(6, 4, 120);
        frameA[2][3] = -7;
        File folder = SavedFramesFixture.save(source, new File[]{a, b},
                new short[][][]{frameA, SavedFramesFixture.flat(6, 4, 90)});

        assertEquals(source, folder.getParentFile());
        assertTrue(folder.getName().startsWith(PreparedFolders.PREFIX));
        assertTrue(new File(folder, TransientPreparedFrames.MANIFEST).isFile());
        assertFalse("not taken for a session preparation", new File(folder, PreparedFolders.MANIFEST).exists());
        assertTrue(TransientPreparedFrames.isSavedFramesFolder(folder));
        assertFalse(TransientPreparedFrames.isSavedFramesFolder(source));

        TransientPreparedFrames found = TransientPreparedFrames.find(source);
        assertEquals(2, found.size());
        assertEquals(folder, found.folder());
        TransientPreparedFrames.Saved saved = found.lookup(a);
        assertNotNull(saved);
        assertEquals(6, saved.width());
        assertEquals(4, saved.height());
        assertEquals("siril 1.4.4", saved.decoder());
        short[][] read = TransientRawSupport.readMonoCache(saved.frame());
        for (int y = 0; y < 4; y++) assertArrayEquals(frameA[y], read[y]);
        assertNull("PreparedFolders never takes it for prepared session frames", PreparedFolders.latestCompleted(source));
    }

    /** A RAW file changed since its frame was saved, or a frame cut short, is decoded again. */
    @Test
    public void changedRawFilesAndShortFramesAreNotUsed() throws Exception {
        File source = temporary.newFolder("night");
        File a = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", TIME);
        File b = SavedFramesFixture.writeRaw(source, "IMG_0002.CR2", TIME + 30_000);
        File c = SavedFramesFixture.writeRaw(source, "IMG_0003.CR2", TIME + 60_000);
        File folder = SavedFramesFixture.save(source, new File[]{a, b, c}, new short[][][]{
                SavedFramesFixture.flat(6, 4, 1), SavedFramesFixture.flat(6, 4, 2), SavedFramesFixture.flat(6, 4, 3)});

        assertTrue(a.setLastModified(TIME + 1_000));
        Files.write(b.toPath(), "a longer replacement file".getBytes(StandardCharsets.US_ASCII));
        assertTrue(b.setLastModified(TIME + 30_000));
        try (RandomAccessFile frame = new RandomAccessFile(new File(folder, c.getName() + ".mono16"), "rw")) {
            frame.setLength(frame.length() - 2);
        }

        TransientPreparedFrames found = TransientPreparedFrames.find(source);
        assertEquals(0, found.size());
        assertNull(found.lookup(a));
        assertNull(found.folder());
    }

    /** A later run adds to the newest folder of saved frames, and newer frames win over older ones. */
    @Test
    public void laterRunsAddToTheNewestFolder() throws Exception {
        File source = temporary.newFolder("night");
        File a = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", TIME);
        File b = SavedFramesFixture.writeRaw(source, "IMG_0002.CR2", TIME + 30_000);
        File first = SavedFramesFixture.save(source, new File[]{a}, new short[][][]{SavedFramesFixture.flat(6, 4, 1)});
        File second = SavedFramesFixture.save(source, new File[]{b}, new short[][][]{SavedFramesFixture.flat(6, 4, 2)});
        assertEquals("added to the same folder", first, second);

        File older = new File(source, PreparedFolders.PREFIX + "20000101_000000");
        assertTrue(older.mkdir());
        Files.copy(new File(first, TransientPreparedFrames.MANIFEST).toPath(),
                new File(older, TransientPreparedFrames.MANIFEST).toPath());
        Files.copy(new File(first, "IMG_0001.CR2.mono16").toPath(), new File(older, "IMG_0001.CR2.mono16").toPath());

        TransientPreparedFrames found = TransientPreparedFrames.find(source);
        assertEquals(2, found.size());
        assertEquals(first, found.folder());
        assertEquals(new File(first, "IMG_0001.CR2.mono16"), found.lookup(a).frame());
    }

    /** Session preparation folders, other JSON files and names with a folder part are never read. */
    @Test
    public void otherFoldersAndUnsafeNamesAreIgnored() throws Exception {
        File source = temporary.newFolder("night");
        File a = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", TIME);
        File session = new File(source, PreparedFolders.PREFIX + "20260101_000000");
        assertTrue(session.mkdir());
        Files.writeString(new File(session, PreparedFolders.MANIFEST).toPath(), "{\"outcome\":\"COMPLETED\"}");
        File other = new File(source, PreparedFolders.PREFIX + "20260101_000001");
        assertTrue(other.mkdir());
        Files.writeString(new File(other, TransientPreparedFrames.MANIFEST).toPath(), "{\"kind\":\"something else\"}");
        File unsafe = new File(source, PreparedFolders.PREFIX + "20260101_000002");
        assertTrue(unsafe.mkdir());
        Files.writeString(new File(unsafe, TransientPreparedFrames.MANIFEST).toPath(), "{\"kind\":\""
                + TransientPreparedFrames.KIND + "\",\"format\":1,\"reduction\":\"" + TransientPreparedFrames.REDUCTION
                + "\",\"frames\":{\"IMG_0001.CR2\":{\"file\":\"../IMG_0001.CR2\",\"sourceBytes\":" + a.length()
                + ",\"sourceModified\":" + TIME + ",\"width\":1,\"height\":1}}}");

        assertEquals(0, TransientPreparedFrames.find(source).size());
        TransientPreparedFrames.Writer writer = TransientPreparedFrames.writer(source);
        assertEquals("the unsafe folder's manifest is still of this kind, so it is added to", unsafe, writer.folder());
    }

    /**
     * With Siril set, a scan keeps every RAW file: those with a saved frame read it, and only the rest are left for
     * Siril to decode.
     */
    @Test
    public void onlyRawFilesWithoutASavedFrameNeedDecoding() throws Exception {
        File source = temporary.newFolder("night");
        File a = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", TIME);
        File b = SavedFramesFixture.writeRaw(source, "IMG_0002.CR2", TIME + 30_000);
        File c = SavedFramesFixture.writeRaw(source, "IMG_0003.CR2", TIME + 60_000);
        File folder = SavedFramesFixture.save(source, new File[]{a, c},
                new short[][][]{SavedFramesFixture.flat(6, 4, 1), SavedFramesFixture.flat(6, 4, 3)});
        TransientRawSupport.Decoder siril = new TransientRawSupport.Decoder(java.nio.file.Path.of("siril-cli"),
                "siril 1.4.4");

        TransientInventory inventory = TransientInventory.scan(source, siril, "Siril 1.4.4 camera raw",
                java.util.Set.of(), TransientPreparedFrames.find(source));
        assertEquals(3, inventory.frames.size());
        assertFalse(TransientRawSupport.needsDecoding(inventory.frames.get(0)));
        assertTrue(TransientRawSupport.needsDecoding(inventory.frames.get(1)));
        assertFalse(TransientRawSupport.needsDecoding(inventory.frames.get(2)));
        assertEquals(new File(folder, "IMG_0001.CR2.mono16"), inventory.frames.get(0).pixelFile);
        assertEquals(b, inventory.frames.get(1).pixelFile);
        assertEquals(2, TransientsService.rawFrameCount(inventory, true));
        assertEquals(1, TransientsService.rawFrameCount(inventory, false));

        TransientInventory unsaved = TransientInventory.scan(source, siril, "Siril 1.4.4 camera raw", java.util.Set.of(),
                TransientPreparedFrames.none());
        assertEquals(0, TransientsService.rawFrameCount(unsaved, true));
        assertEquals(3, TransientsService.rawFrameCount(unsaved, false));
    }

    /** A folder created for saving is removed again when the run saved nothing in it. */
    @Test
    public void anEmptyNewFolderIsRemoved() throws Exception {
        File source = temporary.newFolder("night");
        TransientPreparedFrames.Writer writer = TransientPreparedFrames.writer(source);
        assertTrue(writer.folder().isDirectory());
        writer.discardIfEmpty();
        assertFalse(writer.folder().exists());
    }
}
