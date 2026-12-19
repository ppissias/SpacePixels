/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraSettings;

import java.io.File;

/**
 * Inputs of one fixed-camera transient analysis run. Geometry, foreground, star shape, motion and
 * detection settings come from the captured camera settings snapshot.
 */
public final class TransientRequest {
    /** Folder holding the fixed-camera frames. */
    public final File folder;
    /** Output folder, or null to create a new {@code transients_<timestamp>} folder inside the input folder. */
    public final File outputFolder;
    /** Excluded areas JSON file, or null. */
    public final File excludeFile;
    /** True to stop after screening and write only the screening report and JSON. */
    public final boolean screenOnly;
    /** Camera clock offset east of UTC in seconds, or null to keep recorded times as they are. */
    public final Double clockOffsetSeconds;
    /** True to run again even when the output folder already has a complete {@code transients.json}. */
    public final boolean again;
    /** Camera screening and detection settings snapshot. */
    public final CameraSettings cameraSettings;

    /**
     * Creates a request with default fixed-camera settings.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again) {
        this(folder, outputFolder, excludeFile, screenOnly, clockOffsetSeconds, again, new CameraSettings());
    }

    /**
     * Creates a request with captured camera settings.
     *
     * @param folder input folder
     * @param outputFolder output folder or null
     * @param excludeFile excluded areas file or null
     * @param screenOnly true to stop after screening
     * @param clockOffsetSeconds clock offset east of UTC in seconds, or null
     * @param again true to ignore an already complete output folder
     * @param cameraSettings settings to copy, or null for defaults
     */
    public TransientRequest(File folder, File outputFolder, File excludeFile, boolean screenOnly,
                            Double clockOffsetSeconds, boolean again, CameraSettings cameraSettings) {
        this.folder = folder;
        this.outputFolder = outputFolder;
        this.excludeFile = excludeFile;
        this.screenOnly = screenOnly;
        this.clockOffsetSeconds = clockOffsetSeconds;
        this.again = again;
        this.cameraSettings = cameraSettings == null ? new CameraSettings() : cameraSettings.copy();
    }
}
