package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import io.github.ppissias.jtransient.core.SubStackAstrometry;
import io.github.ppissias.jtransient.photometry.MovingObjectPhotometry;
import io.github.ppissias.jtransient.photometry.PhotometryFlags;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * A moving object's light curve from JTransient's aperture photometry (MP-1): one point per frame, its flux per second
 * and error, and the frame's offset from comparison stars when there are enough of them. Magnitudes are relative:
 * instrumental, corrected for changes common to the field or not, never calibrated. {@link #measure} runs the
 * measurement for the Asteroids &amp; Comets window and the report alike; the photometry itself is the engine's.
 */
public final class LightCurve {
    /** Bin sizes offered, in frames: single frames, pairs and fours. */
    public static final int[] BIN_SIZES = {1, 2, 4};
    /**
     * A value further than this many deviations from the median of its group is an outlier: a cosmic ray, or a star the
     * median subtraction left behind. The deviation is the value's own error, or the group's scatter when larger.
     */
    public static final double CLIP_SIGMA = 4.0;

    /**
     * One frame's point. {@code offset} is the frame's comparison-star offset in magnitudes, NaN when there were too few;
     * {@code flags} are JTransient's photometry flags.
     */
    public record Point(int frameNumber, long midpointMillis, double x, double y, double flux, double fluxError,
                        double offset, int flags) {
        /** The relative magnitude, corrected by the offset when there is one; NaN when the flux is not positive. */
        public double magnitude() {
            return flux > 0 ? -2.5 * Math.log10(flux) - (Double.isFinite(offset) ? offset : 0) : Double.NaN;
        }

        /** The magnitude error from the flux error, NaN when the flux is not positive. */
        public double magnitudeError() { return flux > 0 ? 1.0857 * fluxError / flux : Double.NaN; }

        /** The flux corrected by the offset (the light the magnitude stands for), which may be zero or negative. */
        double correctedFlux() { return flux * correction(); }

        double correctedFluxError() { return fluxError * correction(); }

        private double correction() { return Double.isFinite(offset) ? Math.pow(10, 0.4 * offset) : 1.0; }
    }

    /**
     * A curve: the object, whether its positions were measured (a track) or fitted (a faint mover), the FWHM and
     * aperture radius in pixels, how many comparison stars were measured, whether the frames' median was subtracted
     * first (fixed stars and galaxies the object passes then cancel), a note on where the comparison stars came from
     * (null for the saved catalogue), and its points in time order.
     */
    public record Curve(String id, boolean measuredPositions, double fwhm, double apertureRadius, int comparisonStars,
                        boolean onReference, String comparisonNote, List<Point> points) {
        /** Whether every point with a magnitude has a comparison-star correction. */
        public boolean corrected() {
            return points.stream().filter(p -> p.flux() > 0).allMatch(p -> Double.isFinite(p.offset()));
        }

        /** Whether fewer comparison stars were usable than a session should have. */
        public boolean fewComparisonStars() { return comparisonStars < PhotometryStars.MIN_USABLE; }
    }

    /**
     * Consecutive counted points averaged: the first and last frame, how many, the mean time, and the mean corrected
     * flux with its error. Fluxes are averaged, not magnitudes, so faint and negative values keep their weight.
     */
    public record Bin(int firstFrame, int lastFrame, int points, long midpointMillis, double flux, double fluxError) {
        /** The relative magnitude of the mean flux, NaN when it is not positive. */
        public double magnitude() { return flux > 0 ? -2.5 * Math.log10(flux) : Double.NaN; }

        /** The magnitude error from the flux error, NaN when the flux is not positive. */
        public double magnitudeError() { return flux > 0 ? 1.0857 * fluxError / flux : Double.NaN; }
    }

    /**
     * The mean of a group of frames' values (a sub-stack, a bin) without its outliers, the error of that mean, and
     * which values it kept.
     */
    public record Mean(double value, double error, boolean[] kept) {
        /** How many values the mean used. */
        public int used() {
            int n = 0;
            for (boolean k : kept) if (k) n++;
            return n;
        }
    }

    /**
     * The mean of values with their errors, without outliers. In a group of three or more, a value further than
     * {@value #CLIP_SIGMA} times its own error, or the group's robust scatter when larger, from the group's median is
     * left out. The error is the one the kept values' errors give, or, from three kept values, their scatter over the
     * square root of their number when that is larger: values that disagree more than their errors say make the mean
     * no surer than they are. Every value given must be finite.
     */
    public static Mean robustMean(double[] values, double[] errors) {
        return robustMean(values, errors, Double.NaN, true);
    }

    /**
     * As {@link #robustMean(double[], double[])}, but with the scatter given ({@code scatter}; NaN: the group's own),
     * and the error from the scatter of the kept values only when {@code errorFromScatter} is set. A light curve's bin
     * gives the whole curve's scatter: four frames say too little about it.
     */
    static Mean robustMean(double[] values, double[] errors, double scatter, boolean errorFromScatter) {
        boolean[] kept = new boolean[values.length];
        boolean[] outliers = outliers(values, errors, scatter);
        int n = 0;
        double sum = 0, variance = 0;
        for (int i = 0; i < values.length; i++) {
            if (outliers[i]) continue;
            kept[i] = true;
            n++;
            sum += values[i];
            variance += errors[i] * errors[i];
        }
        if (n == 0) return new Mean(Double.NaN, Double.NaN, kept);
        double mean = sum / n, error = Math.sqrt(variance) / n;
        if (n >= 3 && errorFromScatter) {
            double spread = 0;
            for (int i = 0; i < values.length; i++) if (kept[i]) spread += (values[i] - mean) * (values[i] - mean);
            error = Math.max(error, Math.sqrt(spread / (n - 1) / n));
        }
        return new Mean(mean, error, kept);
    }

    /**
     * Which values are outliers by the rule of {@link #robustMean}: none in a group of fewer than three, and none when
     * more than half of the group would be. Errors that are not finite count as zero.
     */
    public static boolean[] outliers(double[] values, double[] errors) {
        return outliers(values, errors, Double.NaN);
    }

    /** As {@link #outliers(double[], double[])}, with the scatter given (NaN: the group's own). */
    static boolean[] outliers(double[] values, double[] errors, double givenScatter) {
        boolean[] outliers = new boolean[values.length];
        if (values.length < 3) return outliers;
        double median = quantile(values.clone(), 0.5, true);
        double[] deviations = new double[values.length];
        for (int i = 0; i < values.length; i++) deviations[i] = Math.abs(values[i] - median);
        double scatter = Double.isNaN(givenScatter) ? robustScatter(values) : givenScatter;
        for (int i = 0; i < values.length; i++) {
            double error = Double.isFinite(errors[i]) ? errors[i] : 0;
            outliers[i] = deviations[i] > CLIP_SIGMA * Math.max(error, scatter);
        }
        int count = 0;
        for (boolean o : outliers) if (o) count++;
        // Most of a group cannot be outliers; with no scatter and no errors (equal values beside a few others) every
        // value would be one.
        return count * 2 > values.length ? new boolean[values.length] : outliers;
    }

    /** 1.4826 times the median absolute deviation from the median: the standard deviation, were the values normal. */
    static double robustScatter(double[] values) {
        if (values.length == 0) return Double.NaN;
        double median = quantile(values.clone(), 0.5, true);
        double[] deviations = new double[values.length];
        for (int i = 0; i < values.length; i++) deviations[i] = Math.abs(values[i] - median);
        return 1.4826 * quantile(deviations, 0.5, true);
    }

    private static double quantile(double[] values, double q, boolean sort) {
        if (sort) Arrays.sort(values);
        return quantile(values, q);
    }

    /**
     * The median, the spread between the 5th and 95th percentiles (the amplitude) and the robust scatter, in magnitudes;
     * the median needs three values, the amplitude and scatter {@value #MIN_SPREAD_POINTS}.
     */
    public record Summary(int points, double median, double amplitude, double scatter) { }

    /** Fewest values for an amplitude and a scatter: from fewer, the percentiles and the MAD say nothing. */
    public static final int MIN_SPREAD_POINTS = 5;

    /** One frame to measure: its number, exposure midpoint and length (UTC milliseconds), and the object's registered position. */
    public record Sample(int frameNumber, long midpointMillis, long exposureMillis, double x, double y) { }

    /** Reads a frame's stored signed 16-bit pixels by its number. */
    public interface Frames {
        short[][] pixels(int frameNumber) throws IOException;
    }

    private LightCurve() { }

    /**
     * Comparison stars for an object, chosen by measurement on one aligned frame ({@link PhotometryStars}): stars that
     * are not saturated or flagged and have a signal-to-noise of at least {@value PhotometryStars#MIN_SNR}, at least 6
     * FWHM from the edges and from the box around the object's path ({minX, minY, maxX, maxY}), at most
     * {@value PhotometryStars#MAX_COMPARISON_STARS} spread over their brightness, as {x, y}.
     */
    public static List<double[]> comparisonStars(short[][] frame, WcsCoordinateTransformer wcs, List<SkyCatalogue.Star> candidates,
                                                 double[] pathBox, double fwhm) {
        return PhotometryStars.choose(measureCandidates(frame, wcs, candidates, fwhm), pathBox, CLEARANCE_FWHM * fwhm);
    }

    /** Distance of comparison stars from the frame edges and from an object's path, in FWHM. */
    public static final double CLEARANCE_FWHM = 6;

    /**
     * The candidate stars measured on one aligned frame, those at least {@value #CLEARANCE_FWHM} FWHM (and clear of the
     * sky annulus) inside its edges, for {@link PhotometryStars#choose}; empty without a plate solution.
     */
    public static List<PhotometryStars.Measured> measureCandidates(short[][] frame, WcsCoordinateTransformer wcs,
                                                                   List<SkyCatalogue.Star> candidates, double fwhm) {
        if (wcs == null || candidates.isEmpty()) return List.of();
        double saturation = MovingObjectPhotometry.saturationThreshold(frame);
        double margin = Math.max(CLEARANCE_FWHM, MovingObjectPhotometry.ANNULUS_OUTER_FWHM + 1) * fwhm;
        return PhotometryStars.measure(frame, PhotometryStars.onFrame(candidates, wcs, frame[0].length, frame.length, margin),
                fwhm, saturation);
    }

    /**
     * The FWHM in pixels for an object's photometry: the faint-mover search's stellar FWHM, else the median of the
     * track's detection widths divided by √2 (extraction widths read about that much wider than a Gaussian FWHM), else
     * 3 pixels.
     */
    public static double fwhm(ReportedObjects.Report report, ReportedObjects.ReportedObject object) {
        if (report.faintMoverFwhm() != null && report.faintMoverFwhm() > 0) return report.faintMoverFwhm();
        double[] widths = object.positions().stream().filter(p -> p.fwhm() != null && p.fwhm() > 0)
                .mapToDouble(ReportedObjects.Position::fwhm).sorted().toArray();
        return widths.length == 0 ? 3.0 : widths[widths.length / 2] / Math.sqrt(2);
    }

    /** The object's positions as samples, with each frame's exposure midpoint and length from the report. */
    public static List<Sample> samples(ReportedObjects.Report report, ReportedObjects.ReportedObject object) {
        var samples = new ArrayList<Sample>();
        for (var p : object.positions()) {
            var frame = report.frames().get(p.frameNumber() - 1);
            long exposure = Math.max(0, frame.exposureMillis());
            samples.add(new Sample(p.frameNumber(), frame.timestampMillis() + exposure / 2, exposure, p.x(), p.y()));
        }
        return samples;
    }

    /** The object's speed in pixels per minute: its fitted motion, or its first and last positions. */
    public static double pixelsPerMinute(ReportedObjects.ReportedObject object, List<Sample> samples) {
        if (object.motion() != null) return Math.hypot(object.motion().vxPerMinute(), object.motion().vyPerMinute());
        if (samples.size() < 2) return 0;
        Sample first = samples.getFirst(), last = samples.getLast();
        long span = last.midpointMillis() - first.midpointMillis();
        return span > 0 ? Math.hypot(last.x() - first.x(), last.y() - first.y()) / (span / 60000.0) : 0;
    }

    /**
     * Measures a curve: the object in every sample, on the median-subtracted cut-outs around its path when they fit in
     * {@code maxCutoutBytes} (else on the frames), the comparison stars on the full frames for each frame's offset and
     * typical shape, and the shape check. Returns null when {@code cancelled} turns true.
     *
     * @param pixelsPerMinute the object's speed, for the trail length
     */
    public static Curve measure(String id, boolean measuredPositions, List<Sample> samples, Frames frames, List<double[]> comparisons,
                                double fwhm, double pixelsPerMinute, long maxCutoutBytes, String comparisonNote,
                                BooleanSupplier cancelled) throws IOException {
        double[] box = pathBox(samples);
        int margin = (int) Math.ceil(MovingObjectPhotometry.ANNULUS_OUTER_FWHM * fwhm) + 3;
        int cx = (int) Math.floor(box[0]) - margin, cy = (int) Math.floor(box[1]) - margin;
        int cw = (int) Math.ceil(box[2]) + margin - cx, ch = (int) Math.ceil(box[3]) + margin - cy;
        // The crops around the path stay in memory for the frames' median; a path too long for that is measured directly.
        boolean onReference = (long) cw * ch * samples.size() * 2 <= maxCutoutBytes;
        int n = samples.size();
        var measurements = new ArrayList<MovingObjectPhotometry.Measurement>();
        var cutouts = new ArrayList<SubStackAstrometry.Cutout>();
        double[][] comparisonFlux = new double[n][comparisons.size()];
        double[] frameConcentration = new double[n];
        double[] saturation = new double[n];
        for (int k = 0; k < n; k++) {
            if (cancelled.getAsBoolean()) return null;
            Sample sample = samples.get(k);
            short[][] frame = frames.pixels(sample.frameNumber());
            double trail = pixelsPerMinute * sample.exposureMillis() / 60000.0;
            saturation[k] = MovingObjectPhotometry.saturationThreshold(frame);
            if (onReference) {
                cutouts.add(new SubStackAstrometry.Cutout(cx, cy, crop(frame, cx, cy, cw, ch), sample.midpointMillis(), sample.exposureMillis()));
            } else {
                measurements.add(MovingObjectPhotometry.measure(frame, sample.x(), sample.y(), fwhm, sample.exposureMillis(), trail, saturation[k]));
            }
            double[] starConcentration = new double[comparisons.size()];
            for (int s = 0; s < comparisons.size(); s++) {
                var star = MovingObjectPhotometry.measure(frame, comparisons.get(s)[0], comparisons.get(s)[1], fwhm,
                        sample.exposureMillis(), 0, saturation[k]);
                // A saturated or otherwise flagged star tells nothing about the frame and is left out.
                comparisonFlux[k][s] = star.flags() == 0 ? star.flux() : Double.NaN;
                starConcentration[s] = star.flags() == 0 ? star.concentration() : Double.NaN;
            }
            frameConcentration[k] = median(starConcentration);
        }
        if (onReference) {
            float[][] reference = SubStackAstrometry.medianReference(cutouts);
            for (int k = 0; k < n; k++) {
                Sample sample = samples.get(k);
                measurements.add(MovingObjectPhotometry.measureOnReference(cutouts.get(k), reference, sample.x(), sample.y(), fwhm,
                        pixelsPerMinute * sample.exposureMillis() / 60000.0, saturation[k]));
            }
        }
        double[] offsets = new double[n];
        if (comparisons.isEmpty()) Arrays.fill(offsets, Double.NaN);
        else offsets = MovingObjectPhotometry.ensembleOffsets(comparisonFlux);
        // A frame where the object's shape departs from its usual one (blurred, blended, a cosmic ray) is flagged.
        boolean[] contaminated = MovingObjectPhotometry.contaminated(
                measurements.stream().mapToDouble(MovingObjectPhotometry.Measurement::concentration).toArray(), frameConcentration);
        var points = new ArrayList<Point>();
        for (int k = 0; k < n; k++) {
            Sample sample = samples.get(k);
            var m = measurements.get(k);
            points.add(new Point(sample.frameNumber(), sample.midpointMillis(), sample.x(), sample.y(), m.flux(), m.fluxError(), offsets[k],
                    m.flags() | (contaminated[k] ? PhotometryFlags.CONTAMINATED : 0)));
        }
        return new Curve(id, measuredPositions, fwhm, measurements.isEmpty() ? 0 : measurements.getFirst().apertureRadius(),
                comparisons.size(), onReference, comparisonNote, List.copyOf(points));
    }

    /** The box around the samples' positions, {minX, minY, maxX, maxY}. */
    public static double[] pathBox(List<Sample> samples) {
        return new double[]{samples.stream().mapToDouble(Sample::x).min().orElse(0), samples.stream().mapToDouble(Sample::y).min().orElse(0),
                samples.stream().mapToDouble(Sample::x).max().orElse(0), samples.stream().mapToDouble(Sample::y).max().orElse(0)};
    }

    /** A rectangle of a frame; pixels outside it are fill. */
    public static short[][] crop(short[][] frame, int x, int y, int width, int height) {
        short[][] out = new short[height][width];
        for (int row = 0; row < height; row++) {
            Arrays.fill(out[row], Short.MIN_VALUE);
            int source = y + row;
            if (source < 0 || source >= frame.length) continue;
            int from = Math.max(0, -x), to = Math.min(width, frame[source].length - x);
            if (from < to) System.arraycopy(frame[source], x + from, out[row], from, to - from);
        }
        return out;
    }

    /**
     * Whether a point counts in the summary and the bins: no flag but {@code TRAILED}, which at a steady speed costs every
     * frame the same small share of light and so leaves a relative curve unchanged.
     */
    public static boolean counted(Point point) {
        return (point.flags() & ~PhotometryFlags.TRAILED) == 0;
    }

    /**
     * The counted points in consecutive groups of {@code size}, in time order; points left over at the end, fewer than
     * {@code size}, form no bin. A bin of one is the point itself. In a bin of three or more, a frame further from the
     * bin's median than {@value #CLIP_SIGMA} times its own error, or the whole curve's robust scatter when larger, is
     * left out. The curve's scatter, not the bin's: four frames say too little about it, and a faint object's own
     * errors are often smaller than its frames' real scatter. A bin's error is its frames' errors combined, so a real
     * change of brightness within it does not count as error.
     */
    public static List<Bin> bin(Curve curve, int size) {
        if (size < 1) throw new IllegalArgumentException("bin size must be positive");
        var counted = curve.points().stream().filter(LightCurve::counted).filter(p -> Double.isFinite(p.flux())).toList();
        double curveScatter = robustScatter(counted.stream().mapToDouble(Point::correctedFlux).toArray());
        var bins = new ArrayList<Bin>();
        for (int start = 0; start + size <= counted.size(); start += size) {
            double[] flux = new double[size], error = new double[size];
            for (int k = 0; k < size; k++) {
                Point p = counted.get(start + k);
                flux[k] = p.correctedFlux();
                error[k] = p.correctedFluxError();
            }
            var mean = robustMean(flux, error, curveScatter, false);
            long time = 0;
            for (int k = 0; k < size; k++) if (mean.kept()[k]) time += counted.get(start + k).midpointMillis();
            bins.add(new Bin(counted.get(start).frameNumber(), counted.get(start + size - 1).frameNumber(), mean.used(),
                    time / mean.used(), mean.value(), mean.error()));
        }
        return bins;
    }

    /** The curve's summary over its counted points with a magnitude; NaN values when there are too few. */
    public static Summary summarise(Curve curve) {
        var points = curve.points().stream().filter(LightCurve::counted).filter(p -> Double.isFinite(p.magnitude())).toList();
        return summarise(points.stream().mapToDouble(Point::magnitude).toArray(), points.stream().mapToDouble(Point::magnitudeError).toArray());
    }

    /** The summary of bins with a magnitude; NaN values when there are too few. */
    public static Summary summarise(List<Bin> bins) {
        var usable = bins.stream().filter(b -> Double.isFinite(b.magnitude())).toList();
        return summarise(usable.stream().mapToDouble(Bin::magnitude).toArray(), usable.stream().mapToDouble(Bin::magnitudeError).toArray());
    }

    /**
     * The summary of magnitudes in time order with their errors. The amplitude leaves out a single point that is an
     * outlier by the rule of {@link #robustMean} while its neighbours are not on the same side: one frame's cosmic ray
     * or leftover star. A dip or a rise over two or more points stays, as an eclipse would. When more than one point in
     * ten would go, they are not outliers but the curve's shape (one that alternates between two levels, say), and all
     * stay.
     */
    static Summary summarise(double[] magnitudes, double[] errors) {
        double[] values = Arrays.stream(magnitudes).sorted().toArray();
        if (values.length < 3) return new Summary(values.length, Double.NaN, Double.NaN, Double.NaN);
        double median = quantile(values, 0.5);
        if (values.length < MIN_SPREAD_POINTS) return new Summary(values.length, median, Double.NaN, Double.NaN);
        double[] deviations = Arrays.stream(values).map(v -> Math.abs(v - median)).sorted().toArray();
        boolean[] outliers = outliers(magnitudes, errors);
        int[] kept = java.util.stream.IntStream.range(0, magnitudes.length).filter(i -> !isolated(outliers, magnitudes, median, i)).toArray();
        double[] spread = magnitudes.length - kept.length > Math.max(1, magnitudes.length / 10) ? values
                : Arrays.stream(kept).mapToDouble(i -> magnitudes[i]).sorted().toArray();
        return new Summary(values.length, median, quantile(spread, 0.95) - quantile(spread, 0.05), 1.4826 * quantile(deviations, 0.5));
    }

    /** Whether point {@code i} is an outlier whose neighbours in time are not outliers on the same side. */
    private static boolean isolated(boolean[] outliers, double[] magnitudes, double median, int i) {
        if (!outliers[i]) return false;
        double side = Math.signum(magnitudes[i] - median);
        for (int j : new int[]{i - 1, i + 1}) {
            if (j >= 0 && j < magnitudes.length && outliers[j] && Math.signum(magnitudes[j] - median) == side) return false;
        }
        return true;
    }

    /** The median of the positive finite values, NaN when there are none. */
    public static double median(double[] values) {
        double[] kept = Arrays.stream(values).filter(v -> v > 0 && Double.isFinite(v)).sorted().toArray();
        return kept.length == 0 ? Double.NaN : quantile(kept, 0.5);
    }

    private static double quantile(double[] sorted, double q) {
        double position = q * (sorted.length - 1);
        int low = (int) Math.floor(position), high = (int) Math.ceil(position);
        return sorted[low] + (sorted[high] - sorted[low]) * (position - low);
    }

    /**
     * The curve as CSV, one row per frame, with the measurement, its correction and its flags; with a bin size above
     * one, each counted frame also carries its bin's number, magnitude and error.
     */
    public static String csv(Curve curve, int binSize) {
        var out = new StringBuilder("# ").append(curve.id()).append(curve.measuredPositions() ? " · measured positions" : " · fitted positions")
                .append(String.format(Locale.US, " · FWHM %.2f px · aperture radius %.2f px · %d comparison stars · %s · %s",
                        curve.fwhm(), curve.apertureRadius(), curve.comparisonStars(), curve.corrected() ? "corrected" : "uncorrected",
                        curve.onReference() ? "frames' median subtracted" : "measured on the frames"));
        if (curve.comparisonNote() != null) out.append(" · ").append(curve.comparisonNote());
        if (binSize > 1) out.append(" · bins of ").append(binSize).append(" frames");
        out.append('\n');
        var bins = binSize > 1 ? bin(curve, binSize) : List.<Bin>of();
        out.append("frame,utc_midpoint,x,y,flux_per_s,flux_error_per_s,comparison_offset_mag,relative_mag,mag_error,flags");
        if (binSize > 1) out.append(",bin,bin_relative_mag,bin_mag_error");
        out.append('\n');
        for (Point p : curve.points()) {
            out.append(String.format(Locale.US, "%d,%s,%.3f,%.3f,%s,%s,%s,%s,%s,%s", p.frameNumber(), Instant.ofEpochMilli(p.midpointMillis()),
                    p.x(), p.y(), number(p.flux(), 5), number(p.fluxError(), 5), number(p.offset(), 4), number(p.magnitude(), 4),
                    number(p.magnitudeError(), 4), String.join(" ", PhotometryFlags.describe(p.flags()))));
            if (binSize > 1) {
                int index = -1;
                for (int b = 0; b < bins.size(); b++) {
                    if (counted(p) && p.frameNumber() >= bins.get(b).firstFrame() && p.frameNumber() <= bins.get(b).lastFrame()) index = b;
                }
                out.append(index < 0 ? ",,," : String.format(Locale.US, ",%d,%s,%s", index + 1, number(bins.get(index).magnitude(), 4),
                        number(bins.get(index).magnitudeError(), 4)));
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static String number(double value, int decimals) {
        return Double.isFinite(value) ? String.format(Locale.US, "%." + decimals + "f", value) : "";
    }
}
