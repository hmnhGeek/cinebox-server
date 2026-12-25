package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.ActorBrowseDTO;
import com.webvideoplayer.player.dto.SearchSuggestionItem;
import com.webvideoplayer.player.dto.SearchSuggestionsResponse;
import com.webvideoplayer.player.dto.StudioSuggestion;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SearchService {

    private static final int DEFAULT_SUGGESTION_LIMIT = 8;
    private static final int MAX_SUGGESTION_LIMIT = 12;
    private static final int MAX_ACTOR_SUGGESTIONS = 4;
    private static final int MAX_STUDIO_SUGGESTIONS = 4;
    private static final int MAX_STUDIO_RESULTS = 48;

    private final ActorDirectory actorDirectory;
    private final MediaItemRepository mediaItemRepository;
    private final CollectionService collectionService;
    private final StudioRepository studioRepository;
    private final StudioBannerService studioBannerService;

    public SearchSuggestionsResponse getSuggestions(
            String query,
            int requestedLimit
    ) {
        String normalizedQuery = normalizeQuery(query);

        if (normalizedQuery.length() < 2) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Search query must contain at least 2 characters"
            );
        }

        int limit = requestedLimit <= 0
                ? DEFAULT_SUGGESTION_LIMIT
                : Math.min(requestedLimit, MAX_SUGGESTION_LIMIT);

        List<String> collectionIds = getAvailableCollectionIds();

        // Find matching actors, including those known only from photo albums.
        Page<Person> actorPage = actorDirectory.find(
                normalizedQuery,
                collectionIds,
                false,
                PageRequest.of(0, MAX_ACTOR_SUGGESTIONS)
        );

        List<ActorBrowseDTO> actors = actorPage.getContent()
                .stream()
                .map(person -> new ActorBrowseDTO(
                        person.getId(),
                        person.getName(),
                        "/api/v1/people/"
                                + person.getId()
                                + "/profile/image"
                ))
                .toList();

        List<StudioSuggestion> studios = findStudios(
                normalizedQuery, collectionIds, MAX_STUDIO_SUGGESTIONS);

        // Find matching videos using the existing search query.
        Page<MediaItem> videoPage = collectionIds.isEmpty()
                ? Page.empty()
                : mediaItemRepository.searchVideos(
                        normalizedQuery,
                        collectionIds,
                        PageRequest.of(0, limit + 1)
                );

        boolean hasMore = videoPage.getContent().size() > limit;

        List<MediaItem> suggestionItems = videoPage.getContent()
                .stream()
                .limit(limit)
                .toList();

        // Map all suggestions together so technical information is
        // fetched in one batch instead of one query per suggestion.
        List<VideoMetadata> suggestionMetadata =
                collectionService.mapToVideoMetadata(suggestionItems);

        List<SearchSuggestionItem> results =
                IntStream.range(0, suggestionItems.size())
                        .mapToObj(index -> toSuggestion(
                                suggestionItems.get(index),
                                suggestionMetadata.get(index),
                                normalizedQuery
                        ))
                        .toList();

        return new SearchSuggestionsResponse(
                normalizedQuery,
                actors,
                studios,
                results,
                hasMore
        );
    }

    /* The studios for the full results page. */
    public List<StudioSuggestion> searchStudios(String query) {
        String normalizedQuery = normalizeQuery(query);

        if (normalizedQuery.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Search query cannot be empty"
            );
        }

        return findStudios(
                normalizedQuery, getAvailableCollectionIds(), MAX_STUDIO_RESULTS);
    }

    private List<StudioSuggestion> findStudios(
            String query,
            List<String> collectionIds,
            int max
    ) {
        if (collectionIds.isEmpty()) {
            return List.of();
        }

        return studioRepository.searchInCollections(
                        query, collectionIds, PageRequest.of(0, max))
                .stream()
                .map(this::toStudioSuggestion)
                .toList();
    }

    public Page<VideoMetadata> searchResults(
            String query,
            Pageable pageable
    ) {
        String normalizedQuery = normalizeQuery(query);

        if (normalizedQuery.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Search query cannot be empty"
            );
        }

        List<String> collectionIds = getAvailableCollectionIds();

        if (collectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<MediaItem> videos = mediaItemRepository.searchVideos(
                normalizedQuery,
                collectionIds,
                pageable
        );

        return collectionService.mapToVideoMetadata(videos);
    }

    private StudioSuggestion toStudioSuggestion(Studio studio) {
        StudioBannerService.Thumbnail banner = studioBannerService.thumbnail(studio);

        return banner == null
                ? new StudioSuggestion(studio.getId(), studio.getName(), null, null, null)
                : new StudioSuggestion(studio.getId(), studio.getName(),
                        banner.url(), banner.x(), banner.y());
    }

    private SearchSuggestionItem toSuggestion(
            MediaItem item,
            VideoMetadata metadata,
            String query
    ) {
        Collection collection = item.getCollection();

        String description = metadata.getPlot();

        if (description == null || description.isBlank()) {
            description = metadata.getOutline();
        }

        return new SearchSuggestionItem(
                item.getId(),
                metadata.getTitle(),
                description,
                metadata.getYear(),
                metadata.getThumbnailUrl(),
                collection.getId(),
                findMatchedFields(metadata, query)
        );
    }

    private List<String> findMatchedFields(
            VideoMetadata metadata,
            String query
    ) {
        String term = query.toLowerCase(Locale.ROOT);
        List<String> matchedBy = new ArrayList<>();

        if (contains(metadata.getTitle(), term)) {
            matchedBy.add("TITLE");
        }

        if (contains(metadata.getOriginalTitle(), term)) {
            matchedBy.add("ORIGINAL_TITLE");
        }

        if (contains(metadata.getSortTitle(), term)) {
            matchedBy.add("SORT_TITLE");
        }

        if (metadata.getTags() != null &&
                metadata.getTags().stream()
                        .anyMatch(tag ->
                                contains(tag.getName(), term))) {
            matchedBy.add("TAG");
        }

        if (metadata.getGenres() != null &&
                metadata.getGenres().stream()
                        .anyMatch(genre ->
                                contains(genre.getName(), term))) {
            matchedBy.add("GENRE");
        }

        if (metadata.getActors() != null &&
                metadata.getActors().stream()
                        .anyMatch(actor ->
                                contains(actor.getName(), term))) {
            matchedBy.add("ACTOR");
        }

        if (metadata.getDirectors() != null &&
                metadata.getDirectors().stream()
                        .anyMatch(director ->
                                contains(director.getName(), term))) {
            matchedBy.add("DIRECTOR");
        }

        if (metadata.getStudios() != null &&
                metadata.getStudios().stream()
                        .anyMatch(studio ->
                                contains(studio.getName(), term))) {
            matchedBy.add("STUDIO");
        }

        return matchedBy;
    }

    private boolean contains(String value, String term) {
        return value != null &&
                value.toLowerCase(Locale.ROOT).contains(term);
    }

    private String normalizeQuery(String query) {
        return query == null ? "" : query.trim();
    }

    private List<String> getAvailableCollectionIds() {
        return collectionService.getAllCollections()
                .stream()
                .map(Collection::getId)
                .distinct()
                .toList();
    }
}