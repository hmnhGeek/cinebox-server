package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/** One viewing of a film in one person's watch diary. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "diary_entries",
        indexes = @Index(name = "idx_diary_entries_owner_watched", columnList = "owner_id, watched_on")
)
public class DiaryEntry {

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

    /** The day as yyyy-MM-dd, which also sorts in date order. */
    @Column(name = "watched_on", nullable = false, length = 10)
    private String watchedOn;

    @Column(length = 500)
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
