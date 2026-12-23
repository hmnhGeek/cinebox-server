package com.webvideoplayer.player.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CollectionGrantRepository extends JpaRepository<CollectionGrant, String> {

    List<CollectionGrant> findByUserId(String userId);

    void deleteByUserId(String userId);

    void deleteByCollectionId(String collectionId);
}
