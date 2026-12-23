/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.transients.FixedCameraStore;
import eu.startales.spacepixels.transients.TransientAutoTuneResult;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Read-only measurements from one calibration. Selection returns thresholds to the dialog on the EDT. */
final class FixedCameraTuneView {
    private static final String[] HEADINGS = {"Profile", "Streaks", "Tracks", "Dotted trails", "Point flashes"};

    /** Static Swing helpers only. */
    private FixedCameraTuneView() { }

    /** Short local time and sample information for the selected folder. */
    static String summary(FixedCameraStore.Saved saved) {
        var t = saved.result();
        String time = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm").withZone(ZoneId.systemDefault())
                .format(Instant.parse(saved.ranAt()));
        return "Saved " + time + "  ·  " + t.totalFrames + " frames  ·  " + t.poorConditionFrames
                + " poor" + (FixedCameraStore.earlierDetector(saved) ? "  ·  Earlier detector, rerun Auto-Tune for new rates" : "")
                + (saved.screenOnly() ? "  ·  screening sample" : "");
    }

    /** A null profile denotes last-run values or a custom combination of categories. */
    record Selection(AutoTuneProfile profile, Map<String, Double> thresholds) { }

    /** Returns the complete row, or replaces only one category in the active spinner values. */
    private static Selection selection(TransientAutoTuneResult t, int row, int column, CameraSettings current) {
        var profile = row == 0 ? null : AutoTuneProfile.values()[row - 1];
        var values = profile == null ? t.chosenSigmas : t.profileSigmas.get(profile.name());
        if (column == 0) return new Selection(profile, values);
        String kind = TransientAutoTuneResult.KINDS.get(column - 1);
        var mixed = new LinkedHashMap<>(thresholds(current));
        mixed.put(kind, values.get(kind));
        return new Selection(null, Map.copyOf(mixed));
    }

    /** Copies the four editable thresholds in the table's units. */
    private static Map<String, Double> thresholds(CameraSettings settings) {
        return Map.of("STREAK", settings.streakSigma, "STREAK_TRACK", settings.streakTrackSigma,
                "DOTTED_TRAIL", settings.dottedTrailSigma, "POINT_FLASH", settings.pointFlashSigma);
    }

    /** The same read-only measurements in the main dialog and in the detailed results window. */
    private static JTable table(TransientAutoTuneResult t) {
        var levels = AutoTuneProfile.values();
        Object[][] rows = new Object[levels.length + 1][HEADINGS.length];
        rows[0][0] = "Last run";
        for (int i = 0; i < rows.length; i++) {
            String key = i == 0 ? t.level.name() : levels[i - 1].name();
            if (i > 0) rows[i][0] = levels[i - 1].displayName();
            var sigmas = i == 0 ? t.chosenSigmas : t.profileSigmas.get(key);
            var rates = i == 0 ? t.measuredNullRates : t.profileNullRates.get(key);
            int column = 1;
            for (String kind : TransientAutoTuneResult.KINDS) {
                rows[i][column++] = String.format(Locale.ROOT, "%s σ   %.2f/h", sigmas.get(kind), rates.get(kind));
            }
        }
        JTable table = new JTable(new DefaultTableModel(rows, HEADINGS) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        });
        table.getTableHeader().setReorderingAllowed(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(Math.max(table.getRowHeight(), table.getFontMetrics(table.getFont()).getHeight() + 10));
        table.setPreferredScrollableViewportSize(new Dimension(UiStyle.space(700), rows.length * table.getRowHeight()));
        table.setRowSelectionInterval(0, 0);
        table.setName("fixedCamera.profileTable");
        return table;
    }

    /** Inline comparison. Moving the selection never edits the settings until the user applies it. */
    static final class Overview extends JPanel {
        private final Supplier<CameraSettings> current;
        private final Consumer<Selection> apply;
        private final JButton rowButton = new JButton("Apply row");
        private final JButton cellButton = new JButton("Apply category");
        private String activeLevel;
        private TransientAutoTuneResult result;
        private JTable table;

        /** Creates the controls on the EDT. The caller owns the current settings and applies choices. */
        Overview(Supplier<CameraSettings> current, Consumer<Selection> apply) {
            super(new BorderLayout(0, UiStyle.space(4)));
            this.current = current;
            this.apply = apply;
            setVisible(false);
            setOpaque(false);
            rowButton.setName("fixedCamera.applyRow");
            cellButton.setName("fixedCamera.applyCategory");
            rowButton.addActionListener(e -> choose(0));
            cellButton.addActionListener(e -> choose(table.getSelectedColumn()));
            JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING, UiStyle.space(4), 0));
            controls.setOpaque(false);
            controls.add(rowButton);
            controls.add(cellButton);
            add(controls, BorderLayout.SOUTH);
            add(new JLabel("Threshold (σ) and false alarms/hour. Rates are estimates except for Last run."),
                    BorderLayout.NORTH);
        }

        /** Label for the closed level selector, including overrides that do not match a whole profile. */
        String activeLevel() {
            return activeLevel;
        }

        /** Rebuilds the rows only for a new calibration so spinner edits preserve the selection. */
        void update(TransientAutoTuneResult next, boolean usable, AutoTuneProfile selected) {
            if (next != result) {
                if (table != null) remove(((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.CENTER));
                result = next;
                table = table(next);
                table.setCellSelectionEnabled(true);
                table.setToolTipText("Select any cell to apply that category or the entire row.");
                table.getSelectionModel().addListSelectionListener(e -> selectionChanged());
                table.getColumnModel().getSelectionModel().addListSelectionListener(e -> selectionChanged());
                table.changeSelection(0, 0, false, false);
                JScrollPane pane = new JScrollPane(table);
                pane.setPreferredSize(new Dimension(UiStyle.space(590), table.getRowHeight() * table.getRowCount()
                        + table.getTableHeader().getPreferredSize().height + UiStyle.space(5)));
                add(pane, BorderLayout.CENTER);
            }
            table.setEnabled(usable);
            selectionChanged();
            var values = thresholds(current.get());
            if (selected != null && values.equals(next.profileSigmas.get(selected.name()))) {
                activeLevel = selected.displayName();
            } else {
                activeLevel = values.equals(next.chosenSigmas) ? "Last run" : "Custom";
            }
            setVisible(true);
        }

        /** Names the category that will change and prevents applying stale or empty cells. */
        private void selectionChanged() {
            int col = table.getSelectedColumn();
            rowButton.setEnabled(table.isEnabled() && table.getSelectedRow() >= 0);
            cellButton.setEnabled(rowButton.isEnabled() && col > 0);
            cellButton.setText(col > 0 ? "Apply " + HEADINGS[col].toLowerCase(Locale.ROOT) : "Apply category");
        }

        /** Applies the selected row or cell with all other controls left alone. */
        private void choose(int col) {
            if (table.isEnabled() && table.getSelectedRow() >= 0 && col >= 0) {
                apply.accept(selection(result, table.getSelectedRow(), col, current.get()));
            }
        }
    }

    /** Offers the applied thresholds and four profiles. Stale results are for inspection only. */
    static Selection choose(Component parent, FixedCameraStore.Saved saved, String problem) {
        var t = saved.result();
        JTable table = table(t);
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.add(new JLabel(summary(saved) + "  ·  " + t.sampledFrames + " sampled"), BorderLayout.NORTH);
        body.add(new JScrollPane(table));
        JTextArea notes = new JTextArea(String.join("\n", t.notes), 6, 48);
        notes.setEditable(false);
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        notes.setCaretPosition(0);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Sensitivity", sensitivity(t));
        tabs.addTab("Measurement notes", new JScrollPane(notes));
        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        String explanation = "Each cell shows the threshold and false alarms per hour. "
                + "The last run shows measured rates. The profiles show estimates."
                + (problem == null ? " Select a row to apply all four thresholds." : "");
        bottom.add(new JLabel(UiStyle.htmlWrappedTo(680, explanation)),
                BorderLayout.NORTH);
        bottom.add(tabs);
        String warning = problem;
        if (warning == null && (t.sampledFrames == 0 || t.notes.stream().anyMatch(n -> n.startsWith("Not enough clean")))) {
            warning = "Too little clean sky to verify some targets. Check the measurement notes.";
        }
        if (warning != null) {
            JLabel label = new JLabel(warning);
            label.setForeground(UiStyle.warningColor());
            bottom.add(label, BorderLayout.SOUTH);
        }
        body.add(bottom, BorderLayout.SOUTH);
        Object[] options = problem == null ? new Object[]{"Apply settings", "Cancel"} : new Object[]{"Close"};
        int answer = JOptionPane.showOptionDialog(parent, body, "Saved fixed-camera Auto-Tune",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        int row = table.getSelectedRow();
        if (problem != null || answer != 0 || row < 0) return null;
        return selection(t, row, 0, null);
    }

    /** Recovery by injected brightness for the original settings only. Empty samples show no percentage. */
    private static JComponent sensitivity(TransientAutoTuneResult t) {
        if (!t.sensitivityMeasured) return new JLabel("Sensitivity was not measured on this run.");
        JPanel chart = new JPanel(new GridLayout(0, TransientAutoTuneResult.AMPLITUDES.length + 1, 4, 6));
        chart.add(new JLabel("Object"));
        for (double amp : TransientAutoTuneResult.AMPLITUDES) chart.add(new JLabel((int) amp + " σ", JLabel.CENTER));
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            chart.add(new JLabel(type.replace('_', ' ')));
            for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                String key = Integer.toString((int) amp);
                int total = t.injectionInjected.getOrDefault(type, Map.of()).getOrDefault(key, 0);
                int found = t.injectionRecovered.getOrDefault(type, Map.of()).getOrDefault(key, 0);
                JProgressBar bar = new JProgressBar(0, Math.max(total, 1));
                bar.setValue(found);
                bar.setStringPainted(true);
                if (total == 0) bar.setString("—");
                bar.setPreferredSize(new Dimension(UiStyle.space(78), UiStyle.space(20)));
                bar.setToolTipText(found + " of " + total + " recovered");
                chart.add(bar);
            }
        }
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel("Recovered test objects at the last run’s settings only"), BorderLayout.NORTH);
        panel.add(chart);
        return panel;
    }
}
