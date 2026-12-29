package com.webvideoplayer.player.metadata.external;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The provider.json of an external provider, checked. */
public record ProviderManifest(
        String id,
        String name,
        String version,
        List<String> command,
        Set<String> searchFields,
        Set<String> standaloneFields,
        List<Setting> settings,
        long minIntervalMs
) {

    public static final String FILE_NAME = "provider.json";
    public static final int PROTOCOL_VERSION = 1;

    public static final Set<String> SEARCH_FIELDS = Set.of(
            "title", "year", "id", "code", "actors", "director",
            "studio", "genres", "tags", "country", "language");

    private static final Set<String> SETTING_TYPES =
            Set.of("text", "secret", "number", "boolean", "select");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{1,39}");
    private static final Pattern SETTING_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,39}");

    /** One field of the settings form. */
    public record Setting(
            String key,
            String label,
            String type,
            boolean required,
            String defaultValue,
            String help,
            List<String> options
    ) {
        public boolean secret() {
            return type.equals("secret");
        }
    }

    /** What is wrong with a provider.json, worded for the person who wrote it. */
    public static class Invalid extends Exception {
        public Invalid(String message) {
            super(message);
        }
    }

    static ProviderManifest read(Map<?, ?> json) throws Invalid {
        String id = text(json, "id", 40);
        if (!ID.matcher(id).matches()) {
            throw new Invalid("\"id\" must be 2 to 40 lower-case letters, digits or dashes");
        }
        if (id.equals("tmdb")) {
            throw new Invalid("The id \"tmdb\" is reserved");
        }
        if (!(json.get("protocolVersion") instanceof Number version)
                || version.intValue() != PROTOCOL_VERSION) {
            throw new Invalid("\"protocolVersion\" must be " + PROTOCOL_VERSION);
        }

        List<String> command = strings(json, "command");
        if (command.isEmpty()) {
            throw new Invalid("\"command\" must name the program to run");
        }
        if (!strings(json, "kinds").contains("movie")) {
            throw new Invalid("\"kinds\" must include \"movie\"");
        }

        Set<String> searchFields = new LinkedHashSet<>(strings(json, "searchFields"));
        if (searchFields.isEmpty() || !SEARCH_FIELDS.containsAll(searchFields)) {
            throw new Invalid("\"searchFields\" must list fields from " + SEARCH_FIELDS);
        }

        Set<String> standalone = new LinkedHashSet<>(strings(json, "standaloneFields"));
        if (standalone.isEmpty()) {
            standalone.addAll(List.of("title", "id"));
            standalone.retainAll(searchFields);
        } else if (!searchFields.containsAll(standalone)) {
            throw new Invalid("\"standaloneFields\" must be among \"searchFields\"");
        }

        return new ProviderManifest(
                id,
                text(json, "name", 60),
                text(json, "version", 30),
                List.copyOf(command),
                searchFields,
                standalone,
                settings(json.get("settings")),
                minInterval(json.get("limits")));
    }

    private static List<Setting> settings(Object value) throws Invalid {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> rows) || rows.size() > 20) {
            throw new Invalid("\"settings\" must be a list of at most 20 fields");
        }

        List<Setting> settings = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();

        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> field)) {
                throw new Invalid("Every setting must be an object");
            }
            String key = text(field, "key", 40);
            String type = text(field, "type", 10);

            if (!SETTING_KEY.matcher(key).matches() || !keys.add(key)) {
                throw new Invalid("Setting keys must be unique names such as \"apiKey\"");
            }
            if (!SETTING_TYPES.contains(type)) {
                throw new Invalid("A setting type must be one of " + SETTING_TYPES);
            }
            List<String> options = strings(field, "options");
            if (type.equals("select") && options.isEmpty()) {
                throw new Invalid("The select setting \"" + key + "\" needs \"options\"");
            }
            Object fallback = field.get("default");

            settings.add(new Setting(
                    key,
                    text(field, "label", 60),
                    type,
                    Boolean.TRUE.equals(field.get("required")),
                    fallback == null ? null : fallback.toString(),
                    field.get("help") instanceof String help ? help : null,
                    List.copyOf(options)));
        }

        return List.copyOf(settings);
    }

    private static long minInterval(Object limits) throws Invalid {
        if (!(limits instanceof Map<?, ?> map) || map.get("minIntervalMs") == null) {
            return 0;
        }
        if (!(map.get("minIntervalMs") instanceof Number n)
                || n.longValue() < 0 || n.longValue() > 60_000) {
            throw new Invalid("\"limits.minIntervalMs\" must be from 0 to 60000");
        }
        return n.longValue();
    }

    private static String text(Map<?, ?> json, String key, int max) throws Invalid {
        if (!(json.get(key) instanceof String value) || value.isBlank() || value.length() > max) {
            throw new Invalid("\"" + key + "\" must be text of up to " + max + " characters");
        }
        return value.trim();
    }

    private static List<String> strings(Map<?, ?> json, String key) throws Invalid {
        Object value = json.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> rows) || rows.size() > 50
                || !rows.stream().allMatch(row -> row instanceof String s
                && !s.isBlank() && s.length() <= 500)) {
            throw new Invalid("\"" + key + "\" must be a list of text");
        }
        return rows.stream().map(String.class::cast).toList();
    }
}
