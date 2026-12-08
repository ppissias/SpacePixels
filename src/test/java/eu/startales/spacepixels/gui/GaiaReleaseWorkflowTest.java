package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.platesolve.PlateSolveService;
import eu.startales.spacepixels.session.ApplicationStorage;
import eu.startales.spacepixels.session.ProcessingSession;
import eu.startales.spacepixels.session.SessionMetadata;
import eu.startales.spacepixels.session.SessionMetadataStore;
import eu.startales.spacepixels.skycatalog.FetchStep;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.skycatalog.PlateCorrectionFitter;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueClient;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.skycatalog.SkyField;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Verifies F51 GUI and session workflows: keeping the previous usable DR3 catalogue when a DR4 fetch fails,
 * invalidating and refitting the plate correction on a release switch, inline release selection in FetchSettingsPanel,
 * release display in FetchSummaryDialog, and rejecting mismatched saved corrections on session load.
 */
public class GaiaReleaseWorkflowTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final List<ProcessingSession> sessions = new ArrayList<>();
    private final List<ApplicationStorage> stores = new ArrayList<>();

    @After
    public void cleanup() throws Exception {
        edt(() -> {
            sessions.forEach(ProcessingSession::close);
            return null;
        });
        for (ApplicationStorage store : stores) {
            store.close();
            store.finish();
        }
    }

    /** When a DR4 fetch fails to return stars, the previous usable DR3 catalogue and correction remain intact. */
    @Test
    public void failedDr4FetchKeepsPreviousUsableDr3CatalogueAndReportsItsRelease() throws Exception {
        ProcessingSession session = session();
        SkyCatalogue dr3 = catalogue(GaiaRelease.DR3, true);
        PlateSolutionCorrection dr3Corr = correction(GaiaRelease.DR3, "sol");
        edt(() -> {
            session.getSkyCatalogue().set(dr3);
            session.getSkyCatalogue().setCorrection(dr3Corr);
            return null;
        });

        List<String> messages = new ArrayList<>();
        SkyCatalogueController controller = edt(() -> new SkyCatalogueController(session, () -> true,
                new SkyCatalogueController.Listener() {
                    @Override public void changed() { }
                    @Override public void message(String text) { messages.add(text); }
                }, () -> new SkyCatalogueController.Work() {
                    @Override public SkyCatalogue fetch(SkyField field, double depth, SkyCatalogueClient.Progress progress) {
                        throw new AssertionError("Should call release-aware fetch");
                    }
                    @Override public SkyCatalogue fetch(SkyField field, double depth, GaiaRelease release,
                                                        SkyCatalogueClient.Progress progress) {
                        assertEquals(GaiaRelease.DR4, release);
                        SkyCatalogue failed = catalogue(GaiaRelease.DR4, false);
                        failed.problems.add("Stars (Gaia DR4): answered with HTTP 503.");
                        failed.fetchSteps.add(FetchStep.of("Gaia DR4 via the ESA archive", "Stars",
                                FetchStep.Status.FAILED, "", "answered with HTTP 503.", null, null));
                        return failed;
                    }
                    @Override public PlateSolutionCorrection fit(FitsFileInformation[] files, SkyCatalogue catalogue,
                                                                 PlateCorrectionFitter.Progress progress) {
                        throw new AssertionError("Fit must not run when DR4 fetch failed");
                    }
                }));

        edt(() -> {
            controller.start(null, 15.0, GaiaRelease.DR4, null);
            return null;
        });
        await(() -> edt(() -> !controller.isRunning()));

        assertSame("DR3 catalogue preserved", dr3, edt(() -> session.getSkyCatalogue().get()));
        assertSame("DR3 correction preserved", dr3Corr, edt(() -> session.getSkyCatalogue().getCorrection()));
        String problem = edt(controller::catalogueProblem);
        assertNotNull(problem);
        assertTrue(problem, problem.contains("Gaia DR4") && problem.contains("Gaia DR3"));
        assertTrue(messages.toString(), messages.getLast().contains("Gaia DR4") && messages.getLast().contains("Gaia DR3"));
        assertEquals(GaiaRelease.DR4, edt(controller::summaryRelease));
        edt(() -> { controller.close(); return null; });
    }

    /** Switching from DR3 to DR4 invalidates the old DR3 plate correction immediately before fitting DR4. */
    @Test
    public void switchingToDr4InvalidatesOldDr3PlateCorrectionAndFitsDr4() throws Exception {
        ProcessingSession session = session();
        SkyCatalogue dr3 = catalogue(GaiaRelease.DR3, true);
        PlateSolutionCorrection dr3Corr = correction(GaiaRelease.DR3, "sol");
        edt(() -> {
            session.getSkyCatalogue().set(dr3);
            session.getSkyCatalogue().setCorrection(dr3Corr);
            return null;
        });

        CountDownLatch inFit = new CountDownLatch(1);
        CountDownLatch releaseFit = new CountDownLatch(1);
        SkyCatalogue dr4 = catalogue(GaiaRelease.DR4, true);
        PlateSolutionCorrection dr4Corr = correction(GaiaRelease.DR4, "sol");

        SkyCatalogueController controller = edt(() -> new SkyCatalogueController(session, () -> true,
                new SkyCatalogueController.Listener() {
                    @Override public void changed() { }
                    @Override public void message(String text) { }
                }, () -> new SkyCatalogueController.Work() {
                    @Override public SkyCatalogue fetch(SkyField field, double depth, SkyCatalogueClient.Progress progress) {
                        throw new AssertionError();
                    }
                    @Override public SkyCatalogue fetch(SkyField field, double depth, GaiaRelease release,
                                                        SkyCatalogueClient.Progress progress) {
                        assertEquals(GaiaRelease.DR4, release);
                        return dr4;
                    }
                    @Override public PlateSolutionCorrection fit(FitsFileInformation[] files, SkyCatalogue catalogue,
                                                                 PlateCorrectionFitter.Progress progress) throws InterruptedException {
                        assertEquals(GaiaRelease.DR4, catalogue.gaiaRelease());
                        inFit.countDown();
                        releaseFit.await(5, TimeUnit.SECONDS);
                        return dr4Corr;
                    }
                }));

        edt(() -> {
            controller.start(null, 15.0, GaiaRelease.DR4, null);
            return null;
        });
        assertTrue(inFit.await(5, TimeUnit.SECONDS));
        await(() -> edt(() -> session.getSkyCatalogue().get() == dr4));
        assertNull("DR3 correction invalidated before DR4 fit finishes",
                edt(() -> session.getSkyCatalogue().getCorrection()));

        releaseFit.countDown();
        await(() -> edt(() -> !controller.isRunning()));
        assertSame(dr4Corr, edt(() -> session.getSkyCatalogue().getCorrection()));
        assertEquals(GaiaRelease.DR4, edt(() -> session.getSkyCatalogue().getCorrection().gaiaRelease()));
        edt(() -> { controller.close(); return null; });
    }

    /** SessionMetadataStore discards a saved DR3 correction when the saved sky catalogue is DR4. */
    @Test
    public void sessionMetadataLoadRejectsMismatchedReleaseCorrection() throws Exception {
        File dir = folder.newFolder("mismatch");
        File fit = new File(dir, "frame.fit");
        fit.createNewFile();
        Map<String, String> wcsHeader = Map.of(
                "CTYPE1", "RA---TAN", "CTYPE2", "DEC--TAN",
                "CRPIX1", "10", "CRPIX2", "10",
                "CRVAL1", "120", "CRVAL2", "30",
                "CD1_1", "0.001", "CD1_2", "0", "CD2_1", "0", "CD2_2", "0.001");
        FitsFileInformation info = new FitsFileInformation(fit.getAbsolutePath(), "frame.fit", true, 20, 20, wcsHeader);
        var resolved = eu.startales.spacepixels.fits.WcsSolutionResolver.resolveUncorrected(null, new FitsFileInformation[]{info});
        SkyCatalogue dr4 = catalogue(GaiaRelease.DR4, true);
        dr4.field = SkyField.of(resolved.getTransformer(), 20, 20);
        SkyCatalogueStore.save(dir, dr4);
        PlateSolutionCorrection dr3Corr = correction(GaiaRelease.DR3, resolved.getTransformer().solutionKey());
        PlateSolutionCorrection.save(dir, dr3Corr);

        SessionMetadata loaded = SessionMetadataStore.filesystem().load(dir, new FitsFileInformation[]{info});
        assertNotNull(loaded.catalogue());
        assertEquals(GaiaRelease.DR4, loaded.catalogue().gaiaRelease());
        assertNull("DR3 correction discarded because catalogue is DR4", loaded.correction());
    }

    /** FetchSettingsPanel exposes an inline DR3/DR4 selector and marks when the saved catalogue uses another release. */
    @Test
    public void fetchSettingsPanelShowsReleaseSelectorAndSavedReleaseMismatch() throws Exception {
        AtomicReference<GaiaRelease> picked = new AtomicReference<>();
        edt(() -> {
            FetchSettingsPanel panel = new FetchSettingsPanel(new JButton("Sky"), new JButton("Solar"), () -> { }, picked::set);
            AppConfig config = new AppConfig();
            SkyCatalogue savedDr3 = catalogue(GaiaRelease.DR3, true);
            savedDr3.fetchedAtUtc = "2026-12-01T20:00:00Z";
            savedDr3.starMagnitudeLimit = 15.0;
            FitsFileInformation frame = new FitsFileInformation("f.fit", "f.fit", true, 100, 100, Map.of());

            panel.showSettings(config, new FitsFileInformation[]{frame}, savedDr3, null);
            JComboBox<?> combo = find(panel, JComboBox.class);
            assertNotNull(combo);
            assertEquals(GaiaRelease.DR3, combo.getSelectedItem());
            JLabel saved = findLabel(panel, "Saved:");
            assertTrue(saved.getText(), saved.getText().contains("Gaia&nbsp;DR3"));
            assertFalse(saved.getText(), saved.getText().contains("next fetch Gaia DR4"));

            combo.setSelectedItem(GaiaRelease.DR4);
            assertEquals(GaiaRelease.DR4, picked.get());
            config.gaiaRelease = GaiaRelease.DR4.code();
            panel.showSettings(config, new FitsFileInformation[]{frame}, savedDr3, null);
            assertTrue(saved.getText(), saved.getText().contains("next fetch Gaia DR4"));

            FetchSummaryDialog dialog = new FetchSummaryDialog(null);
            try {
                dialog.present("TestField", "Gaia DR4 (J2017.5)", List.of(), false, List.of(), false);
                assertNotNull(findLabel(dialog.getContentPane(), "Sky catalogue — Gaia DR4 (J2017.5)"));
            } finally {
                dialog.dispose();
            }
            return null;
        });
    }

    private ProcessingSession session() throws Exception {
        File dir = folder.newFolder();
        File fit = new File(dir, "frame.fit");
        fit.createNewFile();
        FitsFileInformation[] files = {new FitsFileInformation(fit.getAbsolutePath(), "frame.fit", true, 20, 20, Map.of())};
        ApplicationStorage store = new ApplicationStorage(SessionMetadataStore.filesystem());
        stores.add(store);
        ProcessingSession s = edt(() -> new ProcessingSession(new PlateSolveService(new AppConfig()), files, null,
                SessionMetadata.empty(), store, EventQueue::invokeLater));
        sessions.add(s);
        return s;
    }

    private static SkyCatalogue catalogue(GaiaRelease release, boolean withStar) {
        SkyCatalogue c = new SkyCatalogue();
        c.field = new SkyField();
        c.field.centerRa = 120;
        c.field.centerDec = 30;
        c.setGaiaRelease(release, null);
        if (withStar) {
            SkyCatalogue.Star s = new SkyCatalogue.Star();
            s.ra = 120;
            s.dec = 30;
            s.g = 12.0;
            c.stars.add(s);
        }
        return c;
    }

    private static PlateSolutionCorrection correction(GaiaRelease release, String key) {
        PlateSolutionCorrection c = new PlateSolutionCorrection();
        c.solutionKey = key;
        c.width = 20;
        c.height = 20;
        c.beforeMedianPx = 0.2;
        c.afterMedianPx = 0.2;
        c.setGaiaRelease(release);
        return c;
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) return type.cast(c);
            if (c instanceof Container k) {
                T nested = find(k, type);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static JLabel findLabel(Container root, String needle) {
        for (Component c : root.getComponents()) {
            if (c instanceof JLabel l && l.getText() != null && l.getText().contains(needle)) return l;
            if (c instanceof Container k) {
                JLabel nested = findLabel(k, needle);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static <T> T edt(Callable<T> call) throws Exception {
        if (EventQueue.isDispatchThread()) return call.call();
        FutureTask<T> task = new FutureTask<>(call);
        EventQueue.invokeAndWait(task);
        return task.get();
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(condition.call())) return;
            Thread.sleep(20);
        }
        assertTrue("Timed out waiting for condition", Boolean.TRUE.equals(condition.call()));
    }
}
