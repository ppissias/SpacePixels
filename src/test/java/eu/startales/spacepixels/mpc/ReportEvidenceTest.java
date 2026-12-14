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
}
