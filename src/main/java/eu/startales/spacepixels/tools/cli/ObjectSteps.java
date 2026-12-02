package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.KnownObjectIdentification;
import eu.startales.spacepixels.mpc.LaterIdentifications;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NearbyKnown;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code objects} and {@code itf} commands: a session's reported objects with observations reduced against the
 * Gaia-checked plate solution (as the Asteroids &amp; Comets window reduces them), artefact flags, and their matches in
 * the MPC's Isolated Tracklet File.
 */
final class ObjectSteps {
    /** Stateless. */
    private ObjectSteps() { }

    /** Pixels from the frame border within which an object is flagged {@code edge}. */
    static final int EDGE_PIXELS = 25;

    /**
     * The reports a command reads: the one named, or the latest report covering the point search and the latest
     * covering the short-trail search (a single {@code both} report covers both and supersedes older separate reports).
     */
    static List<File> reports(WorkspaceSession session, String named) {
        List<File> all = session.reports();
        if (named != null) {
            for (File report : all) if (report.getName().equals(named)) return List.of(report);
            throw new CliException(CliException.INVALID_INPUT, "No report " + named + " in " + session.name() + ".");
        }
        File point = null, trailed = null;
        for (File report : all) {
            Object search = ReportSummary.of(report).get("search");
            if ("both".equals(search)) { point = report; trailed = report; }
            else if ("trailed".equals(search)) trailed = report;
            else point = report;
        }
        List<File> chosen = new ArrayList<>();
        if (point != null) chosen.add(point);
        if (trailed != null && !trailed.equals(point)) chosen.add(trailed);
        return chosen;
    }

    /**
     * Whether {@code trailed} object should be skipped when reading {@code report} among {@code reports}: when two
     * separate reports cover a session, the first contributes tracks and point faint movers and the second only
     * trailed faint movers.
     */
    static boolean skipForReport(List<File> reports, File report, boolean trailed) {
        if (reports.size() <= 1) return false;
        return report.equals(reports.get(1)) ? !trailed : trailed;
    }

    /**
     * Identify all for the session's reports (as the Asteroids &amp; Comets window does): asks JPL and SkyBoT, without a
     * magnitude limit, for every known object near the objects that are not Known yet, compares every object with the
     * session's predictions with those added, and marks Possible an unconfirmed object with a known one within 1′ whose
     * motion agrees. The changes are saved beside each report as later identifications, which {@code objects},
     * {@code link} and {@code export} read; the objects found are added to the session's predictions.
     */
    static Map<String, Object> identify(WorkspaceSession session, Workspace workspace, String report, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        List<File> reports = reports(session, report);
        if (reports.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
        File prepared = session.prepared();
        try {
            var settings = workspace.settings();
            FitsFileInformation[] files = frames(prepared);
            var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
            if (resolved == null) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No plate solution: run 'solve' first.");
            var header = resolved.getTransformer();
            var solution = KnownObjectIdentification.sessionSolution(header, PlateSolutionCorrection.load(prepared), files);
            var observer = SolarSystemQuery.observer(files, workspace.config());
            String today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
            List<Map<String, Object>> out = new ArrayList<>();
            for (File folder : reports) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                var objects = night.report().objects();
                var unidentified = objects.stream().filter(o -> !ReportedObjects.KNOWN.equals(o.status())).toList();
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("report", folder.getName());
                r.put("objectsAskedAbout", unidentified.size());
                out.add(r);
                if (unidentified.isEmpty()) continue;
                KnownObjectIdentification.Search search;
                try {
                    search = KnownObjectIdentification.search(night.report(), unidentified, header, solution, observer);
                } catch (IllegalStateException nothing) {
                    r.put("problem", nothing.getMessage());
                    continue;
                }
                log.println(session.name() + ": known objects near " + search.places().size() + " objects of " + folder.getName()
                        + " (JPL and SkyBoT, no magnitude limit)");
                SolarSystemObjects fetched = new SolarSystemClient().fetchNear(search.query(), search.around(),
                        NearbyKnown.RADIUS_ARCSEC, text -> log.println("  " + text));
                if (fetched.source == null || fetched.source.isEmpty()) {
                    String why = fetched.problems.isEmpty() ? "JPL did not answer." : String.join(" ", fetched.problems);
                    entry.put("reports", out);
                    return SessionSteps.fail(entry, CliException.EXTERNAL, "The known objects could not be fetched (" + why + "); run identify again later.");
                }
                SolarSystemObjects saved = SolarSystemStore.load(prepared);
                var outcome = KnownObjectIdentification.apply(night.report(), objects, saved, fetched, search, solution, today);
                if (outcome.merged() && outcome.added() > 0) SolarSystemStore.save(prepared, outcome.used());
                var later = new LinkedHashMap<>(LaterIdentifications.load(folder));
                List<Map<String, Object>> changed = new ArrayList<>();
                for (var c : outcome.confirmed().changed()) {
                    later.put(c.after().id(), KnownObjectIdentification.entry(c.after(), "Identify all"));
                    changed.add(change(c.after(), c.before().status()));
                }
                for (var p : outcome.possible()) {
                    later.put(p.id(), KnownObjectIdentification.entry(p, "Identify all"));
                    changed.add(change(p, objects.stream().filter(o -> o.id().equals(p.id())).findFirst().map(ReportedObjects.ReportedObject::status).orElse(null)));
                }
                if (!changed.isEmpty()) LaterIdentifications.save(folder, later);
                r.put("knownObjectsNearby", fetched.bodies.size());
                r.put("addedToPredictions", outcome.added());
                r.put("changed", changed);
                r.put("withoutKnownNearby", unidentified.stream().filter(o -> outcome.nearby().getOrDefault(o.id(), List.of())
                        .stream().noneMatch(NearbyKnown.Match::motionAgrees)).count());
                List<Map<String, Object>> nearby = new ArrayList<>();
                for (var e : outcome.nearby().entrySet()) {
                    if (e.getValue().isEmpty()) continue;
                    Map<String, Object> n = new LinkedHashMap<>();
                    n.put("id", e.getKey());
                    n.put("known", e.getValue().stream().map(KnownObjectIdentification::describe).toList());
                    nearby.add(n);
                }
                r.put("nearby", nearby);
                if (!fetched.problems.isEmpty()) r.put("problems", fetched.problems);
            }
            entry.put("reports", out);
            entry.put("status", "identified");
            return entry;
        } catch (CliException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return SessionSteps.fail(entry, CliException.INTERNAL, "Interrupted.");
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Identification failed: " + failure.getMessage());
        }
    }

    private static Map<String, Object> change(ReportedObjects.ReportedObject after, String before) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", after.id());
        c.put("from", before);
        c.put("to", after.status());
        c.put("names", after.names());
        c.put("note", after.note());
        return c;
    }

    /**
     * The session's objects, report by report: kind, known-object status and names, rate and direction, observations
     * (tracks: measured frame by frame; faint movers: measured in sub-stacks when asked, else none) and artefact flags.
     */
    static Map<String, Object> objects(WorkspaceSession session, Workspace workspace, String report, boolean measureFaintMovers,
                                       Set<String> ids, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        List<File> reports = reports(session, report);
        if (reports.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
        try {
            var settings = workspace.settings();
            FitsFileInformation[] files = null;
            List<Map<String, Object>> out = new ArrayList<>();
            for (File folder : reports) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                Map<String, double[]> scores = scores(folder);
                Set<String> trailLines = trailLines(night.report());
                int width = night.report().frames().isEmpty() ? 0 : night.report().frames().get(0).width();
                int height = night.report().frames().isEmpty() ? 0 : night.report().frames().get(0).height();
                for (ReportedObjects.ReportedObject o : night.report().objects()) {
                    if (!ids.isEmpty() && !ids.contains(o.id())) continue;
                    // When two separate reports cover the session, the first gives tracks and point movers, the second trailed movers.
                    if (skipForReport(reports, folder, o.trailed())) continue;
                    Map<String, Object> obj = new LinkedHashMap<>();
                    obj.put("report", folder.getName());
                    obj.put("id", o.id());
                    obj.put("kind", o.kind());
                    obj.put("status", o.status());
                    obj.put("names", o.names());
                    obj.put("frames", o.positions().size());
                    obj.put("speedArcsecPerHour", o.speedArcsecPerHour());
                    obj.put("positionAngleDegrees", o.positionAngleDegrees());
                    double[] score = scores.get(o.id());
                    if (score != null) obj.put("score", WorkspaceSession.round(score[0]));
                    List<MpcObservation> observations = List.of();
                    String source;
                    if (o.measured()) {
                        observations = night.observations(o);
                        source = "measured";
                    } else if (!night.observations(o).isEmpty()) {
                        observations = night.observations(o);
                        source = "sub-stacks measured in the window";
                    } else if (measureFaintMovers && o.faintMover() && o.motion() != null && night.reduction().reduction() != null) {
                        if (files == null) files = frames(session.prepared());
                        log.println(session.name() + ": measuring " + o.id() + " in sub-stacks");
                        var measured = FaintMoverSubStacks.measure(night.report(), o, files, night.reduction().reduction(), () -> false);
                        observations = measured == null ? List.of() : measured.observations();
                        source = "sub-stacks";
                    } else {
                        source = "none (a faint mover's path is fitted; --measure-faint-movers measures it)";
                    }
                    obj.put("observationSource", source);
                    obj.put("observations", observations.stream().map(ObjectSteps::observation).toList());
                    obj.put("flags", flags(o, score, trailLines, width, height));
                    out.add(obj);
                }
            }
            entry.put("reports", reports.stream().map(File::getName).toList());
            entry.put("objects", out);
            entry.put("status", "listed");
            return entry;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Objects could not be read: " + failure.getMessage());
        }
    }

    /** An observation as output: time, sky position with uncertainty, frame and pixel position, notes. */
    static Map<String, Object> observation(MpcObservation m) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("time", Instant.ofEpochMilli(m.midpointMillis()).toString());
        o.put("raDegrees", Math.round(m.raDegrees() * 1e7) / 1e7);
        o.put("decDegrees", Math.round(m.decDegrees() * 1e7) / 1e7);
        o.put("raSigmaArcsec", WorkspaceSession.round(m.rmsRaArcsec()));
        o.put("decSigmaArcsec", WorkspaceSession.round(m.rmsDecArcsec()));
        o.put("frame", m.frameNumber());
        o.put("x", WorkspaceSession.round(m.x()));
        o.put("y", WorkspaceSession.round(m.y()));
        if (m.notes() != null && !m.notes().isBlank()) o.put("notes", m.notes());
        return o;
    }

    /**
     * Artefact flags: {@code satellite-trail line} (a short-trail faint mover sharing its direction, within 4°, with at
     * least three others lying within 80 px across its line: pieces of one trail), {@code stationary} (the faint
     * mover's signal stacks better without motion than with it) and {@code edge} (within {@value #EDGE_PIXELS} px of
     * the frame border).
     */
    static List<String> flags(ReportedObjects.ReportedObject o, double[] score, Set<String> trailLines, int width, int height) {
        List<String> flags = new ArrayList<>();
        if (trailLines.contains(o.id())) flags.add("satellite-trail line");
        if (score != null && score.length > 1 && score[1] > score[0]) flags.add("stationary");
        if (width > 0 && !o.positions().isEmpty()) {
            double x = o.positions().stream().mapToDouble(ReportedObjects.Position::x).average().orElse(0);
            double y = o.positions().stream().mapToDouble(ReportedObjects.Position::y).average().orElse(0);
            if (x < EDGE_PIXELS || y < EDGE_PIXELS || x > width - EDGE_PIXELS || y > height - EDGE_PIXELS) flags.add("edge");
        }
        return flags;
    }

    /** The short-trail faint movers that lie on a common line with at least three others (see {@link #flags}). */
    static Set<String> trailLines(ReportedObjects.Report report) {
        List<ReportedObjects.ReportedObject> trailed = report.objects().stream().filter(o -> o.trailed() && o.motion() != null).toList();
        Set<String> onLines = new java.util.HashSet<>();
        for (var a : trailed) {
            double angle = Math.atan2(a.motion().vyPerMinute(), a.motion().vxPerMinute());
            double ux = Math.cos(angle), uy = Math.sin(angle);
            int mates = 0;
            for (var b : trailed) {
                if (a == b) continue;
                double other = Math.atan2(b.motion().vyPerMinute(), b.motion().vxPerMinute());
                double diff = Math.toDegrees(Math.abs(((other - angle) % Math.PI + 1.5 * Math.PI) % Math.PI - 0.5 * Math.PI));
                if (diff > 4) continue;
                double across = Math.abs(-(b.motion().x() - a.motion().x()) * uy + (b.motion().y() - a.motion().y()) * ux);
                if (across < 80) mates++;
            }
            if (mates >= 3) onLines.add(a.id());
        }
        return onLines;
    }

    /** Each faint mover's (FM# and FT#) score and stationary score from the report's data, by ID. */
    static Map<String, double[]> scores(File report) {
        Map<String, double[]> scores = new HashMap<>();
        try {
            JsonObject data = JsonParser.parseString(Files.readString(new File(report, "report-data.json").toPath(),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            for (String key : List.of("faintMovers", "trailedFaintMovers")) if (data.has(key)) for (var e : data.getAsJsonArray(key)) {
                JsonObject fm = e.getAsJsonObject();
                double s = fm.has("score") ? fm.get("score").getAsDouble() : Double.NaN;
                double st = fm.has("stationaryScore") && !fm.get("stationaryScore").isJsonNull() ? fm.get("stationaryScore").getAsDouble() : Double.NaN;
                scores.put(fm.get("id").getAsString(), new double[]{s, st});
            }
        } catch (Exception unreadable) {
            return scores;
        }
        return scores;
    }

    private static FitsFileInformation[] frames(File prepared) throws Exception {
        try (FitsImportService importer = new FitsImportService(prepared, null)) {
            return importer.readFiles();
        }
    }

    /**
     * Matches every object of the chosen sessions' reports in the MPC Isolated Tracklet File in one scan: same-night
     * tracklets and tracklets of nearby nights ({@value MpcItfCatalog#DEFAULT_NEARBY_DAYS} days), as **Check MPC ITF…**
     * does. Uses the cached copy SpacePixels keeps, downloading it when missing or when {@code refresh}.
     */
    static Map<String, Object> itf(Workspace workspace, List<WorkspaceSession> sessions, String report, boolean refresh,
                                   PrintStream log) throws Exception {
        Path home = Path.of(System.getProperty("user.home"));
        var status = MpcItfCatalog.cacheStatus(home);
        if (!status.exists() || refresh) {
            log.println("Downloading the MPC Isolated Tracklet File...");
            MpcItfCatalog.download(home, refresh, (done, total) -> { });
        }
        Map<String, String> owner = new HashMap<>();
        List<MpcItfCatalog.FindingQuery> queries = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        var settings = workspace.settings();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            List<File> folders = reports(session, report);
            if (folders.isEmpty()) continue;
            var solution = eu.startales.spacepixels.fits.WcsSolutionResolver.resolve(null, frames(session.prepared()),
                    eu.startales.spacepixels.platesolve.PlateSolutionCorrection.load(session.prepared()));
            if (solution == null) continue;
            for (File folder : folders) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                Set<String> trailedIds = new java.util.HashSet<>();
                for (var o : night.report().objects()) if (o.trailed()) trailedIds.add(o.id());
                for (var q : MpcItfCatalog.queries(night.report(), solution.getTransformer())) {
                    if (skipForReport(folders, folder, trailedIds.contains(q.id()))) continue;
                    String key = session.name() + "/" + folder.getName() + "#" + q.id();
                    owner.put(key, q.id());
                    queries.add(new MpcItfCatalog.FindingQuery(key, q.epochMillis(), q.raDegrees(), q.decDegrees(),
                            q.raRateArcsecPerHour(), q.decRateArcsecPerHour()));
                }
            }
        }
        log.println("Scanning the ITF for " + queries.size() + " objects...");
        var search = MpcItfCatalog.search(MpcItfCatalog.cacheFile(home), queries, MpcItfCatalog.DEFAULT_NEARBY_DAYS, lines -> { });
        result.put("itfSnapshot", search.snapshotTime() == null ? null : search.snapshotTime().toString());
        result.put("objectsChecked", queries.size());
        List<Map<String, Object>> matches = new ArrayList<>();
        for (var e : search.byFinding().entrySet()) {
            var m = e.getValue();
            if (!m.hasSameNight() && !m.hasNearbyNights()) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            String key = e.getKey();
            row.put("session", key.substring(0, key.indexOf('/')));
            row.put("report", key.substring(key.indexOf('/') + 1, key.indexOf('#')));
            row.put("id", owner.get(key));
            row.put("sameNight", m.sameNight().stream().map(ObjectSteps::match).toList());
            row.put("nearbyNights", m.nearbyNights().stream().map(ObjectSteps::match).toList());
            matches.add(row);
        }
        matches.sort(java.util.Comparator.comparing((Map<String, Object> r) -> (String) r.get("session")).thenComparing(r -> (String) r.get("id")));
        result.put("matches", matches);
        return result;
    }

    private static Map<String, Object> match(MpcItfCatalog.Match m) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("tracklet", m.tracklet().trackletId());
        o.put("observatory", m.tracklet().observatoryCode());
        o.put("observations", m.tracklet().observationCount());
        o.put("deltaDays", WorkspaceSession.round(m.deltaDays()));
        o.put("offsetArcsec", WorkspaceSession.round(m.offsetArcsec()));
        if (m.speedDiffArcsecPerHour() != null) o.put("rateDifferenceArcsecPerHour", WorkspaceSession.round(m.speedDiffArcsecPerHour()));
        if (m.paDiffDegrees() != null) o.put("directionDifferenceDegrees", WorkspaceSession.round(m.paDiffDegrees()));
        o.put("description", MpcItfCatalog.describeMatch(m));
        return o;
    }
}
