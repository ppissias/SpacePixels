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

import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.mpc.EvidenceAssembly;
import eu.startales.spacepixels.mpc.EvidencePack;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.MpcExport;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.util.BuildInfo;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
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
        Map<String, List<Map<String, Object>>> weak = new LinkedHashMap<>();
        for (int i = 0; i < parts.size(); i++) weak.put(request.names().get(i), parts.get(i).subStacksLeftOut());
        List<String> notes = EvidenceAssembly.packNotes(objects, weak, magnitudesLeftOut);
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

    /**
     * One object's evidence ({@link EvidenceAssembly}), from its object file: its detections and the places found along
     * its orbit, the sessions' prepared frames, and who took them ({@code context}).
     */
    static EvidencePack.ObjectEvidence object(Workspace workspace, String name, StampSteps.Part part, MpcContextFile context,
                                              int maxFrames, Map<MpcObservation, AdesPsv.Photometry> magnitudes,
                                              PrintStream log) throws Exception {
        var target = LinkedObjects.target(workspace, List.of(), name);
        var objectFile = LinkedObjects.read(workspace, name);
        Set<String> detected = new TreeSet<>();
        for (String key : target.keys()) detected.add(key.substring(0, key.indexOf('/')));
        List<EvidenceAssembly.Place> places = new ArrayList<>();
        for (LinkedObjects.Place p : objectFile.places) {
            places.add(new EvidenceAssembly.Place(p.session, new OrbitDetermination.SitedObservation(p.observation(), p.site())));
        }
        Map<String, File> prepared = new LinkedHashMap<>();
        Map<String, EvidenceAssembly.Observers> observers = new LinkedHashMap<>();
        for (String session : new LinkedHashSet<>(part.sessionOf().values())) {
            prepared.put(session, workspace.sessions(List.of(session)).getFirst().prepared());
            var group = context == null ? null : context.group(session);
            if (group != null) observers.put(session, new EvidenceAssembly.Observers(group.program, String.join(", ", group.names)));
        }
        var s = workspace.settings();
        var input = new EvidenceAssembly.Input(name, part.tracklets(), part.sessionOf(), LinkSteps.observations(workspace, target.keys(), log),
                detected, places, prepared, observers, magnitudes, s.latitude, s.longitude, s.altitude, LinkSteps.cloudSpread(workspace),
                maxFrames);
        return EvidenceAssembly.object(input, log);
    }

    /** Up to {@code max} of the frames, spread evenly from the first to the last. */
    static <T> List<T> spread(List<T> frames, int max) {
        return EvidenceAssembly.spread(frames, max);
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
