package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.detection.FaintMoverMotionPictures;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The captions of the faint-mover speed pictures: distances, durations, scales and what each picture says. */
public class FaintMoverMotionViewTest {

    private static FaintMoverMotionPictures.Picture picture(double side, boolean clear, boolean offFrame) {
        return new FaintMoverMotionPictures.Picture(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB),
                new FaintMoverMotionPictures.Placement(0, 0, side, 0, 10, clear, offFrame, 3), 180 / side);
    }

    @Test
    public void distancesDurationsAndScalesRead() {
        assertEquals("2.2″ (8.4 px)", FaintMoverMotionView.distance(8.4, 0.263));
        assertEquals("169″ (644 px)", FaintMoverMotionView.distance(644, 0.263));
        assertEquals("1.50° (2000 px)", FaintMoverMotionView.distance(2000, 2.7));
        assertEquals("8.4 px", FaintMoverMotionView.distance(8.4, Double.NaN));
        assertEquals("45 min", FaintMoverMotionView.duration(45));
        assertEquals("4 s", FaintMoverMotionView.duration(4 / 60.0));
        assertEquals("1 h 55 min", FaintMoverMotionView.duration(115));
        assertEquals("Shown at 4:1.", FaintMoverMotionView.scaleText(picture(45, true, false)));
        assertEquals("Shown at 1:14.", FaintMoverMotionView.scaleText(picture(2520, true, false)));
        assertEquals("Shown at 3.6:1.", FaintMoverMotionView.scaleText(picture(50, true, false)));
    }

    @Test
    public void captionsSayWhatEachPictureShows() {
        var inputs = new FaintMoverMotionView.Inputs(null, new double[]{0, 3, 6, 9, 12, 15}, 115, 1.5, 4.2, false, 0.263,
                List.of(new FaintMoverMotionView.Fastest("Point", 5.6, "automatic, estimated", FaintMoverMotionView.POINT)),
                8.4, "your Slowest motion");
        String frames = FaintMoverMotionView.framesCaption(inputs, picture(260, true, false), true);
        assertTrue(frames, frames.contains("Point: 2.2″ (8.4 px), 2.0 star widths, per exposure; 4.4″ (16.8 px) between frames (automatic, estimated)"));
        String crossing = FaintMoverMotionView.framesCaption(inputs, picture(260, false, false), true);
        assertTrue(crossing, crossing.contains("No star-free place found"));
        String slowest = FaintMoverMotionView.slowestCaption(inputs, picture(50, true, false), true);
        assertTrue(slowest, slowest.contains("2.2″ (8.4 px), 2.0 star widths, over 1 h 55 min (your Slowest motion)"));
        String untimed = FaintMoverMotionView.framesCaption(inputs, null, false);
        assertEquals("Frame times are needed to show the motion between frames.", untimed);
    }
}
