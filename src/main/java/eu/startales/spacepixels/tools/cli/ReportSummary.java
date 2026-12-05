package eu.startales.spacepixels.tools.cli;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/** A detection report folder as command output: its search, frames and counts per kind of finding. */
final class ReportSummary {
    /** Stateless. */
    private ReportSummary() { }

    /** The report's folder name, search (point or short-trail faint movers), frames and counts, and the transparency
     * check's warning when it flagged frames. */
    static Map<String, Object> of(File report) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("report", report.getName());
        try {
            s.put("search", search(report));
            JsonObject data = read(new File(report, "report-data.json"));
            if (data == null) return s;
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : data.entrySet()) {
                if (entry.getValue().isJsonArray()) counts.put(entry.getKey(), entry.getValue().getAsJsonArray().size());
            }
            Map<String, Integer> kinds = new LinkedHashMap<>();
            if (data.has("findings")) for (JsonElement f : data.getAsJsonArray("findings")) {
                JsonObject finding = f.getAsJsonObject();
                if (finding.has("category")) kinds.merge(finding.get("category").getAsString(), 1, Integer::sum);
            }
            s.put("counts", counts);
            s.put("findingsByCategory", kinds);
            JsonObject transparency = data.has("transparencyCheck") ? data.getAsJsonObject("transparencyCheck") : null;
            if (transparency != null && transparency.has("framesFlagged") && transparency.get("framesFlagged").getAsInt() > 0) {
                int flagged = transparency.get("framesFlagged").getAsInt();
                s.put("transparencyWarning", String.format(java.util.Locale.US,
                        "%d frame%s lost more than %.1f mag of starlight (clouds or haze)", flagged, flagged == 1 ? "" : "s",
                        transparency.get("lossLimitMagnitudes").getAsDouble()));
            }
        } catch (Exception unreadable) {
            s.put("problem", "unreadable report: " + unreadable.getMessage());
        }
        return s;
    }

    private static JsonObject read(File file) throws Exception {
        if (!file.isFile()) return null;
        return JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** The faint-mover searches the report's run made, from its detection settings alone. */
    static String search(File report) {
        JsonObject config;
        try {
            config = read(new File(report, "detection_config.json"));
        } catch (Exception unreadable) {
            config = null;
        }
        return search(config);
    }

    /** The faint-mover searches the run made: the mode when set, else the older switches (reports before the mode). */
    private static String search(JsonObject config) {
        int mode = config != null && config.has("faintMoverMode") ? config.get("faintMoverMode").getAsInt() : -1;
        if (mode < 0 || mode > 3) {
            boolean point = config == null || !config.has("enableFaintMoverSearch") || config.get("enableFaintMoverSearch").getAsBoolean();
            boolean trailed = config != null && config.has("enableTrailedFaintMoverSearch")
                    && config.get("enableTrailedFaintMoverSearch").getAsBoolean();
            mode = !point ? 0 : trailed ? 2 : 1;
        }
        return switch (mode) {
            case 0 -> "off";
            case 2 -> "trailed";
            case 3 -> "both";
            default -> "point";
        };
    }
}
