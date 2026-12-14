/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.FileFrames;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.ObservingSite;

import java.io.File;
import java.io.PrintStream;
import java.time.Instant;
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
     */
    public record Input(String name, List<AdesPsv.Tracklet> tracklets, Map<MpcObservation, String> sessionOf,
                        List<OrbitDetermination.SitedObservation> detections, Set<String> detected, List<Place> places,
                        Map<String, File> prepared, Map<String, Observers> observers,
                        Map<MpcObservation, AdesPsv.Photometry> magnitudes, String latitude, String longitude, String altitude,
                        double cloudSpread, int maxFrames) { }

    /** One object's evidence: its orbit, nights (pictures along the orbit) and positions with their offsets from the orbit. */
    public static EvidencePack.ObjectEvidence object(Input in, PrintStream log) throws Exception {
        List<OrbitDetermination.SitedObservation> joint = new ArrayList<>(in.detections());
        for (Place p : in.places()) joint.add(p.observation());
        joint.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        var orbit = solution.orbit();
        var fitted = new EvidencePack.Orbit(orbit.a(), orbit.e(), orbit.i(), orbit.epochIso().substring(0, 10), orbit.rmsArcsec());
        List<MpcObservation> observations = new ArrayList<>();
        String trkSub = null;
        for (AdesPsv.Tracklet t : in.tracklets()) {
            observations.addAll(t.observations());
            if (trkSub == null) trkSub = t.permID() != null ? t.permID() : t.provID() != null ? t.provID() : t.trkSub();
        }
        observations.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
        List<String> sessions = new ArrayList<>(new LinkedHashSet<>(observations.stream().map(in.sessionOf()::get).toList()));
        Set<String> detected = new TreeSet<>(in.detected());
        Map<String, TargetedSearch.SessionPath> paths = new LinkedHashMap<>();
        Map<String, String> filters = new LinkedHashMap<>();
        List<EvidencePack.NightEvidence> nights = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        var fallback = joint.getFirst().site();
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
            var source = new FileFrames(files);
            MotionStacks.Trio trio = MotionStacks.trio(source, points, starWidth);
            MotionStacks.Steps steps = MotionStacks.steps(source, points, starWidth);
            List<MpcObservation> mine = observations.stream().filter(o -> session.equals(in.sessionOf().get(o))).toList();
            Observers who = in.observers().get(session);
            String how = detected.contains(session) ? "detected" : "found along the orbit";
            nights.add(new EvidencePack.NightEvidence(session, night(path, points, files.size(), trio), steps,
                    who == null ? null : who.program(), who == null ? null : who.observers(), how, mine.size(),
                    EvidencePack.motion(mine)));
        }
        List<EvidencePack.Position> positions = new ArrayList<>();
        for (MpcObservation o : observations) {
            String session = in.sessionOf().get(o);
            var path = paths.get(session);
            var site = path != null && path.site() != null ? path.site() : fallback;
            Observers who = in.observers().get(session);
            positions.add(EvidencePack.position(o, orbit, site, who == null ? null : who.program(),
                    who == null ? null : who.observers(), in.magnitudes().get(o), filters.get(session)));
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
        return new EvidencePack.ObjectEvidence(in.name(), trkSub, fitted, nights, positions, notes, found);
    }

    /** Where an orbit falls in a session's prepared frames ({@link TargetedSearch#path}); null without prepared frames. */
    private static TargetedSearch.SessionPath path(OrbitDetermination.Solution solution, Input in, String session,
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
            TargetedSearch.SessionPath path = path(detectedOnly, in, session, fallback);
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
            for (Place p : in.places()) if (!session.equals(p.session())) joint.add(p.observation());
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
