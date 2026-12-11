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
     * kept, such as a trial orbit). {@code setup} gives the saved sites and keeps the planner's choice of site and
     * camera for every object (null where they are not kept). {@code config} gives the application settings, for
     * preparing and solving a few frames in the Search a session tab (null where frames cannot be prepared there).
     * {@code site} and {@code camera} are this report's; {@code linked} names this report's night and gives the linked
     * nights' sites and camera fields, offered beside them.
     */
    record Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
                  ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
                  MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
                  Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
                  SetupStore setup, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
                  java.util.function.DoubleSupplier cloudSpread, PlannerSetup.Nights linked) {
        Inputs {
            if (linked == null) linked = PlannerSetup.Nights.NONE;
        }

        /** Without other nights to offer. */
        Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
               ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
               MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
               Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
               SetupStore setup, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
               java.util.function.DoubleSupplier cloudSpread) {
            this(id, orbit, samples, nights, latest, site, camera, observed, itf, itfSnapshot, savePlan, open3d,
                    stars, faintMover, recovered, setup, config, cloudSpread, PlannerSetup.Nights.NONE);
        }

        /** Convenience constructor reading {@code faintMoverCloudSpread} from the saved detection profile. */
        Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
               ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
               MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
               Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
               SetupStore setup, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config) {
            this(id, orbit, samples, nights, latest, site, camera, observed, itf, itfSnapshot, savePlan, open3d,
                    stars, faintMover, recovered, setup, config, SessionSearchPanel::savedProfileCloudSpread, PlannerSetup.Nights.NONE);
        }
    }

    /**
     * The planner's choice of site and camera, kept for every object, and the saved sites of Astrometry Config, which
     * the Asteroids &amp; Comets window keeps in the application settings. Site: empty text for the saved site in use,
     * "saved:" and a saved site's name, or "latitude longitude altitude" typed in the planner; camera: empty text for
     * this report's, or "width height" in arcminutes ({@link PlannerSetup}).
     */
    interface SetupStore {
        String site();
        String camera();
        void saveSite(String site);
        void saveCamera(String camera);

        /** The sites saved in Astrometry Config, the one in use marked. */
        default List<PlannerSetup.SavedSite> savedSites() {
            return List.of();
        }
    }

    /** The choice in the site and camera lists that opens the fields to type one. */
    static final String OTHER = "Other…";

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
    private List<PlannerSetup.SiteOption> siteOptions;
    /** The site planned for; null: geocentric. */
    private PlannerSetup.SiteOption siteChoice;
    private List<PlannerSetup.CameraOption> cameraOptions;
    /** The camera field planned with; null: none known. */
    private PlannerSetup.CameraOption cameraChoice;
    private final JComboBox<Object> siteList = new JComboBox<>();
    private final JComboBox<Object> cameraList = new JComboBox<>();
    private final JPanel typedSite = new JPanel();
    private final JPanel typedCamera = new JPanel();
    private final JButton applySiteButton = new JButton("Apply");
    private final JButton applyCameraButton = new JButton("Apply");
    private final JLabel fittedSites = panelText();
    /** Set while the lists are refilled, so that their selection events change nothing. */
    private boolean fillingLists;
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
        PlannerSetup.Nights linked = inputs.linked();
        siteOptions = PlannerSetup.siteOptions(inputs.setup() == null ? List.of() : inputs.setup().savedSites(),
                reportNightSite(), linked.linkedSites());
        siteChoice = PlannerSetup.openingSite(siteOptions, inputs.setup() == null ? null : inputs.setup().site());
        this.forecast = new FollowUpForecast(activeOrbit, activeSamples, siteChoice == null ? null : siteChoice.site(),
                activeLatest, activeNights);
        this.time = activeLatest;
        cameraOptions = PlannerSetup.cameraOptions(linked.reportNight(), inputs.camera(), linked.linkedCameras());
        cameraChoice = PlannerSetup.openingCamera(cameraOptions, inputs.setup() == null ? null : inputs.setup().camera());
        cameraWidth = cameraChoice == null ? Double.NaN : cameraChoice.width();
        cameraHeight = cameraChoice == null ? Double.NaN : cameraChoice.height();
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
        fillLists();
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
        fitField.setToolTipText("Zoom the chart back to the uncertainty ellipse and the camera fields");
        fitField.addActionListener(e -> chart.fitField());
        JCheckBox samples = new JCheckBox("Orbit samples", true);
        samples.setToolTipText("Show the possible positions from the orbit's ensemble, as dots");
        JCheckBox history = new JCheckBox("Past observations", true);
        history.setToolTipText("Show the object's earlier observations where they lie on the chart");
        JCheckBox path = new JCheckBox("Predicted path", true);
        path.setToolTipText("Show the night's predicted path with its hour marks");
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
        extra.setToolTipText("Show the position in decimal degrees, the Moon, the azimuth, the Sun's altitude and the ellipse's angle");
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
        linked.setToolTipText("The other nights linked to this object, to open a night's report or unlink it");
        linked.setVisible(inputs.recovered() != null && inputs.recovered().canLinkTrack());
        linked.addActionListener(e -> inputs.recovered().showLinkedVisits());
        for (JButton button : List.of(copy, orbit3d, linked)) {
            button.setAlignmentX(LEFT_ALIGNMENT);
            side.add(button);
            side.add(Box.createVerticalStrut(UiStyle.space(4)));
        }

        JToggleButton setupToggle = new JToggleButton("Site & camera");
        setupToggle.setToolTipText("Choose the site and camera field the plan is made for");
        setupToggle.setAlignmentX(LEFT_ALIGNMENT);
        side.add(setupToggle);
        setupSummary.setAlignmentX(LEFT_ALIGNMENT);
        setupSummary.setToolTipText("Where, and with which camera field, the positions, altitudes, dark hours and pointings "
                + "are worked out. The orbit fit is not affected.");
        side.add(setupSummary);
        JPanel setup = new JPanel();
        setup.setLayout(new BoxLayout(setup, BoxLayout.Y_AXIS));
        setup.setAlignmentX(LEFT_ALIGNMENT);
        setup.setVisible(false);
        setupToggle.addActionListener(e -> setup.setVisible(setupToggle.isSelected()));
        side.add(setup);

        setup.add(section("Planning site"));
        listInPanel(siteList, "This report's site · 30.17° S, 70.81° W");
        siteList.addActionListener(e -> {
            if (!fillingLists) chooseSite(siteList.getSelectedItem());
        });
        setup.add(siteList);
        typedSite.setLayout(new BoxLayout(typedSite, BoxLayout.Y_AXIS));
        typedSite.setAlignmentX(LEFT_ALIGNMENT);
        latitudeField.setToolTipText("Latitude in degrees, north positive");
        longitudeField.setToolTipText("Longitude in degrees, east positive");
        altitudeField.setToolTipText("Height above sea level in metres");
        applySiteButton.setToolTipText("Plan for the latitude, longitude and height typed here; kept for every object");
        applySiteButton.addActionListener(e -> applySite());
        typedSite.add(row(new JLabel("Lat"), latitudeField, new JLabel("Lon"), longitudeField, new JLabel("Alt m"), altitudeField));
        typedSite.add(row(applySiteButton));
        setup.add(typedSite);
        fittedSites.setAlignmentX(LEFT_ALIGNMENT);
        setup.add(fittedSites);

        setup.add(Box.createVerticalStrut(UiStyle.space(8)));
        setup.add(section("Camera field"));
        listInPanel(cameraList, "This report's camera · 32.0′ × 24.0′");
        cameraList.addActionListener(e -> {
            if (!fillingLists) chooseCamera(cameraList.getSelectedItem());
        });
        setup.add(cameraList);
        typedCamera.setLayout(new BoxLayout(typedCamera, BoxLayout.Y_AXIS));
        typedCamera.setAlignmentX(LEFT_ALIGNMENT);
        fieldWidth.setToolTipText("The field's width, in arcminutes, of the camera you will observe with");
        fieldHeight.setToolTipText("The field's height, in arcminutes");
        applyCameraButton.setToolTipText("Plan with the camera field typed here; kept for every object");
        applyCameraButton.addActionListener(e -> applyCamera());
        typedCamera.add(row(fieldWidth, new JLabel("×"), fieldHeight, new JLabel("arcmin"), applyCameraButton));
        setup.add(typedCamera);
        javax.swing.event.DocumentListener typing = new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { updateApplyButtons(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { updateApplyButtons(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { updateApplyButtons(); }
        };
        for (JTextField field : List.of(latitudeField, longitudeField, altitudeField, fieldWidth, fieldHeight)) {
            field.getDocument().addDocumentListener(typing);
        }
        if (inputs.setup() != null) {
            JLabel kept = panelText();
            kept.setText("<html>A saved site other than the one in use, and a typed site or camera field, are kept for every "
                    + "object. This report's and the linked nights' sites and fields are used for this object only.</html>");
            kept.setAlignmentX(LEFT_ALIGNMENT);
            setup.add(Box.createVerticalStrut(UiStyle.space(4)));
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
        inspector.setToolTipText("Show or hide the pointing panel on the right");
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
        updateSetupSummary();
    }

    /** The site and camera field planned for, always shown under Site &amp; camera. */
    private void updateSetupSummary() {
        StringBuilder s = new StringBuilder("<html>");
        if (siteChoice == null || forecast.site() == null) {
            s.append("Planning for <b>the Earth's centre</b>: no site is set. Choose or type one under Site &amp; camera "
                    + "for altitudes and dark hours.");
        } else {
            s.append("Planning for <b>").append(escape(siteChoice.title())).append("</b> · ").append(escape(siteChoice.origin()))
                    .append("<br>").append(escape(PlannerSetup.coordinates(siteChoice.site())));
        }
        s.append("<br>Camera field ");
        if (cameraChoice == null) s.append("unknown: type one under Site &amp; camera");
        else s.append("<b>").append(PlannerSetup.field(cameraWidth, cameraHeight)).append("</b> · ").append(escape(cameraChoice.origin()));
        setupSummary.setText(s.append("</html>").toString());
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

    /** This report's night and its site, the first of the nights offered. */
    private PlannerSetup.NightSite reportNightSite() {
        return new PlannerSetup.NightSite(inputs.linked().reportNight(), true, inputs.site());
    }

    /** A list that fills the pointing panel's width and names each choice's origin in its tooltip. */
    private static void listInPanel(JComboBox<Object> list, String prototype) {
        list.setPrototypeDisplayValue(prototype);
        list.setAlignmentX(LEFT_ALIGNMENT);
        list.setMaximumSize(new Dimension(Integer.MAX_VALUE, list.getPreferredSize().height));
        list.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> owner, Object value, int index,
                                                                    boolean selected, boolean focused) {
                super.getListCellRendererComponent(owner, choiceText(value), index, selected, focused);
                setToolTipText(choiceTip(value));
                return this;
            }
        });
    }

    private static String choiceText(Object value) {
        if (value instanceof PlannerSetup.SiteOption site) return site.label();
        if (value instanceof PlannerSetup.CameraOption camera) return camera.label();
        return value == null ? " " : value.toString();
    }

    private static String choiceTip(Object value) {
        if (value instanceof PlannerSetup.SiteOption site) {
            return site.title() + " (" + site.origin() + "): " + PlannerSetup.coordinates(site.site());
        }
        if (value instanceof PlannerSetup.CameraOption camera) {
            return camera.title() + " (" + camera.origin() + "): " + PlannerSetup.field(camera.width(), camera.height());
        }
        return OTHER.equals(value) ? "Type a site or camera field of your own" : null;
    }

    /** Puts the choices in the lists, the ones in use selected, and shows the typing fields where they are needed. */
    private void fillLists() {
        fillingLists = true;
        try {
            siteList.removeAllItems();
            for (var option : siteOptions) siteList.addItem(option);
            if (siteChoice != null && siteChoice.kind() == PlannerSetup.Kind.TYPED) siteList.addItem(siteChoice);
            siteList.addItem(OTHER);
            siteList.setSelectedItem(siteChoice == null ? OTHER : siteChoice);
            siteList.setToolTipText(siteChoice == null
                    ? "The site to plan for: a saved site of Astrometry Config, a night's site, or one you type"
                    : "Planning for " + choiceTip(siteChoice));
            typedSite.setVisible(siteChoice == null || siteChoice.kind() == PlannerSetup.Kind.TYPED);

            cameraList.removeAllItems();
            for (var option : cameraOptions) cameraList.addItem(option);
            if (cameraChoice != null && cameraChoice.kind() == PlannerSetup.Kind.TYPED) cameraList.addItem(cameraChoice);
            cameraList.addItem(OTHER);
            cameraList.setSelectedItem(cameraChoice == null ? OTHER : cameraChoice);
            cameraList.setToolTipText(cameraChoice == null
                    ? "The camera field to plan with: this report's, a linked night's, or one you type"
                    : "Planning with " + choiceTip(cameraChoice));
            typedCamera.setVisible(cameraChoice == null || cameraChoice.kind() == PlannerSetup.Kind.TYPED);
            fittedSites.setText("<html>" + escape(PlannerSetup.fittedSites(reportNightSite(), inputs.linked().linkedSites())) + "</html>");
            fittedSites.setVisible(!PlannerSetup.fittedSites(reportNightSite(), inputs.linked().linkedSites()).isEmpty());
        } finally {
            fillingLists = false;
        }
        updateApplyButtons();
    }

    /** Apply is offered only for a valid site or field that differs from the one in use. */
    private void updateApplyButtons() {
        ObservingSite typed = typedSiteFromFields();
        applySiteButton.setEnabled(typed != null && (forecast.site() == null
                || !PlannerSetup.same(typed, forecast.site())
                || Math.abs(typed.altitudeMeters() - forecast.site().altitudeMeters()) >= 1));
        double[] field = typedCameraFromFields();
        applyCameraButton.setEnabled(field != null && (cameraChoice == null || !cameraChoice.sameField(field[0], field[1])));
    }

    private void chooseSite(Object item) {
        if (item instanceof PlannerSetup.SiteOption option) {
            useSite(option);
        } else if (OTHER.equals(item)) {
            typedSite.setVisible(true);
            fillSite(forecast.site());
            typedSite.revalidate();
            updateApplyButtons();
            latitudeField.requestFocusInWindow();
        }
    }

    private void chooseCamera(Object item) {
        if (item instanceof PlannerSetup.CameraOption option) {
            useCamera(option);
        } else if (OTHER.equals(item)) {
            typedCamera.setVisible(true);
            fillCamera();
            typedCamera.revalidate();
            updateApplyButtons();
            fieldWidth.requestFocusInWindow();
        }
    }

    /** Plans for a site, and keeps the choice for other objects where it is kept ({@link PlannerSetup#keptAfter}). */
    private void useSite(PlannerSetup.SiteOption option) {
        siteChoice = option;
        forecast = forecast.at(option.site());
        status.setText(" ");
        String kept = PlannerSetup.keptAfter(option, siteOptions);
        if (kept != null && inputs.setup() != null) inputs.setup().saveSite(kept);
        fillSite(option.site());
        fillLists();
        updateSetupSummary();
        startForecast(time);
        if (planPanel != null) fillTable();
    }

    /** Plans for the site typed in the fields; a site already in the list is chosen as that entry. */
    void applySite() {
        ObservingSite typed = typedSiteFromFields();
        if (typed == null) {
            status.setText("Enter the latitude and longitude in degrees (north and east positive).");
            return;
        }
        for (var option : siteOptions) {
            if (PlannerSetup.same(option.site(), typed) && Math.abs(option.site().altitudeMeters() - typed.altitudeMeters()) < 1) {
                useSite(option);
                return;
            }
        }
        useSite(PlannerSetup.typed(typed));
    }

    private ObservingSite typedSiteFromFields() {
        try {
            double latitude = Double.parseDouble(latitudeField.getText().trim());
            double longitude = Double.parseDouble(longitudeField.getText().trim());
            String altitudeText = altitudeField.getText().trim();
            double altitude = altitudeText.isEmpty() ? 0 : Double.parseDouble(altitudeText);
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || !Double.isFinite(altitude)
                    || Math.abs(latitude) > 90 || Math.abs(longitude) > 360) {
                return null;
            }
            return new ObservingSite(latitude, SkyMath.normalizeSignedDegrees(longitude), altitude, PlannerSetup.TYPED_SOURCE);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private double[] typedCameraFromFields() {
        try {
            double width = Double.parseDouble(fieldWidth.getText().trim());
            double height = Double.parseDouble(fieldHeight.getText().trim());
            return width > 0 && height > 0 && Double.isFinite(width) && Double.isFinite(height) ? new double[]{width, height} : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    /** Plans with the camera field typed in the fields (this report's when it is the same field). */
    void applyCamera() {
        double[] field = typedCameraFromFields();
        if (field == null) {
            status.setText("Enter the camera's field in arcminutes, such as 60 × 40.");
            return;
        }
        useCamera(PlannerSetup.typedCamera(field[0], field[1], cameraOptions));
    }

    /** Goes back to this report's camera field, for this and every other object. */
    void useReportCamera() {
        for (var option : cameraOptions) {
            if (option.thisReport()) {
                useCamera(option);
                return;
            }
        }
    }

    /** Plans with a camera field, and keeps the choice for other objects where it is kept. */
    private void useCamera(PlannerSetup.CameraOption option) {
        cameraChoice = option;
        cameraWidth = option.width();
        cameraHeight = option.height();
        String kept = PlannerSetup.keptAfter(option);
        if (kept != null && inputs.setup() != null) inputs.setup().saveCamera(kept);
        fillCamera();
        fillLists();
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
    JComboBox<Object> siteList() { return siteList; }
    JComboBox<Object> cameraList() { return cameraList; }
    String setupSummaryText() { return setupSummary.getText(); }
    String fittedSitesText() { return fittedSites.getText(); }
    boolean applySiteEnabled() { return applySiteButton.isEnabled(); }
}
