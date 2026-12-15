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
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The workspace's own MPC details, {@code mpc_context.json} in its folder: the telescope that took its frames and, by
 * session, the people who took them. They replace the settings' telescope and observers for {@code export}, which are
 * the user's own; the submitter and measurers stay the settings'. For data taken by others, such as archive frames:
 * <pre>
 * { "telescope": { "design": "Reflector", "aperture": 4.0, "detector": "CCD" },
 *   "observers": [ { "sessions": ["2022-08-22_*", "2022-08-24_*"], "names": ["A. Observer"], "program": "2019A-0001" },
 *                  { "sessions": ["*"], "names": ["B. Observer"] } ] }
 * </pre>
 * A session takes the first group whose pattern ({@code *} for any text) matches its name; a session no group matches
 * keeps the settings' observers. A group's {@code program} is shown in evidence packs ({@code evidence}). Every element
 * may be left out.
 */
public final class MpcContextFile {
    /** The file's name in the workspace folder. */
    public static final String NAME = "mpc_context.json";

    /** The telescope, as ADES describes it. */
    public static final class Telescope {
        String design;
        Double aperture;
        String detector;
    }

    /**
     * Session name patterns, the people who took them and, for an evidence pack, the observing program they belong to
     * (optional).
     */
    public static final class Observers {
        public List<String> sessions;
        public List<String> names;
        public String program;
    }

    Telescope telescope;
    /** The ADES mode, CCD or CMO; the settings' when absent. */
    String mode;
    /** A comment for the file; the settings' when absent. */
    String comment;
    List<Observers> observers;

    /**
     * The file in {@code folder} (a workspace folder), or null when it has none.
     *
     * @throws IOException when the file cannot be read or is not a context file, saying why
     */
    public static MpcContextFile read(File folder) throws IOException {
        File file = new File(folder, NAME);
        if (!file.isFile()) return null;
        try {
            MpcContextFile read = new Gson().fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), MpcContextFile.class);
            if (read == null) throw new IOException("empty");
            if (read.observers == null) read.observers = List.of();
            return read;
        } catch (JsonParseException | IOException bad) {
            throw new IOException(file + " is not a readable MPC context file: " + bad.getMessage(), bad);
        }
    }

    /**
     * The file of the workspace that holds {@code start} (a report or prepared folder in it): the nearest folder at or
     * above {@code start} that has one; null when none has.
     */
    public static MpcContextFile find(File start) throws IOException {
        for (File folder = start == null ? null : start.getAbsoluteFile(); folder != null; folder = folder.getParentFile()) {
            if (new File(folder, NAME).isFile()) return read(folder);
        }
        return null;
    }

    /**
     * The context for a session: the settings' context with this file's telescope, mode and comment, and the
     * observers of the session's group.
     */
    public AdesPsv.Context context(AdesPsv.Context settings, String session) {
        Observers group = group(session);
        List<String> people = group == null ? settings.observers()
                : group.names.stream().filter(n -> n != null && !n.isBlank()).map(String::trim).toList();
        Telescope t = telescope == null ? new Telescope() : telescope;
        return new AdesPsv.Context(settings.stationCode(), settings.submitter(), people, settings.measurers(),
                t.design != null ? t.design : settings.telescopeDesign(),
                t.aperture != null ? t.aperture : settings.apertureMeters(),
                t.detector != null ? t.detector : settings.detector(),
                mode != null ? mode : settings.mode(), comment != null ? comment : settings.comment());
    }

    /** The first group with names whose patterns match the session, or null. */
    public Observers group(String session) {
        for (Observers group : observers) {
            if (group == null || group.sessions == null || group.names == null) continue;
            if (group.sessions.stream().anyMatch(pattern -> matches(pattern, session))) return group;
        }
        return null;
    }

    /**
     * Pretty-printed JSON of this context file filtered to {@code sessions}: keeps telescope, mode, comment, and
     * only the observer groups that match at least one session in {@code sessions}. Returns null when nothing remains.
     */
    public String filteredJson(Collection<String> sessions) {
        Set<Observers> matched = new LinkedHashSet<>();
        if (sessions != null) {
            for (String session : sessions) {
                if (session == null || session.isBlank()) continue;
                Observers g = group(session);
                if (g != null) matched.add(g);
            }
        }
        if (telescope == null && mode == null && comment == null && matched.isEmpty()) return null;
        MpcContextFile copy = new MpcContextFile();
        copy.telescope = telescope;
        copy.mode = mode;
        copy.comment = comment;
        copy.observers = matched.isEmpty() ? null : new ArrayList<>(matched);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(copy) + "\n";
    }

    /** Whether a session name matches a pattern in which {@code *} stands for any text. */
    static boolean matches(String pattern, String session) {
        if (pattern == null || session == null) return false;
        var regex = new StringBuilder();
        for (String part : pattern.split("\\*", -1)) {
            if (!regex.isEmpty()) regex.append(".*");
            regex.append(Pattern.quote(part));
        }
        return session.matches(regex.toString());
    }

    /** The sessions' contexts in first-seen order, as blocks: observations grouped by the context of their session. */
    public static List<AdesPsv.Block> blocks(List<AdesPsv.Tracklet> tracklets, Function<MpcObservation, AdesPsv.Context> contextOf) {
        var contexts = new ArrayList<AdesPsv.Context>();
        var parts = new ArrayList<List<AdesPsv.Tracklet>>();
        var firstTimes = new ArrayList<Long>();
        for (AdesPsv.Tracklet t : tracklets) {
            var byContext = new LinkedHashMap<AdesPsv.Context, List<MpcObservation>>();
            for (var o : t.observations()) byContext.computeIfAbsent(contextOf.apply(o), c -> new ArrayList<>()).add(o);
            for (var entry : byContext.entrySet()) {
                int index = contexts.indexOf(entry.getKey());
                if (index < 0) {
                    contexts.add(entry.getKey());
                    parts.add(new ArrayList<>());
                    firstTimes.add(Long.MAX_VALUE);
                    index = contexts.size() - 1;
                }
                parts.get(index).add(new AdesPsv.Tracklet(t.permID(), t.provID(), t.trkSub(), entry.getValue()));
                firstTimes.set(index, Math.min(firstTimes.get(index), entry.getValue().getFirst().midpointMillis()));
            }
        }
        var order = new ArrayList<Integer>();
        for (int i = 0; i < contexts.size(); i++) order.add(i);
        order.sort(Comparator.comparingLong(firstTimes::get));
        var blocks = new ArrayList<AdesPsv.Block>();
        for (int i : order) blocks.add(new AdesPsv.Block(contexts.get(i), parts.get(i)));
        return blocks;
    }
}
