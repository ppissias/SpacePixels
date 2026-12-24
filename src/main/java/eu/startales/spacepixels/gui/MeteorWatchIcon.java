/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import com.formdev.flatlaf.util.UIScale;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * The Meteor Watch icon: a camera on a tripod under a falling meteor. Drawn as vector shapes, so
 * it stays sharp at any scale, in the text colour of the component, with the meteor in amber.
 */
final class MeteorWatchIcon implements Icon {
    private static final Color METEOR = new Color(255, 176, 32);

    private final int size;

    /** @param size the icon's width and height in unscaled pixels (the drawing is laid out on a 20-unit grid) */
    MeteorWatchIcon(int size) {
        this.size = size;
    }

    @Override
    public int getIconWidth() {
        return UIScale.scale(size);
    }

    @Override
    public int getIconHeight() {
        return UIScale.scale(size);
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.translate(x, y);
            double scale = getIconWidth() / 20.0;
            g2.scale(scale, scale);
            Color line = c != null && c.getForeground() != null ? c.getForeground() : Color.LIGHT_GRAY;

            // The tripod: three legs from the camera's foot.
            g2.setColor(line);
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Line2D.Double(6.5, 13.5, 3.2, 19.1));
            g2.draw(new Line2D.Double(6.5, 13.5, 6.5, 19.1));
            g2.draw(new Line2D.Double(6.5, 13.5, 9.8, 19.1));

            // The camera from the front: a body with a hump and an open ring for the lens.
            Area camera = new Area(new RoundRectangle2D.Double(1, 7.2, 11, 7, 2, 2));
            camera.add(new Area(new RoundRectangle2D.Double(4.4, 5.6, 4.2, 3, 1.2, 1.2)));
            camera.subtract(new Area(new Ellipse2D.Double(4.1, 8.3, 4.8, 4.8)));
            camera.add(new Area(new Ellipse2D.Double(5.3, 9.5, 2.4, 2.4)));
            g2.fill(camera);

            // The meteor: a bright head at the end of a tail that widens towards it.
            g2.setColor(METEOR);
            Path2D tail = new Path2D.Double();
            tail.moveTo(19.6, 0.4);
            tail.lineTo(13.0, 4.9);
            tail.lineTo(14.6, 6.5);
            tail.closePath();
            g2.fill(tail);
            g2.fill(new Ellipse2D.Double(12.5, 4.4, 2.6, 2.6));
        } finally {
            g2.dispose();
        }
    }
}
