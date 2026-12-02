package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.config.DetectionPolicies;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/** The policy options set their matching fields and refuse unknown options or values. */
public class PolicyOptionsTest {
    @Test public void optionsSetTheirPolicy() {
        DetectionPolicies p = DetectionPolicies.defaults();
        p = PolicyOptions.apply(p, "--on-quality-warning", "stop");
        p = PolicyOptions.apply(p, "on-mask-error", "STOP");
        p = PolicyOptions.apply(p, "--on-auto-tune-error", "use-profile");
        assertEquals(new DetectionPolicies(DetectionPolicies.OnQualityWarning.STOP, DetectionPolicies.OnMaskError.STOP,
                DetectionPolicies.OnAutoTuneError.USE_PROFILE), p);
    }

    @Test public void unknownValuesAndOptionsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> PolicyOptions.apply(DetectionPolicies.defaults(), "--on-mask-error", "ignore"));
        assertThrows(IllegalArgumentException.class, () -> PolicyOptions.apply(DetectionPolicies.defaults(), "--on-something", "stop"));
    }
}
