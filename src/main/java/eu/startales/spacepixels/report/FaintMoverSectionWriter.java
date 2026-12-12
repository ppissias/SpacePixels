package eu.startales.spacepixels.report;

import eu.startales.spacepixels.fits.DisplayImageRenderer;
import io.github.ppissias.jtransient.execution.CancellationScope;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Writes experimental fitted-path cards and streamed, fixed-stretch animations from the captured report inputs. */
final class FaintMoverSectionWriter {
    /** Prevents construction of this report section. */
    private FaintMoverSectionWriter() { }

    /**
     * Presents every included candidate of one search (FM# point-like, FT# trailed), preserving unavailable evidence and
     * partial-search status.
     */
    static void writeSection(PrintWriter out, DetectionReportContext c, FaintMoverFindings findings) throws IOException {
        var telemetry = findings.telemetry();
        if (telemetry == null) return;
        String csvPath = findings.category().folder() + "/" + findings.category().folder() + ".csv";
        out.println(findings.trailed()
                ? "<h2>Trailed faint mover candidates (experimental)</h2>"
                : "<h2>Faint mover candidates (experimental)</h2>");
        out.println(findings.trailed()
                ? "<p>Independent short-trail digital tracking. Each trial integrates along the expected per-exposure trail "
                + "vector to recover fast-moving objects that trail across single exposures. These fitted paths are unverified "
                + "candidates; scores are empirical, not calibrated significances. Positions mark exposure midpoints and are not "
                + "individual frame detections.</p>"
                : "<p>Independent digital tracking. These fitted paths are unverified candidates; scores are empirical, "
                + "not calibrated significances. Positions along a fit are not individual frame detections.</p>");
        if (telemetry.skippedReason != null) {
            out.println("<p><strong>Search skipped:</strong> " + escape(telemetry.skippedReason) + "</p>");
            return;
        }
        out.printf(Locale.ROOT, "<p><strong>%s</strong>: %d of %d tiles; %,d searched pixels; %d frames over %.2f min "
                        + "(%d kept frames outside the searched session). Motion %.4f–%.4f px/min, %d coarse trials. "
                        + "FWHM %.2f px (%s); elapsed %.1f s.</p>%n",
                telemetry.truncated ? "Search truncated at its time limit" : "Search completed", telemetry.tilesSearched, telemetry.tiles,
                telemetry.searchedPixels, telemetry.frames, telemetry.sessionMinutes, telemetry.framesOutsideSession,
                telemetry.minSpeedPixelsPerMinute, telemetry.maxSpeedPixelsPerMinute, telemetry.coarseMotions,
                telemetry.fwhmPixels, StarWidthPresentation.source(telemetry), telemetry.elapsedMs / 1000.0);
        String fastest = StarWidthPresentation.fastestMotion(telemetry);
        if (fastest != null) out.println("<p>" + escape(fastest) + "</p>");
        String speed = eu.startales.spacepixels.detection.FaintMoverRuntimeEstimate.SPEED_NAMES[Math.max(0, Math.min(2, telemetry.searchSpeed))];
        if (telemetry.coarseBin > 1 || telemetry.coarseFrames < telemetry.frames) out.printf(Locale.ROOT,
                "<p>Search speed: %s. The first pass added %s%s. Every peak was refined and checked on all %d frames "
                        + "at full resolution.</p>%n", speed,
                telemetry.coarseBin > 1 ? telemetry.coarseBin + "×" + telemetry.coarseBin + " pixels" : "",
                telemetry.coarseFrames < telemetry.frames ? (telemetry.coarseBin > 1 ? " and " : "")
                        + "consecutive frames into " + telemetry.coarseFrames + " frames" : "",
                telemetry.frames);
        else out.printf(Locale.ROOT, "<p>Search speed: %s. The first pass used every pixel of every frame.</p>%n", speed);
        out.println("<p><strong>First pass compute</strong>: " + escape(computeDescription(telemetry)) + ".</p>");
        Double angularScale = FaintMoverPresentation.angularPixelScale(c);
        if (angularScale != null) out.printf(Locale.ROOT,
                "<p>Searched angular motion range: %.5g–%.5g arcsec/min (field-centre WCS equivalent). "
                        + "This uses the completed search's retained session and seeing above.</p>%n",
                telemetry.minSpeedPixelsPerMinute * angularScale, telemetry.maxSpeedPixelsPerMinute * angularScale);
        out.printf(Locale.ROOT, "<details><summary>Search checks and diagnostic coverage</summary><p>Candidate checks: %d below score, %d split-half, %d few frames, %d stationary, %d camera-fixed, "
                        + "%d duplicates, %d matching tracks, %d near stronger paths; %d candidates retained.</p>%n",
                telemetry.belowScore, telemetry.rejectedSplitHalf, telemetry.rejectedFewFrames, telemetry.rejectedStationary, telemetry.followingCamera,
                telemetry.duplicates, telemetry.matchedTracks, telemetry.nearStronger, telemetry.candidates);
        out.printf(Locale.ROOT, "<p>Bounded residual/support evidence: %d / %d candidates, %.2f MiB. "
                        + "Resource-limited evidence is labelled on each card; it does not change candidate selection.</p></details>%n",
                telemetry.diagnosticsAvailable, telemetry.candidates, telemetry.diagnosticBytes / (1024.0 * 1024));
        var objects = c.runContext.solarSystem();
        if (objects == null) out.println("<p>No matching saved known-object predictions are available for this run.</p>");
        else out.printf(Locale.ROOT, "<p>Catalogue comparisons use the saved fetch to predicted magnitude %.2f, within %.2f px "
                        + "and 0.1 px/min. These are heuristic comparisons, not identity confirmations. "
                        + "An unmatched candidate is not evidence of a new object; fainter objects may be absent from the fetch.</p>%n",
                objects.magnitudeLimit, 2 * telemetry.fwhmPixels);
        if (objects != null && objects.problems != null && !objects.problems.isEmpty()) {
            out.println("<p><strong>Saved prediction fetch was incomplete:</strong> " + escape(String.join("; ", objects.problems)) + ".</p>");
        }
        out.println("<p><a href='" + csvPath + "'>Download candidate and fitted-position CSV</a></p>");
        int limit = c.settings.getMaxCategoryItems();
        int total = findings.presentation().size();
        int cardCount = (limit > 0 && total > limit) ? limit : total;
        if (cardCount < total) {
            out.printf(Locale.US, "<p class='compact-note'>Showing the first %d of %d faint-mover candidate cards (limited by report configuration). All %d are recorded in the CSV and data.</p>%n", cardCount, total, total);
        }
        try (var csv = new PrintWriter(c.file(csvPath), java.nio.charset.StandardCharsets.UTF_8)) {
            csv.println("id,reference_time_utc,x,y,vx_px_min,vy_px_min,score,first_half_score,second_half_score,stationary_score,camera_score,ra_deg,dec_deg,speed_arcsec_min,position_angle_deg,possible_catalogue_matches,frame,midpoint_utc,fitted_x,fitted_y,fitted_ra_deg,fitted_dec_deg,scoring_sample_x,scoring_sample_y,centre_unmasked,processed_residual_signal,weak_signal");
            c.progress.expect(findings.presentation().size());
            for (int i = 0; i < findings.presentation().size(); i++) {
                c.progress.next();
                CancellationScope.check();
                var entry = findings.presentation().get(i);
                var candidate = findings.candidates().get(i);
                String comparisons = entry.catalogueComparisons().stream().map(FaintMoverPresentation.Match::name).collect(java.util.stream.Collectors.joining("; "));
                boolean weak = WeakSignal.applies(entry.score(), !entry.catalogueComparisons().isEmpty());
                if (i < cardCount) {
                    String anchor = c.findingAnchor(findings.category(), i + 1);
                    out.println("<div class='detection-card' id='" + anchor + "' style='border-left-color:var(--sp-finding-"
                            + findings.category().prefix().toLowerCase(Locale.ROOT) + ")'>");
                    String title = entry.isTrailed()
                            ? "Trailed faint mover " + entry.id() + " · Unverified" + trailBadgeHtml(entry, c)
                            : "Faint mover " + entry.id() + " · Unverified";
                    if (weak) title += " · " + WeakSignal.LABEL;
                    out.println("<div class='detection-title'>" + title + "</div>");
                    if (weak) out.println("<p class='compact-note'>" + escape(WeakSignal.LABEL + ". " + WeakSignal.EXPLANATION) + "</p>");
                    KnownSolarSystemReport.writeFaintMoverIdentification(out, c, entry);
                    writeSummaryMetrics(out, c, entry);
                    if (entry.blink() != null) writeBlink(c, entry);
                    FaintMoverReviewWriter.write(out, c, entry, candidate);
                    EvidenceTrioSection.write(out, c, entry.cutout().replace("_stack.png", "_evidence.png"),
                            entry.fittedPositions().stream().map(p -> new EvidenceTrioSection.PathPoint(p.frameNumber() - 1,
                                    p.x(), p.y(), p.midpointMillis())).toList());
                    writeScoreDetails(out, entry);
                    if (entry.catalogueComparisons().isEmpty()) out.println("<p>Possible catalogue matches: " + (!entry.catalogueComparisonAvailable()
                            ? "unavailable for this field or reference time" : comparisons.isEmpty()
                            ? "none within the comparison tolerances" : escape(comparisons)) + ".</p>");
                    if (!entry.catalogueComparisons().isEmpty()) {
                        out.println("<details><summary>Catalogue position and motion comparisons</summary><table><thead><tr><th>Possible match</th><th>Path RMS (px)</th><th>Motion residual (px/min)</th><th>Predicted magnitude</th></tr></thead><tbody>");
                        for (var match : entry.catalogueComparisons()) out.printf(Locale.ROOT,
                                "<tr><td>%s</td><td>%.3f</td><td>%.4f</td><td>%s</td></tr>%n",
                                escape(match.name()), match.rmsPixels(), match.motionResidualPixelsPerMinute(), number(match.predictedMagnitude()));
                        out.println("</tbody></table>");
                        for (var match : entry.catalogueComparisons()) {
                            out.println("<p>" + escape(match.name()) + "</p>");
                            KnownSolarSystemReport.writeFaintComparisonDetails(out, match);
                        }
                        out.println("</details>");
                    }
                    c.lightCurves.write(out, entry.id());
                    out.print(DetectionReportAstrometry.buildFaintMoverIdentificationHtml(c.astrometryContext, entry));
                    out.println("</div>");
                }
                var positions = entry.fittedPositions().isEmpty() ? java.util.Collections.<FaintMoverPresentation.Position>singletonList(null) : entry.fittedPositions();
                for (var p : positions) {
                    var sample = p == null ? null : entry.review().pathSamples().stream().filter(s -> s.frameNumber() == p.frameNumber()).findFirst().orElse(null);
                    csv.printf(Locale.ROOT, "%s,%s,%.6f,%.6f,%.6f,%.6f,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s%n",
                            entry.id(), Instant.ofEpochMilli(entry.referenceTimeMillis()), entry.x(), entry.y(), entry.vxPixelsPerMinute(), entry.vyPixelsPerMinute(),
                            cell(entry.score()), cell(entry.firstHalfScore()), cell(entry.secondHalfScore()), cell(entry.stationaryScore()), cell(entry.cameraScore()),
                            cell(entry.sky().raDegrees()), cell(entry.sky().decDegrees()), cell(entry.sky().speedArcsecPerMinute()), cell(entry.sky().positionAngleDegrees()),
                            "\"" + comparisons.replace("\"", "\"\"") + "\"", p == null ? "" : p.frameNumber(), p == null ? "" : Instant.ofEpochMilli(p.midpointMillis()),
                            p == null ? "" : cell(p.x()), p == null ? "" : cell(p.y()), p == null ? "" : cell(p.raDegrees()), p == null ? "" : cell(p.decDegrees()),
                            sample == null ? "" : sample.sampleX(), sample == null ? "" : sample.sampleY(), sample == null ? "" : sample.unmasked(),
                            sample == null ? "" : cell(sample.processedSignal()), weak);
                }
            }
        }
    }

    /** Presents the compact top summary metrics and reference coordinate right above the review panels. */
    private static void writeSummaryMetrics(PrintWriter out, DetectionReportContext c, FaintMoverPresentation.Entry e) {
        var t = c.faintMoverTelemetry(e);
        var first = e.fittedPositions().stream().min(java.util.Comparator.comparingLong(FaintMoverPresentation.Position::midpointMillis));
        var last = e.fittedPositions().stream().max(java.util.Comparator.comparingLong(FaintMoverPresentation.Position::midpointMillis));
        Double minutes = first.isPresent() && last.isPresent() ? (last.get().midpointMillis() - first.get().midpointMillis()) / 60000.0 : null;
        double exposure = e.fittedPositions().stream().mapToLong(p -> c.fitsFiles[p.frameNumber() - 1].getExposureDurationMillis())
                .filter(v -> v > 0).average().orElse(Double.NaN) / 60000;
        out.println("<dl class='anomaly-summary fm-summary'>");
        metric(out, "Whole-stack score", number(e.score()));
        metric(out, "Sky speed", number(e.sky().speedArcsecPerMinute()) + " arcsec/min");
        metric(out, "Position angle", number(e.sky().positionAngleDegrees()) + "° E of N");
        metric(out, "Pixel speed", number(e.speedPixelsPerMinute()) + " px/min");
        metric(out, "Fitted displacement", number(minutes == null ? null : minutes * e.speedPixelsPerMinute()) + " px");
        double trailPx = exposure * e.speedPixelsPerMinute();
        if (e.isTrailed()) {
            String trailValue = Double.isFinite(trailPx) && t != null && Double.isFinite(t.fwhmPixels) && t.fwhmPixels > 0
                    ? String.format(Locale.ROOT, "%.2f px (%.2f FWHM)", trailPx, trailPx / t.fwhmPixels)
                    : number(trailPx) + " px";
            metric(out, "Trail / mean exposure", trailValue);
        } else {
            metric(out, "Motion / mean exposure", number(trailPx) + " px");
        }
        metric(out, "Searched frames", Integer.toString(e.fittedPositions().size()));
        metric(out, "Unmasked path centres", e.review().unmaskedFrames() == null ? "N/A" : e.review().unmaskedFrames() + " / " + e.fittedPositions().size());
        metric(out, "Search coverage", t.tilesSearched + " / " + t.tiles + " tiles · " + (t.truncated ? "partial" : "complete"));
        metric(out, "First pass", computeMetricValue(t));
        out.println("</dl><div class='coord-line'>" + escape(DetectionReportAstrometry.formatPixelCoordinateWithSky(c.astrometryContext, e.x(), e.y()))
                + " · reference " + Instant.ofEpochMilli(e.referenceTimeMillis()) + "</div>");
    }

    /** Presents the expandable score, timing and fitted-motion breakdown below the review panels. */
    private static void writeScoreDetails(PrintWriter out, FaintMoverPresentation.Entry e) {
        var first = e.fittedPositions().stream().min(java.util.Comparator.comparingLong(FaintMoverPresentation.Position::midpointMillis));
        var last = e.fittedPositions().stream().max(java.util.Comparator.comparingLong(FaintMoverPresentation.Position::midpointMillis));
        out.println("<details><summary>Scores, timing and fitted motion</summary><dl class='anomaly-summary fm-summary'>");
        metric(out, "First / second half", number(e.firstHalfScore()) + " / " + number(e.secondHalfScore()));
        metric(out, "Stationary score", number(e.stationaryScore()));
        metric(out, "Camera-fixed score", number(e.cameraScore()));
        metric(out, "Motion minus stationary", number(e.stationaryScore() == null ? null : e.score() - e.stationaryScore()));
        metric(out, "Motion minus camera", number(e.cameraScore() == null ? null : e.score() - e.cameraScore()));
        metric(out, "vx / vy (px/min)", number(e.vxPixelsPerMinute()) + " / " + number(e.vyPixelsPerMinute()));
        metric(out, "First / last midpoint", first.map(p -> Instant.ofEpochMilli(p.midpointMillis()).toString()).orElse("N/A")
                + " / " + last.map(p -> Instant.ofEpochMilli(p.midpointMillis()).toString()).orElse("N/A"));
        out.println("</dl><p>Unavailable half scores mean insufficient unmasked support; unavailable camera evidence means no usable registration. "
                + "The paths use exposure midpoints. Image coordinates increase rightwards and downwards.</p></details>");
    }

    /** Escapes both parts of one compact evidence row. */
    private static void metric(PrintWriter out, String title, String value) {
        out.println("<div><dt>" + escape(title) + "</dt><dd>" + escape(value) + "</dd></div>");
    }

    /** Formats a compact summary of the coarse-search compute backend for candidate summary cards. */
    private static String computeMetricValue(io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry t) {
        if (t == null) return "Java CPU";
        String path = hasText(t.coarsePath) ? t.coarsePath : "Java";
        if (!"OpenCL".equalsIgnoreCase(path)) {
            return t.cpuFallbackTiles > 0 ? path + " CPU (" + t.cpuFallbackTiles + " fallback tiles)" : path + " CPU";
        }
        StringBuilder sb = new StringBuilder("OpenCL");
        if (hasText(t.coarseDevice)) {
            sb.append(" (").append(t.coarseDevice);
            if (Double.isFinite(t.gpuBenchmarkSpeedup)) sb.append(String.format(Locale.ROOT, ", %.1f×", t.gpuBenchmarkSpeedup));
            if (t.cpuFallbackTiles > 0) sb.append(", ").append(t.cpuFallbackTiles).append(" CPU fallback tiles");
            sb.append(')');
        }
        return sb.toString();
    }

    /** Formats the full first-pass compute backend, self-test, benchmark, limit, and timing line. */
    private static String computeDescription(io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry t) {
        String path = hasText(t.coarsePath) ? t.coarsePath : "Java";
        StringBuilder sb = new StringBuilder(path);
        if (hasText(t.coarseDevice)) sb.append(" · ").append(t.coarseDevice);
        if (hasText(t.coarseDriver)) sb.append(" (driver ").append(t.coarseDriver).append(')');
        if (hasText(t.openclVersion)) sb.append(" · ").append(t.openclVersion);
        if (hasText(t.coarseReason)) sb.append("; ").append(t.coarseReason);
        if (hasText(t.gpuSelfTest) && !"not run".equalsIgnoreCase(t.gpuSelfTest)) sb.append("; self-test ").append(t.gpuSelfTest);
        if (Double.isFinite(t.gpuBenchmarkSpeedup)) sb.append(String.format(Locale.ROOT, "; benchmark %.2f× vs CPU", t.gpuBenchmarkSpeedup));
        if (t.cpuFallbackTiles > 0) sb.append("; ").append(t.cpuFallbackTiles).append(" CPU fallback tile(s)");
        if (t.maxMotionsApplied > 0) {
            sb.append(String.format(Locale.ROOT, "; limits %,d motions", t.maxMotionsApplied));
            if (Double.isFinite(t.timeLimitSecondsApplied) && t.timeLimitSecondsApplied > 0) {
                sb.append(String.format(Locale.ROOT, ", %.0f s", t.timeLimitSecondsApplied));
            }
        }
        if (t.prepMs > 0 || t.coarseMs > 0 || t.refineMs > 0) {
            sb.append(String.format(Locale.ROOT, " (prep %.1f s, coarse %.1f s, refine %.1f s)",
                    t.prepMs / 1000.0, t.coarseMs / 1000.0, t.refineMs / 1000.0));
        }
        return sb.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** Streams one source-frame crop at a time, using one shared stretch for a faithful blink. */
    private static void writeBlink(DetectionReportContext c, FaintMoverPresentation.Entry entry) throws IOException {
        var review = entry.review();
        int w = review.width(), h = review.height();
        var crops = FaintMoverReviewWriter.crops(c, entry);
        double[] levels = DisplayImageRenderer.sharedDisplayLevels(crops, c.settings.getAutoStretchBlackSigma(), c.settings.getAutoStretchWhiteSigma());
        final var first = entry.fittedPositions().getFirst();
        final var last = entry.fittedPositions().getLast();
        double meanExposure = meanExposureMinutes(c, entry);
        var source = crops.iterator();
        var frames = java.util.stream.IntStream.range(0, entry.fittedPositions().size()).mapToObj(k -> {
            CancellationScope.check();
            var p = entry.fittedPositions().get(k);
            int x = review.origin(k).x(), y = review.origin(k).y();
            var image = DisplayImageRenderer.createDisplayImageAtLevels(source.next(), levels[0], levels[1]);
            var rgb = new BufferedImage(w, h + 22, BufferedImage.TYPE_INT_RGB);
            var g = rgb.createGraphics();
            try {
                g.drawImage(image, 0, 22, null);
                g.setColor((entry.isTrailed() ? FindingCategory.TRAILED_FAINT_MOVER : FindingCategory.FAINT_MOVER).color());
                g.setStroke(new BasicStroke(1, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10, new float[]{3, 3}, 0));
                // A path-following cutout shows only part of the path; keep it off the label strip.
                g.setClip(0, 22, w, h);
                g.draw(new java.awt.geom.Line2D.Double(first.x() - x, first.y() - y + 22, last.x() - x, last.y() - y + 22));
                double frameExposure = c.fitsFiles[p.frameNumber() - 1].getExposureDurationMillis() > 0
                        ? c.fitsFiles[p.frameNumber() - 1].getExposureDurationMillis() / 60000.0 : meanExposure;
                double tdx = entry.vxPixelsPerMinute() * frameExposure;
                double tdy = entry.vyPixelsPerMinute() * frameExposure;
                double tlen = Math.hypot(tdx, tdy);
                if (entry.isTrailed() && Double.isFinite(tlen) && tlen >= 1.5) {
                    drawTrailBracket(g, p.x() - x, p.y() - y + 22, tdx, tdy);
                } else {
                    eu.startales.spacepixels.evidence.TickMarks.draw(g, p.x() - x, p.y() - y + 22, 1);
                }
                g.setClip(null);
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
                // A path-following cutout is too narrow for the identity; its card names it.
                g.drawString(c.evenFrames.label((review.followsPath() ? "" : entry.id() + " · ") + "frame " + p.frameNumber(),
                        p.frameNumber() - 1), 3, 15);
            } finally { g.dispose(); }
            return rgb;
        }).iterator();
        GifSequenceWriter.saveAnimatedGif(frames, c.file(entry.blink()), c.settings.getGifBlinkSpeedMs(), c.animations);
    }

    /** Formats a compact badge stating the expected per-exposure trail length for trailed faint-mover cards. */
    private static String trailBadgeHtml(FaintMoverPresentation.Entry entry, DetectionReportContext c) {
        double exposure = meanExposureMinutes(c, entry);
        double trailPx = exposure * entry.speedPixelsPerMinute();
        var t = c.faintMoverTelemetry(entry);
        String text;
        if (Double.isFinite(trailPx) && trailPx > 0) {
            if (t != null && Double.isFinite(t.fwhmPixels) && t.fwhmPixels > 0) {
                text = String.format(Locale.ROOT, "Short trail · %.1f px (%.1f FWHM) / exposure", trailPx, trailPx / t.fwhmPixels);
            } else {
                text = String.format(Locale.ROOT, "Short trail · %.1f px / exposure", trailPx);
            }
        } else {
            text = "Short trail";
        }
        return " <span style='background: var(--sp-badge-blue); color: white; font-size: 0.7em; padding: 3px 8px; "
                + "border-radius: 5px; margin-left: 10px; vertical-align: middle;'>" + escape(text) + "</span>";
    }

    /** Mean positive exposure duration (minutes) across the searched frames, falling back to search telemetry. */
    static double meanExposureMinutes(DetectionReportContext c, FaintMoverPresentation.Entry e) {
        double mean = e.fittedPositions().stream()
                .mapToLong(p -> p.frameNumber() - 1 < c.fitsFiles.length && c.fitsFiles[p.frameNumber() - 1] != null
                        ? c.fitsFiles[p.frameNumber() - 1].getExposureDurationMillis() : 0L)
                .filter(v -> v > 0).average().orElse(Double.NaN) / 60000.0;
        if (Double.isFinite(mean) && mean > 0) return mean;
        var t = c.faintMoverTelemetry(e);
        return t != null && Double.isFinite(t.exposureMinutes) && t.exposureMinutes > 0 ? t.exposureMinutes : Double.NaN;
    }

    /** Draws two parallel rails flanking the expected per-exposure trail so the trail pixels stay unobstructed. */
    private static void drawTrailBracket(java.awt.Graphics2D g, double cx, double cy, double tdx, double tdy) {
        double len = Math.hypot(tdx, tdy);
        if (len <= 0) return;
        double ux = tdx / len, uy = tdy / len;
        double nx = -uy, ny = ux;
        double half = len / 2.0, offset = 4.5, cap = 2.0;
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (double side : new double[]{-offset, offset}) {
            double x0 = cx - ux * half + nx * side, y0 = cy - uy * half + ny * side;
            double x1 = cx + ux * half + nx * side, y1 = cy + uy * half + ny * side;
            g.draw(new java.awt.geom.Line2D.Double(x0, y0, x1, y1));
        }
        for (double end : new double[]{-half, half}) {
            double ex = cx + ux * end, ey = cy + uy * end;
            g.draw(new java.awt.geom.Line2D.Double(ex + nx * (offset - cap), ey + ny * (offset - cap),
                    ex + nx * offset, ey + ny * offset));
            g.draw(new java.awt.geom.Line2D.Double(ex - nx * (offset - cap), ey - ny * (offset - cap),
                    ex - nx * offset, ey - ny * offset));
        }
    }

    /** Formats optional evidence for readable cards. */
    private static String number(Double value) { return value == null || !Double.isFinite(value) ? "N/A" : String.format(Locale.ROOT, "%.4f", value); }
    /** Formats optional evidence as an empty CSV cell when unavailable. */
    private static String cell(Double value) { return value == null || !Double.isFinite(value) ? "" : Double.toString(value); }
    /** Escapes text from catalogues and engine diagnostics before it enters HTML. */
    private static String escape(String text) { return DetectionReportAstrometry.escapeHtml(text); }
}
