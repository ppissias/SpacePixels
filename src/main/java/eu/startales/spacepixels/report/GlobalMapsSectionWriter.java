package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Track;
import io.github.ppissias.jtransient.core.ResidualTransientAnalysis;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;

/**
 * Writes the global trajectory and transient overview sections of the detection report, reusing
 * the low-level map renderers but keeping the HTML/export orchestration out of the main generator.
 */
final class GlobalMapsSectionWriter {
    private static final String TRACK_MAP = ReportFiles.link(ReportFiles.FIELD, "global_track_map.png");
    private static final String MAP_BACKGROUND = ReportFiles.link(ReportFiles.FIELD, "report_map_background.png");
    private static final String TRANSIENT_MAP = ReportFiles.link(ReportFiles.FIELD, "global_transient_map.png");
    private static final String CLUSTER_MAP = ReportFiles.link(ReportFiles.FIELD, "rainbow_cluster_map.png");

    private GlobalMapsSectionWriter() {
    }

    static void writeSections(PrintWriter report,
                              DetectionReportContext reportContext,
                              List<Track> localRescueTracks,
                              List<List<DetectedObject>> allTransients) throws IOException {
        short[][] backgroundData = resolveBackgroundData(reportContext);
        if (backgroundData == null) {
            return;
        }

        writeGlobalTrajectoryMap(report, reportContext, backgroundData, localRescueTracks);
        writeGlobalTransientMaps(report, reportContext, backgroundData, allTransients);
    }

    private static void writeGlobalTrajectoryMap(PrintWriter report,
                                                 DetectionReportContext reportContext,
                                                 short[][] backgroundData,
                                                 List<Track> localRescueTracks) throws IOException {
        if (reportContext.singleStreaks.isEmpty()
                && reportContext.streakTracks.isEmpty()
                && reportContext.movingTargets.isEmpty()
                && reportContext.anomalies.isEmpty()
                && localRescueTracks.isEmpty()
                && reportContext.localActivityClusters.isEmpty()
                && reportContext.slowMoverCandidates.isEmpty()
                && reportContext.faintMoverCandidates.isEmpty()
                && reportContext.trailedFaintMoverCandidates.isEmpty()
                && (reportContext.data.variableCandidates.isEmpty())) {
            return;
        }

        BufferedImage globalMap = ReportMaps.createGlobalTrackMap(
                backgroundData,
                reportContext.anomalies,
                reportContext.singleStreaks,
                reportContext.streakTracks,
                reportContext.movingTargets,
                localRescueTracks,
                reportContext.localActivityClusters,
                reportContext.slowMoverCandidates, reportContext);
        SessionCatalogue sessionCatalogue = SessionCatalogue.of(reportContext);
        int catalogueObjects = CatalogueMapPainter.paint(globalMap, sessionCatalogue.catalogue,
                reportContext.astrometryContext != null ? reportContext.astrometryContext.getTransformer() : null);
        paintVariableCandidates(globalMap, reportContext.data);
        DataAreaPresentation.paint(globalMap, reportContext.dataArea);
        TrackVisualizationRenderer.saveLosslessPng(globalMap, reportContext.file(TRACK_MAP));

        report.println("<div class='panel'>");
        report.println("<h2>Map of All Detections</h2>");
        report.println("<p class='section-lede'>");
        report.println("Every classified track and single-frame event over the " + reportContext.fieldName() + ". " +
                "Track paths are connected with lines (<strong>T#</strong> for moving object tracks, <strong>ST#</strong> for confirmed streak tracks, <strong>LR#</strong> for local rescue candidates). " +
                "Local activity clusters are ringed as <strong>LC#</strong>, while maximum-stack slow-mover shape candidates, single-frame anomalies, and single streaks are marked as <strong>DS#</strong>, <strong>A#</strong>, and <strong>S#</strong>. " +
                "Measured variable-star candidates are circled in magenta as <strong>V#</strong>."
                + (reportContext.faintMoverCandidates.isEmpty() ? "" : " Faint movers are marked in turquoise as <strong>FM#</strong> at their fitted reference positions; they remain unverified.")
                + (reportContext.trailedFaintMoverCandidates.isEmpty() ? "" : " Trailed faint movers are marked in orange as <strong>FT#</strong> at their fitted reference positions; they remain unverified.")
                + " Common-motion groups and unclassified detections are in their own sections."
                + (catalogueObjects > 0 ? " From the sky catalogue of the session: Messier, NGC, IC and Sharpless objects in yellow, bright named stars in white and named variable stars in magenta." : "")
                + (reportContext.dataArea != null ? " The dashed blue outline is the data area, where every kept frame has image data." : "")
                + "</p>");
        report.println(detectionLegendHtml(reportContext, localRescueTracks));
        int width = globalMap.getWidth(), height = globalMap.getHeight();
        int displayWidth = Math.min(1800, width);
        TrackVisualizationRenderer.saveLosslessPng(SessionPictureSectionWriter.downscale(
                reportContext.fieldDisplayImage(backgroundData), displayWidth,
                Math.max(1, (int) Math.round(height * displayWidth / (double) width))), reportContext.file(MAP_BACKGROUND));
        report.println("<div class='report-map'><div class='map-category-controls'>");
        java.util.Map<String, String> categories = new java.util.LinkedHashMap<>();
        for (var finding : reportContext.data.findings) {
            FindingCategory category = finding.categoryDescriptor();
            if (category.onDetectionMap()) categories.putIfAbsent(category.prefix(), category.label());
        }
        for (var entry : categories.entrySet()) report.println("<button class='id-link' type='button' data-report-category='" + entry.getKey() + "' aria-pressed='true'>" + entry.getValue() + "</button> ");
        String catalogueLayer = sessionCatalogue.catalogue != null && reportContext.astrometryContext != null && reportContext.astrometryContext.getTransformer() != null
                ? SessionPictureSectionWriter.catalogueLayer(sessionCatalogue.catalogue, reportContext.astrometryContext.getTransformer(), width, height) : null;
        if (catalogueLayer != null) report.println("<button class='id-link' type='button' data-report-category='catalogue' aria-pressed='false'>Catalogue</button>");
        report.println("</div><div class='report-map-stage'><img loading='lazy' decoding='async' src='" + MAP_BACKGROUND + "' alt='" + (reportContext.enhancedStack != null ? "Enhanced" : "Median") + " stack with selectable detection layers' />");
        String area = SessionPictureSectionWriter.areaLayer(reportContext, width, height);
        if (area != null) report.println(area);
        String detections = SessionPictureSectionWriter.detectionsLayer(reportContext, localRescueTracks, width, height);
        if (detections != null) report.println(detections);
        String variables = SessionPictureSectionWriter.variablesLayer(reportContext, width, height);
        if (variables != null) report.println(variables);
        if (catalogueLayer != null) report.println(catalogueLayer.replace("data-layer='catalogue'", "data-layer='catalogue' data-category='catalogue'"));
        report.println("</div></div>");
        report.println("<p class='astro-note'>Click a detection marker to open its card. <a href='" + TRACK_MAP + "' target='_blank'>Open full-size map</a></p>");
        report.println("</div>");
    }

    /** The same labels, colours and counts on the overview picture and the full detection map. */
    static String detectionLegendHtml(DetectionReportContext reportContext, List<Track> localRescueTracks) {
        return detectionLegendHtml(reportContext, localRescueTracks, false);
    }

    static String detectionLegendHtml(DetectionReportContext reportContext, List<Track> localRescueTracks,
                                      boolean interactive) {
        return buildGlobalTrajectoryLegendHtml(
                reportContext.movingTargets.size(),
                reportContext.streakTracks.size(),
                localRescueTracks.size(),
                reportContext.localActivityClusters.size(),
                reportContext.slowMoverCandidates.size(),
                reportContext.faintMoverCandidates.size(),
                reportContext.trailedFaintMoverCandidates.size(),
                reportContext.anomalies.size(),
                reportContext.singleStreaks.size(),
                reportContext.data.variableCandidates.size(), interactive);
    }

    private static void paintVariableCandidates(BufferedImage map, ReportData data) {
        if (data.variableCandidates.isEmpty()) return;
        var graphics = map.createGraphics();
        try {
            graphics.setComposite(java.awt.AlphaComposite.SrcOver.derive(ReportMaps.ANNOTATION_OPACITY));
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setStroke(new java.awt.BasicStroke(Math.max(2f, map.getWidth() / 2400f)));
            graphics.setFont(new java.awt.Font("Segoe UI", java.awt.Font.BOLD, Math.max(15, map.getWidth() / 275)));
            int radius = Math.max(10, map.getWidth() / 180);
            for (var star : data.variableCandidates) {
                var finding = data.variable(star.id);
                int x = (int) Math.round(star.x), y = (int) Math.round(star.y);
                graphics.setColor(CatalogueMapPainter.VARIABLE_COLOR);
                graphics.drawOval(x - radius, y - radius, 2 * radius, 2 * radius);
                graphics.setColor(Color.BLACK);
                graphics.drawString(finding.id(), x + radius + 4, y - radius + 1);
                graphics.setColor(CatalogueMapPainter.VARIABLE_COLOR);
                graphics.drawString(finding.id(), x + radius + 3, y - radius);
            }
        } finally { graphics.dispose(); }
    }

    private static void writeGlobalTransientMaps(PrintWriter report,
                                                 DetectionReportContext reportContext,
                                                 short[][] backgroundData,
                                                 List<List<DetectedObject>> allTransients) throws IOException {
        if (allTransients == null || allTransients.isEmpty()) {
            return;
        }

        BufferedImage fieldDisplay = reportContext.fieldDisplayImage(backgroundData);
        BufferedImage transientMap = ReportMaps.createGlobalTransientMap(fieldDisplay, allTransients, reportContext.settings);
        TrackVisualizationRenderer.saveLosslessPng(transientMap, reportContext.file(TRANSIENT_MAP));

        BufferedImage rainbowMap = ReportMaps.createRainbowClusterMap(fieldDisplay, allTransients);
        TrackVisualizationRenderer.saveLosslessPng(rainbowMap, reportContext.file(CLUSTER_MAP));

        report.println("<div class='panel'>");
        report.println("<h2>Time Maps of Everything That Survived the Star Mask</h2>");
        report.println("<p class='section-lede'>");
        report.println("Every detection that was not a star, before the tracker sorted it, coloured by time (blue = start, red = end). Useful for spotting noise patterns, hot columns, streaks and movers that were not linked into a track.</p>");
        report.println("<div class='image-container' style='flex-wrap: wrap;'>");
        report.println("<div style='flex: 1; min-width: 400px;'>");
        report.println("<h4 style='color: var(--sp-text); margin-bottom: 5px;'>Exact Footprint Map</h4>");
        report.println("<p style='font-size: 0.75rem; color: var(--sp-text-faint); margin-top: 0;'>The exact pixels of every detection, objects and streaks, at full resolution.</p>");
        report.println("<a href='" + TRANSIENT_MAP + "' target='_blank'><img loading='lazy' decoding='async' src='" + TRANSIENT_MAP + "' class='native-size-image' style='border: 1px solid var(--sp-border-strong); border-radius: 4px;' alt='Global Transient Map' /></a>");
        report.println("<div style='display:flex; align-items:center; gap:10px; margin-top:8px; font-size:0.75rem; color:var(--sp-text-soft);'><span>Start</span><span style='flex:0 0 220px; height:12px; border-radius:3px; background:linear-gradient(90deg, hsl(240,100%,50%), hsl(180,100%,50%), hsl(120,100%,50%), hsl(60,100%,50%), hsl(0,100%,50%));'></span><span>End</span></div></div>");
        report.println("<div style='flex: 1; min-width: 400px;'>");
        report.println("<h4 style='color: var(--sp-text); margin-bottom: 5px;'>Transient Cluster Map</h4>");
        report.println("<p style='font-size: 0.75rem; color: var(--sp-text-faint); margin-top: 0;'>Every non-star detection, including streak pieces, as a dot at its centre. Dots of one colour are the same frame, so a line of one colour is often a streak. A rainbow chain changed frame as it moved. Cropped around the activity, downscaled and dilated so close neighbours merge. Linking a piece onto a streak does not remove it from this map.</p>");
        report.println("<div style='overflow-x: auto;'><a href='" + CLUSTER_MAP + "' target='_blank'><img loading='lazy' decoding='async' src='" + CLUSTER_MAP + "' style='display: block; width: auto; max-width: none; height: auto; border: 1px solid var(--sp-border-strong); border-radius: 4px;' alt='Rainbow Cluster Map' /></a></div></div>");
        report.println("</div>");
        report.println("</div>");
    }

    private static short[][] resolveBackgroundData(DetectionReportContext reportContext) {
        if (reportContext.masterStackData != null) {
            return reportContext.masterStackData;
        }
        if (!reportContext.rawFrames.isEmpty()) {
            return reportContext.rawFrames.get(0);
        }
        return null;
    }

    /** Emits one legend item from the same descriptor used by finding IDs, markers and report choices. */
    private static void appendGlobalTrajectoryLegendItem(StringBuilder html, FindingCategory category, int count, boolean interactive) {
        if (count <= 0) {
            return;
        }
        String code = category.prefix();
        String label = category.mapLabel();
        Color color = category.color();
        html.append(interactive ? "<button type='button' class='legend-pill' data-report-category='" + code
                        + "' aria-pressed='true' title='Show or hide " + ReportFormat.escapeHtml(label) + "'>"
                        : "<div class='legend-pill'>")
                .append("<span class='legend-code' style='background:")
                .append(colorToHex(color))
                .append(";'>")
                .append(ReportFormat.escapeHtml(code))
                .append("</span>")
                .append("<span>")
                .append(ReportFormat.escapeHtml(label))
                .append(": <strong>")
                .append(count)
                .append("</strong></span>").append(interactive ? "</button>" : "</div>");
    }

    private static String buildGlobalTrajectoryLegendHtml(int movingTargetCount,
                                                          int streakTrackCount,
                                                          int localRescueCount,
                                                          int localActivityCount,
                                                          int deepStackCount,
                                                          int faintMoverCount,
                                                          int trailedFaintMoverCount,
                                                          int anomalyCount,
                                                          int singleStreakCount,
                                                          int variableCount, boolean interactive) {
        StringBuilder html = new StringBuilder();
        html.append("<div class='map-legend map-category-controls'>");
        appendGlobalTrajectoryLegendItem(html, FindingCategory.MOVING_TARGET, movingTargetCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.STREAK_TRACK, streakTrackCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.LOCAL_RESCUE, localRescueCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.LOCAL_ACTIVITY, localActivityCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.SLOW_MOVER, deepStackCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.FAINT_MOVER, faintMoverCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.TRAILED_FAINT_MOVER, trailedFaintMoverCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.ANOMALY, anomalyCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.SINGLE_STREAK, singleStreakCount, interactive);
        appendGlobalTrajectoryLegendItem(html, FindingCategory.VARIABLE_STAR, variableCount, interactive);
        html.append("</div>");
        return html.toString();
    }

    private static String colorToHex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }
}
