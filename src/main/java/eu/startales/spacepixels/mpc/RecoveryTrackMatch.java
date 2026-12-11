package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.SkyMath;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Compares measured report astrometry with a fitted recovery orbit at the observation site and times. */
public record RecoveryTrackMatch(double offsetArcsec, boolean hasEllipse, int inside, int compared,
                                 Double speedDifference, Double angleDifference, boolean motionAgrees) {
    /** Measures positional and motion agreement. Reuses predictions for shared exposure times at the same site. */
    public static RecoveryTrackMatch compare(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, ObservingSite site,
                                             List<MpcObservation> observations, Map<Long, RecoveryEphemeris.Point> predictions) {
        if (observations.isEmpty()) return null;
        var mid = observations.get(observations.size() / 2);
        var nominal = prediction(orbit, samples, site, predictions, mid);
        if (nominal == null) return null;
        int inside = 0, compared = 0;
        for (var observation : observations) {
            var point = prediction(orbit, samples, site, predictions, observation);
            if (point == null || point.ellipse() == null) continue;
            compared++;
            if (point.ellipse().contains(point.direction(), direction(observation))) inside++;
        }
        double offset = distance(nominal.direction(), direction(mid));
        var first = observations.getFirst();
        var last = observations.getLast();
        double minutes = (last.midpointMillis() - first.midpointMillis()) / 60_000.0;
        if (!(minutes > 0)) return new RecoveryTrackMatch(offset, compared > 0, inside, compared, null, null, false);
        var firstPoint = prediction(orbit, samples, site, predictions, first);
        var lastPoint = prediction(orbit, samples, site, predictions, last);
        if (firstPoint == null || lastPoint == null) {
            return new RecoveryTrackMatch(offset, compared > 0, inside, compared, null, null, false);
        }
        double expected = distance(firstPoint.direction(), lastPoint.direction()) / minutes;
        double measured = distance(direction(first), direction(last)) / minutes;
        double delta = Math.abs(expected - measured);
        // The direction of a nearly stationary track is weak evidence.
        Double angle = Math.min(expected, measured) < 0.1 ? null : Math.abs(SkyMath.normalizeSignedDegrees(
                positionAngle(firstPoint.direction(), lastPoint.direction()) - positionAngle(direction(first), direction(last))));
        boolean motion = delta <= Math.max(0.25, 0.35 * expected) && (angle == null || angle <= 25);
        return new RecoveryTrackMatch(offset, compared > 0, inside, compared, delta, angle, motion);
    }

    /** Controls which tracks are useful to show as nearby evidence, in arcseconds. */
    public boolean nearby() {
        return inside > 0 || offsetArcsec <= 60;
    }

    /** Distinguishes a plausible moving match from a position hint or a motion conflict. */
    public boolean agrees() {
        return motionAgrees && (hasEllipse ? inside * 2 > compared : offsetArcsec <= 3);
    }

    /** Resolves a prediction at the observation midpoint. The map belongs to this orbit and site. */
    private static RecoveryEphemeris.Point prediction(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, ObservingSite site,
            Map<Long, RecoveryEphemeris.Point> predictions, MpcObservation observation) {
        return predictions.computeIfAbsent(observation.midpointMillis(),
                time -> RecoveryEphemeris.predict(orbit, samples, Instant.ofEpochMilli(time), site));
    }

    /** Converts an astrometric measurement into a position in degrees. */
    private static RecoveryEphemeris.Direction direction(MpcObservation observation) {
        return new RecoveryEphemeris.Direction(observation.raDegrees(), observation.decDegrees());
    }

    /** Returns the angular difference in arcseconds. */
    private static double distance(RecoveryEphemeris.Direction a, RecoveryEphemeris.Direction b) {
        return SkyMath.separationArcsec(a.ra(), a.dec(), b.ra(), b.dec());
    }

    /** Returns the direction of motion east of north, in degrees. */
    private static double positionAngle(RecoveryEphemeris.Direction a, RecoveryEphemeris.Direction b) {
        return SkyMath.positionAngleDegrees(a.ra(), a.dec(), b.ra(), b.dec());
    }
}
