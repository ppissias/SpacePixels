/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.jobs;

/**
 * The kinds of long operation that run under the {@link JobCoordinator}. A cancellable job stops at its next progress
 * report once cancelled. Plate solving joins external solver cleanup before ending. Writing the WCS header replaces
 * a file that must be written completely, and Blink has its own Stop, so those two cannot be cancelled.
 */
public enum JobKind {
    FRAME_PREPARATION("Prepare Frames", true),
    DETECTION("Detect Moving Targets", true),
    ITERATIVE_DETECTION("Detect Iteratively", true),
    TRANSIENT_INSPECTION("Manual Transient Inspection", true),
    QUALITY_CONTROL("Quality control", true),
    STAR_MASK_STACK("Test Star Mask", true),
    BATCH_STRETCH("Batch Stretch", true),
    PLATE_SOLVE("Plate Solve", true),
    AUTO_TUNE("Auto-Tune", true),
    BLINK("Blink", false),
    IMPORT("Import", true),
    WRITE_WCS("Write WCS header", false),
    FIXED_CAMERA_TRANSIENTS("Fixed-camera transients", true);

    private final String title;
    private final boolean cancellable;

    JobKind(String title, boolean cancellable) {
        this.title = title;
        this.cancellable = cancellable;
    }

    /** The name of the job as the window shows it. */
    public String title() {
        return title;
    }

    /** Whether the user can cancel a job of this kind while it runs. */
    public boolean cancellable() {
        return cancellable;
    }
}
