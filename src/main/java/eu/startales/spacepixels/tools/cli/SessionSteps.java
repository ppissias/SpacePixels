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
            // An empty source marks a fetch whose field search failed (saved by earlier versions): fetch it again.
            boolean savedFailed = saved != null && "".equals(saved.source);
            if (saved == null || savedFailed || saved.magnitudeLimit < query.magnitudeLimit() - 0.05) {
                log.println(String.format(Locale.US, "%s: known asteroids and comets to V %.1f", session.name(), query.magnitudeLimit()));
                SolarSystemObjects objects = new SolarSystemClient().fetch(query, text -> log.println("  " + text));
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
     * Runs detection with the workspace's profile for each search (point faint movers, short-trail faint movers, or
     * both), auto-tuned when asked, through the Java API and so the shared detection operation: it applies the frames'
     * data-quality masks, the quality check and Auto-Tune under {@code policies}, and each run's {@code stages} list
     * what every stage did (an Auto-Tune that failed under {@code USE_PROFILE} is a fallback with its reason). A run
     * that a policy stops fails the session with status {@code stopped}. Sessions below the workspace's frame minimum
     * are skipped. Unless {@code again}, a search is not run again when the session has a report of it newer than
     * everything detection reads (see {@link #upToDate}), so an interrupted run resumes where it stopped.
     */
    static Map<String, Object> detect(WorkspaceSession session, Workspace workspace, List<String> searches,
                                      AutoTuneProfile autoTune, eu.startales.spacepixels.tools.RunArguments.Report report,
                                      java.util.function.Function<String, String> runOptions, boolean again,
                                      eu.startales.spacepixels.config.DetectionPolicies policies, PrintStream log) {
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
            SpacePixelsDetectionProfile profile = workspace.profile();
            AppConfig config = workspace.config();
            DetectionRunOptions options = runOptions(profile, config, runOptions);
            Map<String, RunRecord> requested = new LinkedHashMap<>();
            for (String search : searches) requested.put(search, RunRecord.of(search, autoTune, detectionFor(profile, search), options, report));
            Map<String, String> done = again ? Map.of() : upToDate(session, workspace, requested);
            Map<String, String> kept = new LinkedHashMap<>();
            for (String search : searches) if (done.containsKey(search)) kept.put(search, done.get(search));
            if (!kept.isEmpty()) entry.put("upToDate", kept);
            if (kept.size() == searches.size()) {
                entry.put("status", "already detected");
                return entry;
            }
            List<Map<String, Object>> runs = new java.util.ArrayList<>();
            for (String search : searches) {
                if (kept.containsKey(search)) continue;
                DetectionConfig detection = detectionFor(profile, search);
                log.println(session.name() + ": detecting (" + search + ", Auto-Tune " + (autoTune == null ? "off" : autoTune) + ")");
                Map<String, Object> run = new LinkedHashMap<>();
                run.put("search", search);
                SpacePixelsPipelineResult result = runPipeline(prepared, detection, profile, options, autoTune, report, policies);
                if (result.getExportDirectory() != null) requested.get(search).write(result.getExportDirectory());
                var tuneOutcome = result.getStageOutcome("auto-tune");
                if (tuneOutcome != null && tuneOutcome.status().equals("fallback")) {
                    log.println("  Auto-Tune failed (" + tuneOutcome.message() + "); detected with the profile as given");
                    run.put("autoTune", "failed, ran with the profile as given: " + tuneOutcome.message());
                } else {
                    run.put("autoTune", autoTune == null ? "off" : autoTune.name().toLowerCase(Locale.ROOT));
                }
                var masks = result.getStageOutcome("masks");
                if (masks != null && masks.message() != null && !masks.status().equals("skipped")) {
                    entry.put("dataQualityMasks", masks.message());
                }
                if (result.hasCalibrationWarning()) run.put("warning", result.getCalibrationWarning());
                List<Map<String, Object>> stages = new java.util.ArrayList<>();
                for (var stage : result.getStageOutcomes()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("stage", stage.stage());
                    item.put("status", stage.status());
                    if (stage.message() != null) item.put("message", stage.message());
                    stages.add(item);
                }
                run.put("stages", stages);
                if (result.getExportDirectory() != null) run.putAll(ReportSummary.of(result.getExportDirectory()));
                else run.put("report", null);
                runs.add(run);
            }
            entry.put("status", "detected");
            entry.put("runs", runs);
            return entry;
        } catch (Exception failure) {
            if (failure.getCause() instanceof eu.startales.spacepixels.detection.DetectionOperation.StoppedException stopped) {
                fail(entry, CliException.INVALID_INPUT, stopped.getMessage());
                entry.put("status", "stopped");
                entry.put("stage", stopped.stage().name().toLowerCase(Locale.ROOT).replace('_', '-'));
                return entry;
            }
            return fail(entry, CliException.INTERNAL, "Detection failed: " + failure.getMessage());
        }
    }

    /** The profile's settings for one search: the point or the short-trail faint-mover search. */
    private static DetectionConfig detectionFor(SpacePixelsDetectionProfile profile, String search) {
        DetectionConfig detection = profile.getDetectionConfig().clone();
        detection.enableTrailedFaintMoverSearch = "trailed".equals(search);
        return detection;
    }

    /**
     * The searches ({@code point}, {@code trailed}) whose latest report can stand for the requested run: newer than
     * everything detection reads (the detection profile, and the session's excluded areas, sky catalogue, plate
     * correction and known-object predictions, when they were fetched: objects added later by {@code identify} do not
     * make reports out of date, since those reports have their identifications already), recorded by a run that asked
     * for the same ({@link RunRecord}: search, Auto-Tune level, profile settings, compute, and a report at least as
     * full), and whose faint-mover search completed. Each maps to that report's folder name.
     */
    static Map<String, String> upToDate(WorkspaceSession session, Workspace workspace, Map<String, RunRecord> requested) {
        File prepared = session.prepared();
        long inputs = workspace.profileFile().lastModified();
        for (String name : new String[]{ExcludedAreas.FILE_NAME, SkyCatalogue.FILE_NAME, PlateSolutionCorrection.FILE_NAME})
            inputs = Math.max(inputs, new File(prepared, name).lastModified());
        inputs = Math.max(inputs, predictionsFetched(prepared));
        Map<String, String> done = new LinkedHashMap<>();
        for (File report : session.reports()) {
            if (new File(report, "report-data.json").lastModified() <= inputs) continue;
            RunRecord recorded = RunRecord.read(report);
            if (recorded == null || !recorded.searchCompleted(report)) continue;
            RunRecord request = requested.get(recorded.search());
            if (request != null && recorded.satisfies(request)) done.put(recorded.search(), report.getName());   // oldest first: the latest wins
        }
        return done;
    }

    /**
     * What a detect run asked for, saved beside its report as {@value #FILE_NAME}: a later request reuses the report only
     * when it asks for the same search, Auto-Tune level, profile settings ({@code profile}: a fingerprint of the
     * settings the search ran from) and compute, and for a report no fuller than this one ({@code data} is satisfied by
     * {@code data} or {@code html}, {@code html} only by {@code html}; {@code none} never reuses).
     */
    record RunRecord(int version, String search, String autoTune, String profile, String gpuMode, String gpuDevice, String report) {
        static final String FILE_NAME = "run.json";
        private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder()
                .serializeSpecialFloatingPointValues().create();

        static RunRecord of(String search, AutoTuneProfile autoTune, DetectionConfig detection, DetectionRunOptions options,
                            eu.startales.spacepixels.tools.RunArguments.Report report) {
            return new RunRecord(1, search, autoTune == null ? "off" : autoTune.name().toLowerCase(Locale.ROOT),
                    fingerprint(GSON.toJson(detection)), options.gpuMode(), options.gpuDeviceId(),
                    report.name().toLowerCase(Locale.ROOT));
        }

        /** Whether this report can stand for {@code request}. */
        boolean satisfies(RunRecord request) {
            if (request.report().equals("none")) return false;
            boolean fullEnough = request.report().equals("data") ? !report.equals("none") : report.equals("html");
            return fullEnough && version == request.version() && search.equals(request.search())
                    && autoTune.equals(request.autoTune()) && profile.equals(request.profile())
                    && gpuMode.equals(request.gpuMode()) && gpuDevice.equals(request.gpuDevice());
        }

        /** Whether the report's faint-mover search completed (or was off): a skipped or partial search is done again. */
        boolean searchCompleted(File reportFolder) {
            try {
                var data = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                        new File(reportFolder, "report-data.json").toPath(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                if (!data.has("faintMoverSearch") || data.get("faintMoverSearch").isJsonNull()) return true;
                var status = data.getAsJsonObject("faintMoverSearch").get("status");
                return status != null && status.getAsString().equals("completed");
            } catch (Exception unreadable) {
                return false;
            }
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
                return record == null || record.search() == null || record.report() == null || record.profile() == null ? null : record;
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
                                                         eu.startales.spacepixels.config.DetectionPolicies policies) throws Exception {
        SpacePixelsPipelineRequest request = SpacePixelsPipelineRequest.builder(folder)
                .detectionConfig(detection)
                .runOptions(options)
                .autoTuneProfile(autoTune)
                .autoTuneMaxCandidateFrames(profile.getAutoTuneMaxCandidateFrames())
                .variableStarReportOptions(profile.getVariableStarReportOptions())
                .inputPreparationMode(eu.startales.spacepixels.api.InputPreparationMode.FAIL_IF_NOT_READY)
                .generateReport(report != eu.startales.spacepixels.tools.RunArguments.Report.NONE)
                .reportDataOnly(report == eu.startales.spacepixels.tools.RunArguments.Report.DATA)
                .policies(policies)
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
