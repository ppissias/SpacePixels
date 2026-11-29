package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.SkyMath;
import java.time.Instant;
import java.util.List;

/** Short-term recovery pointings from fitted heliocentric elements and the observer at reception. */
public final class RecoveryEphemeris {
    private RecoveryEphemeris() { }

    /** Astrometric J2000 equatorial direction in decimal degrees. */
    public record Direction(double ra, double dec) { }

    /** Motion in arcseconds/minute, PA east of north, altitude in degrees and sampled radius in arcminutes. */
    public record Point(Direction direction, double motion, double pa, Double altitude,
                        Double radius, int usableSamples) { }

    /** Projects a two-body orbit at UTC, including observer parallax and iterated one-way light time. */
    public static Direction direction(FindOrb.Orbit orbit, Instant utc, ObservingSite site) {
        double jd = OrbitGeometry.instantToJd(utc);
        double tt = EarthEphemeris.utcToTt(jd);
        double[] observer = EarthEphemeris.observerPositionJ2000(jd, tt, site);
        double delay = 0;
        double[] line = new double[3];
        for (int i = 0; i < 3; i++) {
            double[] object = OrbitGeometry.positionAt(orbit, tt - delay);
            if (object == null) return null;
            for (int axis = 0; axis < 3; axis++) line[axis] = object[axis] - observer[axis];
            double range = Math.hypot(Math.hypot(line[0], line[1]), line[2]);
            if (!(range > 0) || !Double.isFinite(range)) return null;
            delay = range / EarthEphemeris.SPEED_OF_LIGHT_AU_PER_DAY;
        }
        double[] eq = EarthEphemeris.eclipticToEquatorial(line);
        return new Direction(SkyMath.normalizeDegrees(Math.toDegrees(Math.atan2(eq[1], eq[0]))),
                Math.toDegrees(Math.atan2(eq[2], Math.hypot(eq[0], eq[1]))));
    }

    /** Predicts the nominal pointing, one-minute apparent motion and maximum offset of usable sample orbits. */
    public static Point predict(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, Instant utc, ObservingSite site) {
        Direction p = direction(orbit, utc, site);
        Direction next = direction(orbit, utc.plusSeconds(60), site);
        if (p == null || next == null) return null;
        double radius = 0;
        int usable = 0;
        for (FindOrb.Orbit sample : samples) {
            Direction s = direction(sample, utc, site);
            if (s == null) continue;
            usable++;
            radius = Math.max(radius, 60 * SkyMath.separationDegrees(p.ra, p.dec, s.ra, s.dec));
        }
        Double altitude = site == null ? null : SkyMath.horizontal(p.ra, p.dec, site.latitudeDeg(),
                site.longitudeDeg(), utc.toEpochMilli())[0];
        return new Point(p, SkyMath.separationArcsec(p.ra, p.dec, next.ra, next.dec),
                SkyMath.positionAngleDegrees(p.ra, p.dec, next.ra, next.dec), altitude,
                usable == 0 ? null : radius, usable);
    }
}
