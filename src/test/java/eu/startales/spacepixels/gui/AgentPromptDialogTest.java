package eu.startales.spacepixels.gui;

import org.junit.Test;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The prompt for an agent: built off the event thread, editable once ready, and copied as edited. */
public class AgentPromptDialogTest {

    @Test(timeout = 60_000)
    public void thePromptIsPreparedThenCopiedAsEdited() throws Exception {
        AtomicReference<AgentPromptDialog> ref = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                AgentPromptDialog dialog = new AgentPromptDialog(null);
                ref.set(dialog);
                assertEquals("Prompt for an agent", dialog.getTitle());
                assertEquals(Dialog.ModalityType.MODELESS, dialog.getModalityType());
                assertNotNull(dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                        .get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)));
                assertFalse(find(dialog, "copyAgentPrompt", JButton.class).isEnabled());
                assertFalse(find(dialog, "agentPromptText", JTextArea.class).isEditable());
                assertNotNull(labelContaining(dialog.getContentPane(), "The prompt holds your folder paths."));
                dialog.load(null, null);
            });
            AtomicReference<Boolean> ready = new AtomicReference<>(false);
            while (!ready.get()) {
                Thread.sleep(50);
                SwingUtilities.invokeAndWait(() -> ready.set(find(ref.get(), "copyAgentPrompt", JButton.class).isEnabled()));
            }
            Clipboard clipboard = new Clipboard("test");
            SwingUtilities.invokeAndWait(() -> {
                JTextArea text = find(ref.get(), "agentPromptText", JTextArea.class);
                assertTrue(text.getText(), text.getText().contains("No session is open in SpacePixels yet."));
                assertTrue(text.isEditable());
                text.append("Why was frame 3 rejected?");
                ref.get().copyTo(clipboard);
                assertNotNull(labelContaining(ref.get().getContentPane(), "Copied."));
            });
            String copied = (String) clipboard.getData(DataFlavor.stringFlavor);
            assertTrue(copied, copied.endsWith("My question:\nWhy was frame 3 rejected?"));
        } finally {
            SwingUtilities.invokeAndWait(() -> { if (ref.get() != null) ref.get().dispose(); });
        }
    }

    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getName())) return type.cast(child);
            if (child instanceof Container container) {
                T found = find(container, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JLabel labelContaining(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JLabel label && label.getText() != null && label.getText().contains(text)) return label;
            if (child instanceof Container container) {
                JLabel found = labelContaining(container, text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
