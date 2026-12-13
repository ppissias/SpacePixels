/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.solarsystem.SolarSystemObjects;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * How far the positions SpacePixels measures for known asteroids lie from where JPL Horizons puts them (observed
 * minus computed, O − C): a check of the absolute astrometry, which an orbit fit's residuals cannot give, since they
 * only show that the positions agree with one another. The predictions are the session's saved Horizons positions for
 * the observing site ({@link SolarSystemObjects}), astrometric ICRF as the ADES file's are, interpolated to each
 * observation's time. Offsets are in arcseconds, RA scaled by cos(Dec). Stateless.
 */
public final class KnownOffsets {
    /**
     * A prediction whose Horizons 3-sigma uncertainty exceeds this, in arcseconds on either axis, tests the orbit more
     * than the astrometry: its offsets are listed but left out of the statistics.
     */
    public static final double MAX_PREDICTION_SIGMA3_ARCSEC = 1.0;
    /**
     * An offset is an outlier when it lies more than this many robust standard deviations (1.4826 × the median absolute
     * deviation) from the median, on either axis, and more than {@link #MIN_OUTLIER_ARCSEC} from it.
     */
    public static final double OUTLIER_SIGMAS = 5;
    /** The smallest offset from the median, in arcseconds, that counts as an outlier: below it, scatter is seeing. */
    public static final double MIN_OUTLIER_ARCSEC = 0.3;

    private KnownOffsets() { }

    /**
     * One observation's offset from the prediction: the object and the known asteroid it is, whether it was measured
     * on a single frame or a sub-stack, its time (UTC milliseconds), the offsets in RA·cos(Dec) and Dec (arcseconds,
     * observed minus predicted), the observation's own uncertainty and the prediction's 3-sigma (null when unknown).
     */
    public record Offset(String object, String name, boolean subStack, long midpointMillis, double raArcsec, double decArcsec,
                         double sigmaArcsec, Double prediction3SigmaArcsec) {
        /** The total offset on the sky, in arcseconds. */
        public double total() {
            return Math.hypot(raArcsec, decArcsec);
        }

        /** Whether the prediction is good enough for the offset to test the astrometry ({@link #MAX_PREDICTION_SIGMA3_ARCSEC}). */
        public boolean predictionGood() {
            return prediction3SigmaArcsec == null || prediction3SigmaArcsec <= MAX_PREDICTION_SIGMA3_ARCSEC;
        }
    }

    /**
     * The statistics of a set of offsets with a good prediction: their count, mean and RMS on each axis (arcseconds,
     * the RMS about zero, so it includes the mean), the median total offset, and the outliers; then the same mean and
     * RMS without the outliers. NaN where there are none.
     */
    public record Summary(int count, double meanRaArcsec, double meanDecArcsec, double rmsRaArcsec, double rmsDecArcsec,
                          double medianTotalArcsec, List<Offset> outliers, double cleanMeanRaArcsec, double cleanMeanDecArcsec,
                          double cleanRmsRaArcsec, double cleanRmsDecArcsec) { }

    /**
     * The predicted body a known object was identified as: the body JPL names exactly as the object's single name, else
     * the one sharing its designation. Null when the object has not exactly one name or no prediction matches.
     */
    public static SolarSystemObjects.Body body(SolarSystemObjects predictions, List<String> names) {
        if (predictions == null || names == null || names.size() != 1) return null;
        String name = names.getFirst();
        for (var body : predictions.bodies) if (name.equals(body.name)) return body;
        String key = SolarSystemObjects.primaryDesignationKey(name);
        if (key.isEmpty()) return null;
        for (var body : predictions.bodies) {
            if (SolarSystemObjects.designationKeys(body.name).contains(key)) return body;
        }
        return null;
    }

    /**
     * Each observation's offset from the body's predicted position at its time; observations outside the predicted
     * span are left out. {@code subStack} says how the observations were measured.
     */
    public static List<Offset> offsets(String object, SolarSystemObjects.Body body, List<MpcObservation> observations, boolean subStack) {
        var out = new ArrayList<Offset>();
        if (body == null) return out;
        for (MpcObservation o : observations) {
            var predicted = SolarSystemObjects.positionAt(body, o.midpointMillis());
            if (predicted == null) continue;
            double dRa = o.raDegrees() - predicted.ra();
            if (dRa > 180) dRa -= 360;
            if (dRa < -180) dRa += 360;
            double ra = dRa * Math.cos(Math.toRadians(predicted.dec())) * 3600;
            double dec = (o.decDegrees() - predicted.dec()) * 3600;
            Double sigma3 = predicted.raSigmaArcsec() == null || predicted.decSigmaArcsec() == null ? null
                    : Math.max(predicted.raSigmaArcsec(), predicted.decSigmaArcsec());
            out.add(new Offset(object, body.name, subStack, o.midpointMillis(), ra, dec,
                    Math.hypot(o.rmsRaArcsec(), o.rmsDecArcsec()) / Math.sqrt(2), sigma3));
        }
        return out;
    }

    /**
     * A track with the straight-line motion fitted to its frame-by-frame positions (least squares in x and y against
     * each frame's mid-exposure time), so that it can be measured in sub-stacks as a faint mover is
     * ({@link FaintMoverSubStacks}). Null with fewer than two positions on frames with a time.
     */
    public static ReportedObjects.ReportedObject withFittedMotion(ReportedObjects.Report report, ReportedObjects.ReportedObject track) {
        var frames = report.frames();
        var times = new ArrayList<Double>();
        var xs = new ArrayList<Double>();
        var ys = new ArrayList<Double>();
        long reference = 0;
        for (var p : track.positions()) {
            int index = p.frameNumber() - 1;
            if (index < 0 || index >= frames.size() || frames.get(index).timestampMillis() <= 0) continue;
            long midpoint = frames.get(index).timestampMillis() + Math.max(0, frames.get(index).exposureMillis()) / 2;
            if (times.isEmpty()) reference = midpoint;
            times.add((midpoint - reference) / 60000.0);
            xs.add(p.x());
            ys.add(p.y());
        }
        if (times.size() < 2) return null;
        double meanT = times.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double meanX = xs.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double meanY = ys.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double stt = 0, stx = 0, sty = 0;
        for (int i = 0; i < times.size(); i++) {
            double dt = times.get(i) - meanT;
            stt += dt * dt;
            stx += dt * (xs.get(i) - meanX);
            sty += dt * (ys.get(i) - meanY);
        }
        if (stt <= 0) return null;
        double vx = stx / stt, vy = sty / stt;
        var motion = new ReportedObjects.Motion(meanX - vx * meanT, meanY - vy * meanT, reference, vx, vy);
        return new ReportedObjects.ReportedObject(track.id(), track.kind(), track.status(), track.names(), track.note(),
                track.positions(), track.speedArcsecPerHour(), track.positionAngleDegrees(), motion, track.score());
    }

    /** The statistics of the offsets whose prediction is good ({@link Offset#predictionGood()}). */
    public static Summary summarize(List<Offset> offsets) {
        List<Offset> good = offsets.stream().filter(Offset::predictionGood).toList();
        if (good.isEmpty()) return new Summary(0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, List.of(),
                Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        double[] ra = good.stream().mapToDouble(Offset::raArcsec).toArray();
        double[] dec = good.stream().mapToDouble(Offset::decArcsec).toArray();
        double medianRa = median(ra), medianDec = median(dec);
        double scatterRa = 1.4826 * median(Arrays.stream(ra).map(v -> Math.abs(v - medianRa)).toArray());
        double scatterDec = 1.4826 * median(Arrays.stream(dec).map(v -> Math.abs(v - medianDec)).toArray());
        var outliers = new ArrayList<Offset>();
        var clean = new ArrayList<Offset>();
        for (Offset o : good) {
            double fromMedian = Math.hypot(o.raArcsec() - medianRa, o.decArcsec() - medianDec);
            boolean outlier = fromMedian > MIN_OUTLIER_ARCSEC && (Math.abs(o.raArcsec() - medianRa) > OUTLIER_SIGMAS * scatterRa
                    || Math.abs(o.decArcsec() - medianDec) > OUTLIER_SIGMAS * scatterDec);
            (outlier ? outliers : clean).add(o);
        }
        double[] cleanRa = clean.stream().mapToDouble(Offset::raArcsec).toArray();
        double[] cleanDec = clean.stream().mapToDouble(Offset::decArcsec).toArray();
        return new Summary(good.size(), mean(ra), mean(dec), rms(ra), rms(dec),
                median(good.stream().mapToDouble(Offset::total).toArray()), outliers,
                mean(cleanRa), mean(cleanDec), rms(cleanRa), rms(cleanDec));
    }

    private static double mean(double[] values) {
        return values.length == 0 ? Double.NaN : Arrays.stream(values).average().orElse(Double.NaN);
    }

    private static double rms(double[] values) {
        return values.length == 0 ? Double.NaN : Math.sqrt(Arrays.stream(values).map(v -> v * v).average().orElse(Double.NaN));
    }

    private static double median(double[] values) {
        if (values.length == 0) return Double.NaN;
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int n = sorted.length;
        return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
    }
}
