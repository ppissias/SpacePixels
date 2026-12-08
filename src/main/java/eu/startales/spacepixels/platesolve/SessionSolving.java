/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.platesolve;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.skycatalog.FetchStep;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.PlateCorrectionFitter;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueClient;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.skycatalog.SkyField;
import io.github.ppissias.jplatesolve.PlateSolveOperation;
import io.github.ppissias.jtransient.execution.CancellationScope;

import java.io.File;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Plate solving a prepared session without the main window: one frame solved (the frames are aligned, so its solution
 * serves them all), then the Gaia catalogue and the plate correction, as the command line's {@code solve} does. The
 * Follow-up planner's Search a session tab uses it for a few frames taken to recover one object.
 */
public final class SessionSolving {
    private SessionSolving() { }

    /** A solved frame: the solver, the frame and how long it took. */
    public record Solved(PlateSolveService.Solver solver, String frame, long seconds) { }

    /**
     * The Gaia catalogue and plate correction: the catalogue (null when it failed), what was done with each, worded as the
     * command line reports it, the fetch's seconds by step (null when the catalogue was already there), and whether the
     * catalogue could not be fetched.
     */
    public record GaiaCheck(SkyCatalogue catalogue, String catalogueStep, Object catalogueSeconds, String correctionStep, boolean failed) { }

    /** The solver's name as the command line's {@code --solver} spells it. */
    public static String name(PlateSolveService.Solver solver) {
        return switch (solver) {
            case ASTAP -> "astap";
            case ASTROMETRY_NET -> "astrometry-net";
            case LOCAL_SOLVER -> "local";
        };
    }

    /** The solver as the window names it. */
    public static String title(PlateSolveService.Solver solver) {
        return switch (solver) {
            case ASTAP -> "ASTAP";
            case ASTROMETRY_NET -> "Astrometry.net (online)";
            case LOCAL_SOLVER -> "Astrometry.net (local)";
        };
    }

    /**
     * Solves the middle frame with the solvers in order until one solves it, and writes the solution into its header.
     * {@code log} hears "plate solving … with …", the solver's progress (indented two spaces) and "… failed: …";
     * {@code attempts} gets one line per solver tried. Null when no solver solved it.
     *
     * @throws CancellationException when {@code cancelled} says so; the solve is stopped
     */
    public static Solved solveOne(FitsFileInformation[] files, AppConfig config, List<PlateSolveService.Solver> solvers,
                                  Consumer<String> log, BooleanSupplier cancelled, List<String> attempts) throws InterruptedException {
        if (files == null || files.length == 0) return null;
        FitsFileInformation target = files[files.length / 2];
        for (PlateSolveService.Solver solver : solvers) {
            if (cancelled.getAsBoolean()) throw new CancellationException("The plate solve was stopped.");
            log.accept("plate solving " + target.getFileName() + " with " + name(solver));
            long start = System.currentTimeMillis();
            try (PlateSolveService service = new PlateSolveService(config)) {
                PlateSolveOperation operation = service.startSolve(target.getFilePath(), solver, p -> {
                    if (p != null && p.message() != null) log.accept("  " + p.message());
                });
                var completion = operation.completion().toCompletableFuture();
                PlateSolveOperation.Outcome outcome = null;
                while (outcome == null) {
                    if (cancelled.getAsBoolean()) {
                        operation.cancel();
                        throw new CancellationException("The plate solve was stopped.");
                    }
                    try {
                        outcome = completion.get(200, TimeUnit.MILLISECONDS);
                    } catch (TimeoutException waiting) {
                        // Ask again.
                    } catch (InterruptedException interrupted) {
                        operation.cancel();
                        throw interrupted;
                    }
                }
                if (outcome.result() == null || !outcome.result().isSuccess()) {
                    String reason = outcome.result() == null ? describe(outcome.cause())
                            : outcome.result().getFailureReason() != null ? outcome.result().getFailureReason()
                            : outcome.result().getWarning() != null ? "no solution found (" + outcome.result().getWarning() + ")"
                            : "no solution found";
                    attempts.add(name(solver) + ": failed: " + reason);
                    log.accept(name(solver) + " failed: " + reason);
                    continue;
                }
                try {
                    service.updateFitsHeaderWithWCS(target.getFilePath(), outcome.result().getSolveInformation());
                } finally {
                    service.cleanupSolveArtifacts(target.getFilePath(), outcome.result());
                }
                attempts.add(name(solver) + ": solved");
                return new Solved(solver, target.getFileName(), (System.currentTimeMillis() - start) / 1000);
            } catch (CancellationException | InterruptedException stopped) {
                throw stopped;
            } catch (Exception failure) {
                String reason = describe(failure.getCause() != null ? failure.getCause() : failure);
                attempts.add(name(solver) + ": failed: " + reason);
                log.accept(name(solver) + " failed: " + reason);
            }
        }
        return null;
    }

    /**
     * Fetches the Gaia catalogue (with the photometry check) unless the session has one, and fits the plate correction
     * unless it has one matching the catalogue's Gaia release and plate solution. {@code log} hears what is fetched
     * (progress indented two spaces).
     */
    public static GaiaCheck checkAgainstGaia(File prepared, FitsFileInformation[] files, AppConfig config, Consumer<String> log) throws Exception {
        return checkAgainstGaia(prepared, files, config, null, log);
    }

    /**
     * Fetches the Gaia catalogue (using {@code requestedRelease} when explicitly supplied, otherwise keeping any
     * existing usable catalogue or defaulting to {@link AppConfig#skyCatalogueGaiaRelease()}) and fits or refits the
     * plate correction when missing, stale for the plate solution, or fitted against another Gaia release. If a
     * requested release fetch fails, any previously saved usable catalogue is preserved and its release is reported.
     */
    public static GaiaCheck checkAgainstGaia(File prepared, FitsFileInformation[] files, AppConfig config,
                                             GaiaRelease requestedRelease, Consumer<String> log) throws Exception {
        SkyCatalogueClient client = new SkyCatalogueClient(config);
        SkyCatalogue existing = SkyCatalogueStore.load(prepared);
        boolean hasExisting = existing != null && existing.stars != null && !existing.stars.isEmpty();
        GaiaRelease targetRelease = requestedRelease != null ? requestedRelease
                : (hasExisting ? existing.gaiaRelease() : config.skyCatalogueGaiaRelease());
        boolean needsFetch = !hasExisting || (requestedRelease != null && existing.gaiaRelease() != requestedRelease);
        SkyCatalogue catalogue = existing;
        String catalogueStep;
        Object seconds = null;
        if (needsFetch) {
            CancellationScope.check();
            SkyField field = SkyField.ofFrames(files);
            log.accept(targetRelease.displayName() + " catalogue " + field.sizeText() + " to G " + config.skyCatalogueStarMagnitude());
            SkyCatalogue fetched = client.fetch(field, config.skyCatalogueStarMagnitude(), targetRelease,
                    (n, total, text) -> log.accept("  " + text));
            if (fetched != null) seconds = FetchStep.secondsByStep(fetched.fetchSteps);
            if (fetched == null || fetched.isEmpty() || (fetched.stars.isEmpty() && !fetched.problems.isEmpty())) {
                String kept = hasExisting ? "; kept existing " + existing.gaiaRelease().displayName() + " catalogue" : "";
                String reason = fetched == null ? "" : ": " + fetched.problems;
                return new GaiaCheck(hasExisting ? existing : null,
                        "failed (" + targetRelease.displayName() + ")" + reason + kept, seconds, null, true);
            }
            CancellationScope.check();
            fetched.photometryCheck = PhotometryStars.checkSession(files, fetched);
            SkyCatalogueStore.save(prepared, fetched);
            catalogue = fetched;
            catalogueStep = "fetched (" + catalogue.gaiaRelease().displayName() + "): " + catalogue.summary();
        } else {
            catalogueStep = "existing (" + catalogue.gaiaRelease().displayName() + ")";
        }
        String correctionStep;
        PlateSolutionCorrection existingCorrection = PlateSolutionCorrection.load(prepared);
        var resolvedHeader = WcsSolutionResolver.resolveUncorrected(null, files);
        String headerKey = resolvedHeader == null || resolvedHeader.getTransformer() == null
                ? null : resolvedHeader.getTransformer().solutionKey();
        boolean releaseChanged = existingCorrection != null && !existingCorrection.matchesRelease(catalogue.gaiaRelease());
        boolean solutionChanged = existingCorrection != null && headerKey != null
                && !headerKey.equals(existingCorrection.solutionKey);
        if (existingCorrection == null || releaseChanged || solutionChanged) {
            if (releaseChanged || solutionChanged) {
                PlateSolutionCorrection.delete(prepared);
            }
            CancellationScope.check();
            log.accept("plate correction (" + catalogue.gaiaRelease().displayName() + ")");
            PlateSolutionCorrection correction = PlateCorrectionFitter.fit(files, catalogue, client, text -> log.accept("  " + text));
            correction.initializeEnabled(existingCorrection);
            PlateSolutionCorrection.save(prepared, correction);
            correctionStep = (correction.enabled ? "fitted and switched on" : "fitted, not needed")
                    + " (" + correction.gaiaRelease().displayName() + "): " + correction.improvementText();
        } else {
            correctionStep = "existing (" + existingCorrection.gaiaRelease().displayName() + ")";
        }
        return new GaiaCheck(catalogue, catalogueStep, seconds, correctionStep, false);
    }

    /** A failure's message, with its type when the message alone would not say what happened. */
    public static String describe(Object cause) {
        if (!(cause instanceof Throwable t)) return cause == null ? "no solution found" : cause.toString();
        for (Throwable c = t; c != null; c = c.getCause())
            if (c instanceof java.net.ConnectException) return "could not connect to the solver" + (c.getMessage() == null ? "" : " (" + c.getMessage() + ")");
        return t.getMessage() == null || t.getMessage().isBlank() ? t.getClass().getSimpleName() : t.getMessage();
    }
}
