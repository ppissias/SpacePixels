/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.detection.PreviewThumbnails;
import eu.startales.spacepixels.detection.RunPreview;
import eu.startales.spacepixels.detection.RunPreviewScope;
import eu.startales.spacepixels.detection.RunPreviewSink;
import io.github.ppissias.jtransient.fixedcamera.CameraDetector;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pictures of a fixed-camera run for the progress window's live view. The window asks for a picture about every
 * three seconds; the run only answers that question, and the picture is drawn on a background thread from a reduced
 * copy or a small cut-out. Runs without a live view, such as the command line's, make no picture.
 */
final class TransientLivePictures {
    /** The long side of a whole-frame picture in pixels, as the other live-view pictures. */
    static final int LONG_SIDE = 420;
    /** The size of a cut-out around an injected object, at the frame's own scale. */
    static final int CROP_WIDTH = 420;
    static final int CROP_HEIGHT = 280;
    /** Ring colour of an injected object the detector found as the right kind. */
    static final Color FOUND = new Color(90, 230, 110);
    /** Ring colour of an injected object found as another kind or merged with a real object. */
    static final Color OTHER = new Color(255, 180, 40);
    /** Ring colour of an injected object the detector missed. */
    static final Color MISSED = new Color(240, 70, 60);

    private TransientLivePictures() {
    }

    /** Offers a picture of a whole frame; nothing happens without a live view or while one is not wanted. */
    static void offerFrame(RunPreviewSink sink, short[][] pixels, String caption) {
        if (sink == null || pixels == null || pixels.length == 0) return;
        RunPreviewScope.offerInBackground(sink, () -> RunPreview.of(frame(pixels, List.of()), caption));
    }

    /** Offers a picture that is drawn already, such as a report cut-out, reduced to the live view's size. */
    static void offerImage(RunPreviewSink sink, BufferedImage image, String caption) {
        if (sink == null || image == null) return;
        RunPreviewScope.offerInBackground(sink, () -> RunPreview.of(PreviewThumbnails.fit(image), caption));
    }

    /**
     * Offers a full-resolution cut-out around an injected object with a ring in {@code color}.
     *
     * @param sink the run's live view, or null
     * @param pixels the frame with the object injected
     * @param x object centre, frame pixels
     * @param y object centre, frame pixels
     * @param radius ring radius in frame pixels
     * @param color ring colour: {@link #FOUND}, {@link #OTHER} or {@link #MISSED}
     * @param caption picture caption
     */
    static void offerRing(RunPreviewSink sink, short[][] pixels, double x, double y, double radius, Color color,
                          String caption) {
        if (sink == null || pixels == null || pixels.length == 0) return;
        RunPreviewScope.offerInBackground(sink, () -> RunPreview.of(ringed(pixels, x, y, radius, color), caption));
    }

    /**
     * A frame reduced by averaging blocks of pixels to at most {@link #LONG_SIDE} pixels, with the report's stretch
     * from the full frame, and {@code events} outlined in the report's colours.
     */
    static BufferedImage frame(short[][] pixels, List<CameraEvent> events) {
        int height = pixels.length;
        int width = pixels[0].length;
        int block = Math.max(1, (int) Math.ceil(Math.max(width, height) / (double) LONG_SIDE));
        short[][] reduced = reduce(pixels, block);
        // The full frame's levels, as the report's event map uses: block means are much less noisy than pixels.
        double[] levels = TransientImageRenderer.stretchLevels(pixels);
        BufferedImage image = TransientImageRenderer.renderGray(reduced, levels[0], levels[1]);
        if (events.isEmpty()) return image;
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            double scale = 1.0 / block;
            for (CameraEvent event : events) {
                g.setColor(TransientImageRenderer.eventColor(event.kind));
                double cx = event.x * scale, cy = event.y * scale;
                if (event.length >= 2.0 && event.kind != CameraEventKind.POINT_FLASH) {
                    g.draw(new Line2D.Double(event.x1 * scale, event.y1 * scale, event.x2 * scale, event.y2 * scale));
                }
                double r = Math.max(5.0, 0.5 * event.length * scale + 3.0);
                if (event.kind == CameraEventKind.POINT_FLASH || event.length < 2.0) {
                    g.draw(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
                }
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    /** A cut-out of the frame at its own scale around (x, y), stretched on its own, with a ring. */
    static BufferedImage ringed(short[][] pixels, double x, double y, double radius, Color color) {
        int height = pixels.length;
        int width = pixels[0].length;
        int cropWidth = Math.min(CROP_WIDTH, width);
        int cropHeight = Math.min(CROP_HEIGHT, height);
        int left = Math.max(0, Math.min(width - cropWidth, (int) Math.round(x - cropWidth / 2.0)));
        int top = Math.max(0, Math.min(height - cropHeight, (int) Math.round(y - cropHeight / 2.0)));
        short[][] crop = new short[cropHeight][];
        for (int row = 0; row < cropHeight; row++) {
            crop[row] = java.util.Arrays.copyOfRange(pixels[top + row], left, left + cropWidth);
        }
        double[] levels = TransientImageRenderer.stretchLevels(crop);
        BufferedImage image = TransientImageRenderer.renderGray(crop, levels[0], levels[1]);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(2.0f));
            g.setColor(color);
            double r = Math.max(8.0, radius);
            g.draw(new Ellipse2D.Double(x - left - r, y - top - r, 2 * r, 2 * r));
        } finally {
            g.dispose();
        }
        return image;
    }

    /** Block means of the pixels that hold data, as the session pictures reduce their frames. */
    static short[][] reduce(short[][] pixels, int block) {
        int height = pixels.length;
        int width = pixels[0].length;
        if (block <= 1) return pixels;
        int reducedWidth = (width + block - 1) / block;
        int reducedHeight = (height + block - 1) / block;
        short[][] reduced = new short[reducedHeight][reducedWidth];
        long[] sums = new long[reducedWidth];
        int[] counts = new int[reducedWidth];
        for (int reducedY = 0; reducedY < reducedHeight; reducedY++) {
            java.util.Arrays.fill(sums, 0);
            java.util.Arrays.fill(counts, 0);
            int lastRow = Math.min(height, (reducedY + 1) * block);
            for (int y = reducedY * block; y < lastRow; y++) {
                short[] row = pixels[y];
                for (int x = 0; x < width; x++) {
                    int column = x / block;
                    sums[column] += row[x];
                    counts[column]++;
                }
            }
            for (int column = 0; column < reducedWidth; column++) {
                reduced[reducedY][column] = (short) Math.round(sums[column] / (double) Math.max(1, counts[column]));
            }
        }
        return reduced;
    }

    /** "3 new events (2 streaks, 1 dotted trail)", with {@code noun} for "events" or "candidates". */
    static String describe(List<CameraEvent> events, String noun) {
        Map<CameraEventKind, Integer> byKind = new EnumMap<>(CameraEventKind.class);
        for (CameraEvent event : events) byKind.merge(event.kind, 1, Integer::sum);
        List<String> parts = new ArrayList<>();
        for (Map.Entry<CameraEventKind, Integer> entry : byKind.entrySet()) {
            int count = entry.getValue();
            String name = switch (entry.getKey()) {
                case STREAK -> count == 1 ? "streak" : "streaks";
                case STREAK_TRACK -> count == 1 ? "track" : "tracks";
                case DOTTED_TRAIL -> count == 1 ? "dotted trail" : "dotted trails";
                case POINT_FLASH -> count == 1 ? "point flash" : "point flashes";
            };
            parts.add(count + " " + name);
        }
        return events.size() + " new " + noun + " (" + String.join(", ", parts) + ")";
    }

    /**
     * Follows a detection pass for the live view. A picture shows the newest frame read, or, when the detector has
     * returned events since the last picture, the newest of their frames still held by the detector, with those events
     * outlined. It keeps only frames the detector itself still holds, so it adds no frames to memory.
     */
    static final class DetectionView {
        private final RunPreviewSink sink;
        private final String stage;
        private final String noun;
        private final int frameCount;
        private final Map<Integer, short[][]> held = new HashMap<>();
        private final AtomicReference<Shot> pendingEvents = new AtomicReference<>();

        /** Frame pixels with the events to outline on them. */
        private record Shot(int frameIndex, short[][] pixels, List<CameraEvent> events) { }

        /**
         * @param sink the run's live view, or null for none
         * @param stage caption start, such as "Detection"
         * @param noun what the events are called in the caption, "events" or "candidates"
         * @param frameCount frames in the pass
         */
        DetectionView(RunPreviewSink sink, String stage, String noun, int frameCount) {
            this.sink = sink;
            this.stage = stage;
            this.noun = noun;
            this.frameCount = frameCount;
        }

        /**
         * Called after the detector has accepted a frame.
         *
         * @param frameIndex the frame's index in the run
         * @param pixels the frame's pixels, as given to the detector
         * @param events the events the detector returned for this frame
         * @param detector the detector, asked which frames it still holds
         */
        void accepted(int frameIndex, short[][] pixels, List<CameraEvent> events, CameraDetector detector) {
            if (sink == null) return;
            held.put(frameIndex, pixels);
            held.keySet().removeIf(index -> !detector.isRetained(index));
            if (!events.isEmpty()) {
                int newest = -1;
                for (CameraEvent event : events) {
                    for (int index : event.frameIndices) if (index > newest && held.containsKey(index)) newest = index;
                }
                if (newest >= 0) {
                    List<CameraEvent> shown = new ArrayList<>();
                    for (CameraEvent event : events) {
                        for (int index : event.frameIndices) {
                            if (index == newest) {
                                shown.add(event);
                                break;
                            }
                        }
                    }
                    pendingEvents.set(new Shot(newest, held.get(newest), shown));
                }
            }
            String caption = stage + " · frame " + (frameIndex + 1) + " of " + frameCount;
            RunPreviewScope.offerInBackground(sink, () -> {
                Shot shot = pendingEvents.getAndSet(null);
                if (shot != null) {
                    return RunPreview.of(frame(shot.pixels(), shot.events()), stage + " · frame "
                            + (shot.frameIndex() + 1) + " of " + frameCount + " · " + describe(shot.events(), noun));
                }
                return RunPreview.of(frame(pixels, List.of()), caption);
            });
        }
    }
}
