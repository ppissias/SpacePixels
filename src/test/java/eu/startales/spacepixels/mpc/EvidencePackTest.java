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
                "REPRODUCE.txt", "TEST_checksums.sha256", "README.txt",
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
            assertTrue(full.getEntry("TEST/REPRODUCE.txt") != null);
            assertTrue(full.getEntry("TEST/TEST_checksums.sha256") != null);
            assertNull("the zips are not zipped", full.getEntry("TEST/TEST_datapack.zip"));
            assertEquals(6, small.size());
            assertTrue(small.getEntry("TEST/TEST_astrometry_ADES.psv") != null);
            assertTrue(small.getEntry("TEST/REPRODUCE.txt") != null);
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

    /** REPRODUCE.txt and manifests/ record data sources, per-session 16-bit preparation, CLI commands and checksums. */
    @Test
    public void reproduceFileIncludesDataSourcesPreparationManifestsAndCliCommands() throws Exception {
        var base = pack();
        var cfg = new EvidencePack.DetectionSettings("2022-08-24_S29", "2022-08-24_S29_detection_config.json",
                "{\"detectionSigmaMultiplier\": 2.75}\n", "frame 2.75σ");
        var sDetected = new EvidencePack.SessionProvenance("2022-08-24_S29", 115, 115,
                "Frames aligned: every frame within 1.0 px", "unsigned 16-bit monochrome (linear), scale 65535",
                "Gaia DR3, fitted 2026-12-14, order-2 polynomial (applied), p90 0.25 px",
                "115 data-quality masks in dq_masks/; 8 derived excluded areas", "detected",
                "2022-08-24_S29_detection_config.json", "NONE", null, "offset", null, "dr3",
                "2022-08-24_S29_manifest.csv", "file,source_url,dq_mask_file,dq_mask_url\nc4d_1.fits,https://example.org/1,c4d_1_ood.fits,https://example.org/m1\n");
        var sRecovered = new EvidencePack.SessionProvenance("2022-08-22_S30", 3, 3,
                "Aligned with siril 1.4.4 into prepared 16-bit sequence", "unsigned 16-bit monochrome (linear), scale 65535",
                "Gaia DR3, fitted 2026-12-14, header WCS kept, p90 0.22 px",
                "3 data-quality masks in dq_masks/", "found along the orbit", null,
                "SIRIL", "siril 1.4.4", "offset", null, "dr3",
                "2022-08-22_S30_manifest.csv", "file,source_url\nc4d_2.fits,https://example.org/2\n");
        var found = new EvidencePack.FoundNight("2022-08-22_S30", "2022-08-22", "the nights it was detected on (2022-08-24)",
                TargetedSearch.FOUND, 3, 1000, 1, 15.0, 12.0, 1.0, List.of(3.0), TargetedSearch.CONTROLS_BESIDE,
                List.of(), null, List.of(), null);
        var o0 = base.objects().getFirst();
        var objWithFound = new EvidencePack.ObjectEvidence(o0.name(), o0.trkSub(), o0.orbit(), o0.nights(), o0.positions(),
                o0.notes(), List.of(found));
        var offsets = List.of(new EvidencePack.DatasetOffsets("2022 VR",
                new EvidencePack.OffsetStats(100, 5, 0.01, -0.02, 0.08, 0.07, 0.08, 0), null, List.of("2022-08-24_S29")));
        var repro = new EvidencePack.Reproduction("W84", "Download InstCal ooi and ood files from NOIRLab Astro Data Archive.",
                List.of(sDetected, sRecovered), "{\n  \"telescope\": { \"design\": \"Reflector\", \"aperture\": 4.0 }\n}\n");
        var pack = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(),
                base.about(), List.of(objWithFound), base.ades(), base.checks(), base.notes(), offsets, List.of(cfg), repro);

        File folder = temporary.newFolder("REPRO_FULL");
        EvidencePack.Written written = EvidencePack.write(pack, folder, new EvidencePack.Tools(null, null));

        File reproFile = new File(folder, "REPRODUCE.txt");
        File m1 = new File(folder, "manifests/2022-08-24_S29_manifest.csv");
        File m2 = new File(folder, "manifests/2022-08-22_S30_manifest.csv");
        File mpcCtx = new File(folder, "settings/mpc_context.json");
        File aboutFile = new File(folder, "settings/about.txt");
        File reproNotesFile = new File(folder, "settings/reproduce_notes.txt");
        assertTrue(reproFile.isFile() && m1.isFile() && m2.isFile());
        assertTrue(mpcCtx.isFile() && aboutFile.isFile() && reproNotesFile.isFile());

        String text = Files.readString(reproFile.toPath(), StandardCharsets.UTF_8);
        assertTrue(text, text.contains("<workspace>/"));
        assertTrue(text, text.contains("mpc_context.json"));
        assertTrue(text, text.contains("dq_masks/"));
        assertTrue(text, text.contains("dq_mask_url in manifests/2022-08-24_S29_manifest.csv"));
        assertTrue(text, text.contains("Download InstCal ooi and ood files from NOIRLab Astro Data Archive."));
        assertTrue(text, text.contains("manifests/2022-08-24_S29_manifest.csv (115 frames + 115 DQ masks)"));
        assertTrue(text, text.contains("spacepixels-cli init <workspace> --site W84"));
        assertTrue(text, text.contains("cp settings/mpc_context.json <workspace>/mpc_context.json"));
        assertTrue(text, text.contains("spacepixels-cli prepare 2022-08-24_S29 --workspace <workspace>"));
        assertTrue(text, text.contains("spacepixels-cli prepare 2022-08-22_S30 --siril <siril-cli> --workspace <workspace>"));
        assertTrue(text, text.contains("spacepixels-cli solve 2022-08-24_S29 2022-08-22_S30 --gaia dr3 --workspace <workspace>"));
        assertTrue(text, text.contains("spacepixels-cli detect 2022-08-24_S29 --profile settings/2022-08-24_S29_detection_config.json --auto-tune off --workspace <workspace>"));
        assertTrue(text, text.contains("spacepixels-cli recover --object A03 --session 2022-08-22_S30 --save --workspace <workspace>"));
        assertFalse("REPRODUCE.txt keeps no board commands for recovery", text.contains("board recovery"));
        assertTrue(text, text.contains("spacepixels-cli offsets 2022-08-24_S29 --sub-stacks --workspace <workspace> > offsets_2022_vr.json"));
        assertTrue(text, text.contains("--about settings/about.txt"));
        assertTrue(text, text.contains("--reproduce settings/reproduce_notes.txt"));
        assertTrue(text, text.contains("Alignment tool recorded in preparation.json: siril 1.4.4."));
        assertTrue(text, text.contains("sha256sum -c TEST_checksums.sha256"));

        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("REPRODUCE.txt") && html.contains("manifests/") && html.contains("mpc_context.json"));
        String readme = Files.readString(new File(folder, "README.txt").toPath(), StandardCharsets.UTF_8);
        assertTrue(readme.contains("REPRODUCE.txt") && readme.contains("manifests/") && readme.contains("mpc_context.json"));
        String sums = Files.readString(new File(folder, "TEST_checksums.sha256").toPath(), StandardCharsets.UTF_8);
        assertTrue(sums.contains(EvidencePack.sha256(reproFile) + "  REPRODUCE.txt"));
        assertTrue(sums.contains(EvidencePack.sha256(m1) + "  manifests/2022-08-24_S29_manifest.csv"));
        assertTrue(sums.contains(EvidencePack.sha256(mpcCtx) + "  settings/mpc_context.json"));
        try (ZipFile full = new ZipFile(written.full()); ZipFile small = new ZipFile(written.small())) {
            assertTrue(full.getEntry("TEST/REPRODUCE.txt") != null);
            assertTrue(full.getEntry("TEST/manifests/2022-08-24_S29_manifest.csv") != null);
            assertTrue(full.getEntry("TEST/settings/mpc_context.json") != null);
            assertTrue(full.getEntry("TEST/settings/about.txt") != null);
            assertTrue(full.getEntry("TEST/settings/reproduce_notes.txt") != null);
            assertTrue(small.getEntry("TEST/REPRODUCE.txt") != null);
            assertNull("manifests go only in the full datapack zip", small.getEntry("TEST/manifests/2022-08-24_S29_manifest.csv"));
        }
    }

    /** When orbital solutions are supplied, the pack renders 3D, top-down and edge-on PNGs and compares SpacePixels vs Find_Orb. */
    @Test
    public void rendersThreeOrbitViewsAndSolverComparisonInHtmlAndZip() throws Exception {
        EvidencePack.Pack base = pack();
        var o0 = base.objects().getFirst();
        var sp = new FindOrb.Orbit("2022-09-11T16:00:00Z", 2459834.167, 3.0906, null, 0.0489, null,
                8.43, null, 185.2, null, 210.4, null, 315.8, null, 2.9395, null,
                null, 0.06, 22, null, null, null, List.of(), null, 2460100.0);
        var fo = new FindOrb.Orbit("2022-09-11T16:00:00Z", 2459834.167, 3.0911, 0.0021, 0.0484, 0.0032,
                8.44, 0.05, 185.3, 0.2, 210.1, 0.8, 316.0, 0.9, 2.9415, 0.0040,
                18.55, 0.05, 22, 0.0, 1.942, 4.86, List.of(), "2025-11-17", 2460100.0);
        var solutions = new EvidencePack.OrbitSolutions(sp, List.of(sp), fo);
        var objWithOrbit = new EvidencePack.ObjectEvidence(o0.name(), o0.trkSub(), o0.orbit(), o0.nights(), o0.positions(),
                o0.notes(), o0.found(), o0.subStacks(), solutions);
        var p = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(),
                base.about(), List.of(objWithOrbit), base.ades(), base.checks(), base.notes());

        File folder = temporary.newFolder("ORBIT3D");
        EvidencePack.Written written = EvidencePack.write(p, folder, new EvidencePack.Tools(null, null));

        for (OrbitScene3D.ViewPreset preset : OrbitScene3D.ViewPreset.values()) {
            File png = EvidencePack.orbitPicture(folder, objWithOrbit, preset);
            assertTrue("expected 3D orbit image " + png.getName(), png.isFile() && png.length() > 1000);
        }
        String html = Files.readString(new File(folder, "TEST_summary.html").toPath(), StandardCharsets.UTF_8);
        assertTrue(html.contains("3D orbit (SpacePixels &amp; Find_Orb)"));
        assertTrue(html.contains("class=\"orbit-table\""));
        assertTrue(html.contains("<td>SpacePixels</td>"));
        assertTrue(html.contains("Find_Orb"));
        assertTrue(html.contains("3.0911\u2009±\u20090.0021"));
        assertTrue(html.contains("18.55") && html.contains("4.9") && html.contains("1.942"));
        assertTrue(html.contains("orbit-hero") && html.contains("orbit-pair"));
        assertTrue(html.contains("evidence-page"));

        try (ZipFile full = new ZipFile(written.full())) {
            assertTrue(full.getEntry("TEST/images/A03/A03_orbit_3d.png") != null);
            assertTrue(full.getEntry("TEST/images/A03/A03_orbit_top.png") != null);
            assertTrue(full.getEntry("TEST/images/A03/A03_orbit_edge.png") != null);
        }
    }

    /** Single-frame sessions use singular wording in REPRODUCE.txt and measure the recorded position directly. */
    @Test
    public void reproduceUsesSingularFrameWordAndNotesSingleFrameRecovery() throws Exception {
        EvidencePack.Pack base = pack();
        var o0 = base.objects().getFirst();
        Instant oneFrameTime = Instant.parse("2022-10-02T03:07:52.000Z");
        List<EvidencePack.Position> positions = new ArrayList<>(o0.positions());
        positions.add(new EvidencePack.Position(oneFrameTime, 349.54611, -3.16405, 0.12, 50,
                false, Double.NaN, Double.NaN, "2022B-297190", "A. Observer", Double.NaN, Double.NaN, "g", 5.5, List.of()));
        var foundOneFrame = new EvidencePack.FoundNight("2022-10-02_DESIRT_g_N10", "2022-10-02", "the detected nights",
                "not searched: 1 frame", 1, 0, 0, Double.NaN, null, Double.NaN, List.of(), "none", List.of(),
                null, List.of(new EvidencePack.LeftOut(oneFrameTime, 0.20, -0.15, 437.0)), "not searched");
        var obj = new EvidencePack.ObjectEvidence(o0.name(), o0.trkSub(), o0.orbit(), o0.nights(), positions,
                o0.notes(), List.of(foundOneFrame), o0.subStacks(), null);
        var sp = new EvidencePack.SessionProvenance("2022-10-02_DESIRT_g_N10", 1,
                "Already aligned (used in place)", null, null, null, "found along the orbit", null,
                "NONE", null, null, null, "DR3",
                "2022-10-02_DESIRT_g_N10_manifest.csv", "filename,url\nc4d_test.fits.fz,https://example.invalid/1\n");
        var p = new EvidencePack.Pack(base.key(), base.title(), base.subtitle(), base.preparedBy(), base.software(),
                base.about(), List.of(obj), base.ades(), base.checks(), base.notes(),
                List.of(), List.of(), new EvidencePack.Reproduction("W84", "Notes.", List.of(sp)));
        String text = EvidencePack.reproduce(p, true);
        assertTrue(text, text.contains("manifests/2022-10-02_DESIRT_g_N10_manifest.csv (1 frame)"));
        assertFalse(text, text.contains("(1 frames)"));
        assertTrue(text, text.contains("Single-/two-frame archival recovery (2022-10-02_DESIRT_g_N10)"));
        assertTrue(text, text.contains("spacepixels-cli object A03 --measure 2022-10-02_DESIRT_g_N10@349.546110,-3.164050 --workspace <workspace>"));
        assertFalse(text, text.contains("--no-search --workspace <workspace>"));
        assertFalse(text, text.contains("board recovery"));
    }
}
