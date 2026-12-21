/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import org.junit.Test;

import java.awt.BasicStroke;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The outline around an event keeps clear of it and encloses it, whatever its direction. */
public class EventOutlineTest {

    private static CameraEvent streak(double x1, double y1, double x2, double y2, double x, double y) {
        return CameraEvent.streak(3, -1, x1, y1, x2, y2, x, y, 20, 1, "missing in 4/4 neighbours");
    }

    @Test
    public void outlineEnclosesTheEventAndLeavesItFree() {
        for (int degrees = 0; degrees < 360; degrees += 15) {
            double dx = 40 * Math.cos(Math.toRadians(degrees)), dy = 40 * Math.sin(Math.toRadians(degrees));
            EventOutline outline = EventOutline.of(streak(200 - dx, 150 - dy, 200 + dx, 150 + dy, 200, 150));
            Shape shape = outline.shape(8, 0, 0);
            Shape line = new BasicStroke(1.5f).createStrokedShape(shape);
            for (double t = -1; t <= 1; t += 0.05) {
                double x = 200 + t * dx, y = 150 + t * dy;
                assertTrue(degrees + " deg at " + t, shape.contains(x, y));
                assertFalse("the line stays 7 px away, " + degrees + " deg at " + t,
                        line.intersects(new Rectangle2D.Double(x - 4.9, y - 4.9, 9.8, 9.8)));
            }
            double[] label = outline.label(8);
            assertFalse("the label lies outside", shape.contains(label[0], label[1]));
        }
    }

    /** A path that is not quite straight pushes the outline out by as much as its middle lies off the line. */
    @Test
    public void bentPathWidensTheOutline() {
        assertEquals(0, EventOutline.of(streak(0, 0, 100, 0, 50, 0)).spread(), 1e-9);
        assertEquals(6, EventOutline.of(streak(0, 0, 100, 0, 50, 6)).spread(), 1e-9);
    }

    @Test
    public void pointFlashGetsACircle() {
        EventOutline outline = EventOutline.of(CameraEvent.pointFlash(3, -1, 30, 40, 20, "missing in 4/4 neighbours", true));
        assertEquals(new Rectangle2D.Double(20, 30, 20, 20), outline.shape(10, 0, 0).getBounds2D());
        assertEquals("<rect x='-10.0' y='-10.0' width='20.0' height='20.0' rx='10.0' transform='translate(30.0 40.0) rotate(0.00)'/>",
                outline.svg(10));
    }

    /** The distance is about the same on the screen in a reduced frame, and never less than six pixels of the frame. */
    @Test
    public void marginFollowsThePicturesSize() {
        assertEquals(6, EventOutline.margin(96, 300), 1e-9);
        assertEquals(40, EventOutline.margin(2100, 420), 1e-9);
    }
}
