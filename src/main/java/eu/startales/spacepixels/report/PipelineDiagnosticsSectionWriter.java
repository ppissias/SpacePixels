package eu.startales.spacepixels.report;
import eu.startales.spacepixels.util.SkyMath;
import io.github.ppissias.jtransient.model.Pixel;
import io.github.ppissias.jtransient.model.Track;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.JTransientEngine;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import io.github.ppissias.jtransient.telemetry.TrackerTelemetry;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;
import eu.startales.spacepixels.util.Statistics;

/**
 * Emits the session header, navigation and overview at the top of the report, and the processing
 * diagnostics (quality control, configuration, masks, extraction, linking) collapsed near its end.
 */
final class PipelineDiagnosticsSectionWriter {

    private static final Logger LOGGER = Logger.getLogger(PipelineDiagnosticsSectionWriter.class.getName());
    /** The diagnostics pictures (F19); they show the median stack the detection used. */
    static final String MASTER_STACK = ReportFiles.link(ReportFiles.DIAGNOSTICS, "master_stack.png");
    private static final String MASK_OVERLAY = ReportFiles.link(ReportFiles.DIAGNOSTICS, "master_mask_overlay.png");
    private static final String DRIFT_MAP = ReportFiles.link(ReportFiles.DIAGNOSTICS, "dither_drift_map.png");
    private static final String CORNERS = ReportFiles.link(ReportFiles.DIAGNOSTICS, "dither_corners_sampled.gif");

    private PipelineDiagnosticsSectionWriter() {
    }

    /**
     * Writes the one-line session header under the report title: field, time span, frames, camera and
     * plate-solve status, taken from the FITS headers and the aligned WCS.
     */
    static void writeSessionHeader(PrintWriter report,
                                   DetectionReportContext reportContext,
                                   PipelineTelemetry pipelineTelemetry) {
        List<String> items = new ArrayList<>();
        FitsFileInformation[] files = reportContext.fitsFiles;
        FitsFileInformation first = files != null && files.length > 0 ? files[0] : null;
        int width = first != null ? first.getSizeWidth() : 0;
        int height = first != null ? first.getSizeHeight() : 0;

        WcsCoordinateTransformer transformer = reportContext.astrometryContext.hasAstrometricSolution()
                ? reportContext.astrometryContext.getTransformer() : null;
        if (transformer != null && width > 0 && height > 0) {
            WcsCoordinateTransformer.SkyCoordinate centre = transformer.pixelToSky(width / 2.0, height / 2.0);
            WcsCoordinateTransformer.SkyCoordinate step = transformer.pixelToSky(width / 2.0 + 1.0, height / 2.0);
            double scaleArcsec = SkyMath.separationArcsec(centre.getRaDegrees(), centre.getDecDegrees(), step.getRaDegrees(), step.getDecDegrees());
            String field = WcsCoordinateTransformer.formatRa(centre.getRaDegrees()) + " "
                    + WcsCoordinateTransformer.formatDec(centre.getDecDegrees());
            items.add(headerItem("Field", ReportFormat.escapeHtml(field)
                    + String.format(Locale.US, " &middot; %.1f&deg; &times; %.1f&deg; &middot; %.2f&Prime;/px",
                    width * scaleArcsec / 3600.0, height * scaleArcsec / 3600.0, scaleArcsec)));
        }

        long firstTime = Long.MAX_VALUE;
        long lastTime = Long.MIN_VALUE;
        if (files != null) {
            for (FitsFileInformation file : files) {
                long t = file != null ? file.getObservationTimestamp() : -1L;
                if (t > 0) {
                    firstTime = Math.min(firstTime, t);
                    lastTime = Math.max(lastTime, t + Math.max(0L, file.getExposureDurationMillis()));
                }
            }
        }
        if (firstTime != Long.MAX_VALUE) {
            DateTimeFormatter day = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
            DateTimeFormatter clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);
            long minutes = Math.round((lastTime - firstTime) / 60000.0);
            items.add(headerItem("Session", day.format(Instant.ofEpochMilli(firstTime)) + " &middot; "
                    + clock.format(Instant.ofEpochMilli(firstTime)) + "&ndash;" + clock.format(Instant.ofEpochMilli(lastTime))
                    + " UTC (" + formatDuration(minutes) + ")"));
        }

        if (pipelineTelemetry != null) {
            items.add(headerItem("Frames", pipelineTelemetry.totalFramesKept + " of " + pipelineTelemetry.totalFramesLoaded + " kept"));
        }
        if (first != null) {
            java.util.TreeSet<Long> exposures = new java.util.TreeSet<>();
            java.util.TreeSet<String> filters = new java.util.TreeSet<>();
            boolean missingFilter = false;
            for (FitsFileInformation file : files) {
                if (file == null) continue;
                if (file.getExposureDurationMillis() > 0) exposures.add(file.getExposureDurationMillis());
                String filter = headerValue(file, "FILTER");
                if (filter == null) missingFilter = true; else filters.add(filter);
            }
            if (!exposures.isEmpty()) {
                // Import accepts one exposure time only, so a range here is the camera recording the measured exposure.
                String exposure = formatSeconds(exposures.first() / 1000.0) + (exposures.size() > 1
                        ? "–" + formatSeconds(exposures.last() / 1000.0) : "");
                items.add(headerItem("Exposure", exposure));
            }
            if (!filters.isEmpty()) items.add(headerItem("Filter", ReportFormat.escapeHtml(String.join(", ", filters))
                    + (filters.size() > 1 ? " (mixed filters)" : "") + (missingFilter ? " (some headers missing)" : "")));
            String camera = headerValue(first, "INSTRUME");
            String telescope = headerValue(first, "TELESCOP");
            if (camera != null || telescope != null) {
                String text = camera != null && telescope != null && !camera.equals(telescope)
                        ? ReportFormat.escapeHtml(camera) + " &middot; " + ReportFormat.escapeHtml(telescope)
                        : ReportFormat.escapeHtml(camera != null ? camera : telescope);
                items.add(headerItem("Camera", text));
            }
            if (width > 0 && height > 0) {
                items.add(headerItem("Image", width + " &times; " + height + " px"));
            }
        }
        items.add(headerItem("Astrometry", transformer != null ? "plate-solved" : "not plate-solved (sky lookups off)"));

        report.println("<div class='session-header'>");
        for (String item : items) {
            report.println(item);
        }
        report.println("</div>");
    }

    /** One entry of the sticky section navigation. */
    static final class NavItem {
        final String anchor;
        final String label;
        final String count;
        final boolean muted;

        NavItem(String anchor, String label, String count, boolean muted) {
            this.anchor = anchor;
            this.label = label;
            this.count = count;
            this.muted = muted;
        }
    }

    /** Writes the sticky navigation bar that links every report section, with its count where useful. */
    static void writeNavigation(PrintWriter report, List<NavItem> items) {
        report.println("<nav class='report-nav'><span class='nav-title'>Jump to</span>");
        for (NavItem item : items) {
            report.println("<a href='#" + item.anchor + "'" + (item.muted ? " class='nav-muted'" : "") + ">"
                    + ReportFormat.escapeHtml(item.label)
                    + (item.count != null ? "<span class='nav-count'>" + ReportFormat.escapeHtml(item.count) + "</span>" : "")
                    + "</a>");
        }
        report.println("</nav>");
    }

    /**
     * Writes the results-first overview: what was found (each card jumps to its section) and a compact
     * line of processing figures.
     */
    static void writeOverview(PrintWriter report,
                              DetectionReportContext reportContext,
                              PipelineTelemetry pipelineTelemetry,
                              DetectionReportSummary summary,
                              List<Track> localRescueTracks,
                              FieldDepth fieldDepth,
                              NightEquipment nightEquipment,
                              int commonMotionGroups,
                              eu.startales.spacepixels.report.ReportInclusion inclusion) {
        if (pipelineTelemetry == null) {
            return;
        }
        report.println("<div class='panel' id='overview'>");
        report.println("<h2>Overview</h2>");
        report.println("<p class='section-lede'>What this session found. Click a card to jump to its section.</p>");
        // Categories that found something get a card; empty and switched-off ones share one line.
        List<String> cards = new ArrayList<>();
        List<String> empty = new ArrayList<>();
        addResult(cards, empty, summary.movingTargetCount, "Moving-object tracks", "moving-targets");
        for (FaintMoverFindings findings : reportContext.faintMoverFindings) {
            if (!findings.ran()) continue;
            String label = findings.trailed() ? "Trailed faint mover candidates (experimental)" : "Faint mover candidates (experimental)";
            if (findings.category().included(inclusion)) addResult(cards, empty, findings.candidates().size(), label, findings.sectionId());
            else empty.add(findings.trailed() ? "trailed faint movers (left out of this report)" : "faint movers (left out of this report)");
        }
        addResult(cards, empty, summary.streakTrackCount, "Streak tracks", "streak-tracks");
        addResult(cards, empty, summary.singleStreakCount, "Single-frame streaks", "single-streaks");
        if (!inclusion.anomalies) {
            empty.add("single-frame anomalies (left out of this report)");
        } else {
            addResult(cards, empty, summary.anomalyCount, "Single-frame anomalies", "anomalies");
        }
        if (!inclusion.slowMovers) {
            empty.add("slow movers (left out of this report)");
        } else if (reportContext.config.enableSlowMoverDetection) {
            addResult(cards, empty, summary.slowMoverCandidateCount, "Slow-mover candidates", "slow-movers");
        } else {
            empty.add("slow movers (switched off)");
        }
        if (!inclusion.localRescue) {
            empty.add("local rescue candidates (left out of this report)");
        } else {
            addResult(cards, empty, summary.localRescueCandidateCount, "Local rescue candidates", "local-rescue");
        }
        if (!inclusion.localActivity) {
            empty.add("local activity clusters (left out of this report)");
        } else {
            addResult(cards, empty, summary.localActivityClusterCount, "Local activity clusters", "activity-clusters");
        }
        if (!inclusion.cameraFixed) {
            empty.add("camera-fixed groups (left out of this report)");
        } else if (reportContext.config != null && reportContext.config.enableCameraFixedRejection) {
            addResult(cards, empty, reportContext.cameraFixedGroups.size(), "Camera-fixed groups · hot pixels or dust", "camera-fixed");
        } else {
            empty.add("camera-fixed sources (switched off)");
        }
        if (!inclusion.commonMotion) {
            empty.add("common-motion groups (left out of this report)");
        } else if (reportContext.config != null && reportContext.config.enableCommonMotionRejection) {
            addResult(cards, empty, commonMotionGroups, "Common-motion groups · likely noise", "common-motion");
        } else {
            empty.add("common motion (switched off)");
        }
        PipelineTelemetry.PhotometryTelemetry photometry = pipelineTelemetry.photometryTelemetry;
        if (!inclusion.variableStars) {
            empty.add("variable stars (left out of this report)");
        } else if (!reportContext.config.enableVariableStarDetection) {
            empty.add("variable stars (switched off)");
        } else if (photometry == null) {
            empty.add("variable stars (not run)");
        } else if ("NOT_READY".equals(photometry.verdict)) {
            cards.add(textCard("Not ready", "Variable stars", "variables", false));
        } else if (photometry.highConfidence + photometry.possible == 0) {
            empty.add("variable stars");
        } else {
            String value = photometry.highConfidence + (photometry.possible > 0
                    ? " <span style='color:var(--sp-text-faint); font-size: 1rem;'>+ " + photometry.possible + " possible</span>" : "");
            cards.add(textCard(value, "Variable stars", "variable-candidates", false));
        }
        report.println("<div class='flex-container'>");
        if (cards.isEmpty()) {
            report.println(textCard("&ndash;", "Nothing found", null, false));
        }
        for (String card : cards) {
            report.println(card);
        }
        report.println("</div>");
        if (!empty.isEmpty()) {
            report.println("<div class='astro-note' style='margin-top: -6px; margin-bottom: 14px;'>Nothing found: "
                    + ReportFormat.escapeHtml(String.join(", ", empty)) + ".</div>");
        }
        SessionPictureSectionWriter.write(report, reportContext, localRescueTracks);

        report.println("<div class='flex-container' style='margin-bottom: 4px;'>");
        report.println(compactCard(pipelineTelemetry.totalFramesKept + " <span style='color:var(--sp-text-faint);'>of " + pipelineTelemetry.totalFramesLoaded + "</span>", "Frames kept"));
        report.println(compactCard(String.format(Locale.US, "%.1f s", pipelineTelemetry.processingTimeMs / 1000.0), "Detection time"));
        report.println(compactCard(String.valueOf(pipelineTelemetry.totalRawObjectsExtracted), "Objects extracted"));
        report.println(compactCard(String.valueOf(summary.masterStarCount), "Stars in the master map"));
        if (fieldDepth != null && !fieldDepth.isEmpty()) {
            report.println("<a class='metric-link open-details' href='#field-depth' title='" + fieldDepth.method() + (fieldDepth.fromSignal() ? "" : ". Per frame under Diagnostics") + ".'>"
                    + compactCard(fieldDepth.medianLabel(), "Field depth") + "</a>");
        }
        if (nightEquipment != null && !nightEquipment.isEmpty()) {
            double seeing = nightEquipment.centreSizePx;
            String value = nightEquipment.hasPixelScale() ? String.format(Locale.US, "%.1f&Prime;", seeing * nightEquipment.pixelScale)
                    : String.format(Locale.US, "%.1f px", seeing);
            report.println("<a class='metric-link' href='#night-equipment' title='Median star size near the centre. The night, the setup, the optics and the flats under Night &amp; Equipment.'>"
                    + compactCard(value, "Seeing") + "</a>");
        }
        report.println("</div>");
        SessionPictureSectionWriter.writeDiagnosticsLink(report, pipelineTelemetry.totalFramesKept, pipelineTelemetry.totalFramesLoaded);

        report.println("<div class='astro-note'>" + plural(summary.returnedTrackCount, "track-like detection") + " in total: "
                + plural(summary.singleStreakCount, "single-frame streak") + ", "
                + plural(summary.confirmedLinkedTrackCount, "multi-frame track") + ".</div>");
        if (!reportContext.anomalies.isEmpty()) {
            String split = summary.peakSigmaAnomalyCount + " found by their peak brightness, "
                    + summary.integratedSigmaAnomalyCount + " by their integrated brightness"
                    + (summary.otherAnomalyCount > 0 ? ", " + summary.otherAnomalyCount + " other" : "");
            report.println("<div class='astro-note'>Anomalies: " + split + " (the order used on the anomaly cards and the A# map labels)."
                    + " Pieces on a streak's path, such as a streak crossing a star or a satellite's flash, are part of that streak.</div>");
        }
        if (reportContext.config.enableSlowMoverDetection) {
            report.println("<div class='astro-note'>Local rescue candidates are short motions found among the detections the tracker left over. "
                    + "Activity clusters only mark places where leftovers repeat; they do not collect every leftover. "
                    + "Camera-fixed and common-motion groups are folded under Likely Artifacts near the end. "
                    + "Anything still left is in the unclassified inspector.</div>");
        } else {
            report.println("<div class='astro-note'>Slow-mover analysis was switched off for this session.</div>");
        }
        report.println("</div>");

        if (summary.tooFewFrames) {
            report.println("<div class='panel'>");
            report.println("<h2>Too Few Frames After Quality Control</h2>");
            int kept = pipelineTelemetry.totalFramesKept;
            report.println("<p>Only <strong>" + kept + "</strong> " + (kept == 1 ? "frame" : "frames") + " remained after quality control. The detection needs at least <strong>" + JTransientEngine.MIN_KEPT_FRAMES + "</strong> before it builds the stacks, links tracks, looks for slow movers and measures variable stars, so it stopped after quality control.</p>");
            report.println("<div class='astro-note'>The quality-control tables under Diagnostics show which frames were rejected and why.</div>");
            report.println("</div>");
        }
    }

    /**
     * Writes the processing diagnostics (astrometry, quality control, configuration, masks, extraction and
     * linking) as one group near the end of the report. It starts expanded.
     */
    static void writeDiagnostics(PrintWriter report,
                                 DetectionReportContext reportContext,
                                 PipelineTelemetry pipelineTelemetry,
                                 TrackerTelemetry linkerTelemetry,
                                 DetectionReportSummary summary,
                                 FieldDepth fieldDepth) throws IOException {
        report.println("<details class='report-group' id='diagnostics'>");
        report.println("<summary>Diagnostics<span class='summary-note'>Stage timings, astrometry, frame quality control, configuration, star mask, extraction and track linking.</span></summary>");
        if (pipelineTelemetry != null) {
            writeStageTimings(report, pipelineTelemetry);
            writeAstrometricContext(report, reportContext);
            writeFrameQualityStatistics(report, pipelineTelemetry);
            writeFieldDepth(report, fieldDepth);
            writeRejectedFrames(report, pipelineTelemetry);
            writePipelineConfiguration(report, reportContext);
            writeMasterShieldDiagnostics(report, reportContext, summary);
            writeExtractionStatistics(report, pipelineTelemetry);
            writeStationaryStarPurification(report, pipelineTelemetry, linkerTelemetry);
        }
        if (linkerTelemetry != null) {
            writeTrackLinkingDiagnostics(report, linkerTelemetry, summary);
        }
        report.println("</details>");
    }

    /** Major engine phases are disjoint; the faint-fragment row is included in tracking. */
    static void writeStageTimings(PrintWriter report, PipelineTelemetry telemetry) {
        if (telemetry == null || telemetry.stageTimeMs.isEmpty()) {
            return;
        }
        report.println("<h3 id='detection-timings'>Detection Stage Timings</h3>");
        report.printf(Locale.US, "<p class='astro-note'>Engine elapsed time: <strong>%.3f s</strong>. "
                + "Major steps do not overlap. Parallel processing is measured as elapsed time, not the sum of worker times. "
                + "Disabled steps are omitted. Input image loading and report generation are outside this total.</p>%n",
                telemetry.processingTimeMs / 1000.0);
        report.println("<table><thead><tr><th>Detection step</th><th>Elapsed time</th><th>Share of engine time</th></tr></thead><tbody>");
        for (java.util.Map.Entry<PipelineTelemetry.Stage, Long> stage : telemetry.stageTimeMs.entrySet()) {
            writeTimingRow(report, stage.getKey().getLabel(), stage.getValue(), telemetry.processingTimeMs, false);
            if (stage.getKey() == PipelineTelemetry.Stage.TRACKING && telemetry.trackerTelemetry != null
                    && telemetry.trackerTelemetry.faintStreakFragmentTimeMs >= 0) {
                writeTimingRow(report, "Faint streak fragment assembly (included in tracking)",
                        telemetry.trackerTelemetry.faintStreakFragmentTimeMs, telemetry.processingTimeMs, true);
            }
        }
        report.println("</tbody></table>");
        writeFaintStreakSearch(report, telemetry.faintStreakSearchTelemetry);
    }

    /**
     * What the faint-streak search did: its smoothing width and the counts of its streak-shaped objects through each
     * step. Nothing when the search was off. The counts follow one population; the track counts describe the result.
     */
    static void writeFaintStreakSearch(PrintWriter report, io.github.ppissias.jtransient.telemetry.FaintStreakSearchTelemetry f) {
        if (f == null) {
            return;
        }
        report.println("<h3 id='faint-streak-search'>Faint Streak Search</h3>");
        report.printf(Locale.US, "<p class='astro-note'>Every kept frame was searched a second time, on a copy smoothed with a "
                        + "Gaussian of sigma %.2f px (%s). Only streak-shaped objects count. Their measurements, including peak "
                        + "sigma, are made on the smoothed frame. Normal streaks keep their tracks; the search's streaks can only "
                        + "extend or join them or form new ones.</p>%n", f.smoothingSigma,
                f.widthFromStars ? "from the star size of " + f.widthFrames + " frames" : "no star size was measured, so a fixed width");
        report.println("<table><thead><tr><th>Step</th><th>Objects</th></tr></thead><tbody>");
        String[][] rows = {
                {"Streak-shaped objects on the smoothed frames", String.valueOf(f.extractedStreaks)},
                {"Removed by the star mask of the smoothed median stack", String.valueOf(f.removedByStarMask)},
                {"Dropped as the same piece of trail as a normal streak", String.valueOf(f.duplicatesOfNormalStreaks)},
                {"Linked", String.valueOf(f.linkedCandidates)},
                {"In streak tracks or single-frame streaks", String.valueOf(f.detectionsInTracks)},
                {"Discarded (in no streak; no other result receives them)", String.valueOf(f.discarded)},
                {"Single-frame candidates rejected as double-star shapes", String.valueOf(f.rejectedBinaryStarShape)},
                {"Streak findings with faint-search detections (found only by the search)",
                        f.tracksWithFaintDetections + " (" + f.faintOnlyTracks + ")"},
                {"Anomalies that joined such a streak", String.valueOf(f.anomaliesJoined)},
        };
        for (String[] row : rows) {
            report.printf("<tr><td>%s</td><td>%s</td></tr>%n", ReportFormat.escapeHtml(row[0]), row[1]);
        }
        report.println("</tbody></table>");
    }

    private static void writeTimingRow(PrintWriter report, String label, long elapsedMs, long totalMs, boolean substep) {
        String share = totalMs > 0 ? String.format(Locale.US, "%.1f%%", 100.0 * elapsedMs / totalMs) : "&ndash;";
        report.printf(Locale.US, "<tr><td%s>%s</td><td>%.3f s</td><td>%s</td></tr>%n",
                substep ? " style='padding-left:28px;'" : "", ReportFormat.escapeHtml(label),
                elapsedMs / 1000.0, share);
    }

    private static void addResult(List<String> cards, List<String> empty, int count, String label, String anchor) {
        if (count > 0) {
            cards.add(textCard(String.valueOf(count), label, anchor, false));
        } else {
            empty.add(label.toLowerCase(Locale.ROOT));
        }
    }

    private static String textCard(String value, String label, String anchor, boolean quiet) {
        String box = "<div class='metric-box" + (quiet ? " quiet" : "") + "'><span class='metric-value'>" + value
                + "</span><span class='metric-label'>" + ReportFormat.escapeHtml(label) + "</span></div>";
        return anchor != null ? "<a class='metric-link' href='#" + anchor + "'>" + box + "</a>" : box;
    }

    private static String compactCard(String value, String label) {
        return "<div class='metric-box compact'><span class='metric-value'>" + value + "</span><span class='metric-label'>"
                + ReportFormat.escapeHtml(label) + "</span></div>";
    }

    private static String headerItem(String label, String valueHtml) {
        return "<span class='item'><span class='label'>" + label + "</span><b>" + valueHtml + "</b></span>";
    }

    /** A FITS header string value without quotes and padding, or null when absent or blank. */
    private static String headerValue(FitsFileInformation file, String key) {
        String value = file.getFitsHeader().get(key);
        if (value == null) {
            return null;
        }
        value = value.trim();
        if (value.startsWith("'")) {
            value = value.substring(1);
        }
        int quote = value.indexOf('\'');
        if (quote >= 0) {
            value = value.substring(0, quote);
        }
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    static String plural(int count, String noun) {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    private static String formatDuration(long minutes) {
        return minutes < 60 ? minutes + " min" : String.format(Locale.US, "%d h %02d min", minutes / 60, minutes % 60);
    }

    private static String formatSeconds(double seconds) {
        return Math.abs(seconds - Math.rint(seconds)) < 1e-6
                ? String.format(Locale.US, "%.0f s", seconds)
                : String.format(Locale.US, "%.1f s", seconds);
    }

    private static void writeAstrometricContext(PrintWriter report, DetectionReportContext reportContext) {
        report.println("<div class='panel'>");
        report.println("<h2>Astrometric Context</h2>");
        if (reportContext.astrometryContext.hasAstrometricSolution()) {
            report.println("<div class='flex-container'>");
            report.println("<div class='metric-box'><span class='metric-value'>Available</span><span class='metric-label'>Aligned WCS</span></div>");
            report.println("<div class='metric-box'><span class='metric-value'>" + ReportFormat.escapeHtml(ReportFormat.formatUtcTimestamp(reportContext.astrometryContext.getSessionMidpointTimestampMillis())) + "</span><span class='metric-label'>Session Midpoint (UTC)</span></div>");
            String observerMetric = reportContext.astrometryContext.hasSkybotObserverCode()
                    ? ReportFormat.escapeHtml(reportContext.astrometryContext.getSkybotObserverCode())
                    : "Geocentre";
            report.println("<div class='metric-box'><span class='metric-value'>" + observerMetric + "</span><span class='metric-label'>Observer for SkyBoT</span></div>");
            report.println("</div>");
            report.println("<div class='astro-note'>WCS source: " + reportContext.astrometryContext.getWcsSummary() + ".");
            if (reportContext.astrometryContext.hasSkybotObserverCode()) {
                report.println("<br>SkyBoT observer code source: " + ReportFormat.escapeHtml(reportContext.astrometryContext.getSkybotObserverSource()) + ".");
            } else {
                report.println("<br>No IAU observatory code configured. SkyBoT links will use geocenter (500).");
            }
            if (reportContext.astrometryContext.getObserverSiteSourceLabel() != null) {
                report.println("<br>Known site coordinates source: " + ReportFormat.escapeHtml(reportContext.astrometryContext.getObserverSiteSourceLabel()) + ".");
            } else {
                report.println("<br>No observer site coordinates found.");
            }
            report.println("</div>");
        } else {
            report.println("<p>No reusable WCS solution was found in the aligned set. Sky-coordinate report links are disabled for this session.</p>");
        }
        report.println("</div>");
    }

    /** The depth of every kept frame, as a chart: a frame that goes clearly less deep had clouds, haze or a bright sky. */
    private static void writeFieldDepth(PrintWriter report, FieldDepth fieldDepth) {
        if (fieldDepth == null || fieldDepth.isEmpty()) {
            return;
        }
        double median = fieldDepth.median();
        List<FieldDepth.Frame> measured = new ArrayList<>();
        for (FieldDepth.Frame frame : fieldDepth.frames) {
            if (!Double.isNaN(frame.depth)) {
                measured.add(frame);
            }
        }
        double lowest = median;
        double highest = median;
        List<String> shallow = new ArrayList<>();
        for (FieldDepth.Frame frame : measured) {
            lowest = Math.min(lowest, frame.depth);
            highest = Math.max(highest, frame.depth);
            if (frame.depth < median - 0.5) {
                shallow.add(String.valueOf(frame.index + 1));
            }
        }
        report.println("<div class='panel compact-diagnostics-panel' id='field-depth'>");
        report.println("<h2>Quality Control: Field Depth</h2>");
        if (fieldDepth.fromSignal()) {
            report.println("<p class='compact-note'>" + String.format(Locale.US, "The frames reach <strong>%s</strong>: the Gaia G at which a star "
                    + "stands 5 sigma above the sky, measured on the catalogue's stars in a kept frame. The usual measure, the share of Gaia stars "
                    + "the detection finds in small patches of the field, could not be made here: %s. It is a measure of the frames, not of "
                    + "this run's detection settings, and it is not followed frame by frame.", fieldDepth.medianLabel(),
                    fieldDepth.patchCount == 0 ? "the patches hold too few faint Gaia stars (a small field)"
                            : "the frames go deeper than the patches' faintest stars") + "</p>");
            report.println("</div>");
            return;
        }
        report.println("<p class='compact-note'>" + String.format(Locale.US,
                "How faint the stars are that the detection finds, with the settings of this run: the Gaia G magnitude at which the share of "
                        + "Gaia stars found falls to half of the share among the brighter stars, in small patches of the field (%.0f&prime; each) away from large galaxies and nebulae. Median frame: <strong>%s</strong>%s. ",
                fieldDepth.patchArcmin, fieldDepth.medianLabel(), measured.size() > 1 ? String.format(Locale.US, " (frames from %.1f to %.1f; sample limits are marked on hover)", lowest, highest) : "")
                + (shallow.isEmpty() ? "No frame goes clearly less deep than the others."
                : "Frame" + (shallow.size() == 1 ? " " : "s ") + String.join(", ", shallow) + " go" + (shallow.size() == 1 ? "es" : "")
                + " more than half a magnitude less deep: clouds, haze, a bright sky or poor focus.")
                + " Gaia G is close to a clear or luminance filter; other filters see different stars.</p>");
        report.println(depthChart(measured, median, fieldDepth.sampleLimit));
        report.println("</div>");
    }

    /** A small SVG chart of the depth per frame, with the median as a dashed line. */
    static String depthChart(List<FieldDepth.Frame> frames, double median, double sampleLimit) {
        int width = 760;
        int height = 180;
        int left = 46;
        int right = 12;
        int top = 12;
        int bottom = 28;
        double min = median;
        double max = median;
        for (FieldDepth.Frame frame : frames) {
            min = Math.min(min, frame.depth);
            max = Math.max(max, frame.depth);
        }
        min = Math.floor((min - 0.3) * 2) / 2;
        max = Math.ceil((max + 0.3) * 2) / 2;
        int count = frames.size();
        StringBuilder svg = new StringBuilder("<svg class='sp-chart' viewBox='0 0 " + width + " " + height + "' style='max-width:" + width
                + "px; width:100%; background:var(--sp-inset); border:1px solid var(--sp-border-strong); border-radius:4px;' font-family='Segoe UI, sans-serif' font-size='11'>");
        for (double mag = min; mag <= max + 1e-9; mag += 0.5) {
            // Fainter (deeper) at the top.
            double y = top + (max - mag) / (max - min) * (height - top - bottom);
            svg.append(String.format(Locale.US, "<line x1='%d' y1='%.1f' x2='%d' y2='%.1f' stroke='#444'/><text x='%d' y='%.1f' fill='#999' text-anchor='end'>%.1f</text>",
                    left, y, width - right, y, left - 6, y + 4, mag));
        }
        double medianY = top + (max - median) / (max - min) * (height - top - bottom);
        svg.append(String.format(Locale.US, "<line x1='%d' y1='%.1f' x2='%d' y2='%.1f' stroke='#8fc3ff' stroke-dasharray='5 4'/>", left, medianY, width - right, medianY));
        StringBuilder points = new StringBuilder();
        for (int i = 0; i < count; i++) {
            FieldDepth.Frame frame = frames.get(i);
            double x = left + (count == 1 ? 0.5 : i / (double) (count - 1)) * (width - left - right);
            double y = top + (max - frame.depth) / (max - min) * (height - top - bottom);
            points.append(String.format(Locale.US, "%.1f,%.1f ", x, y));
            svg.append(String.format(Locale.US, "<circle cx='%.1f' cy='%.1f' r='3' fill='%s'><title>Frame %d (%s): G %.2f%s</title></circle>",
                    x, y, frame.depth < median - 0.5 ? "#ff8a65" : "#4da6ff", frame.index + 1, escapeForSvg(frame.fileName), frame.depth,
                    frame.deeperThanSample ? String.format(Locale.US, " or deeper (the stars fetched end at %.1f)", sampleLimit) : ""));
        }
        svg.append("<polyline points='").append(points.toString().trim()).append("' fill='none' stroke='#4da6ff' stroke-width='1.5'/>");
        svg.append(String.format(Locale.US, "<text x='%d' y='%d' fill='#999'>Frame →</text><text x='%d' y='%d' fill='#999' text-anchor='end'>Gaia G (deeper is higher)</text>",
                left, height - 8, width - right, height - 8));
        return svg.append("</svg>").toString();
    }

    private static String escapeForSvg(String text) {
        return ReportFormat.escapeHtml(text == null ? "" : text);
    }

    private static void writeFrameQualityStatistics(PrintWriter report, PipelineTelemetry pipelineTelemetry) {
        if (pipelineTelemetry.frameQualityStats.isEmpty()) {
            return;
        }

        report.println("<div class='panel compact-diagnostics-panel'>");
        report.println("<h2>Quality Control: Frame Quality Statistics</h2>");
        report.println("<p class='compact-note'>Per-frame quality measurements and the session limits a frame had to meet. Bright-star eccentricity shows <code>n/a</code> when too few bright stars qualified in that frame."
                + (Double.isFinite(pipelineTelemetry.qualityAreaFraction) ? String.format(Locale.US,
                " The sky and the stars are measured where every registered frame has image data (%.1f %% of the frame), so frames with more registration fill are not penalised.",
                100 * pipelineTelemetry.qualityAreaFraction) : "")
                + (pipelineTelemetry.qualityThresholds.available ? "" : " No session limits could be derived for this run.") + "</p>");
        report.println("<div class='compact-threshold-grid'>");
        report.println("<div class='config-item'><span>Median Star Count</span><span class='val'>" + (Double.isFinite(pipelineTelemetry.qualityThresholds.medianStarCount) ? String.valueOf(Math.round(pipelineTelemetry.qualityThresholds.medianStarCount)) : "n/a") + "</span></div>");
        report.println("<div class='config-item'><span>Min Allowed Star Count</span><span class='val'>" + (Double.isFinite(pipelineTelemetry.qualityThresholds.minAllowedStarCount) ? String.valueOf((long) Math.ceil(pipelineTelemetry.qualityThresholds.minAllowedStarCount)) : "n/a") + "</span></div>");
        report.println("<div class='config-item'><span>Max Allowed FWHM</span><span class='val'>" + ReportFormat.formatOptionalMetric(pipelineTelemetry.qualityThresholds.maxAllowedFwhm) + "</span></div>");
        report.println("<div class='config-item'><span>Max Allowed Eccentricity</span><span class='val'>" + ReportFormat.formatOptionalMetric(pipelineTelemetry.qualityThresholds.maxAllowedEccentricity) + "</span></div>");
        report.println("<div class='config-item'><span>Max Bright-Star Eccentricity</span><span class='val'>" + ReportFormat.formatOptionalMetric(pipelineTelemetry.qualityThresholds.maxAllowedBrightStarEccentricity) + "</span></div>");
        report.println("<div class='config-item'><span>Uneven Sky Above</span><span class='val'>" + ReportFormat.formatOptionalMetric(pipelineTelemetry.qualityThresholds.skyStructureLimit) + "</span></div>");
        report.println("</div>");
        report.println("<p class='compact-note'>Sky structure: how far a frame's smooth sky departs from the session's typical sky, in noise units. A glow, haze or banding only that frame has raises it; above the limit the frame is flagged as having an uneven sky. A flag only: no frame is rejected for it.</p>");
        report.println("<div class='scroll-box compact-table-box'>");
        report.println("<table><thead><tr><th>Frame</th><th>Filename</th><th>Bg Median</th><th>Bg Sigma</th><th>Median FWHM</th><th>Median Ecc</th><th>Bright-Star Median Ecc</th><th>Stars</th><th>Shape Stars</th><th>Bright Shape Stars</th><th>FWHM Stars</th><th>Sky Structure</th><th>Status</th><th>Rejection Reason</th></tr></thead><tbody>");
        for (PipelineTelemetry.FrameQualityStat stat : pipelineTelemetry.frameQualityStats) {
            String statusLabel = stat.excluded ? "Excluded" : stat.rejected ? "Rejected" : "Kept";
            String rejectionReason = (stat.rejectionReason == null || stat.rejectionReason.isBlank()) ? "-" : ReportFormat.escapeHtml(stat.rejectionReason);
            report.println("<tr><td>" + (stat.frameIndex + 1) + "</td>");
            report.println("<td>" + ReportFormat.escapeHtml(stat.filename) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(stat.backgroundMedian) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(stat.backgroundNoise) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(stat.medianFWHM) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(stat.medianEccentricity) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(stat.brightStarMedianEccentricity) + "</td>");
            report.println("<td>" + stat.starCount + "</td>");
            report.println("<td>" + stat.usableShapeStarCount + "</td>");
            report.println("<td>" + stat.brightStarShapeStarCount + "</td>");
            report.println("<td>" + stat.fwhmStarCount + "</td>");
            report.println("<td" + (stat.unevenSky ? " class='alert'" : "") + ">" + ReportFormat.formatOptionalMetric(stat.skyStructure)
                    + (stat.unevenSky ? " uneven" : "") + "</td>");
            report.println("<td" + (stat.rejected ? " class='alert'" : "") + ">" + statusLabel + "</td>");
            report.println("<td" + (stat.rejected ? " class='alert'" : "") + ">" + rejectionReason + "</td></tr>");
        }
        report.println("</tbody></table>");
        report.println("</div>");
        report.println("</div>");
    }

    private static void writeRejectedFrames(PrintWriter report, PipelineTelemetry pipelineTelemetry) {
        if (pipelineTelemetry.rejectedFrames.isEmpty()) {
            return;
        }

        report.println("<div class='panel compact-diagnostics-panel'>");
        report.println("<h2>Quality Control: Rejected Frames</h2>");
        report.println("<p class='compact-note'>Each reason includes the measured value and the rejection limit applied in this run, where available. "
                + "Limits come from the engine's robust session statistics, rather than an arithmetic mean.</p>");
        report.println("<div class='scroll-box compact-table-box'>");
        report.println("<table><thead><tr><th>Frame</th><th>Filename</th><th>Median Ecc</th><th>Bright-Star Median Ecc</th><th>Bright Shape Stars</th><th>Rejection Reason</th></tr></thead><tbody>");
        for (PipelineTelemetry.FrameRejectionStat rej : pipelineTelemetry.rejectedFrames) {
            report.println("<tr><td>" + (rej.frameIndex + 1) + "</td>");
            report.println("<td>" + ReportFormat.escapeHtml(rej.filename) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(rej.medianEccentricity) + "</td>");
            report.println("<td>" + ReportFormat.formatOptionalMetric(rej.brightStarMedianEccentricity) + "</td>");
            report.println("<td>" + rej.brightStarShapeStarCount + "</td>");
            String details = FrameRejectionExplanation.details(pipelineTelemetry, rej);
            report.println("<td class='alert rejection-reason'>" + ReportFormat.escapeHtml(rej.reason)
                    + (details.isEmpty() ? "" : "<small>" + ReportFormat.escapeHtml(details) + "</small>") + "</td></tr>");
        }
        report.println("</tbody></table>");
        report.println("</div>");
        report.println("</div>");
    }

    /**
     * Writes the run's profile as {@code detection_config.json} in the report folder, for full and data-only exports;
     * a failure is logged and leaves the rest of the export intact. Does nothing without a configuration.
     */
    static void writeConfigurationFile(DetectionReportContext reportContext) {
        if (reportContext.config == null) {
            return;
        }
        File jsonConfigFile = new File(reportContext.exportDir, "detection_config.json");
        try (FileWriter writer = new FileWriter(jsonConfigFile)) {
            SpacePixelsDetectionProfileIO.write(
                    writer,
                    reportContext.config,
                    reportContext.autoTuneMaxCandidateFrames(), reportContext.settings.getVariableStarReportOptions());
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to write config JSON", e);
        }
    }

    private static void writePipelineConfiguration(PrintWriter report, DetectionReportContext reportContext) {
        if (reportContext.config == null) {
            return;
        }

        writeConfigurationFile(reportContext);

        report.println("<div class='panel'>");
        report.println("<h2>Pipeline Configuration</h2>");
        report.println("<p style='font-size: 0.8125rem; color: var(--sp-text-faint); margin-top: -10px;'>Every detection parameter used in this session, as stored in the profile file. <a href='detection_config.json' target='_blank' style='color: var(--sp-accent); text-decoration: none;'>[View / Download JSON Profile]</a></p>");
        // Values that differ from the built-in defaults come first and are highlighted.
        DetectionConfig defaults = new DetectionConfig();
        List<String> changed = new ArrayList<>();
        List<String> unchanged = new ArrayList<>();
        for (Field field : reportContext.config.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(reportContext.config);
                Object defaultValue = field.get(defaults);
                boolean differs = !java.util.Objects.equals(value, defaultValue);
                String item = "<div class='config-item'" + (differs ? " style='border-left-color:var(--sp-finding-s);' title='Default: "
                        + ReportFormat.escapeHtml(String.valueOf(defaultValue)) + "'" : "") + "><span>" + field.getName()
                        + "</span> <span class='val'" + (differs ? " style='color:var(--sp-warning);'" : "") + ">" + ReportFormat.escapeHtml(String.valueOf(value)) + "</span></div>";
                (differs ? changed : unchanged).add(item);
            } catch (IllegalAccessException e) {
                // Silently ignore fields that cannot be accessed
            }
        }
        report.println("<p class='compact-note'>" + changed.size() + (changed.size() == 1 ? " value differs" : " values differ")
                + " from the built-in defaults (orange, listed first; hover for the default).</p>");
        report.println("<div class='scroll-box' style='padding: 10px;'><div class='config-grid'>");
        for (String item : changed) {
            report.println(item);
        }
        for (String item : unchanged) {
            report.println(item);
        }
        report.println("</div></div></div>");
    }

    private static void writeMasterShieldDiagnostics(PrintWriter report,
                                                     DetectionReportContext reportContext,
                                                     DetectionReportSummary summary) throws IOException {
        boolean hasMasterShieldDiagnostics = reportContext.masterStackData != null && reportContext.masterVetoMask != null;

        report.println("<div class='panel'>");
        report.println("<h2>Star Mask</h2>");
        report.println("<p style='color: var(--sp-text-muted); font-size: 0.875rem; margin-top: -10px; margin-bottom: 15px;'>");
        report.println("The median stack (left) and the star mask built from it, in red (right): every object of the median stack, grown by the allowed star jitter of <strong>" + reportContext.config.maxStarJitter + "</strong> pixels. " +
                "A detection that overlaps this mask too much is treated as a star and removed before tracking. " +
                "The maximum allowed overlap fraction is currently set to <strong>" + reportContext.config.maxMaskOverlapFraction + "</strong> (" + (int) (reportContext.config.maxMaskOverlapFraction * 100) + "%).</p>");
        report.println("<div class='flex-container' style='margin-bottom: 15px;'>");
        report.println("<div class='metric-box'><span class='metric-value'>" + summary.masterMapObjectCount + "</span><span class='metric-label'>Objects in the star mask</span></div>");
        report.println("</div>");
        if (hasMasterShieldDiagnostics) {
            BufferedImage masterImg = TrackVisualizationRenderer.createDisplayImage(reportContext.masterStackData, reportContext.settings);
            TrackVisualizationRenderer.saveLosslessPng(masterImg, reportContext.file(MASTER_STACK));

            BufferedImage masterMaskImg = ReportMaps.createMasterMaskOverlay(reportContext.masterStackData, reportContext.masterVetoMask);
            TrackVisualizationRenderer.saveLosslessPng(masterMaskImg, reportContext.file(MASK_OVERLAY));

            report.println("<div class='image-container'>");
            report.println("<div><a href='" + MASTER_STACK + "' target='_blank'><img loading='lazy' decoding='async' src='" + MASTER_STACK + "' style='max-width: 400px;' alt='Master Stack' /></a><br/><center><small>Median stack</small></center></div>");
            report.println("<div><a href='" + MASK_OVERLAY + "' target='_blank'><img loading='lazy' decoding='async' src='" + MASK_OVERLAY + "' style='max-width: 400px;' alt='Mask Overlay' /></a><br/><center><small>Star mask (red)</small></center></div>");
            report.println("</div>");
        } else {
            report.println("<div class='astro-note'>Preview images were not produced for this run, so the master shield and veto-mask links are omitted.</div>");
        }
        report.println("</div>");
    }

    static boolean hasDrift(DetectionReportContext reportContext, List<Pixel> driftPoints) {
        if (reportContext == null || reportContext.rawFrames == null || reportContext.rawFrames.isEmpty()
                || driftPoints == null || driftPoints.isEmpty()) {
            return false;
        }
        Pixel firstPoint = driftPoints.get(0);
        for (Pixel point : driftPoints) {
            if (point.x != firstPoint.x || point.y != firstPoint.y) {
                return true;
            }
        }
        return false;
    }

    static void writeDriftDiagnostics(PrintWriter report,
                                      DetectionReportContext reportContext,
                                      List<Pixel> driftPoints,
                                      List<Integer> excludedFrames) throws IOException {
        if (!hasDrift(reportContext, driftPoints)) {
            return;
        }

        List<BufferedImage> cornerFrames = new ArrayList<>();
        List<Integer> sampledCornerIndices = DetectionReportGenerator.getRepresentativeSequence(
                reportContext.rawFrames.size(),
                new HashSet<>(),
                15);

        for (int idx : sampledCornerIndices) {
            cornerFrames.add(ReportMaps.createFourCornerMosaic(reportContext.rawFrames.get(idx), 150, reportContext.settings));
        }

        BufferedImage driftImg = ReportMaps.createDriftMap(driftPoints, 300);
        TrackVisualizationRenderer.saveLosslessPng(driftImg, reportContext.file(DRIFT_MAP));

        GifSequenceWriter.saveAnimatedGif(cornerFrames, reportContext.file(CORNERS), reportContext.settings.getGifBlinkSpeedMs(), reportContext.animations);

        report.println("<section class='panel' id='dither-drift'>");
        report.println("<h2>Dither & Sensor Drift Diagnostics</h2>");
        report.println("<p class='section-lede'>");
        report.println("Shows how the image frame drifted across the session. Sensor dust or hot pixels move exactly along this trajectory, potentially creating false moving targets.</p>");
        if (!reportContext.dataAreaText.isEmpty()) {
            report.println("<div class='astro-note'>" + ReportFormat.escapeHtml(reportContext.dataAreaText)
                    + " The Overview picture and the detection map outline it in blue.</div>");
        }
        if (excludedFrames != null && !excludedFrames.isEmpty()) {
            StringBuilder frames = new StringBuilder();
            for (Integer index : excludedFrames) {
                frames.append(frames.length() == 0 ? "" : ", ").append(index + 1);
            }
            report.println("<div class='astro-note'>Left out of the drift analysis as blank or failed registrations (less than half of the pixels hold image data): frame "
                    + ReportFormat.escapeHtml(frames.toString()) + ".</div>");
        }
        report.println("<div class='image-container'>");
        report.println("<div><a href='" + DRIFT_MAP + "' target='_blank'><img loading='lazy' decoding='async' src='" + DRIFT_MAP + "' style='max-width: 300px;' alt='Drift Trajectory' /></a><br/><center><small>Drift Trajectory Map (Blue = Start, Red = End)</small></center></div>");
        report.println("<div><a href='" + CORNERS + "' target='_blank'><img loading='lazy' decoding='async' src='" + CORNERS + "' style='max-width: 300px;' alt='Corners Sampled Time-Lapse' /></a><br/><center><small>4-Corners Sampled Time-Lapse</small></center></div>");
        report.println("<div style='min-width: 200px; flex-grow: 1;'><div class='scroll-box' style='max-height: 325px; border-color: var(--sp-border-subtle); padding: 10px;'>");
        report.println("<div class='config-grid' style='grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));'>");
        for (int i = 0; i < driftPoints.size(); i++) {
            Pixel point = driftPoints.get(i);
            report.println("<div class='config-item'><span style='color: var(--sp-text-soft);'>Frame " + (point.value + 1) + "</span> <span class='val'>" + ReportFormat.escapeHtml(ReportFormat.formatPixelCoordinateOnly(point.x, point.y)) + "</span></div>");
        }
        report.println("</div></div></div>");
        report.println("</div>");
        report.println("</section>");
    }

    private static void writeExtractionStatistics(PrintWriter report, PipelineTelemetry pipelineTelemetry) {
        report.println("<div class='panel compact-diagnostics-panel'>");
        report.println("<h2>Frame Extraction Statistics</h2>");
        report.println("<p class='compact-note'>Objects found in each frame and the detection thresholds used (background levels are in the quality-control table).</p>");
        report.println("<div class='scroll-box compact-table-box'>");
        report.println("<table><thead><tr><th>Frame</th><th>Filename</th><th>Objects Extracted</th><th>Seed Threshold</th><th>Grow Threshold</th></tr></thead><tbody>");
        for (PipelineTelemetry.FrameExtractionStat stat : pipelineTelemetry.frameExtractionStats) {
            report.println("<tr><td>" + (stat.frameIndex + 1) + "</td>");
            report.println("<td>" + ReportFormat.escapeHtml(stat.filename) + "</td>");
            report.println("<td>" + stat.objectCount + "</td>");
            report.println("<td>" + String.format(Locale.US, "%.2f", stat.seedThreshold) + "</td>");
            report.println("<td>" + String.format(Locale.US, "%.2f", stat.growThreshold) + "</td></tr>");
        }
        report.println("</tbody></table>");
        report.println("</div>");
        report.println("</div>");
    }

    private static void writeStationaryStarPurification(PrintWriter report,
                                                        PipelineTelemetry pipelineTelemetry,
                                                        TrackerTelemetry linkerTelemetry) {
        report.println("<div class='panel compact-diagnostics-panel'>");
        report.println("<h2>Star Removal Before Tracking</h2>");
        report.println("<p class='compact-note'>Detections on the star mask are removed before the tracker links what is left. Per frame: point sources found, removed as stars, and left for tracking.</p>");
        if (linkerTelemetry != null) {
            report.println("<div class='flex-container' style='margin-bottom: 10px;'>");
            report.println("<div class='metric-box compact'><span class='metric-value'>" + linkerTelemetry.totalStationaryStarsPurged + "</span><span class='metric-label'>Star detections removed</span></div>");
            report.println("<div class='metric-box compact'><span class='metric-value'>" + linkerTelemetry.totalStationaryStreaksPurged + "</span><span class='metric-label'>Stationary streaks removed</span></div>");
            report.println("</div>");
            report.println("<div class='scroll-box compact-table-box'>");
            report.println("<table><thead><tr><th>Frame</th><th>Filename</th><th>Point Sources</th><th>Removed as Stars</th><th>Left for Tracking</th></tr></thead><tbody>");
            for (TrackerTelemetry.FrameStarMapStat starStat : linkerTelemetry.frameStarMapStats) {
                String fileName = "Unknown";
                if (starStat.frameIndex < pipelineTelemetry.frameExtractionStats.size()) {
                    fileName = pipelineTelemetry.frameExtractionStats.get(starStat.frameIndex).filename;
                }
                report.println("<tr><td>" + (starStat.frameIndex + 1) + "</td>");
                report.println("<td>" + ReportFormat.escapeHtml(fileName) + "</td>");
                report.println("<td>" + starStat.initialPointSources + "</td>");
                report.println("<td style='color: var(--sp-finding-s);'>" + starStat.purgedStars + "</td>");
                report.println("<td style='color: var(--sp-success); font-weight: bold;'>" + starStat.survivingTransients + "</td></tr>");
            }
            report.println("</tbody></table>");
            report.println("</div>");
        } else {
            report.println("<div class='astro-note'>Star-removal figures were not recorded for this run.</div>");
        }
        report.println("</div>");
    }

    private static void writeTrackLinkingDiagnostics(PrintWriter report,
                                                     TrackerTelemetry linkerTelemetry,
                                                     DetectionReportSummary summary) {
        report.println("<div class='panel compact-diagnostics-panel'>");
        report.println("<h2>Track Linking Diagnostics</h2>");
        report.println("<p class='compact-note'>How many candidate links each rule rejected, from the first pair of points to the final track.</p>");
        report.println("<div class='scroll-box compact-table-box'>");
        report.println("<table><thead><tr><th>Stage</th><th>Rejection Reason</th><th>Links Rejected</th></tr></thead><tbody>");
        report.println("<tr><td>0. Single-frame streak</td><td>Binary-Star-Like Shape Veto</td><td>" + linkerTelemetry.rejectedBinaryStarStreakShape + "</td></tr>");
        report.println("<tr><td>1. First pair of points</td><td>Non-Positive Time Delta</td><td>" + linkerTelemetry.countBaselineNonPositiveDelta + "</td></tr>");
        report.println("<tr><td>1. First pair of points</td><td>Stationary / Jitter</td><td>" + linkerTelemetry.countBaselineJitter + "</td></tr>");
        report.println("<tr><td>1. First pair of points</td><td>Exceeded Max Jump Velocity</td><td>" + linkerTelemetry.countBaselineJump + "</td></tr>");
        report.println("<tr><td>1. First pair of points</td><td>Morphological Size Mismatch</td><td>" + linkerTelemetry.countBaselineSize + "</td></tr>");
        report.println("<tr><td>2. Third and later points</td><td>Non-Positive Time Delta</td><td>" + linkerTelemetry.countP3NonPositiveDelta + "</td></tr>");
        report.println("<tr><td>2. Third and later points</td><td>Velocity Mismatch</td><td>" + linkerTelemetry.countP3VelocityMismatch + "</td></tr>");
        report.println("<tr><td>2. Third and later points</td><td>Off Predicted Trajectory Line</td><td>" + linkerTelemetry.countP3NotLine + "</td></tr>");
        report.println("<tr><td>2. Third and later points</td><td>Wrong Direction / Angle</td><td>" + linkerTelemetry.countP3WrongDirection + "</td></tr>");
        report.println("<tr><td>2. Third and later points</td><td>Exceeded Max Jump Velocity</td><td>" + linkerTelemetry.countP3Jump + "</td></tr>");
        report.println("<tr><td>2. Third and later points</td><td>Morphological Size Mismatch</td><td>" + linkerTelemetry.countP3Size + "</td></tr>");
        report.println("<tr><td>3. Final Track</td><td>Insufficient Track Length</td><td>" + linkerTelemetry.countTrackTooShort + "</td></tr>");
        report.println("<tr><td>3. Final Track</td><td>Erratic Kinematic Rhythm</td><td>" + linkerTelemetry.countTrackErraticRhythm + "</td></tr>");
        report.println("<tr><td>3. Final Track</td><td>Duplicate Track (Ignored)</td><td>" + linkerTelemetry.countTrackDuplicate + "</td></tr>");
        report.println("</tbody></table>");
        report.println("</div>");
        report.println("<p class='astro-note' style='margin-top: 12px;'>");
        report.println("Accepted: <strong>" + linkerTelemetry.streakTracksFound + "</strong> streak tracks, <strong>" + linkerTelemetry.pointTracksFound + "</strong> point tracks and <strong>" + summary.anomalyCount + "</strong> single-frame anomalies.");
        if (summary.anomalyCount > 0) {
            report.println(" The anomaly split was <strong>" + summary.peakSigmaAnomalyCount + "</strong> peak-sigma and <strong>" + summary.integratedSigmaAnomalyCount + "</strong> integrated-sigma.");
            if (summary.otherAnomalyCount > 0) {
                report.println(" <strong>" + summary.otherAnomalyCount + "</strong> anomaly rescues carried other or unknown type labels.");
            }
        }
        report.println("</p>");
        report.println("</div>");
    }
}
