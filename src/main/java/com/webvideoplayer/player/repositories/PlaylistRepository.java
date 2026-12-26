package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.Playlist;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PlaylistRepository extends JpaRepository<Playlist, String> {

    List<Playlist> findByOwnerIdOrderByCreatedAtDesc(String ownerId);

    Optional<Playlist> findByIdAndOwnerId(String id, String ownerId);

    void deleteByOwnerId(String ownerId);
}
