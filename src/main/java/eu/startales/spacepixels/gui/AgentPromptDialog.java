package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.tools.cli.AgentPrompt;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.io.File;

/**
 * <b>Agent ▾ → Copy prompt for an agent…</b> (F61): the prompt to paste into the user's own AI agent to discuss the
 * open session, as the command line's {@code context} writes it ({@link AgentPrompt}). The prompt is built on a worker,
 * since it reads the report's files, and can be edited before it is copied. Modeless; touched only on the EDT.
 */
final class AgentPromptDialog extends JDialog {
    private final JTextArea text = new JTextArea("Preparing the prompt…");
    private final JButton copy = new JButton("Copy");
    private final JLabel status = new JLabel(" ");

    /** An empty dialog over {@code owner}; {@link #load} fills it. */
    AgentPromptDialog(Window owner) {
        super(owner, "Prompt for an agent", Dialog.ModalityType.MODELESS);
        setName("agentPrompt");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        AppIcon.apply(this);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setBorder(BorderFactory.createEmptyBorder(10, 12, 8, 12));
        top.add(new WrappingHelpLabel("Paste this into your own AI agent, then ask your question under it. It tells the"
                + " agent where SpacePixels' command line, its documentation and this session's files are; the agent"
                + " reads them itself, and your agent's own settings decide what it may do.", 640).fillParentWidth());
        top.add(Box.createVerticalStrut(UiStyle.space(4)));
        top.add(new WrappingHelpLabel("The prompt holds your folder paths. An agent that runs in the cloud sends what you"
                + " paste to its provider. The site is named by its observatory code only.", 640).fillParentWidth());

        text.setName("agentPromptText");
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(UiStyle.bodyFont());
        text.setEditable(false);
        text.getAccessibleContext().setAccessibleName("Prompt for an agent");
        JScrollPane scroll = new JScrollPane(text);
        scroll.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12), scroll.getBorder()));

        copy.setName("copyAgentPrompt");
        copy.setEnabled(false);
        copy.setToolTipText("Copy the prompt to the clipboard.");
        copy.addActionListener(event -> copyTo(Toolkit.getDefaultToolkit().getSystemClipboard()));
        JButton close = new JButton("Close");
        close.addActionListener(event -> dispose());
        status.setForeground(UiStyle.helpColor());
        JPanel buttons = new JPanel();
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        buttons.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
        buttons.add(status);
        buttons.add(Box.createHorizontalGlue());
        buttons.add(copy);
        buttons.add(Box.createHorizontalStrut(UiStyle.space(8)));
        buttons.add(close);

        JPanel content = new JPanel(new BorderLayout());
        content.add(top, BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(copy);
        getRootPane().registerKeyboardAction(event -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        WindowSizing.install(this, 640, 420);
        setSize(Math.min(UiStyle.space(820), 1200), Math.min(UiStyle.space(640), 900));
        setLocationRelativeTo(owner);
    }

    /**
     * Shows the dialog over {@code owner} and builds the prompt for the session whose frames are in {@code frames}
     * (null without an open session), describing {@code report} (null for the latest report beside the frames).
     */
    static AgentPromptDialog open(Window owner, File frames, File report) {
        AgentPromptDialog dialog = new AgentPromptDialog(owner);
        dialog.setVisible(true);
        dialog.load(frames, report);
        return dialog;
    }

    /** Builds the prompt on a worker and shows it when it is ready; see {@link #open}. */
    void load(File frames, File report) {
        AgentPromptDialog dialog = this;
        new SwingWorker<String, Void>() {
            @Override protected String doInBackground() {
                return AgentPrompt.forWindow(frames, report);
            }

            @Override protected void done() {
                try {
                    dialog.present(get());
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
                    dialog.text.setText("The prompt could not be prepared: " + cause.getMessage());
                }
            }
        }.execute();
    }

    /** Shows a prepared prompt, ready to edit and copy. */
    private void present(String prompt) {
        text.setText(prompt);
        text.setCaretPosition(0);
        text.setEditable(true);
        copy.setEnabled(true);
        copy.requestFocusInWindow();
    }

    /** Puts the prompt, as edited, on {@code clipboard} and says so. */
    void copyTo(Clipboard clipboard) {
        clipboard.setContents(new StringSelection(text.getText()), null);
        status.setText("Copied. Paste it into your agent and type your question under it.");
    }
}
