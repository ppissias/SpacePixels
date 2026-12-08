/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.skycatalog;

import java.time.Instant;
import java.util.Locale;

/**
 * Supported Gaia data releases for sky catalogues, overlays, plate-solution fitting and photometric diagnostics.
 * Gaia DR3 (epoch J2016.0) remains the default and is currently the release accepted by the Minor Planet Center for
 * ADES {@code astCat} ({@code Gaia3}). Gaia DR4 (epoch J2017.5) is opt-in.
 */
public enum GaiaRelease {
    /** Gaia Data Release 3 (reference epoch J2016.0, MPC ADES code {@code Gaia3}). */
    DR3("DR3", "dr3", "Gaia DR3", "gaiadr3.gaia_source", 2016.0, "Gaia3", "Gaia3", "I/355/gaiadr3"),
    /** Gaia Data Release 4 (reference epoch J2017.5; no MPC ADES {@code astCat} code defined yet). */
    DR4("DR4", "dr4", "Gaia DR4", "gaiadr4.gaia_source", 2017.5, null, "GaiaDR4", null);

    /** Default release when a user, configuration or legacy file does not specify one. */
    public static final GaiaRelease DEFAULT = DR3;
    /** Julian epoch J2000.0 (JD 2451545.0 = 2000-01-01T12:00:00Z) in UTC epoch milliseconds. */
    public static final long J2000_MILLIS = Instant.parse("2000-01-01T12:00:00Z").toEpochMilli();
    /** Milliseconds in one Julian year (365.25 days). */
    public static final double MILLIS_PER_JULIAN_YEAR = 365.25 * 86_400_000.0;

    private final String code;
    private final String cliName;
    private final String displayName;
    private final String tableName;
    private final double epochYears;
    private final String adesCode;
    private final String astCatProvenance;
    private final String vizierCatalogue;

    /** Constructs a Gaia release descriptor. */
    GaiaRelease(String code, String cliName, String displayName, String tableName, double epochYears,
                String adesCode, String astCatProvenance, String vizierCatalogue) {
        this.code = code;
        this.cliName = cliName;
        this.displayName = displayName;
        this.tableName = tableName;
        this.epochYears = epochYears;
        this.adesCode = adesCode;
        this.astCatProvenance = astCatProvenance;
        this.vizierCatalogue = vizierCatalogue;
    }

    /** Short persisted code ({@code "DR3"} or {@code "DR4"}). */
    public String code() {
        return code;
    }

    /** Lower-case command-line spelling ({@code "dr3"} or {@code "dr4"}). */
    public String cliName() {
        return cliName;
    }

    /** Human-readable release name ({@code "Gaia DR3"} or {@code "Gaia DR4"}). */
    public String displayName() {
        return displayName;
    }

    /** Archive TAP table name ({@code "gaiadr3.gaia_source"} or {@code "gaiadr4.gaia_source"}). */
    public String tableName() {
        return tableName;
    }

    /** Standard reference Julian epoch of this release in years ({@code 2016.0} or {@code 2017.5}). */
    public double epochYears() {
        return epochYears;
    }

    /** Reference epoch of this release in UTC epoch milliseconds. */
    public long epochMillis() {
        return julianEpochMillis(epochYears);
    }

    /** Standard epoch label, such as {@code "J2016.0"} or {@code "J2017.5"}. */
    public String epochLabel() {
        return formatEpoch(epochYears);
    }

    /**
     * MPC ADES {@code astCat} value accepted for submission, or null when the MPC has not defined one for this
     * release yet.
     */
    public String adesCode() {
        return adesCode;
    }

    /** True when observations reduced against this release can be submitted in MPC ADES format. */
    public boolean isMpcAdesAccepted() {
        return adesCode != null;
    }

    /**
     * Compact non-whitespace catalogue provenance token recorded on reduced observations ({@code "Gaia3"} for DR3,
     * {@code "GaiaDR4"} for DR4).
     */
    public String astCatProvenance() {
        return astCatProvenance;
    }

    /** VizieR table identifier for this release, or null when VizieR is not used for it. */
    public String vizierCatalogue() {
        return vizierCatalogue;
    }

    /** Qualifies a numeric Gaia {@code source_id} with this release's prefix, or null when invalid. */
    public String qualifiedSourceId(String numericId) {
        if (numericId == null) {
            return null;
        }
        String trimmed = numericId.trim();
        return trimmed.matches("[0-9]+") ? displayName + " " + trimmed : null;
    }

    /** Converts a Julian epoch in years (such as {@code 2016.0} or {@code 2017.5}) to UTC epoch milliseconds. */
    public static long julianEpochMillis(double julianYear) {
        return J2000_MILLIS + Math.round((julianYear - 2000.0) * MILLIS_PER_JULIAN_YEAR);
    }

    /** Formats a Julian epoch in years as {@code "J2016.0"} or {@code "J2017.5"}. */
    public static String formatEpoch(double julianYear) {
        return String.format(Locale.US, "J%.1f", julianYear);
    }

    /**
     * Parses a release name or code ({@code "DR3"}, {@code "dr4"}, {@code "Gaia DR4"}, {@code "Gaia3"}, etc.);
     * returns null when blank or unrecognised.
     */
    public static GaiaRelease parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String normalized = text.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", "");
        return switch (normalized) {
            case "dr3", "gaia3", "gaiadr3" -> DR3;
            case "dr4", "gaia4", "gaiadr4" -> DR4;
            default -> null;
        };
    }

    /** Parses {@code text}, falling back to {@link #DEFAULT} when null, blank or unrecognised. */
    public static GaiaRelease orDefault(String text) {
        GaiaRelease parsed = parse(text);
        return parsed == null ? DEFAULT : parsed;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
