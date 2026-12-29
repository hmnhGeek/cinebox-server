package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.MetadataProviderException.Code;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.metadata.SearchResult;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A provider that is a separate program, spoken to in JSON, one process per call.
 * Calls are made one at a time, spaced as the provider asks, remembered for a
 * while, and paused after repeated failures.
 */
@Slf4j
class ExternalMetadataProvider implements MetadataProvider {

    private static final Duration CHECK_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration DETAILS_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration SEARCH_KEPT = Duration.ofMinutes(10);
    private static final Duration DETAILS_KEPT = Duration.ofHours(1);
    private static final Duration COOLDOWN = Duration.ofMinutes(5);
    private static final int FAILURES_BEFORE_COOLDOWN = 3;
    private static final int LONGEST_QUIET_WAIT_SECONDS = 5;
    private static final int LONGEST_WAIT_SECONDS = 3600;
    private static final int MOST_REMEMBERED = 100;

    private static final Set<Code> REPORTABLE = Set.of(Code.NOT_FOUND, Code.AUTH_FAILED,
            Code.RATE_LIMITED, Code.QUOTA_EXHAUSTED, Code.BLOCKED, Code.UNAVAILABLE);

    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private record Cached(Object value, long until) {
    }

    /** The settings to send, and those of them that must never reach a log. */
    record Settings(Map<String, Object> values, List<String> secrets, List<String> missing) {
    }

    private final ProviderManifest manifest;
    private final ProviderSource source;
    private final Path dataFolder;
    private final String approved;
    private final Supplier<Settings> settings;
    private final ProcessRunner runner;
    private final ProviderImages images;
    private final ObjectMapper json;
    private final Clock clock;
    private final Sleeper sleeper;

    private final Map<String, Cached> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > MOST_REMEMBERED;
        }
    };

    private long lastStarted;
    private long pausedUntil;
    private int failures;
    private Code pausedBecause;

    ExternalMetadataProvider(
            ProviderManifest manifest,
            ProviderSource source,
            Path dataFolder,
            String approved,
            Supplier<Settings> settings,
            ProcessRunner runner,
            ProviderImages images,
            ObjectMapper json,
            Clock clock,
            Sleeper sleeper
    ) {
        this.manifest = manifest;
        this.source = source;
        this.dataFolder = dataFolder;
        this.approved = approved;
        this.settings = settings;
        this.runner = runner;
        this.images = images;
        this.json = json;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    @Override
    public String id() {
        return manifest.id();
    }

    @Override
    public String name() {
        return manifest.name();
    }

    @Override
    public Optional<String> notReadyReason() {
        if (!unchanged()) {
            return Optional.of(name() + " has changed since it was approved. Approve it again.");
        }

        List<String> missing = settings.get().missing();
        return missing.isEmpty()
                ? Optional.empty()
                : Optional.of(name() + " needs setting up: " + String.join(", ", missing) + ".");
    }

    /** Asks the provider whether it works. Ignores the cache and any pause. */
    synchronized void check() {
        call("check", Map.of(), CHECK_TIMEOUT, answer -> {
            if (!Boolean.TRUE.equals(answer.get("ok"))) {
                throw new ResponseReader.Rejected("ok");
            }
            return true;
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized List<SearchResult> search(SearchQuery query) {
        return (List<SearchResult>) remembered("search", Map.of("query", queryFields(query)),
                SEARCH_TIMEOUT, SEARCH_KEPT, ResponseReader::results);
    }

    @Override
    public synchronized MovieDetails details(String itemId) {
        return (MovieDetails) remembered("details", Map.of("id", itemId),
                DETAILS_TIMEOUT, DETAILS_KEPT, ResponseReader::movie);
    }

    @Override
    public byte[] image(String reference, ImageKind kind) {
        return images.download(reference);
    }

    private Map<String, Object> queryFields(SearchQuery query) {
        Map<String, Object> fields = new LinkedHashMap<>();
        put(fields, "title", query.title());
        put(fields, "year", query.year());
        put(fields, "id", query.itemId());
        put(fields, "code", query.code());
        put(fields, "actors", query.actors());
        put(fields, "director", query.directors());
        put(fields, "studio", query.studio());
        put(fields, "genres", query.genres());
        put(fields, "tags", query.tags());
        put(fields, "country", query.country());
        put(fields, "language", query.language());
        fields.keySet().retainAll(manifest.searchFields());
        put(fields, "fileName", query.fileName());
        return fields;
    }

    private void put(Map<String, Object> fields, String key, Object value) {
        boolean empty = value == null
                || value instanceof String s && s.isBlank()
                || value instanceof List<?> l && l.isEmpty();
        if (!empty) {
            fields.put(key, value);
        }
    }

    private interface Reading {
        Object read(Map<?, ?> answer) throws ResponseReader.Rejected;
    }

    private Object remembered(
            String operation,
            Map<String, Object> body,
            Duration timeout,
            Duration kept,
            Reading reading
    ) {
        requireReady();

        // Settings are part of the key, so changing one forgets what came before.
        String key = json.writeValueAsString(List.of(operation, body, settings.get().values()));
        long now = clock.millis();
        Cached cached = cache.get(key);

        if (cached != null && cached.until() > now) {
            return cached.value();
        }

        if (pausedUntil > now) {
            int wait = (int) Math.max(1, (pausedUntil - now + 999) / 1000);
            throw failure(pausedBecause, wait);
        }

        for (int attempt = 0; ; attempt++) {
            try {
                Object value = call(operation, body, timeout, reading);
                failures = 0;
                cache.put(key, new Cached(value, clock.millis() + kept.toMillis()));
                return value;

            } catch (MetadataProviderException e) {
                Integer wait = e.getRetryAfterSeconds();
                boolean shortWait = e.getCode() == Code.RATE_LIMITED
                        && wait != null && wait <= LONGEST_QUIET_WAIT_SECONDS;

                if (shortWait && attempt < 2) {
                    pause(wait * 1000L);
                    continue;
                }

                noteFailure(e);
                throw e;
            }
        }
    }

    private void noteFailure(MetadataProviderException e) {
        // These are answers, or for the administrator to fix, not a struggling source.
        if (e.getCode() == Code.NOT_FOUND || e.getCode() == Code.AUTH_FAILED
                || e.getCode() == Code.NOT_INSTALLED) {
            return;
        }

        failures++;
        long wait = 0;

        if (failures >= FAILURES_BEFORE_COOLDOWN) {
            wait = COOLDOWN.toMillis();
        }
        if (e.getRetryAfterSeconds() != null) {
            wait = Math.max(wait, e.getRetryAfterSeconds() * 1000L);
        }
        if (wait > 0) {
            pausedUntil = clock.millis() + wait;
            pausedBecause = e.getCode();
        }
    }

    private void requireReady() {
        notReadyReason().ifPresent(reason -> {
            throw new MetadataProviderException(Code.NOT_READY, reason);
        });
    }

    private Object call(
            String operation,
            Map<String, Object> body,
            Duration timeout,
            Reading reading
    ) {
        requireReady();
        Settings current = settings.get();

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("protocolVersion", ProviderManifest.PROTOCOL_VERSION);
        request.put("op", operation);
        request.put("settings", current.values());
        request.putAll(body);

        space();

        ProcessRunner.Result result;
        try {
            byte[] input = json.writeValueAsBytes(request);
            result = source.withFiles(approved,
                    folder -> runner.run(manifest.command(), folder, dataFolder, input, timeout));
        } catch (IOException e) {
            log.warn("Provider {} could not be prepared: {}", id(), e.toString());
            throw new MetadataProviderException(Code.CRASHED, name() + " could not be started.");
        } catch (ProcessRunner.CrashedException e) {
            log.warn("Provider {} crashed: {}", id(), redact(e.log, current));
            throw new MetadataProviderException(Code.CRASHED, name() + " " + e.getMessage() + ".");
        } catch (MetadataProviderException e) {
            throw new MetadataProviderException(e.getCode(), name() + " " + e.getMessage() + ".");
        }

        if (!result.log().isBlank()) {
            log.debug("Provider {}: {}", id(), redact(result.log(), current));
        }

        Map<?, ?> answer;
        try {
            answer = json.readValue(result.output(), Map.class);
        } catch (RuntimeException e) {
            answer = null;
        }
        if (answer == null) {
            throw badResponse("it is not a JSON object", current);
        }

        if (answer.get("error") != null) {
            throw reported(answer.get("error"), current);
        }

        try {
            return reading.read(answer);
        } catch (ResponseReader.Rejected e) {
            throw badResponse("the field \"" + e.getMessage() + "\"", current);
        }
    }

    private MetadataProviderException reported(Object error, Settings current) {
        if (!(error instanceof Map<?, ?> map) || !(map.get("code") instanceof String text)) {
            return badResponse("an error without a code", current);
        }

        Code code = REPORTABLE.stream().filter(c -> c.name().equals(text)).findFirst().orElse(null);
        if (code == null) {
            return badResponse("an unknown error code", current);
        }

        if (map.get("detail") != null) {
            log.warn("Provider {} reported {}: {}", id(), code,
                    redact(String.valueOf(map.get("detail")), current));
        }

        Integer wait = map.get("retryAfterSeconds") instanceof Number n && n.intValue() > 0
                ? Math.min(n.intValue(), LONGEST_WAIT_SECONDS)
                : null;

        return failure(code, wait);
    }

    private MetadataProviderException failure(Code code, Integer wait) {
        String message = switch (code) {
            case NOT_FOUND -> name() + " found no matches.";
            case AUTH_FAILED -> "Check the settings of " + name() + ".";
            case RATE_LIMITED -> name() + " is busy. Try again"
                    + (wait == null ? " shortly." : " in " + wait + " s.");
            case QUOTA_EXHAUSTED -> "Today's limit for " + name() + " is used up.";
            case BLOCKED -> name() + " is refusing automated requests right now.";
            default -> name() + " can't be reached right now.";
        };
        return new MetadataProviderException(code, message, wait);
    }

    private MetadataProviderException badResponse(String what, Settings current) {
        log.warn("Provider {} sent an answer CineBox can't use: {}", id(), redact(what, current));
        return new MetadataProviderException(Code.BAD_RESPONSE,
                name() + " sent an answer CineBox can't use.");
    }

    private String redact(String text, Settings current) {
        for (String secret : current.secrets()) {
            text = text.replace(secret, "<secret>");
        }
        return text.length() > 4_000 ? text.substring(text.length() - 4_000) : text;
    }

    private boolean unchanged() {
        try {
            return source.fingerprint().equals(approved);
        } catch (IOException e) {
            return false;
        }
    }

    private void space() {
        long wait = lastStarted + manifest.minIntervalMs() - clock.millis();
        if (lastStarted != 0 && wait > 0) {
            pause(wait);
        }
        lastStarted = clock.millis();
    }

    private void pause(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MetadataProviderException(Code.UNAVAILABLE, name() + " was interrupted.");
        }
    }
}
