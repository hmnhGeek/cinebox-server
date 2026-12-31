package com.webvideoplayer.player.tmdb;

import java.util.Optional;
import java.util.Objects;
import java.util.Comparator;
import com.webvideoplayer.player.tmdb.TmdbMovie.CastMember;
import com.webvideoplayer.player.tmdb.TmdbMovie.Summary;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Minimal TMDB client (search, movie details, images).
 *
 * Both credential styles are accepted: the short v3 API key (sent as a
 * query parameter) and the long v4 read access token (sent as a bearer
 * header). The key is never logged.
 */
@Slf4j
@Component
public class TmdbClient {

    /*
     * TMDB's official API host is blocked by some internet providers, so
     * its official alternate host is used as a fallback.
     */
    private static final List<String> API_BASES = List.of(
            "https://api.themoviedb.org/3",
            "https://api.tmdb.org/3"
    );
    private static final String IMAGE_BASE = "https://image.tmdb.org/t/p/";
    private static final long MAX_IMAGE_BYTES = 15L * 1024 * 1024;
    private static final int MAX_CAST = 30;
    private static final Pattern IMAGE_PATH =
            Pattern.compile("/[A-Za-z0-9_-]{5,80}\\.(jpg|jpeg|png)");

    private final RestClient client;
    private final List<RestClient> apiClients;
    private final ObjectMapper objectMapper;

    /** Index of the API host that worked last, tried first next time. */
    private volatile int preferredHost = 0;

    public TmdbClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(30));

        this.client = RestClient.builder()
                .requestFactory(factory)
                .build();

        this.apiClients = API_BASES.stream()
                .map(base -> RestClient.builder()
                        .baseUrl(base)
                        .requestFactory(factory)
                        .build())
                .toList();
    }

    /** Throws when TMDB does not accept the key. */
    public void verifyKey(String apiKey) {
        getJson(apiKey, "/configuration", Map.of());
    }

    public List<Summary> search(String apiKey, String title, Integer year) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("query", title);
        params.put("include_adult", "false");
        params.put("language", "en-US");

        if (year != null) {
            params.put("year", year.toString());
        }

        Map<String, Object> json = getJson(apiKey, "/search/movie", params);
        List<Summary> found = new ArrayList<>();

        for (Object row : list(json.get("results"))) {
            summaryOf(map(row)).ifPresent(found::add);
        }

        return found;
    }

    /** The TMDB id of the best known person of this name. */
    public Optional<Long> findPerson(String apiKey, String name) {
        Map<String, Object> json = getJson(apiKey, "/search/person",
                Map.of("query", name, "include_adult", "false", "language", "en-US"));
        return list(json.get("results")).stream()
                .map(row -> number(map(row).get("id")))
                .filter(Objects::nonNull)
                .findFirst();
    }

    /** The films a person acted in, or directed, best known first. */
    public List<Summary> filmsOf(String apiKey, long personId, boolean directed) {
        Map<String, Object> json = getJson(apiKey, "/person/" + personId + "/movie_credits",
                Map.of("language", "en-US"));
        Map<Long, Summary> found = new LinkedHashMap<>();

        list(json.get(directed ? "crew" : "cast")).stream()
                .map(this::map)
                .filter(movie -> !Boolean.TRUE.equals(movie.get("adult")))
                .filter(movie -> !directed || "Director".equals(text(movie.get("job"))))
                .sorted(Comparator.comparingDouble((Map<String, Object> movie) ->
                        movie.get("popularity") instanceof Number n ? n.doubleValue() : 0).reversed())
                .forEach(movie -> summaryOf(movie)
                        .ifPresent(summary -> found.putIfAbsent(summary.id(), summary)));

        return new ArrayList<>(found.values());
    }

    private Optional<Summary> summaryOf(Map<String, Object> movie) {
        Long id = number(movie.get("id"));

        if (id == null || text(movie.get("title")) == null) {
            return Optional.empty();
        }

        return Optional.of(new Summary(
                id,
                text(movie.get("title")),
                yearOf(text(movie.get("release_date"))),
                text(movie.get("overview")),
                text(movie.get("poster_path")),
                text(movie.get("original_language"))
        ));
    }

    public TmdbMovie details(String apiKey, long id) {
        Map<String, Object> m = getJson(
                apiKey,
                "/movie/" + id,
                Map.of(
                        "language", "en-US",
                        "append_to_response",
                        "credits,release_dates,keywords"
                )
        );

        String title = text(m.get("title"));

        if (title == null) {
            throw new TmdbException(404, "TMDB has no such movie");
        }

        String releaseDate = text(m.get("release_date"));

        List<String> directors = new ArrayList<>();
        Set<String> writers = new LinkedHashSet<>();

        for (Object row : list(map(m.get("credits")).get("crew"))) {
            Map<String, Object> crew = map(row);
            String name = text(crew.get("name"));
            String job = text(crew.get("job"));

            if (name == null || job == null) {
                continue;
            }

            if (job.equals("Director") && !directors.contains(name)) {
                directors.add(name);
            } else if (job.equals("Screenplay")
                    || job.equals("Writer")
                    || job.equals("Story")) {
                writers.add(name);
            }
        }

        List<CastMember> cast = new ArrayList<>();

        for (Object row : list(map(m.get("credits")).get("cast"))) {
            Map<String, Object> person = map(row);
            String name = text(person.get("name"));

            if (name != null && cast.size() < MAX_CAST) {
                cast.add(new CastMember(name, text(person.get("character"))));
            }
        }

        List<String> keywords = new ArrayList<>();

        for (Object row : list(map(m.get("keywords")).get("keywords"))) {
            String name = text(map(row).get("name"));

            if (name != null) {
                keywords.add(name);
            }
        }

        Map<String, Object> country = firstMap(m.get("production_countries"));
        Map<String, Object> language = firstMap(m.get("spoken_languages"));

        return new TmdbMovie(
                id,
                title,
                text(m.get("original_title")),
                text(m.get("tagline")),
                text(m.get("overview")),
                releaseDate,
                yearOf(releaseDate),
                intOrNull(m.get("runtime")),
                names(m.get("genres")),
                names(m.get("production_companies")),
                text(country.get("name")),
                text(country.get("iso_3166_1")),
                text(language.get("english_name")),
                text(m.get("homepage")),
                text(m.get("imdb_id")),
                m.get("vote_average") instanceof Number n
                        ? n.doubleValue()
                        : null,
                intOrNull(m.get("vote_count")),
                usCertification(map(m.get("release_dates"))),
                directors,
                List.copyOf(writers),
                cast,
                keywords,
                text(m.get("poster_path")),
                text(m.get("backdrop_path"))
        );
    }

    /**
     * Where a film can be watched in one country, as "kind|service" lines. TMDB has this from
     * JustWatch.
     */
    public List<String> watchServices(String apiKey, long id, String region) {
        Map<String, Object> country = map(map(getJson(apiKey, "/movie/" + id + "/watch/providers", Map.of())
                .get("results")).get(region));
        Set<String> found = new LinkedHashSet<>();
        for (String[] kind : new String[][]{{"free", "free"}, {"ads", "free"}, {"flatrate", "stream"},
                {"rent", "rent"}, {"buy", "buy"}}) {
            for (Object row : list(country.get(kind[0]))) {
                String name = text(map(row).get("provider_name"));
                if (name != null) {
                    found.add(kind[1] + "|" + name);
                }
            }
        }
        return List.copyOf(found);
    }

    /**
     * Downloads an image, or returns null when it is missing, too large
     * or not a JPEG/PNG. Only the fixed TMDB image host is contacted.
     */
    public byte[] downloadImage(String imagePath, String size) {
        if (imagePath == null || !IMAGE_PATH.matcher(imagePath).matches()) {
            return null;
        }

        try {
            byte[] bytes = client.get()
                    .uri(URI.create(IMAGE_BASE + size + imagePath))
                    .retrieve()
                    .body(byte[].class);

            if (bytes == null
                    || bytes.length < 100
                    || bytes.length > MAX_IMAGE_BYTES) {
                return null;
            }

            boolean jpeg = (bytes[0] & 0xFF) == 0xFF
                    && (bytes[1] & 0xFF) == 0xD8;
            boolean png = (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50;

            return jpeg || png ? bytes : null;

        } catch (RestClientException e) {
            log.warn("TMDB image download failed: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    /* ----------------------------------------------------------------- */

    private Map<String, Object> getJson(
            String apiKey,
            String path,
            Map<String, String> params
    ) {
        boolean bearer = apiKey.startsWith("eyJ");

        Map<String, Object> variables = new LinkedHashMap<>(params);

        if (!bearer) {
            variables.put("api_key", apiKey);
        }

        int hosts = apiClients.size();
        int first = preferredHost;

        for (int attempt = 0; attempt < hosts; attempt++) {
            int index = (first + attempt) % hosts;

            try {
                RestClient.RequestHeadersSpec<?> request = apiClients
                        .get(index)
                        .get()
                        .uri(uri -> {
                            uri.path(path);
                            variables.keySet().forEach(name ->
                                    uri.queryParam(name, "{" + name + "}")
                            );
                            return uri.build(variables);
                        });

                if (bearer) {
                    request = request.header(
                            "Authorization", "Bearer " + apiKey
                    );
                }

                String body = request.retrieve().body(String.class);
                preferredHost = index;

                return map(objectMapper.readValue(body, Map.class));

            } catch (RestClientResponseException e) {
                // TMDB answered, so this host is reachable.
                preferredHost = index;
                int status = e.getStatusCode().value();

                throw new TmdbException(
                        status,
                        status == 401 || status == 403
                                ? "TMDB rejected the API key"
                                : status == 404
                                ? "TMDB could not find that"
                                : status == 429
                                ? "TMDB is rate limiting requests, try again shortly"
                                : "TMDB returned an error (" + status + ")"
                );
            } catch (RestClientException e) {
                // Could not connect (blocked or offline): try the next host.
            }
        }

        throw new TmdbException(0, "Couldn't reach TMDB");
    }

    private String usCertification(Map<String, Object> releaseDates) {
        for (Object row : list(releaseDates.get("results"))) {
            Map<String, Object> country = map(row);

            if (!"US".equals(text(country.get("iso_3166_1")))) {
                continue;
            }

            for (Object release : list(country.get("release_dates"))) {
                String certification =
                        text(map(release).get("certification"));

                if (certification != null) {
                    return certification;
                }
            }
        }

        return null;
    }

    private List<String> names(Object value) {
        List<String> names = new ArrayList<>();

        for (Object row : list(value)) {
            String name = text(map(row).get("name"));

            if (name != null) {
                names.add(name);
            }
        }

        return names;
    }

    private Map<String, Object> firstMap(Object value) {
        List<?> rows = list(value);
        return rows.isEmpty() ? Map.of() : map(rows.getFirst());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();
    }

    private List<?> list(Object value) {
        return value instanceof List<?> l ? l : List.of();
    }

    private String text(Object value) {
        if (value instanceof String s && !s.isBlank()) {
            return s.trim();
        }

        return null;
    }

    private Long number(Object value) {
        return value instanceof Number n ? n.longValue() : null;
    }

    private Integer intOrNull(Object value) {
        return value instanceof Number n && n.intValue() > 0
                ? n.intValue()
                : null;
    }

    private Integer yearOf(String date) {
        if (date == null || date.length() < 4) {
            return null;
        }

        try {
            return Integer.parseInt(date.substring(0, 4));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
