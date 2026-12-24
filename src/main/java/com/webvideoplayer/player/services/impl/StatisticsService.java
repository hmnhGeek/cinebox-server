package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.StatisticsDTO;
import com.webvideoplayer.player.dto.StatisticsDTO.CollectionStats;
import com.webvideoplayer.player.dto.StatisticsDTO.Count;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.repositories.StatisticsRepository;
import com.webvideoplayer.player.repositories.StatisticsRepository.MovieRow;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StatisticsService {

    private static final int TOP = 10;

    private final CollectionService collectionService;
    private final StatisticsRepository repository;
    private final CurrentUser currentUser;

    /**
     * @param selected collection ids to include; null or empty means all.
     *                 Ids that are unknown or unavailable are ignored.
     */
    public StatisticsDTO getStatistics(List<String> selected) {
        // Checked once, so every number describes the same set of collections.
        List<Collection> available = collectionService.getMovieCollections();
        List<StatisticsDTO.Option> options = available.stream()
                .map(collection -> new StatisticsDTO.Option(collection.getId(), collection.getTitle()))
                .toList();

        List<Collection> collections = selected == null || selected.isEmpty()
                ? available
                : available.stream()
                        .filter(collection -> selected.contains(collection.getId()))
                        .toList();

        if (collections.isEmpty()) {
            return StatisticsDTO.empty(options);
        }

        List<String> ids = collections.stream().map(Collection::getId).toList();
        List<MovieRow> movies = repository.findMovies(ids, currentUser.id());
        List<Integer> years = repository.findYears(ids);

        Map<String, List<MovieRow>> byCollection = movies.stream()
                .collect(Collectors.groupingBy(MovieRow::collectionId));

        List<CollectionStats> collectionStats = collections.stream()
                .map(collection -> {
                    List<MovieRow> rows = byCollection.getOrDefault(collection.getId(), List.of());
                    return new CollectionStats(
                            collection.getId(),
                            collection.getTitle(),
                            rows.size(),
                            sum(rows, StatisticsService::seconds),
                            sum(rows, StatisticsService::size),
                            count(rows, StatisticsService::isWatched),
                            artwork(rows));
                })
                .sorted(Comparator.comparingLong(CollectionStats::movies).reversed())
                .toList();

        // Fetched in full: only the top names are returned, but "Others" counts the rest.
        Map<String, List<Count>> rankings = Map.of(
                "genres", repository.countGenres(ids, Pageable.unpaged()),
                "actors", repository.countPeople(ids, "ACTOR", Pageable.unpaged()),
                "directors", repository.countPeople(ids, "DIRECTOR", Pageable.unpaged()),
                "studios", repository.countStudios(ids, Pageable.unpaged()),
                "tags", repository.countTags(ids, Pageable.unpaged()));
        Map<String, Long> others = rankings.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().stream()
                        .skip(TOP)
                        .mapToLong(Count::count)
                        .sum()));

        return new StatisticsDTO(
                movies.size(),
                sum(movies, StatisticsService::seconds),
                sum(movies, StatisticsService::size),
                count(movies, StatisticsService::isWatched),
                count(movies, StatisticsService::isInProgress),
                years.size(),
                top(rankings.get("genres")),
                decades(years),
                distribution(movies, MovieRow::resolution),
                distribution(movies, MovieRow::videoCodec),
                top(rankings.get("actors")),
                top(rankings.get("directors")),
                top(rankings.get("studios")),
                top(rankings.get("tags")),
                others,
                collectionStats,
                options,
                record(movies, StatisticsService::seconds),
                record(movies, StatisticsService::size),
                coverArtwork(collectionStats, byCollection));
    }

    private static List<Count> top(List<Count> ranking) {
        return ranking.stream().limit(TOP).toList();
    }

    // Every movie is a candidate: the report stops as soon as it has enough posters.
    private static List<String> artwork(List<MovieRow> rows) {
        return rows.stream()
                .sorted(Comparator.comparing(MovieRow::title,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .map(MovieRow::id)
                .toList();
    }

    /** Takes one movie from each collection in turn, so no collection fills the cover. */
    private static List<String> coverArtwork(
            List<CollectionStats> collections,
            Map<String, List<MovieRow>> byCollection
    ) {
        List<List<String>> queues = collections.stream()
                .map(collection -> artwork(
                        byCollection.getOrDefault(collection.id(), List.of())))
                .toList();

        List<String> picked = new ArrayList<>();
        int longest = queues.stream().mapToInt(List::size).max().orElse(0);
        for (int turn = 0; turn < longest; turn++) {
            for (List<String> queue : queues) {
                if (turn < queue.size()) {
                    picked.add(queue.get(turn));
                }
            }
        }
        return picked;
    }

    private static List<Count> decades(List<Integer> years) {
        Map<Integer, Long> counts = years.stream()
                .filter(Objects::nonNull)
                .filter(year -> year > 1800)
                .collect(Collectors.groupingBy(
                        year -> year / 10 * 10, TreeMap::new, Collectors.counting()));

        return counts.entrySet().stream()
                .map(entry -> new Count(entry.getKey() + "s", entry.getValue()))
                .toList();
    }

    private static List<Count> distribution(List<MovieRow> rows, Function<MovieRow, String> key) {
        return rows.stream()
                .map(key)
                .filter(value -> value != null && !value.isBlank())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet().stream()
                .map(entry -> new Count(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(Count::count).reversed()
                        .thenComparing(Count::name))
                .toList();
    }

    private static StatisticsDTO.Record record(List<MovieRow> rows, ToLongFunction<MovieRow> value) {
        return rows.stream()
                .filter(row -> value.applyAsLong(row) > 0)
                .max(Comparator.comparingLong(value))
                .map(row -> new StatisticsDTO.Record(row.id(), row.title(), value.applyAsLong(row)))
                .orElse(null);
    }

    private static long sum(List<MovieRow> rows, ToLongFunction<MovieRow> value) {
        return rows.stream().mapToLong(value).sum();
    }

    private static long count(List<MovieRow> rows, Predicate<MovieRow> test) {
        return rows.stream().filter(test).count();
    }

    private static long seconds(MovieRow row) {
        if (row.catalogSeconds() != null) {
            return row.catalogSeconds();
        }
        return row.probedSeconds() == null ? 0 : row.probedSeconds();
    }

    private static long size(MovieRow row) {
        return row.sizeBytes() == null ? 0 : row.sizeBytes();
    }

    private static boolean isWatched(MovieRow row) {
        return Boolean.TRUE.equals(row.completed());
    }

    private static boolean isInProgress(MovieRow row) {
        return !isWatched(row) && row.positionSeconds() != null && row.positionSeconds() > 0;
    }
}
