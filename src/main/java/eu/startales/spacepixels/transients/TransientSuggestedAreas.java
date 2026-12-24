/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.transients.TransientConditions.PersistentPlace;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraEventKind;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Suggests areas to exclude: the places of the frame where false alarms come back through the night, such as moving
 * branches. The measure is the null events, found in the negated residual, where no real object can be.
 *
 * <p>The frame is divided into small cells and the night into windows of five minutes. A cell is taken when null events
 * come back around it in more windows than chance gives anywhere in the frame, and not only during one quarter of an
 * hour, as when a cloud passes. Neighbouring cells become one box, or several where one box would take in mostly quiet
 * sky. Null events crossing a cloud patch do not count.</p>
 */
final class TransientSuggestedAreas {
    /** Cells across the frame's width; a cell is never smaller than {@link #MIN_CELL_PX}. */
    private static final int COLUMNS = 48;
    private static final int MIN_CELL_PX = 24;
    /** Null events count as separate times when they fall in different windows of this length. */
    private static final long WINDOW_MILLIS = 300_000L;
    /** Windows in a row that are left out where they hold most, so that one passing cloud is not enough. */
    private static final int BUSIEST_WINDOWS = 3;
    /** Fewest windows with null events apart from the busiest ones. */
    private static final int MIN_OTHER_WINDOWS = 3;
    /** Null events spread by chance would give any suggestion in the frame less often than this. */
    private static final double MAX_CHANCE = 0.01;
    /** A box is split when fewer than this share of its cells are taken. */
    private static final double MIN_FILL = 0.5;
    /** Sky kept around the null events of a box. */
    private static final int MARGIN_PX = 10;
    private static final int MAX_AREAS = 20;
    /** Fewest listed findings, apart from clear trails, that excluding an area has to remove. */
    private static final int MIN_FINDINGS = 2;

    /** Static calculations only. */
    private TransientSuggestedAreas() {
    }

    /**
     * One suggested area with what it would take out of this report.
     *
     * @param place the box and how often false alarms came back in it
     * @param findings the reported events in it that are not clear trails
     * @param clearTrails the reported events in it that are among the night's highlights, which excluding it would lose
     */
    record Area(PersistentPlace place, List<String> findings, List<String> clearTrails) {
    }

    /** One straight piece of a null event in one frame. */
    private record Piece(CameraEvent line, long time) {
    }

    /**
     * Finds the places where null events come back.
     *
     * @param screening the screening, whose cloud patches and foreground mask are left out, or null
     * @param frames the night's frames
     * @param nullEvents events of the negated residual; point flashes are ignored
     * @return boxes of a few cells, those with most null events first
     */
    static List<PersistentPlace> find(CameraScreeningResult screening, List<TransientFrameInfo> frames,
                                      List<CameraEvent> nullEvents) {
        if (frames == null || frames.isEmpty() || nullEvents == null) return List.of();
        int width = 0, height = 0;
        for (TransientFrameInfo f : frames) {
            width = Math.max(width, f.width);
            height = Math.max(height, f.height);
        }
        int cell = Math.max(MIN_CELL_PX, (int) Math.round(width / (double) COLUMNS));
        int columns = (width + cell - 1) / cell, rows = (height + cell - 1) / cell;
        List<List<Piece>> visits = new ArrayList<>();
        for (int i = 0; i < columns * rows; i++) visits.add(new ArrayList<>());
        for (Piece piece : pieces(screening, frames, nullEvents)) {
            for (int c : cells(piece.line, cell, columns, rows)) visits.get(c).add(piece);
        }
        boolean[] searched = searchedCells(screening, cell, columns, rows);
        int open = 0, quiet = 0;
        for (int c = 0; c < searched.length; c++) {
            if (!searched[c]) continue;
            open++;
            if (visits.get(c).isEmpty()) quiet++;
        }
        if (open == 0 || quiet == 0) return List.of();
        // Null events per cell, from the share of cells without any. A cell with many counts once, so the places looked
        // for do not raise the rate that they are compared with, as they would raise the mean.
        double expected = -Math.log(quiet / (double) open);
        Set<Long> night = new HashSet<>();
        for (TransientFrameInfo f : frames) night.add(window(f.timestampMillis));

        boolean[] taken = new boolean[columns * rows];
        for (int c = 0; c < taken.length; c++) {
            if (visits.get(c).isEmpty()) continue;
            Set<Piece> near = new HashSet<>();
            int cellsNear = 0, x = c % columns, y = c / columns;
            for (int j = Math.max(0, y - 1); j <= Math.min(rows - 1, y + 1); j++) {
                for (int i = Math.max(0, x - 1); i <= Math.min(columns - 1, x + 1); i++) {
                    near.addAll(visits.get(j * columns + i));
                    if (searched[j * columns + i]) cellsNear++;
                }
            }
            // How often chance puts a null event near the cell within one window, and then in this many windows.
            double each = 1 - Math.exp(-expected * Math.max(1, cellsNear) / night.size());
            taken[c] = comesBack(near) && open * chance(windows(near).size(), night.size(), each) < MAX_CHANCE;
        }
        List<PersistentPlace> places = new ArrayList<>();
        for (List<Integer> group : touching(withoutGaps(taken, columns, rows), columns, rows)) {
            for (List<Integer> part : split(group, columns)) {
                PersistentPlace place = place(part, visits, cell, columns, width, height);
                if (place != null) places.add(place);
            }
        }
        places.sort(Comparator.comparingInt((PersistentPlace p) -> p.events).reversed());
        return places.size() > MAX_AREAS ? List.copyOf(places.subList(0, MAX_AREAS)) : List.copyOf(places);
    }

    /**
     * Keeps the places whose exclusion would take false findings out of the report, and says which.
     *
     * @param places the places found
     * @param views the reported events
     * @param highlights the night's highlights
     */
    static List<Area> useful(List<PersistentPlace> places, List<TransientEventView> views,
                             List<TransientHighlights.Highlight> highlights) {
        Set<String> clear = new HashSet<>();
        for (TransientHighlights.Highlight card : highlights) for (TransientEventView v : card.events()) clear.add(v.id);
        Map<String, CameraEvent> events = new LinkedHashMap<>();
        for (TransientEventView v : views) events.put(v.id, v.event);
        return places.stream().map(place -> effect(place, events, clear))
                .filter(area -> area.findings.size() >= MIN_FINDINGS).toList();
    }

    /** What excluding a place would take out of the report, given the events by ID and the IDs of the clear trails. */
    static Area effect(PersistentPlace place, Map<String, CameraEvent> events, Set<String> clear) {
        List<String> findings = new ArrayList<>(), trails = new ArrayList<>();
        events.forEach((id, event) -> {
            if (inside(place.rect, event)) (clear.contains(id) ? trails : findings).add(id);
        });
        return new Area(place, List.copyOf(findings), List.copyOf(trails));
    }

    /** Whether any piece of an event has its middle in the box, where the detector would no longer look. */
    private static boolean inside(int[] rect, CameraEvent event) {
        for (CameraEvent part : event.observations.isEmpty() ? List.of(event) : event.observations) {
            double x = (part.x1 + part.x2) / 2, y = (part.y1 + part.y2) / 2;
            if (x >= rect[0] && y >= rect[1] && x < rect[0] + rect[2] && y < rect[1] + rect[3]) return true;
        }
        return false;
    }

    /** The null events' lines, frame by frame, without point flashes and without those that cross a cloud patch. */
    private static List<Piece> pieces(CameraScreeningResult screening, List<TransientFrameInfo> frames,
                                      List<CameraEvent> nullEvents) {
        List<Piece> out = new ArrayList<>();
        for (CameraEvent e : nullEvents) {
            for (CameraEvent part : e.observations.isEmpty() ? List.of(e) : e.observations) {
                if (part.kind == CameraEventKind.POINT_FLASH) continue;
                int frame = part.firstFrameIndex;
                if (frame < 0 || frame >= frames.size()) continue;
                if (TransientConditions.crossesCloudPatch(screening, part)) continue;
                out.add(new Piece(part, frames.get(frame).timestampMillis));
            }
        }
        return out;
    }

    /** The cells a line passes through. */
    private static Set<Integer> cells(CameraEvent line, int cell, int columns, int rows) {
        Set<Integer> out = new HashSet<>();
        int steps = Math.max(1, (int) Math.ceil(line.length / (cell / 4.0)));
        for (int k = 0; k <= steps; k++) {
            int x = (int) Math.floor((line.x1 + (line.x2 - line.x1) * k / steps) / cell);
            int y = (int) Math.floor((line.y1 + (line.y2 - line.y1) * k / steps) / cell);
            if (x >= 0 && y >= 0 && x < columns && y < rows) out.add(y * columns + x);
        }
        return out;
    }

    /** The cells of which at least half is searched, going by the first segment's foreground mask. */
    private static boolean[] searchedCells(CameraScreeningResult screening, int cell, int columns, int rows) {
        boolean[] out = new boolean[columns * rows];
        SegmentModel segment = screening == null || screening.segments().isEmpty() ? null : screening.segments().get(0);
        for (int c = 0; c < out.length; c++) {
            int seen = 0, open = 0, x0 = c % columns * cell, y0 = c / columns * cell;
            for (int y = y0; y < y0 + cell; y += 4) {
                for (int x = x0; x < x0 + cell; x += 4) {
                    seen++;
                    if (segment == null || !segment.isForeground(x, y)) open++;
                }
            }
            out[c] = 2 * open >= seen;
        }
        return out;
    }

    private static long window(long time) {
        return Math.floorDiv(time, WINDOW_MILLIS);
    }

    /** The windows in which the null events fall. */
    private static Set<Long> windows(Set<Piece> pieces) {
        Set<Long> out = new HashSet<>();
        for (Piece p : pieces) out.add(window(p.time));
        return out;
    }

    /** Whether null events fall in several windows even without the busiest quarter of an hour. */
    private static boolean comesBack(Set<Piece> pieces) {
        Set<Long> all = windows(pieces);
        for (long start : all) {
            long others = all.stream().filter(w -> w < start || w >= start + BUSIEST_WINDOWS).count();
            if (others < MIN_OTHER_WINDOWS) return false;
        }
        return !all.isEmpty();
    }

    /** Probability of at least {@code count} hits in {@code tries} tries that each hit with the given probability. */
    static double chance(int count, int tries, double probability) {
        if (count <= 0) return 1;
        double sum = 0;
        for (int k = count; k <= tries; k++) {
            double ways = 1;
            for (int i = 0; i < k; i++) ways *= (tries - i) / (double) (i + 1);
            sum += ways * Math.pow(probability, k) * Math.pow(1 - probability, tries - k);
        }
        return Math.min(1, sum);
    }

    /** Fills gaps of up to two cells between taken cells: grows the taken area by a cell and shrinks it again. */
    private static boolean[] withoutGaps(boolean[] taken, int columns, int rows) {
        boolean[] grown = new boolean[taken.length], out = new boolean[taken.length];
        for (int c = 0; c < taken.length; c++) grown[c] = near(taken, c, columns, rows, true);
        for (int c = 0; c < taken.length; c++) out[c] = !near(grown, c, columns, rows, false);
        return out;
    }

    /** Whether the cell or one that touches it has the given value. */
    private static boolean near(boolean[] cells, int c, int columns, int rows, boolean value) {
        for (int j = Math.max(0, c / columns - 1); j <= Math.min(rows - 1, c / columns + 1); j++) {
            for (int i = Math.max(0, c % columns - 1); i <= Math.min(columns - 1, c % columns + 1); i++) {
                if (cells[j * columns + i] == value) return true;
            }
        }
        return false;
    }

    /** Groups of taken cells that touch, also at a corner. */
    private static List<List<Integer>> touching(boolean[] taken, int columns, int rows) {
        List<List<Integer>> groups = new ArrayList<>();
        boolean[] seen = new boolean[taken.length];
        for (int start = 0; start < taken.length; start++) {
            if (!taken[start] || seen[start]) continue;
            List<Integer> group = new ArrayList<>();
            ArrayDeque<Integer> open = new ArrayDeque<>(List.of(start));
            seen[start] = true;
            while (!open.isEmpty()) {
                int c = open.poll();
                group.add(c);
                for (int j = Math.max(0, c / columns - 1); j <= Math.min(rows - 1, c / columns + 1); j++) {
                    for (int i = Math.max(0, c % columns - 1); i <= Math.min(columns - 1, c % columns + 1); i++) {
                        int n = j * columns + i;
                        if (!taken[n] || seen[n]) continue;
                        seen[n] = true;
                        open.add(n);
                    }
                }
            }
            groups.add(group);
        }
        return groups;
    }

    /** Splits a group whose box would be mostly quiet, at the cut that leaves the smallest two boxes. */
    private static List<List<Integer>> split(List<Integer> group, int columns) {
        int[] box = bounds(group, columns);
        if (group.size() >= MIN_FILL * area(box)) return List.of(group);
        List<Integer> bestA = null, bestB = null;
        int best = Integer.MAX_VALUE;
        for (int axis = 0; axis < 2; axis++) {
            for (int cut = box[axis] + 1; cut <= box[axis + 2]; cut++) {
                List<Integer> a = new ArrayList<>(), b = new ArrayList<>();
                for (int c : group) ((axis == 0 ? c % columns : c / columns) < cut ? a : b).add(c);
                if (a.isEmpty() || b.isEmpty()) continue;
                int size = area(bounds(a, columns)) + area(bounds(b, columns));
                if (size >= best) continue;
                best = size;
                bestA = a;
                bestB = b;
            }
        }
        if (bestA == null) return List.of(group);
        List<List<Integer>> out = new ArrayList<>(split(bestA, columns));
        out.addAll(split(bestB, columns));
        return out;
    }

    /** First column, first row, last column and last row of the cells. */
    private static int[] bounds(List<Integer> cells, int columns) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, -1, -1};
        for (int c : cells) {
            b[0] = Math.min(b[0], c % columns);
            b[1] = Math.min(b[1], c / columns);
            b[2] = Math.max(b[2], c % columns);
            b[3] = Math.max(b[3], c / columns);
        }
        return b;
    }

    private static int area(int[] bounds) {
        return (bounds[2] - bounds[0] + 1) * (bounds[3] - bounds[1] + 1);
    }

    /** The box around the null events inside the given cells, or null when they do not come back in these cells alone. */
    private static PersistentPlace place(List<Integer> cells, List<List<Piece>> visits, int cell, int columns,
                                         int width, int height) {
        int[] b = bounds(cells, columns);
        double left = b[0] * cell, top = b[1] * cell, right = (b[2] + 1) * cell, bottom = (b[3] + 1) * cell;
        Set<Piece> pieces = new HashSet<>();
        for (int c : cells) pieces.addAll(visits.get(c));
        if (!comesBack(pieces)) return null;
        double x0 = right, y0 = bottom, x1 = left, y1 = top, sumX = 0, sumY = 0;
        long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
        for (Piece p : pieces) {
            for (int end = 0; end < 2; end++) {
                double x = Math.clamp(end == 0 ? p.line.x1 : p.line.x2, left, right);
                double y = Math.clamp(end == 0 ? p.line.y1 : p.line.y2, top, bottom);
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
            }
            sumX += Math.clamp(p.line.x, left, right);
            sumY += Math.clamp(p.line.y, top, bottom);
            first = Math.min(first, p.time);
            last = Math.max(last, p.time);
        }
        int x = (int) Math.max(0, Math.floor(x0 - MARGIN_PX)), y = (int) Math.max(0, Math.floor(y0 - MARGIN_PX));
        int w = (int) Math.min(width, Math.ceil(x1 + MARGIN_PX)) - x, h = (int) Math.min(height, Math.ceil(y1 + MARGIN_PX)) - y;
        return new PersistentPlace(new int[]{x, y, Math.max(1, w), Math.max(1, h)}, sumX / pieces.size(),
                sumY / pieces.size(), pieces.size(), (last - first) / 60_000.0, windows(pieces).size());
    }
}
