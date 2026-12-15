package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.fits.FitsFileInformation;
import nom.tam.fits.Fits;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The evidence of an object from its report: the night's pictures from its own positions in the report's frames. */
public class ReportEvidenceTest {
    private static final long START = Instant.parse("2024-10-31T22:00:00Z").toEpochMilli();
    private static final int SIZE = 240, FRAMES = 8;

    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void aMovingObjectIsAPointAlongItsMotionAndTheNightIsDescribed() throws Exception {
        FitsFileInformation[] files = frames();
        List<ReportedObjects.Position> positions = new ArrayList<>();
        // frame 3 has no position (the track missed it): the pictures use only the object's own positions
        for (int k = 0; k < FRAMES; k++) if (k != 3) positions.add(new ReportedObjects.Position(k + 1, x(k), y(k), 3.0, 20.0));
        var object = new ReportedObjects.ReportedObject("T1", ReportedObjects.TRACK, ReportedObjects.NO_KNOWN_MATCH,
                List.of(), null, positions, null, null, null);
        var night = new ReportEvidence.NightInput("session", files, null, object, List.of(), null, null, "detected as a track");
        var pictures = ReportEvidence.pictures(night, 40, true);
        MotionStacks.Trio trio = pictures.night().trio();
        assertEquals(7, trio.frames());
        assertEquals("2024-10-31", pictures.night().date());
        assertEquals("7 frames", pictures.night().frames());
        assertEquals("VR", pictures.night().band());
        assertTrue("no plate solution: no scale", Double.isNaN(pictures.night().pixelScaleArcsec()));
        assertNull(pictures.night().north());
        int c = MotionStacks.TILE / 2;
        assertTrue("a point along the motion", trio.motion()[c][c] > trio.motion()[c][5] + 100);
        assertTrue("smeared on the stars", trio.sky()[c][c] < trio.motion()[c][c] - 30);
        assertNotNull(trio.snr());
        assertNotNull(pictures.steps());
    }

    @Test
    public void tooFewPositionsAreRefused() throws Exception {
        FitsFileInformation[] files = frames();
        var object = new ReportedObjects.ReportedObject("T2", ReportedObjects.TRACK, ReportedObjects.NO_KNOWN_MATCH, List.of(), null,
                List.of(new ReportedObjects.Position(1, x(0), y(0), 3.0, 20.0), new ReportedObjects.Position(2, x(1), y(1), 3.0, 20.0)),
                null, null, null);
        try {
            ReportEvidence.pictures(new ReportEvidence.NightInput("session", files, null, object, List.of(), null, null, "x"), 40, false);
            fail("two positions are not enough");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("fewer than three"));
        }
    }

    @Test
    public void thePathIsSpreadOverTheObjectsPositions() {
        FitsFileInformation[] files = new FitsFileInformation[100];
        List<ReportedObjects.Position> positions = new ArrayList<>();
        for (int k = 0; k < 100; k++) positions.add(new ReportedObjects.Position(k + 1, k, 0, null, null, null, 1000L * k, 0L));
        var object = new ReportedObjects.ReportedObject("FM1", ReportedObjects.FAINT_MOVER, ReportedObjects.NO_KNOWN_MATCH,
                List.of(), null, positions, null, null, null);
        var path = ReportEvidence.path(object, files, 10);
        assertEquals(10, path.size());
        assertEquals(0, path.getFirst().x(), 0);
        assertEquals(99, path.getLast().x(), 0);
        assertEquals(99_000L, path.getLast().millis());
    }

    private static double x(int k) {
        return 90 + 6 * k;
    }

    private static double y(int k) {
        return 110 + 2 * k;
    }

    /** Frames of sky 1000 with a fixed star and a source moving 6 px a frame, one a minute, 60 s exposures. */
    private FitsFileInformation[] frames() throws Exception {
        File folder = temporary.newFolder();
        FitsFileInformation[] files = new FitsFileInformation[FRAMES];
        Random random = new Random(7);
        for (int k = 0; k < FRAMES; k++) {
            short[][] pixels = new short[SIZE][SIZE];
            for (int row = 0; row < SIZE; row++) {
                for (int col = 0; col < SIZE; col++) {
                    double v = 1000 + 3 * random.nextGaussian() + 3000 * gauss(col - 150, row - 60) + 200 * gauss(col - x(k), row - y(k));
                    pixels[row][col] = (short) (Math.round(v) - 32768);
                }
            }
            File file = new File(folder, "f" + k + ".fit");
            try (Fits fits = new Fits()) {
                var hdu = Fits.makeHDU(pixels);
                hdu.getHeader().addValue("BZERO", 32768, null);
                fits.addHDU(hdu);
                fits.write(file);
            }
            var header = new HashMap<String, String>();
            header.put("DATE-OBS", Instant.ofEpochMilli(START + k * 60_000L).toString());
            header.put("EXPTIME", "60");
            header.put("FILTER", "VR DECam");
            files[k] = new FitsFileInformation(file.getPath(), file.getName(), true, SIZE, SIZE, header);
        }
        return files;
    }

    private static double gauss(double dx, double dy) {
        return Math.exp(-(dx * dx + dy * dy) / (2 * 1.5 * 1.5));
    }

    @Test
    public void reportsGiveTheSameInputAsAWorkspace() throws Exception {
        File workspace = temporary.newFolder("workspace");
        File detection = new File(workspace, "2022-08-24_field/prepared_1/detections_1");
        File recovery = new File(workspace, "2022-08-27_field/prepared_1/recovery_1");
        assertTrue(detection.mkdirs() && recovery.mkdirs());
        java.nio.file.Files.writeString(new File(recovery, "report-data.json").toPath(),
                "{ \"recovery\": { \"verdict\": \"found\", \"knownObjectsChecked\": true } }");
        java.nio.file.Files.writeString(new File(workspace, MpcContextFile.NAME).toPath(),
                "{ \"observers\": [ { \"sessions\": [\"2022-08-24_*\"], \"names\": [\"A. Observer\"], \"program\": \"P1\" } ] }");
        MpcObservation a = new MpcObservation(1, START, 60_000, 0, 0, 10.0, 0.0, 0.1, 0.1, "Gaia3", "");
        MpcObservation b = new MpcObservation(2, START + 3_600_000, 60_000, 0, 0, 10.01, 0.0, 0.1, 0.1, "Gaia3", "");
        MpcObservation c = new MpcObservation(3, START + 3 * 86_400_000L, 60_000, 0, 0, 10.5, 0.0, 0.1, 0.1, "Gaia3", "");
        var tracklet = new AdesPsv.Tracklet(null, null, "S000001", List.of(a, b, c));
        var input = ReportEvidence.input("A01", List.of(tracklet), List.of(
                new ReportEvidence.ReportNight(detection, "T9", List.of(a, b), null),
                new ReportEvidence.ReportNight(recovery, "R1", List.of(c), null)), List.of(), null, java.util.Map.of(), null, null, null, 0.22);
        assertEquals(java.util.Set.of("2022-08-24_field"), input.detected());
        assertEquals(List.of(a, b), input.detections().stream().map(OrbitDetermination.SitedObservation::observation).toList());
        assertEquals(1, input.places().size());
        assertEquals("2022-08-27_field", input.places().getFirst().session());
        assertEquals("2022-08-27_field", input.sessionOf().get(c));
        assertEquals(detection.getParentFile(), input.prepared().get("2022-08-24_field"));
        assertEquals("P1", input.observers().get("2022-08-24_field").program());
        assertNull(input.observers().get("2022-08-27_field"));
    }

    @Test
    public void packSelectionIncludesAllLinkedNightsForKnownAndDesignatedObjects() throws Exception {
        var site = new eu.startales.spacepixels.fits.ObservingSite(37.86, 23.76, 50, "FITS header");
        long night1 = START;
        long night2 = START + 3 * 86_400_000L;
        MpcObservation a1 = obs(1, night1, 337.70, -20.64);
        MpcObservation a2 = obs(2, night1 + 3_600_000L, 337.69, -20.65);
        MpcObservation b1 = obs(1, night2, 337.10, -20.90);
        MpcObservation b2 = obs(2, night2 + 3_600_000L, 337.09, -20.91);

        var known1 = linkedNight("night1", night1, "T1", ReportedObjects.KNOWN, List.of("2320"), List.of(a1, a2), site, null);
        var known2 = linkedNight("night2", night2, "T1", ReportedObjects.KNOWN, List.of("2320"), List.of(b1, b2), site, null);

        var both = ReportEvidence.packSelection("T1", known1, List.of(known2), site, false);
        assertEquals(2, both.tracklets().size());
        assertEquals("2320", both.tracklets().get(0).permID());
        assertEquals("2320", both.tracklets().get(1).permID());
        assertEquals(List.of(a1, a2), both.tracklets().get(0).observations());
        assertEquals(List.of(b1, b2), both.tracklets().get(1).observations());
        assertEquals(2, both.nights().size());
        assertTrue(both.problems().isEmpty());

        var single = ReportEvidence.packSelection("T1", known1, List.of(known2), site, true);
        assertEquals(1, single.tracklets().size());
        assertEquals(List.of(a1, a2), single.tracklets().getFirst().observations());
        assertEquals(1, single.nights().size());

        // MPC-designated object also includes every linked night in its own tracklet.
        var rec = new MpcRecords.Entry();
        rec.designation = "2024 AB1";
        var des1 = linkedNight("des1", night1, "T1", ReportedObjects.NO_KNOWN_MATCH, List.of(), List.of(a1, a2), site, rec);
        var des2 = linkedNight("des2", night2, "T1", ReportedObjects.NO_KNOWN_MATCH, List.of(), List.of(b1, b2), site, null);
        var desBoth = ReportEvidence.packSelection("T1", des1, List.of(des2), site, false);
        assertEquals(2, desBoth.tracklets().size());
        assertEquals("2024 AB1", desBoth.tracklets().get(0).provID());
        assertEquals("2024 AB1", desBoth.tracklets().get(1).provID());
        assertEquals(2, desBoth.nights().size());
    }

    @Test
    public void packSelectionCombinesUnidentifiedLinkedNightsAndDropsBlockedOrIncompatibleOnes() throws Exception {
        var site = new eu.startales.spacepixels.fits.ObservingSite(-30.17, -70.81, 2200, "Configuration panel");
        var otherSite = new eu.startales.spacepixels.fits.ObservingSite(37.86, 23.76, 50, "FITS header");
        long night1 = START;
        long night2 = START + 2 * 86_400_000L;
        long night3 = START + 4 * 86_400_000L;
        MpcObservation a1 = obs(1, night1, 10.0, 0.0);
        MpcObservation a2 = obs(2, night1 + 3_600_000L, 10.01, 0.0);
        MpcObservation b1 = obs(1, night2, 10.2, 0.1);
        MpcObservation b2 = obs(2, night2 + 3_600_000L, 10.21, 0.1);
        MpcObservation c1 = obs(1, night3, 10.4, 0.2);
        MpcObservation c2 = obs(2, night3 + 3_600_000L, 10.41, 0.2);

        // Exportable recovery linked to an unidentified detection is combined into one tracklet and both nights kept.
        var det = linkedNight("det1", night1, "T1", ReportedObjects.NO_KNOWN_MATCH, List.of(), List.of(a1, a2), site, null);
        var goodRec = linkedNight("rec_ok", night2, "R1", ReportedObjects.NO_KNOWN_MATCH, List.of(), List.of(b1, b2), site, null);
        java.nio.file.Files.writeString(new File(goodRec.night().report().folder(), "report-data.json").toPath(),
                "{ \"recovery\": { \"verdict\": \"found\", \"clearSubStacks\": 2, \"knownObjectsChecked\": true } }");

        var combined = ReportEvidence.packSelection("T1", det, List.of(goodRec), site, false);
        assertEquals(1, combined.tracklets().size());
        assertEquals(4, combined.tracklets().getFirst().observations().size());
        assertEquals(2, combined.nights().size());

        // Blocked recovery (knownObjectsChecked=false) and another-site night are excluded from both tracklets and nights.
        var blockedRec = linkedNight("rec_blocked", night3, "R1", ReportedObjects.NO_KNOWN_MATCH, List.of(), List.of(c1, c2), site, null);
        java.nio.file.Files.writeString(new File(blockedRec.night().report().folder(), "report-data.json").toPath(),
                "{ \"recovery\": { \"verdict\": \"found\", \"clearSubStacks\": 2, \"knownObjectsChecked\": false } }");
        var farNight = linkedNight("far", night2, "T1", ReportedObjects.KNOWN, List.of("2320"), List.of(b1, b2), otherSite, null);

        var filtered = ReportEvidence.packSelection("T1", det, List.of(blockedRec, farNight), site, false);
        assertEquals(1, filtered.tracklets().size());
        assertEquals(2, filtered.tracklets().getFirst().observations().size());
        assertEquals(1, filtered.nights().size());
        assertEquals(det.night().report().folder(), filtered.nights().getFirst().report());
        assertTrue(filtered.notes().stream().anyMatch(n -> n.contains("another site")));
        assertTrue(filtered.notes().stream().anyMatch(n -> n.contains("left out")));
    }

    private static MpcObservation obs(int frame, long millis, double ra, double dec) {
        return new MpcObservation(frame, millis, 180_000L, 100, 100, ra, dec, 0.2, 0.2, AstrometricReduction.GAIA_DR3, "");
    }

    private LinkedExport.Night linkedNight(String folderName, long startMillis, String objectId, String status,
                                           List<String> names, List<MpcObservation> observations,
                                           eu.startales.spacepixels.fits.ObservingSite site, MpcRecords.Entry record) throws Exception {
        File folder = temporary.newFolder(folderName);
        List<ReportedObjects.Position> positions = new ArrayList<>();
        for (int i = 0; i < observations.size(); i++) {
            MpcObservation o = observations.get(i);
            positions.add(new ReportedObjects.Position(o.frameNumber(), 100 + i * 5, 100 + i * 2, 3.0, 20.0, null, o.midpointMillis(), 180_000L));
        }
        var obj = new ReportedObjects.ReportedObject(objectId, ReportedObjects.TRACK, status, names, null, positions, null, null, null);
        var frames = List.of(new ReportedObjects.Frame("f1.fit", 100, 100, startMillis, 180_000L));
        var report = new ReportedObjects.Report(folder, frames, List.of(obj), 3.0);
        var night = new NightLinks.Night(report, null, site);
        return new LinkedExport.Night(night, obj, observations, observations, record);
    }
}
