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

    private record Found(File session, FitsFileInformation[] files, TargetedSearch.Result result) { }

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
        return new Found(session, files, result);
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
        File folder = RecoveryReport.write(f.session(), f.files(), "T7 of the first night", f.result(),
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
    }

    /** With fewer than two clear sub-stacks the whole stack's place is kept: it refines the orbit but is not exported. */
    @Test public void aWholeStackFindIsKeptButNotExported() throws Exception {
        var f = found();
        File folder = RecoveryReport.write(f.session(), f.files(), "T7", f.result(), subStacks(f.result(), f.files(), 6, 4, 3), Instant.now());
        var object = ReportedObjects.load(folder).objects().getFirst();
        assertEquals(1, object.positions().size());
        assertEquals(f.result().centre().number(), object.positions().getFirst().frameNumber());
        assertTrue(RecoveryReport.exportBlock(folder).contains("only in the whole stack"));
    }

    /** The export leaves out a recovered night that does not meet the rule, and takes it once it does. */
    @Test public void theExportFollowsTheRule() throws Exception {
        var f = found();
        File blocked = RecoveryReport.write(f.session(), f.files(), "T7", f.result(), subStacks(f.result(), f.files(), 7, 6, 3),
                Instant.parse("2026-04-12T01:00:00Z"));
        File checked = RecoveryReport.write(f.session(), f.files(), "T7", f.result(), subStacks(f.result(), f.files(), 7, 6, 3),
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

    private static LinkedExport.Night night(File folder) throws Exception {
        var night = NightLinks.open(folder, "37.9", "23.7", "120");
        var object = night.report().objects().getFirst();
        var observations = night.observations(object);
        return new LinkedExport.Night(night, object, observations, observations, null);
    }
}
