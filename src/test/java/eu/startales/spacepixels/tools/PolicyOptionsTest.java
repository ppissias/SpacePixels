package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.config.DetectionPolicies;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/** The policy options read the same in both command lines, and an unknown value is refused. */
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

    @Test public void batchToolReadsThePolicyOptions() {
        var args = BatchDetectionCli.parseArguments(new String[]{"in", "profile.json", "--on-quality-warning", "stop",
                "--on-auto-tune-error=use-profile"});
        assertEquals(DetectionPolicies.OnQualityWarning.STOP, args.policies.onQualityWarning());
        assertEquals(DetectionPolicies.OnAutoTuneError.USE_PROFILE, args.policies.onAutoTuneError());
        assertEquals(DetectionPolicies.OnMaskError.WARN, args.policies.onMaskError());
        assertThrows(IllegalArgumentException.class, () -> BatchDetectionCli.parseArguments(new String[]{"in", "p.json", "--on-mask-error", "x"}));
    }
}
