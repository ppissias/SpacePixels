package eu.startales.spacepixels.solarsystem;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.skycatalog.FetchStep;
import eu.startales.spacepixels.skycatalog.SkyField;
import org.junit.Test;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The JPL client against recorded answers: names to Horizons commands, the field search and Horizons parsing, the
 * search box, the frame crossing and a whole fetch, including an object Horizons cannot answer for.
 */
public class SolarSystemClientTest {

    /** 1.5″ per pixel, north up and east left, centre RA 150°, Dec 20° at pixel (999.5, 799.5) of 2000 × 1600. */
    private static final double SCALE_DEG = 1.5 / 3600;
    static final WcsCoordinateTransformer TRANSFORMER = WcsCoordinateTransformer.fromHeader(wcsHeader());
    private static final long START = Instant.parse("2026-03-10T02:00:00Z").toEpochMilli();
    private static final long END = Instant.parse("2026-03-10T03:00:00Z").toEpochMilli();

    @Test
    public void namesBecomeHorizonsCommands() {
        assertEquals("194;", SolarSystemClient.horizonsCommand("194 Prokne (A879 FA)"));
        assertEquals("36318;", SolarSystemClient.horizonsCommand("36318 (2000 LJ18)"));
        assertEquals("301;", SolarSystemClient.horizonsCommand("301 Bavaria (A890 WA)"));
        assertEquals("DES=2014 QV125;", SolarSystemClient.horizonsCommand("(2014 QV125)"));
        assertEquals("DES=2014 QV125;", SolarSystemClient.horizonsCommand("2014 QV125"));
        assertEquals("DES=6344 P-L;", SolarSystemClient.horizonsCommand("(6344 P-L)"));
        assertEquals("DES=41P;CAP;NOFRAG", SolarSystemClient.horizonsCommand("41P/Tuttle-Giacobini-Kresak"));
        assertEquals("DES=73P-B;CAP", SolarSystemClient.horizonsCommand("73P-B/Schwassmann-Wachmann"));
        assertEquals("DES=C/2018 Y1;CAP;NOFRAG", SolarSystemClient.horizonsCommand("C/2018 Y1 (Iwamoto)"));
        assertEquals("DES=P/2019 LD2;CAP;NOFRAG", SolarSystemClient.horizonsCommand("P/2019 LD2 (ATLAS)"));
        assertEquals("DES=2I;CAP;NOFRAG", SolarSystemClient.horizonsCommand("2I/Borisov"));
        assertEquals("DES=A/2017 U1;", SolarSystemClient.horizonsCommand("A/2017 U1"));
        assertTrue(SolarSystemClient.isComet("C/2018 Y1 (Iwamoto)"));
        assertTrue(SolarSystemClient.isComet("41P/Tuttle-Giacobini-Kresak"));
        assertFalse(SolarSystemClient.isComet("194 Prokne (A879 FA)"));
        assertFalse(SolarSystemClient.isComet("A/2017 U1"));
    }

    @Test
    public void theFieldSearchAsksForTheDepthTheGroupAndTheSite() {
        String url = JplSbIdentUrlBuilder.buildField(null, 37.9, 23.7, 120.0, START, 150, 20, 0.5, 0.4, 19.0, "neo");
        assertTrue(url, url.contains("lat=37.900000&lon=23.700000&alt=0.1200"));
        assertTrue(url, url.contains("obs-time=2026-03-10_02%3A00%3A00"));
        assertTrue(url, url.contains("fov-ra-hwidth=0.5000&fov-dec-hwidth=0.4000"));
        assertTrue(url, url.contains("two-pass=true&suppress-first-pass=true"));
        assertTrue(url, url.contains("vmag-lim=19.0") && url.contains("sb-group=neo"));
        assertTrue("comets have no asteroid magnitude parameters", url.contains("mag-required=false"));
        assertNull("no observer", JplSbIdentUrlBuilder.buildField(null, null, null, null, START, 150, 20, 0.5, 0.4, 19.0, null));
        String around = JplSbIdentUrlBuilder.build("568", null, null, null, START, 150, 20, 0.1, null);
        assertTrue(around, around.startsWith("https://ssd-api.jpl.nasa.gov/sb_ident.api?mpc-code=568&") && !around.contains("vmag-lim"));
        assertTrue("the report's lookup around a finding also returns comets", around.contains("mag-required=false"));
    }

    @Test
    public void readsTheFieldSearch() throws IOException {
        SolarSystemClient.Search search = SolarSystemClient.parseFieldSearch(fieldAnswer(List.of(
                row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "4.444E+01", "-1.275E+01"),
                row("C/2018 Y1 (Iwamoto)", "09:59:30.00", "-00 30'00.0\"", "11.6T", "-9.369E+02", "5.414E+02"))), 42L);
        assertEquals("1.1", search.version());
        assertEquals(2, search.candidates().size());
        SolarSystemClient.Candidate prokne = search.candidates().get(0);
        assertEquals("194 Prokne (A879 FA)", prokne.name());
        assertEquals(150.0, prokne.ra(), 1e-9);
        assertEquals(20.0, prokne.dec(), 1e-9);
        assertEquals(14.1, prokne.magnitude(), 1e-9);
        assertEquals(44.44, prokne.raRateArcsecPerHour(), 1e-9);
        assertEquals(-12.75, prokne.decRateArcsecPerHour(), 1e-9);
        assertEquals(42L, prokne.epochMillis());
        SolarSystemClient.Candidate comet = search.candidates().get(1);
        assertTrue(comet.comet());
        assertEquals(-0.5, comet.dec(), 1e-9);
        assertEquals("a total magnitude keeps its number", 11.6, comet.magnitude(), 1e-9);
        // An empty field is a valid answer, also in the form JPL gives when nothing matches.
        assertTrue(SolarSystemClient.parseFieldSearch("{\"signature\":{\"version\":\"1.1\"},\"n_second_pass\":0}", 0)
                .candidates().isEmpty());
        assertTrue(SolarSystemClient.parseFieldSearch("{\"signature\":{\"version\":\"1.1\"},\"sb_constraints\":{\"sb-group\":\"neo\"},"
                + "\"warning\":\"no matching records\",\"observer\":{\"location\":\"User-defined Location\"}}", 0).candidates().isEmpty());
        try {
            SolarSystemClient.parseFieldSearch("{\"signature\":{\"version\":\"1.1\"}}", 0);
            throw new AssertionError("an answer that is neither objects nor an empty field must fail");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("without a list"));
        }
    }

    @Test
    public void readsHorizonsPositionsMagnitudesAndUncertainties() throws IOException {
        SolarSystemObjects.Body body = SolarSystemClient.parseHorizons(horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag",
                List.of(new double[]{-10, 150.0, 20.0, 14.06, 0.005, 0.002}, new double[]{70, 150.01, 19.99, 14.05, 0.006, 0.002})),
                candidate("194 Prokne (A879 FA)", 150, 20, 7200, 0));
        assertEquals("JPL#172", body.orbitSolution);
        assertEquals(2, body.samples.size());
        assertEquals(START - 10 * 60_000L, body.samples.get(0).timeMillis);
        assertEquals(150.01, body.samples.get(1).ra, 1e-12);
        assertEquals(14.05, body.samples.get(1).magnitude, 1e-12);
        assertEquals(0.006, body.samples.get(1).raSigmaArcsec, 1e-12);
        SolarSystemObjects.Body comet = SolarSystemClient.parseHorizons(horizonsAnswer("Iwamoto (C/2018 Y1)", "JPL#20", "T-mag",
                List.of(new double[]{0, 150.0, 20.0, 11.6, 0.166, 0.149})), candidate("C/2018 Y1 (Iwamoto)", 150, 20, 0, 0));
        assertTrue(comet.comet);
        assertEquals("the total magnitude of a comet", 11.6, comet.samples.get(0).magnitude, 1e-12);
    }

    /**
     * On the step where the object rises, transits or sets for the site, Horizons writes its two flag fields as one
     * ("r ", "t ", "*sm"), so the row has one field fewer before R.A. Such a row must keep its own values; it once
     * read Dec as R.A. and the magnitude as Dec, which drew the path off the frame and back.
     */
    @Test
    public void riseTransitAndSetRowsKeepTheirColumns() throws IOException {
        String answer = horizonsAnswer("(2022 QJ95)", "JPL#2", "APmag", List.of(
                new double[]{0, 357.238955918, -1.797789329, 21.75, 0.673, 0.404},
                new double[]{10, 357.237981919, -1.798023722, 21.75, 0.672, 0.404},
                new double[]{20, 357.237004510, -1.798258225, 21.75, 0.671, 0.404},
                new double[]{30, 357.236023687, -1.798492836, 21.75, 0.671, 0.404}));
        java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MMM-dd HH:mm:ss", java.util.Locale.US)
                .withZone(java.time.ZoneOffset.UTC);
        String rise = format.format(Instant.ofEpochMilli(START + 10 * 60_000L));
        String set = format.format(Instant.ofEpochMilli(START + 30 * 60_000L));
        answer = answer.replace(rise + ", , , ", rise + ", r , ").replace(set + ", , , ", set + ",*sm, ");
        SolarSystemObjects.Body body = SolarSystemClient.parseHorizons(answer, candidate("(2022 QJ95)", 357.2, -1.8, 0, 0));
        assertEquals(4, body.samples.size());
        for (int i : new int[]{1, 3}) {
            assertEquals(357.23, body.samples.get(i).ra, 0.01);
            assertEquals(-1.798, body.samples.get(i).dec, 0.001);
            assertEquals(21.75, body.samples.get(i).magnitude, 1e-12);
            assertEquals(0.404, body.samples.get(i).decSigmaArcsec, 1e-12);
        }
        assertEquals(0.672, body.samples.get(1).raSigmaArcsec, 1e-12);
    }

    @Test
    public void anUnknownObjectIsAProblemNotAnEmptyBody() {
        try {
            SolarSystemClient.parseHorizons("{\"signature\":{\"version\":\"1.2\"},\"result\":\"No matches found.\"}",
                    candidate("(2099 ZZ1)", 150, 20, 0, 0));
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("(2099 ZZ1)"));
            return;
        }
        throw new AssertionError("an answer without positions must fail");
    }

    @Test
    public void searchesTheFieldWidenedByTheMargin() {
        SkyField field = SkyField.of(TRANSFORMER, 2000, 1600);
        double[] box = SolarSystemClient.searchBox(field, 0.5);
        assertEquals(150.0, box[0], 1e-9);
        assertEquals("Dec: the frame with its 3 % margin, plus 0.5°", 20.0, box[1], 0.01);
        assertEquals(1600 * 1.06 * SCALE_DEG / 2 + 0.5, box[3], 0.01);
        assertTrue("RA is widened by more than 0.5° on the sky", box[2] > 2000 * 1.06 * SCALE_DEG / 2 + 0.5);
        // A field that reaches a pole is searched all round.
        SkyField polar = SkyField.of(WcsCoordinateTransformer.fromHeader(wcsHeader(150, 89.8)), 2000, 1600);
        assertEquals(180.0, SolarSystemClient.searchBox(polar, 0.5)[2], 0);
    }

    @Test
    public void aFastObjectCrossingBetweenSamplesCountsAsOnTheFrame() {
        SolarSystemQuery query = query();
        SolarSystemObjects.Sample east = sample(START, 150 + 2.0 / Math.cos(Math.toRadians(20)), 20);
        SolarSystemObjects.Sample west = sample(END, 150 - 2.0 / Math.cos(Math.toRadians(20)), 20);
        assertTrue(SolarSystemClient.crossesFrame(query, List.of(east, west)));
        SolarSystemObjects.Sample north = sample(END, 150 - 2.0 / Math.cos(Math.toRadians(20)), 21);
        assertFalse(SolarSystemClient.crossesFrame(query, List.of(sample(START, 152.5, 21), north)));
    }

    @Test
    public void horizonsIsAskedForTheObserverAndTheSpan() {
        String url = URLDecoder.decode(SolarSystemClient.horizonsUri(query(), candidate("194 Prokne (A879 FA)", 150, 20, 44, -12))
                .toString(), StandardCharsets.UTF_8);
        assertTrue(url, url.contains("COMMAND='194;'"));
        assertTrue(url, url.contains("CENTER='coord@399'"));
        assertTrue(url, url.contains("SITE_COORD='23.700000,37.900000,0.1200'"));
        assertTrue(url, url.contains("START_TIME='2026-03-09 12:00:00'"));
        assertTrue(url, url.contains("STOP_TIME='2026-03-10 17:00:00'"));
        assertTrue(url, url.contains("STEP_SIZE='10 m'"));
        assertTrue(url, url.contains("QUANTITIES='1,9,36'"));
        String fast = URLDecoder.decode(SolarSystemClient.horizonsUri(query(), candidate("99942 Apophis (2004 MN4)", 150, 20, 7200, 0))
                .toString(), StandardCharsets.UTF_8);
        assertTrue("a fast, close object is sampled every 2 minutes", fast.contains("STEP_SIZE='2 m'"));
        SolarSystemQuery withCode = new SolarSystemQuery(TRANSFORMER, 2000, 1600, START, END, 19,
                new SolarSystemQuery.Observer("J95", null, "IAU code J95"));
        String coded = URLDecoder.decode(SolarSystemClient.horizonsUri(withCode, candidate("194 Prokne (A879 FA)", 150, 20, 44, -12))
                .toString(), StandardCharsets.UTF_8);
        assertTrue(coded, coded.contains("CENTER='J95@399'") && !coded.contains("SITE_COORD"));
    }

    @Test
    public void fetchesTheObjectsThatCrossTheFrame() throws Exception {
        double cosDec = Math.cos(Math.toRadians(20));
        List<String> asked = new ArrayList<>();
        SolarSystemClient client = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            asked.add(url);
            if (url.contains("sb_ident.api") && url.contains("sb-group=neo")) {
                // East of the frame at the middle of the span, moving west at 2° an hour: it crosses after 18 minutes.
                return fieldAnswer(List.of(row("99942 Apophis (2004 MN4)", hours(150 + 0.6 / cosDec), "+20 00'00.0\"",
                        "19.5", "-7.200E+03", "0")));
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(List.of(
                        row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "4.444E+01", "-1.275E+01"),
                        row("(2014 QV125)", "11:00:00.00", "+20 00'00.0\"", "20.5", "5.517E+01", "-2.180E+01"),
                        row("C/2018 Y1 (Iwamoto)", "10:00:10.00", "+20 05'00.0\"", "11.6T", "1.000E+01", "0")));
            }
            if (url.contains("COMMAND='194;'")) {
                return horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag", List.of(
                        new double[]{-10, 150.0, 20.0, 14.1, 0.005, 0.002}, new double[]{30, 150.001, 19.999, 14.1, 0.005, 0.002},
                        new double[]{70, 150.002, 19.998, 14.1, 0.005, 0.002}));
            }
            if (url.contains("COMMAND='DES=C/2018 Y1;CAP;NOFRAG'")) {
                return horizonsAnswer("Iwamoto (C/2018 Y1)", "JPL#20", "T-mag", List.of(
                        new double[]{-10, 150.04, 20.083, 11.6, 0.2, 0.2}, new double[]{70, 150.05, 20.083, 11.6, 0.2, 0.2}));
            }
            throw new IOException("JPL answered HTTP 503.");
        }));
        List<String> stages = new ArrayList<>();
        SolarSystemObjects result = client.fetch(query(), stages::add);

        Map<String, SolarSystemObjects.Body> bodies = new LinkedHashMap<>();
        result.bodies.forEach(body -> bodies.put(body.name, body));
        assertEquals(List.of("C/2018 Y1 (Iwamoto)", "194 Prokne (A879 FA)", "99942 Apophis (2004 MN4)"), new ArrayList<>(bodies.keySet()));
        assertEquals("JPL#172", bodies.get("194 Prokne (A879 FA)").orbitSolution);
        assertTrue(bodies.get("C/2018 Y1 (Iwamoto)").comet);
        assertNull("Horizons failed: straight-line motion from the field search",
                bodies.get("99942 Apophis (2004 MN4)").orbitSolution);
        assertEquals(1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).contains("1 of 3 objects"));
        assertEquals("JPL SB-Ident API 1.1, IMCCE SkyBoT, JPL Horizons API 1.2", result.source);
        assertEquals("site from the FITS header", result.observer);
        assertEquals(START, result.startMillis);
        assertEquals(19.0, result.magnitudeLimit, 0);
        assertTrue(asked.get(0), asked.get(0).contains("vmag-lim=19.0") && asked.get(0).contains("obs-time=2026-03-10_02:30:00"));
        assertTrue("the far object was not asked of Horizons", asked.stream().noneMatch(url -> url.contains("QV125;")));
        assertTrue(stages.toString(), stages.contains("asteroids and comets in the field (JPL)"));
        FetchStep positions = step(result.fetchSteps, "JPL Horizons", "Positions");
        assertEquals(FetchStep.Status.SUCCEEDED, positions.status);
        assertEquals("2 of 3 objects received positions", positions.outcome);
        FetchStep apophisStep = step(result.fetchSteps, "JPL Horizons", "99942 Apophis (2004 MN4)");
        assertEquals(FetchStep.Status.FAILED, apophisStep.status);
        assertEquals("Kept with the field search's straight-line motion, without an uncertainty.", apophisStep.outcome);
        assertTrue(apophisStep.liveUrl, apophisStep.liveUrl.contains("SITE_COORD"));
        assertTrue(apophisStep.url, apophisStep.url.contains("SITE_COORD") && apophisStep.url.contains("37.9"));
        assertFalse(apophisStep.detail, apophisStep.detail.contains("leaves out the observing site"));
        // The straight-line Apophis is on the frame during the span.
        SolarSystemObjects.Position apophis = SolarSystemObjects.positionAt(bodies.get("99942 Apophis (2004 MN4)"), START + 48 * 60_000L);
        double[] pixel = TRANSFORMER.skyToPixel(apophis.ra(), apophis.dec());
        assertEquals(999.5, pixel[0], 5);
    }

    /** Extended clock samples must not admit an object that crosses the field only far outside the observing span. */
    @Test public void extendedClockCoverageDoesNotWidenFinalFieldSelection() throws Exception {
        var client = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb-group=neo")) return fieldAnswer(List.of());
            if (url.contains("sb_ident.api")) return fieldAnswer(List.of(
                    row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            return horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag", List.of(
                    new double[]{-840, 150, 20, 14.1, .01, .01},
                    new double[]{-10, 152, 22, 14.1, .01, .01}, new double[]{0, 152, 22, 14.1, .01, .01},
                    new double[]{60, 152, 22, 14.1, .01, .01}, new double[]{70, 152, 22, 14.1, .01, .01},
                    new double[]{900, 150, 20, 14.1, .01, .01}));
        }));
        var result = client.fetch(query(), ignored -> { });
        assertTrue(result.problems.toString(), result.problems.isEmpty());
        assertTrue(result.bodies.isEmpty());
    }

    @Test
    public void aFailingFieldSearchIsAProblemAndLeavesNoSource() throws Exception {
        SolarSystemClient client = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            throw new IOException("JPL did not answer within 300 s.");
        }));
        SolarSystemObjects result = client.fetch(query(), text -> { });
        assertTrue(result.bodies.isEmpty());
        assertEquals("nothing else is asked", 1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).startsWith("Field search (JPL SB-Ident): JPL did not answer"));
        assertEquals("", result.source);
        assertEquals(FetchStep.Status.FAILED, step(result.fetchSteps, "JPL SB-Ident", "Field search").status);
        assertTrue(step(result.fetchSteps, "JPL SB-Ident", "Field search").liveUrl.contains("sb_ident.api"));
        assertTrue(step(result.fetchSteps, "JPL SB-Ident", "Field search").liveUrl.contains("lat="));
        assertTrue(step(result.fetchSteps, "JPL SB-Ident", "Field search").url.contains("lat="));
        assertTrue(step(result.fetchSteps, "JPL SB-Ident", "Field search").url.contains("37.9"));
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL SB-Ident", "Near-Earth objects").status);
        assertTrue(step(result.fetchSteps, "JPL SB-Ident", "Near-Earth objects").detail.contains("field search failed"));
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
    }

    /**
     * SkyBoT's catalogue and JPL's differ for some objects. An object only SkyBoT lists is added and gets its path
     * from Horizons; one both list is asked once, under JPL's name; one fainter than the depth is left out.
     */
    @Test
    public void skybotAddsTheObjectsJplLeftOut() throws Exception {
        List<String> asked = new ArrayList<>();
        SolarSystemObjects result = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            asked.add(url);
            if (url.startsWith(SolarSystemClient.SKYBOT)) {
                return "[" + skybotRow("194", "Prokne", "10 00 00.00", "+20 00 00.0", "14.1", "MB>Middle") + ","
                        + skybotRow(null, "2022 QL26", "10 00 02.00", "+20 01 00.0", "18.5", "MB>Outer") + ","
                        + skybotRow("800463", "2014 FM90", "10 00 01.00", "+20 00 30.0", "23.3", "MB>Outer") + "]";
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            if (url.contains("COMMAND='194;'")) {
                return horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag", List.of(
                        new double[]{0, 150, 20, 14.1, 0.01, 0.01}, new double[]{60, 150, 20, 14.1, 0.01, 0.01}));
            }
            if (url.contains("COMMAND='DES=2022 QL26;'")) {
                return horizonsAnswer("(2022 QL26)", "JPL#3", "APmag", List.of(
                        new double[]{0, 150.0083, 20.0167, 18.5, 0.3, 0.2}, new double[]{60, 150.0083, 20.0167, 18.5, 0.3, 0.2}));
            }
            throw new AssertionError(url);
        }).fetch(query(), text -> { });

        assertEquals(List.of("194 Prokne (A879 FA)", "(2022 QL26)"), result.bodies.stream().map(body -> body.name).toList());
        assertEquals("JPL#3", result.bodies.get(1).orbitSolution);
        assertEquals("one Horizons request for the object both list", 1, asked.stream().filter(url -> url.contains("COMMAND='194;'")).count());
        FetchStep skybot = step(result.fetchSteps, "IMCCE SkyBoT", "Field search");
        assertEquals(FetchStep.Status.SUCCEEDED, skybot.status);
        assertEquals("2 objects, 1 not found by JPL", skybot.outcome);
        String skybotUrl = asked.stream().filter(url -> url.startsWith(SolarSystemClient.SKYBOT)).findFirst().orElseThrow();
        assertTrue(skybotUrl, skybotUrl.contains("-observer=500") && skybotUrl.contains("-ep=2026-03-10T02:30:00")
                && skybotUrl.contains("-objFilter=101"));
        assertTrue(result.problems.toString(), result.problems.isEmpty());
        assertEquals("JPL SB-Ident API 1.1, IMCCE SkyBoT, JPL Horizons API 1.2", result.source);
    }

    /** A SkyBoT failure is a problem, and the fetch goes on with JPL's searches alone. */
    @Test
    public void aSkybotFailureKeepsJplsObjects() throws Exception {
        SolarSystemObjects result = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.startsWith(SolarSystemClient.SKYBOT)) {
                throw new IOException("SkyBoT answered HTTP 500.");
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            return horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag", List.of(
                    new double[]{0, 150, 20, 14.1, 0.01, 0.01}, new double[]{60, 150, 20, 14.1, 0.01, 0.01}));
        }).fetch(query(), text -> { });
        assertEquals(1, result.bodies.size());
        assertEquals(List.of("Field search (IMCCE SkyBoT): SkyBoT answered HTTP 500."), result.problems);
        FetchStep skybot = step(result.fetchSteps, "IMCCE SkyBoT", "Field search");
        assertEquals(FetchStep.Status.FAILED, skybot.status);
        assertTrue(skybot.detail, skybot.detail.endsWith("The JPL search is used alone."));
        assertEquals("JPL SB-Ident API 1.1, JPL Horizons API 1.2", result.source);
    }

    /** SkyBoT names become JPL's, and both name one object with the same key. */
    @Test
    public void skybotNamesMatchJplNames() throws IOException {
        assertEquals("649341 (2011 DK30)", SolarSystemClient.skybotName("649341", "2011 DK30", false));
        assertEquals("194 Prokne", SolarSystemClient.skybotName("194", "Prokne", false));
        assertEquals("(2022 QJ95)", SolarSystemClient.skybotName("-", "2022 QJ95", false));
        assertEquals("(2022 QJ95)", SolarSystemClient.skybotName(null, "2022 QJ95", false));
        assertEquals("C/2018 Y1", SolarSystemClient.skybotName(null, "C/2018 Y1", true));
        assertEquals("29P/Schwassmann-Wachmann", SolarSystemClient.skybotName("29P", "Schwassmann-Wachmann", true));
        for (String[] same : new String[][]{{"649341 (2011 DK30)", "649341"}, {"194 Prokne (A879 FA)", "194 Prokne"},
                {"(2022 QJ95)", "2022 QJ95"}, {"C/2018 Y1 (Iwamoto)", "C/2018 Y1"}, {"29P/Schwassmann-Wachmann", "29P/Schwassmann-Wachmann 1"}}) {
            assertEquals(same[0], SolarSystemClient.designationKey(same[0]), SolarSystemClient.designationKey(same[1]));
        }
        assertEquals("DES=2022 QJ95;", SolarSystemClient.horizonsCommand(SolarSystemClient.skybotName(null, "2022 QJ95", false)));
        // A real answer row; its rates are on the sky in arcseconds per hour, as JPL's are.
        var real = SolarSystemClient.parseSkybot("[{\"Num\":649341,\"Name\":\"2011 DK30\",\"RA (hms)\":\"23 48 16.8039\","
                + "\"DEC (dms)\":\"-01 43 33.490\",\"Class\":\"MB>Inner\",\"VMag (mag)\":21.6,\"Err (arcsec)\":0.656,"
                + "\"dRA (arcsec/h)\":-29.9258,\"dDEC (arcsec/h)\":-10.4968}]", START, 22);
        assertEquals("649341 (2011 DK30)", real.get(0).name());
        assertEquals(357.0700, real.get(0).ra(), 1e-4);
        assertEquals(-1.72597, real.get(0).dec(), 1e-4);
        assertEquals(-29.9258, real.get(0).raRateArcsecPerHour(), 1e-9);
        assertTrue("fainter than the depth", SolarSystemClient.parseSkybot("[{\"Name\":\"2016 DN2\",\"RA (hms)\":\"23 49 2.0\","
                + "\"DEC (dms)\":\"-01 51 49.2\",\"Class\":\"NEA>Apollo\",\"VMag (mag)\":30.6}]", START, 25).isEmpty());
        assertTrue("an empty field is HTTP 204", SolarSystemClient.parseSkybot("", START, 22).isEmpty());
    }

    /** A site that cannot see the field is a problem: the predictions are still fetched, but for another place. */
    @Test
    public void aSiteBelowTheFieldsHorizonIsAProblem() throws Exception {
        var antipode = new SolarSystemQuery(TRANSFORMER, 2000, 1600, START, END, 19,
                new SolarSystemQuery.Observer(null, new ObservingSite(-37.9, -156.3, 0, ObservingSite.FROM_CONFIGURATION),
                        "site from the Astrometry Config tab"));
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> fieldAnswer(List.of())))
                .fetch(antipode, text -> { });
        assertEquals(1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).contains("below the horizon")
                && result.problems.get(0).endsWith("The predictions below are computed for that site."));
        assertEquals("the fetch still ran", FetchStep.Status.SUCCEEDED, step(result.fetchSteps, "JPL SB-Ident", "Field search").status);
    }

    /** A station comes from the site lines of a Horizons answer; an unknown code is an error, not a guessed place. */
    @Test
    public void readsAnObservatoryStationFromHorizons() throws Exception {
        String result = "Center body name: Earth (399)                     {source: DE441}\\n"
                + "Center-site name: Cerro Tololo-DECam\\n"
                + "Center geodetic : 289.1936, -30.1695802, 2.21112  {E-lon(deg),Lat(deg),Alt(km)}\\n$$SOE\\n$$EOE\\n";
        var station = SolarSystemClient.parseStation("W84", "{\"result\":\"" + result + "\"}");
        assertEquals("Cerro Tololo-DECam", station.name());
        assertEquals(-70.8064, station.longitudeDeg(), 1e-9);
        assertEquals(-30.1695802, station.latitudeDeg(), 1e-9);
        assertEquals(2211.12, station.altitudeMeters(), 1e-6);
        try {
            SolarSystemClient.parseStation("XXX", "{\"result\":\"No site matches. Use \\\"*@body\\\" to list.\"}");
            fail("an unknown code has no station");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("does not know observatory code XXX"));
        }
        try {
            SolarSystemClient.parseStation("XXX", "{\"error\":\"No site matches. Use *@body to list.\"}");
            fail("Horizons answers an unknown code with an error");
        } catch (IOException expected) {
            assertEquals("JPL Horizons does not know observatory code XXX.", expected.getMessage());
        }
        List<String> asked = new ArrayList<>();
        var station2 = new SolarSystemClient((uri, timeout) -> {
            asked.add(URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8));
            return "{\"result\":\"" + result + "\"}";
        }).station(" w84 ");
        assertEquals("W84", station2.code());
        assertTrue(asked.get(0), asked.get(0).contains("CENTER='W84@399'"));
    }

    /** A field-search HTTP 404 records the address that was sent and asks nothing further. */
    @Test
    public void aFieldSearch404AsksNothingFurther() throws Exception {
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            throw new IOException("JPL answered HTTP 404.");
        })).fetch(query(), text -> { });
        assertTrue(result.bodies.isEmpty());
        assertEquals("", result.source);
        assertEquals(1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).contains("HTTP 404"));
        FetchStep field = step(result.fetchSteps, "JPL SB-Ident", "Field search");
        assertEquals(FetchStep.Status.FAILED, field.status);
        assertTrue(field.liveUrl, field.liveUrl.contains("sb_ident.api") && field.liveUrl.contains("lat=37.900000"));
        assertTrue(field.url, field.url.contains("lat=37.900000"));
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL SB-Ident", "Near-Earth objects").status);
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
    }

    /** A near-Earth 503 keeps the field search and does not pretend Horizons was asked. */
    @Test
    public void aNearEarth503KeepsTheFieldSearch() throws Exception {
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb-group=neo")) {
                throw new IOException("JPL answered HTTP 503.");
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(List.of());
            }
            throw new AssertionError(url);
        })).fetch(query(), text -> { });
        assertEquals("JPL SB-Ident API 1.1, IMCCE SkyBoT", result.source);
        assertEquals(1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).startsWith("Near-Earth object search (JPL SB-Ident):"));
        assertEquals("0 objects", step(result.fetchSteps, "JPL SB-Ident", "Field search").outcome);
        FetchStep neo = step(result.fetchSteps, "JPL SB-Ident", "Near-Earth objects");
        assertEquals(FetchStep.Status.FAILED, neo.status);
        assertTrue(neo.liveUrl, neo.liveUrl.contains("sb-group=neo") && neo.liveUrl.contains("lat="));
        assertTrue(neo.url.contains("lat="));
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
        assertTrue(step(result.fetchSteps, "JPL Horizons", "Positions").detail.contains("No object crosses"));
    }

    /** Two Horizons failures among objects that succeeded: the summary succeeded, and each failure stays. */
    @Test
    public void twoHorizonsFailuresStayBesideASuccessfulSummary() throws Exception {
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb-group=neo")) {
                return fieldAnswer(List.of());
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(List.of(
                        row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0"),
                        row("C/2018 Y1 (Iwamoto)", "10:00:10.00", "+20 05'00.0\"", "11.6T", "0", "0"),
                        row("99942 Apophis (2004 MN4)", "10:00:05.00", "+20 02'00.0\"", "18.0", "0", "0")));
            }
            if (url.contains("COMMAND='194;'")) {
                return horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag", List.of(
                        new double[]{0, 150, 20, 14.1, 0.01, 0.01}, new double[]{60, 150.001, 20, 14.1, 0.01, 0.01}));
            }
            throw new IOException("JPL answered HTTP 503.");
        })).fetch(query(), text -> { });
        assertEquals(FetchStep.Status.SUCCEEDED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
        assertEquals("1 of 3 objects received positions", step(result.fetchSteps, "JPL Horizons", "Positions").outcome);
        assertEquals("Kept with the field search's straight-line motion, without an uncertainty.",
                step(result.fetchSteps, "JPL Horizons", "C/2018 Y1 (Iwamoto)").outcome);
        assertEquals("Kept with the field search's straight-line motion, without an uncertainty.",
                step(result.fetchSteps, "JPL Horizons", "99942 Apophis (2004 MN4)").outcome);
        assertEquals(1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).contains("2 of 3 objects"));
        assertEquals("JPL#172", result.bodies.stream().filter(body -> body.name.contains("Prokne")).findFirst().orElseThrow().orbitSolution);
        assertNull(result.bodies.stream().filter(body -> body.name.contains("Apophis")).findFirst().orElseThrow().orbitSolution);
    }

    /** Every asked object failed: the Horizons summary is failed, and the objects are kept. */
    @Test
    public void everyHorizonsFailureFailsTheSummary() throws Exception {
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            throw new IOException("JPL answered HTTP 503.");
        })).fetch(query(), text -> { });
        FetchStep positions = step(result.fetchSteps, "JPL Horizons", "Positions");
        assertEquals(FetchStep.Status.FAILED, positions.status);
        assertEquals("0 of 1 objects received positions", positions.outcome);
        assertTrue(positions.detail, positions.detail.contains("Every asked object failed"));
        assertEquals("Kept with the field search's straight-line motion, without an uncertainty.",
                step(result.fetchSteps, "JPL Horizons", "194 Prokne (A879 FA)").outcome);
        assertEquals(1, result.problems.size());
        assertTrue(result.problems.get(0), result.problems.get(0).contains("1 of 1 objects"));
        assertNull(result.bodies.get(0).orbitSolution);
        assertEquals("JPL SB-Ident API 1.1, IMCCE SkyBoT", result.source);
    }

    /** Cancelling inside the first Horizons request marks that object as not yet asked. */
    @Test
    public void cancellingDuringHorizonsMarksTheRestNotAsked() throws Exception {
        List<FetchStep> shown = new ArrayList<>();
        SolarSystemClient client = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            throw new InterruptedException();
        }));
        try {
            client.fetch(query(), new SolarSystemClient.Progress() {
                /** @param text ignored; the published steps are the account of a cancel */
                @Override public void stage(String text) { }
                /** @param steps the list published on the fetching thread */
                @Override public void steps(List<FetchStep> steps) {
                    shown.clear();
                    shown.addAll(steps);
                }
            });
            fail("the fetch was cancelled");
        } catch (InterruptedException expected) {
            assertEquals(FetchStep.Status.SUCCEEDED, step(shown, "JPL SB-Ident", "Field search").status);
            assertEquals(FetchStep.Status.SUCCEEDED, step(shown, "JPL SB-Ident", "Near-Earth objects").status);
            assertEquals(FetchStep.Status.NOT_ASKED, step(shown, "JPL Horizons", "Positions").status);
            assertTrue(step(shown, "JPL Horizons", "Positions").detail.contains("cancelled"));
            assertEquals(FetchStep.Status.NOT_ASKED, step(shown, "JPL Horizons", "Remaining objects").status);
            assertEquals("1 object", step(shown, "JPL Horizons", "Remaining objects").outcome);
        }
    }

    /** One object past the test limit is a single not-asked row, with the existing magnitude advice. */
    @Test
    public void objectsPastTheLimitAreOneNotAskedRow() throws Exception {
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of() : List.of(
                        row("C/2018 Y1 (Iwamoto)", "10:00:10.00", "+20 05'00.0\"", "11.6T", "0", "0"),
                        row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            if (url.contains("COMMAND='DES=C/2018 Y1;")) {
                return horizonsAnswer("Iwamoto (C/2018 Y1)", "JPL#20", "T-mag", List.of(
                        new double[]{0, 150.04, 20.083, 11.6, 0.2, 0.2}, new double[]{60, 150.05, 20.083, 11.6, 0.2, 0.2}));
            }
            throw new AssertionError(url);
        }), 1).fetch(query(), text -> { });
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL Horizons", "Fainter objects").status);
        assertTrue(result.problems.toString(), result.problems.stream().anyMatch(line -> line.startsWith("Only the 1 brightest of 2")));
        assertTrue(step(result.fetchSteps, "JPL Horizons", "Fainter objects").detail.contains("Only the 1 brightest of 2"));
        assertEquals("JPL#20", result.bodies.stream().filter(body -> body.comet).findFirst().orElseThrow().orbitSolution);
        assertNull(result.bodies.stream().filter(body -> body.name.contains("Prokne")).findFirst().orElseThrow().orbitSolution);
    }

    /**
     * JPL sometimes fails a field search it answers moments later: an error answer is asked again (three times), so
     * two failures and a success make a successful search; four failures fail it. A search that did not answer in
     * time is asked once more.
     */
    @Test
    public void aFieldSearchErrorOrTimeoutIsAskedAgain() throws Exception {
        int[] fieldCalls = {0};
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api") && !url.contains("sb-group=neo")) {
                if (++fieldCalls[0] <= 2) throw new IOException("JPL answered HTTP 500: unexpected error: please notify the webmaster");
                return fieldAnswer(List.of());
            }
            if (url.contains("sb_ident.api")) return fieldAnswer(List.of());
            throw new AssertionError(url);
        })).fetch(query(), text -> { });
        assertEquals(3, fieldCalls[0]);
        assertEquals(FetchStep.Status.SUCCEEDED, step(result.fetchSteps, "JPL SB-Ident", "Field search").status);
        assertFalse(result.source.isEmpty());

        int[] failing = {0};
        SolarSystemObjects failed = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            failing[0]++;
            throw new IOException("JPL answered HTTP 500: unexpected error: please notify the webmaster");
        })).fetch(query(), text -> { });
        assertEquals("asked four times, then given up", 4, failing[0]);
        assertEquals("", failed.source);

        // A search that does not answer in time is asked once more, not four times.
        int[] stalled = {0};
        SolarSystemObjects late = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api") && !url.contains("sb-group=neo") && ++stalled[0] == 1) {
                throw new IOException("JPL did not answer within 300 s.");
            }
            if (url.contains("sb_ident.api")) return fieldAnswer(List.of());
            throw new AssertionError(url);
        })).fetch(query(), text -> { });
        assertEquals(2, stalled[0]);
        assertFalse(late.source.isEmpty());
        int[] dead = {0};
        SolarSystemObjects gone = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            dead[0]++;
            throw new IOException("JPL did not answer within 300 s.");
        })).fetch(query(), text -> { });
        assertEquals("a second timeout gives up", 2, dead[0]);
        assertEquals("", gone.source);
    }

    /** An empty field is a successful count of zero, and Horizons is not asked. */
    @Test
    public void anEmptyFieldSucceedsAndDoesNotAskHorizons() throws Exception {
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(List.of());
            }
            throw new AssertionError(url);
        })).fetch(query(), text -> { });
        assertTrue(result.problems.isEmpty());
        assertTrue(result.bodies.isEmpty());
        assertEquals("0 objects", step(result.fetchSteps, "JPL SB-Ident", "Field search").outcome);
        assertEquals("0 objects", step(result.fetchSteps, "JPL SB-Ident", "Near-Earth objects").outcome);
        assertEquals(FetchStep.Status.NOT_ASKED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
        assertTrue(step(result.fetchSteps, "JPL Horizons", "Positions").detail.contains("No object crosses"));
    }

    /**
     * A recently numbered asteroid returned with its number by JPL ("841917 (2015 RS113)") and still unnumbered by
     * SkyBoT ("2015 RS113") must be merged into one object, queried from Horizons once, and never duplicated.
     */
    @Test
    public void mergesRecentlyNumberedAsteroidAcrossJplAndSkybot() throws Exception {
        List<String> asked = new ArrayList<>();
        SolarSystemClient client = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            asked.add(url);
            if (url.startsWith(SolarSystemClient.SKYBOT)) {
                return "[" + skybotRow(null, "2015 RS113", "10 00 00.00", "+20 00 00.0", "18.4", "MB>Outer") + "]";
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("841917 (2015 RS113)", "10:00:00.00", "+20 00'00.0\"", "18.4", "0", "0")));
            }
            if (url.contains("COMMAND='841917;'")) {
                return horizonsAnswer("841917 (2015 RS113)", "JPL#13", "APmag", List.of(
                        new double[]{0, 150, 20, 18.4, 0.05, 0.05}, new double[]{60, 150, 20, 18.4, 0.05, 0.05}));
            }
            throw new AssertionError("Unexpected request: " + url);
        });
        SolarSystemObjects result = client.fetch(query(), text -> { });
        assertEquals(List.of("841917 (2015 RS113)"), result.bodies.stream().map(b -> b.name).toList());
        assertEquals("queried Horizons only once", 1, asked.stream().filter(u -> u.contains("horizons.api")).count());
        assertEquals("1 object", step(result.fetchSteps, "IMCCE SkyBoT", "Field search").outcome);
    }

    /**
     * When two distinct catalogue strings (for example a named numbered asteroid without its provisional designation
     * and the bare provisional designation) resolve to the same Horizons target body name, only one body is kept.
     */
    @Test
    public void horizonsCanonicalTargetDeduplicatesDistinctAliases() throws Exception {
        SolarSystemClient client = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.startsWith(SolarSystemClient.SKYBOT)) {
                return "[" + skybotRow(null, "A879 FA", "10 00 00.00", "+20 00 00.0", "14.1", "MB>Middle") + "]";
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            return horizonsAnswer("194 Prokne (A879 FA)", "JPL#172", "APmag", List.of(
                    new double[]{0, 150, 20, 14.1, 0.01, 0.01}, new double[]{60, 150, 20, 14.1, 0.01, 0.01}));
        });
        SolarSystemObjects result = client.fetch(query(), text -> { });
        assertEquals(1, result.bodies.size());
        assertEquals("194 Prokne", result.bodies.get(0).name);
    }

    /**
     * Identify all's fetch: the same searches as the field's, without a magnitude limit, and Horizons positions for
     * every object within the radius of a place (however faint, and however many), none for the others.
     */
    @Test
    public void fetchNearAsksHorizonsForEveryObjectNearThePlacesOnly() throws Exception {
        List<String> asked = new ArrayList<>();
        SolarSystemClient client = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            asked.add(url);
            if (url.startsWith(SolarSystemClient.SKYBOT)) {
                // Also listed by JPL: one object, under JPL's name and position.
                return "[" + skybotRow("1001", "Gaussia", "10 00 01.00", "+20 00 00.0", "20.4", "MB>Middle") + "]";
            }
            if (url.contains("sb_ident.api") && url.contains("sb-group=neo")) {
                return fieldAnswer(List.of());
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(List.of(
                        row("1001 Gaussia (1923 OA)", "10:00:00.00", "+20 00'00.0\"", "20.4", "27.0", "14.4"),
                        row("(2022 QJ95)", "10:00:00.00", "+20 00'20.0\"", "23.1", "25.0", "10.0"),
                        row("194 Prokne (A879 FA)", "10:00:00.00", "+20 05'00.0\"", "14.1", "4.4", "-1.2")));
            }
            if (url.contains("COMMAND='1001;'")) {
                return horizonsAnswer("1001 Gaussia (1923 OA)", "JPL#42", "APmag", List.of(
                        new double[]{-10, 150.0, 20.0, 20.4, 0.3, 0.3}, new double[]{70, 150.016, 20.008, 20.4, 0.3, 0.3}));
            }
            if (url.contains("COMMAND='DES=2022 QJ95;'")) {
                throw new IOException("Horizons timeout");
            }
            throw new AssertionError("Unexpected request: " + url);
        });
        SolarSystemQuery unlimited = new SolarSystemQuery(TRANSFORMER, 2000, 1600, START, END, Double.POSITIVE_INFINITY,
                query().observer());
        SolarSystemObjects result = client.fetchNear(unlimited, List.of(new double[]{150.0, 20.0}), 60, text -> { });

        assertTrue(asked.get(0), asked.get(0).contains("sb_ident.api") && !asked.get(0).contains("vmag-lim"));
        assertTrue("the near-Earth search is asked too", asked.stream().anyMatch(url -> url.contains("sb-group=neo")));
        assertEquals("both near objects, also the one Horizons could not give",
                List.of("1001 Gaussia (1923 OA)", "(2022 QJ95)"), result.bodies.stream().map(b -> b.name).toList());
        assertEquals("JPL#42", result.bodies.get(0).orbitSolution);
        assertNull(result.bodies.get(1).orbitSolution);
        assertTrue("Prokne, 5' away, is not asked", asked.stream().noneMatch(url -> url.contains("COMMAND='194;'")));
        assertEquals("2 objects in all: the near ones", 2, asked.stream().filter(url -> url.contains("horizons.api")).count());
        assertTrue(result.problems.toString(), result.problems.stream().anyMatch(p -> p.contains("1 of 2")));
        assertEquals("JPL SB-Ident API 1.1, IMCCE SkyBoT, JPL Horizons API 1.2", result.source);
    }

    /**
     * An object whose Horizons positions the session's predictions already hold, for the same observer over the whole
     * span, keeps them and is not asked again; the field searches are still asked. Saved for another observer, or
     * without Horizons positions, it is asked.
     */
    @Test
    public void fetchNearKeepsSavedHorizonsPositions() throws Exception {
        List<String> asked = new ArrayList<>();
        SolarSystemClient client = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            asked.add(url);
            if (url.startsWith(SolarSystemClient.SKYBOT)) return "[]";
            if (url.contains("sb_ident.api") && url.contains("sb-group=neo")) return fieldAnswer(List.of());
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(List.of(row("1001 Gaussia (1923 OA)", "10:00:00.00", "+20 00'00.0\"", "20.4", "27.0", "14.4")));
            }
            if (url.contains("COMMAND='1001;'")) {
                return horizonsAnswer("1001 Gaussia (1923 OA)", "JPL#43", "APmag", List.of(
                        new double[]{-10, 150.0, 20.0, 20.4, 0.3, 0.3}, new double[]{70, 150.016, 20.008, 20.4, 0.3, 0.3}));
            }
            throw new AssertionError("Unexpected request: " + url);
        });
        SolarSystemQuery unlimited = new SolarSystemQuery(TRANSFORMER, 2000, 1600, START, END, Double.POSITIVE_INFINITY,
                query().observer());
        SolarSystemObjects saved = new SolarSystemObjects();
        saved.observer = unlimited.observer().description();
        var body = new SolarSystemObjects.Body();
        body.name = "1001 Gaussia (1923 OA)";
        body.orbitSolution = "JPL#42";
        // As Horizons gives them: from 14 h before the span, in steps, the last a few minutes short of 14 h after it.
        for (long t : new long[]{START - SolarSystemClient.CLOCK_CHECK_PAD_MILLIS, START, END,
                END + SolarSystemClient.CLOCK_CHECK_PAD_MILLIS - 4 * 60_000L}) {
            var sample = new SolarSystemObjects.Sample();
            sample.timeMillis = t;
            sample.ra = 150.0;
            sample.dec = 20.0;
            body.samples.add(sample);
        }
        saved.bodies = new ArrayList<>(List.of(body));

        SolarSystemObjects result = client.fetchNear(unlimited, List.<double[]>of(new double[]{150.0, 20.0}), 60, saved, text -> { });
        assertTrue("the field search is asked", asked.stream().anyMatch(url -> url.contains("sb_ident.api")));
        assertTrue("Horizons is not asked", asked.stream().noneMatch(url -> url.contains("horizons.api")));
        assertEquals("JPL#42", result.bodies.getFirst().orbitSolution);
        assertNotSame(body, result.bodies.getFirst());
        assertEquals(FetchStep.Status.SUCCEEDED, step(result.fetchSteps, "JPL Horizons", "Saved positions").status);
        assertTrue(result.source, result.source.contains("JPL Horizons (saved positions)"));

        asked.clear();
        saved.observer = "another site";
        result = client.fetchNear(unlimited, List.<double[]>of(new double[]{150.0, 20.0}), 60, saved, text -> { });
        assertEquals(1, asked.stream().filter(url -> url.contains("horizons.api")).count());
        assertEquals("JPL#43", result.bodies.getFirst().orbitSolution);
    }

    @Test
    public void nearMeansWithinTheRadiusOfAnyPlace() {
        var candidate = candidate("1001 Gaussia", 150.0, 20.0, 0, 0);
        assertTrue(SolarSystemClient.isNear(candidate, List.of(new double[]{10, 10}, new double[]{150.0, 20.0 + 59 / 3600.0}), 60));
        assertFalse(SolarSystemClient.isNear(candidate, List.of(new double[]{150.0, 20.0 + 61 / 3600.0}), 60));
        assertFalse(SolarSystemClient.isNear(candidate, List.of(), 60));
    }

    /** The recorded step for this service and question. */
    static FetchStep step(List<FetchStep> steps, String service, String question) {
        return steps.stream()
                .filter(row -> service.equals(row.service) && question.equals(row.question))
                .findFirst()
                .orElseThrow(() -> new AssertionError(steps.stream().map(row -> row.service + " / " + row.question).toList()));
    }

    // ==========================================
    // FIXTURES
    // ==========================================

    static SolarSystemQuery query() {
        return new SolarSystemQuery(TRANSFORMER, 2000, 1600, START, END, 19,
                new SolarSystemQuery.Observer(null, new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_HEADER),
                        "site from the FITS header"));
    }

    private static SolarSystemClient.Candidate candidate(String name, double ra, double dec, double raRate, double decRate) {
        return new SolarSystemClient.Candidate(name, SolarSystemClient.isComet(name), ra, dec, 15.0, raRate, decRate,
                START + 30 * 60_000L);
    }

    private static SolarSystemObjects.Sample sample(long time, double ra, double dec) {
        SolarSystemObjects.Sample sample = new SolarSystemObjects.Sample();
        sample.timeMillis = time;
        sample.ra = ra;
        sample.dec = dec;
        return sample;
    }

    static String row(String name, String ra, String dec, String magnitude, String raRate, String decRate) {
        return "[" + String.join(",", quote(name), quote(ra), quote(dec), quote("1.E3"), quote("204."), quote("1087."),
                quote(magnitude), quote(raRate), quote(decRate)) + "]";
    }

    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** "10:00:00.00" for 150°. */
    private static String hours(double degrees) {
        double hours = degrees / 15;
        int h = (int) hours;
        int m = (int) ((hours - h) * 60);
        double s = ((hours - h) * 60 - m) * 60;
        return String.format(java.util.Locale.US, "%02d:%02d:%05.2f", h, m, s);
    }

    /** An SB-Ident answer in the format of version 1.1, numerical pass only. */
    static String fieldAnswer(List<String> rows) {
        return "{\"signature\":{\"source\":\"NASA/JPL Small-Body Identification API\",\"version\":\"1.1\"},"
                + "\"n_second_pass\":" + rows.size() + ","
                + "\"fields_second\":[\"Object name\",\"Astrometric RA (hh:mm:ss)\",\"Astrometric Dec (dd mm'ss\\\")\","
                + "\"Dist. from center RA (\\\")\",\"Dist. from center Dec (\\\")\",\"Dist. from center Norm (\\\")\","
                + "\"Visual magnitude (V)\",\"RA rate (\\\"/h)\",\"Dec rate (\\\"/h)\"],"
                + "\"data_second_pass\":[" + String.join(",", rows) + "]}";
    }

    /**
     * A Horizons observer-table answer: each row is {minutes after START, RA, Dec, magnitude, RA 3σ, Dec 3σ}, as
     * CSV with the empty flag columns Horizons writes.
     */
    /** One object of a SkyBoT answer; {@code number} null for an unnumbered object, as SkyBoT leaves it out. */
    private static String skybotRow(String number, String name, String ra, String dec, String magnitude, String objectClass) {
        return "{" + (number == null ? "" : "\"Num\":" + number + ",") + "\"Name\":" + quote(name) + ",\"RA (hms)\":" + quote(ra)
                + ",\"DEC (dms)\":" + quote(dec) + ",\"Class\":" + quote(objectClass) + ",\"VMag (mag)\":" + magnitude
                + ",\"dRA (arcsec/h)\":0,\"dDEC (arcsec/h)\":0}";
    }

    /** Answers SkyBoT with an empty field (its HTTP 204) and passes every other request to {@code jpl}. */
    static SolarSystemClient.Http emptySkybot(SolarSystemClient.Http jpl) {
        return (uri, timeout) -> uri.toString().startsWith(SolarSystemClient.SKYBOT) ? "" : jpl.get(uri, timeout);
    }

    static String horizonsAnswer(String target, String solution, String magnitudeColumn, List<double[]> rows) {
        StringBuilder result = new StringBuilder("*******************************************************************************\n")
                .append("Target body name: ").append(target).append("            {source: ").append(solution).append("}\n")
                .append("Center-site name: (user defined site below)\n")
                .append("*******************************************************************************\n")
                .append(" Date__(UT)__HR:MN:SS, , , R.A.___(ICRF), DEC____(ICRF), ").append(magnitudeColumn)
                .append(", S-brt, RA_3sigma, DEC_3sigma,\n")
                .append("*******************************************************************************\n")
                .append("$$SOE\n");
        java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MMM-dd HH:mm:ss", java.util.Locale.US)
                .withZone(java.time.ZoneOffset.UTC);
        for (double[] row : rows) {
            result.append(' ').append(format.format(Instant.ofEpochMilli(START + (long) (row[0] * 60_000))))
                    .append(", , , ").append(row[1]).append(", ").append(row[2]).append(", ").append(row[3])
                    .append(", n.a., ").append(row[4]).append(", ").append(row[5]).append(",\n");
        }
        result.append("$$EOE\n");
        return "{\"signature\":{\"source\":\"NASA/JPL Horizons API\",\"version\":\"1.2\"},\"result\":"
                + quote(result.toString()).replace("\n", "\\n") + "}";
    }

    static Map<String, String> wcsHeader() {
        return wcsHeader(150.0, 20.0);
    }

    static Map<String, String> wcsHeader(double ra, double dec) {
        Map<String, String> header = new LinkedHashMap<>();
        header.put("CTYPE1", "RA---TAN");
        header.put("CTYPE2", "DEC--TAN");
        header.put("CRPIX1", "1000.5");
        header.put("CRPIX2", "800.5");
        header.put("CRVAL1", Double.toString(ra));
        header.put("CRVAL2", Double.toString(dec));
        header.put("CD1_1", Double.toString(-SCALE_DEG));
        header.put("CD1_2", "0");
        header.put("CD2_1", "0");
        header.put("CD2_2", Double.toString(SCALE_DEG));
        return header;
    }

    /** Saved predictions are for one observer: two header sites with the same description differ by key; old files compare the description. */
    @Test
    public void savedPredictionsKnowTheirObserver() {
        var athens = new SolarSystemQuery.Observer(null, new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_HEADER), "site from the FITS header");
        var sydney = new SolarSystemQuery.Observer(null, new ObservingSite(-33.9, 151.2, 50, ObservingSite.FROM_HEADER), "site from the FITS header");
        var code = new SolarSystemQuery.Observer("W84", null, "IAU code W84");
        assertEquals(athens.key(), new SolarSystemQuery.Observer(null, new ObservingSite(37.9, 23.7, 120, ObservingSite.FROM_CONFIGURATION), "other").key());
        assertNotEquals(athens.key(), sydney.key());
        assertNotEquals(athens.key(), code.key());
        assertFalse(athens.key().contains("37.9"));
        SolarSystemObjects saved = new SolarSystemObjects();
        saved.observer = "site from the FITS header";
        saved.observerKey = athens.key();
        assertTrue(SolarSystemStore.sameObserver(saved, athens));
        assertFalse(SolarSystemStore.sameObserver(saved, sydney));
        saved.observerKey = null;
        assertTrue(SolarSystemStore.sameObserver(saved, sydney));
        assertFalse(SolarSystemStore.sameObserver(saved, code));
    }
}
