package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Track;
import com.google.gson.GsonBuilder;
import io.github.ppissias.jtransient.core.*;
import io.github.ppissias.jtransient.photometry.*;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import java.io.*;
import java.time.Instant;
import java.util.*;

/** Shared report identities and frame selection; never mutates the engine result. */
final class ReportData {
    /** The data file's name in a report folder. */
    static final String FILE_NAME = "report-data.json";

    /**
     * One export finding with stable compatibility IDs/text; category semantics resolve through its ID.
     * {@code faintSearchDetections} counts the finding's detections from the faint-streak search, null when none (so
     * the field is absent from the JSON).
     */
    record Finding(String id, String category, String anchor, double x, double y,
                   Double raDegrees, Double decDegrees, List<Integer> frames, Integer starId, String tier,
                   Integer faintSearchDetections, List<eu.startales.spacepixels.detection.FindingOverlay.Position> positions) {
        /** Resolves category behavior without parsing a display label or creating another identity. */
        FindingCategory categoryDescriptor() { return FindingCategory.fromId(id); }
    }

    final List<Finding> findings;
    final Set<Integer> rejectedFrames;
    /** The frames the user excluded, zero-based; empty when none. */
    private final List<Integer> userExcludedFrames = new ArrayList<>();
    /** Quality control's uneven-sky measure: the limit and each frame's value (null when not measured). */
    private Map<String, Object> skyStructure;
    final List<StarLightCurve> variableCandidates;
    final ReportInclusion inclusion;
    final String generatedAtUtc = Instant.now().toString();
    final Map<String, eu.startales.spacepixels.report.lookup.StreakTrackObservation> streakObservations;
    private final int totalFrames;
    private final eu.startales.spacepixels.config.VariableStarReportOptions variableStarOptions;
    private final Map<Integer, Finding> variablesByStar;
    private final Map<String, Finding> findingsById;
    private final List<FaintMoverPresentation.Entry> faintMovers;
    private final Map<String, Object> faintMoverSearch;
    private final List<FaintMoverPresentation.Entry> trailedFaintMovers;
    private final Map<String, Object> trailedFaintMoverSearch;
    /** The quality-control registration check, or null when it did not run. */
    private final Map<String, Object> registrationCheck;
    private final Map<String, Object> transparencyCheck;
    private final Map<String, Object> starWidth;
    private final List<RescueTrackAssociations.Match> rescueAssociations;
    private final KnownSolarSystemReport.Summary knownSolarSystem;
    /** Sky catalogue provenance captured at run admission (release, epoch, source); null when no catalogue existed. */
    private final Map<String, Object> skyCatalogueProvenance;
    /** Plate correction provenance captured at run admission (release, fit timestamp, enabled); null when absent. */
    private final Map<String, Object> plateCorrectionProvenance;
    private final List<eu.startales.spacepixels.detection.SavedReportOverlays.FrameIdentity> inputFrames;
    /** The rectangles left out of detection, each {x, y, width, height} in frame pixels; empty for none. */
    private final List<Map<String, Integer>> excludedAreas = new ArrayList<>();
    private final List<eu.startales.spacepixels.detection.VariableStarOverlay.Candidate> variableMarkers;

    private ReportData(DetectionReportContext context, PipelineTelemetry telemetry, VariableStarAnalysis variables,
                       List<ResidualTransientAnalysis.CommonMotionGroup> groups, ReportInclusion inclusion) {
        this.inclusion = inclusion;
        inputFrames = eu.startales.spacepixels.detection.SavedReportOverlays.identities(context.fitsFiles);
        if (context.dataArea != null) {
            for (int[] r : context.dataArea.excludedRectangles()) {
                var area = new LinkedHashMap<String, Integer>();
                area.put("x", r[0]); area.put("y", r[1]); area.put("width", r[2]); area.put("height", r[3]);
                excludedAreas.add(area);
            }
        }
        variableStarOptions = context.settings.getVariableStarReportOptions();
        faintMovers = context.faintMoverPresentation;
        faintMoverSearch = FaintMoverPresentation.search(context, context.faintMoverFindings.get(0));
        trailedFaintMovers = context.trailedFaintMoverPresentation;
        trailedFaintMoverSearch = FaintMoverPresentation.search(context, context.faintMoverFindings.get(1));
        registrationCheck = RegistrationCheckSection.data(telemetry);
        transparencyCheck = TransparencyCheckSection.data(telemetry);
        starWidth = StarWidthPresentation.data(telemetry);
        rescueAssociations = context.rescueAssociations;
        knownSolarSystem = context.knownSolarSystem;
        var sessionCat = context.catalogue() == null ? null : context.catalogue().catalogue;
        if (sessionCat != null) {
            var catInfo = new LinkedHashMap<String, Object>();
            catInfo.put("gaiaRelease", sessionCat.gaiaRelease().code());
            catInfo.put("gaiaEpochYears", sessionCat.gaiaEpochYears());
            if (sessionCat.starSource != null) catInfo.put("starSource", sessionCat.starSource);
            skyCatalogueProvenance = catInfo;
        } else {
            skyCatalogueProvenance = null;
        }
        var runCorrection = context.runContext == null ? null : context.runContext.correction();
        if (runCorrection != null) {
            var corrInfo = new LinkedHashMap<String, Object>();
            corrInfo.put("gaiaRelease", runCorrection.gaiaRelease().code());
            if (runCorrection.fittedAtUtc != null) corrInfo.put("fittedAtUtc", runCorrection.fittedAtUtc);
            corrInfo.put("enabled", runCorrection.enabled);
            if (runCorrection.solutionKey != null) corrInfo.put("solutionKey", runCorrection.solutionKey);
            plateCorrectionProvenance = corrInfo;
        } else {
            plateCorrectionProvenance = null;
        }
        totalFrames = context.rawFrames.size();
        Set<Integer> rejected = new HashSet<>(UnclassifiedTransientSectionWriter.rejectedFrameIndices(telemetry));
        if (telemetry != null) for (var frame : telemetry.frameQualityStats) if (frame.rejected) rejected.add(frame.frameIndex);
        rejectedFrames = Set.copyOf(rejected);
        if (telemetry != null) {
            userExcludedFrames.addAll(telemetry.userExcludedFrames);
            if (Double.isFinite(telemetry.qualityThresholds.skyStructureLimit)) {
                var structure = new LinkedHashMap<String, Object>();
                structure.put("limit", round2(telemetry.qualityThresholds.skyStructureLimit));
                List<Double> values = new ArrayList<>();
                List<Integer> uneven = new ArrayList<>();
                for (var frame : telemetry.frameQualityStats) {
                    values.add(Double.isFinite(frame.skyStructure) ? round2(frame.skyStructure) : null);
                    if (frame.unevenSky) uneven.add(frame.frameIndex + 1);
                }
                structure.put("unevenFrames", uneven);
                structure.put("perFrame", values);
                skyStructure = structure;
            }
        }
        List<Finding> output = new ArrayList<>();
        tracks(output, context, context.movingTargets);
        // Faint movers follow the moving-object tracks, as on the Overview.
        for (var candidate : faintMovers) {
            add(output, context, candidate.id(), candidate.x(), candidate.y(), List.of(), null, "Unverified");
        }
        for (var candidate : trailedFaintMovers) {
            add(output, context, candidate.id(), candidate.x(), candidate.y(), List.of(), null, "Unverified");
        }
        tracks(output, context, context.streakTracks);
        tracks(output, context, context.singleStreaks);
        for (int i = 0; i < context.anomalies.size(); i++) {
            var a = context.anomalies.get(i);
            if (a != null && a.object != null) add(output, context, FindingCategory.ANOMALY.id(i + 1), a.object.x, a.object.y, List.of(a.object), null, null);
        }
        for (int i = 0; i < context.slowMoverCandidates.size(); i++) {
            var a = context.slowMoverCandidates.get(i);
            add(output, context, FindingCategory.SLOW_MOVER.id(i + 1), a.x, a.y, List.of(), null, "Candidate");
        }
        for (int i = 0; i < context.localRescueCandidates.size(); i++) {
            var a = context.localRescueCandidates.get(i);
            addPoints(output, context, FindingCategory.LOCAL_RESCUE.id(i + 1), a.points);
        }
        for (int i = 0; i < context.localActivityClusters.size(); i++) {
            var a = context.localActivityClusters.get(i);
            addPoints(output, context, FindingCategory.LOCAL_ACTIVITY.id(i + 1), a.points);
        }
        List<StarLightCurve> candidates = new ArrayList<>();
        if (FindingCategory.VARIABLE_STAR.included(inclusion) && variables != null && variables.readiness != null && variables.readiness.allowsScoring()) {
            var presentation = context.variablePresentation(variables);
            candidates.addAll(presentation.identities);
            for (StarLightCurve star : presentation.ordered) {
                if (star.tier == VariabilityTier.HIGH_CONFIDENCE || star.tier == VariabilityTier.POSSIBLE) {
                    int number = presentation.number(star);
                    List<Integer> frames = new ArrayList<>();
                    for (int j = 0; j < variables.frames.size() && j < star.flags.length; j++) {
                        if (star.flags[j] == 0 && Double.isFinite(star.deltaMag[j])) frames.add(variables.frames.get(j).frameIndex + 1);
                    }
                    add(output, context, FindingCategory.VARIABLE_STAR.id(number), star.x, star.y, List.of(), star.id, star.tier.name());
                    Finding f = output.remove(output.size() - 1);
                    output.add(new Finding(f.id, f.category, FindingCategory.VARIABLE_STAR.anchor(number, presentation.hasCard(star)),
                            f.x, f.y, f.raDegrees, f.decDegrees, List.copyOf(frames), star.id, f.tier, f.faintSearchDetections, f.positions));
                }
            }
        }
        // The likely artifacts come after the variable stars, in report order.
        for (int i = 0; i < context.cameraFixedGroups.size(); i++) {
            addPoints(output, context, FindingCategory.CAMERA_FIXED.id(i + 1), context.cameraFixedGroups.get(i).points);
        }
        for (int i = 0; i < groups.size(); i++) {
            addPoints(output, context, FindingCategory.COMMON_MOTION.id(i + 1), groups.get(i).sources.stream().flatMap(List::stream).toList());
        }
        variableCandidates = List.copyOf(candidates);
        variableMarkers = eu.startales.spacepixels.detection.VariableStarOverlay.fromCandidates(variableCandidates, context.fitsFiles,
                context.astrometryContext == null ? null : context.astrometryContext.getTransformer(),context.catalogue().catalogue).getCandidates();
        variablesByStar = new HashMap<>();
        for (var f : output) if (f.starId != null) variablesByStar.put(f.starId, f);
        findings = List.copyOf(output);
        findingsById = new HashMap<>();
        for (Finding finding : findings) findingsById.put(finding.id(), finding);
        var observations = new LinkedHashMap<String, eu.startales.spacepixels.report.lookup.StreakTrackObservation>();
        for (var track : context.streakTracks) {
            String id = context.trackFindings.id(track);
            observations.put(id, eu.startales.spacepixels.report.lookup.StreakTrackObservation.capture(id, context.astrometryContext, track));
        }
        streakObservations = Collections.unmodifiableMap(observations);
    }

    static ReportData create(DetectionReportContext context, PipelineTelemetry telemetry, VariableStarAnalysis variables,
                             List<ResidualTransientAnalysis.CommonMotionGroup> groups, ReportInclusion inclusion) {
        return new ReportData(context, telemetry, variables, groups, inclusion);
    }

    /** Numbers track findings through the shared category contract without changing engine order. */
    private static void tracks(List<Finding> out, DetectionReportContext context, List<Track> tracks) {
        for (Track track : tracks) addPoints(out, context, context.trackFindings.id(track), track.points);
    }

    /** Chooses category-owned representative coordinates while keeping frame associations unchanged. */
    private static void addPoints(List<Finding> out, DetectionReportContext c, String id, List<DetectedObject> points) {
        if (points == null || points.isEmpty()) return;
        double x = 0, y = 0;
        for (var p : points) { x += p.x; y += p.y; }
        boolean centroid = FindingCategory.fromId(id).usesCentroid();
        add(out, c, id, centroid ? x / points.size() : points.get(0).x, centroid ? y / points.size() : points.get(0).y, points, null, null);
    }

    /** Adds one finding with category-owned labels/anchors and the export's resolved sky coordinates. */
    private static void add(List<Finding> out, DetectionReportContext c, String id, double x, double y,
                            List<DetectedObject> points, Integer starId, String tier) {
        Double ra = null, dec = null;
        if (c.astrometryContext != null && c.astrometryContext.getTransformer() != null) {
            var sky = c.astrometryContext.getTransformer().pixelToSky(x, y);
            if (sky != null && Double.isFinite(sky.getRaDegrees()) && Double.isFinite(sky.getDecDegrees())) {
                ra = sky.getRaDegrees(); dec = sky.getDecDegrees();
            }
        }
        List<Integer> frames = points.stream().map(p -> p.sourceFrameIndex + 1).distinct().sorted().toList();
        int faint = (int) points.stream().filter(p -> p.fromFaintStreakSearch).count();
        FindingCategory category = FindingCategory.fromId(id);
        out.add(new Finding(id, category.label(), category.anchor(category.number(id)),
                x, y, ra, dec, frames, starId, tier, faint > 0 ? faint : null,
                eu.startales.spacepixels.detection.FindingOverlay.positions(points)));
    }

    Finding variable(int starId) { return variablesByStar.get(starId); }

    /** Returns a registered finding, detecting a writer/model numbering mismatch instead of emitting a broken link. */
    Finding finding(FindingCategory category, int number) {
        return Objects.requireNonNull(findingsById.get(category.id(number)), "Unregistered finding " + category.id(number));
    }

    List<Integer> sample(Set<Integer> mandatory, int limit) {
        List<Integer> kept = new ArrayList<>();
        for (int i = 0; i < totalFrames; i++) if (!rejectedFrames.contains(i)) kept.add(i);
        Set<Integer> required = new HashSet<>();
        for (int i = 0; i < kept.size(); i++) if (mandatory.contains(kept.get(i))) required.add(i);
        return DetectionReportGenerator.getRepresentativeSequence(kept.size(), required, limit).stream().map(kept::get).toList();
    }

    List<Integer> neighbours(int index) {
        List<Integer> selected = new ArrayList<>();
        for (int i = index - 1; i >= 0; i--) if (!rejectedFrames.contains(i)) { selected.add(i); break; }
        if (index >= 0 && index < totalFrames && !rejectedFrames.contains(index)) selected.add(index);
        for (int i = index + 1; i < totalFrames; i++) if (!rejectedFrames.contains(i)) { selected.add(i); break; }
        return selected;
    }

    private static double round2(double value) {
        return Math.round(value * 100) / 100.0;
    }

    void writeJson(File directory) throws IOException {
        var data = new LinkedHashMap<String, Object>();
        data.put("schemaVersion", 1); data.put("generatedAtUtc", generatedAtUtc);
        data.put("spacePixelsVersion", ReportPresentation.version("spacepixels"));
        data.put("jTransientVersion", ReportPresentation.version("jtransient"));
        data.put("frameCount", totalFrames);
        data.put("inputFrames", inputFrames);
        data.put("frameNumbering", "one-based; empty frames on stack candidates means per-frame evidence is unavailable");
        data.put("rejectedFrames", rejectedFrames.stream().sorted().map(i -> i + 1).toList());
        if (!userExcludedFrames.isEmpty()) data.put("excludedFrames", userExcludedFrames.stream().sorted().map(i -> i + 1).toList());
        if (skyStructure != null) data.put("skyStructure", skyStructure);
        if (!excludedAreas.isEmpty()) data.put("excludedAreas", excludedAreas);
        if (starWidth != null) data.put("starWidth", starWidth);
        if (registrationCheck != null) data.put("registrationCheck", registrationCheck);
        if (transparencyCheck != null) data.put("transparencyCheck", transparencyCheck);
        var groups = new LinkedHashMap<String, Boolean>();
        groups.put("anomalies", inclusion.anomalies); groups.put("slowMovers", inclusion.slowMovers);
        groups.put("localRescue", inclusion.localRescue); groups.put("localActivity", inclusion.localActivity);
        groups.put("commonMotion", inclusion.commonMotion); groups.put("cameraFixed", inclusion.cameraFixed);
        groups.put("variableStars", inclusion.variableStars);
        if (faintMoverSearch != null) groups.put("faintMovers", inclusion.faintMovers);
        if (trailedFaintMoverSearch != null) groups.put("trailedFaintMovers", inclusion.trailedFaintMovers);
        data.put("includedGroups", groups); data.put("findings", findings);
        data.put("variableMarkers", variableMarkers);
        if (faintMoverSearch != null) {
            data.put("faintMoverSearch", faintMoverSearch);
            data.put("faintMovers", faintMovers);
        }
        if (trailedFaintMoverSearch != null) {
            data.put("trailedFaintMoverSearch", trailedFaintMoverSearch);
            data.put("trailedFaintMovers", trailedFaintMovers);
        }
        data.put("streakObservations", streakObservations);
        if (!rescueAssociations.isEmpty()) data.put("rescueAssociations", rescueAssociations);
        if (knownSolarSystem != null) data.put("knownSolarSystem", knownSolarSystem);
        if (skyCatalogueProvenance != null) data.put("skyCatalogue", skyCatalogueProvenance);
        if (plateCorrectionProvenance != null) data.put("plateCorrection", plateCorrectionProvenance);
        data.put("variableStarPresentation", variableStarOptions);
        try (var file = new AtomicReportFile(new File(directory, FILE_NAME))) {
            new GsonBuilder().setPrettyPrinting().create().toJson(data, file.writer()); file.commit();
        }
    }
}
