package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.detection.DataQualityAreas;
import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.preparation.PreparedFolders;
import eu.startales.spacepixels.skycatalog.GaiaRelease;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One session of a workspace: a subfolder holding calibrated frames, and the detection-ready folder made from it.
 * That folder is its latest completed {@code prepared_<timestamp>} subfolder, or the session folder itself when it
 * already directly holds aligned unsigned 16-bit monochrome frames ({@code frame_*.fit}); none until {@code prepare}
 * has run.
 */
final class WorkspaceSession {
    private final File source;
    private String start;
    private boolean startRead;
    /** Another session of the same exposures that counts instead of this one (set by the workspace), or null. */
    private String duplicateOf;

    WorkspaceSession(File source) {
        this.source = source;
    }

    /**
     * The first image's observation time and detector, which identify the frames (one exposure can hold several
     * detectors); null when unreadable.
     */
    String start() {
        if (!startRead) {
            startRead = true;
            File[] images = imageFiles(source);
            start = images.length == 0 ? null : exposure(images[0]);
        }
        return start;
    }

    /**
     * Every image's observation time and detector, as {@link #start} gives the first one's; an image without a time
     * counts by its file name, so it matches no other session's. Reads every header: for the sessions whose first
     * exposure is the same, which are rare.
     */
    java.util.Set<String> exposures() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (File image : imageFiles(source)) {
            String exposure = exposure(image);
            out.add(exposure != null ? exposure : "unread " + image.getAbsolutePath());
        }
        return out;
    }

    /** One image's observation time and detector, or null without a time. */
    private static String exposure(File image) {
        Map<String, String> header = headers(image);
        String time = clean(header.get("DATE-OBS"));
        String detector = clean(header.getOrDefault("DETPOS", header.get("CCDNUM")));
        return time == null ? null : time + (detector == null ? "" : " " + detector);
    }

    /** The session that counts instead of this one, or null. */
    String duplicateOf() { return duplicateOf; }

    void duplicateOf(String name) { duplicateOf = name; }

    /** The subfolder's name, which commands use to name the session. */
    String name() { return source.getName(); }

    /** The subfolder of calibrated frames. */
    File source() { return source; }

    /** Folders SpacePixels writes or reads beside the frames, which are never sessions themselves. */
    static boolean isOutputFolder(String name) {
        return name.startsWith("_") || name.startsWith(PreparedFolders.PREFIX) || name.startsWith("spacepixels_prepared_")
                || name.startsWith("detections_") || name.equals(DataQualityAreas.MASK_FOLDER);
    }

    /** The image files directly in a folder (FITS, compressed FITS, XISF), in name order. */
    static File[] imageFiles(File folder) {
        File[] files = folder.listFiles((dir, name) -> {
            String n = name.toLowerCase(Locale.ROOT);
            return n.endsWith(".fit") || n.endsWith(".fits") || n.endsWith(".fts") || n.endsWith(".fz") || n.endsWith(".xisf");
        });
        if (files == null) return new File[0];
        Arrays.sort(files);
        return files;
    }

    /** The detection-ready folder, or null before preparation. */
    File prepared() {
        return PreparedFolders.latest(source);
    }

    /** The prepared frames ({@code frame_*.fit}) in order; empty before preparation. */
    File[] preparedFrames() {
        return PreparedFolders.frames(prepared());
    }

    /** Detection report folders of the prepared session, oldest first. */
    List<File> reports() {
        File prepared = prepared();
        File[] runs = prepared == null ? null : prepared.listFiles(f -> f.isDirectory() && f.getName().startsWith("detections_")
                && new File(f, "report-data.json").isFile());
        if (runs == null) return List.of();
        Arrays.sort(runs);
        return List.of(runs);
    }

    /** The primary and image header cards of an image file (image cards win), without reading pixels. */
    static Map<String, String> headers(File file) {
        Map<String, String> merged = new HashMap<>();
        try (Fits fits = new Fits(file)) {
            for (int i = 0; i < 3; i++) {
                BasicHDU<?> hdu = fits.readHDU();
                if (hdu == null) break;
                merged.putAll(FitsInput.headerMap(hdu.getHeader()));
                if (hdu.getHeader().getIntValue("NAXIS", 0) >= 2 || hdu.getHeader().containsKey("ZIMAGE")) break;
            }
        } catch (Exception unreadable) {
            return Map.of();
        }
        return merged;
    }

    /**
     * What the inventory reports: the frames (count, time span, exposure, filter, detector, field centre), the
     * preparation, the products saved with the prepared session and their provenance, the masks, the excluded areas
     * and the detection reports, and the next step the session needs.
     */
    Map<String, Object> describe(int minimumFrames) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("name", name());
        File[] images = imageFiles(source);
        d.put("images", images.length);
        if (images.length > 0) {
            Map<String, String> first = headers(images[0]), last = headers(images[images.length - 1]);
            d.put("start", clean(first.get("DATE-OBS")));
            d.put("end", clean(last.get("DATE-OBS")));
            d.put("exposureSeconds", number(first.get("EXPTIME")));
            d.put("filter", clean(first.get("FILTER")));
            d.put("instrument", clean(first.get("INSTRUME")));
            d.put("detector", clean(first.get("DETPOS")));
            double[] centre = centre(first);
            if (centre != null) d.put("fieldCentre", Map.of("raDegrees", round(centre[0]), "decDegrees", round(centre[1])));
        }
        File prepared = prepared();
        int masks = 0;
        for (File folder : DataQualityAreas.maskFolders(prepared != null ? prepared : source)) {
            File[] files = folder.listFiles(File::isFile);
            masks = Math.max(masks, files == null ? 0 : files.length);
        }
        d.put("dataQualityMasks", masks);
        if (duplicateOf != null) {
            d.put("duplicateOf", duplicateOf);
            d.put("next", "none: the same exposures as " + duplicateOf);
            return d;
        }

        d.put("prepared", prepared == null ? null : source.toPath().relativize(prepared.toPath()).toString().replace('\\', '/'));
        int frames = preparedFrames().length;
        d.put("frames", prepared == null ? null : frames);
        String next;
        if (prepared == null) {
            next = images.length < minimumFrames ? "none: fewer than " + minimumFrames + " images" : "prepare";
        } else {
            Map<String, Object> products = products(prepared);
            d.put("products", products);
            ExcludedAreas areas = ExcludedAreas.load(prepared);
            d.put("excludedAreas", areas == null ? Map.of("drawn", 0, "derived", 0)
                    : Map.of("drawn", areas.areas().size() - areas.derivedCount(), "derived", areas.derivedCount(),
                    "percentOfFrame", round(areas.fraction() * 100)));
            var excludedFrames = eu.startales.spacepixels.detection.FrameExclusions.load(prepared);
            if (!excludedFrames.isEmpty()) d.put("excludedFrames", List.copyOf(excludedFrames.names()));
            List<Map<String, Object>> reports = new ArrayList<>();
            for (File report : reports()) reports.add(ReportSummary.of(report));
            d.put("reports", reports);
            if (solveNeeded(products)) next = "solve";
            else if (frames < minimumFrames) next = "none: fewer than " + minimumFrames + " frames";
            else if (reports.isEmpty()) next = "detect";
            else next = "done";
        }
        d.put("next", next);
        return d;
    }

    /**
     * Whether {@code solve} has work left, by the checks it makes itself from the saved products: no plate solution, a
     * sky catalogue missing, unreadable or without stars, no plate correction, or known-object predictions missing,
     * unreadable or saved from a failed fetch. (Its other check, predictions shallower than the session needs, reads the
     * frames and the catalogue, so only {@code solve} makes it.)
     */
    static boolean solveNeeded(Map<String, Object> products) {
        if (!Boolean.TRUE.equals(products.get("plateSolution"))) return true;
        if (!(products.get("skyCatalogue") instanceof Map<?, ?> sky) || sky.containsKey("problem")
                || !(sky.get("stars") instanceof Number stars) || stars.intValue() == 0) return true;
        if (!(products.get("plateCorrection") instanceof Map<?, ?> correction) || correction.containsKey("problem")) return true;
        GaiaRelease skyRelease = GaiaRelease.orDefault(sky.get("gaiaRelease") instanceof String s ? s : null);
        GaiaRelease corrRelease = GaiaRelease.orDefault(correction.get("gaiaRelease") instanceof String s ? s : null);
        if (skyRelease != corrRelease) return true;
        return !(products.get("solarSystem") instanceof Map<?, ?> known) || known.containsKey("problem") || "".equals(known.get("source"));
    }

    /** The saved sky products of the prepared session, with their provenance. */
    Map<String, Object> products(File prepared) {
        Map<String, Object> p = new LinkedHashMap<>();
        File[] frames = preparedFrames();
        boolean solved = false;
        for (File frame : frames) {
            if (headers(frame).containsKey("CTYPE1")) { solved = true; break; }
        }
        p.put("plateSolution", solved);
        Map<String, Object> sky = summary(new File(prepared, "sky_catalogue.json"),
                "gaiaRelease", "gaiaEpochYears", "starSource", "starMagnitudeLimit", "fetchedAtUtc");
        if (sky != null && !sky.containsKey("problem")) {
            GaiaRelease release = GaiaRelease.orDefault(sky.get("gaiaRelease") instanceof String s ? s : null);
            sky.putIfAbsent("gaiaRelease", release.code());
            sky.putIfAbsent("gaiaEpochYears", release.epochYears());
        }
        p.put("skyCatalogue", sky);
        Map<String, Object> corr = summary(new File(prepared, "plate_correction.json"),
                "gaiaRelease", "enabled", "beforeMedianPx");
        if (corr != null && !corr.containsKey("problem")) {
            GaiaRelease release = GaiaRelease.orDefault(corr.get("gaiaRelease") instanceof String s ? s : null);
            corr.putIfAbsent("gaiaRelease", release.code());
        }
        p.put("plateCorrection", corr);
        p.put("solarSystem", summary(new File(prepared, "solar_system.json"), "magnitudeLimit", "fetchedAtUtc", "source"));
        return p;
    }

    /** Chosen fields of a saved JSON product, or null when it is missing or unreadable. */
    private static Map<String, Object> summary(File file, String... fields) {
        if (!file.isFile()) return null;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, Object> s = new LinkedHashMap<>();
            for (String field : fields) {
                if (!root.has(field) || root.get(field).isJsonNull()) continue;
                var value = root.get(field);
                s.put(field, value.isJsonPrimitive() ? (value.getAsJsonPrimitive().isNumber() ? value.getAsDouble()
                        : value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean() : value.getAsString()) : value.toString());
            }
            if (root.has("bodies") && root.get("bodies").isJsonArray()) s.put("bodies", root.getAsJsonArray("bodies").size());
            if (root.has("stars") && root.get("stars").isJsonArray()) s.put("stars", root.getAsJsonArray("stars").size());
            return s;
        } catch (Exception unreadable) {
            return Map.of("problem", "unreadable");
        }
    }

    private static double[] centre(Map<String, String> header) {
        try {
            WcsCoordinateTransformer wcs = WcsCoordinateTransformer.fromHeader(header);
            if (wcs == null) return null;
            double w = Double.parseDouble(clean(header.getOrDefault("ZNAXIS1", header.get("NAXIS1"))));
            double h = Double.parseDouble(clean(header.getOrDefault("ZNAXIS2", header.get("NAXIS2"))));
            var sky = wcs.pixelToSky(w / 2, h / 2);
            return new double[]{sky.getRaDegrees(), sky.getDecDegrees()};
        } catch (RuntimeException unusable) {
            return null;
        }
    }

    static String clean(String value) {
        if (value == null) return null;
        String text = value.replace("'", "").trim();
        return text.isEmpty() ? null : text;
    }

    private static Double number(String value) {
        try { return value == null ? null : Double.valueOf(clean(value)); } catch (NumberFormatException none) { return null; }
    }

    static double round(double value) {
        return Math.round(value * 10000) / 10000.0;
    }
}
