package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The rule by which an object's nights go into an MPC file, shared by the Asteroids & Comets window and the command
 * line: one tracklet under the earliest unsent night's ID for an unidentified object, submitted nights left out, a
 * designation from the MPC or an identification naming each night on its own.
 */
public class LinkedExportTest {
    private static final long DAY = 86_400_000L;
    private static final long START = 1_661_119_200_000L; // 2022-08-21T22:00:00Z
    private static final ObservingSite SITE = new ObservingSite(-30.17, -70.81, 2207, ObservingSite.FROM_HEADER);

    @Test
    public void anUnidentifiedObjectsNightsShareTheEarliestTrackletId() {
        var first = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var second = night(START + 4 * DAY, "T6", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        // From the later night, as the window exports it: the earlier night's ID.
        var fromLater = LinkedExport.tracklet("T6", second, second.chosen(), List.of(first), false);
        assertEquals(first.night().trkSub(first.object()), fromLater.tracklet().trkSub());
        assertEquals(6, fromLater.tracklet().observations().size());
        assertTrue(fromLater.notes().getLast().contains("2 nights in one tracklet"));
        // The command line, keys in any order: one tracklet, the same ID.
        var together = LinkedExport.object(List.of("b#T6", "a#T9"), List.of(second, first));
        assertEquals(1, together.size());
        assertEquals("S0821" + "00", together.getFirst().tracklet().trkSub());
        assertEquals(6, together.getFirst().tracklet().observations().size());
        var times = together.getFirst().tracklet().observations().stream().mapToLong(MpcObservation::midpointMillis).toArray();
        for (int i = 1; i < times.length; i++) assertTrue(times[i] > times[i - 1]);
    }

    /** The note counts observing nights, not reports: the r and i visits of one night are one night. */
    @Test
    public void theNoteCountsNightsNotReports() {
        var r = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var i = night(START + 3_600_000L, "FM5", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var later = night(START + 2 * DAY, "T6", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var three = LinkedExport.object(List.of("r#T9", "i#FM5", "later#T6"), List.of(r, i, later));
        assertTrue(three.getFirst().notes().toString(), three.getFirst().notes().getLast().contains(": 2 nights (3 reports) in one tracklet"));
        // A place on a night without a report adds a night to the count and goes into the one tracklet.
        var place = new MpcObservation(0, START + DAY, 180_000, 10, 10, 337.5, -20.9, 0.2, 0.2, "Gaia3", "");
        var withPlace = LinkedExport.object(List.of("r#T9", "i#FM5", "later#T6"), List.of(r, i, later), List.of(place));
        assertTrue(withPlace.getFirst().notes().toString(), withPlace.getFirst().notes().getLast().contains(": 3 nights in one tracklet"));
        assertEquals(10, withPlace.getFirst().tracklet().observations().size());
        assertEquals(1, LinkedExport.nights(r.observations(), SITE));
    }

    @Test
    public void aSubmittedNightIsLeftOutAndTheNextKeepsItsOwnId() {
        var first = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), submitted(null));
        var second = night(START + 4 * DAY, "T6", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var together = LinkedExport.object(List.of("a#T9", "b#T6"), List.of(first, second));
        assertEquals(1, together.size());
        assertEquals(second.night().trkSub(second.object()), together.getFirst().tracklet().trkSub());
        assertEquals(3, together.getFirst().tracklet().observations().size());
        assertTrue(String.join("\n", together.getFirst().notes()).contains("is left out"));
        assertEquals(second.night().trkSub(second.object()), LinkedExport.trkSub(second, List.of(first), false));
        assertEquals(0, LinkedExport.includedNights(second, List.of(first), false));
    }

    @Test
    public void aDesignationFromTheMpcNamesEveryNightOnItsOwn() {
        var first = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), designated("2022 QX12"));
        var second = night(START + 4 * DAY, "T6", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var together = LinkedExport.object(List.of("a#T9", "b#T6"), List.of(first, second));
        assertEquals(2, together.size());
        for (var t : together) {
            assertEquals("2022 QX12", t.tracklet().provID());
            assertNull(t.tracklet().trkSub());
            assertEquals(3, t.tracklet().observations().size());
        }
        assertNull(LinkedExport.trkSub(second, List.of(first), false));
        // The window, from the later night: this night only, under the designation.
        var fromLater = LinkedExport.tracklet("T6", second, second.chosen(), List.of(first), false);
        assertEquals("2022 QX12", fromLater.tracklet().provID());
        assertEquals(3, fromLater.tracklet().observations().size());
    }

    @Test
    public void anIdentificationOnOneNightNamesTheOthers() {
        var first = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var second = night(START + 4 * DAY, "T6", ReportedObjects.KNOWN, List.of("649341"), null);
        var together = LinkedExport.object(List.of("a#T9", "b#T6"), List.of(first, second));
        assertEquals(2, together.size());
        for (var t : together) assertEquals("649341", t.tracklet().permID());
    }

    @Test
    public void thisNightOnlyKeepsItsOwnId() {
        var first = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var second = night(START + 4 * DAY, "T6", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var alone = LinkedExport.tracklet("T6", second, second.chosen(), List.of(first), true);
        assertEquals(second.night().trkSub(second.object()), alone.tracklet().trkSub());
        assertEquals(3, alone.tracklet().observations().size());
        assertEquals(0, LinkedExport.includedNights(second, List.of(first), true));
        assertEquals(1, LinkedExport.includedNights(second, List.of(first), false));
    }

    @Test
    public void placesOnOtherNightsJoinTheObjectsTracklet() {
        var first = night(START, "T9", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var second = night(START + 4 * DAY, "T6", ReportedObjects.NO_KNOWN_MATCH, List.of(), null);
        var place = new MpcObservation(0, START - 2 * DAY, 60_000, 5, 5, 337.5, -20.8, 0.1, 0.1, "Gaia3", "K");
        var together = LinkedExport.object(List.of("a#T9", "b#T6"), List.of(first, second), List.of(place));
        assertEquals(1, together.size());
        assertEquals(7, together.getFirst().tracklet().observations().size());
        assertEquals(place, together.getFirst().tracklet().observations().getFirst());
        assertEquals(first.night().trkSub(first.object()), together.getFirst().tracklet().trkSub());

        var known = night(START + 4 * DAY, "T6", ReportedObjects.KNOWN, List.of("649341"), null);
        var named = LinkedExport.object(List.of("a#T9", "b#T6"), List.of(first, known), List.of(place));
        assertEquals(3, named.size());
        assertEquals("649341", named.getLast().tracklet().permID());
        assertEquals(List.of(place), named.getLast().tracklet().observations());
    }

    private static MpcRecords.Entry submitted(String designation) {
        var entry = new MpcRecords.Entry();
        entry.submittedUtc = "2022-08-22";
        entry.designation = designation;
        return entry;
    }

    private static MpcRecords.Entry designated(String designation) {
        var entry = new MpcRecords.Entry();
        entry.designation = designation;
        return entry;
    }

    /** A night with one object and three observations an hour apart. */
    private static LinkedExport.Night night(long start, String id, String status, List<String> names, MpcRecords.Entry record) {
        var object = new ReportedObjects.ReportedObject(id, ReportedObjects.TRACK, status, names, null,
                List.of(new ReportedObjects.Position(1, 10, 10, 3.0, 20.0)), null, null, null);
        var frames = List.of(new ReportedObjects.Frame("f1.fit", 100, 100, start, 180_000));
        var night = new NightLinks.Night(new ReportedObjects.Report(new File("r" + start), frames, List.of(object), null),
                new AstrometricReduction.Result(null, "no plate solution"), SITE);
        var observations = new ArrayList<MpcObservation>();
        for (int k = 0; k < 3; k++) {
            observations.add(new MpcObservation(k + 1, start + k * 3_600_000L, 180_000, 10, 10, 337.3 + k * 0.01,
                    -20.9, 0.2, 0.2, "Gaia3", null));
        }
        return new LinkedExport.Night(night, object, observations, observations, record);
    }

    @Test
    public void weakSubStacksStayOutOfTheFileTickedOrNot() {
        MpcObservation a = new MpcObservation(1, 1_000, 60_000, 0, 0, 10.0, 0.0, 0.1, 0.1, "Gaia3", "K");
        MpcObservation b = new MpcObservation(2, 2_000, 60_000, 0, 0, 10.1, 0.0, 0.1, 0.1, "Gaia3", "K");
        MpcObservation c = new MpcObservation(3, 3_000, 60_000, 0, 0, 10.2, 0.0, 0.1, 0.1, "Gaia3", "K");
        var stacks = List.of(subStack(a, 12.0), subStack(b, 1.3), subStack(c, 8.0));
        var clear = LinkedExport.clearOnly(List.of(a, b, c), stacks);
        assertEquals(List.of(a, c), clear.kept());
        assertEquals(1, clear.leftOut().size());
        assertEquals(2_000, clear.leftOut().getFirst().midpointMillis());
        assertEquals(1.3, clear.leftOut().getFirst().snr(), 1e-9);
        assertTrue(clear.anyWeak());
        assertEquals("the weak sub-stack is not reportable, chosen or not", List.of(a, c), LinkedExport.reportable(List.of(a, b, c), stacks));
        var unticked = LinkedExport.clearOnly(List.of(a), stacks);
        assertEquals(List.of(a), unticked.kept());
        assertTrue("an unticked weak sub-stack leaves nothing out", unticked.leftOut().isEmpty());
        var none = LinkedExport.clearOnly(List.of(a, c), List.of());
        assertEquals(List.of(a, c), none.kept());
        assertTrue(!none.anyWeak());
    }

    private static SavedMeasurements.SavedSubStack subStack(MpcObservation o, double snr) {
        var s = new SavedMeasurements.SavedSubStack();
        s.midpointMillis = o.midpointMillis();
        s.snr = snr;
        s.observation = SavedMeasurements.SavedObservation.from(o);
        return s;
    }
}
