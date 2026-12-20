package eu.startales.spacepixels.tools.cli;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.config.ObservingSites;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.solarsystem.SolarSystemClient;
import eu.startales.spacepixels.util.StagedFile;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The root folder of a batch search and its settings, saved there as {@value #FILE_NAME}: the observing site, the
 * detection profile and the smallest session to detect on. Each subfolder holding images is one session of
 * calibrated frames (see {@link WorkspaceSession}). The user's application settings are read, never written.
 */
public final class Workspace {
    /** The workspace file in the root folder. */
    public static final String FILE_NAME = "spacepixels_workspace.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** The saved form; the root is where the file is. */
    static final class Settings {
        int version = 1;
        String observatoryCode = "";
        String latitude = "";
        String longitude = "";
        String altitude = "";
        /** A detection profile file; empty uses the user's saved profile. */
        String profile = "";
        /** Sessions with fewer frames are not detected on (Auto-Tune needs frames left after quality control). */
        int minimumFrames = 6;
        /** Session folder names left out. */
        List<String> exclude = new ArrayList<>();
    }

    private final File root;
    private final Settings settings;

    private Workspace(File root, Settings settings) {
        this.root = root;
        this.settings = settings;
    }

    /** The root folder. */
    public File root() { return root; }

    /** The saved settings (read-only use outside this package). */
    Settings settings() { return settings; }

    /** Resolves an observatory code's coordinates to a station with a place on the sky, or null when unavailable. */
    @FunctionalInterface
    interface StationLookup {
        /** The station for an IAU code, or null when the code is unknown or cannot be resolved now. */
        SolarSystemClient.Station lookup(String code);
    }

    /** JPL Horizons station lookup; an unknown or unreachable code resolves to null. */
    static SolarSystemClient.Station lookUpStation(String code) {
        try {
            return new SolarSystemClient().station(code);
        } catch (IOException | InterruptedException unavailable) {
            if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
            return null;
        }
    }

    /**
     * Creates the workspace file in {@code root}, with the site of the application settings unless given, and
     * returns it; an existing workspace keeps the settings not given. When an observatory code is given without
     * coordinates of its own (a new workspace for another observatory, or a changed code), the code's place is looked
     * up from JPL Horizons, or from a saved site with that same code when offline; another site's coordinates are
     * never copied and the user's application settings are never changed.
     */
    static Workspace create(File root, String code, String latitude, String longitude, String altitude, String profile,
                            Integer minimumFrames) throws IOException {
        return create(root, code, latitude, longitude, altitude, profile, minimumFrames, Workspace::lookUpStation);
    }

    /** As {@link #create(File, String, String, String, String, String, Integer)}, with {@code stationLookup} for the code's place. */
    static Workspace create(File root, String code, String latitude, String longitude, String altitude, String profile,
                            Integer minimumFrames, StationLookup stationLookup) throws IOException {
        if (!root.isDirectory()) throw new CliException(CliException.INVALID_INPUT, "Not a folder: " + root);
        File file = new File(root, FILE_NAME);
        boolean fresh = !file.isFile();
        Settings s = fresh ? new Settings() : read(file);
        AppConfig app = ApplicationSettings.loadDefault().getConfig();
        String ownCode = app.observatoryCode == null ? "" : app.observatoryCode.trim();
        String previousCode = fresh || s.observatoryCode == null ? "" : s.observatoryCode.trim();
        if (fresh) {
            s.observatoryCode = app.observatoryCode;
            s.latitude = app.siteLat;
            s.longitude = app.siteLong;
            s.altitude = app.siteAltitude;
        }
        if (code != null) s.observatoryCode = code;
        boolean codeGiven = code != null && !code.trim().isEmpty();
        if (codeGiven && !code.trim().equalsIgnoreCase(fresh ? ownCode : previousCode)) {
            // The user's own site coordinates belong to the user's own code only: start without them and resolve
            // the given code's own place, unless coordinates were given explicitly.
            s.latitude = "";
            s.longitude = "";
            s.altitude = "";
            if (blank(latitude) || blank(longitude)) {
                SolarSystemClient.Station station = stationLookup == null ? null : stationLookup.lookup(code.trim());
                if (station != null) {
                    if (blank(latitude)) s.latitude = number(station.latitudeDeg());
                    if (blank(longitude)) s.longitude = number(station.longitudeDeg());
                    if (blank(altitude)) s.altitude = number(station.altitudeMeters());
                } else {
                    ObservingSites.Site saved = savedSite(app, code.trim());
                    if (saved != null) {
                        if (blank(latitude)) s.latitude = saved.siteLat == null ? "" : saved.siteLat.trim();
                        if (blank(longitude)) s.longitude = saved.siteLong == null ? "" : saved.siteLong.trim();
                        if (blank(altitude)) s.altitude = saved.siteAltitude == null ? "" : saved.siteAltitude.trim();
                    }
                }
            }
        }
        if (latitude != null) s.latitude = latitude;
        if (longitude != null) s.longitude = longitude;
        if (altitude != null) s.altitude = altitude;
        if (profile != null) s.profile = new File(profile).getAbsolutePath();
        if (minimumFrames != null) s.minimumFrames = minimumFrames;
        Workspace workspace = new Workspace(root.getAbsoluteFile(), s);
        workspace.save();
        return workspace;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** A decimal coordinate as stored in the workspace file, rounded to 8 decimals and without exponent notation. */
    private static String number(double value) {
        return Double.isFinite(value) ? java.math.BigDecimal.valueOf(value)
                .setScale(8, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : "";
    }

    /** A saved observing site of the application settings with the given observatory code, or null. */
    private static ObservingSites.Site savedSite(AppConfig app, String code) {
        if (app.observingSites == null) return null;
        for (ObservingSites.Site site : app.observingSites) {
            if (site != null && site.observatoryCode != null && code.equalsIgnoreCase(site.observatoryCode.trim())) return site;
        }
        return null;
    }

    /** The workspace whose file is in {@code start} or one of its parents. */
    static Workspace find(File start) throws IOException {
        for (File folder = start.getAbsoluteFile(); folder != null; folder = folder.getParentFile()) {
            File file = new File(folder, FILE_NAME);
            if (file.isFile()) return new Workspace(folder, read(file));
        }
        throw new CliException(CliException.NEEDS_OPTION, "No workspace here. Run 'init <folder>' first, or give --workspace <folder>.");
    }

    /** The workspace whose file is in {@code start} or one of its parents, or null when there is none or it is unreadable. */
    static Workspace near(File start) {
        try {
            return find(start);
        } catch (CliException | IOException none) {
            return null;
        }
    }

    private static Settings read(File file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            Settings s = GSON.fromJson(reader, Settings.class);
            if (s == null || s.version > 1) throw new CliException(CliException.INVALID_INPUT, "Unreadable workspace file " + file);
            if (s.exclude == null) s.exclude = new ArrayList<>();
            return s;
        } catch (JsonParseException bad) {
            throw new CliException(CliException.INVALID_INPUT, "Unreadable workspace file " + file + ": " + bad.getMessage());
        }
    }

    /** Writes the workspace file, replacing it only once complete. */
    void save() throws IOException {
        try (StagedFile staged = new StagedFile(new File(root, FILE_NAME))) {
            try (Writer writer = staged.newWriter()) { GSON.toJson(settings, writer); }
            staged.publish();
        }
    }

    /** The application settings with the workspace's site; a copy, never saved. */
    AppConfig config() {
        AppConfig config = ApplicationSettings.loadDefault().getConfig().copy();
        config.observatoryCode = settings.observatoryCode;
        config.siteLat = settings.latitude;
        config.siteLong = settings.longitude;
        config.siteAltitude = settings.altitude;
        return config;
    }

    /** The detection profile's file: the workspace's, else the user's saved profile. */
    File profileFile() {
        return settings.profile == null || settings.profile.isBlank()
                ? new File(System.getProperty("user.home"), SpacePixelsDetectionProfileIO.DEFAULT_FILENAME)
                : new File(settings.profile);
    }

    /** The detection profile: the workspace's file, else the user's saved profile. */
    SpacePixelsDetectionProfile profile() throws IOException {
        File file = profileFile();
        if (!file.isFile()) throw new CliException(CliException.NEEDS_OPTION,
                "No detection profile at " + file + ". Give one with 'init <folder> --profile <file>'.");
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return SpacePixelsDetectionProfileIO.load(reader);
        }
    }

    /** Whether the workspace root itself holds a single session's images directly (rather than session subfolders). */
    boolean isSingleSession() {
        return WorkspaceSession.imageFiles(root).length > 0;
    }

    /**
     * The sessions: the root folder itself when it holds images directly (single-folder workspace), otherwise its
     * subfolders holding images, in name order, without excluded ones.
     */
    List<WorkspaceSession> sessions() {
        if (isSingleSession()) {
            return settings.exclude.contains(root.getName()) ? List.of() : List.of(new WorkspaceSession(root));
        }
        File[] folders = root.listFiles(File::isDirectory);
        if (folders == null) return List.of();
        Arrays.sort(folders);
        List<WorkspaceSession> sessions = new ArrayList<>();
        for (File folder : folders) {
            String name = folder.getName();
            if (settings.exclude.contains(name) || WorkspaceSession.isOutputFolder(name)) continue;
            if (WorkspaceSession.imageFiles(folder).length > 0) sessions.add(new WorkspaceSession(folder));
        }
        markDuplicates(sessions);
        return sessions;
    }

    /**
     * Sessions whose first exposure is the same may hold the same frames (a raw folder and its aligned copy, a preview
     * subset): the prepared one counts, else the one with the most images, and another is marked as its duplicate when
     * every one of its exposures is among the kept one's. One with an exposure of its own (another visit that happens
     * to share the first frame, a full set beside a prepared preview) stays a session of its own.
     */
    private static void markDuplicates(List<WorkspaceSession> sessions) {
        java.util.Map<String, List<WorkspaceSession>> byStart = new java.util.HashMap<>();
        for (WorkspaceSession s : sessions) if (s.start() != null) byStart.computeIfAbsent(s.start(), k -> new ArrayList<>()).add(s);
        for (List<WorkspaceSession> group : byStart.values()) {
            if (group.size() < 2) continue;
            WorkspaceSession keep = group.stream().max(java.util.Comparator
                    .comparing((WorkspaceSession s) -> s.prepared() != null)
                    .thenComparingInt(s -> WorkspaceSession.imageFiles(s.source()).length)).orElseThrow();
            java.util.Set<String> kept = keep.exposures();
            for (WorkspaceSession s : group) if (s != keep && kept.containsAll(s.exposures())) s.duplicateOf(keep.name());
        }
    }

    /** The sessions named (all when none is), failing on an unknown name. */
    List<WorkspaceSession> sessions(List<String> names) {
        List<WorkspaceSession> all = sessions();
        if (names.isEmpty()) return all;
        List<WorkspaceSession> chosen = new ArrayList<>();
        for (String name : names) {
            WorkspaceSession match = all.stream().filter(s -> s.name().equalsIgnoreCase(name)).findFirst().orElse(null);
            if (match == null) throw new CliException(CliException.INVALID_INPUT, "No session named " + name
                    + " in " + root + ". 'inventory' lists them.");
            chosen.add(match);
        }
        return chosen;
    }

    /** The site as output shows it: the observatory code only, never the coordinates. */
    String siteLabel() {
        String code = settings.observatoryCode == null ? "" : settings.observatoryCode.trim().toUpperCase(Locale.ROOT);
        return code.isEmpty() ? (settings.latitude == null || settings.latitude.isBlank() ? "none" : "coordinates set") : code;
    }
}
