/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.tasks;

import eu.startales.spacepixels.session.SessionMetadata;
import eu.startales.spacepixels.session.SessionMetadataStore;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.jobs.Job;
import eu.startales.spacepixels.jobs.JobContext;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportInteraction;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.MixedExposureException;
import eu.startales.spacepixels.fits.RedirectImportException;
import eu.startales.spacepixels.report.SessionReports;
import eu.startales.spacepixels.fits.XisfImageConverter;
import io.github.ppissias.jtransient.execution.CancellationScope;

import java.io.File;
import java.util.logging.Logger;

/**
 * Imports a folder of aligned frames. A conversion that writes a new folder, or the choice of one exposure time,
 * continues the import with that folder. The result is the frames, the newest report beside them and the saved session
 * data and detached report findings that match them; the window builds the session from it. Each attempt closes its metadata readers before it
 * returns or redirects, so a result holds no resources. The import is declined when no frames were loaded, for example
 * because a conversion was declined.
 */
public class FitsImportTask implements Job<FitsImportTask.Result> {

    /** Imported frames and session metadata, the newest report, and any compatible restored findings/availability note. */
    /**
     * The imported session. {@code dataQualityNotice} says what the frames' data-quality masks excluded (or why they
     * could not be applied), or is null when there were none to apply.
     */
    public record Result(FitsFileInformation[] files, File lastReport, SessionMetadata metadata,
                         eu.startales.spacepixels.detection.DetectionOverlays overlays, String overlayNotice,
                         String dataQualityNotice) {
    }

    private static final Logger LOGGER = Logger.getLogger(FitsImportTask.class.getName());

    private final File directory;
    private final ApplicationStorage storage;
    private final FitsImportInteraction interaction;

    /** A strict headless import that reads the saved session data directly from the folder. */
    public FitsImportTask(File directory) {
        this(directory, null);
    }

    /** A strict headless import; saved session data is read on {@code storage}, or directly when it is null. */
    public FitsImportTask(File directory, ApplicationStorage storage) {
        this(directory, storage, null);
    }

    /** Imports with explicit conversion and exposure-group decisions; null uses strict headless validation. */
    public FitsImportTask(File directory, ApplicationStorage storage, FitsImportInteraction interaction) {
        this.directory = directory;
        this.storage = storage;
        this.interaction = interaction;
    }

    @Override
    public JobOutcome<Result> run(JobContext context) throws Exception {
        try (CancellationScope cancellation = CancellationScope.open(context::isCancelled)) {
            CancellationScope.check();
            return runCancellable(context);
        }
    }

    /**
     * Derives the session's excluded areas from its frames' data-quality masks before the session's saved metadata is
     * read, so the session opens with them. A mask that cannot be read is reported, never a failed import.
     */
    static String applyDataQualityMasks(File sessionFolder, FitsFileInformation[] files) {
        try {
            var outcome = eu.startales.spacepixels.detection.DataQualityAreas.apply(sessionFolder, files);
            if (outcome == null) return null;
            LOGGER.info(outcome.message());
            return outcome.message();
        } catch (java.io.IOException failure) {
            LOGGER.warning("Data-quality masks were not applied: " + failure.getMessage());
            return "Data-quality masks were found but not applied: " + failure.getMessage();
        }
    }

    /** Runs import and its pixel inspection under the job's cooperative cancellation scope. */
    private JobOutcome<Result> runCancellable(JobContext context) throws Exception {
        File folder = directory;
        while (true) {
            try {
                File importDirectory = XisfImageConverter.prepareDirectoryForFitsImport(folder, context::progress,
                        eu.startales.spacepixels.fits.ImageScaling.interactive(interaction), true);
                if (!folder.equals(importDirectory)) {
                    LOGGER.info("Redirecting import to converted XISF directory: " + importDirectory.getAbsolutePath());
                    context.progress(90, "Loading generated FITS metadata...");
                }

                FitsFileInformation[] filesInfo;
                try (FitsImportService importer = new FitsImportService(importDirectory, interaction)) {
                    filesInfo = importer.readFiles();
                }
                context.progress(90, "FITS metadata loaded.");
                if (filesInfo.length == 0) {
                    return JobOutcome.declined("No frames were imported.");
                }
                File sessionFolder = new File(filesInfo[0].getFilePath()).getParentFile();
                context.progress(92, "Checking for data-quality masks...");
                String dataQualityNotice = applyDataQualityMasks(sessionFolder, filesInfo);
                File lastReport = SessionReports.latest(sessionFolder);
                context.progress(95, "Loading saved session metadata...");
                SessionMetadata metadata = storage == null
                        ? SessionMetadataStore.filesystem().load(sessionFolder, filesInfo)
                        : storage.submit(() -> storage.store().load(sessionFolder, filesInfo)).get();
                var overlays = eu.startales.spacepixels.detection.SavedReportOverlays.latest(sessionFolder, filesInfo);
                context.progress(100, "Import complete.");
                return JobOutcome.completed(new Result(filesInfo, lastReport, metadata, overlays.overlays(), overlays.notice(),
                        dataQualityNotice));

            } catch (eu.startales.spacepixels.fits.ImageScaling.DecisionCancelledException declined) {
                return JobOutcome.declined("The import was cancelled.");
            } catch (RedirectImportException e) {
                // The user opted to automatically load the newly converted directory!
                LOGGER.info("Redirecting import to newly created directory: " + e.getNewDirectory().getAbsolutePath());
                folder = e.getNewDirectory();
            } catch (MixedExposureException e) {
                // Only the window can ask; the API and batch runs reject the folder with the exception's message.
                if (interaction == null || !e.canImportLargestGroup()) {
                    throw e;
                }
                File largestGroup = FitsImportService.offerToImportLargestExposureGroup(e, interaction);
                if (largestGroup == null) {
                    return JobOutcome.declined("The import was cancelled.");
                }
                LOGGER.info("Redirecting import to the images of one exposure time: " + largestGroup.getAbsolutePath());
                folder = largestGroup;
            }
        }
    }
}
