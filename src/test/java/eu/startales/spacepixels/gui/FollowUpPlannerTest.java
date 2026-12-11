package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.util.SkyMath;
import org.junit.Test;

import javax.swing.*;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;

/** The Follow-up planner, built off-screen: its time line, details, pictures, site and camera, and the plan table. */
public class FollowUpPlannerTest {
    static final Instant EPOCH = Instant.parse("2018-09-01T00:00:00Z");
    static final ObservingSite ATHENS = new ObservingSite(37.98, 23.72, 200.0, ObservingSite.FROM_CONFIGURATION);

    static FindOrb.Orbit orbit(double a) {
        return new FindOrb.Orbit("", 2458362.5, a, null, .1, null, 11., null, 336., null,
                286., null, 42.0, null, a * .9, null, 15.0, null, 0, null, null, null, List.of(), null);
    }

    /** An ensemble whose orbits differ in size: they come closest about 75 days after the epoch and spread afterwards. */
    static List<FindOrb.Orbit> ensemble() {
        List<FindOrb.Orbit> samples = new ArrayList<>();
        for (int k = -10; k <= 10; k++) samples.add(orbit(3.0 + 0.5 * k / 10));
        return samples;
    }

    @Test public void plansTheFollowingNights() throws Exception {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless());
        Instant latest = EPOCH.plus(Duration.ofDays(80));
        var saved = new AtomicReference<String>();
        var opened3d = new AtomicReference<Instant>();
        var observedAt = RecoveryEphemeris.direction(orbit(3), latest, ATHENS);
        var inputs = new FollowUpPlanner.Inputs("T1", orbit(3), ensemble(), 1, latest, ATHENS,
                new RecoveryPlanner.CameraContext(60, 40, 2.5),
                List.of(new FollowUpSkyViews.Observed(latest, observedAt.ra(), observedAt.dec())),
                null, null, saved::set, opened3d::set, (field, magnitude) -> List.of(), true, null, null, null);
        var planner = new AtomicReference<FollowUpPlanner>();
        SwingUtilities.invokeAndWait(() -> planner.set(new FollowUpPlanner(null, inputs)));
        var window = planner.get();
        try {
            window.awaitWork();
            window.awaitWork();
            var limit = window.limit();
            assertNotNull(limit);
            assertTrue(limit.reason(), limit.reason().contains("2°"));
            assertTrue(limit.end().isAfter(latest.plus(Duration.ofDays(1))));
            assertFalse(window.windows().isEmpty());
            assertEquals("opens at the first dark window", window.windows().get(0).start().plus(Duration.ofMinutes(10)), window.time());
            var scene = window.scene();
            assertNotNull(scene);
            assertNotNull(scene.point());
            String details = window.detailsText();
            assertTrue(details, details.contains("observable"));
            assertTrue(details, details.contains("Uncertainty (3σ)"));
            assertTrue(details, details.contains("One night: the ellipse is usually too large, and the object may lie outside"));
            assertTrue(window.headerText(), window.headerText().contains("One night only"));
            assertTrue(window.pointingText(), window.pointingText().startsWith("T1 ") && window.pointingText().contains("3σ"));
            // This ensemble is beyond the targeted search's 3′ from the start: no stretch, only detection recovers it.
            assertEquals(latest, window.searchableUntil());
            assertTrue(details, details.contains("<b>Recovery</b>") && details.contains("Only if detected"));

            BufferedImage dome = image(window.dome());
            if (System.getenv("SPACEPIXELS_PLANNER_PICTURES") != null) {
                javax.imageio.ImageIO.write(dome, "png", new java.io.File(System.getenv("SPACEPIXELS_PLANNER_PICTURES"), "dome.png"));
                javax.imageio.ImageIO.write(image(window.chart()), "png", new java.io.File(System.getenv("SPACEPIXELS_PLANNER_PICTURES"), "chart.png"));
                var line = new AtomicReference<BufferedImage>();
                SwingUtilities.invokeAndWait(() -> line.set(FollowUpSkyViews.image(window.timeline(), 900, 60)));
                javax.imageio.ImageIO.write(line.get(), "png", new java.io.File(System.getenv("SPACEPIXELS_PLANNER_PICTURES"), "timeline.png"));
            }
            assertTrue("the object is drawn on the sky", count(dome, FollowUpSkyViews.OBJECT) > 20);
            BufferedImage chart = image(window.chart());
            assertTrue("the object and its ellipse are drawn on the chart", count(chart, FollowUpSkyViews.OBJECT) > 50);

            Instant end = window.limit().end();
            SwingUtilities.invokeAndWait(() -> window.showTime(end.plus(Duration.ofDays(5))));
            window.awaitWork();
            assertEquals("the time line stops at the limit", end.truncatedTo(java.time.temporal.ChronoUnit.MINUTES), window.time());
            double semiMajor = window.scene().ellipse().semiMajorArcmin();
            assertTrue(semiMajor + "′", semiMajor <= 120 && semiMajor > 25);
            assertTrue(window.detailsText(), window.detailsText().contains("camera fields along the long axis"));
            assertTrue("beyond 3′ only detection recovers it: " + window.detailsText(), window.detailsText().contains("Only if detected"));
            assertTrue("a faint mover is advised to plan within the stretch", window.detailsText().contains("green stretch"));

            SwingUtilities.invokeAndWait(() -> {
                window.fieldWidthField().setText("200");
                window.fieldHeightField().setText("150");
                window.applyCamera();
            });
            window.awaitWork();
            // At the limit the 3σ semi-major axis is 2°: a 150′ field still needs three pointings along it.
            assertTrue(window.detailsText(), window.detailsText().contains("3 camera fields along the long axis"));

            SwingUtilities.invokeAndWait(() -> {
                window.latitudeField().setText("-33.9");
                window.longitudeField().setText("18.4");
                window.applySite();
            });
            window.awaitWork();
            window.awaitWork();
            assertEquals(-33.9, window.scene().site().latitudeDeg(), 1e-9);
            assertEquals(FollowUpPlanner.OWN_SETUP, window.scene().site().source());

            SwingUtilities.invokeAndWait(() -> window.tabs().setSelectedIndex(2));
            window.awaitWork();
            // Browsing pointings leaves the plan start and cadence stable until explicitly transferred.
            SwingUtilities.invokeAndWait(() -> rows(window.tablePanel()).setSelectedItem(6));
            SwingUtilities.invokeAndWait(() -> find(window.tablePanel(), "Save plan…").doClick());
            String original = saved.get();
            Instant earlier = window.time().minus(Duration.ofDays(1));
            SwingUtilities.invokeAndWait(() -> window.showTime(earlier));
            window.awaitWork();
            assertEquals("rows kept", 6, rows(window.tablePanel()).getSelectedItem());
            SwingUtilities.invokeAndWait(() -> find(window.tablePanel(), "Save plan…").doClick());
            assertEquals("the moving cursor must not regenerate the plan", original, saved.get());
            SwingUtilities.invokeAndWait(() -> find(window.tablePanel(), "Start plan at selected time").doClick());
            SwingUtilities.invokeAndWait(() -> find(window.tablePanel(), "Save plan…").doClick());
            assertNotNull(saved.get());
            assertTrue(saved.get().startsWith("T1"));
            assertNotEquals("the explicit transfer must change plan time", original, saved.get());
        } finally {
            SwingUtilities.invokeAndWait(window::dispose);
        }
    }

    /** The field asked of Gaia is a square of the chart's width around the prediction. */
    @Test public void gaiaFieldIsTheChartSquare() {
        var field = FollowUpPlanner.squareField(new RecoveryEphemeris.Direction(120, 30), 1.0);
        assertEquals(1.0, SkyMath.separationDegrees(field.cornerRa[0], field.cornerDec[0], field.cornerRa[1], field.cornerDec[1]), 0.01);
        assertEquals(1.0, SkyMath.separationDegrees(field.cornerRa[1], field.cornerDec[1], field.cornerRa[2], field.cornerDec[2]), 0.01);
        assertTrue("the first corner is north-west of the centre", field.cornerDec[0] > 30 && field.cornerRa[0] < 120);
    }

    private static BufferedImage image(JComponent view) throws Exception {
        var image = new AtomicReference<BufferedImage>();
        SwingUtilities.invokeAndWait(() -> image.set(FollowUpSkyViews.image(view, 600, 600)));
        return image.get();
    }

    private static int count(BufferedImage image, Color colour) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 0xff, g = (rgb >> 8) & 0xff, b = rgb & 0xff;
                if (Math.abs(r - colour.getRed()) < 40 && Math.abs(g - colour.getGreen()) < 40 && Math.abs(b - colour.getBlue()) < 50) count++;
            }
        }
        return count;
    }

    @SuppressWarnings("unchecked")
    private static JComboBox<Integer> rows(Container parent) {
        List<JComboBox<Integer>> boxes = new ArrayList<>();
        collect(parent, boxes);
        return boxes.get(1);
    }

    @SuppressWarnings("unchecked")
    private static void collect(Container parent, List<JComboBox<Integer>> boxes) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JComboBox<?> box) boxes.add((JComboBox<Integer>) box);
            else if (child instanceof Container nested) collect(nested, boxes);
        }
    }

    private static JButton find(Container parent, String text) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JButton button && text.equals(button.getText())) return button;
            if (child instanceof Container nested) {
                JButton found = find(nested, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** The header's advice names the last night one camera field covers, or says a mosaic is needed from the start. */
    @Test public void fieldReachAdvice() {
        var night = new eu.startales.spacepixels.mpc.FollowUpForecast.Window(Instant.parse("2026-12-14T19:00:00Z"),
                Instant.parse("2026-12-15T03:10:00Z"));
        assertEquals("", FollowUpPlanner.fieldReachHtml(null));
        assertTrue(FollowUpPlanner.fieldReachHtml(new eu.startales.spacepixels.mpc.FollowUpForecast.FieldReach(null, false))
                .contains("A mosaic is needed from the first night"));
        assertTrue(FollowUpPlanner.fieldReachHtml(new eu.startales.spacepixels.mpc.FollowUpForecast.FieldReach(night, true))
                .contains("every night"));
        String until = FollowUpPlanner.fieldReachHtml(new eu.startales.spacepixels.mpc.FollowUpForecast.FieldReach(night, false));
        assertTrue(until, until.contains("Observe by the night ending " + FollowUpSkyViews.TIME.format(night.end())));
    }

    /** The zoom button's tooltip names the night by its UTC dates. */
    @Test public void zoomTooltipNamesTheNight() {
        var night = new eu.startales.spacepixels.mpc.FollowUpForecast.Window(Instant.parse("2026-12-14T19:00:00Z"),
                Instant.parse("2026-12-15T03:10:00Z"));
        assertEquals("Show only the night of 14 Dec – 15 Dec (UTC) on the time line", FollowUpPlanner.zoomNightTip(night));
        assertEquals("Show only the selected night on the time line", FollowUpPlanner.zoomNightTip(null));
    }
}
