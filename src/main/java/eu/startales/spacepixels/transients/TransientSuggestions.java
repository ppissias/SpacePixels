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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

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
     * The suggestions of the newest finished report in these folders. Only that report counts: an older one may have
     * been made before some areas were left out.
     *
     * @param folders folders that hold {@code transients_<date>_<time>} report folders; null entries are skipped
     * @return the newest report's suggestions, or null when it has none
     */
    public static TransientSuggestions ofNewestReport(File... folders) {
        File newest = null;
        for (File folder : folders) {
            File[] reports = folder == null ? null : folder.listFiles(f -> f.isDirectory()
                    && f.getName().startsWith("transients_") && new File(f, TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE).isFile());
            if (reports == null) continue;
            for (File report : reports) {
                if (newest == null || report.getName().compareTo(newest.getName()) > 0) newest = report;
            }
        }
        return newest == null ? null : read(new File(newest, TransientReportWriter.SUGGESTED_EXCLUSIONS_FILE));
    }
}
