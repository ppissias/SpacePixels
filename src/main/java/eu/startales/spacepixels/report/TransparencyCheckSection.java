package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The quality-control transparency check in the report: how much starlight each kept frame lost against the session's
 * clearest frames (clouds, haze, dew). One place builds both the {@code transparencyCheck} key of report-data.json and
 * the report panel. The check warns only; no frame is rejected for it.
 */
final class TransparencyCheckSection {
    private TransparencyCheckSection() {
    }

    /** The report-data.json value, or null when quality control did not run the check. Frames are numbered from 1. */
    static Map<String, Object> data(PipelineTelemetry telemetry) {
        if (!shown(telemetry)) {
            return null;
        }
        PipelineTelemetry.TransparencyCheckTelemetry t = telemetry.transparencyCheck;
        var data = new LinkedHashMap<String, Object>();
        data.put("available", t.available);
        if (!t.available) {
            data.put("reason", t.reason);
            return data;
        }
        data.put("referenceStars", t.referenceStars);
        data.put("framesMeasured", t.framesMeasured);
        data.put("lossLimitMagnitudes", finite(t.lossLimitMagnitudes));
        data.put("framesFlagged", t.framesFlagged);
        data.put("largestLossMagnitudes", finite(t.largestLossMagnitudes));
        List<Map<String, Object>> frames = new ArrayList<>();
        for (var f : t.frames) {
            var frame = new LinkedHashMap<String, Object>();
            frame.put("frame", f.frameIndex + 1);
            frame.put("lossMagnitudes", finite(f.lossMagnitudes));
            if (f.tooFewStars) frame.put("tooFewStars", true);
            frame.put("flagged", f.flagged);
            frames.add(frame);
        }
        data.put("frames", frames);
        return data;
    }

    private static Double finite(double value) {
        return Double.isFinite(value) ? value : null;
    }

    /** Whether the report shows the panel: quality control ran the check, measured or not. */
    static boolean shown(PipelineTelemetry telemetry) {
        return telemetry != null && telemetry.transparencyCheck != null
                && (telemetry.transparencyCheck.available || telemetry.transparencyCheck.reason != null);
    }

    /** Whether the check flagged a frame. */
    static boolean flagged(PipelineTelemetry.TransparencyCheckTelemetry t) {
        return t.available && t.framesFlagged > 0;
    }

    /** Writes the panel: the summary, a strip of the frames' losses and, when frames are flagged, the warning. */
    static void write(PrintWriter report, PipelineTelemetry telemetry) {
        if (!shown(telemetry)) {
            return;
        }
        PipelineTelemetry.TransparencyCheckTelemetry t = telemetry.transparencyCheck;
        report.println("<section class='panel' id='transparency-check'>");
        report.println("<h2>Transparency Check</h2>");
        report.println("<p class='section-lede'>How much starlight each kept frame lost against the session's clearest "
                + "frames, from the fluxes of the same stars (clouds, haze, dew). Frames are not rejected for it.</p>");
        if (!t.available) {
            report.println("<div class='astro-note'>Not measured: " + ReportFormat.escapeHtml(t.reason) + ".</div>");
            report.println("</section>");
            return;
        }
        report.printf(Locale.US, "<p>%d frames measured on %d stars. Largest loss: <strong>%s</strong>. Frames more than "
                        + "%.1f mag below the clearest: <strong>%d</strong>.</p>%n",
                t.framesMeasured, t.referenceStars,
                Double.isFinite(t.largestLossMagnitudes) ? String.format(Locale.US, "%.1f mag", t.largestLossMagnitudes) : "&ndash;",
                t.lossLimitMagnitudes, t.framesFlagged);
        writeStrip(report, t);
        if (flagged(t)) {
            List<String> listed = new ArrayList<>();
            for (var f : t.frames) {
                if (!f.flagged) continue;
                listed.add(f.tooFewStars ? String.format(Locale.US, "%d (too few stars)", f.frameIndex + 1)
                        : String.format(Locale.US, "%d (%.1f mag)", f.frameIndex + 1, f.lossMagnitudes));
            }
            report.printf(Locale.US, "<div class='registration-alert'><strong>%d frame%s lost more than %.1f mag of "
                            + "starlight.</strong> Clouds or haze passed during the session. The faint-mover search "
                            + "allows for it, but the other stages treat every frame alike: faint stars and galaxies "
                            + "change brightness between these frames and the others, and can show as detections. "
                            + "Check detections in or next to these frames, or reject the frames if they are many. "
                            + "Frames: %s.</div>%n",
                    t.framesFlagged, t.framesFlagged == 1 ? "" : "s", t.lossLimitMagnitudes, String.join(", ", listed));
        }
        report.println("</section>");
    }

    /** One bar per measured frame, as tall as its loss (up to 3 mag); flagged frames in the alert colour. */
    private static void writeStrip(PrintWriter report, PipelineTelemetry.TransparencyCheckTelemetry t) {
        if (t.frames.isEmpty()) return;
        int n = t.frames.size();
        double bar = Math.max(2, Math.min(12, 720.0 / n));
        int width = (int) Math.ceil(bar * n), height = 60;
        report.printf(Locale.US, "<svg class='transparency-strip' width='%d' height='%d' viewBox='0 0 %d %d' role='img' "
                + "aria-label='Starlight lost by each kept frame, in magnitudes'>%n", width, height + 2, width, height + 2);
        for (int i = 0; i < n; i++) {
            var f = t.frames.get(i);
            double loss = f.tooFewStars ? 3 : Math.max(0, Math.min(3, f.lossMagnitudes));
            double h = Math.max(1, loss / 3 * height);
            String tip = f.tooFewStars ? String.format(Locale.US, "Frame %d: too few stars", f.frameIndex + 1)
                    : String.format(Locale.US, "Frame %d: %.2f mag", f.frameIndex + 1, f.lossMagnitudes);
                report.printf(Locale.US, "<rect x='%.1f' y='%.1f' width='%.1f' height='%.1f' style='fill:%s'><title>%s</title></rect>%n",
                    i * bar, height - h, Math.max(1, bar - 1), h, f.flagged ? "var(--sp-alert)" : "var(--sp-accent)", tip);
        }
        double limit = height - Math.min(3, t.lossLimitMagnitudes) / 3 * height;
        report.printf(Locale.US, "<line x1='0' x2='%d' y1='%.1f' y2='%.1f' stroke='currentColor' stroke-dasharray='3 3' "
                + "opacity='0.5'/>%n", width, limit, limit);
        report.println("</svg>");
        report.printf(Locale.US, "<div class='astro-note'>Starlight lost by each kept frame in time order, from 0 to 3 mag "
                + "or more; dashed: the %.1f mag limit.</div>%n", t.lossLimitMagnitudes);
    }
}
