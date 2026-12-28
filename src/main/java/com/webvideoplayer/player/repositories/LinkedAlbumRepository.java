package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.LinkedAlbum;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LinkedAlbumRepository extends JpaRepository<LinkedAlbum, String> {

    List<LinkedAlbum> findByMediaItemIdOrderByCreatedAtAsc(String mediaItemId);

    void deleteByMediaItemId(String mediaItemId);

    void deleteByCollectionId(String collectionId);
}
