/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.transients.SavedFramesFixture;
import eu.startales.spacepixels.transients.TransientRequest;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Dialog state, validation and guarded cleanup for fixed-camera transients. */
public class FixedCameraTransientsConfigTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void acceptsOriginalRgbFitsWithoutSiril() throws Exception {
        File folder = temporary.newFolder();
        try (var fits = new nom.tam.fits.Fits()) {
            fits.addHDU(nom.tam.fits.Fits.makeHDU(new short[3][24][32]));
            fits.write(new File(folder, "camera.fits"));
        }
        var facts = FixedCameraTransientsConfig.probeFolder(folder, null, null);
        assertTrue(facts.errors.isEmpty());
        assertTrue(facts.hasStandardImages);
        assertEquals(null, facts.noReadableError);
        assertEquals("FITS", facts.frameSets.get(0).format);
        assertEquals(32, facts.frameWidth);
        assertEquals(24, facts.frameHeight);
    }

    private static void writeJpeg(File file, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        ImageIO.write(image, "jpg", file);
    }

    private static void writeText(File file, String text) throws Exception {
        Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
    }

    /** Minimal little-endian TIFF RAW with EXIF PixelX/Y dimensions and no capture time. */
    private static void writeRawHeader(File file, int fullWidth, int fullHeight) throws Exception {
        byte[] b = new byte[64];
        b[0] = 'I';
        b[1] = 'I';
        b[2] = 42;
        b[4] = 8; // IFD0 at 8
        b[8] = 1; // one IFD0 entry
        b[10] = 0x69; // ExifIFD 0x8769
        b[11] = (byte) 0x87;
        b[12] = 4;
        b[16] = 1;
        b[18] = 26;
        b[26] = 2; // EXIF IFD: PixelXDimension and PixelYDimension
        int p = 28;
        b[p] = 0x02;
        b[p + 1] = (byte) 0xA0;
        b[p + 2] = 4;
        b[p + 4] = 1;
        b[p + 8] = (byte) fullWidth;
        p += 12;
        b[p] = 0x03;
        b[p + 1] = (byte) 0xA0;
        b[p + 2] = 4;
        b[p + 4] = 1;
        b[p + 8] = (byte) fullHeight;
        Files.write(file.toPath(), b);
    }

    @Test
    public void buildsRequestFromDialogState() throws Exception {
        File source = temporary.newFolder("source");
        writeJpeg(new File(source, "frame_1.jpg"), 32, 24);
        File output = temporary.newFolder("out");
        File exclude = temporary.newFile("excluded_areas.json");
        writeText(exclude, "{\"width\":32,\"height\":24,\"areas\":[{\"x\":1,\"y\":2,\"width\":3,\"height\":4}]}");
        CameraSettings settings = new CameraSettings();
        settings.streakSigma = 8.0;
        settings.pointFlashesEnabled = true;
        settings.minStreakLengthPx = 22.0;
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, output, exclude, "", settings,
                true, AutoTuneProfile.HIGH, 2.5, false);
        assertTrue(config.check().errors.toString(), config.check().ok());
        FixedCameraTransientsConfig.Check check = config.check();
        assertEquals(32, check.frameWidth);
        assertEquals(24, check.frameHeight);
        TransientRequest request = config.toRequest(output);
        assertEquals(source, request.folder);
        assertEquals(output, request.outputFolder);
        assertEquals(exclude, request.excludeFile);
        assertEquals(AutoTuneProfile.HIGH, request.autoTuneLevel);
        assertEquals(2.5, request.autoTunePointTarget, 1e-9);
        assertFalse(request.measureSensitivity);
        assertFalse(request.again);
        assertTrue(request.overrideStreakSigma);
        assertFalse(request.overrideStreakTrackSigma);
        assertEquals(8.0, request.cameraSettings.streakSigma, 1e-9);
        assertEquals(22.0, request.cameraSettings.minStreakLengthPx, 1e-9);
    }

    @Test
    public void rawFilesWithoutSirilAreReported() throws Exception {
        File rawOnly = temporary.newFolder("raw_only");
        writeText(new File(rawOnly, "frame.CR2"), "raw");
        FixedCameraTransientsConfig rawConfig = new FixedCameraTransientsConfig(rawOnly, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check rawCheck = rawConfig.check();
        assertTrue(rawCheck.rawFilesPresent);
        assertTrue(rawCheck.rawWillSkip);
        assertFalse(rawCheck.ok());
        assertTrue(rawCheck.errors.toString(), rawCheck.errors.get(0).contains("Siril"));

        File mixed = temporary.newFolder("mixed");
        writeJpeg(new File(mixed, "frame_1.jpg"), 32, 24);
        writeText(new File(mixed, "frame_2.CR2"), "raw");
        FixedCameraTransientsConfig mixedConfig = new FixedCameraTransientsConfig(mixed, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check mixedCheck = mixedConfig.check();
        assertTrue(mixedCheck.rawFilesPresent);
        assertTrue(mixedCheck.rawWillSkip);
        assertTrue(mixedCheck.ok());
        assertTrue(mixedCheck.warnings.toString(), mixedCheck.warnings.get(0).contains("skipped"));
    }

    @Test
    public void exclusionsSizeMismatchIsRejected() throws Exception {
        File source = temporary.newFolder("size_source");
        writeJpeg(new File(source, "frame_1.jpg"), 32, 24);
        File exclude = temporary.newFile("wrong_size.json");
        writeText(exclude, "{\"width\":100,\"height\":80,\"areas\":[]}");
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, exclude, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check check = config.check();
        assertFalse(check.ok());
        assertTrue(check.errors.toString(), check.errors.get(0).contains("100x80"));
        assertTrue(check.errors.toString(), check.errors.get(0).contains("32x24"));
    }

    @Test
    public void rawExclusionsSizeMismatchIsOnlyAWarning() throws Exception {
        File source = temporary.newFolder("raw_size_source");
        writeRawHeader(new File(source, "frame_1.NEF"), 64, 48);
        File siril = temporary.newFile("siril-cli.exe");
        writeText(siril, "x");
        File exclude = temporary.newFile("raw_wrong_size.json");
        writeText(exclude, "{\"width\":100,\"height\":80,\"areas\":[]}");
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, exclude,
                siril.getAbsolutePath(), new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check check = config.check();
        assertTrue(check.errors.toString(), check.ok());
        assertEquals(32, check.frameWidth);
        assertEquals(24, check.frameHeight);
        boolean found = false;
        for (String w : check.warnings) {
            if (w.contains("100x80") && w.contains("approximate") && w.contains("after decoding")) found = true;
        }
        assertTrue(check.warnings.toString(), found);
    }

    @Test
    public void mixedFolderWithStandardImagesKeepsExactExclusionsCheck() throws Exception {
        File source = temporary.newFolder("jpeg_with_raw_size");
        writeJpeg(new File(source, "frame_1.jpg"), 32, 24);
        writeRawHeader(new File(source, "frame_2.NEF"), 64, 48);
        File exclude = temporary.newFile("mixed_wrong_size.json");
        writeText(exclude, "{\"width\":100,\"height\":80,\"areas\":[]}");
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, exclude, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check check = config.check();
        assertFalse(check.ok());
        assertTrue(check.errors.toString(), check.errors.get(0).contains("Mixed frame sizes or types"));
        // Choosing the largest set (the JPEG here) still checks the exclusions against the exact 32x24 size.
        FixedCameraTransientsConfig largest = new FixedCameraTransientsConfig(source, null, exclude, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true, true);
        FixedCameraTransientsConfig.Check chosen = largest.check();
        assertFalse(chosen.ok());
        assertTrue(chosen.usingLargestSet);
        assertTrue(chosen.errors.toString(), chosen.errors.get(0).contains("100x80"));
        assertTrue(chosen.errors.toString(), chosen.errors.get(0).contains("32x24"));
    }

    @Test
    public void mixedRawAndJpegSuggestsUsingTheLargestSet() throws Exception {
        File source = temporary.newFolder("raw_jpeg_copies");
        writeJpeg(new File(source, "frame_1.jpg"), 32, 24);
        writeRawHeader(new File(source, "frame_2.NEF"), 60, 40);
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check check = config.check();
        assertFalse(check.ok());
        String error = check.errors.get(0);
        assertTrue(error, error.contains("1 frame 32x24 JPEG (frame_1.jpg)"));
        assertTrue(error, error.contains("1 frame 30x20 NEF (frame_2.NEF)"));
        assertTrue(error, error.contains("Use only the largest set (1 frame 32x24 JPEG), excluding the other 1 frame"));
        assertTrue(error, error.contains("RAW and JPEG copies of the same shots? Move one set out."));
    }

    @Test
    public void mixedRawHeaderSizesAreRejected() throws Exception {
        File source = temporary.newFolder("mixed_raw_sizes");
        writeRawHeader(new File(source, "frame_1.NEF"), 64, 48);
        writeRawHeader(new File(source, "frame_2.NEF"), 60, 40);
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check check = config.check();
        assertFalse(check.ok());
        assertTrue(check.errors.toString(), check.errors.get(0).contains("Mixed frame sizes"));
        assertTrue(check.errors.toString(), check.errors.get(0).contains("32x24"));
        assertTrue(check.errors.toString(), check.errors.get(0).contains("30x20"));
        assertTrue(check.errors.toString(), check.errors.get(0).contains("Use only the largest set (1 frame 32x24 NEF)"));
    }

    @Test
    public void largestSetChoiceExcludesSmallerSetsFromTheRequest() throws Exception {
        File source = temporary.newFolder("largest_set_choice");
        writeJpeg(new File(source, "a_small.jpg"), 16, 12);
        writeJpeg(new File(source, "b.jpg"), 32, 24);
        writeJpeg(new File(source, "c.jpg"), 32, 24);
        File output = temporary.newFolder("largest_set_output");
        FixedCameraTransientsConfig rejected = new FixedCameraTransientsConfig(source, output, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        FixedCameraTransientsConfig.Check rejectedCheck = rejected.check();
        assertFalse(rejectedCheck.ok());
        assertTrue(rejectedCheck.errors.get(0), rejectedCheck.errors.get(0).contains("2 frames 32x24 JPEG"));
        assertEquals(2, rejectedCheck.largestSet.size());

        FixedCameraTransientsConfig chosen = new FixedCameraTransientsConfig(source, output, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true, true);
        FixedCameraTransientsConfig.Check check = chosen.check();
        assertTrue(check.errors.toString(), check.ok());
        assertTrue(check.usingLargestSet);
        assertEquals(Set.of("a_small.jpg"), check.excludedFileNames);
        assertEquals(32, check.frameWidth);
        assertEquals(24, check.frameHeight);
        assertTrue(check.warnings.toString(), check.warnings.get(0).contains("Using only the largest set (2 frames 32x24 JPEG); 1 other frame will be excluded."));
        TransientRequest request = chosen.toRequest(output, check.excludedFileNames);
        assertEquals(Set.of("a_small.jpg"), request.excludedFileNames);
    }

    @Test
    public void mixedTypesOfTheSameSizeAlsoSuggestTheLargestSet() throws Exception {
        File source = temporary.newFolder("mixed_types_same_size");
        writeJpeg(new File(source, "a.jpg"), 32, 24);
        writeJpeg(new File(source, "b.jpg"), 32, 24);
        ImageIO.write(new BufferedImage(32, 24, BufferedImage.TYPE_BYTE_GRAY), "png", new File(source, "c.png"));
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true, true);
        FixedCameraTransientsConfig.Check check = config.check();
        assertTrue(check.errors.toString(), check.ok());
        assertTrue(check.usingLargestSet);
        assertEquals(Set.of("c.png"), check.excludedFileNames);
        assertEquals("JPEG", check.largestSet.format);
    }

    @Test
    public void largestRawSetNeedsSirilAndExcludesASmallerStandardSet() throws Exception {
        File source = temporary.newFolder("raw_largest_no_siril");
        writeRawHeader(new File(source, "frame_1.NEF"), 64, 48);
        writeRawHeader(new File(source, "frame_2.NEF"), 64, 48);
        writeJpeg(new File(source, "small.jpg"), 16, 12);
        FixedCameraTransientsConfig noSiril = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true, true);
        FixedCameraTransientsConfig.Check refused = noSiril.check();
        assertFalse(refused.ok());
        assertTrue(refused.errors.toString(), refused.errors.get(0).contains("largest set is camera RAW"));

        File siril = temporary.newFile("siril-cli.exe");
        writeText(siril, "x");
        FixedCameraTransientsConfig withSiril = new FixedCameraTransientsConfig(source, null, null,
                siril.getAbsolutePath(), new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true, true);
        FixedCameraTransientsConfig.Check check = withSiril.check();
        assertTrue(check.errors.toString(), check.ok());
        assertTrue(check.rawFilesPresent);
        assertFalse(check.rawWillSkip);
        assertEquals(2, check.rawFileCount);
        assertTrue(check.excludedFileNames.contains("small.jpg"));
    }

    /**
     * RAW files converted in an earlier run need no Siril: the check counts them, names their folder, decodes or
     * skips only the rest, and refuses the folder of saved frames itself as the source.
     */
    @Test
    public void rawFramesConvertedEarlierNeedNoSiril() throws Exception {
        File source = temporary.newFolder("raw_saved");
        File first = new File(source, "frame_1.NEF");
        File second = new File(source, "frame_2.NEF");
        writeRawHeader(first, 64, 48);
        writeRawHeader(second, 64, 48);
        File saved = SavedFramesFixture.save(source, new File[]{first, second}, new short[][][]{
                SavedFramesFixture.flat(32, 24, 100), SavedFramesFixture.flat(32, 24, 100)});

        FixedCameraTransientsConfig.Check all = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true).check();
        assertTrue(all.errors.toString(), all.ok());
        assertEquals(2, all.savedRawCount);
        assertEquals(0, all.rawToDecode);
        assertFalse(all.rawWillSkip);
        assertEquals(saved.getName(), all.savedFolderName);
        assertTrue(all.rawMessage, all.rawMessage.startsWith("All 2 camera RAW frames were converted in an earlier run ("
                + saved.getName() + "); none needs decoding."));

        writeRawHeader(new File(source, "frame_3.NEF"), 64, 48);
        FixedCameraTransientsConfig.Check noSiril = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true).check();
        assertTrue(noSiril.errors.toString(), noSiril.ok());
        assertEquals(1, noSiril.rawToDecode);
        assertTrue(noSiril.rawWillSkip);
        assertTrue(noSiril.rawMessage, noSiril.rawMessage.contains("2 of 3 camera RAW frames were converted"));
        assertTrue(noSiril.rawMessage, noSiril.rawMessage.contains("the other 1 will be skipped"));

        File siril = temporary.newFile("siril-cli.exe");
        writeText(siril, "x");
        FixedCameraTransientsConfig saving = new FixedCameraTransientsConfig(source, null, null,
                siril.getAbsolutePath(), new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true, false, true);
        FixedCameraTransientsConfig.Check withSiril = saving.check();
        assertFalse(withSiril.rawWillSkip);
        assertTrue(withSiril.rawMessage, withSiril.rawMessage.contains(
                "Siril will decode the other 1 and save them in the source folder (about 1 MB)."));
        assertTrue(saving.toRequest(temporary.newFolder("out")).saveConvertedFrames);

        FixedCameraTransientsConfig.Check wrongFolder = new FixedCameraTransientsConfig(saved, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true).check();
        assertFalse(wrongFolder.ok());
        assertTrue(wrongFolder.errors.toString(), wrongFolder.errors.get(0).contains(
                "converted by an earlier fixed-camera run; choose the folder with the RAW files"));
    }

    /** RAW files whose header gives no size take it from the frames converted earlier. */
    @Test
    public void savedFramesGiveTheSizeThatTheRawHeaderDoesNot() throws Exception {
        File source = temporary.newFolder("raw_without_size");
        File raw = SavedFramesFixture.writeRaw(source, "IMG_0001.CR2", 1_700_000_000_000L);
        FixedCameraTransientsConfig config = new FixedCameraTransientsConfig(source, null, null, "",
                new CameraSettings(), true, AutoTuneProfile.MEDIUM, null, true);
        assertEquals("unknown before", 0, config.check().frameWidth);

        SavedFramesFixture.save(source, new File[]{raw}, new short[][][]{SavedFramesFixture.flat(32, 24, 100)});
        FixedCameraTransientsConfig.Check check = config.check();
        assertTrue(check.errors.toString(), check.ok());
        assertEquals(32, check.frameWidth);
        assertEquals(24, check.frameHeight);
    }

    @Test
    public void memoryQuestionLeavesOutASizeThatIsNotKnown() {
        String known = FixedCameraTransientsDialog.memoryQuestion(1920, 1280, 1_400_000_000L, true, 500_000_000L);
        assertTrue(known, known.contains("Fixed-camera analysis of 1920x1280 frames needs about 1.40 GB of free heap"
                + " with sensitivity measurement, but only about 0.50 GB is free."));
        String unknown = FixedCameraTransientsDialog.memoryQuestion(0, 0, 1_000_000_000L, false, 500_000_000L);
        assertTrue(unknown, unknown.contains("Fixed-camera analysis needs about 1.00 GB of free heap, but only"));
    }

    @Test
    public void preflightScalesWithFramePixels() {
        long baseOff = FixedCameraTransientsDialog.neededBytes(false, 1920, 1280);
        long baseOn = FixedCameraTransientsDialog.neededBytes(true, 1920, 1280);
        assertEquals(996L * 1024 * 1024, baseOff);
        assertEquals(1295L * 1024 * 1024, baseOn);
        long large = FixedCameraTransientsDialog.neededBytes(true, 6000, 4000);
        double scale = (6000.0 * 4000.0) / (1920.0 * 1280.0);
        assertEquals(baseOn * scale, large, baseOn * scale * 1e-9 + 1);
    }

    @Test
    public void createdTimestampFolderIsRemovedOnlyUnderTheGuard() throws Exception {
        File source = temporary.newFolder("cleanup_source");
        File created = new File(source, "transients_20261220_120000");
        assertTrue(created.mkdir());
        writeText(new File(created, "later.txt"), "x");
        assertTrue(FixedCameraOutputCleanup.removeCreatedFolder(source, null, created));
        assertFalse(created.exists());

        // Chosen output parent: a created timestamp child there is removed too.
        File chosen = temporary.newFolder("chosen_output");
        File insideChosen = new File(chosen, "transients_20261220_120001");
        assertTrue(insideChosen.mkdir());
        assertTrue(FixedCameraOutputCleanup.removeCreatedFolder(source, chosen, insideChosen));
        assertFalse(insideChosen.exists());

        // Wrong name: kept intact, nothing removed.
        File other = new File(source, "custom_output");
        assertTrue(other.mkdir());
        writeText(new File(other, "keep.txt"), "x");
        writeText(new File(other, "transients.json"), "{}");
        File cache = new File(other, "raw_cache");
        assertTrue(cache.mkdir());
        assertFalse(FixedCameraOutputCleanup.removeCreatedFolder(source, null, other));
        assertTrue(new File(other, "keep.txt").isFile());
        assertTrue(new File(other, "transients.json").isFile());
        assertTrue(cache.isDirectory());

        // Timestamp name but not a direct child of source or chosen parent: kept intact.
        File outside = new File(temporary.getRoot(), "elsewhere");
        assertTrue(outside.mkdir());
        File outsideRun = new File(outside, "transients_20261220_120002");
        assertTrue(outsideRun.mkdir());
        writeText(new File(outsideRun, "keep.txt"), "x");
        assertFalse(FixedCameraOutputCleanup.removeCreatedFolder(source, null, outsideRun));
        assertTrue(new File(outsideRun, "keep.txt").isFile());
    }
}
