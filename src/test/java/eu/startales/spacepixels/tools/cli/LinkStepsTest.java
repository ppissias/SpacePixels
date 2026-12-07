package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.time.Instant;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * The path of an orbit through a session, which {@code coverage}, {@code recover} and the board's blinks all use:
 * frames the user excluded are left out of it, so no search, stack or measurement uses them, and the other frames
 * keep their numbers.
 */
public class LinkStepsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** A main-belt orbit with its epoch at the synthetic frames' night. */
    private static final FindOrb.Orbit ORBIT = new FindOrb.Orbit("2026-04-08T00:00:00Z", 2461138.5, 3.168, null, 0.126, null,
            11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
            null, null, 0, null, null, null, List.of(), null);

    @Test public void excludedFramesAreLeftOutOfTheRecoveryPathAndTheOthersKeepTheirNumbers() throws Exception {
        File root = temporary.newFolder("root");
        ObservingSite site = new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_CONFIGURATION);
        // Six solved frames (DATE-OBS 00:00:00 to 00:00:05, 30 s exposures), centred where the orbit puts the object
        // at the middle of the third exposure, so it lies on every frame.
        var centre = RecoveryEphemeris.direction(ORBIT, Instant.parse("2026-04-08T00:00:17Z"), site);
        SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "night", 6, centre.ra(), centre.dec());
        Workspace workspace = Workspace.create(root, "", "37.9", "23.7", "120", null, null);
        WorkspaceSession session = workspace.sessions().getFirst();
        assertEquals("night", session.name());
        assertNotNull("ready 16-bit frames are the prepared frames", session.prepared());
        var solution = new OrbitDetermination.Solution(ORBIT, List.of(ORBIT), List.of(ORBIT));

        TargetedSearch.SessionPath all = LinkSteps.path(solution, workspace, site, session);
        assertNotNull(all);
        assertEquals(List.of(1, 2, 3, 4, 5, 6), numbers(all));
        assertEquals(0, all.excluded());
        for (TargetedSearch.PathFrame frame : all.frames()) {
            assertEquals("the object is predicted at the frame centre", 47.5, frame.x(), 2.0);
            assertEquals(47.5, frame.y(), 2.0);
        }

        FrameExclusions.save(session.prepared(), FrameExclusions.of(List.of("frame_02.fit", "frame_04.fit")));
        TargetedSearch.SessionPath path = LinkSteps.path(solution, workspace, site, session);
        assertEquals("excluded frames 2 and 4 are not on the path; the others keep their numbers",
                List.of(1, 3, 5, 6), numbers(path));
        assertEquals(2, path.excluded());
        assertEquals("the session still has all its frames", 6, path.files().length);
        for (TargetedSearch.PathFrame frame : path.frames()) {
            assertEquals(String.format("frame_%02d.fit", frame.number()), frame.file().getFileName());
        }
    }

    /**
     * A session's prediction is searched up to 3′ of uncertainty, shown to look at while its circle fits in the largest
     * cut-out, and too uncertain beyond: the board gives such a session no cut-out, since it could show any patch of sky.
     */
    @Test public void aPredictionIsSearchedShownOrTooUncertainByItsUncertainty() throws Exception {
        File root = temporary.newFolder("root");
        ObservingSite site = new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_CONFIGURATION);
        var centre = RecoveryEphemeris.direction(ORBIT, Instant.parse("2026-04-08T00:00:17Z"), site);
        SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "night", 6, centre.ra(), centre.dec());
        Workspace workspace = Workspace.create(root, "", "37.9", "23.7", "120", null, null);
        var solution = new OrbitDetermination.Solution(ORBIT, List.of(ORBIT), List.of(ORBIT));
        TargetedSearch.SessionPath path = LinkSteps.path(solution, workspace, site, workspace.sessions().getFirst());

        LinkSteps.Reach exact = LinkSteps.reach(path);
        assertEquals("one orbit has no spread", LinkSteps.SEARCHABLE, exact.verdict());
        double scale = exact.scaleArcsec();
        double lookablePixels = eu.startales.spacepixels.board.Board.LOOKABLE_UNCERTAINTY_PIXELS;
        org.junit.Assert.assertTrue("the synthetic frames' pixels are large enough for the three cases: " + lookablePixels * scale,
                0.9 * lookablePixels * scale > 180);
        assertEquals(LinkSteps.SEARCHABLE, LinkSteps.reach(uncertain(path, 175)).verdict());
        LinkSteps.Reach look = LinkSteps.reach(uncertain(path, 0.9 * lookablePixels * scale));
        assertEquals(LinkSteps.LOOKABLE, look.verdict());
        assertEquals(0.9 * lookablePixels, look.uncertaintyPixels(), 1e-6);
        assertEquals(LinkSteps.TOO_UNCERTAIN, LinkSteps.reach(uncertain(path, 1.1 * lookablePixels * scale)).verdict());
    }

    /** The path with every frame's uncertainty set to this many arcseconds, the largest on the middle frame. */
    private static TargetedSearch.SessionPath uncertain(TargetedSearch.SessionPath path, double arcsec) {
        List<TargetedSearch.PathFrame> frames = new java.util.ArrayList<>();
        for (int i = 0; i < path.frames().size(); i++) {
            TargetedSearch.PathFrame f = path.frames().get(i);
            double u = i == path.frames().size() / 2 ? arcsec : arcsec / 2;
            frames.add(new TargetedSearch.PathFrame(f.file(), f.number(), f.time(), f.x(), f.y(), u / 60));
        }
        return new TargetedSearch.SessionPath(frames, path.excluded(), path.files(), path.wcs(), path.site(), path.prepared());
    }

    private static List<Integer> numbers(TargetedSearch.SessionPath path) {
        return path.frames().stream().map(TargetedSearch.PathFrame::number).toList();
    }
}
