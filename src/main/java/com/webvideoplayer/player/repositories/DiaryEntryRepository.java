package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.DiaryEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DiaryEntryRepository extends JpaRepository<DiaryEntry, String> {

    /** Days are yyyy-MM-dd, so a year is a prefix; an empty one matches every day. */
    Page<DiaryEntry> findByOwnerIdAndMediaItem_Collection_IdInAndWatchedOnStartingWithOrderByWatchedOnDescCreatedAtDesc(
            String ownerId, Collection<String> collectionIds, String year, Pageable pageable);

    /** Rows of year and number of viewings, newest year first. */
    @Query("""
            select substring(d.watchedOn, 1, 4), count(d) from DiaryEntry d
            where d.ownerId = :ownerId and d.mediaItem.collection.id in :collectionIds
            group by substring(d.watchedOn, 1, 4)
            order by substring(d.watchedOn, 1, 4) desc
            """)
    List<Object[]> countByYear(@Param("ownerId") String ownerId,
                               @Param("collectionIds") Collection<String> collectionIds);

    List<DiaryEntry> findByOwnerIdAndMediaItem_IdOrderByWatchedOnDescCreatedAtDesc(
            String ownerId, String mediaItemId);

    Optional<DiaryEntry> findByIdAndOwnerId(String id, String ownerId);

    boolean existsByOwnerIdAndMediaItem_IdAndWatchedOn(String ownerId, String mediaItemId, String watchedOn);

    void deleteByMediaItem_Id(String mediaItemId);

    void deleteByOwnerId(String ownerId);
}
