/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.jobs.Job;
import eu.startales.spacepixels.jobs.JobCancelledException;
import eu.startales.spacepixels.jobs.JobContext;
import eu.startales.spacepixels.jobs.JobCoordinator;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.transients.TransientFrameProbe;
import eu.startales.spacepixels.transients.TransientProgress;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientRunResult;
import eu.startales.spacepixels.transients.TransientsService;
import eu.startales.spacepixels.util.RunDirectories;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Function;
import java.util.prefs.Preferences;

/** Configuration dialog for fixed-camera (all-sky) transient analysis. */
final class FixedCameraTransientsDialog extends JDialog {
    private static final String PREF_LATEST_REPORT = "fixedCamera.latestReport";
    /** Measured peak heap of the full 2017 night with sensitivity on (peak 1295 MB under -Xmx1500m). */
    static final long NEEDED_SENSITIVITY_BYTES = 1295L * 1024L * 1024L;
    /** Measured peak heap without sensitivity (peak 996 MB under -Xmx1200m). */
    static final long NEEDED_THRESHOLD_ONLY_BYTES = 996L * 1024L * 1024L;

    private static final String SOURCE_TIP =
            "Folder with the fixed-camera frames (JPEG, PNG, BMP, GIF, TIFF, or camera RAW when the Siril path is set).";
    private static final String SOURCE_INFO =
            "Frames are read in time order: camera EXIF time when present, otherwise the file modification time."
            + " Subfolders are not read.<br><br>JPEG, PNG, BMP, GIF and TIFF files are read directly. Camera RAW files"
            + " are decoded through Siril when a Siril path is set. The original files are only read and never changed."
            + "<br><br>Frames of different pixel sizes or file types are not mixed in one run. When the folder holds"
            + " more than one set, the dialog suggests using only the largest set and leaving the smaller sets out.";
    private static final String OUTPUT_TIP =
            "Folder where a new transients_<date>_<time> folder is created. Leave blank to create it inside the source folder.";
    private static final String OUTPUT_INFO =
            "Each run writes a new folder named transients_&lt;date&gt;_&lt;time&gt; with the HTML report, transients.json,"
            + " event pictures and suggested_excluded_areas.json. Nothing is overwritten.<br><br>Leave this blank to"
            + " create that folder inside the source folder, or choose a folder to create it inside. Cancelling or a"
            + " failure removes only the folder the run created.";
    private static final String AUTOTUNE_TIP =
            "Choose each detection kind's sigma threshold automatically from the night's clean frames.";
    private static final String AUTOTUNE_INFO =
            "Auto-Tune measures the clean frames and picks a sigma threshold for streaks, streak tracks, dotted trails and"
            + " point flashes so that false alarms stay near a target rate: Low 0.25, Medium 1, High 3 and Maximum 10"
            + " events per hour.<br><br>A level is applied only when the night has enough clean data; otherwise the"
            + " configured thresholds are kept and the report says why. Editing a kind's sigma while Auto-Tune is on"
            + " overrides Auto-Tune for that kind.";
    private static final String LEVEL_TIP =
            "Low is strictest (fewest noise detections); Maximum is most sensitive (most candidates to review).";
    private static final String SENSITIVITY_TIP =
            "Inject artificial meteors, satellite tracks and point flashes into clean frames and report how many are"
            + " recovered. Adds about 10 minutes.";
    private static final String SENSITIVITY_INFO =
            "SpacePixels places 50 synthetic meteors, satellite tracks and point flashes at each of six brightness levels"
            + " on clean frames and checks how many its detector recovers. The report gives recovered fractions with"
            + " 90 % confidence intervals at each brightness.<br><br>It never changes the thresholds or the detected"
            + " events. When memory is tight, fewer clean blocks are used or sensitivity is skipped and the report says"
            + " so.";
    private static final String EXCLUDE_TIP =
            "Optional file of rectangles to ignore during detection. Draw them on a frame, or choose a reviewed"
            + " suggested_excluded_areas.json from an earlier run.";
    private static final String EXCLUDE_INFO =
            "Excluded areas are not searched for events. <b>Draw\u2026</b> shows a frame of the source folder, on which"
            + " you drag rectangles over trees, roofs or lamps; they may overlap. They are saved as "
            + FixedCameraExclusionsDialog.FILE_NAME + " in the source folder, and drawing again goes on from them."
            + "<br><br>The file holds rectangles {x, y, width, height} for the frame size; the report's"
            + " suggested_excluded_areas.json uses the same format and can be opened and changed the same way."
            + "<br><br>Suggested areas mark places where false alarms repeat; review them first, because a persistent"
            + " cloud bank or another real sky change can also repeat in one place, and excluding it can hide its cloud"
            + " flag and night null-rate flag.<br><br>If the file's frame size differs from the frames, the run is"
            + " refused (for camera RAW the exact check runs after decoding).";
    private static final String SIRIL_TIP =
            "Path to the Siril siril-cli executable used to decode camera RAW files. Leave blank to skip RAW files.";
    private static final String SIRIL_INFO =
            "Siril decodes camera RAW files (CR2, CR3, NEF, NRW, ARW, DNG, ORF, RW2, PEF, RAF, SRW) into a private"
            + " half-size monochrome cache inside the output folder. The original files are not changed.<br><br>Without"
            + " a path, RAW files are skipped and only standard images are analysed; when only RAW files remain, the run"
            + " is refused. The path is saved as the application's Siril path when you run.<br><br>To keep the decoded"
            + " frames for later runs, tick <b>Save converted RAW frames for future runs</b>.";
    private static final String SAVE_TIP =
            "Keep the frames Siril decodes in a prepared_<date>_<time> folder inside the source folder, so later runs"
            + " on this folder skip the decoding.";
    private static final String SAVE_INFO =
            "Decoding camera RAW with Siril can take longer than the analysis itself. With this option the decoded"
            + " half-size monochrome frames are saved in a prepared_&lt;date&gt;_&lt;time&gt; folder inside the source"
            + " folder, two bytes per pixel (about 9 MB a frame for an 18-megapixel camera). The original RAW files are"
            + " not changed.<br><br>The frames are 16-bit FITS files that other programs, such as Siril, open; each"
            + " header gives the frame's time, exposure and RAW file name. Each pixel is the mean of a 2x2 block of the"
            + " camera's colour pixels, so for full-size colour work convert the RAW files in Siril instead."
            + "<br><br>Every later run on this folder uses the saved frame of each RAW file whose size and"
            + " date are unchanged, with or without this option and even without a Siril path, and decodes only the"
            + " rest. The frames are recorded after each batch of 25, so a cancelled run keeps the batches it finished."
            + "<br><br>Delete the prepared folder to free the space; the next run then decodes again.";
    private static final String STREAKS_TIP = "Single-frame streaks, such as meteors. On by default at 6 sigma.";
    private static final String STREAKS_INFO =
            "Streaks are line-like events that appear in one frame only, such as meteors. They must be at least the"
            + " minimum streak length. The sigma sets how strong an event must be above the frame's noise: lower values"
            + " find fainter streaks and more noise. On by default at 6 sigma.";
    private static final String TRACKS_TIP =
            "Tracks that continue across several frames, such as satellites and aircraft. On by default at 6 sigma.";
    private static final String TRACKS_INFO =
            "Streak tracks link detections of the same moving line across consecutive frames, such as a satellite passing"
            + " through. On by default at 6 sigma.";
    private static final String DOTTED_TIP =
            "Broken lines of dots or dashes, such as aircraft strobe trails. On by default at 6 sigma.";
    private static final String DOTTED_INFO =
            "Dotted trails are broken lines of dots or dashes from flashing lights, such as aircraft strobes. On by"
            + " default at 6 sigma.";
    private static final String POINTS_TIP =
            "Single-frame point-like flashes, such as satellite glints or cosmic rays. Off by default.";
    private static final String POINTS_INFO =
            "Point flashes are compact bright spots in one frame with no streak or track. They are off by default because"
            + " noise hits and hot pixels often have this shape; when switched on they use 15 sigma by default.";
    private static final String MIN_DOTS_TIP =
            "Fewest dots in a line that make a dotted trail. More dots leave fewer chance lines through stray dots."
            + " Default 3.";
    private static final String MIN_DOTS_INFO =
            "A dotted trail is a line of evenly spaced dots or dashes, such as an aircraft's strobe flashes. This is the"
            + " fewest dots a line needs to count as one, whether the dots are found as one line or joined from dots"
            + " up to 55 px apart.<br><br>On frames with many stray dots, for example under thin cloud or haze, a few"
            + " dots line up by chance; asking for more dots removes most of those lines, and also aircraft trails with"
            + " fewer dots. Default 3.";
    private static final String CHANCE_TIP =
            "Leave out dotted trails, and dots joining a track, that the frame's stray dots would make by chance."
            + " Off by default.";
    private static final String CHANCE_INFO =
            "On frames with many stray dots, for example under thin cloud or haze, some dots line up by chance or fall"
            + " where a track expects its next dot. With the chance test on, SpacePixels counts the stray dots around"
            + " each dotted trail, and around each dot joining a track, and keeps it only when that many dots scattered"
            + " at random would make one like it less than once in a hundred frames.<br><br>The more stray dots"
            + " around, the more dots a trail needs: a regular line of 4 or 5 dots is enough on a frame with a few"
            + " hundred stray dots, while a crowded patch can need 10 or more. A dot that joins no trail or track"
            + " is a point flash, reported only when point flashes are on. Off by default.";
    private static final String MAX_EVENTS_TIP =
            "Safety net for broken frames: a frame with more events than this reports none of them. Counts the"
            + " streaks, dotted trails and point flashes (when on) found in the frame. Default 50.";
    private static final String MAX_EVENTS_INFO =
            "A safety net for frames that are broken rather than busy. SpacePixels counts the events found in each"
            + " frame: every streak, dotted trail and point flash (point flashes only when they are on) above its"
            + " threshold, with streaks at least the minimum streak length. A streak track counts once in every frame"
            + " it crosses. Dots that only join a track, and detections below the thresholds, do not count. With"
            + " Auto-Tune on, the count uses Auto-Tune's thresholds, so it is the number of events the report would"
            + " show for that frame.<br><br>A frame with more events than this reports none of them and is listed as"
            + " having too many events. So many events in one frame usually come from the frame itself, such as cloud,"
            + " twilight, a passing light, a knocked tripod or, with point flashes on, stars flickering under haze."
            + " Real frames rarely have more than a few events, but a satellite train or a meteor outburst can have"
            + " 10 to 20, so keep the limit well above that. Default 50.";
    private static final String MIN_LENGTH_TIP = "Shortest single-frame streak or streak track reported, in pixels.";
    private static final String MIN_LENGTH_INFO =
            "Streaks and streak tracks shorter than this many pixels are not reported. Default 15 px.";
    private static final String POINT_TARGET_TIP =
            "Target false point-flash detections per hour for Auto-Tune; 0 uses the selected level's target.";
    private static final String POINT_TARGET_INFO =
            "When Auto-Tune is on, this overrides the point-flash false-alarm target of the selected level, in events per"
            + " hour. Enter 0 to use the level's own target (Low 0.25, Medium 1, High 3, Maximum 10 events per hour).";
    private static final String SIGMA_TIP_SUFFIX =
            " Lower finds fainter events and more noise. When Auto-Tune is on, an edited sigma overrides Auto-Tune for"
            + " this kind.";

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
    private final JCheckBox saveFramesBox = new JCheckBox("Save converted RAW frames for future runs");
    private final JPanel savePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    private final JLabel rawLabel = new JLabel(" ");
    private final JLabel checkLabel = new JLabel(" ");
    private final JLabel customLabel = new JLabel(" ");
    private final JButton moreButton = new JButton("More settings \u25be");
    private final JPanel morePanel = new JPanel(new GridBagLayout());
    private final JCheckBox streaksBox = new JCheckBox("Streaks");
    private final JCheckBox tracksBox = new JCheckBox("Streak tracks");
    private final JCheckBox dottedBox = new JCheckBox("Dotted trails");
    private final JCheckBox pointsBox = new JCheckBox("Point flashes");
    private final JCheckBox chanceBox = new JCheckBox("Leave out dots that line up by chance");
    private final JSpinner streakSigma = sigmaSpinner();
    private final JSpinner trackSigma = sigmaSpinner();
    private final JSpinner dottedSigma = sigmaSpinner();
    private final JSpinner pointSigma = UiStyle.spinner(new SpinnerNumberModel(15.0, 0.5, 100.0, 0.5));
    private final JSpinner minDots = UiStyle.spinner(new SpinnerNumberModel(3, TransientRequest.MIN_DOTS_LOWEST,
            TransientRequest.MIN_DOTS_HIGHEST, 1));
    private final JSpinner maxEvents = UiStyle.spinner(new SpinnerNumberModel(50, 1,
            TransientRequest.MAX_EVENTS_HIGHEST, 1));
    private final JSpinner minLength = UiStyle.spinner(new SpinnerNumberModel(15.0, 1.0, 10000.0, 1.0));
    private final JSpinner pointTarget = UiStyle.spinner(new SpinnerNumberModel(0.0, 0.0, 1000.0, 0.25));
    private final JButton runButton = new JButton("Run");
    private final JButton resetButton = new JButton("Reset to defaults");
    private final JCheckBox useLargestSetBox = new JCheckBox();
    private final JPanel largestSetPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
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
    /** Source folder text the current facts were probed for, so a new folder clears the largest-set choice. */
    private String probedSource = "";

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
        JButton infoSource = infoIcon("fixedCamera.info.source", "Source folder", SOURCE_TIP, SOURCE_INFO);
        addRow(form, row++, "Source folder", infoSource,
                browsePanel(sourceField, "Choose fixed-camera source folder", true, SOURCE_TIP));
        JButton infoOutput = infoIcon("fixedCamera.info.output", "Output folder", OUTPUT_TIP, OUTPUT_INFO);
        addRow(form, row++, "Output folder", infoOutput,
                browsePanel(outputField, "Choose output folder", true, OUTPUT_TIP));
        JLabel outputNote = new JLabel("<html>Leave blank for a new <code>transients_&lt;date&gt;_&lt;time&gt;</code> folder inside the source folder; a chosen output folder gets a new <code>transients_&lt;date&gt;_&lt;time&gt;</code> folder inside it.</html>");
        outputNote.setFont(outputNote.getFont().deriveFont(Font.ITALIC));
        outputNote.setToolTipText(OUTPUT_TIP);
        addRow(form, row++, "", outputNote);

        JPanel autoPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        autoTuneBox.setToolTipText(AUTOTUNE_TIP);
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
        JLabel levelLabel = new JLabel("Level ");
        levelLabel.setToolTipText(LEVEL_TIP);
        levelBox.setToolTipText(LEVEL_TIP);
        autoPanel.add(levelLabel);
        autoPanel.add(levelBox);
        JButton infoAutoTune = infoIcon("fixedCamera.info.autoTune", "Auto-Tune", AUTOTUNE_TIP, AUTOTUNE_INFO);
        addRow(form, row++, "Auto-Tune", infoAutoTune, autoPanel);

        sensitivityBox.setToolTipText(SENSITIVITY_TIP);
        JButton infoSensitivity = infoIcon("fixedCamera.info.sensitivity", "Measure detection sensitivity",
                SENSITIVITY_TIP, SENSITIVITY_INFO);
        JPanel sensitivityPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        sensitivityPanel.setOpaque(false);
        sensitivityPanel.add(sensitivityBox);
        sensitivityPanel.add(infoSensitivity);
        addRow(form, row++, "", sensitivityPanel);
        JButton infoExclude = infoIcon("fixedCamera.info.exclude", "Exclusions file", EXCLUDE_TIP, EXCLUDE_INFO);
        addRow(form, row++, "Exclusions file", infoExclude, exclusionsPanel());
        JLabel exNote = new JLabel("Optional. Draw areas on a frame, or choose a reviewed suggested_excluded_areas.json from an earlier run.");
        exNote.setFont(exNote.getFont().deriveFont(Font.ITALIC));
        exNote.setToolTipText(EXCLUDE_TIP);
        addRow(form, row++, "", exNote);
        JButton infoSiril = infoIcon("fixedCamera.info.siril", "Siril path", SIRIL_TIP, SIRIL_INFO);
        addRow(form, row++, "Siril path", infoSiril,
                browsePanel(sirilField, "Choose siril-cli executable", false, SIRIL_TIP));
        rawLabel.setForeground(new Color(0xB35F00));
        rawLabel.setToolTipText("Camera RAW files found in the source folder and whether Siril will decode them.");
        addRow(form, row++, "", rawLabel);
        saveFramesBox.setName("fixedCamera.saveConvertedFrames");
        saveFramesBox.setToolTipText(SAVE_TIP);
        savePanel.setOpaque(false);
        savePanel.setVisible(false);
        savePanel.add(saveFramesBox);
        savePanel.add(infoIcon("fixedCamera.info.saveConvertedFrames", "Save converted RAW frames", SAVE_TIP,
                SAVE_INFO));
        addRow(form, row++, "", savePanel);

        JPanel moreToggleRow = new JPanel(new BorderLayout());
        moreButton.setToolTipText("Show or hide the detection kinds, thresholds, dots in a dotted trail, minimum streak"
                + " length, point-flash target and most events in a frame.");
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
        useLargestSetBox.setName("fixedCamera.useLargestSet");
        useLargestSetBox.setToolTipText("Run on the largest set of frames only; the other frames stay in the folder and are skipped.");
        largestSetPanel.setOpaque(false);
        largestSetPanel.add(useLargestSetBox);
        largestSetPanel.setVisible(false);
        addRow(form, row++, "", largestSetPanel);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton cancel = new JButton("Cancel");
        cancel.setToolTipText("Close without running.");
        cancel.addActionListener(e -> { rememberState(); dispose(); });
        runButton.setToolTipText("Start the analysis and write a new transients_<date>_<time> report folder.");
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
        customLabel.setName("fixedCamera.custom");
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
        for (JCheckBox box : new JCheckBox[]{autoTuneBox, sensitivityBox, saveFramesBox, streaksBox, tracksBox,
                dottedBox, pointsBox, chanceBox}) {
            box.addActionListener(e -> settingsChanged());
        }
        useLargestSetBox.addActionListener(e -> settingsChanged());
        for (JSpinner sp : new JSpinner[]{streakSigma, trackSigma, dottedSigma, pointSigma, minDots, maxEvents,
                minLength, pointTarget}) {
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

    private JPanel browsePanel(JTextField field, String title, boolean directories, String tooltip) {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        JButton browse = new JButton("Browse\u2026");
        browse.setToolTipText(tooltip);
        field.setToolTipText(tooltip);
        panel.setToolTipText(tooltip);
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

    /** The exclusions file with its Browse button, and Draw for marking areas on a frame. */
    private JPanel exclusionsPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        panel.add(browsePanel(excludeField, "Choose excluded areas JSON", false, EXCLUDE_TIP), BorderLayout.CENTER);
        JButton draw = new JButton("Draw\u2026");
        draw.setName("fixedCamera.drawExclusions");
        draw.setToolTipText("Open a frame of the source folder and draw the areas to leave out on it.");
        draw.addActionListener(e -> exclusionsDrawing().setVisible(true));
        panel.add(draw, BorderLayout.EAST);
        return panel;
    }

    /** The window that draws excluded areas on the source folder's frames and puts their file in the field. */
    FixedCameraExclusionsDialog exclusionsDrawing() {
        FixedCameraTransientsConfig config = currentConfig();
        File source = config.sourceFolder != null && config.sourceFolder.isDirectory() ? config.sourceFolder : null;
        return new FixedCameraExclusionsDialog(this, source, config.excludeFile, config.sirilPath,
                file -> {
                    String path = file == null ? "" : file.getAbsolutePath();
                    // The same file may hold other areas now, which the folder check has to read again.
                    if (path.equals(excludeField.getText())) fieldsChanged();
                    else excludeField.setText(path);
                });
    }

    private void buildMorePanel() {
        int row = 0;
        JLabel moreNote = new JLabel("When Auto-Tune is on, an edited sigma overrides Auto-Tune for that kind.");
        moreNote.setToolTipText("Edit a kind's sigma to keep your own threshold for that kind while Auto-Tune sets the others.");
        addRow(morePanel, row++, "", moreNote);
        JButton infoStreaks = infoIcon("fixedCamera.info.streaks", "Streaks", STREAKS_TIP, STREAKS_INFO);
        streaksBox.setToolTipText(STREAKS_TIP);
        setTip(streakSigma, "Threshold for streaks, in units of the frame's sky noise." + SIGMA_TIP_SUFFIX);
        addRow(morePanel, row++, "Streaks", infoStreaks, kindRow(streaksBox, streakSigma));
        JButton infoTracks = infoIcon("fixedCamera.info.tracks", "Streak tracks", TRACKS_TIP, TRACKS_INFO);
        tracksBox.setToolTipText(TRACKS_TIP);
        setTip(trackSigma, "Threshold for streak tracks, in units of the frame's sky noise." + SIGMA_TIP_SUFFIX);
        addRow(morePanel, row++, "Streak tracks", infoTracks, kindRow(tracksBox, trackSigma));
        JButton infoDotted = infoIcon("fixedCamera.info.dotted", "Dotted trails", DOTTED_TIP, DOTTED_INFO);
        dottedBox.setToolTipText(DOTTED_TIP);
        setTip(dottedSigma, "Threshold for dotted trails, in units of the frame's sky noise." + SIGMA_TIP_SUFFIX);
        addRow(morePanel, row++, "Dotted trails", infoDotted, kindRow(dottedBox, dottedSigma));
        JButton infoMinDots = infoIcon("fixedCamera.info.minDots", "Dots in a dotted trail", MIN_DOTS_TIP,
                MIN_DOTS_INFO);
        minDots.setName("fixedCamera.minDots");
        setTip(minDots, MIN_DOTS_TIP);
        addRow(morePanel, row++, "Dots in a dotted trail", infoMinDots, minDots);
        JButton infoChance = infoIcon("fixedCamera.info.chanceTest", "Chance test for dots", CHANCE_TIP, CHANCE_INFO);
        chanceBox.setName("fixedCamera.chanceTest");
        chanceBox.setToolTipText(CHANCE_TIP);
        addRow(morePanel, row++, "Chance test for dots", infoChance, chanceBox);
        JButton infoPoints = infoIcon("fixedCamera.info.points", "Point flashes", POINTS_TIP, POINTS_INFO);
        pointsBox.setToolTipText(POINTS_TIP);
        setTip(pointSigma, "Threshold for point flashes, in units of the frame's sky noise." + SIGMA_TIP_SUFFIX);
        addRow(morePanel, row++, "Point flashes", infoPoints, kindRow(pointsBox, pointSigma));
        JButton infoMinLength = infoIcon("fixedCamera.info.minLength", "Minimum streak length",
                MIN_LENGTH_TIP, MIN_LENGTH_INFO);
        setTip(minLength, MIN_LENGTH_TIP);
        addRow(morePanel, row++, "Minimum streak length (px)", infoMinLength, minLength);
        JButton infoPointTarget = infoIcon("fixedCamera.info.pointTarget", "Point-flash null target",
                POINT_TARGET_TIP, POINT_TARGET_INFO);
        setTip(pointTarget, POINT_TARGET_TIP);
        addRow(morePanel, row++, "Point-flash null target (/h, 0 = level)", infoPointTarget, pointTarget);
        JButton infoMaxEvents = infoIcon("fixedCamera.info.maxEvents", "Most events in a frame", MAX_EVENTS_TIP,
                MAX_EVENTS_INFO);
        maxEvents.setName("fixedCamera.maxEvents");
        setTip(maxEvents, MAX_EVENTS_TIP);
        addRow(morePanel, row++, "Most events in a frame", infoMaxEvents, maxEvents);
        JPanel resetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        resetButton.setToolTipText("Put the detection kinds, sigma thresholds, dots in a dotted trail, chance test,"
                + " minimum streak length and most events in a frame back to their defaults.");
        resetRow.add(resetButton);
        addRow(morePanel, row++, "", resetRow);
    }

    private static JPanel kindRow(JCheckBox box, JSpinner sigma) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        p.add(box);
        JLabel sigmaLabel = new JLabel("\u03c3");
        sigmaLabel.setToolTipText("Detection threshold in units of the frame's sky noise (sigma).");
        p.add(sigmaLabel);
        p.add(sigma);
        return p;
    }

    /** Creates a small ⓘ link: hover shows a short tooltip and click opens the full explanation in a popup. */
    private JButton infoIcon(String name, String title, String tooltip, String detailHtml) {
        JButton button = new JButton("ⓘ");
        button.putClientProperty("JButton.buttonType", "borderless");
        button.setForeground(UiStyle.linkColor());
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setName(name);
        button.setMargin(new Insets(0, 2, 0, 2));
        button.getAccessibleContext().setAccessibleName("About " + title);
        button.setToolTipText(tooltip);
        button.addActionListener(event -> showInfo(button, title, detailHtml));
        return button;
    }

    /** Shows an info icon's explanation in a small message dialog. */
    private void showInfo(JComponent anchor, String title, String detailHtml) {
        JLabel body = new JLabel(UiStyle.htmlWrappedTo(360, detailHtml));
        JOptionPane.showMessageDialog(anchor, body, title, JOptionPane.INFORMATION_MESSAGE);
    }

    /** Sets a tooltip on a control and, for a spinner, also on its text editor. */
    private static void setTip(JComponent control, String tip) {
        control.setToolTipText(tip);
        if (control instanceof JSpinner spinner && spinner.getEditor() instanceof JSpinner.DefaultEditor editor) {
            editor.getTextField().setToolTipText(tip);
        }
    }

    private static void addRow(JPanel panel, int row, String title, JComponent control) {
        addRow(panel, row, title, null, control);
    }

    private static void addRow(JPanel panel, int row, String title, JButton info, JComponent control) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridy = row; c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(5, 0, 5, 12);
        JLabel label = new JLabel(title);
        if (control instanceof JPanel p && p.getComponentCount() > 0) label.setLabelFor(p.getComponent(0));
        else label.setLabelFor(control);
        label.setToolTipText(info != null ? info.getToolTipText() : control.getToolTipText());
        if (info != null) {
            JPanel labelCell = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
            labelCell.setOpaque(false);
            labelCell.add(label);
            labelCell.add(info);
            panel.add(labelCell, c);
        } else {
            panel.add(label, c);
        }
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
        saveFramesBox.setSelected(prefs.getBoolean("fixedCamera.saveConvertedFrames", false));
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
        saved.dottedTrailMinDots = prefsInt("fixedCamera.minDots", saved.dottedTrailMinDots,
                TransientRequest.MIN_DOTS_LOWEST, TransientRequest.MIN_DOTS_HIGHEST);
        saved.maxEventsPerFrame = prefsInt("fixedCamera.maxEvents", saved.maxEventsPerFrame, 1,
                TransientRequest.MAX_EVENTS_HIGHEST);
        saved.dotChanceTest = prefs.getBoolean("fixedCamera.chanceTest", saved.dotChanceTest);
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

    /** Reads a remembered whole number, falling back when it is missing or unreadable and clamping it to the range. */
    private int prefsInt(String key, int fallback, int lowest, int highest) {
        int value;
        try { value = Integer.parseInt(prefs.get(key, Integer.toString(fallback)).trim()); }
        catch (RuntimeException ignored) { value = fallback; }
        return Math.max(lowest, Math.min(highest, value));
    }

    private void rememberState() {
        prefs.put("fixedCamera.source", sourceField.getText().trim());
        prefs.put("fixedCamera.output", outputField.getText().trim());
        prefs.put("fixedCamera.exclude", excludeField.getText().trim());
        prefs.putBoolean("fixedCamera.autoTune", autoTuneBox.isSelected());
        prefs.put("fixedCamera.level", levelBox.getSelectedItem() == null ? FixedCameraTransientsConfig.DEFAULT_LEVEL.name()
                : ((AutoTuneProfile) levelBox.getSelectedItem()).name());
        prefs.putBoolean("fixedCamera.sensitivity", sensitivityBox.isSelected());
        prefs.putBoolean("fixedCamera.saveConvertedFrames", saveFramesBox.isSelected());
        prefs.putBoolean("fixedCamera.streaks", streaksBox.isSelected());
        prefs.putBoolean("fixedCamera.tracks", tracksBox.isSelected());
        prefs.putBoolean("fixedCamera.dotted", dottedBox.isSelected());
        prefs.putBoolean("fixedCamera.points", pointsBox.isSelected());
        prefs.put("fixedCamera.streakSigma", String.valueOf(((Number) streakSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.trackSigma", String.valueOf(((Number) trackSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.dottedSigma", String.valueOf(((Number) dottedSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.pointSigma", String.valueOf(((Number) pointSigma.getValue()).doubleValue()));
        prefs.put("fixedCamera.minLength", String.valueOf(((Number) minLength.getValue()).doubleValue()));
        prefs.putInt("fixedCamera.minDots", ((Number) minDots.getValue()).intValue());
        prefs.putInt("fixedCamera.maxEvents", ((Number) maxEvents.getValue()).intValue());
        prefs.putBoolean("fixedCamera.chanceTest", chanceBox.isSelected());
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
        minDots.setValue(s.dottedTrailMinDots);
        maxEvents.setValue(s.maxEventsPerFrame);
        chanceBox.setSelected(s.dotChanceTest);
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
        s.dottedTrailMinDots = ((Number) minDots.getValue()).intValue();
        s.maxEventsPerFrame = ((Number) maxEvents.getValue()).intValue();
        s.dotChanceTest = chanceBox.isSelected();
        return s;
    }

    private FixedCameraTransientsConfig currentConfig() {
        File source = hasText(sourceField) ? new File(sourceField.getText().trim()) : null;
        File output = hasText(outputField) ? new File(outputField.getText().trim()) : null;
        File exclude = hasText(excludeField) ? new File(excludeField.getText().trim()) : null;
        double target = ((Number) pointTarget.getValue()).doubleValue();
        AutoTuneProfile level = (AutoTuneProfile) levelBox.getSelectedItem();
        return new FixedCameraTransientsConfig(source, output, exclude, sirilField.getText(), currentSettings(),
                autoTuneBox.isSelected(), level, target > 0 ? target : null, sensitivityBox.isSelected(),
                useLargestSetBox.isSelected(), saveFramesBox.isSelected());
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
        showLargestSetChoice(false);
        checkLabel.setText("Checking frames\u2026");
        runButton.setEnabled(false);
    }

    /** Shows or hides the mixed-folder suggestion row, resizing a packed dialog when it changes. */
    private void showLargestSetChoice(boolean show) {
        boolean changed = largestSetPanel.isVisible() != show;
        largestSetPanel.setVisible(show);
        if (!changed) return;
        if (isDisplayable()) pack();
        else if (largestSetPanel.getParent() != null) largestSetPanel.getParent().revalidate();
    }

    /** Starts a background folder check; settings changes reuse its result. */
    private void startFolderCheck() {
        checkTimer.stop();
        if (folderWorker != null && !folderWorker.isDone()) folderWorker.cancel(false);
        final int generation = ++checkGeneration;
        String sourceKey = sourceField.getText().trim();
        if (!sourceKey.equals(probedSource)) {
            probedSource = sourceKey;
            useLargestSetBox.setSelected(false);
        }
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
            rawLabel.setText(UiStyle.htmlWrappedTo(480, esc(check.rawMessage)));
            rawLabel.setVisible(true);
        } else {
            rawLabel.setText(" ");
            rawLabel.setVisible(false);
        }
        // Saving is offered for a folder with RAW files, and matters only when Siril has frames to decode.
        savePanel.setVisible(check.rawFilesPresent);
        saveFramesBox.setEnabled(check.rawToDecode > 0 && !check.rawWillSkip);
        boolean mixed = check.largestSet != null && !check.mixedSets.isEmpty();
        if (mixed) {
            int excluded = 0;
            for (TransientFrameProbe.FrameSet set : check.mixedSets) {
                if (set != check.largestSet) excluded += set.size();
            }
            useLargestSetBox.setText("Use only the largest set: " + check.largestSet.describe());
            useLargestSetBox.setToolTipText("<html>Run on the " + check.largestSet.describe() + " only, excluding the other "
                    + excluded + " frame" + (excluded == 1 ? "" : "s") + " of other sizes or types.<br>"
                    + "The other files stay in the folder and are not changed.</html>");
            useLargestSetBox.getAccessibleContext().setAccessibleName(
                    "Use only the largest set: " + check.largestSet.describe());
            useLargestSetBox.setSelected(check.usingLargestSet);
        } else {
            useLargestSetBox.setSelected(false);
        }
        showLargestSetChoice(mixed);
        String error = check.errors.isEmpty() ? null : check.errors.get(0);
        String warning = null;
        for (String w : check.warnings) if (!w.equals(check.rawMessage)) { warning = w; break; }
        if (error != null) {
            checkLabel.setText(UiStyle.htmlWrappedTo(480, "<b>" + esc(error) + "</b>"));
            checkLabel.setForeground(new Color(0xB00020));
        } else if (warning != null) {
            checkLabel.setText(UiStyle.htmlWrappedTo(480, esc(warning)));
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
        if (s.dottedTrailMinDots != defaults.dottedTrailMinDots) sb.append("dotted ").append(s.dottedTrailMinDots).append(" dots; ");
        if (s.dotChanceTest != defaults.dotChanceTest) sb.append(s.dotChanceTest ? "chance test on; " : "chance test off; ");
        if (s.minStreakLengthPx != defaults.minStreakLengthPx) sb.append("min length ").append(trimNumber(s.minStreakLengthPx)).append(" px; ");
        if (s.maxEventsPerFrame != defaults.maxEventsPerFrame) sb.append("at most ").append(s.maxEventsPerFrame).append(" events a frame; ");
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
            checkLabel.setText(UiStyle.htmlWrappedTo(480, "<b>" + esc(check.errors.get(0)) + "</b>"));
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
        TransientRequest request = config.toRequest(createdDir, check.excludedFileNames);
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
        RunPreviewSink previews = mainPanel.previewSink();
        Job<TransientRunResult> job = (JobContext context) -> {
            // Cancel reaches the loops, the Siril batches and the worker threads through the cancellation scope.
            try (CancellationScope cancellation = CancellationScope.open(context::isCancelled);
                 RunPreviewScope preview = previews == null ? null : RunPreviewScope.open(previews)) {
                TransientProgress progress = new TransientProgress((percent, line) -> {
                    if (context.isCancelled()) throw new JobCancelledException();
                    context.progress(percent, line);
                });
                TransientRunResult result = TransientsService.run(request, progress);
                context.progress(100, "Fixed-camera analysis finished");
                return JobOutcome.completed(result);
            }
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
            dialog.useLargestSetBox.setSelected(config.useLargestSet);
            dialog.probedSource = dialog.sourceField.getText().trim();
            dialog.loading = false;
            dialog.startFolderCheck();
            dialog.updateCustomSummary();
            dialog.setVisible(true);
        });
    }
}
