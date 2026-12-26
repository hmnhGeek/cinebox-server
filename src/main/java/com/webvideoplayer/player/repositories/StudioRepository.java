
package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.Studio;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface StudioRepository extends JpaRepository<Studio, String> {
    Optional<Studio> findByNormalizedName(String normalizedName);

    /** Each row is a studio ID and how many films it has in the given collections. */
    @Query("""
            SELECT s.id, COUNT(DISTINCT mi.id)
            FROM MediaMetadata md
            JOIN md.mediaItem mi
            JOIN md.studios s
            WHERE mi.collection.id IN :collectionIds
            GROUP BY s.id
            """)
    List<Object[]> countTitlesPerStudio(@Param("collectionIds") List<String> collectionIds);

    /** Studios with a film in the given collections whose name contains the text. */
    @Query("""
            SELECT DISTINCT s
            FROM MediaMetadata md
            JOIN md.mediaItem mi
            JOIN md.studios s
            WHERE mi.collection.id IN :collectionIds
              AND LOCATE(LOWER(:query), LOWER(s.name)) > 0
            ORDER BY s.name ASC
            """)
    List<Studio> searchInCollections(
            @Param("query") String query,
            @Param("collectionIds") List<String> collectionIds,
            Pageable pageable);
}
