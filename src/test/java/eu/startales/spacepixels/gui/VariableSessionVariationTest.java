/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Verifies VSX amplitude parsing, session-span variation estimates, hover wording and slider thresholds. */
public class VariableSessionVariationTest {

    private static final long THREE_HOURS = 3L * 3_600_000L;

    @Test
    public void amplitudeHandlesFlagsPassbandsAndLimits() {
        assertEquals(0.45, VariableSessionVariation.amplitude(amplitudeStar(0.45, null)), 1e-9);
        assertEquals(0.45, VariableSessionVariation.amplitude(amplitudeStar(0.45, ">")), 1e-9);
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(amplitudeStar(0.45, "<"))));
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(amplitudeStar(0.0, null))));
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(amplitudeStar(null, null))));

        assertEquals(0.8, VariableSessionVariation.amplitude(rangeStar(12.0, 12.8, "V", "V", null, null)), 1e-9);
        assertEquals(0.8, VariableSessionVariation.amplitude(rangeStar(12.0, 12.8, null, null, null, null)), 1e-9);
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(rangeStar(12.0, 12.8, "V", "R", null, null))));
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(rangeStar(12.8, 12.8, "V", "V", null, null))));
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(rangeStar(13.0, 12.8, "V", "V", null, null))));

        // Lower-limit faintest (min > X) and upper-limit brightest (max < X) preserve at least the listed range.
        assertEquals(0.8, VariableSessionVariation.amplitude(rangeStar(12.0, 12.8, "V", "V", "<", ">")), 1e-9);
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(rangeStar(12.0, 12.8, "V", "V", ">", null))));
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(rangeStar(12.0, 12.8, "V", "V", null, "<"))));
        assertTrue(Double.isNaN(VariableSessionVariation.amplitude(null)));
    }

    @Test
    public void sessionChangeUsesSineCurveUpToHalfACycle() {
        SkyCatalogue.VariableStar fast = rangeStar(12.0, 12.6, "V", "V", null, null);
        fast.periodDays = 2.5 / 24.0;
        assertEquals(0.6, VariableSessionVariation.sessionChange(fast, THREE_HOURS), 1e-9);

        SkyCatalogue.VariableStar boundary = rangeStar(12.0, 12.6, "V", "V", null, null);
        boundary.periodDays = 6.0 / 24.0;
        assertEquals(0.6, VariableSessionVariation.sessionChange(boundary, THREE_HOURS), 1e-9);

        SkyCatalogue.VariableStar quarter = rangeStar(12.0, 13.0, "V", "V", null, null);
        quarter.periodDays = 12.0 / 24.0;
        assertEquals(Math.sin(Math.PI / 4.0), VariableSessionVariation.sessionChange(quarter, THREE_HOURS), 1e-9);

        SkyCatalogue.VariableStar mira = rangeStar(8.0, 13.0, "V", "V", null, null);
        mira.periodDays = 300.0;
        double miraChange = VariableSessionVariation.sessionChange(mira, THREE_HOURS);
        assertEquals(5.0 * Math.sin(Math.PI * (3.0 / 24.0) / 300.0), miraChange, 1e-9);
        assertTrue(miraChange < 0.01);

        SkyCatalogue.VariableStar lowerLimit = rangeStar(12.0, 12.6, "V", "V", null, null);
        lowerLimit.periodDays = 2.0 / 24.0;
        lowerLimit.periodLimit = ">";
        assertTrue(Double.isNaN(VariableSessionVariation.sessionChange(lowerLimit, THREE_HOURS)));
        assertTrue(Double.isNaN(VariableSessionVariation.sessionChange(fast, 0)));
        assertTrue(Double.isNaN(VariableSessionVariation.sessionChange(fast, -1)));

        SkyCatalogue.VariableStar noPeriod = rangeStar(12.0, 12.6, "V", "V", null, null);
        assertTrue(Double.isNaN(VariableSessionVariation.sessionChange(noPeriod, THREE_HOURS)));
    }

    @Test
    public void hoverNoteFormatsReachableAndSubHundredthChanges() {
        SkyCatalogue.VariableStar rrLyrae = rangeStar(11.0, 11.9, "V", "V", null, null);
        rrLyrae.periodDays = 0.5;
        assertEquals("up to ~0.64 mag in 3.0 h", VariableSessionVariation.hoverNote(rrLyrae, THREE_HOURS));

        SkyCatalogue.VariableStar mira = rangeStar(8.0, 13.0, "V", "V", null, null);
        mira.periodDays = 300.0;
        assertEquals("<0.01 mag in 3.0 h", VariableSessionVariation.hoverNote(mira, THREE_HOURS));

        assertNull(VariableSessionVariation.hoverNote(rrLyrae, 0));
        assertNull(VariableSessionVariation.hoverNote(rangeStar(11.0, 11.9, "V", "V", null, null), THREE_HOURS));
    }

    @Test
    public void sliderThresholdsAreDescendingUpToMaxChange() {
        assertNull(VariableSessionVariation.sliderThresholds(null, THREE_HOURS));
        assertNull(VariableSessionVariation.sliderThresholds(List.of(), THREE_HOURS));

        SkyCatalogue.VariableStar tiny = amplitudeStar(0.01, null);
        tiny.periodDays = 1.0 / 24.0;
        assertNull(VariableSessionVariation.sliderThresholds(List.of(tiny), THREE_HOURS));

        SkyCatalogue.VariableStar moderate = amplitudeStar(0.22, null);
        moderate.periodDays = 1.0 / 24.0;
        assertNull(VariableSessionVariation.sliderThresholds(List.of(moderate), 0));
        assertArrayEquals(new double[]{0.20, 0.15, 0.10, 0.05, 0.02},
                VariableSessionVariation.sliderThresholds(List.of(moderate), THREE_HOURS), 1e-9);
    }

    private static SkyCatalogue.VariableStar amplitudeStar(Double amplitude, String minLimit) {
        SkyCatalogue.VariableStar star = new SkyCatalogue.VariableStar();
        star.minIsAmplitude = true;
        star.min = amplitude;
        star.minLimit = minLimit;
        return star;
    }

    private static SkyCatalogue.VariableStar rangeStar(Double max, Double min, String maxBand, String minBand,
                                                       String maxLimit, String minLimit) {
        SkyCatalogue.VariableStar star = new SkyCatalogue.VariableStar();
        star.max = max;
        star.min = min;
        star.maxBand = maxBand;
        star.minBand = minBand;
        star.maxLimit = maxLimit;
        star.minLimit = minLimit;
        return star;
    }
}
