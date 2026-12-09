package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Tests for {@link IdentificationChecks}: export coverage, versioned structured Identify all and MPC ITF persistence
 * (F55), input compatibility checks, atomic write failure safety, and serialized concurrent updates.
 */
public class IdentificationChecksTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** Before any check both are missing; each run adds the objects it covered; the last Identify all's problems are told. */
    @Test
    public void exportProblemsFollowTheChecksThatRan() throws Exception {
        File report = folder.newFolder("detections_1");
        assertEquals(2, IdentificationChecks.problems(report, "s/r#FM1", "FM1").size());

        IdentificationChecks.record(report, IdentificationChecks.Kind.IDENTIFY, "identify", List.of("FM1", "T2"), List.of("Horizons did not answer for 2 objects."));
        var problems = IdentificationChecks.problems(report, "s/r#FM1", "FM1");
        assertEquals(2, problems.size());
        assertTrue(problems.getFirst(), problems.getFirst().contains("was incomplete: Horizons did not answer"));
        assertTrue(problems.getLast(), problems.getLast().contains("itf has not been run"));

        IdentificationChecks.record(report, IdentificationChecks.Kind.IDENTIFY, "Identify all", List.of("FM3"), List.of());
        IdentificationChecks.record(report, IdentificationChecks.Kind.ITF, "itf", List.of("FM1"), List.of());
        assertEquals(List.of(), IdentificationChecks.problems(report, "s/r#FM1", "FM1"));
        var checks = IdentificationChecks.load(report);
        assertEquals(List.of("FM1", "FM3", "T2"), checks.identify.objects);
        assertEquals("Identify all", checks.identify.by);
        assertNull(checks.identify.problems);
        assertEquals(1, IdentificationChecks.problems(report, "s/r#FM3", "FM3").size());
    }

    /** Legacy v1 files without a results block still load cleanly and leave structured results null. */
    @Test
    public void legacyFileWithoutResultsRemainsCompatible() throws Exception {
        File report = folder.newFolder("detections_legacy");
        Files.writeString(new File(report, IdentificationChecks.FILE_NAME).toPath(), """
                {
                  "identify": {
                    "atUtc": "2026-12-01T10:00:00Z",
                    "by": "Identify all",
                    "objects": ["T1"]
                  }
                }
                """, StandardCharsets.UTF_8);
        var checks = IdentificationChecks.load(report);
        assertNotNull(checks.identify);
        assertTrue(checks.identify.covers("T1"));
        assertNull(checks.identifyResult());
        assertNull(checks.itfResult());
    }

    /** Structured Identify all and MPC ITF results round-trip with exact coverage, partial state and ITF observations. */
    @Test
    public void structuredIdentifyAndItfResultsRoundTripCompleteAndPartial() throws Exception {
        File report = folder.newFolder("detections_structured");
        var inputs = sampleInputs("W84", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
        var match = new NearbyKnown.Match("2026 AB1", 21.4, 12.5, 1.3, true, "T1", 3.0);
        Instant t1 = Instant.parse("2026-12-09T11:00:00Z");

        // Partial Identify all covering T1 and T2 (not T3).
        IdentificationChecks.recordIdentify(report, "Identify all", List.of("T1", "T2"),
                List.of("IMCCE SkyBoT did not answer."), inputs, 4,
                Map.of("T1", List.of(match), "T2", List.of()), t1,
                (target, json) -> eu.startales.spacepixels.util.StagedFile.write(target,
                        p -> Files.writeString(p, json, StandardCharsets.UTF_8)));

        var loaded = IdentificationChecks.load(report);
        assertEquals(IdentificationChecks.CURRENT_SCHEMA_VERSION, loaded.schemaVersion);
        var idRes = loaded.identifyResult();
        assertNotNull(idRes);
        assertFalse("partial check must remain incomplete", idRes.isComplete());
        assertEquals(List.of("IMCCE SkyBoT did not answer."), idRes.problems);
        assertEquals(List.of("T1", "T2"), idRes.checkedObjects);
        assertTrue(idRes.covers("T2"));
        assertFalse(idRes.covers("T3"));
        var restoredNearby = idRes.toNearbyMap();
        assertEquals(1, restoredNearby.get("T1").size());
        assertEquals(match, restoredNearby.get("T1").getFirst());
        assertEquals("checked with no match restores empty list", List.of(), restoredNearby.get("T2"));
        assertNull("unchecked finding stays absent", restoredNearby.get("T3"));

        // Follow-up complete Identify all covering only T2: saved result tracks T2's exact coverage while export coverage keeps T1+T2.
        Instant t2 = Instant.parse("2026-12-09T11:05:00Z");
        IdentificationChecks.recordIdentify(report, "Identify all", List.of("T2"), List.of(), inputs, 1,
                Map.of("T2", List.of()), t2,
                (target, json) -> eu.startales.spacepixels.util.StagedFile.write(target,
                        p -> Files.writeString(p, json, StandardCharsets.UTF_8)));
        loaded = IdentificationChecks.load(report);
        assertTrue(loaded.identifyResult().isComplete());
        assertEquals(List.of("T2"), loaded.identifyResult().checkedObjects);
        assertFalse(loaded.identifyResult().covers("T1"));
        assertEquals(List.of("T1", "T2"), loaded.identify.objects);

        // Structured MPC ITF with retained tracklet observations needed by Test orbit with ITF.
        var obs1 = new MpcItfCatalog.Observation(1_700_000_000_000L, 120.125, -14.25, "22.1 V");
        var obs2 = new MpcItfCatalog.Observation(1_700_000_600_000L, 120.128, -14.249, "22.3 V");
        var trk = new MpcItfCatalog.Tracklet("W84", "Iuja1KU", 2, obs1.epochMillis(), obs2.epochMillis(),
                1_700_000_300_000L, 120.1265, -14.2495, 21.5, 80.0, "22.2 V", List.of(obs1, obs2));
        var nearbyMatch = new MpcItfCatalog.Match(trk, false, -2.5, 45.2, 1.4, 3.2);
        var fm = new MpcItfCatalog.FindingMatches("T1", List.of(), List.of(nearbyMatch));
        Instant snap = Instant.parse("2026-12-08T00:00:00Z");
        var search = new MpcItfCatalog.SearchResult(snap, 1_234_567L, 42, Map.of("T1", fm));
        IdentificationChecks.recordItf(report, "Check MPC ITF", List.of("T1", "T2"), List.of(),
                sampleItfInputs("2026-12-09T10:00:00Z", GaiaRelease.DR3, true), search, 15);

        loaded = IdentificationChecks.load(report);
        assertNotNull("Identify result preserved alongside ITF", loaded.identifyResult());
        var itfRes = loaded.itfResult();
        assertNotNull(itfRes);
        assertTrue(itfRes.isComplete());
        assertEquals(snap, itfRes.snapshotInstant());
        assertEquals(1_234_567L, itfRes.linesScanned);
        assertEquals(42, itfRes.candidateTracklets);
        assertEquals(List.of("T1", "T2"), itfRes.checkedObjects);
        var restoredSearch = itfRes.toSearchResult();
        assertEquals(snap, restoredSearch.snapshotTime());
        assertEquals(List.of(), restoredSearch.byFinding().get("T2").nearbyNights());
        assertNull(restoredSearch.byFinding().get("T3"));
        var restoredTrk = restoredSearch.byFinding().get("T1").nearbyNights().getFirst().tracklet();
        assertEquals("W84 Iuja1KU", restoredTrk.label());
        assertEquals(2, restoredTrk.observations().size());
        assertEquals(obs1, restoredTrk.observations().getFirst());
        assertEquals(2, MpcItfCatalog.toMpcObservations(restoredTrk).size());
    }

    /** Input compatibility detects observing-site, plate-correction, Gaia-release and header-WCS changes cleanly. */
    @Test
    public void checkInputsDetectSiteAndPlateCorrectionChanges() throws Exception {
        var baseline = sampleInputs("W84", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
        assertEquals(List.of(), baseline.incompatibilities(sampleInputs("W84", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true)));

        var otherSite = sampleInputs("500", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
        var siteReasons = baseline.incompatibilities(otherSite);
        assertEquals(1, siteReasons.size());
        assertTrue(siteReasons.getFirst(), siteReasons.getFirst().contains("observing site changed"));

        var noSite = sampleInputs(null, "2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
        var noSiteReasons = baseline.incompatibilities(noSite);
        assertEquals(1, noSiteReasons.size());
        assertTrue(noSiteReasons.getFirst(), noSiteReasons.getFirst().contains("observing site is no longer configured"));

        var refitted = sampleInputs("W84", "2026-12-09T12:00:00Z", GaiaRelease.DR3, true);
        assertEquals(List.of("plate correction refitted"), baseline.incompatibilities(refitted));

        var switchedDr4 = sampleInputs("W84", "2026-12-09T12:00:00Z", GaiaRelease.DR4, true);
        var dr4Reasons = baseline.incompatibilities(switchedDr4);
        assertEquals(1, dr4Reasons.size());
        assertTrue(dr4Reasons.getFirst(), dr4Reasons.getFirst().contains("Gaia release changed"));

        var disabled = sampleInputs("W84", "2026-12-09T10:00:00Z", GaiaRelease.DR3, false);
        assertEquals(List.of("plate correction switched off"), baseline.incompatibilities(disabled));

        // ITF inputs have no observerKey, so changing the observing site does not invalidate ITF, only plate correction does.
        var itfBase = sampleItfInputs("2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
        assertEquals(List.of(), itfBase.incompatibilities(sampleInputs("500", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true)));
        assertEquals(List.of("plate correction refitted"), itfBase.incompatibilities(sampleItfInputs("2026-12-09T13:00:00Z", GaiaRelease.DR3, true)));
    }

    /** A failed write leaves the previously saved identification_checks.json intact and leaves no temp files behind. */
    @Test
    public void atomicWriteFailurePreservesPreviousSavedFile() throws Exception {
        File report = folder.newFolder("detections_atomic");
        var inputs = sampleInputs("W84", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
        IdentificationChecks.recordIdentify(report, "Identify all", List.of("T1"), List.of(), inputs, 1,
                Map.of("T1", List.of(new NearbyKnown.Match("2026 AB1", 20.0, 5.0, 0.5, true, null, null))));
        File target = new File(report, IdentificationChecks.FILE_NAME);
        String original = Files.readString(target.toPath(), StandardCharsets.UTF_8);

        try {
            IdentificationChecks.recordItf(report, "Check MPC ITF", List.of("T1"), List.of(),
                    sampleItfInputs("2026-12-09T10:00:00Z", GaiaRelease.DR3, true),
                    new MpcItfCatalog.SearchResult(Instant.parse("2026-12-08T00:00:00Z"), 10L, 0, Map.of()),
                    15, Instant.now(), (file, json) -> eu.startales.spacepixels.util.StagedFile.write(file, staged -> {
                        Files.writeString(staged, "{partial", StandardCharsets.UTF_8);
                        throw new IOException("simulated disk full");
                    }));
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("simulated disk full"));
        }

        assertEquals("previous saved file must remain untouched", original, Files.readString(target.toPath(), StandardCharsets.UTF_8));
        File[] leftovers = report.listFiles((dir, name) -> name.endsWith(".tmp") || name.endsWith(".part"));
        assertEquals(0, leftovers == null ? 0 : leftovers.length);
    }

    /** Simultaneous Identify all and MPC ITF writes to the same report serialize cleanly and preserve both results. */
    @Test
    public void concurrentIdentifyAndItfWritesPreserveBothResults() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int run = 0; run < 25; run++) {
                File report = folder.newFolder("detections_concurrent_" + run);
                var idInputs = sampleInputs("W84", "2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
                var itfInputs = sampleItfInputs("2026-12-09T10:00:00Z", GaiaRelease.DR3, true);
                var match = new NearbyKnown.Match("2026 AB1", 21.0, 8.0, 0.4, true, null, null);
                var trk = new MpcItfCatalog.Tracklet("W84", "T" + run, 3, 0L, 600_000L, 300_000L,
                        10.0, 20.0, 15.0, 90.0, "21.5 V",
                        List.of(new MpcItfCatalog.Observation(0L, 10.0, 20.0, "21.5 V")));
                var itfSearch = new MpcItfCatalog.SearchResult(Instant.parse("2026-12-08T00:00:00Z"), 500L, 1,
                        Map.of("T1", new MpcItfCatalog.FindingMatches("T1",
                                List.of(new MpcItfCatalog.Match(trk, true, 0.0, 1.0, 0.2, 0.5)), List.of())));

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                Future<?> f1 = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    IdentificationChecks.recordIdentify(report, "Identify all", List.of("T1"), List.of(), idInputs, 1,
                            Map.of("T1", List.of(match)));
                    return null;
                });
                Future<?> f2 = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    IdentificationChecks.recordItf(report, "Check MPC ITF", List.of("T1"), List.of(), itfInputs, itfSearch, 15);
                    return null;
                });
                ready.await();
                go.countDown();
                f1.get();
                f2.get();

                var checks = IdentificationChecks.load(report);
                assertNotNull("run " + run + " kept identify coverage", checks.identify);
                assertNotNull("run " + run + " kept itf coverage", checks.itf);
                assertNotNull("run " + run + " kept structured identify result", checks.identifyResult());
                assertNotNull("run " + run + " kept structured itf result", checks.itfResult());
                assertEquals("run " + run + " kept identify match", "2026 AB1",
                        checks.identifyResult().toNearbyMap().get("T1").getFirst().name());
                assertEquals("run " + run + " kept itf tracklet", "W84 T" + run,
                        checks.itfResult().toSearchResult().byFinding().get("T1").sameNight().getFirst().tracklet().label());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static IdentificationChecks.CheckInputs sampleInputs(String observatoryCode, String fittedAtUtc,
                                                                 GaiaRelease release, boolean enabled) throws Exception {
        WcsCoordinateTransformer wcs = sampleWcs();
        PlateSolutionCorrection corr = sampleCorrection(wcs, fittedAtUtc, release, enabled);
        FitsFileInformation[] files = new FitsFileInformation[]{sampleFile(1_700_000_000_000L, 60_000L)};
        SolarSystemQuery.Observer observer = observatoryCode == null ? null
                : new SolarSystemQuery.Observer(observatoryCode, new ObservingSite(-30, -70, 2200, "config"), "IAU code " + observatoryCode);
        return IdentificationChecks.CheckInputs.capture(null, wcs, corr, files, observer, 1_700_000_030_000L);
    }

    private static IdentificationChecks.CheckInputs sampleItfInputs(String fittedAtUtc, GaiaRelease release, boolean enabled) throws Exception {
        WcsCoordinateTransformer wcs = sampleWcs();
        PlateSolutionCorrection corr = sampleCorrection(wcs, fittedAtUtc, release, enabled);
        FitsFileInformation[] files = new FitsFileInformation[]{sampleFile(1_700_000_000_000L, 60_000L)};
        return IdentificationChecks.CheckInputs.forItf(null, wcs, corr, files);
    }

    private static WcsCoordinateTransformer sampleWcs() {
        Map<String, String> h = Map.of(
                "CTYPE1", "RA---TAN",
                "CTYPE2", "DEC--TAN",
                "CRPIX1", "48.0",
                "CRPIX2", "48.0",
                "CRVAL1", "120.0",
                "CRVAL2", "-14.0",
                "CD1_1", "-0.0002777778",
                "CD1_2", "0.0",
                "CD2_1", "0.0",
                "CD2_2", "0.0002777778"
        );
        return WcsCoordinateTransformer.fromHeader(h);
    }

    private static PlateSolutionCorrection sampleCorrection(WcsCoordinateTransformer wcs, String fittedAtUtc,
                                                            GaiaRelease release, boolean enabled) {
        var global = new PlateSolutionCorrection.Polynomial();
        global.order = 0;
        global.cx = 48;
        global.cy = 48;
        global.scale = 48;
        global.ax = new double[]{0};
        global.ay = new double[]{0};
        var c = new PlateSolutionCorrection();
        c.enabled = enabled;
        c.fittedAtUtc = fittedAtUtc;
        c.setGaiaRelease(release);
        c.solutionKey = wcs.solutionKey();
        c.width = 96;
        c.height = 96;
        c.global = global;
        return c;
    }

    private static FitsFileInformation sampleFile(long startMs, long exposureMs) {
        return new FitsFileInformation("frame_0001.fit", "frame_0001.fit", false, 96, 96,
                Map.of("DATE-OBS", Instant.ofEpochMilli(startMs).toString().replace("Z", ""),
                        "EXPTIME", Double.toString(exposureMs / 1000.0)));
    }
}
