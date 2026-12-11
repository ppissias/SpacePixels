package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import org.junit.Test;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Drives the recovery planner through UTC edits and saving, including optional ITF evidence. */
public class RecoveryPlannerTest {
    /** Finds a control inside the planner without displaying a window. */
    private static <T extends Component> T find(Container parent, Class<T> type, String label) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && (label == null || child instanceof JButton b && label.equals(b.getText())))
                return type.cast(child);
            if (child instanceof Container nested) {
                T result = find(nested, type, label);
                if (result != null) return result;
            }
        }
        return null;
    }

    /** Every plan action remains fully inside its toolbar after resizing to a narrow tab. */
    @Test public void keepsPlanActionsVisibleWhenControlsWrap() throws Exception {
        var epoch = Instant.parse("2018-09-01T00:00:00Z");
        SwingUtilities.invokeAndWait(() -> {
            var panel = RecoveryPlanner.panel("T1", FollowUpPlannerTest.orbit(3), List.of(), 1,
                    epoch.toEpochMilli(), null, null, null, text -> { });
            for (int width : new int[]{1200, 420, 1200}) {
                panel.setSize(width, 400);
                panel.doLayout();
                JButton export = find(panel, JButton.class, "Export…");
                Container controls = export.getParent();
                controls.doLayout();
                for (String action : List.of("Next dark", "Update plan", "Copy plan", "Save plan…", "Export…")) {
                    JButton button = find(controls, JButton.class, action);
                    assertTrue(action + " fits at " + width + " px",
                            button.getX() >= 0 && button.getY() >= 0
                                    && button.getX() + button.getWidth() <= controls.getWidth()
                                    && button.getY() + button.getHeight() <= controls.getHeight());
                }
                assertTrue(export.isEnabled());
            }
        });
    }

    /** A saved plan follows the edited UTC and invalid input cannot save a stale plan. */
    @Test public void savesUpdatedPointingsAndKeepsItfOptional() throws Exception {
        var orbit = new FindOrb.Orbit("", 2458362.5, 3., null, .1, null, 11., null, 336., null,
                286., null, 42., null, 2.7, null, null, null, 0, null, null, null, List.of(), null);
        var epoch = Instant.parse("2018-09-01T00:00:00Z");
        var saved = new AtomicReference<String>();
        SwingUtilities.invokeAndWait(() -> {
            var panel = RecoveryPlanner.panel("T1", orbit, List.of(orbit), 1, epoch.toEpochMilli(), null,
                    null, null, saved::set);
            var start = find(panel, JTextField.class, null);
            var save = find(panel, JButton.class, "Save plan…");
            assertEquals("2018-09-02T00:00:00Z", start.getText());
            start.setText("2018-09-03T20:30:00Z");
            save.doClick();
            assertTrue(saved.get().contains("2018-09-03T21:30:00Z"));
            assertTrue(saved.get().contains("No check available"));
            saved.set(null);
            start.setText("tomorrow");
            save.doClick();
            assertNull(saved.get());
            var empty = new MpcItfCatalog.FindingMatches("T1", List.of(), List.of());
            var checked = RecoveryPlanner.panel("T1", orbit, List.of(), 1, epoch.toEpochMilli(), null,
                    empty, epoch, saved::set);
            find(checked, JButton.class, "Save plan…").doClick();
            assertTrue(saved.get().contains("no candidates in the search window"));
        });
    }

    /** Planner displays sexagesimal + decimal coords, Sun/Moon, exposure guide, LOV mosaic panels and dark-window jump. */
    @Test public void rendersSexagesimalLovMosaicExposureGuideAndCadence() throws Exception {
        var nominal = new FindOrb.Orbit("", 2458362.5, 3.0, null, 0.10, null, 11.0, null, 336.0, null,
                286.0, null, 42.0, null, 2.7, null, null, null, 0, null, null, null, List.of(), null);
        var plus = new FindOrb.Orbit("", 2458362.5, 3.0, null, 0.10, null, 11.0, null, 336.0, null,
                286.0, null, 42.6, null, 2.7, null, null, null, 0, null, null, null, List.of(), null);
        var minus = new FindOrb.Orbit("", 2458362.5, 3.0, null, 0.10, null, 11.0, null, 336.0, null,
                286.0, null, 41.4, null, 2.7, null, null, null, 0, null, null, null, List.of(), null);
        var epoch = Instant.parse("2018-09-01T00:00:00Z");
        var site = new eu.startales.spacepixels.fits.ObservingSite(37.98, 23.72, 200.0,
                eu.startales.spacepixels.fits.ObservingSite.FROM_CONFIGURATION);
        var camera = new RecoveryPlanner.CameraContext(18.0, 12.0, 2.8);
        var saved = new AtomicReference<String>();
        SwingUtilities.invokeAndWait(() -> {
            var panel = RecoveryPlanner.panel("T1", nominal, List.of(minus, nominal, plus), 1, epoch.toEpochMilli(),
                    site, null, null, camera, saved::set);
            find(panel, JButton.class, "Save plan…").doClick();
            String text = saved.get();
            assertNotNull(text);
            assertTrue("Shows sexagesimal RA/Dec header", text.contains("RA J2000") && text.contains("Dec J2000"));
            assertTrue("Shows camera FOV header", text.contains("Camera FOV: 18.0′ × 12.0′"));
            assertTrue("Shows exposure guide", text.contains("Exposure guide"));
            assertTrue("Shows multi-panel LOV mosaic", text.contains("LOV +1") && text.contains("LOV -1"));
            assertTrue("Shows LOV 3-sigma column", text.contains("LOV 3σ"));

            var nextDark = find(panel, JButton.class, "Next dark");
            assertNotNull(nextDark);
            assertTrue(nextDark.isEnabled());
            nextDark.doClick();
            var start = find(panel, JTextField.class, null);
            assertNotNull(Instant.parse(start.getText()));
            find(panel, JButton.class, "Save plan…").doClick();
            assertTrue("Jumped to a dark or astro-twilight window",
                    saved.get().contains("Dark") || saved.get().contains("Astro"));
        });
    }
}
