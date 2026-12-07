package eu.startales.spacepixels.gui;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;

/** The follow-up list: added and removed in the planner, kept in its file, and opened again without the report. */
public class FollowUpListTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void anObjectIsListedOpenedAgainAndRemoved() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        var list = new FollowUpList(new File(temporary.getRoot(), FollowUpList.FILE_NAME));
        File report = temporary.newFolder("session", "detections_20180920_000000");
        Instant latest = FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(80));
        var listing = new FollowUpList.Listing(list, report, "T1", "T1 · 20 Sep 2018", true);
        var inputs = new FollowUpPlanner.Inputs("T1", FollowUpPlannerTest.orbit(3), FollowUpPlannerTest.ensemble(), 1, latest,
                FollowUpPlannerTest.ATHENS, new RecoveryPlanner.CameraContext(60, 40, 2.5),
                List.of(new FollowUpSkyViews.Observed(latest, 10, 20)), null, null, null, null, null, false, null, listing, null);

        // Nothing is listed by opening the planner; the user adds it.
        var planner = new AtomicReference<FollowUpPlanner>();
        SwingUtilities.invokeAndWait(() -> planner.set(new FollowUpPlanner(null, inputs)));
        try {
            assertTrue(list.entries().isEmpty());
            assertEquals("Add to follow-up list", planner.get().listButton().getText());
            SwingUtilities.invokeAndWait(() -> planner.get().listButton().doClick());
            assertEquals("Remove from follow-up list", planner.get().listButton().getText());
        } finally {
            SwingUtilities.invokeAndWait(() -> planner.get().dispose());
        }
        var entries = list.entries();
        assertEquals(1, entries.size());
        var entry = entries.getFirst();
        assertEquals(FollowUpList.key(report, "T1"), entry.key());
        assertEquals("T1", entry.objectId());
        assertEquals(FollowUpPlannerTest.orbit(3), entry.orbit());
        assertEquals(21, entry.samples().size());
        assertEquals(latest, entry.latest());
        assertEquals(FollowUpPlannerTest.ATHENS, entry.site());
        assertEquals(new RecoveryPlanner.CameraContext(60, 40, 2.5), entry.camera());
        assertEquals(1, entry.observed().size());

        // The list window works out the next dark window and the limit, and opens the planner without the report.
        var window = new AtomicReference<FollowUpListWindow>();
        SwingUtilities.invokeAndWait(() -> window.set(new FollowUpListWindow(null, list, null, null, () -> latest)));
        try {
            window.get().awaitWork();
            var model = window.get().model();
            assertEquals(1, model.getRowCount());
            assertEquals("T1 · 20 Sep 2018", model.getValueAt(0, 0));
            assertTrue(String.valueOf(model.getValueAt(0, 2)), String.valueOf(model.getValueAt(0, 2)).contains("UTC"));
            assertTrue(String.valueOf(model.getValueAt(0, 3)), String.valueOf(model.getValueAt(0, 3)).contains("2°"));
            SwingUtilities.invokeAndWait(() -> {
                window.get().table().setRowSelectionInterval(0, 0);
                window.get().openChosen();
            });
            var opened = window.get().planner();
            assertNotNull(opened);
            assertTrue(opened.getTitle(), opened.getTitle().contains("T1 · 20 Sep 2018"));
            assertEquals("Remove from follow-up list", opened.listButton().getText());
            SwingUtilities.invokeAndWait(() -> window.get().removeNow(entry));
            assertTrue(list.entries().isEmpty());
            assertEquals(0, model.getRowCount());
        } finally {
            SwingUtilities.invokeAndWait(() -> window.get().dispose());
        }
    }

    /** Opening a listed object's planner from its report takes the newer fit; an unlisted one stays off the list. */
    @Test public void aListedObjectTakesItsReportsNewerFit() throws Exception {
        var list = new FollowUpList(new File(temporary.getRoot(), FollowUpList.FILE_NAME));
        File report = temporary.newFolder("detections_x");
        Instant latest = FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(80));
        var listing = new FollowUpList.Listing(list, report, "T2", "T2", true);
        var first = new FollowUpPlanner.Inputs("T2", FollowUpPlannerTest.orbit(3), List.of(), 1, latest, FollowUpPlannerTest.ATHENS,
                null, List.of(), null, null, null, null, null, false, null, listing, null);
        list.update(FollowUpList.entry(listing, first, Instant.now()));
        assertTrue("update does not add", list.entries().isEmpty());
        list.put(FollowUpList.entry(listing, first, Instant.parse("2026-01-01T00:00:00Z")));
        var later = new FollowUpPlanner.Inputs("T2", FollowUpPlannerTest.orbit(3.1), List.of(), 2, latest.plus(Duration.ofDays(2)),
                FollowUpPlannerTest.ATHENS, null, List.of(), null, null, null, null, null, false, null, listing, null);
        list.update(FollowUpList.entry(listing, later, Instant.now()));
        var entry = list.entries().getFirst();
        assertEquals(2, entry.nights());
        assertEquals(FollowUpPlannerTest.orbit(3.1), entry.orbit());
        assertEquals("added stays", "2026-01-01T00:00:00Z", entry.addedUtc());
    }
}
