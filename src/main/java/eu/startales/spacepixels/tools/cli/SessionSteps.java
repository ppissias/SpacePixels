package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.DetectionRunOptions;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.detection.DataQualityAreas;
import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.MixedExposureException;
import eu.startales.spacepixels.fits.RedirectImportException;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.skycatalog.FetchStep;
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
import java.util.ArrayList;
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
     * Converts supported inputs (XISF, compressed FITS, 32-bit FITS, signed/scaled 16-bit FITS and RGB colour FITS)
     * to unsigned 16-bit monochrome FITS using {@code negativeValues} and {@code outliers}, aligns the session with
     * Siril, and publishes the aligned frames and {@code preparation.json} into {@code prepared_<timestamp>} directly
     * inside the session folder. Intermediate conversion and Siril working folders created during this run are removed
     * unless {@code keepIntermediates} is true. Frames that are already prepared are left as they are.
     */
    static Map<String, Object> prepare(WorkspaceSession session, Path siril,
                                       eu.startales.spacepixels.api.NegativeValueHandling negativeValues,
                                       eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outliers,
                                       boolean keepIntermediates, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        if (session.prepared() != null) {
            entry.put("status", "already prepared");
            entry.put("frames", session.preparedFrames().length);
            return entry;
        }
        if (siril == null) return fail(entry, CliException.NEEDS_OPTION,
                "Siril is needed to align the frames: set it in SpacePixels (Prepare Frames) or give --siril <siril-cli>.");
        CliImportInteraction interaction = new CliImportInteraction(siril, session.source().toPath(), negativeValues, outliers, log);
        File folder = session.source();
        java.util.Set<Path> existingDirs = directSubdirs(session.source());
        List<File> intermediates = new ArrayList<>();
        try {
            var rawColour = eu.startales.spacepixels.fits.BayerMosaic.firstIn(folder);
            if (rawColour != null) {
                interaction.record("Raw colour frames (" + rawColour.pattern() + "): not supported on the command line");
                entry.put("decisions", interaction.decisions());
                return fail(entry, CliException.INVALID_INPUT, rawColour.rawColourExplanation()
                        + " Prepare them first, for example with Prepare Observing Session in the SpacePixels window.");
            }
            boolean keepNegative = negativeValues != eu.startales.spacepixels.api.NegativeValueHandling.CLIP_TO_ZERO;
            boolean converted = false;
            for (int round = 0; round < 8; round++) {
                try {
                    if (!converted) {
                        var preparedInput = eu.startales.spacepixels.detection.DetectionInputPreparation.prepareInputDirectory(
                                folder, true, keepNegative,
                                (pct, msg) -> { if (pct % 25 == 0) log.println(session.name() + ": " + msg); },
                                eu.startales.spacepixels.fits.ImageScaling.policy(outliers));
                        converted = true;
                        if (preparedInput.getCreatedDirectory() != null) {
                            intermediates.add(preparedInput.getCreatedDirectory());
                        }
                        if (preparedInput.isInputWasPrepared()) {
                            folder = preparedInput.getPreparedInputDirectory();
                            interaction.record("Converted to 16-bit monochrome: " + folder.getName());
                        }
                    }
                    try (FitsImportService importer = new FitsImportService(folder, interaction)) {
                        FitsFileInformation[] files = importer.readFiles();
                        if (files.length == 0) {
                            if (!keepIntermediates) cleanupIntermediates(session.source(), intermediates, existingDirs, null, null);
                            entry.put("decisions", interaction.decisions());
                            return fail(entry, CliException.INVALID_INPUT, "The frames could not be imported; see the decisions.");
                        }
                        if (!interaction.aligned()) {
                            // Survey frames are aligned whatever the sampled check says: it can miss shifts.
                            folder = interaction.alignFrames(files);
                            if (interaction.alignment() != null) {
                                intermediates.add(interaction.alignment().directory().toFile());
                            }
                            continue;
                        }
                        File sirilRunDir = interaction.alignment() == null ? null : interaction.alignment().directory().toFile();
                        File finalPrepared = publishPrepared(session.source(), folder, sirilRunDir, keepIntermediates);
                        if (!keepIntermediates) {
                            cleanupIntermediates(session.source(), intermediates, existingDirs, finalPrepared, interaction);
                        } else if (!intermediates.isEmpty()) {
                            interaction.record("Kept intermediate preparation folders (--keep-intermediates)");
                        }
                        entry.put("status", "prepared");
                        entry.put("prepared", finalPrepared.getName());
                        entry.put("frames", files.length);
                        var alignment = interaction.alignment();
                        if (alignment != null && !alignment.excluded().isEmpty()) {
                            entry.put("leftOutByRegistration", alignment.excluded().stream().map(p -> p.getFileName().toString()).toList());
                        }
                        entry.put("decisions", interaction.decisions());
                        return entry;
                    }
                } catch (RedirectImportException redirect) {
                    File redirected = redirect.getNewDirectory();
                    if (redirected != null) intermediates.add(redirected);
                    folder = redirected;
                    converted = false;
                } catch (MixedExposureException mixed) {
                    File largest = FitsImportService.offerToImportLargestExposureGroup(mixed, interaction);
                    if (largest == null) {
                        if (!keepIntermediates) cleanupIntermediates(session.source(), intermediates, existingDirs, null, null);
                        return fail(entry, CliException.INVALID_INPUT, "Mixed exposure times: " + mixed.getMessage());
                    }
                    intermediates.add(largest);
                    folder = largest;
                    converted = false;
                }
            }
            if (!keepIntermediates) cleanupIntermediates(session.source(), intermediates, existingDirs, null, null);
            return fail(entry, CliException.INTERNAL, "The import kept redirecting; stopped after 8 folders.");
        } catch (Exception failure) {
            if (!keepIntermediates) cleanupIntermediates(session.source(), intermediates, existingDirs, null, null);
            entry.put("decisions", interaction.decisions());
            return fail(entry, CliException.EXTERNAL, "Preparation failed: " + failure.getMessage());
        }
    }

    /**
     * Publishes aligned unsigned 16-bit monochrome frames and {@code preparation.json} into a fresh
     * {@code prepared_<timestamp>} folder directly inside {@code sessionSource}. Stages inside a temporary
     * {@code _preparing_<timestamp>} folder first and renames it once complete so an interrupted run can never be
     * mistaken for a completed prepared folder. Moves files when intermediates will be cleaned up, or copies them
     * when {@code keepIntermediates} is true.
     */
    static File publishPrepared(File sessionSource, File alignedFolder, File sirilRunDir, boolean keepIntermediates)
            throws java.io.IOException {
        File staging = eu.startales.spacepixels.util.RunDirectories.create(sessionSource.toPath(), "_preparing_").toFile();
        try {
            File[] alignedFrames = eu.startales.spacepixels.preparation.PreparedFolders.frames(alignedFolder);
            if (alignedFrames.length == 0) {
                throw new java.io.IOException("Alignment produced no frame_*.fit files in " + alignedFolder);
            }
            for (File frame : alignedFrames) {
                Path dest = staging.toPath().resolve(frame.getName());
                if (keepIntermediates) {
                    java.nio.file.Files.copy(frame.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    java.nio.file.Files.move(frame.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            if (sirilRunDir != null) {
                File manifest = new File(sirilRunDir, "preparation.json");
                if (manifest.isFile()) {
                    Path dest = staging.toPath().resolve("preparation.json");
                    if (keepIntermediates) {
                        java.nio.file.Files.copy(manifest.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        java.nio.file.Files.move(manifest.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            String baseName = eu.startales.spacepixels.preparation.PreparedFolders.PREFIX
                    + staging.getName().substring("_preparing_".length());
            Path target = sessionSource.toPath().resolve(baseName);
            for (int n = 2; java.nio.file.Files.exists(target); n++) {
                target = sessionSource.toPath().resolve(baseName + "_" + n);
            }
            java.nio.file.Files.move(staging.toPath(), target);
            return target.toFile();
        } catch (Exception failure) {
            eu.startales.spacepixels.detection.OutputFolders.deleteUnfinished(staging);
            if (failure instanceof java.io.IOException io) throw io;
            throw new java.io.IOException("Could not finalize prepared folder: " + failure.getMessage(), failure);
        }
    }

    /** Deletes intermediate directories created under {@code sessionSource} during this run, never touching pre-existing or final folders. */
    static void cleanupIntermediates(File sessionSource, List<File> intermediates, java.util.Set<Path> existingDirs,
                                     File finalPrepared, CliImportInteraction interaction) {
        if (intermediates == null || intermediates.isEmpty()) return;
        Path root = sessionSource.toPath().toAbsolutePath().normalize();
        Path keep = finalPrepared == null ? null : finalPrepared.toPath().toAbsolutePath().normalize();
        int removed = 0;
        for (int i = intermediates.size() - 1; i >= 0; i--) {
            File dir = intermediates.get(i);
            if (dir == null || !dir.isDirectory()) continue;
            Path path = dir.toPath().toAbsolutePath().normalize();
            if (!path.startsWith(root) || path.equals(root) || path.equals(keep)) continue;
            if (existingDirs != null && existingDirs.contains(path)) continue;
            eu.startales.spacepixels.detection.OutputFolders.deleteUnfinished(dir);
            if (!dir.exists()) removed++;
        }
        if (removed > 0 && interaction != null) {
            interaction.record("Removed " + removed + " intermediate preparation folder" + (removed == 1 ? "" : "s"));
        }
    }

    private static java.util.Set<Path> directSubdirs(File folder) {
        java.util.Set<Path> dirs = new java.util.HashSet<>();
        File[] children = folder == null ? null : folder.listFiles(File::isDirectory);
        if (children != null) {
            for (File child : children) dirs.add(child.toPath().toAbsolutePath().normalize());
        }
        return dirs;
    }

    /** A failure's message, with its type when the message alone would not say what happened. */
    private static String describe(Object cause) {
        if (!(cause instanceof Throwable t)) return cause == null ? "no solution found" : cause.toString();
        for (Throwable c = t; c != null; c = c.getCause())
            if (c instanceof java.net.ConnectException) return "could not connect to the solver" + (c.getMessage() == null ? "" : " (" + c.getMessage() + ")");
        return t.getMessage() == null || t.getMessage().isBlank() ? t.getClass().getSimpleName() : t.getMessage();
    }

    /** The solver's name as {@code --solver} spells it. */
    static String solverName(PlateSolveService.Solver solver) {
        return switch (solver) {
            case ASTAP -> "astap";
            case ASTROMETRY_NET -> "astrometry-net";
            case LOCAL_SOLVER -> "local";
        };
    }

    /**
     * Plate solves the prepared frames (one frame; the solvers are tried in the given order until one solves it), fetches the Gaia catalogue with the
     * photometry check, fits the plate correction, and fetches the known asteroids and comets to the frames' depth for
     * the workspace's site. A step whose product exists is skipped; predictions shallower than the frames reach are
     * fetched again.
     */
    static Map<String, Object> solve(WorkspaceSession session, AppConfig config, List<PlateSolveService.Solver> solvers, PrintStream log) {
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
                List<String> attempts = new ArrayList<>();
                String solved = null;
                for (PlateSolveService.Solver solver : solvers) {
                    log.println(session.name() + ": plate solving " + target.getFileName() + " with " + solverName(solver));
                    long start = System.currentTimeMillis();
                    try (PlateSolveService service = new PlateSolveService(config)) {
                        PlateSolveOperation operation = service.startSolve(target.getFilePath(), solver, p -> {
                            if (p != null && p.message() != null) log.println("  " + p.message());
                        });
                        PlateSolveOperation.Outcome outcome = operation.completion().toCompletableFuture().get();
                        if (outcome.result() == null || !outcome.result().isSuccess()) {
                            String reason = outcome.result() == null ? describe(outcome.cause())
                                    : outcome.result().getFailureReason() != null ? outcome.result().getFailureReason()
                                    : outcome.result().getWarning() != null ? "no solution found (" + outcome.result().getWarning() + ")"
                                    : "no solution found";
                            attempts.add(solverName(solver) + ": failed: " + reason);
                            log.println(session.name() + ": " + solverName(solver) + " failed: " + reason);
                            continue;
                        }
                        try {
                            service.updateFitsHeaderWithWCS(target.getFilePath(), outcome.result().getSolveInformation());
                        } finally {
                            service.cleanupSolveArtifacts(target.getFilePath(), outcome.result());
                        }
                        solved = "solved " + target.getFileName() + " with " + solverName(solver) + " in " + (System.currentTimeMillis() - start) / 1000 + " s";
                        attempts.add(solverName(solver) + ": solved");
                        break;
                    } catch (Exception failure) {
                        String reason = describe(failure.getCause() != null ? failure.getCause() : failure);
                        attempts.add(solverName(solver) + ": failed: " + reason);
                        log.println(session.name() + ": " + solverName(solver) + " failed: " + reason);
                    }
                }
                if (attempts.size() > 1) steps.put("solverAttempts", attempts);
                if (solved == null) {
                    steps.put("plateSolution", "failed with " + String.join(", ", solvers.stream().map(SessionSteps::solverName).toList()));
                    return fail(entry, CliException.EXTERNAL, "Plate solving failed.");
                }
                steps.put("plateSolution", solved);
                files = read(prepared);
            } else {
                steps.put("plateSolution", "existing");
            }

            SkyCatalogueClient client = new SkyCatalogueClient(config);
            SkyCatalogue catalogue = SkyCatalogueStore.load(prepared);
            if (catalogue == null || catalogue.stars == null || catalogue.stars.isEmpty()) {
                SkyField field = SkyField.ofFrames(files);
                log.println(session.name() + ": Gaia catalogue " + field.sizeText() + " to G " + config.skyCatalogueStarMagnitude());
                catalogue = client.fetch(field, config.skyCatalogueStarMagnitude(), (n, total, text) -> log.println("  " + text));
                if (catalogue != null) steps.put("skyCatalogueSeconds", FetchStep.secondsByStep(catalogue.fetchSteps));
                if (catalogue == null || catalogue.isEmpty() || (catalogue.stars.isEmpty() && !catalogue.problems.isEmpty())) {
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
            // An empty source marks a fetch whose field search failed (saved by earlier versions): fetch it again.
            boolean savedFailed = saved != null && "".equals(saved.source);
            if (saved == null || savedFailed || saved.magnitudeLimit < query.magnitudeLimit() - 0.05) {
                log.println(String.format(Locale.US, "%s: known asteroids and comets to V %.1f", session.name(), query.magnitudeLimit()));
                SolarSystemObjects objects = new SolarSystemClient().fetch(query, text -> log.println("  " + text));
                steps.put("solarSystemSeconds", FetchStep.secondsByStep(objects.fetchSteps));
                if (objects.source == null || objects.source.isEmpty()) {
                    // As the window does: without the field search the list is incomplete, so the saved one is kept.
                    steps.put("solarSystem", "failed: " + (objects.problems.isEmpty() ? "JPL did not answer." : String.join(" ", objects.problems))
                            + (saved == null || savedFailed ? "" : String.format(Locale.US, " (predictions to V %.1f kept)", saved.magnitudeLimit)));
                    return fail(entry, CliException.EXTERNAL, "The known asteroids and comets could not be fetched; run solve again later.");
                }
                SolarSystemStore.save(prepared, objects);
                if (!objects.problems.isEmpty()) steps.put("solarSystemProblems", objects.problems);
                steps.put("solarSystem", String.format(Locale.US, "fetched to V %.1f: %d objects%s", objects.magnitudeLimit,
                        objects.bodies == null ? 0 : objects.bodies.size(), saved == null ? "" : savedFailed ? " (replacing a failed fetch)"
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
     * Runs detection directly on a single folder without a workspace, converting supported inputs (XISF, compressed
     * FITS, 32-bit and colour FITS) when {@code inputPreparation} allows it, using the same detection operation and
     * policies as the window and Java API. Saved sidecars in the detected folder (sky catalogue, plate correction,
     * known asteroids and comets, excluded areas) are used automatically.
     */
    static int detectFolder(File folder, String profilePath, String requestedSearch, AutoTuneProfile autoTune,
                            eu.startales.spacepixels.tools.RunArguments.Report report,
                            java.util.function.Function<String, String> runOptions,
                            eu.startales.spacepixels.api.InputPreparationMode inputPreparation,
                            eu.startales.spacepixels.api.NegativeValueHandling negativeValues,
                            eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outliers,
                            eu.startales.spacepixels.config.DetectionPolicies policies,
                            Map<String, Object> document, PrintStream log) throws Exception {
        if (!folder.exists() || !folder.isDirectory()) {
            throw new CliException(CliException.INVALID_INPUT, "Not a folder: " + folder);
        }
        SpacePixelsDetectionProfile profile = loadDirectProfile(profilePath);
        AppConfig appConfig = eu.startales.spacepixels.config.ApplicationSettings.loadDefault().getConfig().copy();
        VisualizationSettings baseVis = runOptions.apply("visualization") != null
                ? VisualizationSettings.defaults() : loadSavedVisualization(log);
        VisualizationSettings visualization = eu.startales.spacepixels.tools.RunArguments.visualization(runOptions, baseVis);
        DetectionRunOptions options = eu.startales.spacepixels.tools.RunArguments.apply(
                DetectionRunOptions.capture(appConfig, profile.getAutoTuneMaxCandidateFrames())
                        .withVisualization(visualization.withVariableStarReportOptions(profile.getVariableStarReportOptions())),
                runOptions);
        String search = requestedSearch != null ? requestedSearch : searchName(profile.getDetectionConfig().effectiveFaintMoverMode());
        DetectionConfig detection = detectionFor(profile, search);
        document.put("folder", folder.getAbsolutePath());
        document.put("search", search);
        try {
            log.println(folder.getName() + ": detecting (" + search + ", Auto-Tune " + (autoTune == null ? "off" : autoTune) + ")");
            SpacePixelsPipelineResult result = runPipeline(folder, detection, profile, options, autoTune, report,
                    inputPreparation, negativeValues, outliers, policies, log);
            document.put("preparedFolder", result.getPreparedInputDirectory().getAbsolutePath());
            document.put("inputWasPrepared", result.isInputWasPrepared());
            recordRunDetails(document, result, autoTune, log);
            document.put("status", "detected");
            return CliException.OK;
        } catch (Exception failure) {
            String stopped = stoppedStage(failure);
            if (stopped != null) {
                document.put("status", "stopped");
                document.put("stage", stopped);
                document.put("problem", failure.getMessage());
                return CliException.INVALID_INPUT;
            }
            document.put("status", "failed");
            document.put("problem", "Detection failed: " + failure.getMessage());
            return CliException.INTERNAL;
        }
    }

    private static SpacePixelsDetectionProfile loadDirectProfile(String profilePath) throws Exception {
        File file;
        if (profilePath != null) {
            file = new File(profilePath);
            if (!file.isFile()) throw new CliException(CliException.INVALID_INPUT, "Detection profile not found: " + file);
        } else {
            file = new File(System.getProperty("user.home"), eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
            if (!file.isFile()) {
                return new SpacePixelsDetectionProfile(new DetectionConfig(), SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES);
            }
        }
        try (var reader = java.nio.file.Files.newBufferedReader(file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
            return eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO.load(reader);
        }
    }

    private static VisualizationSettings loadSavedVisualization(PrintStream log) {
        File file = new File(System.getProperty("user.home"), eu.startales.spacepixels.config.SpacePixelsVisualizationPreferencesIO.DEFAULT_FILENAME);
        if (!file.isFile()) return VisualizationSettings.defaults();
        try (var reader = java.nio.file.Files.newBufferedReader(file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
            return eu.startales.spacepixels.config.SpacePixelsVisualizationPreferencesIO.load(reader).applyTo(VisualizationSettings.defaults());
        } catch (Exception unreadable) {
            log.println("Failed to load visualization preferences: " + unreadable.getMessage());
            return VisualizationSettings.defaults();
        }
    }

    /** Populates Auto-Tune, masks, warnings, stage outcomes and report summary/path on a run output map. */
    private static void recordRunDetails(Map<String, Object> target, SpacePixelsPipelineResult result,
                                         AutoTuneProfile autoTune, PrintStream log) {
        var tuneOutcome = result.getStageOutcome("auto-tune");
        if (tuneOutcome != null && tuneOutcome.status().equals("fallback")) {
            log.println("  Auto-Tune failed (" + tuneOutcome.message() + "); detected with the profile as given");
            target.put("autoTune", "failed, ran with the profile as given: " + tuneOutcome.message());
        } else {
            target.put("autoTune", autoTune == null ? "off" : autoTune.name().toLowerCase(Locale.ROOT));
        }
        var masks = result.getStageOutcome("masks");
        if (masks != null && masks.message() != null && !masks.status().equals("skipped")) {
            target.put("dataQualityMasks", masks.message());
        }
        if (result.hasCalibrationWarning()) target.put("warning", result.getCalibrationWarning());
        List<Map<String, Object>> stages = new java.util.ArrayList<>();
        for (var stage : result.getStageOutcomes()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("stage", stage.stage());
            item.put("status", stage.status());
            if (stage.message() != null) item.put("message", stage.message());
            stages.add(item);
        }
        target.put("stages", stages);
        if (result.getExportDirectory() != null) {
            target.putAll(ReportSummary.of(result.getExportDirectory()));
            target.put("reportFile", result.getReportFile() == null ? null : result.getReportFile().getAbsolutePath());
        } else {
            target.put("report", null);
            target.put("reportFile", null);
        }
    }

    /**
     * Runs detection with the workspace's profile (or {@code profileOverride} when given) in one pass ({@code off},
     * {@code point}, {@code trailed} or {@code both}; when {@code requestedSearch} is null, follows the profile's
     * faint-mover mode), auto-tuned when asked, through the Java API and so the shared detection operation.
     */
    static Map<String, Object> detect(WorkspaceSession session, Workspace workspace, String profileOverride, String requestedSearch,
                                      AutoTuneProfile autoTune, eu.startales.spacepixels.tools.RunArguments.Report report,
                                      java.util.function.Function<String, String> runOptions,
                                      eu.startales.spacepixels.api.InputPreparationMode inputPreparation,
                                      eu.startales.spacepixels.api.NegativeValueHandling negativeValues,
                                      eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outliers, boolean again,
                                      eu.startales.spacepixels.config.DetectionPolicies policies, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        File prepared = session.prepared();
        if (prepared == null) return fail(entry, CliException.NEEDS_OPTION,
                "Not prepared yet: run 'prepare' first (or use 'detect --folder <dir>' for an already-aligned folder).");
        int frames = WorkspaceSession.imageFiles(prepared).length;
        int minimum = workspace.settings().minimumFrames;
        if (frames < minimum) {
            entry.put("status", "skipped");
            entry.put("reason", frames + " frames, fewer than the workspace's minimum of " + minimum);
            return entry;
        }
        try {
            SpacePixelsDetectionProfile profile = profileOverride != null ? loadDirectProfile(profileOverride) : workspace.profile();
            AppConfig config = workspace.config();
            DetectionRunOptions options = runOptions(profile, config, runOptions);
            String search = requestedSearch != null ? requestedSearch : searchName(profile.getDetectionConfig().effectiveFaintMoverMode());
            DetectionConfig detection = detectionFor(profile, search);
            RunRecord requested = RunRecord.of(prepared, search, autoTune, detection, options, report);
            String existing = again ? null : upToDate(session, requested, policies);
            if (existing != null) {
                entry.put("upToDate", Map.of(search, existing));
                entry.put("status", "already detected");
                return entry;
            }
            log.println(session.name() + ": detecting (" + search + ", Auto-Tune " + (autoTune == null ? "off" : autoTune) + ")");
            Map<String, Object> run = new LinkedHashMap<>();
            run.put("search", search);
            SpacePixelsPipelineResult result = runPipeline(prepared, detection, profile, options, autoTune, report,
                    eu.startales.spacepixels.api.InputPreparationMode.FAIL_IF_NOT_READY, negativeValues, outliers, policies, log);
            if (result.getExportDirectory() != null) {
                RunRecord.of(prepared, search, autoTune, detection, options, report)
                        .withOutcomes(result)
                        .write(result.getExportDirectory());
            }
            recordRunDetails(run, result, autoTune, log);
            if (run.containsKey("dataQualityMasks")) entry.put("dataQualityMasks", run.remove("dataQualityMasks"));
            entry.put("status", "detected");
            entry.put("runs", List.of(run));
            return entry;
        } catch (Exception failure) {
            String stopped = stoppedStage(failure);
            if (stopped != null) {
                fail(entry, CliException.INVALID_INPUT, failure.getMessage());
                entry.put("status", "stopped");
                entry.put("stage", stopped);
                return entry;
            }
            return fail(entry, CliException.INTERNAL, "Detection failed: " + failure.getMessage());
        }
    }

    /** The lower-case hyphenated stage name if {@code failure} was a policy stop, or null. */
    private static String stoppedStage(Throwable failure) {
        if (failure instanceof eu.startales.spacepixels.api.SpacePixelsPipelineException pipeline
                && pipeline.getStoppedStage() != null) {
            return pipeline.getStoppedStage();
        }
        if (failure.getCause() instanceof eu.startales.spacepixels.detection.DetectionOperation.StoppedException stopped) {
            return stopped.stage().name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
        return null;
    }

    /** The CLI search name for a {@link DetectionConfig#faintMoverMode} value. */
    static String searchName(int faintMoverMode) {
        return switch (faintMoverMode) {
            case DetectionConfig.FAINT_MOVERS_OFF -> "off";
            case DetectionConfig.FAINT_MOVERS_TRAIL -> "trailed";
            case DetectionConfig.FAINT_MOVERS_BOTH -> "both";
            default -> "point";
        };
    }

    /** The {@link DetectionConfig#faintMoverMode} value for a CLI search name. */
    static int faintMoverMode(String search) {
        return switch (search) {
            case "off" -> DetectionConfig.FAINT_MOVERS_OFF;
            case "trailed" -> DetectionConfig.FAINT_MOVERS_TRAIL;
            case "both" -> DetectionConfig.FAINT_MOVERS_BOTH;
            default -> DetectionConfig.FAINT_MOVERS_POINT;
        };
    }

    /** The profile's settings with its faint-mover mode set to {@code search}. */
    static DetectionConfig detectionFor(SpacePixelsDetectionProfile profile, String search) {
        DetectionConfig detection = profile.getDetectionConfig().clone();
        detection.faintMoverMode = faintMoverMode(search);
        return detection;
    }

    /**
     * The latest report folder name that can stand for {@code requested} under {@code policies} (or null): recorded by
     * a run with the same settings, compute, visualization, site and input metadata fingerprint (frames, data-quality
     * masks, {@code preparation.json}, excluded areas, sky catalogue, plate correction, and when known-object
     * predictions were fetched — objects added later by {@code identify} do not invalidate reports), a report at least
     * as full, completed faint-mover search(es), and stage outcomes compatible with the requested policies (a warned
     * quality/mask or Auto-Tune fallback run is not reused under {@code stop}).
     */
    static String upToDate(WorkspaceSession session, RunRecord requested,
                           eu.startales.spacepixels.config.DetectionPolicies policies) {
        String latest = null;
        for (File report : session.reports()) {
            RunRecord recorded = RunRecord.read(report);
            if (recorded == null || !recorded.searchCompleted(report)) continue;
            if (recorded.satisfies(requested, policies)) latest = report.getName();   // oldest first: the latest wins
        }
        return latest;
    }

    /**
     * What a detect run asked for and how its policy-governed stages turned out, saved beside its report as
     * {@value #FILE_NAME}: a later request reuses the report only when it asks for the same search, Auto-Tune level
     * and candidate frame limit, profile settings, compute, visualization/report choices, site, and input metadata
     * fingerprint, for a report no fuller than this one ({@code data} is satisfied by {@code data} or {@code html},
     * {@code html} only by {@code html}; {@code none} never reuses), and when recorded warnings/fallbacks do not
     * violate the current policies.
     */
    record RunRecord(int version, String search, String autoTune, int autoTuneMaxCandidateFrames, String profile,
                     String gpuMode, String gpuDevice, String report, String visualization, String site, String inputs,
                     boolean qualityWarned, boolean maskWarned, boolean autoTuneFallback) {
        static final int CURRENT_VERSION = 2;
        static final String FILE_NAME = "run.json";
        private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder()
                .serializeSpecialFloatingPointValues().create();

        static RunRecord of(File prepared, String search, AutoTuneProfile autoTune, DetectionConfig detection,
                            DetectionRunOptions options, eu.startales.spacepixels.tools.RunArguments.Report report) {
            return new RunRecord(CURRENT_VERSION, search, autoTune == null ? "off" : autoTune.name().toLowerCase(Locale.ROOT),
                    options.autoTuneMaxCandidateFrames(), fingerprint(GSON.toJson(detection)), options.gpuMode(),
                    options.gpuDeviceId(), report.name().toLowerCase(Locale.ROOT),
                    visualizationFingerprint(options.visualization()), siteFingerprint(options),
                    inputsFingerprint(prepared), false, false, false);
        }

        /** Copy with the run's recorded policy-governed stage outcomes. */
        RunRecord withOutcomes(SpacePixelsPipelineResult result) {
            if (result == null) return this;
            var quality = result.getStageOutcome("quality-warning");
            boolean qWarn = result.hasCalibrationWarning() || (quality != null && "warned".equals(quality.status()));
            var masks = result.getStageOutcome("masks");
            boolean mWarn = masks != null && "warned".equals(masks.status());
            var tune = result.getStageOutcome("auto-tune");
            boolean tFallback = tune != null && "fallback".equals(tune.status());
            return withOutcomes(qWarn, mWarn, tFallback);
        }

        RunRecord withOutcomes(boolean qualityWarned, boolean maskWarned, boolean autoTuneFallback) {
            return new RunRecord(version, search, autoTune, autoTuneMaxCandidateFrames, profile, gpuMode, gpuDevice,
                    report, visualization, site, inputs, qualityWarned, maskWarned, autoTuneFallback);
        }

        /** Whether this report can stand for {@code request} under {@code policies}. */
        boolean satisfies(RunRecord request, eu.startales.spacepixels.config.DetectionPolicies policies) {
            if (request.report().equals("none")) return false;
            if (version != CURRENT_VERSION || request.version() != CURRENT_VERSION) return false;
            boolean fullEnough = request.report().equals("data") ? !report.equals("none") : report.equals("html");
            if (!fullEnough) return false;
            if (!search.equals(request.search())
                    || !autoTune.equals(request.autoTune())
                    || autoTuneMaxCandidateFrames != request.autoTuneMaxCandidateFrames()
                    || !profile.equals(request.profile())
                    || !gpuMode.equals(request.gpuMode())
                    || !gpuDevice.equals(request.gpuDevice())
                    || !java.util.Objects.equals(visualization, request.visualization())
                    || !java.util.Objects.equals(site, request.site())
                    || !java.util.Objects.equals(inputs, request.inputs())) {
                return false;
            }
            var p = policies == null ? eu.startales.spacepixels.config.DetectionPolicies.defaults() : policies;
            if (p.onQualityWarning() == eu.startales.spacepixels.config.DetectionPolicies.OnQualityWarning.STOP && qualityWarned) return false;
            if (p.onMaskError() == eu.startales.spacepixels.config.DetectionPolicies.OnMaskError.STOP && maskWarned) return false;
            if (p.onAutoTuneError() == eu.startales.spacepixels.config.DetectionPolicies.OnAutoTuneError.STOP && autoTuneFallback) return false;
            return true;
        }

        /** Fast metadata-only fingerprint of all image files in the prepared folder, sidecars, registration manifest and data-quality masks. */
        static String inputsFingerprint(File prepared) {
            if (prepared == null) return "";
            StringBuilder sb = new StringBuilder();
            for (File frame : WorkspaceSession.imageFiles(prepared)) {
                sb.append("f:").append(frame.getName()).append('|').append(frame.length()).append('|').append(frame.lastModified()).append('\n');
            }
            for (String sidecar : new String[]{ExcludedAreas.FILE_NAME, SkyCatalogue.FILE_NAME, PlateSolutionCorrection.FILE_NAME}) {
                File f = new File(prepared, sidecar);
                if (f.isFile()) sb.append("s:").append(sidecar).append('|').append(f.length()).append('|').append(f.lastModified()).append('\n');
            }
            File manifest = new File(prepared, "preparation.json");
            if (!manifest.isFile() && prepared.getAbsoluteFile().getParentFile() != null) {
                manifest = new File(prepared.getAbsoluteFile().getParentFile(), "preparation.json");
            }
            if (manifest.isFile()) {
                sb.append("p:").append(manifest.length()).append('|').append(manifest.lastModified()).append('\n');
            }
            sb.append("sso:").append(predictionsFetched(prepared)).append('\n');
            List<File> maskFolders = DataQualityAreas.maskFolders(prepared);
            for (int i = 0; i < maskFolders.size(); i++) {
                File[] files = maskFolders.get(i).listFiles(File::isFile);
                if (files == null) continue;
                java.util.Arrays.sort(files);
                for (File m : files) {
                    sb.append("m").append(i).append(':').append(m.getName()).append('|').append(m.length()).append('|').append(m.lastModified()).append('\n');
                }
            }
            return fingerprint(sb.toString());
        }

        private static String visualizationFingerprint(VisualizationSettings vis) {
            return fingerprint(GSON.toJson(vis) + "|" + java.util.Objects.toString(vis.getReportStyleFile(), ""));
        }

        private static String siteFingerprint(DetectionRunOptions options) {
            return fingerprint(options.observatoryCode() + "|" + options.siteLatitude() + "|"
                    + options.siteLongitude() + "|" + options.siteAltitude());
        }

        /** Whether the report's requested faint-mover search(es) completed (or were off): a skipped or partial search runs again. */
        boolean searchCompleted(File reportFolder) {
            if ("off".equals(search)) return true;
            try {
                var data = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                        new File(reportFolder, "report-data.json").toPath(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                return switch (search) {
                    case "both" -> completed(data, "faintMoverSearch") && completed(data, "trailedFaintMoverSearch");
                    case "trailed" -> data.has("trailedFaintMoverSearch") && !data.get("trailedFaintMoverSearch").isJsonNull()
                            ? completed(data, "trailedFaintMoverSearch") : completed(data, "faintMoverSearch");
                    default -> completed(data, "faintMoverSearch");
                };
            } catch (Exception unreadable) {
                return false;
            }
        }

        private static boolean completed(com.google.gson.JsonObject data, String key) {
            if (!data.has(key) || !data.get(key).isJsonObject()) return false;
            var status = data.getAsJsonObject(key).get("status");
            return status != null && status.getAsString().equals("completed");
        }

        void write(File reportFolder) throws java.io.IOException {
            java.nio.file.Files.writeString(new File(reportFolder, FILE_NAME).toPath(), GSON.toJson(this),
                    java.nio.charset.StandardCharsets.UTF_8);
        }

        /** The record beside a report, or null (reports from before records, or unreadable). */
        static RunRecord read(File reportFolder) {
            File file = new File(reportFolder, FILE_NAME);
            if (!file.isFile()) return null;
            try {
                RunRecord record = GSON.fromJson(java.nio.file.Files.readString(file.toPath(), java.nio.charset.StandardCharsets.UTF_8), RunRecord.class);
                return record == null || record.search() == null || record.report() == null || record.profile() == null
                        || record.autoTune() == null || record.gpuMode() == null || record.gpuDevice() == null ? null : record;
            } catch (Exception unreadable) {
                return null;
            }
        }

        private static String fingerprint(String text) {
            try {
                byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return java.util.HexFormat.of().formatHex(digest, 0, 12);
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    /** When the session's predictions were fetched, else when their file was written; 0 without predictions. */
    private static long predictionsFetched(File prepared) {
        File file = new File(prepared, SolarSystemObjects.FILE_NAME);
        if (!file.isFile()) return 0;
        SolarSystemObjects saved = SolarSystemStore.load(prepared);
        if (saved != null && saved.fetchedAtUtc != null) {
            try {
                return java.time.Instant.parse(saved.fetchedAtUtc).toEpochMilli();
            } catch (java.time.format.DateTimeParseException unreadable) {
                // the file's time below
            }
        }
        return file.lastModified();
    }

    /**
     * The run options for this invocation: the user's settings with the workspace's site, the built-in rendering
     * choices or the {@code --visualization} file over them, the profile's variable-star choices, and the explicit
     * GPU, card and site options.
     */
    private static DetectionRunOptions runOptions(SpacePixelsDetectionProfile profile, AppConfig config,
                                                  java.util.function.Function<String, String> runOptions) throws Exception {
        VisualizationSettings visualization = eu.startales.spacepixels.tools.RunArguments.visualization(runOptions, VisualizationSettings.defaults());
        return eu.startales.spacepixels.tools.RunArguments.apply(DetectionRunOptions.capture(config, profile.getAutoTuneMaxCandidateFrames())
                .withVisualization(visualization.withVariableStarReportOptions(profile.getVariableStarReportOptions())), runOptions);
    }

    private static SpacePixelsPipelineResult runPipeline(File folder, DetectionConfig detection, SpacePixelsDetectionProfile profile,
                                                         DetectionRunOptions options, AutoTuneProfile autoTune,
                                                         eu.startales.spacepixels.tools.RunArguments.Report report,
                                                         eu.startales.spacepixels.api.InputPreparationMode inputPreparation,
                                                         eu.startales.spacepixels.api.NegativeValueHandling negativeValues,
                                                         eu.startales.spacepixels.fits.ImageScaling.OutlierHandling outliers,
                                                         eu.startales.spacepixels.config.DetectionPolicies policies,
                                                         PrintStream log) throws Exception {
        eu.startales.spacepixels.api.SpacePixelsProgressListener progress = eu.startales.spacepixels.util.DebugOutput.isEnabled()
                ? new eu.startales.spacepixels.api.SpacePixelsProgressListener() {
                    private int lastPercent = -1;
                    private String lastMessage = "";
                    @Override public synchronized void onProgress(int percentage, String message) {
                        if (percentage != lastPercent || !java.util.Objects.equals(message, lastMessage)) {
                            log.printf(Locale.US, "[Pipeline %3d%%] %s%n", percentage, message);
                            lastPercent = percentage;
                            lastMessage = message;
                        }
                    }
                } : null;
        SpacePixelsPipelineRequest request = SpacePixelsPipelineRequest.builder(folder)
                .detectionConfig(detection)
                .runOptions(options)
                .autoTuneProfile(autoTune)
                .autoTuneMaxCandidateFrames(profile.getAutoTuneMaxCandidateFrames())
                .variableStarReportOptions(profile.getVariableStarReportOptions())
                .inputPreparationMode(inputPreparation)
                .negativeValueHandling(negativeValues)
                .outlierHandling(outliers)
                .generateReport(report != eu.startales.spacepixels.tools.RunArguments.Report.NONE)
                .reportDataOnly(report == eu.startales.spacepixels.tools.RunArguments.Report.DATA)
                .policies(policies)
                .progressListener(progress)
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
