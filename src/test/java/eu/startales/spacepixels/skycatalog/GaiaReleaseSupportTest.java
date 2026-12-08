package eu.startales.spacepixels.skycatalog;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import io.github.ppissias.jtransient.model.DetectedObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Verifies F51 Gaia DR4 support alongside DR3: repaired ARI DR3 route, DR4 same-release routing and fallback,
 * recorded CSV parsing (with missing proper motions or colour), epoch-aware proper motion projection and plate fitting,
 * legacy v1 DR3 loading vs v2 DR4 version guards, and IDIA-first SIMBAD mirror order.
 */
public class GaiaReleaseSupportTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final String DR4_CSV = "source_id,ra,dec,pmra,pmdec,phot_g_mean_mag,bp_rp,ref_epoch\n"
            + "3131123006665005568,98.856,7.321,150.5,-80.2,14.25,1.15,2017.5\n"
            + "3131123006665005569,98.860,7.325,,,15.10,,2017.5\n";

    /** DR4 queries ESA then ARI Heidelberg DR4 TAP (gaiadr4.gaia_source), captures ref_epoch 2017.5, and never touches VizieR. */
    @Test
    public void dr4FallsBackWithinSameReleaseAndCapturesEpochAndMissingFields() throws Exception {
        List<String> askedEndpoints = new ArrayList<>();
        List<String> askedQueries = new ArrayList<>();
        SkyCatalogueClient client = new SkyCatalogueClient(
                (service, adql, maxRecords, timeout) -> {
                    if (adql.contains("gaia_source") || adql.contains("gaiadr")) {
                        askedEndpoints.add(service);
                        askedQueries.add(adql);
                        if (SkyCatalogueClient.ESA_GAIA_TAP.equals(service)) {
                            throw new IOException("answered with HTTP 503: queue full");
                        }
                        if (SkyCatalogueClient.ARI_GAIA_DR4_TAP.equals(service)) {
                            return CsvTable.parse(DR4_CSV);
                        }
                        throw new IOException("Unexpected DR4 provider: " + service);
                    }
                    return CsvTable.parse("");
                },
                (url, timeout) -> {
                    if (url.contains("gaiadr")) {
                        throw new IOException("DR4 must never query VizieR cone mirrors: " + url);
                    }
                    throw new IOException("cone not needed");
                },
                SkyCatalogueClient.MAX_STARS);

        SkyCatalogue catalogue = client.fetch(field(), 16.0, GaiaRelease.DR4, (n, t, msg) -> { });
        assertEquals(GaiaRelease.DR4, catalogue.gaiaRelease());
        assertEquals(2017.5, catalogue.gaiaEpochYears(), 1e-9);
        assertEquals(SkyCatalogue.CURRENT_VERSION, catalogue.version);
        assertEquals("Gaia DR4 via ARI Heidelberg", catalogue.starSource);
        assertEquals(2, catalogue.stars.size());
        assertEquals("Gaia DR4 3131123006665005568", catalogue.starDesignation(catalogue.stars.get(0)));
        assertEquals(150.5, catalogue.stars.get(0).pmra, 1e-9);
        assertEquals(1.15, catalogue.stars.get(0).bpRp, 1e-9);
        assertNull("missing pmra", catalogue.stars.get(1).pmra);
        assertNull("missing pmdec", catalogue.stars.get(1).pmdec);
        assertNull("missing bp_rp", catalogue.stars.get(1).bpRp);
        assertEquals(4, catalogue.depthSamples.size());
        assertTrue(catalogue.problems.toString(), catalogue.problems.isEmpty());
        assertTrue("all Gaia queries target gaiadr4.gaia_source",
                askedQueries.stream().allMatch(q -> q.contains("gaiadr4.gaia_source") && !q.contains("gaiadr3")));
        assertTrue("no VizieR TAP endpoint asked for DR4",
                askedEndpoints.stream().noneMatch(SkyCatalogueClient.VIZIER_TAP::equals));
        assertTrue("no ARI DR3 endpoint asked for DR4",
                askedEndpoints.stream().noneMatch(SkyCatalogueClient.ARI_GAIA_DR3_TAP::equals));
        assertTrue("ESA tried before ARI DR4",
                askedEndpoints.indexOf(SkyCatalogueClient.ESA_GAIA_TAP) < askedEndpoints.indexOf(SkyCatalogueClient.ARI_GAIA_DR4_TAP));
    }

    /** When both DR4 providers fail, fetchStars throws without ever falling back to DR3 VizieR or ARI DR3. */
    @Test
    public void dr4NeverFallsBackAcrossReleasesWhenAllDr4ProvidersFail() throws Exception {
        List<String> asked = new ArrayList<>();
        SkyCatalogueClient client = new SkyCatalogueClient(
                (service, adql, maxRecords, timeout) -> {
                    asked.add(service);
                    throw new IOException("answered with HTTP 503.");
                },
                (url, timeout) -> {
                    asked.add(url);
                    throw new IOException("VizieR cone should not be called for DR4");
                },
                SkyCatalogueClient.MAX_STARS);
        try {
            client.fetchStars(field(), 15.0, GaiaRelease.DR4);
            fail("Expected DR4 failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("ESA archive")
                    && expected.getMessage().contains("ARI Heidelberg"));
            assertFalse(expected.getMessage(), expected.getMessage().contains("VizieR"));
        }
        assertEquals(List.of(SkyCatalogueClient.ESA_GAIA_TAP, SkyCatalogueClient.ARI_GAIA_DR4_TAP), asked);
    }

    /** DR3 routes Heidelberg to /dr3_tap/sync while DR4 routes Heidelberg to /tap/sync. */
    @Test
    public void ariEndpointsAreSeparatedByRelease() {
        assertEquals("https://gaia.ari.uni-heidelberg.de/dr3_tap/sync", SkyCatalogueClient.ariEndpoint(GaiaRelease.DR3));
        assertEquals("https://gaia.ari.uni-heidelberg.de/tap/sync", SkyCatalogueClient.ariEndpoint(GaiaRelease.DR4));
        assertTrue(SkyCatalogueClient.esaStarQuery(field(), 15.0, GaiaRelease.DR3).contains("gaiadr3.gaia_source"));
        assertTrue(SkyCatalogueClient.esaStarQuery(field(), 15.0, GaiaRelease.DR4).contains("gaiadr4.gaia_source"));
        assertTrue(SkyCatalogueClient.esaStarQuery(field(), 15.0, GaiaRelease.DR4).contains("ref_epoch"));
        assertTrue(SkyCatalogueClient.depthArchiveQuery(98.8, 7.3, 0.2, GaiaRelease.DR4).contains("gaiadr4.gaia_source"));
    }

    /** SIMBAD tries IDIA, then CfA Harvard, then Strasbourg, stopping at the first success for each query. */
    @Test
    public void simbadTriesIdiaThenHarvardThenStrasbourgAndStopsAtFirstSuccess() throws Exception {
        List<String> deepSkyOrder = new ArrayList<>();
        List<String> galaxyOrder = new ArrayList<>();
        SkyCatalogueClient client = new SkyCatalogueClient((service, adql, maxRecords, timeout) -> {
            if (adql.contains("i.id LIKE 'M %'")) {
                deepSkyOrder.add(service);
                if (!SkyCatalogueClient.SIMBAD_TAP.equals(service)) {
                    throw new IOException("answered with HTTP 503.");
                }
                return CsvTable.parse("main_id,ra,dec,otype,galdim_majaxis,galdim_minaxis,galdim_angle,id\n"
                        + "\"M  81\",98.856,7.321,\"G\",10,5,0,\"M  81\"\n");
            }
            if (adql.contains("otype='G..'")) {
                galaxyOrder.add(service);
                if (SkyCatalogueClient.SIMBAD_IDIA.equals(service)) {
                    throw new IOException("answered with HTTP 503.");
                }
                return CsvTable.parse("");
            }
            return CsvTable.parse("");
        });

        SkyCatalogue catalogue = client.fetch(field(), 15.0, GaiaRelease.DR3, (n, t, msg) -> { });
        assertEquals(List.of(SkyCatalogueClient.SIMBAD_IDIA, SkyCatalogueClient.SIMBAD_HARVARD, SkyCatalogueClient.SIMBAD_TAP),
                deepSkyOrder);
        assertEquals("stops at Harvard on second query without calling Strasbourg",
                List.of(SkyCatalogueClient.SIMBAD_IDIA, SkyCatalogueClient.SIMBAD_HARVARD), galaxyOrder);
        assertEquals(1, catalogue.deepSky.size());
        assertTrue(catalogue.fetchSteps.stream().anyMatch(s -> "SIMBAD via IDIA".equals(s.service)
                && "Deep-sky catalogue names".equals(s.question) && s.status == FetchStep.Status.FAILED));
        assertTrue(catalogue.fetchSteps.stream().anyMatch(s -> "SIMBAD via Harvard".equals(s.service)
                && "Deep-sky catalogue names".equals(s.question) && s.status == FetchStep.Status.FAILED));
        assertTrue(catalogue.fetchSteps.stream().anyMatch(s -> "SIMBAD".equals(s.service)
                && "Deep-sky catalogue names".equals(s.question) && s.status == FetchStep.Status.SUCCEEDED));
    }

    /** A high-proper-motion star projects accurately from J2016.0 (DR3) and J2017.5 (DR4) to an observation date. */
    @Test
    public void highProperMotionStarProjectsCorrectlyFromEachReleaseEpoch() {
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(header());
        // Barnard-like star moving 1000 mas/yr (1 arcsec/yr = 1/3600 deg/yr) in Dec.
        long obs2026 = GaiaRelease.julianEpochMillis(2026.0);
        SkyCatalogue.Star dr3Star = new SkyCatalogue.Star();
        dr3Star.ra = 98.856;
        dr3Star.dec = 7.321;
        dr3Star.pmra = 0.0;
        dr3Star.pmdec = 1000.0; // +10 arcsec over 10 yr from 2016.0
        dr3Star.g = 11.0;

        // Same physical star at J2017.5 has already moved +1.5 arcsec in Dec.
        SkyCatalogue.Star dr4Star = new SkyCatalogue.Star();
        dr4Star.ra = 98.856;
        dr4Star.dec = 7.321 + 1.5 / 3600.0;
        dr4Star.pmra = 0.0;
        dr4Star.pmdec = 1000.0; // +8.5 arcsec over 8.5 yr from 2017.5 -> identical 2026.0 position
        dr4Star.g = 11.0;

        double[] skyDr3 = SkyProjection.starSky(dr3Star, obs2026, GaiaRelease.DR3.epochMillis());
        double[] skyDr4 = SkyProjection.starSky(dr4Star, obs2026, GaiaRelease.DR4.epochMillis());
        assertEquals(7.321 + 10.0 / 3600.0, skyDr3[1], 1e-9);
        assertEquals(skyDr3[1], skyDr4[1], 1e-9);

        double[] pxDr3 = SkyProjection.starPixel(wcs, dr3Star, obs2026, GaiaRelease.DR3.epochMillis());
        double[] pxDr4 = SkyProjection.starPixel(wcs, dr4Star, obs2026, GaiaRelease.DR4.epochMillis());
        assertEquals(pxDr3[0], pxDr4[0], 1e-6);
        assertEquals(pxDr3[1], pxDr4[1], 1e-6);

        // Using DR3 epoch mistakenly on a DR4 star would shift it by 1.5 arcsec (~1 pixel).
        double[] wrongEpoch = SkyProjection.starPixel(wcs, dr4Star, obs2026, GaiaRelease.DR3.epochMillis());
        assertTrue(Math.abs(wrongEpoch[1] - pxDr4[1]) > 0.9);
    }

    /** Legacy v1 DR3 files load as DR3 @ J2016.0; DR4 files write version 2 and unknown releases are rejected. */
    @Test
    public void storeLoadsLegacyDr3AndGuardsDr4WithVersionTwo() throws Exception {
        File legacyDir = folder.newFolder("legacy-dr3");
        Files.writeString(SkyCatalogueStore.fileIn(legacyDir).toPath(),
                "{\"version\":1,\"field\":{\"centerRa\":98.856,\"centerDec\":7.321},\"starMagnitudeLimit\":15.0,"
                        + "\"stars\":[{\"sourceId\":\"3131123006665005568\",\"ra\":98.856,\"dec\":7.321,\"g\":14.2}]}",
                StandardCharsets.UTF_8);
        SkyCatalogue legacy = SkyCatalogueStore.load(legacyDir);
        assertNotNull(legacy);
        assertEquals(GaiaRelease.DR3, legacy.gaiaRelease());
        assertEquals(2016.0, legacy.gaiaEpochYears(), 1e-9);
        assertEquals("Gaia DR3 3131123006665005568", legacy.starDesignation(legacy.stars.get(0)));

        File dr4Dir = folder.newFolder("dr4-session");
        SkyCatalogue dr4 = new SkyCatalogue();
        dr4.field = field();
        dr4.starMagnitudeLimit = 16.0;
        dr4.setGaiaRelease(GaiaRelease.DR4, 2017.5);
        SkyCatalogue.Star star = new SkyCatalogue.Star();
        star.sourceId = "3131123006665005568";
        star.ra = 98.856;
        star.dec = 7.321;
        star.g = 14.2;
        dr4.stars.add(star);
        SkyCatalogueStore.save(dr4Dir, dr4);
        String json = Files.readString(SkyCatalogueStore.fileIn(dr4Dir).toPath(), StandardCharsets.UTF_8);
        assertTrue("DR4 file writes version 2 so older v1 builds reject it", json.contains("\"version\":2"));
        assertTrue(json.contains("\"gaiaRelease\":\"DR4\""));
        assertTrue(json.contains("\"gaiaEpochYears\":2017.5"));
        SkyCatalogue loaded = SkyCatalogueStore.load(dr4Dir);
        assertNotNull(loaded);
        assertEquals(GaiaRelease.DR4, loaded.gaiaRelease());
        assertEquals(2017.5, loaded.gaiaEpochYears(), 1e-9);
        assertEquals("Gaia DR4 3131123006665005568", loaded.starDesignation(loaded.stars.get(0)));

        // Unknown future release string is rejected cleanly rather than misread as DR3.
        File unknownDir = folder.newFolder("unknown-release");
        Files.writeString(SkyCatalogueStore.fileIn(unknownDir).toPath(),
                "{\"version\":2,\"gaiaRelease\":\"DR5\",\"field\":{\"centerRa\":98.856,\"centerDec\":7.321}}",
                StandardCharsets.UTF_8);
        assertNull(SkyCatalogueStore.load(unknownDir));

        // PlateSolutionCorrection also bumps version to 2 for DR4 and defaults legacy v1 to DR3.
        PlateSolutionCorrection corr = new PlateSolutionCorrection();
        corr.solutionKey = "k";
        corr.setGaiaRelease(GaiaRelease.DR4);
        PlateSolutionCorrection.save(dr4Dir, corr);
        String corrJson = Files.readString(PlateSolutionCorrection.fileIn(dr4Dir).toPath(), StandardCharsets.UTF_8);
        assertTrue(corrJson.contains("\"version\":2") && corrJson.contains("\"gaiaRelease\":\"DR4\""));
        PlateSolutionCorrection loadedCorr = PlateSolutionCorrection.load(dr4Dir);
        assertNotNull(loadedCorr);
        assertEquals(GaiaRelease.DR4, loadedCorr.gaiaRelease());
        assertFalse(loadedCorr.matchesRelease(GaiaRelease.DR3));
    }

    /** PlateCorrectionFitter matches stars using the DR4 J2017.5 epoch rather than assuming J2016.0. */
    @Test
    public void plateCorrectionMatcherPropagatesProperMotionFromDr4Epoch() {
        WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(header());
        long obs2026 = GaiaRelease.julianEpochMillis(2026.0);
        List<SkyCatalogue.Star> dr4Stars = new ArrayList<>();
        List<DetectedObject> detected = new ArrayList<>();
        // Build 40 isolated stars across the field, all with high PM (+1000 mas/yr = 1 arcsec/yr in Dec) given at J2017.5.
        for (int i = 0; i < 40; i++) {
            double x = 500 + (i % 8) * 1000;
            double y = 500 + (i / 8) * 1000;
            var skyAt2026 = wcs.pixelToSky(x, y);
            SkyCatalogue.Star s = new SkyCatalogue.Star();
            s.ra = skyAt2026.getRaDegrees();
            s.dec = skyAt2026.getDecDegrees() - 8.5 / 3600.0; // at J2017.5, 8.5 years before 2026.0
            s.pmra = 0.0;
            s.pmdec = 1000.0;
            s.g = 12.0;
            dr4Stars.add(s);
            detected.add(new DetectedObject(x, y, 50_000, 16));
        }
        var pairsDr4 = PlateCorrectionFitter.FramePairs.match("f.fit", dr4Stars, wcs, detected,
                9544, 6361, obs2026, GaiaRelease.DR4.epochMillis());
        assertEquals(40, pairsDr4.size());
        for (int k = 0; k < pairsDr4.size(); k++) {
            double[] d = pairsDr4.displacement(k);
            assertEquals("zero residual when matched from J2017.5", 0.0, Math.hypot(d[0], d[1]), 1e-3);
        }
    }

    private static SkyField field() {
        return SkyField.of(WcsCoordinateTransformer.fromHeader(header()), 9544, 6361);
    }

    private static Map<String, String> header() {
        Map<String, String> header = new LinkedHashMap<>();
        header.put("CTYPE1", "RA---TAN");
        header.put("CTYPE2", "DEC--TAN");
        header.put("CRPIX1", "4772.5");
        header.put("CRPIX2", "3181.0");
        header.put("CRVAL1", "98.856");
        header.put("CRVAL2", "7.321");
        header.put("CD1_1", Double.toString(-1.536 / 3600));
        header.put("CD1_2", "0");
        header.put("CD2_1", "0");
        header.put("CD2_2", Double.toString(1.536 / 3600));
        return header;
    }
}
