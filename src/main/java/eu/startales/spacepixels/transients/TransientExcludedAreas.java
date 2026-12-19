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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Rectangles from an {@code excluded_areas.json} file for the fixed-camera analysis. Each area is
 * {x, y, width, height} in frame pixels; the areas are applied exactly, without dilation.
 */
public final class TransientExcludedAreas {
    /** Frame width in the file, or 0 when unspecified. */
    public final int width;
    /** Frame height in the file, or 0 when unspecified. */
    public final int height;
    /** Rectangles as {x, y, width, height}. */
    public final List<int[]> rectangles;

    private TransientExcludedAreas(int width, int height, List<int[]> rectangles) {
        this.width = width;
        this.height = height;
        this.rectangles = Collections.unmodifiableList(rectangles);
    }

    /**
     * Reads rectangles from an excluded areas JSON file.
     *
     * @param file JSON file in the existing excluded_areas.json format
     * @return parsed areas
     * @throws IOException when the file cannot be read
     * @throws IllegalArgumentException when the file is not a valid excluded areas file
     */
    public static TransientExcludedAreas read(File file) throws IOException {
        String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        JsonObject root;
        try {
            JsonElement element = JsonParser.parseString(text);
            if (!element.isJsonObject()) throw new IllegalArgumentException("not a JSON object");
            root = element.getAsJsonObject();
        } catch (RuntimeException bad) {
            throw new IllegalArgumentException("Invalid excluded areas file " + file + ": " + bad.getMessage());
        }
        int width = root.has("width") && root.get("width").isJsonPrimitive() ? root.get("width").getAsInt() : 0;
        int height = root.has("height") && root.get("height").isJsonPrimitive() ? root.get("height").getAsInt() : 0;
        JsonArray areas = root.has("areas") && root.get("areas").isJsonArray() ? root.getAsJsonArray("areas") : null;
        if (areas == null) throw new IllegalArgumentException("Invalid excluded areas file " + file + ": missing areas");
        List<int[]> rectangles = new ArrayList<>();
        for (JsonElement e : areas) {
            if (!e.isJsonObject()) continue;
            JsonObject a = e.getAsJsonObject();
            try {
                int x = a.get("x").getAsInt();
                int y = a.get("y").getAsInt();
                int w = a.get("width").getAsInt();
                int h = a.get("height").getAsInt();
                if (w > 0 && h > 0) rectangles.add(new int[]{x, y, w, h});
            } catch (RuntimeException bad) {
                throw new IllegalArgumentException("Invalid area in excluded areas file " + file + ": " + bad.getMessage());
            }
        }
        return new TransientExcludedAreas(width, height, rectangles);
    }

    /** Returns the rectangles as an int[][] for the engine settings. */
    public int[][] asArray() {
        int[][] out = new int[rectangles.size()][];
        for (int i = 0; i < rectangles.size(); i++) out[i] = rectangles.get(i).clone();
        return out;
    }
}
