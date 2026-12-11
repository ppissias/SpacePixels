package eu.startales.spacepixels.tools.cli;

import com.google.gson.Gson;
import eu.startales.spacepixels.mpc.MpcObservation;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * The {@code evidence} command's helpers: paragraphs of an --about file, frames spread over a night, a night's motion,
 * and the program of a session from {@code mpc_context.json}.
 */
public class EvidenceStepsTest {
    @Test
    public void aboutFilesSplitIntoParagraphsAtBlankLines() {
        assertEquals(List.of("First line joined.", "Second paragraph."),
                EvidenceSteps.paragraphs("First line\r\njoined.\r\n\r\n  \nSecond paragraph.\n"));
    }

    @Test
    public void framesAreSpreadFromTheFirstToTheLast() {
        List<Integer> frames = java.util.stream.IntStream.range(0, 115).boxed().toList();
        List<Integer> chosen = EvidenceSteps.spread(frames, 40);
        assertEquals(40, chosen.size());
        assertEquals(0, (int) chosen.getFirst());
        assertEquals(114, (int) chosen.getLast());
        assertEquals("a short visit is kept whole", List.of(1, 2, 3), EvidenceSteps.spread(List.of(1, 2, 3), 40));
    }

    @Test
    public void aNightsMotionIsItsRateAndPositionAngle() {
        // 36″ east in one hour at the equator.
        MpcObservation a = new MpcObservation(1, 0, 60_000, 0, 0, 10.0, 0.0, 0.1, 0.1, "Gaia3", "");
        MpcObservation b = new MpcObservation(2, 3_600_000, 60_000, 0, 0, 10.01, 0.0, 0.1, 0.1, "Gaia3", "");
        assertEquals("36.0″/h at 90°", EvidenceSteps.motion(List.of(a, b)));
        assertNull(EvidenceSteps.motion(List.of(a)));
    }

    @Test
    public void aSessionsProgramComesFromItsObserverGroup() {
        MpcContextFile file = new Gson().fromJson("""
                { "observers": [ { "sessions": ["2022-08-23_*"], "names": ["A. Observer"], "program": "2019A-0001" },
                                 { "sessions": ["*"], "names": ["B. Observer"] } ] }""", MpcContextFile.class);
        assertEquals("2019A-0001", file.group("2022-08-23_field_S29").program);
        assertNull(file.group("2022-08-24_field_S29").program);
        assertEquals(List.of("B. Observer"), file.group("2022-08-24_field_S29").names);
    }
}
