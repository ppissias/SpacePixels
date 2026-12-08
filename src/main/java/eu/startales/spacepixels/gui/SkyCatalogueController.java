package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.session.ProcessingSession;
import eu.startales.spacepixels.jobs.JobFailures;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.skycatalog.FetchStep;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.PlateCorrectionFitter;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueClient;
import eu.startales.spacepixels.skycatalog.SkyField;
import java.util.ArrayList;
import java.util.List;
import java.awt.EventQueue;
import java.io.IOException;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.Timer;

/**
 * One session's catalogue fetch and plate-correction workflow. Controls, progress state and model publication belong
 * to the EDT; an owned single-thread executor does the work. Session close shuts down the executor, drops queued
 * results and detaches the view. Every delivery checks both the request and session, including a same-session refetch.
 */
final class SkyCatalogueController implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(SkyCatalogueController.class.getName());

    /** The view receives only EDT notifications and reads the controller's current presentation state. */
    interface Listener {
        /** Refreshes progress, command availability and catalogue status on the EDT. */
        void changed();
        /** Shows a workflow outcome or starting message on the EDT. */
        void message(String text);
    }

    /** The scientific operations, replaceable in tests to exercise delayed work without network access. */
    interface Work {
        /** Fetches a catalogue on the worker; interruption cancels the request. */
        SkyCatalogue fetch(SkyField field, double depth, SkyCatalogueClient.Progress progress) throws InterruptedException;
        /** Fetches a catalogue for {@code release} on the worker; defaults to {@link #fetch(SkyField, double, SkyCatalogueClient.Progress)}. */
        default SkyCatalogue fetch(SkyField field, double depth, GaiaRelease release, SkyCatalogueClient.Progress progress)
                throws InterruptedException {
            return fetch(field, depth, progress);
        }
        /** Fits the captured frames on the worker; no live UI or settings are read. */
        PlateSolutionCorrection fit(FitsFileInformation[] files, SkyCatalogue catalogue, PlateCorrectionFitter.Progress progress)
                throws IOException, InterruptedException;
    }

    /** One worker request's client, shared between its fetch and correction fit. */
    private static final class CatalogueWork implements Work {
        private final SkyCatalogueClient client;

        CatalogueWork(eu.startales.spacepixels.config.AppConfig config) {
            this.client = new SkyCatalogueClient(config);
        }

        /** Fetches through the existing catalogue service using the default Gaia release. */
        @Override public SkyCatalogue fetch(SkyField field, double depth, SkyCatalogueClient.Progress progress)
                throws InterruptedException {
            return client.fetch(field, depth, progress);
        }

        /** Fetches through the existing catalogue service for {@code release}. */
        @Override public SkyCatalogue fetch(SkyField field, double depth, GaiaRelease release, SkyCatalogueClient.Progress progress)
                throws InterruptedException {
            return client.fetch(field, depth, release, progress);
        }

        /** Fits through the existing correction service with the same request-local client. */
        @Override public PlateSolutionCorrection fit(FitsFileInformation[] files, SkyCatalogue catalogue,
                PlateCorrectionFitter.Progress progress) throws IOException, InterruptedException {
            return PlateCorrectionFitter.fit(files, catalogue, client, progress);
        }
    }

    /** Identity and captured inputs of one request; only its worker changes {@code fitting}. */
    private static final class Request {
        final FitsFileInformation[] files;
        final SkyField field;
        final double depth;
        final GaiaRelease release;
        final SkyCatalogue existing;
        final eu.startales.spacepixels.config.AppConfig appConfig;
        /** Previous correction remembered on the EDT when a release switch invalidates it prior to refitting. */
        PlateSolutionCorrection previousCorrection;
        FutureTask<Void> future;
        volatile boolean fitting;
        /** Steps published by the fetch in progress. The worker writes it; the EDT reads it. */
        volatile List<FetchStep> steps = List.of();

        /** Captures the session's detached frame array and the values admitted on the EDT. */
        Request(FitsFileInformation[] files, SkyField field, double depth, GaiaRelease release, SkyCatalogue existing,
                eu.startales.spacepixels.config.AppConfig appConfig) {
            this.files = files;
            this.field = field;
            this.depth = depth;
            this.release = release == null ? GaiaRelease.DEFAULT : release;
            this.existing = existing;
            this.appConfig = appConfig;
            fitting = existing != null;
        }
    }

    private final ProcessingSession session;
    private final BooleanSupplier currentSession;
    private final java.util.function.Function<eu.startales.spacepixels.config.AppConfig, Work> work;
    private final Supplier<eu.startales.spacepixels.config.AppConfig> configSupplier;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "sky-catalogue");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Timer timer = new Timer(1000, event -> changed());
    private Listener listener;
    private Request active;
    private String stage = "";
    private long stageStarted;
    private boolean cancelling;
    private String catalogueProblem;
    private String correctionProblem;
    /** Steps of a fetch that was cancelled or could not be installed. Empty once a catalogue is installed. */
    private List<FetchStep> retainedSteps = List.of();
    /** Gaia release associated with {@link #retainedSteps}, or null. */
    private GaiaRelease retainedRelease;

    /** Creates the desktop workflow on the EDT and gives its shutdown to the session. */
    SkyCatalogueController(ProcessingSession session, BooleanSupplier currentSession, Listener listener) {
        this(session, currentSession, listener, null, true);
    }

    /** Creates the desktop workflow on the EDT, capturing a detached {@code AppConfig} snapshot on the EDT for each fetch. */
    SkyCatalogueController(ProcessingSession session, BooleanSupplier currentSession, Listener listener,
                           Supplier<eu.startales.spacepixels.config.AppConfig> configSupplier, boolean useConfig) {
        this.session = Objects.requireNonNull(session);
        this.currentSession = Objects.requireNonNull(currentSession);
        this.listener = Objects.requireNonNull(listener);
        this.work = CatalogueWork::new;
        this.configSupplier = configSupplier;
        session.ownSkyCatalogueWork(this::close);
    }

    /** Uses explicit scientific collaborators for deterministic lifetime and stale-delivery tests. */
    SkyCatalogueController(ProcessingSession session, BooleanSupplier currentSession, Listener listener, Supplier<Work> work) {
        this.session = Objects.requireNonNull(session);
        this.currentSession = Objects.requireNonNull(currentSession);
        this.listener = Objects.requireNonNull(listener);
        Objects.requireNonNull(work);
        this.work = ignored -> work.get();
        this.configSupplier = null;
        session.ownSkyCatalogueWork(this::close);
    }

    /** Starts a fetch with the default Gaia release, or cancels the current request; EDT only. */
    void fetchOrCancel(double depth) {
        fetchOrCancel(depth, GaiaRelease.DEFAULT);
    }

    /** Starts a fetch with the current field, captured depth and Gaia release, or cancels the current request; EDT only. */
    void fetchOrCancel(double depth, GaiaRelease release) {
        if (isRunning()) {
            cancel();
            return;
        }
        FitsFileInformation[] files = session.getFiles();
        SkyField field = field(files);
        if (field == null) {
            catalogueProblem = "No frame has a plate solution in its FITS header.";
            changed();
            return;
        }
        GaiaRelease chosen = release == null ? GaiaRelease.DEFAULT : release;
        catalogueProblem = null;
        correctionProblem = null;
        listener.message("Fetching the sky catalogue (" + chosen.displayName() + ", " + field.sizeText() + " field)…");
        start(field, depth, chosen, null);
    }

    /** Starts the saved catalogue's missing or mismatched-release correction, using imported metadata. */
    void restore() {
        SkyCatalogue saved = session.getSkyCatalogue().get();
        SkyField field = field(session.getFiles());
        PlateSolutionCorrection correction = session.getSkyCatalogue().getCorrection();
        boolean needsFit = correction == null || (saved != null && !correction.matchesRelease(saved.gaiaRelease()));
        if (saved != null && needsFit && !saved.stars.isEmpty() && field != null) {
            start(field, saved.starMagnitudeLimit, saved.gaiaRelease(), saved);
        }
    }

    /** Resolves the uncorrected field from the captured session metadata, as before the extraction. */
    private static SkyField field(FitsFileInformation[] files) {
        return SkyField.ofFrames(files);
    }

    /** Admits or replaces a request on the EDT using the default Gaia release. */
    void start(SkyField field, double depth, SkyCatalogue existing) {
        start(field, depth, existing == null ? GaiaRelease.DEFAULT : existing.gaiaRelease(), existing);
    }

    /** Admits or replaces a request on the EDT; the request identity invalidates all older queued callbacks. */
    void start(SkyField field, double depth, GaiaRelease release, SkyCatalogue existing) {
        if (closed.get() || session.isClosed()) throw new IllegalStateException("Sky catalogue workflow is closed.");
        if (active != null) active.future.cancel(true);
        eu.startales.spacepixels.config.AppConfig snapshot = configSupplier == null ? null : configSupplier.get();
        Request request = new Request(session.getFiles(), field, depth, release, existing, snapshot);
        request.future = new FutureTask<>(() -> { run(request); return null; }) {
            /** Keeps memory failures on the worker for the application's fatal handler, even after cancellation. */
            @Override protected void setException(Throwable failure) {
                JobFailures.rethrowOutOfMemory(failure);
                super.setException(failure);
            }

            /** Ends even a request cancelled before its worker starts, so the progress indicator cannot stick. */
            @Override protected void done() {
                if (isCancelled()) {
                    post(request, () -> cancelled(request));
                    return;
                }
                try {
                    get();
                } catch (ExecutionException failure) {
                    LOGGER.log(Level.WARNING, "Sky catalogue work failed", failure.getCause());
                    post(request, () -> failed(request, failure.getCause().getMessage()));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    post(request, () -> cancelled(request));
                }
            }
        };
        active = request;
        cancelling = false;
        stage = "";
        retainedSteps = List.of();
        retainedRelease = null;
        showStage(request, existing == null ? "Sky catalogue: starting" : "Checking the plate solution: starting");
        timer.start();
        executor.execute(request.future);
    }

    /** Runs the existing fetch/fit operations off the EDT, publishing only guarded callbacks. */
    private void run(Request request) {
        Work operations = work.apply(request.appConfig);
        SkyCatalogue catalogue = request.existing;
        if (catalogue == null) {
            SkyCatalogue result;
            try {
                result = operations.fetch(request.field, request.depth, request.release, new SkyCatalogueClient.Progress() {
                    /** Shows the current source on the EDT. */
                    @Override public void stage(int number, int total, String text) {
                        post(request, () -> showStage(request, "Sky catalogue " + number + "/" + total + ": " + text));
                    }

                    /** Keeps the steps on this request before any later cancel can run. */
                    @Override public void steps(List<FetchStep> steps) {
                        request.steps = steps == null ? List.of() : List.copyOf(steps);
                        post(request, SkyCatalogueController.this::changed);
                    }
                });
            } catch (InterruptedException interrupted) {
                post(request, () -> cancelled(request));
                return;
            } catch (RuntimeException failure) {
                LOGGER.log(Level.WARNING, "Sky catalogue fetch failed", failure);
                post(request, () -> catalogueFinished(request, null, failure.getMessage(), false));
                return;
            }
            boolean fitFollows = result != null && !result.stars.isEmpty();
            if (fitFollows) {
                post(request, () -> showStage(request, "Sky catalogue: checking the comparison stars for light curves"));
                result.photometryCheck = photometryCheck(request.files, result);
            }
            post(request, () -> catalogueFinished(request, result, null, fitFollows));
            if (!fitFollows) return;
            catalogue = result;
        }
        request.fitting = true;
        try {
            PlateSolutionCorrection correction = operations.fit(request.files, catalogue, text ->
                    post(request, () -> showStage(request, "Checking the plate solution: " + text)));
            post(request, () -> correctionFinished(request, correction, null));
        } catch (InterruptedException interrupted) {
            post(request, () -> cancelled(request));
        } catch (IOException | RuntimeException failure) {
            LOGGER.log(Level.WARNING, "Plate solution check failed", failure);
            post(request, () -> correctionFinished(request, null, failure.getMessage()));
        }
    }

    /**
     * Measures the catalogue's stars on the session's middle frame ({@link PhotometryStars#check}), so a catalogue too
     * shallow for the telescope is noticed at the fetch; null when the frame cannot be read.
     */
    static PhotometryStars.Check photometryCheck(FitsFileInformation[] files, SkyCatalogue catalogue) {
        return PhotometryStars.checkSession(files, catalogue);
    }

    /** Queues delivery without trusting cancellation to retract callbacks already on the EDT. */
    private void post(Request request, Runnable delivery) {
        EventQueue.invokeLater(() -> {
            if (accepts(request)) delivery.run();
        });
    }

    /** Both identities and both lifetimes must still match when a callback executes on the EDT. */
    private boolean accepts(Request request) {
        return !closed.get() && !session.isClosed() && active == request && currentSession.getAsBoolean();
    }

    /** Changes the elapsed-time origin only when a different stage arrives; EDT only. */
    private void showStage(Request request, String text) {
        if (!accepts(request)) return;
        if (!text.equals(stage)) {
            stage = text;
            stageStarted = System.currentTimeMillis();
        }
        changed();
    }

    /** Installs a completed catalogue and queues its save before the later fit result; EDT only. */
    private void catalogueFinished(Request request, SkyCatalogue result, String failure, boolean fitFollows) {
        SkyCatalogue previous = session.getSkyCatalogue().get();
        boolean hasPreviousUsable = previous != null && previous.stars != null && !previous.stars.isEmpty();
        if (failure != null || result == null) {
            retainedSteps = request.steps;
            retainedRelease = request.release;
            if (hasPreviousUsable) {
                catalogueProblem = request.release.displayName() + " could not be fetched (" + failure
                        + "); kept the previous " + previous.gaiaRelease().displayName() + " catalogue.";
                listener.message("Sky catalogue: " + request.release.displayName() + " failed; kept " + previous.gaiaRelease().displayName());
            } else {
                catalogueProblem = "The fetch failed: " + failure;
                listener.message("Sky catalogue: the fetch failed");
            }
        } else if (result.isEmpty() || (hasPreviousUsable && result.stars.isEmpty() && !result.problems.isEmpty())) {
            retainedSteps = result.fetchSteps == null ? request.steps : List.copyOf(result.fetchSteps);
            retainedRelease = request.release;
            String detail = result.problems.isEmpty() ? "The services found nothing in this field." : String.join("\n", result.problems);
            if (hasPreviousUsable) {
                catalogueProblem = request.release.displayName() + " could not be fetched; kept the previous "
                        + previous.gaiaRelease().displayName() + " catalogue.\n" + detail;
                listener.message("Sky catalogue: " + request.release.displayName() + " failed; kept " + previous.gaiaRelease().displayName());
            } else {
                catalogueProblem = detail;
                listener.message("Sky catalogue: nothing could be fetched");
            }
        } else {
            retainedSteps = List.of();
            retainedRelease = null;
            catalogueProblem = result.problems.isEmpty() ? null : String.join("\n", result.problems);
            PlateSolutionCorrection currentCorrection = session.getSkyCatalogue().getCorrection();
            request.previousCorrection = currentCorrection;
            if (currentCorrection != null && !currentCorrection.matchesRelease(result.gaiaRelease())) {
                // Release switched: invalidate the previous release's correction immediately before refitting.
                try {
                    session.getSkyCatalogue().saveCorrection(null);
                } catch (IOException ignored) {
                    session.getSkyCatalogue().setCorrection(null);
                }
            }
            session.saveCatalogue(result, problem -> {
                if (problem != null && !closed.get() && currentSession.getAsBoolean() && session.getSkyCatalogue().get() == result) {
                    LOGGER.log(Level.WARNING, "Cannot save the sky catalogue", problem);
                    catalogueProblem = "The catalogue could not be saved (" + problem.getMessage() + "); it lasts until SpacePixels closes.";
                    if (result.fetchSteps == null) result.fetchSteps = new ArrayList<>();
                    result.fetchSteps.add(FetchStep.of("Save", "Sky catalogue file", FetchStep.Status.FAILED,
                            "Kept until SpacePixels closes", problem.getMessage(), null, null));
                    changed();
                }
            });
            session.getSkyCatalogue().set(result);
            listener.message("Sky catalogue (" + result.gaiaRelease().displayName() + "): " + result.summary()
                    + (result.problems.isEmpty() ? "" : " (incomplete)")
                    + (result.photometryCheck != null && !result.photometryCheck.enough() ? " · too few comparison stars for light curves" : ""));
        }
        if (!fitFollows) stop();
        changed();
    }

    /** Applies the existing correction policy and preserves the previous explicit viewer choice; EDT only. */
    private void correctionFinished(Request request, PlateSolutionCorrection correction, String failure) {
        stop();
        if (correction == null) {
            correctionProblem = "The plate solution could not be checked: " + failure;
            listener.message("Plate solution check failed");
        } else {
            correctionProblem = null;
            PlateSolutionCorrection prior = request.previousCorrection != null
                    ? request.previousCorrection : session.getSkyCatalogue().getCorrection();
            correction.initializeEnabled(prior);
            try {
                session.getSkyCatalogue().saveCorrection(correction);
            } catch (IOException cannotSave) {
                correctionProblem = "It could not be saved in the session folder (" + cannotSave.getMessage() + ").";
            }
            listener.message(!correction.isNeeded()
                    ? String.format(Locale.US, "Plate solution checked: the FITS header already matches the stars (%.2f px)", correction.beforeMedianPx)
                    : "Plate solution checked: " + correction.improvementText()
                    + (correction.enabled ? correction.userEnabled == null && correction.hasSignificantImprovement()
                    ? ", applied automatically (C switches it off)" : ", correction in use"
                    : "; switch the correction on in a viewer (C)"));
        }
        changed();
    }

    /** Ends a cancelled request even when its scientific operation ignores interruption and returns late. */
    private void cancelled(Request request) {
        if (!request.fitting) {
            retainedSteps = request.steps;
            retainedRelease = request.release;
        }
        stop();
        listener.message(request.fitting ? "Plate solution check: cancelled" : "Sky catalogue: cancelled");
        changed();
    }

    /** Converts an unexpected worker failure into the same phase-specific presentation as a service failure. */
    private void failed(Request request, String failure) {
        if (request.fitting) correctionFinished(request, null, failure);
        else catalogueFinished(request, null, failure, false);
    }

    /** Requests interruption and leaves terminal delivery to the Future, including a not-yet-started request. */
    void cancel() {
        if (active == null) return;
        cancelling = true;
        active.future.cancel(true);
        changed();
    }

    /** Releases the current request and its progress clock after its terminal callback; EDT only. */
    private void stop() {
        active = null;
        timer.stop();
    }

    /** Whether a request still owns the controller, for command availability and the progress indicator. */
    boolean isRunning() { return active != null; }

    /** Whether the current request is still asking the catalogue services, rather than fitting the plate solution. */
    boolean fetchInProgress() {
        return active != null && active.existing == null && !active.fitting;
    }

    /** Steps of the catalogue fetch in progress. Empty while a plate-solution fit runs, or when nothing is running. */
    List<FetchStep> liveSteps() {
        return fetchInProgress() ? active.steps : List.of();
    }

    /** Steps kept after a cancel or a fetch that was not installed. Empty once a catalogue is in use. */
    List<FetchStep> retainedSteps() {
        return retainedSteps;
    }

    /** The Gaia release of the running fetch or retained attempt, or null when showing a saved catalogue. */
    GaiaRelease summaryRelease() {
        if (fetchInProgress()) return active.release;
        return retainedSteps.isEmpty() ? null : retainedRelease;
    }
    /** The current phase description, for the view's short astrometry status. */
    String stage() { return stage; }
    /** Last fetch/service/save problem, independent of whether useful catalogue results remain in use. */
    String catalogueProblem() { return catalogueProblem; }
    /** Last correction-fit/save problem, independent of the installed correction. */
    String correctionProblem() { return correctionProblem; }

    /** The view's elapsed progress text, read on the EDT. */
    String progressText() {
        if (cancelling) return "Cancelling…";
        long seconds = (System.currentTimeMillis() - stageStarted) / 1000;
        return stage + "…" + (seconds >= 2 ? " " + seconds + " s" : "");
    }

    /** Notifies only the still-attached view, on the EDT. */
    private void changed() {
        if (listener != null) listener.changed();
    }

    /** Stops work immediately from any thread; timer cleanup and view detachment are serialized on the EDT. */
    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        executor.shutdownNow();
        Runnable detach = () -> {
            if (active != null) active.future.cancel(true);
            stop();
            changed();
            listener = null;
        };
        if (EventQueue.isDispatchThread()) detach.run();
        else EventQueue.invokeLater(detach);
    }
}
