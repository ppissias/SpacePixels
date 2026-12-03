package eu.startales.spacepixels.solarsystem;

import eu.startales.spacepixels.skycatalog.FetchStep;
import org.junit.Test;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static eu.startales.spacepixels.solarsystem.SolarSystemClientTest.emptySkybot;
import static eu.startales.spacepixels.solarsystem.SolarSystemClientTest.fieldAnswer;
import static eu.startales.spacepixels.solarsystem.SolarSystemClientTest.horizonsAnswer;
import static eu.startales.spacepixels.solarsystem.SolarSystemClientTest.query;
import static eu.startales.spacepixels.solarsystem.SolarSystemClientTest.row;
import static eu.startales.spacepixels.solarsystem.SolarSystemClientTest.step;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * How the client backs off from JPL (F45 stage 1): Horizons is asked again after a temporary failure, after the
 * planned wait or the service's Retry-After; it stops asking after five objects in a row failed for the service's
 * sake; the field search still asks again after any error answer; and every question records how long it took.
 */
public class SolarSystemClientRetryTest {

    /** Seven objects in the field, numbered 101 to 107. */
    private static String sevenObjects() {
        List<String> rows = new ArrayList<>();
        for (int n = 1; n <= 7; n++) {
            rows.add(row((100 + n) + " Test" + n + " (2000 AA" + n + ")", "10:00:0" + n + ".00", "+20 0" + n + "'00.0\"",
                    String.valueOf(14 + n * 0.1), "0", "0"));
        }
        return fieldAnswer(rows);
    }

    private static String positions(String name) {
        return horizonsAnswer(name, "JPL#1", "APmag", List.of(
                new double[]{0, 150, 20, 14.1, 0.01, 0.01}, new double[]{60, 150.001, 20, 14.1, 0.01, 0.01}));
    }

    /** A temporary Horizons failure is asked again after the planned wait, and the object gets its positions. */
    @Test
    public void aTemporaryHorizonsFailureIsAskedAgainAfterAWait() throws Exception {
        List<Duration> waits = new ArrayList<>();
        AtomicInteger horizons = new AtomicInteger();
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            if (horizons.incrementAndGet() == 1) {
                throw new HttpAnswerException("JPL answered HTTP 503.", 503, null);
            }
            return positions("194 Prokne (A879 FA)");
        }), SolarSystemClient.MAX_REFINED, waits::add).fetch(query(), text -> { });

        assertEquals(2, horizons.get());
        assertEquals(List.of(SolarSystemClient.HORIZONS_RETRY_WAITS[0]), waits);
        assertEquals(FetchStep.Status.SUCCEEDED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
        assertTrue(result.problems.toString(), result.problems.isEmpty());
    }

    /** The service's Retry-After replaces the planned wait, up to two minutes. */
    @Test
    public void retryAfterIsHonouredUpToTwoMinutes() throws Exception {
        for (long asked : new long[]{7, 600}) {
            List<Duration> waits = new ArrayList<>();
            AtomicInteger horizons = new AtomicInteger();
            new SolarSystemClient(emptySkybot((uri, timeout) -> {
                String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
                if (url.contains("sb_ident.api")) {
                    return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                            : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
                }
                if (horizons.incrementAndGet() == 1) {
                    throw new HttpAnswerException("JPL answered HTTP 429.", 429, Duration.ofSeconds(asked));
                }
                return positions("194 Prokne (A879 FA)");
            }), SolarSystemClient.MAX_REFINED, waits::add).fetch(query(), text -> { });
            assertEquals(List.of(Duration.ofSeconds(Math.min(asked, 120))), waits);
        }
    }

    /** An error that is not temporary (HTTP 404) is not asked again. */
    @Test
    public void aPermanentHorizonsErrorIsNotAskedAgain() throws Exception {
        List<Duration> waits = new ArrayList<>();
        AtomicInteger horizons = new AtomicInteger();
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            horizons.incrementAndGet();
            throw new HttpAnswerException("JPL answered HTTP 404.", 404, null);
        }), SolarSystemClient.MAX_REFINED, waits::add).fetch(query(), text -> { });
        assertEquals(1, horizons.get());
        assertTrue(waits.isEmpty());
        assertEquals(FetchStep.Status.FAILED, step(result.fetchSteps, "JPL Horizons", "Positions").status);
    }

    /**
     * After five objects in a row whose requests timed out, the rest are not asked: they keep the straight line, a
     * not-asked row and a problem say so, and the summary counts only the asked objects.
     */
    @Test
    public void horizonsStopsAfterFiveServiceFailuresInARow() throws Exception {
        AtomicInteger horizons = new AtomicInteger();
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return url.contains("sb-group=neo") ? fieldAnswer(List.of()) : sevenObjects();
            }
            horizons.incrementAndGet();
            throw new IOException("JPL did not answer within 90 s.");
        })).fetch(query(), text -> { });

        assertEquals("timeouts are not asked again, and the sixth and seventh objects are not asked", 5, horizons.get());
        FetchStep rest = step(result.fetchSteps, "JPL Horizons", "Remaining objects");
        assertEquals(FetchStep.Status.NOT_ASKED, rest.status);
        assertEquals("2 objects", rest.outcome);
        assertEquals("0 of 5 objects received positions", step(result.fetchSteps, "JPL Horizons", "Positions").outcome);
        assertTrue(result.problems.toString(), result.problems.stream().anyMatch(p -> p.contains("failed for 5 objects in a row")));
        assertEquals("every object is kept, with its straight-line motion", 7, result.bodies.size());
    }

    /** Objects Horizons answered without positions (the question, not the service) do not stop the requests. */
    @Test
    public void unknownObjectsDoNotStopHorizons() throws Exception {
        AtomicInteger horizons = new AtomicInteger();
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api")) {
                return url.contains("sb-group=neo") ? fieldAnswer(List.of()) : sevenObjects();
            }
            horizons.incrementAndGet();
            return "{\"signature\":{\"version\":\"1.2\"},\"result\":\"No matches found.\"}";
        })).fetch(query(), text -> { });
        assertEquals(7, horizons.get());
        assertTrue(result.fetchSteps.stream().noneMatch(s -> "Remaining objects".equals(s.question)));
    }

    /** The field search still asks again after an error status that is not temporary (JPL's HTTP 400 without a message). */
    @Test
    public void theFieldSearchAsksAgainAfterAnyErrorStatus() throws Exception {
        List<Duration> waits = new ArrayList<>();
        AtomicInteger field = new AtomicInteger();
        SolarSystemObjects result = new SolarSystemClient(emptySkybot((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.contains("sb_ident.api") && !url.contains("sb-group=neo") && field.incrementAndGet() == 1) {
                throw new HttpAnswerException("JPL answered HTTP 400.", 400, null);
            }
            return fieldAnswer(List.of());
        }), SolarSystemClient.MAX_REFINED, waits::add).fetch(query(), text -> { });
        assertEquals(2, field.get());
        assertEquals(List.of(SolarSystemClient.RETRY_WAITS[0]), waits);
        assertEquals(FetchStep.Status.SUCCEEDED, step(result.fetchSteps, "JPL SB-Ident", "Field search").status);
    }

    /** Every question that was sent records how long it took, and the command line reads the times by step. */
    @Test
    public void everySentQuestionIsTimed() throws Exception {
        SolarSystemObjects result = new SolarSystemClient((uri, timeout) -> {
            String url = URLDecoder.decode(uri.toString(), StandardCharsets.UTF_8);
            if (url.startsWith(SolarSystemClient.SKYBOT)) {
                return "";
            }
            if (url.contains("sb_ident.api")) {
                return fieldAnswer(url.contains("sb-group=neo") ? List.of()
                        : List.of(row("194 Prokne (A879 FA)", "10:00:00.00", "+20 00'00.0\"", "14.1", "0", "0")));
            }
            return positions("194 Prokne (A879 FA)");
        }).fetch(query(), text -> { });
        for (String[] sent : new String[][]{{"JPL SB-Ident", "Field search"}, {"JPL SB-Ident", "Near-Earth objects"},
                {"IMCCE SkyBoT", "Field search"}, {"JPL Horizons", "Positions"}}) {
            assertNotNull(sent[0] + " " + sent[1], step(result.fetchSteps, sent[0], sent[1]).elapsedMillis);
        }
        Map<String, Double> seconds = FetchStep.secondsByStep(result.fetchSteps);
        assertEquals(List.of("JPL SB-Ident: Field search", "JPL SB-Ident: Near-Earth objects", "IMCCE SkyBoT: Field search",
                "JPL Horizons: Positions"), List.copyOf(seconds.keySet()));
    }

    @Test
    public void retryAfterIsReadInSecondsOnly() {
        assertEquals(Duration.ofSeconds(30), HttpAnswerException.retryAfterSeconds(" 30 "));
        assertEquals(null, HttpAnswerException.retryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT"));
        assertEquals(null, HttpAnswerException.retryAfterSeconds("-5"));
        assertEquals(null, HttpAnswerException.retryAfterSeconds(null));
        assertEquals(503, SolarSystemClient.statusOf(new IOException("JPL answered HTTP 503: busy")));
        assertEquals(0, SolarSystemClient.statusOf(new IOException("JPL did not answer within 90 s.")));
    }
}
