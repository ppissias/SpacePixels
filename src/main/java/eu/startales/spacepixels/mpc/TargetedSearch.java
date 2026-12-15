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

import eu.startales.spacepixels.detection.DataQualityAreas;
import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.util.SkyMath;
import io.github.ppissias.jtransient.core.PathSearch;
import io.github.ppissias.jtransient.execution.CancellationScope;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The targeted search for a predicted object in a session's frames, shared by the command line ({@code recover},
 * {@code board}) and the Follow-up planner: where the fitted orbit falls in the frames ({@link #path}), and a search
 * along it with JTransient's {@link PathSearch} ({@link #search}).
 *
 * <p>The searched area is the prediction's 3σ uncertainty ellipse at the path's middle frame, from the fit's ensemble,
 * widened by {@value #MARGIN_ARCSEC}" (at least {@value #MIN_AREA_ARCSEC}"), up to {@link PredictionReach#SEARCHABLE_ARCSEC}".
 * The ensemble's orbits can move differently during a long session: when their paths drift apart from the nominal one
 * by more than half a star width over the frames, the ensemble is split into groups whose paths agree within that, at
 * most {@value #MAX_MOTIONS}, and each group's motion is followed over the band of the ellipse its members lie in.
 * Up to four control places beside the searched region (across the ellipse's long axis first), searched with the same
 * motions and areas, give the noise level
 * reached with that many tries: {@value #FOUND} needs a signal-to-noise of 5 and 2 above every control, {@value #POSSIBLE}
 * 4 and 1 above every control. When no control place fits beside the region (a region filling the frames), the best
 * other peak of the same search, away from the place found, stands in for them, provided the region is large; without
 * either, the result is at most {@value #POSSIBLE}.</p>
 *
 * <p>A prediction uncertain by more than {@link PredictionReach#SEARCHABLE_ARCSEC}" is not searched unless asked
 * ({@code wholeEllipse}): the whole ellipse is then searched where it lies on the frames, with the same motions; with
 * more places tried, the noise peaks are higher, so only a brighter object stands out.</p>
 */
public final class TargetedSearch {
    /** A verdict of {@link #search}. */
    public static final String FOUND = "found", POSSIBLE = "possible", NOT_FOUND = "not found";
    /** What is added to the uncertainty ellipse's semi-axes, arcseconds: the measurement and the plate solution. */
    public static final double MARGIN_ARCSEC = 3;
    /** The smallest semi-axis searched, arcseconds. */
    public static final double MIN_AREA_ARCSEC = 5;
    /** Where a search's noise comparison came from (see {@link Result#controls}). */
    public static final String CONTROLS_BESIDE = "beside the searched region", CONTROLS_IN_REGION = "elsewhere in the searched region",
            CONTROLS_NONE = "none";
    /**
     * The in-region comparison is used only when the places tried away from the found one outnumber, by this factor, the
     * places near it: a small region's other peak comes from too few tries to stand for the noise.
     */
    private static final double IN_REGION_SHARE = 5;
    /** The most motions followed in one session. */
    public static final int MAX_MOTIONS = 20;
    /** The ensemble's paths are worked out at this many frames spread over the path, and interpolated between them. */
    private static final int SAMPLED_FRAMES = 7;
    /** The control places lie at least this many pixels from the path, and beside the searched region. */
    private static final double CONTROL_DISTANCE = 400;
    /** The room a control place keeps from the searched region: the search's noise reach and filter margin. */
    private static final double CONTROL_GAP = 200;

    private TargetedSearch() { }

    /**
     * A fitted orbit and its recovery ensemble: what the search predicts from. The command line has an
     * {@link OrbitDetermination.Solution}; the Follow-up planner, the orbit and ensemble it was opened with.
     */
    public record Fitted(FindOrb.Orbit orbit, List<FindOrb.Orbit> recoverySamples) {
        public Fitted {
            recoverySamples = recoverySamples == null ? List.of() : List.copyOf(recoverySamples);
        }

        public static Fitted of(OrbitDetermination.Solution solution) {
            return new Fitted(solution.orbit(), solution.recoverySamples());
        }
    }

    /** One frame where an orbit falls: the frame, its number in the session, its middle time, the nominal pixel position, and the uncertainty (or null). */
    public record PathFrame(FitsFileInformation file, int number, Instant time, double x, double y, Double semiMajorArcmin) { }

    /**
     * Where an orbit falls in a session: the frames it lies inside that the user did not exclude, in order, how many it
     * lies inside that the user excluded, the session's frames, its plate solution, the site the positions are seen
     * from, and the session's prepared folder.
     */
    public record SessionPath(List<PathFrame> frames, int excluded, FitsFileInformation[] files, WcsCoordinateTransformer wcs,
                              ObservingSite site, File prepared) { }

    /**
     * The searched area on the sky, in arcseconds and degrees east of north, for the region drawn in a review; for a
     * radius given by the user, a circle.
     */
    public record Area(double semiMajorArcsec, double semiMinorArcsec, double paDegrees) { }

    /**
     * What a search gave: the verdict ({@value #FOUND}, {@value #POSSIBLE}, {@value #NOT_FOUND}, or "not searched: …" with
     * the reason), the frames on the path, the searched area (null when not searched) and the direction of its long axis
     * in the frames (degrees from the x axis towards the y axis), the prediction's largest 3σ
     * semi-major axis over the path in arcseconds, the star width in pixels, the pixel scale, the motions followed, the
     * signal-to-noise on the path and at the controls (null snr when no pixels could be used), and the best place: its
     * offset from the nominal prediction in the middle frame (pixels and arcseconds) and its position in every frame on
     * the path ({@link #at}). {@code search} is JTransient's own result, with its signal map, for a review.
     * {@code offsets} is the number of places tried (offsets over all motions), {@code beyondLimit} whether the whole
     * ellipse was searched beyond {@link PredictionReach#SEARCHABLE_ARCSEC}" on request, and {@code controls} where the
     * noise comparison came from: {@value #CONTROLS_BESIDE}, {@value #CONTROLS_IN_REGION} or {@value #CONTROLS_NONE}.
     * {@code controlPaths} gives, for each control place measured beside the region, its best path in every frame, for
     * the stacks a review shows beside the object's.
     */
    public record Result(String verdict, int framesOnPath, Area area, double areaAngleDegrees, double uncertaintyArcsec, double starWidthPixels,
                         double scaleArcsec, int motions, Double snr, List<Double> controlSnr, double dx, double dy,
                         double offsetArcsec, List<double[]> foundPath, PathFrame centre, PathSearch.Result search,
                         long offsets, boolean beyondLimit, String controls, List<List<double[]>> controlPaths) {
        /** Whether the object was found or possibly found, so the place means something. */
        public boolean located() {
            return FOUND.equals(verdict) || POSSIBLE.equals(verdict);
        }

        /** The best place in the path's i-th frame, {x, y} pixels; null when nothing was searched. */
        public double[] at(int i) {
            return foundPath == null ? null : foundPath.get(i);
        }

        /** The highest control signal-to-noise, or NaN without controls. */
        public double controlMax() {
            return controlSnr.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
        }

        static Result notSearched(String why, int frames, double uncertaintyArcsec, PathFrame centre) {
            return new Result(why, frames, null, 0, uncertaintyArcsec, 0, 0, 0, null, List.of(), 0, 0, 0, null, centre, null,
                    0, false, CONTROLS_NONE, List.of());
        }
    }

    /**
     * Where an orbit falls in a prepared session's frames, through the session's plate solution with its correction;
     * null for a session without a plate solution. The positions are seen from the session's own site (its frames'
     * headers, else {@code latitude}/{@code longitude}/{@code altitude}, else {@code fallback}). Frames the user excluded
     * ({@link FrameExclusions}) are left out of the path, and counted; the others keep their numbers. Whether a frame is
     * on the path depends on the nominal position alone, so the uncertainty, which propagates every recovery sample
     * orbit, is worked out only for the frames on the path.
     */
    public static SessionPath path(OrbitDetermination.Solution solution, File prepared, String latitude, String longitude,
                                   String altitude, ObservingSite fallback) throws Exception {
        return path(Fitted.of(solution), prepared, latitude, longitude, altitude, fallback);
    }

    /** As {@link #path(OrbitDetermination.Solution, File, String, String, String, ObservingSite)}, from an orbit and its ensemble. */
    public static SessionPath path(Fitted solution, File prepared, String latitude, String longitude,
                                   String altitude, ObservingSite fallback) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(prepared, null)) { files = importer.readHeaders(); }
        return path(solution, prepared, files, latitude, longitude, altitude, fallback, false);
    }

    /** Searches exactly the exposures of a chosen report in the report's frame order. */
    public static SessionPath path(Fitted solution, ReportedObjects.Report report, ObservingSite fallback) throws Exception {
        File prepared = report.folder().getAbsoluteFile().getParentFile();
        File[] frameFiles = report.frames().stream().map(frame -> new File(prepared, frame.fileName())).toArray(File[]::new);
        if (frameFiles.length == 0) throw new IOException("The report contains no frame list.");
        var scanned = FitsInput.inspect(frameFiles, null, false);
        FitsFileInformation[] files = new FitsFileInformation[scanned.length];
        for (int i = 0; i < scanned.length; i++) files[i] = scanned[i].information();
        return path(solution, prepared, files, null, null, null, fallback, true);
    }

    /** Projects the orbit into the admitted frames, preserving their order and the matching WCS. */
    private static SessionPath path(Fitted solution, File prepared, FitsFileInformation[] files, String latitude, String longitude,
                                    String altitude, ObservingSite fallback, boolean useSessionWcs) throws Exception {
        var correction = PlateSolutionCorrection.load(prepared);
        var resolved = WcsSolutionResolver.resolve(null, files, correction);
        if (resolved == null && useSessionWcs) {
            try (FitsImportService importer = new FitsImportService(prepared, null)) {
                resolved = WcsSolutionResolver.resolve(null, importer.readHeaders(), correction);
            }
        }
        if (resolved == null) return null;
        var wcs = resolved.getTransformer();
        ObservingSite resolvedSite = ObservingSite.resolve(files, latitude, longitude, altitude);
        ObservingSite site = resolvedSite != null ? resolvedSite : fallback;
        FrameExclusions exclusions = FrameExclusions.load(prepared);
        List<PathFrame> inside = new ArrayList<>();
        int excluded = 0;
        for (int k = 0; k < files.length; k++) {
            CancellationScope.check();
            FitsFileInformation file = files[k];
            Instant mid = Instant.ofEpochMilli(file.getObservationTimestamp() + file.getExposureDurationMillis() / 2);
            var nominal = RecoveryEphemeris.direction(solution.orbit(), mid, site);
            if (nominal == null) continue;
            double[] at = wcs.skyToPixel(nominal.ra(), nominal.dec());
            // A position that is not a number (a degenerate prediction) is on no frame: every comparison with it is false.
            if (!inFrame(at, file)) continue;
            RecoveryEphemeris.Point p = RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), mid, site);
            if (p == null) continue;
            double[] px = wcs.skyToPixel(p.direction().ra(), p.direction().dec());
            if (!inFrame(px, file)) continue;
            if (exclusions.isExcluded(file)) { excluded++; continue; }
            inside.add(new PathFrame(file, k + 1, mid, px[0], px[1], p.ellipse() == null ? null : p.ellipse().semiMajorArcmin()));
        }
        return new SessionPath(inside, excluded, files, wcs, site, prepared);
    }

    private static boolean inFrame(double[] at, FitsFileInformation file) {
        return at != null && Double.isFinite(at[0]) && Double.isFinite(at[1]) && at[0] >= 0 && at[1] >= 0
                && at[0] < file.getSizeWidth() && at[1] < file.getSizeHeight();
    }

    /** The pixel scale in arcseconds at a place in the frames. */
    public static double scaleArcsec(WcsCoordinateTransformer wcs, double x, double y) {
        var a = wcs.pixelToSky(x, y);
        var b = wcs.pixelToSky(x + 1, y);
        return SkyMath.separationArcsec(a.getRaDegrees(), a.getDecDegrees(), b.getRaDegrees(), b.getDecDegrees());
    }

    /** The prediction's largest 3σ semi-major axis over the frames on the path, arcseconds (0 without an ensemble). */
    public static double uncertaintyArcsec(SessionPath path) {
        return path.frames().stream().map(PathFrame::semiMajorArcmin).filter(java.util.Objects::nonNull)
                .mapToDouble(u -> u * 60).max().orElse(0);
    }

    /**
     * What a search would do, worked out before reading any pixels: the area, the motions and the number of places
     * tried, or why the session is not searched ({@code refusal}, a "not searched: …" verdict; the rest may then be
     * empty). {@code beyondLimit}: the prediction is uncertain by more than {@link PredictionReach#SEARCHABLE_ARCSEC}"
     * and the whole ellipse is searched on request, cut where the path's middle frame leaves the frames.
     */
    public record Plan(String refusal, int framesOnPath, PathFrame centre, double uncertaintyArcsec, Area area, double angleDegrees,
                       double scaleArcsec, double starWidthPixels, List<PathSearch.Motion> motions, List<double[][]> motionPaths,
                       double[] axis, long offsets, boolean beyondLimit) {
        Result notSearched() {
            return Result.notSearched(refusal, framesOnPath, uncertaintyArcsec, centre);
        }
    }

    /**
     * The plan of a search (see {@link #search}): the area, the motions and the places tried. {@code wholeEllipse}
     * searches a prediction uncertain by more than {@link PredictionReach#SEARCHABLE_ARCSEC}" anyway, over the whole
     * ellipse where it lies on the frames.
     */
    public static Plan plan(SessionPath onPath, OrbitDetermination.Solution solution, Double radiusArcsec, boolean wholeEllipse) {
        return plan(onPath, Fitted.of(solution), radiusArcsec, wholeEllipse);
    }

    /** As {@link #plan(SessionPath, OrbitDetermination.Solution, Double, boolean)}, from an orbit and its ensemble. */
    public static Plan plan(SessionPath onPath, Fitted solution, Double radiusArcsec, boolean wholeEllipse) {
        List<PathFrame> frames = onPath.frames();
        double uncertainty = uncertaintyArcsec(onPath);
        if (frames.size() < 3) {
            return new Plan("not searched: the path lies in " + frames.size()
                    + (frames.size() == 1 ? " frame" : " frames") + ", three are needed", frames.size(),
                    frames.isEmpty() ? null : frames.get(frames.size() / 2), uncertainty, null, 0, 0, 0, List.of(), List.of(), null, 0, false);
        }
        int mid = frames.size() / 2;
        PathFrame centre = frames.get(mid);
        if (radiusArcsec == null && solution.recoverySamples().isEmpty()) {
            return new Plan("not searched: sky uncertainty is unavailable for this fit (nominal positions only); "
                    + "refit with the built-in solver or run detection and link the object found",
                    frames.size(), centre, Double.NaN, null, 0, 0, 0, List.of(), List.of(), null, 0, false);
        }
        boolean beyond = radiusArcsec == null && uncertainty > PredictionReach.SEARCHABLE_ARCSEC;
        if (beyond && !wholeEllipse) {
            return new Plan(beyondLimit(uncertainty), frames.size(), centre, uncertainty, null, 0, 0, 0, List.of(), List.of(), null, 0, false);
        }
        FitsFileInformation[] files = onPath.files();
        var wcs = onPath.wcs();
        double scale = scaleArcsec(wcs, centre.x(), centre.y());
        double fwhm = DataQualityAreas.starWidth(files);

        // The area at the middle frame, in pixels, and the sky ellipse it comes from.
        Area area;
        double semiMajorPx, semiMinorPx, angle;
        double[] axis;   // unit vector of the major axis in pixels
        RecoveryEphemeris.Point middle = radiusArcsec != null ? null
                : RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), centre.time(), onPath.site());
        if (radiusArcsec != null || middle == null || middle.ellipse() == null) {
            double r = radiusArcsec != null ? radiusArcsec : MIN_AREA_ARCSEC;
            area = new Area(r, r, 0);
            semiMajorPx = semiMinorPx = r / scale;
            angle = 0;
            axis = new double[]{1, 0};
        } else {
            var e = middle.ellipse();
            double a = Math.max(MIN_AREA_ARCSEC, e.semiMajorArcmin() * 60 + MARGIN_ARCSEC);
            double b = Math.max(MIN_AREA_ARCSEC, e.semiMinorArcmin() * 60 + MARGIN_ARCSEC);
            area = new Area(a, b, e.paDegrees());
            double[] major = skyVector(wcs, middle.direction(), a, e.paDegrees());
            double[] minor = skyVector(wcs, middle.direction(), b, e.paDegrees() + 90);
            semiMajorPx = Math.hypot(major[0], major[1]);
            semiMinorPx = Math.hypot(minor[0], minor[1]);
            axis = new double[]{major[0] / semiMajorPx, major[1] / semiMajorPx};
            angle = Math.toDegrees(Math.atan2(axis[1], axis[0]));
        }

        List<PathSearch.Motion> motions;
        List<double[][]> motionPaths = new ArrayList<>();
        double[][] nominal = new double[frames.size()][];
        for (int i = 0; i < frames.size(); i++) nominal[i] = new double[]{frames.get(i).x(), frames.get(i).y()};
        List<double[][]> groups = radiusArcsec != null || middle == null || middle.ellipse() == null ? null
                : groups(onPath, solution, nominal, axis, fwhm, semiMajorPx);
        if (groups != null && groups.size() > MAX_MOTIONS) {
            return new Plan(String.format(java.util.Locale.ROOT,
                    "not searched: the possible orbits move apart too much over this session (%d motions, "
                            + "at most %d are followed); search a shorter part of it, or run detection and link the object found",
                    groups.size(), MAX_MOTIONS), frames.size(), centre, uncertainty, area, angle, scale, fwhm, List.of(), List.of(), axis, 0, beyond);
        }
        // Beyond the limit, the area is cut to the offsets that keep the middle frame's position on the frames.
        int width = files[0].getSizeWidth(), height = files[0].getSizeHeight();
        double pad = 3 * fwhm + 2;
        java.util.function.BiFunction<PathSearch.Area, double[], PathSearch.Area> cut = (shape, at) -> !beyond ? shape
                : shape.within((int) Math.ceil(pad - at[0]), (int) Math.ceil(pad - at[1]),
                (int) Math.floor(width - 1 - pad - at[0]), (int) Math.floor(height - 1 - pad - at[1]));
        if (groups == null || groups.size() <= 1) {
            motions = List.of(new PathSearch.Motion(positions(frames, nominal),
                    cut.apply(new PathSearch.Ellipse(0, 0, semiMajorPx, semiMinorPx, angle), nominal[mid])));
            motionPaths.add(nominal);
        } else {
            motions = new ArrayList<>();
            for (double[][] group : groups) {
                // group[0] = {from, to} along the major axis (pixels); group[1..] the motion's path in every frame.
                double lo = group[0][0], hi = group[0][1];
                double[][] path = java.util.Arrays.copyOfRange(group, 1, group.length);
                motions.add(new PathSearch.Motion(positions(frames, path),
                        cut.apply(new PathSearch.Band(lo * axis[0], lo * axis[1], hi * axis[0], hi * axis[1], semiMinorPx), path[mid])));
                motionPaths.add(path);
            }
        }
        long offsets = 0;
        for (PathSearch.Motion m : motions) offsets += count(m.area());
        if (offsets == 0) {
            return new Plan("not searched: the searched area does not lie on the frames", frames.size(), centre, uncertainty, area, angle,
                    scale, fwhm, motions, motionPaths, axis, 0, beyond);
        }
        return new Plan(null, frames.size(), centre, uncertainty, area, angle, scale, fwhm, motions, motionPaths, axis, offsets, beyond);
    }

    /** The words for a prediction beyond the targeted search, shared by the command line and the planner. */
    public static String beyondLimit(double uncertaintyArcsec) {
        return String.format(java.util.Locale.ROOT,
                "not searched: the prediction is uncertain by %s, more than the %s the targeted search covers; "
                        + "run detection on the session and link the object found", arc(uncertaintyArcsec), arc(PredictionReach.SEARCHABLE_ARCSEC));
    }

    /** The whole-pixel offsets in an area, counted on a coarser grid for a large one. */
    static long count(PathSearch.Area area) {
        int[] b = area.bounds();
        if (b[0] > b[2] || b[1] > b[3]) return 0;
        long cells = (long) (b[2] - b[0] + 1) * (b[3] - b[1] + 1);
        int step = (int) Math.max(1, Math.ceil(Math.sqrt(cells / 4_000_000.0)));
        long n = 0;
        for (int dy = b[1]; dy <= b[3]; dy += step) for (int dx = b[0]; dx <= b[2]; dx += step) if (area.contains(dx, dy)) n++;
        return n * step * step;
    }

    /**
     * Searches one session along the orbit's path (see the class description). {@code radiusArcsec}, when given,
     * replaces the ellipse with a circle of that radius around the nominal path, one motion, at any uncertainty.
     *
     * @param cloudSpread the frames' transparency spread above which clouds are allowed for
     *                    ({@link io.github.ppissias.jtransient.config.DetectionConfig#faintMoverCloudSpread})
     */
    public static Result search(SessionPath onPath, OrbitDetermination.Solution solution, Double radiusArcsec,
                                double cloudSpread) throws Exception {
        return search(onPath, solution, radiusArcsec, false, cloudSpread);
    }

    /**
     * As {@link #search(SessionPath, OrbitDetermination.Solution, Double, double)}; {@code wholeEllipse} searches a
     * prediction beyond {@link PredictionReach#SEARCHABLE_ARCSEC}" anyway (see {@link #plan}).
     */
    public static Result search(SessionPath onPath, OrbitDetermination.Solution solution, Double radiusArcsec, boolean wholeEllipse,
                                double cloudSpread) throws Exception {
        return search(onPath, plan(onPath, solution, radiusArcsec, wholeEllipse), cloudSpread);
    }

    /**
     * As {@link #search(SessionPath, OrbitDetermination.Solution, Double, boolean, double)}, saying in {@code log} what
     * is searched in the session named {@code session}.
     */
    public static Result search(String session, SessionPath onPath, OrbitDetermination.Solution solution, Double radiusArcsec,
                                boolean wholeEllipse, double cloudSpread, java.io.PrintStream log) throws Exception {
        if (onPath.frames().size() >= 3) {
            log.println(session + ": searching " + onPath.frames().size() + " frames"
                    + (radiusArcsec != null ? " within " + Math.round(radiusArcsec) + "\" of the prediction"
                    : " over the prediction's uncertainty (±" + arc(uncertaintyArcsec(onPath)) + ")"
                    + (wholeEllipse && uncertaintyArcsec(onPath) > PredictionReach.SEARCHABLE_ARCSEC
                    ? ", beyond the targeted search's " + arc(PredictionReach.SEARCHABLE_ARCSEC) + " as asked: less sensitive" : "")));
        }
        return search(onPath, solution, radiusArcsec, wholeEllipse, cloudSpread);
    }

    /** Runs a plan (see {@link #plan}). */
    public static Result search(SessionPath onPath, Plan plan, double cloudSpread) throws Exception {
        if (plan.refusal() != null) return plan.notSearched();
        List<PathFrame> frames = onPath.frames();
        int mid = frames.size() / 2;
        PathFrame centre = plan.centre();
        FitsFileInformation[] files = onPath.files();
        List<PathSearch.Motion> motions = plan.motions();
        List<double[][]> motionPaths = plan.motionPaths();
        double fwhm = plan.starWidthPixels(), scale = plan.scaleArcsec(), angle = plan.angleDegrees(), uncertainty = plan.uncertaintyArcsec();
        double[] axis = plan.axis();
        Area area = plan.area();

        // Control places beside the whole searched region, across the ellipse's long axis first (a long thin region
        // leaves room beside it on any sensor), then along it; kept where the moved region stays inside the frames.
        double[] perpendicular = {-axis[1], axis[0]};
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double minA = Double.MAX_VALUE, maxA = -Double.MAX_VALUE, minP = Double.MAX_VALUE, maxP = -Double.MAX_VALUE;
        for (int m = 0; m < motions.size(); m++) {
            int[] b = motions.get(m).area().bounds();
            if (b[0] > b[2] || b[1] > b[3]) continue;
            for (double[] q : motionPaths.get(m)) {
                minX = Math.min(minX, q[0] + b[0]); maxX = Math.max(maxX, q[0] + b[2]);
                minY = Math.min(minY, q[1] + b[1]); maxY = Math.max(maxY, q[1] + b[3]);
                for (double[] c : new double[][]{{b[0], b[1]}, {b[2], b[1]}, {b[0], b[3]}, {b[2], b[3]}}) {
                    double x = q[0] + c[0], y = q[1] + c[1];
                    double along = x * axis[0] + y * axis[1], across = x * perpendicular[0] + y * perpendicular[1];
                    minA = Math.min(minA, along); maxA = Math.max(maxA, along);
                    minP = Math.min(minP, across); maxP = Math.max(maxP, across);
                }
            }
        }
        int width = files[0].getSizeWidth(), height = files[0].getSizeHeight();
        double pad = 3 * fwhm + 2;
        double across = Math.max(CONTROL_DISTANCE, maxP - minP + CONTROL_GAP), along = Math.max(CONTROL_DISTANCE, maxA - minA + CONTROL_GAP);
        List<double[]> controls = new ArrayList<>();
        for (double[] step : new double[][]{{0, 1}, {0, -1}, {0, 2}, {0, -2}, {1, 0}, {-1, 0}}) {
            double sx = step[1] * across * perpendicular[0] + step[0] * along * axis[0];
            double sy = step[1] * across * perpendicular[1] + step[0] * along * axis[1];
            if (controls.size() < 4 && minX + sx > pad && maxX + sx < width - pad && minY + sy > pad && maxY + sy < height - pad) {
                controls.add(new double[]{sx, sy});
            }
        }
        var areas = ExcludedAreas.load(onPath.prepared());
        List<int[]> excluded = areas == null ? List.of() : ExcludedAreas.rectangles(areas.areas());
        var result = PathSearch.search(index -> readFrame(files[index]), motions, fwhm, controls, excluded, cloudSpread);
        var probe = result.path();
        if (probe == null) {
            return new Result("not searched: no usable pixels on the path", frames.size(), area, angle, uncertainty, fwhm, scale,
                    motions.size(), null, List.of(), 0, 0, 0, null, centre, result, plan.offsets(), plan.beyondLimit(), CONTROLS_NONE, List.of());
        }
        List<Double> controlSnr = result.controls().stream().map(PathSearch.Probe::snr).toList();
        String kind = CONTROLS_BESIDE;
        if (controlSnr.isEmpty()) {
            // No control place fits beside a region that fills the frames: the best other peak of the same search, away
            // from the place found, stands in for them when the region is large enough to give it about as many tries.
            double radius = Math.max(3 * fwhm, 6);
            double away = result.map() == null ? Double.NaN : result.map().peakAway(probe.dx(), probe.dy(), radius);
            if (!Double.isNaN(away) && plan.offsets() >= (1 + IN_REGION_SHARE) * Math.PI * radius * radius * motions.size()) {
                controlSnr = List.of(away);
                kind = CONTROLS_IN_REGION;
            } else {
                kind = CONTROLS_NONE;
            }
        }
        double controlMax = controlSnr.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
        double margin = Double.isNaN(controlMax) ? Double.POSITIVE_INFINITY : probe.snr() - controlMax;
        String verdict = probe.snr() >= 5 && margin >= 2 ? FOUND : probe.snr() >= 4 && margin >= 1 ? POSSIBLE : NOT_FOUND;
        // Without a control measured, nothing says what noise reaches with this many tries.
        if (FOUND.equals(verdict) && CONTROLS_NONE.equals(kind)) verdict = POSSIBLE;
        double[][] followed = motionPaths.get(probe.motion());
        List<double[]> found = new ArrayList<>();
        for (double[] q : followed) found.add(new double[]{Math.round(q[0]) + probe.dx(), Math.round(q[1]) + probe.dy()});
        double dx = found.get(mid)[0] - centre.x(), dy = found.get(mid)[1] - centre.y();
        List<List<double[]>> controlPaths = new ArrayList<>();
        if (CONTROLS_BESIDE.equals(kind)) {
            for (PathSearch.Probe c : result.controls()) {
                double[] shift = controls.get(c.control());
                List<double[]> path = new ArrayList<>();
                for (double[] q : motionPaths.get(c.motion())) {
                    path.add(new double[]{Math.round(q[0] + shift[0]) + c.dx(), Math.round(q[1] + shift[1]) + c.dy()});
                }
                controlPaths.add(path);
            }
        }
        return new Result(verdict, frames.size(), area, angle, uncertainty, fwhm, scale, motions.size(), probe.snr(),
                controlSnr, dx, dy, Math.hypot(dx, dy) * scale, found, centre, result, plan.offsets(), plan.beyondLimit(), kind,
                controlPaths);
    }

    /** JTransient's positions of a path, with the frames' indexes in the session. */
    private static List<PathSearch.Position> positions(List<PathFrame> frames, double[][] path) {
        List<PathSearch.Position> positions = new ArrayList<>();
        for (int i = 0; i < frames.size(); i++) positions.add(new PathSearch.Position(frames.get(i).number() - 1, path[i][0], path[i][1]));
        return positions;
    }

    /** The pixel vector, in the frames, of a step of {@code arcsec} at position angle {@code pa} from a direction. */
    private static double[] skyVector(WcsCoordinateTransformer wcs, RecoveryEphemeris.Direction from, double arcsec, double pa) {
        RecoveryEphemeris.Direction to = RecoveryEphemeris.offsetDirection(from, arcsec / 60, pa);
        double[] a = wcs.skyToPixel(from.ra(), from.dec()), b = wcs.skyToPixel(to.ra(), to.dec());
        return new double[]{b[0] - a[0], b[1] - a[1]};
    }

    /**
     * The ensemble split into groups that move alike. A sample's drift is its path relative to the nominal one, from
     * its place in the middle frame; when no drift passes half a star width, null (one motion). Otherwise the drifts are
     * covered greedily: the sample with the most samples not yet taken within half a star width of its drift (at every
     * frame) becomes a group's motion and takes them, until all are taken; a group's motion is then its members' mean
     * drift where that keeps them all within the limit. The groups cover the drifts in both directions, so samples
     * whose motions interleave along the ellipse (two visits hours apart) are not cut into many groups. Each group is given
     * as {from, to} along the major axis (pixels from the nominal place: its members' range, widened by half the largest
     * gap between neighbouring samples so that the groups together cover the ellipse, and to the area's end for the
     * outermost samples; {@code semiMajor}) followed by its motion's path in every frame.
     */
    static List<double[][]> groups(SessionPath onPath, Fitted solution, double[][] nominal, double[] axis,
                                   double fwhm, double semiMajor) {
        List<PathFrame> frames = onPath.frames();
        int n = frames.size(), mid = n / 2;
        int sampled = Math.min(SAMPLED_FRAMES, n);
        int[] at = new int[sampled];
        for (int j = 0; j < sampled; j++) at[j] = sampled == 1 ? mid : (int) Math.round(j * (n - 1.0) / (sampled - 1));
        if (java.util.Arrays.stream(at).noneMatch(i -> i == mid)) at[sampled / 2] = mid;
        java.util.Arrays.sort(at);
        record Member(double u, double[][] drift) { }
        List<Member> members = new ArrayList<>();
        for (FindOrb.Orbit sample : solution.recoverySamples()) {
            CancellationScope.check();
            double[][] pixel = new double[sampled][];
            boolean usable = true;
            for (int j = 0; j < sampled && usable; j++) {
                var d = RecoveryEphemeris.direction(sample, frames.get(at[j]).time(), onPath.site());
                pixel[j] = d == null ? null : onPath.wcs().skyToPixel(d.ra(), d.dec());
                usable = pixel[j] != null && Double.isFinite(pixel[j][0]) && Double.isFinite(pixel[j][1]);
            }
            if (!usable) continue;
            int midJ = java.util.Arrays.binarySearch(at, mid);
            double ox = pixel[midJ][0] - nominal[mid][0], oy = pixel[midJ][1] - nominal[mid][1];
            double[][] drift = new double[n][];
            for (int i = 0; i < n; i++) {
                // Interpolated in time between the worked-out frames.
                int j = 0;
                while (j < sampled - 2 && at[j + 1] < i) j++;
                long t0 = frames.get(at[j]).time().toEpochMilli(), t1 = frames.get(at[j + 1]).time().toEpochMilli();
                double f = t1 == t0 ? 0 : (frames.get(i).time().toEpochMilli() - t0) / (double) (t1 - t0);
                double[] p0 = pixel[j], p1 = pixel[j + 1];
                double sx = p0[0] + f * (p1[0] - p0[0]) - ox, sy = p0[1] + f * (p1[1] - p0[1]) - oy;
                double nx = nominal[at[j]][0] + f * (nominal[at[j + 1]][0] - nominal[at[j]][0]);
                double ny = nominal[at[j]][1] + f * (nominal[at[j + 1]][1] - nominal[at[j]][1]);
                drift[i] = new double[]{sx - nx, sy - ny};
            }
            members.add(new Member(ox * axis[0] + oy * axis[1], drift));
        }
        double limit = fwhm / 2;
        if (members.stream().noneMatch(m -> largest(m.drift(), null) > limit)) return null;
        // The largest gap between neighbouring samples along the axis, and the outermost samples.
        double[] us = members.stream().mapToDouble(Member::u).sorted().toArray();
        double gap = 0;
        for (int i = 1; i < us.length; i++) gap = Math.max(gap, us[i] - us[i - 1]);
        double lowest = us[0], highest = us[us.length - 1];
        // A greedy cover of the samples' drifts: the sample whose drift has the most uncovered samples within the limit
        // becomes a motion and takes them, until every sample is taken. The motions cover the drifts in both
        // directions, as a long session of two visits needs, with close to the fewest motions.
        members.sort(Comparator.comparingDouble(Member::u));
        int count = members.size();
        boolean[][] near = new boolean[count][count];
        for (int i = 0; i < count; i++) for (int j = i; j < count; j++) {
            near[i][j] = near[j][i] = largest(members.get(i).drift(), members.get(j).drift()) <= limit;
        }
        boolean[] taken = new boolean[count];
        int left = count;
        List<double[][]> centres = new ArrayList<>();
        List<List<Member>> clusters = new ArrayList<>();
        while (left > 0) {
            int best = -1, most = -1;
            for (int i = 0; i < count; i++) {
                int covers = 0;
                for (int j = 0; j < count; j++) if (!taken[j] && near[i][j]) covers++;
                if (covers > most) { most = covers; best = i; }
            }
            List<Member> cluster = new ArrayList<>();
            for (int j = 0; j < count; j++) {
                if (!taken[j] && near[best][j]) { taken[j] = true; cluster.add(members.get(j)); left--; }
            }
            centres.add(members.get(best).drift());
            clusters.add(cluster);
        }
        List<double[][]> groups = new ArrayList<>();
        for (int g = 0; g < clusters.size(); g++) {
            List<Member> group = clusters.get(g);
            // The members' mean drift is the motion when it keeps them all within the limit; else the first member's.
            double[][] mean = new double[n][];
            for (int i = 0; i < n; i++) {
                final int k = i;
                mean[i] = new double[]{group.stream().mapToDouble(m -> m.drift()[k][0]).average().orElseThrow(),
                        group.stream().mapToDouble(m -> m.drift()[k][1]).average().orElseThrow()};
            }
            double[][] motion = group.stream().allMatch(m -> largest(m.drift(), mean) <= limit) ? mean : centres.get(g);
            double lo = group.stream().mapToDouble(Member::u).min().orElseThrow() - gap / 2;
            double hi = group.stream().mapToDouble(Member::u).max().orElseThrow() + gap / 2;
            if (lo <= lowest) lo = Math.min(lo, -semiMajor);
            if (hi >= highest) hi = Math.max(hi, semiMajor);
            double[][] entry = new double[n + 1][];
            entry[0] = new double[]{lo, hi};
            for (int i = 0; i < n; i++) entry[i + 1] = new double[]{nominal[i][0] + motion[i][0], nominal[i][1] + motion[i][1]};
            groups.add(entry);
        }
        return groups;
    }

    /** The largest distance between two drifts over the frames (from none: the drift's own size). */
    private static double largest(double[][] drift, double[][] from) {
        double most = 0;
        for (int i = 0; i < drift.length; i++) {
            double x = drift[i][0] - (from == null ? 0 : from[i][0]), y = drift[i][1] - (from == null ? 0 : from[i][1]);
            most = Math.max(most, Math.hypot(x, y));
        }
        return most;
    }

    /** Arcseconds as words: 41", 2.8′. */
    public static String arc(double arcsec) {
        return arcsec < 60 ? String.format(java.util.Locale.ROOT, "%.0f\"", arcsec)
                : String.format(java.util.Locale.ROOT, "%.1f′", arcsec / 60);
    }

    /** A prepared frame's 16-bit pixels, as JTransient stores them. */
    static short[][] readFrame(FitsFileInformation file) throws IOException {
        try (nom.tam.fits.Fits fits = new nom.tam.fits.Fits(new File(file.getFilePath()))) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            if (!(kernel instanceof short[][] pixels)) throw new IOException(file.getFileName() + " is not a 16-bit monochrome frame");
            return pixels;
        } catch (IOException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
        }
    }
}
