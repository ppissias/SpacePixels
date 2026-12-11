/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.SkyMath;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The Follow-up planner's predictions for one fitted object: how long after its latest observation the prediction stays
 * usable ({@link #limit}), when it is dark and the object is up, the predicted position with the ensemble's positions at
 * a chosen time, and the object's path across a night. The site may be null, for geocentric predictions without dark
 * windows. Not thread-safe; the planner uses one on its worker thread.
 */
public final class FollowUpForecast {
    /** The lowest altitude, in degrees, at which the object counts as observable. */
    public static final double MIN_ALTITUDE_DEGREES = 15;
    /** The highest Sun altitude, in degrees, that counts as dark (astronomical twilight's end). */
    public static final double DARK_SUN_ALTITUDE_DEGREES = -18;

    /** When the prediction stops being usable, and why. */
    public record Limit(Instant end, String reason) { }

    /** An interval in which it is dark and the object is at least {@value #MIN_ALTITUDE_DEGREES}° up. */
    public record Window(Instant start, Instant end) { }

    /** A position on the object's path at a time. */
    public record PathPoint(Instant time, RecoveryEphemeris.Direction direction) { }

    private static final Duration PATH_STEP = Duration.ofMinutes(10);
    private static final Duration DIRECTION_STEP = Duration.ofHours(2);

    private final FindOrb.Orbit orbit;
    private final List<FindOrb.Orbit> samples;
    private final ObservingSite site;
    private final Instant latest;
    private final int nights;

    /**
     * @param samples the fit's recovery ensemble (empty for none: there is then no uncertainty)
     * @param latest  the latest observation used in the fit
     * @param nights  the number of nights in the fit
     */
    public FollowUpForecast(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, ObservingSite site, Instant latest, int nights) {
        this.orbit = orbit;
        this.samples = samples == null ? List.of() : List.copyOf(samples);
        this.site = site;
        this.latest = latest;
        this.nights = nights;
    }

    public FindOrb.Orbit orbit() { return orbit; }
    public ObservingSite site() { return site; }
    public Instant latest() { return latest; }
    public int nights() { return nights; }
    /** Whether the fit has one night only: its ensemble can miss plausible positions. */
    public boolean oneNight() { return nights <= 1; }
    /** Whether the fit has an ensemble, so the prediction has an uncertainty. */
    public boolean hasUncertainty() { return !samples.isEmpty(); }

    /** The same forecast from another site (null for geocentric). */
    public FollowUpForecast at(ObservingSite otherSite) {
        return new FollowUpForecast(orbit, samples, otherSite, latest, nights);
    }

    /** The prediction at a time, with the ensemble's positions; null when the orbit cannot be propagated. */
    public RecoveryEphemeris.Prediction predict(Instant time) {
        return RecoveryEphemeris.prediction(orbit, samples, time, site, latest);
    }

    /**
     * When the prediction stops being usable: the first time its 3σ semi-major axis passes
     * {@value PredictionReach#PLANNING_LIMIT_DEGREES}°, found to the hour, or {@value PredictionReach#PLANNING_LIMIT_DAYS}
     * days after the latest observation, or where the orbit can no longer be propagated. Without an ensemble the day
     * limit applies. {@code cancelled} is asked between predictions; a cancelled search returns null.
     */
    public Limit limit(BooleanSupplier cancelled) {
        Instant last = latest.plus(Duration.ofDays(PredictionReach.PLANNING_LIMIT_DAYS));
        if (samples.isEmpty()) return new Limit(last, PredictionReach.PLANNING_LIMIT_DAYS + " days (sky uncertainty unavailable)");
        double limitArcmin = PredictionReach.PLANNING_LIMIT_DEGREES * 60;
        Instant usable = latest;
        for (int day = 1; day <= PredictionReach.PLANNING_LIMIT_DAYS; day++) {
            if (cancelled.getAsBoolean()) return null;
            Instant time = latest.plus(Duration.ofDays(day));
            Double size = semiMajorArcmin(time);
            if (size == null || size > limitArcmin) {
                Instant end = refine(usable, time, limitArcmin, cancelled);
                if (end == null) return null;
                return new Limit(end, size == null ? "the orbit cannot be propagated further"
                        : "the uncertainty passes " + (int) PredictionReach.PLANNING_LIMIT_DEGREES + "°");
            }
            usable = time;
        }
        return new Limit(last, PredictionReach.PLANNING_LIMIT_DAYS + " days after the latest observation");
    }

    /**
     * Until when the targeted search can recover the object in frames taken then: the last time, to the hour, before
     * the 3σ semi-major axis passes {@link PredictionReach#SEARCHABLE_ARCSEC}" (3′), at most {@code until} (the
     * planning limit); beyond it, only detection recovers the object. Null without an ensemble or when cancelled; the
     * latest observation itself when the prediction is beyond 3′ from the start (no stretch).
     */
    public Instant searchableUntil(Instant until, BooleanSupplier cancelled) {
        if (samples.isEmpty()) return null;
        double limitArcmin = PredictionReach.SEARCHABLE_ARCSEC / 60;
        Instant usable = latest;
        Double now = semiMajorArcmin(latest);
        if (now == null || now > limitArcmin) return latest;
        for (Instant time = latest.plus(Duration.ofHours(6)); ; time = time.plus(Duration.ofHours(6))) {
            if (cancelled.getAsBoolean()) return null;
            boolean last = !time.isBefore(until);
            Instant at = last ? until : time;
            Double size = semiMajorArcmin(at);
            if (size == null || size > limitArcmin) return refine(usable, at, limitArcmin, cancelled);
            if (last) return until;
            usable = at;
        }
    }

    /**
     * How long one camera field covers the prediction: {@code last} is the last of the dark windows, taken in order from
     * the first, at whose end one field (narrower side {@code fieldShortArcmin}) still covers the 3σ ellipse, as a mosaic
     * plan counts it; null when the first window already needs a mosaic. {@code everyWindow} when all of them are covered.
     */
    public record FieldReach(Window last, boolean everyWindow) { }

    /**
     * The nights on which one camera field covers the prediction (see {@link FieldReach}); checked at each window's end,
     * where the ellipse is largest that night. Null without an ensemble, windows or field, or when cancelled.
     */
    public FieldReach singleFieldReach(List<Window> darkWindows, double fieldShortArcmin, BooleanSupplier cancelled) {
        if (samples.isEmpty() || darkWindows == null || darkWindows.isEmpty() || !(fieldShortArcmin > 0)) return null;
        Window last = null;
        for (Window window : darkWindows) {
            if (cancelled.getAsBoolean()) return null;
            Double size = semiMajorArcmin(window.end());
            if (size == null || 2.0 * size > RecoveryEphemeris.SINGLE_FIELD_SHARE * fieldShortArcmin) return new FieldReach(last, false);
            last = window;
        }
        return new FieldReach(last, true);
    }

    /** Whether frames taken at a time are within the targeted search's reach: the 3σ semi-major axis at most 3′. */
    public static boolean searchable(RecoveryEphemeris.Point point) {
        return point != null && point.ellipse() != null && point.ellipse().semiMajorArcmin() * 60 <= PredictionReach.SEARCHABLE_ARCSEC;
    }

    /** Halves the day between a usable time and one past the limit until it is an hour. */
    private Instant refine(Instant usable, Instant past, double limitArcmin, BooleanSupplier cancelled) {
        while (Duration.between(usable, past).compareTo(Duration.ofHours(1)) > 0) {
            if (cancelled.getAsBoolean()) return null;
            Instant middle = usable.plus(Duration.between(usable, past).dividedBy(2));
            Double size = semiMajorArcmin(middle);
            if (size == null || size > limitArcmin) past = middle;
            else usable = middle;
        }
        return usable;
    }

    /** The 3σ semi-major axis in arcminutes at a time; null when the orbit cannot be propagated or has no spread. */
    private Double semiMajorArcmin(Instant time) {
        RecoveryEphemeris.Point point = RecoveryEphemeris.predict(orbit, samples, time, site, null);
        if (point == null || point.ellipse() == null) return null;
        return point.ellipse().semiMajorArcmin();
    }

    /**
     * The dark windows with the object up between two times: the Sun at most {@value #DARK_SUN_ALTITUDE_DEGREES}° and
     * the object at least {@value #MIN_ALTITUDE_DEGREES}° high, in 10-minute steps. Empty without a site.
     */
    public List<Window> windows(Instant from, Instant to) {
        List<Window> windows = new ArrayList<>();
        if (site == null || !to.isAfter(from)) return windows;
        DirectionTrack track = new DirectionTrack(from, to);
        Instant open = null;
        for (Instant t = from; !t.isAfter(to); t = t.plus(PATH_STEP)) {
            boolean usable = observable(t, track.at(t));
            if (usable && open == null) open = t;
            if (!usable && open != null) {
                windows.add(new Window(open, t));
                open = null;
            }
        }
        if (open != null) windows.add(new Window(open, to));
        return windows;
    }

    /** Whether it is dark and a direction is at least {@value #MIN_ALTITUDE_DEGREES}° up at a time; false without a site. */
    public boolean observable(Instant time, RecoveryEphemeris.Direction direction) {
        if (site == null || direction == null) return false;
        return sunAltitude(time) <= DARK_SUN_ALTITUDE_DEGREES && altitude(time, direction) >= MIN_ALTITUDE_DEGREES;
    }

    /** The Sun's altitude in degrees at the site; NaN without a site. */
    public double sunAltitude(Instant time) {
        return site == null ? Double.NaN : altitude(time, RecoveryEphemeris.sun(time));
    }

    /** A direction's altitude in degrees at the site; NaN without a site. */
    public double altitude(Instant time, RecoveryEphemeris.Direction direction) {
        if (site == null) return Double.NaN;
        return SkyMath.horizontal(direction.ra(), direction.dec(), site.latitudeDeg(), site.longitudeDeg(), time.toEpochMilli())[0];
    }

    /**
     * The night around a time: from the Sun's setting below {@value #DARK_SUN_ALTITUDE_DEGREES}° to its rising above
     * it, at most 18 hours either side, in 10-minute steps. Without a site, or when it is not dark within that span (a
     * polar summer), the 12 hours either side of the time.
     */
    public Window night(Instant time) {
        if (site == null) return new Window(time.minus(Duration.ofHours(12)), time.plus(Duration.ofHours(12)));
        Instant middle = time;
        if (sunAltitude(time) > DARK_SUN_ALTITUDE_DEGREES) {
            Instant dark = null;
            for (int step = 1; step <= 108 && dark == null; step++) {
                Instant later = time.plus(PATH_STEP.multipliedBy(step));
                Instant earlier = time.minus(PATH_STEP.multipliedBy(step));
                if (sunAltitude(later) <= DARK_SUN_ALTITUDE_DEGREES) dark = later;
                else if (sunAltitude(earlier) <= DARK_SUN_ALTITUDE_DEGREES) dark = earlier;
            }
            if (dark == null) return new Window(time.minus(Duration.ofHours(12)), time.plus(Duration.ofHours(12)));
            middle = dark;
        }
        Instant start = middle, end = middle;
        for (int step = 0; step < 108 && sunAltitude(start.minus(PATH_STEP)) <= DARK_SUN_ALTITUDE_DEGREES; step++) start = start.minus(PATH_STEP);
        for (int step = 0; step < 108 && sunAltitude(end.plus(PATH_STEP)) <= DARK_SUN_ALTITUDE_DEGREES; step++) end = end.plus(PATH_STEP);
        return new Window(start, end);
    }

    /** The nominal path between two times, every 10 minutes. */
    public List<PathPoint> path(Instant from, Instant to) {
        List<PathPoint> path = new ArrayList<>();
        DirectionTrack track = new DirectionTrack(from, to);
        for (Instant t = from; !t.isAfter(to); t = t.plus(PATH_STEP)) {
            RecoveryEphemeris.Direction direction = track.at(t);
            if (direction != null) path.add(new PathPoint(t, direction));
        }
        return path;
    }

    /**
     * The nominal direction between two times, propagated every two hours and interpolated between them, so that
     * scanning a long span in 10-minute steps stays cheap. The object moves smoothly enough over two hours for the
     * altitude and the drawn path; predictions shown with numbers are propagated exactly.
     */
    private final class DirectionTrack {
        private final Instant from;
        private final List<RecoveryEphemeris.Direction> nodes = new ArrayList<>();

        DirectionTrack(Instant from, Instant to) {
            this.from = from;
            for (Instant t = from; ; t = t.plus(DIRECTION_STEP)) {
                nodes.add(RecoveryEphemeris.direction(orbit, t, site));
                if (!t.isBefore(to)) break;
            }
        }

        RecoveryEphemeris.Direction at(Instant time) {
            double position = Duration.between(from, time).toMillis() / (double) DIRECTION_STEP.toMillis();
            int index = (int) Math.floor(position);
            if (index < 0 || index >= nodes.size()) return null;
            RecoveryEphemeris.Direction a = nodes.get(index);
            if (index + 1 >= nodes.size() || position == index) return a;
            RecoveryEphemeris.Direction b = nodes.get(index + 1);
            if (a == null || b == null) return null;
            double f = position - index;
            double ra = a.ra() + SkyMath.normalizeSignedDegrees(b.ra() - a.ra()) * f;
            return new RecoveryEphemeris.Direction(SkyMath.normalizeDegrees(ra), a.dec() + (b.dec() - a.dec()) * f);
        }
    }
}
