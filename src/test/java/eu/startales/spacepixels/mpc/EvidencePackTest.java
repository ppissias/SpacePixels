package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.evidence.MotionStacks;
import eu.startales.spacepixels.evidence.SyntheticFrames;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The evidence pack's files without ffmpeg or a browser: the summary page with its pictures inside it, the ADES file,
 * the positions, the pictures and GIFs (which keep the mark's colour), the README and both zips, and what was left out.
 */
public class EvidencePackTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static EvidencePack.Pack pack() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Trio trio = MotionStacks.trio(frames, frames.path(), 3.5);
        MotionStacks.Steps steps = MotionStacks.steps(frames, frames.path(), 3.5);
        var night = new EvidencePictures.Night("2022-08-24", "05:13–09:56 UTC", "9 frames", "VR", "S29", trio, 0.263,
                new double[]{-1, 0}, new double[]{0, 1});
        var nightEvidence = new EvidencePack.NightEvidence("2022-08-24_field_S29", night, steps, "2019A-0001", "A. Observer",
                "detected", 2, "52.0″/h at 95°");
        List<EvidencePack.Position> positions = new ArrayList<>();
        positions.add(new EvidencePack.Position(Instant.parse("2022-08-24T05:52:58.469Z"), 357.1327035, -1.7882107, 0.113, 3960,
                true, -0.013, -0.016, "2019A-0001", "A. Observer", 24.31, 0.12, "VR", 16.4,
                List.of(new EvidencePack.SourceFrame("c4d_220824_051222.fit", "2022-08-24T05:12:22.149"),
                        new EvidencePack.SourceFrame("c4d_220824_051522.fit", "2022-08-24T05:15:22.150"))));
        positions.add(new EvidencePack.Position(Instant.parse("2022-08-24T08:40:27.721Z"), 357.1109903, -1.7869862, 0.113, 120,
                false, Double.NaN, Double.NaN, "2019A-0001", "A. Observer, B. Observer", Double.NaN, Double.NaN, null));
        var object = new EvidencePack.ObjectEvidence("A03", "S082409", new EvidencePack.Orbit(2.61, 0.12, 5.4, "2022-08-26", 0.08),
                List.of(nightEvidence), positions, List.of("A note about A03."));
        return new EvidencePack.Pack("TEST", "Title", "Subtitle", "A. Person", "SpacePixels test", List.of("About the data."),
                List.of(object), "# version=2022\n", List.of("A check."), List.of("A note."));
    }

    @Test
    public void writesEveryFileWithoutExternalTools() throws Exception {
        File folder = temporary.newFolder("TEST");
        EvidencePack.Written written = EvidencePack.write(pack(), folder, new EvidencePack.Tools(null, null));
        for (String name : List.of("TEST_summary.html", "TEST_astrometry_ADES.psv", "TEST_positions.csv",
                "TEST_checksums.sha256", "README.txt",
                "images/A03/A03_evidence.png", "images/A03/A03_nights.png", "images/A03/A03_2022-08-24.gif")) {
            assertTrue(name, new File(folder, name).isFile());
        }
        assertFalse(new File(folder, "TEST_summary.pdf").exists());
        assertTrue(written.leftOut().toString(), written.leftOut().stream().anyMatch(s -> s.contains("ffmpeg")));
        assertTrue(written.leftOut().toString(), written.leftOut().stream().anyMatch(s -> s.startsWith("PDF")));

        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue("pictures inside the page", html.contains("src=\"data:image/png;base64,"));
        assertFalse("no file links", html.contains("src=\"images/"));
        assertTrue(html.contains("A check.") && html.contains("A note about A03.") && html.contains("About the data."));

        List<String> csv = Files.readAllLines(new File(folder, "TEST_positions.csv").toPath());
        assertEquals(3, csv.size());
        assertTrue(csv.get(1), csv.get(1).startsWith("A03,S082409,2022-08-24T05:52:58.469Z,357.1327035,-1.7882107,0.113,3960,yes"));
        assertTrue("a cell with a comma is quoted", csv.get(2).contains("\"A. Observer, B. Observer\""));
        assertTrue("no offset, filter, magnitude or provenance when unknown", csv.get(2).endsWith(",,,,,,,,"));
        assertTrue(csv.get(0), csv.get(0).endsWith(",filter,mag_G,rms_mag,snr,frame_count,fits_files"));
        assertTrue(csv.get(1), csv.get(1).endsWith(",VR,24.31,0.12,16.4,2,c4d_220824_051222.fit (2022-08-24T05:12:22.149); c4d_220824_051522.fit (2022-08-24T05:15:22.150)"));
        assertTrue("the summary's median G and the position's G, each with its filter", html.contains("G (median, by filter)")
                && html.contains("24.3 (VR)<") && html.contains("24.31 ± 0.12 (VR)") && html.contains("Gaia G-referenced"));
        assertTrue("the provenance table lists per-position filter, S/N, stack count and source FITS files",
                html.contains("Position provenance")
                        && html.contains("sub-stack (2 frames)")
                        && html.contains("single frame")
                        && html.contains("16.4")
                        && html.contains("c4d_220824_051222.fit (2022-08-24T05:12:22.149); c4d_220824_051522.fit (2022-08-24T05:15:22.150)"));

        try (ZipFile full = new ZipFile(written.full()); ZipFile small = new ZipFile(written.small())) {
            assertTrue(full.getEntry("TEST/images/A03/A03_2022-08-24.gif") != null);
            assertTrue(full.getEntry("TEST/TEST_summary.html") != null);
            assertTrue(full.getEntry("TEST/TEST_checksums.sha256") != null);
            assertNull("the zips are not zipped", full.getEntry("TEST/TEST_datapack.zip"));
            assertEquals(5, small.size());
            assertTrue(small.getEntry("TEST/TEST_astrometry_ADES.psv") != null);
            assertTrue(small.getEntry("TEST/TEST_checksums.sha256") != null);
        }
        assertEquals(EvidencePack.sha256(new File(folder, "TEST_astrometry_ADES.psv")),
                written.checksums().get("TEST_astrometry_ADES.psv"));
        assertTrue(html.contains("<h2>Reproducibility</h2>")
                && html.contains(written.checksums().get("TEST_astrometry_ADES.psv")));
    }

    /**
     * A night found along the orbit gets its own part of the object's section: the search from the detected nights with
     * every control's signal-to-noise, a picture of the place found beside the control places (the controls drawn with
     * the found place's noise, so noise alone stays dark), and its positions against the orbit fitted without it.
     */
    @Test
    public void aNightFoundAlongTheOrbitShowsItsControlsAndAFitWithoutIt() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        List<float[][]> stacks = new ArrayList<>();
        stacks.add(MotionStacks.trio(frames, frames.path(), 3.5).motion());
        for (int shift : new int[]{180, -120}) {
            List<MotionStacks.Point> control = frames.path().stream()
                    .map(p -> new MotionStacks.Point(p.x(), p.y() + shift, p.millis())).toList();
            stacks.add(MotionStacks.trio(frames, control, 3.5).motion());
        }
        var leftOut = List.of(new EvidencePack.LeftOut(Instant.parse("2022-08-22T04:53:07.857Z"), 0.164, -0.092, 1.77),
                new EvidencePack.LeftOut(Instant.parse("2022-08-22T05:03:03.254Z"), 0.073, -0.093, 1.77));
        var found = new EvidencePack.FoundNight("2022-08-22_field_S30", "2022-08-22", "the nights it was detected on (2022-08-24)",
                TargetedSearch.FOUND, 3, 13957, 1, 34.99, 16.7, 3.02, List.of(3.28, 4.28), TargetedSearch.CONTROLS_BESIDE, stacks,
                new EvidencePack.Orbit(3.10, 0.057, 8.34, "2022-08-26", 0.065), leftOut, null);
        var base = pack();
        var o = base.objects().getFirst();
        var object = new EvidencePack.ObjectEvidence(o.name(), o.trkSub(), o.orbit(), o.nights(), o.positions(), o.notes(), List.of(found));
        var pack = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(), base.about(),
                List.of(object), base.ades(), base.checks(), base.notes());
        File folder = temporary.newFolder("FOUND");
        EvidencePack.write(pack, folder, new EvidencePack.Tools(null, null));

        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(html, html.contains("2022-08-22: found along the orbit"));
        assertTrue(html, html.contains("predicted from the nights it was detected on (2022-08-24) alone was searched in 3 frames"));
        assertTrue(html, html.contains("13,957 places") && html.contains("signal-to-noise ratio of 16.7, 3.02″ from the prediction"));
        assertTrue(html, html.contains("at 2 control places beside the searched region, with as many places tried, reaches 3.3, 4.3."));
        assertTrue(html, html.contains("Fitted without this night: a = 3.10 AU") && html.contains("+0.16″, -0.09″") && html.contains("1.77″"));

        BufferedImage strip = ImageIO.read(new File(folder, "images/A03/A03_2022-08-22_search.png"));
        int side = MotionStacks.TILE * 2, gap = 6, head = strip.getHeight() - side;
        assertEquals(3 * side + 2 * gap, strip.getWidth());
        int foundCentre = strip.getRGB(side / 2, head + side / 2) & 0xFF;
        for (int c = 1; c < 3; c++) {
            int controlCentre = strip.getRGB(c * (side + gap) + side / 2, head + side / 2) & 0xFF;
            assertTrue("control " + c + ": " + controlCentre + " vs found " + foundCentre, controlCentre < foundCentre - 60);
        }
    }

    @Test
    public void gifsKeepTheMarksColour() throws Exception {
        File folder = temporary.newFolder("GIF");
        EvidencePack.write(pack(), folder, new EvidencePack.Tools(null, null));
        BufferedImage first = ImageIO.read(new File(folder, "images/A03/A03_2022-08-24.gif"));
        int mark = EvidencePictures.MARK.getRGB() & 0xFFFFFF, marks = 0;
        for (int y = 0; y < first.getHeight(); y++) {
            for (int x = 0; x < first.getWidth(); x++) if ((first.getRGB(x, y) & 0xFFFFFF) == mark) marks++;
        }
        assertTrue("mark pixels: " + marks, marks > 20);
    }

    @Test
    public void namedToolsThatAreNotThereAreNotUsed() {
        File missing = new File(temporary.getRoot(), "no-such-program.exe");
        assertNull(EvidencePack.findFfmpeg(missing));
        assertNull(EvidencePack.findBrowser(missing));
    }

    @Test
    public void nightsAcrossMidnightMakeFileNames() {
        assertEquals("2024-10-31_11-01", EvidencePack.fileDate("2024-10-31/11-01"));
    }

    /** Positions within eight hours are one night: two visits of a night count once, and midnight UTC does not split it. */
    @Test
    public void nightsComeFromThePositions() {
        List<EvidencePack.Position> positions = new ArrayList<>();
        for (String t : List.of("2024-10-31T23:58:00Z", "2024-11-01T00:46:33Z", "2024-11-01T04:20:00Z", "2024-11-03T00:55:29Z",
                "2024-11-03T03:43:00Z")) {
            positions.add(new EvidencePack.Position(Instant.parse(t), 4.7, 2.0, 0.1, 150, false, 0, 0, null, null, Double.NaN, Double.NaN, null));
        }
        var night = new EvidencePack.NightEvidence("s", null, null, null, null, "detected", 1, null);
        var object = new EvidencePack.ObjectEvidence("A07", "S103109", null, List.of(night, night, night), positions, List.of());
        assertEquals(List.of("2024-10-31/11-01", "2024-11-03"), EvidencePack.observingNights(object));
        assertEquals("2 nights (3 visits)", EvidencePack.nightsAndVisits(object));
    }

    /**
     * Magnitudes are summarized per filter, never mixed; a colour pairs each magnitude in the bluer filter with the
     * nearest in the redder one within 20 minutes, weighted by their uncertainties; unknown filters and unpaired
     * magnitudes are left out of it.
     */
    @Test
    public void magnitudesStayApartByFilterAndGiveAColour() {
        List<EvidencePack.Position> positions = new ArrayList<>();
        Object[][] rows = {
                {"2024-11-01T00:58:00Z", "i", 23.6, 0.2}, {"2024-11-01T01:04:00Z", "r", 24.2, 0.2},
                {"2024-11-01T02:20:00Z", "i", 23.9, 0.2}, {"2024-11-01T02:23:00Z", "r", 24.1, 0.1},
                {"2024-11-01T03:40:00Z", "r", 24.4, 0.2}, {"2024-11-03T01:00:00Z", "r", 24.0, 0.2},
                {"2024-11-03T02:00:00Z", null, 25.0, 0.2}};
        for (Object[] r : rows) {
            positions.add(new EvidencePack.Position(Instant.parse((String) r[0]), 4.7, 2.0, 0.1, 150, true, 0, 0, null, null,
                    (Double) r[2], (Double) r[3], (String) r[1]));
        }
        var object = new EvidencePack.ObjectEvidence("A10", "S10310C", null, List.of(), positions, List.of());
        var medians = EvidencePack.medianMagnitudes(object);
        assertEquals(List.of("i", "r", "?"), List.copyOf(medians.keySet()));
        assertEquals(23.75, medians.get("i"), 1e-9);
        assertEquals(24.15, medians.get("r"), 1e-9);
        var colours = EvidencePack.colours(object);
        assertEquals(1, colours.size());
        var ri = colours.getFirst();
        assertEquals("r", ri.first());
        assertEquals("i", ri.second());
        assertEquals(2, ri.pairs());
        double w1 = 1 / (0.08), w2 = 1 / (0.05);
        assertEquals((w1 * 0.6 + w2 * 0.2) / (w1 + w2), ri.value(), 1e-9);
        assertEquals(1 / Math.sqrt(w1 + w2), ri.error(), 1e-9);
        assertTrue(ri.text(), ri.text().startsWith("r − i = +0.35 ± 0.18 (2 pairs)"));
    }

    /** Each reported sub-stack gets its own labelled PNG (even when two filters share a timestamp second) and appears in HTML and the full zip. */
    @Test
    public void reportedSubStacksGetIndividualLabelledPictures() throws Exception {
        SyntheticFrames frames = new SyntheticFrames(9, 150, 145, 10, 1, 20);
        MotionStacks.Trio trio = MotionStacks.trio(frames, frames.path(), 3.5);
        var night = new EvidencePictures.Night("2024-11-01", "00:00–04:20 UTC", "9 frames", "r", "N4", trio, 0.263,
                new double[]{-1, 0}, new double[]{0, 1});
        Instant sameSecond = Instant.parse("2024-11-01T03:42:56.909Z");
        Instant sameSecondOtherFilter = Instant.parse("2024-11-01T03:42:56.963Z");
        List<EvidencePack.SubStackPicture> subStacks = List.of(
                new EvidencePack.SubStackPicture(sameSecond, "r", 12.3, 13, true, trio.clean(), night),
                new EvidencePack.SubStackPicture(sameSecondOtherFilter, "i", 9.3, 14, false, trio.motion(), night));
        var base = pack();
        var o = base.objects().getFirst();
        var object = new EvidencePack.ObjectEvidence(o.name(), o.trkSub(), o.orbit(), o.nights(), o.positions(), o.notes(),
                List.of(), subStacks);
        var pack = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(), base.about(),
                List.of(object), base.ades(), base.checks(), base.notes());
        File folder = temporary.newFolder("SUBSTACKS");
        EvidencePack.Written written = EvidencePack.write(pack, folder, new EvidencePack.Tools(null, null));

        File p1 = new File(folder, "images/A03/A03_substack_01_2024-11-01_034256.png");
        File p2 = new File(folder, "images/A03/A03_substack_02_2024-11-01_034256.png");
        assertTrue(p1.isFile());
        assertTrue(p2.isFile());
        BufferedImage img1 = ImageIO.read(p1);
        BufferedImage img2 = ImageIO.read(p2);
        assertEquals(MotionStacks.TILE * 3 + 16, img1.getWidth());
        assertTrue("stars-not-removed note adds a third label line", img2.getHeight() > img1.getHeight());
        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Reported sub-stacks") && html.contains("A03 sub-stack 2024-11-01 03:42:56 UTC"));
        try (ZipFile full = new ZipFile(written.full())) {
            assertTrue(full.getEntry("TEST/images/A03/A03_substack_01_2024-11-01_034256.png") != null);
            assertTrue(full.getEntry("TEST/images/A03/A03_substack_02_2024-11-01_034256.png") != null);
        }
    }

    /** Known-asteroid O − C statistics render as a table under Checks for each dataset. */
    @Test
    public void knownAsteroidOffsetsTableAppearsUnderChecks() throws Exception {
        var base = pack();
        List<EvidencePack.DatasetOffsets> offsets = List.of(
                new EvidencePack.DatasetOffsets("2024 r",
                        new EvidencePack.OffsetStats(264, 7, -0.01, 0.01, 0.08, 0.09, 0.09, 0),
                        new EvidencePack.OffsetStats(30, 7, -0.02, 0.02, 0.04, 0.04, 0.05, 0)),
                new EvidencePack.DatasetOffsets("2024 i",
                        new EvidencePack.OffsetStats(137, 5, -0.01, 0.00, 0.10, 0.07, 0.08, 0),
                        null));
        var pack = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(), base.about(),
                base.objects(), base.ades(), base.checks(), base.notes(), offsets);
        File folder = temporary.newFolder("OFFSETS");
        EvidencePack.write(pack, folder, new EvidencePack.Tools(null, null));
        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Absolute astrometry: known asteroids vs JPL Horizons (O − C)"));
        assertTrue(html.contains("2024 r") && html.contains("264 (7 objects)") && html.contains("-0.01″, +0.01″")
                && html.contains("0.08″, 0.09″") && html.contains("30 (7 objects)") && html.contains("0.04″, 0.04″"));
        assertTrue(html.contains("2024 i") && html.contains("137 (5 objects)"));
    }

    /** Reproducibility includes per-session detection_config.json under settings/, HTML table and SHA-256 checksums. */
    @Test
    public void reproducibilityWritesDetectionSettingsAndSha256Checksums() throws Exception {
        var base = pack();
        var cfg = new EvidencePack.DetectionSettings("2024-11-01_r", "2024-11-01_r_detection_config.json",
                "{\"detectionSigmaMultiplier\": 2.75}\n", "frame 2.75σ / grow 2.00σ / 9 px");
        var pack = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(), base.about(),
                base.objects(), base.ades(), base.checks(), base.notes(), List.of(), List.of(cfg));
        File folder = temporary.newFolder("REPRO");
        EvidencePack.Written written = EvidencePack.write(pack, folder, new EvidencePack.Tools(null, null));

        File cfgFile = new File(folder, "settings/2024-11-01_r_detection_config.json");
        assertTrue(cfgFile.isFile());
        String cfgHash = EvidencePack.sha256(cfgFile);
        assertEquals(64, cfgHash.length());
        assertEquals(cfgHash, written.checksums().get("settings/2024-11-01_r_detection_config.json"));
        String sums = Files.readString(new File(folder, "TEST_checksums.sha256").toPath(), StandardCharsets.UTF_8);
        assertTrue(sums.contains(cfgHash + "  settings/2024-11-01_r_detection_config.json"));
        assertTrue(sums.contains(written.checksums().get("TEST_summary.html") + "  TEST_summary.html"));
        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Detection settings") && html.contains("frame 2.75σ / grow 2.00σ / 9 px")
                && html.contains(cfgHash));
        try (ZipFile full = new ZipFile(written.full())) {
            assertTrue(full.getEntry("TEST/settings/2024-11-01_r_detection_config.json") != null);
        }
    }
}
