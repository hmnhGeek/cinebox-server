package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/**
 * One favourite: an owner marks a movie as a favourite.
 *
 * <p>{@code ownerId} is the account the favourite belongs to. CineBox has a
 * single implicit owner today (see {@code CurrentUser}); when user accounts
 * arrive, each account gets its own list with no change to this table.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "favorites",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_favorites_owner_media_item",
                columnNames = {"owner_id", "media_item_id"}
        ),
        indexes = @Index(
                name = "idx_favorites_owner_created",
                columnList = "owner_id, created_at"
        )
)
public class Favorite {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "owner_id", nullable = false, length = 64)
    private String ownerId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "media_item_id", nullable = false)
    private MediaItem mediaItem;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
