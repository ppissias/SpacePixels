package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests for SpacePixels' clean-room built-in orbit determination engine ({@link OrbitDetermination}) and
 * analytical Earth/observer ephemeris ({@link EarthEphemeris}): multi-night main-belt and Apollo NEO recovery,
 * single-night Statistical Ranging (including fast close-NEO identification and uncertainty sample cloud),
 * hyperbolic comet recovery, Earth MOID and input validation.
 */
public class OrbitDeterminationTest {
    private static final ObservingSite SITE = new ObservingSite(37.98, 23.72, 200.0, ObservingSite.FROM_CONFIGURATION);

    /** Earth's J2000 heliocentric position, precession tilt sign, and topocentric offset match reference ephemerides. */
    @Test
    public void earthEphemerisAndTopocentricOffsetArePhysicallyAccurate() {
        double[] earthJ2000 = EarthEphemeris.earthPositionJ2000(OrbitGeometry.J2000);
        double r = norm(earthJ2000);
        // Official VSOP87D Earth at J2000.0 (JD 2451545.0 TT): L = 100.37784 deg, B = -0.00023 deg, R = 0.983328 AU.
        assertEquals(0.983328, r, 0.00002);
        assertEquals(0.0, earthJ2000[2], 1e-5);
        assertEquals(100.37784, Math.toDegrees(Math.atan2(earthJ2000[1], earthJ2000[0])), 0.001);

        // Meeus Example 25.b (1992-10-13 00:00 TD, JD 2448908.5): R = 0.997608 AU, J2000 longitude ~ 20.008 deg.
        double[] earth1992 = EarthEphemeris.earthPositionJ2000(2448908.5);
        assertEquals(0.997608, norm(earth1992), 0.00002);
        assertEquals(20.008, Math.toDegrees(Math.atan2(earth1992[1], earth1992[0])), 0.005);

        // Ecliptic precession tilt from Mean of Date back to J2000 must match Standish J2000 Z sign in 2018 & 2026.
        for (double jd : new double[]{2458364.5, 2458450.5, 2461109.5, 2461200.5}) {
            double[] vsop = EarthEphemeris.earthPositionJ2000(jd);
            double[] standish = OrbitGeometry.planetPosition3D(OrbitGeometry.EARTH_INDEX, jd);
            assertTrue("J2000 ecliptic Z precession sign must match Standish at JD " + jd,
                    Math.signum(vsop[2]) == Math.signum(standish[2]));
            assertEquals("J2000 ecliptic Z close to Standish at JD " + jd, standish[2], vsop[2], 1.5e-5);
        }

        double jd2026 = 2461109.5;
        double[] topo = EarthEphemeris.topocentricOffsetJ2000Ecliptic(jd2026, EarthEphemeris.utcToTt(jd2026), SITE);
        double topoKm = norm(topo) * OrbitGeometry.KM_PER_AU;
        assertEquals("Topocentric radius matches WGS84 Earth radius", 6370.0, topoKm, 25.0);
        assertEquals(69.184, EarthEphemeris.ttMinusUtcSeconds(jd2026), 1e-6);
    }

    /** A held-out topocentric direction, sky motion and sample spread use the pointing epoch and site. */
    @Test
    public void recoveryPointingMatchesSyntheticAstrometry() {
        var truth = new FindOrb.Orbit("2018-09-01T00:00:00Z", 2458362.5, 3.168, null, 0.126, null,
                11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
                null, null, 0, null, null, null, List.of(), null);
        var obs = synthesize(truth, SITE, new double[]{3.0, 3.0 + 1.0 / 1440}, 0);
        var utc = java.time.Instant.ofEpochMilli(obs.getFirst().midpointMillis());
        var ref = OrbitGeometry.jdToInstant(truth.epochJd());
        var point = RecoveryEphemeris.predict(truth, List.of(truth), utc, SITE, ref);
        var first = obs.getFirst();
        var last = obs.getLast();
        // N-body perturbations shift a main-belt asteroid by ~0.02" over 3 days relative to two-body synthesis.
        assertEquals(first.raDegrees(), point.direction().ra(), 1e-4);
        assertEquals(first.decDegrees(), point.direction().dec(), 1e-4);
        assertEquals(eu.startales.spacepixels.util.SkyMath.separationArcsec(first.raDegrees(), first.decDegrees(),
                last.raDegrees(), last.decDegrees()), point.motion(), 1e-2);
        assertEquals(1, point.usableSamples());
        assertEquals(0.0, point.radius(), 1e-8);
        assertNotNull(point.ellipse());
        assertEquals(0.0, point.ellipse().semiMajorArcmin(), 1e-8);
        assertNotNull(point.altitude());
        assertNotNull(point.azimuth());
        assertNotNull(point.sunAltitude());
        assertNotNull(point.deltaMagnitude());
        assertTrue(point.moonSeparationDeg() >= 0.0 && point.moonSeparationDeg() <= 180.0);
        assertTrue(point.moonIlluminationPercent() >= 0.0 && point.moonIlluminationPercent() <= 100.0);
        var geocentric = RecoveryEphemeris.predict(truth, List.of(), utc, null);
        assertNull(geocentric.radius());
        assertNull(geocentric.ellipse());
        assertNull(geocentric.altitude());
        assertNull(geocentric.sunAltitude());
        assertTrue(Math.abs(geocentric.direction().ra() - point.direction().ra()) > 1e-6);
    }

    /** Recovery ensembles produce elongated LOV ellipses, accurate FOV mosaics, N-body close-NEO shifts and dark windows. */
    @Test
    public void recoveryEphemerisComputesLovMosaicNBodyAndDarkWindow() {
        var truth = new FindOrb.Orbit("2018-09-01T00:00:00Z", 2458362.5, 3.168, null, 0.126, null,
                11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
                null, null, 0, null, null, null, List.of(), null, 2458120.0);
        var obs = synthesize(truth, SITE, new double[]{0.0, 0.04, 0.08, 3.0, 3.04, 3.08, 6.0, 6.04, 6.08}, 0.15);
        var solution = OrbitDetermination.fit(obs, SITE);
        assertTrue("Multi-night fit retains fuller 3-sigma recovery ensemble",
                solution.recoverySamples().size() > solution.sampleOrbits().size());

        var refUtc = java.time.Instant.ofEpochMilli(obs.getLast().midpointMillis());
        var futureUtc = refUtc.plusSeconds(3L * 86_400L);
        var point = RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), futureUtc, SITE, refUtc);
        assertNotNull(point);
        assertNotNull(point.ellipse());
        assertTrue(point.ellipse().semiMajorArcmin() >= point.ellipse().semiMinorArcmin());
        assertTrue(point.ellipse().contains(point.direction(), point.direction()));
        var farOff = RecoveryEphemeris.offsetDirection(point.direction(),
                Math.max(10.0, 5.0 * point.ellipse().semiMajorArcmin()), 0.0);
        assertFalse(point.ellipse().contains(point.direction(), farOff));

        var bigFov = RecoveryEphemeris.mosaicPlan(point.direction(),
                new RecoveryEphemeris.UncertaintyEllipse(5.0, 0.4, 65.0, 80), 40.0);
        assertTrue(bigFov.singleFrame());
        assertEquals(1, bigFov.totalPanels());
        var smallFov = RecoveryEphemeris.mosaicPlan(point.direction(),
                new RecoveryEphemeris.UncertaintyEllipse(30.0, 0.8, 65.0, 80), 20.0);
        assertFalse(smallFov.singleFrame());
        assertTrue(smallFov.totalPanels() >= 5);
        assertEquals("Center", smallFov.panels().getFirst().label());

        double epochJd = 2461109.5;
        double[] earth = EarthEphemeris.earthPositionJ2000(epochJd);
        double[] earthVel = EarthEphemeris.earthVelocityJ2000(epochJd);
        double[] neoR = {earth[0] + 0.015, earth[1] + 0.005, earth[2] + 0.002};
        double[] neoV = {earthVel[0] - 0.003, earthVel[1] + 0.004, earthVel[2] + 0.001};
        double[] neoElem = OrbitDetermination.stateToElements(neoR, neoV, epochJd);
        var neoOrbit = new FindOrb.Orbit("2026-03-10T00:00:00Z", epochJd, neoElem[0], null, neoElem[1], null,
                neoElem[2], null, neoElem[3], null, neoElem[4], null, neoElem[5], null, neoElem[6], null,
                22.0, null, 0, null, null, null, List.of(), null, neoElem[7]);
        double[] twoBody = OrbitGeometry.positionAt(neoOrbit, epochJd + 2.0);
        double[] nBody = OrbitDetermination.propagateOrbitPerturbed(neoOrbit, epochJd + 2.0);
        double shiftAu = norm(new double[]{nBody[0] - twoBody[0], nBody[1] - twoBody[1], nBody[2] - twoBody[2]});
        assertTrue("Earth gravity perturbs close NEO by > 3e-6 AU (~500+ km) in 2 days, got " + shiftAu, shiftAu > 3e-6);

        var dark = RecoveryEphemeris.nextDarkWindow(truth, java.time.Instant.parse("2018-09-02T12:00:00Z"), SITE, 10.0);
        assertNotNull(dark);
        var darkPt = RecoveryEphemeris.predict(truth, List.of(), dark, SITE);
        assertTrue("Dark slot has Sun <= -12 deg", darkPt.sunAltitude() <= -12.0);
        assertTrue("Dark slot has target >= 10 deg", darkPt.altitude() >= 10.0);
    }

    /** Read-only ITF trial orbit confirms a genuine nearby-night link with sub-arcsecond RMS and flags an offset decoy. */
    @Test
    public void itfTrialOrbitVerifiesGenuineLinkAndFlagsOffsetDecoy() {
        var truth = new FindOrb.Orbit("2018-09-01T00:00:00Z", 2458362.5, 3.168, null, 0.126, null,
                11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
                null, null, 0, null, null, null, List.of(), null, 2458120.0);
        var ownObs = synthesize(truth, SITE, new double[]{0.0, 0.03, 0.06, 0.09}, 0.1);
        var ownSited = ownObs.stream().map(o -> new OrbitDetermination.SitedObservation(o, SITE)).toList();

        // Simulate a genuine geocentric ITF tracklet observed 3 days earlier by another station.
        var itfRaw = synthesize(truth, null, new double[]{-3.0, -2.97, -2.94}, 0.15);
        var itfLines = itfRaw.stream()
                .map(o -> new MpcItfCatalog.Observation(o.midpointMillis(), o.raDegrees(), o.decDegrees(), "19.2 V"))
                .toList();
        var goodTracklet = new MpcItfCatalog.Tracklet("F51", "Abcd123", itfLines.size(),
                itfLines.getFirst().epochMillis(), itfLines.getLast().epochMillis(), itfLines.get(1).epochMillis(),
                itfLines.get(1).raDegrees(), itfLines.get(1).decDegrees(), 25.0, 260.0, "19.2 V", itfLines);
        var goodMatch = new MpcItfCatalog.Match(goodTracklet, false, -3.0, 40.0, 1.0, 2.0);

        var trial = RecoveryEphemeris.fitItfTrial(ownSited, goodMatch);
        assertEquals(4, trial.ownObservationCount());
        assertEquals(3, trial.itfObservationCount());
        assertTrue("Arc spans ~3 days", trial.arcDays() > 2.9 && trial.arcDays() < 3.2);
        assertTrue("Genuine ITF link fits with low RMS, got " + trial.overallRmsArcsec(), trial.overallRmsArcsec() < 1.5);
        assertTrue("Verdict confirms likely same object: " + trial.verdict(), trial.verdict().startsWith("Likely"));

        // Decoy tracklet shifted by 20 arcsec on one observation produces large residuals.
        var badLines = List.of(
                itfLines.get(0),
                new MpcItfCatalog.Observation(itfLines.get(1).epochMillis(),
                        itfLines.get(1).raDegrees() + 0.02, itfLines.get(1).decDegrees() - 0.02, "19.2 V"),
                itfLines.get(2));
        var badTracklet = new MpcItfCatalog.Tracklet("F51", "Decoy99", badLines.size(),
                badLines.getFirst().epochMillis(), badLines.getLast().epochMillis(), badLines.get(1).epochMillis(),
                badLines.get(1).raDegrees(), badLines.get(1).decDegrees(), 25.0, 260.0, "19.2 V", badLines);
        var badTrial = RecoveryEphemeris.fitItfTrial(ownSited,
                new MpcItfCatalog.Match(badTracklet, false, -3.0, 40.0, 1.0, 2.0));
        assertTrue("Inconsistent decoy yields large RMS, got " + badTrial.overallRmsArcsec(), badTrial.overallRmsArcsec() > 4.0);
        assertTrue("Verdict flags unlikely link: " + badTrial.verdict(), badTrial.verdict().startsWith("Unlikely"));
    }

    /** Multi-night main-belt observations recover accurate orbital elements, tight uncertainties and 0% P(NEO). */
    @Test
    public void recoversMainBeltOrbitAcrossThreeNights() {
        var truth = new FindOrb.Orbit("2018-09-01T00:00:00Z", 2458362.5, 3.168, null, 0.126, null,
                11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
                null, null, 0, null, null, null, List.of(), null, 2458120.0);
        var obs = synthesize(truth, SITE, new double[]{0.0, 0.04, 0.08, 3.0, 3.04, 3.08, 6.0, 6.04, 6.08}, 0.15);
        var solution = OrbitDetermination.fit(obs, SITE);
        var fit = solution.orbit();

        assertEquals(OrbitDetermination.SOLVER_TAG, fit.version());
        assertEquals(truth.a(), fit.a(), 0.03);
        assertEquals(truth.e(), fit.e(), 0.02);
        assertEquals(truth.i(), fit.i(), 0.3);
        assertTrue("Residuals match synthetic noise", fit.rmsArcsec() < 0.35);
        assertNotNull(fit.aSigma());
        assertNotNull(fit.earthMoid());
        assertEquals(1.77, fit.earthMoid(), 0.05);
        assertTrue("Main-belt asteroid has low NEO probability", fit.neoProbability() < 5.0);
    }

    /** Multi-night Apollo NEO observations recover an Earth-crossing NEO orbit with high P(NEO) and small MOID. */
    @Test
    public void recoversApolloNeoAcrossTwoNights() {
        var truth = new FindOrb.Orbit("2026-03-10T00:00:00Z", 2461109.5, 1.0877, null, 0.6733, null,
                29.52, null, 298.65, null, 44.77, null, 97.20, null, 0.3553, null,
                null, null, 0, null, null, null, List.of(), null, 2460997.63);
        var obs = synthesize(truth, SITE, new double[]{0.0, 0.03, 0.06, 3.0, 3.03, 3.06}, 0.15);
        var fit = OrbitDetermination.fit(obs, SITE).orbit();

        assertTrue("Must classify as NEO (q <= 1.3 AU)", OrbitGeometry.isNeo(fit));
        assertEquals(truth.e(), fit.e(), 0.08);
        assertEquals(truth.i(), fit.i(), 6.0);
        assertTrue("High NEO probability expected", fit.neoProbability() > 90.0);
        assertTrue("Small Earth MOID expected", fit.earthMoid() < 0.15);
        assertTrue(fit.rmsArcsec() < 0.35);
    }

    /** Single-night Statistical Ranging produces a realistic preliminary orbit, wide uncertainties and a sample cloud. */
    @Test
    public void singleNightStatisticalRangingProducesReasonableOrbitAndCloud() {
        var truth = new FindOrb.Orbit("2018-09-01T00:00:00Z", 2458362.5, 3.168, null, 0.126, null,
                11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
                null, null, 0, null, null, null, List.of(), null, 2458120.0);
        var obs = synthesize(truth, SITE, new double[]{0.0, 0.02, 0.04, 0.06, 0.08, 0.10}, 0.15);
        var solution = OrbitDetermination.fit(obs, SITE);
        var fit = solution.orbit();

        assertTrue("Bound main-belt preliminary fit", fit.bound() && fit.a() > 1.8 && fit.a() < 4.5);
        assertTrue("Honest wide 1-night uncertainty on a", fit.aSigma() != null && fit.aSigma() > 0.2);
        assertTrue("Uncertainty cloud populated for 3D viewer", solution.sampleOrbits().size() >= 6);
        assertTrue("Small residuals on single night", fit.rmsArcsec() < 0.4);
    }

    /** A fast close-approaching NEO observed on a single night is immediately recognized as a Near-Earth Object. */
    @Test
    public void singleNightCloseFastNeoScoresHighNeoProbability() {
        double jd = 2461109.5;
        double[] earth = EarthEphemeris.earthPositionJ2000(EarthEphemeris.utcToTt(jd));
        double earthLon = Math.toDegrees(Math.atan2(earth[1], earth[0]));
        double q = norm(earth) - 0.05; // passes ~0.05 AU inside Earth's orbit
        var fastNeo = new FindOrb.Orbit("2026-03-10T00:00:00Z", jd, q / (1.0 - 0.35), null, 0.35, null,
                18.0, null, earthLon, null, 0.0, null, 1.5, null, q, null,
                null, null, 0, null, null, null, List.of(), null, jd - 1.5);
        var obs = synthesize(fastNeo, SITE, new double[]{0.0, 0.015, 0.03, 0.045, 0.06}, 0.15);
        var fit = OrbitDetermination.fit(obs, SITE).orbit();

        assertTrue("Fast close NEO must have high P(NEO), got " + fit.neoProbability(), fit.neoProbability() > 80.0);
        assertTrue("Nominal fit should stay in NEO zone, got q=" + fit.q(), fit.q() <= 1.35);
    }

    /** Multi-night hyperbolic comet observations recover e > 1 and accurate perihelion q and inclination. */
    @Test
    public void recoversHyperbolicCometOrbit() {
        double q = 0.85, e = 1.20;
        var truth = new FindOrb.Orbit("2026-06-08T12:00:00Z", 2461200.0, -q / (e - 1.0), null, e, null,
                38.0, null, 115.0, null, 62.0, null, Double.NaN, null, q, null,
                null, null, 0, null, null, null, List.of(), null, 2461225.0);
        var obs = synthesize(truth, SITE, new double[]{0.0, 0.03, 4.0, 4.03, 9.0, 9.03, 14.0, 14.03}, 0.15);
        var fit = OrbitDetermination.fit(obs, SITE).orbit();

        assertTrue("Hyperbolic eccentricity recovered", fit.e() > 1.15 && fit.e() < 1.25);
        assertEquals(q, fit.q(), 0.02);
        assertEquals(38.0, fit.i(), 0.3);
        assertNotNull("Perihelion time Tp populated for hyperbolic time animation", fit.perihelionJd());
        assertTrue(fit.rmsArcsec() < 0.35);
    }

    /** Linked nights observed from two widely separated sites fit cleanly via per-observation site coordinates. */
    @Test
    public void multiSiteLinkedNightsUseEachObservationsOwnSite() {
        ObservingSite siteNorth = new ObservingSite(37.98, 23.72, 200.0, ObservingSite.FROM_HEADER);
        ObservingSite siteSouth = new ObservingSite(-30.17, -70.81, 2200.0, ObservingSite.FROM_HEADER);
        var truth = new FindOrb.Orbit("2026-03-10T00:00:00Z", 2461109.5, 1.0877, null, 0.6733, null,
                29.52, null, 298.65, null, 44.77, null, 97.20, null, 0.3553, null,
                null, null, 0, null, null, null, List.of(), null, 2460997.63);
        var night1 = synthesize(truth, siteNorth, new double[]{0.0, 0.03, 0.06}, 0.15);
        var night2 = synthesize(truth, siteSouth, new double[]{3.0, 3.03, 3.06}, 0.15);
        var sited = new ArrayList<OrbitDetermination.SitedObservation>();
        for (var o : night1) sited.add(new OrbitDetermination.SitedObservation(o, siteNorth));
        for (var o : night2) sited.add(new OrbitDetermination.SitedObservation(o, siteSouth));

        var fit = OrbitDetermination.fitSited(sited).orbit();
        assertTrue("Multi-site Apollo NEO fits with sub-arcsecond residuals", fit.rmsArcsec() < 0.35);
        assertTrue(OrbitGeometry.isNeo(fit));
        assertTrue(fit.neoProbability() > 90.0);
    }

    /** Noisy 2-night main-belt arc with a 2" endpoint outlier stays regularized in the main belt without runaway eccentricity. */
    @Test
    public void noisyTwoNightMainBeltWithEndpointOutlierStaysRegularized() {
        var truth = new FindOrb.Orbit("2018-09-01T00:00:00Z", 2458362.5, 3.168, null, 0.126, null,
                11.51, null, 117.1, null, 225.0, null, 355.0, null, 3.168 * (1.0 - 0.126), null,
                null, null, 0, null, null, null, List.of(), null, 2458380.0);
        double[] offsets = {0.0, 0.015, 0.030, 0.045, 0.060, 0.095,
                3.0, 3.015, 3.030, 3.050, 3.070, 3.100};
        List<MpcObservation> clean = synthesize(truth, SITE, offsets, 0.55);
        // Inject realistic end-of-night airmass/guiding outliers on the last frame of each night.
        List<MpcObservation> obs = new ArrayList<>(clean);
        MpcObservation lastN1 = obs.get(5);
        obs.set(5, new MpcObservation(lastN1.frameNumber(), lastN1.midpointMillis(), lastN1.exposureMillis(),
                0, 0, lastN1.raDegrees() - 1.5 / 3600.0, lastN1.decDegrees() + 0.5 / 3600.0, 0.5, 0.5, "Gaia3", ""));
        MpcObservation lastN2 = obs.get(11);
        obs.set(11, new MpcObservation(lastN2.frameNumber(), lastN2.midpointMillis(), lastN2.exposureMillis(),
                0, 0, lastN2.raDegrees() + 2.0 / 3600.0, lastN2.decDegrees() + 0.8 / 3600.0, 0.5, 0.5, "Gaia3", ""));

        var solution = OrbitDetermination.fit(obs, SITE);
        var fit = solution.orbit();
        assertTrue("Semi-major axis stays in main belt (not runaway >4 AU), got " + fit.a(), fit.a() > 2.2 && fit.a() < 4.0);
        assertTrue("Eccentricity stays realistic (not runaway >0.5), got " + fit.e(), fit.e() < 0.48);
        assertTrue("Main-belt P(NEO) stays low, got " + fit.neoProbability(), fit.neoProbability() < 10.0);
        assertTrue("3D uncertainty cloud populated for weak 2-night arc", solution.sampleOrbits().size() >= 6);
    }

    /**
     * A short (~0.9 h) single-night main-belt arc produces a realistic recovery ellipse (well below 2° on the
     * following nights, not blown up to ~180° by unweighted close-NEO grid cells) that still contains the true orbit,
     * while short-arc Apollo and fast close NEOs keep high P(NEO) and proper recovery coverage.
     */
    @Test
    public void shortArcRecoveryEllipseIsRealisticForMainBeltAndStillCoversNeos() {
        var mba = new FindOrb.Orbit("2022-08-24T07:00:00Z", 2459815.8, 3.06, null, 0.06, null,
                8.1, null, 150.0, null, 180.0, null, 20.0, null, 3.06 * 0.94, null,
                null, null, 0, null, null, null, List.of(), null, 2459715.8);
        double[] shortOffsets = new double[10];
        for (int k = 0; k < shortOffsets.length; k++) shortOffsets[k] = (0.9 / 24.0) * k / (shortOffsets.length - 1);
        var mbaObs = synthesizePerturbed(mba, SITE, shortOffsets, 0.10);
        var mbaSol = OrbitDetermination.fit(mbaObs, SITE);
        var mbaLatest = java.time.Instant.ofEpochMilli(mbaObs.getLast().midpointMillis());
        for (int day : new int[]{1, 2, 3}) {
            var t = mbaLatest.plus(java.time.Duration.ofDays(day));
            var pred = RecoveryEphemeris.predict(mbaSol.orbit(), mbaSol.recoverySamples(), t, SITE);
            var truth = RecoveryEphemeris.direction(mba, t, SITE);
            assertNotNull(pred);
            assertNotNull(pred.ellipse());
            assertTrue("Short-arc MBA day " + day + " ellipse stays well under 2 deg, got " + pred.ellipse().semiMajorArcmin() + "'",
                    pred.ellipse().semiMajorArcmin() < 60.0);
            assertTrue("Short-arc MBA day " + day + " ellipse contains true position",
                    pred.ellipse().contains(pred.direction(), truth));
        }

        double jd = 2461109.5;
        var apollo = new FindOrb.Orbit("2026-03-10T00:00:00Z", jd, 1.35, null, 0.45, null,
                14.0, null, 298.65, null, 44.77, null, 80.0, null, 1.35 * 0.55, null,
                null, null, 0, null, null, null, List.of(), null, jd - 80.0);
        var apolloObs = synthesizePerturbed(apollo, SITE, shortOffsets, 0.15);
        var apolloSol = OrbitDetermination.fit(apolloObs, SITE);
        assertTrue("Short-arc Apollo NEO keeps high P(NEO), got " + apolloSol.orbit().neoProbability(),
                apolloSol.orbit().neoProbability() > 65.0);
        var apolloLatest = java.time.Instant.ofEpochMilli(apolloObs.getLast().midpointMillis());
        for (int day : new int[]{1, 2, 3}) {
            var t = apolloLatest.plus(java.time.Duration.ofDays(day));
            var pred = RecoveryEphemeris.predict(apolloSol.orbit(), apolloSol.recoverySamples(), t, SITE);
            var truth = RecoveryEphemeris.direction(apollo, t, SITE);
            assertNotNull(pred);
            assertNotNull(pred.ellipse());
            assertTrue("Short-arc Apollo NEO day " + day + " ellipse contains true position",
                    pred.ellipse().contains(pred.direction(), truth));
        }

        double[] earth = EarthEphemeris.earthPositionJ2000(EarthEphemeris.utcToTt(jd));
        double earthLon = Math.toDegrees(Math.atan2(earth[1], earth[0]));
        double qClose = norm(earth) - 0.05;
        var fastNeo = new FindOrb.Orbit("2026-03-10T00:00:00Z", jd, qClose / 0.65, null, 0.35, null,
                18.0, null, earthLon, null, 0.0, null, 1.5, null, qClose, null,
                null, null, 0, null, null, null, List.of(), null, jd - 1.5);
        var neoObs = synthesizePerturbed(fastNeo, SITE, shortOffsets, 0.15);
        var neoSol = OrbitDetermination.fit(neoObs, SITE);
        assertTrue("Short-arc fast NEO keeps high P(NEO), got " + neoSol.orbit().neoProbability(),
                neoSol.orbit().neoProbability() > 90.0);
        var neoLatest = java.time.Instant.ofEpochMilli(neoObs.getLast().midpointMillis());
        for (int day : new int[]{1, 2}) {
            var t = neoLatest.plus(java.time.Duration.ofDays(day));
            var pred = RecoveryEphemeris.predict(neoSol.orbit(), neoSol.recoverySamples(), t, SITE);
            var truth = RecoveryEphemeris.direction(fastNeo, t, SITE);
            assertNotNull(pred);
            assertNotNull(pred.ellipse());
            assertTrue("Short-arc fast NEO day " + day + " ellipse contains true position",
                    pred.ellipse().contains(pred.direction(), truth));
        }
    }

    private static List<MpcObservation> synthesizePerturbed(FindOrb.Orbit truth, ObservingSite site, double[] dayOffsets, double noiseArcsec) {
        Random rng = new Random(7L);
        var start = OrbitGeometry.jdToInstant(truth.epochJd());
        List<MpcObservation> obs = new ArrayList<>(dayOffsets.length);
        for (int k = 0; k < dayOffsets.length; k++) {
            var t = start.plusMillis(Math.round(dayOffsets[k] * 86_400_000.0));
            var d = RecoveryEphemeris.direction(truth, t, site);
            double cos = Math.max(0.05, Math.cos(Math.toRadians(d.dec())));
            double ra = eu.startales.spacepixels.util.SkyMath.normalizeDegrees(d.ra() + rng.nextGaussian() * noiseArcsec / (3600.0 * cos));
            double dec = d.dec() + rng.nextGaussian() * noiseArcsec / 3600.0;
            obs.add(new MpcObservation(k + 1, t.toEpochMilli(), 30_000, 0, 0, ra, dec, noiseArcsec, noiseArcsec, "Gaia3", ""));
        }
        return obs;
    }

    /** Rejects fewer than three observations cleanly. */
    @Test
    public void rejectsTooFewObservations() {
        try {
            OrbitDetermination.fit(List.of(), SITE);
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("At least three"));
        }
    }

    private static List<MpcObservation> synthesize(FindOrb.Orbit truth, ObservingSite site, double[] dayOffsets, double noiseArcsec) {
        Random rng = new Random(99L);
        List<MpcObservation> obs = new ArrayList<>(dayOffsets.length);
        for (int k = 0; k < dayOffsets.length; k++) {
            double jdUtc = truth.epochJd() + dayOffsets[k];
            double jdTt = EarthEphemeris.utcToTt(jdUtc);
            double[] rObs = EarthEphemeris.observerPositionJ2000(jdUtc, jdTt, site);
            double lt = 0.0;
            double[] rho = null;
            for (int it = 0; it < 3; it++) {
                double[] pos = OrbitGeometry.positionAt(truth, jdTt - lt);
                rho = new double[]{pos[0] - rObs[0], pos[1] - rObs[1], pos[2] - rObs[2]};
                lt = norm(rho) / EarthEphemeris.SPEED_OF_LIGHT_AU_PER_DAY;
            }
            double[] eq = EarthEphemeris.eclipticToEquatorial(rho);
            double r = norm(eq);
            double ra = Math.toDegrees(Math.atan2(eq[1], eq[0]));
            if (ra < 0) ra += 360.0;
            double dec = Math.toDegrees(Math.asin(eq[2] / r));
            ra += (rng.nextGaussian() * noiseArcsec / 3600.0) / Math.cos(Math.toRadians(dec));
            dec += rng.nextGaussian() * noiseArcsec / 3600.0;
            long ms = OrbitGeometry.jdToInstant(jdUtc).toEpochMilli();
            obs.add(new MpcObservation(k + 1, ms, 30_000, 0, 0, ra, dec, noiseArcsec, noiseArcsec, "Gaia3", ""));
        }
        return obs;
    }

    private static double norm(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }
}
