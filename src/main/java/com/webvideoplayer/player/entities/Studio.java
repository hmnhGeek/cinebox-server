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

    /** True while the imported pictures take turns instead of the single one. */
    @Column(name = "banner_rotation")
    private Boolean bannerRotation;

}