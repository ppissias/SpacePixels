package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import io.github.ppissias.jtransient.core.SubStackAstrometry;
import nom.tam.fits.Fits;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Measures a faint mover in independent sub-stacks along its fitted path and reduces the centroids to observations
 * (noted K), for the Asteroids &amp; Comets window and the command line alike. The frames are read once, and only a
 * region around the whole path is kept from each.
 */
public final class FaintMoverSubStacks {
    /** Sub-stacks per faint mover. */
    public static final int SUB_STACKS = 3;
    /** Largest cut-out memory, all frames together. */
    public static final long MAX_BYTES = 512L * 1024 * 1024;

    /** Stateless. */
    private FaintMoverSubStacks() { }

    /** The sub-stack measurements and their observations (a measurement the reduction cannot place has none). */
    public record Result(List<SubStackAstrometry.Measurement> measurements, List<MpcObservation> observations) { }

    /** The region around the object's path, {x, y, width, height}, for the report's star width (FWHM). */
    public static int[] region(ReportedObjects.ReportedObject object, double fwhm) {
        int margin = (int) Math.ceil(Math.max(10, 5 * fwhm)) + 4;
        var positions = object.positions();
        int x0 = (int) Math.floor(positions.stream().mapToDouble(ReportedObjects.Position::x).min().orElse(0)) - margin;
        int y0 = (int) Math.floor(positions.stream().mapToDouble(ReportedObjects.Position::y).min().orElse(0)) - margin;
        int width = (int) Math.ceil(positions.stream().mapToDouble(ReportedObjects.Position::x).max().orElse(0)) + margin - x0;
        int height = (int) Math.ceil(positions.stream().mapToDouble(ReportedObjects.Position::y).max().orElse(0)) + margin - y0;
        return new int[]{x0, y0, width, height};
    }

    /** Whether the path's cut-outs fit in {@link #MAX_BYTES}. */
    public static boolean fits(ReportedObjects.ReportedObject object, double fwhm) {
        int[] r = region(object, fwhm);
        return (long) r[2] * r[3] * object.positions().size() * 2 <= MAX_BYTES;
    }

    /** The report's faint-mover star width, or 3 px when it has none. */
    public static double fwhm(ReportedObjects.Report report) {
        return report.faintMoverFwhm() == null ? 3 : report.faintMoverFwhm();
    }

    /**
     * Measures the faint mover (which needs a fitted motion) on the session's frames, on the caller's thread.
     * {@code cancelled} is checked between frames; null is returned when it says stop.
     */
    public static Result measure(ReportedObjects.Report report, ReportedObjects.ReportedObject object, FitsFileInformation[] files,
                                 AstrometricReduction reduction, BooleanSupplier cancelled) throws IOException {
        var motion = object.motion();
        if (motion == null) throw new IOException(object.id() + " has no fitted motion");
        double fwhm = fwhm(report);
        int[] r = region(object, fwhm);
        if (!fits(object, fwhm)) throw new IOException(object.id() + "'s path is too long to stack (" + r[2] + " × " + r[3]
                + " px over " + object.positions().size() + " frames).");
        List<SubStackAstrometry.Cutout> cutouts = new ArrayList<>();
        List<Integer> frameIndexes = new ArrayList<>();
        for (var p : object.positions()) {
            if (cancelled.getAsBoolean()) return null;
            int index = p.frameNumber() - 1;
            FitsFileInformation file = files[index];
            short[][] frame;
            try (Fits fits = new Fits(new File(file.getFilePath()))) {
                Object kernel = FitsInput.getImageHDU(fits).getKernel();
                if (!(kernel instanceof short[][] pixels)) throw new IOException(file.getFileName() + " is not a 16-bit monochrome frame");
                frame = pixels;
            } catch (IOException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
            }
            long midpoint = file.getObservationTimestamp() + Math.max(0, file.getExposureDurationMillis()) / 2;
            cutouts.add(new SubStackAstrometry.Cutout(r[0], r[1], LightCurve.crop(frame, r[0], r[1], r[2], r[3]), midpoint,
                    file.getExposureDurationMillis()));
            frameIndexes.add(index);
        }
        List<SubStackAstrometry.Measurement> stacks = SubStackAstrometry.measure(cutouts, motion.x(), motion.y(),
                motion.referenceMillis(), motion.vxPerMinute(), motion.vyPerMinute(), SUB_STACKS, fwhm);
        List<MpcObservation> observations = new ArrayList<>();
        for (var m : stacks) {
            int nearest = frameIndexes.get((m.firstCutout() + m.lastCutout()) / 2);
            MpcObservation o = reduction.observeStack(nearest, m.midpointMillis(), m.exposureMillis(), m.x(), m.y(), fwhm, m.snr());
            if (o != null) observations.add(o);
        }
        return new Result(stacks, observations);
    }
}
