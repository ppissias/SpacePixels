package eu.startales.spacepixels.fits;

import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import eu.startales.spacepixels.preparation.SessionPreparation;
import java.io.File;
import static org.junit.Assert.*;

/**
 * The window's preparation checks every frame's alignment and asks only when frames are not aligned or could not be
 * checked; the import names raw colour exposures first.
 */
public class ImportAlignmentOfferTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** The window's preparation of {@code source} with these answers. */
    private static SessionPreparation.Result prepare(java.nio.file.Path source, Answer answer) throws Exception {
        return SessionPreparation.prepare(source.toFile(), answer, SessionPreparation.Options.window(), null);
    }

    /** Frames off by 4 px are not aligned: Align with Siril is offered, gets every frame and its result is imported. */
    @Test public void acceptedAlignmentIsImported() throws Exception {
        var source = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(temporary.getRoot().toPath(), "shift", 3, 4, 0);
        Answer answer = new Answer(true, 0);
        SessionPreparation.Result result = prepare(source, answer);
        assertEquals("Frames Not Aligned", answer.title);
        assertTrue(answer.offered);
        assertEquals(3, answer.alignedFrames);
        assertTrue(result.declined(), result.prepared());
        assertTrue(result.folder().getName().startsWith("prepared_"));
        assertTrue(result.alignment(), result.alignment().contains("aligned with Siril"));
    }

    /** Without Siril the question offers importing as is or cancelling; cancelling never aligns. */
    @Test public void unavailableAlignmentOffersImportAsIsOrCancel() throws Exception {
        var source = SyntheticDatasetFactory.createMisalignedMono16FitsSequence(temporary.getRoot().toPath(), "shift", 3, 4, 0);
        Answer cancel = new Answer(false, 1);
        assertFalse(prepare(source, cancel).prepared());
        assertFalse(cancel.offered);
        assertEquals(0, cancel.alignedFrames);
        Answer asIs = new Answer(false, 0);
        assertEquals(3, prepare(source, asIs).files().length);
    }

    /** Aligned frames are not asked about. */
    @Test public void cleanInputDoesNotOfferAlignment() throws Exception {
        var source = SyntheticDatasetFactory.createMono16FitsSequence(temporary.getRoot().toPath(), "clean", 3);
        Answer answer = new Answer(true, 0);
        SessionPreparation.Result result = prepare(source, answer);
        assertEquals(3, result.files().length);
        assertNull(answer.title);
        assertEquals(0, answer.alignedFrames);
        assertTrue(result.alignment(), result.alignment().startsWith("Frames aligned"));
    }

    /** Alignment that could not be checked is asked about (never a silent "aligned"). */
    @Test public void uncheckedAlignmentIsAsked() throws Exception {
        var source = SyntheticDatasetFactory.createUnmatchedStarsMono16FitsSequence(temporary.getRoot().toPath(), "unmatched", 3);
        Answer align = new Answer(true, 0);
        prepare(source, align);
        assertEquals("Alignment Not Checked", align.title);
        assertEquals(3, align.alignedFrames);
        Answer asIs = new Answer(true, 1);
        assertEquals(3, prepare(source, asIs).files().length);
        assertEquals(0, asIs.alignedFrames);
    }

    /** Raw colour exposures are named before anything else; only an explicit choice imports them as monochrome. */
    @Test public void rawColourExposuresAreNamedBeforeImport() throws Exception {
        var source = SyntheticDatasetFactory.createRawColourFitsSequence(temporary.getRoot().toPath(), "raw", 3, java.util.Map.of());
        for (var choice : new FitsImportInteraction.RawColourChoice[]{FitsImportInteraction.RawColourChoice.PREPARE,
                FitsImportInteraction.RawColourChoice.CANCEL}) {
            Answer answer = new Answer(true, 1);
            answer.rawColourChoice = choice;
            try (var importer = new FitsImportService(source.toFile(), answer)) {
                assertEquals(0, importer.readFiles().length);
                assertEquals("GRBG", answer.rawColourAsked);
            }
        }
        Answer anyway = new Answer(true, 1);
        anyway.rawColourChoice = FitsImportInteraction.RawColourChoice.IMPORT_AS_MONOCHROME;
        try (var importer = new FitsImportService(source.toFile(), anyway)) {
            assertEquals(3, importer.readFiles().length);
        }
        var mono = SyntheticDatasetFactory.createMono16FitsSequence(temporary.getRoot().toPath(), "mono", 3);
        Answer monochrome = new Answer(true, 1);
        try (var importer = new FitsImportService(mono.toFile(), monochrome)) {
            assertEquals(3, importer.readFiles().length);
            assertNull("Monochrome frames are not asked about", monochrome.rawColourAsked);
        }
    }

    /** The strict import leaves raw colour to the API's refusal and the window's question; the default adapter cancels. */
    @Test public void adaptersWithoutPreparationCancelRawColour() throws Exception {
        var source = SyntheticDatasetFactory.createRawColourFitsSequence(temporary.getRoot().toPath(), "raw-default", 3, java.util.Map.of());
        FitsImportInteraction plain = new FitsImportInteraction() {
            @Override public int confirm(String message, String title) { return 1; }
            @Override public int choose(String message, String title, String[] options) { return 1; }
            @Override public void error(String message, String title) { fail(message); }
            @Override public Progress progress(String title) { throw new AssertionError(title); }
        };
        try (var importer = new FitsImportService(source.toFile(), plain)) {
            assertEquals(0, importer.readFiles().length);
        }
    }

    /** Deterministic interaction records the production options while avoiding external processes or Swing. */
    private final class Answer implements FitsImportInteraction {
        private final boolean available;
        private final int choice;
        private boolean offered;
        private int alignedFrames;
        private String rawColourAsked;
        private String title;
        private RawColourChoice rawColourChoice = RawColourChoice.CANCEL;
        /** Captures capability and the chosen option. */
        Answer(boolean available, int choice) { this.available = available; this.choice = choice; }
        @Override public boolean canAlignFrames(FitsFileInformation[] frames) { return available; }
        @Override public RawColourChoice rawColour(BayerMosaic mosaic, File folder) {
            rawColourAsked = mosaic.pattern();
            return rawColourChoice;
        }
        /** "Aligns" by copying the frames into a Siril-like run folder in {@code outputParent}. */
        @Override public File alignFrames(FitsFileInformation[] frames, java.nio.file.Path outputParent) throws Exception {
            alignedFrames = frames.length;
            java.nio.file.Path run = outputParent.resolve("spacepixels_prepared_20261204_000000");
            java.nio.file.Path aligned = java.nio.file.Files.createDirectories(run.resolve("aligned"));
            for (int i = 0; i < frames.length; i++) {
                java.nio.file.Files.copy(java.nio.file.Path.of(frames[i].getFilePath()), aligned.resolve(String.format("frame_%06d.fit", i + 1)),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            java.nio.file.Files.writeString(run.resolve("preparation.json"), "{\"outcome\":\"COMPLETED\",\"frames\":[]}");
            return aligned.toFile();
        }
        @Override public int choose(String message, String title, String[] options) {
            if (title.equals("Dataset Quality Warning")) return java.util.Arrays.asList(options).indexOf("Proceed Anyway");
            offered = java.util.Arrays.asList(options).contains("Align with Siril");
            this.title = title;
            return choice;
        }
        @Override public int confirm(String message, String title) { return 1; }
        @Override public void error(String message, String title) { fail(message); }
        @Override public Progress progress(String title) { throw new AssertionError(title); }
    }
}
