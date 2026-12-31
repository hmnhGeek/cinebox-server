package com.webvideoplayer.player.dto;

import java.util.List;

public final class WishlistDtos {

    /** {@code kind} is stream, free, rent or buy. */
    public record WatchOption(String kind, String name) {
    }

    /**
     * @param inLibrary  true while the matched library film is still there
     * @param removed    true when there was a matched film and it has gone
     */
    public record Entry(String id, String title, Integer year, String plot, String genres, String director,
                        Integer runtimeMinutes, String note, String link, List<WatchOption> services,
                        boolean got, boolean inLibrary, boolean removed, String collectionId,
                        String mediaItemId, Integer halfStars, String watchedOn, String gotOn,
                        boolean byHand, boolean checked, String addedOn, String poster, String backdrop) {
    }

    /** A wanted film that appears to be in the library now. */
    /** What to search for. The title may be left out when an actor or director is named. */
    public record Query(String title, String year, String actor, String director, String language) {
        public static Query titled(String title) {
            return new Query(title, null, null, null, null);
        }
    }

    /** A library film that can be marked as the wanted one. */
    public record Owned(String mediaItemId, String title, Integer year, String collectionName) {
    }

    public record Arrival(String entryId, String title, String collectionName, String mediaItemId) {
    }

    public record Page(List<Entry> entries, List<Arrival> arrived, String region) {
    }

    public record Match(int index, String title, Integer year, String overview, String providerName,
                        boolean hasPoster, boolean onList) {
    }

    public record Matches(String token, List<Match> results, List<String> problems) {
    }

    private WishlistDtos() {
    }
}
