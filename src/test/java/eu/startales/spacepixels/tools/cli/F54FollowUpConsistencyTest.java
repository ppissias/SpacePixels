package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.OrbitDetermination;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.mpc.TargetedSearch;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.testsupport.ItfFixture;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import eu.startales.spacepixels.util.SkyMath;
import nom.tam.fits.Fits;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Focused regression tests for consistent asteroid follow-up and export (F54):
 * board-recovery export eligibility and {@code identify --object}, workspace forecast site selection in
 * {@code orbit --at}, and {@code coverage} eligibility delegated to {@link TargetedSearch#plan}.
 */
public class F54FollowUpConsistencyTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** Nearby Earth-approaching synthetic orbit (q ≈ 0.998 AU near Earth's April 8 longitude) for measurable parallax. */
    private static final FindOrb.Orbit NEARBY_ORBIT = new FindOrb.Orbit(
            "2026-04-08T00:00:00Z", 2461138.5, 1.05, null, 0.05, null,
            2.0, null, 198.0, null, 0.0, null, 0.0, null, 1.05 * (1.0 - 0.05), null,
            22.0, null, 0, null, null, null, List.of(), null);

    /** A main-belt orbit for standard coverage planning checks. */
    private static final FindOrb.Orbit MAIN_BELT_ORBIT = new FindOrb.Orbit(
            "2026-04-08T00:00:00Z", 2461138.5, 3.168, null, 0.126, null,
            11.51, null, 336.5, null, 286.0, null, 42.0, null, 3.168 * (1.0 - 0.126), null,
            null, null, 0, null, null, null, List.of(), null);

    private record CliRun(int exitCode, JsonObject json, String log) { }

    private static CliRun cli(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = SpacePixelsCli.execute(args,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), unused -> null);
        String stdout = out.toString(StandardCharsets.UTF_8);
        return new CliRun(code, JsonParser.parseString(stdout).getAsJsonObject(), err.toString(StandardCharsets.UTF_8));
    }

    /**
     * Board-recovered observations in {@code objects/<name>.object.json} follow the same export eligibility rules as
     * {@code recovery_<time>} reports: legacy places without visit evidence, single clear centroids, user clicks
     * without a confirmed recovery verdict, unchecked visits, incomplete known-object checks, and visits with an
     * agreeing unrelated known object are omitted with an explicit reason in {@code placesLeftOut}, while remaining
     * usable for {@code orbit}. Once {@code identify --object} completes cleanly with 2+ clear sub-stacks, export
     * includes them in the ADES PSV file.
     */
    @Test public void boardRecoveryExportEnforcesVisitEvidenceAndIdentifyObject() throws Exception {
        File fakeHome = temporary.newFolder("home_export");
        String oldHome = System.getProperty("user.home");
        System.setProperty("user.home", fakeHome.getAbsolutePath());
        try {
            AppConfig appCfg = new AppConfig();
            appCfg.observatoryCode = "W84";
            appCfg.siteLat = "-30.17";
            appCfg.siteLong = "-70.81";
            appCfg.siteAltitude = "2207";
            appCfg.mpcSubmitter = "A. Tester";
            appCfg.mpcObservers = "A. Observer";
            appCfg.mpcMeasurers = "A. Tester";
            appCfg.mpcTelescopeDesign = "Reflector";
            appCfg.mpcAperture = "0.2";
            appCfg.mpcDetector = "CMOS";
            ApplicationSettings.loadDefault().save(appCfg);

            File root = temporary.newFolder("ws_export");
            ObservingSite site = new ObservingSite(-30.17, -70.81, 2207, ObservingSite.FROM_HEADER);
            Instant t1 = Instant.parse("2026-04-08T01:00:00Z");
            Instant t2 = Instant.parse("2026-04-10T01:00:00Z");
            var dir1 = RecoveryEphemeris.direction(MAIN_BELT_ORBIT, t1, site);
            var dir2 = RecoveryEphemeris.direction(MAIN_BELT_ORBIT, t2, site);
            Path s1 = writeSolvedSession(root.toPath().resolve("night1"), t1, 5, 180, dir1.ra(), dir1.dec(), site);
            Path s2 = writeSolvedSession(root.toPath().resolve("night2"), t2, 4, 180, dir2.ra(), dir2.dec(), site);
            writeIdentityGaiaCorrection(s1);
            writeIdentityGaiaCorrection(s2);
            File report1 = writeTrackReport(s1, "detections_1", MAIN_BELT_ORBIT, site);

            assertEquals(0, cli("init", root.getPath(), "--site", "W84",
                    "--latitude", "-30.17", "--longitude", "-70.81", "--altitude", "2207").exitCode);
            Workspace workspace = Workspace.find(root);
            String key = "night1/" + report1.getName() + "#T1";
            assertEquals(0, cli("object", "cand", key, "--workspace", root.getPath()).exitCode);

            // Build two valid reduced clear centroids on night2 from the true orbit.
            LinkedObjects.Place p1 = makeRecoveredPlace("night2", "frame_01.fit", t2.plusSeconds(15), MAIN_BELT_ORBIT, site, 9.5);
            LinkedObjects.Place p2 = makeRecoveredPlace("night2", "frame_03.fit", t2.plusSeconds(375), MAIN_BELT_ORBIT, site, 8.8);
            File psv = new File(root, "out.psv");

            // 1) Legacy places with no visits list: usable for orbit, omitted from ADES export with explicit reason.
            var obj = LinkedObjects.read(workspace, "cand");
            obj.places = new ArrayList<>(List.of(p1, p2));
            obj.visits = new ArrayList<>();
            LinkedObjects.write(workspace, obj);

            CliRun orb = cli("orbit", "--object", "cand", "--workspace", root.getPath());
            assertEquals(orb.log + orb.json, 0, orb.exitCode);
            assertEquals("legacy places still feed orbit fit", 7, orb.json.get("observations").getAsInt());

            CliRun expLegacy = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(expLegacy.log + expLegacy.json, 0, expLegacy.exitCode);
            assertEquals(2, expLegacy.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expLegacy.json.getAsJsonArray("placesLeftOut").toString().contains("no recorded recovery evidence"));
            assertFalse("legacy places not in PSV", Files.readString(psv.toPath()).contains("2026-04-10"));

            // 2) Only 1 clear centroid even with checked visit: omitted from ADES export.
            LinkedObjects.Visit visitOne = makeVisit("night2", LinkedObjects.RECOVERED, "b.board.json#p1",
                    TargetedSearch.FOUND, 1, t2.plusSeconds(195), MAIN_BELT_ORBIT, site);
            visitOne.knownObjectsChecked = true;
            obj.places = new ArrayList<>(List.of(p1));
            obj.visits = new ArrayList<>(List.of(visitOne));
            LinkedObjects.write(workspace, obj);

            CliRun expOne = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(0, expOne.exitCode);
            assertEquals(1, expOne.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expOne.json.getAsJsonArray("placesLeftOut").toString().contains("fewer than 2 sub-stacks"));

            // 3) User clicks without confirmed recovery verdict: omitted from ADES export even with 2 clear centroids.
            LinkedObjects.Visit visitClicked = makeVisit("night2", LinkedObjects.CLICKED, "b.board.json#p1",
                    LinkedObjects.CLICKED, 2, t2.plusSeconds(195), MAIN_BELT_ORBIT, site);
            visitClicked.knownObjectsChecked = true;
            obj.places = new ArrayList<>(List.of(p1, p2));
            obj.visits = new ArrayList<>(List.of(visitClicked));
            LinkedObjects.write(workspace, obj);

            CliRun expClick = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(0, expClick.exitCode);
            assertEquals(2, expClick.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expClick.json.getAsJsonArray("placesLeftOut").toString().contains("not found clearly"));

            // 4) Confirmed found visit with 2 clear sub-stacks, BEFORE identify --object: omitted.
            LinkedObjects.Visit visitFound = makeVisit("night2", LinkedObjects.RECOVERED, "b.board.json#p1",
                    TargetedSearch.FOUND, 2, t2.plusSeconds(195), MAIN_BELT_ORBIT, site);
            obj.places = new ArrayList<>(List.of(p1, p2));
            obj.visits = new ArrayList<>(List.of(visitFound));
            LinkedObjects.write(workspace, obj);

            CliRun expUnchecked = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(0, expUnchecked.exitCode);
            assertEquals(2, expUnchecked.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expUnchecked.json.getAsJsonArray("placesLeftOut").toString().contains("has not been checked"));

            ObjectSteps.ItfArchive noTracklets = (refresh, log) -> ItfFixture.archive(new File(root, "itf.txt.gz").toPath());

            // 5) identifyObject with incomplete response (knownProblems non-empty): stays blocked.
            ObjectSteps.KnownVisitFetcher incompleteFetcher = (q, around, r, progress) -> {
                var sso = new SolarSystemObjects();
                sso.source = "JPL SB-Ident API 1.1";
                sso.problems = List.of("SkyBoT did not answer.");
                sso.bodies = List.of();
                return sso;
            };
            var resIncomplete = ObjectSteps.identifyObject(workspace, "cand", incompleteFetcher, noTracklets, Instant.parse("2026-04-11T00:00:00Z"), true,
                    new PrintStream(new ByteArrayOutputStream()));
            assertEquals(0, resIncomplete.exitCode());
            assertFalse(LinkedObjects.read(workspace, "cand").visits.getFirst().knownObjectsChecked);

            CliRun expIncomplete = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(0, expIncomplete.exitCode);
            assertEquals(2, expIncomplete.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expIncomplete.json.getAsJsonArray("placesLeftOut").toString().contains("incomplete"));

            // 6) identifyObject with an agreeing unrelated known body within 1': stays blocked.
            ObjectSteps.KnownVisitFetcher agreeingFetcher = (q, around, r, progress) -> {
                var sso = new SolarSystemObjects();
                sso.source = "JPL Horizons API 1.2";
                sso.bodies = List.of(bodyAlongOrbit("2099 ZZ9", MAIN_BELT_ORBIT, site, t2.minusSeconds(3600), t2.plusSeconds(3600)));
                return sso;
            };
            ObjectSteps.identifyObject(workspace, "cand", agreeingFetcher, noTracklets, Instant.parse("2026-04-11T00:05:00Z"), true,
                    new PrintStream(new ByteArrayOutputStream()));
            CliRun expAgreeing = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(0, expAgreeing.exitCode);
            assertEquals(2, expAgreeing.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expAgreeing.json.getAsJsonArray("placesLeftOut").toString().contains("2099 ZZ9"));

            // 7) identifyObject clean (no agreeing unrelated known body): now exportable and written to ADES PSV!
            ObjectSteps.KnownVisitFetcher cleanFetcher = (q, around, r, progress) -> {
                var sso = new SolarSystemObjects();
                sso.source = "JPL Horizons API 1.2";
                sso.bodies = List.of();
                return sso;
            };
            var resClean = ObjectSteps.identifyObject(workspace, "cand", cleanFetcher, noTracklets, Instant.parse("2026-04-11T00:10:00Z"), true,
                    new PrintStream(new ByteArrayOutputStream()));
            assertEquals(0, resClean.exitCode());
            assertTrue(LinkedObjects.read(workspace, "cand").visits.getFirst().knownObjectsChecked);

            CliRun expClean = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(expClean.log + expClean.json, 0, expClean.exitCode);
            assertEquals("no places left out after clean identify --object", 0,
                    expClean.json.getAsJsonArray("placesLeftOut").size());
            assertFalse("the visit's ITF check was made with it", expClean.json.get("problems").toString().contains("night2"));

            assertEquals(2, expClean.json.getAsJsonArray("objects").get(0).getAsJsonObject().get("places").getAsInt());
            String psvText = Files.readString(psv.toPath(), StandardCharsets.UTF_8);
            assertTrue("ADES PSV contains recovered night2 observations", psvText.contains("2026-04-10"));

            // A visit without an ITF check still goes in, with a warning; one with a matching tracklet stays out.
            var visitChecks = LinkedObjects.read(workspace, "cand");
            var clean = visitChecks.visits.getFirst().itf;
            visitChecks.visits.getFirst().itf = null;
            LinkedObjects.write(workspace, visitChecks);
            CliRun expNoItf = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(0, expNoItf.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expNoItf.json.toString(), expNoItf.json.get("problems").toString()
                    .contains("night2: the find has not been checked against the MPC's Isolated Tracklet File"));
            var there = visitChecks.visits.getFirst();
            ObjectSteps.ItfArchive oneTracklet = (refresh, log) -> ItfFixture.archive(new File(root, "match.txt.gz").toPath(),
                    ItfFixture.tracklet("Trk0001", t2.plusSeconds(195), there.raDegrees, there.decDegrees,
                            there.raRateArcsecPerHour, there.decRateArcsecPerHour));
            var matched = ObjectSteps.itfObject(workspace, "cand", oneTracklet, false, false, Instant.parse("2026-04-11T00:20:00Z"),
                    new PrintStream(new ByteArrayOutputStream()));
            assertTrue(matched.toString(), matched.toString().contains("W84 Trk0001") && matched.toString().contains("status=checked"));
            assertTrue("known objects stay checked", LinkedObjects.read(workspace, "cand").visits.getFirst().knownObjectsChecked);
            CliRun expMatch = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(2, expMatch.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(expMatch.json.getAsJsonArray("placesLeftOut").toString().contains("Isolated Tracklet File matches the find (W84 Trk0001"));
            var existing = ObjectSteps.itfObject(workspace, "cand", noTracklets, false, false, Instant.now(), new PrintStream(new ByteArrayOutputStream()));
            assertTrue("checked already", existing.toString().contains("status=existing") && existing.toString().contains("Trk0001"));
            var forced = ObjectSteps.itfObject(workspace, "cand", noTracklets, false, true, Instant.now(), new PrintStream(new ByteArrayOutputStream()));
            assertFalse("--again looks it up again", forced.toString().contains("Trk0001"));
            visitChecks.visits.getFirst().itf = clean;
            LinkedObjects.write(workspace, visitChecks);

            // 8) A stack over frames whose own positions go in, and a second position of one time, stay out.
            LinkedObjects.Place single1 = makeRecoveredPlace("night2", "frame_01.fit", t2.plusSeconds(15), MAIN_BELT_ORBIT, site, 9.5);
            LinkedObjects.Place single2 = makeRecoveredPlace("night2", "frame_03.fit", t2.plusSeconds(375), MAIN_BELT_ORBIT, site, 8.8);
            LinkedObjects.Place again = makeRecoveredPlace("night2", "frame_01.fit", t2.plusSeconds(15), MAIN_BELT_ORBIT, site, 9.0);
            LinkedObjects.Place stacked = makeRecoveredPlace("night2", "frame_02.fit", t2.plusSeconds(195), MAIN_BELT_ORBIT, site, 12.0);
            single1.stack = single2.stack = again.stack = false;
            var checked = LinkedObjects.read(workspace, "cand");
            checked.places = new ArrayList<>(List.of(stacked, single1, single2, again));
            LinkedObjects.write(workspace, checked);
            CliRun expOverlap = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(expOverlap.log + expOverlap.json, 0, expOverlap.exitCode);
            String leftOut = expOverlap.json.getAsJsonArray("placesLeftOut").toString();
            assertEquals(leftOut, 2, expOverlap.json.getAsJsonArray("placesLeftOut").size());
            assertTrue(leftOut, leftOut.contains("a stack of frames whose own positions go in"));
            assertTrue(leftOut, leftOut.contains("another position of the same time goes in"));
            assertEquals(2, expOverlap.json.getAsJsonArray("objects").get(0).getAsJsonObject().get("places").getAsInt());

            // 9) The workspace's mpc_context.json: its telescope, and one block per set of observers, one tracklet ID.
            Files.writeString(root.toPath().resolve("mpc_context.json"), "{ \"telescope\": { \"design\": \"Reflector\", "
                    + "\"aperture\": 4.0, \"detector\": \"CCD\" }, \"observers\": [ { \"sessions\": [\"night1\"], \"names\": [\"A. First\"] }, "
                    + "{ \"sessions\": [\"night*\"], \"names\": [\"B. Second\"] } ] }", StandardCharsets.UTF_8);
            CliRun expBlocks = cli("export", "--object", "cand", "--out", psv.getPath(), "--workspace", root.getPath());
            assertEquals(expBlocks.log + expBlocks.json, 0, expBlocks.exitCode);
            assertEquals(expBlocks.json.toString(), 2, expBlocks.json.getAsJsonArray("blocks").size());
            String blocks = Files.readString(psv.toPath(), StandardCharsets.UTF_8);
            assertEquals(blocks, 1, blocks.split("# version=", -1).length - 1);
            assertEquals(blocks, 2, blocks.split("# observers\n", -1).length - 1);
            assertTrue(blocks, blocks.indexOf("! name A. First") < blocks.indexOf("! name B. Second"));
            assertTrue(blocks, blocks.contains("! aperture 4.0\n! detector CCD"));
            assertFalse(blocks, blocks.contains("A. Observer"));
            var ids = blocks.lines().filter(line -> line.contains("Gaia3")).map(line -> line.split("\\|")[2].trim()).distinct().toList();
            assertEquals(blocks, 1, ids.size());
        } finally {
            System.setProperty("user.home", oldHome);
        }
    }

    /**
     * A visit measured at one place has no motion of its own: it takes the object's orbit's there, so that a known
     * object and a tracklet that move with the find are found. An older file, which holds 0″/h and a check that was
     * clean for that reason, is corrected and checked again. Without an orbit the motion stays unknown and the place
     * alone is compared. A failing ITF download leaves the known-object check standing.
     */
    @Test public void visitsWithoutAMotionTakeTheirOrbits() throws Exception {
        File root = temporary.newFolder("ws_motion");
        ObservingSite site = new ObservingSite(-30.17, -70.81, 2207, ObservingSite.FROM_HEADER);
        Instant t1 = Instant.parse("2026-04-08T01:00:00Z"), t2 = Instant.parse("2026-04-10T01:00:00Z"), at = t2.plusSeconds(15);
        var dir1 = RecoveryEphemeris.direction(MAIN_BELT_ORBIT, t1, site);
        var dir2 = RecoveryEphemeris.direction(MAIN_BELT_ORBIT, t2, site);
        Path s1 = writeSolvedSession(root.toPath().resolve("night1"), t1, 5, 180, dir1.ra(), dir1.dec(), site);
        Path s2 = writeSolvedSession(root.toPath().resolve("night2"), t2, 4, 180, dir2.ra(), dir2.dec(), site);
        writeIdentityGaiaCorrection(s1);
        writeIdentityGaiaCorrection(s2);
        File report = writeTrackReport(s1, "detections_1", MAIN_BELT_ORBIT, site);
        assertEquals(0, cli("init", root.getPath(), "--site", "W84",
                "--latitude", "-30.17", "--longitude", "-70.81", "--altitude", "2207").exitCode);
        Workspace workspace = Workspace.find(root);
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream());
        LinkedObjects.Place place = makeRecoveredPlace("night2", "frame_01.fit", at, MAIN_BELT_ORBIT, site, 9.5);
        LinkedObjects.Visit measured = LinkedObjects.buildVisit("night2", LinkedObjects.MEASURED, "measure", TargetedSearch.FOUND,
                List.of(place), null, root);
        assertNull("one place shows no motion", measured.raRateArcsecPerHour);
        assertFalse(measured.skyPlace().motionKnown());
        LinkedObjects.Visit truth = makeVisit("night2", LinkedObjects.MEASURED, "measure", TargetedSearch.FOUND, 1, at, MAIN_BELT_ORBIT, site);

        // As an older file holds it: 0"/h, and known objects checked with that.
        var obj = LinkedObjects.read(workspace, "cand");
        obj.detections = new ArrayList<>(List.of("night1/" + report.getName() + "#T1"));
        obj.places = new ArrayList<>(List.of(place));
        measured.raRateArcsecPerHour = 0.0;
        measured.decRateArcsecPerHour = 0.0;
        measured.knownObjectsChecked = true;
        obj.visits = new ArrayList<>(List.of(measured));
        LinkedObjects.write(workspace, obj);

        ObjectSteps.KnownVisitFetcher alike = (q, around, r, progress) -> {
            var sso = new SolarSystemObjects();
            sso.source = "JPL Horizons API 1.2";
            sso.bodies = List.of(bodyAlongOrbit("2099 ZZ9", MAIN_BELT_ORBIT, site, t2.minusSeconds(3600), t2.plusSeconds(3600)));
            return sso;
        };
        ObjectSteps.ItfArchive oneTracklet = (refresh, log) -> ItfFixture.archive(new File(root, "itf.txt.gz").toPath(),
                ItfFixture.tracklet("Trk0002", at.plusSeconds(3600), truth.raDegrees + truth.raRateArcsecPerHour / 3600 / Math.cos(Math.toRadians(truth.decDegrees)),
                        truth.decDegrees + truth.decRateArcsecPerHour / 3600, truth.raRateArcsecPerHour, truth.decRateArcsecPerHour));
        var result = ObjectSteps.identifyObject(workspace, "cand", alike, oneTracklet, Instant.parse("2026-04-11T00:00:00Z"), false, quiet);
        assertEquals(0, result.exitCode());
        LinkedObjects.Visit now = LinkedObjects.read(workspace, "cand").visits.getFirst();
        assertEquals(LinkedObjects.ORBIT_MOTION, now.motionFrom);
        double speed = Math.hypot(truth.raRateArcsecPerHour, truth.decRateArcsecPerHour);
        assertTrue("a main-belt object moves: " + speed, speed > 10);
        assertEquals(truth.raRateArcsecPerHour, now.raRateArcsecPerHour, 0.1 * speed);
        assertEquals(truth.decRateArcsecPerHour, now.decRateArcsecPerHour, 0.1 * speed);
        assertEquals("2026-04-11T00:00:00Z", now.knownCheckedUtc);
        assertTrue(now.agreeingKnown.toString(), now.agreeingKnown.toString().contains("2099 ZZ9"));
        assertEquals(1, now.itf.matches().size());
        assertTrue(result.document().toString(), result.document().toString().contains("W84 Trk0002"));

        // Checked with its motion, it is not checked again.
        ObjectSteps.ItfArchive offline = (refresh, log) -> { throw new java.io.IOException("offline"); };
        assertEquals(0, ObjectSteps.identifyObject(workspace, "cand", alike, offline, Instant.now(), false, quiet).exitCode());
        // Asked again without the ITF: the known objects count, the earlier ITF check stands, and the command says so.
        var noItf = ObjectSteps.identifyObject(workspace, "cand", alike, offline, Instant.parse("2026-04-12T00:00:00Z"), true, quiet);
        assertEquals(CliException.PARTIAL, noItf.exitCode());
        assertTrue(noItf.document().get("itfProblem").toString().contains("offline"));
        assertEquals("2026-04-12T00:00:00Z", LinkedObjects.read(workspace, "cand").visits.getFirst().knownCheckedUtc);

        // No orbit: the find's place alone is compared, and what lies there may be the find.
        obj.detections = new ArrayList<>(List.of("night1/detections_gone#T1"));
        measured.forgetChecks();
        LinkedObjects.write(workspace, obj);
        ObjectSteps.identifyObject(workspace, "cand", alike, oneTracklet, Instant.now(), false, quiet);
        LinkedObjects.Visit unknown = LinkedObjects.read(workspace, "cand").visits.getFirst();
        assertNull(unknown.motionFrom);
        assertNull(unknown.raRateArcsecPerHour);
        assertTrue(unknown.agreeingKnown.toString(), unknown.agreeingKnown.toString().contains("2099 ZZ9, 0″ (the find's motion is not known)"));
        unknown.clearSubStacks = 2;
        assertTrue(unknown.exportBlock(), unknown.exportBlock().contains("a known object lies near the find"));
        assertEquals("the tracklet's own motion takes it to the find", 1, unknown.itf.matches().size());
    }

    /**
     * {@code orbit --at} fits observations at their own sites, then predicts at the workspace's site (or geocentrically
     * when the workspace has no usable site) and reports {@code forecastSite} without raw coordinates.
     */
    @Test public void orbitForecastUsesWorkspaceSiteAndReportsNonCoordinateLabel() throws Exception {
        File root = temporary.newFolder("ws_forecast");
        ObservingSite obsSite = new ObservingSite(-30.17, -70.81, 2207, ObservingSite.FROM_HEADER);
        ObservingSite wsSite = new ObservingSite(37.98, 23.73, 120, ObservingSite.FROM_CONFIGURATION);
        Instant t1 = Instant.parse("2026-04-08T01:00:00Z");
        Instant t2 = Instant.parse("2026-04-09T01:00:00Z");
        Instant forecastAt = Instant.parse("2026-04-09T06:00:00Z");

        var dir1 = RecoveryEphemeris.direction(NEARBY_ORBIT, t1, obsSite);
        var dir2 = RecoveryEphemeris.direction(NEARBY_ORBIT, t2, obsSite);
        Path s1 = writeSolvedSession(root.toPath().resolve("n1"), t1, 4, 600, dir1.ra(), dir1.dec(), obsSite);
        Path s2 = writeSolvedSession(root.toPath().resolve("n2"), t2, 4, 600, dir2.ra(), dir2.dec(), obsSite);
        writeIdentityGaiaCorrection(s1);
        writeIdentityGaiaCorrection(s2);
        File r1 = writeTrackReport(s1, "detections_1", NEARBY_ORBIT, obsSite);
        File r2 = writeTrackReport(s2, "detections_2", NEARBY_ORBIT, obsSite);
        String k1 = "n1/" + r1.getName() + "#T1", k2 = "n2/" + r2.getName() + "#T1";

        // Confirm the synthetic NEO has strong, unambiguous parallax between obsSite, wsSite and geocenter.
        var trueObs = RecoveryEphemeris.direction(NEARBY_ORBIT, forecastAt, obsSite);
        var trueWs = RecoveryEphemeris.direction(NEARBY_ORBIT, forecastAt, wsSite);
        var trueGeo = RecoveryEphemeris.direction(NEARBY_ORBIT, forecastAt, null);
        double parallaxObsWs = SkyMath.separationArcsec(trueObs.ra(), trueObs.dec(), trueWs.ra(), trueWs.dec());
        double parallaxWsGeo = SkyMath.separationArcsec(trueWs.ra(), trueWs.dec(), trueGeo.ra(), trueGeo.dec());
        assertTrue("synthetic NEO must have > 5\" parallax between obs and workspace sites, got " + parallaxObsWs,
                parallaxObsWs > 5.0);
        assertTrue("synthetic NEO must have > 5\" parallax between workspace site and geocenter, got " + parallaxWsGeo,
                parallaxWsGeo > 5.0);

        // 1) Workspace with IAU code + Athens coordinates (different from observation FITS headers in Chile).
        assertEquals(0, cli("init", root.getPath(), "--site", "W99",
                "--latitude", "37.98", "--longitude", "23.73", "--altitude", "120").exitCode);
        CliRun runWs = cli("orbit", k1, k2, "--at", forecastAt.toString(), "--workspace", root.getPath());
        assertEquals(runWs.log + runWs.json, 0, runWs.exitCode);
        assertEquals("IAU code W99", runWs.json.get("forecastSite").getAsString());
        String rawJson = runWs.json.toString();
        assertFalse("must not leak workspace latitude", rawJson.contains("37.98"));
        assertFalse("must not leak workspace longitude", rawJson.contains("23.73"));
        assertFalse("must not leak observation latitude", rawJson.contains("-30.17"));
        JsonObject predWs = runWs.json.getAsJsonArray("predictions").get(0).getAsJsonObject();

        // 2) Workspace with coordinates but no IAU code -> "workspace site", same prediction.
        assertEquals(0, cli("init", root.getPath(), "--site", "",
                "--latitude", "37.98", "--longitude", "23.73", "--altitude", "120").exitCode);
        CliRun runUnnamedWs = cli("orbit", k1, k2, "--at", forecastAt.toString(), "--workspace", root.getPath());
        assertEquals(0, runUnnamedWs.exitCode);
        assertEquals("workspace site", runUnnamedWs.json.get("forecastSite").getAsString());

        // 3) Workspace with no site coordinates -> explicit "geocentric" prediction!
        assertEquals(0, cli("init", root.getPath(), "--site", "",
                "--latitude", "", "--longitude", "", "--altitude", "").exitCode);
        CliRun runGeo = cli("orbit", k1, k2, "--at", forecastAt.toString(), "--workspace", root.getPath());
        assertEquals(runGeo.log + runGeo.json, 0, runGeo.exitCode);
        assertEquals("geocentric", runGeo.json.get("forecastSite").getAsString());
        JsonObject predGeo = runGeo.json.getAsJsonArray("predictions").get(0).getAsJsonObject();

        // 4) Compare against workspace set to Chile (obsSite): changing workspace site moves prediction by parallax!
        assertEquals(0, cli("init", root.getPath(), "--site", "W84",
                "--latitude", "-30.17", "--longitude", "-70.81", "--altitude", "2207").exitCode);
        CliRun runObs = cli("orbit", k1, k2, "--at", forecastAt.toString(), "--workspace", root.getPath());
        assertEquals(0, runObs.exitCode);
        assertEquals("IAU code W84", runObs.json.get("forecastSite").getAsString());
        JsonObject predObs = runObs.json.getAsJsonArray("predictions").get(0).getAsJsonObject();

        double shiftObsToWs = SkyMath.separationArcsec(
                predObs.get("raDegrees").getAsDouble(), predObs.get("decDegrees").getAsDouble(),
                predWs.get("raDegrees").getAsDouble(), predWs.get("decDegrees").getAsDouble());
        double shiftWsToGeo = SkyMath.separationArcsec(
                predWs.get("raDegrees").getAsDouble(), predWs.get("decDegrees").getAsDouble(),
                predGeo.get("raDegrees").getAsDouble(), predGeo.get("decDegrees").getAsDouble());
        assertTrue("forecast moved measurably from obsSite to wsSite (" + shiftObsToWs + "\")", shiftObsToWs > 5.0);
        assertTrue("forecast moved measurably from wsSite to geocentric (" + shiftWsToGeo + "\")", shiftWsToGeo > 5.0);
        assertEquals("parallax matches theoretical site difference", parallaxObsWs, shiftObsToWs, 2.0);
        assertEquals("geocentric shift matches theoretical difference", parallaxWsGeo, shiftWsToGeo, 2.0);
    }

    /**
     * {@code coverage} delegates default search eligibility to {@link TargetedSearch#plan}: 2 usable frames, 3 frames
     * with 1 excluded, and a nominal-only solution without recovery samples are never labelled {@code searchable}, keep
     * frame counts/positions/finite uncertainty, and report the planner's refusal reason.
     */
    @Test public void coverageDelegatesSearchEligibilityToTargetedSearchPlan() throws Exception {
        File root = temporary.newFolder("ws_coverage");
        ObservingSite site = new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_CONFIGURATION);
        var centre = RecoveryEphemeris.direction(MAIN_BELT_ORBIT, Instant.parse("2026-04-08T00:00:17Z"), site);

        SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "two_frames", 2, centre.ra(), centre.dec());
        SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "three_one_excluded", 3, centre.ra(), centre.dec());
        SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "six_frames", 6, centre.ra(), centre.dec());

        Workspace workspace = Workspace.create(root, "", "37.9", "23.7", "120", null, null);
        WorkspaceSession twoFrames = workspace.sessions(List.of("two_frames")).getFirst();
        WorkspaceSession threeExcl = workspace.sessions(List.of("three_one_excluded")).getFirst();
        WorkspaceSession sixFrames = workspace.sessions(List.of("six_frames")).getFirst();
        FrameExclusions.save(threeExcl.prepared(), FrameExclusions.of(List.of("frame_02.fit")));

        // Build an ensemble with a small non-zero uncertainty (< 3') so uncertaintyArcsec > 0.
        var perturbed = new FindOrb.Orbit(MAIN_BELT_ORBIT.epochIso(), MAIN_BELT_ORBIT.epochJd(),
                MAIN_BELT_ORBIT.a(), null, MAIN_BELT_ORBIT.e(), null, MAIN_BELT_ORBIT.i() + 0.002, null,
                MAIN_BELT_ORBIT.ascendingNode(), null, MAIN_BELT_ORBIT.argumentOfPerihelion(), null,
                MAIN_BELT_ORBIT.meanAnomaly() + 0.002, null, MAIN_BELT_ORBIT.q(), null,
                null, null, 0, null, null, null, List.of(), null);
        var withEnsemble = new OrbitDetermination.Solution(MAIN_BELT_ORBIT, List.of(MAIN_BELT_ORBIT, perturbed),
                List.of(MAIN_BELT_ORBIT, perturbed));
        var nominalOnly = new OrbitDetermination.Solution(MAIN_BELT_ORBIT, List.of(), List.of());

        // 1) Two usable frames -> not searchable, keeps framesInside=2, first, last, refusal and uncertaintyArcsec.
        var path2 = LinkSteps.path(withEnsemble, workspace, site, twoFrames);
        Map<String, Object> cov2 = LinkSteps.coverageEntry("two_frames", path2, withEnsemble);
        assertEquals(2, cov2.get("framesInside"));
        assertNotNull(cov2.get("first"));
        assertNotNull(cov2.get("last"));
        assertEquals(LinkSteps.NOT_SEARCHABLE, cov2.get("prediction"));
        assertTrue(String.valueOf(cov2.get("refusal")).contains("three are needed"));
        assertNotNull("finite uncertainty preserved", cov2.get("uncertaintyArcsec"));

        // 2) Three frames with 1 excluded -> framesInside=2, framesExcluded=1, not searchable, refusal present.
        var path3 = LinkSteps.path(withEnsemble, workspace, site, threeExcl);
        Map<String, Object> cov3 = LinkSteps.coverageEntry("three_one_excluded", path3, withEnsemble);
        assertEquals(2, cov3.get("framesInside"));
        assertEquals(1, cov3.get("framesExcluded"));
        assertNotNull(cov3.get("first"));
        assertNotNull(cov3.get("last"));
        assertEquals(LinkSteps.NOT_SEARCHABLE, cov3.get("prediction"));
        assertTrue(String.valueOf(cov3.get("refusal")).contains("three are needed"));
        assertNotNull("finite uncertainty preserved", cov3.get("uncertaintyArcsec"));

        // 3) Six frames with nominal-only fit (no recovery samples) -> not searchable, refusal present, no NaN!
        var pathNominal = LinkSteps.path(nominalOnly, workspace, site, sixFrames);
        Map<String, Object> covNominal = LinkSteps.coverageEntry("six_frames", pathNominal, nominalOnly);
        assertEquals(6, covNominal.get("framesInside"));
        assertNotNull(covNominal.get("first"));
        assertNotNull(covNominal.get("last"));
        assertEquals(LinkSteps.NOT_SEARCHABLE, covNominal.get("prediction"));
        assertTrue(String.valueOf(covNominal.get("refusal")).contains("sky uncertainty is unavailable"));
        assertNull("must not emit NaN uncertaintyArcsec", covNominal.get("uncertaintyArcsec"));

        // 4) Six frames with valid ensemble within 3' -> searchable and no refusal!
        var path6 = LinkSteps.path(withEnsemble, workspace, site, sixFrames);
        Map<String, Object> cov6 = LinkSteps.coverageEntry("six_frames", path6, withEnsemble);
        assertEquals(6, cov6.get("framesInside"));
        assertEquals(LinkSteps.SEARCHABLE, cov6.get("prediction"));
        assertNull(cov6.get("refusal"));
        assertNotNull(cov6.get("uncertaintyArcsec"));
    }

    // --- Synthetic fixture helpers ---

    private static Path writeSolvedSession(Path folder, Instant start, int count, int stepSeconds,
                                           double centerRa, double centerDec, ObservingSite site) throws Exception {
        Files.createDirectories(folder);
        short[][] pixels = new short[96][96];
        for (int k = 0; k < count; k++) {
            try (Fits fits = new Fits()) {
                var hdu = Fits.makeHDU(pixels);
                var h = hdu.getHeader();
                h.addValue("BZERO", 32768.0, null);
                h.addValue("BSCALE", 1.0, null);
                h.addValue("DATE-OBS", start.plusSeconds((long) k * stepSeconds).toString().replace("Z", ""), null);
                h.addValue("EXPTIME", 30.0, null);
                h.addValue("CTYPE1", "RA---TAN", null);
                h.addValue("CTYPE2", "DEC--TAN", null);
                h.addValue("CRPIX1", 48.5, null);
                h.addValue("CRPIX2", 48.5, null);
                h.addValue("CRVAL1", centerRa, null);
                h.addValue("CRVAL2", centerDec, null);
                h.addValue("CD1_1", -0.0005, null);
                h.addValue("CD1_2", 0.0, null);
                h.addValue("CD2_1", 0.0, null);
                h.addValue("CD2_2", 0.0005, null);
                h.addValue("SITELAT", site.latitudeDeg(), null);
                h.addValue("SITELONG", site.longitudeDeg(), null);
                h.addValue("SITEELEV", site.altitudeMeters(), null);
                fits.addHDU(hdu);
                fits.write(folder.resolve(String.format(Locale.US, "frame_%02d.fit", k + 1)).toFile());
            }
        }
        return folder;
    }

    private static void writeIdentityGaiaCorrection(Path session) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService imp = new FitsImportService(session.toFile(), null)) { files = imp.readHeaders(); }
        WcsCoordinateTransformer wcs = WcsSolutionResolver.resolveUncorrected(null, files).getTransformer();
        var poly = new PlateSolutionCorrection.Polynomial();
        poly.order = 0; poly.cx = 48; poly.cy = 48; poly.scale = 48;
        poly.ax = new double[]{0}; poly.ay = new double[]{0};
        var corr = new PlateSolutionCorrection();
        corr.solutionKey = wcs.solutionKey();
        corr.width = 96; corr.height = 96;
        corr.global = poly;
        corr.beforeMedianPx = 0.05;
        corr.afterMedianPx = 0.05;
        corr.gaiaRelease = "Gaia DR3";
        PlateSolutionCorrection.save(session.toFile(), corr);
    }

    private static File writeTrackReport(Path session, String reportName, FindOrb.Orbit orbit, ObservingSite site) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService imp = new FitsImportService(session.toFile(), null)) { files = imp.readHeaders(); }
        WcsCoordinateTransformer wcs = WcsSolutionResolver.resolveUncorrected(null, files).getTransformer();
        File reportDir = session.resolve(reportName).toFile();
        assertTrue(reportDir.mkdirs());
        StringBuilder frames = new StringBuilder();
        StringBuilder positions = new StringBuilder();
        for (int k = 0; k < files.length; k++) {
            if (k > 0) { frames.append(','); positions.append(','); }
            long ts = files[k].getObservationTimestamp();
            long exp = files[k].getExposureDurationMillis();
            var dir = RecoveryEphemeris.direction(orbit, Instant.ofEpochMilli(ts + exp / 2), site);
            double[] px = wcs.skyToPixel(dir.ra(), dir.dec());
            frames.append(String.format(Locale.US,
                    "{\"fileName\":\"%s\",\"width\":96,\"height\":96,\"timestampMillis\":%d,\"exposureMillis\":%d}",
                    files[k].getFileName(), ts, exp));
            positions.append(String.format(Locale.US,
                    "{\"frameNumber\":%d,\"x\":%.6f,\"y\":%.6f,\"fwhm\":3.0,\"snr\":50.0}", k + 1, px[0], px[1]));
        }
        String json = "{\"inputFrames\":[" + frames + "],\"findings\":[{\"id\":\"T1\",\"positions\":[" + positions + "]}],"
                + "\"knownSolarSystem\":{\"bodies\":[],\"identifications\":[{\"id\":\"T1\",\"status\":\"no-known-match\",\"names\":[],\"note\":\"No match.\"}]}}";
        Files.writeString(new File(reportDir, "report-data.json").toPath(), json, StandardCharsets.UTF_8);
        return reportDir;
    }

    private static LinkedObjects.Place makeRecoveredPlace(String session, String frame, Instant mid, FindOrb.Orbit orbit,
                                                          ObservingSite site, double snr) {
        var dir = RecoveryEphemeris.direction(orbit, mid, site);
        var p = new LinkedObjects.Place();
        p.source = LinkedObjects.RECOVERED;
        p.from = "b.board.json#p1";
        p.session = session;
        p.frame = frame;
        p.stack = true;
        p.x = 48.0; p.y = 48.0;
        p.centroid = true;
        p.snr = snr;
        p.starWidthPixels = 3.0;
        p.time = mid.toString();
        p.exposureMillis = 60_000;
        p.raDegrees = dir.ra();
        p.decDegrees = dir.dec();
        p.uncertaintyArcsec = 0.08;
        p.latitudeDegrees = site.latitudeDeg();
        p.longitudeDegrees = site.longitudeDeg();
        p.altitudeMeters = site.altitudeMeters();
        p.siteSource = site.source();
        p.astCat = "Gaia3";
        return p;
    }

    private static LinkedObjects.Visit makeVisit(String session, String source, String from, String verdict,
                                                 int clearSubStacks, Instant mid, FindOrb.Orbit orbit, ObservingSite site) {
        var dir = RecoveryEphemeris.direction(orbit, mid, site);
        var next = RecoveryEphemeris.direction(orbit, mid.plusSeconds(3600), site);
        double dRa = ((next.ra() - dir.ra() + 540) % 360 - 180) * Math.cos(Math.toRadians(dir.dec())) * 3600.0;
        double dDec = (next.dec() - dir.dec()) * 3600.0;
        var v = new LinkedObjects.Visit();
        v.session = session;
        v.source = source;
        v.from = from;
        v.verdict = verdict;
        v.clearSubStacks = clearSubStacks;
        v.knownObjectsChecked = false;
        v.timeMillis = mid.toEpochMilli();
        v.raDegrees = dir.ra();
        v.decDegrees = dir.dec();
        v.raRateArcsecPerHour = dRa;
        v.decRateArcsecPerHour = dDec;
        v.latitudeDegrees = site.latitudeDeg();
        v.longitudeDegrees = site.longitudeDeg();
        v.altitudeMeters = site.altitudeMeters();
        v.siteSource = site.source();
        return v;
    }

    private static SolarSystemObjects.Body bodyAlongOrbit(String name, FindOrb.Orbit orbit, ObservingSite site,
                                                          Instant start, Instant end) {
        var body = new SolarSystemObjects.Body();
        body.name = name;
        for (Instant t = start; !t.isAfter(end); t = t.plusSeconds(300)) {
            var d = RecoveryEphemeris.direction(orbit, t, site);
            var s = new SolarSystemObjects.Sample();
            s.timeMillis = t.toEpochMilli();
            s.ra = d.ra();
            s.dec = d.dec();
            s.magnitude = 19.5;
            body.samples.add(s);
        }
        return body;
    }
}
