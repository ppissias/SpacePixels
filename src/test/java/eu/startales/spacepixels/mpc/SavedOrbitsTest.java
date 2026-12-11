package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.Assert.*;

/** The last computed orbits kept beside a report, and the fingerprint of what each was fitted to. */
public class SavedOrbitsTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static final ObservingSite SITE = new ObservingSite(37.98, 23.72, 200.0, ObservingSite.FROM_CONFIGURATION);
    private static final ObservingSite OTHER_SITE = new ObservingSite(-30.0, -70.0, 2000.0, ObservingSite.FROM_HEADER);

    private static MpcObservation observation(long millis, double ra) {
        return new MpcObservation(1, millis, 60_000, 10, 10, ra, 5.0, 0.3, 0.3, "Gaia3", null);
    }

    private static FindOrb.Orbit orbit(double a) {
        return new FindOrb.Orbit("", 2458362.5, a, 0.2, .1, null, 11., null, 336., null, 286., null, 42., null, a * .9, null,
                15.0, 0.4, 3, null, null, null, List.of(new FindOrb.Residual("2018-09-01T00:00:00Z", 0.1, -0.2, true)), "built-in");
    }

    /** An entry is read back as written, with its samples; an empty map removes the file. */
    @Test public void savesAndLoads() throws Exception {
        File report = folder.newFolder("detections_1");
        var entries = new LinkedHashMap<String, SavedOrbits.Entry>();
        entries.put("T1", new SavedOrbits.Entry("T1", "abc", "2026-12-11T14:02:00Z", orbit(3), List.of(orbit(3.1)),
                List.of(orbit(3.1), orbit(2.9)), null, "FITS header", 1));
        SavedOrbits.save(report, entries);
        var read = SavedOrbits.load(report).get("T1");
        assertEquals(entries.get("T1"), read);
        assertEquals(2, read.recoverySamples().size());
        assertFalse(new File(report, SavedOrbits.FILE_NAME + ".part").exists());
        SavedOrbits.save(report, new LinkedHashMap<>());
        assertFalse(new File(report, SavedOrbits.FILE_NAME).exists());
    }

    /** A damaged file is read as no saved orbits, so the window offers a new fit. */
    @Test public void unreadableFileGivesNothing() throws Exception {
        File report = folder.newFolder("detections_2");
        Files.writeString(new File(report, SavedOrbits.FILE_NAME).toPath(), "{not json", StandardCharsets.UTF_8);
        assertTrue(SavedOrbits.load(report).isEmpty());
        Files.writeString(new File(report, SavedOrbits.FILE_NAME).toPath(), "[{\"id\":\"T1\"}]", StandardCharsets.UTF_8);
        assertTrue("an entry without its orbit is left out", SavedOrbits.load(report).isEmpty());
    }

    /**
     * The fingerprint ignores the order of nights and observations, and changes with a left-out observation, a moved
     * position, another site or a newly linked night with observations; a linked night without observations adds nothing.
     */
    @Test public void inputsFollowWhatTheFitUses() {
        var own = List.of(observation(1000, 10.0), observation(2000, 10.1), observation(3000, 10.2));
        var other = List.of(observation(90_000_000, 12.0), observation(90_100_000, 12.1));
        String base = SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(SITE, own)));
        assertEquals(base, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(SITE, own.reversed()))));
        assertEquals(base, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(SITE, own), new SavedOrbits.NightInput(OTHER_SITE, List.of()))));
        assertNotEquals(base, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(SITE, own.subList(0, 2)))));
        assertNotEquals(base, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(SITE,
                List.of(observation(1000, 10.0), observation(2000, 10.1), observation(3000, 10.2001))))));
        assertNotEquals(base, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(OTHER_SITE, own))));
        assertNotEquals(base, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(null, own))));
        String linked = SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(SITE, own), new SavedOrbits.NightInput(OTHER_SITE, other)));
        assertNotEquals(base, linked);
        assertEquals(linked, SavedOrbits.inputs(List.of(new SavedOrbits.NightInput(OTHER_SITE, other), new SavedOrbits.NightInput(SITE, own))));
    }
}
