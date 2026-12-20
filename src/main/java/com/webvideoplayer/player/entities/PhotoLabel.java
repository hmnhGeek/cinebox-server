package com.webvideoplayer.player.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

/** A person or tag on one album (folder) of a photo collection. The folder itself is never changed. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "photo_labels",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_photo_label",
                columnNames = {"collection_id", "album_path", "kind", "label_key"}
        )
)
public class PhotoLabel {

    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    @Column(name = "collection_id", nullable = false)
    private String collectionId;

    /** Relative to the collection folder, with forward slashes; empty for the folder itself. */
    @Column(name = "album_path", nullable = false, length = 1000)
    private String albumPath;

    /** PERSON or TAG. */
    @Column(nullable = false, length = 10)
    private String kind;

    @Column(nullable = false, length = 120)
    private String label;

    @Column(name = "label_key", nullable = false, length = 120)
    private String labelKey;

    /** The actor this name belongs to, when there is one. */
    @Column(name = "person_id")
    private String personId;

    /** Kept after the user removes it, so a later import does not bring it back. */
    @Column(nullable = false)
    private boolean removed;
}
