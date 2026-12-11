/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.fits.ObservingSite;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The last orbit computed for each of a report's objects, kept beside the report as {@value #FILE_NAME}, so the
 * Asteroids &amp; Comets window shows it again when reopened and recovery planning needs no new fit. Each entry names
 * the observations it was fitted to ({@link #inputs}): an orbit is shown again only while the same observations, with
 * the same linked nights and sites, would go into a new fit.
 */
public final class SavedOrbits {
    /** The file in the report folder. */
    public static final String FILE_NAME = "orbits.json";

    /**
     * One object's last orbit: the fitted orbit, the sample orbits for the 3D view and the recovery ensemble for the
     * uncertainty ellipse (either may be empty, as from Find_Orb), the orbit of this night alone when linked nights
     * took part (else null), the site description shown with it, the number of nights, when it was computed (UTC,
     * ISO-8601) and the {@link #inputs} it was fitted to.
     */
    public record Entry(String id, String inputs, String computedUtc, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples,
                        List<FindOrb.Orbit> recoverySamples, FindOrb.Orbit thisNightAlone, String siteSource, int nights) {
        public Entry {
            samples = samples == null ? List.of() : List.copyOf(samples);
            recoverySamples = recoverySamples == null ? List.of() : List.copyOf(recoverySamples);
        }
    }

    /** One night of observations going into a fit, with the site they were reduced for (null: geocentric). */
    public record NightInput(ObservingSite site, List<MpcObservation> observations) { }

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create();

    private SavedOrbits() { }

    /** The saved orbits by object; empty when there is no file or it cannot be read. */
    public static Map<String, Entry> load(File reportFolder) {
        File file = new File(reportFolder, FILE_NAME);
        var entries = new LinkedHashMap<String, Entry>();
        if (!file.isFile()) return entries;
        try {
            Entry[] read = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), Entry[].class);
            if (read != null) {
                for (Entry entry : read) {
                    if (entry != null && entry.id() != null && entry.inputs() != null && entry.orbit() != null) entries.put(entry.id(), entry);
                }
            }
        } catch (IOException | JsonParseException | IllegalStateException unreadable) {
            return new LinkedHashMap<>();
        }
        return entries;
    }

    /** Saves the entries, replacing the file in one step; removes the file when there are none. */
    public static void save(File reportFolder, Map<String, Entry> entries) throws IOException {
        File file = new File(reportFolder, FILE_NAME);
        if (entries.isEmpty()) {
            Files.deleteIfExists(file.toPath());
            return;
        }
        File partial = new File(reportFolder, FILE_NAME + ".part");
        Files.writeString(partial.toPath(), GSON.toJson(entries.values().toArray(Entry[]::new)), StandardCharsets.UTF_8);
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * A short fingerprint of what a fit is made of: every night's site and the time, position and uncertainty of each
     * observation. The order of the nights does not matter; a changed tick, a newly linked night with observations, a
     * re-measured sub-stack or another site gives another fingerprint.
     */
    public static String inputs(List<NightInput> nights) {
        var lines = new ArrayList<String>();
        var sorted = new ArrayList<>(nights);
        sorted.removeIf(night -> night.observations().isEmpty());
        sorted.sort(Comparator.comparingLong(night -> night.observations().stream().mapToLong(MpcObservation::midpointMillis).min().orElse(0)));
        for (var night : sorted) {
            var site = night.site();
            lines.add(site == null ? "site geocentric" : String.format(Locale.ROOT, "site %.6f %.6f %.1f",
                    site.latitudeDeg(), site.longitudeDeg(), site.altitudeMeters()));
            var observations = new ArrayList<>(night.observations());
            observations.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
            for (var o : observations) {
                lines.add(String.format(Locale.ROOT, "%d %.8f %.8f %.4f %.4f", o.midpointMillis(), o.raDegrees(), o.decDegrees(),
                        o.rmsRaArcsec(), o.rmsDecArcsec()));
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
