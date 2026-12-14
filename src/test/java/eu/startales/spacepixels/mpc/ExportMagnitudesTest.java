package eu.startales.spacepixels.mpc;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/** The magnitudes of an MPC file: best effort, with each session without them saying why. */
public class ExportMagnitudesTest {
    @Test
    public void aSessionWithoutMagnitudesSaysWhyAndTheFileStillHasItsPositions() {
        MpcObservation a = new MpcObservation(1, 1_000, 60_000, 0, 0, 10.0, 0.0, 0.1, 0.1, "Gaia3", "");
        MpcObservation b = new MpcObservation(2, 2_000, 60_000, 0, 0, 10.1, 0.0, 0.1, 0.1, "Gaia3", "");
        var tracklet = new AdesPsv.Tracklet(null, null, "S000001", List.of(a, b));
        var result = ExportMagnitudes.measure(List.of(tracklet), Map.of(a, "night", b, "night"), Map.of(),
                session -> ExportMagnitudes.Frames.none("The session has no saved Gaia catalogue."), new LinkedHashMap<>(),
                new java.io.PrintStream(java.io.OutputStream.nullOutputStream()), () -> false);
        assertEquals(Map.of(), result.photometry());
        assertEquals("No magnitudes. S000001 on night: The session has no saved Gaia catalogue.", ExportMagnitudes.summary(result, 2));
        String file = AdesPsv.write(List.of(new AdesPsv.Block(context(), List.of(tracklet))), result.photometry());
        assertEquals(2, file.lines().filter(l -> l.contains("|S000001 ")).count());
    }

    private static AdesPsv.Context context() {
        return new AdesPsv.Context("W84", "A. Tester", List.of("A. Observer"), List.of("A. Tester"), "Reflector", 4.0, "CCD", "CCD", null);
    }
}
