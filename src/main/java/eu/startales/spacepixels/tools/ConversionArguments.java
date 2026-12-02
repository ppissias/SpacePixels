/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.tools;

import eu.startales.spacepixels.api.InputPreparationMode;
import eu.startales.spacepixels.api.NegativeValueHandling;
import eu.startales.spacepixels.fits.ImageScaling;

import java.util.List;
import java.util.Locale;

/**
 * The conversion options of the command line, mapped to the API's preparation choices:
 * {@code --input-preparation convert|strict}, {@code --negative-values offset|clip} and
 * {@code --outliers stop|clip|preserve}. Conversion is on by default: ready 16-bit monochrome FITS folders run in
 * place, while XISF, compressed FITS, 32-bit FITS and colour FITS are converted to 16-bit monochrome first.
 */
public final class ConversionArguments {
    /** The option names, without the leading dashes. */
    public static final List<String> NAMES = List.of("input-preparation", "negative-values", "outliers");

    private ConversionArguments() { }

    /** {@code convert} (default) converts non-mono16 folders to a copy first; {@code strict} refuses them. */
    public static InputPreparationMode inputPreparation(String value) {
        return inputPreparation(value, InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO);
    }

    /** Parses {@code strict} or {@code convert}, falling back to {@code fallback} when omitted. */
    public static InputPreparationMode inputPreparation(String value, InputPreparationMode fallback) {
        if (value == null) return fallback;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "strict" -> InputPreparationMode.FAIL_IF_NOT_READY;
            case "convert" -> InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO;
            default -> throw new IllegalArgumentException("--input-preparation is convert or strict, not " + value + ".");
        };
    }

    /** {@code offset} (default) adds a common offset so negative values survive; {@code clip} sets them to zero. */
    public static NegativeValueHandling negativeValues(String value) {
        if (value == null) return NegativeValueHandling.ADD_OFFSET;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "offset" -> NegativeValueHandling.ADD_OFFSET;
            case "clip" -> NegativeValueHandling.CLIP_TO_ZERO;
            default -> throw new IllegalArgumentException("--negative-values is offset or clip, not " + value + ".");
        };
    }

    /**
     * {@code stop} (default) refuses values outside the conversion's headroom with a diagnostic; {@code clip} limits
     * them; {@code preserve} keeps every finite value at reduced precision.
     */
    public static ImageScaling.OutlierHandling outliers(String value) {
        if (value == null) return ImageScaling.OutlierHandling.REQUIRE_DECISION;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "stop" -> ImageScaling.OutlierHandling.REQUIRE_DECISION;
            case "clip" -> ImageScaling.OutlierHandling.CLIP_EXTREMES;
            case "preserve" -> ImageScaling.OutlierHandling.PRESERVE_ALL;
            default -> throw new IllegalArgumentException("--outliers is stop, clip or preserve, not " + value + ".");
        };
    }
}
