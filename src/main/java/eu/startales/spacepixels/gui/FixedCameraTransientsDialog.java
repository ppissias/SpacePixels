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
import eu.startales.spacepixels.transients.FixedCameraStore;
import eu.startales.spacepixels.transients.TransientFrameProbe;
import eu.startales.spacepixels.transients.TransientProgress;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientRunResult;
import eu.startales.spacepixels.transients.TransientSuggestions;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.prefs.Preferences;

/**
 * The Meteor Watch window: the folder of pictures, then Auto-Tune as a step of its own with the results of its last run
 * on that folder, then Detect, which writes the report. Auto-Tune searches the frames at 6 sigma and saves what it
 * finds, so Detect only writes the report while those results fit the folder and the settings, and searches the frames
 * again when they do not. The thresholds in the fields are always the ones Detect uses; those of a folder's Auto-Tune
 * are put there when the folder is chosen and never replace the user's own.
 */
class FixedCameraTransientsDialog extends JDialog {
    private static final String PREF_LATEST_REPORT = "fixedCamera.latestReport";
    /** Measured peak heap of the full 2017 night with sensitivity on (peak 1295 MB under -Xmx1500m). */
    static final long NEEDED_SENSITIVITY_BYTES = 1295L * 1024L * 1024L;
    /** Measured peak heap without sensitivity (peak 996 MB under -Xmx1200m). */
    static final long NEEDED_THRESHOLD_ONLY_BYTES = 996L * 1024L * 1024L;

    private static final String INTRO =
            "<b>Meteor Watch</b> looks through a large number of pictures from a camera that did not move, such as a night"
            + " of exposures from a tripod during a meteor shower. It finds the meteors and other interesting things:"
            + " satellites, aircraft and flashes.<br><br>Choose the folder with your pictures, run <b>Auto-Tune</b>, then"
            + " click <b>Detect</b>.";
    private static final String SOURCE_TIP =
            "Folder with the fixed-camera frames (JPEG, PNG, BMP, GIF, TIFF, FITS or camera RAW when the Siril path is set).";
    private static final String SOURCE_INFO =
            "Frames are read in time order: FITS observation time or camera EXIF time when present, otherwise the file modification time."
            + " Subfolders are not read.<br><br>JPEG, PNG, BMP, GIF, TIFF and FITS files are read directly. Camera RAW files"
            + " are decoded through Siril when a Siril path is set. The original files are only read and never changed."
            + "<br><br>Frames of different pixel sizes or file types are not mixed in one run. When the folder holds"
            + " more than one set, the dialog suggests using only the largest set and leaving the smaller sets out.";
    private static final String OUTPUT_TIP =
            "Folder where Detect creates a new transients_<date>_<time> folder with the report. Leave blank to create it"
            + " inside the source folder.";
    private static final String OUTPUT_INFO =
            "Each Detect writes a new folder named transients_&lt;date&gt;_&lt;time&gt; with the HTML report, transients.json,"
            + " event pictures and suggested_excluded_areas.json. Nothing is overwritten.<br><br>Leave this blank to"
            + " create that folder inside the source folder, or choose a folder to create it inside. Cancelling or a"
            + " failure removes only the folder the run created.";
    private static final String AUTOTUNE_TIP =
            "Search the whole night once and choose the thresholds of every profile from its clear frames.";
    private static final String AUTOTUNE_INFO =
            "Auto-Tune searches all the frames and measures how often noise alone looks like an event. From that it picks a"
            + " threshold for streaks, streak tracks, dotted trails and point flashes so that false alarms stay near a"
            + " target: Low 0.25, Medium 1, High 3 and Maximum 10 events per hour.<br><br>It takes a while on a long"
            + " night. Its results are saved beside the frames, together with what it found, so <b>Detect</b> only has to"
            + " write the report and you can try another profile without searching again. Choosing the folder again shows"
            + " them.<br><br>A profile needs enough clear sky to confirm its target (three hours for Medium). With less,"
            + " Auto-Tune only raises a threshold when the false alarms clearly exceed the target; <b>Measurements\u2026</b>"
            + " says which.<br><br>Run it again after changing the frames, the excluded areas, the minimum streak length"
            + " or the settings for dots. Until then Detect searches the frames itself.";
    private static final String LEVEL_TIP =
            "The profile whose thresholds are used when Auto-Tune has finished; you can take another one from the table"
            + " afterwards. Low is strictest (fewest false alarms); Maximum is most sensitive (most findings to review).";
    private static final String SENSITIVITY_TIP =
            "While tuning, also put artificial meteors, satellite tracks and point flashes into clear frames and count how"
            + " many are found. Adds about 10 minutes.";
    private static final String SENSITIVITY_INFO =
            "SpacePixels places 50 synthetic meteors, satellite tracks and point flashes at each of six brightness levels"
            + " on clean frames and checks how many its detector recovers. The report gives recovered fractions with"
            + " 90 % confidence intervals at each brightness, for the profile applied after the run.<br><br>It never changes the thresholds or the detected"
            + " events. When memory is tight, fewer clean blocks are used or sensitivity is skipped and the report says"
            + " so.";
    private static final String REVIEW_AREAS = "Review suggested areas…";
    private static final String EXCLUDE_TIP =
            "Optional file of rectangles to ignore during detection. Draw them on a frame, or choose a reviewed"
            + " suggested_excluded_areas.json from an earlier run.";
    private static final String EXCLUDE_INFO =
            "Excluded areas are not searched for events. <b>Draw\u2026</b> shows a frame of the source folder, on which"
            + " you drag rectangles over trees, roofs or lamps; they may overlap. Areas suggested by the newest report"
            + " are shown there as dashed boxes: click one to leave it out, or accept all of them. The areas are saved as "
            + FixedCameraExclusionsDialog.FILE_NAME + " in the source folder. They belong to that folder: choosing it again"
            + " loads them, and another folder has its own."
            + "<br><br>The file holds rectangles {x, y, width, height} for the frame size; the report's"
            + " suggested_excluded_areas.json uses the same format and can be opened and changed the same way. Draw the"
            + " areas before running Auto-Tune, so that it measures the same sky."
            + "<br><br>Suggested areas mark places where false alarms keep coming back. Nothing is searched in an area that"
            + " is left out, so each says how many findings of the last report it removes and which clear trails it"
            + " would have hidden.<br><br>If the file's frame size differs from the frames, the run is"
            + " refused (for camera RAW the exact check runs after decoding).";
    private static final String SIRIL_TIP =
            "Only needed for camera RAW files: the siril-cli program that converts them.";
    private static final String SIRIL_INFO =
            "Siril decodes camera RAW files (CR2, CR3, NEF, NRW, ARW, DNG, ORF, RW2, PEF, RAF, SRW) into a private"
            + " half-size monochrome cache inside the output folder. The original files are not changed.<br><br>Without"
            + " a path, RAW files are skipped and only standard images are analysed; when only RAW files remain, the run"
            + " is refused. The path is saved as the application's Siril path when you run.";
    private static final String RAW_NOTE =
            "Only needed if your pictures are camera RAW files, such as CR2, NEF or ARW.";
    private static final String SAVE_TIP =
            "Keep the frames Siril converts in a prepared_<date>_<time> folder inside the source folder. Auto-Tune and"
            + " Detect both need them; without this, Siril converts the files for each.";
    private static final String SAVE_INFO =
            "Decoding camera RAW with Siril can take longer than the analysis itself, and both Auto-Tune and the pictures"
            + " in the report need the decoded frames. With this option the decoded"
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
            + " it crosses. Dots that only join a track, and detections below the thresholds, do not count.<br><br>A frame with more events than this reports none of them and is listed as"
            + " having too many events. So many events in one frame usually come from the frame itself, such as cloud,"
            + " twilight, a passing light, a knocked tripod or, with point flashes on, stars flickering under haze."
            + " Real frames rarely have more than a few events, but a satellite train or a meteor outburst can have"
            + " 10 to 20, so keep the limit well above that. Default 50.";
    private static final String MIN_LENGTH_TIP = "Shortest single-frame streak or streak track reported, in pixels.";
    private static final String MIN_LENGTH_INFO =
            "Streaks and streak tracks shorter than this many pixels are not reported. Default 15 px.";
    private static final String POINT_TARGET_TIP =
            "Target false point-flash detections per hour for the next Auto-Tune; 0 uses each profile's own target.";
    private static final String POINT_TARGET_INFO =
            "When Auto-Tune runs, this replaces the point-flash false-alarm target of every profile, in events per hour."
            + " Enter 0 to use each profile's own target (Low 0.25, Medium 1, High 3, Maximum 10 events per hour).";
    private static final String SIGMA_TIP_SUFFIX =
            " Lower finds fainter events and more noise. Auto-Tune sets it; Detect uses the value shown here.";

    private final MainApplicationPanel mainPanel;
    private final ApplicationSettings applicationSettings;
    private final ApplicationStorage storage;

    private final JTextField sourceField = new JTextField(36);
    private final JTextField outputField = new JTextField(36);
    private final JTextField excludeField = new JTextField(36);
    private final JTextField sirilField = new JTextField(36);
    private final FixedCameraTuneView tuneView = new FixedCameraTuneView(this::useThresholds);
    /** The user's own thresholds while those of the folder's Auto-Tune are in the fields; null otherwise. */
    private CameraSettings ownThresholds;
    /** The profile last taken from the folder's Auto-Tune, also after one of its thresholds was changed. */
    private AutoTuneProfile applied;
    /** The next folder check that finds Auto-Tune results puts the thresholds of the profile in the box in the fields. */
    private boolean tunePending = true;
    private final JComboBox<AutoTuneProfile> levelBox = new JComboBox<>();
    private final JCheckBox sensitivityBox = new JCheckBox("Measure detection sensitivity (+~10 min)");
    private final JCheckBox saveFramesBox = new JCheckBox("Keep the converted frames (Auto-Tune and Detect both need them)");
    private final JLabel levelLabel = new JLabel("Apply after run:");
    private final JPanel savePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(2), 0));
    private final JLabel rawLabel = new JLabel(" ");
    private final JLabel checkLabel = new JLabel(" ");
    /** What differs from the defaults; a long list is cut off here and complete in the tooltip. */
    private final JLabel customLabel = new JLabel(" ") {
        @Override public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            size.width = Math.min(size.width, UiStyle.space(420));
            return size;
        }
    };
    private final JButton moreButton = new JButton("More settings \u25be");
    private final JPanel morePanel = new JPanel();
    private final JCheckBox streaksBox = new JCheckBox("Streaks");
    private final JCheckBox tracksBox = new JCheckBox("Streak tracks");
    private final JCheckBox dottedBox = new JCheckBox("Dotted trails");
    private final JCheckBox pointsBox = new JCheckBox("Point flashes");
    private final JCheckBox chanceBox = new JCheckBox("Chance test for dots");
    private final JSpinner streakSigma = decimal(6.0, 0.5, 100.0, 0.5);
    private final JSpinner trackSigma = decimal(6.0, 0.5, 100.0, 0.5);
    private final JSpinner dottedSigma = decimal(6.0, 0.5, 100.0, 0.5);
    private final JSpinner pointSigma = decimal(15.0, 0.5, 100.0, 0.5);
    private final JSpinner minDots = whole(3, TransientRequest.MIN_DOTS_LOWEST, TransientRequest.MIN_DOTS_HIGHEST);
    private final JSpinner maxEvents = whole(50, 1, TransientRequest.MAX_EVENTS_HIGHEST);
    private final JSpinner minLength = decimal(15.0, 1.0, 10000.0, 1.0);
    private final JSpinner pointTarget = decimal(0.0, 0.0, 1000.0, 0.25);
    /** Every number with its slider and unit, by the name an error message gives it. */
    private final Map<String, SettingsGroup.NumberRow> numbers = new LinkedHashMap<>();
    private final JButton tuneButton = new JButton("Run Auto-Tune");
    private final JButton runButton = new JButton("Detect");
    /** Says which thresholds Detect uses, and why it searches the frames again when it does. */
    private final WrappingHelpLabel detectNote = new WrappingHelpLabel(" ", 600).fillParentWidth();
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
    /** Source folder text the current facts were probed for, so a new folder clears the choices made for the last one. */
    private String probedSource = "";
    /** The next folder check looks for the areas saved with the source folder and puts their file in the field. */
    private boolean areasPending;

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
        super(owner, "Meteor Watch", ModalityType.APPLICATION_MODAL);
        this.mainPanel = mainPanel;
        this.applicationSettings = applicationSettings;
        this.storage = storage;
        this.prefs = prefs;
        this.folderProbe = folderProbe;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        buildForm();
        getRootPane().registerKeyboardAction(e -> { rememberState(); dispose(); },
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

        checkLabel.setName("fixedCamera.check");
        customLabel.setName("fixedCamera.custom");
        runButton.setName("fixedCamera.run");
        tuneButton.setName("fixedCamera.tune");
        detectNote.setName("fixedCamera.detectNote");
        checkTimer = new Timer(300, e -> startFolderCheck());
        checkTimer.setRepeats(false);
        onChange(sourceField, this::fieldsChanged);
        onChange(sirilField, this::fieldsChanged);
        onChange(excludeField, () -> {
            // A file chosen or cleared by hand counts, not the one saved with the folder.
            if (!loading) areasPending = false;
            fieldsChanged();
        });
        for (JCheckBox box : new JCheckBox[]{sensitivityBox, saveFramesBox, streaksBox, tracksBox,
                dottedBox, pointsBox, chanceBox}) {
            box.addActionListener(e -> settingsChanged());
        }
        useLargestSetBox.addActionListener(e -> settingsChanged());
        for (SettingsGroup.NumberRow number : numbers.values()) number.spinner().addChangeListener(e -> settingsChanged());
        resetButton.addActionListener(e -> {
            applySettings(usualSettings());
            pointTarget.setValue(0.0);
            for (SettingsGroup.NumberRow number : numbers.values()) {
                // A value that was the default already does not replace a text that is not a number.
                ((JSpinner.DefaultEditor) number.spinner().getEditor()).getTextField().setValue(number.spinner().getValue());
            }
            settingsChanged();
        });
        loadState();
        loading = false;
        startFolderCheck();
        updateCustomSummary();
        updateEnabled();
        pack();
        WindowSizing.install(this, 640, 420);
        setLocationRelativeTo(owner);
    }

    /** Calls the action after every change of the field's text. */
    private static void onChange(JTextField field, Runnable action) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { action.run(); }
            @Override public void removeUpdate(DocumentEvent e) { action.run(); }
            @Override public void changedUpdate(DocumentEvent e) { action.run(); }
        });
    }

    static void open(JFrame owner, MainApplicationPanel mainPanel, ApplicationSettings applicationSettings,
                     ApplicationStorage storage) {
        open(owner, mainPanel, applicationSettings, storage, null);
    }

    /** Opens the window, after a run with the choices made for it. */
    private static void open(JFrame owner, MainApplicationPanel mainPanel, ApplicationSettings applicationSettings,
                             ApplicationStorage storage, Choices choices) {
        if (mainPanel != null && mainPanel.isUiLocked()) {
            JOptionPane.showMessageDialog(owner, "Wait until the current task has finished then try again.",
                    "Meteor Watch", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        FixedCameraTransientsDialog dialog = new FixedCameraTransientsDialog(owner, mainPanel, applicationSettings, storage);
        if (choices != null) dialog.restore(choices);
        dialog.setVisible(true);
    }

    /**
     * What a run was started with, to open the window with it again. The folders and the settings are remembered by
     * then; the rest is not, or belongs to the run.
     *
     * @param tuned the thresholds are from the folder's Auto-Tune, not the user's own
     * @param applied the profile they were taken from, or null
     * @param newResults Auto-Tune has finished, and the profile in the box is to be applied
     */
    record Choices(FixedCameraTransientsConfig config, boolean tuned, AutoTuneProfile applied, boolean newResults) {
        Choices withExcludeFile(File file) {
            return new Choices(config.withExcludeFile(file), tuned, applied, newResults);
        }

        Choices withNewResults() {
            return new Choices(config, tuned, applied, true);
        }
    }

    /** Puts a run's choices back in a window that has just been made from the remembered ones. */
    void restore(Choices choices) {
        showAreas(choices.config.excludeFile);
        loading = true;
        useLargestSetBox.setSelected(choices.config.useLargestSet);
        if (choices.tuned && !choices.newResults) {
            ownThresholds = currentSettings();
            applied = choices.applied;
            tunePending = false;
            applySettings(choices.config.settings);
        }
        loading = false;
        rememberAreas();
        startFolderCheck();
        updateCustomSummary();
        updateEnabled();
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

    /** A number with decimals; text that is not a number in its range is marked instead of silently put back. */
    private JSpinner decimal(double value, double minimum, double maximum, double step) {
        JSpinner spinner = UiStyle.spinner(new DecimalSpinnerModel(value, minimum, maximum, step));
        spinner.setEditor(new CheckedNumberEditor(spinner, step == Math.rint(step) ? "#0" : "#0.0", this::settingsChanged));
        return spinner;
    }

    /** A whole number, checked as {@link #decimal} is. */
    private JSpinner whole(int value, int minimum, int maximum) {
        JSpinner spinner = UiStyle.spinner(new SpinnerNumberModel(value, minimum, maximum, 1));
        spinner.setEditor(new CheckedNumberEditor(spinner, "#0", this::settingsChanged));
        return spinner;
    }

    private static boolean hasText(JTextField field) {
        return !field.getText().trim().isEmpty();
    }

    /**
     * What the window is for, then a group for each step and one for camera RAW, the other settings in groups that More
     * settings unfolds, and the result of the folder check beside the buttons, where it stays in view while the form
     * scrolls.
     */
    private void buildForm() {
        JPanel intro = SettingsGroup.line(new BorderLayout());
        intro.add(new WrappingHelpLabel(INTRO, 640).fillParentWidth());

        SettingsGroup frames = new SettingsGroup("1. Pictures");
        pathRow(frames, "Source folder", "source", sourceField, "Choose fixed-camera source folder", true, SOURCE_TIP, SOURCE_INFO);
        JButton draw = new JButton("Draw\u2026");
        draw.setName("fixedCamera.drawExclusions");
        draw.setToolTipText("Open a frame of the source folder and draw the areas to leave out on it.");
        draw.addActionListener(e -> exclusionsDrawing().setVisible(true));
        pathRow(frames, "Exclusions file", "exclude", excludeField, "Choose excluded areas JSON", false, EXCLUDE_TIP,
                EXCLUDE_INFO, draw);
        excludeField.putClientProperty("JTextField.placeholderText", "None: the whole frame is searched");

        SettingsGroup raw = new SettingsGroup("Camera RAW files");
        raw.wide(new WrappingHelpLabel(RAW_NOTE, 600).fillParentWidth());
        pathRow(raw, "Siril path", "siril", sirilField, "Choose siril-cli executable", false, SIRIL_TIP, SIRIL_INFO);
        sirilField.putClientProperty("JTextField.placeholderText", "Without Siril, camera RAW files are skipped");
        rawLabel.setToolTipText("Camera RAW files found in the source folder and whether Siril will decode them.");
        raw.wide(rawLabel);
        saveFramesBox.setName("fixedCamera.saveConvertedFrames");
        saveFramesBox.setToolTipText(SAVE_TIP);
        savePanel.setVisible(false);
        savePanel.add(saveFramesBox);
        savePanel.add(infoIcon("fixedCamera.info.saveConvertedFrames", "Save converted RAW frames", SAVE_TIP, SAVE_INFO));
        raw.wide(savePanel);

        SettingsGroup tuning = new SettingsGroup("2. Auto-Tune");
        tuning.wide(tuningRow());
        tuning.wide(tuneView);
        levelBox.addActionListener(e -> {
            if (!loading && tuneView.isShowingResults()) tuneView.selectProfile((AutoTuneProfile) levelBox.getSelectedItem());
        });

        SettingsGroup detect = new SettingsGroup("3. Detect");
        detect.wide(detectNote);
        pathRow(detect, "Output folder", "output", outputField, "Choose output folder", true, OUTPUT_TIP, OUTPUT_INFO);
        outputField.putClientProperty("JTextField.placeholderText", "A new folder inside the source folder");

        moreButton.setToolTipText("Show or hide the detection kinds, thresholds, dots in a dotted trail, minimum streak"
                + " length, point-flash target and most events in a frame.");
        moreButton.addActionListener(e -> {
            boolean show = !morePanel.isVisible();
            showMore(show);
            prefs.putBoolean("fixedCamera.moreOpen", show);
            packOnScreen();
        });
        resetButton.setToolTipText("Put the detection kinds, thresholds, dots in a dotted trail, chance test, minimum"
                + " streak length, point-flash target and most events in a frame back to their defaults. The thresholds go"
                + " back to those of the Auto-Tune profile in use.");
        JPanel more = new JPanel(new BorderLayout(UiStyle.space(10), 0));
        more.add(moreButton, BorderLayout.WEST);
        more.add(customLabel, BorderLayout.CENTER);
        more.add(resetButton, BorderLayout.EAST);
        detect.wide(more);
        buildMorePanel();

        JPanel form = new WidthTrackingPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setBorder(new EmptyBorder(UiStyle.space(12), UiStyle.space(12), UiStyle.space(8), UiStyle.space(12)));
        for (JComponent part : new JComponent[]{intro, frames, raw, tuning, detect, morePanel}) {
            if (form.getComponentCount() > 0) form.add(Box.createVerticalStrut(UiStyle.space(8)));
            form.add(part);
        }
        add(WindowSizing.form(form), BorderLayout.CENTER);
        add(bottomBar(), BorderLayout.SOUTH);
    }

    /** The folder check's result, with the choice it offers for a mixed folder, and the buttons. */
    private JPanel bottomBar() {
        useLargestSetBox.setName("fixedCamera.useLargestSet");
        useLargestSetBox.setToolTipText("Run on the largest set of frames only; the other frames stay in the folder and are skipped.");
        largestSetPanel.add(useLargestSetBox);
        largestSetPanel.setVisible(false);
        JPanel status = new JPanel();
        status.setLayout(new BoxLayout(status, BoxLayout.Y_AXIS));
        for (JComponent part : new JComponent[]{checkLabel, largestSetPanel}) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            status.add(part);
        }
        JButton cancel = new JButton("Close");
        cancel.setToolTipText("Close the window; its settings are remembered.");
        cancel.addActionListener(e -> { rememberState(); dispose(); });
        runButton.setToolTipText("Write a report with the thresholds in use, in a new transients_<date>_<time> folder.");
        runButton.addActionListener(e -> run(false));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, UiStyle.space(8), 0));
        buttons.add(cancel);
        buttons.add(runButton);
        JPanel atBottom = new JPanel(new BorderLayout());
        atBottom.add(buttons, BorderLayout.SOUTH);
        JPanel bar = new JPanel(new BorderLayout(UiStyle.space(12), 0));
        bar.setBorder(new EmptyBorder(UiStyle.space(8), UiStyle.space(16), UiStyle.space(10), UiStyle.space(6)));
        bar.add(status, BorderLayout.CENTER);
        bar.add(atBottom, BorderLayout.EAST);
        return bar;
    }

    /** The profile to apply, the button that runs Auto-Tune, and the sensitivity check, on one line while it fits. */
    private JPanel tuningRow() {
        for (AutoTuneProfile p : AutoTuneProfile.values()) levelBox.addItem(p);
        levelBox.setName("fixedCamera.level");
        levelBox.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                    boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, value instanceof AutoTuneProfile p ? p.displayName() : value,
                        index, selected, focus);
            }
        });
        UiStyle.inputWidth(levelBox, 100);
        levelLabel.setLabelFor(levelBox);
        levelLabel.setToolTipText(LEVEL_TIP);
        levelBox.setToolTipText(LEVEL_TIP);
        tuneButton.setToolTipText(AUTOTUNE_TIP);
        tuneButton.addActionListener(e -> run(true));
        sensitivityBox.setToolTipText(SENSITIVITY_TIP);
        JPanel autoTune = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), 0));
        autoTune.add(levelLabel);
        autoTune.add(levelBox);
        autoTune.add(tuneButton);
        autoTune.add(infoIcon("fixedCamera.info.autoTune", "Auto-Tune", AUTOTUNE_TIP, AUTOTUNE_INFO));
        JPanel sensitivity = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), 0));
        sensitivity.add(sensitivityBox);
        sensitivity.add(infoIcon("fixedCamera.info.sensitivity", "Measure detection sensitivity", SENSITIVITY_TIP,
                SENSITIVITY_INFO));
        JPanel row = new WidthFollowingPanel();
        row.setLayout(new WrapLayout(FlowLayout.LEFT, 0, 0));
        row.add(autoTune);
        row.add(Box.createHorizontalStrut(UiStyle.space(20)));
        row.add(sensitivity);
        return row;
    }

    /** A file or folder row with its explanation, Browse and any further buttons. */
    private void pathRow(SettingsGroup group, String title, String name, JTextField field, String chooserTitle,
                         boolean directories, String tooltip, String detailHtml, JButton... further) {
        JButton browse = new JButton("Browse\u2026");
        browse.setToolTipText(tooltip);
        browse.addActionListener(event -> {
            File start = hasText(field) ? new File(field.getText().trim()) : null;
            JFileChooser chooser = WindowSizing.fileChooser(start);
            chooser.setDialogTitle(chooserTitle);
            if (directories) chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                field.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        JLabel label = new JLabel(title);
        label.setToolTipText(tooltip);
        field.setToolTipText(tooltip);
        field.setName("fixedCamera." + name);
        JButton[] buttons = new JButton[further.length + 1];
        buttons[0] = browse;
        System.arraycopy(further, 0, buttons, 1, further.length);
        group.path(label, infoIcon("fixedCamera.info." + name, title, tooltip, detailHtml), field, buttons);
    }

    /** The window that draws excluded areas on the source folder's frames and puts their file in the field. */
    FixedCameraExclusionsDialog exclusionsDrawing() {
        followSource();
        FixedCameraTransientsConfig config = currentConfig();
        File source = config.sourceFolder != null && config.sourceFolder.isDirectory() ? config.sourceFolder : null;
        return new FixedCameraExclusionsDialog(this, source, config.excludeFile, config.sirilPath,
                file -> {
                    String path = file == null ? "" : file.getAbsolutePath();
                    // The same file may hold other areas now, which the folder check has to read again.
                    if (path.equals(excludeField.getText())) fieldsChanged();
                    else excludeField.setText(path);
                    // Now, as this window may be closed without Cancel or Run.
                    rememberAreas();
                }, TransientSuggestions.ofNewestReport(source, config.outputFolder));
    }

    /** One group per kind of event, two abreast, with each kind's own settings. */
    private void buildMorePanel() {
        String sigma = "Threshold in units of the frame's sky noise." + SIGMA_TIP_SUFFIX;
        SettingsGroup lines = new SettingsGroup("Streaks and tracks");
        kindRow(lines, streaksBox, "streaks", STREAKS_TIP, STREAKS_INFO, streakSigma, sigma);
        kindRow(lines, tracksBox, "tracks", TRACKS_TIP, TRACKS_INFO, trackSigma, sigma);
        numberRow(lines, "Minimum streak length", "minLength", MIN_LENGTH_TIP, MIN_LENGTH_INFO, minLength, "px", 1, 100);
        lines.finish();

        SettingsGroup dotted = new SettingsGroup("Dotted trails");
        kindRow(dotted, dottedBox, "dotted", DOTTED_TIP, DOTTED_INFO, dottedSigma, sigma);
        numberRow(dotted, "Dots in a dotted trail", "minDots", MIN_DOTS_TIP, MIN_DOTS_INFO, minDots, "dots", 3, 20);
        chanceBox.setName("fixedCamera.chanceTest");
        chanceBox.setToolTipText(CHANCE_TIP);
        JPanel chance = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        chance.add(chanceBox);
        chance.add(infoIcon("fixedCamera.info.chanceTest", "Chance test for dots", CHANCE_TIP, CHANCE_INFO));
        dotted.wide(chance);
        dotted.finish();

        SettingsGroup points = new SettingsGroup("Point flashes");
        kindRow(points, pointsBox, "points", POINTS_TIP, POINTS_INFO, pointSigma, sigma);
        numberRow(points, "Auto-Tune target (0 = profile)", "pointTarget", POINT_TARGET_TIP, POINT_TARGET_INFO,
                pointTarget, "per hour", 0, 10);
        points.finish();

        SettingsGroup broken = new SettingsGroup("Broken frames");
        numberRow(broken, "Most events in a frame", "maxEvents", MAX_EVENTS_TIP, MAX_EVENTS_INFO, maxEvents, "events",
                1, 200);
        broken.finish();

        morePanel.setLayout(new BoxLayout(morePanel, BoxLayout.Y_AXIS));
        morePanel.setAlignmentX(LEFT_ALIGNMENT);
        JLabel note = new JLabel("Auto-Tune chooses the thresholds (\u03c3). Detect uses the values shown here, also those you change.");
        note.setForeground(UiStyle.helpColor());
        note.setAlignmentX(LEFT_ALIGNMENT);
        morePanel.add(note);
        morePanel.add(Box.createVerticalStrut(UiStyle.space(8)));
        morePanel.add(SettingsGroup.inPairs(lines, dotted, points, broken));
    }

    /** A kind of event: the box that switches it on, and its threshold. */
    private void kindRow(SettingsGroup group, JCheckBox box, String name, String tip, String info, JSpinner sigma,
                         String sigmaTip) {
        box.setToolTipText(tip);
        addNumber(group, box, box.getText() + " threshold", name, name + "Sigma", tip, info, sigma, sigmaTip, "\u03c3",
                3, 30);
    }

    private void numberRow(SettingsGroup group, String title, String name, String tip, String info, JSpinner spinner,
                           String unit, double low, double high) {
        JLabel label = new JLabel(title);
        label.setToolTipText(tip);
        addNumber(group, label, title, name, name, tip, info, spinner, tip, unit, low, high);
    }

    /** Adds a number with a slider over its usual values, from low to high; the field takes the others too. */
    private void addNumber(SettingsGroup group, JComponent rowName, String title, String infoName, String name,
                           String tip, String info, JSpinner spinner, String numberTip, String unit, double low,
                           double high) {
        JSlider slider = SpinnerSlider.create(spinner, title, low, high, () -> { });
        slider.setToolTipText(numberTip);
        setTip(spinner, numberTip);
        spinner.setName("fixedCamera." + name);
        slider.setName("fixedCamera." + name + ".slider");
        spinner.getAccessibleContext().setAccessibleName(title);
        JButton icon = infoIcon("fixedCamera.info." + infoName, title, tip, info);
        numbers.put(title, group.number(rowName, icon, spinner, unit, slider));
    }

    private void showMore(boolean show) {
        morePanel.setVisible(show);
        moreButton.setText(show ? "Hide more settings \u25b4" : "More settings \u25be");
    }

    /** Fits the window to its content again, keeping a width the user gave it, and keeps it on the screen. */
    private void packOnScreen() {
        int width = getWidth();
        Dimension before = getSize();
        // The minimum was measured for the content before the change and would keep the window too high.
        Dimension minimum = getMinimumSize();
        setMinimumSize(null);
        pack();
        sizeOnScreen(Math.max(width, getWidth()), getHeight());
        // A new size measures the minimum again; the same size does not.
        if (getSize().equals(before)) setMinimumSize(minimum);
    }

    private void sizeOnScreen(int width, int height) {
        Rectangle usable = WindowSizing.usableBounds(this);
        setSize(Math.min(width, usable.width), Math.min(height, usable.height));
        setLocation(Math.max(usable.x, Math.min(getX(), usable.x + usable.width - getWidth())),
                Math.max(usable.y, Math.min(getY(), usable.y + usable.height - getHeight())));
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

    private void loadState() {
        sourceField.setText(prefs.get("fixedCamera.source", ""));
        outputField.setText(prefs.get("fixedCamera.output", ""));
        excludeField.setText(rememberedAreas(sourceField.getText()));
        savedSirilPath = applicationSettings == null ? "" : applicationSettings.getConfig().sirilExecutablePath;
        sirilField.setText(savedSirilPath == null ? "" : savedSirilPath);
        AutoTuneProfile level = FixedCameraTransientsConfig.DEFAULT_LEVEL;
        String savedLevel = prefs.get("fixedCamera.level", level.name());
        for (AutoTuneProfile p : AutoTuneProfile.values()) if (p.name().equals(savedLevel)) level = p;
        levelBox.setSelectedItem(level);
        sensitivityBox.setSelected(prefs.getBoolean("fixedCamera.sensitivity", true));
        saveFramesBox.setSelected(prefs.getBoolean("fixedCamera.saveConvertedFrames", true));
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
        showMore(prefs.getBoolean("fixedCamera.moreOpen", false));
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

    /**
     * The exclusions file last used for this source folder, or blank when the last one was for another folder. The file
     * saved with the folder is left to the folder check, which finds it when it still holds areas.
     */
    private String rememberedAreas(String source) {
        String file = prefs.get("fixedCamera.exclude", "");
        File folder = new File(source);
        boolean own = new File(folder, FixedCameraExclusionsDialog.FILE_NAME).equals(new File(file));
        return own || !folder.equals(new File(prefs.get("fixedCamera.excludeSource", ""))) ? "" : file;
    }

    /** Remembers the exclusions file together with the source folder it is for. */
    private void rememberAreas() {
        followSource();
        prefs.put("fixedCamera.exclude", excludeField.getText().trim());
        prefs.put("fixedCamera.excludeSource", sourceField.getText().trim());
    }

    private void rememberState() {
        prefs.put("fixedCamera.source", sourceField.getText().trim());
        prefs.put("fixedCamera.output", outputField.getText().trim());
        rememberAreas();
        prefs.put("fixedCamera.level", levelBox.getSelectedItem() == null ? FixedCameraTransientsConfig.DEFAULT_LEVEL.name()
                : ((AutoTuneProfile) levelBox.getSelectedItem()).name());
        prefs.putBoolean("fixedCamera.sensitivity", sensitivityBox.isSelected());
        prefs.putBoolean("fixedCamera.saveConvertedFrames", saveFramesBox.isSelected());
        prefs.putBoolean("fixedCamera.streaks", streaksBox.isSelected());
        prefs.putBoolean("fixedCamera.tracks", tracksBox.isSelected());
        prefs.putBoolean("fixedCamera.dotted", dottedBox.isSelected());
        prefs.putBoolean("fixedCamera.points", pointsBox.isSelected());
        // The thresholds of a folder's Auto-Tune belong to that folder.
        if (ownThresholds == null) {
            prefs.put("fixedCamera.streakSigma", String.valueOf(((Number) streakSigma.getValue()).doubleValue()));
            prefs.put("fixedCamera.trackSigma", String.valueOf(((Number) trackSigma.getValue()).doubleValue()));
            prefs.put("fixedCamera.dottedSigma", String.valueOf(((Number) dottedSigma.getValue()).doubleValue()));
            prefs.put("fixedCamera.pointSigma", String.valueOf(((Number) pointSigma.getValue()).doubleValue()));
        }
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
                true, level, target > 0 ? target : null, sensitivityBox.isSelected(),
                useLargestSetBox.isSelected(), saveFramesBox.isSelected());
    }

    private void fieldsChanged() {
        if (loading) return;
        updateEnabled();
        // Invalidate any folder check in flight and show the waiting state until the new one ends.
        checkGeneration++;
        awaitingFolderCheck = true;
        lastFacts = null;
        updateCustomSummary();
        showCheckingState();
        checkTimer.restart();
    }

    private void settingsChanged() {
        if (loading) return;
        updateCustomSummary();
        updateEnabled();
        if (awaitingFolderCheck || lastFacts == null) return;
        applyCheck(currentConfig().check(lastFacts));
    }

    /** Switches off what the choices make unused, so that it is plain which settings the next run takes. */
    private void updateEnabled() {
        boolean tracks = tracksBox.isSelected(), dotted = dottedBox.isSelected();
        Map<JSpinner, Boolean> used = Map.of(streakSigma, streaksBox.isSelected(), trackSigma, tracks,
                dottedSigma, dotted, pointSigma, pointsBox.isSelected(), minLength, streaksBox.isSelected() || tracks,
                minDots, dotted, pointTarget, pointsBox.isSelected(), maxEvents, true);
        for (SettingsGroup.NumberRow number : numbers.values()) number.setEnabled(used.get(number.spinner()));
        chanceBox.setEnabled(dotted || tracks);
        resetButton.setEnabled(!customLabel.getText().isBlank() || numberProblem() != null);
    }

    /** Names the first number in use whose text is not a value, or returns null; the field is marked too. */
    private String numberProblem() {
        for (Map.Entry<String, SettingsGroup.NumberRow> number : numbers.entrySet()) {
            JSpinner spinner = number.getValue().spinner();
            if (spinner.isEnabled() && spinner.getEditor() instanceof CheckedNumberEditor editor && !editor.isTextValid()) {
                return number.getKey() + ": " + editor.expected() + ".";
            }
        }
        return null;
    }

    /** Shows the waiting state while the folder check runs off the event thread. */
    private void showCheckingState() {
        rawLabel.setText(" ");
        rawLabel.setVisible(false);
        showLargestSetChoice(false);
        checkLabel.setText("Checking frames\u2026");
        checkLabel.setForeground(UiStyle.helpColor());
        runButton.setEnabled(false);
        tuneButton.setEnabled(false);
        tuneView.clear();
        detectNote.setHtml(" ");
    }

    /** Shows or hides the mixed-folder suggestion row, resizing a packed dialog when it changes. */
    private void showLargestSetChoice(boolean show) {
        boolean changed = largestSetPanel.isVisible() != show;
        largestSetPanel.setVisible(show);
        if (!changed) return;
        if (isDisplayable()) packOnScreen();
        else if (largestSetPanel.getParent() != null) largestSetPanel.getParent().revalidate();
    }

    /** Drops the choices made for the last source folder when another one was entered; its own areas are looked for. */
    private void followSource() {
        String source = sourceField.getText().trim();
        if (source.equals(probedSource)) return;
        // A file chosen while no folder was entered is meant for this one.
        boolean keepAreas = probedSource.isEmpty() && hasText(excludeField);
        probedSource = source;
        useLargestSetBox.setSelected(false);
        leaveTune();
        tunePending = true;
        if (keepAreas) return;
        showAreas(null);
        areasPending = true;
    }

    /** Puts an exclusions file in the field, or none for null, without starting a folder check. */
    private void showAreas(File file) {
        boolean before = loading;
        loading = true;
        excludeField.setText(file == null ? "" : file.getAbsolutePath());
        loading = before;
        areasPending = false;
    }

    /** Starts a background folder check; settings changes reuse its result. */
    private void startFolderCheck() {
        checkTimer.stop();
        if (folderWorker != null && !folderWorker.isDone()) folderWorker.cancel(false);
        final int generation = ++checkGeneration;
        followSource();
        final boolean findAreas = areasPending;
        final FixedCameraTransientsConfig snapshot = currentConfig();
        awaitingFolderCheck = true;
        lastFacts = null;
        showCheckingState();
        folderWorker = new SwingWorker<FixedCameraTransientsConfig.FolderFacts, Void>() {
            @Override protected FixedCameraTransientsConfig.FolderFacts doInBackground() {
                FixedCameraTransientsConfig config = findAreas
                        ? snapshot.withExcludeFile(FixedCameraTransientsConfig.ownAreas(snapshot.sourceFolder)) : snapshot;
                FixedCameraTransientsConfig.FolderFacts facts;
                try {
                    facts = folderProbe.apply(config);
                } catch (RuntimeException failure) {
                    facts = FixedCameraTransientsConfig.failed("Could not check the source folder: "
                            + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
                }
                facts.excludeFile = config.excludeFile;
                return facts;
            }

            @Override protected void done() {
                if (generation != checkGeneration || isCancelled()) return;
                FixedCameraTransientsConfig.FolderFacts facts;
                try {
                    facts = get();
                    if (findAreas) showAreas(facts.excludeFile);
                } catch (java.util.concurrent.CancellationException cancelled) {
                    return;
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    facts = FixedCameraTransientsConfig.failed("Could not check the source folder: "
                            + (cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage()));
                }
                awaitingFolderCheck = false;
                lastFacts = facts;
                followTune();
                applyCheck(currentConfig().check(facts));
            }
        };
        folderWorker.execute();
    }

    private void applyCheck(FixedCameraTransientsConfig.Check check) {
        if (check.rawFilesPresent) {
            rawLabel.setText(UiStyle.htmlWrappedTo(620, esc(check.rawMessage)));
            rawLabel.setForeground(check.rawWillSkip ? UiStyle.warningColor() : UiStyle.helpColor());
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
        showTune(check);
        String error = check.errors.isEmpty() ? numberProblem() : check.errors.get(0);
        String warning = null;
        for (String w : check.warnings) if (!w.equals(check.rawMessage)) { warning = w; break; }
        if (error != null) {
            showError(error);
        } else if (warning != null) {
            checkLabel.setText(UiStyle.htmlWrappedTo(480, esc(warning)));
            checkLabel.setForeground(UiStyle.warningColor());
        } else {
            checkLabel.setText(" ");
        }
        runButton.setEnabled(error == null);
        tuneButton.setEnabled(error == null);
        growToContent();
    }

    /** Makes room for lines the folder check added, such as those for camera RAW; never makes the window smaller. */
    private void growToContent() {
        if (!isDisplayable()) return;
        int needed = getPreferredSize().height;
        if (needed > getHeight()) sizeOnScreen(getWidth(), needed);
    }

    private void showError(String error) {
        checkLabel.setText(UiStyle.htmlWrappedTo(480, "<b>" + esc(error) + "</b>"));
        checkLabel.setForeground(UiStyle.errorColor());
    }

    private void updateCustomSummary() {
        CameraSettings s = currentSettings(), defaults = usualSettings();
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
        customLabel.setToolTipText(sb.length() == 0 ? null : customLabel.getText());
    }

    private static String trimNumber(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) return Long.toString(Math.round(v));
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String esc(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Starts Auto-Tune, or Detect with the thresholds in the fields. */
    private void run(boolean tuning) {
        if (awaitingFolderCheck || lastFacts == null) return;
        FixedCameraTransientsConfig choices = currentConfig();
        FixedCameraTransientsConfig.Check check = choices.check(lastFacts);
        String error = check.ok() ? numberProblem() : check.errors.get(0);
        if (error != null) {
            showError(error);
            return;
        }
        FixedCameraStore.Saved saved = lastFacts.calibration.saved();
        boolean reuse = !tuning && saved != null && tuneProblem(check) == null;
        boolean reportOnly = reuse && searchReason(check) == null;
        FixedCameraTransientsConfig config = tuning ? choices.forAutoTune() : choices.forDetection(reuse ? saved : null);
        if (!reportOnly && !confirmMemory(config, check)) return;
        rememberState();
        saveSirilPathIfChanged();
        File createdDir = null, outputParent = null;
        if (!tuning) {
            outputParent = config.outputFolder != null ? config.outputFolder : config.sourceFolder;
            createdDir = createReportFolder(outputParent);
            if (createdDir == null) return;
        }
        var storage = tuning ? TransientRequest.Storage.TUNE_ONLY
                : new TransientRequest.Storage(false, reuse, reportOnly, reuse ? saved.id() : null);
        TransientRequest request = config.toRequest(createdDir, check.excludedFileNames, storage, reuse ? applied : null);
        dispose();
        startJob(new Choices(choices, ownThresholds != null, applied, false), request, createdDir, outputParent);
    }

    /** Makes the run's own folder, and the chosen one first when it does not exist; says why when it cannot. */
    private File createReportFolder(File outputParent) {
        String problem = null;
        if (!outputParent.exists() && !outputParent.mkdirs()) problem = "Could not create the output folder: " + outputParent;
        else if (!outputParent.isDirectory()) problem = "The output folder is not a folder: " + outputParent;
        else {
            try {
                return RunDirectories.create(outputParent.toPath(), "transients_").toFile();
            } catch (IOException failure) {
                problem = "Could not create the output folder: " + failure.getMessage();
            }
        }
        JOptionPane.showMessageDialog(this, problem, "Meteor Watch", JOptionPane.ERROR_MESSAGE);
        return null;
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
                memoryQuestion(check.frameWidth, check.frameHeight, needed, config.measureSensitivity, free),
                "Not enough memory", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        return choice == JOptionPane.YES_OPTION;
    }

    /** The question for too little free heap; it leaves the frame size out when no header gave one. */
    static String memoryQuestion(int width, int height, long needed, boolean sensitivity, long free) {
        String frames = width > 0 && height > 0 ? " of " + width + "x" + height + " frames" : "";
        return String.format(Locale.ROOT, "<html>Meteor Watch%s needs about %.2f GB of free heap%s, but only about %.2f GB is free.<br>"
                        + "Close an open session, blink or other job, or start SpacePixels with more memory.<br><br>Try anyway?</html>",
                frames, needed / 1e9, sensitivity ? " with sensitivity measurement" : "", free / 1e9);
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

    /** Runs the request in the background and opens this window again, or the report, when it ends. */
    private void startJob(Choices choices, TransientRequest request, File createdDir, File chosenParent) {
        FixedCameraTransientsConfig config = choices.config;
        boolean tuning = request.storage.tuneOnly();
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
                context.progress(100, tuning ? "Auto-Tune finished" : "Meteor Watch finished");
                return JobOutcome.completed(result);
            }
        };
        JobCoordinator.OutcomeHandler<TransientRunResult> handler = (handle, outcome) -> {
            if (outcome instanceof JobOutcome.Completed<TransientRunResult> completed) {
                TransientRunResult r = completed.result();
                if (tuning) {
                    if (r.storageWarning != null) JOptionPane.showMessageDialog(mainPanel, r.storageWarning,
                            "Auto-Tune finished", JOptionPane.WARNING_MESSAGE);
                    reopen(choices.withNewResults());
                    return;
                }
                rememberReport(r.reportFile);
                int main = r.mainEvents().size();
                int poor = r.poorConditionEvents().size();
                String suggested = r.suggestedAreas.isEmpty() ? ""
                        : "\n" + r.suggestedAreas.size() + " suggested exclusion area"
                        + (r.suggestedAreas.size() == 1 ? "" : "s") + ", where false alarms keep coming back.";
                String message = "Analysis finished: " + r.inventory.frames.size() + " frames, " + main
                        + " main events (" + poor + " poor-condition)." + suggested
                        + "\n\nOpen the HTML report now?";
                showFinished(new Finished(choices, message, r.reportFile, TransientSuggestions.read(r.suggestedExclusionsFile)));
                return;
            }
            // Auto-Tune made no folder here: the service removes its own.
            if (!tuning) FixedCameraOutputCleanup.removeCreatedFolder(config.sourceFolder, chosenParent, createdDir);
            if (outcome instanceof JobOutcome.Cancelled<?>) {
                JOptionPane.showMessageDialog(mainPanel, tuning ? "Auto-Tune cancelled. Nothing was changed."
                        : "Run cancelled. No report was written.", "Meteor Watch", JOptionPane.INFORMATION_MESSAGE);
            } else if (outcome instanceof JobOutcome.Failed<?> failed) {
                FailureDialog.show(mainPanel, tuning ? "Auto-Tune failed" : "Meteor Watch failed", failed.reason(), failed.cause());
            } else if (outcome instanceof JobOutcome.Declined<?> declined) {
                JOptionPane.showMessageDialog(mainPanel, declined.reason(), "Meteor Watch",
                        JOptionPane.WARNING_MESSAGE);
            }
            reopen(choices);
        };
        JobCoordinator.Admission admission = mainPanel.startFixedCameraTransients(job, handler);
        if (!admission.admitted()) {
            if (!tuning) FixedCameraOutputCleanup.removeCreatedFolder(config.sourceFolder, chosenParent, createdDir);
            JOptionPane.showMessageDialog(mainPanel, admission.refusal(), "Meteor Watch",
                    JOptionPane.WARNING_MESSAGE);
            reopen(choices);
        }
    }

    /**
     * What the message at the end of a run shows, without the run's events, which would stay in memory with it.
     *
     * @param suggestions the areas the report suggests, or null
     */
    record Finished(Choices choices, String message, File report, TransientSuggestions suggestions) { }

    /** Says that the report is written and does what is chosen. */
    void showFinished(Finished run) {
        List<String> options = new ArrayList<>(List.of("Open report"));
        if (run.suggestions != null) options.add(REVIEW_AREAS);
        options.add("Try other settings…");
        options.add("Close");
        String answer = ask(run.message, options);
        if (answer.equals("Open report")) openReport(run.report, mainPanel);
        else if (answer.equals(REVIEW_AREAS)) SwingUtilities.invokeLater(() -> reviewSuggestions(run));
        else if (answer.startsWith("Try")) reopen(run.choices);
    }

    /** Shows the message at the end of a run and returns the button that was pressed; empty when it was closed. */
    String ask(String message, List<String> options) {
        int choice = JOptionPane.showOptionDialog(mainPanel, message, "Meteor Watch finished",
                JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options.toArray(), options.get(0));
        return choice < 0 ? "" : options.get(choice);
    }

    /**
     * Offers a finished run's suggested areas on a frame. New areas open this window for another run with them; when the
     * review leaves the areas as they were, the message at the end of the run comes back.
     */
    private void reviewSuggestions(Finished run) {
        FixedCameraTransientsConfig config = run.choices.config;
        List<File> saved = new ArrayList<>(1);
        var review = new FixedCameraExclusionsDialog(mainPanel == null ? null : mainPanel.getWindowFrame(), config.sourceFolder,
                config.excludeFile, config.sirilPath, saved::add, run.suggestions);
        showReview(review);
        boolean same = saved.isEmpty()
                || !review.areasChanged() && java.util.Objects.equals(saved.get(0), config.excludeFile);
        if (same) showFinished(run);
        else reopen(run.choices.withExcludeFile(saved.get(0)));
    }

    /** Shows the review and returns when it is closed. */
    void showReview(FixedCameraExclusionsDialog review) {
        review.setVisible(true);
    }

    /** Opens the window again for another run. */
    void reopen(Choices choices) {
        SwingUtilities.invokeLater(() -> open(mainPanel.getWindowFrame(), mainPanel, applicationSettings, storage, choices));
    }

    /** The settings Reset goes back to: the defaults, with the thresholds of the Auto-Tune profile in use. */
    private CameraSettings usualSettings() {
        CameraSettings usual = new CameraSettings();
        var saved = lastFacts == null ? null : lastFacts.calibration.saved();
        if (ownThresholds != null && applied != null && saved != null) {
            FixedCameraStore.apply(usual, saved.result().profileSigmas.get(applied.name()));
        }
        return usual;
    }

    /** After a folder check: takes the thresholds of the folder's Auto-Tune, or gives the user's own back without one. */
    private void followTune() {
        var saved = lastFacts.calibration.saved();
        if (saved == null) {
            leaveTune();
            return;
        }
        if (!tunePending) return;
        tunePending = false;
        AutoTuneProfile profile = (AutoTuneProfile) levelBox.getSelectedItem();
        useThresholds(new FixedCameraTuneView.Selection(profile, saved.result().profileSigmas.get(profile.name())));
    }

    /** Puts thresholds from the folder's Auto-Tune in the fields; the user's own are kept for other folders. */
    private void useThresholds(FixedCameraTuneView.Selection choice) {
        boolean before = loading;
        loading = true;
        CameraSettings settings = currentSettings();
        if (ownThresholds == null) ownThresholds = settings.copy();
        if (choice.profile() != null) applied = choice.profile();
        FixedCameraStore.apply(settings, choice.thresholds());
        applySettings(settings);
        loading = before;
        settingsChanged();
    }

    /** Gives the user's own thresholds back when the folder, or its Auto-Tune, is left. */
    private void leaveTune() {
        applied = null;
        if (ownThresholds == null) return;
        boolean before = loading;
        loading = true;
        CameraSettings settings = currentSettings();
        FixedCameraStore.apply(settings, FixedCameraStore.thresholds(ownThresholds));
        applySettings(settings);
        ownThresholds = null;
        loading = before;
    }

    /** The applied profile while the fields still hold its thresholds, or null. */
    private AutoTuneProfile profileInUse() {
        if (applied == null || lastFacts.calibration.saved() == null) return null;
        var thresholds = lastFacts.calibration.saved().result().profileSigmas.get(applied.name());
        return thresholds.equals(FixedCameraStore.thresholds(currentSettings())) ? applied : null;
    }

    /** Why the folder's Auto-Tune results do not fit the folder or the settings any more, or null. */
    private String tuneProblem(FixedCameraTransientsConfig.Check check) {
        var inspection = lastFacts.calibration;
        if (inspection.problem() != null || inspection.saved() == null) return inspection.problem();
        return inspection.saved().mismatch(currentSettings(), check.excludedFileNames, inspection.saved().pointTarget());
    }

    /** Why Detect has to search the frames although Auto-Tune has run, as the start of a sentence; null when it need not. */
    private String searchReason(FixedCameraTransientsConfig.Check check) {
        String problem = tuneProblem(check);
        if (problem != null) return problem.replaceFirst("\\.$", "") + " since Auto-Tune ran";
        if (FixedCameraStore.earlierDetector(lastFacts.calibration.saved())) return "Auto-Tune ran with an earlier detector";
        if (!lastFacts.calibration.hasCandidates()) return "What Auto-Tune found was not saved";
        return TransientsService.canFilterBroad(currentSettings()) ? null : "Auto-Tune did not look below 6 \u03c3";
    }

    /** Shows the folder's Auto-Tune results and what Detect does next, from facts the folder worker has read. */
    private void showTune(FixedCameraTransientsConfig.Check check) {
        var saved = lastFacts.calibration.saved();
        String problem = tuneProblem(check);
        Double target = currentConfig().autoTunePointTarget;
        if (problem == null && saved != null && !java.util.Objects.equals(saved.pointTarget(), target)) {
            problem = "The point-flash target changed.";
        }
        String shown = problem == null ? null : saved == null ? problem
                : problem + " Run Auto-Tune again to measure with the change.";
        boolean checked = lastFacts.errors.isEmpty();
        if (checked) tuneView.show(saved, shown, currentSettings(), profileInUse());
        else tuneView.clear();
        detectNote.setHtml(checked ? esc(detectText(check)) : " ");
        // Enter starts the step that comes next.
        getRootPane().setDefaultButton(saved == null || tuneProblem(check) != null ? tuneButton : runButton);
    }

    /** Which thresholds Detect uses and whether it has to search the frames. */
    private String detectText(FixedCameraTransientsConfig.Check check) {
        if (lastFacts.calibration.saved() == null) {
            return "Without Auto-Tune, Detect searches the frames with the thresholds under More settings. Run Auto-Tune"
                    + " first for thresholds that suit this night.";
        }
        String thresholds = profileInUse() != null ? "Auto-Tune's " + applied.displayName() + " thresholds"
                : applied != null ? "Auto-Tune's " + applied.displayName() + " thresholds with your changes" : "your thresholds";
        String reason = searchReason(check);
        return reason == null ? "Detect uses " + thresholds + ". The frames have been searched already, so it only writes the report."
                : reason + ", so Detect searches the frames again, with " + thresholds + ".";
    }
}
