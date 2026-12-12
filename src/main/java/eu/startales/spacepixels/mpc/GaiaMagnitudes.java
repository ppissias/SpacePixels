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

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyProjection;
import eu.startales.spacepixels.util.DebugOutput;
import io.github.ppissias.jtransient.core.SubStackAstrometry;
import io.github.ppissias.jtransient.photometry.MovingObjectPhotometry;
import io.github.ppissias.jtransient.photometry.PhotometryFlags;
import nom.tam.fits.Fits;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Magnitudes for MPC observations, in the Gaia G band: each observation is measured on the frames its position came from
 * (its own frame, or the frames of its sub-stack), with the same aperture as unsaturated Gaia stars of the same frames.
 * Each frame's zero point is fitted to those stars with one colour term for the session, and the object's magnitude is
 * taken at the Sun's colour (Gaia BP−RP {@value #SOLAR_BP_RP}), as asteroids reflect sunlight. A stack's magnitude is
 * the mean of its frames' calibrated fluxes, so faint frames keep their weight. The object is measured against the
 * median of the session's frames around its path when it moves far enough for that median to leave it out, so the stars
 * and galaxies it passes cancel; otherwise directly, with a local sky.
 * <p>
 * The MPC converts G to V (V = G + 0.28 in its band table), which it needs for absolute magnitudes. The uncertainty
 * counts the object's photon noise, the zero point's scatter, a floor of {@value #SYSTEMATIC_MAG} mag, and the colour term
 * over a spread of {@value #COLOUR_SPREAD} in asteroid colours.
 */
public final class GaiaMagnitudes {
    /** ADES band code of Gaia G. */
    public static final String BAND = "G";
    /** The Sun's Gaia BP−RP colour, at which an asteroid's magnitude is taken. */
    public static final double SOLAR_BP_RP = 0.82;
    /** Smallest signal-to-noise of an observation's flux for a magnitude. */
    public static final double MIN_SNR = 3.0;
    /** Fewest comparison stars a frame needs for its zero point. */
    public static final int MIN_STARS = 5;
    /** Most comparison stars measured. */
    public static final int MAX_STARS = 60;
    /** Signal-to-noise a comparison star needs on the middle frame. */
    public static final double STAR_SNR = 20;
    /** Systematic floor of a magnitude's uncertainty: aperture and filter differences, in magnitudes. */
    public static final double SYSTEMATIC_MAG = 0.05;
    /** Spread of asteroid colours around the Sun's (BP−RP) that the colour term turns into uncertainty. */
    public static final double COLOUR_SPREAD = 0.2;
    /** The object must move this many FWHM over the frames of the median for the median to leave it out. */
    static final double REFERENCE_MOTION_FWHM = 4.0;
    /** Frames of a stack further than this many deviations from their median are left out of its magnitude. */
    static final double CLIP_SIGMA = 4.0;
    /** Most cut-out bytes held for the median. */
    static final long MAX_CUTOUT_BYTES = FaintMoverSubStacks.MAX_BYTES;

    private GaiaMagnitudes() { }

    /** A magnitude with its uncertainty, how many frames it came from and how many comparison stars calibrated them. */
    public record Magnitude(double mag, double rms, int frames, int stars) { }

    /** Reads a frame's stored signed 16-bit pixels by its zero-based index. */
    public interface FrameReader {
        short[][] read(int index) throws IOException;
    }

    /**
     * A session's frames: their headers in folder order, the plate solution of the aligned frames (corrected to the
     * Gaia stars), the Gaia stars with their reference epoch, and how to read a frame. {@code fwhm} is the stars' FWHM in
     * pixels, or NaN to measure it.
     */
    public record Session(FitsFileInformation[] files, WcsCoordinateTransformer wcs, List<SkyCatalogue.Star> stars,
                          long gaiaEpochMillis, FrameReader frames, double fwhm) { }

    /**
     * The magnitudes measured (observations without one are absent), the colour term (magnitudes per unit BP−RP), the
     * comparison stars used, and why observations have none.
     */
    public record Result(Map<MpcObservation, Magnitude> magnitudes, double colourTerm, int comparisonStars, List<String> notes) { }

    /** Reads the frames of {@code files} from disk, as 16-bit monochrome FITS. */
    public static FrameReader fromFiles(FitsFileInformation[] files) {
        return index -> {
            FitsFileInformation file = files[index];
            try (Fits fits = new Fits(new File(file.getFilePath()))) {
                Object kernel = FitsInput.getImageHDU(fits).getKernel();
                if (!(kernel instanceof short[][] pixels)) throw new IOException(file.getFileName() + " is not a 16-bit monochrome frame");
                return pixels;
            } catch (IOException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
            }
        };
    }

    /**
     * Measures the magnitudes of one object's observations on one session. The observations' pixel positions are on
     * the session's aligned frames; between them the object is taken to move at a steady rate. {@code deeper}, which may
     * be null, gives fainter Gaia stars when too few of {@code session}'s are usable (all saturated on a large telescope).
     * Returns null when {@code cancelled} turns true.
     */
    public static Result measure(Session session, List<MpcObservation> observations, DeeperStars deeper, BooleanSupplier cancelled)
            throws IOException {
        List<String> notes = new ArrayList<>();
        Map<MpcObservation, Magnitude> out = new LinkedHashMap<>();
        FitsFileInformation[] files = session.files();
        long[] midpoints = new long[files.length];
        long[] exposures = new long[files.length];
        for (int i = 0; i < files.length; i++) {
            exposures[i] = files[i] == null ? 0 : Math.max(0, files[i].getExposureDurationMillis());
            midpoints[i] = files[i] == null || files[i].getObservationTimestamp() <= 0 ? Long.MIN_VALUE
                    : files[i].getObservationTimestamp() + exposures[i] / 2;
        }
        // The frames each observation came from.
        Map<MpcObservation, int[]> framesOf = new LinkedHashMap<>();
        for (MpcObservation o : observations) {
            int[] frames = framesOf(o, midpoints, exposures);
            if (frames == null) notes.add("No frame of the session matches the observation at " + o.midpointMillis() + ".");
            else framesOf.put(o, frames);
        }
        if (framesOf.isEmpty()) return new Result(out, Double.NaN, 0, notes);
        double[] motion = motion(observations);
        TreeSet<Integer> used = new TreeSet<>();
        for (int[] f : framesOf.values()) for (int i : f) used.add(i);
        int middleIndex = new ArrayList<>(used).get(used.size() / 2);
        short[][] middle = session.frames().read(middleIndex);
        int height = middle.length, width = middle[0].length;
        double saturationMiddle = MovingObjectPhotometry.saturationThreshold(middle);
        double fwhm = session.fwhm();
        if (!(fwhm > 0)) {
            var positions = PhotometryStars.onFrame(session.stars(), session.wcs(), width, height, 20, midpoints[middleIndex],
                    session.gaiaEpochMillis());
            fwhm = PhotometryStars.fwhm(middle, positions, saturationMiddle);
            if (!(fwhm > 0)) fwhm = 3.0;
        }
        // The path's box over the frames used, to keep comparison stars clear of it.
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int i : used) {
            double[] p = at(motion, midpoints[i]);
            box[0] = Math.min(box[0], p[0]); box[1] = Math.min(box[1], p[1]);
            box[2] = Math.max(box[2], p[0]); box[3] = Math.max(box[3], p[1]);
        }
        List<Comparison> stars = comparisons(middle, saturationMiddle, session.stars(), session, midpoints[middleIndex], box, fwhm);
        if (stars.size() < PhotometryStars.MIN_USABLE && deeper != null) {
            List<SkyCatalogue.Star> fainter = deeper.stars();
            if (fainter != null && !fainter.isEmpty()) {
                var all = new ArrayList<>(session.stars());
                all.addAll(fainter);
                var more = comparisons(middle, saturationMiddle, all, session, midpoints[middleIndex], box, fwhm);
                if (more.size() > stars.size()) {
                    stars = more;
                    notes.add("Comparison stars include fainter Gaia stars fetched for the magnitudes.");
                }
            }
        }
        if (stars.size() < MIN_STARS) {
            notes.add(String.format(Locale.US, "Only %d usable Gaia comparison stars (at least %d needed): no magnitudes.",
                    stars.size(), MIN_STARS));
            return new Result(out, Double.NaN, stars.size(), notes);
        }
        // The median of the frames around the path leaves the object out when it moves far enough over them.
        long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
        for (MpcObservation o : observations) { first = Math.min(first, o.midpointMillis()); last = Math.max(last, o.midpointMillis()); }
        List<Integer> span = new ArrayList<>();
        long maxExposure = Arrays.stream(exposures).max().orElse(0);
        for (int i = 0; i < files.length; i++) {
            if (midpoints[i] != Long.MIN_VALUE && midpoints[i] >= first - maxExposure && midpoints[i] <= last + maxExposure) span.add(i);
        }
        for (int i : used) if (!span.contains(i)) span.add(i);
        span.sort(Integer::compare);
        double speed = Math.hypot(motion[2], motion[3]);
        double travelled = speed * (midpoints[span.getLast()] - midpoints[span.getFirst()]) / 60000.0;
        int margin = (int) Math.ceil(MovingObjectPhotometry.ANNULUS_OUTER_FWHM * fwhm) + 3;
        int cx = (int) Math.floor(box[0]) - margin, cy = (int) Math.floor(box[1]) - margin;
        int cw = (int) Math.ceil(box[2]) + margin - cx, ch = (int) Math.ceil(box[3]) + margin - cy;
        boolean onReference = span.size() >= 3 && travelled >= REFERENCE_MOTION_FWHM * fwhm
                && (long) cw * ch * span.size() * 2 <= MAX_CUTOUT_BYTES;
        if (!onReference) span = new ArrayList<>(used);
        // One pass over the frames: the stars on every frame used, and the object (directly, or its cut-out for the median).
        Map<Integer, MovingObjectPhotometry.Measurement> object = new HashMap<>();
        Map<Integer, double[]> starFlux = new HashMap<>();
        Map<Integer, SubStackAstrometry.Cutout> cutouts = new LinkedHashMap<>();
        Map<Integer, Double> saturation = new HashMap<>();
        for (int i : span) {
            if (cancelled.getAsBoolean()) return null;
            short[][] frame = i == middleIndex ? middle : session.frames().read(i);
            double sat = MovingObjectPhotometry.saturationThreshold(frame);
            saturation.put(i, sat);
            if (onReference) {
                cutouts.put(i, new SubStackAstrometry.Cutout(cx, cy, LightCurve.crop(frame, cx, cy, cw, ch), midpoints[i], exposures[i]));
            }
            if (!used.contains(i)) continue;
            double[] p = at(motion, midpoints[i]);
            if (!onReference) {
                object.put(i, MovingObjectPhotometry.measure(frame, p[0], p[1], fwhm, exposures[i], speed * exposures[i] / 60000.0, sat));
            }
            double[] fluxes = new double[stars.size()];
            for (int s = 0; s < stars.size(); s++) {
                var m = MovingObjectPhotometry.measure(frame, stars.get(s).x, stars.get(s).y, fwhm, exposures[i], 0, sat);
                fluxes[s] = m.flags() == 0 && m.flux() > 0 ? m.flux() : Double.NaN;
            }
            starFlux.put(i, fluxes);
        }
        if (onReference) {
            float[][] reference = SubStackAstrometry.medianReference(new ArrayList<>(cutouts.values()));
            for (int i : used) {
                double[] p = at(motion, midpoints[i]);
                object.put(i, MovingObjectPhotometry.measureOnReference(cutouts.get(i), reference, p[0], p[1], fwhm,
                        speed * exposures[i] / 60000.0, saturation.get(i)));
            }
        }
        Calibration calibration = calibrate(new ArrayList<>(used), starFlux, stars);
        if (DebugOutput.isEnabled()) {
            DebugOutput.printf(Locale.US, "magnitudes: fwhm %.2f onReference %b span %d speed %.3f px/min colour %.3f%n",
                    fwhm, onReference, span.size(), speed, calibration.colourTerm());
            for (var entry : framesOf.entrySet()) {
                var o = entry.getKey();
                var line = new StringBuilder(String.format(Locale.US, "  obs %d %s x %.1f y %.1f:", o.midpointMillis(), o.notes(), o.x(), o.y()));
                for (int f : entry.getValue()) {
                    var m = object.get(f);
                    Double zp = calibration.zeroPoint().get(f);
                    double[] p = at(motion, midpoints[f]);
                    line.append(String.format(Locale.US, " [%d %.1f,%.1f f %.2f±%.2f fl %d zp %s]", f + 1, p[0], p[1], m.flux(), m.fluxError(),
                            m.flags(), zp == null ? "-" : String.format(Locale.US, "%.2f", zp)));
                }
                DebugOutput.println(line.toString());
            }
        }
        for (var entry : framesOf.entrySet()) {
            Magnitude magnitude = magnitude(entry.getValue(), object, calibration, stars.size());
            if (magnitude == null) notes.add("No magnitude for the observation at " + entry.getKey().midpointMillis()
                    + ": too faint, flagged or without a zero point on its frames.");
            else out.put(entry.getKey(), magnitude);
        }
        return new Result(out, calibration.colourTerm, stars.size(), notes);
    }

    /** Fainter Gaia stars of the field, fetched on request; null or empty when there are none. */
    public interface DeeperStars {
        List<SkyCatalogue.Star> stars() throws IOException;
    }

    /** A comparison star on the aligned frames: its pixel position, Gaia G and BP−RP. */
    record Comparison(double x, double y, double g, double bpRp) { }

    /**
     * The usable comparison stars on {@code frame}: Gaia stars with a colour, unsaturated and unflagged, of
     * signal-to-noise {@value #STAR_SNR} or more, clear of the edges and of the object's path, at most {@value #MAX_STARS}
     * spread over their brightness.
     */
    static List<Comparison> comparisons(short[][] frame, double saturation, List<SkyCatalogue.Star> stars, Session session,
                                        long midpoint, double[] box, double fwhm) {
        int height = frame.length, width = frame[0].length;
        double edge = Math.max(LightCurve.CLEARANCE_FWHM, MovingObjectPhotometry.ANNULUS_OUTER_FWHM + 1) * fwhm;
        double clear = LightCurve.CLEARANCE_FWHM * fwhm;
        var usable = new ArrayList<Comparison>();
        var seen = new java.util.HashSet<String>();
        for (SkyCatalogue.Star star : stars) {
            if (star.bpRp == null || !Double.isFinite(star.bpRp)) continue;
            String key = star.sourceId != null && !star.sourceId.isBlank() ? star.sourceId : Math.round(star.ra * 1e4) + ":" + Math.round(star.dec * 1e4);
            if (!seen.add(key)) continue;
            double[] p = SkyProjection.starPixel(session.wcs(), star, midpoint, session.gaiaEpochMillis());
            if (p == null || p[0] < edge || p[1] < edge || p[0] >= width - edge || p[1] >= height - edge) continue;
            if (p[0] > box[0] - clear && p[0] < box[2] + clear && p[1] > box[1] - clear && p[1] < box[3] + clear) continue;
            var m = MovingObjectPhotometry.measure(frame, p[0], p[1], fwhm, 0, 0, saturation);
            if (m.flags() != 0 || !(m.fluxError() > 0) || m.flux() / m.fluxError() < STAR_SNR) continue;
            usable.add(new Comparison(p[0], p[1], star.g, star.bpRp));
        }
        usable.sort(Comparator.comparingDouble(Comparison::g));
        if (usable.size() <= MAX_STARS) return usable;
        var spread = new ArrayList<Comparison>();
        for (int k = 0; k < MAX_STARS; k++) spread.add(usable.get((int) ((long) k * usable.size() / MAX_STARS)));
        return spread;
    }

    /** Each frame's zero point (G minus instrumental magnitude at the Sun's colour) and error, and the colour term. */
    record Calibration(Map<Integer, Double> zeroPoint, Map<Integer, Double> zeroPointError, double colourTerm) { }

    /**
     * Fits {@code G + 2.5 log10(flux) = ZP(frame) + c (BP−RP − solar)} to the comparison stars: a zero point per frame
     * and one colour term, with outliers beyond three robust deviations left out. A frame with fewer than
     * {@value #MIN_STARS} measured stars has no zero point.
     */
    static Calibration calibrate(List<Integer> frames, Map<Integer, double[]> starFlux, List<Comparison> stars) {
        double c = 0;
        Map<Integer, Double> zp = new HashMap<>(), zpError = new HashMap<>();
        for (int iteration = 0; iteration < 4; iteration++) {
            zp.clear(); zpError.clear();
            List<double[]> residuals = new ArrayList<>();
            for (int frame : frames) {
                double[] flux = starFlux.get(frame);
                List<Double> values = new ArrayList<>();
                for (int s = 0; s < stars.size(); s++) {
                    if (!(flux[s] > 0)) continue;
                    values.add(stars.get(s).g() + 2.5 * Math.log10(flux[s]) - c * (stars.get(s).bpRp() - SOLAR_BP_RP));
                }
                if (values.size() < MIN_STARS) continue;
                double median = LightCurve.median(values.stream().mapToDouble(Double::doubleValue).toArray());
                double[] deviations = values.stream().mapToDouble(v -> Math.abs(v - median)).toArray();
                double sigma = Math.max(0.005, 1.4826 * LightCurve.median(deviations));
                double sum = 0; int n = 0;
                for (double v : values) if (Math.abs(v - median) <= 3 * sigma) { sum += v; n++; }
                double mean = n > 0 ? sum / n : median;
                zp.put(frame, mean);
                zpError.put(frame, sigma / Math.sqrt(Math.max(1, n)));
                for (int s = 0; s < stars.size(); s++) {
                    if (!(flux[s] > 0)) continue;
                    double residual = stars.get(s).g() + 2.5 * Math.log10(flux[s]) - mean;
                    if (Math.abs(residual - c * (stars.get(s).bpRp() - SOLAR_BP_RP)) <= 3 * sigma) {
                        residuals.add(new double[]{stars.get(s).bpRp() - SOLAR_BP_RP, residual});
                    }
                }
            }
            // The colour term: the slope of the residuals (with the current term) against colour.
            if (residuals.size() < 2 * MIN_STARS) break;
            double sx = 0, sy = 0, sxx = 0, sxy = 0;
            for (double[] r : residuals) { sx += r[0]; sy += r[1]; sxx += r[0] * r[0]; sxy += r[0] * r[1]; }
            int n = residuals.size();
            double denominator = n * sxx - sx * sx;
            if (!(denominator > 1e-9)) break;
            double slope = (n * sxy - sx * sy) / denominator;
            if (Math.abs(slope - c) < 1e-4) { c = slope; break; }
            c = slope;
        }
        return new Calibration(zp, zpError, c);
    }

    /**
     * An observation's magnitude from its frames: the mean of their calibrated fluxes, when at least half of them were
     * measured without a flag (but a trail or a flux that is not positive) and have a zero point, and the mean's
     * signal-to-noise is {@value #MIN_SNR} or more; else null. In a stack of three or more frames, a frame further than
     * {@value #CLIP_SIGMA} times its own noise, or the frames' scatter when larger, from their median is left out: a
     * cosmic ray, or a star the median subtraction left behind. The mean's error is the larger of the noise it carries
     * and the frames' scatter over the square root of their number.
     */
    static Magnitude magnitude(int[] frames, Map<Integer, MovingObjectPhotometry.Measurement> object, Calibration calibration, int stars) {
        List<double[]> values = new ArrayList<>();
        for (int frame : frames) {
            var m = object.get(frame);
            Double zp = calibration.zeroPoint().get(frame);
            if (m == null || zp == null || !Double.isFinite(m.flux()) || !(m.fluxError() > 0)) continue;
            if ((m.flags() & ~PhotometryFlags.TRAILED & ~PhotometryFlags.BAD_FLUX) != 0) continue;
            double scale = Math.pow(10, -0.4 * zp);
            values.add(new double[]{m.flux() * scale, m.fluxError() * scale, calibration.zeroPointError().get(frame)});
        }
        if (values.isEmpty() || values.size() * 2 < frames.length) return null;
        if (values.size() >= 3) {
            double median = LightCurve.median(values.stream().mapToDouble(v -> v[0]).toArray());
            double scatter = 1.4826 * LightCurve.median(values.stream().mapToDouble(v -> Math.abs(v[0] - median)).toArray());
            values.removeIf(v -> Math.abs(v[0] - median) > CLIP_SIGMA * Math.max(v[1], scatter));
            if (values.isEmpty() || values.size() * 2 < frames.length) return null;
        }
        int n = values.size();
        double sum = 0, variance = 0, zpVariance = 0;
        for (double[] v : values) { sum += v[0]; variance += v[1] * v[1]; zpVariance += v[2] * v[2]; }
        double flux = sum / n, error = Math.sqrt(variance) / n;
        if (n >= 3) {
            double spread = 0;
            for (double[] v : values) spread += (v[0] - flux) * (v[0] - flux);
            error = Math.max(error, Math.sqrt(spread / (n - 1)) / Math.sqrt(n));
        }
        if (!(flux > 0) || flux / error < MIN_SNR) return null;
        double mag = -2.5 * Math.log10(flux);
        double rms = Math.sqrt(Math.pow(1.0857 * error / flux, 2) + zpVariance / ((double) n * n)
                + SYSTEMATIC_MAG * SYSTEMATIC_MAG + Math.pow(calibration.colourTerm() * COLOUR_SPREAD, 2));
        return new Magnitude(mag, rms, n, stars);
    }

    /**
     * The zero-based frames an observation came from: for a stack ({@code K}), the run of consecutive frames as many as
     * its total exposure holds whose mean midpoint is nearest its own; else the frame of its midpoint. Null when none is
     * within one exposure (two seconds for a single frame).
     */
    static int[] framesOf(MpcObservation o, long[] midpoints, long[] exposures) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < midpoints.length; i++) if (midpoints[i] != Long.MIN_VALUE) order.add(i);
        order.sort(Comparator.comparingLong(i -> midpoints[i]));
        if (order.isEmpty()) return null;
        boolean stack = o.notes() != null && o.notes().contains("K");
        long[] sorted = order.stream().mapToLong(i -> exposures[i]).sorted().toArray();
        long typical = Math.max(1, sorted[sorted.length / 2]);
        int count = stack ? (int) Math.max(1, Math.round(o.exposureMillis() / (double) typical)) : 1;
        if (count > order.size()) return null;
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int start = 0; start + count <= order.size(); start++) {
            double mean = 0;
            for (int k = start; k < start + count; k++) mean += midpoints[order.get(k)];
            mean /= count;
            double distance = Math.abs(mean - o.midpointMillis());
            if (distance < bestDistance) { bestDistance = distance; best = start; }
        }
        double tolerance = stack ? typical : 2000;
        if (best < 0 || bestDistance > tolerance) return null;
        int[] frames = new int[count];
        for (int k = 0; k < count; k++) frames[k] = order.get(best + k);
        return frames;
    }

    /** A steady motion through the observations' pixel positions: {x0, y0, vx, vy per minute, reference time}. */
    static double[] motion(List<MpcObservation> observations) {
        int n = observations.size();
        double t0 = observations.stream().mapToLong(MpcObservation::midpointMillis).average().orElse(0);
        double st = 0, stt = 0, sx = 0, sy = 0, stx = 0, sty = 0;
        for (MpcObservation o : observations) {
            double t = (o.midpointMillis() - t0) / 60000.0;
            st += t; stt += t * t; sx += o.x(); sy += o.y(); stx += t * o.x(); sty += t * o.y();
        }
        double denominator = n * stt - st * st;
        if (n < 2 || !(denominator > 1e-12)) return new double[]{sx / n, sy / n, 0, 0, t0};
        double vx = (n * stx - st * sx) / denominator, vy = (n * sty - st * sy) / denominator;
        return new double[]{(sx - vx * st) / n, (sy - vy * st) / n, vx, vy, t0};
    }

    /** The position {x, y} of a steady motion at a time. */
    static double[] at(double[] motion, long millis) {
        double t = (millis - motion[4]) / 60000.0;
        return new double[]{motion[0] + motion[2] * t, motion[1] + motion[3] * t};
    }
}
