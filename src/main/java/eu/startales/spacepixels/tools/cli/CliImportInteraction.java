package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.fits.BayerMosaic;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportInteraction;
import eu.startales.spacepixels.fits.ImageScaling;
import eu.startales.spacepixels.preparation.FramePreparationService;
import eu.startales.spacepixels.preparation.PreparationRequest;

import java.io.File;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The import's questions answered without a person, as the {@code prepare} command decides them: convert and load
 * the converted copies, align with Siril whenever it is offered (or with SpacePixels when {@code --align spacepixels}
 * asks for it, or Siril is not available), proceed past quality warnings, refuse raw colour frames. Every question and
 * answer is recorded for the command's output. Alignment with Siril uses the same request as the window's
 * **Align with Siril** ({@link PreparationRequest#importAlignment}).
 */
final class CliImportInteraction implements FitsImportInteraction {
    private final Path siril;
    private final eu.startales.spacepixels.api.NegativeValueHandling negativeValues;
    private final ImageScaling.OutlierHandling outliers;
    private final PrintStream log;
    private final boolean ownAlignment;
    private final List<String> decisions = new ArrayList<>();
    private boolean aligned;
    private FramePreparationService.Result alignment;

    /**
     * Answers for one session; {@code siril} null means Siril's alignment is not available. {@code ownAlignment} chooses
     * SpacePixels' alignment over Siril's ({@code --align spacepixels}).
     */
    CliImportInteraction(Path siril, eu.startales.spacepixels.api.NegativeValueHandling negativeValues,
                         ImageScaling.OutlierHandling outliers, boolean ownAlignment, PrintStream log) {
        this.siril = siril;
        this.ownAlignment = ownAlignment;
        this.negativeValues = negativeValues == null ? eu.startales.spacepixels.api.NegativeValueHandling.ADD_OFFSET : negativeValues;
        this.outliers = outliers == null ? ImageScaling.OutlierHandling.REQUIRE_DECISION : outliers;
        this.log = log;
    }

    /** The questions asked and the answers given, in order. */
    List<String> decisions() { return decisions; }

    /** Records an automatic preparation decision taken before or alongside import. */
    void record(String decision) { decisions.add(decision); }

    /** The Siril preparation this import ran, or null. */
    FramePreparationService.Result alignment() { return alignment; }

    /** Whether Siril alignment has run. */
    boolean aligned() { return aligned; }

    @Override public int confirm(String message, String title) {
        decisions.add(title + ": yes");
        return YES;
    }

    @Override public int choose(String message, String title, String[] options) {
        List<String> list = Arrays.asList(options);
        int pick = -1;
        if ("Pixel Values Below Zero".equals(title)) {
            pick = negativeValues == eu.startales.spacepixels.api.NegativeValueHandling.CLIP_TO_ZERO
                    ? list.indexOf("Set to 0") : list.indexOf("Add an Offset (Recommended)");
        }
        if (pick < 0 && ownAlignment) pick = list.indexOf("Align with SpacePixels");
        if (pick < 0) pick = list.indexOf("Align with Siril");
        if (pick < 0) pick = list.indexOf("Align with SpacePixels");
        if (pick < 0) pick = list.indexOf("Proceed Anyway");
        if (pick < 0) pick = list.indexOf("Import As Is");
        if (pick < 0) pick = 0;
        decisions.add(title + ": " + options[pick]);
        return pick;
    }

    @Override public void error(String message, String title) {
        decisions.add(title + ": " + message.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim());
    }

    @Override public RawColourChoice rawColour(BayerMosaic mosaic, File folder) {
        decisions.add("Raw colour frames (" + mosaic.pattern() + "): not supported on the command line");
        return RawColourChoice.CANCEL;
    }

    @Override public boolean canAlignFrames(FitsFileInformation[] frames) {
        return !aligned && siril != null && BayerMosaic.firstOf(frames) == null;
    }

    @Override public File alignFrames(FitsFileInformation[] frames, Path outputParent) throws Exception {
        aligned = true;
        Path source = Path.of(frames[0].getFilePath()).toAbsolutePath().getParent();
        Path parent = outputParent != null ? outputParent : source;
        var request = PreparationRequest.importAlignment(siril, source, parent, PreparationRequest.Sensor.MONO,
                PreparationRequest.RowOrder.METADATA, null);
        try (Progress progress = progress("Aligning frames with Siril")) {
            alignment = new FramePreparationService().prepare(request,
                    () -> { io.github.ppissias.jtransient.execution.CancellationScope.check(); return false; },
                    progress::onProgressUpdate, ignored -> { }, ImageScaling.policy(outliers));
        }
        decisions.add("Aligned with Siril: " + alignment.frames() + " frames" + (alignment.excluded().isEmpty() ? ""
                : ", " + alignment.excluded().size() + " left out by registration"));
        return alignment.aligned().toFile();
    }

    @Override public ImageScaling.Decision scalingDecision() { return ImageScaling.policy(outliers); }

    @Override public Progress progress(String title) {
        log.println(title + "...");
        return new Progress() {
            int last = -25;
            @Override public void onProgressUpdate(int percent, String message) {
                if (percent >= last + 25) { last = percent; log.println("  " + percent + "% " + message); }
            }
            @Override public void close() { }
        };
    }
}
