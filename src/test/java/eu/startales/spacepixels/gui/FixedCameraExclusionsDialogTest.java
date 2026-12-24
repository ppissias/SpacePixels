/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.transients.TransientExcludedAreas;
import eu.startales.spacepixels.transients.TransientSuggestions;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Drawing excluded areas on a sample frame; the window is laid out but never shown, and the mouse is not moved. */
public class FixedCameraExclusionsDialogTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();
    private final List<File> chosen = new ArrayList<>();
    private FixedCameraExclusionsDialog dialog;
    private File folder;
    private boolean replace;
    private int questions;

    @Before
    public void makeFrames() throws Exception {
        Assume.assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        folder = temporary.newFolder("night");
        for (int i = 0; i < 3; i++) writeImage(new File(folder, "f" + i + ".png"), 400, 300, i);
    }

    @After
    public void close() throws Exception {
        if (dialog != null) SwingUtilities.invokeAndWait(dialog::dispose);
    }

    private static void writeImage(File file, int width, int height, int order) throws Exception {
        assertTrue(ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), "png", file));
        assertTrue(file.setLastModified(1_700_000_000_000L + order * 10_000L));
    }

    private static <T> T onEdt(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(action.call());
            } catch (Exception e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) throw failure.get();
        return result.get();
    }

    private void waitFor(String what, Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (onEdt(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    private void open(File current) throws Exception {
        open(current, null);
    }

    private void open(File current, TransientSuggestions suggestions) throws Exception {
        dialog = onEdt(() -> new FixedCameraExclusionsDialog(null, folder, current, "", chosen::add, suggestions) {
            @Override boolean confirmReplace(File target) {
                questions++;
                return replace;
            }

            @Override File askTarget(File start) {
                return new File(start, "other.json");
            }
        });
        waitFor("the first frame", () -> dialog.areas().width() == 400);
    }

    private void mouse(int id, int button, int x, int y) {
        int down = button == MouseEvent.BUTTON1 ? InputEvent.BUTTON1_DOWN_MASK : InputEvent.BUTTON3_DOWN_MASK;
        dialog.view.dispatchEvent(new MouseEvent(dialog.view, id, System.currentTimeMillis(),
                id == MouseEvent.MOUSE_RELEASED ? 0 : down, x, y, 1, false, button));
    }

    /** Drags over the view, from and to these fractions of the fitted picture. */
    private void drag(double x0, double y0, double x1, double y1) throws Exception {
        onEdt(() -> {
            int[] a = at(x0, y0), b = at(x1, y1);
            mouse(MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1, a[0], a[1]);
            mouse(MouseEvent.MOUSE_DRAGGED, MouseEvent.BUTTON1, b[0], b[1]);
            mouse(MouseEvent.MOUSE_RELEASED, MouseEvent.BUTTON1, b[0], b[1]);
            return null;
        });
    }

    private int[] at(double fx, double fy) {
        double scale = Math.min(dialog.view.getWidth() / 400.0, dialog.view.getHeight() / 300.0);
        return new int[]{(int) Math.round(dialog.view.getWidth() / 2.0 + (fx - 0.5) * 400 * scale),
                (int) Math.round(dialog.view.getHeight() / 2.0 + (fy - 0.5) * 300 * scale)};
    }

    @Test
    public void drawnRectanglesMayOverlapAndAreSavedBesideTheFrames() throws Exception {
        open(null);
        drag(0.1, 0.5, 0.5, 0.9);
        drag(0.3, 0.4, 0.8, 0.7);
        assertEquals(2, (int) onEdt(() -> dialog.areas().areas().size()));
        assertTrue(onEdt(() -> dialog.summary.getText()).startsWith("2 areas"));
        // The two rectangles cover 0.16 + 0.15 of the frame and share 0.04.
        assertEquals(0.27, onEdt(() -> dialog.areas().fraction()), 0.01);

        onEdt(() -> { dialog.save.doClick(); return null; });
        File file = new File(folder, FixedCameraExclusionsDialog.FILE_NAME);
        assertEquals(List.of(file), chosen);
        TransientExcludedAreas saved = TransientExcludedAreas.read(file);
        assertEquals(400, saved.width);
        assertEquals(300, saved.height);
        assertEquals(2, saved.rectangles.size());
        assertArrayEquals(new double[]{40, 150, 160, 120}, java.util.Arrays.stream(saved.rectangles.get(0)).asDoubleStream().toArray(), 3);
    }

    @Test
    public void theAreasAreDrawnOverThePicture() throws Exception {
        open(null);
        int before = onEdt(this::pixelInTheMiddle);
        drag(0.3, 0.3, 0.7, 0.7);
        assertTrue("the area is tinted red", ((onEdt(this::pixelInTheMiddle) >> 16) & 0xFF) > ((before >> 16) & 0xFF) + 10);
    }

    private int pixelInTheMiddle() {
        BufferedImage shot = new BufferedImage(dialog.view.getWidth(), dialog.view.getHeight(), BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = shot.createGraphics();
        dialog.view.paint(g);
        g.dispose();
        return shot.getRGB(shot.getWidth() / 2, shot.getHeight() / 2);
    }

    @Test
    public void goesOnFromAnEarlierDrawingAndRemovesByRightClick() throws Exception {
        File file = new File(folder, FixedCameraExclusionsDialog.FILE_NAME);
        TransientExcludedAreas.write(file, 400, 300, List.of(new int[]{100, 100, 200, 100}));
        open(null);
        assertEquals(1, (int) onEdt(() -> dialog.areas().areas().size()));
        onEdt(() -> {
            int[] middle = at(0.5, 0.5);
            mouse(MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON3, middle[0], middle[1]);
            mouse(MouseEvent.MOUSE_RELEASED, MouseEvent.BUTTON3, middle[0], middle[1]);
            return null;
        });
        assertTrue(onEdt(() -> dialog.areas().isEmpty()));
        onEdt(() -> { dialog.save.doClick(); return null; });
        assertEquals(1, chosen.size());
        assertNull("no areas means no exclusions file", chosen.get(0));
        assertEquals("the emptied drawing does not come back", 0, TransientExcludedAreas.read(file).rectangles.size());
        assertEquals(0, questions);
    }

    @Test
    public void aReportsSuggestionIsNeverChangedAndAnEarlierDrawingOnlyAfterAsking() throws Exception {
        File suggested = new File(temporary.newFolder("transients_1"), "suggested_excluded_areas.json");
        TransientExcludedAreas.write(suggested, 400, 300, List.of(new int[]{0, 0, 50, 50}));
        byte[] suggestion = java.nio.file.Files.readAllBytes(suggested.toPath());
        File earlier = new File(folder, FixedCameraExclusionsDialog.FILE_NAME);
        TransientExcludedAreas.write(earlier, 400, 300, List.of(new int[]{5, 5, 20, 20}));
        open(suggested);
        drag(0.5, 0.5, 0.9, 0.9);
        onEdt(() -> { dialog.save.doClick(); return null; });
        assertEquals(1, questions);
        assertEquals(List.of(new File(folder, "other.json")), chosen);
        assertEquals(2, TransientExcludedAreas.read(chosen.get(0)).rectangles.size());
        assertEquals("the earlier drawing is kept", 20, TransientExcludedAreas.read(earlier).rectangles.get(0)[2]);
        assertArrayEquals(suggestion, java.nio.file.Files.readAllBytes(suggested.toPath()));
    }

    @Test
    public void areasOrImagesOfAnotherSizeAreRefusedWithAReason() throws Exception {
        File other = new File(temporary.getRoot(), "for-other-frames.json");
        TransientExcludedAreas.write(other, 1000, 800, List.of(new int[]{0, 0, 50, 50}));
        open(other);
        assertTrue(onEdt(() -> dialog.areas().isEmpty()));
        assertTrue(onEdt(() -> dialog.note.isVisible() && dialog.note.getText().contains("1000 × 800")));

        drag(0.2, 0.2, 0.4, 0.4);
        File image = new File(temporary.newFolder("pictures"), "small.png");
        writeImage(image, 200, 100, 0);
        onEdt(() -> { dialog.openFrames(image); return null; });
        waitFor("the refusal", () -> dialog.note.isVisible() && dialog.note.getText().contains("200 × 100"));
        assertEquals("the drawn area stays", 1, (int) onEdt(() -> dialog.areas().areas().size()));
    }

    /** A file for other frames gives way to the areas saved with the folder, and saving them asks nothing. */
    @Test
    public void theFoldersOwnAreasAreShownWhenTheFileIsForOtherFrames() throws Exception {
        File other = new File(temporary.getRoot(), "for-other-frames.json");
        TransientExcludedAreas.write(other, 1000, 800, List.of(new int[]{0, 0, 50, 50}));
        File own = new File(folder, FixedCameraExclusionsDialog.FILE_NAME);
        TransientExcludedAreas.write(own, 400, 300, List.of(new int[]{5, 5, 20, 20}));
        open(other);
        assertEquals(List.of(new ExcludedArea(5, 5, 20, 20)), onEdt(() -> dialog.areas().areas()));
        assertTrue(onEdt(() -> dialog.note.isVisible() && dialog.note.getText().contains("1000 × 800")));
        drag(0.5, 0.5, 0.9, 0.9);
        onEdt(() -> { dialog.save.doClick(); return null; });
        assertEquals("nothing is replaced that was not shown", 0, questions);
        assertEquals(List.of(own), chosen);
        assertEquals(2, TransientExcludedAreas.read(own).rectangles.size());
    }

    private static String area(int x, int y, int width, int height, String more) {
        return "{\"x\":" + x + ",\"y\":" + y + ",\"width\":" + width + ",\"height\":" + height + more + "}";
    }

    /** A report folder with two suggested areas, the second of which would hide a clear trail. */
    private TransientSuggestions suggest() throws Exception {
        File report = new File(folder, "transients_20260101_000000");
        assertTrue(report.mkdir());
        java.nio.file.Files.writeString(new File(report, "suggested_excluded_areas.json").toPath(),
                "{\"width\":400,\"height\":300,\"areas\":["
                        + area(40, 60, 80, 60, ",\"findings\":[\"E1\",\"E4\",\"E9\"],\"clearTrails\":[]") + ","
                        + area(240, 150, 100, 90, ",\"findings\":[\"E2\",\"E3\"],\"clearTrails\":[\"E7\"]") + "]}");
        return TransientSuggestions.ofNewestReport(folder, null);
    }

    private void click(double fx, double fy) throws Exception {
        onEdt(() -> {
            int[] at = at(fx, fy);
            mouse(MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1, at[0], at[1]);
            mouse(MouseEvent.MOUSE_RELEASED, MouseEvent.BUTTON1, at[0], at[1]);
            return null;
        });
    }

    @Test
    public void aSuggestionIsLeftOutOnlyWhenClicked() throws Exception {
        TransientSuggestions suggestions = suggest();
        assertEquals("removes 3 findings", suggestions.areas().get(0).effect());
        assertEquals("removes 2 findings, hides E7", suggestions.areas().get(1).effect());
        open(null, suggestions);
        assertTrue("nothing is left out by itself", onEdt(() -> dialog.areas().isEmpty()));
        assertEquals("Suggested areas (2)", onEdt(() -> dialog.offersTitle.getText()));

        click(0.2, 0.3);
        assertEquals("Suggested areas (1)", onEdt(() -> dialog.offersTitle.getText()));
        ExcludedArea left = onEdt(() -> dialog.areas().areas().get(0));
        assertEquals(new ExcludedArea(40, 60, 80, 60), left);
        click(0.5, 0.1);
        assertEquals("a click beside the boxes does nothing", 1, (int) onEdt(() -> dialog.areas().areas().size()));

        onEdt(() -> {
            int[] at = at(0.2, 0.3);
            mouse(MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON3, at[0], at[1]);
            mouse(MouseEvent.MOUSE_RELEASED, MouseEvent.BUTTON3, at[0], at[1]);
            return null;
        });
        assertEquals("a removed one is offered again", "Suggested areas (2)", onEdt(() -> dialog.offersTitle.getText()));
        onEdt(() -> { dialog.acceptAll.doClick(); dialog.save.doClick(); return null; });
        assertEquals(2, TransientExcludedAreas.read(chosen.get(0)).rectangles.size());
    }

    @Test
    public void anAreaIsResizedByItsEdge() throws Exception {
        open(null, suggest());
        click(0.2, 0.3);
        // The right edge lies at 120 of 400 px; it is dragged to 200.
        drag(0.3, 0.3, 0.5, 0.3);
        List<ExcludedArea> all = onEdt(() -> dialog.areas().areas());
        assertEquals("resized, not drawn anew: " + all, 1, all.size());
        assertEquals(40, all.get(0).x());
        assertEquals(60, all.get(0).height());
        assertEquals(160, all.get(0).width(), 3);
        assertEquals("the resized one is not offered again", "Suggested areas (1)", onEdt(() -> dialog.offersTitle.getText()));
    }

    @Test
    public void theSliderShowsOtherFrames() throws Exception {
        open(null);
        waitFor("the middle frame", () -> dialog.frameLabel.getText().contains("f1.png"));
        assertTrue(onEdt(() -> dialog.previous.isEnabled() && dialog.next.isEnabled()));
        onEdt(() -> { dialog.next.doClick(); return null; });
        waitFor("the last frame", () -> dialog.frameLabel.getText().contains("f2.png"));
        assertFalse(onEdt(() -> dialog.next.isEnabled()));
    }
}
