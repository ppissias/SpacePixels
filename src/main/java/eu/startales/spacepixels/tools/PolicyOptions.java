/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.config.DetectionPolicies;

import java.util.List;
import java.util.Locale;

/**
 * The detection policies as command-line options, shared by {@code batchDetect} and {@code spacepixels-cli detect}:
 * {@code --on-quality-warning warn|stop}, {@code --on-mask-error warn|stop} and
 * {@code --on-auto-tune-error stop|use-profile}. An unknown value is refused, never ignored.
 */
public final class PolicyOptions {
    /** The option names, without the leading dashes. */
    public static final List<String> NAMES = List.of("on-quality-warning", "on-mask-error", "on-auto-tune-error");

    private PolicyOptions() { }

    /**
     * The policies with one option's value applied.
     *
     * @param option the option name, with or without the leading dashes
     * @throws IllegalArgumentException for an unknown option or value
     */
    public static DetectionPolicies apply(DetectionPolicies policies, String option, String value) {
        String name = option.startsWith("--") ? option.substring(2) : option;
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return switch (name) {
            case "on-quality-warning" -> switch (v) {
                case "warn" -> policies.withOnQualityWarning(DetectionPolicies.OnQualityWarning.WARN);
                case "stop" -> policies.withOnQualityWarning(DetectionPolicies.OnQualityWarning.STOP);
                default -> throw unknown(name, value, "warn or stop");
            };
            case "on-mask-error" -> switch (v) {
                case "warn" -> policies.withOnMaskError(DetectionPolicies.OnMaskError.WARN);
                case "stop" -> policies.withOnMaskError(DetectionPolicies.OnMaskError.STOP);
                default -> throw unknown(name, value, "warn or stop");
            };
            case "on-auto-tune-error" -> switch (v) {
                case "stop" -> policies.withOnAutoTuneError(DetectionPolicies.OnAutoTuneError.STOP);
                case "use-profile" -> policies.withOnAutoTuneError(DetectionPolicies.OnAutoTuneError.USE_PROFILE);
                default -> throw unknown(name, value, "stop or use-profile");
            };
            default -> throw new IllegalArgumentException("Unknown option --" + name + ".");
        };
    }

    private static IllegalArgumentException unknown(String name, String value, String expected) {
        return new IllegalArgumentException("--" + name + " is " + expected + ", not " + value + ".");
    }
}
