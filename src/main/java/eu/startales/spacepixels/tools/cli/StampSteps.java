package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.Cutouts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.mpc.AdesValidation;
import eu.startales.spacepixels.mpc.AstrometricReduction;
import eu.startales.spacepixels.mpc.EvidenceAssembly;
import eu.startales.spacepixels.mpc.GaiaMagnitudes;
import eu.startales.spacepixels.mpc.ExportMagnitudes;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.ItfPlaceCheck;
import eu.startales.spacepixels.mpc.LinkedExport;
import eu.startales.spacepixels.mpc.MpcContextFile;
import eu.startales.spacepixels.mpc.MpcExport;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.MpcRecords;
import eu.startales.spacepixels.mpc.MpcTestSubmission;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.mpc.SavedMeasurements;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code stamps} and {@code export} commands: pictures of chosen objects, and their observations as an MPC ADES
 * file.
 */
final class StampSteps {
    /** Stateless. */
    private StampSteps() { }

    /**
     * Writes one PNG per object into the prepared session's {@code stamps} folder: cut-outs of {@code size} pixels from
     * the first, middle and last frames of its path, and the mean of all its frames shifted along the path (which
     * shows a faint mover). Each tile has the fixed stretch of {@link Cutouts} (2σ below to 8σ above its median, the
     * frames' first row at the bottom, as FITS stores it; the sky's orientation is the frames').
     */
    static Map<String, Object> stamps(WorkspaceSession session, String report, Set<String> ids, int size, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        if (ids.isEmpty()) return SessionSteps.fail(entry, CliException.INVALID_INPUT, "Name the objects with --ids.");
        try {
            ObjectSteps.Selection selection = ObjectSteps.select(session, report);
            if (selection.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readHeaders(); }
            List<Map<String, Object>> written = new ArrayList<>();
            File folder = new File(session.prepared(), "stamps");
            for (File r : selection.reports()) {
                ReportedObjects.Report rep = ReportedObjects.load(r);
                for (ReportedObjects.ReportedObject o : rep.objects()) {
                    if (!ids.contains(o.id()) || o.positions().isEmpty() || !selection.includes(r, o)) continue;
                    log.println(session.name() + ": picture of " + o.id());
                    BufferedImage image = picture(o, files, size);
                    Files.createDirectories(folder.toPath());
                    File png = new File(folder, r.getName() + "_" + o.id() + ".png");
                    ImageIO.write(image, "png", png);
                    written.add(Map.of("report", r.getName(), "id", o.id(), "file", png.getPath()));
                }
            }
            entry.put("status", "written");
            entry.put("pictures", written);
            return entry;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Pictures failed: " + failure.getMessage());
        }
    }

    private static BufferedImage picture(ReportedObjects.ReportedObject o, FitsFileInformation[] files, int size) throws Exception {
        List<ReportedObjects.Position> path = o.positions();
        List<File> frames = new ArrayList<>();
        List<int[]> centres = new ArrayList<>();
        for (ReportedObjects.Position p : path) {
            frames.add(new File(files[p.frameNumber() - 1].getFilePath()));
            centres.add(new int[]{(int) Math.round(p.x()), (int) Math.round(p.y())});
        }
        float[][][] tiles = new float[4][][];
        int[] picks = {0, path.size() / 2, path.size() - 1};
        for (int t = 0; t < 3; t++) tiles[t] = Cutouts.cut(frames.get(picks[t]), centres.get(picks[t])[0], centres.get(picks[t])[1], size);
        tiles[3] = Cutouts.stack(frames, centres, size);
        BufferedImage image = new BufferedImage(4 * size + 3 * 4, size, BufferedImage.TYPE_BYTE_GRAY);
        for (int t = 0; t < 4; t++) Cutouts.draw(image, tiles[t], t * (size + 4));
        return image;
    }

    /**
     * Writes the named objects' observations as an MPC ADES PSV file: tracks' measured positions, faint movers'
     * sub-stacks (measured now when the window has not), the observations ticked in the window, else its spread
     * selection, unless every observation is asked for. With {@code oneObject} the keys are the nights of one object,
     * which go into the file by the window's rule ({@link LinkedExport}); else each key is an object of its own. A
     * linked object's places ({@code places}, from its object file; the keys are then its nights) go in with it only
     * when they pass the same recovery export rules as {@link RecoveryReport.Info#exportBlock()}: measured centroids of
     * signal-to-noise {@value RecoveryReport#EXPORT_SNR} or more, at least {@value RecoveryReport#EXPORT_SUB_STACKS}
     * clear sub-stacks from a confirmed recovery visit, observed from the same site, and a completed known-object check
     * with no agreeing unrelated known object; the others are listed as left out. A faint mover's sub-stack that is not
     * clear ({@link SavedMeasurements.SavedSubStack#weakness}: signal-to-noise below
     * {@value io.github.ppissias.jtransient.core.SubStackAstrometry#CLEAR_SNR}, a marginal detection the MPC asks not to
     * report) never goes in, even with {@code allObservations}; it is listed under {@code subStacksLeftOut}. What
     * the user recorded about the MPC beside each report names or leaves out nights as in the window. The submission
     * details come from the SpacePixels settings and the workspace's site; the checker's problems are listed, and the
     * file is written as it is.
     */
    static Map<String, Object> export(Workspace workspace, List<String> keys, File out, boolean allObservations, boolean oneObject,
                                      List<LinkedObjects.Place> places, PrintStream log) throws Exception {
        return export(workspace, keys, out, allObservations, oneObject, places, List.of(), log);
    }

    /** As {@link #export(Workspace, List, File, boolean, boolean, List, PrintStream)}, checking visit-level recovery evidence. */
    static Map<String, Object> export(Workspace workspace, List<String> keys, File out, boolean allObservations, boolean oneObject,
                                      List<LinkedObjects.Place> places, List<LinkedObjects.Visit> visits, PrintStream log) throws Exception {
        return write(workspace, List.of(part(workspace, keys, allObservations, oneObject, places, visits, log)), out);
    }

    /**
     * One part of an export (the nights of one object, or objects named by key), before the file is written: its
     * tracklets, the session of each of their observations (for the observers by session), the objects as the result
     * lists them, its notes and problems, the places left out with their reasons ({@code withPlaces}: the part had
     * places to choose from), the faint movers' sub-stacks left out as not clear ({@code subStacksLeftOut}: key,
     * time, signal-to-noise and reason), and for each observation every reportable position of its object on its
     * night ({@code measuredWith}), on which the magnitudes are measured, so that a magnitude does not depend on which
     * of them go into the file.
     */
    record Part(List<AdesPsv.Tracklet> tracklets, Map<MpcObservation, String> sessionOf, List<Map<String, Object>> objects,
                List<String> notes, List<String> problems, List<Map<String, Object>> leftOut, boolean withPlaces,
                List<Map<String, Object>> subStacksLeftOut, Map<MpcObservation, List<MpcObservation>> measuredWith,
                Map<MpcObservation, EvidenceAssembly.ObservationSource> sources) { }

    /** Works out one part of an export, as {@link #export(Workspace, List, File, boolean, boolean, List, List, PrintStream)} writes it. */
    static Part part(Workspace workspace, List<String> keys, boolean allObservations, boolean oneObject,
                     List<LinkedObjects.Place> places, List<LinkedObjects.Visit> visits, PrintStream log) throws Exception {
        if (keys.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "Name the objects as session/report#id.");
        if (keys.stream().distinct().count() < keys.size()) throw new CliException(CliException.INVALID_INPUT, "An object is named twice.");
        var s = workspace.settings();
        List<LinkedExport.Night> nights = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        // The session of each observation, for the workspace's observers by session (mpc_context.json).
        Map<MpcObservation, String> sessionOf = new HashMap<>();
        List<Map<String, Object>> subStacksLeftOut = new ArrayList<>();
        Map<MpcObservation, List<MpcObservation>> measuredWith = new HashMap<>();
        Map<MpcObservation, EvidenceAssembly.ObservationSource> sources = new HashMap<>();
        for (String key : keys) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            if (slash < 0 || hash < slash) throw new CliException(CliException.INVALID_INPUT, "Not an object key (session/report#id): " + key);
            WorkspaceSession session = workspace.sessions(List.of(key.substring(0, slash))).getFirst();
            File folder = new File(session.prepared(), key.substring(slash + 1, hash));
            NightLinks.Night night = NightLinks.open(folder, s.latitude, s.longitude, s.altitude);
            ReportedObjects.ReportedObject o = night.object(key.substring(hash + 1));
            if (o == null) throw new CliException(CliException.INVALID_INPUT, "No object " + key + ".");
            List<MpcObservation> observations = night.observations(o);
            SavedMeasurements.Entry saved = night.savedMeasurements() == null ? null : night.savedMeasurements().get(o.id());
            List<SavedMeasurements.SavedSubStack> subStacks = o.measured() || saved == null || saved.subStacks == null
                    ? List.of() : saved.subStacks;
            if (observations.isEmpty() && o.faintMover() && night.reduction().reduction() != null) {
                FitsFileInformation[] files;
                try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readHeaders(); }
                log.println(key + ": measuring in sub-stacks");
                var red = night.reduction().reduction();
                var measured = FaintMoverSubStacks.measure(night.report(), o, files, red, () -> false);
                observations = measured == null ? List.of() : measured.observations();
                if (measured != null) subStacks = SavedMeasurements.pairSubStacks(measured.measurements(), observations);
                if (measured != null) SavedMeasurements.saveSubStacks(folder, o.id(), measured.measurements(), observations,
                        red.release().code(), red.fittedAtUtc());
            }
            if (observations.isEmpty()) throw new CliException(CliException.NEEDS_OPTION, key + " has no observations to export.");
            if (night.lacksMeasurements(o)) {
                problems.add(key + ": its report has no detection sizes and signal-to-noise, so the uncertainties would count only "
                        + "the plate error. Detect again to export.");
            }
            List<MpcObservation> chosen = allObservations ? observations
                    : SavedMeasurements.selectedOrDefault(observations, night.savedMeasurements().get(o.id()));
            // A sub-stack that is not clear is a marginal detection, or none: it stays out, ticked or not.
            LinkedExport.Clear clear = LinkedExport.clearOnly(chosen, subStacks);
            for (LinkedExport.WeakSubStack weak : clear.leftOut()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("key", key);
                m.put("time", java.time.Instant.ofEpochMilli(weak.midpointMillis()).toString());
                if (weak.snr() != null) m.put("snr", WorkspaceSession.round(weak.snr()));
                m.put("reason", weak.reason());
                subStacksLeftOut.add(m);
                notes.add(LinkedExport.leftOutNote(key, weak));
            }
            if (clear.anyWeak()) {
                chosen = clear.kept();
                if (chosen.isEmpty()) problems.add(LinkedExport.noneClearProblem(key));
            }
            List<MpcObservation> reportable = LinkedExport.reportable(observations, subStacks);
            for (MpcObservation x : observations) measuredWith.put(x, reportable);
            sources.putAll(EvidenceAssembly.sourcesForReport(o, observations, subStacks));
            nights.add(new LinkedExport.Night(night, o, observations, chosen, MpcRecords.load(folder).get(o.id())));
            for (MpcObservation observation : observations) sessionOf.put(observation, key.substring(0, slash));
            for (MpcObservation observation : chosen) sessionOf.put(observation, key.substring(0, slash));
            int linked = NightLinks.linked(folder, o.id()).nights().size();
            if (!oneObject && linked > 0) {
                notes.add(key + " is linked to " + linked + (linked == 1 ? " other night" : " other nights")
                        + " in the Asteroids & Comets window; name all its nights with --one-object to send them together.");
            }
        }
        // An object going to the MPC as a new one should have been checked against the known objects and the ITF.
        Map<File, IdentificationChecks.Checks> checksRead = new HashMap<>();
        for (int i = 0; i < nights.size(); i++) {
            var night = nights.get(i);
            List<LinkedExport.Night> others = oneObject ? nights.stream().filter(n -> n != night).toList() : List.of();
            if (LinkedExport.goesAsNew(night, others)) problems.addAll(LinkedExport.checkWarnings(keys.get(i), night, checksRead));
        }
        Map<String, LinkedObjects.Visit> visitByKey = new LinkedHashMap<>();
        Map<String, LinkedObjects.Visit> visitBySession = new LinkedHashMap<>();
        if (visits != null) {
            for (LinkedObjects.Visit v : visits) {
                if (v == null) continue;
                visitByKey.put(v.key(), v);
                if (v.session != null) visitBySession.putIfAbsent(v.session, v);
            }
        }
        Map<String, Integer> eligibleClearPerVisit = new LinkedHashMap<>();
        for (LinkedObjects.Place p : places) {
            if (p.centroid && p.snr != null && p.snr >= RecoveryReport.EXPORT_SNR
                    && NightLinks.sameSite(nights.getFirst().night().site(), p.site())) {
                eligibleClearPerVisit.merge(LinkedObjects.visitKey(p.session, p.from), 1, Integer::sum);
            }
        }
        Map<LinkedObjects.Place, Integer> eligibleClearPerNight = sameNightClearCounts(
                places, visitByKey, visitBySession, nights.getFirst().night().site());
        List<MpcObservation> extra = new ArrayList<>();
        List<Map<String, Object>> leftOut = new ArrayList<>();
        // Why each place stays out of the file (null: it goes in), by the export rules.
        Map<LinkedObjects.Place, String> reasons = new LinkedHashMap<>();
        for (LinkedObjects.Place p : places) {
            String key = LinkedObjects.visitKey(p.session, p.from);
            LinkedObjects.Visit visit = visitByKey.get(key);
            if (visit == null && p.from == null && p.session != null) visit = visitBySession.get(p.session);
            String why;
            if (!p.centroid) {
                why = "not a measured centroid";
            } else if (p.snr == null || p.snr < RecoveryReport.EXPORT_SNR) {
                why = String.format(java.util.Locale.ROOT, "signal-to-noise %.1f, below %.0f", p.snr == null ? 0 : p.snr, RecoveryReport.EXPORT_SNR);
            } else if (!NightLinks.sameSite(nights.getFirst().night().site(), p.site())) {
                why = "observed from another site";
            } else if (visit == null) {
                why = "no recorded recovery evidence (re-import from the board and run 'identify --object' before exporting)";
            } else {
                why = visit.exportBlock(eligibleClearPerVisit.getOrDefault(key, 0),
                        eligibleClearPerNight.getOrDefault(p, 0));
            }
            reasons.put(p, why);
        }
        // The magnitudes of a session's places are measured on all its clear centroids, whichever of them go in.
        Map<String, List<MpcObservation>> clearPlaces = new LinkedHashMap<>();
        for (LinkedObjects.Place p : places) {
            if (p.centroid && p.snr != null && p.snr >= RecoveryReport.EXPORT_SNR && p.session != null) {
                clearPlaces.computeIfAbsent(p.session, k -> new ArrayList<>()).add(p.observation());
            }
        }
        for (var group : clearPlaces.values()) for (MpcObservation x : group) measuredWith.put(x, group);
        // A stack covers frames of its night: where two or more single frames of that visit go in, it would repeat
        // them, so it stays out. Single frames are taken first, and no two positions of one time go in.
        Map<String, Integer> singles = new HashMap<>();
        reasons.forEach((p, why) -> {
            if (why == null && !p.stack) singles.merge(LinkedObjects.visitKey(p.session, p.from), 1, Integer::sum);
        });
        var times = new HashSet<Long>();
        for (var night : nights) for (MpcObservation o : night.chosen()) times.add(o.midpointMillis() / 1000);
        var ordered = new ArrayList<>(places);
        ordered.sort(java.util.Comparator.comparing((LinkedObjects.Place p) -> p.stack));
        // The visits whose places go in, for the warning when one was not checked against the ITF.
        var visitsIn = new java.util.LinkedHashSet<LinkedObjects.Visit>();
        for (LinkedObjects.Place p : ordered) {
            String why = reasons.get(p);
            MpcObservation observation = why == null ? p.observation() : null;
            if (why == null && p.stack && singles.getOrDefault(LinkedObjects.visitKey(p.session, p.from), 0) >= 2) {
                why = "a stack of frames whose own positions go in";
            } else if (why == null && !times.add(observation.midpointMillis() / 1000)) {
                why = "another position of the same time goes in";
            }
            if (why != null) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("session", p.session);
                m.put("time", p.time);
                if (p.stack) m.put("stack", true);
                m.put("reason", why);
                leftOut.add(m);
                continue;
            }
            extra.add(observation);
            LinkedObjects.Visit visit = visitByKey.get(LinkedObjects.visitKey(p.session, p.from));
            visitsIn.add(visit == null ? visitBySession.get(p.session) : visit);
            sessionOf.put(observation, p.session);
            sources.put(observation, new EvidenceAssembly.ObservationSource(p.snr, p.stack ? null : 1, List.of()));
        }
        if (LinkedExport.goesAsNew(nights.getFirst(), nights.subList(1, nights.size()))) {
            for (LinkedObjects.Visit v : visitsIn) {
                String warning = ItfPlaceCheck.exportWarning(v.session, v.itf);
                if (warning != null) problems.add(warning);
            }
        }
        List<LinkedExport.Tracklet> exported = new ArrayList<>();
        if (oneObject) {
            exported.addAll(LinkedExport.object(keys, nights, extra));
        } else {
            for (int i = 0; i < keys.size(); i++) {
                exported.add(LinkedExport.tracklet(keys.get(i), nights.get(i), nights.get(i).chosen(), List.of(), false));
            }
        }
        List<AdesPsv.Tracklet> tracklets = new ArrayList<>();
        List<Map<String, Object>> objects = new ArrayList<>();
        for (var t : exported) {
            notes.addAll(t.notes());
            problems.addAll(t.problems());
            if (t.tracklet() == null) continue;
            tracklets.add(t.tracklet());
            List<String> in = new ArrayList<>();
            for (int i = 0; i < keys.size(); i++) {
                if (nights.get(i).chosen().stream().anyMatch(t.tracklet().observations()::contains)) in.add(keys.get(i));
            }
            long placed = t.tracklet().observations().stream().filter(extra::contains).count();
            String label = in.isEmpty() ? keys.getFirst() : in.getFirst();
            Map<String, Object> object = new LinkedHashMap<>();
            object.put("key", label);
            if (in.size() > 1) object.put("keys", in);
            object.put("observations", t.tracklet().observations().size());
            if (placed > 0) object.put("places", placed);
            object.put("named", MpcExport.describe(t.tracklet(), label.substring(label.indexOf('#') + 1)));
            objects.add(object);
        }
        var nonDr3Cats = new java.util.LinkedHashSet<String>();
        for (AdesPsv.Tracklet t : tracklets) {
            for (MpcObservation o : t.observations()) {
                String cat = o.astCat() == null ? "" : o.astCat().trim();
                if (!eu.startales.spacepixels.mpc.AstrometricReduction.GAIA_DR3.equals(cat)) {
                    nonDr3Cats.add(cat.isEmpty() ? "unknown catalogue" : cat);
                }
            }
        }
        if (!nonDr3Cats.isEmpty()) {
            throw new CliException(CliException.NEEDS_OPTION,
                    "MPC ADES export requires observations reduced against Gaia DR3 ("
                            + eu.startales.spacepixels.mpc.AstrometricReduction.GAIA_DR3
                            + "), not " + String.join(", ", nonDr3Cats)
                            + ", until the MPC defines an accepted DR4 astCat code. Run 'solve --gaia dr3' on the "
                            + "session to refit its plate correction before exporting for the MPC.");
        }
        return new Part(tracklets, sessionOf, objects, notes, problems, leftOut, !places.isEmpty(), subStacksLeftOut, measuredWith, sources);
    }

    /**
     * Counts distinct-time clear centroids per observing night (within {@link eu.startales.spacepixels.mpc.EvidencePack#NIGHT_GAP_MILLIS})
     * across confirmed, known-object-checked visits from the same observing site, so split-filter same-night archival
     * visits (for example a single g frame and a single r frame minutes apart) can together meet the two-position rule.
     */
    static Map<LinkedObjects.Place, Integer> sameNightClearCounts(
            List<LinkedObjects.Place> places, Map<String, LinkedObjects.Visit> visitByKey,
            Map<String, LinkedObjects.Visit> visitBySession, eu.startales.spacepixels.fits.ObservingSite referenceSite) {
        List<LinkedObjects.Place> eligible = new ArrayList<>();
        for (LinkedObjects.Place p : places) {
            if (!p.centroid || p.snr == null || p.snr < RecoveryReport.EXPORT_SNR) continue;
            if (!NightLinks.sameSite(referenceSite, p.site())) continue;
            String key = LinkedObjects.visitKey(p.session, p.from);
            LinkedObjects.Visit visit = visitByKey.get(key);
            if (visit == null && p.from == null && p.session != null) visit = visitBySession.get(p.session);
            if (visit == null || !visit.confirmedAndClean() || visit.clearSubStacks < 1) continue;
            eligible.add(p);
        }
        eligible.sort(java.util.Comparator.comparingLong(p -> p.observation().midpointMillis()));
        Map<LinkedObjects.Place, Integer> counts = new java.util.IdentityHashMap<>();
        int start = 0;
        while (start < eligible.size()) {
            int end = start + 1;
            long prev = eligible.get(start).observation().midpointMillis();
            while (end < eligible.size()) {
                long t = eligible.get(end).observation().midpointMillis();
                if (t - prev > eu.startales.spacepixels.mpc.EvidencePack.NIGHT_GAP_MILLIS) break;
                prev = t;
                end++;
            }
            Set<Long> distinctSeconds = new HashSet<>();
            for (int i = start; i < end; i++) distinctSeconds.add(eligible.get(i).observation().midpointMillis() / 1000);
            int n = distinctSeconds.size();
            for (int i = start; i < end; i++) counts.put(eligible.get(i), n);
            start = end;
        }
        return counts;
    }

    /**
     * Checks an ADES PSV file against the ADES submission schema (fetched once from the IAU's ADES repository into the
     * user's home folder, as the window does): {@code valid} and the schema's {@code problems}.
     */
    static Map<String, Object> checkSchema(String psv) throws Exception {
        var folder = AdesValidation.schemaFolder(java.nio.file.Path.of(System.getProperty("user.home")));
        List<String> problems = AdesValidation.validate(psv, folder);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("valid", problems.isEmpty());
        m.put("problems", problems);
        return m;
    }

    /**
     * Sends an ADES PSV file to the MPC's test service ({@link MpcTestSubmission#TEST_URL}), which checks it as a real
     * submission would be checked and never processes it: the HTTP {@code status}, the {@code submissionId} the MPC
     * gives, and its {@code reply}. The e-mail address goes to the MPC with the test, as the window sends it.
     */
    static Map<String, Object> testWithMpc(String psv, String email) throws Exception {
        if (email == null || !email.contains("@")) throw new CliException(CliException.INVALID_INPUT, "--test-mpc needs an e-mail address.");
        MpcTestSubmission.Reply reply = MpcTestSubmission.send(psv, "SpacePixels test", email, null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", reply.status());
        if (reply.submissionId() != null) m.put("submissionId", reply.submissionId());
        m.put("reply", reply.text().strip());
        m.put("atUtc", java.time.Instant.now().toString());
        return m;
    }

    /**
     * Writes the parts of an export as one ADES file: their tracklets under the submission details of the SpacePixels
     * settings, or of the workspace's {@code mpc_context.json} (one block per set of observers), and lists what the
     * MPC's checks would object to (among them a tracklet ID given twice).
     */
    static Map<String, Object> write(Workspace workspace, List<Part> parts, File out) throws Exception {
        return write(workspace, parts, out, false, null);
    }

    static Map<String, Object> write(Workspace workspace, List<Part> parts, File out, boolean magnitudes, PrintStream log) throws Exception {
        return write(workspace, parts, out, magnitudes, log, new HashMap<>());
    }

    /**
     * As {@link #write(Workspace, List, File)}, with each observation's Gaia G magnitude measured on the frames it came
     * from when {@code magnitudes} is set ({@link GaiaMagnitudes}); what was measured is listed under {@code magnitudes},
     * and each observation's magnitude is put in {@code measuredOut}.
     */
    static Map<String, Object> write(Workspace workspace, List<Part> parts, File out, boolean magnitudes, PrintStream log,
                                     Map<MpcObservation, AdesPsv.Photometry> measuredOut) throws Exception {
        List<AdesPsv.Tracklet> tracklets = new ArrayList<>();
        Map<MpcObservation, String> sessionOf = new HashMap<>();
        Map<MpcObservation, List<MpcObservation>> measuredWith = new HashMap<>();
        List<Map<String, Object>> objects = new ArrayList<>(), leftOut = new ArrayList<>(), subStacksLeftOut = new ArrayList<>();
        List<String> notes = new ArrayList<>(), problems = new ArrayList<>();
        boolean withPlaces = false;
        for (Part part : parts) {
            tracklets.addAll(part.tracklets());
            sessionOf.putAll(part.sessionOf());
            objects.addAll(part.objects());
            notes.addAll(part.notes());
            problems.addAll(part.problems());
            leftOut.addAll(part.leftOut());
            subStacksLeftOut.addAll(part.subStacksLeftOut());
            measuredWith.putAll(part.measuredWith());
            withPlaces |= part.withPlaces();
        }
        AdesPsv.Context settings = MpcExport.context(workspace.config());
        MpcContextFile contextFile = contextFile(workspace);
        List<AdesPsv.Block> blocks = contextFile == null ? List.of(new AdesPsv.Block(settings, tracklets))
                : MpcContextFile.blocks(tracklets, o -> contextFile.context(settings, sessionOf.get(o)));
        var contextProblems = new LinkedHashSet<String>();
        for (AdesPsv.Block block : blocks) contextProblems.addAll(AdesPsv.contextProblems(block.context()));
        problems.addAll(contextProblems);
        problems.addAll(AdesPsv.trackletProblems(tracklets));
        List<Map<String, Object>> measured = new ArrayList<>(), magnitudesLeftOut = new ArrayList<>();
        Map<MpcObservation, AdesPsv.Photometry> photometry = magnitudes
                ? magnitudes(workspace, tracklets, sessionOf, measuredWith, measured, magnitudesLeftOut, log == null ? new PrintStream(java.io.OutputStream.nullOutputStream()) : log)
                : Map.of();
        Files.writeString(out.toPath(), AdesPsv.write(blocks, photometry), StandardCharsets.UTF_8);
        measuredOut.putAll(photometry);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("file", out.getPath());
        if (magnitudes) result.put("magnitudes", measured);
        if (!magnitudesLeftOut.isEmpty()) {
            result.put("magnitudesLeftOut", magnitudesLeftOut);
            for (var m : magnitudesLeftOut) notes.add(m.get("object") + ": its magnitudes are left out: " + m.get("reason") + ".");
        }
        result.put("objects", objects);
        if (contextFile != null) {
            List<Map<String, Object>> described = new ArrayList<>();
            for (AdesPsv.Block block : blocks) {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("observers", block.context().observers());
                b.put("observations", block.tracklets().stream().mapToInt(t -> t.observations().size()).sum());
                described.add(b);
            }
            result.put("blocks", described);
        }
        result.put("notes", notes);
        if (withPlaces) result.put("placesLeftOut", leftOut);
        if (!subStacksLeftOut.isEmpty()) result.put("subStacksLeftOut", subStacksLeftOut);
        result.put("problems", problems);
        return result;
    }

    /**
     * The magnitudes of the tracklets' observations ({@link ExportMagnitudes#measure}), from each session's prepared
     * frames in the workspace; {@code measured} and {@code leftOut} get what the measurement says.
     */
    static Map<MpcObservation, AdesPsv.Photometry> magnitudes(Workspace workspace, List<AdesPsv.Tracklet> tracklets,
                                                              Map<MpcObservation, String> sessionOf,
                                                              Map<MpcObservation, List<MpcObservation>> measuredWith,
                                                              List<Map<String, Object>> measured, List<Map<String, Object>> leftOut,
                                                              PrintStream log) {
        ExportMagnitudes.Result result = ExportMagnitudes.measure(tracklets, sessionOf, measuredWith, name -> {
            try {
                return ExportMagnitudes.frames(workspace.sessions(List.of(name)).getFirst().prepared(), workspace.config());
            } catch (Exception failure) {
                return ExportMagnitudes.Frames.none("The session's frames could not be read: " + failure.getMessage());
            }
        }, null, log, () -> false);
        measured.addAll(result.measured());
        leftOut.addAll(result.leftOut());
        return result.photometry();
    }

    /** The workspace's MPC context file ({@link MpcContextFile}), or null when it has none. */
    static MpcContextFile contextFile(Workspace workspace) {
        try {
            return MpcContextFile.read(workspace.root());
        } catch (java.io.IOException bad) {
            throw new CliException(CliException.INVALID_INPUT, bad.getMessage());
        }
    }
}
