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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/**
 * Which of a report's objects were checked against the known objects, kept beside the report as {@value #FILE_NAME}:
 * when Identify all (window or {@code identify}) asked JPL and SkyBoT about them without a magnitude limit, and when the
 * MPC Isolated Tracklet File check ({@code itf} or the window's) looked for them among the tracklets others reported.
 * Neither check leaves another trace when it changes nothing, so an export can only tell from this record whether an
 * unidentified object was checked before it is sent as a new one. Nothing is skipped because of it.
 */
public final class IdentificationChecks {
    public static final String FILE_NAME = "identification_checks.json";

    /** The two checks. */
    public enum Kind { IDENTIFY, ITF }

    /** One check: when it last ran, from where, every object it has covered, and what it could not do last time. */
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

    /** The record: each check, or null when it never ran. */
    public static final class Checks {
        public Check identify;
        public Check itf;

        /** That check, or null when it never ran. */
        public Check get(Kind kind) {
            return kind == Kind.IDENTIFY ? identify : itf;
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private IdentificationChecks() { }

    /** The record beside the report; empty when there is none or it cannot be read. */
    public static Checks load(File reportFolder) {
        File file = reportFolder == null ? null : new File(reportFolder, FILE_NAME);
        if (file == null || !file.isFile()) return new Checks();
        try {
            Checks read = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), Checks.class);
            return read == null ? new Checks() : read;
        } catch (IOException | JsonParseException unreadable) {
            return new Checks();
        }
    }

    /**
     * Records that a check ran now over {@code objects}: they join the objects it covered before, the time and the
     * problems are this run's.
     */
    public static void record(File reportFolder, Kind kind, String by, Collection<String> objects, List<String> problems)
            throws IOException {
        if (reportFolder == null || !reportFolder.isDirectory()) return;
        Checks checks = load(reportFolder);
        Check previous = checks.get(kind);
        var covered = new TreeSet<String>(previous == null || previous.objects == null ? List.of() : previous.objects);
        covered.addAll(objects);
        Check check = new Check();
        check.atUtc = Instant.now().toString();
        check.by = by;
        check.objects = new ArrayList<>(covered);
        check.problems = problems == null || problems.isEmpty() ? null : List.copyOf(problems);
        if (kind == Kind.IDENTIFY) checks.identify = check; else checks.itf = check;
        File file = new File(reportFolder, FILE_NAME);
        File partial = new File(reportFolder, FILE_NAME + ".part");
        Files.writeString(partial.toPath(), GSON.toJson(checks), StandardCharsets.UTF_8);
        try {
            Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException fallback) {
            Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * What an export should say about an object that goes to the MPC as a new one (not Known, no designation from the
     * MPC): the checks that have not covered it, and the problems of the last Identify all; empty when both covered it.
     * {@code label} names the object.
     */
    public static List<String> problems(File reportFolder, String label, String id) {
        Checks checks = load(reportFolder);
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
}
