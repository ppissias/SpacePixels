/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.JsonPrimitive;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Which report's suggested areas are offered for a source folder. */
public class TransientSuggestionsTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();
    private File night, other, shared;

    @Before
    public void makeFolders() throws IOException {
        night = temporary.newFolder("night");
        other = temporary.newFolder("other");
        shared = temporary.newFolder("reports");
    }

    /** Writes a report on the frames of {@code frames}, with one suggested area whose x is {@code x}. */
    private static File report(File parent, String time, File frames, int x) throws IOException {
        File report = new File(parent, "transients_20260101_" + time);
        assertTrue(report.mkdir());
        Files.writeString(new File(report, "suggested_excluded_areas.json").toPath(),
                "{\"width\":400,\"height\":300,\"areas\":[{\"x\":" + x + ",\"y\":0,\"width\":9,\"height\":9}]}");
        Files.writeString(new File(report, "transients.json").toPath(), "{\"schemaVersion\":1,\"counts\":{\"folder\":1},\"folder\":"
                + new JsonPrimitive(frames.getAbsolutePath()) + ",\"outputFolder\":" + new JsonPrimitive(report.getAbsolutePath())
                + ",\"events\":[]}");
        return report;
    }

    private static int offered(File source, File output) {
        return TransientSuggestions.ofNewestReport(source, output).areas().get(0).rectangle()[0];
    }

    @Test
    public void aReportOnOtherFramesInTheSameOutputFolderIsSkipped() throws IOException {
        report(shared, "010000", night, 1);
        report(shared, "020000", other, 2);
        assertEquals(1, offered(night, shared));
        assertEquals(2, offered(other, shared));
        report(night, "030000", night, 3);
        assertEquals("the newest of both places", 3, offered(night, shared));
        report(night, "040000", other, 4);
        assertEquals("reports on other frames were written into this folder", 3, offered(night, night));
        assertEquals(4, offered(other, night));
        assertNull(TransientSuggestions.ofNewestReport(temporary.newFolder("bare"), shared));
        assertNull("no folder chosen", TransientSuggestions.ofNewestReport(null, shared));
    }

    @Test
    public void reportsBesideTheirFramesMoveWithThem() throws IOException {
        report(night, "010000", night, 1);
        File moved = new File(temporary.getRoot(), "moved");
        Files.move(night.toPath(), moved.toPath());
        assertEquals(1, offered(moved, null));
        Files.delete(new File(moved, "transients_20260101_010000/transients.json").toPath());
        assertEquals("a report without its JSON file counts where it stands", 1, offered(moved, null));
    }
}
