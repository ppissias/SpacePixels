/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.util.SkyMath;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * Objects of other nights that the user says are the same object, kept beside each report as {@value #FILE_NAME}. A
 * link is written into both report folders, so either night shows it; the nights of a third report linked to either
 * are found by following the links. The reports themselves are not changed.
 * <p>
 * A linked night is read from its own report folder: its frames' headers in the session folder above it, their plate
 * solution and the session's Gaia plate correction give its positions, exactly as when that session is open.
 */
public final class NightLinks {
    /** The file in the report folder. */
    public static final String FILE_NAME = "linked_nights.json";
    /** The most nights followed from one object, this one included. */
    static final int MAX_NIGHTS = 20;

    /** One link of an object of this report to an object of another report. */
    public static final class Link {
        /** The object of this report. */
        public String object;
        /** The other report folder: relative to this one, with forward slashes, or absolute on another drive. */
        public String report;
        /** The object of the other report. */
        public String otherObject;
        /** The start of the other session's first exposure, UTC epoch milliseconds, to name it when it is missing. */
        public long otherSessionStartMillis;
        /** When the link was made, UTC, ISO 8601. */
        public String linkedAtUtc;
    }

    /** Another night of an object: its report folder and the object's identifier there. */
    public record Ref(File folder, String objectId) { }

    /** The other nights of an object, nearest link first, and the linked report folders that are not where the links say. */
    public record Linked(List<Ref> nights, List<String> missing) { }

    /**
     * A report opened for its positions: its objects (with later identifications), their reduction, observing site,
     * and any saved faint-mover sub-stack measurements beside the report.
     */
    public record Night(ReportedObjects.Report report, AstrometricReduction.Result reduction, ObservingSite site,
                        java.util.Map<String, SavedMeasurements.Entry> savedMeasurements) {
        /** Convenience constructor without saved faint-mover sub-stack measurements. */
        public Night(ReportedObjects.Report report, AstrometricReduction.Result reduction, ObservingSite site) {
            this(report, reduction, site, java.util.Map.of());
        }

        /** The object of that identifier, or null. */
        public ReportedObjects.ReportedObject object(String id) {
            return report.objects().stream().filter(o -> o.id().equals(id)).findFirst().orElse(null);
        }

        /**
         * An object's measured positions as observations, in time order: reduced frame detections for tracks, or
         * saved sub-stack observations for faint movers when measured.
         */
        public List<MpcObservation> observations(ReportedObjects.ReportedObject object) {
            if (object == null) return List.of();
            if (object.measured()) {
                return reduction.reduction() == null ? List.of() : reduction.reduction().reducePositions(object.positions());
            }
            if (savedMeasurements == null) return List.of();
            SavedMeasurements.Entry saved = savedMeasurements.get(object.id());
            return saved == null ? List.of() : saved.restoredSubStackObservations();
        }

        /** Whether the object's positions lack the detection sizes and signal-to-noise an export needs. */
        public boolean lacksMeasurements(ReportedObjects.ReportedObject object) {
            return object != null && object.measured() && object.positions().stream().anyMatch(p -> p.fwhm() == null || p.snr() == null);
        }

        /** The object's own tracklet ID in its report. */
        public String trkSub(ReportedObjects.ReportedObject object) {
            return AdesPsv.trkSub(report.sessionStartMillis(), Math.max(0, report.objects().indexOf(object)));
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private NightLinks() { }

    /** The links saved beside a report; empty when there is no file or it cannot be read. */
    public static List<Link> load(File reportFolder) {
        try {
            return readLinks(reportFolder, false);
        } catch (IOException unreadable) {
            return new ArrayList<>();
        }
    }

    /** Reads links for a mutation, where an unreadable file must stop the edit. */
    private static List<Link> readLinks(File reportFolder, boolean strict) throws IOException {
        File file = new File(reportFolder, FILE_NAME);
        var links = new ArrayList<Link>();
        if (!Files.exists(file.toPath())) return links;
        try {
            Link[] read = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), Link[].class);
            if (read == null) {
                if (strict) throw new IOException("Empty link file in " + reportFolder.getName());
                return links;
            }
            for (Link link : read) {
                if (link == null || link.object == null || link.report == null || link.otherObject == null) {
                    if (strict) throw new IOException("Invalid link in " + reportFolder.getName());
                    continue;
                }
                links.add(link);
            }
        } catch (JsonParseException unreadable) {
            throw new IOException("Cannot read links in " + reportFolder.getName(), unreadable);
        }
        return links;
    }

    /** Saves the links, replacing the file in one step; removes the file when there are none. */
    public static void save(File reportFolder, List<Link> links) throws IOException {
        File file = new File(reportFolder, FILE_NAME);
        if (links.isEmpty()) {
            Files.deleteIfExists(file.toPath());
            return;
        }
        StagedFile.write(file, partial -> Files.writeString(partial, GSON.toJson(links.toArray(new Link[0])), StandardCharsets.UTF_8));
    }

    /**
     * Links an object of one report to an object of another, in both report folders. An earlier link of either object
     * to the other report is replaced: an object is one object on each night.
     */
    public static synchronized void link(Night one, String oneObject, Night other, String otherObject) throws IOException {
        File a = one.report().folder(), b = other.report().folder();
        if (same(a, b)) throw new IOException("Both objects are in the same report.");
        String time = Instant.now().toString();
        var savedA = readLinks(a, true);
        var savedB = readLinks(b, true);
        var linksA = new ArrayList<>(savedA);
        linksA.removeIf(l -> l.object.equals(oneObject) && same(resolve(a, l.report), b));
        linksA.add(link(oneObject, path(a, b), otherObject, other.report().sessionStartMillis(), time));
        var linksB = new ArrayList<>(savedB);
        linksB.removeIf(l -> l.object.equals(otherObject) && same(resolve(b, l.report), a));
        linksB.add(link(otherObject, path(b, a), oneObject, one.report().sessionStartMillis(), time));
        replaceGroup(Map.of(a, savedA, b, savedB), Map.of(a, linksA, b, linksB));
    }

    /** Removes every link of an object, here and the matching link in each other report that is still where it was. */
    public static synchronized void unlink(File reportFolder, String object) throws IOException {
        var links = load(reportFolder);
        for (Link link : links) {
            if (!link.object.equals(object)) continue;
            File other = resolve(reportFolder, link.report);
            if (!other.isDirectory()) continue;
            var back = load(other);
            if (back.removeIf(l -> l.object.equals(link.otherObject) && same(resolve(other, l.report), reportFolder))) save(other, back);
        }
        if (links.removeIf(l -> l.object.equals(object))) save(reportFolder, links);
    }

    /**
     * Removes one exact report/object from a linked group. Where it was a bridge, adds the minimum links needed
     * to retain the remaining visits. On a write failure, restores the link files already written.
     */
    public static synchronized void unlinkVisit(Ref source, Ref removed) throws IOException {
        source = canonical(source);
        removed = canonical(removed);
        if (source.equals(removed)) throw new IOException("Choose another visit to unlink.");
        Map<File, List<Link>> before = new LinkedHashMap<>();
        Map<Ref, Long> group = new LinkedHashMap<>();
        group.put(source, ReportedObjects.load(source.folder()).sessionStartMillis());
        var queue = new ArrayDeque<Ref>();
        queue.add(source);
        while (!queue.isEmpty()) {
            Ref from = queue.removeFirst();
            if (!from.folder().isDirectory()) throw new IOException("Linked report is unavailable: " + from.folder().getName());
            if (!before.containsKey(from.folder())) before.put(from.folder(), readLinks(from.folder(), true));
            else if (group.keySet().stream().anyMatch(visit -> visit.folder().equals(from.folder()) && !visit.equals(from))) {
                throw new IOException("Multiple linked objects in " + from.folder().getName() + " need review before unlinking.");
            }
            for (Link link : before.get(from.folder())) {
                if (!link.object.equals(from.objectId())) continue;
                Ref next = canonical(new Ref(resolve(from.folder(), link.report), link.otherObject));
                if (group.putIfAbsent(next, link.otherSessionStartMillis) == null) queue.add(next);
            }
        }
        if (!group.containsKey(removed)) throw new IOException("The selected visit is no longer linked.");
        Map<File, List<Link>> after = new LinkedHashMap<>();
        for (var entry : before.entrySet()) after.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        for (Ref member : group.keySet()) {
            var links = after.get(member.folder());
            if (member.equals(removed)) {
                links.removeIf(link -> link.object.equals(member.objectId()));
            } else {
                Ref target = removed;
                links.removeIf(link -> link.object.equals(member.objectId()) && link.otherObject.equals(target.objectId())
                        && same(resolve(member.folder(), link.report), target.folder()));
            }
        }
        group.remove(removed);
        Set<Ref> reachable = new HashSet<>();
        follow(source, after, reachable);
        for (var entry : group.entrySet()) {
            Ref visit = entry.getKey();
            if (reachable.contains(visit)) continue;
            String now = Instant.now().toString();
            after.get(source.folder()).add(link(source.objectId(), path(source.folder(), visit.folder()),
                    visit.objectId(), entry.getValue(), now));
            after.get(visit.folder()).add(link(visit.objectId(), path(visit.folder(), source.folder()),
                    source.objectId(), group.get(source), now));
            follow(visit, after, reachable);
        }
        replaceGroup(before, after);
    }

    /** Follows edges through the in-memory files after a proposed edit. */
    private static void follow(Ref root, Map<File, List<Link>> links, Set<Ref> seen) throws IOException {
        var queue = new ArrayDeque<Ref>();
        queue.add(root);
        while (!queue.isEmpty()) {
            Ref from = queue.removeFirst();
            if (!seen.add(from)) continue;
            for (Link link : links.getOrDefault(from.folder(), List.of())) {
                if (link.object.equals(from.objectId())) {
                    queue.add(canonical(new Ref(resolve(from.folder(), link.report), link.otherObject)));
                }
            }
        }
    }

    /** Writes changed link files and restores earlier ones when a later write fails. */
    private static void replaceGroup(Map<File, List<Link>> before, Map<File, List<Link>> after) throws IOException {
        var written = new ArrayList<File>();
        try {
            for (var entry : after.entrySet()) {
                if (entry.getValue().equals(before.get(entry.getKey()))) continue;
                save(entry.getKey(), entry.getValue());
                written.add(entry.getKey());
            }
        } catch (IOException failed) {
            for (File folder : written.reversed()) {
                try {
                    save(folder, before.get(folder));
                } catch (IOException restoreFailed) {
                    failed.addSuppressed(restoreFailed);
                }
            }
            if (failed.getSuppressed().length != 0) throw new IOException("Could not restore every link file after a failed edit.", failed);
            throw failed;
        }
    }

    /** Uses one identity for links written with different relative paths. */
    private static Ref canonical(Ref ref) throws IOException {
        return new Ref(ref.folder().getCanonicalFile(), ref.objectId());
    }

    /**
     * The other nights of an object: its links, then the links of those nights' objects, and so on, each report once,
     * at most {@value #MAX_NIGHTS} nights in all.
     */
    public static Linked linked(File reportFolder, String object) {
        var nights = new ArrayList<Ref>();
        var missing = new ArrayList<String>();
        Set<String> seen = new HashSet<>();
        seen.add(key(reportFolder));
        var queue = new ArrayDeque<Ref>();
        queue.add(new Ref(reportFolder, object));
        while (!queue.isEmpty() && nights.size() < MAX_NIGHTS - 1) {
            Ref from = queue.poll();
            for (Link link : load(from.folder())) {
                if (!link.object.equals(from.objectId())) continue;
                File other = resolve(from.folder(), link.report);
                if (!seen.add(key(other))) continue;
                if (!new File(other, "report-data.json").isFile()) {
                    missing.add(link.report);
                    continue;
                }
                Ref ref = new Ref(other, link.otherObject);
                nights.add(ref);
                queue.add(ref);
                if (nights.size() >= MAX_NIGHTS - 1) break;
            }
        }
        return new Linked(List.copyOf(nights), List.copyOf(missing));
    }

    /**
     * Opens a report folder for its positions: the report (with its later identifications), its frames' headers from
     * the session folder above it, their plate solution and the session's plate correction. The observing site comes
     * from the headers, else from the fallback values as typed in Astrometry Config.
     *
     * @throws IOException when the report or one of its frames cannot be read
     */
    public static Night open(File reportFolder, String fallbackLatitude, String fallbackLongitude, String fallbackAltitude) throws Exception {
        var report = ReportedObjects.load(reportFolder);
        var later = LaterIdentifications.load(reportFolder);
        if (!later.isEmpty()) report = report.withObjects(LaterIdentifications.apply(report.objects(), later));
        File session = reportFolder.getAbsoluteFile().getParentFile();
        File[] frames = new File[report.frames().size()];
        for (int i = 0; i < frames.length; i++) {
            frames[i] = new File(session, report.frames().get(i).fileName());
            if (!frames[i].isFile()) {
                throw new IOException("Frame " + report.frames().get(i).fileName() + " of " + reportFolder.getName()
                        + " is not in " + session + ".");
            }
        }
        FitsInput.Input[] inputs = FitsInput.inspect(frames, null, false);
        FitsFileInformation[] files = new FitsFileInformation[inputs.length];
        for (int i = 0; i < inputs.length; i++) files[i] = inputs[i].information();
        var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
        if (resolved == null && files.length > 0) {
            try (FitsImportService importer = new FitsImportService(session, null)) {
                resolved = WcsSolutionResolver.resolveUncorrected(null, importer.readHeaders());
            }
        }
        var reduction = AstrometricReduction.create(resolved == null ? null : resolved.getTransformer(),
                PlateSolutionCorrection.load(session), files);
        ObservingSite headerSite = ObservingSite.fromHeaders(files, fallbackAltitude);
        ObservingSite savedSite = headerSite == null ? RecoveryReport.savedSite(reportFolder) : null;
        ObservingSite resolvedSite = headerSite != null ? headerSite
                : (savedSite != null ? savedSite : ObservingSite.resolve(files, fallbackLatitude, fallbackLongitude, fallbackAltitude));
        return new Night(report, reduction, resolvedSite,
                java.util.Map.copyOf(SavedMeasurements.load(reportFolder)));
    }

    /**
     * How far, in arcminutes, the other night's middle observation lies from where this night's straight motion leads
     * at that time; null when either night has fewer than two observations. A hint for which object is the same one:
     * over a few days a main-belt asteroid's path bends, so a few arcminutes off is still a good candidate.
     */
    public static Double extrapolationMissArcmin(List<MpcObservation> thisNight, List<MpcObservation> otherNight) {
        if (thisNight.size() < 2 || otherNight.size() < 2) return null;
        MpcObservation first = thisNight.getFirst(), last = thisNight.getLast();
        double hours = (last.midpointMillis() - first.midpointMillis()) / 3_600_000.0;
        if (!(hours > 0)) return null;
        MpcObservation target = otherNight.get(otherNight.size() / 2);
        double cosDec = Math.cos(Math.toRadians((first.decDegrees() + last.decDegrees()) / 2));
        double raRate = SkyMath.normalizeDegrees(last.raDegrees() - first.raDegrees() + 180) - 180;
        double ahead = (target.midpointMillis() - first.midpointMillis()) / 3_600_000.0 / hours;
        double ra = SkyMath.normalizeDegrees(first.raDegrees() + raRate * ahead);
        double dec = first.decDegrees() + (last.decDegrees() - first.decDegrees()) * ahead;
        if (cosDec <= 0 || Math.abs(dec) > 90) return null;
        return SkyMath.separationArcsec(ra, dec, target.raDegrees(), target.decDegrees()) / 60;
    }

    /**
     * Whether two nights were observed from one site, as far as is known: within {@value AdesPsv#STATION_TOLERANCE_KM}
     * km, or either site unknown. One file, and one Find_Orb run here, carries one observatory code.
     */
    public static boolean sameSite(ObservingSite one, ObservingSite other) {
        if (one == null || other == null) return true;
        double lat1 = Math.toRadians(one.latitudeDeg()), lat2 = Math.toRadians(other.latitudeDeg());
        double dLat = lat2 - lat1, dLon = Math.toRadians(other.longitudeDeg() - one.longitudeDeg());
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * 6371 * Math.asin(Math.min(1, Math.sqrt(a))) <= AdesPsv.STATION_TOLERANCE_KM;
    }

    /**
     * Whether two visits draw on a shared exposure. Uses the report's frame times, dimensions and duration;
     * a known different site rules out a match. Filenames also agree when either site is unknown.
     */
    public static boolean sharesExposures(Night a, Night b) {
        if (!sameSite(a.site(), b.site())) return false;
        boolean compareNames = a.site() == null || b.site() == null;
        if (same(a.report().folder().getAbsoluteFile().getParentFile(), b.report().folder().getAbsoluteFile().getParentFile())) {
            compareNames = false;
        }
        Set<Exposure> first = new HashSet<>();
        for (var frame : a.report().frames()) if (frame.timestampMillis() > 0) first.add(Exposure.of(frame, compareNames));
        for (var frame : b.report().frames()) {
            if (frame.timestampMillis() > 0 && first.contains(Exposure.of(frame, compareNames))) return true;
        }
        return false;
    }

    /** Frame provenance used to recognize exposures copied into another report. */
    private record Exposure(long utcMillis, long durationMillis, int width, int height, String name) {
        /** Takes the persisted timing and detector geometry. */
        static Exposure of(ReportedObjects.Frame frame, boolean compareNames) {
            return new Exposure(frame.timestampMillis(), frame.exposureMillis(), frame.width(), frame.height(),
                    compareNames ? frame.fileName() : "");
        }
    }

    /** The observations at the indexes {@link MpcExport#spreadSelection} picks by default, as a linked night contributes them. */
    public static List<MpcObservation> defaultSelection(List<MpcObservation> observations) {
        var picked = new ArrayList<MpcObservation>();
        for (int index : MpcExport.spreadSelection(observations.size(), MpcExport.DEFAULT_SELECTION)) picked.add(observations.get(index));
        return picked;
    }

    /** The path from one report folder to another: relative with forward slashes, or absolute when there is none. */
    static String path(File from, File to) {
        Path a = from.toPath().toAbsolutePath().normalize(), b = to.toPath().toAbsolutePath().normalize();
        try {
            return a.relativize(b).toString().replace(File.separatorChar, '/');
        } catch (IllegalArgumentException otherRoot) {
            return b.toString();
        }
    }

    /** The folder a saved path names, relative to the report folder holding it. */
    public static File resolve(File from, String path) {
        File file = new File(path);
        return (file.isAbsolute() ? file.toPath() : from.toPath().resolve(path)).toAbsolutePath().normalize().toFile();
    }

    private static boolean same(File a, File b) {
        return key(a).equals(key(b));
    }

    private static String key(File folder) {
        String path = folder.toPath().toAbsolutePath().normalize().toString();
        return File.separatorChar == '\\' ? path.toLowerCase(java.util.Locale.ROOT) : path;
    }

    private static Link link(String object, String report, String otherObject, long otherStart, String time) {
        Link link = new Link();
        link.object = object;
        link.report = report;
        link.otherObject = otherObject;
        link.otherSessionStartMillis = otherStart;
        link.linkedAtUtc = time;
        return link;
    }
}
