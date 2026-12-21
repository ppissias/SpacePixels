package eu.startales.spacepixels.preparation;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.FitsPixelConverter;
import eu.startales.spacepixels.fits.FitsPreparation;
import eu.startales.spacepixels.fits.ImageScaling;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.StagedFile;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Plans one sequence transform and writes metadata/provenance; FitsPixelConverter owns all pixel conversion. */
public final class PreparedSequenceWriter {
    /**
     * Cards copied from each source exposure into its prepared frame, because the external registration may round or
     * drop them: the times and site cards that SpacePixels reads, and the exposure and instrument description.
     */
    private static final List<String> RESTORED_KEYS = restoredKeys();

    /** Builds {@link #RESTORED_KEYS} from the readers' own key lists, without duplicates. */
    private static List<String> restoredKeys() {
        LinkedHashSet<String> keys = new LinkedHashSet<>(List.of("DATE-OBS", "TIME-OBS", "EXPTIME", "EXPOSURE", "FILTER",
                "SITELAT", "SITELONG", "LIVETIME", "EXPSTART", "EXPEND", "STACKCNT", "INSTRUME", "TELESCOP", "GAIN", "OFFSET",
                "EXPNUM", "DETPOS", "CCDNUM", "FWHM",
                "XBINNING", "YBINNING", "XPIXSZ", "YPIXSZ", "CCD-TEMP", "SET-TEMP", "OBSERVER", "OBJECT", "FOCALLEN"));
        keys.addAll(FitsFileInformation.FALLBACK_TIME_KEYS);
        keys.addAll(ObservingSite.LATITUDE_KEYS);
        keys.addAll(ObservingSite.LONGITUDE_KEYS);
        keys.addAll(ObservingSite.ALTITUDE_KEYS);
        return List.copyOf(keys);
    }

    /** An output's unambiguous association with its converted source metadata. */
    public record Frame(Path original, Path metadata, Path registered) { }

    /** The common physical-value transform and final files recorded in preparation provenance. */
    public record Result(double multiplier, double addedOffset, int width, int height, List<Path> files, ImageScaling.Plan scaling) {
        /** Detaches the published file list from working collections. */
        public Result { files = List.copyOf(files); }
    }

    /** One borrowed image kernel; no image buffer escapes the worker's current iteration. */
    private record Image(Header header, FitsPixelConverter.Pixels pixels) { }

    /** The writer has no mutable application state. */
    private PreparedSequenceWriter() { }

    /** Chooses a common cohort transform, then delegates conversion with the ordinary importer's shared pixel engine. */
    public static Result write(List<Frame> frames, Path folder, BooleanSupplier cancelled, IntConsumer progress) throws Exception {
        return write(frames, folder, cancelled, progress, null);
    }

    /** Inspects the complete retained cohort and asks once about extremes before publishing final files. */
    public static Result write(List<Frame> frames, Path folder, BooleanSupplier cancelled, IntConsumer progress,
                               ImageScaling.Decision decision) throws Exception {
        return write(frames, folder, cancelled, progress, decision, List.of());
    }

    /**
     * Writes the sequence and records {@code interpretation}, the Bayer interpretation of colour lights with its sources
     * (one line each, see {@link PreparationRequest#interpretationHistory}), as {@code HISTORY} cards in every frame.
     * It is empty for monochrome and already-RGB lights.
     */
    public static Result write(List<Frame> frames, Path folder, BooleanSupplier cancelled, IntConsumer progress,
                               ImageScaling.Decision decision, List<String> interpretation) throws Exception {
        if (frames.size() < 3) throw new IOException("Preparation needs at least three registered individual exposures.");
        ImageScaling.Scan scan = new ImageScaling.Scan();
        int width = -1;
        int height = -1;
        boolean floating = true;
        for (int i = 0; i < frames.size(); i++) {
            check(cancelled);
            Image image = read(frames.get(i).registered());
            if (width < 0) { width = image.pixels().width(); height = image.pixels().height(); }
            if (width != image.pixels().width() || height != image.pixels().height()) throw new IOException("Registered frames have inconsistent dimensions.");
            floating &= image.header().getIntValue("BITPIX") < 0;
            scan.add(frames.get(i).original().getFileName().toString(), image.pixels(), cancelled);
            progress.accept((i + 1) * 40 / frames.size());
        }
        check(cancelled);
        ImageScaling.Plan scaling = ImageScaling.plan(scan.summary(), true, decision);
        check(cancelled);
        double offset = scaling.physicalOffset(floating);
        double multiplier = scaling.physicalMultiplier(floating);
        Files.createDirectory(folder);
        // All retained frames share an overlapping registered field. One solved exposure can guide every
        // output, including exposures that arrived without a WCS; it still does not solve their new pixels.
        io.github.ppissias.jplatesolve.SolveHints sequenceHint = null;
        for (Frame frame : frames) {
            check(cancelled);
            sequenceHint = eu.startales.spacepixels.fits.PlateSolveHints.fromSource(
                    SirilHeaderCorrections.imageHeader(frame.metadata()));
            if (sequenceHint != null) break;
        }
        List<Path> written = new ArrayList<>();
        for (int i = 0; i < frames.size(); i++) {
            check(cancelled);
            Frame frame = frames.get(i);
            Image image = read(frame.registered());
            short[][] pixels = FitsPixelConverter.to16BitMonochrome(image.pixels(), scaling,
                    () -> cancelled.getAsBoolean() || Thread.currentThread().isInterrupted());
            Header metadata = SirilHeaderCorrections.imageHeader(frame.metadata());
            var solveHints = eu.startales.spacepixels.fits.PlateSolveHints.fromSource(metadata);
            if (solveHints == null) solveHints = sequenceHint;
            Header outputHeader = image.header();
            // The source association is explicit. Restore exact timestamps when an external writer rounds them.
            for (String key : RESTORED_KEYS) {
                if (metadata.containsKey(key)) { outputHeader.deleteKey(key); outputHeader.addLine(metadata.findCard(key).copy()); }
            }
            List<String> remove = new ArrayList<>();
            var cards = outputHeader.iterator();
            while (cards.hasNext()) {
                String key = cards.next().getKey();
                if (key != null && (key.matches("(?:CTYPE|CUNIT|CRPIX|CRVAL|CDELT|CROTA)\\d+")
                        || key.matches("(?:CD|PC|PV|PS)\\d+_\\d+") || key.matches("(?:A|B|AP|BP)_(?:ORDER|\\d+_\\d+)")
                        || List.of("WCSAXES", "RADECSYS", "RADESYS", "EQUINOX", "LONPOLE", "LATPOLE", "BAYERPAT",
                        "XBAYROFF", "YBAYROFF", "CHECKSUM", "DATASUM", "SPOFFSET").contains(key))) remove.add(key);
            }
            remove.forEach(outputHeader::deleteKey);
            eu.startales.spacepixels.fits.PlateSolveHints.write(outputHeader, solveHints);
            scaling.record(outputHeader, image.pixels().floatingPoint());
            FitsPreparation.recordOriginalName(outputHeader, frame.original().getFileName().toString());
            Path output = folder.resolve(String.format(java.util.Locale.ROOT, "frame_%06d.fit", i + 1));
            try (Fits fits = FitsPixelConverter.createFitsFromData(pixels, outputHeader)) {
                // Append SpacePixels' preparation HISTORY lines after the copied source header cards.
                Header published = fits.getHDU(0).getHeader();
                published.insertHistory("SpacePixels preparation: RGB mean; common image-data scaling; zero registration fill preserved.");
                for (String line : interpretation) published.insertHistory("SpacePixels preparation: " + line);
                StagedFile.write(output.toFile(), staged -> fits.write(staged.toFile()));
            }
            written.add(output);
            progress.accept(40 + (i + 1) * 60 / frames.size());
        }
        return new Result(multiplier, offset, width, height, written, scaling);
    }

    /** Loads exactly one supported image; its FITS file handle closes before the kernel is used. */
    private static Image read(Path path) throws Exception {
        try (Fits fits = new Fits(path.toFile())) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            if (hdu == null) throw new IOException("Missing registered image: " + path.getFileName());
            int[] axes = hdu.getAxes();
            if (axes == null || !(axes.length == 2 || axes.length == 3 && axes[0] == 3)) {
                throw new IOException("Registered outputs must be monochrome or three-channel FITS images.");
            }
            return new Image(hdu.getHeader(), FitsPixelConverter.pixels(hdu.getKernel(), hdu.getHeader()));
        }
    }

    /** Observes cancellation between frames and bounded row batches. */
    private static void check(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException("Preparation cancelled.");
    }
}
