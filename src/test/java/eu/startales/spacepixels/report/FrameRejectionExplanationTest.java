package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import org.junit.Test;
import static org.junit.Assert.*;

public class FrameRejectionExplanationTest {
    @Test public void lowStarCountUsesTheRejectedFrameAndTheAppliedMinimum() {
        PipelineTelemetry telemetry = new PipelineTelemetry();
        var other = frame(2); other.starCount = 900;
        var rejected = frame(7); rejected.starCount = 120;
        telemetry.frameQualityStats.add(other);
        telemetry.frameQualityStats.add(rejected);
        telemetry.qualityThresholds.available = true;
        telemetry.qualityThresholds.medianStarCount = 300;
        telemetry.qualityThresholds.minAllowedStarCount = 180;
        String details = FrameRejectionExplanation.details(telemetry, rejection(7, "Star count too low (clouds, haze or twilight)"));
        assertEquals("Stars detected: 120, 40% of the session median (300); required minimum: 180.0, 60% of the median.", details);
        assertFalse(details, details.contains("900"));
    }

    @Test public void shapeRejectionsShowTheirOwnMeasurementsAndLimits() {
        PipelineTelemetry t = new PipelineTelemetry();
        var f = frame(0); f.medianFWHM = 4.2; f.medianEccentricity = .72; f.brightStarMedianEccentricity = .81;
        t.frameQualityStats.add(f);
        t.qualityThresholds.available = true;
        t.qualityThresholds.maxAllowedFwhm = 3.5;
        t.qualityThresholds.maxAllowedEccentricity = .65;
        t.qualityThresholds.maxAllowedBrightStarEccentricity = .75;
        assertTrue(FrameRejectionExplanation.details(t, rejection(0, "FWHM spiked (Blurry image)")).contains("4.200 px; maximum allowed: 3.500 px"));
        assertTrue(FrameRejectionExplanation.details(t, rejection(0, "Eccentricity spiked (Tracking error/Wind)")).contains("0.720; maximum allowed: 0.650"));
        assertTrue(FrameRejectionExplanation.details(t, rejection(0, "Bright-star eccentricity spiked (Tracking error/Wind)")).contains("0.810; maximum allowed: 0.750"));
    }

    @Test public void unavailableMeasurementsDoNotInventLimits() {
        PipelineTelemetry t = new PipelineTelemetry();
        var rejection = rejection(0, "Star count too low (clouds, haze or twilight)");
        assertEquals("", FrameRejectionExplanation.details(t, rejection));
        var f = frame(0); f.starCount = 120; t.frameQualityStats.add(f);
        assertEquals("Stars detected: 120.", FrameRejectionExplanation.details(t, rejection));
        assertTrue(FrameRejectionExplanation.details(t, rejection(0, "Blank or failed registration (less than half of the pixels hold image data)")).contains("50%"));
    }

    private static PipelineTelemetry.FrameQualityStat frame(int index) {
        var frame = new PipelineTelemetry.FrameQualityStat(); frame.frameIndex = index; return frame;
    }
    private static PipelineTelemetry.FrameRejectionStat rejection(int index, String reason) {
        var rejection = new PipelineTelemetry.FrameRejectionStat(); rejection.frameIndex = index; rejection.reason = reason; return rejection;
    }
}
