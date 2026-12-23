package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.MediaItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Read-only aggregate queries for the dashboard. */
public interface DashboardRepository extends Repository<MediaItem, String> {

    @Query("""
            SELECT COUNT(mi)
            FROM MediaItem mi
            WHERE mi.collection.id IN :ids
            """)
    long countMovies(@Param("ids") Collection<String> ids);

    @Query("""
            SELECT COALESCE(SUM(mi.fileSizeBytes), 0)
            FROM MediaItem mi
            WHERE mi.collection.id IN :ids
            """)
    long sumFileSizeBytes(@Param("ids") Collection<String> ids);

    /* The catalog duration, or the probed one when the catalog has none. */
    @Query("""
            SELECT COALESCE(SUM(COALESCE(mi.durationSeconds, ti.durationSeconds, 0)), 0)
            FROM MediaItem mi
            LEFT JOIN MediaTechnicalInfo ti ON ti.mediaItem = mi
            WHERE mi.collection.id IN :ids
            """)
    long sumRuntimeSeconds(@Param("ids") Collection<String> ids);

    @Query("""
            SELECT COUNT(pp)
            FROM WatchProgress pp
            WHERE pp.completed = true
              AND pp.ownerId = :ownerId
              AND pp.mediaItem.collection.id IN :ids
            """)
    long countWatched(@Param("ids") Collection<String> ids, @Param("ownerId") String ownerId);

    @Query("""
            SELECT mi
            FROM MediaItem mi
            WHERE mi.collection.id IN :ids
              AND mi.lastScannedAt IS NOT NULL
            ORDER BY mi.lastScannedAt DESC
            """)
    List<MediaItem> findLastScanned(
            @Param("ids") Collection<String> ids,
            Pageable pageable
    );

    @Query("""
            SELECT mi
            FROM MediaItem mi
            WHERE mi.collection.id IN :ids
            ORDER BY mi.lastModifiedAt DESC NULLS LAST, mi.id ASC
            """)
    List<MediaItem> findRecentlyAdded(
            @Param("ids") Collection<String> ids,
            Pageable pageable
    );

    @Query(
            value = """
                    SELECT mi
                    FROM MediaItem mi
                    WHERE mi.collection.id IN :ids
                      AND NOT EXISTS (
                          SELECT md.id FROM MediaMetadata md WHERE md.mediaItem = mi
                      )
                    ORDER BY LOWER(mi.title) ASC, mi.id ASC
                    """,
            countQuery = """
                    SELECT COUNT(mi)
                    FROM MediaItem mi
                    WHERE mi.collection.id IN :ids
                      AND NOT EXISTS (
                          SELECT md.id FROM MediaMetadata md WHERE md.mediaItem = mi
                      )
                    """
    )
    Page<MediaItem> findWithoutMetadata(
            @Param("ids") Collection<String> ids,
            Pageable pageable
    );
}
