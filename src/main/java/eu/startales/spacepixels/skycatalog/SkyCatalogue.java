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
import java.util.ArrayList;
import java.util.List;

/**
 * The stars, deep-sky objects and variable stars in the field of a session, fetched once by
 * {@link SkyCatalogueClient} and kept next to the frames as {@value #FILE_NAME}. Positions are in degrees (ICRS).
 */
public final class SkyCatalogue {

    /** The file in the session folder. */
    public static final String FILE_NAME = "sky_catalogue.json";
    /** Gaia DR3 positions are for epoch J2016.0; legacy saved files without an explicit epoch use this value. */
    public static final long GAIA_EPOCH_MILLIS = GaiaRelease.DR3.epochMillis();
    /**
     * Schema version 2 adds explicit Gaia release and reference epoch metadata. DR4 catalogues write version 2 so
     * older SpacePixels builds (which accept up to version 1) reject them rather than misreading J2017.5 DR4 as DR3.
     */
    static final int CURRENT_VERSION = 2;

    public int version = 1;
    public String fetchedAtUtc;
    public SkyField field;
    /** Gaia data release of the stars and depth patches ("DR3" or "DR4"); absent in older saved DR3 files. */
    public String gaiaRelease;
    /** Reference Julian epoch of the star positions in years (2016.0 for DR3, 2017.5 for DR4); absent in older files. */
    public Double gaiaEpochYears;
    /** The faintest Gaia G magnitude fetched. */
    public double starMagnitudeLimit;
    /** Where the stars came from, for example "VizieR (CDS)". */
    public String starSource;
    /**
     * Where the variable stars came from, for example "AAVSO VSX via VizieR". Null in a file written before the
     * Harvard and IDIA copies were asked.
     */
    public String variableSource;
    public List<Star> stars = new ArrayList<>();
    public List<DeepSkyObject> deepSky = new ArrayList<>();
    public List<VariableStar> variables = new ArrayList<>();
    /** Stars brighter than about magnitude 5 that have a proper name, such as Betelgeuse; usually none in a telescope field. */
    public List<NamedStar> namedStars = new ArrayList<>();
    /** Faint Gaia stars of four small patches, one in each quarter of the field, to measure how deep the frames go. */
    public List<DepthSample> depthSamples = new ArrayList<>();
    /**
     * How many of these stars can serve as comparison stars for moving-object light curves, checked on a frame of the
     * session after the fetch; null in a file written before the check existed or when the frame could not be read.
     */
    public PhotometryStars.Check photometryCheck;
    /** One line per source that could not be fetched; empty when all answered. The status warning still reads this. */
    public List<String> problems = new ArrayList<>();
    /**
     * Every service question from the fetch, including those that succeeded or were not sent.
     * Gson leaves this null in a file written before it existed; {@link SkyCatalogueStore#load} replaces null
     * with an empty list. The problem sentences stay beside it.
     */
    public List<FetchStep> fetchSteps = new ArrayList<>();

    /** Older saved catalogues have positions and magnitudes but no Gaia source identifiers. */
    public boolean hasStarIdentifiers() {
        return stars.stream().anyMatch(star -> star.sourceId != null && star.sourceId.matches("[0-9]+"));
    }

    /** The Gaia release of this catalogue's stars and depth patches; legacy v1 files default to Gaia DR3. */
    public GaiaRelease gaiaRelease() {
        return GaiaRelease.orDefault(gaiaRelease);
    }

    /** The reference Julian epoch of this catalogue's star positions in years (2016.0 for legacy DR3, 2017.5 for DR4). */
    public double gaiaEpochYears() {
        if (gaiaEpochYears != null && Double.isFinite(gaiaEpochYears) && gaiaEpochYears > 1900.0 && gaiaEpochYears < 2200.0) {
            return gaiaEpochYears;
        }
        return gaiaRelease().epochYears();
    }

    /** The reference epoch of this catalogue's star positions in UTC epoch milliseconds. */
    public long gaiaEpochMillis() {
        return GaiaRelease.julianEpochMillis(gaiaEpochYears());
    }

    /**
     * Records the Gaia release and reference epoch (falling back to the release's standard epoch when {@code epochYears}
     * is absent), and sets version 2 for DR4 so older builds cannot silently interpret a DR4 file as DR3.
     */
    public void setGaiaRelease(GaiaRelease release, Double epochYears) {
        GaiaRelease chosen = release == null ? GaiaRelease.DEFAULT : release;
        this.gaiaRelease = chosen.code();
        this.gaiaEpochYears = epochYears != null && Double.isFinite(epochYears) && epochYears > 1900.0 && epochYears < 2200.0
                ? epochYears : chosen.epochYears();
        this.version = chosen == GaiaRelease.DR4 ? CURRENT_VERSION : 1;
    }

    /** Release-qualified Gaia designation of {@code star} (e.g. {@code "Gaia DR4 3131..."}), or null when absent. */
    public String starDesignation(Star star) {
        return star == null ? null : gaiaRelease().qualifiedSourceId(star.sourceId);
    }

    /** A Gaia star at the catalogue's reference epoch (J2016.0 for DR3, J2017.5 for DR4). */
    public static final class Star {
        /** Numeric Gaia source identifier kept as text to preserve all digits; qualify with {@link #starDesignation(Star)}. */
        public String sourceId;
        public double ra;
        public double dec;
        /** Proper motion in mas/yr; in RA it includes the cos(Dec) factor, as Gaia gives it. Null when unknown. */
        public Double pmra;
        public Double pmdec;
        /** Gaia G magnitude. */
        public double g;
        /** Gaia BP−RP colour, or null. */
        public Double bpRp;
    }

    /** A galaxy, nebula or cluster from SIMBAD. */
    public static final class DeepSkyObject {
        public String name;
        /** SIMBAD object type, for example "G", "OpC" or "PN". */
        public String type;
        public double ra;
        public double dec;
        /** Major and minor axis in arcminutes, and position angle in degrees (north through east); null when unknown. */
        public Double majorArcmin;
        public Double minorArcmin;
        public Double angleDeg;
        /** The common name, such as "Bode's Galaxy", or null. */
        public String commonName;
        /** SIMBAD's main identifier, which links the common name to the object. */
        public transient String mainId;
    }

    /** The Gaia stars of a square patch of the field, down to {@link #magnitudeLimit}. */
    public static final class DepthSample {
        public double centerRa;
        public double centerDec;
        /** Side of the patch in degrees (along Dec; along RA it is this on the sky). */
        public double sideDeg;
        public double magnitudeLimit;
        public List<Star> stars = new ArrayList<>();
    }

    /** A bright star with a proper name, from SIMBAD. */
    public static final class NamedStar {
        public String name;
        public double ra;
        public double dec;
        /** V magnitude. */
        public double vmag;
    }

    /** A variable star from the AAVSO International Variable Star Index (VSX). */
    public static final class VariableStar {
        public long oid;
        public String name;
        public String type;
        public double ra;
        public double dec;
        /** Brightest magnitude, and faintest magnitude or (when {@link #minIsAmplitude}) the amplitude. */
        public Double max;
        public Double min;
        public boolean minIsAmplitude;
        /** Passband of the magnitudes, for example "V". */
        public String band;
        public Double periodDays;
        /** Optional VSX detail fields; older saved catalogues contain only the shared {@link #band}. */
        public String maxBand;
        public String minBand;
        public String maxLimit;
        public String minLimit;
        public String maxUncertainty;
        public String minUncertainty;
        public String periodLimit;
        public String periodUncertainty;
        public boolean comparisonMetadataComplete;
        public boolean bibliographyAvailable;
    }

    /** "21,475 stars · 54 deep-sky · 3,713 variables". */
    public String summary() {
        return String.format(java.util.Locale.US, "%,d stars · %,d deep-sky · %,d variables",
                stars.size(), deepSky.size(), variables.size());
    }

    /** True when nothing at all was fetched. */
    public boolean isEmpty() {
        return stars.isEmpty() && deepSky.isEmpty() && variables.isEmpty();
    }
}
