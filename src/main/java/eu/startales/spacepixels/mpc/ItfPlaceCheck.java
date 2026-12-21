package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.mpc.IdentificationChecks.ItfMatchRecord;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/**
 * The check of one place an object was found at along its orbit against the MPC's Isolated Tracklet File (ITF): when it
 * was made, the ITF snapshot used, and the tracklets that match it, by the rules of {@link MpcItfCatalog}. A recovery
 * report keeps it beside its known-object check, and so does an object file for each of its visits; a place without one
 * has not been checked. A matching tracklet of the same night keeps the place out of the MPC file; no check at all is
 * only a warning.
 */
public final class ItfPlaceCheck {
    /** When the check was made, UTC (ISO-8601). */
    public String checkedUtc;
    /** The time of the ITF snapshot it used, UTC (ISO-8601); null when not known. */
    public String snapshotUtc;
    /** How many days around the place's night were searched for tracklets of nearby nights. */
    public int nearbyDays;
    /** The tracklets of the same night that match: already reported to the MPC by someone. */
    public List<ItfMatchRecord> sameNight = new ArrayList<>();
    /** Tracklets of nearby nights near the straight-line path, to check with an orbit fit. */
    public List<ItfMatchRecord> nearbyNights = new ArrayList<>();

    /** A place as the ITF search takes it; {@code id} names it in the answer. */
    public static MpcItfCatalog.FindingQuery query(String id, NearbyKnown.Place place, long timeMillis) {
        return new MpcItfCatalog.FindingQuery(id, timeMillis, place.ra(), place.dec(),
                place.raRateArcsecPerHour(), place.decRateArcsecPerHour());
    }

    /**
     * Looks the places up in an ITF copy, all in one scan (a few seconds), and gives each place's check by its ID.
     *
     * @param progress told the lines read so far; may be null
     */
    public static Map<String, ItfPlaceCheck> run(Path itfFile, List<MpcItfCatalog.FindingQuery> places, Instant now,
                                                 LongConsumer progress) throws IOException, InterruptedException {
        var search = MpcItfCatalog.search(itfFile, places, MpcItfCatalog.DEFAULT_NEARBY_DAYS, progress);
        Map<String, ItfPlaceCheck> checks = new LinkedHashMap<>();
        for (var place : places) checks.put(place.id(), of(search.byFinding().get(place.id()), search.snapshotTime(), now));
        return checks;
    }

    /** The check a search of the ITF gives for one place; {@code found} may be null when nothing matched. */
    public static ItfPlaceCheck of(MpcItfCatalog.FindingMatches found, Instant snapshot, Instant now) {
        ItfPlaceCheck check = new ItfPlaceCheck();
        check.checkedUtc = now.toString();
        check.snapshotUtc = snapshot == null ? null : snapshot.toString();
        check.nearbyDays = MpcItfCatalog.DEFAULT_NEARBY_DAYS;
        if (found != null) {
            for (var m : found.sameNight()) check.sameNight.add(ItfMatchRecord.from(m));
            for (var m : found.nearbyNights()) check.nearbyNights.add(ItfMatchRecord.from(m));
        }
        return check;
    }

    /** The check a detection report's last ITF search made of one of its objects; null when it did not cover it. */
    public static ItfPlaceCheck ofReport(IdentificationChecks.Checks checks, String id) {
        var result = checks == null ? null : checks.itfResult();
        if (result == null || !result.covers(id)) return null;
        ItfPlaceCheck check = new ItfPlaceCheck();
        check.checkedUtc = result.atUtc;
        check.snapshotUtc = result.snapshotTimeUtc;
        check.nearbyDays = result.effectiveNearbyDays();
        var found = result.matches == null ? null : result.matches.get(id);
        if (found != null) {
            if (found.sameNight != null) check.sameNight.addAll(found.sameNight);
            if (found.nearbyNights != null) check.nearbyNights.addAll(found.nearbyNights);
        }
        return check;
    }

    /** The same-night tracklets that match, each with its observatory, observations and distance; empty when none does. */
    public List<String> matches() {
        return described(sameNight);
    }

    /** The tracklets of nearby nights near the straight-line path, described as {@link #matches}. */
    public List<String> nearby() {
        return described(nearbyNights);
    }

    private static List<String> described(List<ItfMatchRecord> records) {
        return records == null ? List.of() : records.stream().filter(r -> r != null && r.tracklet != null)
                .map(r -> MpcItfCatalog.describeMatch(r.toMatch())).toList();
    }

    /** Why a place with this check cannot be exported (a tracklet of the same night matches it); null when it can, or was not checked. */
    static String exportBlock(ItfPlaceCheck check) {
        if (check == null || check.matches().isEmpty()) return null;
        return "a tracklet of the same night in the MPC's Isolated Tracklet File matches the find ("
                + String.join("; ", check.matches()) + "): it has been reported already";
    }

    /** What an export should say about a place that goes to the MPC as part of a new object and was not checked; null when it was. */
    public static String exportWarning(String label, ItfPlaceCheck check) {
        return check != null ? null : label + ": the find has not been checked against the MPC's Isolated Tracklet File ("
                + "'itf --object' or 'itf --report', or Check known objects and ITF in the window), so it may already be "
                + "among the tracklets others reported.";
    }

    /** The check worded for the user: not made, no matching tracklet of that night, or those that match. */
    public static String words(ItfPlaceCheck check) {
        if (check == null) return "The MPC's Isolated Tracklet File (ITF) has not been checked for the find.";
        String snapshot = check.snapshotDate() == null ? "" : ", snapshot " + check.snapshotDate();
        String nearby = check.nearby().isEmpty() ? "" : " Tracklets of nearby nights to check with an orbit fit: " + String.join("; ", check.nearby()) + ".";
        if (check.matches().isEmpty()) {
            return "No tracklet of that night in the MPC's Isolated Tracklet File (ITF" + snapshot + ") matches the find." + nearby;
        }
        return "The MPC's Isolated Tracklet File (ITF" + snapshot + ") has a matching tracklet of that night: "
                + String.join("; ", check.matches()) + ". The find has been reported already; it is not exported." + nearby;
    }

    /** The check in a few words, for a table: "Not checked", "No match (ITF 2026-12-18)" or the matching tracklets. */
    public static String shortWords(ItfPlaceCheck check) {
        if (check == null) return "Not checked";
        String snapshot = check.snapshotDate() == null ? "" : " (ITF " + check.snapshotDate() + ")";
        if (check.matches().isEmpty()) return "No match" + snapshot;
        return "Match: " + String.join(", ", check.sameNight.stream().filter(r -> r != null && r.tracklet != null)
                .map(r -> r.toMatch().tracklet().label()).toList()) + snapshot;
    }

    private String snapshotDate() {
        return snapshotUtc == null || snapshotUtc.length() < 10 ? null : snapshotUtc.substring(0, 10);
    }
}
