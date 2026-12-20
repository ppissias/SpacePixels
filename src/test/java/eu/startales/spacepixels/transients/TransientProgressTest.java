/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import org.junit.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/** The whole-run percentage of a fixed-camera run: shares by expected work, steps within a stage, the 99 % cap. */
public class TransientProgressTest {

    /** Each stage moves the bar through its own share of the planned work. */
    @Test
    public void stagesTakeTheirShareOfTheBar() {
        List<Integer> percents = new ArrayList<>();
        TransientProgress progress = new TransientProgress((percent, line) -> percents.add(percent));
        Map<TransientProgress.Stage, Double> plan = new EnumMap<>(TransientProgress.Stage.class);
        plan.put(TransientProgress.Stage.SCREEN, 20.0);
        plan.put(TransientProgress.Stage.DETECT, 60.0);
        plan.put(TransientProgress.Stage.REPORT, 20.0);
        progress.plan(plan);
        progress.begin(TransientProgress.Stage.SCREEN);
        progress.step(1, 2);
        assertEquals(10, progress.percent());
        progress.begin(TransientProgress.Stage.DETECT);
        assertEquals(20, progress.percent());
        progress.step(3, 4);
        assertEquals(65, progress.percent());
        progress.begin(TransientProgress.Stage.REPORT);
        assertEquals(80, progress.percent());
        progress.within(1.0);
        assertEquals("the bar stops short of 100 until the run has finished", 99, progress.percent());
    }

    /** A stage that is not planned, such as decoding without RAW frames, takes no share. */
    @Test
    public void anUnplannedStageTakesNoShare() {
        TransientProgress progress = new TransientProgress(null);
        Map<TransientProgress.Stage, Double> plan = new EnumMap<>(TransientProgress.Stage.class);
        plan.put(TransientProgress.Stage.SCREEN, 50.0);
        plan.put(TransientProgress.Stage.DETECT, 50.0);
        progress.plan(plan);
        progress.begin(TransientProgress.Stage.DECODE);
        progress.step(5, 10);
        assertEquals(0, progress.percent());
        progress.begin(TransientProgress.Stage.SENSITIVITY);
        assertEquals(99, progress.percent());
    }

    /** A refresh sends the last line again only to a window, never twice to the command line's printed log. */
    @Test
    public void refreshResendsOnlyToAPercentListener() {
        List<String> printed = new ArrayList<>();
        TransientProgress lines = TransientProgress.lines(printed::add);
        List<String> shown = new ArrayList<>();
        TransientProgress window = new TransientProgress((percent, line) -> shown.add(percent + " " + line));
        Map<TransientProgress.Stage, Double> plan = new EnumMap<>(TransientProgress.Stage.class);
        plan.put(TransientProgress.Stage.DECODE, 100.0);
        for (TransientProgress progress : List.of(lines, window)) {
            progress.plan(plan);
            progress.begin(TransientProgress.Stage.DECODE);
            progress.accept("RAW decoded 0/100");
            progress.step(40, 100);
            progress.refresh();
            progress.refresh();
        }
        assertEquals(List.of("RAW decoded 0/100"), printed);
        assertEquals(List.of("0 RAW decoded 0/100", "40 RAW decoded 0/100"), shown);
    }
}
