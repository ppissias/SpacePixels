package eu.startales.spacepixels.preparation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportInteraction;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.*;

/**
 * The one preparation behind the window's import and the command line's prepare: the folders it writes, what it
 * publishes into {@code prepared_<timestamp>}, and which working folders it may remove.
 */
public class SessionPreparationTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    /** Converted frames go to a prepared folder directly in the source; the emptied conversion folder is removed. */
    @Test public void convertedFramesArePublishedDirectlyInTheSourceFolder() throws Exception {
        File source = SyntheticDatasetFactory.createMono32FloatFitsSequence(temporary.getRoot().toPath(), "night", 4).toFile();
        Map<String, byte[]> originals = bytes(source);
        Answers answers = new Answers();
        SessionPreparation.Result result = SessionPreparation.prepare(source, answers, SessionPreparation.Options.window(), null);

        assertTrue(result.declined(), result.prepared());
        assertTrue(result.published());
        assertEquals(source, result.folder().getParentFile());
        assertTrue(result.folder().getName().startsWith(PreparedFolders.PREFIX));
        assertEquals(List.of("Format Conversion Required"), answers.conversionQuestions());
        assertEquals("nothing is left to remove", List.of(), result.intermediates());
        assertEquals("only the prepared folder was added", 1, source.listFiles(File::isDirectory).length);
        assertSameBytes(originals, bytes(source));

        assertEquals(4, PreparedFolders.frames(result.folder()).length);
        assertEquals(4, result.files().length);
        assertEquals(new File(result.folder(), "frame_000001.fit").getAbsolutePath(), result.files()[0].getFilePath());
        JsonObject manifest = manifest(result.folder());
        assertEquals("COMPLETED", manifest.get("outcome").getAsString());
        assertFalse(manifest.get("aligned").getAsBoolean());
        assertEquals(4, manifest.getAsJsonArray("frames").size());
        assertEquals("frame_000001.fit", manifest.getAsJsonArray("frames").get(0).getAsJsonObject().get("output").getAsString());
        assertEquals("the command line finds the same folder", result.folder(), PreparedFolders.latest(source));
    }

    /** Ready, aligned frames are used where they are: no folder is written. */
    @Test public void readyFramesAreUsedInPlace() throws Exception {
        File source = SyntheticDatasetFactory.createSolvedMono16FitsSequence(temporary.getRoot().toPath(), "ready", 3).toFile();
        SessionPreparation.Result result = SessionPreparation.prepare(source, new Answers(), SessionPreparation.Options.window(), null);
        assertEquals(source, result.folder());
        assertFalse(result.published());
        assertEquals(0, source.listFiles(File::isDirectory).length);
    }

    /** Opening a source folder prepared before offers its prepared folder; the folder itself resolves to its source. */
    @Test public void aPreparedSourceOffersItsPreparedFolder() throws Exception {
        File source = SyntheticDatasetFactory.createMono32FloatFitsSequence(temporary.getRoot().toPath(), "again", 3).toFile();
        File first = SessionPreparation.prepare(source, new Answers(), SessionPreparation.Options.window(), null).folder();
        assertEquals(source, SessionPreparation.sourceOf(first));

        Answers open = new Answers();
        SessionPreparation.Result reopened = SessionPreparation.prepare(source, open, SessionPreparation.Options.window(), null);
        assertEquals(first, reopened.folder());
        assertTrue(open.questions.contains("Already Prepared"));
        assertFalse(open.questions.contains("Format Conversion Required"));

        Answers cancel = new Answers();
        cancel.alreadyPrepared = 2;
        assertFalse(SessionPreparation.prepare(source, cancel, SessionPreparation.Options.window(), null).prepared());
        assertEquals(1, source.listFiles(File::isDirectory).length);
    }

    /**
     * Frames that are not aligned are aligned by the command line: the Siril run folder is written into the source,
     * its frames, manifest and log are published, and the run folder is left for removal.
     */
    @Test public void alignedFramesArePublishedWithTheRunsManifestAndLog() throws Exception {
        File source = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(temporary.getRoot().toPath(), "aligned", 3, 4, 0).toFile();
        Answers answers = new Answers();
        answers.align = true;
        SessionPreparation.Result result = SessionPreparation.prepare(source, answers, SessionPreparation.Options.commandLine(false), null);

        assertTrue(result.declined(), result.prepared());
        assertEquals(source.toPath(), answers.alignmentParent);
        assertEquals(source, result.folder().getParentFile());
        assertTrue(new File(result.folder(), "preparation.log").isFile());
        assertEquals("siril", manifest(result.folder()).get("engine").getAsString());
        assertEquals(3, PreparedFolders.frames(result.folder()).length);
        List<String> left = result.intermediates().stream().map(File::getName).sorted().toList();
        assertEquals(1, left.size());
        assertTrue(left.toString(), left.get(0).startsWith(SessionPreparation.SIRIL_RUN_PREFIX));
        assertTrue(result.alignment(), result.alignment().contains("not aligned") && result.alignment().contains("aligned with Siril"));

        assertEquals(1, SessionPreparation.removeIntermediates(result.source(), result.intermediates(), result.existingFolders(), result.folder()));
        assertEquals(List.of(result.folder()), Arrays.asList(source.listFiles(File::isDirectory)));
    }

    /** Keeping the working folders copies the final frames, so the folders stay complete. */
    @Test public void keepingIntermediatesCopiesTheFinalFrames() throws Exception {
        File source = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(temporary.getRoot().toPath(), "kept", 3, 4, 0).toFile();
        Answers answers = new Answers();
        answers.align = true;
        SessionPreparation.Result result = SessionPreparation.prepare(source, answers, SessionPreparation.Options.commandLine(true), null);
        File run = result.intermediates().stream().filter(f -> f.getName().startsWith(SessionPreparation.SIRIL_RUN_PREFIX)).findFirst().orElseThrow();
        assertEquals(3, PreparedFolders.frames(new File(run, "aligned")).length);
        assertTrue(new File(run, "preparation.json").isFile());
        assertEquals(3, PreparedFolders.frames(result.folder()).length);
    }

    /** Aligned frames need no Siril, even on the command line; without it, SpacePixels aligns frames that need it. */
    @Test public void onlyFramesThatNeedAligningNeedSiril() throws Exception {
        File aligned = SyntheticDatasetFactory.createMono32FloatFitsSequence(temporary.getRoot().toPath(), "fine", 3).toFile();
        Answers noSiril = new Answers();
        SessionPreparation.Result result = SessionPreparation.prepare(aligned, noSiril, SessionPreparation.Options.commandLine(false), null);
        assertTrue(result.declined(), result.prepared());
        assertFalse("not aligned again", noSiril.aligned);
        assertTrue(result.alignment(), result.alignment().startsWith("Frames aligned"));

        File shifted = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(temporary.getRoot().toPath(), "shifted", 3, 4, 0).toFile();
        SessionPreparation.Result own = SessionPreparation.prepare(shifted, new Answers(), SessionPreparation.Options.commandLine(false), null);
        assertTrue(own.declined(), own.prepared());
        assertTrue(own.alignment(), own.alignment().contains("aligned with SpacePixels"));
        assertEquals("SPACEPIXELS", manifest(own.folder()).get("engine").getAsString());
        assertEquals(3, manifest(own.folder()).getAsJsonArray("frames").size());
        assertEquals(List.of(), own.intermediates().stream().filter(File::isDirectory)
                .filter(f -> !f.getName().startsWith(SessionPreparation.SIRIL_RUN_PREFIX)).toList());
    }

    /** Aligned, ready frames are used in place and recorded, so the command line finds them as prepared. */
    @Test public void framesUsedInPlaceAreFoundAsPrepared() throws Exception {
        File source = SyntheticDatasetFactory.createMono16FitsSequence(temporary.getRoot().toPath(), "inplace", 3).toFile();
        SessionPreparation.Result result = SessionPreparation.prepare(source, new Answers(), SessionPreparation.Options.commandLine(false), null);
        assertEquals(source, result.folder());
        assertFalse(result.published());
        JsonObject manifest = manifest(source);
        assertTrue(manifest.get("inPlace").getAsBoolean());
        assertTrue(manifest.get("alignment").getAsString().startsWith("Frames aligned"));
        assertEquals(source, PreparedFolders.latest(source));
        assertEquals(3, PreparedFolders.frames(source).length);
    }

    /** Removal never touches the source, a folder outside it, a folder there before, the kept folder or its parents. */
    @Test public void removalOnlyTouchesThisRunsWorkingFolders() throws Exception {
        File source = temporary.newFolder("source");
        File before = folder(source, "_exposure_60s");
        Set<Path> existing = SessionPreparation.directSubfolders(source);
        File outside = temporary.newFolder("outside");
        File work = folder(source, "_spacepixels_prepared_mono16_1");
        File holder = folder(source, "spacepixels_prepared_2");
        File kept = folder(holder, "aligned");
        int removed = SessionPreparation.removeIntermediates(source, List.of(source, outside, before, holder, work), existing, kept);
        assertEquals(1, removed);
        assertFalse(work.exists());
        assertTrue(source.isDirectory() && outside.isDirectory() && before.isDirectory() && kept.isDirectory());
    }

    /** A declined conversion writes nothing. */
    @Test public void aDeclinedConversionWritesNothing() throws Exception {
        File source = SyntheticDatasetFactory.createMono32FloatFitsSequence(temporary.getRoot().toPath(), "declined", 3).toFile();
        Answers answers = new Answers();
        answers.convert = 1;
        SessionPreparation.Result result = SessionPreparation.prepare(source, answers, SessionPreparation.Options.window(), null);
        assertFalse(result.prepared());
        assertNotNull(result.declined());
        assertEquals(0, source.listFiles(File::isDirectory).length);
    }

    private static File folder(File parent, String name) throws Exception {
        File folder = new File(parent, name);
        assertTrue(folder.mkdirs());
        Files.writeString(new File(folder, "file.fit").toPath(), "x");
        return folder;
    }

    private static JsonObject manifest(File prepared) throws Exception {
        return JsonParser.parseString(Files.readString(new File(prepared, PreparedFolders.MANIFEST).toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void assertSameBytes(Map<String, byte[]> expected, Map<String, byte[]> actual) {
        assertEquals(expected.keySet(), actual.keySet());
        for (String name : expected.keySet()) assertArrayEquals(name, expected.get(name), actual.get(name));
    }

    private static Map<String, byte[]> bytes(File folder) throws Exception {
        Map<String, byte[]> contents = new TreeMap<>();
        for (File file : FitsInput.list(folder)) contents.put(file.getName(), Files.readAllBytes(file.toPath()));
        return contents;
    }

    /** Answers as the tests ask; with {@code align}, "aligns" by writing a Siril-like run folder from the frames. */
    private static final class Answers implements FitsImportInteraction {
        final List<String> questions = new ArrayList<>();
        int convert = YES;
        int alreadyPrepared = 0;
        boolean align;
        boolean aligned;
        Path alignmentParent;

        @Override public int confirm(String message, String title) { questions.add(title); return convert; }

        @Override public int choose(String message, String title, String[] options) {
            questions.add(title);
            if (title.equals("Already Prepared")) return alreadyPrepared;
            if (title.equals("Dataset Quality Warning")) return Arrays.asList(options).indexOf("Proceed Anyway");
            return 0;
        }

        @Override public void error(String message, String title) { throw new AssertionError(title + ": " + message); }

        @Override public Progress progress(String title) {
            return new Progress() {
                @Override public void onProgressUpdate(int percent, String message) { }
                @Override public void close() { }
            };
        }

        @Override public boolean canAlignFrames(FitsFileInformation[] frames) { return align && !aligned; }

        @Override public File alignFrames(FitsFileInformation[] frames, Path outputParent) throws Exception {
            aligned = true;
            alignmentParent = outputParent;
            Path run = outputParent.resolve(SessionPreparation.SIRIL_RUN_PREFIX + "20261204_000000");
            Path aligned = Files.createDirectories(run.resolve("aligned"));
            for (int i = 0; i < frames.length; i++) {
                Files.copy(Path.of(frames[i].getFilePath()), aligned.resolve(String.format("frame_%06d.fit", i + 1)));
            }
            Files.writeString(run.resolve(PreparedFolders.MANIFEST), "{\"outcome\":\"COMPLETED\",\"engine\":\"siril\",\"frames\":[]}");
            Files.writeString(run.resolve("preparation.log"), "siril log");
            Files.writeString(Files.createDirectories(run.resolve("converted")).resolve("light_00001.fit"), "Siril's working copy");
            return aligned.toFile();
        }

        List<String> conversionQuestions() {
            return questions.stream().filter(t -> !t.equals("Dataset Quality Warning") && !t.equals("Alignment Not Checked")).toList();
        }
    }
}
