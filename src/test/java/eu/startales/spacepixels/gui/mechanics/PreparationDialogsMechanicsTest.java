package eu.startales.spacepixels.gui.mechanics;

import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import org.assertj.swing.core.GenericTypeMatcher;
import org.assertj.swing.edt.GuiActionRunner;
import org.assertj.swing.finder.JFileChooserFinder;
import org.assertj.swing.finder.WindowFinder;
import org.assertj.swing.fixture.DialogFixture;
import org.assertj.swing.fixture.FrameFixture;
import org.assertj.swing.fixture.JFileChooserFixture;
import org.junit.Test;

import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import java.awt.Window;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The questions of an import that has to convert and align the frames (F46): the alignment question offers
 * SpacePixels' own alignment when Siril is not configured, the working-folder question removes or keeps what the
 * conversion left, and Preview Frame's Refresh from masks derives the data-quality areas again after Remove all. Frames
 * of 16 bits aligned by SpacePixels leave no working folder, so the question is not asked for them.
 */
public class PreparationDialogsMechanicsTest extends MechanicsTestCase {
    private static final String CONVERSION = "Format Conversion Required";
    private static final String NOT_ALIGNED = "Frames Not Aligned";
    private static final String WORKING_FOLDERS = "Working Folders";
    private static final String MASKS = "Data-Quality Masks";

    /**
     * Unaligned 32-bit DECam-style frames with data-quality masks: converted, aligned by SpacePixels, the masks placed through the
     * alignment's registration, the working folders removed; Remove all and Refresh from masks in Preview Frame.
     */
    @Test(timeout = 240_000)
    public void alignedBySpacePixelsMasksAppliedAndWorkingFoldersRemoved() throws Exception {
        Path root = folder.newFolder("decam").toPath();
        Path source = SyntheticDatasetFactory.createMisalignedDecamFloatFitsSequence(root, "session",
                SyntheticDatasetFactory.DEFAULT_FRAME_COUNT, 6, 3);
        writeMasks(root.resolve("dq_masks").toFile(), SyntheticDatasetFactory.DEFAULT_FRAME_COUNT);

        chooseFolder(source);
        dialog(CONVERSION).button(VisibleText.button("Yes")).click();
        DialogFixture question = dialog(NOT_ALIGNED);
        String text = text(question.target());
        assertTrue(text, text.contains("The frames are not aligned") && text.contains("Siril is not configured"));
        assertEquals(List.of("Align with SpacePixels", "Import As Is", "Cancel"), buttons(question.target()));
        question.button(VisibleText.button("Align with SpacePixels")).click();

        // The masks' notice comes first and the working-folder question opens over it: answer the one on top first.
        String masks = null, working = null;
        while (masks == null || working == null) {
            boolean askFolders = working == null, askMasks = masks == null;
            waitFor("the masks' notice or the working-folder question", () -> askMasks && !openDialogs(MASKS).isEmpty()
                    || askFolders && !openDialogs(WORKING_FOLDERS).isEmpty());
            List<Window> folders = askFolders ? openDialogs(WORKING_FOLDERS) : List.of();
            if (!folders.isEmpty()) {
                DialogFixture next = new DialogFixture(robot(), (JDialog) folders.get(0));
                working = text(next.target());
                next.button(VisibleText.button("Remove Working Folders")).click();
            } else {
                DialogFixture next = new DialogFixture(robot(), (JDialog) openDialogs(MASKS).get(0));
                masks = text(next.target());
                next.button(VisibleText.button("OK")).click();
            }
            robot().waitForIdle();
        }
        assertTrue(masks, masks.contains("placed through the alignment's registration"));
        assertTrue(working, working.contains("Remove the working folders"));
        waitForSession();
        Path prepared = waitForPreparedFolderOnly(source);
        String manifest = Files.readString(prepared.resolve("preparation.json"));
        assertTrue(manifest, manifest.contains("\"SPACEPIXELS\""));

        window().table().selectRows(0);
        window().button(VisibleText.button("Preview Frame")).click();
        FrameFixture preview = viewer("Preview Frame");
        waitFor("the masks' areas are listed", () -> excludedSummary(preview).matches("\\d+ areas?, \\d+ from data-quality masks · .*"));
        String applied = excludedSummary(preview);
        preview.button(VisibleText.button("Remove all")).click();
        waitFor("Remove all clears the areas", () -> excludedSummary(preview).equals("No excluded areas."));

        preview.button(VisibleText.button("Refresh from masks")).click();
        DialogFixture refreshed = dialog(MASKS);
        String message = text(refreshed.target());
        assertTrue(message, message.contains("placed through the alignment's registration"));
        refreshed.button(VisibleText.button("OK")).click();
        waitFor("Refresh from masks brings the areas back", () -> excludedSummary(preview).equals(applied));
        closeViewer(preview);
    }

    /** Keep Them leaves the conversion's working folder beside the prepared frames. */
    @Test(timeout = 180_000)
    public void keepingTheWorkingFoldersLeavesThem() throws Exception {
        Path source = SyntheticDatasetFactory.createMisalignedDecamFloatFitsSequence(folder.newFolder("keep").toPath(), "session",
                SyntheticDatasetFactory.DEFAULT_FRAME_COUNT, 6, 3);
        chooseFolder(source);
        dialog(CONVERSION).button(VisibleText.button("Yes")).click();
        dialog(NOT_ALIGNED).button(VisibleText.button("Align with SpacePixels")).click();
        dialog(WORKING_FOLDERS).button(VisibleText.button("Keep Them")).click();
        waitForSession();
        List<String> folders = subfolders(source);
        assertTrue(folders.toString(), folders.size() >= 2 && folders.stream().anyMatch(name -> name.startsWith("prepared_")));
    }

    /** Import As Is uses the frames where they are: no prepared copy and no working folders to remove. */
    @Test(timeout = 180_000)
    public void importingAsIsWritesNothing() throws Exception {
        Path source = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(folder.newFolder("as-is").toPath(), "session",
                SyntheticDatasetFactory.DEFAULT_FRAME_COUNT, 6, 3);
        chooseFolder(source);
        dialog(NOT_ALIGNED).button(VisibleText.button("Import As Is")).click();
        waitForSession();
        robot().waitForIdle();
        assertEquals(List.of(), subfolders(source));
        assertTrue("no working-folder question", openDialogs(WORKING_FOLDERS).isEmpty());
    }

    private void chooseFolder(Path sequence) {
        window().button(VisibleText.button("Import Aligned Frames…")).click();
        JFileChooserFixture chooser = JFileChooserFinder.findFileChooser().withTimeout(15_000).using(robot());
        chooser.selectFile(sequence.toFile());
        chooser.approve();
    }

    private void waitForSession() {
        String frames = SyntheticDatasetFactory.DEFAULT_FRAME_COUNT + " frames";
        waitFor("the prepare line names the imported frames", () -> GuiActionRunner.execute(() -> application().getSession() != null)
                && showingLabel("Monochrome").contains(frames));
    }

    /** Waits until the removal leaves only the prepared folder in the source, and returns it. */
    private Path waitForPreparedFolderOnly(Path source) {
        waitFor("only the prepared folder is left", () -> {
            List<String> folders = subfolders(source);
            return folders.size() == 1 && folders.get(0).startsWith("prepared_");
        });
        return source.resolve(subfolders(source).get(0));
    }

    private static List<String> subfolders(Path folder) {
        File[] children = folder.toFile().listFiles(File::isDirectory);
        List<String> names = new ArrayList<>();
        if (children != null) for (File child : children) names.add(child.getName());
        names.sort(null);
        return names;
    }

    /** The showing dialog with this title. */
    private DialogFixture dialog(String title) {
        try {
            return WindowFinder.findDialog(new GenericTypeMatcher<>(JDialog.class) {
                @Override protected boolean isMatching(JDialog dialog) {
                    return dialog.isShowing() && title.equals(dialog.getTitle());
                }
            }).withTimeout(60_000).using(robot());
        } catch (RuntimeException notFound) {
            throw new AssertionError("No dialog \"" + title + "\"; showing: " + showingDialogs(), notFound);
        }
    }

    /** The titles and text of the dialogs showing, for a failure message. */
    private static String showingDialogs() {
        return GuiActionRunner.execute(() -> {
            StringBuilder showing = new StringBuilder();
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.isShowing()) {
                    showing.append('[').append(dialog.getTitle()).append(": ").append(collect(dialog)).append("] ");
                }
            }
            return showing.toString();
        });
    }

    private static List<Window> openDialogs(String title) {
        return GuiActionRunner.execute(() -> {
            List<Window> found = new ArrayList<>();
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.isShowing() && title.equals(dialog.getTitle())) found.add(window);
            }
            return found;
        });
    }

    private static String text(java.awt.Container root) {
        return GuiActionRunner.execute(() -> collect(root));
    }

    private static String collect(java.awt.Container root) {
        StringBuilder text = new StringBuilder();
        for (java.awt.Component c : root.getComponents()) {
            if (c instanceof JLabel label && label.getText() != null) text.append(label.getText()).append(' ');
            if (c instanceof java.awt.Container child) text.append(collect(child));
        }
        return text.toString();
    }

    private static List<String> buttons(java.awt.Container root) {
        return GuiActionRunner.execute(() -> {
            List<String> labels = new ArrayList<>();
            collectButtons(root, labels);
            return labels;
        });
    }

    private static void collectButtons(java.awt.Container root, List<String> labels) {
        for (java.awt.Component c : root.getComponents()) {
            if (c instanceof javax.swing.JButton button && button.isShowing() && button.getText() != null && !button.getText().isBlank()) {
                labels.add(button.getText());
            }
            if (c instanceof java.awt.Container child) collectButtons(child, labels);
        }
    }

    /** The Excluded areas section's summary line. */
    private String excludedSummary(FrameFixture viewer) {
        return GuiActionRunner.execute(() -> {
            for (java.awt.Component c : robot().finder().findAll(viewer.target(), new GenericTypeMatcher<>(JLabel.class) {
                @Override protected boolean isMatching(JLabel label) {
                    String text = label.getText();
                    return text != null && (text.equals("No excluded areas.") || text.matches("\\d+ areas?(, \\d+ from data-quality masks)? · .*"));
                }
            })) {
                return ((JLabel) c).getText();
            }
            return "";
        });
    }

    private FrameFixture viewer(String titleStart) {
        return WindowFinder.findFrame(new GenericTypeMatcher<>(JFrame.class) {
            @Override protected boolean isMatching(JFrame frame) {
                return frame.getTitle() != null && frame.getTitle().startsWith(titleStart) && frame.isShowing();
            }
        }).withTimeout(20_000).using(robot());
    }

    private void closeViewer(FrameFixture viewer) {
        GuiActionRunner.execute(() -> {
            viewer.target().dispatchEvent(new java.awt.event.WindowEvent(viewer.target(), java.awt.event.WindowEvent.WINDOW_CLOSING));
            return null;
        });
        waitFor("the viewer closes", () -> !GuiActionRunner.execute(() -> viewer.target().isShowing()));
    }

    /**
     * DECam-style data-quality masks for exposures 1000 onwards on detector S29: a 3-pixel edge band and a saturated
     * star with its bleed.
     */
    private static void writeMasks(File folder, int frames) throws Exception {
        assertTrue(folder.mkdirs());
        int w = SyntheticDatasetFactory.DEFAULT_WIDTH, h = SyntheticDatasetFactory.DEFAULT_HEIGHT;
        for (int i = 0; i < frames; i++) {
            int[][] m = new int[h][w];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (x < 3 || y < 3 || x >= w - 3 || y >= h - 3) m[y][x] = 1;
            for (int y = 56; y <= 62; y++) for (int x = 40; x <= 46; x++) m[y][x] = 4;
            for (int y = 58; y <= 60; y++) for (int x = 42; x <= 44; x++) m[y][x] = 3;
            try (Fits fits = new Fits()) {
                BasicHDU<?> hdu = Fits.makeHDU(m);
                hdu.getHeader().addValue("PRODTYPE", "dqmask", null);
                hdu.getHeader().addValue("INSTRUME", "DECam", null);
                hdu.getHeader().addValue("EXPNUM", 1000 + i, null);
                hdu.getHeader().addValue("DETPOS", "S29", null);
                fits.addHDU(hdu);
                fits.write(new File(folder, "c4d_" + i + "_ood_VR_v1_S29.fits"));
            }
        }
    }
}
