/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The areas a report suggests to leave out, with what each would have taken out of that report.
 *
 * @param file the file they were read from
 * @param width the frames' width in pixels
 * @param height the frames' height in pixels
 * @param areas the suggested areas, never empty
 */
public record TransientSuggestions(File file, int width, int height, List<Area> areas) {
    /**
     * One suggested area.
     *
     * @param rectangle {x, y, width, height} in frame pixels
     * @param findings how many of the report's findings it takes out, apart from the clear trails; -1 when not known
     * @param clearTrails the IDs of the report's clear trails that it would hide
     */
    public record Area(int[] rectangle, int findings, List<String> clearTrails) {
        /** What the area would take out, in a few words. */
        public String effect() {
            String found = findings < 0 ? "false alarms keep coming back here"
                    : "removes " + findings + (findings == 1 ? " finding" : " findings");
            return clearTrails.isEmpty() ? found : found + ", hides " + String.join(", ", clearTrails);
        }
    }

    /**
     * Reads a report's suggestions.
     *
     * @param file the report's {@code suggested_excluded_areas.json}
     * @return the suggestions, or null when it holds none or cannot be read
     */
    public static TransientSuggestions read(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file.toPath())).getAsJsonObject();
            List<Area> areas = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("areas")) {
                JsonObject a = element.getAsJsonObject();
                List<String> trails = new ArrayList<>();
                if (a.has("clearTrails")) for (JsonElement id : a.getAsJsonArray("clearTrails")) trails.add(id.getAsString());
                JsonArray findings = a.has("findings") ? a.getAsJsonArray("findings") : null;
                areas.add(new Area(new int[]{a.get("x").getAsInt(), a.get("y").getAsInt(), a.get("width").getAsInt(),
                        a.get("height").getAsInt()}, findings == null ? -1 : findings.size(), List.copyOf(trails)));
            }
            return areas.isEmpty() ? null : new TransientSuggestions(file, root.get("width").getAsInt(),
                    root.get("height").getAsInt(), List.copyOf(areas));
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /**
     * The suggestions of the newest finished report on a source folder's frames. Only that report counts: an older one
     * may have been made before some areas were left out. Reports on other frames in the same output folder are skipped.
     *
     * @param source the folder of the frames, or null when none is chosen: no report is then known to be about them
     * @param output another folder that {@code transients_<date>_<time>} report folders are made in, or null
     * @return the newest report's suggestions, or null when it has none
     */
    public static TransientSuggestions ofNewestReport(File source, File output) {
        if (source == null) return null;
        File frames = source.getAbsoluteFile();
        List<File> reports = new ArrayList<>();
        for (File folder : output == null ? Set.of(frames) : new LinkedHashSet<>(List.of(frames, output.getAbsoluteFile()))) {
            File[] found = folder.listFiles(f -> f.isDirectory() && f.getName().startsWith("transients_")
                    && new File(f, TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE).isFile());
            if (found != null) reports.addAll(List.of(found));
        }
        reports.sort(Comparator.comparing(File::getName).reversed());
        for (File report : reports) {
            if (isAbout(report, frames)) return read(new File(report, TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE));
        }
        return null;
    }

    /**
     * Whether a report was made from the frames of this folder. A report that was made beside its frames still belongs
     * to them after the folder was moved or copied.
     */
    private static boolean isAbout(File report, File source) {
        boolean beside = source.equals(report.getParentFile());
        File frames = null, output = null;
        // Both stand near the start of the file, which is long.
        try (JsonReader json = new JsonReader(Files.newBufferedReader(new File(report, TransientsService.JSON_FILE).toPath()))) {
            json.beginObject();
            while ((frames == null || output == null) && json.hasNext()) {
                switch (json.nextName()) {
                    case "folder" -> frames = new File(json.nextString());
                    case "outputFolder" -> output = new File(json.nextString());
                    default -> json.skipValue();
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            return beside;
        }
        return source.equals(frames) || beside && (output == null || output.getParentFile() == null
                || output.getParentFile().equals(frames));
    }
}
