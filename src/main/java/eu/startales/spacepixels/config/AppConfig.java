package eu.startales.spacepixels.config;

public class AppConfig {
    public AppConfig copy() {
        AppConfig copy = new AppConfig();
        copy.astapExecutablePath = astapExecutablePath;
        copy.sirilExecutablePath = sirilExecutablePath;
        copy.astrometryNetUseOwnKey = astrometryNetUseOwnKey;
        copy.astrometryNetApiKey = astrometryNetApiKey;
        copy.localSolverAddress = localSolverAddress;
        copy.localSolverApiKey = localSolverApiKey;
        copy.observatoryCode = observatoryCode;
        copy.imageRA = imageRA;
        copy.imageDEC = imageDEC;
        copy.siteLat = siteLat;
        copy.siteLong = siteLong;
        copy.siteAltitude = siteAltitude;
        copy.observingSites = ObservingSites.copyOf(observingSites);
        copy.observingSite = observingSite;
        copy.pixelSize = pixelSize;
        copy.focalLength = focalLength;
        copy.skyCatalogueStarMagnitude = skyCatalogueStarMagnitude;
        copy.gaiaRelease = gaiaRelease;
        copy.solarSystemMagnitude = solarSystemMagnitude;
        copy.esaGaiaUsername = esaGaiaUsername;
        copy.esaGaiaPassword = esaGaiaPassword;
        copy.mpcSubmitter = mpcSubmitter;
        copy.mpcObservers = mpcObservers;
        copy.mpcMeasurers = mpcMeasurers;
        copy.mpcTelescopeDesign = mpcTelescopeDesign;
        copy.mpcAperture = mpcAperture;
        copy.mpcDetector = mpcDetector;
        copy.mpcMode = mpcMode;
        copy.mpcComment = mpcComment;
        copy.mpcEmail = mpcEmail;
        copy.findOrbExecutable = findOrbExecutable;
        copy.followUpSite = followUpSite;
        copy.followUpCamera = followUpCamera;
        copy.gpuMode = gpuMode;
        copy.gpuDeviceId = gpuDeviceId;
        return copy;
    }

    public String astapExecutablePath = "";
    /** Explicit CLI path for observing-session preparation; empty until the observer configures Siril. */
    public String sirilExecutablePath = "";
    /** False (the default): Astrometry.net solves log in anonymously. True: with {@link #astrometryNetApiKey}. */
    public boolean astrometryNetUseOwnKey = false;
    /** The observer's own Astrometry.net API key. Kept while solving anonymously, so it can be chosen again. */
    public String astrometryNetApiKey = "";
    /**
     * The address of a plate solver on this computer or the network that offers the Astrometry.net web API (such as
     * Watney Astrometry's solver API), as typed; empty when there is none.
     */
    public String localSolverAddress = "";
    /** The key that local solver asks for, if any; empty sends JPlateSolve's guest key. */
    public String localSolverApiKey = "";
    public String observatoryCode = "";
    public String imageRA = "";
    public String imageDEC = "";
    public String siteLat = "";
    public String siteLong = "";
    /** Optional fallback height above the WGS84 ellipsoid in metres; blank retains the 0 m assumption. */
    public String siteAltitude = "";
    /**
     * The named observing sites of Astrometry Config. The selected one, {@link #observingSite}, holds the same values
     * as the four fields above, which are the site in use; {@link ObservingSites} keeps them in step.
     */
    public java.util.List<ObservingSites.Site> observingSites = new java.util.ArrayList<>();
    /** The name of the selected site in {@link #observingSites}. */
    public String observingSite = "";
    public String pixelSize = "";
    public String focalLength = "";
    /*
     * The details written into an MPC observation file (ADES): names as initials and surname, observers and
     * measurers separated by commas, the aperture in metres as typed, and the ADES mode (CCD or CMO for CMOS). Kept
     * only in this file and in the exports the user makes.
     */
    public String mpcSubmitter = "";
    public String mpcObservers = "";
    public String mpcMeasurers = "";
    public String mpcTelescopeDesign = "";
    public String mpcAperture = "";
    public String mpcDetector = "";
    public String mpcMode = "CCD";
    public String mpcComment = "";
    /** The e-mail address for the MPC's replies, sent only with a test the user starts; never written into the file. */
    public String mpcEmail = "";
    /** Bill Gray's command-line Find_Orb (fo64.exe on Windows), in the folder of the console Find_Orb; empty when not installed. */
    public String findOrbExecutable = "";
    /**
     * The Follow-up planner's own observing site, for planning with another telescope, as "latitude longitude altitude"
     * (degrees north and east, metres); empty: each report's site. The same for every object.
     */
    public String followUpSite = "";
    /** The Follow-up planner's own camera field, "width height" in arcminutes; empty: each report's camera. */
    public String followUpCamera = "";
    /** Default GPU compute mode when absent or invalid. */
    public static final String DEFAULT_GPU_MODE = "AUTO";
    /** Compute policy for the faint-mover first pass: AUTO, GPU, or CPU. */
    public String gpuMode = DEFAULT_GPU_MODE;
    /** Saved OpenCL device stable identifier; empty selects the best available GPU. */
    public String gpuDeviceId = "";
    /** Faintest Gaia G magnitude fetched by Fetch Sky Catalogue. */
    public double skyCatalogueStarMagnitude = DEFAULT_SKY_CATALOGUE_STAR_MAGNITUDE;
    /** Gaia data release used by Fetch Sky Catalogue and CLI solve ("DR3" default, or opt-in "DR4"). */
    public String gaiaRelease = eu.startales.spacepixels.skycatalog.GaiaRelease.DEFAULT.code();

    public static final double DEFAULT_SKY_CATALOGUE_STAR_MAGNITUDE = 15.0;
    public static final double MIN_SKY_CATALOGUE_STAR_MAGNITUDE = 10.0;
    public static final double MAX_SKY_CATALOGUE_STAR_MAGNITUDE = 18.0;
    /** Faintest predicted V magnitude (a comet's total magnitude) asked for by Fetch Asteroids and Comets. */
    public double solarSystemMagnitude = DEFAULT_SOLAR_SYSTEM_MAGNITUDE;

    public static final double DEFAULT_SOLAR_SYSTEM_MAGNITUDE = 19.0;
    public static final double MIN_SOLAR_SYSTEM_MAGNITUDE = 8.0;
    public static final double MAX_SOLAR_SYSTEM_MAGNITUDE = 25.0;
    /** Optional ESA Cosmos username for authenticated ESA Gaia Archive TAP queries; empty uses anonymous access. */
    public String esaGaiaUsername = "";
    /** Optional ESA Cosmos password paired with {@link #esaGaiaUsername}. */
    public String esaGaiaPassword = "";

    /** The star depth, within the allowed range (an edited or old file may hold anything). */
    public double skyCatalogueStarMagnitude() {
        if (!(skyCatalogueStarMagnitude >= MIN_SKY_CATALOGUE_STAR_MAGNITUDE)) {
            return skyCatalogueStarMagnitude == 0 ? DEFAULT_SKY_CATALOGUE_STAR_MAGNITUDE : MIN_SKY_CATALOGUE_STAR_MAGNITUDE;
        }
        return Math.min(MAX_SKY_CATALOGUE_STAR_MAGNITUDE, skyCatalogueStarMagnitude);
    }

    /** The configured Gaia data release (defaults to Gaia DR3 when absent or invalid). */
    public eu.startales.spacepixels.skycatalog.GaiaRelease skyCatalogueGaiaRelease() {
        return eu.startales.spacepixels.skycatalog.GaiaRelease.orDefault(gaiaRelease);
    }

    /** The asteroid and comet depth, within the allowed range (an edited or old file may hold anything). */
    public double solarSystemMagnitude() {
        if (!(solarSystemMagnitude >= MIN_SOLAR_SYSTEM_MAGNITUDE)) {
            return solarSystemMagnitude == 0 ? DEFAULT_SOLAR_SYSTEM_MAGNITUDE : MIN_SOLAR_SYSTEM_MAGNITUDE;
        }
        return Math.min(MAX_SOLAR_SYSTEM_MAGNITUDE, solarSystemMagnitude);
    }

    /** Normalized ESA Gaia Archive username, or "" when unset. */
    public String esaGaiaUsername() {
        return esaGaiaUsername == null ? "" : esaGaiaUsername.trim();
    }

    /** Stored ESA Gaia Archive password, or "" when unset. */
    public String esaGaiaPassword() {
        return esaGaiaPassword == null ? "" : esaGaiaPassword;
    }

    /** True when both an ESA Gaia Archive username and password are configured. */
    public boolean hasEsaGaiaCredentials() {
        return !esaGaiaUsername().isEmpty() && !esaGaiaPassword().isEmpty();
    }

    /** The key Astrometry.net solves log in with: the observer's own key, or "" for an anonymous login. */
    public String astrometryNetApiKeyInUse() {
        if (!astrometryNetUseOwnKey || astrometryNetApiKey == null) {
            return "";
        }
        return astrometryNetApiKey.trim();
    }

    /** Normalizes any compute policy string to {@code AUTO}, {@code GPU}, or {@code CPU}. */
    public static String normalizeGpuMode(String mode) {
        if (mode == null || mode.isBlank()) {
            return DEFAULT_GPU_MODE;
        }
        return switch (mode.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "AUTO" -> "AUTO";
            case "GPU" -> "GPU";
            case "CPU" -> "CPU";
            default -> DEFAULT_GPU_MODE;
        };
    }

    /** Normalized GPU compute mode ({@code AUTO}, {@code GPU}, or {@code CPU}; defaults to {@code AUTO}). */
    public String gpuMode() {
        return normalizeGpuMode(gpuMode);
    }

    /** Normalized saved GPU device identifier (empty means best available). */
    public String gpuDeviceId() {
        return gpuDeviceId == null ? "" : gpuDeviceId.trim();
    }
}
