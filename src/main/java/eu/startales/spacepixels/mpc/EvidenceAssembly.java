/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.FileFrames;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.preparation.PreparedFolders;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * An object's evidence for a pack ({@link EvidencePack.ObjectEvidence}) from what the front ends gather, so that the
 * Asteroids &amp; Comets window and the command line make the same pack: the orbit fitted to the object's detections
 * and the places found along it, each night's pictures along that orbit, the positions in the MPC file with their
 * offsets, filters and magnitudes, and for each night found along the orbit, the search from the detected nights alone
 * and a fit without that night. Also the notes every pack carries. Stateless.
 */
public final class EvidenceAssembly {
    private EvidenceAssembly() { }

    /** A position measured on a night the object was not detected on: the session and the observation with its site. */
    public record Place(String session, OrbitDetermination.SitedObservation observation) { }

    /** Who took a session's frames: its program and observers (each null when unknown). */
    public record Observers(String program, String observers) { }

    /**
     * Provenance of one reported observation, gathered from its detection report or recovery place: its own centroid
     * signal-to-noise (null when unknown), the number of frames stacked for a sub-stack (null when single or unknown),
     * and the one-based frame numbers of the object's kept path in that session (empty when none, e.g. a recovery).
     */
    public record ObservationSource(Double snr, Integer frameCount, List<Integer> pathFrames) {
        public ObservationSource {
            pathFrames = pathFrames == null ? List.of() : List.copyOf(pathFrames);
        }
    }

    /**
     * What an object's evidence is built from.
     *
     * @param name        the object's name in the pack
     * @param tracklets   its tracklets in the MPC file
     * @param sessionOf   the session of each observation in the file
     * @param detections  the positions of its detections, with their sites, in time order
     * @param detected    the sessions it was detected on
     * @param places      the positions found along the orbit on other nights
     * @param prepared    each session's prepared folder (its frames), by session name
     * @param observers   who took each session's frames, by session name (missing: unknown)
     * @param magnitudes  the magnitudes of the observations in the file
     * @param latitude    the site's latitude when the frames do not say (null: none)
     * @param longitude   the site's longitude, likewise
     * @param altitude    the site's altitude, likewise
     * @param cloudSpread the faint-mover search's cloud limit, for the searches along the orbit
     * @param maxFrames   the frames used at most for a night's pictures
     * @param orbit       the orbit to show, as the user fitted it (null: fitted here to the detections and places)
     * @param ownNights   each night's frames with the object's own positions, for pictures that follow them when there
     *                    is no orbit (an object of one night); may be empty
     * @param sources     per-observation provenance (own S/N, sub-stack frame count, kept path frame numbers); may be empty
     */
    public record Input(String name, List<AdesPsv.Tracklet> tracklets, Map<MpcObservation, String> sessionOf,
                        List<OrbitDetermination.SitedObservation> detections, Set<String> detected, List<Place> places,
                        Map<String, File> prepared, Map<String, Observers> observers,
                        Map<MpcObservation, AdesPsv.Photometry> magnitudes, String latitude, String longitude, String altitude,
                        double cloudSpread, int maxFrames, TargetedSearch.Fitted orbit, List<ReportEvidence.NightInput> ownNights,
                        Map<MpcObservation, ObservationSource> sources) {
        public Input {
            ownNights = ownNights == null ? List.of() : List.copyOf(ownNights);
            sources = sources == null ? Map.of() : Map.copyOf(sources);
        }

        /** Convenience constructor without per-observation provenance. */
        public Input(String name, List<AdesPsv.Tracklet> tracklets, Map<MpcObservation, String> sessionOf,
                     List<OrbitDetermination.SitedObservation> detections, Set<String> detected, List<Place> places,
                     Map<String, File> prepared, Map<String, Observers> observers,
                     Map<MpcObservation, AdesPsv.Photometry> magnitudes, String latitude, String longitude, String altitude,
                     double cloudSpread, int maxFrames, TargetedSearch.Fitted orbit, List<ReportEvidence.NightInput> ownNights) {
            this(name, tracklets, sessionOf, detections, detected, places, prepared, observers, magnitudes, latitude, longitude,
                    altitude, cloudSpread, maxFrames, orbit, ownNights, Map.of());
        }
    }

    /** A night the object was detected on, for the known-object checks: its session, its report folder and its ID there. */
    public record DetectedCheck(String session, File report, String objectId) { }

    /**
     * A night the object was found on along its orbit, for the known-object checks: its session, whether the known
     * objects near the find were checked, when (null: not recorded), those that move as it does, any problems that
     * made the check incomplete, and the check against the MPC's Isolated Tracklet File (null: not made).
     */
    public record FoundCheck(String session, boolean checked, String checkedUtc, List<String> agreeing, List<String> problems,
                             ItfPlaceCheck itf) {
        public FoundCheck {
            agreeing = agreeing == null ? List.of() : List.copyOf(agreeing);
            problems = problems == null ? List.of() : List.copyOf(problems);
        }

        /** Convenience constructor without a check against the Isolated Tracklet File. */
        public FoundCheck(String session, boolean checked, String checkedUtc, List<String> agreeing, List<String> problems) {
            this(session, checked, checkedUtc, agreeing, problems, null);
        }
    }

    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    /**
     * A report's session, as workspaces and {@code mpc_context.json} name it: the folder that holds its prepared
     * folder, else the folder that holds the report.
     */
    public static String session(File report) {
        File prepared = report.getAbsoluteFile().getParentFile();
        if (prepared == null) return report.getName();
        File session = prepared.getParentFile();
        return prepared.getName().startsWith(PreparedFolders.PREFIX) && session != null ? session.getName() : prepared.getName();
    }

    /** One object's evidence: its orbit, nights (pictures along the orbit) and positions with their offsets from the orbit. */
    public static EvidencePack.ObjectEvidence object(Input in, PrintStream log) throws Exception {
        List<OrbitDetermination.SitedObservation> joint = new ArrayList<>(in.detections());
        for (Place p : in.places()) joint.add(p.observation());
        joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
        List<String> notes = new ArrayList<>();
        TargetedSearch.Fitted solution = in.orbit();
        if (solution == null) {
            Set<String> seen = new TreeSet<>(in.detected());
            for (Place p : in.places()) seen.add(p.session());
            if (in.ownNights().isEmpty()) {
                solution = TargetedSearch.Fitted.of(OrbitDetermination.fitSited(joint));
            } else if (seen.size() > 1) {
                try {
                    solution = TargetedSearch.Fitted.of(OrbitDetermination.fitSited(joint));
                } catch (Exception failure) {
                    notes.add("No orbit could be fitted (" + failure.getMessage() + "), so the pictures follow the object's measured positions.");
                }
            }
        }
        if (solution == null) return alongPositions(in, notes);
        var orbit = solution.orbit();
        var fitted = orbit(orbit);
        List<MpcObservation> observations = new ArrayList<>();
        String trkSub = null;
        for (AdesPsv.Tracklet t : in.tracklets()) {
            observations.addAll(t.observations());
            if (trkSub == null) trkSub = t.permID() != null ? t.permID() : t.provID() != null ? t.provID() : t.trkSub();
        }
        observations.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
        List<String> sessions = new ArrayList<>(new LinkedHashSet<>(observations.stream().map(in.sessionOf()::get)
                .filter(java.util.Objects::nonNull).toList()));
        Set<String> detected = new TreeSet<>(in.detected());
        Map<String, TargetedSearch.SessionPath> paths = new LinkedHashMap<>();
        Map<String, String> filters = new LinkedHashMap<>();
        List<EvidencePack.NightEvidence> nights = new ArrayList<>();
        var fallback = joint.getFirst().site();
        Map<String, EvidencePictures.Night> nightPictures = new LinkedHashMap<>();
        Map<String, Double> starWidths = new LinkedHashMap<>();
        for (String session : sessions) {
            TargetedSearch.SessionPath path = path(solution, in, session, fallback);
            if (path == null || path.frames().isEmpty()) {
                notes.add("No pictures of " + session + ": " + (path == null ? "it has no plate solution." : "the orbit falls on none of its frames."));
                continue;
            }
            paths.put(session, path);
            filters.put(session, NightFacts.filter(path.frames().getFirst().file().getFitsHeader()));
            List<MotionStacks.Point> points = new ArrayList<>();
            List<File> files = new ArrayList<>();
            for (TargetedSearch.PathFrame f : spread(path.frames(), in.maxFrames())) {
                points.add(new MotionStacks.Point(f.x(), f.y(), f.time().toEpochMilli()));
                files.add(new File(f.file().getFilePath()));
            }
            double starWidth = BoardFrames.starWidth(files.get(files.size() / 2));
            starWidths.put(session, starWidth);
            var source = new FileFrames(files);
            MotionStacks.Trio trio = MotionStacks.trio(source, points, starWidth);
            MotionStacks.Steps steps = MotionStacks.steps(source, points, starWidth);
            List<MpcObservation> mine = observations.stream().filter(o -> session.equals(in.sessionOf().get(o))).toList();
            Observers who = in.observers().get(session);
            String how = detected.contains(session) ? "detected" : "found along the orbit";
            EvidencePictures.Night nightPic = night(path, points, files.size(), trio);
            nightPictures.put(session, nightPic);
            nights.add(new EvidencePack.NightEvidence(session, nightPic, steps,
                    who == null ? null : who.program(), who == null ? null : who.observers(), how, mine.size(),
                    EvidencePack.motion(mine)));
        }
        Map<String, FitsFileInformation[]> sessionFiles = new LinkedHashMap<>();
        for (String session : sessions) {
            var path = paths.get(session);
            if (path != null && path.files() != null) {
                sessionFiles.put(session, path.files());
            } else {
                File dir = in.prepared().get(session);
                if (dir != null && dir.isDirectory()) {
                    try (FitsImportService importer = new FitsImportService(dir, null)) {
                        sessionFiles.put(session, importer.readHeaders());
                    } catch (Exception ignored) { /* best-effort header provenance */ }
                }
            }
        }
        List<EvidencePack.Position> positions = new ArrayList<>();
        List<EvidencePack.SubStackPicture> subStacks = new ArrayList<>();
        for (MpcObservation o : observations) {
            String session = in.sessionOf().get(o);
            var path = paths.get(session);
            var site = path != null && path.site() != null ? path.site() : fallback;
            Observers who = in.observers().get(session);
            ObservationSource src = in.sources().get(o);
            List<FitsFileInformation> usedFrames = framesOf(o, sessionFiles.get(session), src);
            List<EvidencePack.SourceFrame> sourceFrames = usedFrames.stream().map(EvidenceAssembly::sourceFrame).toList();
            String filter = filters.get(session);
            if (filter == null && !usedFrames.isEmpty()) filter = NightFacts.filter(usedFrames.getFirst().getFitsHeader());
            positions.add(EvidencePack.position(o, orbit, site, who == null ? null : who.program(),
                    who == null ? null : who.observers(), in.magnitudes().get(o), filter,
                    src == null ? null : src.snr(), sourceFrames));
            if (o.notes() != null && o.notes().contains("K") && path != null && !usedFrames.isEmpty()) {
                EvidencePack.SubStackPicture pic = subStackFromOrbit(o, usedFrames, path, orbit, site,
                        starWidths.getOrDefault(session, ReportEvidence.DEFAULT_STAR_WIDTH), filter,
                        src == null ? null : src.snr(), nightPictures.get(session), in.maxFrames());
                if (pic != null) subStacks.add(pic);
            }
        }
        if (in.places().stream().anyMatch(p -> !detected.contains(p.session()))) {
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
                detectedOnly = OrbitDetermination.fitSited(new ArrayList<>(in.detections()));
            } catch (Exception failure) {
                problem = "no orbit could be fitted to the detected nights alone (" + failure.getMessage() + ")";
            }
            for (String session : foundSessions) {
                var path = paths.get(session);
                var site = path != null && path.site() != null ? path.site() : fallback;
                List<MpcObservation> mine = observations.stream().filter(o -> session.equals(in.sessionOf().get(o))).toList();
                found.add(foundNight(in, session, dates.getOrDefault(session, session), from, detectedOnly, problem, mine, site,
                        fallback, log));
            }
        }
        var orbitSolutions = new EvidencePack.OrbitSolutions(orbit, spread(solution.recoverySamples(), 36), null);
        return new EvidencePack.ObjectEvidence(in.name(), trkSub, fitted, nights, positions, notes, found, subStacks, orbitSolutions);
    }

    /**
     * Enriches an object's evidence with an optional {@link FindOrb} cross-check fit from the pack's ADES PSV text.
     * Returns {@code object} unchanged when {@code findOrbExecutable} is null, the object has fewer than two ADES
     * observations, or Find_Orb fails to converge (logging the reason to {@code log}).
     */
    public static EvidencePack.ObjectEvidence withFindOrb(File findOrbExecutable, String fullAdes,
                                                          EvidencePack.ObjectEvidence object, PrintStream log) {
        if (findOrbExecutable == null || fullAdes == null || fullAdes.isBlank() || object == null
                || object.trkSub() == null || object.trkSub().isBlank()) {
            return object;
        }
        FilteredAdes filtered = filterAdesForObject(fullAdes, object.trkSub());
        if (filtered.timesIso().size() < 2) return object;
        try {
            if (log != null) log.println("evidence: " + object.name() + " (Find_Orb)");
            FindOrb.Orbit fo = FindOrb.fit(findOrbExecutable, filtered.psv(), filtered.timesIso());
            var prev = object.orbitSolutions();
            var solutions = new EvidencePack.OrbitSolutions(
                    prev == null ? null : prev.internal(),
                    prev == null ? List.of() : prev.samples(),
                    fo);
            return new EvidencePack.ObjectEvidence(object.name(), object.trkSub(), object.orbit(), object.nights(),
                    object.positions(), object.notes(), object.found(), object.subStacks(), solutions);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (log != null) log.println("evidence: " + object.name() + " Find_Orb interrupted");
            return object;
        } catch (Exception failure) {
            if (log != null) log.println("evidence: " + object.name() + " Find_Orb skipped: " + failure.getMessage());
            return object;
        }
    }

    /** Filtered single-object ADES PSV text and its observation UTC timestamps (ISO 8601). */
    record FilteredAdes(String psv, List<String> timesIso) { }

    /**
     * Extracts one object's observations (matching {@code permID}, {@code provID} or {@code trkSub}) from a
     * multi-object, multi-observatory-block ADES PSV file, keeping only header blocks that contribute at least one row.
     */
    static FilteredAdes filterAdesForObject(String fullAdes, String designation) {
        String target = designation == null ? "" : designation.trim();
        if (fullAdes == null || target.isEmpty()) return new FilteredAdes("", List.of());
        String[] lines = fullAdes.split("\\r?\\n");
        List<String> preamble = new ArrayList<>();
        List<String> blockHeader = new ArrayList<>();
        List<String> blockRows = new ArrayList<>();
        List<String> out = new ArrayList<>();
        List<String> times = new ArrayList<>();
        int permIdx = 0, provIdx = 1, trkIdx = 2, timeIdx = 5;
        boolean inBlock = false;
        boolean sawColHeader = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (!inBlock && trimmed.startsWith("# version")) {
                preamble.add(line);
                continue;
            }
            if (trimmed.startsWith("# observatory")) {
                if (!blockRows.isEmpty()) {
                    if (out.isEmpty()) out.addAll(preamble);
                    out.addAll(blockHeader);
                    out.addAll(blockRows);
                }
                blockHeader.clear();
                blockRows.clear();
                blockHeader.add(line);
                inBlock = true;
                sawColHeader = false;
                continue;
            }
            if (!inBlock) {
                blockHeader.add(line);
                inBlock = true;
                continue;
            }
            if (trimmed.startsWith("#") || trimmed.startsWith("!")) {
                if (!sawColHeader) blockHeader.add(line);
                continue;
            }
            if (!sawColHeader && line.contains("|") && line.contains("obsTime")) {
                blockHeader.add(line);
                String[] cols = line.split("\\|", -1);
                permIdx = provIdx = trkIdx = timeIdx = -1;
                for (int i = 0; i < cols.length; i++) {
                    String c = cols[i].trim();
                    if ("permID".equals(c)) permIdx = i;
                    else if ("provID".equals(c)) provIdx = i;
                    else if ("trkSub".equals(c)) trkIdx = i;
                    else if ("obsTime".equals(c)) timeIdx = i;
                }
                sawColHeader = true;
                continue;
            }
            if (sawColHeader && line.contains("|")) {
                String[] parts = line.split("\\|", -1);
                String perm = permIdx >= 0 && permIdx < parts.length ? parts[permIdx].trim() : "";
                String prov = provIdx >= 0 && provIdx < parts.length ? parts[provIdx].trim() : "";
                String trk = trkIdx >= 0 && trkIdx < parts.length ? parts[trkIdx].trim() : "";
                if (target.equals(perm) || target.equals(prov) || target.equals(trk)) {
                    blockRows.add(line);
                    if (timeIdx >= 0 && timeIdx < parts.length) {
                        String t = parts[timeIdx].trim();
                        if (!t.isEmpty()) times.add(t);
                    }
                }
            }
        }
        if (!blockRows.isEmpty()) {
            if (out.isEmpty()) out.addAll(preamble);
            out.addAll(blockHeader);
            out.addAll(blockRows);
        }
        return new FilteredAdes(out.isEmpty() ? "" : String.join("\n", out) + "\n", List.copyOf(times));
    }

    /** Where an orbit falls in a session's prepared frames ({@link TargetedSearch#path}); null without prepared frames. */
    private static TargetedSearch.SessionPath path(TargetedSearch.Fitted solution, Input in, String session,
                                                   ObservingSite fallback) throws Exception {
        File prepared = in.prepared().get(session);
        if (prepared == null) return null;
        return TargetedSearch.path(solution, prepared, in.latitude(), in.longitude(), in.altitude(), fallback);
    }

    /**
     * How a night without a detection was found: the search along the path predicted from the detected nights alone
     * ({@code detectedOnly}; null with {@code problem} saying why there is none), as {@code recover} makes it, with the
     * stacks at the place found and at the control places; and the night's reported positions ({@code mine}) against
     * the orbit fitted to everything but this night (the detections and the places of the other nights).
     */
    static EvidencePack.FoundNight foundNight(Input in, String session, String date, String from,
                                              OrbitDetermination.Solution detectedOnly, String problem, List<MpcObservation> mine,
                                              ObservingSite site, ObservingSite fallback, PrintStream log) throws Exception {
        String verdict = "not searched";
        int frames = 0, motions = 0;
        long tried = 0;
        double uncertainty = Double.NaN, offset = Double.NaN;
        Double snr = null;
        List<Double> controlSnr = List.of();
        String controls = TargetedSearch.CONTROLS_NONE;
        List<float[][]> stacks = List.of();
        if (detectedOnly != null) {
            TargetedSearch.SessionPath path = path(TargetedSearch.Fitted.of(detectedOnly), in, session, fallback);
            if (path == null || path.frames().isEmpty()) {
                problem = path == null ? "the session has no plate solution" : "the orbit from the detected nights falls on none of its frames";
            } else {
                TargetedSearch.Result r = TargetedSearch.search(session, path, detectedOnly, null, false, in.cloudSpread(), log);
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
                else stacks = searchStacks(path, r, in.maxFrames());
            }
        }
        EvidencePack.Orbit without = null;
        List<EvidencePack.LeftOut> positions = new ArrayList<>();
        try {
            List<OrbitDetermination.SitedObservation> joint = new ArrayList<>(in.detections());
            long mineMin = Long.MAX_VALUE, mineMax = Long.MIN_VALUE;
            for (MpcObservation m : mine) {
                mineMin = Math.min(mineMin, m.midpointMillis());
                mineMax = Math.max(mineMax, m.midpointMillis());
            }
            for (Place p : in.places()) {
                if (session.equals(p.session())) continue;
                long pt = p.observation().observation().midpointMillis();
                if (!mine.isEmpty() && pt >= mineMin - EvidencePack.NIGHT_GAP_MILLIS
                        && pt <= mineMax + EvidencePack.NIGHT_GAP_MILLIS) {
                    continue;
                }
                joint.add(p.observation());
            }
            joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
            OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
            var o = solution.orbit();
            without = orbit(o);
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

    /** An orbit as a pack shows it. */
    static EvidencePack.Orbit orbit(FindOrb.Orbit o) {
        String epoch = o.epochIso() == null ? "" : o.epochIso().substring(0, Math.min(10, o.epochIso().length()));
        return new EvidencePack.Orbit(o.a(), o.e(), o.i(), epoch, o.rmsArcsec() == null ? Double.NaN : o.rmsArcsec());
    }

    /**
     * The evidence of an object without an orbit: each night's pictures along the object's own positions
     * ({@link ReportEvidence#pictures}), and its positions in the file without offsets.
     */
    static EvidencePack.ObjectEvidence alongPositions(Input in, List<String> notes) throws Exception {
        List<MpcObservation> observations = new ArrayList<>();
        String trkSub = null;
        for (AdesPsv.Tracklet t : in.tracklets()) {
            observations.addAll(t.observations());
            if (trkSub == null) trkSub = t.permID() != null ? t.permID() : t.provID() != null ? t.provID() : t.trkSub();
        }
        observations.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
        Map<String, ReportEvidence.NightInput> bySession = new LinkedHashMap<>();
        Map<String, String> filters = new LinkedHashMap<>();
        Map<String, EvidencePictures.Night> nightPictures = new LinkedHashMap<>();
        List<EvidencePack.NightEvidence> nights = new ArrayList<>();
        for (ReportEvidence.NightInput night : in.ownNights()) {
            bySession.putIfAbsent(night.session(), night);
            if (night.files().length > 0) filters.putIfAbsent(night.session(), NightFacts.filter(night.files()[0].getFitsHeader()));
            List<MpcObservation> mine = observations.stream().filter(o -> night.session().equals(in.sessionOf().get(o))).toList();
            try {
                ReportEvidence.NightPictures pictures = ReportEvidence.pictures(night, in.maxFrames(), true);
                Observers who = in.observers().get(night.session());
                String how = in.detected().contains(night.session()) ? "detected" : "found along the orbit";
                nightPictures.put(night.session(), pictures.night());
                nights.add(new EvidencePack.NightEvidence(night.session(), pictures.night(), pictures.steps(),
                        who == null ? null : who.program(), who == null ? null : who.observers(), how, mine.size(),
                        EvidencePack.motion(mine)));
            } catch (IllegalArgumentException | java.io.IOException e) {
                notes.add("No pictures of " + night.session() + ": " + e.getMessage() + ".");
            }
        }
        nights.sort(Comparator.comparing(n -> n.night().date()));
        List<EvidencePack.Position> positions = new ArrayList<>();
        List<EvidencePack.SubStackPicture> subStacks = new ArrayList<>();
        for (MpcObservation o : observations) {
            String session = in.sessionOf().get(o);
            var night = bySession.get(session);
            Observers who = in.observers().get(session);
            ObservationSource src = in.sources().get(o);
            FitsFileInformation[] files = night == null ? null : night.files();
            List<FitsFileInformation> usedFrames = framesOf(o, files, src);
            List<EvidencePack.SourceFrame> sourceFrames = usedFrames.stream().map(EvidenceAssembly::sourceFrame).toList();
            String filter = filters.get(session);
            if (filter == null && !usedFrames.isEmpty()) filter = NightFacts.filter(usedFrames.getFirst().getFitsHeader());
            positions.add(EvidencePack.position(o, null, night == null ? null : night.site(), who == null ? null : who.program(),
                    who == null ? null : who.observers(), in.magnitudes().get(o), filter,
                    src == null ? null : src.snr(), sourceFrames));
            if (o.notes() != null && o.notes().contains("K") && night != null && !usedFrames.isEmpty()) {
                EvidencePack.SubStackPicture pic = subStackFromOwnNight(o, usedFrames, night, filter,
                        src == null ? null : src.snr(), nightPictures.get(session), in.maxFrames());
                if (pic != null) subStacks.add(pic);
            }
        }
        return new EvidencePack.ObjectEvidence(in.name(), trkSub, null, nights, positions, notes, List.of(), subStacks);
    }

    /**
     * Builds one reported sub-stack's picture along the fitted orbit from the exact constituent frames returned by
     * {@link #framesOf} (never from saved cut-out indices).
     */
    static EvidencePack.SubStackPicture subStackFromOrbit(MpcObservation o, List<FitsFileInformation> usedFrames,
                                                          TargetedSearch.SessionPath path, FindOrb.Orbit orbit,
                                                          ObservingSite site, double starWidth, String filter, Double snr,
                                                          EvidencePictures.Night nightPic, int maxFrames) throws Exception {
        Map<String, TargetedSearch.PathFrame> byPath = new LinkedHashMap<>();
        Map<String, TargetedSearch.PathFrame> byName = new LinkedHashMap<>();
        for (TargetedSearch.PathFrame pf : path.frames()) {
            byPath.putIfAbsent(pf.file().getFilePath(), pf);
            byName.putIfAbsent(pf.file().getFileName(), pf);
        }
        List<FitsFileInformation> sampled = spread(usedFrames, Math.max(1, maxFrames));
        List<MotionStacks.Point> points = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (FitsFileInformation f : sampled) {
            TargetedSearch.PathFrame pf = byPath.get(f.getFilePath());
            if (pf == null) pf = byName.get(f.getFileName());
            if (pf != null) {
                points.add(new MotionStacks.Point(pf.x(), pf.y(), pf.time().toEpochMilli()));
                files.add(new File(pf.file().getFilePath()));
            } else if (path.wcs() != null && orbit != null && site != null) {
                long mid = midpointMillis(f);
                if (mid == Long.MIN_VALUE) continue;
                var dir = RecoveryEphemeris.direction(orbit, Instant.ofEpochMilli(mid), site);
                double[] xy = dir == null ? null : path.wcs().skyToPixel(dir.ra(), dir.dec());
                if (xy != null && Double.isFinite(xy[0]) && Double.isFinite(xy[1])) {
                    points.add(new MotionStacks.Point(xy[0], xy[1], mid));
                    files.add(new File(f.getFilePath()));
                }
            }
        }
        if (files.isEmpty()) return null;
        MotionStacks.Trio trio = MotionStacks.trio(new FileFrames(files), points, starWidth);
        float[][] img = trio.clean() != null ? trio.clean() : trio.motion();
        return new EvidencePack.SubStackPicture(Instant.ofEpochMilli(o.midpointMillis()), filter, snr, usedFrames.size(),
                trio.clean() != null, img, nightPic);
    }

    /**
     * Builds one reported sub-stack's picture for a single-night pack (without an orbit) from the object's own
     * positions on the constituent frames returned by {@link #framesOf}.
     */
    static EvidencePack.SubStackPicture subStackFromOwnNight(MpcObservation o, List<FitsFileInformation> usedFrames,
                                                             ReportEvidence.NightInput night, String filter, Double snr,
                                                             EvidencePictures.Night nightPic, int maxFrames) throws Exception {
        Map<String, ReportedObjects.Position> byPath = new LinkedHashMap<>();
        FitsFileInformation[] allFiles = night.files();
        for (ReportedObjects.Position p : night.object().positions()) {
            int idx = p.frameNumber() - 1;
            if (idx >= 0 && idx < allFiles.length && allFiles[idx] != null) {
                byPath.putIfAbsent(allFiles[idx].getFilePath(), p);
            }
        }
        List<FitsFileInformation> sampled = spread(usedFrames, Math.max(1, maxFrames));
        List<MotionStacks.Point> points = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (FitsFileInformation f : sampled) {
            ReportedObjects.Position p = byPath.get(f.getFilePath());
            if (p == null) continue;
            long mid = midpointMillis(f);
            points.add(new MotionStacks.Point(p.x(), p.y(), mid == Long.MIN_VALUE ? p.frameNumber() : mid));
            files.add(new File(f.getFilePath()));
        }
        if (files.isEmpty()) return null;
        MotionStacks.Trio trio = MotionStacks.trio(new FileFrames(files), points, ReportEvidence.starWidth(night));
        float[][] img = trio.clean() != null ? trio.clean() : trio.motion();
        return new EvidencePack.SubStackPicture(Instant.ofEpochMilli(o.midpointMillis()), filter, snr, usedFrames.size(),
                trio.clean() != null, img, nightPic);
    }

    /**
     * Extracts per-observation provenance (own S/N, sub-stack frame count, and kept path frame numbers) for one
     * reported object's observations, shared between the CLI and the Asteroids &amp; Comets window.
     */
    public static Map<MpcObservation, ObservationSource> sourcesForReport(ReportedObjects.ReportedObject object,
                                                                          List<MpcObservation> observations,
                                                                          List<SavedMeasurements.SavedSubStack> subStacks) {
        if (object == null || observations == null || observations.isEmpty()) return Map.of();
        Map<MpcObservation, ObservationSource> out = new LinkedHashMap<>();
        if (object.measured()) {
            for (MpcObservation o : observations) {
                boolean stack = o.notes() != null && o.notes().contains("K");
                ReportedObjects.Position matched = null;
                for (ReportedObjects.Position p : object.positions()) {
                    if (stack) {
                        if (p.stacked() && p.midpointMillis() != null && p.midpointMillis() == o.midpointMillis()) {
                            matched = p;
                            break;
                        }
                    } else if (!p.stacked() && p.frameNumber() == o.frameNumber()) {
                        matched = p;
                        break;
                    }
                }
                if (matched != null) {
                    out.put(o, new ObservationSource(matched.snr(), stack ? matched.stackedFrames() : 1, List.of()));
                }
            }
            return out;
        }
        Set<Integer> kept = new TreeSet<>();
        for (ReportedObjects.Position p : object.positions()) if (p.frameNumber() > 0) kept.add(p.frameNumber());
        List<Integer> pathFrames = List.copyOf(kept);
        for (MpcObservation o : observations) {
            SavedMeasurements.SavedSubStack matched = null;
            if (subStacks != null) {
                for (SavedMeasurements.SavedSubStack s : subStacks) {
                    if (s == null) continue;
                    if (s.midpointMillis == o.midpointMillis()
                            || (s.observation != null && s.observation.midpointMillis == o.midpointMillis())) {
                        matched = s;
                        break;
                    }
                }
            }
            Double snr = matched == null ? null : matched.snr;
            Integer count = matched != null && matched.frames > 0 ? matched.frames : null;
            out.put(o, new ObservationSource(snr, count, pathFrames));
        }
        return out;
    }

    /**
     * Resolves the exact session frames (in time order) that went into a reported observation, using frame mid-exposure
     * times and kept path frame numbers — never saved cut-out indices. Single frames match by frame number (checked
     * against midpoint) or nearest midpoint within 2 s; sub-stacks match the consecutive run of frames whose mean
     * mid-exposure time is closest to the observation's midpoint, preferring the object's kept path frames when given
     * (so frames rejected by quality control are not included).
     */
    public static List<FitsFileInformation> framesOf(MpcObservation o, FitsFileInformation[] sessionFiles,
                                                     ObservationSource source) {
        if (o == null || sessionFiles == null || sessionFiles.length == 0) return List.of();
        boolean stack = o.notes() != null && o.notes().contains("K");
        if (!stack) {
            int idx = o.frameNumber() - 1;
            if (idx >= 0 && idx < sessionFiles.length && sessionFiles[idx] != null) {
                long mid = midpointMillis(sessionFiles[idx]);
                if (mid != Long.MIN_VALUE && Math.abs(mid - o.midpointMillis()) <= 2_000L) {
                    return List.of(sessionFiles[idx]);
                }
            }
            FitsFileInformation best = null;
            long bestDiff = Long.MAX_VALUE;
            for (FitsFileInformation f : sessionFiles) {
                if (f == null) continue;
                long mid = midpointMillis(f);
                if (mid == Long.MIN_VALUE) continue;
                long diff = Math.abs(mid - o.midpointMillis());
                if (diff < bestDiff) { bestDiff = diff; best = f; }
            }
            return best != null && bestDiff <= 2_000L ? List.of(best) : List.of();
        }
        List<FitsFileInformation> allPool = new ArrayList<>();
        for (FitsFileInformation f : sessionFiles) {
            if (f != null && midpointMillis(f) != Long.MIN_VALUE) allPool.add(f);
        }
        allPool.sort(Comparator.comparingLong(EvidenceAssembly::midpointMillis));
        if (allPool.isEmpty()) return List.of();
        List<FitsFileInformation> pathPool = new ArrayList<>();
        if (source != null && !source.pathFrames().isEmpty()) {
            Set<Integer> seen = new TreeSet<>(source.pathFrames());
            for (int fn : seen) {
                int idx = fn - 1;
                if (idx >= 0 && idx < sessionFiles.length && sessionFiles[idx] != null
                        && midpointMillis(sessionFiles[idx]) != Long.MIN_VALUE) {
                    pathPool.add(sessionFiles[idx]);
                }
            }
            pathPool.sort(Comparator.comparingLong(EvidenceAssembly::midpointMillis));
        }
        List<FitsFileInformation> refPool = pathPool.isEmpty() ? allPool : pathPool;
        long[] exps = refPool.stream().mapToLong(f -> Math.max(0L, f.getExposureDurationMillis())).sorted().toArray();
        long typical = Math.max(1L, exps[exps.length / 2]);
        int count = source != null && source.frameCount() != null && source.frameCount() > 0
                ? source.frameCount()
                : Math.max(1, (int) Math.round(o.exposureMillis() / (double) typical));
        RunMatch pathMatch = pathPool.size() >= count ? bestRun(pathPool, count, o.midpointMillis()) : null;
        RunMatch chosen = pathMatch;
        if (chosen == null || chosen.distanceMillis() > 5_000.0) {
            RunMatch allMatch = allPool.size() >= count ? bestRun(allPool, count, o.midpointMillis()) : null;
            if (allMatch != null && (chosen == null || allMatch.distanceMillis() < chosen.distanceMillis())) {
                chosen = allMatch;
            }
        }
        double tolerance = Math.max(2_000.0, typical);
        return chosen != null && chosen.distanceMillis() <= tolerance ? chosen.frames() : List.of();
    }

    private record RunMatch(List<FitsFileInformation> frames, double distanceMillis) { }

    private static RunMatch bestRun(List<FitsFileInformation> pool, int count, long targetMidpoint) {
        int bestStart = -1;
        double bestDist = Double.MAX_VALUE;
        for (int s = 0; s + count <= pool.size(); s++) {
            double sum = 0;
            for (int k = s; k < s + count; k++) sum += midpointMillis(pool.get(k));
            double dist = Math.abs(sum / count - targetMidpoint);
            if (dist < bestDist) { bestDist = dist; bestStart = s; }
        }
        return bestStart < 0 ? null : new RunMatch(List.copyOf(pool.subList(bestStart, bestStart + count)), bestDist);
    }

    private static long midpointMillis(FitsFileInformation file) {
        if (file == null || file.getObservationTimestamp() <= 0) return Long.MIN_VALUE;
        return file.getObservationTimestamp() + Math.max(0L, file.getExposureDurationMillis()) / 2L;
    }

    /** Extracts a frame's provenance (original file name without local directory path, and FITS {@code DATE-OBS}). */
    public static EvidencePack.SourceFrame sourceFrame(FitsFileInformation file) {
        if (file == null) return new EvidencePack.SourceFrame("", null);
        Map<String, String> header = file.getFitsHeader();
        String origin = header == null ? null : cleanCard(header.get("SPORIGIN"));
        String name = baseName(origin != null ? origin : file.getFileName());
        String dateObs = header == null ? null : cleanCard(header.get("DATE-OBS"));
        if (dateObs == null && file.getObservationTimestamp() > 0) {
            dateObs = Instant.ofEpochMilli(file.getObservationTimestamp()).toString();
        }
        return new EvidencePack.SourceFrame(name, dateObs);
    }

    private static String cleanCard(String value) {
        if (value == null) return null;
        String v = value.replace("'", "").strip();
        return v.isEmpty() ? null : v;
    }

    private static String baseName(String path) {
        if (path == null) return "";
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    /**
     * What the known-object checks of an object's nights in the pack found, as two detailed records: the known objects
     * near it on the nights it was detected on (each report's {@code identify} check) and on the nights found along its
     * orbit (their recorded checks), and the MPC's Isolated Tracklet File on all of them, each stating the
     * services queried, check/snapshot dates, search radius, magnitude limit and result. A night that was not checked
     * is named.
     */
    public static List<String> knownObjectChecks(String name, EvidencePack.ObjectEvidence o, List<DetectedCheck> detected,
                                                 List<FoundCheck> found) {
        // Nights are named by their dates; only the nights in the pack count.
        Map<String, String> nightOf = new LinkedHashMap<>();
        for (var n : o.nights()) nightOf.put(n.session(), n.night().date());
        java.util.function.Function<String, String> night = s -> nightOf.getOrDefault(s, s);
        List<String> unchecked = new ArrayList<>(), itfUnchecked = new ArrayList<>(), nearby = new ArrayList<>(), agreeing = new ArrayList<>();
        List<String> partialKnown = new ArrayList<>(), partialItf = new ArrayList<>();
        List<String> itfMatches = new ArrayList<>();
        TreeSet<String> dates = new TreeSet<>(), itfDates = new TreeSet<>(), snapshots = new TreeSet<>();
        int checkedKnownNights = 0, checkedItfNights = 0;
        int maxNearbyDays = 0;
        for (DetectedCheck d : detected) {
            String session = d.session(), id = d.objectId();
            if (!nightOf.containsKey(session)) continue;
            var checks = IdentificationChecks.load(d.report());
            var identify = checks == null ? null : checks.identifyResult();
            if (identify == null || !identify.covers(id)) {
                unchecked.add(night.apply(session));
            } else {
                checkedKnownNights++;
                if (identify.atUtc != null && !identify.atUtc.isBlank()) dates.add(identify.atUtc);
                if (!identify.isComplete()) {
                    String detail = identify.problems == null || identify.problems.isEmpty()
                            ? "incomplete" : String.join("; ", identify.problems);
                    partialKnown.add(night.apply(session) + " (" + detail + ")");
                }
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
                checkedItfNights++;
                if (itf.atUtc != null && !itf.atUtc.isBlank()) itfDates.add(itf.atUtc);
                if (itf.snapshotTimeUtc != null && !itf.snapshotTimeUtc.isBlank()) snapshots.add(itf.snapshotTimeUtc);
                maxNearbyDays = Math.max(maxNearbyDays, itf.effectiveNearbyDays());
                if (!itf.isComplete()) {
                    String detail = itf.problems == null || itf.problems.isEmpty()
                            ? "incomplete" : String.join("; ", itf.problems);
                    partialItf.add(night.apply(session) + " (" + detail + ")");
                }
                var matched = itf.matches == null ? null : itf.matches.get(id);
                if (matched != null && matched.sameNight != null) {
                    for (var m : matched.sameNight) {
                        if (m.tracklet != null) itfMatches.add(m.tracklet.trackletId + " on " + night.apply(session));
                    }
                }
            }
        }
        for (FoundCheck f : found) {
            if (!nightOf.containsKey(f.session())) continue;
            if (f.itf() == null) {
                itfUnchecked.add(night.apply(f.session()));
            } else {
                checkedItfNights++;
                if (f.itf().checkedUtc != null && !f.itf().checkedUtc.isBlank()) itfDates.add(f.itf().checkedUtc);
                if (f.itf().snapshotUtc != null && !f.itf().snapshotUtc.isBlank()) snapshots.add(f.itf().snapshotUtc);
                maxNearbyDays = Math.max(maxNearbyDays, f.itf().nearbyDays);
                if (f.itf().sameNight != null) for (var m : f.itf().sameNight) {
                    if (m != null && m.tracklet != null) itfMatches.add(m.tracklet.trackletId + " on " + night.apply(f.session()));
                }
            }
            if (!f.checked()) { unchecked.add(night.apply(f.session())); continue; }
            checkedKnownNights++;
            if (f.checkedUtc() != null && !f.checkedUtc().isBlank()) dates.add(f.checkedUtc());
            if (!f.problems().isEmpty()) {
                partialKnown.add(night.apply(f.session()) + " (" + String.join("; ", f.problems()) + ")");
            }
            for (String a : f.agreeing()) {
                agreeing.add(a + (RecoveryReport.motionCompared(a) ? " moves the same way on " : " is near it on ") + night.apply(f.session()));
            }
        }
        List<String> out = new ArrayList<>();
        StringBuilder known = new StringBuilder(name).append(", known objects (JPL SB-Ident, IMCCE SkyBoT, JPL Horizons; radius ")
                .append(Math.round(NearbyKnown.RADIUS_ARCSEC)).append("″, no magnitude limit");
        String knownDates = formatDateSpan(dates);
        if (knownDates != null) known.append("; checked ").append(knownDates);
        known.append("): ");
        if (checkedKnownNights == 0) {
            known.append(unchecked.isEmpty() ? "not checked" : "not checked on " + String.join(", ", new TreeSet<>(unchecked)));
        } else {
            if (agreeing.isEmpty()) known.append("no known object moves the same way near it");
            else known.append(String.join("; ", agreeing));
            if (!unchecked.isEmpty()) known.append("; not checked on ").append(String.join(", ", new TreeSet<>(unchecked)));
            if (!partialKnown.isEmpty()) known.append("; incomplete on ").append(String.join(", ", partialKnown));
        }
        known.append(".");
        if (!nearby.isEmpty()) known.append(" Nearby: ").append(String.join("; ", nearby)).append(".");
        out.add(known.toString());

        int nearbyDays = maxNearbyDays > 0 ? maxNearbyDays : MpcItfCatalog.DEFAULT_NEARBY_DAYS;
        StringBuilder itf = new StringBuilder(name).append(", MPC Isolated Tracklet File (itf.txt.gz; radius ")
                .append(Math.round(MpcItfCatalog.SAME_NIGHT_RADIUS_ARCSEC)).append("″ same-night, ±")
                .append(nearbyDays).append(" d nearby, no magnitude limit");
        String itfDateSpan = formatDateSpan(itfDates);
        if (itfDateSpan != null) itf.append("; checked ").append(itfDateSpan);
        if (!snapshots.isEmpty()) itf.append(", snapshot ").append(snapshots.last().replace("T", " ").replaceAll(":\\d\\d(\\.\\d+)?Z$", " UTC"));
        itf.append("): ");
        if (checkedItfNights == 0) {
            itf.append("not checked");
        } else {
            if (itfMatches.isEmpty()) itf.append("no tracklet on its nights matches it");
            else itf.append("matching tracklets ").append(String.join(", ", itfMatches));
            if (!itfUnchecked.isEmpty()) itf.append("; not checked on ").append(String.join(", ", new TreeSet<>(itfUnchecked)));
            if (!partialItf.isEmpty()) itf.append("; incomplete on ").append(String.join(", ", partialItf));
        }
        itf.append(".");
        out.add(itf.toString());
        return out;
    }

    private static String formatDateSpan(TreeSet<String> isoInstants) {
        if (isoInstants == null || isoInstants.isEmpty()) return null;
        String first = LONG_DATE.format(Instant.parse(isoInstants.first()));
        String last = LONG_DATE.format(Instant.parse(isoInstants.last()));
        return first.equals(last) ? first : first + " – " + last;
    }

    /**
     * Reads one dataset's known-asteroid O − C summary from a JSON file written by {@code spacepixels-cli offsets}.
     * When {@code label} is null or blank, uses the single session name when only one session is in the file, else the
     * file's name without {@code .json}.
     *
     * @throws IOException when the file cannot be read or does not contain a {@code summary} object
     */
    public static EvidencePack.DatasetOffsets readOffsets(String label, File jsonFile) throws IOException {
        if (jsonFile == null || !jsonFile.isFile()) {
            throw new IOException("Offsets file not found: " + jsonFile);
        }
        String text = Files.readString(jsonFile.toPath(), StandardCharsets.UTF_8);
        JsonElement parsed = JsonParser.parseString(text);
        if (!parsed.isJsonObject()) throw new IOException(jsonFile.getName() + " is not a JSON object.");
        JsonObject root = parsed.getAsJsonObject();
        JsonObject summary = root.has("summary") && root.get("summary").isJsonObject()
                ? root.getAsJsonObject("summary") : null;
        if (summary == null) throw new IOException(jsonFile.getName() + " has no 'summary' section from 'offsets'.");
        String dataset = label == null || label.isBlank() ? inferOffsetsLabel(root, jsonFile) : label.strip();
        EvidencePack.OffsetStats single = parseOffsetStats(summary.get("singleFrames"));
        EvidencePack.OffsetStats stacks = parseOffsetStats(summary.get("subStacks"));
        List<String> sessions = parseOffsetSessions(root);
        return new EvidencePack.DatasetOffsets(dataset, single, stacks, sessions);
    }

    private static List<String> parseOffsetSessions(JsonObject root) {
        if (root == null || !root.has("sessions") || !root.get("sessions").isJsonArray()) return List.of();
        List<String> names = new ArrayList<>();
        for (JsonElement el : root.getAsJsonArray("sessions")) {
            if (!el.isJsonObject()) continue;
            String name = jsonString(el.getAsJsonObject(), "name");
            if (name != null && !names.contains(name)) names.add(name);
        }
        return names;
    }

    private static String inferOffsetsLabel(JsonObject root, File jsonFile) {
        if (root.has("sessions") && root.get("sessions").isJsonArray()) {
            var arr = root.getAsJsonArray("sessions");
            if (arr.size() == 1 && arr.get(0).isJsonObject() && arr.get(0).getAsJsonObject().has("name")) {
                String name = arr.get(0).getAsJsonObject().get("name").getAsString();
                if (name != null && !name.isBlank()) return name;
            }
        }
        String name = jsonFile.getName();
        return name.toLowerCase(Locale.ROOT).endsWith(".json") ? name.substring(0, name.length() - 5) : name;
    }

    private static EvidencePack.OffsetStats parseOffsetStats(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonObject o = element.getAsJsonObject();
        int positions = jsonInt(o, "positions");
        if (positions <= 0) return null;
        int objects = jsonInt(o, "objects");
        int outliers = o.has("outliers") && o.get("outliers").isJsonArray() ? o.getAsJsonArray("outliers").size() : 0;
        return new EvidencePack.OffsetStats(positions, objects,
                jsonDouble(o, "meanRaArcsec"), jsonDouble(o, "meanDecArcsec"),
                jsonDouble(o, "rmsRaArcsec"), jsonDouble(o, "rmsDecArcsec"),
                jsonDouble(o, "medianTotalArcsec"), outliers);
    }

    private static int jsonInt(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber()
                ? o.get(key).getAsInt() : 0;
    }

    private static double jsonDouble(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber()
                ? o.get(key).getAsDouble() : Double.NaN;
    }

    /**
     * Computes lightweight known-asteroid O − C summaries (single frames and any already-saved faint-mover sub-stacks;
     * no FITS pixel reads) for the distinct sessions of {@code reportFolders} that have saved Horizons predictions and
     * known objects. Recovery reports are skipped.
     */
    public static List<EvidencePack.DatasetOffsets> offsetsFromReports(Collection<File> reportFolders,
                                                                       String latitude, String longitude, String altitude) {
        if (reportFolders == null || reportFolders.isEmpty()) return List.of();
        Map<String, List<File>> bySession = new LinkedHashMap<>();
        Set<File> seen = new LinkedHashSet<>();
        for (File folder : reportFolders) {
            if (folder == null || !folder.isDirectory()) continue;
            File abs = folder.getAbsoluteFile();
            if (!seen.add(abs) || RecoveryReport.load(abs) != null) continue;
            bySession.computeIfAbsent(session(abs), k -> new ArrayList<>()).add(abs);
        }
        List<EvidencePack.DatasetOffsets> out = new ArrayList<>();
        for (var entry : bySession.entrySet()) {
            File prepared = entry.getValue().getFirst().getParentFile();
            SolarSystemObjects predictions = prepared == null ? null : SolarSystemStore.load(prepared);
            if (predictions == null) continue;
            List<KnownOffsets.Offset> offsets = new ArrayList<>();
            for (File folder : entry.getValue()) {
                try {
                    NightLinks.Night night = NightLinks.open(folder, latitude, longitude, altitude);
                    for (ReportedObjects.ReportedObject o : night.report().objects()) {
                        if (!ReportedObjects.KNOWN.equals(o.status())) continue;
                        SolarSystemObjects.Body body = KnownOffsets.body(predictions, o.names());
                        if (body == null || body.orbitSolution == null) continue;
                        List<MpcObservation> reported = night.observations(o);
                        if (reported.isEmpty()) continue;
                        offsets.addAll(KnownOffsets.offsets(o.id(), body, reported, !o.measured()));
                    }
                } catch (Exception ignored) { /* best-effort check */ }
            }
            EvidencePack.OffsetStats single = toOffsetStats(offsets.stream().filter(o -> !o.subStack()).toList());
            EvidencePack.OffsetStats stacks = toOffsetStats(offsets.stream().filter(KnownOffsets.Offset::subStack).toList());
            if (single != null || stacks != null) {
                out.add(new EvidencePack.DatasetOffsets(entry.getKey(), single, stacks, List.of(entry.getKey())));
            }
        }
        return out;
    }

    private static EvidencePack.OffsetStats toOffsetStats(List<KnownOffsets.Offset> offsets) {
        if (offsets.isEmpty()) return null;
        KnownOffsets.Summary s = KnownOffsets.summarize(offsets);
        if (s.count() <= 0) return null;
        int objects = (int) offsets.stream().filter(KnownOffsets.Offset::predictionGood).map(KnownOffsets.Offset::name).distinct().count();
        return new EvidencePack.OffsetStats(s.count(), objects, s.meanRaArcsec(), s.meanDecArcsec(),
                s.rmsRaArcsec(), s.rmsDecArcsec(), s.medianTotalArcsec(), s.outliers().size());
    }

    /**
     * Collects each distinct detected session's saved {@code detection_config.json} (and a concise parameter summary)
     * from {@code reportFolders} for pack reproducibility. Recovery reports and reports without a saved config are skipped.
     */
    public static List<EvidencePack.DetectionSettings> detectionSettingsFromReports(Collection<File> reportFolders) {
        if (reportFolders == null || reportFolders.isEmpty()) return List.of();
        Map<String, File> bySession = new LinkedHashMap<>();
        for (File folder : reportFolders) {
            if (folder == null || !folder.isDirectory()) continue;
            File abs = folder.getAbsoluteFile();
            if (RecoveryReport.load(abs) != null) continue;
            File cfg = new File(abs, "detection_config.json");
            if (!cfg.isFile()) continue;
            bySession.putIfAbsent(session(abs), abs);
        }
        List<EvidencePack.DetectionSettings> out = new ArrayList<>();
        for (var entry : bySession.entrySet()) {
            String sess = entry.getKey();
            File report = entry.getValue();
            try {
                String json = Files.readString(new File(report, "detection_config.json").toPath(), StandardCharsets.UTF_8);
                String summary = summarizeDetectionConfig(json, report);
                String safeName = safeFilePrefix(sess) + "_detection_config.json";
                out.add(new EvidencePack.DetectionSettings(sess, safeName, json, summary));
            } catch (IOException ignored) { /* skip unreadable config */ }
        }
        return out;
    }

    /** Extracts the MPC observatory code ({@code ! mpcCode <code>}) from an ADES PSV header, or null when absent. */
    public static String observatoryCode(String ades) {
        if (ades == null || ades.isBlank()) return null;
        for (String line : ades.replace("\r", "").split("\n")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("! mpcCode ")) {
                String code = trimmed.substring("! mpcCode ".length()).strip();
                return code.isEmpty() ? null : code;
            }
            if (trimmed.startsWith("permID")) break;
        }
        return null;
    }

    /**
     * Collects per-session preparation, 16-bit scaling, plate-correction, mask and archive-manifest provenance from
     * a set of detection or recovery report folders (used by the Asteroids &amp; Comets window).
     */
    public static List<EvidencePack.SessionProvenance> sessionProvenanceFromReports(
            Collection<File> reportFolders, List<EvidencePack.DetectionSettings> detectionSettings) {
        if (reportFolders == null || reportFolders.isEmpty()) return List.of();
        Map<String, File> prepared = new LinkedHashMap<>();
        Set<String> detected = new LinkedHashSet<>();
        for (File folder : reportFolders) {
            if (folder == null || !folder.isDirectory()) continue;
            File abs = folder.getAbsoluteFile();
            File parent = abs.getParentFile();
            if (parent == null || !parent.isDirectory()) continue;
            String sess = session(abs);
            prepared.putIfAbsent(sess, parent);
            if (RecoveryReport.load(abs) == null) detected.add(sess);
        }
        return sessionProvenance(prepared, detected, detectionSettings);
    }

    /**
     * Collects per-session preparation, 16-bit conversion, astrometry, data-quality mask and source-manifest
     * provenance for {@code REPRODUCE.txt}. Never copies local machine paths from {@code preparation.json} or
     * manifests.
     */
    public static List<EvidencePack.SessionProvenance> sessionProvenance(
            Map<String, File> preparedBySession, Set<String> detectedSessions,
            List<EvidencePack.DetectionSettings> detectionSettings) {
        if (preparedBySession == null || preparedBySession.isEmpty()) return List.of();
        Map<String, String> configBySession = new LinkedHashMap<>();
        if (detectionSettings != null) {
            for (EvidencePack.DetectionSettings ds : detectionSettings) {
                if (ds != null && ds.session() != null && ds.fileName() != null) {
                    configBySession.putIfAbsent(ds.session(), ds.fileName());
                }
            }
        }
        List<EvidencePack.SessionProvenance> out = new ArrayList<>();
        for (var entry : preparedBySession.entrySet()) {
            String sess = entry.getKey();
            File prepared = entry.getValue();
            if (sess == null || sess.isBlank() || prepared == null || !prepared.isDirectory()) continue;
            boolean isDetected = detectedSessions != null && detectedSessions.contains(sess);
            String role = isDetected ? "detected" : "found along the orbit";
            out.add(readSessionProvenance(sess, prepared.getAbsoluteFile(), role, configBySession.get(sess)));
        }
        return out;
    }

    private static EvidencePack.SessionProvenance readSessionProvenance(String sess, File prepared, String role, String configFile) {
        File source = sourceFolderOf(prepared);
        int frameCount = PreparedFolders.frames(prepared).length;
        String engine = null, tool = null, prepSummary = null, convSummary = null;
        String negOpt = null, outOpt = null;

        File prepJson = new File(prepared, PreparedFolders.MANIFEST);
        if (prepJson.isFile()) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(prepJson.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
                engine = jsonString(root, "engine");
                tool = jsonString(root, "tool");
                String alignment = jsonString(root, "alignment");
                int fc = jsonInt(root, "registeredFrameCount");
                if (fc <= 0) fc = jsonInt(root, "frameCount");
                if (fc <= 0) fc = jsonInt(root, "inputFrameCount");
                if (fc > 0) frameCount = fc;

                if ("SIRIL".equalsIgnoreCase(engine)) {
                    prepSummary = "Aligned with " + (tool != null ? tool : "Siril") + " into prepared 16-bit sequence";
                } else if ("SPACEPIXELS".equalsIgnoreCase(engine)) {
                    prepSummary = "Aligned with SpacePixels star alignment" + (alignment != null ? " (" + alignment + ")" : "");
                } else if ("NONE".equalsIgnoreCase(engine)) {
                    prepSummary = alignment != null ? alignment : "Already aligned (used in place)";
                } else if (alignment != null) {
                    prepSummary = alignment;
                }

                if (root.has("scaling") && root.get("scaling").isJsonObject()) {
                    JsonObject sc = root.getAsJsonObject("scaling");
                    double mult = jsonDouble(root, "intensityMultiplier");
                    if (!Double.isFinite(mult)) mult = jsonDouble(sc, "multiplier");
                    double offset = jsonDouble(sc, "addedOffset");
                    double min = jsonDouble(sc, "minimum");
                    double max = jsonDouble(sc, "maximum");
                    boolean keepNeg = jsonBool(sc, "keepNegative", true);
                    boolean clip = jsonBool(sc, "clipExtremes", false);
                    JsonObject scSum = sc.has("summary") && sc.get("summary").isJsonObject() ? sc.getAsJsonObject("summary") : null;
                    boolean floatsInAdu = scSum != null && jsonBool(scSum, "floatsInAdu", false);
                    negOpt = keepNeg ? "offset" : "clip";
                    if (clip) outOpt = "clip";
                    else if (scSum != null && (jsonInt(scSum, "below") > 0 || jsonInt(scSum, "above") > 0)) outOpt = "preserve";
                    convSummary = formatScaling(mult, offset, min, max, floatsInAdu, clip, keepNeg);
                }
            } catch (Exception ignored) { /* best-effort provenance */ }
        }
        if (convSummary == null) {
            convSummary = scalingFromFirstFrame(prepared);
        }

        // Plate correction & Gaia release provenance
        String astrometry = null, gaiaOpt = null;
        PlateSolutionCorrection corr = PlateSolutionCorrection.load(prepared);
        if (corr != null) {
            String rel = corr.gaiaRelease != null && !corr.gaiaRelease.isBlank() ? corr.gaiaRelease.toUpperCase(Locale.ROOT) : "DR3";
            gaiaOpt = rel.toLowerCase(Locale.ROOT);
            List<String> parts = new ArrayList<>();
            parts.add("Gaia " + rel);
            if (corr.fittedAtUtc != null && corr.fittedAtUtc.length() >= 10) parts.add("fitted " + corr.fittedAtUtc.substring(0, 10));
            boolean hasGlobal = corr.global != null && corr.global.order > 0;
            if (hasGlobal) {
                parts.add("order-" + corr.global.order + " polynomial");
            } else {
                parts.add("header WCS kept");
            }
            if (corr.starsPerFrame > 0) parts.add(corr.starsPerFrame + " stars/frame");
            double p90 = hasGlobal && Double.isFinite(corr.afterP90Px) ? corr.afterP90Px : corr.beforeP90Px;
            if (Double.isFinite(p90) && p90 > 0) parts.add(String.format(Locale.ROOT, "p90 %.2f px", p90));
            astrometry = String.join(", ", parts);
        }

        // Data-quality masks & excluded areas
        int dqCount = countDqMasks(source);
        String masks = summarizeMasks(prepared, dqCount);

        // Optional clean archive manifest (skip if absent, oversized, or containing local filesystem paths)
        String manifestFileName = null, manifestCsv = null;
        File manifestFile = source == null ? null : new File(source, "manifest.csv");
        if (manifestFile != null && manifestFile.isFile() && manifestFile.length() > 0 && manifestFile.length() <= 2 * 1024 * 1024) {
            try {
                String text = Files.readString(manifestFile.toPath(), StandardCharsets.UTF_8);
                if (!containsLocalPath(text)) {
                    manifestFileName = safeFilePrefix(sess) + "_manifest.csv";
                    manifestCsv = text;
                }
            } catch (IOException ignored) { /* manifest optional */ }
        }

        return new EvidencePack.SessionProvenance(sess, frameCount, dqCount, prepSummary, convSummary, astrometry, masks, role,
                configFile, engine, tool, negOpt, outOpt, gaiaOpt, manifestFileName, manifestCsv);
    }

    private static File sourceFolderOf(File prepared) {
        if (prepared == null) return null;
        if (prepared.getName().startsWith(PreparedFolders.PREFIX) && prepared.getParentFile() != null) {
            return prepared.getParentFile();
        }
        return prepared;
    }

    private static String scalingFromFirstFrame(File prepared) {
        File[] frames = PreparedFolders.frames(prepared);
        if (frames.length == 0) {
            try {
                frames = FitsInput.list(prepared);
            } catch (IOException ignored) {
                return null;
            }
        }
        if (frames.length == 0) return null;
        try (Fits fits = new Fits(frames[0])) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            if (hdu == null) return null;
            Header h = hdu.getHeader();
            if (!h.containsKey("SPPSCALE")) {
                int bitpix = h.getIntValue("BITPIX", 0);
                return bitpix == 16 ? "16-bit FITS (no conversion scaling header)" : null;
            }
            double scale = h.getDoubleValue("SPPSCALE", Double.NaN);
            double off = h.getDoubleValue("SPPOFF", 0.0);
            double min = h.getDoubleValue("SPPMIN", Double.NaN);
            double max = h.getDoubleValue("SPPMAX", Double.NaN);
            boolean fAdu = h.getBooleanValue("SPPFADU", false);
            boolean clip = h.getBooleanValue("SPPCLIP", false);
            return formatScaling(scale, off, min, max, fAdu, clip, true);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String formatScaling(double scale, double offset, double min, double max,
                                        boolean floatsInAdu, boolean clip, boolean keepNeg) {
        List<String> parts = new ArrayList<>();
        parts.add("unsigned 16-bit monochrome (linear)");
        if (Double.isFinite(scale) && scale > 0) {
            parts.add(String.format(Locale.ROOT, "scale %.6g", scale));
        }
        if (Double.isFinite(offset) && Math.abs(offset) > 1e-12) {
            parts.add(String.format(Locale.ROOT, "offset %.6g", offset));
        }
        if (Double.isFinite(min) && Double.isFinite(max)) {
            parts.add(String.format(Locale.ROOT, "observed range [%.4g, %.4g]", min, max));
        }
        if (floatsInAdu) parts.add("float ADU input");
        parts.add(keepNeg ? "negatives offset-preserved" : "negatives clipped");
        parts.add(clip ? "extremes clipped" : "no extreme clipping");
        return String.join(", ", parts);
    }

    private static int countDqMasks(File source) {
        if (source == null) return 0;
        File dqDir = new File(source, "dq_masks");
        if (!dqDir.isDirectory()) return 0;
        File[] files = dqDir.listFiles(File::isFile);
        return files == null ? 0 : files.length;
    }

    private static String summarizeMasks(File prepared, int dqCount) {
        int derivedAreas = 0, manualAreas = 0;
        File excluded = new File(prepared, "excluded_areas.json");
        if (excluded.isFile()) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(excluded.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.has("areas") && root.get("areas").isJsonArray()) {
                    for (JsonElement el : root.getAsJsonArray("areas")) {
                        if (!el.isJsonObject()) continue;
                        String src = jsonString(el.getAsJsonObject(), "source");
                        if (src != null && src.toLowerCase(Locale.ROOT).contains("mask")) derivedAreas++;
                        else manualAreas++;
                    }
                }
            } catch (Exception ignored) { /* best-effort */ }
        }
        List<String> parts = new ArrayList<>();
        if (dqCount > 0) parts.add(dqCount + " data-quality mask" + (dqCount == 1 ? "" : "s") + " in dq_masks/");
        if (derivedAreas > 0) parts.add(derivedAreas + " derived excluded area" + (derivedAreas == 1 ? "" : "s"));
        if (manualAreas > 0) parts.add(manualAreas + " manual excluded area" + (manualAreas == 1 ? "" : "s"));
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static boolean containsLocalPath(String text) {
        if (text == null) return false;
        return java.util.regex.Pattern.compile("(?i)(?:^|[,\\s\"'])(?:[a-z]:\\\\|\\\\\\\\|/users/|/home/)").matcher(text).find();
    }

    private static String safeFilePrefix(String session) {
        return session.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String jsonString(JsonObject o, String key) {
        if (o == null || !o.has(key) || !o.get(key).isJsonPrimitive()) return null;
        String s = o.get(key).getAsString();
        return s == null || s.isBlank() ? null : s;
    }

    private static boolean jsonBool(JsonObject o, String key, boolean fallback) {
        return o != null && o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isBoolean()
                ? o.get(key).getAsBoolean() : fallback;
    }

    /** Concise human-readable summary of core detection and faint-mover parameters from {@code detection_config.json}. */
    static String summarizeDetectionConfig(String json, File reportFolder) {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) return "Saved detection configuration";
            JsonObject c = parsed.getAsJsonObject();
            List<String> parts = new ArrayList<>();
            double det = jsonDouble(c, "detectionSigmaMultiplier");
            double grow = jsonDouble(c, "growSigmaMultiplier");
            int minPx = jsonInt(c, "minDetectionPixels");
            if (Double.isFinite(det) && Double.isFinite(grow) && minPx > 0) {
                parts.add(String.format(Locale.ROOT, "frame %.2fσ / grow %.2fσ / %d px", det, grow, minPx));
            }
            double mDet = jsonDouble(c, "masterSigmaMultiplier");
            double mGrow = jsonDouble(c, "masterGrowSigmaMultiplier");
            int mMin = jsonInt(c, "masterMinDetectionPixels");
            if (Double.isFinite(mDet) && Double.isFinite(mGrow) && mMin > 0) {
                parts.add(String.format(Locale.ROOT, "master %.2fσ / %.2fσ / %d px", mDet, mGrow, mMin));
            }
            double fwhm = jsonDouble(c, "starFwhmPixels");
            double jitter = jsonDouble(c, "maxStarJitter");
            if (Double.isFinite(fwhm) && Double.isFinite(jitter)) {
                parts.add(String.format(Locale.ROOT, "FWHM %.2f px, jitter %.2f px", fwhm, jitter));
            }
            boolean fm = c.has("enableFaintMoverSearch") && c.get("enableFaintMoverSearch").isJsonPrimitive()
                    && c.get("enableFaintMoverSearch").getAsBoolean();
            boolean tfm = c.has("enableTrailedFaintMoverSearch") && c.get("enableTrailedFaintMoverSearch").isJsonPrimitive()
                    && c.get("enableTrailedFaintMoverSearch").getAsBoolean();
            if (fm || tfm) {
                String mode = fm && tfm ? "point+trailed" : fm ? "point" : "trailed";
                double score = jsonDouble(c, "faintMoverMinScore");
                parts.add("faint movers " + mode + (Double.isFinite(score) ? String.format(Locale.ROOT, " (score ≥ %.1f)", score) : ""));
            }
            if (reportFolder != null) {
                File data = new File(reportFolder, "report-data.json");
                if (data.isFile()) {
                    try {
                        JsonObject rd = JsonParser.parseString(Files.readString(data.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
                        String sp = rd.has("spacePixelsVersion") && rd.get("spacePixelsVersion").isJsonPrimitive()
                                ? rd.get("spacePixelsVersion").getAsString() : null;
                        String jt = rd.has("jTransientVersion") && rd.get("jTransientVersion").isJsonPrimitive()
                                ? rd.get("jTransientVersion").getAsString() : null;
                        if (sp != null && !sp.isBlank()) {
                            parts.add("detected with SpacePixels " + sp + (jt != null && !jt.isBlank() ? " / JTransient " + jt : ""));
                        }
                    } catch (Exception ignored) { /* version note optional */ }
                }
            }
            return parts.isEmpty() ? "Saved detection configuration" : String.join("; ", parts);
        } catch (Exception ignored) {
            return "Saved detection configuration";
        }
    }

    /** Up to {@code max} of the frames, spread evenly from the first to the last. */
    public static <T> List<T> spread(List<T> frames, int max) {
        if (frames.size() <= max) return frames;
        List<T> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(frames.get((int) Math.round(i * (frames.size() - 1) / (double) (max - 1))));
        return out;
    }

    /** What a night's pictures say about it, from its path, the frames used and the plate solution. */
    static EvidencePictures.Night night(TargetedSearch.SessionPath path, List<MotionStacks.Point> points, int used,
                                        MotionStacks.Trio trio) {
        return NightFacts.of(path.frames().getFirst().time(), path.frames().getLast().time(), path.frames().size(), used,
                path.frames().getFirst().file().getFitsHeader(), path.wcs(), points, trio);
    }

    /**
     * The notes every pack carries, after the objects' own: that the orbits are preliminary, what the magnitudes are
     * (or that there are none), the sub-stack positions left out as marginal detections ({@code weakSubStacks}, by
     * object name, each with its {@code time} and {@code snr}), and the objects whose magnitudes were left out
     * ({@code magnitudesLeftOut}, each with its {@code object} and {@code reason}).
     */
    public static List<String> packNotes(List<EvidencePack.ObjectEvidence> objects, Map<String, List<Map<String, Object>>> weakSubStacks,
                                         List<Map<String, Object>> magnitudesLeftOut) {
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
        weakSubStacks.forEach((name, weak) -> {
            if (weak.isEmpty()) return;
            var times = new ArrayList<String>();
            for (var m : weak) {
                Object snr = m.get("snr");
                times.add(String.valueOf(m.get("time")).replace('T', ' ').replace("Z", " UTC")
                        + (snr == null ? "" : String.format(Locale.ROOT, " (signal-to-noise %.1f)", ((Number) snr).doubleValue())));
            }
            notes.add(name + ": " + weak.size() + (weak.size() == 1 ? " sub-stack position is" : " sub-stack positions are")
                    + " left out of the ADES file as marginal detections (signal-to-noise below "
                    + String.format(Locale.ROOT, "%.0f", io.github.ppissias.jtransient.core.SubStackAstrometry.CLEAR_SNR)
                    + ", which the MPC asks not to report): " + String.join(", ", times) + ".");
        });
        for (var m : magnitudesLeftOut) {
            notes.add(m.get("object") + ": its magnitudes are left out of the ADES file, as its colour is not an asteroid's: "
                    + m.get("reason") + ".");
        }
        return notes;
    }
}
