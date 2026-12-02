/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.api;

/**
 * Signals a failure while preparing inputs, auto-tuning, running, or exporting a SpacePixels
 * pipeline execution.
 */
public class SpacePixelsPipelineException extends Exception {
    private final String stoppedStage;

    /**
     * Creates a pipeline exception with a message.
     *
     * @param message failure description
     */
    public SpacePixelsPipelineException(String message) {
        this(message, null, null);
    }

    /**
     * Creates a pipeline exception with a message and root cause.
     *
     * @param message failure description
     * @param cause underlying cause
     */
    public SpacePixelsPipelineException(String message, Throwable cause) {
        this(message, cause, null);
    }

    /**
     * Creates a pipeline exception with a message, root cause, and optional policy-stop stage.
     *
     * @param message failure description
     * @param cause underlying cause
     * @param stoppedStage lower-case hyphenated stage name when stopped by a detection policy
     *                     (for example {@code "masks"} or {@code "quality-warning"}), or {@code null}
     */
    public SpacePixelsPipelineException(String message, Throwable cause, String stoppedStage) {
        super(message, cause);
        this.stoppedStage = stoppedStage;
    }

    /**
     * Returns the lower-case hyphenated stage name if the run was stopped by a detection policy
     * (for example {@code "masks"} or {@code "quality-warning"}), or {@code null} for other failures.
     *
     * @return policy-stop stage name, or {@code null}
     */
    public String getStoppedStage() {
        return stoppedStage;
    }
}
