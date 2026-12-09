package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/** Verifies how {@link BoardWindow} resolves a panel's detection report and object for standalone drill-down. */
public class BoardReportTargetTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** Multi-night panel defaults to its original detection and switches to the shown night when viewing one cut-out alone. */
    @Test public void resolvesOriginalOrShownSessionReportAndFrameCheck() throws Exception {
        Path ws = temporary.newFolder("ws").toPath();
        Files.writeString(ws.resolve("spacepixels_workspace.json"), "{}");
        Path s1 = SyntheticDatasetFactory.createMono16FitsSequence(ws, "night1", 3);
        Path s2 = SyntheticDatasetFactory.createMono16FitsSequence(ws, "night2", 3);
        File r1 = Files.createDirectories(s1.resolve("detections_1")).toFile();
        File r2 = Files.createDirectories(s2.resolve("detections_2")).toFile();

        File boardFile = Files.createDirectories(ws.resolve("boards")).resolve("cand.board.json").toFile();
        Board board = new Board();
        Board.Panel panel = new Board.Panel();
        panel.id = "p1";
        panel.objects = List.of("night1/detections_1#T9", "night2/detections_2#FM4");

        // Overview (no preferred session): opens original detection.
        BoardWindow.ReportTarget def = BoardWindow.resolveTarget(boardFile, board, panel, null);
        assertNotNull(def);
        assertEquals(r1.toPath().normalize(), def.reportFolder().toPath().normalize());
        assertEquals("T9", def.objectId());
        assertEquals("night1", def.session());

        // Single cut-out of night2: switches to night2's report and object.
        BoardWindow.ReportTarget second = BoardWindow.resolveTarget(boardFile, board, panel, "night2");
        assertNotNull(second);
        assertEquals(r2.toPath().normalize(), second.reportFolder().toPath().normalize());
        assertEquals("FM4", second.objectId());
        assertEquals("night2", second.session());

        // Single cut-out of an undetected session: falls back to original detection.
        BoardWindow.ReportTarget fallback = BoardWindow.resolveTarget(boardFile, board, panel, "night3_predicted");
        assertNotNull(fallback);
        assertEquals("T9", fallback.objectId());

        // Plain picture panel without objects resolves to null.
        Board.Panel pic = new Board.Panel();
        pic.id = "pic";
        pic.picture = "img.png";
        assertNull(BoardWindow.resolveTarget(boardFile, board, pic, null));

        // Frame-check board resolves to its report folder with null objectId.
        Board fcBoard = new Board();
        fcBoard.frameCheck = new Board.FrameCheck();
        fcBoard.frameCheck.folder = s1.toAbsolutePath().toString();
        fcBoard.frameCheck.report = "detections_1";
        BoardWindow.ReportTarget fc = BoardWindow.resolveTarget(boardFile, fcBoard, pic, null);
        assertNotNull(fc);
        assertEquals(r1.toPath().normalize(), fc.reportFolder().toPath().normalize());
        assertNull(fc.objectId());
    }
}
