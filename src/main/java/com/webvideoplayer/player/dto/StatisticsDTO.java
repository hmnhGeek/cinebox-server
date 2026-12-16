package com.webvideoplayer.player.dto;

import java.util.List;

/** Library statistics, limited to collections whose folders are available. */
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
        List<CollectionStats> collections,
        Record longest,
        Record largest
) {

    public record Count(String name, long count) {
    }

    public record CollectionStats(
            String id,
            String title,
            long movies,
            long runtimeSeconds,
            long sizeBytes,
            long watched
    ) {
    }

    /** A movie holding a record; value is seconds or bytes. */
    public record Record(String title, long value) {
    }

    public static StatisticsDTO empty() {
        return new StatisticsDTO(0, 0, 0, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), null, null);
    }
}
