package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinker;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.PredictionReach;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.mpc.TargetedSearch.PathFrame;
import eu.startales.spacepixels.mpc.TargetedSearch.SessionPath;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import io.github.ppissias.jtransient.core.PathSearch;

import java.io.File;
import java.io.PrintStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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

    /**
     * The candidates of the sessions' latest covering reports (tracks, point and trailed movers resolved independently);
     * the selections' notes go into {@code notes}, each with its session.
     */
    static List<NightLinker.Candidate> candidates(Workspace workspace, List<WorkspaceSession> sessions, List<String> notes,
                                                  PrintStream log) throws Exception {
        var s = workspace.settings();
        List<NightLinker.Candidate> all = new ArrayList<>();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            ObjectSteps.Selection selection = ObjectSteps.select(session, null);
            for (String note : selection.notes()) {
                log.println(session.name() + ": " + note);
                notes.add(session.name() + ": " + note);
            }
            for (File report : selection.reports()) {
                NightLinks.Night night = NightLinks.open(report, s.latitude, s.longitude, s.altitude);
                List<NightLinker.Candidate> found = NightLinker.candidates(night, session.name(), report.getName(),
                        ObjectSteps.scores(report), o -> selection.includes(report, o));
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
        List<String> notes = new ArrayList<>();
        List<NightLinker.Candidate> candidates = candidates(workspace, sessions, notes, log);
        Map<String, Object> out = new LinkedHashMap<>();
        if (!notes.isEmpty()) out.put("reportNotes", notes);
        out.put("gates", gates);
        out.put("objects", candidates.size());
        log.println("Linking " + candidates.size() + " objects...");
        List<NightLinker.Link> links = NightLinker.link(candidates, gates);
        List<NightLinker.Link> accepted = NightLinker.mutuallyBest(links, gates);
        out.put("gatedPairs", links.size());
        out.put("links", accepted.stream().map(LinkSteps::link).toList());
        NightLinker.Grouping grouping = NightLinker.group(accepted, gates);
        List<Map<String, Object>> groups = new ArrayList<>();
        for (List<NightLinker.Candidate> group : grouping.groups()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("nights", group.stream().map(c -> Instant.ofEpochMilli(c.observations().getFirst().midpointMillis()).toString()
                    .substring(0, 10)).distinct().toList());
            g.put("known", group.stream().anyMatch(c -> "known".equals(c.status())));
            g.put("names", group.stream().flatMap(c -> c.names().stream()).distinct().toList());
            g.put("members", group.stream().map(LinkSteps::member).toList());
            groups.add(g);
        }
        out.put("groups", groups);
        List<Map<String, Object>> conflicts = new ArrayList<>();
        for (NightLinker.Conflict conflict : grouping.conflicts()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("reason", conflict.reason());
            if (!conflict.conflictingReports().isEmpty()) c.put("conflictingReports", conflict.conflictingReports());
            if (conflict.jointRmsArcsec() != null) c.put("jointRmsArcsec", WorkspaceSession.round(conflict.jointRmsArcsec()));
            c.put("members", conflict.members().stream().map(LinkSteps::member).toList());
            c.put("links", conflict.links().stream().map(LinkSteps::link).toList());
            conflicts.add(c);
        }
        out.put("conflicts", conflicts);
        if (allPairs) out.put("allGatedPairs", links.stream().map(LinkSteps::link).toList());
        if (control != null) {
            log.println("Control: " + control + "'s objects mirrored about its field centre...");
            List<NightLinker.Link> chance = NightLinker.mutuallyBest(NightLinker.link(NightLinker.mirrored(candidates, control), gates, control), gates)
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

    /**
     * What an orbit is fitted to: detections named by key (session/report#id) and, from a linked object's file
     * ({@code object}, else null), its measured places on other nights.
     */
    record Target(List<String> keys, List<OrbitDetermination.SitedObservation> places, String object) {
        static Target of(List<String> keys) {
            return new Target(keys, List.of(), null);
        }
    }

    /** The target's observations, with their sites: the detections from the workspace's reports and its places. */
    static List<OrbitDetermination.SitedObservation> observations(Workspace workspace, Target target, PrintStream log) throws Exception {
        List<OrbitDetermination.SitedObservation> joint = observations(workspace, target.keys(), log);
        joint.addAll(target.places());
        joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
        return joint;
    }

    /**
     * The observations of objects named by key (session/report#id), with their sites, from the workspace's reports: the
     * positions the linker takes for each ({@link NightLinker#positions}), each report opened once.
     */
    static List<OrbitDetermination.SitedObservation> observations(Workspace workspace, List<String> keys, PrintStream log) throws Exception {
        if (keys.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "Name the objects as session/report#id (from 'link' or 'objects').");
        var s = workspace.settings();
        Map<String, WorkspaceSession> sessions = new HashMap<>();
        Map<File, NightLinks.Night> nights = new HashMap<>();
        Map<File, Map<String, double[]>> scores = new HashMap<>();
        List<OrbitDetermination.SitedObservation> joint = new ArrayList<>();
        for (String key : keys) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            if (slash < 0 || hash < slash) throw new CliException(CliException.INVALID_INPUT, "Not an object key (session/report#id): " + key);
            String name = key.substring(0, slash), report = key.substring(slash + 1, hash);
            WorkspaceSession session = sessions.get(name);
            if (session == null) {
                session = workspace.sessions(List.of(name)).getFirst();
                sessions.put(name, session);
            }
            File folder = new File(session.prepared(), report);
            if (!folder.isDirectory()) throw new CliException(CliException.INVALID_INPUT, "No report " + report + " in " + name + ".");
            NightLinks.Night night = nights.get(folder);
            if (night == null) {
                night = NightLinks.open(folder, s.latitude, s.longitude, s.altitude);
                nights.put(folder, night);
                scores.put(folder, ObjectSteps.scores(folder));
            }
            String id = key.substring(hash + 1);
            ReportedObjects.ReportedObject o = night.object(id);
            NightLinker.Positions positions = o == null ? null : NightLinker.positions(night, o, scores.get(folder).get(id));
            if (positions == null) throw new CliException(CliException.INVALID_INPUT, "No object " + key + " with positions.");
            for (MpcObservation m : positions.observations()) joint.add(new OrbitDetermination.SitedObservation(m, night.site()));
        }
        joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
        return joint;
    }

    /** Fits one orbit to the named objects together, and predicts it at the given times for the workspace's site. */
    static Map<String, Object> orbit(Workspace workspace, Target target, List<String> times, PrintStream log) throws Exception {
        List<Instant> at = new ArrayList<>();
        for (String time : times) {
            try {
                at.add(Instant.parse(time));
            } catch (java.time.format.DateTimeParseException notATime) {
                throw new CliException(CliException.INVALID_INPUT, "--at takes UTC times such as 2022-09-07T05:00:00Z, not " + time + ".");
            }
        }
        var joint = observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        Map<String, Object> out = new LinkedHashMap<>();
        describe(out, target, solution);
        out.put("observations", joint.size());
        out.put("orbit", elements(solution.orbit()));
        var ws = workspace.settings();
        ObservingSite forecastSite = ObservingSite.fromConfiguration(ws.latitude, ws.longitude, ws.altitude);
        out.put("forecastSite", forecastSiteLabel(ws, forecastSite));
        List<Map<String, Object>> predictions = new ArrayList<>();
        for (Instant time : at) predictions.add(prediction(solution, time, forecastSite));
        out.put("predictions", predictions);
        return out;
    }

    /** Non-coordinate label describing the effective observer site used for {@code orbit --at} forecasts. */
    static String forecastSiteLabel(Workspace.Settings settings, ObservingSite site) {
        if (site == null) return "geocentric";
        String code = settings == null || settings.observatoryCode == null
                ? "" : settings.observatoryCode.trim().toUpperCase(java.util.Locale.ROOT);
        return code.isEmpty() ? "workspace site" : "IAU code " + code;
    }

    /** What the orbit was fitted to: the objects, and the linked object's places with how far each lies from the orbit. */
    private static void describe(Map<String, Object> out, Target target, OrbitDetermination.Solution solution) {
        if (target.object() != null) out.put("object", target.object());
        out.put("objects", target.keys());
        if (target.object() == null) return;
        List<Map<String, Object>> places = new ArrayList<>();
        List<Double> residuals = LinkedObjects.residuals(solution, target.places());
        for (int i = 0; i < target.places().size(); i++) {
            var o = target.places().get(i).observation();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", Instant.ofEpochMilli(o.midpointMillis()).toString());
            m.put("uncertaintyArcsec", WorkspaceSession.round(o.rmsRaArcsec()));
            m.put("residualArcsec", residuals.get(i));
            places.add(m);
        }
        out.put("places", places);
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
     * Where the named objects' joint orbit falls in each chosen session's prepared frames: the frames its predicted
     * position lies on (no margin for the uncertainty: a session the prediction only reaches within its uncertainty is
     * not listed), the pixel positions at the first and last of them, and the uncertainty.
     */
    static Map<String, Object> coverage(Workspace workspace, Target target, List<WorkspaceSession> sessions, PrintStream log) throws Exception {
        var joint = observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        Map<String, Object> out = new LinkedHashMap<>();
        describe(out, target, solution);
        out.put("orbit", elements(solution.orbit()));
        List<Map<String, Object>> found = new ArrayList<>();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            SessionPath path = path(solution, workspace, site, session);
            if (path == null || (path.frames().isEmpty() && path.excluded() == 0)) continue;
            found.add(coverageEntry(session.name(), path, solution));
        }
        out.put("sessions", found);
        return out;
    }

    /** Coverage entry for one session path, delegating default search eligibility to {@link TargetedSearch#plan}. */
    static Map<String, Object> coverageEntry(String sessionName, SessionPath path, OrbitDetermination.Solution solution) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("session", sessionName);
        s.put("framesInside", path.frames().size());
        if (path.excluded() > 0) s.put("framesExcluded", path.excluded());
        s.put("frames", path.files().length);
        if (!path.frames().isEmpty()) {
            s.put("first", frame(path.frames().getFirst()));
            s.put("last", frame(path.frames().getLast()));
        }
        TargetedSearch.Plan plan = TargetedSearch.plan(path, solution, null, false);
        if (plan.refusal() == null) {
            s.put("prediction", SEARCHABLE);
        } else {
            if (!path.frames().isEmpty() && Double.isFinite(plan.uncertaintyArcsec())
                    && plan.uncertaintyArcsec() > SEARCHED_UNCERTAINTY_ARCSEC) {
                s.put("prediction", reach(path).verdict());
            } else {
                s.put("prediction", NOT_SEARCHABLE);
            }
            s.put("refusal", plan.refusal());
        }
        if (Double.isFinite(plan.uncertaintyArcsec()) && plan.uncertaintyArcsec() > 0) {
            s.put("uncertaintyArcsec", WorkspaceSession.round(plan.uncertaintyArcsec()));
        }
        return s;
    }

    /** A prediction the path search covers ({@code recover}, and {@code board} where the object was not detected). */
    static final String SEARCHABLE = "searchable";
    /** A prediction too uncertain to search, whose uncertainty circle still fits in the largest cut-out. */
    static final String LOOKABLE = "lookable";
    /** A prediction that could be anywhere in the frame or beyond: {@code board} gives it no cut-out. */
    static final String TOO_UNCERTAIN = "too uncertain";
    /** A session where the default targeted search cannot run (fewer than 3 usable frames, no uncertainty ensemble, too many motions, etc.). */
    static final String NOT_SEARCHABLE = "not searchable";
    /** The largest uncertainty, in arcseconds, that the path search covers: the rule shared with the Follow-up planner. */
    static final double SEARCHED_UNCERTAINTY_ARCSEC = eu.startales.spacepixels.mpc.PredictionReach.SEARCHABLE_ARCSEC;

    /**
     * How far an orbit's prediction can be followed in a session: its largest uncertainty over the frames on the path
     * (the semi-major axis of the error ellipse), in arcseconds and in the frames' pixels, and whether that is
     * {@value #SEARCHABLE} (up to {@value #SEARCHED_UNCERTAINTY_ARCSEC}"), {@value #LOOKABLE} (its circle fits in the
     * largest cut-out) or {@value #TOO_UNCERTAIN}.
     */
    record Reach(String verdict, double uncertaintyArcsec, double uncertaintyPixels, double scaleArcsec) { }

    /** The reach of a session path with at least one frame. */
    static Reach reach(SessionPath path) {
        var middle = path.frames().get(path.frames().size() / 2);
        double scale = TargetedSearch.scaleArcsec(path.wcs(), middle.x(), middle.y());
        double arcsec = TargetedSearch.uncertaintyArcsec(path);
        double pixels = arcsec / scale;
        String verdict = arcsec <= SEARCHED_UNCERTAINTY_ARCSEC ? SEARCHABLE
                : pixels <= eu.startales.spacepixels.board.Board.LOOKABLE_UNCERTAINTY_PIXELS ? LOOKABLE : TOO_UNCERTAIN;
        return new Reach(verdict, arcsec, pixels, scale);
    }

    /**
     * Where an orbit falls in a prepared session's frames ({@link TargetedSearch#path}), seen from the session's own site
     * (its frames' headers, else the workspace's site, else {@code fallback}); null for an unprepared or unsolved session.
     * Frames the user excluded are left out of the path, and counted; the others keep their numbers.
     */
    static SessionPath path(OrbitDetermination.Solution solution, Workspace workspace, ObservingSite fallback,
                            WorkspaceSession session) throws Exception {
        if (session.prepared() == null) return null;
        var s = workspace.settings();
        return TargetedSearch.path(solution, session.prepared(), s.latitude, s.longitude, s.altitude, fallback);
    }

    private static Map<String, Object> frame(PathFrame p) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("frame", p.file().getFileName());
        f.put("time", p.time().toString());
        f.put("x", WorkspaceSession.round(p.x()));
        f.put("y", WorkspaceSession.round(p.y()));
        if (p.semiMajorArcmin() != null) f.put("uncertaintySemiMajorArcmin", WorkspaceSession.round(p.semiMajorArcmin()));
        return f;
    }

    /**
     * Searches one session for the named objects along their joint orbit ({@link #search}) and gives the result as
     * {@code recover} prints it.
     */
    static Map<String, Object> recover(Workspace workspace, Target target, WorkspaceSession session, Double radiusArcsec,
                                       boolean wholeEllipse, PrintStream log) throws Exception {
        return recover(workspace, target, session, radiusArcsec, wholeEllipse, false, log);
    }

    /**
     * As {@link #recover(Workspace, Target, WorkspaceSession, Double, boolean, PrintStream)}; with {@code save}, a
     * clearly found result is saved into the {@code --object} object file as a recovered visit and its measured places
     * ({@link LinkedObjects#saveRecovery}), so no board is needed to keep it. Anything else is refused.
     */
    static Map<String, Object> recover(Workspace workspace, Target target, WorkspaceSession session, Double radiusArcsec,
                                       boolean wholeEllipse, boolean save, PrintStream log) throws Exception {
        if (save && (target.object() == null || target.object().isBlank())) {
            throw new CliException(CliException.NEEDS_OPTION, "recover --save needs --object <name> so the recovered places are saved in that object's file.");
        }
        if (session.prepared() == null) throw new CliException(CliException.NEEDS_OPTION, session.name() + " is not prepared.");
        var joint = observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        SessionPath onPath = path(solution, workspace, site, session);
        if (onPath == null) throw new CliException(CliException.NEEDS_OPTION, session.name() + " has no plate solution: run 'solve'.");
        TargetedSearch.Result r = search(workspace, session, onPath, solution, radiusArcsec, wholeEllipse, log);
        Map<String, Object> out = new LinkedHashMap<>();
        describe(out, target, solution);
        out.put("orbit", elements(solution.orbit()));
        out.put("session", session.name());
        out.put("framesOnPath", r.framesOnPath());
        if (onPath.excluded() > 0) out.put("framesExcluded", onPath.excluded());
        if (r.area() == null) {
            out.put("verdict", r.verdict());
            return savedOnly(out, save, session, r.verdict());
        }
        Map<String, Object> area = new LinkedHashMap<>();
        area.put("semiMajorArcsec", WorkspaceSession.round(r.area().semiMajorArcsec()));
        area.put("semiMinorArcsec", WorkspaceSession.round(r.area().semiMinorArcsec()));
        area.put("paDegrees", WorkspaceSession.round(r.area().paDegrees()));
        out.put("searchArea", area);
        out.put("motions", r.motions());
        out.put("offsets", r.offsets());
        if (r.beyondLimit()) out.put("beyondSearchLimit", true);
        out.put("uncertaintySemiMajorArcsec", WorkspaceSession.round(r.uncertaintyArcsec()));
        out.put("starWidthPixels", WorkspaceSession.round(r.starWidthPixels()));
        if (r.snr() == null) { out.put("verdict", r.verdict()); return savedOnly(out, save, session, r.verdict()); }
        out.put("snr", WorkspaceSession.round(r.snr()));
        out.put("offsetArcsec", WorkspaceSession.round(r.offsetArcsec()));
        out.put("controlSnr", r.controlSnr().stream().map(WorkspaceSession::round).toList());
        if (!TargetedSearch.CONTROLS_BESIDE.equals(r.controls())) out.put("controls", r.controls());
        out.put("verdict", r.verdict());
        List<PathFrame> all = onPath.frames();
        int centreIndex = all.size() / 2;
        FitsFileInformation middle = r.centre().file();
        double[] at = r.at(centreIndex);
        var found = onPath.wcs().pixelToSky(at[0], at[1]);
        Map<String, Object> position = new LinkedHashMap<>();
        position.put("frame", middle.getFileName());
        position.put("time", r.centre().time().toString());
        position.put("x", WorkspaceSession.round(at[0]));
        position.put("y", WorkspaceSession.round(at[1]));
        position.put("raDegrees", Math.round(found.getRaDegrees() * 1e6) / 1e6);
        position.put("decDegrees", Math.round(found.getDecDegrees() * 1e6) / 1e6);
        out.put("position", position);
        if (r.located()) {
            // The place found, measured in sub-stacks along the motion followed (up to the board's stack of frames, spread over it).
            int take = Math.min(BoardSteps.STACK_FRAMES, all.size());
            List<eu.startales.spacepixels.board.Board.StackFrame> path = new ArrayList<>();
            for (int i = 0; i < take; i++) {
                int index = take == 1 ? all.size() / 2 : (int) Math.round(i * (all.size() - 1.0) / (take - 1));
                double[] q = r.at(index);
                path.add(new eu.startales.spacepixels.board.Board.StackFrame(all.get(index).file().getFileName(), q[0], q[1]));
            }
            List<String> skipped = new ArrayList<>();
            var measured = LinkedObjects.measure(workspace, workspace.root(), session.name(), path, skipped);
            out.put("measurements", measured.stream().map(LinkedObjects::describe).toList());
            if (!skipped.isEmpty()) out.put("skipped", skipped);
            if (save) {
                savedOnly(out, true, session, r.verdict());
                out.put("saved", true);
                out.put("savedPlaces", LinkedObjects.saveRecovery(workspace, target.object(), session.name(), measured, path, log));
            }
        }
        return out;
    }

    /** With {@code save}, only a clearly found recovery may be saved; anything else is refused. */
    private static Map<String, Object> savedOnly(Map<String, Object> out, boolean save, WorkspaceSession session, String verdict) {
        if (!save) return out;
        out.put("saved", false);
        if (!TargetedSearch.FOUND.equals(verdict)) {
            throw new CliException(CliException.INVALID_INPUT, "recover --save: " + session.name() + ": " + verdict
                    + "; only a clearly found recovery is saved.");
        }
        return out;
    }

    /** The profile's faint-mover cloud limit, else the default. */
    static double cloudSpread(Workspace workspace) {
        try {
            return workspace.profile().getDetectionConfig().faintMoverCloudSpread;
        } catch (Exception noProfile) {
            return new io.github.ppissias.jtransient.config.DetectionConfig().faintMoverCloudSpread;
        }
    }

    /** A verdict of {@link TargetedSearch#search}. */
    static final String FOUND = TargetedSearch.FOUND, POSSIBLE = TargetedSearch.POSSIBLE, NOT_FOUND = TargetedSearch.NOT_FOUND;

    /**
     * Searches one session along an orbit's path ({@link TargetedSearch#search}) with the profile's cloud limit, and
     * logs what is searched.
     */
    static TargetedSearch.Result search(Workspace workspace, WorkspaceSession session, SessionPath onPath, OrbitDetermination.Solution solution,
                           Double radiusArcsec, PrintStream log) throws Exception {
        return search(workspace, session, onPath, solution, radiusArcsec, false, log);
    }

    /** As {@link #search(Workspace, WorkspaceSession, SessionPath, OrbitDetermination.Solution, Double, PrintStream)}, beyond the limit when asked. */
    static TargetedSearch.Result search(Workspace workspace, WorkspaceSession session, SessionPath onPath, OrbitDetermination.Solution solution,
                           Double radiusArcsec, boolean wholeEllipse, PrintStream log) throws Exception {
        double cloudSpread = cloudSpread(workspace);
        return TargetedSearch.search(session.name(), onPath, solution, radiusArcsec, wholeEllipse, cloudSpread, log);
    }
}
