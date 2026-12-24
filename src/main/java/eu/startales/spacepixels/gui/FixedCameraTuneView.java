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
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The results of the last Auto-Tune run on the source folder, as the Overview page of the Detection Settings shows
 * them for a session: when it ran, what every profile would report, and the buttons that take a profile's thresholds.
 * All methods run on the event thread.
 */
final class FixedCameraTuneView extends JPanel {
    private static final String[] KIND_TITLES = {"Streaks", "Streak tracks", "Dotted trails", "Point flashes"};
    private static final int FIRST_KIND = 2;

    /** Thresholds taken from the results; the profile is null when only one kind of a profile was taken. */
    record Selection(AutoTuneProfile profile, Map<String, Double> thresholds) { }

    private final WrappingHelpLabel lastRun = new WrappingHelpLabel(" ", 600).fillParentWidth();
    private final WrappingHelpLabel problemLabel = new WrappingHelpLabel(" ", 600).fillParentWidth();
    private final WrappingHelpLabel note = new WrappingHelpLabel("What the report would list with each profile, how many"
            + " of those are probably noise, and the threshold. \u25cf marks the profile in use.", 600).fillParentWidth();
    private final ProfileModel model = new ProfileModel();
    private final JTable table = new JTable(model);
    private final JPanel results = new JPanel();
    private final JButton useProfile = new JButton("Use Selected Profile");
    private final JButton useKind = new JButton("Use One Kind Only");
    private final JButton measurements = new JButton("Measurements\u2026");
    private final Consumer<Selection> apply;
    private FixedCameraStore.Saved saved;
    private CameraSettings current = new CameraSettings();
    private AutoTuneProfile inUse;

    /**
     * Creates the view without results.
     *
     * @param apply receives the thresholds the user takes from the table
     */
    FixedCameraTuneView(Consumer<Selection> apply) {
        this.apply = apply;
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        lastRun.setName("fixedCamera.lastAutoTune");
        problemLabel.setName("fixedCamera.autoTuneProblem");
        table.setName("fixedCamera.profileTable");
        table.getTableHeader().setReorderingAllowed(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(2 * table.getFontMetrics(table.getFont()).getHeight() + UiStyle.space(6));
        table.getColumnModel().getColumn(0).setPreferredWidth(UiStyle.space(80));
        for (int column = 1; column < table.getColumnCount(); column++) {
            table.getColumnModel().getColumn(column).setPreferredWidth(UiStyle.space(112));
        }
        table.getSelectionModel().addListSelectionListener(e -> updateButtons());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> updateButtons());
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) take(false);
            }
        });
        useProfile.setName("fixedCamera.useProfile");
        useProfile.setToolTipText("Detect with the thresholds of the profile selected in the table (or double-click a row).");
        useProfile.addActionListener(e -> take(false));
        useKind.setName("fixedCamera.useKind");
        useKind.setToolTipText("Take only this kind's threshold from the selected profile and keep the others."
                + " Click a cell to choose the kind.");
        useKind.addActionListener(e -> take(true));
        measurements.setName("fixedCamera.measurements");
        measurements.setToolTipText("Show the measured false alarms, the sensitivity and the notes of this Auto-Tune run.");
        measurements.addActionListener(e -> showMeasurements(this, saved));

        JScrollPane pane = new JScrollPane(table);
        pane.setPreferredSize(new Dimension(UiStyle.space(640), table.getRowHeight() * table.getRowCount()
                + table.getTableHeader().getPreferredSize().height + UiStyle.space(4)));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, UiStyle.space(4), 0));
        buttons.add(useProfile);
        buttons.add(useKind);
        buttons.add(measurements);
        results.setLayout(new BoxLayout(results, BoxLayout.Y_AXIS));
        for (JComponent part : new JComponent[]{pane, note, buttons}) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            if (results.getComponentCount() > 0) results.add(Box.createVerticalStrut(UiStyle.space(4)));
            results.add(part);
        }
        problemLabel.setForeground(UiStyle.warningColor());
        for (JComponent part : new JComponent[]{lastRun, problemLabel, results}) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            add(part);
        }
        clear();
    }

    /** Shows no results while a folder is being checked. */
    void clear() {
        saved = null;
        lastRun.setHtml(" ");
        problemLabel.setVisible(false);
        results.setVisible(false);
    }

    /**
     * Shows the folder's last run, or that there is none.
     *
     * @param last the saved run, or null
     * @param problem why it no longer fits the folder or the settings, or cannot be read; null when it fits
     * @param settings the settings in the window
     * @param profile the profile whose thresholds these settings have, or null
     */
    void show(FixedCameraStore.Saved last, String problem, CameraSettings settings, AutoTuneProfile profile) {
        boolean other = last != saved;
        saved = last;
        current = settings;
        inUse = profile;
        if (last == null) {
            lastRun.setHtml(problem != null ? "Run Auto-Tune again on this folder."
                    : "Auto-Tune has not run yet on this folder. It searches the whole night, so it takes the longest;"
                    + " Detect is quick afterwards.");
        } else {
            TransientAutoTuneResult t = last.result();
            lastRun.setHtml("Auto-Tune ran on " + FixedCameraStore.localTime(last) + duration(last.elapsedSeconds()) + ": "
                    + t.totalFrames + " frames, " + (t.poorConditionFrames == 0 ? "none" : t.poorConditionFrames + " of them")
                    + " in poor conditions" + (last.screenOnly() ? ", measured on a sample" : "")
                    + ". Run Auto-Tune measures again.");
        }
        String warning = problem;
        if (warning == null && last != null && FixedCameraStore.earlierDetector(last)) {
            warning = "That run used an earlier detector. Run Auto-Tune again for up-to-date results.";
        } else if (warning == null && last != null && profile != null && unconfirmed(last.result(), profile)) {
            warning = "There was too little clear sky to confirm how many false alarms " + profile.displayName()
                    + " gives; see Measurements\u2026";
        }
        problemLabel.setVisible(warning != null);
        if (warning != null) problemLabel.setHtml(warning);
        results.setVisible(last != null);
        if (last == null) return;
        // An update keeps the selected cell, for a second choice from the same results.
        model.fireTableRowsUpdated(0, model.getRowCount() - 1);
        if (other || table.getSelectedRow() < 0) selectProfile(profile != null ? profile : last.result().level);
        updateButtons();
    }

    /** Whether the folder has results on show. */
    boolean isShowingResults() {
        return saved != null;
    }

    /** Selects a profile's row, for the profile box above the table. */
    void selectProfile(AutoTuneProfile profile) {
        table.changeSelection(profile.ordinal(), 0, false, false);
    }

    private void updateButtons() {
        int column = table.getSelectedColumn() - FIRST_KIND;
        useProfile.setEnabled(saved != null && table.getSelectedRow() >= 0);
        useKind.setEnabled(useProfile.isEnabled() && column >= 0);
        useKind.setText(column >= 0 ? "Use Its " + KIND_TITLES[column] + " Only" : "Use One Kind Only");
    }

    /** Passes on the selected profile's thresholds, or only those of the selected kind beside the ones in use. */
    private void take(boolean oneKind) {
        int row = table.getSelectedRow(), kind = table.getSelectedColumn() - FIRST_KIND;
        if (saved == null || row < 0 || oneKind && kind < 0) return;
        AutoTuneProfile profile = AutoTuneProfile.values()[row];
        Map<String, Double> thresholds = saved.result().profileSigmas.get(profile.name());
        if (!oneKind) {
            apply.accept(new Selection(profile, thresholds));
            return;
        }
        String name = TransientAutoTuneResult.KINDS.get(kind);
        Map<String, Double> mixed = new LinkedHashMap<>(FixedCameraStore.thresholds(current));
        mixed.put(name, thresholds.get(name));
        apply.accept(new Selection(null, mixed));
    }

    /** Whether the run kept a threshold of this profile without enough clear time to check it. */
    private boolean unconfirmed(TransientAutoTuneResult t, AutoTuneProfile profile) {
        String start = "Not enough clean data to verify the " + profile.displayName().toLowerCase(Locale.ROOT) + " target for ";
        for (CameraEventKind kind : CameraEventKind.values()) {
            if (FixedCameraStore.enabled(current, kind) && t.notes.stream().anyMatch(n -> n.startsWith(start + kind.name() + " "))) {
                return true;
            }
        }
        return t.sampledFrames == 0;
    }

    /** " (14 min)", or nothing for a run saved without its duration. */
    private static String duration(long seconds) {
        return seconds <= 0 ? "" : seconds < 60 ? " (" + seconds + " s)" : " (" + Math.round(seconds / 60.0) + " min)";
    }

    /** One row per profile: its findings, and for each kind the findings and the threshold. */
    private final class ProfileModel extends AbstractTableModel {
        @Override public int getRowCount() { return AutoTuneProfile.values().length; }

        @Override public int getColumnCount() { return FIRST_KIND + KIND_TITLES.length; }

        @Override public String getColumnName(int column) {
            return column == 0 ? "Profile" : column == 1 ? "Findings" : KIND_TITLES[column - FIRST_KIND];
        }

        @Override public Object getValueAt(int row, int column) {
            if (saved == null) return "";
            AutoTuneProfile profile = AutoTuneProfile.values()[row];
            if (column == 0) return (profile == inUse ? "\u25cf " : "   ") + profile.displayName();
            if (column == 1) return findings(profile);
            CameraEventKind kind = CameraEventKind.valueOf(TransientAutoTuneResult.KINDS.get(column - FIRST_KIND));
            if (!FixedCameraStore.enabled(current, kind)) return "off";
            Integer found = found(profile, kind);
            return "<html>" + counts(found, noise(profile, kind)) + "<br>above "
                    + number(saved.result().profileSigmas.get(profile.name()).get(kind.name())) + " \u03c3</html>";
        }

        /** The kinds that are switched on, together. */
        private String findings(AutoTuneProfile profile) {
            int found = 0;
            double noise = 0;
            for (CameraEventKind kind : CameraEventKind.values()) {
                if (!FixedCameraStore.enabled(current, kind)) continue;
                noise += noise(profile, kind);
                Integer count = found(profile, kind);
                if (count == null) found = -1;
                else if (found >= 0) found += count;
            }
            return counts(found < 0 ? null : found, noise);
        }

        /** Null in results saved without the counts. */
        private Integer found(AutoTuneProfile profile, CameraEventKind kind) {
            Map<String, Map<String, Integer>> all = saved.profileEvents();
            return all == null || all.get(profile.name()) == null ? null : all.get(profile.name()).get(kind.name());
        }

        /** The false alarms the measured rate gives for the clear hours of the night. */
        private double noise(AutoTuneProfile profile, CameraEventKind kind) {
            return saved.result().profileNullRates.get(profile.name()).get(kind.name()) * saved.result().sampledHours;
        }

        private String counts(Integer found, double noise) {
            String expected = "\u2248" + Math.round(noise) + " noise";
            return found == null ? expected : found + " (" + expected + ")";
        }
    }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString(Math.round(value)) : String.format(Locale.ROOT, "%.1f", value);
    }

    /** The measured rates of a run, its sensitivity and its notes. */
    private static void showMeasurements(Component parent, FixedCameraStore.Saved saved) {
        if (saved == null) return;
        TransientAutoTuneResult t = saved.result();
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Sensitivity", sensitivity(t));
        JTextArea notes = new JTextArea(String.join("\n", t.notes), 10, 60);
        notes.setEditable(false);
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        notes.setCaretPosition(0);
        tabs.addTab("Measurement notes", new JScrollPane(notes));
        JPanel body = new JPanel(new BorderLayout(0, UiStyle.space(10)));
        body.add(new JLabel(UiStyle.htmlWrappedTo(680, "Thresholds and false alarms per hour of the Auto-Tune run on "
                + FixedCameraStore.localTime(saved) + ", measured on " + t.sampledFrames + " clear frames ("
                + String.format(Locale.ROOT, "%.1f", t.sampledHours) + " hours).")), BorderLayout.NORTH);
        body.add(new JScrollPane(rates(t)));
        body.add(tabs, BorderLayout.SOUTH);
        JOptionPane.showMessageDialog(parent, body, "Auto-Tune measurements", JOptionPane.PLAIN_MESSAGE);
    }

    private static JTable rates(TransientAutoTuneResult t) {
        AutoTuneProfile[] profiles = AutoTuneProfile.values();
        Object[][] rows = new Object[profiles.length][1 + KIND_TITLES.length];
        for (int i = 0; i < profiles.length; i++) {
            rows[i][0] = profiles[i].displayName();
            for (int k = 0; k < KIND_TITLES.length; k++) {
                String kind = TransientAutoTuneResult.KINDS.get(k);
                rows[i][k + 1] = String.format(Locale.ROOT, "%s \u03c3   %.2f/h",
                        number(t.profileSigmas.get(profiles[i].name()).get(kind)), t.profileNullRates.get(profiles[i].name()).get(kind));
            }
        }
        Object[] headings = new Object[1 + KIND_TITLES.length];
        headings[0] = "Profile";
        System.arraycopy(KIND_TITLES, 0, headings, 1, KIND_TITLES.length);
        JTable table = new JTable(new DefaultTableModel(rows, headings) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        });
        table.getTableHeader().setReorderingAllowed(false);
        table.setPreferredScrollableViewportSize(new Dimension(UiStyle.space(680), rows.length * table.getRowHeight()));
        return table;
    }

    /** Recovery by injected brightness at the run's own thresholds. Empty samples show no percentage. */
    private static JComponent sensitivity(TransientAutoTuneResult t) {
        if (!t.sensitivityMeasured) return new JLabel("Sensitivity was not measured on this run.");
        JPanel chart = new JPanel(new GridLayout(0, TransientAutoTuneResult.AMPLITUDES.length + 1, 4, 6));
        chart.add(new JLabel("Object"));
        for (double amp : TransientAutoTuneResult.AMPLITUDES) chart.add(new JLabel((int) amp + " \u03c3", JLabel.CENTER));
        for (String type : TransientAutoTuneResult.INJECTION_TYPES) {
            chart.add(new JLabel(type.replace('_', ' ')));
            for (double amp : TransientAutoTuneResult.AMPLITUDES) {
                String key = Integer.toString((int) amp);
                int total = t.injectionInjected.getOrDefault(type, Map.of()).getOrDefault(key, 0);
                int found = t.injectionRecovered.getOrDefault(type, Map.of()).getOrDefault(key, 0);
                JProgressBar bar = new JProgressBar(0, Math.max(total, 1));
                bar.setValue(found);
                bar.setStringPainted(true);
                if (total == 0) bar.setString("\u2014");
                bar.setPreferredSize(new Dimension(UiStyle.space(78), UiStyle.space(20)));
                bar.setToolTipText(found + " of " + total + " recovered");
                chart.add(bar);
            }
        }
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel("Artificial objects found with the " + t.level.displayName() + " thresholds of the run, by brightness"),
                BorderLayout.NORTH);
        panel.add(chart);
        return panel;
    }
}
