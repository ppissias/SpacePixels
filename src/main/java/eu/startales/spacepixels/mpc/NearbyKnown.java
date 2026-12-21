package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * "Identify all", as MPChecker does it: the known objects near a finding at one time, from JPL Horizons positions of
 * every object the field search finds near the findings, without a magnitude limit. A known object is near when it
 * lies within {@value #RADIUS_ARCSEC}" of the finding's place at that time; its motion agrees when its rate differs by
 * at most the larger of {@value #MIN_RATE_TOLERANCE}"/h and {@value #RATE_FRACTION} of its speed. This is looser than
 * the report's identification, which follows every frame within the ephemeris uncertainty: an object near with
 * agreeing motion is a possible identification to check, for example of a poorly known orbit, not an identity.
 */
public final class NearbyKnown {
    /** Search radius around the finding, arcseconds (MPChecker's usual one arcminute). */
    public static final double RADIUS_ARCSEC = 60;
    /** Rate tolerance: an absolute floor in arcseconds per hour and a fraction of the known object's speed. */
    public static final double MIN_RATE_TOLERANCE = 5, RATE_FRACTION = 0.25;

    /**
     * A finding's place and motion at one time: degrees, and arcseconds per hour (RA scaled by cos Dec); NaN rates when
     * its motion is not known.
     */
    public record Place(double ra, double dec, double raRateArcsecPerHour, double decRateArcsecPerHour) {
        /** Whether the motion is known, so that it can be compared. */
        public boolean motionKnown() {
            return Double.isFinite(raRateArcsecPerHour) && Double.isFinite(decRateArcsecPerHour);
        }
    }

    /**
     * A known object near the finding: its name and magnitude, its distance, its rate difference, whether the motion
     * agrees, and the other finding that lies nearer to the same object (null when none does), which makes this
     * finding more likely a piece of that one's track.
     */
    public record Match(String name, Double magnitude, double offsetArcsec, double rateDifferenceArcsecPerHour, boolean motionAgrees,
                        String nearerFinding, Double nearerOffsetArcsec) {
        Match withNearer(String finding, double offset) {
            return new Match(name, magnitude, offsetArcsec, rateDifferenceArcsecPerHour, motionAgrees, finding, offset);
        }

        /** Whether the motions could be compared: false when the finding's is not known, and it may then be this object. */
        public boolean motionCompared() {
            return Double.isFinite(rateDifferenceArcsecPerHour);
        }
    }

    private NearbyKnown() { }

    /**
     * The finding's place at {@code epochMillis}: from its fitted motion (a faint mover), else from a straight-line
     * fit of its measured positions; null when neither gives one or the plate solution has no answer.
     */
    public static Place place(List<LightCurve.Sample> samples, ReportedObjects.Motion motion, long epochMillis, WcsCoordinateTransformer wcs) {
        if (wcs == null) return null;
        double x, y, vx, vy;
        if (motion != null && Double.isFinite(motion.x()) && Double.isFinite(motion.vxPerMinute())) {
            double minutes = (epochMillis - motion.referenceMillis()) / 60000.0;
            vx = motion.vxPerMinute();
            vy = motion.vyPerMinute();
            x = motion.x() + vx * minutes;
            y = motion.y() + vy * minutes;
        } else {
            if (samples.size() < 2) return null;
            int n = samples.size();
            double mt = 0, mx = 0, my = 0;
            for (var s : samples) { mt += (s.midpointMillis() - epochMillis) / 60000.0; mx += s.x(); my += s.y(); }
            mt /= n; mx /= n; my /= n;
            double stt = 0, stx = 0, sty = 0;
            for (var s : samples) {
                double t = (s.midpointMillis() - epochMillis) / 60000.0 - mt;
                stt += t * t; stx += t * (s.x() - mx); sty += t * (s.y() - my);
            }
            if (stt <= 0) return null;
            vx = stx / stt;
            vy = sty / stt;
            x = mx - vx * mt;
            y = my - vy * mt;
        }
        var here = wcs.pixelToSky(x, y);
        var hourLater = wcs.pixelToSky(x + 60 * vx, y + 60 * vy);
        if (here == null || hourLater == null) return null;
        double cos = Math.cos(Math.toRadians(here.getDecDegrees()));
        double dRa = hourLater.getRaDegrees() - here.getRaDegrees();
        if (dRa > 180) dRa -= 360;
        if (dRa < -180) dRa += 360;
        return new Place(here.getRaDegrees(), here.getDecDegrees(), dRa * cos * 3600, (hourLater.getDecDegrees() - here.getDecDegrees()) * 3600);
    }

    /**
     * The predicted objects at {@code epochMillis}: each one's position there and its rates on the sky over the hour
     * around it, from its predicted positions; an object not predicted over that hour is left out.
     */
    public static List<SolarSystemClient.Known> at(List<SolarSystemObjects.Body> bodies, long epochMillis) {
        var known = new ArrayList<SolarSystemClient.Known>();
        if (bodies == null) return known;
        for (var body : bodies) {
            if (body == null || body.name == null) continue;
            var here = SolarSystemObjects.positionAt(body, epochMillis);
            var before = SolarSystemObjects.positionAt(body, epochMillis - 1_800_000L);
            var after = SolarSystemObjects.positionAt(body, epochMillis + 1_800_000L);
            if (here == null || before == null || after == null) continue;
            double dRa = after.ra() - before.ra();
            if (dRa > 180) dRa -= 360;
            if (dRa < -180) dRa += 360;
            known.add(new SolarSystemClient.Known(body.name, body.comet, here.ra(), here.dec(), here.magnitude(),
                    dRa * Math.cos(Math.toRadians(here.dec())) * 3600, (after.dec() - before.dec()) * 3600));
        }
        return known;
    }

    /**
     * The known objects within {@value #RADIUS_ARCSEC}″ of the place, nearest first. Where the place's motion is not
     * known their rate difference is NaN ({@link Match#motionCompared}).
     */
    public static List<Match> near(Place place, List<SolarSystemClient.Known> known) {
        var matches = new ArrayList<Match>();
        if (place == null) return matches;
        double cos = Math.cos(Math.toRadians(place.dec()));
        for (var k : known) {
            double dRa = k.ra() - place.ra();
            if (dRa > 180) dRa -= 360;
            if (dRa < -180) dRa += 360;
            double offset = Math.hypot(dRa * cos, k.dec() - place.dec()) * 3600;
            if (offset > RADIUS_ARCSEC) continue;
            double difference = Math.hypot(k.raRateArcsecPerHour() - place.raRateArcsecPerHour(), k.decRateArcsecPerHour() - place.decRateArcsecPerHour());
            double tolerance = Math.max(MIN_RATE_TOLERANCE, RATE_FRACTION * Math.hypot(k.raRateArcsecPerHour(), k.decRateArcsecPerHour()));
            matches.add(new Match(k.name(), k.magnitude(), offset, difference, difference <= tolerance, null, null));
        }
        matches.sort(Comparator.comparingDouble(Match::offsetArcsec));
        return matches;
    }

    /**
     * The objects after Identify all: one without a known identification (not Known, and not a Check that names known
     * objects) whose nearby known objects include one with agreeing motion, to which no other object lies nearer
     * ({@link #noteNearer}), becomes {@link ReportedObjects#POSSIBLE}, named after the nearest such object, with a note
     * saying so ({@code describe} words a match); the others are unchanged. One known object thus names at most its
     * nearest object, not every faint candidate within the radius. {@code date} names the day of the search in the note.
     */
    public static List<ReportedObjects.ReportedObject> markPossible(List<ReportedObjects.ReportedObject> objects,
                                                                    java.util.Map<String, List<Match>> byFinding, String date,
                                                                    java.util.function.Function<Match, String> describe) {
        var marked = new ArrayList<ReportedObjects.ReportedObject>();
        for (var object : objects) {
            var agreeing = byFinding.getOrDefault(object.id(), List.of()).stream()
                    .filter(Match::motionAgrees).filter(m -> m.nearerFinding() == null).toList();
            boolean identified = ReportedObjects.KNOWN.equals(object.status())
                    || ReportedObjects.CHECK.equals(object.status()) && !object.names().isEmpty();
            if (agreeing.isEmpty() || identified) {
                marked.add(object);
                continue;
            }
            Match best = agreeing.getFirst();
            String unusual = ReportedObjects.CHECK.equals(object.status()) && object.note() != null
                    && object.note().toLowerCase(java.util.Locale.ROOT).contains("unusual") ? " The report found its motion unusual." : "";
            marked.add(new ReportedObjects.ReportedObject(object.id(), object.kind(), ReportedObjects.POSSIBLE, List.of(best.name()),
                    "Identify all (" + date + ", JPL and SkyBoT without a magnitude limit): " + describe.apply(best)
                            + ". A looser match than Known: check it." + unusual,
                    object.positions(), object.speedArcsecPerHour(), object.positionAngleDegrees(), object.motion(), object.score()));
        }
        return marked;
    }

    /**
     * Notes, for each finding's matches, another finding that lies nearer to the same known object: two findings near
     * one object are often two pieces of its track. The map is by finding, in its order.
     */
    public static java.util.Map<String, List<Match>> noteNearer(java.util.Map<String, List<Match>> byFinding) {
        var nearest = new java.util.HashMap<String, java.util.Map.Entry<String, Double>>();
        for (var entry : byFinding.entrySet()) {
            for (Match m : entry.getValue()) {
                var best = nearest.get(m.name());
                if (best == null || m.offsetArcsec() < best.getValue()) nearest.put(m.name(), java.util.Map.entry(entry.getKey(), m.offsetArcsec()));
            }
        }
        var noted = new java.util.LinkedHashMap<String, List<Match>>();
        for (var entry : byFinding.entrySet()) {
            var list = new ArrayList<Match>();
            for (Match m : entry.getValue()) {
                var best = nearest.get(m.name());
                list.add(best == null || best.getKey().equals(entry.getKey()) ? m : m.withNearer(best.getKey(), best.getValue()));
            }
            noted.put(entry.getKey(), List.copyOf(list));
        }
        return noted;
    }
}
