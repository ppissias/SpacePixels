package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.fits.FitsFileInformation;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Data-quality masks become a session's derived excluded areas: the chip-edge band (with margin and drift) and
 * widened saturated areas, joined over frames, placed by the recorded registration or by sky solutions; interior bad
 * columns, cosmic rays and other values are not used, and drawn areas are kept.
 */
public class DataQualityAreasTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final int W = 300, H = 400;

    /** Through the registration Siril preparation records: frame 2 moved by (+10, -20) in the aligned frames. */
    @Test public void registrationPlacesEachFramesMask() throws Exception {
        File root = temporary.getRoot();
        File session = new File(root, "prep/aligned");
        assertTrue(session.mkdirs());
        Files.writeString(new File(root, "prep/preparation.json").toPath(), "{\"frames\":["
                + "{\"output\":\"aligned\\\\frame_000001.fit\",\"sourceToAligned\":[1,0,0,0,1,0,0,0,1]},"
                + "{\"output\":\"aligned\\\\frame_000002.fit\",\"sourceToAligned\":[1,0,10,0,1,-20,0,0,1]}]}");
        writeMasks(new File(root, DataQualityAreas.MASK_FOLDER), null, null);
        ExcludedAreas.save(session, new ExcludedAreas(W, H, List.of(new ExcludedArea(200, 200, 10, 10))));

        var outcome = DataQualityAreas.apply(session, frames(session, null));
        assertNotNull(outcome);
        assertEquals(2, outcome.framesWithMasks());
        assertTrue(outcome.message().contains("registration"));
        assertExpectedAreas(ExcludedAreas.load(session));
        assertNull("Areas derived once are not derived again", DataQualityAreas.apply(session, frames(session, null)));
    }

    /**
     * The masks are applied once: after the user removes every area (Remove all) or edits the derived ones, a later
     * import or detection does not derive them again; Refresh from masks does, keeping the drawn areas.
     */
    @Test public void masksAreAppliedOnceUntilRefreshed() throws Exception {
        File root = temporary.newFolder("once");
        File session = new File(root, "prepared_20261204_100000");
        assertTrue(session.mkdirs());
        Files.writeString(new File(session, "preparation.json").toPath(), "{\"frames\":["
                + "{\"output\":\"aligned/frame_000001.fit\",\"sourceToAligned\":[1,0,0,0,1,0,0,0,1]},"
                + "{\"output\":\"aligned/frame_000002.fit\",\"sourceToAligned\":[1,0,10,0,1,-20,0,0,1]}]}");
        writeMasks(new File(root, DataQualityAreas.MASK_FOLDER), null, null);
        var first = DataQualityAreas.apply(session, frames(session, null));
        assertNotNull(first);
        assertNotNull(first.message(), first.areas());
        ExcludedAreas applied = ExcludedAreas.load(session);
        assertTrue(applied.masksApplied());

        ExcludedAreas.save(session, applied.cleared());
        ExcludedAreas removed = ExcludedAreas.load(session);
        assertNotNull("the record survives removing every area", removed);
        assertTrue(removed.isEmpty());
        assertTrue(removed.masksApplied());
        assertNull("not derived again", DataQualityAreas.apply(session, frames(session, null)));

        ExcludedAreas drawn = removed.with(new ExcludedArea(200, 200, 10, 10));
        var refreshed = DataQualityAreas.refresh(session, frames(session, null), drawn);
        assertNotNull(refreshed);
        assertExpectedAreas(refreshed.areas());
        assertTrue(refreshed.areas().masksApplied());
        assertTrue("refresh saves nothing", ExcludedAreas.load(session).isEmpty());
    }

    /** preparation.json directly inside prepared_<timestamp> places each frame's mask without a parent wrapper folder. */
    @Test public void registrationInsidePreparedFolderPlacesEachFramesMask() throws Exception {
        File root = temporary.newFolder("inside_manifest");
        File session = new File(root, "prepared_20261202_192457");
        assertTrue(session.mkdirs());
        Files.writeString(new File(session, "preparation.json").toPath(), "{\"frames\":["
                + "{\"output\":\"aligned\\\\frame_000001.fit\",\"sourceToAligned\":[1,0,0,0,1,0,0,0,1]},"
                + "{\"output\":\"aligned\\\\frame_000002.fit\",\"sourceToAligned\":[1,0,10,0,1,-20,0,0,1]}]}");
        writeMasks(new File(root, DataQualityAreas.MASK_FOLDER), null, null);
        ExcludedAreas.save(session, new ExcludedAreas(W, H, List.of(new ExcludedArea(200, 200, 10, 10))));

        var outcome = DataQualityAreas.apply(session, frames(session, null));
        assertNotNull(outcome);
        assertNotNull(outcome.areas());
        assertEquals(2, outcome.framesWithMasks());
        assertTrue(outcome.message().contains("registration"));
        assertExpectedAreas(ExcludedAreas.load(session));
    }

    /** Through the masks' own sky solutions and the session's plate solution: the same areas as the registration. */
    @Test public void skySolutionsPlaceEachFramesMask() throws Exception {
        File root = temporary.getRoot();
        File session = new File(root, "aligned");
        assertTrue(session.mkdirs());
        // The mask of frame 2 sees the sky of session pixel (x + 10, y - 20) at its pixel (x, y).
        writeMasks(new File(root, DataQualityAreas.MASK_FOLDER), tan(150, 200), tan(140, 220));
        ExcludedAreas.save(session, new ExcludedAreas(W, H, List.of(new ExcludedArea(200, 200, 10, 10))));
        var outcome = DataQualityAreas.apply(session, frames(session, tan(150, 200)));
        assertNotNull(outcome);
        assertTrue(outcome.message().contains("plate solutions"));
        assertExpectedAreas(ExcludedAreas.load(session));
    }

    /** Without a recorded registration or a plate solution, nothing is derived and the message says why. */
    @Test public void masksThatCannotBePlacedAreReportedNotApplied() throws Exception {
        File root = temporary.getRoot();
        File session = new File(root, "aligned");
        assertTrue(session.mkdirs());
        writeMasks(new File(session, DataQualityAreas.MASK_FOLDER), null, null);
        var outcome = DataQualityAreas.apply(session, frames(session, null));
        assertNotNull(outcome);
        assertNull(outcome.areas());
        assertTrue(outcome.message().contains("Plate solve"));
        assertNull(ExcludedAreas.load(session));
        assertNull("No mask folder: nothing to do", DataQualityAreas.apply(temporary.newFolder("plain"), frames(session, null)));
    }

    /**
     * Edge band 5 px + margin 8 px, moved by frame 2's (+10, -20): left 23, right 13, bottom 13, top 33. The saturated
     * star (rim 98..106, 198..206) widened by the FWHM of 4 in both frames' places; the drawn area kept; the interior
     * bad column, the cosmic ray and the value-7 spot not excluded.
     */
    private static void assertExpectedAreas(ExcludedAreas areas) {
        assertNotNull(areas);
        List<ExcludedArea> derived = new ArrayList<>(), drawn = new ArrayList<>();
        for (int i = 0; i < areas.areas().size(); i++) (areas.isDerived(i) ? derived : drawn).add(areas.areas().get(i));
        assertEquals(List.of(new ExcludedArea(200, 200, 10, 10)), drawn);
        assertTrue(derived.contains(new ExcludedArea(0, 0, 23, H)));
        assertTrue(derived.contains(new ExcludedArea(W - 13, 0, 13, H)));
        assertTrue(derived.contains(new ExcludedArea(0, 0, W, 13)));
        assertTrue(derived.contains(new ExcludedArea(0, H - 33, W, 33)));
        assertTrue(derived.toString(), derived.contains(new ExcludedArea(94, 194, 17, 17)));
        assertTrue(derived.toString(), derived.contains(new ExcludedArea(104, 174, 17, 17)));
        assertEquals(derived.toString(), 6, derived.size());
        for (ExcludedArea a : derived) {
            assertFalse("Interior bad column", a.width() < W && a.x() <= 150 && a.x() + a.width() > 150 && a.height() > 100);
            assertFalse("Cosmic ray", a.x() <= 200 && a.x() + a.width() > 200 && a.y() <= 300 && a.y() + a.height() > 300 && a.width() < W);
        }
    }

    /** Two session frames with the identity cards masks are matched by, a FWHM of 4 px and an optional solution. */
    private static FitsFileInformation[] frames(File session, Map<String, String> wcs) {
        FitsFileInformation[] frames = new FitsFileInformation[2];
        for (int i = 0; i < 2; i++) {
            Map<String, String> header = new HashMap<>(Map.of("EXPNUM", String.valueOf(1000 + i), "DETPOS", "S29", "FWHM", "4.0",
                    "DATE-OBS", "2022-08-24T05:1" + i + ":00", "EXPTIME", "120"));
            if (wcs != null) header.putAll(wcs);
            String name = String.format("frame_%06d.fit", i + 1);
            frames[i] = new FitsFileInformation(new File(session, name).getPath(), name, true, W, H, header);
        }
        return frames;
    }

    /** A 1"/px TAN solution with the given reference pixel (FITS, 1-based) at RA 150, Dec 20. */
    private static Map<String, String> tan(double crpix1, double crpix2) {
        return Map.of("CTYPE1", "RA---TAN", "CTYPE2", "DEC--TAN", "CRPIX1", String.valueOf(crpix1), "CRPIX2", String.valueOf(crpix2),
                "CRVAL1", "150.0", "CRVAL2", "20.0", "CD1_1", String.valueOf(-1 / 3600.0), "CD1_2", "0.0", "CD2_1", "0.0",
                "CD2_2", String.valueOf(1 / 3600.0));
    }

    /** DECam-style masks of exposures 1000 and 1001: edge band, interior bad column, saturated star, cosmic ray, spot. */
    private static void writeMasks(File folder, Map<String, String> wcs1, Map<String, String> wcs2) throws Exception {
        assertTrue(folder.mkdirs());
        for (int i = 0; i < 2; i++) {
            int[][] m = new int[H][W];
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                if (x < 5 || y < 5 || x >= W - 5 || y >= H - 5 || x == 150) m[y][x] = 1;
            }
            for (int y = 198; y <= 206; y++) for (int x = 98; x <= 106; x++) m[y][x] = 4;
            for (int y = 200; y <= 204; y++) for (int x = 100; x <= 104; x++) m[y][x] = 3;
            for (int y = 299; y <= 301; y++) for (int x = 199; x <= 201; x++) m[y][x] = 5;
            m[100][250] = 7;
            try (Fits fits = new Fits()) {
                BasicHDU<?> hdu = Fits.makeHDU(m);
                hdu.getHeader().addValue("PRODTYPE", "dqmask", null);
                hdu.getHeader().addValue("INSTRUME", "DECam", null);
                hdu.getHeader().addValue("EXPNUM", 1000 + i, null);
                hdu.getHeader().addValue("DETPOS", "S29", null);
                Map<String, String> wcs = i == 0 ? wcs1 : wcs2;
                if (wcs != null) for (var card : wcs.entrySet()) {
                    if (card.getKey().startsWith("CTYPE")) hdu.getHeader().addValue(card.getKey(), card.getValue(), null);
                    else hdu.getHeader().addValue(card.getKey(), Double.parseDouble(card.getValue()), null);
                }
                fits.addHDU(hdu);
                fits.write(new File(folder, "c4d_0" + i + "_ood_VR_v1_S29.fits"));
            }
        }
    }
}
