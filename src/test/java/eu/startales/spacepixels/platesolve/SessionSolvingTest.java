package eu.startales.spacepixels.platesolve;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.fits.FitsFileInformation;
import org.junit.Test;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.Assert.*;

/** Shared session-solving helpers: solver names, error formatting and guards. */
public class SessionSolvingTest {
    @Test public void solverNamesAndTitles() {
        assertEquals("astap", SessionSolving.name(PlateSolveService.Solver.ASTAP));
        assertEquals("astrometry-net", SessionSolving.name(PlateSolveService.Solver.ASTROMETRY_NET));
        assertEquals("local", SessionSolving.name(PlateSolveService.Solver.LOCAL_SOLVER));
        assertEquals("ASTAP", SessionSolving.title(PlateSolveService.Solver.ASTAP));
        assertEquals("Astrometry.net (online)", SessionSolving.title(PlateSolveService.Solver.ASTROMETRY_NET));
        assertEquals("Astrometry.net (local)", SessionSolving.title(PlateSolveService.Solver.LOCAL_SOLVER));
    }

    @Test public void describesCausesClearly() {
        assertEquals("no solution found", SessionSolving.describe(null));
        assertEquals("boom", SessionSolving.describe(new RuntimeException("boom")));
        assertEquals("IllegalStateException", SessionSolving.describe(new IllegalStateException()));
        String connect = SessionSolving.describe(new RuntimeException(new ConnectException("Connection refused")));
        assertTrue(connect, connect.startsWith("could not connect to the solver"));
    }

    @Test public void emptyFilesReturnNull() throws Exception {
        List<String> attempts = new ArrayList<>();
        assertNull(SessionSolving.solveOne(new FitsFileInformation[0], new AppConfig(),
                List.of(PlateSolveService.Solver.ASTAP), line -> { }, () -> false, attempts));
        assertTrue(attempts.isEmpty());
    }

    @Test(expected = CancellationException.class)
    public void cancelledBeforeSolveStopsImmediately() throws Exception {
        FitsFileInformation dummy = new FitsFileInformation("frame_01.fit", "frame_01.fit", true, 10, 10);
        SessionSolving.solveOne(new FitsFileInformation[]{dummy}, new AppConfig(),
                List.of(PlateSolveService.Solver.ASTAP), line -> { }, () -> true, new ArrayList<>());
    }
}
