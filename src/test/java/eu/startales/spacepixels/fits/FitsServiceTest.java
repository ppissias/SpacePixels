package eu.startales.spacepixels.fits;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.session.ProcessingSession;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import io.github.ppissias.jplatesolve.astrometrydotnet.AstrometryDotNet;
import nom.tam.fits.*;
import nom.tam.image.compression.hdu.CompressedImageHDU;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;
import eu.startales.spacepixels.fits.FitsBatchService;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportInteraction;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.FitsPixelConverter;
import eu.startales.spacepixels.fits.FitsVisualizationRenderer;
import eu.startales.spacepixels.fits.StretchAlgorithm;
import eu.startales.spacepixels.platesolve.PlateSolveService;

public class FitsServiceTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    /** Both import modes return fresh metadata; only the session retains its own protected array. */
    @Test
    public void readyImportsReturnIndependentArraysAndTheSessionOwnsItsArray() throws Exception {
        File input = SyntheticDatasetFactory.createSolvedMono16FitsSequence(folder.getRoot().toPath(), "frames", 3).toFile();
        Interaction interaction = new Interaction();
        try (FitsImportService importer = new FitsImportService(input, interaction);
             FitsImportService strict = new FitsImportService(input, null)) {
            FitsFileInformation[] interactive = importer.readFiles();
            FitsFileInformation[] headless = strict.readFiles();
            assertEquals(3, interactive.length);
            FitsFileInformation[] reread = importer.readFiles();
            assertNotSame(interactive, reread);
            assertNotSame(interactive[0], reread[0]);
            for (int index = 0; index < interactive.length; index++) {
                assertEquals(headless[index].getFitsHeader(), interactive[index].getFitsHeader());
                assertEquals(headless[index].getFilePath(), interactive[index].getFilePath());
                assertEquals(headless[index].getObservationTimestamp(), interactive[index].getObservationTimestamp());
            }
            assertEquals(0, interaction.questions.size());
            ProcessingSession session = new ProcessingSession(new PlateSolveService(new AppConfig()), headless, null);
            FitsFileInformation first = headless[0];
            headless[0] = null;
            assertSame(first, session.getFiles()[0]);
            FitsFileInformation[] exposed = session.getFiles();
            exposed[0] = null;
            assertSame(first, session.getFiles()[0]);
            assertThrows(UnsupportedOperationException.class, () -> first.getFitsHeader().put("OBJECT", "shared"));
            java.util.Map<String, String> updatedHeader = new java.util.HashMap<>(first.getFitsHeader());
            updatedHeader.put("OBJECT", "shared");
            FitsFileInformation replaced = session.replaceFrameHeader(first, updatedHeader);
            assertSame(replaced, session.getFiles()[0]);
            assertEquals("shared", session.getFiles()[0].getFitsHeader().get("OBJECT"));
            assertNull("previous immutable metadata snapshot is unchanged", first.getFitsHeader().get("OBJECT"));
            assertNotEquals("the importer retains no metadata", "shared", strict.readFiles()[0].getFitsHeader().get("OBJECT"));
            assertTrue(session.hasPlateSolvedFrame());
            session.close();
            assertEquals(0, session.getFiles().length);
            assertFalse(session.hasPlateSolvedFrame());
        }
    }

    /**
     * The session releases its own metadata even when its solver cannot confirm its shutdown. The solver's client
     * factory supplies the failing client, as a first online solve would make one.
     */
    @Test
    public void sessionForgetsFramesWhenSolverCloseFails() throws Exception {
        File input = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "close-fails", 3).toFile();
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(input, null)) {
            files = importer.readFiles();
        }
        PlateSolveService solver = new PlateSolveService(new AppConfig(), key -> new FailingCloseClient());
        solver.astrometryNetClient("");
        ProcessingSession session = new ProcessingSession(solver, files, null);
        assertThrows(IllegalStateException.class, session::close);
        assertTrue(session.isClosed());
        assertEquals(0, session.getFiles().length);
        session.close();
    }

    /** Closing a session closes its solver's online client once, however often the session is closed. */
    @Test
    public void closingASessionClosesItsSolverOnce() throws Exception {
        File input = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "close-once", 3).toFile();
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(input, null)) {
            files = importer.readFiles();
        }
        CountingCloseClient client = new CountingCloseClient();
        PlateSolveService solver = new PlateSolveService(new AppConfig(), key -> client);
        solver.astrometryNetClient("");
        ProcessingSession session = new ProcessingSession(solver, files, null);
        assertSame(solver, session.getPlateSolveService());
        assertNotNull("the session owns the batch operations on its folder", session.getBatchService());
        session.close();
        session.close();
        assertEquals(1, client.closes);
    }

    /** Counts its closes; it releases the real client's resources each time. No network. */
    private static final class CountingCloseClient extends AstrometryDotNet {
        private int closes;

        /** Creates an unused anonymous client solely to count closes. */
        private CountingCloseClient() { super(""); }

        /** Frees the client and counts the call. */
        @Override public void close() {
            super.close();
            closes++;
        }
    }

    /** Releases the real client's resources, then simulates a solver that cannot confirm shutdown; no network. */
    private static final class FailingCloseClient extends AstrometryDotNet {
        /** Creates an unused anonymous client solely for the cleanup-failure path. */
        private FailingCloseClient() { super(""); }

        /** Frees the client before propagating the shutdown failure to the session. */
        @Override public void close() {
            super.close();
            throw new IllegalStateException("Cannot confirm solver shutdown.");
        }
    }

    /** Preparation asks the caller's interaction, never Swing, and publishes the converted frames in a prepared folder. */
    @Test
    public void preparationAsksTheInteractionAndPublishesThePreparedFolder() throws Exception {
        File input = folder.newFolder("facade-float");
        write(input, "float.fit", new float[][]{{0.1f, 0.2f}, {0.3f, 4}}, false);
        Interaction interaction = new Interaction();
        File converted = prepare(input, interaction);
        assertEquals(List.of("Format Conversion Required", "Extreme pixel values"), interaction.conversionQuestions());
        assertEquals(0, interaction.openProgress);
        assertTrue(converted.getName().startsWith("prepared_"));
        assertEquals(input, converted.getParentFile());
        try (FitsImportService importer = new FitsImportService(converted, null)) {
            assertEquals(1, importer.readFiles().length);
        }
    }

    /** FITS headers hold ASCII only, so frames with other letters in their file names convert under a name with {@code _}. */
    @Test
    public void framesWithOtherLettersInTheirNamesConvert() throws Exception {
        File input = folder.newFolder("letters");
        write(input, "Stra\u00dfe \u03a0\u03b5\u03c1_1.fit", new float[][]{{0.1f, 0.2f}, {0.3f, 4}}, false);
        File converted = prepare(input, new Interaction());
        try (Fits fits = new Fits(new File(converted, "frame_000001.fit"))) {
            assertEquals("Stra_e ____1.fit", FitsInput.getImageHDU(fits).getHeader().getStringValue("SPORIGIN"));
        }
    }

    /** Floating-point frames in ADU (sky of hundreds) convert like integer frames: no outlier question, values kept. */
    @Test
    public void floatingPointFramesInAduConvertWithoutAnOutlierQuestion() throws Exception {
        File input = folder.newFolder("float-adu");
        File original = write(input, "adu.fit", new float[][]{{240, 300.5f}, {310, 60_000}}, false);
        Interaction interaction = new Interaction();
        File converted = prepare(input, interaction);
        assertEquals(List.of("Format Conversion Required"), interaction.conversionQuestions());
        try (Fits source = new Fits(original); Fits result = new Fits(new File(converted, "frame_000001.fit"))) {
            float[][] sourcePixels = (float[][]) FitsInput.getImageHDU(source).getKernel();
            BasicHDU<?> after = FitsInput.getImageHDU(result);
            short[][] output = (short[][]) after.getKernel();
            assertEquals("one output level per ADU", 1, after.getHeader().getDoubleValue("SPPSCALE"), 0);
            assertTrue(after.getHeader().getBooleanValue("SPPFADU"));
            for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) {
                assertEquals(sourcePixels[y][x], output[y][x] + 32768.0, 0.5);
            }
        }
    }

    /** Default factories validate strictly and never ask how to convert an unsupported input. */
    @Test
    public void facadeWithoutInteractionRejectsFloatInputWithoutWritingDerivatives() throws Exception {
        File input = folder.newFolder("headless-float");
        write(input, "float.fit", new float[][]{{1, 2}, {3, 4}}, false);
        try (FitsImportService importer = new FitsImportService(input, null)) {
            Exception failure = assertThrows(nom.tam.fits.FitsException.class, importer::readFiles);
            assertTrue(failure.getMessage(), failure.getMessage().contains("BITPIX=-32"));
        }
        assertEquals(1, input.listFiles().length);
    }

    @Test
    public void negativeFloatConversionPreservesPixelsPaddingHeadersAndOutputNames() throws Exception {
        File input = folder.newFolder("negative");
        File original = write(input, "sample.fit", new float[][]{{0, -0.012f, 0.100f}, {0.045f, 0.300f, 0.800f}}, false);
        Interaction interaction = new Interaction();
        File prepared = prepare(input, interaction);
        assertTrue(prepared.getName().startsWith("prepared_"));
        assertTrue(interaction.questions.contains("Pixel Values Below Zero"));
        File converted = new File(prepared, "frame_000001.fit");
        try (Fits source = new Fits(original); Fits result = new Fits(converted)) {
            BasicHDU<?> before = FitsInput.getImageHDU(source);
            BasicHDU<?> after = FitsInput.getImageHDU(result);
            float[][] sourcePixels = (float[][]) before.getKernel();
            short[][] output = (short[][]) after.getKernel();
            double multiplier = after.getHeader().getDoubleValue("SPPSCALE");
            double pedestal = after.getHeader().getDoubleValue("SPPOFF");
            for (int y = 0; y < sourcePixels.length; y++) for (int x = 0; x < sourcePixels[y].length; x++) {
                if (y == 0 && x == 0) continue; // Registration fill remains physical zero.
                assertEquals(sourcePixels[y][x], (output[y][x] + 32768.0) / multiplier - pedestal, 0.51 / multiplier);
            }
            assertEquals(-sourcePixels[0][1] * 65535.0, after.getHeader().getDoubleValue("SPOFFSET"), 1e-6);
            assertEquals("target", after.getHeader().getStringValue("OBJECT"));
            assertEquals(20, after.getHeader().getDoubleValue("CRVAL2"), 0);
            assertEquals(32768, after.getHeader().getDoubleValue("BZERO"), 0);
            assertEquals(1, after.getHeader().getDoubleValue("BSCALE"), 0);
            assertEquals(0, ((short[][]) after.getKernel())[0][0] + 32768);
        }
        assertEquals(0, interaction.openProgress);
    }

    @Test
    public void signed16ConversionAndNegativeClippingKeepTheExistingPolicy() throws Exception {
        File input = folder.newFolder("signed");
        File original = write(input, "sample.fit", new short[][]{{0, -5, 100}, {3, 9, 20}}, false);
        Interaction interaction = new Interaction();
        interaction.negativeChoice = 1;
        File prepared = prepare(input, interaction);
        try (Fits source = new Fits(original); Fits result = new Fits(new File(prepared, "frame_000001.fit"))) {
            BasicHDU<?> before = FitsInput.getImageHDU(source);
            BasicHDU<?> after = FitsInput.getImageHDU(result);
            assertRows(FitsPixelConverter.standardizeTo16BitMono(before.getKernel(), before.getHeader(), 0),
                    (short[][]) after.getKernel());
            assertEquals(0, after.getHeader().getIntValue("SPOFFSET", 0));
        }
    }

    @Test
    public void decliningNegativeConversionDoesNotWriteDerivatives() throws Exception {
        File input = folder.newFolder("declined");
        write(input, "sample.fit", new float[][]{{0, -5, 100}, {3, 9, 20}}, false);
        Interaction interaction = new Interaction();
        interaction.negativeChoice = 2;
        assertFalse(eu.startales.spacepixels.preparation.SessionPreparation.prepare(input, interaction,
                eu.startales.spacepixels.preparation.SessionPreparation.Options.window(), null).prepared());
        assertEquals("nothing is written", 1, input.listFiles().length);
        assertEquals(0, interaction.openProgress);
    }

    @Test
    public void colorConversionProduces16BitMonochromeOnly() throws Exception {
        for (File input : new File[]{
                SyntheticDatasetFactory.createColor32FloatFitsSequence(folder.getRoot().toPath(), "color32", 2).toFile(),
                SyntheticDatasetFactory.createColor16FitsSequence(folder.getRoot().toPath(), "color16", 2).toFile()}) {
            Interaction interaction = new Interaction();
            File prepared = prepare(input, interaction);
            assertTrue(prepared.getName().startsWith("prepared_"));
            assertFalse("no dual 16-bit colour copy is written", new File(input, "_16bit_color").exists());
            java.util.Map<String, String> outputs = outputsBySource(prepared);
            for (File original : FitsInput.list(input)) {
                try (Fits source = new Fits(original);
                     Fits mono = new Fits(new File(prepared, outputs.get(original.getName())))) {
                    BasicHDU<?> image = FitsInput.getImageHDU(source);
                    short[][][] expectedColor = FitsPixelConverter.standardizeTo16BitColor(image.getKernel(), image.getHeader(), 0);
                    short[][] colorMean = FitsPixelConverter.extractLuminance(expectedColor);
                    short[][] monoPixels = (short[][]) FitsInput.getImageHDU(mono).getKernel();
                    for (int y = 0; y < colorMean.length; y++) for (int x = 0; x < colorMean[y].length; x++)
                        assertEquals(colorMean[y][x], monoPixels[y][x], 1); // Mono averages physical samples before quantization.
                }
            }
        }
        // Declining 16-bit colour conversion refuses import without loading colour frames or writing derivatives.
        File declined = SyntheticDatasetFactory.createColor16FitsSequence(folder.getRoot().toPath(), "color16-declined", 2).toFile();
        Interaction decline = new Interaction();
        decline.confirmAnswer = 1;
        assertFalse(eu.startales.spacepixels.preparation.SessionPreparation.prepare(declined, decline,
                eu.startales.spacepixels.preparation.SessionPreparation.Options.window(), null).prepared());
        assertEquals(0, declined.listFiles(File::isDirectory).length);
        assertEquals(List.of("Format Conversion Required"), decline.conversionQuestions());
    }

    @Test
    public void compressedUnsigned16InputsKeepTheirPixelsAndRedirectToUncompressedFolder() throws Exception {
        File input = folder.newFolder("compressed");
        short[][] pixels = {{-32768, -100, 200}, {100, 300, 1500}};
        ImageHDU image = (ImageHDU) Fits.makeHDU(pixels);
        image.getHeader().addValue("BZERO", 32768, null);
        image.getHeader().addValue("BSCALE", 1, null);
        CompressedImageHDU compressed = CompressedImageHDU.fromImageHDU(image);
        compressed.setCompressAlgorithm("RICE_1");
        compressed.compress();
        try (Fits output = new Fits()) {
            output.addHDU(compressed);
            output.write(new File(input, "sample.fit.fz"));
        }
        File prepared = prepare(input, new Interaction());
        assertTrue(prepared.getName().startsWith("prepared_"));
        try (Fits converted = new Fits(new File(prepared, "frame_000001.fit"))) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(converted);
            assertRows(pixels, (short[][]) hdu.getKernel());
            assertEquals("sample.fit.fz", hdu.getHeader().getStringValue("SPORIGIN"));
        }
        try (FitsImportService importer = new FitsImportService(prepared, null)) {
            assertEquals(1, importer.readFiles().length);
        }
    }

    @Test
    public void batchStretchWritesStretchedCopiesWithoutModifyingOriginals() throws Exception {
        File input = SyntheticDatasetFactory.createMono16FitsSequence(folder.getRoot().toPath(), "batch", 2).toFile();
        File original = FitsInput.list(input)[0];
        byte[] untouched = Files.readAllBytes(original.toPath());
        FitsBatchService batch = new FitsBatchService(input, new FitsVisualizationRenderer());
        batch.batchStretch(10, 2, StretchAlgorithm.ASINH, null);
        String stem = original.getName().replace(".fit", "");
        try (Fits source = new Fits(original);
             Fits stretched = new Fits(new File(input, "_stretched/" + stem + "_stretch.fit"))) {
            BasicHDU<?> image = FitsInput.getImageHDU(source);
            try (Fits expectedFits = FitsPixelConverter.createFitsFromData(image.getKernel(), image.getHeader())) {
                new FitsVisualizationRenderer().stretchFitsImage(expectedFits, 10, 2, StretchAlgorithm.ASINH);
                assertRows((short[][]) FitsInput.getImageHDU(expectedFits).getKernel(),
                        (short[][]) FitsInput.getImageHDU(stretched).getKernel());
            }
        }
        assertArrayEquals(untouched, Files.readAllBytes(original.toPath()));
    }

    /** Prepares {@code input} as the window does and returns the folder of its frames. */
    private static File prepare(File input, Interaction interaction) throws Exception {
        var result = eu.startales.spacepixels.preparation.SessionPreparation.prepare(input, interaction,
                eu.startales.spacepixels.preparation.SessionPreparation.Options.window(), null);
        assertTrue(result.declined(), result.prepared());
        return result.folder();
    }

    /** A prepared folder's frame names by original file name, from its preparation.json. */
    private static java.util.Map<String, String> outputsBySource(File prepared) throws Exception {
        java.util.Map<String, String> outputs = new java.util.HashMap<>();
        var root = com.google.gson.JsonParser.parseString(Files.readString(new File(prepared, "preparation.json").toPath())).getAsJsonObject();
        for (var frame : root.getAsJsonArray("frames")) {
            outputs.put(frame.getAsJsonObject().get("source").getAsString(), frame.getAsJsonObject().get("output").getAsString());
        }
        return outputs;
    }

    private static File write(File directory, String name, Object pixels, boolean unsigned) throws Exception {
        File file = new File(directory, name);
        try (Fits fits = new Fits()) {
            BasicHDU<?> image = Fits.makeHDU(pixels);
            Header header = image.getHeader();
            if (unsigned) {
                header.addValue("BZERO", 32768, null);
                header.addValue("BSCALE", 1, null);
            }
            header.addValue("OBJECT", "target", null);
            header.addValue("CRVAL2", 20, null);
            fits.addHDU(image);
            fits.write(file);
        }
        return file;
    }

    private static void assertRows(short[][] expected, short[][] actual) {
        assertEquals(expected.length, actual.length);
        for (int row = 0; row < expected.length; row++) assertArrayEquals(expected[row], actual[row]);
    }

    private static class Interaction implements FitsImportInteraction {
        private final List<String> questions = new ArrayList<>();
        private int confirmAnswer = YES;
        private int negativeChoice;
        private int openProgress;
        @Override public int confirm(String message, String title) { questions.add(title); return confirmAnswer; }
        @Override public int choose(String message, String title, String[] options) {
            questions.add(title);
            if (title.equals("Dataset Quality Warning")) return java.util.Arrays.asList(options).indexOf("Proceed Anyway");
            if (title.equals("Alignment Not Checked")) return 0;
            return negativeChoice;
        }
        /** The questions about converting, without the import's quality and alignment checks. */
        List<String> conversionQuestions() {
            return questions.stream().filter(t -> !t.equals("Dataset Quality Warning") && !t.equals("Alignment Not Checked")).toList();
        }
        @Override public void error(String message, String title) { throw new AssertionError(title + ": " + message); }
        @Override public Progress progress(String title) {
            openProgress++;
            return new Progress() {
                @Override public void onProgressUpdate(int percent, String message) {}
                @Override public void close() { openProgress--; }
            };
        }
    }
}
