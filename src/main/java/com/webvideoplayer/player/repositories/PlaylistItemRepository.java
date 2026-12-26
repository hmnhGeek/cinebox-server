package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PlaylistItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PlaylistItemRepository extends JpaRepository<PlaylistItem, String> {

    List<PlaylistItem> findByPlaylist_IdOrderByAddedAtAsc(String playlistId);

    boolean existsByPlaylist_IdAndMediaItem_Id(String playlistId, String mediaItemId);

    @Query("select i.playlist.id from PlaylistItem i "
            + "where i.playlist.ownerId = :ownerId and i.mediaItem.id = :mediaItemId")
    List<String> findPlaylistIdsHolding(@Param("ownerId") String ownerId,
                                        @Param("mediaItemId") String mediaItemId);

    void deleteByPlaylist_IdAndMediaItem_Id(String playlistId, String mediaItemId);

    void deleteByPlaylist_Id(String playlistId);

    /** For a media item leaving the catalogue: takes it out of everyone's playlists. */
    void deleteByMediaItem_Id(String mediaItemId);

    @Modifying
    @Query("delete from PlaylistItem i where i.playlist.id in "
            + "(select p.id from Playlist p where p.ownerId = :ownerId)")
    void deleteItemsOfOwner(@Param("ownerId") String ownerId);
}
