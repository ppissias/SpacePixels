/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.mpc;

import eu.startales.spacepixels.fits.ObservingSite;

import java.io.File;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How the nights of one object go into an MPC file: the one rule the Asteroids &amp; Comets window and the command line's
 * {@code export} share. A designation from the MPC names the object on every night, and each night is then sent on its
 * own; an object identified on one of its nights is reported by that identification; an unidentified object's nights
 * that were not marked submitted go into one tracklet under the earliest night's tracklet ID, because the MPC gives
 * the nights of one object one temporary designation only within one submission.
 */
public final class LinkedExport {
    /** The UTC date of a night, by the start of its first exposure. */
    public static final DateTimeFormatter NIGHT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US).withZone(ZoneOffset.UTC);

    private LinkedExport() { }

    /**
     * One night of an object: the night, the object there, its measured positions as observations, those chosen for
     * the file, and what the user recorded about it and the MPC on that night (null when nothing).
     */
    public record Night(NightLinks.Night night, ReportedObjects.ReportedObject object, List<MpcObservation> observations,
                        List<MpcObservation> chosen, MpcRecords.Entry record) {
        /** Whether that night's observations were marked submitted. */
        public boolean submitted() {
            return record != null && record.submittedUtc != null;
        }

        /** Why this night cannot be exported (a recovery that does not meet the export rule, {@link RecoveryReport}), or null. */
        public String exportBlock() {
            return RecoveryReport.exportBlock(night.report().folder());
        }

        /** Whether this night goes into a file with others: not marked submitted, and exportable. */
        public boolean sendable() {
            return !submitted() && exportBlock() == null;
        }

        /** The night's UTC date, as the start of its first exposure gives it. */
        public String name() {
            return NIGHT.format(Instant.ofEpochMilli(start()));
        }

        long start() {
            return night.report().sessionStartMillis();
        }

        /** The object's own tracklet, named by its identification on this night alone. */
        AdesPsv.Tracklet own(ReportedObjects.ReportedObject named, List<MpcObservation> observations) {
            return MpcExport.tracklet(named, observations, start(), Math.max(0, night.report().objects().indexOf(object)));
        }
    }

    /** A tracklet for the file, or null when the designation recorded cannot name one; with notes and problems. */
    public record Tracklet(AdesPsv.Tracklet tracklet, List<String> notes, List<String> problems) { }

    /**
     * The designation the MPC gave the object, as the user entered it on {@code own} night or, else, on another night
     * (the earliest that has one); null when there is none.
     */
    public static String designation(Night own, List<Night> others) {
        if (own.record() != null && MpcRecords.tidy(own.record().designation) != null) return MpcRecords.tidy(own.record().designation);
        for (var other : others) {
            if (other.record() != null && MpcRecords.tidy(other.record().designation) != null) return MpcRecords.tidy(other.record().designation);
        }
        return null;
    }

    /**
     * The object whose identification names this one in the file: itself when it is Known by one name, else another
     * night's object that is, so an object identified on one night is reported by its designation on all.
     */
    public static ReportedObjects.ReportedObject named(ReportedObjects.ReportedObject object, List<Night> others) {
        if (known(object)) return object;
        for (var other : others) if (known(other.object())) return other.object();
        return object;
    }

    private static boolean known(ReportedObjects.ReportedObject object) {
        return ReportedObjects.KNOWN.equals(object.status()) && object.names().size() == 1;
    }

    /**
     * Whether the object goes to the MPC as a new one: Known on none of its nights, and without a designation from the
     * MPC. Its nights should then have been checked against the known objects and the Isolated Tracklet File.
     */
    public static boolean goesAsNew(Night own, List<Night> others) {
        return designation(own, others) == null && !ReportedObjects.KNOWN.equals(own.object().status())
                && others.stream().noneMatch(n -> ReportedObjects.KNOWN.equals(n.object().status()));
    }

    /**
     * What an export should say about the checks of a night of an object that goes to the MPC as a new one
     * ({@link #goesAsNew}), for the window and the command line: a detected night that Identify all or the ITF check has
     * not covered ({@link IdentificationChecks#problems}), or a night found along the orbit without an ITF check
     * ({@link ItfPlaceCheck#exportWarning}; without a known-object check it is not exported at all). {@code label}
     * names the night's object; {@code read} keeps the reports' checks read so far.
     */
    public static List<String> checkWarnings(String label, Night night, Map<File, IdentificationChecks.Checks> read) {
        File folder = night.night().report().folder();
        if (!folder.getName().startsWith(RecoveryReport.PREFIX)) {
            return IdentificationChecks.problems(read.computeIfAbsent(folder, IdentificationChecks::load), label, night.object().id());
        }
        RecoveryReport.Info recovery = RecoveryReport.load(folder);
        String warning = recovery == null ? null : ItfPlaceCheck.exportWarning(label, recovery.itf());
        return warning == null ? List.of() : List.of(warning);
    }

    /** Why the other nights cannot share one observatory code with {@code site}; null when they can. */
    public static String siteProblem(String label, ObservingSite site, List<Night> others) {
        for (var other : others) {
            if (!NightLinks.sameSite(site, other.night().site())) {
                return label + ": " + other.name() + " was observed from another site (" + other.night().site().describe()
                        + "). One file and one orbit fit here use one observatory code.";
            }
        }
        return null;
    }

    /** Whether the object goes into the file under a tracklet ID: no designation from the MPC and no identification. */
    private static boolean unidentified(Night own, List<Night> others) {
        if (designation(own, others) != null) return false;
        var tracklet = own.own(named(own.object(), others), List.of());
        return tracklet.permID() == null && tracklet.provID() == null;
    }

    /**
     * The tracklet ID an unidentified object is exported under: the earliest unsubmitted night's, or {@code own}
     * night's alone when the other nights are left out; null when a designation or an identification names it.
     */
    public static String trkSub(Night own, List<Night> others, boolean thisNightOnly) {
        if (!unidentified(own, others)) return null;
        String trkSub = own.own(own.object(), List.of()).trkSub();
        long first = own.start();
        if (!thisNightOnly) {
            for (var other : others) {
                if (!other.sendable()) continue;
                if (other.start() > 0 && other.start() < first) {
                    first = other.start();
                    trkSub = other.night().trkSub(other.object());
                }
            }
        }
        return trkSub;
    }

    /** A sub-stack left out of the file: its time, its signal-to-noise (null: none measured) and why. */
    public record WeakSubStack(long midpointMillis, Double snr, String reason) { }

    /**
     * A night's chosen observations without its weak sub-stacks ({@code kept}), those left out, and whether the night
     * has any weak sub-stack at all, chosen or not.
     */
    public record Clear(List<MpcObservation> kept, List<WeakSubStack> leftOut, boolean anyWeak) { }

    /**
     * The observations chosen on a night without the faint mover's sub-stacks that do not show it clearly (signal-to-noise
     * below {@code SubStackAstrometry.CLEAR_SNR}, or none measured; {@link SavedMeasurements.SavedSubStack#weakness}):
     * the MPC asks not to report marginal detections, so they stay out of the file, ticked or not.
     */
    public static Clear clearOnly(List<MpcObservation> chosen, List<SavedMeasurements.SavedSubStack> subStacks) {
        Map<Long, String> weak = SavedMeasurements.weakSubStacks(subStacks);
        if (weak.isEmpty()) return new Clear(chosen, List.of(), false);
        List<MpcObservation> kept = new ArrayList<>();
        List<WeakSubStack> leftOut = new ArrayList<>();
        for (MpcObservation observation : chosen) {
            String why = weak.get(observation.midpointMillis());
            if (why == null) {
                kept.add(observation);
                continue;
            }
            Double snr = subStacks.stream().filter(sub -> sub != null && sub.observation != null
                    && sub.observation.midpointMillis == observation.midpointMillis()).map(sub -> sub.snr).findFirst().orElse(null);
            leftOut.add(new WeakSubStack(observation.midpointMillis(), snr, why));
        }
        return new Clear(kept, leftOut, true);
    }

    /** A night's positions that may be reported: its observations without its weak sub-stacks. */
    public static List<MpcObservation> reportable(List<MpcObservation> observations, List<SavedMeasurements.SavedSubStack> subStacks) {
        Map<Long, String> weak = SavedMeasurements.weakSubStacks(subStacks);
        return observations.stream().filter(x -> !weak.containsKey(x.midpointMillis())).toList();
    }

    /** The note for a sub-stack left out of the file; {@code label} names the object's night. */
    public static String leftOutNote(String label, WeakSubStack weak) {
        return label + ": the sub-stack at " + Instant.ofEpochMilli(weak.midpointMillis()) + " is left out: " + weak.reason()
                + ". The MPC asks not to report marginal detections.";
    }

    /** The problem when none of the sub-stacks chosen on a night is clear; {@code label} names the object's night. */
    public static String noneClearProblem(String label) {
        return label + ": none of the sub-stacks chosen for the file is clear, so it has no position to report. Leave this night out.";
    }

    /** How many of the other nights go into the file with {@code own} night. */
    public static int includedNights(Night own, List<Night> others, boolean thisNightOnly) {
        if (others.isEmpty() || thisNightOnly || !unidentified(own, others)) return 0;
        return (int) others.stream().filter(Night::sendable).count();
    }

    /**
     * The tracklet of the object as exported from {@code own} night, with the observations chosen there: named by a
     * designation from the MPC or an identification (this night only), else with the other nights not marked
     * submitted, unless {@code thisNightOnly}, in one tracklet under the earliest night's tracklet ID.
     * {@code label} names the object in notes and problems.
     */
    public static Tracklet tracklet(String label, Night own, List<MpcObservation> chosen, List<Night> others, boolean thisNightOnly) {
        return tracklet(label, own, chosen, others, thisNightOnly, List.of());
    }

    /**
     * As {@link #tracklet(String, Night, List, List, boolean)}, with further measured observations of an unidentified
     * object on nights without a report ({@code extra}) in its one tracklet, unless {@code thisNightOnly}.
     */
    static Tracklet tracklet(String label, Night own, List<MpcObservation> chosen, List<Night> others, boolean thisNightOnly,
                             List<MpcObservation> extra) {
        var notes = new ArrayList<String>();
        var problems = new ArrayList<String>();
        String ownBlock = own.exportBlock();
        if (ownBlock != null) {
            problems.add(label + ": " + ownBlock + ".");
            return new Tracklet(null, notes, problems);
        }
        if (own.submitted()) {
            notes.add(label + " of this night was marked submitted on " + own.record().submittedUtc + ": sending it again duplicates it.");
        }
        String designation = designation(own, others);
        if (designation != null) {
            var designated = MpcRecords.tracklet(designation, chosen);
            if (designated == null) {
                problems.add(label + ": " + MpcRecords.problem(designation));
                return new Tracklet(null, notes, problems);
            }
            notes.add(label + " is reported as " + designation + ", its designation from the MPC"
                    + (others.isEmpty() ? "." : " (" + omittedNightsPhrase(others.size()) + ")."));
            return new Tracklet(designated, notes, problems);
        }
        var named = named(own.object(), others);
        if (named != own.object()) {
            notes.add(label + " is reported as " + named.names().getFirst() + ", the identification of its linked night"
                    + (others.isEmpty() ? "." : " (" + omittedNightsPhrase(others.size()) + ")."));
        }
        var tracklet = own.own(named, chosen);
        var unsent = others.stream().filter(Night::sendable).toList();
        for (var other : others) {
            String block = other.submitted() ? null : other.exportBlock();
            if (block != null) notes.add(label + ": " + other.name() + " is left out: " + block + ".");
        }
        boolean unidentified = tracklet.permID() == null && tracklet.provID() == null;
        if (!unidentified && named == own.object() && !others.isEmpty()) {
            String name = tracklet.permID() != null ? tracklet.permID() : tracklet.provID();
            notes.add(label + " is reported as " + name + " (" + omittedNightsPhrase(others.size()) + ").");
        }
        if (unidentified && !others.isEmpty() && thisNightOnly) notes.add(label + ": " + omittedNightsPhrase(others.size()) + ".");
        for (var other : others) {
            if (unidentified && other.submitted() && !thisNightOnly) {
                notes.add(label + ": " + other.name() + " was marked submitted on " + other.record().submittedUtc
                        + " and is left out; the MPC links separately sent nights itself.");
            }
        }
        if (unidentified && (!unsent.isEmpty() || !extra.isEmpty()) && !thisNightOnly) {
            var all = new ArrayList<>(chosen);
            all.addAll(extra);
            for (var other : unsent) {
                all.addAll(other.chosen());
                if (other.night().lacksMeasurements(other.object())) {
                    problems.add(label + ": the report of " + other.name() + " has no detection sizes and signal-to-noise. "
                            + "Detect that night again to export the nights together.");
                }
                if (other.observations().isEmpty()) problems.add(label + ": " + other.name() + " has no measured positions of " + other.object().id() + ".");
            }
            String site = siteProblem(label, own.night().site(), others);
            if (site != null) problems.add(site);
            all.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
            String trkSub = trkSub(own, others, false);
            tracklet = new AdesPsv.Tracklet(null, null, trkSub, all);
            int nights = nights(all, own.night().site());
            int reports = unsent.size() + 1;
            if (nights > 1 || reports > 1) {
                notes.add(label + ": " + (nights == 1 ? "one night" : nights + " nights")
                        + (reports > nights ? " (" + reports + " reports)" : "") + " in one tracklet, " + trkSub
                        + ". The MPC gives the nights of one unidentified object one designation only within one submission.");
            }
        }
        return new Tracklet(tracklet, notes, problems);
    }

    /**
     * The tracklets of one object seen on all the given nights, as the command line exports them together, each night
     * labelled: an unidentified object's nights in one tracklet as {@link #tracklet} puts them, from the earliest night
     * not marked submitted; a designated or identified object's nights each in its own tracklet under that name.
     */
    public static List<Tracklet> object(List<String> labels, List<Night> nights) {
        return object(labels, nights, List.of());
    }

    /**
     * As {@link #object(List, List)}, with further measured observations of the object on nights without a report
     * ({@code extra}, for example places recovered along its orbit): in the one tracklet of an unidentified object, or
     * in a tracklet of their own under its designation or identification.
     */
    public static List<Tracklet> object(List<String> labels, List<Night> nights, List<MpcObservation> extra) {
        if (labels.size() != nights.size() || nights.isEmpty()) throw new IllegalArgumentException("One label per night.");
        var order = new ArrayList<Integer>();
        for (int i = 0; i < nights.size(); i++) order.add(i);
        order.sort(Comparator.comparingLong(i -> nights.get(i).start()));
        int ownIndex = order.stream().filter(i -> nights.get(i).sendable()).findFirst()
                .orElse(order.stream().filter(i -> !nights.get(i).submitted()).findFirst().orElse(order.getFirst()));
        Night own = nights.get(ownIndex);
        var others = new ArrayList<Night>();
        for (int i : order) if (i != ownIndex) others.add(nights.get(i));
        String all = String.join(", ", labels);
        if (unidentified(own, others)) return List.of(tracklet(labels.get(ownIndex), own, own.chosen(), others, false, extra));

        var result = new ArrayList<Tracklet>();
        String designation = designation(own, others);
        var named = named(own.object(), others);
        String site = siteProblem(all, own.night().site(), others);
        for (int i : order) {
            Night night = nights.get(i);
            var notes = new ArrayList<String>();
            var problems = new ArrayList<String>();
            if (night.submitted()) {
                notes.add(labels.get(i) + " was marked submitted on " + night.record().submittedUtc + ": sending it again duplicates it.");
            }
            String block = night.exportBlock();
            if (block != null) {
                notes.add(labels.get(i) + " is left out: " + block + ".");
                result.add(new Tracklet(null, notes, problems));
                continue;
            }
            if (i == ownIndex && site != null) problems.add(site);
            AdesPsv.Tracklet tracklet;
            if (designation != null) {
                tracklet = MpcRecords.tracklet(designation, night.chosen());
                if (tracklet == null) problems.add(labels.get(i) + ": " + MpcRecords.problem(designation));
                else if (i == ownIndex) notes.add(all + " are reported as " + designation + ", its designation from the MPC, each night on its own.");
            } else {
                tracklet = night.own(named, night.chosen());
                if (i == ownIndex) {
                    String name = tracklet.permID() != null ? tracklet.permID() : tracklet.provID();
                    notes.add(all + " are reported as " + name + ", its identification, each night on its own.");
                }
            }
            result.add(new Tracklet(tracklet, notes, problems));
        }
        if (!extra.isEmpty()) {
            var sorted = new ArrayList<>(extra);
            sorted.sort(Comparator.comparingLong(MpcObservation::midpointMillis));
            var tracklet = designation != null ? MpcRecords.tracklet(designation, sorted) : own.own(named, sorted);
            result.add(new Tracklet(tracklet, List.of(), List.of()));
        }
        return result;
    }

    /**
     * How many observing nights these observations span at this site: nights are told apart at local noon (by the
     * site's longitude; Greenwich without a site), so the r and i visits of one night count once.
     */
    static int nights(List<MpcObservation> observations, ObservingSite site) {
        double longitude = site == null || Double.isNaN(site.longitudeDeg()) ? 0 : site.longitudeDeg();
        return (int) observations.stream()
                .mapToLong(o -> (long) Math.floor(o.midpointMillis() / 86_400_000.0 + longitude / 360 - 0.5))
                .distinct().count();
    }

    /** The note that the other nights are not in this file. */
    public static String omittedNightsPhrase(int linkedCount) {
        return linkedCount == 1
                ? "this night only; 1 linked night is not in this file"
                : "this night only; " + linkedCount + " linked nights are not in this file";
    }
}
