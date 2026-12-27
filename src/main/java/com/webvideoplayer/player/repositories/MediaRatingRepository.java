package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.MediaRating;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MediaRatingRepository extends JpaRepository<MediaRating, String> {

    Optional<MediaRating> findByOwnerIdAndMediaItem_Id(String ownerId, String mediaItemId);

    List<MediaRating> findByOwnerIdAndMediaItem_IdIn(String ownerId, Collection<String> mediaItemIds);

    void deleteByMediaItem_Id(String mediaItemId);

    void deleteByOwnerId(String ownerId);
}
