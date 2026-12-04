package eu.startales.spacepixels.detection;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.engine.ExcludedArea;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Rectangles of a session's frames that detection leaves out, such as sensor defects or blurred edges, in the pixel
 * coordinates of its (registered) frames. Every frame loses the same rectangles. Some may be derived from the frames'
 * data-quality masks ({@link DataQualityAreas}); the others were drawn by the user. Whether the masks were applied
 * is kept as well, so they are applied only once: removing or editing the derived areas is the user's decision, and a
 * later import or detection does not bring them back. Immutable; saved in the session's folder as {@value #FILE_NAME}.
 */
public final class ExcludedAreas {
    /** The file in a session's folder. */
    public static final String FILE_NAME = "excluded_areas.json";
    /** The saved {@code source} of an area derived from data-quality masks; drawn areas have none. */
    static final String DERIVED_SOURCE = "data-quality masks";
    static final int CURRENT_VERSION = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final int width;
    private final int height;
    private final List<ExcludedArea> areas;
    /** Whether the area at the same index was derived from data-quality masks. */
    private final List<Boolean> derived;
    /** Whether the frames' data-quality masks were applied to these areas, even when they gave none. */
    private final boolean masksApplied;

    /**
     * Rectangles for frames of this size, each clipped to the frame; rectangles outside it are dropped.
     *
     * @param width frame width in pixels
     * @param height frame height in pixels
     * @param areas rectangles in frame pixels, in the order they were drawn
     */
    public ExcludedAreas(int width, int height, List<ExcludedArea> areas) {
        this(width, height, areas, null);
    }

    /** As {@link #ExcludedAreas(int, int, List)}, with whether each area was derived (null: none was). */
    ExcludedAreas(int width, int height, List<ExcludedArea> areas, List<Boolean> derivedFlags) {
        this(width, height, areas, derivedFlags, false);
    }

    /** As {@link #ExcludedAreas(int, int, List, List)}, with whether the data-quality masks were applied. */
    ExcludedAreas(int width, int height, List<ExcludedArea> areas, List<Boolean> derivedFlags, boolean masksApplied) {
        this.masksApplied = masksApplied;
        this.width = width;
        this.height = height;
        List<ExcludedArea> clipped = new ArrayList<>();
        List<Boolean> flags = new ArrayList<>();
        if (areas != null) {
            for (int i = 0; i < areas.size(); i++) {
                ExcludedArea area = areas.get(i);
                if (area == null) {
                    continue;
                }
                long x0 = Math.max(0, area.x());
                long y0 = Math.max(0, area.y());
                long x1 = Math.min(width, (long) area.x() + area.width());
                long y1 = Math.min(height, (long) area.y() + area.height());
                if (x1 > x0 && y1 > y0) {
                    clipped.add(new ExcludedArea((int) x0, (int) y0, (int) (x1 - x0), (int) (y1 - y0)));
                    flags.add(derivedFlags != null && i < derivedFlags.size() && Boolean.TRUE.equals(derivedFlags.get(i)));
                }
            }
        }
        this.areas = List.copyOf(clipped);
        this.derived = List.copyOf(flags);
    }

    /** No excluded areas, for frames of this size. */
    public static ExcludedAreas none(int width, int height) {
        return new ExcludedAreas(width, height, List.of());
    }

    /** The rectangles, clipped to the frame, in the order they were drawn. */
    public List<ExcludedArea> areas() {
        return areas;
    }

    /** Frame width these areas belong to, in pixels. */
    public int width() {
        return width;
    }

    /** Frame height these areas belong to, in pixels. */
    public int height() {
        return height;
    }

    /** Whether the area at {@code index} was derived from data-quality masks rather than drawn. */
    public boolean isDerived(int index) {
        return derived.get(index);
    }

    /** Whether the frames' data-quality masks were applied, so that they are not applied again. */
    public boolean masksApplied() {
        return masksApplied;
    }

    /** These areas, recorded as having had the data-quality masks applied. */
    public ExcludedAreas withMasksApplied() {
        return new ExcludedAreas(width, height, areas, derived, true);
    }

    /** No areas, keeping whether the masks were applied: what removing every area leaves. */
    public ExcludedAreas cleared() {
        return new ExcludedAreas(width, height, List.of(), List.of(), masksApplied);
    }

    /** How many areas were derived from data-quality masks. */
    public int derivedCount() {
        return (int) derived.stream().filter(Boolean::booleanValue).count();
    }

    /** The drawn areas, followed by {@code derivedAreas} in place of the previously derived ones. */
    public ExcludedAreas withDerived(List<ExcludedArea> derivedAreas) {
        List<ExcludedArea> all = new ArrayList<>();
        List<Boolean> flags = new ArrayList<>();
        for (int i = 0; i < areas.size(); i++) {
            if (!derived.get(i)) { all.add(areas.get(i)); flags.add(false); }
        }
        for (ExcludedArea area : derivedAreas) { all.add(area); flags.add(true); }
        return new ExcludedAreas(width, height, all, flags, masksApplied);
    }

    /** Whether there is no area. */
    public boolean isEmpty() {
        return areas.isEmpty();
    }

    /** Whether these areas belong to frames of this size. */
    public boolean fits(int frameWidth, int frameHeight) {
        return width == frameWidth && height == frameHeight;
    }

    /** These areas and one more, drawn last. */
    public ExcludedAreas with(ExcludedArea area) {
        List<ExcludedArea> more = new ArrayList<>(areas);
        more.add(area);
        List<Boolean> flags = new ArrayList<>(derived);
        flags.add(false);
        return new ExcludedAreas(width, height, more, flags, masksApplied);
    }

    /** These areas without the one at {@code index}. */
    public ExcludedAreas without(int index) {
        List<ExcludedArea> fewer = new ArrayList<>(areas);
        fewer.remove(index);
        List<Boolean> flags = new ArrayList<>(derived);
        flags.remove(index);
        return new ExcludedAreas(width, height, fewer, flags, masksApplied);
    }

    /** These areas with the one at {@code index} replaced; a changed derived area becomes a drawn one. */
    public ExcludedAreas replacing(int index, ExcludedArea area) {
        List<ExcludedArea> changed = new ArrayList<>(areas);
        changed.set(index, area);
        List<Boolean> flags = new ArrayList<>(derived);
        flags.set(index, false);
        return new ExcludedAreas(width, height, changed, flags, masksApplied);
    }

    /**
     * The areas a run on these frames leaves out: the session's, when {@code sky} is the sky data of the frames'
     * folder, otherwise that folder's saved file; only when they fit the frames. Null when there are none.
     */
    public static ExcludedAreas ofRun(eu.startales.spacepixels.fits.FitsFileInformation[] files,
                                      eu.startales.spacepixels.skycatalog.SkySnapshot sky) {
        var first = files == null ? null : java.util.Arrays.stream(files).filter(java.util.Objects::nonNull)
                .filter(file -> file.getFilePath() != null).findFirst().orElse(null);
        if (first == null) return null;
        File directory = new File(first.getFilePath()).getAbsoluteFile().getParentFile();
        ExcludedAreas areas = sky != null && sky.belongsTo(directory) ? sky.excludedAreas() : load(directory);
        return areas != null && areas.fits(first.getSizeWidth(), first.getSizeHeight()) ? areas : null;
    }

    /** {@link #ofRun}'s rectangles; empty when there are none. */
    public static List<ExcludedArea> forRun(eu.startales.spacepixels.fits.FitsFileInformation[] files,
                                            eu.startales.spacepixels.skycatalog.SkySnapshot sky) {
        ExcludedAreas areas = ofRun(files, sky);
        return areas == null ? List.of() : areas.areas();
    }

    /** Rectangles saved as {first column, first row, width, height}; invalid ones are skipped, null gives none. */
    public static List<ExcludedArea> fromRectangles(List<int[]> rectangles) {
        List<ExcludedArea> areas = new ArrayList<>();
        if (rectangles != null) {
            for (int[] r : rectangles) {
                if (r != null && r.length == 4 && r[2] >= 1 && r[3] >= 1) areas.add(new ExcludedArea(r[0], r[1], r[2], r[3]));
            }
        }
        return List.copyOf(areas);
    }

    /** The areas as {first column, first row, width, height}, as the engine's data areas take them. */
    public static List<int[]> rectangles(List<io.github.ppissias.jtransient.engine.ExcludedArea> areas) {
        List<int[]> rectangles = new java.util.ArrayList<>(areas.size());
        for (var area : areas) rectangles.add(new int[]{area.x(), area.y(), area.width(), area.height()});
        return rectangles;
    }

    /** The share of the frame inside at least one area, from 0 to 1; overlaps count once. */
    public double fraction() {
        if (areas.isEmpty() || width <= 0 || height <= 0) {
            return 0;
        }
        long covered = 0;
        for (int y = 0; y < height; y++) {
            List<int[]> runs = new ArrayList<>();
            for (ExcludedArea area : areas) {
                if (y >= area.y() && y < area.y() + area.height()) {
                    runs.add(new int[]{area.x(), area.x() + area.width()});
                }
            }
            if (runs.isEmpty()) {
                continue;
            }
            runs.sort((a, b) -> Integer.compare(a[0], b[0]));
            int end = Integer.MIN_VALUE;
            for (int[] run : runs) {
                int from = Math.max(run[0], end);
                if (run[1] > from) {
                    covered += run[1] - from;
                }
                end = Math.max(end, run[1]);
            }
        }
        return covered / ((double) width * height);
    }

    /** The file of a session's folder. */
    public static File fileIn(File folder) {
        return new File(folder, FILE_NAME);
    }

    /**
     * Writes the areas, replacing the previous ones only once the new file is complete. No areas removes the file,
     * unless the masks were applied: then the file keeps that record with no areas.
     */
    public static void save(File folder, ExcludedAreas areas) throws IOException {
        File file = fileIn(folder);
        if (areas == null || areas.isEmpty() && !areas.masksApplied) {
            Files.deleteIfExists(file.toPath());
            return;
        }
        Document document = new Document();
        document.version = CURRENT_VERSION;
        document.width = areas.width;
        document.height = areas.height;
        document.masksApplied = areas.masksApplied ? Boolean.TRUE : null;
        document.areas = new ArrayList<>();
        for (int i = 0; i < areas.areas.size(); i++) {
            ExcludedArea area = areas.areas.get(i);
            document.areas.add(new Rectangle(area.x(), area.y(), area.width(), area.height(),
                    areas.derived.get(i) ? DERIVED_SOURCE : null));
        }
        try (StagedFile staged = new StagedFile(file)) {
            try (Writer writer = staged.newWriter()) {
                GSON.toJson(document, writer);
            }
            staged.publish();
        }
    }

    /** The saved areas of a session's folder, or null when there are none or the file cannot be read. */
    public static ExcludedAreas load(File folder) {
        File file = folder == null ? null : fileIn(folder);
        if (file == null || !file.isFile()) {
            return null;
        }
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            Document document = GSON.fromJson(reader, Document.class);
            if (document == null || document.version > CURRENT_VERSION || document.width <= 0 || document.height <= 0
                    || document.areas == null) {
                return null;
            }
            List<ExcludedArea> areas = new ArrayList<>();
            List<Boolean> flags = new ArrayList<>();
            for (Rectangle r : document.areas) {
                if (r != null && r.width > 0 && r.height > 0) {
                    areas.add(new ExcludedArea(r.x, r.y, r.width, r.height));
                    flags.add(DERIVED_SOURCE.equals(r.source));
                }
            }
            return new ExcludedAreas(document.width, document.height, areas, flags, Boolean.TRUE.equals(document.masksApplied));
        } catch (IOException | JsonParseException | IllegalArgumentException failure) {
            return null;
        }
    }

    /** The saved form. */
    private static final class Document {
        int version;
        int width;
        int height;
        /** True once the data-quality masks were applied; absent otherwise, and in files written before it existed. */
        Boolean masksApplied;
        List<Rectangle> areas;
    }

    /** One saved rectangle, in frame pixels; {@code source} is {@value #DERIVED_SOURCE} for a derived one, else absent. */
    private record Rectangle(int x, int y, int width, int height, String source) { }
}
