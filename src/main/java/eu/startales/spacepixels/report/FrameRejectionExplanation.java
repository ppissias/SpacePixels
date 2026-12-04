package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import java.util.Locale;

/** Explains the engine's recorded rejection using its measured values and actual applied limits. */
final class FrameRejectionExplanation {
    private FrameRejectionExplanation() { }

    static String details(PipelineTelemetry telemetry, PipelineTelemetry.FrameRejectionStat rejection) {
        String reason = rejection.reason == null ? "" : rejection.reason.toLowerCase(Locale.ROOT);
        if (reason.equals(io.github.ppissias.jtransient.engine.ImageFrame.EXCLUDED_REASON.toLowerCase(Locale.ROOT))) {
            return "Left out by you (the Use column, a frame-check board or 'spacepixels-cli exclude'); "
                    + "it does not count towards the session's quality limits. The file is not changed.";
        }
        if (reason.startsWith("blank or failed registration")) {
            return "Required image coverage: at least 50% of the frame.";
        }
        var frame = telemetry.frameQualityStats.stream()
                .filter(f -> f.frameIndex == rejection.frameIndex).findFirst().orElse(null);
        if (frame == null) return "";
        var limits = telemetry.qualityThresholds;
        boolean available = limits != null && limits.available;
        if (reason.startsWith("star count")) {
            String observed = "Stars detected: " + frame.starCount;
            if (!available || !Double.isFinite(limits.minAllowedStarCount)) return observed + ".";
            double minimum = limits.minAllowedStarCount, median = limits.medianStarCount;
            if (!Double.isFinite(median) || median <= 0) {
                return observed + String.format(Locale.US, "; required minimum: %.1f.", minimum);
            }
            return observed + String.format(Locale.US, ", %.0f%% of the session median (%.0f); required minimum: %.1f, %.0f%% of the median.",
                    100 * frame.starCount / median, median, minimum, 100 * minimum / median);
        }
        if (reason.startsWith("fwhm")) {
            return upperLimit("FWHM", frame.medianFWHM, available ? limits.maxAllowedFwhm : Double.NaN, " px");
        }
        if (reason.startsWith("bright-star eccentricity")) {
            return upperLimit("Bright-star median eccentricity", frame.brightStarMedianEccentricity,
                    available ? limits.maxAllowedBrightStarEccentricity : Double.NaN, "");
        }
        if (reason.startsWith("eccentricity")) {
            return upperLimit("Median eccentricity", frame.medianEccentricity,
                    available ? limits.maxAllowedEccentricity : Double.NaN, "");
        }
        return "";
    }

    private static String upperLimit(String label, double observed, double limit, String unit) {
        if (!Double.isFinite(observed)) return "";
        return String.format(Locale.US, "%s: %.3f%s", label, observed, unit)
                + (Double.isFinite(limit) ? String.format(Locale.US, "; maximum allowed: %.3f%s", limit, unit) : "") + ".";
    }
}
