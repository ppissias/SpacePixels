package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import io.github.ppissias.jtransient.config.DetectionConfig;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BatchDetectionCliTest {

    private static final int FRAME_COUNT = 5;

    /** The CLI records the default quality warning and still publishes the explicitly permitted run. */
    @Test public void suspiciousFramesProduceACommandOutputWarning() throws Exception {
        Path root = Files.createTempDirectory("spacepixels-cli-quality-warning");
        Path frames = SyntheticDatasetFactory.createUncalibratedMono16FitsSequence(root, "spikes", FRAME_COUNT, 50);
        Path profile = SyntheticDatasetFactory.writeDetectionProfile(root, "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());
        ExecutionResult result = executeCli(frames, profile);
        assertEquals(result.stderr, 0, result.exitCode);
        assertTrue(result.stdout, result.stdout.contains("Warning: Uncalibrated hot-pixel density"));
        assertTrue(result.stdout, result.stdout.contains("Report file:"));
    }

    @Test
    public void executeReturnsZeroForReadyMono16Sequence() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-mono16");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono16FitsSequence(tempRoot, "mono16", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(
                tempRoot,
                "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile);

        assertEquals(result.stderr, 0, result.exitCode);
        assertTrue(result.stdout, result.stdout.startsWith("Report file:"));
        assertEquals(result.stdout, 1, result.stdout.trim().split("\\R").length);
    }

    /** --report none --json: no report, a JSON summary with each stage's outcome. */
    @Test
    public void reportNoneWithJsonSummary() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-none");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono16FitsSequence(tempRoot, "mono16", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(tempRoot, "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile, "--report", "none", "--json");

        assertEquals(result.stderr, 0, result.exitCode);
        var json = com.google.gson.JsonParser.parseString(result.stdout.trim()).getAsJsonObject();
        assertEquals("none", json.get("report").getAsString());
        assertTrue(json.get("reportFile").isJsonNull());
        var stages = json.getAsJsonArray("stages");
        assertEquals(6, stages.size());
        assertEquals("report", stages.get(5).getAsJsonObject().get("stage").getAsString());
        assertEquals("skipped", stages.get(5).getAsJsonObject().get("status").getAsString());
        assertEquals(0, sequenceDirectory.toFile().listFiles(f -> f.getName().startsWith("detections_")).length);
    }

    /** Strict by default; --input-preparation convert converts a float folder and detects on the copy. */
    @Test
    public void convertOptionPreparesAFloatFolder() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-convert");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono32FloatFitsSequence(tempRoot, "float32mono", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(tempRoot, "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile, "--input-preparation", "convert",
                "--outliers", "clip", "--report", "data", "--json");

        assertEquals(result.stderr, 0, result.exitCode);
        var json = com.google.gson.JsonParser.parseString(result.stdout.trim()).getAsJsonObject();
        assertTrue(json.get("inputWasPrepared").getAsBoolean());
        assertTrue(json.get("reportFile").getAsString().endsWith("report-data.json"));
    }

    /** A wrong option or value is refused before any work, with exit code 2. */
    @Test
    public void unknownOptionsAndValuesAreRefused() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-refuse");
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(tempRoot, "profile.json", new DetectionConfig());
        assertEquals(2, executeCli(tempRoot, configFile, "--reprot", "none").exitCode);
        assertEquals(2, executeCli(tempRoot, configFile, "--report", "pdf").exitCode);
        assertEquals(2, executeCli(tempRoot, configFile, "--outliers", "drop").exitCode);
        assertEquals(2, executeCli(tempRoot, configFile, "--report", "html", "--data-only").exitCode);
    }

    @Test
    public void executeReturnsOneForUnsupportedFloatFitsInStrictMode() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-float32");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono32FloatFitsSequence(tempRoot, "float32mono", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(
                tempRoot,
                "profile.json",
                new DetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile);

        assertEquals(1, result.exitCode);
        assertTrue(result.stderr.contains("Expected uncompressed 16-bit monochrome FITS files."));
        assertTrue(result.stderr, !result.stderr.contains("\tat "));
    }

    @Test
    public void executeAcceptsMaxCategoryItemsArgument() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-max-items");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono16FitsSequence(tempRoot, "mono16", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(
                tempRoot,
                "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile, "--max-category-items", "10");

        assertEquals(result.stderr, 0, result.exitCode);
        assertTrue(result.stdout, result.stdout.startsWith("Report file:"));
    }

    /** With --data-only the run folder holds only the data file and the profile, and the command prints the data file. */
    @Test
    public void dataOnlyWritesOnlyTheDataFiles() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-data-only");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono16FitsSequence(tempRoot, "mono16", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(
                tempRoot,
                "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile, "--data-only");

        assertEquals(result.stderr, 0, result.exitCode);
        assertTrue(result.stdout, result.stdout.startsWith("Report data:"));
        Path data = Path.of(result.stdout.substring("Report data:".length()).trim());
        assertEquals("report-data.json", data.getFileName().toString());
        try (var entries = Files.list(data.getParent())) {
            assertEquals(java.util.Set.of("report-data.json", "detection_config.json"),
                    entries.map(p -> p.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
        }
    }

    @Test
    public void executeRejectsInvalidMaxCategoryItems() throws Exception {
        Path tempRoot = Files.createTempDirectory("spacepixels-cli-invalid-items");
        Path sequenceDirectory = SyntheticDatasetFactory.createMono16FitsSequence(tempRoot, "mono16", FRAME_COUNT);
        Path configFile = SyntheticDatasetFactory.writeDetectionProfile(
                tempRoot,
                "profile.json",
                SyntheticDatasetFactory.createSyntheticDetectionConfig());

        ExecutionResult result = executeCli(sequenceDirectory, configFile, "--max-category-items", "-1");
        assertEquals(2, result.exitCode);
        assertTrue(result.stderr, result.stderr.contains("Argument error: --max-category-items must be 0 or more"));

        ExecutionResult resultAlpha = executeCli(sequenceDirectory, configFile, "--max-category-items=abc");
        assertEquals(2, resultAlpha.exitCode);
        assertTrue(resultAlpha.stderr, resultAlpha.stderr.contains("Argument error: --max-category-items is a whole number, not abc"));
    }

    private static ExecutionResult executeCli(Path inputDirectory, Path configFile, String... extraArgs) throws Exception {
        ByteArrayOutputStream stdoutBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream stderrBytes = new ByteArrayOutputStream();
        PrintStream stdout = new PrintStream(stdoutBytes, true, StandardCharsets.UTF_8.name());
        PrintStream stderr = new PrintStream(stderrBytes, true, StandardCharsets.UTF_8.name());

        Path tempUserHome = Files.createTempDirectory("spacepixels-cli-home");
        String originalUserHome = System.getProperty("user.home");
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        try {
            System.setProperty("user.home", tempUserHome.toString());
            // Everything the run prints, the engine included, counts as the command's output.
            System.setOut(stdout);
            System.setErr(stderr);
            java.util.List<String> argsList = new java.util.ArrayList<>();
            argsList.add(inputDirectory.toString());
            argsList.add(configFile.toString());
            if (extraArgs != null) {
                argsList.addAll(java.util.Arrays.asList(extraArgs));
            }
            int exitCode = BatchDetectionCli.execute(
                    argsList.toArray(new String[0]),
                    stdout,
                    stderr);
            return new ExecutionResult(
                    exitCode,
                    stdoutBytes.toString(StandardCharsets.UTF_8.name()),
                    stderrBytes.toString(StandardCharsets.UTF_8.name()));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            if (originalUserHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", originalUserHome);
            }
        }
    }

    private static final class ExecutionResult {
        private final int exitCode;
        private final String stdout;
        private final String stderr;

        private ExecutionResult(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }
}
