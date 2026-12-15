package eu.startales.spacepixels.mpc;

import com.google.gson.Gson;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** A workspace's {@code mpc_context.json}: the program and observers of a session, and finding the file from a report. */
public class MpcContextFileTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void aSessionsProgramComesFromItsObserverGroup() {
        MpcContextFile file = new Gson().fromJson("""
                { "observers": [ { "sessions": ["2022-08-23_*"], "names": ["A. Observer"], "program": "2019A-0001" },
                                 { "sessions": ["*"], "names": ["B. Observer"] } ] }""", MpcContextFile.class);
        assertEquals("2019A-0001", file.group("2022-08-23_field_S29").program);
        assertNull(file.group("2022-08-24_field_S29").program);
        assertEquals(List.of("B. Observer"), file.group("2022-08-24_field_S29").names);
    }

    @Test
    public void aReportFindsTheFileOfItsWorkspace() throws Exception {
        File workspace = temp.newFolder("workspace");
        File report = new File(workspace, "2022-08-23_field/prepared_1/report_1");
        assertEquals(true, report.mkdirs());
        assertNull("no file yet", MpcContextFile.find(report));
        Files.writeString(new File(workspace, MpcContextFile.NAME).toPath(),
                "{ \"observers\": [ { \"sessions\": [\"2022-08-23_*\"], \"names\": [\"A. Observer\"], \"program\": \"P1\" } ] }",
                StandardCharsets.UTF_8);
        assertEquals("P1", MpcContextFile.find(report).group("2022-08-23_field").program);
    }

    @Test
    public void filteredJsonKeepsOnlyMatchingObserverGroupsAndTelescopeMetadata() {
        MpcContextFile file = new Gson().fromJson("""
                { "telescope": { "design": "Reflector", "aperture": 4.0, "detector": "CCD" },
                  "comment": "Archival data",
                  "observers": [
                    { "sessions": ["2022-08-*"], "names": ["A. Observer"], "program": "2019A-0337" },
                    { "sessions": ["2024-11-*"], "names": ["B. Observer"], "program": "2024B-416996" }
                  ] }""", MpcContextFile.class);
        String json = file.filteredJson(List.of("2022-08-24_B1m_VR_S29"));
        assertEquals(true, json != null && json.contains("2019A-0337") && json.contains("Reflector"));
        assertEquals(false, json.contains("2024B-416996"));
    }
}
