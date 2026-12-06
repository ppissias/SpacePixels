/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.solarsystem;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.skycatalog.FetchStep;
import eu.startales.spacepixels.skycatalog.SkyField;
import eu.startales.spacepixels.util.HttpIdentity;
import eu.startales.spacepixels.util.SkyMath;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Predicts the known asteroids and comets in a session's field with JPL's online services. JPL's Small-Body
 * Identification API finds the objects in the field at the middle of the observing span; a second search, for
 * near-Earth objects only, covers {@value #NEO_MARGIN_DEG}° around the field. That catches fast ones that cross the
 * field during the night, and older frames need it too: the search picks its candidates by moving current orbits as
 * simple two-body orbits, which for a near-Earth object with a close approach in between can be degrees off (4.4°
 * for one such object in a test session, more than the search's own error estimate), and an object it does not pick is never computed
 * precisely. The near-Earth population is small, so the wide search stays quick. IMCCE's SkyBoT cone search then
 * looks again over the field; its catalogue and JPL's differ for some objects (recent designations, very faint ones),
 * so the objects it finds that JPL did not are added, matched by designation. JPL Horizons then
 * gives each object that passes over the frame its positions, predicted magnitude and 3-sigma uncertainty every few
 * minutes over the span plus fourteen hours on each side for clock review. Both services integrate current orbits
 * numerically, so the predictions also hold for frames taken years ago. When Horizons cannot answer for an object, its position and rate from the field search are kept as
 * straight-line motion. Every question is recorded on {@link SolarSystemObjects#fetchSteps}. The Horizons summary
 * succeeded only when at least one asked object received positions; an object that failed is kept, and its step says
 * it uses the field search's straight-line motion. Interrupting the fetching thread cancels the request in progress
 * and marks the questions not yet sent.
 */
public final class SolarSystemClient {

    /**
     * Receives what is being fetched, and the steps finished so far. {@link #stage} is the only method a caller
     * must implement.
     */
    public interface Progress {
        /** The question in progress. Called on the fetching thread. */
        void stage(String text);

        /**
         * The steps recorded so far. The list is immutable. The default ignores it, so a progress report that only
         * names the current question keeps working. Called on the fetching thread.
         */
        default void steps(List<FetchStep> steps) {
        }
    }

    /**
     * One HTTP GET that returns the body of a successful answer; tests replace it with recorded answers. An error
     * status is thrown as {@link HttpAnswerException}.
     */
    interface Http {
        String get(URI uri, Duration timeout) throws IOException, InterruptedException;
    }

    /** Waits before a request is sent again; tests record the waits instead of sleeping. */
    interface Pause {
        void sleep(Duration wait) throws InterruptedException;
    }

    /** Fastest motion allowed for when widening the field for all objects, in degrees per day (fast main-belt asteroids). */
    static final double GENERAL_RATE_DEG_PER_DAY = 1.0;
    static final double MIN_MARGIN_DEG = 0.02;
    /** How far around the field near-Earth objects are searched, in degrees (see the class description). */
    static final double NEO_MARGIN_DEG = 5.0;
    /** More objects than this get the field search's straight-line motion instead of a Horizons request each. */
    static final int MAX_REFINED = 300;
    /** Motion margin for the field search and straight-line fallback around the observing span. */
    static final long PAD_MILLIS = SolarSystemObjects.OBSERVING_SPAN_MARGIN_MILLIS;
    /** Horizons samples bracket possible local-time/UTC clock mistakes without extrapolating the report comparison. */
    static final long CLOCK_CHECK_PAD_MILLIS = 14 * 60 * 60_000L;
    static final long STEP_MILLIS = 10 * 60_000L;
    /** Objects faster than this (arcseconds per hour on the sky) are close, and their paths bend within minutes. */
    static final double FAST_RATE_ARCSEC_PER_HOUR = 1000;
    static final long FAST_STEP_MILLIS = 2 * 60_000L;
    /** Room around the frame, as a fraction of its size, in which a path still counts as on the frame. */
    static final double FRAME_ROOM = 0.05;

    static final String HORIZONS = "https://ssd.jpl.nasa.gov/api/horizons.api";
    static final String SKYBOT = "https://ssp.imcce.fr/webservices/skybot/api/conesearch.php";
    /** SkyBoT's observer for the geocentre, used when no observatory code is set (it accepts only codes). */
    static final String GEOCENTRE = "500";
    private static final Duration SB_IDENT_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration SKYBOT_TIMEOUT = Duration.ofSeconds(90);
    private static final Duration HORIZONS_TIMEOUT = Duration.ofSeconds(90);
    private static final DateTimeFormatter HORIZONS_INPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
            .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter HORIZONS_OUTPUT = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyy-MMM-dd HH:mm")
            .optionalStart().appendPattern(":ss").optionalEnd()
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true).optionalEnd()
            .toFormatter(Locale.US);

    /**
     * Waits before asking SB-Ident again after it answered with an error: JPL's service sometimes fails a request (HTTP
     * 500, or 400 without a message) that it answers moments later. Timeouts and no connection are not asked again.
     */
    static final Duration[] RETRY_WAITS = {Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(60)};
    /**
     * Waits before asking Horizons again for an object after a temporary failure (HTTP 429 or 5xx). A timeout is not
     * asked again: the wait was in the timeout.
     */
    static final Duration[] HORIZONS_RETRY_WAITS = {Duration.ofSeconds(5), Duration.ofSeconds(20)};
    /**
     * After this many objects in a row whose Horizons requests failed for the service's sake (temporary errors,
     * timeouts, no connection), the remaining objects are not asked: JPL's Fair Use Policy asks clients to back off
     * "rather than repeatedly retrying failed requests". They keep the field search's straight-line motion.
     */
    static final int HORIZONS_FAILURES_BEFORE_STOP = 5;
    /** The longest wait a service's {@code Retry-After} may impose before the request is asked again. */
    static final Duration MAX_RETRY_AFTER = Duration.ofMinutes(2);

    private final Http http;
    /** How many crossing objects are asked of Horizons. Production uses {@link #MAX_REFINED}. */
    private final int maxRefined;
    private final Duration[] retryWaits;
    private final Duration[] horizonsRetryWaits;
    private final Pause pause;

    public SolarSystemClient() {
        this(defaultHttp(), MAX_REFINED, RETRY_WAITS, HORIZONS_RETRY_WAITS, wait -> Thread.sleep(wait.toMillis()));
    }

    /** A client whose HTTP GET is answered by {@code http}. The desktop uses {@link #SolarSystemClient()}. */
    SolarSystemClient(Http http) {
        this(http, MAX_REFINED);
    }

    /**
     * A client with a test limit on how many objects Horizons is asked for. The desktop uses {@link #MAX_REFINED}.
     */
    SolarSystemClient(Http http, int maxRefined) {
        this(http, maxRefined, wait -> { });
    }

    /**
     * A test client whose waits before asking again go to {@code pause}, with the production waits, so a test can
     * check them without sleeping.
     */
    SolarSystemClient(Http http, int maxRefined, Pause pause) {
        this(http, maxRefined, RETRY_WAITS, HORIZONS_RETRY_WAITS, pause);
    }

    private SolarSystemClient(Http http, int maxRefined, Duration[] retryWaits, Duration[] horizonsRetryWaits, Pause pause) {
        this.http = http;
        this.maxRefined = maxRefined;
        this.retryWaits = retryWaits;
        this.horizonsRetryWaits = horizonsRetryWaits;
        this.pause = pause;
    }

    /** An object found by the field search: its position at {@code epochMillis} and its rates on the sky. */
    record Candidate(String name, boolean comet, double ra, double dec, Double magnitude,
                     double raRateArcsecPerHour, double decRateArcsecPerHour, long epochMillis) {
        Candidate withName(String updatedName) {
            return new Candidate(updatedName, comet, ra, dec, magnitude, raRateArcsecPerHour, decRateArcsecPerHour, epochMillis);
        }
    }

    /**
     * Insertion-ordered collection deduplicated across all designation keys of each object (for example both the
     * permanent number and parenthesized provisional designation of {@code "841917 (2015 RS113)"}). When a later
     * catalogue supplies a permanent asteroid number for an already-indexed provisional entry, the existing entry's
     * name is upgraded while keeping its original coordinates and rates.
     */
    private static final class DesignationIndex<T> {
        private final List<T> items = new ArrayList<>();
        private final List<String> names = new ArrayList<>();
        private final Map<String, Integer> keyToIndex = new HashMap<>();

        boolean add(T item, String name, BiFunction<T, String, T> rename) {
            List<String> keys = SolarSystemObjects.designationKeys(name);
            Integer existingIndex = null;
            for (String key : keys) {
                Integer idx = keyToIndex.get(key);
                if (idx != null) {
                    existingIndex = idx;
                    break;
                }
            }
            if (existingIndex == null) {
                int idx = items.size();
                items.add(item);
                names.add(name);
                for (String key : keys) {
                    keyToIndex.put(key, idx);
                }
                return true;
            }
            String existingName = names.get(existingIndex);
            if (SolarSystemObjects.prefersName(name, existingName)) {
                items.set(existingIndex, rename.apply(items.get(existingIndex), name));
                names.set(existingIndex, name);
            }
            for (String key : keys) {
                keyToIndex.putIfAbsent(key, existingIndex);
            }
            return false;
        }

        List<T> values() {
            return items;
        }
    }

    /** The objects of one field search and the API version that answered. */
    record Search(List<Candidate> candidates, String version) {
    }

    /**
     * Fetches the predictions. A failing service is noted in {@link SolarSystemObjects#problems}; what the others
     * answered is kept. When the main field search fails, nothing else is asked and {@link SolarSystemObjects#source}
     * is empty: the fetch failed.
     *
     * @throws InterruptedException when the thread is interrupted, which cancels the fetch
     */
    public SolarSystemObjects fetch(SolarSystemQuery query, Progress progress) throws InterruptedException {
        return fetch(query, null, 0, progress);
    }

    /**
     * Fetches the predictions of the objects near some places, as {@link #fetch} does for the whole field (the same
     * searches, observer and Horizons positions), but only for the objects that the field search puts within
     * {@code radiusArcsec} of one of {@code places} at the middle of the observing span, and all of them: there is no
     * limit on their number. "Identify all" asks this, without a magnitude limit, around the report's findings.
     *
     * @param places {RA, Dec} in degrees at the middle of the query's span
     * @throws InterruptedException when the thread is interrupted, which cancels the fetch
     */
    public SolarSystemObjects fetchNear(SolarSystemQuery query, List<double[]> places, double radiusArcsec, Progress progress)
            throws InterruptedException {
        return fetch(query, List.copyOf(places), radiusArcsec, null, progress);
    }

    /**
     * As {@link #fetchNear(SolarSystemQuery, List, double, Progress)}, but an object whose JPL Horizons positions are
     * already in {@code saved} (the session's predictions, for the same observer, over the whole span asked) keeps them
     * instead of being asked again. The field searches are always asked: newly designated objects come from them.
     */
    public SolarSystemObjects fetchNear(SolarSystemQuery query, List<double[]> places, double radiusArcsec, SolarSystemObjects saved,
                                        Progress progress) throws InterruptedException {
        return fetch(query, List.copyOf(places), radiusArcsec, saved, progress);
    }

    /** {@link #fetch} for the whole field when {@code near} is null, else {@link #fetchNear}. */
    private SolarSystemObjects fetch(SolarSystemQuery query, List<double[]> near, double radiusArcsec, Progress progress)
            throws InterruptedException {
        return fetch(query, near, radiusArcsec, null, progress);
    }

    /** The bodies of {@code saved} whose Horizons positions serve {@code query} as they are, by designation key. */
    static Map<String, SolarSystemObjects.Body> reusable(SolarSystemObjects saved, SolarSystemQuery query) {
        Map<String, SolarSystemObjects.Body> out = new HashMap<>();
        if (saved == null || saved.bodies == null || !SolarSystemStore.sameObserver(saved, query.observer())) return out;
        // Horizons samples from the start of the span asked in steps, so its last sample may fall up to a step short of the end.
        long from = query.startMillis() - CLOCK_CHECK_PAD_MILLIS + STEP_MILLIS, to = query.endMillis() + CLOCK_CHECK_PAD_MILLIS - STEP_MILLIS;
        for (SolarSystemObjects.Body body : saved.bodies) {
            if (body == null || body.orbitSolution == null || body.samples == null || body.samples.isEmpty()) continue;
            if (body.samples.getFirst().timeMillis > from || body.samples.getLast().timeMillis < to) continue;
            for (String key : SolarSystemObjects.designationKeys(body.name)) out.putIfAbsent(key, body);
        }
        return out;
    }

    private SolarSystemObjects fetch(SolarSystemQuery query, List<double[]> near, double radiusArcsec, SolarSystemObjects saved,
                                     Progress progress) throws InterruptedException {
        Map<String, SolarSystemObjects.Body> reusable = reusable(saved, query);
        int reused = 0;
        SolarSystemObjects result = baseResult(query);
        ObservingSite site = query.observer().site();
        String horizon = site == null ? null : site.horizonProblem(result.field.centerRa, result.field.centerDec,
                query.startMillis(), query.endMillis());
        if (horizon != null) {
            // The fetch still runs, so the user sees the effect; the problem says the predictions are for another place.
            result.problems.add(horizon + " The predictions below are computed for that site.");
        }

        boolean fieldDone = false;
        boolean neoDone = false;
        boolean skybotDone = false;
        boolean horizonsDone = false;
        List<Candidate> crossing = new ArrayList<>();
        int refined = 0;
        int nextHorizons = 0;
        int horizonsOk = 0;
        long horizonsNanos = 0;
        List<FetchStep> objectFailures = new ArrayList<>();
        try {
            long middle = query.startMillis() + (query.endMillis() - query.startMillis()) / 2;
            double halfSpanDays = ((query.endMillis() - query.startMillis()) / 2.0 + PAD_MILLIS) / 86_400_000.0;
            DesignationIndex<Candidate> found = new DesignationIndex<>();
            String fieldVersion = null;
            progress.stage("asteroids and comets in the field (JPL)");
            String fieldUrl = fieldSearchUrl(query, result.field, middle,
                    Math.max(MIN_MARGIN_DEG, GENERAL_RATE_DEG_PER_DAY * halfSpanDays), null);
            long fieldStart = System.nanoTime();
            try {
                Search search = loadField(fieldUrl, middle);
                search.candidates().forEach(candidate -> found.add(candidate, candidate.name(), Candidate::withName));
                fieldVersion = search.version();
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Field search", FetchStep.Status.SUCCEEDED,
                        count(search.candidates().size(), "object"), "", fieldUrl, null).timedFrom(fieldStart));
            } catch (IOException problem) {
                // Without the main search the result would be incomplete: it is a failure, with no source.
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Field search", FetchStep.Status.FAILED,
                        "", problem.getMessage(), fieldUrl, null).timedFrom(fieldStart));
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Near-Earth objects", FetchStep.Status.NOT_ASKED,
                        "", "Not sent, because the field search failed.", null, null));
                addStep(result, progress, FetchStep.of("IMCCE SkyBoT", "Field search", FetchStep.Status.NOT_ASKED,
                        "", "Not sent, because the field search failed.", null, null));
                addStep(result, progress, FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.NOT_ASKED,
                        "", "Not sent, because the field search failed.", null, null));
                result.problems.add("Field search (JPL SB-Ident): " + problem.getMessage());
                result.source = "";
                return result;
            }
            fieldDone = true;
            progress.stage("fast near-Earth objects that may cross the field (JPL)");
            String neoUrl = fieldSearchUrl(query, result.field, middle, NEO_MARGIN_DEG, "neo");
            long neoStart = System.nanoTime();
            try {
                Search search = loadField(neoUrl, middle);
                search.candidates().forEach(candidate -> found.add(candidate, candidate.name(), Candidate::withName));
                fieldVersion = fieldVersion == null ? search.version() : fieldVersion;
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Near-Earth objects", FetchStep.Status.SUCCEEDED,
                        count(search.candidates().size(), "object"), "", neoUrl, null).timedFrom(neoStart));
            } catch (IOException problem) {
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Near-Earth objects", FetchStep.Status.FAILED,
                        "", problem.getMessage(), neoUrl, null).timedFrom(neoStart));
                result.problems.add("Near-Earth object search (JPL SB-Ident): " + problem.getMessage());
            }
            neoDone = true;
            progress.stage("asteroids and comets in the field (IMCCE SkyBoT)");
            String skybotUrl = skybotUrl(query, result.field, middle,
                    Math.max(MIN_MARGIN_DEG, GENERAL_RATE_DEG_PER_DAY * halfSpanDays));
            boolean skybotAnswered = false;
            long skybotStart = System.nanoTime();
            try {
                List<Candidate> listed = parseSkybot(http.get(URI.create(skybotUrl), SKYBOT_TIMEOUT), middle, query.magnitudeLimit());
                int added = 0;
                for (Candidate candidate : listed) {
                    if (found.add(candidate, candidate.name(), Candidate::withName)) {
                        added++;
                    }
                }
                skybotAnswered = true;
                addStep(result, progress, FetchStep.of("IMCCE SkyBoT", "Field search", FetchStep.Status.SUCCEEDED,
                        count(listed.size(), "object") + (added > 0 ? ", " + added + " not found by JPL" : ""), "", skybotUrl, null)
                        .timedFrom(skybotStart));
            } catch (IOException problem) {
                addStep(result, progress, FetchStep.of("IMCCE SkyBoT", "Field search", FetchStep.Status.FAILED,
                        "", problem.getMessage() + " The JPL search is used alone.", skybotUrl, null).timedFrom(skybotStart));
                result.problems.add("Field search (IMCCE SkyBoT): " + problem.getMessage());
            }
            skybotDone = true;

            for (Candidate candidate : found.values()) {
                if (near == null ? crossesFrame(query, straightLine(candidate, query).samples)
                        : isNear(candidate, near, radiusArcsec)) {
                    crossing.add(candidate);
                }
            }
            crossing.sort(Comparator.comparingDouble(candidate -> candidate.magnitude() == null ? Double.MAX_VALUE : candidate.magnitude()));
            refined = near == null ? Math.min(maxRefined, crossing.size()) : crossing.size();
            String horizonsVersion = null;
            Map<String, Integer> bodyKeys = new HashMap<>();
            int failuresInRow = 0;
            int notAskedAfterFailures = 0;
            for (int i = 0; i < crossing.size(); i++) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                Candidate candidate = crossing.get(i);
                SolarSystemObjects.Body body = null;
                String targetName = null;
                SolarSystemObjects.Body kept = i < refined ? SolarSystemObjects.designationKeys(candidate.name()).stream()
                        .map(reusable::get).filter(Objects::nonNull).findFirst().orElse(null) : null;
                if (kept != null) {
                    body = copy(kept);
                    reused++;
                    nextHorizons = i + 1;
                } else if (i < refined && failuresInRow >= HORIZONS_FAILURES_BEFORE_STOP) {
                    notAskedAfterFailures++;
                    nextHorizons = i + 1;
                } else if (i < refined) {
                    progress.stage(String.format(Locale.US, "positions of object %d of %d (JPL Horizons): %s", i + 1, refined, candidate.name()));
                    long asked = System.nanoTime();
                    HorizonsReply reply = askHorizons(query, candidate);
                    horizonsNanos += System.nanoTime() - asked;
                    if (reply.failure() == null) {
                        body = reply.body();
                        targetName = reply.targetName();
                        if (reply.version() != null) horizonsVersion = reply.version();
                        horizonsOk++;
                        failuresInRow = 0;
                    } else {
                        objectFailures.add(reply.failure().timedFrom(asked));
                        failuresInRow = reply.serviceFailure() ? failuresInRow + 1 : 0;
                        publish(result, progress, objectFailures);
                    }
                    nextHorizons = i + 1;
                }
                if (body == null) {
                    body = straightLine(candidate, query);
                }
                if (crossesFrame(query, body.samples.stream().filter(sample -> sample.timeMillis >= query.startMillis() - PAD_MILLIS
                        && sample.timeMillis <= query.endMillis() + PAD_MILLIS).toList())) {
                    addUniqueBody(result.bodies, bodyKeys, body, candidate.name(), targetName);
                }
            }
            if (reused == 0 || refined - notAskedAfterFailures - reused > 0) {
                result.fetchSteps.add(horizonsSummary(horizonsOk, refined - notAskedAfterFailures - reused, false).elapsed(horizonsNanos / 1_000_000));
            }
            if (reused > 0) {
                result.fetchSteps.add(FetchStep.of("JPL Horizons", "Saved positions", FetchStep.Status.SUCCEEDED,
                        count(reused, "object") + " from the session's predictions",
                        "Their Horizons positions for this observer and span were already saved, so they were not asked again.", null, null));
            }
            result.fetchSteps.addAll(objectFailures);
            if (!objectFailures.isEmpty()) {
                result.problems.add(String.format(Locale.US, "JPL Horizons could not give positions for %d of %d objects; "
                        + "they use the field search's position and rate as straight-line motion, without an uncertainty.",
                        objectFailures.size(), refined - notAskedAfterFailures - reused));
            }
            if (notAskedAfterFailures > 0) {
                String why = String.format(Locale.US, "JPL Horizons failed for %d objects in a row, so the remaining %d were not "
                        + "asked; they use the field search's position and rate as straight-line motion, without an uncertainty. "
                        + "Fetch again later.", HORIZONS_FAILURES_BEFORE_STOP, notAskedAfterFailures);
                result.fetchSteps.add(FetchStep.of("JPL Horizons", "Remaining objects", FetchStep.Status.NOT_ASKED,
                        count(notAskedAfterFailures, "object"), why, null, null));
                result.problems.add(why);
            }
            if (crossing.size() > refined) {
                result.problems.add(fainterThanLimit(refined, crossing.size()));
                result.fetchSteps.add(FetchStep.of("JPL Horizons", "Fainter objects", FetchStep.Status.NOT_ASKED,
                        count(crossing.size() - refined, "object") + " not asked",
                        fainterThanLimit(refined, crossing.size()), null, null));
            }
            horizonsDone = true;
            progress.steps(List.copyOf(result.fetchSteps));
            List<String> sources = new ArrayList<>();
            if (fieldVersion != null) sources.add("JPL SB-Ident API " + fieldVersion);
            if (skybotAnswered) sources.add("IMCCE SkyBoT");
            if (horizonsVersion != null) sources.add("JPL Horizons API " + horizonsVersion);
            else if (reused > 0) sources.add("JPL Horizons (saved positions)");
            result.source = String.join(", ", sources);
            return result;
        } catch (InterruptedException interrupted) {
            if (!fieldDone) {
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Field search", FetchStep.Status.NOT_ASKED,
                        "", "The fetch was cancelled.", null, null));
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Near-Earth objects", FetchStep.Status.NOT_ASKED,
                        "", "Not sent.", null, null));
                addStep(result, progress, FetchStep.of("IMCCE SkyBoT", "Field search", FetchStep.Status.NOT_ASKED,
                        "", "Not sent.", null, null));
                addStep(result, progress, FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.NOT_ASKED,
                        "", "Not sent.", null, null));
            } else if (!neoDone) {
                addStep(result, progress, FetchStep.of("JPL SB-Ident", "Near-Earth objects", FetchStep.Status.NOT_ASKED,
                        "", "The fetch was cancelled.", null, null));
                addStep(result, progress, FetchStep.of("IMCCE SkyBoT", "Field search", FetchStep.Status.NOT_ASKED,
                        "", "Not sent.", null, null));
                addStep(result, progress, FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.NOT_ASKED,
                        "", "Not sent.", null, null));
            } else if (!skybotDone) {
                addStep(result, progress, FetchStep.of("IMCCE SkyBoT", "Field search", FetchStep.Status.NOT_ASKED,
                        "", "The fetch was cancelled.", null, null));
                addStep(result, progress, FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.NOT_ASKED,
                        "", "Not sent.", null, null));
            } else if (!horizonsDone) {
                result.fetchSteps.add(horizonsSummary(horizonsOk, nextHorizons, true).elapsed(horizonsNanos / 1_000_000));
                result.fetchSteps.addAll(objectFailures);
                int remaining = refined - nextHorizons;
                if (remaining > 0) {
                    result.fetchSteps.add(FetchStep.of("JPL Horizons", "Remaining objects", FetchStep.Status.NOT_ASKED,
                            count(remaining, "object"), "The fetch was cancelled before these were asked.", null, null));
                }
                if (crossing.size() > refined) {
                    result.fetchSteps.add(FetchStep.of("JPL Horizons", "Fainter objects", FetchStep.Status.NOT_ASKED,
                            count(crossing.size() - refined, "object") + " not asked",
                            fainterThanLimit(refined, crossing.size()), null, null));
                }
                progress.steps(List.copyOf(result.fetchSteps));
            }
            throw interrupted;
        }
    }

    /** Appends one step and publishes the list so far. The result owns the list. */
    private static void addStep(SolarSystemObjects result, Progress progress, FetchStep step) {
        result.fetchSteps.add(step);
        progress.steps(List.copyOf(result.fetchSteps));
    }

    /** Publishes the recorded steps plus object failures that are not on the result yet. */
    private static void publish(SolarSystemObjects result, Progress progress, List<FetchStep> extra) {
        List<FetchStep> shown = new ArrayList<>(result.fetchSteps);
        shown.addAll(extra);
        progress.steps(List.copyOf(shown));
    }

    /** The Horizons summary. It succeeded only when at least one asked object received positions. */
    private static FetchStep horizonsSummary(int received, int asked, boolean cancelledBeforeAny) {
        if (asked == 0) {
            return FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.NOT_ASKED, "",
                    cancelledBeforeAny ? "The fetch was cancelled." : "No object crosses the frame.", null, null);
        }
        String outcome = String.format(Locale.US, "%d of %d objects received positions", received, asked);
        if (received > 0) {
            return FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.SUCCEEDED, outcome,
                    received < asked ? "The objects that failed are listed below." : "", null, null);
        }
        return FetchStep.of("JPL Horizons", "Positions", FetchStep.Status.FAILED, outcome,
                "Every asked object failed.", null, null);
    }

    /** The existing note that objects past the Horizons limit keep the field search's straight-line motion. */
    private static String fainterThanLimit(int asked, int found) {
        return String.format(Locale.US, "Only the %d brightest of %d objects were asked of JPL Horizons; "
                + "the others use the field search's straight-line motion. Lower the magnitude limit for fewer objects.",
                asked, found);
    }

    /** "0 objects", "1 object" or "2 objects". */
    private static String count(int amount, String noun) {
        return String.format(Locale.US, "%,d %s%s", amount, noun, amount == 1 ? "" : "s");
    }

    // ==========================================
    // OBJECTS NEAR PLACES (IDENTIFY ALL)
    // ==========================================

    /** A known object at one time: name, position (degrees), V magnitude and rates on the sky ("/h). */
    public record Known(String name, boolean comet, double ra, double dec, Double magnitude,
                        double raRateArcsecPerHour, double decRateArcsecPerHour) {
        Known withName(String updatedName) {
            return new Known(updatedName, comet, ra, dec, magnitude, raRateArcsecPerHour, decRateArcsecPerHour);
        }
    }

    /** Whether the field search puts {@code candidate} within {@code radiusArcsec} of one of {@code places} ({RA, Dec}). */
    static boolean isNear(Candidate candidate, List<double[]> places, double radiusArcsec) {
        for (double[] place : places) {
            if (place != null && SkyMath.separationArcsec(candidate.ra(), candidate.dec(), place[0], place[1]) <= radiusArcsec) {
                return true;
            }
        }
        return false;
    }

    /** A Horizons answer, or the failure step; {@code serviceFailure} when the service, not the question, failed. */
    private record HorizonsReply(SolarSystemObjects.Body body, String targetName, String version, FetchStep failure,
                                 boolean serviceFailure) {
    }

    /**
     * Appends {@code body} to {@code bodies} unless any designation key of {@code body.name}, {@code candidateName}
     * or Horizons' canonical {@code targetName} is already present, in which case the existing entry is upgraded if
     * the new one has an orbit solution or a permanently numbered asteroid name.
     */
    private static void addUniqueBody(List<SolarSystemObjects.Body> bodies, Map<String, Integer> keyToIndex,
                                      SolarSystemObjects.Body body, String candidateName, String targetName) {
        List<String> keys = new ArrayList<>();
        keys.addAll(SolarSystemObjects.designationKeys(body.name));
        if (candidateName != null && !candidateName.equals(body.name)) {
            keys.addAll(SolarSystemObjects.designationKeys(candidateName));
        }
        if (targetName != null) {
            keys.addAll(SolarSystemObjects.designationKeys(targetName));
        }
        Integer existingIndex = null;
        for (String key : keys) {
            Integer idx = keyToIndex.get(key);
            if (idx != null) {
                existingIndex = idx;
                break;
            }
        }
        if (existingIndex == null) {
            int idx = bodies.size();
            bodies.add(body);
            for (String key : keys) {
                keyToIndex.put(key, idx);
            }
            return;
        }
        SolarSystemObjects.Body existing = bodies.get(existingIndex);
        boolean existingHasOrbit = existing.orbitSolution != null && !existing.orbitSolution.isBlank();
        boolean incomingHasOrbit = body.orbitSolution != null && !body.orbitSolution.isBlank();
        if (incomingHasOrbit && !existingHasOrbit) {
            if (SolarSystemObjects.prefersName(existing.name, body.name)) {
                body.name = existing.name;
            }
            bodies.set(existingIndex, body);
        } else if (SolarSystemObjects.prefersName(body.name, existing.name)) {
            existing.name = body.name;
        }
        for (String key : keys) {
            keyToIndex.putIfAbsent(key, existingIndex);
        }
    }

    private static SolarSystemObjects baseResult(SolarSystemQuery query) {
        SolarSystemObjects result = new SolarSystemObjects();
        result.fetchedAtUtc = Instant.now().toString();
        result.field = SkyField.of(query.transformer(), query.width(), query.height());
        result.startMillis = query.startMillis();
        result.endMillis = query.endMillis();
        result.magnitudeLimit = query.magnitudeLimit();
        result.observer = query.observer().description();
        result.observerKey = query.observer().key();
        return result;
    }

    /** A copy of a saved body, so the result does not share it with the saved predictions. */
    private static SolarSystemObjects.Body copy(SolarSystemObjects.Body saved) {
        SolarSystemObjects.Body body = new SolarSystemObjects.Body();
        body.name = saved.name;
        body.comet = saved.comet;
        body.orbitSolution = saved.orbitSolution;
        body.addedBy = saved.addedBy;
        body.samples = new ArrayList<>(saved.samples);
        return body;
    }

    private HorizonsReply askHorizons(SolarSystemQuery query, Candidate candidate) throws InterruptedException {
        String url = horizonsUri(query, candidate).toString();
        String answer;
        try {
            answer = getWithRetries(url, HORIZONS_TIMEOUT, horizonsRetryWaits, false, false);
        } catch (IOException problem) {
            return new HorizonsReply(null, null, null, horizonsFailure(candidate, url, problem), serviceFailure(problem));
        }
        try {
            SolarSystemObjects.Body body = parseHorizons(answer, candidate);
            return new HorizonsReply(body, parseHorizonsTargetName(answer), version(answer), null, false);
        } catch (IOException problem) {
            // Horizons answered, but not with positions for this object (for example an ambiguous designation).
            return new HorizonsReply(null, null, null, horizonsFailure(candidate, url, problem), false);
        }
    }

    private static FetchStep horizonsFailure(Candidate candidate, String url, IOException problem) {
        return FetchStep.of("JPL Horizons", candidate.name(), FetchStep.Status.FAILED,
                "Kept with the field search's straight-line motion, without an uncertainty.", problem.getMessage(), url, null);
    }

    /** Whether {@code problem} is the service failing (temporary error, timeout, no connection) rather than the question. */
    private static boolean serviceFailure(IOException problem) {
        int status = statusOf(problem);
        if (status > 0) {
            return temporaryStatus(status);
        }
        String message = problem.getMessage() == null ? "" : problem.getMessage();
        return message.contains("did not answer within") || message.contains("cannot be reached");
    }

    /**
     * GETs {@code url}, asking again after a temporary HTTP failure (429 or 5xx, or any error status when
     * {@code anyStatus}): after the service's {@code Retry-After} when it gives one (at most {@link #MAX_RETRY_AFTER}),
     * else after {@code waits}, one wait per further request. A timeout is asked again once, at once, when
     * {@code repeatTimeout}.
     */
    private String getWithRetries(String url, Duration timeout, Duration[] waits, boolean repeatTimeout, boolean anyStatus)
            throws IOException, InterruptedException {
        boolean timedOutOnce = false;
        for (int attempt = 0; ; attempt++) {
            try {
                return http.get(URI.create(url), timeout);
            } catch (IOException problem) {
                String message = problem.getMessage() == null ? "" : problem.getMessage();
                if (repeatTimeout && !timedOutOnce && message.contains("did not answer within")) {
                    timedOutOnce = true;
                    attempt--;
                    continue;
                }
                int status = statusOf(problem);
                boolean repeat = status > 0 && (anyStatus || temporaryStatus(status));
                if (!repeat || attempt >= waits.length) throw problem;
                pause.sleep(problem instanceof HttpAnswerException answer ? waitBeforeRepeat(answer, waits[attempt]) : waits[attempt]);
            }
        }
    }

    private static final Pattern HTTP_STATUS = Pattern.compile("answered HTTP (\\d{3})");

    /** The HTTP status of an error answer, or 0 when {@code problem} is not one. */
    static int statusOf(IOException problem) {
        if (problem instanceof HttpAnswerException answer) {
            return answer.status();
        }
        Matcher matcher = HTTP_STATUS.matcher(problem.getMessage() == null ? "" : problem.getMessage());
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** A temporary failure worth asking again after a wait: HTTP 429 or 5xx. */
    static boolean temporaryStatus(int status) {
        return status == 429 || status >= 500 && status <= 599;
    }

    /** The service's {@code Retry-After} (at most {@link #MAX_RETRY_AFTER}) when it gave one, else {@code planned}. */
    static Duration waitBeforeRepeat(HttpAnswerException answer, Duration planned) {
        Duration asked = answer.retryAfter();
        if (asked == null) {
            return planned;
        }
        return asked.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : asked;
    }

    // ==========================================
    // FIELD SEARCH (SB-IDENT)
    // ==========================================

    /** The SB-Ident address for this search, or null when the field, time or observer cannot form one. */
    private static String fieldSearchUrl(SolarSystemQuery query, SkyField field, long epochMillis, double marginDeg, String group) {
        double[] box = searchBox(field, marginDeg);
        SolarSystemQuery.Observer observer = query.observer();
        ObservingSite site = observer.site();
        return JplSbIdentUrlBuilder.buildField(observer.observatoryCode(),
                site == null ? null : site.latitudeDeg(), site == null ? null : site.longitudeDeg(),
                site == null ? null : site.altitudeMeters(), epochMillis, box[0], box[1], box[2], box[3],
                Double.isFinite(query.magnitudeLimit()) ? query.magnitudeLimit() : null, group);
    }

    /**
     * The objects of one SB-Ident request. A missing address is the same failure as a search that cannot be formed.
     * An error answer is asked again after each of the waits; a search that did not answer in time is asked once more
     * at once (the wait was in the timeout), so a stalled service costs at most two timeouts.
     */
    private Search loadField(String url, long epochMillis) throws IOException, InterruptedException {
        if (url == null) {
            throw new IOException("the search could not be formed from the field, time and observer.");
        }
        return parseFieldSearch(getWithRetries(url, SB_IDENT_TIMEOUT, retryWaits, true, true), epochMillis);
    }

    /**
     * The search box of SB-Ident around the field widened by {@code marginDeg} on the sky: {RA centre, Dec centre, RA
     * half-width, Dec half-width} in degrees of RA and Dec. A field that reaches a pole is searched all round in RA.
     */
    static double[] searchBox(SkyField field, double marginDeg) {
        double decMin = Double.MAX_VALUE;
        double decMax = -Double.MAX_VALUE;
        double raOffset = 0;
        for (int i = 0; i < field.cornerRa.length; i++) {
            decMin = Math.min(decMin, field.cornerDec[i]);
            decMax = Math.max(decMax, field.cornerDec[i]);
            raOffset = Math.max(raOffset, Math.abs(wrap180(field.cornerRa[i] - field.centerRa)));
        }
        decMin = Math.max(-90, decMin - marginDeg);
        decMax = Math.min(90, decMax + marginDeg);
        double widest = Math.max(Math.abs(decMin), Math.abs(decMax));
        double raHalf = raOffset + marginDeg / Math.max(1e-3, Math.cos(Math.toRadians(widest)));
        if (raHalf >= 180 || widest >= 89.99) {
            raHalf = 180;
        }
        return new double[]{field.centerRa, (decMin + decMax) / 2, raHalf, (decMax - decMin) / 2};
    }

    /** The objects of an SB-Ident answer, at {@code epochMillis}. */
    static Search parseFieldSearch(String answer, long epochMillis) throws IOException {
        JsonObject root = json(answer);
        String version = version(root);
        if (!root.has("fields_second") || !root.has("data_second_pass")) {
            // A field without objects comes back with a count of 0, or only with "warning": "no matching records".
            if (root.has("n_second_pass") || root.has("n_first_pass") || root.has("warning") || root.has("observer")) {
                return new Search(List.of(), version);
            }
            throw new IOException("answered without a list of objects.");
        }
        JsonArray fields = root.getAsJsonArray("fields_second");
        int name = column(fields, "Object name");
        int ra = column(fields, "Astrometric RA");
        int dec = column(fields, "Astrometric Dec");
        int magnitude = column(fields, "Visual magnitude");
        int raRate = column(fields, "RA rate");
        int decRate = column(fields, "Dec rate");
        if (name < 0 || ra < 0 || dec < 0) {
            throw new IOException("answered without the expected columns.");
        }
        List<Candidate> candidates = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("data_second_pass")) {
            JsonArray row = element.getAsJsonArray();
            String objectName = text(row, name);
            Double raDeg = parseSexagesimal(text(row, ra), 15);
            Double decDeg = parseSexagesimal(text(row, dec), 1);
            if (objectName == null || raDeg == null || decDeg == null) {
                continue;
            }
            Double raRateValue = leadingNumber(text(row, raRate));
            Double decRateValue = leadingNumber(text(row, decRate));
            candidates.add(new Candidate(objectName.trim(), isComet(objectName), raDeg, decDeg, leadingNumber(text(row, magnitude)),
                    raRateValue == null ? 0 : raRateValue, decRateValue == null ? 0 : decRateValue, epochMillis));
        }
        return new Search(candidates, version);
    }

    // ==========================================
    // FIELD SEARCH (SKYBOT)
    // ==========================================

    /**
     * The SkyBoT cone search over the field widened by {@code marginDeg}, at {@code epochMillis}, for the configured
     * observatory code or else the geocentre: SkyBoT takes no coordinates. The topocentric offset only moves where an
     * object is found, not whether; Horizons then computes its positions for the actual observer.
     */
    static String skybotUrl(SolarSystemQuery query, SkyField field, long epochMillis, double marginDeg) {
        String code = query.observer().observatoryCode();
        double radius = Math.hypot(field.widthDeg, field.heightDeg) / 2 + marginDeg;
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("-ep", DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.US).withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochMilli(epochMillis)));
        parameters.put("-ra", String.format(Locale.US, "%.6f", field.centerRa));
        parameters.put("-dec", String.format(Locale.US, "%.6f", field.centerDec));
        parameters.put("-rd", String.format(Locale.US, "%.6f", radius));
        parameters.put("-mime", "json");
        parameters.put("-output", "all");
        parameters.put("-observer", code == null || code.isBlank() ? GEOCENTRE : code.trim());
        // Asteroids, no planets, comets.
        parameters.put("-objFilter", "101");
        parameters.put("-from", "SpacePixels");
        StringBuilder url = new StringBuilder(SKYBOT).append('?');
        for (Map.Entry<String, String> parameter : parameters.entrySet()) {
            url.append(url.charAt(url.length() - 1) == '?' ? "" : "&").append(parameter.getKey()).append('=')
                    .append(URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8));
        }
        return url.toString();
    }

    /**
     * The asteroids and comets of a SkyBoT answer no fainter than {@code magnitudeLimit}, named as JPL names them so
     * Horizons can be asked for them. An empty answer (SkyBoT's HTTP 204) is an empty field. Rates are on the sky,
     * in arcseconds per hour, like JPL's.
     */
    static List<Candidate> parseSkybot(String answer, long epochMillis, double magnitudeLimit) throws IOException {
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        JsonArray rows;
        try {
            rows = JsonParser.parseString(answer).getAsJsonArray();
        } catch (RuntimeException notAList) {
            throw new IOException("SkyBoT answered without a list of objects.");
        }
        List<Candidate> candidates = new ArrayList<>();
        for (JsonElement element : rows) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject row = element.getAsJsonObject();
            String designation = string(row, "Name");
            Double ra = parseSexagesimal(string(row, "RA (hms)"), 15);
            Double dec = parseSexagesimal(string(row, "DEC (dms)"), 1);
            Double magnitude = leadingNumber(string(row, "VMag (mag)"));
            if (designation == null || ra == null || dec == null || magnitude != null && magnitude > magnitudeLimit) {
                continue;
            }
            String objectClass = string(row, "Class");
            boolean comet = objectClass != null && objectClass.toLowerCase(Locale.ROOT).contains("comet");
            Double raRate = leadingNumber(string(row, "dRA (arcsec/h)"));
            Double decRate = leadingNumber(string(row, "dDEC (arcsec/h)"));
            candidates.add(new Candidate(skybotName(string(row, "Num"), designation.trim(), comet), comet || isComet(designation),
                    ra, dec, magnitude, raRate == null ? 0 : raRate, decRate == null ? 0 : decRate, epochMillis));
        }
        return candidates;
    }

    /** A SkyBoT member as text, or null when it is absent. */
    private static String string(JsonObject row, String key) {
        return row.has(key) && row.get(key).isJsonPrimitive() ? row.get(key).getAsString() : null;
    }

    /**
     * A SkyBoT object named as JPL names it: "649341 (2011 DK30)" for a numbered asteroid with a provisional name,
     * "194 Prokne" for a named one, "(2022 QJ95)" for an unnumbered one, a numbered comet as "29P/name" and another
     * comet's designation as it is.
     */
    static String skybotName(String number, String designation, boolean comet) {
        if (comet) {
            boolean numbered = number != null && !number.isBlank() && !number.equals("-") && !designation.startsWith(number.trim());
            return numbered ? number.trim() + "/" + designation : designation;
        }
        boolean provisional = PROVISIONAL_ASTEROID.matcher(designation).matches();
        if (number == null || number.isBlank() || number.equals("-")) {
            return provisional ? "(" + designation + ")" : designation;
        }
        return number.trim() + (provisional ? " (" + designation + ")" : " " + designation);
    }

    /**
     * The primary key that identifies one object across JPL and SkyBoT names: the number of a numbered asteroid, the
     * designation of an unnumbered one, and a comet's designation without its name.
     */
    static String designationKey(String name) {
        return SolarSystemObjects.primaryDesignationKey(name);
    }

    // ==========================================
    // OBSERVATORY CODES (HORIZONS)
    // ==========================================

    /**
     * An MPC observatory station as JPL Horizons knows it: its name and geodetic place (east longitude and latitude
     * in degrees, altitude in metres).
     */
    public record Station(String code, String name, double longitudeDeg, double latitudeDeg, double altitudeMeters) { }

    private static final Pattern CENTER_NAME = Pattern.compile("Center-site name:\\s*(.+)");
    private static final Pattern CENTER_GEODETIC = Pattern.compile(
            "Center geodetic\\s*:\\s*([-+.0-9]+)\\s*,\\s*([-+.0-9]+)\\s*,\\s*([-+.0-9]+)");

    /**
     * Where the station of an MPC observatory code is, from one small Horizons request. Throws when the code is
     * unknown or Horizons cannot be reached.
     *
     * @throws InterruptedException when the thread is interrupted, which cancels the request
     */
    public Station station(String code) throws IOException, InterruptedException {
        String trimmed = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (!trimmed.matches("[A-Z0-9]{3}")) {
            throw new IOException("\"" + code + "\" is not a three-character observatory code.");
        }
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("format", "json");
        parameters.put("COMMAND", quoted("10"));
        parameters.put("OBJ_DATA", quoted("NO"));
        parameters.put("MAKE_EPHEM", quoted("YES"));
        parameters.put("EPHEM_TYPE", quoted("OBSERVER"));
        parameters.put("CENTER", quoted(trimmed + "@399"));
        parameters.put("START_TIME", quoted("2000-01-01 00:00"));
        parameters.put("STOP_TIME", quoted("2000-01-01 01:00"));
        parameters.put("STEP_SIZE", quoted("1 h"));
        parameters.put("QUANTITIES", quoted("1"));
        StringBuilder url = new StringBuilder(HORIZONS).append('?');
        for (Map.Entry<String, String> parameter : parameters.entrySet()) {
            url.append(url.charAt(url.length() - 1) == '?' ? "" : "&").append(parameter.getKey()).append('=')
                    .append(URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8));
        }
        return parseStation(trimmed, http.get(URI.create(url.toString()), HORIZONS_TIMEOUT));
    }

    /** The station in a Horizons answer for a code; an answer without a site means the code is unknown. */
    static Station parseStation(String code, String answer) throws IOException {
        JsonObject root;
        try {
            root = json(answer);
        } catch (IOException error) {
            // Horizons answers an unknown code with an error ("No site matches").
            if (error.getMessage() != null && error.getMessage().contains("No site")) {
                throw new IOException("JPL Horizons does not know observatory code " + code + ".");
            }
            throw error;
        }
        String result = root.has("result") ? root.get("result").getAsString() : "";
        Matcher geodetic = CENTER_GEODETIC.matcher(result);
        if (!geodetic.find()) {
            throw new IOException("JPL Horizons does not know observatory code " + code + ".");
        }
        Matcher name = CENTER_NAME.matcher(result);
        double longitude = Double.parseDouble(geodetic.group(1));
        return new Station(code, name.find() ? name.group(1).trim() : code, longitude > 180 ? longitude - 360 : longitude,
                Double.parseDouble(geodetic.group(2)), 1000 * Double.parseDouble(geodetic.group(3)));
    }

    // ==========================================
    // POSITIONS (HORIZONS)
    // ==========================================

    /** The candidate's Horizons table over the observing span plus clock-review padding, with the admitted observer. */
    static URI horizonsUri(SolarSystemQuery query, Candidate candidate) {
        double rate = Math.hypot(candidate.raRateArcsecPerHour(), candidate.decRateArcsecPerHour());
        long step = rate > FAST_RATE_ARCSEC_PER_HOUR ? FAST_STEP_MILLIS : STEP_MILLIS;
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("format", "json");
        parameters.put("COMMAND", quoted(horizonsCommand(candidate.name())));
        parameters.put("OBJ_DATA", quoted("NO"));
        parameters.put("MAKE_EPHEM", quoted("YES"));
        parameters.put("EPHEM_TYPE", quoted("OBSERVER"));
        SolarSystemQuery.Observer observer = query.observer();
        if (observer.observatoryCode() != null) {
            parameters.put("CENTER", quoted(observer.observatoryCode() + "@399"));
        } else {
            ObservingSite site = observer.site();
            parameters.put("CENTER", quoted("coord@399"));
            parameters.put("COORD_TYPE", quoted("GEODETIC"));
            parameters.put("SITE_COORD", quoted(String.format(Locale.US, "%.6f,%.6f,%.4f",
                    site.longitudeDeg(), site.latitudeDeg(), site.altitudeMeters() / 1000.0)));
        }
        parameters.put("START_TIME", quoted(HORIZONS_INPUT.format(Instant.ofEpochMilli(query.startMillis() - CLOCK_CHECK_PAD_MILLIS))));
        parameters.put("STOP_TIME", quoted(HORIZONS_INPUT.format(Instant.ofEpochMilli(query.endMillis() + CLOCK_CHECK_PAD_MILLIS))));
        parameters.put("STEP_SIZE", quoted((step / 60_000L) + " m"));
        parameters.put("QUANTITIES", quoted("1,9,36"));
        parameters.put("ANG_FORMAT", quoted("DEG"));
        parameters.put("CSV_FORMAT", quoted("YES"));
        parameters.put("EXTRA_PREC", quoted("YES"));
        parameters.put("TIME_DIGITS", quoted("SECONDS"));
        StringBuilder url = new StringBuilder(HORIZONS).append('?');
        for (Map.Entry<String, String> parameter : parameters.entrySet()) {
            url.append(url.charAt(url.length() - 1) == '?' ? "" : "&").append(parameter.getKey()).append('=')
                    .append(URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8));
        }
        return URI.create(url.toString());
    }

    private static final Pattern NUMBERED_COMET = Pattern.compile("^(\\d+[PDI](-[A-Z]+)?)/");
    private static final Pattern PROVISIONAL_COMET = Pattern.compile("^([PCDXI]/\\d{4} [A-Z]{1,2}\\d*(-[A-Z]+)?)");
    private static final Pattern A_DESIGNATION = Pattern.compile("^(A/\\d{4} [A-Z]{1,2}\\d*)");
    private static final Pattern PROVISIONAL_ASTEROID = Pattern.compile("^\\(?(\\d{4} (?:[A-Z]{2}\\d*|[PT]-[L123]))\\)?$");
    private static final Pattern NUMBERED_ASTEROID = Pattern.compile("^(\\d+)(?: .*)?$");

    /** Whether a JPL object name is a comet's, such as "41P/Tuttle-Giacobini-Kresak" or "C/2018 Y1 (Iwamoto)". */
    static boolean isComet(String name) {
        String trimmed = name == null ? "" : name.trim();
        return NUMBERED_COMET.matcher(trimmed).find() || PROVISIONAL_COMET.matcher(trimmed).find();
    }

    /**
     * The Horizons COMMAND for a JPL object name: "194;" for a numbered asteroid (the semicolon keeps 301 Bavaria from
     * being the Moon), "DES=2014 QV125;" for an unnumbered one, and for a comet its designation with the
     * closest-apparition orbit, without fragments for a parent comet.
     */
    static String horizonsCommand(String name) {
        String trimmed = name.trim();
        Matcher matcher = NUMBERED_COMET.matcher(trimmed);
        if (matcher.find()) {
            return "DES=" + matcher.group(1) + ";CAP" + (matcher.group(2) == null ? ";NOFRAG" : "");
        }
        matcher = PROVISIONAL_COMET.matcher(trimmed);
        if (matcher.find()) {
            return "DES=" + matcher.group(1) + ";CAP" + (matcher.group(2) == null ? ";NOFRAG" : "");
        }
        matcher = A_DESIGNATION.matcher(trimmed);
        if (matcher.find()) {
            return "DES=" + matcher.group(1) + ";";
        }
        matcher = PROVISIONAL_ASTEROID.matcher(trimmed);
        if (matcher.matches()) {
            return "DES=" + matcher.group(1) + ";";
        }
        matcher = NUMBERED_ASTEROID.matcher(trimmed);
        if (matcher.matches()) {
            return matcher.group(1) + ";";
        }
        return trimmed + ";";
    }

    private static final Pattern SOLUTION = Pattern.compile("Target body name:.*\\{source:\\s*([^}]+)}");
    private static final Pattern TARGET_BODY_NAME = Pattern.compile("Target body name:\\s*([^\\r\\n{]+)");

    /** Extracts Horizons' canonical {@code Target body name:} value (trimmed), or null when absent. */
    static String parseHorizonsTargetName(String answer) {
        try {
            JsonObject root = json(answer);
            if (!root.has("result")) {
                return null;
            }
            Matcher matcher = TARGET_BODY_NAME.matcher(root.get("result").getAsString());
            if (matcher.find()) {
                String name = matcher.group(1).trim().replaceAll("\\s+", " ");
                return name.isEmpty() ? null : name;
            }
        } catch (IOException ignored) {
            // Caller handles malformed Horizons replies via parseHorizons.
        }
        return null;
    }

    /** The body of a Horizons answer: its positions, magnitudes and uncertainties, and the orbit solution. */
    static SolarSystemObjects.Body parseHorizons(String answer, Candidate candidate) throws IOException {
        JsonObject root = json(answer);
        if (!root.has("result")) {
            throw new IOException("Horizons answered without a result.");
        }
        String result = root.get("result").getAsString();
        int startOfTable = result.indexOf("$$SOE");
        int endOfTable = result.indexOf("$$EOE");
        if (startOfTable < 0 || endOfTable < startOfTable) {
            throw new IOException("Horizons gave no positions for " + candidate.name() + ".");
        }
        String[] head = result.substring(0, startOfTable).split("\\R");
        List<String> columns = null;
        for (int i = head.length - 1; i >= 0; i--) {
            if (head[i].contains("R.A.") && head[i].contains("DEC")) {
                columns = new ArrayList<>();
                // Split like the rows, keeping the empty field after the final comma, so the two align.
                for (String column : head[i].split(",", -1)) {
                    columns.add(column.trim());
                }
                break;
            }
        }
        if (columns == null) {
            throw new IOException("Horizons answered without the expected columns.");
        }
        int ra = indexStartingWith(columns, "R.A.");
        int dec = indexStartingWith(columns, "DEC_");
        int magnitude = Math.max(indexStartingWith(columns, "APmag"), indexStartingWith(columns, "T-mag"));
        int raSigma = indexStartingWith(columns, "RA_3sigma");
        int decSigma = indexStartingWith(columns, "DEC_3sigma");
        if (ra < 0 || dec < 0) {
            throw new IOException("Horizons answered without positions.");
        }
        SolarSystemObjects.Body body = new SolarSystemObjects.Body();
        body.name = candidate.name();
        body.comet = candidate.comet();
        Matcher targetMatcher = TARGET_BODY_NAME.matcher(result);
        if (!body.comet && targetMatcher.find()) {
            String canonical = targetMatcher.group(1).trim().replaceAll("\\s+", " ");
            if (SolarSystemObjects.prefersName(canonical, body.name)) {
                body.name = canonical;
            }
        }
        Matcher solution = SOLUTION.matcher(result);
        body.orbitSolution = solution.find() ? solution.group(1).trim() : "JPL Horizons";
        for (String line : result.substring(startOfTable + 5, endOfTable).split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            String[] values = line.split(",", -1);
            // The flag fields between the time and R.A. vary: on the step where the object rises, transits or sets
            // for the site, Horizons writes its two flags as one field ("r " for " , "). The columns from R.A. on
            // are fixed, so they are counted from the end of the row.
            int shift = values.length - columns.size();
            Double raValue = number(values, shifted(ra, shift));
            Double decValue = number(values, shifted(dec, shift));
            if (raValue == null || decValue == null || raValue < 0 || raValue > 360 || decValue < -90 || decValue > 90) {
                continue;
            }
            SolarSystemObjects.Sample sample = new SolarSystemObjects.Sample();
            try {
                sample.timeMillis = LocalDateTime.parse(values[0].trim(), HORIZONS_OUTPUT).toInstant(ZoneOffset.UTC).toEpochMilli();
            } catch (RuntimeException unreadable) {
                throw new IOException("Horizons answered with an unreadable time: " + values[0].trim());
            }
            sample.ra = raValue;
            sample.dec = decValue;
            sample.magnitude = number(values, shifted(magnitude, shift));
            sample.raSigmaArcsec = number(values, shifted(raSigma, shift));
            sample.decSigmaArcsec = number(values, shifted(decSigma, shift));
            body.samples.add(sample);
        }
        if (body.samples.isEmpty()) {
            throw new IOException("Horizons gave no positions for " + candidate.name() + ".");
        }
        return body;
    }

    // ==========================================
    // STRAIGHT-LINE MOTION AND THE FRAME
    // ==========================================

    /** The candidate moving in a straight line at its rates over the padded span, sampled like a Horizons answer. */
    static SolarSystemObjects.Body straightLine(Candidate candidate, SolarSystemQuery query) {
        SolarSystemObjects.Body body = new SolarSystemObjects.Body();
        body.name = candidate.name();
        body.comet = candidate.comet();
        long start = query.startMillis() - PAD_MILLIS;
        long end = query.endMillis() + PAD_MILLIS;
        double cosDec = Math.max(1e-6, Math.cos(Math.toRadians(candidate.dec())));
        for (long time = start; ; time = Math.min(end, time + STEP_MILLIS)) {
            double hours = (time - candidate.epochMillis()) / 3_600_000.0;
            SolarSystemObjects.Sample sample = new SolarSystemObjects.Sample();
            sample.timeMillis = time;
            sample.ra = ((candidate.ra() + candidate.raRateArcsecPerHour() * hours / 3600.0 / cosDec) % 360.0 + 360.0) % 360.0;
            sample.dec = Math.max(-90, Math.min(90, candidate.dec() + candidate.decRateArcsecPerHour() * hours / 3600.0));
            sample.magnitude = candidate.magnitude();
            body.samples.add(sample);
            if (time >= end) {
                break;
            }
        }
        return body;
    }

    /** Whether the path through these samples passes over the frame, or within {@link #FRAME_ROOM} of it. */
    static boolean crossesFrame(SolarSystemQuery query, List<SolarSystemObjects.Sample> samples) {
        double roomX = query.width() * FRAME_ROOM;
        double roomY = query.height() * FRAME_ROOM;
        double left = -0.5 - roomX;
        double top = -0.5 - roomY;
        double right = query.width() - 0.5 + roomX;
        double bottom = query.height() - 0.5 + roomY;
        double[] previous = null;
        for (SolarSystemObjects.Sample sample : samples) {
            double[] pixel = query.transformer().skyToPixel(sample.ra, sample.dec);
            if (pixel == null || !Double.isFinite(pixel[0]) || !Double.isFinite(pixel[1])) {
                previous = null;
                continue;
            }
            if (pixel[0] >= left && pixel[0] <= right && pixel[1] >= top && pixel[1] <= bottom) {
                return true;
            }
            if (previous != null && segmentCrosses(previous, pixel, left, top, right, bottom)) {
                return true;
            }
            previous = pixel;
        }
        return false;
    }

    /** Whether the segment from a to b passes through the rectangle (Liang–Barsky clipping). */
    private static boolean segmentCrosses(double[] a, double[] b, double left, double top, double right, double bottom) {
        double dx = b[0] - a[0];
        double dy = b[1] - a[1];
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {a[0] - left, right - a[0], a[1] - top, bottom - a[1]};
        double enter = 0;
        double leave = 1;
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) {
                if (q[i] < 0) {
                    return false;
                }
            } else {
                double t = q[i] / p[i];
                if (p[i] < 0) {
                    enter = Math.max(enter, t);
                } else {
                    leave = Math.min(leave, t);
                }
            }
        }
        return enter <= leave;
    }

    // ==========================================
    // HTTP AND PARSING HELPERS
    // ==========================================

    /**
     * The production GET: the shared HTTP client and SpacePixels' User-Agent, and one JPL request at a time in this
     * process ({@link JplRequestGate}). An error status is an {@link HttpAnswerException} carrying any
     * {@code Retry-After} in seconds.
     */
    private static Http defaultHttp() {
        HttpClient client = HttpIdentity.sharedClient();
        return (uri, timeout) -> JplRequestGate.send(uri, () -> {
            String service = uri.getHost() != null && uri.getHost().contains("imcce") ? "SkyBoT" : "JPL";
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(timeout)
                    .header("Accept", "application/json").header("User-Agent", HttpIdentity.userAgent()).GET().build();
            HttpResponse<String> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (java.net.http.HttpTimeoutException e) {
                throw new IOException(service + " did not answer within " + timeout.toSeconds() + " s.");
            } catch (java.net.ConnectException e) {
                throw new IOException(service + " cannot be reached (no internet connection?).");
            }
            String body = response.body() == null ? "" : response.body();
            if (response.statusCode() == 204) {
                return "";
            }
            if (response.statusCode() != 200) {
                throw new HttpAnswerException(service + " answered HTTP " + response.statusCode() + messageOf(body),
                        response.statusCode(),
                        HttpAnswerException.retryAfterSeconds(response.headers().firstValue("Retry-After").orElse(null)));
            }
            return body;
        });
    }

    /** ": " and the message of a JPL error answer, or "." when it has none. */
    private static String messageOf(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            for (String key : new String[]{"message", "error"}) {
                if (root.has(key) && root.get(key).isJsonPrimitive()) {
                    return ": " + root.get(key).getAsString();
                }
            }
        } catch (RuntimeException notJson) {
            // fall through
        }
        return ".";
    }

    private static JsonObject json(String answer) throws IOException {
        try {
            JsonObject root = JsonParser.parseString(answer).getAsJsonObject();
            if (root.has("error") && !root.get("error").isJsonNull()) {
                throw new IOException(root.get("error").getAsString());
            }
            return root;
        } catch (RuntimeException notJson) {
            throw new IOException("answered with something other than the expected JSON.");
        }
    }

    private static String version(JsonObject root) {
        if (root.has("signature") && root.get("signature").isJsonObject()) {
            JsonObject signature = root.getAsJsonObject("signature");
            if (signature.has("version")) {
                return signature.get("version").getAsString();
            }
        }
        return "?";
    }

    private static String version(String answer) throws IOException {
        return version(json(answer));
    }

    private static int column(JsonArray fields, String prefix) {
        for (int i = 0; i < fields.size(); i++) {
            if (fields.get(i).getAsString().startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    private static int indexStartingWith(List<String> columns, String prefix) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    private static String text(JsonArray row, int index) {
        return index < 0 || index >= row.size() || row.get(index).isJsonNull() ? null : row.get(index).getAsString();
    }

    /** A header column's index in a row whose fields before R.A. are shifted; an absent column stays absent. */
    private static int shifted(int index, int shift) {
        return index < 0 ? index : index + shift;
    }

    private static Double number(String[] values, int index) {
        return index < 0 || index >= values.length ? null : leadingNumber(values[index]);
    }

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*([-+]?\\d+(?:\\.\\d*)?(?:[eE][-+]?\\d+)?|[-+]?\\.\\d+)");

    /** The number at the start of a value, as in "13.0T" or "4.444E+01"; null for "n.a." or nothing. */
    static Double leadingNumber(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = LEADING_NUMBER.matcher(value);
        return matcher.find() ? Double.valueOf(matcher.group(1)) : null;
    }

    private static final Pattern SEXAGESIMAL = Pattern.compile("^\\s*([-+]?)(\\d+)\\D+(\\d+)\\D+(\\d+(?:\\.\\d*)?)");

    /** "10:47:15.06" (hours, {@code unit} 15) or "+04 57'11.7\"" (degrees, {@code unit} 1) in degrees; null if unreadable. */
    static Double parseSexagesimal(String value, double unit) {
        if (value == null) {
            return null;
        }
        Matcher matcher = SEXAGESIMAL.matcher(value);
        if (!matcher.find()) {
            return null;
        }
        double magnitude = Integer.parseInt(matcher.group(2)) + Integer.parseInt(matcher.group(3)) / 60.0
                + Double.parseDouble(matcher.group(4)) / 3600.0;
        return ("-".equals(matcher.group(1)) ? -magnitude : magnitude) * unit;
    }

    private static String quoted(String value) {
        return "'" + value + "'";
    }

    private static double wrap180(double degrees) {
        return ((degrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
    }
}
