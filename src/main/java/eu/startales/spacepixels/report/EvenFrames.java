/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.report;

import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.DisplayImageRenderer;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;

/**
 * Evens out the frames of the report's animations for display ({@link VisualizationSettings#isEvenAnimationFrames()}).
 * Each frame's crop is shown against its own sky, so a frame with brighter or darker sky does not jump to grey or
 * black. A frame that lost starlight to cloud, as the Transparency Check measured it, is also brightened by that loss,
 * at most {@link #MAX_GAIN} times, so stars and moving objects keep their brightness. The crops of one animation are
 * then stretched together as before, so real brightness changes stay visible. No measurement uses these crops.
 */
public final class EvenFrames {
    /** The most a cloudy frame is brightened: 1.5 mag. */
    public static final double MAX_GAIN = 4.0;
    /**
     * Frames brightened at least this much (0.44 mag) say so in animations that label their frames; most frames of a
     * hazy night lose a few tenths of a magnitude, and a label on each would hide the ones that matter.
     */
    public static final double NOTED_GAIN = 1.5;
    /** The common sky of evened crops, in unsigned ADU: mid-range, so neither the sky's noise nor bright stars clip. */
    static final double PEDESTAL = 32768;

    private final boolean enabled;
    /** Each frame's brightening, by frame index; 1 where nothing was measured. */
    private final double[] gains;

    private EvenFrames(boolean enabled, double[] gains) {
        this.enabled = enabled;
        this.gains = gains;
    }

    /** Frames shown as recorded. */
    static EvenFrames off() {
        return new EvenFrames(false, new double[0]);
    }

    /**
     * The evening-out the settings ask for, with each frame's brightening from the run's Transparency Check; without
     * a check, only the sky is evened out.
     */
    static EvenFrames of(VisualizationSettings settings, PipelineTelemetry telemetry, int frameCount) {
        if (settings == null || !settings.isEvenAnimationFrames()) {
            return off();
        }
        double[] gains = new double[Math.max(0, frameCount)];
        Arrays.fill(gains, 1.0);
        PipelineTelemetry.TransparencyCheckTelemetry check = telemetry == null ? null : telemetry.transparencyCheck;
        if (check != null && check.available && check.frames != null) {
            for (PipelineTelemetry.FrameTransparencyStat frame : check.frames) {
                if (frame != null && frame.frameIndex >= 0 && frame.frameIndex < gains.length) {
                    gains[frame.frameIndex] = gain(frame.lossMagnitudes);
                }
            }
        }
        return new EvenFrames(true, gains);
    }

    /**
     * Each frame's brightening, by frame index, as recorded in a written report's {@code report-data.json}
     * (its Transparency Check); 1 for frames it did not measure, and for every frame when the file has no check.
     */
    public static double[] gainsOfReport(File reportFolder, int frameCount) {
        double[] gains = new double[Math.max(0, frameCount)];
        Arrays.fill(gains, 1.0);
        File data = new File(reportFolder, "report-data.json");
        if (!data.isFile()) {
            return gains;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(data.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonElement check = root.get("transparencyCheck");
            if (check == null || !check.isJsonObject() || !check.getAsJsonObject().has("frames")) {
                return gains;
            }
            for (JsonElement element : check.getAsJsonObject().getAsJsonArray("frames")) {
                JsonObject frame = element.getAsJsonObject();
                JsonElement loss = frame.get("lossMagnitudes");
                int index = frame.has("frame") ? frame.get("frame").getAsInt() - 1 : -1;
                if (index >= 0 && index < gains.length && loss != null && !loss.isJsonNull()) {
                    gains[index] = gain(loss.getAsDouble());
                }
            }
        } catch (Exception unreadable) {
            Arrays.fill(gains, 1.0);
        }
        return gains;
    }

    /** The brightening that makes up for {@code lossMagnitudes} of lost starlight, from 1 to {@link #MAX_GAIN}. */
    public static double gain(double lossMagnitudes) {
        if (!Double.isFinite(lossMagnitudes) || lossMagnitudes <= 0) {
            return 1.0;
        }
        return Math.min(MAX_GAIN, Math.pow(10, 0.4 * lossMagnitudes));
    }

    boolean enabled() {
        return enabled;
    }

    /** The frame's brightening; 1 when off, unmeasured or out of range. */
    double gain(int frameIndex) {
        return enabled && frameIndex >= 0 && frameIndex < gains.length ? gains[frameIndex] : 1.0;
    }

    /** The crop of frame {@code frameIndex} as an animation shows it: a new evened crop, or the crop itself when off. */
    short[][] apply(short[][] crop, int frameIndex) {
        if (!enabled || crop == null || crop.length == 0 || crop[0].length == 0) {
            return crop;
        }
        double sky = DisplayImageRenderer.skyLevel(crop);
        if (!Double.isFinite(sky)) {
            return crop;
        }
        return DisplayImageRenderer.evenedOut(crop, sky, gain(frameIndex), PEDESTAL);
    }

    /** A short note for a noticeably brightened frame, such as "cloud, brightened ×2.3"; empty otherwise. */
    String note(int frameIndex) {
        double gain = gain(frameIndex);
        return gain >= NOTED_GAIN ? String.format(Locale.ROOT, "cloud, brightened ×%.1f", gain) : "";
    }

    /** {@code frameLabel} with the frame's note, if it has one. */
    String label(String frameLabel, int frameIndex) {
        String note = note(frameIndex);
        if (note.isEmpty()) {
            return frameLabel;
        }
        return frameLabel == null || frameLabel.isEmpty() ? note : frameLabel + " · " + note;
    }
}
