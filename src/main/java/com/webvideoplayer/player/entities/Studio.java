package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "studios",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_studio_normalized_name",
                columnNames = "normalized_name"
        )
)
public class Studio {

    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    @Column(nullable = false)
    private String name;

    @Column(name = "normalized_name", nullable = false)
    private String normalizedName;

    /**
     * The part of the banner picture to keep in view, as percentages from the
     * left and top. Null means the default framing.
     */
    @Column(name = "banner_position_x")
    private Integer bannerPositionX;

    @Column(name = "banner_position_y")
    private Integer bannerPositionY;

    /** A folder whose pictures take turns as the banner, or null. Only ever read. */
    @Column(name = "banner_folder", length = 1024)
    private String bannerFolder;

    /** The folder picture chosen for search, known by its content so a rename keeps it. */
    @Column(name = "banner_thumbnail_hash")
    private String bannerThumbnailHash;
}