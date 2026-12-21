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

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.board.Cutouts;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.detection.DataQualityAreas;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.platesolve.SessionSolving;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.ItfPlaceCheck;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.mpc.PredictionReach;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.preparation.PreparedFolders;
import eu.startales.spacepixels.preparation.SessionPreparation;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.PathSearch;
import io.github.ppissias.jtransient.execution.CancellationScope;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * The Follow-up planner's <b>Search a session</b> tab: the targeted search ({@link TargetedSearch}) of a later session
 * for the planned object, with its review. The user chooses the session's folder (or its report folder); the tab says
 * what the search would cover, then searches on its own thread. Beyond the targeted search's 3′ it refuses with the
 * command line's words and offers <b>Search the whole ellipse anyway</b>, with the places it would try. The review
 * shows the verdict, the frames stacked along the motion found beside the same stack at the control places, the signal
 * over the searched places, and the object measured in sub-stacks.
 */
final class SessionSearchPanel extends JPanel {
    /** The side of the stacked cut-outs, pixels, and how much they are enlarged. */
    static final int STACK_SIZE = 48, STACK_ZOOM = 3;
    /** The most frames stacked, spread over the path. */
    static final int STACK_FRAMES = 40;
    /** The sub-stacks the object is measured in. */
    static final int SUB_STACKS = 3;
    /** The largest side of the drawn signal map, pixels. */
    static final int MAP_SIDE = 260;

    /** The review of one search, built on the search's thread. */
    record Review(TargetedSearch.Result result, float[][] stack, List<float[][]> controlStacks, BufferedImage map,
                  List<BoardFrames.Along> measured) { }

    private final Supplier<TargetedSearch.Fitted> fit;
    private final Supplier<ObservingSite> site;
    private final String object;
    private final Keeper kept;
    private final Consumer<LinkOutcome> onFitUpdated;
    private final JButton keep = new JButton("Keep as a recovered night…");
    private final JButton retryLink = new JButton("Retry linking");
    private final JButton checkKnown = new JButton("Check known objects and ITF");

    /** Result of linking a kept recovery and refitting the orbit; {@code orbit} may be null when no refit ran. */
    record LinkOutcome(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, java.time.Instant latest,
                       List<FollowUpSkyViews.Observed> observed, String note) {
        LinkOutcome {
            samples = samples == null ? List.of() : List.copyOf(samples);
            observed = observed == null ? List.of() : List.copyOf(observed);
        }
    }

    /** What keeping a find does beyond writing it: links it to the object, refits, and checks known objects near it. */
    interface Keeper {
        /**
         * Links the kept recovery's report folder to the object and refits its orbit; must invoke {@code onComplete}
         * on the event thread with either the outcome (and null error) or null outcome (and non-null error message).
         */
        default void link(File folder, BiConsumer<LinkOutcome, String> onComplete) {
            link(folder);
            onComplete.accept(null, null);
        }

        /** Convenience synchronous hook for callers/tests that do not need async completion or refitting. */
        default void link(File folder) { }

        /** Whether the caller can open and link a saved report track. */
        default boolean canLinkTrack() { return false; }

        /** Opens the linked visits for the object, when the caller owns its report. */
        default void showLinkedVisits() { }

        /** Report label for the last selected measurement used by the active orbit. */
        default String latestObservationSource() { return null; }

        /** Opens the saved source report on the event thread. */
        default void reviewTrack(NightLinks.Ref source) { }

        /** Links a reviewed detection track and refits the active orbit. */
        default void linkTrack(NightLinks.Ref source, BiConsumer<LinkOutcome, String> onComplete) { }

        /** Asks the known-object services about the find and records the answer; on the search thread, may take a minute. */
        RecoveryReport.Info checkKnown(File folder) throws Exception;

        /**
         * How to look the find up in the MPC's Isolated Tracklet File, asking first when its copy must be fetched or is
         * old; on the event thread. Null when the user declines, or the caller cannot: the find then stays unchecked,
         * which the export warns about.
         */
        default ItfCheck itfCheck() { return null; }
    }

    /** Looks a kept find up in the Isolated Tracklet File and records the answer; on the search thread, takes a few seconds. */
    @FunctionalInterface
    interface ItfCheck {
        RecoveryReport.Info check(File folder, Consumer<String> progress) throws Exception;
    }
    private final ExecutorService searcher = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "SpacePixels session search");
        thread.setDaemon(true);
        return thread;
    });
    private final JLabel folderLabel = new JLabel("No session chosen.");
    private final JLabel planLabel = new JLabel(" ");
    private final JButton choose = new JButton("Choose session…");
    private final JButton search = new JButton("Run targeted search");
    private final JButton wide = new JButton("Search the whole ellipse anyway");
    private final JButton cancel = new JButton("Stop");
    private final Supplier<AppConfig> config;
    private final DoubleSupplier cloudSpread;
    private final JButton prepareButton = new JButton("Prepare and search");
    private final JComboBox<PlateSolveService.Solver> solverChoice = new JComboBox<>();
    private final JLabel solverLabel = new JLabel("Solver:");
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JLabel progressLabel = new JLabel(" ");
    private final JPanel progressRow;
    /** Current preparation step text and start time, so long waits (Siril, online plate solve, Gaia) show live seconds. */
    private String progressBase = "";
    private long progressStepStarted;
    private final Timer progressClock = new Timer(1000, e -> refreshProgressText());
    /** The folder that the prepare button works on, and whether its images still need preparing (else only solving). */
    private File toPrepare;
    private boolean needsPreparation;
    /** Whether the work running is the preparation, whose progress is shown. */
    private boolean preparing;
    /** Whether the search starts once the session opened after preparation is planned. */
    private boolean searchAfterOpen;
    /** Note carried from preparation (e.g. a failed Gaia fetch) into the search review that follows it. */
    private String prepNote;
    /** Asks the preparation's questions (Siril path and inline progress sink); the window's dialogs, or another answerer in tests. */
    BiFunction<String, BiConsumer<Integer, String>, eu.startales.spacepixels.fits.FitsImportInteraction> interactions =
            (siril, progress) -> new GuiFitsImportInteraction(siril, this, progress);

    /** Seam for plate solving one frame, defaulting to {@link SessionSolving#solveOne}. */
    @FunctionalInterface
    interface SolveStep {
        SessionSolving.Solved solve(FitsFileInformation[] files, AppConfig config, List<PlateSolveService.Solver> solvers,
                                    Consumer<String> log, BooleanSupplier cancelled, List<String> attempts) throws InterruptedException;
    }

    /** Seam for fetching Gaia and fitting the plate correction, defaulting to {@link SessionSolving#checkAgainstGaia}. */
    @FunctionalInterface
    interface GaiaStep {
        SessionSolving.GaiaCheck check(File prepared, FitsFileInformation[] files, AppConfig config, Consumer<String> log) throws Exception;
    }

    /** Seam for running the targeted search on the worker thread, defaulting to {@link TargetedSearch#search}. */
    @FunctionalInterface
    interface SearchStep {
        TargetedSearch.Result search(TargetedSearch.SessionPath onPath, TargetedSearch.Plan chosen, double cloudSpread) throws Exception;
    }

    SolveStep solveStep = SessionSolving::solveOne;
    GaiaStep gaiaStep = SessionSolving::checkAgainstGaia;
    SearchStep searchStep = TargetedSearch::search;

    private final JLabel verdictLabel = new JLabel(" ");
    private final JPanel pictures = new WrappingControlsPanel(UiStyle.space(8), UiStyle.space(4));
    private final JLabel measuredLabel = new JLabel(" ");
    private final JLabel stage = new JLabel("Choose a session");
    private final JLabel reportStatus = new JLabel(" ");
    private final JLabel trackDetails = new JLabel(" ");
    private final JLabel sessionDetails = new JLabel(" ");
    private final JButton showOnTimeline = new JButton("Show on timeline");
    private Instant sessionMidpoint;
    private final JComboBox<String> reports = new JComboBox<>();
    private final JComboBox<SessionReportEvidence.Track> tracks = new JComboBox<>();
    private final JButton reviewTrack = new JButton("Review track");
    private final JButton linkTrack = new JButton("Link this track…");
    private List<File> availableReports = List.of();
    private File selectedReport;
    private boolean fillingReports;
    private boolean selectingReport;
    private NightLinks.Ref linkedTrack;

    private File prepared;
    private TargetedSearch.SessionPath path;
    private TargetedSearch.Plan plan;
    private TargetedSearch.Plan widePlan;
    private Review review;
    private File keptFolder;
    private String keptText;
    private RecoveryReport.Info knownInfo;
    private boolean linking;
    private boolean linkFailed;
    private boolean runningCanStop;
    private boolean fitAvailable = true;
    private volatile AtomicBoolean running;
    private volatile Future<?> currentTask;
    private volatile AtomicBoolean taskStarted;

    /**
     * @param fit    the orbit and ensemble searched for (asked for when a session is chosen)
     * @param site   the site the predictions are seen from when the session's frames do not give one
     * @param object the object as the user knows it, written into a kept recovery
     * @param kept   links a kept recovery to the object and checks the known objects near it; null when a find cannot
     *               be kept here (a trial orbit)
     * @param config the application settings (Siril, the solvers, Gaia), for preparing and solving a few frames here;
     *               null when the tab cannot prepare frames
     */
    SessionSearchPanel(Supplier<TargetedSearch.Fitted> fit, Supplier<ObservingSite> site, String object, Keeper kept,
                       Supplier<AppConfig> config) {
        this(fit, site, object, kept, config, null, SessionSearchPanel::savedProfileCloudSpread);
    }

    /** As {@link #SessionSearchPanel(Supplier, Supplier, String, Keeper, Supplier)}, notifying {@code onFitUpdated} when a linked recovery refits the orbit. */
    SessionSearchPanel(Supplier<TargetedSearch.Fitted> fit, Supplier<ObservingSite> site, String object, Keeper kept,
                       Supplier<AppConfig> config, Consumer<LinkOutcome> onFitUpdated) {
        this(fit, site, object, kept, config, onFitUpdated, SessionSearchPanel::savedProfileCloudSpread);
    }

    /**
     * As {@link #SessionSearchPanel(Supplier, Supplier, String, Keeper, Supplier, Consumer)}, reading the effective
     * {@code faintMoverCloudSpread} threshold from {@code cloudSpread} on the EDT when a search starts.
     */
    SessionSearchPanel(Supplier<TargetedSearch.Fitted> fit, Supplier<ObservingSite> site, String object, Keeper kept,
                       Supplier<AppConfig> config, Consumer<LinkOutcome> onFitUpdated, DoubleSupplier cloudSpread) {
        super(new BorderLayout());
        this.config = config;
        this.cloudSpread = cloudSpread == null ? SessionSearchPanel::savedProfileCloudSpread : cloudSpread;
        this.onFitUpdated = onFitUpdated;
        prepareButton.setToolTipText("Prepare the frames here as for detection, plate-solve one frame, check the solution against "
                + "Gaia stars, then search; the main window's session is not changed");
        prepareButton.addActionListener(e -> prepareAndSearch());
        solverChoice.setToolTipText("The plate solver for one frame; set them up on the Astrometry Config tab");
        solverChoice.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, value instanceof PlateSolveService.Solver s ? SessionSolving.title(s) : value,
                        index, selected, focus);
            }
        });
        progressBar.setStringPainted(true);
        progressBar.setPreferredSize(new Dimension(UiStyle.space(260), progressBar.getPreferredSize().height));
        progressRow = row(progressBar, progressLabel);
        this.fit = fit;
        this.site = site;
        this.object = object;
        this.kept = kept;
        keep.setToolTipText("Keep this find as a small recovery report beside the session, link it to the object and fit its orbit again");
        keep.addActionListener(e -> keepFind());
        retryLink.setToolTipText("Link the kept recovery report to the object and refit its orbit");
        retryLink.addActionListener(e -> retryLinking());
        checkKnown.setToolTipText("Ask JPL and SkyBoT which known objects lie near the find, which the export needs, and look for a "
                + "tracklet of that night in the MPC's Isolated Tracklet File");
        checkKnown.addActionListener(e -> checkKnownObjects());
        setBorder(BorderFactory.createEmptyBorder(UiStyle.space(8), UiStyle.space(8), UiStyle.space(8), UiStyle.space(8)));
        choose.setToolTipText("A session's folder of prepared, plate-solved frames, or a report folder (detections_…) in it");
        choose.addActionListener(e -> chooseFolder());
        search.setToolTipText("Search the frames along the prediction over its 3σ uncertainty ellipse");
        search.addActionListener(e -> runSearch(plan));
        wide.setToolTipText("Search the whole ellipse beyond 3′, where it lies on the frames: slower, and only a brighter object stands out");
        wide.addActionListener(e -> runSearch(widePlan));
        cancel.setToolTipText("Stop the preparation, search or known-object check");
        cancel.addActionListener(e -> {
            stopRunning();
            if (preparing) progressLabel.setText("Stopping…");
        });
        planLabel.setVerticalAlignment(SwingConstants.TOP);
        verdictLabel.setVerticalAlignment(SwingConstants.TOP);
        measuredLabel.setVerticalAlignment(SwingConstants.TOP);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(left(new JLabel("<html><div style='width:" + UiStyle.space(640) + "px'>Search a later session for this object along its prediction, also when it was not "
                + "detected there: a few frames, or an object too faint to be detected on its own. The session's frames "
                + "must be prepared and plate-solved, as for detection.</div></html>")));
        top.add(left(row(choose, folderLabel)));
        top.add(left(row(sessionDetails, showOnTimeline)));
        top.add(left(row(reports)));
        top.add(left(reportStatus));
        top.add(left(row(tracks, reviewTrack, linkTrack)));
        top.add(left(trackDetails));
        top.add(left(row(stage, cancel)));
        top.add(left(planLabel));
        top.add(left(row(prepareButton, solverLabel, solverChoice)));
        top.add(left(progressRow));
        top.add(left(row(search, wide)));
        top.add(Box.createVerticalStrut(UiStyle.space(6)));
        top.add(left(verdictLabel));
        top.add(left(row(keep, retryLink, checkKnown)));

        // The review keeps its own height: the space left over stays below it.
        JPanel body = new JPanel(new BorderLayout());
        body.add(pictures, BorderLayout.NORTH);
        body.add(measuredLabel, BorderLayout.CENTER);
        JPanel holder = new WidthTrackingPanel();
        holder.add(top, BorderLayout.NORTH);
        holder.add(body, BorderLayout.CENTER);

        JScrollPane scroll = new JScrollPane(holder);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);
        reports.setPrototypeDisplayValue("detections_00000000_000000");
        reports.setToolTipText("Detection report and its exposure set");
        reports.addActionListener(e -> {
            if (fillingReports || reports.getSelectedIndex() < 0) return;
            selectingReport = true;
            try {
                open(availableReports.get(reports.getSelectedIndex()));
            } finally {
                selectingReport = false;
            }
        });
        tracks.setPreferredSize(new Dimension(UiStyle.space(260), tracks.getPreferredSize().height));
        tracks.addActionListener(e -> showTrackEvidence());
        tracks.setToolTipText("The session's tracks near the prediction; choose one to see how well it matches");
        reviewTrack.setToolTipText("Open the chosen track in its report's Asteroids & Comets window");
        linkTrack.setToolTipText("Link the chosen track to this object as another night and fit the orbit again");
        showOnTimeline.setToolTipText("Show the session's middle time on the planner's time line, in the field chart");
        reviewTrack.addActionListener(e -> {
            var track = (SessionReportEvidence.Track) tracks.getSelectedItem();
            if (track != null && kept != null) kept.reviewTrack(track.source());
        });
        linkTrack.addActionListener(e -> linkSelectedTrack());
        showState();
    }

    private static JComponent left(JComponent component) {
        component.setAlignmentX(LEFT_ALIGNMENT);
        return component;
    }

    private static JPanel row(JComponent... components) {
        JPanel row = new WrappingControlsPanel(UiStyle.space(4), UiStyle.space(2));
        for (JComponent component : components) row.add(component);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    /** Stops the running task, cancelling any blocking solve, network or preparation work. */
    private void stopRunning() {
        AtomicBoolean current = running;
        if (current != null) current.set(true);
        Future<?> task = currentTask;
        AtomicBoolean started = taskStarted;
        // A queued task still has to enter its completion path to release the controls.
        if (task != null && started != null && started.get()) task.cancel(true);
    }

    /** Stops the search thread; the planner calls this when it closes. */
    void close() {
        progressClock.stop();
        stopRunning();
        searcher.shutdownNow();
    }

    private void chooseFolder() {
        JFileChooser chooser = WindowSizing.fileChooser(prepared != null ? prepared.getParentFile() : null);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Choose the session folder to search (or a report folder in it)");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        open(chooser.getSelectedFile());
    }

    /** Keeps completed review evidence visible when a changed set of links requires a new orbit. */
    void fitAvailable(boolean available) {
        fitAvailable = available;
        plan = null;
        widePlan = null;
        if (path != null) planLabel.setText("Choose the session again to plan a search with the updated orbit.");
        showState();
    }

    /** Connects the session midpoint to the planner's UTC cursor. */
    void onShowOnTimeline(Consumer<Instant> showTime) {
        showOnTimeline.addActionListener(e -> { if (sessionMidpoint != null) showTime.accept(sessionMidpoint); });
    }

    /** The prepared frames of a chosen folder: a session folder, its prepared folder, or a report folder in it; null for none. */
    static File preparedFolder(File chosen) {
        if (chosen == null) return null;
        File folder = chosen.getName().startsWith("detections_") && chosen.getParentFile() != null ? chosen.getParentFile() : chosen;
        File found = PreparedFolders.latest(folder);
        if (found == null && folder.getParentFile() != null && folder.getName().startsWith("prepared_")) found = PreparedFolders.latest(folder.getParentFile());
        return found;
    }

    /** How many FITS or XISF images lie directly in a folder. */
    static int images(File folder) {
        File[] files = folder == null ? null : folder.listFiles((dir, name) -> {
            String n = name.toLowerCase(java.util.Locale.ROOT);
            return n.endsWith(".fit") || n.endsWith(".fits") || n.endsWith(".fts") || n.endsWith(".fz") || n.endsWith(".xisf");
        });
        return files == null ? 0 : files.length;
    }

    /** Opens a session: finds where the orbit falls in its frames and what the search would cover, on the search thread. */
    void open(File chosen) {
        open(chosen, null);
    }

    private void open(File chosen, String carriedNote) {
        File explicit = chosen.getName().startsWith("detections_") && new File(chosen, "report-data.json").isFile() ? chosen : null;
        File frames = explicit == null ? preparedFolder(chosen) : chosen.getAbsoluteFile().getParentFile();
        List<File> previousOptions = selectingReport ? availableReports : List.of();
        clearResult();
        linkedTrack = null;
        replaceReports(List.of(), null);
        tracks.removeAllItems();
        reportStatus.setText(" ");
        sessionDetails.setText(" ");
        sessionMidpoint = null;
        prepNote = carriedNote;
        path = null;
        plan = null;
        widePlan = null;
        prepared = frames;
        toPrepare = null;
        preparing = false;
        folderLabel.setText(chosen.getName());
        if (frames == null) {
            int images = images(chosen);
            if (images > 0 && config != null) {
                toPrepare = chosen;
                needsPreparation = true;
                fillSolvers();
            }
            planLabel.setText("<html><div style='width:" + UiStyle.space(640) + "px'>" + (images == 0
                    ? "No prepared frames in " + escape(chosen.getName()) + ": prepare the session first, as for detection."
                    : escape(chosen.getName()) + " holds " + images + (images == 1 ? " image" : " images") + " that are not prepared yet. "
                    + "A few frames are enough, and no detection is needed. " + (config != null
                    ? "<b>Prepare and search</b> prepares them here as for detection, plate-solves one frame with the solver "
                    + "chosen, checks the solution against Gaia stars, then searches. The main window's session is not changed. "
                    + "Exposures that still need calibration go through <b>Prepare Frames…</b> in the main window first."
                    : "Import them in the main window and plate-solve one frame there, then choose this folder here again.")
                    + " On the command line: <code>prepare</code>, <code>solve</code>, then <code>recover --session</code>.") + "</div></html>");
            showState();
            return;
        }
        TargetedSearch.Fitted fitted = fit.get();
        ObservingSite fallback = site.get();
        planLabel.setText("Finding the object's path in the frames…");
        run("Checking session and report…", token -> {
            var options = previousOptions.isEmpty() ? reportOptions(frames) : previousOptions;
            File source = explicit != null ? explicit : options.isEmpty() ? null : options.getFirst();
            TargetedSearch.SessionPath foundPath;
            String reportProblem = null;
            SessionReportEvidence evidence = null;
            if (source == null) {
                foundPath = TargetedSearch.path(fitted, frames, null, null, null, fallback);
            } else {
                try {
                    var report = ReportedObjects.load(source);
                    foundPath = TargetedSearch.path(fitted, report, fallback);
                } catch (IOException unreadable) {
                    foundPath = explicit == null ? TargetedSearch.path(fitted, frames, null, null, null, fallback) : null;
                    reportProblem = "Cannot read the report's exposures: " + unreadable.getMessage();
                }
                if (foundPath != null && reportProblem == null) {
                    try {
                        evidence = SessionReportEvidence.load(source, fitted, foundPath.site());
                    } catch (InterruptedException | CancellationException stopped) {
                        throw stopped;
                    } catch (Exception unreadable) {
                        reportProblem = "Saved astrometry unavailable: " + unreadable.getMessage();
                    }
                }
            }
            var onPath = foundPath;
            var reportEvidence = evidence;
            var problem = reportProblem;
            boolean corrected = PlateSolutionCorrection.load(frames) != null;
            if (onPath == null) {
                return (Runnable) () -> {
                    showSessionEvidence(options, source, reportEvidence, problem, null, corrected);
                    searchAfterOpen = false;
                    if (problem != null) {
                        planLabel.setText("Choose the prepared session to search its available frames.");
                        return;
                    }
                    if (config != null) {
                        toPrepare = frames;
                        needsPreparation = false;
                        fillSolvers();
                    }
                    planLabel.setText("<html>" + escape(frames.getName()) + " has no plate solution: " + (config != null
                            ? "<b>Solve and search</b> plate-solves one frame here, checks it against Gaia stars, then searches."
                            : "solve the session first.") + "</html>");
                };
            }
            var standard = TargetedSearch.plan(onPath, fitted, null, false);
            var beyond = standard.refusal() != null && standard.uncertaintyArcsec() > PredictionReach.SEARCHABLE_ARCSEC
                    ? TargetedSearch.plan(onPath, fitted, null, true) : null;
            return () -> {
                showSessionEvidence(options, source, reportEvidence, problem, onPath, corrected);
                path = onPath;
                plan = standard;
                widePlan = beyond != null && beyond.refusal() == null ? beyond : null;
                planLabel.setText(describe(onPath, standard, beyond));
                if (searchAfterOpen) {
                    searchAfterOpen = false;
                    if (standard.refusal() == null) {
                        SwingUtilities.invokeLater(() -> runSearch(plan));
                    } else if (prepNote != null) {
                        verdictLabel.setText("<html>" + escape(prepNote) + "</html>");
                    }
                } else if (prepNote != null) {
                    verdictLabel.setText("<html>" + escape(prepNote) + "</html>");
                }
            };
        });
    }

    /** Lists completed detection reports next to the prepared exposures, newest name first. */
    private static List<File> reportOptions(File frames) {
        File[] children = frames.listFiles(f -> f.getName().startsWith("detections_") && new File(f, "report-data.json").isFile());
        return children == null ? List.of() : java.util.Arrays.stream(children)
                .sorted(java.util.Comparator.comparing(File::getName).reversed()).toList();
    }

    /** Installs the current report choices without triggering another open. */
    private void replaceReports(List<File> options, File source) {
        availableReports = options;
        selectedReport = source;
        fillingReports = true;
        reports.setModel(new DefaultComboBoxModel<>(options.stream().map(File::getName).toArray(String[]::new)));
        if (source != null) {
            for (int i = 0; i < options.size(); i++) {
                if (options.get(i).getAbsoluteFile().equals(source.getAbsoluteFile())) reports.setSelectedIndex(i);
            }
        }
        fillingReports = false;
    }

    /** Shows provenance and report tracks for the exposures used by this search. */
    private void showSessionEvidence(List<File> options, File source, SessionReportEvidence evidence, String problem,
                                     TargetedSearch.SessionPath session, boolean corrected) {
        replaceReports(options, source);
        if (session != null) {
            var starts = java.util.Arrays.stream(session.files()).filter(f -> f.getObservationTimestamp() > 0)
                    .mapToLong(f -> f.getObservationTimestamp() + f.getExposureDurationMillis() / 2).summaryStatistics();
            String range = starts.getCount() == 0 ? "Exposure times unavailable"
                    : Instant.ofEpochMilli(starts.getMin()) + " to " + Instant.ofEpochMilli(starts.getMax());
            sessionMidpoint = starts.getCount() == 0 ? null
                    : Instant.ofEpochMilli(starts.getMin() + (starts.getMax() - starts.getMin()) / 2);
            sessionDetails.setText("<html>" + range + " · " + (session.site() == null ? "Geocentric" : escape(session.site().source()))
                    + "<br>Plate solved · " + (corrected ? "Saved Gaia correction" : "Gaia correction unavailable") + "</html>");
        }
        reportStatus.setText("<html>" + (problem != null ? escape(problem) : source == null ? "No detection report available"
                : evidence == null ? "Selected report · Astrometry unavailable"
                : (evidence.measuredTracks() == 0 ? "No usable measured astrometry in "
                : evidence.tracks().isEmpty() ? "No matching measured track in " : "Existing detections in ")
                + escape(source.getName()) + "<br>" + escape(evidence.catalogue())
                + (evidence.ambiguous() ? "<br><b>" + evidence.agreeing() + " tracks agree with the orbit.</b> "
                + "It cannot tell them apart: review each, and prefer the one closest in σ only with other evidence." : ""))
                + "</html>");
        tracks.setModel(new DefaultComboBoxModel<>(evidence == null ? new SessionReportEvidence.Track[0]
                : evidence.tracks().toArray(SessionReportEvidence.Track[]::new)));
        showTrackEvidence();
    }

    /** Describes the selected track and its comparison with an available targeted result. */
    private void showTrackEvidence() {
        var track = (SessionReportEvidence.Track) tracks.getSelectedItem();
        if (track == null) {
            trackDetails.setText(" ");
        } else {
            String comparison = track.comparison(path, review == null ? null : review.result());
            trackDetails.setText("<html>" + escape(track.details()) + "<br>" + escape(track.catalogue())
                    + (comparison.isEmpty() ? "" : "<br>" + escape(comparison)) + "</html>");
        }
        showState();
    }

    /** Explicitly links a selected report track, using the same refit callback as a targeted recovery. */
    private void linkSelectedTrack() {
        var track = (SessionReportEvidence.Track) tracks.getSelectedItem();
        if (track == null || kept == null || linking || running != null) return;
        if (JOptionPane.showConfirmDialog(this, "Use measurements from " + track.source().objectId() + " in "
                + track.source().folder().getName() + "?", "Link this track", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        linking = true;
        showState();
        kept.linkTrack(track.source(), (outcome, error) -> {
            linking = false;
            if (error == null) {
                linkedTrack = track.source();
                verdictLabel.setText("Track linked." + (outcome != null && outcome.note() != null ? " " + outcome.note() : ""));
                if (outcome != null && onFitUpdated != null) onFitUpdated.accept(outcome);
            } else {
                verdictLabel.setText("Track could not be linked: " + error);
            }
            showState();
        });
    }

    /** What the search would cover, or why it does not search; beyond 3′, what searching anyway means. */
    static String describe(TargetedSearch.SessionPath onPath, TargetedSearch.Plan standard, TargetedSearch.Plan beyond) {
        StringBuilder s = new StringBuilder("<html>");
        s.append(onPath.frames().size()).append(onPath.frames().size() == 1 ? " frame" : " frames").append(" on the predicted path");
        if (onPath.excluded() > 0) s.append(" (").append(onPath.excluded()).append(onPath.excluded() == 1 ? " frame" : " frames")
                .append(" you excluded left out)");
        if (Double.isFinite(standard.uncertaintyArcsec())) {
            s.append(String.format(Locale.ROOT, "; the prediction is uncertain by ±%s (3σ).<br>", TargetedSearch.arc(standard.uncertaintyArcsec())));
        } else {
            s.append("; sky uncertainty unavailable.<br>");
        }
        if (standard.refusal() == null) {
            s.append("Searches ").append(area(standard)).append(".</html>");
            return s.toString();
        }
        s.append(escape(capitalised(standard.refusal()))).append(".");
        if (beyond != null && beyond.refusal() == null) {
            s.append("<br><b>Search the whole ellipse anyway</b> tries ").append(area(beyond))
                    .append(", cut to the frames: with that many more places tried the noise peaks are higher, so only a brighter "
                            + "object stands out, and it takes longer.");
        } else if (beyond != null) {
            s.append("<br>").append(escape(capitalised(beyond.refusal()))).append(".");
        }
        return s.append("</html>").toString();
    }

    private static String area(TargetedSearch.Plan plan) {
        var a = plan.area();
        return String.format(Locale.ROOT, "an ellipse of ±%s × ±%s, %s, %,d places", TargetedSearch.arc(a.semiMajorArcsec()),
                TargetedSearch.arc(a.semiMinorArcsec()), plan.motions().size() == 1 ? "one motion"
                        : plan.motions().size() + " motions (the possible orbits move apart during the session)", plan.offsets());
    }

    private static String capitalised(String verdict) {
        return verdict.isEmpty() ? verdict : Character.toUpperCase(verdict.charAt(0)) + verdict.substring(1);
    }

    /**
     * Reads {@code faintMoverCloudSpread} from the user's saved detection profile
     * ({@code ~/spacepixels_detection_profile.json}), falling back to {@link DetectionConfig}'s default if absent
     * or unreadable.
     */
    static double savedProfileCloudSpread() {
        double fallback = new DetectionConfig().faintMoverCloudSpread;
        File file = new File(System.getProperty("user.home", ""), SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
        if (!file.isFile()) return fallback;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            double value = SpacePixelsDetectionProfileIO.load(reader).getDetectionConfig().faintMoverCloudSpread;
            return Double.isFinite(value) ? value : fallback;
        } catch (Exception unreadable) {
            return fallback;
        }
    }

    private void runSearch(TargetedSearch.Plan chosen) {
        if (path == null || chosen == null || chosen.refusal() != null) return;
        clearResult();
        TargetedSearch.SessionPath onPath = path;
        File frames = prepared;
        verdictLabel.setText(String.format(Locale.ROOT, "Searching %,d places in %d frames…", chosen.offsets(), onPath.frames().size()));
        double configured = cloudSpread.getAsDouble();
        double admittedCloudSpread = Double.isFinite(configured) ? configured : new DetectionConfig().faintMoverCloudSpread;
        run("Searching recorded frames…", token -> {
            var result = searchStep.search(onPath, chosen, admittedCloudSpread);
            Review built = review(onPath, frames, result);
            return () -> showReview(built);
        });
    }

    /** The stacks, the signal map and the sub-stack measurements of a search. */
    static Review review(TargetedSearch.SessionPath onPath, File frames, TargetedSearch.Result result) throws Exception {
        if (result.snr() == null) return new Review(result, null, List.of(), null, List.of());
        List<Integer> used = spread(onPath.frames().size(), STACK_FRAMES);
        List<File> files = new ArrayList<>();
        for (int i : used) files.add(new File(onPath.frames().get(i).file().getFilePath()));
        float[][] stack = Cutouts.stack(files, centres(used, result::at), STACK_SIZE);
        List<float[][]> controls = new ArrayList<>();
        for (List<double[]> controlPath : result.controlPaths()) {
            CancellationScope.check();
            controls.add(Cutouts.stack(files, centres(used, controlPath::get), STACK_SIZE));
        }
        BufferedImage map = mapImage(result);
        List<BoardFrames.Along> measured = List.of();
        if (result.located()) {
            List<Board.StackFrame> along = new ArrayList<>();
            for (int i : used) {
                double[] q = result.at(i);
                along.add(new Board.StackFrame(onPath.frames().get(i).file().getFileName(), q[0], q[1]));
            }
            measured = BoardFrames.measureAlong(frames, along, SUB_STACKS);
        }
        return new Review(result, stack, controls, map, measured);
    }

    private static List<Integer> spread(int n, int most) {
        int take = Math.min(most, n);
        List<Integer> used = new ArrayList<>();
        for (int i = 0; i < take; i++) used.add(take == 1 ? n / 2 : (int) Math.round(i * (n - 1.0) / (take - 1)));
        return used;
    }

    private static List<int[]> centres(List<Integer> used, java.util.function.IntFunction<double[]> at) {
        List<int[]> centres = new ArrayList<>();
        for (int i : used) {
            double[] q = at.apply(i);
            centres.add(new int[]{(int) Math.round(q[0]), (int) Math.round(q[1])});
        }
        return centres;
    }

    /**
     * The signal over the searched places, as positions in the middle frame: black at 0 or below, white at the found
     * place's signal-to-noise; reduced by taking the largest value of each block when larger than {@value #MAP_SIDE} px,
     * and with the found place circled. Null when the search kept no map.
     */
    static BufferedImage mapImage(TargetedSearch.Result result) {
        PathSearch.SignalMap map = result.search() == null ? null : result.search().map();
        if (map == null || result.search().path() == null) return null;
        int block = (int) Math.max(1, Math.ceil(Math.max(map.width(), map.height()) / (double) MAP_SIDE));
        int w = (map.width() + block - 1) / block, h = (map.height() + block - 1) / block;
        double top = Math.max(5, result.snr());
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int by = 0; by < h; by++) for (int bx = 0; bx < w; bx++) {
            float most = Float.NaN;
            for (int y = by * block; y < Math.min(map.height(), (by + 1) * block); y++) {
                for (int x = bx * block; x < Math.min(map.width(), (bx + 1) * block); x++) {
                    float v = map.snr()[y * map.width() + x];
                    if (!Float.isNaN(v) && (Float.isNaN(most) || v > most)) most = v;
                }
            }
            int rgb;
            if (Float.isNaN(most)) rgb = 0x202838;
            else {
                int g = (int) Math.round(255 * Math.max(0, Math.min(1, most / top)));
                rgb = (g << 16) | (g << 8) | g;
            }
            // FITS rows go up: the first row at the bottom, as the stacks are drawn.
            image.setRGB(bx, h - 1 - by, rgb);
        }
        var probe = result.search().path();
        double cx = (probe.dx() - map.minDx()) / block, cy = h - 1 - (probe.dy() - map.minDy()) / block;
        BufferedImage enlarged = scaled(image, Math.max(1, MAP_SIDE / Math.max(w, h)));
        double zoom = enlarged.getWidth() / (double) w;
        // A margin, so that a place found at the region's edge keeps its whole circle.
        int margin = 10;
        BufferedImage shown = new BufferedImage(enlarged.getWidth() + 2 * margin, enlarged.getHeight() + 2 * margin, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = shown.createGraphics();
        g.setColor(new Color(0x202838));
        g.fillRect(0, 0, shown.getWidth(), shown.getHeight());
        g.drawImage(enlarged, margin, margin, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(result.located() ? new Color(80, 220, 120) : new Color(230, 160, 60));
        g.setStroke(new BasicStroke(1.5f));
        g.draw(new Ellipse2D.Double(margin + (cx + 0.5) * zoom - 8, margin + (cy + 0.5) * zoom - 8, 16, 16));
        g.dispose();
        return shown;
    }

    private static BufferedImage scaled(BufferedImage image, int zoom) {
        if (zoom <= 1) return image;
        BufferedImage out = new BufferedImage(image.getWidth() * zoom, image.getHeight() * zoom, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(image, 0, 0, out.getWidth(), out.getHeight(), null);
        g.dispose();
        return out;
    }

    private void showReview(Review built) {
        review = built;
        keptFolder = null;
        knownInfo = null;
        var r = built.result();
        String html = verdictHtml(r);
        if (prepNote != null) html = html.replace("</html>", "<br>" + escape(prepNote) + "</html>");
        verdictLabel.setText(html);
        pictures.removeAll();
        if (built.stack() != null) {
            var stretch = Cutouts.Levels.of(built.stack());
            pictures.add(picture(Cutouts.render(built.stack(), stretch, Cutouts.Stretch.FIXED), STACK_ZOOM,
                    r.snr() == null ? "Along the motion found" : String.format(Locale.ROOT, "Target stack (S/N %.1f)", r.snr())));
            var order = java.util.stream.IntStream.range(0, built.controlStacks().size()).boxed()
                    .sorted(java.util.Comparator.comparingDouble((Integer k) -> r.controlSnr().get(k)).reversed()).toList();
            for (int k : order) {
                pictures.add(picture(Cutouts.render(built.controlStacks().get(k), stretch, Cutouts.Stretch.FIXED), STACK_ZOOM,
                        String.format(Locale.ROOT, "Control %d (%.1f)", k + 1, r.controlSnr().get(k))));
            }
        }
        if (built.map() != null) pictures.add(picture(built.map(), 1, "Signal over the searched places"));
        measuredLabel.setText(measuredHtml(built.measured()));
        showTrackEvidence();
        pictures.revalidate();
        pictures.repaint();
    }

    /** The verdict in words, with the signal, the comparison and the offset from the prediction. */
    static String verdictHtml(TargetedSearch.Result r) {
        StringBuilder s = new StringBuilder("<html>");
        if (r.snr() == null) return s.append(escape(capitalised(r.verdict()))).append(".</html>").toString();
        String word = TargetedSearch.FOUND.equals(r.verdict()) ? "<b>Found</b>" : TargetedSearch.POSSIBLE.equals(r.verdict())
                ? "<b>Possibly found</b>" : "<b>Not found</b>";
        s.append(word).append(String.format(Locale.ROOT, ": signal-to-noise %.1f at the best place, %s from the prediction",
                r.snr(), TargetedSearch.arc(r.offsetArcsec())));
        if (r.beyondLimit()) s.append(", searching the whole ellipse beyond 3′");
        s.append(".<br>");
        if (r.controlSnr().isEmpty()) {
            s.append("No control place could be measured, so this is at most a possible find.");
        } else {
            double most = r.controlMax();
            s.append(String.format(Locale.ROOT, "The same search %s reaches at most %.1f; found needs 5 and 2 above it, possible 4 and 1 above.",
                    TargetedSearch.CONTROLS_IN_REGION.equals(r.controls()) ? "elsewhere in the searched region (no control place fits beside it)"
                            : "at " + r.controlSnr().size() + (r.controlSnr().size() == 1 ? " control place" : " control places") + " beside the region",
                    most));
        }
        if (TargetedSearch.POSSIBLE.equals(r.verdict())) s.append("<br>More frames are needed to confirm it; a possible find is not kept.");
        if (TargetedSearch.NOT_FOUND.equals(r.verdict())) s.append("<br>The picture shows the best place, which is noise.");
        return s.append(String.format(Locale.ROOT, "<br>%d frames, star width %.1f px, %,d places tried over %s.",
                r.framesOnPath(), r.starWidthPixels(), r.offsets(), r.motions() == 1 ? "one motion" : r.motions() + " motions")).append("</html>").toString();
    }

    private static String measuredHtml(List<BoardFrames.Along> measured) {
        if (measured.isEmpty()) return " ";
        StringBuilder s = new StringBuilder("<html><b>Sub-stacks along the motion</b><br>");
        int clear = 0;
        for (var a : measured) {
            s.append(String.format(Locale.ROOT, "%s (%d %s): %s<br>", escape(a.frame()), a.frames(), a.frames() == 1 ? "frame" : "frames", a.centroid()
                    ? String.format(Locale.ROOT, "x %.1f, y %.1f, signal-to-noise %.1f", a.x(), a.y(), a.snr())
                    : "no clear centroid"));
            if (a.centroid() && a.snr() >= 5) clear++;
        }
        s.append(clear >= 2 ? "Two or more sub-stacks show the object clearly."
                : "Fewer than two sub-stacks show the object clearly at signal-to-noise 5.");
        return s.append("</html>").toString();
    }

    private static JComponent picture(BufferedImage image, int zoom, String caption) {
        BufferedImage shown = scaled(image, zoom);
        JLabel label = new JLabel(caption, new ImageIcon(shown), SwingConstants.CENTER);
        label.setHorizontalTextPosition(SwingConstants.CENTER);
        label.setVerticalTextPosition(SwingConstants.BOTTOM);
        return label;
    }

    /**
     * After the user agrees, writes the found night as a recovery report beside the session's frames, then hands it to
     * be linked. A possible find is not kept.
     */
    private void keepFind() {
        Review current = review;
        if (current == null || !TargetedSearch.FOUND.equals(current.result().verdict()) || kept == null) return;
        FitsFileInformation[] files = path == null ? null : path.files();
        List<RecoveryReport.SubStack> measured = current.measured().stream()
                .map(a -> RecoveryReport.SubStack.fromAlong(a, files)).toList();
        long clear = measured.stream().filter(m -> m.centroid() && m.snr() >= RecoveryReport.EXPORT_SNR).count();
        String export = clear >= RecoveryReport.EXPORT_SUB_STACKS
                ? "Its " + clear + " clear sub-stacks are kept as its places. It can be sent to the MPC once checked against the "
                + "known objects near it, which is asked next, with the tracklets of that night the MPC already has."
                : "It is seen clearly only in the whole stack, so its place at the middle frame is kept: it refines the orbit but "
                + "is not sent to the MPC.";
        String text = "<html><div style='width:" + UiStyle.space(420) + "px'>Keep this find of " + escape(object) + " as a recovered night? "
                + "A small recovery report is written beside the session's frames, holding only this object; existing reports "
                + "are not changed. It is linked to " + escape(object) + " and the orbit is fitted again.<br><br>" + export
                + "<br><br>Keep it only when the stack shows the object clearly and the controls do not.</div></html>";
        if (JOptionPane.showConfirmDialog(this, text, "Keep the recovered night", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        keepNow(current, measured);
    }

    /** Writes the agreed find, links it and refits before announcing completion and checking known objects. */
    void keepNow(Review current, List<RecoveryReport.SubStack> measured) {
        TargetedSearch.SessionPath onPath = path;
        File frames = prepared;
        run("Saving recovered night…", false, token -> {
            File folder = RecoveryReport.write(frames, onPath, object, current.result(), measured, java.time.Instant.now());
            return () -> {
                keptFolder = folder;
                linkFailed = false;
                linkKeptFolder(folder);
            };
        });
    }

    /** Retries linking and refitting a recovery report whose previous link attempt failed. */
    private void retryLinking() {
        File folder = keptFolder;
        if (folder == null || kept == null || running != null || linking) return;
        linkKeptFolder(folder);
    }

    /** Links {@code folder} asynchronously through {@link #kept}, updates planner state on success, and handles retry on error. */
    private void linkKeptFolder(File folder) {
        linking = true;
        linkFailed = false;
        keptText = "Kept in " + folder.getName() + ".\nLinking to " + object + " and refitting…";
        showKept(null);
        showState();
        kept.link(folder, (outcome, error) -> {
            if (!folder.equals(keptFolder)) return;
            linking = false;
            if (error != null) {
                linkFailed = true;
                keptText = "Kept in " + folder.getName() + ".\nNight linking failed: " + error;
                showKept(null);
                showState();
                return;
            }
            linkFailed = false;
            if (outcome != null && onFitUpdated != null) {
                onFitUpdated.accept(outcome);
            }
            String extra = outcome != null && outcome.note() != null && !outcome.note().isBlank()
                    ? " " + outcome.note() : "";
            keptText = (outcome != null && outcome.orbit() != null)
                    ? "Kept in " + folder.getName() + ".\nNight linked to " + object + ".\nOrbit refitted (" + outcome.nights() + " nights)." + extra
                    : "Kept in " + folder.getName() + ".\nNight linked to " + object + "." + extra;
            showKept(null);
            showState();
            SwingUtilities.invokeLater(this::checkKnownObjects);
        });
    }

    /**
     * Asks about the known objects near the kept find, unless that is done, and looks the find up in the MPC's Isolated
     * Tracklet File; shows the answers, or why there is none. Neither check waits for the other's success.
     */
    private void checkKnownObjects() {
        File folder = keptFolder;
        Review current = review;
        if (folder == null || current == null || kept == null || running != null || linking) return;
        RecoveryReport.Info before = RecoveryReport.load(folder);
        boolean askKnown = before == null || !before.knownObjectsChecked();
        ItfCheck itf = kept.itfCheck();
        showKept(askKnown ? "Asking JPL and SkyBoT about the known objects near the find…" : "Checking the MPC's Isolated Tracklet File…");
        run(askKnown ? "Checking known objects…" : "Checking the ITF…", token -> {
            List<String> words = new ArrayList<>();
            if (askKnown) {
                try {
                    words.add(RecoveryReport.knownWords(kept.checkKnown(folder)));
                } catch (java.io.IOException failed) {
                    words.add("The known objects were not checked: " + failed.getMessage());
                }
            } else {
                words.add(RecoveryReport.knownWords(before));
            }
            if (itf != null) {
                try {
                    var info = itf.check(folder, text -> SwingUtilities.invokeLater(() -> { if (running == token) stage.setText(text); }));
                    words.add(ItfPlaceCheck.words(info.itf()));
                } catch (java.io.IOException failed) {
                    words.add("The MPC's Isolated Tracklet File was not checked: " + failed.getMessage());
                }
            } else {
                words.add(ItfPlaceCheck.words(before == null ? null : before.itf()));
            }
            return () -> showKept(String.join("\n", words));
        });
    }

    private void showKept(String known) {
        Review current = review;
        if (current == null) {
            verdictLabel.setText(" ");
            return;
        }
        TargetedSearch.Result result = current.result();
        verdictLabel.setText(verdictHtml(result).replace("</html>", "<br>" + escape(keptText).replace("\n", "<br>")
                + (known == null ? "" : "<br>" + escape(known).replace("\n", "<br>")) + "</html>"));
        knownInfo = RecoveryReport.load(keptFolder);
    }

    /** The solvers set up on the Astrometry Config tab, the window's default (ASTAP) first; the online service always. */
    private void fillSolvers() {
        AppConfig settings = config.get();
        Object chosen = solverChoice.getSelectedItem();
        solverChoice.removeAllItems();
        if (settings.astapExecutablePath != null && !settings.astapExecutablePath.isBlank()) solverChoice.addItem(PlateSolveService.Solver.ASTAP);
        if (settings.localSolverAddress != null && !settings.localSolverAddress.isBlank()) solverChoice.addItem(PlateSolveService.Solver.LOCAL_SOLVER);
        solverChoice.addItem(PlateSolveService.Solver.ASTROMETRY_NET);
        if (chosen != null) solverChoice.setSelectedItem(chosen);
    }

    /**
     * Prepares the chosen images as for detection (without the main window's session), plate-solves one frame, checks
     * the solution against Gaia stars, then opens the prepared frames and searches. Shows the progress; <b>Stop</b>
     * stops it, and a stopped preparation leaves no working folders.
     */
    private void prepareAndSearch() {
        File folder = toPrepare;
        if (folder == null || config == null) return;
        boolean prepare = needsPreparation;
        File requestedReport = selectedReport;
        AppConfig settings = config.get().copy();
        PlateSolveService.Solver solver = (PlateSolveService.Solver) solverChoice.getSelectedItem();
        if (solver == null) solver = PlateSolveService.Solver.ASTROMETRY_NET;
        PlateSolveService.Solver chosenSolver = solver;
        clearResult();
        prepNote = null;
        preparing = true;
        progress(0, prepare ? "Preparing the frames…" : "Plate solving…");
        run("Preparing the session…", token -> {
            File publishedFrames = prepare ? null : folder;
            boolean solvedFrames = false;
            try {
                File frames;
                FitsFileInformation[] files;
                if (prepare) {
                    // The preparation reports its stages one after the other, each from its own start: the bar only moves on.
                    var reached = new AtomicInteger();
                    BiConsumer<Integer, String> prepProgress = (percent, message) -> {
                        int mapped = percent >= 0 ? reached.accumulateAndGet(Math.min(70, percent * 70 / 100), Math::max) : -1;
                        progress(mapped, "Preparing: " + message);
                    };
                    var interaction = interactions.apply(settings.sirilExecutablePath, prepProgress);
                    var result = SessionPreparation.prepare(folder, interaction, new SessionPreparation.Options(false, false, true),
                            prepProgress::accept);
                    if (!result.prepared()) {
                        String why = interaction instanceof GuiFitsImportInteraction gui && gui.preparationFolder() != null
                                ? "Raw colour exposures are prepared with <b>Prepare Frames…</b> in the main window; choose the prepared folder here then."
                                : escape(result.declined());
                        return () -> stopped("Not prepared: " + why);
                    }
                    SessionPreparation.removeIntermediates(result.source(), result.intermediates(), result.existingFolders(), result.folder());
                    try {
                        DataQualityAreas.apply(result.folder(), result.files());
                    } catch (java.io.IOException unreadable) {
                        // As the import: masks that cannot be read do not stop the preparation.
                    }
                    frames = result.folder();
                    publishedFrames = frames;
                    files = result.files();
                } else {
                    frames = folder;
                    files = read(frames);
                }
                CancellationScope.check();
                if (WcsSolutionResolver.resolveUncorrected(null, files) == null) {
                    progress(70, "Plate solving with " + SessionSolving.title(chosenSolver) + "…");
                    List<String> attempts = new ArrayList<>();
                    var solved = solveStep.solve(files, settings, List.of(chosenSolver), line -> progress(-1, "Plate solving with "
                            + SessionSolving.title(chosenSolver) + ": " + line.trim()),
                            token::get, attempts);
                    if (solved == null) {
                        String why = attempts.isEmpty() ? "" : attempts.getFirst().replaceFirst("^[a-z-]+: failed: ", "");
                        File kept = frames;
                        String message = prepare
                                ? "The frames are prepared in " + escape(kept.getName()) + ", but " + SessionSolving.title(chosenSolver)
                                + " did not solve them: " + escape(why) + ". Try another solver with <b>Solve and search</b>."
                                : SessionSolving.title(chosenSolver) + " did not solve " + escape(kept.getName()) + ": " + escape(why)
                                + ". Try another solver with <b>Solve and search</b>.";
                        return () -> {
                            preparing = false;
                            open(kept);
                            stopped(message);
                        };
                    }
                    solvedFrames = true;
                    files = read(frames);
                } else {
                    solvedFrames = true;
                }
                CancellationScope.check();
                progress(85, "Checking the plate solution against Gaia stars…");
                var gaia = gaiaStep.check(frames, files, settings, line -> progress(-1, "Gaia: " + line.trim()));
                CancellationScope.check();
                File ready = frames;
                String gaiaProblem = gaia.failed() ? "Gaia stars could not be fetched (" + gaia.catalogueStep()
                        + "): the search runs, but a kept recovery cannot be reduced until they are." : null;
                return () -> {
                    preparing = false;
                    searchAfterOpen = true;
                    open(requestedReport != null && !prepare ? requestedReport : ready, gaiaProblem);
                };
            } catch (CancellationException | InterruptedException stopped) {
                File kept = publishedFrames;
                boolean solvedNow = solvedFrames;
                if (kept != null) {
                    String message = solvedNow
                            ? "Stopped during the Gaia check. The prepared and solved frames are kept in " + escape(kept.getName()) + "."
                            : prepare
                            ? "Stopped during plate solving. The prepared frames are kept in " + escape(kept.getName()) + "."
                            : "Stopped.";
                    return () -> {
                        preparing = false;
                        open(kept);
                        stopped(message);
                    };
                }
                throw stopped;
            } catch (Exception failed) {
                String message = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
                return () -> stopped("The preparation failed: " + escape(message));
            }
        });
    }

    private static FitsFileInformation[] read(File folder) throws Exception {
        try (FitsImportService importer = new FitsImportService(folder, null)) {
            return importer.readHeaders();
        }
    }

    /** Shows a preparation step: {@code percent} of the way (-1 keeps it), and what is being done. Any thread. */
    private void progress(int percent, String text) {
        SwingUtilities.invokeLater(() -> {
            if (!preparing) return;
            if (percent >= 0) progressBar.setValue(percent);
            if (!text.equals(progressBase)) {
                progressBase = text;
                progressStepStarted = System.currentTimeMillis();
            }
            refreshProgressText();
        });
    }

    private void refreshProgressText() {
        if (!preparing || progressBase.isEmpty()) return;
        long elapsed = (System.currentTimeMillis() - progressStepStarted) / 1000;
        progressLabel.setText(elapsed >= 2 ? progressBase + " (" + elapsed + " s)" : progressBase);
    }

    private void stopped(String html) {
        preparing = false;
        verdictLabel.setText("<html><div style='width:" + UiStyle.space(640) + "px'>" + html + "</div></html>");
    }

    private void clearResult() {
        review = null;
        keptFolder = null;
        keptText = null;
        knownInfo = null;
        linking = false;
        linkFailed = false;
        verdictLabel.setText(" ");
        measuredLabel.setText(" ");
        pictures.removeAll();
        pictures.revalidate();
        pictures.repaint();
    }

    /** Work on the search thread that returns what to show on the event thread. */
    private interface Work {
        Runnable run(AtomicBoolean cancelled) throws Exception;
    }

    /** Starts cancellable work from the event thread. */
    private void run(String task, Work work) {
        run(task, true, work);
    }

    /** Starts work from the event thread and controls whether Stop can interrupt it. */
    private void run(String task, boolean canStop, Work work) {
        AtomicBoolean cancelled = new AtomicBoolean();
        stopRunning();
        running = cancelled;
        AtomicBoolean started = new AtomicBoolean();
        taskStarted = started;
        runningCanStop = canStop;
        stage.setText(task);
        showState();
        try {
            currentTask = searcher.submit(() -> {
                Runnable show;
                started.set(true);
                try (CancellationScope ignored = CancellationScope.open(cancelled::get)) {
                    CancellationScope.check();
                    show = work.run(cancelled);
                } catch (CancellationException | InterruptedException stopped) {
                    show = () -> {
                        verdictLabel.setText(preparing ? "Stopped. A stopped preparation leaves no working folders." : "Stopped.");
                        preparing = false;
                    };
                } catch (Exception | OutOfMemoryError failure) {
                    String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                    show = () -> {
                        preparing = false;
                        verdictLabel.setText("<html>The search failed: " + escape(message) + "</html>");
                    };
                } finally {
                    // Clear any leftover interrupt flag so the single search thread stays clean for the next run.
                    Thread.interrupted();
                }
                Runnable shown = show;
                SwingUtilities.invokeLater(() -> {
                    if (running != cancelled) return;
                    running = null;
                    currentTask = null;
                    taskStarted = null;
                    shown.run();
                    showState();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            running = null;
            currentTask = null;
            taskStarted = null;
            showState();
        }
    }

    private void showState() {
        boolean busy = running != null || linking;
        if (linking) stage.setText("Linking and refitting…");
        else if (!busy) stage.setText(review != null ? "Review the search result"
                : plan != null ? "Review coverage and choose a search" : toPrepare != null ? "Prepare the session" : "Choose a session");
        reports.setVisible(!availableReports.isEmpty());
        showOnTimeline.setVisible(sessionMidpoint != null);
        reports.setEnabled(!busy && availableReports.size() > 1);
        boolean hasTracks = tracks.getItemCount() > 0;
        tracks.setVisible(hasTracks);
        tracks.setEnabled(!busy && hasTracks);
        reviewTrack.setVisible(hasTracks && kept != null && kept.canLinkTrack());
        reviewTrack.setEnabled(!busy);
        linkTrack.setVisible(reviewTrack.isVisible());
        linkTrack.setEnabled(!busy && linkedTrack == null && keptFolder == null);
        keep.setVisible(kept != null);
        keep.setEnabled(!busy && review != null && TargetedSearch.FOUND.equals(review.result().verdict())
                && keptFolder == null && linkedTrack == null);
        retryLink.setVisible(kept != null && keptFolder != null && linkFailed);
        retryLink.setEnabled(!busy && keptFolder != null && linkFailed);
        checkKnown.setVisible(kept != null && keptFolder != null && review != null);
        checkKnown.setEnabled(!busy && keptFolder != null && review != null && (knownInfo == null || !knownInfo.knownObjectsChecked() || knownInfo.itf() == null));
        choose.setEnabled(!busy && fitAvailable);
        search.setEnabled(!busy && fitAvailable && plan != null && plan.refusal() == null);
        wide.setVisible(widePlan != null);
        wide.setEnabled(!busy && fitAvailable && widePlan != null);
        cancel.setEnabled(running != null && runningCanStop);
        boolean canPrepare = toPrepare != null && config != null;
        prepareButton.setText(needsPreparation ? "Prepare and search" : "Solve and search");
        prepareButton.setVisible(canPrepare);
        prepareButton.setEnabled(canPrepare && !busy && fitAvailable);
        solverLabel.setVisible(canPrepare);
        solverChoice.setVisible(canPrepare);
        solverChoice.setEnabled(canPrepare && !busy);
        boolean showProgress = busy && preparing;
        progressRow.setVisible(showProgress);
        if (showProgress) {
            if (!progressClock.isRunning()) progressClock.start();
        } else {
            progressClock.stop();
        }
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // Test access.

    /** Waits until the search thread has finished and the tab has shown the result. */
    void awaitWork() throws Exception {
        searcher.submit(() -> { }).get(10, TimeUnit.MINUTES);
        SwingUtilities.invokeAndWait(() -> { });
    }

    TargetedSearch.Plan plan() { return plan; }
    TargetedSearch.Plan widePlan() { return widePlan; }
    Review review() { return review; }
    String planText() { return planLabel.getText(); }
    JButton prepareButton() { return prepareButton; }
    JComboBox<PlateSolveService.Solver> solverChoiceBox() { return solverChoice; }
    JButton stopButton() { return cancel; }
    boolean isBusy() { return running != null; }
    boolean progressShown() { return progressRow.isVisible(); }
    /** The progress bar's value and the step shown. */
    String progressText() { return progressBar.getValue() + "% " + progressLabel.getText(); }
    String verdictText() { return verdictLabel.getText(); }
    JButton searchButton() { return search; }
    JButton wideButton() { return wide; }
    JButton keepButton() { return keep; }
    JButton retryLinkButton() { return retryLink; }
    File keptFolder() { return keptFolder; }
    JButton checkKnownButton() { return checkKnown; }

    /** Keeps the shown find without asking, for tests. */
    void keepShown() {
        Review current = review;
        FitsFileInformation[] files = path == null ? null : path.files();
        keepNow(current, current.measured().stream()
                .map(a -> RecoveryReport.SubStack.fromAlong(a, files)).toList());
    }
}
