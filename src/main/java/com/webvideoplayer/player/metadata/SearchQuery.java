package com.webvideoplayer.player.metadata;

import java.util.List;

/**
 * What to search for. A provider is only sent the fields it declares, apart from
 * the file name, which it always gets.
 */
public record SearchQuery(
        String title,
        Integer year,
        String fileName,
        String itemId,
        String code,
        List<String> actors,
        List<String> directors,
        String studio,
        List<String> genres,
        List<String> tags,
        String country,
        String language
) {

    public static SearchQuery of(String title, Integer year, String fileName) {
        return new SearchQuery(title, year, fileName, null, null,
                List.of(), List.of(), null, List.of(), List.of(), null, null);
    }

    /** The same filters, for this file and these title and year. */
    public SearchQuery forFile(String newTitle, Integer newYear, String newFileName) {
        return new SearchQuery(newTitle, newYear, newFileName, itemId, code,
                actors, directors, studio, genres, tags, country, language);
    }

    public SearchQuery withoutYear() {
        return new SearchQuery(title, null, fileName, itemId, code,
                actors, directors, studio, genres, tags, country, language);
    }
}
