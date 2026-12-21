/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.mpc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/**
 * A night recovered by the targeted search and confirmed by the user, kept as a small report beside the session's
 * frames ({@value #PREFIX}&lt;time&gt;): the session's frames and one track, {@value #OBJECT_ID}, at the places the
 * object was measured, so that linking, refitting and the export read it like any detection report. An existing
 * detection report is not changed.
 *
 * <p>The track's places are the sub-stacks along the motion found whose centroid is clear at a signal-to-noise of
 * {@value #EXPORT_SNR} or more, when at least two are; otherwise the whole stack's place at the middle frame, which
 * refines the orbit but is not exported. The export also needs the known objects near the find checked
 * ({@link #checkKnown}), and none of them within {@value NearbyKnown#RADIUS_ARCSEC}″ moving as the find does, unless it
 * is the object itself as identified: the find may otherwise be that object ({@link #exportBlock}). A tracklet of the
 * same night in the MPC's Isolated Tracklet File that matches the find also keeps it out of the export
 * ({@link #checkItf}).</p>
 */
public final class RecoveryReport {
    /** The folder name's start. */
    public static final String PREFIX = "recovery_";
    /** The recovered object's identifier in the report. */
    public static final String OBJECT_ID = "T1";
    /** The signal-to-noise a sub-stack centroid needs to count for the export. */
    public static final double EXPORT_SNR = 5;
    /** The sub-stacks that must reach {@value #EXPORT_SNR} for the export. */
    public static final int EXPORT_SUB_STACKS = 2;
    /** The rounding of the search's whole-pixel place, added to a whole-stack place's error, pixels. */
    static final double WHOLE_STACK_EXTRA_PIXELS = 0.5;

    private static final String FILE = "report-data.json";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /**
     * One sub-stack measurement along the motion found: its reference frame, pixel position, clear-centroid flag,
     * signal-to-noise, star width, and stacked provenance (constituent frame count, mean exposure midpoint in UTC ms,
     * and summed exposure duration in ms).
     */
    public record SubStack(String frame, double x, double y, boolean centroid, double snr, double starWidth,
                           int frames, long midpointMillis, long exposureMillis) {
        /** Convenience constructor for tests and single-frame measurements without stacked timing metadata. */
        public SubStack(String frame, double x, double y, boolean centroid, double snr, double starWidth) {
            this(frame, x, y, centroid, snr, starWidth, 1, 0L, 0L);
        }

        /** Builds a sub-stack record from a {@link BoardFrames.Along} measurement and the session's frame headers. */
        public static SubStack fromAlong(BoardFrames.Along along, FitsFileInformation[] files) {
            long midSum = 0L;
            long expSum = 0L;
            int counted = 0;
            if (files != null && along.stackFrames() != null) {
                for (String name : along.stackFrames()) {
                    for (FitsFileInformation f : files) {
                        if (f != null && name.equals(f.getFileName())) {
                            long ts = f.getObservationTimestamp();
                            long exp = Math.max(0L, f.getExposureDurationMillis());
                            if (ts > 0L) {
                                midSum += ts + exp / 2L;
                                expSum += exp;
                                counted++;
                            }
                            break;
                        }
                    }
                }
            }
            int frameCount = Math.max(1, along.frames());
            long midpoint = counted > 0 ? midSum / counted : 0L;
            return new SubStack(along.frame(), along.x(), along.y(), along.centroid(), along.snr(), along.starWidth(),
                    frameCount, midpoint, expSum);
        }
    }

    /**
     * What a recovery report says about itself: the object, the verdict, the signal-to-noise, the clear sub-stacks, whether
     * the known objects were completely checked, when it was kept, the other known objects near the find that move as it does
     * ({@code name, offset″}), those that are the object itself as identified, any problems that made the last
     * known-object check incomplete, and the check against the MPC's Isolated Tracklet File (null when not made).
     */
    public record Info(String object, String verdict, double snr, int clearSubStacks, boolean knownObjectsChecked, String confirmedUtc,
                       List<String> agreeingKnown, List<String> itself, List<String> knownProblems, ItfPlaceCheck itf) {
        public Info {
            agreeingKnown = agreeingKnown == null ? List.of() : List.copyOf(agreeingKnown);
            itself = itself == null ? List.of() : List.copyOf(itself);
            knownProblems = knownProblems == null ? List.of() : List.copyOf(knownProblems);
        }

        /** Why the night cannot be exported, or null when it can. */
        public String exportBlock() {
            return RecoveryReport.exportBlock(verdict, clearSubStacks, knownObjectsChecked, agreeingKnown, knownProblems, itf);
        }
    }

    /**
     * Why a recovered visit cannot be exported to the MPC, or null when it can. Shared between
     * {@link Info#exportBlock()} ({@code recovery_<time>} reports) and workspace linked objects
     * ({@code objects/<name>.object.json}). A visit not checked against the Isolated Tracklet File ({@code itf} null)
     * is not kept out for that; the export warns ({@link ItfPlaceCheck#exportWarning}).
     */
    public static String exportBlock(String verdict, int clearSubStacks, boolean knownObjectsChecked,
                                     List<String> agreeingKnown, List<String> knownProblems, ItfPlaceCheck itf) {
        if (!TargetedSearch.FOUND.equals(verdict)) return "the recovery was not found clearly";
        if (clearSubStacks < EXPORT_SUB_STACKS) {
            return "the recovery is seen only in the whole stack (fewer than " + EXPORT_SUB_STACKS + " sub-stacks at signal-to-noise "
                    + (int) EXPORT_SNR + "): it refines the orbit but is not exported";
        }
        if (knownProblems != null && !knownProblems.isEmpty()) {
            return "the known-object check was incomplete (" + String.join("; ", knownProblems)
                    + "): check again before exporting";
        }
        if (!knownObjectsChecked) return "the recovery has not been checked against the known objects near the find";
        if (agreeingKnown != null && !agreeingKnown.isEmpty()) {
            return (motionsCompared(agreeingKnown) ? "a known object near the find moves as it does ("
                    : "a known object lies near the find (") + String.join("; ", agreeingKnown) + "): the find may be that object";
        }
        return ItfPlaceCheck.exportBlock(itf);
    }

    /** Added to a known object near a find whose own motion is not known, so that the two motions were not compared. */
    static final String MOTION_NOT_COMPARED = " (the find's motion is not known)";

    /** Whether every known object listed as agreeing had its motion compared with the find's. */
    private static boolean motionsCompared(List<String> agreeingKnown) {
        return agreeingKnown.stream().allMatch(RecoveryReport::motionCompared);
    }

    /** Whether a known object named by a find's check had its motion compared with the find's. */
    static boolean motionCompared(String named) {
        return !named.endsWith(MOTION_NOT_COMPARED);
    }

    /** A known object near a find as the checks name it: its name, its distance and whether the motions were compared. */
    private static String named(String name, double offsetArcsec, boolean motionCompared) {
        return name + ", " + Math.round(offsetArcsec) + "″" + (motionCompared ? "" : MOTION_NOT_COMPARED);
    }

    /** Result of comparing fetched nearby known objects against a recovered sky place and motion. */
    public record KnownEvaluation(boolean complete, List<String> agreeingKnown, List<String> itself,
                                  List<String> knownProblems, List<NearbyKnown.Match> matches) { }

    /**
     * Evaluates a known-object fetch around a recovered sky place, separating agreeing known bodies that match the
     * object's own identification ({@code objectNames}) from unrelated agreeing bodies that block export. Where the
     * find's motion is not known, every known body near it may be it and counts as agreeing.
     *
     * @throws IOException when the services did not answer at all
     */
    public static KnownEvaluation evaluateKnown(NearbyKnown.Place place, long timeMillis, SolarSystemObjects fetched,
                                                List<String> objectNames) throws IOException {
        if (fetched == null || fetched.source == null || fetched.source.isEmpty()) {
            String why = fetched == null || fetched.problems.isEmpty() ? "JPL did not answer." : String.join(" ", fetched.problems);
            throw new IOException("The known objects could not be fetched (" + why + "); check again later.");
        }
        var matches = NearbyKnown.near(place, NearbyKnown.at(fetched.bodies, timeMillis));
        List<String> problems = fetched.problems == null ? List.of()
                : fetched.problems.stream().filter(p -> p != null && !p.isBlank()).toList();
        List<String> agreeing = new ArrayList<>();
        List<String> itself = new ArrayList<>();
        for (var m : matches) {
            if (!m.motionAgrees() && m.motionCompared()) continue;
            String named = named(m.name(), m.offsetArcsec(), m.motionCompared());
            if (objectNames != null && objectNames.stream().anyMatch(n -> sameName(n, m.name()))) {
                itself.add(named);
            } else {
                agreeing.add(named);
            }
        }
        return new KnownEvaluation(problems.isEmpty(), List.copyOf(agreeing), List.copyOf(itself), List.copyOf(problems), matches);
    }

    /** Resolves the observer for a recovered session's known-object check: FITS header site, else saved site, else config. */
    public static SolarSystemQuery.Observer observerForSession(FitsFileInformation[] files, ObservingSite savedSite,
                                                               AppConfig config) throws IOException {
        ObservingSite headerSite = ObservingSite.fromHeaders(files, config == null ? null : config.siteAltitude);
        if (headerSite != null) {
            return new SolarSystemQuery.Observer(null, headerSite, "site from the FITS header");
        }
        if (savedSite != null) {
            return new SolarSystemQuery.Observer(null, savedSite, "site saved with the recovery");
        }
        try {
            return SolarSystemQuery.observer(files, config);
        } catch (IllegalArgumentException noSite) {
            throw new IOException(noSite.getMessage());
        }
    }

    private RecoveryReport() { }

    /**
     * Writes a confirmed recovery beside the session's frames and gives its folder.
     *
     * @param framesFolder the session's prepared frames
     * @param path         where the orbit falls in the session: its frames, plate solution and frames on the path
     * @param object       the object recovered, as the user knows it (its report and identifier)
     * @param result       the targeted search's result; it must be {@value TargetedSearch#FOUND}
     * @param measured     the sub-stack measurements along the motion found
     * @param now          when it is written
     */
    public static File write(File framesFolder, TargetedSearch.SessionPath path, String object, TargetedSearch.Result result,
                             List<SubStack> measured, Instant now) throws IOException {
        if (!TargetedSearch.FOUND.equals(result.verdict())) throw new IllegalArgumentException("Only a found recovery is kept.");
        FitsFileInformation[] files = path.files();
        NearbyKnown.Place sky = place(path, result);
        File folder = new File(framesFolder, PREFIX + STAMP.format(now));
        for (int k = 2; folder.exists(); k++) folder = new File(framesFolder, PREFIX + STAMP.format(now) + "_" + k);
        if (!folder.mkdirs()) throw new IOException("The folder " + folder + " cannot be made.");

        List<Map<String, Object>> frames = new ArrayList<>();
        for (FitsFileInformation f : files) {
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("fileName", f.getFileName());
            frame.put("width", f.getSizeWidth());
            frame.put("height", f.getSizeHeight());
            frame.put("timestampMillis", f.getObservationTimestamp());
            frame.put("exposureMillis", f.getExposureDurationMillis());
            frames.add(frame);
        }
        List<SubStack> clear = measured.stream().filter(m -> m.centroid() && m.snr() >= EXPORT_SNR).toList();
        List<Map<String, Object>> positions = new ArrayList<>();
        if (clear.size() >= EXPORT_SUB_STACKS) {
            for (SubStack m : clear) {
                positions.add(position(number(files, m.frame()), m.x(), m.y(), m.starWidth(), m.snr(),
                        m.frames(), m.midpointMillis(), m.exposureMillis()));
            }
        } else {
            // The whole stack's place at the middle frame, its error widened by the search's whole-pixel rounding.
            double[] at = result.at(result.framesOnPath() / 2);
            double width = result.starWidthPixels();
            double sigma = Math.hypot(width / (2.3548 * result.snr()), WHOLE_STACK_EXTRA_PIXELS);
            positions.add(position(result.centre().number(), at[0], at[1], width, width / (2.3548 * sigma), 1, 0L, 0L));
        }
        Map<String, Object> finding = new LinkedHashMap<>();
        finding.put("id", OBJECT_ID);
        finding.put("positions", positions);

        Map<String, Object> recovery = new LinkedHashMap<>();
        recovery.put("object", object);
        recovery.put("confirmedUtc", now.toString());
        recovery.put("verdict", result.verdict());
        recovery.put("snr", round(result.snr()));
        recovery.put("controlSnr", result.controlSnr().stream().map(RecoveryReport::round).toList());
        recovery.put("controls", result.controls());
        recovery.put("offsetArcsec", round(result.offsetArcsec()));
        recovery.put("searchArea", Map.of("semiMajorArcsec", round(result.area().semiMajorArcsec()),
                "semiMinorArcsec", round(result.area().semiMinorArcsec()), "paDegrees", round(result.area().paDegrees())));
        recovery.put("motions", result.motions());
        recovery.put("places", result.offsets());
        if (result.beyondLimit()) recovery.put("beyondSearchLimit", true);
        if (sky != null) {
            Map<String, Object> at = new LinkedHashMap<>();
            at.put("timeMillis", path.frames().get(result.framesOnPath() / 2).time().toEpochMilli());
            at.put("raDegrees", sky.ra());
            at.put("decDegrees", sky.dec());
            if (sky.motionKnown()) {
                at.put("raRateArcsecPerHour", round(sky.raRateArcsecPerHour()));
                at.put("decRateArcsecPerHour", round(sky.decRateArcsecPerHour()));
            }
            recovery.put("place", at);
        }
        if (path.site() != null) {
            Map<String, Object> site = new LinkedHashMap<>();
            site.put("latitudeDeg", path.site().latitudeDeg());
            site.put("longitudeDeg", path.site().longitudeDeg());
            site.put("altitudeMeters", path.site().altitudeMeters());
            if (path.site().source() != null) site.put("source", path.site().source());
            recovery.put("site", site);
        }
        recovery.put("subStacks", measured.stream().map(m -> {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("frame", m.frame());
            s.put("x", round(m.x()));
            s.put("y", round(m.y()));
            s.put("centroid", m.centroid());
            s.put("snr", round(m.snr()));
            if (m.frames() > 1) s.put("frames", m.frames());
            if (m.midpointMillis() > 0L) s.put("midpointMillis", m.midpointMillis());
            if (m.exposureMillis() > 0L) s.put("exposureMillis", m.exposureMillis());
            return s;
        }).toList());
        recovery.put("clearSubStacks", clear.size());
        recovery.put("knownObjectsChecked", false);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("recovery", recovery);
        data.put("inputFrames", frames);
        data.put("findings", List.of(finding));
        Files.writeString(new File(folder, FILE).toPath(), GSON.toJson(data), StandardCharsets.UTF_8);
        return folder;
    }

    /**
     * The find on the sky in the middle frame on the path, with its rates from the first and last frames' places (NaN
     * when those give none); null when the plate solution gives no answer.
     */
    static NearbyKnown.Place place(TargetedSearch.SessionPath path, TargetedSearch.Result result) {
        int n = result.framesOnPath(), mid = n / 2;
        if (path.wcs() == null || n == 0) return null;
        double[] at = result.at(mid), first = result.at(0), last = result.at(n - 1);
        var here = path.wcs().pixelToSky(at[0], at[1]);
        if (here == null) return null;
        double hours = (path.frames().get(n - 1).time().toEpochMilli() - path.frames().getFirst().time().toEpochMilli()) / 3_600_000.0;
        double raRate = Double.NaN, decRate = Double.NaN;
        var a = path.wcs().pixelToSky(first[0], first[1]);
        var b = path.wcs().pixelToSky(last[0], last[1]);
        if (hours > 0 && a != null && b != null) {
            double dRa = b.getRaDegrees() - a.getRaDegrees();
            if (dRa > 180) dRa -= 360;
            if (dRa < -180) dRa += 360;
            raRate = dRa * Math.cos(Math.toRadians(here.getDecDegrees())) * 3600 / hours;
            decRate = (b.getDecDegrees() - a.getDecDegrees()) * 3600 / hours;
        }
        return new NearbyKnown.Place(here.getRaDegrees(), here.getDecDegrees(), raRate, decRate);
    }

    /** What to ask about the known objects near a kept find: the session's question, the find's place and its time. */
    public record KnownCheck(SolarSystemQuery query, NearbyKnown.Place place, long timeMillis) { }

    /**
     * The question about the known objects near a kept find, over the session's field and span, without a magnitude
     * limit, as Identify all asks it.
     *
     * @throws IOException when the report has no place or the frames cannot be read
     */
    public static KnownCheck knownCheck(File reportFolder, SolarSystemQuery.Observer observer) throws IOException {
        Found found = found(reportFolder);
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(reportFolder.getAbsoluteFile().getParentFile(), null)) {
            files = importer.readHeaders();
        } catch (Exception unreadable) {
            throw new IOException("The session's frames cannot be read: " + unreadable.getMessage(), unreadable);
        }
        var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
        long[] span = SolarSystemQuery.observingSpan(files);
        if (resolved == null || span == null) throw new IOException("The session's frames have no plate solution or no times.");
        var query = new SolarSystemQuery(resolved.getTransformer(), files[0].getSizeWidth(), files[0].getSizeHeight(), span[0], span[1],
                Double.POSITIVE_INFINITY, observer);
        return new KnownCheck(query, found.place(), found.timeMillis());
    }

    /** Where and when a kept find lies on the sky, with its motion there. */
    private record Found(NearbyKnown.Place place, long timeMillis) { }

    /** The find's place as the report records it. */
    private static Found found(File reportFolder) throws IOException {
        JsonObject recovery = recovery(reportFolder);
        if (recovery == null) throw new IOException(reportFolder.getName() + " is not a recovery report.");
        JsonObject at = recovery.has("place") && recovery.get("place").isJsonObject() ? recovery.getAsJsonObject("place") : null;
        if (at == null) throw new IOException("The recovery has no place on the sky to look around.");
        double raRate = at.has("raRateArcsecPerHour") ? at.get("raRateArcsecPerHour").getAsDouble() : Double.NaN;
        double decRate = at.has("decRateArcsecPerHour") ? at.get("decRateArcsecPerHour").getAsDouble() : Double.NaN;
        return new Found(new NearbyKnown.Place(at.get("raDegrees").getAsDouble(), at.get("decDegrees").getAsDouble(), raRate, decRate),
                at.get("timeMillis").getAsLong());
    }

    /**
     * Looks a kept find up in a copy of the MPC's Isolated Tracklet File, with the motion the report records, and records
     * the answer beside its known-object check. Takes a few seconds. Gives the report's state afterwards.
     *
     * @param progress told the lines read so far; may be null
     * @throws IOException when the report has no place, or the copy cannot be read
     * @throws InterruptedException when the thread is interrupted
     */
    public static Info checkItf(File reportFolder, Path itfFile, Instant now, LongConsumer progress)
            throws IOException, InterruptedException {
        var query = itfQuery(OBJECT_ID, reportFolder);
        return recordItf(reportFolder, ItfPlaceCheck.run(itfFile, List.of(query), now, progress).get(OBJECT_ID));
    }

    /** A kept find as the ITF search takes it; {@code id} names it in the answer. */
    public static MpcItfCatalog.FindingQuery itfQuery(String id, File reportFolder) throws IOException {
        Found found = found(reportFolder);
        return ItfPlaceCheck.query(id, found.place(), found.timeMillis());
    }

    /** Records a kept find's check against the Isolated Tracklet File and gives the report's state afterwards. */
    public static Info recordItf(File reportFolder, ItfPlaceCheck check) throws IOException {
        File file = new File(reportFolder, FILE);
        JsonObject data = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
        data.getAsJsonObject("recovery").add("itf", GSON.toJsonTree(check));
        Files.writeString(file.toPath(), GSON.toJson(data), StandardCharsets.UTF_8);
        return load(reportFolder);
    }

    /**
     * Records what the known-object services answered: the known objects within {@value NearbyKnown#RADIUS_ARCSEC}″ of
     * the find, whether each moves as it does and whether it is the object itself ({@code objectNames}, its
     * identifications), and that the check was made. Gives the report's state afterwards.
     *
     * @throws IOException when the services did not answer (nothing is recorded) or the report cannot be written
     */
    public static Info recordKnown(File reportFolder, KnownCheck check, SolarSystemObjects fetched, List<String> objectNames,
                                   Instant now) throws IOException {
        KnownEvaluation eval = evaluateKnown(check.place(), check.timeMillis(), fetched, objectNames);
        File file = new File(reportFolder, FILE);
        JsonObject data = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject recovery = data.getAsJsonObject("recovery");
        recovery.addProperty("knownObjectsChecked", eval.complete());
        recovery.addProperty("knownCheckedUtc", now.toString());
        if (eval.complete()) {
            recovery.remove("knownProblems");
        } else {
            JsonArray problemArray = new JsonArray();
            for (String p : eval.knownProblems()) problemArray.add(p);
            recovery.add("knownProblems", problemArray);
        }
        JsonArray near = new JsonArray();
        for (var m : eval.matches()) {
            JsonObject k = new JsonObject();
            k.addProperty("name", m.name());
            k.addProperty("offsetArcsec", round(m.offsetArcsec()));
            if (m.magnitude() != null) k.addProperty("magnitude", m.magnitude());
            k.addProperty("motionAgrees", m.motionAgrees());
            if (!m.motionCompared()) k.addProperty("motionCompared", false);
            if (objectNames != null && objectNames.stream().anyMatch(n -> sameName(n, m.name()))) k.addProperty("isObject", true);
            near.add(k);
        }
        recovery.add("knownNearby", near);
        Files.writeString(file.toPath(), GSON.toJson(data), StandardCharsets.UTF_8);
        return load(reportFolder);
    }

    /**
     * Asks JPL and SkyBoT about the known objects near a kept find, without a magnitude limit, and records the answer
     * ({@link #recordKnown}). Takes from seconds to a minute or two.
     *
     * @throws IOException when the question cannot be asked or was not answered
     * @throws InterruptedException when the thread is interrupted
     */
    public static Info checkKnown(File reportFolder, AppConfig config, List<String> objectNames, SolarSystemClient.Progress progress)
            throws IOException, InterruptedException {
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(reportFolder.getAbsoluteFile().getParentFile(), null)) {
            files = importer.readHeaders();
        } catch (Exception unreadable) {
            throw new IOException("The session's frames cannot be read: " + unreadable.getMessage(), unreadable);
        }
        SolarSystemQuery.Observer observer = observerForSession(files, savedSite(reportFolder), config);
        KnownCheck check = knownCheck(reportFolder, observer);
        var fetched = new SolarSystemClient().fetchNear(check.query(), List.<double[]>of(new double[]{check.place().ra(), check.place().dec()}),
                NearbyKnown.RADIUS_ARCSEC, progress);
        return recordKnown(reportFolder, check, fetched, objectNames, Instant.now());
    }

    /**
     * The names of the objects a recovery report is linked to (their identifications, later ones included), for
     * {@link #checkKnown}; empty when it is not linked or those reports cannot be read.
     */
    public static List<String> linkedNames(File recoveryFolder) {
        var names = new ArrayList<String>();
        for (var link : NightLinks.load(recoveryFolder)) {
            File other = NightLinks.resolve(recoveryFolder, link.report);
            try {
                var report = ReportedObjects.load(other);
                var later = LaterIdentifications.load(other);
                var objects = later.isEmpty() ? report.objects() : LaterIdentifications.apply(report.objects(), later);
                for (var o : objects) if (o.id().equals(link.otherObject) && o.names() != null) names.addAll(o.names());
            } catch (IOException | RuntimeException unreadable) {
                // A linked report that cannot be read names nothing.
            }
        }
        return names;
    }

    /** Whether two names of an object agree: the same once brackets, spaces and case are set aside, or one within the other. */
    static boolean sameName(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.replaceAll("[()\\s]", "").toLowerCase(java.util.Locale.ROOT);
        String y = b.replaceAll("[()\\s]", "").toLowerCase(java.util.Locale.ROOT);
        if (x.length() < 4 || y.length() < 4) return x.equals(y);
        return x.contains(y) || y.contains(x);
    }

    /** The known objects near a kept find, worded for the user: none, or each with its distance and whether it moves alike. */
    public static String knownWords(Info info) {
        if (info == null) return "The known objects near the find have not been checked.";
        return knownWords(info.knownObjectsChecked(), info.agreeingKnown(), info.itself(), info.knownProblems());
    }

    /** Shared wording for a recovery visit's known-object check status. */
    public static String knownWords(boolean knownObjectsChecked, List<String> agreeingKnown, List<String> itself,
                                    List<String> knownProblems) {
        if (knownProblems != null && !knownProblems.isEmpty()) {
            return "The known-object check was incomplete (" + String.join("; ", knownProblems)
                    + "): check again before exporting.";
        }
        if (!knownObjectsChecked) return "The known objects near the find have not been checked.";
        String own = itself == null || itself.isEmpty() ? "" : "The find is where " + String.join("; ", itself)
                + " is predicted, as the object is identified. ";
        if (agreeingKnown == null || agreeingKnown.isEmpty()) {
            return own + "No other known object within " + (int) NearbyKnown.RADIUS_ARCSEC + "″ of the find moves as it does.";
        }
        return (motionsCompared(agreeingKnown) ? "Known objects near the find that move as it does: " : "Known objects near the find: ")
                + String.join("; ", agreeingKnown)
                + ". The find may be one of them; it is not exported.";
    }

    /** Returns the observing site persisted with a recovery report, or null when absent or not a recovery report. */
    public static ObservingSite savedSite(File reportFolder) {
        JsonObject r = recovery(reportFolder);
        if (r == null || !r.has("site") || !r.get("site").isJsonObject()) return null;
        try {
            JsonObject s = r.getAsJsonObject("site");
            double lat = s.get("latitudeDeg").getAsDouble();
            double lon = s.get("longitudeDeg").getAsDouble();
            double alt = s.has("altitudeMeters") && s.get("altitudeMeters").isJsonPrimitive()
                    ? s.get("altitudeMeters").getAsDouble() : 0.0;
            String source = s.has("source") && s.get("source").isJsonPrimitive()
                    ? s.get("source").getAsString() : "Recovery report";
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || !Double.isFinite(alt)) return null;
            return new ObservingSite(lat, lon, alt, source);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private static JsonObject recovery(File reportFolder) {
        try {
            JsonObject data = JsonParser.parseString(Files.readString(new File(reportFolder, FILE).toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
            return data.has("recovery") && data.get("recovery").isJsonObject() ? data.getAsJsonObject("recovery") : null;
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    private static Map<String, Object> position(int frameNumber, double x, double y, double fwhm, double snr,
                                                int stackedFrames, long midpointMillis, long exposureMillis) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("frameNumber", frameNumber);
        p.put("x", x);
        p.put("y", y);
        p.put("fwhm", fwhm);
        p.put("snr", snr);
        if (stackedFrames > 1 && midpointMillis > 0L && exposureMillis > 0L) {
            p.put("stackedFrames", stackedFrames);
            p.put("midpointMillis", midpointMillis);
            p.put("exposureMillis", exposureMillis);
        }
        return p;
    }

    private static int number(FitsFileInformation[] files, String name) throws IOException {
        for (int i = 0; i < files.length; i++) if (files[i].getFileName().equals(name)) return i + 1;
        throw new IOException("The frame " + name + " is not among the session's frames.");
    }

    private static double round(double value) {
        return Math.round(value * 1e4) / 1e4;
    }

    /** What a report folder's recovery says, or null when it is not a recovery report (or cannot be read). */
    public static Info load(File reportFolder) {
        if (reportFolder == null || !new File(reportFolder, FILE).isFile()) return null;
        JsonObject r = recovery(reportFolder);
        if (r == null) return null;
        try {
            List<String> agreeing = new ArrayList<>(), itself = new ArrayList<>();
            if (r.has("knownNearby") && r.get("knownNearby").isJsonArray()) {
                for (JsonElement e : r.getAsJsonArray("knownNearby")) {
                    JsonObject k = e.getAsJsonObject();
                    boolean compared = !k.has("motionCompared") || k.get("motionCompared").getAsBoolean();
                    if (!compared || k.has("motionAgrees") && k.get("motionAgrees").getAsBoolean()) {
                        String named = named(k.get("name").getAsString(), k.get("offsetArcsec").getAsDouble(), compared);
                        if (k.has("isObject") && k.get("isObject").getAsBoolean()) itself.add(named);
                        else agreeing.add(named);
                    }
                }
            }
            List<String> knownProblems = new ArrayList<>();
            if (r.has("knownProblems") && r.get("knownProblems").isJsonArray()) {
                for (JsonElement e : r.getAsJsonArray("knownProblems")) {
                    if (e.isJsonPrimitive()) knownProblems.add(e.getAsString());
                }
            }
            return new Info(r.has("object") ? r.get("object").getAsString() : null, r.get("verdict").getAsString(),
                    r.has("snr") ? r.get("snr").getAsDouble() : Double.NaN, r.has("clearSubStacks") ? r.get("clearSubStacks").getAsInt() : 0,
                    r.has("knownObjectsChecked") && r.get("knownObjectsChecked").getAsBoolean() && knownProblems.isEmpty(),
                    r.has("confirmedUtc") ? r.get("confirmedUtc").getAsString() : null, agreeing, itself, knownProblems,
                    r.has("itf") && r.get("itf").isJsonObject() ? GSON.fromJson(r.get("itf"), ItfPlaceCheck.class) : null);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /** Why a report folder's night cannot be exported: its recovery's reason; null for a detection report or an exportable recovery. */
    public static String exportBlock(File reportFolder) {
        Info info = load(reportFolder);
        return info == null ? null : info.exportBlock();
    }
}
