package com.webvideoplayer.player.metadata;

import java.util.List;
import java.util.Map;

/**
 * Everything a provider can say about a film. Only the ID and title are required;
 * other values are null, and lists empty, when the source has none.
 *
 * @param externalIds the film's ID on other sites, such as "imdb"
 * @param poster      a reference that {@link MetadataProvider#image} understands
 * @param backdrop    the same; saved as the movie folder's thumbnail
 */
public record MovieDetails(
        String id,
        String title,
        String originalTitle,
        String sortTitle,
        String tagline,
        String plot,
        String outline,
        Integer year,
        String premiered,
        String releaseDate,
        Integer runtimeMinutes,
        String country,
        String originalCountry,
        String language,
        String website,
        String mpaa,
        Double rating,
        Integer votes,
        Map<String, String> externalIds,
        List<String> genres,
        List<String> studios,
        List<String> directors,
        List<String> writers,
        List<Actor> actors,
        List<String> tags,
        String poster,
        String backdrop,
        List<ExtraDetail> extra
) {

    public record Actor(String name, String role) {
    }
}
