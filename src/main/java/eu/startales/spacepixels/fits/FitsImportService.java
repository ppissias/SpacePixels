package eu.startales.spacepixels.fits;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import eu.startales.spacepixels.util.DebugOutput;

/**
 * Interactive and strict headless metadata loading; decisions are supplied separately from file operations. The
 * caller owns it for one import attempt and closes it to stop its metadata-reading workers.
 */
public final class FitsImportService implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(FitsImportService.class.getName());
    private static final DateTimeFormatter TRACE_TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS 'UTC'").withZone(ZoneOffset.UTC);
    private final File directory;
    private final FitsImportInteraction interaction;
    private final java.nio.file.Path alignmentParent;
    private final ExecutorService executor = Executors.newFixedThreadPool(
            Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));

    /**
     * Reads {@code directory}. With {@code interaction} it may offer alignment and redirect the import
     * ({@link RedirectImportException}); null rejects input that is not detection-ready, without dialogs or copies.
     */
    public FitsImportService(File directory, FitsImportInteraction interaction) {
        this(directory, interaction, null);
    }

    /**
     * As {@link #FitsImportService(File, FitsImportInteraction)}, with the folder an offered alignment writes its run
     * folder into: the session's source folder (null: beside the frames).
     */
    public FitsImportService(File directory, FitsImportInteraction interaction, java.nio.file.Path alignmentParent) {
        this.directory = directory;
        this.interaction = interaction;
        this.alignmentParent = alignmentParent;
    }

    /**
     * The validated metadata of a folder of detection-ready frames, in frame order, without the sampled calibration
     * check: for frames that were checked before they were moved into their prepared folder.
     */
    public static FitsFileInformation[] readMetadata(File directory) throws Exception {
        return metadata(FitsInput.inspect(FitsInput.list(directory), null, true), "Prepared folder");
    }

    @Override public void close() { executor.shutdown(); }

    /** Reads and validates a fresh frame array; null interaction requires detection readiness before sequence checks. */
    public FitsFileInformation[] readFiles() throws Exception {
        File[] files = FitsInput.list(directory);
        FitsInput.Input[] inputs = FitsInput.inspect(files, executor, interaction == null);
        if (interaction == null) {
            return checkCalibration(metadata(inputs, "Headless import"));
        }
        // Raw colour exposures are named before any conversion, which would otherwise treat them as monochrome.
        BayerMosaic mosaic = BayerMosaic.firstOf(Arrays.stream(inputs).map(FitsInput.Input::information).toArray(FitsFileInformation[]::new));
        if (mosaic != null && interaction.rawColour(mosaic, directory) != FitsImportInteraction.RawColourChoice.IMPORT_AS_MONOCHROME) {
            LOGGER.info("Raw colour exposures were not imported: " + directory);
            return new FitsFileInformation[0];
        }
        // Conversion is the preparation's work (SessionPreparation): what reaches the importer is ready, or refused.
        FitsInput.Input reference = inputs[0];
        if (!reference.detectionReady()) {
            interaction.error("These images are not unsigned 16-bit monochrome FITS files (" + reference.format()
                    + (reference.compressed() ? ", compressed" : "") + "). Import the folder of the original images:"
                    + " SpacePixels converts them first.", "Import Error");
            return new FitsFileInformation[0];
        }

        return checkCalibration(metadata(inputs, "Interactive import"));
    }

    /** Returns validated metadata in frame order without keeping it in the importer. */
    private static FitsFileInformation[] metadata(FitsInput.Input[] inputs, String stage) throws IOException {
        FitsFileInformation[] metadata = Arrays.stream(inputs)
                .map(FitsInput.Input::information).toArray(FitsFileInformation[]::new);
        FitsInput.validateAndSort(metadata);
        DebugOutput.println("Validated and loaded metadata for " + metadata.length + " FITS files.");
        logFitsTimestampDiagnostics(stage, metadata);
        return metadata;
    }

    /** Checks sample pixels on the import worker; dismissal declines import, while unreadable samples fail it. */
    private FitsFileInformation[] checkCalibration(FitsFileInformation[] metadata) throws Exception {
        if (metadata == null || metadata.length == 0) {
            return metadata;
        }
        FrameCalibrationInspector.InspectionResult inspection = FrameCalibrationInspector.inspect(metadata);
        boolean canAlign = (inspection.isMisaligned() || inspection.alignmentUnchecked()) && interaction != null
                && metadata.length >= 3 && Arrays.stream(metadata).allMatch(FitsFileInformation::isMonochrome)
                && interaction.canAlignFrames(metadata);
        if (inspection.alignmentUnchecked() && metadata.length >= 3) {
            LOGGER.warning("Alignment could not be checked: the sampled frames' stars did not match and they have no sky solutions.");
        }
        if (!inspection.hasWarning() && inspection.alignmentUnchecked() && canAlign) {
            // Not a quality warning (tiny, starless or clouded frames stay acceptable), but never a silent "aligned".
            int choice = interaction.choose(inspection.alignmentUncheckedDialogText(), "Alignment Not Checked",
                    new String[]{"Import As Is", "Align with Siril"});
            if (choice == 1) {
                File aligned = interaction.alignFrames(metadata.clone(), alignmentParent);
                if (aligned == null) return new FitsFileInformation[0];
                throw new RedirectImportException(aligned);
            }
            if (choice != 0) return new FitsFileInformation[0];
        }
        if (inspection.hasWarning()) {
            if (interaction != null) {
                boolean alignment = canAlign;
                String[] options = alignment
                        ? new String[]{"Cancel Import (Recommended)", "Proceed Anyway", "Align with Siril"}
                        : new String[]{"Cancel Import (Recommended)", "Proceed Anyway"};
                String message = inspection.warningDialogText();
                if (inspection.alignmentUnchecked() && metadata.length >= 3) message = message.replace("</body>",
                        "<p style='margin-top: 6px;'><b>Alignment could not be checked:</b> the stars of the sampled frames "
                        + "could not be matched, and the frames have no sky solutions to compare.</p></body>");
                if (alignment) message = message.replace("</body>",
                        "<p><b>Align with Siril</b> writes aligned copies to a new folder and imports them. "
                        + (BayerMosaic.firstOf(metadata) != null ? "It debayers the raw colour exposures first. " : "")
                        + "It does not correct hot pixels or replace dark/bias calibration. Originals are kept.</p></body>");
                int choice = interaction.choose(message, "Dataset Quality Warning", options);
                if (alignment && choice == 2) {
                    File aligned = interaction.alignFrames(metadata.clone(), alignmentParent);
                    if (aligned == null) return new FitsFileInformation[0];
                    throw new RedirectImportException(aligned);
                }
                if (choice != 1) {
                    LOGGER.warning("Import cancelled by user due to dataset quality warning: " + inspection.summary());
                    return new FitsFileInformation[0];
                }
                LOGGER.info("User chose to proceed with import despite dataset quality warning: " + inspection.summary());
            } else {
                LOGGER.warning("Dataset Quality Warning: " + inspection.summary());
                DebugOutput.println("Dataset Quality Warning: " + inspection.summary());
            }
        }
        return metadata;
    }

    /**
     * Offers to copy the largest exposure group into a subfolder and returns it, or null when declined or when there
     * is no interaction to ask.
     */
    public static File offerToImportLargestExposureGroup(MixedExposureException mixed, FitsImportInteraction interaction)
            throws IOException {
        if (interaction == null) {
            return null;
        }
        ExposureGroup largest = mixed.getLargestGroup();
        String[] options = {"Import the " + largest.describe(), "Cancel"};
        int choice = interaction.choose(mixedExposureQuestion(mixed), "Different Exposure Times", options);
        LOGGER.info(mixed.getMessage() + " Choice: " + (choice == 0 ? "import the largest group" : "cancel"));
        if (choice != 0) {
            return null;
        }

        try (FitsImportInteraction.Progress progress = interaction.progress("Copying images...")) {
            return largest.copyIntoSubfolder(percent -> progress.onProgressUpdate(percent, "Copying the " + largest.describe() + "..."));
        }
    }

    static String mixedExposureQuestion(MixedExposureException mixed) {
        ExposureGroup largest = mixed.getLargestGroup();
        StringBuilder groups = new StringBuilder();
        for (String group : MixedExposureException.describeGroups(mixed.getGroups())) {
            groups.append("<br>&bull; ").append(htmlText(group));
        }
        return dialogParagraphs(
                "These " + mixed.getImageCount() + " images do not all have the same exposure time:" + groups,
                "SpacePixels needs one exposure time for the whole sequence: the brightness of the stars and the sky, and "
                        + "the length of trails, change with the exposure, and the detection compares the frames with each other.",
                "Would you like to import only the " + largest.describe() + "? They are copied into the subfolder <b>"
                        + htmlText(largest.getFolderName()) + "</b>, and the original folder stays as it is.");
    }

    private static String htmlText(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String dialogParagraphs(String... paragraphs) {
        StringBuilder html = new StringBuilder("<html><body style='width: 430px'>");
        for (int fileIndex = 0; fileIndex < paragraphs.length; fileIndex++) {
            html.append(fileIndex == 0 ? "<p>" : "<p style='margin-top: 8px'>").append(paragraphs[fileIndex]).append("</p>");
        }
        return html.append("</body></html>").toString();
    }

    private static void logFitsTimestampDiagnostics(String stageLabel, FitsFileInformation[] filesInfo) {
        if (!DebugOutput.isEnabled()) {
            return;
        }
        if (filesInfo == null) {
            DebugOutput.println("\n--- " + stageLabel + " FITS Timestamp Diagnostics ---");
            DebugOutput.println("No FITS metadata loaded.");
            return;
        }

        int validTimestamps = 0;
        int displayWithoutTimestamp = 0;

        DebugOutput.println("\n--- " + stageLabel + " FITS Timestamp Diagnostics ---");
        for (int fileIndex = 0; fileIndex < filesInfo.length; fileIndex++) {
            FitsFileInformation info = filesInfo[fileIndex];
            long timestamp = info.getObservationTimestamp();
            if (timestamp > 0L) {
                validTimestamps++;
            }
            if (info.hasDisplayableObservationDateWithoutUsableTimestamp()) {
                displayWithoutTimestamp++;
            }

            DebugOutput.println(String.format(
                    Locale.US,
                    "[%03d] file='%s' | parsedTimestamp=%d | parsedUtc='%s' | %s",
                    fileIndex,
                    info.getFileName(),
                    timestamp,
                    formatTraceTimestamp(timestamp),
                    info.getObservationTimestampDiagnostics()));
        }
        DebugOutput.println(String.format(
                Locale.US,
                "Timestamp diagnostics summary: %d/%d files produced a usable timestamp; %d files displayed a date/time but would pass no usable timestamp to JTransient.",
                validTimestamps,
                filesInfo.length,
                displayWithoutTimestamp));
    }

    private static String formatTraceTimestamp(long timestampMillis) {
        if (timestampMillis <= 0L) {
            return "N/A";
        }
        return TRACE_TIMESTAMP_FORMAT.format(Instant.ofEpochMilli(timestampMillis));
    }
}
