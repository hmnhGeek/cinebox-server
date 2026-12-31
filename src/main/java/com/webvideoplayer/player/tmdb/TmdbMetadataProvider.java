package com.webvideoplayer.player.tmdb;

import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.metadata.SearchResult;
import com.webvideoplayer.player.services.impl.TmdbSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TMDB as a metadata provider. Built in, and uses the key saved in Settings. */
@Component
@RequiredArgsConstructor
public class TmdbMetadataProvider implements MetadataProvider {

    private static final Pattern TMDB_ID = Pattern.compile(
            "(?:(?:https?://)?(?:www\\.)?themoviedb\\.org/movie/)?(\\d{1,12})(?:[-/?#].*)?");

    private final TmdbSettingsService settings;
    private final TmdbClient client;

    @Override
    public String id() {
        return "tmdb";
    }

    @Override
    public String name() {
        return "TMDB";
    }

    @Override
    public Optional<String> notReadyReason() {
        return settings.getApiKey().isPresent()
                ? Optional.empty()
                : Optional.of("Adding a film needs a TMDB API key. Add it in "
                        + "Settings under Metadata providers, then try again.");
    }

    @Override
    public List<SearchResult> search(SearchQuery query) {
        if (query.itemId() != null) {
            return List.of(byId(query.itemId()));
        }

        return client.search(apiKey(), query.title(), query.year()).stream()
                .map(match -> new SearchResult(
                        Long.toString(match.id()),
                        match.title(),
                        null,
                        match.year(),
                        match.overview(),
                        match.posterPath()))
                .toList();
    }

    private SearchResult byId(String asked) {
        Matcher id = TMDB_ID.matcher(asked.trim());

        if (!id.matches()) {
            throw new MetadataProviderException(MetadataProviderException.Code.NOT_FOUND,
                    "That isn't a TMDB movie ID or page address");
        }

        TmdbMovie movie = client.details(apiKey(), Long.parseLong(id.group(1)));
        return new SearchResult(Long.toString(movie.id()), movie.title(), null,
                movie.year(), movie.overview(), movie.posterPath());
    }

    @Override
    public MovieDetails details(String itemId) {
        return toDetails(client.details(apiKey(), Long.parseLong(itemId)));
    }

    @Override
    public byte[] image(String reference, ImageKind kind) {
        return client.downloadImage(reference, kind == ImageKind.POSTER ? "w500" : "w1280");
    }

    private String apiKey() {
        return settings.getApiKey().orElseThrow(
                () -> new TmdbException(401, "The TMDB API key is no longer set"));
    }

    private MovieDetails toDetails(TmdbMovie movie) {
        Map<String, String> externalIds = new LinkedHashMap<>();

        if (movie.imdbId() != null) {
            externalIds.put("imdb", movie.imdbId());
        }

        return new MovieDetails(
                Long.toString(movie.id()),
                movie.title(),
                movie.originalTitle(),
                movie.title(),
                movie.tagline(),
                movie.overview(),
                movie.overview(),
                movie.year(),
                movie.releaseDate(),
                movie.releaseDate(),
                movie.runtimeMinutes(),
                movie.countryName(),
                movie.countryCode(),
                movie.language(),
                movie.homepage(),
                movie.certification(),
                movie.rating(),
                movie.votes(),
                externalIds,
                movie.genres(),
                movie.studios(),
                movie.directors(),
                movie.writers(),
                movie.cast().stream()
                        .map(member -> new MovieDetails.Actor(member.name(), member.role()))
                        .toList(),
                movie.keywords(),
                movie.posterPath(),
                movie.backdropPath(),
                List.of());
    }
}
