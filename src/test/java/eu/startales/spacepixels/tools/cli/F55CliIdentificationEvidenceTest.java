package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.mpc.IdentificationChecks;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.ReportedObjects;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import nom.tam.fits.Fits;
import nom.tam.fits.HeaderCard;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies that CLI {@code identify} and {@code itf} persist the same structured F55 evidence into
 * {@code identification_checks.json} that Asteroids &amp; Comets restores offline on reopen.
 */
public class F55CliIdentificationEvidenceTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** CLI {@code identify} and {@code itf} save complete structured results and compatible query inputs. */
    @Test
    public void cliIdentifyAndItfPersistStructuredResultsForGuiRestore() throws Exception {
        File fakeHome = temporary.newFolder("home_f55");
        String oldHome = System.getProperty("user.home");
        System.setProperty("user.home", fakeHome.getAbsolutePath());
        try {
            AppConfig cfg = new AppConfig();
            cfg.observatoryCode = "W84";
            ApplicationSettings.loadDefault().save(cfg);

            File root = temporary.newFolder("ws_f55");
            Path sessionDir = root.toPath().resolve("2026-04-08_field");
            Files.createDirectories(sessionDir);
            Instant t0 = Instant.parse("2026-04-08T01:00:00Z");
            writeFrames(sessionDir, t0);
            FitsFileInformation[] files;
            try (FitsImportService imp = new FitsImportService(sessionDir.toFile(), null)) {
                files = imp.readHeaders();
            }
            WcsCoordinateTransformer header = WcsSolutionResolver.resolveUncorrected(null, files).getTransformer();
            PlateSolutionCorrection corr = writeCorrection(sessionDir.toFile(), header);
            File reportFolder = writeReport(sessionDir.toFile(), files);

            Workspace workspace = Workspace.create(root, "W84", "-30.17", "-70.81", "2207", null, 3);
            WorkspaceSession session = workspace.sessions(List.of("2026-04-08_field")).getFirst();
            PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

            // 1) Run CLI identify offline with a known body near unidentified T2 (already-Known T1 is skipped).
            SolarSystemObjects fetched = new SolarSystemObjects();
            fetched.magnitudeLimit = Double.NaN;
            fetched.source = "JPL Horizons API 1.2";
            fetched.bodies = List.of(syntheticBody(header, t0.toEpochMilli(), "2026 XY1", 40, 50, 0.25, 0.0));
            Map<String, Object> idOut = ObjectSteps.identify(session, workspace, reportFolder.getName(),
                    (query, around, radius, saved, progress) -> fetched, quiet);
            assertEquals("identified", idOut.get("status"));

            // 2) Run CLI itf against a tiny synthetic gzipped ITF archive containing a same-night tracklet matching T2.
            Path itfArchive = temporary.newFile("itf.txt.gz").toPath();
            writeSyntheticItf(itfArchive, header, t0.toEpochMilli(), 40, 50, 0.25, 0.0);
            Map<String, Object> itfOut = ObjectSteps.itfFromArchive(workspace, List.of(session), reportFolder.getName(), itfArchive, quiet);
            assertEquals(2, itfOut.get("objectsChecked"));

            // 3) Verify identification_checks.json holds both structured results with compatible CheckInputs.
            var checks = IdentificationChecks.load(reportFolder);
            assertEquals(IdentificationChecks.CURRENT_SCHEMA_VERSION, checks.schemaVersion);

            var idRes = checks.identifyResult();
            assertNotNull("CLI identify wrote structured result", idRes);
            assertTrue(idRes.isComplete());
            assertEquals("identify", idRes.by);
            assertEquals(List.of("T2"), idRes.checkedObjects);
            assertFalse("already-Known T1 not in identify checkedObjects", idRes.covers("T1"));
            assertEquals("2026 XY1", idRes.toNearbyMap().get("T2").getFirst().name());
            assertNull(idRes.toNearbyMap().get("T1"));

            var report = ReportedObjects.load(reportFolder);
            var expectedIdInputs = IdentificationChecks.CheckInputs.forIdentify(
                    report, header, corr, files, SolarSystemQuery.observer(files, workspace.config()),
                    idRes.inputs.epochMillis);
            assertEquals(List.of(), idRes.inputs.incompatibilities(expectedIdInputs));

            var itfRes = checks.itfResult();
            assertNotNull("CLI itf wrote structured result", itfRes);
            assertTrue(itfRes.isComplete());
            assertEquals("itf", itfRes.by);
            assertTrue(itfRes.covers("T1"));
            assertTrue(itfRes.covers("T2"));
            var restoredItf = itfRes.toSearchResult();
            var t2Itf = restoredItf.byFinding().get("T2");
            assertNotNull(t2Itf);
            assertTrue("same-night ITF match persisted", t2Itf.hasSameNight());
            var trk = t2Itf.sameNight().getFirst().tracklet();
            assertEquals("W84 CLITRK1", trk.label());
            assertEquals("retained ITF observations available for GUI trial orbit", 2, trk.observations().size());
            assertEquals(List.of(), itfRes.inputs.incompatibilities(
                    IdentificationChecks.CheckInputs.forItf(report, header, corr, files)));
        } finally {
            if (oldHome != null) System.setProperty("user.home", oldHome);
        }
    }

    private static void writeFrames(Path dir, Instant start) throws Exception {
        for (int i = 0; i < 4; i++) {
            File file = dir.resolve(String.format(Locale.US, "frame_%04d.fit", i + 1)).toFile();
            try (Fits fits = new Fits()) {
                var hdu = Fits.makeHDU(new short[96][96]);
                var h = hdu.getHeader();
                h.addValue("BZERO", 32768.0, null);
                h.addValue("BSCALE", 1.0, null);
                h.addLine(new HeaderCard("DATE-OBS", start.plusSeconds(i * 300L).toString().replace("Z", ""), ""));
                h.addLine(new HeaderCard("EXPTIME", 60.0, ""));
                h.addLine(new HeaderCard("CTYPE1", "RA---TAN", ""));
                h.addLine(new HeaderCard("CTYPE2", "DEC--TAN", ""));
                h.addLine(new HeaderCard("CRPIX1", 48.0, ""));
                h.addLine(new HeaderCard("CRPIX2", 48.0, ""));
                h.addLine(new HeaderCard("CRVAL1", 180.0, ""));
                h.addLine(new HeaderCard("CRVAL2", 10.0, ""));
                h.addLine(new HeaderCard("CD1_1", -0.0002777778, ""));
                h.addLine(new HeaderCard("CD1_2", 0.0, ""));
                h.addLine(new HeaderCard("CD2_1", 0.0, ""));
                h.addLine(new HeaderCard("CD2_2", 0.0002777778, ""));
                fits.addHDU(hdu);
                fits.write(file);
            }
        }
    }

    private static PlateSolutionCorrection writeCorrection(File dir, WcsCoordinateTransformer header) throws Exception {
        var global = new PlateSolutionCorrection.Polynomial();
        global.order = 0;
        global.cx = 48;
        global.cy = 48;
        global.scale = 48;
        global.ax = new double[]{0};
        global.ay = new double[]{0};
        var corr = new PlateSolutionCorrection();
        corr.enabled = true;
        corr.fittedAtUtc = "2026-04-08T02:00:00Z";
        corr.setGaiaRelease(GaiaRelease.DR3);
        corr.solutionKey = header.solutionKey();
        corr.width = 96;
        corr.height = 96;
        corr.global = global;
        PlateSolutionCorrection.save(dir, corr);
        return corr;
    }

    private static File writeReport(File sessionDir, FitsFileInformation[] files) throws Exception {
        File folder = new File(sessionDir, "detections_20260408_020000");
        assertTrue(folder.mkdirs());
        StringBuilder frames = new StringBuilder();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) frames.append(',');
            frames.append(String.format(Locale.US,
                    "{\"fileName\":\"%s\",\"width\":96,\"height\":96,\"timestampMillis\":%d,\"exposureMillis\":%d}",
                    files[i].getFileName(), files[i].getObservationTimestamp(), files[i].getExposureDurationMillis()));
        }
        StringBuilder t1Pos = new StringBuilder(), t2Pos = new StringBuilder();
        for (int i = 0; i < files.length; i++) {
            if (i > 0) { t1Pos.append(','); t2Pos.append(','); }
            double minutes = i * 5.0;
            t1Pos.append(String.format(Locale.US, "{\"frameNumber\":%d,\"x\":%.3f,\"y\":25.0,\"fwhm\":2.5,\"snr\":20.0}", i + 1, 20.0 + 0.3 * minutes));
            t2Pos.append(String.format(Locale.US, "{\"frameNumber\":%d,\"x\":%.3f,\"y\":50.0,\"fwhm\":2.5,\"snr\":15.0}", i + 1, 40.0 + 0.25 * minutes));
        }
        String json = """
                {
                  "inputFrames": [%s],
                  "findings": [
                    {"id":"T1","kind":"track","positions":[%s]},
                    {"id":"T2","kind":"track","positions":[%s]}
                  ],
                  "knownSolarSystem": {
                    "bodies": [],
                    "identifications": [
                      {"id":"T1","status":"known","names":["(1) Ceres"],"note":"known"},
                      {"id":"T2","status":"no-known-match","names":[],"note":"none"}
                    ]
                  }
                }
                """.formatted(frames, t1Pos, t2Pos);
        Files.writeString(new File(folder, "report-data.json").toPath(), json, StandardCharsets.UTF_8);
        return folder;
    }

    private static SolarSystemObjects.Body syntheticBody(WcsCoordinateTransformer wcs, long startMs, String name,
                                                         double x0, double y0, double vxPerMin, double vyPerMin) {
        var b = new SolarSystemObjects.Body();
        b.name = name;
        for (int m = -60; m <= 60; m++) {
            var sky = wcs.pixelToSky(x0 + vxPerMin * m, y0 + vyPerMin * m);
            var s = new SolarSystemObjects.Sample();
            s.timeMillis = startMs + 30_000L + m * 60_000L;
            s.ra = sky.getRaDegrees();
            s.dec = sky.getDecDegrees();
            s.magnitude = 21.5;
            b.samples.add(s);
        }
        return b;
    }

    private static void writeSyntheticItf(Path gzipFile, WcsCoordinateTransformer wcs, long startMs,
                                          double x0, double y0, double vxPerMin, double vyPerMin) throws Exception {
        try (var out = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(gzipFile)), StandardCharsets.UTF_8)) {
            for (int m : new int[]{0, 15}) {
                long epoch = startMs + 30_000L + m * 60_000L;
                var sky = wcs.pixelToSky(x0 + vxPerMin * m, y0 + vyPerMin * m);
                out.write(mpc80Line("CLITRK1", epoch, sky.getRaDegrees(), sky.getDecDegrees(), "21.5 V", "W84"));
                out.write('\n');
            }
        }
    }

    private static String mpc80Line(String trkSub, long epochMillis, double raDeg, double decDeg, String mag, String obsCode) {
        ZonedDateTime dt = Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC);
        double dayFrac = dt.getDayOfMonth() + (dt.getHour() * 3600.0 + dt.getMinute() * 60.0 + dt.getSecond()) / 86400.0;
        double raHours = ((raDeg % 360.0) + 360.0) % 360.0 / 15.0;
        int rh = (int) raHours;
        double rmFull = (raHours - rh) * 60.0;
        int rm = (int) rmFull;
        double rs = (rmFull - rm) * 60.0;
        char sign = decDeg < 0 ? '-' : '+';
        double absDec = Math.abs(decDeg);
        int dd = (int) absDec;
        double dmFull = (absDec - dd) * 60.0;
        int dm = (int) dmFull;
        double ds = (dmFull - dm) * 60.0;
        String date = String.format(Locale.US, "%4d %02d %08.5f", dt.getYear(), dt.getMonthValue(), dayFrac);
        String ra = String.format(Locale.US, "%02d %02d %05.2f", rh, rm, rs);
        String dec = String.format(Locale.US, "%c%02d %02d %04.1f", sign, dd, dm, ds);
        String line = String.format(Locale.US, "     %-7s  C%s %s %s          %-6s      %3s",
                trkSub, date, ra, dec, mag, obsCode);
        return line.length() >= 80 ? line.substring(0, 80) : String.format(Locale.US, "%-80s", line);
    }
}
