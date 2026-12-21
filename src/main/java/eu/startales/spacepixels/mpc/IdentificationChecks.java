/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.mpc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Report-local store for Identify all and MPC Isolated Tracklet File (ITF) checks, kept beside the report as
 * {@value #FILE_NAME}.
 *
 * <p>It holds two layers in one atomic file:
 * <ul>
 *   <li>the cumulative coverage records ({@link Checks#identify}, {@link Checks#itf}) read by MPC export so an
 *       unidentified object is never silently exported without having been checked;</li>
 *   <li>versioned structured results ({@link Checks#results}, schema version {@value #CURRENT_SCHEMA_VERSION})
 *       retaining the latest per-finding Identify all and ITF matches, query inputs (observer hash, observation span,
 *       header WCS key and applied Gaia plate correction), exact checked IDs and completion status so Asteroids &amp;
 *       Comets can restore the evidence offline after reopening, whether produced in the window or by the CLI.</li>
 * </ul>
 *
 * <p>All updates to a report folder are serialized in-process and written through {@link StagedFile} using a unique
 * temporary file per write, so simultaneous Identify all and ITF completions never overwrite each other or corrupt
 * an existing file on write failure.</p>
 */
public final class IdentificationChecks {
    public static final String FILE_NAME = "identification_checks.json";
    /** Schema version carrying structured {@link Results} alongside the legacy coverage records. */
    public static final int CURRENT_SCHEMA_VERSION = 2;

    /** The two checks. */
    public enum Kind { IDENTIFY, ITF }

    /** One cumulative coverage record: when it last ran, from where, every object covered, and last problems. */
    public static final class Check {
        public String atUtc;
        public String by;
        public List<String> objects;
        public List<String> problems;

        /** Whether the check has covered that object. */
        public boolean covers(String id) {
            return objects != null && objects.contains(id);
        }
    }

    /**
     * Comparison inputs captured when a check starts, used on reopen to judge whether saved results still describe the
     * current observer, frame span and effective plate solution without revealing raw site coordinates.
     */
    public static final class CheckInputs {
        /** Privacy-preserving hash of the observer ({@link SolarSystemQuery.Observer#key()}); null when not site-dependent. */
        public String observerKey;
        /** Human-readable observer source without coordinates (e.g. {@code IAU code W84}); null when not site-dependent. */
        public String observerDescription;
        /** First frame start time and last frame end time in UTC milliseconds. */
        public Long spanStartMillis;
        public Long spanEndMillis;
        /** Mid-session comparison epoch in UTC milliseconds (Identify all); null for ITF. */
        public Long epochMillis;
        /** Uncorrected header WCS key ({@link WcsCoordinateTransformer#solutionKey()}). */
        public String headerSolutionKey;
        /** Whether a Gaia plate correction was active on the sky solution used for the check. */
        public boolean plateCorrectionApplied;
        /** Fit timestamp of the applied plate correction, or null when uncorrected. */
        public String plateCorrectionFittedAtUtc;
        /** Gaia release code ({@code DR3}/{@code DR4}) of the applied plate correction, or null when uncorrected. */
        public String plateCorrectionGaiaRelease;

        /** Captures comparison inputs for an Identify all check (including observer and mid-session epoch). */
        public static CheckInputs forIdentify(ReportedObjects.Report report, WcsCoordinateTransformer header,
                                              PlateSolutionCorrection correction, FitsFileInformation[] files,
                                              SolarSystemQuery.Observer observer, long epochMillis) {
            return capture(report, header, correction, files, observer, epochMillis);
        }

        /** Captures comparison inputs for an MPC ITF check (plate solution, correction and frame span). */
        public static CheckInputs forItf(ReportedObjects.Report report, WcsCoordinateTransformer header,
                                         PlateSolutionCorrection correction, FitsFileInformation[] files) {
            return capture(report, header, correction, files, null, null);
        }

        /** Captures comparison inputs for either check; {@code observer} and {@code epochMillis} may be null for ITF. */
        public static CheckInputs capture(ReportedObjects.Report report, WcsCoordinateTransformer header,
                                          PlateSolutionCorrection correction, FitsFileInformation[] files,
                                          SolarSystemQuery.Observer observer, Long epochMillis) {
            CheckInputs inputs = new CheckInputs();
            if (observer != null) {
                inputs.observerKey = observer.key();
                inputs.observerDescription = observer.description();
            }
            long[] span = reportSpan(report, files);
            if (span != null) {
                inputs.spanStartMillis = span[0];
                inputs.spanEndMillis = span[1];
            }
            inputs.epochMillis = epochMillis;
            if (header != null) {
                inputs.headerSolutionKey = header.solutionKey();
                int[] size = frameSize(report, files);
                if (correction != null && correction.enabled && size != null
                        && correction.apply(header, null, size[0], size[1]) != header) {
                    inputs.plateCorrectionApplied = true;
                    inputs.plateCorrectionFittedAtUtc = correction.fittedAtUtc;
                    inputs.plateCorrectionGaiaRelease = correction.gaiaRelease().code();
                }
            }
            return inputs;
        }

        /**
         * Explains which recorded query inputs differ from {@code current}; empty when the saved result is still
         * compatible with {@code current}.
         */
        public List<String> incompatibilities(CheckInputs current) {
            List<String> reasons = new ArrayList<>();
            if (observerKey != null) {
                String currentKey = current == null ? null : current.observerKey;
                if (currentKey == null) {
                    reasons.add("observing site is no longer configured");
                } else if (!observerKey.equals(currentKey)) {
                    String currentDesc = current.observerDescription;
                    if (observerDescription != null && !observerDescription.isBlank()
                            && currentDesc != null && !currentDesc.isBlank()
                            && !observerDescription.equals(currentDesc)) {
                        reasons.add("observing site changed (" + observerDescription + " → " + currentDesc + ")");
                    } else {
                        reasons.add("observing site changed");
                    }
                }
            }
            if (headerSolutionKey != null) {
                String currentHeader = current == null ? null : current.headerSolutionKey;
                if (!headerSolutionKey.equals(currentHeader)) {
                    reasons.add("plate solution changed");
                }
            }
            boolean currentApplied = current != null && current.plateCorrectionApplied;
            if (plateCorrectionApplied != currentApplied) {
                reasons.add(plateCorrectionApplied ? "plate correction switched off" : "plate correction switched on");
            } else if (plateCorrectionApplied) {
                String savedRel = normalizeRelease(plateCorrectionGaiaRelease);
                String currentRel = normalizeRelease(current.plateCorrectionGaiaRelease);
                if (!Objects.equals(savedRel, currentRel)) {
                    reasons.add("plate correction Gaia release changed (" + savedRel + " → " + currentRel + ")");
                } else if (!Objects.equals(plateCorrectionFittedAtUtc, current.plateCorrectionFittedAtUtc)) {
                    reasons.add("plate correction refitted");
                }
            }
            if (spanStartMillis != null && current != null && current.spanStartMillis != null
                    && (!Objects.equals(spanStartMillis, current.spanStartMillis)
                    || !Objects.equals(spanEndMillis, current.spanEndMillis))) {
                reasons.add("frame time span changed");
            }
            if (epochMillis != null && current != null && current.epochMillis != null
                    && !Objects.equals(epochMillis, current.epochMillis)) {
                reasons.add("comparison epoch changed");
            }
            return List.copyOf(reasons);
        }

        private static String normalizeRelease(String code) {
            return code == null || code.isBlank() ? "DR3" : code.trim();
        }
    }

    /** Normalized saved form of one {@link NearbyKnown.Match}. */
    public static final class NearbyMatchRecord {
        public String name;
        public Double magnitude;
        public double offsetArcsec;
        public double rateDifferenceArcsecPerHour;
        public boolean motionAgrees;
        public String nearerFinding;
        public Double nearerOffsetArcsec;

        /** Converts a live {@link NearbyKnown.Match} into its persisted record form. */
        public static NearbyMatchRecord from(NearbyKnown.Match m) {
            NearbyMatchRecord r = new NearbyMatchRecord();
            r.name = m.name();
            r.magnitude = m.magnitude();
            r.offsetArcsec = m.offsetArcsec();
            r.rateDifferenceArcsecPerHour = m.rateDifferenceArcsecPerHour();
            r.motionAgrees = m.motionAgrees();
            r.nearerFinding = m.nearerFinding();
            r.nearerOffsetArcsec = m.nearerOffsetArcsec();
            return r;
        }

        /** Restores the live {@link NearbyKnown.Match} domain record. */
        public NearbyKnown.Match toMatch() {
            return new NearbyKnown.Match(name, magnitude, offsetArcsec, rateDifferenceArcsecPerHour,
                    motionAgrees, nearerFinding, nearerOffsetArcsec);
        }
    }

    /** Structured result of the latest Identify all check for one report. */
    public static final class IdentifyResult {
        public String atUtc;
        public String by;
        /** Exact finding IDs checked in this run (distinguishing checked-with-no-match from unchecked). */
        public List<String> checkedObjects = new ArrayList<>();
        /** Non-empty when the services answered only partially. */
        public List<String> problems;
        /** True only when this run finished without partial-service problems. */
        public boolean complete;
        public CheckInputs inputs;
        public int knownBodiesFetched;
        /** Non-empty nearby match lists keyed by finding ID (checked findings absent here had no matches within 1′). */
        public Map<String, List<NearbyMatchRecord>> matches = new LinkedHashMap<>();

        /** Whether this run completed with no recorded problems. */
        public boolean isComplete() {
            return complete && (problems == null || problems.isEmpty());
        }

        /** Whether this run checked {@code id}. */
        public boolean covers(String id) {
            return checkedObjects != null && checkedObjects.contains(id);
        }

        /** Restores the per-finding nearby-match map for every finding covered by this run. */
        public Map<String, List<NearbyKnown.Match>> toNearbyMap() {
            Map<String, List<NearbyKnown.Match>> restored = new LinkedHashMap<>();
            if (checkedObjects != null) {
                for (String id : checkedObjects) {
                    if (id == null) continue;
                    restored.put(id, convertList(matches == null ? null : matches.get(id)));
                }
            }
            if (matches != null) {
                for (var entry : matches.entrySet()) {
                    if (entry.getKey() != null && !restored.containsKey(entry.getKey())) {
                        restored.put(entry.getKey(), convertList(entry.getValue()));
                    }
                }
            }
            return restored;
        }

        private static List<NearbyKnown.Match> convertList(List<NearbyMatchRecord> records) {
            if (records == null || records.isEmpty()) return List.of();
            List<NearbyKnown.Match> list = new ArrayList<>(records.size());
            for (NearbyMatchRecord r : records) {
                if (r != null && r.name != null) list.add(r.toMatch());
            }
            return List.copyOf(list);
        }

        /** Builds a structured {@link IdentifyResult} from one completed or partial Identify all run. */
        public static IdentifyResult from(String by, Collection<String> checkedObjects, List<String> problems,
                                          CheckInputs inputs, int knownBodiesFetched,
                                          Map<String, List<NearbyKnown.Match>> nearbyByFinding, Instant now) {
            IdentifyResult r = new IdentifyResult();
            r.atUtc = (now == null ? Instant.now() : now).toString();
            r.by = by;
            LinkedHashSet<String> checked = new LinkedHashSet<>();
            if (checkedObjects != null) {
                for (String id : checkedObjects) if (id != null && !id.isBlank()) checked.add(id);
            }
            r.checkedObjects = new ArrayList<>(checked);
            List<String> cleanProblems = cleanProblems(problems);
            r.problems = cleanProblems.isEmpty() ? null : cleanProblems;
            r.complete = cleanProblems.isEmpty();
            r.inputs = inputs;
            r.knownBodiesFetched = Math.max(0, knownBodiesFetched);
            if (nearbyByFinding != null) {
                for (String id : checked) {
                    List<NearbyKnown.Match> found = nearbyByFinding.get(id);
                    if (found == null || found.isEmpty()) continue;
                    List<NearbyMatchRecord> converted = new ArrayList<>(found.size());
                    for (NearbyKnown.Match m : found) if (m != null) converted.add(NearbyMatchRecord.from(m));
                    if (!converted.isEmpty()) r.matches.put(id, converted);
                }
            }
            return r;
        }
    }

    /** Persisted form of one parsed 80-column MPC ITF observation (needed for trial orbit fitting after reopen). */
    public static final class ItfObservationRecord {
        public long epochMillis;
        public double raDegrees;
        public double decDegrees;
        public String magnitude;

        /** Converts a live {@link MpcItfCatalog.Observation} to its persisted record form. */
        public static ItfObservationRecord from(MpcItfCatalog.Observation o) {
            ItfObservationRecord r = new ItfObservationRecord();
            r.epochMillis = o.epochMillis();
            r.raDegrees = o.raDegrees();
            r.decDegrees = o.decDegrees();
            r.magnitude = o.magnitude();
            return r;
        }

        /** Restores the live {@link MpcItfCatalog.Observation}. */
        public MpcItfCatalog.Observation toObservation() {
            return new MpcItfCatalog.Observation(epochMillis, raDegrees, decDegrees, magnitude);
        }
    }

    /** Persisted form of one {@link MpcItfCatalog.Tracklet}, including its retained observations. */
    public static final class ItfTrackletRecord {
        public String observatoryCode;
        public String trackletId;
        public int observationCount;
        public long startMillis;
        public long endMillis;
        public long midMillis;
        public double midRaDegrees;
        public double midDecDegrees;
        public Double speedArcsecPerHour;
        public Double positionAngleDegrees;
        public String magnitude;
        public List<ItfObservationRecord> observations = new ArrayList<>();

        /** Converts a live {@link MpcItfCatalog.Tracklet} to its persisted record form. */
        public static ItfTrackletRecord from(MpcItfCatalog.Tracklet t) {
            ItfTrackletRecord r = new ItfTrackletRecord();
            r.observatoryCode = t.observatoryCode();
            r.trackletId = t.trackletId();
            r.observationCount = t.observationCount();
            r.startMillis = t.startMillis();
            r.endMillis = t.endMillis();
            r.midMillis = t.midMillis();
            r.midRaDegrees = t.midRaDegrees();
            r.midDecDegrees = t.midDecDegrees();
            r.speedArcsecPerHour = t.speedArcsecPerHour();
            r.positionAngleDegrees = t.positionAngleDegrees();
            r.magnitude = t.magnitude();
            if (t.observations() != null) {
                for (MpcItfCatalog.Observation o : t.observations()) {
                    if (o != null) r.observations.add(ItfObservationRecord.from(o));
                }
            }
            return r;
        }

        /** Restores the live {@link MpcItfCatalog.Tracklet}. */
        public MpcItfCatalog.Tracklet toTracklet() {
            List<MpcItfCatalog.Observation> obs = new ArrayList<>();
            if (observations != null) {
                for (ItfObservationRecord o : observations) {
                    if (o != null) obs.add(o.toObservation());
                }
            }
            return new MpcItfCatalog.Tracklet(observatoryCode, trackletId, observationCount,
                    startMillis, endMillis, midMillis, midRaDegrees, midDecDegrees,
                    speedArcsecPerHour, positionAngleDegrees, magnitude, List.copyOf(obs));
        }
    }

    /** Persisted form of one {@link MpcItfCatalog.Match}. */
    public static final class ItfMatchRecord {
        public ItfTrackletRecord tracklet;
        public boolean sameNight;
        public double deltaDays;
        public double offsetArcsec;
        public Double speedDiffArcsecPerHour;
        public Double paDiffDegrees;

        /** Converts a live {@link MpcItfCatalog.Match} to its persisted record form. */
        public static ItfMatchRecord from(MpcItfCatalog.Match m) {
            ItfMatchRecord r = new ItfMatchRecord();
            r.tracklet = m.tracklet() == null ? null : ItfTrackletRecord.from(m.tracklet());
            r.sameNight = m.sameNight();
            r.deltaDays = m.deltaDays();
            r.offsetArcsec = m.offsetArcsec();
            r.speedDiffArcsecPerHour = m.speedDiffArcsecPerHour();
            r.paDiffDegrees = m.paDiffDegrees();
            return r;
        }

        /** Restores the live {@link MpcItfCatalog.Match}. */
        public MpcItfCatalog.Match toMatch() {
            return new MpcItfCatalog.Match(tracklet == null ? null : tracklet.toTracklet(),
                    sameNight, deltaDays, offsetArcsec, speedDiffArcsecPerHour, paDiffDegrees);
        }
    }

    /** Persisted same-night and nearby-night ITF matches for one finding. */
    public static final class ItfFindingRecord {
        public List<ItfMatchRecord> sameNight = new ArrayList<>();
        public List<ItfMatchRecord> nearbyNights = new ArrayList<>();

        /** Converts a live {@link MpcItfCatalog.FindingMatches} to its persisted record form. */
        public static ItfFindingRecord from(MpcItfCatalog.FindingMatches fm) {
            ItfFindingRecord r = new ItfFindingRecord();
            if (fm.sameNight() != null) {
                for (MpcItfCatalog.Match m : fm.sameNight()) if (m != null) r.sameNight.add(ItfMatchRecord.from(m));
            }
            if (fm.nearbyNights() != null) {
                for (MpcItfCatalog.Match m : fm.nearbyNights()) if (m != null) r.nearbyNights.add(ItfMatchRecord.from(m));
            }
            return r;
        }

        /** Restores the live {@link MpcItfCatalog.FindingMatches} for {@code findingId}. */
        public MpcItfCatalog.FindingMatches toFindingMatches(String findingId) {
            List<MpcItfCatalog.Match> same = new ArrayList<>();
            if (sameNight != null) {
                for (ItfMatchRecord m : sameNight) if (m != null && m.tracklet != null) same.add(m.toMatch());
            }
            List<MpcItfCatalog.Match> nearby = new ArrayList<>();
            if (nearbyNights != null) {
                for (ItfMatchRecord m : nearbyNights) if (m != null && m.tracklet != null) nearby.add(m.toMatch());
            }
            return new MpcItfCatalog.FindingMatches(findingId, List.copyOf(same), List.copyOf(nearby));
        }
    }

    /** Structured result of the latest MPC ITF scan for one report. */
    public static final class ItfResult {
        public String atUtc;
        public String by;
        /** Exact finding IDs scanned in this run. */
        public List<String> checkedObjects = new ArrayList<>();
        /** Non-empty when the scan was incomplete. */
        public List<String> problems;
        /** True only when this scan completed without problems. */
        public boolean complete;
        public CheckInputs inputs;
        /** UTC timestamp (ISO-8601) of the cached {@code itf.txt.gz} snapshot that produced these matches. */
        public String snapshotTimeUtc;
        public long linesScanned;
        public int candidateTracklets;
        public int nearbyDays = MpcItfCatalog.DEFAULT_NEARBY_DAYS;
        /** Matched findings only (checked findings absent here had no same-night or nearby-night ITF matches). */
        public Map<String, ItfFindingRecord> matches = new LinkedHashMap<>();

        /** Whether this run completed with no recorded problems. */
        public boolean isComplete() {
            return complete && (problems == null || problems.isEmpty());
        }

        /** Whether this scan covered {@code id}. */
        public boolean covers(String id) {
            return checkedObjects != null && checkedObjects.contains(id);
        }

        /** Parsed UTC instant of the ITF archive snapshot, or null when unavailable. */
        public Instant snapshotInstant() {
            if (snapshotTimeUtc == null || snapshotTimeUtc.isBlank()) return null;
            try {
                return Instant.parse(snapshotTimeUtc);
            } catch (RuntimeException unreadable) {
                return null;
            }
        }

        /** Effective nearby-day window used by this scan. */
        public int effectiveNearbyDays() {
            return nearbyDays > 0 ? nearbyDays : MpcItfCatalog.DEFAULT_NEARBY_DAYS;
        }

        /** Restores the full {@link MpcItfCatalog.SearchResult}, including retained tracklet observations. */
        public MpcItfCatalog.SearchResult toSearchResult() {
            Map<String, MpcItfCatalog.FindingMatches> byFinding = new LinkedHashMap<>();
            if (checkedObjects != null) {
                for (String id : checkedObjects) {
                    if (id == null) continue;
                    ItfFindingRecord rec = matches == null ? null : matches.get(id);
                    byFinding.put(id, rec == null
                            ? new MpcItfCatalog.FindingMatches(id, List.of(), List.of())
                            : rec.toFindingMatches(id));
                }
            }
            if (matches != null) {
                for (var entry : matches.entrySet()) {
                    if (entry.getKey() != null && !byFinding.containsKey(entry.getKey()) && entry.getValue() != null) {
                        byFinding.put(entry.getKey(), entry.getValue().toFindingMatches(entry.getKey()));
                    }
                }
            }
            return new MpcItfCatalog.SearchResult(snapshotInstant(), linesScanned, candidateTracklets,
                    Collections.unmodifiableMap(byFinding));
        }

        /** Builds a structured {@link ItfResult} from one MPC ITF scan. */
        public static ItfResult from(String by, Collection<String> checkedObjects, List<String> problems,
                                     CheckInputs inputs, MpcItfCatalog.SearchResult searchResult,
                                     int nearbyDays, Instant now) {
            ItfResult r = new ItfResult();
            r.atUtc = (now == null ? Instant.now() : now).toString();
            r.by = by;
            LinkedHashSet<String> checked = new LinkedHashSet<>();
            if (checkedObjects != null) {
                for (String id : checkedObjects) if (id != null && !id.isBlank()) checked.add(id);
            }
            r.checkedObjects = new ArrayList<>(checked);
            List<String> cleanProblems = cleanProblems(problems);
            r.problems = cleanProblems.isEmpty() ? null : cleanProblems;
            r.complete = cleanProblems.isEmpty();
            r.inputs = inputs;
            r.nearbyDays = nearbyDays > 0 ? nearbyDays : MpcItfCatalog.DEFAULT_NEARBY_DAYS;
            if (searchResult != null) {
                r.snapshotTimeUtc = searchResult.snapshotTime() == null ? null : searchResult.snapshotTime().toString();
                r.linesScanned = searchResult.linesScanned();
                r.candidateTracklets = searchResult.candidateTracklets();
                if (searchResult.byFinding() != null) {
                    for (String id : checked) {
                        MpcItfCatalog.FindingMatches fm = searchResult.byFinding().get(id);
                        if (fm != null && (fm.hasSameNight() || fm.hasNearbyNights())) {
                            r.matches.put(id, ItfFindingRecord.from(fm));
                        }
                    }
                }
            }
            return r;
        }
    }

    /** Container for the latest structured Identify all and MPC ITF results in {@value #FILE_NAME}. */
    public static final class Results {
        public IdentifyResult identify;
        public ItfResult itf;
    }

    /** The full persisted record: cumulative export coverage and optional structured results. */
    public static final class Checks {
        public int schemaVersion = 1;
        public Check identify;
        public Check itf;
        public Results results;

        /** That coverage check, or null when it never ran. */
        public Check get(Kind kind) {
            return kind == Kind.IDENTIFY ? identify : itf;
        }

        /** The latest structured Identify all result, or null for legacy/unchecked reports. */
        public IdentifyResult identifyResult() {
            return results == null ? null : results.identify;
        }

        /** The latest structured MPC ITF result, or null for legacy/unchecked reports. */
        public ItfResult itfResult() {
            return results == null ? null : results.itf;
        }
    }

    /** Seam for writing serialized JSON to the target file, defaulting to {@link StagedFile}. */
    @FunctionalInterface
    interface JsonWriter {
        void write(File target, String json) throws IOException;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int LOCK_STRIPES = 64;
    private static final Object[] REPORT_LOCKS = new Object[LOCK_STRIPES];
    private static final JsonWriter DEFAULT_WRITER = (target, json) ->
            StagedFile.write(target, staged -> Files.writeString(staged, json, StandardCharsets.UTF_8));

    static {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            REPORT_LOCKS[i] = new Object();
        }
    }

    private IdentificationChecks() { }

    /** The record beside the report; empty when there is none or it cannot be read. */
    public static Checks load(File reportFolder) {
        if (reportFolder == null || !reportFolder.isDirectory()) return new Checks();
        synchronized (lockFor(reportFolder)) {
            return loadUnlocked(reportFolder);
        }
    }

    /**
     * Records cumulative export coverage that a check ran now over {@code objects} without replacing structured results:
     * they join the objects it covered before, while the timestamp and problems are this run's.
     */
    public static void record(File reportFolder, Kind kind, String by, Collection<String> objects, List<String> problems)
            throws IOException {
        if (reportFolder == null || !reportFolder.isDirectory()) return;
        updateAtomically(reportFolder, DEFAULT_WRITER, checks -> updateCoverage(checks, kind, by, objects, problems, Instant.now()));
    }

    /**
     * Atomically records both cumulative Identify all coverage and the structured {@link IdentifyResult} for
     * {@code reportFolder}, preserving any stored MPC ITF check and result.
     */
    public static IdentifyResult recordIdentify(File reportFolder, String by, Collection<String> checkedObjects,
                                                List<String> problems, CheckInputs inputs, int knownBodiesFetched,
                                                Map<String, List<NearbyKnown.Match>> nearbyByFinding) throws IOException {
        return recordIdentify(reportFolder, by, checkedObjects, problems, inputs, knownBodiesFetched,
                nearbyByFinding, Instant.now(), DEFAULT_WRITER);
    }

    /** Package-private overload with injectable clock and writer seam for deterministic and failure tests. */
    static IdentifyResult recordIdentify(File reportFolder, String by, Collection<String> checkedObjects,
                                         List<String> problems, CheckInputs inputs, int knownBodiesFetched,
                                         Map<String, List<NearbyKnown.Match>> nearbyByFinding,
                                         Instant now, JsonWriter writer) throws IOException {
        IdentifyResult result = IdentifyResult.from(by, checkedObjects, problems, inputs, knownBodiesFetched, nearbyByFinding, now);
        if (reportFolder == null || !reportFolder.isDirectory()) return result;
        updateAtomically(reportFolder, writer, checks -> {
            updateCoverage(checks, Kind.IDENTIFY, by, checkedObjects, problems, now);
            checks.schemaVersion = CURRENT_SCHEMA_VERSION;
            if (checks.results == null) checks.results = new Results();
            checks.results.identify = result;
        });
        return result;
    }

    /**
     * Atomically records both cumulative MPC ITF coverage and the structured {@link ItfResult} (including retained
     * tracklet observations) for {@code reportFolder}, preserving any stored Identify all check and result.
     */
    public static ItfResult recordItf(File reportFolder, String by, Collection<String> checkedObjects,
                                      List<String> problems, CheckInputs inputs,
                                      MpcItfCatalog.SearchResult searchResult, int nearbyDays) throws IOException {
        return recordItf(reportFolder, by, checkedObjects, problems, inputs, searchResult, nearbyDays, Instant.now(), DEFAULT_WRITER);
    }

    /** Package-private overload with injectable clock and writer seam for deterministic and failure tests. */
    static ItfResult recordItf(File reportFolder, String by, Collection<String> checkedObjects,
                               List<String> problems, CheckInputs inputs,
                               MpcItfCatalog.SearchResult searchResult, int nearbyDays,
                               Instant now, JsonWriter writer) throws IOException {
        ItfResult result = ItfResult.from(by, checkedObjects, problems, inputs, searchResult, nearbyDays, now);
        if (reportFolder == null || !reportFolder.isDirectory()) return result;
        updateAtomically(reportFolder, writer, checks -> {
            updateCoverage(checks, Kind.ITF, by, checkedObjects, problems, now);
            checks.schemaVersion = CURRENT_SCHEMA_VERSION;
            if (checks.results == null) checks.results = new Results();
            checks.results.itf = result;
        });
        return result;
    }

    /**
     * What an export should say about an object that goes to the MPC as a new one (not Known, no designation from the
     * MPC): the checks that have not covered it, and the problems of the last Identify all; empty when both covered it.
     * {@code label} names the object.
     */
    public static List<String> problems(File reportFolder, String label, String id) {
        return problems(load(reportFolder), label, id);
    }

    /** As {@link #problems(File, String, String)}, for a report's checks already read. */
    public static List<String> problems(Checks checks, String label, String id) {
        var out = new ArrayList<String>();
        if (checks.identify == null || !checks.identify.covers(id)) {
            out.add(label + ": identify has not been run on it (Identify all in the window), so a faint known object "
                    + "below the report's magnitude limit could go to the MPC as a new one.");
        } else if (checks.identify.problems != null && !checks.identify.problems.isEmpty()) {
            out.add(label + ": the last identify (" + checks.identify.atUtc + ") was incomplete: "
                    + String.join(" ", checks.identify.problems));
        }
        if (checks.itf == null || !checks.itf.covers(id)) {
            out.add(label + ": itf has not been run on it (Check MPC ITF in the window), so it may already be among the "
                    + "tracklets others reported.");
        }
        return out;
    }

    private static void updateAtomically(File reportFolder, JsonWriter writer, java.util.function.Consumer<Checks> mutator)
            throws IOException {
        synchronized (lockFor(reportFolder)) {
            Checks checks = loadUnlocked(reportFolder);
            mutator.accept(checks);
            File file = new File(reportFolder, FILE_NAME);
            writer.write(file, GSON.toJson(checks));
        }
    }

    private static void updateCoverage(Checks checks, Kind kind, String by, Collection<String> objects,
                                       List<String> problems, Instant now) {
        Check previous = checks.get(kind);
        var covered = new TreeSet<String>(previous == null || previous.objects == null ? List.of() : previous.objects);
        if (objects != null) {
            for (String id : objects) if (id != null && !id.isBlank()) covered.add(id);
        }
        Check check = new Check();
        check.atUtc = (now == null ? Instant.now() : now).toString();
        check.by = by;
        check.objects = new ArrayList<>(covered);
        List<String> clean = cleanProblems(problems);
        check.problems = clean.isEmpty() ? null : clean;
        if (kind == Kind.IDENTIFY) checks.identify = check; else checks.itf = check;
    }

    private static Checks loadUnlocked(File reportFolder) {
        File file = new File(reportFolder, FILE_NAME);
        if (!file.isFile()) return new Checks();
        try {
            Checks read = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), Checks.class);
            return read == null ? new Checks() : read;
        } catch (IOException | JsonParseException unreadable) {
            return new Checks();
        }
    }

    private static Object lockFor(File reportFolder) {
        Path normalized = reportFolder.toPath().toAbsolutePath().normalize();
        String key = normalized.toString().toLowerCase(Locale.ROOT);
        return REPORT_LOCKS[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
    }

    private static List<String> cleanProblems(List<String> problems) {
        if (problems == null || problems.isEmpty()) return List.of();
        List<String> clean = new ArrayList<>();
        for (String p : problems) {
            if (p != null && !p.isBlank()) clean.add(p.trim());
        }
        return List.copyOf(clean);
    }

    private static long[] reportSpan(ReportedObjects.Report report, FitsFileInformation[] files) {
        if (report != null && report.frames() != null && !report.frames().isEmpty()) {
            long first = report.frames().stream().mapToLong(ReportedObjects.Frame::timestampMillis).filter(t -> t > 0).min().orElse(0);
            long last = report.frames().stream().filter(f -> f.timestampMillis() > 0)
                    .mapToLong(f -> f.timestampMillis() + Math.max(0L, f.exposureMillis())).max().orElse(0);
            if (first > 0) return new long[]{first, Math.max(first, last)};
        }
        return files == null ? null : SolarSystemQuery.observingSpan(files);
    }

    private static int[] frameSize(ReportedObjects.Report report, FitsFileInformation[] files) {
        if (files != null && files.length > 0 && files[0] != null && files[0].getSizeWidth() > 0 && files[0].getSizeHeight() > 0) {
            return new int[]{files[0].getSizeWidth(), files[0].getSizeHeight()};
        }
        if (report != null && report.frames() != null && !report.frames().isEmpty()) {
            var first = report.frames().getFirst();
            if (first.width() > 0 && first.height() > 0) return new int[]{first.width(), first.height()};
        }
        return null;
    }
}
