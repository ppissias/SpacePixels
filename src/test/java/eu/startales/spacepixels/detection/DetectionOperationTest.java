package eu.startales.spacepixels.detection;

import eu.startales.spacepixels.config.DetectionPolicies;
import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The mask stage under its policy: no masks is no error, an unreadable mask warns or stops. */
public class DetectionOperationTest {
    @Test public void noMasksIsSkipped() throws Exception {
        var outcome = DetectionOperation.masks(() -> null, DetectionPolicies.OnMaskError.STOP);
        assertEquals(DetectionOperation.Status.SKIPPED, outcome.status());
    }

    @Test public void anUnreadableMaskWarnsByDefault() throws Exception {
        var outcome = DetectionOperation.masks(() -> { throw new IOException("bad mask"); }, DetectionPolicies.OnMaskError.WARN);
        assertEquals(DetectionOperation.Status.WARNED, outcome.status());
        assertTrue(outcome.message(), outcome.message().contains("bad mask"));
    }

    @Test public void anUnreadableMaskStopsWithStop() {
        var stopped = assertThrows(DetectionOperation.StoppedException.class,
                () -> DetectionOperation.masks(() -> { throw new IOException("bad mask"); }, DetectionPolicies.OnMaskError.STOP));
        assertEquals(DetectionOperation.Stage.MASKS, stopped.stage());
        assertTrue(stopped.getMessage(), stopped.getMessage().startsWith("Data-quality masks were not applied: bad mask"));
    }

    @Test public void anUnplaceableMaskWarnsByDefaultAndStopsWithStop() throws Exception {
        DataQualityAreas.Outcome unplaceable = new DataQualityAreas.Outcome(null, 2, 2, "masks cannot be placed");
        var warned = DetectionOperation.masks(() -> unplaceable, DetectionPolicies.OnMaskError.WARN);
        assertEquals(DetectionOperation.Status.WARNED, warned.status());
        assertEquals("masks cannot be placed", warned.message());

        var stopped = assertThrows(DetectionOperation.StoppedException.class,
                () -> DetectionOperation.masks(() -> unplaceable, DetectionPolicies.OnMaskError.STOP));
        assertEquals(DetectionOperation.Stage.MASKS, stopped.stage());
        assertEquals("masks cannot be placed", stopped.getMessage());
    }

    @Test public void anAppliedMaskCompletes() throws Exception {
        DataQualityAreas.Outcome applied = new DataQualityAreas.Outcome(ExcludedAreas.none(100, 100), 2, 2, "applied masks");
        var outcome = DetectionOperation.masks(() -> applied, DetectionPolicies.OnMaskError.STOP);
        assertEquals(DetectionOperation.Status.COMPLETED, outcome.status());
        assertEquals("applied masks", outcome.message());
    }
}
