package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/** One film or video in a playlist. Only this row is stored; the file is never touched. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "playlist_items",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_playlist_items_playlist_media_item",
                columnNames = {"playlist_id", "media_item_id"}
        ),
        indexes = @Index(name = "idx_playlist_items_media_item", columnList = "media_item_id")
)
public class PlaylistItem {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "playlist_id", nullable = false)
    private Playlist playlist;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "media_item_id", nullable = false)
    private MediaItem mediaItem;

    @Column(name = "added_at", nullable = false, updatable = false)
    private Instant addedAt;

    @PrePersist
    protected void onCreate() {
        if (addedAt == null) {
            addedAt = Instant.now();
        }
    }
}
