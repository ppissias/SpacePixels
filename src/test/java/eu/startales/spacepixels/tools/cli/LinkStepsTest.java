package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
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

        LinkSteps.SessionPath all = LinkSteps.path(solution, workspace, site, session);
        assertNotNull(all);
        assertEquals(List.of(1, 2, 3, 4, 5, 6), numbers(all));
        assertEquals(0, all.excluded());
        for (LinkSteps.PathFrame frame : all.frames()) {
            assertEquals("the object is predicted at the frame centre", 47.5, frame.x(), 2.0);
            assertEquals(47.5, frame.y(), 2.0);
        }

        FrameExclusions.save(session.prepared(), FrameExclusions.of(List.of("frame_02.fit", "frame_04.fit")));
        LinkSteps.SessionPath path = LinkSteps.path(solution, workspace, site, session);
        assertEquals("excluded frames 2 and 4 are not on the path; the others keep their numbers",
                List.of(1, 3, 5, 6), numbers(path));
        assertEquals(2, path.excluded());
        assertEquals("the session still has all its frames", 6, path.files().length);
        for (LinkSteps.PathFrame frame : path.frames()) {
            assertEquals(String.format("frame_%02d.fit", frame.number()), frame.file().getFileName());
        }
    }

    private static List<Integer> numbers(LinkSteps.SessionPath path) {
        return path.frames().stream().map(LinkSteps.PathFrame::number).toList();
    }
}
