package eu.startales.spacepixels.testsupport;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

/** Writes small MPC Isolated Tracklet Files in the MPC's 80-column format, so the checks run without a download. */
public final class ItfFixture {
    private ItfFixture() { }

    /** A gzipped file of the given tracklets; without any it holds none. */
    @SafeVarargs
    public static Path archive(Path file, List<String>... tracklets) throws IOException {
        try (var out = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(file)), StandardCharsets.US_ASCII)) {
            for (var tracklet : tracklets) for (String line : tracklet) out.write(line + "\n");
        }
        return file;
    }

    /**
     * A tracklet of three observations over an hour around {@code middle}, at the place there (degrees) and moving at the
     * rates given (arcseconds per hour, RA scaled by cos Dec).
     */
    public static List<String> tracklet(String id, Instant middle, double ra, double dec, double raRate, double decRate) {
        return List.of(line(id, middle, ra, dec, raRate, decRate, -0.5), line(id, middle, ra, dec, raRate, decRate, 0),
                line(id, middle, ra, dec, raRate, decRate, 0.5));
    }

    private static String line(String id, Instant middle, double ra, double dec, double raRate, double decRate, double hours) {
        var at = middle.plusMillis(Math.round(hours * 3_600_000)).atOffset(ZoneOffset.UTC);
        double day = at.getDayOfMonth() + at.toLocalTime().toNanoOfDay() / 86_400e9;
        double raHours = (((ra + raRate * hours / 3600 / Math.cos(Math.toRadians(dec))) % 360 + 360) % 360) / 15;
        double decNow = dec + decRate * hours / 3600, size = Math.abs(decNow);
        int rh = (int) raHours, rm = (int) ((raHours - rh) * 60), dd = (int) size, dm = (int) ((size - dd) * 60);
        return String.format(Locale.ROOT, "%-12s  C%04d %02d %08.5f %02d %02d %06.3f%c%02d %02d %05.2f         %-6s      %3s",
                "     " + id, at.getYear(), at.getMonthValue(), day, rh, rm, ((raHours - rh) * 60 - rm) * 60,
                decNow < 0 ? '-' : '+', dd, dm, ((size - dd) * 60 - dm) * 60, "21.5 V", "W84");
    }
}
