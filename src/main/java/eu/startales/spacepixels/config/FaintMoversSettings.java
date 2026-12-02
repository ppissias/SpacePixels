package eu.startales.spacepixels.config;

import io.github.ppissias.jtransient.config.DetectionConfig;

import java.util.List;

/** Visible controls for the optional digital-tracking stage; scientific rules belong to JTransient. */
public final class FaintMoversSettings {
    /** Display labels for {@link DetectionConfig#faintMoverMode} values 0 to 3. */
    public static final String[] MODE_NAMES = {"Off", "Point", "Trailed", "Both"};

    public static final DetectionSetting<Integer> MODE = new DetectionSetting<>(
            "faintMoverMode", "Faint-mover search", "",
            "Choose which experimental digital-tracking searches run (needs at least 8 kept frames with capture times in one session): "
                    + "Off skips digital tracking; Point searches point-like movers (up to about 2 star widths per exposure); "
                    + "Trailed searches short trails (about 2 to 6 star widths per exposure, about five times slower); "
                    + "Both runs Point and then Trailed in the same run. Results are unverified candidates; known-object predictions are used only for comparisons.",
            false, Integer.class, DetectionConfig::effectiveFaintMoverMode, (c, v) -> c.faintMoverMode = v);
    public static final DetectionSetting<Double> MIN_DISPLACEMENT = new DetectionSetting<>(
            "faintMoverMinDisplacementFwhm", "Slowest motion", "",
            "Smallest rate searched, in arcsec/min when WCS and session times are available. The lower bound is 2 star widths over the session; "
                    + "slower sources can disappear into the static reference. Before a run the seeing and retained time span are estimated. "
                    + "Without WCS the rate uses px/min; without timing it uses FWHM/session. The report gives the measured search domain.",
            false, Double.class, c -> c.faintMoverMinDisplacementFwhm, (c, v) -> c.faintMoverMinDisplacementFwhm = v);
    public static final DetectionSetting<Boolean> AUTO_MAX_SPEED = new DetectionSetting<>(
            "faintMoverAutoMaxSpeed", "Automatic fastest motion", "",
            "Let the run choose the fastest motion: 2 star widths per exposure, the fastest a mover stays point-like at, lowered "
                    + "when the motion limit of the CPU or GPU, the memory, or the time limit requires it. The time limit never lowers it "
                    + "below Fastest motion, which is also used when the frames have no exposure times. The report says what set it. "
                    + "Untick to search up to Fastest motion.",
            false, Boolean.class, c -> c.faintMoverAutoMaxSpeed, (c, v) -> c.faintMoverAutoMaxSpeed = v);
    public static final DetectionSetting<Double> MAX_SPEED = new DetectionSetting<>(
            "faintMoverMaxSpeedPixelsPerMinute", "Fastest motion", "",
            "Largest rate searched when Automatic fastest motion is off or the frames have no exposure times, in arcsec/min when WCS is available, otherwise px/min. With the automatic speed, the time limit never lowers it below this. When it is not above the slowest rate, the run skips the search. "
                    + "The profile preserves the pixel rate; the default is 1 px/min converted through this field's WCS. "
                    + "Cost grows approximately with the square of the maximum speed.",
            false, Double.class, c -> c.faintMoverMaxSpeedPixelsPerMinute, (c, v) -> c.faintMoverMaxSpeedPixelsPerMinute = v);
    public static final DetectionSetting<Double> MIN_SCORE = new DetectionSetting<>(
            "faintMoverMinScore", "Minimum score", "",
            "Higher is stricter. This is an empirical stacked-signal score, not a calibrated significance or an identity probability. "
                    + "Stellar residuals and other artifacts can still appear.",
            false, Double.class, c -> c.faintMoverMinScore, (c, v) -> c.faintMoverMinScore = v);
    public static final DetectionSetting<Boolean> FRAME_LIMIT = new DetectionSetting<>(
            "enableFaintMoverFrameLimit", "Reject few-frame candidates", "",
            "Reject a candidate whose score comes from a few frames: no frame may add more than the path's typical frame "
                    + "plus three frame noises, and the score must still reach the minimum. A real faint mover is about equally "
                    + "faint in every frame; faint star tails that a run of frames shares, for example from wind or a mount "
                    + "movement, are not. On by default; switch it off only to compare.",
            true, Boolean.class, c -> c.enableFaintMoverFrameLimit, (c, v) -> c.enableFaintMoverFrameLimit = v);
    public static final DetectionSetting<Double> CLOUD_SPREAD = new DetectionSetting<>(
            "faintMoverCloudSpread", "Allow for clouds above", "",
            "How much the frames' transparency may vary before the point search allows for clouds, as the standard deviation "
                    + "of the share of starlight each frame shows over its median. Through clouds, faint stars and galaxies "
                    + "change brightness between frames and leave false slow candidates; above this the point search scales the "
                    + "static sky to each frame's transparency and weights cloudy frames less, which takes 1.2 to 2 times as "
                    + "long. Clear sessions measure below 0.05, hazy ones up to about 0.2; false candidates appeared from "
                    + "0.24. 0 always allows for clouds. The trailed search does not use cloud correction.",
            true, Double.class, c -> c.faintMoverCloudSpread, (c, v) -> c.faintMoverCloudSpread = v);
    public static final DetectionSetting<Integer> SEARCH_SPEED = new DetectionSetting<>(
            "faintMoverSearchSpeed", "Search speed", "",
            "How much cheaper the first pass, which tries every motion, may be. Normal adds every pixel of every frame. "
                    + "Fast (the default) adds 2 x 2 pixels when stars are wide and consecutive frames close in time, where "
                    + "little signal is lost; it can miss about one candidate in 50 to 100 close to the limits. Faster adds them "
                    + "also for narrower stars and wider time steps; it can miss more candidates close to the limits. Every "
                    + "candidate is still scored and checked on all frames at full resolution, so scores mean the same.",
            false, Integer.class, c -> c.faintMoverSearchSpeed, (c, v) -> c.faintMoverSearchSpeed = v);
    public static final DetectionSetting<Double> TIME_LIMIT = new DetectionSetting<>(
            "faintMoverMaxSeconds", "Time limit (minutes)", "",
            "Shared search time budget for both CPU and GPU (displayed in minutes, stored in seconds). Stopped searches report partial coverage.",
            false, Double.class, c -> c.faintMoverMaxSeconds, (c, v) -> c.faintMoverMaxSeconds = v);

    /** Prevents construction of the fixed definitions. */
    private FaintMoversSettings() { }

    /** Returns all bindings in display order; Auto-Tune preserves these values. */
    public static List<DetectionSetting<?>> all() {
        return List.of(MODE, MIN_DISPLACEMENT, AUTO_MAX_SPEED, MAX_SPEED, MIN_SCORE, FRAME_LIMIT, CLOUD_SPREAD, SEARCH_SPEED, TIME_LIMIT);
    }
}
