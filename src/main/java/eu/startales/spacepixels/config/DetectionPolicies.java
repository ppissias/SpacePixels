/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.config;

import java.util.Objects;

/**
 * What a detection run does at the points where it can stop or choose, given in advance: by the command lines from
 * their options, by the API from its request. The window may decide some of these points by asking instead (its
 * prompts); a policy is then the answer when nobody is asked. Each outcome is recorded with the run's stages.
 *
 * @param onQualityWarning what a sampled calibration or alignment warning does
 * @param onMaskError      what a data-quality mask that cannot be read or used does; an absent mask is no error
 * @param onAutoTuneError  what a failed Auto-Tune does; any other failure stops the run
 */
public record DetectionPolicies(OnQualityWarning onQualityWarning, OnMaskError onMaskError, OnAutoTuneError onAutoTuneError) {

    /** What a sampled calibration or alignment warning does. */
    public enum OnQualityWarning {
        /** Record the warning and go on (the default). */
        WARN,
        /** Stop before tuning, detection and export. */
        STOP
    }

    /** What a data-quality mask that cannot be read or used does. */
    public enum OnMaskError {
        /** Record the problem and detect without the masks' areas (the default). */
        WARN,
        /** Stop before tuning, detection and export. */
        STOP
    }

    /** What a failed Auto-Tune does. */
    public enum OnAutoTuneError {
        /** Stop the run (the default of the API and the batch tool). */
        STOP,
        /** Record the failure and detect once with the settings as given (the default of the workspace command line). */
        USE_PROFILE
    }

    public DetectionPolicies {
        Objects.requireNonNull(onQualityWarning, "onQualityWarning");
        Objects.requireNonNull(onMaskError, "onMaskError");
        Objects.requireNonNull(onAutoTuneError, "onAutoTuneError");
    }

    /** Warn about quality and masks, stop on a failed Auto-Tune. */
    public static DetectionPolicies defaults() {
        return new DetectionPolicies(OnQualityWarning.WARN, OnMaskError.WARN, OnAutoTuneError.STOP);
    }

    public DetectionPolicies withOnQualityWarning(OnQualityWarning policy) {
        return new DetectionPolicies(policy, onMaskError, onAutoTuneError);
    }

    public DetectionPolicies withOnMaskError(OnMaskError policy) {
        return new DetectionPolicies(onQualityWarning, policy, onAutoTuneError);
    }

    public DetectionPolicies withOnAutoTuneError(OnAutoTuneError policy) {
        return new DetectionPolicies(onQualityWarning, onMaskError, policy);
    }
}
