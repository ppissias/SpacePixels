/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.detection.RunPreview;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.fixedcamera.CameraSettings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * How a fixed-camera run is controlled from outside: Cancel through the cancellation scope stops the run and its
 * null-condition thread, the percentage rises through the stages, and a live view receives pictures of the stages.
 */
public class TransientRunControlTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** Cancelling during detection ends the run with a cancellation and leaves no null-condition thread behind. */
    @Test
    public void cancelDuringDetectionStopsTheRunAndItsNullThread() throws Exception {
        File folder = temporary.newFolder("frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("output");
        AtomicBoolean cancelled = new AtomicBoolean();
        TransientProgress progress = new TransientProgress((percent, line) -> {
            if (line.startsWith("Detection")) cancelled.set(true);
        });
        try (CancellationScope scope = CancellationScope.open(cancelled::get)) {
            TransientsService.run(new TransientRequest(folder, out, null, false, null, true), progress);
            fail("the run should have been cancelled");
        } catch (CancellationException expected) {
            // The run stopped where the token was first checked after the cancel.
        }
        long deadline = System.currentTimeMillis() + 5_000;
        while (nullThreadAlive() && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertFalse("the null-condition thread must stop with the run", nullThreadAlive());
        assertFalse("no report after a cancel", new File(out, TransientsService.JSON_FILE).isFile());
    }

    /** Cancelling Auto-Tune on its own leaves the folder as it was, with the results of the run before. */
    @Test
    public void cancelledAutoTuneChangesNothing() throws Exception {
        File folder = temporary.newFolder("frames");
        SyntheticFixedCameraFolder.write(folder, true);
        TransientRequest request = new TransientRequest(folder, null, null, false, null, false, new CameraSettings(),
                AutoTuneProfile.MEDIUM, null, false, false, false, false, null, false, false)
                .withStorage(TransientRequest.Storage.TUNE_ONLY);
        List<Integer> percents = new ArrayList<>();
        TransientsService.run(request, new TransientProgress((percent, line) -> percents.add(percent)));
        assertTrue("without a report to write, tuning fills the bar: " + percents, percents.get(percents.size() - 1) >= 90);
        String id = FixedCameraStore.inspect(folder, new int[0][]).saved().id();
        List<String> before = names(folder);
        AtomicBoolean cancelled = new AtomicBoolean();
        try (CancellationScope scope = CancellationScope.open(cancelled::get)) {
            TransientsService.run(request, new TransientProgress((percent, line) -> {
                if (line.startsWith("Auto-Tune")) cancelled.set(true);
            }));
            fail("the run should have been cancelled");
        } catch (CancellationException expected) {
            // The run stopped where the token was first checked after the cancel.
        }
        assertEquals(before, names(folder));
        assertEquals(id, FixedCameraStore.inspect(folder, new int[0][]).saved().id());
    }

    private static List<String> names(File folder) {
        List<String> names = new ArrayList<>(List.of(folder.list()));
        Collections.sort(names);
        return names;
    }

    /**
     * The percentage never falls, starts low, and reaches the report stage near the end; with Auto-Tune and
     * sensitivity on, the live view also gets the ringed injection cut-outs and the report's event cut-outs.
     */
    @Test
    public void percentageRisesThroughTheStages() throws Exception {
        File folder = temporary.newFolder("frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("output");
        List<Integer> percents = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        CameraSettings settings = new CameraSettings();
        List<RunPreview> pictures = Collections.synchronizedList(new ArrayList<>());
        try (RunPreviewScope scope = RunPreviewScope.open(everyPicture(pictures))) {
            TransientsService.run(new TransientRequest(folder, out, null, false, null, true, settings,
                    AutoTuneProfile.MEDIUM, null, false, false, false, false, null, false, true),
                    new TransientProgress((percent, line) -> {
                        percents.add(percent);
                        lines.add(line);
                    }));
        }
        long deadline = System.currentTimeMillis() + 5_000;
        while (!hasCaption(pictures, "Writing the report") && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertTrue("sensitivity pictures: " + captions(pictures), hasCaption(pictures, "Sensitivity pass"));
        assertTrue("report pictures: " + captions(pictures), hasCaption(pictures, "Writing the report"));
        assertFalse(percents.isEmpty());
        for (int i = 1; i < percents.size(); i++) {
            assertTrue("percent fell at " + lines.get(i) + ": " + percents, percents.get(i) >= percents.get(i - 1));
        }
        assertTrue("starts low: " + percents, percents.get(0) < 20);
        int report = lines.indexOf(lines.stream().filter(l -> l.startsWith("Writing the report")).findFirst()
                .orElseThrow());
        assertTrue("the report starts near the end: " + percents.get(report), percents.get(report) >= 80);
        assertTrue(percents.get(percents.size() - 1) <= 99);
    }

    /** A live view gets pictures of screening and detection; a run without one makes none and still finishes. */
    @Test
    public void liveViewReceivesPicturesOfTheStages() throws Exception {
        File folder = temporary.newFolder("frames");
        SyntheticFixedCameraFolder.write(folder, true);
        File out = temporary.newFolder("output");
        List<RunPreview> pictures = Collections.synchronizedList(new ArrayList<>());
        try (RunPreviewScope scope = RunPreviewScope.open(everyPicture(pictures))) {
            TransientsService.run(new TransientRequest(folder, out, null, false, null, true), (TransientProgress) null);
        }
        long deadline = System.currentTimeMillis() + 5_000;
        while (!hasCaption(pictures, "Detection") && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertTrue("screening pictures: " + captions(pictures), hasCaption(pictures, "Screening"));
        assertTrue("detection pictures: " + captions(pictures), hasCaption(pictures, "Detection"));
        for (RunPreview picture : new ArrayList<>(pictures)) {
            assertTrue(picture.image().getWidth() <= TransientLivePictures.LONG_SIDE);
            if (picture.caption().startsWith("Screening")) {
                assertEquals("a small frame keeps its size", SyntheticFixedCameraFolder.WIDTH,
                        picture.image().getWidth());
            }
        }
    }

    /** A live view that wants every picture and keeps them. */
    private static RunPreviewSink everyPicture(List<RunPreview> pictures) {
        return new RunPreviewSink() {
            @Override public boolean wantsPreview(boolean stageChange) { return true; }
            @Override public void preview(RunPreview preview) { pictures.add(preview); }
        };
    }

    private static boolean nullThreadAlive() {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("transients-null-detector") && thread.isAlive()) return true;
        }
        return false;
    }

    private static boolean hasCaption(List<RunPreview> pictures, String start) {
        return captions(pictures).stream().anyMatch(caption -> caption.startsWith(start));
    }

    private static List<String> captions(List<RunPreview> pictures) {
        List<String> captions = new ArrayList<>();
        synchronized (pictures) {
            for (RunPreview picture : pictures) captions.add(picture.caption());
        }
        return captions;
    }
}
