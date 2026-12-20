package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.photos.PhotoTaggingService;
import com.webvideoplayer.player.repositories.PersonRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;

/** Who counts as an actor in the library: anyone in an available film or on an available album. */
@Service
@RequiredArgsConstructor
public class ActorDirectory {

    /** Stands in for an empty list, which a query cannot take. */
    private static final List<String> NONE = List.of("-");

    private final PersonRepository people;
    private final PhotoTaggingService photoTagging;

    public Page<Person> find(String query, List<String> movieCollectionIds, boolean portraitOnly,
                             Pageable pageable) {
        return people.findActors(
                query == null ? "" : query.trim(),
                orNone(movieCollectionIds),
                orNone(photoTagging.actorIds()),
                portraitOnly,
                // The query has its own order; a sort from the request is not applied.
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
    }

    private static Collection<String> orNone(Collection<String> ids) {
        return ids.isEmpty() ? NONE : ids;
    }
}
