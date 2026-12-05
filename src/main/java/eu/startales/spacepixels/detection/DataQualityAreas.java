package eu.startales.spacepixels.detection;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;

import java.io.File;
import java.io.IOException;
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
 * Derives a session's excluded areas from the data-quality masks of its frames, such as the DECam Community Pipeline's
 * {@code ood} masks: the chip-edge band and saturated stars with their bleed trails, joined over every frame in the
 * pixels of the aligned session. Only fixed sensor problems and blooming count; masks of cosmic rays, transients or
 * streaks are never used, since they can mark the moving objects themselves. Interior bad pixels and columns are
 * left out too: the pipeline has interpolated them, and the drift between frames would spread them widely.
 *
 * <p>Each frame's mask is placed in the aligned frames either through the registration SpacePixels' Siril
 * preparation recorded ({@code preparation.json} beside the aligned folder), or through the mask's own sky solution
 * and the session's plate solution. The result is saved as derived areas next to the user's drawn ones.
 */
public final class DataQualityAreas {
    /** The folder holding the masks: beside the frames or up to three folders above them. */
    public static final String MASK_FOLDER = "dq_masks";
    /** Pixels added beyond the flagged chip-edge band, for the blurred edge the masks do not flag. */
    static final int EDGE_MARGIN = 8;
    /** Smallest widening of saturated areas; otherwise one star width (the frames' FWHM header). */
    static final int MIN_WIDENING = 3;
    /** DECam data-quality values used: 1 bad pixel (only its band at the chip edge), 3 saturated, 4 next to saturated. */
    private static final int BAD = 1, SATURATED = 3, SATURATION_RIM = 4;
    private static final int GRID = 32;

    /** Stateless. */
    private DataQualityAreas() { }

    /**
     * What a derivation did, for the user: the session's areas afterwards (null when none were derived), how many
     * frames had a mask, and a message saying what was excluded and how to review it, or why nothing was.
     */
    public record Outcome(ExcludedAreas areas, int framesWithMasks, int frames, String message) { }

    /**
     * Derives the session's areas when masks exist for its frames and they were not applied before, and saves them.
     * Null when there is nothing to do: no mask folder, no matching masks, or masks applied before (recorded in the
     * saved areas, or derived areas saved before that record existed). Frames must be the session's (aligned, equally
     * sized) frames. Once applied, the masks are not applied again, even when the user removed the derived areas.
     */
    public static Outcome apply(File sessionFolder, FitsFileInformation[] frames) throws IOException {
        if (sessionFolder == null || frames == null || frames.length == 0) return null;
        ExcludedAreas existing = ExcludedAreas.load(sessionFolder);
        if (existing != null && (existing.masksApplied() || existing.derivedCount() > 0)) return null;
        Outcome outcome = derive(sessionFolder, frames, existing);
        if (outcome != null && outcome.areas() != null) ExcludedAreas.save(sessionFolder, outcome.areas());
        return outcome;
    }

    /**
     * Derives the areas again from the masks, whether or not they were applied before, replacing the derived areas of
     * {@code current} and keeping the drawn ones; nothing is saved (the session saves what it is given). Null when
     * there is no mask folder or no mask matches the frames. For Preview Frame's Refresh from masks.
     */
    public static Outcome refresh(File sessionFolder, FitsFileInformation[] frames, ExcludedAreas current) throws IOException {
        if (sessionFolder == null || frames == null || frames.length == 0) return null;
        return derive(sessionFolder, frames, current);
    }

    /** The derivation shared by {@link #apply} and {@link #refresh}, on top of {@code existing}; saves nothing. */
    private static Outcome derive(File sessionFolder, FitsFileInformation[] frames, ExcludedAreas existing) throws IOException {
        List<File> folders = maskFolders(sessionFolder);
        if (folders.isEmpty()) return null;
        Map<String, File> masks = indexMasks(folders);
        if (masks.isEmpty()) return null;
        int width = frames[0].getSizeWidth(), height = frames[0].getSizeHeight();
        Map<FitsFileInformation, File> matched = new LinkedHashMap<>();
        for (FitsFileInformation frame : frames) {
            File mask = masks.get(key(frame.getFitsHeader()));
            if (mask != null) matched.put(frame, mask);
        }
        if (matched.isEmpty()) return null;

        Map<String, double[]> registration = registration(sessionFolder);
        boolean registered = matched.keySet().stream().allMatch(f -> registration.containsKey(f.getFileName()));
        WcsCoordinateTransformer sessionSky = null;
        if (!registered) {
            var solution = WcsSolutionResolver.resolve(null, frames, PlateSolutionCorrection.load(sessionFolder));
            sessionSky = solution == null ? null : solution.getTransformer();
            if (sessionSky == null) {
                return new Outcome(null, matched.size(), frames.length, "Data-quality masks were found for "
                        + matched.size() + " of " + frames.length + " frames, but they cannot be placed in the aligned frames: "
                        + "the session has no record of its alignment and no plate solution. Plate solve the session, then "
                        + "use Refresh from masks in Preview Frame, Excluded areas (or import it again).");
            }
        }

        boolean[] saturated = new boolean[width * height];
        int[] edges = new int[4]; // left, right, bottom, top extents in aligned pixels
        int placed = 0;
        for (Map.Entry<FitsFileInformation, File> entry : matched.entrySet()) {
            io.github.ppissias.jtransient.execution.CancellationScope.check();
            Mask mask = Mask.read(entry.getValue());
            Placement place = registered ? Placement.homography(registration.get(entry.getKey().getFileName()))
                    : Placement.sky(mask.sky, sessionSky);
            if (place == null) continue;
            placed++;
            Grid grid = new Grid(place, mask.width, mask.height);
            mark(mask, grid, saturated, width, height);
            extendEdges(mask, grid, edges, width, height);
        }
        if (placed == 0) {
            return new Outcome(null, matched.size(), frames.length, "Data-quality masks were found for "
                    + matched.size() + " of " + frames.length + " frames, but none of the masks have a sky solution "
                    + "to place them in the aligned frames.");
        }

        int widening = widening(frames);
        List<ExcludedArea> derived = new ArrayList<>(edgeStrips(edges, width, height));
        List<ExcludedArea> stars = boxes(dilate(saturated, width, height, widening), width, height);
        for (ExcludedArea box : stars) if (!insideStrips(box, edges, width, height)) derived.add(box);
        ExcludedAreas base = existing != null && existing.fits(width, height) ? existing : ExcludedAreas.none(width, height);
        ExcludedAreas result = base.withDerived(derived).withMasksApplied();
        long starCount = derived.size() - edgeStrips(edges, width, height).size();
        String message = String.format(Locale.ROOT, "Data-quality masks were found for %d of %d frames and placed %s. "
                        + "Excluded from detection: the chip edges (left %d, right %d, bottom %d, top %d pixels, including the "
                        + "drift between frames and an %d-pixel margin) and %d saturated stars and bleed trails, widened by %d "
                        + "pixels; %.1f%% of the frame with your own areas.%s Review them in Preview Frame, Excluded areas.",
                matched.size(), frames.length, registered ? "through the alignment's registration" : "through the plate solutions",
                edges[0], edges[1], edges[2], edges[3], EDGE_MARGIN, starCount, widening, result.fraction() * 100,
                base.isEmpty() ? "" : " Your " + base.areas().size() + " drawn areas are kept.");
        return new Outcome(result, matched.size(), frames.length, message);
    }

    /** The {@value #MASK_FOLDER} folders beside the session and up to three folders above it. */
    public static List<File> maskFolders(File sessionFolder) {
        List<File> folders = new ArrayList<>();
        File folder = sessionFolder.getAbsoluteFile();
        for (int level = 0; level <= 3 && folder != null; level++, folder = folder.getParentFile()) {
            File candidate = new File(folder, MASK_FOLDER);
            if (candidate.isDirectory()) folders.add(candidate);
        }
        return folders;
    }

    /** Masks of a known format by frame key (exposure number and detector); the nearest folder wins. */
    static Map<String, File> indexMasks(List<File> folders) throws IOException {
        Map<String, File> masks = new HashMap<>();
        for (File folder : folders) {
            File[] files = folder.listFiles((dir, name) -> {
                String lower = name.toLowerCase(Locale.ROOT);
                return lower.endsWith(".fits") || lower.endsWith(".fit") || lower.endsWith(".fits.fz") || lower.endsWith(".fz");
            });
            if (files == null) continue;
            Arrays.sort(files);
            for (File file : files) {
                Map<String, String> header = headers(file);
                if (!isDecamMask(header)) continue;
                String key = key(header);
                if (key != null) masks.putIfAbsent(key, file);
            }
        }
        return masks;
    }

    /** True for a DECam Community Pipeline data-quality mask (PRODTYPE dqmask). */
    static boolean isDecamMask(Map<String, String> header) {
        return "dqmask".equalsIgnoreCase(clean(header.get("PRODTYPE"))) && "DECam".equalsIgnoreCase(clean(header.get("INSTRUME")));
    }

    /** A frame's or mask's identity: exposure number and detector position, or null without them. */
    static String key(Map<String, String> header) {
        String exposure = clean(header.get("EXPNUM"));
        String detector = clean(header.get("DETPOS"));
        if (detector == null) detector = clean(header.get("CCDNUM"));
        return exposure == null || detector == null ? null : exposure + "/" + detector;
    }

    /** The primary and image headers of a FITS file (image cards win), without reading pixels. */
    private static Map<String, String> headers(File file) {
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
     * A frame's star width from its FWHM header card's value, in pixels: the value when it is a number from 0.5 to 30
     * (exclusive), else NaN. Shared with the Board window, which reads one frame's card.
     */
    public static double fwhmCard(String value) {
        try {
            String text = clean(value);
            if (text == null) return Double.NaN;
            double fwhm = Double.parseDouble(text);
            return fwhm > 0.5 && fwhm < 30 ? fwhm : Double.NaN;
        } catch (NumberFormatException notANumber) {
            return Double.NaN;
        }
    }

    private static String clean(String value) {
        if (value == null) return null;
        String text = value.replace("'", "").trim();
        if (text.endsWith(".0")) text = text.substring(0, text.length() - 2);
        return text.isEmpty() ? null : text;
    }

    /**
     * The source-to-aligned registration of each aligned frame by file name, from {@code preparation.json} inside
     * the session folder (or beside it for legacy layouts); empty when there is none.
     */
    static Map<String, double[]> registration(File sessionFolder) {
        Map<String, double[]> result = new HashMap<>();
        File folder = sessionFolder.getAbsoluteFile();
        File manifest = new File(folder, "preparation.json");
        if (!manifest.isFile() && folder.getParentFile() != null) {
            manifest = new File(folder.getParentFile(), "preparation.json");
        }
        if (!manifest.isFile()) return result;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(manifest.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("frames")) return result;
            for (JsonElement element : root.getAsJsonArray("frames")) {
                JsonObject frame = element.getAsJsonObject();
                if (!frame.has("output") || !frame.has("sourceToAligned") || !frame.get("sourceToAligned").isJsonArray()) continue;
                JsonArray values = frame.getAsJsonArray("sourceToAligned");
                if (values.size() != 9) continue;
                double[] h = new double[9];
                for (int i = 0; i < 9; i++) h[i] = values.get(i).getAsDouble();
                String output = frame.get("output").getAsString().replace('\\', '/');
                result.put(output.substring(output.lastIndexOf('/') + 1), h);
            }
        } catch (IOException | RuntimeException unreadable) {
            return Map.of();
        }
        return result;
    }

    /** The frames' median FWHM header in pixels, or 4 when they have none. */
    public static double starWidth(FitsFileInformation[] frames) {
        double fwhm = medianFwhm(frames);
        return Double.isNaN(fwhm) ? 4 : fwhm;
    }

    /** Star width for widening saturated areas: the frames' median FWHM header, at least {@value #MIN_WIDENING}. */
    static int widening(FitsFileInformation[] frames) {
        double fwhm = medianFwhm(frames);
        return Double.isNaN(fwhm) ? MIN_WIDENING : Math.max(MIN_WIDENING, (int) Math.round(fwhm));
    }

    /** The median of the frames' plausible FWHM header values (0.5 to 30 px), or NaN without any. */
    private static double medianFwhm(FitsFileInformation[] frames) {
        List<Double> values = new ArrayList<>();
        for (FitsFileInformation frame : frames) {
            double fwhm = fwhmCard(frame.getFitsHeader().get("FWHM"));
            if (!Double.isNaN(fwhm)) values.add(fwhm);
        }
        if (values.isEmpty()) return Double.NaN;
        values.sort(Double::compare);
        return values.get(values.size() / 2);
    }

    /** Marks the aligned pixels of the mask's saturated pixels and their rim. */
    private static void mark(Mask mask, Grid grid, boolean[] saturated, int width, int height) {
        for (int y = 0; y < mask.height; y++) {
            int[] row = mask.values[y];
            for (int x = 0; x < mask.width; x++) {
                if (row[x] != SATURATED && row[x] != SATURATION_RIM) continue;
                double[] p = grid.map(x, y);
                int ax = (int) Math.round(p[0]), ay = (int) Math.round(p[1]);
                if (ax >= 0 && ay >= 0 && ax < width && ay < height) saturated[ay * width + ax] = true;
            }
        }
    }

    /**
     * Widens the edge extents by where this mask's chip-edge band (plus the margin) lands in the aligned frames: the
     * band's inner boundary is mapped along each edge, and the extent is its farthest point.
     */
    private static void extendEdges(Mask mask, Grid grid, int[] edges, int width, int height) {
        int[] band = mask.edgeBand();
        double left = band[0] + EDGE_MARGIN - 0.5, right = mask.width - band[1] - EDGE_MARGIN - 0.5;
        double bottom = band[2] + EDGE_MARGIN - 0.5, top = mask.height - band[3] - EDGE_MARGIN - 0.5;
        for (int y = 0; y <= mask.height; y += 16) {
            double[] l = grid.map(left, y), r = grid.map(right, y);
            edges[0] = Math.max(edges[0], clamp((int) Math.ceil(l[0]), width));
            edges[1] = Math.max(edges[1], clamp(width - (int) Math.floor(r[0]) - 1, width));
        }
        for (int x = 0; x <= mask.width; x += 16) {
            double[] b = grid.map(x, bottom), t = grid.map(x, top);
            edges[2] = Math.max(edges[2], clamp((int) Math.ceil(b[1]), height));
            edges[3] = Math.max(edges[3], clamp(height - (int) Math.floor(t[1]) - 1, height));
        }
    }

    private static int clamp(int value, int limit) {
        return Math.max(0, Math.min(limit, value));
    }

    /** The four edge strips as rectangles; empty ones are left out. */
    static List<ExcludedArea> edgeStrips(int[] edges, int width, int height) {
        List<ExcludedArea> strips = new ArrayList<>();
        if (edges[0] > 0) strips.add(new ExcludedArea(0, 0, edges[0], height));
        if (edges[1] > 0) strips.add(new ExcludedArea(width - edges[1], 0, edges[1], height));
        if (edges[2] > 0) strips.add(new ExcludedArea(0, 0, width, edges[2]));
        if (edges[3] > 0) strips.add(new ExcludedArea(0, height - edges[3], width, edges[3]));
        return strips;
    }

    private static boolean insideStrips(ExcludedArea box, int[] edges, int width, int height) {
        return box.x() + box.width() <= edges[0] || box.x() >= width - edges[1]
                || box.y() + box.height() <= edges[2] || box.y() >= height - edges[3];
    }

    /** Square dilation by {@code radius} pixels, as two one-dimensional passes. */
    static boolean[] dilate(boolean[] mask, int width, int height, int radius) {
        boolean[] rows = new boolean[mask.length], out = new boolean[mask.length];
        for (int y = 0; y < height; y++) {
            int last = Integer.MIN_VALUE / 2;
            for (int x = 0; x < width; x++) { if (mask[y * width + x]) last = x; if (x - last <= radius) rows[y * width + x] = true; }
            last = Integer.MAX_VALUE / 2;
            for (int x = width - 1; x >= 0; x--) { if (mask[y * width + x]) last = x; if (last - x <= radius) rows[y * width + x] = true; }
        }
        for (int x = 0; x < width; x++) {
            int last = Integer.MIN_VALUE / 2;
            for (int y = 0; y < height; y++) { if (rows[y * width + x]) last = y; if (y - last <= radius) out[y * width + x] = true; }
            last = Integer.MAX_VALUE / 2;
            for (int y = height - 1; y >= 0; y--) { if (rows[y * width + x]) last = y; if (last - y <= radius) out[y * width + x] = true; }
        }
        return out;
    }

    /** Bounding boxes of the connected regions, with overlapping or touching boxes merged. */
    static List<ExcludedArea> boxes(boolean[] mask, int width, int height) {
        int[] label = new int[mask.length];
        List<int[]> found = new ArrayList<>();
        int[] stack = new int[mask.length];
        for (int start = 0; start < mask.length; start++) {
            if (!mask[start] || label[start] != 0) continue;
            int[] box = {start % width, start / width, start % width, start / width};
            int top = 0;
            stack[top++] = start;
            label[start] = 1;
            while (top > 0) {
                int p = stack[--top], x = p % width, y = p / width;
                box[0] = Math.min(box[0], x); box[1] = Math.min(box[1], y);
                box[2] = Math.max(box[2], x); box[3] = Math.max(box[3], y);
                if (x > 0 && mask[p - 1] && label[p - 1] == 0) { label[p - 1] = 1; stack[top++] = p - 1; }
                if (x < width - 1 && mask[p + 1] && label[p + 1] == 0) { label[p + 1] = 1; stack[top++] = p + 1; }
                if (y > 0 && mask[p - width] && label[p - width] == 0) { label[p - width] = 1; stack[top++] = p - width; }
                if (y < height - 1 && mask[p + width] && label[p + width] == 0) { label[p + width] = 1; stack[top++] = p + width; }
            }
            found.add(box);
        }
        boolean merged = true;
        while (merged) {
            merged = false;
            outer:
            for (int i = 0; i < found.size(); i++) {
                for (int j = i + 1; j < found.size(); j++) {
                    int[] a = found.get(i), b = found.get(j);
                    if (a[0] <= b[2] + 1 && b[0] <= a[2] + 1 && a[1] <= b[3] + 1 && b[1] <= a[3] + 1) {
                        a[0] = Math.min(a[0], b[0]); a[1] = Math.min(a[1], b[1]);
                        a[2] = Math.max(a[2], b[2]); a[3] = Math.max(a[3], b[3]);
                        found.remove(j);
                        merged = true;
                        break outer;
                    }
                }
            }
        }
        List<ExcludedArea> areas = new ArrayList<>();
        for (int[] b : found) areas.add(new ExcludedArea(b[0], b[1], b[2] - b[0] + 1, b[3] - b[1] + 1));
        return areas;
    }

    /** Where a mask pixel lands in the aligned frames (FITS pixel coordinates, 0-based); null when it cannot. */
    @FunctionalInterface
    interface Placement {
        double[] toAligned(double x, double y);

        /** Through a recorded registration: a row-major homography from source to aligned pixels. */
        static Placement homography(double[] h) {
            return (x, y) -> {
                double w = h[6] * x + h[7] * y + h[8];
                return new double[]{(h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w};
            };
        }

        /** Through the mask's own sky solution and the session's plate solution; null without the mask's. */
        static Placement sky(WcsCoordinateTransformer mask, WcsCoordinateTransformer session) {
            if (mask == null || session == null) return null;
            return (x, y) -> {
                var sky = mask.pixelToSky(x, y);
                return session.skyToPixel(sky.getRaDegrees(), sky.getDecDegrees());
            };
        }
    }

    /**
     * A placement evaluated every {@value #GRID} pixels and interpolated in between: placements are smooth, and this
     * keeps sky-solution placement fast for every saturated pixel.
     */
    private static final class Grid {
        private final int columns, rows;
        private final double[] xs, ys;

        Grid(Placement place, int width, int height) {
            columns = width / GRID + 2;
            rows = height / GRID + 2;
            xs = new double[columns * rows];
            ys = new double[columns * rows];
            for (int j = 0; j < rows; j++) for (int i = 0; i < columns; i++) {
                double[] p = place.toAligned(i * GRID, j * GRID);
                xs[j * columns + i] = p == null ? Double.NaN : p[0];
                ys[j * columns + i] = p == null ? Double.NaN : p[1];
            }
        }

        /** The placement of (x, y), interpolated in its grid cell; the nodes reach past the frame on every side. */
        double[] map(double x, double y) {
            double gx = x / GRID, gy = y / GRID;
            int i = Math.max(0, Math.min(columns - 2, (int) Math.floor(gx)));
            int j = Math.max(0, Math.min(rows - 2, (int) Math.floor(gy)));
            double fx = gx - i, fy = gy - j;
            return new double[]{interpolate(xs, i, j, fx, fy), interpolate(ys, i, j, fx, fy)};
        }

        private double interpolate(double[] v, int i, int j, double fx, double fy) {
            double a = v[j * columns + i], b = v[j * columns + i + 1], c = v[(j + 1) * columns + i], d = v[(j + 1) * columns + i + 1];
            return a * (1 - fx) * (1 - fy) + b * fx * (1 - fy) + c * (1 - fx) * fy + d * fx * fy;
        }
    }

    /** One mask's values (row 0 at the bottom, as FITS stores it) and its own sky solution. */
    private record Mask(int[][] values, int width, int height, WcsCoordinateTransformer sky) {
        static Mask read(File file) throws IOException {
            try (Fits fits = new Fits(file)) {
                BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
                if (hdu == null) throw new IOException("No image in data-quality mask " + file.getName());
                Header header = hdu.getHeader();
                int[][] values = values(hdu.getKernel(), file);
                WcsCoordinateTransformer sky;
                try { sky = WcsCoordinateTransformer.fromHeader(FitsInput.headerMap(header)); } catch (RuntimeException none) { sky = null; }
                return new Mask(values, values[0].length, values.length, sky);
            } catch (IOException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IOException("Cannot read data-quality mask " + file.getName() + ": " + failure.getMessage(), failure);
            }
        }

        private static int[][] values(Object kernel, File file) throws IOException {
            if (kernel instanceof int[][] ints) return ints;
            if (kernel instanceof short[][] shorts) {
                int[][] out = new int[shorts.length][];
                for (int y = 0; y < shorts.length; y++) { out[y] = new int[shorts[y].length]; for (int x = 0; x < shorts[y].length; x++) out[y][x] = shorts[y][x]; }
                return out;
            }
            if (kernel instanceof byte[][] bytes) {
                int[][] out = new int[bytes.length][];
                for (int y = 0; y < bytes.length; y++) { out[y] = new int[bytes[y].length]; for (int x = 0; x < bytes[y].length; x++) out[y][x] = bytes[y][x] & 0xFF; }
                return out;
            }
            throw new IOException("Unsupported pixel type in data-quality mask " + file.getName());
        }

        /** Widths of the bad-pixel band at each chip edge (left, right, bottom, top): the median run from the edge. */
        int[] edgeBand() {
            int[] band = new int[4];
            List<Integer> left = new ArrayList<>(), right = new ArrayList<>(), bottom = new ArrayList<>(), top = new ArrayList<>();
            for (int y = height / 8; y < height - height / 8; y += 16) {
                int l = 0; while (l < width && values[y][l] == BAD) l++;
                int r = 0; while (r < width && values[y][width - 1 - r] == BAD) r++;
                left.add(l); right.add(r);
            }
            for (int x = width / 8; x < width - width / 8; x += 16) {
                int b = 0; while (b < height && values[b][x] == BAD) b++;
                int t = 0; while (t < height && values[height - 1 - t][x] == BAD) t++;
                bottom.add(b); top.add(t);
            }
            band[0] = median(left); band[1] = median(right); band[2] = median(bottom); band[3] = median(top);
            return band;
        }

        private static int median(List<Integer> values) {
            if (values.isEmpty()) return 0;
            values.sort(Integer::compare);
            return values.get(values.size() / 2);
        }
    }
}
