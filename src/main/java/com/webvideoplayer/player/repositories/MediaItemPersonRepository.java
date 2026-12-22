package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.MediaItemPerson;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface MediaItemPersonRepository
        extends JpaRepository<MediaItemPerson, String> {

    void deleteByMediaItem_Id(String mediaItemId);

    boolean existsByPerson_IdAndMediaItem_Collection_IdIn(String personId, java.util.Collection<String> collectionIds);

    List<MediaItemPerson> findByMediaItem_Id(String mediaItemId);

    @EntityGraph(attributePaths = {"mediaItem"})
    List<MediaItemPerson> findByPerson_Id(String personId);

    long countByPerson_Id(String personId);

    @EntityGraph(attributePaths = {"person"})
    List<MediaItemPerson> findByMediaItem_IdIn(
            Collection<String> mediaItemIds
    );
}