package eu.startales.spacepixels.gui.mechanics;

import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.gui.FitsFileTableModel;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.assertj.swing.core.MouseButton;
import org.assertj.swing.data.TableCell;
import org.assertj.swing.edt.GuiActionRunner;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * The Use column and the right-click menu exclude frames: the list is saved beside the frames, quality control run
 * from the window marks the frame Excluded, and the frame is included again from the menu. The files are not changed.
 */
public class FrameExclusionMechanicsTest extends MechanicsTestCase {
    @Test(timeout = 180_000) public void useColumnAndMenuExcludeFramesForQualityControl() throws Exception {
        var directory = SyntheticDatasetFactory.createMono16FitsSequence(folder.newFolder("frames").toPath(), "session", 5);
        importFolder(directory);
        var model = (FitsFileTableModel) window().table().target().getModel();
        String second = GuiActionRunner.execute(() -> new File(model.getFitsFileAt(1).getFilePath()).getName());
        byte[] original = Files.readAllBytes(directory.resolve(second));
        File saved = FrameExclusions.fileIn(directory.toFile());

        window().table().click(TableCell.row(1).column(FitsFileTableModel.COL_USE), MouseButton.LEFT_BUTTON);
        waitFor("the exclusion saved beside the frames", () -> saved.isFile());
        assertEquals(FrameExclusions.of(java.util.List.of(second)), FrameExclusions.load(directory.toFile()));
        assertEquals(Boolean.FALSE, GuiActionRunner.execute(() -> model.getValueAt(1, FitsFileTableModel.COL_USE)));

        window().button(VisibleText.button("Run quality control")).requireEnabled().click();
        waitFor("complete quality result", () -> GuiActionRunner.execute(() -> application().getSession().getQualityControl() != null));
        waitFor("controls unlocked", () -> window().button(VisibleText.button("Run quality control")).target().isEnabled());
        var snapshot = GuiActionRunner.execute(() -> application().getSession().getQualityControl());
        assertTrue(snapshot.result().frames().get(1).excluded());
        assertEquals(5, window().table().rowCount());
        assertEquals("Excluded", GuiActionRunner.execute(() -> model.getValueAt(1, FitsFileTableModel.COL_QUALITY)));

        selectFrames(1);
        assertTrue("selecting a frame by its name does not change Use", saved.isFile());
        window().table().showPopupMenuAt(TableCell.row(1).column(FitsFileTableModel.COL_FILENAME))
                .menuItemWithPath("Include Frame Again").click();
        waitFor("no exclusions left, so no file", () -> !saved.exists());
        waitFor("quality control is stale after the change", () -> !GuiActionRunner.execute(model::isQualityCurrent));

        selectFrames(3, 4);
        window().table().showPopupMenuAt(TableCell.row(3).column(FitsFileTableModel.COL_FILENAME))
                .menuItemWithPath("Exclude Selected Frames").click();
        waitFor("two frames excluded", () -> FrameExclusions.load(directory.toFile()).names().size() == 2);
        var names = GuiActionRunner.execute(() -> java.util.Set.of(new File(model.getFitsFileAt(3).getFilePath()).getName(),
                new File(model.getFitsFileAt(4).getFilePath()).getName()));
        assertEquals(names, FrameExclusions.load(directory.toFile()).names());
        assertArrayEquals("the frame files are not changed", original, Files.readAllBytes(directory.resolve(second)));
    }
}
