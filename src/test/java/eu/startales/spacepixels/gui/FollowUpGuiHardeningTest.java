/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.mpc.TargetedSearchTest;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

/**
 * Verifies F53 GUI hardening fixes: safe {@code Save plan…} when {@code savePlan} is null, clearing {@code keptFolder}
 * on session switch/re-search, honest async link failure/retry + refit installation into {@link FollowUpPlanner} and
 * {@link FollowUpList}, custom site/camera persistence to {@link FollowUpList}, and nominal-only uncertainty messaging.
 */
public class FollowUpGuiHardeningTest {

    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    /** When {@code savePlan} is null (as in list-only planners), Save plan… is hidden/disabled and cannot throw NPE. */
    @Test
    public void savePlanButtonIsHiddenAndDisabledWhenCallbackIsNull() throws Exception {
        var panelRef = new AtomicReference<RecoveryPlanner.PlanPanel>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(RecoveryPlanner.panel(
                "T1", FollowUpPlannerTest.orbit(3.0), List.of(), 1,
                FollowUpPlannerTest.EPOCH.toEpochMilli(), FollowUpPlannerTest.ATHENS,
                null, null, null, FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(1)), null)));
        JButton save = findButton(panelRef.get(), "Save plan…");
        assertNotNull(save);
        assertFalse("Save plan must be hidden when no callback exists", save.isVisible());
        assertFalse("Save plan must be disabled when no callback exists", save.isEnabled());
    }

    /** Switching sessions after keeping a recovery clears {@code keptFolder} so Check known objects cannot crash on null review. */
    @Test
    public void switchingSessionClearsKeptFolderAndPreventsStaleCheckKnownState() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File sessionA = temporary.newFolder("sessionA");
        File sessionB = temporary.newFolder("sessionB");
        TargetedSearchTest.writeSession(sessionA, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 12, solution.recoverySamples().getLast());

        var keeper = new SessionSearchPanel.Keeper() {
            @Override
            public RecoveryReport.Info checkKnown(File folder) throws Exception {
                throw new java.io.IOException("offline");
            }
        };
        var panelRef = new AtomicReference<SessionSearchPanel>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(new SessionSearchPanel(
                () -> TargetedSearch.Fitted.of(solution), () -> TargetedSearchTest.SITE, "T7", keeper, null)));
        SessionSearchPanel panel = panelRef.get();
        try {
            SwingUtilities.invokeAndWait(() -> panel.open(sessionA));
            panel.awaitWork();
            SwingUtilities.invokeAndWait(() -> panel.searchButton().doClick());
            panel.awaitWork();
            SwingUtilities.invokeAndWait(panel::keepShown);
            panel.awaitWork();
            SwingUtilities.invokeAndWait(() -> { });
            panel.awaitWork();
            assertNotNull(panel.keptFolder());
            assertTrue(panel.checkKnownButton().isVisible());

            // Switching to another folder clears keptFolder and hides Check known objects.
            SwingUtilities.invokeAndWait(() -> panel.open(sessionB));
            assertNull("keptFolder must be cleared when opening another folder", panel.keptFolder());
            assertFalse("Check known button must hide after clearResult", panel.checkKnownButton().isVisible());
            assertFalse("Check known button must be disabled after clearResult", panel.checkKnownButton().isEnabled());
        } finally {
            panel.close();
        }
    }

    /** Async link failure reports error with Retry linking; retry success installs the refitted orbit into planner and list. */
    @Test
    public void asyncLinkFailureOffersRetryAndSuccessUpdatesPlannerAndList() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("session_link");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 12, solution.recoverySamples().getLast());

        var list = new FollowUpList(new File(temporary.getRoot(), FollowUpList.FILE_NAME));
        File report = temporary.newFolder("detections_link");
        Instant latest = FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(80));
        var listing = new FollowUpList.Listing(list, report, "T1", "T1", true);

        AtomicInteger attempts = new AtomicInteger();
        var updatedOrbit = FollowUpPlannerTest.orbit(3.05);
        Instant updatedLatest = latest.plus(Duration.ofDays(3));
        var keeper = new SessionSearchPanel.Keeper() {
            @Override
            public void link(File folder, BiConsumer<SessionSearchPanel.LinkOutcome, String> onComplete) {
                int n = attempts.incrementAndGet();
                SwingUtilities.invokeLater(() -> {
                    if (n == 1) {
                        onComplete.accept(null, "disk full");
                    } else {
                        onComplete.accept(new SessionSearchPanel.LinkOutcome(
                                updatedOrbit, FollowUpPlannerTest.ensemble(), 2, updatedLatest, List.of(), null), null);
                    }
                });
            }

            @Override
            public RecoveryReport.Info checkKnown(File folder) throws Exception {
                throw new java.io.IOException("skipped in test");
            }
        };

        var inputs = new FollowUpPlanner.Inputs("T1", solution.orbit(), solution.recoverySamples(), 1, latest,
                TargetedSearchTest.SITE, new RecoveryPlanner.CameraContext(60, 40, 2.5),
                List.of(), null, null, null, null, null, false, keeper, listing, null);
        var plannerRef = new AtomicReference<FollowUpPlanner>();
        SwingUtilities.invokeAndWait(() -> plannerRef.set(new FollowUpPlanner(null, inputs)));
        FollowUpPlanner planner = plannerRef.get();
        try {
            // Put object on follow-up list so we verify refit propagates there too.
            SwingUtilities.invokeAndWait(() -> planner.listButton().doClick());
            assertEquals(1, list.entries().getFirst().nights());

            SessionSearchPanel tab = planner.searchPanel();
            SwingUtilities.invokeAndWait(() -> tab.open(session));
            tab.awaitWork();
            SwingUtilities.invokeAndWait(() -> tab.searchButton().doClick());
            tab.awaitWork();
            SwingUtilities.invokeAndWait(tab::keepShown);
            tab.awaitWork();
            SwingUtilities.invokeAndWait(() -> { });

            assertTrue("Link failure must be reported honestly: " + tab.verdictText(),
                    tab.verdictText().contains("linking failed: disk full"));
            assertTrue("Retry linking button must appear after failure",
                    tab.retryLinkButton().isVisible() && tab.retryLinkButton().isEnabled());
            assertEquals("Planner must still hold 1 night before retry", 1, planner.activeNights());

            // Retry linking: now succeeds and installs the 2-night refit.
            SwingUtilities.invokeAndWait(() -> tab.retryLinkButton().doClick());
            SwingUtilities.invokeAndWait(() -> { });
            tab.awaitWork();
            planner.awaitWork();

            assertFalse("Retry button hides after success", tab.retryLinkButton().isVisible());
            assertTrue("Success message reports refitted nights: " + tab.verdictText(),
                    tab.verdictText().contains("Orbit refitted (2 nights)"));
            assertEquals(2, planner.activeNights());
            assertEquals(updatedOrbit, planner.activeOrbit());
            assertEquals("Follow-up list entry must update with refitted orbit", 2, list.entries().getFirst().nights());
            assertEquals(updatedOrbit, list.entries().getFirst().orbit());
        } finally {
            SwingUtilities.invokeAndWait(planner::dispose);
        }
    }

    /** Custom site and camera edits in {@link FollowUpPlanner} are persisted when adding or updating {@link FollowUpList}. */
    @Test
    public void customSiteAndCameraEditsPersistToFollowUpList() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        var list = new FollowUpList(new File(temporary.getRoot(), FollowUpList.FILE_NAME));
        File report = temporary.newFolder("detections_custom");
        Instant latest = FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(80));
        var listing = new FollowUpList.Listing(list, report, "T9", "T9", true);
        var inputs = new FollowUpPlanner.Inputs("T9", FollowUpPlannerTest.orbit(3.0), FollowUpPlannerTest.ensemble(), 1,
                latest, FollowUpPlannerTest.ATHENS, new RecoveryPlanner.CameraContext(60, 40, 2.5),
                List.of(), null, null, null, null, null, false, null, listing, null);

        var plannerRef = new AtomicReference<FollowUpPlanner>();
        SwingUtilities.invokeAndWait(() -> plannerRef.set(new FollowUpPlanner(null, inputs)));
        FollowUpPlanner planner = plannerRef.get();
        try {
            planner.awaitWork();
            // Edit site & camera BEFORE adding to list.
            SwingUtilities.invokeAndWait(() -> {
                planner.latitudeField().setText("-24.6");
                planner.longitudeField().setText("-70.4");
                planner.applySite();
                planner.fieldWidthField().setText("120");
                planner.fieldHeightField().setText("80");
                planner.applyCamera();
                planner.listButton().doClick();
            });
            planner.awaitWork();

            FollowUpList.Entry first = list.entries().getFirst();
            assertEquals(-24.6, first.site().latitudeDeg(), 1e-6);
            assertEquals(-70.4, first.site().longitudeDeg(), 1e-6);
            assertEquals(120.0, first.camera().fovWidthArcmin(), 1e-6);
            assertEquals(80.0, first.camera().fovHeightArcmin(), 1e-6);

            // Edit site & camera AFTER adding to list: existing entry updates automatically.
            SwingUtilities.invokeAndWait(() -> {
                planner.latitudeField().setText("28.76");
                planner.longitudeField().setText("-17.89");
                planner.applySite();
                planner.fieldWidthField().setText("45");
                planner.fieldHeightField().setText("30");
                planner.applyCamera();
            });
            planner.awaitWork();

            FollowUpList.Entry updated = list.entries().getFirst();
            assertEquals(28.76, updated.site().latitudeDeg(), 1e-6);
            assertEquals(-17.89, updated.site().longitudeDeg(), 1e-6);
            assertEquals(45.0, updated.camera().fovWidthArcmin(), 1e-6);
            assertEquals(30.0, updated.camera().fovHeightArcmin(), 1e-6);
        } finally {
            SwingUtilities.invokeAndWait(planner::dispose);
        }
    }

    /** A nominal-only planner (empty ensemble, e.g. Find_Orb) states sky uncertainty is unavailable instead of "within 3′". */
    @Test
    public void nominalOnlyPlannerReportsSkyUncertaintyUnavailable() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Instant latest = FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(80));
        var inputs = new FollowUpPlanner.Inputs("T4", FollowUpPlannerTest.orbit(3.0), List.of(), 2, latest,
                FollowUpPlannerTest.ATHENS, new RecoveryPlanner.CameraContext(60, 40, 2.5),
                List.of(), null, null, null, null, null, false, null, null, null);
        var plannerRef = new AtomicReference<FollowUpPlanner>();
        SwingUtilities.invokeAndWait(() -> plannerRef.set(new FollowUpPlanner(null, inputs)));
        FollowUpPlanner planner = plannerRef.get();
        try {
            planner.awaitWork();
            planner.awaitWork();
            assertTrue(planner.headerText(), planner.headerText().contains("Sky uncertainty unavailable"));
            assertTrue(planner.detailsText(), planner.detailsText().contains("Sky uncertainty unavailable"));
            assertFalse("Nominal-only fit must never claim uncertainty is within 3′: " + planner.detailsText(),
                    planner.detailsText().contains("within 3"));
            assertNull("No searchable stretch without an ensemble", planner.searchableUntil());
        } finally {
            SwingUtilities.invokeAndWait(planner::dispose);
        }
    }

    /** Finds a button by visible label inside a Swing container tree. */
    private static JButton findButton(Container container, String text) {
        for (Component c : container.getComponents()) {
            if (c instanceof JButton b && text.equals(b.getText())) return b;
            if (c instanceof Container child) {
                JButton found = findButton(child, text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
