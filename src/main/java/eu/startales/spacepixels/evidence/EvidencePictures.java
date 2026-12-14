/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.evidence;

import eu.startales.spacepixels.board.Cutouts;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Draws the evidence pictures of {@link MotionStacks}: the three stacks of a night side by side, the evidence panel of
 * several nights, the strip of the object on each night, and the captioned steps of an animation. Every picture keeps
 * whole pixels (each enlarged by a whole factor), a straight stretch, two ticks beside the object, and a scale bar and
 * the directions of north and east when the frame's scale and orientation are known.
 */
public final class EvidencePictures {
    /** The ticks' colour. */
    public static final Color MARK = new Color(255, 176, 40);
    /** The steps' stretch: 1.5σ below to 6σ above the sky, so a faint object stands out more than at the board's 2σ to 8σ. */
    public static final Cutouts.Stretch STEP_STRETCH = new Cutouts.Stretch(1.5, 6, 0);
    /** Titles of the three stacks. */
    public static final List<String> TITLES = List.of("Stacked on the stars", "Stacked along the motion", "Stars removed");
    private static final Color CAPTION_BACKGROUND = new Color(18, 18, 22);
    private static final int[] BAR_ARCSEC = {1, 2, 5, 10, 20, 30, 60, 120, 300, 600};

    private EvidencePictures() { }

    /**
     * What a night's pictures say about it: its date (UTC, e.g. {@code 2024-10-31/11-01} for a night across midnight),
     * the times of its first and last frames, how many frames were used of how many, the filter and the detector, its
     * stacks, its pixel scale in arcseconds (NaN when unknown) and the directions of north and east in its frame pixels
     * (x to the right, y up; null when unknown).
     */
    public record Night(String date, String times, String frames, String band, String detector, MotionStacks.Trio trio,
                        double pixelScaleArcsec, double[] north, double[] east) { }

    /** A sans-serif font of a size in pixels. */
    static Font font(int size, boolean bold) {
        return new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size);
    }

    /**
     * A stack as a picture, enlarged {@code scale} times, with the ticks at its centre; with {@code annotate}, also the
     * scale bar and north and east. A missing stack is drawn as an empty tile.
     */
    public static BufferedImage tile(float[][] stack, int scale, boolean annotate, Night night) {
        return tile(stack, scale, annotate, night, false);
    }

    /**
     * As {@link #tile(float[][], int, boolean, Night)}; with {@code firstRowAtTop} the frame's first row is drawn at the
     * top, as the detection report shows frames, instead of at the bottom, as FITS stores them.
     */
    public static BufferedImage tile(float[][] stack, int scale, boolean annotate, Night night, boolean firstRowAtTop) {
        return tile(stack, scale, annotate, night, firstRowAtTop, null);
    }

    /** As {@link #tile(float[][], int, boolean, Night, boolean)}, drawn with the given levels (null: the stack's own). */
    private static BufferedImage tile(float[][] stack, int scale, boolean annotate, Night night, boolean firstRowAtTop,
                                      Cutouts.Levels levels) {
        int side = MotionStacks.TILE * scale;
        BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (stack == null) {
                g.setColor(new Color(40, 40, 46));
                g.fillRect(0, 0, side, side);
                return out;
            }
            float[][] shown = firstRowAtTop ? flipRows(stack) : stack;
            g.drawImage(levels == null ? Cutouts.render(shown) : Cutouts.render(shown, levels, Cutouts.Stretch.FIXED), 0, 0, side, side, null);
            g.setColor(MARK);
            TickMarks.draw(g, side / 2.0, side / 2.0, scale);
            if (annotate) annotate(g, side, side, scale, night, firstRowAtTop);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** The rows of a tile in the opposite order. */
    private static float[][] flipRows(float[][] tile) {
        float[][] out = new float[tile.length][];
        for (int y = 0; y < tile.length; y++) out[y] = tile[tile.length - 1 - y];
        return out;
    }

    /** Draws the scale bar (bottom left) and north and east (top right) on a picture of {@code scale} screen pixels per frame pixel. */
    static void annotate(Graphics2D g, int width, int height, double scale, Night night) {
        annotate(g, width, height, scale, night, false);
    }

    /** As {@link #annotate(Graphics2D, int, int, double, Night)}, for a picture with the frame's first row at the top or bottom. */
    static void annotate(Graphics2D g, int width, int height, double scale, Night night, boolean firstRowAtTop) {
        if (night == null) return;
        g.setColor(Color.WHITE);
        if (night.pixelScaleArcsec() > 0) {
            double widthArcsec = width / scale * night.pixelScaleArcsec();
            int bar = BAR_ARCSEC[0];
            for (int b : BAR_ARCSEC) if (b <= widthArcsec / 4) bar = b;
            double length = bar / night.pixelScaleArcsec() * scale;
            int y = height - Math.max(8, height / 30);
            g.setStroke(new BasicStroke(3f));
            g.draw(new Line2D.Double(10, y, 10 + length, y));
            g.setFont(font(Math.max(12, Math.min(20, width / 18)), true));
            g.drawString(bar < 60 ? bar + "″" : bar / 60 + "′", 10, y - 6);
        }
        if (night.north() != null && night.east() != null) {
            double arm = Math.max(14, Math.min(width, height) * 0.11);
            g.setFont(font(Math.max(11, (int) (arm * 0.55)), true));
            // Room for an arm and its label on every side, whichever way the frame is turned.
            double reach = arm + g.getFontMetrics().getHeight() * 1.2;
            double ox = width - reach - 4, oy = reach + 4;
            arrow(g, ox, oy, night.north(), arm, "N", firstRowAtTop);
            arrow(g, ox, oy, night.east(), arm, "E", firstRowAtTop);
        }
    }

    /** An arrow from (ox, oy) along a direction in frame pixels, labelled at its tip. */
    private static void arrow(Graphics2D g, double ox, double oy, double[] direction, double arm, String label, boolean firstRowAtTop) {
        double len = Math.hypot(direction[0], direction[1]);
        if (!(len > 0)) return;
        double ux = direction[0] / len, uy = (firstRowAtTop ? direction[1] : -direction[1]) / len;
        g.setStroke(new BasicStroke(2f));
        g.draw(new Line2D.Double(ox, oy, ox + ux * arm, oy + uy * arm));
        var fm = g.getFontMetrics();
        double lx = ox + ux * (arm + fm.getHeight() * 0.6), ly = oy + uy * (arm + fm.getHeight() * 0.6);
        g.drawString(label, (float) (lx - fm.stringWidth(label) / 2.0), (float) (ly + fm.getAscent() / 2.0 - 1));
    }

    /**
     * The three stacks of a night side by side with their titles, each enlarged {@code scale} times, on a dark ground
     * (for the report and the window); the third says why it is missing when it is.
     */
    public static BufferedImage trio(Night night, int scale) {
        return trio(night, scale, false);
    }

    /** As {@link #trio(Night, int)}; with {@code firstRowAtTop} as the detection report shows frames. */
    public static BufferedImage trio(Night night, int scale, boolean firstRowAtTop) {
        int side = MotionStacks.TILE * scale, gap = Math.max(6, 3 * scale), head = Math.max(18, 7 * scale);
        int width = 3 * side + 2 * gap;
        BufferedImage out = new BufferedImage(width, head + side, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(CAPTION_BACKGROUND);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            float[][][] stacks = {night.trio().sky(), night.trio().motion(), night.trio().clean()};
            g.setFont(font(Math.max(11, Math.min(16, side / 14)), true));
            for (int c = 0; c < 3; c++) {
                int x = c * (side + gap);
                g.setColor(new Color(225, 225, 230));
                g.drawString(TITLES.get(c), x + 2, head - 5);
                g.drawImage(tile(stacks[c], scale, c == 0, night, firstRowAtTop), x, head, null);
            }
            if (night.trio().clean() == null) {
                g.setColor(new Color(200, 200, 205));
                g.setFont(font(Math.max(11, Math.min(14, side / 16)), false));
                wrap(g, "Not shown: " + night.trio().cleanOmitted() + ".", 2 * (side + gap) + 8, head + 24, side - 16);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    /**
     * A search's stacks along the motion side by side, enlarged {@code scale} times, each under its title, on a dark
     * ground: the place found first, then the control places. Every stack is drawn from its own sky level with the
     * noise σ of the first, so a control shows exactly what the place found would look like if it held only noise.
     */
    public static BufferedImage searchStrip(List<float[][]> stacks, List<String> titles, int scale) {
        int side = MotionStacks.TILE * scale, gap = Math.max(6, 3 * scale), head = Math.max(18, 7 * scale);
        int count = Math.max(1, stacks.size());
        BufferedImage out = new BufferedImage(count * side + (count - 1) * gap, head + side, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(CAPTION_BACKGROUND);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            float sigma = stacks.isEmpty() || stacks.getFirst() == null ? 1 : Cutouts.Levels.of(stacks.getFirst()).sigma();
            g.setFont(font(Math.max(11, Math.min(16, side / 14)), true));
            for (int c = 0; c < stacks.size(); c++) {
                int x = c * (side + gap);
                float[][] stack = stacks.get(c);
                g.setColor(new Color(225, 225, 230));
                g.drawString(c < titles.size() ? titles.get(c) : "", x + 2, head - 5);
                var levels = stack == null ? null : new Cutouts.Levels(Cutouts.median(stack), sigma);
                g.drawImage(tile(stack, scale, false, null, false, levels), x, head, null);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    /**
     * The evidence panel of several nights, on white: one row per night with its date, times, frames, filter and
     * detector on the left and its three stacks (enlarged three times) under shared titles.
     */
    public static BufferedImage panel(List<Night> nights) {
        int scale = 3, tile = MotionStacks.TILE * scale, gap = 14, head = 64, left = 250;
        int width = left + 3 * tile + 2 * gap + 20;
        int height = head + nights.size() * (tile + gap) + 10;
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(20, 20, 20));
            g.setFont(font(23, true));
            for (int c = 0; c < 3; c++) g.drawString(TITLES.get(c), left + c * (tile + gap), 30);
            g.setColor(new Color(90, 90, 90));
            g.setFont(font(19, false));
            String across = nights.isEmpty() || !(nights.getFirst().pixelScaleArcsec() > 0) ? ""
                    : String.format(java.util.Locale.ROOT, " (%.0f″ across)", MotionStacks.TILE * nights.getFirst().pixelScaleArcsec());
            g.drawString("Same frames, same scale" + across + "; the object is centred in every tile", left, 54);
            for (int r = 0; r < nights.size(); r++) {
                Night n = nights.get(r);
                int y0 = head + r * (tile + gap);
                g.setColor(new Color(20, 20, 20));
                g.setFont(font(25, true));
                g.drawString(n.date(), 10, y0 + 30);
                g.setColor(new Color(60, 60, 60));
                g.setFont(font(21, false));
                int line = y0 + 64;
                for (String text : new String[]{n.times(), n.frames() + (n.band() == null ? "" : ", " + n.band()), n.detector()}) {
                    if (text == null || text.isBlank()) continue;
                    g.drawString(text, 10, line);
                    line += 30;
                }
                float[][][] stacks = {n.trio().sky(), n.trio().motion(), n.trio().clean()};
                for (int c = 0; c < 3; c++) g.drawImage(tile(stacks[c], scale, c == 0, n), left + c * (tile + gap), y0, null);
                if (n.trio().clean() == null) {
                    g.setColor(new Color(200, 200, 205));
                    g.setFont(font(17, false));
                    wrap(g, "Not shown: " + n.trio().cleanOmitted() + ".", left + 2 * (tile + gap) + 12, y0 + 30, tile - 24);
                }
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    /** The object on each night, on white: the stack along the motion with the stars removed (or, where it could not be made, the stack along the motion). */
    public static BufferedImage strip(List<Night> nights) {
        int scale = 3, tile = MotionStacks.TILE * scale, gap = 12;
        int width = Math.max(1, nights.size()) * (tile + gap) - gap + 20;
        BufferedImage out = new BufferedImage(width, tile + 124, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            for (int i = 0; i < nights.size(); i++) {
                Night n = nights.get(i);
                int x = 10 + i * (tile + gap);
                float[][] shown = n.trio().clean() != null ? n.trio().clean() : n.trio().motion();
                g.drawImage(tile(shown, scale, false, n), x, 10, null);
                g.setColor(new Color(20, 20, 20));
                g.setFont(font(27, true));
                g.drawString(n.date(), x, tile + 42);
                g.setColor(new Color(70, 70, 70));
                g.setFont(font(21, false));
                g.drawString(n.times() + (n.band() == null ? "" : ", " + n.band()), x, tile + 74);
                g.drawString(n.frames() + (n.trio().clean() == null ? ", stars not removed" : ""), x, tile + 102);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    /**
     * One reported sub-stack as a standalone labelled picture, on white: the stack enlarged {@code scale} times with
     * ticks at its centre (and scale bar and north/east when {@code night} gives them), and two or three caption lines
     * below (UTC mid-exposure time in bold, signal-to-noise / frames / filter below, and an optional third note line).
     */
    public static BufferedImage subStack(float[][] stack, String timeLabel, String detailLabel, String noteLabel,
                                         Night night, int scale) {
        int tile = MotionStacks.TILE * scale, pad = 8;
        int width = tile + 2 * pad;
        boolean hasNote = noteLabel != null && !noteLabel.isBlank();
        int footer = hasNote ? 78 : 58;
        BufferedImage out = new BufferedImage(width, pad + tile + footer, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, out.getHeight());
            g.drawImage(tile(stack, scale, night != null, night), pad, pad, null);
            g.setColor(new Color(20, 20, 20));
            g.setFont(font(Math.max(12, Math.min(18, tile / 16)), true));
            g.drawString(timeLabel == null ? "" : timeLabel, pad, pad + tile + 24);
            g.setColor(new Color(70, 70, 70));
            g.setFont(font(Math.max(11, Math.min(16, tile / 19)), false));
            g.drawString(detailLabel == null ? "" : detailLabel, pad, pad + tile + 48);
            if (hasNote) {
                g.setColor(new Color(100, 100, 105));
                g.setFont(font(Math.max(10, Math.min(14, tile / 21)), false));
                g.drawString(noteLabel, pad, pad + tile + 68);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    /**
     * One step of an animation: the window enlarged by a whole factor to about 600 pixels, the ticks beside the object,
     * the scale bar and north and east, and a caption of up to three lines below (the first bold).
     */
    public static BufferedImage step(MotionStacks.Steps steps, int index, List<String> caption, Night night) {
        int window = steps.window();
        int scale = Math.max(1, Math.round(600f / window));
        MotionStacks.Step s = steps.steps().get(index);
        int side = window * scale;
        BufferedImage out = new BufferedImage(side, side + 12 + 24 * caption.size(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(CAPTION_BACKGROUND);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            g.drawImage(Cutouts.render(s.image(), steps.levels(), STEP_STRETCH), 0, 0, side, side, null);
            g.setColor(MARK);
            TickMarks.draw(g, (s.x() + 0.5) * scale, (window - 1 - s.y() + 0.5) * scale, scale);
            annotate(g, side, side, scale, night);
            for (int i = 0; i < caption.size(); i++) {
                g.setFont(font(17, i == 0));
                g.setColor(i == 0 ? new Color(235, 235, 235) : new Color(190, 190, 190));
                g.drawString(caption.get(i), 10, side + 24 + 24 * i);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    /** Draws text wrapped to a width, line by line from (x, y). */
    private static void wrap(Graphics2D g, String text, int x, int y, int width) {
        var fm = g.getFontMetrics();
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String trial = line.isEmpty() ? word : line + " " + word;
            if (fm.stringWidth(trial) > width && !line.isEmpty()) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(trial);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        for (int i = 0; i < lines.size(); i++) g.drawString(lines.get(i), x, y + i * fm.getHeight());
    }
}
