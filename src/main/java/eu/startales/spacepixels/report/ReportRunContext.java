package eu.startales.spacepixels.report;

import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import java.util.Arrays;
import java.util.Objects;
import eu.startales.spacepixels.detection.VariableStarOverlay;

/** Run-owned site/WCS/catalogue snapshot resolved before detection; it owns metadata and retains no image buffers. */
public final class ReportRunContext {
    private final DetectionRunOptions options;
    private final FitsFileInformation[] files;
    private final DetectionReportAstrometry.Context astrometry;
    private final PlateSolutionCorrection correction;
    private final SessionCatalogue catalogue;
    private final eu.startales.spacepixels.solarsystem.SolarSystemObjects solarSystem;
    private final eu.startales.spacepixels.detection.ExcludedAreas excludedAreas;
    private final eu.startales.spacepixels.detection.FrameExclusions excludedFrames;

    /**
     * Resolves the correction and the catalogue once against privately copied FITS metadata: from {@code sky} when it
     * is the sky data of the frames' folder, otherwise from that folder's files.
     */
    private ReportRunContext(DetectionRunOptions options, FitsFileInformation[] files, SkySnapshot sky) {
        this.options = Objects.requireNonNull(options);
        this.files = snapshot(files);
        java.io.File directory = Arrays.stream(this.files).filter(Objects::nonNull)
                .map(FitsFileInformation::getFilePath).filter(Objects::nonNull)
                .map(path -> new java.io.File(path).getAbsoluteFile().getParentFile()).findFirst().orElse(null);
        boolean fromSession = sky != null && sky.belongsTo(directory);
        var loadedCorrection = fromSession ? sky.correction() : directory == null ? null : PlateSolutionCorrection.load(directory);
        this.correction = loadedCorrection == null ? null : loadedCorrection.copy();
        this.astrometry = AstrometryContextFactory.buildContext(this.files, options.applicationConfig(), this.correction);
        this.catalogue = fromSession ? SessionCatalogue.of(this.files, astrometry, folder -> sky.catalogue())
                : SessionCatalogue.load(this.files, astrometry);
        var predictions = fromSession ? sky.solarSystem() : directory == null ? null
                : eu.startales.spacepixels.solarsystem.SolarSystemStore.load(directory);
        var first = Arrays.stream(this.files).filter(Objects::nonNull).findFirst().orElse(null);
        if (predictions != null && first != null && astrometry.getTransformer() != null
                && eu.startales.spacepixels.skycatalog.SkyField.of(astrometry.getTransformer(), first.getSizeWidth(), first.getSizeHeight()).isSameFieldAs(predictions.field)) {
            // Predictions have public mutable lists; detach them before callbacks or workers can see later edits.
            var json = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create();
            this.solarSystem = json.fromJson(json.toJson(predictions), eu.startales.spacepixels.solarsystem.SolarSystemObjects.class);
        } else this.solarSystem = null;
        this.excludedAreas = eu.startales.spacepixels.detection.ExcludedAreas.ofRun(this.files, sky);
        this.excludedFrames = eu.startales.spacepixels.detection.FrameExclusions.ofRun(this.files, sky);
    }

    /** The frames the user left out, captured at admission; none when there are none. */
    public eu.startales.spacepixels.detection.FrameExclusions excludedFrames() {
        return excludedFrames;
    }

    /** The rectangles this run leaves out of detection, captured at admission; empty when there are none. */
    public java.util.List<io.github.ppissias.jtransient.engine.ExcludedArea> excludedAreas() {
        return excludedAreas == null ? java.util.List.of() : excludedAreas.areas();
    }

    /** The captured excluded areas with their frame size, for the report; null when there are none. */
    public eu.startales.spacepixels.detection.ExcludedAreas excludedAreaSet() {
        return excludedAreas == null || excludedAreas.isEmpty() ? null : excludedAreas;
    }

    /**
     * Captures the run's context when it is admitted, before callbacks or engine work can see later edits; the
     * correction and the catalogue are read from the frames' folder once. Used by headless runs.
     */
    public static ReportRunContext capture(DetectionRunOptions options, FitsFileInformation[] files) {
        return new ReportRunContext(options, files, null);
    }

    /**
     * As {@link #capture(DetectionRunOptions, FitsFileInformation[])}, but with the session's correction and catalogue
     * when the frames are in the session's folder, so the run uses what the window shows, saved or not.
     */
    public static ReportRunContext capture(DetectionRunOptions options, FitsFileInformation[] files, SkySnapshot sky) {
        return new ReportRunContext(options, files, sky);
    }

    /** Returns the immutable application options used by this run. */
    public DetectionRunOptions options() {
        return options;
    }

    /** Returns independent metadata copies so callers cannot mutate the context or its astrometry timestamps. */
    public FitsFileInformation[] filesInformation() {
        return snapshot(files);
    }

    /** Builds the viewer's detached candidate labels from the same catalogue/WCS snapshot used by the report. */
    public eu.startales.spacepixels.detection.VariableStarOverlay variableStarOverlay(io.github.ppissias.jtransient.engine.PipelineResult result) {
        return eu.startales.spacepixels.detection.VariableStarOverlay.from(result, files, astrometry.getTransformer(), catalogue.catalogue);
    }

    /** Supplies the resolved astrometry to report writers without another correction-file lookup. */
    DetectionReportAstrometry.Context astrometry() {
        return astrometry;
    }

    /** Supplies the plate correction snapshot captured at run admission, or null when none existed. */
    PlateSolutionCorrection correction() {
        return correction;
    }

    /** Supplies the privately loaded catalogue, including an explicit absent catalogue, without rereading disk. */
    SessionCatalogue catalogue() {
        return catalogue;
    }

    /** Predictions privately captured at admission; report code only reads this snapshot. */
    eu.startales.spacepixels.solarsystem.SolarSystemObjects solarSystem() { return solarSystem; }

    /** Copies only metadata while preserving null slots used by component-level report callers. */
    private static FitsFileInformation[] snapshot(FitsFileInformation[] files) {
        return files == null ? new FitsFileInformation[0] : files.clone();

    }
}
