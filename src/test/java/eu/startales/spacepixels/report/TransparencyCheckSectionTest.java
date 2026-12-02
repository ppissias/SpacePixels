package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;
import org.junit.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The transparency check's report data and panel show the same frames, the warning, and the reason when unmeasured. */
public class TransparencyCheckSectionTest {

    private static PipelineTelemetry measured(double... losses) {
        PipelineTelemetry telemetry = new PipelineTelemetry();
        PipelineTelemetry.TransparencyCheckTelemetry t = telemetry.transparencyCheck;
        t.available = true;
        t.referenceStars = 200;
        t.lossLimitMagnitudes = 1.0;
        for (int i = 0; i < losses.length; i++) {
            PipelineTelemetry.FrameTransparencyStat f = new PipelineTelemetry.FrameTransparencyStat();
            f.frameIndex = i;
            f.filename = "frame_" + (i + 1) + ".fit";
            f.tooFewStars = Double.isInfinite(losses[i]);
            f.lossMagnitudes = f.tooFewStars ? Double.NaN : losses[i];
            f.flagged = losses[i] > 1.0;
            if (f.flagged) t.framesFlagged++;
            if (!f.tooFewStars) t.largestLossMagnitudes = Double.isNaN(t.largestLossMagnitudes) ? losses[i]
                    : Math.max(t.largestLossMagnitudes, losses[i]);
            t.framesMeasured++;
            t.frames.add(f);
        }
        return telemetry;
    }

    private static String html(PipelineTelemetry telemetry) {
        StringWriter out = new StringWriter();
        TransparencyCheckSection.write(new PrintWriter(out, true), telemetry);
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    @Test
    public void cloudyFramesAreInTheDataAndTheWarning() {
        PipelineTelemetry telemetry = measured(0, 0.2, 2.3, Double.POSITIVE_INFINITY, 0.4);
        Map<String, Object> data = TransparencyCheckSection.data(telemetry);
        assertEquals(2, data.get("framesFlagged"));
        assertEquals(2.3, (Double) data.get("largestLossMagnitudes"), 1e-9);
        List<Map<String, Object>> frames = (List<Map<String, Object>>) data.get("frames");
        assertEquals(5, frames.size());
        assertEquals("frames are numbered from 1", 3, frames.get(2).get("frame"));
        assertEquals(true, frames.get(2).get("flagged"));
        assertNull(frames.get(3).get("lossMagnitudes"));
        assertEquals(true, frames.get(3).get("tooFewStars"));
        assertTrue(TransparencyCheckSection.flagged(telemetry.transparencyCheck));

        String html = html(telemetry);
        assertTrue(html.contains("id='transparency-check'"));
        assertTrue(html.contains("registration-alert"));
        assertTrue(html, html.contains("Frames: 3 (2.3 mag), 4 (too few stars)."));
        assertTrue(html.contains("<svg class='transparency-strip'"));
    }

    @Test
    public void aClearSessionHasNoWarning() {
        PipelineTelemetry telemetry = measured(0, 0.1, 0.3);
        assertFalse(TransparencyCheckSection.flagged(telemetry.transparencyCheck));
        assertFalse(html(telemetry).contains("registration-alert"));
    }

    @Test
    public void anUnmeasuredSessionSaysWhy() {
        PipelineTelemetry telemetry = new PipelineTelemetry();
        assertNull("not run: no data", TransparencyCheckSection.data(telemetry));
        telemetry.transparencyCheck.reason = "too few stars";
        assertEquals("too few stars", TransparencyCheckSection.data(telemetry).get("reason"));
        assertTrue(html(telemetry).contains("Not measured: too few stars."));
    }
}
