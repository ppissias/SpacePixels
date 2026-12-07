package eu.startales.spacepixels.report;

import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.DisplayImageRenderer;
import io.github.ppissias.jtransient.core.DataArea;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Report animations show every frame against its own sky, and cloudy frames brightened by their measured loss. */
public class EvenFramesTest {

    /** A 40 × 40 crop of sky {@code sky} ± 5 ADU with one star of {@code peak} ADU above the sky at (20, 20). */
    private static short[][] crop(double sky, double peak) {
        Random random = new Random(3);
        short[][] pixels = new short[40][40];
        for (int y = 0; y < 40; y++) {
            for (int x = 0; x < 40; x++) {
                double d2 = (x - 20) * (x - 20) + (y - 20) * (y - 20);
                double value = sky + 5 * random.nextGaussian() + peak * Math.exp(-d2 / 4.0);
                pixels[y][x] = (short) (Math.round(value) - 32768);
            }
        }
        return pixels;
    }

    private static int unsigned(short stored) {
        return stored + 32768;
    }

    private static PipelineTelemetry losses(double... magnitudes) {
        PipelineTelemetry telemetry = new PipelineTelemetry();
        telemetry.transparencyCheck.available = true;
        for (int i = 0; i < magnitudes.length; i++) {
            PipelineTelemetry.FrameTransparencyStat frame = new PipelineTelemetry.FrameTransparencyStat();
            frame.frameIndex = i;
            frame.lossMagnitudes = magnitudes[i];
            telemetry.transparencyCheck.frames.add(frame);
        }
        return telemetry;
    }

    @Test
    public void framesAreShownAsRecordedWhenTurnedOff() {
        EvenFrames off = EvenFrames.of(VisualizationSettings.defaults().withEvenAnimationFrames(false), losses(1.0), 1);
        short[][] crop = crop(1000, 500);
        assertSame(crop, off.apply(crop, 0));
        assertEquals(1.0, off.gain(0), 0);
        assertEquals("", off.note(0));
        assertTrue("on by default", VisualizationSettings.defaults().isEvenAnimationFrames());
    }

    /** Two frames with different sky show the same sky and the same star after evening out. */
    @Test
    public void eachFrameIsShownAgainstItsOwnSky() {
        EvenFrames even = EvenFrames.of(VisualizationSettings.defaults(), null, 2);
        short[][] dark = even.apply(crop(1000, 500), 0);
        short[][] bright = even.apply(crop(4000, 500), 1);
        assertEquals(EvenFrames.PEDESTAL, DisplayImageRenderer.skyLevel(dark), 1);
        assertEquals(EvenFrames.PEDESTAL, DisplayImageRenderer.skyLevel(bright), 1);
        assertEquals(unsigned(dark[20][20]), unsigned(bright[20][20]), 2);
        assertEquals("the star keeps its height above the sky", 500, unsigned(dark[20][20]) - EvenFrames.PEDESTAL, 15);
    }

    /** A frame that lost 1 mag is brightened 2.5 times; a larger loss at most 4 times; an unmeasured frame not at all. */
    @Test
    public void cloudyFramesAreBrightenedByTheirLoss() {
        EvenFrames even = EvenFrames.of(VisualizationSettings.defaults(), losses(0, 1.0, 3.0, Double.NaN, -0.1), 6);
        assertEquals(1.0, even.gain(0), 0);
        assertEquals(Math.pow(10, 0.4), even.gain(1), 1e-9);
        assertEquals(EvenFrames.MAX_GAIN, even.gain(2), 0);
        assertEquals(1.0, even.gain(3), 0);
        assertEquals("a frame clearer than the reference is not dimmed", 1.0, even.gain(4), 0);
        assertEquals("not in the check", 1.0, even.gain(5), 0);
        assertEquals(1.0, even.gain(99), 0);

        short[][] clear = even.apply(crop(1000, 400), 0);
        short[][] cloudy = even.apply(crop(1000, 400 / Math.pow(10, 0.4)), 1);
        assertEquals(unsigned(clear[20][20]), unsigned(cloudy[20][20]), 12);

        assertEquals("", even.note(0));
        assertEquals("a small loss is not labelled", "", EvenFrames.of(VisualizationSettings.defaults(), losses(0.3), 1).note(0));
        assertEquals("cloud, brightened \u00d72.5", even.note(1));
        assertEquals("Frame 2 \u00b7 cloud, brightened \u00d72.5", even.label("Frame 2", 1));
        assertEquals("Frame 1", even.label("Frame 1", 0));
    }

    /** A written report's Transparency Check gives each frame's brightening; without one every frame keeps 1. */
    @Test
    public void gainsAreReadFromAWrittenReport() throws Exception {
        java.io.File folder = java.nio.file.Files.createTempDirectory("even-frames").toFile();
        try {
            assertEquals(1.0, EvenFrames.gainsOfReport(folder, 3)[1], 0);
            java.nio.file.Files.writeString(new java.io.File(folder, "report-data.json").toPath(),
                    "{\"transparencyCheck\":{\"available\":true,\"frames\":[{\"frame\":2,\"lossMagnitudes\":1.0},"
                            + "{\"frame\":3,\"lossMagnitudes\":null,\"tooFewStars\":true},{\"frame\":9,\"lossMagnitudes\":2.0}]}}");
            double[] gains = EvenFrames.gainsOfReport(folder, 3);
            assertEquals(1.0, gains[0], 0);
            assertEquals(Math.pow(10, 0.4), gains[1], 1e-9);
            assertEquals("not measured", 1.0, gains[2], 0);
        } finally {
            for (java.io.File file : folder.listFiles()) file.delete();
            folder.delete();
        }
    }

    /** Registration fill stays fill, and no evened pixel becomes fill. */
    @Test
    public void fillStaysFill() {
        short[][] crop = crop(60, 0);
        crop[0][0] = Short.MIN_VALUE;
        short[][] shown = EvenFrames.of(VisualizationSettings.defaults(), losses(1.5), 1).apply(crop, 0);
        assertNotSame(crop, shown);
        assertEquals(Short.MIN_VALUE, shown[0][0]);
        for (int y = 0; y < 40; y++) {
            for (int x = 0; x < 40; x++) {
                if (x + y > 0) assertTrue(shown[y][x] > DataArea.FILL_THRESHOLD);
            }
        }
    }
}
