package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PhotoLabel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PhotoLabelRepository extends JpaRepository<PhotoLabel, String> {
    List<PhotoLabel> findByCollectionId(String collectionId);

    List<PhotoLabel> findByCollectionIdAndAlbumPath(String collectionId, String albumPath);

    /** Labels linked to an actor, or naming them by their normalized name. */
    @Query("""
            SELECT l FROM PhotoLabel l
            WHERE l.personId = :personId
               OR (l.kind = 'PERSON' AND l.labelKey = :key)
            """)
    List<PhotoLabel> findForPerson(@Param("personId") String personId, @Param("key") String key);

    @Transactional
    void deleteByCollectionId(String collectionId);
}
