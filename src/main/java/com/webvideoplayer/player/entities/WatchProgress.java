package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "watch_progress",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_watch_progress_owner_media_item",
                columnNames = {"owner_id", "media_item_id"}
        ),
        indexes = @Index(
                name = "idx_watch_progress_owner_last_played",
                columnList = "owner_id, last_played_at"
        )
)
/**
 * How far one person has watched one movie. Replaces {@code playback_progress}, which allowed one
 * row per movie; that table is left as it was, for going back to an earlier version.
 */
public class WatchProgress {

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

    @Column(name = "position_seconds", nullable = false)
    private Long positionSeconds = 0L;

    @Column(name = "duration_seconds")
    private Long durationSeconds;

    @Column(name = "progress_percent", nullable = false)
    private Double progressPercent = 0.0;

    @Column(name = "completed", nullable = false)
    private boolean completed = false;

    @Column(name = "last_played_at", nullable = false)
    private Instant lastPlayedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();

        if (createdAt == null) {
            createdAt = now;
        }

        if (updatedAt == null) {
            updatedAt = now;
        }

        if (lastPlayedAt == null) {
            lastPlayedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}