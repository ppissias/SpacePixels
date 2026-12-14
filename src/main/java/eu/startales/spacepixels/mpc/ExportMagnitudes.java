/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.evidence.NightFacts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueClient;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;

import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * The Gaia G magnitudes of the observations in an MPC file, as the command line's {@code export} and the Asteroids &amp;
 * Comets window both add them: per object and night, measured with all the object's reportable positions of that night,
 * calibrated on the session's saved Gaia DR3 stars. Best effort: a position, night or object without a magnitude goes
 * into the file with its position only, and {@link Result#measured()} says why. Stateless.
 */
public final class ExportMagnitudes {
    /** Gaia depth fetched for comparison stars when the saved catalogue has too few usable ones. */
    public static final double DEEPER_STARS = 20.0;
    /** Largest field, in square degrees, for that fetch. */
    public static final double DEEPER_FIELD_SQUARE_DEGREES = 1.0;

    private ExportMagnitudes() { }

    /** A session's inputs for the magnitudes: its frames, plate solution and Gaia stars, or why it has none. */
    public record Frames(GaiaMagnitudes.Session session, GaiaMagnitudes.DeeperStars deeper, String problem) {
        /** A session without magnitudes, and why. */
        public static Frames none(String problem) {
            return new Frames(null, null, problem);
        }

        /** The filter of the session's frames (the FITS FILTER card's first word), or null when they do not say. */
        public String filter() {
            return session == null ? null : ExportMagnitudes.filter(session.files());
        }
    }

    /**
     * What was measured.
     *
     * @param photometry the magnitudes, by observation
     * @param measured   one entry per object and session: {@code object}, {@code session}, {@code observations},
     *                   {@code measured} and the measurement's details, or {@code notes} saying why there is none
     * @param leftOut    the objects whose magnitudes were all left out for their colour: {@code object}, {@code colour},
     *                   {@code reason}
     */
    public record Result(Map<MpcObservation, AdesPsv.Photometry> photometry, List<Map<String, Object>> measured,
                         List<Map<String, Object>> leftOut) { }

    /** The filter of a session's frames, as its first frame's header gives it ({@link NightFacts#filter}), or null. */
    public static String filter(FitsFileInformation[] files) {
        return files == null || files.length == 0 || files[0] == null ? null : NightFacts.filter(files[0].getFitsHeader());
    }

    /**
     * A session's inputs for the magnitudes, from its prepared folder: the frames' headers, the plate solution with
     * its correction, and the saved Gaia catalogue; fainter Gaia stars are fetched once with {@code config} when the
     * catalogue has too few usable comparison stars and the field is small enough.
     */
    public static Frames frames(File prepared, AppConfig config) {
        try {
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(prepared, null)) { files = importer.readHeaders(); }
            var resolved = WcsSolutionResolver.resolveUncorrected(null, files);
            PlateSolutionCorrection correction = PlateSolutionCorrection.load(prepared);
            var reduction = AstrometricReduction.create(resolved == null ? null : resolved.getTransformer(), correction, files);
            if (reduction.reduction() == null) return Frames.none(reduction.problem());
            SkyCatalogue catalogue = SkyCatalogueStore.load(prepared);
            if (catalogue == null) return Frames.none("The session has no saved Gaia catalogue.");
            if (!reduction.reduction().isMpcAdesAccepted()) return Frames.none("Magnitudes are calibrated on Gaia DR3 only.");
            FitsFileInformation middle = files[files.length / 2];
            var wcs = correction.apply(resolved.getTransformer(), middle.getFileName(), middle.getSizeWidth(), middle.getSizeHeight());
            var session = new GaiaMagnitudes.Session(files, wcs, PhotometryStars.candidates(catalogue), catalogue.gaiaEpochMillis(),
                    GaiaMagnitudes.fromFiles(files), Double.NaN);
            GaiaMagnitudes.DeeperStars deeper = null;
            if (catalogue.field != null && catalogue.field.widthDeg * catalogue.field.heightDeg <= DEEPER_FIELD_SQUARE_DEGREES) {
                List<SkyCatalogue.Star> fetched = new ArrayList<>();
                boolean[] tried = {false};
                deeper = () -> {
                    synchronized (fetched) {
                        if (!tried[0]) {
                            tried[0] = true;
                            try {
                                fetched.addAll(new SkyCatalogueClient(config).fetchStars(catalogue.field, DEEPER_STARS, catalogue.gaiaRelease()));
                            } catch (InterruptedException interrupted) {
                                tried[0] = false;
                                Thread.currentThread().interrupt();
                                throw new java.io.IOException("interrupted", interrupted);
                            }
                        }
                        return fetched;
                    }
                };
            }
            return new Frames(session, deeper, null);
        } catch (Exception failure) {
            return Frames.none("The session's frames could not be read: " + failure.getMessage());
        }
    }

    /**
     * Measures the Gaia G magnitude of every observation of the tracklets on its session's frames, per object and
     * session. The measurement takes in all the reportable positions of the object on that night ({@code measuredWith};
     * an observation without an entry stands for itself): the motion, the comparison stars and the median of the frames
     * around the path all come from them, so a magnitude does not change when another position of the night is left out
     * of the file. An object whose colour no asteroid has ({@link MagnitudeColours.Colour#notAnAsteroids()}) keeps none
     * of its magnitudes.
     *
     * @param framesOf  a session's inputs, by session name (asked once per session and call)
     * @param cache     measurements kept between calls, by the positions measured together; may be null
     * @param cancelled stops the measuring, with a {@link CancellationException}
     */
    public static Result measure(List<AdesPsv.Tracklet> tracklets, Map<MpcObservation, String> sessionOf,
                                 Map<MpcObservation, List<MpcObservation>> measuredWith, Function<String, Frames> framesOf,
                                 Map<List<MpcObservation>, GaiaMagnitudes.Result> cache, PrintStream log, BooleanSupplier cancelled) {
        Map<MpcObservation, AdesPsv.Photometry> photometry = new HashMap<>();
        List<Map<String, Object>> measured = new ArrayList<>(), leftOut = new ArrayList<>();
        Map<String, Frames> sessions = new HashMap<>();
        for (AdesPsv.Tracklet t : tracklets) {
            List<MagnitudeColours.Measured> objectMagnitudes = new ArrayList<>();
            List<Map<String, Object>> objectEntries = new ArrayList<>();
            Map<String, List<MpcObservation>> bySession = new LinkedHashMap<>();
            for (MpcObservation o : t.observations()) {
                String session = sessionOf.get(o);
                if (session != null) bySession.computeIfAbsent(session, k -> new ArrayList<>()).add(o);
            }
            String name = t.permID() != null && !t.permID().isBlank() ? t.permID().trim()
                    : t.provID() != null && !t.provID().isBlank() ? t.provID().trim() : t.trkSub();
            for (var entry : bySession.entrySet()) {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("object", name);
                m.put("session", entry.getKey());
                m.put("observations", entry.getValue().size());
                Frames inputs = sessions.computeIfAbsent(entry.getKey(), framesOf);
                if (inputs.problem() != null) {
                    m.put("measured", 0);
                    m.put("notes", List.of(inputs.problem()));
                    measured.add(m);
                    continue;
                }
                log.println(name + ": magnitudes on " + entry.getKey());
                try {
                    List<MpcObservation> exported = entry.getValue();
                    List<MpcObservation> night = measuredTogether(exported, measuredWith);
                    GaiaMagnitudes.Result result = cache == null ? null : cache.get(night);
                    if (result == null) {
                        result = GaiaMagnitudes.measure(inputs.session(), night, inputs.deeper(), cancelled);
                        if (result == null) throw new CancellationException();
                        if (cache != null) cache.put(night, result);
                    }
                    List<Double> values = new ArrayList<>();
                    List<String> times = new ArrayList<>();
                    for (MpcObservation o : exported) {
                        GaiaMagnitudes.Magnitude g = result.magnitudes().get(o);
                        if (g == null) continue;
                        photometry.put(o, new AdesPsv.Photometry(g.mag(), g.rms(), GaiaMagnitudes.BAND, AstrometricReduction.GAIA_DR3));
                        objectMagnitudes.add(new MagnitudeColours.Measured(o.midpointMillis(), inputs.filter(), g.mag(), g.rms()));
                        values.add(Math.round(g.mag() * 100) / 100.0);
                        times.add(java.time.Instant.ofEpochMilli(o.midpointMillis()).toString());
                    }
                    m.put("measured", values.size());
                    m.put("measuredWith", night.size());
                    m.put("comparisonStars", result.comparisonStars());
                    if (Double.isFinite(result.colourTerm())) m.put("colourTerm", Math.round(result.colourTerm() * 1000) / 1000.0);
                    m.put("g", values);
                    m.put("times", times);
                    if (inputs.filter() != null) m.put("filter", inputs.filter());
                    if (!result.notes().isEmpty()) m.put("notes", result.notes());
                } catch (CancellationException stop) {
                    throw stop;
                } catch (Exception failure) {
                    if (cancelled.getAsBoolean()) throw new CancellationException();
                    m.put("measured", 0);
                    m.put("notes", List.of("The magnitudes could not be measured: " + failure.getMessage()));
                }
                measured.add(m);
                objectEntries.add(m);
            }
            for (MagnitudeColours.Colour colour : MagnitudeColours.of(objectMagnitudes)) {
                String why = colour.notAnAsteroids();
                if (why == null) continue;
                for (MpcObservation o : t.observations()) photometry.remove(o);
                for (Map<String, Object> m : objectEntries) m.put("leftOut", true);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("object", name);
                out.put("colour", colour.text());
                out.put("reason", why);
                leftOut.add(out);
                break;
            }
        }
        return new Result(photometry, measured, leftOut);
    }

    /**
     * The positions measured together with {@code exported} (one object's observations on one session) for the
     * magnitudes: all the reportable positions of that night given for any of them in {@code measuredWith}, with
     * {@code exported} itself, each once, in time order.
     */
    public static List<MpcObservation> measuredTogether(List<MpcObservation> exported, Map<MpcObservation, List<MpcObservation>> measuredWith) {
        var all = new LinkedHashSet<MpcObservation>();
        for (MpcObservation o : exported) all.addAll(measuredWith.getOrDefault(o, List.of(o)));
        all.addAll(exported);
        List<MpcObservation> night = new ArrayList<>(all);
        night.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
        return night;
    }

    /**
     * What the magnitudes say for a person, in one line: how many positions have one, and for each session without
     * any, why; the objects left out for their colour.
     */
    public static String summary(Result result, int positions) {
        int with = result.photometry().size();
        List<String> parts = new ArrayList<>();
        parts.add(with == 0 ? "No magnitudes" : "Magnitudes (Gaia G): " + with + " of " + positions + " positions");
        var why = new LinkedHashSet<String>();
        for (Map<String, Object> m : result.measured()) {
            if (!Integer.valueOf(0).equals(m.get("measured")) || Boolean.TRUE.equals(m.get("leftOut"))) continue;
            Object notes = m.get("notes");
            String reason = notes instanceof List<?> list && !list.isEmpty() ? String.valueOf(list.getFirst()) : "none measured";
            why.add(m.get("object") + " on " + m.get("session") + ": " + reason.replaceAll("\\.$", ""));
        }
        for (Map<String, Object> m : result.leftOut()) why.add(m.get("object") + ": left out, " + m.get("reason"));
        if (!why.isEmpty()) parts.add(String.join("; ", why));
        return String.join(". ", parts) + ".";
    }
}
