package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.mpc.TargetedSearchTest;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** The Follow-up planner's Search a session tab, on synthetic plate-solved sessions, built off-screen. */
public class SessionSearchPanelTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static SessionSearchPanel panel(OrbitDetermination.Solution solution) throws Exception {
        return panel(solution, null);
    }

    private static SessionSearchPanel panel(OrbitDetermination.Solution solution, SessionSearchPanel.Keeper kept) throws Exception {
        var panel = new AtomicReference<SessionSearchPanel>();
        SwingUtilities.invokeAndWait(() -> panel.set(new SessionSearchPanel(() -> TargetedSearch.Fitted.of(solution), () -> TargetedSearchTest.SITE,
                "T7", kept)));
        return panel.get();
    }

    /** A short visit with a faint object on a possible orbit: the tab plans the search, finds it and shows its review. */
    @Test public void findsTheObjectAndShowsItsReview() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("session");
        double[] object = TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 12, solution.recoverySamples().getLast());
        File report = new File(session, "detections_20260411_000000");
        assertTrue(report.mkdir());
        assertEquals("a report folder leads to its session's frames", session.getCanonicalFile(),
                SessionSearchPanel.preparedFolder(report).getCanonicalFile());

        var handed = new AtomicReference<File>();
        var asked = new AtomicReference<File>();
        var tab = panel(solution, new SessionSearchPanel.Keeper() {
            @Override public void link(File folder) { handed.set(folder); }

            @Override public RecoveryReport.Info checkKnown(File folder) throws Exception {
                asked.set(folder);
                throw new java.io.IOException("JPL did not answer.");
            }
        });
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(report));
            tab.awaitWork();
            assertNotNull(tab.planText(), tab.plan());
            assertNull(tab.plan().refusal());
            assertTrue(tab.planText(), tab.planText().contains("12 frames on the predicted path") && tab.planText().contains("Searches an ellipse"));
            assertTrue(tab.searchButton().isEnabled());
            assertFalse("within 3′ nothing to search anyway", tab.wideButton().isVisible());

            SwingUtilities.invokeAndWait(() -> tab.searchButton().doClick());
            tab.awaitWork();
            var review = tab.review();
            assertNotNull(tab.verdictText(), review);
            var r = review.result();
            assertEquals(r.verdict(), TargetedSearch.FOUND, r.verdict());
            assertTrue(tab.verdictText(), tab.verdictText().contains("<b>Found</b>"));
            double[] found = r.at(r.framesOnPath() / 2);
            assertEquals(object[0], found[0], 1.5);
            assertEquals(object[1], found[1], 1.5);
            assertNotNull(review.stack());
            assertEquals("a stack per control place", r.controlSnr().size(), review.controlStacks().size());
            assertNotNull("the signal map is drawn", review.map());
            assertFalse("measured in sub-stacks", review.measured().isEmpty());
            // A found night can be kept: a recovery report beside the frames, handed on to be linked.
            assertTrue(tab.keepButton().isVisible() && tab.keepButton().isEnabled());
            SwingUtilities.invokeAndWait(tab::keepShown);
            tab.awaitWork();
            SwingUtilities.invokeAndWait(() -> { });
            tab.awaitWork();
            assertNotNull(handed.get());
            assertEquals("the known objects are asked about next", handed.get(), asked.get());
            assertTrue(tab.verdictText(), tab.verdictText().contains("were not checked: JPL did not answer."));
            assertTrue("can be asked again", tab.checkKnownButton().isVisible() && tab.checkKnownButton().isEnabled());
            assertEquals(session.getCanonicalFile(), handed.get().getParentFile().getCanonicalFile());
            assertTrue(handed.get().getName().startsWith(RecoveryReport.PREFIX));
            var info = RecoveryReport.load(handed.get());
            assertEquals("T7", info.object());
            assertFalse("kept once", tab.keepButton().isEnabled());
            // The stack along the motion found peaks in its middle, above its noise and above a control's stack.
            float sigma = eu.startales.spacepixels.board.Cutouts.Levels.of(review.stack()).sigma();
            assertTrue(peak(review.stack()) + " vs σ " + sigma, peak(review.stack()) > 3 * sigma);
            assertTrue(peak(review.stack()) > peak(review.controlStacks().getFirst()));
            if (System.getenv("SPACEPIXELS_PLANNER_PICTURES") != null) {
                var picture = new AtomicReference<BufferedImage>();
                SwingUtilities.invokeAndWait(() -> {
                    // Laid out in a frame that is never shown, then printed.
                    JFrame frame = new JFrame();
                    frame.getContentPane().add(tab);
                    frame.pack();
                    frame.setSize(1100, 760);
                    frame.validate();
                    BufferedImage image = new BufferedImage(tab.getWidth(), tab.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var g = image.createGraphics();
                    tab.printAll(g);
                    g.dispose();
                    picture.set(image);
                    frame.dispose();
                });
                javax.imageio.ImageIO.write(picture.get(), "png", new File(System.getenv("SPACEPIXELS_PLANNER_PICTURES"), "search.png"));
            }
        } finally {
            tab.close();
        }
    }

    /** Beyond 3′ the tab refuses with the command line's words, and searches the whole ellipse when asked. */
    @Test public void searchesTheWholeEllipseWhenAsked() throws Exception {
        var solution = TargetedSearchTest.solution(0.02);
        File session = temporary.newFolder("wide");
        var samples = solution.recoverySamples();
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 6,
                Duration.ofMinutes(5), 25, samples.get(samples.size() * 3 / 4));
        var tab = panel(solution);
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(session));
            tab.awaitWork();
            assertNotNull(tab.plan().refusal());
            assertTrue(tab.planText(), tab.planText().contains("more than the 3.0′ the targeted search covers"));
            assertTrue(tab.planText(), tab.planText().contains("Search the whole ellipse anyway") && tab.planText().contains("places"));
            assertFalse(tab.searchButton().isEnabled());
            assertTrue(tab.wideButton().isVisible() && tab.wideButton().isEnabled());
            SwingUtilities.invokeAndWait(() -> tab.wideButton().doClick());
            tab.awaitWork();
            var r = tab.review().result();
            assertTrue(r.beyondLimit());
            assertEquals(tab.verdictText(), TargetedSearch.FOUND, r.verdict());
            assertTrue(tab.verdictText(), tab.verdictText().contains("beyond 3′"));
        } finally {
            tab.close();
        }
    }

    /** A folder without prepared frames is named as such. */
    @Test public void aFolderWithoutFramesIsRefused() throws Exception {
        var tab = panel(TargetedSearchTest.solution(0.0066));
        try {
            File empty = temporary.newFolder("empty");
            SwingUtilities.invokeAndWait(() -> tab.open(empty));
            assertTrue(tab.planText(), tab.planText().contains("No prepared frames"));
            assertFalse(tab.searchButton().isEnabled());
            // Images that are not prepared yet: the tab says how to prepare a few frames.
            File raw = temporary.newFolder("raw");
            for (int i = 1; i <= 2; i++) assertTrue(new File(raw, "light_" + i + ".fits.fz").createNewFile());
            SwingUtilities.invokeAndWait(() -> tab.open(raw));
            assertTrue(tab.planText(), tab.planText().contains("2 images that are not prepared yet")
                    && tab.planText().contains("No detection is needed"));
            assertFalse(tab.searchButton().isEnabled());
        } finally {
            tab.close();
        }
    }

    private static float peak(float[][] stack) {
        int c = stack.length / 2;
        float most = Float.NEGATIVE_INFINITY;
        for (int y = c - 2; y <= c + 2; y++) for (int x = c - 2; x <= c + 2; x++) if (!Float.isNaN(stack[y][x])) most = Math.max(most, stack[y][x]);
        return most;
    }
}
