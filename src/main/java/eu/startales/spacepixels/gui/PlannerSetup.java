/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ObservingSites;
import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.SkyMath;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The sites and camera fields the Follow-up planner offers, which one it opens with, and what it keeps for the next
 * object. The planning site only says where the next observations are made from: the orbit is always fitted with
 * each night's own site.
 * <ul>
 *   <li>Sites: the saved sites of Astrometry Config, the sites of this report's night and of the linked nights (nights
 *       at one place merged, and left out where they equal a saved site), and a site typed in the planner. The planner
 *       opens with the site kept from an earlier choice, else the saved site in use, else this report's site.</li>
 *   <li>Camera fields: this report's, the linked nights' where they differ, and one typed in the planner. The planner
 *       opens with a typed field kept from an earlier choice, else this report's.</li>
 *   <li>Kept for every object: a saved site other than the one in use, and a typed site or field. Choosing the opening
 *       default (the saved site in use, this report's camera) forgets the kept choice; a night's site or field is used
 *       for this object only and leaves the kept choice as it is.</li>
 * </ul>
 */
final class PlannerSetup {
    /** Where a site or field comes from. */
    enum Kind { SAVED, NIGHTS, TYPED }

    /** A site saved in Astrometry Config; {@code site} is null when it has no valid coordinates. */
    record SavedSite(String name, ObservingSite site, boolean inUse) { }

    /** The site a night's observations were fitted with (null: geocentric), and the night's UTC date. */
    record NightSite(String night, boolean thisReport, ObservingSite site) { }

    /** A linked night's camera field, in arcminutes. */
    record NightCamera(String night, double width, double height) { }

    /**
     * What the planner knows of the object's nights besides this report: this report's night (its UTC date), and the
     * linked nights' sites and camera fields.
     */
    record Nights(String reportNight, List<NightSite> linkedSites, List<NightCamera> linkedCameras) {
        static final Nights NONE = new Nights(null, List.of(), List.of());

        Nights {
            linkedSites = linkedSites == null ? List.of() : List.copyOf(linkedSites);
            linkedCameras = linkedCameras == null ? List.of() : List.copyOf(linkedCameras);
        }
    }

    /** One site to plan for; {@code nights} lists the nights that were observed there (NIGHTS only). */
    record SiteOption(Kind kind, String name, ObservingSite site, boolean inUse, List<String> nights, boolean thisReport) {
        SiteOption {
            nights = nights == null ? List.of() : List.copyOf(nights);
        }

        /** The text in the list: the name and the coordinates. */
        String label() {
            return title() + " · " + coordinates(site);
        }

        /** The name, without coordinates. */
        String title() {
            return switch (kind) {
                case SAVED -> name;
                case NIGHTS -> (thisReport ? "This report's site" : nights.size() == 1 ? "Linked night's site" : "Linked nights' site");
                case TYPED -> "Typed site";
            };
        }

        /** Where it comes from, for the summary and the tooltip. */
        String origin() {
            return switch (kind) {
                case SAVED -> "Astrometry Config" + (inUse ? ", the site in use" : ", a saved site");
                case NIGHTS -> String.join(", ", nights) + " · " + sourceName(site);
                case TYPED -> "typed in the planner";
            };
        }
    }

    /** One camera field to plan with, in arcminutes. */
    record CameraOption(Kind kind, double width, double height, List<String> nights, boolean thisReport) {
        CameraOption {
            nights = nights == null ? List.of() : List.copyOf(nights);
        }

        String label() {
            return title() + " · " + field(width, height);
        }

        String title() {
            return switch (kind) {
                case NIGHTS -> thisReport ? "This report's camera" : nights.size() == 1 ? "Linked night's camera" : "Linked nights' camera";
                case TYPED, SAVED -> "Typed field";
            };
        }

        String origin() {
            return kind == Kind.TYPED ? "typed in the planner"
                    : (thisReport ? "this report" : "linked") + (nights.isEmpty() ? "" : ", " + String.join(", ", nights));
        }

        boolean sameField(double otherWidth, double otherHeight) {
            return Math.abs(width - otherWidth) <= Math.max(0.05, 0.01 * width)
                    && Math.abs(height - otherHeight) <= Math.max(0.05, 0.01 * height);
        }
    }

    /** The source of a site typed in the planner. */
    static final String TYPED_SOURCE = "Site typed in the planner";

    /** How a kept saved site is written in the settings, before its name. */
    static final String SAVED_PREFIX = "saved:";

    private PlannerSetup() { }

    /** The saved sites of a configuration, the one in use marked; a configuration without named sites gives its one site. */
    static List<SavedSite> savedSites(AppConfig config) {
        if (config == null) return List.of();
        AppConfig copy = config.copy();
        ObservingSites.ensure(copy);
        List<SavedSite> saved = new ArrayList<>();
        for (ObservingSites.Site site : copy.observingSites) {
            boolean inUse = site.name.equalsIgnoreCase(copy.observingSite);
            ObservingSite place = inUse
                    ? ObservingSite.fromConfiguration(copy.siteLat, copy.siteLong, copy.siteAltitude)
                    : ObservingSite.fromConfiguration(site.siteLat, site.siteLong, site.siteAltitude);
            saved.add(new SavedSite(site.name, named(place, "Astrometry Config site “" + site.name + "”"), inUse));
        }
        return saved;
    }

    /**
     * The sites to choose from: the saved sites with coordinates, then this report's night and the linked nights,
     * those at one place merged and those at a saved site left out.
     */
    static List<SiteOption> siteOptions(List<SavedSite> saved, NightSite report, List<NightSite> linked) {
        List<SiteOption> options = new ArrayList<>();
        for (SavedSite site : saved) {
            if (site.site() != null) options.add(new SiteOption(Kind.SAVED, site.name(), site.site(), site.inUse(), List.of(), false));
        }
        List<NightSite> nights = new ArrayList<>();
        if (report != null) nights.add(report);
        nights.addAll(linked);
        List<List<NightSite>> groups = new ArrayList<>();
        for (NightSite night : nights) {
            if (night.site() == null || options.stream().anyMatch(o -> same(o.site(), night.site()))) continue;
            List<NightSite> group = groups.stream().filter(g -> same(g.getFirst().site(), night.site())).findFirst().orElse(null);
            if (group == null) groups.add(group = new ArrayList<>());
            group.add(night);
        }
        for (List<NightSite> group : groups) {
            boolean thisReport = group.stream().anyMatch(NightSite::thisReport);
            List<String> dates = group.stream().map(NightSite::night).filter(d -> d != null && !d.isBlank()).distinct().toList();
            NightSite first = group.getFirst();
            String prefix = thisReport ? "This report's site" : "Linked night's site";
            options.add(new SiteOption(Kind.NIGHTS, null,
                    named(first.site(), prefix + " (" + sourceName(first.site()) + ")"), false, dates, thisReport));
        }
        return options;
    }

    /** The site to open with: the kept choice, else the saved site in use, else this report's; null: geocentric. */
    static SiteOption openingSite(List<SiteOption> options, String kept) {
        String text = kept == null ? "" : kept.trim();
        if (text.startsWith(SAVED_PREFIX)) {
            String name = text.substring(SAVED_PREFIX.length());
            for (SiteOption option : options) {
                if (option.kind() == Kind.SAVED && option.name().equalsIgnoreCase(name)) return option;
            }
        } else {
            ObservingSite typed = typedSite(text);
            if (typed != null) return typed(typed);
        }
        return defaultSite(options);
    }

    /** The site the planner opens with when nothing is kept. */
    static SiteOption defaultSite(List<SiteOption> options) {
        for (SiteOption option : options) if (option.kind() == Kind.SAVED && option.inUse()) return option;
        for (SiteOption option : options) if (option.kind() == Kind.NIGHTS && option.thisReport()) return option;
        return null;
    }

    /** A typed site as an option. */
    static SiteOption typed(ObservingSite site) {
        return new SiteOption(Kind.TYPED, null, named(site, TYPED_SOURCE), false, List.of(), false);
    }

    /**
     * What to keep after choosing a site: empty text for the opening default, the saved site's name or the typed
     * coordinates, or null to keep what was kept (a night's site is for this object only).
     */
    static String keptAfter(SiteOption chosen, List<SiteOption> options) {
        if (chosen == null) return null;
        SiteOption fallback = defaultSite(options);
        if (fallback != null && chosen.kind() == fallback.kind() && same(chosen.site(), fallback.site())) return "";
        return switch (chosen.kind()) {
            case SAVED -> SAVED_PREFIX + chosen.name();
            case TYPED -> siteText(chosen.site());
            case NIGHTS -> null;
        };
    }

    /** The camera fields to choose from: this report's, then the linked nights' that differ, merged by field. */
    static List<CameraOption> cameraOptions(String reportNight, RecoveryPlanner.CameraContext report, List<NightCamera> linked) {
        List<CameraOption> options = new ArrayList<>();
        if (report != null && report.hasFov()) {
            options.add(new CameraOption(Kind.NIGHTS, report.fovWidthArcmin(), report.fovHeightArcmin(),
                    reportNight == null || reportNight.isBlank() ? List.of() : List.of(reportNight), true));
        }
        List<List<NightCamera>> groups = new ArrayList<>();
        for (NightCamera night : linked) {
            if (!(night.width() > 0) || !(night.height() > 0)) continue;
            if (options.stream().anyMatch(o -> o.sameField(night.width(), night.height()))) continue;
            List<NightCamera> group = groups.stream().filter(g -> new CameraOption(Kind.NIGHTS, g.getFirst().width(),
                    g.getFirst().height(), List.of(), false).sameField(night.width(), night.height())).findFirst().orElse(null);
            if (group == null) groups.add(group = new ArrayList<>());
            group.add(night);
        }
        for (List<NightCamera> group : groups) {
            List<String> dates = group.stream().map(NightCamera::night).filter(d -> d != null && !d.isBlank()).distinct().toList();
            options.add(new CameraOption(Kind.NIGHTS, group.getFirst().width(), group.getFirst().height(), dates, false));
        }
        return options;
    }

    /** The field to open with: a kept typed field, else this report's, else the first linked night's; null: none. */
    static CameraOption openingCamera(List<CameraOption> options, String kept) {
        double[] typed = typedCamera(kept);
        if (typed != null) return typedCamera(typed[0], typed[1], options);
        return options.isEmpty() ? null : options.getFirst();
    }

    /** A typed field as an option, or this report's when it is the same field. */
    static CameraOption typedCamera(double width, double height, List<CameraOption> options) {
        for (CameraOption option : options) if (option.thisReport() && option.sameField(width, height)) return option;
        return new CameraOption(Kind.TYPED, width, height, List.of(), false);
    }

    /** What to keep after choosing a field: empty for this report's, the typed field, or null to keep what was kept. */
    static String keptAfter(CameraOption chosen) {
        if (chosen == null) return null;
        if (chosen.kind() == Kind.TYPED) return cameraText(chosen.width(), chosen.height());
        return chosen.thisReport() ? "" : null;
    }

    /** The line saying which site each night was fitted with. */
    static String fittedSites(NightSite report, List<NightSite> linked) {
        List<NightSite> nights = new ArrayList<>();
        if (report != null) nights.add(report);
        nights.addAll(linked);
        if (nights.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (NightSite night : nights) {
            String date = night.night() == null || night.night().isBlank() ? (night.thisReport() ? "this report" : "a linked night") : night.night();
            parts.add(date + ": " + (night.site() == null ? "geocentric (no site)" : sourceName(night.site()) + " (" + night.site().describeShort() + ")"));
        }
        return (nights.size() == 1 ? "The orbit fit uses this night's own site, " : "The orbit fit uses each night's own site: ")
                + String.join(" · ", parts) + ". The planning site does not change the fit.";
    }

    /** "FITS header" or "Astrometry Config" for a night's site; the source text otherwise. */
    static String sourceName(ObservingSite site) {
        if (site == null) return "no site";
        String source = site.source();
        if (source == null) return "unknown source";
        if (source.equals(ObservingSite.FROM_HEADER) || source.contains("(FITS header)")) return "FITS header";
        if (source.equals(ObservingSite.FROM_CONFIGURATION) || source.contains("(Configuration panel)")) return "Astrometry Config";
        return source;
    }

    /** "30.17° S, 70.81° W, 2207 m", or "the Earth's centre" without a site. */
    static String coordinates(ObservingSite site) {
        if (site == null) return "the Earth's centre";
        return site.describeShort() + String.format(Locale.ROOT, ", %.0f m", site.altitudeMeters());
    }

    static String field(double width, double height) {
        return String.format(Locale.ROOT, "%.1f′ × %.1f′", width, height);
    }

    /** A site typed as "latitude longitude altitude"; null when the text is empty or not a site. */
    static ObservingSite typedSite(String text) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 3) return null;
        try {
            double latitude = Double.parseDouble(parts[0]), longitude = Double.parseDouble(parts[1]), altitude = Double.parseDouble(parts[2]);
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || !Double.isFinite(altitude)
                    || Math.abs(latitude) > 90 || Math.abs(longitude) > 360) {
                return null;
            }
            return new ObservingSite(latitude, SkyMath.normalizeSignedDegrees(longitude), altitude, TYPED_SOURCE);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    /** A camera field typed as "width height" in arcminutes; null when the text is empty or not a field. */
    static double[] typedCamera(String text) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 2) return null;
        try {
            double width = Double.parseDouble(parts[0]), height = Double.parseDouble(parts[1]);
            return width > 0 && height > 0 && Double.isFinite(width) && Double.isFinite(height) ? new double[]{width, height} : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static String siteText(ObservingSite site) {
        return String.format(Locale.ROOT, "%.6f %.6f %.1f", site.latitudeDeg(), site.longitudeDeg(), site.altitudeMeters());
    }

    static String cameraText(double width, double height) {
        return String.format(Locale.ROOT, "%.2f %.2f", width, height);
    }

    /** Whether two sites are the same place (within about 10 m); two missing sites are the same. */
    static boolean same(ObservingSite a, ObservingSite b) {
        if (a == null || b == null) return a == b;
        return Math.abs(a.latitudeDeg() - b.latitudeDeg()) < 1e-4
                && Math.abs(SkyMath.normalizeSignedDegrees(a.longitudeDeg() - b.longitudeDeg())) < 1e-4;
    }

    private static ObservingSite named(ObservingSite site, String source) {
        return site == null ? null : new ObservingSite(site.latitudeDeg(), site.longitudeDeg(), site.altitudeMeters(), source);
    }
}
