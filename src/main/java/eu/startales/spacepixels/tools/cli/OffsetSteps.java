package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.KnownOffsets;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;

import java.io.File;
import java.io.PrintStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code offsets} command: the known asteroids of a session's reports measured as SpacePixels measures any object,
 * against JPL Horizons' positions for them in the session's saved predictions ({@link KnownOffsets}). Reads no frame
 * unless sub-stacks are asked for; then one frame at a time, keeping only cut-outs. Writes nothing.
 */
final class OffsetSteps {
    private OffsetSteps() { }

    /**
     * One session's offsets: for each known object of its chosen reports with a Horizons orbit in the predictions,
     * every reported position's offset (frame by frame for a track, the saved sub-stacks for a faint mover) and, with
     * {@code subStacks}, a track's offsets in {@value FaintMoverSubStacks#SUB_STACKS} sub-stacks along its fitted
     * motion and a faint mover's when none are saved. The offsets are added to {@code all}, for the summary over the
     * sessions; the entry gives this session's own.
     */
    static Map<String, Object> offsets(WorkspaceSession session, Workspace workspace, String report, boolean subStacks,
                                       List<KnownOffsets.Offset> all, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        ObjectSteps.Selection selection = ObjectSteps.select(session, report);
        if (selection.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
        SolarSystemObjects predictions = SolarSystemStore.load(session.prepared());
        if (predictions == null) {
            return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No saved known-object predictions: run 'solve' first.");
        }
        entry.put("predictions", predictions.observer + ", " + predictions.source + ", fetched " + predictions.fetchedAtUtc);
        try {
            var settings = workspace.settings();
            FitsFileInformation[] files = null;
            List<KnownOffsets.Offset> own = new ArrayList<>();
            List<Map<String, Object>> objects = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (File folder : selection.reports()) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                var reduction = night.reduction().reduction();
                for (ReportedObjects.ReportedObject o : night.report().objects()) {
                    if (!ReportedObjects.KNOWN.equals(o.status()) || !selection.includes(folder, o)) continue;
                    String label = folder.getName() + "#" + o.id();
                    SolarSystemObjects.Body body = KnownOffsets.body(predictions, o.names());
                    if (body == null) {
                        skipped.add(label + " (" + String.join(", ", o.names()) + "): not among the saved predictions.");
                        continue;
                    }
                    if (body.orbitSolution == null) {
                        skipped.add(label + " (" + body.name + "): only a straight-line motion is predicted, no Horizons orbit.");
                        continue;
                    }
                    List<MpcObservation> reported = night.observations(o);
                    if (reduction == null && reported.isEmpty()) {
                        skipped.add(label + ": " + night.reduction().problem());
                        continue;
                    }
                    List<KnownOffsets.Offset> offsets = new ArrayList<>();
                    offsets.addAll(KnownOffsets.offsets(o.id(), body, reported, !o.measured()));
                    String subStackNote = null;
                    if (subStacks && (o.measured() || reported.isEmpty())) {
                        ReportedObjects.ReportedObject moving = o.measured() ? KnownOffsets.withFittedMotion(night.report(), o) : o;
                        if (reduction == null) {
                            subStackNote = "not measured: " + night.reduction().problem();
                        } else if (moving == null || moving.motion() == null) {
                            subStackNote = "no motion to stack along";
                        } else if (!FaintMoverSubStacks.fits(moving, FaintMoverSubStacks.fwhm(night.report()))) {
                            subStackNote = "its path is too long to stack";
                        } else {
                            if (files == null) {
                                try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readHeaders(); }
                            }
                            log.println(session.name() + ": measuring " + o.id() + " in sub-stacks");
                            var measured = FaintMoverSubStacks.measure(night.report(), moving, files, reduction, () -> false);
                            List<MpcObservation> clear = clear(measured);
                            offsets.addAll(KnownOffsets.offsets(o.id(), body, clear, true));
                            int weak = measured == null ? 0 : measured.measurements().size() - clear.size();
                            if (weak > 0) subStackNote = weak + " sub-stack" + (weak == 1 ? " was" : "s were") + " not clear and left out";
                        }
                    }
                    if (offsets.isEmpty()) {
                        skipped.add(label + " (" + body.name + "): no position to compare"
                                + (subStackNote != null ? " (" + subStackNote + ")."
                                : subStacks ? "." : "; --sub-stacks measures a faint mover without saved sub-stacks."));
                        continue;
                    }
                    own.addAll(offsets);
                    objects.add(object(label, o, body, offsets, subStackNote));
                }
            }
            all.addAll(own);
            selection.describe(entry);
            entry.put("objects", objects);
            if (!skipped.isEmpty()) entry.put("skipped", skipped);
            entry.put("summary", summaries(own));
            entry.put("status", "measured");
            return entry;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Offsets could not be measured: " + failure.getMessage());
        }
    }

    /** The observations of the clear sub-stacks of a measurement; none when it was not made. */
    private static List<MpcObservation> clear(FaintMoverSubStacks.Result measured) {
        if (measured == null) return List.of();
        Set<Long> clearTimes = new HashSet<>();
        for (var m : measured.measurements()) if (m.clear()) clearTimes.add(m.midpointMillis());
        return measured.observations().stream().filter(o -> clearTimes.contains(o.midpointMillis())).toList();
    }

    /** One object as output: its name and orbit, its offsets and their mean. */
    private static Map<String, Object> object(String label, ReportedObjects.ReportedObject o, SolarSystemObjects.Body body,
                                              List<KnownOffsets.Offset> offsets, String subStackNote) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("object", label);
        m.put("kind", o.kind());
        m.put("name", body.name);
        m.put("orbit", body.orbitSolution);
        Double sigma3 = offsets.stream().map(KnownOffsets.Offset::prediction3SigmaArcsec).filter(java.util.Objects::nonNull)
                .max(Double::compare).orElse(null);
        if (sigma3 != null) m.put("prediction3SigmaArcsec", value(sigma3));
        if (!offsets.isEmpty() && !offsets.getFirst().predictionGood()) {
            m.put("note", "Horizons' 3-sigma uncertainty exceeds " + KnownOffsets.MAX_PREDICTION_SIGMA3_ARCSEC
                    + "\": left out of the summary.");
        }
        m.put("meanRaArcsec", value(offsets.stream().mapToDouble(KnownOffsets.Offset::raArcsec).average().orElse(Double.NaN)));
        m.put("meanDecArcsec", value(offsets.stream().mapToDouble(KnownOffsets.Offset::decArcsec).average().orElse(Double.NaN)));
        if (subStackNote != null) m.put("subStacks", subStackNote);
        m.put("offsets", offsets.stream().map(OffsetSteps::offset).toList());
        return m;
    }

    /** One offset as output. */
    private static Map<String, Object> offset(KnownOffsets.Offset o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", Instant.ofEpochMilli(o.midpointMillis()).toString());
        m.put("measured", o.subStack() ? "sub-stack" : "frame");
        m.put("raArcsec", value(o.raArcsec()));
        m.put("decArcsec", value(o.decArcsec()));
        m.put("sigmaArcsec", value(o.sigmaArcsec()));
        return m;
    }

    /** The summaries of single frames and of sub-stacks, each only when there are some. */
    static Map<String, Object> summaries(List<KnownOffsets.Offset> offsets) {
        Map<String, Object> m = new LinkedHashMap<>();
        var frames = offsets.stream().filter(o -> !o.subStack()).toList();
        var stacks = offsets.stream().filter(KnownOffsets.Offset::subStack).toList();
        if (!frames.isEmpty()) m.put("singleFrames", summary(frames));
        if (!stacks.isEmpty()) m.put("subStacks", summary(stacks));
        return m;
    }

    /** One summary as output, the outliers with their object and time. */
    private static Map<String, Object> summary(List<KnownOffsets.Offset> offsets) {
        KnownOffsets.Summary s = KnownOffsets.summarize(offsets);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("positions", s.count());
        m.put("objects", offsets.stream().filter(KnownOffsets.Offset::predictionGood).map(KnownOffsets.Offset::name).distinct().count());
        m.put("leftOutForPrediction", offsets.stream().filter(o -> !o.predictionGood()).count());
        m.put("meanRaArcsec", value(s.meanRaArcsec()));
        m.put("meanDecArcsec", value(s.meanDecArcsec()));
        m.put("rmsRaArcsec", value(s.rmsRaArcsec()));
        m.put("rmsDecArcsec", value(s.rmsDecArcsec()));
        m.put("medianTotalArcsec", value(s.medianTotalArcsec()));
        m.put("outliers", s.outliers().stream().map(o -> {
            Map<String, Object> out = new LinkedHashMap<>(offset(o));
            out.put("object", o.object());
            out.put("name", o.name());
            return out;
        }).toList());
        Map<String, Object> clean = new LinkedHashMap<>();
        clean.put("meanRaArcsec", value(s.cleanMeanRaArcsec()));
        clean.put("meanDecArcsec", value(s.cleanMeanDecArcsec()));
        clean.put("rmsRaArcsec", value(s.cleanRmsRaArcsec()));
        clean.put("rmsDecArcsec", value(s.cleanRmsDecArcsec()));
        m.put("withoutOutliers", clean);
        return m;
    }

    /** A value rounded as the command line's output is, or null when it is not a number (none to average). */
    private static Double value(double v) {
        return Double.isFinite(v) ? WorkspaceSession.round(v) : null;
    }
}
