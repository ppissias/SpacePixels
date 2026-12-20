/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Dialog state, validation and guarded cleanup for fixed-camera transients. */
public class FixedCameraTransientsConfigTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    private static void writeJpeg(File file, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        ImageIO.write(image, "jpg", file);
    }

    private static void writeText(File file, String text) throws Exception {
        Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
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
        TransientRequest request = config.toRequest(output, true);
        assertEquals(source, request.folder);
        assertEquals(output, request.outputFolder);
        assertEquals(exclude, request.excludeFile);
        assertEquals(AutoTuneProfile.HIGH, request.autoTuneLevel);
        assertEquals(2.5, request.autoTunePointTarget, 1e-9);
        assertFalse(request.measureSensitivity);
        assertTrue(request.again);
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
    public void createdTimestampFolderIsRemovedOnlyUnderTheGuard() throws Exception {
        File source = temporary.newFolder("cleanup_source");
        File created = new File(source, "transients_20261220_120000");
        assertTrue(created.mkdir());
        writeText(new File(created, "later.txt"), "x");
        assertTrue(FixedCameraOutputCleanup.removeCreatedFolder(source, null, created));
        assertFalse(created.exists());

        // Wrong name: not recursively removed; only the written files go.
        File other = new File(source, "custom_output");
        assertTrue(other.mkdir());
        writeText(new File(other, "keep.txt"), "x");
        writeText(new File(other, "transients.json"), "{}");
        writeText(new File(other, "transient_report.html"), "x");
        File cache = new File(other, "raw_cache");
        assertTrue(cache.mkdir());
        writeText(new File(cache, "frame.mono16"), "x");
        assertFalse(FixedCameraOutputCleanup.removeCreatedFolder(source, null, other));
        FixedCameraOutputCleanup.cleanup(source, null, other, other);
        assertTrue(new File(other, "keep.txt").isFile());
        assertFalse(new File(other, "transients.json").exists());
        assertFalse(new File(other, "transient_report.html").exists());
        assertFalse(cache.exists());

        // Timestamp name but not a direct child of source or chosen parent: keep the folder.
        File outside = new File(temporary.getRoot(), "elsewhere");
        assertTrue(outside.mkdir());
        File outsideRun = new File(outside, "transients_20261220_120001");
        assertTrue(outsideRun.mkdir());
        writeText(new File(outsideRun, "keep.txt"), "x");
        assertFalse(FixedCameraOutputCleanup.removeCreatedFolder(source, null, outsideRun));
        assertTrue(outsideRun.isDirectory());
        assertTrue(new File(outsideRun, "keep.txt").isFile());
    }
}
