package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The prompt for the user's own agent (F61): what it says with no session, with frames outside a workspace and with a
 * workspace session; which report it describes and its summary; and where it finds the installation's command line and
 * documentation in the installer's and the archive's layouts.
 */
public class AgentPromptTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** Frames in {@code parent/name}, with two reports: an older one and the latest, which has the summary's facts. */
    private File framesWithReports(File parent, String name) throws Exception {
        File frames = SyntheticDatasetFactory.createMono16FitsSequence(parent.toPath(), name, 5).toFile();
        report(frames, "detections_20261201_100000", "{\"frameCount\":5,\"rejectedFrames\":[],\"findings\":[]}", "{}");
        report(frames, "detections_20261202_100000", """
                {"generatedAtUtc":"2026-12-02T10:00:00.123Z","spacePixelsVersion":"2026.12-02","jTransientVersion":"1.1.5",
                 "frameCount":5,"rejectedFrames":[2,4],"excludedFrames":[2],
                 "transparencyCheck":{"framesFlagged":1,"lossLimitMagnitudes":0.5},
                 "findings":[{"id":"T1","category":"Moving target"},{"id":"T2","category":"Moving target"},
                             {"id":"FM1","category":"Faint mover candidate"}],
                 "faintMoverSearch":{"status":"completed"},"faintMovers":[{"id":"FM1"}]}
                """, "{\"detectionSigmaMultiplier\":4.123456,\"faintMoverMode\":3}");
        return frames;
    }

    private static void report(File frames, String name, String data, String config) throws Exception {
        File report = new File(frames, name);
        assertTrue(report.mkdir());
        Files.writeString(new File(report, "report-data.json").toPath(), data, StandardCharsets.UTF_8);
        Files.writeString(new File(report, "detection_config.json").toPath(), config, StandardCharsets.UTF_8);
    }

    /** Without a session the prompt says so, still points to the command line and documentation, and ends with the question. */
    @Test public void withoutASessionItStillPointsToTheDocumentation() {
        String prompt = AgentPrompt.forWindow(null, null);
        assertTrue(prompt, prompt.contains("No session is open in SpacePixels yet."));
        for (String[] document : AgentPrompt.DOCUMENTS) assertTrue(document[0], prompt.contains(document[0]));
        assertTrue(prompt, prompt.contains("\"For agents\""));
        assertTrue(prompt, prompt.contains("Agent ▾ → Open board…"));
        String boards = "Use the boards function for any blink, image or other evidence you want to show me, or for any"
                + " feedback you want from me: boards are made for this purpose";
        int boardStart = prompt.indexOf("- " + boards);
        int questionStart = prompt.indexOf("\n\nMy question:\n");
        assertTrue("boards sentence present", boardStart > 0);
        assertTrue("boards sentence comes before the question", questionStart > boardStart);
        assertTrue("no other bullet follows the boards sentence",
                prompt.substring(boardStart, questionStart).indexOf("\n- ") < 0);
        assertTrue(prompt, prompt.endsWith("\nMy question:\n"));
        assertFalse(prompt, prompt.contains("_agent"));
    }

    /**
     * Frames outside a workspace: the prompt names the --folder commands and how to make a workspace, the latest report,
     * the earlier one, and a summary of the latest report's frames, findings, searches, transparency and settings.
     */
    @Test public void framesWithoutAWorkspaceDescribeTheLatestReport() throws Exception {
        File frames = framesWithReports(temporary.newFolder("night"), "frames");
        String prompt = AgentPrompt.forWindow(frames, null);
        assertTrue(prompt, prompt.contains("- Frames: \"" + frames.getAbsolutePath() + "\" (5 frames)"));
        assertTrue(prompt, prompt.contains("No command-line workspace yet. Commands that take --folder"));
        assertTrue(prompt, prompt.contains("'init \"" + frames.getAbsolutePath() + "\"'"));
        assertTrue(prompt, prompt.contains("- Latest report: \"" + new File(frames, "detections_20261202_100000").getAbsolutePath() + "\""));
        assertTrue(prompt, prompt.contains("- Earlier reports: 1,"));
        assertTrue(prompt, prompt.contains("Summary of the latest report (2026-12-02T10:00:00Z, SpacePixels 2026.12-02, JTransient 1.1.5)"));
        assertTrue(prompt, prompt.contains("- Frames: 3 of 5 kept; rejected: 2, 4 (left out by me: 2)"));
        assertTrue(prompt, prompt.contains("- Findings: 2 Moving target, 1 Faint mover candidate"));
        assertTrue(prompt, prompt.contains("- Faint-mover search: point completed, 1 found"));
        assertTrue(prompt, prompt.contains("- Transparency: 1 frame lost more than 0.5 mag"));
        assertTrue(prompt, prompt.contains("Detection Sigma 4.123 sigma (default "));
        assertTrue(prompt, prompt.contains("Faint-mover search Both (default Point)"));
        assertTrue(prompt, prompt.contains(new File(frames, "_agent").getAbsolutePath()));
    }

    /** A chosen older report is described as itself, with the later one counted; a folder without report data is not chosen. */
    @Test public void aChosenReportIsDescribedAndAnIterativeIndexFallsBackToTheLatest() throws Exception {
        File frames = framesWithReports(temporary.newFolder("night"), "frames");
        String older = AgentPrompt.forWindow(frames, new File(frames, "detections_20261201_100000"));
        assertTrue(older, older.contains("- Report: \"" + new File(frames, "detections_20261201_100000").getAbsolutePath() + "\""));
        assertTrue(older, older.contains("- Later reports: 1,"));
        assertTrue(older, older.contains("Summary of this report"));
        assertTrue(older, older.contains("- Settings of the run: all at their defaults."));
        File iterative = temporary.newFolder("iterative_run");
        String fallback = AgentPrompt.forWindow(frames, iterative);
        assertTrue(fallback, fallback.contains("- Latest report: \"" + new File(frames, "detections_20261202_100000").getAbsolutePath() + "\""));
        File noReports = SyntheticDatasetFactory.createMono16FitsSequence(temporary.newFolder("fresh").toPath(), "frames", 3).toFile();
        assertTrue(AgentPrompt.forWindow(noReports, null).contains("- No detection report yet."));
    }

    /** Frames that are a workspace's session name the workspace and session, and the site by its code, never its coordinates. */
    @Test public void aWorkspaceSessionIsNamedWithTheSiteCodeOnly() throws Exception {
        File root = temporary.newFolder("survey");
        File frames = framesWithReports(root, "night1");
        Files.writeString(new File(root, Workspace.FILE_NAME).toPath(),
                "{\"observatoryCode\":\"w84\",\"latitude\":\"-30.1693\",\"longitude\":\"-70.8063\"}", StandardCharsets.UTF_8);
        String prompt = AgentPrompt.forWindow(frames, null);
        assertTrue(prompt, prompt.contains("- Command-line workspace: \"" + root.getAbsolutePath() + "\" (site: IAU code W84), session \"night1\""));
        assertFalse(prompt, prompt.contains("30.1693"));
        assertFalse(prompt, prompt.contains("70.8063"));
        assertTrue(prompt, prompt.contains(new File(root, "_agent").getAbsolutePath()));

        Map<String, Object> context = AgentPrompt.context(null, List.of(), frames, null);
        assertEquals(root.getPath(), context.get("workspace"));
        assertEquals("W84", context.get("site"));
        assertEquals("night1", context.get("session"));
        assertEquals(new File(frames, "detections_20261202_100000").getPath(), context.get("report"));
        assertFalse(context.toString(), context.toString().contains("30.1693"));
    }

    /** The installer keeps the jars in app/ with docs beside them; an archive keeps them in lib/ with docs and bin/ beside it. */
    @Test public void theInstallationIsFoundInBothLayouts() throws Exception {
        File installer = temporary.newFolder("installed");
        File app = new File(installer, "app");
        assertTrue(new File(app, "docs").mkdirs());
        for (String[] document : AgentPrompt.DOCUMENTS) {
            Files.writeString(new File(new File(app, "docs"), document[0]).toPath(), "");
        }
        File jar = new File(app, "spacepixels.jar");
        Files.writeString(jar.toPath(), "");
        Files.writeString(new File(installer, "spacepixels-cli.exe").toPath(), "");
        AgentPrompt.Installation found = AgentPrompt.Installation.at(jar);
        assertEquals(new File(installer, "spacepixels-cli.exe"), found.commandLine());
        assertEquals(new File(app, "docs"), found.docs());
        String installedPrompt = AgentPrompt.text(null, null, null, null, null, found);
        assertTrue(installedPrompt, installedPrompt.contains("- Command line: \""
                + new File(installer, "spacepixels-cli.exe").getAbsolutePath() + "\""));
        assertTrue(installedPrompt, installedPrompt.contains("  - CLI.md: \""
                + new File(new File(app, "docs"), "CLI.md").getAbsolutePath() + "\""));

        File archive = temporary.newFolder("archive");
        File lib = new File(archive, "lib");
        assertTrue(lib.mkdirs());
        assertTrue(new File(archive, "docs").mkdirs());
        assertTrue(new File(archive, "bin").mkdirs());
        File archiveJar = new File(lib, "spacepixels.jar");
        Files.writeString(archiveJar.toPath(), "");
        String script = File.separatorChar == '\\' ? "spacepixels-cli.bat" : "spacepixels-cli";
        Files.writeString(new File(new File(archive, "bin"), script).toPath(), "");
        AgentPrompt.Installation unpacked = AgentPrompt.Installation.at(archiveJar);
        assertEquals(new File(new File(archive, "bin"), script), unpacked.commandLine());
        assertEquals(new File(archive, "docs"), unpacked.docs());

        // A classes folder outside a SpacePixels project is no installation: the prompt then points to GitHub.
        AgentPrompt.Installation build = AgentPrompt.Installation.at(temporary.newFolder("classes"));
        assertNull(build.commandLine());
        assertNull(build.docs());
        String prompt = AgentPrompt.text(null, null, null, null, null, build);
        assertTrue(prompt, prompt.contains("https://github.com/ppissias/SpacePixels/blob/"));
        assertTrue(prompt, prompt.contains("https://github.com/ppissias/JTransient/blob/"));
    }

    /**
     * A development run inside a checkout reports the classes that run, the project folder, the built CLI under
     * build/install and the local documents (JTransient's ALGORITHM.md from the sibling checkout) by absolute path.
     */
    @Test public void aDevelopmentBuildFindsTheCliAndLocalDocumentsByAbsolutePath() throws Exception {
        File parent = temporary.newFolder("checkout");
        File project = new File(parent, "SpacePixels");
        assertTrue(project.mkdirs());
        for (String doc : List.of("CLI.md", "MANUAL.md", "API.md", "RELEASE_NOTES.md")) {
            Files.writeString(new File(project, doc).toPath(), "# " + doc, StandardCharsets.UTF_8);
        }
        File sibling = new File(parent, "JTransient");
        assertTrue(sibling.mkdirs());
        File algorithm = new File(sibling, "ALGORITHM.md");
        Files.writeString(algorithm.toPath(), "# ALGORITHM.md", StandardCharsets.UTF_8);
        File classes = new File(project, "build/classes/java/main");
        assertTrue(classes.mkdirs());
        String cliName = File.separatorChar == '\\' ? "spacepixels-cli.bat" : "spacepixels-cli";
        File cli = new File(project, "build/install/SpacePixels/bin/" + cliName);
        assertTrue(cli.getParentFile().mkdirs());
        Files.writeString(cli.toPath(), "", StandardCharsets.UTF_8);
        File wrapper = new File(project, File.separatorChar == '\\' ? "gradlew.bat" : "gradlew");
        Files.writeString(wrapper.toPath(), "", StandardCharsets.UTF_8);

        AgentPrompt.Installation found = AgentPrompt.Installation.at(classes);
        assertEquals(classes.getAbsoluteFile(), found.program());
        assertEquals(cli.getAbsoluteFile(), found.commandLine());
        assertEquals(project.getAbsoluteFile(), found.docs());
        assertTrue(found.development());
        assertEquals(new File(project, "CLI.md").getAbsoluteFile(), found.documentFiles().get("CLI.md"));
        assertEquals(algorithm.getAbsoluteFile(), found.documentFiles().get("ALGORITHM.md"));
        String prompt = AgentPrompt.text(null, null, null, null, null, found);
        assertTrue(prompt, prompt.contains("- Running SpacePixels: \"" + classes.getAbsolutePath()
                + "\" (development build of \"" + project.getAbsolutePath() + "\")."));
        assertTrue(prompt, prompt.contains("- Command line: \"" + cli.getAbsolutePath() + "\""));
        assertTrue(prompt, prompt.contains("  - CLI.md: \"" + new File(project, "CLI.md").getAbsolutePath() + "\""));
        assertTrue(prompt, prompt.contains("  - MANUAL.md: \"" + new File(project, "MANUAL.md").getAbsolutePath() + "\""));
        assertTrue(prompt, prompt.contains("  - ALGORITHM.md: \"" + algorithm.getAbsolutePath() + "\""));
    }

    /** A development build without a built launcher names the Gradle wrapper and project folder by absolute path. */
    @Test public void aDevelopmentBuildWithoutABuiltLauncherUsesTheGradleWrapper() throws Exception {
        File parent = temporary.newFolder("checkout_wrapper");
        File project = new File(parent, "SpacePixels");
        assertTrue(project.mkdirs());
        for (String doc : List.of("CLI.md", "MANUAL.md", "API.md", "RELEASE_NOTES.md")) {
            Files.writeString(new File(project, doc).toPath(), "# " + doc, StandardCharsets.UTF_8);
        }
        File classes = new File(project, "build/classes/java/main");
        assertTrue(classes.mkdirs());
        File wrapper = new File(project, File.separatorChar == '\\' ? "gradlew.bat" : "gradlew");
        Files.writeString(wrapper.toPath(), "", StandardCharsets.UTF_8);

        AgentPrompt.Installation found = AgentPrompt.Installation.at(classes);
        assertNull(found.commandLine());
        assertEquals(wrapper.getAbsoluteFile(), found.gradleWrapper());
        String prompt = AgentPrompt.text(null, null, null, null, null, found);
        assertTrue(prompt, prompt.contains("- Command line (development build): from \"" + project.getAbsolutePath()
                + "\", run \"" + wrapper.getAbsolutePath() + "\" -q spacepixelsCli -PcliArgs=\"<command> <options>\""));
        assertTrue(prompt, prompt.contains("  - CLI.md: \"" + new File(project, "CLI.md").getAbsolutePath() + "\""));
    }
}
