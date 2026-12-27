package com.webvideoplayer.player.dto;

import java.util.List;

public final class DiaryDtos {

    private DiaryDtos() {
    }

    public record Entry(String id, String watchedOn, String note) {
    }

    /** One film's page: the viewer's rating (null when unrated) and viewings. */
    public record FilmDiary(Integer halfStars, List<Entry> entries) {
    }

    public record Year(String year, long count) {
    }

    /** One line of the diary page. */
    public record DiaryLine(String id, String watchedOn, String note, String mediaItemId,
                            String collectionId, String title, String posterUrl, Integer halfStars) {
    }

    public record RatingRequest(Integer halfStars) {
    }

    public record EntryRequest(String watchedOn, String note) {
    }
}
