package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.detection.DataQualityAreas;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.MixedExposureException;
import eu.startales.spacepixels.fits.RedirectImportException;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.PlateCorrectionFitter;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueClient;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.skycatalog.SkyField;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
import eu.startales.spacepixels.solarsystem.SolarSystemDepth;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;
import io.github.ppissias.jplatesolve.PlateSolveOperation;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;

import java.io.File;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The per-session work of {@code prepare}, {@code solve} and {@code detect}, each through the services the window and
 * the API use. Each method returns the session's entry for the command's output and records failures there instead
 * of stopping the other sessions.
 */
final class SessionSteps {
    /** Stateless. */
    private SessionSteps() { }

    /**
     * Converts and aligns a session with Siril, as the window's import does when every question is answered yes and
     * **Align with Siril** is chosen; frames that are already prepared are left as they are.
     */
    static Map<String, Object> prepare(WorkspaceSession session, Path siril, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        if (session.prepared() != null) {
            entry.put("status", "already prepared");
            entry.put("frames", session.preparedFrames().length);
            return entry;
        }
        if (siril == null) return fail(entry, CliException.NEEDS_OPTION,
                "Siril is needed to align the frames: set it in SpacePixels (Prepare Frames) or give --siril <siril-cli>.");
        CliImportInteraction interaction = new CliImportInteraction(siril, log);
        File folder = session.source();
        try {
            for (int round = 0; round < 8; round++) {
                try (FitsImportService importer = new FitsImportService(folder, interaction)) {
                    FitsFileInformation[] files = importer.readFiles();
                    if (files.length == 0) {
                        entry.put("decisions", interaction.decisions());
                        return fail(entry, CliException.INVALID_INPUT, "The frames could not be imported; see the decisions.");
                    }
                    if (!interaction.aligned()) {
                        // Survey frames are aligned whatever the sampled check says: it can miss shifts.
                        folder = interaction.alignFrames(files);
                        continue;
                    }
                    entry.put("status", "prepared");
                    entry.put("prepared", session.source().toPath().relativize(folder.toPath()).toString().replace('\\', '/'));
                    entry.put("frames", files.length);
                    var alignment = interaction.alignment();
                    if (alignment != null && !alignment.excluded().isEmpty()) {
                        entry.put("leftOutByRegistration", alignment.excluded().stream().map(p -> p.getFileName().toString()).toList());
                    }
                    entry.put("decisions", interaction.decisions());
                    return entry;
                } catch (RedirectImportException redirect) {
                    folder = redirect.getNewDirectory();
                } catch (MixedExposureException mixed) {
                    File largest = FitsImportService.offerToImportLargestExposureGroup(mixed, interaction);
                    if (largest == null) return fail(entry, CliException.INVALID_INPUT, "Mixed exposure times: " + mixed.getMessage());
                    folder = largest;
                }
            }
            return fail(entry, CliException.INTERNAL, "The import kept redirecting; stopped after 8 folders.");
        } catch (Exception failure) {
            entry.put("decisions", interaction.decisions());
            return fail(entry, CliException.EXTERNAL, "Preparation failed: " + failure.getMessage());
        }
    }

    /**
     * Plate solves the prepared frames (one frame, with the chosen solver), fetches the Gaia catalogue with the
     * photometry check, fits the plate correction, and fetches the known asteroids and comets to the frames' depth for
     * the workspace's site. A step whose product exists is skipped; predictions shallower than the frames reach are
     * fetched again.
     */
    static Map<String, Object> solve(WorkspaceSession session, AppConfig config, PlateSolveService.Solver solver, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        File prepared = session.prepared();
        if (prepared == null) return fail(entry, CliException.NEEDS_OPTION, "Not prepared yet: run 'prepare' first.");
        Map<String, Object> steps = new LinkedHashMap<>();
        entry.put("steps", steps);
        try {
            FitsFileInformation[] files = read(prepared);
            if (WcsSolutionResolver.resolveUncorrected(null, files) == null) {
                FitsFileInformation target = files[files.length / 2];
                log.println(session.name() + ": plate solving " + target.getFileName() + " (" + solver + ")");
                try (PlateSolveService service = new PlateSolveService(config)) {
                    long start = System.currentTimeMillis();
                    PlateSolveOperation operation = service.startSolve(target.getFilePath(), solver, p -> {
                        if (p != null && p.message() != null) log.println("  " + p.message());
                    });
                    PlateSolveOperation.Outcome outcome = operation.completion().toCompletableFuture().get();
                    if (outcome.result() == null || !outcome.result().isSuccess()) {
                        steps.put("plateSolution", "failed: " + (outcome.result() == null ? outcome.cause() : outcome.result().getFailureReason()));
                        return fail(entry, CliException.EXTERNAL, "Plate solving failed.");
                    }
                    try {
                        service.updateFitsHeaderWithWCS(target.getFilePath(), outcome.result().getSolveInformation());
                    } finally {
                        service.cleanupSolveArtifacts(target.getFilePath(), outcome.result());
                    }
                    steps.put("plateSolution", "solved " + target.getFileName() + " in " + (System.currentTimeMillis() - start) / 1000 + " s");
                }
                files = read(prepared);
            } else {
                steps.put("plateSolution", "existing");
            }

            SkyCatalogueClient client = new SkyCatalogueClient();
            SkyCatalogue catalogue = SkyCatalogueStore.load(prepared);
            if (catalogue == null || catalogue.stars == null || catalogue.stars.isEmpty()) {
                SkyField field = SkyField.ofFrames(files);
                log.println(session.name() + ": Gaia catalogue " + field.sizeText() + " to G " + config.skyCatalogueStarMagnitude());
                catalogue = client.fetch(field, config.skyCatalogueStarMagnitude(), (n, total, text) -> log.println("  " + text));
                if (catalogue == null || catalogue.isEmpty()) {
                    steps.put("skyCatalogue", "failed" + (catalogue == null ? "" : ": " + catalogue.problems));
                    return fail(entry, CliException.EXTERNAL, "The sky catalogue could not be fetched.");
                }
                catalogue.photometryCheck = PhotometryStars.checkSession(files, catalogue);
                SkyCatalogueStore.save(prepared, catalogue);
                steps.put("skyCatalogue", "fetched: " + catalogue.summary());
            } else {
                steps.put("skyCatalogue", "existing");
            }

            if (PlateSolutionCorrection.load(prepared) == null) {
                log.println(session.name() + ": plate correction");
                PlateSolutionCorrection correction = PlateCorrectionFitter.fit(files, catalogue, client, text -> log.println("  " + text));
                correction.initializeEnabled(null);
                PlateSolutionCorrection.save(prepared, correction);
                steps.put("plateCorrection", (correction.enabled ? "fitted and switched on: " : "fitted, not needed: ") + correction.improvementText());
            } else {
                steps.put("plateCorrection", "existing");
            }

            SolarSystemQuery query = SolarSystemDepth.choose(SolarSystemQuery.of(files, config), files, catalogue).query();
            SolarSystemObjects saved = SolarSystemStore.load(prepared);
            if (saved == null || saved.magnitudeLimit < query.magnitudeLimit() - 0.05) {
                log.println(String.format(Locale.US, "%s: known asteroids and comets to V %.1f", session.name(), query.magnitudeLimit()));
                SolarSystemObjects objects = new SolarSystemClient().fetch(query, text -> log.println("  " + text));
                SolarSystemStore.save(prepared, objects);
                steps.put("solarSystem", String.format(Locale.US, "fetched to V %.1f: %d objects%s", objects.magnitudeLimit,
                        objects.bodies == null ? 0 : objects.bodies.size(), saved == null ? ""
                                : String.format(Locale.US, " (replacing predictions to V %.1f)", saved.magnitudeLimit)));
            } else {
                steps.put("solarSystem", String.format(Locale.US, "existing, to V %.1f", saved.magnitudeLimit));
            }
            entry.put("status", "solved");
            return entry;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return fail(entry, CliException.INTERNAL, "Interrupted.");
        } catch (Exception failure) {
            return fail(entry, CliException.EXTERNAL, "Solving failed: " + failure.getMessage());
        }
    }

    /**
     * Applies the frames' data-quality masks, then runs detection with the workspace's profile for each search (point
     * faint movers, short-trail faint movers, or both), auto-tuned when asked. When Auto-Tune cannot tune, the run is
     * repeated with the profile as given and the output says so. Sessions below the workspace's frame minimum are
     * skipped.
     */
    static Map<String, Object> detect(WorkspaceSession session, Workspace workspace, List<String> searches,
                                      AutoTuneProfile autoTune, boolean fullReport, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        File prepared = session.prepared();
        if (prepared == null) return fail(entry, CliException.NEEDS_OPTION, "Not prepared yet: run 'prepare' first.");
        int frames = session.preparedFrames().length;
        int minimum = workspace.settings().minimumFrames;
        if (frames < minimum) {
            entry.put("status", "skipped");
            entry.put("reason", frames + " frames, fewer than the workspace's minimum of " + minimum);
            return entry;
        }
        try {
            FitsFileInformation[] files = read(prepared);
            var masks = DataQualityAreas.apply(prepared, files);
            if (masks != null) entry.put("dataQualityMasks", masks.message());
            SpacePixelsDetectionProfile profile = workspace.profile();
            AppConfig config = workspace.config();
            List<Map<String, Object>> runs = new java.util.ArrayList<>();
            for (String search : searches) {
                DetectionConfig detection = profile.getDetectionConfig().clone();
                detection.enableTrailedFaintMoverSearch = "trailed".equals(search);
                log.println(session.name() + ": detecting (" + search + ", Auto-Tune " + (autoTune == null ? "off" : autoTune) + ")");
                Map<String, Object> run = new LinkedHashMap<>();
                run.put("search", search);
                SpacePixelsPipelineResult result;
                try {
                    result = runPipeline(prepared, detection, profile, config, autoTune, fullReport);
                    run.put("autoTune", autoTune == null ? "off" : autoTune.name().toLowerCase(Locale.ROOT));
                } catch (Exception tuneFailure) {
                    if (autoTune == null) throw tuneFailure;
                    log.println("  Auto-Tune failed (" + tuneFailure.getMessage() + "); running the profile as given");
                    result = runPipeline(prepared, detection, profile, config, null, fullReport);
                    run.put("autoTune", "failed, ran with the profile as given: " + tuneFailure.getMessage());
                }
                if (result.hasCalibrationWarning()) run.put("warning", result.getCalibrationWarning());
                run.putAll(ReportSummary.of(result.getExportDirectory()));
                runs.add(run);
            }
            entry.put("status", "detected");
            entry.put("runs", runs);
            return entry;
        } catch (Exception failure) {
            return fail(entry, CliException.INTERNAL, "Detection failed: " + failure.getMessage());
        }
    }

    private static SpacePixelsPipelineResult runPipeline(File folder, DetectionConfig detection, SpacePixelsDetectionProfile profile,
                                                         AppConfig config, AutoTuneProfile autoTune, boolean fullReport) throws Exception {
        var options = DetectionRunOptions.capture(config, profile.getAutoTuneMaxCandidateFrames())
                .withVisualization(VisualizationSettings.defaults().withVariableStarReportOptions(profile.getVariableStarReportOptions()));
        SpacePixelsPipelineRequest request = SpacePixelsPipelineRequest.builder(folder)
                .detectionConfig(detection)
                .runOptions(options)
                .autoTuneProfile(autoTune)
                .autoTuneMaxCandidateFrames(profile.getAutoTuneMaxCandidateFrames())
                .variableStarReportOptions(profile.getVariableStarReportOptions())
                .inputPreparationMode(eu.startales.spacepixels.api.InputPreparationMode.FAIL_IF_NOT_READY)
                .generateReport(true)
                .reportDataOnly(!fullReport)
                .build();
        return new DefaultSpacePixelsPipelineApi().run(request);
    }

    private static FitsFileInformation[] read(File folder) throws Exception {
        try (FitsImportService importer = new FitsImportService(folder, null)) {
            return importer.readFiles();
        }
    }

    /** Records a failure with its exit code in the session's entry. */
    static Map<String, Object> fail(Map<String, Object> entry, int code, String problem) {
        entry.put("status", "failed");
        entry.put("problem", problem);
        entry.put("exitCode", code);
        return entry;
    }

    /** The exit code a session entry carries: 0 unless it failed. */
    static int code(Map<String, Object> entry) {
        Object code = entry.get("exitCode");
        return code instanceof Integer c ? c : CliException.OK;
    }
}
