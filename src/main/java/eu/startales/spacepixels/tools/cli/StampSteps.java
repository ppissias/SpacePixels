package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.Cutouts;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.AdesValidation;
import eu.startales.spacepixels.mpc.AstrometricReduction;
import eu.startales.spacepixels.mpc.GaiaMagnitudes;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueClient;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.LinkedExport;
import eu.startales.spacepixels.mpc.MagnitudeColours;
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
                List<Map<String, Object>> subStacksLeftOut, Map<MpcObservation, List<MpcObservation>> measuredWith) { }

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
            Map<Long, String> weak = SavedMeasurements.weakSubStacks(subStacks);
            if (!weak.isEmpty()) {
                var kept = new ArrayList<MpcObservation>();
                for (MpcObservation observation : chosen) {
                    String why = weak.get(observation.midpointMillis());
                    if (why == null) {
                        kept.add(observation);
                        continue;
                    }
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("key", key);
                    m.put("time", java.time.Instant.ofEpochMilli(observation.midpointMillis()).toString());
                    Double snr = subStacks.stream().filter(sub -> sub != null && sub.observation != null
                            && sub.observation.midpointMillis == observation.midpointMillis()).map(sub -> sub.snr).findFirst().orElse(null);
                    if (snr != null) m.put("snr", WorkspaceSession.round(snr));
                    m.put("reason", why);
                    subStacksLeftOut.add(m);
                    notes.add(key + ": the sub-stack at " + m.get("time") + " is left out: " + why
                            + ". The MPC asks not to report marginal detections.");
                }
                chosen = kept;
                if (chosen.isEmpty()) {
                    problems.add(key + ": none of the sub-stacks chosen for the file is clear, so it has no position to report. Leave this night out.");
                }
            }
            List<MpcObservation> reportable = observations.stream().filter(x -> !weak.containsKey(x.midpointMillis())).toList();
            for (MpcObservation x : observations) measuredWith.put(x, reportable);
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
        for (int i = 0; i < nights.size(); i++) {
            var night = nights.get(i);
            List<LinkedExport.Night> scope = oneObject ? nights : List.of(night);
            boolean named = scope.stream().anyMatch(n -> ReportedObjects.KNOWN.equals(n.object().status()))
                    || LinkedExport.designation(night, scope.stream().filter(n -> n != night).toList()) != null;
            if (!named) problems.addAll(IdentificationChecks.problems(night.night().report().folder(), keys.get(i), night.object().id()));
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
                why = visit.exportBlock(eligibleClearPerVisit.getOrDefault(key, 0));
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
            sessionOf.put(observation, p.session);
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
        return new Part(tracklets, sessionOf, objects, notes, problems, leftOut, !places.isEmpty(), subStacksLeftOut, measuredWith);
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

    /** A session's inputs for the magnitudes, or why it has none. */
    private record MagnitudeSession(GaiaMagnitudes.Session session, GaiaMagnitudes.DeeperStars deeper, String problem) {
        /** The filter of the session's frames (the FITS FILTER card's first word), or null when they do not say. */
        String filter() {
            return session == null ? null : StampSteps.filter(session.files());
        }
    }

    /** The filter of a session's frames, as its first frame's header gives it ({@link NightFacts#filter}), or null. */
    static String filter(FitsFileInformation[] files) {
        return files == null || files.length == 0 || files[0] == null ? null : NightFacts.filter(files[0].getFitsHeader());
    }

    /**
     * Measures the Gaia G magnitude of every observation of the tracklets on its session's frames, per object and
     * session, and lists for each what was measured (in {@code measured}). The measurement takes in all the reportable
     * positions of the object on that night ({@code measuredWith}; an observation without an entry stands for itself):
     * the motion, the comparison stars and the median of the frames around the path all come from them, so a magnitude
     * does not change when another position of the night is left out of the file. An object whose colour no asteroid
     * has ({@link MagnitudeColours.Colour#notAnAsteroids()}) keeps none of its magnitudes: it is listed in
     * {@code leftOut} with the reason.
     */
    static Map<MpcObservation, AdesPsv.Photometry> magnitudes(Workspace workspace, List<AdesPsv.Tracklet> tracklets,
                                                              Map<MpcObservation, String> sessionOf,
                                                              Map<MpcObservation, List<MpcObservation>> measuredWith,
                                                              List<Map<String, Object>> measured, List<Map<String, Object>> leftOut,
                                                              PrintStream log) {
        Map<MpcObservation, AdesPsv.Photometry> photometry = new HashMap<>();
        Map<String, MagnitudeSession> sessions = new HashMap<>();
        for (AdesPsv.Tracklet t : tracklets) {
            List<MagnitudeColours.Measured> objectMagnitudes = new ArrayList<>();
            List<Map<String, Object>> objectEntries = new ArrayList<>();
            Map<String, List<MpcObservation>> bySession = new LinkedHashMap<>();
            for (MpcObservation o : t.observations()) {
                String session = sessionOf.get(o);
                if (session != null) bySession.computeIfAbsent(session, k -> new ArrayList<>()).add(o);
            }
            String name = t.permID() != null && !t.permID().isBlank() ? t.permID().trim()
                    : t.provID() != null && !t.provID().isBlank() ? t.provID().trim() : t.trkSub();
            for (var entry : bySession.entrySet()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("object", name);
                m.put("session", entry.getKey());
                m.put("observations", entry.getValue().size());
                MagnitudeSession inputs = sessions.computeIfAbsent(entry.getKey(), k -> magnitudeSession(workspace, k));
                if (inputs.problem() != null) {
                    m.put("measured", 0);
                    m.put("notes", List.of(inputs.problem()));
                    measured.add(m);
                    continue;
                }
                log.println(name + ": magnitudes on " + entry.getKey());
                try {
                    List<MpcObservation> exported = entry.getValue();
                    List<MpcObservation> night = measuredTogether(exported, measuredWith);
                    GaiaMagnitudes.Result result = GaiaMagnitudes.measure(inputs.session(), night, inputs.deeper(), () -> false);
                    List<Double> values = new ArrayList<>();
                    List<String> times = new ArrayList<>();
                    for (MpcObservation o : exported) {
                        GaiaMagnitudes.Magnitude g = result.magnitudes().get(o);
                        if (g == null) continue;
                        photometry.put(o, new AdesPsv.Photometry(g.mag(), g.rms(), GaiaMagnitudes.BAND, AstrometricReduction.GAIA_DR3));
                        objectMagnitudes.add(new MagnitudeColours.Measured(o.midpointMillis(), inputs.filter(), g.mag(), g.rms()));
                        values.add(Math.round(g.mag() * 100) / 100.0);
                        times.add(java.time.Instant.ofEpochMilli(o.midpointMillis()).toString());
                    }
                    m.put("measured", values.size());
                    m.put("measuredWith", night.size());
                    m.put("comparisonStars", result.comparisonStars());
                    if (Double.isFinite(result.colourTerm())) m.put("colourTerm", Math.round(result.colourTerm() * 1000) / 1000.0);
                    m.put("g", values);
                    m.put("times", times);
                    if (inputs.filter() != null) m.put("filter", inputs.filter());
                    if (!result.notes().isEmpty()) m.put("notes", result.notes());
                } catch (Exception failure) {
                    m.put("measured", 0);
                    m.put("notes", List.of("The magnitudes could not be measured: " + failure.getMessage()));
                }
                measured.add(m);
                objectEntries.add(m);
            }
            for (MagnitudeColours.Colour colour : MagnitudeColours.of(objectMagnitudes)) {
                String why = colour.notAnAsteroids();
                if (why == null) continue;
                for (MpcObservation o : t.observations()) photometry.remove(o);
                for (Map<String, Object> m : objectEntries) m.put("leftOut", true);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("object", name);
                out.put("colour", colour.text());
                out.put("reason", why);
                leftOut.add(out);
                break;
            }
        }
        return photometry;
    }

    /**
     * The positions measured together with {@code exported} (one object's observations on one session) for the
     * magnitudes: all the reportable positions of that night given for any of them in {@code measuredWith}, with
     * {@code exported} itself, each once, in time order.
     */
    static List<MpcObservation> measuredTogether(List<MpcObservation> exported, Map<MpcObservation, List<MpcObservation>> measuredWith) {
        var all = new java.util.LinkedHashSet<MpcObservation>();
        for (MpcObservation o : exported) all.addAll(measuredWith.getOrDefault(o, List.of(o)));
        all.addAll(exported);
        List<MpcObservation> night = new ArrayList<>(all);
        night.sort(java.util.Comparator.comparingLong(MpcObservation::midpointMillis));
        return night;
    }

    /** The frames, plate solution and Gaia stars of a session for the magnitudes, or why it has none. */
    private static MagnitudeSession magnitudeSession(Workspace workspace, String name) {
        try {
            File folder = workspace.sessions(List.of(name)).getFirst().prepared();
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(folder, null)) { files = importer.readHeaders(); }
            var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
            PlateSolutionCorrection correction = PlateSolutionCorrection.load(folder);
            var reduction = AstrometricReduction.create(resolved == null ? null : resolved.getTransformer(), correction, files);
            if (reduction.reduction() == null) return new MagnitudeSession(null, null, reduction.problem());
            SkyCatalogue catalogue = SkyCatalogueStore.load(folder);
            if (catalogue == null) return new MagnitudeSession(null, null, "The session has no saved Gaia catalogue.");
            if (!reduction.reduction().isMpcAdesAccepted()) {
                return new MagnitudeSession(null, null, "Magnitudes are calibrated on Gaia DR3 only.");
            }
            FitsFileInformation middle = files[files.length / 2];
            var wcs = correction.apply(resolved.getTransformer(), middle.getFileName(), middle.getSizeWidth(), middle.getSizeHeight());
            var session = new GaiaMagnitudes.Session(files, wcs, PhotometryStars.candidates(catalogue), catalogue.gaiaEpochMillis(),
                    GaiaMagnitudes.fromFiles(files), Double.NaN);
            GaiaMagnitudes.DeeperStars deeper = null;
            if (catalogue.field != null && catalogue.field.widthDeg * catalogue.field.heightDeg <= DEEPER_FIELD_SQUARE_DEGREES) {
                List<SkyCatalogue.Star> fetched = new ArrayList<>();
                boolean[] tried = {false};
                deeper = () -> {
                    if (!tried[0]) {
                        tried[0] = true;
                        try {
                            fetched.addAll(new SkyCatalogueClient(workspace.config()).fetchStars(catalogue.field, DEEPER_STARS, catalogue.gaiaRelease()));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new java.io.IOException("interrupted", interrupted);
                        }
                    }
                    return fetched;
                };
            }
            return new MagnitudeSession(session, deeper, null);
        } catch (Exception failure) {
            return new MagnitudeSession(null, null, "The session's frames could not be read: " + failure.getMessage());
        }
    }

    /** Gaia depth fetched for comparison stars when the saved catalogue has too few usable ones, as the window does. */
    static final double DEEPER_STARS = 20.0;
    /** Largest field, in square degrees, for that fetch. */
    static final double DEEPER_FIELD_SQUARE_DEGREES = 1.0;

    /** The workspace's MPC context file ({@link MpcContextFile}), or null when it has none. */
    static MpcContextFile contextFile(Workspace workspace) {
        try {
            return MpcContextFile.read(workspace.root());
        } catch (java.io.IOException bad) {
            throw new CliException(CliException.INVALID_INPUT, bad.getMessage());
        }
    }
}
