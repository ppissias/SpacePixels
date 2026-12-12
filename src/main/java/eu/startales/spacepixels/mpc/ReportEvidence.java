package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.FileFrames;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;

import java.io.File;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Evidence of a reported object from its detection reports, as the Asteroids &amp; Comets window holds them: one night per
 * report, the object's positions in that report's frames and the observations chosen for the MPC. The command line
 * builds the same {@link EvidencePack.ObjectEvidence} from a workspace's linked objects.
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
     * The evidence of an object: its nights' pictures, its chosen observations with their offsets from the orbit (none
     * without one), and a note for each night whose pictures could not be made.
     *
     * @param name   the object's name in the pack
     * @param trkSub its tracklet ID or designation, or null
     * @param orbit  its orbit, or null
     * @param nights its nights, this night first
     */
    public static EvidencePack.ObjectEvidence object(String name, String trkSub, FindOrb.Orbit orbit, List<NightInput> nights)
            throws Exception {
        List<EvidencePack.NightEvidence> out = new ArrayList<>();
        List<EvidencePack.Position> positions = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (NightInput night : nights) {
            try {
                NightPictures pictures = pictures(night, MAX_FRAMES, true);
                out.add(new EvidencePack.NightEvidence(night.session(), pictures.night(), pictures.steps(), null, null,
                        night.how(), night.chosen().size(), EvidencePack.motion(sortedObservations(night.chosen()))));
            } catch (IllegalArgumentException | java.io.IOException e) {
                notes.add("No pictures of " + night.session() + ": " + e.getMessage() + ".");
            }
            for (MpcObservation o : night.chosen()) positions.add(EvidencePack.position(o, orbit, night.site(), null, null));
        }
        positions.sort(Comparator.comparing(EvidencePack.Position::time));
        out.sort(Comparator.comparing(n -> n.night().date()));
        EvidencePack.Orbit fitted = orbit == null ? null : new EvidencePack.Orbit(orbit.a(), orbit.e(), orbit.i(),
                orbit.epochIso() == null ? "" : orbit.epochIso().substring(0, Math.min(10, orbit.epochIso().length())),
                orbit.rmsArcsec() == null ? Double.NaN : orbit.rmsArcsec());
        return new EvidencePack.ObjectEvidence(name, trkSub, fitted, out, positions, notes);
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

    private static List<MpcObservation> sortedObservations(List<MpcObservation> observations) {
        List<MpcObservation> out = new ArrayList<>(observations);
        out.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
        return out;
    }

    private static <T> List<T> spread(List<T> items, int max) {
        if (items.size() <= max) return items;
        List<T> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(items.get((int) Math.round(i * (items.size() - 1) / (double) (max - 1))));
        return out;
    }
}
