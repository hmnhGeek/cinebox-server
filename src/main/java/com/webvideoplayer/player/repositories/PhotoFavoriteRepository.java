package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PhotoFavorite;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PhotoFavoriteRepository extends JpaRepository<PhotoFavorite, String> {

    List<PhotoFavorite> findByOwnerIdOrderByCreatedAtDesc(String ownerId);

    Optional<PhotoFavorite> findByOwnerIdAndCollectionIdAndKindAndAlbumPathAndFileName(
            String ownerId, String collectionId, String kind, String albumPath, String fileName);

    void deleteByCollectionId(String collectionId);

    void deleteByOwnerId(String ownerId);
}
