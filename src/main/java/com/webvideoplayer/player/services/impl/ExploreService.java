package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.ExploreDTO;
import com.webvideoplayer.player.dto.StudioBrowseDTO;
import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.PersonProfileRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Studios and actors to browse, limited to the collections the viewer may see.
 * Nothing is written.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ExploreService {

    private static final int FEATURED = 10;
    private static final int MAX_PAGE_SIZE = 60;
    private static final int THUMBNAILS = 3;
    private static final int MAX_TAGLINE = 220;
    private static final Pattern FIRST_SENTENCE = Pattern.compile("^.{25,}?[.!?](?=\\s|$)");

    private final CollectionService collectionService;
    private final StudioRepository studioRepository;
    private final MediaItemRepository mediaItemRepository;
    private final PersonRepository personRepository;
    private final PersonProfileRepository personProfileRepository;
    private final ActorDirectory actorDirectory;
    private final StudioBannerService studioBannerService;

    private record Counted(Studio studio, long titles) {
    }

    public ExploreDTO explore() {
        List<String> collectionIds = collectionService.getAvailableCollectionIds();
        return new ExploreDTO(featuredStudios(collectionIds), featuredActors(collectionIds));
    }

    /** Every studio, by name. */
    public Page<StudioBrowseDTO> studios(Pageable pageable) {
        List<String> collectionIds = collectionService.getAvailableCollectionIds();
        List<Counted> all = counted(collectionIds);
        PageRequest page = PageRequest.of(
                pageable.getPageNumber(), Math.min(pageable.getPageSize(), MAX_PAGE_SIZE));
        List<StudioBrowseDTO> content = all.stream()
                .skip(page.getOffset())
                .limit(page.getPageSize())
                .map(studio -> toDTO(studio, collectionIds))
                .toList();
        return new PageImpl<>(content, page, all.size());
    }

    /** Studios with a banner come first, in a new order each time; then the largest. */
    private List<StudioBrowseDTO> featuredStudios(List<String> collectionIds) {
        List<Counted> bannered = new ArrayList<>();
        List<Counted> others = new ArrayList<>();
        counted(collectionIds).forEach(studio ->
                (studioBannerService.hasBanner(studio.studio()) ? bannered : others).add(studio));
        Collections.shuffle(bannered);
        others.sort(Comparator.comparingLong(Counted::titles).reversed());
        bannered.addAll(others);
        return bannered.stream()
                .limit(FEATURED)
                .map(studio -> toDTO(studio, collectionIds))
                .toList();
    }

    /** Actors with a backdrop. Only when there are none, the first few by name. */
    private List<ExploreDTO.Actor> featuredActors(List<String> collectionIds) {
        List<Person> backdropped = collectionIds.isEmpty()
                ? new ArrayList<>()
                : new ArrayList<>(personRepository.findActorsWithBackdrop(collectionIds));
        boolean hasBackdrops = !backdropped.isEmpty();
        Collections.shuffle(backdropped);
        List<Person> people = hasBackdrops
                ? backdropped.stream().limit(FEATURED).toList()
                : actorDirectory.find(null, collectionIds, false, PageRequest.of(0, FEATURED))
                        .getContent();
        return people.stream()
                .map(person -> new ExploreDTO.Actor(
                        person.getId(),
                        person.getName(),
                        collectionIds.isEmpty() ? 0 : mediaItemRepository
                                .findVideosByActor(person.getId(), collectionIds, PageRequest.of(0, 1))
                                .getTotalElements(),
                        hasBackdrops
                                ? "/api/v1/people/" + person.getId() + "/profile/hero-image"
                                : null,
                        personProfileRepository.findById(person.getId())
                                .map(profile -> tagline(profile.getBiography()))
                                .orElse(null)))
                .toList();
    }

    /**
     * The first sentence, for one line under a name. A full stop in the first
     * few words is taken for an abbreviation. The page cuts what is still long.
     */
    static String tagline(String biography) {
        if (biography == null || biography.isBlank()) {
            return null;
        }
        String text = biography.strip().replaceAll("\\s+", " ");
        Matcher sentence = FIRST_SENTENCE.matcher(text);
        String first = sentence.find() ? sentence.group() : text;
        return first.length() <= MAX_TAGLINE
                ? first
                : first.substring(0, MAX_TAGLINE).strip() + "...";
    }

    private List<Counted> counted(List<String> collectionIds) {
        if (collectionIds.isEmpty()) {
            return List.of();
        }
        Map<String, Long> counts = studioRepository.countTitlesPerStudio(collectionIds).stream()
                .collect(Collectors.toMap(row -> (String) row[0], row -> (Long) row[1]));
        Map<String, Studio> studios = studioRepository.findAllById(counts.keySet()).stream()
                .collect(Collectors.toMap(Studio::getId, Function.identity()));
        return studios.values().stream()
                .sorted(Comparator.comparing(Studio::getName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Studio::getId))
                .map(studio -> new Counted(studio, counts.get(studio.getId())))
                .toList();
    }

    private StudioBrowseDTO toDTO(Counted counted, List<String> collectionIds) {
        Studio studio = counted.studio();
        StudioDetailsDTO details = studioBannerService.present(studio);
        List<String> thumbnails = details.bannerUrl() != null
                ? List.of()
                : thumbnails(studio, collectionIds);
        return new StudioBrowseDTO(studio.getId(), studio.getName(), counted.titles(),
                details.bannerUrl(), details.bannerPositionX(), details.bannerPositionY(),
                thumbnails);
    }

    private List<String> thumbnails(Studio studio, List<String> collectionIds) {
        return collectionService
                .mapToVideoMetadata(mediaItemRepository.findVideosByStudio(
                        studio.getId(), collectionIds, PageRequest.of(0, THUMBNAILS * 2)))
                .stream()
                .map(VideoMetadata::getThumbnailUrl)
                .filter(Objects::nonNull)
                .limit(THUMBNAILS)
                .toList();
    }
}
