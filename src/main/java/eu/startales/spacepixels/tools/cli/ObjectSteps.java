package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.ItfPlaceCheck;
import eu.startales.spacepixels.mpc.KnownObjectIdentification;
import eu.startales.spacepixels.mpc.LaterIdentifications;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.MpcRecords;
import eu.startales.spacepixels.mpc.NearbyKnown;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.report.WeakSignal;
import eu.startales.spacepixels.mpc.SavedMeasurements;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.FetchStep;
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
     * Coverage-based report selection for a session: resolves ordinary tracks, point faint movers, and trailed faint
     * movers independently across reports (preferring completed faint-mover searches over partial ones, and falling
     * back to partial only when no completed search exists). When a single report is named via {@code --report}, all
     * three kinds come from that report. {@code notes} says which older report's faint movers were left out, or could
     * not be checked, because of what it was detected from.
     */
    record Selection(List<File> reports, File tracks, File point, File trailed, List<String> notes) {
        boolean isEmpty() { return reports.isEmpty(); }

        /** Whether {@code object} read from {@code report} belongs to this selection. */
        boolean includes(File report, ReportedObjects.ReportedObject object) {
            return includes(report, object.faintMover(), object.trailed());
        }

        /** Whether an object with the given kind flags read from {@code report} belongs to this selection. */
        boolean includes(File report, boolean faintMover, boolean trailed) {
            if (!faintMover) return report.equals(tracks);
            return trailed ? report.equals(this.trailed) : report.equals(point);
        }

        /** Puts the notes into a command's entry, when there are any. */
        void describe(Map<String, Object> entry) {
            if (!notes.isEmpty()) entry.put("reportNotes", notes);
        }
    }

    /**
     * Resolves which report(s) cover ordinary tracks, point faint movers, and trailed faint movers for {@code session}
     * (or selects {@code named} for all three kinds when {@code --report} is given). Tracks come from the latest report.
     * An older report's faint movers are taken only when it was detected from the same inputs as the latest (the
     * frames, the frames left out, the excluded areas, as the reports record them): after a frame was excluded and only
     * the point search was run again, an older short-trail search would bring back what the frame produced. A report
     * from before reports recorded their inputs is taken, with a note that it could not be checked.
     */
    static Selection select(WorkspaceSession session, String named) {
        List<File> all = session.reports();
        if (named != null) {
            for (File report : all) {
                if (report.getName().equals(named)) return new Selection(List.of(report), report, report, report, List.of());
            }
            throw new CliException(CliException.INVALID_INPUT, "No report " + named + " in " + session.name() + ".");
        }
        if (all.isEmpty()) return new Selection(List.of(), null, null, null, List.of());
        File tracks = all.get(all.size() - 1);
        record Seen(File report, String search, ReportInputs data, Boolean sameInputs) { }
        List<Seen> seen = new ArrayList<>();
        ReportInputs latest = null;
        for (File report : all) {
            String search = ReportSummary.search(report);
            if (!"point".equals(search) && !"trailed".equals(search) && !"both".equals(search)) continue;
            if (latest == null) latest = ReportInputs.of(tracks);
            ReportInputs data = report.equals(tracks) ? latest : ReportInputs.of(report);
            Boolean same = report.equals(tracks) ? Boolean.TRUE
                    : latest.recorded() == null || data.recorded() == null ? null : latest.recorded().equals(data.recorded());
            seen.add(new Seen(report, search, data, same));
        }
        // The report covering a kind of faint mover: the latest completed search, else the latest partial one.
        java.util.function.BiFunction<Boolean, Boolean, File> covering = (trailedKind, anyInputs) -> {
            File completed = null, partial = null;
            for (Seen s : seen) {
                if (!anyInputs && Boolean.FALSE.equals(s.sameInputs())) continue;
                String status;
                if (!trailedKind) {
                    if (!"point".equals(s.search()) && !"both".equals(s.search())) continue;
                    status = s.data().pointStatus();
                } else {
                    if (!"trailed".equals(s.search()) && !"both".equals(s.search())) continue;
                    status = s.data().trailedStatus();
                    if (status == null && "trailed".equals(s.search())) status = s.data().pointStatus();
                }
                if ("completed".equals(status)) completed = s.report();
                else if (!isSkippedStatus(status)) partial = s.report();
            }
            return completed != null ? completed : partial;
        };
        File point = covering.apply(false, false), trailed = covering.apply(true, false);
        List<String> notes = new ArrayList<>();
        String[] kinds = {"point", "short-trail"};
        File[] chosen = {point, trailed};
        for (int k = 0; k < 2; k++) {
            File stale = covering.apply(k == 1, true);
            if (stale != null && !stale.equals(chosen[k])) {
                notes.add(stale.getName() + ": its " + kinds[k] + " faint movers are left out: it was detected from other "
                        + "frames, frames left out or excluded areas than " + tracks.getName() + ". Run 'detect' with that "
                        + "search to search them again.");
            }
            File used = chosen[k];
            if (used != null && !used.equals(tracks) && seen.stream().anyMatch(s -> s.report().equals(used) && s.sameInputs() == null)) {
                String line = used.getName() + ": its " + kinds[k] + " faint movers are used, but whether it was detected "
                        + "from the same frames, frames left out and excluded areas as " + tracks.getName()
                        + " cannot be told: one of them is from before reports recorded them.";
                notes.add(line);
            }
        }
        List<File> ordered = new ArrayList<>();
        for (File report : all) {
            if (report.equals(tracks) || report.equals(point) || report.equals(trailed)) ordered.add(report);
        }
        return new Selection(List.copyOf(ordered), tracks, point, trailed, List.copyOf(notes));
    }

    /** The distinct report folders chosen by {@link #select(WorkspaceSession, String)}, oldest first. */
    static List<File> reports(WorkspaceSession session, String named) {
        return select(session, named).reports();
    }

    /**
     * What report selection needs of a report's data: the status of each faint-mover search (lower case, null when it
     * has none) and the inputs it was detected from as one text (null when the report does not record them). Read
     * as a stream, so the findings, most of the file, are skipped rather than held.
     */
    record ReportInputs(String pointStatus, String trailedStatus, String recorded) {
        static ReportInputs of(File report) {
            File file = new File(report, "report-data.json");
            if (!file.isFile()) return new ReportInputs(null, null, null);
            try (com.google.gson.stream.JsonReader in = new com.google.gson.stream.JsonReader(
                    Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8))) {
                String point = null, trailed = null;
                com.google.gson.JsonElement frames = null, rejected = null, areas = null;
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "faintMoverSearch" -> point = status(JsonParser.parseReader(in));
                        case "trailedFaintMoverSearch" -> trailed = status(JsonParser.parseReader(in));
                        case "inputFrames" -> frames = JsonParser.parseReader(in);
                        case "rejectedFrames" -> rejected = JsonParser.parseReader(in);
                        case "excludedAreas" -> areas = JsonParser.parseReader(in);
                        default -> in.skipValue();
                    }
                }
                return new ReportInputs(point, trailed, frames == null ? null : frames + "|" + rejected + "|" + areas);
            } catch (Exception unreadable) {
                return new ReportInputs(null, null, null);
            }
        }

        private static String status(com.google.gson.JsonElement search) {
            if (search == null || !search.isJsonObject()) return null;
            var status = search.getAsJsonObject().get("status");
            return status == null || status.isJsonNull() ? null : status.getAsString().trim().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static boolean isSkippedStatus(String status) {
        return "skipped".equals(status) || "off".equals(status) || "disabled".equals(status);
    }

    /**
     * Identify all for the session's reports (as the Asteroids &amp; Comets window does): asks JPL and SkyBoT, without a
     * magnitude limit, for every known object near the objects that are not Known yet, compares every object with the
     * session's predictions with those added, and marks Possible an unconfirmed object with a known one within 1′ whose
     * motion agrees. The changes are saved beside each report as later identifications, which {@code objects},
     * {@code link} and {@code export} read; the objects found are added to the session's predictions.
     */
    /**
     * The checks of a recovery kept in the Follow-up planner, as its Search a session tab makes them: the known objects
     * within 1′ of the find, and the tracklets of its night in the MPC's Isolated Tracklet File, recorded in the
     * recovery report, which the export reads. When only the second could not be made the entry says so and carries
     * the exit code {@link CliException#PARTIAL}.
     */
    private static Map<String, Object> identifyRecovery(WorkspaceSession session, Workspace workspace, String report,
                                                        Map<String, Object> entry, PrintStream log) {
        File prepared = session.prepared();
        File folder = prepared == null ? null : new File(prepared, report);
        if (folder == null || eu.startales.spacepixels.mpc.RecoveryReport.load(folder) == null) {
            throw new CliException(CliException.INVALID_INPUT, "No recovery report " + report + " in " + session.name() + ".");
        }
        entry.put("report", report);
        log.println(session.name() + ": known objects near the recovery in " + report + " (JPL and SkyBoT, no magnitude limit)");
        try {
            var info = eu.startales.spacepixels.mpc.RecoveryReport.checkKnown(folder, workspace.config(),
                    eu.startales.spacepixels.mpc.RecoveryReport.linkedNames(folder), text -> log.println("  " + text));
            entry.put("knownObjectsChecked", info.knownObjectsChecked());
            entry.put("known", eu.startales.spacepixels.mpc.RecoveryReport.knownWords(info));
            try {
                info = RecoveryReport.checkItf(folder, CACHED_ITF.file(false, log), Instant.now(), lines -> { });
            } catch (java.io.IOException failed) {
                entry.put("itfProblem", "The Isolated Tracklet File check could not be made: " + failed.getMessage());
                entry.put("exitCode", CliException.PARTIAL);
            }
            describe(entry, info);
            return entry;
        } catch (java.io.IOException failed) {
            return SessionSteps.fail(entry, CliException.EXTERNAL, failed.getMessage());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return SessionSteps.fail(entry, CliException.EXTERNAL, "The known-object check was interrupted.");
        }
    }

    /** A recovery's check against the Isolated Tracklet File, and whether it can be exported, as listed. */
    private static void describe(Map<String, Object> entry, RecoveryReport.Info info) {
        entry.put("itf", ItfPlaceCheck.words(info.itf()));
        String block = info.exportBlock();
        entry.put("exportable", block == null);
        if (block != null) entry.put("notExportedBecause", block);
    }

    /** Gives the copy of the MPC's Isolated Tracklet File to search, a newer one when asked; tests give their own. */
    @FunctionalInterface
    interface ItfArchive {
        Path file(boolean refresh, PrintStream log) throws java.io.IOException, InterruptedException;
    }

    /** SpacePixels' cached copy of the Isolated Tracklet File, downloaded when there is none or a newer one is asked for. */
    static final ItfArchive CACHED_ITF = (refresh, log) -> {
        Path home = Path.of(System.getProperty("user.home"));
        if (!MpcItfCatalog.cacheStatus(home).exists() || refresh) {
            log.println("Downloading the MPC Isolated Tracklet File...");
            MpcItfCatalog.download(home, refresh, (done, total) -> { });
        }
        return MpcItfCatalog.cacheFile(home);
    };

    /** Seam for fetching known objects near a recovered visit, defaulting to {@link SolarSystemClient#fetchNear}. */
    @FunctionalInterface
    interface KnownVisitFetcher {
        SolarSystemObjects fetch(SolarSystemQuery query, List<double[]> around, double radiusArcsec,
                                 SolarSystemClient.Progress progress) throws java.io.IOException, InterruptedException;
    }

    /** Outcome of {@link #identifyObject}: the JSON result and the command exit code. */
    record ObjectIdentifyResult(Map<String, Object> document, int exitCode) { }

    /**
     * Checks known asteroids and comets within {@value NearbyKnown#RADIUS_ARCSEC}″ (no magnitude limit) for every
     * confirmed recovered visit recorded in {@code objects/<name>.object.json}, using the same rules as
     * {@link RecoveryReport#checkKnown}, and saves the results back to the object file.
     */
    static ObjectIdentifyResult identifyObject(Workspace workspace, String name, PrintStream log) throws Exception {
        return identifyObject(workspace, name, false, log);
    }

    /**
     * Checks known asteroids and comets within {@value NearbyKnown#RADIUS_ARCSEC}″ (no magnitude limit) for every
     * confirmed recovered visit recorded in {@code objects/<name>.object.json}, and the tracklets of its night in the
     * MPC's Isolated Tracklet File, skipping what already has a completed, problem-free check unless {@code again} is
     * true. A visit without a measured motion is given its orbit's first ({@link LinkedObjects#recordOrbitMotions}).
     */
    static ObjectIdentifyResult identifyObject(Workspace workspace, String name, boolean again, PrintStream log) throws Exception {
        return identifyObject(workspace, name,
                (query, around, radius, progress) -> new SolarSystemClient().fetchNear(query, around, radius, progress),
                CACHED_ITF, Instant.now(), again, log);
    }

    /**
     * As {@link #identifyObject(Workspace, String, boolean, PrintStream)}, with the known objects, the Isolated Tracklet
     * File and the time given, for tests.
     */
    static ObjectIdentifyResult identifyObject(Workspace workspace, String name, KnownVisitFetcher fetcher, ItfArchive archive,
                                               Instant now, boolean again, PrintStream log) throws Exception {
        File objectFile = LinkedObjects.file(workspace, name);
        if (!objectFile.isFile()) {
            throw new CliException(CliException.INVALID_INPUT, "No object " + name + " (" + objectFile + "): make it with 'object'.");
        }
        LinkedObjects.ObjectFile object = LinkedObjects.read(workspace, name);
        List<String> objectNames = objectKnownNames(workspace, object);
        List<Map<String, Object>> visitOut = new ArrayList<>();
        int attempted = 0, failed = 0;
        boolean changed = LinkedObjects.recordOrbitMotions(workspace, object, log);
        for (LinkedObjects.Visit v : object.visits) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("session", v.session);
            if (v.from != null) row.put("from", v.from);
            row.put("verdict", v.verdict);
            row.put("clearSubStacks", v.clearSubStacks);
            if (!TargetedSearch.FOUND.equals(v.verdict)) {
                row.put("status", "skipped");
                row.put("reason", "not a confirmed recovery verdict");
                String block = v.exportBlock();
                row.put("exportable", block == null);
                if (block != null) row.put("notExportedBecause", block);
                visitOut.add(row);
                continue;
            }
            if (!again && v.knownObjectsChecked && (v.knownProblems == null || v.knownProblems.isEmpty())) {
                row.put("status", "existing");
                row.put("knownObjectsChecked", true);
                row.put("known", RecoveryReport.knownWords(true, v.agreeingKnown, v.itself, v.knownProblems));
                visitOut.add(row);
                continue;
            }
            NearbyKnown.Place place = v.skyPlace();
            if (place == null || v.timeMillis == null) {
                row.put("status", "skipped");
                row.put("reason", "the visit has no sky position to check around");
                String block = v.exportBlock();
                row.put("exportable", block == null);
                if (block != null) row.put("notExportedBecause", block);
                visitOut.add(row);
                continue;
            }
            attempted++;
            try {
                WorkspaceSession session = workspace.sessions(List.of(v.session)).getFirst();
                File prepared = session.prepared();
                if (prepared == null) {
                    throw new java.io.IOException("Session " + v.session + " is not prepared.");
                }
                FitsFileInformation[] files = frames(prepared);
                var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
                long[] span = SolarSystemQuery.observingSpan(files);
                if (resolved == null || span == null) {
                    throw new java.io.IOException("Session " + v.session + " has no plate solution or frame times.");
                }
                var observer = RecoveryReport.observerForSession(files, v.savedSite(), workspace.config());
                var query = new SolarSystemQuery(resolved.getTransformer(), files[0].getSizeWidth(), files[0].getSizeHeight(),
                        span[0], span[1], Double.POSITIVE_INFINITY, observer);
                log.println(name + " (" + v.session + "): known objects near recovered visit (JPL and SkyBoT, no magnitude limit)");
                SolarSystemObjects fetched = fetcher.fetch(query, List.<double[]>of(new double[]{place.ra(), place.dec()}),
                        NearbyKnown.RADIUS_ARCSEC, text -> log.println("  " + text));
                RecoveryReport.KnownEvaluation eval = RecoveryReport.evaluateKnown(place, v.timeMillis, fetched, objectNames);
                v.knownObjectsChecked = eval.complete();
                v.knownCheckedUtc = now.toString();
                v.agreeingKnown = new ArrayList<>(eval.agreeingKnown());
                v.itself = new ArrayList<>(eval.itself());
                v.knownProblems = new ArrayList<>(eval.knownProblems());
                changed = true;
                row.put("status", "checked");
                row.put("knownObjectsChecked", eval.complete());
                if (!eval.knownProblems().isEmpty()) row.put("knownProblems", eval.knownProblems());
                row.put("known", RecoveryReport.knownWords(eval.complete(), eval.agreeingKnown(), eval.itself(), eval.knownProblems()));
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                failed++;
                SessionSteps.fail(row, CliException.EXTERNAL, "The known-object check was interrupted.");
            } catch (Exception failure) {
                failed++;
                SessionSteps.fail(row, CliException.EXTERNAL, failure.getMessage());
            }
            visitOut.add(row);
        }
        // The visits' nights in the Isolated Tracklet File, all in one scan; without it the known objects still count.
        String itfProblem = null;
        try {
            if (!checkItf(object, archive, false, again, now, log).isEmpty()) changed = true;
        } catch (java.io.IOException unavailable) {
            itfProblem = "The Isolated Tracklet File check could not be made: " + unavailable.getMessage();
        }
        describeExport(object, visitOut);
        if (changed) LinkedObjects.write(workspace, object);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("object", name);
        result.put("file", objectFile.getPath());
        result.put("visits", visitOut);
        if (object.visits.isEmpty() && !object.places.isEmpty()) {
            result.put("note", "Legacy board places have no recorded visit evidence; re-import them with 'object ... --board ... --panel ...' before running 'identify --object'.");
        }
        if (itfProblem != null) result.put("itfProblem", itfProblem);
        int code = failed == 0 ? itfProblem == null ? CliException.OK : CliException.PARTIAL
                : failed == attempted ? CliException.EXTERNAL : CliException.PARTIAL;
        return new ObjectIdentifyResult(result, code);
    }

    /**
     * Looks the object's confirmed visits up in the MPC's Isolated Tracklet File, in one scan, and keeps the answer with
     * each; those already checked are left unless {@code again}. The file is only fetched when there is a visit to
     * check. Gives the visits checked.
     */
    private static Set<LinkedObjects.Visit> checkItf(LinkedObjects.ObjectFile object, ItfArchive archive, boolean refresh, boolean again,
                                                     Instant now, PrintStream log) throws java.io.IOException, InterruptedException {
        Map<String, LinkedObjects.Visit> byId = new LinkedHashMap<>();
        List<MpcItfCatalog.FindingQuery> queries = new ArrayList<>();
        for (int i = 0; i < object.visits.size(); i++) {
            LinkedObjects.Visit v = object.visits.get(i);
            NearbyKnown.Place place = v.skyPlace();
            if (!TargetedSearch.FOUND.equals(v.verdict) || place == null || (v.itf != null && !again)) continue;
            byId.put("visit" + i, v);
            queries.add(ItfPlaceCheck.query("visit" + i, place, v.timeMillis));
        }
        if (queries.isEmpty()) return Set.of();
        Path file = archive.file(refresh, log);
        log.println(object.name + ": scanning the MPC Isolated Tracklet File for " + queries.size() + " recovered visit"
                + (queries.size() == 1 ? "" : "s"));
        ItfPlaceCheck.run(file, queries, now, null).forEach((id, check) -> byId.get(id).itf = check);
        return Set.copyOf(byId.values());
    }

    /**
     * Adds to each checked visit's row its Isolated Tracklet File check and whether it can be exported, once all visits
     * have their checks: confirmed visits of one night count together (e.g. a single g frame and a single r frame).
     */
    private static void describeExport(LinkedObjects.ObjectFile object, List<Map<String, Object>> rows) {
        for (int i = 0; i < object.visits.size(); i++) {
            LinkedObjects.Visit v = object.visits.get(i);
            Map<String, Object> row = rows.get(i);
            if (TargetedSearch.FOUND.equals(v.verdict)) {
                if (v.motionFrom != null) row.put("motionFrom", v.motionFrom);
                if (v.itf != null) row.put("itfCheckedUtc", v.itf.checkedUtc);
                row.put("itf", ItfPlaceCheck.words(v.itf));
            }
            if (!"checked".equals(row.get("status")) && !"existing".equals(row.get("status"))) continue;
            int nightClear = sameNightClearSubStacks(v, object.visits);
            String block = v.exportBlock(v.clearSubStacks, nightClear);
            row.put("exportable", block == null);
            if (block != null) row.put("notExportedBecause", block);
        }
    }

    /**
     * Makes only the Isolated Tracklet File check of a linked object's confirmed recovered visits ({@code itf --object}),
     * as {@link #identifyObject} makes it with the known-object check: those not checked yet, or all of them when
     * {@code again} or when a newer copy is fetched ({@code refresh}).
     */
    static Map<String, Object> itfObject(Workspace workspace, String name, ItfArchive archive, boolean refresh, boolean again,
                                         Instant now, PrintStream log) throws Exception {
        File objectFile = LinkedObjects.file(workspace, name);
        if (!objectFile.isFile()) {
            throw new CliException(CliException.INVALID_INPUT, "No object " + name + " (" + objectFile + "): make it with 'object'.");
        }
        LinkedObjects.ObjectFile object = LinkedObjects.read(workspace, name);
        boolean changed = LinkedObjects.recordOrbitMotions(workspace, object, log);
        Set<LinkedObjects.Visit> checked = checkItf(object, archive, refresh, again || refresh, now, log);
        if (changed || !checked.isEmpty()) LinkedObjects.write(workspace, object);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (LinkedObjects.Visit v : object.visits) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("session", v.session);
            if (v.from != null) row.put("from", v.from);
            row.put("verdict", v.verdict);
            row.put("status", checked.contains(v) ? "checked" : v.itf != null ? "existing" : "skipped");
            if (v.itf == null) {
                row.put("reason", TargetedSearch.FOUND.equals(v.verdict) ? "the visit has no sky position to check"
                        : "not a confirmed recovery verdict");
            }
            rows.add(row);
        }
        describeExport(object, rows);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("object", name);
        result.put("file", objectFile.getPath());
        result.put("visits", rows);
        return result;
    }

    /**
     * Makes only the Isolated Tracklet File check of a recovery kept in the Follow-up planner
     * ({@code itf --report recovery_<time>}), for the sessions that hold that report, and records it there.
     */
    static Map<String, Object> itfRecovery(List<WorkspaceSession> sessions, String report, ItfArchive archive, boolean refresh,
                                           Instant now, PrintStream log) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        Path file = null;
        for (WorkspaceSession session : sessions) {
            File folder = session.prepared() == null ? null : new File(session.prepared(), report);
            if (folder == null || session.duplicateOf() != null || RecoveryReport.load(folder) == null) continue;
            if (file == null) file = archive.file(refresh, log);
            log.println(session.name() + ": scanning the MPC Isolated Tracklet File for the recovery in " + report);
            var info = RecoveryReport.checkItf(folder, file, now, null);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("session", session.name());
            row.put("report", report);
            describe(row, info);
            rows.add(row);
        }
        if (rows.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "No recovery report " + report + " in the sessions.");
        return new LinkedHashMap<>(Map.of("recoveries", rows));
    }

    /** Total clear sub-stacks across confirmed, clean visits on the same observing night as {@code target}. */
    private static int sameNightClearSubStacks(LinkedObjects.Visit target, List<LinkedObjects.Visit> visits) {
        if (!target.confirmedAndClean() || target.timeMillis == null || target.clearSubStacks < 1) return 0;
        int sum = 0;
        for (LinkedObjects.Visit other : visits) {
            if (other == null || !other.confirmedAndClean() || other.timeMillis == null || other.clearSubStacks < 1) continue;
            if (Math.abs(other.timeMillis - target.timeMillis) > eu.startales.spacepixels.mpc.EvidencePack.NIGHT_GAP_MILLIS) continue;
            if (!eu.startales.spacepixels.mpc.NightLinks.sameSite(target.savedSite(), other.savedSite())) continue;
            sum += other.clearSubStacks;
        }
        return sum;
    }

    /** Collects known names and manual MPC designations across a linked object's detections. */
    private static List<String> objectKnownNames(Workspace workspace, LinkedObjects.ObjectFile object) {
        var names = new ArrayList<String>();
        for (String key : object.detections) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            if (slash < 0 || hash < slash) continue;
            try {
                WorkspaceSession session = workspace.sessions(List.of(key.substring(0, slash))).getFirst();
                File prepared = session.prepared();
                if (prepared == null) continue;
                File folder = new File(prepared, key.substring(slash + 1, hash));
                String id = key.substring(hash + 1);
                var report = ReportedObjects.load(folder);
                var later = LaterIdentifications.load(folder);
                var objects = later.isEmpty() ? report.objects() : LaterIdentifications.apply(report.objects(), later);
                for (var o : objects) {
                    if (id.equals(o.id()) && o.names() != null) names.addAll(o.names());
                }
                var record = MpcRecords.load(folder).get(id);
                if (record != null && MpcRecords.tidy(record.designation) != null) {
                    names.add(MpcRecords.tidy(record.designation));
                }
            } catch (Exception unreadable) {
                // Best effort: an unreadable report contributes no names.
            }
        }
        return names;
    }

    /** Seam for fetching known objects for session-level {@code identify}, defaulting to {@link SolarSystemClient#fetchNear}. */
    @FunctionalInterface
    interface SessionIdentifyFetcher {
        SolarSystemObjects fetch(SolarSystemQuery query, List<double[]> around, double radiusArcsec,
                                 SolarSystemObjects saved, SolarSystemClient.Progress progress)
                throws java.io.IOException, InterruptedException;
    }

    static Map<String, Object> identify(WorkspaceSession session, Workspace workspace, String report, PrintStream log) {
        return identify(session, workspace, report,
                (query, around, radius, saved, progress) -> new SolarSystemClient().fetchNear(query, around, radius, saved, progress),
                log);
    }

    /** Package-private overload with injectable fetcher seam for deterministic offline tests. */
    static Map<String, Object> identify(WorkspaceSession session, Workspace workspace, String report,
                                        SessionIdentifyFetcher fetcher, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        if (report != null && report.startsWith(eu.startales.spacepixels.mpc.RecoveryReport.PREFIX)) {
            return identifyRecovery(session, workspace, report, entry, log);
        }
        Selection selection = select(session, report);
        if (selection.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
        selection.describe(entry);
        File prepared = session.prepared();
        try {
            var settings = workspace.settings();
            FitsFileInformation[] files = frames(prepared);
            var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
            if (resolved == null) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No plate solution: run 'solve' first.");
            var header = resolved.getTransformer();
            PlateSolutionCorrection correction = PlateSolutionCorrection.load(prepared);
            var solution = KnownObjectIdentification.sessionSolution(header, correction, files);
            var observer = SolarSystemQuery.observer(files, workspace.config());
            String today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
            List<Map<String, Object>> out = new ArrayList<>();
            // Each report's objects and where they are; one question to JPL and SkyBoT then covers all the reports of
            // the session (its point and short-trail reports share the field and the time).
            record Asked(File folder, NightLinks.Night night, List<ReportedObjects.ReportedObject> objects,
                         List<ReportedObjects.ReportedObject> unidentified, KnownObjectIdentification.Search search, Map<String, Object> r) { }
            List<Asked> asked = new ArrayList<>();
            List<double[]> around = new ArrayList<>();
            for (File folder : selection.reports()) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                var objects = night.report().objects().stream().filter(o -> selection.includes(folder, o)).toList();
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
                asked.add(new Asked(folder, night, objects, unidentified, search, r));
                around.addAll(search.around());
            }
            if (!asked.isEmpty()) {
                int places = asked.stream().mapToInt(a -> a.search().places().size()).sum();
                log.println(session.name() + ": known objects near " + places + " objects of "
                        + String.join(", ", asked.stream().map(a -> a.folder().getName()).toList()) + " (JPL and SkyBoT, no magnitude limit)");
                SolarSystemObjects fetched = fetcher.fetch(asked.getFirst().search().query(), around,
                        NearbyKnown.RADIUS_ARCSEC, SolarSystemStore.load(prepared), text -> log.println("  " + text));
                entry.put("fetchSeconds", FetchStep.secondsByStep(fetched.fetchSteps));
                if (fetched.source == null || fetched.source.isEmpty()) {
                    String why = fetched.problems.isEmpty() ? "JPL did not answer." : String.join(" ", fetched.problems);
                    entry.put("reports", out);
                    return SessionSteps.fail(entry, CliException.EXTERNAL, "The known objects could not be fetched (" + why + "); run identify again later.");
                }
                if (!fetched.problems.isEmpty()) entry.put("problems", fetched.problems);
                for (Asked a : asked) {
                    File folder = a.folder();
                    var objects = a.objects();
                    var unidentified = a.unidentified();
                    var search = a.search();
                    Map<String, Object> r = a.r();
                    SolarSystemObjects saved = SolarSystemStore.load(prepared);
                    var outcome = KnownObjectIdentification.apply(a.night().report(), objects, saved, fetched, search, solution, today);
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
                    IdentificationChecks.CheckInputs inputs = IdentificationChecks.CheckInputs.forIdentify(
                            a.night().report(), header, correction, files, observer, search.epochMillis());
                    IdentificationChecks.recordIdentify(folder, "identify", search.places().keySet(),
                            fetched.problems, inputs, fetched.bodies == null ? 0 : fetched.bodies.size(), outcome.nearby());
                    r.put("knownObjectsNearby", outcome.nearby().values().stream().flatMap(List::stream)
                            .map(m -> m.name()).distinct().count());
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
                }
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
        Selection selection = select(session, report);
        if (selection.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
        selection.describe(entry);
        try {
            var settings = workspace.settings();
            FitsFileInformation[] files = null;
            List<Map<String, Object>> out = new ArrayList<>();
            for (File folder : selection.reports()) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                Map<String, double[]> scores = scores(folder);
                Set<String> trailLines = trailLines(night.report());
                int width = night.report().frames().isEmpty() ? 0 : night.report().frames().get(0).width();
                int height = night.report().frames().isEmpty() ? 0 : night.report().frames().get(0).height();
                for (ReportedObjects.ReportedObject o : night.report().objects()) {
                    if (!ids.isEmpty() && !ids.contains(o.id())) continue;
                    if (!selection.includes(folder, o)) continue;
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
                        source = "saved sub-stacks";
                    } else if (measureFaintMovers && o.faintMover() && o.motion() != null && night.reduction().reduction() != null) {
                        if (files == null) files = frames(session.prepared());
                        log.println(session.name() + ": measuring " + o.id() + " in sub-stacks");
                        var red = night.reduction().reduction();
                        var measured = FaintMoverSubStacks.measure(night.report(), o, files, red, () -> false);
                        observations = measured == null ? List.of() : measured.observations();
                        source = measured != null && SavedMeasurements.saveSubStacks(night.report().folder(), o.id(),
                                measured.measurements(), observations, red.release().code(), red.fittedAtUtc())
                                ? "sub-stacks, saved" : "sub-stacks";
                    } else {
                        source = "none (a faint mover's path is fitted; --measure-faint-movers measures it)";
                    }
                    obj.put("observationSource", source);
                    obj.put("observations", observations.stream().map(ObjectSteps::observation).toList());
                    obj.put("flags", flags(o, score, trailLines, width, height));
                    out.add(obj);
                }
            }
            entry.put("reports", selection.reports().stream().map(File::getName).toList());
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
        if (m.astCat() != null && !m.astCat().isBlank()) o.put("astCat", m.astCat());
        if (m.notes() != null && !m.notes().isBlank()) o.put("notes", m.notes());
        return o;
    }

    /**
     * Artefact flags: {@code satellite-trail line} (a short-trail faint mover sharing its direction, within 4°, with at
     * least three others lying within 80 px across its line: pieces of one trail), {@code stationary} (the faint
     * mover's signal stacks better without motion than with it) and {@code edge} (within {@value #EDGE_PIXELS} px of
     * the frame border), and the informational {@code weak signal} note (a faint mover scoring below
     * {@link WeakSignal#SCORE_BELOW} with no known-object match).
     */
    static List<String> flags(ReportedObjects.ReportedObject o, double[] score, Set<String> trailLines, int width, int height) {
        List<String> flags = new ArrayList<>();
        if (trailLines.contains(o.id())) flags.add("satellite-trail line");
        if (score != null && score.length > 1 && score[1] > score[0]) flags.add("stationary");
        if (o.faintMover() && score != null && WeakSignal.applies(score[0],
                !o.names().isEmpty() || ReportedObjects.KNOWN.equals(o.status()))) {
            flags.add("weak signal");
        }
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
            return importer.readHeaders();
        }
    }

    /**
     * Matches every object of the chosen sessions' reports in the MPC Isolated Tracklet File in one scan: same-night
     * tracklets and tracklets of nearby nights ({@value MpcItfCatalog#DEFAULT_NEARBY_DAYS} days), as **Check MPC ITF…**
     * does. Uses the cached copy SpacePixels keeps, downloading it when missing or when {@code refresh}. A recovery
     * report is checked by {@link #itfRecovery}.
     */
    static Map<String, Object> itf(Workspace workspace, List<WorkspaceSession> sessions, String report, boolean refresh,
                                   PrintStream log) throws Exception {
        if (report != null && report.startsWith(RecoveryReport.PREFIX)) {
            return itfRecovery(sessions, report, CACHED_ITF, refresh, Instant.now(), log);
        }
        return itfFromArchive(workspace, sessions, report, CACHED_ITF.file(refresh, log), log);
    }

    /** Scans {@code itfArchive} for the chosen sessions' reports and persists structured ITF evidence per report. */
    static Map<String, Object> itfFromArchive(Workspace workspace, List<WorkspaceSession> sessions, String report,
                                              Path itfArchive, PrintStream log) throws Exception {
        record ReportItfContext(File folder, IdentificationChecks.CheckInputs inputs, Map<String, String> keyToId) { }
        Map<String, String> owner = new HashMap<>();
        Map<File, ReportItfContext> reportContexts = new LinkedHashMap<>();
        List<MpcItfCatalog.FindingQuery> queries = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        var settings = workspace.settings();
        for (WorkspaceSession session : sessions) {
            if (session.duplicateOf() != null) continue;
            Selection selection = select(session, report);
            if (selection.isEmpty()) continue;
            FitsFileInformation[] sessionFiles = frames(session.prepared());
            PlateSolutionCorrection correction = PlateSolutionCorrection.load(session.prepared());
            var headerResolved = WcsSolutionResolver.resolveUncorrected(null, sessionFiles);
            if (headerResolved == null) continue;
            var header = headerResolved.getTransformer();
            var solution = KnownObjectIdentification.sessionSolution(header, correction, sessionFiles);
            for (File folder : selection.reports()) {
                NightLinks.Night night = NightLinks.open(folder, settings.latitude, settings.longitude, settings.altitude);
                Map<String, ReportedObjects.ReportedObject> byId = new HashMap<>();
                for (var o : night.report().objects()) byId.put(o.id(), o);
                IdentificationChecks.CheckInputs inputs = IdentificationChecks.CheckInputs.forItf(
                        night.report(), header, correction, sessionFiles);
                for (var q : MpcItfCatalog.queries(night.report(), solution)) {
                    var o = byId.get(q.id());
                    if (o != null && !selection.includes(folder, o)) continue;
                    String key = session.name() + "/" + folder.getName() + "#" + q.id();
                    owner.put(key, q.id());
                    reportContexts.computeIfAbsent(folder, f -> new ReportItfContext(f, inputs, new LinkedHashMap<>()))
                            .keyToId().put(key, q.id());
                    queries.add(new MpcItfCatalog.FindingQuery(key, q.epochMillis(), q.raDegrees(), q.decDegrees(),
                            q.raRateArcsecPerHour(), q.decRateArcsecPerHour()));
                }
            }
        }
        log.println("Scanning the ITF for " + queries.size() + " objects...");
        var search = MpcItfCatalog.search(itfArchive, queries, MpcItfCatalog.DEFAULT_NEARBY_DAYS, lines -> { });
        for (ReportItfContext ctx : reportContexts.values()) {
            Map<String, MpcItfCatalog.FindingMatches> perReport = new LinkedHashMap<>();
            for (var entry : ctx.keyToId().entrySet()) {
                var fm = search.byFinding().get(entry.getKey());
                String id = entry.getValue();
                perReport.put(id, fm == null
                        ? new MpcItfCatalog.FindingMatches(id, List.of(), List.of())
                        : new MpcItfCatalog.FindingMatches(id, fm.sameNight(), fm.nearbyNights()));
            }
            var reportSearch = new MpcItfCatalog.SearchResult(search.snapshotTime(), search.linesScanned(),
                    search.candidateTracklets(), perReport);
            IdentificationChecks.recordItf(ctx.folder(), "itf", ctx.keyToId().values(), List.of(),
                    ctx.inputs(), reportSearch, MpcItfCatalog.DEFAULT_NEARBY_DAYS);
        }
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
