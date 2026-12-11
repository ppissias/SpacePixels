package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.RecoveryTrackMatch;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.util.SkyMath;
import io.github.ppissias.jtransient.execution.CancellationScope;

import java.io.File;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Saved report tracks and catalogue evidence for one session, read on the search worker. {@code agreeing} counts the
 * tracks that agree with the orbit: more than one means the orbit cannot tell them apart.
 */
record SessionReportEvidence(List<Track> tracks, int measuredTracks, String catalogue, int agreeing) {
    /** Whether several tracks agree with the orbit, so none can be preferred on the orbit alone. */
    boolean ambiguous() {
        return agreeing > 1;
    }

    /** A measured source track, with its orbit comparison and relevant saved catalogue context. */
    record Track(NightLinks.Ref source, ReportedObjects.ReportedObject finding, List<MpcObservation> observations,
                 RecoveryTrackMatch match, String catalogue) {
        /** Summarizes an association without asserting identification. */
        @Override public String toString() {
            return finding.id() + (finding.names().isEmpty() ? "" : " · " + String.join(" / ", finding.names()))
                    + (match.agrees() ? " · Possible match" : match.speedDifference() == null ? " · Position only"
                    : !match.motionAgrees() ? " · Motion differs" : " · Outside nominal agreement")
                    + (match.sigma() == null ? "" : " · " + match.sigmaText());
        }

        /** Describes the evidence at the stored observation times. */
        String details() {
            var first = Instant.ofEpochMilli(observations.getFirst().midpointMillis());
            var last = Instant.ofEpochMilli(observations.getLast().midpointMillis());
            return String.format(Locale.ROOT, "%s measurements · %s to %s · %.1f″ from predicted orbit",
                    observations.size(), first, last, match.offsetArcsec())
                    + (match.hasEllipse() ? " · " + match.sigmaText() + " from the prediction · " + match.inside() + "/"
                    + match.compared() + " inside 3σ" : " · Ellipse unavailable")
                    + (match.speedDifference() == null ? "" : String.format(Locale.ROOT, " · Δv %.2f″/min", match.speedDifference()))
                    + (match.angleDifference() == null ? "" : String.format(Locale.ROOT, " · ΔPA %.0f°", match.angleDifference()));
        }

        /** Compares the selected track and targeted result at exactly shared frame midpoints. */
        String comparison(TargetedSearch.SessionPath path, TargetedSearch.Result result) {
            if (path == null || result == null || !result.located()) return "";
            var byTime = new HashMap<Long, MpcObservation>();
            for (var observation : observations) byTime.put(observation.midpointMillis(), observation);
            double sum = 0, maximum = 0;
            int count = 0;
            for (int i = 0; i < path.frames().size(); i++) {
                var observation = byTime.get(path.frames().get(i).time().toEpochMilli());
                if (observation == null) continue;
                var pixel = result.at(i);
                var sky = path.wcs().pixelToSky(pixel[0], pixel[1]);
                if (sky == null) continue;
                double separation = SkyMath.separationArcsec(observation.raDegrees(), observation.decDegrees(),
                        sky.getRaDegrees(), sky.getDecDegrees());
                sum += separation;
                maximum = Math.max(maximum, separation);
                count++;
            }
            return count == 0 ? "Track and stack have no shared measurement midpoints."
                    : String.format(Locale.ROOT, "Track and stack: %.1f″ mean, %.1f″ largest separation across %d shared exposures.",
                    sum / count, maximum, count);
        }
    }

    /** Reads the selected report and ranks measured tracks by motion agreement and sky offset. */
    static SessionReportEvidence load(File folder, TargetedSearch.Fitted fitted, ObservingSite fallback) throws Exception {
        var night = NightLinks.open(folder, null, null, null);
        var site = night.site() == null ? fallback : night.site();
        var saved = IdentificationChecks.load(folder).identifyResult();
        var nearby = saved == null ? java.util.Map.<String, List<eu.startales.spacepixels.mpc.NearbyKnown.Match>>of() : saved.toNearbyMap();
        var predictions = new HashMap<Long, RecoveryEphemeris.Point>();
        var tracks = new ArrayList<Track>();
        int measuredTracks = 0;
        for (var finding : night.report().objects()) {
            CancellationScope.check();
            var obs = night.observations(finding);
            if (!obs.isEmpty()) measuredTracks++;
            var match = RecoveryTrackMatch.compare(fitted.orbit(), fitted.recoverySamples(), site, obs, predictions);
            if (match == null || !match.nearby()) continue;
            var savedMatches = nearby.getOrDefault(finding.id(), List.of()).stream()
                    .map(m -> m.name() + (m.motionAgrees() ? " (motion agrees)" : " (motion differs)")).toList();
            String context = saved == null || !saved.covers(finding.id()) ? "No saved catalogue check for this track"
                    : savedMatches.isEmpty() ? "Saved check found no nearby bodies for this track"
                    : "Saved nearby bodies: " + String.join(", ", savedMatches);
            tracks.add(new Track(new NightLinks.Ref(folder, finding.id()), finding, obs, match, context));
        }
        tracks.sort(Comparator.comparing(Track::match, RecoveryTrackMatch.RANKING));
        int agreeing = (int) tracks.stream().filter(track -> track.match().agrees()).count();
        String catalogue = night.report().knownBodies().size() + " predicted bodies in report"
                + (saved == null ? " · No saved Identify all run" : " · Saved Identify all "
                + (saved.isComplete() ? "complete" : "partial") + (saved.atUtc == null ? "" : " · " + saved.atUtc));
        return new SessionReportEvidence(List.copyOf(tracks), measuredTracks, catalogue, agreeing);
    }
}
