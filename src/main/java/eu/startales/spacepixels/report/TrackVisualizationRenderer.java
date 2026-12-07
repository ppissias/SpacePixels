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
import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Pixel;
import io.github.ppissias.jtransient.model.Track;
import eu.startales.spacepixels.fits.DisplayImageRenderer;
import eu.startales.spacepixels.detection.PreviewThumbnails;
import eu.startales.spacepixels.detection.RunPreview;
import eu.startales.spacepixels.detection.RunPreviewScope;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Centralizes image rendering helpers used by report sections to crop frames, annotate detections, and persist PNG
 * or GIF visualizations.
 */
final class TrackVisualizationRenderer {

    private static final Logger LOGGER = Logger.getLogger(TrackVisualizationRenderer.class.getName());

    private TrackVisualizationRenderer() {
    }

    static BufferedImage createDisplayImage(short[][] imageData, VisualizationSettings settings) {
        return DisplayImageRenderer.createDisplayImage(
                imageData,
                settings.getAutoStretchBlackSigma(),
                settings.getAutoStretchWhiteSigma());
    }

    static double[] sharedDisplayLevels(Iterable<short[][]> frames, VisualizationSettings settings) {
        return DisplayImageRenderer.sharedDisplayLevels(
                frames,
                settings.getAutoStretchBlackSigma(),
                settings.getAutoStretchWhiteSigma());
    }

    static BufferedImage createDisplayImageAtLevels(short[][] imageData, double[] levels) {
        return DisplayImageRenderer.createDisplayImageAtLevels(imageData, levels[0], levels[1]);
    }

    static void saveLosslessPng(BufferedImage image, File outputFile) throws IOException {
        if (image == null) {
            LOGGER.log(Level.WARNING, "Attempted to save a null image. Skipping.");
            return;
        }

        boolean success = ImageIO.write(image, "png", outputFile);
        if (!success) {
            throw new IOException("No appropriate PNG writer found in ImageIO.");
        }
        offerPreview(image, outputFile);
    }

    static AnimationMetadata saveAnimatedGif(List<BufferedImage> frames, File outputFile, VisualizationSettings settings) throws IOException {
        return saveAnimatedGif(frames, outputFile, settings, null);
    }

    static AnimationMetadata saveAnimatedGif(List<BufferedImage> frames, File outputFile, VisualizationSettings settings, AnimationRegistry registry) throws IOException {
        AnimationMetadata meta = GifSequenceWriter.saveAnimatedGif(frames, outputFile, settings.getGifBlinkSpeedMs(), registry);
        if (!frames.isEmpty()) {
            offerPreview(frames.get(0), outputFile);
        }
        return meta;
    }

    /**
     * Offers a written report picture to the live view, captioned from its file name ("moving track 3 object
     * centric"). Shape and mask diagrams are skipped: they say little at thumbnail size.
     */
    private static void offerPreview(BufferedImage image, File outputFile) {
        String name = outputFile.getName();
        int extension = name.lastIndexOf('.');
        String title = (extension > 0 ? name.substring(0, extension) : name).replace('_', ' ');
        if (title.contains("shape") || title.contains("mask")) {
            return;
        }
        RunPreviewScope.offer(false, () -> RunPreview.of(PreviewThumbnails.fit(image), "Report picture: " + title));
    }

    static short[][] robustEdgeAwareCrop(short[][] fullImage, int cx, int cy, int cropWidth, int cropHeight) {
        int halfWidth = cropWidth / 2;
        int halfHeight = cropHeight / 2;
        short[][] cropped = new short[cropHeight][cropWidth];

        int height = fullImage.length;
        int width = fullImage[0].length;

        for (int y = 0; y < cropHeight; y++) {
            for (int x = 0; x < cropWidth; x++) {
                int sourceY = cy - halfHeight + y;
                int sourceX = cx - halfWidth + x;

                if (sourceY >= 0 && sourceY < height && sourceX >= 0 && sourceX < width) {
                    cropped[y][x] = fullImage[sourceY][sourceX];
                } else {
                    cropped[y][x] = -32768;
                }
            }
        }
        return cropped;
    }

    static BufferedImage createCroppedDisplayImage(short[][] fullImage,
                                                   int cx,
                                                   int cy,
                                                   int cropWidth,
                                                   int cropHeight,
                                                   VisualizationSettings settings) {
        short[][] croppedData = robustEdgeAwareCrop(fullImage, cx, cy, cropWidth, cropHeight);
        return createDisplayImage(croppedData, settings);
    }

    static BufferedImage createStarCentricHighlightedFrame(short[][] rawImage,
                                                           TrackCropGeometry.CropBounds cropBounds,
                                                           DetectedObject highlightedPoint,
                                                           VisualizationSettings settings,
                                                           Color highlightColor,
                                                           String pointLabel,
                                                           String frameLabel,
                                                           boolean antiAlias) {
        return createStarCentricHighlightedFrame(rawImage, cropBounds, highlightedPoint, settings,
                highlightColor, pointLabel, frameLabel, antiAlias, null);
    }

    static BufferedImage createStarCentricHighlightedFrame(short[][] rawImage, TrackCropGeometry.CropBounds cropBounds,
            DetectedObject highlightedPoint, VisualizationSettings settings, Color highlightColor,
            String pointLabel, String frameLabel, boolean antiAlias, double[] levels) {
        short[][] crop = robustEdgeAwareCrop(rawImage, cropBounds.fixedCenterX, cropBounds.fixedCenterY, cropBounds.trackBoxWidth, cropBounds.trackBoxHeight);
        return createHighlightedCrop(crop, cropBounds, highlightedPoint, settings, highlightColor, pointLabel, frameLabel,
                antiAlias, levels);
    }

    /**
     * The crop of frame {@code frameIndex} that an animation shows: centred on ({@code centreX}, {@code centreY}) and
     * evened out as the report's settings ask ({@link EvenFrames}).
     */
    static short[][] animationCrop(DetectionReportContext context, int frameIndex, int centreX, int centreY,
                                   int width, int height) {
        return context.evenFrames.apply(robustEdgeAwareCrop(context.rawFrames.get(frameIndex), centreX, centreY,
                width, height), frameIndex);
    }

    /** The fixed crop of {@code cropBounds} in frame {@code frameIndex}, as an animation shows it. */
    static short[][] animationCrop(DetectionReportContext context, int frameIndex, TrackCropGeometry.CropBounds cropBounds) {
        return animationCrop(context, frameIndex, cropBounds.fixedCenterX, cropBounds.fixedCenterY,
                cropBounds.trackBoxWidth, cropBounds.trackBoxHeight);
    }

    /** {@link #createStarCentricHighlightedFrame} on a crop already made, for example one evened out for an animation. */
    static BufferedImage createHighlightedCrop(short[][] crop, TrackCropGeometry.CropBounds cropBounds,
            DetectedObject highlightedPoint, VisualizationSettings settings, Color highlightColor,
            String pointLabel, String frameLabel, boolean antiAlias, double[] levels) {
        BufferedImage frameImage = levels == null ? createDisplayImage(crop, settings)
                : DisplayImageRenderer.createDisplayImageAtLevels(crop, levels[0], levels[1]);
        Graphics2D g2d = frameImage.createGraphics();
        if (antiAlias) {
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        }

        if (highlightedPoint != null) {
            int localX = (int) Math.round(highlightedPoint.x - cropBounds.startX);
            int localY = (int) Math.round(highlightedPoint.y - cropBounds.startY);
            drawDetectionHighlight(g2d, localX, localY, settings, highlightColor);
            if (pointLabel != null && !pointLabel.isEmpty()) {
                g2d.setFont(new Font("Segoe UI", Font.BOLD, 13));
                g2d.setColor(Color.WHITE);
                g2d.drawString(pointLabel, localX + 18, localY - 18);
            }
        }

        if (frameLabel != null && !frameLabel.isEmpty()) {
            g2d.setFont(new Font("Segoe UI", Font.BOLD, 12));
            g2d.setColor(new Color(255, 255, 255, 230));
            g2d.drawString(frameLabel, 10, 18);
        }

        g2d.dispose();
        return frameImage;
    }

    /** The frame's label in an animation: {@link #frameLabel} with a note when the frame was brightened for cloud. */
    static String animationFrameLabel(DetectionReportContext context, int index) {
        return context.evenFrames.label(frameLabel(context, index), index);
    }

    static String frameLabel(DetectionReportContext context, int index) {
        long timestamp = context.fitsFiles != null && index >= 0 && index < context.fitsFiles.length && context.fitsFiles[index] != null
                ? context.fitsFiles[index].getObservationTimestamp() : -1;
        return "Frame " + (index + 1) + (timestamp > 0 ? " · " + ReportFormat.formatUtcTimestamp(timestamp) : "");
    }

    static BufferedImage createSingleStreakShapeImage(List<DetectedObject> points,
                                                      int cropWidth,
                                                      int cropHeight,
                                                      int startX,
                                                      int startY,
                                                      boolean drawCentroid) {
        BufferedImage image = new BufferedImage(cropWidth, cropHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();

        g2d.setColor(Color.BLACK);
        g2d.fillRect(0, 0, cropWidth, cropHeight);

        for (DetectedObject pt : points) {
            if (pt.rawPixels != null) {
                for (Pixel p : pt.rawPixels) {
                    int x = p.x - startX;
                    int y = p.y - startY;
                    if (x >= 0 && x < cropWidth && y >= 0 && y < cropHeight) {
                        image.setRGB(x, y, new Color(255, 80, 80).getRGB());
                    }
                }
                if (drawCentroid) {
                    g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int cx = (int) Math.round(pt.x - startX);
                    int cy = (int) Math.round(pt.y - startY);
                    g2d.setColor(Color.WHITE);
                    g2d.setStroke(new BasicStroke(1.5f));
                    g2d.drawOval(cx - 3, cy - 3, 6, 6);
                }
            }
        }

        g2d.dispose();
        return image;
    }

    static BufferedImage createTrackShapeImage(Track track,
                                               int cropWidth,
                                               int cropHeight,
                                               int startX,
                                               int startY) {
        BufferedImage image = new BufferedImage(cropWidth, cropHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();

        g2d.setColor(Color.BLACK);
        g2d.fillRect(0, 0, cropWidth, cropHeight);

        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2d.setColor(new Color(100, 150, 255));
        g2d.setStroke(new BasicStroke(2.0f));

        for (int i = 0; i < track.points.size() - 1; i++) {
            DetectedObject p1 = track.points.get(i);
            DetectedObject p2 = track.points.get(i + 1);

            int x1 = (int) Math.round(p1.x - startX);
            int y1 = (int) Math.round(p1.y - startY);
            int x2 = (int) Math.round(p2.x - startX);
            int y2 = (int) Math.round(p2.y - startY);

            g2d.drawLine(x1, y1, x2, y2);
        }

        for (int i = 0; i < track.points.size(); i++) {
            DetectedObject p = track.points.get(i);
            int x = (int) Math.round(p.x - startX);
            int y = (int) Math.round(p.y - startY);

            g2d.setColor(Color.RED);
            g2d.fillOval(x - 4, y - 4, 8, 8);

            g2d.setColor(Color.WHITE);
            g2d.setFont(new Font("Monospaced", Font.BOLD, 12));
            g2d.drawString(String.valueOf(i + 1), x + 6, y - 6);
        }

        g2d.dispose();
        return image;
    }

    private static void drawDetectionHighlight(Graphics2D g2d,
                                               int localX,
                                               int localY,
                                               VisualizationSettings settings,
                                               Color highlightColor) {
        g2d.setColor(highlightColor != null ? highlightColor : Color.WHITE);
        g2d.setStroke(new BasicStroke(settings.getTargetCircleStrokeWidth()));
        g2d.drawOval(
                localX - settings.getTargetCircleRadius(),
                localY - settings.getTargetCircleRadius(),
                settings.getTargetCircleRadius() * 2,
                settings.getTargetCircleRadius() * 2);
    }
}
