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

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * The bright stars bundled with SpacePixels, for sky views drawn without a network: 119,625 stars of the HYG database
 * v4.1 (Hipparcos, Yale Bright Star and Gliese catalogues; CC BY-SA 4.0, see NOTICE.txt), with J2000 positions, visual
 * magnitudes, B−V colours and proper names, brightest first. Complete to about magnitude 8; fainter stars are only
 * partly included. Read once, on first use.
 */
final class BrightStars {
    /** One star: J2000 right ascension and declination in degrees, visual magnitude, B−V (NaN when unknown) and its proper name or null. */
    public record Star(double ra, double dec, double magnitude, double colourIndex, String name) { }

    /** The magnitude to which the bundled stars are complete. */
    public static final double COMPLETE_TO_MAGNITUDE = 8.0;

    private static final String DATA = "sky/bright-stars.bin.gz";
    private static final String NAMES = "sky/bright-star-names.txt";
    private static volatile BrightStars instance;

    private final Star[] stars;

    private BrightStars(Star[] stars) {
        this.stars = stars;
    }

    /** The bundled stars, read on first use. */
    public static BrightStars get() {
        BrightStars stars = instance;
        if (stars == null) {
            synchronized (BrightStars.class) {
                stars = instance;
                if (stars == null) {
                    try {
                        stars = read();
                    } catch (IOException failure) {
                        throw new IllegalStateException("The bundled bright stars cannot be read", failure);
                    }
                    instance = stars;
                }
            }
        }
        return stars;
    }

    /** How many stars there are. */
    public int size() {
        return stars.length;
    }

    /** The stars at or brighter than {@code magnitude}, brightest first. */
    public List<Star> brighterThan(double magnitude) {
        return Arrays.asList(stars).subList(0, count(magnitude));
    }

    /** The stars at or brighter than {@code magnitude} within {@code radiusDegrees} of a direction, brightest first. */
    public List<Star> near(double ra, double dec, double radiusDegrees, double magnitude) {
        double cosRadius = Math.cos(Math.toRadians(Math.min(180, radiusDegrees)));
        double sinDec = Math.sin(Math.toRadians(dec)), cosDec = Math.cos(Math.toRadians(dec));
        List<Star> found = new ArrayList<>();
        int count = count(magnitude);
        for (int i = 0; i < count; i++) {
            Star star = stars[i];
            double starDec = Math.toRadians(star.dec);
            double cos = sinDec * Math.sin(starDec) + cosDec * Math.cos(starDec) * Math.cos(Math.toRadians(star.ra - ra));
            if (cos >= cosRadius) found.add(star);
        }
        return found;
    }

    /** The number of stars at or brighter than {@code magnitude}. */
    private int count(double magnitude) {
        int low = 0, high = stars.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (stars[middle].magnitude <= magnitude) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    private static BrightStars read() throws IOException {
        String[] names;
        int count;
        Star[] stars;
        try (InputStream raw = open(DATA); DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(raw)))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!"HYG1".equals(new String(magic, StandardCharsets.US_ASCII))) throw new IOException("Not a bright-star file");
            count = in.readInt();
            names = readNames(count);
            stars = new Star[count];
            for (int i = 0; i < count; i++) {
                double ra = in.readInt() / 1e6, dec = in.readInt() / 1e6, magnitude = in.readShort() / 100.0;
                short ci = in.readShort();
                stars[i] = new Star(ra, dec, magnitude, ci == Short.MIN_VALUE ? Double.NaN : ci / 1000.0, names[i]);
            }
        }
        return new BrightStars(stars);
    }

    private static String[] readNames(int count) throws IOException {
        String[] names = new String[count];
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(open(NAMES), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                int index = Integer.parseInt(line.substring(0, tab));
                if (index >= 0 && index < count) names[index] = line.substring(tab + 1);
            }
        }
        return names;
    }

    private static InputStream open(String name) throws IOException {
        InputStream in = BrightStars.class.getResourceAsStream(name);
        if (in == null) throw new IOException("Missing resource " + name);
        return in;
    }
}
