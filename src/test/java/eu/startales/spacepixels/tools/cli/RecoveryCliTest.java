package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.config.ObservingSites;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Recovery without a board and site lookup on init: {@code object --measure} at a given sky position, {@code recover
 * --save}, the confirmed click on a Real {@code --no-search} board panel, and {@code init --site} resolving an
 * observatory code's own coordinates without copying the user's site.
 */
public class RecoveryCliTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private record Run(int exitCode, JsonObject json, String log) { }

    private Run run(Workspace.StationLookup lookup, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        int code = SpacePixelsCli.execute(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), lookup);
        String text = out.toString(StandardCharsets.UTF_8).trim();
        JsonObject json = text.startsWith("{") ? JsonParser.parseString(text).getAsJsonObject() : null;
        return new Run(code, json, err.toString(StandardCharsets.UTF_8));
    }

    private Run run(String... args) {
        return run(code -> null, args);
    }

    /**
     * A one-frame session folder directly holding a prepared unsigned 16-bit FITS frame (96×96, 0.5″/px) with a
     * Gaussian star of FWHM 3 px at ({@code starX}, {@code starY}) on noisy sky, and its identity Gaia plate correction.
     */
    private static void writeStarSession(Path folder, Instant start, double centerRa, double centerDec,
                                         double starX, double starY, double peak) throws Exception {
        Files.createDirectories(folder);
        double sigma = 3.0 / 2.3548;
        short[][] pixels = new short[96][96];
        for (int y = 0; y < 96; y++) {
            for (int x = 0; x < 96; x++) {
                int noise = ((x * 37 + y * 101 + (x * y) % 13) % 21) - 10;
                double star = peak * Math.exp(-((x - starX) * (x - starX) + (y - starY) * (y - starY)) / (2 * sigma * sigma));
                pixels[y][x] = (short) (Math.round(10000 + noise + star) - 32768);
            }
        }
        try (Fits fits = new Fits()) {
            var hdu = Fits.makeHDU(pixels);
            var h = hdu.getHeader();
            h.addValue("BZERO", 32768.0, null);
            h.addValue("BSCALE", 1.0, null);
            h.addValue("DATE-OBS", start.toString().replace("Z", ""), null);
            h.addValue("EXPTIME", 50.0, null);
            h.addValue("FWHM", 3.0, null);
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
            h.addValue("SITELAT", -30.17, null);
            h.addValue("SITELONG", -70.81, null);
            h.addValue("SITEELEV", 2207.0, null);
            fits.addHDU(hdu);
            fits.write(folder.resolve("frame_000001.fit").toFile());
        }
        FitsFileInformation[] files;
        try (FitsImportService imp = new FitsImportService(folder.toFile(), null)) { files = imp.readHeaders(); }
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
        PlateSolutionCorrection.save(folder.toFile(), corr);
    }

    /** The corrected WCS of the session's frame, as the astrometric reduction applies it. */
    private static WcsCoordinateTransformer correctedWcs(Path session) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService imp = new FitsImportService(session.toFile(), null)) { files = imp.readHeaders(); }
        var header = WcsSolutionResolver.resolveUncorrected(null, files).getTransformer();
        return PlateSolutionCorrection.load(session.toFile()).apply(header, files[0].getFileName(),
                files[0].getSizeWidth(), files[0].getSizeHeight());
    }

    private static JsonObject workspaceJson(File root) throws Exception {
        return JsonParser.parseString(Files.readString(root.toPath().resolve(Workspace.FILE_NAME))).getAsJsonObject();
    }

    private File starWorkspace(String session, double starX, double starY, double peak) throws Exception {
        File root = temporary.newFolder("ws");
        writeStarSession(root.toPath().resolve(session), Instant.parse("2022-10-02T03:07:52Z"), 349.54611, -3.16405,
                starX, starY, peak);
        Workspace.create(root, "W84", "-30.17", "-70.81", "2207", null, null, code -> null);
        return root;
    }

    /**
     * init --site with a code resolves that code's own place: from the lookup for a foreign code, from a saved site
     * with the same code when offline, never from another observatory's coordinates; the user's settings are not
     * written and the user's own code keeps the user's coordinates.
     */
    @Test public void initSiteUsesTheCodesOwnPlaceAndNeverAnotherSites() throws Exception {
        String oldHome = System.getProperty("user.home");
        File home = temporary.newFolder("home");
        System.setProperty("user.home", home.getAbsolutePath());
        try {
            ApplicationSettings.loadDefault().save(appConfig("500", "37.9", "23.7", "120", true));
            File appFile = home.toPath().resolve("spacepixels_app.json").toFile();
            assertTrue(appFile.isFile());
            byte[] appBefore = Files.readAllBytes(appFile.toPath());

            var station = new SolarSystemClient.Station("W84", "Cerro Tololo-DECam", -70.8064, -30.1695802, 1000 * 2.21112);
            int[] lookups = {0};
            Workspace.StationLookup online = code -> { lookups[0]++; return "W84".equals(code) ? station : null; };
            File fresh = temporary.newFolder("ws_online");
            Run init = run(online, "init", fresh.getPath(), "--site", "W84");
            assertEquals(init.log + init.json, 0, init.exitCode);
            assertEquals(1, lookups[0]);
            JsonObject saved = workspaceJson(fresh);
            assertEquals("W84", saved.get("observatoryCode").getAsString());
            assertEquals("-30.1695802", saved.get("latitude").getAsString());
            assertEquals("-70.8064", saved.get("longitude").getAsString());
            assertEquals("2211.12", saved.get("altitude").getAsString());
            assertTrue("the user's application settings are never written", java.util.Arrays.equals(appBefore, Files.readAllBytes(appFile.toPath())));

            // Running init again with the same code keeps the workspace's place and does not look it up again.
            int[] repeated = {0};
            Run again = run(code -> { repeated[0]++; return station; }, "init", fresh.getPath(), "--site", "W84");
            assertEquals(0, again.exitCode);
            assertEquals(0, repeated[0]);
            assertEquals("-30.1695802", workspaceJson(fresh).get("latitude").getAsString());

            // Offline: a saved site of the user's settings with the same code stands in.
            File offline = temporary.newFolder("ws_offline");
            assertEquals(0, run(code -> null, "init", offline.getPath(), "--site", "w84").exitCode);
            JsonObject savedOffline = workspaceJson(offline);
            assertEquals("-30.16966", savedOffline.get("latitude").getAsString());
            assertEquals("-70.80653", savedOffline.get("longitude").getAsString());
            assertEquals("2200", savedOffline.get("altitude").getAsString());

            // Offline with no saved site of that code: no coordinates, never the user's own site's.
            ApplicationSettings.loadDefault().save(appConfig("500", "37.9", "23.7", "120", false));
            File unknown = temporary.newFolder("ws_unknown");
            assertEquals(0, run(code -> null, "init", unknown.getPath(), "--site", "W84").exitCode);
            JsonObject savedUnknown = workspaceJson(unknown);
            assertEquals("W84", savedUnknown.get("observatoryCode").getAsString());
            assertEquals("", savedUnknown.get("latitude").getAsString());
            assertEquals("", savedUnknown.get("longitude").getAsString());
            assertEquals("", savedUnknown.get("altitude").getAsString());

            // The user's own code keeps the user's own coordinates without any lookup.
            ApplicationSettings.loadDefault().save(appConfig("W84", "-30.16966", "-70.80653", "2200", false));
            int[] own = {0};
            File mine = temporary.newFolder("ws_own");
            assertEquals(0, run(code -> { own[0]++; return station; }, "init", mine.getPath(), "--site", "W84").exitCode);
            assertEquals(0, own[0]);
            assertEquals("-30.16966", workspaceJson(mine).get("latitude").getAsString());
            assertEquals("2200", workspaceJson(mine).get("altitude").getAsString());
        } finally {
            System.setProperty("user.home", oldHome);
        }
    }

    private static AppConfig appConfig(String code, String latitude, String longitude, String altitude, boolean withSavedW84) {
        AppConfig app = new AppConfig();
        app.observatoryCode = code;
        app.siteLat = latitude;
        app.siteLong = longitude;
        app.siteAltitude = altitude;
        ObservingSites.Site own = new ObservingSites.Site();
        own.name = ObservingSites.FIRST_SITE_NAME;
        own.observatoryCode = code;
        own.siteLat = latitude;
        own.siteLong = longitude;
        own.siteAltitude = altitude;
        app.observingSites = new ArrayList<>();
        app.observingSites.add(own);
        app.observingSite = own.name;
        if (withSavedW84) {
            ObservingSites.Site saved = new ObservingSites.Site();
            saved.name = "DECam";
            saved.observatoryCode = "W84";
            saved.siteLat = "-30.16966";
            saved.siteLong = "-70.80653";
            saved.siteAltitude = "2200";
            app.observingSites.add(saved);
        }
        return app;
    }

    /** object --measure records a clear centroid at a given sky position, replaces an earlier measure there, and refuses unclear or misplaced positions. */
    @Test public void measureAtSkyPositionRecordsClearCentroidAndRefusesUnclear() throws Exception {
        double starX = 60.3, starY = 35.7;
        File root = starWorkspace("night", starX, starY, 9000);
        assertEquals(0, run("object", "A01", "other/detections_1#T1", "--workspace", root.getPath()).exitCode);
        Path session = root.toPath().resolve("night");
        var wcs = correctedWcs(session);
        var star = wcs.pixelToSky(starX, starY);
        String spec = String.format(Locale.ROOT, "night@%.8f,%.8f", star.getRaDegrees(), star.getDecDegrees());

        Run measured = run("object", "A01", "--measure", spec, "--workspace", root.getPath());
        assertEquals(measured.log + measured.json, 0, measured.exitCode);
        assertTrue(measured.json.get("changed").getAsBoolean());
        assertEquals(1, measured.json.getAsJsonArray("places").size());
        JsonObject placeJson = measured.json.getAsJsonArray("places").get(0).getAsJsonObject();
        assertEquals("measured", placeJson.get("source").getAsString());
        assertEquals("measure", placeJson.get("from").getAsString());
        assertEquals("night", placeJson.get("session").getAsString());
        assertEquals("frame_000001.fit", placeJson.get("frame").getAsString());
        assertTrue(placeJson.get("centroid").getAsBoolean());
        assertTrue("clear S/N, at least 5: " + placeJson, placeJson.get("snr").getAsDouble() >= 5);
        assertEquals(1, measured.json.getAsJsonArray("visits").size());
        JsonObject visit = measured.json.getAsJsonArray("visits").get(0).getAsJsonObject();
        assertEquals("found", visit.get("verdict").getAsString());
        assertEquals("measured", visit.get("source").getAsString());
        assertEquals(1, visit.get("clearSubStacks").getAsInt());

        Workspace workspace = Workspace.find(root);
        var object = LinkedObjects.read(workspace, "A01");
        assertEquals(1, object.places.size());
        assertEquals(1, object.visits.size());
        double offset = SkyMath.separationArcsec(object.places.getFirst().raDegrees, object.places.getFirst().decDegrees,
                star.getRaDegrees(), star.getDecDegrees());
        assertTrue("measured sky position matches the star within 0.05″: " + offset, offset < 0.05);

        // Measuring the same session again replaces its measured place and visit instead of adding another.
        Run again = run("object", "A01", "--measure", spec, "--workspace", root.getPath());
        assertEquals(again.log + again.json, 0, again.exitCode);
        assertEquals(1, again.json.getAsJsonArray("places").size());
        assertEquals(1, again.json.getAsJsonArray("visits").size());

        // A position away from the star has no clear centroid: refused, and the object keeps its place.
        var elsewhere = wcs.pixelToSky(20.0, 35.0);
        Run unclear = run("object", "A01", "--measure", String.format(Locale.ROOT, "night@%.8f,%.8f",
                elsewhere.getRaDegrees(), elsewhere.getDecDegrees()), "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, unclear.exitCode);
        assertTrue(unclear.json.toString(), unclear.json.get("problem").getAsString().contains("no clear centroid"));
        assertEquals(1, LinkedObjects.read(workspace, "A01").places.size());

        Run badSpec = run("object", "A01", "--measure", "night@abc,12", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, badSpec.exitCode);
        assertTrue(badSpec.json.get("problem").getAsString().contains("--measure is <session>@<ra>,<dec>"));
        Run offFrame = run("object", "A01", "--measure", "night@350.54611,-3.16405", "--workspace", root.getPath());
        assertEquals(CliException.INVALID_INPUT, offFrame.exitCode);
        assertTrue(offFrame.json.get("problem").getAsString().contains("does not lie on"));
    }

    /** A clear click on a --no-search panel is a confirmed find only when the panel is marked Real and the centroid reaches S/N 5. */
    @Test public void noSearchClickedPlaceCountsAsFoundOnlyWhenPanelRealAndCentroidClear() throws Exception {
        double starX = 60.3, starY = 35.7;
        File root = starWorkspace("night", starX, starY, 9000);
        assertEquals(0, run("object", "A01", "other/detections_1#T1", "--workspace", root.getPath()).exitCode);

        String key = "other/detections_1#T1";
        var board = new Board();
        board.title = "no search";
        var panel = new Board.Panel();
        panel.id = "P";
        panel.objects = List.of(key);
        panel.blink = new Board.Blink();
        panel.blink.size = 64;
        panel.blink.cutouts = new ArrayList<>();
        var cutout = new Board.Cutout();
        cutout.session = "night";
        cutout.frame = "frame_000001.fit";
        cutout.x = starX; cutout.y = starY;
        cutout.position = Board.PREDICTED;
        panel.blink.cutouts.add(cutout);
        panel.sessions = new ArrayList<>();
        var sessionResult = new Board.SessionResult();
        sessionResult.session = "night";
        sessionResult.result = Board.NOT_SEARCHED;
        panel.sessions.add(sessionResult);
        board.panels.add(panel);
        File boardFile = new File(root, "boards/noSearch" + Board.SUFFIX);
        assertTrue(boardFile.getParentFile().mkdirs());
        board.write(boardFile);

        var review = new BoardReview();
        var click = new BoardReview.Position();
        click.cutout = 1; click.session = "night"; click.frame = "frame_000001.fit"; click.x = starX; click.y = starY;
        click.centroid = true; click.snr = 6.0;
        review.setPosition(panel, 1, click);
        review.write(Board.reviewFile(boardFile));

        Run unmarked = run("object", "A01", "--board", "noSearch", "--panel", "P", "--workspace", root.getPath());
        assertEquals(unmarked.log + unmarked.json, 0, unmarked.exitCode);
        assertEquals(1, unmarked.json.getAsJsonArray("places").size());
        JsonObject visit = unmarked.json.getAsJsonArray("visits").get(0).getAsJsonObject();
        assertEquals("not searched", visit.get("verdict").getAsString());
        assertFalse(visit.get("exportable").getAsBoolean());
        assertTrue(visit.get("notExportedBecause").getAsString().contains("not found clearly"));

        review.set(panel, BoardReview.REAL, null);
        review.write(Board.reviewFile(boardFile));
        Run confirmed = run("object", "A01", "--board", "noSearch", "--panel", "P", "--workspace", root.getPath());
        assertEquals(confirmed.log + confirmed.json, 0, confirmed.exitCode);
        JsonObject confirmedVisit = confirmed.json.getAsJsonArray("visits").get(0).getAsJsonObject();
        assertEquals("found", confirmedVisit.get("verdict").getAsString());
        JsonObject place = confirmed.json.getAsJsonArray("places").get(0).getAsJsonObject();
        assertEquals("clicked", place.get("source").getAsString());

        click.snr = 4.0;
        review.setPosition(panel, 1, click);
        review.write(Board.reviewFile(boardFile));
        Run faint = run("object", "A01", "--board", "noSearch", "--panel", "P", "--workspace", root.getPath());
        assertEquals(faint.log + faint.json, 0, faint.exitCode);
        JsonObject faintVisit = faint.json.getAsJsonArray("visits").get(0).getAsJsonObject();
        assertEquals("not searched", faintVisit.get("verdict").getAsString());
    }

    /** recover --save keeps a clearly found recovery in the object file, replacing earlier recover-saved places there. */
    @Test public void recoverSavePersistsFoundVisitAndReplacesEarlierOnes() throws Exception {
        File root = starWorkspace("night", 60.3, 35.7, 9000);
        assertEquals(0, run("object", "A01", "other/detections_1#T1", "--workspace", root.getPath()).exitCode);
        Workspace workspace = Workspace.find(root);
        PrintStream log = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

        List<String> why = new ArrayList<>();
        var first = LinkedObjects.place(workspace, root, "night", "frame_000001.fit", false, 60.3, 35.7, true,
                12.0, 3.0, 12.0, 0, why);
        assertNotNull(why.toString(), first);
        var path = List.of(new Board.StackFrame("frame_000001.fit", 60.3, 35.7));
        assertEquals(1, LinkedObjects.saveRecovery(workspace, "A01", "night", List.of(first), path, log));

        var object = LinkedObjects.read(workspace, "A01");
        assertEquals(1, object.places.size());
        assertEquals(1, object.visits.size());
        var place = object.places.getFirst();
        assertEquals("recovered", place.source);
        assertEquals("recover", place.from);
        assertEquals("night", place.session);
        assertTrue(place.centroid);
        var visit = object.visits.getFirst();
        assertEquals("found", visit.verdict);
        assertEquals("recovered", visit.source);
        assertEquals("recover", visit.from);
        assertEquals(1, visit.clearSubStacks);
        assertFalse("the known objects have not been checked yet", visit.knownObjectsChecked);
        assertNotNull("the visit carries a sky position for identify --object", visit.skyPlace());
        assertNotNull(visit.timeMillis);

        // Saving the same session again replaces its recover-saved place and visit.
        var second = LinkedObjects.place(workspace, root, "night", "frame_000001.fit", false, 61.0, 36.0, true,
                11.0, 3.0, 11.0, 0, why);
        assertNotNull(why.toString(), second);
        assertEquals(1, LinkedObjects.saveRecovery(workspace, "A01", "night", List.of(second), path, log));
        object = LinkedObjects.read(workspace, "A01");
        assertEquals(1, object.places.size());
        assertEquals(1, object.visits.size());
        assertEquals(61.0, object.places.getFirst().x, 1e-9);

        // No clear sub-stack: the search's whole-pixel place is kept for the orbit, with zero clear sub-stacks.
        assertEquals(1, LinkedObjects.saveRecovery(workspace, "A01", "night", List.of(), path, log));
        object = LinkedObjects.read(workspace, "A01");
        assertEquals(1, object.places.size());
        assertFalse(object.places.getFirst().centroid);
        assertEquals(0, object.visits.getFirst().clearSubStacks);

        Run missingObject = run("recover", "other/detections_1#T1", "--session", "night", "--save", "--workspace", root.getPath());
        assertEquals(CliException.NEEDS_OPTION, missingObject.exitCode);
        assertTrue(missingObject.json.get("problem").getAsString().contains("--object"));
    }
}
