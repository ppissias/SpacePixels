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
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.ReportedObjects;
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
    /** Where a place comes from: a board's path search, or the user's click. */
    static final String RECOVERED = "recovered", CLICKED = "clicked";
    /**
     * A search's place is a whole-pixel offset of the predicted path; when its centroid cannot be measured, the
     * offset's rounding (a uniform ±0.5 px, σ 0.29 px) is added to its uncertainty.
     */
    static final double WHOLE_PIXEL_SIGMA = Math.sqrt(1 / 12.0);
    /** A recovered night is measured in up to this many sub-stacks of consecutive frames along the path. */
    static final int SUB_STACKS = 3;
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
        ObjectFile object = read(workspace, name);
        var all = new LinkedHashSet<>(object.detections);
        all.addAll(keys);
        var places = new ArrayList<OrbitDetermination.SitedObservation>();
        for (Place p : object.places) places.add(new OrbitDetermination.SitedObservation(p.observation(), p.site()));
        return new LinkSteps.Target(List.copyOf(all), places, name);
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
        ObjectFile object = read(workspace, name);
        boolean change = clear || !keys.isEmpty() || boardFile != null;
        List<String> skipped = new ArrayList<>();
        if (clear) {
            object.detections.clear();
            object.places.clear();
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
        if (change) {
            if (object.detections.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "An object needs at least one detection (session/report#id).");
            object.places.sort(Comparator.comparing((Place p) -> p.time));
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
        return out;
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
        object.places.removeIf(p -> from.equals(p.from));
        var detected = new LinkedHashSet<String>();
        for (String key : object.detections) detected.add(key.substring(0, key.indexOf('/')));
        File base = BoardFrames.base(boardFile, board);
        BoardReview review = BoardReview.read(Board.reviewFile(boardFile));
        List<Board.Cutout> cutouts = panel.blink.cutouts;

        var clickedSessions = new LinkedHashSet<String>();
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
        }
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
    private static Place place(Workspace workspace, File base, String session, String frame, boolean stack, double x, double y, boolean centroid,
                               Double measuredSnr, double starWidth, double snr, double extraPixels, List<String> skipped) throws Exception {
        return place(workspace, base, session, frame, stack, x, y, centroid, measuredSnr, starWidth, snr, extraPixels, List.of(), skipped);
    }

    /** Overload preserving constituent sub-stack frame names so stacked midpoint and total exposure are reduced via {@code observeStack}. */
    private static Place place(Workspace workspace, File base, String session, String frame, boolean stack, double x, double y, boolean centroid,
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
