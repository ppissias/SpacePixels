package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinker;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;

import java.io.File;
import java.io.PrintStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code link}, {@code orbit} and {@code coverage} commands: objects followed across nights with
 * {@link NightLinker}, orbits fitted to chosen objects, and where an orbit falls in the workspace's frames.
 */
final class LinkSteps {
    /** Stateless. */
    private LinkSteps() { }

    /** The candidates of the sessions' latest reports (short-trail reports give only their trailed faint movers). */
    static List<NightLinker.Candidate> candidates(Workspace workspace, List<WorkspaceSession> sessions, PrintStream log) throws Exception {
        var s = workspace.settings();
        List<NightLinker.Candidate> all = new ArrayList<>();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            List<File> reports = ObjectSteps.reports(session, null);
            for (File report : reports) {
                boolean trailedOnly = reports.size() > 1 && "trailed".equals(ReportSummary.of(report).get("search"));
                NightLinks.Night night = NightLinks.open(report, s.latitude, s.longitude, s.altitude);
                List<NightLinker.Candidate> found = NightLinker.candidates(night, session.name(), report.getName(),
                        ObjectSteps.scores(report), trailedOnly);
                log.println(session.name() + "/" + report.getName() + ": " + found.size() + " objects");
                all.addAll(found);
            }
        }
        return all;
    }

    /**
     * Links the sessions' objects across nights: the accepted links (mutually best, joint RMS within the gate), the
     * groups they form, and, with {@code control}, how many links chance gives when that session's objects are moved
     * to the other side of its field.
     */
    static Map<String, Object> link(Workspace workspace, List<WorkspaceSession> sessions, NightLinker.Gates gates,
                                    String control, boolean allPairs, PrintStream log) throws Exception {
        List<NightLinker.Candidate> candidates = candidates(workspace, sessions, log);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("gates", gates);
        out.put("objects", candidates.size());
        log.println("Linking " + candidates.size() + " objects...");
        List<NightLinker.Link> links = NightLinker.link(candidates, gates);
        List<NightLinker.Link> accepted = NightLinker.mutuallyBest(links, gates);
        out.put("gatedPairs", links.size());
        out.put("links", accepted.stream().map(LinkSteps::link).toList());
        List<Map<String, Object>> groups = new ArrayList<>();
        for (List<NightLinker.Candidate> group : NightLinker.groups(accepted)) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("nights", group.stream().map(c -> Instant.ofEpochMilli(c.observations().getFirst().midpointMillis()).toString()
                    .substring(0, 10)).distinct().toList());
            g.put("known", group.stream().anyMatch(c -> "known".equals(c.status())));
            g.put("names", group.stream().flatMap(c -> c.names().stream()).distinct().toList());
            g.put("members", group.stream().map(LinkSteps::member).toList());
            groups.add(g);
        }
        out.put("groups", groups);
        if (allPairs) out.put("allGatedPairs", links.stream().map(LinkSteps::link).toList());
        if (control != null) {
            log.println("Control: " + control + "'s objects mirrored about its field centre...");
            List<NightLinker.Link> chance = NightLinker.mutuallyBest(NightLinker.link(NightLinker.mirrored(candidates, control), gates), gates)
                    .stream().filter(l -> l.a().session().equals(control) || l.b().session().equals(control)).toList();
            long real = accepted.stream().filter(l -> l.a().session().equals(control) || l.b().session().equals(control)).count();
            out.put("control", Map.of("session", control, "linksWithItsObjects", real, "chanceLinks", chance.size(),
                    "chance", chance.stream().map(LinkSteps::link).toList()));
        }
        return out;
    }

    private static Map<String, Object> link(NightLinker.Link l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", member(l.a()));
        m.put("b", member(l.b()));
        m.put("days", WorkspaceSession.round(l.days()));
        m.put("predictionOffsetArcmin", WorkspaceSession.round(l.offsetArcmin()));
        m.put("rateArcsecPerHour", List.of(WorkspaceSession.round(l.rateA()), WorkspaceSession.round(l.rateB())));
        m.put("directionDifferenceDegrees", WorkspaceSession.round(l.directionDifference()));
        m.put("jointRmsArcsec", l.jointRmsArcsec() == null ? null : WorkspaceSession.round(l.jointRmsArcsec()));
        if (l.orbit() != null) m.put("orbit", elements(l.orbit()));
        return m;
    }

    private static Map<String, Object> member(NightLinker.Candidate c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", c.key());
        m.put("kind", c.kind());
        m.put("status", c.status());
        m.put("names", c.names());
        if (c.score() != null) m.put("score", WorkspaceSession.round(c.score()));
        if (c.fittedPath()) m.put("positions", "fitted path");
        return m;
    }

    static Map<String, Object> elements(FindOrb.Orbit o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("epoch", o.epochIso());
        m.put("aAu", WorkspaceSession.round(o.a()));
        m.put("e", WorkspaceSession.round(o.e()));
        m.put("iDegrees", WorkspaceSession.round(o.i()));
        m.put("rmsArcsec", WorkspaceSession.round(o.rmsArcsec()));
        return m;
    }

    /** The observations of objects named by key (session/report#id), with their sites, from the workspace's reports. */
    static List<OrbitDetermination.SitedObservation> observations(Workspace workspace, List<String> keys, PrintStream log) throws Exception {
        if (keys.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "Name the objects as session/report#id (from 'link' or 'objects').");
        List<String> sessionNames = keys.stream().map(k -> k.substring(0, Math.max(0, k.indexOf('/')))).distinct().toList();
        List<NightLinker.Candidate> candidates = new ArrayList<>();
        for (String name : sessionNames) {
            WorkspaceSession session = workspace.sessions(List.of(name)).getFirst();
            for (String key : keys) {
                if (!key.startsWith(name + "/")) continue;
                String report = key.substring(key.indexOf('/') + 1, key.indexOf('#'));
                var s = workspace.settings();
                File folder = new File(session.prepared(), report);
                if (!folder.isDirectory()) throw new CliException(CliException.INVALID_INPUT, "No report " + report + " in " + name + ".");
                NightLinks.Night night = NightLinks.open(folder, s.latitude, s.longitude, s.altitude);
                NightLinker.candidates(night, name, report, ObjectSteps.scores(folder), false).stream()
                        .filter(c -> c.key().equals(key)).findFirst().ifPresentOrElse(candidates::add,
                                () -> { throw new CliException(CliException.INVALID_INPUT, "No object " + key + " with positions."); });
            }
        }
        List<OrbitDetermination.SitedObservation> joint = new ArrayList<>();
        for (NightLinker.Candidate c : candidates) for (MpcObservation o : c.observations()) joint.add(new OrbitDetermination.SitedObservation(o, c.site()));
        joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
        return joint;
    }

    /** Fits one orbit to the named objects together, and predicts it at the given times for the workspace's site. */
    static Map<String, Object> orbit(Workspace workspace, List<String> keys, List<String> times, PrintStream log) throws Exception {
        var joint = observations(workspace, keys, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("objects", keys);
        out.put("observations", joint.size());
        out.put("orbit", elements(solution.orbit()));
        ObservingSite site = joint.getFirst().site();
        List<Map<String, Object>> predictions = new ArrayList<>();
        for (String time : times) predictions.add(prediction(solution, Instant.parse(time), site));
        out.put("predictions", predictions);
        return out;
    }

    private static Map<String, Object> prediction(OrbitDetermination.Solution solution, Instant time, ObservingSite site) {
        RecoveryEphemeris.Point p = RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), time, site);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", time.toString());
        if (p == null) { m.put("problem", "no prediction"); return m; }
        m.put("raDegrees", Math.round(p.direction().ra() * 1e6) / 1e6);
        m.put("decDegrees", Math.round(p.direction().dec() * 1e6) / 1e6);
        m.put("motionArcsecPerHour", WorkspaceSession.round(p.motion() * 60)); // the ephemeris gives arcsec per minute
        m.put("positionAngleDegrees", WorkspaceSession.round(p.pa()));
        var e = p.ellipse();
        if (e != null) m.put("uncertainty", Map.of("semiMajorArcmin", WorkspaceSession.round(e.semiMajorArcmin()),
                "semiMinorArcmin", WorkspaceSession.round(e.semiMinorArcmin()), "paDegrees", WorkspaceSession.round(e.paDegrees())));
        return m;
    }

    /**
     * Where the named objects' joint orbit falls in each chosen session's prepared frames: the frames it is inside
     * (with a margin of the uncertainty), the pixel positions at the first and last of them, and the uncertainty.
     */
    static Map<String, Object> coverage(Workspace workspace, List<String> keys, List<WorkspaceSession> sessions, PrintStream log) throws Exception {
        var joint = observations(workspace, keys, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("objects", keys);
        out.put("orbit", elements(solution.orbit()));
        List<Map<String, Object>> found = new ArrayList<>();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null || session.prepared() == null) continue;
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readFiles(); }
            var resolved = WcsSolutionResolver.resolve(null, files, PlateSolutionCorrection.load(session.prepared()));
            if (resolved == null) continue;
            var wcs = resolved.getTransformer();
            List<Map<String, Object>> inside = new ArrayList<>();
            for (FitsFileInformation file : files) {
                Instant mid = Instant.ofEpochMilli(file.getObservationTimestamp() + file.getExposureDurationMillis() / 2);
                RecoveryEphemeris.Point p = RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), mid, site);
                if (p == null) continue;
                double[] px = wcs.skyToPixel(p.direction().ra(), p.direction().dec());
                if (px == null) continue;
                if (px[0] < 0 || px[1] < 0 || px[0] >= file.getSizeWidth() || px[1] >= file.getSizeHeight()) continue;
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("frame", file.getFileName());
                f.put("time", mid.toString());
                f.put("x", WorkspaceSession.round(px[0]));
                f.put("y", WorkspaceSession.round(px[1]));
                if (p.ellipse() != null) f.put("uncertaintySemiMajorArcmin", WorkspaceSession.round(p.ellipse().semiMajorArcmin()));
                inside.add(f);
            }
            if (inside.isEmpty()) continue;
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("session", session.name());
            s.put("framesInside", inside.size());
            s.put("frames", files.length);
            s.put("first", inside.getFirst());
            s.put("last", inside.getLast());
            found.add(s);
        }
        out.put("sessions", found);
        return out;
    }
}
