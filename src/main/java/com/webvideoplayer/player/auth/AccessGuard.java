package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.photos.PhotoService;
import com.webvideoplayer.player.photos.PhotoTaggingService;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaItemPersonRepository;
import com.webvideoplayer.player.services.impl.CollectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Checks one thing a member asked for by id. Anything they may not see is answered exactly like
 * something that does not exist.
 */
@Component
@RequiredArgsConstructor
public class AccessGuard {

    private final MediaItemRepository mediaItems;
    private final MediaItemPersonRepository roles;
    private final CollectionService collections;
    private final PhotoService photos;
    private final PhotoTaggingService tagging;

    public void require(AccessRules.Target target, String id) {
        if (id == null || id.isBlank() || !visible(target, id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found");
        }
    }

    private boolean visible(AccessRules.Target target, String id) {
        return switch (target) {
            case MOVIE_COLLECTION -> collections.getAvailableCollectionIds().contains(id);
            case PHOTO_COLLECTION -> photos.isVisible(id);
            case MEDIA_ITEM -> mediaItems.findWithCollectionById(id)
                    .map(item -> collections.getAvailableCollectionIds().contains(item.getCollection().getId()))
                    .orElse(false);
            case PERSON -> isPersonVisible(id);
        };
    }

    public boolean isPersonVisible(String personId) {
        List<String> ids = collections.getAvailableCollectionIds();
        return !ids.isEmpty() && roles.existsByPerson_IdAndMediaItem_Collection_IdIn(personId, ids)
                || tagging.actorIds().contains(personId);
    }
}
