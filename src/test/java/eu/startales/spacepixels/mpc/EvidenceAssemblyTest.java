package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.evidence.EvidencePictures;
import eu.startales.spacepixels.fits.FitsFileInformation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests {@link EvidenceAssembly} provenance extraction: per-position S/N, source-frame matching by saved mid-exposure
 * times and kept path frame numbers (never saved cut-out indices), and FITS {@code SPORIGIN}/{@code DATE-OBS} naming.
 */
public class EvidenceAssemblyTest {
    private static final long START = Instant.parse("2024-11-01T00:00:00Z").toEpochMilli();
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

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

    /** Offsets JSON written by {@code spacepixels-cli offsets} parses single-frame and sub-stack summaries cleanly. */
    @Test
    public void readsOffsetsSummaryJson() throws Exception {
        File json = temporary.newFile("2024_r.json");
        Files.writeString(json.toPath(), """
                {
                  "command": "offsets",
                  "sessions": [ { "name": "2024-11-01_tracking1_r_N4" }, { "name": "2024-11-03_tracking2_r_N4" } ],
                  "summary": {
                    "singleFrames": {
                      "positions": 264, "objects": 7,
                      "meanRaArcsec": -0.01, "meanDecArcsec": 0.01,
                      "rmsRaArcsec": 0.08, "rmsDecArcsec": 0.09,
                      "medianTotalArcsec": 0.09, "outliers": []
                    },
                    "subStacks": {
                      "positions": 30, "objects": 7,
                      "meanRaArcsec": -0.02, "meanDecArcsec": 0.02,
                      "rmsRaArcsec": 0.04, "rmsDecArcsec": 0.04,
                      "medianTotalArcsec": 0.05, "outliers": []
                    }
                  }
                }
                """, StandardCharsets.UTF_8);
        EvidencePack.DatasetOffsets named = EvidenceAssembly.readOffsets("2024 r", json);
        assertEquals("2024 r", named.dataset());
        assertEquals(264, named.singleFrames().positions());
        assertEquals(7, named.singleFrames().objects());
        assertEquals(-0.01, named.singleFrames().meanRaArcsec(), 1e-9);
        assertEquals(30, named.subStacks().positions());
        assertEquals(0.04, named.subStacks().rmsDecArcsec(), 1e-9);

        EvidencePack.DatasetOffsets inferred = EvidenceAssembly.readOffsets(null, json);
        assertEquals("2024_r", inferred.dataset());

        File singleOnly = temporary.newFile("single.json");
        Files.writeString(singleOnly.toPath(), """
                {
                  "sessions": [ { "name": "2024-11-01_tracking1_i_N4" } ],
                  "summary": {
                    "singleFrames": { "positions": 137, "objects": 5, "meanRaArcsec": -0.01, "meanDecArcsec": 0.0,
                                      "rmsRaArcsec": 0.10, "rmsDecArcsec": 0.07, "medianTotalArcsec": 0.08, "outliers": [] }
                  }
                }
                """, StandardCharsets.UTF_8);
        EvidencePack.DatasetOffsets one = EvidenceAssembly.readOffsets(null, singleOnly);
        assertEquals("2024-11-01_tracking1_i_N4", one.dataset());
        assertEquals(137, one.singleFrames().positions());
        assertNull(one.subStacks());
    }

    /** Known-object and ITF check records state services, dates, search radius, magnitude limit, results and partial problems. */
    @Test
    public void knownObjectChecksIncludeServicesRadiusMagnitudeLimitAndProblems() throws Exception {
        File report = temporary.newFolder("detections_1");
        Files.writeString(new File(report, IdentificationChecks.FILE_NAME).toPath(), """
                {
                  "schemaVersion": 2,
                  "results": {
                    "identify": {
                      "atUtc": "2026-12-11T20:08:31Z",
                      "by": "identify",
                      "checkedObjects": ["FM1"],
                      "complete": true,
                      "knownBodiesFetched": 6,
                      "matches": {
                        "FM1": [
                          { "name": "(2008 EY115)", "magnitude": 23.8, "offsetArcsec": 31.0,
                            "rateDifferenceArcsecPerHour": 13.4, "motionAgrees": false }
                        ]
                      }
                    },
                    "itf": {
                      "atUtc": "2026-12-11T20:21:33Z",
                      "by": "itf",
                      "checkedObjects": ["FM1"],
                      "complete": true,
                      "snapshotTimeUtc": "2026-12-11T19:27:14Z",
                      "linesScanned": 8953532,
                      "candidateTracklets": 119011,
                      "nearbyDays": 15,
                      "matches": {}
                    }
                  }
                }
                """, StandardCharsets.UTF_8);
        var n1 = new EvidencePack.NightEvidence("sess1",
                new EvidencePictures.Night("2024-11-01", "00:00–04:00 UTC", "40 frames", "r", "N4", null, 0.26, null, null),
                null, null, null, "detected", 3, null);
        var n2 = new EvidencePack.NightEvidence("sess2",
                new EvidencePictures.Night("2024-11-03", "00:00–04:00 UTC", "40 frames", "r", "N4", null, 0.26, null, null),
                null, null, null, "found along the orbit", 2, null);
        var obj = new EvidencePack.ObjectEvidence("A11", "S10310G", null, List.of(n1, n2), List.of(), List.of());

        List<String> lines = EvidenceAssembly.knownObjectChecks("A11", obj,
                List.of(new EvidenceAssembly.DetectedCheck("sess1", report, "FM1")),
                List.of(new EvidenceAssembly.FoundCheck("sess2", true, "2026-12-11T20:13:18Z", List.of(), List.of("SkyBoT timed out"))));
        assertEquals(2, lines.size());
        String known = lines.get(0);
        assertTrue(known, known.contains("JPL SB-Ident, IMCCE SkyBoT, JPL Horizons"));
        assertTrue(known, known.contains("radius 60″, no magnitude limit"));
        assertTrue(known, known.contains("checked 11 Dec 2026"));
        assertTrue(known, known.contains("no known object moves the same way near it"));
        assertTrue(known, known.contains("incomplete on 2024-11-03 (SkyBoT timed out)"));
        assertTrue(known, known.contains("(2008 EY115) (V 23.8) was 31″ away"));

        String itf = lines.get(1);
        assertTrue(itf, itf.contains("itf.txt.gz; radius 30″ same-night, ±15 d nearby, no magnitude limit"));
        assertTrue(itf, itf.contains("checked 11 Dec 2026, snapshot 2026-12-11 19:27 UTC"));
        assertTrue(itf, itf.contains("no tracklet on its nights matches it; not checked on 2024-11-03."));

        // The night found along the orbit counts like the detected one once it is checked.
        var check = new ItfPlaceCheck();
        check.checkedUtc = "2026-12-18T10:00:00Z";
        check.snapshotUtc = "2026-12-18T09:00:00Z";
        check.nearbyDays = 15;
        itf = itfLine(report, obj, check);
        assertTrue(itf, itf.contains("checked 11 Dec 2026 – 18 Dec 2026, snapshot 2026-12-18 09:00 UTC"));
        assertTrue(itf, itf.endsWith("no tracklet on its nights matches it."));
        var match = new IdentificationChecks.ItfMatchRecord();
        match.tracklet = new IdentificationChecks.ItfTrackletRecord();
        match.tracklet.trackletId = "Trk0004";
        check.sameNight.add(match);
        itf = itfLine(report, obj, check);
        assertTrue(itf, itf.contains("matching tracklets Trk0004 on 2024-11-03."));
    }

    private static String itfLine(File report, EvidencePack.ObjectEvidence object, ItfPlaceCheck check) {
        return EvidenceAssembly.knownObjectChecks("A11", object, List.of(new EvidenceAssembly.DetectedCheck("sess1", report, "FM1")),
                List.of(new EvidenceAssembly.FoundCheck("sess2", true, "2026-12-11T20:13:18Z", List.of(), List.of(), check))).get(1);
    }

    /** Detection settings are collected once per detected session, skipping recovery reports. */
    @Test
    public void collectsDetectionSettingsFromDetectedReportsOnly() throws Exception {
        File det = new File(temporary.getRoot(), "2024-11-01_r/prepared_1/detections_1");
        File rec = new File(temporary.getRoot(), "2024-11-02_r/prepared_1/recovery_1");
        assertTrue(det.mkdirs() && rec.mkdirs());
        Files.writeString(new File(det, "detection_config.json").toPath(), """
                { "detectionSigmaMultiplier": 2.75, "growSigmaMultiplier": 2.0, "minDetectionPixels": 9,
                  "masterSigmaMultiplier": 1.5, "masterGrowSigmaMultiplier": 1.0, "masterMinDetectionPixels": 3,
                  "starFwhmPixels": 4.89, "maxStarJitter": 2.25, "enableFaintMoverSearch": true, "faintMoverMinScore": 7.5 }
                """, StandardCharsets.UTF_8);
        Files.writeString(new File(det, "report-data.json").toPath(),
                "{\"spacePixelsVersion\":\"2026.12-01\",\"jTransientVersion\":\"1.1.5\"}", StandardCharsets.UTF_8);
        Files.writeString(new File(rec, "report-data.json").toPath(),
                "{\"recovery\":{\"verdict\":\"found\"}}", StandardCharsets.UTF_8);
        Files.writeString(new File(rec, "detection_config.json").toPath(), "{}", StandardCharsets.UTF_8);

        List<EvidencePack.DetectionSettings> list = EvidenceAssembly.detectionSettingsFromReports(List.of(det, det, rec));
        assertEquals(1, list.size());
        var ds = list.getFirst();
        assertEquals("2024-11-01_r", ds.session());
        assertEquals("2024-11-01_r_detection_config.json", ds.fileName());
        assertTrue(ds.summary(), ds.summary().contains("frame 2.75σ / grow 2.00σ / 9 px")
                && ds.summary().contains("FWHM 4.89 px")
                && ds.summary().contains("SpacePixels 2026.12-01 / JTransient 1.1.5"));
    }

    /** Extracts observatory codes from ADES headers and gathers per-session preparation, astrometry, masks and safe manifests. */
    @Test
    public void gathersSessionProvenanceAndSkipsManifestsWithLocalPaths() throws Exception {
        assertEquals("W84", EvidenceAssembly.observatoryCode("# version=2022\n# observatory\n! mpcCode W84\npermID |provID\n"));
        assertNull(EvidenceAssembly.observatoryCode("# version=2022\npermID |provID\n"));

        File cleanSrc = new File(temporary.getRoot(), "2024-11-01_r");
        File cleanPrep = new File(cleanSrc, "prepared_20261203_072112");
        File dq = new File(cleanSrc, "dq_masks");
        assertTrue(cleanPrep.mkdirs() && dq.mkdirs());
        Files.writeString(new File(dq, "m1.fits.fz").toPath(), "x", StandardCharsets.UTF_8);
        Files.writeString(new File(cleanSrc, "manifest.csv").toPath(),
                "local_file,retrieve_url\nc4d_1.fits.fz,https://astroarchive.noirlab.edu/api/retrieve/abc/\n", StandardCharsets.UTF_8);
        Files.writeString(new File(cleanPrep, "preparation.json").toPath(), """
                { "version": 1, "outcome": "COMPLETED", "engine": "SIRIL", "tool": "siril 1.4.4",
                  "registeredFrameCount": 45, "intensityMultiplier": 65535.0,
                  "scaling": { "minimum": 0.0, "maximum": 0.84, "multiplier": 1.0, "addedOffset": 0.0,
                               "keepNegative": true, "clipExtremes": false,
                               "summary": { "floatsInAdu": false, "below": 0, "above": 0 } } }
                """, StandardCharsets.UTF_8);
        Files.writeString(new File(cleanPrep, "plate_correction.json").toPath(), """
                { "version": 1, "enabled": false, "fittedAtUtc": "2026-12-14T14:55:03Z", "gaiaRelease": "DR3",
                  "solutionKey": "k", "width": 2046, "height": 4094,
                  "global": { "order": 2, "cx": 1023.0, "cy": 2047.0, "scale": 2047.0,
                              "ax": [0,0,0,0,0,0], "ay": [0,0,0,0,0,0] },
                  "starsPerFrame": 120, "beforeP90Px": 0.90, "afterP90Px": 0.24 }
                """, StandardCharsets.UTF_8);
        Files.writeString(new File(cleanPrep, "excluded_areas.json").toPath(), """
                { "version": 1, "width": 2046, "height": 4094,
                  "areas": [ { "x": 0, "y": 0, "width": 20, "height": 100, "source": "data-quality masks" } ] }
                """, StandardCharsets.UTF_8);

        File leakySrc = new File(temporary.getRoot(), "2024-11-02_r");
        File leakyPrep = new File(leakySrc, "prepared_20261203_080000");
        assertTrue(leakyPrep.mkdirs());
        Files.writeString(new File(leakySrc, "manifest.csv").toPath(),
                "file,url\nC:\\Users\\private\\a.fits,https://example.org/a\n", StandardCharsets.UTF_8);

        var prepMap = new java.util.LinkedHashMap<String, File>();
        prepMap.put("2024-11-01_r", cleanPrep);
        prepMap.put("2024-11-02_r", leakyPrep);
        var cfg = new EvidencePack.DetectionSettings("2024-11-01_r", "2024-11-01_r_detection_config.json", "{}", "summary");
        List<EvidencePack.SessionProvenance> list = EvidenceAssembly.sessionProvenance(prepMap, java.util.Set.of("2024-11-01_r"), List.of(cfg));
        assertEquals(2, list.size());

        var s1 = list.get(0);
        assertEquals(45, s1.frameCount());
        assertEquals(1, s1.dqMaskCount());
        assertEquals("detected", s1.role());
        assertEquals("SIRIL", s1.alignmentEngine());
        assertEquals("siril 1.4.4", s1.alignmentTool());
        assertEquals("dr3", s1.gaiaReleaseOption());
        assertTrue(s1.preparation(), s1.preparation().contains("siril 1.4.4"));
        assertTrue(s1.conversion(), s1.conversion().contains("unsigned 16-bit monochrome") && s1.conversion().contains("65535"));
        assertTrue(s1.astrometry(), s1.astrometry().contains("Gaia DR3") && s1.astrometry().contains("order-2")
                && s1.astrometry().contains("p90 0.24 px"));
        assertTrue(s1.masks(), s1.masks().contains("1 data-quality mask") && s1.masks().contains("1 derived excluded area"));
        assertEquals("2024-11-01_r_manifest.csv", s1.manifestFileName());
        assertTrue(s1.manifestCsv().contains("https://astroarchive.noirlab.edu/api/retrieve/abc/"));

        var s2 = list.get(1);
        assertEquals("found along the orbit", s2.role());
        assertNull("manifest containing local machine paths must be skipped", s2.manifestFileName());
        assertNull(s2.manifestCsv());
    }

    /** Multi-object, multi-block ADES PSV filtering keeps only blocks containing the requested designation and exact obsTime list. */
    @Test
    public void filtersMultiBlockAdesForOneObject() {
        String ades = """
                # version=2022
                # observatory
                ! mpcCode W84
                # observers
                ! name R. Strauss
                permID |provID |trkSub  |mode|stn |obsTime                |ra        |dec
                       |       |S082408 |CCD |W84 |2022-08-22T04:53:07.857Z|357.353218|-1.744642
                       |       |S082409 |CCD |W84 |2022-08-24T05:52:58.469Z|357.132710|-1.788212
                # observatory
                ! mpcCode W84
                # observers
                ! name Only Other
                permID |provID |trkSub  |mode|stn |obsTime                |ra        |dec
                       |       |S082409 |CCD |W84 |2022-08-28T07:18:08.762Z|356.362322|-1.758568
                # observatory
                ! mpcCode W84
                # observers
                ! name Graham
                permID |provID |trkSub  |mode|stn |obsTime                |ra        |dec
                       |       |S082408 |CCD |W84 |2022-10-02T03:09:46.408Z|349.545935|-3.164112
                """;
        var filtered = EvidenceAssembly.filterAdesForObject(ades, "S082408");
        assertEquals(List.of("2022-08-22T04:53:07.857Z", "2022-10-02T03:09:46.408Z"), filtered.timesIso());
        assertTrue(filtered.psv().startsWith("# version=2022"));
        assertTrue(filtered.psv().contains("R. Strauss") && filtered.psv().contains("Graham"));
        assertTrue("unrelated observatory block must be dropped", !filtered.psv().contains("Only Other"));
        assertTrue("other object rows must be dropped", !filtered.psv().contains("S082409"));
    }
}
