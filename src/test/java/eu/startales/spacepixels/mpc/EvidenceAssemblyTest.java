package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import org.junit.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * Tests {@link EvidenceAssembly} provenance extraction: per-position S/N, source-frame matching by saved mid-exposure
 * times and kept path frame numbers (never saved cut-out indices), and FITS {@code SPORIGIN}/{@code DATE-OBS} naming.
 */
public class EvidenceAssemblyTest {
    private static final long START = Instant.parse("2024-11-01T00:00:00Z").toEpochMilli();

    /** A sub-stack whose session had a QC-rejected frame in the middle matches its exact kept path frames by time. */
    @Test
    public void subStackFramesSkipRejectedFrameAndIgnoreCutoutIndices() {
        // 6 session frames spaced by 5 min (150 s exposures); frame 4 (1-based) was rejected by QC and is not in path.
        FitsFileInformation[] files = new FitsFileInformation[6];
        for (int i = 0; i < 6; i++) {
            long start = START + i * 300_000L;
            String dateObs = Instant.ofEpochMilli(start).toString().replace("Z", "");
            Map<String, String> hdr = new HashMap<>();
            hdr.put("DATE-OBS", dateObs);
            hdr.put("EXPTIME", "150");
            hdr.put("SPORIGIN", "C:\\private\\dir\\orig_" + (i + 1) + ".fit");
            files[i] = new FitsFileInformation("frame_" + (i + 1) + ".fit", "frame_" + (i + 1) + ".fit", true, 100, 100, hdr);
        }
        // Kept path has frames 1, 2, 3, 5, 6. Sub-stack used frames 3, 5, 6 (count=3).
        long m3 = START + 2 * 300_000L + 75_000L;
        long m5 = START + 4 * 300_000L + 75_000L;
        long m6 = START + 5 * 300_000L + 75_000L;
        long meanMid = (m3 + m5 + m6) / 3L;
        MpcObservation obs = new MpcObservation(5, meanMid, 450_000L, 50, 50, 10.0, 2.0, 0.1, 0.1, "Gaia3", "K");

        // SavedSubStack carries deliberately stale firstCutout/lastCutout indices (0..2), which must not be used.
        var saved = new SavedMeasurements.SavedSubStack();
        saved.firstCutout = 0;
        saved.lastCutout = 2;
        saved.frames = 3;
        saved.midpointMillis = meanMid;
        saved.exposureMillis = 450_000L;
        saved.snr = 14.7;
        saved.observation = SavedMeasurements.SavedObservation.from(obs);

        List<ReportedObjects.Position> keptPath = List.of(
                new ReportedObjects.Position(1, 10, 10, null, null),
                new ReportedObjects.Position(2, 12, 10, null, null),
                new ReportedObjects.Position(3, 14, 10, null, null),
                new ReportedObjects.Position(5, 18, 10, null, null),
                new ReportedObjects.Position(6, 20, 10, null, null));
        var fm = new ReportedObjects.ReportedObject("FM1", ReportedObjects.FAINT_MOVER, ReportedObjects.NO_KNOWN_MATCH,
                List.of(), null, keptPath, null, null, null);

        Map<MpcObservation, EvidenceAssembly.ObservationSource> sources =
                EvidenceAssembly.sourcesForReport(fm, List.of(obs), List.of(saved));
        EvidenceAssembly.ObservationSource src = sources.get(obs);
        assertNotNull(src);
        assertEquals(14.7, src.snr(), 1e-9);
        assertEquals(Integer.valueOf(3), src.frameCount());
        assertEquals(List.of(1, 2, 3, 5, 6), src.pathFrames());

        List<FitsFileInformation> resolved = EvidenceAssembly.framesOf(obs, files, src);
        assertEquals(3, resolved.size());
        List<EvidencePack.SourceFrame> provenance = resolved.stream().map(EvidenceAssembly::sourceFrame).toList();
        // Basenames only (no local directory path), exact kept frames 3, 5, 6 (skipping rejected frame 4).
        assertEquals(List.of("orig_3.fit", "orig_5.fit", "orig_6.fit"),
                provenance.stream().map(EvidencePack.SourceFrame::fileName).toList());
        assertEquals("2024-11-01T00:10:00", provenance.get(0).dateObs());
        assertEquals("2024-11-01T00:20:00", provenance.get(1).dateObs());
        assertEquals("2024-11-01T00:25:00", provenance.get(2).dateObs());
    }

    /** Single-frame track detections and stacked recovery positions resolve their own S/N and frames. */
    @Test
    public void trackAndRecoveryPositionsResolveSnrAndFrames() {
        FitsFileInformation[] files = new FitsFileInformation[3];
        for (int i = 0; i < 3; i++) {
            long start = START + i * 180_000L;
            Map<String, String> hdr = new HashMap<>();
            hdr.put("DATE-OBS", Instant.ofEpochMilli(start).toString().replace("Z", ""));
            hdr.put("EXPTIME", "120");
            files[i] = new FitsFileInformation("frame_" + (i + 1) + ".fit", "frame_" + (i + 1) + ".fit", true, 100, 100, hdr);
        }
        MpcObservation single = new MpcObservation(2, START + 180_000L + 60_000L, 120_000L, 20, 20, 10.0, 2.0, 0.1, 0.1, "Gaia3", "");
        var track = new ReportedObjects.ReportedObject("T1", ReportedObjects.TRACK, ReportedObjects.NO_KNOWN_MATCH,
                List.of(), null, List.of(new ReportedObjects.Position(2, 20, 20, 3.0, 21.5)), null, null, null);
        var trackSrc = EvidenceAssembly.sourcesForReport(track, List.of(single), List.of()).get(single);
        assertNotNull(trackSrc);
        assertEquals(21.5, trackSrc.snr(), 1e-9);
        List<FitsFileInformation> singleFrames = EvidenceAssembly.framesOf(single, files, trackSrc);
        assertEquals(1, singleFrames.size());
        assertEquals("frame_2.fit", EvidenceAssembly.sourceFrame(singleFrames.getFirst()).fileName());

        long stackMid = (START + 60_000L + START + 180_000L + 60_000L) / 2L;
        MpcObservation recoveryObs = new MpcObservation(1, stackMid, 240_000L, 25, 25, 10.0, 2.0, 0.1, 0.1, "Gaia3", "K");
        var recovery = new ReportedObjects.ReportedObject("T1", ReportedObjects.TRACK, ReportedObjects.NO_KNOWN_MATCH,
                List.of(), null, List.of(new ReportedObjects.Position(1, 25, 25, 3.0, 9.8, 2, stackMid, 240_000L)), null, null, null);
        var recSrc = EvidenceAssembly.sourcesForReport(recovery, List.of(recoveryObs), List.of()).get(recoveryObs);
        assertNotNull(recSrc);
        assertEquals(9.8, recSrc.snr(), 1e-9);
        assertEquals(Integer.valueOf(2), recSrc.frameCount());
        List<FitsFileInformation> recFrames = EvidenceAssembly.framesOf(recoveryObs, files, recSrc);
        assertEquals(List.of("frame_1.fit", "frame_2.fit"),
                recFrames.stream().map(f -> EvidenceAssembly.sourceFrame(f).fileName()).toList());
    }
}
