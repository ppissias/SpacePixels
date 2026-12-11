/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.NightLinks;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * The objects awaiting follow-up, added and removed by the user from the Follow-up planner; nothing is added by itself.
 * Kept in one file in the settings folder ({@value #FILE_NAME}). Each entry holds what the planner needs, as it was when
 * the object was added or last opened from its report: its orbit and ensemble, nights, latest observation, site, camera
 * and observations. An entry thus opens the planner without its report.
 */
final class FollowUpList {
    static final String FILE_NAME = "spacepixels_follow_up_list.json";
    private static final Logger LOGGER = Logger.getLogger(FollowUpList.class.getName());
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeSpecialFloatingPointValues().create();

    /** One observation of the fit, for the planner's charts. */
    record Point(long timeMillis, double ra, double dec) { }

    /**
     * One object on the list: its key (report folder and object), its label, the report folder, the object, when it was
     * added and last updated (UTC), and what the planner needs. {@code linksFingerprint} identifies the linked nights the
     * orbit was fitted on (see {@link #linksFingerprint}); null in entries saved before it was kept.
     */
    record Entry(String key, String label, String reportFolder, String objectId, String addedUtc, String updatedUtc,
                 FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, long latestMillis, ObservingSite site,
                 RecoveryPlanner.CameraContext camera, List<Point> observed, boolean faintMover, boolean refitRequired,
                 String linksFingerprint) {
        Entry {
            samples = samples == null ? List.of() : samples;
            observed = observed == null ? List.of() : observed;
        }

        Instant latest() {
            return Instant.ofEpochMilli(latestMillis);
        }

        /** This entry with another links fingerprint. */
        Entry withLinks(String fingerprint) {
            return new Entry(key, label, reportFolder, objectId, addedUtc, updatedUtc, orbit, samples, nights, latestMillis, site,
                    camera, observed, faintMover, refitRequired, fingerprint);
        }
    }

    /**
     * Identifies an object's linked nights as they are now: a hash of the report and object of each night in its group,
     * this one included. Null when the report folder is gone, so that nothing can be compared.
     */
    static String linksFingerprint(File reportFolder, String objectId) {
        if (reportFolder == null || !reportFolder.isDirectory()) return null;
        var refs = new ArrayList<String>();
        refs.add(identity(reportFolder) + "#" + objectId);
        for (var ref : NightLinks.linked(reportFolder, objectId).nights()) refs.add(identity(ref.folder()) + "#" + ref.objectId());
        java.util.Collections.sort(refs);
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\n", refs).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest, 0, 12);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String identity(File folder) {
        try {
            return folder.getCanonicalPath();
        } catch (IOException unresolved) {
            return folder.getAbsolutePath();
        }
    }

    /**
     * Whether the object's links changed after its orbit was saved here, so the orbit no longer describes its nights.
     * Reads the link files; false for older entries and for a report that is gone.
     */
    static boolean linksChanged(Entry entry) {
        if (entry.linksFingerprint() == null) return false;
        String now = linksFingerprint(new File(entry.reportFolder()), entry.objectId());
        return now != null && !now.equals(entry.linksFingerprint());
    }

    /** Whether two orbits are the same fit: the same epoch and elements. */
    static boolean sameOrbit(FindOrb.Orbit one, FindOrb.Orbit other) {
        if (one == null || other == null) return one == other;
        return Double.compare(one.epochJd(), other.epochJd()) == 0 && Double.compare(one.a(), other.a()) == 0
                && Double.compare(one.e(), other.e()) == 0 && Double.compare(one.i(), other.i()) == 0
                && Double.compare(one.ascendingNode(), other.ascendingNode()) == 0
                && Double.compare(one.argumentOfPerihelion(), other.argumentOfPerihelion()) == 0
                && Double.compare(one.meanAnomaly(), other.meanAnomaly()) == 0;
    }

    /**
     * Where the planner puts its object on the list: the list, the report folder, the object and its label on the list;
     * {@code fromReport} when the planner was opened from the report, so that an entry already listed takes the
     * report's newer fit.
     */
    record Listing(FollowUpList list, File reportFolder, String objectId, String label, boolean fromReport) {
        String key() {
            return FollowUpList.key(reportFolder, objectId);
        }
    }

    private final File file;

    FollowUpList(File file) {
        this.file = file;
    }

    /** The list in the settings folder. */
    static FollowUpList standard() {
        return new FollowUpList(new File(System.getProperty("user.home", ""), FILE_NAME));
    }

    File file() {
        return file;
    }

    /** The entry key of an object in a report. */
    static String key(File reportFolder, String objectId) {
        return reportFolder.getAbsolutePath() + "#" + objectId;
    }

    /** The entries, in the order added; empty when there is no file or it cannot be read. */
    synchronized List<Entry> entries() {
        if (!file.isFile()) return List.of();
        try {
            List<Entry> read = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), new TypeToken<List<Entry>>() { }.getType());
            return read == null ? List.of() : read.stream().filter(e -> e != null && e.key() != null && e.orbit() != null).toList();
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.warning("The follow-up list cannot be read: " + unreadable.getMessage());
            return List.of();
        }
    }

    synchronized boolean contains(String key) {
        return entries().stream().anyMatch(e -> e.key().equals(key));
    }

    /**
     * Adds an entry, or replaces the one with its key (keeping when it was added). A new entry without a links
     * fingerprint takes the current one; a replacement without one keeps the old entry's.
     */
    synchronized void put(Entry entry) throws IOException {
        var list = new ArrayList<>(entries());
        int at = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(entry.key())) at = i;
        if (at < 0) {
            list.add(entry.linksFingerprint() != null ? entry
                    : entry.withLinks(linksFingerprint(new File(entry.reportFolder()), entry.objectId())));
        } else {
            Entry old = list.get(at);
            list.set(at, new Entry(entry.key(), entry.label(), entry.reportFolder(), entry.objectId(), old.addedUtc(), entry.updatedUtc(),
                    entry.orbit(), entry.samples(), entry.nights(), entry.latestMillis(), entry.site(), entry.camera(), entry.observed(),
                    entry.faintMover(), entry.refitRequired(),
                    entry.linksFingerprint() != null ? entry.linksFingerprint() : old.linksFingerprint()));
        }
        save(list);
    }

    /**
     * Replaces an entry already on the list with a fit from its report, fitted on the object's current links; does
     * nothing for an object that is not on it.
     */
    synchronized void update(Entry entry) throws IOException {
        if (contains(entry.key())) put(entry.withLinks(linksFingerprint(new File(entry.reportFolder()), entry.objectId())));
    }

    /**
     * Saves a planner's site and camera for an entry already on the list, only while the entry still holds the orbit
     * the planner shows ({@code planned}) and needs no refit: a planner opened before the orbit changed must not write
     * its old orbit back. Keeps the entry's links fingerprint. Whether it was saved.
     */
    synchronized boolean updateSetup(Entry entry, FindOrb.Orbit planned) throws IOException {
        var stored = entries().stream().filter(e -> e.key().equals(entry.key())).findFirst().orElse(null);
        if (stored == null || stored.refitRequired() || !sameOrbit(stored.orbit(), planned) || linksChanged(stored)) return false;
        put(entry.withLinks(stored.linksFingerprint()));
        return true;
    }

    /** Keeps the object listed but withholds its forecast until a fit using its current links is available. */
    synchronized void requireRefit(String key) throws IOException {
        var entry = entries().stream().filter(e -> e.key().equals(key)).findFirst().orElse(null);
        if (entry == null || entry.refitRequired()) return;
        put(new Entry(entry.key(), entry.label(), entry.reportFolder(), entry.objectId(), entry.addedUtc(), Instant.now().toString(),
                entry.orbit(), entry.samples(), entry.nights(), entry.latestMillis(), entry.site(), entry.camera(), entry.observed(),
                entry.faintMover(), true, entry.linksFingerprint()));
    }

    /** Updates an existing entry with the new fit while retaining that observer's planning site and camera. */
    synchronized void updateFit(File report, String object, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights,
                                Instant latest, List<FollowUpSkyViews.Observed> observations) throws IOException {
        String key = key(report, object);
        var current = entries().stream().filter(e -> e.key().equals(key)).findFirst().orElse(null);
        if (current == null) return;
        var listing = new Listing(this, report, object, current.label(), true);
        put(entry(listing, orbit, samples, nights, latest, current.site(), current.camera(), observations, current.faintMover(), Instant.now())
                .withLinks(linksFingerprint(report, object)));
    }

    synchronized void remove(String key) throws IOException {
        var list = new ArrayList<>(entries());
        if (list.removeIf(e -> e.key().equals(key))) save(list);
    }

    private void save(List<Entry> list) throws IOException {
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) Files.createDirectories(parent.toPath());
        File temporary = new File(parent, file.getName() + ".tmp");
        Files.writeString(temporary.toPath(), GSON.toJson(list), StandardCharsets.UTF_8);
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** The entry for what the planner shows, its orbit's residuals left out (the ensemble's too). */
    static Entry entry(Listing listing, FollowUpPlanner.Inputs inputs, Instant now) {
        return entry(listing, inputs.orbit(), inputs.samples(), inputs.nights(), inputs.latest(),
                inputs.site(), inputs.camera(), inputs.observed(), inputs.faintMover(), now);
    }

    /** Builds a follow-up list entry from explicit active planner state (including custom site/camera or refitted orbit). */
    static Entry entry(Listing listing, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, Instant latest,
                       ObservingSite site, RecoveryPlanner.CameraContext camera, List<FollowUpSkyViews.Observed> observedList,
                       boolean faintMover, Instant now) {
        List<Point> observed = observedList == null ? List.of()
                : observedList.stream().map(o -> new Point(o.time().toEpochMilli(), o.ra(), o.dec())).toList();
        List<FindOrb.Orbit> compactSamples = samples == null ? List.of()
                : samples.stream().map(FollowUpList::withoutResiduals).toList();
        return new Entry(listing.key(), listing.label(), listing.reportFolder().getAbsolutePath(), listing.objectId(),
                now.toString(), now.toString(), orbit, compactSamples, nights,
                latest.toEpochMilli(), site, camera, observed, faintMover, false, null);
    }

    private static FindOrb.Orbit withoutResiduals(FindOrb.Orbit o) {
        return new FindOrb.Orbit(o.epochIso(), o.epochJd(), o.a(), o.aSigma(), o.e(), o.eSigma(), o.i(), o.iSigma(), o.ascendingNode(),
                o.nodeSigma(), o.argumentOfPerihelion(), o.perihelionSigma(), o.meanAnomaly(), o.meanAnomalySigma(), o.q(), o.qSigma(),
                o.absoluteMagnitude(), o.rmsArcsec(), o.residualCount(), o.neoProbability(), o.earthMoid(), o.uncertainty(), List.of(),
                o.version(), o.perihelionJd());
    }

    /**
     * The planner's inputs for an entry, opened from the list: no report window behind it, so no 3D orbit, saved plan,
     * MPC tracklet matches or keeping a recovery; Gaia stars from {@code stars}.
     */
    FollowUpPlanner.Inputs inputs(Entry e, FollowUpPlanner.StarFetcher stars,
                                  java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config) {
        return inputs(e, stars, config, SessionSearchPanel::savedProfileCloudSpread);
    }

    /** As {@link #inputs(Entry, FollowUpPlanner.StarFetcher, java.util.function.Supplier)}, with an explicit {@code faintMoverCloudSpread} supplier. */
    FollowUpPlanner.Inputs inputs(Entry e, FollowUpPlanner.StarFetcher stars,
                                  java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
                                  java.util.function.DoubleSupplier cloudSpread) {
        List<FollowUpSkyViews.Observed> observed = e.observed().stream()
                .map(p -> new FollowUpSkyViews.Observed(Instant.ofEpochMilli(p.timeMillis()), p.ra(), p.dec())).toList();
        return new FollowUpPlanner.Inputs(e.label(), e.orbit(), e.samples(), e.nights(), e.latest(), e.site(), e.camera(), observed, null, null, null, null,
                stars, e.faintMover(), null, new Listing(this, new File(e.reportFolder()), e.objectId(), e.label(), false), config, cloudSpread);
    }
}
