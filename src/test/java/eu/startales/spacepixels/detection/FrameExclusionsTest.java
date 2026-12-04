package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import io.github.ppissias.jtransient.config.DetectionConfig;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/**
 * The frames the user left out: saved beside the frames, kept by reopening, captured by a run from the session or
 * read from the folder, and passed to quality control, which lists them as excluded under their own numbers.
 */
public class FrameExclusionsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void savedLoadedAndChanged() throws Exception {
        File dir = folder.newFolder("session");
        assertTrue(FrameExclusions.load(dir).isEmpty());
        FrameExclusions some = FrameExclusions.none().with(List.of("b.fit", "a.fit"), true);
        assertEquals(List.of("a.fit", "b.fit"), List.copyOf(some.names()));
        FrameExclusions.save(dir, some);
        assertEquals(some, FrameExclusions.load(dir));
        FrameExclusions fewer = some.with(List.of("a.fit"), false);
        assertEquals(List.of("b.fit"), List.copyOf(fewer.names()));
        assertTrue(fewer.isExcluded("b.fit"));
        assertFalse(fewer.isExcluded("a.fit"));
        FrameExclusions.save(dir, FrameExclusions.none());
        assertFalse("no exclusions leave no file", FrameExclusions.fileIn(dir).exists());
        assertEquals("", FrameExclusions.none().key());
        assertNotEquals(some.key(), fewer.key());
    }

    /** A run takes the session's exclusions when they are of its folder, else the folder's saved ones. */
    @Test public void aRunUsesTheSessionsOrTheFoldersExclusions() throws Exception {
        Path frames = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "frames", 4);
        FitsFileInformation[] files = new FitsImportService(frames.toFile(), null).readFiles();
        FrameExclusions saved = FrameExclusions.of(List.of(files[0].getFileName()));
        FrameExclusions.save(frames.toFile(), saved);
        assertEquals(saved, FrameExclusions.ofRun(files, null));
        FrameExclusions session = FrameExclusions.of(List.of(files[3].getFileName()));
        assertEquals(session, FrameExclusions.ofRun(files, new SkySnapshot(frames.toFile(), null, null, null, null, session)));
        assertEquals(saved, FrameExclusions.ofRun(files,
                new SkySnapshot(folder.newFolder("elsewhere"), null, null, null, null, session)));
        assertArrayEquals(new boolean[]{true, false, false, false}, saved.flags(files));
        assertEquals(1, saved.count(files));
    }

    /** Quality control lists an excluded frame as excluded and rejected; the settings key names the exclusions. */
    @Test public void qualityControlLeavesExcludedFramesOut() throws Exception {
        Path frames = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "qc", 6);
        FitsFileInformation[] files = new FitsImportService(frames.toFile(), null).readFiles();
        DetectionConfig config = SyntheticDatasetFactory.createSyntheticDetectionConfig();
        FrameExclusions excluded = FrameExclusions.of(List.of(files[2].getFileName()));
        QualityControlSnapshot without = new QualityControlService().evaluate(files, config, List.of(), null);
        QualityControlSnapshot with = new QualityControlService().evaluate(files, config, List.of(), excluded, null);
        assertNotEquals(without.settingsKey(), with.settingsKey());
        var frame = with.result().frames().get(2);
        assertTrue(frame.excluded());
        assertTrue(frame.rejected());
        assertEquals(io.github.ppissias.jtransient.engine.ImageFrame.EXCLUDED_REASON, frame.reason());
        assertFalse(without.result().frames().get(2).excluded());
        assertEquals(6, with.result().frames().size());
    }
}
