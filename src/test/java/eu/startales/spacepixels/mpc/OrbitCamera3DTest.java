package eu.startales.spacepixels.mpc;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Headless unit tests for {@link OrbitCamera3D}: orientation without gimbal lock, logarithmic zoom limits,
 * near-plane segment clipping, smooth transitions and sky-dome star projection.
 */
public class OrbitCamera3DTest {

    /** Top-down north ecliptic pole view maps +X right and +Y up without gimbal lock. */
    @Test
    public void topDownViewMapsEclipticAxesWithoutGimbalLock() {
        var cam = new OrbitCamera3D();
        cam.setImmediate(Math.toRadians(-90.0), Math.PI * 0.5, 2.0);
        var origin = cam.project(0, 0, 0, 800, 600);
        var plusX = cam.project(1, 0, 0, 800, 600);
        var plusY = cam.project(0, 1, 0, 800, 600);
        assertNotNull(origin);
        assertNotNull(plusX);
        assertNotNull(plusY);
        assertEquals(400.0, origin.sx(), 1e-6);
        assertEquals(300.0, origin.sy(), 1e-6);
        assertTrue("+X must lie to the right of origin", plusX.sx() > origin.sx() + 100);
        assertEquals(origin.sy(), plusX.sy(), 1e-6);
        assertTrue("+Y must lie above origin on screen", plusY.sy() < origin.sy() - 100);
        assertEquals(origin.sx(), plusY.sx(), 1e-6);
    }

    /** Edge-on view maps +Z (north ecliptic inclination) straight upward on screen. */
    @Test
    public void edgeOnViewMapsInclinationVertically() {
        var cam = new OrbitCamera3D();
        cam.setImmediate(Math.toRadians(-90.0), 0.0, 2.0);
        var origin = cam.project(0, 0, 0, 800, 600);
        var north = cam.project(0, 0, 1.0, 800, 600);
        assertNotNull(origin);
        assertNotNull(north);
        assertEquals(origin.sx(), north.sx(), 1e-6);
        assertTrue("+Z must project above the ecliptic line", north.sy() < origin.sy() - 100);
    }

    /** Zoom respects both the close NEO flyby floor and outer Solar System ceiling. */
    @Test
    public void zoomClampsToSupportedRange() {
        var cam = new OrbitCamera3D();
        cam.setImmediate(0, 0.4, 2.0);
        for (int k = 0; k < 100; k++) cam.zoomBy(0.5);
        assertEquals(OrbitCamera3D.MIN_VIEW_RADIUS_AU, cam.viewRadiusAu(), 1e-12);
        for (int k = 0; k < 100; k++) cam.zoomBy(2.0);
        assertEquals(OrbitCamera3D.MAX_VIEW_RADIUS_AU, cam.viewRadiusAu(), 1e-12);
    }

    /** Near-plane clipping safely trims segments crossing the camera eye and culls segments behind it. */
    @Test
    public void nearPlaneClippingHandlesSegmentsCrossingCamera() {
        var cam = new OrbitCamera3D();
        cam.setImmediate(Math.toRadians(-90.0), 0.0, 1.0); // eye sits on -Y at y = -eyeDistanceAu()
        double eyeY = -cam.eyeDistanceAu();
        var behind = cam.projectSegment(new double[]{0, eyeY - 2.0, 0}, new double[]{0, eyeY - 0.5, 0}, 800, 600);
        assertNull("Segment wholly behind the eye must be culled", behind);

        var crossing = cam.projectSegment(new double[]{0, eyeY - 1.0, 0}, new double[]{0.5, 1.0, 0}, 800, 600);
        assertNotNull("Crossing segment must clip cleanly to the near plane", crossing);
        assertTrue(Double.isFinite(crossing.x1()) && Double.isFinite(crossing.y1()));
        assertTrue(Double.isFinite(crossing.x2()) && Double.isFinite(crossing.y2()));
    }

    /** Animated preset transition eases cleanly to the exact target and stops transitioning. */
    @Test
    public void smoothPresetTransitionReachesTargetAndStops() {
        var cam = new OrbitCamera3D();
        cam.setImmediate(0.0, 0.2, 3.0);
        long t0 = 1_000_000_000L;
        cam.animateTo(Math.toRadians(-90.0), Math.PI * 0.5, 1.5, t0);
        assertTrue(cam.isTransitioning());
        assertTrue(cam.stepTransition(t0 + 120_000_000L));
        assertTrue(cam.isTransitioning());
        assertTrue(cam.stepTransition(t0 + 500_000_000L));
        assertFalse(cam.isTransitioning());
        assertEquals(Math.toRadians(-90.0), cam.azimuth(), 1e-9);
        assertEquals(Math.PI * 0.5, cam.elevation(), 1e-9);
        assertEquals(1.5, cam.viewRadiusAu(), 1e-9);
    }

    /** Sky-dome star projection projects stars in front of the camera and culls stars behind it. */
    @Test
    public void skyStarProjectionRespectsCameraForwardDirection() {
        var cam = new OrbitCamera3D();
        cam.setImmediate(Math.toRadians(-90.0), 0.0, 2.0); // camera looks toward +Y
        double[] front = cam.projectSkyDirection(0, 1, 0, 800, 600);
        double[] back = cam.projectSkyDirection(0, -1, 0, 800, 600);
        assertNotNull(front);
        assertEquals(400.0, front[0], 1e-6);
        assertEquals(300.0, front[1], 1e-6);
        assertNull(back);
    }

    /** Headless OrbitScene3D renders distinct 3D, top-down and edge-on views with optional Find_Orb overlay and uncertainty cloud. */
    @Test
    public void headlessOrbitSceneRendersAllThreeEvidenceViews() {
        var sp = new FindOrb.Orbit("2022-09-11T16:00:00Z", 2459834.167, 3.0906, null, 0.0489, null,
                8.43, null, 185.2, null, 210.4, null, 315.8, null, 2.9395, null,
                null, 0.06, 22, null, null, null,
                java.util.List.of(new FindOrb.Residual("2022-08-24T05:13:22Z", 0.01, -0.02, true),
                        new FindOrb.Residual("2022-10-02T03:09:46Z", 0.03, -0.04, true)),
                null, 2460100.0);
        var fo = new FindOrb.Orbit("2022-09-11T16:00:00Z", 2459834.167, 3.0911, 0.002, 0.0484, 0.003,
                8.44, 0.05, 185.3, 0.2, 210.1, 0.8, 316.0, 0.9, 2.9415, 0.004,
                18.55, 0.05, 22, 0.0, 1.94, 4.86, java.util.List.of(), "2025-11-17", 2460100.0);
        var sample = new FindOrb.Orbit("2022-09-11T16:00:00Z", 2459834.167, 3.12, null, 0.06, null,
                8.6, null, 185.5, null, 209.0, null, 317.0, null, 2.93, null,
                null, 0.08, 22, null, null, null, java.util.List.of(), null, 2460100.0);

        var img3d = OrbitScene3D.renderEvidenceView("A01", sp, fo, java.util.List.of(sample), 6,
                OrbitScene3D.ViewPreset.PERSPECTIVE_3D, 600, 360, 1.0);
        var imgTop = OrbitScene3D.renderEvidenceView("A01", sp, fo, java.util.List.of(sample), 6,
                OrbitScene3D.ViewPreset.TOP_DOWN, 480, 360, 1.0);
        var imgEdge = OrbitScene3D.renderEvidenceView("A01", sp, fo, java.util.List.of(sample), 6,
                OrbitScene3D.ViewPreset.EDGE_ON, 480, 360, 1.0);
        assertEquals(600, img3d.getWidth());
        assertEquals(360, img3d.getHeight());
        assertEquals(480, imgTop.getWidth());
        assertEquals(480, imgEdge.getWidth());
        int diff = 0;
        for (int y = 0; y < 360; y += 3) {
            for (int x = 0; x < 480; x += 3) {
                if (imgTop.getRGB(x, y) != imgEdge.getRGB(x, y)) diff++;
            }
        }
        assertTrue("Top-down and edge-on views must differ substantially", diff > 500);
    }
}
