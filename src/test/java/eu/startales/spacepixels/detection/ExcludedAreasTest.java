package eu.startales.spacepixels.detection;

import io.github.ppissias.jtransient.engine.ExcludedArea;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Excluded areas are clipped to their frames, count overlaps once, and survive a save and a load. */
public class ExcludedAreasTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Rectangles reaching past the frame are cut at its edge; ones entirely outside are dropped. */
    @Test
    public void areasAreClippedToTheFrame() {
        ExcludedAreas areas = new ExcludedAreas(100, 50, List.of(new ExcludedArea(-10, 40, 30, 20),
                new ExcludedArea(200, 0, 5, 5), new ExcludedArea(90, 0, 20, 10)));
        assertEquals(List.of(new ExcludedArea(0, 40, 20, 10), new ExcludedArea(90, 0, 10, 10)), areas.areas());
        assertTrue(areas.fits(100, 50));
        assertFalse(areas.fits(100, 51));
        assertTrue(ExcludedAreas.none(100, 50).isEmpty());
    }

    /** The excluded share counts each pixel once, however many areas cover it. */
    @Test
    public void theExcludedShareCountsOverlapsOnce() {
        ExcludedAreas areas = new ExcludedAreas(100, 100, List.of(new ExcludedArea(0, 0, 50, 100),
                new ExcludedArea(25, 0, 50, 100)));
        assertEquals(0.75, areas.fraction(), 1e-12);
        assertEquals(0.5, areas.without(1).fraction(), 1e-12);
        assertEquals(0.5, areas.replacing(0, new ExcludedArea(30, 0, 10, 100)).fraction(), 1e-12);
        assertEquals(3, areas.with(new ExcludedArea(0, 0, 1, 1)).areas().size());
    }

    /**
     * A run uses the session's areas when its frames are in the session's folder, otherwise the folder's saved file,
     * and only areas that fit its frames.
     */
    @Test
    public void aRunUsesTheSessionsAreasInItsFolderOtherwiseTheFile() throws Exception {
        File dir = folder.newFolder("frames");
        var frame = new eu.startales.spacepixels.fits.FitsFileInformation(new File(dir, "a.fit").getPath(), "a.fit", true, 100, 50);
        var files = new eu.startales.spacepixels.fits.FitsFileInformation[]{frame};
        assertTrue(ExcludedAreas.forRun(files, null).isEmpty());
        ExcludedAreas saved = new ExcludedAreas(100, 50, List.of(new ExcludedArea(0, 0, 10, 50)));
        ExcludedAreas.save(dir, saved);
        assertEquals(saved.areas(), ExcludedAreas.forRun(files, null));
        ExcludedAreas session = new ExcludedAreas(100, 50, List.of(new ExcludedArea(5, 5, 5, 5)));
        var sky = new eu.startales.spacepixels.skycatalog.SkySnapshot(dir, null, null, null, session, null);
        assertEquals(session.areas(), ExcludedAreas.forRun(files, sky));
        var elsewhere = new eu.startales.spacepixels.skycatalog.SkySnapshot(folder.newFolder("other"), null, null, null, session, null);
        assertEquals(saved.areas(), ExcludedAreas.forRun(files, elsewhere));
        var wider = new eu.startales.spacepixels.fits.FitsFileInformation(frame.getFilePath(), "a.fit", true, 200, 50);
        assertTrue(ExcludedAreas.forRun(new eu.startales.spacepixels.fits.FitsFileInformation[]{wider}, null).isEmpty());
        assertEquals(List.of(new ExcludedArea(1, 2, 3, 4)),
                ExcludedAreas.fromRectangles(List.of(new int[]{1, 2, 3, 4}, new int[]{0, 0, 0, 5})));
        assertTrue(ExcludedAreas.fromRectangles(null).isEmpty());
    }

    /** Saving and loading keeps the frame size and the rectangles; no areas removes the file. */
    @Test
    public void areasSurviveSaveAndLoad() throws Exception {
        File session = folder.newFolder("session");
        assertNull(ExcludedAreas.load(session));
        ExcludedAreas areas = new ExcludedAreas(2046, 4094, List.of(new ExcludedArea(1530, 0, 50, 4094),
                new ExcludedArea(0, 0, 20, 4094)));
        ExcludedAreas.save(session, areas);
        ExcludedAreas loaded = ExcludedAreas.load(session);
        assertEquals(areas.areas(), loaded.areas());
        assertTrue(loaded.fits(2046, 4094));
        ExcludedAreas.save(session, ExcludedAreas.none(2046, 4094));
        assertFalse(ExcludedAreas.fileIn(session).exists());
        Files.writeString(ExcludedAreas.fileIn(session).toPath(), "{not json");
        assertNull(ExcludedAreas.load(session));
    }

    /**
     * Derived areas keep their mark through save and load; deriving again replaces only them; an edited derived area
     * becomes a drawn one; a file of drawn areas only is written as before (no source field).
     */
    @Test
    public void derivedAreasAreMarkedAndReplacedWithoutTouchingDrawnOnes() throws Exception {
        File session = folder.newFolder("derived");
        ExcludedAreas drawn = new ExcludedAreas(100, 100, List.of(new ExcludedArea(0, 0, 10, 10)));
        ExcludedAreas.save(session, drawn);
        assertFalse(Files.readString(ExcludedAreas.fileIn(session).toPath()).contains("source"));
        ExcludedAreas both = drawn.withDerived(List.of(new ExcludedArea(50, 50, 5, 5), new ExcludedArea(90, 0, 10, 100)));
        assertEquals(3, both.areas().size());
        assertEquals(2, both.derivedCount());
        assertFalse(both.isDerived(0));
        assertTrue(both.isDerived(1));
        ExcludedAreas.save(session, both);
        ExcludedAreas loaded = ExcludedAreas.load(session);
        assertEquals(both.areas(), loaded.areas());
        assertEquals(2, loaded.derivedCount());
        assertTrue(loaded.isDerived(2));
        ExcludedAreas again = loaded.withDerived(List.of(new ExcludedArea(20, 20, 4, 4)));
        assertEquals(List.of(new ExcludedArea(0, 0, 10, 10), new ExcludedArea(20, 20, 4, 4)), again.areas());
        assertEquals(1, again.derivedCount());
        ExcludedAreas edited = loaded.replacing(1, new ExcludedArea(50, 50, 8, 8));
        assertFalse(edited.isDerived(1));
        assertEquals(1, edited.derivedCount());
        assertEquals(1, loaded.without(2).derivedCount());
        assertEquals(2, loaded.with(new ExcludedArea(1, 1, 1, 1)).derivedCount());
    }

    /**
     * Whether the masks were applied survives every change of the areas and an empty save; files written before the
     * record existed load without it.
     */
    @Test
    public void theMasksAppliedRecordSurvivesChangesAndAnEmptySave() throws Exception {
        ExcludedAreas applied = new ExcludedAreas(100, 100, List.of(new ExcludedArea(1, 1, 5, 5))).withMasksApplied();
        assertTrue(applied.with(new ExcludedArea(10, 10, 5, 5)).masksApplied());
        assertTrue(applied.without(0).masksApplied());
        assertTrue(applied.replacing(0, new ExcludedArea(2, 2, 5, 5)).masksApplied());
        assertTrue(applied.withDerived(List.of()).masksApplied());
        assertTrue(applied.cleared().masksApplied());
        assertTrue(applied.cleared().isEmpty());

        File saved = folder.newFolder("record");
        ExcludedAreas.save(saved, applied.cleared());
        assertTrue(ExcludedAreas.fileIn(saved).isFile());
        assertTrue(ExcludedAreas.load(saved).masksApplied());
        ExcludedAreas.save(saved, ExcludedAreas.none(100, 100));
        assertFalse("no areas and no record: no file", ExcludedAreas.fileIn(saved).exists());

        Files.writeString(ExcludedAreas.fileIn(saved).toPath(),
                "{\"version\":1,\"width\":100,\"height\":100,\"areas\":[{\"x\":1,\"y\":1,\"width\":5,\"height\":5}]}");
        assertFalse(ExcludedAreas.load(saved).masksApplied());
    }
}
