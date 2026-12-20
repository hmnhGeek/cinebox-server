package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PhotoLabelImport;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface PhotoLabelImportRepository extends JpaRepository<PhotoLabelImport, String> {
    Optional<PhotoLabelImport> findByCollectionIdAndAlbumPath(String collectionId, String albumPath);

    @Transactional
    void deleteByCollectionId(String collectionId);
}
