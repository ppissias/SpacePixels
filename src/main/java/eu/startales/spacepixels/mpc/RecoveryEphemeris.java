package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.SkyMath;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Short-term recovery pointings from fitted heliocentric elements and the observer at reception. Uses N-body
 * propagation (Sun plus Venus, Earth–Moon, Mars, Jupiter and Saturn), topocentric parallax, iterated light travel
 * time, tangent-plane Line-of-Variation (LOV) uncertainty ellipses, Sun/Moon observing constraints, IAU H–G relative
 * brightness forecasting, and FOV-aware mosaic planning.
 */
public final class RecoveryEphemeris {
    /** Default slope parameter G for IAU H–G asteroid phase-curve brightness forecasting. */
    private static final double DEFAULT_SLOPE_G = 0.15;
    /** Maximum panels printed per side along the LOV so huge 1-night arcs stay readable. */
    private static final int MAX_PANELS_PER_SIDE = 4;
    /** The share of the camera's narrower side that the 3σ ellipse's length may take for one pointing to cover it. */
    static final double SINGLE_FIELD_SHARE = 0.85;

    private RecoveryEphemeris() { }

    /** Astrometric J2000 equatorial direction in decimal degrees. */
    public record Direction(double ra, double dec) { }

    /**
     * Tangent-plane Line-of-Variation (LOV) uncertainty footprint enclosing the recovery orbit ensemble:
     * semi-major and semi-minor half-axes in arcminutes and major-axis position angle in {@code [0, 180)} degrees
     * east of north.
     */
    public record UncertaintyEllipse(double semiMajorArcmin, double semiMinorArcmin, double paDegrees, int usableSamples) {
        /** Whether {@code target} lies inside this tangent-plane ellipse centered on {@code nominal}. */
        public boolean contains(Direction nominal, Direction target) {
            if (nominal == null || target == null) return false;
            double cosDec = Math.max(1e-6, Math.cos(Math.toRadians(nominal.dec)));
            double east = SkyMath.normalizeSignedDegrees(target.ra - nominal.ra) * cosDec * 60.0;
            double north = (target.dec - nominal.dec) * 60.0;
            double phi = Math.toRadians(paDegrees);
            double uE = Math.sin(phi), uN = Math.cos(phi);
            double along = east * uE + north * uN;
            double across = -east * uN + north * uE;
            double a = Math.max(0.05, semiMajorArcmin);
            double b = Math.max(0.05, semiMinorArcmin);
            return (along * along) / (a * a) + (across * across) / (b * b) <= 1.0;
        }

        /**
         * How far {@code target} lies from {@code nominal} in standard deviations of this 3σ ellipse: 3 on its edge,
         * below 3 inside. Null without a target.
         */
        public Double sigma(Direction nominal, Direction target) {
            if (nominal == null || target == null) return null;
            double cosDec = Math.max(1e-6, Math.cos(Math.toRadians(nominal.dec)));
            double east = SkyMath.normalizeSignedDegrees(target.ra - nominal.ra) * cosDec * 60.0;
            double north = (target.dec - nominal.dec) * 60.0;
            double phi = Math.toRadians(paDegrees);
            double uE = Math.sin(phi), uN = Math.cos(phi);
            double along = east * uE + north * uN;
            double across = -east * uN + north * uE;
            double a = Math.max(0.05, semiMajorArcmin);
            double b = Math.max(0.05, semiMinorArcmin);
            return 3.0 * Math.sqrt((along * along) / (a * a) + (across * across) / (b * b));
        }
    }

    /** One telescope pointing along the LOV for multi-panel mosaic recovery. */
    public record MosaicPanel(String label, double offsetArcmin, Direction direction) { }

    /** Camera-FOV coverage assessment and ordered mosaic pointings along the LOV. */
    public record MosaicPlan(int totalPanels, boolean singleFrame, double stepArcmin, List<MosaicPanel> panels) { }

    /**
     * Read-only trial orbit fit combining the observer's own measurements with an MPC ITF candidate tracklet to test
     * whether they belong to the same object and produce a tighter multi-night recovery pointing.
     */
    public record ItfTrialFit(MpcItfCatalog.Match match, OrbitDetermination.Solution solution,
                              int ownObservationCount, int itfObservationCount,
                              double overallRmsArcsec, double ownRmsArcsec, double itfRmsArcsec,
                              double arcDays, String verdict) { }

    /**
     * Full recovery ephemeris row: J2000 direction, apparent motion (″/min) and PA (° E of N), local altitude/azimuth
     * and Sun altitude (null when geocentric), Moon separation (°) and illumination (%), radial and LOV uncertainty,
     * brightness change relative to discovery ({@code deltaMagnitude}, positive = fainter) and estimated V magnitude,
     * plus heliocentric/geocentric distances (AU) and phase angle (°).
     */
    public record Point(Direction direction, double motion, double pa, Double altitude, Double azimuth,
                        Double sunAltitude, double moonSeparationDeg, double moonIlluminationPercent,
                        Double radius, UncertaintyEllipse ellipse, int usableSamples,
                        Double deltaMagnitude, Double predictedMagnitude,
                        double heliocentricAu, double geocentricAu, double phaseAngleDeg) { }

    /** Internal heliocentric/topocentric geometry result at one epoch. */
    private record Geometry(Direction direction, double heliocentricAu, double geocentricAu, double phaseAngleDeg) { }

    /** Projects an orbit at UTC with N-body perturbations, topocentric parallax and iterated one-way light time. */
    public static Direction direction(FindOrb.Orbit orbit, Instant utc, ObservingSite site) {
        Geometry g = geometry(orbit, utc, site);
        return g == null ? null : g.direction();
    }

    /** Predicts the nominal pointing, motion, observing constraints and LOV uncertainty without a reference brightness epoch. */
    public static Point predict(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, Instant utc, ObservingSite site) {
        return predict(orbit, samples, utc, site, null);
    }

    /**
     * Predicts the nominal pointing, one-minute apparent motion, Sun/Moon/horizon geometry, LOV uncertainty ellipse,
     * and relative brightness change from {@code referenceUtc} (or null to omit {@code deltaMagnitude}).
     */
    public static Point predict(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, Instant utc, ObservingSite site,
                                Instant referenceUtc) {
        Prediction prediction = prediction(orbit, samples, utc, site, referenceUtc);
        return prediction == null ? null : prediction.point();
    }

    /** A prediction and where each orbit of the ensemble puts the object, for drawing the uncertainty. */
    public record Prediction(Point point, List<Direction> samples) { }

    /** {@link #predict(FindOrb.Orbit, List, Instant, ObservingSite, Instant)} with the ensemble's positions; null when the orbit cannot be propagated. */
    public static Prediction prediction(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, Instant utc, ObservingSite site,
                                        Instant referenceUtc) {
        Geometry g = geometry(orbit, utc, site);
        Direction next = direction(orbit, utc.plusSeconds(60), site);
        if (g == null || next == null) return null;
        Direction p = g.direction();

        double radius = 0;
        List<Direction> sampleDirs = new ArrayList<>();
        if (samples != null) {
            for (FindOrb.Orbit sample : samples) {
                Direction s = direction(sample, utc, site);
                if (s == null) continue;
                sampleDirs.add(s);
                radius = Math.max(radius, 60.0 * SkyMath.separationDegrees(p.ra, p.dec, s.ra, s.dec));
            }
        }
        UncertaintyEllipse ellipse = sampleDirs.isEmpty() ? null : computeEllipse(p, sampleDirs);

        double jdUtc = OrbitGeometry.instantToJd(utc);
        double jdTt = EarthEphemeris.utcToTt(jdUtc);
        Direction sun = sunDirection(jdTt);
        Direction moon = moonDirection(jdTt);
        double moonSep = SkyMath.separationDegrees(p.ra, p.dec, moon.ra, moon.dec);
        double moonSunSep = SkyMath.separationDegrees(sun.ra, sun.dec, moon.ra, moon.dec);
        double moonIllum = 50.0 * (1.0 - Math.cos(Math.toRadians(moonSunSep)));

        Double altitude = null, azimuth = null, sunAltitude = null;
        if (site != null) {
            double[] horiz = SkyMath.horizontal(p.ra, p.dec, site.latitudeDeg(), site.longitudeDeg(), utc.toEpochMilli());
            altitude = horiz[0];
            azimuth = horiz[1];
            sunAltitude = SkyMath.horizontal(sun.ra, sun.dec, site.latitudeDeg(), site.longitudeDeg(), utc.toEpochMilli())[0];
        }

        double geomMag = reducedMagnitudeOffset(g.heliocentricAu(), g.geocentricAu(), g.phaseAngleDeg());
        Double deltaMag = null;
        if (referenceUtc != null) {
            Geometry ref = geometry(orbit, referenceUtc, site);
            if (ref != null) {
                double refOffset = reducedMagnitudeOffset(ref.heliocentricAu(), ref.geocentricAu(), ref.phaseAngleDeg());
                if (Double.isFinite(geomMag) && Double.isFinite(refOffset)) {
                    deltaMag = geomMag - refOffset;
                }
            }
        }
        Double predictedMag = (orbit.absoluteMagnitude() != null && Double.isFinite(orbit.absoluteMagnitude())
                && Double.isFinite(geomMag)) ? orbit.absoluteMagnitude() + geomMag : null;

        return new Prediction(new Point(p, SkyMath.separationArcsec(p.ra, p.dec, next.ra, next.dec),
                SkyMath.positionAngleDegrees(p.ra, p.dec, next.ra, next.dec),
                altitude, azimuth, sunAltitude, moonSep, moonIllum,
                sampleDirs.isEmpty() ? null : radius, ellipse, sampleDirs.size(),
                deltaMag, predictedMag, g.heliocentricAu(), g.geocentricAu(), g.phaseAngleDeg()), List.copyOf(sampleDirs));
    }

    /** The Sun's geocentric J2000 direction at a time. */
    public static Direction sun(Instant utc) {
        return sunDirection(EarthEphemeris.utcToTt(OrbitGeometry.instantToJd(utc)));
    }

    /** The Moon's geocentric J2000 direction at a time (to about 0.1°). */
    public static Direction moon(Instant utc) {
        return moonDirection(EarthEphemeris.utcToTt(OrbitGeometry.instantToJd(utc)));
    }

    /**
     * Plans single-frame or multi-panel LOV mosaic pointings for a sensor whose narrower FOV dimension is
     * {@code fovShortArcmin} (in arcminutes), using a 20% panel overlap margin. Lists at most
     * {@value #MAX_PANELS_PER_SIDE} panels on each side of the centre, as the plan text and chart show them.
     */
    public static MosaicPlan mosaicPlan(Direction nominal, UncertaintyEllipse ellipse, double fovShortArcmin) {
        return mosaicPlan(nominal, ellipse, fovShortArcmin, MAX_PANELS_PER_SIDE);
    }

    /** The most panels an exported mosaic lists on each side of the centre: every panel of any plannable ellipse. */
    public static final int EXPORT_PANELS_PER_SIDE = 200;

    /** As {@link #mosaicPlan(Direction, UncertaintyEllipse, double)}, listing up to {@code maxPerSide} panels each side. */
    public static MosaicPlan mosaicPlan(Direction nominal, UncertaintyEllipse ellipse, double fovShortArcmin, int maxPerSide) {
        if (nominal == null || !(fovShortArcmin > 0) || !Double.isFinite(fovShortArcmin)) return null;
        double step = 0.80 * fovShortArcmin;
        if (ellipse == null || 2.0 * ellipse.semiMajorArcmin() <= SINGLE_FIELD_SHARE * fovShortArcmin) {
            return new MosaicPlan(1, true, step, List.of(new MosaicPanel("Center", 0.0, nominal)));
        }
        int halfPanels = (int) Math.ceil(Math.max(0.0, ellipse.semiMajorArcmin() - SINGLE_FIELD_SHARE / 2 * fovShortArcmin) / step);
        int totalPanels = 1 + 2 * halfPanels;
        int listedPerSide = Math.min(halfPanels, Math.max(0, maxPerSide));
        List<MosaicPanel> panels = new ArrayList<>(1 + 2 * listedPerSide);
        panels.add(new MosaicPanel("Center", 0.0, nominal));
        for (int k = 1; k <= listedPerSide; k++) {
            double offset = k * step;
            panels.add(new MosaicPanel("LOV +" + k, offset, offsetDirection(nominal, offset, ellipse.paDegrees())));
            panels.add(new MosaicPanel("LOV -" + k, -offset, offsetDirection(nominal, offset,
                    SkyMath.normalizeDegrees(ellipse.paDegrees() + 180.0))));
        }
        return new MosaicPlan(totalPanels, false, step, List.copyOf(panels));
    }

    /**
     * Scans forward from {@code searchStart} (up to 36 hours in 15-minute steps) for the first observing slot where
     * the target is at least {@code minAltDeg} above the horizon during astronomical darkness (falling back to
     * nautical twilight {@code <= -12 deg} if no astronomical dark window occurs, e.g. high-latitude summer).
     */
    public static Instant nextDarkWindow(FindOrb.Orbit orbit, Instant searchStart, ObservingSite site, double minAltDeg) {
        if (orbit == null || searchStart == null || site == null) return null;
        long quarterHourMs = 15L * 60_000L;
        long alignedMs = ((searchStart.toEpochMilli() + quarterHourMs - 1) / quarterHourMs) * quarterHourMs;
        Instant base = Instant.ofEpochMilli(alignedMs);
        Instant nauticalFallback = null;
        for (int step = 0; step < 144; step++) {
            Instant t = base.plus(step * 15L, ChronoUnit.MINUTES);
            double jdTt = EarthEphemeris.utcToTt(OrbitGeometry.instantToJd(t));
            Direction sun = sunDirection(jdTt);
            double sunAlt = SkyMath.horizontal(sun.ra, sun.dec, site.latitudeDeg(), site.longitudeDeg(), t.toEpochMilli())[0];
            if (sunAlt > -12.0) continue;
            Direction target = direction(orbit, t, site);
            if (target == null) continue;
            double targetAlt = SkyMath.horizontal(target.ra, target.dec, site.latitudeDeg(), site.longitudeDeg(), t.toEpochMilli())[0];
            if (targetAlt < minAltDeg) continue;
            if (sunAlt <= -18.0) return t;
            if (nauticalFallback == null) nauticalFallback = t;
        }
        return nauticalFallback;
    }

    /** Concise twilight regime label for a Sun altitude in degrees. */
    public static String twilightLabel(Double sunAltitudeDeg) {
        if (sunAltitudeDeg == null || !Double.isFinite(sunAltitudeDeg)) return "—";
        if (sunAltitudeDeg <= -18.0) return "Dark";
        if (sunAltitudeDeg <= -12.0) return "Astro";
        if (sunAltitudeDeg <= -6.0) return "Naut";
        if (sunAltitudeDeg < 0.0) return "Civil";
        return "Day";
    }

    /**
     * Runs a read-only preliminary orbit fit combining {@code ownObservations} (with their observing sites) and an
     * MPC ITF candidate tracklet (treated geocentrically, since {@code itf.txt.gz} carries only the 3-character
     * observatory code). Intended solely for verifying a candidate link and planning recovery pointings — ITF
     * observations must never be exported as the user's own astrometry.
     */
    public static ItfTrialFit fitItfTrial(List<OrbitDetermination.SitedObservation> ownObservations,
                                          MpcItfCatalog.Match match) {
        if (ownObservations == null || ownObservations.isEmpty()) {
            throw new IllegalArgumentException("At least one measured observation of this object is required.");
        }
        if (match == null || match.tracklet() == null) {
            throw new IllegalArgumentException("Select an MPC ITF candidate tracklet first.");
        }
        List<MpcObservation> itfObs = MpcItfCatalog.toMpcObservations(match.tracklet());
        if (itfObs.isEmpty()) {
            throw new IllegalArgumentException("The selected ITF tracklet has no retained observation lines.");
        }
        record Tagged(OrbitDetermination.SitedObservation obs, boolean fromItf) { }
        List<Tagged> tagged = new ArrayList<>(ownObservations.size() + itfObs.size());
        for (var o : ownObservations) tagged.add(new Tagged(o, false));
        for (var o : itfObs) tagged.add(new Tagged(new OrbitDetermination.SitedObservation(o, null), true));
        if (tagged.size() < 3) {
            throw new IllegalArgumentException("At least three combined observations are required to fit a trial orbit.");
        }
        tagged.sort(java.util.Comparator.comparingLong(t -> t.obs().observation().midpointMillis()));

        List<OrbitDetermination.SitedObservation> combined = tagged.stream().map(Tagged::obs).toList();
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(combined);
        var residuals = solution.orbit().residuals();
        double ownSq = 0, itfSq = 0;
        int ownCount = 0, itfCount = 0;
        for (int i = 0; i < Math.min(tagged.size(), residuals.size()); i++) {
            var r = residuals.get(i);
            double sq = r.raArcsec() * r.raArcsec() + r.decArcsec() * r.decArcsec();
            if (tagged.get(i).fromItf()) {
                itfSq += sq;
                itfCount++;
            } else {
                ownSq += sq;
                ownCount++;
            }
        }
        double overallRms = solution.orbit().rmsArcsec() != null && Double.isFinite(solution.orbit().rmsArcsec())
                ? solution.orbit().rmsArcsec()
                : Math.sqrt((ownSq + itfSq) / Math.max(1, 2 * (ownCount + itfCount)));
        double ownRms = ownCount > 0 ? Math.sqrt(ownSq / (2.0 * ownCount)) : Double.NaN;
        double itfRms = itfCount > 0 ? Math.sqrt(itfSq / (2.0 * itfCount)) : Double.NaN;
        double arcDays = (tagged.getLast().obs().observation().midpointMillis()
                - tagged.getFirst().obs().observation().midpointMillis()) / 86_400_000.0;
        String verdict;
        if (overallRms <= 1.5) {
            verdict = "Likely same object";
        } else if (overallRms <= 4.0) {
            verdict = "Possible link (check ITF station parallax / timing)";
        } else {
            verdict = "Unlikely link (large residuals)";
        }
        return new ItfTrialFit(match, solution, ownCount, itfCount, overallRms, ownRms, itfRms, arcDays, verdict);
    }

    /**
     * Moves {@code origin} by {@code distanceArcmin} along the great circle at position angle {@code paDegrees}
     * (measured east of north).
     */
    public static Direction offsetDirection(Direction origin, double distanceArcmin, double paDegrees) {
        double d = Math.toRadians(distanceArcmin / 60.0);
        double pa = Math.toRadians(paDegrees);
        double dec1 = Math.toRadians(origin.dec);
        double ra1 = Math.toRadians(origin.ra);
        double sinDec2 = Math.sin(dec1) * Math.cos(d) + Math.cos(dec1) * Math.sin(d) * Math.cos(pa);
        double dec2 = Math.asin(Math.max(-1.0, Math.min(1.0, sinDec2)));
        double y = Math.sin(pa) * Math.sin(d) * Math.cos(dec1);
        double x = Math.cos(d) - Math.sin(dec1) * Math.sin(dec2);
        double ra2 = ra1 + Math.atan2(y, x);
        return new Direction(SkyMath.normalizeDegrees(Math.toDegrees(ra2)), Math.toDegrees(dec2));
    }

    /** Geocentric J2000 equatorial direction of the Sun at {@code jdTt}. */
    static Direction sunDirection(double jdTt) {
        double[] earth = EarthEphemeris.earthPositionJ2000(jdTt);
        double[] eq = EarthEphemeris.eclipticToEquatorial(new double[]{-earth[0], -earth[1], -earth[2]});
        return new Direction(SkyMath.normalizeDegrees(Math.toDegrees(Math.atan2(eq[1], eq[0]))),
                Math.toDegrees(Math.atan2(eq[2], Math.hypot(eq[0], eq[1]))));
    }

    /**
     * Geocentric J2000 equatorial direction of the Moon at {@code jdTt} via abridged Meeus Ch. 47 periodic terms
     * (accurate to &lt; 0.1 deg, intended for Moon separation and illuminated-fraction planning).
     */
    static Direction moonDirection(double jdTt) {
        double t = (jdTt - OrbitGeometry.J2000) / 36_525.0;
        double lPrime = Math.toRadians(SkyMath.normalizeDegrees(218.3164477 + 481_267.88123421 * t));
        double d = Math.toRadians(SkyMath.normalizeDegrees(297.8501921 + 445_267.1114034 * t));
        double m = Math.toRadians(SkyMath.normalizeDegrees(357.5291092 + 35_999.0502909 * t));
        double mPrime = Math.toRadians(SkyMath.normalizeDegrees(134.9633964 + 477_198.8675055 * t));
        double f = Math.toRadians(SkyMath.normalizeDegrees(93.2720950 + 483_202.0175233 * t));

        double dLonDeg = 6.288774 * Math.sin(mPrime)
                + 1.274027 * Math.sin(2 * d - mPrime)
                + 0.658314 * Math.sin(2 * d)
                + 0.213618 * Math.sin(2 * mPrime)
                - 0.185116 * Math.sin(m)
                - 0.114332 * Math.sin(2 * f)
                + 0.058793 * Math.sin(2 * d - 2 * mPrime)
                + 0.057066 * Math.sin(2 * d - m - mPrime)
                + 0.053322 * Math.sin(2 * d + mPrime)
                + 0.045758 * Math.sin(2 * d - m);
        double latDeg = 5.128122 * Math.sin(f)
                + 0.280602 * Math.sin(mPrime + f)
                + 0.277693 * Math.sin(mPrime - f)
                + 0.173237 * Math.sin(2 * d - f)
                + 0.055413 * Math.sin(2 * d - mPrime + f)
                + 0.046271 * Math.sin(2 * d - mPrime - f);

        // Precess ecliptic longitude of date back to J2000 (general precession ~1.39697 deg/century).
        double lonRad = lPrime + Math.toRadians(dLonDeg - 1.396971 * t);
        double latRad = Math.toRadians(latDeg);
        double[] ecl = {Math.cos(latRad) * Math.cos(lonRad), Math.cos(latRad) * Math.sin(lonRad), Math.sin(latRad)};
        double[] eq = EarthEphemeris.eclipticToEquatorial(ecl);
        return new Direction(SkyMath.normalizeDegrees(Math.toDegrees(Math.atan2(eq[1], eq[0]))),
                Math.toDegrees(Math.atan2(eq[2], Math.hypot(eq[0], eq[1]))));
    }

    /** IAU H–G geometric + phase magnitude offset {@code V - H} for slope parameter {@value #DEFAULT_SLOPE_G}. */
    static double reducedMagnitudeOffset(double rAu, double deltaAu, double phaseAngleDeg) {
        if (!(rAu > 0) || !(deltaAu > 0) || !Double.isFinite(phaseAngleDeg)) return Double.NaN;
        double halfAlpha = Math.toRadians(Math.max(0.0, Math.min(179.0, phaseAngleDeg)) * 0.5);
        double tanHalf = Math.tan(halfAlpha);
        double phi1 = Math.exp(-3.33 * Math.pow(tanHalf, 0.63));
        double phi2 = Math.exp(-1.87 * Math.pow(tanHalf, 1.22));
        double phaseFactor = (1.0 - DEFAULT_SLOPE_G) * phi1 + DEFAULT_SLOPE_G * phi2;
        if (!(phaseFactor > 0)) return Double.NaN;
        return 5.0 * Math.log10(rAu * deltaAu) - 2.5 * Math.log10(phaseFactor);
    }

    /**
     * Projects recovery sample directions onto the nominal tangent plane and extracts the LOV ellipse. The principal
     * axis orientation is fitted on the central 90% of samples (when at least 10 are present) so an extreme tail orbit
     * cannot rotate the ellipse away from the Line of Variation, while the semi-axes still enclose all samples.
     */
    private static UncertaintyEllipse computeEllipse(Direction nominal, List<Direction> sampleDirs) {
        double cosDec = Math.max(1e-6, Math.cos(Math.toRadians(nominal.dec)));
        int n = sampleDirs.size();
        double[] east = new double[n];
        double[] north = new double[n];
        double[] dist = new double[n];
        for (int i = 0; i < n; i++) {
            Direction s = sampleDirs.get(i);
            east[i] = SkyMath.normalizeSignedDegrees(s.ra - nominal.ra) * cosDec * 60.0;
            north[i] = (s.dec - nominal.dec) * 60.0;
            dist[i] = Math.hypot(east[i], north[i]);
        }
        double coreCut = Double.POSITIVE_INFINITY;
        if (n >= 10) {
            double[] sorted = dist.clone();
            java.util.Arrays.sort(sorted);
            coreCut = sorted[Math.min(n - 1, (int) Math.floor(0.90 * n))];
        }
        double sEE = 0, sNN = 0, sEN = 0;
        for (int i = 0; i < n; i++) {
            if (dist[i] > coreCut) continue;
            sEE += east[i] * east[i];
            sNN += north[i] * north[i];
            sEN += east[i] * north[i];
        }
        double phi = 0.5 * Math.atan2(2.0 * sEN, sNN - sEE);
        double uE = Math.sin(phi), uN = Math.cos(phi);
        double maxMajor = 0, maxMinor = 0;
        for (int i = 0; i < n; i++) {
            double along = Math.abs(east[i] * uE + north[i] * uN);
            double across = Math.abs(-east[i] * uN + north[i] * uE);
            if (along > maxMajor) maxMajor = along;
            if (across > maxMinor) maxMinor = across;
        }
        double paDeg = Math.toDegrees(phi) % 180.0;
        if (paDeg < 0) paDeg += 180.0;
        if (maxMinor > maxMajor) {
            double tmp = maxMajor;
            maxMajor = maxMinor;
            maxMinor = tmp;
            paDeg = (paDeg + 90.0) % 180.0;
        }
        double alignedPhi = Math.toRadians(paDeg);
        double aE = Math.sin(alignedPhi), aN = Math.cos(alignedPhi);
        double[] absAlong = new double[n];
        double[] absAcross = new double[n];
        double a0 = Math.max(0.05, maxMajor);
        double b0 = Math.max(0.05, maxMinor);
        double maxNormSq = 0.0;
        for (int i = 0; i < n; i++) {
            double u = Math.abs(east[i] * aE + north[i] * aN);
            double v = Math.abs(-east[i] * aN + north[i] * aE);
            absAlong[i] = u;
            absAcross[i] = v;
            double normSq = (u * u) / (a0 * a0) + (v * v) / (b0 * b0);
            if (normSq > maxNormSq) maxNormSq = normSq;
        }
        if (maxNormSq > 1.0) {
            // Find the aspect ratio r = b / a in (0, 1] minimizing semi-axis sum (a + b) while enclosing every sample.
            // Unlike uniform scaling, this avoids inflating a thin curved LOV's major axis by sqrt(2) for a small
            // cross-axis deflection while reducing to the exact enclosing circle on isotropic 2D clouds.
            double lo = Math.log(1e-4);
            double hi = 0.0;
            double phiGold = (Math.sqrt(5.0) - 1.0) * 0.5;
            double c = hi - phiGold * (hi - lo);
            double d = lo + phiGold * (hi - lo);
            double fc = enclosingSemiAxisSum(absAlong, absAcross, Math.exp(c));
            double fd = enclosingSemiAxisSum(absAlong, absAcross, Math.exp(d));
            for (int iter = 0; iter < 32; iter++) {
                if (fc < fd) {
                    hi = d;
                    d = c;
                    fd = fc;
                    c = hi - phiGold * (hi - lo);
                    fc = enclosingSemiAxisSum(absAlong, absAcross, Math.exp(c));
                } else {
                    lo = c;
                    c = d;
                    fc = fd;
                    d = lo + phiGold * (hi - lo);
                    fd = enclosingSemiAxisSum(absAlong, absAcross, Math.exp(d));
                }
            }
            double bestR = Math.exp(0.5 * (lo + hi));
            double bestSum = enclosingSemiAxisSum(absAlong, absAcross, bestR);
            double circleSum = enclosingSemiAxisSum(absAlong, absAcross, 1.0);
            if (circleSum < bestSum) bestR = 1.0;
            double a = enclosingSemiMajor(absAlong, absAcross, bestR) * (1.0 + 1e-9);
            maxMajor = a;
            maxMinor = a * bestR;
        }
        return new UncertaintyEllipse(maxMajor, maxMinor, paDeg, n);
    }

    /** Smallest semi-major axis {@code a} enclosing all {@code (u, v)} samples at fixed aspect ratio {@code r = b / a}. */
    private static double enclosingSemiMajor(double[] absAlong, double[] absAcross, double r) {
        double a = 0.05;
        for (int i = 0; i < absAlong.length; i++) {
            double req = Math.hypot(absAlong[i], absAcross[i] / r);
            if (req > a) a = req;
        }
        return a;
    }

    /** Objective {@code a + b} minimized over aspect ratio {@code r = b / a} to tighten the enclosing ellipse. */
    private static double enclosingSemiAxisSum(double[] absAlong, double[] absAcross, double r) {
        return enclosingSemiMajor(absAlong, absAcross, r) * (1.0 + r);
    }

    /** Propagates heliocentric state with N-body perturbations + light-time iteration and extracts distances & phase. */
    private static Geometry geometry(FindOrb.Orbit orbit, Instant utc, ObservingSite site) {
        double jd = OrbitGeometry.instantToJd(utc);
        double tt = EarthEphemeris.utcToTt(jd);
        double[] observer = EarthEphemeris.observerPositionJ2000(jd, tt, site);
        double delay = 0;
        double[] object = null;
        double[] line = new double[3];
        double range = 0;
        for (int i = 0; i < 3; i++) {
            object = OrbitDetermination.propagateOrbitPerturbed(orbit, tt - delay);
            if (object == null) return null;
            for (int axis = 0; axis < 3; axis++) line[axis] = object[axis] - observer[axis];
            range = Math.hypot(Math.hypot(line[0], line[1]), line[2]);
            if (!(range > 0) || !Double.isFinite(range)) return null;
            delay = range / EarthEphemeris.SPEED_OF_LIGHT_AU_PER_DAY;
        }
        double rAu = Math.hypot(Math.hypot(object[0], object[1]), object[2]);
        double cosPhase = (rAu > 0 && range > 0)
                ? (object[0] * line[0] + object[1] * line[1] + object[2] * line[2]) / (rAu * range) : 0.0;
        double phaseDeg = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosPhase))));
        double[] eq = EarthEphemeris.eclipticToEquatorial(line);
        Direction dir = new Direction(SkyMath.normalizeDegrees(Math.toDegrees(Math.atan2(eq[1], eq[0]))),
                Math.toDegrees(Math.atan2(eq[2], Math.hypot(eq[0], eq[1]))));
        return new Geometry(dir, rAu, range, phaseDeg);
    }
}
