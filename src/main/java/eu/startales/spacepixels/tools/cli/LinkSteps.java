package eu.startales.spacepixels.tools.cli;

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
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import io.github.ppissias.jtransient.core.PathSearch;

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
                boolean trailedOnly = reports.size() > 1 && report.equals(reports.get(1));
                boolean skipTrailed = reports.size() > 1 && report.equals(reports.get(0));
                NightLinks.Night night = NightLinks.open(report, s.latitude, s.longitude, s.altitude);
                List<NightLinker.Candidate> found = NightLinker.candidates(night, session.name(), report.getName(),
                        ObjectSteps.scores(report), trailedOnly);
                if (skipTrailed) {
                    found = found.stream().filter(c -> !eu.startales.spacepixels.mpc.ReportedObjects.TRAILED_FAINT_MOVER.equals(c.kind())).toList();
                }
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
            if (session.duplicateOf() != null) continue;
            SessionPath path = path(solution, site, session);
            if (path == null || path.frames().isEmpty()) continue;
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("session", session.name());
            s.put("framesInside", path.frames().size());
            s.put("frames", path.files().length);
            s.put("first", frame(path.frames().getFirst()));
            s.put("last", frame(path.frames().getLast()));
            found.add(s);
        }
        out.put("sessions", found);
        return out;
    }

    /** One frame where an orbit falls: the frame, its middle time, the pixel position, and the uncertainty (or null). */
    record PathFrame(FitsFileInformation file, int number, Instant time, double x, double y, Double semiMajorArcmin) { }

    /** Where an orbit falls in a session: the frames it lies inside, in order, the session's frames and its plate solution. */
    record SessionPath(List<PathFrame> frames, FitsFileInformation[] files, WcsCoordinateTransformer wcs) { }

    /**
     * Where an orbit falls in a prepared session's frames (through the session's plate solution with its correction),
     * for {@code coverage}, {@code recover} and the board's blinks; null for an unprepared or unsolved session.
     */
    static SessionPath path(OrbitDetermination.Solution solution, ObservingSite site, WorkspaceSession session) throws Exception {
        if (session.prepared() == null) return null;
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readFiles(); }
        var resolved = WcsSolutionResolver.resolve(null, files, PlateSolutionCorrection.load(session.prepared()));
        if (resolved == null) return null;
        var wcs = resolved.getTransformer();
        List<PathFrame> inside = new ArrayList<>();
        for (int k = 0; k < files.length; k++) {
            FitsFileInformation file = files[k];
            Instant mid = Instant.ofEpochMilli(file.getObservationTimestamp() + file.getExposureDurationMillis() / 2);
            RecoveryEphemeris.Point p = RecoveryEphemeris.predict(solution.orbit(), solution.recoverySamples(), mid, site);
            if (p == null) continue;
            double[] px = wcs.skyToPixel(p.direction().ra(), p.direction().dec());
            if (px == null) continue;
            if (px[0] < 0 || px[1] < 0 || px[0] >= file.getSizeWidth() || px[1] >= file.getSizeHeight()) continue;
            inside.add(new PathFrame(file, k + 1, mid, px[0], px[1], p.ellipse() == null ? null : p.ellipse().semiMajorArcmin()));
        }
        return new SessionPath(inside, files, wcs);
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
     * Searches one session for the named objects along their joint orbit (JTransient's {@link PathSearch}):
     * the signal-to-noise on the predicted path and at up to four control places 400 px away on the same frames, the
     * offset from the prediction, and the position found, as an observation at the middle frame. The verdict:
     * {@code found} at 5 or more and at least 2 above every control, {@code possible} at 4 or more and at least 1 above
     * every control, else {@code not found}: a wide search reaches higher noise peaks, which the controls measure.
     */
    static Map<String, Object> recover(Workspace workspace, List<String> keys, WorkspaceSession session, Double radiusArcsec,
                                       PrintStream log) throws Exception {
        if (session.prepared() == null) throw new CliException(CliException.NEEDS_OPTION, session.name() + " is not prepared.");
        var joint = observations(workspace, keys, log);
        OrbitDetermination.Solution solution = OrbitDetermination.fitSited(joint);
        ObservingSite site = joint.getFirst().site();
        SessionPath onPath = path(solution, site, session);
        if (onPath == null) throw new CliException(CliException.NEEDS_OPTION, session.name() + " has no plate solution: run 'solve'.");
        FitsFileInformation[] files = onPath.files();
        var wcs = onPath.wcs();
        List<PathSearch.Position> path = new ArrayList<>();
        double semiMajor = 0;
        for (PathFrame p : onPath.frames()) {
            if (p.semiMajorArcmin() != null) semiMajor = Math.max(semiMajor, p.semiMajorArcmin());
            path.add(new PathSearch.Position(p.number() - 1, p.x(), p.y()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("objects", keys);
        out.put("orbit", elements(solution.orbit()));
        out.put("session", session.name());
        out.put("framesOnPath", path.size());
        if (path.size() < 3) {
            out.put("verdict", "not searched: the path lies in " + path.size() + " frames, three are needed");
            return out;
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
        out.put("searchRadiusArcsec", WorkspaceSession.round(radius));
        out.put("uncertaintySemiMajorArcsec", WorkspaceSession.round(semiMajor * 60));
        out.put("starWidthPixels", WorkspaceSession.round(fwhm));
        if (probe == null) { out.put("verdict", "not searched: no usable pixels on the path"); return out; }
        double controlMax = result.controlMax();
        out.put("snr", WorkspaceSession.round(probe.snr()));
        out.put("offsetArcsec", WorkspaceSession.round(Math.hypot(probe.dx(), probe.dy()) * scale));
        out.put("controlSnr", result.controls().stream().map(c -> WorkspaceSession.round(c.snr())).toList());
        double margin = Double.isNaN(controlMax) ? Double.POSITIVE_INFINITY : probe.snr() - controlMax;
        out.put("verdict", probe.snr() >= 5 && margin >= 2 ? "found" : probe.snr() >= 4 && margin >= 1 ? "possible" : "not found");
        FitsFileInformation middle = files[centre.frame()];
        var found = wcs.pixelToSky(centre.x() + probe.dx(), centre.y() + probe.dy());
        out.put("position", Map.of("frame", middle.getFileName(),
                "time", Instant.ofEpochMilli(middle.getObservationTimestamp() + middle.getExposureDurationMillis() / 2).toString(),
                "x", WorkspaceSession.round(centre.x() + probe.dx()), "y", WorkspaceSession.round(centre.y() + probe.dy()),
                "raDegrees", Math.round(found.getRaDegrees() * 1e6) / 1e6, "decDegrees", Math.round(found.getDecDegrees() * 1e6) / 1e6));
        return out;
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
