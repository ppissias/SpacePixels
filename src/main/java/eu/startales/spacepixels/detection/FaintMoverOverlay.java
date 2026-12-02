package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.report.FindingCategory;
import io.github.ppissias.jtransient.engine.PipelineResult;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Detached fitted paths for viewers, restricted to the searched frames; retains no pixels or cutouts. */
public final class FaintMoverOverlay {
    /** One unverified path, numbered in engine/report order, with motion in pixels per minute. */
    public record Candidate(String id, double x, double y, double vx, double vy, long referenceTimeMillis) {
        /** Whether this candidate came from the short-trail faint-mover search ({@code FT#}). */
        public boolean trailed() {
            return FindingCategory.fromId(id) == FindingCategory.TRAILED_FAINT_MOVER;
        }

        /** Evaluates the fitted path at an exposure midpoint in UTC milliseconds. */
        public double[] positionAt(long midpoint) {
            double minutes = (midpoint - referenceTimeMillis) / 60000.0;
            return new double[]{x + vx * minutes, y + vy * minutes};
        }
    }

    private final List<Candidate> candidates;
    private final Map<String, Long> midpoints;
    private final int width;
    private final int height;
    private final double starSizePixels;

    /**
     * Owns small immutable copies of fitted paths and searched-frame identities, and the star size the search measured
     * (NaN when unknown).
     */
    FaintMoverOverlay(List<Candidate> candidates, Map<String, Long> midpoints, int width, int height, double starSizePixels) {
        this.candidates = List.copyOf(candidates);
        this.midpoints = Map.copyOf(midpoints);
        this.width = width;
        this.height = height;
        this.starSizePixels = starSizePixels;
    }

    /**
     * The star size (Gaussian FWHM, in pixels) the run's search measured from the frames, or NaN when the search did not
     * run or used its fixed fallback; it sets which search speeds bin pixels.
     */
    public double starSizePixels() { return starSizePixels; }

    /** Returns the candidate display values, without the engine's mutable cutout buffers. */
    public List<Candidate> candidates() { return candidates; }

    /** Returns a searched frame's exposure midpoint, or null for a different session or unsearched frame. */
    public Long midpoint(FitsFileInformation file) {
        return file == null || file.getFilePath() == null || file.getSizeWidth() != width || file.getSizeHeight() != height
                ? null : midpoints.get(new File(file.getFilePath()).getAbsolutePath());
    }

    /** How many candidates of one search kind (point-like or short-trail) this overlay holds. */
    public int count(boolean trailed) {
        return (int) candidates.stream().filter(c -> c.trailed() == trailed).count();
    }

    /** Whether these viewer files include a searched frame and the run found candidates. */
    public boolean coversAnyOf(FitsFileInformation[] files) {
        if (candidates.isEmpty() || files == null) return false;
        for (var file : files) if (midpoint(file) != null) return true;
        return false;
    }

    /** Whether these viewer files include a searched frame and the run found candidates of one search kind. */
    public boolean coversAnyOf(FitsFileInformation[] files, boolean trailed) {
        return count(trailed) > 0 && coversAnyOf(files);
    }

    /** Returns searched exposure midpoints in UTC milliseconds, for drawing the fitted path. */
    public List<Long> times() { return midpoints.values().stream().sorted().toList(); }

    /** Copies a completed run's path values and full file identities; sequence indices refer to the run's input. */
    public static FaintMoverOverlay from(PipelineResult result, FitsFileInformation[] files) {
        var candidates = new ArrayList<Candidate>();
        var times = new LinkedHashMap<String, Long>();
        double starSize = Double.NaN;
        if (files == null) files = new FitsFileInformation[0];
        if (result != null && result.telemetry != null) {
            // The point-like search's candidates (FM#), then the short-trail search's (FT#), each with the frames it searched.
            var searches = new io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry[]{
                    result.telemetry.faintMoverSearchTelemetry, result.telemetry.trailedFaintMoverSearchTelemetry};
            var found = List.of(result.faintMoverCandidates, result.trailedFaintMoverCandidates);
            var categories = new FindingCategory[]{FindingCategory.FAINT_MOVER, FindingCategory.TRAILED_FAINT_MOVER};
            for (int s = 0; s < searches.length; s++) {
                var telemetry = searches[s];
                if (telemetry == null) continue;
                if (Double.isNaN(starSize) && telemetry.fwhmFromStars && telemetry.fwhmPixels > 0) starSize = telemetry.fwhmPixels;
                if (telemetry.skippedReason == null) for (int i : telemetry.searchedFrameIndices) {
                    if (i < 0 || i >= files.length || files[i] == null || files[i].getFilePath() == null) continue;
                    var file = files[i];
                    if (file.getObservationTimestamp() == -1L) continue;
                    times.put(new File(file.getFilePath()).getAbsolutePath(),
                            file.getObservationTimestamp() + Math.max(0, file.getExposureDurationMillis()) / 2);
                }
                for (int i = 0; i < found.get(s).size(); i++) {
                    var c = found.get(s).get(i);
                    candidates.add(new Candidate(categories[s].id(i + 1), c.x, c.y, c.vx, c.vy, c.referenceTimeMillis));
                }
            }
        }
        var first = java.util.Arrays.stream(files).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return new FaintMoverOverlay(candidates, times, first == null ? 0 : first.getSizeWidth(),
                first == null ? 0 : first.getSizeHeight(), starSize);
    }
}
