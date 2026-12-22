/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Renders fixed-camera frames and event overlays for the transient report: display-stretched
 * grayscale images, outlined cut-outs and thumbnails. Rendering runs headless.
 */
final class TransientImageRenderer {
    private static final Color STREAK_COLOR = new Color(255, 85, 51);
    private static final Color TRACK_COLOR = new Color(255, 204, 51);
    private static final Color DOTTED_COLOR = new Color(90, 220, 255);
    private static final Color FLASH_COLOR = new Color(120, 255, 120);
    private static final Color MASK_COLOR = new Color(0, 220, 120, 95);
    private static final Color EXCLUDED_COLOR = new Color(255, 180, 40);

    private TransientImageRenderer() {
    }

    /** Returns the sky median and robust noise of a grayscale frame. */
    static double[] skyStats(short[][] gray) {
        int h = gray.length, w = gray[0].length;
        int[] hist = new int[65536];
        long total = 0;
        for (short[] row : gray) {
            for (short v : row) {
                int u = v & 0xFFFF;
                hist[u]++;
                total++;
            }
        }
        long target = total / 2, cum = 0;
        int median = 0;
        for (int i = 0; i < hist.length; i++) {
            cum += hist[i];
            if (cum > target) {
                median = i;
                break;
            }
        }
        int[] diff = new int[65536];
        long dtotal = 0;
        int step = Math.max(1, w / 800);
        for (int y = 0; y < h; y += 2) {
            short[] row = gray[y];
            for (int x = 0; x + step < w; x += step) {
                int a = row[x] & 0xFFFF, b = row[x + step] & 0xFFFF;
                diff[Math.abs(b - a)]++;
                dtotal++;
            }
        }
        long dtarget = dtotal / 2, dcum = 0;
        int dm = 0;
        for (int i = 0; i < diff.length; i++) {
            dcum += diff[i];
            if (dcum > dtarget) {
                dm = i;
                break;
            }
        }
        double noise = 1.4826 * dm / Math.sqrt(2.0 * step);
        if (!(noise > 0.05)) noise = 1.0;
        return new double[]{median, noise};
    }

    /** Computes display black and white levels from the sky median and robust noise. */
    static double[] stretchLevels(short[][] gray) {
        double[] stats = skyStats(gray);
        double sky = stats[0], noise = stats[1];
        double black = Math.max(0.0, sky - 1.2 * noise);
        double white = Math.min(65535.0, sky + Math.max(28.0 * noise, 20.0));
        if (white <= black) white = black + 1.0;
        return new double[]{black, white};
    }

    /** Renders a grayscale frame with square-root display stretch. */
    static BufferedImage renderGray(short[][] gray, double black, double white) {
        int h = gray.length, w = gray[0].length;
        int[] lut = new int[65536];
        double span = Math.max(1e-6, white - black);
        for (int i = 0; i < lut.length; i++) {
            double t = (i - black) / span;
            if (t < 0) t = 0;
            if (t > 1) t = 1;
            int v = (int) Math.round(255.0 * Math.sqrt(t));
            lut[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            short[] src = gray[y];
            for (int x = 0; x < w; x++) row[x] = lut[src[x] & 0xFFFF];
            image.setRGB(0, y, w, 1, row, 0, w);
        }
        return image;
    }

    /** Returns the overlay colour for an event kind. */
    static Color eventColor(CameraEventKind kind) {
        return switch (kind) {
            case STREAK -> STREAK_COLOR;
            case STREAK_TRACK -> TRACK_COLOR;
            case DOTTED_TRAIL -> DOTTED_COLOR;
            case POINT_FLASH -> FLASH_COLOR;
        };
    }

    /**
     * Draws an outline around an event, at the margin's distance so that the event stays free. Poor-condition events
     * use an amber dashed style.
     */
    static void drawEvent(Graphics2D g, CameraEvent event, double offsetX, double offsetY, double margin, String label,
                          boolean poor) {
        Color color = poor ? new Color(255, 140, 0) : eventColor(event.kind);
        g.setColor(color);
        if (poor) g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f,
                new float[]{7f, 4f}, 0f));
        else g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        EventOutline outline = EventOutline.of(event);
        g.draw(outline.shape(margin, offsetX, offsetY));
        if (label != null && !label.isEmpty()) {
            g.setStroke(new BasicStroke(1.0f));
            double[] at = outline.label(margin);
            int tx = (int) Math.round(at[0] - offsetX - 3.5 * label.length());
            int ty = (int) Math.max(13, Math.round(at[1] - offsetY));
            g.setColor(new Color(0, 0, 0, 190));
            g.fillRect(tx - 2, ty - 12, 7 * label.length() + 4, 14);
            g.setColor(color);
            g.drawString(label, tx, ty);
        }
    }

    /** Renders a frame with all the events outlined and labelled; those in poor conditions in amber dashes. */
    static BufferedImage renderWithEvents(short[][] gray, double black, double white, List<TransientEventView> views,
                                          double margin) {
        BufferedImage image = renderGray(gray, black, white);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (TransientEventView v : views) {
            drawEvent(g, v.event, 0, 0, margin, v.poor ? v.id + " poor" : v.id, v.poor);
        }
        g.dispose();
        return image;
    }

    /** Returns the cut-out rectangle {x0, y0, width, height} around an event, clipped to the frame. */
    static int[] cutoutRect(CameraEvent event, int frameWidth, int frameHeight) {
        double minX = Math.min(event.x1, event.x2), maxX = Math.max(event.x1, event.x2);
        double minY = Math.min(event.y1, event.y2), maxY = Math.max(event.y1, event.y2);
        if (event.kind.equals(CameraEventKind.POINT_FLASH)) {
            minX = maxX = event.x;
            minY = maxY = event.y;
        }
        double cx = 0.5 * (minX + maxX);
        double cy = 0.5 * (minY + maxY);
        double half = Math.max(48.0, Math.max(maxX - minX, maxY - minY) / 2.0 + 24.0);
        half = Math.min(300.0, half);
        int x0 = (int) Math.max(0, Math.floor(cx - half));
        int y0 = (int) Math.max(0, Math.floor(cy - half));
        int x1 = (int) Math.min(frameWidth, Math.ceil(cx + half));
        int y1 = (int) Math.min(frameHeight, Math.ceil(cy + half));
        if (x1 - x0 < 16) x1 = Math.min(frameWidth, x0 + 16);
        if (y1 - y0 < 16) y1 = Math.min(frameHeight, y0 + 16);
        return new int[]{x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0)};
    }

    /** Renders a crop of a grayscale frame, without marks. */
    static BufferedImage renderCrop(short[][] gray, int[] rect, double black, double white) {
        int x0 = rect[0], y0 = rect[1], cw = rect[2], ch = rect[3];
        int h = gray.length, w = gray[0].length;
        int[] lut = new int[65536];
        double span = Math.max(1e-6, white - black);
        for (int i = 0; i < lut.length; i++) {
            double t = (i - black) / span;
            if (t < 0) t = 0;
            if (t > 1) t = 1;
            int v = (int) Math.round(255.0 * Math.sqrt(t));
            lut[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        BufferedImage image = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[cw];
        for (int yy = 0; yy < ch; yy++) {
            int sy = Math.min(h - 1, y0 + yy);
            short[] src = gray[sy];
            for (int xx = 0; xx < cw; xx++) {
                int sx = Math.min(w - 1, x0 + xx);
                row[xx] = lut[src[sx] & 0xFFFF];
            }
            image.setRGB(0, yy, cw, 1, row, 0, cw);
        }
        return image;
    }

    /** A copy of a crop with its event outlined, for the progress window's live view. */
    static BufferedImage withOutline(BufferedImage crop, int[] rect, TransientEventView view) {
        BufferedImage image = new BufferedImage(crop.getWidth(), crop.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(crop, 0, 0, null);
        drawEvent(g, view.picture, rect[0], rect[1], EventOutline.margin(rect[2], 300), null, view.poor);
        g.dispose();
        return image;
    }

    /** Renders a frame with foreground mask, hot pixels and excluded rectangles overlaid. */
    static BufferedImage renderMasks(short[][] gray, double black, double white, boolean[][] foreground,
                                     boolean[][] hot, int[][] excluded, int width, int height) {
        BufferedImage image = renderGray(gray, black, white);
        Graphics2D g = image.createGraphics();
        if (foreground != null) {
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                image.getRGB(0, y, width, 1, row, 0, width);
                for (int x = 0; x < width; x++) {
                    if (foreground[y][x]) {
                        int rgb = row[x];
                        int r = (rgb >> 16) & 255, gg = (rgb >> 8) & 255, b = rgb & 255;
                        r = (int) (0.65 * r + 0.35 * MASK_COLOR.getRed());
                        gg = (int) (0.65 * gg + 0.35 * MASK_COLOR.getGreen());
                        b = (int) (0.65 * b + 0.35 * MASK_COLOR.getBlue());
                        row[x] = 0xFF000000 | (r << 16) | (gg << 8) | b;
                    }
                }
                image.setRGB(0, y, width, 1, row, 0, width);
            }
        }
        if (hot != null) {
            g.setColor(new Color(255, 70, 70));
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    if (hot[y][x]) g.fillRect(x, y, 1, 1);
                }
            }
        }
        if (excluded != null) {
            g.setColor(EXCLUDED_COLOR);
            g.setStroke(new BasicStroke(2.0f));
            for (int[] r : excluded) {
                if (r != null && r.length >= 4) g.drawRect(r[0], r[1], r[2], r[3]);
            }
        }
        g.dispose();
        return image;
    }

    /** Draws the motion model's star paths over a reference frame. */
    static BufferedImage renderStarPaths(short[][] gray, double black, double white,
                                         io.github.ppissias.jtransient.fixedcamera.SegmentModel segment,
                                         double arrowSeconds) {
        BufferedImage image = renderGray(gray, black, white);
        if (segment == null || segment.motionModel == null) return image;
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(255, 230, 90));
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        int w = gray[0].length, h = gray.length;
        int cols = 8, rows = 5;
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                double x = w * (i + 0.5) / cols;
                double y = h * (j + 0.5) / rows;
                double[] p = segment.motionModel.predict(x, y, arrowSeconds);
                g.draw(new Line2D.Double(x, y, p[0], p[1]));
                double dx = p[0] - x, dy = p[1] - y;
                double len = Math.hypot(dx, dy);
                if (len > 2) {
                    double ux = dx / len, uy = dy / len;
                    g.draw(new Line2D.Double(p[0], p[1], p[0] - 6 * ux + 4 * uy, p[1] - 6 * uy - 4 * ux));
                    g.draw(new Line2D.Double(p[0], p[1], p[0] - 6 * ux - 4 * uy, p[1] - 6 * uy + 4 * ux));
                }
                g.fill(new Ellipse2D.Double(x - 2.0, y - 2.0, 4.0, 4.0));
            }
        }
        g.dispose();
        return image;
    }

    /** Scales an image to the requested width keeping the aspect ratio. */
    static BufferedImage scaleToWidth(BufferedImage source, int targetWidth) {
        if (source.getWidth() <= targetWidth) return source;
        int h = Math.max(1, (int) Math.round(source.getHeight() * (targetWidth / (double) source.getWidth())));
        BufferedImage out = new BufferedImage(targetWidth, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, 0, 0, targetWidth, h, null);
        g.dispose();
        return out;
    }

    /** Writes a PNG image atomically. */
    static void writePng(Path target, BufferedImage image) throws IOException {
        eu.startales.spacepixels.util.StagedFile.write(target.toFile(), staged -> ImageIO.write(image, "png", staged.toFile()));
    }

    /** Writes a JPEG image atomically with the given quality (0..1). */
    static void writeJpeg(Path target, BufferedImage image, float quality) throws IOException {
        eu.startales.spacepixels.util.StagedFile.write(target.toFile(), staged -> {
            ImageWriter writer = null;
            var it = ImageIO.getImageWritersByFormatName("jpeg");
            if (it.hasNext()) writer = it.next();
            if (writer == null) {
                ImageIO.write(image, "jpg", staged.toFile());
                return;
            }
            try (ImageOutputStream out = ImageIO.createImageOutputStream(staged.toFile())) {
                writer.setOutput(out);
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(quality);
                writer.write(null, new IIOImage(image, null, null), param);
            } finally {
                writer.dispose();
            }
        });
    }

    /** Returns an RGB colour sample from a colour image around a position, or null. */
    static int[] colourAt(BufferedImage color, double x, double y) {
        if (color == null) return null;
        if (x < 0 || y < 0 || x >= color.getWidth() || y >= color.getHeight()) return null;
        int ix = (int) Math.round(x), iy = (int) Math.round(y);
        int bestX = ix, bestY = iy, bestLuma = -1;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int xx = ix + dx, yy = iy + dy;
                if (xx < 0 || yy < 0 || xx >= color.getWidth() || yy >= color.getHeight()) continue;
                int rgb = color.getRGB(xx, yy);
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                int luma = 299 * r + 587 * g + 114 * b;
                if (luma > bestLuma) {
                    bestLuma = luma;
                    bestX = xx;
                    bestY = yy;
                }
            }
        }
        if (bestX < 0 || bestY < 0 || bestX >= color.getWidth() || bestY >= color.getHeight()) return null;
        int rgb = color.getRGB(bestX, bestY);
        return new int[]{(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255};
    }

    /** Formats an RGB sample as text. */
    static String colourText(int[] rgb) {
        return rgb == null ? "not measured" : String.format(Locale.ROOT, "RGB %d, %d, %d", rgb[0], rgb[1], rgb[2]);
    }
}
