package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.WishlistEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WishlistEntryRepository extends JpaRepository<WishlistEntry, String> {

    List<WishlistEntry> findByOwnerIdOrderByCreatedAtDesc(String ownerId);

    Optional<WishlistEntry> findByIdAndOwnerId(String id, String ownerId);

    boolean existsByOwnerIdAndProviderIdAndProviderItemId(String ownerId, String providerId, String providerItemId);

    List<WishlistEntry> findByLibraryItemIdOrGotAtIsNull(String libraryItemId);
}
