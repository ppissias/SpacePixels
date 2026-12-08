/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies F53 hardening fixes for enclosing 2D uncertainty ellipses, nominal-only uncertainty refusal, stacked
 * recovery observation provenance ({@code notes=K}, aggregate exposure, midpoint), observing-site persistence, and
 * partial known-object check export blocking.
 */
public class FollowUpRecoveryHardeningTest {

    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    /** Every sample in a genuinely two-dimensional orbit cloud must lie inside its computed {@link RecoveryEphemeris.UncertaintyEllipse}. */
    @Test
    public void enclosingEllipseContainsEverySampleInTwoDimensionalCloud() {
        FindOrb.Orbit nominal = orbit(2.6, 8.0, 40.0);
        List<FindOrb.Orbit> samples = new ArrayList<>();
        // Spread samples independently in both mean anomaly (along-track) and inclination (cross-track)
        // so corner samples have large projections on BOTH principal axes simultaneously.
        for (int da = -2; da <= 2; da++) {
            for (int di = -2; di <= 2; di++) {
                samples.add(orbit(2.6 + da * 0.02, 8.0 + di * 0.25, 40.0 + da * 0.15));
            }
        }
        Instant targetTime = Instant.parse("2018-09-20T00:00:00Z");
        RecoveryEphemeris.Prediction prediction = RecoveryEphemeris.prediction(
                nominal, samples, targetTime, TargetedSearchTest.SITE, null);
        assertNotNull(prediction);
        RecoveryEphemeris.UncertaintyEllipse ellipse = prediction.point().ellipse();
        assertNotNull(ellipse);
        assertEquals(samples.size(), prediction.samples().size());

        for (int i = 0; i < prediction.samples().size(); i++) {
            RecoveryEphemeris.Direction sampleDir = prediction.samples().get(i);
            assertTrue("Sample " + i + " must satisfy UncertaintyEllipse.contains",
                    ellipse.contains(prediction.point().direction(), sampleDir));
        }
    }

    /** A nominal-only fit (no recovery ensemble) refuses automatic ellipse search rather than inventing a 5″ circle. */
    @Test
    public void nominalOnlyFitRefusesAutomaticSearchButAllowsExplicitRadius() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("nominal_only");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 6,
                Duration.ofMinutes(5), 25, solution.orbit());

        TargetedSearch.Fitted nominalOnly = new TargetedSearch.Fitted(solution.orbit(), List.of());
        TargetedSearch.SessionPath onPath = TargetedSearch.path(nominalOnly, session, null, null, null, TargetedSearchTest.SITE);
        assertNotNull(onPath);

        TargetedSearch.Plan autoPlan = TargetedSearch.plan(onPath, nominalOnly, null, false);
        assertNotNull("Automatic search must refuse when no sky uncertainty ensemble exists", autoPlan.refusal());
        assertTrue(autoPlan.refusal(), autoPlan.refusal().contains("sky uncertainty is unavailable"));
        assertTrue("Uncertainty should be NaN when unavailable", Double.isNaN(autoPlan.uncertaintyArcsec()));

        TargetedSearch.Plan explicitRadiusPlan = TargetedSearch.plan(onPath, nominalOnly, 20.0, false);
        assertNull("Explicit user radius remains permitted", explicitRadiusPlan.refusal());
        assertEquals(20.0, explicitRadiusPlan.area().semiMajorArcsec(), 1e-6);
    }

    /** Clear recovery sub-stacks persist stacked frame count, midpoint and total exposure and reduce with ADES note K. */
    @Test
    public void recoveryReportPersistsStackedProvenanceAndAdesKNote() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("stacked_recovery");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 25, solution.recoverySamples().getLast());
        saveZeroPlateCorrection(session);

        ObservingSite customSite = new ObservingSite(-24.6272, -70.4042, 2635.0, "Follow-up planner");
        TargetedSearch.SessionPath path = TargetedSearch.path(solution, session, null, null, null, customSite);
        TargetedSearch.Result result = TargetedSearch.search(path, solution, null, 0.22);
        assertEquals(TargetedSearch.FOUND, result.verdict());

        FitsFileInformation[] files = path.files();
        // Build two 4-frame sub-stacks from frames [0..3] and [8..11].
        List<String> firstNames = List.of(files[0].getFileName(), files[1].getFileName(), files[2].getFileName(), files[3].getFileName());
        List<String> secondNames = List.of(files[8].getFileName(), files[9].getFileName(), files[10].getFileName(), files[11].getFileName());
        double[] at1 = result.at(2);
        double[] at2 = result.at(10);
        RecoveryReport.SubStack sub1 = RecoveryReport.SubStack.fromAlong(
                new BoardFrames.Along(files[2].getFileName(), 4, at1[0], at1[1], true, 8.5, 3.0, firstNames), files);
        RecoveryReport.SubStack sub2 = RecoveryReport.SubStack.fromAlong(
                new BoardFrames.Along(files[10].getFileName(), 4, at2[0], at2[1], true, 9.0, 3.0, secondNames), files);

        assertEquals(4, sub1.frames());
        long singleExp = files[0].getExposureDurationMillis();
        assertEquals(4L * singleExp, sub1.exposureMillis());
        assertTrue(sub1.midpointMillis() > 0L);

        File folder = RecoveryReport.write(session, path, "T1", result, List.of(sub1, sub2),
                Instant.parse("2026-04-12T01:02:03Z"));

        // Verify saved observing site is recovered even when NightLinks.open gets null fallbacks.
        ObservingSite savedSite = RecoveryReport.savedSite(folder);
        assertNotNull(savedSite);
        assertEquals(customSite.latitudeDeg(), savedSite.latitudeDeg(), 1e-6);
        assertEquals(customSite.longitudeDeg(), savedSite.longitudeDeg(), 1e-6);
        assertEquals(customSite.altitudeMeters(), savedSite.altitudeMeters(), 1e-6);

        NightLinks.Night night = NightLinks.open(folder, null, null, null);
        assertNotNull("Saved recovery site must be used when headers lack site info", night.site());
        assertEquals(customSite.latitudeDeg(), night.site().latitudeDeg(), 1e-6);

        ReportedObjects.ReportedObject obj = night.object(RecoveryReport.OBJECT_ID);
        assertNotNull(obj);
        List<MpcObservation> obs = night.observations(obj);
        assertEquals(2, obs.size());
        for (MpcObservation o : obs) {
            assertEquals("Stacked recovery sub-stack must carry ADES K note", "K", o.notes());
            assertEquals("Stacked observation must carry aggregate exposure", 4L * singleExp, o.exposureMillis());
        }
        assertEquals(sub1.midpointMillis(), obs.get(0).midpointMillis());
        assertEquals(sub2.midpointMillis(), obs.get(1).midpointMillis());
    }

    /** A partial known-object fetch (source present, problems non-empty) keeps the recovery blocked until retried cleanly. */
    @Test
    public void partialKnownObjectCheckKeepsExportBlockedUntilRetriedCleanly() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("partial_known");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 25, solution.recoverySamples().getLast());
        saveZeroPlateCorrection(session);

        TargetedSearch.SessionPath path = TargetedSearch.path(solution, session, "37.9", "23.7", "120", TargetedSearchTest.SITE);
        TargetedSearch.Result result = TargetedSearch.search(path, solution, null, 0.22);
        FitsFileInformation[] files = path.files();
        List<RecoveryReport.SubStack> subs = List.of(
                new RecoveryReport.SubStack(files[2].getFileName(), result.at(2)[0], result.at(2)[1], true, 8.0, 3.0),
                new RecoveryReport.SubStack(files[9].getFileName(), result.at(9)[0], result.at(9)[1], true, 8.0, 3.0));
        File folder = RecoveryReport.write(session, path, "T1", result, subs, Instant.parse("2026-04-12T03:00:00Z"));

        var observer = new SolarSystemQuery.Observer("500", null, "test");
        var check = RecoveryReport.knownCheck(folder, observer);

        SolarSystemObjects partial = new SolarSystemObjects();
        partial.source = "JPL";
        partial.problems.add("SkyBoT timed out.");
        RecoveryReport.Info partialInfo = RecoveryReport.recordKnown(folder, check, partial, List.of(), Instant.now());
        assertFalse("Partial check must not mark knownObjectsChecked=true", partialInfo.knownObjectsChecked());
        assertEquals(1, partialInfo.knownProblems().size());
        assertNotNull(partialInfo.exportBlock());
        assertTrue(partialInfo.exportBlock(), partialInfo.exportBlock().contains("incomplete"));
        assertTrue(RecoveryReport.knownWords(partialInfo), RecoveryReport.knownWords(partialInfo).contains("incomplete"));

        // Retrying cleanly clears knownProblems and unlocks export.
        SolarSystemObjects complete = new SolarSystemObjects();
        complete.source = "JPL + SkyBoT";
        RecoveryReport.Info completeInfo = RecoveryReport.recordKnown(folder, check, complete, List.of(), Instant.now());
        assertTrue(completeInfo.knownObjectsChecked());
        assertTrue(completeInfo.knownProblems().isEmpty());
        assertNull(completeInfo.exportBlock());
    }

    /** Creates a simple bound heliocentric orbit with the requested semi-major axis, inclination and mean anomaly. */
    private static FindOrb.Orbit orbit(double a, double inc, double meanAnomaly) {
        return new FindOrb.Orbit("", 2458362.5, a, null, 0.12, null, inc, null, 336.0, null,
                286.0, null, meanAnomaly, null, a * 0.88, null, 15.0, null, 0, null, null, null, List.of(), null);
    }

    /** Writes an identity plate correction matching the session's WCS headers for reduction tests. */
    private static void saveZeroPlateCorrection(File session) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(session, null)) { files = importer.readHeaders(); }
        var transformer = WcsSolutionResolver.resolveUncorrected(null, files).getTransformer();
        var global = new PlateSolutionCorrection.Polynomial();
        global.order = 0;
        global.cx = files[0].getSizeWidth() / 2.0;
        global.cy = files[0].getSizeHeight() / 2.0;
        global.scale = files[0].getSizeWidth() / 2.0;
        global.ax = new double[]{0};
        global.ay = new double[]{0};
        var correction = new PlateSolutionCorrection();
        correction.enabled = false;
        correction.solutionKey = transformer.solutionKey();
        correction.width = files[0].getSizeWidth();
        correction.height = files[0].getSizeHeight();
        correction.global = global;
        correction.beforeMedianPx = 0.1;
        correction.afterMedianPx = 0.1;
        PlateSolutionCorrection.save(session, correction);
    }
}
