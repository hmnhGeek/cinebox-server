package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/**
 * A film one account wants. It stands apart from the library on purpose: {@code libraryItemId}
 * is not a foreign key, so the entry, with its rating, outlives a film that leaves the library.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "wishlist_entries", indexes = @Index(name = "idx_wishlist_owner", columnList = "owner_id"))
public class WishlistEntry {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "owner_id", nullable = false, length = 64)
    private String ownerId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "release_year")
    private Integer year;

    /** Where the details came from; null for a film added by hand. */
    @Column(name = "provider_id", length = 64)
    private String providerId;

    @Column(name = "provider_item_id", length = 300)
    private String providerItemId;

    @Column(length = 4000)
    private String plot;

    @Column(length = 300)
    private String genres;

    @Column(length = 200)
    private String director;

    @Column(name = "runtime_minutes")
    private Integer runtimeMinutes;

    @Column(length = 300)
    private String note;

    /** A web page or video the owner saved; CineBox only hands it to the browser. */
    @Column(length = 1000)
    private String link;

    /** One "kind|service" to a line, kind being stream, free, rent or buy. */
    @Column(length = 2000)
    private String services;

    @Column(name = "services_checked_at")
    private Instant servicesCheckedAt;

    /** When it moved to History; null while it is still wanted. */
    @Column(name = "got_at")
    private Instant gotAt;

    /** The library film this turned into; null when none has been matched. */
    @Column(name = "library_item_id", length = 36)
    private String libraryItemId;

    /** A library film the owner said is not this one, so it is not offered again. */
    @Column(name = "dismissed_item_id", length = 36)
    private String dismissedItemId;

    /** The owner's rating and last viewing, copied so they survive the film's removal. */
    @Column(name = "half_stars")
    private Integer halfStars;

    @Column(name = "watched_on", length = 10)
    private String watchedOn;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
