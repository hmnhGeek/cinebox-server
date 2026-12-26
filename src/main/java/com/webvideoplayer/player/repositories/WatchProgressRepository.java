package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.WatchProgress;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WatchProgressRepository extends JpaRepository<WatchProgress, String> {

    Optional<WatchProgress> findByOwnerIdAndMediaItem_Id(String ownerId, String mediaItemId);

    List<WatchProgress> findByOwnerId(String ownerId);

    Page<WatchProgress>
    findByOwnerIdAndCompletedFalseAndPositionSecondsGreaterThanEqualAndMediaItem_Collection_IdInOrderByLastPlayedAtDesc(
            String ownerId,
            Long minimumPositionSeconds,
            Collection<String> collectionIds,
            Pageable pageable
    );

    List<WatchProgress> findByOwnerIdAndMediaItem_Collection_IdInOrderByLastPlayedAtDesc(
            String ownerId, Collection<String> collectionIds);

    @Query("""
            SELECT p.mediaItem.id FROM WatchProgress p
            WHERE p.ownerId = :ownerId AND p.completed = true
              AND p.mediaItem.collection.id IN :collectionIds
            """)
    List<String> findWatchedIds(@Param("ownerId") String ownerId,
                                @Param("collectionIds") Collection<String> collectionIds);

    void deleteByMediaItem_Id(String mediaItemId);

    void deleteByOwnerId(String ownerId);
}
