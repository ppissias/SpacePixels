/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.jobs.Job;
import eu.startales.spacepixels.jobs.JobCancelledException;
import eu.startales.spacepixels.jobs.JobContext;
import eu.startales.spacepixels.jobs.JobCoordinator;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientRunResult;
import eu.startales.spacepixels.transients.TransientsService;
import eu.startales.spacepixels.util.RunDirectories;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Configuration dialog for fixed-camera (all-sky) transient analysis. */
final class FixedCameraTransientsDialog extends JDialog {
    private static final Pattern PERCENT = Pattern.compile("\\((\\d+)%\\)");
    private static final String PREF_LATEST_REPORT = "fixedCamera.latestReport";
    /** Measured peak heap of the full 2017 night with sensitivity on (peak 1295 MB under -Xmx1500m). */
    static final long NEEDED_SENSITIVITY_BYTES = 1295L * 1024L * 1024L;
    /** Measured peak heap without sensitivity (peak 996 MB under -Xmx1200m). */
    static final long NEEDED_THRESHOLD_ONLY_BYTES = 996L * 1024L * 1024L;

    private final MainApplicationPanel mainPanel;
    private final ApplicationSettings applicationSettings;
    private final ApplicationStorage storage;

    private final JTextField sourceField = new JTextField(38);
    private final JTextField outputField = new JTextField(38);
    private final JTextField excludeField = new JTextField(38);
    private final JTextField sirilField = new JTextField(38);
    private final JCheckBox autoTuneBox = new JCheckBox("Auto-Tune levels");
    private final JComboBox<AutoTuneProfile> levelBox = new JComboBox<>();
    private final JCheckBox sensitivityBox = new JCheckBox("Measure detection sensitivity (+~10 min)");
    private final JLabel rawLabel = new JLabel(" ");
    private final JLabel checkLabel = new JLabel(" ");
    private final JLabel customLabel = new JLabel(" ");
    private final JButton moreButton = new JButton("More settings \u25be");
    private final JPanel morePanel = new JPanel(new GridBagLayout());
    private final JCheckBox streaksBox = new JCheckBox("Streaks");
    private final JCheckBox tracksBox = new JCheckBox("Streak tracks");
    private final JCheckBox dottedBox = new JCheckBox("Dotted trails");
    private final JCheckBox pointsBox = new JCheckBox("Point flashes");
    private final JSpinner streakSigma = sigmaSpinner();
    private final JSpinner trackSigma = sigmaSpinner();
    private final JSpinner dottedSigma = sigmaSpinner();
    private final JSpinner pointSigma = UiStyle.spinner(new SpinnerNumberModel(15.0, 0.5, 100.0, 0.5));
    private final JSpinner minLength = UiStyle.spinner(new SpinnerNumberModel(15.0, 1.0, 10000.0, 1.0));
    private final JSpinner pointTarget = UiStyle.spinner(new SpinnerNumberModel(0.0, 0.0, 1000.0, 0.25));
    private final JButton runButton = new JButton("Run");
    private final JButton resetButton = new JButton("Reset to defaults");
    private final Preferences prefs;
    private final Timer checkTimer;
    private final Function<FixedCameraTransientsConfig, FixedCameraTransientsConfig.FolderFacts> folderProbe;
    private final CameraSettings defaults = new CameraSettings();
    private String savedSirilPath;
    private boolean loading = true;
    private SwingWorker<FixedCameraTransientsConfig.FolderFacts, Void> folderWorker;
    private FixedCameraTransientsConfig.FolderFacts lastFacts;
    private int checkGeneration;
    private boolean awaitingFolderCheck;

    private FixedCameraTransientsDialog(JFrame owner, MainApplicationPanel mainPanel,
                                        ApplicationSettings applicationSettings, ApplicationStorage storage) {
        this(owner, mainPanel, applicationSettings, storage,
                Preferences.userNodeForPackage(FixedCameraTransientsDialog.class),
                config -> FixedCameraTransientsConfig.probeFolder(config.sourceFolder, config.excludeFile, config.sirilPath));
    }

    FixedCameraTransientsDialog(JFrame owner, MainApplicationPanel mainPanel,
                                ApplicationSettings applicationSettings, ApplicationStorage storage,
                                Preferences prefs,
                                Function<FixedCameraTransientsConfig, FixedCameraTransientsConfig.FolderFacts> folderProbe) {
        super(owner, "Fixed-camera transients", ModalityType.APPLICATION_MODAL);
        this.mainPanel = mainPanel;
        this.applicationSettings = applicationSettings;
        this.storage = storage;
        this.prefs = prefs;
        this.folderProbe = folderProbe;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel form = new WidthTrackingPanel();
        form.setLayout(new GridBagLayout());
        form.setBorder(new EmptyBorder(16, 16, 16, 16));
        int row = 0;
        addRow(form, row++, "Source folder", browsePanel(sourceField, "Choose fixed-camera source folder", true));
        addRow(form, row++, "Output folder", browsePanel(outputField, "Choose output folder", true));
        JLabel outputNote = new JLabel("<html>Leave blank for a new <code>transients_&lt;date&gt;_&lt;time&gt;</code> folder inside the source folder; a chosen output folder gets a new <code>transients_&lt;date&gt;_&lt;time&gt;</code> folder inside it.</html>");
        outputNote.setFont(outputNote.getFont().deriveFont(Font.ITALIC));
        addRow(form, row++, "", outputNote);

        JPanel autoPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        autoPanel.add(autoTuneBox);
        autoPanel.add(Box.createHorizontalStrut(12));
        levelBox.removeAllItems();
        for (AutoTuneProfile p : new AutoTuneProfile[]{AutoTuneProfile.LOW, AutoTuneProfile.MEDIUM,
                AutoTuneProfile.HIGH, AutoTuneProfile.MAXIMUM}) levelBox.addItem(p);
        levelBox.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                    boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list,
                        value instanceof AutoTuneProfile p ? p.displayName() : value, index, selected, focus);
            }
        });
        autoPanel.add(new JLabel("Level "));
        autoPanel.add(levelBox);
        addRow(form, row++, "Auto-Tune", autoPanel);
        addRow(form, row++, "", sensitivityBox);
        addRow(form, row++, "Exclusions file", browsePanel(excludeField, "Choose excluded areas JSON", false));
        JLabel exNote = new JLabel("Optional. You may choose a suggested_excluded_areas.json from an earlier run after reviewing it.");
        exNote.setFont(exNote.getFont().deriveFont(Font.ITALIC));
        addRow(form, row++, "", exNote);
        addRow(form, row++, "Siril path", browsePanel(sirilField, "Choose siril-cli executable", false));
        rawLabel.setForeground(new Color(0xB35F00));
        addRow(form, row++, "", rawLabel);

        JPanel moreToggleRow = new JPanel(new BorderLayout());
        moreToggleRow.add(moreButton, BorderLayout.WEST);
        moreToggleRow.add(customLabel, BorderLayout.CENTER);
        addRow(form, row++, "", moreToggleRow);
        moreButton.addActionListener(e -> {
            boolean show = !morePanel.isVisible();
            morePanel.setVisible(show);
            moreButton.setText(show ? "Hide more settings \u25b4" : "More settings \u25be");
            prefs.putBoolean("fixedCamera.moreOpen", show);
            pack();
        });
        buildMorePanel();
        addRow(form, row++, "", morePanel);
        addRow(form, row++, "", checkLabel);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> { rememberState(); dispose(); });
        runButton.addActionListener(e -> run());
        buttons.add(cancel);
        buttons.add(runButton);
        add(WindowSizing.form(form), BorderLayout.CENTER);
        add(buttons, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(runButton);
        getRootPane().registerKeyboardAction(e -> { rememberState(); dispose(); },
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

        sourceField.setName("fixedCamera.source");
        checkLabel.setName("fixedCamera.check");
        runButton.setName("fixedCamera.run");
        checkTimer = new Timer(300, e -> startFolderCheck());
        checkTimer.setRepeats(false);
        DocumentListener changed = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { fieldsChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { fieldsChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { fieldsChanged(); }
        };
        sourceField.getDocument().addDocumentListener(changed);
        excludeField.getDocument().addDocumentListener(changed);
        sirilField.getDocument().addDocumentListener(changed);
        for (JCheckBox box : new JCheckBox[]{autoTuneBox, sensitivityBox, streaksBox, tracksBox, dottedBox, pointsBox}) {
            box.addActionListener(e -> settingsChanged());
        }
        for (JSpinner sp : new JSpinner[]{streakSigma, trackSigma, dottedSigma, pointSigma, minLength, pointTarget}) {
            sp.addChangeListener(e -> settingsChanged());
        }
        resetButton.addActionListener(e -> {
            applySettings(defaults);
            settingsChanged();
        });
        autoTuneBox.addActionListener(e -> levelBox.setEnabled(autoTuneBox.isSelected()));
        loadState();
        loading = false;
        startFolderCheck();
        updateCustomSummary();
        pack();
        WindowSizing.install(this, 760, 560);
        setLocationRelativeTo(owner);
    }

    static void open(JFrame owner, MainApplicationPanel mainPanel, ApplicationSettings applicationSettings,
                     ApplicationStorage storage) {
        if (mainPanel != null && mainPanel.isUiLocked()) {
            JOptionPane.showMessageDialog(owner, "Wait until the current task has finished then try again.",
                    "Fixed-camera transients", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new FixedCameraTransientsDialog(owner, mainPanel, applicationSettings, storage).setVisible(true);
    }

    static File latestReport() {
        String path = Preferences.userNodeForPackage(FixedCameraTransientsDialog.class).get(PREF_LATEST_REPORT, "");
        if (path.isBlank()) return null;
        File f = new File(path);
        return f.isFile() ? f : null;
    }

    static void openReport(File reportFile, Component parent) {
        if (reportFile == null || !reportFile.isFile()) {
            JOptionPane.showMessageDialog(parent, "The report file is missing.", "Open report", JOptionPane.WARNING_MESSAGE);
            return;
        }
        rememberReport(reportFile);
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            try {
                Desktop.getDesktop().browse(reportFile.toURI());
                return;
            } catch (IOException | RuntimeException ignored) {
                // fall through to the path message
            }
        }
        JOptionPane.showMessageDialog(parent, "Open the report in a browser:\n" + reportFile.getAbsolutePath(),
                "Open report", JOptionPane.INFORMATION_MESSAGE);
    }

    private static void rememberReport(File reportFile) {
        if (reportFile != null) Preferences.userNodeForPackage(FixedCameraTransientsDialog.class)
                .put(PREF_LATEST_REPORT, reportFile.getAbsolutePath());
    }

    private static JSpinner sigmaSpinner() {
        return UiStyle.spinner(new SpinnerNumberModel(6.0, 0.5, 100.0, 0.5));
    }

    private static boolean hasText(JTextField field) {
        return !field.getText().trim().isEmpty();
    }

    private JPanel browsePanel(JTextField field, String title, boolean directories) {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        JButton browse = new JButton("Browse\u2026");
        browse.addActionListener(event -> {
            File start = hasText(field) ? new File(field.getText().trim()) : null;
            JFileChooser chooser = WindowSizing.fileChooser(start);
            chooser.setDialogTitle(title);
            if (directories) chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                field.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        panel.add(field, BorderLayout.CENTER);
        panel.add(browse, BorderLayout.EAST);
        return panel;
    }

    private void buildMorePanel() {
        int row = 0;
        addRow(morePanel, row++, "", new JLabel("When Auto-Tune is on, an edited sigma overrides Auto-Tune for that kind."));
        addRow(morePanel, row++, "Streaks", kindRow(streaksBox, streakSigma));
        addRow(morePanel, row++, "Streak tracks", kindRow(tracksBox, trackSigma));
        addRow(morePanel, row++, "Dotted trails", kindRow(dottedBox, dottedSigma));
        addRow(morePanel, row++, "Point flashes", kindRow(pointsBox, pointSigma));
        addRow(morePanel, row++, "Minimum streak length (px)", minLength);
        addRow(morePanel, row++, "Point-flash null target (/h, 0 = level)", pointTarget);
        JPanel resetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        resetRow.add(resetButton);
        addRow(morePanel, row++, "", resetRow);
    }

    private static JPanel kindRow(JCheckBox box, JSpinner sigma) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        p.add(box);
        p.add(new JLabel("\u03c3"));
        p.add(sigma);
        return p;
    }

    private static void addRow(JPanel panel, int row, String title, JComponent control) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridy = row; c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(5, 0, 5, 12);
        JLabel label = new JLabel(title);
        if (control instanceof JPanel p && p.getComponentCount() > 0) label.setLabelFor(p.getComponent(0));
        else label.setLabelFor(control);
        panel.add(label, c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(control, c);
    }

    private void loadState() {
        sourceField.setText(prefs.get("fixedCamera.source", ""));
        outputField.setText(prefs.get("fixedCamera.output", ""));
        excludeField.setText(prefs.get("fixedCamera.exclude", ""));
        savedSirilPath = applicationSettings == null ? "" : applicationSettings.getConfig().sirilExecutablePath;
        sirilField.setText(savedSirilPath == null ? "" : savedSirilPath);
        autoTuneBox.setSelected(prefs.getBoolean("fixedCamera.autoTune", true));
        AutoTuneProfile level = FixedCameraTransientsConfig.DEFAULT_LEVEL;
        String savedLevel = prefs.get("fixedCamera.level", level.name());
        for (AutoTuneProfile p : new AutoTuneProfile[]{AutoTuneProfile.LOW, AutoTuneProfile.MEDIUM,
                AutoTuneProfile.HIGH, AutoTuneProfile.MAXIMUM}) if (p.name().equals(savedLevel)) level = p;
        levelBox.setSelectedItem(level);
        levelBox.setEnabled(autoTuneBox.isSelected());
        sensitivityBox.setSelected(prefs.getBoolean("fixedCamera.sensitivity", true));
        CameraSettings saved = new CameraSettings();
        saved.streaksEnabled = prefs.getBoolean("fixedCamera.streaks", saved.streaksEnabled);
        saved.streakTracksEnabled = prefs.getBoolean("fixedCamera.tracks", saved.streakTracksEnabled);
        saved.dottedTrailsEnabled = prefs.getBoolean("fixedCamera.dotted", saved.dottedTrailsEnabled);
        saved.pointFlashesEnabled = prefs.getBoolean("fixedCamera.points", saved.pointFlashesEnabled);
        saved.streakSigma = prefsDouble("fixedCamera.streakSigma", saved.streakSigma);
        saved.streakTrackSigma = prefsDouble("fixedCamera.trackSigma", saved.streakTrackSigma);
        saved.dottedTrailSigma = prefsDouble("fixedCamera.dottedSigma", saved.dottedTrailSigma);
        saved.pointFlashSigma = prefsDouble("fixedCamera.pointSigma", saved.pointFlashSigma);
        saved.minStreakLengthPx = prefsDouble("fixedCamera.minLength", saved.minStreakLengthPx);
        applySettings(saved);
        pointTarget.setValue(prefsDouble("fixedCamera.pointTarget", 0.0));
        boolean more = prefs.getBoolean("fixedCamera.moreOpen", false);
        morePanel.setVisible(more);
        moreButton.setText(more ? "Hide more settings \u25b4" : "More settings \u25be");
    }

    private double prefsDouble(String key, double fallback) {
        try { return Double.parseDouble(prefs.get(key, Double.toString(fallback)).trim()); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private void rememberState() {
        prefs.put("fixedCamera.source", sourceField.getText().trim());
        prefs.put("fixedCamera.output", outputField.getText().trim());
        prefs.put("fixedCamera.exclude", excludeField.getText().trim());
        prefs.putBoolean("fixedCamera.autoTune", autoTuneBox.isSelected());
        prefs.put("fixedCamera.level", levelBox.getSelectedItem() == null ? FixedCameraTransientsConfig.DEFAULT_LEVEL.name()
                : ((AutoTuneProfile) levelBox.getSelectedItem()).name());
        prefs.putBoolean("fixedCamera.sensitivity", sensitivityBox.isSelected());
        prefs.putBoolean("fixedCamera.streaks", streaksBox.isSelected());
        prefs.putBoolean("fixedCamera.tracks", tracksBox.isSelected());
        prefs.putBoolean("fixedCamera.dotted", dottedBox.isSelected());
        prefs.putBoolean("fixedCamera.points", pointsBox.isSelected());
        prefs.put("fixedCamera.streakSigma", String.valueOf(((Number) streakSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.trackSigma", String.valueOf(((Number) trackSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.dottedSigma", String.valueOf(((Number) dottedSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.pointSigma", String.valueOf(((Number) pointSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.minLength", String.valueOf(((Number) minLength.getValue()).doubleValue()));
        prefs.put("fixedCamera.pointTarget", String.valueOf(((Number) pointTarget.getValue()).doubleValue()));
        prefs.putBoolean("fixedCamera.moreOpen", morePanel.isVisible());
        try { prefs.flush(); } catch (Exception ignored) { }
    }

    private void applySettings(CameraSettings s) {
        streaksBox.setSelected(s.streaksEnabled);
        tracksBox.setSelected(s.streakTracksEnabled);
        dottedBox.setSelected(s.dottedTrailsEnabled);
        pointsBox.setSelected(s.pointFlashesEnabled);
        streakSigma.setValue(s.streakSigma);
        trackSigma.setValue(s.streakTrackSigma);
        dottedSigma.setValue(s.dottedTrailSigma);
        pointSigma.setValue(s.pointFlashSigma);
        minLength.setValue(s.minStreakLengthPx);
    }

    private CameraSettings currentSettings() {
        CameraSettings s = new CameraSettings();
        s.streaksEnabled = streaksBox.isSelected();
        s.streakTracksEnabled = tracksBox.isSelected();
        s.dottedTrailsEnabled = dottedBox.isSelected();
        s.pointFlashesEnabled = pointsBox.isSelected();
        s.streakSigma = ((Number) streakSigma.getValue()).doubleValue();
        s.streakTrackSigma = ((Number) trackSigma.getValue()).doubleValue();
        s.dottedTrailSigma = ((Number) dottedSigma.getValue()).doubleValue();
        s.pointFlashSigma = ((Number) pointSigma.getValue()).doubleValue();
        s.minStreakLengthPx = ((Number) minLength.getValue()).doubleValue();
        return s;
    }

    private FixedCameraTransientsConfig currentConfig() {
        File source = hasText(sourceField) ? new File(sourceField.getText().trim()) : null;
        File output = hasText(outputField) ? new File(outputField.getText().trim()) : null;
        File exclude = hasText(excludeField) ? new File(excludeField.getText().trim()) : null;
        double target = ((Number) pointTarget.getValue()).doubleValue();
        AutoTuneProfile level = (AutoTuneProfile) levelBox.getSelectedItem();
        return new FixedCameraTransientsConfig(source, output, exclude, sirilField.getText(), currentSettings(),
                autoTuneBox.isSelected(), level, target > 0 ? target : null, sensitivityBox.isSelected());
    }

    private void fieldsChanged() {
        if (loading) return;
        // Invalidate any folder check in flight and show the waiting state until the new one ends.
        checkGeneration++;
        awaitingFolderCheck = true;
        lastFacts = null;
        showCheckingState();
        checkTimer.restart();
    }

    private void settingsChanged() {
        if (loading) return;
        updateCustomSummary();
        if (awaitingFolderCheck || lastFacts == null) return;
        applyCheck(currentConfig().check(lastFacts));
    }

    /** Shows the waiting state while the folder check runs off the event thread. */
    private void showCheckingState() {
        rawLabel.setText(" ");
        rawLabel.setVisible(false);
        checkLabel.setText("Checking frames\u2026");
        runButton.setEnabled(false);
    }

    /** Starts a background folder check; settings changes reuse its result. */
    private void startFolderCheck() {
        checkTimer.stop();
        if (folderWorker != null && !folderWorker.isDone()) folderWorker.cancel(false);
        final int generation = ++checkGeneration;
        final FixedCameraTransientsConfig snapshot = currentConfig();
        awaitingFolderCheck = true;
        lastFacts = null;
        showCheckingState();
        folderWorker = new SwingWorker<FixedCameraTransientsConfig.FolderFacts, Void>() {
            @Override protected FixedCameraTransientsConfig.FolderFacts doInBackground() {
                try {
                    return folderProbe.apply(snapshot);
                } catch (RuntimeException failure) {
                    return FixedCameraTransientsConfig.failed("Could not check the source folder: "
                            + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
                }
            }

            @Override protected void done() {
                if (generation != checkGeneration || isCancelled()) return;
                FixedCameraTransientsConfig.FolderFacts facts;
                try {
                    facts = get();
                } catch (java.util.concurrent.CancellationException cancelled) {
                    return;
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    facts = FixedCameraTransientsConfig.failed("Could not check the source folder: "
                            + (cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage()));
                }
                awaitingFolderCheck = false;
                lastFacts = facts;
                applyCheck(currentConfig().check(facts));
            }
        };
        folderWorker.execute();
    }

    private void applyCheck(FixedCameraTransientsConfig.Check check) {
        if (check.rawFilesPresent) {
            rawLabel.setText(check.rawWillSkip
                    ? "<html>" + check.rawFileCount + " camera RAW file(s) found: they will be skipped unless the Siril path is set.</html>"
                    : "<html>" + check.rawFileCount + " camera RAW file(s) will be decoded with Siril.</html>");
            rawLabel.setVisible(true);
        } else {
            rawLabel.setText(" ");
            rawLabel.setVisible(false);
        }
        String error = check.errors.isEmpty() ? null : check.errors.get(0);
        String warning = null;
        for (String w : check.warnings) if (!w.contains("RAW file")) { warning = w; break; }
        if (error != null) {
            checkLabel.setText("<html><b>" + esc(error) + "</b></html>");
            checkLabel.setForeground(new Color(0xB00020));
        } else if (warning != null) {
            checkLabel.setText("<html>" + esc(warning) + "</html>");
            checkLabel.setForeground(new Color(0xB35F00));
        } else {
            checkLabel.setText(" ");
        }
        runButton.setEnabled(error == null);
    }

    private void updateCustomSummary() {
        CameraSettings s = currentSettings();
        StringBuilder sb = new StringBuilder();
        if (s.streaksEnabled != defaults.streaksEnabled) sb.append(s.streaksEnabled ? "streaks on; " : "streaks off; ");
        else if (s.streakSigma != defaults.streakSigma) sb.append("streaks ").append(trimNumber(s.streakSigma)).append("\u03c3; ");
        if (s.streakTracksEnabled != defaults.streakTracksEnabled) sb.append(s.streakTracksEnabled ? "tracks on; " : "tracks off; ");
        else if (s.streakTrackSigma != defaults.streakTrackSigma) sb.append("tracks ").append(trimNumber(s.streakTrackSigma)).append("\u03c3; ");
        if (s.dottedTrailsEnabled != defaults.dottedTrailsEnabled) sb.append(s.dottedTrailsEnabled ? "dotted on; " : "dotted off; ");
        else if (s.dottedTrailSigma != defaults.dottedTrailSigma) sb.append("dotted ").append(trimNumber(s.dottedTrailSigma)).append("\u03c3; ");
        if (s.pointFlashesEnabled != defaults.pointFlashesEnabled) sb.append(s.pointFlashesEnabled ? "points on; " : "points off; ");
        else if (s.pointFlashSigma != defaults.pointFlashSigma) sb.append("points ").append(trimNumber(s.pointFlashSigma)).append("\u03c3; ");
        if (s.minStreakLengthPx != defaults.minStreakLengthPx) sb.append("min length ").append(trimNumber(s.minStreakLengthPx)).append(" px; ");
        if (((Number) pointTarget.getValue()).doubleValue() > 0) sb.append("point target ").append(((Number) pointTarget.getValue()).doubleValue()).append("/h; ");
        customLabel.setText(sb.length() == 0 ? " " : "Custom: " + sb.toString().replaceAll("; $", ""));
        customLabel.setFont(customLabel.getFont().deriveFont(Font.ITALIC));
    }

    private static String trimNumber(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) return Long.toString(Math.round(v));
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String esc(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void run() {
        if (awaitingFolderCheck) return;
        FixedCameraTransientsConfig config = currentConfig();
        FixedCameraTransientsConfig.Check check = config.check(lastFacts);
        if (!check.ok()) {
            checkLabel.setText("<html><b>" + esc(check.errors.get(0)) + "</b></html>");
            checkLabel.setForeground(new Color(0xB00020));
            return;
        }
        if (!confirmMemory(config, check)) return;
        rememberState();
        saveSirilPathIfChanged();
        File outputParent = config.outputFolder != null ? config.outputFolder : config.sourceFolder;
        if (config.outputFolder != null) {
            if (!outputParent.exists() && !outputParent.mkdirs()) {
                JOptionPane.showMessageDialog(this, "Could not create the output folder: " + outputParent,
                        "Fixed-camera transients", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!outputParent.isDirectory()) {
                JOptionPane.showMessageDialog(this, "The output folder is not a folder: " + outputParent,
                        "Fixed-camera transients", JOptionPane.ERROR_MESSAGE);
                return;
            }
        }
        File createdDir;
        try {
            createdDir = RunDirectories.create(outputParent.toPath(), "transients_").toFile();
        } catch (IOException failure) {
            JOptionPane.showMessageDialog(this, "Could not create the output folder: " + failure.getMessage(),
                    "Fixed-camera transients", JOptionPane.ERROR_MESSAGE);
            return;
        }
        TransientRequest request = config.toRequest(createdDir);
        dispose();
        startJob(config, request, createdDir, outputParent);
    }

    /** Measured heap need at 1920x1280, scaled by the first frame's pixel count. */
    static long neededBytes(boolean sensitivity, int width, int height) {
        long base = sensitivity ? NEEDED_SENSITIVITY_BYTES : NEEDED_THRESHOLD_ONLY_BYTES;
        if (width <= 0 || height <= 0) return base;
        double scale = ((double) width * height) / (1920.0 * 1280.0);
        return (long) Math.ceil(base * scale);
    }

    /** Checks free heap before Run and offers Try anyway when it is below the measured need. */
    private boolean confirmMemory(FixedCameraTransientsConfig config, FixedCameraTransientsConfig.Check check) {
        Runtime runtime = Runtime.getRuntime();
        long free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
        long needed = neededBytes(config.measureSensitivity, check.frameWidth, check.frameHeight);
        if (free >= needed) return true;
        int choice = JOptionPane.showConfirmDialog(this,
                String.format(Locale.ROOT, "<html>Fixed-camera analysis of %dx%d frames needs about %.2f GB of free heap%s, but only about %.2f GB is free.<br>"
                                + "Close an open session, blink or other job, or start SpacePixels with more memory.<br><br>Try anyway?</html>",
                        check.frameWidth, check.frameHeight, needed / 1e9,
                        config.measureSensitivity ? " with sensitivity measurement" : "", free / 1e9),
                "Not enough memory", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        return choice == JOptionPane.YES_OPTION;
    }

    private void saveSirilPathIfChanged() {
        if (applicationSettings == null || storage == null) return;
        String current = sirilField.getText().trim();
        if (current.equals(savedSirilPath == null ? "" : savedSirilPath)) return;
        AppConfig snapshot = applicationSettings.getConfig().copy();
        snapshot.sirilExecutablePath = current;
        applicationSettings.getConfig().sirilExecutablePath = current;
        savedSirilPath = current;
        storage.submit("Application defaults", () -> { applicationSettings.save(snapshot); return null; });
    }

    private void startJob(FixedCameraTransientsConfig config, TransientRequest request, File createdDir,
                          File chosenParent) {
        Job<TransientRunResult> job = (JobContext context) -> {
            AtomicInteger last = new AtomicInteger(0);
            java.util.function.Consumer<String> progress = line -> {
                if (context.isCancelled()) throw new JobCancelledException();
                int pct = last.get();
                Matcher m = PERCENT.matcher(line);
                if (m.find()) pct = Math.min(99, Integer.parseInt(m.group(1)));
                last.set(pct);
                context.progress(pct, line);
            };
            TransientRunResult result = TransientsService.run(request, progress);
            context.progress(100, "Fixed-camera analysis finished");
            return JobOutcome.completed(result);
        };
        JobCoordinator.OutcomeHandler<TransientRunResult> handler = (handle, outcome) -> {
            if (outcome instanceof JobOutcome.Completed<TransientRunResult> completed) {
                TransientRunResult r = completed.result();
                rememberReport(r.reportFile);
                int main = r.mainEvents().size();
                int poor = r.poorConditionEvents().size();
                String suggested = r.suggestedPlaces.isEmpty() ? ""
                        : "\n" + r.suggestedPlaces.size() + " suggested exclusion area"
                        + (r.suggestedPlaces.size() == 1 ? "" : "s")
                        + ": review them in the report before using them.";
                String message = "Analysis finished: " + r.inventory.frames.size() + " frames, " + main
                        + " main events (" + poor + " poor-condition)." + suggested + "\n\nOpen the HTML report now?";
                Object[] options = {"Open report", "Close"};
                int choice = JOptionPane.showOptionDialog(mainPanel, message, "Fixed-camera analysis finished",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options, options[0]);
                if (choice == 0) openReport(r.reportFile, mainPanel);
            } else if (outcome instanceof JobOutcome.Cancelled<?>) {
                FixedCameraOutputCleanup.removeCreatedFolder(config.sourceFolder, chosenParent, createdDir);
                JOptionPane.showMessageDialog(mainPanel, "Run cancelled. No report was written.",
                        "Fixed-camera analysis", JOptionPane.INFORMATION_MESSAGE);
                reopen(config);
            } else if (outcome instanceof JobOutcome.Failed<?> failed) {
                FixedCameraOutputCleanup.removeCreatedFolder(config.sourceFolder, chosenParent, createdDir);
                FailureDialog.show(mainPanel, "Fixed-camera analysis failed", failed.reason(), failed.cause());
                reopen(config);
            } else if (outcome instanceof JobOutcome.Declined<?> declined) {
                FixedCameraOutputCleanup.removeCreatedFolder(config.sourceFolder, chosenParent, createdDir);
                JOptionPane.showMessageDialog(mainPanel, declined.reason(), "Fixed-camera analysis",
                        JOptionPane.WARNING_MESSAGE);
                reopen(config);
            }
        };
        JobCoordinator.Admission admission = mainPanel.startFixedCameraTransients(job, handler);
        if (!admission.admitted()) {
            FixedCameraOutputCleanup.removeCreatedFolder(config.sourceFolder, chosenParent, createdDir);
            JOptionPane.showMessageDialog(mainPanel, admission.refusal(), "Fixed-camera analysis",
                    JOptionPane.WARNING_MESSAGE);
            open(mainPanel.getWindowFrame(), mainPanel, applicationSettings, storage);
        }
    }

    private void reopen(FixedCameraTransientsConfig config) {
        SwingUtilities.invokeLater(() -> {
            FixedCameraTransientsDialog dialog = new FixedCameraTransientsDialog(mainPanel.getWindowFrame(),
                    mainPanel, applicationSettings, storage);
            dialog.loading = true;
            dialog.sourceField.setText(config.sourceFolder == null ? "" : config.sourceFolder.getAbsolutePath());
            dialog.outputField.setText(config.outputFolder == null ? "" : config.outputFolder.getAbsolutePath());
            dialog.excludeField.setText(config.excludeFile == null ? "" : config.excludeFile.getAbsolutePath());
            dialog.sirilField.setText(config.sirilPath);
            dialog.autoTuneBox.setSelected(config.autoTuneEnabled);
            dialog.levelBox.setEnabled(config.autoTuneEnabled);
            if (config.autoTuneLevel != null) dialog.levelBox.setSelectedItem(config.autoTuneLevel);
            dialog.sensitivityBox.setSelected(config.measureSensitivity);
            dialog.applySettings(config.settings);
            dialog.pointTarget.setValue(config.autoTunePointTarget == null ? 0.0 : config.autoTunePointTarget);
            dialog.loading = false;
            dialog.startFolderCheck();
            dialog.updateCustomSummary();
            dialog.setVisible(true);
        });
    }
}
