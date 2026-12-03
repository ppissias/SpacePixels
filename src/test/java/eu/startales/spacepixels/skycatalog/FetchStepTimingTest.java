package eu.startales.spacepixels.skycatalog;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/** The time a fetch question took: its text, and the seconds by step that the command line prints. */
public class FetchStepTimingTest {

    private static FetchStep step(String service, String question, Long millis) {
        FetchStep step = FetchStep.of(service, question, FetchStep.Status.SUCCEEDED, "", "", null, null);
        step.elapsedMillis = millis;
        return step;
    }

    @Test
    public void elapsedTextInSecondsThenMinutes() {
        assertEquals("", step("JPL SB-Ident", "Field search", null).elapsedText());
        assertEquals("0.0 s", step("JPL SB-Ident", "Field search", 0L).elapsedText());
        assertEquals("4.2 s", step("JPL SB-Ident", "Field search", 4_240L).elapsedText());
        assertEquals("5 min 03 s", step("JPL SB-Ident", "Field search", 302_600L).elapsedText());
    }

    @Test
    public void secondsByStepKeepsTheOrderAndSkipsUntimedSteps() {
        List<FetchStep> steps = new ArrayList<>(Arrays.asList(
                step("JPL SB-Ident", "Field search", 212_340L),
                step("JPL SB-Ident", "Near-Earth objects", null),
                null,
                step("JPL Horizons", "Positions", 9_960L)));
        Map<String, Double> seconds = FetchStep.secondsByStep(steps);
        assertEquals(List.of("JPL SB-Ident: Field search", "JPL Horizons: Positions"), List.copyOf(seconds.keySet()));
        assertEquals(212.3, seconds.get("JPL SB-Ident: Field search"), 1e-9);
        assertEquals(10.0, seconds.get("JPL Horizons: Positions"), 1e-9);
        assertEquals(0, FetchStep.secondsByStep(null).size());
    }

    @Test
    public void elapsedNeverNegative() {
        assertEquals(Long.valueOf(0), step("x", "y", null).elapsed(-5).elapsedMillis);
    }
}
