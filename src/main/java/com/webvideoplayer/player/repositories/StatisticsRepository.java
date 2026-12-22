package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.dto.StatisticsDTO.Count;
import com.webvideoplayer.player.entities.MediaItem;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/** Read-only queries behind the statistics page. */
public interface StatisticsRepository extends Repository<MediaItem, String> {

    /** One movie with the few values the statistics are computed from. */
    record MovieRow(
            String id,
            String collectionId,
            String title,
            Long catalogSeconds,
            Long probedSeconds,
            Long sizeBytes,
            String resolution,
            String videoCodec,
            Boolean completed,
            Long positionSeconds
    ) {
    }

    @Query("""
            SELECT new com.webvideoplayer.player.repositories.StatisticsRepository$MovieRow(
                mi.id, mi.collection.id, mi.title, mi.durationSeconds, ti.durationSeconds,
                mi.fileSizeBytes, ti.resolutionLabel, ti.videoCodec,
                pp.completed, pp.positionSeconds)
            FROM MediaItem mi
            LEFT JOIN MediaTechnicalInfo ti ON ti.mediaItem = mi
            LEFT JOIN WatchProgress pp ON pp.mediaItem = mi AND pp.ownerId = :ownerId
            WHERE mi.collection.id IN :ids
            """)
    List<MovieRow> findMovies(@Param("ids") Collection<String> ids, @Param("ownerId") String ownerId);

    @Query("""
            SELECT md.year
            FROM MediaMetadata md
            WHERE md.mediaItem.collection.id IN :ids
            """)
    List<Integer> findYears(@Param("ids") Collection<String> ids);

    @Query("""
            SELECT new com.webvideoplayer.player.dto.StatisticsDTO$Count(g.name, COUNT(md))
            FROM MediaMetadata md
            JOIN md.genres g
            WHERE md.mediaItem.collection.id IN :ids
            GROUP BY g.id, g.name
            ORDER BY COUNT(md) DESC, g.name ASC
            """)
    List<Count> countGenres(@Param("ids") Collection<String> ids, Pageable pageable);

    @Query("""
            SELECT new com.webvideoplayer.player.dto.StatisticsDTO$Count(s.name, COUNT(md))
            FROM MediaMetadata md
            JOIN md.studios s
            WHERE md.mediaItem.collection.id IN :ids
            GROUP BY s.id, s.name
            ORDER BY COUNT(md) DESC, s.name ASC
            """)
    List<Count> countStudios(@Param("ids") Collection<String> ids, Pageable pageable);

    @Query("""
            SELECT new com.webvideoplayer.player.dto.StatisticsDTO$Count(
                t.name, COUNT(DISTINCT mit.mediaItem.id))
            FROM MediaItemTag mit
            JOIN mit.tag t
            WHERE mit.mediaItem.collection.id IN :ids
            GROUP BY t.id, t.name
            ORDER BY COUNT(DISTINCT mit.mediaItem.id) DESC, t.name ASC
            """)
    List<Count> countTags(@Param("ids") Collection<String> ids, Pageable pageable);

    @Query("""
            SELECT new com.webvideoplayer.player.dto.StatisticsDTO$Count(
                p.name, COUNT(DISTINCT mip.mediaItem.id))
            FROM MediaItemPerson mip
            JOIN mip.person p
            WHERE mip.mediaItem.collection.id IN :ids
              AND UPPER(mip.role) = :role
            GROUP BY p.id, p.name
            ORDER BY COUNT(DISTINCT mip.mediaItem.id) DESC, p.name ASC
            """)
    List<Count> countPeople(
            @Param("ids") Collection<String> ids,
            @Param("role") String role,
            Pageable pageable
    );
}
