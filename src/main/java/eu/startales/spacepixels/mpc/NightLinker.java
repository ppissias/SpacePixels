package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import io.github.ppissias.jtransient.core.SubStackAstrometry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the same moving object in reports of different nights, all against all: each object's one-night orbit
 * (built-in solver) is predicted to the other reports' objects, pairs that pass the gates are fitted together, and the
 * joint orbit's residuals decide. Mutually best pairs are joined into groups that may span several nights. A control
 * run with one night's objects moved to the opposite side of its field estimates how many links chance alone gives.
 *
 * <p>The gates, measured on survey test data at 0.26"/px (2026-11-30): the nights at most {@link Gates#maxDays} apart; the
 * prediction within {@link Gates#offsetArcmin} plus {@link Gates#offsetArcminPerDay} per day (one-night orbits are
 * that uncertain); for objects slower than {@link Gates#slowArcsecPerHour} also a straight-line prediction, since a
 * one-night orbit of a distant object is nearly unconstrained; rates within the larger of 6"/h and 35 %; directions
 * within 25° (from {@link Gates#directionFromArcsecPerHour}); no object slower than {@link Gates#minimumArcsecPerHour}
 * (over one night it cannot be told from a fixed residual: on the test data such pairs linked as often with the control's
 * mirrored positions as without); and a joint RMS of at most {@link Gates#maxRmsArcsec}.
 */
public final class NightLinker {
    /** Stateless. */
    private NightLinker() { }

    /** Linking limits. */
    public record Gates(double maxDays, double offsetArcmin, double offsetArcminPerDay, double slowArcsecPerHour,
                        double maxRmsArcsec, double minimumArcsecPerHour, double directionFromArcsecPerHour) {
        /** The limits measured on survey test data. */
        public static Gates defaults() { return new Gates(10, 0.5, 0.35, 15, 0.35, 1, 2); }
    }

    /**
     * One object of one report: where it comes from (session and report names), what the report says, its
     * observations (and whether they are a faint mover's fitted path rather than measurements), and its one-night
     * orbit when one could be fitted.
     */
    public record Candidate(String session, String report, String id, String kind, String status, List<String> names,
                            Double score, List<MpcObservation> observations, boolean fittedPath, ObservingSite site,
                            FindOrb.Orbit orbit) {
        /** The key that names it in links and groups: session/report#id. */
        public String key() { return session + "/" + report + "#" + id; }

        /** The middle observation's time. */
        long middleMillis() { return observations.get(observations.size() / 2).midpointMillis(); }
    }

    /** A gated pair and its joint fit; {@code jointRmsArcsec} null when the joint fit failed. */
    public record Link(Candidate a, Candidate b, double days, double offsetArcmin, double rateA, double rateB,
                       double directionDifference, Double jointRmsArcsec, FindOrb.Orbit orbit) { }

    /**
     * The candidates of one report. A faint mover's saved sub-stacks are its positions only when all of them are clear
     * ({@link #clearSubStacks}); otherwise, as when it was not measured, it gets three positions along its fitted
     * path (at a sixth, half and five sixths of it), reduced like sub-stack centroids. Faint movers whose signal
     * stacks better without motion ({@code stationaryScore > score}) are left out as fixed residuals.
     *
     * @param scores each faint mover's {score, stationary score} by ID; may be empty
     * @param include the objects to take (a report may cover only some kinds), chosen before any orbit is fitted
     */
    public static List<Candidate> candidates(NightLinks.Night night, String session, String report,
                                             Map<String, double[]> scores, java.util.function.Predicate<ReportedObjects.ReportedObject> include) {
        List<Candidate> out = new ArrayList<>();
        for (ReportedObjects.ReportedObject o : night.report().objects()) {
            if (!include.test(o)) continue;
            double[] score = scores.get(o.id());
            Positions positions = positions(night, o, score);
            if (positions == null) continue;
            List<MpcObservation> observations = positions.observations();
            out.add(new Candidate(session, report, o.id(), o.kind(), o.status(), o.names(), score == null ? null : score[0],
                    observations, positions.fitted(), night.site(), oneNightOrbit(observations, night.site())));
        }
        return out;
    }

    /** An object's positions for linking, and whether they lie along its fitted path rather than being measured. */
    public record Positions(List<MpcObservation> observations, boolean fitted) { }

    /**
     * An object's positions as {@link #candidates} takes them, without fitting its one-night orbit: measured positions,
     * a faint mover's saved sub-stacks when all are clear, else its fitted path; null for a faint mover that stacks better
     * without motion (a fixed residual) or an object with fewer than two positions.
     *
     * @param score the faint mover's {score, stationary score}; may be null
     */
    public static Positions positions(NightLinks.Night night, ReportedObjects.ReportedObject o, double[] score) {
        if (o.faintMover() && score != null && score.length > 1 && score[1] > score[0]) return null;
        List<MpcObservation> observations = new ArrayList<>(night.observations(o));
        if (o.faintMover() && !observations.isEmpty() && !clearSubStacks(night, o)) observations = new ArrayList<>();
        boolean fitted = false;
        if (observations.isEmpty() && o.faintMover()) {
            observations = fittedPath(night, o, score == null ? Double.NaN : score[0]);
            fitted = true;
        }
        return observations.size() < 2 ? null : new Positions(observations, fitted);
    }

    /**
     * The one-night orbit the gates predict from, or null: with fewer than three positions, when the fit fails, or for an
     * object slower than the default {@link Gates#minimumArcsecPerHour}, which the gates turn away before any
     * prediction (a fixed residual: fitting it costs time and decides nothing).
     */
    private static FindOrb.Orbit oneNightOrbit(List<MpcObservation> observations, ObservingSite site) {
        if (observations.size() < 3) return null;
        double[] r = rate(observations);
        if (r == null || Math.hypot(r[0], r[1]) < Gates.defaults().minimumArcsecPerHour()) return null;
        try { return OrbitDetermination.fit(observations, site).orbit(); } catch (RuntimeException none) { return null; }
    }

    /**
     * Whether a faint mover's saved sub-stacks can stand for it: at least {@link FaintMoverSubStacks#SUB_STACKS}, each
     * with a reduced observation, a signal-to-noise of at least {@link SubStackAstrometry#CLEAR_SNR} and its centroid
     * within {@link SubStackAstrometry#MAX_OFFSET_FWHM} FWHM of the fitted path. Judged here, not from the saved
     * verdicts, so measurements saved under an older rule are held to the same one. One slid centroid (on a star
     * residual or a neighbour) bends a one-night orbit enough to lose a real link, and with fewer than three positions
     * there is no one-night orbit to predict from.
     */
    static boolean clearSubStacks(NightLinks.Night night, ReportedObjects.ReportedObject o) {
        SavedMeasurements.Entry entry = night.savedMeasurements() == null ? null : night.savedMeasurements().get(o.id());
        if (entry == null || entry.subStacks == null || entry.subStacks.size() < FaintMoverSubStacks.SUB_STACKS) return false;
        double limit = SubStackAstrometry.MAX_OFFSET_FWHM * FaintMoverSubStacks.fwhm(night.report());
        ReportedObjects.Motion motion = o.motion();
        for (SavedMeasurements.SavedSubStack s : entry.subStacks) {
            if (s == null || s.observation == null || s.snr == null || !(s.snr >= SubStackAstrometry.CLEAR_SNR)) return false;
            if (motion != null && Double.isFinite(motion.x()) && Double.isFinite(motion.vxPerMinute())) {
                double minutes = (s.midpointMillis - motion.referenceMillis()) / 60000.0;
                double dx = s.x - (motion.x() + motion.vxPerMinute() * minutes), dy = s.y - (motion.y() + motion.vyPerMinute() * minutes);
                if (Math.hypot(dx, dy) > limit) return false;
            } else if (s.problem != null) {
                return false;
            }
        }
        return true;
    }

    /** Three positions along a faint mover's fitted path, reduced like sub-stack centroids (signal-to-noise score/√3). */
    static List<MpcObservation> fittedPath(NightLinks.Night night, ReportedObjects.ReportedObject o, double score) {
        List<ReportedObjects.Position> positions = o.positions();
        List<MpcObservation> out = new ArrayList<>();
        if (positions.size() < 3 || night.reduction().reduction() == null) return out;
        double fwhm = FaintMoverSubStacks.fwhm(night.report());
        double snr = Math.max(3.0, (Double.isNaN(score) ? 10 : score) / Math.sqrt(3));
        List<ReportedObjects.Frame> frames = night.report().frames();
        for (double q : new double[]{1 / 6.0, 0.5, 5 / 6.0}) {
            ReportedObjects.Position p = positions.get((int) Math.round(q * (positions.size() - 1)));
            int index = p.frameNumber() - 1;
            if (index < 0 || index >= frames.size()) continue;
            ReportedObjects.Frame frame = frames.get(index);
            MpcObservation m = night.reduction().reduction().observeStack(index, frame.timestampMillis() + frame.exposureMillis() / 2,
                    frame.exposureMillis(), p.x(), p.y(), fwhm, snr);
            if (m != null) out.add(m);
        }
        return out;
    }

    /** Every gated pair of candidates from different sessions (or reports of different nights) with its joint fit. */
    public static List<Link> link(List<Candidate> candidates, Gates gates) {
        return link(candidates, gates, null);
    }

    /**
     * As {@link #link(List, Gates)}, only for the pairs with an object of {@code session} (all pairs when null). The
     * links {@link #mutuallyBest} keeps for that session's objects depend on no other pairs: each side's best is chosen
     * towards the other's report, which is that session's.
     */
    public static List<Link> link(List<Candidate> candidates, Gates gates, String session) {
        List<Link> links = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            Candidate a = candidates.get(i);
            for (int j = i + 1; j < candidates.size(); j++) {
                Candidate b = candidates.get(j);
                if (a.session().equals(b.session())) continue;
                if (session != null && !a.session().equals(session) && !b.session().equals(session)) continue;
                Candidate first = a.middleMillis() <= b.middleMillis() ? a : b, second = first == a ? b : a;
                Link link = gate(first, second, gates);
                if (link != null) links.add(link);
            }
        }
        return links;
    }

    /** The pair if it passes the gates, with its joint fit; {@code a} is the earlier one. */
    private static Link gate(Candidate a, Candidate b, Gates gates) {
        double[] ra = rate(a.observations()), rb = rate(b.observations());
        if (ra == null || rb == null) return null;
        MpcObservation am = a.observations().get(a.observations().size() / 2), bm = b.observations().get(b.observations().size() / 2);
        double hours = (bm.midpointMillis() - am.midpointMillis()) / 3.6e6;
        double days = Math.abs(hours) / 24;
        if (days > gates.maxDays()) return null;
        double cd = Math.cos(Math.toRadians(am.decDegrees()));
        double lra = am.raDegrees() + ra[0] * hours / 3600 / cd, ldec = am.decDegrees() + ra[1] * hours / 3600;
        double sa = Math.hypot(ra[0], ra[1]), sb = Math.hypot(rb[0], rb[1]);
        if (Math.min(sa, sb) < gates.minimumArcsecPerHour()) return null;
        if (separationArcsec(lra, ldec, bm.raDegrees(), bm.decDegrees()) > 0.5 * sa * Math.abs(hours) + 600) return null;
        // The rates and directions first: they cost nothing, the orbit's prediction below does.
        double dpa = Math.abs(((Math.toDegrees(Math.atan2(ra[0], ra[1])) - Math.toDegrees(Math.atan2(rb[0], rb[1]))) + 540) % 360 - 180);
        if (Math.abs(sa - sb) > Math.max(6, 0.35 * Math.max(sa, sb)) || (Math.max(sa, sb) >= gates.directionFromArcsecPerHour() && dpa > 25)) return null;
        boolean slow = sa < gates.slowArcsecPerHour() && sb < gates.slowArcsecPerHour();
        double offset = Double.POSITIVE_INFINITY;
        if (a.orbit() != null) {
            RecoveryEphemeris.Direction d = RecoveryEphemeris.direction(a.orbit(), Instant.ofEpochMilli(bm.midpointMillis()), b.site());
            if (d != null) offset = separationArcsec(d.ra(), d.dec(), bm.raDegrees(), bm.decDegrees()) / 60;
        }
        if (slow) offset = Math.min(offset, separationArcsec(lra, ldec, bm.raDegrees(), bm.decDegrees()) / 60);
        double gate = days < 0.5 ? gates.offsetArcmin() : gates.offsetArcmin() + gates.offsetArcminPerDay() * days;
        if (!(offset <= gate)) return null;
        List<OrbitDetermination.SitedObservation> joint = new ArrayList<>();
        for (MpcObservation o : a.observations()) joint.add(new OrbitDetermination.SitedObservation(o, a.site()));
        for (MpcObservation o : b.observations()) joint.add(new OrbitDetermination.SitedObservation(o, b.site()));
        joint.sort(Comparator.comparingLong(s -> s.observation().midpointMillis()));
        Double rms = null;
        FindOrb.Orbit orbit = null;
        try { orbit = OrbitDetermination.fitSited(joint).orbit(); rms = orbit.rmsArcsec(); } catch (RuntimeException none) { }
        return new Link(a, b, days, offset, sa, sb, dpa, rms, orbit);
    }

    /**
     * The links whose joint RMS is within the gate and that are each side's best (smallest prediction offset) towards
     * the other's report.
     */
    public static List<Link> mutuallyBest(List<Link> links, Gates gates) {
        List<Link> good = links.stream().filter(l -> l.jointRmsArcsec() != null && l.jointRmsArcsec() <= gates.maxRmsArcsec()).toList();
        Map<String, Link> best = new HashMap<>();
        for (Link l : good.stream().sorted(Comparator.comparingDouble(Link::offsetArcmin).thenComparingDouble(Link::jointRmsArcsec)).toList()) {
            best.putIfAbsent(l.a().key() + ">" + l.b().session() + "/" + l.b().report(), l);
            best.putIfAbsent(l.b().key() + ">" + l.a().session() + "/" + l.a().report(), l);
        }
        return good.stream().filter(l -> best.get(l.a().key() + ">" + l.b().session() + "/" + l.b().report()) == l
                && best.get(l.b().key() + ">" + l.a().session() + "/" + l.a().report()) == l).toList();
    }

    /**
     * A connected component of accepted links that contains competing candidates from the same report/session or fails
     * a combined multi-night orbit check: kept out of {@link Grouping#groups} together with its pairwise link evidence.
     */
    public record Conflict(List<Candidate> members, List<String> conflictingReports, List<Link> links,
                           Double jointRmsArcsec, String reason) { }

    /** Consistent groups (at most one candidate per report and session) and ambiguous/conflicting components. */
    public record Grouping(List<List<Candidate>> groups, List<Conflict> conflicts) { }

    /**
     * Connected consistent groups of candidates over the links (at most one candidate per report and session), each
     * sorted by time; largest groups first. Conflicting components are excluded (use {@link #group(List, Gates)} to
     * inspect them with their pairwise evidence).
     */
    public static List<List<Candidate>> groups(List<Link> links) {
        return group(links, null).groups();
    }

    /**
     * Groups accepted links into consistent multi-night groups and explicit {@link Conflict} components. A component
     * with two or more candidates from the same report or session is always surfaced as a conflict rather than merged.
     * When {@code gates} is non-null, a component spanning three or more nights is also fitted jointly and surfaced as
     * a conflict if the combined orbit fails or exceeds {@link Gates#maxRmsArcsec()}.
     */
    public static Grouping group(List<Link> links, Gates gates) {
        Map<String, Candidate> byKey = new LinkedHashMap<>();
        Map<String, List<Link>> incident = new HashMap<>();
        for (Link l : links) {
            byKey.put(l.a().key(), l.a());
            byKey.put(l.b().key(), l.b());
            incident.computeIfAbsent(l.a().key(), k -> new ArrayList<>()).add(l);
            incident.computeIfAbsent(l.b().key(), k -> new ArrayList<>()).add(l);
        }
        List<List<Candidate>> groups = new ArrayList<>();
        List<Conflict> conflicts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String start : byKey.keySet()) {
            if (!seen.add(start)) continue;
            List<Candidate> members = new ArrayList<>();
            Set<String> memberKeys = new HashSet<>();
            List<String> stack = new ArrayList<>(List.of(start));
            while (!stack.isEmpty()) {
                String key = stack.removeLast();
                memberKeys.add(key);
                members.add(byKey.get(key));
                for (Link edge : incident.getOrDefault(key, List.of())) {
                    String other = edge.a().key().equals(key) ? edge.b().key() : edge.a().key();
                    if (seen.add(other)) stack.add(other);
                }
            }
            members.sort(Comparator.comparingLong(Candidate::middleMillis));
            List<Link> componentLinks = links.stream()
                    .filter(l -> memberKeys.contains(l.a().key()) && memberKeys.contains(l.b().key()))
                    .toList();
            List<String> conflictingReports = conflictingReports(members);
            if (!conflictingReports.isEmpty()) {
                conflicts.add(new Conflict(List.copyOf(members), conflictingReports, componentLinks, null,
                        "competing candidates from the same report or session (" + String.join(", ", conflictingReports) + ")"));
                continue;
            }
            if (gates != null && members.size() >= 3) {
                Double jointRms = combinedRms(members);
                if (jointRms == null || !Double.isFinite(jointRms)) {
                    conflicts.add(new Conflict(List.copyOf(members), List.of(), componentLinks, null,
                            "combined multi-night orbit fit failed across " + members.size() + " nights"));
                    continue;
                }
                if (jointRms > gates.maxRmsArcsec()) {
                    conflicts.add(new Conflict(List.copyOf(members), List.of(), componentLinks, jointRms,
                            String.format(java.util.Locale.ROOT, "combined multi-night orbit RMS %.2f\" exceeds max-rms %.2f\"",
                                    jointRms, gates.maxRmsArcsec())));
                    continue;
                }
            }
            groups.add(List.copyOf(members));
        }
        groups.sort(Comparator.comparingInt((List<Candidate> g) -> -g.size()));
        conflicts.sort(Comparator.comparingInt((Conflict c) -> -c.members().size()));
        return new Grouping(List.copyOf(groups), List.copyOf(conflicts));
    }

    /** Reports ({@code session/report}) or sessions contributing more than one candidate to a component. */
    private static List<String> conflictingReports(List<Candidate> members) {
        Map<String, Integer> byReport = new LinkedHashMap<>();
        Map<String, List<String>> reportsPerSession = new LinkedHashMap<>();
        for (Candidate c : members) {
            String reportKey = c.session() + "/" + c.report();
            byReport.merge(reportKey, 1, Integer::sum);
            reportsPerSession.computeIfAbsent(c.session(), s -> new ArrayList<>()).add(reportKey);
        }
        Set<String> conflicted = new java.util.LinkedHashSet<>();
        byReport.forEach((reportKey, count) -> {
            if (count > 1) conflicted.add(reportKey);
        });
        reportsPerSession.forEach((session, reports) -> {
            if (reports.size() > 1) {
                boolean distinctReports = reports.stream().distinct().count() > 1;
                if (distinctReports) conflicted.add(session);
            }
        });
        return List.copyOf(conflicted);
    }

    /** Fits all observations of {@code members} jointly and returns the RMS in arcseconds, or null when the fit fails. */
    private static Double combinedRms(List<Candidate> members) {
        List<OrbitDetermination.SitedObservation> joint = new ArrayList<>();
        for (Candidate c : members) {
            for (MpcObservation o : c.observations()) {
                joint.add(new OrbitDetermination.SitedObservation(o, c.site()));
            }
        }
        joint.sort(Comparator.comparingLong(s -> s.observation().midpointMillis()));
        try {
            return OrbitDetermination.fitSited(joint).orbit().rmsArcsec();
        } catch (RuntimeException failed) {
            return null;
        }
    }

    /**
     * The control: the candidates of {@code session} moved, each as a whole, to its position mirrored about the
     * session's mean position (the same density and motions on the opposite side of the field). Links that remain are
     * chance alignments.
     */
    public static List<Candidate> mirrored(List<Candidate> candidates, String session) {
        List<Candidate> theirs = candidates.stream().filter(c -> c.session().equals(session)).toList();
        if (theirs.isEmpty()) return candidates;
        // RA unwrapped around the first object's, so a field across RA 0°/360° has its mean in the field, not opposite it.
        double raRef = theirs.getFirst().observations().get(theirs.getFirst().observations().size() / 2).raDegrees();
        double ra0 = raRef + theirs.stream().mapToDouble(c -> wrap180(c.observations().get(c.observations().size() / 2).raDegrees() - raRef))
                .average().orElse(0);
        double dec0 = theirs.stream().mapToDouble(c -> c.observations().get(c.observations().size() / 2).decDegrees()).average().orElse(0);
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : candidates) {
            if (!c.session().equals(session)) { out.add(c); continue; }
            MpcObservation mid = c.observations().get(c.observations().size() / 2);
            double dra = 2 * wrap180(ra0 - mid.raDegrees()), ddec = 2 * (dec0 - mid.decDegrees());
            List<MpcObservation> moved = new ArrayList<>();
            for (MpcObservation m : c.observations()) moved.add(new MpcObservation(m.frameNumber(), m.midpointMillis(), m.exposureMillis(),
                    m.x(), m.y(), ((m.raDegrees() + dra) % 360 + 360) % 360, m.decDegrees() + ddec, m.rmsRaArcsec(), m.rmsDecArcsec(), m.astCat(), m.notes()));
            FindOrb.Orbit orbit = oneNightOrbit(moved, c.site());
            out.add(new Candidate(c.session(), c.report(), c.id(), c.kind(), c.status(), c.names(), c.score(), moved, c.fittedPath(), c.site(), orbit));
        }
        return out;
    }

    /** Sky rate (east, north) in arcsec per hour from the first to the last observation, or null. */
    static double[] rate(List<MpcObservation> observations) {
        if (observations.size() < 2) return null;
        MpcObservation a = observations.getFirst(), b = observations.getLast();
        double hours = (b.midpointMillis() - a.midpointMillis()) / 3.6e6;
        if (!(hours > 0)) return null;
        double c = Math.cos(Math.toRadians((a.decDegrees() + b.decDegrees()) / 2));
        double dra = ((b.raDegrees() - a.raDegrees() + 540) % 360 - 180) * c * 3600;
        return new double[]{dra / hours, (b.decDegrees() - a.decDegrees()) * 3600 / hours};
    }

    /** An angle difference in degrees brought into [-180, 180). */
    private static double wrap180(double degrees) {
        return ((degrees + 540) % 360 + 360) % 360 - 180;
    }

    /** Angular separation in arcseconds (small angles). */
    static double separationArcsec(double ra1, double dec1, double ra2, double dec2) {
        double c = Math.cos(Math.toRadians((dec1 + dec2) / 2));
        return Math.hypot(((ra1 - ra2 + 540) % 360 - 180) * c, dec1 - dec2) * 3600;
    }
}
