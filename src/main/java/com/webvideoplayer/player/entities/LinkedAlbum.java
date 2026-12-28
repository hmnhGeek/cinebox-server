package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/**
 * A photo album shown in a movie's gallery. Albums are folders without records of their own, so
 * the link remembers the collection and the folder inside it. Nothing on disk is copied or changed.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "linked_albums",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_linked_albums_item",
                columnNames = {"media_item_id", "collection_id", "album_path"}
        )
)
public class LinkedAlbum {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "media_item_id", nullable = false, length = 36)
    private String mediaItemId;

    /** A photo collection. */
    @Column(name = "collection_id", nullable = false, length = 36)
    private String collectionId;

    /** Folder inside the collection, with forward slashes; empty for the collection itself. */
    @Column(name = "album_path", nullable = false, length = 1024)
    private String albumPath;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
