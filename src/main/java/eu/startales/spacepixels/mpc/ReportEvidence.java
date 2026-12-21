package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.FileFrames;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Evidence of a reported object from its detection reports, as the Asteroids &amp; Comets window holds them: one night per
 * report, the object's positions in that report's frames and the observations chosen for the MPC. It gathers what
 * {@link EvidenceAssembly} builds the pack's evidence from, as the command line gathers it from a workspace's linked
 * objects, so both make the same pack.
 */
public final class ReportEvidence {
    /** The frames used at most for a night's pictures, spread evenly over its path. */
    public static final int MAX_FRAMES = 40;
    /** The star width in pixels when a night records none. */
    static final double DEFAULT_STAR_WIDTH = 3;

    private ReportEvidence() { }

    /**
     * One night of an object: its label, its frames in the report's order, its plate solution (null: no scale bar or
     * compass), the object as the report has it, the observations chosen for the MPC, its observing site (null when
     * unknown), the star width the night's search measured (null when not recorded), and how the object was found.
     */
    public record NightInput(String session, FitsFileInformation[] files, WcsCoordinateTransformer wcs,
                             ReportedObjects.ReportedObject object, List<MpcObservation> chosen, ObservingSite site,
                             Double starWidth, String how) { }

    /** A night's pictures: its description with the three stacks, and its animation steps (null when not made). */
    public record NightPictures(EvidencePictures.Night night, MotionStacks.Steps steps) { }

    /**
     * The object's path for the pictures: its own positions (which are on kept frames only), up to {@code max} spread
     * evenly, each at its frame's mid-exposure time.
     */
    public static List<MotionStacks.Point> path(ReportedObjects.ReportedObject object, FitsFileInformation[] files, int max) {
        List<MotionStacks.Point> points = new ArrayList<>();
        for (ReportedObjects.Position p : spread(sorted(object.positions()), max)) {
            points.add(new MotionStacks.Point(p.x(), p.y(), time(p, files)));
        }
        return points;
    }

    /**
     * A night's pictures, read from its frames: the three stacks and, with {@code steps}, the animation steps.
     *
     * @throws IllegalArgumentException when the object has fewer than three positions in the night's frames
     */
    public static NightPictures pictures(NightInput night, int max, boolean steps) throws Exception {
        List<ReportedObjects.Position> all = sorted(night.object().positions());
        List<ReportedObjects.Position> used = spread(all, max);
        if (used.size() < 3) throw new IllegalArgumentException("the object has fewer than three positions on " + night.session());
        List<MotionStacks.Point> points = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (ReportedObjects.Position p : used) {
            int index = p.frameNumber() - 1;
            if (index < 0 || index >= night.files().length) {
                throw new IllegalArgumentException("frame " + p.frameNumber() + " is not in " + night.session());
            }
            points.add(new MotionStacks.Point(p.x(), p.y(), time(p, night.files())));
            files.add(new File(night.files()[index].getFilePath()));
        }
        double starWidth = starWidth(night);
        var source = new FileFrames(files);
        MotionStacks.Trio trio = MotionStacks.trio(source, points, starWidth);
        MotionStacks.Steps animation = steps ? MotionStacks.steps(source, points, starWidth) : null;
        var first = night.files()[used.getFirst().frameNumber() - 1];
        EvidencePictures.Night facts = NightFacts.of(Instant.ofEpochMilli(time(all.getFirst(), night.files())),
                Instant.ofEpochMilli(time(all.getLast(), night.files())), all.size(), used.size(), first.getFitsHeader(),
                night.wcs(), points, trio);
        return new NightPictures(facts, animation);
    }

    /**
     * One night of an object as the window has it: its report folder (a recovery report for a night found along the
     * orbit), the object's ID there, the observations chosen for the MPC and the night's site.
     */
    public record ReportNight(File report, String objectId, List<MpcObservation> chosen, ObservingSite site) { }

    /**
     * One object's tracklets and matching nights for an evidence pack, together with notes about any linked nights
     * omitted (such as a blocked recovery or another observing site) and any export problems.
     */
    public record PackSelection(List<AdesPsv.Tracklet> tracklets, List<ReportNight> nights,
                                List<String> notes, List<String> problems) { }

    /**
     * Selects the tracklets and matching nights of one object for an evidence pack using the shared {@link LinkedExport}
     * rules: when {@code thisNightOnly} is true (or there are no linked nights), only {@code own} is included;
     * otherwise every exportable linked night — whether the object is known, MPC-designated or unidentified, and
     * whether detected or recovered — is included via {@link LinkedExport#object(List, List)}, so pictures, positions,
     * ADES and orbits all cover the exact same nights.
     */
    public static PackSelection packSelection(String label, LinkedExport.Night own, List<LinkedExport.Night> others,
                                              ObservingSite fallbackSite, boolean thisNightOnly) {
        ObservingSite ownSite = own.night().site() != null ? own.night().site() : fallbackSite;
        if (thisNightOnly || others == null || others.isEmpty()) {
            var inFile = LinkedExport.tracklet(label, own, own.chosen(), List.of(), true);
            List<AdesPsv.Tracklet> tracklets = inFile.tracklet() == null ? List.of() : List.of(inFile.tracklet());
            List<ReportNight> included = tracklets.isEmpty() ? List.of()
                    : List.of(new ReportNight(own.night().report().folder(), own.object().id(), List.copyOf(own.chosen()), ownSite));
            return new PackSelection(tracklets, included, List.copyOf(inFile.notes()), List.copyOf(inFile.problems()));
        }
        List<LinkedExport.Night> allNights = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        allNights.add(own);
        labels.add(label);
        for (LinkedExport.Night other : others) {
            if (other == null || other.chosen() == null || other.chosen().isEmpty()) {
                if (other != null) notes.add(label + ": " + other.name() + " is left out of the evidence pack (no exportable positions).");
                continue;
            }
            if (!NightLinks.sameSite(ownSite, other.night().site())) {
                notes.add(label + ": " + other.name() + " is left out of the evidence pack (observed from another site).");
                continue;
            }
            if (other.night().lacksMeasurements(other.object())) {
                notes.add(label + ": " + other.name() + " is left out of the evidence pack (report has no detection sizes and signal-to-noise).");
                continue;
            }
            boolean allDr3 = other.chosen().stream()
                    .allMatch(o -> AstrometricReduction.GAIA_DR3.equals(o.astCat() == null ? "" : o.astCat().trim()));
            if (!allDr3) {
                notes.add(label + ": " + other.name() + " is left out of the evidence pack (not reduced against Gaia DR3).");
                continue;
            }
            allNights.add(other);
            labels.add(label + " (" + other.name() + ")");
        }
        List<AdesPsv.Tracklet> tracklets = new ArrayList<>();
        for (LinkedExport.Tracklet t : LinkedExport.object(labels, allNights)) {
            notes.addAll(t.notes());
            problems.addAll(t.problems());
            if (t.tracklet() != null) tracklets.add(t.tracklet());
        }
        Set<MpcObservation> includedObs = new java.util.HashSet<>();
        for (AdesPsv.Tracklet t : tracklets) includedObs.addAll(t.observations());
        List<ReportNight> includedNights = new ArrayList<>();
        for (LinkedExport.Night n : allNights) {
            List<MpcObservation> kept = n.chosen().stream().filter(includedObs::contains).toList();
            if (kept.isEmpty()) continue;
            ObservingSite s = n.night().site() != null ? n.night().site() : fallbackSite;
            includedNights.add(new ReportNight(n.night().report().folder(), n.object().id(), List.copyOf(kept), s));
        }
        return new PackSelection(List.copyOf(tracklets), List.copyOf(includedNights), List.copyOf(notes), List.copyOf(problems));
    }

    /**
     * What the evidence of an object is built from ({@link EvidenceAssembly#object}), from its nights' reports: each
     * report's session ({@link EvidenceAssembly#session}) and prepared frames (the folder that holds the report), a
     * recovery report's observations as places found along the orbit and the others' as detections, and the programs
     * and observers of the workspace's {@code mpc_context.json} when the reports lie in a workspace that has one.
     *
     * @param name        the object's name in the pack
     * @param tracklets   its tracklets in the MPC file
     * @param nights      its nights, this night first
     * @param ownNights   its nights' frames with its own positions, for pictures without an orbit
     * @param orbit       its orbit as fitted in the window, or null
     * @param magnitudes  the magnitudes of the observations in the file
     * @param latitude    the site's latitude when the frames do not say
     * @param longitude   the site's longitude, likewise
     * @param altitude    the site's altitude, likewise
     * @param cloudSpread the faint-mover search's cloud limit
     * @throws IOException when the workspace's {@code mpc_context.json} cannot be read
     */
    public static EvidenceAssembly.Input input(String name, List<AdesPsv.Tracklet> tracklets, List<ReportNight> nights,
                                               List<NightInput> ownNights, TargetedSearch.Fitted orbit,
                                               Map<MpcObservation, AdesPsv.Photometry> magnitudes, String latitude,
                                               String longitude, String altitude, double cloudSpread) throws IOException {
        MpcContextFile context = nights.isEmpty() ? null : MpcContextFile.find(nights.getFirst().report());
        Map<Long, String> sessionAt = new HashMap<>();
        List<OrbitDetermination.SitedObservation> detections = new ArrayList<>();
        Set<String> detected = new TreeSet<>();
        List<EvidenceAssembly.Place> places = new ArrayList<>();
        Map<String, File> prepared = new LinkedHashMap<>();
        Map<String, EvidenceAssembly.Observers> observers = new LinkedHashMap<>();
        Map<MpcObservation, EvidenceAssembly.ObservationSource> sources = new HashMap<>();
        for (ReportNight night : nights) {
            String session = EvidenceAssembly.session(night.report());
            prepared.putIfAbsent(session, night.report().getAbsoluteFile().getParentFile());
            var group = context == null ? null : context.group(session);
            if (group != null) observers.putIfAbsent(session, new EvidenceAssembly.Observers(group.program, String.join(", ", group.names)));
            boolean found = RecoveryReport.load(night.report()) != null;
            if (!found) detected.add(session);
            for (MpcObservation o : night.chosen()) {
                sessionAt.put(o.midpointMillis(), session);
                var sited = new OrbitDetermination.SitedObservation(o, night.site());
                if (found) places.add(new EvidenceAssembly.Place(session, sited)); else detections.add(sited);
            }
            addReportSources(night, sources);
        }
        detections.sort(Comparator.comparingLong(o -> o.observation().midpointMillis()));
        Map<MpcObservation, String> sessionOf = new HashMap<>();
        for (AdesPsv.Tracklet t : tracklets) {
            for (MpcObservation o : t.observations()) {
                String session = sessionAt.get(o.midpointMillis());
                if (session != null) sessionOf.put(o, session);
            }
        }
        return new EvidenceAssembly.Input(name, tracklets, sessionOf, detections, detected, places, prepared, observers, magnitudes,
                latitude, longitude, altitude, cloudSpread, MAX_FRAMES, orbit, ownNights, sources);
    }

    /** Loads per-position provenance (own S/N, sub-stack frame count, kept path frames) for a report night when available. */
    private static void addReportSources(ReportNight night, Map<MpcObservation, EvidenceAssembly.ObservationSource> out) {
        if (night.report() == null || night.chosen() == null || night.chosen().isEmpty()) return;
        File data = new File(night.report(), "report-data.json");
        if (!data.isFile()) return;
        try {
            ReportedObjects.Report rep = ReportedObjects.load(night.report());
            ReportedObjects.ReportedObject obj = rep.objects().stream()
                    .filter(o -> o.id().equals(night.objectId())).findFirst().orElse(null);
            if (obj == null) return;
            SavedMeasurements.Entry saved = SavedMeasurements.load(night.report()).get(obj.id());
            List<SavedMeasurements.SavedSubStack> subStacks = obj.measured() || saved == null || saved.subStacks == null
                    ? List.of() : saved.subStacks;
            out.putAll(EvidenceAssembly.sourcesForReport(obj, night.chosen(), subStacks));
        } catch (IOException | RuntimeException ignored) {
            // Minimal or legacy report folders without full report-data.json simply omit provenance.
        }
    }

    /**
     * The known-object checks of an object's nights in its pack ({@link EvidenceAssembly#knownObjectChecks}): each
     * detection report's identification and Isolated Tracklet File checks, and each recovery report's check of the known
     * objects near the find.
     */
    public static List<String> knownObjectChecks(String name, EvidencePack.ObjectEvidence evidence, List<ReportNight> nights) {
        List<EvidenceAssembly.DetectedCheck> detected = new ArrayList<>();
        List<EvidenceAssembly.FoundCheck> found = new ArrayList<>();
        for (ReportNight night : nights) {
            String session = EvidenceAssembly.session(night.report());
            RecoveryReport.Info recovery = RecoveryReport.load(night.report());
            if (recovery == null) detected.add(new EvidenceAssembly.DetectedCheck(session, night.report(), night.objectId()));
            else found.add(new EvidenceAssembly.FoundCheck(session, recovery.knownObjectsChecked(), null, recovery.agreeingKnown(),
                    recovery.knownProblems(), recovery.itf()));
        }
        return EvidenceAssembly.knownObjectChecks(name, evidence, detected, found);
    }

    /** The night's star width: the median of the object's measured widths, else the recorded one, else 3 pixels. */
    static double starWidth(NightInput night) {
        List<Double> widths = night.object().positions().stream().map(ReportedObjects.Position::fwhm)
                .filter(Objects::nonNull).filter(w -> w > 0 && Double.isFinite(w)).sorted().toList();
        if (!widths.isEmpty()) return widths.get(widths.size() / 2);
        return night.starWidth() != null && night.starWidth() > 0 ? night.starWidth() : DEFAULT_STAR_WIDTH;
    }

    private static long time(ReportedObjects.Position p, FitsFileInformation[] files) {
        if (p.midpointMillis() != null) return p.midpointMillis();
        int index = p.frameNumber() - 1;
        FitsFileInformation file = index >= 0 && index < files.length ? files[index] : null;
        long start = file == null ? 0 : file.getObservationTimestamp();
        return start > 0 ? start + Math.max(0, file.getExposureDurationMillis()) / 2 : index;
    }

    private static List<ReportedObjects.Position> sorted(List<ReportedObjects.Position> positions) {
        List<ReportedObjects.Position> out = new ArrayList<>(positions);
        out.sort(Comparator.comparingInt(ReportedObjects.Position::frameNumber));
        // one position per frame
        List<ReportedObjects.Position> unique = new ArrayList<>();
        for (var p : out) if (unique.isEmpty() || unique.getLast().frameNumber() != p.frameNumber()) unique.add(p);
        return unique;
    }

    private static <T> List<T> spread(List<T> items, int max) {
        if (items.size() <= max) return items;
        List<T> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(items.get((int) Math.round(i * (items.size() - 1) / (double) (max - 1))));
        return out;
    }
}
