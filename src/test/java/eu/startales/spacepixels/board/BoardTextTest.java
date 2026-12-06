package eu.startales.spacepixels.board;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

    /** Recorded session results decide the status, whatever the label says. */
    @Test
    public void recordedResultsDecideTheStatus() {
        Board.Panel panel = panel(List.of("night2/detections_1#T9"));
        panel.sessions = List.of(result("night1", Board.NOT_FOUND), result("night3", Board.NOT_SEARCHED));
        assertEquals(BoardText.Status.NOT_FOUND, BoardText.status(panel, cutout("night1", Board.PREDICTED, "night1 · 01:00 UTC · predicted ±3.0\"")));
        assertEquals(BoardText.Status.NOT_SEARCHED, BoardText.status(panel, cutout("night3", Board.PREDICTED, null)));
    }

    /**
     * The summary names the original detection and the one linked to it, the joint orbit and what it rests on, one
     * line for each other session (found, not found, too uncertain to show), the verdict's question, and then the
     * agent's note.
     */
    @Test
    public void theSummaryNamesTheOriginalTheLinkAndEveryOtherSession() {
        Board.Panel panel = panel(List.of("night2/detections_1#T9", "night4/detections_2#FM8"));
        panel.orbit = new Board.Orbit();
        panel.orbit.a = 3.063;
        panel.orbit.e = 0.059;
        panel.orbit.i = 8.08;
        panel.orbit.rmsArcsec = 0.05;
        panel.orbit.observations = 59;
        panel.orbit.places = 0;
        panel.orbit.arcDays = 4.2;
        Board.SessionResult found = result("night1", Board.FOUND);
        found.snr = 16.8;
        found.controlSnr = 5.4;
        found.offsetArcsec = 3.0;
        found.uncertaintyArcsec = 38.3;
        Board.SessionResult far = result("night9", Board.TOO_UNCERTAIN);
        far.uncertaintyArcsec = 423129.0;
        panel.sessions = List.of(found, result("night2", Board.ORIGINAL), result("night4", Board.DETECTED), result("night5", Board.NOT_FOUND), far);
        panel.note = "Program <X> & co.";
        String html = BoardText.summaryHtml(panel);
        assertTrue(html, html.contains("<b>Original detection:</b> night2 · track T9"));
        assertTrue(html, html.contains("<b>Also detected:</b> night4 · faint mover FM8, linked to the original detection"));
        assertTrue(html, html.contains("a 3.06 AU, e 0.06, i 8.1° · fitted to 59 observations over 4.2 days · RMS 0.05\""));
        assertTrue(html, html.contains("Found by search") && html.contains("3.0\" from the prediction (±38.3″), signal-to-noise 16.8, noise peaks up to 5.4"));
        assertTrue(html, html.contains("Not found") && html.contains("night5"));
        assertTrue(html, html.contains("Not shown") && html.contains("too uncertain here (±118°)"));
        assertTrue(html, html.contains("Your verdict: is this one real object"));
        assertTrue("the note is escaped and comes last", html.contains("<b>Agent's note:</b> Program &lt;X&gt; &amp; co.</p></body>"));
        assertEquals("the original and the linked detection are not among the other sessions", 1, html.split("night2", -1).length - 1);
    }

    /** A prediction that could be anywhere gets no cut-out: by its pixels, or on older boards by its label. */
    @Test
    public void predictionsThatCouldBeAnywhereAreNotShown() {
        Board.Cutout wide = cutout("n", Board.PREDICTED, null);
        wide.uncertaintyPixels = Board.LOOKABLE_UNCERTAINTY_PIXELS + 1;
        assertFalse(BoardText.shown(wide));
        Board.Cutout corner = cutout("n", Board.PREDICTED, "n · 2025-08-29 05:30 UTC · predicted ±423129.2\" · not searched: the prediction is uncertain");
        corner.uncertaintyPixels = 0.0;
        assertFalse("an older board's prediction that was not a number", BoardText.shown(corner));
        Board.Cutout near = cutout("n", Board.PREDICTED, "n · 2025-08-29 05:30 UTC · predicted ±80.0\" · not searched");
        near.uncertaintyPixels = 100.0;
        assertTrue(BoardText.shown(near));
        assertTrue(BoardText.shown(cutout("n", Board.DETECTED, null)));
    }

    /** A cut-out's recorded time gives the overview's caption. */
    @Test
    public void theRecordedTimeGivesTheCaption() {
        Board.Cutout c = cutout("n", Board.DETECTED, null);
        c.time = "2022-08-24T05:13:41.500Z";
        assertEquals("05:13 UTC", BoardText.caption(c));
    }

    private static Board.SessionResult result(String session, String result) {
        Board.SessionResult r = new Board.SessionResult();
        r.session = session;
        r.result = result;
        return r;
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
