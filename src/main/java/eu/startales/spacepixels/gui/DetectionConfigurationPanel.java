/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.DetectionSettingsPresentation;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.detection.ComputeOptionsMapper;
import io.github.ppissias.jtransient.compute.ComputeMode;
import io.github.ppissias.jtransient.compute.ComputeOptions;
import io.github.ppissias.jtransient.compute.GpuDiagnostics;
import io.github.ppissias.jtransient.config.DetectionConfigRules;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.session.ProcessingSession;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.config.VariableStarReportOptions;
import eu.startales.spacepixels.config.SpacePixelsSettingsFiles;
import eu.startales.spacepixels.config.SpacePixelsVisualizationPreferences;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.config.DetectionSetting;
import eu.startales.spacepixels.config.ResidualAnalysisSettings;
import eu.startales.spacepixels.config.CoreDetectionSettings;
import eu.startales.spacepixels.config.QualitySettings;
import eu.startales.spacepixels.config.VariableStarsSettings;
import eu.startales.spacepixels.config.SlowMoversSettings;
import eu.startales.spacepixels.config.AnomalyDetectionSettings;
import eu.startales.spacepixels.config.MovingObjectsSettings;
import eu.startales.spacepixels.config.StreakDetectionSettings;
import eu.startales.spacepixels.config.FaintMoversSettings;
import eu.startales.spacepixels.detection.FaintMoverRuntimeEstimate;
import eu.startales.spacepixels.detection.AutoTuneCandidatePoolBuilder;
import eu.startales.spacepixels.config.SpacePixelsVisualizationPreferencesIO;
import eu.startales.spacepixels.jobs.JobCoordinator;
import eu.startales.spacepixels.jobs.JobKind;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.tasks.AutoTuneTask;
import eu.startales.spacepixels.tasks.StarMaskStackTask;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.engine.AutoTunerResult;
import io.github.ppissias.jtransient.engine.JTransientEngine;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.io.FileReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.util.DebugOutput;

/** Owns typed detection and application settings bindings, preserving hidden profile fields and shared viewer models. */
public class DetectionConfigurationPanel extends JPanel {

    private static final Logger LOGGER = Logger.getLogger(DetectionConfigurationPanel.class.getName());

    private final SessionAccess sessions;
    private final JobCoordinator jobs;
    private final ApplicationStorage storage;
    private final JFrame windowFrame;
    private final BooleanSupplier closing;
    private final Runnable showThisTab;
    private final ActiveSettingsReadout readout;
    private final FrameList frames;
    private final SettingsRowPanel.ControlColumn settingsControlColumn = new SettingsRowPanel.ControlColumn();

    private volatile DetectionConfig jTransientConfig;
    private volatile int autoTuneMaxCandidateFrames = SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES;
    // The visualization settings in use: the values of the visualization page and the variable-star report
    // presentation, which is saved with the detection profile. Runs capture it when they start; viewers draw with it.
    private VisualizationSettings visualization = VisualizationSettings.defaults();
    private final File detectionProfileFile = new File(System.getProperty("user.home"), SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
    private final File legacyDetectionProfileFile = new File(System.getProperty("user.home"), SpacePixelsDetectionProfileIO.LEGACY_FILENAME);
    private final File visualizationPreferencesFile = new File(System.getProperty("user.home"), SpacePixelsVisualizationPreferencesIO.DEFAULT_FILENAME);

    private JSpinner spinDetectionSigma, spinMinPixels, spinGrowSigma;
    private JCheckBox chkEnableSlowMovers;
    private JComboBox<Integer> cmbFaintMoverMode;
    private JComboBox<Integer> cmbFaintMoverSpeed;
    private JCheckBox chkFaintMoverAutoMaxSpeed;
    private JSpinner spinFaintMoverMinMotion, spinFaintMoverMaxSpeed, spinFaintMoverTimeLimit;
    private WrappingHelpLabel faintMoverMinInfo, faintMoverAutoInfo, faintMoverMaxInfo, faintMoverTimeInfo;
    /** The speeds drawn on the session's middle frame. */
    private FaintMoverMotionView faintMoverMotion;
    private WrappingHelpLabel faintMoverGpuStatus;
    private JLabel faintMoverEstimate;
    private SwingWorker<GpuDiagnostics.ProbeSummary, Void> faintMoverGpuProbeWorker;
    private GpuDiagnostics.ProbeSummary latestFaintMoverGpuProbe;
    /** Maps stored px/min to displayed arcsec/min; one keeps pixel rates without a usable WCS. */
    private double faintMoverSpeedScale = 1;
    /** Displayed rate per stored minimum displacement in FWHM; unavailable timing keeps displacement units. */
    private double faintMoverMinimumScale = 1;
    private double faintMoverAngularScale = Double.NaN;
    private eu.startales.spacepixels.session.SkyCatalogueModel faintMoverSky;
    private final Runnable faintMoverSkyListener = () -> SwingUtilities.invokeLater(this::refreshFaintMoverContext);
    private JSpinner spinMasterSigma, spinMasterGrowSigma, spinMasterMinPix, spinMasterSlowMoverMinPixels, spinMasterSlowMoverSigma, spinMasterSlowMoverGrowSigma;
    private JSpinner spinSlowMoverMinAxisRatio, spinSlowMoverMaxAxisRatio, spinSlowMoverMinFillFactor;
    private JSpinner spinSlowMoverMedianSupportOverlapFraction, spinSlowMoverMedianSupportMaxOverlapFraction;
    private JSpinner spinSlowMoverMinFrameSupport, spinSlowMoverMaxStationaryLikelihood;
    private JSpinner spinStreakMinElong, spinStreakMinPix, spinSingleStreakMinPeakSigma, spinStreakTimeConsistencyTolerance;
    private JCheckBox chkEnableFaintStreakFragments;
    private JSpinner spinFaintStreakLineTolerance;

    // --- TrackLinker Spinners ---
    private JCheckBox chkStrictExposureKinematics, chkEnableGeometricTrackLinking;
    private JSpinner spinStarJitter, spinMaxMaskOverlapFraction, spinPredTol, spinAngleTol;
    private JSpinner spinTrackMinFrameRatio, spinAbsMaxPoints, spinMaxJump;
    private JSpinner spinRhythmVar, spinRhythmMinRatio, spinRhythmStatThresh, spinTimeBasedVelocityTolerance;
    private JSpinner spinMaxFwhmRatio, spinMaxSurfaceBrightnessRatio;

    // --- Anomaly Rescue ---
    private JCheckBox chkEnableAnomalyRescue;
    private JSpinner spinAnomalyMinPeakSigma, spinAnomalyMinPixels, spinAnomalyMinIntegratedSigma, spinAnomalyMinIntegratedPixels, spinAnomalyMinPeakSigmaFloor;

    // --- Residual transient analysis ---
    private JCheckBox chkEnableResidualTransientAnalysis, chkEnableLocalRescueCandidates, chkEnableLocalActivityClusters;
    private JCheckBox chkEnableCommonMotionRejection;
    private JCheckBox chkEnableCameraFixedRejection;
    private JSpinner spinLocalActivityClusterRadiusPixels, spinLocalActivityClusterMinFrames, spinCommonMotionShiftTolerance;

    // --- Quality Control Spinners ---
    private JSpinner spinMinStarCountFraction, spinFwhmSigma;
    private JSpinner spinEccentricitySigma;

    private JSpinner spinBrightStarEccentricitySigma;
    private JCheckBox chkEnableBrightStarEccentricityFilter;
    private JCheckBox chkEnableRegistrationCheck;
    private JSpinner spinRegistrationJump;
    private JSpinner spinRegistrationCreep;
    private JComboBox<String> cmbFrameRejection;
    private boolean syncingFrameRejection;

    // --- Variable-star photometry ---
    private JCheckBox chkEnableVariableStarDetection;
    private JSpinner spinVariableMaxCandidateCards;
    private JComboBox<VariableStarReportOptions.SortOrder> cmbVariableStarSortOrder;
    private JSpinner spinPhotometryMaxStars, spinPhotometryMinSnr;
    private JSpinner spinVariableMinFrames, spinVariableMinSpanMinutes, spinVariableScoreSigma;
    private JSpinner spinVariableMinAmplitudeMag, spinVariableMinPersistenceFrames, spinVariableLocalRadiusPixels;

    private JSpinner spinAutoTuneMaxCandidateFrames;

    private JSpinner spinStreakScale, spinStreakCentroidRad, spinPointBoxRad, spinBoxPad;
    private JSpinner spinAutoBlackSigma, spinAutoWhiteSigma, spinGifBlinkSpeed, spinCropPadding;
    private StretchSamplePanel stretchSamples;

    /** Client property marking a section header label on a settings page. */
    static final String SECTION_HEADER = "spacepixels.sectionHeader";
    /** Client property marking a section header whose settings are shown only with "Show expert settings". */
    static final String EXPERT_SECTION = "spacepixels.expertSection";
    /** Frame rejection presets; each sets the four session limits together. */
    private static final String[] FRAME_REJECTION_PRESETS = {"Lenient", "Normal", "Strict"};
    /** Labels of the faint-mover search speeds 0, 1 and 2. */
    private static final String[] FAINT_MOVER_SPEEDS = FaintMoverRuntimeEstimate.SPEED_NAMES;
    private static final String FRAME_REJECTION_CUSTOM = "Custom";

    private AutoTuneOverviewPanel overviewPanel;
    private SettingsNavigator navigator;

    private final List<SettingRow> settingRows = new ArrayList<>();
    private final List<DetectionSettingBinding<?>> typedBindings = new ArrayList<>();
    private final List<ApplicationSettingBinding<?>> reportBindings = new ArrayList<>();
    private final List<ApplicationSettingBinding<?>> tuningBindings = new ArrayList<>();
    private final List<ApplicationSettingBinding<?>> visualizationBindings = new ArrayList<>();
    // The title of each number setting, in page order, for the messages about its field.
    private final Map<JSpinner, String> inputTitles = new LinkedHashMap<>();
    private final Map<JSpinner, DetectionSetting<? extends Number>> coreDefinitions = new LinkedHashMap<>();
    private final Map<String, JSpinner> detectionInputs = new LinkedHashMap<>();
    private final JLabel footerStateLabel = new JLabel(" ");
    private final JLabel footerMessageLabel = new JLabel(" ");
    private final JButton saveButton = new JButton("Save");
    // The footer message: a note (saved, reverted, a setting moved to keep its pair in order), replaced by what to
    // enter while a field holds invalid text, after the name of a save or run that it stopped.
    private String footerNote = " ";
    private boolean footerNoteIsProblem;
    private String refusedAction;

    // Last saved state, for the unsaved-changes indicator and Revert.
    private DetectionConfig savedConfig;
    private int savedAutoTuneMaxCandidateFrames;
    private VisualizationSettings savedVisualization;
    private String savedSnapshot;
    private boolean suppressAutoApply;
    private final ViewerRegistry viewers;
    private final Supplier<AppConfig> appConfigSupplier;

    /**
     * Builds the EDT-owned settings editor. {@code readout} and {@code frames} are the main panel. Admitted jobs copy
     * the session and settings at start; {@code sessions} is only for the EDT commands.
     */
    public DetectionConfigurationPanel(SessionAccess sessions, JobCoordinator jobs, ApplicationStorage storage,
            JFrame windowFrame, BooleanSupplier closing, Runnable showThisTab, ActiveSettingsReadout readout,
            FrameList frames) {
        this(sessions, jobs, storage, windowFrame, closing, showThisTab, readout, frames, new ViewerRegistry(), null);
    }

    public DetectionConfigurationPanel(SessionAccess sessions, JobCoordinator jobs, ApplicationStorage storage,
            JFrame windowFrame, BooleanSupplier closing, Runnable showThisTab, ActiveSettingsReadout readout,
            FrameList frames, ViewerRegistry viewers) {
        this(sessions, jobs, storage, windowFrame, closing, showThisTab, readout, frames, viewers, null);
    }

    /**
     * Builds the settings editor with an optional {@link AppConfig} supplier for live GPU compute estimates.
     */
    public DetectionConfigurationPanel(SessionAccess sessions, JobCoordinator jobs, ApplicationStorage storage,
            JFrame windowFrame, BooleanSupplier closing, Runnable showThisTab, ActiveSettingsReadout readout,
            FrameList frames, ViewerRegistry viewers, Supplier<AppConfig> appConfigSupplier) {
        this.sessions = sessions;
        this.jobs = jobs;
        this.storage = storage;
        this.windowFrame = windowFrame;
        this.closing = closing;
        this.showThisTab = showThisTab;
        this.readout = readout;
        this.frames = frames;
        this.viewers = viewers != null ? viewers : new ViewerRegistry();
        this.appConfigSupplier = appConfigSupplier;
        loadPersistedSettings();

        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(10, 10, 10, 10));

        // Pages in the navigation list, grouped; the rows register themselves with the navigator as they are built.
        navigator = new SettingsNavigator();
        overviewPanel = new AutoTuneOverviewPanel(new OverviewHost());
        buildCoreSettings(overviewPanel);
        navigator.addPage(null, "Overview", overviewPanel, coreSearchTerms());
        navigator.addPage("DETECTION", "Streak Detection", buildStreakDetectionPanel(), List.of());
        navigator.addPage("DETECTION", "Quality Control", buildQualityPanel(), List.of());
        navigator.addPage("MOVING OBJECTS", "Track Linking", buildMovingObjectsPanel(), List.of());
        navigator.addPage("MOVING OBJECTS", "Anomaly Detection", buildAnomalyDetectionPanel(), List.of());
        navigator.addPage("MOVING OBJECTS", "Slow Movers", buildSlowMoversPanel(), List.of());
        navigator.addPage("MOVING OBJECTS", "Faint Movers (experimental)", buildFaintMoversPanel(), List.of());
        navigator.addPage("MOVING OBJECTS", "Residual Analysis", buildResidualAnalysisPanel(), List.of());
        navigator.addPage("VARIABLE STARS", "Variable Stars", buildVariableStarsPanel(), List.of());
        navigator.addPage("REPORT", "Report Visualization", buildAdvancedVisualizationPanel(), List.of());

        add(navigator, BorderLayout.CENTER);
        // Detect Moving Targets stays at the top of the page column on every page, directly above the page content:
        // the main window's command, with its enabled state and the reason when it is not available.
        JButton detectButton = new JButton(frames.detectAction());
        detectButton.putClientProperty("FlatLaf.style", MainApplicationPanel.PRIMARY_BUTTON_STYLE);
        JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        topBar.setBorder(new EmptyBorder(0, 20, 6, 20));
        topBar.add(detectButton);
        navigator.setPageHeader(topBar);
        buildAnalyses(overviewPanel);
        overviewPanel.bindPreview(frames.previewAction());
        frames.setAutoTuneCommand(this::openOverviewAndRunAutoTune);

        setupFrameRejectionPreset();
        // Settings that only matter while their feature is on appear with it.
        showOnlyWhen(chkEnableGeometricTrackLinking, spinMaxJump, spinRhythmVar, spinRhythmMinRatio, spinRhythmStatThresh);
        showOnlyWhen(chkEnableFaintStreakFragments, spinFaintStreakLineTolerance);
        showOnlyWhen(chkEnableLocalActivityClusters, spinLocalActivityClusterRadiusPixels, spinLocalActivityClusterMinFrames);
        showOnlyWhen(chkEnableCommonMotionRejection, spinCommonMotionShiftTolerance);
        showOnlyWhen(chkEnableBrightStarEccentricityFilter, spinBrightStarEccentricitySigma);
        showOnlyWhen(chkEnableRegistrationCheck, spinRegistrationJump, spinRegistrationCreep);
        navigator.setExtraChangedCount("Overview", () -> overviewPanel.unsavedCoreCount());
        navigator.finishBuilding();
        // Ctrl+D runs Detect Moving Targets here too: the main window's command, with its enabled state.
        getInputMap(WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ctrl D"), "detectMovingTargets");
        getActionMap().put("detectMovingTargets", frames.detectAction());
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ctrl F"), "searchSettings");
        getActionMap().put("searchSettings", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                navigator.searchField().requestFocusInWindow();
                navigator.searchField().selectAll();
            }
        });

        // Changes apply to the session as soon as they are made; only saving for the next start is explicit.
        saveButton.setToolTipText("Save the detection profile and visualization preferences as the defaults for future startups.");
        saveButton.addActionListener(e -> savePersistedSettings());

        JButton revertBtn = new JButton("Revert");
        revertBtn.setToolTipText("Return every setting to the last saved state.");
        revertBtn.addActionListener(e -> revertToSaved());

        JButton loadDefaultsBtn = new JButton("Load Defaults");
        loadDefaultsBtn.setToolTipText("Reset the detection settings to the DetectionConfig defaults for this session. The saved profile is unchanged until you click Save; Revert undoes it.");
        loadDefaultsBtn.addActionListener(e -> {
            loadDetectionDefaults();
            showFooterNote("Defaults loaded. Revert restores the saved settings.");
        });

        footerStateLabel.setBorder(new EmptyBorder(0, 4, 0, 12));
        footerMessageLabel.setForeground(UiStyle.helpColor());
        JPanel footerText = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        footerText.add(footerStateLabel);
        footerText.add(footerMessageLabel);

        JPanel footerButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton reviewRules = new JButton("Review rules…");
        reviewRules.setToolTipText("Review configuration and explicitly align supported consistency policies.");
        reviewRules.addActionListener(event -> reviewRules());
        footerButtons.add(reviewRules);
        footerButtons.add(revertBtn);
        footerButtons.add(loadDefaultsBtn);
        footerButtons.add(saveButton);

        JPanel footer = new JPanel(new BorderLayout());
        footer.setBorder(new EmptyBorder(10, 0, 0, 0));
        footer.add(footerText, BorderLayout.CENTER);
        footer.add(footerButtons, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);

        installAutoApply(navigator);
        applySettingsToMemory();
        rememberSavedState();
        updateSavedState();
        refreshFaintMoverContext();
    }

    /** The settings the Auto-Tuner chooses, shown on the Overview page. */
    private void buildCoreSettings(AutoTuneOverviewPanel overview) {
        spinDetectionSigma = addCoreDouble(overview, "Detection in each frame", CoreDetectionSettings.DETECTION_SIGMA_MULTIPLIER, 1.0, 20.0, 0.1);
        spinGrowSigma = addCoreDouble(overview, null, CoreDetectionSettings.GROW_SIGMA_MULTIPLIER, 0.1, 20.0, 0.1);
        spinMinPixels = addCoreInteger(overview, null, CoreDetectionSettings.MIN_DETECTION_PIXELS, 1, 2000, 1);
        overview.addPreviewAction();

        spinMasterSigma = addCoreDouble(overview, "Star mask (master map)", CoreDetectionSettings.MASTER_SIGMA_MULTIPLIER, 0.5, 15.0, 0.1);
        spinMasterGrowSigma = addCoreDouble(overview, null, CoreDetectionSettings.MASTER_GROW_SIGMA_MULTIPLIER, 0.0, 15.0, 0.1);
        spinMasterMinPix = addCoreInteger(overview, null, CoreDetectionSettings.MASTER_MIN_DETECTION_PIXELS, 1, 2000, 1);
        spinMaxMaskOverlapFraction = addCoreDouble(overview, null, CoreDetectionSettings.MAX_MASK_OVERLAP_FRACTION, 0.0, 1.0, 0.01);
        spinStarJitter = addCoreDouble(overview, null, CoreDetectionSettings.MAX_STAR_JITTER, 0.0, 20.0, 0.1);
        addCoreDouble(overview, null, CoreDetectionSettings.STAR_FWHM_PIXELS, 0.0, 20.0, 0.05);

        JButton testStarMaskButton = new JButton("Test Star Mask…");
        testStarMaskButton.setToolTipText("<html>Build the master stack as a detection run would, then try star mask settings "
                + "and see the resulting veto mask on the stack, with statistics.</html>");
        testStarMaskButton.addActionListener(e -> openStarMaskExplorer());
        overview.addCoreAction(testStarMaskButton);
    }

    /** Registers an Overview double with its original spinner model and typed field ownership. */
    private JSpinner addCoreDouble(AutoTuneOverviewPanel overview, String group, DetectionSetting<Double> setting,
            double min, double max, double step) {
        JSpinner input = createSpinner(doubleSpinnerModel(setting.read(jTransientConfig), min, max, step));
        registerTypedBinding(setting, input, () -> ((Number) input.getValue()).doubleValue(),
                value -> setSpinnerValueClamped(input, value.doubleValue()));
        addCoreSetting(overview, group, setting, input);
        return input;
    }

    /** Registers an Overview integer without changing the numeric type shared with Preview Frame. */
    private JSpinner addCoreInteger(AutoTuneOverviewPanel overview, String group, DetectionSetting<Integer> setting,
            int min, int max, int step) {
        JSpinner input = createSpinner(intSpinnerModel(setting.read(jTransientConfig), min, max, step));
        registerTypedBinding(setting, input, () -> ((Number) input.getValue()).intValue(),
                value -> setSpinnerValueClamped(input, value.intValue()));
        addCoreSetting(overview, group, setting, input);
        return input;
    }

    /** Uses the same definition for Overview labels, saved markers and shared preview guidance. */
    private void addCoreSetting(AutoTuneOverviewPanel overview, String group,
            DetectionSetting<? extends Number> setting, JSpinner input) {
        overview.addCoreSetting(group, setting.title(), setting.help(), input);
        inputTitles.put(input, setting.title());
        coreDefinitions.put(input, setting);
    }

    /** Derives Overview search terms from registered definitions instead of a parallel title list. */
    private List<String> coreSearchTerms() {
        List<String> terms = new ArrayList<>(List.of("Auto-Tune"));
        for (DetectionSetting<?> setting : coreDefinitions.values()) {
            terms.add(setting.id());
            terms.add(setting.title());
            terms.add(setting.help());
        }
        return terms;
    }

    /** Detached input specifications for Preview Frame's three per-frame trial thresholds. */
    List<TrialSettingsControls.Input> perFrameDetectionSettings() {
        List<TrialSettingsControls.Input> settings = new ArrayList<>();
        for (JSpinner spinner : new JSpinner[]{spinDetectionSigma, spinGrowSigma, spinMinPixels}) {
            settings.add(TrialSettingsControls.Input.copyOf(coreDefinitions.get(spinner), (SpinnerNumberModel) spinner.getModel()));
        }
        return settings;
    }

    /** Merges only edited preview fields on the EDT; normal pair rules apply without advancing the saved baseline. */
    DetectionConfig applyTrialSettings(Map<String, Number> changes) {
        if (closing.getAsBoolean() || jobs.current() != null) return null;
        Map<JSpinner, Number> values = new LinkedHashMap<>();
        for (Map.Entry<String, Number> change : changes.entrySet()) {
            JSpinner input = detectionInputs.get(change.getKey());
            DetectionSetting<? extends Number> setting = coreDefinitions.get(input);
            if (setting == null || change.getValue() == null || !Double.isFinite(change.getValue().doubleValue())) {
                throw new IllegalArgumentException("Unknown or invalid preview setting: " + change.getKey());
            }
            values.put(input, setting.type().cast(change.getValue()));
        }
        boolean wasSuppressed = suppressAutoApply;
        suppressAutoApply = true;
        try {
            values.forEach(JSpinner::setValue);
        } finally {
            suppressAutoApply = wasSuppressed;
        }
        onSettingEdited();
        return settingsInUse();
    }

    /** The analyses of a run, each switched on the Overview and in step with the checkbox on its detailed tab. */
    private void buildAnalyses(AutoTuneOverviewPanel overview) {
        overview.addAnalysis("Moving objects & streaks", "asteroids, satellites and other objects that move between frames; always on",
                null, "Track Linking");
        overview.addAnalysis("Slow movers", "objects that barely move during the session (comets, distant asteroids), found in the stacked frames",
                chkEnableSlowMovers.getModel(), "Slow Movers");
        overview.addAnalysis("Faint movers (experimental)", "independent digital tracking of point-like or short-trail movers too faint in individual frames; adds search time",
                cmbFaintMoverMode.getModel(), FaintMoversSettings.MODE_NAMES, "Faint Movers (experimental)");
        overview.addAnalysis("Anomaly rescue", "bright or large events seen in a single frame (flashes, glints)",
                chkEnableAnomalyRescue.getModel(), "Anomaly Detection");
        overview.addAnalysis("Residual analysis", "a last look at leftover detections for weak candidates and local activity",
                chkEnableResidualTransientAnalysis.getModel(), "Residual Analysis");
        overview.addAnalysis("Variable-star photometry", "light curves of the field stars and variable-star candidates, matched against AAVSO VSX "
                + "when a frame is plate-solved; each run uses its normal readiness checks", chkEnableVariableStarDetection.getModel(), "Variable Stars");
    }

    // ==========================================
    // STAR MASK EXPLORER
    // ==========================================

    /**
     * Opens the Star Mask Explorer. The master stack is built once per session (as a detection run builds it) and
     * kept while the frames and the settings that shape the stack stay the same.
     */
    private void openStarMaskExplorer() {
        ProcessingSession owner = sessions.current();
        FitsFileInformation[] files = owner == null ? null : owner.getFiles();
        if (files == null || files.length == 0) {
            return;
        }
        DetectionConfig config = checkedSettings("Test Star Mask did not start.");
        if (config == null) {
            return;
        }
        // The areas the session leaves out shape the stack, as in detection.
        var areas = owner.getExcludedAreas().areas();
        var excludedFrames = owner.getExcludedFrames();
        String stackKey = eu.startales.spacepixels.detection.QualityControlSnapshot.withExclusions(
                masterStackKey(config), areas, excludedFrames);
        if (owner != null && owner.getMasterStack(stackKey) != null) {
            showStarMaskExplorer(files, config, stackKey, areas);
            return;
        }
        JobCoordinator.Admission admission = jobs.start(JobKind.STAR_MASK_STACK, owner,
                new StarMaskStackTask(files, config.clone(), areas).withExcludedFrames(excludedFrames), sessions.forCurrent((handle, outcome) -> {
                    if (!(outcome instanceof JobOutcome.Completed<JTransientEngine.MasterStackResult> completed)) {
                        readout.showDetectionProblem(outcome);
                    } else if (sessions.isCurrent(handle.session())) {
                        // Kept only for the session it was built for.
                        owner.setMasterStack(stackKey, completed.result());
                        showStarMaskExplorer(files, config, stackKey, areas);
                    }
                }));
        if (!admission.admitted()) {
            showFooterNote(admission.refusal(), true);
        }
    }

    /** Opens the explorer on the settings taken when Test Star Mask was clicked. */
    private void showStarMaskExplorer(FitsFileInformation[] files, DetectionConfig config, String stackKey,
                                      java.util.List<io.github.ppissias.jtransient.engine.ExcludedArea> areas) {
        File first = new File(files[0].getFilePath());
        String sessionName = ViewerSupport.sessionName(first);
        StarMaskExplorerFrame.Settings current = new StarMaskExplorerFrame.Settings(
                config.masterSigmaMultiplier, config.masterGrowSigmaMultiplier, config.masterMinDetectionPixels, config.maxStarJitter);
        ProcessingSession owner = sessions.current();
        StarMaskExplorerFrame frame = viewers.register(new StarMaskExplorerFrame(windowFrame, sessionName, owner.getMasterStack(stackKey), config,
                visualization, current,
                changes -> sessions.isCurrent(owner) ? applyTrialSettings(changes) : null, areas));
        frame.setVisible(true);
    }

    /** The settings that shape the master stack: everything except the star mask values the explorer varies. */
    private static String masterStackKey(DetectionConfig config) {
        DetectionConfig key = config.clone();
        key.masterSigmaMultiplier = 0;
        key.masterGrowSigmaMultiplier = 0;
        key.masterMinDetectionPixels = 0;
        key.maxStarJitter = 0;
        key.maxMaskOverlapFraction = 0;
        StringWriter writer = new StringWriter();
        SpacePixelsDetectionProfileIO.write(writer, key, 0);
        return writer.toString();
    }

    /** Callbacks of the Overview page. */
    private final class OverviewHost implements AutoTuneOverviewPanel.Host {
        @Override
        public void startAutoTune(AutoTuneProfile profile) {
            runAutoTuner(profile);
        }

        @Override
        public void applyTunedConfig(DetectionConfig tuned) {
            // The slow-mover thresholds are not copied: they apply to the maximum and median stacks, whose noise
            // differs from the single frames the tuner measures.
            updateSpinnersFromConfig(tuned);
            applySettingsToMemory();
            updateSavedState();
        }

        @Override
        public DetectionConfig currentConfig() {
            applySettingsToMemory();
            return jTransientConfig.clone();
        }

        @Override
        public void showReport(String reportText) {
            showTelemetryReportWindow(reportText);
        }

        @Override
        public void showSettingsTab(String tabTitle) {
            navigator.showPage(tabTitle);
        }

        @Override
        public void tuningStateChanged() {
            readout.refreshWorkflowStatus();
        }
    }

    /** Shows the Overview page of this tab and runs Auto-Tune as its Run Auto-Tune button does. */
    private void openOverviewAndRunAutoTune() {
        showThisTab.run();
        navigator.showPage("Overview");
        overviewPanel.runAutoTune();
    }

    /** One-line description of the detection settings in use, for the main window. */
    public String getSettingsSummary() {
        return overviewPanel == null ? "Manual settings" : overviewPanel.settingsSummary();
    }

    /** When this dataset has a saved auto-tune, the line that names each tuner and when it ran. */
    public String getSavedAutoTuneLine() {
        return overviewPanel == null ? null : overviewPanel.savedAutoTuneLine();
    }

    // ==========================================
    // AUTO-APPLY AND SAVED STATE
    // ==========================================

    /** Applies every edit to the session right away and refreshes the unsaved-changes indicator. */
    private void installAutoApply(Container container) {
        for (Component c : container.getComponents()) {
            if (c instanceof JSpinner) {
                ((JSpinner) c).addChangeListener(e -> onSettingEdited());
            } else if (c instanceof JCheckBox) {
                ((JCheckBox) c).addItemListener(e -> onSettingEdited());
            } else if (c instanceof JComboBox && c != cmbFrameRejection) {
                ((JComboBox<?>) c).addActionListener(e -> onSettingEdited());
            } else if (c instanceof FileSettingField file) {
                file.addChangeListener(this::onSettingEdited);
            } else if (c instanceof Container) {
                installAutoApply((Container) c);
            }
        }
    }

    private void onSettingEdited() {
        if (suppressAutoApply) {
            return;
        }
        suppressAutoApply = true;
        List<String> adjustments;
        try {
            adjustments = applySettingsToMemory();
        } finally {
            suppressAutoApply = false;
        }
        showFooterNote(String.join(" · ", adjustments));
        updateSavedState();
    }

    /** The saved value of a core setting on the Overview, or null before anything is saved. */
    private Number savedCoreValue(JSpinner spinner) {
        if (savedConfig == null) {
            return null;
        }
        DetectionSetting<? extends Number> setting = coreDefinitions.get(spinner);
        return setting == null ? null : setting.read(savedConfig);
    }

    private void rememberSavedState() {
        rememberSavedState(new SpacePixelsDetectionProfile(jTransientConfig.clone(), autoTuneMaxCandidateFrames,
                        reportOptions()),
                SpacePixelsVisualizationPreferences.of(visualization), navigator.captureSavedState());
    }

    private void rememberSavedState(SpacePixelsDetectionProfile profile, SpacePixelsVisualizationPreferences preferences,
                                    Runnable savedRows) {
        savedConfig = profile.getDetectionConfig().clone();
        savedAutoTuneMaxCandidateFrames = profile.getAutoTuneMaxCandidateFrames();
        savedVisualization = preferences.applyTo(VisualizationSettings.defaults())
                .withVariableStarReportOptions(profile.getVariableStarReportOptions());
        savedSnapshot = snapshot(profile, preferences);
        savedRows.run();
        overviewPanel.setSavedValues(this::savedCoreValue);
    }

    private String currentSnapshot() {
        return snapshot(new SpacePixelsDetectionProfile(jTransientConfig, autoTuneMaxCandidateFrames,
                        reportOptions()),
                SpacePixelsVisualizationPreferences.of(visualization));
    }

    private static String snapshot(SpacePixelsDetectionProfile profile, SpacePixelsVisualizationPreferences preferences) {
        StringWriter writer = new StringWriter();
        SpacePixelsDetectionProfileIO.write(writer, profile);
        SpacePixelsVisualizationPreferencesIO.write(writer, preferences);
        return writer.toString();
    }

    private void updateSavedState() {
        if (savedSnapshot == null) {
            return;
        }
        boolean unsaved = !savedSnapshot.equals(currentSnapshot());
        if (unsaved) {
            footerStateLabel.setForeground(UIManager.getColor("Actions.Yellow") != null ? UIManager.getColor("Actions.Yellow") : new Color(0xE0A030));
            footerStateLabel.setText("● Unsaved changes");
            footerStateLabel.setToolTipText("The changes are already in use for this session. Save keeps them for the next start; Revert discards them.");
        } else {
            footerStateLabel.setForeground(UiStyle.helpColor());
            footerStateLabel.setText("✓ Saved settings in use");
            footerStateLabel.setToolTipText(null);
        }
        // The page dots and the unsaved count: Auto-Tune, Revert and the profile buttons change the Overview's core
        // settings, which are not rows and so do not refresh them on their own.
        navigator.refreshFilters();
    }

    private void revertToSaved() {
        if (savedConfig == null) {
            return;
        }
        jTransientConfig = savedConfig.clone();
        visualization = savedVisualization;
        // The visualization controls first: applying the detection settings applies every control.
        updateVisualizationSpinners();
        updateSpinnersFromConfig(jTransientConfig);
        setSpinnerValueClamped(spinAutoTuneMaxCandidateFrames, savedAutoTuneMaxCandidateFrames);
        applySettingsToMemory();
        overviewPanel.forgetTunedValues();
        showFooterNote("Reverted to the saved settings.");
        updateSavedState();
    }

    /** Reloads rendering controls as one EDT update so a partial reload cannot overwrite restored preferences. */
    private void updateVisualizationSpinners() {
        boolean wasSuppressed = suppressAutoApply;
        suppressAutoApply = true;
        try {
            visualizationBindings.forEach(ApplicationSettingBinding::load);
        } finally {
            suppressAutoApply = wasSuppressed;
        }
    }

    private void runAutoTuner(AutoTuneProfile selectedProfile) {
        FitsFileInformation[] poolToUse = AutoTuneCandidatePoolBuilder.inputFrames(frames.getImportedFiles());

        if (poolToUse == null || poolToUse.length < SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES) {
            JOptionPane.showMessageDialog(this,
                    "You need at least " + SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES + " monochrome frames available to run the Auto-Tuner.",
                    "Insufficient Data",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        DetectionConfig settings = checkedSettings("Auto-Tune did not start.");
        if (settings == null) {
            return;
        }

        var owner = sessions.current();
        AutoTuneTask tuneTask = new AutoTuneTask(
                poolToUse,
                settings,
                autoTuneMaxCandidateFrames,
                selectedProfile,
                owner == null ? java.util.List.of() : owner.getExcludedAreas().areas(),
                owner == null ? eu.startales.spacepixels.detection.FrameExclusions.none() : owner.getExcludedFrames())
                .showingPreviews(frames.previewSink(), visualizationSettings());
        JobCoordinator.Admission admission = jobs.start(JobKind.AUTO_TUNE,
                sessions.current(), tuneTask,
                sessions.forCurrent((handle, outcome) -> autoTuneFinished(outcome)));
        if (!admission.admitted()) {
            showFooterNote(admission.refusal(), true);
            return;
        }
        overviewPanel.tuneStarted();
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
    }

    private void loadPersistedSettings() {
        loadDetectionProfile();
        loadVisualizationPreferences();
    }

    private void loadDetectionProfile() {
        File profileToLoad = detectionProfileFile.exists() ? detectionProfileFile : (legacyDetectionProfileFile.exists() ? legacyDetectionProfileFile : null);
        if (profileToLoad != null) {
            try (FileReader reader = new FileReader(profileToLoad)) {
                SpacePixelsDetectionProfile detectionProfile = SpacePixelsDetectionProfileIO.load(reader);
                jTransientConfig = detectionProfile.getDetectionConfig();
                autoTuneMaxCandidateFrames = detectionProfile.getAutoTuneMaxCandidateFrames();
                visualization = visualization.withVariableStarReportOptions(detectionProfile.getVariableStarReportOptions());
                try (FileReader migrationReader = new FileReader(profileToLoad)) {
                    if (SpacePixelsDetectionProfileIO.needsMigration(migrationReader)) {
                        SpacePixelsDetectionProfile migrationProfile = new SpacePixelsDetectionProfile(jTransientConfig.clone(),
                                autoTuneMaxCandidateFrames, reportOptions());
                        SwingUtilities.invokeLater(() -> offerDetectionProfileMigration(profileToLoad, migrationProfile));
                    }
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "Failed to inspect detection profile for migration", e);
                }
                return;
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Failed to load detection profile, falling back to defaults", e);
            }
        }
        jTransientConfig = new DetectionConfig();
        autoTuneMaxCandidateFrames = SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES;
        visualization = visualization.withVariableStarReportOptions(VariableStarReportOptions.DEFAULT);
    }

    private void offerDetectionProfileMigration(File profileToLoad, SpacePixelsDetectionProfile detectionProfile) {
        if (closing.getAsBoolean()) return;
        int choice = JOptionPane.showConfirmDialog(
                this,
                "Your saved detection profile has missing or unrecognized settings.\n\n"
                        + "Migrate it now? Supported and renamed settings will be kept,\n"
                        + "unrecognized fields removed, and remaining missing fields set to current defaults.\n"
                        + "The original file will be kept as a backup.\n"
                        + "If this profile came from a newer SpacePixels version, choose No.",
                "Migrate Detection Profile",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }

        saveButton.setEnabled(false);
        showFooterNote("Migrating detection profile...");
        storage.submit("Detection settings", () ->
                SpacePixelsDetectionProfileIO.migrate(profileToLoad, detectionProfileFile, detectionProfile))
                .whenComplete((backup, failure) -> EventQueue.invokeLater(() -> {
                    if (closing.getAsBoolean()) return;
                    saveButton.setEnabled(true);
                    if (failure == null) {
                        showFooterNote("Detection profile migrated.");
                        JOptionPane.showMessageDialog(this,
                                "Detection profile migrated to:\n" + detectionProfileFile.getAbsolutePath()
                                        + "\n\nOriginal profile kept at:\n" + backup.getAbsolutePath(),
                                "Migration Complete", JOptionPane.INFORMATION_MESSAGE);
                    } else {
                        showFooterNote("Migration failed; saved settings are unchanged.", true);
                        JOptionPane.showMessageDialog(this, "Failed to migrate detection profile: " + failure.getMessage(),
                                "Migration Failed", JOptionPane.ERROR_MESSAGE);
                    }
                }));
    }

    private void loadVisualizationPreferences() {
        if (!visualizationPreferencesFile.exists()) {
            return;
        }

        try (FileReader reader = new FileReader(visualizationPreferencesFile)) {
            visualization = SpacePixelsVisualizationPreferencesIO.load(reader).applyTo(visualization);
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to load visualization preferences, falling back to defaults", e);
        }
    }

    private void savePersistedSettings() {
        if (closing.getAsBoolean() || !saveButton.isEnabled()) return;
        DetectionConfig settings = checkedSettings("Not saved.");
        if (settings == null) {
            return;
        }

        SpacePixelsDetectionProfile profile = new SpacePixelsDetectionProfile(settings, autoTuneMaxCandidateFrames,
                reportOptions());
        SpacePixelsVisualizationPreferences preferences = SpacePixelsVisualizationPreferences.of(visualization);
        Runnable savedRows = navigator.captureSavedState();
        ProcessingSession expectedSession = sessions.current();
        saveButton.setEnabled(false);
        showFooterNote("Saving settings...");
        storage.submit("Detection settings", () -> {
            SpacePixelsSettingsFiles.save(
                    detectionProfileFile, profile, visualizationPreferencesFile, preferences);
            return null;
        }).whenComplete((ignored, failure) -> EventQueue.invokeLater(() -> {
            if (closing.getAsBoolean()) return;
            saveButton.setEnabled(true);
            if (failure != null) {
                showFooterNote("Not saved. " + failure.getMessage(), true);
                JOptionPane.showMessageDialog(this, "Could not save the settings.\n" + failure.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }
            rememberSavedState(profile, preferences, savedRows);
            boolean unchanged = savedSnapshot.equals(currentSnapshot());
            if (unchanged && sessions.current() == expectedSession) overviewPanel.clearTunedMarkers();
            updateSavedState();
            showFooterNote("Saved to " + detectionProfileFile.getParent()
                    + (unchanged ? "" : "; newer edits remain unsaved."));
            footerMessageLabel.setToolTipText("<html>" + detectionProfileFile.getAbsolutePath() + "<br>"
                    + visualizationPreferencesFile.getAbsolutePath() + "</html>");
        }));
    }

    private void loadDetectionDefaults() {
        jTransientConfig = new DetectionConfig();
        visualization = visualization.withVariableStarReportOptions(VariableStarReportOptions.DEFAULT);
        updateSpinnersFromConfig(jTransientConfig);
        overviewPanel.forgetTunedValues();
        updateSavedState();
    }

    /**
     * The detection settings for a full detection run starting now: a validated copy of the session settings, hidden
     * settings included, so later edits cannot change that run. The automatic faint-mover fastest motion is chosen by
     * the engine during the run, as in batch and API runs. Returns {@code null} when a field holds invalid text or breaks
     * a shared engine rule.
     */
    DetectionConfig checkedDetectionSettings(String refusedAction) {
        return checkedSettings(refusedAction);
    }

    /**
     * Validates and applies all controls, returning a copy of the stored {@link DetectionConfig}, the same for
     * quality-control keys, saved profiles, rule reviews and runs. Returns {@code null} when a field holds invalid text
     * or breaks an engine rule.
     */
    DetectionConfig checkedSettings(String refusedAction) {
        JSpinner invalid = invalidInputToShow();
        if (invalid != null) {
            showThisTab.run();
            // First, since revealing the setting can clear a filter, an edit that replaces the footer note.
            focusInput(invalid);
            this.refusedAction = refusedAction;
            renderFooter();
            return null;
        }
        List<String> adjustments = applySettingsToMemory();
        List<DetectionConfigRules.Issue> issues = DetectionConfigRules.validate(jTransientConfig, DetectionConfigRules.Operation.CONFIGURATION);
        List<DetectionConfigRules.Issue> problems = issues.stream().filter(issue -> issue.severity() == DetectionConfigRules.Severity.ERROR).toList();
        if (!problems.isEmpty()) {
            showThisTab.run();
            showFooterNote(refusedAction + " " + DetectionSettingsPresentation.issue(problems.getFirst()), true);
            return null;
        }
        if (!adjustments.isEmpty()) {
            showFooterNote(String.join(" · ", adjustments));
        } else if (issues.stream().anyMatch(issue -> issue.severity() == DetectionConfigRules.Severity.WARNING)) {
            showFooterNote("Settings have advisory warnings. Use Review rules… for details.");
        }
        return jTransientConfig.clone();
    }

    /**
     * A copy of the settings in use, for a window that follows the edits (Preview Frame). Unlike
     * {@link #checkedSettings} it changes nothing on this tab: every edit is applied as it is made, keeping the pairs
     * in order, and a field with invalid text keeps its last value.
     */
    DetectionConfig settingsInUse() {
        return jTransientConfig.clone();
    }

    /**
     * The visualization settings as last applied, for a job to capture when it is created (read it after
     * {@link #checkedSettings}) and for the viewers to draw detections with.
     */
    VisualizationSettings visualizationSettings() { return visualization; }

    /** The variable-star report presentation in use, part of the visualization settings. */
    private VariableStarReportOptions reportOptions() { return visualization.getVariableStarReportOptions(); }

    /** Replaces the variable-star report presentation in the visualization settings in use. */
    private void setReportOptions(VariableStarReportOptions options) {
        visualization = visualization.withVariableStarReportOptions(options);
    }

    /**
     * The Auto-Tune frame limit as last applied, for a job to capture when it is created; read it after
     * {@link #checkedSettings} so the field's current text is included.
     */
    int autoTuneMaxCandidateFrames() { return autoTuneMaxCandidateFrames; }

    // ==========================================
    // INVALID TEXT AND THE FOOTER MESSAGE
    // ==========================================

    /** What to enter in the setting's field, or null when its text is a valid value. */
    private String inputProblem(JSpinner spinner) {
        if (!(spinner.getEditor() instanceof CheckedNumberEditor)) {
            return null;
        }
        CheckedNumberEditor editor = (CheckedNumberEditor) spinner.getEditor();
        return editor.isTextValid() ? null : inputTitles.get(spinner) + ": " + editor.expected();
    }

    /** The field with invalid text to talk about: the one being edited, otherwise the first in page order. */
    private JSpinner invalidInputToShow() {
        Component focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        JSpinner edited = focused == null ? null : (JSpinner) SwingUtilities.getAncestorOfClass(JSpinner.class, focused);
        if (edited != null && inputTitles.containsKey(edited) && inputProblem(edited) != null) {
            return edited;
        }
        for (JSpinner spinner : inputTitles.keySet()) {
            if (inputProblem(spinner) == null) {
                continue;
            }
            // A setting whose feature is switched off is hidden and not used, so its text does not count.
            SettingRow row = rowOf(spinner);
            if (row == null || row.applies.getAsBoolean()) {
                return spinner;
            }
        }
        return null;
    }

    /** The row of a setting on a detailed page, or null for a core setting on the Overview. */
    private SettingRow rowOf(JComponent input) {
        for (SettingRow row : settingRows) {
            if (row.input == input) {
                return row;
            }
        }
        return null;
    }

    /** Shows the setting's page with the setting on it, scrolled into view, and puts the cursor into its field. */
    private void focusInput(JSpinner spinner) {
        SettingRow settingRow = rowOf(spinner);
        if (settingRow == null) {
            navigator.showPage("Overview");
        } else {
            navigator.reveal(settingRow);
        }
        JComponent shown = settingRow == null ? spinner : settingRow.row;
        // After the page and filters have been laid out.
        SwingUtilities.invokeLater(() -> {
            shown.scrollRectToVisible(new Rectangle(shown.getSize()));
            ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().requestFocusInWindow();
        });
    }

    /** Replaces the footer note, for example after a save or an edit; a blank note clears it. */
    private void showFooterNote(String note) {
        showFooterNote(note, false);
    }

    private void showFooterNote(String note, boolean problem) {
        footerNote = note == null || note.isBlank() ? " " : note;
        footerNoteIsProblem = problem;
        refusedAction = null;
        footerMessageLabel.setToolTipText(null);
        renderFooter();
    }

    /**
     * Shows the note, or, while a field holds invalid text, what to enter there (after the save or run it stopped).
     * Runs after every change of a field's text, so the message follows the fields.
     */
    private void renderFooter() {
        JSpinner invalid = invalidInputToShow();
        if (invalid == null) {
            refusedAction = null;
        }
        boolean problem = invalid != null || footerNoteIsProblem;
        Color error = UIManager.getColor("Actions.Red");
        footerMessageLabel.setForeground(problem ? (error != null ? error : new Color(0xDB5860))
                : UiStyle.helpColor());
        footerMessageLabel.setText(invalid == null ? footerNote
                : (refusedAction == null ? "" : refusedAction + " ") + inputProblem(invalid));
    }

    private JPanel buildStreakDetectionPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Settings for streak detection."));

        panel.add(createSectionHeader("Common Settings"));
        addTypedCheckbox(panel, StreakDetectionSettings.ENABLE_FAINT_STREAK_SEARCH);
        spinSingleStreakMinPeakSigma = addTypedDouble(panel, StreakDetectionSettings.SINGLE_STREAK_MIN_PEAK_SIGMA, 0.0, 50.0, 0.1);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Streak Shape And Linking"));
        spinStreakMinElong = addTypedDouble(panel, StreakDetectionSettings.STREAK_MIN_ELONGATION, 1.0, 20.0, 0.1);
        spinStreakMinPix = addTypedInteger(panel, StreakDetectionSettings.STREAK_MIN_PIXELS, 1, 2000, 1);
        spinAngleTol = addTypedDouble(panel, StreakDetectionSettings.ANGLE_TOLERANCE_DEGREES, 0.5, 180.0, 0.5);
        spinStreakTimeConsistencyTolerance = addTypedDouble(panel, StreakDetectionSettings.STREAK_TIME_CONSISTENCY_TOLERANCE, 0.0, 1.0, 0.01);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Faint Streak Fragments"));
        chkEnableFaintStreakFragments = addTypedCheckbox(panel, StreakDetectionSettings.ENABLE_FAINT_STREAK_FRAGMENTS);
        spinFaintStreakLineTolerance = addTypedDouble(panel, StreakDetectionSettings.FAINT_STREAK_LINE_TOLERANCE, 0.0, 20.0, 0.1);

        return panel;
    }

    private JPanel buildMovingObjectsPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Configuration for moving-object track construction. Base Star Jitter Radius is on the Overview with the other values the Auto-Tuner sets. Hot pixels and dust are set aside before tracking. The time-based linker is used when the frames have timestamps; the geometric linker is an optional extra."));

        panel.add(createSectionHeader("Hot Pixels And Dust"));
        chkEnableCameraFixedRejection = addTypedCheckbox(panel, MovingObjectsSettings.ENABLE_CAMERA_FIXED_REJECTION);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Track Linking"));
        chkStrictExposureKinematics = addTypedCheckbox(panel, MovingObjectsSettings.STRICT_EXPOSURE_KINEMATICS);
        spinPredTol = addTypedDouble(panel, MovingObjectsSettings.PREDICTION_TOLERANCE, 0.1, 50.0, 0.1);
        spinTrackMinFrameRatio = addTypedDouble(panel, MovingObjectsSettings.TRACK_MIN_FRAME_RATIO, 1.0, 20.0, 0.25);
        spinAbsMaxPoints = addTypedInteger(panel, MovingObjectsSettings.ABSOLUTE_MAX_POINTS_REQUIRED, 2, 100, 1);
        spinMaxFwhmRatio = addTypedDouble(panel, MovingObjectsSettings.MAX_FWHM_RATIO, 0.0, 10.0, 0.1);
        spinMaxSurfaceBrightnessRatio = addTypedDouble(panel, MovingObjectsSettings.MAX_SURFACE_BRIGHTNESS_RATIO, 0.0, 10.0, 0.1);
        spinTimeBasedVelocityTolerance = addTypedDouble(panel, MovingObjectsSettings.TIME_BASED_VELOCITY_TOLERANCE, 0.0, 1.0, 0.01);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Geometric Linker"));
        chkEnableGeometricTrackLinking = addTypedCheckbox(panel, MovingObjectsSettings.ENABLE_GEOMETRIC_TRACK_LINKING);
        spinMaxJump = addTypedDouble(panel, MovingObjectsSettings.MAX_JUMP_PIXELS, 0.0, 10000.0, 0.1);
        spinRhythmVar = addTypedDouble(panel, MovingObjectsSettings.RHYTHM_ALLOWED_VARIANCE, 0.0, 20.0, 0.1);
        spinRhythmMinRatio = addTypedDouble(panel, MovingObjectsSettings.RHYTHM_MIN_CONSISTENCY_RATIO, 0.0, 1.0, 0.01);
        spinRhythmStatThresh = addTypedDouble(panel, MovingObjectsSettings.RHYTHM_STATIONARY_THRESHOLD, 0.0, 20.0, 0.1);

        return panel;
    }

    private JPanel buildAnomalyDetectionPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Anomalies are either transient high energy events or transient larger but fainter events. Here are the controls for single-frame anomaly rescue. A faint streak through a star can change the star's shape and produce an anomaly; when that anomaly lies on a known streak's path, it becomes part of that streak."));

        panel.add(createSectionHeader("Common Settings"));
        chkEnableAnomalyRescue = addTypedCheckbox(panel, AnomalyDetectionSettings.ENABLE_ANOMALY_RESCUE);
        spinAnomalyMinPeakSigma = addTypedDouble(panel, AnomalyDetectionSettings.ANOMALY_MIN_PEAK_SIGMA, 1.0, 50.0, 0.1);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Anomaly Thresholds And Grouping"));
        spinAnomalyMinPixels = addTypedInteger(panel, AnomalyDetectionSettings.ANOMALY_MIN_PIXELS, 1, 2000, 1);
        spinAnomalyMinIntegratedSigma = addTypedDouble(panel, AnomalyDetectionSettings.ANOMALY_MIN_INTEGRATED_SIGMA, 1.0, 200.0, 0.5);
        spinAnomalyMinIntegratedPixels = addTypedInteger(panel, AnomalyDetectionSettings.ANOMALY_MIN_INTEGRATED_PIXELS, 1, 2000, 1);
        spinAnomalyMinPeakSigmaFloor = addTypedDouble(panel, AnomalyDetectionSettings.ANOMALY_MIN_PEAK_SIGMA_FLOOR, 0.0, 20.0, 0.1);

        return panel;
    }

    private JPanel buildSlowMoversPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Find elongated shapes in the maximum stack and compare them with sources in the median stack. These are candidates to review, not confirmed moving objects. The sigma, grow and minimum pixels below apply to the stacks, whose noise differs from single frames, so they are set separately from the per-frame detection settings (Auto-Tune does not change them)."));

        panel.add(createSectionHeader("Common Settings"));
        chkEnableSlowMovers = addTypedCheckbox(panel, SlowMoversSettings.ENABLE_SLOW_MOVER_DETECTION);
        spinMasterSlowMoverSigma = addTypedDouble(panel, SlowMoversSettings.MASTER_SLOW_MOVER_SIGMA_MULTIPLIER, 0.5, 15.0, 0.1);
        spinMasterSlowMoverGrowSigma = addTypedDouble(panel, SlowMoversSettings.MASTER_SLOW_MOVER_GROW_SIGMA_MULTIPLIER, 0.1, 15.0, 0.1);
        spinMasterSlowMoverMinPixels = addTypedInteger(panel, SlowMoversSettings.MASTER_SLOW_MOVER_MIN_PIXELS, 1, 2000, 1);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Shape And Evidence"));
        spinSlowMoverMinAxisRatio = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MIN_AXIS_RATIO, 1.0, 20.0, 0.05);
        spinSlowMoverMaxAxisRatio = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MAX_AXIS_RATIO, 1.0, 20.0, 0.05);
        spinSlowMoverMinFillFactor = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MIN_FILL_FACTOR, 0.0, 1.0, 0.01);
        spinSlowMoverMedianSupportOverlapFraction = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MEDIAN_SUPPORT_OVERLAP_FRACTION, 0.0, 1.0, 0.01);
        spinSlowMoverMedianSupportMaxOverlapFraction = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MEDIAN_SUPPORT_MAX_OVERLAP_FRACTION, 0.0, 1.0, 0.01);
        spinSlowMoverMinFrameSupport = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MIN_FRAME_SUPPORT, 0.0, 100.0, 1.0);
        spinSlowMoverMaxStationaryLikelihood = addTypedDouble(panel, SlowMoversSettings.SLOW_MOVER_MAX_STATIONARY_LIKELIHOOD, 0.0, 100.0, 1.0);

        return panel;
    }

    /** Builds the existing residual page from typed definitions without exposing hidden engine controls. */
    private JPanel buildResidualAnalysisPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Analysis of point transients left after tracks, streaks and standalone anomalies. Common-motion filtering first sets aside compact sources that share a displacement, independently of the residual-analysis switch. Optional residual analysis then looks for weak local rescue candidates and builds activity clusters from the remaining points."));

        panel.add(createSectionHeader("Common Settings"));
        chkEnableResidualTransientAnalysis = addTypedCheckbox(panel, ResidualAnalysisSettings.ENABLE_RESIDUAL);
        chkEnableLocalRescueCandidates = addTypedCheckbox(panel, ResidualAnalysisSettings.ENABLE_RESCUE);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Activity Clusters"));
        chkEnableLocalActivityClusters = addTypedCheckbox(panel, ResidualAnalysisSettings.ENABLE_CLUSTERS);
        spinLocalActivityClusterRadiusPixels = addTypedDouble(panel, ResidualAnalysisSettings.CLUSTER_RADIUS, 0.0, 100.0, 0.5);
        spinLocalActivityClusterMinFrames = addTypedInteger(panel, ResidualAnalysisSettings.CLUSTER_FRAMES, 1, 100, 1);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Common Motion"));
        chkEnableCommonMotionRejection = addTypedCheckbox(panel, ResidualAnalysisSettings.REJECT_COMMON_MOTION);
        spinCommonMotionShiftTolerance = addTypedDouble(panel, ResidualAnalysisSettings.MOTION_TOLERANCE, 0.0, 20.0, 0.1);

        return panel;
    }

    private JPanel buildVariableStarsPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Measure the brightness of stationary stars in every frame that passed quality control, check whether the frames respond linearly to light, and report stars whose brightness changes more than noise and shared systematics explain. The analysis is tuned to avoid false variables: a missed variable is preferred over a false one. Apertures, sky rings and star selection adapt to each session automatically. Results and per-frame diagnostics appear in the pipeline telemetry."));

        panel.add(createSectionHeader("Common Settings"));
        chkEnableVariableStarDetection = addTypedCheckbox(panel, VariableStarsSettings.ENABLE_VARIABLE_STAR_DETECTION);

        panel.add(createSectionHeader("Report Presentation"));
        spinVariableMaxCandidateCards = addApplicationInteger(panel, reportBindings,
                "variableStarMaxCandidateCards", "Maximum Detailed Candidate Cards", "cards",
                "Maximum variable-star cards with full light curves and cutouts in the report (default 40).<br>Set 60 for a longer report. The table, field maps and CSVs still include every candidate.",
                false, () -> reportOptions().maxCandidateCards(),
                value -> setReportOptions(new VariableStarReportOptions(value, reportOptions().sortOrder())),
                1, VariableStarReportOptions.MAX_CANDIDATE_CARDS, 1);
        cmbVariableStarSortOrder = addApplicationChoice(panel, reportBindings,
                "variableStarSortOrder", "Candidate Presentation Order", "",
                "High confidence first; V numbers stay fixed.<br>Observed changes: up-and-down, dips and peaks, then larger Δmag.<br>Known periods: saved VSX matches; unknown periods last in each tier.",
                false, VariableStarReportOptions.SortOrder.class, () -> reportOptions().sortOrder(),
                value -> setReportOptions(new VariableStarReportOptions(reportOptions().maxCandidateCards(), value)),
                VariableStarReportOptions.SortOrder.values());

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Candidate Requirements"));
        spinVariableScoreSigma = addTypedDouble(panel, VariableStarsSettings.VARIABLE_SCORE_SIGMA, 1.0, 50.0, 0.5);
        spinVariableMinAmplitudeMag = addTypedDouble(panel, VariableStarsSettings.VARIABLE_MIN_AMPLITUDE_MAG, 0.0, 5.0, 0.01);
        spinVariableMinFrames = addTypedInteger(panel, VariableStarsSettings.VARIABLE_MIN_FRAMES, 3, 10000, 1);
        spinVariableMinSpanMinutes = addTypedDouble(panel, VariableStarsSettings.VARIABLE_MIN_SPAN_MINUTES, 0.0, 1440.0, 5.0);
        spinVariableMinPersistenceFrames = addTypedInteger(panel, VariableStarsSettings.VARIABLE_MIN_PERSISTENCE_FRAMES, 1, 1000, 1);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Measurement and Comparisons"));
        spinPhotometryMaxStars = addTypedInteger(panel, VariableStarsSettings.PHOTOMETRY_MAX_STARS, 0, 200000, 500);
        spinPhotometryMinSnr = addTypedDouble(panel, VariableStarsSettings.PHOTOMETRY_MIN_SNR, 0.0, 1000.0, 1.0);
        spinVariableLocalRadiusPixels = addTypedDouble(panel, VariableStarsSettings.VARIABLE_LOCAL_RADIUS_PIXELS, 0.0, 5000.0, 10.0);

        return panel;
    }

    private JPanel buildQualityPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Frames that differ too much from the rest of the session are left out before detection: fewer stars (clouds), softer focus, elongated stars (wind or tracking) or a shifted background (clouds, light leaks)."));

        panel.add(createSectionHeader("Frame Rejection"));
        cmbFrameRejection = new JComboBox<>(new DefaultComboBoxModel<>(FRAME_REJECTION_PRESETS));
        cmbFrameRejection.putClientProperty(SettingRow.PRESET_CHOOSER, true);
        UiStyle.inputWidth(cmbFrameRejection, 110);
        addSettingRow(panel, "frameRejectionPreset", "Strictness", "How readily frames that differ from the rest of the session are left out. Normal uses the default limits; Lenient keeps more frames, Strict leaves out more.<br>The individual limits are expert settings; changing one shows Custom.", false, cmbFrameRejection);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Session Outlier Rejection (MAD)"));
        spinMinStarCountFraction = addTypedDouble(panel, QualitySettings.MIN_STAR_COUNT_FRACTION, 0.0, 1.0, 0.05);
        spinFwhmSigma = addTypedDouble(panel, QualitySettings.FWHM_SIGMA_DEVIATION, 0.0, 10.0, 0.1);
        spinEccentricitySigma = addTypedDouble(panel, QualitySettings.ECCENTRICITY_SIGMA_DEVIATION, 0.0, 10.0, 0.1);
        chkEnableBrightStarEccentricityFilter = addTypedCheckbox(panel, QualitySettings.ENABLE_BRIGHT_STAR_ECCENTRICITY_FILTER);
        spinBrightStarEccentricitySigma = addTypedDouble(panel, QualitySettings.BRIGHT_STAR_ECCENTRICITY_SIGMA_DEVIATION, 0.0, 10.0, 0.1);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createSectionHeader("Registration"));
        chkEnableRegistrationCheck = addTypedCheckbox(panel, QualitySettings.ENABLE_REGISTRATION_CHECK);
        spinRegistrationJump = addTypedDouble(panel, QualitySettings.REGISTRATION_JUMP_FWHM, 0.05, 10.0, 0.05);
        spinRegistrationCreep = addTypedDouble(panel, QualitySettings.REGISTRATION_CREEP_FWHM, 0.05, 10.0, 0.05);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Auto-Tune"));
        spinAutoTuneMaxCandidateFrames = addApplicationInteger(panel, tuningBindings,
                "autoTuneMaxCandidateFrames", "Frames Used by Auto-Tune (both tuners)", "frames",
                "Most frames given to Auto-Tune. When the session has more, SpacePixels picks the best-quality, median-quality and evenly spaced frames. More frames give Auto-Tune more measurements on small sensors and a master stack closer to the real run; fewer frames use less memory on large sensors (about 120 MB per frame at 61 megapixels).",
                true, () -> autoTuneMaxCandidateFrames, value -> autoTuneMaxCandidateFrames = value,
                SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES, 5000, 1);

        return panel;
    }

    private JPanel buildAdvancedVisualizationPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));

        panel.add(createTabIntro("Visualization-only controls for exported reports and review imagery. These settings do not change detection results; they only affect presentation, contrast stretch, and animation cadence."));

        panel.add(createSectionHeader("Display Stretch & Animation"));
        spinAutoBlackSigma = addApplicationDouble(panel, visualizationBindings,
                "autoStretchBlackSigma", "Auto Stretch Black Sigma", "sigma",
                "Controls how far below the sky median (in robust sky noise) the automatic black point is placed when stretching rendered imagery. Higher values darken the background less aggressively. Pictures of the whole field from the enhanced stack use their own automatic asinh stretch.",
                false, () -> visualization.getAutoStretchBlackSigma(), value -> visualization = visualization.withAutoStretchBlackSigma(value),
                0.0, 10.0, 0.1);
        spinAutoWhiteSigma = addApplicationDouble(panel, visualizationBindings,
                "autoStretchWhiteSigma", "Auto Stretch White Sigma", "sigma",
                "Controls how far above the sky median (in robust sky noise) the automatic white point is placed when stretching rendered imagery. Higher values preserve more bright-core detail but can reduce contrast on faint structure. Pictures of the whole field from the enhanced stack use their own automatic asinh stretch.",
                false, () -> visualization.getAutoStretchWhiteSigma(), value -> visualization = visualization.withAutoStretchWhiteSigma(value),
                0.1, 100.0, 0.1);
        stretchSamples = new StretchSamplePanel(sessions, visualization.getAutoStretchBlackSigma(), visualization.getAutoStretchWhiteSigma());
        panel.add(stretchSamples);
        // The preview follows both values while they are dragged or typed, before they are committed.
        Runnable preview = () -> stretchSamples.setSigmas(SpinnerSlider.typedOrValue(spinAutoBlackSigma),
                SpinnerSlider.typedOrValue(spinAutoWhiteSigma));
        SettingsRowPanel blackRow = (SettingsRowPanel) rowOf(spinAutoBlackSigma).row;
        SettingsRowPanel whiteRow = (SettingsRowPanel) rowOf(spinAutoWhiteSigma).row;
        blackRow.setAccessory(SpinnerSlider.create(spinAutoBlackSigma, "Auto Stretch Black Sigma", preview));
        whiteRow.setAccessory(SpinnerSlider.create(spinAutoWhiteSigma, "Auto Stretch White Sigma", preview));
        // The preview shows while either of its settings does; a search or the unsaved-changes filter can hide both.
        java.awt.event.ComponentAdapter followRows = new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                stretchSamples.setVisible(blackRow.isVisible() || whiteRow.isVisible());
            }

            @Override
            public void componentHidden(java.awt.event.ComponentEvent e) {
                stretchSamples.setVisible(blackRow.isVisible() || whiteRow.isVisible());
            }
        };
        blackRow.addComponentListener(followRows);
        whiteRow.addComponentListener(followRows);
        spinGifBlinkSpeed = addApplicationInteger(panel, visualizationBindings,
                "gifBlinkSpeedMs", "GIF Blink Speed (ms)", "ms",
                "Frame delay used for exported animated GIFs. Lower values blink faster; higher values slow the inspection cadence.",
                false, () -> visualization.getGifBlinkSpeedMs(), value -> visualization = visualization.withGifBlinkSpeedMs(value),
                50, 5000, 10);
        addApplicationCheckbox(panel, visualizationBindings,
                "enhancedStack", "Enhanced Stack",
                "Builds a less noisy stack of the kept frames for the report: a mean that leaves out hot pixels, trails and other outliers and gives noisier frames less weight. It is saved as a linear 32-bit FITS file in the report's enhanced_stack folder and shown in the pictures of the whole field instead of the median stack, with an automatic asinh stretch that brings out faint detail. Detection still uses the median stack, and the diagnostics and comparison cutouts keep showing it. Needs about 4 bytes of disk per pixel and some extra report time.",
                false, () -> visualization.isEnhancedStack(), value -> visualization = visualization.withEnhancedStack(value));
        addApplicationCheckbox(panel, visualizationBindings,
                "evenAnimationFrames", "Even Out Animation Frames",
                "Shows every frame of a report animation against its own sky, so a frame with brighter sky (moonlight, twilight, haze, a changing gradient) does not jump to grey and one with darker sky does not drop to black. Frames that lost starlight to cloud, as measured by the Transparency Check, are also brightened by that loss, at most 4 times (1.5 mag), and labelled, so stars and moving objects keep their brightness through the animation. All frames still share one stretch. Display only: no measurement changes. Turn it off to see the frames as recorded.",
                false, () -> visualization.isEvenAnimationFrames(), value -> visualization = visualization.withEvenAnimationFrames(value));


        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Annotations And Cropping"));
        spinStreakScale = addApplicationDouble(panel, visualizationBindings,
                "streakLineScaleFactor", "Streak Line Scale Factor", "",
                "Visualization-only setting that scales the length of the drawn streak annotation line.",
                true, () -> visualization.getStreakLineScaleFactor(), value -> visualization = visualization.withStreakLineScaleFactor(value),
                0.1, 20.0, 0.1);
        spinStreakCentroidRad = addApplicationInteger(panel, visualizationBindings,
                "streakCentroidBoxRadius", "Streak Centroid Box Radius", "pixels",
                "Visualization-only setting that controls the size of the box drawn around a streak centroid.",
                true, () -> visualization.getStreakCentroidBoxRadius(), value -> visualization = visualization.withStreakCentroidBoxRadius(value),
                1, 100, 1);
        spinPointBoxRad = addApplicationInteger(panel, visualizationBindings,
                "pointSourceMinBoxRadius", "Point Source Min Box Radius", "pixels",
                "Visualization-only setting that sets the minimum radius of boxes drawn around point sources.",
                true, () -> visualization.getPointSourceMinBoxRadius(), value -> visualization = visualization.withPointSourceMinBoxRadius(value),
                1, 50, 1);
        spinBoxPad = addApplicationInteger(panel, visualizationBindings,
                "dynamicBoxPadding", "Dynamic Box Padding", "pixels",
                "Visualization-only setting that adds extra padding around automatically sized annotation boxes.",
                true, () -> visualization.getDynamicBoxPadding(), value -> visualization = visualization.withDynamicBoxPadding(value),
                0, 50, 1);
        spinCropPadding = addApplicationInteger(panel, visualizationBindings,
                "trackCropPadding", "Track Crop Border Padding", "pixels",
                "Export-only setting that adds extra border around cropped track images.",
                true, () -> visualization.getTrackCropPadding(), value -> visualization = visualization.withTrackCropPadding(value),
                0, 2000, 10);

        panel.add(Box.createVerticalStrut(10));
        panel.add(createExpertSectionHeader("Report Style"));
        addApplicationFile(panel, visualizationBindings,
                "reportStyleFile", "Report Style File",
                "A CSS file with your own report colours or fonts. Each new report gets a copy of it as report-custom.css in its folder, which the report applies after its built-in styles; editing that copy and refreshing the browser changes that report only. Clear gives new reports the built-in styles. An example listing every colour role is included in config/report-custom-example.css.",
                true, new FileSettingField("Choose a report style file", new FileNameExtensionFilter("CSS style sheets (*.css)", "css")),
                () -> visualization.getReportStyleFile(), value -> visualization = visualization.withReportStyleFile(value));

        return panel;
    }

    private JLabel createTabIntro(String text) {
        JLabel introLabel = new WrappingHelpLabel(text, 600);
        introLabel.setBorder(new EmptyBorder(0, 0, UiStyle.space(10), 0));
        introLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return introLabel;
    }

    private SpinnerNumberModel doubleSpinnerModel(double value, double min, double max, double step) {
        return new DecimalSpinnerModel(clampDouble(value, min, max), min, max, step);
    }

    private SpinnerNumberModel intSpinnerModel(int value, int min, int max, int step) {
        return new SpinnerNumberModel(clampInt(value, min, max), min, max, step);
    }

    private double clampDouble(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void setSpinnerValueClamped(JSpinner spinner, double value) {
        SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
        double min = ((Number) model.getMinimum()).doubleValue();
        double max = ((Number) model.getMaximum()).doubleValue();
        spinner.setValue(clampDouble(value, min, max));
        configureSpinnerEditor(spinner);
    }

    private void setSpinnerValueClamped(JSpinner spinner, int value) {
        SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
        int min = ((Number) model.getMinimum()).intValue();
        int max = ((Number) model.getMaximum()).intValue();
        spinner.setValue(clampInt(value, min, max));
        configureSpinnerEditor(spinner);
    }

    private int numberScale(Number number) {
        if (number == null) {
            return 0;
        }
        if (number instanceof Integer || number instanceof Long || number instanceof Short || number instanceof Byte) {
            return 0;
        }
        return Math.max(0, BigDecimal.valueOf(number.doubleValue()).stripTrailingZeros().scale());
    }

    private int spinnerDecimalPlaces(JSpinner spinner) {
        SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
        Number step = (Number) model.getStepSize();
        Number value = (Number) model.getValue();
        int decimals = Math.max(numberScale(step), numberScale(value));
        if ((value instanceof Double || value instanceof Float || step instanceof Double || step instanceof Float) && decimals == 0) {
            decimals = 1;
        }
        return decimals;
    }

    private void configureSpinnerEditor(JSpinner spinner) {
        int decimals = spinnerDecimalPlaces(spinner);
        String pattern = decimals == 0 ? "#0" : "#0." + "0".repeat(decimals);
        CheckedNumberEditor editor = new CheckedNumberEditor(spinner, pattern, this::renderFooter);
        spinner.setEditor(editor);
        renderFooter();
    }

    private String formatSpinnerValue(JSpinner spinner) {
        Number value = (Number) spinner.getValue();
        int decimals = spinnerDecimalPlaces(spinner);
        if (decimals == 0) {
            return Long.toString(value.longValue());
        }
        return String.format("%." + decimals + "f", value.doubleValue());
    }

    static Color accentColor() {
        Color accentColor = UIManager.getColor("Component.accentColor");
        return accentColor != null ? accentColor : Color.decode("#4285f4");
    }

    static JLabel createSectionHeader(String title) {
        JLabel headerLabel = new JLabel(title);
        headerLabel.setFont(UiStyle.sectionFont());
        headerLabel.setForeground(accentColor());
        headerLabel.setBorder(new EmptyBorder(10, 0, 10, 0));
        headerLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        headerLabel.putClientProperty(SECTION_HEADER, true);
        return headerLabel;
    }

    /** A section header whose settings appear only while "Show expert settings" is on. */
    private static JLabel createExpertSectionHeader(String title) {
        JLabel headerLabel = createSectionHeader(title);
        headerLabel.putClientProperty(EXPERT_SECTION, true);
        return headerLabel;
    }

    /** Shows the rows of {@code inputs} only while {@code toggle} is on. */
    private void showOnlyWhen(AbstractButton toggle, JComponent... inputs) {
        showOnlyWhen(toggle::isSelected, inputs);
    }

    /** Shows the rows of {@code inputs} only while {@code condition} holds. */
    private void showOnlyWhen(java.util.function.BooleanSupplier condition, JComponent... inputs) {
        for (SettingRow row : settingRows) {
            for (JComponent input : inputs) {
                if (row.input == input) {
                    row.applies = condition;
                }
            }
        }
    }

    /** The four session limits a frame rejection preset sets, in a fixed order. */
    private JSpinner[] frameRejectionSpinners() {
        return new JSpinner[]{spinMinStarCountFraction, spinFwhmSigma, spinEccentricitySigma, spinBrightStarEccentricitySigma};
    }

    private static double[] frameRejectionPresetValues(String preset) {
        if ("Lenient".equals(preset)) {
            return new double[]{0.5, 3.5, 4.5, 4.5};
        }
        if ("Strict".equals(preset)) {
            return new double[]{0.7, 2.0, 2.5, 2.5};
        }
        DetectionConfig defaults = new DetectionConfig();
        return new double[]{defaults.minStarCountFraction, defaults.fwhmSigmaDeviation, defaults.eccentricitySigmaDeviation,
                defaults.brightStarEccentricitySigmaDeviation};
    }

    /** Choosing a preset sets the four limits; editing a limit shows the matching preset, or Custom. */
    private void setupFrameRejectionPreset() {
        cmbFrameRejection.setToolTipText("<html>Lenient: at least 0.5 × the median star count; FWHM 3.5, eccentricity 4.5 sigma.<br>"
                + "Normal: the defaults (0.6 × the median star count; 2.5, 3.0 sigma).<br>Strict: at least 0.7 × the median star count; FWHM 2.0, eccentricity 2.5 sigma.</html>");
        cmbFrameRejection.addActionListener(e -> {
            Object selected = cmbFrameRejection.getSelectedItem();
            if (syncingFrameRejection || selected == null || FRAME_REJECTION_CUSTOM.equals(selected)) {
                return;
            }
            double[] values = frameRejectionPresetValues((String) selected);
            JSpinner[] spinners = frameRejectionSpinners();
            syncingFrameRejection = true;
            try {
                for (int i = 0; i < spinners.length; i++) {
                    setSpinnerValueClamped(spinners[i], values[i]);
                }
            } finally {
                syncingFrameRejection = false;
            }
            syncFrameRejectionPreset();
        });
        for (JSpinner spinner : frameRejectionSpinners()) {
            spinner.addChangeListener(e -> {
                if (!syncingFrameRejection) {
                    syncFrameRejectionPreset();
                }
            });
        }
        syncFrameRejectionPreset();
    }

    private void syncFrameRejectionPreset() {
        JSpinner[] spinners = frameRejectionSpinners();
        String match = FRAME_REJECTION_CUSTOM;
        for (String preset : FRAME_REJECTION_PRESETS) {
            double[] values = frameRejectionPresetValues(preset);
            boolean same = true;
            for (int i = 0; i < spinners.length && same; i++) {
                same = Math.abs(((Number) spinners[i].getValue()).doubleValue() - values[i]) < 1e-9;
            }
            if (same) {
                match = preset;
                break;
            }
        }
        DefaultComboBoxModel<String> model = (DefaultComboBoxModel<String>) cmbFrameRejection.getModel();
        syncingFrameRejection = true;
        try {
            boolean hasCustom = model.getIndexOf(FRAME_REJECTION_CUSTOM) >= 0;
            if (FRAME_REJECTION_CUSTOM.equals(match) && !hasCustom) {
                model.addElement(FRAME_REJECTION_CUSTOM);
            }
            model.setSelectedItem(match);
            if (!FRAME_REJECTION_CUSTOM.equals(match) && hasCustom) {
                model.removeElement(FRAME_REJECTION_CUSTOM);
            }
        } finally {
            syncingFrameRejection = false;
        }
    }

    private JSpinner createSpinner(SpinnerModel model) {
        JSpinner spinner = UiStyle.spinner(model);
        if (model instanceof SpinnerNumberModel) {
            configureSpinnerEditor(spinner);
            spinner.addChangeListener(e -> configureSpinnerEditor(spinner));
        }
        UiStyle.numberInput(spinner);
        return spinner;
    }

    /** Binds an application double with its existing range and explicit runtime or profile owner. */
    private JSpinner addApplicationDouble(JPanel parent, List<ApplicationSettingBinding<?>> bindings,
            String id, String title, String unit, String description, boolean expert,
            java.util.function.Supplier<Double> getter, java.util.function.Consumer<Double> setter,
            double min, double max, double step) {
        JSpinner input = createSpinner(doubleSpinnerModel(getter.get(), min, max, step));
        addApplicationBinding(parent, bindings, new ApplicationSettingBinding<>(
                id, title, unit, description, expert, Double.class, getter, setter,
                () -> ((Number) input.getValue()).doubleValue(),
                value -> setSpinnerValueClamped(input, value.doubleValue())), input);
        return input;
    }

    /** Binds an application integer without adding an engine setting or changing its persistence format. */
    private JSpinner addApplicationInteger(JPanel parent, List<ApplicationSettingBinding<?>> bindings,
            String id, String title, String unit, String description, boolean expert,
            java.util.function.Supplier<Integer> getter, java.util.function.Consumer<Integer> setter,
            int min, int max, int step) {
        JSpinner input = createSpinner(intSpinnerModel(getter.get(), min, max, step));
        addApplicationBinding(parent, bindings, new ApplicationSettingBinding<>(
                id, title, unit, description, expert, Integer.class, getter, setter,
                () -> ((Number) input.getValue()).intValue(),
                value -> setSpinnerValueClamped(input, value.intValue())), input);
        return input;
    }

    /** Binds an application switch without adding an engine setting. */
    private JCheckBox addApplicationCheckbox(JPanel parent, List<ApplicationSettingBinding<?>> bindings,
            String id, String title, String description, boolean expert,
            java.util.function.Supplier<Boolean> getter, java.util.function.Consumer<Boolean> setter) {
        JCheckBox input = new JCheckBox();
        input.setSelected(getter.get());
        addApplicationBinding(parent, bindings, new ApplicationSettingBinding<>(
                id, title, "", description, expert, Boolean.class, getter, setter,
                input::isSelected, input::setSelected), input);
        return input;
    }

    /** Binds a finite set of typed presentation choices without casting the selected item during apply. */
    private <Value> JComboBox<Value> addApplicationChoice(JPanel parent, List<ApplicationSettingBinding<?>> bindings,
            String id, String title, String unit, String description, boolean expert,
            Class<Value> type, java.util.function.Supplier<Value> getter, java.util.function.Consumer<Value> setter,
            Value[] choices) {
        JComboBox<Value> input = new JComboBox<>(choices);
        input.setSelectedItem(getter.get());
        addApplicationBinding(parent, bindings, new ApplicationSettingBinding<>(
                id, title, unit, description, expert, type, getter, setter,
                () -> type.cast(input.getSelectedItem()), input::setSelectedItem), input);
        return input;
    }

    /** Binds a file path, empty for none, to a button that opens a file chooser and a Clear button. */
    private FileSettingField addApplicationFile(JPanel parent, List<ApplicationSettingBinding<?>> bindings,
            String id, String title, String description, boolean expert, FileSettingField input,
            java.util.function.Supplier<String> getter, java.util.function.Consumer<String> setter) {
        input.setPath(getter.get());
        addApplicationBinding(parent, bindings, new ApplicationSettingBinding<>(
                id, title, "", description, expert, String.class, getter, setter,
                input::path, input::setPath), input);
        return input;
    }

    /** Registers application identity, disclosure and load/apply at the row that owns the control. */
    private <Value> void addApplicationBinding(JPanel parent, List<ApplicationSettingBinding<?>> bindings,
            ApplicationSettingBinding<Value> binding, JComponent input) {
        addSettingRow(parent, binding.id(), binding.title(), binding.help(), binding.expert(), input);
        bindings.add(binding);
    }

    /** Builds the experimental stage's controls; conversions affect display only, while profiles keep engine units. */
    private JPanel buildFaintMoversPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 20, 20, 20));
        panel.add(createTabIntro("Digital tracking adds weak signals along trial motions across the kept frames. "
                + "It searches independently of known-object predictions and reports unverified FM (point) and FT (trailed) candidates."));
        cmbFaintMoverMode = addTypedChoice(panel, FaintMoversSettings.MODE, FaintMoversSettings.MODE_NAMES);
        spinFaintMoverMinMotion = createSpinner(doubleSpinnerModel(faintMoverDisplayNumber(jTransientConfig.faintMoverMinDisplacementFwhm), 2, Double.MAX_VALUE, 0.001));
        registerTypedBinding(FaintMoversSettings.MIN_DISPLACEMENT, spinFaintMoverMinMotion, () -> {
            double displayed = ((Number) spinFaintMoverMinMotion.getValue()).doubleValue();
            double current = jTransientConfig.faintMoverMinDisplacementFwhm;
            double stored = storedFromDisplay(displayed, current, v -> v * faintMoverMinimumScale, v -> v / faintMoverMinimumScale);
            return stored == current ? current : Math.max(2, stored);
        }, value -> spinFaintMoverMinMotion.setValue(faintMoverDisplayNumber(value * faintMoverMinimumScale)));
        addSettingRow(panel, FaintMoversSettings.MIN_DISPLACEMENT.id(), FaintMoversSettings.MIN_DISPLACEMENT.title(),
                FaintMoversSettings.MIN_DISPLACEMENT.help(), false, spinFaintMoverMinMotion);
        faintMoverMinInfo = addFaintMoverMotionInfo(spinFaintMoverMinMotion, "Slowest motion equivalents");
        chkFaintMoverAutoMaxSpeed = addTypedCheckbox(panel, FaintMoversSettings.AUTO_MAX_SPEED);
        faintMoverAutoInfo = addFaintMoverMotionInfo(chkFaintMoverAutoMaxSpeed, "Automatic fastest motion status");
        spinFaintMoverMaxSpeed = createSpinner(doubleSpinnerModel(faintMoverDisplayNumber(jTransientConfig.faintMoverMaxSpeedPixelsPerMinute), Double.MIN_VALUE, Double.MAX_VALUE, 0.001));
        registerTypedBinding(FaintMoversSettings.MAX_SPEED, spinFaintMoverMaxSpeed, () -> {
            double displayed = ((Number) spinFaintMoverMaxSpeed.getValue()).doubleValue();
            double current = jTransientConfig.faintMoverMaxSpeedPixelsPerMinute;
            return storedFromDisplay(displayed, current, v -> v * faintMoverSpeedScale, v -> v / faintMoverSpeedScale);
        }, value -> spinFaintMoverMaxSpeed.setValue(faintMoverDisplayNumber(value * faintMoverSpeedScale)));
        addSettingRow(panel, FaintMoversSettings.MAX_SPEED.id(), FaintMoversSettings.MAX_SPEED.title(), FaintMoversSettings.MAX_SPEED.help(), false, spinFaintMoverMaxSpeed);
        faintMoverMaxInfo = addFaintMoverMotionInfo(spinFaintMoverMaxSpeed, "Fastest motion equivalents");
        faintMoverMotion = new FaintMoverMotionView();
        panel.add(faintMoverMotion);
        JSpinner score = addTypedDouble(panel, FaintMoversSettings.MIN_SCORE, Double.MIN_VALUE, Double.MAX_VALUE, 0.5);
        JCheckBox frameLimit = addTypedCheckbox(panel, FaintMoversSettings.FRAME_LIMIT);
        JSpinner cloudSpread = addTypedDouble(panel, FaintMoversSettings.CLOUD_SPREAD, 0.0, Double.MAX_VALUE, 0.01);
        cmbFaintMoverSpeed = addTypedChoice(panel, FaintMoversSettings.SEARCH_SPEED, FAINT_MOVER_SPEEDS);
        spinFaintMoverTimeLimit = createSpinner(doubleSpinnerModel(faintMoverDisplayNumber(jTransientConfig.faintMoverMaxSeconds / 60), Double.MIN_VALUE, Double.MAX_VALUE, 0.01));
        registerTypedBinding(FaintMoversSettings.TIME_LIMIT, spinFaintMoverTimeLimit, () -> {
            double displayed = ((Number) spinFaintMoverTimeLimit.getValue()).doubleValue();
            double current = jTransientConfig.faintMoverMaxSeconds;
            return storedFromDisplay(displayed, current, v -> v / 60, v -> v * 60);
        }, value -> setSpinnerValueClamped(spinFaintMoverTimeLimit, faintMoverDisplayNumber(value / 60)));
        addSettingRow(panel, FaintMoversSettings.TIME_LIMIT.id(), FaintMoversSettings.TIME_LIMIT.title(), FaintMoversSettings.TIME_LIMIT.help(), false, spinFaintMoverTimeLimit);
        faintMoverTimeInfo = addFaintMoverMotionInfo(spinFaintMoverTimeLimit, "Time limit warning");
        showOnlyWhen(() -> selectedFaintMoverMode() != DetectionConfig.FAINT_MOVERS_OFF,
                spinFaintMoverMinMotion, chkFaintMoverAutoMaxSpeed, spinFaintMoverMaxSpeed, score, frameLimit, cloudSpread, cmbFaintMoverSpeed, spinFaintMoverTimeLimit);
        cmbFaintMoverSpeed.setEnabled(jTransientConfig.runsPointFaintMoverSearch());
        cmbFaintMoverMode.addItemListener(e -> {
            if (e.getStateChange() != java.awt.event.ItemEvent.SELECTED) return;
            int mode = selectedFaintMoverMode();
            cmbFaintMoverSpeed.setEnabled(mode == DetectionConfig.FAINT_MOVERS_POINT || mode == DetectionConfig.FAINT_MOVERS_BOTH);
            refreshFaintMoverContext();
        });
        faintMoverGpuStatus = new WrappingHelpLabel("", 560).fillParentWidth();
        faintMoverGpuStatus.setForeground(UiStyle.helpColor());
        faintMoverGpuStatus.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(4), 0, UiStyle.space(4), 0));
        faintMoverGpuStatus.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(faintMoverGpuStatus);
        faintMoverEstimate = new WrappingHelpLabel("", 560).fillParentWidth();
        faintMoverEstimate.setForeground(UiStyle.helpColor());
        faintMoverEstimate.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(faintMoverEstimate);
        panel.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && panel.isShowing()) refreshFaintMoverContext();
        });
        return panel;
    }

    /** Adds wrapping unit/rate information below a motion control without widening the shared input column. */
    private WrappingHelpLabel addFaintMoverMotionInfo(JComponent input, String name) {
        var info = new WrappingHelpLabel("", 160);
        info.getAccessibleContext().setAccessibleName(name);
        ((SettingsRowPanel) rowOf(input).row).setAccessory(info);
        return info;
    }

    /** Keeps converted controls readable; unchanged display values retain the exact canonical profile value. */
    private static double faintMoverDisplayNumber(double value) {
        double bounded = Math.max(Double.MIN_VALUE, Math.min(Double.MAX_VALUE, value));
        return BigDecimal.valueOf(bounded).round(new java.math.MathContext(6, java.math.RoundingMode.HALF_UP)).doubleValue();
    }

    /**
     * The value to store for a control shown in one unit and stored in another: the current value while the display
     * still shows it, otherwise the shortest decimal that the display shows the same way. A conversion then never leaves
     * a tail such as 0.99999889 for 1.0 px/min, just as the decimal spinners keep unconverted settings clean.
     *
     * @param displayed   the number in the control, in display units
     * @param current     the stored value now
     * @param toDisplay   converts a stored value into display units
     * @param fromDisplay converts a display value into stored units
     */
    static double storedFromDisplay(double displayed, double current, java.util.function.DoubleUnaryOperator toDisplay,
                                    java.util.function.DoubleUnaryOperator fromDisplay) {
        double shown = faintMoverDisplayNumber(displayed);
        if (shown == faintMoverDisplayNumber(toDisplay.applyAsDouble(current))) {
            return current;
        }
        double exact = fromDisplay.applyAsDouble(displayed);
        if (!Double.isFinite(exact) || exact == 0) {
            return exact;
        }
        BigDecimal value = BigDecimal.valueOf(exact);
        for (int digits = 1; digits <= 17; digits++) {
            double candidate = value.round(new java.math.MathContext(digits, java.math.RoundingMode.HALF_UP)).doubleValue();
            if (faintMoverDisplayNumber(toDisplay.applyAsDouble(candidate)) == shown) {
                return candidate;
            }
        }
        return exact;
    }

    /** Refreshes the faint-mover units, estimates and motion pictures on the EDT. */
    private void refreshFaintMoverContext() {
        refreshFaintMoverText();
        refreshMotionPictures();
    }

    /**
     * Shows the speeds searched on the session's middle kept frame: the fastest of each search that runs (the
     * automatic estimate, or the setting) and the slowest, as the estimates above work them out.
     */
    private void refreshMotionPictures() {
        if (faintMoverMotion == null) return;
        int mode = selectedFaintMoverMode();
        faintMoverMotion.setVisible(mode != DetectionConfig.FAINT_MOVERS_OFF);
        if (mode == DetectionConfig.FAINT_MOVERS_OFF) return;
        var owner = sessions.current();
        var files = owner == null ? new FitsFileInformation[0] : owner.getFiles();
        File middle = middleKeptFrame(owner, files);
        if (middle == null) {
            faintMoverMotion.update(null, FaintMoverMotionView.Inputs.unavailable("Import frames to see the motion on the sky."));
            return;
        }
        var session = FaintMoverRuntimeEstimate.importedSession(files);
        double starSize = faintMoverStarSize(owner);
        boolean assumed = !(Double.isFinite(starSize) && starSize > 0);
        double width = assumed ? FaintMoverRuntimeEstimate.ASSUMED_FWHM_PIXELS : starSize;
        double[] exposures = java.util.Arrays.stream(files).filter(java.util.Objects::nonNull)
                .mapToDouble(f -> f.getExposureDurationMillis() / 60000.0).filter(m -> m > 0).sorted().toArray();
        double exposure = exposures.length == 0 ? Double.NaN : exposures[exposures.length / 2];
        GpuDiagnostics.ResolvedStatus gpuStatus = resolveFaintMoverGpuStatus();
        int maxMotions = effectiveFaintMoverMaxMotions(gpuStatus);
        boolean auto = jTransientConfig.faintMoverAutoMaxSpeed;
        List<FaintMoverMotionView.Fastest> fastest = new ArrayList<>();
        double span = session.hasSpan() ? session.spanMinutes() : Double.NaN;
        double slowest = jTransientConfig.faintMoverMinDisplacementFwhm * width;
        String slowestSource = "your Slowest motion";
        if (mode != DetectionConfig.FAINT_MOVERS_TRAIL) {
            var autoSpeed = auto ? FaintMoverRuntimeEstimate.autoMaxSpeed(files, jTransientConfig, starSize, maxMotions) : null;
            fastest.add(new FaintMoverMotionView.Fastest("Point", autoSpeed != null ? autoSpeed.speedPixelsPerMinute()
                    : jTransientConfig.faintMoverMaxSpeedPixelsPerMinute, autoSpeed != null ? "automatic, estimated" : "your Fastest motion",
                    FaintMoverMotionView.POINT));
        }
        if (mode == DetectionConfig.FAINT_MOVERS_TRAIL || mode == DetectionConfig.FAINT_MOVERS_BOTH) {
            var trail = FaintMoverRuntimeEstimate.trailEstimate(files, jTransientConfig, starSize, maxMotions,
                    effectiveFaintMoverGpuSpeedup(gpuStatus));
            if (trail.unavailableReason() == null) {
                fastest.add(new FaintMoverMotionView.Fastest("Trailed", trail.maxSpeedPixelsPerMinute(),
                        auto ? "automatic, estimated" : "your Fastest motion, at most 6 star widths per exposure", FaintMoverMotionView.TRAILED));
                if (mode == DetectionConfig.FAINT_MOVERS_TRAIL) {
                    slowest = trail.minSpeedPixelsPerMinute() * span;
                    slowestSource = "trailed search: 2 star widths per exposure";
                }
            } else if (mode == DetectionConfig.FAINT_MOVERS_TRAIL) {
                faintMoverMotion.update(middle, FaintMoverMotionView.Inputs.unavailable(trail.unavailableReason()));
                return;
            }
        }
        faintMoverMotion.update(middle, new FaintMoverMotionView.Inputs(null, session.midMinutes(), span, exposure, width,
                assumed, faintMoverAngularScale, fastest, slowest, slowestSource));
    }

    /** The middle of the session's kept frames in time order, or null without frames. */
    private static File middleKeptFrame(ProcessingSession owner, FitsFileInformation[] files) {
        if (owner == null || files == null || files.length == 0) return null;
        boolean[] excluded = owner.getExcludedFrames().flags(files);
        List<FitsFileInformation> kept = new ArrayList<>();
        for (int i = 0; i < files.length; i++) if (files[i] != null && !excluded[i]) kept.add(files[i]);
        if (kept.isEmpty()) return null;
        kept.sort(java.util.Comparator.comparingLong(FitsFileInformation::getObservationTimestamp));
        return new File(kept.get(kept.size() / 2).getFilePath());
    }

    /** Refreshes metadata-only units and estimates on the EDT, preserving the canonical setting and saved baseline. */
    private void refreshFaintMoverText() {
        if (spinFaintMoverMaxSpeed == null || faintMoverMinInfo == null || faintMoverMaxInfo == null || faintMoverEstimate == null) return;
        var owner = sessions.current();
        var files = owner == null ? new FitsFileInformation[0] : owner.getFiles();
        var session = FaintMoverRuntimeEstimate.importedSession(files);
        double starSize = faintMoverStarSize(owner);
        // The unit conversion of the speed controls uses the measured width only: a setting must not change how
        // another one is stored. The previews below use the width the next run will use.
        double measuredStarSize = measuredFaintMoverStarSize(owner);
        double displacementScale = session.hasSpan() ? session.spanMinutes()
                / (Double.isFinite(measuredStarSize) ? measuredStarSize : FaintMoverRuntimeEstimate.ASSUMED_FWHM_PIXELS) : 1;
        faintMoverAngularScale = FaintMoverRuntimeEstimate.angularPixelScale(files);
        double maximumScale = Double.isFinite(faintMoverAngularScale) ? faintMoverAngularScale : 1;
        double minimumScale = session.hasSpan() ? maximumScale / displacementScale : 1;
        // The fastest motion has no floor from the session: a value at or below this session's slowest motion stays valid,
        // the page notes it, and the run skips the search and says why, so a short session never blocks the other actions.
        if (Double.compare(maximumScale, faintMoverSpeedScale) != 0
                || Double.compare(minimumScale, faintMoverMinimumScale) != 0) {
            boolean previous = suppressAutoApply;
            suppressAutoApply = true;
            try {
                faintMoverSpeedScale = maximumScale;
                faintMoverMinimumScale = minimumScale;
                ((SpinnerNumberModel) spinFaintMoverMinMotion.getModel()).setMinimum(faintMoverDisplayNumber(2 * minimumScale));
                // Keep legacy out-of-range values visible for correction; a context change never rewrites the profile.
                spinFaintMoverMinMotion.setValue(faintMoverDisplayNumber(jTransientConfig.faintMoverMinDisplacementFwhm * minimumScale));
                spinFaintMoverMaxSpeed.setValue(faintMoverDisplayNumber(jTransientConfig.faintMoverMaxSpeedPixelsPerMinute * maximumScale));
                for (var row : settingRows) if (savedConfig != null) {
                    if (row.input == spinFaintMoverMaxSpeed) row.setSavedValue(faintMoverDisplayNumber(savedConfig.faintMoverMaxSpeedPixelsPerMinute * maximumScale));
                    else if (row.input == spinFaintMoverMinMotion) row.setSavedValue(faintMoverDisplayNumber(savedConfig.faintMoverMinDisplacementFwhm * minimumScale));
                    else continue;
                    row.refresh();
                }
            } finally { suppressAutoApply = previous; }
        }
        double minimumRate = session.hasSpan() ? jTransientConfig.faintMoverMinDisplacementFwhm / displacementScale : Double.NaN;
        String rateUnit = Double.isFinite(faintMoverAngularScale) ? "arcsec/min" : "px/min";
        faintMoverMinInfo.setText("<html>" + (session.hasSpan() ? rateUnit + " (est.)<br>"
                + faintMoverRate(minimumRate, "px/min", true) : "FWHM/session<br>Session times unavailable")
                + "<br>Minimum: 2 FWHM/session</html>");
        int mode = selectedFaintMoverMode();
        if (cmbFaintMoverSpeed != null) {
            cmbFaintMoverSpeed.setEnabled(mode == DetectionConfig.FAINT_MOVERS_POINT || mode == DetectionConfig.FAINT_MOVERS_BOTH);
        }
        if (mode == DetectionConfig.FAINT_MOVERS_OFF) {
            if (faintMoverGpuStatus != null) faintMoverGpuStatus.setHtml("");
            faintMoverEstimate.setText("<html>Faint-mover search is off.</html>");
            return;
        }
        GpuDiagnostics.ResolvedStatus gpuStatus = resolveFaintMoverGpuStatus();
        int maxMotions = effectiveFaintMoverMaxMotions(gpuStatus);
        double timeLimitSeconds = jTransientConfig.faintMoverMaxSeconds;
        double gpuSpeedup = effectiveFaintMoverGpuSpeedup(gpuStatus);
        updateFaintMoverGpuStatusLabel(gpuStatus);

        boolean autoEnabled = jTransientConfig.faintMoverAutoMaxSpeed;
        spinFaintMoverMaxSpeed.setEnabled(!autoEnabled);
        if (mode == DetectionConfig.FAINT_MOVERS_TRAIL) {
            var trailEst = FaintMoverRuntimeEstimate.trailEstimate(files, jTransientConfig, starSize, maxMotions, gpuSpeedup);
            if (trailEst.unavailableReason() != null) {
                faintMoverMinInfo.setText("<html>At least two star widths per exposure</html>");
                faintMoverAutoInfo.setText(autoEnabled ? "<html>Up to six star widths per exposure, limited by the trial count</html>"
                        : "<html>Uses the rate below, up to six star widths per exposure</html>");
                faintMoverMaxInfo.setText("<html>" + rateUnit + (autoEnabled ? " (automatic)" : "") + "</html>");
                faintMoverTimeInfo.setText("<html>A time limit may leave partial coverage</html>");
                faintMoverEstimate.setText("<html>" + trailEst.unavailableReason() + "</html>");
            } else {
                String minRateText = shortRate(trailEst.minSpeedPixelsPerMinute() * maximumScale, rateUnit)
                        + (Double.isFinite(faintMoverAngularScale)
                        ? " (" + shortRate(trailEst.minSpeedPixelsPerMinute(), "px/min") + ")" : "");
                faintMoverMinInfo.setText("<html>" + minRateText + "<br>Fixed at 2 star widths per "
                        + exposureText(trailEst.exposureMinutes()) + " frame</html>");
                String activeMaxText = "About " + shortRate(trailEst.maxSpeedPixelsPerMinute() * maximumScale, rateUnit)
                        + (Double.isFinite(faintMoverAngularScale)
                        ? " (" + shortRate(trailEst.maxSpeedPixelsPerMinute(), "px/min") + ")" : "");
                if (autoEnabled) {
                    String detail = trailEst.cappedByMotionLimit()
                            ? String.format(java.util.Locale.ROOT, "<br>Capped at %,d anisotropic motions (6 star widths would be %s)",
                                    trailEst.maxMotions(), shortRate(trailEst.requestedMaxSpeedPixelsPerMinute() * maximumScale, rateUnit))
                            : String.format(java.util.Locale.ROOT, "<br>Up to %.0f star widths per frame (%,.0f anisotropic motions)",
                                    FaintMoverRuntimeEstimate.MAX_TRAIL_FWHM, trailEst.motions());
                    faintMoverAutoInfo.setText("<html>" + activeMaxText + detail + "</html>");
                } else {
                    faintMoverAutoInfo.setText("<html>Manual fastest motion below is used (clamped to 6 star widths/frame)</html>");
                }
                double trailPx = trailEst.maxSpeedPixelsPerMinute() * trailEst.exposureMinutes();
                double trailFwhm = trailPx / trailEst.fwhmPixels();
                faintMoverMaxInfo.setText("<html>" + rateUnit + (autoEnabled ? " (automatic)" : "")
                        + (Double.isFinite(faintMoverAngularScale)
                        ? "<br>" + faintMoverRate(trailEst.maxSpeedPixelsPerMinute(), "px/min", autoEnabled) : "<br>No usable WCS")
                        + String.format(java.util.Locale.ROOT, "<br>Trail %.0f px = %.1f star widths per %s frame",
                                trailPx, trailFwhm, exposureText(trailEst.exposureMinutes()))
                        + (trailEst.exceededMotionLimit() ? "<br><font color='" + warningHex() + "'>Over the search limit (est.): "
                                + "highest ≈ " + shortRate(trailEst.highestSpeedPixelsPerMinute() * maximumScale, rateUnit) + "</font>" : "")
                        + "</html>");
                if (faintMoverTimeInfo != null) {
                    if (Double.isFinite(timeLimitSeconds) && timeLimitSeconds > 0 && trailEst.estimatedSeconds() > timeLimitSeconds) {
                        faintMoverTimeInfo.setText("<html><font color='" + warningHex()
                                + "'>Likely to exceed limit: search may stop with partial coverage</font></html>");
                    } else if (Double.isFinite(timeLimitSeconds) && timeLimitSeconds > 0 && trailEst.estimatedSeconds() * 2.0 > timeLimitSeconds) {
                        faintMoverTimeInfo.setText("<html><font color='" + warningHex()
                                + "'>May approach time limit depending on seeing and kept frames</font></html>");
                    } else {
                        faintMoverTimeInfo.setText("");
                    }
                }
                faintMoverEstimate.setText("<html>" + FaintMoverRuntimeEstimate.describeTrail(trailEst, files, timeLimitSeconds) + "</html>");
            }
            return;
        }
        var autoSpeed = autoEnabled ? FaintMoverRuntimeEstimate.autoMaxSpeed(files, jTransientConfig, starSize, maxMotions) : null;
        DetectionConfig effectiveConfig = jTransientConfig;
        if (autoSpeed != null) {
            effectiveConfig = jTransientConfig.clone();
            effectiveConfig.faintMoverMaxSpeedPixelsPerMinute = autoSpeed.speedPixelsPerMinute();
        }
        double maximumRate = effectiveConfig.faintMoverMaxSpeedPixelsPerMinute;
        if (faintMoverAutoInfo != null) {
            if (!autoEnabled) {
                faintMoverAutoInfo.setText("<html>Manual fastest motion below is used</html>");
            } else if (autoSpeed == null) {
                faintMoverAutoInfo.setText("<html>Frames without exposure times: the run searches up to Fastest motion below</html>");
            } else {
                String activeText = "About " + shortRate(autoSpeed.speedPixelsPerMinute() * maximumScale, rateUnit)
                        + (Double.isFinite(faintMoverAngularScale)
                        ? " (" + shortRate(autoSpeed.speedPixelsPerMinute(), "px/min") + ")" : "");
                String detailText = autoSpeed.cappedByMotionLimit()
                        ? String.format(java.util.Locale.ROOT, "<br>Below the %,d-motion limit (2 star widths per frame would be %s)",
                                autoSpeed.maxMotions(), shortRate(autoSpeed.pointSpeedPixelsPerMinute() * maximumScale, rateUnit))
                        : String.format(java.util.Locale.ROOT, "<br>%.0f star widths per frame",
                                FaintMoverRuntimeEstimate.POINT_TRAIL_FWHM);
                String widthText = jTransientConfig.starFwhmPixels > 0
                        ? String.format(java.util.Locale.ROOT, ", star width %.2f px from the settings", starSize)
                        : Double.isFinite(starSize)
                        ? String.format(java.util.Locale.ROOT, ", star width %.2f px from the last run", starSize)
                        : String.format(java.util.Locale.ROOT, ", star width assumed %.1f px until Auto-Tune or a run measures it",
                                FaintMoverRuntimeEstimate.ASSUMED_FWHM_PIXELS);
                faintMoverAutoInfo.setText("<html>" + activeText + detailText + widthText
                        + "<br>The run chooses the final speed and may lower it for memory or the time limit; the report says why</html>");
            }
        }

        boolean belowSlowest = Double.isFinite(minimumRate) && !(maximumRate > minimumRate);
        var limit = FaintMoverRuntimeEstimate.motionLimit(files, effectiveConfig, starSize, maxMotions);
        boolean tooFast = !belowSlowest && limit != null && limit.exceeded();
        var trail = FaintMoverRuntimeEstimate.trail(files, effectiveConfig, starSize);
        faintMoverMaxInfo.setText("<html>" + rateUnit
                + (autoEnabled ? " (manual fallback)" : "")
                + (Double.isFinite(faintMoverAngularScale)
                ? "<br>" + faintMoverRate(maximumRate, "px/min", autoSpeed != null) : "<br>No usable WCS")
                + (belowSlowest ? "<br>Not above the slowest (est.): the run skips the search" : "")
                + (tooFast ? "<br><font color='" + warningHex() + "'>Over the search limit (est.): the run skips the search. "
                        + "Highest ≈ " + shortRate(limit.highestSpeedPixelsPerMinute() * maximumScale, rateUnit) + "</font>" : "")
                + (trail == null ? "" : String.format(java.util.Locale.ROOT, "<br>Trail %.0f px = %.1f star widths per %s frame",
                        trail.trailPixels(), trail.trailStarWidths(), exposureText(trail.exposureMinutes())))
                + (trail != null && trail.beyondPoint() ? "<br><font color='" + warningHex() + "'>Point search: above "
                        + shortRate(trail.pointSpeedPixelsPerMinute() * maximumScale, rateUnit)
                        + String.format(java.util.Locale.ROOT, " (%.0f star widths) much of a trail's light is lost</font>",
                        FaintMoverRuntimeEstimate.POINT_TRAIL_FWHM) : "") + "</html>");
        if (faintMoverTimeInfo != null) {
            var assessment = FaintMoverRuntimeEstimate.timeAssessment(files, effectiveConfig, starSize,
                    maxMotions, timeLimitSeconds, gpuSpeedup);
            if (autoSpeed != null) {
                // The run times a sample of its search and lowers the automatic speed to fit the limit.
                faintMoverTimeInfo.setText("<html>The run lowers the automatic fastest motion to finish within this limit, "
                        + "but not below Fastest motion</html>");
            } else if (assessment != null && assessment.likelyToExceed()) {
                faintMoverTimeInfo.setText("<html><font color='" + warningHex() + "'>Likely to exceed limit (est. "
                        + assessment.rangeText() + "): search may stop with partial coverage</font></html>");
            } else if (assessment != null && assessment.mayExceed()) {
                faintMoverTimeInfo.setText("<html><font color='" + warningHex() + "'>May approach or exceed limit (est. "
                        + assessment.rangeText() + ")</font></html>");
            } else {
                faintMoverTimeInfo.setText("");
            }
        }
        spinFaintMoverMinMotion.getAccessibleContext().setAccessibleDescription(FaintMoversSettings.MIN_DISPLACEMENT.help()
                + " " + faintMoverMinInfo.getText().replaceAll("<[^>]*>", " "));
        spinFaintMoverMaxSpeed.getAccessibleContext().setAccessibleDescription(FaintMoversSettings.MAX_SPEED.help()
                + " " + faintMoverMaxInfo.getText().replaceAll("<[^>]*>", " "));
        if (spinFaintMoverTimeLimit != null && faintMoverTimeInfo != null) {
            spinFaintMoverTimeLimit.getAccessibleContext().setAccessibleDescription(FaintMoversSettings.TIME_LIMIT.help()
                    + " " + faintMoverTimeInfo.getText().replaceAll("<[^>]*>", " "));
        }
        if (mode == DetectionConfig.FAINT_MOVERS_BOTH) {
            var trailEst = FaintMoverRuntimeEstimate.trailEstimate(files, jTransientConfig, starSize, maxMotions, gpuSpeedup);
            String pointEstimate = FaintMoverRuntimeEstimate.describe(files, effectiveConfig, starSize, maxMotions, timeLimitSeconds, gpuSpeedup);
            String trailEstimate = FaintMoverRuntimeEstimate.describeTrail(trailEst, files, timeLimitSeconds);
            String scaleNote = !Double.isFinite(faintMoverAngularScale) ? "No usable WCS (using pixel rates)."
                    : String.format(java.util.Locale.ROOT, "WCS scale: %.4f″/px.", faintMoverAngularScale);
            faintMoverEstimate.setText("<html><b>Point search:</b> " + pointEstimate
                    + "<br><br><b>Trailed search:</b> " + trailEstimate + " " + scaleNote + "</html>");
        } else {
            faintMoverEstimate.setText(faintMoverEstimateText(files, effectiveConfig, starSize, maxMotions, timeLimitSeconds, gpuSpeedup));
        }
    }

    /** The faint-mover mode currently selected in the mode chooser, or the configuration's effective mode before construction. */
    private int selectedFaintMoverMode() {
        Object selected = cmbFaintMoverMode == null ? null : cmbFaintMoverMode.getSelectedItem();
        return selected instanceof Integer mode ? mode : jTransientConfig.effectiveFaintMoverMode();
    }

    /** Re-evaluates faint-mover compute status and runtime estimates after Astrometry/GPU config changes. */
    void refreshGpuContext() {
        refreshFaintMoverContext();
    }

    /** Cancels background GPU probing started for the Faint Movers estimate label. */
    void close() {
        SwingWorker<GpuDiagnostics.ProbeSummary, Void> worker = faintMoverGpuProbeWorker;
        faintMoverGpuProbeWorker = null;
        if (worker != null) {
            worker.cancel(true);
        }
    }

    private GpuDiagnostics.ResolvedStatus resolveFaintMoverGpuStatus() {
        if (appConfigSupplier == null) return null;
        AppConfig appCfg = appConfigSupplier.get();
        ComputeOptions opts = ComputeOptionsMapper.from(appCfg);
        if (opts.mode() == ComputeMode.CPU) {
            return GpuDiagnostics.resolveFromProbe(opts, null, cpuWorkersForEstimate());
        }
        if (latestFaintMoverGpuProbe == null) {
            probeFaintMoverGpuAsync();
            return null;
        }
        return GpuDiagnostics.resolveFromProbe(opts, latestFaintMoverGpuProbe, cpuWorkersForEstimate());
    }

    private void probeFaintMoverGpuAsync() {
        if (faintMoverGpuProbeWorker != null || closing.getAsBoolean()) return;
        SwingWorker<GpuDiagnostics.ProbeSummary, Void> worker = new SwingWorker<>() {
            @Override protected GpuDiagnostics.ProbeSummary doInBackground() {
                return GpuDiagnostics.probeDevices();
            }

            @Override protected void done() {
                if (faintMoverGpuProbeWorker == this) faintMoverGpuProbeWorker = null;
                if (isCancelled() || closing.getAsBoolean()) return;
                try {
                    latestFaintMoverGpuProbe = get();
                } catch (Exception e) {
                    latestFaintMoverGpuProbe = new GpuDiagnostics.ProbeSummary(List.of(), "OpenCL probe failed");
                }
                refreshFaintMoverContext();
            }
        };
        faintMoverGpuProbeWorker = worker;
        worker.execute();
    }

    private int effectiveFaintMoverMaxMotions(GpuDiagnostics.ResolvedStatus status) {
        if (status != null) return status.maxMotions();
        if (appConfigSupplier != null && ComputeOptionsMapper.from(appConfigSupplier.get()).mode() != ComputeMode.CPU) {
            return io.github.ppissias.jtransient.core.FaintMoverSearch.MAX_MOTIONS_GPU;
        }
        return FaintMoverRuntimeEstimate.MAX_MOTIONS;
    }

    private static double effectiveFaintMoverGpuSpeedup(GpuDiagnostics.ResolvedStatus status) {
        return status != null && status.usingGpu() ? status.cachedSpeedup() : Double.NaN;
    }

    private void updateFaintMoverGpuStatusLabel(GpuDiagnostics.ResolvedStatus status) {
        if (faintMoverGpuStatus == null) return;
        if (appConfigSupplier == null) {
            faintMoverGpuStatus.setHtml("");
            return;
        }
        if (status == null) {
            faintMoverGpuStatus.setHtml("First pass compute: checking OpenCL devices...");
            return;
        }
        String extra = Double.isFinite(status.cachedSpeedup()) && status.usingGpu()
                ? String.format(java.util.Locale.ROOT, " · %.1f× vs CPU · limit %,d motions", status.cachedSpeedup(), status.maxMotions())
                : String.format(java.util.Locale.ROOT, " · limit %,d motions", status.maxMotions());
        faintMoverGpuStatus.setHtml(escapeHtml("First pass compute: " + status.statusLine() + extra + "."));
    }

    private static String escapeHtml(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static int cpuWorkersForEstimate() {
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    /** A rate to two decimals, "0.83 arcsec/min", or three significant digits below 0.1. */
    private static String shortRate(double value, String unit) {
        return String.format(java.util.Locale.ROOT, value >= 0.1 ? "%.2f %s" : "%.3g %s", value, unit);
    }

    /** An exposure as "120 s" or "5.0 min". */
    private static String exposureText(double minutes) {
        return minutes < 5 ? String.format(java.util.Locale.ROOT, "%.0f s", minutes * 60) : String.format(java.util.Locale.ROOT, "%.1f min", minutes);
    }

    /** The theme's warning colour as an HTML colour. */
    private static String warningHex() {
        Color color = UIManager.getColor("Actions.Yellow");
        return String.format("#%06x", (color != null ? color : new Color(0xE0A030)).getRGB() & 0xFFFFFF);
    }

    /**
     * The star width the next run will use, as far as is known before it: Star Width from the settings, which Auto-Tune
     * sets; otherwise the width the session's last detection run or restored report measured; NaN when none is known.
     */
    private double faintMoverStarSize(ProcessingSession owner) {
        if (jTransientConfig.starFwhmPixels > 0 && Double.isFinite(jTransientConfig.starFwhmPixels)) {
            return jTransientConfig.starFwhmPixels;
        }
        return measuredFaintMoverStarSize(owner);
    }

    /** The star width the session's last detection run or restored report measured, or NaN when none is known. */
    private static double measuredFaintMoverStarSize(ProcessingSession owner) {
        var overlay = owner == null ? null : owner.getFaintMoverOverlay();
        return overlay == null ? Double.NaN : overlay.starSizePixels();
    }

    /** Formats display-only rates without presenting unavailable timing or WCS as a numeric measurement. */
    private static String faintMoverRate(double value, String unit, boolean estimated) {
        return Double.isFinite(value) ? (estimated ? "≈ " : "") + String.format(java.util.Locale.ROOT, "%.5g %s", value, unit)
                : unit + ": unavailable";
    }

    /** Shows concise metadata-based runtime, memory, and pixel-scale guidance. */
    private String faintMoverEstimateText(FitsFileInformation[] files, DetectionConfig effectiveConfig, double starSize,
                                          int maxMotions, double timeLimitSeconds, double gpuSpeedup) {
        String scaleNote = !Double.isFinite(faintMoverAngularScale) ? "No usable WCS (using pixel rates)."
                : String.format(java.util.Locale.ROOT, "WCS scale: %.4f″/px.", faintMoverAngularScale);
        return "<html>" + FaintMoverRuntimeEstimate.describe(files, effectiveConfig, starSize,
                maxMotions, timeLimitSeconds, gpuSpeedup) + " " + scaleNote + "</html>";
    }

    /** Adds a typed boolean row using the same model later shared with the Overview analysis switch. */
    private JCheckBox addTypedCheckbox(JPanel parent, DetectionSetting<Boolean> setting) {
        JCheckBox input = new JCheckBox();
        input.setSelected(setting.read(jTransientConfig));
        addTypedBinding(parent, setting, input, input::isSelected, input::setSelected);
        return input;
    }

    /** Binds a double-valued engine field while retaining the existing GUI range and editor behavior. */
    private JSpinner addTypedDouble(JPanel parent, DetectionSetting<Double> setting, double min, double max, double step) {
        JSpinner input = createSpinner(doubleSpinnerModel(setting.read(jTransientConfig), min, max, step));
        addTypedBinding(parent, setting, input, () -> ((Number) input.getValue()).doubleValue(),
                value -> setSpinnerValueClamped(input, value.doubleValue()));
        return input;
    }

    /**
     * Binds an integer engine field whose values are the positions of a few labelled choices; the list holds the stored
     * values and shows their labels.
     */
    private JComboBox<Integer> addTypedChoice(JPanel parent, DetectionSetting<Integer> setting, String[] labels) {
        Integer[] values = new Integer[labels.length];
        for (int i = 0; i < labels.length; i++) {
            values[i] = i;
        }
        JComboBox<Integer> input = new JComboBox<>(values);
        input.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                                                          boolean focused) {
                Object label = value instanceof Integer choice && choice >= 0 && choice < labels.length ? labels[choice] : value;
                return super.getListCellRendererComponent(list, label, index, selected, focused);
            }
        });
        UiStyle.inputWidth(input, 110);
        java.util.function.Consumer<Integer> display = value -> input.setSelectedItem(Math.max(0, Math.min(labels.length - 1, value)));
        display.accept(setting.read(jTransientConfig));
        addTypedBinding(parent, setting, input, () -> (Integer) input.getSelectedItem(), display);
        return input;
    }

    /** Binds an integer-valued engine field without changing the persisted numeric type. */
    private JSpinner addTypedInteger(JPanel parent, DetectionSetting<Integer> setting, int min, int max, int step) {
        JSpinner input = createSpinner(intSpinnerModel(setting.read(jTransientConfig), min, max, step));
        addTypedBinding(parent, setting, input, () -> ((Number) input.getValue()).intValue(),
                value -> setSpinnerValueClamped(input, value.intValue()));
        return input;
    }

    /** Registers identity, disclosure and typed load/apply together so page moves need no separate copy lists. */
    private <Value> void addTypedBinding(JPanel parent, DetectionSetting<Value> setting, JComponent input,
            java.util.function.Supplier<Value> current, java.util.function.Consumer<Value> display) {
        registerTypedBinding(setting, input, current, display);
        addSettingRow(parent, setting.id(), setting.title(), setting.help(), setting.expert(), input);
    }

    /** Registers one typed engine binding and its numeric editor for rule-driven alignment. */
    private <Value> void registerTypedBinding(DetectionSetting<Value> setting, JComponent input,
            java.util.function.Supplier<Value> current, java.util.function.Consumer<Value> display) {
        typedBindings.add(new DetectionSettingBinding<>(setting, current, display));
        if (input instanceof JSpinner spinner) {
            detectionInputs.put(setting.id(), spinner);
        }
    }

    /** Adds a setting row (title, description, input and reset button) and registers it with the navigator. */
    private void addSettingRow(JPanel parent, String id, String title, String description, boolean expert, JComponent input) {
        JLabel titleLabel = new JLabel(title);
        JPanel inputWrapper = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), 0));
        inputWrapper.add(input);
        SettingsRowPanel row = new SettingsRowPanel(titleLabel, description, inputWrapper, settingsControlColumn);
        SettingRow setting = new SettingRow(parent, row, titleLabel, id, title, description, expert, input);
        row.setResetButton(setting.resetButton());
        parent.add(row);
        settingRows.add(setting);
        if (input instanceof JSpinner) {
            inputTitles.put((JSpinner) input, title);
        }
        navigator.registerRow(setting);
    }

    /**
     * Commits the fields with valid text and copies every setting into the session configuration, in place, so the
     * hidden settings keep their loaded values. Returns what was moved to keep a pair of settings in order.
     */
    private List<String> applySettingsToMemory() {
        boolean wasSuppressed = suppressAutoApply;
        suppressAutoApply = true;
        List<String> adjustments;
        try {
            commitAllSpinners();
            adjustments = normalizeDependentSpinners();

            typedBindings.forEach(binding -> binding.applyTo(jTransientConfig));

            tuningBindings.forEach(ApplicationSettingBinding::apply);
            reportBindings.forEach(ApplicationSettingBinding::apply);
            visualizationBindings.forEach(ApplicationSettingBinding::apply);
        } finally {
            suppressAutoApply = wasSuppressed;
        }
        publishActiveSettings();
        return adjustments;
    }

    /** Pushes the auto-tuned detection values to the readout on the main window. */
    private void publishActiveSettings() {
        if (spinDetectionSigma == null || spinMasterSigma == null || spinMaxMaskOverlapFraction == null || spinStarJitter == null) {
            return;
        }
        readout.showEnabledAnalyses(AnalysisScopeText.analyses(jTransientConfig));
        readout.showActiveDetectionSettings(jTransientConfig);
        if (faintMoverEstimate != null) refreshFaintMoverContext();
    }

    /** Puts each pair of settings back in order by moving the one its rule names, and says what was moved. */
    private List<String> normalizeDependentSpinners() {
        DetectionConfig draft = jTransientConfig.clone();
        typedBindings.forEach(binding -> binding.applyTo(draft));
        List<String> adjustments = new ArrayList<>();
        for (DetectionConfigRules.Adjustment change : DetectionConfigRules.align(draft, DetectionConfigRules.Operation.CONFIGURATION).adjustments()) {
            JSpinner moved = detectionInputs.get(change.field());
            if (moved == null) throw new IllegalStateException("No GUI binding for aligned field " + change.field());
            moved.setValue(change.newValue().doubleValue());
            adjustments.add(DetectionSettingsPresentation.adjustment(change, formatSpinnerValue(moved)));
        }
        return adjustments;
    }

    /** Shows configuration-only advice and applies reviewed-policy changes only after explicit confirmation. */
    private void reviewRules() {
        DetectionConfig config = checkedSettings("Review did not start.");
        if (config == null) return;
        List<DetectionConfigRules.Issue> issues = DetectionConfigRules.validate(config, DetectionConfigRules.Operation.CONFIGURATION);
        DetectionConfigRules.Alignment aligned = DetectionConfigRules.align(config, DetectionConfigRules.Operation.CONFIGURATION,
                DetectionConfigRules.AlignmentPolicy.REVIEWED_CONSISTENCY);
        String diagnostics = issues.isEmpty() ? "No configuration-only issues. Dataset readiness is checked during analysis."
                : String.join("\n\n", issues.stream().map(issue -> issue.severity() + " / " + issue.stage() + " / " + issue.ruleId() + ": "
                        + DetectionSettingsPresentation.issue(issue) + "\nFields: " + String.join(", ", issue.fields())).toList());
        String proposed = aligned.adjustments().isEmpty() ? ""
                : "\n\nOptional changes (not yet applied):\n" + String.join("\n", aligned.adjustments().stream()
                        .map(change -> DetectionSettingsPresentation.title(change.field()) + ": " + change.oldValue() + " → " + change.newValue()).toList())
                + "\n\nOnly these changes will be applied. Star caps, jitter and persisted annulus factors are not changed.";
        JTextArea text = new JTextArea(diagnostics + proposed, 17, 68);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        if (aligned.adjustments().isEmpty()) {
            JOptionPane.showMessageDialog(this, new JScrollPane(text), "Shared settings rules", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int choice = JOptionPane.showOptionDialog(this, new JScrollPane(text), "Shared settings rules",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new Object[]{"Align listed changes", "Keep settings"}, "Keep settings");
        if (choice != 0) return;
        jTransientConfig = aligned.config();
        updateSpinnersFromConfig(jTransientConfig);
        applySettingsToMemory();
        updateSavedState();
        showFooterNote("Reviewed consistency changes applied in memory; Save keeps them for the next start.");
    }

    private void commitAllSpinners() {
        commitSpinners(this);
    }

    private static void commitSpinners(Container container) {
        for (Component c : container.getComponents()) {
            if (c instanceof JSpinner) {
                try {
                    ((JSpinner) c).commitEdit();
                } catch (Exception ignored) {
                    // Invalid text stays in its field and the setting keeps its value; saves and runs
                    // (checkedSettings) refuse to start until the text is corrected.
                }
            } else if (c instanceof Container) {
                commitSpinners((Container) c);
            }
        }
    }

    /** A detection run's tracks reached the session: the stretch preview shows them. */
    void lastRunChanged() {
        stretchSamples.sourceChanged();
    }

    /** A new session, or none: the Overview shows it, and the master stack of the last one is dropped. */
    void sessionChanged(FitsFileInformation[] filesInfo) {
        stretchSamples.sourceChanged();
        if (faintMoverMotion != null) faintMoverMotion.forgetFrame();
        if (faintMoverSky != null) faintMoverSky.removeListener(faintMoverSkyListener);
        var owner = sessions.current();
        faintMoverSky = owner == null ? null : owner.getSkyCatalogue();
        if (faintMoverSky != null) faintMoverSky.addListener(faintMoverSkyListener);
        refreshFaintMoverContext();
        if (filesInfo.length == 0) {
            overviewPanel.setSession(sessions.current(), null, 0, 0, 0, false, null, new ArrayList<>());
            return;
        }
        File firstFile = new File(filesInfo[0].getFilePath());
        String sessionName = ViewerSupport.sessionName(firstFile);
        List<String> fileNames = new ArrayList<>();
        for (FitsFileInformation file : filesInfo) {
            fileNames.add(new File(file.getFilePath()).getName());
        }
        boolean readyForTuning = filesInfo.length >= SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES;
        overviewPanel.setSession(sessions.current(), sessionName, filesInfo.length, filesInfo[0].getSizeWidth(), filesInfo[0].getSizeHeight(),
                readyForTuning, firstFile.getParentFile(), fileNames);
    }

    /** The end of Auto-Tune: the Overview shows the result or the problem, and the status bar says how it ended. */
    private void autoTuneFinished(JobOutcome<AutoTunerResult> outcome) {
        setCursor(Cursor.getDefaultCursor());
        if (outcome instanceof JobOutcome.Cancelled<?>) {
            // The status bar already says that Auto-Tune was cancelled.
            overviewPanel.tuneCancelled();
            return;
        }
        boolean completed = outcome instanceof JobOutcome.Completed<?>;
        AutoTunerResult result =
                outcome instanceof JobOutcome.Completed<AutoTunerResult> done ? done.result() : null;
        if (result != null && result.telemetryReport != null) {
            DebugOutput.println(result.telemetryReport);
        }
        String message = completed ? "Auto-Tuning completed successfully."
                : outcome instanceof JobOutcome.Failed<AutoTunerResult> failed ? failed.reason() : null;
        overviewPanel.tuneFinished(completed, message, result);
        readout.showStatus(completed ? "Auto-Tuning completed successfully." : "Auto-Tuning failed or aborted.");
        if (outcome instanceof JobOutcome.Failed<AutoTunerResult> failed) {
            FailureDialog.show(this, "Auto-Tune Failed", "Auto-Tune failed: " + failed.reason(), failed.cause());
        }
    }

    /**
     * Helper method to physically move the UI sliders to match a provided config.
     */
    private void updateSpinnersFromConfig(DetectionConfig config) {
        // One apply at the end instead of one per spinner, so no half-updated configuration is normalized.
        boolean wasSuppressed = suppressAutoApply;
        suppressAutoApply = true;
        try {
            setSpinnersFromConfig(config);
        } finally {
            suppressAutoApply = wasSuppressed;
        }
        // Push the visual changes to the underlying memory state immediately
        applySettingsToMemory();
    }

    private void setSpinnersFromConfig(DetectionConfig config) {
        reportBindings.forEach(ApplicationSettingBinding::load);

        typedBindings.forEach(binding -> binding.loadFrom(config));

    }

    private void showTelemetryReportWindow(String reportText) {
        JTextArea textArea = new JTextArea(reportText);
        textArea.setEditable(false);
        textArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, UiStyle.bodyFont().getSize()));
        textArea.setMargin(new java.awt.Insets(10, 10, 10, 10));

        JScrollPane scrollPane = new JScrollPane(textArea);
        scrollPane.setPreferredSize(new Dimension(800, 600));

        JDialog dialog = new JDialog(windowFrame, "Auto-Tuner Telemetry Report", true);
        dialog.getContentPane().add(scrollPane);
        dialog.pack();
        WindowSizing.install(dialog, 600, 400);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }
}
