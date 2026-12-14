/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.FileFrames;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.mpc.EvidencePack;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.MpcExport;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.util.BuildInfo;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The {@code evidence} command: an evidence pack ({@link EvidencePack}) for linked objects, from their object files:
 * the ADES file {@code export --object} writes, and for every night of each object the pictures of
 * {@link MotionStacks} along its fitted orbit, how it was found that night, the program and observers (from
 * {@code mpc_context.json}), the known-object and Isolated Tracklet File checks the reports and object files hold,
 * and the MPC test submissions recorded by {@code export --test-mpc}.
 */
final class EvidenceSteps {
    /** Frames used for a night's pictures unless {@code --frames} says otherwise, as on the board. */
    static final int DEFAULT_FRAMES = BoardSteps.STACK_FRAMES;
    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private EvidenceSteps() { }

    /** What the command was asked for. */
    record Request(List<String> names, File out, String title, String subtitle, String by, File about, int frames,
                   File ffmpeg, File browser, boolean video, boolean pdf, boolean checkSchema, String testEmail) { }

    /** Writes the evidence pack and lists what it holds and what was left out. */
    static Map<String, Object> evidence(Workspace workspace, Request request, PrintStream log) throws Exception {
        if (request.names().isEmpty()) throw new CliException(CliException.INVALID_INPUT, "Name the objects with --object <name,name,...>.");
        if (request.frames() < 3) throw new CliException(CliException.INVALID_INPUT, "--frames must be at least 3.");
        String key = request.out().getAbsoluteFile().getName();
        Files.createDirectories(request.out().toPath());
        Map<String, Object> result = new LinkedHashMap<>();

        List<StampSteps.Part> parts = new ArrayList<>();
        for (String name : request.names()) {
            var objectFile = LinkedObjects.read(workspace, name);
            var target = LinkedObjects.target(workspace, List.of(), name);
            parts.add(StampSteps.part(workspace, target.keys(), false, true, objectFile.places, objectFile.visits, log));
        }
        File adesFile = File.createTempFile("evidence", ".psv");
        String ades;
        Map<MpcObservation, AdesPsv.Photometry> magnitudes = new java.util.HashMap<>();
        List<Map<String, Object>> magnitudesLeftOut = new ArrayList<>();
        try {
            Map<String, Object> export = StampSteps.write(workspace, parts, adesFile, true, log, magnitudes);
            ades = Files.readString(adesFile.toPath(), StandardCharsets.UTF_8);
            result.put("exportProblems", export.get("problems"));
            if (export.containsKey("placesLeftOut")) result.put("placesLeftOut", export.get("placesLeftOut"));
            if (export.containsKey("subStacksLeftOut")) result.put("subStacksLeftOut", export.get("subStacksLeftOut"));
            if (export.get("magnitudesLeftOut") instanceof List<?> rejected) {
                result.put("magnitudesLeftOut", rejected);
                for (Object m : rejected) {
                    if (!(m instanceof Map<?, ?> map)) continue;
                    Map<String, Object> copy = new LinkedHashMap<>();
                    map.forEach((k, v) -> copy.put(String.valueOf(k), v));
                    magnitudesLeftOut.add(copy);
                }
            }
        } finally {
            Files.deleteIfExists(adesFile.toPath());
        }
        List<String> checks = new ArrayList<>();
        if (request.checkSchema() || request.testEmail() != null) {
            Map<String, Object> schema = StampSteps.checkSchema(ades);
            result.put("schema", schema);
            if (Boolean.TRUE.equals(schema.get("valid"))) {
                checks.add("Report format: the ADES file passes the official ADES schema (checked " + LONG_DATE.format(Instant.now()) + ").");
            }
            if (request.testEmail() != null) {
                if (Boolean.TRUE.equals(schema.get("valid"))) {
                    Map<String, Object> test = StampSteps.testWithMpc(ades, request.testEmail());
                    result.put("mpcTest", test);
                    LinkedObjects.recordMpcTest(workspace, request.names(), (String) test.get("atUtc"), (Integer) test.get("status"),
                            (String) test.get("submissionId"));
                } else {
                    result.put("mpcTest", Map.of("sent", false, "reason", "the file does not pass the ADES schema"));
                }
            }
        }
        checks.addAll(mpcTests(workspace, request.names()));

        MpcContextFile context = MpcContextFile.read(workspace);
        List<EvidencePack.ObjectEvidence> objects = new ArrayList<>();
        List<Map<String, Object>> listed = new ArrayList<>();
        for (int i = 0; i < request.names().size(); i++) {
            String name = request.names().get(i);
            log.println("evidence: " + name);
            EvidencePack.ObjectEvidence o = object(workspace, name, parts.get(i), context, request.frames(), magnitudes, log);
            objects.add(o);
            checks.addAll(knownObjectChecks(workspace, name, o));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object", name);
            m.put("nights", EvidencePack.observingNights(o));
            m.put("positions", o.positions().size());
            var colours = EvidencePack.colours(o);
            if (!o.found().isEmpty()) m.put("foundAlongOrbit", o.found().stream().map(EvidenceSteps::describe).toList());
            if (!colours.isEmpty()) m.put("colours", colours.stream().map(eu.startales.spacepixels.mpc.MagnitudeColours.Colour::text).toList());
            listed.add(m);
        }
        List<String> notes = new ArrayList<>();
        notes.add("The orbits come from short arcs, so they are preliminary; predictions far from these nights are uncertain.");
        int positions = objects.stream().mapToInt(o -> o.positions().size()).sum();
        long measured = objects.stream().flatMap(o -> o.positions().stream()).filter(p -> Double.isFinite(p.magnitude())).count();
        notes.add(measured == 0 ? "Only positions are reported; no calibrated magnitudes were measured."
                : "Magnitudes are approximate, Gaia G-referenced (band G in the ADES file): measured through the filter shown "
                + "with each, on the same frames as the position, and calibrated on the Gaia DR3 stars of those frames at the "
                + "Sun's colour. A magnitude through one filter and one through another differ by the object's colour, so they "
                + "are summarized per filter. Each is measured together with all of the object's reportable positions of its "
                + "night, so it does not depend on which of them are reported. " + measured + " of " + positions + " positions "
                + "have one; the others were too faint or flagged. In a stack, a frame that stands far out (a cosmic ray, a star "
                + "left behind) is left out.");
        for (int i = 0; i < parts.size(); i++) {
            var weak = parts.get(i).subStacksLeftOut();
            if (weak.isEmpty()) continue;
            var times = new ArrayList<String>();
            for (var m : weak) {
                Object snr = m.get("snr");
                times.add(String.valueOf(m.get("time")).replace('T', ' ').replace("Z", " UTC")
                        + (snr == null ? "" : String.format(java.util.Locale.ROOT, " (signal-to-noise %.1f)", ((Number) snr).doubleValue())));
            }
            notes.add(request.names().get(i) + ": " + weak.size() + (weak.size() == 1 ? " sub-stack position is" : " sub-stack positions are")
                    + " left out of the ADES file as marginal detections (signal-to-noise below "
                    + String.format(java.util.Locale.ROOT, "%.0f", io.github.ppissias.jtransient.core.SubStackAstrometry.CLEAR_SNR)
                    + ", which the MPC asks not to report): " + String.join(", ", times) + ".");
        }
        for (var m : magnitudesLeftOut) {
            notes.add(m.get("object") + ": its magnitudes are left out of the ADES file, as its colour is not an asteroid's: "
                    + m.get("reason") + ".");
        }
        List<String> about = request.about() == null ? List.of() : paragraphs(Files.readString(request.about().toPath(), StandardCharsets.UTF_8));
        String by = request.by() != null ? request.by() : MpcExport.context(workspace.config()).submitter();
        String title = request.title() != null ? request.title() : "Evidence for " + String.join(", ", request.names());
        var pack = new EvidencePack.Pack(key, title, request.subtitle(), by,
                "SpacePixels " + BuildInfo.version("spacepixels") + " (https://github.com/ppissias/SpacePixels)", about,
                objects, ades, checks, notes);
        File ffmpeg = request.video() ? EvidencePack.findFfmpeg(request.ffmpeg()) : null;
        File browser = request.pdf() ? EvidencePack.findBrowser(request.browser()) : null;
        EvidencePack.Written written = EvidencePack.write(pack, request.out(), new EvidencePack.Tools(ffmpeg, browser));
        result.put("folder", written.folder().getPath());
        result.put("datapack", written.full().getPath());
        result.put("summaryAndAstrometry", written.small().getPath());
        result.put("objects", listed);
        List<String> leftOut = new ArrayList<>(written.leftOut());
        if (!request.video()) leftOut.add("Videos: not made (--no-video).");
        if (!request.pdf()) leftOut.add("PDF: not made (--no-pdf).");
        result.put("leftOut", leftOut);
        return result;
    }

    /** A night found along the orbit, for the command's output. */
    static Map<String, Object> describe(EvidencePack.FoundNight f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("night", f.date());
        m.put("verdict", f.verdict());
        if (f.snr() != null) {
            m.put("snr", WorkspaceSession.round(f.snr()));
            m.put("controlSnr", f.controlSnr().stream().map(WorkspaceSession::round).toList());
            m.put("offsetArcsec", WorkspaceSession.round(f.offsetArcsec()));
            m.put("uncertaintyArcsec", WorkspaceSession.round(f.uncertaintyArcsec()));
            m.put("placesTried", f.placesTried());
        }
        if (!f.positions().isEmpty()) {
            m.put("withoutThisNightLargestOffsetArcsec", WorkspaceSession.round(f.positions().stream()
                    .mapToDouble(EvidencePack.LeftOut::offsetArcsec).max().orElse(Double.NaN)));
        }
        if (f.problem() != null) m.put("problem", f.problem());
        return m;
    }

    /** Paragraphs of a text: blocks separated by blank lines, each joined into one line. */
    static List<String> paragraphs(String text) {
        List<String> out = new ArrayList<>();
        for (String block : text.replace("\r", "").split("\n\\s*\n")) {
            String p = block.strip().replaceAll("\\s*\n\\s*", " ");
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    /** One object's evidence: its orbit, nights (pictures along the orbit) and positions with their offsets from the orbit. */
    static EvidencePack.ObjectEvidence object(Workspace workspace, String name, StampSteps.Part part, MpcContextFile context,
                                              int maxFrames, Map<MpcObservation, AdesPsv.Photometry> magnitudes,
                                              PrintStream log) throws Exception {
        var target = LinkedObjects.target(workspace, List.of(), name);
        var objectFile = LinkedObjects.read(workspace, name);
        var joint = LinkSteps.observations(workspace, target, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        var orbit = solution.orbit();
        var fitted = new EvidencePack.Orbit(orbit.a(), orbit.e(), orbit.i(), orbit.epochIso().substring(0, 10), orbit.rmsArcsec());
        List<MpcObservation> observations = new ArrayList<>();
        String trkSub = null;
        for (AdesPsv.Tracklet t : part.tracklets()) {
            observations.addAll(t.observations());
            if (trkSub == null) trkSub = t.permID() != null ? t.permID() : t.provID() != null ? t.provID() : t.trkSub();
        }
        observations.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
        List<String> sessions = new ArrayList<>(new LinkedHashSet<>(observations.stream().map(part.sessionOf()::get).toList()));
        Set<String> detected = new TreeSet<>();
        for (String key : target.keys()) detected.add(key.substring(0, key.indexOf('/')));
        Map<String, TargetedSearch.SessionPath> paths = new LinkedHashMap<>();
        Map<String, String> filters = new LinkedHashMap<>();
        List<EvidencePack.NightEvidence> nights = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        var fallback = joint.getFirst().site();
        for (String session : sessions) {
            var ws = workspace.sessions(List.of(session)).getFirst();
            TargetedSearch.SessionPath path = LinkSteps.path(solution, workspace, fallback, ws);
            if (path == null || path.frames().isEmpty()) {
                notes.add("No pictures of " + session + ": " + (path == null ? "it has no plate solution." : "the orbit falls on none of its frames."));
                continue;
            }
            paths.put(session, path);
            filters.put(session, NightFacts.filter(path.frames().getFirst().file().getFitsHeader()));
            List<MotionStacks.Point> points = new ArrayList<>();
            List<File> files = new ArrayList<>();
            for (TargetedSearch.PathFrame f : spread(path.frames(), maxFrames)) {
                points.add(new MotionStacks.Point(f.x(), f.y(), f.time().toEpochMilli()));
                files.add(new File(f.file().getFilePath()));
            }
            double starWidth = BoardFrames.starWidth(files.get(files.size() / 2));
            var source = new FileFrames(files);
            MotionStacks.Trio trio = MotionStacks.trio(source, points, starWidth);
            MotionStacks.Steps steps = MotionStacks.steps(source, points, starWidth);
            List<MpcObservation> mine = observations.stream().filter(o -> session.equals(part.sessionOf().get(o))).toList();
            var group = context == null ? null : context.group(session);
            String how = detected.contains(session) ? "detected" : "found along the orbit";
            nights.add(new EvidencePack.NightEvidence(session, night(path, points, files.size(), trio, starWidth), steps,
                    group == null ? null : group.program, group == null ? null : String.join(", ", group.names), how, mine.size(),
                    motion(mine)));
        }
        List<EvidencePack.Position> positions = new ArrayList<>();
        for (MpcObservation o : observations) {
            String session = part.sessionOf().get(o);
            var path = paths.get(session);
            var site = path != null && path.site() != null ? path.site() : fallback;
            var group = context == null ? null : context.group(session);
            positions.add(EvidencePack.position(o, orbit, site, group == null ? null : group.program,
                    group == null ? null : String.join(", ", group.names), magnitudes.get(o), filters.get(session)));
        }
        if (!objectFile.places.isEmpty() && objectFile.places.stream().anyMatch(p -> !detected.contains(p.session))) {
            notes.add("\"Found along the orbit\": on that night the object was not detected by the night's own search, but "
                    + "found by searching the path predicted from the other nights.");
        }
        List<EvidencePack.FoundNight> found = new ArrayList<>();
        List<String> foundSessions = sessions.stream().filter(s -> !detected.contains(s)).toList();
        if (!foundSessions.isEmpty()) {
            Map<String, String> dates = new LinkedHashMap<>();
            for (EvidencePack.NightEvidence n : nights) dates.putIfAbsent(n.session(), n.night().date());
            String from = "the nights it was detected on (" + String.join(", ", detected.stream().map(s -> dates.getOrDefault(s, s)).toList()) + ")";
            OrbitDetermination.Solution detectedOnly = null;
            String problem = null;
            try {
                detectedOnly = OrbitDetermination.fitSited(LinkSteps.observations(workspace, target.keys(), log));
            } catch (Exception failure) {
                problem = "no orbit could be fitted to the detected nights alone (" + failure.getMessage() + ")";
            }
            for (String session : foundSessions) {
                var path = paths.get(session);
                var site = path != null && path.site() != null ? path.site() : fallback;
                List<MpcObservation> mine = observations.stream().filter(o -> session.equals(part.sessionOf().get(o))).toList();
                found.add(foundNight(workspace, session, dates.getOrDefault(session, session), from, detectedOnly, problem,
                        target.keys(), objectFile.places, mine, site, fallback, maxFrames, log));
            }
        }
        return new EvidencePack.ObjectEvidence(name, trkSub, fitted, nights, positions, notes, found);
    }

    /**
     * How a night without a detection was found: the search along the path predicted from the detected nights alone
     * ({@code detectedOnly}; null with {@code problem} saying why there is none), as {@code recover} makes it, with the
     * stacks at the place found and at the control places; and the night's reported positions ({@code mine}) against
     * the orbit fitted to everything but this night (the detections and the places of the other nights).
     */
    static EvidencePack.FoundNight foundNight(Workspace workspace, String session, String date, String from,
                                              OrbitDetermination.Solution detectedOnly, String problem, List<String> keys,
                                              List<LinkedObjects.Place> places, List<MpcObservation> mine, ObservingSite site,
                                              ObservingSite fallback, int maxFrames, PrintStream log) throws Exception {
        String verdict = "not searched";
        int frames = 0, motions = 0;
        long tried = 0;
        double uncertainty = Double.NaN, offset = Double.NaN;
        Double snr = null;
        List<Double> controlSnr = List.of();
        String controls = TargetedSearch.CONTROLS_NONE;
        List<float[][]> stacks = List.of();
        var ws = workspace.sessions(List.of(session)).getFirst();
        if (detectedOnly != null) {
            TargetedSearch.SessionPath path = LinkSteps.path(detectedOnly, workspace, fallback, ws);
            if (path == null || path.frames().isEmpty()) {
                problem = path == null ? "the session has no plate solution" : "the orbit from the detected nights falls on none of its frames";
            } else {
                TargetedSearch.Result r = LinkSteps.search(workspace, ws, path, detectedOnly, null, log);
                verdict = r.verdict();
                frames = r.framesOnPath();
                tried = r.offsets();
                motions = r.motions();
                uncertainty = r.uncertaintyArcsec();
                snr = r.snr();
                offset = r.offsetArcsec();
                controlSnr = r.controlSnr();
                controls = r.controls();
                if (snr == null) problem = r.verdict();
                else stacks = searchStacks(path, r, maxFrames);
            }
        }
        EvidencePack.Orbit without = null;
        List<EvidencePack.LeftOut> positions = new ArrayList<>();
        try {
            List<OrbitDetermination.SitedObservation> joint = keys.isEmpty() ? new ArrayList<>() : LinkSteps.observations(workspace, keys, log);
            for (LinkedObjects.Place p : places) {
                if (!session.equals(p.session)) joint.add(new OrbitDetermination.SitedObservation(p.observation(), p.site()));
            }
            joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
            OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
            var o = solution.orbit();
            without = new EvidencePack.Orbit(o.a(), o.e(), o.i(), o.epochIso().substring(0, 10), o.rmsArcsec());
            for (MpcObservation m : mine) {
                var p = RecoveryEphemeris.predict(o, solution.recoverySamples(), Instant.ofEpochMilli(m.midpointMillis()), site);
                if (p == null) continue;
                double dRa = m.raDegrees() - p.direction().ra();
                if (dRa > 180) dRa -= 360;
                if (dRa < -180) dRa += 360;
                positions.add(new EvidencePack.LeftOut(Instant.ofEpochMilli(m.midpointMillis()),
                        dRa * Math.cos(Math.toRadians(m.decDegrees())) * 3600, (m.decDegrees() - p.direction().dec()) * 3600,
                        p.ellipse() == null ? Double.NaN : p.ellipse().semiMajorArcmin() * 60));
            }
        } catch (Exception failure) {
            String why = "no orbit could be fitted without this night (" + failure.getMessage() + ")";
            problem = problem == null ? why : problem + "; " + why;
        }
        return new EvidencePack.FoundNight(session, date, from, verdict, frames, tried, motions, uncertainty, snr, offset,
                controlSnr, controls, stacks, without, positions, problem);
    }

    /**
     * The frames of a search stacked along the motion (up to {@code maxFrames}, spread over the path), at the place
     * found and then at each control place beside the searched region, each centred on its path.
     */
    static List<float[][]> searchStacks(TargetedSearch.SessionPath path, TargetedSearch.Result r, int maxFrames) throws Exception {
        int n = path.frames().size(), take = Math.min(maxFrames, n);
        List<Integer> used = new ArrayList<>();
        for (int i = 0; i < take; i++) used.add(take == 1 ? n / 2 : (int) Math.round(i * (n - 1.0) / (take - 1)));
        List<File> files = new ArrayList<>();
        for (int i : used) files.add(new File(path.frames().get(i).file().getFilePath()));
        var source = new FileFrames(files);
        List<List<double[]>> paths = new ArrayList<>();
        List<double[]> foundPath = new ArrayList<>();
        for (int i = 0; i < n; i++) foundPath.add(r.at(i));
        paths.add(foundPath);
        paths.addAll(r.controlPaths());
        List<float[][]> stacks = new ArrayList<>();
        for (List<double[]> along : paths) {
            List<MotionStacks.Point> points = new ArrayList<>();
            for (int i : used) points.add(new MotionStacks.Point(along.get(i)[0], along.get(i)[1], path.frames().get(i).time().toEpochMilli()));
            stacks.add(MotionStacks.trio(source, points, r.starWidthPixels()).motion());
        }
        return stacks;
    }

    /** Up to {@code max} of the frames, spread evenly from the first to the last. */
    static <T> List<T> spread(List<T> frames, int max) {
        if (frames.size() <= max) return frames;
        List<T> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(frames.get((int) Math.round(i * (frames.size() - 1) / (double) (max - 1))));
        return out;
    }

    /** What a night's pictures say about it, from its path, the frames used and the plate solution. */
    static EvidencePictures.Night night(TargetedSearch.SessionPath path, List<MotionStacks.Point> points, int used,
                                        MotionStacks.Trio trio, double starWidth) {
        return NightFacts.of(path.frames().getFirst().time(), path.frames().getLast().time(), path.frames().size(), used,
                path.frames().getFirst().file().getFitsHeader(), path.wcs(), points, trio);
    }

    /** The rate and position angle between a night's first and last positions, or null with fewer than two. */
    static String motion(List<MpcObservation> night) {
        return EvidencePack.motion(night);
    }

    /** The MPC test submissions recorded for the objects, one line per submission ID. */
    static List<String> mpcTests(Workspace workspace, List<String> names) throws Exception {
        Map<String, List<String>> byId = new LinkedHashMap<>();
        Map<String, String> when = new LinkedHashMap<>();
        for (String name : names) {
            var object = LinkedObjects.read(workspace, name);
            if (object.mpcTests.isEmpty()) continue;
            var latest = object.mpcTests.getLast();
            if (latest.submissionId == null || latest.status < 200 || latest.status >= 300) continue;
            byId.computeIfAbsent(latest.submissionId, k -> new ArrayList<>()).add(name);
            when.put(latest.submissionId, latest.atUtc);
        }
        List<String> out = new ArrayList<>();
        byId.forEach((id, objects) -> out.add("MPC test service: an ADES file of the observations of " + String.join(", ", objects)
                + " was received by the MPC's test service on " + LONG_DATE.format(Instant.parse(when.get(id)))
                + " (submission ID " + id + "); test submissions are not processed."));
        return out;
    }

    /**
     * The known-object and Isolated Tracklet File checks of an object's nights, from its detections' reports
     * ({@code identify}, {@code itf}) and its object file's visits ({@code identify --object}).
     */
    static List<String> knownObjectChecks(Workspace workspace, String name, EvidencePack.ObjectEvidence o) throws Exception {
        var target = LinkedObjects.target(workspace, List.of(), name);
        var objectFile = LinkedObjects.read(workspace, name);
        // Nights are named by their dates; only the nights in the pack count.
        Map<String, String> nightOf = new LinkedHashMap<>();
        for (var n : o.nights()) nightOf.put(n.session(), n.night().date());
        java.util.function.Function<String, String> night = s -> nightOf.getOrDefault(s, s);
        List<String> unchecked = new ArrayList<>(), itfUnchecked = new ArrayList<>(), nearby = new ArrayList<>(), agreeing = new ArrayList<>();
        List<String> itfMatches = new ArrayList<>();
        TreeSet<String> dates = new TreeSet<>(), snapshots = new TreeSet<>();
        for (String key : target.keys()) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            String session = key.substring(0, slash), report = key.substring(slash + 1, hash), id = key.substring(hash + 1);
            if (!nightOf.containsKey(session)) continue;
            var ws = workspace.sessions(List.of(session)).getFirst();
            var checks = IdentificationChecks.load(new File(ws.prepared(), report));
            var identify = checks == null ? null : checks.identifyResult();
            if (identify == null || !identify.covers(id)) {
                unchecked.add(night.apply(session));
            } else {
                dates.add(identify.atUtc);
                var matches = identify.matches == null ? null : identify.matches.get(id);
                if (matches != null) {
                    for (var m : matches) {
                        String what = m.name + (m.magnitude == null ? "" : String.format(Locale.ROOT, " (V %.1f)", m.magnitude));
                        if (m.motionAgrees) {
                            agreeing.add(String.format(Locale.ROOT, "%s moves the same way %.0f″ away on %s", what, m.offsetArcsec, night.apply(session)));
                        } else {
                            nearby.add(String.format(Locale.ROOT, "on %s, %s was %.0f″ away, but its motion differs by %.1f″/h",
                                    night.apply(session), what, m.offsetArcsec, m.rateDifferenceArcsecPerHour));
                        }
                    }
                }
            }
            var itf = checks == null ? null : checks.itfResult();
            if (itf == null || !itf.covers(id)) {
                itfUnchecked.add(night.apply(session));
            } else {
                if (itf.snapshotTimeUtc != null) snapshots.add(itf.snapshotTimeUtc);
                var found = itf.matches == null ? null : itf.matches.get(id);
                if (found != null && found.sameNight != null) {
                    for (var m : found.sameNight) {
                        if (m.tracklet != null) itfMatches.add(m.tracklet.trackletId + " on " + night.apply(session));
                    }
                }
            }
        }
        for (LinkedObjects.Visit v : objectFile.visits) {
            if (!nightOf.containsKey(v.session)) continue;
            if (!v.knownObjectsChecked) { unchecked.add(night.apply(v.session)); continue; }
            if (v.knownCheckedUtc != null) dates.add(v.knownCheckedUtc);
            for (String a : v.agreeingKnown) agreeing.add(a + " moves the same way on " + night.apply(v.session));
        }
        List<String> out = new ArrayList<>();
        StringBuilder known = new StringBuilder(name + ", known objects");
        if (!dates.isEmpty()) known.append(" (checked ").append(LONG_DATE.format(Instant.parse(dates.last()))).append(")");
        known.append(": ");
        if (agreeing.isEmpty()) known.append("no known object moves the same way near it");
        else known.append(String.join("; ", agreeing));
        if (!unchecked.isEmpty()) known.append("; not checked on ").append(String.join(", ", new TreeSet<>(unchecked)));
        known.append(".");
        if (!nearby.isEmpty()) known.append(" Nearby: ").append(String.join("; ", nearby)).append(".");
        out.add(known.toString());
        StringBuilder itf = new StringBuilder(name + ", MPC Isolated Tracklet File");
        if (!snapshots.isEmpty()) itf.append(" (snapshot ").append(snapshots.last().replace("T", " ").replaceAll(":\\d\\d(\\.\\d+)?Z$", " UTC")).append(")");
        itf.append(": ");
        if (itfMatches.isEmpty()) itf.append(snapshots.isEmpty() ? "not checked" : "no tracklet on its detected nights matches it");
        else itf.append("matching tracklets ").append(String.join(", ", itfMatches));
        if (!itfUnchecked.isEmpty() && !snapshots.isEmpty()) itf.append("; not checked on ").append(String.join(", ", new TreeSet<>(itfUnchecked)));
        itf.append(".");
        out.add(itf.toString());
        return out;
    }
}
