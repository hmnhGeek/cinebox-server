package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.SimilarTitleDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Films like a given one, worked out from what the catalogue already knows. In order of
 * weight: tags, genres, cast, studio, director. Limited to the film collections the viewer may see. No AI, nothing
 * is written.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SimilarTitleService {

    private static final int SHOWN = 18;
    private static final int PER_FACET = 500;
    private static final int ACTORS = 5;

    private static final int GENRE = 4;
    private static final int ACTOR = 3;
    private static final int STUDIO = 2;
    private static final int DIRECTOR = 1;

    /** All shared tags together count for no more than this, however many there are. */
    private static final int TAGS_AT_MOST = 15;

    /** A shared director, or one very common tag, is not enough on its own. */
    private static final int MINIMUM = 2;

    private final CollectionService collectionService;
    private final MediaItemRepository mediaItemRepository;

    private record Match(MediaItem item, int score) {
    }

    public List<SimilarTitleDTO> similarTo(String mediaItemId) {
        List<String> collectionIds = collectionService.getAllCollections()
                .stream()
                .filter(collection -> collection.kind().hasFilmFeatures())
                .map(Collection::getId)
                .toList();

        MediaItem reference = mediaItemRepository.findById(mediaItemId).orElse(null);

        if (reference == null || !collectionIds.contains(reference.getCollection().getId())) {
            return List.of();
        }

        VideoMetadata film = collectionService.mapToVideoMetadata(List.of(reference)).getFirst();
        Map<String, Match> matches = new HashMap<>();
        Pageable page = PageRequest.of(0, PER_FACET);

        Map<String, Match> tagMatches = new HashMap<>();
        orEmpty(film.getTags()).forEach(tag -> {
            Page<MediaItem> tagged = mediaItemRepository.findVideosByTag(tag.getId(), collectionIds, page);
            add(tagMatches, tagWeight(tagged.getTotalElements()), tagged);
        });
        tagMatches.forEach((id, match) -> matches.put(id,
                new Match(match.item(), Math.min(match.score(), TAGS_AT_MOST))));

        orEmpty(film.getGenres()).forEach(genre -> add(matches, GENRE,
                mediaItemRepository.findVideosByGenre(genre.getId(), collectionIds, page)));
        orEmpty(film.getActors()).stream().limit(ACTORS).forEach(actor -> add(matches, ACTOR,
                mediaItemRepository.findVideosByActor(actor.getId(), collectionIds, page)));
        orEmpty(film.getStudios()).forEach(studio -> add(matches, STUDIO,
                mediaItemRepository.findVideosByStudio(studio.getId(), collectionIds, page)));
        orEmpty(film.getDirectors()).forEach(director -> add(matches, DIRECTOR,
                mediaItemRepository.findVideosByDirector(director.getId(), collectionIds, page)));

        matches.remove(mediaItemId);

        List<MediaItem> best = matches.values()
                .stream()
                .filter(match -> match.score() >= MINIMUM)
                .sorted(Comparator.comparingInt(Match::score).reversed()
                        .thenComparing(match -> match.item().getTitle(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(match -> match.item().getId()))
                .limit(SHOWN)
                .map(Match::item)
                .toList();

        return collectionService.mapToVideoMetadata(best)
                .stream()
                .map(video -> new SimilarTitleDTO(
                        video.getId(), video.getCollectionId(), video.getTitle(), video.getYear()))
                .toList();
    }

    /** A rare tag says more about a film than one that half the library carries. */
    static int tagWeight(long filmsWithTag) {
        if (filmsWithTag <= 3) return 5;
        if (filmsWithTag <= 6) return 4;
        if (filmsWithTag <= 12) return 3;
        if (filmsWithTag <= 25) return 2;
        return 1;
    }

    private static void add(Map<String, Match> matches, int weight, Page<MediaItem> items) {
        items.forEach(item -> matches.merge(item.getId(), new Match(item, weight),
                (held, more) -> new Match(held.item(), held.score() + more.score())));
    }

    private static <T> List<T> orEmpty(List<T> values) {
        return values == null ? List.of() : values.stream().filter(java.util.Objects::nonNull).toList();
    }
}
