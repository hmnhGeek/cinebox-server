package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PhotoLabel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PhotoLabelRepository extends JpaRepository<PhotoLabel, String> {
    List<PhotoLabel> findByCollectionId(String collectionId);

    List<PhotoLabel> findByCollectionIdAndAlbumPath(String collectionId, String albumPath);

    @Transactional
    void deleteByCollectionId(String collectionId);
}
