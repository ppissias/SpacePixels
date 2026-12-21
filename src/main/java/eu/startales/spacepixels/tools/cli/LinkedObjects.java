package eu.startales.spacepixels.tools.cli;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.AstrometricReduction;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.ItfPlaceCheck;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NearbyKnown;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.util.SkyMath;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Linked objects kept in the workspace's {@value #FOLDER} folder, one file per object ({@code <name>.object.json}):
 * the detections that make it ({@code session/report#id} keys) and further measured places of it on nights where it
 * was not detected, from a board's path searches and from the places the user clicked in the Board window. Each place
 * is reduced like a detection (the session's plate solution and Gaia correction, the frame's mid-exposure, an
 * uncertainty from the star width and signal-to-noise), so {@code orbit}, {@code coverage}, {@code recover} and
 * {@code board} fit the object's orbit to the places as well as the detections, each weighted by its uncertainty.
 */
final class LinkedObjects {
    static final String FOLDER = "objects", SUFFIX = ".object.json";
    /** Where a place comes from: a board's path search or a search saved by recover, the user's click, or a measurement at a given sky position. */
    static final String RECOVERED = "recovered", CLICKED = "clicked", MEASURED = "measured";
    /** The provenance ({@code from}) of places saved by {@code recover --save} and by {@code object --measure}. */
    static final String RECOVER_FROM = "recover", MEASURE_FROM = "measure";
    /**
     * A search's place is a whole-pixel offset of the predicted path; when its centroid cannot be measured, the
     * offset's rounding (a uniform ±0.5 px, σ 0.29 px) is added to its uncertainty.
     */
    static final double WHOLE_PIXEL_SIGMA = Math.sqrt(1 / 12.0);
    /** A recovered night is measured in up to this many sub-stacks of consecutive frames along the path. */
    static final int SUB_STACKS = 3;
    /** {@link Visit#motionFrom} of a visit whose motion is the object's orbit's. */
    static final String ORBIT_MOTION = "orbit";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private LinkedObjects() { }

    /** A linked object's file. */
    static final class ObjectFile {
        int schemaVersion = 1;
        String name;
        /** The detections that make the object, as session/report#id. */
        List<String> detections = new ArrayList<>();
        /** Measured places on nights without a detection. */
        List<Place> places = new ArrayList<>();
        /** Session-level recovery evidence for board visits (verdict, clear sub-stacks, known-object check). */
        List<Visit> visits = new ArrayList<>();
        /** ADES files of the object sent to the MPC's test service ({@code export --test-mpc}), latest last. */
        List<MpcTest> mpcTests = new ArrayList<>();
    }

    /** One test submission: when, the HTTP status, and the submission ID the MPC gave (null when none). */
    static final class MpcTest {
        String atUtc;
        int status;
        String submissionId;
    }

    /** Records a test submission of the named objects' observations in their files. */
    static void recordMpcTest(Workspace workspace, List<String> names, String atUtc, int status, String submissionId) throws IOException {
        for (String name : names) {
            ObjectFile object = read(workspace, name);
            MpcTest test = new MpcTest();
            test.atUtc = atUtc;
            test.status = status;
            test.submissionId = submissionId;
            object.mpcTests.add(test);
            write(workspace, object);
        }
    }

    /**
     * Session-level recovery evidence for places imported from a board panel, carrying the same export-eligibility
     * state as a {@link RecoveryReport}: recovery verdict, clear sub-stack count, sky position and motion for the
     * 1′ known-object check and the Isolated Tracklet File check ({@code identify --object}), and what they found.
     */
    static final class Visit {
        String session;
        String source;
        String from;
        String verdict;
        int clearSubStacks;
        boolean knownObjectsChecked;
        String knownCheckedUtc;
        List<String> agreeingKnown = new ArrayList<>();
        List<String> itself = new ArrayList<>();
        List<String> knownProblems = new ArrayList<>();
        Long timeMillis;
        /** The place, and the motion there; no rates when it is not known. Files from before {@code motionFrom} hold 0. */
        Double raDegrees, decDegrees, raRateArcsecPerHour, decRateArcsecPerHour;
        /** {@value #ORBIT_MOTION} when the motion is the object's orbit's; null when measured on the visit's own places. */
        String motionFrom;
        /** The check against the MPC's Isolated Tracklet File; null when it was not made. */
        ItfPlaceCheck itf;
        Double latitudeDegrees, longitudeDegrees, altitudeMeters;
        String siteSource;

        /** Matching key linking a {@link Place} to its {@link Visit}. */
        String key() {
            return visitKey(session, from);
        }

        /** The saved observing site of this visit, or null when absent. */
        ObservingSite savedSite() {
            if (latitudeDegrees == null || longitudeDegrees == null
                    || !Double.isFinite(latitudeDegrees) || !Double.isFinite(longitudeDegrees)) return null;
            double alt = altitudeMeters != null && Double.isFinite(altitudeMeters) ? altitudeMeters : 0.0;
            return new ObservingSite(latitudeDegrees, longitudeDegrees, alt,
                    siteSource == null || siteSource.isBlank() ? "Board recovery" : siteSource);
        }

        /** Whether the visit has a motion: older files hold 0″/h for one that was not measured. */
        boolean hasMotion() {
            return raRateArcsecPerHour != null && decRateArcsecPerHour != null
                    && Double.isFinite(raRateArcsecPerHour) && Double.isFinite(decRateArcsecPerHour)
                    && (raRateArcsecPerHour != 0 || decRateArcsecPerHour != 0);
        }

        /** Forgets what the known-object and Isolated Tracklet File checks found, so that they are made again. */
        void forgetChecks() {
            knownObjectsChecked = false;
            knownCheckedUtc = null;
            agreeingKnown = new ArrayList<>();
            itself = new ArrayList<>();
            knownProblems = new ArrayList<>();
            itf = null;
        }

        /** The sky place and motion (NaN when not known) at mid-visit for {@link NearbyKnown}, or null when absent. */
        NearbyKnown.Place skyPlace() {
            if (raDegrees == null || decDegrees == null || timeMillis == null
                    || !Double.isFinite(raDegrees) || !Double.isFinite(decDegrees)) return null;
            boolean known = hasMotion();
            return new NearbyKnown.Place(raDegrees, decDegrees, known ? raRateArcsecPerHour : Double.NaN,
                    known ? decRateArcsecPerHour : Double.NaN);
        }

        /** Why this visit cannot be exported to the MPC, or null when it can. */
        String exportBlock() {
            return exportBlock(clearSubStacks);
        }

        /** Why this visit cannot be exported when {@code eligibleClearPlaces} clear sub-stacks are available. */
        String exportBlock(int eligibleClearPlaces) {
            return exportBlock(eligibleClearPlaces, 0);
        }

        /**
         * Why this visit cannot be exported when {@code eligibleClearPlaces} clear sub-stacks are available in this
         * visit and {@code nightClearPlaces} distinct-time clear positions are available across confirmed,
         * known-object-checked visits of the same observing night (e.g. two single-frame exposures in different
         * filters taken minutes apart).
         */
        String exportBlock(int eligibleClearPlaces, int nightClearPlaces) {
            boolean checked = knownObjectsChecked && (knownProblems == null || knownProblems.isEmpty());
            int own = Math.min(clearSubStacks, eligibleClearPlaces);
            int effective = own >= 1 && checked && (agreeingKnown == null || agreeingKnown.isEmpty())
                    && eu.startales.spacepixels.mpc.TargetedSearch.FOUND.equals(verdict)
                    ? Math.max(own, nightClearPlaces) : own;
            if (own >= 1 && effective < RecoveryReport.EXPORT_SUB_STACKS) {
                // Another visit of the night may make up for too few places once the checks pass: name those first.
                String check = RecoveryReport.exportBlock(verdict, RecoveryReport.EXPORT_SUB_STACKS, checked, agreeingKnown, knownProblems, itf);
                if (check != null) return check;
            }
            return RecoveryReport.exportBlock(verdict, effective, checked, agreeingKnown, knownProblems, itf);
        }

        /**
         * Whether this visit itself is confirmed and has passed its known-object check with no agreeing unrelated
         * object, and no tracklet of its night in the Isolated Tracklet File matches it.
         */
        boolean confirmedAndClean() {
            return eu.startales.spacepixels.mpc.TargetedSearch.FOUND.equals(verdict)
                    && knownObjectsChecked
                    && (knownProblems == null || knownProblems.isEmpty())
                    && (agreeingKnown == null || agreeingKnown.isEmpty())
                    && (itf == null || itf.matches().isEmpty());
        }
    }

    /** Internal map key matching a {@link Place} to its owning {@link Visit}. */
    static String visitKey(String session, String from) {
        return (session == null ? "" : session) + "\0" + (from == null ? "" : from);
    }

    /**
     * One measured place: where it comes from ({@value #RECOVERED} or {@value #CLICKED}, and the board panel), the
     * session, frame (the reference frame of a stacked cut-out) and pixel position, whether it is a measured centroid
     * and its signal-to-noise, the star width, and the reduced observation: mid-exposure time, exposure, sky position,
     * uncertainty and the observing site.
     */
    static final class Place {
        String source;
        String from;
        String session;
        String frame;
        boolean stack;
        double x, y;
        boolean centroid;
        Double snr;
        double starWidthPixels;
        String time;
        long exposureMillis;
        double raDegrees, decDegrees, uncertaintyArcsec;
        double latitudeDegrees, longitudeDegrees, altitudeMeters;
        String siteSource;
        /** Catalogue provenance of the reduction ("Gaia3" or "GaiaDR4"); absent in legacy object files (Gaia3). */
        String astCat;
        /** Fit timestamp of the plate correction used when reducing this place; absent in legacy object files. */
        String plateCorrectionFittedAtUtc;

        MpcObservation observation() {
            String catalogue = astCat == null || astCat.isBlank() ? AstrometricReduction.GAIA_DR3 : astCat;
            return new MpcObservation(0, Instant.parse(time).toEpochMilli(), exposureMillis, x, y, raDegrees, decDegrees,
                    uncertaintyArcsec, uncertaintyArcsec, catalogue, stack ? "K" : "");
        }

        ObservingSite site() {
            return new ObservingSite(latitudeDegrees, longitudeDegrees, altitudeMeters, siteSource);
        }
    }

    /** The file of a named object in the workspace. */
    static File file(Workspace workspace, String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new CliException(CliException.INVALID_INPUT, "An object's name is letters, digits, '.', '_' and '-' (up to 64): " + name);
        }
        return new File(new File(workspace.root(), FOLDER), name + SUFFIX);
    }

    /** A named object's file; an empty one when there is none yet. */
    static ObjectFile read(Workspace workspace, String name) throws IOException {
        File file = file(workspace, name);
        if (!file.isFile()) {
            ObjectFile empty = new ObjectFile();
            empty.name = name;
            return empty;
        }
        try {
            ObjectFile read = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), ObjectFile.class);
            if (read == null) throw new IOException("empty");
            if (read.detections == null) read.detections = new ArrayList<>();
            if (read.places == null) read.places = new ArrayList<>();
            if (read.visits == null) read.visits = new ArrayList<>();
            if (read.mpcTests == null) read.mpcTests = new ArrayList<>();
            for (Visit v : read.visits) {
                if (v.agreeingKnown == null) v.agreeingKnown = new ArrayList<>();
                if (v.itself == null) v.itself = new ArrayList<>();
                if (v.knownProblems == null) v.knownProblems = new ArrayList<>();
            }
            read.name = name;
            return read;
        } catch (JsonParseException | IOException bad) {
            throw new CliException(CliException.INVALID_INPUT, file + " is not a readable object file: " + bad.getMessage());
        }
    }

    /** Writes an object's file in one step. */
    static void write(Workspace workspace, ObjectFile object) throws IOException {
        File file = file(workspace, object.name);
        Files.createDirectories(file.getParentFile().toPath());
        File partial = new File(file.getPath() + ".part");
        Files.writeString(partial.toPath(), GSON.toJson(object), StandardCharsets.UTF_8);
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * What an orbit command works on: the keys named on the command line and, with {@code --object}, the object's
     * detections and places. Null name: the keys alone.
     */
    static LinkSteps.Target target(Workspace workspace, List<String> keys, String name) throws IOException {
        if (name == null) return new LinkSteps.Target(List.copyOf(keys), List.of(), null);
        File file = file(workspace, name);
        if (!file.isFile()) throw new CliException(CliException.INVALID_INPUT, "No object " + name + " (" + file + "): make it with 'object'.");
        return target(read(workspace, name), keys);
    }

    /** An object's detections, with further keys, and places, as an orbit is fitted to them. */
    private static LinkSteps.Target target(ObjectFile object, List<String> keys) {
        var all = new LinkedHashSet<>(object.detections);
        all.addAll(keys);
        var places = new ArrayList<OrbitDetermination.SitedObservation>();
        for (Place p : object.places) places.add(new OrbitDetermination.SitedObservation(p.observation(), p.site()));
        return new LinkSteps.Target(List.copyOf(all), places, object.name);
    }

    /**
     * Gives each visit without a measured motion, which a single place does not show ({@code object --measure}, one
     * click), the object's motion there from the orbit through all its nights, marked {@value #ORBIT_MOTION}. Checks
     * made of a visit before it had its motion are forgotten, so that {@code identify --object} makes them again: they
     * compared a motion of 0″/h, as older object files hold it, and could not find a known object or a tracklet that
     * moves. Without an orbit that passes through the place the motion stays unknown, and the checks compare the
     * position only. The object is not written. Gives whether it changed.
     */
    static boolean recordOrbitMotions(Workspace workspace, ObjectFile object, PrintStream log) {
        List<Visit> without = object.visits.stream().filter(v -> !v.hasMotion() && v.skyPlace() != null).toList();
        if (without.isEmpty()) return false;
        boolean changed = false;
        for (Visit v : without) {
            if (v.raRateArcsecPerHour == null && v.decRateArcsecPerHour == null) continue;
            v.raRateArcsecPerHour = null;
            v.decRateArcsecPerHour = null;
            v.forgetChecks();
            changed = true;
        }
        FindOrb.Orbit orbit;
        try {
            orbit = OrbitDetermination.fitSited(LinkSteps.observations(workspace, target(object, List.of()), log)).orbit();
        } catch (Exception noOrbit) {
            log.println(object.name + ": no orbit for the motion in " + String.join(", ", without.stream().map(v -> v.session).toList())
                    + " (" + noOrbit.getMessage() + "); the checks compare the position only");
            return changed;
        }
        for (Visit v : without) {
            double[] rates = orbitMotion(orbit, v);
            if (rates == null) {
                log.println(object.name + ": the orbit does not pass through the place in " + v.session + "; the checks compare the position only");
                continue;
            }
            v.raRateArcsecPerHour = rates[0];
            v.decRateArcsecPerHour = rates[1];
            v.motionFrom = ORBIT_MOTION;
            v.forgetChecks();
            changed = true;
            log.println(String.format(java.util.Locale.ROOT, "%s: motion in %s from the orbit, %.1f\"/h", object.name, v.session,
                    Math.hypot(rates[0], rates[1])));
        }
        return changed;
    }

    /** The orbit's motion at a visit's place, ″/h (RA scaled by cos Dec), over the hour around it; null when the orbit passes elsewhere. */
    private static double[] orbitMotion(FindOrb.Orbit orbit, Visit v) {
        Instant at = Instant.ofEpochMilli(v.timeMillis);
        ObservingSite site = v.savedSite();
        var here = RecoveryEphemeris.direction(orbit, at, site);
        var before = RecoveryEphemeris.direction(orbit, at.minusSeconds(1800), site);
        var after = RecoveryEphemeris.direction(orbit, at.plusSeconds(1800), site);
        if (here == null || before == null || after == null
                || SkyMath.separationArcsec(here.ra(), here.dec(), v.raDegrees, v.decDegrees) > NearbyKnown.RADIUS_ARCSEC) return null;
        double dRa = after.ra() - before.ra();
        if (dRa > 180) dRa -= 360;
        if (dRa < -180) dRa += 360;
        return new double[]{dRa * Math.cos(Math.toRadians(here.dec())) * 3600, (after.dec() - before.dec()) * 3600};
    }

    /**
     * The {@code object} command: adds detections by key, and with a board panel its objects, the places the board's
     * path searches found and the places the user clicked (which replace what was taken from that panel before);
     * {@code clear} empties the file first. When {@code linkReports} is true, writes symmetric multi-night links
     * ({@link NightLinks#link}) into each detection report's {@code linked_nights.json} so the Asteroids &amp; Comets
     * window sees the same linked nights. Without changes it lists the object. Then lists the object.
     */
    static Map<String, Object> object(Workspace workspace, String name, List<String> keys, File boardFile, String panelId,
                                      boolean clear, boolean linkReports, PrintStream log) throws Exception {
        return object(workspace, name, keys, boardFile, panelId, List.of(), clear, linkReports, log);
    }

    /**
     * As {@link #object(Workspace, String, List, File, String, boolean, boolean, PrintStream)}, also measuring the
     * places named by {@code --measure <session>@<ra>,<dec>} (see {@link #fromMeasure}).
     */
    static Map<String, Object> object(Workspace workspace, String name, List<String> keys, File boardFile, String panelId,
                                      List<String> measureSpecs, boolean clear, boolean linkReports, PrintStream log) throws Exception {
        ObjectFile object = read(workspace, name);
        boolean hasMeasures = measureSpecs != null && !measureSpecs.isEmpty();
        boolean change = clear || !keys.isEmpty() || boardFile != null || hasMeasures;
        List<String> skipped = new ArrayList<>();
        if (clear) {
            object.detections.clear();
            object.places.clear();
            object.visits.clear();
        }
        for (String key : keys) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            if (slash < 0 || hash < slash) throw new CliException(CliException.INVALID_INPUT, "Not an object key (session/report#id): " + key);
            if (!object.detections.contains(key)) object.detections.add(key);
        }
        if (boardFile != null) {
            if (panelId == null || panelId.isBlank()) throw new CliException(CliException.INVALID_INPUT, "Name the board's panel with --panel <id>.");
            fromBoard(workspace, object, boardFile, panelId, skipped, log);
        }
        if (hasMeasures) fromMeasure(workspace, object, measureSpecs, skipped, log);
        if (change) {
            if (object.detections.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "An object needs at least one detection (session/report#id).");
            requireDistinctReports(object.detections);
            object.places.sort(Comparator.comparing((Place p) -> p.time));
            object.visits.sort(Comparator.comparing((Visit v) -> v.timeMillis == null ? Long.MAX_VALUE : v.timeMillis)
                    .thenComparing(v -> v.session == null ? "" : v.session));
            recordOrbitMotions(workspace, object, log);
            write(workspace, object);
        } else if (!file(workspace, name).isFile()) {
            throw new CliException(CliException.INVALID_INPUT, "No object " + name + ": name its detections, or a board with --board and --panel.");
        }
        Map<String, Object> out = describe(workspace, object);
        out.put("changed", change);
        out.put("skipped", skipped);
        if (linkReports) linkDetectionReports(workspace, object, out, log);
        return out;
    }

    /**
     * Writes symmetric {@code linked_nights.json} entries across the object's detection reports so the Asteroids &amp;
     * Comets window sees the same multi-night links as the workspace object. Recovered/clicked places on sessions
     * without a detection report stay in {@code objects/<name>.object.json} and are noted in {@code linkNotes}.
     */
    private static void linkDetectionReports(Workspace workspace, ObjectFile object, Map<String, Object> out,
                                             PrintStream log) throws Exception {
        record DetectionNight(String key, File folder, String id, NightLinks.Night night) { }
        var s = workspace.settings();
        List<DetectionNight> nights = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (String key : object.detections) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            String sessionName = key.substring(0, slash), reportName = key.substring(slash + 1, hash), id = key.substring(hash + 1);
            WorkspaceSession session = workspace.sessions(List.of(sessionName)).getFirst();
            if (session.prepared() == null) {
                throw new CliException(CliException.NEEDS_OPTION, "Session " + sessionName + " is not prepared.");
            }
            File folder = new File(session.prepared(), reportName);
            if (!folder.isDirectory()) {
                throw new CliException(CliException.INVALID_INPUT, "No report " + reportName + " in " + sessionName + ".");
            }
            NightLinks.Night night = NightLinks.open(folder, s.latitude, s.longitude, s.altitude);
            if (night.object(id) == null) {
                throw new CliException(CliException.INVALID_INPUT, "No object " + id + " in " + sessionName + "/" + reportName + ".");
            }
            nights.add(new DetectionNight(key, folder.getAbsoluteFile(), id, night));
        }
        nights.sort(Comparator.comparingLong(n -> n.night().report().sessionStartMillis()));
        List<Map<String, Object>> linked = new ArrayList<>();
        if (nights.size() < 2) {
            notes.add("Only " + nights.size() + " detection report; at least 2 detection reports are needed to write linked_nights.json.");
        } else {
            DetectionNight anchor = nights.getFirst();
            for (int i = 1; i < nights.size(); i++) {
                DetectionNight other = nights.get(i);
                if (anchor.folder().toPath().normalize().equals(other.folder().toPath().normalize())) {
                    notes.add("Skipped " + other.key() + ": in the same report folder as " + anchor.key() + ".");
                    continue;
                }
                NightLinks.link(anchor.night(), anchor.id(), other.night(), other.id());
                log.println(object.name + ": linked " + anchor.key() + " <-> " + other.key() + " in linked_nights.json");
                Map<String, Object> pair = new LinkedHashMap<>();
                pair.put("a", anchor.key());
                pair.put("b", other.key());
                linked.add(pair);
            }
        }
        if (!object.places.isEmpty()) {
            notes.add(object.places.size() + " recovered/clicked place" + (object.places.size() == 1 ? "" : "s")
                    + " stay in objects/" + object.name + SUFFIX + " only (not written to linked_nights.json).");
        }
        out.put("linkedReports", linked);
        if (!notes.isEmpty()) out.put("linkNotes", notes);
    }

    /** The object as listed: its file, detections and places. */
    static Map<String, Object> describe(Workspace workspace, ObjectFile object) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("object", object.name);
        out.put("file", file(workspace, object.name).getPath());
        out.put("detections", object.detections);
        List<Map<String, Object>> places = new ArrayList<>();
        for (Place p : object.places) places.add(describe(p));
        out.put("places", places);
        if (!object.visits.isEmpty()) {
            List<Map<String, Object>> visits = new ArrayList<>();
            for (Visit v : object.visits) visits.add(describe(v));
            out.put("visits", visits);
        }
        return out;
    }

    /** Rejects saving two different detections from the same report ({@code session/report}) into one linked object. */
    private static void requireDistinctReports(List<String> detections) {
        Map<String, String> byReport = new LinkedHashMap<>();
        for (String key : detections) {
            int hash = key.indexOf('#');
            String reportKey = key.substring(0, hash);
            String existing = byReport.putIfAbsent(reportKey, key);
            if (existing != null && !existing.equals(key)) {
                throw new CliException(CliException.INVALID_INPUT,
                        "Conflicting detections from the same report " + reportKey + ": " + existing + " and " + key
                                + ". One linked object can hold at most one detection per report.");
            }
        }
    }

    /** One recovery visit as listed. */
    static Map<String, Object> describe(Visit v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("session", v.session);
        if (v.source != null) m.put("source", v.source);
        if (v.from != null) m.put("from", v.from);
        if (v.verdict != null) m.put("verdict", v.verdict);
        m.put("clearSubStacks", v.clearSubStacks);
        boolean checked = v.knownObjectsChecked && (v.knownProblems == null || v.knownProblems.isEmpty());
        m.put("knownObjectsChecked", checked);
        if (v.knownCheckedUtc != null) m.put("knownCheckedUtc", v.knownCheckedUtc);
        if (v.knownProblems != null && !v.knownProblems.isEmpty()) m.put("knownProblems", v.knownProblems);
        m.put("known", RecoveryReport.knownWords(checked, v.agreeingKnown, v.itself, v.knownProblems));
        if (v.motionFrom != null) m.put("motionFrom", v.motionFrom);
        if (v.itf != null) m.put("itfCheckedUtc", v.itf.checkedUtc);
        m.put("itf", ItfPlaceCheck.words(v.itf));
        String block = v.exportBlock();
        m.put("exportable", block == null);
        if (block != null) m.put("notExportedBecause", block);
        return m;
    }

    /** One place as listed. */
    static Map<String, Object> describe(Place p) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (p.source != null) m.put("source", p.source);
        if (p.from != null) m.put("from", p.from);
        m.put("session", p.session);
        m.put("frame", p.frame);
        if (p.stack) m.put("stack", true);
        m.put("x", WorkspaceSession.round(p.x));
        m.put("y", WorkspaceSession.round(p.y));
        m.put("centroid", p.centroid);
        if (p.snr != null) m.put("snr", WorkspaceSession.round(p.snr));
        m.put("time", p.time);
        m.put("raDegrees", Math.round(p.raDegrees * 1e6) / 1e6);
        m.put("decDegrees", Math.round(p.decDegrees * 1e6) / 1e6);
        m.put("uncertaintyArcsec", WorkspaceSession.round(p.uncertaintyArcsec));
        return m;
    }

    /**
     * Takes a board panel into the object: the panel's objects as detections; in each session without a detection,
     * the places the user clicked, else where the path search found it, measured in up to {@value #SUB_STACKS}
     * sub-stacks along the path ({@link BoardFrames#measureAlong}: the frames of the panel's stack along the orbit, or
     * its cut-outs) and, when none shows it clearly there, the search's place with its rounding. A possible find is
     * left out unless clicked. Places taken from this panel before are replaced.
     */
    private static void fromBoard(Workspace workspace, ObjectFile object, File boardFile, String panelId, List<String> skipped,
                                  PrintStream log) throws Exception {
        if (!boardFile.isFile()) throw new CliException(CliException.INVALID_INPUT, "No board " + boardFile + ".");
        Board board = Board.read(boardFile);
        Board.Panel panel = board.panels.stream().filter(p -> panelId.equals(p.id)).findFirst()
                .orElseThrow(() -> new CliException(CliException.INVALID_INPUT, "No panel " + panelId + " in " + boardFile.getName() + "."));
        if (panel.objects == null || panel.objects.isEmpty() || panel.blink == null) {
            throw new CliException(CliException.INVALID_INPUT, "Panel " + panelId + " does not name its objects: make it again with 'board ... --panel'.");
        }
        String from = boardFile.getName() + "#" + panelId;
        for (String key : panel.objects) if (!object.detections.contains(key)) object.detections.add(key);
        requireDistinctReports(object.detections);
        object.places.removeIf(p -> from.equals(p.from));
        object.visits.removeIf(v -> from.equals(v.from));
        var detected = new LinkedHashSet<String>();
        for (String key : object.detections) detected.add(key.substring(0, key.indexOf('/')));
        File base = BoardFrames.base(boardFile, board);
        BoardReview review = BoardReview.read(Board.reviewFile(boardFile));
        List<Board.Cutout> cutouts = panel.blink.cutouts;

        var clickedSessions = new LinkedHashSet<String>();
        var clickedBySession = new LinkedHashMap<String, List<Place>>();
        for (int i = 0; i < cutouts.size(); i++) {
            BoardReview.Position clicked = review.position(panel, i + 1);
            if (clicked == null) continue;
            if (detected.contains(clicked.session)) {
                skipped.add("Cut-out " + (i + 1) + " (" + clicked.session + "): the object was detected there; its detection is used.");
                continue;
            }
            BoardFrames.Shown shown = BoardFrames.show(base, panel.blink, cutouts.get(i));
            double snr = clicked.centroid && clicked.snr != null ? clicked.snr : 1;
            Place p = place(workspace, base, clicked.session, clicked.frame, clicked.stack, clicked.x, clicked.y, clicked.centroid,
                    clicked.snr, shown.starWidth(), snr, 0, skipped);
            if (p == null) continue;
            p.source = CLICKED;
            p.from = from;
            object.places.add(p);
            clickedSessions.add(clicked.session);
            clickedBySession.computeIfAbsent(clicked.session, s -> new ArrayList<>()).add(p);
        }
        BoardReview.Mark mark = review.marks.get(panel.id);
        boolean confirmedPanel = mark != null && BoardReview.REAL.equals(mark.mark);
        for (var entry : clickedBySession.entrySet()) {
            String session = entry.getKey();
            List<Place> sessionPlaces = entry.getValue();
            String verdict = panelVerdict(panel, session, CLICKED);
            // A place clicked on a panel the path search did not search, whose cleared centroid reaches the export
            // signal-to-noise, is a user-confirmed find when the user marked the panel Real.
            if (confirmedPanel && (Board.NOT_SEARCHED.equals(verdict) || CLICKED.equals(verdict))
                    && sessionPlaces.stream().anyMatch(p -> p.centroid && p.snr != null && p.snr >= RecoveryReport.EXPORT_SNR)) {
                verdict = TargetedSearch.FOUND;
            }
            Visit visit = buildVisit(session, CLICKED, from, verdict, sessionPlaces, null, base);
            object.visits.add(visit);
        }

        var bySession = new LinkedHashMap<String, List<Board.Cutout>>();
        for (Board.Cutout c : cutouts) {
            if (detected.contains(c.session) || clickedSessions.contains(c.session)) continue;
            if (Board.RECOVERED.equals(c.position) || Board.POSSIBLE.equals(c.position)) bySession.computeIfAbsent(c.session, s -> new ArrayList<>()).add(c);
        }
        for (var entry : bySession.entrySet()) {
            List<Board.Cutout> found = entry.getValue();
            if (Board.POSSIBLE.equals(found.getFirst().position)) {
                skipped.add(entry.getKey() + ": the path search possibly found it; click it in the Board window to take it.");
                continue;
            }
            Board.Cutout stacked = found.stream().filter(c -> c.stack != null && !c.stack.isEmpty()).findFirst().orElse(null);
            List<Board.StackFrame> path = new ArrayList<>();
            if (stacked != null) path.addAll(stacked.stack);
            else for (Board.Cutout c : found) path.add(new Board.StackFrame(c.frame, c.x, c.y));
            List<Place> measured = measure(workspace, base, entry.getKey(), path, skipped);
            if (measured.isEmpty()) {
                // No sub-stack showed it clearly where the search put it: the search's place, with its rounding.
                Board.Cutout chosen = stacked != null ? stacked : found.get(found.size() / 2);
                BoardFrames.Shown shown = BoardFrames.show(base, panel.blink, chosen);
                Place p = place(workspace, base, chosen.session, chosen.frame, stacked != null, chosen.x, chosen.y, false, null,
                        shown.starWidth(), 1, WHOLE_PIXEL_SIGMA, skipped);
                if (p == null) continue;
                measured = List.of(p);
                log.println(object.name + ": " + entry.getKey() + " taken from the search at " + Math.round(chosen.x * 10) / 10.0
                        + ", " + Math.round(chosen.y * 10) / 10.0);
            } else {
                log.println(object.name + ": " + entry.getKey() + " measured in " + measured.size() + " of "
                        + Math.min(SUB_STACKS, path.size()) + (path.size() <= SUB_STACKS ? " frames" : " sub-stacks"));
            }
            for (Place p : measured) {
                p.source = RECOVERED;
                p.from = from;
                object.places.add(p);
            }
            Visit visit = buildVisit(entry.getKey(), RECOVERED, from, panelVerdict(panel, entry.getKey(), TargetedSearch.FOUND),
                    measured, path, base);
            object.visits.add(visit);
        }
    }

    /** One {@code --measure} specification: a session and the sky position to measure at, in degrees. */
    record MeasureSpec(String session, double raDegrees, double decDegrees) {
        @Override public String toString() {
            return String.format(java.util.Locale.ROOT, "%s@%.6f,%.6f", session, raDegrees, decDegrees);
        }
    }

    /** Parses {@code <session>@<ra>,<dec>} with coordinates in degrees. */
    static MeasureSpec parseMeasure(String spec) {
        String text = spec == null ? "" : spec.trim();
        int at = text.indexOf('@');
        String[] parts = at > 0 ? text.substring(at + 1).split(",") : new String[0];
        if (at <= 0 || text.substring(0, at).isBlank() || parts.length != 2) {
            throw new CliException(CliException.INVALID_INPUT, "--measure is <session>@<ra>,<dec> in degrees, not " + spec);
        }
        try {
            double ra = Double.parseDouble(parts[0].trim()), dec = Double.parseDouble(parts[1].trim());
            if (!Double.isFinite(ra) || !Double.isFinite(dec) || dec < -90 || dec > 90) throw new NumberFormatException();
            return new MeasureSpec(text.substring(0, at).trim(), ((ra % 360) + 360) % 360, dec);
        } catch (NumberFormatException bad) {
            throw new CliException(CliException.INVALID_INPUT, "--measure is <session>@<ra>,<dec> in degrees, not " + spec);
        }
    }

    /**
     * Takes places measured at given sky positions ({@code <session>@<ra>,<dec>}, repeatable) into the object, for
     * single- or two-frame recoveries where the object's place is known: the session's plate solution and Gaia plate
     * correction map the sky position to a pixel of the session's middle frame, and the source there is measured with
     * the windowed centroid of a board click ({@link BoardFrames#measureAt}), requiring a clear centroid at
     * signal-to-noise {@value RecoveryReport#EXPORT_SNR} or more within two star widths. Each becomes a place and a
     * confirmed ({@value TargetedSearch#FOUND}) recovery visit, replacing places and visits measured at a coordinate
     * in that session; {@code identify --object} then checks the known objects and the Isolated Tracklet File, with the
     * motion the object's orbit has there ({@link #recordOrbitMotions}). The place itself uses no board or orbit prediction.
     */
    private static void fromMeasure(Workspace workspace, ObjectFile object, List<String> specs, List<String> skipped,
                                    PrintStream log) throws Exception {
        record Pending(MeasureSpec spec, Place place) { }
        List<Pending> pending = new ArrayList<>();
        File base = workspace.root();
        for (String raw : specs) {
            MeasureSpec spec = parseMeasure(raw);
            WorkspaceSession session = workspace.sessions(List.of(spec.session())).getFirst();
            if (session.prepared() == null) throw new CliException(CliException.NEEDS_OPTION, spec.session() + " is not prepared.");
            if (object.detections.stream().anyMatch(k -> k.startsWith(spec.session() + "/"))) {
                skipped.add(spec.session() + ": the object was detected there; its detection is used.");
                continue;
            }
            File folder = BoardFrames.framesFolder(base, spec.session());
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(folder, null)) { files = importer.readHeaders(); }
            if (files.length == 0) throw new CliException(CliException.NEEDS_OPTION, spec.session() + " has no prepared frames.");
            var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
            var correction = PlateSolutionCorrection.load(folder);
            var reduction = AstrometricReduction.create(resolved == null ? null : resolved.getTransformer(), correction, files);
            if (reduction.reduction() == null) throw new CliException(CliException.NEEDS_OPTION, spec.session() + ": " + reduction.problem());
            FitsFileInformation file = files[files.length / 2];
            var frameWcs = correction.apply(resolved.getTransformer(), file.getFileName(), file.getSizeWidth(), file.getSizeHeight());
            double[] pixel = frameWcs.skyToPixel(spec.raDegrees(), spec.decDegrees());
            if (pixel == null || !Double.isFinite(pixel[0]) || !Double.isFinite(pixel[1])
                    || pixel[0] < 0 || pixel[1] < 0 || pixel[0] > file.getSizeWidth() - 1 || pixel[1] > file.getSizeHeight() - 1) {
                throw new CliException(CliException.INVALID_INPUT, "--measure " + spec + " does not lie on " + file.getFileName()
                        + " of " + spec.session() + ".");
            }
            BoardFrames.Measured measured = BoardFrames.measureAt(folder, file.getFileName(), pixel[0], pixel[1],
                    RecoveryReport.EXPORT_SNR);
            if (!measured.centroid()) {
                throw new CliException(CliException.INVALID_INPUT, String.format(java.util.Locale.ROOT,
                        "--measure %s: no clear centroid in frame %s (signal-to-noise %s, %.0f needed within two star widths).",
                        spec, file.getFileName(), Double.isNaN(measured.snr()) ? "unmeasurable"
                                : String.format(java.util.Locale.ROOT, "%.1f", measured.snr()), RecoveryReport.EXPORT_SNR));
            }
            double starWidth = BoardFrames.starWidth(BoardFrames.frame(folder, file.getFileName()));
            List<String> why = new ArrayList<>();
            Place p = place(workspace, base, spec.session(), file.getFileName(), false, measured.x(), measured.y(), true,
                    measured.snr(), starWidth, measured.snr(), 0, why);
            if (p == null) throw new CliException(CliException.NEEDS_OPTION, spec.session() + ": " + String.join("; ", why));
            p.source = MEASURED;
            p.from = MEASURE_FROM;
            pending.add(new Pending(spec, p));
        }
        for (Pending item : pending) {
            String session = item.spec().session();
            object.places.removeIf(p -> MEASURE_FROM.equals(p.from) && session.equals(p.session));
            object.visits.removeIf(v -> MEASURE_FROM.equals(v.from) && session.equals(v.session));
            object.places.add(item.place());
            object.visits.add(buildVisit(session, MEASURED, MEASURE_FROM, TargetedSearch.FOUND, List.of(item.place()), null, base));
            log.println(object.name + ": " + session + " measured at " + item.spec() + " (S/N "
                    + String.format(java.util.Locale.ROOT, "%.1f", item.place().snr) + ", " + item.place().frame + ")");
        }
    }

    /**
     * Saves a clearly found targeted search ({@code recover --save}) as a recovery of the named object: its measured
     * places along the path as {@value #RECOVERED} places and a confirmed ({@value TargetedSearch#FOUND}) visit with
     * the sky position and motion of the path for {@code identify --object}. When no sub-stack shows the object
     * clearly, the search's whole-pixel place is saved (for orbit refinement; it is not exported). Places and visits
     * saved by {@code recover} for this session before are replaced.
     *
     * @return the number of places saved
     */
    static int saveRecovery(Workspace workspace, String name, String session, List<Place> measured,
                            List<Board.StackFrame> path, PrintStream log) throws Exception {
        ObjectFile object = read(workspace, name);
        File base = workspace.root();
        List<Place> saved = new ArrayList<>();
        if (!measured.isEmpty()) {
            for (Place p : measured) {
                p.source = RECOVERED;
                p.from = RECOVER_FROM;
                saved.add(p);
            }
        } else {
            if (path == null || path.isEmpty()) {
                throw new CliException(CliException.INVALID_INPUT, "recover --save: " + session + " has no path to take a place from.");
            }
            Board.StackFrame chosen = path.get(path.size() / 2);
            File folder = BoardFrames.framesFolder(base, session);
            double starWidth = BoardFrames.starWidth(BoardFrames.frame(folder, chosen.frame));
            List<String> why = new ArrayList<>();
            Place p = place(workspace, base, session, chosen.frame, path.size() > 1, chosen.x, chosen.y, false, null,
                    starWidth, 1, WHOLE_PIXEL_SIGMA, path.stream().map(f -> f.frame).toList(), why);
            if (p == null) throw new CliException(CliException.INVALID_INPUT, "recover --save: " + session + ": " + String.join("; ", why));
            p.source = RECOVERED;
            p.from = RECOVER_FROM;
            saved.add(p);
        }
        object.places.removeIf(p -> RECOVER_FROM.equals(p.from) && session.equals(p.session));
        object.visits.removeIf(v -> RECOVER_FROM.equals(v.from) && session.equals(v.session));
        object.places.addAll(saved);
        object.visits.add(buildVisit(session, RECOVERED, RECOVER_FROM, TargetedSearch.FOUND, saved, path, base));
        object.places.sort(Comparator.comparing((Place p) -> p.time));
        object.visits.sort(Comparator.comparing((Visit v) -> v.timeMillis == null ? Long.MAX_VALUE : v.timeMillis)
                .thenComparing(v -> v.session == null ? "" : v.session));
        recordOrbitMotions(workspace, object, log);
        write(workspace, object);
        log.println(name + ": saved " + saved.size() + " recovered place" + (saved.size() == 1 ? "" : "s") + " in " + session);
        return saved.size();
    }

    /** Verdict recorded on the board panel for {@code session}, or {@code fallback} when absent. */
    private static String panelVerdict(Board.Panel panel, String session, String fallback) {
        if (panel.sessions != null) {
            for (Board.SessionResult sr : panel.sessions) {
                if (sr != null && session.equals(sr.session) && sr.result != null && !sr.result.isBlank()) {
                    return sr.result;
                }
            }
        }
        return fallback;
    }

    /** Builds session-level recovery evidence for a board visit from its places and optional path along the frames. */
    static Visit buildVisit(String session, String source, String from, String verdict,
                                    List<Place> places, List<Board.StackFrame> path, File base) {
        Visit v = new Visit();
        v.session = session;
        v.source = source;
        v.from = from;
        v.verdict = verdict;
        v.clearSubStacks = (int) places.stream().filter(p -> p.centroid && p.snr != null && p.snr >= RecoveryReport.EXPORT_SNR).count();
        v.knownObjectsChecked = false;
        if (!places.isEmpty()) {
            Place first = places.getFirst();
            v.latitudeDegrees = first.latitudeDegrees;
            v.longitudeDegrees = first.longitudeDegrees;
            v.altitudeMeters = first.altitudeMeters;
            v.siteSource = first.siteSource;
        }
        if (!populateSkyFromPath(v, session, path, base)) {
            populateSkyFromPlaces(v, places);
        }
        return v;
    }

    /** Computes mid-visit sky place and motion rate (none when the path's ends give none) from the recovered path frames through the session's WCS. */
    private static boolean populateSkyFromPath(Visit v, String session, List<Board.StackFrame> path, File base) {
        if (path == null || path.isEmpty()) return false;
        try {
            File folder = BoardFrames.framesFolder(base, session);
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(folder, null)) { files = importer.readHeaders(); }
            var resolved = WcsSolutionResolver.resolve(null, files, PlateSolutionCorrection.load(folder));
            if (resolved == null) return false;
            var wcs = resolved.getTransformer();
            Board.StackFrame first = path.getFirst(), mid = path.get(path.size() / 2), last = path.getLast();
            var here = wcs.pixelToSky(mid.x, mid.y);
            if (here == null) return false;
            long midMs = frameMidpointMillis(files, folder, mid.frame);
            long firstMs = frameMidpointMillis(files, folder, first.frame);
            long lastMs = frameMidpointMillis(files, folder, last.frame);
            if (midMs <= 0) return false;
            Double raRate = null, decRate = null;
            double hours = (lastMs - firstMs) / 3_600_000.0;
            var a = wcs.pixelToSky(first.x, first.y);
            var b = wcs.pixelToSky(last.x, last.y);
            if (hours > 0 && a != null && b != null) {
                double dRa = b.getRaDegrees() - a.getRaDegrees();
                if (dRa > 180) dRa -= 360;
                if (dRa < -180) dRa += 360;
                raRate = dRa * Math.cos(Math.toRadians(here.getDecDegrees())) * 3600.0 / hours;
                decRate = (b.getDecDegrees() - a.getDecDegrees()) * 3600.0 / hours;
            }
            v.timeMillis = midMs;
            v.raDegrees = here.getRaDegrees();
            v.decDegrees = here.getDecDegrees();
            v.raRateArcsecPerHour = raRate;
            v.decRateArcsecPerHour = decRate;
            return true;
        } catch (Exception unavailable) {
            return false;
        }
    }

    private static long frameMidpointMillis(FitsFileInformation[] files, File folder, String frame) throws IOException {
        String name = BoardFrames.frame(folder, frame).getName();
        for (FitsFileInformation f : files) {
            if (f != null && name.equals(f.getFileName())) {
                long ts = f.getObservationTimestamp();
                return ts > 0 ? ts + Math.max(0L, f.getExposureDurationMillis()) / 2L : 0L;
            }
        }
        return 0L;
    }

    /** Fallback mid-visit sky place and motion rate (none for a single place) computed directly from the visit's reduced places. */
    private static void populateSkyFromPlaces(Visit v, List<Place> places) {
        if (places == null || places.isEmpty()) return;
        List<Place> ordered = places.stream().filter(p -> p.time != null)
                .sorted(Comparator.comparing(p -> Instant.parse(p.time))).toList();
        if (ordered.isEmpty()) return;
        Place first = ordered.getFirst(), mid = ordered.get(ordered.size() / 2), last = ordered.getLast();
        long firstMs = Instant.parse(first.time).toEpochMilli();
        long midMs = Instant.parse(mid.time).toEpochMilli();
        long lastMs = Instant.parse(last.time).toEpochMilli();
        // A single place shows no motion: the object's orbit gives it (recordOrbitMotions).
        Double raRate = null, decRate = null;
        double hours = (lastMs - firstMs) / 3_600_000.0;
        if (hours > 0) {
            double dRa = last.raDegrees - first.raDegrees;
            if (dRa > 180) dRa -= 360;
            if (dRa < -180) dRa += 360;
            raRate = dRa * Math.cos(Math.toRadians(mid.decDegrees)) * 3600.0 / hours;
            decRate = (last.decDegrees - first.decDegrees) * 3600.0 / hours;
        }
        v.timeMillis = midMs;
        v.raDegrees = mid.raDegrees;
        v.decDegrees = mid.decDegrees;
        v.raRateArcsecPerHour = raRate;
        v.decRateArcsecPerHour = decRate;
    }

    /**
     * The places of an object measured in up to {@value #SUB_STACKS} sub-stacks along its path in a session (frames
     * with the object's place in each), each reduced at its middle frame; sub-stacks where it does not show clearly
     * where the path puts it are left out.
     */
    static List<Place> measure(Workspace workspace, File base, String session, List<Board.StackFrame> path, List<String> skipped) throws Exception {
        List<Place> places = new ArrayList<>();
        File folder = BoardFrames.framesFolder(base, session);
        for (BoardFrames.Along a : BoardFrames.measureAlong(folder, path, SUB_STACKS)) {
            if (!a.centroid()) continue;
            Place p = place(workspace, base, session, a.frame(), a.frames() > 1, a.x(), a.y(), true, a.snr(),
                    a.starWidth(), a.snr(), 0, a.stackFrames(), skipped);
            if (p != null) places.add(p);
        }
        return places;
    }

    /**
     * A place reduced like a detection through the session's plate solution and Gaia correction: its frame's
     * mid-exposure time and sky position, and an uncertainty from the star width and the signal-to-noise used, with
     * {@code extraPixels} added in quadrature. Null (with the reason in {@code skipped}) when it cannot be reduced.
     */
    static Place place(Workspace workspace, File base, String session, String frame, boolean stack, double x, double y, boolean centroid,
                               Double measuredSnr, double starWidth, double snr, double extraPixels, List<String> skipped) throws Exception {
        return place(workspace, base, session, frame, stack, x, y, centroid, measuredSnr, starWidth, snr, extraPixels, List.of(), skipped);
    }

    /** Overload preserving constituent sub-stack frame names so stacked midpoint and total exposure are reduced via {@code observeStack}. */
    static Place place(Workspace workspace, File base, String session, String frame, boolean stack, double x, double y, boolean centroid,
                               Double measuredSnr, double starWidth, double snr, double extraPixels, List<String> stackFrames,
                               List<String> skipped) throws Exception {
        File folder = BoardFrames.framesFolder(base, session);
        String frameName = BoardFrames.frame(folder, frame).getName();
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(folder, null)) { files = importer.readHeaders(); }
        int index = -1;
        for (int i = 0; i < files.length; i++) if (files[i].getFileName().equals(frameName)) index = i;
        if (index < 0) {
            skipped.add(session + ": frame " + frameName + " is not among the session's frames.");
            return null;
        }
        var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
        var reduction = AstrometricReduction.create(resolved == null ? null : resolved.getTransformer(), PlateSolutionCorrection.load(folder), files);
        if (reduction.reduction() == null) {
            skipped.add(session + ": " + reduction.problem());
            return null;
        }
        // The signal-to-noise that gives the centroid error with the extra pixels added: σ = FWHM / (2.355 SNR).
        double sigma = Math.hypot(starWidth / (2.3548 * snr), extraPixels);
        double effectiveSnr = starWidth / (2.3548 * sigma);
        ReportedObjects.Position pos;
        if (stack && stackFrames != null && stackFrames.size() > 1) {
            var sub = eu.startales.spacepixels.mpc.RecoveryReport.SubStack.fromAlong(
                    new BoardFrames.Along(frameName, stackFrames.size(), x, y, centroid, effectiveSnr, starWidth, stackFrames), files);
            pos = new ReportedObjects.Position(index + 1, x, y, starWidth, effectiveSnr,
                    sub.frames(), sub.midpointMillis(), sub.exposureMillis());
        } else {
            pos = new ReportedObjects.Position(index + 1, x, y, starWidth, effectiveSnr);
        }
        var observations = reduction.reduction().reducePositions(List.of(pos));
        if (observations.isEmpty()) {
            skipped.add(session + ": " + frameName + " has no time or sky position.");
            return null;
        }
        MpcObservation o = observations.getFirst();
        var s = workspace.settings();
        ObservingSite site = ObservingSite.resolve(files, s.latitude, s.longitude, s.altitude);
        if (site == null) {
            skipped.add(session + ": the frames do not give the observing site.");
            return null;
        }
        Place p = new Place();
        p.session = session;
        p.frame = frameName;
        p.stack = stack;
        p.x = x;
        p.y = y;
        p.centroid = centroid;
        p.snr = measuredSnr;
        p.starWidthPixels = starWidth;
        p.time = Instant.ofEpochMilli(o.midpointMillis()).toString();
        p.exposureMillis = o.exposureMillis();
        p.raDegrees = o.raDegrees();
        p.decDegrees = o.decDegrees();
        p.uncertaintyArcsec = o.rmsRaArcsec();
        p.latitudeDegrees = site.latitudeDeg();
        p.longitudeDegrees = site.longitudeDeg();
        p.altitudeMeters = site.altitudeMeters();
        p.siteSource = site.source();
        p.astCat = o.astCat();
        p.plateCorrectionFittedAtUtc = reduction.reduction().fittedAtUtc();
        return p;
    }

    /** How far each place lies from the fitted orbit, in arcsec, in the order of {@code places}. */
    static List<Double> residuals(OrbitDetermination.Solution solution, List<OrbitDetermination.SitedObservation> places) {
        List<Double> out = new ArrayList<>();
        for (var place : places) {
            var o = place.observation();
            var d = RecoveryEphemeris.direction(solution.orbit(), Instant.ofEpochMilli(o.midpointMillis()), place.site());
            out.add(d == null ? null : WorkspaceSession.round(SkyMath.separationArcsec(o.raDegrees(), o.decDegrees(), d.ra(), d.dec())));
        }
        return out;
    }
}
