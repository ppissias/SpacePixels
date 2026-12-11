package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import org.junit.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** The Follow-up planner's forecast: where the prediction stops being usable, dark windows and the night's path. */
public class FollowUpForecastTest {
    static final Instant LATEST = Instant.parse("2018-09-01T00:00:00Z");
    static final ObservingSite SITE = new ObservingSite(37.98, 23.72, 200.0, ObservingSite.FROM_CONFIGURATION);

    /** A main-belt orbit; the ensemble's semi-major axes differ by up to ±{@code spread} AU, so the ensemble drifts apart. */
    static FindOrb.Orbit orbit(double a, double meanAnomaly) {
        return new FindOrb.Orbit("", 2458362.5, a, null, .1, null, 11., null, 336., null,
                286., null, meanAnomaly, null, a * .9, null, 15.0, null, 0, null, null, null, List.of(), null);
    }

    static List<FindOrb.Orbit> ensemble(double spread) {
        List<FindOrb.Orbit> samples = new ArrayList<>();
        for (int k = -10; k <= 10; k++) samples.add(orbit(3.0 + spread * k / 10, 42.0));
        return samples;
    }

    /** Without an ensemble only the day limit applies. */
    @Test public void withoutUncertaintyTheDayLimitApplies() {
        var forecast = new FollowUpForecast(orbit(3, 42), List.of(), SITE, LATEST, 2);
        var limit = forecast.limit(() -> false);
        assertEquals(LATEST.plus(Duration.ofDays(PredictionReach.PLANNING_LIMIT_DAYS)), limit.end());
        assertFalse(forecast.hasUncertainty());
        assertFalse(forecast.oneNight());
    }

    /**
     * A spreading ensemble passes 2° within the 60 days; the end is found to the hour. The ensemble's orbits differ in
     * size, so they come closest about 75 days after their epoch and spread from then on: the latest observation is
     * put 80 days after it.
     */
    @Test public void theLimitIsWhereTheUncertaintyPassesTwoDegrees() {
        Instant latest = LATEST.plus(Duration.ofDays(80));
        var forecast = new FollowUpForecast(orbit(3, 42), ensemble(0.5), SITE, latest, 1);
        long started = System.nanoTime();
        var limit = forecast.limit(() -> false);
        System.out.printf("limit %s (%s) in %.2f s%n", limit.end(), limit.reason(), (System.nanoTime() - started) / 1e9);
        assertTrue(limit.reason(), limit.reason().contains("2°"));
        assertTrue(limit.end().isAfter(latest.plus(Duration.ofDays(1))) && limit.end().isBefore(latest.plus(Duration.ofDays(60))));
        double before = forecast.predict(limit.end()).point().ellipse().semiMajorArcmin();
        double after = forecast.predict(limit.end().plus(Duration.ofHours(1))).point().ellipse().semiMajorArcmin();
        assertTrue(before + " arcmin", before <= 120);
        assertTrue(after + " arcmin", after > 120);
        assertTrue(forecast.oneNight());
        assertNull("a cancelled search gives nothing", forecast.limit(() -> true));
    }

    /**
     * The targeted search's stretch ends, to the hour, where the 3σ semi-major axis passes 3′; an ensemble beyond 3′
     * from the start has none.
     */
    @Test public void theSearchableStretchEndsAtThreeArcminutes() {
        Instant latest = LATEST.plus(Duration.ofDays(80));
        var tight = new FollowUpForecast(orbit(3, 42), ensemble(0.015), SITE, latest, 1);
        var limit = tight.limit(() -> false);
        Instant until = tight.searchableUntil(limit.end(), () -> false);
        System.out.printf("searchable until %s, limit %s%n", until, limit.end());
        assertTrue(until + "", until.isAfter(latest) && until.isBefore(limit.end()));
        assertTrue(FollowUpForecast.searchable(tight.predict(until).point()));
        assertFalse(FollowUpForecast.searchable(tight.predict(until.plus(Duration.ofHours(1))).point()));
        var wide = new FollowUpForecast(orbit(3, 42), ensemble(0.5), SITE, latest, 1);
        assertEquals(latest, wide.searchableUntil(wide.limit(() -> false).end(), () -> false));
        assertNull(new FollowUpForecast(orbit(3, 42), List.of(), SITE, latest, 1).searchableUntil(latest.plus(Duration.ofDays(5)), () -> false));
    }

    /**
     * One camera field covers a slowly spreading prediction for some nights, then a mosaic is needed; a field too small
     * for the first night gives no such night, and a huge one covers every night.
     */
    @Test public void singleFieldReachEndsWhereTheEllipseOutgrowsTheField() {
        Instant latest = LATEST.plus(Duration.ofDays(80));
        var forecast = new FollowUpForecast(orbit(3, 42), ensemble(0.015), SITE, latest, 1);
        var windows = forecast.windows(latest, latest.plus(Duration.ofDays(20)));
        assertFalse(windows.isEmpty());
        double firstEnd = forecast.predict(windows.getFirst().end()).point().ellipse().semiMajorArcmin();
        double lastEnd = forecast.predict(windows.getLast().end()).point().ellipse().semiMajorArcmin();
        assertTrue(firstEnd + " < " + lastEnd, firstEnd < lastEnd);
        double field = (firstEnd + lastEnd) / RecoveryEphemeris.SINGLE_FIELD_SHARE;
        var reach = forecast.singleFieldReach(windows, field, () -> false);
        assertNotNull(reach.last());
        assertFalse(reach.everyWindow());
        int index = windows.indexOf(reach.last());
        double coveredSize = forecast.predict(windows.get(index).end()).point().ellipse().semiMajorArcmin();
        double nextSize = forecast.predict(windows.get(index + 1).end()).point().ellipse().semiMajorArcmin();
        assertTrue(2 * coveredSize <= RecoveryEphemeris.SINGLE_FIELD_SHARE * field);
        assertTrue(2 * nextSize > RecoveryEphemeris.SINGLE_FIELD_SHARE * field);
        assertNull(forecast.singleFieldReach(windows, firstEnd, () -> false).last());
        assertTrue(forecast.singleFieldReach(windows, 100 * lastEnd, () -> false).everyWindow());
        assertNull("no ensemble", new FollowUpForecast(orbit(3, 42), List.of(), SITE, latest, 1).singleFieldReach(windows, field, () -> false));
    }

    /** Dark windows are dark with the object up; the night around a dark time contains it; the path spans the night. */
    @Test public void windowsNightsAndPaths() {
        var forecast = new FollowUpForecast(orbit(3, 42), List.of(), SITE, LATEST, 1);
        var windows = forecast.windows(LATEST, LATEST.plus(Duration.ofDays(3)));
        assertFalse(windows.isEmpty());
        for (var window : windows) {
            Instant middle = window.start().plus(Duration.between(window.start(), window.end()).dividedBy(2));
            assertTrue(forecast.sunAltitude(middle) <= FollowUpForecast.DARK_SUN_ALTITUDE_DEGREES);
            assertTrue(forecast.altitude(middle, RecoveryEphemeris.direction(forecast.orbit(), middle, SITE))
                    >= FollowUpForecast.MIN_ALTITUDE_DEGREES - 1);
        }
        Instant dark = windows.get(0).start().plusSeconds(1200);
        var night = forecast.night(dark);
        assertTrue(!night.start().isAfter(dark) && !night.end().isBefore(dark));
        long hours = Duration.between(night.start(), night.end()).toHours();
        assertTrue("an Athens September night: " + hours + " h", hours >= 7 && hours <= 10);
        var path = forecast.path(night.start(), night.end());
        assertTrue(path.size() > 40);
        var exact = RecoveryEphemeris.direction(forecast.orbit(), path.get(7).time(), SITE);
        assertEquals("interpolated within an arcsecond", 0,
                eu.startales.spacepixels.util.SkyMath.separationArcsec(exact.ra(), exact.dec(),
                        path.get(7).direction().ra(), path.get(7).direction().dec()), 1.0);
        assertTrue("no site, no windows", forecast.at(null).windows(LATEST, LATEST.plus(Duration.ofDays(1))).isEmpty());
    }
}
