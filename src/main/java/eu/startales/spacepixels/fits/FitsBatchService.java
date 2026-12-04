package eu.startales.spacepixels.fits;

import io.github.ppissias.jtransient.engine.TransientEngineProgressListener;
import nom.tam.fits.*;
import java.io.File;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;
import eu.startales.spacepixels.util.DebugOutput;
import eu.startales.spacepixels.util.StagedFile;

/**
 * FITS derivative operations on one folder of frames; no window, dialogs, preferences or session cache. A desktop
 * session owns the one for its folder.
 */
public final class FitsBatchService {
    private static final Logger LOGGER = Logger.getLogger(FitsBatchService.class.getName());
    private final File directory;
    private final FitsVisualizationRenderer renderer;

    /** Works on the frames in {@code directory}, stretching with {@code renderer}. */
    public FitsBatchService(File directory, FitsVisualizationRenderer renderer) {
        this.directory = directory;
        this.renderer = renderer;
    }

    /** Writes stretched copies of all images in the folder. */
    public void batchStretch(int stretchFactor, int iterations, StretchAlgorithm algo, TransientEngineProgressListener progressListener) throws IOException, FitsException {
        File[] fitsFileInformation = FitsInput.list(directory);

        int total = fitsFileInformation.length;
        for (int fileIndex = 0; fileIndex < total; fileIndex++) {
            File fileInfo = fitsFileInformation[fileIndex];
            if (progressListener != null) {
                int percent = (int) (((float) fileIndex / total) * 100);
                progressListener.onProgressUpdate(percent, "Stretching " + fileInfo.getName() + "...");
            }

            try (Fits originalFits = new Fits(fileInfo)) {

                LOGGER.info("Stretching image: " + fileInfo.getName());

                // Stretch the file in memory
                stretchFITSImage(originalFits, stretchFactor, iterations, algo);

                // Save the stretched version
                String stretchFilename = addDirectory(fileInfo, "_stretched");
                writeFitsWithSuffix(originalFits, stretchFilename, "_stretch");

            }
        }
    }

    private void writeFitsWithSuffix(Fits fitsImage, String fitsFilename, String suffix) throws IOException, FitsException {
        int lastSepPosition = fitsFilename.lastIndexOf(".");
        fitsFilename = fitsFilename.substring(0, lastSepPosition) + suffix + ".fit";
        StagedFile.write(new File(fitsFilename), staged -> fitsImage.write(staged.toFile()));
    }

    private String addDirectory(File currentFile, String directory) throws IOException {
        String newDirectory = currentFile.getParent() + File.separator + directory;
        File newDirFile = new File(newDirectory);
        if (!newDirFile.exists()) {
            newDirFile.mkdirs();
        }
        return newDirFile.getAbsolutePath() + File.separator + currentFile.getName();
    }

    /** Stretches one opened image in place with this service's renderer. */
    void stretchFITSImage(Fits fitsImage, int stretchFactor, int iterations, StretchAlgorithm algo) throws FitsException, IOException {
        renderer.stretchFitsImage(fitsImage, stretchFactor, iterations, algo);
    }

}
