package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.config.DetectionSetting;
import eu.startales.spacepixels.config.DetectionSettings;
import eu.startales.spacepixels.config.DetectionSettingsPresentation;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.config.SpacePixelsDetectionProfileIO;
import eu.startales.spacepixels.config.VariableStarReportOptions;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.config.DetectionConfigRules;

import java.io.File;
import java.io.Writer;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The {@code profile} command: inspects, validates and updates detection profile files using SpacePixels'
 * {@link DetectionSettings} metadata and JTransient's {@link DetectionConfigRules}.
 */
final class ProfileSteps {
    private static final String AUTO_TUNE_FRAMES = "autoTuneMaxCandidateFrames";
    private static final String VAR_MAX_CARDS = "variableStarMaxCandidateCards";
    private static final String VAR_SORT_ORDER = "variableStarSortOrder";

    /** Stateless. */
    private ProfileSteps() { }

    /**
     * Executes {@code profile [get|set|defaults] ...}.
     * <ul>
     *   <li>{@code profile} / {@code profile get [<name>]}: reads settings and reports any validation advisories.</li>
     *   <li>{@code profile set <name> <value>} or {@code profile set <name>=<value>...}: updates settings, validates
     *       via {@link DetectionConfigRules}, and writes the profile atomically.</li>
     *   <li>{@code profile defaults [--out <file>]}: lists built-in defaults (and optionally writes them).</li>
     * </ul>
     */
    static Map<String, Object> profile(List<String> positional, String filePath, String outPath, boolean includeAll) throws Exception {
        String action = positional.isEmpty() ? "get" : positional.getFirst().toLowerCase(Locale.ROOT);
        List<String> args = positional.isEmpty() ? List.of() : positional.subList(1, positional.size());
        if (!action.equals("get") && !action.equals("set") && !action.equals("defaults")) {
            throw new CliException(CliException.INVALID_INPUT,
                    "profile action must be get, set or defaults, not '" + positional.getFirst() + "'.");
        }
        File sourceFile = filePath != null ? new File(filePath)
                : new File(System.getProperty("user.home"), SpacePixelsDetectionProfileIO.DEFAULT_FILENAME);
        SpacePixelsDetectionProfile loaded;
        boolean existed = sourceFile.isFile();
        if (action.equals("defaults")) {
            loaded = new SpacePixelsDetectionProfile(new DetectionConfig(),
                    SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES, VariableStarReportOptions.DEFAULT);
        } else if (filePath != null) {
            if (!existed) throw new CliException(CliException.INVALID_INPUT, "Detection profile not found: " + sourceFile);
            try (var reader = Files.newBufferedReader(sourceFile.toPath(), StandardCharsets.UTF_8)) {
                loaded = SpacePixelsDetectionProfileIO.load(reader);
            } catch (Exception bad) {
                throw new CliException(CliException.INVALID_INPUT, "Profile could not be read: " + bad.getMessage());
            }
        } else if (existed) {
            try (var reader = Files.newBufferedReader(sourceFile.toPath(), StandardCharsets.UTF_8)) {
                loaded = SpacePixelsDetectionProfileIO.load(reader);
            } catch (Exception bad) {
                throw new CliException(CliException.INVALID_INPUT, "Saved profile could not be read: " + bad.getMessage());
            }
        } else {
            loaded = new SpacePixelsDetectionProfile(new DetectionConfig(),
                    SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES, VariableStarReportOptions.DEFAULT);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("action", action);
        if (!action.equals("defaults")) {
            out.put("file", existed || filePath != null ? sourceFile.getAbsolutePath() : null);
            out.put("source", filePath != null ? "file" : existed ? "saved" : "defaults");
        }

        if (action.equals("defaults")) {
            if (!args.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "profile defaults takes no positional arguments.");
            if (outPath != null) {
                File target = writeProfile(new File(outPath), loaded);
                out.put("writtenFile", target.getPath());
            }
            out.put("settings", listSettings(loaded, includeAll, null));
            out.put("issues", List.of());
            return out;
        }

        if (action.equals("get")) {
            if (args.size() > 1) throw new CliException(CliException.INVALID_INPUT, "profile get takes at most one setting name.");
            String filter = args.isEmpty() ? null : args.getFirst();
            List<Map<String, Object>> items = listSettings(loaded, includeAll || filter != null, filter);
            if (filter != null && items.isEmpty()) {
                throw new CliException(CliException.INVALID_INPUT, "Unknown setting '" + filter + "'. Run 'profile get' to list settings.");
            }
            out.put("settings", items);
            out.put("issues", describeIssues(loaded.getDetectionConfig()));
            return out;
        }

        // action == "set"
        if (args.isEmpty()) {
            throw new CliException(CliException.INVALID_INPUT,
                    "profile set needs <name> <value> or one or more <name>=<value> pairs.");
        }
        List<String[]> pairs = parseAssignments(args);
        DetectionConfig config = loaded.getDetectionConfig().clone();
        int autoTuneFrames = loaded.getAutoTuneMaxCandidateFrames();
        int varCards = loaded.getVariableStarReportOptions().maxCandidateCards();
        VariableStarReportOptions.SortOrder varOrder = loaded.getVariableStarReportOptions().sortOrder();
        List<Map<String, Object>> changed = new ArrayList<>();
        for (String[] pair : pairs) {
            String rawName = pair[0], rawValue = pair[1];
            if (rawName.equalsIgnoreCase(AUTO_TUNE_FRAMES)) {
                int oldVal = autoTuneFrames;
                int parsed = parseInt(AUTO_TUNE_FRAMES, rawValue);
                if (parsed < SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES) {
                    throw new CliException(CliException.INVALID_INPUT, AUTO_TUNE_FRAMES + " must be at least "
                            + SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES + ".");
                }
                autoTuneFrames = parsed;
                changed.add(changeEntry(AUTO_TUNE_FRAMES, oldVal, autoTuneFrames));
                continue;
            }
            if (rawName.equalsIgnoreCase(VAR_MAX_CARDS)) {
                int oldVal = varCards;
                int parsed = parseInt(VAR_MAX_CARDS, rawValue);
                if (parsed < 0) throw new CliException(CliException.INVALID_INPUT, VAR_MAX_CARDS + " must be 0 or greater.");
                varCards = parsed;
                changed.add(changeEntry(VAR_MAX_CARDS, oldVal, varCards));
                continue;
            }
            if (rawName.equalsIgnoreCase(VAR_SORT_ORDER)) {
                String oldVal = varOrder.name();
                try {
                    varOrder = VariableStarReportOptions.SortOrder.valueOf(rawValue.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException bad) {
                    throw new CliException(CliException.INVALID_INPUT, VAR_SORT_ORDER + " must be "
                            + java.util.Arrays.toString(VariableStarReportOptions.SortOrder.values()) + ", not " + rawValue + ".");
                }
                changed.add(changeEntry(VAR_SORT_ORDER, oldVal, varOrder.name()));
                continue;
            }
            String fieldId = resolveFieldId(rawName);
            if (fieldId == null) {
                throw new CliException(CliException.INVALID_INPUT, "Unknown setting '" + rawName + "'. Run 'profile get' to list settings.");
            }
            Object oldVal = readEngineField(config, fieldId);
            Object newVal = parseEngineValue(fieldId, rawValue);
            writeEngineField(config, fieldId, newVal);
            changed.add(changeEntry(fieldId, oldVal, newVal));
        }

        DetectionConfig validated;
        try {
            validated = DetectionConfigRules.snapshot(config, DetectionConfigRules.Operation.CONFIGURATION);
        } catch (DetectionConfigRules.InvalidConfigurationException invalid) {
            throw new CliException(CliException.INVALID_INPUT, "Invalid profile: " + invalid.getMessage());
        }
        validated.faintMoverMode = validated.effectiveFaintMoverMode();
        SpacePixelsDetectionProfile updated = new SpacePixelsDetectionProfile(
                validated, autoTuneFrames, new VariableStarReportOptions(varCards, varOrder));
        File target = outPath != null ? new File(outPath) : sourceFile;
        File written = writeProfile(target, updated);
        out.put("writtenFile", written.getPath());
        out.put("changed", changed);
        out.put("issues", describeIssues(validated));
        return out;
    }

    private static List<String[]> parseAssignments(List<String> args) {
        List<String[]> pairs = new ArrayList<>();
        boolean anyEquals = args.stream().anyMatch(s -> s.contains("="));
        if (anyEquals) {
            for (String token : args) {
                int eq = token.indexOf('=');
                if (eq <= 0 || eq == token.length() - 1) {
                    throw new CliException(CliException.INVALID_INPUT,
                            "Expected <name>=<value>, got '" + token + "'.");
                }
                pairs.add(new String[]{token.substring(0, eq).strip(), token.substring(eq + 1).strip()});
            }
            return pairs;
        }
        if (args.size() != 2) {
            throw new CliException(CliException.INVALID_INPUT,
                    "profile set takes <name> <value> or one or more <name>=<value> pairs.");
        }
        pairs.add(new String[]{args.get(0).strip(), args.get(1).strip()});
        return pairs;
    }

    private static File writeProfile(File file, SpacePixelsDetectionProfile profile) throws Exception {
        File target = file.getAbsoluteFile();
        if (target.getParentFile() != null) Files.createDirectories(target.getParentFile().toPath());
        try (StagedFile staged = new StagedFile(target)) {
            try (Writer writer = staged.newWriter()) {
                SpacePixelsDetectionProfileIO.write(writer, profile);
            }
            staged.publish();
        }
        return target;
    }

    private static List<Map<String, Object>> listSettings(SpacePixelsDetectionProfile profile, boolean includeHidden,
                                                          String filter) throws Exception {
        DetectionConfig config = profile.getDetectionConfig();
        Map<String, DetectionConfigRules.FieldMetadata> metaMap = DetectionConfigRules.metadata();
        Map<String, DetectionSetting<?>> visibleById = new LinkedHashMap<>();
        for (DetectionSetting<?> s : DetectionSettings.all()) visibleById.put(s.id(), s);

        List<Map<String, Object>> items = new ArrayList<>();
        String filterId = filter == null ? null : resolveFieldId(filter);

        for (DetectionSetting<?> s : DetectionSettings.all()) {
            if (filter != null && !matchesFilter(filter, filterId, s.id(), s.title())) continue;
            items.add(describeVisible(s, config, metaMap.get(s.id())));
        }
        if (includeHidden) {
            for (var entry : metaMap.entrySet()) {
                if (visibleById.containsKey(entry.getKey())) continue;
                if (filter != null && !matchesFilter(filter, filterId, entry.getKey(), null)) continue;
                items.add(describeHidden(entry.getValue(), config));
            }
        }
        if (filter == null || filter.equalsIgnoreCase(AUTO_TUNE_FRAMES)) {
            items.add(describeAppField(AUTO_TUNE_FRAMES, "Auto-Tune Max Candidate Frames", "int",
                    profile.getAutoTuneMaxCandidateFrames(),
                    SpacePixelsDetectionProfile.DEFAULT_AUTO_TUNE_MAX_CANDIDATE_FRAMES, "frames",
                    "Maximum candidate frames sampled by Auto-Tune (at least "
                            + SpacePixelsDetectionProfile.MIN_AUTO_TUNE_MAX_CANDIDATE_FRAMES + ")."));
        }
        if (filter == null || filter.equalsIgnoreCase(VAR_MAX_CARDS)) {
            items.add(describeAppField(VAR_MAX_CARDS, "Variable-Star Max Candidate Cards", "int",
                    profile.getVariableStarReportOptions().maxCandidateCards(),
                    VariableStarReportOptions.DEFAULT_MAX_CANDIDATE_CARDS, "cards",
                    "Maximum variable-star candidate cards in HTML reports (0 for all)."));
        }
        if (filter == null || filter.equalsIgnoreCase(VAR_SORT_ORDER)) {
            items.add(describeAppField(VAR_SORT_ORDER, "Variable-Star Sort Order", "string",
                    profile.getVariableStarReportOptions().sortOrder().name(),
                    VariableStarReportOptions.DEFAULT.sortOrder().name(), "",
                    "Order of variable-star candidates in reports."));
        }
        return items;
    }

    private static boolean matchesFilter(String raw, String resolvedId, String id, String title) {
        if (resolvedId != null) return id.equals(resolvedId);
        return id.equalsIgnoreCase(raw) || (title != null && title.equalsIgnoreCase(raw));
    }

    private static Map<String, Object> describeVisible(DetectionSetting<?> s, DetectionConfig config,
                                                       DetectionConfigRules.FieldMetadata meta) {
        Object value = s.read(config);
        Object def = meta == null ? null : meta.defaultValue();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id());
        m.put("title", s.title());
        m.put("type", typeName(s.type()));
        m.put("value", value);
        m.put("default", def);
        m.put("changed", !Objects.equals(value, def));
        if (!s.unit().isEmpty()) m.put("unit", s.unit());
        if (meta != null) {
            m.put("stage", meta.stage().name().toLowerCase(Locale.ROOT));
            m.put("domain", meta.domain().name().toLowerCase(Locale.ROOT));
        }
        m.put("expert", s.expert());
        m.put("description", s.description());
        return m;
    }

    private static Map<String, Object> describeHidden(DetectionConfigRules.FieldMetadata meta,
                                                      DetectionConfig config) throws Exception {
        Object value = readEngineField(config, meta.id());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", meta.id());
        m.put("title", DetectionSettingsPresentation.title(meta.id()));
        m.put("type", meta.type().getSimpleName());
        m.put("value", value);
        m.put("default", meta.defaultValue());
        m.put("changed", !Objects.equals(value, meta.defaultValue()));
        m.put("stage", meta.stage().name().toLowerCase(Locale.ROOT));
        m.put("domain", meta.domain().name().toLowerCase(Locale.ROOT));
        m.put("hidden", true);
        return m;
    }

    private static Map<String, Object> describeAppField(String id, String title, String type, Object value,
                                                        Object def, String unit, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("title", title);
        m.put("type", type);
        m.put("value", value);
        m.put("default", def);
        m.put("changed", !Objects.equals(value, def));
        if (!unit.isEmpty()) m.put("unit", unit);
        m.put("stage", "application");
        m.put("description", description);
        return m;
    }

    private static List<Map<String, Object>> describeIssues(DetectionConfig config) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DetectionConfigRules.Issue issue : DetectionConfigRules.validate(config, DetectionConfigRules.Operation.CONFIGURATION)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("severity", issue.severity().name().toLowerCase(Locale.ROOT));
            m.put("ruleId", issue.ruleId().name());
            m.put("stage", issue.stage().name().toLowerCase(Locale.ROOT));
            m.put("fields", issue.fields());
            m.put("message", DetectionSettingsPresentation.issue(issue));
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> changeEntry(String id, Object oldValue, Object newValue) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("from", oldValue);
        m.put("to", newValue);
        return m;
    }

    /** Matches an engine setting by exact ID (case-insensitive) or by its GUI display title (case-insensitive). */
    private static String resolveFieldId(String raw) {
        String key = raw.strip();
        Map<String, DetectionConfigRules.FieldMetadata> meta = DetectionConfigRules.metadata();
        if (meta.containsKey(key)) return key;
        for (String id : meta.keySet()) {
            if (id.equalsIgnoreCase(key)) return id;
        }
        for (DetectionSetting<?> s : DetectionSettings.all()) {
            if (s.title().equalsIgnoreCase(key)) return s.id();
        }
        return null;
    }

    private static Object readEngineField(DetectionConfig config, String fieldId) throws Exception {
        Field f = DetectionConfig.class.getField(fieldId);
        return f.get(config);
    }

    private static void writeEngineField(DetectionConfig config, String fieldId, Object value) throws Exception {
        Field f = DetectionConfig.class.getField(fieldId);
        f.set(config, value);
    }

    private static Object parseEngineValue(String fieldId, String raw) {
        DetectionConfigRules.FieldMetadata meta = DetectionConfigRules.metadata().get(fieldId);
        if (meta == null) throw new CliException(CliException.INVALID_INPUT, "Unknown setting: " + fieldId);
        if (meta.type() == boolean.class) {
            if (raw.equalsIgnoreCase("true")) return Boolean.TRUE;
            if (raw.equalsIgnoreCase("false")) return Boolean.FALSE;
            throw new CliException(CliException.INVALID_INPUT, fieldId + " must be true or false, not '" + raw + "'.");
        }
        if (meta.type() == int.class) {
            int parsed = parseInt(fieldId, raw);
            if (fieldId.equals("faintMoverMode") && (parsed < DetectionConfig.FAINT_MOVERS_OFF || parsed > DetectionConfig.FAINT_MOVERS_BOTH)) {
                throw new CliException(CliException.INVALID_INPUT, fieldId + " must be 0 (off), 1 (point), 2 (trailed) or 3 (both).");
            }
            return parsed;
        }
        if (meta.type() == double.class) {
            try {
                double parsed = Double.parseDouble(raw.strip());
                if (!Double.isFinite(parsed)) throw new NumberFormatException();
                return parsed;
            } catch (NumberFormatException bad) {
                throw new CliException(CliException.INVALID_INPUT, fieldId + " must be a finite number, not '" + raw + "'.");
            }
        }
        throw new CliException(CliException.INVALID_INPUT, "Unsupported type for " + fieldId + ".");
    }

    private static int parseInt(String name, String raw) {
        try {
            return Integer.parseInt(raw.strip());
        } catch (NumberFormatException bad) {
            throw new CliException(CliException.INVALID_INPUT, name + " must be a whole number, not '" + raw + "'.");
        }
    }

    private static String typeName(Class<?> boxed) {
        if (boxed == Boolean.class) return "boolean";
        if (boxed == Integer.class) return "int";
        if (boxed == Double.class) return "double";
        return boxed.getSimpleName().toLowerCase(Locale.ROOT);
    }
}
