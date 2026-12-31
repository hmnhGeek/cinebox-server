package com.webvideoplayer.player.tmdb;

import java.util.List;

/** The TMDB details CineBox keeps for an imported movie. */
public record TmdbMovie(
        long id,
        String title,
        String originalTitle,
        String tagline,
        String overview,
        String releaseDate,
        Integer year,
        Integer runtimeMinutes,
        List<String> genres,
        List<String> studios,
        String countryName,
        String countryCode,
        String language,
        String homepage,
        String imdbId,
        Double rating,
        Integer votes,
        String certification,
        List<String> directors,
        List<String> writers,
        List<CastMember> cast,
        List<String> keywords,
        String posterPath,
        String backdropPath
) {

    public record CastMember(String name, String role) {
    }

    /** One row of a TMDB search. */
    public record Summary(
            long id,
            String title,
            Integer year,
            String overview,
            String posterPath,
            String originalLanguage
    ) {
    }
}
