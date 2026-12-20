/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Progress of a fixed-camera run as one percentage for the whole run. Each stage gets a share of the bar in
 * proportion to its expected work, measured as the time of one detection frame on the same frames; the stage
 * reports how far through itself it is, and every progress line carries the whole run's percentage.
 *
 * <p>The lines are the same text the command line prints; only a window needs the percentage.</p>
 */
public final class TransientProgress implements Consumer<String> {
    /** Receives each progress line with the run's percentage so far. */
    @FunctionalInterface
    public interface Listener {
        /**
         * One progress line.
         *
         * @param percent the whole run's progress, 0 to 99 while it runs
         * @param line the progress text
         */
        void update(int percent, String line);
    }

    /** The stages of a run, in the order they run. */
    enum Stage { DECODE, SCREEN, DETECT, AUTO_TUNE, SENSITIVITY, REPORT }

    /**
     * Decoding one camera RAW frame with Siril, in detection frames: at 4.5 MP, 0.45 s from a solid-state disk and
     * 2.1 s from a hard disk, against about 0.5 to 0.9 s for detection.
     */
    static final double DECODE_COST = 1.5;
    /** Screening one frame, in detection frames. */
    static final double SCREEN_COST = 0.45;
    /** Writing the report, per frame of the run, in detection frames. */
    static final double REPORT_COST = 0.05;
    /** Writing the report, per event (three cut-outs and a share of a full-size frame view), in detection frames. */
    static final double REPORT_EVENT_COST = 0.08;
    /**
     * The sensitivity measurement in detection frames: 900 injections, about one per three frames of each block in a
     * pass, the blocks of a pass detected side by side, come to about 2,700 frame times divided by the block count;
     * three blocks are usual.
     */
    static final double SENSITIVITY_COST = 900.0;

    private final Listener listener;
    /** False for a listener that only prints lines, which must not see a line twice. */
    private final boolean wantsPercent;
    private final Map<Stage, Double> weights = new EnumMap<>(Stage.class);
    private double total;
    private double finished;
    private Stage current;
    private volatile double within;
    private String lastLine;
    private int lastPercent = -1;
    /** The highest percentage given so far: a re-planned stage may slow the bar but never moves it back. */
    private int highest;

    /**
     * Creates a progress that passes each line and its percentage to {@code listener}.
     *
     * @param listener receiver, or null for none
     */
    public TransientProgress(Listener listener) {
        this(listener, true);
    }

    private TransientProgress(Listener listener, boolean wantsPercent) {
        this.listener = listener;
        this.wantsPercent = wantsPercent;
    }

    /** A progress that passes only the lines on, as the command line wants; null gives a silent progress. */
    static TransientProgress lines(Consumer<String> lines) {
        if (lines instanceof TransientProgress progress) return progress;
        return new TransientProgress(lines == null ? null : (percent, line) -> lines.accept(line), false);
    }

    /**
     * Plans the run's stages and their expected work; a stage left out takes no share of the bar.
     *
     * @param planned expected work per stage, in detection frames
     */
    void plan(Map<Stage, Double> planned) {
        weights.clear();
        total = 0;
        for (Map.Entry<Stage, Double> entry : planned.entrySet()) {
            double weight = Math.max(0.0, entry.getValue());
            weights.put(entry.getKey(), weight);
            total += weight;
        }
        finished = 0;
        current = null;
        within = 0;
        highest = 0;
    }

    /**
     * Changes the expected work of a stage that has not started, such as the report once the event count is known.
     *
     * @param stage the stage
     * @param weight its expected work, in detection frames
     */
    void replan(Stage stage, double weight) {
        double old = weights.getOrDefault(stage, 0.0);
        double now = Math.max(0.0, weight);
        weights.put(stage, now);
        total += now - old;
    }

    /** Starts {@code stage}: the stages before it count as done. */
    void begin(Stage stage) {
        double before = 0;
        for (Map.Entry<Stage, Double> entry : weights.entrySet()) {
            if (entry.getKey().ordinal() < stage.ordinal()) before += entry.getValue();
        }
        finished = before;
        current = stage;
        within = 0;
    }

    /** How far through the current stage the run is, 0 to 1. */
    void within(double fraction) {
        within = Math.max(0.0, Math.min(1.0, fraction));
    }

    /** {@code done} of {@code count} steps of the current stage. */
    void step(int done, int count) {
        within(count <= 0 ? 1.0 : done / (double) count);
    }

    /** The whole run's progress so far, 0 to 99; it never falls. */
    int percent() {
        if (!(total > 0)) return highest;
        double weight = current == null ? 0.0 : weights.getOrDefault(current, 0.0);
        double value = 100.0 * (finished + weight * within) / total;
        highest = Math.max(highest, (int) Math.max(0, Math.min(99, Math.floor(value))));
        return highest;
    }

    /** Sends a progress line with the run's percentage. */
    @Override
    public void accept(String line) {
        lastLine = line;
        lastPercent = percent();
        if (listener != null) listener.update(lastPercent, line);
    }

    /**
     * Sends the last line again when the percentage has moved since, for steps that print no line of their own; a
     * listener that only prints lines is not called.
     */
    void refresh() {
        if (wantsPercent && lastLine != null && percent() != lastPercent) accept(lastLine);
    }
}
