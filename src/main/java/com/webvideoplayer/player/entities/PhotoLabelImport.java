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

/** Remembers which version of an album's metadata file has been read. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "photo_label_imports",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_photo_label_import",
                columnNames = {"collection_id", "album_path"}
        )
)
public class PhotoLabelImport {

    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    @Column(name = "collection_id", nullable = false)
    private String collectionId;

    @Column(name = "album_path", nullable = false, length = 1000)
    private String albumPath;

    @Column(name = "file_modified", nullable = false)
    private long fileModified;
}
