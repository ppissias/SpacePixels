package eu.startales.spacepixels.gui.mechanics;

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.assertj.swing.core.GenericTypeMatcher;
import org.assertj.swing.edt.GuiActionRunner;
import org.assertj.swing.finder.WindowFinder;
import org.junit.Test;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JMenuItem;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.prefs.Preferences;

import static org.junit.Assert.assertEquals;

/**
 * An agent board, opened from the Agent menu's recent boards with no session open: keys and buttons mark panels and
 * the marks are saved beside the board at once, a comment goes with its mark, and a panel the agent adds while the
 * window is open appears.
 */
public class BoardMechanicsTest extends MechanicsTestCase {

    @Test(timeout = 120_000)
    public void aBoardIsMarkedAndFollowsTheAgent() throws Exception {
        File root = folder.newFolder("survey");
        Files.writeString(new File(root, "spacepixels_workspace.json").toPath(), "{}");
        SyntheticDatasetFactory.createMono16FitsSequence(root.toPath(), "night1", 3);
        File boards = new File(root, "boards");
        org.junit.Assert.assertTrue(boards.mkdir());
        File png = new File(boards, "plot.png");
        ImageIO.write(new BufferedImage(40, 20, BufferedImage.TYPE_BYTE_GRAY), "png", png);
        Board board = new Board();
        board.title = "Mechanics board";
        board.panels.add(blink("T1"));
        Board.Panel picture = new Board.Panel();
        picture.id = "plot";
        picture.title = "A plot";
        picture.picture = "plot.png";
        board.panels.add(picture);
        File file = new File(boards, "mechanics" + Board.SUFFIX);
        board.write(file);
        Preferences.userRoot().node("eu/startales/spacepixels/gui").put("agent.recentBoards", file.getAbsolutePath());

        window().button(VisibleText.button("Agent ▾")).click();
        window().menuItem(new GenericTypeMatcher<>(JMenuItem.class, true) {
            /** The recent board's item. */
            @Override protected boolean isMatching(JMenuItem item) { return item.getText() != null && item.getText().startsWith("Mechanics board"); }
        }).click();
        var boardWindow = WindowFinder.findFrame(new GenericTypeMatcher<>(JFrame.class) {
            /** The showing Board window. */
            @Override protected boolean isMatching(JFrame frame) { return frame.isShowing() && "Board · Mechanics board".equals(frame.getTitle()); }
        }).withTimeout(10_000).using(robot());
        var list = boardWindow.list("boardPanels");
        assertEquals(2, (int) GuiActionRunner.execute(() -> list.target().getModel().getSize()));

        // A blink opens as the overview; Right shows its first cut-out alone, and Show overview goes back.
        var overview = boardWindow.button(VisibleText.button("Show overview"));
        waitFor("the blink's three cut-outs", () -> GuiActionRunner.execute(() -> "3 cut-outs".equals(
                boardWindow.label(VisibleText.labelExactly("3 cut-outs")).target().getText())));
        waitFor("the blink's overview", () -> !GuiActionRunner.execute(() -> overview.target().isEnabled()));
        list.focus();
        robot().pressAndReleaseKeys(KeyEvent.VK_RIGHT);
        waitFor("the first cut-out alone", () -> GuiActionRunner.execute(() -> overview.target().isEnabled()));
        boardWindow.label(VisibleText.labelExactly("1 / 3")).requireVisible();
        robot().pressAndReleaseKeys(KeyEvent.VK_RIGHT);
        boardWindow.label(VisibleText.labelExactly("2 / 3")).requireVisible();
        overview.click();
        waitFor("the overview again", () -> !GuiActionRunner.execute(() -> overview.target().isEnabled()));
        // The stretch is set by dragging sliders, each with its value beside it.
        var black = boardWindow.slider(new GenericTypeMatcher<>(javax.swing.JSlider.class, true) {
            /** The black point slider. */
            @Override protected boolean isMatching(javax.swing.JSlider s) {
                return "Black point, sigma below the sky".equals(s.getAccessibleContext().getAccessibleName());
            }
        });
        black.slideTo(8);
        boardWindow.label(VisibleText.labelExactly("4.0σ")).requireVisible();

        File reviewFile = Board.reviewFile(file);
        list.focus();
        robot().pressAndReleaseKeys(KeyEvent.VK_1);
        waitFor("the first panel marked real", () -> mark(reviewFile, "T1", BoardReview.REAL));
        robot().pressAndReleaseKeys(KeyEvent.VK_N);
        waitFor("the next unmarked panel", () -> GuiActionRunner.execute(() -> ((JList<?>) list.target()).getSelectedIndex()) == 1);
        boardWindow.textBox(new GenericTypeMatcher<>(javax.swing.JTextField.class, true) {
            /** The comment field. */
            @Override protected boolean isMatching(javax.swing.JTextField field) { return "Comment".equals(field.getAccessibleContext().getAccessibleName()); }
        }).enterText("a ghost of a bright star");
        boardWindow.toggleButton(VisibleText.toggleButton("Artefact (2)")).click();
        waitFor("the second panel marked artefact with the comment", () -> mark(reviewFile, "plot", BoardReview.ARTEFACT)
                && "a ghost of a bright star".equals(comment(reviewFile, "plot")));

        board.panels.add(blink("T2"));
        board.write(file);
        waitFor("the agent's new panel appears", () -> GuiActionRunner.execute(() -> list.target().getModel().getSize()) == 3);
        boardWindow.close();
    }

    private static Board.Panel blink(String id) {
        Board.Panel p = new Board.Panel();
        p.id = id;
        p.title = "Object " + id;
        p.blink = new Board.Blink();
        for (String frame : new String[]{"1", "2", "3"}) {
            Board.Cutout c = new Board.Cutout();
            c.session = "night1";
            c.frame = frame;
            c.x = 20;
            c.y = 20;
            p.blink.cutouts.add(c);
        }
        return p;
    }

    private static boolean mark(File reviewFile, String id, String mark) {
        try {
            BoardReview.Mark m = BoardReview.read(reviewFile).marks.get(id);
            return m != null && mark.equals(m.mark);
        } catch (Exception notYet) {
            return false;
        }
    }

    private static String comment(File reviewFile, String id) {
        try {
            BoardReview.Mark m = BoardReview.read(reviewFile).marks.get(id);
            return m == null ? null : m.comment;
        } catch (Exception notYet) {
            return null;
        }
    }
}
