/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.skycatalog;
import eu.startales.spacepixels.util.Statistics;
import io.github.ppissias.jtransient.model.DetectedObject;
import eu.startales.spacepixels.util.DebugOutput;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.fits.FitsInput;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.DataArea;
import io.github.ppissias.jtransient.core.PixelEncoding;
import io.github.ppissias.jtransient.core.SourceExtractor;
import io.github.ppissias.jtransient.photometry.MovingObjectPhotometry;
import nom.tam.fits.Fits;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Fits a {@link PlateSolutionCorrection} for a session: in every frame, the Gaia stars (moved to the frame's date) are
 * matched to the detected unsaturated, stellar sources, a polynomial correction of order 1 to 3 is fitted to all frames
 * together (the order is the lowest that does as well as the best on stars held out across all frames), and then a
 * shift (or, with many stars, a linear correction) per frame on top. No correction is made when the header solution is
 * already good (90 % of the stars within {@value #GOOD_ENOUGH_P90_PX} px) or does as well as the best correction on
 * the held-out stars: the result then has no {@link PlateSolutionCorrection#global}.
 * The frames are read one at a time.
 */
public final class PlateCorrectionFitter {

    /** Receives what the fit is doing, for example "frame 3 of 33". */
    public interface Progress {
        void update(String text);
    }

    /** With fewer stars on the frame than this, deeper stars are fetched for the fit. */
    static final int ENOUGH_STARS = 300;
    /** A frame with fewer matched stars gets no correction of its own. */
    static final int MIN_FRAME_PAIRS = 20;
    /** Above this many matched stars, a frame gets a linear correction instead of a shift. */
    static final int LINEAR_FRAME_PAIRS = 300;
    static final int MAX_FRAMES = 300;
    /**
     * A lower order, or the header solution without a correction, counts as doing as well as the best order when its
     * median distance on the stars held out of the fit is at most this much larger (3 %). Relative, because a header
     * solution can already be good to 0.1 px.
     */
    static final double ORDER_TOLERANCE = 0.03;
    /** Number of spatial folds over distinct stars used to choose the polynomial order. */
    static final int CV_FOLDS = 5;
    /** Minimum distinct stars per polynomial coefficient required to fit or cross-validate an order. */
    static final int MIN_STARS_PER_TERM = 3;
    /**
     * A higher order is rejected when its out-of-sample 90th-percentile distance degrades past the best lower order's
     * by more than this fraction (25 %): guards against corner extrapolation on sparse fields.
     */
    static final double P90_REGRESSION_TOLERANCE = 0.25;
    /**
     * When 90 % of the stars are already this close to their Gaia positions with the header solution, no correction is
     * made: what it could gain is smaller than typical centroid scatter and astrometric noise.
     */
    static final double GOOD_ENOUGH_P90_PX = 0.25;
    /** Detections wider than this multiple of the frame's median stellar FWHM are excluded as extended or blended. */
    static final double MAX_STAR_FWHM_FACTOR = 1.7;
    private static final double SEARCH_RANGE = 80;
    private static final double MATCH_RADIUS = 4;
    private static final double[] DEEPER_STARS = {17, 18.5, 20.0};
    /** The frame stars are grown down to 3 sigma, kept fixed so that a change of the detection defaults does not move them. */
    private static final double STAR_GROW_SIGMA = 3.0;

    private PlateCorrectionFitter() {
    }

    /** The settings that find the frame stars: the detection defaults with the fixed grow threshold. */
    private static DetectionConfig starExtractionConfig() {
        DetectionConfig config = new DetectionConfig();
        config.growSigmaMultiplier = STAR_GROW_SIGMA;
        return config;
    }

    /**
     * Fits the correction of the session's header solution.
     *
     * @throws IOException          when there is no solution, too few stars match, or deeper stars cannot be fetched
     * @throws InterruptedException when the thread is interrupted, which cancels the fit
     */
    public static PlateSolutionCorrection fit(FitsFileInformation[] files, SkyCatalogue catalogue, SkyCatalogueClient client,
                                              Progress progress) throws IOException, InterruptedException {
        WcsSolutionResolver.ResolvedWcsSolution solution = WcsSolutionResolver.resolveUncorrected(null, files);
        if (solution == null) {
            throw new IOException("no frame has a plate solution in its FITS header.");
        }
        WcsCoordinateTransformer header = solution.getTransformer();
        int width = files[0].getSizeWidth();
        int height = files[0].getSizeHeight();

        GaiaRelease release = catalogue.gaiaRelease();
        long epochMillis = catalogue.gaiaEpochMillis();
        List<SkyCatalogue.Star> stars = catalogue.stars;
        List<String> notes = new ArrayList<>();
        int onFrame = countOnFrame(stars, header, width, height);
        if (onFrame < ENOUGH_STARS) {
            double currentDepth = catalogue.starMagnitudeLimit;
            double fetchedDepth = Double.NaN;
            for (int d = 0; d < DEEPER_STARS.length; d++) {
                double depth = DEEPER_STARS[d];
                if (depth <= currentDepth) {
                    continue;
                }
                boolean hasDeeper = d + 1 < DEEPER_STARS.length;
                if (hasDeeper && depth - currentDepth < 1.0 && onFrame * 2 < ENOUGH_STARS) {
                    continue; // A half-magnitude step cannot bridge a very sparse field; go to the next depth directly.
                }
                progress.update(String.format(Locale.US, "fetching %s stars to magnitude %.1f for the fit",
                        release.displayName(), depth));
                stars = client.fetchStars(catalogue.field, depth, release);
                currentDepth = depth;
                fetchedDepth = depth;
                onFrame = countOnFrame(stars, header, width, height);
                if (onFrame >= ENOUGH_STARS) {
                    break;
                }
            }
            if (Double.isFinite(fetchedDepth)) {
                notes.add(String.format(Locale.US, "Fitted to %s stars down to magnitude %.1f (the field has few brighter ones).",
                        release.displayName(), fetchedDepth));
            }
        }

        List<FitsFileInformation> chosen = new ArrayList<>();
        double step = Math.max(1.0, files.length / (double) MAX_FRAMES);
        for (double i = 0; i < files.length; i += step) {
            chosen.add(files[(int) i]);
        }
        List<FramePairs> frames = new ArrayList<>();
        DetectionConfig starConfig = starExtractionConfig();
        for (int i = 0; i < chosen.size(); i++) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            FitsFileInformation file = chosen.get(i);
            progress.update("frame " + (i + 1) + " of " + chosen.size());
            short[][] data = readMono(new File(file.getFilePath()));
            if (data == null) {
                notes.add(file.getFileName() + ": not 16-bit data, left out.");
                continue;
            }
            DataArea frameArea = DataArea.ofFrame(data);
            List<DetectedObject> objects = DebugOutput.withEngineDiagnostics(() -> SourceExtractor.extractSources(data, 5.0, 5, starConfig,
                    frameArea, frameArea)).objects;
            List<DetectedObject> stellar = filterStarDetections(objects, data);
            FramePairs pairs = FramePairs.match(file.getFileName(), stars, header, stellar, width, height,
                    file.getObservationTimestamp(), epochMillis);
            if (pairs.size() >= MIN_FRAME_PAIRS) {
                frames.add(pairs);
            } else {
                notes.add(file.getFileName() + ": only " + pairs.size() + " stars matched; it uses the session correction.");
            }
        }
        if (frames.isEmpty()) {
            throw new IOException("too few catalogue stars could be matched to the stars in the frames.");
        }
        progress.update("fitting");
        PlateSolutionCorrection correction = fitPairs(frames, header.solutionKey(), width, height, notes);
        correction.setGaiaRelease(release);
        return correction;
    }

    /** The fit itself, from the matched stars of each frame. */
    static PlateSolutionCorrection fitPairs(List<FramePairs> frames, String solutionKey, int width, int height, List<String> notes)
            throws IOException {
        double cx = width / 2.0;
        double cy = height / 2.0;
        double scale = Math.max(width, height) / 2.0;

        PlateSolutionCorrection correction = new PlateSolutionCorrection();
        correction.fittedAtUtc = Instant.now().toString();
        correction.solutionKey = solutionKey;
        correction.width = width;
        correction.height = height;
        correction.notes = notes;
        measureHeader(correction, frames);
        if (correction.beforeP90Px <= GOOD_ENOUGH_P90_PX) {
            notes.add(0, String.format(Locale.US, "The plate solution in the FITS header is already good: 90 %% of the stars "
                    + "are within %.2f px of their Gaia positions.", correction.beforeP90Px));
            return correction;
        }

        // The order: cross-validated by holding out distinct stars across all frames, so aligned multi-frame sessions
        // test spatial generalization rather than re-evaluating the same star coordinates in even and odd frames.
        List<StarGroup> starGroups = groupByStar(frames);
        int distinctStars = starGroups.size();
        int folds = Math.min(CV_FOLDS, distinctStars);
        if (folds < 2) {
            throw new IOException("too few stars matched for a fit.");
        }
        double[] testMedian = new double[4];
        double[] testP90 = new double[4];
        for (int ord = 1; ord <= 3; ord++) {
            testMedian[ord] = Double.MAX_VALUE;
            testP90[ord] = Double.MAX_VALUE;
            int requiredStars = PlateSolutionCorrection.Polynomial.terms(ord) * MIN_STARS_PER_TERM;
            if (distinctStars < requiredStars) {
                continue;
            }
            List<Double> cvResiduals = new ArrayList<>();
            boolean valid = true;
            for (int fold = 0; fold < folds; fold++) {
                List<double[]> trainFrom = new ArrayList<>(), trainBy = new ArrayList<>();
                List<double[]> testFrom = new ArrayList<>(), testBy = new ArrayList<>();
                int trainDistinct = 0;
                for (int s = 0; s < distinctStars; s++) {
                    StarGroup group = starGroups.get(s);
                    boolean test = s % folds == fold;
                    if (!test) {
                        trainDistinct++;
                    }
                    List<double[]> dstFrom = test ? testFrom : trainFrom;
                    List<double[]> dstBy = test ? testBy : trainBy;
                    for (int m = 0; m < group.from.size(); m++) {
                        dstFrom.add(group.from.get(m));
                        dstBy.add(group.by.get(m));
                    }
                }
                if (trainDistinct < requiredStars) {
                    valid = false;
                    break;
                }
                PlateSolutionCorrection.Polynomial trial = PolynomialFit.fit(trainFrom, trainBy, ord, cx, cy, scale);
                if (trial == null) {
                    valid = false;
                    break;
                }
                cvResiduals.addAll(residuals(testFrom, testBy, trial));
            }
            if (valid && !cvResiduals.isEmpty()) {
                Collections.sort(cvResiduals);
                testMedian[ord] = cvResiduals.get(cvResiduals.size() / 2);
                testP90[ord] = cvResiduals.get((int) (cvResiduals.size() * 0.9));
            }
        }
        double bestLowerP90 = Double.MAX_VALUE;
        for (int ord = 1; ord <= 3; ord++) {
            if (testMedian[ord] == Double.MAX_VALUE) {
                continue;
            }
            if (ord > 1 && bestLowerP90 < Double.MAX_VALUE && testP90[ord] > bestLowerP90 * (1 + P90_REGRESSION_TOLERANCE)) {
                testMedian[ord] = Double.MAX_VALUE;
                continue;
            }
            bestLowerP90 = Math.min(bestLowerP90, testP90[ord]);
        }
        double best = Math.min(testMedian[1], Math.min(testMedian[2], testMedian[3]));
        if (best == Double.MAX_VALUE) {
            throw new IOException("too few stars matched for a fit.");
        }
        int order = 1;
        while (order < 3 && testMedian[order] > best * (1 + ORDER_TOLERANCE)) {
            order++;
        }
        List<double[]> allFrom = new ArrayList<>(), allBy = new ArrayList<>();
        for (StarGroup group : starGroups) {
            allFrom.addAll(group.from);
            allBy.addAll(group.by);
        }
        double headerTestMedian = residualMedian(allFrom, allBy, null);
        if (headerTestMedian <= best * (1 + ORDER_TOLERANCE)) {
            // On the stars left out of the fit, the header solution does as well as the best correction: none is made.
            notes.add(0, String.format(Locale.US, "The plate solution in the FITS header already matches the Gaia stars: "
                    + "%.3f px on the stars left out of the fit, %.3f px with the best correction.",
                    headerTestMedian, best));
            return correction;
        }

        PlateSolutionCorrection.Polynomial global = PolynomialFit.fit(allFrom, allBy, order, cx, cy, scale);
        if (global == null) {
            throw new IOException("the fit failed.");
        }
        correction.global = global;
        List<Double> before = new ArrayList<>();
        List<Double> after = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (FramePairs frame : frames) {
            counts.add(frame.size());
            List<double[]> from = new ArrayList<>();
            List<double[]> by = new ArrayList<>();
            for (int k = 0; k < frame.size(); k++) {
                double[] h = frame.header.get(k);
                double[] g = global.delta(h[0], h[1]);
                from.add(new double[]{h[0] + g[0], h[1] + g[1]});
                double[] d = frame.displacement(k);
                by.add(new double[]{d[0] - g[0], d[1] - g[1]});
                before.add(Math.hypot(d[0], d[1]));
            }
            PlateSolutionCorrection.Polynomial own = PolynomialFit.fit(from, by,
                    frame.size() >= LINEAR_FRAME_PAIRS ? 1 : 0, cx, cy, scale);
            if (own != null) {
                correction.frames.put(frame.name, own);
            }
            after.addAll(residuals(from, by, own));
        }
        Collections.sort(before);
        Collections.sort(after);
        Collections.sort(counts);
        correction.beforeMedianPx = before.get(before.size() / 2);
        correction.beforeP90Px = before.get((int) (before.size() * 0.9));
        correction.afterMedianPx = after.get(after.size() / 2);
        correction.afterP90Px = after.get((int) (after.size() * 0.9));
        correction.starsPerFrame = counts.get(counts.size() / 2);
        correction.framesFitted = frames.size();
        notes.add(0, String.format(Locale.US, "Correction of order %d for the session%s.", order,
                correction.frames.isEmpty() ? "" : ", plus a small one per frame"));
        return correction;
    }

    /**
     * The header solution's distances to the stars, as both the before and the after figures: those of a check that
     * makes no correction. A correction replaces the after figures.
     */
    private static void measureHeader(PlateSolutionCorrection correction, List<FramePairs> frames) {
        List<Double> distances = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (FramePairs frame : frames) {
            counts.add(frame.size());
            for (int k = 0; k < frame.size(); k++) {
                double[] d = frame.displacement(k);
                distances.add(Math.hypot(d[0], d[1]));
            }
        }
        Collections.sort(distances);
        Collections.sort(counts);
        correction.beforeMedianPx = distances.get(distances.size() / 2);
        correction.beforeP90Px = distances.get((int) (distances.size() * 0.9));
        correction.afterMedianPx = correction.beforeMedianPx;
        correction.afterP90Px = correction.beforeP90Px;
        correction.starsPerFrame = counts.get(counts.size() / 2);
        correction.framesFitted = frames.size();
    }

    private static double residualMedian(List<double[]> from, List<double[]> by, PlateSolutionCorrection.Polynomial fit) {
        double median = Statistics.upperMedian(residuals(from, by, fit));
        return Double.isNaN(median) ? Double.MAX_VALUE : median;
    }

    private static List<Double> residuals(List<double[]> from, List<double[]> by, PlateSolutionCorrection.Polynomial fit) {
        List<Double> residuals = new ArrayList<>(from.size());
        for (int k = 0; k < from.size(); k++) {
            double[] d = fit == null ? new double[2] : fit.delta(from.get(k)[0], from.get(k)[1]);
            residuals.add(Math.hypot(by.get(k)[0] - d[0], by.get(k)[1] - d[1]));
        }
        return residuals;
    }

    private static int countOnFrame(List<SkyCatalogue.Star> stars, WcsCoordinateTransformer header, int width, int height) {
        int count = 0;
        for (SkyCatalogue.Star star : stars) {
            double[] p = header.skyToPixel(star.ra, star.dec);
            if (p != null && p[0] >= 0 && p[1] >= 0 && p[0] < width && p[1] < height) {
                count++;
            }
        }
        return count;
    }

    /** One distinct catalogue star's matched observations across all frames of the session. */
    private static final class StarGroup {
        final List<double[]> from = new ArrayList<>();
        final List<double[]> by = new ArrayList<>();
        double sumX;
        double sumY;

        void add(double[] h, double[] d) {
            from.add(h);
            by.add(d);
            sumX += h[0];
            sumY += h[1];
        }

        double meanX() {
            return sumX / from.size();
        }

        double meanY() {
            return sumY / from.size();
        }
    }

    /** Groups matched pairs by distinct star and orders them across the frame for spatially balanced folds. */
    private static List<StarGroup> groupByStar(List<FramePairs> frames) {
        Map<Long, StarGroup> byStar = new LinkedHashMap<>();
        for (FramePairs frame : frames) {
            for (int k = 0; k < frame.size(); k++) {
                byStar.computeIfAbsent(frame.starKey(k), key -> new StarGroup())
                        .add(frame.header.get(k), frame.displacement(k));
            }
        }
        List<StarGroup> groups = new ArrayList<>(byStar.values());
        groups.sort(Comparator.comparingDouble(StarGroup::meanY).thenComparingDouble(StarGroup::meanX));
        return groups;
    }

    /**
     * Filters extracted frame sources to unsaturated, stellar objects: flat-topped saturated stars and extended or
     * blended sources bias astrometric centroids. Falls back to unfiltered sources when too few would survive.
     */
    static List<DetectedObject> filterStarDetections(List<DetectedObject> objects, short[][] data) {
        List<DetectedObject> candidates = new ArrayList<>(objects.size());
        for (DetectedObject o : objects) {
            if (!o.isNoise && !o.isStreak) {
                candidates.add(o);
            }
        }
        if (data == null || data.length == 0 || data[0].length == 0 || candidates.size() < MIN_FRAME_PAIRS) {
            return candidates;
        }
        double saturation = MovingObjectPhotometry.saturationThreshold(data);
        List<DetectedObject> unsaturated = new ArrayList<>(candidates.size());
        for (DetectedObject o : candidates) {
            if (peakShifted(o, data) < saturation) {
                unsaturated.add(o);
            }
        }
        List<DetectedObject> base = unsaturated.size() >= MIN_FRAME_PAIRS ? unsaturated : candidates;

        List<Double> brightFwhms = new ArrayList<>();
        List<Double> allFwhms = new ArrayList<>();
        for (DetectedObject o : base) {
            if (o.fwhm > 0 && Double.isFinite(o.fwhm)) {
                allFwhms.add(o.fwhm);
                if (o.peakSigma <= 0 || o.peakSigma >= 15.0) {
                    brightFwhms.add(o.fwhm);
                }
            }
        }
        List<Double> fwhmSample = brightFwhms.size() >= 10 ? brightFwhms : allFwhms;
        if (fwhmSample.size() < 10) {
            return base;
        }
        double medianFwhm = Statistics.upperMedian(fwhmSample);
        if (!(medianFwhm > 0) || !Double.isFinite(medianFwhm)) {
            return base;
        }
        double maxFwhm = medianFwhm * MAX_STAR_FWHM_FACTOR;
        List<DetectedObject> stellar = new ArrayList<>(base.size());
        for (DetectedObject o : base) {
            if (!(o.fwhm > maxFwhm)) {
                stellar.add(o);
            }
        }
        return stellar.size() >= MIN_FRAME_PAIRS ? stellar : base;
    }

    /** Peak pixel value of a detection in JTransient's shifted positive domain. */
    private static int peakShifted(DetectedObject object, short[][] data) {
        int height = data.length;
        int width = data[0].length;
        int max = 0;
        if (object.rawPixels != null && !object.rawPixels.isEmpty()) {
            for (var p : object.rawPixels) {
                if (p.y >= 0 && p.y < height && p.x >= 0 && p.x < width) {
                    max = Math.max(max, PixelEncoding.toShiftedPositiveInt(data[p.y][p.x]));
                }
            }
            return max;
        }
        int cx = (int) Math.round(object.x);
        int cy = (int) Math.round(object.y);
        for (int dy = -2; dy <= 2; dy++) {
            int y = cy + dy;
            if (y < 0 || y >= height) continue;
            for (int dx = -2; dx <= 2; dx++) {
                int x = cx + dx;
                if (x >= 0 && x < width) {
                    max = Math.max(max, PixelEncoding.toShiftedPositiveInt(data[y][x]));
                }
            }
        }
        return max;
    }

    /** The frame's 16-bit data; for a colour frame its middle plane. Null for other data. */
    static short[][] readMono(File file) throws IOException {
        try (Fits fits = new Fits(file)) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            if (kernel instanceof short[][]) {
                return (short[][]) kernel;
            }
            if (kernel instanceof short[][][] && ((short[][][]) kernel).length > 0) {
                short[][][] planes = (short[][][]) kernel;
                return planes[planes.length / 2];
            }
            return null;
        } catch (Exception e) {
            throw new IOException("cannot read " + file.getName() + ": " + e.getMessage(), e);
        }
    }

    // ==========================================
    // MATCHING
    // ==========================================

    /** The catalogue stars of one frame matched to its detected stars. */
    static final class FramePairs {
        final String name;
        /** Where the header solution puts each star, and where it was detected. */
        final List<double[]> header = new ArrayList<>();
        final List<double[]> detected = new ArrayList<>();
        /** Index of the matched catalogue star when known, used to hold out the same star across all frames. */
        final List<Integer> starIndex = new ArrayList<>();

        FramePairs(String name) {
            this.name = name;
        }

        int size() {
            return header.size();
        }

        double[] displacement(int k) {
            return new double[]{detected.get(k)[0] - header.get(k)[0], detected.get(k)[1] - header.get(k)[1]};
        }

        /** Stable key identifying the same star across aligned frames. */
        long starKey(int k) {
            if (k < starIndex.size() && starIndex.get(k) >= 0) {
                return starIndex.get(k);
            }
            double[] h = header.get(k);
            long bx = Math.round(h[0] / 4.0);
            long by = Math.round(h[1] / 4.0);
            return (1L << 62) | ((bx & 0x3fffffffL) << 31) | (by & 0x7fffffffL);
        }

        /**
         * Matches the stars from epoch J2016.0: a first offset from voting over pairs of the brightest stars, then
         * nearest neighbours within a shrinking radius around positions predicted by a fit that is refined each time.
         * Only stars without a similarly bright neighbour are used, and each detection is used once.
         */
        static FramePairs match(String name, List<SkyCatalogue.Star> catalogue, WcsCoordinateTransformer solution,
                                List<DetectedObject> objects, int width, int height, long timestamp) {
            return match(name, catalogue, solution, objects, width, height, timestamp, SkyCatalogue.GAIA_EPOCH_MILLIS);
        }

        /**
         * Matches the stars propagated from {@code epochMillis} to {@code timestamp}: a first offset from voting over
         * pairs of the brightest stars, then nearest neighbours within a shrinking radius around positions predicted
         * by a fit that is refined each time.
         */
        static FramePairs match(String name, List<SkyCatalogue.Star> catalogue, WcsCoordinateTransformer solution,
                                List<DetectedObject> objects, int width, int height, long timestamp, long epochMillis) {
            FramePairs result = new FramePairs(name);
            List<double[]> stars = new ArrayList<>(); // x, y, G, catalogueIndex
            for (int index = 0; index < catalogue.size(); index++) {
                SkyCatalogue.Star star = catalogue.get(index);
                double[] p = SkyProjection.starPixel(solution, star, timestamp, epochMillis);
                if (p != null && p[0] >= 10 && p[1] >= 10 && p[0] <= width - 11 && p[1] <= height - 11) {
                    stars.add(new double[]{p[0], p[1], star.g, index});
                }
            }
            List<double[]> detections = new ArrayList<>(); // x, y, flux
            for (DetectedObject object : objects) {
                if (!object.isNoise && !object.isStreak) {
                    detections.add(new double[]{object.x, object.y, object.totalFlux});
                }
            }
            if (stars.size() < MIN_FRAME_PAIRS || detections.size() < MIN_FRAME_PAIRS) {
                return result;
            }

            // First offset: the most common displacement between the brightest stars and the brightest detections.
            stars.sort(Comparator.comparingDouble(s -> s[2]));
            List<double[]> bright = new ArrayList<>(detections);
            bright.sort((p, q) -> Double.compare(q[2], p[2]));
            Grid brightGrid = new Grid(bright.subList(0, Math.min(1500, bright.size())), 16);
            int range = (int) SEARCH_RANGE;
            int[][] votes = new int[2 * range + 1][2 * range + 1];
            for (double[] s : stars.subList(0, Math.min(300, stars.size()))) {
                for (double[] d : brightGrid.near(s[0], s[1], SEARCH_RANGE)) {
                    int dx = (int) Math.round(d[0] - s[0]) + range;
                    int dy = (int) Math.round(d[1] - s[1]) + range;
                    if (dx >= 0 && dy >= 0 && dx <= 2 * range && dy <= 2 * range) {
                        votes[dx][dy]++;
                    }
                }
            }
            int bestX = range;
            int bestY = range;
            int bestVotes = -1;
            for (int x = 1; x < 2 * range; x++) {
                for (int y = 1; y < 2 * range; y++) {
                    int sum = 0;
                    for (int i = -1; i <= 1; i++) {
                        for (int j = -1; j <= 1; j++) {
                            sum += votes[x + i][y + j];
                        }
                    }
                    if (sum > bestVotes) {
                        bestVotes = sum;
                        bestX = x;
                        bestY = y;
                    }
                }
            }
            double offsetX = bestX - range;
            double offsetY = bestY - range;

            Grid starGrid = new Grid(stars, 16);
            List<double[]> usable = new ArrayList<>();
            for (double[] s : stars) {
                if (s[2] < 8.5) {
                    continue; // likely saturated
                }
                boolean isolated = true;
                for (double[] o : starGrid.near(s[0], s[1], 8)) {
                    if (o != s && o[2] < s[2] + 2.5 && Math.hypot(o[0] - s[0], o[1] - s[1]) < 8) {
                        isolated = false;
                        break;
                    }
                }
                if (isolated) {
                    usable.add(s);
                }
            }

            Grid grid = new Grid(detections, 16);
            double cx = width / 2.0;
            double cy = height / 2.0;
            double scale = Math.max(width, height) / 2.0;
            PlateSolutionCorrection.Polynomial fit = null;
            double radius = 8;
            List<double[][]> pairs;
            for (int iteration = 0; iteration < 4; iteration++) {
                pairs = pairs(usable, grid, fit, offsetX, offsetY, radius);
                List<double[]> from = new ArrayList<>();
                List<double[]> by = new ArrayList<>();
                for (double[][] p : pairs) {
                    from.add(new double[]{p[0][0], p[0][1]});
                    by.add(new double[]{p[1][0] - p[0][0], p[1][1] - p[0][1]});
                }
                PlateSolutionCorrection.Polynomial next = PolynomialFit.fit(from, by, pairs.size() > 200 ? 2 : 1, cx, cy, scale);
                if (next == null) {
                    break;
                }
                fit = next;
                radius = iteration == 0 ? 5 : MATCH_RADIUS;
            }
            for (double[][] p : pairs(usable, grid, fit, offsetX, offsetY, MATCH_RADIUS)) {
                result.header.add(new double[]{p[0][0], p[0][1]});
                result.detected.add(new double[]{p[1][0], p[1][1]});
                result.starIndex.add((int) Math.round(p[0][3]));
            }
            return result;
        }

        /** Each detection paired with the nearest predicted star position within the radius (the closest wins). */
        private static List<double[][]> pairs(List<double[]> stars, Grid grid, PlateSolutionCorrection.Polynomial fit,
                                              double offsetX, double offsetY, double radius) {
            Map<double[], double[][]> byDetection = new IdentityHashMap<>();
            Map<double[], Double> distances = new IdentityHashMap<>();
            for (double[] s : stars) {
                double px;
                double py;
                if (fit != null) {
                    double[] d = fit.delta(s[0], s[1]);
                    px = s[0] + d[0];
                    py = s[1] + d[1];
                } else {
                    px = s[0] + offsetX;
                    py = s[1] + offsetY;
                }
                double[] nearest = null;
                double nearestDistance = radius;
                for (double[] d : grid.near(px, py, radius)) {
                    double distance = Math.hypot(d[0] - px, d[1] - py);
                    if (distance <= nearestDistance) {
                        nearest = d;
                        nearestDistance = distance;
                    }
                }
                if (nearest != null && (!distances.containsKey(nearest) || nearestDistance < distances.get(nearest))) {
                    byDetection.put(nearest, new double[][]{s, nearest});
                    distances.put(nearest, nearestDistance);
                }
            }
            return new ArrayList<>(byDetection.values());
        }
    }

    /** Points in square cells, for neighbour lookups. */
    static final class Grid {
        private final Map<Long, List<double[]>> cells = new HashMap<>();
        private final double cell;

        Grid(List<double[]> points, double cell) {
            this.cell = cell;
            for (double[] p : points) {
                cells.computeIfAbsent(key((int) Math.floor(p[0] / cell), (int) Math.floor(p[1] / cell)), k -> new ArrayList<>()).add(p);
            }
        }

        private static long key(int x, int y) {
            return ((long) x << 32) ^ (y & 0xffffffffL);
        }

        List<double[]> near(double x, double y, double radius) {
            List<double[]> found = new ArrayList<>();
            int x0 = (int) Math.floor((x - radius) / cell);
            int x1 = (int) Math.floor((x + radius) / cell);
            int y0 = (int) Math.floor((y - radius) / cell);
            int y1 = (int) Math.floor((y + radius) / cell);
            for (int i = x0; i <= x1; i++) {
                for (int j = y0; j <= y1; j++) {
                    List<double[]> list = cells.get(key(i, j));
                    if (list != null) {
                        found.addAll(list);
                    }
                }
            }
            return found;
        }
    }
}
