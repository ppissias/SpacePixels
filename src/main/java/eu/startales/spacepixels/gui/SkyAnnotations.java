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

import eu.startales.spacepixels.session.SkyCatalogueModel;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyProjection;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;

/**
 * The Catalog annotations section of a frame viewer (key A): the session's sky catalogue (stars, variable stars and
 * deep-sky objects) and its predicted asteroids and comets drawn on the frame, one row per kind, inline display filter
 * sliders under Known stars, Known variables and Known asteroids &amp; comets, and the object under the cursor named
 * in the readout. Asteroids and comets are placed where JPL predicts them at the middle of each frame's exposure, so
 * they move from frame to frame. The viewers only show the catalogue and the predictions; both are fetched in the main
 * window. When either arrives while the viewer is open, the switch becomes available and a note says so, but nothing
 * changes on the frame until it is turned on. Below the rows, "Align markers to corrected plate solution" (key C)
 * switches the session's correction to the Gaia stars on or off, for all viewers at once and for what else uses the
 * plate solution. While the section's switch is off, its other controls are disabled.
 */
final class SkyAnnotations {

    static final String NOT_FETCHED_TIP = "Fetch Sky Catalogue or Fetch Asteroids and Comets in the main window (2 Astrometry) first.";
    /** Marks are kept for this many plate solutions; aligned frames usually share one. */
    private static final int CACHED_SOLUTIONS = 3;
    private static final Color NOTICE_COLOR = new Color(255, 200, 80);
    private static final String SWITCH_ON_FIRST = "<html>%s<br><i>Not available: switch on Catalog annotations first.</i></html>";
    private static final String STAR_TIP = "<html>The faintest stars shown (Gaia G, or V for named stars).<br>"
            + "Rightmost shows every star fetched; unknown magnitudes stay visible.<br>"
            + "A display filter: the catalogue, detection and reports are not changed.</html>";
    private static final String VARIABLE_MAG_TIP = "<html>The faintest variable stars shown, by catalogue brightest magnitude.<br>"
            + "Rightmost shows every variable fetched; unknown magnitudes stay visible.<br>"
            + "A display filter: the catalogue, detection and reports are not changed.</html>";
    private static final String VARIABLE_CHANGE_TIP = "<html>Minimum estimated magnitude change during this session, from catalogued amplitude and period.<br>"
            + "Rightmost shows every variable fetched; sliding left hides variables with smaller or unknown change.<br>"
            + "Does not predict eclipse timing. A display filter: detection and reports are not changed.</html>";
    private static final String SOLAR_TIP = "<html>The faintest asteroids and comets shown, by predicted V (a comet's total magnitude).<br>"
            + "Rightmost shows every object fetched; unknown magnitudes stay visible.<br>"
            + "A display filter: the predictions, detection and reports are not changed.</html>";
    private static final List<ViewerLayer> ROWS = List.of(ViewerLayer.KNOWN_STARS, ViewerLayer.KNOWN_VARIABLES,
            ViewerLayer.DEEP_SKY, ViewerLayer.SOLAR_SYSTEM);

    private final FrameView view;
    private final ViewerLayerState state;
    /** Isolated preferences node for tests, or null to use {@link ViewerAnnotationPreferences#storage()}. */
    private final Preferences preferenceStorage;
    private final JCheckBox annotateSwitch = SidePanelIcons.onOff("Show catalog annotations");
    private final JLabel hint = new JLabel();
    private final Map<ViewerLayer, LayerRow> rows = new EnumMap<>(ViewerLayer.class);
    private ViewerAnnotationPreferences preferences = ViewerAnnotationPreferences.DEFAULT;
    private final JCheckBox correctBox = new JCheckBox("Align markers to corrected plate solution");
    private final JLabel correctHint = new JLabel("Uses the plate solution corrected to the Gaia stars.");
    private final JLabel notice = new JLabel(" ");
    /** Inline filter sliders under their respective rows; rightmost shows every fetched object. */
    private final JLabel starTitle = new JLabel("Faintest");
    private final JSlider starSlider = new JSlider(0, 1, 1);
    private final JLabel starLimit = new JLabel(" ");
    private final JPanel starFilter = new JPanel();
    private final JLabel variableMagTitle = new JLabel("Faintest");
    private final JSlider variableMagSlider = new JSlider(0, 1, 1);
    private final JLabel variableMagLimit = new JLabel(" ");
    private final JPanel variableMagFilter = new JPanel();
    private final JLabel variableChangeTitle = new JLabel("Change");
    private final JSlider variableChangeSlider = new JSlider(0, 1, 1);
    private final JLabel variableChangeLimit = new JLabel(" ");
    private final JPanel variableChangeFilter = new JPanel();
    private final JLabel solarTitle = new JLabel("Faintest");
    private final JSlider solarSlider = new JSlider(0, 1, 1);
    private final JLabel solarLimit = new JLabel(" ");
    private final JPanel solarFilter = new JPanel();
    /** Magnitude ranges, {brightest, faintest} in half magnitudes; null without any finite magnitude. */
    private int[] starRange;
    private int[] variableMagRange;
    private int[] solarRange;
    /** Descending minimum-change thresholds in magnitudes for the current session; null when unavailable. */
    private double[] variableChangeThresholds;
    /** Set while a slider is moved by the code, not by the user. */
    private boolean settingSlider;
    private final SidePanelSection section;
    private final Runnable catalogueListener = this::catalogueChanged;
    private final Runnable correctionListener = this::correctionChanged;
    /** Told when the plate solution in use changes, so the viewer can update its cursor readout. */
    private Runnable onSolutionChanged = () -> { };
    /** Marks per plate solution, by the file that holds it; the least recently used is dropped. */
    private final Map<String, List<SkyMark>> marksBySolution = new LinkedHashMap<String, List<SkyMark>>(4, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<SkyMark>> eldest) {
            return size() > CACHED_SOLUTIONS;
        }
    };

    private FitsFileInformation[] files;
    private FitsFileInformation shownInfo;
    private SkyCatalogue catalogue;
    /** The session's predicted asteroids and comets, or null. */
    private SolarSystemObjects solarSystem;
    private boolean attached;
    private SkyCatalogueModel model = new SkyCatalogueModel();
    /** Whether the session has a correction that can be switched, whatever the section's switch; for the notes when one arrives. */
    private boolean correctionUsable;

    /** Creates viewer-owned controls, restoring display preferences without changing the session catalogue. */
    SkyAnnotations(FrameView view, ViewerLayerState state) {
        this(view, state, null);
    }

    /** Creates viewer-owned controls backed by {@code preferenceStorage} (or shared preferences when null). */
    SkyAnnotations(FrameView view, ViewerLayerState state, Preferences preferenceStorage) {
        this.view = view;
        this.state = state;
        this.preferenceStorage = preferenceStorage;
        try {
            preferences = ViewerAnnotationPreferences.load(storage());
        } catch (RuntimeException unavailable) {
            notice.setText("Cannot load annotation preferences; defaults are in use.");
        }
        view.setSkyPreferences(effectivePreferences());
        annotateSwitch.addActionListener(e -> state.setVisible(ViewerLayer.CATALOGUE, annotateSwitch.isSelected()));
        correctBox.addActionListener(e -> setCorrection(correctBox.isSelected()));
        notice.setForeground(NOTICE_COLOR);
        hint.setForeground(UiStyle.helpColor());
        correctHint.setForeground(UiStyle.helpColor());
        correctHint.setBorder(BorderFactory.createEmptyBorder(0, correctBox.getIconTextGap() + UiStyle.space(20), 0, 0));

        buildFilters();
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        addLeft(body, hint);
        for (ViewerLayer layer : ROWS) {
            LayerRow row = new LayerRow(layer, state, null, 0);
            rows.put(layer, row);
            addLeft(body, row);
            if (layer == ViewerLayer.KNOWN_STARS) {
                addLeft(body, starFilter);
            } else if (layer == ViewerLayer.KNOWN_VARIABLES) {
                addLeft(body, variableMagFilter);
                addLeft(body, variableChangeFilter);
            } else if (layer == ViewerLayer.SOLAR_SYSTEM) {
                addLeft(body, solarFilter);
            }
        }
        body.add(Box.createVerticalStrut(UiStyle.space(6)));
        addLeft(body, correctBox);
        addLeft(body, correctHint);
        addLeft(body, notice);
        section = new SidePanelSection("Catalog annotations", body)
                .addHeaderControl(annotateSwitch);
        updateEnabled();
        updateRows(null);
    }

    private Preferences storage() {
        return preferenceStorage != null ? preferenceStorage : ViewerAnnotationPreferences.storage();
    }

    /** Configures all four inline filter rows with matching indentation and aligned title widths. */
    private void buildFilters() {
        int titleWidth = Math.max(starTitle.getPreferredSize().width, variableChangeTitle.getPreferredSize().width);
        buildFilterRow(starFilter, starTitle, titleWidth, starSlider, starLimit,
                "Faintest star shown", STAR_TIP, this::starSliderMoved);
        buildFilterRow(variableMagFilter, variableMagTitle, titleWidth, variableMagSlider, variableMagLimit,
                "Faintest variable star shown", VARIABLE_MAG_TIP, this::variableMagSliderMoved);
        buildFilterRow(variableChangeFilter, variableChangeTitle, titleWidth, variableChangeSlider, variableChangeLimit,
                "Minimum variable star change in this session", VARIABLE_CHANGE_TIP, this::variableChangeSliderMoved);
        buildFilterRow(solarFilter, solarTitle, titleWidth, solarSlider, solarLimit,
                "Faintest asteroid or comet shown", SOLAR_TIP, this::solarSliderMoved);
    }

    private static void buildFilterRow(JPanel row, JLabel title, int titleWidth, JSlider slider, JLabel readout,
                                       String accessibleName, String tooltip, Runnable onChange) {
        title.setForeground(UiStyle.helpColor());
        title.setLabelFor(slider);
        title.setToolTipText(tooltip);
        Dimension labelSize = new Dimension(titleWidth, title.getPreferredSize().height);
        title.setMinimumSize(labelSize);
        title.setPreferredSize(labelSize);
        title.setMaximumSize(labelSize);
        readout.setForeground(UiStyle.helpColor());
        slider.setOpaque(false);
        slider.setFocusable(false);
        slider.getAccessibleContext().setAccessibleName(accessibleName);
        slider.setToolTipText(tooltip);
        slider.addChangeListener(e -> onChange.run());
        row.setOpaque(false);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setBorder(BorderFactory.createEmptyBorder(0, UiStyle.space(28), UiStyle.space(2), 0));
        row.add(title);
        row.add(Box.createHorizontalStrut(UiStyle.space(6)));
        row.add(slider);
        row.add(Box.createHorizontalStrut(UiStyle.space(6)));
        row.add(readout);
        row.setVisible(false);
    }

    /**
     * The Gaia G and named-star V magnitudes of {@code catalogue}, {brightest, faintest} in half magnitudes
     * (rounded outwards, at least half a magnitude apart); null without any finite star magnitude.
     */
    static int[] starMagnitudeRange(SkyCatalogue catalogue) {
        if (catalogue == null) {
            return null;
        }
        double brightest = Double.POSITIVE_INFINITY, faintest = Double.NEGATIVE_INFINITY;
        for (SkyCatalogue.Star star : catalogue.stars) {
            if (star == null || !Double.isFinite(star.g)) continue;
            brightest = Math.min(brightest, star.g);
            faintest = Math.max(faintest, star.g);
        }
        for (SkyCatalogue.NamedStar named : catalogue.namedStars) {
            if (named == null || !Double.isFinite(named.vmag)) continue;
            brightest = Math.min(brightest, named.vmag);
            faintest = Math.max(faintest, named.vmag);
        }
        return halfMagnitudeRange(brightest, faintest);
    }

    /**
     * The catalogue brightest magnitudes ({@code max}) of {@code catalogue.variables}, {brightest, faintest} in half
     * magnitudes (rounded outwards, at least half a magnitude apart); null without any finite variable magnitude.
     */
    static int[] variableMagnitudeRange(SkyCatalogue catalogue) {
        if (catalogue == null) {
            return null;
        }
        double brightest = Double.POSITIVE_INFINITY, faintest = Double.NEGATIVE_INFINITY;
        for (SkyCatalogue.VariableStar variable : catalogue.variables) {
            if (variable == null || variable.max == null || !Double.isFinite(variable.max)) continue;
            brightest = Math.min(brightest, variable.max);
            faintest = Math.max(faintest, variable.max);
        }
        return halfMagnitudeRange(brightest, faintest);
    }

    /**
     * Descending minimum-change thresholds in magnitudes for {@code catalogue.variables} over {@code spanMillis};
     * null when no catalogue, no positive span, or no variable reaches the smallest threshold step.
     */
    static double[] variableChangeThresholds(SkyCatalogue catalogue, long spanMillis) {
        return catalogue == null ? null : VariableSessionVariation.sliderThresholds(catalogue.variables, spanMillis);
    }

    /**
     * The predicted magnitudes of {@code objects}, {brightest, faintest} in half magnitudes (rounded outwards, at
     * least half a magnitude apart); null without predictions or without any magnitude.
     */
    static int[] magnitudeRange(SolarSystemObjects objects) {
        if (objects == null || objects.bodies == null) return null;
        double brightest = Double.POSITIVE_INFINITY, faintest = Double.NEGATIVE_INFINITY;
        for (SolarSystemObjects.Body body : objects.bodies) {
            if (body == null || body.samples == null) continue;
            for (SolarSystemObjects.Sample sample : body.samples) {
                if (sample.magnitude == null || !Double.isFinite(sample.magnitude)) continue;
                brightest = Math.min(brightest, sample.magnitude);
                faintest = Math.max(faintest, sample.magnitude);
            }
        }
        return halfMagnitudeRange(brightest, faintest);
    }

    private static int[] halfMagnitudeRange(double brightest, double faintest) {
        if (!Double.isFinite(brightest)) {
            return null;
        }
        int low = (int) Math.floor(brightest * 2), high = (int) Math.ceil(faintest * 2);
        return new int[]{low, Math.max(high, low + 1)};
    }

    /** Effective filter preferences; ignores saved {@code minVariableChange} while the Change slider is hidden. */
    private ViewerAnnotationPreferences effectivePreferences() {
        return variableChangeThresholds == null
                ? preferences.withMinVariableChange(ViewerAnnotationPreferences.NO_CHANGE_LIMIT)
                : preferences;
    }

    /** Updates all four filter sliders for the current catalogue, predictions and session span. */
    private void refreshFilters() {
        starRange = starMagnitudeRange(catalogue);
        variableMagRange = variableMagnitudeRange(catalogue);
        variableChangeThresholds = variableChangeThresholds(catalogue, sessionSpanMillis());
        solarRange = magnitudeRange(solarSystem);
        refreshMagnitudeFilter(starFilter, starSlider, starLimit, starRange, preferences.faintestStar());
        refreshMagnitudeFilter(variableMagFilter, variableMagSlider, variableMagLimit, variableMagRange, preferences.faintestVariable());
        refreshVariableChangeFilter();
        refreshMagnitudeFilter(solarFilter, solarSlider, solarLimit, solarRange, preferences.faintestSolarSystem());
        view.setSkyPreferences(effectivePreferences());
    }

    private void refreshMagnitudeFilter(JPanel row, JSlider slider, JLabel readout, int[] range, double limit) {
        row.setVisible(range != null);
        if (range == null) {
            return;
        }
        settingSlider = true;
        try {
            slider.setMinimum(range[0]);
            slider.setMaximum(range[1]);
            boolean showAll = limit >= ViewerAnnotationPreferences.NO_LIMIT || limit >= range[1] / 2.0;
            slider.setValue(showAll ? range[1]
                    : (int) Math.max(range[0], Math.min(range[1], Math.round(limit * 2))));
        } finally {
            settingSlider = false;
        }
        showMagnitudeLimit(readout, range, limit);
    }

    private void refreshVariableChangeFilter() {
        double[] thresholds = variableChangeThresholds;
        variableChangeFilter.setVisible(thresholds != null);
        if (thresholds == null) {
            return;
        }
        double saved = preferences.minVariableChange();
        settingSlider = true;
        try {
            variableChangeSlider.setMinimum(0);
            variableChangeSlider.setMaximum(thresholds.length);
            if (saved <= ViewerAnnotationPreferences.NO_CHANGE_LIMIT) {
                variableChangeSlider.setValue(thresholds.length);
            } else {
                int best = 0;
                double bestDiff = Math.abs(thresholds[0] - saved);
                for (int i = 1; i < thresholds.length; i++) {
                    double diff = Math.abs(thresholds[i] - saved);
                    if (diff < bestDiff) {
                        best = i;
                        bestDiff = diff;
                    }
                }
                variableChangeSlider.setValue(best);
            }
        } finally {
            settingSlider = false;
        }
        showVariableChangeLimit(saved);
    }

    private void starSliderMoved() {
        if (settingSlider || starRange == null) return;
        double limit = sliderMagnitude(starSlider, starRange);
        showMagnitudeLimit(starLimit, starRange, limit);
        applySliderPreference(starSlider, preferences.withFaintestStar(limit));
    }

    private void variableMagSliderMoved() {
        if (settingSlider || variableMagRange == null) return;
        double limit = sliderMagnitude(variableMagSlider, variableMagRange);
        showMagnitudeLimit(variableMagLimit, variableMagRange, limit);
        applySliderPreference(variableMagSlider, preferences.withFaintestVariable(limit));
    }

    private void variableChangeSliderMoved() {
        if (settingSlider || variableChangeThresholds == null) return;
        int value = variableChangeSlider.getValue();
        double minChange = value >= variableChangeThresholds.length
                ? ViewerAnnotationPreferences.NO_CHANGE_LIMIT
                : variableChangeThresholds[value];
        showVariableChangeLimit(minChange);
        applySliderPreference(variableChangeSlider, preferences.withMinVariableChange(minChange));
    }

    /** The user moved the asteroid slider: the marks follow at once, and the choice is saved when released. */
    private void solarSliderMoved() {
        if (settingSlider || solarRange == null) return;
        double limit = sliderMagnitude(solarSlider, solarRange);
        showMagnitudeLimit(solarLimit, solarRange, limit);
        applySliderPreference(solarSlider, preferences.withFaintestSolarSystem(limit));
    }

    private static double sliderMagnitude(JSlider slider, int[] range) {
        int value = slider.getValue();
        return value >= range[1] ? ViewerAnnotationPreferences.NO_LIMIT : value / 2.0;
    }

    private void applySliderPreference(JSlider slider, ViewerAnnotationPreferences updated) {
        if (slider.getValueIsAdjusting()) {
            preferences = updated;
            view.setSkyPreferences(effectivePreferences());
            apply();
        } else {
            updatePreferences(updated);
        }
    }

    private static void showMagnitudeLimit(JLabel readout, int[] range, double limit) {
        boolean showAll = limit >= ViewerAnnotationPreferences.NO_LIMIT || limit >= range[1] / 2.0;
        readout.setText(showAll ? String.format(Locale.US, "all (to %.1f)", range[1] / 2.0)
                : String.format(Locale.US, "%.1f", limit));
    }

    private void showVariableChangeLimit(double minChange) {
        int value = variableChangeSlider.getValue();
        if (variableChangeThresholds == null || value >= variableChangeThresholds.length
                || minChange <= ViewerAnnotationPreferences.NO_CHANGE_LIMIT) {
            variableChangeLimit.setText("all");
        } else {
            variableChangeLimit.setText(String.format(Locale.US, "≥ %.2f mag", minChange));
        }
    }

    private static void addLeft(JPanel panel, JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(component);
    }

    /** Runs when the plate solution in use changes (the correction is switched on or off, or a new one arrives). */
    void setOnSolutionChanged(Runnable onSolutionChanged) {
        this.onSolutionChanged = onSolutionChanged;
    }

    /** The section for the viewer's side panel. */
    SidePanelSection section() {
        return section;
    }

    /** Starts following the session's catalogue; {@code files} are the frames, which can share a plate solution. */
    void bind(SkyCatalogueModel catalogueModel) {
        if (model == catalogueModel) return;
        detach();
        model = java.util.Objects.requireNonNull(catalogueModel);
        updateEnabled();
    }

    void attach(FitsFileInformation[] files) {
        this.files = files == null ? null : files.clone();
        if (!attached) {
            model.addListener(catalogueListener);
            model.addCorrectionListener(correctionListener);
            attached = true;
        }
        catalogue = model.get();
        solarSystem = model.getSolarSystem();
        marksBySolution.clear();
        notice.setText(" ");
        refreshFilters();
        updateEnabled();
    }

    /** Stops following the catalogue and lets go of the marks, when the viewer closes. */
    void detach() {
        model.removeListener(catalogueListener);
        model.removeCorrectionListener(correctionListener);
        attached = false;
        files = null;
        shownInfo = null;
        catalogue = null;
        solarSystem = null;
        marksBySolution.clear();
        refreshFilters();
        view.setSkyMarks(null, 0);
        updateRows(null);
    }

    /** The viewer now shows this frame. */
    void showFrame(FitsFileInformation info) {
        shownInfo = info;
        apply();
    }

    /** Replaces a session frame's metadata after a WCS write and refreshes sky marks and solution listeners. */
    void replaceFrame(FitsFileInformation previous, FitsFileInformation updated) {
        if (files != null && previous != null && updated != null) {
            for (int i = 0; i < files.length; i++) {
                if (files[i] == previous || sameFrame(files[i], previous)) {
                    files[i] = updated;
                }
            }
        }
        if (shownInfo == previous || sameFrame(shownInfo, previous)) {
            shownInfo = updated;
        }
        marksBySolution.clear();
        refreshFilters();
        apply();
        onSolutionChanged.run();
    }

    private static boolean sameFrame(FitsFileInformation first, FitsFileInformation second) {
        return first != null && second != null
                && first.getFilePath() != null
                && first.getFilePath().equals(second.getFilePath());
    }

    /** Key A. */
    void toggle() {
        if (annotateSwitch.isEnabled()) {
            state.toggleVisible(ViewerLayer.CATALOGUE);
        }
    }

    /** Key C. */
    void toggleCorrection() {
        if (correctBox.isEnabled()) {
            setCorrection(!model.isCorrectionEnabled());
        }
    }

    /** The shared layer state changed, possibly in another viewer: show it and draw the marks again. */
    void layersChanged() {
        updateEnabled();
        rows.values().forEach(LayerRow::refresh);
        if (isShowing()) {
            notice.setText(" ");
        }
        apply();
    }

    private void setCorrection(boolean enabled) {
        try {
            model.setCorrectionEnabled(enabled);
        } catch (java.io.IOException e) {
            notice.setText("Cannot save the setting: " + e.getMessage());
        }
        correctBox.setSelected(model.isCorrectionEnabled());
    }

    /** "  · NGC 2264 · open cluster" for the object under the cursor while annotations are on, else "". */
    String describe(Point pixel) {
        if (!isShowing() || pixel == null) {
            return "";
        }
        SkyMark mark = view.skyMarkAt(pixel);
        return mark == null ? "" : "  · " + mark.description;
    }

    boolean isShowing() {
        return state.isVisible(ViewerLayer.CATALOGUE);
    }

    /** Freezes this frame's currently enabled projected catalogue marks on the EDT, without changing the viewer. */
    List<SkyMark> exportMarks(FitsFileInformation info) {
        if (!isShowing() || !hasContent()) return List.of();
        List<SkyMark> marks = marksFor(info);
        return marks == null ? List.of() : List.copyOf(marks);
    }

    private void apply() {
        List<SkyMark> marks = hasContent() && shownInfo != null ? marksFor(shownInfo) : null;
        view.setSkyMarks(isShowing() ? marks : null, starLimit());
        updateRows(marks);
    }

    /** The count of each kind on the frame shown, within the active display filters, or why a kind is not available. */
    private void updateRows(List<SkyMark> marks) {
        ViewerAnnotationPreferences active = effectivePreferences();
        Map<ViewerLayer, Integer> counts = new EnumMap<>(ViewerLayer.class);
        if (marks != null) {
            for (SkyMark mark : marks) {
                if (active.includes(mark)) counts.merge(ViewerLayer.of(mark.kind), 1, Integer::sum);
            }
        }
        for (ViewerLayer layer : ROWS) {
            boolean fetched = layer == ViewerLayer.SOLAR_SYSTEM ? solarSystem != null : catalogue != null;
            String count = !fetched ? "not fetched" : marks == null ? " " : String.valueOf(counts.getOrDefault(layer, 0));
            rows.get(layer).setAvailable(fetched, count, fetched ? describeRow(layer)
                    : layer == ViewerLayer.SOLAR_SYSTEM ? "Fetch Asteroids and Comets in the main window (2 Astrometry) first."
                    : "Fetch Sky Catalogue in the main window (2 Astrometry) first.");
        }
        int orange = 0;
        if (marks != null) {
            for (SkyMark mark : marks) {
                if (mark.periodWithinSession && active.includes(mark)) {
                    orange++;
                }
            }
        }
        rows.get(ViewerLayer.KNOWN_VARIABLES).setInfo(PeriodWithinSession.note(
                catalogue != null, marks != null, orange, sessionSpanMillis()));
    }

    /** The session's observing span, or a negative value when no frame has an observation time. */
    private long sessionSpanMillis() {
        long[] span = files == null ? null : SolarSystemQuery.observingSpan(files);
        return span == null ? -1 : span[1] - span[0];
    }

    private static String describeRow(ViewerLayer layer) {
        return switch (layer) {
            case KNOWN_STARS -> "Gaia stars and named stars (SIMBAD); the cross grows with the brightness.";
            case KNOWN_VARIABLES -> "Known variable stars from the AAVSO VSX.";
            case DEEP_SKY -> "Galaxies, nebulae and clusters from SIMBAD, drawn at their catalogued size.";
            case SOLAR_SYSTEM -> "Where JPL predicts the known asteroids and comets at the middle of each exposure, with their paths.";
            default -> layer.title;
        };
    }

    /** Applies this viewer's filters immediately and persists them for viewers opened later. */
    private void updatePreferences(ViewerAnnotationPreferences updated) {
        preferences = updated;
        view.setSkyPreferences(effectivePreferences());
        apply();
        try {
            preferences.save(storage());
        } catch (RuntimeException unavailable) {
            notice.setText("Annotation preferences apply here but could not be saved.");
        }
    }

    private void catalogueChanged() {
        SkyCatalogue previousCatalogue = catalogue;
        SolarSystemObjects previousSolarSystem = solarSystem;
        catalogue = model.get();
        solarSystem = model.getSolarSystem();
        marksBySolution.clear();
        refreshFilters();
        updateEnabled();
        // Labels already on are replaced in place; otherwise the frame stays as it is and the note offers them.
        apply();
        if (!isShowing()) {
            if (solarSystem != null && solarSystem != previousSolarSystem) {
                notice.setText("Asteroids and comets ready · A shows them");
            } else if (catalogue != null && catalogue != previousCatalogue) {
                notice.setText("Sky catalogue ready · A shows it");
            }
        }
    }

    /** Whether there is anything to annotate: the sky catalogue, the predicted asteroids and comets, or both. */
    private boolean hasContent() {
        return catalogue != null || solarSystem != null;
    }

    /** The star depth of the catalogue, which sizes the star marks; 0 without a catalogue. */
    private double starLimit() {
        return catalogue == null ? 0 : catalogue.starMagnitudeLimit;
    }

    private void correctionChanged() {
        marksBySolution.clear();
        boolean wasUsable = correctionUsable;
        updateEnabled();
        apply();
        onSolutionChanged.run();
        if (!wasUsable && correctionUsable && !correctBox.isSelected()) {
            notice.setText("Plate solution check ready" + (isShowing() ? " · C corrects it" : ""));
        } else if (!wasUsable && correctBox.isSelected()) {
            notice.setText("Plate solution corrected · " + model.getCorrection().improvementText() + (isShowing() ? " · C switches it off" : ""));
        }
        if (model.getSaveFailure() != null) {
            notice.setText("Cannot save the correction: " + model.getSaveFailure().getMessage() + "; it stays in use until SpacePixels closes.");
        }
    }

    WcsSolutionResolver.ResolvedWcsSolution solutionFor(FitsFileInformation info) {
        return WcsSolutionResolver.resolve(info, files, model.getCorrection());
    }

    private void updateEnabled() {
        eu.startales.spacepixels.platesolve.PlateSolutionCorrection correction = model.getCorrection();
        boolean showing = isShowing();
        correctionUsable = !model.isClosed() && correction != null && correction.isNeeded();
        correctBox.setEnabled(correctionUsable && showing);
        correctBox.setSelected(correction != null && correction.enabled);
        correctHint.setEnabled(correctBox.isEnabled());
        if (correction == null) {
            correctBox.setToolTipText("<html>Use the plate solution corrected to the Gaia stars (C).<br><i>Not available: "
                    + "it is worked out after Fetch Sky Catalogue, in the background.</i></html>");
        } else if (!correction.isNeeded()) {
            correctBox.setToolTipText(String.format(java.util.Locale.US, "<html>Use the plate solution corrected to the Gaia stars (C)."
                    + "<br><i>Not needed: the FITS header solution already matches the stars (%.2f px median).</i></html>",
                    correction.beforeMedianPx));
        } else if (!showing) {
            correctBox.setToolTipText(SWITCH_ON_FIRST.formatted("Use the plate solution corrected to the Gaia stars (C)."));
        } else {
            correctBox.setToolTipText("<html>Use the plate solution corrected to the Gaia stars (C). Distance from the "
                    + "catalogue stars to the stars<br>in the frames: " + correction.improvementText() + " (median). "
                    + "This applies to all viewers, the cursor RA/Dec<br>and the report of the next Detect Moving Targets; "
                    + "the FITS files are not changed.</html>");
        }
        boolean available = hasContent();
        annotateSwitch.setEnabled(available);
        annotateSwitch.setSelected(showing);
        setFilterEnabled(starTitle, starSlider, starLimit,
                catalogue != null && showing && state.isVisible(ViewerLayer.KNOWN_STARS));
        boolean variablesOn = catalogue != null && showing && state.isVisible(ViewerLayer.KNOWN_VARIABLES);
        setFilterEnabled(variableMagTitle, variableMagSlider, variableMagLimit, variablesOn);
        setFilterEnabled(variableChangeTitle, variableChangeSlider, variableChangeLimit, variablesOn);
        setFilterEnabled(solarTitle, solarSlider, solarLimit,
                solarSystem != null && showing && state.isVisible(ViewerLayer.SOLAR_SYSTEM));
        hint.setText(available ? "Known objects in this field." : "Nothing fetched for this session yet.");
        if (!available) {
            annotateSwitch.setToolTipText("<html>Show the known objects of the field (A).<br><i>Not available: "
                    + NOT_FETCHED_TIP + "</i></html>");
        } else {
            StringBuilder tip = new StringBuilder("<html>Show the known objects of the field (A):");
            if (catalogue != null) {
                tip.append("<br>sky catalogue: ").append(catalogue.summary())
                        .append(catalogue.starSource == null ? "" : ", stars from " + catalogue.starSource);
            }
            if (solarSystem != null) {
                tip.append("<br>predicted by JPL: ").append(solarSystem.summary());
            }
            annotateSwitch.setToolTipText(tip.append(".</html>").toString());
        }
        hint.setToolTipText(annotateSwitch.getToolTipText());
        section.title().setToolTipText(annotateSwitch.getToolTipText());
    }

    private static void setFilterEnabled(JLabel title, JSlider slider, JLabel readout, boolean enabled) {
        title.setEnabled(enabled);
        slider.setEnabled(enabled);
        readout.setEnabled(enabled);
    }

    /**
     * The marks of this frame, from its plate solution (or the one it shares with the aligned frames): the
     * catalogue's, kept per plate solution, and the asteroids and comets at this frame's time.
     */
    private List<SkyMark> marksFor(FitsFileInformation info) {
        if (info == null || !hasContent()) {
            return null;
        }
        WcsSolutionResolver.ResolvedWcsSolution solution;
        try {
            solution = solutionFor(info);
        } catch (Exception e) {
            solution = null;
        }
        if (solution == null) {
            return null;
        }
        List<SkyMark> marks = List.of();
        if (catalogue != null) {
            // A corrected solution differs a little per frame.
            String key = solution.getSourceFileName() + (solution.getTransformer().isCorrected() ? "/" + info.getFileName() : "")
                    + "@" + info.getSizeWidth() + "x" + info.getSizeHeight();
            marks = marksBySolution.get(key);
            if (marks == null) {
                marks = project(catalogue, solution.getTransformer(), info.getSizeWidth(), info.getSizeHeight(),
                        info.getObservationTimestamp(), sessionSpanMillis());
                marksBySolution.put(key, marks);
            }
        }
        if (solarSystem == null) {
            return marks;
        }
        List<SkyMark> all = new ArrayList<>(marks);
        all.addAll(projectSolarSystem(solarSystem, solution.getTransformer(), info.getSizeWidth(), info.getSizeHeight(),
                info.getObservationTimestamp(), info.getExposureDurationMillis()));
        return all;
    }

    // ==========================================
    // PROJECTION
    // ==========================================

    /** Room around the frame in which deep-sky marks are still kept (they can reach in), in frame pixels. */
    private static final double EDGE_ROOM = 40;

    /**
     * The catalogue objects that fall on a frame of this size. Stars are moved from the Gaia epoch to the frame's
     * date ({@code timestampMillis}, or not at all when it is unknown). {@code spanMillis} is the session's
     * observing span; a non-positive value leaves every variable off-white.
     */
    static List<SkyMark> project(SkyCatalogue catalogue, WcsCoordinateTransformer transformer, int width, int height,
                                 long timestampMillis, long spanMillis) {
        List<SkyMark> marks = new ArrayList<>();
        for (SkyCatalogue.DeepSkyObject object : catalogue.deepSky) {
            double[] shape = SkyProjection.deepSkyShape(transformer, object);
            if (shape == null || !onFrame(shape, width, height, shape[2])) {
                continue;
            }
            marks.add(new SkyMark(SkyMark.Kind.DEEP_SKY, shape[0], shape[1], Double.NaN, shape[2], shape[3], shape[4],
                    SkyProjection.deepSkyLabel(object), deepSkyDescription(object)));
        }
        for (SkyCatalogue.NamedStar named : catalogue.namedStars) {
            double[] position = transformer.skyToPixel(named.ra, named.dec);
            if (position == null || !onFrame(position, width, height, -EDGE_ROOM)) {
                continue;
            }
            marks.add(new SkyMark(SkyMark.Kind.NAMED_STAR, position[0], position[1], named.vmag, 0, 0, 0, named.name,
                    String.format(Locale.US, "%s · V %.2f", named.name, named.vmag)));
        }
        for (SkyCatalogue.VariableStar variable : catalogue.variables) {
            double[] position = transformer.skyToPixel(variable.ra, variable.dec);
            if (position == null || !onFrame(position, width, height, -EDGE_ROOM)) {
                continue;
            }
            double sessionChange = VariableSessionVariation.sessionChange(variable, spanMillis);
            marks.add(new SkyMark(SkyMark.Kind.VARIABLE, position[0], position[1],
                    variable.max == null ? Double.NaN : variable.max, 0, 0, 0, variable.name,
                    variableDescription(variable, spanMillis),
                    PeriodWithinSession.qualifies(variable, spanMillis), sessionChange));
        }
        long epochMillis = catalogue.gaiaEpochMillis();
        eu.startales.spacepixels.skycatalog.GaiaRelease release = catalogue.gaiaRelease();
        for (SkyCatalogue.Star star : catalogue.stars) {
            double[] position = SkyProjection.starPixel(transformer, star, timestampMillis, epochMillis);
            if (position == null || !onFrame(position, width, height, -EDGE_ROOM)) {
                continue;
            }
            marks.add(new SkyMark(SkyMark.Kind.STAR, position[0], position[1], star.g, 0, 0, 0,
                    String.format(Locale.US, "%.1f", star.g), starDescription(release, star)));
        }
        return marks;
    }

    /**
     * The predicted asteroids and comets on a frame whose exposure starts at {@code startMillis} (0 or less when
     * unknown) and lasts {@code exposureMillis}: each at the middle of the exposure, with its path over the session,
     * its motion during the exposure and its 3-sigma uncertainty in pixels. An object whose path crosses the frame
     * is kept even when it is elsewhere at this time, unplaced (NaN position).
     */
    static List<SkyMark> projectSolarSystem(SolarSystemObjects objects, WcsCoordinateTransformer transformer, int width,
                                            int height, long startMillis, long exposureMillis) {
        List<SkyMark> marks = new ArrayList<>();
        long exposure = Math.max(0, exposureMillis);
        long middle = startMillis > 0 ? startMillis + exposure / 2 : -1;
        for (SolarSystemObjects.Body body : objects.bodies) {
            List<SolarSystemObjects.Sample> sessionSamples = objects.endMillis > objects.startMillis
                    ? body.samples.stream().filter(sample -> sample.timeMillis >= objects.startMillis - SolarSystemObjects.OBSERVING_SPAN_MARGIN_MILLIS
                            && sample.timeMillis <= objects.endMillis + SolarSystemObjects.OBSERVING_SPAN_MARGIN_MILLIS).toList()
                    : body.samples;
            double[] path = pathOf(sessionSamples, transformer);
            SolarSystemObjects.Position position = middle > 0 ? SolarSystemObjects.positionAt(body, middle) : null;
            double[] pixel = position == null ? null : transformer.skyToPixel(position.ra(), position.dec());
            boolean placed = pixel != null && onFrame(pixel, width, height, -EDGE_ROOM);
            if (!placed && !pathCrosses(path, width, height)) {
                continue;
            }
            double semiMajor = 0;
            double semiMinor = 0;
            double angle = 0;
            double[] trail = null;
            if (placed) {
                double[] ellipse = uncertaintyEllipse(transformer, position, pixel);
                if (ellipse != null) {
                    semiMajor = ellipse[0];
                    semiMinor = ellipse[1];
                    angle = ellipse[2];
                }
                if (exposure > 0) {
                    SolarSystemObjects.Position first = SolarSystemObjects.positionAt(body, startMillis);
                    SolarSystemObjects.Position last = SolarSystemObjects.positionAt(body, startMillis + exposure);
                    double[] from = first == null ? null : transformer.skyToPixel(first.ra(), first.dec());
                    double[] to = last == null ? null : transformer.skyToPixel(last.ra(), last.dec());
                    if (from != null && to != null) {
                        trail = new double[]{from[0], from[1], to[0], to[1]};
                    }
                }
            }
            Double magnitude = position != null ? position.magnitude() : sessionSamples.isEmpty() ? null : sessionSamples.getFirst().magnitude;
            String label = SolarSystemObjects.label(body) + (magnitude == null ? "" : String.format(Locale.US, " %.1f", magnitude));
            marks.add(new SkyMark(SkyMark.Kind.SOLAR_SYSTEM, placed ? pixel[0] : Double.NaN, placed ? pixel[1] : Double.NaN,
                    magnitude == null ? Double.NaN : magnitude, semiMajor, semiMinor, angle, label,
                    solarSystemDescription(body, position, placed), path, trail));
        }
        return marks;
    }

    /** The observing-span samples in frame pixels; extended clock samples and positions outside the projection are left out. */
    private static double[] pathOf(List<SolarSystemObjects.Sample> samples, WcsCoordinateTransformer transformer) {
        double[] path = new double[samples.size() * 2];
        int length = 0;
        for (SolarSystemObjects.Sample sample : samples) {
            double[] pixel = transformer.skyToPixel(sample.ra, sample.dec);
            if (pixel != null && Double.isFinite(pixel[0]) && Double.isFinite(pixel[1])) {
                path[length++] = pixel[0];
                path[length++] = pixel[1];
            }
        }
        return java.util.Arrays.copyOf(path, length);
    }

    /** Whether a path comes onto the frame: a point on it, or a step whose bounding box overlaps it. */
    private static boolean pathCrosses(double[] path, int width, int height) {
        for (int i = 0; i + 1 < path.length; i += 2) {
            double minX = path[i];
            double maxX = path[i];
            double minY = path[i + 1];
            double maxY = path[i + 1];
            if (i + 3 < path.length) {
                minX = Math.min(minX, path[i + 2]);
                maxX = Math.max(maxX, path[i + 2]);
                minY = Math.min(minY, path[i + 3]);
                maxY = Math.max(maxY, path[i + 3]);
            }
            if (maxX >= -0.5 && minX <= width - 0.5 && maxY >= -0.5 && minY <= height - 0.5) {
                return true;
            }
        }
        return false;
    }

    /**
     * The 3-sigma uncertainty as {semi-major, semi-minor, angle} in frame pixels and radians, from the RA and Dec
     * uncertainties on the sky; null when they are unknown.
     */
    private static double[] uncertaintyEllipse(WcsCoordinateTransformer transformer, SolarSystemObjects.Position position,
                                               double[] pixel) {
        if (position.raSigmaArcsec() == null || position.decSigmaArcsec() == null) {
            return null;
        }
        double cosDec = Math.max(1e-6, Math.cos(Math.toRadians(position.dec())));
        double[] alongRa = transformer.skyToPixel(position.ra() + position.raSigmaArcsec() / 3600.0 / cosDec, position.dec());
        double[] alongDec = transformer.skyToPixel(position.ra(), position.dec() + position.decSigmaArcsec() / 3600.0);
        if (alongRa == null || alongDec == null) {
            return null;
        }
        double raLength = Math.hypot(alongRa[0] - pixel[0], alongRa[1] - pixel[1]);
        double decLength = Math.hypot(alongDec[0] - pixel[0], alongDec[1] - pixel[1]);
        double[] major = raLength >= decLength ? alongRa : alongDec;
        return new double[]{Math.max(raLength, decLength), Math.min(raLength, decLength),
                Math.atan2(major[1] - pixel[1], major[0] - pixel[0])};
    }

    static String solarSystemDescription(SolarSystemObjects.Body body, SolarSystemObjects.Position position, boolean placed) {
        StringBuilder text = new StringBuilder(body.name).append(body.comet ? " · comet" : " · asteroid");
        if (!placed) {
            return text.append(" · elsewhere at this frame's time (path shown)").toString();
        }
        if (position.magnitude() != null) {
            text.append(String.format(Locale.US, body.comet ? " · total magnitude %.1f" : " · V %.1f", position.magnitude()));
        }
        if (position.raSigmaArcsec() != null && position.decSigmaArcsec() != null) {
            double sigma = Math.max(position.raSigmaArcsec(), position.decSigmaArcsec());
            text.append(sigma < 1 ? " · within 1″ (3σ)" : String.format(Locale.US, " · ±%s″ (3σ)", trimNumber(sigma)));
        }
        text.append(body.orbitSolution == null ? " · predicted from JPL's field search (straight-line motion)"
                : " · predicted by JPL Horizons, orbit " + body.orbitSolution);
        if (body.addedBy != null) text.append(" · added by ").append(body.addedBy);
        return text.toString();
    }

    private static boolean onFrame(double[] position, int width, int height, double reach) {
        double room = EDGE_ROOM + reach;
        return position[0] >= -0.5 - room && position[1] >= -0.5 - room
                && position[0] <= width - 0.5 + room && position[1] <= height - 0.5 + room;
    }

    static String starDescription(SkyCatalogue.Star star) {
        String text = String.format(Locale.US, "Gaia G %.1f", star.g);
        return star.bpRp == null ? text : text + String.format(Locale.US, " · BP−RP %.2f", star.bpRp);
    }

    /** Star overlay description including the Gaia release ("Gaia DR4 G 14.2 · BP−RP 0.90"). */
    static String starDescription(eu.startales.spacepixels.skycatalog.GaiaRelease release, SkyCatalogue.Star star) {
        String prefix = release == null ? "Gaia" : release.displayName();
        String text = String.format(Locale.US, "%s G %.1f", prefix, star.g);
        return star.bpRp == null ? text : text + String.format(Locale.US, " · BP−RP %.2f", star.bpRp);
    }

    static String variableDescription(SkyCatalogue.VariableStar variable) {
        return variableDescription(variable, -1);
    }

    /** Variable hover readout, appending the estimated session change when {@code spanMillis > 0} and known. */
    static String variableDescription(SkyCatalogue.VariableStar variable, long spanMillis) {
        StringBuilder text = new StringBuilder(variable.name);
        if (variable.type != null) {
            text.append(" · ").append(variable.type);
        }
        if (variable.max != null) {
            String band = variable.band == null ? "" : " " + variable.band;
            if (variable.min == null) {
                text.append(String.format(Locale.US, " · %.2f%s", variable.max, band));
            } else if (variable.minIsAmplitude) {
                text.append(String.format(Locale.US, " · %.2f%s, amplitude %.2f", variable.max, band, variable.min));
            } else {
                text.append(String.format(Locale.US, " · %.2f–%.2f%s", variable.max, variable.min, band));
            }
        }
        if (variable.periodDays != null) {
            text.append(String.format(Locale.US, " · period %s d", trimNumber(variable.periodDays)));
        }
        String changeNote = VariableSessionVariation.hoverNote(variable, spanMillis);
        if (changeNote != null) {
            text.append(" · ").append(changeNote);
        }
        return text.toString();
    }

    static String deepSkyDescription(SkyCatalogue.DeepSkyObject object) {
        StringBuilder text = new StringBuilder(SkyProjection.deepSkyLabel(object));
        text.append(" · ").append(typeName(object.type));
        if (object.majorArcmin != null && object.majorArcmin > 0) {
            text.append(" · ").append(trimNumber(object.majorArcmin));
            if (object.minorArcmin != null && object.minorArcmin > 0) {
                text.append(" × ").append(trimNumber(object.minorArcmin));
            }
            text.append('′');
        }
        return text.toString();
    }

    static String typeName(String type) {
        return SkyProjection.deepSkyTypeName(type);
    }

    private static String trimNumber(double value) {
        String text = String.format(Locale.US, value >= 100 ? "%.0f" : value >= 10 ? "%.1f" : "%.3f", value);
        if (text.contains(".")) {
            text = text.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return text;
    }
}
