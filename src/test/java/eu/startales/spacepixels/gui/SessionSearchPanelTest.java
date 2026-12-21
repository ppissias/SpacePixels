package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.fits.FitsImportInteraction;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryReport;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.mpc.TargetedSearchTest;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.platesolve.SessionSolving;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import static org.junit.Assert.*;

/** The Follow-up planner's Search a session tab, on synthetic plate-solved sessions, built off-screen. */
public class SessionSearchPanelTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static SessionSearchPanel panel(OrbitDetermination.Solution solution) throws Exception {
        return panel(solution, null);
    }

    private static SessionSearchPanel panel(OrbitDetermination.Solution solution, SessionSearchPanel.Keeper kept) throws Exception {
        return panel(solution, kept, null);
    }

    private static SessionSearchPanel panel(OrbitDetermination.Solution solution, SessionSearchPanel.Keeper kept,
                                            Supplier<AppConfig> config) throws Exception {
        var panel = new AtomicReference<SessionSearchPanel>();
        SwingUtilities.invokeAndWait(() -> panel.set(new SessionSearchPanel(() -> TargetedSearch.Fitted.of(solution), () -> TargetedSearchTest.SITE,
                "T7", kept, config)));
        return panel.get();
    }

    /** A specified report supplies the exact set of searched frames and a measured track appears as evidence. */
    @Test public void opensExactReportAndFindsSavedTrack() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("processed");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 8,
                Duration.ofMinutes(5), 12, solution.orbit());
        var fitted = TargetedSearch.Fitted.of(solution);
        var all = TargetedSearch.path(fitted, session, null, null, null, TargetedSearchTest.SITE);
        var correction = new eu.startales.spacepixels.platesolve.PlateSolutionCorrection();
        correction.solutionKey = all.wcs().solutionKey();
        correction.beforeMedianPx = 0.1;
        eu.startales.spacepixels.platesolve.PlateSolutionCorrection.save(session, correction);
        File report = new File(session, "detections_20260411_000000");
        assertTrue(report.mkdir());
        var frames = new com.google.gson.JsonArray();
        var measurements = new com.google.gson.JsonArray();
        for (int i = 0; i < 4; i++) {
            var sample = all.frames().get(i);
            var file = sample.file();
            var frame = new com.google.gson.JsonObject();
            frame.addProperty("fileName", file.getFileName());
            frame.addProperty("timestampMillis", file.getObservationTimestamp());
            frame.addProperty("exposureMillis", file.getExposureDurationMillis());
            frame.addProperty("width", file.getSizeWidth());
            frame.addProperty("height", file.getSizeHeight());
            frames.add(frame);
            var measurement = new com.google.gson.JsonObject();
            measurement.addProperty("frameNumber", i + 1);
            measurement.addProperty("x", sample.x());
            measurement.addProperty("y", sample.y());
            measurements.add(measurement);
        }
        var finding = new com.google.gson.JsonObject();
        finding.addProperty("id", "T21");
        finding.add("positions", measurements);
        var findings = new com.google.gson.JsonArray();
        findings.add(finding);
        var data = new com.google.gson.JsonObject();
        data.add("inputFrames", frames);
        data.add("findings", findings);
        java.nio.file.Files.writeString(new File(report, "report-data.json").toPath(), data.toString());

        var evidence = SessionReportEvidence.load(report, fitted, TargetedSearchTest.SITE);
        assertEquals(1, evidence.tracks().size());
        assertEquals("T21", evidence.tracks().getFirst().source().objectId());
        assertTrue(evidence.tracks().getFirst().match().agrees());

        var tab = panel(solution);
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(report));
            tab.awaitWork();
            assertTrue(tab.planText(), tab.planText().contains("4 frames on the predicted path"));
            assertTrue(tab.searchButton().isEnabled());
        } finally {
            tab.close();
        }
    }

    /** A short visit with a faint object on a possible orbit: the tab plans the search, finds it and shows its review. */
    @Test public void findsTheObjectAndShowsItsReview() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("session");
        double[] object = TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 12, solution.recoverySamples().getLast());
        File report = new File(session, "detections_20260411_000000");
        assertTrue(report.mkdir());
        assertEquals("a report folder leads to its session's frames", session.getCanonicalFile(),
                SessionSearchPanel.preparedFolder(report).getCanonicalFile());

        var itf = eu.startales.spacepixels.testsupport.ItfFixture.archive(temporary.newFile("itf.txt.gz").toPath());
        var itfDeclined = new java.util.concurrent.atomic.AtomicBoolean(true);
        var handed = new AtomicReference<File>();
        var asked = new AtomicReference<File>();
        var linkComplete = new AtomicReference<BiConsumer<SessionSearchPanel.LinkOutcome, String>>();
        var checkingKnown = new CountDownLatch(1);
        var finishKnownCheck = new CountDownLatch(1);
        var tab = panel(solution, new SessionSearchPanel.Keeper() {
            @Override
            public void link(File folder, BiConsumer<SessionSearchPanel.LinkOutcome, String> onComplete) {
                handed.set(folder);
                linkComplete.set(onComplete);
            }

            @Override public RecoveryReport.Info checkKnown(File folder) throws Exception {
                asked.set(folder);
                checkingKnown.countDown();
                finishKnownCheck.await();
                throw new java.io.IOException("JPL did not answer.");
            }

            @Override public SessionSearchPanel.ItfCheck itfCheck() {
                return itfDeclined.get() ? null : (folder, progress) -> RecoveryReport.checkItf(folder, itf, java.time.Instant.now(), null);
            }
        });
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(report));
            tab.awaitWork();
            assertNotNull(tab.planText(), tab.plan());
            assertNull(tab.plan().refusal());
            assertTrue(tab.planText(), tab.planText().contains("12 frames on the predicted path") && tab.planText().contains("Searches an ellipse"));
            assertTrue(tab.searchButton().isEnabled());
            assertFalse("within 3′ nothing to search anyway", tab.wideButton().isVisible());

            SwingUtilities.invokeAndWait(() -> tab.searchButton().doClick());
            tab.awaitWork();
            var review = tab.review();
            assertNotNull(tab.verdictText(), review);
            var r = review.result();
            assertEquals(r.verdict(), TargetedSearch.FOUND, r.verdict());
            assertTrue(tab.verdictText(), tab.verdictText().contains("<b>Found</b>"));
            double[] found = r.at(r.framesOnPath() / 2);
            assertEquals(object[0], found[0], 1.5);
            assertEquals(object[1], found[1], 1.5);
            assertNotNull(review.stack());
            assertEquals("a stack per control place", r.controlSnr().size(), review.controlStacks().size());
            assertNotNull("the signal map is drawn", review.map());
            assertFalse("measured in sub-stacks", review.measured().isEmpty());
            // A found night can be kept: a recovery report beside the frames, handed on to be linked.
            assertTrue(tab.keepButton().isVisible() && tab.keepButton().isEnabled());
            SwingUtilities.invokeAndWait(() -> {
                assertFalse("Stop is disabled after the search", tab.stopButton().isEnabled());
                tab.keepShown();
                assertFalse("Stop is disabled while saving the recovered night", tab.stopButton().isEnabled());
            });
            tab.awaitWork();
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull("The saved night is handed off for linking", linkComplete.get());
                assertFalse("Stop is disabled during linking", tab.stopButton().isEnabled());
                linkComplete.get().accept(null, null);
            });
            assertTrue("The automatic known-object check started", checkingKnown.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() ->
                    assertTrue("Stop is enabled during the known-object check", tab.stopButton().isEnabled()));
            finishKnownCheck.countDown();
            tab.awaitWork();
            assertFalse("Stop is disabled once the check finishes", tab.stopButton().isEnabled());
            assertNotNull(handed.get());
            assertEquals("the known objects are asked about next", handed.get(), asked.get());
            assertTrue(tab.verdictText(), tab.verdictText().contains("were not checked: JPL did not answer."));
            assertTrue("declined", tab.verdictText().contains("(ITF) has not been checked"));
            assertTrue("can be asked again", tab.checkKnownButton().isVisible() && tab.checkKnownButton().isEnabled());
            // Both checks run from the one button, and neither waits for the other's success.
            itfDeclined.set(false);
            SwingUtilities.invokeAndWait(() -> tab.checkKnownButton().doClick());
            tab.awaitWork();
            assertTrue(tab.verdictText(), tab.verdictText().contains("were not checked: JPL did not answer."));
            assertTrue(tab.verdictText(), tab.verdictText().contains("No tracklet of that night"));
            assertNotNull(RecoveryReport.load(handed.get()).itf());
            assertEquals(session.getCanonicalFile(), handed.get().getParentFile().getCanonicalFile());
            assertTrue(handed.get().getName().startsWith(RecoveryReport.PREFIX));
            var info = RecoveryReport.load(handed.get());
            assertEquals("T7", info.object());
            assertFalse("kept once", tab.keepButton().isEnabled());
            // The stack along the motion found peaks in its middle, above its noise and above a control's stack.
            float sigma = eu.startales.spacepixels.board.Cutouts.Levels.of(review.stack()).sigma();
            assertTrue(peak(review.stack()) + " vs σ " + sigma, peak(review.stack()) > 3 * sigma);
            assertTrue(peak(review.stack()) > peak(review.controlStacks().getFirst()));
            if (System.getenv("SPACEPIXELS_PLANNER_PICTURES") != null) {
                var picture = new AtomicReference<BufferedImage>();
                SwingUtilities.invokeAndWait(() -> {
                    // Laid out in a frame that is never shown, then printed.
                    JFrame frame = new JFrame();
                    frame.getContentPane().add(tab);
                    frame.pack();
                    frame.setSize(1100, 760);
                    frame.validate();
                    BufferedImage image = new BufferedImage(tab.getWidth(), tab.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var g = image.createGraphics();
                    tab.printAll(g);
                    g.dispose();
                    picture.set(image);
                    frame.dispose();
                });
                javax.imageio.ImageIO.write(picture.get(), "png", new File(System.getenv("SPACEPIXELS_PLANNER_PICTURES"), "search.png"));
            }
        } finally {
            finishKnownCheck.countDown();
            tab.close();
        }
    }

    /** Beyond 3′ the tab refuses with the command line's words, and searches the whole ellipse when asked. */
    @Test public void searchesTheWholeEllipseWhenAsked() throws Exception {
        var solution = TargetedSearchTest.solution(0.02);
        File session = temporary.newFolder("wide");
        var samples = solution.recoverySamples();
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 6,
                Duration.ofMinutes(5), 25, samples.get(samples.size() * 3 / 4));
        var tab = panel(solution);
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(session));
            tab.awaitWork();
            assertNotNull(tab.plan().refusal());
            assertTrue(tab.planText(), tab.planText().contains("more than the 3.0′ the targeted search covers"));
            assertTrue(tab.planText(), tab.planText().contains("Search the whole ellipse anyway") && tab.planText().contains("places"));
            assertFalse(tab.searchButton().isEnabled());
            assertTrue(tab.wideButton().isVisible() && tab.wideButton().isEnabled());
            SwingUtilities.invokeAndWait(() -> tab.wideButton().doClick());
            tab.awaitWork();
            var r = tab.review().result();
            assertTrue(r.beyondLimit());
            assertEquals(tab.verdictText(), TargetedSearch.FOUND, r.verdict());
            assertTrue(tab.verdictText(), tab.verdictText().contains("beyond 3′"));
        } finally {
            tab.close();
        }
    }

    /** A folder without prepared frames is named as such. */
    @Test public void aFolderWithoutFramesIsRefused() throws Exception {
        var tab = panel(TargetedSearchTest.solution(0.0066));
        try {
            File empty = temporary.newFolder("empty");
            SwingUtilities.invokeAndWait(() -> tab.open(empty));
            assertTrue(tab.planText(), tab.planText().contains("No prepared frames"));
            assertFalse(tab.searchButton().isEnabled());
            // Images that are not prepared yet: the tab says how to prepare a few frames.
            File raw = temporary.newFolder("raw");
            for (int i = 1; i <= 2; i++) assertTrue(new File(raw, "light_" + i + ".fits.fz").createNewFile());
            SwingUtilities.invokeAndWait(() -> tab.open(raw));
            assertTrue(tab.planText(), tab.planText().contains("2 images that are not prepared yet")
                    && tab.planText().contains("no detection is needed"));
            assertFalse(tab.searchButton().isEnabled());
        } finally {
            tab.close();
        }
    }

    /**
     * Unprepared 32-bit float images without a plate solution: Prepare and search converts them into a prepared folder,
     * shows live progress, solves one frame, runs the Gaia check and automatically searches for the object. A failed
     * Gaia fetch warns in the review without blocking the search.
     */
    @Test public void preparesSolvesAndSearchesUnpreparedFrames() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        // Build a synthetic solved session first so we can capture its exact WCS headers, then save 32-bit float copies without WCS.
        File solvedRef = temporary.newFolder("solved_ref");
        double[] object = TargetedSearchTest.writeSession(solvedRef, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 6,
                Duration.ofMinutes(5), 18, solution.recoverySamples().getLast());
        Header wcsTemplate = readHeader(new File(solvedRef, "frame_03.fit"));

        File raw = temporary.newFolder("raw_visit");
        for (int k = 1; k <= 6; k++) writeFloatCopyWithoutWcs(new File(solvedRef, String.format("frame_%02d.fit", k)),
                new File(raw, String.format("light_%02d.fit", k)));

        AppConfig cfg = new AppConfig();
        cfg.astapExecutablePath = "C:\\fake\\astap.exe";
        var tab = panel(solution, null, () -> cfg);
        tab.interactions = (siril, progress) -> autoAcceptInteraction();
        List<String> progressSeen = new ArrayList<>();
        tab.solveStep = (files, settings, solvers, log, cancelled, attempts) -> {
            assertEquals(List.of(PlateSolveService.Solver.ASTAP), solvers);
            log.accept("solving " + files[files.length / 2].getFileName());
            copyWcsHeaders(wcsTemplate, new File(files[files.length / 2].getFilePath()));
            attempts.add("astap: solved");
            return new SessionSolving.Solved(PlateSolveService.Solver.ASTAP, files[files.length / 2].getFileName(), 1);
        };
        tab.gaiaStep = (preparedFolder, files, settings, log) -> {
            log.accept("asking Gaia");
            SwingUtilities.invokeAndWait(() -> {
                if (tab.progressShown()) progressSeen.add(tab.progressText());
            });
            return new SessionSolving.GaiaCheck(null, "failed: offline", null, null, true);
        };
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(raw));
            assertTrue(tab.prepareButton().isVisible() && tab.prepareButton().isEnabled());
            assertEquals("Prepare and search", tab.prepareButton().getText());
            assertEquals(PlateSolveService.Solver.ASTAP, tab.solverChoiceBox().getSelectedItem());
            assertTrue(tab.planText(), tab.planText().contains("Prepare and search"));

            SwingUtilities.invokeAndWait(() -> tab.prepareButton().doClick());
            // Wait for prepare -> open -> auto-search chain.
            for (int round = 0; round < 3; round++) {
                tab.awaitWork();
                SwingUtilities.invokeAndWait(() -> { });
            }
            assertFalse("live progress was shown during preparation", progressSeen.isEmpty());
            assertFalse("progress row hides when done", tab.progressShown());
            assertFalse("prepare button hides once solved", tab.prepareButton().isVisible());
            var review = tab.review();
            assertNotNull(tab.verdictText(), review);
            assertEquals(tab.verdictText(), TargetedSearch.FOUND, review.result().verdict());
            double[] found = review.result().at(review.result().framesOnPath() / 2);
            assertEquals(object[0], found[0], 1.5);
            assertEquals(object[1], found[1], 1.5);
            assertTrue("Gaia failure warning survives into the search review: " + tab.verdictText(),
                    tab.verdictText().contains("Gaia stars could not be fetched"));
        } finally {
            tab.close();
        }
    }

    /**
     * When solving fails after preparation, the prepared frames are kept, the tab switches to Solve and search with the
     * updated plan text, and trying another solver succeeds. Clicking Stop interrupts a blocked solve immediately.
     */
    @Test public void failedSolveTransitionsToSolveAndSearchAndStopInterrupts() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File solvedRef = temporary.newFolder("solved_ref2");
        TargetedSearchTest.writeSession(solvedRef, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 4,
                Duration.ofMinutes(5), 20, solution.recoverySamples().getLast());
        Header wcsTemplate = readHeader(new File(solvedRef, "frame_02.fit"));

        File raw = temporary.newFolder("raw_visit2");
        for (int k = 1; k <= 4; k++) writeFloatCopyWithoutWcs(new File(solvedRef, String.format("frame_%02d.fit", k)),
                new File(raw, String.format("img_%02d.fit", k)));

        AppConfig cfg = new AppConfig();
        cfg.astapExecutablePath = "C:\\fake\\astap.exe";
        var tab = panel(solution, null, () -> cfg);
        tab.interactions = (siril, progress) -> autoAcceptInteraction();

        // First attempt: ASTAP fails.
        tab.solveStep = (files, settings, solvers, log, cancelled, attempts) -> {
            attempts.add("astap: failed: no solution found");
            return null;
        };
        tab.gaiaStep = (preparedFolder, files, settings, log) -> new SessionSolving.GaiaCheck(null, "existing", null, "existing", false);
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(raw));
            SwingUtilities.invokeAndWait(() -> tab.prepareButton().doClick());
            for (int round = 0; round < 3; round++) {
                tab.awaitWork();
                SwingUtilities.invokeAndWait(() -> { });
            }
            assertEquals("Solve and search", tab.prepareButton().getText());
            assertTrue(tab.prepareButton().isVisible() && tab.prepareButton().isEnabled());
            assertTrue("plan text updated from not-prepared to no-plate-solution: " + tab.planText(),
                    tab.planText().contains("has no plate solution"));
            assertTrue(tab.verdictText(), tab.verdictText().contains("did not solve them: no solution found"));

            // Second attempt: Stop interrupts a waiting solve cleanly without losing the prepared frames.
            CountDownLatch entered = new CountDownLatch(1);
            AtomicBoolean interrupted = new AtomicBoolean();
            tab.solveStep = (files, settings, solvers, log, cancelled, attempts) -> {
                entered.countDown();
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException stopped) {
                    interrupted.set(true);
                    throw stopped;
                }
                return null;
            };
            SwingUtilities.invokeAndWait(() -> {
                tab.solverChoiceBox().setSelectedItem(PlateSolveService.Solver.ASTROMETRY_NET);
                tab.prepareButton().doClick();
            });
            assertTrue("solve started", entered.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(tab.stopButton().isEnabled());
                assertTrue(tab.progressShown());
                tab.stopButton().doClick();
            });
            for (int round = 0; round < 3; round++) {
                tab.awaitWork();
                SwingUtilities.invokeAndWait(() -> { });
            }
            assertTrue("Stop interrupted the blocked solve", interrupted.get());
            assertTrue("verdict says stopped: " + tab.verdictText(), tab.verdictText().contains("Stopped"));
            assertEquals("Solve and search", tab.prepareButton().getText());

            // Third attempt: Astrometry.net succeeds and searches.
            tab.solveStep = (files, settings, solvers, log, cancelled, attempts) -> {
                assertEquals(List.of(PlateSolveService.Solver.ASTROMETRY_NET), solvers);
                copyWcsHeaders(wcsTemplate, new File(files[files.length / 2].getFilePath()));
                attempts.add("astrometry-net: solved");
                return new SessionSolving.Solved(PlateSolveService.Solver.ASTROMETRY_NET, files[files.length / 2].getFileName(), 2);
            };
            SwingUtilities.invokeAndWait(() -> tab.prepareButton().doClick());
            for (int round = 0; round < 4; round++) {
                tab.awaitWork();
                SwingUtilities.invokeAndWait(() -> { });
            }
            assertNotNull("search completed after second solver succeeded", tab.review());
            assertEquals(tab.verdictText(), TargetedSearch.FOUND, tab.review().result().verdict());
        } finally {
            tab.close();
        }
    }

    /**
     * SessionSearchPanel captures the effective {@code faintMoverCloudSpread} on the EDT from its admitted supplier
     * (and reads {@code spacepixels_detection_profile.json} by default), matching CLI {@code recover}.
     */
    @Test public void usesEffectiveCloudSpreadFromSupplierAndSavedProfile() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("cloud_parity_session");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 6,
                Duration.ofMinutes(5), 18, solution.recoverySamples().getLast());

        var observedCloudSpread = new AtomicReference<Double>();
        var liveThreshold = new AtomicReference<>(0.075);
        var panelRef = new AtomicReference<SessionSearchPanel>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(new SessionSearchPanel(
                () -> TargetedSearch.Fitted.of(solution), () -> TargetedSearchTest.SITE,
                "T7", null, null, null, liveThreshold::get)));
        var tab = panelRef.get();
        tab.searchStep = (onPath, chosen, cloudSpread) -> {
            observedCloudSpread.set(cloudSpread);
            return TargetedSearch.search(onPath, chosen, cloudSpread);
        };
        try {
            SwingUtilities.invokeAndWait(() -> tab.open(session));
            tab.awaitWork();
            SwingUtilities.invokeAndWait(() -> tab.searchButton().doClick());
            tab.awaitWork();
            assertEquals("custom live cloudSpread is passed into TargetedSearch.search",
                    0.075, observedCloudSpread.get(), 1e-9);
        } finally {
            tab.close();
        }

        // Saved profile fallback reads ~/spacepixels_detection_profile.json without touching the user's real home.
        File fakeHome = temporary.newFolder("fake_home");
        var cfg = new io.github.ppissias.jtransient.config.DetectionConfig();
        cfg.faintMoverCloudSpread = 0.09;
        eu.startales.spacepixels.testsupport.SyntheticDatasetFactory.writeDetectionProfile(
                fakeHome.toPath(), eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO.DEFAULT_FILENAME, cfg);
        String oldHome = System.getProperty("user.home");
        System.setProperty("user.home", fakeHome.getAbsolutePath());
        try {
            assertEquals("savedProfileCloudSpread reads custom faintMoverCloudSpread",
                    0.09, SessionSearchPanel.savedProfileCloudSpread(), 1e-9);
        } finally {
            System.setProperty("user.home", oldHome);
        }
    }

    private static FitsImportInteraction autoAcceptInteraction() {
        return new FitsImportInteraction() {
            @Override public int confirm(String message, String title) { return YES; }
            @Override public int choose(String message, String title, String[] options) { return 0; }
            @Override public void error(String message, String title) { }
            @Override public Progress progress(String title) { return new Progress() {
                @Override public void onProgressUpdate(int percent, String message) { }
                @Override public void close() { }
            }; }
        };
    }

    private static Header readHeader(File file) throws Exception {
        try (Fits fits = new Fits(file)) {
            return fits.getHDU(0).getHeader();
        }
    }

    private static void writeFloatCopyWithoutWcs(File source, File target) throws Exception {
        short[][] pixels;
        String dateObs;
        double exptime, fwhm;
        try (Fits fits = new Fits(source)) {
            BasicHDU<?> hdu = fits.getHDU(0);
            pixels = (short[][]) hdu.getKernel();
            Header h = hdu.getHeader();
            dateObs = h.getStringValue("DATE-OBS");
            exptime = h.getDoubleValue("EXPTIME", 60.0);
            fwhm = h.getDoubleValue("FWHM", 3.0);
        }
        float[][] floats = new float[pixels.length][pixels[0].length];
        for (int y = 0; y < pixels.length; y++) {
            for (int x = 0; x < pixels[y].length; x++) floats[y][x] = (pixels[y][x] + 32768);
        }
        try (Fits fits = new Fits()) {
            BasicHDU<?> hdu = Fits.makeHDU(floats);
            Header h = hdu.getHeader();
            h.addValue("DATE-OBS", dateObs, null);
            h.addValue("EXPTIME", exptime, null);
            h.addValue("FWHM", fwhm, null);
            fits.addHDU(hdu);
            fits.write(target);
        }
    }

    private static void copyWcsHeaders(Header from, File target) {
        try {
            Object pixels;
            Header existing;
            try (Fits fits = new Fits(target)) {
                BasicHDU<?> hdu = fits.getHDU(0);
                pixels = hdu.getKernel();
                existing = hdu.getHeader();
            }
            try (Fits fits = new Fits()) {
                BasicHDU<?> hdu = Fits.makeHDU(pixels);
                Header h = hdu.getHeader();
                for (String key : List.of("BZERO", "BSCALE", "DATE-OBS", "EXPTIME", "FWHM", "SPOFFSET")) {
                    if (existing.containsKey(key)) {
                        var card = existing.findCard(key);
                        if (card != null) h.addLine(card);
                    }
                }
                for (String key : List.of("CTYPE1", "CTYPE2", "CRPIX1", "CRPIX2", "CRVAL1", "CRVAL2", "CD1_1", "CD1_2", "CD2_1", "CD2_2")) {
                    var card = from.findCard(key);
                    if (card != null) h.addLine(card);
                }
                fits.addHDU(hdu);
                fits.write(target);
            }
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    private static float peak(float[][] stack) {
        int c = stack.length / 2;
        float most = Float.NEGATIVE_INFINITY;
        for (int y = c - 2; y <= c + 2; y++) for (int x = c - 2; x <= c + 2; x++) if (!Float.isNaN(stack[y][x])) most = Math.max(most, stack[y][x]);
        return most;
    }
}
