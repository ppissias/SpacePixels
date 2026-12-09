package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.report.PredictionMatch;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Identifying a report's objects with known asteroids and comets after the report was written: Compare again (the
 * report's rules against the session's current predictions) and Identify all (the predictions of every known object
 * near the objects, without a magnitude limit, then the same comparison, and Possible for an object with a known one
 * nearby whose motion agrees). The Asteroids &amp; Comets window and the command line's {@code identify} both use it;
 * saving the results ({@link LaterIdentifications}, the session's predictions) is left to them.
 */
public final class KnownObjectIdentification {
    private KnownObjectIdentification() { }

    /** An object whose identification changed. */
    public record Changed(ReportedObjects.ReportedObject before, ReportedObjects.ReportedObject after) { }

    /** The objects after a comparison, in their order, and those that changed. */
    public record Comparison(List<ReportedObjects.ReportedObject> objects, List<Changed> changed) { }

    /**
     * Compares every object with {@code predictions} by the report's rules ({@link PredictionMatch}), positions through
     * {@code solution}. With {@code onlyPromoteUnidentified} (partial predictions, as Identify all fetches), Known objects
     * and non-matches stay as they are, so nothing is downgraded. A check for unusual motion stays a check, and a
     * Possible stays Possible, while nothing known agrees. A changed object's note ends with {@code noteSuffix}.
     */
    public static Comparison compare(ReportedObjects.Report report, List<ReportedObjects.ReportedObject> objects,
                                     SolarSystemObjects predictions, WcsCoordinateTransformer solution, String noteSuffix,
                                     boolean onlyPromoteUnidentified) {
        if (onlyPromoteUnidentified && (predictions == null || predictions.bodies == null || predictions.bodies.isEmpty())) {
            return new Comparison(new ArrayList<>(objects), List.of());
        }
        double diagonal = report.frames().isEmpty() ? 0 : Math.hypot(report.frames().getFirst().width(), report.frames().getFirst().height());
        double floor = report.reviewFloorPixels();
        double fwhm = report.faintMoverFwhm() == null ? Double.NaN : report.faintMoverFwhm();
        var replaced = new ArrayList<ReportedObjects.ReportedObject>();
        var changed = new ArrayList<Changed>();
        for (var object : objects) {
            if (onlyPromoteUnidentified && ReportedObjects.KNOWN.equals(object.status())) {
                replaced.add(object);
                continue;
            }
            var points = new ArrayList<PredictionMatch.Point>();
            for (var sample : LightCurve.samples(report, object)) {
                points.add(new PredictionMatch.Point(sample.frameNumber(), sample.midpointMillis(), sample.x(), sample.y()));
            }
            var motion = object.motion();
            var result = object.measured()
                    ? PredictionMatch.track(points, predictions, solution, floor, diagonal)
                    : motion == null ? null : PredictionMatch.faintMover(motion.x(), motion.y(),
                    motion.referenceMillis(), motion.vxPerMinute(), motion.vyPerMinute(), points, predictions, solution, fwhm, diagonal);
            if (result == null
                    || (onlyPromoteUnidentified && ReportedObjects.NO_KNOWN_MATCH.equals(result.status()))
                    || (result.status().equals(object.status()) && result.names().equals(object.names()))) {
                replaced.add(object);
                continue;
            }
            boolean unusual = ReportedObjects.CHECK.equals(object.status()) && object.note() != null
                    && object.note().toLowerCase(Locale.ROOT).contains("unusual");
            String status = ReportedObjects.NO_KNOWN_MATCH.equals(result.status()) && (unusual || ReportedObjects.POSSIBLE.equals(object.status()))
                    ? object.status() : result.status();
            if (status.equals(object.status()) && (ReportedObjects.POSSIBLE.equals(status) || result.names().equals(object.names()))) {
                replaced.add(object);
                continue;
            }
            var updated = new ReportedObjects.ReportedObject(object.id(), object.kind(), status, result.names(),
                    result.note() + noteSuffix,
                    object.positions(), object.speedArcsecPerHour(), object.positionAngleDegrees(), object.motion(), object.score());
            replaced.add(updated);
            changed.add(new Changed(object, updated));
        }
        return new Comparison(replaced, changed);
    }

    /** What Identify all asks: the query (no magnitude limit), each object's place at the middle of the span, and that time. */
    public record Search(SolarSystemQuery query, Map<String, NearbyKnown.Place> places, long epochMillis) {
        /** The places as {RA, Dec} in degrees, for {@link eu.startales.spacepixels.solarsystem.SolarSystemClient#fetchNear}. */
        public List<double[]> around() {
            return places.values().stream().map(p -> new double[]{p.ra(), p.dec()}).toList();
        }
    }

    /**
     * The Identify all question for the report's objects: the field of {@code header} (the frames' own solution) over the
     * report's frame times, without a magnitude limit, and each object's place at the middle of the span through
     * {@code solution}.
     *
     * @throws IllegalStateException with a message for the user when there is nothing to ask: no plate solution, no
     *                               frame times, or no object with a place on the sky
     */
    public static Search search(ReportedObjects.Report report, List<ReportedObjects.ReportedObject> objects,
                                WcsCoordinateTransformer header, WcsCoordinateTransformer solution, SolarSystemQuery.Observer observer) {
        if (header == null || report.frames().isEmpty()) throw new IllegalStateException("The frames have no plate solution to search around.");
        long first = report.frames().stream().mapToLong(ReportedObjects.Frame::timestampMillis).filter(t -> t > 0).min().orElse(0);
        long last = report.frames().stream().filter(f -> f.timestampMillis() > 0)
                .mapToLong(f -> f.timestampMillis() + Math.max(0, f.exposureMillis())).max().orElse(0);
        if (first <= 0) throw new IllegalStateException("The frames have no times to search at.");
        // The fetch's field search is at the middle of the span: the objects' places are taken there too.
        long epoch = first + (Math.max(first, last) - first) / 2;
        var query = new SolarSystemQuery(header, report.frames().getFirst().width(), report.frames().getFirst().height(),
                first, Math.max(first, last), Double.POSITIVE_INFINITY, observer);
        var places = new LinkedHashMap<String, NearbyKnown.Place>();
        for (var object : objects) {
            var place = NearbyKnown.place(LightCurve.samples(report, object), object.motion(), epoch, solution);
            if (place != null) places.put(object.id(), place);
        }
        if (places.isEmpty()) throw new IllegalStateException("No object has a place on the sky to search around.");
        return new Search(query, places, epoch);
    }

    /**
     * What Identify all found and did: the predictions used (the session's with the fetched objects added, or the
     * fetched ones alone without saved predictions; {@code merged} says which) and how many were added, the comparison,
     * the objects afterwards (with Possible marked), the objects marked Possible, the known objects near each object,
     * and how many objects have no known object within the radius.
     */
    public record Outcome(SolarSystemObjects used, boolean merged, int added, Comparison confirmed,
                          List<ReportedObjects.ReportedObject> objects, List<ReportedObjects.ReportedObject> possible,
                          Map<String, List<NearbyKnown.Match>> nearby, int withoutNearby) { }

    /**
     * Applies what Identify all fetched (whose field search answered): adds the objects to {@code saved} when there
     * are saved predictions, compares every object as the report does (only promoting, without saved predictions),
     * and marks Possible the unconfirmed objects with a known object within {@value NearbyKnown#RADIUS_ARCSEC}″ and
     * agreeing motion. {@code date} (UTC, yyyy-MM-dd) names the search in the notes.
     */
    public static Outcome apply(ReportedObjects.Report report, List<ReportedObjects.ReportedObject> objects,
                                SolarSystemObjects saved, SolarSystemObjects fetched, Search search,
                                WcsCoordinateTransformer solution, String date) {
        boolean merged = saved != null && saved.bodies != null;
        var used = merged ? saved.withAdded(fetched, "Identify all") : fetched;
        int added = merged ? used.bodies.size() - saved.bodies.size() : 0;
        var known = NearbyKnown.at(fetched.bodies, search.epochMillis());
        var raw = new LinkedHashMap<String, List<NearbyKnown.Match>>();
        for (var object : objects) raw.put(object.id(), NearbyKnown.near(search.places().get(object.id()), known));
        var nearby = NearbyKnown.noteNearer(raw);
        int without = 0;
        for (var object : objects) {
            if (nearby.getOrDefault(object.id(), List.of()).stream().noneMatch(NearbyKnown.Match::motionAgrees)) without++;
        }
        String suffix = " (Identify all, " + date + ", JPL and SkyBoT without a magnitude limit)";
        Comparison confirmed = compare(report, objects, used, solution, suffix, !merged);
        var marked = NearbyKnown.markPossible(confirmed.objects(), nearby, date, KnownObjectIdentification::describe);
        var possible = new ArrayList<ReportedObjects.ReportedObject>();
        for (int k = 0; k < marked.size(); k++) if (marked.get(k) != confirmed.objects().get(k)) possible.add(marked.get(k));
        return new Outcome(used, merged, added, confirmed, marked, possible, nearby, without);
    }

    /** A nearby known object in words: name, V magnitude, offset, and whether its motion agrees. */
    public static String describe(NearbyKnown.Match m) {
        return String.format(Locale.US, "%s%s, %.0f″ away, motion %s by %.1f″/h%s", m.name(),
                m.magnitude() == null ? "" : String.format(Locale.US, " (V %.1f)", m.magnitude()), m.offsetArcsec(),
                m.motionAgrees() ? "agreeing" : "differing", m.rateDifferenceArcsecPerHour(),
                m.nearerFinding() == null ? "" : String.format(Locale.US, " (%s is nearer, %.0f″: perhaps a piece of its track)",
                        m.nearerFinding(), m.nearerOffsetArcsec()));
    }

    /**
     * The header solution with the session's plate correction, for the session as a whole, while the correction is
     * switched on (as {@link eu.startales.spacepixels.fits.WcsSolutionResolver} gives it to the report and the
     * viewers); the header solution itself without one, or for a correction fitted to another solution or frame size.
     */
    public static WcsCoordinateTransformer sessionSolution(WcsCoordinateTransformer header, PlateSolutionCorrection correction,
                                                           FitsFileInformation[] files) {
        if (header == null || correction == null || !correction.enabled || files.length == 0 || files[0] == null) return header;
        return correction.apply(header, null, files[0].getSizeWidth(), files[0].getSizeHeight());
    }

    /** A later-identification entry for an object whose identification changed, made by {@code source} now. */
    public static LaterIdentifications.Entry entry(ReportedObjects.ReportedObject object, String source) {
        var entry = new LaterIdentifications.Entry();
        entry.id = object.id();
        entry.status = object.status();
        entry.names = new ArrayList<>(object.names());
        entry.note = object.note();
        entry.source = source;
        entry.madeAtUtc = java.time.Instant.now().toString();
        return entry;
    }
}
