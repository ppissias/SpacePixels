/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ObservingSites;
import eu.startales.spacepixels.fits.ObservingSite;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

/** The Follow-up planner's choice of site and camera field: what it offers, opens with and keeps. */
public class PlannerSetupTest {
    private static final ObservingSite HOME = new ObservingSite(37.98, 23.72, 200, ObservingSite.FROM_CONFIGURATION);
    private static final ObservingSite TOLOLO = new ObservingSite(-30.169, -70.806, 2207, ObservingSite.FROM_HEADER);
    private static final ObservingSite LA_PALMA = new ObservingSite(28.76, -17.88, 2396, ObservingSite.FROM_CONFIGURATION);
    private static final ObservingSite SIDING_SPRING = new ObservingSite(-31.27, 149.06, 1165, ObservingSite.FROM_HEADER);

    private static List<PlannerSetup.SavedSite> saved() {
        return List.of(new PlannerSetup.SavedSite("Home", HOME, true), new PlannerSetup.SavedSite("Remote", LA_PALMA, false));
    }

    @Test
    public void savedSitesMarkTheSiteInUse() {
        AppConfig config = new AppConfig();
        config.observingSites = new java.util.ArrayList<>();
        config.observingSites.add(site("Home", "37.98", "23.72", "200"));
        config.observingSites.add(site("Remote", "28.76", "-17.88", "2396"));
        config.observingSites.add(site("Empty", "", "", ""));
        config.observingSite = "Home";
        config.siteLat = "37.98";
        config.siteLong = "23.72";
        config.siteAltitude = "200";

        var sites = PlannerSetup.savedSites(config);
        assertEquals(3, sites.size());
        assertTrue(sites.get(0).inUse());
        assertEquals(37.98, sites.get(0).site().latitudeDeg(), 1e-9);
        assertFalse(sites.get(1).inUse());
        assertEquals(-17.88, sites.get(1).site().longitudeDeg(), 1e-9);
        assertNull("a saved site without coordinates has no place", sites.get(2).site());
        assertEquals("Home", config.observingSite);
    }

    @Test
    public void nightsAtOnePlaceAreMergedAndSavedPlacesLeftOut() {
        var report = new PlannerSetup.NightSite("16 Nov 2018", true,
                new ObservingSite(28.76, -17.88, 2396, ObservingSite.FROM_HEADER));
        var linked = List.of(new PlannerSetup.NightSite("15 Nov 2018", false, SIDING_SPRING),
                new PlannerSetup.NightSite("17 Nov 2018", false, SIDING_SPRING));

        var options = PlannerSetup.siteOptions(saved(), report, linked);
        assertEquals("the report's night at a saved site is that saved site", 3, options.size());
        var nights = options.get(2);
        assertEquals(PlannerSetup.Kind.NIGHTS, nights.kind());
        assertEquals(List.of("15 Nov 2018", "17 Nov 2018"), nights.nights());
        assertEquals("Linked nights' site", nights.title());
        assertTrue(nights.origin(), nights.origin().contains("FITS header"));
        assertTrue(nights.label(), nights.label().contains("31.27° S, 149.06° E"));
    }

    @Test
    public void opensWithTheKeptChoiceElseTheSiteInUseElseTheReports() {
        var report = new PlannerSetup.NightSite("16 Nov 2018", true, TOLOLO);
        var options = PlannerSetup.siteOptions(saved(), report, List.of());

        assertEquals("Home", PlannerSetup.openingSite(options, "").name());
        assertEquals("Remote", PlannerSetup.openingSite(options, "saved:Remote").name());
        assertEquals("a deleted saved site falls back to the one in use", "Home", PlannerSetup.openingSite(options, "saved:Gone").name());
        var typed = PlannerSetup.openingSite(options, "-24.6 -70.4 2635");
        assertEquals(PlannerSetup.Kind.TYPED, typed.kind());
        assertEquals(-24.6, typed.site().latitudeDeg(), 1e-9);

        var withoutSaved = PlannerSetup.siteOptions(List.of(new PlannerSetup.SavedSite("Home", null, true)), report, List.of());
        var opening = PlannerSetup.openingSite(withoutSaved, "");
        assertTrue("without a saved site's coordinates, this report's site", opening.thisReport());
        assertNull("without any site: geocentric", PlannerSetup.openingSite(List.of(), ""));
    }

    @Test
    public void keepsSavedAndTypedSitesButNotNightSites() {
        var report = new PlannerSetup.NightSite("16 Nov 2018", true, TOLOLO);
        var linked = List.of(new PlannerSetup.NightSite("15 Nov 2018", false, SIDING_SPRING));
        var options = PlannerSetup.siteOptions(saved(), report, linked);

        assertEquals("the site in use is the default", "", PlannerSetup.keptAfter(options.get(0), options));
        assertEquals("saved:Remote", PlannerSetup.keptAfter(options.get(1), options));
        assertNull("this report's site is for this object only", PlannerSetup.keptAfter(options.get(2), options));
        assertNull("a linked night's site is for this object only", PlannerSetup.keptAfter(options.get(3), options));
        var typed = PlannerSetup.typed(new ObservingSite(-24.6, -70.4, 2635, PlannerSetup.TYPED_SOURCE));
        assertEquals(-24.6, PlannerSetup.typedSite(PlannerSetup.keptAfter(typed, options)).latitudeDeg(), 1e-9);

        var reportOnly = PlannerSetup.siteOptions(List.of(), report, List.of());
        assertEquals("without saved sites the report's site is the default", "", PlannerSetup.keptAfter(reportOnly.getFirst(), reportOnly));
    }

    @Test
    public void camerasOfferTheReportsAndDifferentLinkedFields() {
        var report = new RecoveryPlanner.CameraContext(32, 24, 2.5);
        var linked = List.of(new PlannerSetup.NightCamera("15 Nov 2018", 32.1, 24.1),
                new PlannerSetup.NightCamera("14 Nov 2018", 60, 40),
                new PlannerSetup.NightCamera("13 Nov 2018", 60.2, 40.1));
        var options = PlannerSetup.cameraOptions("16 Nov 2018", report, linked);
        assertEquals("a field within 1 % of another is the same field", 2, options.size());
        assertTrue(options.get(0).thisReport());
        assertEquals("this report, 16 Nov 2018", options.get(0).origin());
        assertEquals(List.of("14 Nov 2018", "13 Nov 2018"), options.get(1).nights());

        assertTrue(PlannerSetup.openingCamera(options, "").thisReport());
        assertEquals(PlannerSetup.Kind.TYPED, PlannerSetup.openingCamera(options, "120 80").kind());
        assertTrue("a typed field equal to the report's is the report's", PlannerSetup.openingCamera(options, "32.0 24.0").thisReport());

        assertEquals("", PlannerSetup.keptAfter(options.get(0)));
        assertNull("a linked night's field is for this object only", PlannerSetup.keptAfter(options.get(1)));
        assertEquals("120.00 80.00", PlannerSetup.keptAfter(PlannerSetup.typedCamera(120, 80, options)));
    }

    @Test
    public void namesTheSiteEachNightWasFittedWith() {
        String text = PlannerSetup.fittedSites(new PlannerSetup.NightSite("16 Nov 2018", true, TOLOLO),
                List.of(new PlannerSetup.NightSite("15 Nov 2018", false, HOME)));
        assertTrue(text, text.contains("16 Nov 2018: FITS header (30.17° S, 70.81° W)"));
        assertTrue(text, text.contains("15 Nov 2018: Astrometry Config (37.98° N, 23.72° E)"));
        assertTrue(text, text.contains("does not change the fit"));
    }

    /** The planner opens on the saved site in use; saved, night and typed choices change what is kept as agreed. */
    @Test
    public void plannerListsTheSitesAndKeepsOnlySavedAndTypedChoices() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        var kept = new String[]{"", ""};
        var store = new FollowUpPlanner.SetupStore() {
            @Override public String site() { return kept[0]; }
            @Override public String camera() { return kept[1]; }
            @Override public void saveSite(String site) { kept[0] = site; }
            @Override public void saveCamera(String camera) { kept[1] = camera; }
            @Override public List<PlannerSetup.SavedSite> savedSites() { return saved(); }
        };
        Instant latest = FollowUpPlannerTest.EPOCH.plus(Duration.ofDays(80));
        var nights = new PlannerSetup.Nights("16 Nov 2018",
                List.of(new PlannerSetup.NightSite("15 Nov 2018", false, SIDING_SPRING)),
                List.of(new PlannerSetup.NightCamera("15 Nov 2018", 60, 40)));
        var inputs = new FollowUpPlanner.Inputs("T5", FollowUpPlannerTest.orbit(3.0), FollowUpPlannerTest.ensemble(), 2, latest,
                TOLOLO, new RecoveryPlanner.CameraContext(32, 24, 2.5), List.of(), null, null, null, null, null, false, null,
                store, null, () -> 0.22, nights);
        var plannerRef = new AtomicReference<FollowUpPlanner>();
        SwingUtilities.invokeAndWait(() -> plannerRef.set(new FollowUpPlanner(null, inputs)));
        FollowUpPlanner planner = plannerRef.get();
        try {
            planner.awaitWork();
            assertEquals(37.98, planner.site().latitudeDeg(), 1e-9);
            assertTrue(planner.setupSummaryText(), planner.setupSummaryText().contains("Planning for <b>Home</b> · Astrometry Config, the site in use"));
            assertTrue(planner.setupSummaryText(), planner.setupSummaryText().contains("<b>32.0′ × 24.0′</b> · this report, 16 Nov 2018"));
            assertTrue(planner.fittedSitesText(), planner.fittedSitesText().contains("16 Nov 2018: FITS header"));
            assertTrue(planner.fittedSitesText(), planner.fittedSitesText().contains("15 Nov 2018: FITS header (31.27° S, 149.06° E)"));
            assertEquals("Home, Remote, this report's, the linked night's, Other…", 5, planner.siteList().getItemCount());
            assertEquals(FollowUpPlanner.OTHER, planner.siteList().getItemAt(4));

            SwingUtilities.invokeAndWait(() -> planner.siteList().setSelectedIndex(1));
            planner.awaitWork();
            assertEquals("saved:Remote", kept[0]);
            assertEquals(28.76, planner.site().latitudeDeg(), 1e-9);

            SwingUtilities.invokeAndWait(() -> planner.siteList().setSelectedIndex(3));
            planner.awaitWork();
            assertEquals("a night's site leaves the kept choice", "saved:Remote", kept[0]);
            assertEquals(-31.27, planner.site().latitudeDeg(), 1e-9);
            assertTrue(planner.setupSummaryText(), planner.setupSummaryText().contains("Linked night's site"));

            SwingUtilities.invokeAndWait(() -> {
                planner.siteList().setSelectedItem(FollowUpPlanner.OTHER);
                assertFalse("the fields hold the site in use: nothing to apply", planner.applySiteEnabled());
                planner.latitudeField().setText("-24.6");
                assertTrue(planner.applySiteEnabled());
                planner.applySite();
            });
            planner.awaitWork();
            assertEquals(-24.6, PlannerSetup.typedSite(kept[0]).latitudeDeg(), 1e-9);

            SwingUtilities.invokeAndWait(() -> planner.cameraList().setSelectedIndex(1));
            planner.awaitWork();
            assertEquals(60, planner.cameraWidth(), 1e-9);
            assertEquals("a linked night's field leaves the kept choice", "", kept[1]);

            SwingUtilities.invokeAndWait(() -> planner.siteList().setSelectedIndex(0));
            planner.awaitWork();
            assertEquals("the site in use forgets the kept choice", "", kept[0]);
        } finally {
            SwingUtilities.invokeAndWait(planner::dispose);
        }
    }

    private static ObservingSites.Site site(String name, String latitude, String longitude, String altitude) {
        var site = new ObservingSites.Site();
        site.name = name;
        site.siteLat = latitude;
        site.siteLong = longitude;
        site.siteAltitude = altitude;
        return site;
    }
}
