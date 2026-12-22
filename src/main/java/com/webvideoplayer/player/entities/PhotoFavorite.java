package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/**
 * A favourite album or photo. Photos have no database records, so the entry remembers where it
 * is: the collection, the folder inside it and, for a photo, the file name.
 *
 * <p>{@code kind} is plain text (not a database enum or check) so new kinds can be added without
 * altering the table.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "photo_favorites",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_photo_favorites_item",
                columnNames = {"owner_id", "collection_id", "kind", "album_path", "file_name"}
        )
)
public class PhotoFavorite {

    public static final String ALBUM = "ALBUM";
    public static final String PHOTO = "PHOTO";

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "owner_id", nullable = false, length = 64)
    private String ownerId;

    @Column(name = "collection_id", nullable = false, length = 36)
    private String collectionId;

    @Column(name = "kind", nullable = false, length = 16)
    private String kind;

    /** Folder inside the collection, with forward slashes; empty for the collection itself. */
    @Column(name = "album_path", nullable = false, length = 1024)
    private String albumPath;

    /** Empty for an album. */
    @Column(name = "file_name", nullable = false, length = 512)
    private String fileName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
