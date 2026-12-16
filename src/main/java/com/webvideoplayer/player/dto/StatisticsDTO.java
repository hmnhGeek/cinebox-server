package com.webvideoplayer.player.dto;

import java.util.List;
import java.util.Map;

/**
 * Library statistics, limited to collections whose folders are available and,
 * when a filter is given, to the selected ones. {@code available} always lists
 * every collection that can be selected.
 */
public record StatisticsDTO(
        long movies,
        long runtimeSeconds,
        long sizeBytes,
        long watched,
        long inProgress,
        long withMetadata,
        List<Count> genres,
        List<Count> decades,
        List<Count> resolutions,
        List<Count> videoCodecs,
        List<Count> actors,
        List<Count> directors,
        List<Count> studios,
        List<Count> tags,
        Map<String, Long> others,
        List<CollectionStats> collections,
        List<Option> available,
        Record longest,
        Record largest,
        List<String> artwork
) {

    public record Count(String name, long count) {
    }

    public record Option(String id, String title) {
    }

    public record CollectionStats(
            String id,
            String title,
            long movies,
            long runtimeSeconds,
            long sizeBytes,
            long watched,
            List<String> artwork
    ) {
    }

    /** A movie holding a record; value is seconds or bytes. */
    public record Record(String id, String title, long value) {
    }

    public static StatisticsDTO empty(List<Option> available) {
        return new StatisticsDTO(0, 0, 0, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                Map.of(), List.of(), available, null, null, List.of());
    }
}
