/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.util.HttpIdentity;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.jobs.Job;
import eu.startales.spacepixels.jobs.JobCoordinator;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.session.ProcessingSession;
import eu.startales.spacepixels.session.SessionOwner;
import eu.startales.spacepixels.jobs.JobFailures;
import eu.startales.spacepixels.jobs.JobKind;
import eu.startales.spacepixels.preparation.FramePreparationService;
import eu.startales.spacepixels.tasks.FramePreparationTask;
import eu.startales.spacepixels.jobs.JobOutcome;
import eu.startales.spacepixels.tasks.FitsImportTask;
import eu.startales.spacepixels.util.DebugOutput;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.report.lookup.ReportLookupProxyServer;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ApplicationWindow {

    private static class ReleaseInfo {
        private final String versionTag;
        private final String htmlUrl;

        private ReleaseInfo(String versionTag, String htmlUrl) {
            this.versionTag = versionTag;
            this.htmlUrl = htmlUrl;
        }
    }

    private static final String RELEASES_PAGE_URL = "https://github.com/ppissias/SpacePixels/releases";
    static final String MANUAL_URL = eu.startales.spacepixels.util.ProjectDocs.spacePixels("MANUAL.md");
    static final String CLI_BOARDS_URL = eu.startales.spacepixels.util.ProjectDocs.spacePixels("CLI.md#agent-boards");
    private static final String LATEST_RELEASE_API_URL = "https://api.github.com/repos/ppissias/SpacePixels/releases/latest";
    private static final int RELEASE_CHECK_TIMEOUT_MS = 4000;

    private JFrame frmIpodImage;
    private final String version = "2026.12-02";

    private final ApplicationSettings applicationSettings = ApplicationSettings.loadDefault();
    private final SessionOwner sessions = new SessionOwner();
    private final ApplicationStorage storage;
    private final AppearanceSettings startupAppearance;
    private final String appearanceWarning;
    private final ApplicationRestart.Launcher restartLauncher;
    private boolean closing;
    private boolean restartRequested;
    private boolean preparingRestart;
    private Runnable saveWindowPlacement;
    private final Timer restartCheck = new Timer(100, event -> restartWhenIdle());

    private volatile MainApplicationPanel mainApplicationPanel;
    private volatile ConfigurationPanel configurationApplicationPanel;
    private volatile StretchPanel stretchPanel;
    private StretchEditorWindow stretchEditorWindow;
    private volatile DetectionConfigurationPanel detectionConfigurationPanel;
    /** The preparation workflow outlives session changes and closes only with its window or the application. */
    private PreparationWindow preparationWindow;
    /** Direct cancellation handle for preparation while its job owns admission. */
    private FramePreparationTask preparationTask;

    /** Runs the jobs that have moved off the event bus; the others still lock the window through their own events. */
    private final List<SessionListener> sessionListeners = new ArrayList<>();

    private final JobCoordinator jobCoordinator = new JobCoordinator(
            work -> new Thread(work, "SpacePixels-job").start(),
            EventQueue::invokeLater,
            () -> closing || restartRequested || preparingRestart || mainApplicationPanel != null && mainApplicationPanel.isUiLocked());

    private static final Logger logger = Logger.getLogger(ApplicationWindow.class.getName());

    private final ViewerRegistry viewers = new ViewerRegistry();
    private final BlinkFrame blinkFrame = new BlinkFrame(viewers.layers());
    private final JTabbedPane tabbedPane = new JTabbedPane(JTabbedPane.TOP);


    /** The "new version" notice: a pill in the accent colour at the right end of the tab bar, hidden until a newer release is found. */
    private final JButton updateNoticeLabel = new JButton();
    /** The tips screen, made when it is first opened. */
    private TipsDialog tipsDialog;

    public static void main(String[] args) {
        DebugOutput.configureApplicationLogging();
        // --- Global Uncaught Exception Handler for OutOfMemoryError ---
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            if (JobFailures.isOutOfMemory(e)) {
                // Marking it also stops the running jobs at their next progress report.
                if (JobFailures.markApplicationOutOfMemory()) {
                    logger.log(Level.SEVERE, "Out of Memory on thread " + t.getName(), e);
                    
                    // Failsafe exit timer in case the EDT is completely frozen
                    Thread doomThread = new Thread(() -> {
                        try { Thread.sleep(10000); } catch (Exception ignore) {}
                        System.exit(1);
                    });
                    doomThread.setDaemon(true);
                    doomThread.start();

                    SwingUtilities.invokeLater(() -> {
                        try {
                            JOptionPane.showMessageDialog(null,
                                    "SpacePixels has run out of memory and must close.\n" +
                                    "Please process fewer images or increase the Java heap space (e.g., -Xmx8G).",
                                    "Fatal Error: Out of Memory", JOptionPane.ERROR_MESSAGE);
                        } catch (Throwable ignored) {
                        } finally {
                            System.exit(1);
                        }
                    });
                }
            } else {
                logger.log(Level.SEVERE, "Uncaught Exception on thread " + t.getName(), e);
            }
        });

        AppearanceTheme.Prepared appearance = AppearanceTheme.load(AppearanceSettings.defaultFile());
        ApplicationRestart.Launcher restart = ApplicationRestart.currentProcess(args);
        EventQueue.invokeLater(() -> {
            try {
                String warning = AppearanceTheme.install(appearance);
                AppIcon.installForApplication();

                ApplicationWindow window = new ApplicationWindow(new ApplicationStorage(), appearance.settings(), warning, restart);
                window.frmIpodImage.setVisible(true);
                if (TipsDialog.wantedAtStartup()) {
                    // After the main window has come up, so the tip opens over it.
                    EventQueue.invokeLater(window::showTips);
                }
            } catch (Exception e) {
                logger.log(Level.SEVERE, "Failed to initialize application UI", e);
            }
        });
    }

    /** Creates a window with one application-owned queue for settings and session files. */
    public ApplicationWindow() {
        this(new ApplicationStorage());
    }

    /** Uses the application-owned queue, also allowing delayed stores in GUI mechanics tests. */
    public ApplicationWindow(ApplicationStorage storage) {
        this(storage, AppearanceSettings.defaults(), null);
    }

    /** Uses appearance prepared before any window components were constructed; never reads theme files on the EDT. */
    ApplicationWindow(ApplicationStorage storage, AppearanceSettings startupAppearance, String appearanceWarning) {
        this(storage, startupAppearance, appearanceWarning, ApplicationRestart.currentProcess(new String[0]));
    }

    /** Injects restart preparation so lifecycle tests can exercise failures without exiting their test JVM. */
    ApplicationWindow(ApplicationStorage storage, AppearanceSettings startupAppearance, String appearanceWarning,
                      ApplicationRestart.Launcher restartLauncher) {
        this.storage = java.util.Objects.requireNonNull(storage);
        this.startupAppearance = java.util.Objects.requireNonNull(startupAppearance);
        this.appearanceWarning = appearanceWarning;
        this.restartLauncher = java.util.Objects.requireNonNull(restartLauncher);
        initialize();
    }

    private void initialize() {

        blinkFrame.setVisible(false);

        frmIpodImage = new JFrame();
        frmIpodImage.setTitle("SpacePixels" + " " + version);
        AppIcon.apply(frmIpodImage);
        frmIpodImage.setResizable(true);
        frmIpodImage.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frmIpodImage.getContentPane().setLayout(new BorderLayout(0, 0));
        frmIpodImage.getContentPane().add(tabbedPane, BorderLayout.CENTER);

        if (!ReportLookupProxyServer.getInstance().start()) {
            logger.warning("Live report rendering proxy is unavailable. Static report links will still work.");
        }

        SessionAccess sessionAccess = new SessionAccess() {
            @Override public ProcessingSession current() { return sessions.current(); }
            @Override public boolean isCurrent(ProcessingSession session) { return sessions.isCurrent(session); }
            @Override public <R> JobCoordinator.OutcomeHandler<R> forCurrent(JobCoordinator.OutcomeHandler<R> handler) {
                return (handle, outcome) -> sessions.applyIfCurrent(handle.session(), () -> handler.handle(handle, outcome));
            }
        };
        mainApplicationPanel = new MainApplicationPanel(frmIpodImage, blinkFrame, jobCoordinator, sessionAccess, storage,
                applicationSettings, new FolderImport() {
                    @Override public void choose() { chooseAndImportFolder(); }
                    @Override public void importFolder(File folder) { ApplicationWindow.this.importFolder(folder); }
                }, this::setSessionTabsEnabled, viewers);
        configurationApplicationPanel = new ConfigurationPanel(applicationSettings, sessionAccess, mainApplicationPanel,
                storage, () -> closing);
        mainApplicationPanel.configureAstrometry(() -> tabbedPane.setSelectedComponent(configurationApplicationPanel));
        stretchPanel = new StretchPanel(sessionAccess, mainApplicationPanel.batchStretchAction(),
                mainApplicationPanel::showInPreview, this::showStretchEditor);
        detectionConfigurationPanel = new DetectionConfigurationPanel(sessionAccess, jobCoordinator, storage, frmIpodImage,
                () -> closing, () -> tabbedPane.setSelectedComponent(detectionConfigurationPanel),
                mainApplicationPanel, mainApplicationPanel, viewers, applicationSettings::getConfig);
        configurationApplicationPanel.onFetchSettingsChanged(() -> {
            mainApplicationPanel.refreshWorkflowStatus();
            detectionConfigurationPanel.refreshGpuContext();
        });
        mainApplicationPanel.onGaiaReleaseChanged(configurationApplicationPanel::syncGaiaReleaseFromConfig);
        mainApplicationPanel.attach(stretchPanel, detectionConfigurationPanel,
                () -> tabbedPane.setSelectedComponent(detectionConfigurationPanel));
        mainApplicationPanel.configurePreparation(this::showPreparation,
                busy -> { if (preparationWindow != null) preparationWindow.setBusy(busy); });

        // In the order the panels used to hear of a new session.
        addSessionListener(viewers::sessionChanged);
        addSessionListener(mainApplicationPanel::sessionChanged);
        addSessionListener(files -> configurationApplicationPanel.sessionChanged());
        addSessionListener(stretchPanel::sessionChanged);
        addSessionListener(detectionConfigurationPanel::sessionChanged);

        tabbedPane.addTab("Main", mainApplicationPanel);
        tabbedPane.addTab("Astrometry Config", configurationApplicationPanel);
        tabbedPane.addTab("Detection Settings", detectionConfigurationPanel);
        tabbedPane.addTab("Appearance", new AppearancePanel(startupAppearance, appearanceWarning,
                AppearanceSettings.defaultFile(), storage, () -> closing, this::requestRestart));

        configurationApplicationPanel.refreshComponents();
        setTabEnabled(configurationApplicationPanel, true);
        setTabEnabled(detectionConfigurationPanel, false);
        installHelpMenu();
        // Resizable, sized to the screen (wide enough for one workflow row) or restored from the last session.
        saveWindowPlacement = WindowPlacement.install(frmIpodImage, storage, mainApplicationPanel.preferredSingleRowWidth());
        frmIpodImage.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                int closeOperation = frmIpodImage.getDefaultCloseOperation();
                frmIpodImage.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
                if (closing) return;
                if (saveWindowPlacement != null) saveWindowPlacement.run();
                closing = true;
                closeSessionResources();
                finishStorage(closeOperation == JFrame.EXIT_ON_CLOSE);
            }

            @Override
            public void windowClosed(WindowEvent e) {
                closeSessionResources();
            }
        });

        // No menu bar: importing is the first button of the Main tab's workflow strip (or a folder dropped on the
        // window), and the "new version" notice sits next to the Help menu at the right end of the tab bar.

        TransferHandler folderDrop = new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor) && mainApplicationPanel.isImportEnabled();
            }

            @Override
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) {
                    return false;
                }
                try {
                    List<File> files = (List<File>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.isEmpty()) {
                        return false;
                    }
                    File dropped = files.get(0);
                    importFolder(dropped.isDirectory() ? dropped : dropped.getParentFile());
                    return true;
                } catch (Exception e) {
                    logger.log(Level.WARNING, "Could not import the dropped folder", e);
                    return false;
                }
            }
        };
        frmIpodImage.setTransferHandler(folderDrop);
        mainApplicationPanel.installFolderDrop(folderDrop);

        startReleaseCheck();
    }

    private void closeSessionResources() {
        closing = true;
        restartCheck.stop();
        restartRequested = false;
        jobCoordinator.cancel();
        if (preparationTask != null) preparationTask.cancel();
        if (preparationWindow != null) preparationWindow.dispose();
        viewers.closeAll();
        if (configurationApplicationPanel != null) configurationApplicationPanel.close();
        if (detectionConfigurationPanel != null) detectionConfigurationPanel.close();
        if (mainApplicationPanel != null) mainApplicationPanel.closeSessionViews();
        sessions.close();
        storage.close();
        ReportLookupProxyServer.getInstance().stop();
    }

    /** Joins processing cleanup and drains writes on a shutdown worker, then closes on the EDT. */
    private void finishStorage(boolean exit) {
        finishStorage(exit, null);
    }

    /** Commits restart only after processing cleanup and accepted writes finish; relaunch waits for this JVM's exit. */
    private void finishStorage(boolean exit, ApplicationRestart.Pending restart) {
        var stoppingJob = jobCoordinator.workCompletion().toCompletableFuture();
        new Thread(() -> {
            try {
                stoppingJob.get(30, java.util.concurrent.TimeUnit.SECONDS);
                storage.finish();
                String restartProblem = null;
                if (restart != null) {
                    try { restart.commit(); }
                    catch (java.io.IOException failure) {
                        restart.close();
                        restartProblem = "Appearance is saved, but automatic restart failed. Start SpacePixels again manually.\n"
                                + failure.getMessage();
                    }
                }
                String problem = restartProblem;
                EventQueue.invokeLater(() -> {
                    if (storage.getSessionWriteFailure() != null) {
                        JOptionPane.showMessageDialog(frmIpodImage,
                                "A session metadata write failed. Some edits may not have been saved.\n"
                                        + storage.getSessionWriteFailure().getMessage(),
                                "Session save error", JOptionPane.WARNING_MESSAGE);
                    }
                    if (!storage.getSettingsFailures().isEmpty()) {
                        StringBuilder details = new StringBuilder("Some application defaults may not have been saved.\n");
                        storage.getSettingsFailures().forEach((target, failure) ->
                                details.append(target).append(": ").append(failure.getMessage()).append('\n'));
                        JOptionPane.showMessageDialog(frmIpodImage, details.toString(),
                                "Settings save error", JOptionPane.WARNING_MESSAGE);
                    }
                    if (problem != null) JOptionPane.showMessageDialog(frmIpodImage, problem,
                            "Restart unavailable", JOptionPane.WARNING_MESSAGE);
                    frmIpodImage.dispose();
                    if (exit) System.exit(0);
                });
            } catch (Exception failure) {
                logger.log(Level.WARNING, "Application work or file writes have not finished", failure);
                EventQueue.invokeLater(() -> {
                    int answer = JOptionPane.showConfirmDialog(frmIpodImage,
                            "Processing cleanup or file writes have not finished. Wait and try closing again?\n" + failure.getMessage(),
                            "Pending work", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                    if (answer == JOptionPane.YES_OPTION) {
                        finishStorage(exit, restart);
                    } else {
                        if (restart != null) restart.close();
                        frmIpodImage.dispose();
                        if (exit) System.exit(1);
                    }
                });
            }
        }, "SpacePixels-session-shutdown").start();
    }

    /** Requests an explicit restart without cancelling a running detection, import or report write. Called on the EDT. */
    void requestRestart() {
        if (closing || restartRequested || preparingRestart) return;
        restartRequested = true;
        mainApplicationPanel.showStatus("Appearance saved. SpacePixels will restart when the current task finishes.");
        restartCheck.start();
        restartWhenIdle();
    }

    /** Waits for the job outcome, then prepares the replacement on a worker before releasing the current session. */
    private void restartWhenIdle() {
        if (closing || !restartRequested || preparingRestart || jobCoordinator.current() != null) return;
        restartCheck.stop();
        preparingRestart = true;
        new Thread(() -> {
            try {
                ApplicationRestart.Pending pending = restartLauncher.prepare();
                EventQueue.invokeLater(() -> {
                    if (closing) { pending.close(); return; }
                    saveWindowPlacement.run();
                    closing = true;
                    closeSessionResources();
                    finishStorage(true, pending);
                });
            } catch (Exception failure) {
                EventQueue.invokeLater(() -> {
                    preparingRestart = false;
                    restartRequested = false;
                    if (closing) return;
                    mainApplicationPanel.showStatus("Appearance saved. Please restart SpacePixels manually.");
                    JOptionPane.showMessageDialog(frmIpodImage,
                            "Automatic restart could not start. Your appearance is saved and this window can stay open.\n"
                                    + failure.getMessage(), "Restart unavailable", JOptionPane.WARNING_MESSAGE);
                });
            }
        }, "SpacePixels-restart-prepare").start();
    }

    /** Asks for a folder of aligned frames and imports it. */
    public void chooseAndImportFolder() {
        logger.info("Will try to import FITS/XISF files.");
        final JFileChooser fc = WindowSizing.fileChooser(null);
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Folder containing aligned FITS or XISF images");
        if (fc.showOpenDialog(frmIpodImage) == JFileChooser.APPROVE_OPTION) {
            importFolder(fc.getSelectedFile());
        }
    }

    /** Imports a folder of aligned frames in the background. */
    public void importFolder(File folder) {
        importFolder(folder, ignored -> { });
    }

    /** Imports through the existing guarded handover, with an optional follow-up only after successful installation. */
    private void importFolder(File folder, java.util.function.Consumer<ProcessingSession> imported) {
        if (folder != null && folder.isDirectory()) {
            GuiFitsImportInteraction interaction = new GuiFitsImportInteraction(applicationSettings.getConfig().sirilExecutablePath);
            JobCoordinator.Admission admission = jobCoordinator.start(JobKind.IMPORT, sessions.current(),
                    new FitsImportTask(folder, storage, interaction),
                    (handle, outcome) -> importFinished(handle.session(), outcome, imported, interaction));
            if (!admission.admitted()) {
                mainApplicationPanel.showStatus(admission.refusal());
            }
        }
    }

    /** Registers a panel to hear, on the event thread, when the session changes. */
    void addSessionListener(SessionListener listener) {
        sessionListeners.add(listener);
    }

    private void fireSessionChanged(FitsFileInformation[] files) {
        for (SessionListener listener : sessionListeners) {
            listener.sessionChanged(files);
        }
    }

    /**
     * The end of an import: installs the imported session, or says why there is none. When the observer chose to
     * prepare raw colour exposures instead, the preparation window opens on their folder.
     */
    private void importFinished(ProcessingSession expectedSession, JobOutcome<FitsImportTask.Result> outcome,
                                java.util.function.Consumer<ProcessingSession> afterImport, GuiFitsImportInteraction interaction) {
        if (closing) return;
        if (outcome instanceof JobOutcome.Completed<FitsImportTask.Result> completed) {
            // The session's solver reads the window's settings, so Astrometry Config edits reach the next solve.
            ProcessingSession imported = new ProcessingSession(new PlateSolveService(applicationSettings.getConfig()),
                    completed.result().files(), completed.result().lastReport(), completed.result().metadata(),
                    storage, EventQueue::invokeLater);
            if (completed.result().overlays() != null) imported.setLastRun(completed.result().overlays());
            if (sessions.replace(expectedSession, imported)) {
                installSession(imported);
                mainApplicationPanel.showLastReport(imported.getLastReport());
                if (completed.result().overlayNotice() != null) mainApplicationPanel.showStatus(completed.result().overlayNotice());
                afterImport.accept(imported);
                String dataQuality = completed.result().dataQualityNotice();
                if (dataQuality != null) EventQueue.invokeLater(() -> JOptionPane.showMessageDialog(frmIpodImage,
                        "<html><body style='width: 420px;'>" + dataQuality.replace("&", "&amp;").replace("<", "&lt;")
                                + "</body></html>", "Data-Quality Masks", JOptionPane.INFORMATION_MESSAGE));
                if (!completed.result().intermediates().isEmpty()) offerToRemoveWorkingFolders(completed.result().preparation());
            }
            return;
        }
        if (!sessions.isCurrent(expectedSession)) return;
        if (outcome instanceof JobOutcome.Declined<FitsImportTask.Result>) {
            // Nothing was imported, for example because a conversion was declined: the open session stays.
            mainApplicationPanel.showStatus(sessions.current() != null
                    ? "Nothing imported; the open session is unchanged." : "No files loaded");
            if (interaction.preparationFolder() != null) showPreparation(interaction.preparationFolder());
        } else if (outcome instanceof JobOutcome.Failed<FitsImportTask.Result> failed) {
            mainApplicationPanel.showStatus("Import failed");
            FailureDialog.show(frmIpodImage, "Import Error", "Error loading files: " + failed.reason(), failed.cause());
        }
        // The session is unchanged, and the end of the lock opened the session tabs only if there is one.
    }

    /**
     * After an import that converted or aligned frames, names the working folders it left in the source folder, with
     * what each holds and its size, and removes them when the observer agrees. The imported frames and the original
     * images are never among them. Sizes are measured and folders removed off the event thread.
     */
    private void offerToRemoveWorkingFolders(eu.startales.spacepixels.preparation.SessionPreparation.Result preparation) {
        Thread measure = new Thread(() -> {
            StringBuilder list = new StringBuilder();
            long total = 0;
            for (File folder : preparation.intermediates()) {
                long bytes = eu.startales.spacepixels.preparation.SessionPreparation.size(folder);
                total += bytes;
                list.append("<li><b>").append(html(folder.getName())).append("</b>: ")
                        .append(eu.startales.spacepixels.preparation.SessionPreparation.describe(folder))
                        .append(" (").append(sizeText(bytes)).append(")</li>");
            }
            String message = "<html><body style='width: 460px;'><p>The import made working folders in <b>"
                    + html(preparation.source().getName()) + "</b> on the way to the imported frames:</p><ul>" + list
                    + "</ul><p>The imported frames are in <b>" + html(preparation.folder().getName()) + "</b>, and the "
                    + "original images stay where they are. Remove the working folders (" + sizeText(total) + ")?</p></body></html>";
            EventQueue.invokeLater(() -> {
                if (closing) return;
                String[] options = {"Remove Working Folders", "Keep Them"};
                int choice = JOptionPane.showOptionDialog(frmIpodImage, message, "Working Folders",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
                if (choice != 0) return;
                Thread remove = new Thread(() -> {
                    int removed = eu.startales.spacepixels.preparation.SessionPreparation.removeIntermediates(preparation.source(),
                            preparation.intermediates(), preparation.existingFolders(), preparation.folder());
                    int left = preparation.intermediates().size() - removed;
                    EventQueue.invokeLater(() -> mainApplicationPanel.showStatus("Removed " + removed + " working folder"
                            + (removed == 1 ? "" : "s") + (left > 0 ? "; " + left + " could not be removed (see the log)." : ".")));
                }, "remove-working-folders");
                remove.setDaemon(true);
                remove.start();
            });
        }, "measure-working-folders");
        measure.setDaemon(true);
        measure.start();
    }

    private static String html(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String sizeText(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(java.util.Locale.ROOT, "%.0f MB", bytes / (double) (1L << 20));
        return String.format(java.util.Locale.ROOT, "%.0f kB", bytes / 1024.0);
    }

    /**
     * Opens one modeless preparation window; all entry points share the main command's availability rules. With a
     * folder, the window inspects it as the lights, as after a raw colour import or batch operation.
     */
    private void showPreparation(java.nio.file.Path lights) {
        if (closing || jobCoordinator.current() != null) return;
        if (preparationWindow == null || !preparationWindow.isDisplayable()) {
            preparationWindow = new PreparationWindow(frmIpodImage, applicationSettings, storage, () -> closing,
                    this::prepareFrames, () -> {
                        if (jobCoordinator.current() != null && jobCoordinator.current().kind() == JobKind.FRAME_PREPARATION) jobCoordinator.cancel();
                    });
        }
        preparationWindow.setVisible(true);
        preparationWindow.toFront();
        if (lights != null) preparationWindow.startWithLights(lights);
    }

    /** Imports a prepared result through the ordinary guarded handover, closing its window only after successful installation. */
    private void prepareFrames(PreparationPanel.Selection selected) {
        PreparationWindow owner = preparationWindow;
        if (closing || owner == null) return;
        var task = new FramePreparationTask(selected.request(),
                eu.startales.spacepixels.fits.ImageScaling.interactive(new GuiFitsImportInteraction()));
        preparationTask = task;
        JobCoordinator.Admission admission = jobCoordinator.start(JobKind.FRAME_PREPARATION, sessions.current(),
                task, (handle, outcome) -> {
                    if (preparationTask == task) preparationTask = null;
                    if (closing || owner != preparationWindow || !owner.isDisplayable()) return;
                    if (outcome instanceof JobOutcome.Completed<FramePreparationService.Result> completed) {
                        owner.completed(completed.result());
                        if (selected.importFrames() && sessions.isCurrent(handle.session())) {
                            importFolder(completed.result().aligned().toFile(), imported -> {
                                if (!closing && owner == preparationWindow && owner.isDisplayable() && sessions.isCurrent(imported)) {
                                    preparationWindow = null;
                                    String message = "Imported " + imported.getFiles().length + " of " + completed.result().inputFrames()
                                            + " prepared frames."
                                            + (completed.result().excluded().isEmpty() ? "" : " Siril excluded " + completed.result().excluded().size() + " during registration.")
                                            + " The new dataset is ready.";
                                    mainApplicationPanel.showStatus(message);
                                    owner.imported(() -> JOptionPane.showMessageDialog(frmIpodImage, message, "Prepared frames imported", JOptionPane.INFORMATION_MESSAGE));
                                }
                            });
                        }
                    } else if (outcome instanceof JobOutcome.Failed<?> failed) {
                        owner.failed(failed.reason());
                        FailureDialog.show(owner, "Preparation failed", failed.reason(), failed.cause());
                    } else owner.failed("Preparation cancelled. The open session is unchanged; logs and run metadata are retained.");
                });
        if (!admission.admitted()) { preparationTask = null; owner.failed(admission.refusal()); }
    }

    /** Makes the imported folder the window's session, in place of the one before it. */
    private void installSession(ProcessingSession session) {
        FitsFileInformation[] filesInfo = session.getFiles();

        // Update UI components
        AbstractTableModel tableModel = new FitsFileTableModel(filesInfo);
        mainApplicationPanel.setTableModel(tableModel);

        setSessionTabsEnabled(true);

        fireSessionChanged(filesInfo);

        int unusableTimestampCount = 0;
        StringBuilder examples = new StringBuilder();
        for (FitsFileInformation fileInfo : filesInfo) {
            if (fileInfo != null && fileInfo.hasDisplayableObservationDateWithoutUsableTimestamp()) {
                unusableTimestampCount++;
                if (examples.length() < 700) {
                    examples.append(" - ")
                            .append(fileInfo.getFileName())
                            .append(": ")
                            .append(fileInfo.getObservationTimestampDiagnostics())
                            .append("\n");
                }
            }
        }

        if (unusableTimestampCount > 0) {
            JOptionPane.showMessageDialog(
                    frmIpodImage,
                    "SpacePixels imported " + unusableTimestampCount + " file(s) with a visible FITS date/time\n" +
                            "that still could not be converted into the timestamp passed to JTransient.\n\n" +
                            "Those frames will be sent with no usable timing information, so time-based linking\n" +
                            "and any timing-sensitive diagnostics may be skipped or degraded.\n\n" +
                            "Examples:\n" + examples,
                    "Timestamp Parsing Warning",
                    JOptionPane.WARNING_MESSAGE);
        }

        // --- Issue warning for large datasets ---
        if (filesInfo.length > 100) {
            JOptionPane.showMessageDialog(frmIpodImage,
                    "You have imported a large dataset (" + filesInfo.length + " files).\n" +
                    "Please be aware that running the standard detection pipeline on the entire dataset at once may cause the application to run out of memory depending on your system's resources.\n\n" +
                    "Consider using the Iterative Detection option with a safe frame limit.",
                    "Large Dataset Warning", JOptionPane.WARNING_MESSAGE);
        }
    }

    // --- HELPER METHODS ---

    /**
     * The settings tabs that follow the session job lock: Astrometry Config and Detection Settings. They are found by their
     * panel, not by their position.
     */
    void setSessionTabsEnabled(boolean state) {
        setTabEnabled(configurationApplicationPanel, state || sessions.current() == null && jobCoordinator.current() == null);
        setTabEnabled(detectionConfigurationPanel, state);
    }

    private void setTabEnabled(Component component, boolean state) {
        int index = tabbedPane.indexOfComponent(component);
        if (index >= 0) {
            tabbedPane.setEnabledAt(index, state);
        }
    }

    // --- GETTERS AND SETTERS ---

    public JobCoordinator getJobCoordinator() {
        return jobCoordinator;
    }

    public ViewerRegistry getViewers() { return viewers; }

    public BlinkFrame getBlinkFrame() {
        return blinkFrame;
    }

    public ApplicationSettings getApplicationSettings() { return applicationSettings; }

    /** The single application queue for settings writes and ordered session I/O. */
    public ApplicationStorage getStorage() { return storage; }

    boolean isClosing() { return closing; }

    public ProcessingSession getSession() { return sessions.current(); }

    public boolean isCurrentSession(ProcessingSession session) { return sessions.isCurrent(session); }

    public <R> JobCoordinator.OutcomeHandler<R> forCurrentSession(JobCoordinator.OutcomeHandler<R> handler) {
        return (handle, outcome) -> sessions.applyIfCurrent(handle.session(), () -> handler.handle(handle, outcome));
    }

    public FitsFileInformation getSelectedFile() {
        return mainApplicationPanel.getSelectedFileInformation();
    }

    public FitsFileInformation[] getSelectedFiles() {
        return mainApplicationPanel.getSelectedFilesInformation();
    }

    public MainApplicationPanel getMainApplicationPanel() {
        return mainApplicationPanel;
    }

    public ConfigurationPanel getConfigurationApplicationPanel() {
        return configurationApplicationPanel;
    }

    /** Opens the shared stretch workspace on a caller's frame, or Main's selected frame. EDT only. */
    private void showStretchEditor(FitsFileInformation frame) {
        if (sessions.current() == null || closing) return;
        if (stretchEditorWindow == null || !stretchEditorWindow.isDisplayable()) {
            stretchEditorWindow = viewers.register(new StretchEditorWindow(frmIpodImage, stretchPanel));
        }
        FitsFileInformation selected = frame == null ? mainApplicationPanel.getSelectedFileInformation() : frame;
        stretchEditorWindow.showEditor();
        if (!stretchPanel.selectPreviewFrame(selected)) stretchEditorWindow.setVisible(false);
    }

    public StretchPanel getStretchPanel() {
        return stretchPanel;
    }

    public DetectionConfigurationPanel getDetectionConfigurationPanel() {
        return detectionConfigurationPanel;
    }

    public void setMainViewEnabled(boolean state) {
        setTabEnabled(mainApplicationPanel, state);
    }

    public JTabbedPane getTabbedPane() {
        return tabbedPane;
    }

    public Frame getFrame() {return frmIpodImage;}

    private void startReleaseCheck() {
        Thread releaseCheckThread = new Thread(() -> {
            try {
                ReleaseInfo latestRelease = fetchLatestReleaseInfo();
                if (latestRelease != null && isVersionNewer(latestRelease.versionTag, version)) {
                    SwingUtilities.invokeLater(() -> showUpdateNotice(latestRelease));
                }
            } catch (Exception e) {
                logger.fine("Release check skipped: " + e.getMessage());
            }
        }, "SpacePixels-ReleaseCheck");
        releaseCheckThread.setDaemon(true);
        releaseCheckThread.start();
    }

    private ReleaseInfo fetchLatestReleaseInfo() throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(LATEST_RELEASE_API_URL).openConnection();
        connection.setConnectTimeout(RELEASE_CHECK_TIMEOUT_MS);
        connection.setReadTimeout(RELEASE_CHECK_TIMEOUT_MS);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", HttpIdentity.userAgent());

        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new IllegalStateException("GitHub release API returned HTTP " + responseCode);
        }

        try (InputStreamReader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            String latestTag = root.has("tag_name") && !root.get("tag_name").isJsonNull() ? root.get("tag_name").getAsString() : null;
            String latestUrl = root.has("html_url") && !root.get("html_url").isJsonNull() ? root.get("html_url").getAsString() : RELEASES_PAGE_URL;

            if (latestTag == null || latestTag.isBlank()) {
                return null;
            }
            return new ReleaseInfo(latestTag, latestUrl);
        } finally {
            connection.disconnect();
        }
    }

    private boolean isVersionNewer(String candidateVersion, String currentVersion) {
        List<Integer> candidateParts = extractVersionNumbers(candidateVersion);
        List<Integer> currentParts = extractVersionNumbers(currentVersion);

        if (!candidateParts.isEmpty() && !currentParts.isEmpty()) {
            int maxParts = Math.max(candidateParts.size(), currentParts.size());
            for (int i = 0; i < maxParts; i++) {
                int candidatePart = i < candidateParts.size() ? candidateParts.get(i) : 0;
                int currentPart = i < currentParts.size() ? currentParts.get(i) : 0;
                if (candidatePart != currentPart) {
                    return candidatePart > currentPart;
                }
            }
            return false;
        }

        return !candidateVersion.equalsIgnoreCase(currentVersion);
    }

    private List<Integer> extractVersionNumbers(String versionText) {
        List<Integer> numbers = new ArrayList<>();
        Matcher matcher = Pattern.compile("(\\d+)").matcher(versionText);
        while (matcher.find()) {
            numbers.add(Integer.parseInt(matcher.group(1)));
        }
        return numbers;
    }

    private void showUpdateNotice(ReleaseInfo latestRelease) {
        logger.info("New SpacePixels release available: " + latestRelease.versionTag);

        updateNoticeLabel.setText("New version " + latestRelease.versionTag + " ↗");
        updateNoticeLabel.setToolTipText("A newer SpacePixels release is available. Click to open the releases page.");
        updateNoticeLabel.setVisible(true);
        updateNoticeLabel.getParent().revalidate();
        for (var listener : updateNoticeLabel.getActionListeners()) updateNoticeLabel.removeActionListener(listener);
        updateNoticeLabel.addActionListener(event -> openInBrowser(latestRelease.htmlUrl));
    }

    /** A Help menu at the right end of the tab bar, so it is reachable from every tab; the update notice stays beside it. */
    private void installHelpMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(helpItem("User Manual", "Open the SpacePixels user manual in your browser: workflows, the report and examples.",
                () -> openInBrowser(MANUAL_URL)));
        menu.add(helpItem("Tips", "Short tips on features you may not have met yet.", this::showTips));
        menu.add(helpItem("Acknowledgements", "Contributors, external services, catalogues and software used by SpacePixels.",
                () -> AcknowledgementsDialog.show(frmIpodImage)));
        menu.addSeparator();
        menu.add(helpItem("About SpacePixels", "Version, copyright and license.",
                () -> new AboutDialog(frmIpodImage, this::openInBrowser, () -> AcknowledgementsDialog.show(frmIpodImage)).setVisible(true)));
        JButton help = new JButton("Help ▾");
        help.putClientProperty("JButton.buttonType", "borderless");
        help.setForeground(UiStyle.linkColor());
        help.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        help.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        help.setToolTipText("User manual, tips, acknowledgements and the version.");
        help.getAccessibleContext().setAccessibleName("Help menu");
        help.addActionListener(event -> menu.show(help, help.getWidth() - menu.getPreferredSize().width, help.getHeight()));
        updateNoticeLabel.setFont(updateNoticeLabel.getFont().deriveFont(Font.BOLD));
        updateNoticeLabel.setForeground(UIManager.getColor("Button.default.foreground"));
        updateNoticeLabel.setBackground(UIManager.getColor("Button.default.background"));
        updateNoticeLabel.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        updateNoticeLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        updateNoticeLabel.setVisible(false);

        // FlatLaf gives the trailing component the remaining width of the tab bar; keep the links at its right end.
        JPanel links = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        links.setOpaque(false);
        links.add(updateNoticeLabel);
        links.add(fixedCameraMenuButton());
        links.add(agentMenuButton());
        links.add(help);
        JPanel trailing = new JPanel(new GridBagLayout());
        trailing.setOpaque(false);
        GridBagConstraints right = new GridBagConstraints();
        right.weightx = 1;
        right.anchor = GridBagConstraints.EAST;
        trailing.add(links, right);
        tabbedPane.putClientProperty("JTabbedPane.trailingComponent", trailing);
    }

    /** The Meteor Watch menu: analyse a tripod sequence without a workspace or session, or reopen the latest report. */
    private JButton fixedCameraMenuButton() {
        JButton button = new JButton("Meteor Watch \u25be", new MeteorWatchIcon(18));
        button.setName("fixedCameraMenu");
        button.putClientProperty("JButton.buttonType", "borderless");
        button.setForeground(UiStyle.linkColor());
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        button.setToolTipText("Finds meteors, satellites, aircraft and flashes in a night of pictures from a camera on a fixed tripod.");
        button.getAccessibleContext().setAccessibleName("Meteor Watch menu");
        button.addActionListener(event -> {
            JPopupMenu menu = new JPopupMenu();
            menu.add(helpItem("Analyse frames\u2026", "Choose the folder with the night's pictures, a few settings and run; no session is needed.",
                    () -> FixedCameraTransientsDialog.open(frmIpodImage, mainApplicationPanel, applicationSettings, storage)));
            File last = FixedCameraTransientsDialog.latestReport();
            if (last != null) {
                menu.add(helpItem("Open last report", last.getPath(),
                        () -> FixedCameraTransientsDialog.openReport(last, frmIpodImage)));
            }
            menu.show(button, button.getWidth() - menu.getPreferredSize().width, button.getHeight());
        });
        return button;
    }

    /**
     * The Agent menu beside Help: the prompt that starts the user's own AI agent on the open session (F61), a board an
     * agent wrote for review (F38), the recent boards, and how agents write them. No session needs to be open.
     */
    private JButton agentMenuButton() {
        JButton agent = new JButton("Agent ▾");
        agent.setName("agentMenu");
        agent.putClientProperty("JButton.buttonType", "borderless");
        agent.setForeground(UiStyle.linkColor());
        agent.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        agent.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        agent.setToolTipText("Work with your own AI agent: a prompt that starts it on this session, and the boards it prepares for you to review.");
        agent.getAccessibleContext().setAccessibleName("Agent menu");
        agent.addActionListener(event -> {
            JPopupMenu menu = new JPopupMenu();
            menu.add(helpItem("Copy prompt for an agent…", "The text to paste into your own AI agent to discuss this session:"
                    + " where the command line, the documentation and the session's files are.", this::openAgentPrompt));
            menu.add(helpItem("Open board…", "Open a board (.board.json) to review the agent's pictures and blinks and mark them.",
                    this::chooseBoard));
            List<File> recent = BoardWindow.recentBoards();
            if (!recent.isEmpty()) {
                menu.addSeparator();
                for (File board : recent) {
                    menu.add(helpItem(BoardWindow.describe(board), board.getPath(), () -> BoardWindow.open(frmIpodImage, board)));
                }
                menu.add(helpItem("Clear recent boards", "Forget the recently opened boards; the files stay.", BoardWindow::clearRecent));
            }
            menu.addSeparator();
            menu.add(helpItem("How agents make boards", "The board and review file formats, in the command line's documentation.",
                    () -> openInBrowser(CLI_BOARDS_URL)));
            menu.show(agent, agent.getWidth() - menu.getPreferredSize().width, agent.getHeight());
        });
        return agent;
    }

    /** Opens the prompt for an agent on the open session and its last report, or on no session. */
    private void openAgentPrompt() {
        ProcessingSession session = sessions.current();
        File lastReport = session == null ? null : session.getLastReport();
        AgentPromptDialog.open(frmIpodImage, session == null ? null : session.getFolder(),
                lastReport == null ? null : lastReport.getAbsoluteFile().getParentFile());
    }

    /** Asks for a board file, starting in the folder of the latest board, and opens it. */
    private void chooseBoard() {
        List<File> recent = BoardWindow.recentBoards();
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(recent.isEmpty() ? null : recent.getFirst().getParentFile());
        chooser.setDialogTitle("Open board");
        chooser.setFileFilter(new javax.swing.filechooser.FileFilter() {
            @Override public boolean accept(File f) { return f.isDirectory() || f.getName().endsWith(eu.startales.spacepixels.board.Board.SUFFIX); }
            @Override public String getDescription() { return "Agent boards (*.board.json)"; }
        });
        if (chooser.showOpenDialog(frmIpodImage) == javax.swing.JFileChooser.APPROVE_OPTION) {
            BoardWindow.open(frmIpodImage, chooser.getSelectedFile());
        }
    }

    private static JMenuItem helpItem(String text, String tooltip, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.setToolTipText(tooltip);
        item.addActionListener(event -> action.run());
        return item;
    }

    /** Opens the tips over the main window; they stay available from the Help menu. */
    private void showTips() {
        if (tipsDialog == null) {
            tipsDialog = new TipsDialog(frmIpodImage, this::openInBrowser);
        }
        tipsDialog.open();
    }

    private void openInBrowser(String url) {
        if (!Desktop.isDesktopSupported()) {
            return;
        }
        try {
            Desktop.getDesktop().browse(URI.create(url));
        } catch (Exception e) {
            logger.warning("Failed to open " + url + ": " + e.getMessage());
        }
    }
}
