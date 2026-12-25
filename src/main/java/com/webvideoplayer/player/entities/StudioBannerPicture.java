package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

/**
 * Where to keep one folder picture in view. It is found by the picture's
 * contents, so a renamed file keeps its position.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "studio_banner_pictures",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_studio_banner_picture",
                columnNames = {"studio_id", "content_hash"}
        )
)
public class StudioBannerPicture {

    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    @Column(name = "studio_id", nullable = false)
    private String studioId;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "position_x", nullable = false)
    private int positionX;

    @Column(name = "position_y", nullable = false)
    private int positionY;
}
