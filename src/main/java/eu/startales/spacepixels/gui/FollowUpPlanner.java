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

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.FollowUpForecast;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.PredictionReach;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyField;
import eu.startales.spacepixels.util.SkyMath;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * The Follow-up planner: where a fitted object will be on the following nights and how uncertain that is, to plan the
 * next observations. It shows the sky from the observer's site, a chart around the prediction with the camera's field,
 * and the plan as a table, at a time chosen on a time line from the latest observation to where the prediction stops
 * being usable ({@link FollowUpForecast#limit}: 2° of uncertainty or 60 days, {@link PredictionReach}). The site and
 * the camera's field can be changed for another telescope. Predictions are computed on one worker thread; the newest
 * request wins.
 */
final class FollowUpPlanner extends JDialog {
    /** Fetches Gaia stars for a field to a G magnitude (the window's catalogue client). */
    @FunctionalInterface
    interface StarFetcher {
        List<SkyCatalogue.Star> fetch(SkyField field, double magnitude) throws Exception;
    }

    /**
     * What the planner needs from the Asteroids &amp; Comets window. {@code camera} and {@code site} may be null;
     * {@code observed} are the fit's observations; {@code open3d} opens the 3D orbit at a time, and {@code stars} fetches
     * Gaia stars, both possibly null. {@code faintMover}: the object was found only by the faint-mover search, so it
     * may be too faint to be detected on its own on another night. {@code recovered} links a recovery kept from the
     * Search a session tab to the object, fits again and checks the known objects near it (null where none can be
     * kept, such as a trial orbit). {@code setup} keeps the planner's own site and camera for every object (null where
     * they are not kept). {@code config} gives the application settings, for preparing and solving a few frames in
     * the Search a session tab (null where frames cannot be prepared there).
     */
    record Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
                  ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
                  MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
                  Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
                  SetupStore setup, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
                  java.util.function.DoubleSupplier cloudSpread) {
        /** Convenience constructor reading {@code faintMoverCloudSpread} from the saved detection profile. */
        Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
               ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
               MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
               Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
               SetupStore setup, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config) {
            this(id, orbit, samples, nights, latest, site, camera, observed, itf, itfSnapshot, savePlan, open3d,
                    stars, faintMover, recovered, setup, config, SessionSearchPanel::savedProfileCloudSpread);
        }
    }

    /**
     * The planner's own site and camera, for planning with another telescope: the same for every object, so the
     * Asteroids &amp; Comets window keeps them in the application settings. Site: "latitude longitude altitude";
     * camera: "width height" in arcminutes; empty text: the report's own.
     */
    interface SetupStore {
        String site();
        String camera();
        void saveSite(String site);
        void saveCamera(String camera);
    }

    /** How the summary and the header name a site or camera set under Site &amp; camera. */
    static final String OWN_SETUP = "Site & camera";

    /** A site kept as "latitude longitude altitude"; null when the text is empty or not a site. */
    static ObservingSite storedSite(String text) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 3) return null;
        try {
            double latitude = Double.parseDouble(parts[0]), longitude = Double.parseDouble(parts[1]), altitude = Double.parseDouble(parts[2]);
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || !Double.isFinite(altitude)
                    || Math.abs(latitude) > 90 || Math.abs(longitude) > 360) {
                return null;
            }
            return new ObservingSite(latitude, SkyMath.normalizeSignedDegrees(longitude), altitude, OWN_SETUP);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    /** A camera field kept as "width height" in arcminutes; null when the text is empty or not a field. */
    static double[] storedCamera(String text) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 2) return null;
        try {
            double width = Double.parseDouble(parts[0]), height = Double.parseDouble(parts[1]);
            return width > 0 && height > 0 && Double.isFinite(width) && Double.isFinite(height) ? new double[]{width, height} : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static String siteText(ObservingSite site) {
        return String.format(Locale.ROOT, "%.6f %.6f %.1f", site.latitudeDeg(), site.longitudeDeg(), site.altitudeMeters());
    }

    static String cameraText(double width, double height) {
        return String.format(Locale.ROOT, "%.2f %.2f", width, height);
    }

    /** The largest chart, in degrees across, for which Gaia stars are fetched. */
    static final double MAX_GAIA_WIDTH_DEGREES = 1.5;
    private static final Duration PLAY_STEP = Duration.ofMinutes(10);
    /** The pointing panel's opening width, in logical pixels; the user can drag it wider. */
    private static final int SIDE_WIDTH = 330;

    private final Inputs inputs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "SpacePixels follow-up planner");
        thread.setDaemon(true);
        return thread;
    });
    /** Gaia's network fetches, kept off the predictions' worker so the time line stays quick. */
    private final ExecutorService fetcher = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "SpacePixels follow-up planner stars");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicLong sceneGeneration = new AtomicLong();
    private final AtomicLong forecastGeneration = new AtomicLong();
    private final AtomicLong fieldGeneration = new AtomicLong();
    /** How long one camera field covers the prediction; null until worked out or without a field. */
    private FollowUpForecast.FieldReach fieldReach;

    private final FollowUpSkyViews.Dome dome = new FollowUpSkyViews.Dome();
    private final FollowUpSkyViews.Chart chart = new FollowUpSkyViews.Chart();
    private final FollowUpSkyViews.Timeline timeline = new FollowUpSkyViews.Timeline(this::showTime);
    private final JTabbedPane tabs = new JTabbedPane();
    private final JPanel tablePanel = new JPanel(new BorderLayout());
    private final SessionSearchPanel searchPanel;
    private final JLabel header = new JLabel();
    private final JLabel details = panelText();
    private final JLabel status = new JLabel(" ");
    private final JLabel darkWindow = new JLabel(" ");
    private final JLabel setupSummary = panelText();
    private final JLabel extraPointing = panelText();
    private final JTextField timeField = new JTextField(17);
    private final JTextField latitudeField = new JTextField(7);
    private final JTextField longitudeField = new JTextField(7);
    private final JTextField altitudeField = new JTextField(5);
    private final JTextField fieldWidth = new JTextField(5);
    private final JTextField fieldHeight = new JTextField(5);
    private final JToggleButton play = new JToggleButton("Play");
    private final JButton gaiaButton = new JButton("Fetch Gaia stars");
    /** Whether the camera field is the one set under Site &amp; camera rather than the report's. */
    private boolean ownCamera;
    private final Timer player;
    private RecoveryPlanner.PlanPanel planPanel;
    private JSplitPane split;
    /** The pointing panel's last visible width, restored when it is shown again. */
    private int pointingPanelWidth = UiStyle.space(SIDE_WIDTH);

    private FindOrb.Orbit activeOrbit;
    private List<FindOrb.Orbit> activeSamples;
    private int activeNights;
    private Instant activeLatest;
    private List<FollowUpSkyViews.Observed> activeObserved;
    private FollowUpForecast forecast;
    private FollowUpForecast.Limit limit;
    private Instant searchableUntil;
    private List<FollowUpForecast.Window> windows = List.of();
    private Instant time;
    private double cameraWidth;
    private double cameraHeight;
    private List<SkyCatalogue.Star> gaia = List.of();
    private double gaiaLimit = Double.NaN;
    private RecoveryEphemeris.Direction gaiaCentre;
    private double gaiaWidthDegrees;
    private FollowUpSkyViews.Scene scene;
    private final JButton zoomNight = new JButton("Zoom to this night");
    private boolean refitRequired;
    private boolean resetPlanStart;

    FollowUpPlanner(Window owner, Inputs inputs) {
        super(owner, "Follow-up planner · " + inputs.id(), ModalityType.MODELESS);
        this.inputs = inputs;
        this.activeOrbit = inputs.orbit();
        this.activeSamples = inputs.samples() == null ? List.of() : List.copyOf(inputs.samples());
        this.activeNights = inputs.nights();
        this.activeLatest = inputs.latest();
        this.activeObserved = inputs.observed() == null ? List.of() : List.copyOf(inputs.observed());
        ObservingSite ownSite = inputs.setup() == null ? null : storedSite(inputs.setup().site());
        this.forecast = new FollowUpForecast(activeOrbit, activeSamples, ownSite != null ? ownSite : inputs.site(), activeLatest, activeNights);
        this.time = activeLatest;
        var camera = inputs.camera();
        cameraWidth = camera != null && camera.hasFov() ? camera.fovWidthArcmin() : Double.NaN;
        cameraHeight = camera != null && camera.hasFov() ? camera.fovHeightArcmin() : Double.NaN;
        double[] ownField = inputs.setup() == null ? null : storedCamera(inputs.setup().camera());
        if (ownField != null) {
            cameraWidth = ownField[0];
            cameraHeight = ownField[1];
            ownCamera = true;
        }
        this.searchPanel = new SessionSearchPanel(() -> new TargetedSearch.Fitted(activeOrbit, activeSamples), () -> forecast.site(),
                inputs.id(), inputs.recovered(), inputs.config(), this::installUpdatedFit, inputs.cloudSpread());
        searchPanel.onShowOnTimeline(when -> {
            if (refitRequired || when.isBefore(activeLatest) || limit == null || when.isAfter(limit.end())) {
                status.setText("The session midpoint is outside the current forecast.");
                return;
            }
            showTime(when);
            tabs.setSelectedIndex(1);
        });
        player = new Timer(150, e -> step());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        build();
        fillSite(forecast.site());
        fillCamera();
        pack();
        WindowSizing.install(this, 720, 480);
        setLocationRelativeTo(owner);
        startForecast(null);
    }

    private static final java.time.format.DateTimeFormatter NIGHT_DAY =
            java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ROOT).withZone(java.time.ZoneOffset.UTC);

    /** The tooltip naming the night the time line zooms to, by its UTC dates. */
    static String zoomNightTip(FollowUpForecast.Window night) {
        if (night == null) return "Show only the selected night on the time line";
        String start = NIGHT_DAY.format(night.start()), end = NIGHT_DAY.format(night.end());
        return "Show only the night of " + (start.equals(end) ? start : start + " – " + end) + " (UTC) on the time line";
    }

    private void build() {
        header.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(6), UiStyle.space(8), UiStyle.space(4), UiStyle.space(8)));
        zoomNight.setToolTipText(zoomNightTip(null));
        zoomNight.addActionListener(e -> timeline.focusNight(scene == null ? null : scene.night()));
        JButton allNights = new JButton("Zoom to all nights");
        allNights.setToolTipText("Show every night of the forecast on the time line");
        allNights.addActionListener(e -> timeline.focusNight(null));
        tabs.addTab("Sky from your site", view(dome, row(darkWindow, zoomNight, allNights)));
        JButton fitField = new JButton("Fit field");
        fitField.addActionListener(e -> chart.fitField());
        JCheckBox samples = new JCheckBox("Orbit samples", true);
        JCheckBox history = new JCheckBox("Past observations", true);
        JCheckBox path = new JCheckBox("Predicted path", true);
        for (var layer : List.of(samples, history, path)) {
            layer.addActionListener(e -> chart.layers(samples.isSelected(), history.isSelected(), path.isSelected()));
        }
        tabs.addTab("Field chart", view(chart, row(fitField, gaiaButton, samples, history, path)));
        tabs.addTab("Plan table", tablePanel);
        tabs.addTab("Search a session", searchPanel);
        tabs.setToolTipTextAt(0, "The whole sky from the observing site at the chosen time: zenith in the middle, north up, east left");
        tabs.setToolTipTextAt(1, "Around the prediction: the possible positions, the 3σ ellipse, the camera's field and the night's path; the mouse wheel zooms");
        tabs.setToolTipTextAt(2, "Select a pointing for its exposure guide, mosaic and exports");
        tabs.setToolTipTextAt(3, "Search a later session's frames for the object along its prediction, also where it was not detected");
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedComponent() == tablePanel && planPanel == null) fillTable();
        });

        details.setVerticalAlignment(SwingConstants.TOP);
        // The pointing panel reflows its text to its width; drag the divider to widen it.
        JPanel side = new WidthTrackingPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(4), UiStyle.space(8), UiStyle.space(4), UiStyle.space(8)));
        details.setAlignmentX(LEFT_ALIGNMENT);
        side.add(section("Selected pointing"));
        side.add(details);
        JToggleButton extra = new JToggleButton("Pointing details");
        extra.setAlignmentX(LEFT_ALIGNMENT);
        side.add(extra);
        extraPointing.setAlignmentX(LEFT_ALIGNMENT);
        extraPointing.setVisible(false);
        extra.addActionListener(e -> extraPointing.setVisible(extra.isSelected()));
        side.add(extraPointing);
        side.add(Box.createVerticalStrut(UiStyle.space(8)));

        JButton copy = new JButton("Copy pointing");
        copy.setToolTipText("Copy the predicted position, time and uncertainty");
        copy.addActionListener(e -> copyPointing(copy));
        JButton orbit3d = new JButton("Open 3D orbit");
        orbit3d.setToolTipText("The orbit among the planets at the chosen time");
        orbit3d.setEnabled(inputs.open3d() != null);
        orbit3d.addActionListener(e -> inputs.open3d().accept(time));
        gaiaButton.setToolTipText("Fetch Gaia stars for the field chart, down to about a magnitude fainter than the object "
                + "(charts up to " + MAX_GAIA_WIDTH_DEGREES + "° across)");
        gaiaButton.setEnabled(inputs.stars() != null);
        gaiaButton.addActionListener(e -> fetchGaia());
        JButton linked = new JButton("Linked nights…");
        linked.setVisible(inputs.recovered() != null && inputs.recovered().canLinkTrack());
        linked.addActionListener(e -> inputs.recovered().showLinkedVisits());
        for (JButton button : List.of(copy, orbit3d, linked)) {
            button.setAlignmentX(LEFT_ALIGNMENT);
            side.add(button);
            side.add(Box.createVerticalStrut(UiStyle.space(4)));
        }

        JToggleButton setupToggle = new JToggleButton("Site & camera");
        setupToggle.setAlignmentX(LEFT_ALIGNMENT);
        side.add(setupToggle);
        setupSummary.setAlignmentX(LEFT_ALIGNMENT);
        side.add(setupSummary);
        JPanel setup = new JPanel();
        setup.setLayout(new BoxLayout(setup, BoxLayout.Y_AXIS));
        setup.setAlignmentX(LEFT_ALIGNMENT);
        setup.setVisible(false);
        setupToggle.addActionListener(e -> setup.setVisible(setupToggle.isSelected()));
        side.add(setup);
        setup.add(section("Observing site"));
        JPanel site = row(new JLabel("Lat"), latitudeField, new JLabel("Lon"), longitudeField, new JLabel("Alt m"), altitudeField);
        setup.add(site);
        latitudeField.setToolTipText("Latitude in degrees, north positive");
        longitudeField.setToolTipText("Longitude in degrees, east positive");
        altitudeField.setToolTipText("Height above sea level in metres");
        JButton applySite = new JButton("Use this site");
        applySite.addActionListener(e -> applySite());
        JButton reportSite = new JButton("Report's site");
        reportSite.setEnabled(inputs.site() != null);
        reportSite.addActionListener(e -> {
            fillSite(inputs.site());
            applySite();
        });
        setup.add(row(applySite, reportSite));

        setup.add(Box.createVerticalStrut(UiStyle.space(8)));
        setup.add(section("Camera field (arcmin)"));
        fieldWidth.setToolTipText("The field's width, in arcminutes, of the camera you will observe with");
        fieldHeight.setToolTipText("The field's height, in arcminutes");
        JButton applyCamera = new JButton("Use");
        applyCamera.addActionListener(e -> applyCamera());
        JButton reportCamera = new JButton("Report's camera");
        reportCamera.setEnabled(inputs.camera() != null && inputs.camera().hasFov());
        reportCamera.addActionListener(e -> useReportCamera());
        setup.add(row(fieldWidth, new JLabel("×"), fieldHeight, applyCamera, reportCamera));
        if (inputs.setup() != null) {
            JLabel kept = panelText();
            kept.setText("<html>A site or camera you set here is kept for every object, until you choose the report's again.</html>");
            kept.setAlignmentX(LEFT_ALIGNMENT);
            setup.add(kept);
        }
        side.add(Box.createVerticalGlue());

        JButton previous = new JButton("◀ Previous dark");
        previous.setToolTipText("The start of the previous dark window with the object up");
        previous.addActionListener(e -> jumpDark(false));
        JButton next = new JButton("Next dark ▶");
        next.setToolTipText("The start of the next dark window with the object up");
        next.addActionListener(e -> jumpDark(true));
        play.setToolTipText("Move through the time line, 10 minutes a step");
        play.addActionListener(e -> {
            if (play.isSelected()) player.start();
            else player.stop();
        });
        timeField.setToolTipText("The time shown, UTC, such as 2026-12-08T21:30:00Z; press Enter to go there");
        timeField.addActionListener(e -> {
            try {
                showTime(Instant.parse(timeField.getText().trim()));
            } catch (java.time.DateTimeException invalid) {
                status.setText("Enter a UTC time such as 2026-12-08T21:30:00Z.");
            }
        });
        JPanel controls = row(previous, next, play, new JLabel("UTC"), timeField, status);
        JPanel south = new JPanel(new BorderLayout());
        south.add(timeline, BorderLayout.CENTER);
        south.add(controls, BorderLayout.SOUTH);
        south.setBorder(BorderFactory.createEmptyBorder(0, UiStyle.space(4), UiStyle.space(4), UiStyle.space(4)));

        JPanel content = new JPanel(new BorderLayout());
        JScrollPane sideScroll = new JScrollPane(side, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sideScroll.setBorder(BorderFactory.createEmptyBorder());
        sideScroll.setPreferredSize(new Dimension(UiStyle.space(SIDE_WIDTH), 10));
        sideScroll.setMinimumSize(new Dimension(UiStyle.space(220), 10));
        sideScroll.getVerticalScrollBar().setUnitIncrement(UiStyle.space(16));
        tabs.setMinimumSize(new Dimension(UiStyle.space(300), 10));
        split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, true, tabs, sideScroll);
        split.setResizeWeight(1.0);
        split.setOneTouchExpandable(true);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setToolTipText("Drag to make the pointing panel wider or narrower");
        content.add(split, BorderLayout.CENTER);
        JToggleButton inspector = new JToggleButton("Pointing panel", true);
        inspector.addActionListener(e -> {
            sideScroll.setVisible(inspector.isSelected());
            if (inspector.isSelected()) split.setDividerLocation(split.getWidth() - split.getDividerSize() - pointingPanelWidth);
            split.revalidate();
        });
        sideScroll.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                if (sideScroll.isVisible() && sideScroll.getWidth() > 0) pointingPanelWidth = sideScroll.getWidth();
            }
        });
        JPanel top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.CENTER);
        JPanel inspectorHolder = new JPanel(new FlowLayout(FlowLayout.RIGHT, UiStyle.space(6), UiStyle.space(4)));
        inspectorHolder.add(inspector);
        top.add(inspectorHolder, BorderLayout.EAST);
        content.add(top, BorderLayout.NORTH);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        updateHeader();
    }

    /** A label for the pointing panel whose HTML wraps at the panel's current width. */
    private static JLabel panelText() {
        JLabel label = new WrappingHelpLabel(" ", SIDE_WIDTH - 20).fillParentWidth();
        label.setFont(UIManager.getFont("Label.font"));
        label.setForeground(UIManager.getColor("Label.foreground"));
        return label;
    }

    /** Places view-specific controls directly above their chart. */
    private static JPanel view(JComponent chart, JPanel controls) {
        JPanel view = new JPanel(new BorderLayout());
        view.add(controls, BorderLayout.NORTH);
        view.add(chart, BorderLayout.CENTER);
        return view;
    }

    private static JLabel section(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UiStyle.sectionFont());
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }

    private static JPanel row(JComponent... components) {
        JPanel row = new WrappingControlsPanel(UiStyle.space(4), UiStyle.space(2));
        row.setAlignmentX(LEFT_ALIGNMENT);
        for (JComponent component : components) row.add(component);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    /** Returns the active camera context reflecting any user overrides in the planner fields. */
    private RecoveryPlanner.CameraContext currentCamera() {
        double fwhm = inputs.camera() == null ? Double.NaN : inputs.camera().fwhmArcsec();
        return Double.isFinite(cameraWidth) && Double.isFinite(cameraHeight)
                ? new RecoveryPlanner.CameraContext(cameraWidth, cameraHeight, fwhm)
                : inputs.camera();
    }

    /** Replaces the active orbit and ensemble after a linked recovery refits, refreshing the forecast and the table. */
    void installUpdatedFit(SessionSearchPanel.LinkOutcome outcome) {
        if (outcome == null) return;
        if (outcome.orbit() == null) {
            requireRefit(outcome.note());
            return;
        }
        refitRequired = false;
        tabs.setEnabledAt(2, true);
        searchPanel.fitAvailable(true);
        activeOrbit = outcome.orbit();
        activeSamples = outcome.samples();
        activeNights = outcome.nights();
        if (outcome.latest() != null) activeLatest = outcome.latest();
        resetPlanStart = planPanel != null && planPanel.startsBefore(activeLatest);
        activeObserved = outcome.observed();
        forecast = new FollowUpForecast(activeOrbit, activeSamples, forecast.site(), activeLatest, activeNights);
        if (planPanel != null) fillTable();
        updateHeader();
        startForecast(time != null && !time.isBefore(activeLatest) ? time : null);
    }

    /** Identifies the report-bound planner, irrespective of the selected object in the parent window. */
    boolean plans(String id) { return inputs.id().equals(id) && inputs.recovered() != null; }

    /** Prevents predictions from an orbit fitted before the link edit being used. */
    void requireRefit(String reason) {
        refitRequired = true;
        forecastGeneration.incrementAndGet();
        fieldGeneration.incrementAndGet();
        fieldReach = null;
        sceneGeneration.incrementAndGet();
        scene = null;
        windows = List.of();
        limit = null;
        extraPointing.setText(" ");
        dome.show(null);
        chart.show(null);
        timeline.span(null, null, List.of(), "");
        player.stop();
        play.setSelected(false);
        details.setText("Refit required");
        if (tabs.getSelectedComponent() == tablePanel) tabs.setSelectedIndex(0);
        tabs.setEnabledAt(2, false);
        searchPanel.fitAvailable(false);
        header.setText(inputs.id() + " · Refit required");
        status.setText(reason == null ? "Compute orbit again to refresh the forecast." : reason);
    }

    @Override public void dispose() {
        player.stop();
        worker.shutdownNow();
        fetcher.shutdownNow();
        searchPanel.close();
        super.dispose();
    }

    /**
     * Finds where the prediction stops being usable and the dark windows up to there, on the worker, then shows
     * {@code keep} (or, when null, the start of the first dark window after the latest observation).
     */
    private void startForecast(Instant keep) {
        if (refitRequired) return;
        long generation = forecastGeneration.incrementAndGet();
        FollowUpForecast current = forecast;
        status.setText("Finding how far the prediction can be followed…");
        submit(() -> {
            var found = current.limit(() -> forecastGeneration.get() != generation);
            if (found == null) return;
            var searchable = current.searchableUntil(found.end(), () -> forecastGeneration.get() != generation);
            if (forecastGeneration.get() != generation) return;
            var dark = current.windows(current.latest(), found.end());
            SwingUtilities.invokeLater(() -> {
                if (forecastGeneration.get() != generation) return;
                limit = found;
                searchableUntil = searchable;
                windows = dark;
                timeline.span(current.latest(), found.end(), dark, "until " + FollowUpSkyViews.TIME.format(found.end()) + ": " + found.reason(),
                        searchable);
                status.setText(" ");
                updateHeader();
                startFieldReach();
                showTime(keep != null ? keep : firstDark(current.latest().plus(Duration.ofHours(1))));
                if (resetPlanStart && planPanel != null) planPanel.startAt(time);
                resetPlanStart = false;
            });
        });
    }

    /** Works out on the worker until which night one camera field covers the prediction, for the header. */
    private void startFieldReach() {
        long generation = fieldGeneration.incrementAndGet();
        fieldReach = null;
        updateHeader();
        FollowUpForecast current = forecast;
        var dark = windows;
        double field = Math.min(cameraWidth, cameraHeight);
        if (refitRequired || dark.isEmpty() || !Double.isFinite(field) || !current.hasUncertainty()) return;
        submit(() -> {
            var reach = current.singleFieldReach(dark, field, () -> fieldGeneration.get() != generation);
            if (reach == null) return;
            SwingUtilities.invokeLater(() -> {
                if (fieldGeneration.get() != generation) return;
                fieldReach = reach;
                updateHeader();
            });
        });
    }

    /** The header's advice on when to observe, from {@link #fieldReach}; empty when not worked out. */
    static String fieldReachHtml(FollowUpForecast.FieldReach reach) {
        if (reach == null) return "";
        if (reach.last() == null) return "<br>A mosaic is needed from the first night: one camera field no longer covers the 3σ ellipse.";
        if (reach.everyWindow()) return "<br>One camera field covers the prediction on every night of the forecast.";
        return "<br><b>Observe by the night ending " + FollowUpSkyViews.TIME.format(reach.last().end())
                + "</b>: one camera field covers the prediction until then; later nights need a mosaic.";
    }

    /** The start of the first dark window after a time, or a day later when there is none. */
    private Instant firstDark(Instant after) {
        for (var window : windows) if (!window.start().isBefore(after)) return window.start().plus(Duration.ofMinutes(10));
        return after.plus(Duration.ofDays(1));
    }

    private void jumpDark(boolean forward) {
        if (windows.isEmpty()) {
            status.setText(forecast.site() == null ? "Enter an observing site to find dark windows." : "No dark window with the object up.");
            return;
        }
        Instant target = null;
        for (var window : windows) {
            Instant start = window.start().plus(Duration.ofMinutes(10));
            if (forward && start.isAfter(time.plus(Duration.ofMinutes(1)))) {
                target = start;
                break;
            }
            if (!forward && start.isBefore(time.minus(Duration.ofMinutes(1)))) target = start;
        }
        if (target != null) showTime(target);
    }

    private void step() {
        if (limit == null) return;
        Instant next = time.plus(PLAY_STEP);
        if (next.isAfter(limit.end())) {
            play.setSelected(false);
            player.stop();
            return;
        }
        showTime(next);
    }

    /** Shows a time, within the time line, and computes its picture on the worker. */
    void showTime(Instant requested) {
        if (refitRequired) return;
        time = timeline.clamp(timeline.clamp(requested).truncatedTo(ChronoUnit.MINUTES));
        timeline.time(time);
        timeField.setText(time.truncatedTo(ChronoUnit.SECONDS).toString());
        var upcoming = windows.stream().filter(window -> window.end().isAfter(time)).findFirst().orElse(null);
        darkWindow.setText(upcoming != null
                ? "Dark window  " + FollowUpSkyViews.TIME.format(upcoming.start()) + " – " + FollowUpSkyViews.TIME.format(upcoming.end())
                : forecast.site() == null ? "Set a site to find dark windows" : "No further usable dark window");
        long generation = sceneGeneration.incrementAndGet();
        FollowUpForecast current = forecast;
        Instant at = time;
        double width = cameraWidth, height = cameraHeight;
        List<SkyCatalogue.Star> fetched = gaia;
        double starLimit = gaiaLimit;
        RecoveryEphemeris.Direction fetchedAt = gaiaCentre;
        double fetchedWidth = gaiaWidthDegrees;
        submit(() -> {
            if (sceneGeneration.get() != generation) return;
            var prediction = current.predict(at);
            // Gaia stars only while the prediction lies within the square they were fetched for: elsewhere the chart
            // would show, and its caption name, stars that are not there.
            var shownAt = prediction == null || prediction.point() == null ? null : prediction.point().direction();
            List<SkyCatalogue.Star> stars = fetchedAt != null && shownAt != null && SkyMath.separationDegrees(
                    shownAt.ra(), shownAt.dec(), fetchedAt.ra(), fetchedAt.dec()) <= fetchedWidth / 2 ? fetched : List.of();
            var night = current.night(at);
            var path = current.path(night.start(), night.end());
            var next = new FollowUpSkyViews.Scene(inputs.id(), at, prediction, current.site(), night, path,
                    RecoveryEphemeris.sun(at), RecoveryEphemeris.moon(at), width, height, current.oneNight(),
                    activeObserved, stars, starLimit);
            SwingUtilities.invokeLater(() -> {
                if (sceneGeneration.get() != generation) return;
                scene = next;
                zoomNight.setToolTipText(zoomNightTip(next.night()));
                dome.show(next);
                chart.show(next);
                details.setText(detailsHtml(next));
                extraPointing.setText(extraPointingHtml(next));
            });
        });
    }

    /** Runs a network fetch on its own thread. */
    private void fetch(Runnable task) {
        try {
            fetcher.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    SwingUtilities.invokeLater(() -> {
                        gaiaButton.setEnabled(true);
                        status.setText("Gaia stars could not be fetched: " + failure.getMessage());
                    });
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            // The window was closed.
        }
    }

    private void submit(Runnable task) {
        try {
            worker.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    SwingUtilities.invokeLater(() -> status.setText("Prediction failed: " + failure.getMessage()));
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            // The window was closed.
        }
    }

    private void updateHeader() {
        StringBuilder text = new StringBuilder("<html><b>").append(escape(inputs.id())).append("</b> · ")
                .append(activeNights).append(activeNights == 1 ? " night" : " nights").append(" in the fit · latest observation ")
                .append(FollowUpSkyViews.TIME.format(activeLatest));
        if (inputs.recovered() != null) {
            String source = inputs.recovered().latestObservationSource();
            if (source != null) text.append(" · ").append(escape(source));
        }
        if (limit != null) text.append(" · followed until ").append(FollowUpSkyViews.TIME.format(limit.end()))
                .append(" (").append(escape(limit.reason())).append(")");
        if (!forecast.hasUncertainty()) text.append("<br>Sky uncertainty unavailable for this fit: only nominal positions are shown.");
        else if (forecast.oneNight()) text.append("<br>One night only: the possible positions come from that night's short arc. "
                + "Their ellipse is usually larger than the real uncertainty, though the object may also lie outside it.");
        if (!refitRequired) text.append(fieldReachHtml(fieldReach));
        header.setText(text.append("</html>").toString());
        String siteText = forecast.site() == null ? "Geocentric" : forecast.site().source();
        setupSummary.setText("<html>" + escape(siteText) + (Double.isFinite(cameraWidth)
                ? String.format(Locale.ROOT, "<br>Camera %.1f′ × %.1f′", cameraWidth, cameraHeight) + (ownCamera ? " · " + escape(OWN_SETUP) : "")
                : "<br>Camera field unavailable") + "</html>");
    }

    private String detailsHtml(FollowUpSkyViews.Scene shown) {
        var point = shown.point();
        StringBuilder s = new StringBuilder("<html><b>").append(FollowUpSkyViews.TIME.format(shown.time())).append("</b><br>");
        if (point == null) return s.append("The orbit cannot be propagated to this time.</html>").toString();
        var d = point.direction();
        s.append(String.format(Locale.ROOT, "RA %s · Dec %s (J2000)<br>",
                WcsCoordinateTransformer.formatRa(d.ra()), WcsCoordinateTransformer.formatDec(d.dec())));
        s.append(String.format(Locale.ROOT, "Motion %.2f″/min toward PA %.0f°<br>", point.motion(), point.pa()));
        if (point.altitude() != null) {
            boolean up = forecast.observable(shown.time(), d);
            s.append(String.format(Locale.ROOT, "Altitude %+.0f° · %s%s<br>", point.altitude(),
                    RecoveryEphemeris.twilightLabel(point.sunAltitude()),
                    up ? " · <b>observable</b>" : ""));
        } else {
            s.append("Geocentric: no site for altitude and darkness<br>");
        }
        if (point.predictedMagnitude() != null && Double.isFinite(point.predictedMagnitude())) {
            s.append(String.format(Locale.ROOT, "Predicted V %.1f<br>", point.predictedMagnitude()));
        } else if (point.deltaMagnitude() != null && Double.isFinite(point.deltaMagnitude())) {
            s.append(String.format(Locale.ROOT, "%+.1f mag from the latest observation<br>", point.deltaMagnitude()));
        }
        var ellipse = point.ellipse();
        if (ellipse != null) {
            s.append("<br><b>Uncertainty (3σ)</b><br>");
            s.append(String.format(Locale.ROOT, "±%s × ±%s<br>", arc(ellipse.semiMajorArcmin()), arc(ellipse.semiMinorArcmin())));
            s.append("Prediction ").append(shown.level().description()).append("<br>");
            if (shown.hasField()) {
                var mosaic = RecoveryEphemeris.mosaicPlan(d, ellipse, Math.min(shown.fieldWidthArcmin(), shown.fieldHeightArcmin()));
                if (mosaic != null) s.append(mosaic.totalPanels() == 1 ? "One camera field covers it<br>"
                        : mosaic.totalPanels() + " camera fields along the long axis<br>");
            }
            if (shown.oneNight()) s.append("<i>One night: the ellipse is usually too large, and the object may lie outside</i><br>");
        } else if (!forecast.hasUncertainty()) {
            s.append("<br><b>Uncertainty (3σ)</b><br>Sky uncertainty unavailable (nominal positions only)<br>");
        }
        s.append("<br>").append(recoveryHtml(point));
        return s.append("</html>").toString();
    }

    /** Formats the secondary coordinates and illumination values for the selected pointing. */
    private static String extraPointingHtml(FollowUpSkyViews.Scene shown) {
        var point = shown.point();
        if (point == null) return " ";
        StringBuilder text = new StringBuilder(String.format(Locale.ROOT, "<html>RA %.6f° · Dec %+.6f°<br>Moon %.0f° away · %.0f%% lit",
                point.direction().ra(), point.direction().dec(), point.moonSeparationDeg(), point.moonIlluminationPercent()));
        if (point.altitude() != null) text.append(String.format(Locale.ROOT, "<br>Azimuth %.0f° · Sun %+.0f°", point.azimuth(), point.sunAltitude()));
        if (point.ellipse() != null) text.append(String.format(Locale.ROOT, "<br>Ellipse PA %.0f°", point.ellipse().paDegrees()));
        return text.append("</html>").toString();
    }

    /**
     * How frames taken at the shown time would recover the object: the targeted search while the 3σ uncertainty is
     * within its 3′, else only detection and linking; for an object found only as a faint mover, which nights to choose.
     */
    String recoveryHtml(RecoveryEphemeris.Point point) {
        StringBuilder s = new StringBuilder("<b>Recovery</b><br>");
        if (!forecast.hasUncertainty() || point.ellipse() == null) {
            s.append("Sky uncertainty unavailable: this fit gives nominal positions only, without a 3σ sky ellipse. ")
                    .append("Refit with the built-in solver for an uncertainty reach and automatic targeted search, ")
                    .append("or run detection on the session and link the object found with <i>Link another night…</i>.<br>");
            return s.toString();
        }
        boolean searchable = FollowUpForecast.searchable(point);
        String limitText = TargetedSearch.arc(PredictionReach.SEARCHABLE_ARCSEC);
        if (searchable) {
            s.append("Targeted search possible: the uncertainty is within ").append(limitText)
                    .append(", so frames taken now can be searched along the prediction, even a few frames.<br>")
                    .append("Or by detection, then <i>Link another night…</i>.<br>");
        } else {
            s.append("Only if detected: the uncertainty is beyond the targeted search's ").append(limitText)
                    .append(". Run detection on that night and link the object found with <i>Link another night…</i>.<br>");
        }
        if (inputs.faintMover()) {
            s.append(searchable
                    ? "<i>Found as a faint mover: it may be too faint to be detected on its own, so the targeted search is the likely way to recover it.</i><br>"
                    : "<i>Found as a faint mover: it may be too faint to be detected on its own. Plan a night in the green stretch of the time line"
                    + (searchableUntil != null ? ", until " + FollowUpSkyViews.TIME.format(searchableUntil) : "") + ".</i><br>");
        }
        return s.toString();
    }

    /** An angle in arcminutes as arcseconds below one arcminute, else arcminutes or degrees. */
    static String arc(double arcmin) {
        if (arcmin < 1) return String.format(Locale.ROOT, "%.0f″", arcmin * 60);
        if (arcmin < 60) return String.format(Locale.ROOT, "%.1f′", arcmin);
        return String.format(Locale.ROOT, "%.2f°", arcmin / 60);
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The pointing at the shown time as one line of text. */
    String pointingText() {
        var point = scene == null ? null : scene.point();
        if (point == null) return null;
        var d = point.direction();
        String text = String.format(Locale.ROOT, "%s  %s  RA %s  Dec %s (J2000)  %.2f″/min PA %.0f°", inputs.id(),
                scene.time().truncatedTo(ChronoUnit.SECONDS), WcsCoordinateTransformer.formatRa(d.ra()),
                WcsCoordinateTransformer.formatDec(d.dec()), point.motion(), point.pa());
        var ellipse = point.ellipse();
        if (ellipse != null) text += String.format(Locale.ROOT, "  3σ ±%s × ±%s @ PA %.0f°",
                arc(ellipse.semiMajorArcmin()), arc(ellipse.semiMinorArcmin()), ellipse.paDegrees());
        return text;
    }

    private void copyPointing(JButton button) {
        if (refitRequired) return;
        String text = pointingText();
        if (text == null) return;
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            button.setText("Copied");
            Timer reset = new Timer(1500, e -> button.setText("Copy pointing"));
            reset.setRepeats(false);
            reset.start();
        } catch (HeadlessException | IllegalStateException unavailable) {
            status.setText("The clipboard is not available.");
        }
    }

    /** Builds the table for the current fit, retaining its independently edited start and cadence. */
    private void fillTable() {
        var previous = planPanel;
        tablePanel.removeAll();
        var camera = Double.isFinite(cameraWidth)
                ? new RecoveryPlanner.CameraContext(cameraWidth, cameraHeight,
                inputs.camera() == null ? Double.NaN : inputs.camera().fwhmArcsec()) : null;
        planPanel = RecoveryPlanner.panel(inputs.id(), activeOrbit, activeSamples, activeNights,
                activeLatest.toEpochMilli(), forecast.site(), inputs.itf(), inputs.itfSnapshot(), camera, time,
                inputs.savePlan());
        planPanel.addTimeTransfer(() -> time);
        if (previous != null) planPanel.restoreSettings(previous);
        tablePanel.add(planPanel, BorderLayout.CENTER);
        tablePanel.revalidate();
        tablePanel.repaint();
    }

    private void fillSite(ObservingSite site) {
        latitudeField.setText(site == null ? "" : String.format(Locale.ROOT, "%.4f", site.latitudeDeg()));
        longitudeField.setText(site == null ? "" : String.format(Locale.ROOT, "%.4f", site.longitudeDeg()));
        altitudeField.setText(site == null ? "" : String.format(Locale.ROOT, "%.0f", site.altitudeMeters()));
    }

    private void fillCamera() {
        fieldWidth.setText(Double.isFinite(cameraWidth) ? String.format(Locale.ROOT, "%.1f", cameraWidth) : "");
        fieldHeight.setText(Double.isFinite(cameraHeight) ? String.format(Locale.ROOT, "%.1f", cameraHeight) : "");
    }

    /** Predicts from the site in the fields, for another telescope; the report's own site is kept for "Report's site". */
    void applySite() {
        ObservingSite site;
        try {
            double latitude = Double.parseDouble(latitudeField.getText().trim());
            double longitude = Double.parseDouble(longitudeField.getText().trim());
            String altitudeText = altitudeField.getText().trim();
            double altitude = altitudeText.isEmpty() ? 0 : Double.parseDouble(altitudeText);
            if (Math.abs(latitude) > 90 || Math.abs(longitude) > 360) throw new NumberFormatException();
            boolean reports = sameSite(inputs.site(), latitude, longitude);
            site = reports ? inputs.site() : new ObservingSite(latitude, SkyMath.normalizeSignedDegrees(longitude), altitude, OWN_SETUP);
        } catch (NumberFormatException invalid) {
            status.setText("Enter the latitude and longitude in degrees (north and east positive).");
            return;
        }
        forecast = forecast.at(site);
        status.setText(" ");
        if (inputs.setup() != null) inputs.setup().saveSite(site == inputs.site() ? "" : siteText(site));
        startForecast(time);
        if (planPanel != null) fillTable();
    }

    private static boolean sameSite(ObservingSite site, double latitude, double longitude) {
        return site != null && Math.abs(site.latitudeDeg() - latitude) < 1e-4
                && Math.abs(SkyMath.normalizeSignedDegrees(site.longitudeDeg() - longitude)) < 1e-4;
    }

    /** Uses the camera field in the fields for the chart's frame, the mosaic and the level. */
    void applyCamera() {
        try {
            double width = Double.parseDouble(fieldWidth.getText().trim());
            double height = Double.parseDouble(fieldHeight.getText().trim());
            if (!(width > 0) || !(height > 0)) throw new NumberFormatException();
            var reports = inputs.camera();
            boolean same = reports != null && reports.hasFov() && Math.abs(reports.fovWidthArcmin() - width) < 0.05
                    && Math.abs(reports.fovHeightArcmin() - height) < 0.05;
            cameraWidth = same ? reports.fovWidthArcmin() : width;
            cameraHeight = same ? reports.fovHeightArcmin() : height;
            ownCamera = !same;
            if (inputs.setup() != null) inputs.setup().saveCamera(same ? "" : cameraText(width, height));
            cameraChanged();
        } catch (NumberFormatException invalid) {
            status.setText("Enter the camera's field in arcminutes, such as 60 × 40.");
        }
    }

    /** Goes back to the report's camera field, for this and every other object. */
    void useReportCamera() {
        var reports = inputs.camera();
        if (reports == null || !reports.hasFov()) return;
        cameraWidth = reports.fovWidthArcmin();
        cameraHeight = reports.fovHeightArcmin();
        ownCamera = false;
        fillCamera();
        if (inputs.setup() != null) inputs.setup().saveCamera("");
        cameraChanged();
    }

    private void cameraChanged() {
        updateHeader();
        startFieldReach();
        status.setText(" ");
        showTime(time);
        if (planPanel != null) fillTable();
    }

    /** Fetches Gaia stars for the chart's area on the worker; they stay for the rest of the window's life. */
    private void fetchGaia() {
        var centre = chart.centre();
        if (centre == null || inputs.stars() == null) return;
        double width = chart.widthDegrees();
        if (width > MAX_GAIA_WIDTH_DEGREES) {
            status.setText(String.format(Locale.ROOT, "Zoom the chart in to at most %.1f° across to fetch Gaia stars.", MAX_GAIA_WIDTH_DEGREES));
            return;
        }
        var point = scene == null ? null : scene.point();
        double magnitude = point != null && point.predictedMagnitude() != null && Double.isFinite(point.predictedMagnitude())
                ? Math.max(14, Math.min(19, point.predictedMagnitude() + 1)) : 17;
        SkyField field = squareField(centre, width);
        gaiaButton.setEnabled(false);
        status.setText(String.format(Locale.ROOT, "Fetching Gaia stars to G %.1f…", magnitude));
        fetch(() -> {
            List<SkyCatalogue.Star> fetched;
            String problem = null;
            try {
                fetched = inputs.stars().fetch(field, magnitude);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                fetched = null;
                problem = failure.getMessage();
            }
            List<SkyCatalogue.Star> result = fetched;
            String message = problem;
            SwingUtilities.invokeLater(() -> {
                gaiaButton.setEnabled(true);
                if (result == null) {
                    status.setText("Gaia stars could not be fetched: " + message);
                    return;
                }
                gaia = List.copyOf(result);
                gaiaLimit = magnitude;
                gaiaCentre = centre;
                gaiaWidthDegrees = width;
                status.setText(result.size() + " Gaia stars fetched.");
                showTime(time);
            });
        });
    }

    /** A square field of a width in degrees around a direction. */
    static SkyField squareField(RecoveryEphemeris.Direction centre, double widthDegrees) {
        SkyField field = new SkyField();
        field.centerRa = centre.ra();
        field.centerDec = centre.dec();
        field.widthDeg = widthDegrees;
        field.heightDeg = widthDegrees;
        field.cornerRa = new double[4];
        field.cornerDec = new double[4];
        double half = widthDegrees / 2 * 60 * Math.sqrt(2);
        double[] angles = {315, 45, 135, 225};
        for (int i = 0; i < 4; i++) {
            var corner = RecoveryEphemeris.offsetDirection(centre, half, angles[i]);
            field.cornerRa[i] = corner.ra();
            field.cornerDec[i] = corner.dec();
        }
        return field;
    }

    // Test access.

    /** Waits until the worker has finished what was asked of it and the window has shown the result. */
    void awaitWork() throws Exception {
        for (int round = 0; round < 3; round++) {
            fetcher.submit(() -> { }).get(60, TimeUnit.SECONDS);
            worker.submit(() -> { }).get(60, TimeUnit.SECONDS);
            if (SwingUtilities.isEventDispatchThread()) return;
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    FindOrb.Orbit activeOrbit() { return activeOrbit; }
    int activeNights() { return activeNights; }
    FollowUpSkyViews.Scene scene() { return scene; }
    FollowUpForecast.Limit limit() { return limit; }
    List<FollowUpForecast.Window> windows() { return windows; }
    Instant time() { return time; }
    Instant searchableUntil() { return searchableUntil; }
    RecoveryEphemeris.Direction gaiaCentre() { return gaiaCentre; }
    String detailsText() { return details.getText(); }
    String headerText() { return header.getText(); }
    FollowUpSkyViews.Dome dome() { return dome; }
    FollowUpSkyViews.Chart chart() { return chart; }
    FollowUpSkyViews.Timeline timeline() { return timeline; }
    JTabbedPane tabs() { return tabs; }
    JPanel tablePanel() { return tablePanel; }
    SessionSearchPanel searchPanel() { return searchPanel; }
    JTextField latitudeField() { return latitudeField; }
    ObservingSite site() { return forecast.site(); }
    double cameraWidth() { return cameraWidth; }
    double cameraHeight() { return cameraHeight; }
    JTextField longitudeField() { return longitudeField; }
    JTextField fieldWidthField() { return fieldWidth; }
    JTextField fieldHeightField() { return fieldHeight; }
}
