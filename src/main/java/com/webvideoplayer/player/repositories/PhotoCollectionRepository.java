package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PhotoCollection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PhotoCollectionRepository extends JpaRepository<PhotoCollection, String> {

    List<PhotoCollection> findAllByOrderByNameAsc();

    boolean existsByFolder(String folder);
}
