package eu.startales.spacepixels.board;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** What the Board window says about a blink's cut-outs: their status, question, caption and grouping by session. */
public class BoardTextTest {

    /** The original detection is the panel's first object; other detections are linked to it; finds and predictions follow the position. */
    @Test
    public void statusesFollowTheObjectsAndPositions() {
        Board.Panel panel = panel(List.of("night2/detections_1#T9", "night4/detections_2#FM8"));
        assertEquals(BoardText.Status.ORIGINAL, BoardText.status(panel, cutout("night2", Board.DETECTED, null)));
        assertEquals(BoardText.Status.ALSO_DETECTED, BoardText.status(panel, cutout("night4", Board.DETECTED, null)));
        assertEquals(BoardText.Status.FOUND, BoardText.status(panel, cutout("night1", Board.RECOVERED, null)));
        assertEquals(BoardText.Status.POSSIBLE, BoardText.status(panel, cutout("night3", Board.POSSIBLE, null)));
        assertEquals(BoardText.Status.NOT_FOUND, BoardText.status(panel, cutout("night5", Board.PREDICTED, "night5 · 01:00 UTC · predicted ±3.0\" · not found (SNR 2.1)")));
        assertEquals(BoardText.Status.NOT_SEARCHED, BoardText.status(panel, cutout("night6", Board.PREDICTED,
                "night6 · 01:00 UTC · predicted ±4000.0\" · not searched: the prediction is uncertain")));
        assertEquals(BoardText.Status.PREDICTED, BoardText.status(panel, cutout("night7", Board.PREDICTED, "night7 · 01:00 UTC · predicted ±3.0\"")));
    }

    /** A blink written by hand, without positions or objects, makes no claim about what it shows. */
    @Test
    public void aHandMadeBlinkHasNoStatus() {
        Board.Panel panel = panel(null);
        Board.Cutout c = cutout("night1", null, "my own label");
        assertNull(BoardText.status(panel, c));
        assertEquals("", BoardText.explain(panel, c));
        assertEquals(BoardText.Status.DETECTED, BoardText.status(panel, cutout("night1", Board.DETECTED, null)));
    }

    /** The question names the detection in words and says what to do; a stack says what stacking shows. */
    @Test
    public void explanationsNameTheDetectionAndAsk() {
        Board.Panel panel = panel(List.of("night2/detections_1#T9", "night4/detections_2#FM8"));
        assertTrue(BoardText.explain(panel, cutout("night2", Board.DETECTED, null)).startsWith("The original detection, track T9,"));
        assertTrue(BoardText.explain(panel, cutout("night4", Board.DETECTED, null)).startsWith("Also detected in this session, as faint mover FM8,"));
        assertTrue(BoardText.explain(panel, cutout("night1", Board.RECOVERED, null)).contains("click on it"));
        Board.Cutout stack = cutout("night2", Board.DETECTED, null);
        stack.stack = new ArrayList<>(List.of(new Board.StackFrame("a.fit", 1, 1), new Board.StackFrame("b.fit", 2, 2)));
        assertTrue(BoardText.explain(panel, stack).startsWith("A stack of 2 frames along the orbit"));
    }

    /** The overview's captions: the time from the label, the stack, else the frame. */
    @Test
    public void captionsAreShort() {
        assertEquals("04:53 UTC", BoardText.caption(cutout("n", Board.DETECTED, "n · 2022-08-22 04:53 UTC · detected as T9")));
        Board.Cutout stack = cutout("n", Board.DETECTED, "Stack of 3 frames along the orbit · n · 2022-08-22 04:58 UTC · detected as T9");
        stack.stack = new ArrayList<>(List.of(new Board.StackFrame("a.fit", 1, 1), new Board.StackFrame("b.fit", 2, 2),
                new Board.StackFrame("c.fit", 3, 3)));
        assertEquals("Stack of 3", BoardText.caption(stack));
        assertEquals("Frame 7", BoardText.caption(cutout("n", null, null)));
    }

    /** Cut-outs group in runs of one session, in order, with the session and its status as the heading. */
    @Test
    public void cutoutsGroupBySession() {
        Board.Panel panel = panel(List.of("b/detections_1#T1"));
        for (String s : List.of("a", "a", "b", "b", "b", "c")) panel.blink.cutouts.add(cutout(s, s.equals("b") ? Board.DETECTED : Board.PREDICTED, null));
        List<BoardText.Group> groups = BoardText.groups(panel.blink);
        assertEquals(List.of(new BoardText.Group("a", 0, 2), new BoardText.Group("b", 2, 5), new BoardText.Group("c", 5, 6)), groups);
        assertEquals("b · Original detection", BoardText.heading(panel, groups.get(1)));
        assertEquals("a · Prediction", BoardText.heading(panel, groups.get(0)));
    }

    private static Board.Panel panel(List<String> objects) {
        Board.Panel p = new Board.Panel();
        p.id = "P";
        p.objects = objects;
        p.blink = new Board.Blink();
        return p;
    }

    private static Board.Cutout cutout(String session, String position, String label) {
        Board.Cutout c = new Board.Cutout();
        c.session = session;
        c.frame = "7";
        c.position = position;
        c.label = label;
        return c;
    }
}
