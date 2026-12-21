package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.session.ApplicationStorage;
import nom.tam.fits.Fits;
import nom.tam.fits.HeaderCard;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

/**
 * The Asteroids &amp; Comets window on a small synthetic session and report: its objects and statuses, observation
 * ticks that keep the table, the ADES export and its missing details, the e-mail detail, and a light curve with bins.
 * The window opens off screen and is driven on the event thread; the mouse is not moved. Skipped without a display.
 */
public class AsteroidsCometsWindowTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test(timeout = 120_000)
    public void reviewsExportsAndMeasuresObjects() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("session").toPath());
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        File reportFolder = report(folder.newFolder("report"), files);
        var report = ReportedObjects.load(reportFolder);
        var config = new AppConfig();
        config.observatoryCode = "W84";
        config.mpcSubmitter = "A. Tester";
        config.mpcObservers = "A. Observer";
        config.mpcMeasurers = "A. Tester";
        config.mpcTelescopeDesign = "Reflector";
        config.mpcAperture = "0.2";
        config.mpcDetector = "CMOS";
        var settings = ApplicationSettings.inMemory(config);
        var window = onEdt(() -> {
            var w = new AsteroidsCometsWindow(null, files, report, wcs, correction(wcs), settings, new ApplicationStorage(),
                    VisualizationSettings.defaults(), new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null,
                    () -> predictions(wcs, files[0].getObservationTimestamp()));
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            JTable objects = onEdt(() -> tables(window).getFirst());
            assertEquals(2, (int) onEdt(objects::getRowCount));
            assertEquals("T1", onEdt(() -> objects.getValueAt(0, 1)));
            assertEquals("FM1", onEdt(() -> objects.getValueAt(1, 1)));
            assertEquals("Known", onEdt(() -> objects.getValueAt(0, 2)));
            assertEquals("Check", onEdt(() -> objects.getValueAt(1, 2)));
            assertEquals("Kind", onEdt(() -> objects.getColumnName(5)));
            assertEquals(6, (int) onEdt(objects::getColumnCount));
            assertEquals("Track", onEdt(() -> objects.getValueAt(0, 5)));
            assertEquals("Faint mover", onEdt(() -> objects.getValueAt(1, 5)));
            // "At the MPC" sits below "Orbit · Built-in & Find_Orb" in the side panel, and for Known track T1
            // manual MPC designation is disabled while Submitted from this night remains enabled.
            onEdt(() -> {
                JLabel orbitHeading = labelContaining(window, "Orbit · Built-in & Find_Orb");
                JLabel mpcHeading = labelContaining(window, "At the MPC");
                Point orbitPos = SwingUtilities.convertPoint(orbitHeading, 0, 0, window.getContentPane());
                Point mpcPos = SwingUtilities.convertPoint(mpcHeading, 0, 0, window.getContentPane());
                assertTrue("At the MPC (" + mpcPos.y + ") sits below Orbit (" + orbitPos.y + ")", mpcPos.y > orbitPos.y);
                assertFalse("Save designation disabled for Known object T1", button(window, "Save designation").isEnabled());
                assertTrue("Submitted from this night stays enabled for Known object T1",
                        button(window, "Submitted from this night").isEnabled());
                return null;
            });
            // External JPL SBDB details link is shown for the identified object T1 and hidden for unmatched FM1.
            assertTrue(onEdt(() -> button(window, "JPL details: 649341 (2011 DK30) ↗").isVisible()));
            assertEquals("https://ssd.jpl.nasa.gov/tools/sbdb_lookup.html#/?sstr=649341",
                    onEdt(() -> button(window, "JPL details: 649341 (2011 DK30) ↗").getToolTipText()));
            // Identification details appear in a structured key/value table (Field / Details), and the right pane opens at the top ("Before you report").
            JTable idTable = onEdt(() -> tables(window).get(2));
            assertEquals("Field", onEdt(() -> idTable.getColumnName(0)));
            assertEquals("Details", onEdt(() -> idTable.getColumnName(1)));
            assertTrue("Identification table shows T1", onEdt(() -> tableContains(idTable, "T1 · Track")));
            assertTrue("Identification table shows known name", onEdt(() -> tableContains(idTable, "649341 (2011 DK30)")));
            JScrollPane sideScroll = onEdt(() -> {
                JLabel beforeLabel = labelContaining(window, "Before you report");
                return (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, beforeLabel);
            });
            waitFor("right scroll pane starts at top showing Before you report",
                    () -> onEdt(() -> sideScroll.getVerticalScrollBar().getValue() == 0
                            && sideScroll.getViewport().getViewPosition().y == 0));
            // All three main panes have modest minimums so the horizontal splitters can be resized freely in either direction.
            List<JSplitPane> splits = onEdt(() -> all(window.getContentPane(), JSplitPane.class, new ArrayList<>()));
            assertEquals(3, splits.size());
            onEdt(() -> {
                JSplitPane mainSplit = splits.getFirst();
                mainSplit.setDividerLocation(900);
                mainSplit.validate();
                assertTrue("Main split moves to 900", Math.abs(mainSplit.getDividerLocation() - 900) <= 5);
                mainSplit.setDividerLocation(1100);
                mainSplit.validate();
                assertTrue("Main split moves to 1100", Math.abs(mainSplit.getDividerLocation() - 1100) <= 5);
                return null;
            });
            // Applying MPC ITF results populates both the Identification summary table and the structured matches table.
            onEdt(() -> {
                var trk = new eu.startales.spacepixels.mpc.MpcItfCatalog.Tracklet("W84", "Iuja1KU", 4, 0L, 3_600_000L, 1_800_000L,
                        56.0, 24.0, 24.8, 262.0, "23.2 V");
                var same = new eu.startales.spacepixels.mpc.MpcItfCatalog.Match(trk, true, 0.0, 0.2, 0.1, 0.0);
                var fm = new eu.startales.spacepixels.mpc.MpcItfCatalog.FindingMatches("T1", List.of(same), List.of());
                window.applyItfResult(new eu.startales.spacepixels.mpc.MpcItfCatalog.SearchResult(
                        java.time.Instant.parse("2026-11-26T00:00:00Z"), 100L, 1, Map.of("T1", fm)));
                return null;
            });
            JTable matchTable = onEdt(() -> tables(window).get(3));
            assertTrue("ITF match table becomes visible", onEdt(matchTable::isShowing));
            assertTrue("ITF match table lists W84 Iuja1KU", onEdt(() -> tableContains(matchTable, "W84 Iuja1KU")));
            assertTrue("Nearby & MPC ITF info icon becomes visible beside the matches header",
                    onEdt(() -> all(window.getContentPane(), AbstractButton.class, new ArrayList<>()).stream()
                            .anyMatch(b -> "ⓘ".equals(b.getText())
                                    && "How Nearby and MPC ITF Offset and Motion are calculated".equals(b.getAccessibleContext().getAccessibleName())
                                    && b.isShowing())));
            // Local per-frame Asinh stretch controls and loading progress bar are present.
            assertTrue(onEdt(() -> all(window.getContentPane(), JProgressBar.class, new ArrayList<>()).size() >= 1));
            assertEquals(eu.startales.spacepixels.fits.StretchAlgorithm.ASINH,
                    onEdt(() -> combo(window, eu.startales.spacepixels.fits.StretchAlgorithm.ASINH).getSelectedItem()));
            // Wait for T1 frames to load, then check FM1 faint-mover review assets (residual + shift stack).
            waitFor("T1 frames loaded", () -> onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("T1 · frame 1"))));
            // Find_Orb shows its program path ("Not set" initially), executable hint, and updates orbit status right in its section.
            assertTrue(onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("Program: Not set"))));
            assertTrue(onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("fo64.exe") && l.getText().contains("fo32.exe"))));
            // Selecting faint mover FM1 automatically loads review assets and measures both sub-stacks and its light curve.
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; });
            assertTrue("Identification table shows FM1 score", onEdt(() -> tableContains(idTable, "12.4")));
            assertTrue("Save designation enabled for unidentified FM1", onEdt(() -> button(window, "Save designation").isEnabled()));
            waitFor("FM1 frames and faint-mover assets loaded", () -> onEdt(() -> button(window, "Residual & stack").isVisible()));
            assertTrue(onEdt(() -> button(window, "Residual & stack").isSelected()));
            waitFor("FM1 sub-stacks measured automatically", () -> onEdt(() -> tableContains(idTable, "#1 ·")));
            waitFor("FM1 light curve measured automatically", () -> onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("FM1 · 5 frames ·"))));
            // Clearing FM1's selected observations and clicking Compute orbit reports the minimum-observation message.
            onEdt(() -> { button(window, "None").doClick(); button(window, "Compute orbit").doClick(); return null; });
            assertTrue(onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("needs at least three selected observations of FM1"))));
            onEdt(() -> { button(window, "All").doClick(); objects.setRowSelectionInterval(0, 0); return null; });
            assertFalse("T1 track hides faint-mover Residual & stack toggle", onEdt(() -> button(window, "Residual & stack").isVisible()));

            // Unticking an observation keeps the table and the selected object (once it emptied the table).
            JTable observationsTable = onEdt(() -> tables(window).get(1));
            waitFor("T1's observations", () -> onEdt(observationsTable::getRowCount) == 5);
            onEdt(() -> { observationsTable.getModel().setValueAt(Boolean.FALSE, 0, 0); return null; });
            assertEquals(5, (int) onEdt(observationsTable::getRowCount));
            assertEquals(0, (int) onEdt(objects::getSelectedRow));

            // Compute orbit fits T1, and Follow-up planner… opens the planner for it, which finds how far it can be followed.
            onEdt(() -> { button(window, "Compute orbit").doClick(); return null; });
            waitFor("T1's orbit", () -> onEdt(() -> button(window, "Follow-up planner…").isEnabled()));
            onEdt(() -> { button(window, "Follow-up planner…").doClick(); return null; });
            FollowUpPlanner planner = onEdt(() -> java.util.Arrays.stream(Window.getWindows())
                    .filter(w -> w instanceof FollowUpPlanner && w.isShowing()).map(w -> (FollowUpPlanner) w).findFirst().orElse(null));
            assertNotNull("the planner opens", planner);
            assertTrue(onEdt(planner::headerText), onEdt(planner::headerText).contains("T1"));
            planner.awaitWork();
            planner.awaitWork();
            assertNotNull("the planner finds how far the prediction can be followed", onEdt(planner::limit));
            assertNotNull(onEdt(planner::scene));
            onEdt(() -> { planner.dispose(); return null; });
            waitFor("T1's orbit saved beside the report",
                    () -> eu.startales.spacepixels.mpc.SavedOrbits.load(reportFolder).containsKey("T1"));
            assertTrue(onEdt(() -> labelContaining(window, "Preliminary orbit").getText()).contains("computed "));

            // The export shows the known object by its number; both status and PSV boxes are read-only, self-scrolling and fixed-height.
            JTextArea psv = onEdt(() -> areas(window).stream().filter(a -> !a.isEditable() && a.getFont().getFamily().equals(Font.MONOSPACED))
                    .findFirst().orElseThrow());
            JTextArea problems = onEdt(() -> areas(window).stream().filter(a -> !a.isEditable() && a != psv)
                    .findFirst().orElseThrow());
            onEdt(() -> {
                JScrollPane psvScroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, psv);
                JScrollPane problemsScroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, problems);
                assertTrue("PSV area sits in its own JScrollPane", psvScroll != null && psvScroll.getViewport().getView() == psv);
                assertTrue("Problems area sits in its own JScrollPane", problemsScroll != null && problemsScroll.getViewport().getView() == problems);
                assertEquals("PSV scroll height is fixed (min == pref)", psvScroll.getMinimumSize().height, psvScroll.getPreferredSize().height);
                assertEquals("PSV scroll height is fixed (max == pref)", psvScroll.getMaximumSize().height, psvScroll.getPreferredSize().height);
                assertEquals("Problems scroll height is fixed (min == pref)", problemsScroll.getMinimumSize().height, problemsScroll.getPreferredSize().height);
                assertEquals("Problems scroll height is fixed (max == pref)", problemsScroll.getMaximumSize().height, problemsScroll.getPreferredSize().height);
                return null;
            });
            waitFor("the ADES file", () -> onEdt(psv::getText).contains("649341 |"));
            assertTrue(onEdt(psv::getText).contains("! mpcCode W84"));
            assertTrue(onEdt(() -> button(window, "Check schema").isEnabled()));
            assertTrue(onEdt(() -> button(window, "Test with the MPC…").isEnabled()));
            JTextField submitter = onEdt(() -> fieldWithText(window, "A. Tester"));
            onEdt(() -> { submitter.setText(""); return null; });
            waitFor("the missing submitter", () -> onEdt(psv::getText).isEmpty());
            assertFalse(onEdt(() -> button(window, "Test with the MPC…").isEnabled()));
            onEdt(() -> { submitter.setText("A. Tester"); return null; });
            // An object that goes to the MPC as a new one is named while no check has covered it; a Known one is not.
            waitFor("the file again", () -> onEdt(psv::getText).contains("649341 |"));
            assertFalse(onEdt(problems::getText), onEdt(problems::getText).contains("has not been run on it"));
            onEdt(() -> { objects.setValueAt(true, 1, 0); return null; });
            waitFor("both objects in the file", () -> onEdt(problems::getText).startsWith("Ready: 2 objects"));
            String unchecked = onEdt(problems::getText);
            assertTrue(unchecked, unchecked.contains("FM1: identify has not been run on it"));
            assertTrue(unchecked, unchecked.contains("FM1: itf has not been run on it"));
            assertFalse(unchecked, unchecked.contains("T1: "));
            onEdt(() -> { objects.setValueAt(false, 1, 0); return null; });

            // The e-mail detail is kept with the other details, never in the file.
            JTextField email = onEdt(() -> emailField(window));
            onEdt(() -> { email.setText("someone@example.org"); button(window, "Save details").doClick(); return null; });
            waitFor("the saved e-mail", () -> "someone@example.org".equals(settings.getConfig().mpcEmail));
            assertFalse(onEdt(psv::getText).contains("someone@example.org"));

            // Compare again with predictions that now include FM1's object: it becomes Known in the window.
            onEdt(() -> { button(window, "Compare again").doClick(); return null; });
            assertEquals("Known", onEdt(() -> objects.getValueAt(1, 2)));
            assertEquals("2026 AB1", onEdt(() -> objects.getValueAt(1, 3)));
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; });
            assertTrue(onEdt(() -> button(window, "JPL details: 2026 AB1 ↗").isVisible()));
            assertEquals("https://ssd.jpl.nasa.gov/tools/sbdb_lookup.html#/?sstr=2026%20AB1",
                    onEdt(() -> button(window, "JPL details: 2026 AB1 ↗").getToolTipText()));
            String compared = onEdt(() -> labels(window).stream().map(JLabel::getText).filter(t -> t.contains("Compared with")).findFirst().orElse("none"));
            assertTrue(compared, compared.contains("FM1 Check → Known 2026 AB1") && compared.contains("Saved."));
            assertEquals("T1 keeps its identification", "Known", onEdt(() -> objects.getValueAt(0, 2)));
            assertTrue("saved beside the report", new File(reportFolder, eu.startales.spacepixels.mpc.LaterIdentifications.FILE_NAME).isFile());
            onEdt(() -> { objects.setRowSelectionInterval(0, 0); return null; });

            // T1's light curve is also measured automatically when selected, then switched to bins of 2.
            waitFor("the light curve", () -> onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("T1 · 5 frames ·"))));
            JLabel curveLabel = onEdt(() -> labelContaining(window, "T1 · 5 frames ·"));
            assertTrue(onEdt(curveLabel::getText), onEdt(curveLabel::getText).contains("uncorrected"));
            onEdt(() -> { combo(window, "Bins of 2").setSelectedItem("Bins of 2"); return null; });
            assertTrue(onEdt(curveLabel::getText), onEdt(curveLabel::getText).contains("2 bins of 2 frames"));
        } finally {
            onEdt(() -> { window.dispose(); return null; });
        }

        // Opened again, the window shows the identification made after the report.
        var reopened = onEdt(() -> {
            AsteroidsCometsWindow w;
            try {
                w = new AsteroidsCometsWindow(null, files, ReportedObjects.load(reportFolder), wcs, correction(wcs), settings, new ApplicationStorage(),
                        VisualizationSettings.defaults(), new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null, () -> null);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            JTable objects = onEdt(() -> tables(reopened).getFirst());
            assertEquals("Known", onEdt(() -> objects.getValueAt(1, 2)));
            assertEquals("2026 AB1", onEdt(() -> objects.getValueAt(1, 3)));
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; });
            assertTrue(onEdt(() -> button(reopened, "JPL details: 2026 AB1 ↗").isVisible()));
            assertEquals("https://ssd.jpl.nasa.gov/tools/sbdb_lookup.html#/?sstr=2026%20AB1",
                    onEdt(() -> button(reopened, "JPL details: 2026 AB1 ↗").getToolTipText()));
            assertTrue(onEdt(() -> labels(reopened).stream().anyMatch(l -> l.getText().contains("made after the report"))));

            // T1's orbit is shown again without a new fit, and the planner opens on it at once.
            onEdt(() -> { objects.setRowSelectionInterval(0, 0); return null; });
            waitFor("T1's saved orbit", () -> onEdt(() -> button(reopened, "Follow-up planner…").isEnabled()));
            assertTrue(onEdt(() -> labelContaining(reopened, "Preliminary orbit").getText()).contains("computed "));
            // Ticking the observation left out of the fit makes it stale; unticking it again shows it once more.
            JTable observationsTable = onEdt(() -> tables(reopened).get(1));
            onEdt(() -> { observationsTable.getModel().setValueAt(Boolean.TRUE, 0, 0); return null; });
            assertFalse(onEdt(() -> button(reopened, "Follow-up planner…").isEnabled()));
            assertTrue(onEdt(() -> labels(reopened).stream().anyMatch(l -> l.getText().contains("was fitted to other observations"))));
            onEdt(() -> { observationsTable.getModel().setValueAt(Boolean.FALSE, 0, 0); return null; });
            assertTrue(onEdt(() -> button(reopened, "Follow-up planner…").isEnabled()));
        } finally {
            onEdt(() -> { reopened.dispose(); return null; });
        }
    }

    /**
     * Identify all fetches the objects near the findings and matches them as the report and Compare again do: an
     * object on FM1's path is confirmed Known; one 20 pixels off fails the frame-by-frame match but lies within 1′ with
     * agreeing motion, so FM1 becomes Possible; with saved predictions, the objects they lack are added to them.
     */
    @Test(timeout = 120_000)
    public void identifyAllPromotesConfirmedMatchesToKnownAndKeepsLooserOnesPossible() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("identify-all-session").toPath());
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        long start = files[0].getObservationTimestamp();
        var config = new AppConfig();
        config.observatoryCode = "500";
        ApplicationSettings settings = ApplicationSettings.inMemory(config);

        // 1) Without saved predictions: the fetched object on FM1's path confirms it, in this window only.
        File reportFolder = report(folder.newFolder("identify-all-report"), files);
        var report = ReportedObjects.load(reportFolder);
        var places = places(report, wcs);
        AsteroidsCometsWindow w1 = onEdt(() -> new AsteroidsCometsWindow(null, files, report, wcs, correction(wcs), settings,
                new ApplicationStorage(), VisualizationSettings.defaults(), null, null, () -> null));
        try {
            var exact = predictions(wcs, start);
            exact.magnitudeLimit = Double.NaN;
            onEdt(() -> {
                w1.applyIdentifyOutcome(new AsteroidsCometsWindow.IdentifyOutcome(exact, places, epoch(report)));
                return null;
            });
            JTable objects = onEdt(() -> tables(w1).getFirst());
            assertEquals("Known", onEdt(() -> objects.getValueAt(1, 2)));
            assertEquals("2026 AB1", onEdt(() -> objects.getValueAt(1, 3)));
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; });
            assertTrue(onEdt(() -> button(w1, "JPL details: 2026 AB1 ↗").isVisible()));
            assertEquals("https://ssd.jpl.nasa.gov/tools/sbdb_lookup.html#/?sstr=2026%20AB1",
                    onEdt(() -> button(w1, "JPL details: 2026 AB1 ↗").getToolTipText()));
            waitFor("Identify all saved later_identifications",
                    () -> eu.startales.spacepixels.mpc.LaterIdentifications.load(reportFolder).containsKey("FM1"));
            assertEquals(ReportedObjects.KNOWN, eu.startales.spacepixels.mpc.LaterIdentifications.load(reportFolder).get("FM1").status);
        } finally {
            onEdt(() -> { w1.dispose(); return null; });
        }

        // 2) The fetched object 20 px off FM1's path fails the frame-by-frame match: Possible from the 1′ list.
        File reportFolder2 = report(folder.newFolder("identify-all-possible-report"), files);
        var report2 = ReportedObjects.load(reportFolder2);
        AsteroidsCometsWindow w2 = onEdt(() -> new AsteroidsCometsWindow(null, files, report2, wcs, correction(wcs), settings,
                new ApplicationStorage(), VisualizationSettings.defaults(), null, null, () -> null));
        try {
            var shifted = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
            shifted.magnitudeLimit = Double.NaN;
            shifted.source = "JPL Horizons API 1.2";
            shifted.bodies = List.of(body(wcs, start, "2026 AB1", 80, 30, 0, 1.5));
            onEdt(() -> {
                w2.applyIdentifyOutcome(new AsteroidsCometsWindow.IdentifyOutcome(shifted, places(report2, wcs), epoch(report2)));
                return null;
            });
            JTable objects = onEdt(() -> tables(w2).getFirst());
            assertEquals("Possible", onEdt(() -> objects.getValueAt(1, 2)));
            assertEquals("2026 AB1", onEdt(() -> objects.getValueAt(1, 3)));
        } finally {
            onEdt(() -> { w2.dispose(); return null; });
        }

        // 3) With saved predictions that lack the object: it is added to them, marked, and confirms FM1.
        File reportFolder3 = report(folder.newFolder("identify-all-merged-report"), files);
        var report3 = ReportedObjects.load(reportFolder3);
        var saved = predictions(wcs, start);
        saved.source = "JPL SB-Ident API 1.1, JPL Horizons API 1.2";
        saved.bodies = new ArrayList<>(List.of(saved.bodies.getFirst()));
        var installed = new ArrayList<eu.startales.spacepixels.solarsystem.SolarSystemObjects>();
        AsteroidsCometsWindow w3 = onEdt(() -> new AsteroidsCometsWindow(null, files, report3, wcs, () -> correction(wcs), settings,
                new ApplicationStorage(), VisualizationSettings.defaults(), null, null, () -> saved, installed::add));
        try {
            var fetched = predictions(wcs, start);
            fetched.magnitudeLimit = Double.NaN;
            fetched.bodies = new ArrayList<>(List.of(fetched.bodies.get(1)));
            onEdt(() -> {
                w3.applyIdentifyOutcome(new AsteroidsCometsWindow.IdentifyOutcome(fetched, places(report3, wcs), epoch(report3)));
                return null;
            });
            assertEquals(1, installed.size());
            assertEquals(List.of("649341 (2011 DK30)", "2026 AB1"), installed.getFirst().bodies.stream().map(b -> b.name).toList());
            assertEquals("Identify all", installed.getFirst().bodies.get(1).addedBy);
            assertEquals("the saved limit stays", 25, installed.getFirst().magnitudeLimit, 0);
            assertEquals("the saved predictions are not changed", 1, saved.bodies.size());
            JTable objects = onEdt(() -> tables(w3).getFirst());
            assertEquals("Known", onEdt(() -> objects.getValueAt(0, 2)));
            assertEquals("Known", onEdt(() -> objects.getValueAt(1, 2)));
            assertEquals("2026 AB1", onEdt(() -> objects.getValueAt(1, 3)));
        } finally {
            onEdt(() -> { w3.dispose(); return null; });
        }
    }

    /**
     * F55: reopening Asteroids &amp; Comets restores Identify all and MPC ITF evidence (including retained ITF
     * observations for Test orbit with ITF) offline, preserves partial status, and flags out-of-date site or
     * plate-correction changes while gating ITF orbit-test and workflow-hint actions on current inputs.
     */
    @Test(timeout = 120_000)
    public void restoresSavedIdentifyAllAndItfResultsAndFlagsStaleInputs() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("f55-session").toPath());
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        long start = files[0].getObservationTimestamp();
        File reportFolder = report(folder.newFolder("f55-report"), files);

        PlateSolutionCorrection corrV1 = correction(wcs);
        corrV1.enabled = true;
        corrV1.fittedAtUtc = "2026-12-09T10:00:00Z";
        corrV1.setGaiaRelease(eu.startales.spacepixels.skycatalog.GaiaRelease.DR3);

        AppConfig cfgW84 = new AppConfig();
        cfgW84.observatoryCode = "W84";
        ApplicationSettings settingsW84 = ApplicationSettings.inMemory(cfgW84);

        // 1) Save complete Identify all + MPC ITF (with earlier nearby-night tracklet observations) in a live window.
        var report = ReportedObjects.load(reportFolder);
        AsteroidsCometsWindow live = onEdt(() -> {
            var w = new AsteroidsCometsWindow(null, files, report, wcs, () -> corrV1, settingsW84,
                    new ApplicationStorage(), VisualizationSettings.defaults(),
                    new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null, () -> null, null);
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            var shifted = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
            shifted.magnitudeLimit = Double.NaN;
            shifted.source = "JPL Horizons API 1.2";
            shifted.bodies = List.of(body(wcs, start, "2026 AB1", 80, 30, 0, 1.5));
            long mid = epoch(report);
            var obs1 = new eu.startales.spacepixels.mpc.MpcItfCatalog.Observation(start - 2 * 86_400_000L, 56.0, 24.0, "21.8 V");
            var obs2 = new eu.startales.spacepixels.mpc.MpcItfCatalog.Observation(start - 2 * 86_400_000L + 600_000L, 56.002, 24.001, "21.9 V");
            var trk = new eu.startales.spacepixels.mpc.MpcItfCatalog.Tracklet("W84", "F55TRK1", 2,
                    obs1.epochMillis(), obs2.epochMillis(), obs1.epochMillis() + 300_000L, 56.001, 24.0005,
                    12.0, 75.0, "21.8 V", List.of(obs1, obs2));
            var nearbyItf = new eu.startales.spacepixels.mpc.MpcItfCatalog.Match(trk, false, -2.0, 18.0, 0.4, 2.0);
            var fmFm1 = new eu.startales.spacepixels.mpc.MpcItfCatalog.FindingMatches("FM1", List.of(), List.of(nearbyItf));
            var fmT1 = new eu.startales.spacepixels.mpc.MpcItfCatalog.FindingMatches("T1", List.of(), List.of());
            var itfSearch = new eu.startales.spacepixels.mpc.MpcItfCatalog.SearchResult(
                    java.time.Instant.parse("2026-12-08T00:00:00Z"), 2500L, 3, Map.of("T1", fmT1, "FM1", fmFm1));
            onEdt(() -> {
                live.applyIdentifyOutcome(new AsteroidsCometsWindow.IdentifyOutcome(shifted, places(report, wcs), mid));
                live.applyItfResult(itfSearch);
                return null;
            });
            waitFor("both structured Identify all and ITF results saved", () -> {
                var saved = eu.startales.spacepixels.mpc.IdentificationChecks.load(reportFolder);
                return saved.identifyResult() != null && saved.itfResult() != null;
            });
        } finally {
            onEdt(() -> { live.dispose(); return null; });
        }

        // 2) Reopen offline with identical site and plate correction: results restore cleanly and Test orbit with ITF works.
        AsteroidsCometsWindow reopened = onEdt(() -> {
            AsteroidsCometsWindow w;
            try {
                w = new AsteroidsCometsWindow(null, files, ReportedObjects.load(reportFolder), wcs, () -> corrV1, settingsW84,
                        new ApplicationStorage(), VisualizationSettings.defaults(),
                        new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null, () -> null, null);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            assertTrue("reopen shows saved results banner", onEdt(() -> labels(reopened).stream()
                    .anyMatch(l -> l.getText().contains("Saved results:") && l.getText().contains("2026-12-08"))));
            assertTrue("details icon visible for restored results", onEdt(() -> all(reopened.getContentPane(), AbstractButton.class, new ArrayList<>())
                    .stream().anyMatch(b -> "ⓘ".equals(b.getText())
                            && "Details of the last comparison".equals(b.getAccessibleContext().getAccessibleName())
                            && b.isVisible())));
            JTable objects = onEdt(() -> tables(reopened).getFirst());
            JTable idTable = onEdt(() -> tables(reopened).get(2));
            JTable matchTable = onEdt(() -> tables(reopened).get(3));
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; }); // FM1
            waitFor("FM1 sub-stacks measured for ITF trial orbit check", () -> onEdt(() -> tableContains(idTable, "#1 ·")));
            assertTrue("saved Identify all row restored", onEdt(() -> tableContains(idTable, "saved")));
            assertTrue("restored Identify all match visible", onEdt(() -> tableContains(matchTable, "2026 AB1")));
            assertTrue("restored ITF tracklet visible", onEdt(() -> tableContains(matchTable, "W84 F55TRK1")));
            assertTrue("matches header labels saved result", onEdt(() -> labels(reopened).stream()
                    .anyMatch(l -> l.getText().contains("Nearby & MPC ITF matches (saved result)"))));
            assertTrue("Test orbit with ITF enabled from restored observations", onEdt(() -> button(reopened, "Test orbit with ITF…").isEnabled()));
            assertTrue("workflow hint uses current restored earlier ITF tracklet", onEdt(() -> labels(reopened).stream()
                    .anyMatch(l -> l.getText().contains("earlier MPC ITF tracklet exists"))));
            assertTrue(onEdt(reopened::identifyStalenessReasons).isEmpty());
            assertTrue(onEdt(reopened::itfStalenessReasons).isEmpty());
        } finally {
            onEdt(() -> { reopened.dispose(); return null; });
        }

        // 3) Reopen with a changed observing site: Identify all becomes out of date while ITF stays valid.
        AppConfig cfgF51 = new AppConfig();
        cfgF51.observatoryCode = "F51";
        ApplicationSettings settingsF51 = ApplicationSettings.inMemory(cfgF51);
        AsteroidsCometsWindow changedSite = onEdt(() -> {
            AsteroidsCometsWindow w;
            try {
                w = new AsteroidsCometsWindow(null, files, ReportedObjects.load(reportFolder), wcs, () -> corrV1, settingsF51,
                        new ApplicationStorage(), VisualizationSettings.defaults(),
                        new ObservingSite(20.7, -156.3, 3055, ObservingSite.FROM_CONFIGURATION), null, () -> null, null);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            List<String> idStale = onEdt(changedSite::identifyStalenessReasons);
            assertFalse("changed site invalidates Identify all", idStale.isEmpty());
            assertTrue(idStale.getFirst(), idStale.getFirst().contains("observing site changed"));
            assertTrue("changed site does not invalidate ITF", onEdt(changedSite::itfStalenessReasons).isEmpty());
        } finally {
            onEdt(() -> { changedSite.dispose(); return null; });
        }

        // 4) Reopen with a refitted DR4 plate correction: both checks become out of date, historical rows stay visible,
        //    and Test orbit with ITF and workflow hint are gated until refreshed.
        PlateSolutionCorrection corrV2 = correction(wcs);
        corrV2.enabled = true;
        corrV2.fittedAtUtc = "2026-12-09T12:30:00Z";
        corrV2.setGaiaRelease(eu.startales.spacepixels.skycatalog.GaiaRelease.DR4);
        AsteroidsCometsWindow changedCorr = onEdt(() -> {
            AsteroidsCometsWindow w;
            try {
                w = new AsteroidsCometsWindow(null, files, ReportedObjects.load(reportFolder), wcs, () -> corrV2, settingsW84,
                        new ApplicationStorage(), VisualizationSettings.defaults(),
                        new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null, () -> null, null);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            assertFalse("changed correction invalidates Identify all", onEdt(changedCorr::identifyStalenessReasons).isEmpty());
            assertFalse("changed correction invalidates ITF", onEdt(changedCorr::itfStalenessReasons).isEmpty());
            JTable objects = onEdt(() -> tables(changedCorr).getFirst());
            JTable idTable = onEdt(() -> tables(changedCorr).get(2));
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; }); // FM1
            waitFor("FM1 sub-stacks ready on stale reopen", () -> onEdt(() -> tableContains(idTable, "#1 ·")));
            JTable matchTable = onEdt(() -> tables(changedCorr).get(3));
            assertTrue("historical ITF row remains visible", onEdt(() -> tableContains(matchTable, "W84 F55TRK1")));
            assertTrue("matches header flags out-of-date saved results", onEdt(() -> labels(changedCorr).stream()
                    .anyMatch(l -> l.getText().contains("out of date"))));
            assertFalse("Test orbit with ITF disabled when stale", onEdt(() -> button(changedCorr, "Test orbit with ITF…").isEnabled()));
            assertFalse("stale ITF must not feed Next step hint", onEdt(() -> labels(changedCorr).stream()
                    .anyMatch(l -> l.getText().contains("earlier MPC ITF tracklet exists"))));
        } finally {
            onEdt(() -> { changedCorr.dispose(); return null; });
        }

        // 5) Partial Identify all stays labelled partial after reopen, and a mid-fetch plate-correction change is detected.
        File partialFolder = report(folder.newFolder("f55-partial-report"), files);
        var partialReport = ReportedObjects.load(partialFolder);
        var liveCorrRef = new java.util.concurrent.atomic.AtomicReference<>(corrV1);
        AsteroidsCometsWindow partialWin = onEdt(() -> new AsteroidsCometsWindow(null, files, partialReport, wcs,
                liveCorrRef::get, settingsW84, new ApplicationStorage(), VisualizationSettings.defaults(),
                new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null, () -> null, null));
        try {
            var startSolution = AsteroidsCometsWindow.sessionSolution(wcs, corrV1, files);
            long mid = epoch(partialReport);
            var startInputs = eu.startales.spacepixels.mpc.IdentificationChecks.CheckInputs.forIdentify(
                    partialReport, wcs, corrV1, files,
                    eu.startales.spacepixels.solarsystem.SolarSystemQuery.observer(files, cfgW84), mid);
            // Switch the session's live plate correction mid-fetch before applying the outcome.
            liveCorrRef.set(corrV2);
            var partialFetched = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
            partialFetched.magnitudeLimit = Double.NaN;
            partialFetched.source = "JPL Horizons API 1.2";
            partialFetched.problems = List.of("IMCCE SkyBoT did not answer.");
            partialFetched.bodies = List.of();
            onEdt(() -> {
                partialWin.applyIdentifyOutcome(new AsteroidsCometsWindow.IdentifyOutcome(
                        partialFetched, Map.of("FM1", places(partialReport, startSolution).get("FM1")), mid, startSolution, startInputs));
                return null;
            });
            assertFalse("mid-fetch correction change flagged immediately", onEdt(partialWin::identifyStalenessReasons).isEmpty());
            waitFor("partial Identify all saved", () -> eu.startales.spacepixels.mpc.IdentificationChecks.load(partialFolder).identifyResult() != null);
        } finally {
            onEdt(() -> { partialWin.dispose(); return null; });
        }

        AsteroidsCometsWindow partialReopened = onEdt(() -> {
            AsteroidsCometsWindow w;
            try {
                w = new AsteroidsCometsWindow(null, files, ReportedObjects.load(partialFolder), wcs, () -> corrV1, settingsW84,
                        new ApplicationStorage(), VisualizationSettings.defaults(),
                        new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null, () -> null, null);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            JTable objects = onEdt(() -> tables(partialReopened).getFirst());
            JTable idTable = onEdt(() -> tables(partialReopened).get(2));
            // T1 was not in checkedObjects; FM1 was checked partially.
            assertTrue("T1 distinguishes unchecked from no match", onEdt(() -> tableContains(idTable, "Not covered by the last Identify all")));
            onEdt(() -> { objects.setRowSelectionInterval(1, 1); return null; });
            assertTrue("FM1 preserves partial warning on reopen", onEdt(() -> tableContains(idTable, "partial: IMCCE SkyBoT did not answer.")));
        } finally {
            onEdt(() -> { partialReopened.dispose(); return null; });
        }
    }

    /** The middle of the report's span, where Identify all takes the findings' places. */
    private static long epoch(ReportedObjects.Report report) {
        long first = report.frames().stream().mapToLong(ReportedObjects.Frame::timestampMillis).min().orElseThrow();
        long last = report.frames().stream().mapToLong(f -> f.timestampMillis() + Math.max(0, f.exposureMillis())).max().orElseThrow();
        return first + (last - first) / 2;
    }

    /** Each finding's place on the sky at {@link #epoch}, as Identify all takes it. */
    private static Map<String, eu.startales.spacepixels.mpc.NearbyKnown.Place> places(ReportedObjects.Report report,
                                                                                       WcsCoordinateTransformer wcs) {
        var places = new java.util.LinkedHashMap<String, eu.startales.spacepixels.mpc.NearbyKnown.Place>();
        for (var object : report.objects()) {
            var place = eu.startales.spacepixels.mpc.NearbyKnown.place(eu.startales.spacepixels.mpc.LightCurve.samples(report, object),
                    object.motion(), epoch(report), wcs);
            if (place != null) places.put(object.id(), place);
        }
        return places;
    }

    /**
     * The window matches with the plate correction, as the report and the viewers do: when the header solution is 10
     * pixels off the stars and the correction fixes it, predictions computed on the corrected solution confirm FM1.
     * With the correction switched off, the same predictions lie 10 pixels away and do not.
     */
    @Test(timeout = 120_000)
    public void identificationUsesThePlateCorrection() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("corrected-session").toPath());
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        long start = files[0].getObservationTimestamp();
        PlateSolutionCorrection correction = correction(wcs);
        correction.global.ax = new double[]{8};
        correction.global.ay = new double[]{-6};
        correction.enabled = true;
        WcsCoordinateTransformer corrected = AsteroidsCometsWindow.sessionSolution(wcs, correction, files);
        var shift = wcs.skyToPixel(corrected.pixelToSky(60, 30).getRaDegrees(), corrected.pixelToSky(60, 30).getDecDegrees());
        assertEquals("the correction moves positions by 10 px", 10, Math.hypot(shift[0] - 60, shift[1] - 30), 1e-6);
        correction.enabled = false;
        assertTrue("switched off: the header solution", AsteroidsCometsWindow.sessionSolution(wcs, correction, files) == wcs);

        var config = new AppConfig();
        config.observatoryCode = "500";
        ApplicationSettings settings = ApplicationSettings.inMemory(config);
        for (boolean enabled : new boolean[]{true, false}) {
            correction.enabled = enabled;
            File reportFolder = report(folder.newFolder("corrected-report-" + enabled), files);
            var report = ReportedObjects.load(reportFolder);
            var predictions = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
            predictions.magnitudeLimit = Double.NaN;
            predictions.bodies = List.of(body(corrected, start, "2026 AB1", 60, 30, 0, 1.5));
            predictions.source = "JPL Horizons API 1.2";
            AsteroidsCometsWindow window = onEdt(() -> new AsteroidsCometsWindow(null, files, report, wcs, correction, settings,
                    new ApplicationStorage(), VisualizationSettings.defaults(), null, null, () -> null));
            try {
                onEdt(() -> {
                    window.applyIdentifyOutcome(new AsteroidsCometsWindow.IdentifyOutcome(predictions, Map.of(), start));
                    return null;
                });
                JTable objects = onEdt(() -> tables(window).getFirst());
                String status = onEdt(() -> String.valueOf(objects.getValueAt(1, 2)));
                if (enabled) assertEquals("Known", status);
                else assertTrue("not confirmed 10 px away: " + status, !"Known".equals(status));
            } finally {
                onEdt(() -> { window.dispose(); return null; });
            }
        }
    }

    /** Trailed faint movers appear as their own kind with trail/exposure details and line-filtered stack review. */
    @Test(timeout = 120_000)
    public void displaysTrailedFaintMoverAsDistinctKindWithTrailMetadata() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("trailed-session").toPath());
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        File reportFolder = folder.newFolder("trailed-report");
        StringBuilder inputFrames = new StringBuilder();
        StringBuilder fitted = new StringBuilder();
        long t0 = files[0].getObservationTimestamp();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) { inputFrames.append(','); fitted.append(','); }
            long t = files[i].getObservationTimestamp();
            double m = (t - t0) / 60_000.0;
            inputFrames.append(String.format(java.util.Locale.US,
                    "{\"fileName\":\"%s\",\"width\":96,\"height\":96,\"timestampMillis\":%d,\"exposureMillis\":120000}",
                    files[i].getFileName(), t));
            fitted.append(String.format(java.util.Locale.US,
                    "{\"frameNumber\":%d,\"x\":%.2f,\"y\":%.2f,\"midpointMillis\":%d}", i + 1, 20.0 + 4.0 * m, 48.0, t + 60_000));
        }
        String json = "{\"inputFrames\":[" + inputFrames + "],\"findings\":[],\"faintMovers\":[{\"id\":\"FM1\",\"trailed\":true,"
                + "\"x\":20.0,\"y\":48.0,\"referenceTimeMillis\":" + (t0 + 60_000) + ",\"vxPixelsPerMinute\":4.0,\"vyPixelsPerMinute\":0.0,"
                + "\"fittedPositions\":[" + fitted + "]}],\"faintMoverSearch\":{\"fwhmPixels\":2.5,\"exposureMinutes\":2.0,\"trailScoring\":true},"
                + "\"knownSolarSystem\":{\"bodies\":[],\"identifications\":[{\"id\":\"FM1\",\"kind\":\"trailed faint mover\","
                + "\"status\":\"no-known-match\",\"names\":[],\"note\":\"No match.\",\"speedArcsecPerHour\":240.0,\"positionAngleDegrees\":90.0}]}}";
        Files.writeString(new File(reportFolder, "report-data.json").toPath(), json, StandardCharsets.UTF_8);
        var report = ReportedObjects.load(reportFolder);
        var settings = ApplicationSettings.inMemory(new AppConfig());
        var window = onEdt(() -> {
            var w = new AsteroidsCometsWindow(null, files, report, wcs, correction(wcs), settings, new ApplicationStorage(),
                    VisualizationSettings.defaults(), new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null,
                    () -> predictions(wcs, t0));
            w.setFocusableWindowState(false);
            w.setSize(1200, 800);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            JTable objects = onEdt(() -> tables(window).getFirst());
            assertEquals("Trailed faint mover", onEdt(() -> objects.getValueAt(0, 5)));
            JTable idTable = onEdt(() -> tables(window).get(2));
            assertTrue("Shows trailed faint mover object label", onEdt(() -> tableContains(idTable, "FM1 · Trailed faint mover")));
            assertTrue("Shows trail length per exposure", onEdt(() -> tableContains(idTable, "8.0 px (3.2 FWHM)")));
        } finally {
            onEdt(() -> { window.dispose(); return null; });
        }
    }

    /** Workflow guidance adapts cleanly to NEO probability, main-belt 1-night, earlier ITF, linked nights and submitted state. */
    @Test
    public void workflowHintAdaptsToNeoMainBeltItfAndLinkedNights() {
        var unmatched = new ReportedObjects.ReportedObject("T1", ReportedObjects.TRACK, ReportedObjects.NO_KNOWN_MATCH,
                List.of(), "No match.", List.of(), 30.0, 250.0, null);
        var neoOrbit = new eu.startales.spacepixels.mpc.FindOrb.Orbit("2026-03-10T00:00:00Z", 2461109.5, 1.1, null,
                0.5, null, 20.0, null, 100.0, null, 50.0, null, 10.0, null, 0.55, null, null, 0.3, 6, 85.0, 0.05,
                null, List.of(), null);
        assertTrue(AsteroidsCometsWindow.workflowHintText(unmatched, null, null, neoOrbit, 0, null).contains("possible NEO"));
        assertTrue(AsteroidsCometsWindow.workflowHintText(unmatched, null, null, null, 0, null).contains("likely main-belt"));
        assertTrue(AsteroidsCometsWindow.workflowHintText(unmatched, null, null, null, 1, null).contains("2 linked nights ready"));

        var earlierItf = new eu.startales.spacepixels.mpc.MpcItfCatalog.FindingMatches("T1", List.of(), List.of(
                new eu.startales.spacepixels.mpc.MpcItfCatalog.Match(
                        new eu.startales.spacepixels.mpc.MpcItfCatalog.Tracklet("F51", "X1", 3, 0, 1000, 500, 10, 10, 20.0, 250.0, "19 V"),
                        false, -3.0, 45.0, 1.0, 2.0)));
        assertTrue(AsteroidsCometsWindow.workflowHintText(unmatched, null, null, null, 0, earlierItf).contains("Test orbit with ITF"));

        var submitted = new eu.startales.spacepixels.mpc.MpcRecords.Entry();
        submitted.id = "T1";
        submitted.submittedUtc = "2026-11-29";
        submitted.trkSub = "S112900";
        assertTrue(AsteroidsCometsWindow.workflowHintText(unmatched, submitted, null, null, 0, null).contains("watch MPC/NEOCP"));
    }

    /**
     * Five solved 96 x 96 frames, two minutes apart, of sky 1000 with noise 10 and an object of FWHM 3 moving along
     * T1's path at (30 + 4k, 40).
     */
    private static Path session(Path folder) throws Exception {
        return session(folder, -1);
    }

    /**
     * The synthetic session; frame {@code cloudy} (0-based, or -1 for none) is taken through cloud that keeps 40 % of
     * the starlight (1 mag lost) and has three times the sky.
     */
    private static Path session(Path folder, int cloudy) throws Exception {
        java.util.Random random = new java.util.Random(3);
        double sigma = 3 / 2.3548;
        for (int k = 0; k < 5; k++) {
            short[][] pixels = new short[96][96];
            double ox = 30 + 4 * k, oy = 40;
            double fx = 60, fy = 30 + 3 * k;
            double sky = k == cloudy ? 3000 : 1000, light = k == cloudy ? Math.pow(10, -0.4) : 1;
            for (int y = 0; y < 96; y++) for (int x = 0; x < 96; x++) {
                double value = sky + 10 * random.nextGaussian()
                        + light * 2000 * Math.exp(-((x - ox) * (x - ox) + (y - oy) * (y - oy)) / (2 * sigma * sigma))
                        + light * 400 * Math.exp(-((x - fx) * (x - fx) + (y - fy) * (y - fy)) / (2 * sigma * sigma));
                pixels[y][x] = io.github.ppissias.jtransient.core.PixelEncoding.fromShiftedPositiveInt((int) Math.round(value));
            }
            try (Fits fits = new Fits()) {
                var hdu = Fits.makeHDU(pixels);
                var header = hdu.getHeader();
                header.addValue("BZERO", 32768.0, null);
                header.addValue("BSCALE", 1.0, null);
                header.addValue("DATE-OBS", String.format(java.util.Locale.US, "2026-04-08T00:%02d:00", 2 * k), null);
                header.addValue("EXPTIME", 30.0, null);
                header.addValue("CTYPE1", "RA---TAN", null);
                header.addValue("CTYPE2", "DEC--TAN", null);
                header.addValue("CRPIX1", 48.5, null);
                header.addValue("CRPIX2", 48.5, null);
                header.addValue("CRVAL1", 56.0, null);
                header.addValue("CRVAL2", 24.0, null);
                header.addValue("CD1_1", -0.0003, null);
                header.addValue("CD1_2", 0.0, null);
                header.addValue("CD2_1", 0.0, null);
                header.addValue("CD2_2", 0.0003, null);
                fits.addHDU(hdu);
                fits.write(folder.resolve(String.format(java.util.Locale.US, "frame_%02d.fit", k + 1)).toFile());
            }
        }
        return folder;
    }

    /** The synthetic frames as the session holds them. */
    private static FitsFileInformation[] files(Path session) throws Exception {
        File[] fits = session.toFile().listFiles((d, n) -> n.endsWith(".fit"));
        java.util.Arrays.sort(fits);
        var files = new FitsFileInformation[fits.length];
        for (int i = 0; i < fits.length; i++) {
            Map<String, String> header = new HashMap<>();
            try (Fits f = new Fits(fits[i])) {
                var cursor = f.getHDU(0).getHeader().iterator();
                while (cursor.hasNext()) {
                    HeaderCard card = cursor.next();
                    if (card.getKey() != null && card.getValue() != null) header.put(card.getKey(), card.getValue());
                }
            }
            files[i] = new FitsFileInformation(fits[i].getPath(), fits[i].getName(), true, 96, 96, header);
        }
        return files;
    }

    /** A report with a trailed faint mover (FT1) opens in Asteroids & Comets with kind, trail length and review assets. */
    @Test(timeout = 120_000)
    public void displaysTrailedFaintMoverFtDetailsAndReviewAssets() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("ft_session").toPath());
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        File reportFolder = folder.newFolder("ft_report");
        var frames = new StringBuilder();
        var ft1 = new StringBuilder();
        for (int k = 0; k < files.length; k++) {
            String sep = k == 0 ? "" : ",";
            frames.append(sep).append(String.format(java.util.Locale.US,
                    "{\"fileName\":\"%s\",\"width\":96,\"height\":96,\"timestampMillis\":%d,\"exposureMillis\":30000}",
                    files[k].getFileName(), files[k].getObservationTimestamp()));
            ft1.append(sep).append(String.format(java.util.Locale.US, "{\"frameNumber\":%d,\"x\":%.1f,\"y\":50.0}", k + 1, 20.0 + 5 * k));
        }
        String json = "{\"inputFrames\":[" + frames + "],\"findings\":[],"
                + "\"trailedFaintMovers\":[{\"id\":\"FT1\",\"x\":20,\"y\":50,\"referenceTimeMillis\":" + files[0].getObservationTimestamp()
                + ",\"vxPixelsPerMinute\":10.0,\"vyPixelsPerMinute\":0,\"cutout\":\"trailed_faint_movers/ft1_stack.png\","
                + "\"fittedPositions\":[" + ft1 + "]}],"
                + "\"trailedFaintMoverSearch\":{\"fwhmPixels\":2.5,\"exposureMinutes\":0.5},"
                + "\"knownSolarSystem\":{\"bodies\":[],\"identifications\":["
                + "{\"id\":\"FT1\",\"status\":\"no-known-match\",\"names\":[],\"note\":\"No known object agrees.\"}]}}";
        Files.writeString(new File(reportFolder, "report-data.json").toPath(), json, StandardCharsets.UTF_8);
        File ftDir = new File(reportFolder, "trailed_faint_movers");
        assertTrue(ftDir.mkdirs());
        var stack = new java.awt.image.BufferedImage(15, 15, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        stack.getRaster().setSample(7, 7, 0, 230);
        javax.imageio.ImageIO.write(stack, "png", new File(ftDir, "ft1_stack.png"));

        var report = ReportedObjects.load(reportFolder);
        assertEquals(1, report.objects().size());
        assertEquals("FT1", report.objects().getFirst().id());
        assertTrue(report.objects().getFirst().trailed());
        assertEquals(Double.valueOf(2.5), report.faintMoverFwhm());
        assertEquals(Double.valueOf(0.5), report.faintMoverExposureMinutes());

        var settings = ApplicationSettings.inMemory(new AppConfig());
        var window = onEdt(() -> {
            var w = new AsteroidsCometsWindow(null, files, report, wcs, correction(wcs), settings, new ApplicationStorage(),
                    VisualizationSettings.defaults(), new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null,
                    () -> predictions(wcs, files[0].getObservationTimestamp()));
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            JTable objects = onEdt(() -> tables(window).getFirst());
            assertEquals(1, (int) onEdt(objects::getRowCount));
            assertEquals("FT1", onEdt(() -> objects.getValueAt(0, 1)));
            assertEquals("Trailed faint mover", onEdt(() -> objects.getValueAt(0, 5)));
            JTable idTable = onEdt(() -> tables(window).get(2));
            assertTrue("Identification table shows FT1 kind", onEdt(() -> tableContains(idTable, "FT1 · Trailed faint mover")));
            assertTrue("Identification table shows trail per exposure", onEdt(() -> tableContains(idTable, "5.0 px (2.0 FWHM)")));
        } finally {
            onEdt(() -> { window.dispose(); return null; });
        }
    }

    /**
     * Even out frames is off by default. Ticked, a frame through cloud with brighter sky shows the same sky and the same
     * object brightness as a clear frame, and its label says it was brightened; in the linear view the grey levels are
     * the data's.
     */
    @Test(timeout = 120_000)
    public void evenOutFramesMatchesACloudyFrameToTheClearOnes() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Path session = session(folder.newFolder("cloudy_session").toPath(), 2);
        FitsFileInformation[] files = files(session);
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(files[0].getFitsHeader());
        File reportFolder = report(folder.newFolder("cloudy_report"), files);
        Path data = new File(reportFolder, "report-data.json").toPath();
        Files.writeString(data, "{\"transparencyCheck\":{\"available\":true,\"frames\":[{\"frame\":1,\"lossMagnitudes\":0.0},"
                + "{\"frame\":3,\"lossMagnitudes\":1.0}]}," + Files.readString(data).substring(1), StandardCharsets.UTF_8);
        var report = ReportedObjects.load(reportFolder);
        var window = onEdt(() -> {
            var w = new AsteroidsCometsWindow(null, files, report, wcs, correction(wcs), ApplicationSettings.inMemory(new AppConfig()),
                    new ApplicationStorage(), VisualizationSettings.defaults(),
                    new ObservingSite(-30, -70, 2000, ObservingSite.FROM_CONFIGURATION), null,
                    () -> predictions(wcs, files[0].getObservationTimestamp()));
            w.setFocusableWindowState(false);
            w.setSize(1500, 950);
            w.setLocation(-4000, -4000);
            w.setVisible(true);
            return w;
        });
        try {
            waitFor("T1 frames loaded", () -> onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("T1 · frame 1"))));
            AbstractButton even = onEdt(() -> button(window, "Even out frames"));
            assertFalse("off by default", onEdt(even::isSelected));
            onEdt(() -> { button(window, "Stretch").doClick(); return null; });

            int[] clear = greys(window, 0), cloudy = greys(window, 2);
            assertTrue("as recorded, the cloudy frame's sky is brighter: " + clear[0] + " / " + cloudy[0], cloudy[0] > clear[0] + 4);
            assertTrue("as recorded, its object is fainter above the sky", cloudy[1] - cloudy[0] < clear[1] - clear[0] - 2);
            assertFalse(onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("brightened"))));

            onEdt(() -> { even.doClick(); return null; });
            clear = greys(window, 0);
            cloudy = greys(window, 2);
            assertEquals("evened out, the skies match", clear[0], cloudy[0], 1);
            assertEquals("and the object's brightness above the sky", clear[1] - clear[0], cloudy[1] - cloudy[0], 1);
            assertTrue(onEdt(() -> labels(window).stream().anyMatch(l -> l.getText().contains("T1 · frame 3")
                    && l.getText().contains("cloud, brightened ×2.5"))));
        } finally {
            onEdt(() -> { window.dispose(); return null; });
        }
    }

    /** The grey of the sky (crop pixel 8, 8) and of the object (crop pixel 32, 32) in picture {@code index} as drawn. */
    private static int[] greys(JFrame window, int index) throws Exception {
        return onEdt(() -> {
            try {
                var sliderField = AsteroidsCometsWindow.class.getDeclaredField("frameSlider");
                sliderField.setAccessible(true);
                ((JSlider) sliderField.get(window)).setValue(index);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            JComponent picture = all(window.getContentPane(), JComponent.class, new ArrayList<>()).stream()
                    .filter(c -> c.getClass().getName().endsWith("$Picture")).findFirst().orElseThrow();
            var image = new java.awt.image.BufferedImage(picture.getWidth(), picture.getHeight(),
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            var g = image.createGraphics();
            picture.paint(g);
            g.dispose();
            int crop = AsteroidsCometsWindow.CROP;
            double scale = Math.min(picture.getWidth() / (double) crop, picture.getHeight() / (double) crop);
            int w = (int) Math.round(crop * scale), h = (int) Math.round(crop * scale);
            int left = (picture.getWidth() - w) / 2, top = (picture.getHeight() - h) / 2;
            java.util.function.BiFunction<Double, Double, Integer> grey = (x, y) ->
                    (image.getRGB(left + (int) ((x + 0.5) * scale), top + (int) ((y + 0.5) * scale)) >> 8) & 0xff;
            return new int[]{grey.apply(8.0, 8.0), grey.apply(32.0, 32.0)};
        });
    }

    /** A report with a known track (T1) and a faint mover marked Check (FM1), on these frames. */
    private static File report(File folder, FitsFileInformation[] files) throws Exception {
        var frames = new StringBuilder();
        var t1 = new StringBuilder();
        var fm1 = new StringBuilder();
        for (int k = 0; k < files.length; k++) {
            String separator = k == 0 ? "" : ",";
            frames.append(separator).append(String.format(java.util.Locale.US,
                    "{\"fileName\":\"%s\",\"width\":96,\"height\":96,\"timestampMillis\":%d,\"exposureMillis\":30000}",
                    files[k].getFileName(), files[k].getObservationTimestamp()));
            t1.append(separator).append(String.format(java.util.Locale.US,
                    "{\"frameNumber\":%d,\"x\":%.1f,\"y\":40.0,\"fwhm\":3.0,\"snr\":40.0}", k + 1, 30.0 + 4 * k));
            fm1.append(separator).append(String.format(java.util.Locale.US,
                    "{\"frameNumber\":%d,\"x\":60.0,\"y\":%.1f}", k + 1, 30.0 + 3 * k));
        }
        String json = "{\"inputFrames\":[" + frames + "],"
                + "\"findings\":[{\"id\":\"T1\",\"positions\":[" + t1 + "]}],"
                + "\"faintMovers\":[{\"id\":\"FM1\",\"score\":12.4,\"x\":60,\"y\":30,\"referenceTimeMillis\":" + files[0].getObservationTimestamp()
                + ",\"vxPixelsPerMinute\":0,\"vyPixelsPerMinute\":1.5,\"cutout\":\"faint_movers/fm1_stack.png\","
                + "\"review\":{\"data\":\"faint_movers/fm1_view.js\"},\"fittedPositions\":[" + fm1 + "]}],"
                + "\"faintMoverSearch\":{\"fwhmPixels\":2.5},"
                + "\"knownSolarSystem\":{\"bodies\":[{\"name\":\"649341 (2011 DK30)\",\"comet\":false,\"minimumMagnitude\":18.4,"
                + "\"maximumMagnitude\":18.4,\"informationUrl\":\"https://ssd.jpl.nasa.gov/tools/sbdb_lookup.html#/?sstr=649341\"}],"
                + "\"identifications\":["
                + "{\"id\":\"T1\",\"status\":\"known\",\"names\":[\"649341 (2011 DK30)\"],\"note\":\"Position and motion agree.\"},"
                + "{\"id\":\"FM1\",\"status\":\"check\",\"names\":[],\"note\":\"No known object agrees.\",\"unusualMotion\":\"faster than a main-belt asteroid: possibly near Earth\"}]}}";
        Files.writeString(new File(folder, "report-data.json").toPath(), json, StandardCharsets.UTF_8);
        File fmDir = new File(folder, "faint_movers");
        assertTrue(fmDir.mkdirs());
        var stack = new java.awt.image.BufferedImage(15, 15, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        stack.getRaster().setSample(7, 7, 0, 230);
        javax.imageio.ImageIO.write(stack, "png", new File(fmDir, "fm1_stack.png"));
        int rw = 15, rh = 15;
        var buf = java.nio.ByteBuffer.allocate(rw * rh * files.length * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var fmFrames = new StringBuilder();
        for (int k = 0; k < files.length; k++) {
            if (k > 0) fmFrames.append(",");
            fmFrames.append(String.format(java.util.Locale.US, "{\"number\":%d,\"x\":7.0,\"y\":7.0,\"unmasked\":true}", k + 1));
            for (int i = 0; i < rw * rh; i++) buf.putFloat(i == 7 * rw + 7 ? 2.5f : 0f);
        }
        String viewJs = "globalThis.SpacePixelsFaintMovers.accept(\"FM1\",{\"version\":1,\"width\":" + rw + ",\"height\":" + rh
                + ",\"followsPath\":false,\"frames\":[" + fmFrames + "],\"residual\":\""
                + java.util.Base64.getEncoder().encodeToString(buf.array()) + "\"});";
        Files.writeString(new File(fmDir, "fm1_view.js").toPath(), viewJs, StandardCharsets.UTF_8);
        return folder;
    }

    /**
     * Saved predictions with T1's object (2 pixels per minute along y = 40 from x = 30) and one on FM1's path (1.5
     * pixels per minute down from (60, 30)), from {@code start}.
     */
    private static eu.startales.spacepixels.solarsystem.SolarSystemObjects predictions(WcsCoordinateTransformer wcs, long start) {
        var objects = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
        objects.magnitudeLimit = 25;
        objects.startMillis = start - 300_000;
        objects.endMillis = start + 900_000;
        objects.bodies = new ArrayList<>(List.of(body(wcs, start, "649341 (2011 DK30)", 30, 40, 2, 0), body(wcs, start, "2026 AB1", 60, 30, 0, 1.5)));
        objects.fetchedAtUtc = "2026-11-15T00:00:00Z";
        objects.source = "JPL Horizons API 1.2";
        return objects;
    }

    /** A predicted object at (x, y) at {@code start}, moving (vx, vy) pixels per minute, sampled every minute for an hour on each side. */
    private static eu.startales.spacepixels.solarsystem.SolarSystemObjects.Body body(WcsCoordinateTransformer wcs, long start, String name,
                                                                                    double x, double y, double vx, double vy) {
        var body = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Body();
        body.name = name;
        for (int minute = -60; minute <= 60; minute++) {
            var sky = wcs.pixelToSky(x + vx * minute, y + vy * minute);
            var sample = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Sample();
            sample.timeMillis = start + minute * 60_000L;
            sample.ra = sky.getRaDegrees();
            sample.dec = sky.getDecDegrees();
            body.samples.add(sample);
        }
        return body;
    }

    /** A checked plate correction for this solution, so positions are reduced. */
    private static PlateSolutionCorrection correction(WcsCoordinateTransformer wcs) {
        var global = new PlateSolutionCorrection.Polynomial();
        global.order = 0;
        global.cx = 48;
        global.cy = 48;
        global.scale = 48;
        global.ax = new double[]{0};
        global.ay = new double[]{0};
        var correction = new PlateSolutionCorrection();
        correction.solutionKey = wcs.solutionKey();
        correction.width = 96;
        correction.height = 96;
        correction.global = global;
        correction.beforeMedianPx = 0.3;
        correction.afterMedianPx = 0.2;
        return correction;
    }

    private static <T> T onEdt(Supplier<T> action) throws Exception {
        var result = new ArrayList<T>(1);
        SwingUtilities.invokeAndWait(() -> result.add(action.get()));
        return result.getFirst();
    }

    private static void waitFor(String what, CheckedCondition condition) throws Exception {
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (condition.met()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private interface CheckedCondition { boolean met() throws Exception; }

    private static <C extends Component> List<C> all(Container root, Class<C> type, List<C> found) {
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) found.add(type.cast(c));
            if (c instanceof Container k) all(k, type, found);
        }
        return found;
    }

    private static List<JTable> tables(JFrame window) { return all(window.getContentPane(), JTable.class, new ArrayList<>()); }

    private static boolean tableContains(JTable table, String needle) {
        for (int r = 0; r < table.getRowCount(); r++) {
            for (int c = 0; c < table.getColumnCount(); c++) {
                Object val = table.getValueAt(r, c);
                if (val != null && val.toString().contains(needle)) return true;
            }
        }
        return false;
    }

    private static List<JTextArea> areas(JFrame window) { return all(window.getContentPane(), JTextArea.class, new ArrayList<>()); }

    private static AbstractButton button(JFrame window, String text) {
        return all(window.getContentPane(), AbstractButton.class, new ArrayList<>()).stream().filter(b -> text.equals(b.getText()))
                .findFirst().orElseThrow(() -> new AssertionError("no button " + text));
    }

    private static JTextField fieldWithText(JFrame window, String text) {
        return all(window.getContentPane(), JTextField.class, new ArrayList<>()).stream().filter(f -> text.equals(f.getText()))
                .findFirst().orElseThrow();
    }

    private static JTextField emailField(JFrame window) {
        return all(window.getContentPane(), JTextField.class, new ArrayList<>()).stream()
                .filter(f -> f.getToolTipText() != null && f.getToolTipText().startsWith("Where the MPC sends its replies")).findFirst().orElseThrow();
    }

    private static List<JLabel> labels(JFrame window) {
        var found = all(window.getContentPane(), JLabel.class, new ArrayList<>());
        found.removeIf(l -> l.getText() == null);
        return found;
    }

    private static JLabel labelContaining(JFrame window, String text) {
        return all(window.getContentPane(), JLabel.class, new ArrayList<>()).stream().filter(l -> l.getText() != null && l.getText().contains(text))
                .findFirst().orElseThrow(() -> new AssertionError("no label with " + text));
    }

    private static JComboBox<?> combo(JFrame window, Object item) {
        for (JComboBox<?> box : all(window.getContentPane(), JComboBox.class, new ArrayList<>())) {
            for (int i = 0; i < box.getItemCount(); i++) if (item.equals(box.getItemAt(i))) return box;
        }
        throw new AssertionError("no combo with " + item);
    }

    /** The header above the animation names the finding; faint movers show their score and any weak-signal note. */
    @Test public void findingHeaderNamesTheFindingAndAFaintMoversScore() {
        var position = List.of(new ReportedObjects.Position(1, 10, 10, null, null));
        var track = new ReportedObjects.ReportedObject("T1", ReportedObjects.TRACK, ReportedObjects.KNOWN, List.of("194 Prokne"), null,
                position, null, null, null, 30.0);
        var weak = new ReportedObjects.ReportedObject("FM9", ReportedObjects.FAINT_MOVER, ReportedObjects.CHECK, List.of(), null,
                position, null, null, null, 9.3);
        var known = new ReportedObjects.ReportedObject("FT2", ReportedObjects.TRAILED_FAINT_MOVER, ReportedObjects.KNOWN,
                List.of("11579 Tsujitsuka"), null, position, null, null, null, 8.5);
        assertEquals("<html><b>T1</b> · Track · 194 Prokne</html>", AsteroidsCometsWindow.findingHeaderHtml(track));
        assertEquals("<html><b>FM9</b> · Faint mover · Score 9.3 · Weak signal</html>", AsteroidsCometsWindow.findingHeaderHtml(weak));
        assertEquals("<html><b>FT2</b> · Trailed faint mover · 11579 Tsujitsuka · Score 8.5</html>",
                AsteroidsCometsWindow.findingHeaderHtml(known));
        assertEquals(" ", AsteroidsCometsWindow.findingHeaderHtml(null));
    }

    /** A cleared selection in the Linked nights table names no visit, so neither Open source nor Unlink acts on one. */
    @Test public void clearedLinkedNightSelectionNamesNoVisit() {
        assertFalse(AsteroidsCometsWindow.rowChosen(-1, 2));
        assertFalse(AsteroidsCometsWindow.rowChosen(2, 2));
        assertTrue(AsteroidsCometsWindow.rowChosen(0, 2));
    }
}
