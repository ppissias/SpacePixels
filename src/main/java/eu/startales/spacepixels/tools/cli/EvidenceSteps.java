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
import eu.startales.spacepixels.mpc.MpcContextFile;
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
    record Request(List<String> names, File out, String title, String subtitle, String by, File about, File reproduce,
                   int frames, File ffmpeg, File browser, File findOrb, boolean video, boolean pdf, boolean useFindOrb,
                   boolean checkSchema, String testEmail, List<String> offsetSpecs) {
        Request(List<String> names, File out, String title, String subtitle, String by, File about, File reproduce,
                int frames, File ffmpeg, File browser, boolean video, boolean pdf, boolean checkSchema,
                String testEmail, List<String> offsetSpecs) {
            this(names, out, title, subtitle, by, about, reproduce, frames, ffmpeg, browser, null, video, pdf, true,
                    checkSchema, testEmail, offsetSpecs);
        }

        Request(List<String> names, File out, String title, String subtitle, String by, File about, int frames,
                File ffmpeg, File browser, boolean video, boolean pdf, boolean checkSchema, String testEmail,
                List<String> offsetSpecs) {
            this(names, out, title, subtitle, by, about, null, frames, ffmpeg, browser, null, video, pdf, true,
                    checkSchema, testEmail, offsetSpecs);
        }

        Request(List<String> names, File out, String title, String subtitle, String by, File about, int frames,
                File ffmpeg, File browser, boolean video, boolean pdf, boolean checkSchema, String testEmail) {
            this(names, out, title, subtitle, by, about, null, frames, ffmpeg, browser, null, video, pdf, true,
                    checkSchema, testEmail, List.of());
        }
    }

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

        MpcContextFile context = StampSteps.contextFile(workspace);
        File findOrbExe = request.useFindOrb()
                ? EvidencePack.findFindOrb(request.findOrb(), workspace.config().findOrbExecutable)
                : null;
        List<EvidencePack.ObjectEvidence> objects = new ArrayList<>();
        List<Map<String, Object>> listed = new ArrayList<>();
        for (int i = 0; i < request.names().size(); i++) {
            String name = request.names().get(i);
            log.println("evidence: " + name);
            EvidencePack.ObjectEvidence o = object(workspace, name, parts.get(i), context, request.frames(), magnitudes, log);
            if (findOrbExe != null) {
                o = EvidenceAssembly.withFindOrb(findOrbExe, ades, o, log);
            }
            objects.add(o);
            checks.addAll(knownObjectChecks(workspace, name, o));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object", name);
            m.put("nights", EvidencePack.observingNights(o));
            m.put("positions", o.positions().size());
            if (o.orbitSolutions() != null && o.orbitSolutions().findOrb() != null) {
                var fo = o.orbitSolutions().findOrb();
                Map<String, Object> foMap = new LinkedHashMap<>();
                foMap.put("aAu", WorkspaceSession.round(fo.a()));
                foMap.put("e", WorkspaceSession.round(fo.e()));
                foMap.put("iDegrees", WorkspaceSession.round(fo.i()));
                if (fo.uncertainty() != null) foMap.put("uncertainty", WorkspaceSession.round(fo.uncertainty()));
                if (fo.rmsArcsec() != null) foMap.put("rmsArcsec", WorkspaceSession.round(fo.rmsArcsec()));
                m.put("findOrb", foMap);
            }
            var colours = EvidencePack.colours(o);
            if (!o.found().isEmpty()) m.put("foundAlongOrbit", o.found().stream().map(EvidenceSteps::describe).toList());
            if (!colours.isEmpty()) m.put("colours", colours.stream().map(eu.startales.spacepixels.mpc.MagnitudeColours.Colour::text).toList());
            listed.add(m);
        }
        Map<String, List<Map<String, Object>>> weak = new LinkedHashMap<>();
        for (int i = 0; i < parts.size(); i++) weak.put(request.names().get(i), parts.get(i).subStacksLeftOut());
        Set<File> detectedReports = detectedReports(workspace, request, objects);
        List<EvidencePack.DatasetOffsets> offsets = resolveOffsets(workspace, request, detectedReports);
        if (!offsets.isEmpty()) result.put("knownOffsets", offsets.stream().map(EvidenceSteps::describeOffsets).toList());
        List<EvidencePack.DetectionSettings> detectionSettings = EvidenceAssembly.detectionSettingsFromReports(detectedReports);
        List<EvidencePack.SessionProvenance> sessionProvenance = sessionProvenance(workspace, request, objects, detectionSettings);
        String reproduceNotes = null;
        if (request.reproduce() != null) {
            if (!request.reproduce().isFile()) {
                throw new CliException(CliException.INVALID_INPUT, "--reproduce: file not found: " + request.reproduce());
            }
            reproduceNotes = Files.readString(request.reproduce().toPath(), StandardCharsets.UTF_8);
        }
        String observatoryCode = EvidenceAssembly.observatoryCode(ades);
        if (observatoryCode == null && workspace.settings().observatoryCode != null && !workspace.settings().observatoryCode.isBlank()) {
            observatoryCode = workspace.settings().observatoryCode.strip();
        }
        List<String> packSessions = sessionProvenance.stream().map(EvidencePack.SessionProvenance::session).toList();
        String mpcContextJson = context == null ? null : context.filteredJson(packSessions);
        var reproduction = new EvidencePack.Reproduction(observatoryCode, reproduceNotes, sessionProvenance, mpcContextJson);
        List<String> notes = EvidenceAssembly.packNotes(objects, weak, magnitudesLeftOut);
        List<String> about = request.about() == null ? List.of() : paragraphs(Files.readString(request.about().toPath(), StandardCharsets.UTF_8));
        String by = request.by() != null ? request.by() : MpcExport.context(workspace.config()).submitter();
        String title = request.title() != null ? request.title() : "Evidence for " + String.join(", ", request.names());
        var pack = new EvidencePack.Pack(key, title, request.subtitle(), by, BuildInfo.softwareLabel(), about,
                objects, ades, checks, notes, offsets, detectionSettings, reproduction);
        File ffmpeg = request.video() ? EvidencePack.findFfmpeg(request.ffmpeg()) : null;
        File browser = request.pdf() ? EvidencePack.findBrowser(request.browser()) : null;
        EvidencePack.Written written = EvidencePack.write(pack, request.out(), new EvidencePack.Tools(ffmpeg, browser));
        result.put("folder", written.folder().getPath());
        result.put("datapack", written.full().getPath());
        result.put("summaryAndAstrometry", written.small().getPath());
        result.put("checksums", written.checksums());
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
                maxFrames, null, List.of(), part.sources());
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
     * ({@code identify}, {@code itf}) and its object file's visits ({@code identify --object}, {@code itf --object}).
     */
    static List<String> knownObjectChecks(Workspace workspace, String name, EvidencePack.ObjectEvidence o) throws Exception {
        var target = LinkedObjects.target(workspace, List.of(), name);
        var objectFile = LinkedObjects.read(workspace, name);
        Set<String> inPack = new TreeSet<>();
        for (var n : o.nights()) inPack.add(n.session());
        List<EvidenceAssembly.DetectedCheck> detected = new ArrayList<>();
        for (String key : target.keys()) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            String session = key.substring(0, slash), report = key.substring(slash + 1, hash), id = key.substring(hash + 1);
            if (!inPack.contains(session)) continue;
            detected.add(new EvidenceAssembly.DetectedCheck(session, new File(workspace.sessions(List.of(session)).getFirst().prepared(), report), id));
        }
        List<EvidenceAssembly.FoundCheck> found = new ArrayList<>();
        for (LinkedObjects.Visit v : objectFile.visits) {
            found.add(new EvidenceAssembly.FoundCheck(v.session, v.knownObjectsChecked, v.knownCheckedUtc, v.agreeingKnown, v.knownProblems, v.itf));
        }
        return EvidenceAssembly.knownObjectChecks(name, o, detected, found);
    }

    /** Distinct detection report folders for the nights included in the pack. */
    private static Set<File> detectedReports(Workspace workspace, Request request,
                                             List<EvidencePack.ObjectEvidence> objects) throws Exception {
        Set<File> reports = new LinkedHashSet<>();
        for (int i = 0; i < request.names().size(); i++) {
            var target = LinkedObjects.target(workspace, List.of(), request.names().get(i));
            Set<String> inPack = new TreeSet<>();
            for (var n : objects.get(i).nights()) inPack.add(n.session());
            for (String key : target.keys()) {
                int slash = key.indexOf('/'), hash = key.indexOf('#');
                String session = key.substring(0, slash), report = key.substring(slash + 1, hash);
                if (!inPack.contains(session)) continue;
                reports.add(new File(workspace.sessions(List.of(session)).getFirst().prepared(), report));
            }
        }
        return reports;
    }

    /** Per-session preparation, conversion, astrometry, mask and archive-manifest provenance across all nights in the pack. */
    private static List<EvidencePack.SessionProvenance> sessionProvenance(
            Workspace workspace, Request request, List<EvidencePack.ObjectEvidence> objects,
            List<EvidencePack.DetectionSettings> detectionSettings) throws Exception {
        Set<String> detected = new LinkedHashSet<>();
        for (String name : request.names()) {
            var target = LinkedObjects.target(workspace, List.of(), name);
            for (String key : target.keys()) detected.add(key.substring(0, key.indexOf('/')));
        }
        Map<String, File> preparedBySession = new LinkedHashMap<>();
        Set<String> sessionNames = new TreeSet<>();
        for (EvidencePack.ObjectEvidence o : objects) {
            for (EvidencePack.NightEvidence n : o.nights()) {
                if (n.session() != null && !n.session().isBlank()) sessionNames.add(n.session());
            }
        }
        for (String session : sessionNames) {
            List<WorkspaceSession> found = workspace.sessions(List.of(session));
            if (!found.isEmpty() && found.getFirst().prepared() != null) {
                preparedBySession.put(session, found.getFirst().prepared());
            }
        }
        return EvidenceAssembly.sessionProvenance(preparedBySession, detected, detectionSettings);
    }

    /**
     * Resolves known-asteroid O − C datasets for the pack: from explicit {@code --offsets} JSON files when supplied
     * (each {@code [label=]<file.json>}), else automatically from the detection reports of the objects in the pack.
     */
    private static List<EvidencePack.DatasetOffsets> resolveOffsets(Workspace workspace, Request request,
                                                                    Set<File> reports) throws Exception {
        if (request.offsetSpecs() != null && !request.offsetSpecs().isEmpty()) {
            List<EvidencePack.DatasetOffsets> out = new ArrayList<>();
            for (String spec : request.offsetSpecs()) {
                if (spec == null || spec.isBlank()) continue;
                int eq = spec.indexOf('=');
                String label = eq > 0 ? spec.substring(0, eq).strip() : null;
                File file = new File(eq > 0 ? spec.substring(eq + 1).strip() : spec.strip());
                try {
                    out.add(EvidenceAssembly.readOffsets(label, file));
                } catch (Exception bad) {
                    throw new CliException(CliException.INVALID_INPUT, "--offsets " + spec + ": " + bad.getMessage());
                }
            }
            return out;
        }
        var s = workspace.settings();
        return EvidenceAssembly.offsetsFromReports(reports, s.latitude, s.longitude, s.altitude);
    }

    /** One dataset's O − C summary for the command's JSON output. */
    private static Map<String, Object> describeOffsets(EvidencePack.DatasetOffsets d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dataset", d.dataset());
        if (d.singleFrames() != null) m.put("singleFrames", describeOffsetStats(d.singleFrames()));
        if (d.subStacks() != null) m.put("subStacks", describeOffsetStats(d.subStacks()));
        return m;
    }

    private static Map<String, Object> describeOffsetStats(EvidencePack.OffsetStats s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("positions", s.positions());
        m.put("objects", s.objects());
        m.put("meanRaArcsec", WorkspaceSession.round(s.meanRaArcsec()));
        m.put("meanDecArcsec", WorkspaceSession.round(s.meanDecArcsec()));
        m.put("rmsRaArcsec", WorkspaceSession.round(s.rmsRaArcsec()));
        m.put("rmsDecArcsec", WorkspaceSession.round(s.rmsDecArcsec()));
        return m;
    }
}
