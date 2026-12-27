package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.MediaBookmark;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MediaBookmarkRepository extends JpaRepository<MediaBookmark, String> {

    List<MediaBookmark> findByOwnerIdAndMediaItem_IdOrderByPositionSecondsAsc(String ownerId, String mediaItemId);

    long countByOwnerIdAndMediaItem_Id(String ownerId, String mediaItemId);

    Optional<MediaBookmark> findByIdAndOwnerId(String id, String ownerId);

    void deleteByMediaItem_Id(String mediaItemId);

    void deleteByOwnerId(String ownerId);
}
