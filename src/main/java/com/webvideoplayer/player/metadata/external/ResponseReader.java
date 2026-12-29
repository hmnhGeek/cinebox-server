package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.metadata.ExtraDetail;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.SearchResult;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns a provider's JSON into CineBox's own types, against the contract. One bad
 * value rejects the whole answer, naming the field. Missing and empty values are
 * absent; unknown fields are ignored.
 */
final class ResponseReader {

    static final int MOST_RESULTS = 20;

    private static final Pattern ITEM_ID = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern EXTERNAL_SOURCE = Pattern.compile("[a-z0-9_-]{1,20}");
    /* Characters XML cannot hold would leave an NFO that cannot be read back. */
    private static final Pattern UNWRITABLE = Pattern.compile(
            "[^\\x09\\x0A\\x0D\\x20-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]");

    static class Rejected extends Exception {
        Rejected(String field) {
            super(field);
        }
    }

    private ResponseReader() {
    }

    static List<SearchResult> results(Map<?, ?> json) throws Rejected {
        if (!(json.get("results") instanceof List<?> rows)) {
            throw new Rejected("results");
        }

        List<SearchResult> results = new ArrayList<>();

        for (Object row : rows.subList(0, Math.min(rows.size(), MOST_RESULTS))) {
            if (!(row instanceof Map<?, ?> match)) {
                throw new Rejected("results");
            }
            results.add(new SearchResult(
                    id(match),
                    required(match, "title", 200),
                    text(match, "originalTitle", 200),
                    year(match),
                    text(match, "overview", 10_000),
                    url(match, "poster", "https")));
        }

        return results;
    }

    static MovieDetails movie(Map<?, ?> json) throws Rejected {
        if (!(json.get("movie") instanceof Map<?, ?> m)) {
            throw new Rejected("movie");
        }

        return new MovieDetails(
                id(m),
                required(m, "title", 200),
                text(m, "originalTitle", 200),
                text(m, "sortTitle", 200),
                text(m, "tagline", 300),
                text(m, "plot", 10_000),
                text(m, "outline", 4_000),
                year(m),
                date(m, "premiered"),
                date(m, "releaseDate"),
                whole(m, "runtime", 1, 10_000),
                text(m, "country", 100),
                text(m, "originalCountry", 100),
                text(m, "language", 100),
                url(m, "website", "http", "https"),
                text(m, "mpaa", 100),
                rating(m),
                whole(m, "votes", 0, Integer.MAX_VALUE),
                externalIds(m),
                names(m, "genres"),
                names(m, "studios"),
                names(m, "directors"),
                names(m, "writers"),
                actors(m),
                names(m, "tags"),
                url(m, "poster", "https"),
                url(m, "backdrop", "https"),
                extra(m));
    }

    private static List<ExtraDetail> extra(Map<?, ?> json) throws Rejected {
        List<?> rows = list(json, "extra");
        if (rows.size() > 20) {
            throw new Rejected("extra");
        }
        List<ExtraDetail> extra = new ArrayList<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> pair)) {
                throw new Rejected("extra");
            }
            extra.add(new ExtraDetail(required(pair, "label", 40), required(pair, "value", 500)));
        }
        return extra;
    }

    private static String id(Map<?, ?> json) throws Rejected {
        String id = required(json, "id", 100);
        if (!ITEM_ID.matcher(id).matches()) {
            throw new Rejected("id");
        }
        return id;
    }

    private static String required(Map<?, ?> json, String field, int max) throws Rejected {
        String value = text(json, field, max);
        if (value == null) {
            throw new Rejected(field);
        }
        return value;
    }

    private static String text(Map<?, ?> json, String field, int max) throws Rejected {
        Object value = json.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String s)) {
            throw new Rejected(field);
        }
        String clean = UNWRITABLE.matcher(s).replaceAll("").trim();
        if (clean.length() > max) {
            throw new Rejected(field);
        }
        return clean.isEmpty() ? null : clean;
    }

    private static Integer whole(Map<?, ?> json, String field, int min, int max) throws Rejected {
        Object value = json.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())
                || n.doubleValue() < min || n.doubleValue() > max) {
            throw new Rejected(field);
        }
        return n.intValue();
    }

    private static Integer year(Map<?, ?> json) throws Rejected {
        return whole(json, "year", 1800, 2200);
    }

    private static Double rating(Map<?, ?> json) throws Rejected {
        Object value = json.get("rating");
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number n) || n.doubleValue() < 0 || n.doubleValue() > 10) {
            throw new Rejected("rating");
        }
        return n.doubleValue();
    }

    private static String date(Map<?, ?> json, String field) throws Rejected {
        String value = text(json, field, 10);
        if (value != null) {
            try {
                LocalDate.parse(value);
            } catch (DateTimeParseException e) {
                throw new Rejected(field);
            }
        }
        return value;
    }

    private static String url(Map<?, ?> json, String field, String... schemes) throws Rejected {
        String value = text(json, field, 2_000);
        if (value != null) {
            boolean allowed = false;
            for (String scheme : schemes) {
                allowed |= value.startsWith(scheme + "://");
            }
            if (!allowed) {
                throw new Rejected(field);
            }
        }
        return value;
    }

    private static List<?> list(Map<?, ?> json, String field) throws Rejected {
        Object value = json.get(field);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> rows) || rows.size() > 100) {
            throw new Rejected(field);
        }
        return rows;
    }

    private static List<String> names(Map<?, ?> json, String field) throws Rejected {
        List<String> names = new ArrayList<>();
        for (Object row : list(json, field)) {
            String name = text(java.util.Collections.singletonMap(field, row), field, 100);
            if (name != null && !names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }

    private static List<MovieDetails.Actor> actors(Map<?, ?> json) throws Rejected {
        List<MovieDetails.Actor> actors = new ArrayList<>();
        for (Object row : list(json, "actors")) {
            if (!(row instanceof Map<?, ?> actor)) {
                throw new Rejected("actors");
            }
            actors.add(new MovieDetails.Actor(
                    required(actor, "name", 100), text(actor, "role", 200)));
        }
        return actors;
    }

    private static Map<String, String> externalIds(Map<?, ?> json) throws Rejected {
        Object value = json.get("externalIds");
        Map<String, String> ids = new LinkedHashMap<>();
        if (value == null) {
            return ids;
        }
        if (!(value instanceof Map<?, ?> map) || map.size() > 10) {
            throw new Rejected("externalIds");
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String source = String.valueOf(entry.getKey());
            if (!EXTERNAL_SOURCE.matcher(source).matches()) {
                throw new Rejected("externalIds");
            }
            String id = text(map, source, 100);
            if (id != null) {
                ids.put(source, id);
            }
        }
        return ids;
    }
}
