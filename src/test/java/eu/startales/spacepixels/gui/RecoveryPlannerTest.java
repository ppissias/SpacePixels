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
}
