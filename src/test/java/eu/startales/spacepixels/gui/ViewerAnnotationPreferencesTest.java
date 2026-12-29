package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.BlinkSequence;
import eu.startales.spacepixels.fits.FitsFileInformation;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.UUID;
import java.util.prefs.Preferences;

import static org.junit.Assert.*;

/** Verifies persisted display choices, independent magnitude bands, variable session change and hover targets after filtering. */
public class ViewerAnnotationPreferencesTest {
    /** Missing and damaged values preserve the old display; valid choices survive viewer reconstruction. */
    @Test public void preferencesRoundTripAndRecoverFromInvalidLimits() throws Exception {
        Preferences storage = Preferences.userRoot().node("spacepixels-test/" + UUID.randomUUID());
        try {
            assertEquals(ViewerAnnotationPreferences.DEFAULT, ViewerAnnotationPreferences.load(storage));
            ViewerAnnotationPreferences chosen = new ViewerAnnotationPreferences(14.5, 12, 0.25, 18.5);
            chosen.save(storage);
            assertEquals(chosen, ViewerAnnotationPreferences.load(storage));
            storage.putDouble("faintestStar", Double.NaN);
            storage.putDouble("faintestVariable", 100);
            storage.putDouble("minVariableChange", -0.5);
            storage.putDouble("faintestSolarSystem", Double.POSITIVE_INFINITY);
            assertEquals(new ViewerAnnotationPreferences(99, 99, 0.0, 99), ViewerAnnotationPreferences.load(storage));
            storage.putDouble("minVariableChange", 25.0);
            assertEquals(0.0, ViewerAnnotationPreferences.load(storage).minVariableChange(), 1e-9);
            storage.putDouble("minVariableChange", Double.NaN);
            assertEquals(0.0, ViewerAnnotationPreferences.load(storage).minVariableChange(), 1e-9);
        } finally {
            storage.removeNode();
        }
    }

    /** Limits affect the intended layers, include boundary/unknown values and keep deep-sky objects visible. */
    @Test public void magnitudeLimitsRespectCategoriesAndUnknownValues() {
        ViewerAnnotationPreferences filters = new ViewerAnnotationPreferences(14, 12, 0.30, 18);
        assertTrue(filters.includes(mark(SkyMark.Kind.STAR, 14, 10)));
        assertFalse(filters.includes(mark(SkyMark.Kind.NAMED_STAR, 14.1, 10)));
        assertFalse(filters.includes(variableMark(13, 0.80, 10)));
        assertTrue(filters.includes(variableMark(11.5, 0.30, 10)));
        assertFalse(filters.includes(variableMark(11.5, 0.29, 10)));
        assertFalse("unknown session change is hidden while Change filter is active",
                filters.includes(variableMark(11.5, Double.NaN, 10)));
        assertTrue("unknown magnitude stays visible when session change qualifies",
                filters.includes(variableMark(Double.NaN, 0.50, 10)));
        assertTrue("unknown session change stays visible when Change filter is off",
                filters.withMinVariableChange(0.0).includes(variableMark(Double.NaN, Double.NaN, 10)));
        assertTrue(filters.includes(mark(SkyMark.Kind.DEEP_SKY, 20, 10)));
        assertTrue(filters.includes(mark(SkyMark.Kind.SOLAR_SYSTEM, 18, 10)));
        assertFalse(filters.includes(mark(SkyMark.Kind.SOLAR_SYSTEM, 18.4, 10)));
        assertTrue("an asteroid without a magnitude stays", filters.includes(mark(SkyMark.Kind.SOLAR_SYSTEM, Double.NaN, 10)));
        assertTrue(filters.withFaintestStar(15).includes(mark(SkyMark.Kind.STAR, 15, 10)));
        assertTrue(filters.withFaintestVariable(14).includes(variableMark(13, 0.50, 10)));
        assertTrue(filters.withFaintestSolarSystem(99).includes(mark(SkyMark.Kind.SOLAR_SYSTEM, 30, 10)));
        assertTrue(ViewerAnnotationPreferences.DEFAULT.includes(mark(SkyMark.Kind.VARIABLE, 100, 10)));
    }

    /** A mark within the limits can be hovered; filtering it out removes its stale hover target. */
    @Test public void filteredMarkersAndHoverAgreeWithoutNames() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FrameView view = new FrameView();
            view.setSize(400, 320);
            FitsFileInformation info = new FitsFileInformation("test.fit", "test.fit", true, 200, 160);
            view.showFrame(BlinkSequence.fromMono(info, new short[160][200]), new byte[1][65536], false);
            view.setSkyMarks(List.of(mark(SkyMark.Kind.STAR, 15, 100)), 18);
            view.setSkyPreferences(new ViewerAnnotationPreferences(16, 99, 0, 99));
            paint(view);
            assertNotNull(view.skyMarkAt(new Point(100, 80)));
            view.setSkyPreferences(new ViewerAnnotationPreferences(14, 99, 0, 99));
            assertNull(view.skyMarkAt(new Point(100, 80)));
            paint(view);
            assertNull(view.skyMarkAt(new Point(100, 80)));
        });
    }

    /** When Change filtering is active, zoomed-out thinning keeps the largest-change variable over a brighter small-change one. */
    @Test public void thinningPrioritizesLargestChangeWhenChangeFilterIsActive() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FrameView view = new FrameView();
            view.setSize(60, 50);
            FitsFileInformation info = new FitsFileInformation("test.fit", "test.fit", true, 200, 160);
            view.showFrame(BlinkSequence.fromMono(info, new short[160][200]), new byte[1][65536], false);
            ViewerLayerState layers = new ViewerLayerState(null);
            layers.setVisible(ViewerLayer.CATALOGUE, true);
            view.setLayers(layers.snapshot());
            SkyMark brightSmallChange = variableMark(9.0, 0.25, 40);
            SkyMark dimmerBigChange = variableMark(13.0, 1.20, 160);
            view.setSkyMarks(List.of(brightSmallChange, dimmerBigChange), 18);
            // Area 3,000 px² allows only one variable mark under SCREEN_AREA_PER_VARIABLE (2,500).
            view.setSkyPreferences(new ViewerAnnotationPreferences(99, 99, 0.0, 99));
            paint(view);
            assertNotNull("brightest wins without Change filter", view.skyMarkAt(new Point(40, 80)));
            assertNull(view.skyMarkAt(new Point(160, 80)));

            view.setSkyPreferences(new ViewerAnnotationPreferences(99, 99, 0.20, 99));
            paint(view);
            assertNull(view.skyMarkAt(new Point(40, 80)));
            assertNotNull("largest change wins with Change filter", view.skyMarkAt(new Point(160, 80)));
        });
    }

    /** Creates a catalogue marker at a fixed frame position without involving catalogue downloads. */
    private static SkyMark mark(SkyMark.Kind kind, double magnitude, double horizontalPixel) {
        return new SkyMark(kind, horizontalPixel, 80, magnitude, 0, 0, 0, "Test star", "Test star description");
    }

    private static SkyMark variableMark(double magnitude, double sessionDeltaMag, double horizontalPixel) {
        return new SkyMark(SkyMark.Kind.VARIABLE, horizontalPixel, 80, magnitude, 0, 0, 0,
                "Test variable", "Test variable description", true, sessionDeltaMag);
    }

    /** Paints the real marker renderer so hover assertions use the marks actually displayed. */
    private static void paint(FrameView view) {
        Graphics2D graphics = new BufferedImage(400, 320, BufferedImage.TYPE_INT_RGB).createGraphics();
        try {
            view.paint(graphics);
        } finally {
            graphics.dispose();
        }
    }
}
