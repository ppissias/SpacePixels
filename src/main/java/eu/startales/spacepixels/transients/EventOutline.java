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

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.RoundRectangle2D;
import java.util.Locale;

/**
 * The outline that marks an event in a picture: a line with round ends drawn around it, at a distance, so that it
 * never covers the event. Around a point it is a circle. Positions are in frame pixels.
 *
 * @param x centre of the event's segment
 * @param y centre of the event's segment
 * @param half half the segment's length, 0 for a point
 * @param spread how far the event's own centre lies from the segment, for a path that is not quite straight
 * @param degrees the segment's direction, clockwise from +x as the picture's y axis points down
 */
record EventOutline(double x, double y, double half, double spread, double degrees) {

    /** The outline of an event's reported segment, or of its position for a point flash. */
    static EventOutline of(CameraEvent event) {
        double dx = event.x2 - event.x1, dy = event.y2 - event.y1;
        double length = Math.hypot(dx, dy);
        if (event.kind == CameraEventKind.POINT_FLASH || length < 2.0) {
            return new EventOutline(event.x, event.y, 0, 0, 0);
        }
        double cx = 0.5 * (event.x1 + event.x2), cy = 0.5 * (event.y1 + event.y2);
        double spread = Math.abs((event.x - cx) * dy - (event.y - cy) * dx) / length;
        return new EventOutline(cx, cy, length / 2.0, spread, Math.toDegrees(Math.atan2(dy, dx)));
    }

    /**
     * The distance to keep from an event in a picture, about eight pixels on the screen but never closer than six
     * frame pixels, so that a small cut-out shown enlarged leaves the event's glow free.
     *
     * @param pictureWidth the picture's width in frame pixels
     * @param shownWidth about how wide the picture is shown
     */
    static double margin(double pictureWidth, double shownWidth) {
        return Math.max(6.0, 8.0 * pictureWidth / shownWidth);
    }

    /** The outline as a shape for a picture whose top left corner is at the given frame position. */
    Shape shape(double margin, double offsetX, double offsetY) {
        double r = margin + spread;
        AffineTransform place = AffineTransform.getTranslateInstance(x - offsetX, y - offsetY);
        place.rotate(Math.toRadians(degrees));
        return place.createTransformedShape(
                new RoundRectangle2D.Double(-half - r, -r, 2 * (half + r), 2 * r, 2 * r, 2 * r));
    }

    /** The outline as an SVG element in frame pixels. */
    String svg(double margin) {
        double r = margin + spread;
        return String.format(Locale.ROOT, "<rect x='%.1f' y='%.1f' width='%.1f' height='%.1f' rx='%.1f'"
                        + " transform='translate(%.1f %.1f) rotate(%.2f)'/>",
                -half - r, -r, 2 * (half + r), 2 * r, r, x, y, degrees);
    }

    /** Where a label goes, clear of the outline: above its middle, or above the upper end of a steep one. */
    double[] label(double margin) {
        double r = margin + spread, cos = Math.cos(Math.toRadians(degrees)), sin = Math.sin(Math.toRadians(degrees));
        if (Math.abs(cos) >= Math.abs(sin)) return new double[]{x, y - r / Math.abs(cos) - 0.4 * margin};
        double up = sin > 0 ? -half : half;
        return new double[]{x + up * cos, y + up * sin - r - 0.4 * margin};
    }
}
