package eu.startales.spacepixels.gui.mechanics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.transients.SavedFramesFixture;
import eu.startales.spacepixels.transients.SyntheticFixedCameraFolder;
import org.assertj.swing.core.GenericTypeMatcher;
import org.assertj.swing.edt.GuiActionRunner;
import org.assertj.swing.finder.JOptionPaneFinder;
import org.assertj.swing.finder.WindowFinder;
import org.assertj.swing.fixture.DialogFixture;
import org.assertj.swing.fixture.JOptionPaneFixture;
import org.junit.Test;

import javax.swing.JDialog;
import javax.swing.JMenuItem;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The fixed-camera window from its menu to the report on small synthetic nights: camera RAW files whose converted
 * frames an earlier run saved are used without Siril, the changed settings reach the run and are remembered, areas drawn
 * on a frame become the exclusions file, and Cancel leaves nothing behind. No RAW file is decoded, since that needs Siril.
 */
public class FixedCameraMechanicsTest extends MechanicsTestCase {
    private static final String CUSTOM = "Custom: points on; dotted 4 dots; chance test on; at most 30 events a frame";

    /** A run with settings changed under More settings uses them, writes its report, and the next window shows them. */
    @Test(timeout = 180_000)
    public void changedSettingsReachTheRunAndAreRemembered() throws Exception {
        File images = folder.newFolder("images");
        SyntheticFixedCameraFolder.write(images, true);
        File night = folder.newFolder("night");
        String saved = SavedFramesFixture.saveFromImages(images, night).getName();
        List<String> before = names(night);

        DialogFixture dialog = openAnalysis();
        dialog.textBox("fixedCamera.source").setText(night.getAbsolutePath());
        waitForRun(dialog);
        dialog.label(VisibleText.labelContaining("converted in an earlier run")).requireVisible();
        dialog.checkBox("fixedCamera.saveConvertedFrames").requireDisabled();

        dialog.checkBox(VisibleText.checkBox("Auto-Tune levels")).uncheck();
        dialog.checkBox(VisibleText.checkBox("Measure detection sensitivity (+~10 min)")).uncheck();
        dialog.button(VisibleText.button("More settings ▾")).click();
        dialog.checkBox(VisibleText.checkBox("Point flashes")).check();
        dialog.spinner("fixedCamera.minDots").enterTextAndCommit("4");
        dialog.checkBox("fixedCamera.chanceTest").check();
        dialog.spinner("fixedCamera.maxEvents").enterTextAndCommit("30");
        dialog.label("fixedCamera.custom").requireText(CUSTOM);
        waitForRun(dialog);
        dialog.button("fixedCamera.run").click();

        JOptionPaneFixture finished = JOptionPaneFinder.findOptionPane().withTimeout(90_000).using(robot());
        finished.requireTitle("Fixed-camera analysis finished");
        String message = GuiActionRunner.execute(() -> String.valueOf(finished.target().getMessage()));
        assertTrue(message, message.startsWith("Analysis finished: " + SyntheticFixedCameraFolder.FRAME_COUNT + " frames"));
        // Close, not Open report: that would start the browser.
        finished.button(VisibleText.button("Close")).click();

        File output = runFolder(night);
        assertNotNull("the run's folder in " + names(night), output);
        assertTrue(new File(output, "transient_report.html").isFile());
        JsonObject root = JsonParser.parseString(Files.readString(new File(output, "transients.json").toPath())).getAsJsonObject();
        JsonObject settings = root.getAsJsonObject("settings");
        assertEquals(4, settings.get("dottedTrailMinDots").getAsInt());
        assertTrue(settings.get("dotChanceTest").getAsBoolean());
        assertEquals(30, settings.get("maxEventsPerFrame").getAsInt());
        assertFalse("Auto-Tune was switched off", root.has("autoTune"));
        String decoder = root.getAsJsonObject("frames").get("rawDecoder").getAsString();
        assertTrue(decoder, decoder.contains("converted in an earlier run (" + saved + ")"));
        for (String kind : List.of("STREAK", "DOTTED_TRAIL", "POINT_FLASH")) {
            assertTrue(kind + " in " + root.get("counts"), root.getAsJsonObject("counts").get(kind).getAsInt() >= 1);
        }
        waitFor("the main window after the run", () -> GuiActionRunner.execute(() ->
                application().getJobCoordinator().current() == null && application().getFrame().isEnabled()));

        // The menu now offers the report, and the window opens with the same folder and settings.
        window().button("fixedCameraMenu").click();
        window().menuItem(item("Open last report")).requireVisible();
        robot().pressAndReleaseKeys(KeyEvent.VK_ESCAPE);
        DialogFixture again = openAnalysis();
        again.textBox("fixedCamera.source").requireText(night.getAbsolutePath());
        again.checkBox(VisibleText.checkBox("Auto-Tune levels")).requireNotSelected();
        again.checkBox(VisibleText.checkBox("Measure detection sensitivity (+~10 min)")).requireNotSelected();
        again.label("fixedCamera.custom").requireText(CUSTOM);
        again.spinner("fixedCamera.minDots").requireValue(4);
        again.spinner("fixedCamera.maxEvents").requireValue(30);
        again.checkBox("fixedCamera.chanceTest").requireSelected();
        again.button(VisibleText.button("Reset to defaults")).click();
        again.label("fixedCamera.custom").requireText(" ");
        again.spinner("fixedCamera.minDots").requireValue(3);
        again.spinner("fixedCamera.maxEvents").requireValue(50);
        again.checkBox("fixedCamera.chanceTest").requireNotSelected();
        again.button(VisibleText.button("Cancel")).click();
        again.requireNotVisible();

        List<String> after = names(night);
        after.remove(output.getName());
        assertEquals("only the run's folder was added", before, after);
    }

    /** Cancel stops a run, removes only the folder it created, and opens the window again with the same choices. */
    @Test(timeout = 120_000)
    public void cancelLeavesNothingAndOpensTheWindowAgain() throws Exception {
        File night = folder.newFolder("night");
        SyntheticFixedCameraFolder.write(night, true);
        List<String> before = names(night);

        DialogFixture dialog = openAnalysis();
        dialog.textBox("fixedCamera.source").setText(night.getAbsolutePath());
        waitForRun(dialog);
        // Auto-Tune and the sensitivity check stay on, as they are by default, so the run lasts long enough to cancel.
        dialog.checkBox(VisibleText.checkBox("Measure detection sensitivity (+~10 min)")).requireSelected();
        dialog.button("fixedCamera.run").click();
        DialogFixture progress = dialog("Processing...");
        assertNotNull("the run's folder while it works", runFolder(night));
        progress.button(VisibleText.button("Cancel")).click();

        JOptionPaneFixture cancelled = JOptionPaneFinder.findOptionPane().withTimeout(30_000).using(robot());
        cancelled.requireMessage("Run cancelled. No report was written.");
        cancelled.okButton().click();
        DialogFixture again = dialog("Fixed-camera transients");
        again.textBox("fixedCamera.source").requireText(night.getAbsolutePath());
        waitForRun(again);
        assertEquals("the source folder is as it was", before, names(night));
        again.button(VisibleText.button("Cancel")).click();
        again.requireNotVisible();
        assertTrue(GuiActionRunner.execute(() -> application().getFrame().isEnabled()));
    }

    /** Two overlapping rectangles dragged on a frame are saved beside the frames and put in the window's field. */
    @Test(timeout = 120_000)
    public void rectanglesDrawnOnAFrameBecomeTheExclusionsFile() throws Exception {
        File night = folder.newFolder("night");
        SyntheticFixedCameraFolder.write(night, true);

        DialogFixture dialog = openAnalysis();
        dialog.textBox("fixedCamera.source").setText(night.getAbsolutePath());
        waitForRun(dialog);
        dialog.button("fixedCamera.drawExclusions").click();
        DialogFixture drawing = dialog("Draw excluded areas");
        waitFor("a frame to draw on", () -> GuiActionRunner.execute(() ->
                drawing.button(VisibleText.button("Save and use")).target().isEnabled()));
        Component view = robot().finder().find(drawing.target(), c -> c.getClass().getSimpleName().equals("FrameView"));
        drag(view, 0.40, 0.40, 0.55, 0.55);
        drag(view, 0.50, 0.50, 0.65, 0.60);
        drawing.label(VisibleText.labelContaining("2 areas")).requireVisible();
        drawing.button(VisibleText.button("Save and use")).click();
        drawing.requireNotVisible();

        File file = new File(night, "fixed_camera_excluded_areas.json");
        dialog.textBox("fixedCamera.exclude").requireText(file.getAbsolutePath());
        JsonObject saved = JsonParser.parseString(Files.readString(file.toPath())).getAsJsonObject();
        assertEquals(2, saved.getAsJsonArray("areas").size());
        waitForRun(dialog);
        dialog.button(VisibleText.button("Cancel")).click();
        dialog.requireNotVisible();
    }

    /** Drags with the left button between two places given as fractions of the component. */
    private void drag(Component component, double x0, double y0, double x1, double y1) {
        Dimension size = GuiActionRunner.execute(() -> component.getSize());
        robot().pressMouse(component, new Point((int) (size.width * x0), (int) (size.height * y0)));
        robot().moveMouse(component, (int) (size.width * (x0 + x1) / 2), (int) (size.height * (y0 + y1) / 2));
        robot().moveMouse(component, (int) (size.width * x1), (int) (size.height * y1));
        robot().releaseMouseButtons();
        robot().waitForIdle();
    }

    /** Opens the window from the Fixed camera menu. */
    private DialogFixture openAnalysis() {
        window().button("fixedCameraMenu").click();
        window().menuItem(item("Analyse frames…")).click();
        return dialog("Fixed-camera transients");
    }

    private DialogFixture dialog(String title) {
        return WindowFinder.findDialog(new GenericTypeMatcher<>(JDialog.class) {
            /** The showing dialog with this title. */
            @Override protected boolean isMatching(JDialog dialog) { return dialog.isShowing() && title.equals(dialog.getTitle()); }
        }).withTimeout(15_000).using(robot());
    }

    /** Waits until the folder has been checked and Run can be pressed. */
    private void waitForRun(DialogFixture dialog) {
        waitFor("the folder check", () -> GuiActionRunner.execute(() -> dialog.button("fixedCamera.run").target().isEnabled()));
    }

    private static GenericTypeMatcher<JMenuItem> item(String text) {
        return new GenericTypeMatcher<>(JMenuItem.class, true) {
            /** The showing menu item with this text. */
            @Override protected boolean isMatching(JMenuItem item) { return text.equals(item.getText()); }
        };
    }

    /** The one folder a run made in {@code night}; null when there is none. */
    private static File runFolder(File night) {
        File[] made = night.listFiles((dir, name) -> name.startsWith("transients_"));
        assertNotNull(made);
        assertTrue("one run, one folder", made.length <= 1);
        return made.length == 0 ? null : made[0];
    }

    /** The sorted names in a folder. */
    private static List<String> names(File folder) {
        String[] names = folder.list();
        assertNotNull(names);
        java.util.Arrays.sort(names);
        return new java.util.ArrayList<>(List.of(names));
    }
}
