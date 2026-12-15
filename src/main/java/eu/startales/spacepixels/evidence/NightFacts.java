package eu.startales.spacepixels.evidence;

import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.util.SkyMath;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a night's evidence pictures say about the night: its UTC date and times, how many of its frames were used, the
 * band and detector from the frames' header, and the pixel scale and the directions of north and east from its plate
 * solution. The command line's evidence packs and the Asteroids &amp; Comets window describe their nights with it.
 */
public final class NightFacts {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC);

    private NightFacts() { }

    /**
     * Describes a night.
     *
     * @param first  the first frame's time on the object's path
     * @param last   the last frame's time on the object's path
     * @param total  the frames on the path
     * @param used   the frames the pictures were made from
     * @param header the header of a frame of the night, or null
     * @param wcs    the night's plate solution, or null: then no scale bar and no compass
     * @param points the object's positions in the frames used
     * @param trio   the night's three stacks
     */
    public static EvidencePictures.Night of(Instant first, Instant last, int total, int used, Map<String, String> header,
                                            WcsCoordinateTransformer wcs, List<MotionStacks.Point> points, MotionStacks.Trio trio) {
        String date = DAY.format(first);
        if (!date.equals(DAY.format(last))) date += "/" + MONTH_DAY.format(last);
        String startTime = TIME.format(first), endTime = TIME.format(last);
        String times = startTime.equals(endTime) ? startTime + " UTC" : startTime + "–" + endTime + " UTC";
        String frames = used == total
                ? total + (total == 1 ? " frame" : " frames")
                : used + " of " + total + " frames";
        String band = filter(header);
        String detector = header == null ? null : header.get("DETPOS") != null ? clean(header.get("DETPOS")) : clean(header.get("CCDNAME"));
        double scale = Double.NaN;
        double[] north = null, east = null;
        if (wcs != null && !points.isEmpty()) {
            var mid = points.get(points.size() / 2);
            var sky = wcs.pixelToSky(mid.x(), mid.y());
            var right = wcs.pixelToSky(mid.x() + 1, mid.y());
            scale = SkyMath.separationArcsec(sky.getRaDegrees(), sky.getDecDegrees(), right.getRaDegrees(), right.getDecDegrees());
            double step = 10 / 3600.0;
            double[] n = wcs.skyToPixel(sky.getRaDegrees(), sky.getDecDegrees() + step);
            double[] e = wcs.skyToPixel(sky.getRaDegrees() + step / Math.cos(Math.toRadians(sky.getDecDegrees())), sky.getDecDegrees());
            if (n != null && e != null) {
                north = new double[]{n[0] - mid.x(), n[1] - mid.y()};
                east = new double[]{e[0] - mid.x(), e[1] - mid.y()};
            }
        }
        return new EvidencePictures.Night(date, times, frames, band, detector, trio, scale, north, east);
    }

    private static String clean(String value) {
        if (value == null) return null;
        String v = value.replace("'", "").strip();
        return v.isEmpty() ? null : v;
    }

    /** The filter a frame was taken through: the first word of its FITS FILTER card, or null when the header has none. */
    public static String filter(Map<String, String> header) {
        return header == null ? null : firstWord(header.get("FILTER"));
    }

    private static String firstWord(String value) {
        String v = clean(value);
        return v == null ? null : v.split("\\s+")[0];
    }
}
