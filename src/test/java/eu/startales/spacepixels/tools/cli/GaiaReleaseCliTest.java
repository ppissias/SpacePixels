package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.skycatalog.SkyField;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Verifies F51 CLI support: --gaia parsing, inventory release reporting and release-mismatch detection. */
public class GaiaReleaseCliTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** --gaia accepts dr3/dr4 (case-insensitive), defaults to null when omitted, and rejects other values. */
    @Test
    public void parsesGaiaReleaseOption() {
        assertNull(SpacePixelsCli.gaiaRelease(null));
        assertEquals(GaiaRelease.DR3, SpacePixelsCli.gaiaRelease("dr3"));
        assertEquals(GaiaRelease.DR4, SpacePixelsCli.gaiaRelease("DR4"));
        try {
            SpacePixelsCli.gaiaRelease("dr5");
            fail("Expected invalid input for --gaia dr5");
        } catch (CliException expected) {
            assertEquals(CliException.INVALID_INPUT, expected.exitCode());
            assertTrue(expected.getMessage(), expected.getMessage().contains("--gaia"));
        }
    }

    /** Inventory reports release and epoch for DR4 and legacy v1 DR3 files, and flags DR3/DR4 correction mismatches. */
    @Test
    public void inventoryReportsReleaseAndFlagsMismatchedPlateCorrection() throws Exception {
        File sessionDir = folder.newFolder("session");
        SkyCatalogue dr4 = new SkyCatalogue();
        dr4.field = new SkyField();
        dr4.field.centerRa = 100.0;
        dr4.field.centerDec = 20.0;
        dr4.starMagnitudeLimit = 16.0;
        dr4.starSource = "Gaia DR4 via ARI Heidelberg";
        dr4.setGaiaRelease(GaiaRelease.DR4, 2017.5);
        SkyCatalogue.Star star = new SkyCatalogue.Star();
        star.ra = 100.0;
        star.dec = 20.0;
        star.g = 14.0;
        dr4.stars.add(star);
        SkyCatalogueStore.save(sessionDir, dr4);

        PlateSolutionCorrection dr3Corr = new PlateSolutionCorrection();
        dr3Corr.solutionKey = "k";
        dr3Corr.enabled = true;
        dr3Corr.beforeMedianPx = 0.3;
        dr3Corr.setGaiaRelease(GaiaRelease.DR3);
        PlateSolutionCorrection.save(sessionDir, dr3Corr);

        WorkspaceSession ws = new WorkspaceSession(sessionDir);
        Map<String, Object> products = ws.products(sessionDir);
        @SuppressWarnings("unchecked")
        Map<String, Object> sky = (Map<String, Object>) products.get("skyCatalogue");
        @SuppressWarnings("unchecked")
        Map<String, Object> corr = (Map<String, Object>) products.get("plateCorrection");
        assertEquals("DR4", sky.get("gaiaRelease"));
        assertEquals(2017.5, ((Number) sky.get("gaiaEpochYears")).doubleValue(), 1e-9);
        assertEquals("DR3", corr.get("gaiaRelease"));

        Map<String, Object> mismatched = new LinkedHashMap<>();
        mismatched.put("plateSolution", true);
        mismatched.put("skyCatalogue", sky);
        mismatched.put("plateCorrection", corr);
        mismatched.put("solarSystem", Map.of("source", "JPL SB-Ident", "bodies", 1));
        assertTrue("DR4 catalogue with DR3 correction needs solve to refit", WorkspaceSession.solveNeeded(mismatched));

        // Legacy v1 catalogue without gaiaRelease is reported as DR3 @ 2016.0.
        File legacyDir = folder.newFolder("legacy");
        Files.writeString(SkyCatalogueStore.fileIn(legacyDir).toPath(),
                "{\"version\":1,\"field\":{\"centerRa\":100,\"centerDec\":20},\"starMagnitudeLimit\":15.0,\"stars\":[{\"ra\":100,\"dec\":20,\"g\":14}]}",
                StandardCharsets.UTF_8);
        @SuppressWarnings("unchecked")
        Map<String, Object> legacySky = (Map<String, Object>) new WorkspaceSession(legacyDir).products(legacyDir).get("skyCatalogue");
        assertEquals("DR3", legacySky.get("gaiaRelease"));
        assertEquals(2016.0, ((Number) legacySky.get("gaiaEpochYears")).doubleValue(), 1e-9);

        // Matching DR4 catalogue + DR4 correction needs no re-solve.
        PlateSolutionCorrection dr4Corr = new PlateSolutionCorrection();
        dr4Corr.solutionKey = "k";
        dr4Corr.enabled = true;
        dr4Corr.beforeMedianPx = 0.2;
        dr4Corr.setGaiaRelease(GaiaRelease.DR4);
        PlateSolutionCorrection.save(sessionDir, dr4Corr);
        mismatched.put("plateCorrection", ws.products(sessionDir).get("plateCorrection"));
        assertFalse(WorkspaceSession.solveNeeded(mismatched));
    }

    /** Saved LinkedObjects.Place preserves non-DR3 astCat provenance instead of hardcoding Gaia3. */
    @Test
    public void linkedObjectPlacePreservesDr4ProvenanceAndDefaultsLegacyToDr3() {
        LinkedObjects.Place dr4Place = new LinkedObjects.Place();
        dr4Place.time = "2026-08-24T05:13:22Z";
        dr4Place.exposureMillis = 120_000;
        dr4Place.raDegrees = 100.0;
        dr4Place.decDegrees = 20.0;
        dr4Place.uncertaintyArcsec = 0.1;
        dr4Place.astCat = "GaiaDR4";
        assertEquals("GaiaDR4", dr4Place.observation().astCat());

        LinkedObjects.Place legacyPlace = new LinkedObjects.Place();
        legacyPlace.time = "2026-08-24T05:13:22Z";
        legacyPlace.exposureMillis = 120_000;
        legacyPlace.raDegrees = 100.0;
        legacyPlace.decDegrees = 20.0;
        legacyPlace.uncertaintyArcsec = 0.1;
        assertEquals("Gaia3", legacyPlace.observation().astCat());
    }
}
