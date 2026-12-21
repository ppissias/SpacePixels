package eu.startales.spacepixels.mpc;

import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.Assert.*;

/**
 * A recovered night kept as a report: read back like a detection report, its places reduced to observations, and the
 * export rule (two clear sub-stacks and the known objects checked) applied when the nights are exported.
 */
public class RecoveryReportTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private record Found(File session, FitsFileInformation[] files, TargetedSearch.SessionPath path, TargetedSearch.Result result) { }

    private Found found() throws Exception {
        var solution = TargetedSearchTest.solution(0.0066);
        File session = temporary.newFolder("session");
        TargetedSearchTest.writeSession(session, solution, TargetedSearchTest.EPOCH.plus(Duration.ofDays(3)), 12,
                Duration.ofMinutes(5), 25, solution.recoverySamples().getLast());
        checkedAgainstGaia(session);
        var path = TargetedSearch.path(solution, session, "37.9", "23.7", "120", TargetedSearchTest.SITE);
        var result = TargetedSearch.search(path, solution, null, 0.22);
        assertEquals(TargetedSearch.FOUND, result.verdict());
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(session, null)) { files = importer.readHeaders(); }
        return new Found(session, files, path, result);
    }

    /** A zero plate correction, as when the session's plate solution was checked against Gaia and needed none. */
    private static void checkedAgainstGaia(File session) throws Exception {
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(session, null)) { files = importer.readHeaders(); }
        var transformer = eu.startales.spacepixels.fits.WcsSolutionResolver.resolveUncorrected(null, files).getTransformer();
        var global = new eu.startales.spacepixels.platesolve.PlateSolutionCorrection.Polynomial();
        global.order = 0;
        global.cx = files[0].getSizeWidth() / 2.0;
        global.cy = files[0].getSizeHeight() / 2.0;
        global.scale = files[0].getSizeWidth() / 2.0;
        global.ax = new double[]{0};
        global.ay = new double[]{0};
        var correction = new eu.startales.spacepixels.platesolve.PlateSolutionCorrection();
        correction.enabled = false;
        correction.solutionKey = transformer.solutionKey();
        correction.width = files[0].getSizeWidth();
        correction.height = files[0].getSizeHeight();
        correction.global = global;
        correction.beforeMedianPx = 0.1;
        correction.afterMedianPx = 0.1;
        eu.startales.spacepixels.platesolve.PlateSolutionCorrection.save(session, correction);
    }

    private static List<RecoveryReport.SubStack> subStacks(TargetedSearch.Result r, FitsFileInformation[] files, double... snr) {
        var list = new java.util.ArrayList<RecoveryReport.SubStack>();
        for (int k = 0; k < snr.length; k++) {
            int i = (2 * k + 1) * r.framesOnPath() / (2 * snr.length);
            double[] at = r.at(i);
            list.add(new RecoveryReport.SubStack(files[i].getFileName(), at[0], at[1], true, snr[k], 3.0));
        }
        return list;
    }

    /** Two clear sub-stacks become the track's places; the night reads back and reduces like a detection report. */
    @Test public void readsBackLikeADetectionReport() throws Exception {
        var f = found();
        File folder = RecoveryReport.write(f.session(), f.path(), "T7 of the first night", f.result(),
                subStacks(f.result(), f.files(), 7, 6, 3), Instant.parse("2026-04-12T01:02:03Z"));
        assertEquals("recovery_20260412_010203", folder.getName());
        var report = ReportedObjects.load(folder);
        assertEquals(12, report.frames().size());
        assertEquals(1, report.objects().size());
        var object = report.objects().getFirst();
        assertEquals(RecoveryReport.OBJECT_ID, object.id());
        assertTrue(object.measured());
        assertEquals("the two clear sub-stacks", 2, object.positions().size());

        var night = NightLinks.open(folder, "37.9", "23.7", "120");
        assertNotNull("reduction: " + night.reduction().problem(), night.reduction().reduction());
        assertFalse(night.lacksMeasurements(object));
        assertEquals(2, night.observations(object).size());

        var info = RecoveryReport.load(folder);
        assertEquals(2, info.clearSubStacks());
        assertTrue(info.exportBlock(), info.exportBlock().contains("known objects"));
        assertNull("a detection report has no recovery", RecoveryReport.load(temporary.newFolder("detections_x")));
        assertEquals("not linked yet: no names", List.of(), RecoveryReport.linkedNames(folder));
    }

    /** With fewer than two clear sub-stacks the whole stack's place is kept: it refines the orbit but is not exported. */
    @Test public void aWholeStackFindIsKeptButNotExported() throws Exception {
        var f = found();
        File folder = RecoveryReport.write(f.session(), f.path(), "T7", f.result(), subStacks(f.result(), f.files(), 6, 4, 3), Instant.now());
        var object = ReportedObjects.load(folder).objects().getFirst();
        assertEquals(1, object.positions().size());
        assertEquals(f.result().centre().number(), object.positions().getFirst().frameNumber());
        assertTrue(RecoveryReport.exportBlock(folder).contains("only in the whole stack"));
    }

    /** The export leaves out a recovered night that does not meet the rule, and takes it once it does. */
    @Test public void theExportFollowsTheRule() throws Exception {
        var f = found();
        File blocked = RecoveryReport.write(f.session(), f.path(), "T7", f.result(), subStacks(f.result(), f.files(), 7, 6, 3),
                Instant.parse("2026-04-12T01:00:00Z"));
        File checked = RecoveryReport.write(f.session(), f.path(), "T7", f.result(), subStacks(f.result(), f.files(), 7, 6, 3),
                Instant.parse("2026-04-12T02:00:00Z"));
        File data = new File(checked, "report-data.json");
        var json = JsonParser.parseString(Files.readString(data.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
        json.getAsJsonObject("recovery").addProperty("knownObjectsChecked", true);
        Files.writeString(data.toPath(), json.toString(), StandardCharsets.UTF_8);
        assertNull(RecoveryReport.exportBlock(checked));

        var nightBlocked = night(blocked);
        var nightChecked = night(checked);
        var alone = LinkedExport.tracklet("T1", nightBlocked, nightBlocked.chosen(), List.of(), false);
        assertNull(alone.tracklet());
        assertTrue(alone.problems().toString(), alone.problems().getFirst().contains("known objects"));

        var together = LinkedExport.tracklet("T1", nightChecked, nightChecked.chosen(), List.of(nightBlocked), false);
        assertNotNull(together.tracklet());
        assertEquals("only the exportable night's places", 2, together.tracklet().observations().size());
        assertTrue(together.notes().toString(), together.notes().stream().anyMatch(n -> n.contains("is left out")));
    }

    /**
     * The known objects near the find are recorded once the services answer: none moving alike lets the night be
     * exported; one within 1′ moving as the find does blocks it.
     */
    @Test public void theKnownObjectsNearTheFindDecideTheExport() throws Exception {
        var f = found();
        File folder = RecoveryReport.write(f.session(), f.path(), "T7", f.result(), subStacks(f.result(), f.files(), 7, 6, 3), Instant.now());
        var observer = new eu.startales.spacepixels.solarsystem.SolarSystemQuery.Observer("500", null, "test");
        var check = RecoveryReport.knownCheck(folder, observer);
        var p = check.place();
        assertTrue(Double.isFinite(p.ra()) && Double.isFinite(p.raRateArcsecPerHour()));
        assertTrue("the find moves", Math.hypot(p.raRateArcsecPerHour(), p.decRateArcsecPerHour()) > 1);

        try {
            RecoveryReport.recordKnown(folder, check, new eu.startales.spacepixels.solarsystem.SolarSystemObjects(), List.of(), Instant.now());
            fail("an unanswered question records nothing");
        } catch (java.io.IOException expected) {
            assertFalse(RecoveryReport.load(folder).knownObjectsChecked());
        }

        // A known object 2′ away, and one 20″ away moving the other way: neither is the find.
        var fetched = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
        fetched.source = "test";
        fetched.bodies.add(body("(1) Far", check, 120, 0, 1));
        fetched.bodies.add(body("(2) Crossing", check, 20, 0, -1));
        var info = RecoveryReport.recordKnown(folder, check, fetched, List.of(), Instant.now());
        assertTrue(info.knownObjectsChecked());
        assertNull(info.exportBlock(), info.exportBlock());
        assertTrue(RecoveryReport.knownWords(info).startsWith("No other known object"));

        // One 30″ away moving as the find does may be the find.
        fetched.bodies.add(body("(3) Alike", check, 30, 0, 1));
        info = RecoveryReport.recordKnown(folder, check, fetched, List.of(), Instant.now());
        assertNotNull(info.exportBlock());
        assertTrue(info.exportBlock(), info.exportBlock().contains("(3) Alike, 30″"));

        // Unless it is the object itself, as identified: then it confirms the find.
        info = RecoveryReport.recordKnown(folder, check, fetched, List.of("3 Alike"), Instant.now());
        assertNull(info.exportBlock(), info.exportBlock());
        assertEquals(List.of("(3) Alike, 30″"), info.itself());
        assertTrue(RecoveryReport.knownWords(info), RecoveryReport.knownWords(info).startsWith("The find is where (3) Alike"));
        assertTrue(RecoveryReport.sameName("(2022 QJ95)", "2022 QJ95"));
        assertTrue(RecoveryReport.sameName("194 Prokne (A879 FA)", "194 Prokne"));
        assertFalse(RecoveryReport.sameName("(1) Ceres", "(2) Pallas"));
    }

    /**
     * The ITF check is kept with the find: none is a warning, a matching tracklet of that night keeps the night out of
     * the export, and it survives a later known-object check.
     */
    @Test public void theItfCheckIsKeptWithTheFind() throws Exception {
        var f = found();
        File folder = RecoveryReport.write(f.session(), f.path(), "T7", f.result(), subStacks(f.result(), f.files(), 7, 6, 3), Instant.now());
        var observer = new eu.startales.spacepixels.solarsystem.SolarSystemQuery.Observer("500", null, "test");
        var check = RecoveryReport.knownCheck(folder, observer);
        var none = new eu.startales.spacepixels.solarsystem.SolarSystemObjects();
        none.source = "test";
        var info = RecoveryReport.recordKnown(folder, check, none, List.of(), Instant.now());
        assertNull(info.itf());
        assertNull("not checked: exported with a warning", info.exportBlock());
        assertTrue(ItfPlaceCheck.words(info.itf()).contains("has not been checked"));
        var night = night(folder);
        assertTrue(LinkedExport.goesAsNew(night, List.of()));
        var warnings = LinkedExport.checkWarnings("T7 on 11 Apr", night, new java.util.HashMap<>());
        assertEquals(1, warnings.size());
        assertTrue(warnings.toString(), warnings.getFirst().startsWith("T7 on 11 Apr: the find has not been checked"));

        var p = check.place();
        Instant at = Instant.ofEpochMilli(check.timeMillis());
        var empty = eu.startales.spacepixels.testsupport.ItfFixture.archive(temporary.newFile("none.gz").toPath());
        info = RecoveryReport.checkItf(folder, empty, Instant.parse("2026-04-20T00:00:00Z"), null);
        assertEquals("2026-04-20T00:00:00Z", info.itf().checkedUtc);
        assertNull(info.exportBlock());
        assertEquals(List.of(), LinkedExport.checkWarnings("T7", night, new java.util.HashMap<>()));

        var one = eu.startales.spacepixels.testsupport.ItfFixture.archive(temporary.newFile("one.gz").toPath(),
                eu.startales.spacepixels.testsupport.ItfFixture.tracklet("Trk0003", at, p.ra(), p.dec(), p.raRateArcsecPerHour(), p.decRateArcsecPerHour()));
        RecoveryReport.checkItf(folder, one, Instant.now(), null);
        info = RecoveryReport.recordKnown(folder, check, none, List.of(), Instant.now());
        assertTrue(info.exportBlock(), info.exportBlock().contains("W84 Trk0003"));
        assertTrue(ItfPlaceCheck.shortWords(info.itf()), ItfPlaceCheck.shortWords(info.itf()).startsWith("Match: W84 Trk0003 (ITF "));
    }

    /** A known object {@code eastArcsec} east of the find at its time, moving at {@code direction} times the find's rates. */
    private static eu.startales.spacepixels.solarsystem.SolarSystemObjects.Body body(String name, RecoveryReport.KnownCheck check,
                                                                                    double eastArcsec, double northArcsec, double direction) {
        var b = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Body();
        b.name = name;
        var p = check.place();
        double cos = Math.cos(Math.toRadians(p.dec()));
        for (int h = -2; h <= 2; h++) {
            var s = new eu.startales.spacepixels.solarsystem.SolarSystemObjects.Sample();
            s.timeMillis = check.timeMillis() + h * 3_600_000L;
            s.ra = p.ra() + (eastArcsec + direction * p.raRateArcsecPerHour() * h) / 3600 / cos;
            s.dec = p.dec() + (northArcsec + direction * p.decRateArcsecPerHour() * h) / 3600;
            s.magnitude = 20.0;
            b.samples.add(s);
        }
        return b;
    }

    private static LinkedExport.Night night(File folder) throws Exception {
        var night = NightLinks.open(folder, "37.9", "23.7", "120");
        var object = night.report().objects().getFirst();
        var observations = night.observations(object);
        return new LinkedExport.Night(night, object, observations, observations, null);
    }
}
