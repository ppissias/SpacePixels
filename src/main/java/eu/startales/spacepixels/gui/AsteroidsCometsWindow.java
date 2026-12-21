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

import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.mpc.EvidenceAssembly;
import eu.startales.spacepixels.mpc.ExportMagnitudes;
import eu.startales.spacepixels.mpc.EvidencePack;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.ReportEvidence;
import eu.startales.spacepixels.mpc.RecoveryTrackMatch;
import eu.startales.spacepixels.report.WeakSignal;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.DisplayStretch;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.StretchAlgorithm;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.mpc.AstrometricReduction;
import eu.startales.spacepixels.mpc.FaintMoverReviewAssets;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.ItfPlaceCheck;
import eu.startales.spacepixels.mpc.KnownObjectIdentification;
import eu.startales.spacepixels.mpc.LightCurve;
import eu.startales.spacepixels.mpc.LinkedExport;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.OrbitGeometry;
import eu.startales.spacepixels.mpc.MpcExport;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.MpcRecords;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.util.SkyMath;
import eu.startales.spacepixels.mpc.SavedMeasurements;
import eu.startales.spacepixels.mpc.SavedOrbits;
import eu.startales.spacepixels.mpc.TargetedSearch;
import io.github.ppissias.jtransient.core.SubStackAstrometry;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.solarsystem.JplSbdbLookup;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
import nom.tam.fits.Fits;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The Asteroids &amp; Comets window (F33): the moving objects of one report with their status against the asteroid
 * predictions, a blink of the selected object, its observations reduced against the Gaia-checked plate solution with
 * the ones to report, and the ADES file of every object marked for export. The steps are Identify, Measure, Check and
 * Export. It reads each frame only to cut a small picture around the object and keeps no whole frame; frame reading
 * runs on a worker, the newest selection wins, and closing cancels it.
 */
final class AsteroidsCometsWindow extends JFrame implements SessionViewer {
    /** Side of the object-centred pictures, in pixels. */
    static final int CROP = 64;
    /** Largest side of the star-centred picture of a whole path; a longer path is shown object-centred only. */
    static final int MAX_FIXED = 600;
    /** The MPC's guide to reporting observations. */
    static final String REPORTING_GUIDE = "https://docs.minorplanetcenter.net/mpc-ops-docs/astrometry/reporting-observations/";
    /** The MPC's MPChecker form; it has no documented programmatic interface. */
    static final String MPCHECKER = "https://minorplanetcenter.net/cgi-bin/checkmp.cgi";
    /** Bill Gray's online Find_Orb. */
    static final String FIND_ORB = "https://www.projectpluto.com/fo.htm";
    /** Bill Gray's page for the downloadable Find_Orb (Windows builds, and how to build it elsewhere). */
    static final String FIND_ORB_DOWNLOAD = "https://www.projectpluto.com/find_orb.htm";
    /** The status of a faint mover with a marginal sub-stack. */
    static final String WEAK = "weak";
    /** The most cut-out pixels a sub-stack measurement may read, in bytes. */
    static final long MAX_SUB_STACK_BYTES = eu.startales.spacepixels.mpc.FaintMoverSubStacks.MAX_BYTES;
    /** Gaia depth fetched for comparison stars when the saved catalogue has too few usable ones. */
    static final double DEEPER_COMPARISON_STARS = 20.0;
    /** Largest field, in square degrees, for that fetch: deeper than this, a wide field would bring too many stars. */
    static final double MAX_DEEPER_FIELD_SQUARE_DEGREES = 1.0;
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US).withZone(ZoneOffset.UTC);

    private final FitsFileInformation[] files;
    /** The report's objects; replaced when Compare again changes an identification. EDT only. */
    private ReportedObjects.Report report;
    /** The session's current saved asteroid and comet predictions, which may be newer than the report's. */
    private final java.util.function.Supplier<eu.startales.spacepixels.solarsystem.SolarSystemObjects> predictions;
    private final AstrometricReduction.Result reduction;
    private final ApplicationSettings settings;
    private final ApplicationStorage storage;
    private final VisualizationSettings visualization;
    private final ObservingSite site;
    private final WcsCoordinateTransformer header;
    /**
     * The session's plate correction now, which a sky catalogue fetched while this window is open fits again; null
     * without one. {@link #sky()} follows it. The MPC reduction keeps {@link #openedCorrection}.
     */
    private final java.util.function.Supplier<PlateSolutionCorrection> correction;
    /** The plate correction when the window opened, which {@link #reduction} applies; null without one. */
    private final PlateSolutionCorrection openedCorrection;
    /** Saves and installs the session's predictions after Identify all added objects to them. EDT only. */
    private final java.util.function.Consumer<eu.startales.spacepixels.solarsystem.SolarSystemObjects> savePredictions;
    /** Effective faint-mover cloud-spread threshold for the Follow-up planner's targeted session search. EDT only. */
    private final java.util.function.DoubleSupplier cloudSpread;
    /** The session's sky catalogue, for comparison stars; null without one. */
    private final SkyCatalogue catalogue;
    /** Fainter Gaia stars fetched for comparison stars when the saved catalogue had too few usable ones; empty until then. */
    private volatile List<SkyCatalogue.Star> fetchedStars = List.of();
    private final WrappingHelpLabel compareLabel = new WrappingHelpLabel(" ", 320);
    /** Identifications made after the report, by object, as saved beside it. EDT only. */
    private final Map<String, eu.startales.spacepixels.mpc.LaterIdentifications.Entry> later;
    private final JButton identifyAllButton = new JButton("Identify all…");
    private final JButton itfButton = new JButton("Check MPC ITF…");
    private final JProgressBar identifyProgressBar = new JProgressBar();
    private JPanel objectsRootPanel;
    /** The running Identify all or MPC ITF check, while its button reads Cancel; null otherwise. EDT only. */
    private SwingWorker<?, ?> identifyWorker, itfWorker, recoveryCheckWorker;
    /** The running light-curve and sub-stack measurements, while their Cancel buttons are shown; null otherwise. EDT only. */
    private SwingWorker<?, ?> curveWorker, subStackWorker;
    /** Object IDs currently being measured by {@link #curveWorker} and {@link #subStackWorker}. EDT only. */
    private String curveTargetId, subStackTargetId;
    /** Objects whose automatic sub-stack or light-curve measurement has already been started in this window. EDT only. */
    private final Set<String> autoSubStackTried = new java.util.HashSet<>(), autoCurveTried = new java.util.HashSet<>();
    /** Objects whose last sub-stack or light-curve measurement failed or was cancelled (offers Retry). EDT only. */
    private final Set<String> subStackNeedsRetry = new java.util.HashSet<>(), curveNeedsRetry = new java.util.HashSet<>();
    /** The full result of the last Compare again, Identify all or MPC ITF check, which the ⓘ link shows; null before one. */
    private String comparisonDetails;
    private final JButton detailsLink = AccessibleControls.link("ⓘ", "Details of the last comparison", this::showComparisonDetails);
    private final JButton recoveryButton = new JButton("Follow-up planner…");
    private FollowUpPlanner followUpPlanner;
    private final JButton showOrbitButton = new JButton("Show orbit");
    /** The open 3D orbit viewer window, or null. */
    private OrbitViewerDialog orbitWindow;
    /** Known objects within 1′ of each object from the last Identify all, by object; empty before it. EDT only. */
    private final Map<String, List<eu.startales.spacepixels.mpc.NearbyKnown.Match>> nearby = new HashMap<>();
    /** Unlinked MPC Isolated Tracklet File matches by object from the last Check MPC ITF; empty before it. EDT only. */
    private final Map<String, MpcItfCatalog.FindingMatches> itfMatches = new HashMap<>();
    /** Timestamp of the cached MPC ITF snapshot used for {@link #itfMatches}; null before Check MPC ITF. EDT only. */
    private Instant itfSnapshotTime;
    /** Latest structured Identify all result (live or restored from {@code identification_checks.json}); null before any. EDT only. */
    private IdentificationChecks.IdentifyResult identifyResult;
    /** Latest structured MPC ITF result (live or restored from {@code identification_checks.json}); null before any. EDT only. */
    private IdentificationChecks.ItfResult itfResult;
    /** True when {@link #identifyResult} or {@link #itfResult} was restored from disk on open rather than run live here. EDT only. */
    private boolean identifyRestored, itfRestored;
    private final JComboBox<String> binChoice = new JComboBox<>(new String[]{"Single frames", "Bins of 2", "Bins of 4"});
    private final Map<String, LightCurve.Curve> curves = new HashMap<>();
    private final LightCurvePlot curvePlot = new LightCurvePlot();
    private final WrappingHelpLabel curveLabel = new WrappingHelpLabel(" ", 560);
    private final JButton curveButton = new JButton("Measure light curve");
    private final JButton curveSaveButton = new JButton("Save CSV…");

    private final Map<String, Boolean> exported = new HashMap<>();
    private final Map<String, Set<Integer>> selected = new HashMap<>();
    private final Map<String, List<MpcObservation>> observations = new HashMap<>();
    private final Map<String, FindOrb.Orbit> orbits = new HashMap<>();
    private final Map<String, String> orbitProblems = new HashMap<>();
    /** The orbit from this night alone, by object, when the orbit in {@link #orbits} also uses linked nights. */
    private final Map<String, FindOrb.Orbit> singleNightOrbits = new HashMap<>();
    /** Alternative sample orbits consistent with the observations (from the built-in solver), by object. */
    private final Map<String, List<FindOrb.Orbit>> orbitSamples = new HashMap<>();
    /** Fuller 3-sigma recovery orbit ensembles for LOV uncertainty ellipses, by object. */
    private final Map<String, List<FindOrb.Orbit>> orbitRecoverySamples = new HashMap<>();
    /** Short description of the site-coordinate source used by the built-in orbit fit, by object. */
    private final Map<String, String> orbitSiteSources = new HashMap<>();
    /** How many nights each orbit in {@link #orbits} was fitted to. */
    private final Map<String, Integer> orbitNights = new HashMap<>();
    private final Map<String, FitVisits> orbitVisits = new HashMap<>();
    /** The last orbit computed for each object, as saved beside the report; EDT only. */
    private final Map<String, SavedOrbits.Entry> savedOrbits;
    /** Objects whose saved orbit was fitted to other observations than those a fit would use now; EDT only. */
    private final Set<String> staleSavedOrbits = new java.util.HashSet<>();
    /** Why an object's orbit could not be saved beside the report, by object; EDT only. */
    private final Map<String, String> orbitSaveProblems = new HashMap<>();
    /** Orders the writes of the saved orbits: an older snapshot never replaces a newer one. */
    private final java.util.concurrent.atomic.AtomicLong orbitSaveSequence = new java.util.concurrent.atomic.AtomicLong();
    private long orbitSaveWritten;
    private final Object orbitSaveLock = new Object();

    /** The observations submitted to a completed fit, including each contributing visit. */
    private record FitVisits(List<MpcObservation> own, List<LinkedExport.Night> linked) {
        FitVisits {
            own = List.copyOf(own);
            linked = linked.stream().filter(night -> !night.chosen().isEmpty()).toList();
        }

        /** The last measurement midpoint in this fit, in UTC milliseconds. */
        long latest(long fallback) {
            return java.util.stream.Stream.concat(own.stream(), linked.stream().flatMap(night -> night.chosen().stream()))
                    .mapToLong(MpcObservation::midpointMillis).max().orElse(fallback);
        }

        /** Returns the fit's contributing observations as chart positions. */
        List<FollowUpSkyViews.Observed> positions() {
            return observedPositions(own, linked.stream().map(LinkedExport.Night::chosen).toList());
        }
    }
    private final JComboBox<String> orbitSolverCombo = new JComboBox<>(new String[]{"Built-in (SpacePixels)", "Find_Orb (external)"});
    /** This report as one night of a link: its objects, reduction and observing site. */
    private final NightLinks.Night thisNight;
    /** Each linked object's other nights, by object; an object without links is absent. EDT only. */
    private final Map<String, OtherNights> otherNights = new HashMap<>();
    /** Reports opened as other nights, by folder, kept while the window is open; filled on workers. */
    private final Map<String, NightLinks.Night> openedNights = new java.util.concurrent.ConcurrentHashMap<>();
    private final WrappingHelpLabel nightsLabel = new WrappingHelpLabel(" ", 320);
    private final JButton linkButton = new JButton("Link another night…");
    private final JButton unlinkButton = new JButton("Unlink all…");
    private final JButton visitsButton = new JButton("Linked nights…");
    private final Set<String> editingLinkedNights = new java.util.HashSet<>();
    /** The running read of the linked nights; null otherwise. EDT only. */
    private SwingWorker<?, ?> nightsWorker;
    /** The running Find_Orb fit, ITF trial fit or JPL station check; null otherwise. EDT only. */
    private SwingWorker<?, ?> findOrbWorker, itfTrialWorker, stationWorker;
    private String fittingObjectId;
    /** What the user recorded about each object and the MPC, as saved beside the report; EDT only. */
    private final Map<String, MpcRecords.Entry> records;
    /** Sub-stacks, changed observation ticks and measured light curves, as saved beside the report; EDT only. */
    private final Map<String, SavedMeasurements.Entry> measurements;
    /** Objects whose linked nights are left out of the file (This night only); EDT only. */
    private final Set<String> thisNightOnly = new java.util.HashSet<>();
    private final JCheckBox thisNightOnlyBox = new JCheckBox("This night only");
    private final JTextField designationField = new JTextField(10);
    private final JButton designationSave = new JButton("Save designation");
    private final JCheckBox submittedBox = new JCheckBox("Submitted from this night");
    private final WrappingHelpLabel recordLabel = new WrappingHelpLabel(" ", 320);
    private final WrappingHelpLabel workflowHintLabel = new WrappingHelpLabel(" ", 320);
    /** UTC date of a night, by the start of its first exposure. */
    private static final DateTimeFormatter NIGHT = LinkedExport.NIGHT;
    /** Each measured faint mover's sub-stacks, in time order. */
    private final Map<String, List<SubStackAstrometry.Measurement>> subStacks = new HashMap<>();
    private final JButton measureButton = new JButton("Measure in sub-stacks");
    /** Sub-stacks a faint mover is measured in; the MPC asks for at least two per night, preferably three to five. */
    static final int SUB_STACKS = eu.startales.spacepixels.mpc.FaintMoverSubStacks.SUB_STACKS;
    private final WrappingHelpLabel findOrbPathLabel = new WrappingHelpLabel("Program: Not set", 320);
    private final WrappingHelpLabel orbitLabel = new WrappingHelpLabel(" ", 320);
    private static final String CARD_PICTURE = "picture";
    private static final String CARD_LOADING = "loading";
    /** Maximum number of objects whose cutouts stay cached in memory while this window is open. */
    private static final int MAX_CACHED_OBJECTS = 12;

    /** Progress published while reading an object's frames on a background worker. */
    private record LoadProgress(int completed, int total, String fileName) { }

    /** Cutouts and optional faint-mover review evidence kept for one object while this window is open. */
    private record ObjectPictures(List<short[][][]> crops, int[] fixedOrigin, boolean fixedAvailable,
                                  String starCentredTooltip, FaintMoverReviewAssets reviewAssets) { }

    private final AtomicInteger generation = new AtomicInteger();
    private SwingWorker<ObjectPictures, LoadProgress> worker;
    private boolean closed;
    private String checkedStationCode;
    private String stationProblem;
    private String stationText = "not checked";

    private final ObjectsModel objectsModel = new ObjectsModel();
    private final JTable objectsTable = new JTable(objectsModel);
    private final ObservationsModel observationsModel = new ObservationsModel();
    private final JTable observationsTable = new JTable(observationsModel);
    private final CardLayout pictureCards = new CardLayout();
    private final JPanel pictureStage = new JPanel(pictureCards);
    private final JLabel loadTitleLabel = new JLabel(" ");
    private final JProgressBar loadProgressBar = new JProgressBar();
    private final JLabel loadFileLabel = new JLabel(" ");
    private final Picture picture = new Picture();
    private final JSlider frameSlider = new JSlider(0, 0, 0);
    private final JToggleButton playButton = new JToggleButton("Play");
    private final JRadioButton objectCentred = new JRadioButton("Object-centred", true);
    private final JRadioButton starCentred = new JRadioButton("Star-centred");
    private final JCheckBox showFaintEvidenceBox = new JCheckBox("Residual & stack", true);
    private final JLabel pictureLabel = new JLabel(" ");
    /** The shown finding above the animation: its ID, kind, known name and, for a faint mover, its score. */
    private final JLabel findingHeader = new JLabel(" ");
    private final JCheckBox stretchEnabledBox = new JCheckBox("Stretch", true);
    /** Shows every frame against its own sky, cloudy frames brightened, with one stretch for all (off by default). */
    private final JCheckBox evenFramesBox = new JCheckBox("Even out frames", false);
    private final JComboBox<StretchAlgorithm> stretchAlgorithmCombo = new JComboBox<>(StretchAlgorithm.values());
    private final JLabel stretchPrimaryLabel = new JLabel();
    private final JSlider stretchPrimarySlider = new JSlider();
    private final JLabel stretchPrimaryValueLabel = new JLabel();
    private final JLabel stretchSecondaryLabel = new JLabel();
    private final JSlider stretchSecondarySlider = new JSlider();
    private final JLabel stretchSecondaryValueLabel = new JLabel();
    private final JButton stretchResetButton = new JButton("Reset");
    private final JLabel residualRangeLabel = new JLabel("Residual ±");
    private final JSlider residualRangeSlider = new JSlider(5, 80, (int) Math.round(FaintMoverReviewAssets.DEFAULT_RESIDUAL_BOUND * 10));
    private final JLabel residualRangeValueLabel = new JLabel("3.0");
    /** Local per-algorithm slider values remembered within this window only, independent of other viewers. */
    private final Map<StretchAlgorithm, int[]> localStretchValues = new java.util.EnumMap<>(StretchAlgorithm.class);
    private boolean adjustingStretch;
    /** Cached per-frame valid-pixel histograms across the session so each FITS frame is histogrammed at most once. */
    private final java.util.concurrent.atomic.AtomicReferenceArray<int[]> sessionFrameHistograms;
    /** Cached per-frame display LUTs for the current local stretch; cleared whenever stretch controls change. */
    private final Map<Integer, byte[]> frameLutCache = new HashMap<>();
    /** The one display LUT of the evened cut-outs, by view (0 object-centred, 1 star-centred); cleared with the stretch. */
    private final Map<Integer, byte[]> evenLutCache = new HashMap<>();
    /** The shown object's cut-outs evened out, made when first drawn with Even out frames; null until then. */
    private List<short[][][]> evenedPictures;
    /** Each frame's brightening for cloud, by file index, from the report's Transparency Check; read when first needed. */
    private double[] transparencyGains;
    /** Bounded LRU cache of loaded objects' cutouts and faint-mover review assets while this window stays open. */
    private final Map<String, ObjectPictures> pictureCache = new java.util.LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ObjectPictures> eldest) {
            return size() > MAX_CACHED_OBJECTS;
        }
    };
    private final JLabel fitLabel = new JLabel(" ");
    private final IdentificationSummaryModel identificationModel = new IdentificationSummaryModel();
    private final JTable identificationTable = new JTable(identificationModel);
    private JScrollPane identificationScroll;
    private final JLabel identificationMatchesTitle = new JLabel("Nearby & MPC ITF matches");
    private final JButton identificationMatchesInfoLink = AccessibleControls.link(
            "ⓘ", "How Nearby and MPC ITF Offset and Motion are calculated", this::showNearbyMatchesInfo);
    private final JPanel identificationMatchesHeader = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), 0)) {
        @Override public Dimension getMaximumSize() {
            Dimension pref = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, pref.height);
        }
    };
    private final IdentificationMatchesModel identificationMatchesModel = new IdentificationMatchesModel();
    private final JTable identificationMatchesTable = new JTable(identificationMatchesModel);
    /** Parallel ITF match entry for each row of {@link #identificationMatchesTable} (null for non-ITF rows). */
    private final List<MpcItfCatalog.Match> matchTableItfMatches = new ArrayList<>();
    private final JButton testItfOrbitButton = new JButton("Test orbit with ITF…");
    private JScrollPane identificationMatchesScroll;
    private final JPanel identificationLinksPanel = new JPanel();
    private JScrollPane sideScroll;
    private final WrappingHelpLabel stationLabel = new WrappingHelpLabel(" ", 260);
    private final JTextArea problemsArea = new JTextArea(4, 30);
    private final JTextArea psvArea = new JTextArea(12, 30);
    /** Moves while the magnitudes of the file are measured. */
    private final JProgressBar magnitudeBar = new JProgressBar();
    /** What the magnitudes of the file are: measuring, how many, or why there are none. */
    private final JLabel magnitudeLabel = new JLabel(" ");
    /** Measures the magnitudes of the shown file; null when none runs. */
    private SwingWorker<ExportMagnitudes.Result, Void> magnitudeWorker;
    /** The file's objects and observations the magnitudes are, or are being, measured for; null with no file. */
    private Object magnitudeKey;
    /** The finished measurement for {@link #magnitudeKey}, or null while it runs or when there is none. */
    private ExportMagnitudes.Result magnitudes;
    /** The context and tracklets of the shown file, to write it again with its magnitudes. */
    private AdesPsv.Context shownContext;
    private List<AdesPsv.Tracklet> shownTracklets = List.of();
    /** The sub-stacks left out of the shown file, by object, for the evidence pack's notes. */
    private Map<String, List<Map<String, Object>>> shownWeakSubStacks = Map.of();
    /** Each night's measurement, kept while the window is open: by the positions measured together. */
    private final Map<List<MpcObservation>, eu.startales.spacepixels.mpc.GaiaMagnitudes.Result> magnitudeCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Each session's frames for the magnitudes, kept while the window is open: by prepared folder. */
    private final Map<File, ExportMagnitudes.Frames> magnitudeFrames = new java.util.concurrent.ConcurrentHashMap<>();
    /** What keeps the MPC file from being written, as the last refresh found it (empty when it is ready); EDT only. */
    private List<String> exportProblems = List.of();
    private final JButton copyButton = new JButton("Copy");
    private final JButton saveButton = new JButton("Save .psv…");
    private final Timer playTimer;
    /** The shown object's cut-outs per frame: {object-centred, star-centred or null}, kept raw so the stretch can change. */
    private List<short[][][]> pictures = List.of();
    private final EvidenceImage evidenceImage = new EvidenceImage();
    private final JLabel evidenceStatus = new JLabel(" ");
    private final JToggleButton evidenceStepsButton = new JToggleButton("Steps");
    private final JComboBox<String> evidenceNightChoice = new JComboBox<>();
    private final JSlider evidenceStepSlider = new JSlider(0, 0, 0);
    private final JButton evidencePackButton = new JButton("Export evidence pack…");
    /** Moves while an evidence pack is being assembled and written. */
    private final JProgressBar evidencePackProgressBar = new JProgressBar();
    /** Live stage label shown beside the progress bar while exporting an evidence pack. */
    private final JLabel evidencePackProgressLabel = new JLabel();
    /** Root panel of the Evidence tab, for busy-cursor feedback during pack export. */
    private JPanel evidenceRootPanel;
    /** Running evidence-pack export worker; null when idle. EDT only. */
    private SwingWorker<EvidencePack.Written, String> evidencePackWorker;
    /** Each object's nights with their pictures, as last read, by {@link #evidenceKey}. */
    private final Map<String, List<EvidencePack.NightEvidence>> evidenceNights = new HashMap<>();
    /** Each object's notes about nights without pictures. */
    private final Map<String, List<String>> evidenceNotes = new HashMap<>();
    /** The captioned animation steps of an object's night, by "id/night index". */
    private final Map<String, List<BufferedImage>> evidenceSteps = new HashMap<>();
    private SwingWorker<Void, Void> evidenceWorker;
    private String evidenceTargetId;
    /** The nights the night choice lists, as "date|date". */
    private String evidenceChoiceKey;
    private JTabbedPane lowerTabs;
    private JComponent evidenceTab;
    /** Optional faint-mover review assets (PSF-filtered residual cube and whole-session shift stack) for the shown object. */
    private FaintMoverReviewAssets shownReviewAssets;
    private ReportedObjects.ReportedObject shown;

    private final JTextField submitter = new JTextField(16);
    private final JTextField observers = new JTextField(16);
    private final JTextField measurers = new JTextField(16);
    private final JTextField design = new JTextField(16);
    private final JTextField aperture = new JTextField(6);
    private final JTextField detector = new JTextField(10);
    private final JComboBox<String> mode = new JComboBox<>(new String[]{"CCD", "CMOS"});
    private final JTextField comment = new JTextField(16);
    private final JTextField email = new JTextField(16);
    private final JButton schemaButton = new JButton("Check schema");
    private final JButton mpcTestButton = new JButton("Test with the MPC…");

    /**
     * @param files      the session's frames, which must be the report's
     * @param report     the report's objects
     * @param header     the header plate solution of the frames, or null
     * @param correction the session's plate correction, or null
     * @param catalogue  the session's sky catalogue, or null
     * @param predictions the session's current saved asteroid and comet predictions (null when none)
     */
    AsteroidsCometsWindow(Window owner, FitsFileInformation[] files, ReportedObjects.Report report, WcsCoordinateTransformer header,
                          PlateSolutionCorrection correction, ApplicationSettings settings, ApplicationStorage storage,
                          VisualizationSettings visualization, ObservingSite site, SkyCatalogue catalogue,
                          java.util.function.Supplier<eu.startales.spacepixels.solarsystem.SolarSystemObjects> predictions) {
        this(owner, files, report, header, () -> correction, settings, storage, visualization, site, catalogue, predictions, null);
    }

    /**
     * @param correction       the session's plate correction now (null when none), followed while the window is open
     * @param savePredictions  saves and installs the session's predictions with the objects Identify all added; null
     *                         keeps them in this window only
     */
    AsteroidsCometsWindow(Window owner, FitsFileInformation[] files, ReportedObjects.Report report, WcsCoordinateTransformer header,
                          java.util.function.Supplier<PlateSolutionCorrection> correction, ApplicationSettings settings,
                          ApplicationStorage storage, VisualizationSettings visualization, ObservingSite site, SkyCatalogue catalogue,
                          java.util.function.Supplier<eu.startales.spacepixels.solarsystem.SolarSystemObjects> predictions,
                          java.util.function.Consumer<eu.startales.spacepixels.solarsystem.SolarSystemObjects> savePredictions) {
        this(owner, files, report, header, correction, settings, storage, visualization, site, catalogue, predictions,
                savePredictions, SessionSearchPanel::savedProfileCloudSpread);
    }

    /**
     * @param correction       the session's plate correction now (null when none), followed while the window is open
     * @param savePredictions  saves and installs the session's predictions with the objects Identify all added; null
     *                         keeps them in this window only
     * @param cloudSpread      supplies the active {@code faintMoverCloudSpread} threshold on the EDT for targeted searches
     */
    AsteroidsCometsWindow(Window owner, FitsFileInformation[] files, ReportedObjects.Report report, WcsCoordinateTransformer header,
                          java.util.function.Supplier<PlateSolutionCorrection> correction, ApplicationSettings settings,
                          ApplicationStorage storage, VisualizationSettings visualization, ObservingSite site, SkyCatalogue catalogue,
                          java.util.function.Supplier<eu.startales.spacepixels.solarsystem.SolarSystemObjects> predictions,
                          java.util.function.Consumer<eu.startales.spacepixels.solarsystem.SolarSystemObjects> savePredictions,
                          java.util.function.DoubleSupplier cloudSpread) {
        super("Asteroids & Comets · " + report.folder().getName());
        AppIcon.apply(this);
        this.files = files.clone();
        this.sessionFrameHistograms = new java.util.concurrent.atomic.AtomicReferenceArray<>(this.files.length);
        // Identifications made after the report (Compare again, Identify all) come back from the report folder.
        this.later = new java.util.LinkedHashMap<>(eu.startales.spacepixels.mpc.LaterIdentifications.load(report.folder()));
        this.report = later.isEmpty() ? report : report.withObjects(eu.startales.spacepixels.mpc.LaterIdentifications.apply(report.objects(), later));
        if (!later.isEmpty()) {
            compareLabel.setHtml(later.size() + " identification" + (later.size() == 1 ? "" : "s")
                    + " made after the report (Compare again, Identify all) are shown, from "
                    + eu.startales.spacepixels.mpc.LaterIdentifications.FILE_NAME + " beside it.");
        }
        this.records = new java.util.LinkedHashMap<>(MpcRecords.load(report.folder()));
        this.measurements = new java.util.LinkedHashMap<>(SavedMeasurements.load(report.folder()));
        this.correction = correction == null ? () -> null : correction;
        this.openedCorrection = this.correction.get();
        this.savePredictions = savePredictions;
        this.cloudSpread = cloudSpread == null ? SessionSearchPanel::savedProfileCloudSpread : cloudSpread;
        this.reduction = AstrometricReduction.create(header, openedCorrection, this.files);
        this.settings = settings;
        this.storage = storage;
        this.visualization = visualization;
        this.site = site;
        this.header = header;
        this.catalogue = catalogue;
        this.predictions = predictions == null ? () -> null : predictions;
        restoreSavedChecks();
        savedOrbits = SavedOrbits.load(report.folder());
        for (var object : report.objects()) {
            // A night already submitted is not offered again by default.
            var record = records.get(object.id());
            exported.put(object.id(), MpcExport.includedByDefault(object) && (record == null || record.submittedUtc == null));
            SavedMeasurements.Entry saved = measurements.get(object.id());
            List<MpcObservation> reduced;
            if (object.measured()) {
                reduced = reduction.reduction() == null ? List.of() : reduction.reduction().reducePositions(object.positions());
            } else if (saved != null && saved.subStacks != null && !saved.subStacks.isEmpty()) {
                subStacks.put(object.id(), saved.restoredSubStacks());
                reduced = saved.restoredSubStackObservations();
            } else {
                reduced = List.of();
            }
            observations.put(object.id(), reduced);
            Set<Integer> restoredSelection = saved == null ? null : saved.restoredSelection(reduced.size());
            selected.put(object.id(), restoredSelection != null
                    ? restoredSelection
                    : new TreeSet<>(object.measured()
                            ? MpcExport.spreadSelection(reduced.size(), MpcExport.DEFAULT_SELECTION)
                            : java.util.stream.IntStream.range(0, reduced.size()).boxed().toList()));
            if (saved != null && saved.lightCurve != null) {
                curves.put(object.id(), saved.lightCurve.toCurve());
            }
        }
        this.thisNight = new NightLinks.Night(this.report, reduction, site);
        playTimer =new Timer(Math.max(50, visualization.getGifBlinkSpeedMs()), e -> step(1));

        setLayout(new BorderLayout(UiStyle.space(8), UiStyle.space(8)));
        add(header(), BorderLayout.NORTH);
        JTabbedPane lower = new JTabbedPane();
        lower.addTab("Observations", observationsPanel());
        lower.addTab("Light curve", lightCurvePanel());
        evidenceTab = evidencePanel();
        lower.addTab("Evidence", evidenceTab);
        lower.setToolTipTextAt(2, "The object's frames stacked on the stars, along its motion and with the stars removed, "
                + "for this night and its linked nights");
        lowerTabs = lower;
        lower.addChangeListener(e -> updateEvidence());
        lower.setMinimumSize(new Dimension(UiStyle.space(180), UiStyle.space(120)));
        JComponent pictureComp = picturePanel();
        pictureComp.setMinimumSize(new Dimension(UiStyle.space(180), UiStyle.space(140)));
        JSplitPane centre = new JSplitPane(JSplitPane.VERTICAL_SPLIT, pictureComp, lower);
        centre.setMinimumSize(new Dimension(UiStyle.space(200), UiStyle.space(200)));
        centre.setResizeWeight(0.55);
        centre.setContinuousLayout(true);
        centre.setOneTouchExpandable(true);
        JSplitPane left = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, objectsPanel(), centre);
        left.setMinimumSize(new Dimension(UiStyle.space(360), UiStyle.space(200)));
        left.setResizeWeight(0.32);
        left.setContinuousLayout(true);
        left.setOneTouchExpandable(true);
        sideScroll = buildSideScroll(sidePanel());
        JSplitPane main = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, sideScroll);
        main.setResizeWeight(0.68);
        main.setContinuousLayout(true);
        main.setOneTouchExpandable(true);
        add(main, BorderLayout.CENTER);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1500, screen.width - 80), Math.min(950, screen.height - 80));
        WindowSizing.install(this, 900, 600);
        setLocationRelativeTo(owner);

        objectsTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) show(selectedObject());
        });
        if (!report.objects().isEmpty()) objectsTable.setRowSelectionInterval(0, 0);
        refreshExport();
        readOtherNights();
        scrollSideToTop();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowOpened(java.awt.event.WindowEvent e) {
                int totalW = main.getWidth();
                if (totalW > UiStyle.space(600)) {
                    main.setDividerLocation((int) Math.round(totalW * 0.68));
                    left.setDividerLocation((int) Math.round(totalW * 0.25));
                }
                int centreH = centre.getHeight();
                if (centreH > UiStyle.space(300)) {
                    centre.setDividerLocation((int) Math.round(centreH * 0.55));
                }
                scrollSideToTop();
            }
        });
    }

    /**
     * Selects the object with {@code objectId} in the objects table, scrolling it into view. Returns true if found.
     * EDT only.
     */
    boolean selectObject(String objectId) {
        if (objectId == null || objectId.isBlank()) return false;
        List<ReportedObjects.ReportedObject> objects = report.objects();
        for (int i = 0; i < objects.size(); i++) {
            if (objectId.equals(objects.get(i).id())) {
                int viewRow = objectsTable.convertRowIndexToView(i);
                if (viewRow >= 0) {
                    objectsTable.setRowSelectionInterval(viewRow, viewRow);
                    objectsTable.scrollRectToVisible(objectsTable.getCellRect(viewRow, 0, true));
                    return true;
                }
            }
        }
        return false;
    }

    /** Loaded report and session sidecars for opening Asteroids &amp; Comets directly from disk. */
    private record StandaloneData(ReportedObjects.Report report, FitsFileInformation[] files, WcsCoordinateTransformer header,
                                  PlateSolutionCorrection correction, SkyCatalogue catalogue,
                                  eu.startales.spacepixels.solarsystem.SolarSystemObjects solarSystem, ObservingSite site) { }

    /**
     * Opens Asteroids &amp; Comets directly on a report folder on disk without changing the main window's session.
     * Reads frame headers and session sidecars on a worker; any predictions added by Identify all are saved back
     * beside the session's frames through {@code storage}. EDT only.
     */
    static void openStandalone(Component parent, File reportFolder, String objectId, ApplicationSettings settings,
                               ApplicationStorage storage, VisualizationSettings visualization) {
        File folder = reportFolder.getAbsoluteFile();
        File sessionFolder = folder.getParentFile();
        AppConfig config = settings.getConfig().copy();
        new SwingWorker<StandaloneData, Void>() {
            @Override protected StandaloneData doInBackground() throws Exception {
                ReportedObjects.Report loaded = ReportedObjects.load(folder);
                if (sessionFolder == null || !sessionFolder.isDirectory()) {
                    throw new java.io.IOException("The session folder for " + folder.getName() + " could not be found.");
                }
                File[] frameFiles = new File[loaded.frames().size()];
                for (int i = 0; i < frameFiles.length; i++) {
                    frameFiles[i] = new File(sessionFolder, loaded.frames().get(i).fileName());
                    if (!frameFiles[i].isFile()) {
                        throw new java.io.IOException("Frame " + loaded.frames().get(i).fileName() + " of "
                                + folder.getName() + " is not in " + sessionFolder + ".");
                    }
                }
                FitsInput.Input[] inputs = FitsInput.inspect(frameFiles, null, false);
                FitsFileInformation[] files = new FitsFileInformation[inputs.length];
                for (int i = 0; i < inputs.length; i++) files[i] = inputs[i].information();
                var resolved = eu.startales.spacepixels.fits.WcsSolutionResolver.resolveUncorrected(null, files);
                WcsCoordinateTransformer header = resolved == null ? null : resolved.getTransformer();
                PlateSolutionCorrection correction = PlateSolutionCorrection.load(sessionFolder);
                SkyCatalogue catalogue = eu.startales.spacepixels.skycatalog.SkyCatalogueStore.load(sessionFolder);
                var solarSystem = eu.startales.spacepixels.solarsystem.SolarSystemStore.load(sessionFolder);
                ObservingSite site = ObservingSite.resolve(files, config.siteLat, config.siteLong, config.siteAltitude);
                return new StandaloneData(loaded, files, header, correction, catalogue, solarSystem, site);
            }

            @Override protected void done() {
                StandaloneData data;
                try {
                    data = get();
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    JOptionPane.showMessageDialog(parent, cause.getMessage(), "Asteroids & Comets", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                var predictions = new java.util.concurrent.atomic.AtomicReference<>(data.solarSystem());
                java.util.function.Consumer<eu.startales.spacepixels.solarsystem.SolarSystemObjects> save = merged -> {
                    predictions.set(merged);
                    if (storage != null) {
                        storage.submit(() -> {
                            eu.startales.spacepixels.solarsystem.SolarSystemStore.save(sessionFolder, merged);
                            return null;
                        });
                    }
                };
                Window owner = parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent);
                var window = new AsteroidsCometsWindow(owner, data.files(), data.report(), data.header(),
                        () -> data.correction(), settings, storage, visualization, data.site(), data.catalogue(),
                        predictions::get, save);
                window.selectObject(objectId);
                window.setVisible(true);
            }
        }.execute();
    }

    /** The steps and where the report came from. */
    private JComponent header() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(8), UiStyle.space(10), 0, UiStyle.space(10)));
        JLabel steps = new JLabel("1 Identify  ·  2 Measure  ·  3 Check  ·  4 Export");
        steps.setFont(UiStyle.sectionFont());
        panel.add(steps, BorderLayout.WEST);
        JLabel source = new JLabel("Report: " + report.folder().getName());
        source.setForeground(UiStyle.helpColor());
        panel.add(source, BorderLayout.EAST);
        if (!lacking().isEmpty()) {
            JLabel old = new JLabel("This report was written before SpacePixels kept each detection's size and signal-to-noise: "
                    + "review, measure and fit orbits as usual, but detect again to export its tracks.");
            old.setForeground(UiStyle.helpColor());
            panel.add(old, BorderLayout.SOUTH);
        }
        return panel;
    }

    /** The objects, with whether each is exported. */
    private JComponent objectsPanel() {
        objectsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        objectsTable.setFillsViewportHeight(true);
        objectsTable.getColumnModel().getColumn(0).setMaxWidth(UiStyle.space(60));
        objectsTable.getColumnModel().getColumn(1).setMaxWidth(UiStyle.space(60));
        objectsTable.getColumnModel().getColumn(5).setPreferredWidth(UiStyle.space(120));
        JButton compare = new JButton("Compare again");
        compare.setToolTipText("Compares every object with the session's saved asteroid and comet predictions again, by the "
                + "report's rules: after Fetch Asteroids and Comets, without detecting again. Nothing is sent.");
        compare.addActionListener(e -> compareAgain());
        identifyAllButton.setToolTipText("Asks JPL and SkyBoT for every known asteroid and comet in the field at mid-session, "
                + "without a magnitude limit, and lists those within 1′ of each object, as MPChecker would. Sends the field, the time "
                + "and the observatory code.");
        identifyAllButton.addActionListener(e -> identifyAll());
        itfButton.setToolTipText("Checks every object against the Minor Planet Center's Isolated Tracklet File (ITF) — "
                + "unlinked tracklets already submitted worldwide (same night and ±" + MpcItfCatalog.DEFAULT_NEARBY_DAYS
                + " days). Downloads and caches itf.txt.gz (~130 MB) on demand; the MPC has no online cone-search API for the ITF.");
        itfButton.addActionListener(e -> checkMpcItf());
        JPanel identifyButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        identifyButtons.add(compare);
        identifyButtons.add(identifyAllButton);
        identifyButtons.setAlignmentX(LEFT_ALIGNMENT);
        JPanel itfButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(3)));
        itfButtons.add(itfButton);
        detailsLink.setVisible(comparisonDetails != null);
        itfButtons.add(detailsLink);
        itfButtons.setAlignmentX(LEFT_ALIGNMENT);
        identifyProgressBar.setIndeterminate(false);
        identifyProgressBar.setVisible(false);
        identifyProgressBar.setAlignmentX(LEFT_ALIGNMENT);
        identifyProgressBar.setPreferredSize(new Dimension(UiStyle.space(200), UiStyle.space(10)));
        identifyProgressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, UiStyle.space(10)));
        compareLabel.setForeground(UiStyle.helpColor());
        compareLabel.setAlignmentX(LEFT_ALIGNMENT);
        JLabel heading = title("Objects · " + report.objects().size());
        heading.setAlignmentX(LEFT_ALIGNMENT);
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.add(heading);
        north.add(identifyButtons);
        north.add(itfButtons);
        north.add(identifyProgressBar);
        north.add(compareLabel);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(north, BorderLayout.NORTH);
        panel.add(new JScrollPane(objectsTable), BorderLayout.CENTER);
        // Keep a modest minimum width so the three main split panes can always be dragged freely.
        panel.setMinimumSize(new Dimension(UiStyle.space(180), UiStyle.space(140)));
        panel.setPreferredSize(new Dimension(UiStyle.space(360), UiStyle.space(400)));
        objectsRootPanel = panel;
        return panel;
    }

    /** The blink of the selected object, with local per-frame stretch controls and a loading progress card. */
    private JComponent picturePanel() {
        ButtonGroup group = new ButtonGroup();
        group.add(objectCentred);
        group.add(starCentred);
        objectCentred.addActionListener(e -> picture.repaint());
        starCentred.addActionListener(e -> picture.repaint());
        showFaintEvidenceBox.setToolTipText("Show the faint mover's synchronized PSF-filtered residual and whole-session shift stack beside the source frames");
        showFaintEvidenceBox.setVisible(false);
        showFaintEvidenceBox.addActionListener(e -> {
            updateResidualRangeVisibility();
            picture.repaint();
        });
        playButton.addActionListener(e -> {
            if (playButton.isSelected()) playTimer.start(); else playTimer.stop();
            playButton.setText(playButton.isSelected() ? "Pause" : "Play");
        });
        JButton previous = new JButton("‹");
        previous.addActionListener(e -> step(-1));
        JButton next = new JButton("›");
        next.addActionListener(e -> step(1));
        frameSlider.addChangeListener(e -> {
            picture.repaint();
            updatePictureLabel();
        });
        JPanel controls = new WrappingControlsPanel(UiStyle.space(6), UiStyle.space(2));
        for (JComponent c : new JComponent[]{playButton, previous, next, frameSlider, objectCentred, starCentred, showFaintEvidenceBox}) {
            controls.add(c);
        }

        // Independent per-frame stretch controls (same algorithms as Preview Frame & Blink, never affecting other windows).
        stretchEnabledBox.setToolTipText("Apply the per-frame display stretch in this window only (does not change Preview Frame, Blink or Image Stretch). Untick for a linear view.");
        stretchEnabledBox.addActionListener(e -> {
            frameLutCache.clear();
            evenLutCache.clear();
            updateStretchControlStates();
            picture.repaint();
        });
        evenFramesBox.setToolTipText("<html>Show every frame against its own sky, so a frame with brighter or darker sky does not jump"
                + " to grey or black, and brighten frames that lost starlight to cloud by the loss the report's Transparency Check"
                + " measured (at most 4 times). All frames then share one stretch, so the object's real brightness changes"
                + " stay visible.<br>Display only: measurements and exports do not change.</html>");
        evenFramesBox.addActionListener(e -> {
            evenLutCache.clear();
            updatePictureLabel();
            picture.repaint();
        });
        stretchAlgorithmCombo.setSelectedItem(StretchAlgorithm.ASINH);
        stretchAlgorithmCombo.setToolTipText("Display stretch function for this window only; applied per frame so sky background changes do not darken frames.");
        stretchAlgorithmCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                Component c = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                list.setToolTipText(value == null ? null : StretchPanel.algorithmDescription((StretchAlgorithm) value));
                return c;
            }
        });
        stretchAlgorithmCombo.addActionListener(e -> {
            if (adjustingStretch) return;
            applyStretchAlgorithm(false);
            frameLutCache.clear();
            evenLutCache.clear();
            picture.repaint();
        });
        for (JSlider slider : new JSlider[]{stretchPrimarySlider, stretchSecondarySlider}) {
            slider.setPreferredSize(new Dimension(UiStyle.space(110), slider.getPreferredSize().height));
            slider.addChangeListener(e -> {
                if (adjustingStretch) return;
                StretchAlgorithm algorithm = selectedStretchAlgorithm();
                localStretchValues.put(algorithm, new int[]{stretchPrimarySlider.getValue(), stretchSecondarySlider.getValue()});
                updateStretchValueLabels();
                frameLutCache.clear();
            evenLutCache.clear();
                picture.repaint();
            });
        }
        stretchResetButton.setToolTipText("Return the sliders to the defaults of the selected stretch function.");
        stretchResetButton.addActionListener(e -> {
            applyStretchAlgorithm(true);
            frameLutCache.clear();
            evenLutCache.clear();
            picture.repaint();
        });
        residualRangeSlider.setPreferredSize(new Dimension(UiStyle.space(90), residualRangeSlider.getPreferredSize().height));
        residualRangeSlider.setToolTipText("Symmetric display scale for the PSF-filtered residual panel (± processed units).");
        residualRangeSlider.addChangeListener(e -> {
            residualRangeValueLabel.setText(String.format(Locale.US, "%.1f", residualRangeSlider.getValue() / 10.0));
            picture.repaint();
        });
        stretchPrimaryValueLabel.setForeground(UiStyle.helpColor());
        stretchSecondaryValueLabel.setForeground(UiStyle.helpColor());
        residualRangeValueLabel.setForeground(UiStyle.helpColor());
        applyStretchAlgorithm(false);
        updateStretchControlStates();
        updateResidualRangeVisibility();

        JPanel stretch = new WrappingControlsPanel(UiStyle.space(6), UiStyle.space(2));
        stretch.add(stretchEnabledBox);
        stretch.add(evenFramesBox);
        stretch.add(stretchAlgorithmCombo);
        stretch.add(stretchPrimaryLabel);
        stretch.add(stretchPrimarySlider);
        stretch.add(stretchPrimaryValueLabel);
        stretch.add(stretchSecondaryLabel);
        stretch.add(stretchSecondarySlider);
        stretch.add(stretchSecondaryValueLabel);
        stretch.add(stretchResetButton);
        stretch.add(residualRangeLabel);
        stretch.add(residualRangeSlider);
        stretch.add(residualRangeValueLabel);

        pictureLabel.setForeground(UiStyle.helpColor());
        JPanel south = new JPanel(new BorderLayout(0, UiStyle.space(2)));
        south.add(stretch, BorderLayout.NORTH);
        south.add(pictureLabel, BorderLayout.SOUTH);

        pictureStage.add(picture, CARD_PICTURE);
        pictureStage.add(buildPictureLoadingPanel(), CARD_LOADING);
        pictureCards.show(pictureStage, CARD_PICTURE);

        findingHeader.setFont(UiStyle.sectionFont());
        findingHeader.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(2), UiStyle.space(6), UiStyle.space(2), UiStyle.space(6)));
        JPanel top = new JPanel(new BorderLayout());
        top.add(findingHeader, BorderLayout.NORTH);
        top.add(controls, BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(top, BorderLayout.NORTH);
        panel.add(pictureStage, BorderLayout.CENTER);
        panel.add(south, BorderLayout.SOUTH);
        return panel;
    }

    /** Centred progress card shown in the animation area while frames are read from disk, matching BlinkFrame. */
    private JComponent buildPictureLoadingPanel() {
        loadTitleLabel.setFont(loadTitleLabel.getFont().deriveFont(Font.BOLD, loadTitleLabel.getFont().getSize2D() + 2f));
        loadProgressBar.setStringPainted(true);
        Dimension barSize = new Dimension(UiStyle.space(320), loadProgressBar.getPreferredSize().height);
        loadProgressBar.setPreferredSize(barSize);
        loadProgressBar.setMaximumSize(barSize);
        loadFileLabel.setForeground(UiStyle.helpColor());
        JLabel note = new JLabel("Each frame is read once per object; the animation then plays from memory.");
        note.setForeground(UiStyle.helpColor());

        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        for (JComponent component : new JComponent[]{loadTitleLabel, loadProgressBar, loadFileLabel, note}) {
            component.setAlignmentX(Component.CENTER_ALIGNMENT);
        }
        column.add(loadTitleLabel);
        column.add(Box.createVerticalStrut(UiStyle.space(8)));
        column.add(loadProgressBar);
        column.add(Box.createVerticalStrut(UiStyle.space(6)));
        column.add(loadFileLabel);
        column.add(Box.createVerticalStrut(UiStyle.space(12)));
        column.add(note);

        JPanel panel = new JPanel(new GridBagLayout());
        panel.add(column);
        return panel;
    }

    /** The observations of the selected object and which are reported. */
    private JComponent observationsPanel() {
        observationsTable.setFillsViewportHeight(true);
        observationsTable.getColumnModel().getColumn(0).setMaxWidth(UiStyle.space(45));
        JButton spread = new JButton("Six spread over the arc");
        spread.addActionListener(e -> select(o -> new TreeSet<>(MpcExport.spreadSelection(o.size(), MpcExport.DEFAULT_SELECTION))));
        JButton all = new JButton("All");
        all.addActionListener(e -> select(o -> new TreeSet<>(java.util.stream.IntStream.range(0, o.size()).boxed().toList())));
        JButton none = new JButton("None");
        none.addActionListener(e -> select(o -> new TreeSet<>()));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        buttons.add(spread);
        buttons.add(all);
        buttons.add(none);
        measureButton.setToolTipText("Cancel or retry stacking the frames in three independent groups along the faint mover's motion");
        measureButton.addActionListener(e -> {
            if (subStackWorker != null) {
                subStackWorker.cancel(true);
            } else if (shown != null) {
                autoSubStackTried.remove(shown.id());
                subStackNeedsRetry.remove(shown.id());
                measureSubStacks(shown);
            }
        });
        measureButton.setVisible(false);
        buttons.add(measureButton);
        fitLabel.setForeground(UiStyle.helpColor());
        buttons.add(fitLabel);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(title("Observations · the MPC asks for a few good ones per night, spread over about an hour"), BorderLayout.NORTH);
        panel.add(new JScrollPane(observationsTable), BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    /** The light curve of the shown object: measure, summary, plot and CSV. */
    private static final String EVIDENCE_PACK_TIP = "Writes the summary page (HTML, and PDF when Edge or Chrome is found), the "
            + "evidence pictures, animations (and videos when ffmpeg is found), the positions and the ADES file of the "
            + "objects in the MPC file, as a folder and two zips, for sharing with observers and archives";

    /** The Evidence tab: the stacks of every night of the shown object, their steps, and the evidence-pack export. */
    private JComponent evidencePanel() {
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(2)));
        evidenceStepsButton.setToolTipText("Shows a night's frames a few at a time, stacked along the motion, as the "
                + "evidence pack's animation does: the object stays still while the stars move");
        evidenceStepsButton.addActionListener(e -> updateEvidenceView());
        evidenceNightChoice.setToolTipText("The night whose steps are shown");
        evidenceNightChoice.addActionListener(e -> {
            evidenceStepSlider.setValue(0);
            updateEvidenceView();
        });
        evidenceStepSlider.setToolTipText("The step shown");
        evidenceStepSlider.addChangeListener(e -> updateEvidenceView());
        evidencePackButton.setToolTipText(EVIDENCE_PACK_TIP);
        evidencePackButton.addActionListener(e -> exportEvidencePack());
        evidencePackProgressBar.setIndeterminate(true);
        evidencePackProgressBar.setVisible(false);
        evidencePackProgressBar.setPreferredSize(new Dimension(UiStyle.space(90), evidencePackProgressBar.getPreferredSize().height));
        evidencePackProgressLabel.setForeground(UiStyle.helpColor());
        evidencePackProgressLabel.setVisible(false);
        controls.add(evidenceStepsButton);
        controls.add(evidenceNightChoice);
        controls.add(evidenceStepSlider);
        controls.add(evidencePackButton);
        controls.add(evidencePackProgressBar);
        controls.add(evidencePackProgressLabel);
        evidenceStatus.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(2), UiStyle.space(6), UiStyle.space(2), UiStyle.space(6)));
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(controls, BorderLayout.NORTH);
        panel.add(evidenceImage, BorderLayout.CENTER);
        panel.add(evidenceStatus, BorderLayout.SOUTH);
        evidenceRootPanel = panel;
        return panel;
    }

    /** Reads the shown object's evidence pictures when the Evidence tab is open and they have not been read. */
    private void updateEvidence() {
        if (lowerTabs == null || lowerTabs.getSelectedComponent() != evidenceTab) return;
        ReportedObjects.ReportedObject object = shown;
        if (object == null) {
            updateEvidenceView();
            return;
        }
        String key = evidenceKey(object);
        if (evidenceNights.containsKey(key) || key.equals(evidenceTargetId)) {
            updateEvidenceView();
            return;
        }
        if (evidenceWorker != null) evidenceWorker.cancel(true);
        List<ReportEvidence.NightInput> inputs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        evidenceInputs(object, inputs, notes);
        String id = object.id();
        evidenceTargetId = key;
        evidenceStatus.setText("Reading up to " + ReportEvidence.MAX_FRAMES + " frames of each of " + inputs.size()
                + (inputs.size() == 1 ? " night" : " nights") + " for " + id + "…");
        evidenceImage.setImage(null);
        evidenceWorker = new SwingWorker<>() {
            final List<EvidencePack.NightEvidence> nights = new ArrayList<>();

            @Override
            protected Void doInBackground() throws Exception {
                for (ReportEvidence.NightInput input : inputs) {
                    if (isCancelled()) return null;
                    try {
                        var pictures = ReportEvidence.pictures(input, ReportEvidence.MAX_FRAMES, true);
                        nights.add(new EvidencePack.NightEvidence(input.session(), pictures.night(), pictures.steps(),
                                null, null, input.how(), input.chosen().size(), null));
                    } catch (IllegalArgumentException | java.io.IOException e) {
                        notes.add("No pictures of " + input.session() + ": " + e.getMessage() + ".");
                    }
                }
                nights.sort(java.util.Comparator.comparing(n -> n.night().date()));
                return null;
            }

            @Override
            protected void done() {
                if (closed || evidenceWorker != this) return;
                evidenceWorker = null;
                evidenceTargetId = null;
                if (isCancelled()) return;
                try {
                    get();
                    evidenceNights.put(key, List.copyOf(nights));
                    evidenceNotes.put(key, List.copyOf(notes));
                } catch (Exception e) {
                    evidenceNights.put(key, List.of());
                    evidenceNotes.put(key, List.of("The frames could not be read: " + message(e)));
                }
                if (shown != null && shown.id().equals(id)) updateEvidenceView();
            }
        };
        evidenceWorker.execute();
    }

    /** The nights of an object for its evidence: this night, then its linked nights that have a plate-solved reduction. */
    private void evidenceInputs(ReportedObjects.ReportedObject object, List<ReportEvidence.NightInput> inputs, List<String> notes) {
        inputs.add(new ReportEvidence.NightInput(sessionLabel(report), files, header, object,
                List.copyOf(chosenObservations(object)), site, report.faintMoverFwhm(), howFound(object)));
        for (LinkedExport.Night n : nightsOf(object.id())) {
            var reduced = n.night().reduction() == null ? null : n.night().reduction().reduction();
            if (reduced == null) {
                notes.add("No pictures of " + sessionLabel(n.night().report()) + ": its frames have no checked plate solution.");
                continue;
            }
            inputs.add(new ReportEvidence.NightInput(sessionLabel(n.night().report()), reduced.files(), reduced.header(),
                    n.object(), n.chosen(), n.night().site(), n.night().report().faintMoverFwhm(), howFound(n.object())));
        }
    }

    /** The evidence of an object is read again when its linked nights change: its ID with their report folders. */
    private String evidenceKey(ReportedObjects.ReportedObject object) {
        StringBuilder key = new StringBuilder(object.id());
        for (LinkedExport.Night n : nightsOf(object.id())) key.append('|').append(n.night().report().folder().getPath());
        return key.toString();
    }

    /** A report's session, as workspaces name it ({@link EvidenceAssembly#session}). */
    private static String sessionLabel(ReportedObjects.Report report) {
        return EvidenceAssembly.session(report.folder());
    }

    /** How the object was found on its night, for the evidence pack. */
    private static String howFound(ReportedObjects.ReportedObject object) {
        return object.measured() ? "detected as a track" : "found by the faint-mover search";
    }

    /** Shows the shown object's stacks, or the chosen step of a night, from what has been read. */
    private void updateEvidenceView() {
        ReportedObjects.ReportedObject object = shown;
        String key = object == null ? null : evidenceKey(object);
        List<EvidencePack.NightEvidence> nights = key == null ? null : evidenceNights.get(key);
        boolean stepping = evidenceStepsButton.isSelected();
        evidenceNightChoice.setVisible(stepping && nights != null && nights.size() > 1);
        evidenceStepSlider.setVisible(stepping && nights != null && !nights.isEmpty());
        updatePackButton();
        if (object == null) {
            evidenceImage.setImage(null);
            evidenceStatus.setText("Choose an object.");
            return;
        }
        if (nights == null) return;
        List<String> notes = evidenceNotes.getOrDefault(key, List.of());
        if (nights.isEmpty()) {
            evidenceImage.setImage(null);
            evidenceStatus.setText(notes.isEmpty() ? "No pictures." : String.join(" ", notes));
            return;
        }
        String names = String.join("|", nights.stream().map(n -> n.night().date()).toList());
        if (!names.equals(evidenceChoiceKey)) {
            evidenceChoiceKey = names;
            evidenceNightChoice.removeAllItems();
            for (var n : nights) evidenceNightChoice.addItem(n.night().date());
        }
        if (!stepping) {
            evidenceImage.setImage(EvidencePictures.panel(nights.stream().map(EvidencePack.NightEvidence::night).toList()));
            StringBuilder text = new StringBuilder();
            for (var n : nights) {
                var trio = n.night().trio();
                text.append(n.night().date()).append(": ").append(n.night().frames());
                if (trio.snr() != null) text.append(String.format(Locale.ROOT, ", SNR %.1f along the motion", trio.snr()));
                if (trio.cleanOmitted() != null) text.append(" (stars not removed: ").append(trio.cleanOmitted()).append(')');
                text.append(".  ");
            }
            for (String note : notes) text.append(note).append("  ");
            evidenceStatus.setText(text.toString().strip());
            return;
        }
        int night = Math.max(0, Math.min(nights.size() - 1, evidenceNightChoice.getSelectedIndex()));
        var chosen = nights.get(night);
        if (chosen.steps() == null || chosen.steps().steps().isEmpty()) {
            evidenceImage.setImage(null);
            evidenceStatus.setText("No steps for " + chosen.night().date()
                    + (chosen.steps() != null && chosen.steps().omitted() != null ? ": " + chosen.steps().omitted() : "."));
            return;
        }
        List<BufferedImage> steps = evidenceSteps.computeIfAbsent(key + "/" + night,
                k -> EvidencePack.steps(object.id(), chosen));
        if (evidenceStepSlider.getMaximum() != steps.size() - 1) evidenceStepSlider.setMaximum(steps.size() - 1);
        int step = Math.min(evidenceStepSlider.getValue(), steps.size() - 1);
        evidenceImage.setImage(steps.get(step));
        evidenceStatus.setText("Step " + (step + 1) + " of " + steps.size() + " on " + chosen.night().date()
                + (chosen.steps().starsRemoved() ? ": the object stays at the ticks; the static sky is subtracted."
                : ": the object stays at the ticks while the stars move."));
    }

    /** Whether no object is in the MPC file, so there is nothing to put in an evidence pack. */
    private boolean lacksExportObjects() {
        return report.objects().stream().noneMatch(o -> Boolean.TRUE.equals(exported.get(o.id())));
    }

    /**
     * Why no evidence pack can be written now, or null when it can: the pack holds the objects ticked for the MPC file
     * and the file itself, so it needs both.
     */
    private String packBlocker() {
        if (lacksExportObjects()) return "Tick Export for the objects to put in the pack.";
        if (psvArea.getText().isBlank()) {
            return "The MPC file is not ready yet, and the pack holds it. Under Export · ADES PSV on the right:"
                    + (exportProblems.isEmpty() ? "" : "\n\n" + String.join("\n", exportProblems));
        }
        return null;
    }

    /** Enables Export evidence pack… when a pack can be written, and otherwise says why in its tooltip. */
    private void updatePackButton() {
        boolean exporting = evidencePackWorker != null;
        String blocker = packBlocker();
        evidencePackButton.setText(exporting ? "Exporting…" : "Export evidence pack…");
        evidencePackButton.setEnabled(!exporting && blocker == null);
        evidencePackButton.setToolTipText(exporting ? "Writing the evidence pack…"
                : blocker == null ? EVIDENCE_PACK_TIP : lacksExportObjects() ? blocker
                : "The MPC file is not ready yet: see what is missing under Export · ADES PSV on the right.");
    }

    /** Shows or hides the indeterminate progress bar, stage label and busy cursor during evidence-pack export. */
    private void setEvidencePackBusy(boolean busy, String stage) {
        evidencePackProgressBar.setIndeterminate(busy);
        evidencePackProgressBar.setVisible(busy);
        evidencePackProgressLabel.setText(busy && stage != null ? stage : "");
        evidencePackProgressLabel.setVisible(busy);
        if (evidenceRootPanel != null) {
            evidenceRootPanel.setCursor(busy ? Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) : null);
        }
        updatePackButton();
    }

    /**
     * Writes an evidence pack of the objects in the MPC file: asks for its title and who prepared it, then a folder, and
     * reads each object's nights again with their animations.
     */
    private void exportEvidencePack() {
        if (evidencePackWorker != null) return;
        if (packBlocker() == null && !magnitudesSettled("Export evidence pack")) return;
        String ades = psvArea.getText();
        List<ReportedObjects.ReportedObject> objects = report.objects().stream()
                .filter(o -> Boolean.TRUE.equals(exported.get(o.id()))).toList();
        String blocker = packBlocker();
        if (blocker != null || objects.isEmpty() || ades == null || ades.isBlank()) {
            JTextArea why = new JTextArea(blocker == null ? "Tick Export for the objects to put in the pack." : blocker);
            why.setEditable(false);
            why.setLineWrap(true);
            why.setWrapStyleWord(true);
            why.setOpaque(false);
            why.setColumns(48);
            JOptionPane.showMessageDialog(this, why, "Export evidence pack", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<String> names = new ArrayList<>();
        for (var o : objects) names.add(packName(o));
        JTextField title = new JTextField("Evidence for " + String.join(", ", names), 40);
        JTextField subtitle = new JTextField(30);
        String submitter;
        try {
            submitter = MpcExport.context(settings.getConfig()).submitter();
        } catch (RuntimeException unknown) {
            submitter = null;
        }
        JTextField by = new JTextField(submitter == null ? "" : submitter, 30);
        JPanel form = new JPanel(new GridLayout(0, 1, 0, UiStyle.space(2)));
        form.add(new JLabel("Title"));
        form.add(title);
        form.add(new JLabel("Subtitle (optional)"));
        form.add(subtitle);
        form.add(new JLabel("Prepared by (optional, shown in the summary)"));
        form.add(by);
        if (JOptionPane.showConfirmDialog(this, form, "Export evidence pack", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        JFileChooser chooser = WindowSizing.fileChooser(report.folder());
        chooser.setDialogTitle("Folder for the evidence pack (a new folder named after it is fine)");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setSelectedFile(new File(report.folder(), "evidence_pack"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File folder = chooser.getSelectedFile();
        List<PackObject> packObjects = new ArrayList<>();
        for (var o : objects) packObjects.add(packObject(o));
        AppConfig config = settings.getConfig().copy();
        String latitude = config.siteLat, longitude = config.siteLong, altitude = config.siteAltitude;
        double cloudLimit = cloudSpread.getAsDouble();
        AdesPsv.Context packContext = shownContext;
        List<AdesPsv.Tracklet> allPackTracklets = new ArrayList<>();
        Map<MpcObservation, String> packSessionOf = new HashMap<>();
        Map<MpcObservation, List<MpcObservation>> packMeasuredWith = new HashMap<>();
        Map<String, File> packPreparedOf = new HashMap<>();
        for (PackObject p : packObjects) {
            allPackTracklets.addAll(p.tracklets());
            packMeasuredWith.putAll(p.measuredWith());
            p.reportOf().forEach((obs, repFolder) -> {
                String session = EvidenceAssembly.session(repFolder);
                packSessionOf.put(obs, session);
                packPreparedOf.putIfAbsent(session, repFolder.getAbsoluteFile().getParentFile());
            });
        }
        boolean rebuildAdes = packContext != null && !allPackTracklets.isEmpty() && !allPackTracklets.equals(shownTracklets);
        boolean measureAdditionalMagnitudes = magnitudeWorker == null;
        Map<MpcObservation, AdesPsv.Photometry> initialMagnitudes = magnitudes == null ? Map.of() : magnitudes.photometry();
        List<Map<String, Object>> initialColourLeftOut = magnitudes == null ? List.of() : magnitudes.leftOut();
        Map<String, List<Map<String, Object>>> weakSubStacks = new LinkedHashMap<>();
        for (var o : objects) weakSubStacks.put(packName(o), shownWeakSubStacks.getOrDefault(o.id(), List.of()));
        String packTitle = title.getText().isBlank() ? "Evidence for " + String.join(", ", names) : title.getText().strip();
        String packSubtitle = subtitle.getText().isBlank() ? null : subtitle.getText().strip();
        String preparedBy = by.getText().isBlank() ? null : by.getText().strip();
        evidencePackWorker = new SwingWorker<EvidencePack.Written, String>() {
            @Override
            protected EvidencePack.Written doInBackground() throws Exception {
                PrintStream quiet = new PrintStream(java.io.OutputStream.nullOutputStream(), true, java.nio.charset.StandardCharsets.UTF_8);
                Map<MpcObservation, AdesPsv.Photometry> effectiveMagnitudes = initialMagnitudes;
                List<Map<String, Object>> effectiveColourLeftOut = initialColourLeftOut;
                String packAdes = ades;
                if (rebuildAdes) {
                    if (measureAdditionalMagnitudes) {
                        publish("Measuring Gaia magnitudes for linked nights…");
                        java.util.function.BooleanSupplier stop = () -> closed || isCancelled();
                        ExportMagnitudes.Result measured = ExportMagnitudes.measure(allPackTracklets, packSessionOf, packMeasuredWith, session -> {
                            File prepared = packPreparedOf.get(session);
                            if (prepared == null) return ExportMagnitudes.Frames.none("The session's frames were not found.");
                            var frames = magnitudeFrames.get(prepared);
                            if (frames == null) {
                                frames = ExportMagnitudes.frames(prepared, config);
                                if (!stop.getAsBoolean()) magnitudeFrames.put(prepared, frames);
                            }
                            return frames;
                        }, magnitudeCache, quiet, stop);
                        effectiveMagnitudes = measured.photometry();
                        effectiveColourLeftOut = measured.leftOut();
                    }
                    packAdes = AdesPsv.write(List.of(new AdesPsv.Block(packContext, allPackTracklets)), effectiveMagnitudes);
                }
                List<EvidencePack.ObjectEvidence> evidence = new ArrayList<>();
                List<String> checks = new ArrayList<>();
                List<File> reportFolders = new ArrayList<>();
                File findOrbExe = EvidencePack.findFindOrb(null, config.findOrbExecutable);
                int total = packObjects.size();
                for (int i = 0; i < total; i++) {
                    if (isCancelled()) return null;
                    PackObject p = packObjects.get(i);
                    publish("Building evidence for " + p.name() + (total > 1 ? " (" + (i + 1) + "/" + total + ")" : "") + "…");
                    var input = ReportEvidence.input(p.name(), p.tracklets(), p.nights(), p.ownNights(), p.orbit(), effectiveMagnitudes,
                            latitude, longitude, altitude, cloudLimit);
                    var o = EvidenceAssembly.object(input, quiet);
                    if (findOrbExe != null) {
                        publish("Running Find_Orb cross-check for " + p.name() + "…");
                        o = EvidenceAssembly.withFindOrb(findOrbExe, packAdes, o, quiet);
                    }
                    if (o.orbit() == null) o = withNotes(o, p.ownNotes());
                    evidence.add(o);
                    checks.addAll(ReportEvidence.knownObjectChecks(p.name(), o, p.nights()));
                    for (var n : p.nights()) reportFolders.add(n.report());
                }
                if (isCancelled()) return null;
                publish("Measuring known-asteroid O − C offsets…");
                List<EvidencePack.DatasetOffsets> offsets = EvidenceAssembly.offsetsFromReports(reportFolders, latitude, longitude, altitude);
                List<EvidencePack.DetectionSettings> detectionSettings = EvidenceAssembly.detectionSettingsFromReports(reportFolders);
                List<EvidencePack.SessionProvenance> sessionProvenance = EvidenceAssembly.sessionProvenanceFromReports(reportFolders, detectionSettings);
                eu.startales.spacepixels.mpc.MpcContextFile mpcContext = reportFolders.isEmpty() ? null
                        : eu.startales.spacepixels.mpc.MpcContextFile.find(reportFolders.iterator().next());
                String mpcContextJson = mpcContext == null ? null
                        : mpcContext.filteredJson(sessionProvenance.stream().map(EvidencePack.SessionProvenance::session).toList());
                var reproduction = new EvidencePack.Reproduction(EvidenceAssembly.observatoryCode(packAdes), null, sessionProvenance, mpcContextJson);
                List<String> notes = EvidenceAssembly.packNotes(evidence, weakSubStacks, effectiveColourLeftOut);
                var pack = new EvidencePack.Pack(folder.getName(), packTitle, packSubtitle, preparedBy,
                        eu.startales.spacepixels.util.BuildInfo.softwareLabel(), List.of(), evidence, packAdes, checks, notes,
                        offsets, detectionSettings, reproduction);
                if (isCancelled()) return null;
                publish("Writing HTML, PDF, animations and zip archives…");
                return EvidencePack.write(pack, folder, new EvidencePack.Tools(EvidencePack.findFfmpeg(null),
                        EvidencePack.findBrowser(null)));
            }

            @Override
            protected void process(List<String> chunks) {
                if (closed || evidencePackWorker != this || chunks.isEmpty()) return;
                String stage = chunks.getLast();
                evidencePackProgressLabel.setText(stage);
                evidenceStatus.setText(stage);
            }

            @Override
            protected void done() {
                if (evidencePackWorker == this) evidencePackWorker = null;
                if (closed) return;
                setEvidencePackBusy(false, null);
                if (isCancelled()) return;
                try {
                    EvidencePack.Written written = get();
                    if (written == null) return;
                    StringBuilder text = new StringBuilder("The evidence pack is in " + written.folder().getPath() + ".\n\n"
                            + "To share: " + written.full().getName() + " (everything) or " + written.small().getName()
                            + " (summary and positions).");
                    if (!written.leftOut().isEmpty()) text.append("\n\nLeft out:\n").append(String.join("\n", written.leftOut()));
                    evidenceStatus.setText("Evidence pack written to " + written.folder().getPath() + ".");
                    JOptionPane.showMessageDialog(AsteroidsCometsWindow.this, text.toString(), "Export evidence pack",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    evidenceStatus.setText("The evidence pack was not written: " + message(e));
                    JOptionPane.showMessageDialog(AsteroidsCometsWindow.this, "The evidence pack was not written: " + message(e),
                            "Export evidence pack", JOptionPane.ERROR_MESSAGE);
                }
            }
        };
        setEvidencePackBusy(true, "Preparing evidence pack…");
        evidenceStatus.setText("Writing the evidence pack…");
        evidencePackWorker.execute();
    }

    /**
     * What the evidence pack of one object is built from, as the window holds it: its name in the pack, its tracklets,
     * its included nights (this night first), its nights' frames with its own positions and the notes on those without
     * pictures (for a pack without an orbit), its orbit as fitted here (null: refitted to the included nights), and its
     * magnitude-grouping and report-folder maps.
     */
    private record PackObject(String name, List<AdesPsv.Tracklet> tracklets, List<ReportEvidence.ReportNight> nights,
                              List<ReportEvidence.NightInput> ownNights, List<String> ownNotes, TargetedSearch.Fitted orbit,
                              Map<MpcObservation, List<MpcObservation>> measuredWith,
                              Map<MpcObservation, File> reportOf) { }

    /** Gathers an object's pack input on the EDT, including all exportable linked nights unless This night only is ticked. */
    private PackObject packObject(ReportedObjects.ReportedObject object) {
        ExportNights file = exportNights(object);
        ObservingSite thisSite = resolvedSite();
        boolean singleNight = thisNightOnly.contains(object.id());
        ReportEvidence.PackSelection selection = ReportEvidence.packSelection(
                object.id(), file.own(), file.others(), thisSite, singleNight);
        Set<String> includedSessions = new java.util.HashSet<>();
        for (ReportEvidence.ReportNight n : selection.nights()) {
            includedSessions.add(EvidenceAssembly.session(n.report()));
        }
        List<ReportEvidence.NightInput> allOwn = new ArrayList<>();
        List<String> ownNotes = new ArrayList<>();
        evidenceInputs(object, allOwn, ownNotes);
        List<ReportEvidence.NightInput> own = allOwn.stream()
                .filter(n -> includedSessions.contains(n.session())).toList();
        int includedCount = selection.nights().size();
        int fittedCount = orbitNights.getOrDefault(object.id(), 1);
        FindOrb.Orbit cachedOrbit = includedCount == fittedCount ? orbits.get(object.id())
                : (includedCount == 1 ? singleNightOrbits.get(object.id()) : null);
        List<FindOrb.Orbit> cachedSamples = cachedOrbit != null && cachedOrbit == orbits.get(object.id())
                ? orbitRecoverySamples.get(object.id()) : null;
        return new PackObject(packName(object), selection.tracklets(), selection.nights(), own, ownNotes,
                cachedOrbit == null ? null : new TargetedSearch.Fitted(cachedOrbit, cachedSamples),
                file.measuredWith(), file.reportOf());
    }

    /** The evidence with further notes after its own. */
    private static EvidencePack.ObjectEvidence withNotes(EvidencePack.ObjectEvidence o, List<String> notes) {
        if (notes.isEmpty()) return o;
        List<String> all = new ArrayList<>(o.notes());
        all.addAll(notes);
        return new EvidencePack.ObjectEvidence(o.name(), o.trkSub(), o.orbit(), o.nights(), o.positions(), all,
                o.found(), o.subStacks(), o.orbitSolutions());
    }

    /** An object's name in an evidence pack: its MPC designation, else its tracklet ID, else its finding ID. */
    private String packName(ReportedObjects.ReportedObject object) {
        String designation = designation(object.id());
        if (designation != null) return designation;
        String trkSub = exportedTrkSub(object);
        return trkSub != null ? trkSub : object.id();
    }

    /** A picture scaled to fit, keeping its proportions, on the window's dark background. */
    private static final class EvidenceImage extends JComponent {
        private BufferedImage image;

        EvidenceImage() {
            setPreferredSize(new Dimension(UiStyle.space(360), UiStyle.space(160)));
        }

        void setImage(BufferedImage image) {
            this.image = image;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setColor(new Color(0x202838));
                g.fillRect(0, 0, getWidth(), getHeight());
                if (image == null) return;
                double scale = Math.min(getWidth() / (double) image.getWidth(), getHeight() / (double) image.getHeight());
                int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
                int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale < 1
                        ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                g.drawImage(image, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
            } finally {
                g.dispose();
            }
        }
    }

    private JComponent lightCurvePanel() {
        curveButton.setToolTipText("Cancel or retry measuring the object's light curve across the session");
        binChoice.setToolTipText("Averages consecutive frames: less noise for a faint object, but a change faster than a bin is smoothed away");
        binChoice.addActionListener(e -> updateCurve());
        curveButton.addActionListener(e -> {
            if (curveWorker != null) {
                curveWorker.cancel(true);
            } else if (shown != null) {
                autoCurveTried.remove(shown.id());
                curveNeedsRetry.remove(shown.id());
                measureLightCurve(shown);
            }
        });
        curveButton.setVisible(false);
        curveSaveButton.addActionListener(e -> saveCurve());
        curveSaveButton.setEnabled(false);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        buttons.add(curveButton);
        buttons.add(curveSaveButton);
        buttons.add(binChoice);
        curveLabel.setForeground(UiStyle.helpColor());
        JPanel north = new JPanel(new BorderLayout());
        north.add(buttons, BorderLayout.NORTH);
        north.add(curveLabel, BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(north, BorderLayout.NORTH);
        panel.add(curvePlot, BorderLayout.CENTER);
        // Clear of the split pane's handle, which would cover the start of the text.
        panel.setBorder(BorderFactory.createEmptyBorder(0, UiStyle.space(8), 0, 0));
        return panel;
    }

    /** Measures {@code object}'s light in each frame on a worker, with the comparison stars, and keeps the curve. */
    private void measureLightCurve(ReportedObjects.ReportedObject object) {
        if (object == null || object.positions().isEmpty()) return;
        if (curveWorker != null) {
            if (object.id().equals(curveTargetId)) return;
            curveWorker.cancel(true);
        }
        autoCurveTried.add(object.id());
        curveNeedsRetry.remove(object.id());
        curveTargetId = object.id();
        double fwhm = LightCurve.fwhm(report, object);
        var samples = LightCurve.samples(report, object);
        double speed = LightCurve.pixelsPerMinute(object, samples);
        WcsCoordinateTransformer sky = sky();
        updateAutoMeasureButtons();
        if (shown == object) curveLabel.setText("Measuring " + object.id() + "'s light curve in " + samples.size() + " frames…");
        var appConfigSnapshot = settings == null ? null : settings.getConfig().copy();
        curveWorker = new SwingWorker<LightCurve.Curve, String>() {
            @Override protected LightCurve.Curve doInBackground() throws Exception {
                LightCurve.Frames frames = AsteroidsCometsWindow.this::readFrame;
                double[] box = LightCurve.pathBox(samples);
                short[][] middle = frames.pixels(samples.get(samples.size() / 2).frameNumber());
                var candidates = PhotometryStars.candidates(catalogue);
                var comparisons = LightCurve.comparisonStars(middle, sky, candidates, box, fwhm);
                String note = null;
                if (comparisons.size() < PhotometryStars.MIN_USABLE && catalogue != null && catalogue.field != null && header != null
                        && catalogue.field.widthDeg * catalogue.field.heightDeg <= MAX_DEEPER_FIELD_SQUARE_DEGREES) {
                    // Too few usable stars in the saved catalogue (all saturated on a large telescope): fetch fainter ones once.
                    if (fetchedStars.isEmpty()) {
                        publish("Fetching fainter Gaia stars for comparison stars…");
                        try {
                            fetchedStars = new eu.startales.spacepixels.skycatalog.SkyCatalogueClient(appConfigSnapshot)
                                    .fetchStars(catalogue.field, DEEPER_COMPARISON_STARS, catalogue.gaiaRelease());
                        } catch (java.io.IOException cannotFetch) {
                            note = "fainter Gaia stars could not be fetched (" + cannotFetch.getMessage() + ")";
                        }
                    }
                    if (!fetchedStars.isEmpty()) {
                        var deeper = new ArrayList<>(candidates);
                        deeper.addAll(fetchedStars);
                        var more = LightCurve.comparisonStars(middle, sky, deeper, box, fwhm);
                        if (more.size() > comparisons.size()) {
                            comparisons = more;
                            note = String.format(Locale.US, "comparison stars from %s to G %.1f, fetched for this window",
                                    catalogue.gaiaRelease().displayName(), DEEPER_COMPARISON_STARS);
                        }
                    }
                }
                publish("Measuring " + object.id() + " in " + samples.size() + " frames with " + comparisons.size() + " comparison stars…");
                return LightCurve.measure(object.id(), object.measured(), samples, frames, comparisons, fwhm, speed, MAX_SUB_STACK_BYTES,
                        note, () -> closed || isCancelled());
            }

            @Override protected void process(List<String> chunks) {
                if (!closed && shown == object) curveLabel.setText(chunks.getLast());
            }

            @Override protected void done() {
                if (curveWorker == this) {
                    curveWorker = null;
                    curveTargetId = null;
                }
                if (closed) return;
                if (isCancelled()) {
                    if (shown == object) {
                        curveNeedsRetry.add(object.id());
                        curveLabel.setText(object.id() + "'s light curve was cancelled.");
                    } else {
                        // Cancelled automatically when switching to another object: allow auto-measure if selected again.
                        autoCurveTried.remove(object.id());
                    }
                    updateAutoMeasureButtons();
                    return;
                }
                try {
                    var curve = get();
                    if (curve != null) {
                        curves.put(object.id(), curve);
                        measurementEntry(object.id()).lightCurve = SavedMeasurements.SavedCurve.from(curve);
                        saveMeasurements();
                    }
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    curveNeedsRetry.add(object.id());
                    updateAutoMeasureButtons();
                    if (shown == object) curveLabel.setText(object.id() + "'s light curve could not be measured: " + cause.getMessage());
                    return;
                }
                updateAutoMeasureButtons();
                if (shown == object) updateCurve();
            }
        };
        curveWorker.execute();
    }

    /** One frame's pixels, read from its file. */
    private short[][] readFrame(int frameNumber) throws java.io.IOException {
        var file = files[frameNumber - 1];
        try (Fits fits = new Fits(new File(file.getFilePath()))) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            if (!(kernel instanceof short[][] pixels)) throw new java.io.IOException(file.getFileName() + " is not a 16-bit monochrome frame");
            return pixels;
        } catch (nom.tam.fits.FitsException e) {
            throw new java.io.IOException(file.getFileName() + ": " + e.getMessage(), e);
        }
    }

    /** The bin size chosen, in frames. */
    private int binSize() {
        return LightCurve.BIN_SIZES[Math.max(0, binChoice.getSelectedIndex())];
    }

    /** The fetch's comparison-star warning, as a sentence after the label's text, or empty. */
    private String catalogueWarning() {
        String warning = catalogue == null || catalogue.photometryCheck == null ? null : catalogue.photometryCheck.warning();
        return warning == null ? "" : " " + warning;
    }

    /** Shows the shown object's curve and its summary, or what measuring it would do. */
    private void updateCurve() {
        var curve = shown == null ? null : curves.get(shown.id());
        curvePlot.curve = curve;
        curvePlot.binSize = binSize();
        curvePlot.repaint();
        curveSaveButton.setEnabled(curve != null);
        if (shown == null) { curveLabel.setText(" "); return; }
        if (curve == null) {
            if (curveWorker != null && shown.id().equals(curveTargetId)) {
                curveLabel.setText("Measuring " + shown.id() + "'s light curve…");
            } else if (subStackWorker != null && shown.id().equals(subStackTargetId)) {
                curveLabel.setText("Measuring " + shown.id() + " in sub-stacks first; light curve starts next…");
            } else {
                curveLabel.setHtml(shown.id() + "'s light curve is measured automatically when selected"
                        + (shown.measured() ? "" : " (at its fitted positions; single-frame faint-mover values are noisy)")
                        + (catalogue == null ? ". Without a sky catalogue the curve is not corrected for transparency." : ".")
                        + catalogueWarning());
            }
            return;
        }
        int size = binSize();
        var summary = size > 1 ? LightCurve.summarise(LightCurve.bin(curve, size)) : LightCurve.summarise(curve);
        String stars = curve.corrected() ? "corrected with " + curve.comparisonStars() + " comparison stars" : "uncorrected";
        if (curve.fewComparisonStars()) {
            stars += String.format(Locale.US, " (only %d usable comparison stars, %d needed for a reliable correction)",
                    curve.comparisonStars(), PhotometryStars.MIN_USABLE);
        }
        curveLabel.setHtml(String.format(Locale.US, "%s · %d %s · %s%s · %s · aperture %.1f px · "
                        + "median %s · amplitude (5–95 %%) %s mag · scatter %s mag. Relative magnitudes, not calibrated; "
                        + "flagged points (hollow) are left out of the summary%s; a single frame far out of the others is left "
                        + "out of %sthe amplitude.", curve.id(), summary.points(),
                size > 1 ? "bins of " + size + " frames" : "frames", stars,
                curve.comparisonNote() == null ? "" : " · " + curve.comparisonNote(),
                curve.onReference() ? "fixed stars subtracted" : "fixed stars not subtracted (path too long)",
                curve.apertureRadius(), magnitude(summary.median()), magnitude(summary.amplitude()), magnitude(summary.scatter()),
                size > 1 ? " and the bins" : "", size > 1 ? "its bin and " : ""));
    }

    /** A magnitude to two decimals, or a dash when there is none. */
    private static String magnitude(double value) {
        return Double.isFinite(value) ? String.format(Locale.US, "%.2f", value) : "–";
    }

    /** Writes the curve's CSV where the user chooses. */
    private void saveCurve() {
        var curve = shown == null ? null : curves.get(shown.id());
        if (curve == null) return;
        JFileChooser chooser = WindowSizing.fileChooser(report.folder());
        chooser.setSelectedFile(new File(report.folder(), curve.id().toLowerCase(Locale.ROOT) + "_lightcurve.csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File target = chooser.getSelectedFile();
        String text = LightCurve.csv(curve, binSize());
        writeOnWorker(() -> Files.writeString(target.toPath(), text, StandardCharsets.UTF_8), problem -> curveLabel.setText(problem == null
                ? "Saved " + target.getName() + "." : "The light curve was not saved: " + problem));
    }

    /** Wraps the right side panel in a resizable width-tracking scroll pane so splitters are never blocked. */
    private static JScrollPane buildSideScroll(JComponent content) {
        WidthTrackingPanel host = new WidthTrackingPanel();
        host.add(content, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(host);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setMinimumSize(new Dimension(UiStyle.space(180), UiStyle.space(160)));
        scroll.setPreferredSize(new Dimension(UiStyle.space(440), UiStyle.space(600)));
        scroll.getVerticalScrollBar().setUnitIncrement(UiStyle.space(20));
        return scroll;
    }

    /** Scrolls the right panel cleanly back to the top ("Before you report"). */
    private void scrollSideToTop() {
        if (sideScroll == null) return;
        SwingUtilities.invokeLater(() -> {
            if (closed || sideScroll == null) return;
            sideScroll.getViewport().setViewPosition(new Point(0, 0));
            sideScroll.getVerticalScrollBar().setValue(0);
            sideScroll.getHorizontalScrollBar().setValue(0);
        });
    }

    /** Identification, the submission details and the export. */
    private JComponent sidePanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(title("Before you report"));
        panel.add(new WrappingHelpLabel("Report under your own observatory code, or for archive data under the telescope's, "
                + "after contacting its reviewer. Report known objects first; never single positions or marginal detections.", 320));
        JButton guide = new JButton("MPC reporting guide");
        guide.setToolTipText(REPORTING_GUIDE);
        guide.addActionListener(e -> browse(REPORTING_GUIDE));
        guide.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(guide);
        panel.add(Box.createVerticalStrut(UiStyle.space(10)));
        panel.add(title("Identification"));
        configureIdentificationTables();
        panel.add(identificationScroll);
        identificationMatchesTitle.setForeground(UiStyle.helpColor());
        identificationMatchesInfoLink.setToolTipText(
                "How Offset and Motion are calculated for Nearby & MPC ITF matches, and possible uncertainties");
        identificationMatchesInfoLink.setMargin(new Insets(0, UiStyle.space(2), 0, UiStyle.space(2)));
        identificationMatchesHeader.setOpaque(false);
        identificationMatchesHeader.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(6), UiStyle.space(2), UiStyle.space(2), 0));
        identificationMatchesHeader.setAlignmentX(LEFT_ALIGNMENT);
        identificationMatchesHeader.add(identificationMatchesTitle);
        identificationMatchesHeader.add(identificationMatchesInfoLink);
        testItfOrbitButton.setToolTipText("Run a read-only trial orbit combining your selected observations with the selected MPC ITF tracklet "
                + "(never exported as your observations)");
        testItfOrbitButton.setVisible(false);
        testItfOrbitButton.addActionListener(e -> testOrbitWithSelectedItf());
        identificationMatchesHeader.add(testItfOrbitButton);
        identificationMatchesHeader.setVisible(false);
        panel.add(identificationMatchesHeader);
        panel.add(identificationMatchesScroll);
        identificationLinksPanel.setLayout(new BoxLayout(identificationLinksPanel, BoxLayout.Y_AXIS));
        identificationLinksPanel.setOpaque(false);
        identificationLinksPanel.setAlignmentX(LEFT_ALIGNMENT);
        identificationLinksPanel.setVisible(false);
        panel.add(identificationLinksPanel);
        panel.add(Box.createVerticalStrut(UiStyle.space(4)));
        JButton mpchecker = new JButton("MPChecker…");
        mpchecker.setToolTipText("Copies the date, position and code of the middle selected observation and opens the MPC's MPChecker");
        mpchecker.addActionListener(e -> openMpchecker());
        mpchecker.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(mpchecker);
        panel.add(Box.createVerticalStrut(UiStyle.space(10)));
        panel.add(title("Other nights"));
        nightsLabel.setForeground(UIManager.getColor("Label.foreground"));
        panel.add(nightsLabel);
        linkButton.setToolTipText("Choose the report of another night and the object there that is this one; the link is kept "
                + "beside both reports (" + NightLinks.FILE_NAME + ")");
        linkButton.addActionListener(e -> linkAnotherNight());
        visitsButton.addActionListener(e -> { if (shown != null) showLinkedVisits(shown.id()); });
        unlinkButton.setToolTipText("Removes this object's links to other nights, here and beside the other reports");
        unlinkButton.addActionListener(e -> unlinkNights());
        JPanel nightButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        nightButtons.add(linkButton);
        nightButtons.add(visitsButton);
        nightButtons.add(unlinkButton);
        nightButtons.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(nightButtons);
        thisNightOnlyBox.setToolTipText("Puts only this night's observations in the file, without the linked nights");
        thisNightOnlyBox.setAlignmentX(LEFT_ALIGNMENT);
        thisNightOnlyBox.addActionListener(e -> {
            if (shown == null) return;
            if (thisNightOnlyBox.isSelected()) thisNightOnly.add(shown.id()); else thisNightOnly.remove(shown.id());
            refreshObjects();
            refreshExport();
        });
        panel.add(thisNightOnlyBox);
        panel.add(Box.createVerticalStrut(UiStyle.space(10)));
        panel.add(title("Orbit · Built-in & Find_Orb"));
        orbitSolverCombo.setToolTipText("Built-in runs SpacePixels' own preliminary orbit solver with no external program; "
                + "Find_Orb uses Bill Gray's local fo64/fo executable or opens the online Find_Orb page");
        orbitSolverCombo.addActionListener(e -> updateOrbit());
        JPanel solverRow = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        solverRow.add(new JLabel("Solver"));
        solverRow.add(orbitSolverCombo);
        solverRow.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(solverRow);
        JButton findOrb = new JButton("Compute orbit");
        findOrb.setToolTipText("Fits a preliminary orbit to the selected observations using the selected solver (Built-in or Find_Orb)");
        findOrb.addActionListener(e -> openFindOrb());
        JButton chooseFindOrb = new JButton("Find_Orb program…");
        chooseFindOrb.setToolTipText("Optional: choose fo64.exe or fo32.exe (Windows) or fo (Linux, BSD, macOS) in the console Find_Orb folder");
        chooseFindOrb.addActionListener(e -> chooseFindOrb());
        showOrbitButton.setToolTipText("Opens the interactive 3D orbit viewer with elements, zoom and time animation");
        showOrbitButton.addActionListener(e -> showOrbitWindow());
        JPanel orbitButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        orbitButtons.add(findOrb);
        orbitButtons.add(chooseFindOrb);
        orbitButtons.add(showOrbitButton);
        orbitButtons.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(orbitButtons);
        recoveryButton.setToolTipText("Where the object will be on the following nights and how uncertain that is: "
                + "the sky from your site, a chart with your camera's field, and the plan as a table");
        recoveryButton.setAlignmentX(LEFT_ALIGNMENT);
        recoveryButton.addActionListener(e -> openFollowUpPlanner());
        panel.add(recoveryButton);
        panel.add(findOrbPathLabel);
        panel.add(orbitLabel);
        panel.add(new WrappingHelpLabel("Built-in fits preliminary short- and multi-night orbits directly in SpacePixels. "
                + "Optional local Find_Orb (fo64.exe or fo32.exe on Windows, fo on Linux, BSD and macOS) adds full planetary perturbations.", 320));
        JButton getFindOrb = AccessibleControls.link("Get Find_Orb", "Open the Find_Orb download page", () -> browse(FIND_ORB_DOWNLOAD));
        getFindOrb.setToolTipText(FIND_ORB_DOWNLOAD);
        getFindOrb.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(getFindOrb);
        updateOrbit();
        panel.add(Box.createVerticalStrut(UiStyle.space(10)));
        panel.add(title("At the MPC"));
        JPanel designationRow = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        designationRow.add(new JLabel("MPC designation"));
        designationField.setToolTipText("The designation the MPC gave this object: a provisional designation, a number, or "
                + "the temporary designation on the NEO Confirmation Page. The file then names the object by it, on every linked night.");
        designationField.addActionListener(e -> saveDesignation());
        designationRow.add(designationField);
        designationSave.setToolTipText("Saves the MPC designation typed above into mpc_records.json beside the report "
                + "(for newly designated or NEOCP objects).");
        designationSave.addActionListener(e -> saveDesignation());
        designationRow.add(designationSave);
        designationRow.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(designationRow);
        submittedBox.setToolTipText("Saves immediately when ticked or unticked (no need to click Save designation). "
                + "Tick after you have submitted this night's observations to the MPC: it unticks Export by default "
                + "and omits this night when a linked night is exported.");
        submittedBox.setAlignmentX(LEFT_ALIGNMENT);
        submittedBox.addActionListener(e -> saveSubmitted());
        panel.add(submittedBox);
        recordLabel.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(recordLabel);
        workflowHintLabel.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(workflowHintLabel);
        updateNights();
        panel.add(Box.createVerticalStrut(UiStyle.space(10)));
        panel.add(title("Details for the MPC"));
        AppConfig config = settings.getConfig();
        submitter.setText(config.mpcSubmitter);
        observers.setText(config.mpcObservers);
        measurers.setText(config.mpcMeasurers);
        design.setText(config.mpcTelescopeDesign);
        aperture.setText(config.mpcAperture);
        detector.setText(config.mpcDetector);
        mode.setSelectedItem("CMO".equals(config.mpcMode) ? "CMOS" : "CCD");
        comment.setText(config.mpcComment);
        email.setText(config.mpcEmail);
        email.setToolTipText("Where the MPC sends its replies. Sent only when you test the file with the MPC; never written into the file.");
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 2, UiStyle.space(6));
        String code = config.observatoryCode == null || config.observatoryCode.isBlank() ? "not set (Astrometry Config)" : config.observatoryCode.trim();
        row(form, c, "Observatory code", new JLabel(code));
        JButton check = new JButton("Check with JPL");
        check.setToolTipText("Asks JPL Horizons where this code's station is and compares it with the observing site.");
        check.addActionListener(e -> checkStation(config.observatoryCode));
        check.setEnabled(!code.startsWith("not set"));
        row(form, c, "", check);
        row(form, c, "", stationLabel);
        row(form, c, "Submitter", submitter);
        row(form, c, "Observers", observers);
        row(form, c, "Measurers", measurers);
        row(form, c, "Telescope design", design);
        row(form, c, "Aperture (m)", aperture);
        row(form, c, "Detector", detector);
        row(form, c, "Detector type", mode);
        row(form, c, "Comment", comment);
        row(form, c, "E-mail for MPC replies", email);
        JButton saveDetails = new JButton("Save details");
        saveDetails.addActionListener(e -> saveDetails());
        row(form, c, "", saveDetails);
        form.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(form);
        for (JTextField field : new JTextField[]{submitter, observers, measurers, design, aperture, detector, comment}) {
            field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { refreshExport(); }
                @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { refreshExport(); }
                @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { refreshExport(); }
            });
        }
        mode.addActionListener(e -> refreshExport());
        panel.add(Box.createVerticalStrut(UiStyle.space(10)));
        panel.add(title("Export · ADES PSV"));
        problemsArea.setEditable(false);
        problemsArea.setLineWrap(true);
        problemsArea.setWrapStyleWord(true);
        problemsArea.setForeground(UiStyle.helpColor());
        preventAutoScroll(problemsArea);
        JScrollPane problemsScroll = new JScrollPane(problemsArea,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        int problemsHeight = UiStyle.space(84);
        problemsScroll.setAlignmentX(LEFT_ALIGNMENT);
        problemsScroll.setMinimumSize(new Dimension(UiStyle.space(120), problemsHeight));
        problemsScroll.setPreferredSize(new Dimension(UiStyle.space(320), problemsHeight));
        problemsScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, problemsHeight));
        panel.add(problemsScroll);
        panel.add(Box.createVerticalStrut(UiStyle.space(4)));
        psvArea.setEditable(false);
        psvArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, UiStyle.bodyFont().getSize() - 1));
        preventAutoScroll(psvArea);
        JScrollPane psvScroll = new JScrollPane(psvArea,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        int psvHeight = UiStyle.space(180);
        psvScroll.setAlignmentX(LEFT_ALIGNMENT);
        psvScroll.setMinimumSize(new Dimension(UiStyle.space(120), psvHeight));
        psvScroll.setPreferredSize(new Dimension(UiStyle.space(320), psvHeight));
        psvScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, psvHeight));
        panel.add(psvScroll);
        magnitudeBar.setIndeterminate(true);
        magnitudeBar.setVisible(false);
        magnitudeBar.setPreferredSize(new Dimension(UiStyle.space(60), magnitudeBar.getPreferredSize().height));
        magnitudeLabel.setForeground(UiStyle.helpColor());
        JPanel magnitudeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(2)));
        magnitudeRow.add(magnitudeBar);
        magnitudeRow.add(magnitudeLabel);
        magnitudeRow.setAlignmentX(LEFT_ALIGNMENT);
        magnitudeRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, magnitudeRow.getPreferredSize().height));
        panel.add(magnitudeRow);
        copyButton.addActionListener(e -> {
            if (magnitudesSettled("Copy")) Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(psvArea.getText()), null);
        });
        saveButton.addActionListener(e -> savePsv());
        JPanel exportButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        exportButtons.add(copyButton);
        exportButtons.add(saveButton);
        schemaButton.setToolTipText("Checks the file against the ADES submission schema (submit.xsd), fetched once from the IAU's ADES repository");
        schemaButton.addActionListener(e -> checkSchema());
        mpcTestButton.setToolTipText("Sends the file and your e-mail address to the MPC's test service, which checks it like a "
                + "submission but does not process it");
        mpcTestButton.addActionListener(e -> testWithMpc());
        exportButtons.add(schemaButton);
        exportButtons.add(mpcTestButton);
        exportButtons.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(exportButtons);
        panel.add(new WrappingHelpLabel("SpacePixels never sends observations to the MPC. Check the file, then submit it "
                + "yourself as the MPC describes.", 320));
        panel.setBorder(BorderFactory.createEmptyBorder(0, UiStyle.space(4), UiStyle.space(8), UiStyle.space(10)));
        return panel;
    }

    private static void row(JPanel form, GridBagConstraints c, String label, JComponent control) {
        c.gridx = 0;
        c.gridy++;
        c.weightx = 0;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(control, c);
    }

    private static JLabel title(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UiStyle.sectionFont());
        label.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(4), UiStyle.space(4), UiStyle.space(4), 0));
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }

    private ReportedObjects.ReportedObject selectedObject() {
        int row = objectsTable.getSelectedRow();
        return row < 0 ? null : report.objects().get(objectsTable.convertRowIndexToModel(row));
    }

    /** Shows one object: its identification, observations and pictures, read on a worker. */
    private void show(ReportedObjects.ReportedObject object) {
        shown = object;
        playTimer.stop();
        playButton.setSelected(false);
        playButton.setText("Play");
        observationsModel.fireTableDataChanged();
        updateFit();
        updateOrbit();
        updateCurve();
        updateNights();
        updateEvidence();
        if (object == null) {
            updateFindingHeader(null);
            identificationModel.setRows(List.of());
            identificationMatchesModel.setRows(List.of());
            updateIdentificationTableSizes();
            updateIdentificationLinks(null);
            updateAutoMeasureButtons();
            return;
        }
        // Cancel any background sub-stack or light-curve measurement left over from a previously selected object.
        if (subStackWorker != null && !object.id().equals(subStackTargetId)) {
            subStackWorker.cancel(true);
        }
        if (curveWorker != null && !object.id().equals(curveTargetId)) {
            curveWorker.cancel(true);
        }
        boolean needsSubStacks = !object.measured()
                && !subStacks.containsKey(object.id())
                && !autoSubStackTried.contains(object.id())
                && object.motion() != null
                && reduction.reduction() != null;
        boolean needsCurve = !curves.containsKey(object.id())
                && !autoCurveTried.contains(object.id())
                && !object.positions().isEmpty();
        if (needsSubStacks) {
            measureSubStacks(object);
            updateCurve();
        } else if (needsCurve && subStackWorker == null) {
            measureLightCurve(object);
        }
        updateAutoMeasureButtons();
        updateIdentificationTables(object);
        updateIdentificationLinks(object);
        loadPictures(object);
    }

    /** Shows Cancel only while a measurement is running, Retry only after cancellation/failure, and hides both when idle. */
    private void updateAutoMeasureButtons() {
        if (subStackWorker != null) {
            measureButton.setText("Cancel sub-stacks");
            measureButton.setVisible(true);
            measureButton.setEnabled(true);
        } else if (shown != null && !shown.measured() && !subStacks.containsKey(shown.id())
                && subStackNeedsRetry.contains(shown.id()) && shown.motion() != null && reduction.reduction() != null) {
            measureButton.setText("Retry sub-stacks");
            measureButton.setVisible(true);
            measureButton.setEnabled(true);
        } else {
            measureButton.setVisible(false);
        }

        if (curveWorker != null) {
            curveButton.setText("Cancel light curve");
            curveButton.setVisible(true);
            curveButton.setEnabled(true);
        } else if (shown != null && !curves.containsKey(shown.id())
                && curveNeedsRetry.contains(shown.id()) && !shown.positions().isEmpty()) {
            curveButton.setText("Retry light curve");
            curveButton.setVisible(true);
            curveButton.setEnabled(true);
        } else {
            curveButton.setVisible(false);
        }
    }

    /** Prevents programmatic {@code setText} updates on bottom text areas from scrolling the outer right pane down. */
    private static void preventAutoScroll(JTextArea area) {
        if (area.getCaret() instanceof javax.swing.text.DefaultCaret caret) {
            caret.setUpdatePolicy(javax.swing.text.DefaultCaret.NEVER_UPDATE);
        }
    }

    /** Configures the structured Identification summary and candidate-matches tables with wrapped cells. */
    private void configureIdentificationTables() {
        var wrapRenderer = new WrappingTableCellRenderer();
        identificationTable.setDefaultRenderer(Object.class, wrapRenderer);
        identificationTable.setFillsViewportHeight(true);
        identificationTable.setRowSelectionAllowed(true);
        identificationTable.setShowHorizontalLines(true);
        identificationTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        identificationTable.getTableHeader().setReorderingAllowed(false);
        identificationTable.getColumnModel().getColumn(0).setPreferredWidth(UiStyle.space(115));
        identificationTable.getColumnModel().getColumn(0).setMinWidth(UiStyle.space(90));
        identificationTable.getColumnModel().getColumn(0).setMaxWidth(UiStyle.space(160));
        identificationTable.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                adjustWrappedRowHeights(identificationTable);
                updateIdentificationTableSizes();
            }
        });
        identificationScroll = new JScrollPane(identificationTable);
        identificationScroll.setAlignmentX(LEFT_ALIGNMENT);
        identificationScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);

        identificationMatchesTable.setDefaultRenderer(Object.class, wrapRenderer);
        identificationMatchesTable.setFillsViewportHeight(true);
        identificationMatchesTable.setRowSelectionAllowed(true);
        identificationMatchesTable.setShowHorizontalLines(true);
        identificationMatchesTable.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        identificationMatchesTable.getTableHeader().setReorderingAllowed(false);
        int[] widths = {88, 100, 96, 78, 62, 118};
        for (int i = 0; i < widths.length; i++) {
            var col = identificationMatchesTable.getColumnModel().getColumn(i);
            col.setPreferredWidth(UiStyle.space(widths[i]));
            col.setMinWidth(UiStyle.space(Math.min(54, widths[i])));
        }
        identificationMatchesTable.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                adjustWrappedRowHeights(identificationMatchesTable);
                updateIdentificationTableSizes();
            }
        });
        identificationMatchesTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) updateTestItfOrbitButton();
        });
        identificationMatchesTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && selectedItfMatch() != null) testOrbitWithSelectedItf();
            }
        });
        identificationMatchesScroll = new JScrollPane(identificationMatchesTable);
        identificationMatchesScroll.setAlignmentX(LEFT_ALIGNMENT);
        identificationMatchesScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        identificationMatchesScroll.setVisible(false);
    }

    /** Populates both the Identification summary table and the nearby/MPC-ITF candidate matches table for {@code object}. */
    /** Human-readable finding kind distinguishing tracks, point-like faint movers and short-trail faint movers. */
    private static String objectKindLabel(ReportedObjects.ReportedObject object) {
        if (object.measured()) return "Track";
        return object.trailed() ? "Trailed faint mover" : "Faint mover";
    }

    /** Positive exposure length in minutes for one frame, falling back to mean session/faint-mover exposure. */
    private double exposureMinutesForFrame(int frameNumber) {
        if (frameNumber >= 1 && frameNumber <= report.frames().size()) {
            long ms = report.frames().get(frameNumber - 1).exposureMillis();
            if (ms > 0) return ms / 60000.0;
        }
        if (report.faintMoverExposureMinutes() != null && Double.isFinite(report.faintMoverExposureMinutes())
                && report.faintMoverExposureMinutes() > 0) {
            return report.faintMoverExposureMinutes();
        }
        double mean = report.frames().stream().mapToLong(ReportedObjects.Frame::exposureMillis)
                .filter(ms -> ms > 0).average().orElse(Double.NaN) / 60000.0;
        return Double.isFinite(mean) && mean > 0 ? mean : Double.NaN;
    }

    /** Expected per-exposure trail vector in image pixels for a trailed faint mover, or null when unavailable. */
    private double[] trailVectorPixels(ReportedObjects.ReportedObject object, int frameNumber) {
        if (object == null || !object.trailed() || object.motion() == null) return null;
        double expMin = exposureMinutesForFrame(frameNumber);
        double vx = object.motion().vxPerMinute(), vy = object.motion().vyPerMinute();
        if (!Double.isFinite(expMin) || expMin <= 0 || !Double.isFinite(vx) || !Double.isFinite(vy)) return null;
        double dx = vx * expMin, dy = vy * expMin;
        return Double.isFinite(dx) && Double.isFinite(dy) ? new double[]{dx, dy} : null;
    }

    /** Names the shown finding above the animation; faint movers also show their score and any weak-signal note. */
    private void updateFindingHeader(ReportedObjects.ReportedObject object) {
        findingHeader.setText(findingHeaderHtml(object));
        findingHeader.setToolTipText(object != null && weakSignal(object) ? WeakSignal.EXPLANATION : null);
    }

    /** The header text for a finding; a single space when nothing is shown. */
    static String findingHeaderHtml(ReportedObjects.ReportedObject object) {
        if (object == null) return " ";
        StringBuilder text = new StringBuilder("<html><b>").append(escape(object.id())).append("</b> · ")
                .append(escape(objectKindLabel(object)));
        if (!object.names().isEmpty()) text.append(" · ").append(escape(String.join(" or ", object.names())));
        if (object.faintMover() && object.score() != null && Double.isFinite(object.score())) {
            text.append(String.format(Locale.US, " · Score %.1f", object.score()));
            if (weakSignal(object)) text.append(" · ").append(WeakSignal.LABEL);
        }
        return text.append("</html>").toString();
    }

    private void updateIdentificationTables(ReportedObjects.ReportedObject object) {
        updateFindingHeader(object);
        var rows = new ArrayList<String[]>();
        String kindLabel = objectKindLabel(object);
        rows.add(new String[]{"Object", object.id() + " · " + kindLabel});
        rows.add(new String[]{"Status", statusText(status(object))});
        if (object.score() != null && Double.isFinite(object.score())) {
            rows.add(new String[]{"Score", String.format(Locale.US, "%.1f", object.score())
                    + (weakSignal(object) ? " · " + WeakSignal.LABEL + ". " + WeakSignal.EXPLANATION : "")});
        }
        if (!object.names().isEmpty()) {
            rows.add(new String[]{"Known name", String.join(" or ", object.names()) + predictedMagnitudeSuffix(object)});
        }
        if (object.speedArcsecPerHour() != null && Double.isFinite(object.speedArcsecPerHour())) {
            String motion = String.format(Locale.US, "%.1f″/h", object.speedArcsecPerHour())
                    + (object.positionAngleDegrees() != null && Double.isFinite(object.positionAngleDegrees())
                    ? String.format(Locale.US, " · PA %.1f°", object.positionAngleDegrees()) : "");
            rows.add(new String[]{"Motion", motion});
        }
        if (object.trailed() && object.motion() != null) {
            int sampleFrame = object.positions().isEmpty() ? 0 : object.positions().getFirst().frameNumber();
            double expMin = exposureMinutesForFrame(sampleFrame);
            double speedPxMin = Math.hypot(object.motion().vxPerMinute(), object.motion().vyPerMinute());
            if (Double.isFinite(expMin) && expMin > 0 && Double.isFinite(speedPxMin)) {
                double trailPx = speedPxMin * expMin;
                Double fwhm = report.faintMoverFwhm();
                String trailDesc = fwhm != null && Double.isFinite(fwhm) && fwhm > 0
                        ? String.format(Locale.US, "%.1f px (%.1f FWHM) per %.2f min exposure", trailPx, trailPx / fwhm, expMin)
                        : String.format(Locale.US, "%.1f px per %.2f min exposure", trailPx, expMin);
                rows.add(new String[]{"Trail / exposure", trailDesc});
            }
        }
        if (object.note() != null && !object.note().isBlank()) {
            rows.add(new String[]{"Report note", object.note()});
        }
        var near = nearby.get(object.id());
        List<String> identifyStale = identifyStalenessReasons();
        if (identifyResult != null) {
            String suffix = identifyProvenanceSuffix(identifyResult, identifyRestored, identifyStale);
            if (!identifyResult.covers(object.id())) {
                rows.add(new String[]{"Identify all", "Not covered by the last Identify all" + suffix});
            } else {
                List<eu.startales.spacepixels.mpc.NearbyKnown.Match> foundNear = near == null ? List.of() : near;
                rows.add(new String[]{"Identify all", (foundNear.isEmpty() ? "No known object within 1′"
                        : foundNear.size() + " known object" + (foundNear.size() == 1 ? "" : "s") + " within 1′ (see table below)")
                        + suffix});
            }
        } else if (near != null) {
            rows.add(new String[]{"Identify all", near.isEmpty() ? "No known object within 1′"
                    : near.size() + " known object" + (near.size() == 1 ? "" : "s") + " within 1′ (see table below)"});
        }
        List<String> itfStale = itfStalenessReasons();
        int itfWindowDays = itfResult != null ? itfResult.effectiveNearbyDays() : MpcItfCatalog.DEFAULT_NEARBY_DAYS;
        if (itfResult != null || itfSnapshotTime != null) {
            var fm = itfMatches.get(object.id());
            String tag = itfProvenanceTag(itfResult, itfRestored, itfSnapshotTime, itfStale);
            if (itfResult != null && !itfResult.covers(object.id())) {
                rows.add(new String[]{"MPC ITF", "Not covered by the last Check MPC ITF (" + tag + ")"});
            } else if (fm != null) {
                if (fm.hasSameNight()) {
                    rows.add(new String[]{"MPC ITF (same night)", "Already reported: "
                            + String.join(", ", fm.sameNight().stream().map(m -> m.tracklet().label()).toList())
                            + " (" + tag + ")"});
                } else {
                    rows.add(new String[]{"MPC ITF (same night)", "Not reported in ITF (" + tag + ")"});
                }
                if (fm.hasNearbyNights()) {
                    String actionNote = itfStale.isEmpty()
                            ? " — verify with orbit fit (see table below)"
                            : " — out of date; re-run Check MPC ITF before testing orbit";
                    rows.add(new String[]{"MPC ITF (±" + itfWindowDays + " d)",
                            fm.nearbyNights().size() + " linear candidate" + (fm.nearbyNights().size() == 1 ? "" : "s") + actionNote});
                } else {
                    rows.add(new String[]{"MPC ITF (±" + itfWindowDays + " d)",
                            "No nearby-night candidates" + (itfStale.isEmpty() ? "" : " (out of date)")});
                }
            }
        }
        if (!object.measured()) {
            var stacks = subStacks.get(object.id());
            if (stacks == null) {
                if (subStackWorker != null && object.id().equals(subStackTargetId)) {
                    rows.add(new String[]{"Sub-stacks", "Measuring in " + SUB_STACKS + " independent sub-stacks…"});
                } else if (reduction.reduction() == null) {
                    rows.add(new String[]{"Sub-stacks", "Plate solution needed before measuring sub-stacks."});
                } else {
                    rows.add(new String[]{"Sub-stacks", object.trailed()
                            ? "Not measured (" + SUB_STACKS + " independent sub-stacks; source is trailed in single exposures)."
                            : "Not measured (" + SUB_STACKS + " independent sub-stacks)."});
                }
            } else {
                var sb = new StringBuilder();
                for (int k = 0; k < stacks.size(); k++) {
                    var m = stacks.get(k);
                    if (k > 0) sb.append('\n');
                    sb.append(String.format(Locale.US, "#%d · %d fr · %s UTC · SNR %.1f · %s", k + 1, m.frames(),
                            UTC.format(Instant.ofEpochMilli(m.midpointMillis())), m.snr(), m.clear() ? "clear" : m.problem()));
                }
                rows.add(new String[]{"Sub-stacks", sb.toString()});
            }
        }
        if (reduction.reduction() == null && reduction.problem() != null && !reduction.problem().isBlank()) {
            rows.add(new String[]{"Astrometry", reduction.problem()});
        } else if (reduction.reduction() != null) {
            var release = reduction.reduction().release();
            rows.add(new String[]{"Astrometry", release.isMpcAdesAccepted()
                    ? release.displayName() + " (" + release.adesCode() + ")"
                    : release.displayName() + " (MPC ADES submission requires Gaia DR3)"});
        }
        identificationModel.setRows(rows);

        var matchRows = new ArrayList<String[]>();
        matchTableItfMatches.clear();
        boolean hasIdentifyRows = false;
        boolean hasItfRows = false;
        if (near != null) {
            for (var m : near) {
                String mag = m.magnitude() == null ? "–" : String.format(Locale.US, "V %.1f", m.magnitude());
                String offset = String.format(Locale.US, "%.0f″", m.offsetArcsec());
                String motion = String.format(Locale.US, "%s (Δv %.1f″/h)%s",
                        m.motionAgrees() ? "agreeing" : "differing", m.rateDifferenceArcsecPerHour(),
                        m.nearerFinding() == null ? "" : String.format(Locale.US, "; %s nearer (%.0f″)", m.nearerFinding(), m.nearerOffsetArcsec()));
                matchRows.add(new String[]{"Identify all", m.name(), "Mid-session", mag, offset, motion});
                matchTableItfMatches.add(null);
                hasIdentifyRows = true;
            }
        }
        if (itfResult != null || itfSnapshotTime != null) {
            var fm = itfMatches.get(object.id());
            if (fm != null) {
                for (var m : fm.sameNight()) {
                    matchRows.add(itfMatchRow("ITF same night", m));
                    matchTableItfMatches.add(m);
                    hasItfRows = true;
                }
                for (var m : fm.nearbyNights()) {
                    matchRows.add(itfMatchRow("ITF nearby", m));
                    matchTableItfMatches.add(m);
                    hasItfRows = true;
                }
            }
        }
        boolean anyStale = (hasIdentifyRows && !identifyStale.isEmpty()) || (hasItfRows && !itfStale.isEmpty());
        boolean anySaved = (hasIdentifyRows && identifyRestored) || (hasItfRows && itfRestored);
        if (anyStale) {
            identificationMatchesTitle.setText("Nearby & MPC ITF matches (saved — out of date)");
        } else if (anySaved) {
            identificationMatchesTitle.setText("Nearby & MPC ITF matches (saved result)");
        } else {
            identificationMatchesTitle.setText("Nearby & MPC ITF matches");
        }
        identificationMatchesModel.setRows(matchRows);
        boolean hasMatches = !matchRows.isEmpty();
        identificationMatchesHeader.setVisible(hasMatches);
        identificationMatchesScroll.setVisible(hasMatches);
        updateTestItfOrbitButton();
        adjustWrappedRowHeights(identificationTable);
        if (hasMatches) adjustWrappedRowHeights(identificationMatchesTable);
        updateIdentificationTableSizes();
    }

    /** Returns the currently selected ITF match row, else the first nearby/same-night ITF match with retained observations. */
    private MpcItfCatalog.Match selectedItfMatch() {
        int viewRow = identificationMatchesTable.getSelectedRow();
        if (viewRow >= 0) {
            int modelRow = identificationMatchesTable.convertRowIndexToModel(viewRow);
            if (modelRow >= 0 && modelRow < matchTableItfMatches.size()) {
                var chosen = matchTableItfMatches.get(modelRow);
                if (chosen != null && !chosen.tracklet().observations().isEmpty()) return chosen;
            }
        }
        MpcItfCatalog.Match fallback = null;
        for (var m : matchTableItfMatches) {
            if (m == null || m.tracklet().observations().isEmpty()) continue;
            if (!m.sameNight()) return m;
            if (fallback == null) fallback = m;
        }
        return fallback;
    }

    /** Updates visibility and tooltip of the read-only ITF trial orbit button above the matches table. */
    private void updateTestItfOrbitButton() {
        var match = selectedItfMatch();
        boolean hasItfObs = match != null;
        List<String> itfStale = itfStalenessReasons();
        boolean stale = !itfStale.isEmpty();
        boolean canRun = hasItfObs && !stale && shown != null && !chosenObservations(shown).isEmpty() && itfTrialWorker == null;
        testItfOrbitButton.setVisible(hasItfObs);
        testItfOrbitButton.setEnabled(canRun);
        if (match != null) {
            if (stale) {
                testItfOrbitButton.setToolTipText("Saved MPC ITF result is out of date (" + String.join("; ", itfStale)
                        + "); click Check MPC ITF… to refresh before testing an orbit");
            } else {
                testItfOrbitButton.setToolTipText("Run a read-only trial orbit combining " + (shown == null ? "this object" : shown.id())
                        + " with MPC ITF " + match.tracklet().label() + " (" + match.tracklet().midDateUtc()
                        + "); ITF observations are never exported as your own");
            }
        }
    }

    /** Runs a read-only trial orbit combining the shown object with the selected MPC ITF tracklet on a worker. */
    private void testOrbitWithSelectedItf() {
        var object = shown;
        var match = selectedItfMatch();
        if (object == null || match == null || !itfStalenessReasons().isEmpty()) return;
        var ownChosen = chosenObservations(object);
        if (ownChosen.isEmpty()) return;
        var ownSited = new ArrayList<OrbitDetermination.SitedObservation>();
        ObservingSite thisSite = resolvedSite();
        for (var o : ownChosen) ownSited.add(new OrbitDetermination.SitedObservation(o, thisSite));
        for (var other : nightsOf(object.id())) {
            for (var o : other.chosen()) {
                ownSited.add(new OrbitDetermination.SitedObservation(o, other.night().site()));
            }
        }
        if (itfTrialWorker != null) itfTrialWorker.cancel(true);
        testItfOrbitButton.setEnabled(false);
        testItfOrbitButton.setText("Testing ITF orbit…");
        var camera = recoveryCameraContext(object);
        var ownSingleOrbit = orbits.get(object.id());
        itfTrialWorker = new SwingWorker<RecoveryEphemeris.ItfTrialFit, Void>() {
            @Override protected RecoveryEphemeris.ItfTrialFit doInBackground() {
                return RecoveryEphemeris.fitItfTrial(ownSited, match);
            }

            @Override protected void done() {
                if (itfTrialWorker != this) return;
                itfTrialWorker = null;
                testItfOrbitButton.setText("Test orbit with ITF…");
                updateTestItfOrbitButton();
                if (closed || isCancelled()) return;
                try {
                    showItfTrialOrbitDialog(object, get(), ownSingleOrbit, camera);
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    JOptionPane.showMessageDialog(AsteroidsCometsWindow.this,
                            "Trial orbit with ITF " + match.tracklet().label() + " failed: " + cause.getMessage(),
                            "Test orbit with MPC ITF", JOptionPane.WARNING_MESSAGE);
                }
            }
        };
        itfTrialWorker.execute();
    }

    /** Displays a read-only trial orbit result with optional 3D view and recovery-planner launch. */
    private void showItfTrialOrbitDialog(ReportedObjects.ReportedObject object,
                                         RecoveryEphemeris.ItfTrialFit trial,
                                         FindOrb.Orbit comparisonOrbit,
                                         RecoveryPlanner.CameraContext camera) {
        var orbit = trial.solution().orbit();
        var tr = trial.match().tracklet();
        var summary = new StringBuilder();
        summary.append(object.id()).append(" + MPC ITF ").append(tr.label())
                .append(" (").append(tr.midDateUtc()).append(", ")
                .append(String.format(Locale.US, "%+.1f d", trial.match().deltaDays())).append(")\n");
        summary.append("Verdict: ").append(trial.verdict()).append("\n\n");
        summary.append(String.format(Locale.US,
                "Combined arc: %.2f days  ·  Overall RMS: %.2f″  (your %d obs: %.2f″, ITF %d obs: %.2f″)%n",
                trial.arcDays(), trial.overallRmsArcsec(), trial.ownObservationCount(), trial.ownRmsArcsec(),
                trial.itfObservationCount(), trial.itfRmsArcsec()));
        summary.append(String.format(Locale.US,
                "Class: %s  ·  a = %.3f AU  ·  e = %.3f  ·  i = %.2f°  ·  q = %.3f AU%n",
                OrbitGeometry.orbitClass(orbit), orbit.a(), orbit.e(), orbit.i(), orbit.q()));
        if (orbit.neoProbability() != null || orbit.earthMoid() != null) {
            summary.append(String.format(Locale.US, "P(NEO): %s  ·  Earth MOID: %s%n",
                    orbit.neoProbability() == null ? "—" : String.format(Locale.US, "%.0f%%", orbit.neoProbability()),
                    orbit.earthMoid() == null ? "—" : String.format(Locale.US, "%.3f AU", orbit.earthMoid())));
        }
        summary.append("\nRead-only verification fit: the ITF observations are treated geocentrically and are never\n")
                .append("added to your ADES export or saved as your own astrometry.");

        JTextArea area = new JTextArea(summary.toString(), 10, 74);
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));

        long latest = Math.max(
                chosenObservations(object).stream().mapToLong(MpcObservation::midpointMillis).max().orElse(report.sessionStartMillis()),
                tr.endMillis());
        Object[] options = {"Follow-up planner for the trial orbit…", "View 3D orbit", "Close"};
        int choice = JOptionPane.showOptionDialog(this, new JScrollPane(area),
                "Read-only ITF trial orbit · " + object.id() + " + " + tr.label(),
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (choice == 0) {
            openFollowUpPlanner(object.id() + " (ITF trial " + tr.label() + ")", orbit, trial.solution().recoverySamples(), 2,
                    latest, observedPositions(chosenObservations(object), List.of()), itfMatches.get(object.id()), camera,
                    object.id() + "_itf_trial", object.faintMover(), null, null);
        } else if (choice == 1) {
            var dialog = new OrbitViewerDialog(this, report.folder(),
                    (action, done) -> writeOnWorker(action::write, done),
                    message -> orbitLabel.setHtml(escape(message)));
            dialog.setOrbit(object.id(), object.id() + " + ITF " + tr.label() + " (trial)",
                    orbit, comparisonOrbit, trial.solution().sampleOrbits(), 2,
                    orbitText(orbit, comparisonOrbit, 2, "read-only trial with geocentric ITF " + tr.label()));
            dialog.setVisible(true);
        }
    }

    private static String[] itfMatchRow(String source, MpcItfCatalog.Match m) {
        var t = m.tracklet();
        String dateCol = m.sameNight() ? t.midDateUtc()
                : String.format(Locale.US, "%+.1fd (%s)", m.deltaDays(), t.midDateUtc());
        String obsMag = t.observationCount() + " obs" + (t.magnitude().isEmpty() ? "" : " · " + t.magnitude());
        String offset = m.offsetArcsec() < 120.0
                ? String.format(Locale.US, "%.1f″", m.offsetArcsec())
                : String.format(Locale.US, "%.2f′", m.offsetArcsec() / 60.0);
        var motion = new StringBuilder();
        if (m.speedDiffArcsecPerHour() != null) {
            motion.append(String.format(Locale.US, "Δv %.1f″/h", m.speedDiffArcsecPerHour()));
        }
        if (m.paDiffDegrees() != null) {
            if (!motion.isEmpty()) motion.append(", ");
            motion.append(String.format(Locale.US, "ΔPA %.0f°", m.paDiffDegrees()));
        }
        if (motion.isEmpty()) motion.append("–");
        return new String[]{source, t.label(), dateCol, obsMag, offset, motion.toString()};
    }

    /** Computes exact wrapped row heights for a multi-line table based on its current column widths. */
    private static void adjustWrappedRowHeights(JTable table) {
        int rows = table.getRowCount();
        int cols = table.getColumnCount();
        int baseHeight = Math.max(UiStyle.space(20), table.getFontMetrics(table.getFont()).getHeight() + UiStyle.space(6));
        for (int r = 0; r < rows; r++) {
            int maxH = baseHeight;
            for (int c = 0; c < cols; c++) {
                var renderer = table.getCellRenderer(r, c);
                var comp = table.prepareRenderer(renderer, r, c);
                int colW = Math.max(UiStyle.space(40), table.getColumnModel().getColumn(c).getWidth());
                comp.setSize(new Dimension(colW, Short.MAX_VALUE));
                int prefH = comp.getPreferredSize().height + UiStyle.space(4);
                if (prefH > maxH) maxH = prefH;
            }
            if (table.getRowHeight(r) != maxH) table.setRowHeight(r, maxH);
        }
    }

    /** Sizes the Identification table scroll panes neatly to their content (capped so long match lists scroll). */
    private void updateIdentificationTableSizes() {
        if (identificationScroll != null) {
            int sumH = totalTableHeight(identificationTable, UiStyle.space(90), UiStyle.space(260));
            identificationScroll.setPreferredSize(new Dimension(UiStyle.space(320), sumH));
            identificationScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, sumH));
            identificationScroll.revalidate();
        }
        if (identificationMatchesScroll != null && identificationMatchesScroll.isVisible()) {
            int matchH = totalTableHeight(identificationMatchesTable, UiStyle.space(70), UiStyle.space(180));
            identificationMatchesScroll.setPreferredSize(new Dimension(UiStyle.space(320), matchH));
            identificationMatchesScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, matchH));
            identificationMatchesScroll.revalidate();
        }
        if (sideScroll != null) {
            sideScroll.revalidate();
        }
    }

    private static int totalTableHeight(JTable table, int minHeight, int maxHeight) {
        int headerH = table.getTableHeader() == null ? UiStyle.space(22) : Math.max(UiStyle.space(22), table.getTableHeader().getPreferredSize().height);
        int rowsH = 0;
        for (int r = 0; r < table.getRowCount(); r++) rowsH += table.getRowHeight(r);
        int h = headerH + rowsH + UiStyle.space(8);
        return Math.max(minHeight, Math.min(maxHeight, h));
    }

    /** Rebuilds the external JPL SBDB lookup link(s) for the selected object's identified names. */
    private void updateIdentificationLinks(ReportedObjects.ReportedObject object) {
        identificationLinksPanel.removeAll();
        boolean hasLinks = false;
        if (object != null && !object.names().isEmpty()) {
            for (String name : object.names()) {
                String url = informationUrlFor(report, name);
                if (url == null) continue;
                JButton link = AccessibleControls.link(
                        "JPL details: " + name + " ↗",
                        "Open " + name + " in JPL Small-Body Database (magnitude, orbit and physical data)",
                        () -> browse(url));
                link.setToolTipText(url);
                link.setAlignmentX(LEFT_ALIGNMENT);
                identificationLinksPanel.add(link);
                hasLinks = true;
            }
        }
        identificationLinksPanel.setVisible(hasLinks);
        identificationLinksPanel.revalidate();
        identificationLinksPanel.repaint();
    }

    /** Resolves the external JPL Small-Body Database URL for an identified object name, matching the HTML report. */
    static String informationUrlFor(ReportedObjects.Report report, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        if (report != null && report.knownBodies() != null) {
            ReportedObjects.KnownBody body = report.knownBodies().get(name);
            if (body != null) {
                if (body.informationUrl() != null && !body.informationUrl().isBlank()) {
                    return body.informationUrl();
                }
                return JplSbdbLookup.informationUrl(name, body.comet());
            }
        }
        return JplSbdbLookup.informationUrl(name);
    }

    /** Short predicted V-magnitude suffix from {@code report-data.json}, or empty when unavailable. */
    private String predictedMagnitudeSuffix(ReportedObjects.ReportedObject object) {
        if (object == null || object.names().size() != 1 || report.knownBodies() == null) {
            return "";
        }
        ReportedObjects.KnownBody body = report.knownBodies().get(object.names().getFirst());
        if (body == null || body.minimumMagnitude() == null || !Double.isFinite(body.minimumMagnitude())) {
            return "";
        }
        double min = body.minimumMagnitude();
        Double maxObj = body.maximumMagnitude();
        if (maxObj != null && Double.isFinite(maxObj) && Math.abs(maxObj - min) >= 0.05) {
            return String.format(Locale.US, " (predicted V %.1f–%.1f)", min, maxObj);
        }
        return String.format(Locale.US, " (predicted V %.1f)", min);
    }

    /** Reads each frame of the object once (with progress feedback and session cache), plus faint-mover review assets. */
    private void loadPictures(ReportedObjects.ReportedObject object) {
        int request = generation.incrementAndGet();
        if (worker != null) worker.cancel(true);
        pictures = List.of();
        evenedPictures = null;
        shownReviewAssets = null;

        ObjectPictures cached = pictureCache.get(object.id());
        if (cached != null) {
            applyObjectPictures(cached);
            pictureCards.show(pictureStage, CARD_PICTURE);
            return;
        }

        var positions = object.positions();
        double minX = positions.stream().mapToDouble(ReportedObjects.Position::x).min().orElse(0);
        double maxX = positions.stream().mapToDouble(ReportedObjects.Position::x).max().orElse(0);
        double minY = positions.stream().mapToDouble(ReportedObjects.Position::y).min().orElse(0);
        double maxY = positions.stream().mapToDouble(ReportedObjects.Position::y).max().orElse(0);
        int fx = (int) Math.floor(minX) - CROP / 2, fy = (int) Math.floor(minY) - CROP / 2;
        int fw = (int) Math.ceil(maxX - minX) + CROP, fh = (int) Math.ceil(maxY - minY) + CROP;
        boolean fixed = fw <= MAX_FIXED && fh <= MAX_FIXED;
        String starTip = fixed
                ? "Keep background stars fixed while the object moves across the cutout"
                : "Star-centred view is unavailable for " + object.id() + ": path needs " + fw + " × " + fh
                        + " px (limit " + MAX_FIXED + " × " + MAX_FIXED + " px). Use Object-centred instead.";
        starCentred.setEnabled(fixed);
        starCentred.setToolTipText(starTip);
        if (!fixed) objectCentred.setSelected(true);
        showFaintEvidenceBox.setVisible(false);
        updateResidualRangeVisibility();

        int total = positions.size();
        loadTitleLabel.setText("Reading frames for " + object.id() + "…");
        loadProgressBar.setIndeterminate(total == 0);
        loadProgressBar.setMinimum(0);
        loadProgressBar.setMaximum(Math.max(1, total));
        loadProgressBar.setValue(0);
        loadProgressBar.setString(total == 0 ? "Reading…" : "0 / " + total + " frames");
        loadFileLabel.setText(" ");
        pictureCards.show(pictureStage, CARD_LOADING);
        pictureLabel.setText(total == 0 ? "Reading frames for " + object.id() + "…"
                : "Reading " + total + " frames for " + object.id() + "…");

        ReportedObjects.FaintMoverAssetPaths assetPaths = object.measured() ? null : report.faintMoverAssets().get(object.id());
        File reportFolder = report.folder();
        worker = new SwingWorker<>() {
            @Override
            protected ObjectPictures doInBackground() throws Exception {
                var objectCrops = new ArrayList<short[][]>(total);
                var fixedCrops = new ArrayList<short[][]>(fixed ? total : 0);
                for (int k = 0; k < total; k++) {
                    if (isCancelled()) return null;
                    var p = positions.get(k);
                    int index = p.frameNumber() - 1;
                    if (index < 0 || index >= files.length) {
                        throw new java.io.IOException("frame " + p.frameNumber() + " is not in this session");
                    }
                    String fileName = files[index].getFileName();
                    publish(new LoadProgress(k, total, fileName));
                    short[][] frame;
                    try (Fits fits = new Fits(new File(files[index].getFilePath()))) {
                        Object kernel = FitsInput.getImageHDU(fits).getKernel();
                        if (!(kernel instanceof short[][] pixels)) {
                            throw new java.io.IOException(fileName + " is not a 16-bit monochrome frame");
                        }
                        frame = pixels;
                    }
                    if (sessionFrameHistograms.get(index) == null) {
                        sessionFrameHistograms.compareAndSet(index, null, DisplayStretch.validHistogram(frame));
                    }
                    objectCrops.add(crop(frame, (int) Math.round(p.x()) - CROP / 2, (int) Math.round(p.y()) - CROP / 2, CROP, CROP));
                    if (fixed) fixedCrops.add(crop(frame, fx, fy, fw, fh));
                    publish(new LoadProgress(k + 1, total, fileName));
                }
                if (isCancelled()) return null;
                FaintMoverReviewAssets reviewAssets = object.measured()
                        ? null : FaintMoverReviewAssets.load(reportFolder, object.id(), assetPaths);
                var crops = new ArrayList<short[][][]>(objectCrops.size());
                for (int i = 0; i < objectCrops.size(); i++) {
                    crops.add(new short[][][]{objectCrops.get(i), fixed ? fixedCrops.get(i) : null});
                }
                return new ObjectPictures(List.copyOf(crops), new int[]{fx, fy}, fixed, starTip, reviewAssets);
            }

            @Override
            protected void process(List<LoadProgress> chunks) {
                if (closed || request != generation.get() || isCancelled() || chunks.isEmpty()) return;
                LoadProgress latest = chunks.getLast();
                loadProgressBar.setValue(latest.completed());
                loadProgressBar.setString(latest.completed() + " / " + latest.total() + " frames");
                loadFileLabel.setText(latest.fileName());
            }

            @Override
            protected void done() {
                if (closed || request != generation.get() || isCancelled()) return;
                try {
                    ObjectPictures loaded = get();
                    if (loaded == null) return;
                    pictureCache.put(object.id(), loaded);
                    applyObjectPictures(loaded);
                    pictureCards.show(pictureStage, CARD_PICTURE);
                } catch (Exception e) {
                    pictureCards.show(pictureStage, CARD_PICTURE);
                    picture.repaint();
                    pictureLabel.setText("The frames could not be read: " + message(e));
                }
            }
        };
        worker.execute();
    }

    /** Displays loaded (or cached) cutouts and optional faint-mover review assets for the current object. */
    private void applyObjectPictures(ObjectPictures loaded) {
        pictures = loaded.crops();
        evenedPictures = null;
        evenLutCache.clear();
        shownReviewAssets = loaded.reviewAssets();
        picture.fixedOrigin = loaded.fixedOrigin();
        starCentred.setEnabled(loaded.fixedAvailable());
        starCentred.setToolTipText(loaded.starCentredTooltip());
        if (!loaded.fixedAvailable()) objectCentred.setSelected(true);
        boolean hasEvidence = shownReviewAssets != null && shownReviewAssets.hasAny();
        showFaintEvidenceBox.setVisible(hasEvidence);
        updateResidualRangeVisibility();
        frameSlider.setMaximum(Math.max(0, pictures.size() - 1));
        frameSlider.setValue(0);
        updatePictureLabel();
        picture.repaint();
    }

    /** A copy of a rectangle of a frame; outside the frame is registration fill. */
    static short[][] crop(short[][] frame, int x, int y, int width, int height) {
        return LightCurve.crop(frame, x, y, width, height);
    }

    private StretchAlgorithm selectedStretchAlgorithm() {
        StretchAlgorithm algorithm = (StretchAlgorithm) stretchAlgorithmCombo.getSelectedItem();
        return algorithm == null ? StretchAlgorithm.ASINH : algorithm;
    }

    /** Configures the local stretch sliders for the selected algorithm (or restores its defaults when {@code reset}). */
    private void applyStretchAlgorithm(boolean reset) {
        StretchAlgorithm algorithm = selectedStretchAlgorithm();
        int[] saved = reset ? null : localStretchValues.get(algorithm);
        int primary = saved != null ? saved[0] : algorithm.getPrimaryDefault();
        int secondary = saved != null ? saved[1] : algorithm.getSecondaryDefault();
        adjustingStretch = true;
        try {
            stretchPrimarySlider.setMinimum(algorithm.getPrimaryMinimum());
            stretchPrimarySlider.setMaximum(algorithm.getPrimaryMaximum());
            stretchPrimarySlider.setValue(Math.max(algorithm.getPrimaryMinimum(), Math.min(algorithm.getPrimaryMaximum(), primary)));
            stretchSecondarySlider.setMinimum(algorithm.getSecondaryMinimum());
            stretchSecondarySlider.setMaximum(algorithm.getSecondaryMaximum());
            stretchSecondarySlider.setValue(Math.max(algorithm.getSecondaryMinimum(), Math.min(algorithm.getSecondaryMaximum(), secondary)));
            stretchPrimaryLabel.setText(algorithm.getPrimaryParameterLabel());
            stretchSecondaryLabel.setText(algorithm.getSecondaryParameterLabel());
        } finally {
            adjustingStretch = false;
        }
        localStretchValues.put(algorithm, new int[]{stretchPrimarySlider.getValue(), stretchSecondarySlider.getValue()});
        updateStretchValueLabels();
    }

    private void updateStretchControlStates() {
        boolean enabled = stretchEnabledBox.isSelected();
        stretchAlgorithmCombo.setEnabled(enabled);
        stretchPrimaryLabel.setEnabled(enabled);
        stretchPrimarySlider.setEnabled(enabled);
        stretchPrimaryValueLabel.setEnabled(enabled);
        stretchSecondaryLabel.setEnabled(enabled);
        stretchSecondarySlider.setEnabled(enabled);
        stretchSecondaryValueLabel.setEnabled(enabled);
        stretchResetButton.setEnabled(enabled);
    }

    private void updateStretchValueLabels() {
        StretchAlgorithm algorithm = selectedStretchAlgorithm();
        stretchPrimaryValueLabel.setText(algorithm == StretchAlgorithm.ASINH
                ? stretchPrimarySlider.getValue() + "%" : Integer.toString(stretchPrimarySlider.getValue()));
        stretchSecondaryValueLabel.setText(Integer.toString(stretchSecondarySlider.getValue()));
    }

    private void updateResidualRangeVisibility() {
        boolean visible = showFaintEvidenceBox.isVisible() && showFaintEvidenceBox.isSelected()
                && shownReviewAssets != null && shownReviewAssets.residuals() != null;
        residualRangeLabel.setVisible(visible);
        residualRangeSlider.setVisible(visible);
        residualRangeValueLabel.setVisible(visible);
    }

    /** The cut-out drawn for picture {@code index}: evened out when Even out frames is ticked, otherwise as loaded. */
    private short[][] shownCrop(int index, boolean fixed) {
        if (!evenFramesBox.isSelected()) return pictures.get(index)[fixed ? 1 : 0];
        if (evenedPictures == null || evenedPictures.size() != pictures.size()) evenedPictures = evenedOut(pictures);
        return evenedPictures.get(index)[fixed ? 1 : 0];
    }

    /**
     * Each picture's cut-outs against their own sky, brightened by their frame's cloud loss, on one common sky per view:
     * the median of the frames' own skies, so the linear view still looks like the data.
     */
    private List<short[][][]> evenedOut(List<short[][][]> raw) {
        double[][] skies = new double[2][raw.size()];
        double[] pedestal = new double[2];
        for (int view = 0; view < 2; view++) {
            var known = new ArrayList<Double>();
            for (int i = 0; i < raw.size(); i++) {
                short[][] crop = raw.get(i)[view];
                skies[view][i] = crop == null ? Double.NaN : eu.startales.spacepixels.fits.DisplayImageRenderer.skyLevel(crop);
                if (Double.isFinite(skies[view][i])) known.add(skies[view][i]);
            }
            java.util.Collections.sort(known);
            pedestal[view] = known.isEmpty() ? Double.NaN : known.get(known.size() / 2);
        }
        var out = new ArrayList<short[][][]>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            short[][][] pair = new short[2][][];
            double gain = frameGain(i);
            for (int view = 0; view < 2; view++) {
                short[][] crop = raw.get(i)[view];
                pair[view] = crop == null || !Double.isFinite(skies[view][i]) || !Double.isFinite(pedestal[view]) ? crop
                        : eu.startales.spacepixels.fits.DisplayImageRenderer.evenedOut(crop, skies[view][i], gain, pedestal[view]);
            }
            out.add(pair);
        }
        return out;
    }

    /** The cloud brightening of the frame shown as picture {@code index}; 1 when the report did not measure it. */
    private double frameGain(int index) {
        if (shown == null || shown.positions().isEmpty()) return 1.0;
        if (transparencyGains == null) {
            transparencyGains = eu.startales.spacepixels.report.EvenFrames.gainsOfReport(report.folder(), files.length);
        }
        int frame = shown.positions().get(Math.min(index, shown.positions().size() - 1)).frameNumber() - 1;
        return frame >= 0 && frame < transparencyGains.length ? transparencyGains[frame] : 1.0;
    }

    /** One lookup table for all evened cut-outs of a view, from their combined histogram, so the frames compare. */
    private byte[] evenStretchLut(boolean fixed) {
        if (!stretchEnabledBox.isSelected()) {
            return DisplayStretch.linearLookupTable();
        }
        return evenLutCache.computeIfAbsent(fixed ? 1 : 0, view -> {
            int[] combined = new int[DisplayStretch.VALUES];
            for (int i = 0; i < pictures.size(); i++) {
                short[][] crop = shownCrop(i, fixed);
                if (crop == null) continue;
                int[] histogram = DisplayStretch.validHistogram(crop);
                for (int v = 0; v < combined.length; v++) combined[v] += histogram[v];
            }
            return DisplayStretch.lookupTable(combined, selectedStretchAlgorithm(),
                    stretchPrimarySlider.getValue(), stretchSecondarySlider.getValue());
        });
    }

    /** Computes (or returns cached) per-frame lookup table for the current independent stretch controls. */
    private byte[] currentStretchLut(int fileIndex, short[][] fallbackCrop) {
        if (!stretchEnabledBox.isSelected()) {
            return DisplayStretch.linearLookupTable();
        }
        return frameLutCache.computeIfAbsent(fileIndex, idx -> {
            int[] histogram = idx >= 0 && idx < sessionFrameHistograms.length() ? sessionFrameHistograms.get(idx) : null;
            if (histogram == null) {
                histogram = DisplayStretch.validHistogram(fallbackCrop);
            }
            return DisplayStretch.lookupTable(histogram, selectedStretchAlgorithm(),
                    stretchPrimarySlider.getValue(), stretchSecondarySlider.getValue());
        });
    }

    private void step(int delta) {
        if (pictures.isEmpty()) return;
        int n = pictures.size();
        frameSlider.setValue(((frameSlider.getValue() + delta) % n + n) % n);
    }

    private void updatePictureLabel() {
        if (shown == null || pictures.isEmpty()) return;
        int i = Math.min(frameSlider.getValue(), shown.positions().size() - 1);
        var p = shown.positions().get(i);
        var file = p.frameNumber() - 1 < files.length ? files[p.frameNumber() - 1] : null;
        long time = file == null ? 0 : file.getObservationTimestamp() + Math.max(0, file.getExposureDurationMillis()) / 2;
        String maskNote = "";
        if (showFaintEvidenceBox.isVisible() && showFaintEvidenceBox.isSelected()
                && shownReviewAssets != null && shownReviewAssets.residuals() != null) {
            var resFrame = shownReviewAssets.residuals().frameForNumber(p.frameNumber());
            if (resFrame != null) {
                maskNote = resFrame.unmasked() ? " · centre unmasked" : " · centre masked";
            }
        }
        String positionKind = shown.measured() ? "measured centroid" : shown.trailed() ? "trailed fitted position" : "fitted position";
        double[] trail = trailVectorPixels(shown, p.frameNumber());
        String trailNote = trail != null ? String.format(Locale.US, " · ~%.1f px trail", Math.hypot(trail[0], trail[1])) : "";
        double gain = evenFramesBox.isSelected() ? frameGain(i) : 1.0;
        String cloudNote = gain >= eu.startales.spacepixels.report.EvenFrames.NOTED_GAIN
                ? String.format(Locale.US, " · cloud, brightened ×%.1f", gain) : "";
        pictureLabel.setText(String.format(Locale.US, "%s · frame %d of the session · %s UTC · %d of %d · %s%s%s%s", shown.id(),
                p.frameNumber(), time > 0 ? UTC.format(Instant.ofEpochMilli(time)) : "time unknown", i + 1, pictures.size(),
                positionKind, trailNote, maskNote, cloudNote));
    }

    /** Applies a new selection rule to the shown object's observations. */
    private void select(java.util.function.Function<List<MpcObservation>, Set<Integer>> rule) {
        if (shown == null) return;
        Set<Integer> updated = new TreeSet<>(rule.apply(observations.get(shown.id())));
        selected.put(shown.id(), updated);
        measurementEntry(shown.id()).selectedIndices = new ArrayList<>(updated);
        saveMeasurements();
        forgetOrbit();
        observationsModel.fireTableDataChanged();
        refreshObjects();
        updateFit();
        refreshExport();
    }

    /** The straight-line residual RMS of the selected and of all observations. */
    private void updateFit() {
        if (shown == null) { fitLabel.setText(" "); return; }
        var list = observations.get(shown.id());
        double[][] residuals = MpcExport.linearResiduals(list);
        if (residuals.length == 0) { fitLabel.setText(" "); return; }
        var all = java.util.stream.IntStream.range(0, list.size()).boxed().toList();
        fitLabel.setText(String.format(Locale.US, "Straight-line motion RMS: %.2f″ selected, %.2f″ all",
                MpcExport.rms(residuals, new ArrayList<>(selected.get(shown.id()))), MpcExport.rms(residuals, all)));
    }

    /** Rebuilds the file and its problems from the marked objects and the details as typed. */
    private void refreshExport() {
        AppConfig details = settings.getConfig().copy();
        readDetails(details);
        AdesPsv.Context context = MpcExport.context(details);
        var tracklets = new ArrayList<AdesPsv.Tracklet>();
        var problems = new ArrayList<String>();
        var notes = new ArrayList<String>();
        Map<String, List<Map<String, Object>>> weakByObject = new LinkedHashMap<>();
        Map<MpcObservation, List<MpcObservation>> measuredWith = new HashMap<>();
        Map<MpcObservation, String> sessionOf = new HashMap<>();
        Map<String, File> preparedOf = new HashMap<>();
        Map<File, IdentificationChecks.Checks> checksRead = new HashMap<>();
        for (int i = 0; i < report.objects().size(); i++) {
            var object = report.objects().get(i);
            if (!Boolean.TRUE.equals(exported.get(object.id()))) continue;
            ExportNights nights = exportNights(object);
            notes.addAll(nights.notes());
            problems.addAll(nights.problems());
            weakByObject.put(object.id(), nights.weak());
            measuredWith.putAll(nights.measuredWith());
            nights.reportOf().forEach((o, folder) -> {
                String session = EvidenceAssembly.session(folder);
                sessionOf.put(o, session);
                preparedOf.putIfAbsent(session, folder.getAbsoluteFile().getParentFile());
            });
            if (LinkedExport.goesAsNew(nights.own(), nights.others())) {
                notes.addAll(LinkedExport.checkWarnings(object.id(), nights.own(), checksRead));
                if (!thisNightOnly.contains(object.id())) {
                    for (LinkedExport.Night n : nights.others()) {
                        if (n.sendable()) notes.addAll(LinkedExport.checkWarnings(object.id() + " on " + n.name(), n, checksRead));
                    }
                }
            }
            var inFile = LinkedExport.tracklet(object.id(), nights.own(), nights.own().chosen(), nights.others(),
                    thisNightOnly.contains(object.id()));
            notes.addAll(inFile.notes());
            problems.addAll(inFile.problems());
            if (inFile.tracklet() != null) tracklets.add(inFile.tracklet());
        }
        var lacking = lacking().stream().filter(id -> Boolean.TRUE.equals(exported.get(id))).toList();
        if (!lacking.isEmpty()) {
            problems.add(String.join(", ", lacking) + ": this report has no detection sizes and signal-to-noise, so the uncertainties "
                    + "would count only the plate error. Detect again to export.");
        }
        if (reduction.reduction() == null) problems.add(reduction.problem());
        else if (correctionChangedSinceOpening()) problems.add("The plate correction was fitted again after this window opened: "
                + "close and reopen the window, so the positions are reduced with the new one.");
        String currentCode = context.stationCode() == null ? "" : context.stationCode().trim().toUpperCase(Locale.ROOT);
        if (stationProblem != null && currentCode.equals(checkedStationCode)) {
            problems.add(stationProblem);
        } else if (!currentCode.isBlank() && site != null && !currentCode.equals(checkedStationCode)) {
            notes.add("Observatory code " + currentCode + " has not been checked against the observing site with JPL yet.");
        }
        problems.addAll(AdesPsv.problems(context, tracklets));
        problemsArea.setText(problems.isEmpty() ? "Ready: " + tracklets.size() + " object" + (tracklets.size() == 1 ? "" : "s")
                + " with " + tracklets.stream().mapToInt(t -> t.observations().size()).sum() + " observations."
                + (notes.isEmpty() ? "" : "\n" + String.join("\n", notes))
                : String.join("\n", problems));
        problemsArea.setCaretPosition(0);
        boolean ready = problems.isEmpty();
        shownWeakSubStacks = weakByObject;
        if (ready) {
            shownContext = context;
            shownTracklets = List.copyOf(tracklets);
            updateMagnitudes(shownTracklets, sessionOf, measuredWith, preparedOf);
            psvArea.setText(shownFile());
        } else {
            stopMagnitudes();
            psvArea.setText("");
        }
        psvArea.setCaretPosition(0);
        copyButton.setEnabled(ready);
        saveButton.setEnabled(ready);
        schemaButton.setEnabled(ready);
        mpcTestButton.setEnabled(ready);
        exportProblems = List.copyOf(problems);
        updatePackButton();
    }

    /**
     * An object's nights as the file takes them: each night's chosen observations without its weak sub-stacks (left out
     * with a note, as {@code export} does), the notes and problems that gives, the sub-stacks left out (time and
     * signal-to-noise), each night's reportable positions measured together for the magnitudes, and the report folder of
     * every observation.
     */
    private record ExportNights(LinkedExport.Night own, List<LinkedExport.Night> others, List<String> notes, List<String> problems,
                                List<Map<String, Object>> weak, Map<MpcObservation, List<MpcObservation>> measuredWith,
                                Map<MpcObservation, File> reportOf) { }

    /** The object's nights as the file takes them ({@link ExportNights}). */
    private ExportNights exportNights(ReportedObjects.ReportedObject object) {
        List<String> notes = new ArrayList<>(), problems = new ArrayList<>();
        List<Map<String, Object>> weak = new ArrayList<>();
        Map<MpcObservation, List<MpcObservation>> measuredWith = new HashMap<>();
        Map<MpcObservation, File> reportOf = new HashMap<>();
        List<MpcObservation> all = observations.getOrDefault(object.id(), List.of());
        var stacks = subStacks.get(object.id());
        List<SavedMeasurements.SavedSubStack> saved = object.measured() || stacks == null ? List.of()
                : SavedMeasurements.pairSubStacks(stacks, all);
        var own = thisNight(object, clearOf(object.id(), chosenObservations(object), saved, notes, problems, weak));
        together(all, saved, report.folder(), measuredWith, reportOf);
        List<LinkedExport.Night> others = new ArrayList<>();
        for (LinkedExport.Night n : nightsOf(object.id())) {
            var entry = n.night().savedMeasurements() == null ? null : n.night().savedMeasurements().get(n.object().id());
            List<SavedMeasurements.SavedSubStack> nightSaved = n.object().measured() || entry == null || entry.subStacks == null
                    ? List.of() : entry.subStacks;
            List<MpcObservation> kept = clearOf(object.id() + " on " + n.name(), n.chosen(), nightSaved, notes, problems, weak);
            others.add(kept == n.chosen() ? n : new LinkedExport.Night(n.night(), n.object(), n.observations(), kept, n.record()));
            together(n.observations(), nightSaved, n.night().report().folder(), measuredWith, reportOf);
        }
        return new ExportNights(own, others, notes, problems, weak, measuredWith, reportOf);
    }

    /** A night's chosen observations without its weak sub-stacks ({@link LinkedExport#clearOnly}), noting each left out. */
    private static List<MpcObservation> clearOf(String label, List<MpcObservation> chosen, List<SavedMeasurements.SavedSubStack> saved,
                                                List<String> notes, List<String> problems, List<Map<String, Object>> weak) {
        LinkedExport.Clear clear = LinkedExport.clearOnly(chosen, saved);
        for (LinkedExport.WeakSubStack w : clear.leftOut()) {
            notes.add(LinkedExport.leftOutNote(label, w));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", Instant.ofEpochMilli(w.midpointMillis()).toString());
            if (w.snr() != null) m.put("snr", w.snr());
            weak.add(m);
        }
        if (!clear.anyWeak()) return chosen;
        if (clear.kept().isEmpty() && !chosen.isEmpty()) problems.add(LinkedExport.noneClearProblem(label));
        return clear.kept();
    }

    /** Records a night's reportable positions as measured together, and its report folder, for each of its observations. */
    private static void together(List<MpcObservation> nightObservations, List<SavedMeasurements.SavedSubStack> saved, File reportFolder,
                                 Map<MpcObservation, List<MpcObservation>> measuredWith, Map<MpcObservation, File> reportOf) {
        List<MpcObservation> reportable = LinkedExport.reportable(nightObservations, saved);
        for (MpcObservation o : nightObservations) {
            measuredWith.put(o, reportable);
            reportOf.put(o, reportFolder);
        }
    }

    /** The shown file's text, with its magnitudes once they are measured. */
    private String shownFile() {
        if (shownContext == null) return "";
        return AdesPsv.write(List.of(new AdesPsv.Block(shownContext, shownTracklets)), magnitudes == null ? Map.of() : magnitudes.photometry());
    }

    /**
     * Measures the magnitudes of the file's observations on a worker ({@link ExportMagnitudes}), unless they are measured,
     * or being measured, for the same objects and observations; the indicator moves meanwhile, and the file is written
     * again with them when they are ready. Each night's measurement and each session's frames are kept while the window
     * is open, so ticking positions does not read the frames again.
     */
    private void updateMagnitudes(List<AdesPsv.Tracklet> tracklets, Map<MpcObservation, String> sessionOf,
                                  Map<MpcObservation, List<MpcObservation>> measuredWith, Map<String, File> preparedOf) {
        List<Object> key = new ArrayList<>();
        for (AdesPsv.Tracklet t : tracklets) key.add(java.util.Arrays.asList(t.permID(), t.provID(), t.trkSub(), t.observations()));
        if (key.equals(magnitudeKey)) return;
        stopMagnitudes();
        magnitudeKey = key;
        if (tracklets.isEmpty()) return;
        int positions = tracklets.stream().mapToInt(t -> t.observations().size()).sum();
        AppConfig config = settings.getConfig().copy();
        magnitudeBar.setVisible(true);
        magnitudeLabel.setText("Measuring magnitudes…");
        magnitudeWorker = new SwingWorker<>() {
            @Override protected ExportMagnitudes.Result doInBackground() {
                java.util.function.BooleanSupplier stop = () -> closed || isCancelled();
                PrintStream quiet = new PrintStream(java.io.OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
                return ExportMagnitudes.measure(tracklets, sessionOf, measuredWith, session -> {
                    File prepared = preparedOf.get(session);
                    if (prepared == null) return ExportMagnitudes.Frames.none("The session's frames were not found.");
                    var frames = magnitudeFrames.get(prepared);
                    if (frames == null) {
                        frames = ExportMagnitudes.frames(prepared, config);
                        if (!stop.getAsBoolean()) magnitudeFrames.put(prepared, frames);
                    }
                    return frames;
                }, magnitudeCache, quiet, stop);
            }

            @Override protected void done() {
                if (magnitudeWorker != this) return;
                magnitudeWorker = null;
                magnitudeBar.setVisible(false);
                if (closed || isCancelled() || !key.equals(magnitudeKey)) return;
                try {
                    magnitudes = get();
                    magnitudeLabel.setText(ExportMagnitudes.summary(magnitudes, positions));
                    psvArea.setText(shownFile());
                    psvArea.setCaretPosition(0);
                } catch (Exception e) {
                    magnitudeLabel.setText("The magnitudes could not be measured: " + message(e));
                }
            }
        };
        magnitudeWorker.execute();
    }

    /** Stops measuring the magnitudes and forgets them: the file they were for is gone or has changed. */
    private void stopMagnitudes() {
        if (magnitudeWorker != null) magnitudeWorker.cancel(true);
        magnitudeWorker = null;
        magnitudeKey = null;
        magnitudes = null;
        magnitudeBar.setVisible(false);
        magnitudeLabel.setText(" ");
    }

    /**
     * Whether an action on the file may go ahead: at once when its magnitudes are not being measured; otherwise when
     * the user chooses to go on without them rather than wait.
     */
    private boolean magnitudesSettled(String action) {
        if (magnitudeWorker == null) return true;
        Object[] options = {"Wait", "Go on without magnitudes"};
        int choice = JOptionPane.showOptionDialog(this, "The magnitudes are still being measured, so the file has none yet.\n"
                        + "Wait for them (the file is updated when they are ready), or go on with positions only?", action,
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        return choice == 1;
    }

    /** Checks the shown file against the ADES schema on a worker, fetching the schema on first use. */
    private void checkSchema() {
        String psv = psvArea.getText();
        if (psv.isBlank()) return;
        schemaButton.setEnabled(false);
        problemsArea.setText("Checking the file against the ADES submission schema…");
        new SwingWorker<java.util.List<String>, Void>() {
            @Override protected java.util.List<String> doInBackground() throws Exception {
                var folder = eu.startales.spacepixels.mpc.AdesValidation.schemaFolder(java.nio.file.Path.of(System.getProperty("user.home")));
                return eu.startales.spacepixels.mpc.AdesValidation.validate(psv, folder);
            }

            @Override protected void done() {
                if (closed) return;
                schemaButton.setEnabled(!psvArea.getText().isBlank());
                try {
                    var problems = get();
                    problemsArea.setText(problems.isEmpty()
                            ? "The file passes the ADES submission schema. The MPC's test service checks more; Test with the MPC tries it there."
                            : "The ADES submission schema rejects the file:\n" + String.join("\n", problems));
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    problemsArea.setText("The schema check could not run: " + cause.getMessage());
                }
            }
        }.execute();
    }

    /** After the user agrees, sends the shown file and the e-mail address to the MPC's test service and shows its answer. */
    private void testWithMpc() {
        if (!magnitudesSettled("Test with the MPC")) return;
        String psv = psvArea.getText();
        String address = email.getText().trim();
        if (psv.isBlank()) return;
        if (!address.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            problemsArea.setText("Enter the e-mail address for the MPC's replies first.");
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this, UiStyle.htmlWrappedTo(420,
                        "This sends the file shown, with the names in it, and your e-mail address " + escapeHtml(address)
                                + " to the Minor Planet Center's test service (" + eu.startales.spacepixels.mpc.MpcTestSubmission.TEST_URL
                                + "). The MPC checks it as it would a submission but does not process it: nothing is reported."),
                "Test with the MPC", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return;
        mpcTestButton.setEnabled(false);
        problemsArea.setText("Sending the file to the MPC's test service…");
        new SwingWorker<eu.startales.spacepixels.mpc.MpcTestSubmission.Reply, Void>() {
            @Override protected eu.startales.spacepixels.mpc.MpcTestSubmission.Reply doInBackground() throws Exception {
                return eu.startales.spacepixels.mpc.MpcTestSubmission.send(psv, "SpacePixels test", address, null);
            }

            @Override protected void done() {
                if (closed) return;
                mpcTestButton.setEnabled(!psvArea.getText().isBlank());
                try {
                    var reply = get();
                    String id = reply.submissionId();
                    String head = !reply.received() ? "The MPC's test service refused the request (HTTP " + reply.status() + "):\n"
                            : id != null ? "Received by the MPC's test service: submission ID " + id + ". This answer is the "
                            + "confirmation: the MPC documents no e-mail for test batches, which it checks but never processes "
                            + "(a real submission is acknowledged by e-mail). Its answer:\n"
                            : "The MPC's test service answered (HTTP " + reply.status() + ") without a submission ID, so the "
                            + "batch may not have been received:\n";
                    problemsArea.setText(head + plainText(reply.text()));
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    problemsArea.setText("The MPC's test service could not be reached: " + cause.getMessage());
                }
            }
        }.execute();
    }

    /** An HTML answer as plain text, at most a few hundred characters. */
    private static String plainText(String text) {
        String plain = text.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replaceAll("\\s+", " ").strip();
        return plain.length() > 800 ? plain.substring(0, 800) + "…" : plain;
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Copies the details as typed into a settings copy. */
    private void readDetails(AppConfig config) {
        config.mpcSubmitter = submitter.getText().trim();
        config.mpcObservers = observers.getText().trim();
        config.mpcMeasurers = measurers.getText().trim();
        config.mpcTelescopeDesign = design.getText().trim();
        config.mpcAperture = aperture.getText().trim();
        config.mpcDetector = detector.getText().trim();
        config.mpcMode = "CMOS".equals(mode.getSelectedItem()) ? "CMO" : "CCD";
        config.mpcComment = comment.getText().trim();
        config.mpcEmail = email.getText().trim();
    }

    /** Keeps the details in the application settings, written on the settings queue. */
    private void saveDetails() {
        readDetails(settings.getConfig());
        AppConfig snapshot = settings.getConfig().copy();
        storage.submit("Application defaults", () -> {
            settings.save(snapshot);
            return null;
        }).whenComplete((ignored, failure) -> EventQueue.invokeLater(() -> {
            if (!closed) problemsArea.setText(failure == null ? "Details saved." : "The details were not saved: " + failure.getMessage());
            if (!closed && failure == null) refreshExport();
        }));
    }

    /** Asks JPL Horizons where the code's station is, on a worker, and compares it with the observing site. */
    private void checkStation(String code) {
        if (stationWorker != null) stationWorker.cancel(true);
        String normalizedCode = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        stationLabel.setText("Asking JPL…");
        stationWorker = new SwingWorker<SolarSystemClient.Station, Void>() {
            @Override protected SolarSystemClient.Station doInBackground() throws Exception {
                return new SolarSystemClient().station(normalizedCode);
            }

            @Override protected void done() {
                if (stationWorker == this) stationWorker = null;
                if (closed || isCancelled()) return;
                try {
                    var station = get();
                    checkedStationCode = normalizedCode;
                    stationProblem = AdesPsv.stationProblem(station, site);
                    stationText = station.code() + " · " + station.name();
                    stationLabel.setHtml(escape(stationText) + (stationProblem == null
                            ? site == null ? " · no observing site to compare" : " · agrees with the observing site" : " · does not agree"));
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    // Keep an earlier disagreement for the same code until a later check actually agrees.
                    if (!normalizedCode.equals(checkedStationCode)) {
                        checkedStationCode = null;
                        stationProblem = null;
                    }
                    String detail = cause.getMessage();
                    if (stationProblem != null && normalizedCode.equals(checkedStationCode)) {
                        detail += " · earlier disagreement for " + normalizedCode + " still applies";
                    }
                    stationLabel.setHtml(escape(detail));
                }
                refreshExport();
            }
        };
        stationWorker.execute();
    }

    /**
     * Copies the MPChecker values of the shown object's middle selected observation (else its middle observation)
     * and opens MPChecker in the browser, where the user pastes them; nothing is sent from here. When no observatory
     * code is configured, asks whether to use {@code 500} (geocentric) or enter a valid MPC code explicitly.
     */
    private void openMpchecker() {
        if (shown == null) return;
        var list = observations.get(shown.id());
        if (list.isEmpty()) {
            problemsArea.setText("MPChecker needs a measured position: " + shown.id() + " has none.");
            return;
        }
        String stationCode = settings.getConfig().observatoryCode;
        if (!MpcExport.isValidStationCode(stationCode)) {
            stationCode = askMpcheckerStationCode();
            if (stationCode == null) return;
        }
        var chosen = new ArrayList<>(selected.get(shown.id()));
        int index = chosen.isEmpty() ? list.size() / 2 : chosen.get(chosen.size() / 2);
        String values = MpcExport.mpcheckerValues(list.get(index), stationCode);
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(values), null);
        problemsArea.setText("Copied for MPChecker (" + shown.id() + ", frame " + list.get(index).frameNumber() + "):\n" + values);
        browse(MPCHECKER);
    }

    /**
     * Prompts for an observatory code when none is set in Astrometry Config: either explicit {@code 500} (geocentric)
     * or a user-entered 3- or 4-character MPC code. Returns null if cancelled.
     */
    private String askMpcheckerStationCode() {
        String message = "<html><body style='width:420px'>"
                + "No IAU observatory code is set in Astrometry Config. MPChecker requires a 3- or 4-character MPC "
                + "observatory code (it does not accept latitude/longitude directly).<br><br>"
                + "<b>Code 500 (Geocentric)</b> calculates positions from the Earth's centre: usually accurate within "
                + "MPChecker's search radius for main-belt asteroids, but parallax can shift close Near-Earth Objects "
                + "by arcminutes.<br><br>"
                + "<i>Tip: Compare again / Identify all in SpacePixels already uses your exact site coordinates via JPL Horizons.</i>"
                + "</body></html>";
        Object[] options = {"Use 500 (Geocentric)", "Enter code…", "Cancel"};
        int choice = JOptionPane.showOptionDialog(this, message, "Observatory code for MPChecker",
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice == 0) return "500";
        if (choice != 1) return null;
        String entered = "";
        while (true) {
            Object reply = JOptionPane.showInputDialog(this,
                    "Enter a 3- or 4-character MPC observatory code (yours or a nearby station):",
                    "Enter MPC observatory code", JOptionPane.PLAIN_MESSAGE, null, null, entered);
            if (reply == null) return null;
            entered = reply.toString().trim().toUpperCase(Locale.ROOT);
            if (MpcExport.isValidStationCode(entered)) return entered;
            JOptionPane.showMessageDialog(this,
                    "An MPC observatory code must be 3 or 4 letters/digits (for example W84 or 500).",
                    "Invalid observatory code", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** Whether the Orbit solver selector is set to SpacePixels' built-in solver (rather than external Find_Orb). */
    private boolean useBuiltInOrbitSolver() {
        return orbitSolverCombo.getSelectedIndex() == 0;
    }

    /**
     * Resolves the current session's observing site: FITS header coordinates first, else the live configured site in
     * Astrometry Config, else null (geocentric). Used by the built-in solver so an IAU observatory code is not needed.
     */
    private ObservingSite resolvedSite() {
        if (site != null && ObservingSite.FROM_HEADER.equals(site.source())) return site;
        AppConfig config = settings.getConfig();
        ObservingSite live = ObservingSite.resolve(files, config.siteLat, config.siteLong, config.siteAltitude);
        return live != null ? live : site;
    }

    /** Human-readable provenance label for an observing site (never exposing raw coordinates). */
    private static String siteSourceLabel(ObservingSite resolved) {
        if (resolved == null) return "geocentric (no site coordinates set)";
        return ObservingSite.FROM_HEADER.equals(resolved.source()) ? "FITS header" : "Astrometry Config";
    }

    /** Summarises the site-coordinate sources across one or more linked nights for the built-in orbit summary. */
    private static String combinedSiteSourceLabel(ObservingSite primarySite, List<LinkedExport.Night> others) {
        boolean anyHeader = primarySite != null && ObservingSite.FROM_HEADER.equals(primarySite.source());
        boolean anyConfig = primarySite != null && !ObservingSite.FROM_HEADER.equals(primarySite.source());
        boolean anyGeocentric = primarySite == null;
        boolean multiLocation = false;
        for (var other : others) {
            if (other.observations().isEmpty()) continue;
            ObservingSite s = other.night().site() != null ? other.night().site() : primarySite;
            if (s == null) anyGeocentric = true;
            else if (ObservingSite.FROM_HEADER.equals(s.source())) anyHeader = true;
            else anyConfig = true;
            if (!NightLinks.sameSite(primarySite, s)) multiLocation = true;
        }
        String src = anyHeader && !anyConfig && !anyGeocentric ? "FITS headers"
                : !anyHeader && anyConfig && !anyGeocentric ? "Astrometry Config"
                : !anyHeader && !anyConfig ? "geocentric (no site coordinates)"
                : "FITS headers & Astrometry Config";
        return multiLocation ? src + " (multi-site)" : src;
    }

    /**
     * Fits a preliminary orbit to the shown object's selected observations (plus linked nights) using either
     * SpacePixels' built-in clean-room solver (which uses each night's FITS-header or configured coordinates with no
     * observatory code required) or external Find_Orb (running locally when configured, else copying observations and
     * opening the online Find_Orb web page).
     */
    private void openFindOrb() {
        if (shown == null) return;
        if (editingLinkedNights.contains(shown.id())) {
            orbitLabel.setText("Wait for the linked-night update to finish.");
            return;
        }
        var chosen = chosenObservations(shown);
        var others = nightsOf(shown.id());
        var object = shown;

        if (useBuiltInOrbitSolver()) {
            ObservingSite thisSite = resolvedSite();
            var allSited = new ArrayList<OrbitDetermination.SitedObservation>();
            for (var o : chosen) allSited.add(new OrbitDetermination.SitedObservation(o, thisSite));
            int nights = 1;
            for (var other : others) {
                var picked = other.chosen();
                if (picked.isEmpty()) continue;
                nights++;
                ObservingSite nightSite = other.night().site() != null ? other.night().site() : thisSite;
                for (var o : picked) allSited.add(new OrbitDetermination.SitedObservation(o, nightSite));
            }
            if (allSited.size() < 3) {
                orbitLabel.setHtml(escape("An orbit needs at least three selected observations of " + shown.id()
                        + (shown.measured() ? "." : " (wait for sub-stack measurement to finish).")));
                return;
            }
            final int totalNights = nights;
            final String siteNote = totalNights > 1 ? combinedSiteSourceLabel(thisSite, others) : siteSourceLabel(thisSite);
            List<OrbitDetermination.SitedObservation> allCopy = List.copyOf(allSited);
            List<MpcObservation> singleCopy = totalNights > 1 && chosen.size() >= 3 ? List.copyOf(chosen) : null;
            if (findOrbWorker != null) findOrbWorker.cancel(true);
            orbitLabel.setText("Fitting " + object.id() + (totalNights > 1 ? " on " + totalNights + " nights" : "") + " with built-in solver…");
            findOrbWorker = new SwingWorker<OrbitDetermination.Solution[], Void>() {
                @Override protected OrbitDetermination.Solution[] doInBackground() {
                    OrbitDetermination.Solution fit = OrbitDetermination.fitSited(allCopy);
                    OrbitDetermination.Solution alone = null;
                    if (singleCopy != null && !isCancelled()) {
                        try {
                            alone = OrbitDetermination.fit(singleCopy, thisSite);
                        } catch (IllegalArgumentException noSingleNightOrbit) {
                            // The comparison is optional: the orbit of all nights stands without it.
                        }
                    }
                    return new OrbitDetermination.Solution[]{fit, alone};
                }

                @Override protected void done() {
                    if (findOrbWorker != this) return;
                    findOrbWorker = null;
                    fittingObjectId = null;
                    if (closed || isCancelled()) return;
                    try {
                        var fits = get();
                        orbits.put(object.id(), fits[0].orbit());
                        orbitSamples.put(object.id(), fits[0].sampleOrbits());
                        orbitRecoverySamples.put(object.id(), fits[0].recoverySamples());
                        orbitSiteSources.put(object.id(), siteNote);
                        orbitNights.put(object.id(), totalNights);
                        orbitVisits.put(object.id(), new FitVisits(chosen, others));
                        if (fits[1] == null) singleNightOrbits.remove(object.id()); else singleNightOrbits.put(object.id(), fits[1].orbit());
                        orbitProblems.remove(object.id());
                        saveOrbit(object.id());
                        updateOpenPlanner(object.id());
                    } catch (Exception e) {
                        Throwable cause = e.getCause() == null ? e : e.getCause();
                        orbits.remove(object.id());
                        orbitSamples.remove(object.id());
                        orbitRecoverySamples.remove(object.id());
                        orbitSiteSources.remove(object.id());
                        singleNightOrbits.remove(object.id());
                        orbitProblems.put(object.id(), cause.getMessage());
                    }
                    if (shown == object) {
                        updateOrbit();
                        if (orbits.containsKey(object.id())) showOrbitWindow();
                    }
                }
            };
            fittingObjectId = object.id();
            findOrbWorker.execute();
            return;
        }

        String siteIssue = others.isEmpty() ? null : siteProblem(shown.id());
        var all = new ArrayList<>(chosen);
        if (siteIssue == null) for (var other : others) all.addAll(other.chosen());
        all.sort(java.util.Comparator.comparingLong(MpcObservation::midpointMillis));
        int nights = siteIssue == null ? 1 + (int) others.stream().filter(o -> !o.observations().isEmpty()).count() : 1;
        if (all.size() < 3) {
            orbitLabel.setHtml(escape("An orbit needs at least three selected observations of " + shown.id()
                    + (shown.measured() ? "." : " (wait for sub-stack measurement to finish).")));
            return;
        }
        if (siteIssue != null) problemsArea.setText(siteIssue + " The orbit uses this night only.");

        AppConfig details = settings.getConfig().copy();
        readDetails(details);
        AdesPsv.Context context = MpcExport.context(details);
        if (context.stationCode().isBlank()) {
            orbitLabel.setHtml(escape("Set the IAU observatory code in Astrometry Config first: Find_Orb needs the station."));
            return;
        }
        int sequence = report.objects().indexOf(shown);
        String text = AdesPsv.writeObservations(context, List.of(MpcExport.tracklet(shown, all, report.sessionStartMillis(), sequence)));
        // With other nights, this night alone is fitted too, to show what they add.
        String single = nights > 1 && chosen.size() >= 3
                ? AdesPsv.writeObservations(context, List.of(MpcExport.tracklet(shown, chosen, report.sessionStartMillis(), sequence))) : null;
        File program = details.findOrbExecutable == null || details.findOrbExecutable.isBlank() ? null : new File(details.findOrbExecutable);
        if (program == null || !program.isFile()) {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            String browserError = browseWithProblem(FIND_ORB);
            String note = "Copied " + all.size() + " observation" + (all.size() == 1 ? "" : "s") + " of " + shown.id()
                    + (nights > 1 ? " from " + nights + " nights" : "") + " to the clipboard";
            if (siteIssue != null) note = siteIssue + " (using this night only). " + note;
            orbitLabel.setHtml(escape(browserError == null
                    ? note + " and opened the online Find_Orb web page: paste them into its box and click Compute."
                    : note + ", but the browser could not be opened (" + browserError + "). Open " + FIND_ORB + " and paste them."));
            return;
        }
        var times = all.stream().map(o -> Instant.ofEpochMilli(o.midpointMillis()).toString()).toList();
        var singleTimes = chosen.stream().map(o -> Instant.ofEpochMilli(o.midpointMillis()).toString()).toList();
        if (findOrbWorker != null) findOrbWorker.cancel(true);
        orbitLabel.setText("Fitting " + object.id() + (nights > 1 ? " on " + nights + " nights" : "") + " with Find_Orb…");
        findOrbWorker = new SwingWorker<FindOrb.Orbit[], Void>() {
            @Override protected FindOrb.Orbit[] doInBackground() throws Exception {
                FindOrb.Orbit fit = FindOrb.fit(program, text, times);
                FindOrb.Orbit alone = null;
                if (single != null && !isCancelled()) {
                    try {
                        alone = FindOrb.fit(program, single, singleTimes);
                    } catch (java.io.IOException noSingleNightOrbit) {
                        // The comparison is optional: the orbit of all nights stands without it.
                    }
                }
                return new FindOrb.Orbit[]{fit, alone};
            }

            @Override protected void done() {
                if (findOrbWorker != this) return;
                findOrbWorker = null;
                fittingObjectId = null;
                if (closed || isCancelled()) return;
                try {
                    var fits = get();
                    orbits.put(object.id(), fits[0]);
                    orbitSamples.remove(object.id());
                    orbitRecoverySamples.remove(object.id());
                    orbitSiteSources.put(object.id(), "station " + context.stationCode().trim());
                    orbitNights.put(object.id(), nights);
                    orbitVisits.put(object.id(), new FitVisits(chosen, siteIssue == null ? others : List.of()));
                    if (fits[1] == null) singleNightOrbits.remove(object.id()); else singleNightOrbits.put(object.id(), fits[1]);
                    orbitProblems.remove(object.id());
                    saveOrbit(object.id());
                    updateOpenPlanner(object.id());
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    orbits.remove(object.id());
                    orbitSamples.remove(object.id());
                    orbitRecoverySamples.remove(object.id());
                    orbitSiteSources.remove(object.id());
                    singleNightOrbits.remove(object.id());
                    orbitProblems.put(object.id(), cause.getMessage());
                }
                if (shown == object) {
                    updateOrbit();
                    if (orbits.containsKey(object.id())) showOrbitWindow();
                }
            }
        };
        fittingObjectId = object.id();
        findOrbWorker.execute();
    }

    /** A fit belongs to the observations it was made from: a changed selection drops it. */
    private void forgetOrbit() {
        if (shown == null) return;
        forgetOrbit(shown.id());
        updateOrbit();
    }

    /** Discards the cached and pending fit when this object's selected astrometry changes. */
    private void forgetOrbit(String id) {
        if (id.equals(fittingObjectId) && findOrbWorker != null) {
            findOrbWorker.cancel(true);
            fittingObjectId = null;
            findOrbWorker = null;
        }
        orbits.remove(id);
        orbitSamples.remove(id);
        orbitRecoverySamples.remove(id);
        orbitSiteSources.remove(id);
        singleNightOrbits.remove(id);
        orbitNights.remove(id);
        orbitVisits.remove(id);
        orbitProblems.remove(id);
        orbitSaveProblems.remove(id);
    }

    /** The observations of each night a fit uses, with the site each was reduced for, as {@link SavedOrbits#inputs} reads them. */
    private String fitInputs(List<MpcObservation> own, List<LinkedExport.Night> linked) {
        ObservingSite thisSite = resolvedSite();
        var nights = new ArrayList<SavedOrbits.NightInput>();
        nights.add(new SavedOrbits.NightInput(thisSite, own));
        for (var night : linked) {
            if (night.chosen().isEmpty()) continue;
            nights.add(new SavedOrbits.NightInput(night.night().site() != null ? night.night().site() : thisSite, night.chosen()));
        }
        return SavedOrbits.inputs(nights);
    }

    /** Saves the object's completed fit beside the report, so the window shows it again when reopened. */
    private void saveOrbit(String id) {
        var orbit = orbits.get(id);
        var visits = orbitVisits.get(id);
        if (orbit == null || visits == null) return;
        var entry = new SavedOrbits.Entry(id, fitInputs(visits.own(), visits.linked()), Instant.now().toString(), orbit,
                orbitSamples.getOrDefault(id, List.of()), orbitRecoverySamples.getOrDefault(id, List.of()),
                singleNightOrbits.get(id), orbitSiteSources.get(id), orbitNights.getOrDefault(id, 1));
        savedOrbits.put(id, entry);
        staleSavedOrbits.remove(id);
        var snapshot = new java.util.LinkedHashMap<>(savedOrbits);
        long sequence = orbitSaveSequence.incrementAndGet();
        File folder = report.folder();
        writeOnWorker(() -> {
            synchronized (orbitSaveLock) {
                if (sequence < orbitSaveWritten) return null;
                SavedOrbits.save(folder, snapshot);
                orbitSaveWritten = sequence;
            }
            return null;
        }, problem -> {
            if (problem == null) orbitSaveProblems.remove(id); else orbitSaveProblems.put(id, problem);
            if (shown != null && shown.id().equals(id)) updateOrbit();
        });
    }

    /**
     * The linked nights a fit of this saved orbit's kind would use now: Find_Orb leaves them out when they were
     * observed from another site, as {@link #openFindOrb} does.
     */
    private List<LinkedExport.Night> fittedNights(String id, FindOrb.Orbit orbit) {
        boolean builtIn = OrbitDetermination.SOLVER_TAG.equals(orbit.version());
        return builtIn || siteProblem(id) == null ? nightsOf(id) : List.of();
    }

    /**
     * Shows the object's saved orbit again when a new fit would use the same observations, linked nights and sites;
     * otherwise marks it stale. Waits while the linked nights are read or changed.
     */
    private void restoreSavedOrbit(ReportedObjects.ReportedObject object) {
        String id = object.id();
        var saved = savedOrbits.get(id);
        if (saved == null || orbits.containsKey(id) || id.equals(fittingObjectId) || nightsWorker != null
                || editingLinkedNights.contains(id) || !observations.containsKey(id)) {
            return;
        }
        var own = chosenObservations(object);
        var linked = fittedNights(id, saved.orbit());
        if (!saved.inputs().equals(fitInputs(own, linked))) {
            staleSavedOrbits.add(id);
            return;
        }
        staleSavedOrbits.remove(id);
        orbits.put(id, saved.orbit());
        orbitSamples.put(id, saved.samples());
        orbitRecoverySamples.put(id, saved.recoverySamples());
        if (saved.siteSource() == null) orbitSiteSources.remove(id); else orbitSiteSources.put(id, saved.siteSource());
        orbitNights.put(id, saved.nights());
        orbitVisits.put(id, new FitVisits(own, linked));
        if (saved.thisNightAlone() == null) singleNightOrbits.remove(id); else singleNightOrbits.put(id, saved.thisNightAlone());
        orbitProblems.remove(id);
    }

    /** "2026-12-11 14:02 UTC", when the object's saved orbit was computed; null without one. */
    private String computedText(String id) {
        var saved = savedOrbits.get(id);
        if (saved == null || saved.computedUtc() == null) return null;
        try {
            return FollowUpSkyViews.TIME.format(Instant.parse(saved.computedUtc()));
        } catch (java.time.format.DateTimeParseException unreadable) {
            return null;
        }
    }

    /** Lets the user point to fo64.exe / fo32.exe (Windows) or fo; kept in the settings with the other details. */
    private void chooseFindOrb() {
        String existing = settings.getConfig().findOrbExecutable;
        File startDir = existing == null || existing.isBlank() ? null : new File(existing).getParentFile();
        JFileChooser chooser = WindowSizing.fileChooser(startDir != null && startDir.isDirectory() ? startDir : null);
        chooser.setDialogTitle("Choose Find_Orb executable (fo64.exe / fo32.exe on Windows, fo on Linux/macOS)");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        settings.getConfig().findOrbExecutable = chooser.getSelectedFile().getAbsolutePath();
        orbitSolverCombo.setSelectedIndex(1);
        saveDetails();
        updateOrbit();
    }

    /** Shows the configured local Find_Orb executable path, or "Not set" when unconfigured. */
    private void updateFindOrbPath() {
        String program = settings.getConfig().findOrbExecutable;
        if (program == null || program.isBlank()) {
            findOrbPathLabel.setForeground(UiStyle.helpColor());
            findOrbPathLabel.setToolTipText(null);
            findOrbPathLabel.setHtml("Program: Not set");
            return;
        }
        boolean exists = new File(program).isFile();
        Color warning = UIManager.getColor("Actions.Yellow");
        findOrbPathLabel.setForeground(exists || warning == null ? UiStyle.helpColor() : warning);
        findOrbPathLabel.setToolTipText(program);
        findOrbPathLabel.setHtml("Program: " + escape(program) + (exists ? "" : " (not found)"));
    }

    /** Opens the follow-up plan using this fit, its linked nights and the current ITF search evidence. */
    private void openFollowUpPlanner() {
        if (shown == null || !orbits.containsKey(shown.id())) return;
        var id = shown.id();
        var orbit = orbits.get(id);
        var visitFit = orbitVisits.getOrDefault(id, new FitVisits(chosenObservations(shown), List.of()));
        long latest = visitFit.latest(report.sessionStartMillis());
        var recoveryEnsemble = orbitRecoverySamples.getOrDefault(id, orbitSamples.getOrDefault(id, List.of()));
        openFollowUpPlanner(id, orbit, recoveryEnsemble, orbitNights.getOrDefault(id, 1), latest,
                visitFit.positions(), itfMatches.get(id), recoveryCameraContext(shown), id,
                shown.faintMover(), recoveryKeeper(id), jd -> {
                    showOrbitWindow();
                    if (orbitWindow != null) orbitWindow.showTime(jd);
                });
    }

    /** Refreshes a planner already open on this object's completed fit. */
    private void updateOpenPlanner(String id) {
        var visitFit = orbitVisits.get(id);
        if (visitFit == null) return;
        var outcome = new SessionSearchPanel.LinkOutcome(orbits.get(id),
                orbitRecoverySamples.getOrDefault(id, orbitSamples.getOrDefault(id, List.of())),
                orbitNights.getOrDefault(id, 1), Instant.ofEpochMilli(visitFit.latest(report.sessionStartMillis())),
                visitFit.positions(), null);
        if (followUpPlanner != null && followUpPlanner.plans(id)) followUpPlanner.installUpdatedFit(outcome);
    }

    /** The planner's own site and camera, kept in the application settings for every object; null without settings. */
    private FollowUpPlanner.SetupStore plannerSetup() {
        if (settings == null) return null;
        return new FollowUpPlanner.SetupStore() {
            @Override public String site() { return settings.getConfig().followUpSite; }
            @Override public String camera() { return settings.getConfig().followUpCamera; }
            @Override public void saveSite(String site) { saveSetup(config -> config.followUpSite = site); }
            @Override public void saveCamera(String camera) { saveSetup(config -> config.followUpCamera = camera); }
            @Override public List<PlannerSetup.SavedSite> savedSites() { return PlannerSetup.savedSites(settings.getConfig()); }
        };
    }

    /** This report's night, and the sites and camera fields of the object's linked nights that hold observations. */
    private PlannerSetup.Nights plannerNights(String id) {
        List<PlannerSetup.NightSite> sites = new ArrayList<>();
        List<PlannerSetup.NightCamera> cameras = new ArrayList<>();
        for (var linked : nightsOf(id)) {
            if (linked.observations().isEmpty()) continue;
            var night = linked.night();
            String date = LinkedExport.NIGHT.format(Instant.ofEpochMilli(night.report().sessionStartMillis()));
            sites.add(new PlannerSetup.NightSite(date, false, night.site()));
            var reduced = night.reduction() == null ? null : night.reduction().reduction();
            double[] field = reduced == null ? null : reduced.fieldArcmin();
            if (field != null) cameras.add(new PlannerSetup.NightCamera(date, field[0], field[1]));
        }
        return new PlannerSetup.Nights(LinkedExport.NIGHT.format(Instant.ofEpochMilli(report.sessionStartMillis())), sites, cameras);
    }

    /** Changes the planner's setup in the application settings and writes them on the settings queue. */
    private void saveSetup(java.util.function.Consumer<AppConfig> change) {
        change.accept(settings.getConfig());
        AppConfig snapshot = settings.getConfig().copy();
        storage.submit("Application defaults", () -> {
            settings.save(snapshot);
            return null;
        }).whenComplete((ignored, failure) -> EventQueue.invokeLater(() -> {
            if (!closed && failure != null) problemsArea.setText("The planner's site and camera were not saved: " + failure.getMessage());
        }));
    }

    /** Opens the Follow-up planner for an orbit, replacing one already open. */
    private void openFollowUpPlanner(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> ensemble, int nights, long latest,
                                     List<FollowUpSkyViews.Observed> observed, MpcItfCatalog.FindingMatches itf,
                                     RecoveryPlanner.CameraContext camera, String saveId, boolean faintMover,
                                     SessionSearchPanel.Keeper recovered, java.util.function.DoubleConsumer open3dAtJd) {
        if (followUpPlanner != null) followUpPlanner.dispose();
        var appConfigSnapshot = settings == null ? null : settings.getConfig().copy();
        var inputs = new FollowUpPlanner.Inputs(id, orbit, ensemble, nights, Instant.ofEpochMilli(latest), resolvedSite(), camera,
                observed, itf, itfSnapshotTime, text -> saveRecoveryPlan(saveId, text),
                open3dAtJd == null ? null : time -> open3dAtJd.accept(OrbitGeometry.instantToJd(time)),
                (field, magnitude) -> new eu.startales.spacepixels.skycatalog.SkyCatalogueClient(appConfigSnapshot)
                        .fetchStars(field, magnitude, appConfigSnapshot == null
                                ? eu.startales.spacepixels.skycatalog.GaiaRelease.DEFAULT
                                : appConfigSnapshot.skyCatalogueGaiaRelease()),
                faintMover, recovered, plannerSetup(), settings == null ? null : settings::getConfig, cloudSpread,
                plannerNights(id));
        followUpPlanner = new FollowUpPlanner(this, inputs);
        followUpPlanner.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) {
                if (e.getWindow() == followUpPlanner) followUpPlanner = null;
            }
        });
        followUpPlanner.setVisible(true);
    }

    /** The sky positions of the fit's observations, this night's and the linked nights', for the planner's chart. */
    private static List<FollowUpSkyViews.Observed> observedPositions(List<MpcObservation> tonight, List<List<MpcObservation>> others) {
        List<FollowUpSkyViews.Observed> observed = new ArrayList<>();
        List<List<MpcObservation>> all = new ArrayList<>(others);
        all.add(0, tonight);
        for (var night : all) {
            for (var o : night) observed.add(new FollowUpSkyViews.Observed(Instant.ofEpochMilli(o.midpointMillis()), o.raDegrees(), o.decDegrees()));
        }
        return observed;
    }

    /** Derives the session's camera FOV (arcminutes) and typical seeing FWHM (arcseconds) for recovery planning. */
    private RecoveryPlanner.CameraContext recoveryCameraContext(ReportedObjects.ReportedObject object) {
        WcsCoordinateTransformer wcs = sky();
        if (wcs == null) return null;
        int w = files.length > 0 && files[0] != null ? files[0].getSizeWidth()
                : (!report.frames().isEmpty() ? report.frames().getFirst().width() : 0);
        int h = files.length > 0 && files[0] != null ? files[0].getSizeHeight()
                : (!report.frames().isEmpty() ? report.frames().getFirst().height() : 0);
        if (w <= 0 || h <= 0) return null;
        var center = wcs.pixelToSky(w * 0.5, h * 0.5);
        var right = wcs.pixelToSky(w * 0.5 + 1.0, h * 0.5);
        var down = wcs.pixelToSky(w * 0.5, h * 0.5 + 1.0);
        if (center == null || right == null || down == null) return null;
        double scaleX = SkyMath.separationArcsec(center.getRaDegrees(), center.getDecDegrees(),
                right.getRaDegrees(), right.getDecDegrees());
        double scaleY = SkyMath.separationArcsec(center.getRaDegrees(), center.getDecDegrees(),
                down.getRaDegrees(), down.getDecDegrees());
        if (!(scaleX > 0) || !(scaleY > 0) || !Double.isFinite(scaleX) || !Double.isFinite(scaleY)) return null;
        double fovW = w * scaleX / 60.0;
        double fovH = h * scaleY / 60.0;
        double fwhmPx = report.faintMoverFwhm() != null && Double.isFinite(report.faintMoverFwhm()) && report.faintMoverFwhm() > 0
                ? report.faintMoverFwhm() : medianMeasuredFwhmPixels(object);
        double fwhmArcsec = Double.isFinite(fwhmPx) && fwhmPx > 0 ? fwhmPx * 0.5 * (scaleX + scaleY) : Double.NaN;
        return new RecoveryPlanner.CameraContext(fovW, fovH, fwhmArcsec);
    }

    /** Median measured detection FWHM in pixels for this object (falling back across the report's tracks). */
    private double medianMeasuredFwhmPixels(ReportedObjects.ReportedObject object) {
        double[] own = object == null ? new double[0] : object.positions().stream()
                .map(ReportedObjects.Position::fwhm).filter(v -> v != null && Double.isFinite(v) && v > 0)
                .mapToDouble(Double::doubleValue).sorted().toArray();
        if (own.length > 0) return own[own.length / 2];
        double[] all = report.objects().stream().flatMap(o -> o.positions().stream())
                .map(ReportedObjects.Position::fwhm).filter(v -> v != null && Double.isFinite(v) && v > 0)
                .mapToDouble(Double::doubleValue).sorted().toArray();
        return all.length > 0 ? all[all.length / 2] : Double.NaN;
    }

    /** Saves a complete UTF-8 plan at the observer's chosen destination. */
    private void saveRecoveryPlan(String id, String text) {
        var chooser = WindowSizing.fileChooser(report.folder());
        chooser.setSelectedFile(new File(report.folder(), id.replaceAll("[^A-Za-z0-9_-]", "_") + "_recovery.txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File target = chooser.getSelectedFile();
        if (target.exists() && JOptionPane.showConfirmDialog(this, "Replace " + target.getName() + "?",
                "Save recovery plan", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        writeOnWorker(() -> {
            eu.startales.spacepixels.util.StagedFile.write(target, path -> Files.writeString(path, text, StandardCharsets.UTF_8));
            return null;
        }, problem -> {
            if (problem != null) JOptionPane.showMessageDialog(this, problem, "Saving recovery plan", JOptionPane.ERROR_MESSAGE);
        });
    }

    /** Shows a summary of the shown object's fitted orbit, why it could not be fitted, or how to fit one. */
    private void updateOrbit() {
        updateFindOrbPath();
        if (shown != null) restoreSavedOrbit(shown);
        var orbit = shown == null ? null : orbits.get(shown.id());
        showOrbitButton.setEnabled(orbit != null);
        recoveryButton.setEnabled(orbit != null);
        updateWorkflowHint();
        updateTestItfOrbitButton();
        if (orbitWindow != null) {
            if (orbit == null) {
                orbitWindow.dispose();
                orbitWindow = null;
            } else {
                fillOrbitWindow(orbitWindow, shown.id(), orbit);
            }
        }
        if (shown == null) { orbitLabel.setText(" "); return; }
        if (orbit == null) {
            String problem = orbitProblems.get(shown.id());
            if (problem != null) {
                orbitLabel.setHtml(escape(problem));
                return;
            }
            if (staleSavedOrbits.contains(shown.id())) {
                String computed = computedText(shown.id());
                orbitLabel.setHtml(escape("The orbit computed" + (computed == null ? "" : " on " + computed)
                        + " was fitted to other observations, linked nights or site than " + shown.id()
                        + " has now: Compute orbit fits the current ones."));
                return;
            }
            if (useBuiltInOrbitSolver()) {
                orbitLabel.setHtml(escape("Compute orbit fits the selected observations of " + shown.id()
                        + " with SpacePixels' built-in solver (no observatory code needed; location: "
                        + siteSourceLabel(resolvedSite()) + ")."));
                return;
            }
            String program = settings.getConfig().findOrbExecutable;
            boolean configured = program != null && !program.isBlank() && new File(program).isFile();
            orbitLabel.setHtml(escape(!configured
                    ? "Local Find_Orb is not set: Compute orbit copies at least 3 selected observations to the clipboard "
                    + "and opens the online Find_Orb web page so you can paste them."
                    : "Compute orbit fits the selected observations of " + shown.id() + " with local Find_Orb."));
            return;
        }
        int nights = orbitNights.getOrDefault(shown.id(), 1);
        var alone = singleNightOrbits.get(shown.id());
        String solver = OrbitDetermination.SOLVER_TAG.equals(orbit.version()) ? "built-in" : "Find_Orb";
        orbitLabel.setHtml(String.format(Locale.US, "<b>Preliminary orbit (%s%s)</b> · a %s AU · e %s · i %s° · residual RMS %s%s.%s%s",
                solver, nights > 1 ? ", " + nights + " nights" : "",
                withSigma(orbit.a(), orbit.aSigma(), 3), withSigma(orbit.e(), orbit.eSigma(), 3), withSigma(orbit.i(), orbit.iSigma(), 1),
                orbit.rmsArcsec() == null ? "?" : String.format(Locale.US, "%.2f″", orbit.rmsArcsec()),
                computedNote(shown.id(), orbit),
                alone == null ? "" : "<br>This night alone: " + elements(alone) + ".",
                !orbitSaveProblems.containsKey(shown.id()) ? "" : "<br>" + escape("Not saved beside the report, so it is not shown "
                        + "when the window is reopened: " + orbitSaveProblems.get(shown.id()))));
    }

    /** " · computed 2026-12-11 14:02 UTC" when the shown orbit is the one saved beside the report; empty otherwise. */
    private String computedNote(String id, FindOrb.Orbit orbit) {
        var saved = savedOrbits.get(id);
        String computed = computedText(id);
        return saved == null || saved.orbit() != orbit || computed == null ? "" : " · computed " + computed;
    }

    /** "a 3.09 ± 1.31 AU · e 0.348 ± 0.131 · i 7.3 ± 6.0°". */
    private static String elements(FindOrb.Orbit orbit) {
        return "a " + withSigma(orbit.a(), orbit.aSigma(), 3) + " AU · e " + withSigma(orbit.e(), orbit.eSigma(), 3)
                + " · i " + withSigma(orbit.i(), orbit.iSigma(), 1) + "°";
    }

    /** The time the residuals span, in hours. */
    private static double spanHours(FindOrb.Orbit orbit) {
        return orbit.residuals().size() < 2 ? 0 : (Instant.parse(orbit.residuals().getLast().isoTime()).toEpochMilli()
                - Instant.parse(orbit.residuals().getFirst().isoTime()).toEpochMilli()) / 3_600_000.0;
    }

    /**
     * The full description of a fitted orbit, as HTML; with the orbit of this night alone ({@code alone}, else null)
     * when the fit also used {@code nights - 1} linked nights.
     */
    private String orbitText(FindOrb.Orbit orbit, FindOrb.Orbit alone, int nights, String siteSource) {
        long used = orbit.residuals().stream().filter(FindOrb.Residual::used).count();
        double span = spanHours(orbit);
        String arc = span >= 48 ? String.format(Locale.US, "%.1f days", span / 24) : String.format(Locale.US, "%.1f h", span);
        double periodDays = OrbitGeometry.orbitalPeriodDays(orbit);
        String periodText = !Double.isFinite(periodDays) ? "unbound"
                : periodDays >= 730 ? String.format(Locale.US, "%.2f yr", periodDays / 365.25)
                : String.format(Locale.US, "%.1f d", periodDays);
        String aphelionText = orbit.bound() ? String.format(Locale.US, " · Q %.3f AU", orbit.a() * (1 + orbit.e())) : "";
        String solver = OrbitDetermination.SOLVER_TAG.equals(orbit.version()) ? "built-in" : "Find_Orb";
        String locationLine = siteSource == null || siteSource.isBlank() ? "" : "<br>Location: " + escape(siteSource);
        String comparison = alone == null ? "" : "<br><br><b>This night alone</b> (dashed violet) · " + elements(alone)
                + String.format(Locale.US, "<br>%d observations over %.1f h. The ± values show what one night leaves open; a few nights still leave much of the orbit open.",
                alone.residuals().size(), spanHours(alone));
        return String.format(Locale.US, "<b>Preliminary (%s)</b> · %s · %d of %d observations used%s over %s"
                        + " · epoch %s%s<br>a %s AU · e %s · i %s°<br>q %s AU%s · P %s<br>node %s° · peri %s°"
                        + "<br>Residual RMS %s · P(NEO) %s · Earth MOID %s"
                        + "<br>An orbit from a short arc is uncertain (±1σ shown); a good fit does not prove the object is real.%s",
                solver, OrbitGeometry.orbitClass(orbit), used, orbit.residuals().size(), nights > 1 ? " from " + nights + " nights" : "", arc,
                orbit.epochIso() == null ? "?" : orbit.epochIso().substring(0, 10), locationLine,
                withSigma(orbit.a(), orbit.aSigma(), 3), withSigma(orbit.e(), orbit.eSigma(), 3), withSigma(orbit.i(), orbit.iSigma(), 1),
                withSigma(orbit.q(), orbit.qSigma(), 3), aphelionText, periodText,
                withSigma(orbit.ascendingNode(), orbit.nodeSigma(), 1), withSigma(orbit.argumentOfPerihelion(), orbit.perihelionSigma(), 1),
                orbit.rmsArcsec() == null ? "?" : String.format(Locale.US, "%.2f″", orbit.rmsArcsec()),
                orbit.neoProbability() == null ? "?" : String.format(Locale.US, "%.0f%%", orbit.neoProbability()),
                orbit.earthMoid() == null ? "?" : String.format(Locale.US, "%.3f&nbsp;AU", orbit.earthMoid()), comparison);
    }

    /**
     * Opens, or brings forward, the interactive 3D orbit viewer for the shown object, with its elements, zoom,
     * animation in time, and Save picture. It follows the shown object and closes when its orbit is dropped.
     */
    private void showOrbitWindow() {
        var orbit = shown == null ? null : orbits.get(shown.id());
        if (orbit == null) return;
        if (orbitWindow == null) {
            orbitWindow = new OrbitViewerDialog(this, report.folder(),
                    (action, done) -> writeOnWorker(action::write, done),
                    message -> orbitLabel.setHtml(escape(message)));
            orbitWindow.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override public void windowClosed(java.awt.event.WindowEvent e) {
                    if (e.getWindow() == orbitWindow) orbitWindow = null;
                }
            });
        }
        fillOrbitWindow(orbitWindow, shown.id(), orbit);
        orbitWindow.setVisible(true);
        orbitWindow.toFront();
    }

    /** Updates the open 3D orbit viewer in place with one object's fitted orbit(s) and elements. */
    private void fillOrbitWindow(OrbitViewerDialog window, String id, FindOrb.Orbit orbit) {
        var alone = singleNightOrbits.get(id);
        var samples = orbitSamples.getOrDefault(id, List.of());
        int nights = orbitNights.getOrDefault(id, 1);
        String label = id;
        if (shown != null && id.equals(shown.id()) && !shown.names().isEmpty()) {
            label = id + " (" + shown.names().getFirst() + ")";
        }
        window.setOrbit(id, label, orbit, alone, samples, nights, orbitText(orbit, alone, nights, orbitSiteSources.get(id)));
    }

    /** An action that writes a file and may fail. */
    private interface FileWrite {
        Object write() throws Exception;
    }

    /**
     * Writes a file on a worker, never on the event thread, and then tells {@code done} on the event thread: null when
     * it was written, else why not.
     */
    private void writeOnWorker(FileWrite write, java.util.function.Consumer<String> done) {
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                write.write();
                return null;
            }

            @Override protected void done() {
                if (closed) return;
                try {
                    get();
                    done.accept(null);
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    done.accept(String.valueOf(cause.getMessage()));
                }
            }
        }.execute();
    }

    /** "2.36 ± 1.09", or the value alone when Find_Orb gave no uncertainty. */
    private static String withSigma(double value, Double sigma, int decimals) {
        String format = "%." + decimals + "f";
        return String.format(Locale.US, format, value) + (sigma == null ? "" : " ± " + String.format(Locale.US, format, sigma));
    }

    /** Opens an address in the user's browser, when the desktop allows it. */
    private void browse(String address) {
        String problem = browseWithProblem(address);
        if (problem != null) {
            problemsArea.setText("The browser could not be opened: " + problem + "\n" + address);
        }
    }

    /** Opens an address in the user's browser and returns null on success, else the reason it could not open. */
    private static String browseWithProblem(String address) {
        if (!Desktop.isDesktopSupported()) return "desktop browser launch is unavailable";
        try {
            Desktop desktop = Desktop.getDesktop();
            if (!desktop.isSupported(Desktop.Action.BROWSE)) return "browser action is not supported";
            desktop.browse(java.net.URI.create(address));
            return null;
        } catch (Exception e) {
            return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    /** Writes the file where the user chooses. */
    private void savePsv() {
        if (!magnitudesSettled("Save .psv")) return;
        JFileChooser chooser = WindowSizing.fileChooser(report.folder());
        chooser.setSelectedFile(new File(report.folder(), "mpc_observations.psv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File target = chooser.getSelectedFile();
        String text = psvArea.getText();
        writeOnWorker(() -> Files.writeString(target.toPath(), text, StandardCharsets.UTF_8), problem -> problemsArea.setText(problem == null
                ? "Saved " + target.getName() + "." : "The file was not saved: " + problem));
    }

    /**
     * Repaints the object rows without replacing them: a full table change would clear the selection, and with it the
     * shown object and its observations.
     */
    private void refreshObjects() {
        if (!report.objects().isEmpty()) objectsModel.fireTableRowsUpdated(0, report.objects().size() - 1);
    }

    /** The tracks whose measured positions lack the detection's size or signal-to-noise (reports before 2026.11-03). */
    private List<String> lacking() {
        return report.objects().stream().filter(ReportedObjects.ReportedObject::measured)
                .filter(o -> o.positions().stream().anyMatch(p -> p.fwhm() == null || p.snr() == null))
                .map(ReportedObjects.ReportedObject::id).toList();
    }

    /**
     * Compares every object with the session's current predictions by the report's rules and keeps the new
     * identifications in this window; the report itself is unchanged until the next detection.
     */
    private void compareAgain() {
        var objects = predictions.get();
        if (objects == null || objects.bodies == null) {
            compareLabel.setHtml("No saved predictions: Fetch Asteroids and Comets (2 Astrometry) first.");
            return;
        }
        if (header == null) {
            compareLabel.setHtml("The frames have no plate solution to compare positions with.");
            return;
        }
        String suffix = " (compared again with the predictions fetched " + (objects.fetchedAtUtc == null ? "later" : objects.fetchedAtUtc.substring(0, 10)) + ")";
        PredictionUpdate update = applyPredictions(objects, report.objects(), "Compare again", suffix, false);
        report = report.withObjects(update.replaced());
        if (!update.changes().isEmpty()) saveLater();
        String head = String.format(Locale.US, "Compared with the saved predictions to V %.1f (%d objects): ", objects.magnitudeLimit, objects.bodies.size());
        if (update.changes().isEmpty()) {
            showComparison(head + "no identification changed.", null);
        } else {
            showComparison(head + (update.changes().size() <= 2 ? String.join("; ", update.changes()) + "." : update.changes().size() + " changed.")
                    + " Saved.", head + "\n\n" + String.join("\n", update.changes()));
        }
        refreshObjects();
        show(shown == null ? null : report.objects().stream().filter(o -> o.id().equals(shown.id())).findFirst().orElse(null));
        refreshExport();
    }

    private record PredictionUpdate(List<ReportedObjects.ReportedObject> replaced, List<String> changes) { }

    /**
     * Compares every finding against {@code objects} ({@link KnownObjectIdentification#compare}) and keeps each changed
     * identification for export and as a later identification of {@code rememberSource}.
     */
    private PredictionUpdate applyPredictions(eu.startales.spacepixels.solarsystem.SolarSystemObjects objects,
                                              List<ReportedObjects.ReportedObject> sourceObjects,
                                              String rememberSource, String noteSuffix,
                                              boolean onlyPromoteUnidentified) {
        var comparison = KnownObjectIdentification.compare(report, sourceObjects, objects, sky(), noteSuffix, onlyPromoteUnidentified);
        var changes = new ArrayList<String>();
        for (var changed : comparison.changed()) {
            var updated = changed.after();
            exported.put(updated.id(), MpcExport.includedByDefault(updated));
            remember(updated, rememberSource);
            changes.add(updated.id() + " " + statusText(changed.before().status()) + " → " + statusText(updated.status())
                    + (updated.names().isEmpty() ? "" : " " + String.join(" or ", updated.names())));
        }
        return new PredictionUpdate(comparison.objects(), changes);
    }

    /**
     * Identify all: the predictions of every known object near the findings, without a magnitude limit, fetched as the
     * main window fetches the field (the same searches, observer and Horizons positions:
     * {@link SolarSystemClient#fetchNear}), then the same match as the report and Compare again. The objects found are
     * added to the session's predictions, so the report, the viewers and Compare again know them too; without saved
     * predictions they are used in this window only. A finding that no prediction confirms becomes Possible when a known
     * object lies within 1′ of it with agreeing motion.
     */
    private void identifyAll() {
        if (identifyWorker != null) {
            identifyWorker.cancel(true);
            return;
        }
        eu.startales.spacepixels.solarsystem.SolarSystemQuery.Observer observer;
        try {
            observer = eu.startales.spacepixels.solarsystem.SolarSystemQuery.observer(files, settings.getConfig());
        } catch (IllegalArgumentException noSite) {
            compareLabel.setHtml(escape(noSite.getMessage()));
            return;
        }
        PlateSolutionCorrection startCorrection = correction.get();
        WcsCoordinateTransformer startSolution = sessionSolution(header, startCorrection, files);
        KnownObjectIdentification.Search search;
        try {
            search = KnownObjectIdentification.search(report, report.objects(), header, startSolution, observer);
        } catch (IllegalStateException nothing) {
            compareLabel.setHtml(escape(nothing.getMessage()));
            return;
        }
        IdentificationChecks.CheckInputs capturedInputs = IdentificationChecks.CheckInputs.forIdentify(
                report, header, startCorrection, files, observer, search.epochMillis());
        var query = search.query();
        List<double[]> around = search.around();
        var saved = predictions.get();
        identifyAllButton.setText("Cancel Identify all");
        compareLabel.setText("Asking JPL and SkyBoT for the known objects near the findings…");
        identifyWorker = new SwingWorker<eu.startales.spacepixels.solarsystem.SolarSystemObjects, String>() {
            @Override protected eu.startales.spacepixels.solarsystem.SolarSystemObjects doInBackground() throws Exception {
                return new SolarSystemClient().fetchNear(query, around, eu.startales.spacepixels.mpc.NearbyKnown.RADIUS_ARCSEC,
                        saved, text -> publish(text));
            }

            @Override protected void process(List<String> stages) {
                if (!closed && identifyWorker == this && !stages.isEmpty()) {
                    compareLabel.setText("Identify all: " + stages.getLast() + "…");
                }
            }

            @Override protected void done() {
                if (identifyWorker == this) identifyWorker = null;
                if (closed) return;
                identifyAllButton.setText("Identify all…");
                updateIdentifyBusyState();
                if (isCancelled()) {
                    compareLabel.setText("Identify all was cancelled.");
                    return;
                }
                eu.startales.spacepixels.solarsystem.SolarSystemObjects fetched;
                try {
                    fetched = get();
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    compareLabel.setHtml("Identify all could not ask the services: " + escape(String.valueOf(cause.getMessage())));
                    return;
                }
                applyIdentifyOutcome(new IdentifyOutcome(fetched, search.places(), search.epochMillis(), startSolution, capturedInputs));
            }
        };
        updateIdentifyBusyState();
        identifyWorker.execute();
    }

    /** Shows an indeterminate progress bar and busy cursor while Identify all or MPC ITF is running. */
    private void updateIdentifyBusyState() {
        boolean busy = identifyWorker != null || itfWorker != null;
        identifyProgressBar.setIndeterminate(busy);
        identifyProgressBar.setVisible(busy);
        Cursor waitCursor = busy ? Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) : null;
        Cursor defaultCursor = Cursor.getDefaultCursor();
        if (objectsRootPanel != null) objectsRootPanel.setCursor(waitCursor);
        objectsTable.setCursor(waitCursor);
        identifyAllButton.setCursor(defaultCursor);
        itfButton.setCursor(defaultCursor);
    }

    /**
     * What Identify all fetched (the predictions of the objects near the findings), the findings' places on the sky at
     * the middle of the span by object, that time, and the sky solution and comparison inputs captured when the check
     * started so a mid-fetch plate-correction change cannot mix two solutions.
     */
    record IdentifyOutcome(eu.startales.spacepixels.solarsystem.SolarSystemObjects fetched,
                           Map<String, eu.startales.spacepixels.mpc.NearbyKnown.Place> places, long epochMillis,
                           WcsCoordinateTransformer solution, IdentificationChecks.CheckInputs inputs) {
        /** Convenience constructor for tests using the window's current solution and inputs. */
        IdentifyOutcome(eu.startales.spacepixels.solarsystem.SolarSystemObjects fetched,
                        Map<String, eu.startales.spacepixels.mpc.NearbyKnown.Place> places, long epochMillis) {
            this(fetched, places, epochMillis, null, null);
        }
    }

    /** The plate solution for places on the sky now: the header's, with the session's current correction while it is on. */
    private WcsCoordinateTransformer sky() {
        return sessionSolution(header, correction.get(), files);
    }

    /** Whether the session's correction was fitted again or switched release since this window opened. */
    private boolean correctionChangedSinceOpening() {
        PlateSolutionCorrection now = correction.get();
        return now != openedCorrection && (now == null || openedCorrection == null
                || !java.util.Objects.equals(now.fittedAtUtc, openedCorrection.fittedAtUtc)
                || now.gaiaRelease() != openedCorrection.gaiaRelease());
    }

    /**
     * The header solution with the session's plate correction, for the session as a whole, while the correction is
     * switched on (as {@link eu.startales.spacepixels.fits.WcsSolutionResolver} gives it to the report and the
     * viewers); the header solution itself without one, or for a correction fitted to another solution or frame size.
     */
    static WcsCoordinateTransformer sessionSolution(WcsCoordinateTransformer header, PlateSolutionCorrection correction,
                                                    FitsFileInformation[] files) {
        return KnownObjectIdentification.sessionSolution(header, correction, files);
    }

    /**
     * Applies what Identify all fetched: adds the objects to the session's predictions (when there are saved ones),
     * matches every finding as the report and Compare again do, and marks Possible the unconfirmed findings with a known
     * object within 1′ and agreeing motion. EDT only.
     */
    void applyIdentifyOutcome(IdentifyOutcome outcome) {
        var fetched = outcome.fetched();
        if (fetched == null || fetched.source == null || fetched.source.isEmpty()) {
            String why = fetched == null || fetched.problems == null || fetched.problems.isEmpty() ? "JPL did not answer."
                    : String.join("; ", fetched.problems);
            compareLabel.setHtml("Identify all could not ask the services: " + escape(why));
            return;
        }
        String today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
        WcsCoordinateTransformer usedSolution = outcome.solution() != null ? outcome.solution() : sky();
        IdentificationChecks.CheckInputs usedInputs = outcome.inputs() != null
                ? outcome.inputs() : currentIdentifyInputs(outcome.epochMillis());
        var result = KnownObjectIdentification.apply(report, report.objects(), predictions.get(), fetched,
                new KnownObjectIdentification.Search(null, outcome.places(), outcome.epochMillis()), usedSolution, today);
        boolean merged = result.merged();
        int added = result.added();
        if (added > 0 && savePredictions != null) savePredictions.accept(result.used());
        nearby.clear();
        nearby.putAll(result.nearby());
        int empty = result.withoutNearby();
        int alreadyKnownAgree = 0;
        for (var object : report.objects()) {
            boolean agrees = nearby.getOrDefault(object.id(), List.of()).stream()
                    .anyMatch(eu.startales.spacepixels.mpc.NearbyKnown.Match::motionAgrees);
            if (agrees && ReportedObjects.KNOWN.equals(object.status())) alreadyKnownAgree++;
        }
        var confirmed = new PredictionUpdate(result.confirmed().objects(), new ArrayList<>());
        for (var changed : result.confirmed().changed()) {
            var updated = changed.after();
            exported.put(updated.id(), MpcExport.includedByDefault(updated));
            remember(updated, "Identify all");
            confirmed.changes().add(updated.id() + " " + statusText(changed.before().status()) + " → " + statusText(updated.status())
                    + (updated.names().isEmpty() ? "" : " " + String.join(" or ", updated.names())));
        }
        var possible = new ArrayList<String>();
        for (var marked : result.possible()) {
            exported.put(marked.id(), MpcExport.includedByDefault(marked));
            remember(marked, "Identify all");
            possible.add(marked.id());
        }
        report = report.withObjects(result.objects());
        var problems = fetched.problems == null ? List.<String>of() : fetched.problems;
        List<String> checkedIds = List.copyOf(outcome.places().keySet());
        identifyResult = IdentificationChecks.IdentifyResult.from("Identify all", checkedIds, problems, usedInputs,
                fetched.bodies.size(), nearby, Instant.now());
        identifyRestored = false;
        refreshObjects();
        refreshExport();
        recordIdentifyResult(checkedIds, problems, usedInputs, fetched.bodies.size(), new java.util.LinkedHashMap<>(nearby));
        boolean changed = !confirmed.changes().isEmpty() || !possible.isEmpty();
        if (changed) saveLater();
        // A short summary: each object's matches are in its identification.
        String summary = String.format(Locale.US, "Identify all (%d known object%s near the findings%s): ", fetched.bodies.size(),
                fetched.bodies.size() == 1 ? "" : "s", problems.isEmpty() ? "" : "; " + String.join("; ", problems))
                + (confirmed.changes().isEmpty() ? "" : String.join("; ", confirmed.changes()) + "; ")
                + (possible.isEmpty() ? "" : "Possible " + String.join(", ", possible) + "; ")
                + (alreadyKnownAgree > 0 ? alreadyKnownAgree + " known agree; " : "")
                + empty + " with none within 1′."
                + (added > 0 ? String.format(Locale.US, " %d added to the session's predictions.", added) : "")
                + (merged ? "" : " Fetch Asteroids and Comets in the main window to keep predictions of the whole field;"
                + " these are used in this window only.");
        List<String> stale = identifyStalenessReasons();
        if (!stale.isEmpty()) {
            summary += " Out of date (" + String.join("; ", stale) + "): re-run Identify all.";
        }
        var details = new StringBuilder(summary);
        if (!confirmed.changes().isEmpty()) {
            details.append("\n\nConfirmed by ephemeris comparison:\n").append(String.join("\n", confirmed.changes()));
        }
        details.append("\n\nKnown objects within 1′ of each object at mid-session (JPL Horizons positions):\n");
        for (var object : report.objects()) {
            var near = nearby.getOrDefault(object.id(), List.of());
            details.append("\n").append(object.id()).append(" (").append(statusText(object.status())).append("): ")
                    .append(!identifyResult.covers(object.id()) ? "not covered"
                            : near.isEmpty() ? "none" : String.join("; ", near.stream().map(AsteroidsCometsWindow::nearbyText).toList()));
        }
        showComparison(summary + (changed ? " Saved." : ""), details.toString());
        if (shown != null) show(report.objects().stream().filter(o -> o.id().equals(shown.id())).findFirst().orElse(null));
    }

    /** Records an object's identification made in this window, to save beside the report. */
    private void remember(ReportedObjects.ReportedObject object, String source) {
        later.put(object.id(), KnownObjectIdentification.entry(object, source));
    }

    /** Persists structured Identify all evidence atomically beside the report on a worker. */
    private void recordIdentifyResult(List<String> checkedIds, List<String> problems, IdentificationChecks.CheckInputs inputs,
                                      int knownBodiesFetched, Map<String, List<eu.startales.spacepixels.mpc.NearbyKnown.Match>> nearbySnapshot) {
        File folder = report.folder();
        var checkedCopy = List.copyOf(checkedIds);
        var problemsCopy = List.copyOf(problems);
        writeOnWorker(() -> {
            IdentificationChecks.recordIdentify(folder, "Identify all", checkedCopy, problemsCopy, inputs,
                    knownBodiesFetched, nearbySnapshot);
            return null;
        }, problem -> {
            if (problem == null) {
                refreshExport();
            } else {
                eu.startales.spacepixels.util.DebugOutput.println("The Identify all result was not saved beside the report: " + problem);
                compareLabel.setHtml(escape("The Identify all result was not saved beside the report (" + problem
                        + "): it lasts until this window closes."));
            }
        });
    }

    /** Persists structured MPC ITF evidence (including tracklet observations) atomically beside the report on a worker. */
    private void recordItfResult(List<String> checkedIds, List<String> problems, IdentificationChecks.CheckInputs inputs,
                                 MpcItfCatalog.SearchResult searchResult, int nearbyDays) {
        File folder = report.folder();
        var checkedCopy = List.copyOf(checkedIds);
        var problemsCopy = List.copyOf(problems);
        writeOnWorker(() -> {
            IdentificationChecks.recordItf(folder, "Check MPC ITF", checkedCopy, problemsCopy, inputs, searchResult, nearbyDays);
            if (checkedCopy.contains(RecoveryReport.OBJECT_ID) && RecoveryReport.load(folder) != null) {
                // A night found along an orbit keeps its check beside its known-object check, where the export reads it.
                RecoveryReport.recordItf(folder, ItfPlaceCheck.of(searchResult.byFinding().get(RecoveryReport.OBJECT_ID),
                        searchResult.snapshotTime(), Instant.now()));
            }
            return null;
        }, problem -> {
            if (problem == null) {
                refreshExport();
            } else {
                eu.startales.spacepixels.util.DebugOutput.println("The MPC ITF result was not saved beside the report: " + problem);
                compareLabel.setHtml(escape("The MPC ITF result was not saved beside the report (" + problem
                        + "): it lasts until this window closes."));
            }
        });
    }

    private void saveLater() {
        var copy = new java.util.LinkedHashMap<>(later);
        File folder = report.folder();
        writeOnWorker(() -> {
            eu.startales.spacepixels.mpc.LaterIdentifications.save(folder, copy);
            return null;
        }, problem -> {
            if (problem != null) compareLabel.setHtml(escape("The identifications were not saved beside the report (" + problem
                    + "): they last until this window closes."));
        });
    }

    /** Shows the full result of the last Compare again, Identify all or MPC ITF check. */
    private void showComparisonDetails() {
        if (comparisonDetails == null) return;
        JTextArea text = new JTextArea(comparisonDetails, Math.min(24, comparisonDetails.split("\n").length + 1), 70);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, new JScrollPane(text), "Identification details", JOptionPane.PLAIN_MESSAGE);
    }

    /** Explains how Offset and Motion are calculated in the Nearby &amp; MPC ITF matches table, and their uncertainties. */
    private void showNearbyMatchesInfo() {
        String explanation = nearbyMatchesExplanationText();
        JTextArea text = new JTextArea(explanation, 22, 68);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, new JScrollPane(text),
                "Nearby & MPC ITF matches — Offset & Motion", JOptionPane.INFORMATION_MESSAGE);
    }

    /** Plain-language explanation of how Offset, Motion and uncertainties work for Identify all and MPC ITF matches. */
    static String nearbyMatchesExplanationText() {
        int nearbyRatePct = (int) Math.round(eu.startales.spacepixels.mpc.NearbyKnown.RATE_FRACTION * 100);
        int itfSamePct = (int) Math.round(MpcItfCatalog.SAME_NIGHT_RATE_FRACTION * 100);
        int itfNearPct = (int) Math.round(MpcItfCatalog.NEARBY_RATE_FRACTION * 100);
        return String.format(Locale.US,
                "HOW OFFSET AND MOTION ARE CALCULATED\n\n"
                + "1. Identify all (JPL SB-Ident, IMCCE SkyBoT and JPL Horizons, as Fetch Asteroids and Comets)\n"
                + "• Known objects: the field search finds every known object near the findings, without a magnitude "
                + "limit, and JPL Horizons gives each its positions over the session for the observing site, as the main "
                + "window's fetch does. Each finding is then matched as the report and Compare again match it: Known "
                + "when it follows one prediction within the ephemeris uncertainty (a long track may have a tenth of its frames a little off). The objects found are "
                + "added to the session's predictions.\n"
                + "• Finding position & motion: a track's measured pixel positions are fitted with a straight line "
                + "against frame midpoint times (a faint mover uses its fitted shift-and-stack motion), evaluated at "
                + "mid-session UTC and projected to sky coordinates (RA, Dec) and sky velocity (dRA·cos Dec, dDec) "
                + "through the session's plate solution.\n"
                + "• Offset (″): angular separation on the sky at mid-session between the finding and the known object's "
                + "JPL Horizons position. Known objects within %.0f″ (1′) are listed, nearest first; one with "
                + "agreeing motion makes an unconfirmed finding Possible.\n"
                + "• Motion (agreeing / differing, Δv): magnitude of the 2D sky-velocity vector difference between the "
                + "finding and the known object (combining both speed and direction). Motion is marked agreeing when "
                + "Δv ≤ max(%.0f″/h, %d%% of the known object's speed). If another finding in this report lies closer "
                + "to the same known object, that is noted (two findings near one object are often pieces of one track).\n\n"
                + "2. MPC ITF — same night and nearby nights (±%d days)\n"
                + "• Tracklet summary: each 80-column MPC ITF tracklet is summarized by its midpoint time, mean (RA, Dec), "
                + "and—when it has at least 2 observations spanning ≥ 60 s—its sky speed and position angle (PA, east of "
                + "north) from its first to last observation.\n"
                + "• Offset (″ or ′): the finding's position at its own mid-epoch is linearly extrapolated at constant "
                + "(dRA/dt, dDec/dt) to the ITF tracklet's midpoint time (Δt). Offset is the angular separation between "
                + "that straight-line prediction and the ITF tracklet's midpoint.\n"
                + "  – Same night (|Δt| ≤ %.0f h): shown within %.0f″ (or %.0f″ if the ITF tracklet has no rate).\n"
                + "  – Nearby nights (|Δt| ≤ %d d, up to %d nearest): requires a measured ITF rate, within "
                + "%.2f′ + %.1f′/day × |Δd| to allow for orbital curvature.\n"
                + "• Motion (Δv, ΔPA): Δv is the scalar sky-speed difference and ΔPA is the direction difference "
                + "(checked when finding speed ≥ 2″/h; shown as – when the ITF tracklet has no rate). Accepted within "
                + "max(%.0f″/h, %d%%) and %.0f° on the same night, or max(%.0f″/h, %d%%) and %.0f° on nearby nights.\n\n"
                + "POSSIBLE UNCERTAINTIES & LIMITATIONS\n"
                + "• Linear extrapolation & orbital curvature: real sky motion curves over time—especially for near-Earth "
                + "objects, near stationary points, or over several days. Small single-night rate errors also grow "
                + "linearly with time (for example, a 1″/h rate error becomes 24″ per day, or 6′ after 15 days).\n"
                + "• Orbit uncertainty: the 1′ list does not model the ephemeris 3σ uncertainty. A poorly known "
                + "orbit can sit tens of arcseconds off, so a Possible match is a candidate to check, not an identity.\n"
                + "• Topocentric parallax: MPC ITF tracklets may come from another observatory on Earth (different MPC "
                + "code). For closer asteroids, parallax shifts both apparent position and rate.\n"
                + "• Measurement & timing errors: short observing arcs, faint centroids, plate-solution distortion, or "
                + "frame clock offsets increase the uncertainty of the finding's position and motion. Short ITF "
                + "tracklets (only a few minutes long) can also have noisy end-to-end speeds and position angles.\n"
                + "• Candidate screen only: a nearby-night ITF match or a 1′ Possible match is a geometric candidate, not "
                + "a confirmed identification or linkage. Always verify multi-night linkages with an orbit fit, and keep "
                + "in mind that ITF results reflect the cached itf.txt.gz snapshot date.",
                eu.startales.spacepixels.mpc.NearbyKnown.RADIUS_ARCSEC,
                eu.startales.spacepixels.mpc.NearbyKnown.MIN_RATE_TOLERANCE, nearbyRatePct,
                MpcItfCatalog.DEFAULT_NEARBY_DAYS,
                MpcItfCatalog.SAME_NIGHT_MAX_HOURS,
                MpcItfCatalog.SAME_NIGHT_RADIUS_ARCSEC, MpcItfCatalog.SAME_NIGHT_NO_RATE_RADIUS_ARCSEC,
                MpcItfCatalog.DEFAULT_NEARBY_DAYS, MpcItfCatalog.MAX_NEARBY_MATCHES,
                MpcItfCatalog.NEARBY_BASE_RADIUS_ARCMIN, MpcItfCatalog.NEARBY_RADIUS_PER_DAY_ARCMIN,
                MpcItfCatalog.SAME_NIGHT_RATE_FLOOR, itfSamePct, MpcItfCatalog.SAME_NIGHT_PA_TOLERANCE_DEG,
                MpcItfCatalog.NEARBY_RATE_FLOOR, itfNearPct, MpcItfCatalog.NEARBY_PA_TOLERANCE_DEG);
    }

    /**
     * Checks every object in this report against the Minor Planet Center's Isolated Tracklet File (ITF) — both
     * same-night tracklets (already reported to the MPC as unlinked observations) and nearby-night candidates
     * (±{@link MpcItfCatalog#DEFAULT_NEARBY_DAYS} days). Prompts before downloading or updating the ~130 MB file.
     */
    private void checkMpcItf() {
        if (itfWorker != null) {
            itfWorker.cancel(true);
            return;
        }
        if (header == null || report.frames().isEmpty()) {
            compareLabel.setHtml("The frames have no plate solution to compare with the MPC ITF.");
            return;
        }
        if (report.frames().stream().mapToLong(ReportedObjects.Frame::timestampMillis).noneMatch(t -> t > 0)) {
            compareLabel.setHtml("The frames have no times to compare with the MPC ITF.");
            return;
        }
        PlateSolutionCorrection startCorrection = correction.get();
        WcsCoordinateTransformer startSolution = sessionSolution(header, startCorrection, files);
        var queries = MpcItfCatalog.queries(report, startSolution);
        if (queries.isEmpty()) {
            compareLabel.setHtml("No objects have a sky position and motion to compare with the MPC ITF.");
            return;
        }
        IdentificationChecks.CheckInputs capturedInputs = IdentificationChecks.CheckInputs.forItf(
                report, header, startCorrection, files);

        ItfCopy.Choice copy = ItfCopy.ask(this, "Cancel");
        if (copy == ItfCopy.Choice.DECLINED) return;

        itfButton.setText("Cancel ITF");
        compareLabel.setText(copy == ItfCopy.Choice.DOWNLOAD ? "Connecting to Minor Planet Center for itf.txt.gz…" : "Scanning cached MPC ITF…");
        itfWorker = new SwingWorker<MpcItfCatalog.SearchResult, String>() {
            @Override protected MpcItfCatalog.SearchResult doInBackground() throws Exception {
                java.nio.file.Path itfFile = ItfCopy.get(copy, this::publish);
                return MpcItfCatalog.search(itfFile, queries, MpcItfCatalog.DEFAULT_NEARBY_DAYS, ItfCopy.scanning(this::publish));
            }

            @Override protected void process(List<String> chunks) {
                if (!closed && !chunks.isEmpty() && itfWorker == this) {
                    compareLabel.setText(chunks.getLast());
                }
            }

            @Override protected void done() {
                if (itfWorker == this) itfWorker = null;
                if (closed) return;
                itfButton.setText("Check MPC ITF…");
                updateIdentifyBusyState();
                if (isCancelled()) {
                    compareLabel.setText("MPC ITF check was cancelled.");
                    return;
                }
                MpcItfCatalog.SearchResult result;
                try {
                    result = get();
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    compareLabel.setHtml("MPC ITF check failed: " + escape(String.valueOf(cause.getMessage())));
                    return;
                }
                applyItfResult(result, capturedInputs, queries.stream().map(MpcItfCatalog.FindingQuery::id).toList(), List.of());
            }
        };
        updateIdentifyBusyState();
        itfWorker.execute();
    }

    /** Applies a live MPC ITF result using the window's current plate-correction inputs and persists it beside the report. */
    void applyItfResult(MpcItfCatalog.SearchResult result) {
        applyItfResult(result, currentItfInputs(), List.copyOf(result.byFinding().keySet()), List.of());
    }

    /** Applies a live MPC ITF result with inputs captured when the scan started and saves it atomically. */
    void applyItfResult(MpcItfCatalog.SearchResult result, IdentificationChecks.CheckInputs capturedInputs,
                        List<String> checkedIds, List<String> problems) {
        itfMatches.clear();
        itfMatches.putAll(result.byFinding());
        itfSnapshotTime = result.snapshotTime();
        itfResult = IdentificationChecks.ItfResult.from("Check MPC ITF", checkedIds, problems, capturedInputs,
                result, MpcItfCatalog.DEFAULT_NEARBY_DAYS, Instant.now());
        itfRestored = false;
        recordItfResult(checkedIds, problems, capturedInputs, result, MpcItfCatalog.DEFAULT_NEARBY_DAYS);
        String snapDate = itfSnapshotTime == null ? "cached"
                : itfSnapshotTime.atZone(ZoneOffset.UTC).toLocalDate().toString();

        int sameNightCount = 0;
        int nearbyOnlyCount = 0;
        int unmatchedTotal = 0;
        int unmatchedInItf = 0;
        for (var object : report.objects()) {
            var fm = itfMatches.get(object.id());
            boolean isUnmatched = !ReportedObjects.KNOWN.equals(object.status()) && object.names().isEmpty();
            if (isUnmatched) unmatchedTotal++;
            if (fm != null && fm.hasSameNight()) {
                sameNightCount++;
                if (isUnmatched) unmatchedInItf++;
            } else if (fm != null && fm.hasNearbyNights()) {
                nearbyOnlyCount++;
            }
        }
        int unreported = Math.max(0, unmatchedTotal - unmatchedInItf);
        List<String> itfStale = itfStalenessReasons();
        String summary = String.format(Locale.US,
                "MPC ITF (%s, %d nearby-window tracklets%s): %d reported same-night (%d of %d unmatched); %d unmatched not in ITF%s.",
                snapDate, result.candidateTracklets(),
                problems == null || problems.isEmpty() ? "" : "; partial: " + String.join("; ", problems),
                sameNightCount, unmatchedInItf, unmatchedTotal, unreported,
                nearbyOnlyCount > 0 ? "; " + nearbyOnlyCount + " more with nearby-night candidates" : "");
        if (!itfStale.isEmpty()) {
            summary += " Out of date (" + String.join("; ", itfStale) + "): re-run Check MPC ITF.";
        }

        var details = new StringBuilder(summary);
        details.append(String.format(Locale.US, "\nScanned %,d MPC ITF observation lines (window ±%d days).",
                result.linesScanned(), MpcItfCatalog.DEFAULT_NEARBY_DAYS));
        details.append("\n\nSame-night ITF matches (already reported as unlinked tracklets) and nearby-night candidates:\n");
        for (var object : report.objects()) {
            var fm = itfMatches.get(object.id());
            details.append("\n").append(object.id()).append(" (").append(statusText(status(object)));
            if (!object.names().isEmpty()) details.append(": ").append(String.join(" or ", object.names()));
            details.append("):");
            if (fm == null) {
                details.append(" not checked (no sky motion)");
                continue;
            }
            if (fm.hasSameNight()) {
                details.append(" REPORTED SAME NIGHT → ")
                        .append(String.join("; ", fm.sameNight().stream().map(MpcItfCatalog::describeMatch).toList()));
            } else {
                details.append(" not in ITF on this night");
            }
            if (fm.hasNearbyNights()) {
                details.append("\n    Nearby nights (±").append(MpcItfCatalog.DEFAULT_NEARBY_DAYS).append(" d): ")
                        .append(String.join("; ", fm.nearbyNights().stream().map(MpcItfCatalog::describeMatch).toList()));
            }
        }
        showComparison(summary, details.toString());
        refreshObjects();
        if (shown != null) show(report.objects().stream().filter(o -> o.id().equals(shown.id())).findFirst().orElse(null));
    }

    /** Restores saved Identify all and MPC ITF evidence from {@code identification_checks.json} offline on open. */
    private void restoreSavedChecks() {
        IdentificationChecks.Checks checks = IdentificationChecks.load(report.folder());
        IdentificationChecks.IdentifyResult savedIdentify = checks.identifyResult();
        IdentificationChecks.ItfResult savedItf = checks.itfResult();
        if (savedIdentify != null) {
            identifyResult = savedIdentify;
            identifyRestored = true;
            nearby.clear();
            nearby.putAll(savedIdentify.toNearbyMap());
        }
        if (savedItf != null) {
            itfResult = savedItf;
            itfRestored = true;
            MpcItfCatalog.SearchResult restored = savedItf.toSearchResult();
            itfMatches.clear();
            itfMatches.putAll(restored.byFinding());
            itfSnapshotTime = restored.snapshotTime();
        }
        if (savedIdentify == null && savedItf == null) return;

        List<String> summaryParts = new ArrayList<>();
        if (!later.isEmpty()) {
            summaryParts.add(later.size() + " identification" + (later.size() == 1 ? "" : "s")
                    + " made after the report (from " + eu.startales.spacepixels.mpc.LaterIdentifications.FILE_NAME + ")");
        }
        StringBuilder details = new StringBuilder("Saved identification check results restored from ")
                .append(IdentificationChecks.FILE_NAME).append(" (no online check was run when opening this report).");

        if (savedIdentify != null) {
            List<String> stale = identifyStalenessReasons();
            StringBuilder part = new StringBuilder("Identify all (saved ").append(formatUtcShort(savedIdentify.atUtc))
                    .append(", ").append(savedIdentify.checkedObjects == null ? 0 : savedIdentify.checkedObjects.size()).append(" checked");
            if (!savedIdentify.isComplete()) {
                part.append("; partial: ").append(String.join("; ", savedIdentify.problems));
            }
            if (!stale.isEmpty()) {
                part.append("; out of date: ").append(String.join("; ", stale));
            }
            part.append(")");
            summaryParts.add(part.toString());

            details.append("\n\n").append(part).append("\nKnown objects within 1′ of each object at mid-session:");
            for (var object : report.objects()) {
                details.append("\n").append(object.id()).append(" (").append(statusText(object.status())).append("): ");
                if (!savedIdentify.covers(object.id())) {
                    details.append("not covered");
                } else {
                    var near = nearby.getOrDefault(object.id(), List.of());
                    details.append(near.isEmpty() ? "none"
                            : String.join("; ", near.stream().map(AsteroidsCometsWindow::nearbyText).toList()));
                }
            }
        }
        if (savedItf != null) {
            List<String> stale = itfStalenessReasons();
            String snapDate = itfSnapshotTime == null ? "cached"
                    : itfSnapshotTime.atZone(ZoneOffset.UTC).toLocalDate().toString();
            StringBuilder part = new StringBuilder("MPC ITF (saved ").append(formatUtcShort(savedItf.atUtc))
                    .append(", snapshot ").append(snapDate);
            if (!savedItf.isComplete()) {
                part.append("; partial: ").append(String.join("; ", savedItf.problems));
            }
            if (!stale.isEmpty()) {
                part.append("; out of date: ").append(String.join("; ", stale));
            }
            part.append(")");
            summaryParts.add(part.toString());

            details.append("\n\n").append(part)
                    .append(String.format(Locale.US, "\nScanned %,d MPC ITF observation lines (window ±%d days).",
                            savedItf.linesScanned, savedItf.effectiveNearbyDays()));
            for (var object : report.objects()) {
                details.append("\n").append(object.id()).append(" (").append(statusText(object.status())).append("):");
                if (!savedItf.covers(object.id())) {
                    details.append(" not covered");
                    continue;
                }
                var fm = itfMatches.get(object.id());
                if (fm != null && fm.hasSameNight()) {
                    details.append(" REPORTED SAME NIGHT → ")
                            .append(String.join("; ", fm.sameNight().stream().map(MpcItfCatalog::describeMatch).toList()));
                } else {
                    details.append(" not in ITF on this night");
                }
                if (fm != null && fm.hasNearbyNights()) {
                    details.append("\n    Nearby nights (±").append(savedItf.effectiveNearbyDays()).append(" d): ")
                            .append(String.join("; ", fm.nearbyNights().stream().map(MpcItfCatalog::describeMatch).toList()));
                }
            }
        }
        String summary = "Saved results: " + String.join(" · ", summaryParts) + ". Click Identify all… or Check MPC ITF… to refresh.";
        showComparison(summary, details.toString());
    }

    /** Current comparison inputs for Identify all, tolerating an unconfigured observing site (observerKey null). */
    private IdentificationChecks.CheckInputs currentIdentifyInputs(Long epochMillis) {
        eu.startales.spacepixels.solarsystem.SolarSystemQuery.Observer observer = null;
        try {
            observer = eu.startales.spacepixels.solarsystem.SolarSystemQuery.observer(files, settings.getConfig());
        } catch (IllegalArgumentException ignored) {
            // Unconfigured site: incompatibilities() flags saved Identify results that required a site.
        }
        return IdentificationChecks.CheckInputs.capture(report, header, correction.get(), files, observer, epochMillis);
    }

    /** Current comparison inputs for MPC ITF (plate solution, correction and report frame span). */
    private IdentificationChecks.CheckInputs currentItfInputs() {
        return IdentificationChecks.CheckInputs.forItf(report, header, correction.get(), files);
    }

    /** Current mid-session comparison epoch of this report, or null when frames have no timestamps. */
    private Long currentReportMidEpoch() {
        long first = report.frames().stream().mapToLong(ReportedObjects.Frame::timestampMillis).filter(t -> t > 0).min().orElse(0);
        long last = report.frames().stream().filter(f -> f.timestampMillis() > 0)
                .mapToLong(f -> f.timestampMillis() + Math.max(0L, f.exposureMillis())).max().orElse(0);
        return first > 0 ? first + (Math.max(first, last) - first) / 2 : null;
    }

    /** Reasons the current Identify all result no longer matches this window's observer or plate solution; empty when valid. */
    List<String> identifyStalenessReasons() {
        if (identifyResult == null || identifyResult.inputs == null) return List.of();
        return identifyResult.inputs.incompatibilities(currentIdentifyInputs(currentReportMidEpoch()));
    }

    /** Reasons the current MPC ITF result no longer matches this window's plate solution; empty when valid. */
    List<String> itfStalenessReasons() {
        if (itfResult == null || itfResult.inputs == null) return List.of();
        return itfResult.inputs.incompatibilities(currentItfInputs());
    }

    private static String formatUtcShort(String isoUtc) {
        if (isoUtc == null || isoUtc.isBlank()) return "earlier";
        try {
            Instant t = Instant.parse(isoUtc);
            return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC).format(t);
        } catch (RuntimeException unreadable) {
            return isoUtc;
        }
    }

    private static String identifyProvenanceSuffix(IdentificationChecks.IdentifyResult result, boolean restored, List<String> stale) {
        List<String> tags = new ArrayList<>();
        if (restored) tags.add("saved " + formatUtcShort(result.atUtc));
        if (!result.isComplete()) tags.add("partial: " + String.join("; ", result.problems));
        if (!stale.isEmpty()) tags.add("out of date: " + String.join("; ", stale) + " — re-run Identify all");
        return tags.isEmpty() ? "" : " [" + String.join("; ", tags) + "]";
    }

    private static String itfProvenanceTag(IdentificationChecks.ItfResult result, boolean restored, Instant snapshotTime,
                                           List<String> stale) {
        List<String> parts = new ArrayList<>();
        if (restored && result != null) parts.add("saved " + formatUtcShort(result.atUtc));
        String snapDate = snapshotTime == null ? "cached" : snapshotTime.atZone(ZoneOffset.UTC).toLocalDate().toString();
        parts.add("snapshot " + snapDate);
        if (result != null && !result.isComplete()) parts.add("partial: " + String.join("; ", result.problems));
        if (!stale.isEmpty()) parts.add("out of date: " + String.join("; ", stale));
        return String.join(", ", parts);
    }

    /** Shows a short result line and keeps the full text behind the ⓘ link. */
    private void showComparison(String summary, String details) {
        comparisonDetails = details;
        detailsLink.setVisible(details != null);
        compareLabel.setHtml(escape(summary));
    }

    /** One nearby known object in words: name, magnitude, distance and rate difference. */
    static String nearbyText(eu.startales.spacepixels.mpc.NearbyKnown.Match m) {
        return KnownObjectIdentification.describe(m);
    }

    /**
     * Whether a faint mover gets the informational weak-signal note: a score just above the search's minimum and no
     * known-object match. Unlike the Weak status, it blocks nothing.
     */
    static boolean weakSignal(ReportedObjects.ReportedObject object) {
        return object.faintMover() && WeakSignal.applies(object.score(),
                !object.names().isEmpty() || ReportedObjects.KNOWN.equals(object.status()));
    }

    /** The report's status, or Weak for a faint mover with a marginal sub-stack. */
    private String status(ReportedObjects.ReportedObject object) {
        var stacks = subStacks.get(object.id());
        return stacks != null && stacks.stream().anyMatch(m -> !m.clear()) ? WEAK : object.status();
    }

    /**
     * Reads the faint mover's frames once, cutting one region around its whole path from each, and measures it in
     * independent sub-stacks on a worker; the centroids become its observations, noted K.
     */
    private void measureSubStacks(ReportedObjects.ReportedObject object) {
        if (object == null || object.motion() == null || reduction.reduction() == null) return;
        if (subStackWorker != null) {
            if (object.id().equals(subStackTargetId)) return;
            subStackWorker.cancel(true);
        }
        autoSubStackTried.add(object.id());
        subStackNeedsRetry.remove(object.id());
        double fwhm = eu.startales.spacepixels.mpc.FaintMoverSubStacks.fwhm(report);
        if (!eu.startales.spacepixels.mpc.FaintMoverSubStacks.fits(object, fwhm)) {
            int[] region = eu.startales.spacepixels.mpc.FaintMoverSubStacks.region(object, fwhm);
            subStackNeedsRetry.add(object.id());
            updateAutoMeasureButtons();
            problemsArea.setText(object.id() + "'s path is too long to stack here (" + region[2] + " × " + region[3] + " px over "
                    + object.positions().size() + " frames).");
            return;
        }
        subStackTargetId = object.id();
        updateAutoMeasureButtons();
        problemsArea.setText("Measuring " + object.id() + " in " + SUB_STACKS + " sub-stacks…");
        subStackWorker = new SwingWorker<eu.startales.spacepixels.mpc.FaintMoverSubStacks.Result, Void>() {
            @Override protected eu.startales.spacepixels.mpc.FaintMoverSubStacks.Result doInBackground() throws Exception {
                var result = eu.startales.spacepixels.mpc.FaintMoverSubStacks.measure(report, object, files, reduction.reduction(),
                        () -> closed || isCancelled());
                return result == null ? new eu.startales.spacepixels.mpc.FaintMoverSubStacks.Result(List.of(), List.of()) : result;
            }

            @Override protected void done() {
                if (subStackWorker == this) {
                    subStackWorker = null;
                    subStackTargetId = null;
                }
                if (closed) return;
                if (isCancelled()) {
                    if (shown == object) {
                        subStackNeedsRetry.add(object.id());
                        problemsArea.setText("Measuring " + object.id() + " in sub-stacks was cancelled.");
                        updateIdentificationTables(object);
                    } else {
                        // Cancelled automatically when switching to another object: allow auto-measure if selected again.
                        autoSubStackTried.remove(object.id());
                    }
                    updateAutoMeasureButtons();
                    return;
                }
                try {
                    var measured = get();
                    var stacks = measured.measurements();
                    var list = new ArrayList<MpcObservation>(measured.observations());
                    subStacks.put(object.id(), stacks);
                    observations.put(object.id(), list);
                    var allIndices = new TreeSet<>(java.util.stream.IntStream.range(0, list.size()).boxed().toList());
                    selected.put(object.id(), allIndices);
                    String releaseCode = reduction.reduction() == null ? null : reduction.reduction().release().code();
                    String fittedAt = reduction.reduction() == null ? null : reduction.reduction().fittedAtUtc();
                    measurementEntry(object.id()).measured(stacks, list, releaseCode, fittedAt);
                    saveMeasurements();
                    problemsArea.setText(" ");
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    subStackNeedsRetry.add(object.id());
                    problemsArea.setText(object.id() + " could not be measured: " + cause.getMessage());
                }
                updateAutoMeasureButtons();
                refreshObjects();
                if (shown == object) show(object);
                refreshExport();
            }
        };
        subStackWorker.execute();
    }

    /** An object's other nights, in time order, and why some linked nights could not be read. */
    private record OtherNights(List<LinkedExport.Night> nights, List<String> problems) { }

    /** The selected observations of an object on this night, in time order. */
    private List<MpcObservation> chosenObservations(ReportedObjects.ReportedObject object) {
        var list = observations.get(object.id());
        var chosen = new ArrayList<MpcObservation>();
        for (int index : selected.get(object.id())) if (index < list.size()) chosen.add(list.get(index));
        return chosen;
    }

    /** The object's other nights as read; empty without links or before they are read. */
    private List<LinkedExport.Night> nightsOf(String id) {
        var linked = otherNights.get(id);
        return linked == null ? List.of() : linked.nights();
    }

    /** Why the object's linked nights cannot share one observatory code with this night; null when they can. */
    private String siteProblem(String id) {
        return LinkedExport.siteProblem(id, site, nightsOf(id));
    }

    /** This night of an object as the shared export rule takes it, with the given observations chosen. */
    private LinkedExport.Night thisNight(ReportedObjects.ReportedObject object, List<MpcObservation> chosen) {
        return new LinkedExport.Night(new NightLinks.Night(report, reduction, site), object,
                observations.getOrDefault(object.id(), List.of()), chosen, records.get(object.id()));
    }

    /** A report opened as another night, read once while the window is open. Called on workers. */
    private NightLinks.Night openNight(File folder, String latitude, String longitude, String altitude) throws Exception {
        String key = folder.getAbsoluteFile().toPath().normalize().toString();
        var night = openedNights.get(key);
        if (night == null) {
            night = NightLinks.open(folder, latitude, longitude, altitude);
            openedNights.put(key, night);
        }
        return night;
    }

    /** Reads every linked object's other nights on a worker, then shows them and rebuilds the file. */
    private void readOtherNights() {
        if (nightsWorker != null) nightsWorker.cancel(true);
        File folder = report.folder();
        var ids = report.objects().stream().map(ReportedObjects.ReportedObject::id).toList();
        AppConfig config = settings.getConfig();
        String latitude = config.siteLat, longitude = config.siteLong, altitude = config.siteAltitude;
        nightsWorker = new SwingWorker<Map<String, OtherNights>, Void>() {
            @Override protected Map<String, OtherNights> doInBackground() {
                var linkedIds = new java.util.HashSet<String>();
                for (var link : NightLinks.load(folder)) linkedIds.add(link.object);
                var result = new HashMap<String, OtherNights>();
                for (String id : ids) {
                    if (!linkedIds.contains(id) || isCancelled()) continue;
                    var linked = NightLinks.linked(folder, id);
                    var nights = new ArrayList<LinkedExport.Night>();
                    var problems = new ArrayList<String>();
                    for (String path : linked.missing()) problems.add("A linked report is no longer at " + path + ".");
                    for (var ref : linked.nights()) {
                        try {
                            var night = openNight(ref.folder(), latitude, longitude, altitude);
                            var object = night.object(ref.objectId());
                            if (object == null) problems.add(ref.objectId() + " is not in " + ref.folder().getName() + ".");
                            else {
                                var saved = SavedMeasurements.load(ref.folder()).get(ref.objectId());
                                var obs = object.measured() ? night.observations(object)
                                        : saved == null ? List.<MpcObservation>of() : saved.restoredSubStackObservations();
                                nights.add(new LinkedExport.Night(night, object, obs, SavedMeasurements.selectedOrDefault(obs, saved),
                                        MpcRecords.load(ref.folder()).get(ref.objectId())));
                            }
                        } catch (Exception e) {
                            problems.add(ref.folder().getName() + " cannot be read: " + message(e));
                        }
                    }
                    nights.sort(java.util.Comparator.comparingLong(n -> n.night().report().sessionStartMillis()));
                    result.put(id, new OtherNights(List.copyOf(nights), List.copyOf(problems)));
                }
                return result;
            }

            @Override protected void done() {
                if (nightsWorker == this) nightsWorker = null;
                if (closed || isCancelled()) return;
                try {
                    otherNights.clear();
                    otherNights.putAll(get());
                } catch (Exception e) {
                    nightsLabel.setHtml(escape("The linked nights could not be read: " + message(e)));
                    return;
                }
                refreshObjects();
                updateNights();
                refreshExport();
                updateOrbit();
            }
        };
        nightsWorker.execute();
    }

    /** Shows the shown object's other nights, or what linking one does. */
    private void updateNights() {
        updateRecord();
        var object = shown;
        boolean editable = object != null && !editingLinkedNights.contains(object.id());
        linkButton.setEnabled(editable && !observations.get(object.id()).isEmpty());
        visitsButton.setEnabled(editable && otherNights.containsKey(object.id()));
        unlinkButton.setEnabled(editable && otherNights.containsKey(object.id()));
        if (object == null) {
            nightsLabel.setText(" ");
            return;
        }
        var linked = otherNights.get(object.id());
        if (linked == null) {
            nightsLabel.setHtml("Seen on another night as well? Link it: Compute orbit then fits all the nights, and an "
                    + "unidentified object's nights go into one file under one tracklet ID, as the MPC asks.");
            return;
        }
        var text = new StringBuilder("This night: ").append(NIGHT.format(Instant.ofEpochMilli(report.sessionStartMillis())));
        for (var other : linked.nights()) {
            text.append("<br><b>").append(other.name()).append("</b> · ").append(escape(other.object().id())).append(" · ")
                    .append(statusText(other.object().status()));
            if (!other.object().names().isEmpty()) text.append(" · ").append(escape(String.join(" or ", other.object().names())));
            text.append(" · ").append(other.observations().size()).append(" observations");
            if (other.night().reduction().reduction() == null) text.append(" · ").append(escape(other.night().reduction().problem()));
        }
        for (String problem : linked.problems()) text.append("<br>").append(escape(problem));
        String site = siteProblem(object.id());
        if (site != null) text.append("<br>").append(escape(site));
        for (var other : linked.nights()) {
            if (other.submitted()) text.append("<br>").append(other.name()).append(" was marked submitted on ").append(other.record().submittedUtc).append(".");
        }
        nightsLabel.setHtml(text.toString());
    }

    /**
     * Asks for another night's report folder, reads it on a worker, and asks which of its objects is the shown one,
     * suggesting the one with the same identification or the one nearest where this night's motion leads.
     */
    private void linkAnotherNight() {
        var object = shown;
        if (object == null || observations.get(object.id()).isEmpty()) return;
        File session = report.folder().getAbsoluteFile().getParentFile();
        JFileChooser chooser = WindowSizing.fileChooser(session != null && session.getParentFile() != null ? session.getParentFile() : session);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Choose the report folder (detections_…) of the other night");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File chosen = chooser.getSelectedFile();
        AppConfig config = settings.getConfig();
        String latitude = config.siteLat, longitude = config.siteLong, altitude = config.siteAltitude;
        linkButton.setEnabled(false);
        nightsLabel.setHtml(escape("Reading " + chosen.getName() + "…"));
        var fitted = orbits.get(object.id());
        var ensemble = orbitRecoverySamples.getOrDefault(object.id(), orbitSamples.getOrDefault(object.id(), List.of()));
        record CandidateNight(NightLinks.Night night, Map<String, RecoveryTrackMatch> matches) { }
        new SwingWorker<CandidateNight, Void>() {
            @Override protected CandidateNight doInBackground() throws Exception {
                var night = openNight(chosen, latitude, longitude, altitude);
                var matches = new HashMap<String, RecoveryTrackMatch>();
                var predictions = new HashMap<Long, RecoveryEphemeris.Point>();
                if (fitted != null) {
                    for (var candidate : night.report().objects()) {
                        var match = RecoveryTrackMatch.compare(fitted, ensemble, night.site(), night.observations(candidate), predictions);
                        if (match != null) matches.put(candidate.id(), match);
                    }
                }
                return new CandidateNight(night, matches);
            }

            @Override protected void done() {
                if (closed) return;
                CandidateNight result;
                try {
                    result = get();
                } catch (Exception e) {
                    updateNights();
                    nightsLabel.setHtml(escape(chosen.getName() + " cannot be read: " + message(e)));
                    return;
                }
                updateNights();
                if (result.night().report().folder().equals(report.folder())) {
                    nightsLabel.setHtml(escape("Choose a different report to link another visit."));
                    return;
                }
                if (shown == object) chooseLinkedObject(object, result.night(), result.matches());
            }
        }.execute();
    }

    /** Connects the planner's search and linked-visit actions to the report. */
    private SessionSearchPanel.Keeper recoveryKeeper(String objectId) {
        return new SessionSearchPanel.Keeper() {
            @Override public void link(File folder,
                                       java.util.function.BiConsumer<SessionSearchPanel.LinkOutcome, String> onComplete) {
                editFollowUpLinks(objectId, new NightLinks.Ref(folder, RecoveryReport.OBJECT_ID), false, onComplete);
            }

            @Override public boolean canLinkTrack() { return true; }

            @Override public void showLinkedVisits() { AsteroidsCometsWindow.this.showLinkedVisits(objectId); }

            @Override public String latestObservationSource() {
                var fit = orbitVisits.get(objectId);
                if (fit == null) return null;
                long latest = fit.latest(report.sessionStartMillis());
                return fit.linked().stream().filter(night -> night.chosen().stream().anyMatch(o -> o.midpointMillis() == latest))
                        .findFirst().map(night -> night.object().id() + " in " + night.night().report().folder().getName())
                        .orElse(objectId + " in " + report.folder().getName());
            }

            @Override public void reviewTrack(NightLinks.Ref source) {
                openStandalone(AsteroidsCometsWindow.this, source.folder(), source.objectId(), settings, storage, visualization);
            }

            @Override public void linkTrack(NightLinks.Ref source,
                    java.util.function.BiConsumer<SessionSearchPanel.LinkOutcome, String> onComplete) {
                editFollowUpLinks(objectId, source, false, onComplete);
            }

            @Override public eu.startales.spacepixels.mpc.RecoveryReport.Info checkKnown(File folder) throws Exception {
                var object = report.objects().stream().filter(o -> o.id().equals(objectId)).findFirst().orElse(null);
                var info = eu.startales.spacepixels.mpc.RecoveryReport.checkKnown(folder, settings.getConfig(),
                        object == null || object.names() == null ? List.of() : object.names(), text -> { });
                SwingUtilities.invokeLater(() -> { if (!closed) refreshExport(); });
                return info;
            }

            @Override public SessionSearchPanel.ItfCheck itfCheck() {
                boolean inPlanner = followUpPlanner != null && followUpPlanner.isShowing();
                ItfCopy.Choice copy = ItfCopy.askWhenOld(inPlanner ? followUpPlanner : AsteroidsCometsWindow.this, "Skip the ITF check");
                if (copy == ItfCopy.Choice.DECLINED) return null;
                return (folder, progress) -> {
                    var info = RecoveryReport.checkItf(folder, ItfCopy.get(copy, progress), Instant.now(), ItfCopy.scanning(progress));
                    SwingUtilities.invokeLater(() -> { if (!closed) refreshExport(); });
                    return info;
                };
            }
        };
    }

    /**
     * Makes the checks of a linked night found along the orbit again, or for the first time when they were skipped in the
     * planner: the known objects near the find and the MPC's Isolated Tracklet File. Shows what they say when done.
     */
    private void checkRecoveredNight(String objectId, File folder) {
        if (recoveryCheckWorker != null) {
            JOptionPane.showMessageDialog(this, "A linked night is still being checked.", "Linked nights", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        var keeper = recoveryKeeper(objectId);
        var itf = keeper.itfCheck();
        nightsLabel.setHtml(escape("Checking " + folder.getName() + ": asking JPL and SkyBoT about the known objects near the find…"));
        recoveryCheckWorker = new SwingWorker<String, String>() {
            @Override protected String doInBackground() throws Exception {
                List<String> words = new ArrayList<>();
                try {
                    words.add(RecoveryReport.knownWords(keeper.checkKnown(folder)));
                } catch (java.io.IOException failed) {
                    words.add("The known objects were not checked: " + failed.getMessage());
                }
                try {
                    words.add(ItfPlaceCheck.words(itf == null ? RecoveryReport.load(folder).itf() : itf.check(folder, this::publish).itf()));
                } catch (java.io.IOException failed) {
                    words.add("The MPC's Isolated Tracklet File was not checked: " + failed.getMessage());
                }
                return String.join("\n\n", words);
            }

            @Override protected void process(List<String> chunks) {
                if (!closed) nightsLabel.setHtml(escape("Checking " + folder.getName() + ": " + chunks.getLast()));
            }

            @Override protected void done() {
                recoveryCheckWorker = null;
                if (closed) return;
                updateNights();
                if (isCancelled()) return;
                String words;
                try {
                    words = get();
                } catch (Exception e) {
                    words = "The night was not checked: " + message(e);
                }
                JOptionPane.showMessageDialog(AsteroidsCometsWindow.this, UiStyle.htmlWrappedTo(520, escape(words).replace("\n", "<br>")),
                        folder.getName(), JOptionPane.INFORMATION_MESSAGE);
            }
        };
        recoveryCheckWorker.execute();
    }

    /** What a linked night's ITF check found, in a few words: a detected night's from its report, a recovered one's from its own. */
    static String itfStatus(File folder, String objectId) {
        RecoveryReport.Info recovery = folder.getName().startsWith(RecoveryReport.PREFIX) ? RecoveryReport.load(folder) : null;
        if (recovery != null) return ItfPlaceCheck.shortWords(recovery.itf());
        var checks = IdentificationChecks.load(folder);
        var check = ItfPlaceCheck.ofReport(checks, objectId);
        // The last search covered other objects, but an earlier one covered this.
        return check == null && checks.itf != null && checks.itf.covers(objectId) ? "Checked" : ItfPlaceCheck.shortWords(check);
    }

    /** Links or unlinks a visit and refits the selected measurements on a worker. Completion runs on the event thread. */
    private void editFollowUpLinks(String objectId, NightLinks.Ref visit, boolean remove,
                                   java.util.function.BiConsumer<SessionSearchPanel.LinkOutcome, String> onComplete) {
        if (!editingLinkedNights.add(objectId)) {
            onComplete.accept(null, "A linked-night edit is in progress.");
            return;
        }
        if (objectId.equals(fittingObjectId) && findOrbWorker != null) {
            findOrbWorker.cancel(true);
            findOrbWorker = null;
            fittingObjectId = null;
        }
        updateNights();
        var object = report.objects().stream().filter(o -> o.id().equals(objectId)).findFirst().orElse(null);
        List<MpcObservation> ownChosen = object == null ? List.of() : List.copyOf(chosenObservations(object));
        ObservingSite thisSite = resolvedSite();
        boolean builtIn = useBuiltInOrbitSolver();
        AppConfig config = settings.getConfig();
        String latitude = config.siteLat, longitude = config.siteLong, altitude = config.siteAltitude;
        File reportFolder = report.folder();
        long sessionStart = report.sessionStartMillis();
        NightLinks.Night ownNight = new NightLinks.Night(report, reduction, thisSite);

        record RefitBundle(OrbitDetermination.Solution fit, OrbitDetermination.Solution alone, int totalNights,
                           FitVisits visits, String siteNote, String note) { }

        new SwingWorker<RefitBundle, Void>() {
            @Override protected RefitBundle doInBackground() throws Exception {
                if (remove) {
                    if (visit == null) NightLinks.unlink(reportFolder, objectId);
                    else NightLinks.unlinkVisit(new NightLinks.Ref(reportFolder, objectId), visit);
                } else {
                    NightLinks.Night other = openNight(visit.folder(), latitude, longitude, altitude);
                    checkExposureOverlap(ownNight, objectId, visit, other, latitude, longitude, altitude);
                    NightLinks.link(ownNight, objectId, other, visit.objectId());
                }

                // Reload all linked nights (including the newly linked recovery) to refit consistently.
                var linked = NightLinks.linked(reportFolder, objectId);
                List<LinkedExport.Night> linkedNights = new ArrayList<>();
                for (var ref : linked.nights()) {
                    try {
                        var night = openNight(ref.folder(), latitude, longitude, altitude);
                        var linkedObj = night.object(ref.objectId());
                        if (linkedObj == null) continue;
                        var saved = SavedMeasurements.load(ref.folder()).get(ref.objectId());
                        var obs = linkedObj.measured() ? night.observations(linkedObj)
                                : (saved == null ? List.<MpcObservation>of() : saved.restoredSubStackObservations());
                        linkedNights.add(new LinkedExport.Night(night, linkedObj, obs,
                                SavedMeasurements.selectedOrDefault(obs, saved),
                                MpcRecords.load(ref.folder()).get(ref.objectId())));
                    } catch (Exception ignored) {
                        // Other unreadable nights are surfaced by readOtherNights().
                    }
                }
                List<OrbitDetermination.SitedObservation> allSited = new ArrayList<>();
                for (var o : ownChosen) allSited.add(new OrbitDetermination.SitedObservation(o, thisSite));
                int totalNights = 1;
                for (var night : linkedNights) {
                    var picked = night.chosen();
                    if (picked.isEmpty()) continue;
                    totalNights++;
                    ObservingSite nightSite = night.night().site() != null ? night.night().site() : thisSite;
                    for (var o : picked) {
                        allSited.add(new OrbitDetermination.SitedObservation(o, nightSite));
                    }
                }
                var visits = new FitVisits(ownChosen, linkedNights);
                String siteNote = totalNights > 1 ? combinedSiteSourceLabel(thisSite, linkedNights) : siteSourceLabel(thisSite);
                if (!builtIn) {
                    return new RefitBundle(null, null, totalNights, visits, siteNote,
                            "Re-run Find_Orb in Asteroids & Comets to refit the linked nights.");
                }
                if (allSited.size() < 3) {
                    return new RefitBundle(null, null, totalNights, visits, siteNote,
                            "Fewer than three observations are available to refit the orbit.");
                }
                try {
                    OrbitDetermination.Solution fit = OrbitDetermination.fitSited(allSited);
                    OrbitDetermination.Solution alone = null;
                    if (totalNights > 1 && ownChosen.size() >= 3) {
                        try {
                            alone = OrbitDetermination.fit(ownChosen, thisSite);
                        } catch (IllegalArgumentException ignored) {
                            // Single-night comparison is optional.
                        }
                    }
                    return new RefitBundle(fit, alone, totalNights, visits, siteNote, null);
                } catch (RuntimeException refitFailed) {
                    return new RefitBundle(null, null, totalNights, visits, siteNote,
                            "Orbit refit failed (" + refitFailed.getMessage() + "); refit in Asteroids & Comets.");
                }
            }

            @Override protected void done() {
                editingLinkedNights.remove(objectId);
                if (closed) return;
                try {
                    RefitBundle bundle = get();
                    if (bundle.fit() != null) {
                        orbits.put(objectId, bundle.fit().orbit());
                        orbitSamples.put(objectId, bundle.fit().sampleOrbits());
                        orbitRecoverySamples.put(objectId, bundle.fit().recoverySamples());
                        orbitSiteSources.put(objectId, bundle.siteNote());
                        orbitNights.put(objectId, bundle.totalNights());
                        orbitVisits.put(objectId, bundle.visits());
                        if (bundle.alone() == null) singleNightOrbits.remove(objectId);
                        else singleNightOrbits.put(objectId, bundle.alone().orbit());
                        orbitProblems.remove(objectId);
                        saveOrbit(objectId);
                    } else {
                        forgetOrbit(objectId);
                    }
                    // Read the changed links first: until then a saved orbit is not compared with the old ones.
                    readOtherNights();
                    if (shown != null && shown.id().equals(objectId)) updateOrbit();
                    var outcome = new SessionSearchPanel.LinkOutcome(
                            bundle.fit() == null ? null : bundle.fit().orbit(),
                            bundle.fit() == null ? List.of() : bundle.fit().recoverySamples(),
                            bundle.totalNights(),
                            Instant.ofEpochMilli(bundle.visits().latest(sessionStart)),
                            bundle.visits().positions(),
                            bundle.note());
                    onComplete.accept(outcome, null);
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    String problem = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
                    updateNights();
                    nightsLabel.setHtml(escape("The linked nights could not be updated: " + problem));
                    if (onComplete != null) onComplete.accept(null, problem);
                }
            }
        }.execute();
    }

    /** Refuses overlapping exposure sets before writing links. Repeating an exact link is safe. */
    private void checkExposureOverlap(NightLinks.Night own, String objectId, NightLinks.Ref visit,
            NightLinks.Night other, String latitude, String longitude, String altitude) throws Exception {
        if (NightLinks.sharesExposures(own, other)) {
            throw new java.io.IOException("This report shares exposures with the current visit.");
        }
        for (var ref : NightLinks.linked(own.report().folder(), objectId).nights()) {
            if (ref.folder().getCanonicalFile().equals(visit.folder().getCanonicalFile()) && ref.objectId().equals(visit.objectId())) continue;
            var linked = openNight(ref.folder(), latitude, longitude, altitude);
            if (NightLinks.sharesExposures(linked, other)) {
                throw new java.io.IOException("This report shares exposures with " + ref.objectId() + " in "
                        + ref.folder().getName() + ". Unlink that visit before choosing different measurements.");
            }
        }
    }

    /** Lets the user pick the other night's object that is this one, then writes the link beside both reports. */
    private void chooseLinkedObject(ReportedObjects.ReportedObject object, NightLinks.Night other,
                                    Map<String, RecoveryTrackMatch> matches) {
        String otherName = NIGHT.format(Instant.ofEpochMilli(other.report().sessionStartMillis()));
        var own = observations.get(object.id());
        var candidates = other.report().objects().stream().filter(o -> !other.observations(o).isEmpty()).toList();
        if (candidates.isEmpty()) {
            nightsLabel.setHtml(escape("The report of " + otherName + " has no measured object to link: only tracks, or faint movers "
                    + "with saved sub-stack measurements, can be linked from another night."));
            return;
        }
        var labels = new String[candidates.size()];
        int suggested = -1;
        double bestRank = Double.MAX_VALUE;
        var fit = orbits.get(object.id());
        for (int k = 0; k < candidates.size(); k++) {
            var candidate = candidates.get(k);
            var list = other.observations(candidate);
            var match = matches.get(candidate.id());
            Double miss = match == null ? (fit == null ? NightLinks.extrapolationMissArcmin(own, list) : null)
                    : Double.valueOf(match.offsetArcsec() / 60.0);
            String motionDiffNote = "";
            boolean motionAgrees = match == null || match.speedDifference() == null || match.motionAgrees();
            if (match != null && match.speedDifference() != null) {
                motionDiffNote = String.format(Locale.US, " · Δv %.2f″/min", match.speedDifference());
                if (match.angleDifference() != null) motionDiffNote += String.format(Locale.US, ", ΔPA %.0f°", match.angleDifference());
            }
            String lovNote = match != null && match.hasEllipse() ? " (" + (match.sigma() == null ? "" : match.sigmaText() + ", ")
                    + match.inside() + "/" + match.compared() + " inside 3σ)" : "";
            labels[k] = candidate.id() + " · " + statusText(candidate.status())
                    + (candidate.names().isEmpty() ? "" : " · " + String.join(" or ", candidate.names()))
                    + " · " + list.size() + " observations"
                    + (miss == null ? "" : String.format(Locale.US, " · %.1f′ from %s%s", miss,
                            match == null ? "linear prediction" : "fitted orbit", lovNote))
                    + motionDiffNote;
            boolean sameName = !object.names().isEmpty() && candidate.names().stream().anyMatch(object.names()::contains);
            if (sameName) {
                suggested = k;
                bestRank = -1.0;
            } else if (miss != null) {
                // Strongly prefer candidates that agree with the orbit, then the one closest in σ (in arcminutes
                // without an ellipse), over closer unrelated movers.
                double rank = (match != null && match.sigma() != null ? match.sigma() : miss)
                        + (motionAgrees ? 0.0 : 1_000.0) + (match != null && !match.agrees() ? 1_000.0 : 0.0);
                if (rank < bestRank) {
                    bestRank = rank;
                    suggested = k;
                }
            }
        }
        JComboBox<String> choice = new JComboBox<>(labels);
        if (suggested >= 0) choice.setSelectedIndex(suggested);
        long agreeing = matches.values().stream().filter(RecoveryTrackMatch::agrees).count();
        String ambiguity = agreeing > 1 ? "<br><b>" + agreeing + " objects agree with the orbit.</b> It cannot tell them apart: "
                + "the suggestion is only the closest in σ." : "";
        JPanel content = new JPanel(new BorderLayout(0, UiStyle.space(8)));
        content.add(new JLabel(UiStyle.htmlWrappedTo(460, "Which object of " + escapeHtml(otherName) + " ("
                + escapeHtml(other.report().folder().getName()) + ") is " + escapeHtml(object.id()) + "?<br>Link only when you are "
                + "sure: an unidentified object's linked nights are reported together under one tracklet ID. The predicted offset is a hint. Compare the motion and astrometry before linking." + ambiguity)), BorderLayout.NORTH);
        content.add(choice, BorderLayout.CENTER);
        if (JOptionPane.showConfirmDialog(this, content, "Link another night", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        var target = candidates.get(choice.getSelectedIndex());
        editFollowUpLinks(object.id(), new NightLinks.Ref(other.report().folder(), target.id()), false,
                (outcome, problem) -> showLinkEditOutcome(object.id(), outcome, problem));
    }

    /** Shows visit provenance and offers source review or a scoped unlink. EDT only. */
    private void showLinkedVisits(String objectId) {
        if (editingLinkedNights.contains(objectId)) return;
        var group = otherNights.get(objectId);
        if (group == null) {
            JOptionPane.showMessageDialog(this, "No other visits are linked.", "Linked nights", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        var fit = orbitVisits.get(objectId);
        long latest = fit == null ? Long.MIN_VALUE : fit.latest(report.sessionStartMillis());
        var columns = new String[]{"UTC measurement span", "Session / report", "Track", "Identification", "Source", "Used in fit", "MPC ITF"};
        var values = new Object[group.nights().size()][columns.length];
        for (int i = 0; i < group.nights().size(); i++) {
            var night = group.nights().get(i);
            var source = night.night().report();
            var used = fit == null ? List.<MpcObservation>of() : fit.linked().stream()
                    .filter(n -> n.night().report().folder().equals(source.folder()) && n.object().id().equals(night.object().id()))
                    .findFirst().map(LinkedExport.Night::chosen).orElse(List.of());
            String range = night.observations().isEmpty() ? night.name() : utcSpan(night.observations());
            boolean recovery = source.folder().getName().startsWith(RecoveryReport.PREFIX);
            boolean subStacks = night.object().positions().size() > 1;
            values[i] = new Object[]{range, source.folder().getParentFile().getName() + " / " + source.folder().getName(),
                    night.object().id(), String.join(" / ", night.object().names()),
                    recovery ? "Targeted recovery · " + source.frames().size() + " frames · " + (subStacks ? "Sub-stacks" : "Whole stack")
                            : night.object().faintMover() ? "Faint mover" : "Detection track",
                    fit == null ? "Refit required" : used.size() + (used.stream().anyMatch(o -> o.midpointMillis() == latest) ? " · Latest" : ""),
                    itfStatus(source.folder(), night.object().id())};
        }
        JTable table = new JTable(new javax.swing.table.DefaultTableModel(values, columns) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        });
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        int[] widths = {290, 245, 55, 120, 210, 105, 220};
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(UiStyle.space(widths[i]));
        var scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(Math.min(UiStyle.space(1010), WindowSizing.usableBounds(this).width - 100),
                UiStyle.space(170)));
        JPanel content = new JPanel(new BorderLayout(0, UiStyle.space(6)));
        content.add(new JLabel("Current report: " + report.folder().getName() + " · " + objectId
                + (fit == null ? " · Refit required" : " · " + fit.own().size() + " measurements in fit")), BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        if (!group.problems().isEmpty()) {
            content.add(new JLabel(UiStyle.htmlWrappedTo(600, escape(String.join(" ", group.problems())))), BorderLayout.SOUTH);
        }
        if (table.getRowCount() == 0) {
            JOptionPane.showMessageDialog(this, content, "Linked nights", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        table.setRowSelectionInterval(0, 0);
        Object[] actions = {"Open source", "Check known objects and ITF", "Unlink this night…", "Close"};
        int action = JOptionPane.showOptionDialog(this, content, "Linked nights", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, actions, actions[3]);
        if (action < 0 || action > 2) return;
        int row = table.getSelectedRow();
        if (!rowChosen(row, group.nights().size())) {
            // Ctrl-click can clear the table's selection before a button is pressed.
            JOptionPane.showMessageDialog(this, "Select a night in the table first.", "Linked nights", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        var selectedNight = group.nights().get(row);
        var source = new NightLinks.Ref(selectedNight.night().report().folder(), selectedNight.object().id());
        if (action == 0) {
            openStandalone(this, source.folder(), source.objectId(), settings, storage, visualization);
        } else if (action == 1) {
            if (source.folder().getName().startsWith(RecoveryReport.PREFIX)) checkRecoveredNight(objectId, source.folder());
            else JOptionPane.showMessageDialog(this, "This night was detected: check it with Identify all and Check MPC ITF in its own window "
                    + "(Open source).", "Linked nights", JOptionPane.INFORMATION_MESSAGE);
        } else {
            String remain = group.nights().stream().filter(night -> night != selectedNight)
                    .map(night -> night.name() + " " + night.object().id() + " (" + night.night().report().folder().getName() + ")")
                    .collect(java.util.stream.Collectors.joining(", "));
            String question = "Unlink " + selectedNight.name() + " " + source.objectId() + " (" + source.folder().getName() + ")?";
            if (JOptionPane.showConfirmDialog(this, UiStyle.htmlWrappedTo(440, escape(question) + "<br>Staying linked: "
                    + (remain.isEmpty() ? "current report only" : "current report, " + escape(remain))),
                    "Unlink this night", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION) {
                editFollowUpLinks(objectId, source, true, (outcome, problem) -> showLinkEditOutcome(objectId, outcome, problem));
            }
        }
    }

    /** Whether a table row names one of {@code count} visits; -1 when the selection was cleared. */
    static boolean rowChosen(int row, int count) {
        return row >= 0 && row < count;
    }

    /** Formats the measured range in UTC. */
    private static String utcSpan(List<MpcObservation> observations) {
        return FollowUpSkyViews.TIME.format(Instant.ofEpochMilli(observations.getFirst().midpointMillis())) + " – "
                + FollowUpSkyViews.TIME.format(Instant.ofEpochMilli(observations.getLast().midpointMillis()));
    }

    /** Updates the open planner after a link edit launched from a report or the linked-night table. */
    private void showLinkEditOutcome(String objectId, SessionSearchPanel.LinkOutcome outcome, String problem) {
        if (problem != null) {
            JOptionPane.showMessageDialog(this, problem, "Linked nights", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (followUpPlanner != null && followUpPlanner.plans(objectId)) followUpPlanner.installUpdatedFit(outcome);
        if (shown != null && shown.id().equals(objectId) && outcome != null && outcome.note() != null) {
            orbitLabel.setHtml(escape(outcome.note()));
        }
    }

    /** After the user agrees, removes the shown object's links here and beside the other reports. */
    private void unlinkNights() {
        var object = shown;
        if (object == null || !otherNights.containsKey(object.id())) return;
        if (JOptionPane.showConfirmDialog(this, UiStyle.htmlWrappedTo(420, "Remove the links of " + escapeHtml(object.id())
                        + " to other nights? They are removed here and beside the other reports."),
                "Unlink", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) return;
        editFollowUpLinks(object.id(), null, true, (outcome, problem) -> showLinkEditOutcome(object.id(), outcome, problem));
    }

    /**
     * The designation the MPC gave an object, as the user entered it on this night or, else, on a linked night (the
     * earliest that has one); null when there is none.
     */
    private String designation(String id) {
        var object = report.objects().stream().filter(o -> o.id().equals(id)).findFirst().orElse(null);
        if (object == null) return null;
        return LinkedExport.designation(thisNight(object, List.of()), nightsOf(id));
    }

    /** Shows the shown object's MPC designation and submitted mark, and where a designation from another night comes from. */
    private void updateRecord() {
        var object = shown;
        boolean knownSingle = object != null && ReportedObjects.KNOWN.equals(object.status()) && object.names().size() == 1;
        designationField.setEnabled(object != null && !knownSingle);
        designationSave.setEnabled(object != null && !knownSingle);
        submittedBox.setEnabled(object != null && !observations.get(object.id()).isEmpty());
        thisNightOnlyBox.setEnabled(object != null && !nightsOf(object.id()).isEmpty());
        thisNightOnlyBox.setSelected(object != null && thisNightOnly.contains(object.id()));
        if (object == null) {
            designationField.setText("");
            submittedBox.setSelected(false);
            recordLabel.setText(" ");
            workflowHintLabel.setText(" ");
            return;
        }
        var own = records.get(object.id());
        designationField.setText(own == null || own.designation == null ? "" : own.designation);
        designationField.setToolTipText(knownSingle
                ? "Disabled for known objects: already exported under " + object.names().getFirst() + "."
                : "The designation the MPC gave this object: a provisional designation, a number, or "
                        + "the temporary designation on the NEO Confirmation Page. Click Save designation to store it.");
        submittedBox.setSelected(own != null && own.submittedUtc != null);
        var text = new StringBuilder();
        if (own != null && own.submittedUtc != null) {
            text.append("Marked submitted on ").append(own.submittedUtc);
            if (own.trkSub != null && !own.trkSub.isBlank()) {
                text.append(" (tracklet ID ").append(escape(own.trkSub)).append(")");
            }
            text.append(". ");
        }
        if (knownSingle) {
            text.append("Known object — exported under its catalogued designation (<b>")
                    .append(escape(object.names().getFirst()))
                    .append("</b>); manual MPC designation is only for unidentified objects. "
                            + "Tick Submitted from this night once you have sent this night's astrometry (saves immediately).");
            recordLabel.setHtml(text.toString().trim());
            updateWorkflowHint();
            return;
        }
        String designation = designation(object.id());
        if (designation != null && (own == null || MpcRecords.tidy(own.designation) == null)) {
            text.append("Reported as ").append(escape(designation)).append(", the designation entered on a linked night. ");
        } else if (designation == null) {
            String trk = exportedTrkSub(object);
            if (trk != null && (own == null || own.submittedUtc == null)) {
                text.append("Export tracklet ID: <b>").append(escape(trk)).append("</b>. ");
            }
            for (var other : nightsOf(object.id())) {
                if (other.submitted() && other.record().trkSub != null && !other.record().trkSub.isBlank()) {
                    text.append("Linked night ").append(escape(other.name())).append(" was submitted as <b>")
                            .append(escape(other.record().trkSub))
                            .append("</b> (enter it above for NEOCP follow-ups, or enter the MPC provisional designation once issued). ");
                    break;
                }
            }
        }
        if (text.isEmpty()) {
            text.append("When the MPC designates the object, or lists it on the NEO Confirmation Page, enter that designation "
                    + "and click Save designation: later nights are then reported by it. Tick Submitted from this night once you "
                    + "have sent this night (saves immediately).");
        }
        recordLabel.setHtml(text.toString().trim());
        updateWorkflowHint();
    }

    /** Returns the temporary {@code trkSub} SpacePixels exports for an unidentified object, or null if already named. */
    private String exportedTrkSub(ReportedObjects.ReportedObject object) {
        if (object == null || report.objects().indexOf(object) < 0) return null;
        return LinkedExport.trkSub(thisNight(object, List.of()), nightsOf(object.id()), thisNightOnly.contains(object.id()));
    }

    /** Computes a concise, actionable MPC follow-up workflow hint for {@code object} from live orbit, link and ITF evidence. */
    static String workflowHintText(ReportedObjects.ReportedObject object, MpcRecords.Entry record, String designation,
                                   FindOrb.Orbit orbit, int unsentLinkedNights, MpcItfCatalog.FindingMatches itf) {
        if (object == null) return "";
        if (ReportedObjects.KNOWN.equals(object.status()) && object.names().size() == 1) {
            return "Known object — submit measured astrometry as usual to refine its orbit.";
        }
        if (record != null && record.submittedUtc != null) {
            return designation == null
                    ? "Submitted — watch MPC/NEOCP for a designation and enter it above so follow-up nights stay linked."
                    : "Submitted as " + designation + ".";
        }
        boolean neoHint = (orbit != null && ((orbit.neoProbability() != null && orbit.neoProbability() >= 25.0)
                || OrbitGeometry.isNeo(orbit)))
                || (object.note() != null && (object.note().toLowerCase(Locale.ROOT).contains("near-earth")
                || object.note().toLowerCase(Locale.ROOT).contains("faster than")));
        if (neoHint) {
            return "Next step (possible NEO): submit Night 1 promptly to the MPC for NEOCP confirmation, then follow up under the NEOCP designation.";
        }
        if (unsentLinkedNights >= 1) {
            int total = unsentLinkedNights + 1;
            return "Next step: " + total + " linked nights ready — compute the multi-night orbit to confirm low residuals, then submit all unsent nights together under one tracklet ID.";
        }
        if (itf != null) {
            boolean hasEarlierNearby = itf.nearbyNights().stream().anyMatch(m -> m.deltaDays() < -0.5);
            if (hasEarlierNearby) {
                return "Next step: an earlier MPC ITF tracklet exists — use Test orbit with ITF… above to verify, recover on another night, and submit your own nights (MPC links the ITF automatically).";
            }
            if (itf.hasSameNight()) {
                return "Next step: already reported on this night in the MPC ITF — recover on another night and link both nights so the MPC can designate it.";
            }
        }
        return "Next step (likely main-belt): compute an orbit, use the Follow-up planner… for 1–4 nights later, link both nights, and submit them together under one tracklet ID.";
    }

    /** Refreshes the workflow guidance label from the shown object's current orbit, linked nights and ITF status. */
    private void updateWorkflowHint() {
        var object = shown;
        if (object == null) {
            workflowHintLabel.setText(" ");
            return;
        }
        int unsentLinked = (int) nightsOf(object.id()).stream().filter(o -> !o.submitted()).count();
        MpcItfCatalog.FindingMatches usableItf = itfStalenessReasons().isEmpty() ? itfMatches.get(object.id()) : null;
        String hint = workflowHintText(object, records.get(object.id()), designation(object.id()),
                orbits.get(object.id()), unsentLinked, usableItf);
        workflowHintLabel.setHtml(escape(hint));
    }

    /** Saves the typed designation of the shown object beside the report, or clears it when the field is empty. */
    private void saveDesignation() {
        var object = shown;
        if (object == null) return;
        String typed = MpcRecords.tidy(designationField.getText());
        String problem = MpcRecords.problem(typed);
        if (problem != null) {
            recordLabel.setHtml(escape(problem));
            return;
        }
        var entry = records.computeIfAbsent(object.id(), id -> {
            var created = new MpcRecords.Entry();
            created.id = id;
            return created;
        });
        entry.designation = typed;
        saveRecords();
    }

    /** Marks, or unmarks, this night's observations of the shown object as submitted, with today's UTC date. */
    private void saveSubmitted() {
        var object = shown;
        if (object == null) return;
        var entry = records.computeIfAbsent(object.id(), id -> {
            var created = new MpcRecords.Entry();
            created.id = id;
            return created;
        });
        entry.submittedUtc = submittedBox.isSelected() ? java.time.LocalDate.now(ZoneOffset.UTC).toString() : null;
        entry.trkSub = submittedBox.isSelected() ? exportedTrkSub(object) : null;
        if (submittedBox.isSelected()) {
            exported.put(object.id(), false);
            refreshObjects();
        }
        saveRecords();
    }

    /** Writes the records beside the report on a worker, then shows them and rebuilds the file. */
    private void saveRecords() {
        File folder = report.folder();
        var snapshot = new java.util.LinkedHashMap<String, MpcRecords.Entry>();
        for (var entry : records.entrySet()) {
            var copy = new MpcRecords.Entry();
            copy.id = entry.getValue().id;
            copy.designation = entry.getValue().designation;
            copy.submittedUtc = entry.getValue().submittedUtc;
            copy.trkSub = entry.getValue().trkSub;
            snapshot.put(entry.getKey(), copy);
        }
        writeOnWorker(() -> {
            MpcRecords.save(folder, snapshot);
            return null;
        }, problem -> {
            updateRecord();
            refreshObjects();
            if (problem != null) recordLabel.setHtml(escape("Not saved: " + problem));
            refreshExport();
        });
    }

    /** Returns the mutable saved-measurement entry for {@code id}, creating one if absent. */
    private SavedMeasurements.Entry measurementEntry(String id) {
        return measurements.computeIfAbsent(id, key -> {
            var created = new SavedMeasurements.Entry();
            created.id = key;
            return created;
        });
    }

    /** Writes saved sub-stacks, observation selections and light curves beside the report on a worker. */
    private void saveMeasurements() {
        File folder = report.folder();
        var snapshot = new java.util.LinkedHashMap<String, SavedMeasurements.Entry>();
        for (var entry : measurements.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                snapshot.put(entry.getKey(), entry.getValue().copy());
            }
        }
        writeOnWorker(() -> {
            SavedMeasurements.save(folder, snapshot);
            return null;
        }, problem -> {
            if (problem != null) problemsArea.setText("Measurements could not be saved: " + problem);
        });
    }

    /** How many of {@code object}'s linked nights will actually be written into this ADES file. */
    private int includedLinkedNightsCount(ReportedObjects.ReportedObject object) {
        return LinkedExport.includedNights(thisNight(object, List.of()), nightsOf(object.id()), thisNightOnly.contains(object.id()));
    }

    /** Table-cell suffix showing how many linked nights are included in, or omitted from, this file. */
    static String linkedNightsSuffix(int totalLinked, int includedLinked) {
        if (totalLinked <= 0) return "";
        if (includedLinked <= 0) {
            return " · " + totalLinked + (totalLinked == 1 ? " linked night (not in file)" : " linked nights (not in file)");
        }
        String included = " · +" + includedLinked + (includedLinked == 1 ? " night" : " nights");
        int omitted = totalLinked - includedLinked;
        return omitted <= 0 ? included : included + " (" + omitted + " not in file)";
    }

    /** Export-note clause stating that linked nights are not written into this file. */
    static String omittedNightsPhrase(int linkedCount) {
        return LinkedExport.omittedNightsPhrase(linkedCount);
    }

    /** An exception's cause's message. */
    private static String message(Exception e) {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        return String.valueOf(cause.getMessage());
    }

    static String statusText(String status) {
        return switch (status == null ? "" : status) {
            case WEAK -> "Weak";
            case ReportedObjects.KNOWN -> "Known";
            case ReportedObjects.CHECK -> "Check";
            case ReportedObjects.NO_KNOWN_MATCH -> "No known match";
            case ReportedObjects.POSSIBLE -> "Possible";
            default -> "Not compared";
        };
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    public void closeForSessionChange() {
        dispose();
    }

    @Override
    public void dispose() {
        if (!closed) {
            closed = true;
            generation.incrementAndGet();
            if (magnitudeWorker != null) magnitudeWorker.cancel(true);
            magnitudeWorker = null;
            playTimer.stop();
            if (orbitWindow != null) {
                orbitWindow.dispose();
                orbitWindow = null;
            }
            if (followUpPlanner != null) {
                followUpPlanner.dispose();
                followUpPlanner = null;
            }
            if (worker != null) worker.cancel(true);
            worker = null;
            for (var running : new SwingWorker<?, ?>[]{identifyWorker, itfWorker, curveWorker, subStackWorker, nightsWorker, findOrbWorker, itfTrialWorker, stationWorker, evidenceWorker, evidencePackWorker, recoveryCheckWorker}) {
                if (running != null) running.cancel(true);
            }
            identifyWorker = itfWorker = curveWorker = subStackWorker = nightsWorker = findOrbWorker = itfTrialWorker = stationWorker = null;
            evidenceWorker = null;
            evidencePackWorker = null;
            pictures = List.of();
            evenedPictures = null;
            shownReviewAssets = null;
            pictureCache.clear();
            frameLutCache.clear();
            evenLutCache.clear();
            for (int i = 0; i < sessionFrameHistograms.length(); i++) {
                sessionFrameHistograms.set(i, null);
            }
        }
        super.dispose();
    }

    /** Two-column key/value table model for the selected object's Identification summary. */
    private static final class IdentificationSummaryModel extends AbstractTableModel {
        private final String[] columns = {"Field", "Details"};
        private List<String[]> rows = List.of();

        void setRows(List<String[]> next) {
            this.rows = List.copyOf(next);
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) { return rows.get(row)[column]; }
    }

    /** Structured table model for Identify all and MPC ITF (same-night &amp; nearby-night) candidate matches. */
    private static final class IdentificationMatchesModel extends AbstractTableModel {
        private final String[] columns = {"Source", "Object / Tracklet", "Date / Δd", "Obs / Mag", "Offset", "Motion"};
        private List<String[]> rows = List.of();

        void setRows(List<String[]> next) {
            this.rows = List.copyOf(next);
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) { return rows.get(row)[column]; }
    }

    /** Multi-line wrapping cell renderer for the Identification tables so long notes and match details never clip. */
    private static final class WrappingTableCellRenderer extends JTextArea implements javax.swing.table.TableCellRenderer {
        WrappingTableCellRenderer() {
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(true);
            setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            String text = value == null ? "" : value.toString();
            setText(text);
            setToolTipText(text.isEmpty() ? null : text);
            setFont(column == 0 && table.getColumnCount() == 2
                    ? table.getFont().deriveFont(Font.BOLD)
                    : table.getFont());
            if (isSelected) {
                setBackground(table.getSelectionBackground());
                setForeground(table.getSelectionForeground());
            } else {
                setBackground(table.getBackground());
                setForeground(table.getForeground());
            }
            return this;
        }
    }

    /** The objects: export mark, ID, status, identification, selected observations and finding kind. */
    private final class ObjectsModel extends AbstractTableModel {
        private final String[] columns = {"Export", "Finding", "Status", "Identification", "Observations", "Kind"};

        @Override public int getRowCount() { return report.objects().size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }

        @Override public boolean isCellEditable(int row, int column) {
            return column == 0 && !observations.get(report.objects().get(row).id()).isEmpty();
        }

        @Override public Object getValueAt(int row, int column) {
            var object = report.objects().get(row);
            return switch (column) {
                case 0 -> exported.get(object.id());
                case 1 -> object.id();
                case 2 -> statusText(status(object));
                case 3 -> {
                    if (!object.names().isEmpty()) {
                        yield String.join(" or ", object.names());
                    }
                    var fm = itfMatches.get(object.id());
                    if (fm != null && (fm.hasSameNight() || fm.hasNearbyNights())) {
                        String staleTag = itfStalenessReasons().isEmpty() ? "" : " (out of date)";
                        if (fm.hasSameNight()) {
                            yield "ITF" + staleTag + ": " + fm.sameNight().getFirst().tracklet().label()
                                    + (fm.hasNearbyNights() ? " (+" + fm.nearbyNights().size() + " nearby)" : "");
                        }
                        yield "ITF nearby" + staleTag + " (" + fm.nearbyNights().size() + ")";
                    }
                    yield "";
                }
                case 4 -> (object.measured() ? selected.get(object.id()).size() + " of " + observations.get(object.id()).size()
                        : subStacks.containsKey(object.id()) ? subStacks.get(object.id()).size() + " sub-stacks" : "fitted only")
                        + linkedNightsSuffix(nightsOf(object.id()).size(), includedLinkedNightsCount(object));
                default -> objectKindLabel(object);
            };
        }

        @Override public void setValueAt(Object value, int row, int column) {
            exported.put(report.objects().get(row).id(), Boolean.TRUE.equals(value));
            fireTableCellUpdated(row, column);
            refreshExport();
        }
    }

    /** The shown object's observations: use, frame, time, position, straight-line residual, SNR and uncertainty. */
    private final class ObservationsModel extends AbstractTableModel {
        private final String[] columns = {"Use", "Frame", "UTC (mid)", "RA (°)", "Dec (°)", "Line O−C RA″", "Line O−C Dec″", "SNR", "±″"};

        private List<MpcObservation> list() { return shown == null ? List.of() : observations.get(shown.id()); }

        @Override public int getRowCount() { return list().size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int column) { return column == 0; }

        @Override public Object getValueAt(int row, int column) {
            var o = list().get(row);
            double[][] residuals = MpcExport.linearResiduals(list());
            var position = shown.positions().stream().filter(p -> p.frameNumber() == o.frameNumber()).findFirst().orElse(null);
            return switch (column) {
                case 0 -> selected.get(shown.id()).contains(row);
                case 1 -> Integer.toString(o.frameNumber());
                case 2 -> UTC.format(Instant.ofEpochMilli(o.midpointMillis()));
                case 3 -> String.format(Locale.US, "%.6f", o.raDegrees());
                case 4 -> String.format(Locale.US, "%+.6f", o.decDegrees());
                case 5 -> residuals.length == 0 ? "" : String.format(Locale.US, "%+.2f", residuals[row][0]);
                case 6 -> residuals.length == 0 ? "" : String.format(Locale.US, "%+.2f", residuals[row][1]);
                case 7 -> position == null || position.snr() == null ? "" : String.format(Locale.US, "%.1f", position.snr());
                default -> String.format(Locale.US, "%.3f", o.rmsRaArcsec());
            };
        }

        @Override public void setValueAt(Object value, int row, int column) {
            Set<Integer> set = selected.get(shown.id());
            if (Boolean.TRUE.equals(value)) set.add(row); else set.remove(row);
            measurementEntry(shown.id()).selectedIndices = new ArrayList<>(set);
            saveMeasurements();
            forgetOrbit();
            fireTableCellUpdated(row, column);
            refreshObjects();
            updateFit();
            refreshExport();
        }
    }

    /**
     * A light curve: relative magnitude against UTC, brighter upwards, with 1-sigma error bars; flagged points hollow;
     * the median as a dashed line. With bins, the single frames are faint and the bins drawn over them.
     */
    private static final class LightCurvePlot extends JComponent {
        LightCurve.Curve curve;
        int binSize = 1;

        LightCurvePlot() {
            setPreferredSize(new Dimension(UiStyle.space(500), UiStyle.space(220)));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            if (curve == null) return;
            var points = curve.points().stream().filter(p -> Double.isFinite(p.magnitude())).toList();
            if (points.size() < 2) return;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setFont(UiStyle.bodyFont().deriveFont(UiStyle.bodyFont().getSize2D() - 2));
                int left = UiStyle.space(56), right = UiStyle.space(12), top = UiStyle.space(10), bottom = UiStyle.space(28);
                int w = getWidth() - left - right, h = getHeight() - top - bottom;
                if (w < 50 || h < 50) return;
                long t0 = points.getFirst().midpointMillis(), t1 = points.getLast().midpointMillis();
                var bins = binSize > 1 ? LightCurve.bin(curve, binSize) : List.<LightCurve.Bin>of();
                var summary = binSize > 1 ? LightCurve.summarise(bins) : LightCurve.summarise(curve);
                double[] mags = points.stream().filter(LightCurve::counted).mapToDouble(LightCurve.Point::magnitude).sorted().toArray();
                if (mags.length == 0) mags = points.stream().mapToDouble(LightCurve.Point::magnitude).sorted().toArray();
                double low = mags[(int) (0.02 * (mags.length - 1))], high = mags[(int) Math.ceil(0.98 * (mags.length - 1))];
                double pad = Math.max(0.05, (high - low) * 0.25);
                double bright = low - pad, faint = high + pad;
                g.setColor(new Color(16, 18, 24));
                g.fillRect(left, top, w, h);
                g.setColor(new Color(170, 175, 190));
                g.drawString(String.format(Locale.US, "%.2f", bright), 4, top + 10);
                g.drawString(String.format(Locale.US, "%.2f", faint), 4, top + h);
                g.drawString(UTC.format(Instant.ofEpochMilli(t0)), left, top + h + UiStyle.space(16));
                String end = UTC.format(Instant.ofEpochMilli(t1)) + " UTC";
                g.drawString(end, left + w - g.getFontMetrics().stringWidth(end), top + h + UiStyle.space(16));
                java.util.function.DoubleUnaryOperator yOf = m -> top + h * (m - bright) / (faint - bright);
                java.util.function.LongToDoubleFunction xOf = t -> left + (t1 > t0 ? w * (t - t0) / (double) (t1 - t0) : w / 2.0);
                if (Double.isFinite(summary.median())) {
                    g.setColor(new Color(120, 125, 140));
                    g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{4, 4}, 0));
                    double y = yOf.applyAsDouble(summary.median());
                    g.draw(new java.awt.geom.Line2D.Double(left, y, left + w, y));
                }
                g.setStroke(new BasicStroke(1));
                boolean binned = !bins.isEmpty();
                for (var p : points) {
                    double x = xOf.applyAsDouble(p.midpointMillis()), y = yOf.applyAsDouble(p.magnitude());
                    double e = p.magnitudeError();
                    g.setColor(new Color(80, 225, 210, binned ? 50 : 140));
                    if (Double.isFinite(e)) g.draw(new java.awt.geom.Line2D.Double(x, yOf.applyAsDouble(p.magnitude() - e), x, yOf.applyAsDouble(p.magnitude() + e)));
                    g.setColor(new Color(80, 225, 210, binned ? 90 : 255));
                    var dot = new Ellipse2D.Double(x - 2.5, y - 2.5, 5, 5);
                    if (LightCurve.counted(p)) g.fill(dot); else g.draw(dot);
                }
                g.setStroke(new BasicStroke(1.5f));
                for (var b : bins) {
                    if (!Double.isFinite(b.magnitude())) continue;
                    double x = xOf.applyAsDouble(b.midpointMillis()), y = yOf.applyAsDouble(b.magnitude());
                    double e = b.magnitudeError();
                    g.setColor(new Color(255, 196, 90));
                    if (Double.isFinite(e)) g.draw(new java.awt.geom.Line2D.Double(x, yOf.applyAsDouble(b.magnitude() - e), x, yOf.applyAsDouble(b.magnitude() + e)));
                    g.fill(new Ellipse2D.Double(x - 3.5, y - 3.5, 7, 7));
                }
            } finally {
                g.dispose();
            }
        }
    }

    /**
     * Draws the shown source picture (per-frame DisplayStretch, enlarged without smoothing, with a cyan ring at the
     * object) and, for faint movers with saved report assets, the synchronized PSF-filtered residual and whole-session
     * shift stack side by side.
     */
    private final class Picture extends JComponent {
        private static final Color OVERLAY_CYAN = new Color(80, 225, 210);
        private static final Color CAPTION_COLOR = new Color(185, 192, 204);
        int[] fixedOrigin = {0, 0};

        Picture() {
            setPreferredSize(new Dimension(UiStyle.space(360), UiStyle.space(300)));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setColor(Color.BLACK);
                g.fillRect(0, 0, getWidth(), getHeight());
                if (pictures.isEmpty() || shown == null) return;
                int i = Math.min(frameSlider.getValue(), pictures.size() - 1);
                var p = shown.positions().get(Math.min(i, shown.positions().size() - 1));
                boolean fixed = starCentred.isSelected() && pictures.get(i)[1] != null;
                short[][] crop = shownCrop(i, fixed);
                if (crop == null) return;

                byte[] lut = evenFramesBox.isSelected() ? evenStretchLut(fixed) : currentStretchLut(p.frameNumber() - 1, crop);
                BufferedImage sourceImage = DisplayStretch.createDisplayImage(crop, lut);
                double px = fixed ? p.x() - fixedOrigin[0] : p.x() - (Math.round(p.x()) - CROP / 2);
                double py = fixed ? p.y() - fixedOrigin[1] : p.y() - (Math.round(p.y()) - CROP / 2);

                boolean showEvidence = showFaintEvidenceBox.isVisible() && showFaintEvidenceBox.isSelected()
                        && shownReviewAssets != null && shownReviewAssets.hasAny();
                FaintMoverReviewAssets.ResidualCube cube = showEvidence ? shownReviewAssets.residuals() : null;
                FaintMoverReviewAssets.ResidualFrame resFrame = cube == null ? null : cube.frameForNumber(p.frameNumber());
                BufferedImage stackImage = showEvidence ? shownReviewAssets.shiftStack() : null;

                double[] trail = trailVectorPixels(shown, p.frameNumber());
                int panelCount = 1 + (resFrame != null ? 1 : 0) + (stackImage != null ? 1 : 0);
                if (panelCount == 1) {
                    drawSourceTile(g, 0, 0, getWidth(), getHeight(), null, sourceImage, px, py, trail);
                    return;
                }

                int gap = UiStyle.space(8);
                int pad = UiStyle.space(4);
                int tileW = Math.max(20, (getWidth() - 2 * pad - (panelCount - 1) * gap) / panelCount);
                int tileH = Math.max(20, getHeight() - 2 * pad);
                int slot = 0;
                drawSourceTile(g, pad + slot * (tileW + gap), pad, tileW, tileH, "Source frames", sourceImage, px, py, trail);
                slot++;
                if (resFrame != null) {
                    drawResidualTile(g, pad + slot * (tileW + gap), pad, tileW, tileH,
                            "PSF-filtered residual", cube, resFrame, !fixed, trail);
                    slot++;
                }
                if (stackImage != null) {
                    drawShiftStackTile(g, pad + slot * (tileW + gap), pad, tileW, tileH,
                            shown.trailed() ? "Line-filtered shift stack" : "Whole-session shift stack", stackImage);
                }
            } finally {
                g.dispose();
            }
        }

        private void drawSourceTile(Graphics2D g, int x, int y, int width, int height, String caption,
                                    BufferedImage image, double px, double py, double[] trail) {
            int topOffset = drawCaption(g, x, y, width, caption);
            int availH = Math.max(1, height - topOffset);
            double scale = Math.min(width / (double) image.getWidth(), availH / (double) image.getHeight());
            int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
            int left = x + (width - w) / 2;
            int top = y + topOffset + (availH - h) / 2;
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(image, left, top, w, h, null);
            Shape previousClip = g.getClip();
            g.clipRect(left, top, w, h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(OVERLAY_CYAN);
            drawTargetOverlay(g, left + (px + 0.5) * scale, top + (py + 0.5) * scale, trail, scale);
            g.setClip(previousClip);
        }

        private void drawResidualTile(Graphics2D g, int x, int y, int width, int height, String caption,
                                      FaintMoverReviewAssets.ResidualCube cube,
                                      FaintMoverReviewAssets.ResidualFrame frame, boolean objectCentredMode,
                                      double[] trail) {
            int topOffset = drawCaption(g, x, y, width, caption);
            int availH = Math.max(1, height - topOffset);
            double bound = residualRangeSlider.getValue() / 10.0;
            BufferedImage image = cube.render(frame, objectCentredMode, bound);
            double scale = Math.min(width / (double) image.getWidth(), availH / (double) image.getHeight());
            int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
            int left = x + (width - w) / 2;
            int top = y + topOffset + (availH - h) / 2;
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(image, left, top, w, h, null);

            Shape previousClip = g.getClip();
            g.clipRect(left, top, w, h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(OVERLAY_CYAN);
            double dx = objectCentredMode ? frame.x() - (cube.width() - 1) / 2.0 : 0.0;
            double dy = objectCentredMode ? frame.y() - (cube.height() - 1) / 2.0 : 0.0;
            if (cube.frames().size() >= 2) {
                var first = cube.frames().getFirst();
                var last = cube.frames().getLast();
                double x0 = first.x() + (cube.followsPath() ? first.originX() - frame.originX() : 0) - dx;
                double y0 = first.y() + (cube.followsPath() ? first.originY() - frame.originY() : 0) - dy;
                double x1 = last.x() + (cube.followsPath() ? last.originX() - frame.originX() : 0) - dx;
                double y1 = last.y() + (cube.followsPath() ? last.originY() - frame.originY() : 0) - dy;
                g.setStroke(new BasicStroke(1.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[]{4f, 4f}, 0f));
                g.draw(new java.awt.geom.Line2D.Double(
                        left + (x0 + 0.5) * scale, top + (y0 + 0.5) * scale,
                        left + (x1 + 0.5) * scale, top + (y1 + 0.5) * scale));
            }
            double cx = frame.x() - dx;
            double cy = frame.y() - dy;
            drawTargetOverlay(g, left + (cx + 0.5) * scale, top + (cy + 0.5) * scale, trail, scale);
            g.setClip(previousClip);
        }

        /** Draws two ticks beside a point or, for trailed faint movers, parallel flanking rails matching the exposure trail. */
        private void drawTargetOverlay(Graphics2D g, double cx, double cy, double[] trail, double scale) {
            g.setStroke(new BasicStroke(1.5f));
            if (trail != null) {
                double tlen = Math.hypot(trail[0], trail[1]);
                if (Double.isFinite(tlen) && tlen >= 1.5) {
                    double ux = trail[0] / tlen, uy = trail[1] / tlen;
                    double nx = -uy, ny = ux;
                    double half = 0.5 * tlen * scale;
                    double offset = Math.max(5.5, 3.8 * scale);
                    double cap = Math.max(2.5, 1.5 * scale);
                    for (double side : new double[]{-offset, offset}) {
                        g.draw(new java.awt.geom.Line2D.Double(
                                cx - ux * half + nx * side, cy - uy * half + ny * side,
                                cx + ux * half + nx * side, cy + uy * half + ny * side));
                    }
                    for (double end : new double[]{-half, half}) {
                        double ex = cx + ux * end, ey = cy + uy * end;
                        g.draw(new java.awt.geom.Line2D.Double(
                                ex + nx * (offset - cap), ey + ny * (offset - cap),
                                ex + nx * offset, ey + ny * offset));
                        g.draw(new java.awt.geom.Line2D.Double(
                                ex - nx * (offset - cap), ey - ny * (offset - cap),
                                ex - nx * offset, ey - ny * offset));
                    }
                    return;
                }
            }
            eu.startales.spacepixels.evidence.TickMarks.draw(g, cx, cy, Math.max(1.5, scale));
        }

        private void drawShiftStackTile(Graphics2D g, int x, int y, int width, int height, String caption,
                                        BufferedImage image) {
            int topOffset = drawCaption(g, x, y, width, caption);
            int availH = Math.max(1, height - topOffset);
            double scale = Math.min(width / (double) image.getWidth(), availH / (double) image.getHeight());
            int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
            int left = x + (width - w) / 2;
            int top = y + topOffset + (availH - h) / 2;
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(image, left, top, w, h, null);

            double cx = left + w / 2.0;
            double cy = top + h / 2.0;
            double arm = Math.max(8, 3.5 * scale);
            double inner = Math.max(3, 1.2 * scale);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(OVERLAY_CYAN);
            g.setStroke(new BasicStroke(1.3f));
            g.draw(new java.awt.geom.Line2D.Double(cx - arm, cy, cx - inner, cy));
            g.draw(new java.awt.geom.Line2D.Double(cx + inner, cy, cx + arm, cy));
            g.draw(new java.awt.geom.Line2D.Double(cx, cy - arm, cx, cy - inner));
            g.draw(new java.awt.geom.Line2D.Double(cx, cy + inner, cx, cy + arm));
        }

        private int drawCaption(Graphics2D g, int x, int y, int width, String caption) {
            if (caption == null) return 0;
            Font font = UiStyle.bodyFont().deriveFont(Font.PLAIN, Math.max(10f, UiStyle.bodyFont().getSize2D() - 1f));
            g.setFont(font);
            FontMetrics fm = g.getFontMetrics();
            int textW = fm.stringWidth(caption);
            g.setColor(CAPTION_COLOR);
            g.drawString(caption, x + Math.max(0, (width - textW) / 2), y + fm.getAscent());
            return fm.getHeight() + UiStyle.space(4);
        }
    }
}
