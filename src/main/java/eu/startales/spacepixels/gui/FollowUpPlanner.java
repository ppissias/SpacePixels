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
     * kept, such as a trial orbit). {@code listing} puts the object on the follow-up list (null where it cannot be
     * listed, such as a trial orbit). {@code config} gives the application settings, for preparing and solving a
     * few frames in the Search a session tab (null where frames cannot be prepared there).
     */
    record Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
                  ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
                  MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
                  Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
                  FollowUpList.Listing listing, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
                  java.util.function.DoubleSupplier cloudSpread) {
        /** Convenience constructor reading {@code faintMoverCloudSpread} from the saved detection profile. */
        Inputs(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
               ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observed,
               MpcItfCatalog.FindingMatches itf, Instant itfSnapshot, Consumer<String> savePlan,
               Consumer<Instant> open3d, StarFetcher stars, boolean faintMover, SessionSearchPanel.Keeper recovered,
               FollowUpList.Listing listing, java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config) {
            this(id, orbit, samples, nights, latest, site, camera, observed, itf, itfSnapshot, savePlan, open3d,
                    stars, faintMover, recovered, listing, config, SessionSearchPanel::savedProfileCloudSpread);
        }
    }

    /** The largest chart, in degrees across, for which Gaia stars are fetched. */
    static final double MAX_GAIA_WIDTH_DEGREES = 1.5;
    private static final Duration PLAY_STEP = Duration.ofMinutes(10);
    /** How long the time must rest before the plan table follows it. */
    private static final int TABLE_DELAY_MILLIS = 300;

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

    private final FollowUpSkyViews.Dome dome = new FollowUpSkyViews.Dome();
    private final FollowUpSkyViews.Chart chart = new FollowUpSkyViews.Chart();
    private final FollowUpSkyViews.Timeline timeline = new FollowUpSkyViews.Timeline(this::showTime);
    private final JTabbedPane tabs = new JTabbedPane();
    private final JPanel tablePanel = new JPanel(new BorderLayout());
    private final SessionSearchPanel searchPanel;
    private final JLabel header = new JLabel();
    private final JLabel details = new JLabel();
    private final JLabel status = new JLabel(" ");
    private final JTextField timeField = new JTextField(17);
    private final JTextField latitudeField = new JTextField(7);
    private final JTextField longitudeField = new JTextField(7);
    private final JTextField altitudeField = new JTextField(5);
    private final JTextField fieldWidth = new JTextField(5);
    private final JTextField fieldHeight = new JTextField(5);
    private final JToggleButton play = new JToggleButton("Play");
    private final JButton gaiaButton = new JButton("Fetch Gaia stars");
    private final JButton listButton = new JButton("Add to follow-up list");
    private final Timer player;
    private final Timer tableDelay;
    private RecoveryPlanner.PlanPanel planPanel;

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

    FollowUpPlanner(Window owner, Inputs inputs) {
        super(owner, "Follow-up planner · " + inputs.id(), ModalityType.MODELESS);
        this.inputs = inputs;
        this.activeOrbit = inputs.orbit();
        this.activeSamples = inputs.samples() == null ? List.of() : List.copyOf(inputs.samples());
        this.activeNights = inputs.nights();
        this.activeLatest = inputs.latest();
        this.activeObserved = inputs.observed() == null ? List.of() : List.copyOf(inputs.observed());
        this.forecast = new FollowUpForecast(activeOrbit, activeSamples, inputs.site(), activeLatest, activeNights);
        this.time = activeLatest;
        var camera = inputs.camera();
        cameraWidth = camera != null && camera.hasFov() ? camera.fovWidthArcmin() : Double.NaN;
        cameraHeight = camera != null && camera.hasFov() ? camera.fovHeightArcmin() : Double.NaN;
        var listing = inputs.listing();
        if (listing != null && listing.fromReport()) {
            // A listed object opened from its report takes the report's fit, which may include newer nights.
            syncListedEntry();
        }
        this.searchPanel = new SessionSearchPanel(() -> new TargetedSearch.Fitted(activeOrbit, activeSamples), () -> forecast.site(),
                inputs.id(), inputs.recovered(), inputs.config(), this::installUpdatedFit, inputs.cloudSpread());
        player = new Timer(150, e -> step());
        tableDelay = new Timer(TABLE_DELAY_MILLIS, e -> fillTable());
        tableDelay.setRepeats(false);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        build();
        fillSite(inputs.site());
        fillCamera();
        pack();
        setLocationRelativeTo(owner);
        startForecast(null);
    }

    private void build() {
        header.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(6), UiStyle.space(8), UiStyle.space(4), UiStyle.space(8)));
        tabs.addTab("Sky from your site", dome);
        tabs.addTab("Field chart", chart);
        tabs.addTab("Plan table", tablePanel);
        tabs.addTab("Search a session", searchPanel);
        tabs.setToolTipTextAt(0, "The whole sky from the observing site at the chosen time: zenith in the middle, north up, east left");
        tabs.setToolTipTextAt(1, "Around the prediction: the possible positions, the 3σ ellipse, the camera's field and the night's path; the mouse wheel zooms");
        tabs.setToolTipTextAt(2, "The pointings as text, to copy or save, from the chosen time");
        tabs.setToolTipTextAt(3, "Search a later session's frames for the object along its prediction, also where it was not detected");
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedComponent() == tablePanel) fillTable();
        });

        details.setVerticalAlignment(SwingConstants.TOP);
        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(4), UiStyle.space(8), UiStyle.space(4), UiStyle.space(8)));
        details.setAlignmentX(LEFT_ALIGNMENT);
        side.add(details);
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
        listButton.setVisible(inputs.listing() != null);
        listButton.addActionListener(e -> toggleListed());
        showListed();
        for (JButton button : List.of(copy, orbit3d, gaiaButton, listButton)) {
            button.setAlignmentX(LEFT_ALIGNMENT);
            side.add(button);
            side.add(Box.createVerticalStrut(UiStyle.space(4)));
        }

        side.add(Box.createVerticalStrut(UiStyle.space(8)));
        side.add(section("Observing site"));
        JPanel site = row(new JLabel("Lat"), latitudeField, new JLabel("Lon"), longitudeField, new JLabel("Alt m"), altitudeField);
        side.add(site);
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
        side.add(row(applySite, reportSite));

        side.add(Box.createVerticalStrut(UiStyle.space(8)));
        side.add(section("Camera field (arcmin)"));
        fieldWidth.setToolTipText("The field's width, in arcminutes, of the camera you will observe with");
        fieldHeight.setToolTipText("The field's height, in arcminutes");
        JButton applyCamera = new JButton("Use");
        applyCamera.addActionListener(e -> applyCamera());
        side.add(row(fieldWidth, new JLabel("×"), fieldHeight, applyCamera));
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
        content.add(header, BorderLayout.NORTH);
        content.add(tabs, BorderLayout.CENTER);
        JScrollPane sideScroll = new JScrollPane(side);
        sideScroll.setBorder(BorderFactory.createEmptyBorder());
        sideScroll.setPreferredSize(new Dimension(UiStyle.space(330), 10));
        content.add(sideScroll, BorderLayout.EAST);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        updateHeader();
    }

    private static JLabel section(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UiStyle.sectionFont());
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }

    private static JPanel row(JComponent... components) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), UiStyle.space(2)));
        row.setAlignmentX(LEFT_ALIGNMENT);
        for (JComponent component : components) row.add(component);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    /** Whether the object is on the follow-up list. */
    boolean listed() {
        var listing = inputs.listing();
        return listing != null && listing.list().contains(listing.key());
    }

    /** Adds the object to the follow-up list (with active site, camera and orbit), or removes it. */
    private void toggleListed() {
        var listing = inputs.listing();
        if (listing == null) return;
        try {
            if (listed()) listing.list().remove(listing.key());
            else listing.list().put(currentListEntry(Instant.now()));
        } catch (java.io.IOException failed) {
            JOptionPane.showMessageDialog(this, "The follow-up list cannot be saved: " + failed.getMessage(), "Follow-up list",
                    JOptionPane.WARNING_MESSAGE);
        }
        showListed();
    }

    /** Returns the active camera context reflecting any user overrides in the planner fields. */
    private RecoveryPlanner.CameraContext currentCamera() {
        double fwhm = inputs.camera() == null ? Double.NaN : inputs.camera().fwhmArcsec();
        return Double.isFinite(cameraWidth) && Double.isFinite(cameraHeight)
                ? new RecoveryPlanner.CameraContext(cameraWidth, cameraHeight, fwhm)
                : inputs.camera();
    }

    /** Builds a {@link FollowUpList.Entry} reflecting the planner's active orbit, site, camera and observations. */
    private FollowUpList.Entry currentListEntry(Instant now) {
        return FollowUpList.entry(inputs.listing(), activeOrbit, activeSamples, activeNights, activeLatest,
                forecast.site(), currentCamera(), activeObserved, inputs.faintMover(), now);
    }

    /** Updates an existing follow-up list entry with the planner's current state without adding unlisted objects. */
    private void syncListedEntry() {
        var listing = inputs.listing();
        if (listing == null) return;
        try {
            listing.list().update(currentListEntry(Instant.now()));
        } catch (java.io.IOException failed) {
            java.util.logging.Logger.getLogger(FollowUpPlanner.class.getName()).warning("The follow-up list was not updated: " + failed.getMessage());
        }
    }

    /** Replaces the active orbit and ensemble after a linked recovery refits, refreshing forecast, table and list entry. */
    void installUpdatedFit(SessionSearchPanel.LinkOutcome outcome) {
        if (outcome == null || outcome.orbit() == null) return;
        activeOrbit = outcome.orbit();
        activeSamples = outcome.samples();
        activeNights = outcome.nights();
        if (outcome.latest() != null) activeLatest = outcome.latest();
        if (!outcome.observed().isEmpty()) activeObserved = outcome.observed();
        forecast = new FollowUpForecast(activeOrbit, activeSamples, forecast.site(), activeLatest, activeNights);
        planPanel = null;
        syncListedEntry();
        updateHeader();
        startForecast(time != null && !time.isBefore(activeLatest) ? time : null);
        if (tabs.getSelectedComponent() == tablePanel) fillTable();
    }

    private void showListed() {
        boolean listed = listed();
        listButton.setText(listed ? "Remove from follow-up list" : "Add to follow-up list");
        listButton.setToolTipText(listed ? "Take the object off the follow-up list in the main window"
                : "Keep the object on the follow-up list in the main window, to plan it again without opening its report");
    }

    JButton listButton() { return listButton; }

    @Override public void dispose() {
        player.stop();
        tableDelay.stop();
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
                showTime(keep != null ? keep : firstDark(current.latest().plus(Duration.ofHours(1))));
            });
        });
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
        time = timeline.clamp(requested).truncatedTo(ChronoUnit.MINUTES);
        timeline.time(time);
        // The plan table follows once the time rests, keeping its step and rows.
        if (tabs.getSelectedComponent() == tablePanel) tableDelay.restart();
        timeField.setText(time.truncatedTo(ChronoUnit.SECONDS).toString());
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
                dome.show(next);
                chart.show(next);
                details.setText(detailsHtml(next));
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
        if (limit != null) text.append(" · followed until ").append(FollowUpSkyViews.TIME.format(limit.end()))
                .append(" (").append(escape(limit.reason())).append(")");
        if (!forecast.hasUncertainty()) text.append("<br>Sky uncertainty unavailable for this fit: only nominal positions are shown.");
        else if (forecast.oneNight()) text.append("<br>One night only: the possible positions come from that night's short arc. "
                + "Their ellipse is usually larger than the real uncertainty, though the object may also lie outside it.");
        header.setText(text.append("</html>").toString());
    }

    private String detailsHtml(FollowUpSkyViews.Scene shown) {
        var point = shown.point();
        StringBuilder s = new StringBuilder("<html><b>").append(FollowUpSkyViews.TIME.format(shown.time())).append("</b><br>");
        if (point == null) return s.append("The orbit cannot be propagated to this time.</html>").toString();
        var d = point.direction();
        s.append(String.format(Locale.ROOT, "RA %s · Dec %s (J2000)<br>%.5f° %+.5f°<br>",
                WcsCoordinateTransformer.formatRa(d.ra()), WcsCoordinateTransformer.formatDec(d.dec()), d.ra(), d.dec()));
        s.append(String.format(Locale.ROOT, "Motion %.2f″/min toward PA %.0f°<br>", point.motion(), point.pa()));
        if (point.altitude() != null) {
            boolean up = forecast.observable(shown.time(), d);
            s.append(String.format(Locale.ROOT, "Altitude %+.0f°, azimuth %.0f°%s<br>", point.altitude(), point.azimuth(),
                    up ? " · <b>observable</b>" : ""));
            s.append("Sun ").append(String.format(Locale.ROOT, "%+.0f° ", point.sunAltitude()))
                    .append(RecoveryEphemeris.twilightLabel(point.sunAltitude()).toLowerCase(Locale.ROOT)).append("<br>");
        } else {
            s.append("Geocentric: no site for altitude and darkness<br>");
        }
        s.append(String.format(Locale.ROOT, "Moon %.0f° away, %.0f %% lit<br>", point.moonSeparationDeg(), point.moonIlluminationPercent()));
        if (point.predictedMagnitude() != null && Double.isFinite(point.predictedMagnitude())) {
            s.append(String.format(Locale.ROOT, "Predicted V %.1f<br>", point.predictedMagnitude()));
        } else if (point.deltaMagnitude() != null && Double.isFinite(point.deltaMagnitude())) {
            s.append(String.format(Locale.ROOT, "%+.1f mag from the latest observation<br>", point.deltaMagnitude()));
        }
        var ellipse = point.ellipse();
        if (ellipse != null) {
            s.append("<br><b>Uncertainty (3σ)</b><br>");
            s.append(String.format(Locale.ROOT, "±%s × ±%s, long axis at PA %.0f°<br>",
                    arc(ellipse.semiMajorArcmin()), arc(ellipse.semiMinorArcmin()), ellipse.paDegrees()));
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

    /**
     * Shows the plan from the chosen time. The table is built once per site and camera; a new time only moves its start,
     * so the step and rows the user chose stay.
     */
    private void fillTable() {
        tableDelay.stop();
        if (planPanel != null) {
            planPanel.startAt(time);
            return;
        }
        tablePanel.removeAll();
        var camera = Double.isFinite(cameraWidth)
                ? new RecoveryPlanner.CameraContext(cameraWidth, cameraHeight,
                inputs.camera() == null ? Double.NaN : inputs.camera().fwhmArcsec()) : null;
        planPanel = RecoveryPlanner.panel(inputs.id(), activeOrbit, activeSamples, activeNights,
                activeLatest.toEpochMilli(), forecast.site(), inputs.itf(), inputs.itfSnapshot(), camera, time,
                inputs.savePlan());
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
            site = new ObservingSite(latitude, SkyMath.normalizeSignedDegrees(longitude), altitude,
                    sameSite(inputs.site(), latitude, longitude) ? inputs.site().source() : "Follow-up planner");
        } catch (NumberFormatException invalid) {
            status.setText("Enter the latitude and longitude in degrees (north and east positive).");
            return;
        }
        forecast = forecast.at(site);
        planPanel = null;
        status.setText(" ");
        syncListedEntry();
        startForecast(time);
        if (tabs.getSelectedComponent() == tablePanel) fillTable();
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
            cameraWidth = width;
            cameraHeight = height;
            planPanel = null;
            status.setText(" ");
            syncListedEntry();
            showTime(time);
            if (tabs.getSelectedComponent() == tablePanel) fillTable();
        } catch (NumberFormatException invalid) {
            status.setText("Enter the camera's field in arcminutes, such as 60 × 40.");
        }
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
    JTextField longitudeField() { return longitudeField; }
    JTextField fieldWidthField() { return fieldWidth; }
    JTextField fieldHeightField() { return fieldHeight; }
}
