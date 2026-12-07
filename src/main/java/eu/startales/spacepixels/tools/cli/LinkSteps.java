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
        ObservingSite site = joint.getFirst().site();
        List<Map<String, Object>> predictions = new ArrayList<>();
        for (Instant time : at) predictions.add(prediction(solution, time, site));
        out.put("predictions", predictions);
        return out;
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
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("session", session.name());
            s.put("framesInside", path.frames().size());
            if (path.excluded() > 0) s.put("framesExcluded", path.excluded());
            s.put("frames", path.files().length);
            if (!path.frames().isEmpty()) {
                s.put("first", frame(path.frames().getFirst()));
                s.put("last", frame(path.frames().getLast()));
                Reach reach = reach(path);
                s.put("prediction", reach.verdict());
                if (reach.uncertaintyArcsec() > 0) s.put("uncertaintyArcsec", WorkspaceSession.round(reach.uncertaintyArcsec()));
            }
            found.add(s);
        }
        out.put("sessions", found);
        return out;
    }

    /** A prediction the path search covers ({@code recover}, and {@code board} where the object was not detected). */
    static final String SEARCHABLE = "searchable";
    /** A prediction too uncertain to search, whose uncertainty circle still fits in the largest cut-out. */
    static final String LOOKABLE = "lookable";
    /** A prediction that could be anywhere in the frame or beyond: {@code board} gives it no cut-out. */
    static final String TOO_UNCERTAIN = "too uncertain";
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
        var a = path.wcs().pixelToSky(middle.x(), middle.y());
        var b = path.wcs().pixelToSky(middle.x() + 1, middle.y());
        double scale = eu.startales.spacepixels.util.SkyMath.separationArcsec(a.getRaDegrees(), a.getDecDegrees(), b.getRaDegrees(), b.getDecDegrees());
        double arcsec = path.frames().stream().map(PathFrame::semiMajorArcmin).filter(java.util.Objects::nonNull)
                .mapToDouble(u -> u * 60).max().orElse(0);
        double pixels = arcsec / scale;
        String verdict = arcsec <= SEARCHED_UNCERTAINTY_ARCSEC ? SEARCHABLE
                : pixels <= eu.startales.spacepixels.board.Board.LOOKABLE_UNCERTAINTY_PIXELS ? LOOKABLE : TOO_UNCERTAIN;
        return new Reach(verdict, arcsec, pixels, scale);
    }

    /** One frame where an orbit falls: the frame, its middle time, the pixel position, and the uncertainty (or null). */
    record PathFrame(FitsFileInformation file, int number, Instant time, double x, double y, Double semiMajorArcmin) { }

    /**
     * Where an orbit falls in a session: the frames it lies inside that the user did not exclude, in order, how many it
     * lies inside that the user excluded, the session's frames and its plate solution.
     */
    record SessionPath(List<PathFrame> frames, int excluded, FitsFileInformation[] files, WcsCoordinateTransformer wcs) { }

    /**
     * Where an orbit falls in a prepared session's frames (through the session's plate solution with its correction),
     * for {@code coverage}, {@code recover} and the board's blinks; null for an unprepared or unsolved session. The
     * positions are seen from the session's own site (its frames' headers, else the workspace's site, else
     * {@code fallback}). Frames the user excluded ({@link FrameExclusions}) are left out of the path, so no search,
     * stack or measurement uses them, and counted; the others keep their numbers. Whether a frame is on the path
     * depends on the nominal position alone, so the uncertainty, which propagates every recovery sample orbit, is
     * worked out only for the frames on the path: most sessions are far from it.
     */
    static SessionPath path(OrbitDetermination.Solution solution, Workspace workspace, ObservingSite fallback,
                            WorkspaceSession session) throws Exception {
        if (session.prepared() == null) return null;
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readHeaders(); }
        var resolved = WcsSolutionResolver.resolve(null, files, PlateSolutionCorrection.load(session.prepared()));
        if (resolved == null) return null;
        var wcs = resolved.getTransformer();
        var s = workspace.settings();
        ObservingSite resolvedSite = ObservingSite.resolve(files, s.latitude, s.longitude, s.altitude);
        ObservingSite site = resolvedSite != null ? resolvedSite : fallback;
        FrameExclusions exclusions = FrameExclusions.load(session.prepared());
        List<PathFrame> inside = new ArrayList<>();
        int excluded = 0;
        for (int k = 0; k < files.length; k++) {
            FitsFileInformation file = files[k];
            Instant mid = Instant.ofEpochMilli(file.getObservationTimestamp() + file.getExposureDurationMillis() / 2);
            // The nominal position predict would give, without its samples.
            var nominal = RecoveryEphemeris.direction(solution.orbit(), mid, site);
            if (nominal == null) continue;
            double[] at = wcs.skyToPixel(nominal.ra(), nominal.dec());
            // A position that is not a number (a degenerate prediction) is on no frame: every comparison with it is false.
            if (at == null || !Double.isFinite(at[0]) || !Double.isFinite(at[1]) || at[0] < 0 || at[1] < 0 || at[0] >= file.getSizeWidth() || at[1] >= file.getSizeHeight()) continue;
            RecoveryEphemeris.Point p = RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), mid, site);
            if (p == null) continue;
            double[] px = wcs.skyToPixel(p.direction().ra(), p.direction().dec());
            if (px == null || !Double.isFinite(px[0]) || !Double.isFinite(px[1])) continue;
            if (px[0] < 0 || px[1] < 0 || px[0] >= file.getSizeWidth() || px[1] >= file.getSizeHeight()) continue;
            if (exclusions.isExcluded(file)) { excluded++; continue; }
            inside.add(new PathFrame(file, k + 1, mid, px[0], px[1], p.ellipse() == null ? null : p.ellipse().semiMajorArcmin()));
        }
        return new SessionPath(inside, excluded, files, wcs);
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
                                       PrintStream log) throws Exception {
        if (session.prepared() == null) throw new CliException(CliException.NEEDS_OPTION, session.name() + " is not prepared.");
        var joint = observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        SessionPath onPath = path(solution, workspace, site, session);
        if (onPath == null) throw new CliException(CliException.NEEDS_OPTION, session.name() + " has no plate solution: run 'solve'.");
        Recovery r = search(workspace, session, onPath, radiusArcsec, log);
        Map<String, Object> out = new LinkedHashMap<>();
        describe(out, target, solution);
        out.put("orbit", elements(solution.orbit()));
        out.put("session", session.name());
        out.put("framesOnPath", r.framesOnPath());
        if (onPath.excluded() > 0) out.put("framesExcluded", onPath.excluded());
        if (r.radiusArcsec() == null) {
            out.put("verdict", r.verdict());
            return out;
        }
        out.put("searchRadiusArcsec", WorkspaceSession.round(r.radiusArcsec()));
        out.put("uncertaintySemiMajorArcsec", WorkspaceSession.round(r.uncertaintyArcsec()));
        out.put("starWidthPixels", WorkspaceSession.round(r.starWidthPixels()));
        if (r.snr() == null) { out.put("verdict", r.verdict()); return out; }
        out.put("snr", WorkspaceSession.round(r.snr()));
        out.put("offsetArcsec", WorkspaceSession.round(r.offsetArcsec()));
        out.put("controlSnr", r.controlSnr().stream().map(WorkspaceSession::round).toList());
        out.put("verdict", r.verdict());
        FitsFileInformation middle = onPath.files()[r.centre().frame()];
        var found = onPath.wcs().pixelToSky(r.centre().x() + r.dx(), r.centre().y() + r.dy());
        Map<String, Object> position = new LinkedHashMap<>();
        position.put("frame", middle.getFileName());
        position.put("time", Instant.ofEpochMilli(middle.getObservationTimestamp() + middle.getExposureDurationMillis() / 2).toString());
        position.put("x", WorkspaceSession.round(r.centre().x() + r.dx()));
        position.put("y", WorkspaceSession.round(r.centre().y() + r.dy()));
        position.put("raDegrees", Math.round(found.getRaDegrees() * 1e6) / 1e6);
        position.put("decDegrees", Math.round(found.getDecDegrees() * 1e6) / 1e6);
        out.put("position", position);
        if (r.located()) {
            // The place found, measured in sub-stacks along the path (up to the board's stack of frames, spread over it).
            List<LinkSteps.PathFrame> all = onPath.frames();
            int take = Math.min(BoardSteps.STACK_FRAMES, all.size());
            List<eu.startales.spacepixels.board.Board.StackFrame> path = new ArrayList<>();
            for (int i = 0; i < take; i++) {
                var f = all.get(take == 1 ? all.size() / 2 : (int) Math.round(i * (all.size() - 1.0) / (take - 1)));
                path.add(new eu.startales.spacepixels.board.Board.StackFrame(f.file().getFileName(), f.x() + r.dx(), f.y() + r.dy()));
            }
            List<String> skipped = new ArrayList<>();
            var measured = LinkedObjects.measure(workspace, workspace.root(), session.name(), path, skipped);
            out.put("measurements", measured.stream().map(LinkedObjects::describe).toList());
            if (!skipped.isEmpty()) out.put("skipped", skipped);
        }
        return out;
    }

    /** A verdict of {@link #search}. */
    static final String FOUND = "found", POSSIBLE = "possible", NOT_FOUND = "not found";

    /**
     * What a path search in one session gave: the verdict ({@value #FOUND}, {@value #POSSIBLE}, {@value #NOT_FOUND}, or
     * "not searched: …" with the reason), the frames on the path, the search radius and the prediction's uncertainty in
     * arcsec and the star width (null radius when not searched), the signal-to-noise on the path and at the controls
     * (null snr when no pixels could be used), and the offset of the best place from the prediction in pixels and
     * arcsec, the same in every frame, measured from the path's middle position {@code centre}.
     */
    record Recovery(String verdict, int framesOnPath, Double radiusArcsec, double uncertaintyArcsec, double starWidthPixels,
                    Double snr, List<Double> controlSnr, double dx, double dy, double offsetArcsec, PathSearch.Position centre) {
        /** Whether the object was found or possibly found, so the offset means something. */
        boolean located() {
            return FOUND.equals(verdict) || POSSIBLE.equals(verdict);
        }
    }

    /**
     * Searches one session along an orbit's path with JTransient's {@link PathSearch}: the signal-to-noise on the
     * predicted path and at up to four control places 400 px away on the same frames, and the offset from the
     * prediction. The verdict: {@code found} at 5 or more and at least 2 above every control, {@code possible} at 4 or
     * more and at least 1 above every control, else {@code not found}: a wide search reaches higher noise peaks, which
     * the controls measure. The radius is the prediction's uncertainty plus 3", between 5" and 60", unless given.
     */
    static Recovery search(Workspace workspace, WorkspaceSession session, SessionPath onPath, Double radiusArcsec,
                           PrintStream log) throws Exception {
        FitsFileInformation[] files = onPath.files();
        var wcs = onPath.wcs();
        List<PathSearch.Position> path = new ArrayList<>();
        double semiMajor = 0;
        for (PathFrame p : onPath.frames()) {
            if (p.semiMajorArcmin() != null) semiMajor = Math.max(semiMajor, p.semiMajorArcmin());
            path.add(new PathSearch.Position(p.number() - 1, p.x(), p.y()));
        }
        if (path.size() < 3) {
            return new Recovery("not searched: the path lies in " + path.size() + " frames, three are needed", path.size(),
                    null, semiMajor * 60, 0, null, List.of(), 0, 0, 0, null);
        }
        var centre = path.get(path.size() / 2);
        var a = wcs.pixelToSky(centre.x(), centre.y());
        var b = wcs.pixelToSky(centre.x() + 1, centre.y());
        double scale = eu.startales.spacepixels.util.SkyMath.separationArcsec(a.getRaDegrees(), a.getDecDegrees(), b.getRaDegrees(), b.getDecDegrees());
        double radius = radiusArcsec != null ? radiusArcsec : Math.max(5, Math.min(60, semiMajor * 60 + 3));
        double fwhm = eu.startales.spacepixels.detection.DataQualityAreas.starWidth(files);
        List<double[]> controls = new ArrayList<>();
        int width = files[0].getSizeWidth(), height = files[0].getSizeHeight();
        double reach = radius / scale + 3 * fwhm + 2;
        for (double[] shift : new double[][]{{0, 400}, {0, -400}, {400, 0}, {-400, 0}}) {
            boolean inside = path.stream().allMatch(q -> q.x() + shift[0] > reach && q.x() + shift[0] < width - reach
                    && q.y() + shift[1] > reach && q.y() + shift[1] < height - reach);
            if (inside) controls.add(shift);
        }
        log.println(session.name() + ": searching " + path.size() + " frames within " + Math.round(radius) + "\" of the prediction");
        var areas = eu.startales.spacepixels.detection.ExcludedAreas.load(session.prepared());
        List<int[]> excluded = areas == null ? List.of() : eu.startales.spacepixels.detection.ExcludedAreas.rectangles(areas.areas());
        double cloudSpread = new io.github.ppissias.jtransient.config.DetectionConfig().faintMoverCloudSpread;
        try {
            cloudSpread = workspace.profile().getDetectionConfig().faintMoverCloudSpread;
        } catch (Exception noProfile) {
            // Without a profile, the default limit.
        }
        var result = PathSearch.search(index -> readFrame(files[index]), path, radius / scale, fwhm, controls, excluded, cloudSpread);
        var probe = result.path();
        if (probe == null) {
            return new Recovery("not searched: no usable pixels on the path", path.size(), radius, semiMajor * 60, fwhm,
                    null, List.of(), 0, 0, 0, centre);
        }
        double controlMax = result.controlMax();
        double margin = Double.isNaN(controlMax) ? Double.POSITIVE_INFINITY : probe.snr() - controlMax;
        String verdict = probe.snr() >= 5 && margin >= 2 ? FOUND : probe.snr() >= 4 && margin >= 1 ? POSSIBLE : NOT_FOUND;
        return new Recovery(verdict, path.size(), radius, semiMajor * 60, fwhm, probe.snr(),
                result.controls().stream().map(c -> c.snr()).toList(), probe.dx(), probe.dy(),
                Math.hypot(probe.dx(), probe.dy()) * scale, centre);
    }

    /** A prepared frame's 16-bit pixels, as JTransient stores them. */
    private static short[][] readFrame(FitsFileInformation file) throws java.io.IOException {
        try (nom.tam.fits.Fits fits = new nom.tam.fits.Fits(new File(file.getFilePath()))) {
            Object kernel = eu.startales.spacepixels.fits.FitsInput.getImageHDU(fits).getKernel();
            if (!(kernel instanceof short[][] pixels)) throw new java.io.IOException(file.getFileName() + " is not a 16-bit monochrome frame");
            return pixels;
        } catch (java.io.IOException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new java.io.IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
        }
    }
}
