package eu.startales.spacepixels.solarsystem;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.skycatalog.FetchStep;
import eu.startales.spacepixels.skycatalog.PhotometryStars;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;

import java.util.Locale;

/**
 * How deep to ask for known asteroids and comets: the setting, or deeper when the frames reach fainter. The window's
 * fetch and the command line both use it.
 */
public final class SolarSystemDepth {
    /** Stateless. */
    private SolarSystemDepth() { }

    /** The query to fetch and, when the frames made it deeper, the step that says so (else null). */
    public record Choice(SolarSystemQuery query, FetchStep step) { }

    /**
     * The setting, or deeper when the frames reach fainter (their limit from the catalogue's stars plus
     * {@link PhotometryStars#DEPTH_MARGIN}, at most {@link AppConfig#MAX_SOLAR_SYSTEM_MAGNITUDE}); the catalogue's
     * saved check is used, or made now for an older catalogue that has none.
     */
    public static Choice choose(SolarSystemQuery query, FitsFileInformation[] files, SkyCatalogue catalogue) {
        if (catalogue == null || catalogue.stars == null || catalogue.stars.isEmpty()) return new Choice(query, null);
        var check = catalogue.photometryCheck != null && catalogue.photometryCheck.limitingMagnitude > 0
                ? catalogue.photometryCheck : PhotometryStars.checkSession(files, catalogue);
        double frames = check == null ? Double.NaN : check.solarSystemDepth(AppConfig.MAX_SOLAR_SYSTEM_MAGNITUDE);
        if (!(frames > query.magnitudeLimit())) return new Choice(query, null);
        String why = String.format(Locale.US, "The frames reach G %.1f, so objects to V %.1f are asked for; the setting is V %.1f.",
                check.limitingMagnitude, frames, query.magnitudeLimit());
        return new Choice(query.withMagnitudeLimit(frames), FetchStep.of("SpacePixels", "Depth from the frames",
                FetchStep.Status.SUCCEEDED, String.format(Locale.US, "V %.1f", frames), why, null, null));
    }
}
