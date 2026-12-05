/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.fits;

import io.github.ppissias.jtransient.core.DataArea;

import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;

/**
 * The display stretch as a lookup table: the 16-bit stretched value and 8-bit grey level (0 to 255) of every 16-bit
 * value of one channel.
 *
 * <p>Every stretch algorithm maps a pixel through a function of its value and of whole-frame statistics (the
 * histogram percentiles, the mean, or the smallest and largest value after each iteration). The histogram holds all
 * of them, so the table gives the exact 16-bit values and 8-bit grey levels that {@link FitsVisualizationRenderer}
 * produces, while a stretch change costs a pass over 65,536 values instead of over every pixel of every frame.</p>
 */
public final class DisplayStretch {

    /** Number of 16-bit values; tables and histograms are indexed by {@code value - Short.MIN_VALUE}. */
    public static final int VALUES = 65536;

    /** Up to this Stretch Strength the asinh curve's factor is the setting itself. */
    private static final int ASINH_LINEAR_STRENGTH = 50;
    /** The asinh curve's factor at the largest Stretch Strength; beyond it real frames only lose contrast. */
    private static final double ASINH_LARGEST_FACTOR = 5000;

    private DisplayStretch() {
    }

    /**
     * The factor of the asinh curve for a Stretch Strength setting: the setting itself up to 50, then the same ratio
     * per step (about 10 %) up to 5000 at the largest setting. The useful factors span several decades, which even
     * steps could not cover on one slider; settings up to 50 keep the curve they have always had.
     */
    static double asinhFactor(int strength) {
        if (strength <= ASINH_LINEAR_STRENGTH) {
            return Math.max(1.0, strength);
        }
        int largest = StretchAlgorithm.ASINH.getSecondaryMaximum();
        double share = (Math.min(strength, largest) - ASINH_LINEAR_STRENGTH) / (double) (largest - ASINH_LINEAR_STRENGTH);
        return ASINH_LINEAR_STRENGTH * Math.pow(ASINH_LARGEST_FACTOR / ASINH_LINEAR_STRENGTH, share);
    }

    /**
     * The asinh curve of a Stretch Strength setting (1 to 100, as {@link #asinhFactor}): a value between the black
     * point (0) and the white point (1) as a display value from 0 to 1. Shared by the viewers' Asinh stretch and the
     * Board window's cut-outs, so a strength looks the same in both.
     */
    public static double asinhCurve(double normalized, int strength) {
        double factor = asinhFactor(strength);
        return asinh(normalized * factor) / asinh(factor);
    }

    /** Full-range linear display, matching the Image Stretch editor's original preview; no histogram rescaling. */
    public static byte[] linearLookupTable() {
        byte[] table = new byte[VALUES];
        for (int value = 0; value < VALUES; value++) {
            table[value] = (byte) (value >>> 8);
        }
        return table;
    }

    /** Histogram of one channel, indexed by {@code value - Short.MIN_VALUE}. */
    public static int[] histogram(short[] data) {
        int[] histogram = new int[VALUES];
        for (short value : data) {
            histogram[value - Short.MIN_VALUE]++;
        }
        return histogram;
    }

    /** Histogram of one 2D channel, indexed by {@code value - Short.MIN_VALUE}. */
    public static int[] histogram(short[][] data) {
        int[] histogram = new int[VALUES];
        for (short[] row : data) {
            for (short value : row) {
                histogram[value - Short.MIN_VALUE]++;
            }
        }
        return histogram;
    }

    /**
     * Histogram of valid (non-fill) pixels in a 2D channel, excluding registration fill
     * ({@code value <= DataArea.FILL_THRESHOLD}) so empty borders do not skew percentile stretches. Falls back to all
     * pixels if no valid pixel is present.
     */
    public static int[] validHistogram(short[][] data) {
        int[] histogram = new int[VALUES];
        long valid = 0;
        for (short[] row : data) {
            for (short value : row) {
                if (value > DataArea.FILL_THRESHOLD) {
                    histogram[value - Short.MIN_VALUE]++;
                    valid++;
                }
            }
        }
        return valid > 0 ? histogram : histogram(data);
    }

    /**
     * Renders a 16-bit signed monochrome 2D cutout using a 65,536-entry grey lookup table from
     * {@link #lookupTable} or {@link #linearLookupTable}. Registration fill pixels
     * ({@code value <= DataArea.FILL_THRESHOLD}) are drawn black.
     */
    public static BufferedImage createDisplayImage(short[][] imageData, byte[] lookupTable) {
        int height = imageData.length;
        int width = imageData[0].length;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        WritableRaster raster = image.getRaster();
        int[] rowPixels = new int[width];
        for (int y = 0; y < height; y++) {
            short[] row = imageData[y];
            for (int x = 0; x < width; x++) {
                short raw = row[x];
                rowPixels[x] = raw <= DataArea.FILL_THRESHOLD ? 0 : (lookupTable[raw - Short.MIN_VALUE] & 0xFF);
            }
            raster.setSamples(0, y, width, 1, 0, rowPixels);
        }
        return image;
    }

    /** Stretched 16-bit FITS value of every input value of a channel with this histogram. */
    public static short[] stretchedValues(int[] histogram, StretchAlgorithm algorithm, int primary, int secondary) {
        long pixels = 0;
        for (int count : histogram) {
            pixels += count;
        }
        switch (algorithm) {
            case ENHANCE_HIGH:
                return enhanceHigh(histogram, primary, secondary);
            case EXTREME:
                return extreme(histogram, pixels, primary, secondary);
            case ASINH:
                return asinh(histogram, pixels, primary, secondary);
            case ENHANCE_LOW:
            default:
                return enhanceLow(histogram, primary, secondary);
        }
    }

    /** Grey level of every value of a channel with this histogram, stretched as the renderer stretches it. */
    public static byte[] lookupTable(int[] histogram, StretchAlgorithm algorithm, int primary, int secondary) {
        short[] stretched = stretchedValues(histogram, algorithm, primary, secondary);
        byte[] table = new byte[VALUES];
        for (int index = 0; index < VALUES; index++) {
            int absValue = stretched[index] + Short.MAX_VALUE + 1;
            if (absValue > 2 * Short.MAX_VALUE) {
                absValue = 2 * Short.MAX_VALUE;
            }
            float intensity = ((float) absValue) / (2 * (float) Short.MAX_VALUE);
            // As java.awt.Color(float, float, float) rounds a component.
            table[index] = (byte) (int) (intensity * 255 + 0.5);
        }
        return table;
    }

    private static short[] identity() {
        short[] values = new short[VALUES];
        for (int index = 0; index < VALUES; index++) {
            values[index] = (short) (index + Short.MIN_VALUE);
        }
        return values;
    }

    private static short[] enhanceHigh(int[] histogram, int intensity, int iterations) {
        short[] values = identity();
        for (int iteration = 0; iteration < iterations; iteration++) {
            short minimumValue = Short.MAX_VALUE;
            for (int index = 0; index < VALUES; index++) {
                int absValue = values[index] - Short.MIN_VALUE;
                float newValue = (float) absValue * (1 + ((float) intensity / 100));
                newValue = newValue - Short.MAX_VALUE;
                values[index] = newValue > Short.MAX_VALUE ? Short.MAX_VALUE : (short) newValue;
                if (histogram[index] > 0 && minimumValue > values[index]) {
                    minimumValue = values[index];
                }
            }
            int minimumValueDistanceFromZero = Math.min(minimumValue - Short.MIN_VALUE, 2 * Short.MAX_VALUE);
            for (int index = 0; index < VALUES; index++) {
                values[index] = (short) (values[index] - minimumValueDistanceFromZero);
            }
        }
        return values;
    }

    private static short[] enhanceLow(int[] histogram, int intensity, int iterations) {
        short[] values = identity();
        for (int iteration = 0; iteration < iterations; iteration++) {
            short minimumValue = Short.MAX_VALUE;
            short maximumValue = Short.MIN_VALUE;
            for (int index = 0; index < VALUES; index++) {
                int absValue = values[index] - Short.MIN_VALUE;
                float scale = 1 - (((float) absValue) / (2 * (float) Short.MAX_VALUE));
                float newValue = (float) absValue * (1 + (((float) intensity / 100) * scale));
                newValue = newValue - Short.MAX_VALUE;
                values[index] = newValue > Short.MAX_VALUE ? Short.MAX_VALUE : (short) newValue;
                if (histogram[index] > 0) {
                    minimumValue = (short) Math.min(minimumValue, values[index]);
                    maximumValue = (short) Math.max(maximumValue, values[index]);
                }
            }
            int minimumValueDistanceFromZero = Math.min(minimumValue - Short.MIN_VALUE, 2 * Short.MAX_VALUE);
            int maximumValueDistanceFromMax = Math.min(Short.MAX_VALUE - maximumValue, 2 * Short.MAX_VALUE);
            float stretchCoefficient = 1 + (((float) maximumValueDistanceFromMax) / (2 * (float) Short.MAX_VALUE));
            for (int index = 0; index < VALUES; index++) {
                int absValue = values[index] - Short.MIN_VALUE - minimumValueDistanceFromZero;
                float newValue = ((float) absValue) * stretchCoefficient;
                newValue = newValue - Short.MAX_VALUE;
                values[index] = newValue > Short.MAX_VALUE ? Short.MAX_VALUE : (short) newValue;
            }
        }
        return values;
    }

    private static short[] extreme(int[] histogram, long pixels, int threshold, int intensity) {
        long allPixelSumValue = 0;
        for (int index = 0; index < VALUES; index++) {
            allPixelSumValue += (long) index * histogram[index];
        }
        float averageNoiseLevel = ((float) allPixelSumValue) / (float) pixels;
        short[] values = identity();
        float brightValue = (((float) intensity) / 20) * (2 * (float) Short.MAX_VALUE) - Short.MAX_VALUE;
        short bright = brightValue > Short.MAX_VALUE ? Short.MAX_VALUE : (short) brightValue;
        for (int index = 0; index < VALUES; index++) {
            if (index >= averageNoiseLevel + 10 * threshold) {
                values[index] = bright;
            }
        }
        return values;
    }

    private static short[] asinh(int[] histogram, long pixels, int blackPointPercent, int stretchStrength) {
        int blackPointValue = percentile(histogram, pixels, blackPointPercent / 100.0);
        int whitePointValue = percentile(histogram, pixels, 0.999);
        if (whitePointValue <= blackPointValue) {
            whitePointValue = blackPointValue + 1;
        }
        double usableRange = whitePointValue - blackPointValue;
        short[] values = new short[VALUES];
        for (int index = 0; index < VALUES; index++) {
            double normalizedValue = Math.max(0.0, Math.min(1.0, (index - blackPointValue) / usableRange));
            double stretchedValue = asinhCurve(normalizedValue, stretchStrength);
            long unsignedValue = Math.round(stretchedValue * ((2.0 * Short.MAX_VALUE) + 1.0));
            unsignedValue = Math.max(0, Math.min((2 * Short.MAX_VALUE) + 1, unsignedValue));
            values[index] = (short) (unsignedValue + Short.MIN_VALUE);
        }
        return values;
    }

    private static double asinh(double value) {
        return Math.log(value + Math.sqrt((value * value) + 1.0));
    }

    private static int percentile(int[] histogram, long totalPixels, double percentile) {
        if (totalPixels <= 0) {
            return 0;
        }
        long targetCount = Math.max(0L, Math.min(totalPixels - 1, (long) Math.floor((totalPixels - 1) * percentile)));
        long runningCount = 0;
        for (int value = 0; value < histogram.length; value++) {
            runningCount += histogram[value];
            if (runningCount > targetCount) {
                return value;
            }
        }
        return histogram.length - 1;
    }
}
