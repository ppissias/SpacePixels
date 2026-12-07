package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The targeted search over a prediction's uncertainty: synthetic plate-solved frames with a faint object placed on one
 * of the fit's possible orbits, away from the nominal one. A short visit follows one motion over the ellipse; a long
 * session, over which the possible orbits drift apart, follows several and finds the object better than one motion.
 */
public class TargetedSearchTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final int SIZE = 1100;
    private static final double SCALE_DEGREES = 2.0 / 3600;
    public static final Instant EPOCH = Instant.parse("2026-04-08T00:00:00Z");
    public static final ObservingSite SITE = new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_CONFIGURATION);
    private static final DateTimeFormatter DATE_OBS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);

    private static FindOrb.Orbit orbit(double a) {
        return new FindOrb.Orbit("2026-04-08T00:00:00Z", 2461138.5, a, null, 0.126, null, 11.51, null, 336.5, null,
                286.0, null, 42.0, null, a * (1.0 - 0.126), null, null, null, 0, null, null, null, List.of(), null);
    }

    /** The nominal orbit and an ensemble that differs in size, so that it spreads along the line of variation after the epoch. */
    public static OrbitDetermination.Solution solution(double spread) {
        List<FindOrb.Orbit> samples = new ArrayList<>();
        for (int k = -10; k <= 10; k++) samples.add(orbit(3.168 + spread * k / 10));
        return new OrbitDetermination.Solution(orbit(3.168), samples, samples);
    }

    @Test public void findsAFaintObjectOnAPossibleOrbitInAShortVisit() throws Exception {
        var solution = solution(0.0066);
        Instant start = EPOCH.plus(Duration.ofDays(3));
        var run = run(solution, start, 12, Duration.ofMinutes(5), 12, null, solution.recoverySamples().getLast());
        var r = run.result();
        assertTrue(r.verdict() + " " + r, TargetedSearch.FOUND.equals(r.verdict()));
        assertEquals("a short visit follows one motion", 1, r.motions());
        assertTrue("the area is the ellipse: " + r.area(), r.area().semiMajorArcsec() > 3 * r.area().semiMinorArcsec());
        assertTrue("searched beyond the old 57\": " + r.area(), r.area().semiMajorArcsec() > 60 && r.area().semiMajorArcsec() <= 183);
        double[] found = r.at(run.path().frames().size() / 2);
        assertEquals("found at the possible orbit's place, not the nominal one", run.object()[0], found[0], 1.5);
        assertEquals(run.object()[1], found[1], 1.5);
        assertTrue("controls " + r.controlSnr(), r.controlSnr().size() >= 2);
    }

    /**
     * A one-night fit of two hours (the built-in solver's ensemble), searched over five hours the next night: its
     * possible orbits move apart by more than half a star width over the session, so several motions are followed, and
     * the object, on the orbit that drifts most, is found more strongly than with one motion over the same area.
     */
    @Test public void followsSeveralMotionsWhenThePossibleOrbitsDriftApart() throws Exception {
        Instant discovery = EPOCH.plus(Duration.ofDays(1));
        Random noise = new Random(5);
        List<OrbitDetermination.SitedObservation> night = new ArrayList<>();
        for (int k = 0; k <= 12; k++) {
            Instant t = discovery.plus(Duration.ofMinutes(10L * k));
            var d = RecoveryEphemeris.direction(orbit(3.168), t, SITE);
            double ra = d.ra() + noise.nextGaussian() * 0.3 / 3600 / Math.cos(Math.toRadians(d.dec())), dec = d.dec() + noise.nextGaussian() * 0.3 / 3600;
            night.add(new OrbitDetermination.SitedObservation(new MpcObservation(k + 1, t.toEpochMilli(), 60_000, 0, 0, ra, dec, 0.3, 0.3, "Gaia3", ""), SITE));
        }
        var solution = OrbitDetermination.fitSited(night);
        Instant start = discovery.plus(Duration.ofDays(1));
        var run = run(solution, start, 16, Duration.ofMinutes(20), 12, null, drifting(solution, start, Duration.ofMinutes(300)));
        var r = run.result();
        assertTrue("several motions over 5 hours: " + r.motions() + " " + r.verdict(), r.motions() > 1 && r.motions() <= TargetedSearch.MAX_MOTIONS);
        assertTrue(r.verdict() + " " + r, TargetedSearch.FOUND.equals(r.verdict()));
        double[] found = r.at(run.path().frames().size() / 2);
        assertEquals(run.object()[0], found[0], 1.5);
        assertEquals(run.object()[1], found[1], 1.5);
        // One motion over the same area smears the object along the frames.
        var one = TargetedSearch.search(run.path(), solution, r.area().semiMajorArcsec(), 0.22);
        assertEquals(1, one.motions());
        assertTrue("followed " + r.snr() + ", smeared " + one.snr(), r.snr() > one.snr() + 2);
    }

    /** The ensemble orbit whose offset from the nominal one changes most over a session. */
    private static FindOrb.Orbit drifting(OrbitDetermination.Solution solution, Instant start, Duration length) {
        FindOrb.Orbit most = null;
        double largest = -1;
        Instant end = start.plus(length);
        var n0 = RecoveryEphemeris.direction(solution.orbit(), start, SITE);
        var n1 = RecoveryEphemeris.direction(solution.orbit(), end, SITE);
        for (FindOrb.Orbit s : solution.recoverySamples()) {
            var s0 = RecoveryEphemeris.direction(s, start, SITE);
            var s1 = RecoveryEphemeris.direction(s, end, SITE);
            if (s0 == null || s1 == null) continue;
            double cos = Math.cos(Math.toRadians(n0.dec()));
            double dx = ((s1.ra() - n1.ra()) - (s0.ra() - n0.ra())) * cos, dy = (s1.dec() - n1.dec()) - (s0.dec() - n0.dec());
            double drift = Math.hypot(dx, dy);
            if (drift > largest) { largest = drift; most = s; }
        }
        return most;
    }

    @Test public void doesNotSearchBeyondThreeArcminutes() throws Exception {
        var solution = solution(0.3);
        var run = run(solution, EPOCH.plus(Duration.ofDays(3)), 4, Duration.ofMinutes(5), 0, null, solution.recoverySamples().getLast());
        var r = run.result();
        assertTrue(r.verdict(), r.verdict().startsWith("not searched: the prediction is uncertain by"));
        assertTrue(r.verdict(), r.verdict().contains("run detection on the session and link the object found"));
    }

    /** Asked to, the search covers the whole ellipse beyond 3′, and finds an object far from the nominal place. */
    @Test public void searchesTheWholeEllipseBeyondTheLimitWhenAsked() throws Exception {
        var solution = solution(0.02);
        var samples = solution.recoverySamples();
        var run = run(solution, EPOCH.plus(Duration.ofDays(3)), 6, Duration.ofMinutes(5), 25, null, samples.get(samples.size() * 3 / 4));
        assertTrue("refused without asking", run.result().verdict().startsWith("not searched"));
        var plan = TargetedSearch.plan(run.path(), solution, null, true);
        assertNull(plan.refusal());
        assertTrue(plan.beyondLimit());
        assertTrue("uncertain beyond 3′: " + plan.uncertaintyArcsec(), plan.uncertaintyArcsec() > PredictionReach.SEARCHABLE_ARCSEC);
        var r = TargetedSearch.search(run.path(), plan, 0.22);
        assertTrue(r.verdict() + " " + r.snr() + " " + r.controlSnr(), TargetedSearch.FOUND.equals(r.verdict()));
        assertTrue(r.beyondLimit());
        assertEquals(plan.offsets(), r.offsets());
        double[] found = r.at(run.path().frames().size() / 2);
        assertEquals(run.object()[0], found[0], 1.5);
        assertEquals(run.object()[1], found[1], 1.5);
        assertTrue("far from the nominal place: " + r.offsetArcsec(), r.offsetArcsec() > 30);
    }

    private record Run(TargetedSearch.SessionPath path, TargetedSearch.Result result, double[] object) { }

    /**
     * Writes {@code frames} frames from {@code start}, {@code step} apart, centred on the nominal prediction in the
     * middle frame, with noise, stars away from the paths and a faint object (peak {@code peak}, noise 10) on the
     * orbit {@code chosen}; then searches them.
     */
    private Run run(OrbitDetermination.Solution solution, Instant start, int frames, Duration step, double peak, Double radius,
                    FindOrb.Orbit chosen) throws Exception {
        File folder = temporary.newFolder();
        double[] objectMiddle = writeSession(folder, solution, start, frames, step, peak, chosen);
        var path = TargetedSearch.path(solution, folder, "37.9", "23.7", "120", SITE);
        assertNotNull(path);
        assertEquals("the object's path lies in every frame", frames, path.frames().size());
        var result = TargetedSearch.search(path, solution, radius, 0.22);
        return new Run(path, result, objectMiddle);
    }

    /**
     * Writes a plate-solved session into {@code folder} (see {@link #run}) and gives the object's place in the middle
     * frame; shared with the Follow-up planner's test of its Search a session tab.
     */
    public static double[] writeSession(File folder, OrbitDetermination.Solution solution, Instant start, int frames, Duration step,
                                        double peak, FindOrb.Orbit chosen) throws Exception {
        Instant middle = start.plus(step.multipliedBy(frames / 2)).plusSeconds(30);
        var centre = RecoveryEphemeris.direction(solution.orbit(), middle, SITE);
        Random random = new Random(11);
        // Frames without the object first, to read their plate solution back and place the object through it.
        List<short[][]> pixels = new ArrayList<>();
        for (int k = 0; k < frames; k++) pixels.add(sky(random));
        for (int k = 0; k < frames; k++) write(folder, k, start.plus(step.multipliedBy(k)), centre, pixels.get(k));
        FitsFileInformation[] files;
        try (FitsImportService importer = new FitsImportService(folder, null)) { files = importer.readHeaders(); }
        var wcs = WcsSolutionResolver.resolve(null, files, null).getTransformer();
        double[] objectMiddle = null;
        List<double[]> nominal = new ArrayList<>();
        for (int k = 0; k < frames; k++) {
            Instant mid = start.plus(step.multipliedBy(k)).plusSeconds(30);
            var d = RecoveryEphemeris.direction(chosen, mid, SITE);
            var n = RecoveryEphemeris.direction(solution.orbit(), mid, SITE);
            double[] at = wcs.skyToPixel(d.ra(), d.dec());
            nominal.add(wcs.skyToPixel(n.ra(), n.dec()));
            nominal.add(at);
            if (k == frames / 2) objectMiddle = at;
            star(pixels.get(k), at[0], at[1], peak);
        }
        // Stars, away from both paths, the same in every frame.
        for (int s = 0; s < 120; s++) {
            double x = 30 + random.nextDouble() * (SIZE - 60), y = 30 + random.nextDouble() * (SIZE - 60);
            boolean near = nominal.stream().anyMatch(q -> Math.hypot(q[0] - x, q[1] - y) < 70);
            if (near) continue;
            double flux = 200 + 3000 * random.nextDouble();
            for (short[][] frame : pixels) star(frame, x, y, flux);
        }
        for (int k = 0; k < frames; k++) write(folder, k, start.plus(step.multipliedBy(k)), centre, pixels.get(k));
        return objectMiddle;
    }

    private static short[][] sky(Random random) {
        short[][] frame = new short[SIZE][SIZE];
        for (short[] row : frame) for (int x = 0; x < SIZE; x++) row[x] = (short) (Math.round(1000 + 10 * random.nextGaussian()) - 32768);
        return frame;
    }

    /** Adds a star of FWHM 3 px and the given peak. */
    private static void star(short[][] frame, double cx, double cy, double peak) {
        double sigma = 3 / 2.3548;
        for (int y = (int) cy - 8; y <= cy + 8; y++) for (int x = (int) cx - 8; x <= cx + 8; x++) {
            if (x < 0 || y < 0 || x >= SIZE || y >= SIZE) continue;
            double v = peak * Math.exp(-((x - cx) * (x - cx) + (y - cy) * (y - cy)) / (2 * sigma * sigma));
            frame[y][x] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, frame[y][x] + Math.round(v)));
        }
    }

    private static void write(File folder, int k, Instant start, RecoveryEphemeris.Direction centre, short[][] data) throws Exception {
        File file = new File(folder, String.format("frame_%02d.fit", k + 1));
        if (file.exists() && !file.delete()) throw new IllegalStateException("cannot replace " + file);
        try (Fits fits = new Fits()) {
            BasicHDU<?> hdu = Fits.makeHDU(data);
            Header h = hdu.getHeader();
            h.addValue("BZERO", 32768.0, null);
            h.addValue("BSCALE", 1.0, null);
            h.addValue("DATE-OBS", DATE_OBS.format(start), null);
            h.addValue("EXPTIME", 60.0, null);
            h.addValue("FWHM", 3.0, null);
            h.addValue("CTYPE1", "RA---TAN", null);
            h.addValue("CTYPE2", "DEC--TAN", null);
            h.addValue("CRPIX1", (SIZE + 1) / 2.0, null);
            h.addValue("CRPIX2", (SIZE + 1) / 2.0, null);
            h.addValue("CRVAL1", centre.ra(), null);
            h.addValue("CRVAL2", centre.dec(), null);
            h.addValue("CD1_1", -SCALE_DEGREES, null);
            h.addValue("CD1_2", 0.0, null);
            h.addValue("CD2_1", 0.0, null);
            h.addValue("CD2_2", SCALE_DEGREES, null);
            fits.addHDU(hdu);
            fits.write(file);
        }
    }
}
