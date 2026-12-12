package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.model.DetectedObject;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/** A track's path for the evidence picture: every kept frame between the first and last detection, in time. */
public class EvidenceTrioSectionTest {
    private static DetectedObject at(int frame, double x, double y) {
        DetectedObject p = new DetectedObject(x, y, 1000, 9);
        p.sourceFrameIndex = frame;
        return p;
    }

    @Test
    public void missedFramesAreInterpolatedInTimeAndRejectedFramesLeftOut() {
        // detections in frames 0, 2 and 5; frame 3 rejected; frame 4 taken three times as long after frame 3
        long[] times = {0, 100, 200, 300, 600, 700};
        var path = EvidenceTrioSection.trackPath(List.of(at(0, 10, 20), at(2, 30, 20), at(5, 80, 70)), Set.of(3),
                f -> times[f]);
        assertEquals(List.of(0, 1, 2, 4, 5), path.stream().map(EvidenceTrioSection.PathPoint::frameIndex).toList());
        assertEquals(20, path.get(1).x(), 1e-9);
        assertEquals(30, path.get(2).x(), 1e-9);
        assertEquals(30 + 50 * 0.8, path.get(3).x(), 1e-9);
        assertEquals(20 + 50 * 0.8, path.get(3).y(), 1e-9);
        assertEquals(600, path.get(3).millis());
    }

    @Test
    public void oneDetectionIsNoPath() {
        assertEquals(0, EvidenceTrioSection.trackPath(List.of(at(1, 5, 5)), Set.of(), f -> f).size());
    }
}
