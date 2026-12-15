package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.OrbitCamera3D;
import eu.startales.spacepixels.mpc.OrbitScene3D;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.List;

/**
 * Interactive Swing wrapper around {@link OrbitScene3D} for {@link OrbitViewerDialog}. Handles mouse drag rotation,
 * wheel zoom, pan, Swing repainting and high-DPI PNG export while sharing the headless 3D renderer with evidence packs.
 */
final class OrbitCanvas3D extends JComponent {
    /** Camera focus target mode. */
    enum FocusMode {
        SUN("Sun", OrbitScene3D.FocusMode.SUN),
        OBJECT("Object", OrbitScene3D.FocusMode.OBJECT),
        EARTH("Earth", OrbitScene3D.FocusMode.EARTH);

        private final String label;
        private final OrbitScene3D.FocusMode sceneMode;

        FocusMode(String label, OrbitScene3D.FocusMode sceneMode) {
            this.label = label;
            this.sceneMode = sceneMode;
        }

        OrbitScene3D.FocusMode toSceneMode() { return sceneMode; }

        @Override public String toString() { return label; }
    }

    private final OrbitScene3D scene = new OrbitScene3D();
    private Runnable onCameraChanged = () -> { };
    private FocusMode focusMode = FocusMode.SUN;

    // Mouse drag state.
    private int dragLastX, dragLastY;
    private boolean draggingOrbit, draggingPan;

    OrbitCanvas3D() {
        setOpaque(true);
        setBackground(new Color(8, 11, 20));
        setPreferredSize(new Dimension(UiStyle.space(660), UiStyle.space(540)));
        setMinimumSize(new Dimension(UiStyle.space(360), UiStyle.space(320)));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        installMouseControls();
    }

    /** Registers a callback invoked whenever camera transitions need the animation timer running. */
    void setOnCameraChanged(Runnable callback) {
        this.onCameraChanged = callback == null ? () -> { } : callback;
    }

    /** Exposes the underlying camera for unit tests and keyboard/button controls. */
    OrbitCamera3D camera() { return scene.camera(); }

    /** Sets the displayed orbit(s) without an uncertainty sample cloud. */
    void setOrbit(String label, FindOrb.Orbit orbit, FindOrb.Orbit alone, int nightsCount, boolean resetCamera) {
        setOrbit(label, orbit, alone, List.of(), nightsCount, resetCamera);
    }

    /**
     * Sets the displayed orbit(s) and optional Monte Carlo / Statistical Ranging sample orbits for 3D uncertainty
     * cloud rendering, recomputes cached 3D paths, and frames the camera cleanly.
     */
    void setOrbit(String label, FindOrb.Orbit orbit, FindOrb.Orbit alone, List<FindOrb.Orbit> samples,
                  int nightsCount, boolean resetCamera) {
        scene.setOrbit(label, orbit, alone, samples, nightsCount, resetCamera);
        if (resetCamera) this.focusMode = FocusMode.SUN;
        repaint();
    }

    /** Updates the simulation Julian Date (used by playback and timeline scrubbing). */
    void setSimulationJd(double jd) {
        scene.setSimulationJd(jd);
        repaint();
    }

    /** Returns the current simulation Julian Date. */
    double simulationJd() { return scene.simulationJd(); }

    /** Sets the camera focus mode (Sun, Object, or Earth) and clears any manual pan offset. */
    void setFocusMode(FocusMode mode) {
        this.focusMode = mode == null ? FocusMode.SUN : mode;
        scene.setFocusMode(this.focusMode.toSceneMode());
        repaint();
    }

    FocusMode focusMode() { return focusMode; }

    void setShowGridAndStems(boolean show) { scene.setShowGridAndStems(show); repaint(); }
    void setShowLabels(boolean show) { scene.setShowLabels(show); repaint(); }
    void setShowSightline(boolean show) { scene.setShowSightline(show); repaint(); }
    void setShowTrail(boolean show) { scene.setShowTrail(show); repaint(); }
    void setShowSingleNight(boolean show) { scene.setShowComparison(show); repaint(); }
    void setShowUncertaintyCloud(boolean show) { scene.setShowUncertaintyCloud(show); repaint(); }

    /** Smoothly animates the camera to the angled 3D perspective preset. */
    void animateTo3DView() {
        camera().animateTo(OrbitCamera3D.DEFAULT_AZIMUTH, OrbitCamera3D.DEFAULT_ELEVATION, camera().viewRadiusAu(), System.nanoTime());
        onCameraChanged.run();
        repaint();
    }

    /** Smoothly animates the camera to the North Ecliptic Pole (classic top-down view). */
    void animateToTopView() {
        camera().animateTo(Math.toRadians(-90.0), Math.PI * 0.5, camera().viewRadiusAu(), System.nanoTime());
        onCameraChanged.run();
        repaint();
    }

    /** Smoothly animates the camera to an edge-on view of the ecliptic plane to highlight inclination. */
    void animateToEdgeOnView() {
        camera().animateTo(scene.edgeOnAzimuth(), 0.0, camera().viewRadiusAu(), System.nanoTime());
        onCameraChanged.run();
        repaint();
    }

    /** Smoothly resets camera orientation, zoom and pan to frame the orbit cleanly. */
    void animateResetView() {
        camera().animateTo(OrbitCamera3D.DEFAULT_AZIMUTH, OrbitCamera3D.DEFAULT_ELEVATION, scene.defaultFitRadiusAu(), System.nanoTime());
        onCameraChanged.run();
        repaint();
    }

    /** Smoothly fits zoom to the orbit without changing the current viewing angle. */
    void animateFitZoom() {
        camera().animateTo(camera().azimuth(), camera().elevation(), scene.defaultFitRadiusAu(), System.nanoTime());
        onCameraChanged.run();
        repaint();
    }

    /** Zooms in or out smoothly by a fixed step factor. */
    void zoomStep(boolean zoomIn) {
        camera().zoomBy(zoomIn ? 0.78 : 1.28);
        repaint();
    }

    /** Advances any smooth camera transition; returns true if more frames are needed. */
    boolean stepCameraTransition(long nowNanos) {
        boolean moved = camera().stepTransition(nowNanos);
        if (moved) repaint();
        return camera().isTransitioning();
    }

    /**
     * Renders the current 3D view into a crisp supersampled off-screen {@link BufferedImage} of logical size
     * {@code logicalWidth x logicalHeight} scaled by {@code pixelScale}, optionally suppressing interactive hint text
     * for clean saved pictures.
     */
    BufferedImage renderSnapshot(int logicalWidth, int logicalHeight, double pixelScale, boolean forExport) {
        return scene.renderSnapshot(logicalWidth, logicalHeight, pixelScale, forExport, UiStyle.bodyFont(), UiStyle.space(10) / 10.0);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            scene.paint(g, getWidth(), getHeight(), false, UiStyle.bodyFont(), UiStyle.space(10) / 10.0);
        } finally {
            g.dispose();
        }
    }

    private void installMouseControls() {
        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                dragLastX = e.getX();
                dragLastY = e.getY();
                boolean pan = SwingUtilities.isRightMouseButton(e) || SwingUtilities.isMiddleMouseButton(e) || e.isShiftDown();
                draggingPan = pan;
                draggingOrbit = !pan && SwingUtilities.isLeftMouseButton(e);
                setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            }

            @Override public void mouseReleased(MouseEvent e) {
                draggingOrbit = false;
                draggingPan = false;
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }

            @Override public void mouseDragged(MouseEvent e) {
                int dx = e.getX() - dragLastX;
                int dy = e.getY() - dragLastY;
                dragLastX = e.getX();
                dragLastY = e.getY();
                if (draggingOrbit) {
                    camera().orbitBy(-dx * 0.0085, dy * 0.0085);
                    repaint();
                } else if (draggingPan) {
                    camera().panByPixels(dx, dy, getWidth(), getHeight());
                    repaint();
                }
            }

            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    animateResetView();
                }
            }

            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                double clicks = e.getPreciseWheelRotation();
                if (clicks != 0) {
                    camera().zoomBy(Math.pow(1.14, clicks));
                    repaint();
                }
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
    }
}
