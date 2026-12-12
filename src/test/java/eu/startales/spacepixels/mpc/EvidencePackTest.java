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
                true, -0.013, -0.016, "2019A-0001", "A. Observer", 24.31, 0.12));
        positions.add(new EvidencePack.Position(Instant.parse("2022-08-24T08:40:27.721Z"), 357.1109903, -1.7869862, 0.113, 120,
                false, Double.NaN, Double.NaN, "2019A-0001", "A. Observer, B. Observer", Double.NaN, Double.NaN));
        var object = new EvidencePack.ObjectEvidence("A03", "S082409", new EvidencePack.Orbit(2.61, 0.12, 5.4, "2022-08-26", 0.08),
                List.of(nightEvidence), positions, List.of("A note about A03."));
        return new EvidencePack.Pack("TEST", "Title", "Subtitle", "A. Person", "SpacePixels test", List.of("About the data."),
                List.of(object), "# version=2022\n", List.of("A check."), List.of("A note."));
    }

    @Test
    public void writesEveryFileWithoutExternalTools() throws Exception {
        File folder = temporary.newFolder("TEST");
        EvidencePack.Written written = EvidencePack.write(pack(), folder, new EvidencePack.Tools(null, null));
        for (String name : List.of("TEST_summary.html", "TEST_astrometry_ADES.psv", "TEST_positions.csv", "README.txt",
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
        assertTrue("no offset or magnitude when unknown", csv.get(2).endsWith(",,,,"));
        assertTrue(csv.get(0), csv.get(0).endsWith(",mag_G,rms_mag"));
        assertTrue(csv.get(1), csv.get(1).endsWith(",24.31,0.12"));
        assertTrue("the summary's median G and the position's G", html.contains("G (median)") && html.contains("24.3<")
                && html.contains("24.31 ± 0.12"));

        try (ZipFile full = new ZipFile(written.full()); ZipFile small = new ZipFile(written.small())) {
            assertTrue(full.getEntry("TEST/images/A03/A03_2022-08-24.gif") != null);
            assertTrue(full.getEntry("TEST/TEST_summary.html") != null);
            assertNull("the zips are not zipped", full.getEntry("TEST/TEST_datapack.zip"));
            assertEquals(4, small.size());
            assertTrue(small.getEntry("TEST/TEST_astrometry_ADES.psv") != null);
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
            positions.add(new EvidencePack.Position(Instant.parse(t), 4.7, 2.0, 0.1, 150, false, 0, 0, null, null, Double.NaN, Double.NaN));
        }
        var night = new EvidencePack.NightEvidence("s", null, null, null, null, "detected", 1, null);
        var object = new EvidencePack.ObjectEvidence("A07", "S103109", null, List.of(night, night, night), positions, List.of());
        assertEquals(List.of("2024-10-31/11-01", "2024-11-03"), EvidencePack.observingNights(object));
        assertEquals("2 nights (3 visits)", EvidencePack.nightsAndVisits(object));
    }
}
