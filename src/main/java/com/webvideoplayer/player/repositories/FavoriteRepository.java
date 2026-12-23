package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.Favorite;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FavoriteRepository extends JpaRepository<Favorite, String> {

    Optional<Favorite> findByOwnerIdAndMediaItem_Id(
            String ownerId,
            String mediaItemId
    );

    boolean existsByOwnerIdAndMediaItem_Id(String ownerId, String mediaItemId);

    @EntityGraph(attributePaths = {"mediaItem"})
    Page<Favorite> findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
            String ownerId,
            Collection<String> collectionIds,
            Pageable pageable
    );

    @Query("""
            SELECT f.mediaItem.id FROM Favorite f
            WHERE f.ownerId = :ownerId
            """)
    List<String> findMediaItemIdsByOwnerId(String ownerId);

    long countByOwnerIdAndMediaItem_Collection_IdIn(
            String ownerId,
            Collection<String> collectionIds
    );

    /** Rows of collection id and favourite count, in one query. */
    @Query("""
            SELECT f.mediaItem.collection.id, COUNT(f) FROM Favorite f
            WHERE f.ownerId = :ownerId
            GROUP BY f.mediaItem.collection.id
            """)
    List<Object[]> countPerCollectionByOwnerId(String ownerId);

    void deleteByOwnerIdAndMediaItem_Id(String ownerId, String mediaItemId);

    /** Used when a movie leaves the catalogue: removes every owner's entry. */
    void deleteByMediaItem_Id(String mediaItemId);

    void deleteByOwnerId(String ownerId);
}
