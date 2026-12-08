/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.LazyFrameList;
import eu.startales.spacepixels.report.ReportInclusion;
import eu.startales.spacepixels.report.ReportRequest;
import eu.startales.spacepixels.report.ReportRunContext;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.PipelineResult;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Verifies {@link SessionFrameStore}'s adaptive resident/bounded caching, rejected-frame eviction, bit-identical row
 * tiling via {@code ImageHDU.getTiler()}, file-modification detection, and lazy preservation across report handoff.
 */
public class SessionFrameStoreTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Resident mode keeps kept frames cached, immediately evicts rejected frames, and reloads them identically. */
    @Test
    public void residentModeEvictsRejectedFramesOnSelectionAndReloadsIdentically() throws Exception {
        Path dir = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "resident", 5);
        FitsFileInformation[] files = importFiles(dir);

        SessionFrameStore store = new SessionFrameStore(files, FrameExclusions.none(), 64L << 20, null);
        short[][] originalFrame1 = cloneMatrix(store.load(1).pixelData);
        for (int i = 0; i < files.length; i++) {
            store.load(i);
        }
        long bytesBeforeSelection = store.residentFrameBytes();
        assertTrue(bytesBeforeSelection > 0L);

        // Keep frames 0, 2, 4; reject frames 1 and 3.
        store.onFramesSelected(new int[]{0, 2, 4});
        long bytesAfterSelection = store.residentFrameBytes();
        assertTrue("Evicting 2 of 5 frames must reduce resident bytes", bytesAfterSelection < bytesBeforeSelection);

        long readsBeforeReload = store.fullReadCount();
        short[][] reloadedFrame1 = store.asFrameList().get(1);
        assertEquals("Rejected frame must reload from disk when requested by report/board",
                readsBeforeReload + 1, store.fullReadCount());
        assertEquals(originalFrame1.length, reloadedFrame1.length);
        for (int y = 0; y < originalFrame1.length; y++) {
            assertArrayEquals("Reloaded row " + y, originalFrame1[y], reloadedFrame1[y]);
        }
    }

    /** Bounded mode reads row bands via FITS tiling bit-identically to full-frame loads while capping cache bytes. */
    @Test
    public void boundedModeRowReadsMatchFullFramePixelsBitIdentically() throws Exception {
        Path dir = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "bounded", 4);
        FitsFileInformation[] files = importFiles(dir);

        // Threshold of 0 forces bounded streaming mode regardless of small synthetic frame size.
        SessionFrameStore store = new SessionFrameStore(files, FrameExclusions.none(), 0L, null);
        short[][] full = store.load(0).pixelData;

        // Evict frame 0 by touching another frame or requesting rows from a frame not yet loaded.
        int startRow = Math.min(7, full.length / 4);
        int rowCount = Math.min(19, full.length - startRow);
        short[][] fullFrame2 = store.load(2).pixelData;
        // Force a fresh store so frame 2 is guaranteed not cached when loadRows runs.
        SessionFrameStore uncachedStore = new SessionFrameStore(files, FrameExclusions.none(), 0L, null);
        short[][] tiledRows = uncachedStore.loadRows(2, startRow, rowCount);

        assertEquals(1L, uncachedStore.rowReadCount());
        assertEquals(rowCount, tiledRows.length);
        for (int r = 0; r < rowCount; r++) {
            assertArrayEquals("Tiled row " + (startRow + r), fullFrame2[startRow + r], tiledRows[r]);
        }
    }

    /** Modifying an input FITS file after session start fails reload rather than mixing file versions. */
    @Test
    public void fileModificationAfterSessionStartFailsReload() throws Exception {
        Path dir = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "stamp", 3);
        FitsFileInformation[] files = importFiles(dir);

        SessionFrameStore store = new SessionFrameStore(files, FrameExclusions.none(), 0L, null);
        Path target = Path.of(files[1].getFilePath());
        Files.write(target, new byte[]{1, 2, 3, 4}, StandardOpenOption.APPEND);

        assertThrows(java.io.IOException.class, () -> store.load(1));
    }

    /** {@link PipelineExecutionData} and {@link ReportRequest} preserve {@link LazyFrameList} without eager reload. */
    @Test
    public void executionDataAndReportRequestPreserveLazyFrameListWithoutReloading() throws Exception {
        Path dir = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "lazy", 4);
        FitsFileInformation[] files = importFiles(dir);

        SessionFrameStore store = new SessionFrameStore(files, FrameExclusions.none(), 0L, null);
        List<short[][]> lazy = store.asFrameList();
        assertTrue(lazy instanceof LazyFrameList);

        long readsBefore = store.fullReadCount() + store.rowReadCount();
        ReportRunContext context = ReportRunContext.capture(
                new DetectionRunOptions("500", "0", "0", VisualizationSettings.defaults(), 10), files);
        PipelineResult emptyResult = PipelineResult.builder().build();
        PipelineExecutionData data = new PipelineExecutionData(emptyResult, new DetectionConfig(), files, lazy, context);
        ReportRequest request = new ReportRequest(emptyResult, data.getRawFramesForExport(), files,
                folder.getRoot(), new DetectionConfig(), context, ReportInclusion.all(), null);

        assertSame("PipelineExecutionData must keep LazyFrameList without copying", lazy, data.getRawFramesForExport());
        assertSame("ReportRequest must keep LazyFrameList without copying", lazy, request.rawFrames());
        assertEquals("Wrapping LazyFrameList must trigger zero disk reads",
                readsBefore, store.fullReadCount() + store.rowReadCount());
    }

    /** Imports synthetic FITS headers using the production import service. */
    private static FitsFileInformation[] importFiles(Path dir) throws Exception {
        try (FitsImportService importer = new FitsImportService(dir.toFile(), null)) {
            return importer.readFiles();
        }
    }

    /** Deep-copies a 2D pixel matrix for comparison after cache eviction. */
    private static short[][] cloneMatrix(short[][] matrix) {
        short[][] copy = new short[matrix.length][];
        for (int y = 0; y < matrix.length; y++) {
            copy[y] = matrix[y].clone();
        }
        return copy;
    }
}
