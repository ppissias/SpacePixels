package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.skycatalog.FetchStep;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** The fetch summary's "What came back" column adds how long a timed question took. */
public class FetchSummaryOutcomeTextTest {

    @Test
    public void addsTheTimeWhenTheStepWasTimed() {
        FetchStep step = FetchStep.of("JPL SB-Ident", "Field search", FetchStep.Status.SUCCEEDED, "12 objects", "", null, null);
        assertEquals("12 objects", FetchSummaryDialog.outcomeText(step));
        step.elapsedMillis = 212_340L;
        assertEquals("12 objects · took 3 min 32 s", FetchSummaryDialog.outcomeText(step));
        step.outcome = "";
        assertEquals("took 3 min 32 s", FetchSummaryDialog.outcomeText(step));
    }
}
