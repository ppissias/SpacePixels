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

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.geom.Line2D;

/**
 * The mark of an object in a close-up picture: two short ticks, one from the left and one from above, that leave the
 * object itself clear, as the board marks a detection. Used instead of a ring wherever a picture shows one finding up
 * close; pictures of a whole field keep their rings, which find a small object in a large picture.
 */
public final class TickMarks {
    private TickMarks() { }

    /**
     * Draws the ticks at ({@code x}, {@code y}) in the graphics' coordinates, in its current colour, for a picture shown
     * at {@code scale} screen pixels per image pixel: they start {@code max(7, 3.5 × scale)} from the centre and are
     * {@code max(10, 4 × scale)} long.
     */
    public static void draw(Graphics2D g, double x, double y, double scale) {
        double gap = Math.max(7, 3.5 * scale), length = Math.max(10, 4 * scale);
        var previous = g.getStroke();
        g.setStroke(new BasicStroke(scale >= 2 ? 3f : 2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.draw(new Line2D.Double(x - gap - length, y, x - gap, y));
        g.draw(new Line2D.Double(x, y - gap - length, x, y - gap));
        g.setStroke(previous);
    }
}
