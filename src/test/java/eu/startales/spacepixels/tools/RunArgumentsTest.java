package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.config.DetectionRunOptions;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/** The per-run options read the same in both command lines; explicit values win, wrong ones are refused. */
public class RunArgumentsTest {
    @Test public void reportChoiceAndAliases() {
        assertEquals(RunArguments.Report.DATA, RunArguments.report(null, null, RunArguments.Report.DATA));
        assertEquals(RunArguments.Report.HTML, RunArguments.report(null, RunArguments.Report.HTML, RunArguments.Report.DATA));
        assertEquals(RunArguments.Report.NONE, RunArguments.report("none", null, RunArguments.Report.HTML));
        assertEquals(RunArguments.Report.DATA, RunArguments.report("data", RunArguments.Report.DATA, RunArguments.Report.HTML));
        assertThrows(IllegalArgumentException.class, () -> RunArguments.report("html", RunArguments.Report.DATA, RunArguments.Report.HTML));
        assertThrows(IllegalArgumentException.class, () -> RunArguments.report("pdf", null, RunArguments.Report.HTML));
    }

    @Test public void explicitOptionsReplaceTheCapturedOnes() {
        DetectionRunOptions base = DetectionRunOptions.defaults().withSite("W84", "1", "2", "3");
        Map<String, String> given = Map.of("gpu", "auto", "gpu-device", "1:0", "max-category-items", "25", "site", "X12",
                "altitude", "100");
        DetectionRunOptions options = RunArguments.apply(base, given::get);
        assertEquals("AUTO", options.gpuMode());
        assertEquals("1:0", options.gpuDeviceId());
        assertEquals(25, options.visualization().getMaxCategoryItems());
        assertEquals("X12", options.observatoryCode());
        assertEquals("1", options.siteLatitude());
        assertEquals("100", options.siteAltitude());
        assertEquals(base, RunArguments.apply(base, Map.<String, String>of()::get));
        assertThrows(IllegalArgumentException.class, () -> RunArguments.apply(base, Map.of("gpu", "fast")::get));
        assertThrows(IllegalArgumentException.class, () -> RunArguments.apply(base, Map.of("max-category-items", "-1")::get));
    }

    @Test public void conversionChoices() {
        assertEquals(eu.startales.spacepixels.api.InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO, ConversionArguments.inputPreparation(null));
        assertEquals(eu.startales.spacepixels.api.InputPreparationMode.FAIL_IF_NOT_READY, ConversionArguments.inputPreparation("strict"));
        assertEquals(eu.startales.spacepixels.api.InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO, ConversionArguments.inputPreparation("convert"));
        assertEquals(eu.startales.spacepixels.api.NegativeValueHandling.CLIP_TO_ZERO, ConversionArguments.negativeValues("clip"));
        assertEquals(eu.startales.spacepixels.fits.ImageScaling.OutlierHandling.PRESERVE_ALL, ConversionArguments.outliers("preserve"));
        assertThrows(IllegalArgumentException.class, () -> ConversionArguments.outliers("drop"));
    }
}
